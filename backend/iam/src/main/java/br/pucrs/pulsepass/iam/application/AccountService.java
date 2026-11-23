package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;
import static br.pucrs.pulsepass.iam.application.ProviderSyncStore.Attribute.ENABLED;

import br.pucrs.pulsepass.common.security.Roles;
import br.pucrs.pulsepass.iam.domain.OrganizerPolicy;
import br.pucrs.pulsepass.iam.infrastructure.persistence.SessionStore;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admin account governance (US-41). Blocking ends IAM sessions at once and disables the account in
 * Keycloak through the reconciliation worker, so neither login nor refresh succeed afterwards.
 */
@Service
public class AccountService {
  public static final int MAX_PAGE = 50;
  private static final Logger LOG = LoggerFactory.getLogger(AccountService.class);

  public record AccountView(
      String subjectId,
      String username,
      String email,
      String name,
      boolean enabled,
      List<String> roles,
      boolean blocked,
      String blockReason,
      String organizerStatus,
      SyncView sync) {}

  private final IdentityProvider identity;
  private final AccountStore accounts;
  private final OrganizerStore organizers;
  private final ProviderSync sync;
  private final AuditTrail audit;
  private final SessionStore sessions;
  private final TransactionTemplate tx;

  public AccountService(
      IdentityProvider identity,
      AccountStore accounts,
      OrganizerStore organizers,
      ProviderSync sync,
      AuditTrail audit,
      SessionStore sessions,
      PlatformTransactionManager manager) {
    this.identity = identity;
    this.accounts = accounts;
    this.organizers = organizers;
    this.sync = sync;
    this.audit = audit;
    this.sessions = sessions;
    this.tx = new TransactionTemplate(manager);
  }

  public List<AccountView> search(String query, int first, int max) {
    var found =
        identity.search(
            query == null ? "" : query.strip(), Math.max(0, first), Math.min(MAX_PAGE, Math.max(1, max)));
    var ids = found.stream().map(IdentityProvider.Account::id).toList();
    var decisions = accounts.findAll(ids);
    var states = sync.states(ids, ENABLED);
    return found.stream().map(account -> view(account, decisions, states)).toList();
  }

  public AccountView block(Actor actor, Origin origin, String subjectId, String reason) {
    String why = OrganizerPolicy.reason(reason);
    String subject = Subjects.require(subjectId);
    if (subject.equals(actor.id()))
      throw new IamException(409, "Não é possível bloquear a própria conta.");
    var account = account(subject);
    if (identity.realmRoles(subject).contains(Roles.ADMIN))
      throw new IamException(409, "Contas com papel Admin não podem ser bloqueadas por esta interface.");
    decide(actor, origin, account, true, why);
    try {
      int revoked = sessions.deleteAllFor(subject);
      LOG.info("Bloqueio encerrou {} sessão(ões) IAM da conta", revoked);
    } catch (RuntimeException error) {
      // Keycloak logout still invalidates refresh; the access token expires within minutes.
      LOG.warn("Sessões IAM não removidas imediatamente ({})", error.getClass().getSimpleName());
    }
    sync.applyNow(subject);
    return find(account);
  }

  public AccountView unblock(Actor actor, Origin origin, String subjectId) {
    String subject = Subjects.require(subjectId);
    var account = account(subject);
    decide(actor, origin, account, false, null);
    sync.applyNow(subject);
    return find(account);
  }

  private void decide(
      Actor actor, Origin origin, IdentityProvider.Account account, boolean block, String reason) {
    tx.executeWithoutResult(
        status -> {
          var current = accounts.lock(account.id(), account.username());
          if (current.blocked() == block)
            throw new IamException(
                409, block ? "A conta já está bloqueada." : "A conta não está bloqueada.");
          accounts.save(
              new AccountStore.Decision(
                  account.id(),
                  account.username(),
                  block,
                  reason,
                  current.version() + 1,
                  null,
                  actor.name()));
          sync.desire(account.id(), ENABLED, !block);
          audit.record(
              AuditEvent.iam(block ? ACCOUNT_BLOCKED : ACCOUNT_UNBLOCKED)
                  .actor(actor)
                  .subject(account.id(), account.username())
                  .target("account", account.id())
                  .origin(origin)
                  .reason(reason)
                  .detail("version", current.version() + 1)
                  .build());
        });
  }

  private IdentityProvider.Account account(String subject) {
    return identity
        .account(subject)
        .orElseThrow(() -> new IamException(404, "Conta não encontrada no provedor de identidade."));
  }

  private AccountView find(IdentityProvider.Account account) {
    var ids = List.of(account.id());
    return view(account, accounts.findAll(ids), sync.states(ids, ENABLED));
  }

  private AccountView view(
      IdentityProvider.Account account,
      Map<String, AccountStore.Decision> decisions,
      Map<String, ProviderSyncStore.State> states) {
    var decision = decisions.get(account.id());
    var roles =
        identity.realmRoles(account.id()).stream().filter(Roles.BUSINESS::contains).sorted().toList();
    String organizer =
        organizers.currentForSubject(account.id()).map(o -> o.status().name()).orElse(null);
    return new AccountView(
        account.id(),
        account.username(),
        account.email(),
        account.displayName(),
        account.enabled(),
        roles,
        decision != null && decision.blocked(),
        decision == null ? null : decision.reason(),
        organizer,
        SyncView.of(states.get(account.id())));
  }
}

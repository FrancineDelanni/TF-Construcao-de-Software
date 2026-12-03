package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;
import static br.pucrs.pulsepass.iam.application.ProviderSyncStore.Attribute.ROLE_ORGANIZADOR;

import br.pucrs.pulsepass.iam.application.OrganizerStore.Organizer;
import br.pucrs.pulsepass.iam.domain.OrganizerPolicy;
import br.pucrs.pulsepass.iam.domain.OrganizerProfile;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Organizer registration managed by the Admin. Each decision commits the registration, the desired
 * Keycloak role, the outbox event and the audit record together; Keycloak is called afterwards.
 */
@Service
public class OrganizerService {
  public record ProfileInput(
      String displayName, String document, String contactEmail, String phone) {}

  private final OrganizerStore organizers;
  private final AccountStore accounts;
  private final ProviderSync sync;
  private final AuditTrail audit;
  private final GovernanceEvents events;
  private final IdentityProvider identity;
  private final TransactionTemplate tx;

  public OrganizerService(
      OrganizerStore organizers,
      AccountStore accounts,
      ProviderSync sync,
      AuditTrail audit,
      GovernanceEvents events,
      IdentityProvider identity,
      PlatformTransactionManager manager) {
    this.organizers = organizers;
    this.accounts = accounts;
    this.sync = sync;
    this.audit = audit;
    this.events = events;
    this.identity = identity;
    this.tx = new TransactionTemplate(manager);
  }

  public List<OrganizerView> list(OrganizerStatus status) {
    var rows = organizers.list(status);
    var states = sync.states(rows.stream().map(Organizer::subjectId).toList(), ROLE_ORGANIZADOR);
    return rows.stream().map(o -> OrganizerView.of(o, SyncView.of(states.get(o.subjectId())))).toList();
  }

  public OrganizerView get(UUID id) {
    return view(organizers.find(id).orElseThrow(OrganizerService::notFound));
  }

  public Optional<OrganizerView> mine(String subjectId) {
    return organizers.latestForSubject(subjectId).map(this::view);
  }

  public OrganizerView register(Actor actor, Origin origin, String subjectId, ProfileInput input) {
    var profile = profile(input);
    String subject = Subjects.require(subjectId);
    var account =
        identity
            .account(subject)
            .orElseThrow(() -> new IamException(404, "Conta não encontrada no provedor de identidade."));
    var created =
        tx.execute(
            status -> {
              if (blocked(subject))
                throw new IamException(
                    409, "Conta bloqueada não pode receber cadastro de organizador.");
              if (organizers.currentForSubject(subject).isPresent())
                throw new IamException(409, "Esta conta já possui cadastro de organizador.");
              if (organizers.documentInUse(profile.document(), null))
                throw new IamException(409, "Documento já cadastrado para outro organizador.");
              var organizer =
                  new Organizer(
                      UUID.randomUUID(),
                      subject,
                      account.username(),
                      profile,
                      OrganizerStatus.ACTIVE,
                      null,
                      1,
                      null,
                      actor.name(),
                      null,
                      actor.name());
              organizers.insert(organizer);
              sync.desire(subject, ROLE_ORGANIZADOR, true);
              events.organizerChanged(organizer, "activated");
              audit.record(
                  decision(ORGANIZER_REGISTERED, actor, origin, organizer)
                      .detail("displayName", profile.displayName())
                      .build());
              return organizer;
            });
    sync.applyNow(subject);
    return get(created.id());
  }

  public OrganizerView update(Actor actor, Origin origin, UUID id, ProfileInput input) {
    var profile = profile(input);
    tx.executeWithoutResult(
        status -> {
          var current = lock(id);
          OrganizerPolicy.requireEditable(current.status());
          if (!profile.document().equals(current.profile().document())
              && organizers.documentInUse(profile.document(), id))
            throw new IamException(409, "Documento já cadastrado para outro organizador.");
          var changed =
              current.change(profile, current.status(), current.statusReason(), actor.name());
          organizers.update(changed);
          events.organizerChanged(changed, "updated");
          // Values stay out of the trail: it records which registration fields changed.
          audit.record(
              decision(ORGANIZER_UPDATED, actor, origin, changed)
                  .detail("fields", changedFields(current.profile(), profile))
                  .build());
        });
    return get(id);
  }

  public OrganizerView suspend(Actor actor, Origin origin, UUID id, String reason) {
    String why = OrganizerPolicy.reason(reason);
    return transition(
        actor, origin, id, OrganizerPolicy::suspend, why, ORGANIZER_SUSPENDED, "suspended");
  }

  public OrganizerView reactivate(Actor actor, Origin origin, UUID id) {
    return transition(
        actor, origin, id, OrganizerPolicy::reactivate, null, ORGANIZER_REACTIVATED, "activated");
  }

  public OrganizerView remove(Actor actor, Origin origin, UUID id, String reason) {
    String why = OrganizerPolicy.reason(reason);
    return transition(actor, origin, id, OrganizerPolicy::remove, why, ORGANIZER_REMOVED, "removed");
  }

  private OrganizerView transition(
      Actor actor,
      Origin origin,
      UUID id,
      UnaryOperator<OrganizerStatus> rule,
      String reason,
      String action,
      String change) {
    var changed =
        tx.execute(
            status -> {
              var current = lock(id);
              var next = rule.apply(current.status());
              if (next == OrganizerStatus.ACTIVE && blocked(current.subjectId()))
                throw new IamException(409, "Desbloqueie a conta antes de reativar o organizador.");
              var updated = current.change(current.profile(), next, reason, actor.name());
              organizers.update(updated);
              sync.desire(current.subjectId(), ROLE_ORGANIZADOR, OrganizerPolicy.grantsRole(next));
              events.organizerChanged(updated, change);
              audit.record(decision(action, actor, origin, updated).reason(reason).build());
              return updated;
            });
    sync.applyNow(changed.subjectId());
    return get(id);
  }

  private Organizer lock(UUID id) {
    return organizers.lock(id).orElseThrow(OrganizerService::notFound);
  }

  private boolean blocked(String subject) {
    return accounts.find(subject).map(AccountStore.Decision::blocked).orElse(false);
  }

  private OrganizerView view(Organizer organizer) {
    Map<String, ProviderSyncStore.State> states =
        sync.states(List.of(organizer.subjectId()), ROLE_ORGANIZADOR);
    return OrganizerView.of(organizer, SyncView.of(states.get(organizer.subjectId())));
  }

  private static OrganizerProfile profile(ProfileInput input) {
    if (input == null) throw new IamException(400, "Dados do organizador obrigatórios.");
    return OrganizerProfile.of(
        input.displayName(), input.document(), input.contactEmail(), input.phone());
  }

  private static AuditEvent.Builder decision(
      String action, Actor actor, Origin origin, Organizer organizer) {
    return AuditEvent.iam(action)
        .actor(actor)
        .subject(organizer.subjectId(), organizer.username())
        .target("organizer", organizer.id())
        .origin(origin)
        .detail("status", organizer.status())
        .detail("version", organizer.version());
  }

  static String changedFields(OrganizerProfile before, OrganizerProfile after) {
    var fields = new ArrayList<String>();
    if (!Objects.equals(before.displayName(), after.displayName())) fields.add("displayName");
    if (!Objects.equals(before.document(), after.document())) fields.add("document");
    if (!Objects.equals(before.contactEmail(), after.contactEmail())) fields.add("contactEmail");
    if (!Objects.equals(before.phone(), after.phone())) fields.add("phone");
    return fields.isEmpty() ? "nenhum" : String.join(",", fields);
  }

  private static IamException notFound() {
    return new IamException(404, "Organizador não encontrado.");
  }
}

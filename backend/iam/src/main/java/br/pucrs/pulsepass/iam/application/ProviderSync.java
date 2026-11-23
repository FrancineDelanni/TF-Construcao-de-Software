package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;

import br.pucrs.pulsepass.common.security.Roles;
import br.pucrs.pulsepass.iam.application.ProviderSyncStore.Attribute;
import br.pucrs.pulsepass.iam.application.ProviderSyncStore.Task;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Durable reconciliation between IAM decisions and Keycloak. Decisions commit first; the provider
 * call happens outside the SQL transaction and its result is recorded in a new one.
 */
@Service
public class ProviderSync {
  static final Duration LEASE = Duration.ofSeconds(30);
  static final Duration MAX_BACKOFF = Duration.ofSeconds(60);
  private static final Logger LOG = LoggerFactory.getLogger(ProviderSync.class);
  private final ProviderSyncStore store;
  private final IdentityProvider identity;
  private final AuditTrail audit;
  private final TransactionTemplate tx;

  public ProviderSync(
      ProviderSyncStore store,
      IdentityProvider identity,
      AuditTrail audit,
      PlatformTransactionManager manager) {
    this.store = store;
    this.identity = identity;
    this.audit = audit;
    this.tx = new TransactionTemplate(manager);
  }

  /** Joins the caller transaction, together with the decision and its audit record. */
  public void desire(String subjectId, Attribute attribute, boolean desired) {
    store.desire(subjectId, attribute, desired);
  }

  public Map<String, ProviderSyncStore.State> states(
      Collection<String> subjectIds, Attribute attribute) {
    return subjectIds.isEmpty() ? Map.of() : store.states(subjectIds, attribute);
  }

  /** Fast path after a decision; the worker retries anything that does not complete here. */
  public void applyNow(String subjectId) {
    try {
      process(subjectId, 10);
    } catch (RuntimeException error) {
      LOG.warn(
          "Sincronização imediata adiada para o worker ({})", error.getClass().getSimpleName());
    }
  }

  public int processDue() {
    return process(null, 20);
  }

  private int process(String subjectId, int limit) {
    List<Task> tasks = tx.execute(status -> store.claim(subjectId, limit, LEASE));
    if (tasks == null) return 0;
    tasks.forEach(this::apply);
    return tasks.size();
  }

  private void apply(Task task) {
    try {
      switch (task.attribute()) {
        case ROLE_ORGANIZADOR -> {
          if (task.desired()) identity.grantRealmRole(task.subjectId(), Roles.ORGANIZADOR);
          else identity.revokeRealmRole(task.subjectId(), Roles.ORGANIZADOR);
        }
        case ENABLED -> {
          identity.setEnabled(task.subjectId(), task.desired());
          if (!task.desired()) identity.logoutSessions(task.subjectId());
        }
      }
      tx.executeWithoutResult(
          status -> {
            store.succeeded(task, null);
            audit.record(effect(task).build());
          });
    } catch (IdentityProvider.AccountNotFound missing) {
      tx.executeWithoutResult(
          status -> {
            store.succeeded(task, "Conta inexistente no provedor de identidade.");
            audit.record(failure(task, "account_not_found").build());
          });
    } catch (RuntimeException error) {
      String reason = error instanceof IdentityProvider.Unavailable ? error.getMessage() : "erro inesperado";
      tx.executeWithoutResult(
          status -> {
            store.failed(task, reason, backoff(task.attempts()));
            // One record per decision version: retries of the same failure do not flood the trail.
            if (task.attempts() == 0) audit.record(failure(task, "provider_unavailable").build());
          });
    }
  }

  static Duration backoff(int attempts) {
    long seconds = 1L << Math.min(attempts, 6);
    return Duration.ofSeconds(Math.min(seconds, MAX_BACKOFF.toSeconds()));
  }

  private static AuditEvent.Builder effect(Task task) {
    String action =
        switch (task.attribute()) {
          case ROLE_ORGANIZADOR -> task.desired() ? PROVIDER_ROLE_GRANTED : PROVIDER_ROLE_REVOKED;
          case ENABLED -> task.desired() ? PROVIDER_ACCOUNT_ENABLED : PROVIDER_ACCOUNT_DISABLED;
        };
    return describe(AuditEvent.iam(action), task);
  }

  private static AuditEvent.Builder failure(Task task, String reason) {
    return describe(AuditEvent.iam(PROVIDER_SYNC_FAILED).failure(reason), task);
  }

  private static AuditEvent.Builder describe(AuditEvent.Builder event, Task task) {
    return event
        .actor(Actor.SYSTEM)
        .subject(task.subjectId(), null)
        .origin(Origin.INTERNAL)
        .detail("attribute", task.attribute().name())
        .detail("desired", task.desired())
        .detail("decisionVersion", task.version())
        .detail("role", task.attribute() == Attribute.ROLE_ORGANIZADOR ? Roles.ORGANIZADOR : null);
  }
}

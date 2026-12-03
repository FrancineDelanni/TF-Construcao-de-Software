package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;

import br.pucrs.pulsepass.iam.infrastructure.persistence.SessionStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Session lifecycle as observed by IAM: origin, session and CSRF context of each credential use. */
@Service
public class SessionAudit {
  /** For tests and tools that exercise sessions without an audit database. */
  public static final SessionAudit NONE = new SessionAudit(null);

  private final AuditTrail trail;

  @Autowired
  public SessionAudit(AuditTrail trail) {
    this.trail = trail;
  }

  public void started(SessionStore.User user, Origin origin) {
    record(AuditEvent.iam(SESSION_STARTED), user, origin);
  }

  public void refreshed(SessionStore.User user, Origin origin) {
    record(AuditEvent.iam(SESSION_REFRESHED), user, origin);
  }

  public void refreshFailed(SessionStore.User user, String reason, Origin origin) {
    record(AuditEvent.iam(SESSION_REFRESH_FAILED).failure(reason), user, origin);
  }

  public void ended(SessionStore.User user, Origin origin) {
    record(AuditEvent.iam(SESSION_ENDED), user, origin);
  }

  public void csrfRejected(SessionStore.User user, Origin origin) {
    record(AuditEvent.iam(CSRF_REJECTED).failure("origin_or_csrf_mismatch"), user, origin);
  }

  public void rejected(String stage, String providerError, Origin origin) {
    record(
        AuditEvent.iam(LOGIN_REJECTED)
            .failure(stage)
            .detail("providerError", providerError)
            .actor("anonymous", "anonymous"),
        null,
        origin);
  }

  public void rateLimited(Origin origin) {
    record(
        AuditEvent.iam(LOGIN_RATE_LIMITED).failure("too_many_attempts").actor("anonymous", "anonymous"),
        null,
        origin);
  }

  private void record(AuditEvent.Builder event, SessionStore.User user, Origin origin) {
    if (trail == null) return;
    if (user != null) {
      String name = user.username() == null ? user.name() : user.username();
      event.actor(user.sub(), name).subject(user.sub(), name);
    }
    trail.recordQuietly(event.origin(origin).build());
  }
}

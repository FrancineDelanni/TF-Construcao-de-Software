package br.pucrs.pulsepass.iam.application;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.TreeMap;

/** Audit fact before sealing. Values are bounded and stripped of control characters. */
public record AuditEvent(
    Instant occurredAt,
    String source,
    String action,
    boolean success,
    String actorId,
    String actorName,
    String subjectId,
    String subjectName,
    String targetType,
    String targetId,
    String ipAddress,
    String userAgent,
    String reason,
    Map<String, String> details,
    String sourceEventId) {
  public static final String IAM = "IAM";
  public static final String KEYCLOAK = "KEYCLOAK";

  public String outcome() {
    return success ? "SUCCESS" : "FAILURE";
  }

  public static Builder iam(String action) {
    return new Builder(IAM, action);
  }

  public static Builder keycloak(String action) {
    return new Builder(KEYCLOAK, action);
  }

  public static final class Builder {
    private final String source;
    private final String action;
    private Instant occurredAt = Instant.now();
    private boolean success = true;
    private String actorId;
    private String actorName;
    private String subjectId;
    private String subjectName;
    private String targetType;
    private String targetId;
    private String ipAddress;
    private String userAgent;
    private String reason;
    private String sourceEventId;
    private final Map<String, String> details = new TreeMap<>();

    private Builder(String source, String action) {
      this.source = source;
      this.action = action;
    }

    public Builder at(Instant value) {
      occurredAt = value;
      return this;
    }

    public Builder failure(String value) {
      success = false;
      reason = value;
      return this;
    }

    public Builder reason(String value) {
      reason = value;
      return this;
    }

    public Builder actor(Actor actor) {
      return actor(actor.id(), actor.name());
    }

    public Builder actor(String id, String name) {
      actorId = id;
      actorName = name;
      return this;
    }

    public Builder subject(String id, String name) {
      subjectId = id;
      subjectName = name;
      return this;
    }

    public Builder target(String type, Object id) {
      targetType = type;
      targetId = id == null ? null : id.toString();
      return this;
    }

    public Builder origin(Origin origin) {
      if (origin != null) {
        ipAddress = origin.ipAddress();
        userAgent = origin.userAgent();
      }
      return this;
    }

    public Builder detail(String key, Object value) {
      if (key != null && value != null) details.put(key, value.toString());
      return this;
    }

    public Builder sourceEvent(String id) {
      sourceEventId = id;
      return this;
    }

    public AuditEvent build() {
      if (action == null || action.isBlank()) throw new IllegalArgumentException("Ação obrigatória");
      var bounded = new TreeMap<String, String>();
      details.forEach((key, value) -> bounded.put(bound(key, 60), bound(value, 300)));
      return new AuditEvent(
          (occurredAt == null ? Instant.now() : occurredAt).truncatedTo(ChronoUnit.MILLIS),
          source,
          bound(action, 60),
          success,
          bound(actorId, 120),
          bound(actorName, 120),
          bound(subjectId, 120),
          bound(subjectName, 120),
          bound(targetType, 40),
          bound(targetId, 120),
          bound(ipAddress, 64),
          bound(userAgent, 200),
          bound(reason, 300),
          bounded,
          bound(sourceEventId, 200));
    }

    static String bound(String value, int max) {
      if (value == null) return null;
      String clean = value.replaceAll("\\p{Cntrl}", " ").strip();
      if (clean.isEmpty()) return null;
      return clean.length() <= max ? clean : clean.substring(0, max);
    }
  }
}

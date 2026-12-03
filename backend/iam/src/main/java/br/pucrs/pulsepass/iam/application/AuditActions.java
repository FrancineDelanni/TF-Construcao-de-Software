package br.pucrs.pulsepass.iam.application;

/** Actions written by IAM. Keycloak events keep their provider type (LOGIN, LOGIN_ERROR...). */
public final class AuditActions {
  public static final String SESSION_STARTED = "SESSION_STARTED";
  public static final String LOGIN_REJECTED = "LOGIN_REJECTED";
  public static final String LOGIN_RATE_LIMITED = "LOGIN_RATE_LIMITED";
  public static final String SESSION_REFRESHED = "SESSION_REFRESHED";
  public static final String SESSION_REFRESH_FAILED = "SESSION_REFRESH_FAILED";
  public static final String SESSION_ENDED = "SESSION_ENDED";
  public static final String CSRF_REJECTED = "CSRF_REJECTED";
  public static final String ORGANIZER_REGISTERED = "ORGANIZER_REGISTERED";
  public static final String ORGANIZER_UPDATED = "ORGANIZER_UPDATED";
  public static final String ORGANIZER_SUSPENDED = "ORGANIZER_SUSPENDED";
  public static final String ORGANIZER_REACTIVATED = "ORGANIZER_REACTIVATED";
  public static final String ORGANIZER_REMOVED = "ORGANIZER_REMOVED";
  public static final String ACCOUNT_BLOCKED = "ACCOUNT_BLOCKED";
  public static final String ACCOUNT_UNBLOCKED = "ACCOUNT_UNBLOCKED";
  public static final String PROVIDER_ROLE_GRANTED = "PROVIDER_ROLE_GRANTED";
  public static final String PROVIDER_ROLE_REVOKED = "PROVIDER_ROLE_REVOKED";
  public static final String PROVIDER_ACCOUNT_ENABLED = "PROVIDER_ACCOUNT_ENABLED";
  public static final String PROVIDER_ACCOUNT_DISABLED = "PROVIDER_ACCOUNT_DISABLED";
  public static final String PROVIDER_SYNC_FAILED = "PROVIDER_SYNC_FAILED";

  private AuditActions() {}
}

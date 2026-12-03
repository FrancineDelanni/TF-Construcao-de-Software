package br.pucrs.pulsepass.iam.application;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Restricted Keycloak administration used by IAM. Calls are never made inside a SQL transaction;
 * every write is idempotent so the reconciliation worker may repeat it safely.
 */
public interface IdentityProvider {
  record Account(
      String id, String username, String email, String firstName, String lastName, boolean enabled) {
    public String displayName() {
      String name = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName));
      return name.isBlank() ? username : name.strip();
    }
  }

  record ProviderEvent(
      String id,
      long time,
      String type,
      String clientId,
      String userId,
      String sessionId,
      String ipAddress,
      String error,
      Map<String, String> details) {}

  Optional<Account> account(String subjectId);

  Optional<Account> accountByUsername(String username);

  List<Account> search(String query, int first, int max);

  /** Effective realm roles, including composites. */
  List<String> realmRoles(String subjectId);

  void grantRealmRole(String subjectId, String role);

  void revokeRealmRole(String subjectId, String role);

  void setEnabled(String subjectId, boolean enabled);

  /** Ends every provider session of the account, invalidating its refresh tokens. */
  void logoutSessions(String subjectId);

  /** Events from {@code fromMillis} (inclusive, null for all retained), oldest first. */
  List<ProviderEvent> events(Long fromMillis, int first, int max, Collection<String> types);

  /** The subject does not exist in the provider; retrying cannot succeed. */
  class AccountNotFound extends RuntimeException {
    public AccountNotFound(String message) {
      super(message);
    }
  }

  /** Provider unreachable or answered with an error; the operation may be retried. */
  class Unavailable extends RuntimeException {
    public Unavailable(String message) {
      super(message);
    }
  }
}

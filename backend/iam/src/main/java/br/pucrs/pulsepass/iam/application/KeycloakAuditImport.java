package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Imports the provider's credential events (failed passwords, registrations, logins outside IAM).
 * A cursor with overlap plus the unique source identifier make repeated reads harmless.
 */
@Service
public class KeycloakAuditImport {
  static final String SOURCE = "keycloak";
  static final long OVERLAP_MS = 60_000;
  static final int PAGE = 100;
  static final int MAX_PAGES = 200;
  private static final Logger LOG = LoggerFactory.getLogger(KeycloakAuditImport.class);
  private final IdentityProvider identity;
  private final AuditTrail audit;
  private final List<String> types;

  public KeycloakAuditImport(
      IdentityProvider identity, AuditTrail audit, GovernanceProperties properties) {
    this.identity = identity;
    this.audit = audit;
    this.types = properties.keycloakEventTypes();
  }

  public int importPending() {
    long cursor = audit.importCursor(SOURCE);
    Long from = cursor <= 0 ? null : Math.max(0, cursor - OVERLAP_MS);
    long newest = cursor;
    int imported = 0;
    for (int page = 0; page < MAX_PAGES; page++) {
      var events = identity.events(from, page * PAGE, PAGE, types);
      for (var event : events) {
        if (event.type() == null) continue;
        if (audit.importOnce(toAudit(event))) imported++;
        newest = Math.max(newest, event.time());
      }
      if (events.size() < PAGE) {
        // The cursor only advances after the whole window was read.
        if (newest > cursor) audit.advanceImportCursor(SOURCE, newest);
        return imported;
      }
    }
    LOG.warn("Importação Keycloak excedeu {} páginas; cursor mantido para a próxima execução", MAX_PAGES);
    return imported;
  }

  static AuditEvent toAudit(IdentityProvider.ProviderEvent event) {
    Map<String, String> details = event.details() == null ? Map.of() : event.details();
    String username = details.get("username");
    var audit =
        AuditEvent.keycloak(event.type())
            .at(Instant.ofEpochMilli(event.time()))
            .actor(event.userId(), username)
            .subject(event.userId(), username)
            .origin(new Origin(event.ipAddress(), null))
            .detail("clientId", event.clientId())
            .detail("authMethod", details.get("auth_method"))
            .detail("identityProvider", details.get("identity_provider"))
            .sourceEvent(sourceId(event));
    if (event.error() != null || event.type().endsWith("_ERROR"))
      audit.failure(event.error() == null ? "error" : event.error());
    return audit.build();
  }

  /** Provider identifier when available; otherwise a digest of the immutable event fields. */
  static String sourceId(IdentityProvider.ProviderEvent event) {
    if (event.id() != null && !event.id().isBlank()) return "keycloak:" + event.id();
    var canonical =
        String.join(
            "|",
            Long.toString(event.time()),
            String.valueOf(event.type()),
            String.valueOf(event.clientId()),
            String.valueOf(event.userId()),
            String.valueOf(event.sessionId()),
            String.valueOf(event.ipAddress()),
            String.valueOf(event.error()),
            String.valueOf(new TreeMap<>(event.details() == null ? Map.of() : event.details())));
    try {
      return "keycloak:sha256:"
          + HexFormat.of()
              .formatHex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(canonical.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException error) {
      throw new IllegalStateException(error);
    }
  }
}

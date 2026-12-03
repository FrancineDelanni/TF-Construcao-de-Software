package br.pucrs.pulsepass.iam.infrastructure.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Governance settings: Admin API audience, Keycloak service client, audit key and seed data. */
@ConfigurationProperties("pulsepass.iam")
public record GovernanceProperties(
    String apiAudience,
    String serviceClientId,
    String serviceClientSecret,
    String auditSigningKey,
    List<String> keycloakEventTypes,
    List<BootstrapOrganizer> bootstrapOrganizers) {
  public static final List<String> DEFAULT_EVENT_TYPES =
      List.of(
          "LOGIN",
          "LOGIN_ERROR",
          "LOGOUT",
          "LOGOUT_ERROR",
          "REFRESH_TOKEN",
          "REFRESH_TOKEN_ERROR",
          "REGISTER",
          "REGISTER_ERROR");

  public GovernanceProperties {
    if (apiAudience == null || apiAudience.isBlank()) apiAudience = "pulsepass-api";
    if (serviceClientId == null || serviceClientId.isBlank()) serviceClientId = "iam-service";
    keycloakEventTypes =
        keycloakEventTypes == null || keycloakEventTypes.isEmpty()
            ? DEFAULT_EVENT_TYPES
            : List.copyOf(keycloakEventTypes);
    bootstrapOrganizers = bootstrapOrganizers == null ? List.of() : List.copyOf(bootstrapOrganizers);
  }

  public record BootstrapOrganizer(
      String username, String displayName, String document, String contactEmail, String phone) {}
}

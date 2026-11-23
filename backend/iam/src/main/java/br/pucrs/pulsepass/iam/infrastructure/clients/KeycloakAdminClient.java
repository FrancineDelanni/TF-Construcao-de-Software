package br.pucrs.pulsepass.iam.infrastructure.clients;

import br.pucrs.pulsepass.iam.application.IdentityProvider;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import br.pucrs.pulsepass.iam.infrastructure.config.IamProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Keycloak Admin REST API through the confidential {@code iam-service} client. Its service account
 * holds only view/query/manage-users, view-events and view-realm of realm-management.
 */
@Component
public class KeycloakAdminClient implements IdentityProvider {
  private final RestClient http;
  private final IamProperties config;
  private final GovernanceProperties governance;
  private final Map<String, RoleRef> roles = new ConcurrentHashMap<>();
  private String token;
  private Instant refreshAt = Instant.EPOCH;
  private volatile boolean dateOnlyEvents;

  @JsonIgnoreProperties(ignoreUnknown = true)
  record UserRep(
      String id,
      String username,
      String email,
      String firstName,
      String lastName,
      Boolean enabled) {
    Account account() {
      return new Account(id, username, email, firstName, lastName, Boolean.TRUE.equals(enabled));
    }
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  record RoleRef(String id, String name) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  record EventRep(
      String id,
      Long time,
      String type,
      String clientId,
      String userId,
      String sessionId,
      String ipAddress,
      String error,
      Map<String, String> details) {
    ProviderEvent event() {
      return new ProviderEvent(
          id, time == null ? 0 : time, type, clientId, userId, sessionId, ipAddress, error, details);
    }
  }

  public KeycloakAdminClient(IamProperties config, GovernanceProperties governance) {
    this.config = config;
    this.governance = governance;
    var factory =
        new JdkClientHttpRequestFactory(
            java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
    factory.setReadTimeout(Duration.ofSeconds(8));
    this.http = RestClient.builder().requestFactory(factory).build();
  }

  private String admin() {
    return config.keycloakInternalUrl() + "/admin/realms/pulsepass";
  }

  @Override
  public Optional<Account> account(String subjectId) {
    return call(
        () -> {
          try {
            var user =
                http.get()
                    .uri(admin() + "/users/{id}", subjectId)
                    .headers(h -> h.setBearerAuth(token()))
                    .retrieve()
                    .body(UserRep.class);
            return Optional.ofNullable(user).map(UserRep::account);
          } catch (HttpClientErrorException.NotFound missing) {
            return Optional.empty();
          }
        });
  }

  @Override
  public Optional<Account> accountByUsername(String username) {
    return call(
        () -> {
          UserRep[] users =
              http.get()
                  .uri(admin() + "/users?username={username}&exact=true", username)
                  .headers(h -> h.setBearerAuth(token()))
                  .retrieve()
                  .body(UserRep[].class);
          return users == null || users.length == 0
              ? Optional.empty()
              : Optional.of(users[0].account());
        });
  }

  @Override
  public List<Account> search(String query, int first, int max) {
    return call(
        () -> {
          var uri =
              UriComponentsBuilder.fromUriString(admin() + "/users")
                  .queryParam("first", first)
                  .queryParam("max", max)
                  .queryParam("briefRepresentation", true);
          if (!query.isBlank()) uri.queryParam("search", query);
          UserRep[] users =
              http.get()
                  .uri(uri.encode().build().toUri())
                  .headers(h -> h.setBearerAuth(token()))
                  .retrieve()
                  .body(UserRep[].class);
          return users == null ? List.<Account>of() : List.of(users).stream().map(UserRep::account).toList();
        });
  }

  @Override
  public List<String> realmRoles(String subjectId) {
    return call(
        () -> {
          try {
            RoleRef[] effective =
                http.get()
                    .uri(admin() + "/users/{id}/role-mappings/realm/composite", subjectId)
                    .headers(h -> h.setBearerAuth(token()))
                    .retrieve()
                    .body(RoleRef[].class);
            return effective == null
                ? List.<String>of()
                : List.of(effective).stream().map(RoleRef::name).toList();
          } catch (HttpClientErrorException.NotFound missing) {
            return List.<String>of();
          }
        });
  }

  @Override
  public void grantRealmRole(String subjectId, String role) {
    mapRole(HttpMethod.POST, subjectId, role);
  }

  @Override
  public void revokeRealmRole(String subjectId, String role) {
    mapRole(HttpMethod.DELETE, subjectId, role);
  }

  private void mapRole(HttpMethod method, String subjectId, String role) {
    call(
        () -> {
          var reference = role(role);
          try {
            http.method(method)
                .uri(admin() + "/users/{id}/role-mappings/realm", subjectId)
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(reference))
                .retrieve()
                .toBodilessEntity();
          } catch (HttpClientErrorException.NotFound missing) {
            throw new AccountNotFound("Conta inexistente: " + subjectId);
          }
          return null;
        });
  }

  /** Read-modify-write keeps profile attributes intact under Keycloak's declarative user profile. */
  @Override
  public void setEnabled(String subjectId, boolean enabled) {
    call(
        () -> {
          try {
            var user =
                http.get()
                    .uri(admin() + "/users/{id}", subjectId)
                    .headers(h -> h.setBearerAuth(token()))
                    .retrieve()
                    .body(ObjectNode.class);
            if (user == null) throw new AccountNotFound("Conta inexistente: " + subjectId);
            if (user.path("enabled").asBoolean(!enabled) == enabled) return null;
            user.put("enabled", enabled);
            user.remove("access");
            http.put()
                .uri(admin() + "/users/{id}", subjectId)
                .headers(h -> h.setBearerAuth(token()))
                .contentType(MediaType.APPLICATION_JSON)
                .body(user)
                .retrieve()
                .toBodilessEntity();
          } catch (HttpClientErrorException.NotFound missing) {
            throw new AccountNotFound("Conta inexistente: " + subjectId);
          }
          return null;
        });
  }

  @Override
  public void logoutSessions(String subjectId) {
    call(
        () -> {
          try {
            http.post()
                .uri(admin() + "/users/{id}/logout", subjectId)
                .headers(h -> h.setBearerAuth(token()))
                .retrieve()
                .toBodilessEntity();
          } catch (HttpClientErrorException.NotFound missing) {
            throw new AccountNotFound("Conta inexistente: " + subjectId);
          }
          return null;
        });
  }

  @Override
  public List<ProviderEvent> events(Long fromMillis, int first, int max, Collection<String> types) {
    return call(
        () -> {
          try {
            return fetchEvents(fromMillis, first, max, types);
          } catch (HttpClientErrorException.BadRequest unsupported) {
            if (dateOnlyEvents || fromMillis == null) throw unsupported;
            // Providers that only accept yyyy-MM-dd: a wider window, deduplicated by event id.
            dateOnlyEvents = true;
            return fetchEvents(fromMillis, first, max, types);
          }
        });
  }

  private List<ProviderEvent> fetchEvents(
      Long fromMillis, int first, int max, Collection<String> types) {
    var uri =
        UriComponentsBuilder.fromUriString(admin() + "/events")
            .queryParam("first", first)
            .queryParam("max", max)
            .queryParam("direction", "asc");
    types.forEach(type -> uri.queryParam("type", type));
    if (fromMillis != null)
      uri.queryParam(
          "dateFrom",
          dateOnlyEvents
              ? LocalDate.ofInstant(Instant.ofEpochMilli(fromMillis), ZoneOffset.UTC)
                  .minusDays(1)
                  .toString()
              : fromMillis.toString());
    URI target = uri.encode().build().toUri();
    EventRep[] events =
        http.get()
            .uri(target)
            .headers(h -> h.setBearerAuth(token()))
            .retrieve()
            .body(EventRep[].class);
    return events == null ? List.of() : List.of(events).stream().map(EventRep::event).toList();
  }

  private RoleRef role(String name) {
    return roles.computeIfAbsent(
        name,
        key -> {
          var role =
              http.get()
                  .uri(admin() + "/roles/{name}", key)
                  .headers(h -> h.setBearerAuth(token()))
                  .retrieve()
                  .body(RoleRef.class);
          if (role == null || role.id() == null)
            throw new Unavailable("Papel " + key + " inexistente no realm");
          return role;
        });
  }

  /** Translates transport errors; status codes only, never tokens or response bodies. */
  private <T> T call(Supplier<T> work) {
    try {
      return work.get();
    } catch (AccountNotFound | Unavailable known) {
      throw known;
    } catch (RestClientResponseException error) {
      if (error.getStatusCode().value() == 401) clearToken();
      throw new Unavailable("Keycloak respondeu HTTP " + error.getStatusCode().value());
    } catch (RestClientException error) {
      throw new Unavailable("Keycloak indisponível");
    }
  }

  private synchronized void clearToken() {
    token = null;
    refreshAt = Instant.EPOCH;
  }

  private synchronized String token() {
    if (token != null && Instant.now().isBefore(refreshAt)) return token;
    var form = new LinkedMultiValueMap<String, String>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", governance.serviceClientId());
    form.add("client_secret", governance.serviceClientSecret());
    JsonNode response =
        http.post()
            .uri(config.internalOidc() + "/token")
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(form)
            .retrieve()
            .body(JsonNode.class);
    if (response == null || !response.hasNonNull("access_token"))
      throw new Unavailable("Token administrativo indisponível");
    token = response.path("access_token").asText();
    refreshAt = Instant.now().plusSeconds(Math.max(1, response.path("expires_in").asLong(60) - 15));
    return token;
  }
}

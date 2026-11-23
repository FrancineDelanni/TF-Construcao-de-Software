package br.pucrs.pulsepass.common.security;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

/**
 * JWT validation shared by every API: Keycloak signature through cached JWKS, issuer, audience,
 * validity window and realm roles converted to {@code ROLE_*} authorities.
 */
public final class JwtSupport {
  private JwtSupport() {}

  public static JwtDecoder decoder(String issuer, String jwkSetUri, String audience) {
    var decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(
            JwtValidators.createDefaultWithIssuer(issuer), audienceValidator(audience)));
    return decoder;
  }

  public static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
    return jwt ->
        jwt.getAudience() != null && jwt.getAudience().contains(audience)
            ? OAuth2TokenValidatorResult.success()
            : OAuth2TokenValidatorResult.failure(
                new OAuth2Error("invalid_token", "Audience inválida", null));
  }

  public static List<GrantedAuthority> realmAuthorities(Jwt jwt) {
    Map<String, Object> realm = jwt.getClaimAsMap("realm_access");
    Object roles = realm == null ? null : realm.get("roles");
    if (!(roles instanceof Collection<?> values)) return List.of();
    return values.stream()
        .filter(String.class::isInstance)
        .map(value -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + value))
        .toList();
  }

  public static Converter<Jwt, AbstractAuthenticationToken> rolesConverter() {
    var converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(JwtSupport::realmAuthorities);
    return converter;
  }
}

package br.pucrs.pulsepass.iam.infrastructure.security;

import br.pucrs.pulsepass.common.security.JsonSecurityErrors;
import br.pucrs.pulsepass.common.security.JwtSupport;
import br.pucrs.pulsepass.common.security.Roles;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import br.pucrs.pulsepass.iam.infrastructure.config.IamProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class IamSecurity {
  private static final String CSP = "default-src 'none'; frame-ancestors 'none'";

  /**
   * Governance API: bearer JWT with the same validation as every other service (signature via JWKS,
   * issuer, audience, validity). /admin requires Admin; /organizers/me any authenticated identity.
   */
  @Bean
  @Order(1)
  SecurityFilterChain governanceApi(
      HttpSecurity http, IamProperties config, GovernanceProperties governance) throws Exception {
    JwtDecoder api =
        JwtSupport.decoder(config.issuer(), config.internalOidc() + "/certs", governance.apiAudience());
    return http.securityMatcher("/api/iam/admin/**", "/api/iam/organizers/**")
        .csrf(csrf -> csrf.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/api/iam/admin/**")
                    .hasRole(Roles.ADMIN)
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(
            resource ->
                resource
                    .jwt(jwt -> jwt.decoder(api).jwtAuthenticationConverter(JwtSupport.rolesConverter()))
                    .authenticationEntryPoint(JsonSecurityErrors.entryPoint())
                    .accessDeniedHandler(JsonSecurityErrors.accessDeniedHandler()))
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(JsonSecurityErrors.entryPoint())
                    .accessDeniedHandler(JsonSecurityErrors.accessDeniedHandler()))
        .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(CSP)))
        .build();
  }

  /** Browser session endpoints: opaque cookie plus Origin/CSRF checks inside the controller. */
  @Bean
  @Order(2)
  SecurityFilterChain security(HttpSecurity http) throws Exception {
    return http.csrf(csrf -> csrf.disable())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/api/iam/**", "/actuator/health", "/actuator/health/**")
                    .permitAll()
                    .anyRequest()
                    .denyAll())
        .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(CSP)))
        .build();
  }

  /** ID-token decoder: its audience is the web client, checked explicitly by SessionService. */
  @Bean
  JwtDecoder oidcDecoder(IamProperties config) {
    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withJwkSetUri(config.internalOidc() + "/certs").build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(config.issuer()));
    return decoder;
  }
}

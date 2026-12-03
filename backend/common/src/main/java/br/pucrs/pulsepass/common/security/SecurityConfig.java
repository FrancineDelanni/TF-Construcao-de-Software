package br.pucrs.pulsepass.common.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableMethodSecurity
@ConditionalOnProperty(
    name = "pulsepass.security.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class SecurityConfig {
  @Bean
  JwtDecoder jwtDecoder(
      @Value("${JWT_ISSUER:http://localhost:8081/realms/pulsepass}") String issuer,
      @Value(
              "${JWT_JWK_SET_URI:http://localhost:8081/realms/pulsepass/protocol/openid-connect/certs}")
          String jwks,
      @Value("${JWT_AUDIENCE:pulsepass-api}") String audience) {
    return JwtSupport.decoder(issuer, jwks, audience);
  }

  static OAuth2TokenValidator<Jwt> audienceValidator(String audience) {
    return JwtSupport.audienceValidator(audience);
  }

  @Bean
  SecurityFilterChain apiSecurity(HttpSecurity http) throws Exception {
    return http.csrf(c -> c.disable())
        .sessionManagement(c -> c.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            c ->
                c.requestMatchers("/actuator/health", "/actuator/health/**")
                    .permitAll()
                    .requestMatchers("/api/inventory/internal/**")
                    .hasRole(Roles.SERVICE_ORDERS)
                    .anyRequest()
                    .hasAnyRole(Roles.BUSINESS.toArray(String[]::new)))
        .oauth2ResourceServer(
            c ->
                c.jwt(j -> j.jwtAuthenticationConverter(JwtSupport.rolesConverter()))
                    .authenticationEntryPoint(JsonSecurityErrors.entryPoint())
                    .accessDeniedHandler(JsonSecurityErrors.accessDeniedHandler()))
        .exceptionHandling(
            c ->
                c.authenticationEntryPoint(JsonSecurityErrors.entryPoint())
                    .accessDeniedHandler(JsonSecurityErrors.accessDeniedHandler()))
        .build();
  }
}

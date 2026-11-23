package br.pucrs.pulsepass.common.security;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.*;

class SecurityConfigTest {
  @Test
  void rejectsWrongAudience() {
    var jwt =
        Jwt.withTokenValue("fixture")
            .header("alg", "RS256")
            .subject("cliente")
            .audience(List.of("other"))
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build();
    assertTrue(SecurityConfig.audienceValidator("pulsepass-api").validate(jwt).hasErrors());
    assertFalse(SecurityConfig.audienceValidator("other").validate(jwt).hasErrors());
  }

  @Test
  void rejectsExpiredAndWrongIssuer() {
    var jwt =
        Jwt.withTokenValue("fixture")
            .header("alg", "RS256")
            .issuer("https://other")
            .issuedAt(Instant.now().minusSeconds(200))
            .expiresAt(Instant.now().minusSeconds(120))
            .build();
    assertTrue(JwtValidators.createDefaultWithIssuer("https://expected").validate(jwt).hasErrors());
  }

  @Test
  void convertsOnlyRealmRoleNamesToAuthorities() {
    var jwt =
        Jwt.withTokenValue("fixture")
            .header("alg", "RS256")
            .subject("organizer")
            .claim("realm_access", Map.of("roles", List.of("Organizador", 7, "Admin")))
            .build();
    var authentication = JwtSupport.rolesConverter().convert(jwt);
    assertEquals(
        List.of("ROLE_Organizador", "ROLE_Admin"),
        authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList());
    var withoutRoles = Jwt.withTokenValue("fixture").header("alg", "RS256").subject("x").build();
    assertTrue(JwtSupport.realmAuthorities(withoutRoles).isEmpty());
  }

  @Test
  void securityErrorsKeepBearerHeaderAndExplainInJson() throws Exception {
    var unauthenticated = new MockHttpServletResponse();
    JsonSecurityErrors.entryPoint()
        .commence(
            new MockHttpServletRequest(), unauthenticated, new BadCredentialsException("invalid"));
    assertEquals(401, unauthenticated.getStatus());
    assertTrue(unauthenticated.getHeader("WWW-Authenticate").startsWith("Bearer"));
    assertTrue(unauthenticated.getContentAsString().contains(JsonSecurityErrors.UNAUTHENTICATED));
    var forbidden = new MockHttpServletResponse();
    JsonSecurityErrors.accessDeniedHandler()
        .handle(new MockHttpServletRequest(), forbidden, new AccessDeniedException("denied"));
    assertEquals(403, forbidden.getStatus());
    assertEquals("application/json;charset=UTF-8", forbidden.getContentType());
    assertTrue(forbidden.getContentAsString().contains(JsonSecurityErrors.FORBIDDEN));
  }
}

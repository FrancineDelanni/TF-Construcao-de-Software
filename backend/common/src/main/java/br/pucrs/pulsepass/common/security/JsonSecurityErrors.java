package br.pucrs.pulsepass.common.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * Keeps the RFC 6750 status and WWW-Authenticate header, adding the {message} body used by the
 * other API errors. 401 means missing/invalid token; 403 means a valid token without permission.
 */
public final class JsonSecurityErrors {
  static final String UNAUTHENTICATED = "Autenticação necessária ou token inválido.";
  static final String FORBIDDEN = "Acesso negado para o papel desta conta.";

  private JsonSecurityErrors() {}

  public static AuthenticationEntryPoint entryPoint() {
    var bearer = new BearerTokenAuthenticationEntryPoint();
    return (request, response, error) -> {
      bearer.commence(request, response, error);
      write(response, UNAUTHENTICATED);
    };
  }

  public static AccessDeniedHandler accessDeniedHandler() {
    var bearer = new BearerTokenAccessDeniedHandler();
    return (request, response, error) -> {
      bearer.handle(request, response, error);
      write(response, FORBIDDEN);
    };
  }

  private static void write(HttpServletResponse response, String message) throws IOException {
    if (response.isCommitted()) return;
    response.setCharacterEncoding("UTF-8");
    response.setContentType("application/json");
    response.getWriter().write("{\"message\":\"" + message + "\"}");
  }
}

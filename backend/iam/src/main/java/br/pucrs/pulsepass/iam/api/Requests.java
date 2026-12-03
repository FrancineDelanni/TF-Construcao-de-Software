package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.Actor;
import br.pucrs.pulsepass.iam.application.Origin;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.jwt.Jwt;

/** Audit context of an HTTP request; the client address honors the trusted reverse proxy. */
final class Requests {
  private Requests() {}

  static Actor actor(Jwt jwt) {
    return new Actor(jwt.getSubject(), jwt.getClaimAsString("preferred_username"));
  }

  static Origin origin(HttpServletRequest request) {
    return new Origin(request.getRemoteAddr(), request.getHeader("User-Agent"));
  }
}

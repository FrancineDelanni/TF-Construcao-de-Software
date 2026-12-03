package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.IamException;
import br.pucrs.pulsepass.iam.application.OrganizerService;
import br.pucrs.pulsepass.iam.application.OrganizerView;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lets an organizer see its own registration and status; only its own subject is reachable. */
@RestController
@RequestMapping("/api/iam/organizers")
public class OrganizerSelfController {
  private final OrganizerService organizers;

  OrganizerSelfController(OrganizerService organizers) {
    this.organizers = organizers;
  }

  @GetMapping("/me")
  public OrganizerView mine(@AuthenticationPrincipal Jwt jwt) {
    return organizers
        .mine(jwt.getSubject())
        .orElseThrow(() -> new IamException(404, "Esta conta não possui cadastro de organizador."));
  }
}

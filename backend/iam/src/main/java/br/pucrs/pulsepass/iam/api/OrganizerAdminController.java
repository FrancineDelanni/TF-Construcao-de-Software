package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.OrganizerService;
import br.pucrs.pulsepass.iam.application.OrganizerService.ProfileInput;
import br.pucrs.pulsepass.iam.application.OrganizerView;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** US-06: organizer registration managed by the Admin (role enforced by IamSecurity). */
@RestController
@RequestMapping("/api/iam/admin/organizers")
public class OrganizerAdminController {
  private final OrganizerService organizers;

  OrganizerAdminController(OrganizerService organizers) {
    this.organizers = organizers;
  }

  public record RegisterRequest(
      String subjectId, String displayName, String document, String contactEmail, String phone) {}

  public record ProfileRequest(
      String displayName, String document, String contactEmail, String phone) {}

  public record ReasonRequest(String reason) {}

  @GetMapping
  public List<OrganizerView> list(@RequestParam(required = false) OrganizerStatus status) {
    return organizers.list(status);
  }

  @GetMapping("/{id}")
  public OrganizerView get(@PathVariable UUID id) {
    return organizers.get(id);
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public OrganizerView register(
      @AuthenticationPrincipal Jwt jwt,
      @RequestBody RegisterRequest body,
      HttpServletRequest request) {
    return organizers.register(
        Requests.actor(jwt),
        Requests.origin(request),
        body.subjectId(),
        new ProfileInput(body.displayName(), body.document(), body.contactEmail(), body.phone()));
  }

  @PutMapping("/{id}")
  public OrganizerView update(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestBody ProfileRequest body,
      HttpServletRequest request) {
    return organizers.update(
        Requests.actor(jwt),
        Requests.origin(request),
        id,
        new ProfileInput(body.displayName(), body.document(), body.contactEmail(), body.phone()));
  }

  @PostMapping("/{id}/suspend")
  public OrganizerView suspend(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestBody ReasonRequest body,
      HttpServletRequest request) {
    return organizers.suspend(Requests.actor(jwt), Requests.origin(request), id, body.reason());
  }

  @PostMapping("/{id}/reactivate")
  public OrganizerView reactivate(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, HttpServletRequest request) {
    return organizers.reactivate(Requests.actor(jwt), Requests.origin(request), id);
  }

  @PostMapping("/{id}/remove")
  public OrganizerView remove(
      @AuthenticationPrincipal Jwt jwt,
      @PathVariable UUID id,
      @RequestBody ReasonRequest body,
      HttpServletRequest request) {
    return organizers.remove(Requests.actor(jwt), Requests.origin(request), id, body.reason());
  }
}

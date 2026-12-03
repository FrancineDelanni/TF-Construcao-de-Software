package br.pucrs.pulsepass.inventory.api;

import br.pucrs.pulsepass.inventory.application.OrganizerEventService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inventory/organizer/events")
@PreAuthorize("hasRole('Organizador')")
public class OrganizerEventController {
  private final OrganizerEventService service;
  OrganizerEventController(OrganizerEventService service) { this.service = service; }

  public record CreateEvent(String name, Instant startsAt, String venue) {}
  public record CreateLot(String name, Long priceCents, List<OrganizerEventService.SeatRow> rows) {}

  @GetMapping
  public List<Map<String, Object>> mine(@AuthenticationPrincipal Jwt jwt) {
    return service.listMine(jwt.getSubject());
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> create(@AuthenticationPrincipal Jwt jwt, @RequestBody CreateEvent body) {
    return service.createDraft(jwt.getSubject(), body.name(), body.startsAt(), body.venue());
  }

  @PutMapping("/{id}")
  public Map<String, Object> edit(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody CreateEvent body) {
    return service.editDraft(jwt.getSubject(), id, body.name(), body.startsAt(), body.venue());
  }

  @DeleteMapping("/{id}")
  public Map<String, Object> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return service.delete(jwt.getSubject(), id);
  }

  @GetMapping("/{id}/map")
  public List<Map<String, Object>> map(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return service.map(jwt.getSubject(), id);
  }

  @DeleteMapping("/{id}/map")
  public Map<String, Object> removeSeats(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
      @RequestParam String sector, @RequestParam(required = false) String row) {
    return service.removeSeats(jwt.getSubject(), id, sector, row);
  }

  @PostMapping("/{id}/unpublish")
  public Map<String, Object> unpublish(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return service.unpublish(jwt.getSubject(), id);
  }

  @PostMapping("/{id}/lots")
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> addLot(
      @AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody CreateLot body) {
    return service.createLot(jwt.getSubject(), id, body.name(), body.priceCents(), body.rows());
  }

  @PostMapping("/{id}/publish")
  public Map<String, Object> publish(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return service.publish(jwt.getSubject(), id);
  }
}

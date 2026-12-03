package br.pucrs.pulsepass.iam.api;

import br.pucrs.pulsepass.iam.application.AuditQuery;
import br.pucrs.pulsepass.iam.application.AuditRecord;
import br.pucrs.pulsepass.iam.application.AuditTrail;
import br.pucrs.pulsepass.iam.domain.AuditChain;
import java.time.Instant;
import org.springframework.web.bind.annotation.*;

/** US-07: read-only credential audit with filters and integrity verification (Admin only). */
@RestController
@RequestMapping("/api/iam/admin/audit")
public class AuditController {
  private final AuditTrail trail;

  AuditController(AuditTrail trail) {
    this.trail = trail;
  }

  @GetMapping
  public AuditRecord.Page search(
      @RequestParam(required = false) String user,
      @RequestParam(required = false) String action,
      @RequestParam(required = false) String source,
      @RequestParam(required = false) Instant from,
      @RequestParam(required = false) Instant to,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size) {
    return trail.search(new AuditQuery(user, action, source, from, to, page, size));
  }

  @GetMapping("/verification")
  public AuditChain.Verification verify() {
    return trail.verify();
  }
}

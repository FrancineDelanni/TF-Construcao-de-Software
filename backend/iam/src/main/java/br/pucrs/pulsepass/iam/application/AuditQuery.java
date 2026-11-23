package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.DomainViolation;
import java.time.Instant;

/** Filters of the audit console: user (subject or username), action, source and period. */
public record AuditQuery(
    String user, String action, String source, Instant from, Instant to, int page, int size) {
  public static final int MAX_SIZE = 100;

  public AuditQuery {
    user = blankToNull(user);
    action = blankToNull(action);
    source = blankToNull(source);
    if (from != null && to != null && !from.isBefore(to))
      throw DomainViolation.invalid("Período inválido: o início deve ser anterior ao fim.");
    page = Math.max(0, page);
    size = Math.min(MAX_SIZE, Math.max(1, size));
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }
}

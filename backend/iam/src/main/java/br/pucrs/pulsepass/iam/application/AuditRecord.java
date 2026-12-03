package br.pucrs.pulsepass.iam.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Read model of the audit console. Records are never changed after insertion. */
public record AuditRecord(
    long seq,
    UUID id,
    Instant occurredAt,
    Instant recordedAt,
    String source,
    String action,
    String outcome,
    String actorId,
    String actorName,
    String subjectId,
    String subjectName,
    String targetType,
    String targetId,
    String ipAddress,
    String userAgent,
    String reason,
    Map<String, String> details) {
  public record Page(List<AuditRecord> items, int page, int size, boolean hasMore) {}
}

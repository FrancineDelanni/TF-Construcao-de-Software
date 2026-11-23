package br.pucrs.pulsepass.iam.domain;

import java.time.Instant;
import java.util.UUID;

/** Every field sealed by the audit chain; {@code details} is canonical JSON with sorted keys. */
public record AuditEntry(
    UUID id,
    Instant occurredAt,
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
    String details,
    String sourceEventId) {}

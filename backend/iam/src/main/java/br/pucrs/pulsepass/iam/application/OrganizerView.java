package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import br.pucrs.pulsepass.iam.domain.TaxId;
import java.time.Instant;
import java.util.UUID;

/** Registration shown to the Admin and to the organizer itself; never published in events. */
public record OrganizerView(
    UUID id,
    String subjectId,
    String username,
    String displayName,
    String document,
    String contactEmail,
    String phone,
    OrganizerStatus status,
    String statusReason,
    long version,
    Instant createdAt,
    String createdBy,
    Instant updatedAt,
    String updatedBy,
    SyncView roleSync) {
  static OrganizerView of(OrganizerStore.Organizer organizer, SyncView roleSync) {
    var profile = organizer.profile();
    return new OrganizerView(
        organizer.id(),
        organizer.subjectId(),
        organizer.username(),
        profile.displayName(),
        TaxId.format(profile.document()),
        profile.contactEmail(),
        profile.phone(),
        organizer.status(),
        organizer.statusReason(),
        organizer.version(),
        organizer.createdAt(),
        organizer.createdBy(),
        organizer.updatedAt(),
        organizer.updatedBy(),
        roleSync);
  }
}

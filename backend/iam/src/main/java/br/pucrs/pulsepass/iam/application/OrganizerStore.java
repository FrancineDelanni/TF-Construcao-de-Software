package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.OrganizerProfile;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Organizer registrations; every method participates in the caller transaction. */
public interface OrganizerStore {
  record Organizer(
      UUID id,
      String subjectId,
      String username,
      OrganizerProfile profile,
      OrganizerStatus status,
      String statusReason,
      long version,
      Instant createdAt,
      String createdBy,
      Instant updatedAt,
      String updatedBy) {
    public Organizer change(
        OrganizerProfile newProfile, OrganizerStatus newStatus, String reason, String actor) {
      return new Organizer(
          id,
          subjectId,
          username,
          newProfile,
          newStatus,
          reason,
          version + 1,
          createdAt,
          createdBy,
          updatedAt,
          actor);
    }
  }

  List<Organizer> list(OrganizerStatus status);

  Optional<Organizer> find(UUID id);

  /** Row lock serializing concurrent decisions about the same organizer. */
  Optional<Organizer> lock(UUID id);

  /** The registration that is not REMOVED, if any. */
  Optional<Organizer> currentForSubject(String subjectId);

  /** Current registration, or the latest removed one when there is no current. */
  Optional<Organizer> latestForSubject(String subjectId);

  boolean anyForSubject(String subjectId);

  boolean documentInUse(String document, UUID except);

  void insert(Organizer organizer);

  /** Optimistic write: the stored version must be {@code organizer.version() - 1}. */
  void update(Organizer organizer);
}

package br.pucrs.pulsepass.iam.application;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/** Account governance decisions (blocking); Keycloak remains the enforcement point. */
public interface AccountStore {
  record Decision(
      String subjectId,
      String username,
      boolean blocked,
      String reason,
      long version,
      Instant updatedAt,
      String updatedBy) {}

  Optional<Decision> find(String subjectId);

  Map<String, Decision> findAll(Collection<String> subjectIds);

  /** Creates the row when absent and locks it, so concurrent decisions are serialized. */
  Decision lock(String subjectId, String username);

  void save(Decision decision);
}

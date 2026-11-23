package br.pucrs.pulsepass.iam.application;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Desired identity-provider state per subject and attribute. A new decision increments the version;
 * the worker applies the latest version and records which version reached Keycloak.
 */
public interface ProviderSyncStore {
  enum Attribute {
    ROLE_ORGANIZADOR,
    ENABLED
  }

  record Task(String subjectId, Attribute attribute, boolean desired, long version, int attempts) {}

  record State(
      String subjectId,
      Attribute attribute,
      boolean desired,
      long version,
      long appliedVersion,
      int attempts,
      String lastError) {}

  /** Must run inside the transaction that took the governance decision. */
  void desire(String subjectId, Attribute attribute, boolean desired);

  /** Leases due tasks, optionally for one subject; leased tasks are invisible to other workers. */
  List<Task> claim(String subjectId, int limit, Duration lease);

  /** Marks the task version as applied; a terminal error explains why it cannot be applied. */
  void succeeded(Task task, String terminalError);

  /** Schedules a retry when the task version is still the latest decision. */
  void failed(Task task, String error, Duration retryIn);

  Map<String, State> states(Collection<String> subjectIds, Attribute attribute);
}

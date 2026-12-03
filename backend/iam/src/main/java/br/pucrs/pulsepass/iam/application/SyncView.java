package br.pucrs.pulsepass.iam.application;

/**
 * Whether the latest decision reached Keycloak. The interface only reports a grant as complete
 * after APPLIED; RETRYING keeps the decision durable while the provider is unavailable.
 */
public record SyncView(String state, boolean desired, int attempts, String lastError) {
  public static SyncView of(ProviderSyncStore.State state) {
    if (state == null) return null;
    String value;
    if (state.appliedVersion() >= state.version())
      value = state.lastError() == null ? "APPLIED" : "FAILED";
    else value = state.attempts() > 0 ? "RETRYING" : "PENDING";
    return new SyncView(value, state.desired(), state.attempts(), state.lastError());
  }
}

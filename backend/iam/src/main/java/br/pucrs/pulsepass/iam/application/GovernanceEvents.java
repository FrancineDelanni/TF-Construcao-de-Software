package br.pucrs.pulsepass.iam.application;

/** Domain events for other services, written to the outbox in the decision transaction. */
public interface GovernanceEvents {
  String TOPIC = "pulsepass.iam.events.v1";

  /** {@code change} is activated, updated, suspended or removed. */
  void organizerChanged(OrganizerStore.Organizer organizer, String change);
}

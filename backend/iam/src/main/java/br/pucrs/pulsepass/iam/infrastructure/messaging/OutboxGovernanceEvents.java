package br.pucrs.pulsepass.iam.infrastructure.messaging;

import br.pucrs.pulsepass.common.messaging.Outbox;
import br.pucrs.pulsepass.iam.application.GovernanceEvents;
import br.pucrs.pulsepass.iam.application.OrganizerStore;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * organizer.* events on {@value GovernanceEvents#TOPIC}, keyed by organizer. The payload carries
 * only identifiers and status: registration data (document, contact) never leaves IAM.
 */
@Component
public class OutboxGovernanceEvents implements GovernanceEvents {
  private final Outbox outbox;

  public OutboxGovernanceEvents(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void organizerChanged(OrganizerStore.Organizer organizer, String change) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("organizerId", organizer.id());
    payload.put("subjectId", organizer.subjectId());
    payload.put("status", organizer.status().name());
    payload.put("version", organizer.version());
    outbox.add(
        TOPIC,
        "organizer." + change,
        "organizer",
        organizer.id(),
        organizer.version(),
        payload);
  }
}

package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.DomainViolation;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Registers the demonstration organizers of the realm seed. It only creates a registration for a
 * subject that never had one, so a later suspension or removal by the Admin is never undone.
 */
@Service
public class GovernanceBootstrap {
  static final Actor BOOTSTRAP = new Actor("iam-bootstrap", "iam-bootstrap");
  private static final Logger LOG = LoggerFactory.getLogger(GovernanceBootstrap.class);
  private final GovernanceProperties properties;
  private final IdentityProvider identity;
  private final OrganizerStore organizers;
  private final OrganizerService service;
  private volatile boolean done;

  public GovernanceBootstrap(
      GovernanceProperties properties,
      IdentityProvider identity,
      OrganizerStore organizers,
      OrganizerService service) {
    this.properties = properties;
    this.identity = identity;
    this.organizers = organizers;
    this.service = service;
  }

  public boolean done() {
    return done;
  }

  /** Throws while Keycloak is unavailable; the worker calls it again until it completes. */
  public void run() {
    if (done) return;
    for (var seed : properties.bootstrapOrganizers()) {
      var account = identity.accountByUsername(seed.username());
      if (account.isEmpty()) {
        LOG.info("Conta de bootstrap {} ausente no Keycloak; ignorada", seed.username());
        continue;
      }
      if (organizers.anyForSubject(account.get().id())) continue;
      try {
        service.register(
            BOOTSTRAP,
            Origin.INTERNAL,
            account.get().id(),
            new OrganizerService.ProfileInput(
                seed.displayName(), seed.document(), seed.contactEmail(), seed.phone()));
        LOG.info("Organizador de demonstração {} cadastrado", seed.username());
      } catch (IamException | DomainViolation rejected) {
        LOG.warn("Bootstrap de {} não aplicado: {}", seed.username(), rejected.getMessage());
      }
    }
    done = true;
  }
}

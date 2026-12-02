package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.ORGANIZER_REGISTERED;
import static org.junit.jupiter.api.Assertions.*;

import br.pucrs.pulsepass.iam.application.OrganizerService.ProfileInput;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties.BootstrapOrganizer;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The realm seed registers demonstration organizers without ever undoing an Admin decision. */
class GovernanceBootstrapTest {
  private GovernanceFakes.World world;

  @BeforeEach
  void setUp() {
    world = new GovernanceFakes.World();
    world.identity.add("sub-maria", "maria", "Cliente");
  }

  private GovernanceBootstrap seeded(BootstrapOrganizer... seeds) {
    var properties = new GovernanceProperties(null, null, null, null, null, List.of(seeds));
    return new GovernanceBootstrap(
        properties, world.identity, world.organizerStore, world.organizers);
  }

  private static BootstrapOrganizer maria() {
    return new BootstrapOrganizer(
        "maria", "Pulse Produções", "11.222.333/0001-81", "contato@pulse.example", null);
  }

  @Test
  void registersTheSeededOrganizerOnceAndGrantsTheRole() {
    var bootstrap = seeded(maria());
    assertFalse(bootstrap.done());
    bootstrap.run();
    assertTrue(bootstrap.done());

    var registered = world.organizerStore.currentForSubject("sub-maria").orElseThrow();
    assertEquals(OrganizerStatus.ACTIVE, registered.status());
    assertEquals("iam-bootstrap", world.auditStore.last(ORGANIZER_REGISTERED).actorId());
    assertTrue(world.identity.roles.get("sub-maria").contains("Organizador"));

    bootstrap.run();
    assertEquals(1, world.organizerStore.rows.size());
  }

  @Test
  void missingAccountsAndRejectedSeedsDoNotStopTheBootstrap() {
    var absent =
        new BootstrapOrganizer("ninguem", "Sem Conta", "52998224725", "x@pulse.example", null);
    var invalid = new BootstrapOrganizer("maria", "Pulse", "123", "contato@pulse.example", null);
    var bootstrap = seeded(absent, invalid);
    bootstrap.run();
    assertTrue(bootstrap.done());
    assertTrue(world.organizerStore.rows.isEmpty());
  }

  @Test
  void aRemovedOrganizerIsNeverRegisteredAgain() {
    var id =
        world.organizers
            .register(
                world.admin,
                world.origin,
                "sub-maria",
                new ProfileInput(
                    "Pulse Produções", "11.222.333/0001-81", "contato@pulse.example", null))
            .id();
    world.organizers.remove(world.admin, world.origin, id, "Encerrou atividades");

    seeded(maria()).run();

    assertEquals(OrganizerStatus.REMOVED, world.organizers.get(id).status());
    assertEquals(1, world.organizerStore.rows.size());
  }

  @Test
  void keepsTryingWhileKeycloakIsUnavailable() {
    world.identity.unavailable = true;
    var bootstrap = seeded(maria());
    assertThrows(IdentityProvider.Unavailable.class, bootstrap::run);
    assertFalse(bootstrap.done());

    world.identity.unavailable = false;
    bootstrap.run();
    assertTrue(bootstrap.done());
    assertTrue(world.organizerStore.currentForSubject("sub-maria").isPresent());
  }
}
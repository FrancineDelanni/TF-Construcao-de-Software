package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;
import static br.pucrs.pulsepass.iam.application.ProviderSyncStore.Attribute.ROLE_ORGANIZADOR;
import static org.junit.jupiter.api.Assertions.*;

import br.pucrs.pulsepass.iam.application.OrganizerService.ProfileInput;
import br.pucrs.pulsepass.iam.domain.DomainViolation;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OrganizerServiceTest {
  private GovernanceFakes.World world;
  private final ProfileInput profile =
      new ProfileInput("Pulse Produções", "11.222.333/0001-81", "contato@pulse.example", null);

  @BeforeEach
  void setUp() {
    world = new GovernanceFakes.World();
    world.identity.add("sub-org", "maria", "Cliente");
    world.identity.add("sub-other", "joao", "Cliente");
  }

  private OrganizerView register() {
    return world.organizers.register(world.admin, world.origin, "sub-org", profile);
  }

  private int status(Runnable action) {
    return assertThrows(IamException.class, action::run).status();
  }

  @Test
  void registrationCommitsDecisionEventAuditAndGrantsTheRoleInKeycloak() {
    var view = register();
    assertEquals(OrganizerStatus.ACTIVE, view.status());
    assertEquals(1, view.version());
    assertEquals("maria", view.username());
    assertEquals("11.222.333/0001-81", view.document());
    assertEquals("admin", view.createdBy());
    assertEquals("APPLIED", view.roleSync().state());
    assertTrue(view.roleSync().desired());
    assertTrue(world.identity.roles.get("sub-org").contains("Organizador"));
    assertEquals(java.util.List.of("activated"), world.events.changes);
    var audit = world.auditStore.last(ORGANIZER_REGISTERED);
    assertEquals("sub-admin", audit.actorId());
    assertEquals("sub-org", audit.subjectId());
    assertEquals("203.0.113.10", audit.ipAddress());
    assertEquals(view.id().toString(), audit.targetId());
    assertTrue(world.auditStore.actions().contains(PROVIDER_ROLE_GRANTED));
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void registrationRejectsUnknownBlockedDuplicatedAndInvalidAccounts() {
    assertEquals(
        404, status(() -> world.organizers.register(world.admin, world.origin, "sub-none", profile)));
    assertEquals(
        400, status(() -> world.organizers.register(world.admin, world.origin, "../users", profile)));
    var invalid = new ProfileInput("Pulse", "123", "contato@pulse.example", null);
    assertEquals(
        DomainViolation.Kind.INVALID,
        assertThrows(
                DomainViolation.class,
                () -> world.organizers.register(world.admin, world.origin, "sub-org", invalid))
            .kind());
    assertEquals(400, status(() -> world.organizers.register(world.admin, world.origin, "sub-org", null)));
    register();
    assertEquals(409, status(this::register));
    var sameDocument =
        new ProfileInput("Outra", "11222333000181", "outra@pulse.example", null);
    assertEquals(
        409,
        status(() -> world.organizers.register(world.admin, world.origin, "sub-other", sameDocument)));
    world.accountStore.save(
        new AccountStore.Decision("sub-other", "joao", true, "fraude", 1, null, "admin"));
    var other = new ProfileInput("Outra", "52998224725", "outra@pulse.example", null);
    assertEquals(
        409, status(() -> world.organizers.register(world.admin, world.origin, "sub-other", other)));
    assertEquals(1, world.organizerStore.rows.size());
  }

  @Test
  void suspensionRevokesRoleAndReactivationGrantsItAgain() {
    var id = register().id();
    var suspended = world.organizers.suspend(world.admin, world.origin, id, " Denúncia de fraude ");
    assertEquals(OrganizerStatus.SUSPENDED, suspended.status());
    assertEquals("Denúncia de fraude", suspended.statusReason());
    assertEquals(2, suspended.version());
    assertFalse(world.identity.roles.get("sub-org").contains("Organizador"));
    assertEquals("Denúncia de fraude", world.auditStore.last(ORGANIZER_SUSPENDED).reason());
    assertEquals(
        DomainViolation.Kind.CONFLICT,
        assertThrows(
                DomainViolation.class,
                () -> world.organizers.suspend(world.admin, world.origin, id, "de novo"))
            .kind());
    var active = world.organizers.reactivate(world.admin, world.origin, id);
    assertEquals(OrganizerStatus.ACTIVE, active.status());
    assertNull(active.statusReason());
    assertTrue(world.identity.roles.get("sub-org").contains("Organizador"));
    assertEquals(java.util.List.of("activated", "suspended", "activated"), world.events.changes);
    assertEquals(
        java.util.List.of(1L, 2L, 3L),
        world.events.organizers.stream().map(OrganizerStore.Organizer::version).toList());
  }

  @Test
  void suspensionRequiresReasonAndUnknownOrganizerIsNotFound() {
    var id = register().id();
    assertThrows(
        DomainViolation.class, () -> world.organizers.suspend(world.admin, world.origin, id, " "));
    assertEquals(
        404,
        status(() -> world.organizers.suspend(world.admin, world.origin, UUID.randomUUID(), "x")));
    assertEquals(404, status(() -> world.organizers.get(UUID.randomUUID())));
  }

  @Test
  void reactivationWaitsForTheAccountToBeUnblocked() {
    var id = register().id();
    world.organizers.suspend(world.admin, world.origin, id, "Revisão cadastral");
    world.accountStore.save(
        new AccountStore.Decision("sub-org", "maria", true, "abuso", 1, null, "admin"));
    assertEquals(409, status(() -> world.organizers.reactivate(world.admin, world.origin, id)));
    assertEquals(OrganizerStatus.SUSPENDED, world.organizers.get(id).status());
  }

  @Test
  void removalIsTerminalAndAllowsANewRegistrationLater() {
    var id = register().id();
    var removed = world.organizers.remove(world.admin, world.origin, id, "Encerrou atividades");
    assertEquals(OrganizerStatus.REMOVED, removed.status());
    assertFalse(world.identity.roles.get("sub-org").contains("Organizador"));
    assertThrows(
        DomainViolation.class,
        () -> world.organizers.remove(world.admin, world.origin, id, "de novo"));
    assertThrows(
        DomainViolation.class, () -> world.organizers.update(world.admin, world.origin, id, profile));
    var again = register();
    assertNotEquals(id, again.id());
    assertEquals(again.id(), world.organizers.mine("sub-org").orElseThrow().id());
  }

  @Test
  void updateRecordsChangedFieldsWithoutPersonalValues() {
    var id = register().id();
    var changed =
        new ProfileInput("Pulse Produções Ltda", "11222333000181", "novo@pulse.example", "51 3000-0000");
    var updated = world.organizers.update(world.admin, world.origin, id, changed);
    assertEquals("Pulse Produções Ltda", updated.displayName());
    assertEquals(2, updated.version());
    var audit = world.auditStore.last(ORGANIZER_UPDATED);
    assertTrue(audit.details().contains("displayName,contactEmail,phone"));
    assertFalse(audit.details().contains("novo@pulse.example"));
    assertEquals("updated", world.events.changes.getLast());
    assertEquals("nenhum", OrganizerService.changedFields(
        br.pucrs.pulsepass.iam.domain.OrganizerProfile.of("Pulse", "52998224725", "a@b.co", null),
        br.pucrs.pulsepass.iam.domain.OrganizerProfile.of("Pulse", "52998224725", "a@b.co", null)));
  }

  @Test
  void updateRejectsDocumentOfAnotherOrganizer() {
    var first = register().id();
    world.organizers.register(
        world.admin,
        world.origin,
        "sub-other",
        new ProfileInput("Outra", "52998224725", "outra@pulse.example", null));
    var stolen = new ProfileInput("Pulse", "529.982.247-25", "contato@pulse.example", null);
    assertEquals(409, status(() -> world.organizers.update(world.admin, world.origin, first, stolen)));
  }

  @Test
  void keycloakOutageKeepsTheDecisionDurableUntilTheWorkerApplies() {
    var id = register().id();
    world.identity.unavailable = true;
    var suspended = world.organizers.suspend(world.admin, world.origin, id, "Auditoria");
    assertEquals(OrganizerStatus.SUSPENDED, suspended.status());
    assertEquals("RETRYING", suspended.roleSync().state());
    assertEquals(1, world.auditStore.actions().stream().filter(PROVIDER_SYNC_FAILED::equals).count());
    world.syncStore.elapse();
    assertEquals(1, world.sync.processDue());
    assertEquals(1, world.auditStore.actions().stream().filter(PROVIDER_SYNC_FAILED::equals).count());
    world.identity.unavailable = false;
    world.syncStore.elapse();
    assertEquals(1, world.sync.processDue());
    assertEquals("APPLIED", world.organizers.get(id).roleSync().state());
    assertFalse(world.identity.roles.get("sub-org").contains("Organizador"));
    assertEquals(0, world.sync.processDue());
  }

  @Test
  void listAndOwnRegistrationExposeRoleSynchronization() {
    var id = register().id();
    assertEquals(1, world.organizers.list(null).size());
    assertEquals(1, world.organizers.list(OrganizerStatus.ACTIVE).size());
    assertTrue(world.organizers.list(OrganizerStatus.SUSPENDED).isEmpty());
    assertEquals(id, world.organizers.mine("sub-org").orElseThrow().id());
    assertTrue(world.organizers.mine("sub-other").isEmpty());
    assertEquals("APPLIED", world.organizers.list(null).getFirst().roleSync().state());
    assertNotNull(world.syncStore.state("sub-org", ROLE_ORGANIZADOR));
  }

}

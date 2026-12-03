package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;
import static org.junit.jupiter.api.Assertions.*;

import br.pucrs.pulsepass.iam.application.AccountService.AccountView;
import br.pucrs.pulsepass.iam.application.OrganizerService.ProfileInput;
import br.pucrs.pulsepass.iam.domain.DomainViolation;
import br.pucrs.pulsepass.iam.domain.OrganizerPolicy;
import br.pucrs.pulsepass.iam.infrastructure.persistence.SessionStore;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** US-41: blocking and unblocking accounts, over the in-memory ports of {@link GovernanceFakes}. */
class AccountServiceTest {
  private GovernanceFakes.World world;

  @BeforeEach
  void setUp() {
    world = new GovernanceFakes.World();
    world.identity.add("sub-admin", "admin", "Admin");
    world.identity.add("sub-cli", "maria", "Cliente");
    world.identity.add("sub-org", "joao", "Cliente");
  }

  private int status(Runnable action) {
    return assertThrows(IamException.class, action::run).status();
  }

  private static AccountView byId(List<AccountView> views, String id) {
    return views.stream().filter(view -> view.subjectId().equals(id)).findFirst().orElseThrow();
  }

  private static List<String> ids(List<AccountView> views) {
    return views.stream().map(AccountView::subjectId).toList();
  }

  @Test
  void blockingEndsSessionsDisablesTheAccountAndLeavesAnAuditTrail() {
    var view = world.accounts.block(world.admin, world.origin, "sub-cli", "  Fraude em compra  ");
    assertEquals("sub-cli", view.subjectId());
    assertEquals("maria", view.username());
    assertTrue(view.blocked());
    assertEquals("Fraude em compra", view.blockReason());
    assertEquals(List.of("Cliente"), view.roles());
    assertNull(view.organizerStatus());
    assertEquals("APPLIED", view.sync().state());
    assertFalse(view.sync().desired());
    assertEquals(List.of("sub-cli"), world.sessions.revoked);
    assertFalse(world.identity.accounts.get("sub-cli").enabled());
    assertTrue(world.identity.calls.containsAll(List.of("disable:sub-cli", "logout:sub-cli")));
    var audit = world.auditStore.last(ACCOUNT_BLOCKED);
    assertEquals("sub-admin", audit.actorId());
    assertEquals("sub-cli", audit.subjectId());
    assertEquals("maria", audit.subjectName());
    assertEquals("account", audit.targetType());
    assertEquals("sub-cli", audit.targetId());
    assertEquals("Fraude em compra", audit.reason());
    assertEquals("203.0.113.10", audit.ipAddress());
    assertTrue(world.auditStore.actions().contains(PROVIDER_ACCOUNT_DISABLED));
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void unblockingEnablesTheAccountAgainAndClearsTheReason() {
    world.accounts.block(world.admin, world.origin, "sub-cli", "Chargeback");
    var view = world.accounts.unblock(world.admin, world.origin, "sub-cli");
    assertFalse(view.blocked());
    assertNull(view.blockReason());
    assertEquals("APPLIED", view.sync().state());
    assertTrue(view.sync().desired());
    assertTrue(world.identity.accounts.get("sub-cli").enabled());
    assertTrue(world.identity.calls.contains("enable:sub-cli"));
    assertEquals(List.of("sub-cli"), world.sessions.revoked);
    assertEquals(
        List.of(ACCOUNT_BLOCKED, ACCOUNT_UNBLOCKED),
        world.auditStore.actions().stream().filter(action -> action.startsWith("ACCOUNT_")).toList());
    assertTrue(world.auditStore.actions().contains(PROVIDER_ACCOUNT_ENABLED));
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void blockingValidatesTheRequestBeforeDecidingAnything() {
    assertThrows(
        DomainViolation.class,
        () -> world.accounts.block(world.admin, world.origin, "sub-cli", " "));
    assertThrows(
        DomainViolation.class,
        () -> world.accounts.block(world.admin, world.origin, "sub-cli", null));
    String tooLong = "x".repeat(OrganizerPolicy.MAX_REASON + 1);
    assertThrows(
        DomainViolation.class,
        () -> world.accounts.block(world.admin, world.origin, "sub-cli", tooLong));
    assertEquals(
        400, status(() -> world.accounts.block(world.admin, world.origin, "../users", "Fraude")));
    assertEquals(400, status(() -> world.accounts.block(world.admin, world.origin, null, "Fraude")));
    assertEquals(
        409, status(() -> world.accounts.block(world.admin, world.origin, "sub-admin", "Fraude")));
    assertEquals(
        404, status(() -> world.accounts.block(world.admin, world.origin, "sub-none", "Fraude")));
    world.identity.add("sub-root", "root", "Admin");
    assertEquals(
        409, status(() -> world.accounts.block(world.admin, world.origin, "sub-root", "Fraude")));
    assertTrue(world.accountStore.rows.isEmpty());
    assertTrue(world.sessions.revoked.isEmpty());
    assertTrue(world.auditStore.actions().isEmpty());
  }

  @Test
  void repeatedDecisionsAndUnknownAccountsAreRejected() {
    assertEquals(409, status(() -> world.accounts.unblock(world.admin, world.origin, "sub-cli")));
    world.accounts.block(world.admin, world.origin, "sub-cli", "Fraude");
    assertEquals(
        409, status(() -> world.accounts.block(world.admin, world.origin, "sub-cli", "Fraude")));
    assertEquals(1, world.auditStore.actions().stream().filter(ACCOUNT_BLOCKED::equals).count());
    assertEquals(400, status(() -> world.accounts.unblock(world.admin, world.origin, "../users")));
    assertEquals(404, status(() -> world.accounts.unblock(world.admin, world.origin, "sub-none")));
  }

  @Test
  void blockingStillWorksWhenTheSessionStoreIsDown() {
    var failing =
        new SessionStore(null, null) {
          @Override
          public int deleteAllFor(String sub) {
            throw new IllegalStateException("redis indisponível");
          }
        };
    var service =
        new AccountService(
            world.identity,
            world.accountStore,
            world.organizerStore,
            world.sync,
            world.audit,
            failing,
            world.transactions);
    var view = service.block(world.admin, world.origin, "sub-cli", "Fraude");
    assertTrue(view.blocked());
    assertFalse(world.identity.accounts.get("sub-cli").enabled());
    assertTrue(world.identity.calls.contains("logout:sub-cli"));
  }

  @Test
  void nothingIsDecidedWhileKeycloakIsUnavailable() {
    world.identity.unavailable = true;
    assertThrows(
        IdentityProvider.Unavailable.class,
        () -> world.accounts.block(world.admin, world.origin, "sub-cli", "Fraude"));
    assertThrows(
        IdentityProvider.Unavailable.class, () -> world.accounts.search("maria", 0, 10));
    assertTrue(world.accountStore.rows.isEmpty());
    assertTrue(world.auditStore.actions().isEmpty());
  }

  @Test
  void searchCombinesProviderAccountsWithDecisionsRolesAndOrganizerStatus() {
    world.organizers.register(
        world.admin,
        world.origin,
        "sub-org",
        new ProfileInput("Pulse Produções", "11.222.333/0001-81", "contato@pulse.example", null));
    world.accounts.block(world.admin, world.origin, "sub-cli", "Fraude");
    var all = world.accounts.search(null, -5, 1000);
    assertEquals(List.of("sub-admin", "sub-cli", "sub-org"), ids(all));

    var maria = byId(all, "sub-cli");
    assertEquals("maria Demo", maria.name());
    assertEquals("maria@pulsepass.invalid", maria.email());
    assertFalse(maria.enabled());
    assertTrue(maria.blocked());
    assertEquals("Fraude", maria.blockReason());
    assertEquals(List.of("Cliente"), maria.roles());
    assertNull(maria.organizerStatus());
    assertEquals("APPLIED", maria.sync().state());

    var joao = byId(all, "sub-org");
    assertTrue(joao.enabled());
    assertFalse(joao.blocked());
    assertNull(joao.blockReason());
    assertEquals(List.of("Cliente", "Organizador"), joao.roles());
    assertEquals("ACTIVE", joao.organizerStatus());
    assertNull(joao.sync());

    assertEquals(List.of("Admin"), byId(all, "sub-admin").roles());
  }

  @Test
  void searchFiltersByTextAndPagesTheProviderResults() {
    assertEquals(List.of("sub-cli"), ids(world.accounts.search("  maria ", 0, 10)));
    assertEquals(List.of("sub-cli"), ids(world.accounts.search("", 1, 1)));
    assertTrue(world.accounts.search("ninguem", 0, 10).isEmpty());
  }

  @Test
  void searchPageSizeIsBounded() {
    for (int i = 0; i < 60; i++) world.identity.add("sub-bulk-" + i, "bulk" + i, "Cliente");
    assertEquals(AccountService.MAX_PAGE, world.accounts.search("bulk", 0, 1000).size());
    assertEquals(1, world.accounts.search("bulk", 0, 0).size());
    assertEquals(2, world.accounts.search("bulk", -3, 2).size());
    assertEquals(5, world.accounts.search("bulk", 55, 1000).size());
  }
}
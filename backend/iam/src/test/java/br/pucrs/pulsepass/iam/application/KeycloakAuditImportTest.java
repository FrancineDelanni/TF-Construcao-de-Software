package br.pucrs.pulsepass.iam.application;

import static org.junit.jupiter.api.Assertions.*;

import br.pucrs.pulsepass.iam.application.IdentityProvider.ProviderEvent;
import br.pucrs.pulsepass.iam.infrastructure.config.GovernanceProperties;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** US-07: credential events of the provider are imported once, in order, with a safe cursor. */
class KeycloakAuditImportTest {
  private static final long T0 = 1_700_000_000_000L;
  private GovernanceFakes.World world;
  private KeycloakAuditImport importer;

  @BeforeEach
  void setUp() {
    world = new GovernanceFakes.World();
    importer =
        new KeycloakAuditImport(
            world.identity,
            world.audit,
            new GovernanceProperties(null, null, null, null, null, null));
  }

  private static ProviderEvent login(String id, long time) {
    return new ProviderEvent(
        id,
        time,
        "LOGIN",
        "pulsepass-web",
        "sub-cli",
        "session-1",
        "198.51.100.7",
        null,
        Map.of("username", "maria", "auth_method", "openid-connect"));
  }

  private static ProviderEvent register(String id, long time) {
    return new ProviderEvent(
        id,
        time,
        "REGISTER",
        "pulsepass-web",
        "sub-new",
        null,
        "198.51.100.9",
        null,
        Map.of("username", "novo"));
  }

  @Test
  void importsProviderEventsOnceAndAdvancesTheCursor() {
    world.identity.events.add(login("e1", T0));
    world.identity.events.add(
        new ProviderEvent(
            "e2",
            T0 + 1_000,
            "LOGIN_ERROR",
            "pulsepass-web",
            null,
            null,
            "198.51.100.8",
            "invalid_user_credentials",
            Map.of("username", "maria")));

    assertEquals(2, importer.importPending());
    assertEquals(T0 + 1_000, world.auditStore.importCursor("keycloak"));

    var ok = world.auditStore.last("LOGIN");
    assertEquals("KEYCLOAK", ok.source());
    assertEquals("SUCCESS", ok.outcome());
    assertEquals("sub-cli", ok.subjectId());
    assertEquals("maria", ok.subjectName());
    assertEquals("198.51.100.7", ok.ipAddress());
    assertEquals("keycloak:e1", ok.sourceEventId());
    assertTrue(ok.details().contains("openid-connect"));

    var failed = world.auditStore.last("LOGIN_ERROR");
    assertEquals("FAILURE", failed.outcome());
    assertEquals("invalid_user_credentials", failed.reason());
    assertNull(failed.actorId());
    assertEquals("maria", failed.actorName());

    // The second pass re-reads the overlap window, but nothing is duplicated.
    assertEquals(0, importer.importPending());
    assertEquals(2, world.auditStore.links.size());
    assertEquals(2, world.identity.eventQueries.size());
    assertNull(world.identity.eventQueries.get(0));
    assertEquals(
        T0 + 1_000 - KeycloakAuditImport.OVERLAP_MS, world.identity.eventQueries.get(1).longValue());
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void importsNewEventsAfterTheCursorAndKeepsTheCursorWhenThereIsNothingNew() {
    world.identity.events.add(login("e1", T0));
    assertEquals(1, importer.importPending());
    assertEquals(0, importer.importPending());
    assertEquals(T0, world.auditStore.importCursor("keycloak"));

    world.identity.events.add(register("e2", T0 + 5_000));
    assertEquals(1, importer.importPending());
    assertEquals(T0 + 5_000, world.auditStore.importCursor("keycloak"));
    assertEquals(List.of("LOGIN", "REGISTER"), world.auditStore.actions());
  }

  @Test
  void readsEveryPageOfAWindowBeforeMovingTheCursor() {
    int total = KeycloakAuditImport.PAGE + 50;
    for (int i = 0; i < total; i++) world.identity.events.add(login("bulk-" + i, T0 + i));

    assertEquals(total, importer.importPending());
    assertEquals(T0 + total - 1, world.auditStore.importCursor("keycloak"));
    assertEquals(total, world.auditStore.links.size());
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void withoutEventsNothingIsImportedAndTheCursorStaysAtZero() {
    assertEquals(0, importer.importPending());
    assertEquals(0, world.auditStore.importCursor("keycloak"));
    assertTrue(world.auditStore.links.isEmpty());
  }

  @Test
  void eventsWithoutProviderIdentifierGetADeterministicDigest() {
    var first = register(null, T0);
    var blank = register("  ", T0);
    var later = register(null, T0 + 1);
    String id = KeycloakAuditImport.sourceId(first);
    assertTrue(id.startsWith("keycloak:sha256:"));
    assertEquals(id, KeycloakAuditImport.sourceId(blank));
    assertNotEquals(id, KeycloakAuditImport.sourceId(later));
    assertEquals("keycloak:abc", KeycloakAuditImport.sourceId(login("abc", T0)));
    assertTrue(
        KeycloakAuditImport.sourceId(
                new ProviderEvent(null, T0, "LOGOUT", null, null, null, null, null, null))
            .startsWith("keycloak:sha256:"));
  }

  @Test
  void errorEventsBecomeFailuresEvenWithoutAProviderError() {
    var failure =
        KeycloakAuditImport.toAudit(
            new ProviderEvent(
                "r1", T0, "REGISTER_ERROR", "pulsepass-web", null, null, null, null, null));
    assertFalse(failure.success());
    assertEquals("error", failure.reason());
    assertEquals("REGISTER_ERROR", failure.action());
    assertEquals("keycloak:r1", failure.sourceEventId());
    assertEquals(Instant.ofEpochMilli(T0), failure.occurredAt());

    var success = KeycloakAuditImport.toAudit(login("l1", T0));
    assertTrue(success.success());
    assertNull(success.reason());
    assertEquals("LOGIN", success.action());
  }
}
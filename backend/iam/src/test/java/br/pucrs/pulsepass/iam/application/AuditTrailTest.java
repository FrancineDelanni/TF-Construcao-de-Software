package br.pucrs.pulsepass.iam.application;

import static br.pucrs.pulsepass.iam.application.AuditActions.*;
import static org.junit.jupiter.api.Assertions.*;

import br.pucrs.pulsepass.iam.domain.DomainViolation;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** US-07: recording, deduplication and search over the sealed audit trail. */
class AuditTrailTest {
  private GovernanceFakes.World world;

  @BeforeEach
  void setUp() {
    world = new GovernanceFakes.World();
  }

  private static AuditEvent event(String action, Instant at) {
    return AuditEvent.iam(action)
        .at(at)
        .actor("sub-admin", "admin")
        .subject("sub-cli", "maria")
        .origin(new Origin("203.0.113.10", "JUnit"))
        .build();
  }

  @Test
  void importedEventsNeedASourceIdentifierAndAreRecordedOnlyOnce() {
    assertThrows(
        IllegalArgumentException.class, () -> world.audit.importOnce(AuditEvent.iam("X").build()));
    var imported = AuditEvent.keycloak("LOGIN").sourceEvent("keycloak:1").build();
    assertTrue(world.audit.importOnce(imported));
    assertFalse(world.audit.importOnce(imported));
    assertEquals(1, world.auditStore.links.size());
    assertTrue(world.audit.verify().valid());
  }

  @Test
  void quietRecordingSwallowsStoreFailuresButRegularRecordingDoesNot() {
    world.auditStore.failInserts = true;
    assertDoesNotThrow(() -> world.audit.recordQuietly(event(SESSION_STARTED, Instant.now())));
    assertThrows(
        IllegalStateException.class, () -> world.audit.record(event(SESSION_STARTED, Instant.now())));
    assertTrue(world.auditStore.links.isEmpty());

    world.auditStore.failInserts = false;
    world.audit.recordQuietly(event(SESSION_ENDED, Instant.now()));
    assertEquals(List.of(SESSION_ENDED), world.auditStore.actions());
  }

  @Test
  void searchPagesResultsAndFlagsWhenThereIsMore() {
    Instant base = Instant.parse("2026-12-01T12:00:00Z");
    for (int i = 0; i < 3; i++) world.audit.record(event("ACTION_" + i, base.plusSeconds(i)));

    var first = world.audit.search(new AuditQuery(null, null, null, null, null, 0, 2));
    assertEquals(2, first.items().size());
    assertTrue(first.hasMore());
    assertEquals("ACTION_2", first.items().getFirst().action());

    var second = world.audit.search(new AuditQuery(null, null, null, null, null, 1, 2));
    assertEquals(1, second.items().size());
    assertFalse(second.hasMore());
    assertEquals(1, second.page());
    assertEquals(2, second.size());

    var filtered = world.audit.search(new AuditQuery(" maria ", "ACTION_1", "IAM", null, null, 0, 10));
    assertEquals(1, filtered.items().size());
    assertEquals("ACTION_1", filtered.items().getFirst().action());
    assertTrue(
        world.audit
            .search(new AuditQuery("ninguem", null, null, null, null, 0, 10))
            .items()
            .isEmpty());
  }

  @Test
  void queryNormalizesItsFiltersAndRejectsAnInvertedPeriod() {
    var query = new AuditQuery("  ", " LOGIN ", "", null, null, -1, 1000);
    assertNull(query.user());
    assertEquals("LOGIN", query.action());
    assertNull(query.source());
    assertEquals(0, query.page());
    assertEquals(AuditQuery.MAX_SIZE, query.size());
    assertEquals(1, new AuditQuery(null, null, null, null, null, 0, 0).size());

    Instant moment = Instant.parse("2026-12-01T12:00:00Z");
    assertThrows(
        DomainViolation.class, () -> new AuditQuery(null, null, null, moment, moment, 0, 10));
    assertDoesNotThrow(() -> new AuditQuery(null, null, null, moment, moment.plusSeconds(1), 0, 10));
  }

  @Test
  void eventDetailsAreBoundedAndStrippedOfControlCharacters() {
    var built =
        AuditEvent.iam("TEST")
            .actor("sub-admin", null)
            .detail("note", "linha1\nlinha2")
            .detail("empty", null)
            .detail("long", "x".repeat(500))
            .build();
    assertEquals("linha1 linha2", built.details().get("note"));
    assertFalse(built.details().containsKey("empty"));
    assertEquals(300, built.details().get("long").length());
    assertEquals("SUCCESS", built.outcome());
    assertEquals("FAILURE", AuditEvent.iam("TEST").failure("motivo").build().outcome());
    assertThrows(IllegalArgumentException.class, () -> AuditEvent.iam(" ").build());
  }
}
package br.pucrs.pulsepass.iam.domain;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuditChainTest {
  private final AuditChain chain = new AuditChain(new byte[32]);

  static AuditEntry entry(String action, String actorName, String details) {
    return new AuditEntry(
        UUID.randomUUID(),
        Instant.parse("2026-11-23T12:00:00.123Z"),
        "IAM",
        action,
        "SUCCESS",
        "sub-admin",
        actorName,
        "sub-org",
        "organizador",
        "organizer",
        UUID.randomUUID().toString(),
        "203.0.113.10",
        "Mozilla/5.0",
        null,
        details,
        null);
  }

  private List<AuditChain.Link> sealed(int size) {
    var links = new ArrayList<AuditChain.Link>();
    String previous = AuditChain.GENESIS;
    for (int i = 1; i <= size; i++) {
      var entry = entry("ACTION_" + i, "admin", "{\"version\":\"" + i + "\"}");
      String hash = chain.seal(previous, entry);
      links.add(new AuditChain.Link(i, previous, hash, entry));
      previous = hash;
    }
    return links;
  }

  private AuditChain.Verification verify(List<AuditChain.Link> links, String head) {
    var verifier = chain.verifier();
    links.forEach(verifier::accept);
    return verifier.finish(head);
  }

  @Test
  void sealIsDeterministicAndDependsOnKeyPreviousSealAndContent() {
    var entry = entry("ORGANIZER_SUSPENDED", "admin", "{}");
    String seal = chain.seal(AuditChain.GENESIS, entry);
    assertTrue(seal.matches("[0-9a-f]{64}"));
    assertEquals(seal, chain.seal(AuditChain.GENESIS, entry));
    assertNotEquals(seal, chain.seal("1".repeat(64), entry));
    byte[] other = new byte[32];
    other[0] = 1;
    assertNotEquals(seal, new AuditChain(other).seal(AuditChain.GENESIS, entry));
    assertNotEquals(
        seal,
        chain.seal(
            AuditChain.GENESIS,
            new AuditEntry(
                entry.id(), entry.occurredAt(), "IAM", "ORGANIZER_SUSPENDED", "FAILURE",
                entry.actorId(), entry.actorName(), entry.subjectId(), entry.subjectName(),
                entry.targetType(), entry.targetId(), entry.ipAddress(), entry.userAgent(),
                null, "{}", null)));
  }

  @Test
  void lengthPrefixPreventsMovingTextBetweenFields() {
    var a = entry("A", "admin", "{}");
    var b =
        new AuditEntry(
            a.id(), a.occurredAt(), a.source(), a.action(), a.outcome(), a.actorId(),
            "admin\nsubjectName=5:other", a.subjectId(), a.subjectName(), a.targetType(),
            a.targetId(), a.ipAddress(), a.userAgent(), a.reason(), a.details(), a.sourceEventId());
    assertNotEquals(AuditChain.canonical(a), AuditChain.canonical(b));
    assertTrue(AuditChain.canonical(a).contains("reason=-\n"));
  }

  @Test
  void intactTrailIsValid() {
    var links = sealed(5);
    var result = verify(links, links.getLast().hash());
    assertTrue(result.valid());
    assertEquals(5, result.checked());
    assertNull(result.firstInvalidSeq());
    assertTrue(verify(List.of(), AuditChain.GENESIS).valid());
  }

  @Test
  void detectsChangedContent() {
    var links = sealed(4);
    var original = links.get(2);
    var e = original.entry();
    var forged =
        new AuditEntry(
            e.id(), e.occurredAt(), e.source(), e.action(), e.outcome(), e.actorId(), "intruso",
            e.subjectId(), e.subjectName(), e.targetType(), e.targetId(), e.ipAddress(),
            e.userAgent(), e.reason(), e.details(), e.sourceEventId());
    links.set(2, new AuditChain.Link(original.seq(), original.previousHash(), original.hash(), forged));
    var result = verify(links, links.getLast().hash());
    assertFalse(result.valid());
    assertEquals(3L, result.firstInvalidSeq());
    assertTrue(result.problem().contains("selo"));
  }

  @Test
  void detectsRemovedOrReorderedRecords() {
    var removed = sealed(4);
    removed.remove(1);
    var result = verify(removed, removed.getLast().hash());
    assertFalse(result.valid());
    assertEquals(3L, result.firstInvalidSeq());
    var reordered = sealed(3);
    var first = reordered.removeFirst();
    reordered.add(first);
    assertFalse(verify(reordered, reordered.getLast().hash()).valid());
  }

  @Test
  void detectsTruncatedTailThroughTheHead() {
    var links = sealed(3);
    String head = links.getLast().hash();
    links.removeLast();
    var result = verify(links, head);
    assertFalse(result.valid());
    assertNull(result.firstInvalidSeq());
    assertEquals(2, result.checked());
    assertTrue(result.problem().contains("cabeçalho"));
  }

  @Test
  void requiresAtLeast256BitKey() {
    assertThrows(IllegalArgumentException.class, () -> new AuditChain(new byte[31]));
    assertThrows(IllegalArgumentException.class, () -> new AuditChain(null));
    assertThrows(IllegalArgumentException.class, () -> AuditChain.fromBase64(" "));
    String encoded = Base64.getEncoder().encodeToString(new byte[32]);
    assertEquals(
        chain.seal(AuditChain.GENESIS, entry("A", "a", "{}")).length(),
        AuditChain.fromBase64(encoded).seal(AuditChain.GENESIS, entry("A", "a", "{}")).length());
  }
}

package br.pucrs.pulsepass.iam.domain;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Tamper-evident audit trail: each record is sealed with HMAC-SHA256 over the previous seal and its
 * canonical content. Changing, removing or reordering a record breaks the chain, and recomputing it
 * requires the IAM key, which the database never stores.
 */
public final class AuditChain {
  public static final String GENESIS = "0".repeat(64);
  private final SecretKeySpec key;

  public AuditChain(byte[] key) {
    if (key == null || key.length < 32)
      throw new IllegalArgumentException("AUDIT_SIGNING_KEY deve conter ao menos 32 bytes em base64");
    this.key = new SecretKeySpec(key.clone(), "HmacSHA256");
  }

  public static AuditChain fromBase64(String encoded) {
    if (encoded == null || encoded.isBlank())
      throw new IllegalArgumentException("AUDIT_SIGNING_KEY ausente");
    return new AuditChain(Base64.getDecoder().decode(encoded.strip()));
  }

  public String seal(String previousHash, AuditEntry entry) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      mac.update(previousHash.getBytes(StandardCharsets.US_ASCII));
      mac.update((byte) '\n');
      return HexFormat.of().formatHex(mac.doFinal(canonical(entry).getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException error) {
      throw new IllegalStateException("HMAC-SHA256 indisponível", error);
    }
  }

  /** Length-prefixed fields: no separator inside a value can forge another field. */
  static String canonical(AuditEntry entry) {
    var out = new StringBuilder(512);
    field(out, "id", entry.id() == null ? null : entry.id().toString());
    field(out, "occurredAt", entry.occurredAt() == null ? null : entry.occurredAt().toString());
    field(out, "source", entry.source());
    field(out, "action", entry.action());
    field(out, "outcome", entry.outcome());
    field(out, "actorId", entry.actorId());
    field(out, "actorName", entry.actorName());
    field(out, "subjectId", entry.subjectId());
    field(out, "subjectName", entry.subjectName());
    field(out, "targetType", entry.targetType());
    field(out, "targetId", entry.targetId());
    field(out, "ipAddress", entry.ipAddress());
    field(out, "userAgent", entry.userAgent());
    field(out, "reason", entry.reason());
    field(out, "details", entry.details());
    field(out, "sourceEventId", entry.sourceEventId());
    return out.toString();
  }

  private static void field(StringBuilder out, String name, String value) {
    out.append(name).append('=');
    if (value == null) out.append('-');
    else out.append(value.length()).append(':').append(value);
    out.append('\n');
  }

  public Verifier verifier() {
    return new Verifier();
  }

  /** A stored record as read back, in sequence order. */
  public record Link(long seq, String previousHash, String hash, AuditEntry entry) {}

  public record Verification(
      boolean valid, long checked, Long firstInvalidSeq, String problem, String headHash) {}

  /** Streams the records once; memory stays constant regardless of the trail size. */
  public final class Verifier {
    private String expected = GENESIS;
    private long checked;
    private Long invalidSeq;
    private String problem;

    private Verifier() {}

    public void accept(Link link) {
      if (invalidSeq != null) return;
      if (!same(link.previousHash(), expected)) {
        fail(link.seq(), "Encadeamento rompido: registro anterior ausente, removido ou reordenado.");
      } else if (!same(seal(link.previousHash(), link.entry()), link.hash())) {
        fail(link.seq(), "Conteúdo do registro não corresponde ao selo HMAC.");
      } else {
        expected = link.hash();
        checked++;
      }
    }

    public Verification finish(String headHash) {
      if (invalidSeq == null && !same(expected, headHash))
        problem = "Último selo diverge do cabeçalho: registros finais ausentes.";
      boolean valid = invalidSeq == null && problem == null;
      return new Verification(valid, checked, invalidSeq, problem, headHash);
    }

    private void fail(long seq, String reason) {
      invalidSeq = seq;
      problem = reason;
    }
  }

  private static boolean same(String a, String b) {
    return a != null
        && b != null
        && MessageDigest.isEqual(
            a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
  }
}

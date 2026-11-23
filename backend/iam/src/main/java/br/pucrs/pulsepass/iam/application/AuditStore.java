package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.AuditChain;
import br.pucrs.pulsepass.iam.domain.AuditEntry;
import java.util.List;
import java.util.function.Consumer;

/** Append-only persistence; every method participates in the caller transaction. */
public interface AuditStore {
  /** Locks the chain head; appends are serialized so each seal links to the previous one. */
  String lockHead();

  boolean hasSourceEvent(String sourceEventId);

  long insert(AuditEntry entry, String previousHash, String hash);

  void advanceHead(long seq, String hash);

  String headHash();

  /** Returns up to {@code size + 1} records so the caller can detect another page. */
  List<AuditRecord> search(AuditQuery query);

  void forEachLink(Consumer<AuditChain.Link> consumer);

  long importCursor(String source);

  void advanceImportCursor(String source, long eventTime);
}

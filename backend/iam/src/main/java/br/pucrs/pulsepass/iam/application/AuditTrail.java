package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.AuditChain;
import br.pucrs.pulsepass.iam.domain.AuditEntry;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Credential and governance audit. Governance changes record inside their own transaction (the
 * change and its audit commit together); session events record in a separate transaction.
 */
@Service
public class AuditTrail {
  private static final Logger LOG = LoggerFactory.getLogger(AuditTrail.class);
  private final AuditStore store;
  private final AuditChain chain;
  private final ObjectMapper json;
  private final TransactionTemplate tx;
  private final TransactionTemplate snapshot;

  public AuditTrail(
      AuditStore store, AuditChain chain, ObjectMapper json, PlatformTransactionManager manager) {
    this.store = store;
    this.chain = chain;
    this.json = json;
    this.tx = new TransactionTemplate(manager);
    this.snapshot = new TransactionTemplate(manager);
    snapshot.setReadOnly(true);
    snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    snapshot.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  /** Joins the current transaction when there is one. */
  public void record(AuditEvent event) {
    tx.executeWithoutResult(status -> append(event));
  }

  /** Imported provider events are deduplicated by their source identifier. */
  public boolean importOnce(AuditEvent event) {
    if (event.sourceEventId() == null)
      throw new IllegalArgumentException("Evento importado exige identificador de origem");
    return Boolean.TRUE.equals(tx.execute(status -> append(event)));
  }

  /**
   * Session events must not block authentication: the provider keeps the authoritative credential
   * events, imported by {@link KeycloakAuditImport}; IAM adds origin and session context.
   */
  public void recordQuietly(AuditEvent event) {
    try {
      record(event);
    } catch (RuntimeException error) {
      LOG.error(
          "Auditoria IAM indisponível; ação {} não registrada ({})",
          event.action(),
          error.getClass().getSimpleName());
    }
  }

  private boolean append(AuditEvent event) {
    String previous = store.lockHead();
    if (event.sourceEventId() != null && store.hasSourceEvent(event.sourceEventId())) return false;
    var entry =
        new AuditEntry(
            UUID.randomUUID(),
            event.occurredAt(),
            event.source(),
            event.action(),
            event.outcome(),
            event.actorId(),
            event.actorName(),
            event.subjectId(),
            event.subjectName(),
            event.targetType(),
            event.targetId(),
            event.ipAddress(),
            event.userAgent(),
            event.reason(),
            details(event),
            event.sourceEventId());
    String hash = chain.seal(previous, entry);
    long seq = store.insert(entry, previous, hash);
    store.advanceHead(seq, hash);
    return true;
  }

  private String details(AuditEvent event) {
    try {
      return json.writeValueAsString(
          new TreeMap<>(event.details() == null ? Map.of() : event.details()));
    } catch (JsonProcessingException error) {
      throw new IllegalArgumentException("Detalhes de auditoria inválidos", error);
    }
  }

  public AuditRecord.Page search(AuditQuery query) {
    var rows = new ArrayList<>(store.search(query));
    boolean more = rows.size() > query.size();
    if (more) rows.subList(query.size(), rows.size()).clear();
    return new AuditRecord.Page(rows, query.page(), query.size(), more);
  }

  /** Recomputes every seal over one consistent snapshot of the trail and its head. */
  public AuditChain.Verification verify() {
    return snapshot.execute(
        status -> {
          var verifier = chain.verifier();
          store.forEachLink(verifier::accept);
          return verifier.finish(store.headHash());
        });
  }

  public long importCursor(String source) {
    return store.importCursor(source);
  }

  public void advanceImportCursor(String source, long eventTime) {
    tx.executeWithoutResult(status -> store.advanceImportCursor(source, eventTime));
  }
}

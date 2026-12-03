package br.pucrs.pulsepass.iam.infrastructure.persistence;

import br.pucrs.pulsepass.iam.application.AuditQuery;
import br.pucrs.pulsepass.iam.application.AuditRecord;
import br.pucrs.pulsepass.iam.application.AuditStore;
import br.pucrs.pulsepass.iam.domain.AuditChain;
import br.pucrs.pulsepass.iam.domain.AuditEntry;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAuditStore implements AuditStore {
  private static final String ENTRY_COLUMNS =
      "id,occurred_at,source,action,outcome,actor_id,actor_name,subject_id,subject_name,"
          + "target_type,target_id,ip_address,user_agent,reason,details,source_event_id";
  private static final TypeReference<Map<String, String>> DETAILS = new TypeReference<>() {};
  private final JdbcTemplate jdbc;
  private final ObjectMapper json;

  public JdbcAuditStore(JdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public String lockHead() {
    return jdbc.queryForObject(
        "SELECT last_hash FROM iam_audit_head WHERE id=1 FOR UPDATE", String.class);
  }

  @Override
  public boolean hasSourceEvent(String sourceEventId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM iam_audit WHERE source_event_id=?)",
            Boolean.class,
            sourceEventId));
  }

  @Override
  public long insert(AuditEntry entry, String previousHash, String hash) {
    Long seq =
        jdbc.queryForObject(
            "INSERT INTO iam_audit("
                + ENTRY_COLUMNS
                + ",previous_hash,hash) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING seq",
            Long.class,
            entry.id(),
            OffsetDateTime.ofInstant(entry.occurredAt(), ZoneOffset.UTC),
            entry.source(),
            entry.action(),
            entry.outcome(),
            entry.actorId(),
            entry.actorName(),
            entry.subjectId(),
            entry.subjectName(),
            entry.targetType(),
            entry.targetId(),
            entry.ipAddress(),
            entry.userAgent(),
            entry.reason(),
            entry.details(),
            entry.sourceEventId(),
            previousHash,
            hash);
    if (seq == null) throw new IllegalStateException("Registro de auditoria sem sequência");
    return seq;
  }

  @Override
  public void advanceHead(long seq, String hash) {
    jdbc.update("UPDATE iam_audit_head SET last_seq=?, last_hash=? WHERE id=1", seq, hash);
  }

  @Override
  public String headHash() {
    return jdbc.queryForObject("SELECT last_hash FROM iam_audit_head WHERE id=1", String.class);
  }

  @Override
  public List<AuditRecord> search(AuditQuery query) {
    var where = new StringBuilder(" WHERE 1=1");
    var args = new ArrayList<Object>();
    if (query.user() != null) {
      where.append(
          " AND (subject_id=? OR actor_id=? OR lower(subject_name)=lower(?) OR lower(actor_name)=lower(?))");
      for (int i = 0; i < 4; i++) args.add(query.user());
    }
    if (query.action() != null) {
      where.append(" AND action=?");
      args.add(query.action());
    }
    if (query.source() != null) {
      where.append(" AND source=?");
      args.add(query.source());
    }
    if (query.from() != null) {
      where.append(" AND occurred_at>=?");
      args.add(OffsetDateTime.ofInstant(query.from(), ZoneOffset.UTC));
    }
    if (query.to() != null) {
      where.append(" AND occurred_at<?");
      args.add(OffsetDateTime.ofInstant(query.to(), ZoneOffset.UTC));
    }
    args.add(query.size() + 1);
    args.add((long) query.page() * query.size());
    return jdbc.query(
        "SELECT seq,recorded_at,"
            + ENTRY_COLUMNS
            + " FROM iam_audit"
            + where
            + " ORDER BY occurred_at DESC, seq DESC LIMIT ? OFFSET ?",
        (rs, row) -> record(rs),
        args.toArray());
  }

  @Override
  public void forEachLink(Consumer<AuditChain.Link> consumer) {
    jdbc.query(
        connection -> {
          var statement =
              connection.prepareStatement(
                  "SELECT seq,previous_hash,hash," + ENTRY_COLUMNS + " FROM iam_audit ORDER BY seq");
          statement.setFetchSize(500);
          return statement;
        },
        (RowCallbackHandler)
            rs ->
                consumer.accept(
                    new AuditChain.Link(
                        rs.getLong("seq"),
                        rs.getString("previous_hash"),
                        rs.getString("hash"),
                        entry(rs))));
  }

  @Override
  public long importCursor(String source) {
    var values =
        jdbc.queryForList(
            "SELECT last_event_time FROM iam_audit_import WHERE source=?", Long.class, source);
    return values.isEmpty() ? 0 : values.getFirst();
  }

  @Override
  public void advanceImportCursor(String source, long eventTime) {
    jdbc.update(
        "INSERT INTO iam_audit_import(source,last_event_time) VALUES (?,?) ON CONFLICT (source) DO UPDATE "
            + "SET last_event_time=GREATEST(iam_audit_import.last_event_time,EXCLUDED.last_event_time),"
            + "updated_at=clock_timestamp()",
        source,
        eventTime);
  }

  private static AuditEntry entry(ResultSet rs) throws SQLException {
    return new AuditEntry(
        rs.getObject("id", UUID.class),
        instant(rs, "occurred_at"),
        rs.getString("source"),
        rs.getString("action"),
        rs.getString("outcome"),
        rs.getString("actor_id"),
        rs.getString("actor_name"),
        rs.getString("subject_id"),
        rs.getString("subject_name"),
        rs.getString("target_type"),
        rs.getString("target_id"),
        rs.getString("ip_address"),
        rs.getString("user_agent"),
        rs.getString("reason"),
        rs.getString("details"),
        rs.getString("source_event_id"));
  }

  private AuditRecord record(ResultSet rs) throws SQLException {
    var entry = entry(rs);
    return new AuditRecord(
        rs.getLong("seq"),
        entry.id(),
        entry.occurredAt(),
        instant(rs, "recorded_at"),
        entry.source(),
        entry.action(),
        entry.outcome(),
        entry.actorId(),
        entry.actorName(),
        entry.subjectId(),
        entry.subjectName(),
        entry.targetType(),
        entry.targetId(),
        entry.ipAddress(),
        entry.userAgent(),
        entry.reason(),
        details(entry.details()));
  }

  private Map<String, String> details(String value) {
    try {
      return value == null ? Map.of() : json.readValue(value, DETAILS);
    } catch (com.fasterxml.jackson.core.JsonProcessingException error) {
      return Map.of("raw", value);
    }
  }

  static Instant instant(ResultSet rs, String column) throws SQLException {
    var value = rs.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}

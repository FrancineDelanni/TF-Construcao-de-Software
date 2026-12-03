package br.pucrs.pulsepass.iam.infrastructure.persistence;

import static br.pucrs.pulsepass.iam.infrastructure.persistence.JdbcAuditStore.instant;

import br.pucrs.pulsepass.iam.application.AccountStore;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcAccountStore implements AccountStore {
  private static final String SELECT =
      "SELECT subject_id,username,blocked,reason,version,updated_at,updated_by FROM iam_accounts";
  private static final RowMapper<Decision> ROW =
      (rs, row) ->
          new Decision(
              rs.getString("subject_id"),
              rs.getString("username"),
              rs.getBoolean("blocked"),
              rs.getString("reason"),
              rs.getLong("version"),
              instant(rs, "updated_at"),
              rs.getString("updated_by"));
  private final JdbcTemplate jdbc;

  public JdbcAccountStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Decision> find(String subjectId) {
    return jdbc.query(SELECT + " WHERE subject_id=?", ROW, subjectId).stream().findFirst();
  }

  @Override
  public Map<String, Decision> findAll(Collection<String> subjectIds) {
    if (subjectIds.isEmpty()) return Map.of();
    return jdbc
        .query(
            SELECT
                + " WHERE subject_id IN ("
                + String.join(",", Collections.nCopies(subjectIds.size(), "?"))
                + ")",
            ROW,
            subjectIds.toArray())
        .stream()
        .collect(Collectors.toMap(Decision::subjectId, Function.identity()));
  }

  @Override
  public Decision lock(String subjectId, String username) {
    jdbc.update(
        "INSERT INTO iam_accounts(subject_id,username,blocked,version,updated_by) VALUES (?,?,false,0,'iam') "
            + "ON CONFLICT (subject_id) DO NOTHING",
        subjectId,
        username);
    return jdbc.queryForObject(SELECT + " WHERE subject_id=? FOR UPDATE", ROW, subjectId);
  }

  @Override
  public void save(Decision decision) {
    jdbc.update(
        "UPDATE iam_accounts SET username=?,blocked=?,reason=?,version=?,updated_at=clock_timestamp(),"
            + "updated_by=? WHERE subject_id=?",
        decision.username(),
        decision.blocked(),
        decision.reason(),
        decision.version(),
        decision.updatedBy(),
        decision.subjectId());
  }
}

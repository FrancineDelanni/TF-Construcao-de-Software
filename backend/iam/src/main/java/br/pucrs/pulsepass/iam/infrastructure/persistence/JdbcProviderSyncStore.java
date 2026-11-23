package br.pucrs.pulsepass.iam.infrastructure.persistence;

import br.pucrs.pulsepass.iam.application.ProviderSyncStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcProviderSyncStore implements ProviderSyncStore {
  private static final RowMapper<State> STATE =
      (rs, row) ->
          new State(
              rs.getString("subject_id"),
              Attribute.valueOf(rs.getString("attribute")),
              rs.getBoolean("desired"),
              rs.getLong("version"),
              rs.getLong("applied_version"),
              rs.getInt("attempts"),
              rs.getString("last_error"));
  private final JdbcTemplate jdbc;

  public JdbcProviderSyncStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void desire(String subjectId, Attribute attribute, boolean desired) {
    jdbc.update(
        "INSERT INTO iam_provider_sync(subject_id,attribute,desired,version) VALUES (?,?,?,1) "
            + "ON CONFLICT (subject_id,attribute) DO UPDATE SET desired=EXCLUDED.desired,"
            + "version=iam_provider_sync.version+1,attempts=0,last_error=NULL,"
            + "next_attempt_at=clock_timestamp(),updated_at=clock_timestamp()",
        subjectId,
        attribute.name(),
        desired);
  }

  @Override
  public List<Task> claim(String subjectId, int limit, Duration lease) {
    var args = new ArrayList<Object>();
    String subjectFilter = "";
    if (subjectId != null) {
      subjectFilter = " AND subject_id=?";
      args.add(subjectId);
    }
    args.add(limit);
    args.add(lease.toSeconds());
    // SKIP LOCKED plus the lease keep one worker per task even with several IAM replicas.
    return jdbc.query(
        "WITH due AS (SELECT subject_id,attribute FROM iam_provider_sync WHERE applied_version<version "
            + "AND next_attempt_at<=clock_timestamp() AND (lease_until IS NULL OR lease_until<clock_timestamp())"
            + subjectFilter
            + " ORDER BY next_attempt_at LIMIT ? FOR UPDATE SKIP LOCKED) "
            + "UPDATE iam_provider_sync s SET lease_until=clock_timestamp()+make_interval(secs => ?) "
            + "FROM due WHERE s.subject_id=due.subject_id AND s.attribute=due.attribute "
            + "RETURNING s.subject_id,s.attribute,s.desired,s.version,s.attempts",
        (rs, row) ->
            new Task(
                rs.getString("subject_id"),
                Attribute.valueOf(rs.getString("attribute")),
                rs.getBoolean("desired"),
                rs.getLong("version"),
                rs.getInt("attempts")),
        args.toArray());
  }

  @Override
  public void succeeded(Task task, String terminalError) {
    jdbc.update(
        "UPDATE iam_provider_sync SET applied_version=GREATEST(applied_version,?),attempts=0,"
            + "last_error=CASE WHEN version=? THEN ? ELSE NULL END,lease_until=NULL,"
            + "updated_at=clock_timestamp() WHERE subject_id=? AND attribute=?",
        task.version(),
        task.version(),
        terminalError,
        task.subjectId(),
        task.attribute().name());
  }

  @Override
  public void failed(Task task, String error, Duration retryIn) {
    // A newer decision already reset attempts and schedule; a stale failure must not delay it.
    jdbc.update(
        "UPDATE iam_provider_sync SET lease_until=NULL,"
            + "attempts=CASE WHEN version=? THEN attempts+1 ELSE attempts END,"
            + "last_error=CASE WHEN version=? THEN ? ELSE last_error END,"
            + "next_attempt_at=CASE WHEN version=? THEN clock_timestamp()+make_interval(secs => ?) "
            + "ELSE next_attempt_at END,updated_at=clock_timestamp() WHERE subject_id=? AND attribute=?",
        task.version(),
        task.version(),
        error,
        task.version(),
        retryIn.toSeconds(),
        task.subjectId(),
        task.attribute().name());
  }

  @Override
  public Map<String, State> states(Collection<String> subjectIds, Attribute attribute) {
    if (subjectIds.isEmpty()) return Map.of();
    var args = new ArrayList<Object>(subjectIds);
    args.add(attribute.name());
    return jdbc
        .query(
            "SELECT subject_id,attribute,desired,version,applied_version,attempts,last_error "
                + "FROM iam_provider_sync WHERE subject_id IN ("
                + String.join(",", Collections.nCopies(subjectIds.size(), "?"))
                + ") AND attribute=?",
            STATE,
            args.toArray())
        .stream()
        .collect(Collectors.toMap(State::subjectId, Function.identity(), (a, b) -> a));
  }
}

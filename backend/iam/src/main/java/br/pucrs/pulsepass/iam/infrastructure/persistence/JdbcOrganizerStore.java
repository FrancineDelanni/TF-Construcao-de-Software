package br.pucrs.pulsepass.iam.infrastructure.persistence;

import static br.pucrs.pulsepass.iam.infrastructure.persistence.JdbcAuditStore.instant;

import br.pucrs.pulsepass.iam.application.OrganizerStore;
import br.pucrs.pulsepass.iam.domain.OrganizerProfile;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOrganizerStore implements OrganizerStore {
  private static final String SELECT =
      "SELECT id,subject_id,username,display_name,document,contact_email,phone,status,status_reason,"
          + "version,created_at,created_by,updated_at,updated_by FROM iam_organizers";
  private static final UUID NONE = new UUID(0, 0);
  private static final RowMapper<Organizer> ROW =
      (rs, row) ->
          new Organizer(
              rs.getObject("id", UUID.class),
              rs.getString("subject_id"),
              rs.getString("username"),
              new OrganizerProfile(
                  rs.getString("display_name"),
                  rs.getString("document"),
                  rs.getString("contact_email"),
                  rs.getString("phone")),
              OrganizerStatus.valueOf(rs.getString("status")),
              rs.getString("status_reason"),
              rs.getLong("version"),
              instant(rs, "created_at"),
              rs.getString("created_by"),
              instant(rs, "updated_at"),
              rs.getString("updated_by"));
  private final JdbcTemplate jdbc;

  public JdbcOrganizerStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Organizer> list(OrganizerStatus status) {
    String order = " ORDER BY status='REMOVED', lower(display_name), created_at";
    return status == null
        ? jdbc.query(SELECT + order, ROW)
        : jdbc.query(SELECT + " WHERE status=?" + order, ROW, status.name());
  }

  @Override
  public Optional<Organizer> find(UUID id) {
    return jdbc.query(SELECT + " WHERE id=?", ROW, id).stream().findFirst();
  }

  @Override
  public Optional<Organizer> lock(UUID id) {
    return jdbc.query(SELECT + " WHERE id=? FOR UPDATE", ROW, id).stream().findFirst();
  }

  @Override
  public Optional<Organizer> currentForSubject(String subjectId) {
    return jdbc.query(SELECT + " WHERE subject_id=? AND status<>'REMOVED'", ROW, subjectId).stream()
        .findFirst();
  }

  @Override
  public Optional<Organizer> latestForSubject(String subjectId) {
    return jdbc
        .query(
            SELECT + " WHERE subject_id=? ORDER BY status='REMOVED', created_at DESC LIMIT 1",
            ROW,
            subjectId)
        .stream()
        .findFirst();
  }

  @Override
  public boolean anyForSubject(String subjectId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM iam_organizers WHERE subject_id=?)",
            Boolean.class,
            subjectId));
  }

  @Override
  public boolean documentInUse(String document, UUID except) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM iam_organizers WHERE document=? AND status<>'REMOVED' AND id<>?)",
            Boolean.class,
            document,
            except == null ? NONE : except));
  }

  @Override
  public void insert(Organizer organizer) {
    var profile = organizer.profile();
    jdbc.update(
        "INSERT INTO iam_organizers(id,subject_id,username,display_name,document,contact_email,phone,"
            + "status,status_reason,version,created_by,updated_by) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)",
        organizer.id(),
        organizer.subjectId(),
        organizer.username(),
        profile.displayName(),
        profile.document(),
        profile.contactEmail(),
        profile.phone(),
        organizer.status().name(),
        organizer.statusReason(),
        organizer.version(),
        organizer.createdBy(),
        organizer.updatedBy());
  }

  @Override
  public void update(Organizer organizer) {
    var profile = organizer.profile();
    int changed =
        jdbc.update(
            "UPDATE iam_organizers SET display_name=?,document=?,contact_email=?,phone=?,status=?,"
                + "status_reason=?,version=?,updated_at=clock_timestamp(),updated_by=? "
                + "WHERE id=? AND version=?",
            profile.displayName(),
            profile.document(),
            profile.contactEmail(),
            profile.phone(),
            organizer.status().name(),
            organizer.statusReason(),
            organizer.version(),
            organizer.updatedBy(),
            organizer.id(),
            organizer.version() - 1);
    if (changed != 1) throw new IllegalStateException("Organizador alterado concorrentemente");
  }
}

package br.pucrs.pulsepass.inventory.application;

import br.pucrs.pulsepass.common.web.ApiException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrganizerEventService {
  private final JdbcTemplate jdbc;

  OrganizerEventService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public List<Map<String, Object>> listMine(String organizerId) {
    return jdbc.query(
        """
        select e.*, (select count(*) from inventory_seats s where s.event_id=e.id) as seat_count,
          (select count(*) from inventory_seats s where s.event_id=e.id and s.status='SOLD') as sold_count
        from inventory_events e where e.organizer_id=? order by e.starts_at, e.id
        """,
        (rs, i) -> toMap(
            rs.getObject("id", UUID.class),
            rs.getString("name"),
            rs.getTimestamp("starts_at").toInstant(),
            rs.getString("venue"),
            rs.getString("status"), rs.getLong("seat_count"), rs.getLong("sold_count")),
        organizerId);
  }

  public Map<String, Object> createDraft(String organizerId, String name, Instant startsAt, String venue) {
    validateEvent(name, startsAt, venue);
    UUID id = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO inventory_events(id, name, starts_at, venue, status, organizer_id) "
            + "VALUES (?, ?, ?, ?, 'DRAFT', ?)",
        id, name.strip(), Timestamp.from(startsAt), venue.strip(), organizerId);
    return toMap(id, name.strip(), startsAt, venue.strip(), "DRAFT", 0, 0);
  }

  @Transactional
  public Map<String, Object> editDraft(
      String organizerId, UUID id, String name, Instant startsAt, String venue) {
    validateEvent(name, startsAt, venue);
    requireDraft(organizerId, id);
    jdbc.update("update inventory_events set name=?, starts_at=?, venue=? where id=?",
        name.strip(), Timestamp.from(startsAt), venue.strip(), id);
    long seats = jdbc.queryForObject(
        "select count(*) from inventory_seats where event_id=?", Long.class, id);
    long sold = jdbc.queryForObject(
        "select count(*) from inventory_seats where event_id=? and status='SOLD'", Long.class, id);
    return toMap(id, name.strip(), startsAt, venue.strip(), "DRAFT", seats, sold);
  }

  @Transactional
  public Map<String, Object> delete(String organizerId, UUID id) {
    ownedStatus(organizerId, id, true);
    boolean hasReservations = Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from inventory_reservations where event_id=?)", Boolean.class, id));
    if (hasReservations) {
      throw new ApiException(409, "Eventos com histórico de reservas não podem ser excluídos");
    }
    jdbc.update("delete from inventory_seats where event_id=?", id);
    jdbc.update("delete from inventory_lots where event_id=?", id);
    jdbc.update("delete from inventory_events where id=?", id);
    return Map.of("id", id);
  }

  public List<Map<String, Object>> map(String organizerId, UUID id) {
    ownedStatus(organizerId, id, false);
    return jdbc.queryForList(
        """
        select s.sector, s.seat_row as "row", s.seat_number::int as "number",
          s.price_cents as "priceCents", l.name as "lotName"
        from inventory_seats s join inventory_lots l on l.id=s.lot_id
        where s.event_id=?
        order by s.sector, s.seat_row, s.seat_number::int
        """, id);
  }

  @Transactional
  public Map<String, Object> removeSeats(String organizerId, UUID id, String sector, String row) {
    if (sector == null || sector.isBlank() || (row != null && row.isBlank())) {
      throw new ApiException(422, "Informe o setor e, se aplicável, a fileira");
    }
    requireDraft(organizerId, id);
    String filter = "s.event_id=? and s.sector=?" + (row == null ? "" : " and s.seat_row=?");
    Object[] args = row == null ? new Object[] {id, sector} : new Object[] {id, sector, row};
    boolean hasHistory = Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from inventory_seats s join inventory_reservation_items i "
            + "on i.seat_id=s.id where " + filter + ")", Boolean.class, args));
    if (hasHistory) throw new ApiException(409, "Há assentos com histórico de reservas nesta seleção");
    int removed = jdbc.update("delete from inventory_seats s where " + filter, args);
    if (removed == 0) throw new ApiException(404, "Setor ou fileira não encontrado");
    jdbc.update("""
        delete from inventory_lots l where l.event_id=? and not exists(
          select 1 from inventory_seats s where s.lot_id=l.id)
          and not exists(select 1 from inventory_reservation_items i where i.lot_id=l.id)
        """, id);
    return Map.of("removed", removed);
  }

  @Transactional
  public Map<String, Object> unpublish(String organizerId, UUID id) {
    String status = ownedStatus(organizerId, id, true);
    if (status.equals("DRAFT")) return Map.of("id", id, "status", "DRAFT");
    if (!status.equals("PUBLISHED")) throw new ApiException(409, "O evento não está publicado");
    boolean active = Boolean.TRUE.equals(jdbc.queryForObject(
        """
        select exists(select 1 from inventory_reservations
          where event_id=? and status='ACTIVE' and expires_at>clock_timestamp())
        """, Boolean.class, id));
    if (active) throw new ApiException(409, "Aguarde as reservas ativas terminarem para cancelar a publicação");
    jdbc.update("update inventory_events set status='DRAFT' where id=?", id);
    return Map.of("id", id, "status", "DRAFT");
  }

  private static void validateEvent(String name, Instant startsAt, String venue) {
    if (name == null || name.isBlank() || startsAt == null || venue == null || venue.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "name, startsAt e venue são obrigatórios");
    }
  }

  public record SeatRow(String sector, String row, int firstSeat, int lastSeat) {}
  private record SeatPosition(String sector, String row, String number) {}

  @Transactional
  public Map<String, Object> createLot(
      String organizerId, UUID eventId, String name, Long priceCents, List<SeatRow> rows) {
    if (name == null || name.isBlank() || priceCents == null || priceCents < 0
        || rows == null || rows.isEmpty()) {
      throw new ApiException(422, "Informe nome do lote, preço em centavos e filas");
    }
    var seats = new LinkedHashSet<SeatPosition>();
    for (var row : rows) {
      if (row == null || row.sector() == null || row.sector().isBlank()
          || row.row() == null || row.row().isBlank() || row.firstSeat() < 1
          || row.lastSeat() < row.firstSeat()) {
        throw new ApiException(422, "Informe setor, fila e numeração válida");
      }
      for (long number = row.firstSeat(); number <= row.lastSeat(); number++) {
        if (!seats.add(new SeatPosition(row.sector().strip(), row.row().strip(), Long.toString(number)))) {
          throw new ApiException(422, "O mesmo assento aparece mais de uma vez no lote");
        }
        if (seats.size() > 10000) {
          throw new ApiException(422, "Cadastre até 10.000 assentos por lote");
        }
      }
    }
    requireDraft(organizerId, eventId);
    var lotId = UUID.randomUUID();
    jdbc.update("insert into inventory_lots(id,event_id,name) values (?,?,?)",
        lotId, eventId, name.strip());
    try {
      jdbc.batchUpdate(
          """
          insert into inventory_seats(id,event_id,lot_id,sector,seat_row,seat_number,price_cents,status)
          values (?,?,?,?,?,?,?,'AVAILABLE')
          """,
          seats.stream().map(seat -> new Object[] {
            UUID.randomUUID(), eventId, lotId, seat.sector(), seat.row(), seat.number(), priceCents
          }).toList());
    } catch (DuplicateKeyException e) {
      throw new ApiException(409, "O mapa do evento já contém um dos assentos informados");
    }
    return Map.of("id", lotId, "name", name.strip(), "seatCount", seats.size());
  }

  @Transactional
  public Map<String, Object> publish(String organizerId, UUID eventId) {
    var status = ownedStatus(organizerId, eventId, true);
    if (status.equals("DRAFT")) {
      boolean hasSeats = Boolean.TRUE.equals(jdbc.queryForObject(
          """
          select exists(select 1 from inventory_seats s join inventory_lots l on l.id=s.lot_id
            where s.event_id=? and l.active)
          """, Boolean.class, eventId));
      if (!hasSeats) throw new ApiException(409, "Cadastre um lote com assentos antes de publicar");
      jdbc.update("update inventory_events set status='PUBLISHED' where id=?", eventId);
    } else if (!status.equals("PUBLISHED")) {
      throw new ApiException(409, "Apenas rascunhos podem ser publicados");
    }
    return Map.of("id", eventId, "status", "PUBLISHED");
  }

  private void requireDraft(String organizerId, UUID eventId) {
    if (!ownedStatus(organizerId, eventId, true).equals("DRAFT")) {
      throw new ApiException(409, "Apenas rascunhos podem ser alterados");
    }
  }

  private String ownedStatus(String organizerId, UUID eventId, boolean lock) {
    return jdbc.query(
        "select status from inventory_events where id=? and organizer_id=?" + (lock ? " for update" : ""),
        (rs, i) -> rs.getString("status"), eventId, organizerId).stream().findFirst()
        .orElseThrow(() -> new ApiException(404, "Evento não encontrado"));
  }

  private static Map<String, Object> toMap(
      UUID id, String name, Instant startsAt, String venue, String status, long seats, long sold) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("id", id);
    m.put("name", name);
    m.put("startsAt", startsAt);
    m.put("venue", venue);
    m.put("status", status);
    m.put("seatCount", seats);
    m.put("soldCount", sold);
    return m;
  }
}

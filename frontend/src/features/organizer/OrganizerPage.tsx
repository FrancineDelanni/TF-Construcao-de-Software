import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import { api } from "../auth/session";
import { date, message, money } from "../../shared/formatting";

const path = "/api/inventory/organizer/events";
const statusLabels: Record<string, string> = {
  DRAFT: "Rascunho", PUBLISHED: "Publicado", CANCELLED: "Cancelado",
};

type OrganizerEvent = {
  id: string;
  name: string;
  venue: string;
  startsAt: string;
  status: string;
  seatCount: number;
  soldCount: number;
};
type Seat = {
  sector: string;
  row: string;
  number: number;
  priceCents: number;
  lotName: string;
};
type SeatRow = { id: number; row: string; first: string; last: string };
type Sector = { id: number; name: string; rows: SeatRow[] };
type Screen = { view: "list" } | { view: "event"; id?: string } | { view: "map"; id: string };
type Confirmation = { action: "delete" | "unpublish"; event: OrganizerEvent };

function EventActionModal({ confirmation, onCancel, onConfirm }: {
  confirmation: Confirmation;
  onCancel: () => void;
  onConfirm: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const deleting = confirmation.action === "delete";
  useEffect(() => {
    const element = dialog.current!;
    if (element.open) return;
    if (typeof element.showModal === "function") element.showModal();
    else element.open = true;
  }, []);

  function close(action: () => void) {
    dialog.current?.close?.();
    action();
  }

  return (
    <dialog ref={dialog} className="organizer-modal" aria-modal="true"
      aria-labelledby="event-action-title" aria-describedby="event-action-description"
      onCancel={(event) => {
        event.preventDefault();
        close(onCancel);
      }}>
      <h2 id="event-action-title">{deleting ? "Excluir evento?" : "Cancelar publicação?"}</h2>
      <p id="event-action-description">
        <strong>{confirmation.event.name}</strong>
        {deleting
          ? " e seus lotes e assentos serão excluídos permanentemente."
          : " sairá do catálogo e voltará para os rascunhos."}
      </p>
      <div className="organizer-modal-actions">
        <button type="button" onClick={() => close(onCancel)}>Voltar</button>
        <button type="button" className={deleting ? "organizer-confirm-delete" : "primary"}
          onClick={() => close(onConfirm)}>
          {deleting ? "Excluir evento" : "Confirmar cancelamento"}
        </button>
      </div>
    </dialog>
  );
}

function localDateTime(value: string) {
  const time = new Date(value);
  return new Date(time.getTime() - time.getTimezoneOffset() * 60_000).toISOString().slice(0, 16);
}

export function OrganizerPage() {
  const [events, setEvents] = useState<OrganizerEvent[]>([]);
  const [screen, setScreen] = useState<Screen>({ view: "list" });
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState("");
  const [feedback, setFeedback] = useState("");
  const [filter, setFilter] = useState("");
  const [confirmation, setConfirmation] = useState<Confirmation | null>(null);
  const selected = screen.view === "list" ? undefined : events.find((event) => event.id === screen.id);
  const visibleEvents = filter ? events.filter((event) => event.status === filter) : events;

  useEffect(() => {
    api<OrganizerEvent[]>(path)
      .then(setEvents)
      .catch((error) => setError(message(error)))
      .finally(() => setBusy(false));
  }, []);

  function open(next: Screen) {
    setError("");
    setFeedback("");
    setScreen(next);
  }

  function updateEvent(updated: OrganizerEvent) {
    setEvents((previous) =>
      previous.some((item) => item.id === updated.id)
        ? previous.map((item) => item.id === updated.id ? updated : item)
        : [...previous, updated],
    );
  }

  async function save(work: () => Promise<void>) {
    setBusy(true);
    setError("");
    setFeedback("");
    try {
      await work();
    } catch (error) {
      setError(message(error));
    } finally {
      setBusy(false);
    }
  }

  function saveDraft(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    void save(async () => {
      const updated = await api<OrganizerEvent>(selected ? `${path}/${selected.id}` : path, {
        method: selected ? "PUT" : "POST",
        body: {
          name: data.get("name"),
          venue: data.get("venue"),
          startsAt: new Date(String(data.get("startsAt"))).toISOString(),
        },
      });
      updateEvent(updated);
      if (selected) {
        open({ view: "list" });
        setFeedback("Alterações salvas com sucesso.");
      } else {
        open({ view: "event", id: updated.id });
      }
    });
  }

  function deleteEvent(event: OrganizerEvent) {
    void save(async () => {
      await api(`${path}/${event.id}`, { method: "DELETE" });
      setEvents((previous) => previous.filter((item) => item.id !== event.id));
    });
  }

  function publish(event: OrganizerEvent) {
    void save(async () => {
      await api(`${path}/${event.id}/publish`, { method: "POST" });
      updateEvent({ ...event, status: "PUBLISHED" });
      setFeedback("Evento publicado com sucesso.");
    });
  }

  function unpublish(event: OrganizerEvent) {
    void save(async () => {
      await api(`${path}/${event.id}/unpublish`, { method: "POST" });
      updateEvent({ ...event, status: "DRAFT" });
      setFeedback("Publicação cancelada. O evento voltou para os rascunhos.");
    });
  }

  return (
    <div className="organizer">
      {confirmation && (
        <EventActionModal confirmation={confirmation} onCancel={() => setConfirmation(null)}
          onConfirm={() => {
            setConfirmation(null);
            if (confirmation.action === "delete") deleteEvent(confirmation.event);
            else unpublish(confirmation.event);
          }} />
      )}
      {screen.view !== "list" && (
        <button className="back" disabled={busy} onClick={() => open({ view: "list" })}>
          ← Meus eventos
        </button>
      )}
      {error && <p className="notice error" role="alert">{error}</p>}
      {feedback && <p className="notice organizer-success" role="status">{feedback}</p>}
      {screen.view === "list" ? (
        <>
          <section className="page-heading">
            <h1>Meus eventos</h1>
            <button className="primary" disabled={busy} onClick={() => open({ view: "event" })}>+ Novo evento</button>
          </section>
          <section className="panel">
            <div className="organizer-filters" role="group" aria-label="Filtrar eventos por status">
              {[
                { value: "", label: "Todos" },
                { value: "DRAFT", label: "Rascunhos" },
                { value: "PUBLISHED", label: "Publicados" },
              ].map(({ value, label }) => (
                <button key={value} type="button" aria-pressed={filter === value}
                  onClick={() => setFilter(value)}>{label}</button>
              ))}
            </div>
            {busy && events.length === 0 ? <p role="status">Carregando eventos…</p> : events.length === 0 ? (
              <p>Nenhum evento cadastrado. Crie um rascunho para começar.</p>
            ) : visibleEvents.length === 0 ? (
              <p>Nenhum evento neste filtro.</p>
            ) : (
              <div className="organizer-table">
                <table>
                  <thead><tr><th>Evento</th><th>Status</th><th>Ocupação</th><th>Ações</th></tr></thead>
                  <tbody>
                    {visibleEvents.map((event) => (
                      <tr key={event.id}>
                        <td><strong>{event.name}</strong><small>{date(event.startsAt)} · {event.venue}</small></td>
                        <td><span className={`chip ${event.status === "PUBLISHED" ? "active" : event.status.toLowerCase()}`}>{statusLabels[event.status]}</span></td>
                        <td>
                          {event.soldCount} / {event.seatCount} vendidos
                          {event.seatCount > 0 && (
                            <progress aria-label={`Ocupação de ${event.name}`} value={event.soldCount} max={event.seatCount} />
                          )}
                        </td>
                        <td className="organizer-actions">
                          <button className="link" disabled={busy} onClick={() => open({ view: "event", id: event.id })}>
                            {event.status === "DRAFT" ? "Editar" : "Ver evento"}
                          </button>
                          <button className="link" disabled={busy} onClick={() => open({ view: "map", id: event.id })}>Lotes e mapa</button>
                          {event.status === "DRAFT" && (
                            <button className="link" disabled={busy || !event.seatCount}
                              title={event.seatCount ? undefined : "Cadastre assentos antes de publicar"}
                              onClick={() => publish(event)}>Publicar evento</button>
                          )}
                          {event.status === "PUBLISHED" && (
                            <button className="link" disabled={busy}
                              onClick={() => setConfirmation({ action: "unpublish", event })}>Cancelar publicação</button>
                          )}
                          <button className="link danger" disabled={busy}
                            onClick={() => setConfirmation({ action: "delete", event })}>Excluir</button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </>
      ) : screen.view === "event" ? (
        <>
          <section className="page-heading">
            <h1>{selected ? (selected.status === "DRAFT" ? "Editar evento" : selected.name) : "Criar evento"}</h1>
          </section>
          <div className="checkout-layout">
            <section className="panel">
              <h2>Dados do evento</h2>
              <form className="organizer-form" key={selected?.id ?? "new"} onSubmit={saveDraft}>
                <fieldset disabled={busy || Boolean(selected && selected.status !== "DRAFT")}>
                  <label>Nome do evento<input name="name" defaultValue={selected?.name} required /></label>
                  <label>Local<input name="venue" defaultValue={selected?.venue} required /></label>
                  <label>Data e hora local<input name="startsAt" type="datetime-local" defaultValue={selected ? localDateTime(selected.startsAt) : undefined} required /></label>
                  {(!selected || selected.status === "DRAFT") && (
                    <div className="organizer-actions">
                      <button className="primary">{selected ? "Salvar alterações" : "Criar rascunho"}</button>
                      <button type="button" onClick={() => open({ view: "list" })}>Descartar</button>
                    </div>
                  )}
                </fieldset>
              </form>
            </section>
            <aside className="panel">
              <h2>Situação</h2>
              <p>{statusLabels[selected?.status ?? "DRAFT"]}</p>
              <p>{selected?.seatCount ?? 0} assentos cadastrados</p>
              {selected?.status === "DRAFT" && !selected.seatCount && <p>Cadastre um lote com assentos para publicar.</p>}
              {selected && (
                <div className="organizer-actions">
                  <button disabled={busy} onClick={() => open({ view: "map", id: selected.id })}>Lotes e mapa</button>
                </div>
              )}
            </aside>
          </div>
        </>
      ) : selected && (
        <OrganizerMap
          key={selected.id}
          event={selected}
          onSaved={(count) => updateEvent({ ...selected, seatCount: count })}
          onEvent={() => open({ view: "event", id: selected.id })}
        />
      )}
    </div>
  );
}

const emptyRow = (id: number): SeatRow => ({ id, row: "", first: "1", last: "" });
const emptySector = (id: number): Sector => ({ id, name: "", rows: [emptyRow(0)] });
const nextId = (items: { id: number }[]) => Math.max(...items.map(({ id }) => id)) + 1;
function rowCapacity(first: number, last: number) {
  return Number.isInteger(first) && Number.isInteger(last)
    && first > 0 && last >= first && last <= 2_147_483_647 ? last - first + 1 : 0;
}
const position = (seat: Pick<Seat, "sector" | "row" | "number">) => JSON.stringify([seat.sector, seat.row, seat.number]);

function OrganizerMap({ event, onSaved, onEvent }: {
  event: OrganizerEvent;
  onSaved: (count: number) => void;
  onEvent: () => void;
}) {
  const [saved, setSaved] = useState<Seat[]>([]);
  const [sectors, setSectors] = useState([emptySector(0)]);
  const [lotName, setLotName] = useState("");
  const [price, setPrice] = useState("");
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");
  const [loadFailed, setLoadFailed] = useState(false);
  const [feedback, setFeedback] = useState("");
  const eventPath = `${path}/${event.id}`;
  const draft = event.status === "DRAFT";

  useEffect(() => {
    api<Seat[]>(`${eventPath}/map`)
      .then(setSaved)
      .catch((e) => {
        setLoadFailed(true);
        setError(message(e));
      })
      .finally(() => setLoading(false));
  }, [eventPath]);

  const commands = sectors.flatMap((sector) => sector.rows.map((row) => ({
    sector: sector.name.trim(),
    row: row.row.trim(),
    firstSeat: Number(row.first),
    lastSeat: Number(row.last),
  })));
  const validRows = commands.filter((row) =>
    row.sector && row.row && rowCapacity(row.firstSeat, row.lastSeat));
  const complete = validRows.length === commands.length;
  const count = validRows.reduce((sum, row) => sum + row.lastSeat - row.firstSeat + 1, 0);
  const priceCents = Math.round(Number(price) * 100);
  const pending: Seat[] = count <= 10000 ? validRows.flatMap((row) => {
    const length = row.lastSeat - row.firstSeat + 1;
    return Array.from({ length }, (_, index) => ({
      sector: row.sector, row: row.row, number: row.firstSeat + index, priceCents, lotName: lotName.trim(),
    }));
  }) : [];
  const positions = new Set(saved.map(position));
  const duplicate = new Set<string>();
  for (const seat of pending) {
    const key = position(seat);
    if (positions.has(key)) duplicate.add(key);
    positions.add(key);
  }
  const canSave = draft && !loading && !loadFailed && !saving && complete && count > 0 && count <= 10000
    && !duplicate.size && lotName.trim() && price !== "" && Number.isSafeInteger(priceCents) && priceCents >= 0;
  const savedSectors = new Map<string, Map<string, number>>();
  for (const { sector, row } of saved) {
    const fileiras = savedSectors.get(sector) ?? new Map<string, number>();
    fileiras.set(row, (fileiras.get(row) ?? 0) + 1);
    savedSectors.set(sector, fileiras);
  }
  const groups = new Map<string, Seat[]>();
  for (const seat of [...saved, ...pending]) {
    const key = JSON.stringify([seat.sector, seat.row]);
    const group = groups.get(key);
    if (group) group.push(seat);
    else groups.set(key, [seat]);
  }

  function changeSector(id: number, update: (sector: Sector) => Sector) {
    setSectors((previous) => previous.map((sector) => sector.id === id ? update(sector) : sector));
  }

  function changeRow(sectorId: number, rowId: number, field: keyof Omit<SeatRow, "id">, value: string) {
    changeSector(sectorId, (sector) => ({
      ...sector,
      rows: sector.rows.map((row) => row.id === rowId ? { ...row, [field]: value } : row),
    }));
  }

  async function saveMap(submit: FormEvent<HTMLFormElement>) {
    submit.preventDefault();
    if (!canSave) return;
    setSaving(true);
    setError("");
    setFeedback("");
    try {
      await api(`${eventPath}/lots`, {
        method: "POST",
        body: { name: lotName.trim(), priceCents, rows: commands },
      });
      setSaved([...saved, ...pending]);
      onSaved(saved.length + pending.length);
      setSectors([emptySector(0)]);
      setLotName("");
      setPrice("");
      setFeedback("Lote salvo.");
    } catch (e) {
      setError(message(e));
    } finally {
      setSaving(false);
    }
  }

  async function removeSaved(sector: string, row?: string) {
    const label = row === undefined ? `o setor “${sector}”` : `a fileira “${row}” do setor “${sector}”`;
    if (!window.confirm(`Excluir ${label} e seus assentos cadastrados?`)) return;
    setSaving(true);
    setError("");
    setFeedback("");
    const selection = new URLSearchParams({ sector });
    if (row !== undefined) selection.set("row", row);
    try {
      await api(`${eventPath}/map?${selection}`, { method: "DELETE" });
      const remaining = saved.filter((seat) => seat.sector !== sector || (row !== undefined && seat.row !== row));
      setSaved(remaining);
      onSaved(remaining.length);
      setFeedback(row === undefined ? "Setor excluído." : "Fileira excluída.");
    } catch (e) {
      setError(message(e));
    } finally {
      setSaving(false);
    }
  }

  return (
    <>
      <section className="page-heading">
        <div><h1>Lotes e mapa de assentos</h1><p>{event.name}</p></div>
        <button className="link" disabled={saving} onClick={onEvent}>Dados do evento</button>
      </section>
      {error && <p className="notice error" role="alert">{error}</p>}
      {feedback && <p className="notice organizer-success" role="status">{feedback}</p>}
      <section className="panel organizer-saved">
        <h2>Setores e fileiras cadastrados</h2>
        {loading ? <p role="status">Carregando setores…</p> : !loadFailed && savedSectors.size === 0 && (
          <p>Nenhum setor cadastrado.</p>
        )}
        {!draft && savedSectors.size > 0 && <p>Cancele a publicação em Meus eventos para alterar o mapa.</p>}
        {Array.from(savedSectors, ([sector, fileiras]) => (
          <section className="organizer-sector" key={sector}>
            <div className="section-title">
              <h3>{sector}</h3>
              {draft && <button className="link danger" disabled={saving}
                aria-label={`Excluir setor ${sector}`} onClick={() => void removeSaved(sector)}>Excluir setor</button>}
            </div>
            <ul>
              {Array.from(fileiras, ([row, count]) => (
                <li key={row}>
                  <span>Fileira {row} · {count} {count === 1 ? "assento" : "assentos"}</span>
                  {draft && <button className="link danger" disabled={saving}
                    aria-label={`Excluir fileira ${row} do setor ${sector}`}
                    onClick={() => void removeSaved(sector, row)}>Excluir fileira</button>}
                </li>
              ))}
            </ul>
          </section>
        ))}
      </section>
      <section className="panel">
        <h2>{draft ? "Configurar lote" : "Inventário do evento"}</h2>
        <p>{saved.length} assentos cadastrados{count ? ` · ${count} neste lote` : ""}</p>
        {draft && (
          <form className="organizer-form" onSubmit={saveMap}>
            <fieldset disabled={saving}>
              <div className="organizer-fields">
                <label>Nome do lote<input value={lotName} onChange={(e) => setLotName(e.target.value)} required /></label>
                <label>Preço por assento (R$)<input type="number" value={price} onChange={(e) => setPrice(e.target.value)} min="0" step="0.01" required /></label>
              </div>
              {sectors.map((sector, sectorIndex) => (
                <fieldset className="organizer-sector-form" key={sector.id}>
                  <legend>Setor {sectorIndex + 1}</legend>
                  <div className="organizer-fields">
                    <label>Nome do setor<input value={sector.name}
                      onChange={(e) => {
                        const name = e.currentTarget.value;
                        changeSector(sector.id, (current) => ({ ...current, name }));
                      }}
                      required /></label>
                    {sectors.length > 1 && (
                      <button type="button" className="link danger" onClick={() =>
                        setSectors((previous) => previous.filter((item) => item.id !== sector.id))}>Remover setor</button>
                    )}
                  </div>
                  <div className="organizer-table">
                    <table>
                      <thead><tr><th>Fileira</th><th>Primeiro assento</th><th>Último assento</th><th>Capacidade</th><th>Ação</th></tr></thead>
                      <tbody>
                        {sector.rows.map((row, index) => (
                          <tr key={row.id}>
                            <td><input aria-label={`Fileira da linha ${index + 1}`} value={row.row}
                              onChange={(e) => changeRow(sector.id, row.id, "row", e.target.value)} required /></td>
                            <td><input aria-label={`Primeiro assento da linha ${index + 1}`} type="number" min="1" value={row.first}
                              onChange={(e) => changeRow(sector.id, row.id, "first", e.target.value)} required /></td>
                            <td><input aria-label={`Último assento da linha ${index + 1}`} type="number" min={Math.max(1, Number(row.first))} value={row.last}
                              onChange={(e) => changeRow(sector.id, row.id, "last", e.target.value)} required /></td>
                            <td>{rowCapacity(Number(row.first), Number(row.last)) || "—"}</td>
                            <td>{sector.rows.length > 1 && (
                              <button type="button" className="link" aria-label={`Remover fileira da linha ${index + 1}`}
                                onClick={() => changeSector(sector.id, (current) => ({
                                  ...current, rows: current.rows.filter((item) => item.id !== row.id),
                                }))}>Remover</button>
                            )}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  <button type="button" onClick={() => changeSector(sector.id, (current) => ({
                    ...current, rows: [...current.rows, emptyRow(nextId(current.rows))],
                  }))}>+ Adicionar fileira</button>
                </fieldset>
              ))}
              {duplicate.size > 0 && <p className="notice error" role="alert">Há assentos repetidos no mesmo setor e fileira. Corrija a numeração para salvar.</p>}
              {count > 10000 && <p className="notice error" role="alert">Cadastre até 10.000 assentos por lote.</p>}
              <div className="organizer-actions">
                <button type="button" onClick={() =>
                  setSectors((previous) => [...previous, emptySector(nextId(previous))])}>+ Adicionar setor</button>
                <button className="primary" disabled={!canSave}>Salvar lote</button>
              </div>
            </fieldset>
          </form>
        )}
      </section>
      <section className="panel map organizer-preview" aria-label="Pré-visualização do mapa">
        <h2>Pré-visualização do mapa</h2>
        {loading ? <p role="status">Carregando mapa…</p> : !groups.size && !loadFailed && <p>Preencha as fileiras para visualizar os assentos.</p>}
        {groups.size > 0 && (
          <>
            <div className="stage">PALCO / ÁREA PRINCIPAL</div>
            {Array.from(groups, ([key, seats]) => (
              <section className="seat-group" key={key}>
                <h3>{seats[0].sector} · Fileira {seats[0].row}</h3>
                <div className="seats">
                  {seats.sort((a, b) => a.number - b.number).map((seat, index) => {
                    const repeated = duplicate.has(position(seat));
                    return (
                      <span key={index} className={`seat ${repeated ? "organizer-duplicate" : "available"}`}
                        title={`${seat.lotName} · ${money(seat.priceCents)} · ${repeated ? "Duplicado" : "Livre na prévia"}`}>
                        {seat.number}
                      </span>
                    );
                  })}
                </div>
              </section>
            ))}
          </>
        )}
      </section>
    </>
  );
}

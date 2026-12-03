import { useEffect, useState } from "react";
import type { FormEvent, ReactNode } from "react";
import { date, message } from "../../shared/formatting";
import { api } from "../auth/session";

const base = "/api/iam/admin";
const pageSize = 20;
const organizerLabels: Record<string, string> = { ACTIVE: "Ativo", SUSPENDED: "Suspenso", REMOVED: "Removido" };

type Sync = { state: string; lastError?: string | null };
type Organizer = {
  id: string; subjectId: string; username: string; displayName: string;
  document: string; contactEmail: string; phone: string | null;
  status: string; statusReason: string | null; roleSync: Sync | null;
};
type Account = {
  subjectId: string; username: string; email: string; name: string;
  enabled: boolean; roles: string[]; blocked: boolean; blockReason: string | null; sync: Sync | null;
};
type AuditRecord = {
  id: string; occurredAt: string; source: string; action: string; outcome: string;
  actorName: string | null; actorId: string | null; subjectName: string | null;
  subjectId: string | null; ipAddress: string | null; reason: string | null;
};
type AuditPage = { items: AuditRecord[]; hasMore: boolean };
type Verification = { valid: boolean; checked: number; firstInvalidSeq: number | null; problem: string | null };
type Change = { title: string; target: string; endpoint: string; reason?: boolean };

function useAdminResource<T>(url: string) {
  const [result, setResult] = useState<{ url: string; data?: T; error?: string }>();
  useEffect(() => {
    let current = true;
    api<T>(url).then((data) => {
      if (current) setResult({ url, data });
    }).catch((error) => {
      if (current) setResult({ url, error: message(error) });
    });
    return () => { current = false; };
  }, [url]);
  return {
    data: result?.url === url ? result.data : undefined,
    error: result?.url === url ? result.error : undefined,
    loading: result?.url !== url,
    setData: (data: T) => setResult({ url, data }),
  };
}

function Notices({ error, success, loading }: { error?: string; success?: string; loading?: boolean }) {
  return <>
    {error && <p role="alert" className="notice error">{error}</p>}
    {success && <p role="status" className="notice organizer-success">{success}</p>}
    {loading && <p role="status">Carregando…</p>}
  </>;
}

function ChangeForm({ change, busy, cancel, confirm }: {
  change: Change; busy: boolean; cancel: () => void; confirm: (reason: string) => void;
}) {
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const reason = String(new FormData(event.currentTarget).get("reason") ?? "").trim();
    confirm(reason);
  }
  return (
    <form className="panel organizer-form admin-change" onSubmit={submit}>
      <h2>{change.title}</h2>
      <p>{change.target}</p>
      {change.reason && <label>Motivo<textarea name="reason" required maxLength={240} rows={3} /></label>}
      <div className="organizer-actions">
        <button type="button" disabled={busy} onClick={cancel}>Voltar</button>
        <button className="primary" disabled={busy}>Confirmar</button>
      </div>
    </form>
  );
}

function AccountSearch({ children }: { children: (rows: Account[]) => ReactNode }) {
  const [query, setQuery] = useState({ search: "", page: 0 });
  const params = new URLSearchParams({ search: query.search, first: String(query.page * pageSize), max: String(pageSize) });
  const accounts = useAdminResource<Account[]>(`${base}/accounts?${params}`);
  return <>
    <form className="organizer-form organizer-fields" onSubmit={(event) => {
      event.preventDefault();
      setQuery({ search: String(new FormData(event.currentTarget).get("search")).trim(), page: 0 });
    }}>
      <label>Buscar conta<input name="search" placeholder="Nome, usuário ou e-mail" /></label>
      <button disabled={accounts.loading}>Buscar</button>
    </form>
    <Notices error={accounts.error} loading={accounts.loading} />
    {accounts.data && (accounts.data.length ? children(accounts.data) : <p>Nenhuma conta encontrada.</p>)}
    {(query.page > 0 || accounts.data?.length === pageSize) && (
      <div className="organizer-actions">
        <button disabled={query.page === 0 || accounts.loading} onClick={() => setQuery({ ...query, page: query.page - 1 })}>Anterior</button>
        <span>Página {query.page + 1}</span>
        <button disabled={accounts.loading || accounts.data?.length !== pageSize} onClick={() => setQuery({ ...query, page: query.page + 1 })}>Próxima</button>
      </div>
    )}
  </>;
}

function Organizers() {
  const organizers = useAdminResource<Organizer[]>(`${base}/organizers`);
  const [filter, setFilter] = useState("");
  const [editor, setEditor] = useState<{ organizer?: Organizer }>();
  const [account, setAccount] = useState<Account>();
  const [change, setChange] = useState<Change>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [success, setSuccess] = useState("");
  const visible = organizers.data?.filter((item) => !filter || item.status === filter);

  async function save(url: string, method: string, body?: object) {
    setBusy(true);
    setError("");
    setSuccess("");
    try {
      const updated = await api<Organizer>(url, { method, body });
      const previous = organizers.data ?? [];
      organizers.setData(previous.some(({ id }) => id === updated.id)
        ? previous.map((item) => item.id === updated.id ? updated : item)
        : [...previous, updated]);
      setChange(undefined);
      setEditor(undefined);
      setAccount(undefined);
      setSuccess("Organizador atualizado.");
    } catch (error) {
      setError(message(error));
    } finally {
      setBusy(false);
    }
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = Object.fromEntries(new FormData(event.currentTarget));
    const organizer = editor?.organizer;
    if (organizer) void save(`${base}/organizers/${organizer.id}`, "PUT", fields);
    else if (account) void save(`${base}/organizers`, "POST", { ...fields, subjectId: account.subjectId });
  }

  return <>
    <Notices error={error || organizers.error} success={success} loading={organizers.loading} />
    <section className="panel">
      <div className="section-title">
        <h2>Organizadores</h2>
        <button className="primary" disabled={!organizers.data || Boolean(editor || change) || busy}
          onClick={() => { setEditor({}); setAccount(undefined); }}>+ Novo organizador</button>
      </div>
      {editor && (
        <section className="admin-change">
          <div className="section-title">
            <h3>{editor.organizer ? "Editar organizador" : "Novo organizador"}</h3>
            <button className="link" disabled={busy} onClick={() => { setEditor(undefined); setAccount(undefined); }}>Fechar</button>
          </div>
          {!editor.organizer && (
            account ? <p>Conta selecionada: <strong>{account.username}</strong>{" "}
              <button className="link" disabled={busy} onClick={() => setAccount(undefined)}>Trocar conta</button></p>
            : <AccountSearch>{(rows) => (
              <ul className="admin-account-options">
                {rows.map((item) => <li key={item.subjectId}>
                  <button type="button" onClick={() => setAccount(item)}>{item.name || item.username} · {item.username}</button>
                </li>)}
              </ul>
            )}</AccountSearch>
          )}
          {(editor.organizer || account) && (
            <form className="organizer-form" key={editor.organizer?.id ?? account?.subjectId} onSubmit={submit}>
              <fieldset disabled={busy}>
                <div className="admin-fields">
                  <label>Nome<input name="displayName" defaultValue={editor.organizer?.displayName ?? account?.name} required minLength={2} maxLength={120} /></label>
                  <label>CPF ou CNPJ<input name="document" defaultValue={editor.organizer?.document} required /></label>
                  <label>E-mail de contato<input name="contactEmail" type="email" defaultValue={editor.organizer?.contactEmail ?? account?.email} required maxLength={254} /></label>
                  <label>Telefone<input name="phone" type="tel" defaultValue={editor.organizer?.phone ?? ""} maxLength={30} /></label>
                </div>
                <button className="primary">Salvar organizador</button>
              </fieldset>
            </form>
          )}
        </section>
      )}
      <label className="admin-filter">Situação <select value={filter} onChange={(event) => setFilter(event.target.value)}>
        <option value="">Todos</option>
        {Object.entries(organizerLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select></label>
      {visible?.length === 0 && <p>Nenhum organizador nesta situação.</p>}
      {Boolean(visible?.length) && <div className="organizer-table"><table>
        <thead><tr><th>Organizador</th><th>Documento</th><th>Situação</th><th>Ações</th></tr></thead>
        <tbody>{visible?.map((item) => (
          <tr key={item.id}>
            <td><strong>{item.displayName}</strong><small>{item.username} · {item.contactEmail}</small></td>
            <td>{item.document}</td>
            <td>{organizerLabels[item.status] ?? item.status}{item.statusReason && <small>{item.statusReason}</small>}
              {item.roleSync?.state === "PENDING" && <small>Sincronização pendente</small>}</td>
            <td>
              {item.status !== "REMOVED" && <button className="link" disabled={Boolean(editor || change) || busy} onClick={() => setEditor({ organizer: item })}>Editar</button>}
              {(item.status === "ACTIVE" || item.status === "SUSPENDED") && (
                (item.status === "ACTIVE"
                  ? [{ key: "suspend", title: "Suspender", reason: true }, { key: "remove", title: "Remover", reason: true }]
                  : [{ key: "reactivate", title: "Reativar", reason: false }, { key: "remove", title: "Remover", reason: true }]
                ).map(({ key, title, reason }) => (
                  <button key={key} className={reason ? "link danger" : "link"} disabled={Boolean(editor || change) || busy}
                    onClick={() => setChange({ title, target: item.displayName, endpoint: `${base}/organizers/${item.id}/${key}`, reason })}>{title}</button>
                ))
              )}
            </td>
          </tr>
        ))}</tbody>
      </table></div>}
      {change && <ChangeForm change={change} busy={busy} cancel={() => setChange(undefined)}
        confirm={(reason) => void save(change.endpoint, "POST", change.reason ? { reason } : undefined)} />}
    </section>
  </>;
}

function Accounts({ currentSubject }: { currentSubject: string }) {
  const [updates, setUpdates] = useState<Record<string, Account>>({});
  const [change, setChange] = useState<Change>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [success, setSuccess] = useState("");

  async function confirm(reason: string) {
    if (!change) return;
    setBusy(true);
    setError("");
    setSuccess("");
    try {
      const updated = await api<Account>(change.endpoint, { method: "POST", body: change.reason ? { reason } : undefined });
      setUpdates((previous) => ({ ...previous, [updated.subjectId]: updated }));
      setChange(undefined);
      setSuccess("Conta atualizada.");
    } catch (error) {
      setError(message(error));
    } finally {
      setBusy(false);
    }
  }

  return <section className="panel">
    <h2>Contas de usuário</h2>
    <Notices error={error} success={success} />
    <AccountSearch>{(rows) => <div className="organizer-table"><table>
      <thead><tr><th>Conta</th><th>Papéis</th><th>Situação</th><th>Ação</th></tr></thead>
      <tbody>{rows.map((original) => {
        const item = updates[original.subjectId] ?? original;
        const blocked = item.blocked;
        return <tr key={item.subjectId}>
          <td><strong>{item.name || item.username}</strong><small>{item.username}{item.email && ` · ${item.email}`}</small></td>
          <td>{item.roles.join(", ") || "—"}</td>
          <td>{blocked ? "Bloqueada" : item.enabled ? "Ativa" : "Desabilitada"}
            {item.blockReason && <small>{item.blockReason}</small>}</td>
          <td><button className={blocked ? "link" : "link danger"}
            disabled={busy || Boolean(change) || item.subjectId === currentSubject}
            onClick={() => setChange({
              title: blocked ? "Desbloquear conta" : "Bloquear conta", target: item.username,
              endpoint: `${base}/accounts/${encodeURIComponent(item.subjectId)}/${blocked ? "unblock" : "block"}`,
              reason: !blocked,
            })}>{blocked ? "Desbloquear" : "Bloquear"}</button></td>
        </tr>;
      })}</tbody>
    </table></div>}</AccountSearch>
    {change && <ChangeForm change={change} busy={busy} cancel={() => setChange(undefined)}
      confirm={(reason) => void confirm(reason)} />}
  </section>;
}

function Audit() {
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState<Record<string, string>>({});
  const [checking, setChecking] = useState(false);
  const [verification, setVerification] = useState<Verification>();
  const [error, setError] = useState("");
  const query = new URLSearchParams({ ...filters, page: String(page), size: "50" });
  const audit = useAdminResource<AuditPage>(`${base}/audit?${query}`);

  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next: Record<string, string> = {};
    new FormData(event.currentTarget).forEach((value, key) => {
      const field = String(value).trim();
      if (field) next[key] = key === "from" || key === "to" ? new Date(field).toISOString() : field;
    });
    setPage(0);
    setFilters(next);
  }

  async function verify() {
    setChecking(true);
    setError("");
    setVerification(undefined);
    try {
      setVerification(await api<Verification>(`${base}/audit/verification`));
    } catch (failure) {
      setError(message(failure));
    } finally {
      setChecking(false);
    }
  }

  return <section className="panel">
    <div className="section-title">
      <h2>Auditoria de credenciais</h2>
      <button disabled={checking} onClick={() => void verify()}>{checking ? "Verificando…" : "Verificar integridade"}</button>
    </div>
    <form className="organizer-form" onSubmit={search}>
      <div className="admin-fields">
        <label>Usuário<input name="user" /></label>
        <label>Ação<input name="action" /></label>
        <label>De<input type="datetime-local" name="from" /></label>
        <label>Até<input type="datetime-local" name="to" /></label>
      </div>
      <button className="primary" disabled={audit.loading}>Aplicar filtros</button>
    </form>
    <Notices loading={audit.loading} error={error || audit.error}
      success={verification?.valid ? `Trilha íntegra. ${verification.checked} registros verificados.` : undefined} />
    {verification && !verification.valid && <p className="notice error" role="alert">
      Falha de integridade{verification.firstInvalidSeq == null ? "" : ` no registro ${verification.firstInvalidSeq}`}.
    </p>}
    {audit.data?.items.length === 0 && <p>Nenhum registro encontrado.</p>}
    {Boolean(audit.data?.items.length) && <div className="organizer-table"><table>
      <thead><tr><th>Data e hora</th><th>Usuário</th><th>Ação</th><th>Origem</th><th>Resultado</th></tr></thead>
      <tbody>{audit.data?.items.map((entry) => <tr key={entry.id}>
        <td>{date(entry.occurredAt)}</td>
        <td>{entry.actorName ?? entry.actorId ?? entry.subjectName ?? entry.subjectId ?? "—"}</td>
        <td>{entry.action}{entry.reason && <small>{entry.reason}</small>}</td>
        <td>{entry.source}<small>{entry.ipAddress ?? "IP indisponível"}</small></td>
        <td>{entry.outcome}</td>
      </tr>)}</tbody>
    </table></div>}
    <div className="organizer-actions">
      <button disabled={!page || audit.loading} onClick={() => setPage(page - 1)}>Anterior</button>
      <span>Página {page + 1}</span>
      <button disabled={!audit.data?.hasMore || audit.loading} onClick={() => setPage(page + 1)}>Próxima</button>
    </div>
  </section>;
}

export function AdminPage({ subject }: { subject: string }) {
  const [view, setView] = useState<"organizers" | "accounts" | "audit">("organizers");
  return <div className="admin">
    <section className="page-heading"><h1>{view === "audit" ? "Auditoria" : "Organizadores e contas"}</h1></section>
    <nav className="organizer-filters" aria-label="Área administrativa">
      <button aria-pressed={view === "organizers"} onClick={() => setView("organizers")}>Organizadores</button>
      <button aria-pressed={view === "accounts"} onClick={() => setView("accounts")}>Contas de usuário</button>
      <button aria-pressed={view === "audit"} onClick={() => setView("audit")}>Auditoria</button>
    </nav>
    {view === "organizers" ? <Organizers /> : view === "accounts" ? <Accounts currentSubject={subject} /> : <Audit />}
  </div>;
}

import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import App from "./App";
const session = {
  authenticated: true,
  accessToken: "test-token",
  expiresAt: "2099-01-01T00:00:00Z",
  csrfToken: "csrf",
  user: { sub: "customer", name: "Cliente Teste", roles: ["Cliente"] },
};
const seats = [
  {
    id: "a",
    sector: "Pista",
    row: "A",
    number: "1",
    priceCents: 5000,
    status: "AVAILABLE",
  },
  {
    id: "b",
    sector: "Pista",
    row: "A",
    number: "2",
    priceCents: 5000,
    status: "AVAILABLE",
  },
];
const event = {
  id: "event",
  name: "Encontro de teste",
  startsAt: "2030-01-01T20:00:00Z",
  venue: "Teatro de teste",
  seats,
};
const reservation = {
  reservationId: "reservation",
  eventId: "event",
  eventName: event.name,
  status: "ACTIVE",
  expiresAt: "2030-01-01T20:10:00Z",
  serverNow: "2030-01-01T20:00:00Z",
  totalCents: 10000,
  currency: "BRL",
  items: seats.map((seat) => ({ ...seat, seatId: seat.id })),
};
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
function fakeServer(conflict = false) {
  const fetch = vi.fn(async (path: string, options?: RequestInit) => {
    if (path === "/api/iam/session") return Response.json(session);
    if (path === "/api/inventory/events") return Response.json([event]);
    if (path === "/api/inventory/events/event") return Response.json(event);
    if (path.endsWith("/reservations"))
      return conflict
        ? Response.json({ message: "Assento ocupado" }, { status: 409 })
        : Response.json(reservation);
    if (path === "/api/orders" && options?.method === "POST")
      return Response.json({
        ...reservation,
        id: "order",
        status: "RESERVED",
        paymentStatus: null,
        history: [],
      });
    throw Error(`Unexpected request ${path}`);
  });
  vi.stubGlobal("fetch", fetch);
  return fetch;
}
describe("real client journey controls", () => {
  it("retries an uncertain payment with the same outcome and idempotency key", async () => {
    const fetch = fakeServer();
    const original = fetch.getMockImplementation()!;
    let attempts = 0;
    fetch.mockImplementation(async (path: string, options?: RequestInit) => {
      if (path === "/api/orders/order/payments") {
        if (++attempts === 1) throw new Error("Conexão interrompida");
        return Response.json({
          ...reservation,
          id: "order",
          status: "AWAITING_PAYMENT",
          paymentStatus: "PENDING",
          history: [],
        });
      }
      return original(path, options);
    });
    const user = userEvent.setup();
    render(<App />);
    await user.click(
      await screen.findByRole("button", { name: "Ver assentos ↗" }),
    );
    await user.click(screen.getByRole("button", { name: /assento 1, Livre/ }));
    await user.click(
      screen.getByRole("button", { name: "Reservar assentos →" }),
    );
    await user.click(
      await screen.findByRole("button", { name: "Continuar para o pedido" }),
    );
    await user.click(
      await screen.findByRole("button", { name: /Simular pagamento/ }),
    );
    await screen.findByText("Conexão interrompida");
    expect(screen.getByRole("combobox").hasAttribute("disabled")).toBe(true);
    await user.click(
      screen.getByRole("button", { name: "Repetir a mesma tentativa →" }),
    );
    await screen.findByRole("heading", { name: "Aguardando confirmação" });
    const requests = fetch.mock.calls.filter(
      ([path]) => path === "/api/orders/order/payments",
    );
    expect(requests).toHaveLength(2);
    expect(requests[1][1]!.body).toBe(requests[0][1]!.body);
    expect(
      (requests[1][1]!.headers as Record<string, string>)["Idempotency-Key"],
    ).toBe(
      (requests[0][1]!.headers as Record<string, string>)["Idempotency-Key"],
    );
    expect(
      screen.queryByRole("button", { name: /Simular pagamento/ }),
    ).toBeNull();
  });
  it("shows login when the session is anonymous", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(Response.json({ authenticated: false })),
    );
    render(<App />);
    const login = await screen.findByRole("link", {
      name: /Entrar com segurança/,
    });
    expect(login.getAttribute("href")).toBe("/api/iam/login");
    expect(screen.getByRole("link", { name: "Criar conta" }).getAttribute("href")).toBe(
      "/api/iam/register",
    );
    expect(screen.queryByRole("navigation")).toBeNull();
  });
  it("allows an admin to manage accounts and verify the audit trail", async () => {
    const account = {
      subjectId: "client-id", username: "cliente2", email: "cliente2@example.invalid",
      name: "Cliente Dois", enabled: true, roles: ["Cliente"], blocked: false,
    };
    const fetch = vi.fn(async (path: string, options?: RequestInit) => {
      if (path === "/api/iam/session")
        return Response.json({ ...session, user: { ...session.user, roles: ["Admin"] } });
      if (path === "/api/iam/admin/organizers") return Response.json([]);
      if (path.startsWith("/api/iam/admin/accounts?")) return Response.json([account]);
      if (path === "/api/iam/admin/accounts/client-id/block" && options?.method === "POST")
        return Response.json({ ...account, enabled: false, blocked: true, blockReason: "Teste administrativo" });
      if (path.startsWith("/api/iam/admin/audit?"))
        return Response.json({ items: [], hasMore: false });
      if (path === "/api/iam/admin/audit/verification")
        return Response.json({ valid: true, checked: 2 });
      throw Error(`Unexpected request ${path}`);
    });
    vi.stubGlobal("fetch", fetch);
    const user = userEvent.setup();
    render(<App />);
    await screen.findByRole("heading", { name: "Organizadores e contas" });
    await user.click(screen.getByRole("button", { name: "Contas de usuário" }));
    await user.click(await screen.findByRole("button", { name: "Bloquear" }));
    await user.type(screen.getByLabelText("Motivo"), "Teste administrativo");
    await user.click(screen.getByRole("button", { name: "Confirmar" }));
    await screen.findByRole("button", { name: "Desbloquear" });
    expect(fetch.mock.calls.find(([path]) => path.endsWith("/block"))?.[1]?.body).toBe(
      JSON.stringify({ reason: "Teste administrativo" }),
    );
    await user.click(screen.getByRole("button", { name: "Auditoria" }));
    await user.click(screen.getByRole("button", { name: "Verificar integridade" }));
    await screen.findByText("Trilha íntegra. 2 registros verificados.");
  });

  it("shows event management for organizers without opening the customer catalog", async () => {
    const fetch = vi.fn(async (path: string) => {
      if (path === "/api/iam/session")
        return Response.json({
          ...session,
          user: { ...session.user, roles: ["Organizador"] },
        });
      if (path === "/api/inventory/organizer/events") return Response.json([]);
      throw Error(`Unexpected request ${path}`);
    });
    vi.stubGlobal("fetch", fetch);
    render(<App />);
    await screen.findByRole("heading", { name: "Meus eventos" });
    expect(screen.queryByRole("button", { name: "Eventos" })).toBeNull();
    expect(fetch.mock.calls.map(([path]) => path)).toContain("/api/inventory/organizer/events");
  });
  it("filters organizer events and returns to the list after editing a draft", async () => {
    const path = "/api/inventory/organizer/events";
    const draft = { ...event, status: "DRAFT", soldCount: 0, seatCount: 1 };
    const published = { ...draft, id: "published", name: "Evento publicado", status: "PUBLISHED" };
    vi.stubGlobal("fetch", vi.fn(async (url: string, options?: RequestInit) => {
      if (url === "/api/iam/session")
        return Response.json({ ...session, user: { ...session.user, roles: ["Organizador"] } });
      if (url === path) return Response.json([draft, published]);
      if (url === `${path}/${published.id}/unpublish` && options?.method === "POST")
        return Response.json({ id: published.id, status: "DRAFT" });
      if (url === `${path}/${draft.id}` && options?.method === "PUT")
        return Response.json({ ...draft, name: "Rascunho atualizado" });
      throw Error(`Unexpected request ${url}`);
    }));
    const user = userEvent.setup();
    render(<App />);
    await screen.findByText(published.name);
    await user.click(screen.getByRole("button", { name: "Publicados" }));
    expect(screen.queryByText(draft.name)).toBeNull();
    await user.click(screen.getByRole("button", { name: "Cancelar publicação" }));
    const modal = screen.getByRole("dialog", { name: "Cancelar publicação?" });
    expect(modal.textContent).toContain(published.name);
    await user.click(screen.getByRole("button", { name: "Confirmar cancelamento" }));
    await screen.findByText("Publicação cancelada. O evento voltou para os rascunhos.");
    expect(screen.queryByText(published.name)).toBeNull();
    await user.click(screen.getByRole("button", { name: "Rascunhos" }));
    expect(screen.getByText(published.name)).toBeTruthy();
    await user.click(screen.getAllByRole("button", { name: "Editar" })[0]);
    await user.click(screen.getByRole("button", { name: "Salvar alterações" }));
    await screen.findByText("Alterações salvas com sucesso.");
    expect(screen.getByRole("heading", { name: "Meus eventos" })).toBeTruthy();
    expect(screen.getByText("Rascunho atualizado")).toBeTruthy();
  });

  it("deletes an organizer event only after confirmation", async () => {
    const path = "/api/inventory/organizer/events";
    const fetch = vi.fn(async (url: string, options?: RequestInit) => {
      if (url === "/api/iam/session")
        return Response.json({ ...session, user: { ...session.user, roles: ["Organizador"] } });
      if (url === path)
        return Response.json([{ ...event, status: "DRAFT", seatCount: 0, soldCount: 0 }]);
      if (url === `${path}/${event.id}` && options?.method === "DELETE")
        return Response.json({ id: event.id });
      throw Error(`Unexpected request ${url}`);
    });
    vi.stubGlobal("fetch", fetch);
    const user = userEvent.setup();
    render(<App />);
    const remove = await screen.findByRole("button", { name: "Excluir" });
    await user.click(remove);
    expect(screen.getByRole("dialog", { name: "Excluir evento?" }).textContent).toContain(event.name);
    await user.click(screen.getByRole("button", { name: "Voltar" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(fetch.mock.calls.some(([, options]) => options?.method === "DELETE")).toBe(false);
    await user.click(remove);
    await user.click(screen.getByRole("button", { name: "Excluir evento" }));
    await screen.findByText(/Nenhum evento cadastrado/);
    expect(fetch.mock.calls.filter(([, options]) => options?.method === "DELETE")).toHaveLength(1);
  });

  it("previews an organizer map and blocks duplicates against saved seats", async () => {
    const path = "/api/inventory/organizer/events";
    const fetch = vi.fn(async (url: string, options?: RequestInit) => {
      if (url === "/api/iam/session")
        return Response.json({
          ...session,
          user: { ...session.user, roles: ["Organizador"] },
        });
      if (url === path)
        return Response.json([{ ...event, status: "DRAFT", soldCount: 0, seatCount: 1 }]);
      if (url === `${path}/${event.id}/map`)
        return Response.json([{ sector: "Pista", row: "A", number: 1, priceCents: 5000, lotName: "Lote inicial" }]);
      if (url === `${path}/${event.id}/lots` && options?.method === "POST")
        return Response.json({ seatCount: 3 });
      throw Error(`Unexpected request ${url}`);
    });
    vi.stubGlobal("fetch", fetch);
    const user = userEvent.setup();
    render(<App />);
    await user.click(await screen.findByRole("button", { name: "Editar" }));
    expect(screen.getByRole("heading", { name: "Editar evento" })).toBeTruthy();
    await user.click(screen.getByRole("button", { name: "Lotes e mapa" }));
    await screen.findByRole("heading", { name: "Pista · Fileira A" });
    await user.type(screen.getByLabelText("Nome do lote"), "Lote extra");
    await user.type(screen.getByLabelText("Preço por assento (R$)"), "50");
    await user.type(screen.getByLabelText("Nome do setor"), "Pista");
    await user.type(screen.getByLabelText("Fileira da linha 1"), "A");
    await user.type(screen.getByLabelText("Último assento da linha 1"), "1");
    const save = screen.getByRole("button", { name: "Salvar lote" });
    expect(screen.getByRole("alert").textContent).toContain("assentos repetidos");
    expect(save.hasAttribute("disabled")).toBe(true);
    const sector = screen.getByLabelText("Nome do setor");
    await user.clear(sector);
    await user.type(sector, "Balcão");
    expect(screen.getByRole("heading", { name: "Balcão · Fileira A" })).toBeTruthy();
    expect(save.hasAttribute("disabled")).toBe(false);
    await user.click(screen.getByRole("button", { name: /Adicionar fileira/ }));
    await user.type(screen.getByLabelText("Fileira da linha 2"), "B");
    await user.type(screen.getByLabelText("Último assento da linha 2"), "2");
    expect(screen.getByRole("heading", { name: "Balcão · Fileira B" })).toBeTruthy();
    await user.click(save);
    await screen.findByText("Lote salvo.");
    const request = fetch.mock.calls.find(([url]) => url.endsWith("/lots"));
    expect(JSON.parse(String(request?.[1]?.body))).toEqual({
      name: "Lote extra",
      priceCents: 5000,
      rows: [
        { sector: "Balcão", row: "A", firstSeat: 1, lastSeat: 1 },
        { sector: "Balcão", row: "B", firstSeat: 1, lastSeat: 2 },
      ],
    });
  });
  it("opens an existing paid order and shows asynchronous ticket issuance", async () => {
    const order = {
      ...reservation,
      id: "paid-order",
      status: "PAID",
      paymentStatus: "APPROVED",
      history: [],
    };
    vi.stubGlobal(
      "fetch",
      vi.fn(async (path: string) => {
        if (path === "/api/iam/session") return Response.json(session);
        if (path === "/api/inventory/events") return Response.json([event]);
        if (path === "/api/orders") return Response.json([order]);
        if (path === "/api/orders/paid-order") return Response.json(order);
        if (path === "/api/delivery/orders/paid-order/tickets")
          return Response.json([]);
        throw Error(`Unexpected request ${path}`);
      }),
    );
    const user = userEvent.setup();
    render(<App />);
    await user.click(await screen.findByRole("button", { name: "Ingressos" }));
    await user.click(
      await screen.findByRole("button", { name: "Ver ingressos ↗" }),
    );
    await screen.findByRole("heading", {
      name: "Estamos emitindo seus ingressos",
    });
    expect(screen.queryByRole("button", { name: "Baixar PDF ↓" })).toBeNull();
  });
  it("requires selection and sends multiple seats atomically before creating an order", async () => {
    const fetch = fakeServer();
    const user = userEvent.setup();
    render(<App />);
    await user.click(
      await screen.findByRole("button", { name: "Ver assentos ↗" }),
    );
    const reserve = screen.getByRole("button", { name: "Reservar assentos →" });
    expect(reserve.hasAttribute("disabled")).toBe(true);
    await user.click(screen.getByRole("button", { name: /assento 1, Livre/ }));
    await user.click(screen.getByRole("button", { name: /assento 2, Livre/ }));
    await user.click(reserve);
    await screen.findByRole("heading", { name: "Revise sua reserva" });
    expect(fetch.mock.calls.some(([path]) => path === "/api/orders")).toBe(false);
    await user.click(screen.getByRole("button", { name: "Continuar para o pedido" }));
    await screen.findByRole("heading", { name: "Pagamento simulado" });
    const request = fetch.mock.calls.find(([path]) =>
      path.endsWith("/reservations"),
    )!;
    expect(JSON.parse(request[1]!.body as string)).toEqual({
      seatIds: ["a", "b"],
    });
    expect(
      (request[1]!.headers as Record<string, string>)["Idempotency-Key"],
    ).toBeTruthy();
    expect(screen.getByRole("timer").textContent).toBe("10:00");
  });
  it("explains atomic conflict and returns to selection without inventing an order", async () => {
    const fetch = fakeServer(true);
    const user = userEvent.setup();
    render(<App />);
    await user.click(
      await screen.findByRole("button", { name: "Ver assentos ↗" }),
    );
    await user.click(screen.getByRole("button", { name: /assento 1, Livre/ }));
    await user.click(
      screen.getByRole("button", { name: "Reservar assentos →" }),
    );
    await waitFor(() =>
      expect(screen.getByRole("alert").textContent).toContain(
        "Nenhum assento desta tentativa foi bloqueado",
      ),
    );
    expect(fetch.mock.calls.some(([path]) => path === "/api/orders")).toBe(
      false,
    );
    expect(
      screen
        .getByRole("button", { name: "Reservar assentos →" })
        .hasAttribute("disabled"),
    ).toBe(true);
  });
});

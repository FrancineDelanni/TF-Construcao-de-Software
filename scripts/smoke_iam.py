#!/usr/bin/env python3
"""Smoke de Identidade e Governança (E1: US-01..US-08 e US-41) contra o Compose em execução.

Pré-requisitos: stack no ar (`docker compose up --build -d --wait`), Python 3.9+, só biblioteca
padrão. Usa os usuários fictícios do realm (senha PulsePass123!). Não imprime tokens nem senhas.

Efeitos colaterais (dados fictícios): cadastra e remove o organizador de `cliente2`, cria um
rascunho de evento desse organizador, bloqueia e desbloqueia `operador` e gera registros de
auditoria (que por desenho nunca são apagados). Termina com código 1 se algum teste falhar.

Uso:  python3 scripts/smoke_iam.py            # roteiro padrão
      python3 scripts/smoke_iam.py --register # também cria uma conta nova pelo formulário do Keycloak
"""
import datetime
import html.parser
import http.cookiejar
import json
import os
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from smoke import BASE, LoginForm, LoopbackCookiePolicy  # noqa: E402  (reaproveita o login do smoke.py)

KEYCLOAK = os.environ.get('PULSEPASS_KEYCLOAK', 'http://localhost:8081').rstrip('/')
PASSWORD = 'PulsePass123!'
LOGIN_TIMEOUT = 90
REQUEST_TIMEOUT = 60  # máquina local com ~11 containers: chamadas de 2-3 s e picos são normais
RESULTS = []
# Só conta registros de auditoria criados por esta execução (não confunde com rodadas anteriores).
STARTED = (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(seconds=30)).strftime('%Y-%m-%dT%H:%M:%SZ')


# ----------------------------------------------------------------------------- infraestrutura

class Skip(Exception):
    pass


def step(label):
    """Executa o teste na hora; falha de um teste não interrompe os demais."""
    def run(fn):
        try:
            fn()
            RESULTS.append(('PASS', label)); print(f'PASS  {label}')
        except Skip as why:
            RESULTS.append(('SKIP', label)); print(f'SKIP  {label}\n        {why}')
        except AssertionError as why:
            RESULTS.append(('FAIL', label)); print(f'FAIL  {label}\n        {why}')
        except Exception as why:  # erro de rede, JSON inesperado etc.
            RESULTS.append(('FAIL', label)); print(f'FAIL  {label}\n        {type(why).__name__}: {why}')
        return fn
    return run


def short(payload):
    text = payload if isinstance(payload, str) else json.dumps(payload, ensure_ascii=False)
    return text[:220]


def expect(result, wanted, what):
    code, payload = result
    ok = code in wanted if isinstance(wanted, (tuple, list, set)) else code == wanted
    assert ok, f'{what}: esperado HTTP {wanted}; recebido {code}: {short(payload)}'
    return payload


def expect_not_denied(result, what):
    code, payload = result
    assert code not in (401, 403), f'{what}: papel deveria ser aceito, mas recebeu {code}: {short(payload)}'


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


class Account:
    """Um navegador com cookie jar próprio, logado via Authorization Code + PKCE (como o smoke.py)."""

    def __init__(self, username):
        self.username = username
        self.jar = http.cookiejar.CookieJar(policy=LoopbackCookiePolicy())
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.token = self.csrf = None
        self.user = {}
        self.issued = 0.0

    def login(self, password=PASSWORD):
        # O Keycloak em modo dev é lento nos primeiros logins (JVM fria): timeout largo e uma nova tentativa.
        for attempt in (1, 2):
            try:
                return self._login_once(password)
            except OSError:  # TimeoutError, URLError...
                if attempt == 2:
                    raise
                self.jar.clear()
                time.sleep(2)

    def _login_once(self, password):
        page = self.http.open(BASE + '/api/iam/login', timeout=LOGIN_TIMEOUT).read().decode()
        form = LoginForm(); form.feed(page)
        if not form.action:
            return False
        form.values.update(username=self.username, password=password, credentialId='')
        post = urllib.request.Request(form.action, data=urllib.parse.urlencode(form.values).encode())
        self.http.open(post, timeout=LOGIN_TIMEOUT).read()
        return self._adopt(self.call('GET', '/api/iam/session', auth=False)[1])

    def _adopt(self, session):
        if not isinstance(session, dict) or not session.get('authenticated'):
            return False
        self.token, self.csrf = session['accessToken'], session['csrfToken']
        self.user, self.issued = session['user'], time.monotonic()
        return True

    def refresh(self):
        code, payload = self.call('POST', '/api/iam/refresh', {}, auth=False)
        return code, payload

    def call(self, method, path, body=None, headers=None, auth=True):
        # access token dura 5 min: renova antes de usar para o roteiro longo não expirar no meio
        if auth and self.token and time.monotonic() - self.issued > 240:
            code, payload = self.refresh()
            if code == 200:
                self._adopt(payload)
        out = {'Origin': BASE}
        if auth and self.token:
            out['Authorization'] = 'Bearer ' + self.token
        if self.csrf:
            out['X-CSRF-Token'] = self.csrf
        data = None
        if body is not None:
            data = json.dumps(body).encode(); out['Content-Type'] = 'application/json'
        out.update(headers or {})
        request = urllib.request.Request(BASE + path, data=data, headers=out, method=method)
        try:
            with self.http.open(request, timeout=REQUEST_TIMEOUT) as response:
                code, raw = response.status, response.read()
        except urllib.error.HTTPError as error:
            code, raw = error.code, error.read()
        try:
            return code, (json.loads(raw) if raw else None)
        except ValueError:
            return code, raw.decode('utf-8', 'replace')

    def cookie(self, name):
        return next((c.value for c in self.jar if c.name == name), None)

    @property
    def roles(self):
        return set(self.user.get('roles', []))


def raw_call(method, path, token=None, body=None, headers=None):
    """Chamada sem cookie jar e sem login: token ausente/adulterado, cookie de sessão antigo."""
    out = {'Origin': BASE}
    if token:
        out['Authorization'] = 'Bearer ' + token
    data = None
    if body is not None:
        data = json.dumps(body).encode(); out['Content-Type'] = 'application/json'
    out.update(headers or {})
    request = urllib.request.Request(BASE + path, data=data, headers=out, method=method)
    try:
        with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT) as response:
            code, raw = response.status, response.read()
    except urllib.error.HTTPError as error:
        code, raw = error.code, error.read()
    try:
        return code, (json.loads(raw) if raw else None)
    except ValueError:
        return code, raw.decode('utf-8', 'replace')


def wait_until(fetch, predicate, seconds=40, pause=1.0):
    deadline = time.monotonic() + seconds
    value = None
    while time.monotonic() < deadline:
        value = fetch()
        if predicate(value):
            return value
        time.sleep(pause)
    raise AssertionError(f'Prazo de {seconds}s excedido. Último valor: {short(value)}')


def valid_cpf():
    """CPF fictício com dígitos verificadores válidos (o IAM valida os dígitos)."""
    while True:
        digits = [random.randint(0, 9) for _ in range(9)]
        if len(set(digits)) > 1:
            break
    for size in (9, 10):
        total = sum(d * (size + 1 - i) for i, d in enumerate(digits))
        digits.append((total * 10 % 11) % 10)
    return ''.join(map(str, digits))


def tamper(token):
    head, body, signature = token.split('.')
    return '.'.join([head, body, ('A' if signature[0] != 'A' else 'B') + signature[1:]])


def iso(delta_hours):
    moment = datetime.datetime.now(datetime.timezone.utc) + datetime.timedelta(hours=delta_hours)
    return moment.strftime('%Y-%m-%dT%H:%M:%SZ')


def find_account(admin, username):
    code, payload = admin.call('GET', '/api/iam/admin/accounts?search=' + urllib.parse.quote(username) + '&max=50')
    expect((code, payload), 200, f'busca de conta {username}')
    match = [a for a in payload if a.get('username') == username]
    assert match, f'conta {username} não encontrada no Keycloak: {short(payload)}'
    return match[0]


def audit(admin, **filters):
    query = urllib.parse.urlencode({k: v for k, v in filters.items() if v is not None})
    code, payload = admin.call('GET', '/api/iam/admin/audit?' + query)
    expect((code, payload), 200, 'consulta de auditoria')
    return payload['items']


class RegisterForm(html.parser.HTMLParser):
    def __init__(self):
        super().__init__(); self.action = None; self.values = {}; self.inside = False

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == 'form' and a.get('id') == 'kc-register-form':
            self.action = a.get('action'); self.inside = True
        if self.inside and tag == 'input' and a.get('name') and a.get('type') == 'hidden':
            self.values[a['name']] = a.get('value', '')

    def handle_endtag(self, tag):
        if tag == 'form':
            self.inside = False


# ----------------------------------------------------------------------------- roteiro

def main():
    with_registration = '--register' in sys.argv
    people = {name: Account(name) for name in ('cliente1', 'organizador', 'operador', 'admin')}
    expected_role = {'cliente1': 'Cliente', 'organizador': 'Organizador', 'operador': 'Operador', 'admin': 'Admin'}
    state = {}

    def need(*names):
        for name in names:
            if not people[name].token:
                raise AssertionError(f'pré-requisito: o login de {name} falhou acima')

    print(f'Alvo: {BASE} | Keycloak: {KEYCLOAK}\n')

    # US-02 ---------------------------------------------------------------------------------
    for name in people:
        @step(f'US-02 login OIDC como {name} recebe JWT e o papel {expected_role[name]}')
        def _login(name=name):
            assert people[name].login(), f'login de {name} não criou sessão (stack no ar? realm importado?)'
            roles = people[name].roles
            assert expected_role[name] in roles, f'papéis recebidos: {sorted(roles)}'
            assert people[name].user.get('sub'), 'claim sub ausente'

    # US-08 ---------------------------------------------------------------------------------
    protected = ['/api/inventory/events', '/api/iam/admin/audit', '/api/iam/admin/organizers']

    @step('US-08 sem token → 401 em Inventory e nas rotas administrativas do IAM')
    def _no_token():
        for path in protected:
            expect(raw_call('GET', path), 401, path)

    @step('US-08 token com assinatura adulterada → 401 em Inventory e no IAM')
    def _tampered():
        need('cliente1', 'admin')
        for path, owner in (('/api/inventory/events', 'cliente1'), ('/api/iam/admin/audit', 'admin')):
            expect(raw_call('GET', path, tamper(people[owner].token)), 401, path)

    @step('US-08 token de serviço (ServiceOrders) é válido mas sem papel → 403 nas rotas de IAM/organizador')
    def _service_token():
        body = urllib.parse.urlencode({'grant_type': 'client_credentials', 'client_id': 'orders-service',
                                       'client_secret': 'local-orders-secret'}).encode()
        try:
            with urllib.request.urlopen(urllib.request.Request(
                    KEYCLOAK + '/realms/pulsepass/protocol/openid-connect/token', data=body), timeout=20) as r:
                token = json.loads(r.read())['access_token']
        except (urllib.error.URLError, KeyError, ValueError) as why:
            raise Skip(f'não foi possível obter token em {KEYCLOAK}: {why}')
        for path in ('/api/iam/admin/organizers', '/api/inventory/organizer/events'):
            expect(raw_call('GET', path, token), 403, path)

    # US-05 ---------------------------------------------------------------------------------
    everyone = {'cliente1': 200, 'organizador': 200, 'operador': 200, 'admin': 200}
    matrix = [
        ('IAM admin: organizadores', '/api/iam/admin/organizers', {'cliente1': 403, 'organizador': 403, 'operador': 403, 'admin': 200}),
        ('IAM admin: auditoria', '/api/iam/admin/audit', {'cliente1': 403, 'organizador': 403, 'operador': 403, 'admin': 200}),
        ('IAM admin: contas', '/api/iam/admin/accounts?search=cliente', {'cliente1': 403, 'organizador': 403, 'operador': 403, 'admin': 200}),
        ('IAM: meu cadastro de organizador (/organizers/me)', '/api/iam/organizers/me', {'cliente1': 404, 'organizador': 200, 'operador': 404, 'admin': 404}),
        ('Inventory: eventos do organizador', '/api/inventory/organizer/events', {'cliente1': 403, 'organizador': 200, 'operador': 403, 'admin': 403}),
        ('Inventory: catálogo (qualquer papel)', '/api/inventory/events', everyone),
    ]
    for title, path, per_user in matrix:
        @step(f'US-05 matriz de papéis: {title}')
        def _matrix(path=path, per_user=per_user):
            need(*per_user)
            wrong = []
            for name, wanted in per_user.items():
                code, payload = people[name].call('GET', path)
                if code != wanted:
                    wrong.append(f'{name}: esperado {wanted}, recebido {code} ({short(payload)})')
            assert not wrong, '; '.join(wrong)

    @step('US-05 reservar assento é exclusivo de Cliente (Organizador/Operador/Admin → 403)')
    def _reserve_is_client_only():
        need('cliente1', 'organizador', 'operador', 'admin')
        code, events = people['cliente1'].call('GET', '/api/inventory/events')
        expect((code, events), 200, 'catálogo')
        if not events:
            raise Skip('catálogo vazio: não há evento para testar')
        path = f"/api/inventory/events/{events[0]['id']}/reservations"
        body = {'seatIds': [str(uuid.uuid4())]}
        for name in ('organizador', 'operador', 'admin'):
            expect(people[name].call('POST', path, body, {'Idempotency-Key': str(uuid.uuid4())}), 403, name)
        expect_not_denied(people['cliente1'].call('POST', path, body, {'Idempotency-Key': str(uuid.uuid4())}),
                          'cliente1 reservando')

    # US-01 ---------------------------------------------------------------------------------
    @step('US-01 /api/iam/register leva ao formulário de cadastro do Keycloak (prompt=create + PKCE)')
    def _register_page():
        opener = urllib.request.build_opener(NoRedirect)
        try:
            opener.open(BASE + '/api/iam/register', timeout=20)
            raise AssertionError('esperava redirecionamento 302')
        except urllib.error.HTTPError as redirect:
            assert redirect.code in (301, 302, 303, 307), f'status {redirect.code}'
            location = redirect.headers.get('Location', '')
        query = urllib.parse.parse_qs(urllib.parse.urlsplit(location).query)
        assert query.get('prompt') == ['create'], f'sem prompt=create: {location[:160]}'
        assert query.get('code_challenge_method') == ['S256'], 'PKCE S256 ausente'
        browser = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(
            http.cookiejar.CookieJar(policy=LoopbackCookiePolicy())))
        try:
            page = browser.open(location, timeout=LOGIN_TIMEOUT).read().decode('utf-8', 'replace')
        except urllib.error.HTTPError as refused:
            raise AssertionError(
                f'o Keycloak recusou o pedido de cadastro (HTTP {refused.code}). Provável causa: '
                '"registrationAllowed": false em infra/keycloak/pulsepass-realm.json')
        assert 'kc-register-form' in page, (
            'o Keycloak não exibiu o formulário de cadastro. Provável causa: '
            '"registrationAllowed": false em infra/keycloak/pulsepass-realm.json')

    if with_registration:
        @step('US-01 cadastro de conta nova pelo Keycloak cria sessão com o papel Cliente')
        def _register_full():
            username = 'smoke' + uuid.uuid4().hex[:8]
            newcomer = Account(username)
            try:
                page = newcomer.http.open(BASE + '/api/iam/register', timeout=LOGIN_TIMEOUT).read().decode('utf-8', 'replace')
            except urllib.error.HTTPError as refused:
                raise AssertionError(f'cadastro recusado pelo Keycloak (HTTP {refused.code}): registrationAllowed=false?')
            form = RegisterForm(); form.feed(page)
            assert form.action, 'formulário de cadastro não encontrado (registrationAllowed=false?)'
            form.values.update({'username': username, 'email': username + '@pulsepass.invalid',
                                'firstName': 'Smoke', 'lastName': 'Teste',
                                'password': PASSWORD, 'password-confirm': PASSWORD})
            newcomer.http.open(urllib.request.Request(
                form.action, data=urllib.parse.urlencode(form.values).encode()), timeout=20).read()
            assert newcomer._adopt(newcomer.call('GET', '/api/iam/session', auth=False)[1]), \
                'cadastro não terminou em sessão autenticada'
            assert 'Cliente' in newcomer.roles, (
                f'conta nova veio com papéis {sorted(newcomer.roles)}; falta o grupo padrão "clientes" (papel Cliente) no realm')

    # US-06 ---------------------------------------------------------------------------------
    document = valid_cpf()
    admin = people['admin']

    def organizer(org_id):
        code, payload = admin.call('GET', f'/api/iam/admin/organizers/{org_id}')
        return expect((code, payload), 200, 'consulta de organizador')

    def synced(org_id):
        return wait_until(lambda: organizer(org_id), lambda o: (o.get('roleSync') or {}).get('state') == 'APPLIED',
                          seconds=40)

    def roles_of(username):
        return set(find_account(admin, username)['roles'])

    @step('US-06 Admin cadastra organizador (cliente2): 201, status ACTIVE e papel Organizador no Keycloak')
    def _register_organizer():
        need('admin')
        account = find_account(admin, 'cliente2')
        assert 'Cliente' in account['roles'] and not account['blocked'], f"estado inicial inesperado: {short(account)}"
        state['subject'] = account['subjectId']
        created = expect(admin.call('POST', '/api/iam/admin/organizers', {
            'subjectId': account['subjectId'], 'displayName': 'Organizador Smoke Teste', 'document': document,
            'contactEmail': 'smoke@pulsepass.invalid', 'phone': '+55 51 3000-0000'}), 201, 'cadastro')
        state['org'] = created['id']
        assert created['status'] == 'ACTIVE', short(created)
        synced(state['org'])
        assert 'Organizador' in roles_of('cliente2'), 'papel Organizador não chegou ao Keycloak'

    @step('US-06 validações: documento inválido → 422; mesma conta ou mesmo documento de novo → 409')
    def _organizer_validation():
        need('admin')
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        other = find_account(admin, 'operador')['subjectId']
        base = {'displayName': 'Outro', 'contactEmail': 'outro@pulsepass.invalid', 'phone': '+55 51 3000-0001'}
        expect(admin.call('POST', '/api/iam/admin/organizers',
                          {**base, 'subjectId': other, 'document': '111.111.111-11'}), 422, 'CPF inválido')
        expect(admin.call('POST', '/api/iam/admin/organizers',
                          {**base, 'subjectId': state['subject'], 'document': valid_cpf()}), 409, 'conta repetida')
        expect(admin.call('POST', '/api/iam/admin/organizers',
                          {**base, 'subjectId': other, 'document': document}), 409, 'documento repetido')
        assert 'Organizador' not in roles_of('operador'), 'tentativa rejeitada não pode conceder o papel'

    @step('US-06 organizador ativo cria rascunho de evento (login novo traz o papel)')
    def _organizer_can_publish():
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        organizer_session = Account('cliente2')
        assert organizer_session.login(), 'login de cliente2 falhou'
        assert 'Organizador' in organizer_session.roles, f'papéis: {sorted(organizer_session.roles)}'
        expect(organizer_session.call('GET', '/api/inventory/organizer/events'), 200, 'listar eventos próprios')
        expect(organizer_session.call('POST', '/api/inventory/organizer/events', {
            'name': 'Evento Smoke IAM', 'startsAt': '2027-06-01T20:00:00Z', 'venue': 'Local fictício'}), 201,
            'criar rascunho')

    @step('US-06 suspensão exige motivo (422); suspender → SUSPENDED e revoga o papel')
    def _suspend():
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        path = f"/api/iam/admin/organizers/{state['org']}/suspend"
        expect(admin.call('POST', path, {'reason': ''}), 422, 'suspensão sem motivo')
        done = expect(admin.call('POST', path, {'reason': 'Smoke: suspensão de teste'}), 200, 'suspender')
        assert done['status'] == 'SUSPENDED', short(done)
        synced(state['org'])
        assert 'Organizador' not in roles_of('cliente2'), 'papel Organizador não foi revogado no Keycloak'

    @step('US-06 organizador suspenso não cria evento: novo login → 403')
    def _suspended_cannot_publish():
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        session = Account('cliente2')
        assert session.login(), 'login de cliente2 falhou'
        assert 'Organizador' not in session.roles, f'papéis: {sorted(session.roles)}'
        expect(session.call('POST', '/api/inventory/organizer/events', {
            'name': 'Não deve criar', 'startsAt': '2027-06-01T20:00:00Z', 'venue': 'X'}), 403, 'criar evento suspenso')

    @step('US-06 reativar → ACTIVE e papel concedido de novo')
    def _reactivate():
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        done = expect(admin.call('POST', f"/api/iam/admin/organizers/{state['org']}/reactivate", {}), 200, 'reativar')
        assert done['status'] == 'ACTIVE', short(done)
        synced(state['org'])
        assert 'Organizador' in roles_of('cliente2'), 'papel Organizador não voltou'

    @step('US-06 remover (motivo obrigatório) → REMOVED, papel revogado e cadastro não editável')
    def _remove():
        assert state.get('org'), 'pré-requisito: cadastro do organizador falhou'
        path = f"/api/iam/admin/organizers/{state['org']}"
        expect(admin.call('POST', path + '/remove', {'reason': ''}), 422, 'remoção sem motivo')
        done = expect(admin.call('POST', path + '/remove', {'reason': 'Smoke: fim do teste'}), 200, 'remover')
        assert done['status'] == 'REMOVED', short(done)
        synced(state['org'])
        assert 'Organizador' not in roles_of('cliente2'), 'papel Organizador não foi revogado'
        expect(admin.call('PUT', path, {'displayName': 'X Y', 'document': document,
                                        'contactEmail': 'x@pulsepass.invalid', 'phone': None}),
               (409, 422), 'edição de cadastro removido')

    # US-41 ---------------------------------------------------------------------------------
    @step('US-41 Admin lista contas e não consegue bloquear a si mesmo nem outro Admin (409)')
    def _account_guards():
        need('admin')
        accounts = expect(admin.call('GET', '/api/iam/admin/accounts?max=50'), 200, 'listar contas')
        assert {'cliente1', 'cliente2', 'operador', 'admin'} <= {a['username'] for a in accounts}, \
            f"usuários do realm ausentes: {[a['username'] for a in accounts]}"
        me = find_account(admin, 'admin')['subjectId']
        expect(admin.call('POST', f'/api/iam/admin/accounts/{me}/block', {'reason': 'teste'}), 409, 'auto-bloqueio')

    @step('US-41 bloquear `operador`: sessão IAM existente cai (401), novo login é negado')
    def _block():
        need('admin', 'operador')
        target = find_account(admin, 'operador')
        state['operador'] = target['subjectId']
        expect(admin.call('POST', f"/api/iam/admin/accounts/{target['subjectId']}/block", {'reason': ''}), 422,
               'bloqueio sem motivo')
        blocked = expect(admin.call('POST', f"/api/iam/admin/accounts/{target['subjectId']}/block",
                                    {'reason': 'Smoke: bloqueio de teste'}), 200, 'bloquear')
        assert blocked['blocked'] is True, short(blocked)
        wait_until(lambda: find_account(admin, 'operador'), lambda a: a['enabled'] is False, seconds=30)
        code, payload = people['operador'].refresh()
        assert code == 401, f'refresh da sessão anterior deveria dar 401, deu {code}: {short(payload)}'
        assert not Account('operador').login(), 'conta bloqueada conseguiu autenticar'

    @step('US-41 desbloquear `operador`: login volta a funcionar')
    def _unblock():
        need('admin')
        assert state.get('operador'), 'pré-requisito: bloqueio falhou acima'
        expect(admin.call('POST', f"/api/iam/admin/accounts/{state['operador']}/unblock", {}), 200, 'desbloquear')
        wait_until(lambda: find_account(admin, 'operador'), lambda a: a['enabled'] is True, seconds=30)
        session = Account('operador')
        assert session.login() and 'Operador' in session.roles, 'login do operador não voltou'

    # US-03 / US-04 --------------------------------------------------------------------------
    @step('US-03 refresh exige Origin e CSRF (403 sem eles) e renova a sessão mantendo a identidade')
    def _refresh():
        session = Account('cliente1')
        assert session.login(), 'login falhou'
        sub = session.user['sub']
        code, payload = session.call('POST', '/api/iam/refresh', {}, {'X-CSRF-Token': 'invalido'}, auth=False)
        assert code == 403, f'CSRF inválido deveria dar 403, deu {code}: {short(payload)}'
        code, payload = session.refresh()
        expect((code, payload), 200, 'refresh')
        assert payload['authenticated'] and payload['user']['sub'] == sub and payload['accessToken'], short(payload)
        state['cliente1_cookie'] = session.cookie('PULSEPASS_SESSION')
        state['cliente1_csrf'] = payload['csrfToken']
        state['session'] = session

    @step('US-04 logout encerra a sessão; reutilizar o cookie antigo → 401 (refresh revogado)')
    def _logout():
        session = state.get('session')
        assert session, 'pré-requisito: sessão do passo anterior'
        expect(session.call('POST', '/api/iam/logout', {}, auth=False), 200, 'logout')
        _, current = session.call('GET', '/api/iam/session', auth=False)
        assert current == {'authenticated': False}, short(current)
        cookie = state['cliente1_cookie']
        assert cookie, 'cookie de sessão não encontrado'
        replay = raw_call('POST', '/api/iam/refresh', body={},
                          headers={'Cookie': 'PULSEPASS_SESSION=' + cookie, 'X-CSRF-Token': state['cliente1_csrf']})
        assert replay[0] == 401, f'cookie antigo deveria dar 401, deu {replay[0]}: {short(replay[1])}'

    # US-07 ---------------------------------------------------------------------------------
    @step('US-07 trilha mostra quem/quando/ação/origem e filtra por usuário, ação e período')
    def _audit_filters():
        need('admin')
        started = audit(admin, user='cliente1', action='SESSION_STARTED')
        assert started, 'nenhum SESSION_STARTED para cliente1'
        sample = started[0]
        for field in ('occurredAt', 'action', 'outcome', 'actorName', 'ipAddress'):
            assert field in sample, f'campo {field} ausente: {short(sample)}'
        assert all(r['action'] == 'SESSION_STARTED' for r in started), 'filtro por ação vazou outras ações'
        assert audit(admin, action='SESSION_STARTED', **{'from': iso(-2), 'to': iso(1)}), 'período atual sem registros'
        assert not audit(admin, action='SESSION_STARTED', **{'from': iso(1), 'to': iso(2)}), 'período futuro com registros'
        expect(admin.call('GET', f"/api/iam/admin/audit?from={iso(2)}&to={iso(1)}"), 422, 'período invertido')

    @step('US-07 mudanças de papel/conta, refresh e logout desta execução aparecem na trilha')
    def _audit_actions():
        need('admin')
        missing = []
        for action in ('ORGANIZER_REGISTERED', 'ORGANIZER_SUSPENDED', 'ORGANIZER_REACTIVATED', 'ORGANIZER_REMOVED',
                       'ACCOUNT_BLOCKED', 'ACCOUNT_UNBLOCKED', 'SESSION_REFRESHED', 'SESSION_ENDED',
                       'CSRF_REJECTED'):
            try:
                wait_until(lambda a=action: audit(admin, action=a, **{'from': STARTED}), bool, seconds=20, pause=2)
            except AssertionError:
                missing.append(action)
        assert not missing, f'ações sem registro: {missing}'

    @step('US-07 auditoria não vaza o documento do organizador')
    def _audit_privacy():
        need('admin')
        rows = audit(admin, action='ORGANIZER_REGISTERED', **{'from': STARTED})
        assert rows, 'não há registro ORGANIZER_REGISTERED desta execução'
        assert document not in json.dumps(rows), 'o documento apareceu na trilha de auditoria'

    @step('US-07 falhas de login do Keycloak (LOGIN_ERROR) são importadas para a trilha (até ~75 s)')
    def _audit_keycloak_import():
        need('admin')
        assert not Account('cliente1').login(password='senha-errada'), 'login com senha errada foi aceito!'
        wait_until(lambda: audit(admin, action='LOGIN_ERROR', **{'from': STARTED}), bool, seconds=75, pause=5)

    @step('US-07 trilha é somente leitura (PUT/POST/DELETE → 404/405) e a cadeia de selos é íntegra')
    def _audit_integrity():
        need('admin')
        for method in ('PUT', 'POST', 'DELETE', 'PATCH'):
            for path in ('/api/iam/admin/audit', '/api/iam/admin/audit/1'):
                code, payload = admin.call(method, path, {} if method != 'DELETE' else None)
                assert code in (404, 405), f'{method} {path} → {code} {short(payload)}'
        check = expect(admin.call('GET', '/api/iam/admin/audit/verification'), 200, 'verificação')
        assert check['valid'] is True and check['checked'] > 0, short(check)

    # ---------------------------------------------------------------------------------------
    # limpeza: nunca deixar cliente2 como organizador se o roteiro quebrou no meio
    if state.get('org') and admin.token:
        code, current = admin.call('GET', f"/api/iam/admin/organizers/{state['org']}")
        if code == 200 and current['status'] != 'REMOVED':
            admin.call('POST', f"/api/iam/admin/organizers/{state['org']}/remove", {'reason': 'Smoke: limpeza'})
            print('\nAviso: roteiro interrompido no meio; cadastro de organizador de cliente2 removido na limpeza.')
    if state.get('operador') and admin.token:
        code, current = admin.call('GET', '/api/iam/admin/accounts?search=operador&max=50')
        if code == 200 and any(a['username'] == 'operador' and a['blocked'] for a in current):
            admin.call('POST', f"/api/iam/admin/accounts/{state['operador']}/unblock", {})
            print('Aviso: `operador` ficou bloqueado e foi desbloqueado na limpeza.')

    total = {kind: sum(1 for k, _ in RESULTS if k == kind) for kind in ('PASS', 'FAIL', 'SKIP')}
    print(f"\nResumo: {total['PASS']} passaram, {total['FAIL']} falharam, {total['SKIP']} ignorados")
    return 1 if total['FAIL'] else 0


if __name__ == '__main__':
    sys.exit(main())
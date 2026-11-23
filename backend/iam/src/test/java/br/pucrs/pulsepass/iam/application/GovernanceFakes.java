package br.pucrs.pulsepass.iam.application;

import br.pucrs.pulsepass.iam.domain.AuditChain;
import br.pucrs.pulsepass.iam.domain.AuditEntry;
import br.pucrs.pulsepass.iam.domain.OrganizerStatus;
import br.pucrs.pulsepass.iam.infrastructure.persistence.SessionStore;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * In-memory ports for application unit tests. SQL behavior (locks, unique indexes, triggers,
 * atomic rollback) is exercised against PostgreSQL in GovernancePersistenceIT.
 */
final class GovernanceFakes {
  static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();

  private GovernanceFakes() {}

  static final class NoTransactions implements PlatformTransactionManager {
    int commits;
    int rollbacks;

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
      return new SimpleTransactionStatus();
    }

    @Override
    public void commit(TransactionStatus status) {
      commits++;
    }

    @Override
    public void rollback(TransactionStatus status) {
      rollbacks++;
    }
  }

  static final class MemoryAuditStore implements AuditStore {
    final List<AuditChain.Link> links = new ArrayList<>();
    final Map<String, Long> cursors = new HashMap<>();
    String head = AuditChain.GENESIS;
    boolean failInserts;

    @Override
    public String lockHead() {
      return head;
    }

    @Override
    public boolean hasSourceEvent(String sourceEventId) {
      return links.stream().anyMatch(l -> sourceEventId.equals(l.entry().sourceEventId()));
    }

    @Override
    public long insert(AuditEntry entry, String previousHash, String hash) {
      if (failInserts) throw new IllegalStateException("banco de auditoria indisponível");
      long seq = links.size() + 1L;
      links.add(new AuditChain.Link(seq, previousHash, hash, entry));
      return seq;
    }

    @Override
    public void advanceHead(long seq, String hash) {
      head = hash;
    }

    @Override
    public String headHash() {
      return head;
    }

    @Override
    public List<AuditRecord> search(AuditQuery query) {
      return links.stream()
          .map(AuditChain.Link::entry)
          .filter(
              e ->
                  query.user() == null
                      || query.user().equals(e.subjectId())
                      || query.user().equals(e.actorId())
                      || query.user().equalsIgnoreCase(String.valueOf(e.subjectName()))
                      || query.user().equalsIgnoreCase(String.valueOf(e.actorName())))
          .filter(e -> query.action() == null || query.action().equals(e.action()))
          .filter(e -> query.source() == null || query.source().equals(e.source()))
          .filter(e -> query.from() == null || !e.occurredAt().isBefore(query.from()))
          .filter(e -> query.to() == null || e.occurredAt().isBefore(query.to()))
          .sorted(Comparator.comparing(AuditEntry::occurredAt).reversed())
          .skip((long) query.page() * query.size())
          .limit(query.size() + 1L)
          .map(MemoryAuditStore::record)
          .toList();
    }

    private static AuditRecord record(AuditEntry e) {
      try {
        Map<String, String> details = JSON.readValue(e.details(), new TypeReference<>() {});
        return new AuditRecord(
            0, e.id(), e.occurredAt(), e.occurredAt(), e.source(), e.action(), e.outcome(),
            e.actorId(), e.actorName(), e.subjectId(), e.subjectName(), e.targetType(),
            e.targetId(), e.ipAddress(), e.userAgent(), e.reason(), details);
      } catch (Exception error) {
        throw new IllegalStateException(error);
      }
    }

    @Override
    public void forEachLink(Consumer<AuditChain.Link> consumer) {
      links.forEach(consumer);
    }

    @Override
    public long importCursor(String source) {
      return cursors.getOrDefault(source, 0L);
    }

    @Override
    public void advanceImportCursor(String source, long eventTime) {
      cursors.merge(source, eventTime, Math::max);
    }

    List<String> actions() {
      return links.stream().map(l -> l.entry().action()).toList();
    }

    AuditEntry last(String action) {
      return links.reversed().stream()
          .map(AuditChain.Link::entry)
          .filter(e -> e.action().equals(action))
          .findFirst()
          .orElseThrow();
    }
  }

  static final class MemoryOrganizerStore implements OrganizerStore {
    final Map<UUID, Organizer> rows = new LinkedHashMap<>();

    @Override
    public List<Organizer> list(OrganizerStatus status) {
      return rows.values().stream().filter(o -> status == null || o.status() == status).toList();
    }

    @Override
    public Optional<Organizer> find(UUID id) {
      return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Optional<Organizer> lock(UUID id) {
      return find(id);
    }

    @Override
    public Optional<Organizer> currentForSubject(String subjectId) {
      return rows.values().stream()
          .filter(o -> o.subjectId().equals(subjectId) && o.status() != OrganizerStatus.REMOVED)
          .findFirst();
    }

    @Override
    public Optional<Organizer> latestForSubject(String subjectId) {
      return currentForSubject(subjectId)
          .or(
              () ->
                  rows.values().stream()
                      .filter(o -> o.subjectId().equals(subjectId))
                      .reduce((first, second) -> second));
    }

    @Override
    public boolean anyForSubject(String subjectId) {
      return rows.values().stream().anyMatch(o -> o.subjectId().equals(subjectId));
    }

    @Override
    public boolean documentInUse(String document, UUID except) {
      return rows.values().stream()
          .anyMatch(
              o ->
                  o.profile().document().equals(document)
                      && o.status() != OrganizerStatus.REMOVED
                      && !o.id().equals(except));
    }

    @Override
    public void insert(Organizer organizer) {
      rows.put(organizer.id(), stamp(organizer));
    }

    @Override
    public void update(Organizer organizer) {
      var stored = rows.get(organizer.id());
      if (stored == null || stored.version() != organizer.version() - 1)
        throw new IllegalStateException("versão inesperada");
      rows.put(organizer.id(), stamp(organizer));
    }

    private static Organizer stamp(Organizer o) {
      Instant now = Instant.now();
      return new Organizer(
          o.id(), o.subjectId(), o.username(), o.profile(), o.status(), o.statusReason(),
          o.version(), o.createdAt() == null ? now : o.createdAt(), o.createdBy(), now,
          o.updatedBy());
    }
  }

  static final class MemoryAccountStore implements AccountStore {
    final Map<String, Decision> rows = new HashMap<>();

    @Override
    public Optional<Decision> find(String subjectId) {
      return Optional.ofNullable(rows.get(subjectId));
    }

    @Override
    public Map<String, Decision> findAll(Collection<String> subjectIds) {
      var result = new HashMap<String, Decision>();
      subjectIds.forEach(id -> find(id).ifPresent(d -> result.put(id, d)));
      return result;
    }

    @Override
    public Decision lock(String subjectId, String username) {
      return rows.computeIfAbsent(
          subjectId, id -> new Decision(id, username, false, null, 0, Instant.now(), "iam"));
    }

    @Override
    public void save(Decision decision) {
      rows.put(decision.subjectId(), decision);
    }
  }

  static final class MemorySyncStore implements ProviderSyncStore {
    final Map<String, State> rows = new LinkedHashMap<>();
    final Set<String> leased = new HashSet<>();
    final Set<String> delayed = new HashSet<>();
    final List<Duration> retries = new ArrayList<>();

    private static String key(String subject, Attribute attribute) {
      return subject + "|" + attribute;
    }

    @Override
    public void desire(String subjectId, Attribute attribute, boolean desired) {
      String key = key(subjectId, attribute);
      var current = rows.get(key);
      rows.put(
          key,
          current == null
              ? new State(subjectId, attribute, desired, 1, 0, 0, null)
              : new State(subjectId, attribute, desired, current.version() + 1, current.appliedVersion(), 0, null));
      delayed.remove(key);
    }

    @Override
    public List<Task> claim(String subjectId, int limit, Duration lease) {
      var tasks = new ArrayList<Task>();
      for (var entry : rows.entrySet()) {
        var s = entry.getValue();
        if (tasks.size() >= limit) break;
        if (s.appliedVersion() >= s.version() || leased.contains(entry.getKey())) continue;
        if (delayed.contains(entry.getKey())) continue;
        if (subjectId != null && !subjectId.equals(s.subjectId())) continue;
        leased.add(entry.getKey());
        tasks.add(new Task(s.subjectId(), s.attribute(), s.desired(), s.version(), s.attempts()));
      }
      return tasks;
    }

    @Override
    public void succeeded(Task task, String terminalError) {
      String key = key(task.subjectId(), task.attribute());
      var s = rows.get(key);
      leased.remove(key);
      rows.put(
          key,
          new State(
              s.subjectId(), s.attribute(), s.desired(), s.version(),
              Math.max(s.appliedVersion(), task.version()), 0,
              s.version() == task.version() ? terminalError : null));
    }

    @Override
    public void failed(Task task, String error, Duration retryIn) {
      String key = key(task.subjectId(), task.attribute());
      var s = rows.get(key);
      leased.remove(key);
      retries.add(retryIn);
      if (s.version() != task.version()) return;
      delayed.add(key);
      rows.put(
          key,
          new State(s.subjectId(), s.attribute(), s.desired(), s.version(), s.appliedVersion(),
              s.attempts() + 1, error));
    }

    /** The backoff elapsed: delayed tasks become due again. */
    void elapse() {
      delayed.clear();
    }

    @Override
    public Map<String, State> states(Collection<String> subjectIds, Attribute attribute) {
      var result = new HashMap<String, State>();
      for (String id : subjectIds) {
        var s = rows.get(key(id, attribute));
        if (s != null) result.put(id, s);
      }
      return result;
    }

    State state(String subject, Attribute attribute) {
      return rows.get(key(subject, attribute));
    }
  }

  static final class RecordingEvents implements GovernanceEvents {
    final List<String> changes = new ArrayList<>();
    final List<OrganizerStore.Organizer> organizers = new ArrayList<>();

    @Override
    public void organizerChanged(OrganizerStore.Organizer organizer, String change) {
      changes.add(change);
      organizers.add(organizer);
    }
  }

  static final class FakeIdentity implements IdentityProvider {
    final Map<String, Account> accounts = new LinkedHashMap<>();
    final Map<String, Set<String>> roles = new HashMap<>();
    final List<String> calls = new ArrayList<>();
    final List<ProviderEvent> events = new ArrayList<>();
    final List<Long> eventQueries = new ArrayList<>();
    boolean unavailable;

    Account add(String id, String username, String... realmRoles) {
      var account = new Account(id, username, username + "@pulsepass.invalid", username, "Demo", true);
      accounts.put(id, account);
      roles.put(id, new TreeSet<>(List.of(realmRoles)));
      return account;
    }

    private void reachable() {
      if (unavailable) throw new Unavailable("Keycloak indisponível");
    }

    private void exists(String id) {
      if (!accounts.containsKey(id)) throw new AccountNotFound("Conta inexistente: " + id);
    }

    @Override
    public Optional<Account> account(String subjectId) {
      reachable();
      return Optional.ofNullable(accounts.get(subjectId));
    }

    @Override
    public Optional<Account> accountByUsername(String username) {
      reachable();
      return accounts.values().stream().filter(a -> a.username().equals(username)).findFirst();
    }

    @Override
    public List<Account> search(String query, int first, int max) {
      reachable();
      return accounts.values().stream()
          .filter(a -> query.isBlank() || a.username().contains(query) || a.email().contains(query))
          .skip(first)
          .limit(max)
          .toList();
    }

    @Override
    public List<String> realmRoles(String subjectId) {
      reachable();
      return List.copyOf(roles.getOrDefault(subjectId, Set.of()));
    }

    @Override
    public void grantRealmRole(String subjectId, String role) {
      reachable();
      exists(subjectId);
      roles.get(subjectId).add(role);
      calls.add("grant:" + role + ":" + subjectId);
    }

    @Override
    public void revokeRealmRole(String subjectId, String role) {
      reachable();
      exists(subjectId);
      roles.get(subjectId).remove(role);
      calls.add("revoke:" + role + ":" + subjectId);
    }

    @Override
    public void setEnabled(String subjectId, boolean enabled) {
      reachable();
      exists(subjectId);
      var a = accounts.get(subjectId);
      accounts.put(
          subjectId, new Account(a.id(), a.username(), a.email(), a.firstName(), a.lastName(), enabled));
      calls.add((enabled ? "enable:" : "disable:") + subjectId);
    }

    @Override
    public void logoutSessions(String subjectId) {
      reachable();
      exists(subjectId);
      calls.add("logout:" + subjectId);
    }

    @Override
    public List<ProviderEvent> events(Long fromMillis, int first, int max, Collection<String> types) {
      reachable();
      if (first == 0) eventQueries.add(fromMillis);
      return events.stream()
          .filter(e -> fromMillis == null || e.time() >= fromMillis)
          .filter(e -> types.contains(e.type()))
          .sorted(Comparator.comparingLong(ProviderEvent::time))
          .skip(first)
          .limit(max)
          .toList();
    }
  }

  /** SessionStore without Redis that records which subjects had their sessions ended. */
  static final class RecordingSessions extends SessionStore {
    final List<String> revoked = new ArrayList<>();

    RecordingSessions() {
      super(null, null);
    }

    @Override
    public int deleteAllFor(String sub) {
      revoked.add(sub);
      return 1;
    }
  }

  /** Wires every service over the in-memory ports, as Spring does over the JDBC adapters. */
  static final class World {
    final NoTransactions transactions = new NoTransactions();
    final MemoryAuditStore auditStore = new MemoryAuditStore();
    final MemoryOrganizerStore organizerStore = new MemoryOrganizerStore();
    final MemoryAccountStore accountStore = new MemoryAccountStore();
    final MemorySyncStore syncStore = new MemorySyncStore();
    final RecordingEvents events = new RecordingEvents();
    final FakeIdentity identity = new FakeIdentity();
    final RecordingSessions sessions = new RecordingSessions();
    final AuditChain chain = new AuditChain(new byte[32]);
    final AuditTrail audit = new AuditTrail(auditStore, chain, JSON, transactions);
    final ProviderSync sync = new ProviderSync(syncStore, identity, audit, transactions);
    final OrganizerService organizers =
        new OrganizerService(organizerStore, accountStore, sync, audit, events, identity, transactions);
    final AccountService accounts =
        new AccountService(identity, accountStore, organizerStore, sync, audit, sessions, transactions);
    final Actor admin = new Actor("sub-admin", "admin");
    final Origin origin = new Origin("203.0.113.10", "JUnit");
  }
}

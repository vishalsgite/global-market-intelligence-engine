package com.zerored.gmie.storage;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;

/** Operational quote storage. Uses a separate database, migration, roles and admission policy. */
public final class OperationalRepository {
    static final String SCHEMA = "gmie_operational";
    private static final String MIGRATOR = "gmie_ops_migrator";
    private static final String RUNTIME = "gmie_ops_runtime";
    private static final String JANITOR = "gmie_ops_janitor";
    private static final SourceCatalog.ProviderId PROVIDER = new SourceCatalog.ProviderId(SourceCatalog.Family.UPSTOX, "UPSTOX");

    public enum Environment { VERIFICATION, PRODUCTION }
    public enum Audience { SERVICE_3, CONSTITUENT_ENGINE }
    public enum Disclosure { QUALIFIED, CORRECTED, WITHDRAWN, CONFLICTING, UNAVAILABLE, STALE, SESSION_CLOSED }
    public enum ReservationState { RESERVED, ACCOUNT_LIMIT, DATASET_LIMIT, ROUTE_LIMIT, DENIED }
    public enum Admission { STORED, DUPLICATE, CONFLICT, REPLAY, FENCED, DENIED, INCOMPATIBLE, ORDER_UNPROVEN }

    public record Route(UUID id, String dataset, String instrument) {
        public Route {
            Objects.requireNonNull(id);
            dataset = identifier(dataset);
            if (instrument == null || instrument.length() > 100) throw new IllegalArgumentException("Invalid operational instrument");
        }
        @Override public String toString() { return "Operational quote route"; }
    }

    public record AccountRoute(Route route, UUID account, TemporalEvidence.Window session) { }

    public record Reservation(ReservationState state, Optional<Dispatch> dispatch) { }

    public record Lease(UUID route, UUID owner, long fence) {
        public Lease {
            Objects.requireNonNull(route);
            Objects.requireNonNull(owner);
            if (fence < 1) throw new IllegalArgumentException("Invalid operational fence");
        }
    }

    public record Dispatch(Lease lease, UUID attempt, String credentialEdition) {
        public Dispatch {
            Objects.requireNonNull(lease);
            Objects.requireNonNull(attempt);
            if (credentialEdition == null || !credentialEdition.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")) {
                throw new IllegalArgumentException("Invalid operational secret reference");
            }
        }
        @Override public String toString() { return "Operational dispatch"; }
    }

    public record Edition(Instant source, Instant generated, Instant received, String edition,
                          Optional<String> predecessor, Observation.Change action, Optional<BigDecimal> amount) {
        public Edition {
            Objects.requireNonNull(source);
            Objects.requireNonNull(generated);
            Objects.requireNonNull(received);
            edition = identifier(edition);
            predecessor = Objects.requireNonNull(predecessor).map(SourceCatalog::identifier);
            Objects.requireNonNull(action);
            Objects.requireNonNull(amount);
            if (source.isAfter(generated) || generated.isAfter(received)
                    || (action == Observation.Change.ORIGINAL) != predecessor.isEmpty()
                    || (action == Observation.Change.WITHDRAWAL) != amount.isEmpty()
                    || action == Observation.Change.REPRINT || action == Observation.Change.REVISION
                    || predecessor.filter(edition::equals).isPresent()
                    || amount.filter(value -> value.signum() <= 0 || value.precision() > 38 || value.scale() > 18).isPresent()) {
                throw new IllegalArgumentException("Invalid operational quote edition");
            }
        }
    }

    public record View(String logicalId, String revisionId, String edition, Optional<String> predecessor, Observation.Change action,
                       Optional<BigDecimal> amount, Instant source, Instant generated, Instant received, Instant committed,
                       Instant visible, Instant expires, String definition, String calendar, String basis, String unit,
                       String rightsEvidence, String ownerEvidence, Optional<String> revisionEvidence, String clockAuthority) { }
    public record Progress(Instant watermark, long editions, Instant advancedAt) { }

    /** Unreleased, withheld and withdrawn values are represented by a null amount. */
    public record ReleasedQuote(UUID recipient, Disclosure state, String logicalId, String revisionId, String predecessor,
                                String edition, BigDecimal amount, String unit, String basis, Instant source, Instant generated,
                                Instant received, Instant committed, Instant visible, Instant expires) {
        private ReleasedQuote withheld(Disclosure disposition) {
            return new ReleasedQuote(recipient, disposition, logicalId, revisionId, predecessor, edition, null,
                    unit, basis, source, generated, received, committed, visible, expires);
        }
    }

    public static final class Unavailable extends RuntimeException {
        private final boolean denied;
        private final boolean quarantined;
        Unavailable(String boundary, String sqlState) {
            super("GMIE operational " + boundary + " unavailable" + (sqlState == null ? "" : " (SQLSTATE " + sqlState + ")"));
            quarantined="recovery quarantine".equals(boundary);
            denied=quarantined || "installation identity".equals(boundary) || sqlState!=null &&
                    (sqlState.startsWith("28") || sqlState.startsWith("42"));
        }
        public boolean denied() { return denied; }
        public boolean quarantined() { return quarantined; }
    }

    private final DataSource runtime;
    private final UUID installation;
    private final Environment environment;
    private final ThreadLocal<ReadWindow> readWindow = new ThreadLocal<>();
    private final java.util.concurrent.atomic.AtomicLong snapshotRetries = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong snapshotQueries = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong snapshotAttempts = new java.util.concurrent.atomic.AtomicLong();

    private OperationalRepository(DataSource runtime, UUID installation, Environment environment) {
        this.runtime = Objects.requireNonNull(runtime);
        this.installation = Objects.requireNonNull(installation);
        this.environment = Objects.requireNonNull(environment);
    }

    /** Reader-only boot can wait for PostgreSQL. Every operation still verifies the connection before use. */
    public static OperationalRepository supervised(DataSource runtime, UUID installation) {
        return new OperationalRepository(runtime,installation,Environment.PRODUCTION);
    }

    public static OperationalRepository open(DataSource runtime, UUID installation, Environment environment) {
        var repository = new OperationalRepository(runtime, installation, environment);
        try (var connection = runtime.getConnection()) {
            verify(connection, installation, environment, RUNTIME);
            try (var statement = connection.prepareStatement("SELECT 1 FROM gmie_operational.acquisition_now LIMIT 0")) {
                statement.execute();
            }
        } catch (SQLException failure) {
            throw new Unavailable("repository qualification", failure.getSQLState());
        }
        return repository;
    }

    /** Migration credentials are supplied to a separate operator invocation and never held by the worker. */
    public static void migrate(DataSource migrator, UUID installation, Environment environment) {
        try (var connection = migrator.getConnection()) {
            verify(connection, installation, environment, MIGRATOR);
        } catch (SQLException failure) {
            throw new Unavailable("migration qualification", failure.getSQLState());
        }
        try {
            var flyway = Flyway.configure().dataSource(migrator).defaultSchema(SCHEMA).schemas(SCHEMA)
                    .locations("classpath:db/gmie-operational").createSchemas(false).cleanDisabled(true)
                    .validateMigrationNaming(true).ignoreMigrationPatterns(new String[0]).load();
            flyway.migrate();
            flyway.validate();
        } catch (FlywayException invalid) {
            throw new Unavailable("migration", null);
        }
    }

    public Environment environment() { return environment; }

    public static int purge(DataSource janitor, UUID installation, Environment environment, UUID route, int batch) {
        return purge(janitor, installation, environment, route, batch, "SELECT gmie_operational.purge(?,?)");
    }

    public static int purgeNormalized(DataSource janitor, UUID installation, Environment environment, UUID stream, int batch) {
        return purge(janitor, installation, environment, stream, batch, "SELECT gmie_operational.purge_normalized(?,?)");
    }

    public static int purgeSubscription(DataSource janitor, UUID installation, Environment environment, UUID subscription) {
        return purge(janitor, installation, environment, subscription, null, "SELECT gmie_operational.purge_mbdc_positions(?)");
    }

    private static int purge(DataSource janitor, UUID installation, Environment environment, UUID scope, Integer batch, String sql) {
        try (var connection = janitor.getConnection()) {
            verify(connection, installation, environment, JANITOR);
            try (var statement = connection.prepareStatement(sql)) {
                statement.setObject(1, scope);
                if (batch != null) statement.setInt(2, batch);
                statement.setQueryTimeout(5);
                try (var row = statement.executeQuery()) {
                    if (!row.next()) throw new Unavailable("purge disposition", null);
                    return row.getInt(1);
                }
            }
        } catch (SQLException failure) {
            throw new Unavailable("purge", failure.getSQLState());
        }
    }

    public Optional<Route> route(UUID route) {
        return query("SELECT id,dataset,instrument FROM gmie_operational.acquisition_now WHERE id=?",
                row -> new Route(row.getObject(1, UUID.class), row.getString(2), row.getString(3)), route);
    }

    public Optional<AccountRoute> accountRoute(UUID route) {
        return query("SELECT id,account_id,dataset,instrument,opens_at,closes_at FROM gmie_operational.acquisition_now WHERE id=?",
                row -> new AccountRoute(new Route(row.getObject(1, UUID.class), row.getString("dataset"), row.getString("instrument")),
                        row.getObject("account_id", UUID.class), window(row)), route);
    }

    public boolean storageAvailable() {
        return query("SELECT true FROM public.gmie_operational_installation WHERE installation=? AND environment=?",
                row -> row.getBoolean(1),installation,environment.name()).orElse(false);
    }

    /** One bounded snapshot regardless of route count. No values or route IDs leave this check. */
    public int currentRoutes(List<UUID> routes, Optional<UUID> account, Instant now, Eligibility.RolePolicy freshness) {
        if (routes.isEmpty()) return 0;
        if (routes.size() > 32) throw new IllegalArgumentException("Too many routes");
        return queryMany("""
                SELECT a.opens_at,a.closes_at,q.source_at
                FROM gmie_operational.acquisition_now a
                CROSS JOIN LATERAL gmie_operational.quote_at(a.id,?) q
                WHERE a.id=ANY(?::uuid[]) AND a.account_id=COALESCE(?::uuid,a.account_id)
                  AND q.amount IS NOT NULL AND q.action IN ('ORIGINAL','CORRECTION')
                """, row -> current(window(row),time(row,"source_at"),now,freshness),
                exclusiveBound(now),routes.toArray(UUID[]::new),account.orElse(null)).stream()
                .filter(state -> state == MarketContext.Current.QUALIFIED).mapToInt(ignored -> 1).sum();
    }

    public Optional<Lease> acquire(UUID route, UUID owner, Duration duration) {
        return query("SELECT gmie_operational.acquire(?,?,?)", row -> row.getObject(1, Long.class),
                route, owner, Math.toIntExact(duration.toSeconds()))
                .map(fence -> new Lease(route, owner, fence));
    }

    public Optional<Dispatch> reserve(Lease lease, Duration gap, Duration wireTime) {
        return reserveQuote(lease, gap, wireTime).dispatch();
    }

    public Reservation reserveQuote(Lease lease, Duration gap, Duration wireTime) {
        var attempt = UUID.randomUUID();
        return query("SELECT gmie_operational.reserve_quote(?,?,?,?,?,?)", row -> {
            var data = (String[]) row.getArray(1).getArray();
            return new Reservation(ReservationState.valueOf(data[0]),
                    data.length == 2 ? Optional.of(new Dispatch(lease, attempt, data[1])) : Optional.empty());
        }, lease.route(), lease.owner(), lease.fence(), attempt, Math.toIntExact(gap.toMillis()), Math.toIntExact(wireTime.toMillis()))
                .orElseThrow(() -> new Unavailable("reservation disposition", null));
    }

    public boolean dispatchAllowed(Dispatch dispatch) {
        return query("SELECT gmie_operational.dispatch_allowed(?,?,?)", row -> row.getBoolean(1),
                dispatch.attempt(), dispatch.lease().owner(), dispatch.lease().fence()).orElse(false);
    }

    public void authFailure(Dispatch dispatch) {
        query("SELECT gmie_operational.mark_auth_failure(?,?,?)", row -> true,
                dispatch.attempt(), dispatch.lease().owner(), dispatch.lease().fence());
    }

    public void throttle(Dispatch dispatch, Duration delay) {
        query("SELECT gmie_operational.mark_throttle(?,?,?,?)", row -> true,
                dispatch.attempt(), dispatch.lease().owner(), dispatch.lease().fence(), Math.toIntExact(delay.toMillis()));
    }

    public Admission append(Route route, Dispatch dispatch, Edition edition) {
        if (!route.id().equals(dispatch.lease().route()) || route(route.id()).filter(route::equals).isEmpty()) return Admission.DENIED;
        var namespace = new ObservationIdentity.Scope(new SourceCatalog.DatasetId(PROVIDER, route.dataset()), ObservationIdentity.Namespace.LIVE);
        var sourceIdentity = ObservationIdentity.versionedSourceKey("upstox-quote-v3", route.instrument(), edition.source().toString());
        var ref = new Observation.RevisionRef(namespace, sourceIdentity, edition.edition());
        return query("SELECT gmie_operational.append_edition(?,?,?,?,?,?,?,?,?,?,?,?)",
                row -> Admission.valueOf(row.getString(1)),
                dispatch.attempt(), dispatch.lease().owner(), dispatch.lease().fence(), sqlTime(edition.source()),
                sqlTime(edition.generated()), sqlTime(edition.received()), ref.logicalId().key(), ref.revisionId().key(), edition.edition(),
                edition.predecessor().orElse(null), edition.action().name(), edition.amount().orElse(null)).orElse(Admission.DENIED);
    }

    public int recoverVisibility(UUID route, int limit) {
        return query("SELECT gmie_operational.witness_visible(?,?)", row -> row.getInt(1), route, limit).orElse(0);
    }

    public Optional<View> asOf(UUID route, Instant cutoff) {
        return query("SELECT * FROM gmie_operational.quote_at(?,?) WHERE action <> 'CONFLICT'", row ->
                new View(row.getString("logical_id"), row.getString("revision_id"), row.getString("edition"),
                        Optional.ofNullable(row.getString("predecessor")), Observation.Change.valueOf(row.getString("action")),
                        Optional.ofNullable(row.getBigDecimal("amount")), time(row, "source_at"), time(row, "generated_at"),
                        time(row, "received_at"), time(row, "committed_at"), time(row, "visible_at"), time(row, "expires_at"),
                        row.getString("definition"), row.getString("calendar"), row.getString("basis"), row.getString("unit"),
                        row.getString("rights_evidence"), row.getString("owner_evidence"), Optional.ofNullable(row.getString("revision_evidence")),
                        row.getString("clock_authority")), route, exclusiveBound(cutoff));
    }

    public record PlanQuote(String recipient, String policy, Instant planExpiry, String cell, String state, String revision,
                            String predecessor, BigDecimal amount, String unit, String basis, Instant source, Instant generated,
                            Instant received, Instant committed, Instant visible, Instant expires, String calendar,
                            String definition, boolean discloseValue, String subjectId, String parentRevision) { }

    public List<PlanQuote> intelligenceQuotes(UUID plan, UUID edition, String audience, String digest, Instant cutoff, int horizon) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) return List.of();
        var quotes = queryMany("SELECT * FROM gmie_operational.intelligence_quote_lineage_v1(?,?,?,?,?,?,?)", row -> {
            var state = row.getString("state");
            var amount = row.getBigDecimal("amount");
            var source = optionalTime(row, "source_at");
            if (state.equals("QUALIFIED") || state.equals("CORRECTED")) {
                var freshness = new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofSeconds(row.getInt("fresh_seconds"))));
                var eligibility = current(window(row), source, cutoff, freshness);
                if (eligibility != MarketContext.Current.QUALIFIED) {
                    state = eligibility == MarketContext.Current.TEMPORAL ? "UNAVAILABLE" : eligibility.name();
                    amount = null;
                }
            }
            return new PlanQuote(row.getString("recipient"), row.getString("policy"), time(row, "plan_expiry"),
                    row.getString("cell"), state, row.getString("revision"), row.getString("predecessor"), amount,
                    row.getString("unit"), row.getString("basis"), source, optionalTime(row, "generated_at"),
                    optionalTime(row, "received_at"), optionalTime(row, "committed_at"), optionalTime(row, "visible_at"),
                    optionalTime(row, "expires_at"), row.getString("calendar"), row.getString("definition"), row.getBoolean("disclose_value"),
                    row.getString("subject_id"),row.getString("parent_revision"));
        }, plan, edition, audience, digest, exclusiveBound(cutoff), horizon,
                sqlTime(cutoff.truncatedTo(java.time.temporal.ChronoUnit.MICROS)));
        if (quotes.size() > 32) throw new Unavailable("approved intelligence quote bound", null);
        return quotes;
    }

    public record IntelligenceGrant(String recipient, Instant expires) { }

    public Optional<IntelligenceGrant> intelligenceAccess(UUID plan, String audience, String digest) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) return Optional.empty();
        return query("SELECT * FROM gmie_operational.intelligence_access(?,?,?)",
                row -> new IntelligenceGrant(row.getString("recipient"), time(row, "expires")), plan, audience, digest);
    }

    public Optional<Progress> progress(UUID route) {
        return query("SELECT * FROM gmie_operational.progress(?)", row ->
                new Progress(time(row, "watermark"), row.getLong("edition_count"), time(row, "advanced_at")), route);
    }

    public Optional<ReleasedQuote> recipientQuote(Audience audience, String digest, UUID route, Instant cutoff) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) return Optional.empty();
        return query("SELECT * FROM gmie_operational.recipient_quote(?,?,?,?)",
                OperationalRepository::releasedQuote, audience.name(), digest, route, exclusiveBound(cutoff));
    }

    public Optional<ReleasedQuote> recipientCurrentQuote(Audience audience, String digest, UUID route, Instant cutoff,
                                                          Eligibility.RolePolicy policy) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) return Optional.empty();
        return query("SELECT * FROM gmie_operational.recipient_quote_window(?,?,?,?)", row -> {
            var released = releasedQuote(row);
            if (released.state() != Disclosure.QUALIFIED && released.state() != Disclosure.CORRECTED) return released;
            return switch (current(window(row), released.source(), cutoff, policy)) {
                case QUALIFIED -> released;
                case STALE -> released.withheld(Disclosure.STALE);
                case SESSION_CLOSED -> released.withheld(Disclosure.SESSION_CLOSED);
                case TEMPORAL -> released.withheld(Disclosure.UNAVAILABLE);
            };
        }, audience.name(), digest, route, exclusiveBound(cutoff));
    }

    public static MarketContext.Current current(TemporalEvidence.Window window, Instant source, Instant decision,
                                                Eligibility.RolePolicy policy) {
        return MarketContext.current(window, source, new TemporalEvidence.Cut(decision, decision, TemporalEvidence.Mode.LIVE,
                TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty()), policy);
    }

    private static TemporalEvidence.Window window(ResultSet row) throws SQLException {
        return new TemporalEvidence.Window(time(row, "opens_at"), time(row, "closes_at"));
    }

    private static ReleasedQuote releasedQuote(ResultSet row) throws SQLException {
        return new ReleasedQuote(row.getObject("recipient", UUID.class), Disclosure.valueOf(row.getString("state")),
                        row.getString("logical_id"), row.getString("revision_id"), row.getString("predecessor"), row.getString("edition"),
                        row.getBigDecimal("amount"), row.getString("unit"), row.getString("basis"),
                        optionalTime(row, "source_at"), optionalTime(row, "generated_at"), optionalTime(row, "received_at"),
                        optionalTime(row, "committed_at"), optionalTime(row, "visible_at"), optionalTime(row, "expires_at"));
    }

    static Instant optionalTime(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    <T> Optional<T> query(String sql, Read<T> read, Object... arguments) {
        return queryMany(sql, read, arguments).stream().findFirst();
    }

    <T> List<T> queryMany(String sql, Read<T> read, Object... arguments) {
        var active = readWindow.get();
        if (active != null) {
            active.untracked = true;
            try {
                snapshotQueries.incrementAndGet();
                return execute(active.connection, sql, read, arguments);
            } catch (SQLException failure) {
                throw new Unavailable("snapshot", failure.getSQLState());
            }
        }
        try (var connection = runtime.getConnection()) {
            verify(connection, installation, environment, RUNTIME);
            return execute(connection, sql, read, arguments);
        } catch (SQLException failure) {
            if ("P0F01".equals(failure.getSQLState())) throw new OperationalEvidenceJournal.Fenced();
            throw new Unavailable("transaction", failure.getSQLState());
        }
    }

    // The connection identity check is required on every write. On a local clock tie it
    // also separates two real clock samples without a sleep, extra query or second write.
    Admission admitAfterClockTie(String sql, Object[] arguments, java.util.function.BooleanSupplier advanced) {
        if (readWindow.get() != null) throw new IllegalStateException("Broker admission in read snapshot");
        try (var connection = runtime.getConnection()) {
            verify(connection, installation, environment, RUNTIME);
            if (!advanced.getAsBoolean()) return Admission.ORDER_UNPROVEN;
            return execute(connection, sql, row -> Admission.valueOf(row.getString(1)), arguments).getFirst();
        } catch (SQLException failure) {
            if ("P0F01".equals(failure.getSQLState())) throw new OperationalEvidenceJournal.Fenced();
            throw new Unavailable("broker admission", failure.getSQLState());
        }
    }

    <T> List<T> normalizedRead(UUID stream, String sql, Read<T> read, Object... arguments) {
        var window = readWindow.get();
        if (window == null) return queryMany(sql, read, arguments);
        try {
            if (!window.generations.containsKey(stream) && window.generations.size() >= 512) {
                throw new Unavailable("snapshot scope bound", null);
            }
            snapshotQueries.incrementAndGet();
            return execute(window.connection, sql, row -> {
                window.generations.putIfAbsent(stream, row.getLong("generation"));
                return read.get(row);
            }, arguments);
        } catch (SQLException failure) {
            throw new Unavailable("normalized snapshot", failure.getSQLState());
        }
    }

    private List<Long> normalizedVersions(Connection connection, List<UUID> streams) throws SQLException {
        if (streams.isEmpty()) return List.of();
        var ids = connection.createArrayOf("uuid", streams.toArray());
        try {
            snapshotQueries.incrementAndGet();
            var generations = execute(connection, "SELECT * FROM gmie_operational.normalized_read_versions(?)",
                    row -> row.getLong(1), new Object[]{ids});
            if (generations.size() != streams.size()) throw new Unavailable("snapshot scope", null);
            return generations;
        } finally {
            ids.free();
        }
    }

    private static <T> List<T> execute(Connection connection, String sql, Read<T> read, Object[] arguments) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            statement.setQueryTimeout(5);
            for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
            try (var rows = statement.executeQuery()) {
                var results = new ArrayList<T>();
                while (rows.next()) {
                    var value = read.get(rows);
                    if (value != null) results.add(value);
                }
                return List.copyOf(results);
            }
        }
    }

    /** Bounded assessment transaction with a fresh visibility and expiry check before delivery. */
    public <T> T readSnapshot(Supplier<T> read) {
        if (readWindow.get() != null) return read.get();
        for (int attempt = 0; attempt < 3; attempt++) {
            try (var connection = runtime.getConnection()) {
                connection.setReadOnly(true);
                connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                connection.setAutoCommit(false);
                verify(connection, installation, environment, RUNTIME);
                snapshotAttempts.incrementAndGet();
                var version = readVersion(connection);
                var window = new ReadWindow(connection);
                readWindow.set(window);
                T outcome;
                try {
                    outcome = read.get();
                } finally {
                    readWindow.remove();
                }
                connection.commit();
                var current = readVersion(connection);
                var streams = List.copyOf(window.generations.keySet());
                boolean unchanged = window.untracked ? version.snapshot().equals(current.snapshot())
                        : List.copyOf(window.generations.values()).equals(normalizedVersions(connection, streams));
                connection.rollback();
                if (unchanged && current.time().isBefore(window.expires)) return outcome;
                snapshotRetries.incrementAndGet();
            } catch (SQLException failure) {
                throw new Unavailable("snapshot revalidation", failure.getSQLState());
            }
        }
        throw new Unavailable("snapshot changed during projection", null);
    }

    public long snapshotRetries() { return snapshotRetries.get(); }
    public long snapshotQueries() { return snapshotQueries.get(); }
    public long snapshotAttempts() { return snapshotAttempts.get(); }

    @SuppressWarnings("unchecked")
    <T> T memoizedRead(Object key, Supplier<T> read) {
        var active = readWindow.get();
        if (active == null || active.results.size() >= 512) return read.get();
        return (T) active.results.computeIfAbsent(key, unused -> read.get());
    }

    void boundReadUntil(Instant at) {
        var active = readWindow.get();
        if (active != null && at.isBefore(active.expires)) active.expires = at;
    }

    private record Version(String snapshot, Instant time) { }
    private static Version readVersion(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT pg_current_snapshot()::text,clock_timestamp()")) {
            statement.setQueryTimeout(3);
            try (var row = statement.executeQuery()) {
                if (!row.next()) throw new Unavailable("snapshot clock", null);
                return new Version(row.getString(1), row.getObject(2, OffsetDateTime.class).toInstant());
            }
        }
    }

    private static final class ReadWindow {
        private final Connection connection;
        private final java.util.Map<Object, Object> results = new java.util.HashMap<>();
        private final java.util.Map<UUID, Long> generations = new java.util.LinkedHashMap<>();
        private boolean untracked;
        private Instant expires = Instant.MAX;
        private ReadWindow(Connection connection) { this.connection = connection; }
    }

    private static void verify(Connection connection, UUID installation, Environment environment, String role) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT current_database(),current_user,g.installation,g.environment,current_setting('track_commit_timestamp')='on',
                       NOT (r.rolsuper OR r.rolreplication OR r.rolcreaterole OR r.rolcreatedb OR r.rolbypassrls),
                       ARRAY(SELECT other.rolname::text FROM pg_roles other WHERE other.oid<>r.oid
                             AND pg_has_role(r.oid,other.oid,'MEMBER') AND other.rolname NOT IN ('pg_database_owner')),
                       EXISTS (SELECT 1 FROM pg_namespace n JOIN pg_roles o ON n.nspowner=o.oid
                               WHERE n.nspname='gmie_operational' AND o.rolname='gmie_ops_migrator'),
                       public.gmie_recovery_state()
                FROM public.gmie_operational_installation g CROSS JOIN pg_roles r WHERE r.rolname=current_user
                """)) {
            statement.setQueryTimeout(3);
            try (var row = statement.executeQuery()) {
                if (!row.next()) throw new Unavailable("installation identity", null);
                if (!"ACTIVE".equals(row.getString(9))) throw new Unavailable("recovery quarantine", null);
                if (!SCHEMA.equals(row.getString(1)) || !role.equals(row.getString(2))
                        || !installation.equals(row.getObject(3, UUID.class)) || !environment.name().equals(row.getString(4))
                        || !row.getBoolean(5) || !row.getBoolean(6) || ((Object[]) row.getArray(7).getArray()).length != 0
                        || !row.getBoolean(8) || row.next()) throw new Unavailable("installation identity", null);
            }
        }
    }

    // For a PostgreSQL microsecond instant v, v < cut iff v < ceilToMicrosecond(cut).
    // This is a query bound only. Neither the decision nor a stored clock is modified.
    static OffsetDateTime exclusiveBound(Instant cut) {
        int remainder = cut.getNano() % 1000;
        return sqlTime(remainder == 0 ? cut : cut.plusNanos(1000 - remainder));
    }

    static OffsetDateTime sqlTime(Instant value) { return value.atOffset(ZoneOffset.UTC); }
    private static Instant time(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
    @FunctionalInterface interface Read<T> { T get(ResultSet row) throws SQLException; }
}

package com.zerored.gmie.storage;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.ObservationIdentity;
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
import java.util.Objects;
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
    public enum Disclosure { QUALIFIED, CORRECTED, WITHDRAWN, CONFLICTING, UNAVAILABLE }
    public enum Admission { STORED, DUPLICATE, CONFLICT, REPLAY, FENCED, DENIED, INCOMPATIBLE }

    public record Route(UUID id, String dataset, String instrument) {
        public Route {
            Objects.requireNonNull(id);
            dataset = identifier(dataset);
            if (instrument == null || instrument.length() > 100) throw new IllegalArgumentException("Invalid operational instrument");
        }
        @Override public String toString() { return "Operational quote route"; }
    }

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
                                Instant received, Instant committed, Instant visible, Instant expires) { }

    public static final class Unavailable extends RuntimeException {
        Unavailable(String boundary, String sqlState) {
            super("GMIE operational " + boundary + " unavailable" + (sqlState == null ? "" : " (SQLSTATE " + sqlState + ")"));
        }
    }

    private final DataSource runtime;
    private final UUID installation;
    private final Environment environment;

    private OperationalRepository(DataSource runtime, UUID installation, Environment environment) {
        this.runtime = Objects.requireNonNull(runtime);
        this.installation = Objects.requireNonNull(installation);
        this.environment = Objects.requireNonNull(environment);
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
        try (var connection = janitor.getConnection()) {
            verify(connection, installation, environment, JANITOR);
            try (var statement = connection.prepareStatement("SELECT gmie_operational.purge(?,?)")) {
                statement.setObject(1, route);
                statement.setInt(2, batch);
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

    public Optional<Lease> acquire(UUID route, UUID owner, Duration duration) {
        return query("SELECT gmie_operational.acquire(?,?,?)", row -> row.getObject(1, Long.class),
                route, owner, Math.toIntExact(duration.toSeconds()))
                .map(fence -> new Lease(route, owner, fence));
    }

    public Optional<Dispatch> reserve(Lease lease, Duration gap, Duration wireTime) {
        var attempt = UUID.randomUUID();
        return query("SELECT gmie_operational.reserve(?,?,?,?,?,?)", row -> row.getString(1),
                lease.route(), lease.owner(), lease.fence(), attempt, Math.toIntExact(gap.toMillis()), Math.toIntExact(wireTime.toMillis()))
                .map(credential -> new Dispatch(lease, attempt, credential));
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
                        row.getString("clock_authority")), route, sqlTime(cutoff));
    }

    public Optional<Progress> progress(UUID route) {
        return query("SELECT * FROM gmie_operational.progress(?)", row ->
                new Progress(time(row, "watermark"), row.getLong("edition_count"), time(row, "advanced_at")), route);
    }

    public Optional<ReleasedQuote> recipientQuote(Audience audience, String digest, UUID route, Instant cutoff) {
        if (digest == null || !digest.matches("[0-9a-f]{64}")) return Optional.empty();
        return query("SELECT * FROM gmie_operational.recipient_quote(?,?,?,?)", row ->
                new ReleasedQuote(row.getObject("recipient", UUID.class), Disclosure.valueOf(row.getString("state")),
                        row.getString("logical_id"), row.getString("revision_id"), row.getString("predecessor"), row.getString("edition"),
                        row.getBigDecimal("amount"), row.getString("unit"), row.getString("basis"),
                        optionalTime(row, "source_at"), optionalTime(row, "generated_at"), optionalTime(row, "received_at"),
                        optionalTime(row, "committed_at"), optionalTime(row, "visible_at"), optionalTime(row, "expires_at")),
                audience.name(), digest, route, sqlTime(cutoff));
    }

    private static Instant optionalTime(ResultSet row, String column) throws SQLException {
        var value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private <T> Optional<T> query(String sql, Read<T> read, Object... arguments) {
        try (var connection = runtime.getConnection()) {
            verify(connection, installation, environment, RUNTIME);
            try (var statement = connection.prepareStatement(sql)) {
                statement.setQueryTimeout(5);
                for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
                try (var rows = statement.executeQuery()) {
                    return rows.next() ? Optional.ofNullable(read.get(rows)) : Optional.empty();
                }
            }
        } catch (SQLException failure) {
            throw new Unavailable("transaction", failure.getSQLState());
        }
    }

    private static void verify(Connection connection, UUID installation, Environment environment, String role) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT current_database(),current_user,g.installation,g.environment,current_setting('track_commit_timestamp')='on',
                       NOT (r.rolsuper OR r.rolreplication OR r.rolcreaterole OR r.rolcreatedb OR r.rolbypassrls),
                       ARRAY(SELECT other.rolname::text FROM pg_roles other WHERE other.oid<>r.oid
                             AND pg_has_role(r.oid,other.oid,'MEMBER') AND other.rolname NOT IN ('pg_database_owner')),
                       EXISTS (SELECT 1 FROM pg_namespace n JOIN pg_roles o ON n.nspowner=o.oid
                               WHERE n.nspname='gmie_operational' AND o.rolname='gmie_ops_migrator')
                FROM public.gmie_operational_installation g CROSS JOIN pg_roles r WHERE r.rolname=current_user
                """)) {
            statement.setQueryTimeout(3);
            try (var row = statement.executeQuery()) {
                if (!row.next() || !SCHEMA.equals(row.getString(1)) || !role.equals(row.getString(2))
                        || !installation.equals(row.getObject(3, UUID.class)) || !environment.name().equals(row.getString(4))
                        || !row.getBoolean(5) || !row.getBoolean(6) || ((Object[]) row.getArray(7).getArray()).length != 0
                        || !row.getBoolean(8) || row.next()) throw new Unavailable("installation identity", null);
            }
        }
    }

    private static OffsetDateTime sqlTime(Instant value) { return value.atOffset(ZoneOffset.UTC); }
    private static Instant time(ResultSet row, String column) throws SQLException {
        return row.getObject(column, OffsetDateTime.class).toInstant();
    }
    @FunctionalInterface private interface Read<T> { T get(ResultSet row) throws SQLException; }
}

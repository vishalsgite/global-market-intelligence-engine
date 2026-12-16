package com.zerored.gmie.storage;

import static com.zerored.gmie.storage.FixtureDatabase.epochNanos;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Decision;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.storage.JournalRequest.AsOf;
import com.zerored.gmie.storage.JournalRequest.Batch;
import com.zerored.gmie.storage.JournalRequest.Checkpoint;
import com.zerored.gmie.storage.JournalRequest.Policy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** PostgreSQL-authoritative synthetic evidence, reconciliation and cutoff views. */
public final class FixtureJournal {
    public enum Outcome {
        QUALIFIED, DUPLICATE, REPRINT, CORRECTION, WITHDRAWAL, CONFLICT, WITHHELD, RETENTION_PROHIBITED, UNAUTHORIZED, INVALID
    }
    public enum Progress { ADVANCED, UNRESOLVED, STALE_WRITER, INVALID_PROGRESS, UNAUTHORIZED }
    public enum QueryStatus { ELIGIBLE, WITHHELD, NOT_FOUND, UNAUTHORIZED }
    public record Disposition(Outcome outcome, Optional<RevisionRules.Status> revision,
            Optional<Observation.Quality> quality, Optional<Observation.Coverage> coverage) {
        boolean resolved() {
            return switch (outcome) {
                case QUALIFIED, DUPLICATE, REPRINT, CORRECTION, WITHDRAWAL -> true;
                default -> false;
            };
        }
    }
    public record BatchResult(Progress progress, List<Disposition> dispositions) {
        public BatchResult { dispositions = List.copyOf(dispositions); }
    }
    public record View(QueryStatus status, Optional<Observation> observation, Optional<Eligibility.Decision> decision) { }

    enum Boundary { AFTER_JOURNAL, BEFORE_CHECKPOINT, AFTER_COMMIT_BEFORE_VISIBILITY, BETWEEN_OUTPUT_AND_OUTBOX }
    @FunctionalInterface
    interface Fault { void at(Boundary boundary); }
    private record Entry(Disposition disposition, long id, Instant expires) { }
    record Stored(long id, QualifiedRevision revision, Instant expires) { }
    record Selection(QueryStatus status, Stored stored, Eligibility.Decision decision) { }

    private final FixtureDatabase.Session database;
    private final Clock clock;
    private final Fault fault;

    public FixtureJournal(FixtureDatabase.Session database, Clock clock) {
        this(database, clock, ignored -> { });
    }

    FixtureJournal(FixtureDatabase.Session database, Clock clock, Fault fault) {
        this.database = Objects.requireNonNull(database);
        this.clock = Objects.requireNonNull(clock);
        this.fault = Objects.requireNonNull(fault);
    }

    public Disposition append(Policy policy, Observation observation) {
        var entry = database.write(connection -> append(connection, policy, observation));
        if (entry.id() != 0) {
            fault.at(Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
            witness(policy, List.of(entry.id()));
        }
        return entry.disposition();
    }

    public boolean openCheckpoint(Policy policy, Checkpoint start) {
        if (start.version() != 0) {
            throw new IllegalArgumentException("Initial checkpoint version must be zero");
        }
        return database.write(connection -> {
            var retention = permit(policy, Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE);
            if (!retention.allowed() || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()) {
                return false;
            }
            try (var statement = connection.prepareStatement("""
                    INSERT INTO checkpoint(provider,dataset,route,environment,partition_id,generation,version,cursor_kind,cursor_value,expires_ns,category)
                    VALUES (?,?,'IN_MEMORY','SYNTHETIC',?,?,0,?,?,?,?) ON CONFLICT DO NOTHING
                    """)) {
                bindScope(statement, policy);
                statement.setString(3, start.partition());
                statement.setObject(4, start.generation());
                statement.setString(5, start.cursor().format());
                statement.setString(6, start.cursor().value());
                statement.setBigDecimal(7, epochNanos(expiry(connection, retention)));
                statement.setString(8, policy.category().name());
                return statement.executeUpdate() == 1;
            }
        });
    }

    public Optional<Checkpoint> checkpoint(Policy policy, String partition) {
        var key = com.zerored.gmie.source.SourceCatalog.identifier(partition);
        return database.read(connection -> canRead(policy)
                ? checkpoint(connection, policy, key) : Optional.empty());
    }

    public BatchResult appendBatch(Policy policy, Batch batch) {
        if (batch.deliveries().size() > database.settings().maxBatch()) {
            throw new IllegalArgumentException("Fixture batch exceeds configured bound");
        }
        if (!batch.progresses()) {
            return new BatchResult(Progress.INVALID_PROGRESS, List.of());
        }
        var entries = new ArrayList<Entry>();
        var result = database.write(connection -> {
            if (!permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()
                    || !permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()) {
                return new BatchResult(Progress.UNAUTHORIZED, List.of());
            }
            if (checkpoint(connection, policy, batch.expected().partition()).filter(batch.expected()::equals).isEmpty()) {
                return new BatchResult(Progress.STALE_WRITER, List.of());
            }
            var pending = pending(connection, policy, batch.expected());
            if (pending.sealed() || pending.cursor() != null && !pending.cursor().equals(batch.next().value())) {
                return new BatchResult(Progress.UNRESOLVED, List.of());
            }
            var retryBoundary = connection.setSavepoint();
            for (var delivery : batch.deliveries()) {
                entries.add(append(connection, policy, delivery.observation()));
            }
            var dispositions = entries.stream().map(Entry::disposition).toList();
            if (pending.ids() != null && !pending.ids().equals(entries.stream().map(Entry::id).toList())) {
                connection.rollback(retryBoundary);
                entries.clear();
                return new BatchResult(Progress.UNRESOLVED, List.of());
            }
            connection.releaseSavepoint(retryBoundary);
            if (dispositions.stream().anyMatch(disposition -> !disposition.resolved())) {
                holdCheckpoint(connection, policy, batch, entries);
                return new BatchResult(Progress.UNRESOLVED, dispositions);
            }
            fault.at(Boundary.BEFORE_CHECKPOINT);
            var retention = permit(policy, Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE);
            if (!retention.allowed() || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()) {
                return new BatchResult(Progress.UNAUTHORIZED, dispositions);
            }
            updateCheckpoint(connection, policy, batch, entries);
            return new BatchResult(Progress.ADVANCED, dispositions);
        });
        if (entries.stream().anyMatch(entry -> entry.id() != 0)) {
            fault.at(Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
        }
        witness(policy, entries.stream().map(Entry::id).filter(id -> id != 0).distinct().toList());
        return result;
    }

    private Entry append(Connection connection, Policy policy, Observation observation) throws SQLException {
        if (!policy.matches(observation)) {
            return denied(Outcome.INVALID);
        }
        var acquisition = permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY);
        if (!acquisition.allowed()) {
            return denied(Outcome.UNAUTHORIZED);
        }
        var quality = EvidenceValidator.validate(observation, policy.dataset());
        if (!quality.valid()) {
            var detail = observation.coverage().name() + ":" + String.join(",",
                    quality.findings().stream().sorted().map(Enum::name).toList());
            aggregateDisposition(connection, Outcome.INVALID, detail);
            return new Entry(new Disposition(Outcome.INVALID, Optional.empty(), Optional.of(quality),
                    Optional.of(observation.coverage())), 0, null);
        }
        var retained = permit(policy, Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE);
        if (!retained.allowed()) {
            aggregateDisposition(connection, Outcome.RETENTION_PROHIBITED, retained.reason().name());
            return denied(Outcome.RETENTION_PROHIBITED);
        }
        var candidate = qualify(policy, observation).orElse(null);
        if (candidate == null || !permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()) {
            return denied(Outcome.UNAUTHORIZED);
        }
        var subject = observation.claim().revision().logicalId().key();
        var existing = load(connection, policy, subject, null);
        if (existing == null || existing.size() >= RevisionRules.MAX_HISTORY
                && existing.stream().noneMatch(row -> candidate.sameAssertion(row.revision()))) {
            return denied(Outcome.WITHHELD);
        }
        var expiry = expiry(connection, retained);
        var same = existing.stream().filter(row -> candidate.sameAssertion(row.revision())).findFirst();
        long id = same.isPresent() ? same.orElseThrow().id() : insert(connection, candidate, acquisition, retained, expiry);
        var peers = existing.stream().filter(row -> row.id() != id).map(Stored::revision).toList();
        var revision = crossCategory(connection, policy, subject, null) ? RevisionRules.Status.CONFLICT
                : RevisionRules.evaluate(candidate, peers, java.util.Set.of());
        var outcome = classify(observation, revision, same.isPresent());
        recordDisposition(connection, id, outcome, revision);
        fault.at(Boundary.AFTER_JOURNAL);
        return new Entry(new Disposition(outcome, Optional.of(revision), Optional.of(quality), Optional.of(observation.coverage())), id, same.map(Stored::expires).orElse(expiry));
    }

    private void aggregateDisposition(Connection connection, Outcome outcome, String detail) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO anonymous_disposition(bucket_ns,outcome,detail,occurrences) VALUES (?,?,?,1)
                ON CONFLICT(bucket_ns,outcome,detail) DO UPDATE SET occurrences=anonymous_disposition.occurrences+1
                """)) {
            statement.setBigDecimal(1, epochNanos(clock.instant().truncatedTo(ChronoUnit.HOURS)));
            statement.setString(2, outcome.name());
            statement.setString(3, detail);
            statement.executeUpdate();
        }
    }

    private static Outcome classify(Observation observation, RevisionRules.Status revision, boolean duplicate) {
        return switch (revision) {
            case INVALID_RELATIONSHIP, CYCLE, CONFLICT -> Outcome.CONFLICT;
            case MISSING_PREDECESSOR, OUT_OF_ORDER -> Outcome.WITHHELD;
            case REPEATED_PUBLICATION -> duplicate ? Outcome.DUPLICATE : Outcome.REPRINT;
            default -> {
                if (duplicate) {
                    yield Outcome.DUPLICATE;
                }
                yield switch (observation.claim().change()) {
                    case CORRECTION, REVISION -> Outcome.CORRECTION;
                    case WITHDRAWAL -> Outcome.WITHDRAWAL;
                    case ORIGINAL -> Outcome.QUALIFIED;
                    case REPRINT -> Outcome.REPRINT;
                };
            }
        };
    }

    private static Entry denied(Outcome outcome) {
        return new Entry(new Disposition(outcome, Optional.empty(), Optional.empty(), Optional.empty()), 0, null);
    }

    private Optional<QualifiedRevision> qualify(Policy policy, Observation observation) {
        return new EvidenceValidator(policy.rights()).qualify(observation, policy.dataset(),
                policy.scope(Operation.FINGERPRINT, Destination.IN_MEMORY)).revision();
    }

    public View asOf(Policy policy, AsOf query) {
        var selection = database.read(connection -> select(connection, policy, query));
        return new View(selection.status(), Optional.ofNullable(selection.stored()).map(row -> row.revision().observation()),
                Optional.ofNullable(selection.decision()));
    }

    Selection select(Connection connection, Policy policy, AsOf query) throws SQLException {
        if (!canRead(policy)) {
            return new Selection(QueryStatus.UNAUTHORIZED, null, null);
        }
        if (crossCategory(connection, policy, query.subject().key(), query.cut().decisionAt())) {
            return new Selection(QueryStatus.WITHHELD, null, null);
        }
        var rows = load(connection, policy, query.subject().key(), query.cut().decisionAt());
        if (rows == null) {
            return new Selection(QueryStatus.WITHHELD, null, null);
        }
        if (rows.isEmpty()) {
            return new Selection(QueryStatus.NOT_FOUND, null, null);
        }
        var validator = new Eligibility(policy.rights(), policy.temporalPolicies());
        var history = rows.stream().map(Stored::revision).toList();
        var request = Entitlement.Request.withoutRetention(policy.scope(Operation.RESEARCH, Destination.IN_MEMORY));
        Selection accepted = null;
        Eligibility.Decision rejection = null;
        for (var candidate : rows) {
            // Other assertions influence qualification, but the same assertion is never its own duplicate.
            var peers = history.stream().filter(other -> other != candidate.revision()).toList();
            var decision = validator.evaluate(candidate.revision(), policy.dataset(), query.cut(), request, peers);
            if (decision.eligible()) {
                if (accepted != null) {
                    return new Selection(QueryStatus.WITHHELD, null, null);
                }
                accepted = new Selection(QueryStatus.ELIGIBLE, candidate, decision);
            } else {
                rejection = decision;
            }
        }
        if (!canRead(policy)) {
            return new Selection(QueryStatus.UNAUTHORIZED, null, null);
        }
        return accepted == null ? new Selection(QueryStatus.WITHHELD, null, rejection) : accepted;
    }

    private static boolean crossCategory(Connection connection, Policy policy, String subject, Instant cutoff) throws SQLException {
        // Only test conflict existence across category grants. No other category's content is loaded.
        var query = """
                SELECT 1 FROM evidence e WHERE e.logical_id=? AND e.provider=? AND e.dataset=? AND e.category<>?
                """;
        if (cutoff != null) {
            query += " AND EXISTS (SELECT 1 FROM visibility v WHERE v.evidence_id=e.evidence_id AND v.observed_ns<?)";
        }
        try (var statement = connection.prepareStatement(query + " LIMIT 1")) {
            statement.setString(1, subject);
            statement.setString(2, policy.dataset().id().provider().name());
            statement.setString(3, policy.dataset().id().name());
            statement.setString(4, policy.category().name());
            if (cutoff != null) {
                statement.setBigDecimal(5, epochNanos(cutoff));
            }
            try (var row = statement.executeQuery()) {
                return row.next();
            }
        }
    }

    private static final String READ_SUBJECT = """
            SELECT e.evidence_id,e.source_evidence::text,e.assertion_fingerprint,e.expires_ns,v.observed_ns,
                   min(e.expires_ns) OVER () AS subject_expiry
              FROM evidence e LEFT JOIN visibility v USING(evidence_id)
             WHERE e.provider=? AND e.dataset=? AND e.category=? AND e.logical_id=?
             ORDER BY e.evidence_id LIMIT ?
            """;

    /** Null represents a withheld history. Missing visibility is a conservative local knowledge boundary. */
    private List<Stored> load(Connection connection, Policy policy, String subject, Instant cutoff) throws SQLException {
        try (var statement = connection.prepareStatement(READ_SUBJECT)) {
            bindScope(statement, policy);
            statement.setString(3, policy.category().name());
            statement.setString(4, subject);
            statement.setInt(5, RevisionRules.MAX_HISTORY + 1);
            var rows = new ArrayList<Stored>();
            int count = 0;
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    if (++count > RevisionRules.MAX_HISTORY || result.getBigDecimal(6).compareTo(epochNanos(clock.instant())) <= 0) {
                        return null;
                    }
                    var witness = result.getBigDecimal(5);
                    if (cutoff != null && (witness == null || witness.compareTo(epochNanos(cutoff)) >= 0)) {
                        continue;
                    }
                    var observation = EvidenceDocument.decode(result.getString(2));
                    var qualified = qualify(policy, observation);
                    if (qualified.isEmpty() || !qualified.orElseThrow().assertionFingerprint().equals(result.getString(3))) {
                        return null;
                    }
                    rows.add(new Stored(result.getLong(1), qualified.orElseThrow(), instant(result.getBigDecimal(4))));
                }
            }
            return rows;
        }
    }

    public int recoverVisibility(Policy policy) {
        if (!canRead(policy)) {
            return 0;
        }
        var ids = database.read(connection -> {
            try (var statement = connection.prepareStatement("""
                    SELECT e.evidence_id FROM evidence e LEFT JOIN visibility v USING(evidence_id)
                    WHERE e.provider=? AND e.dataset=? AND e.category=? AND v.evidence_id IS NULL AND e.expires_ns>?
                    ORDER BY e.evidence_id LIMIT ?
                    """)) {
                bindScope(statement, policy);
                statement.setString(3, policy.category().name());
                statement.setBigDecimal(4, epochNanos(clock.instant()));
                statement.setInt(5, database.settings().maxBatch());
                var rows = new ArrayList<Long>();
                try (var result = statement.executeQuery()) {
                    while (result.next()) {
                        rows.add(result.getLong(1));
                    }
                }
                return rows;
            }
        });
        return witness(policy, ids);
    }

    private int witness(Policy policy, List<Long> ids) {
        if (ids.isEmpty() || !permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()) {
            return 0;
        }
        return database.write(connection -> {
            int count = 0;
            try (var committed = connection.prepareStatement("SELECT expires_ns,clock_timestamp() FROM evidence WHERE evidence_id=?");
                 var visible = connection.prepareStatement("INSERT INTO visibility VALUES (?,?) ON CONFLICT DO NOTHING")) {
                for (long id : ids) {
                    committed.setLong(1, id);
                    try (var row = committed.executeQuery()) {
                        if (!row.next()) {
                            continue;
                        }
                        var observed = row.getObject(2, java.time.OffsetDateTime.class).toInstant().plusNanos(1_000);
                        var local = clock.instant();
                        var at = epochNanos(local.isAfter(observed) ? local : observed);
                        if (row.getBigDecimal(1).compareTo(at) > 0
                                && permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()) {
                            visible.setLong(1, id);
                            visible.setBigDecimal(2, at);
                            count += visible.executeUpdate();
                        }
                    }
                }
            }
            return count;
        });
    }

    public int purgeExpired(int maxSubjects) {
        if (maxSubjects < 1 || maxSubjects > 256) {
            throw new IllegalArgumentException("Invalid cleanup bound");
        }
        return database.write(connection -> {
            try (var statement = connection.prepareStatement("SELECT purge_fixture(?)")) {
                statement.setInt(1, maxSubjects);
                try (var row = statement.executeQuery()) {
                    row.next();
                    return row.getInt(1);
                }
            }
        });
    }

    private static long insert(Connection connection, QualifiedRevision revision, Decision acquisition,
            Decision retention, Instant expiry) throws SQLException {
        var observation = revision.observation();
        var reference = observation.claim().revision();
        try (var statement = connection.prepareStatement("""
                INSERT INTO evidence(provider,dataset,category,logical_id,revision_id,assertion_fingerprint,normalization_version,
                    source_evidence,acquisition_evidence,fingerprint_evidence,retention_evidence,expires_ns)
                VALUES (?,?,?,?,?,?,1,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?) RETURNING evidence_id
                """)) {
            statement.setString(1, reference.scope().dataset().provider().name());
            statement.setString(2, reference.scope().dataset().name());
            statement.setString(3, observation.category().name());
            statement.setString(4, reference.logicalId().key());
            statement.setString(5, reference.revisionId().key());
            statement.setString(6, revision.assertionFingerprint());
            statement.setString(7, EvidenceDocument.encode(observation));
            statement.setString(8, EvidenceDocument.decision(acquisition));
            statement.setString(9, EvidenceDocument.decision(revision.fingerprintPermission()));
            statement.setString(10, EvidenceDocument.decision(retention));
            statement.setBigDecimal(11, epochNanos(expiry));
            try (var row = statement.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        }
    }

    private static void recordDisposition(Connection connection, long id, Outcome outcome, RevisionRules.Status revision)
            throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO disposition(evidence_id,result,detail) VALUES (?,?,?) ON CONFLICT DO NOTHING")) {
            statement.setLong(1, id);
            statement.setString(2, outcome.name());
            statement.setString(3, revision.name());
            statement.executeUpdate();
        }
    }

    private Optional<Checkpoint> checkpoint(Connection connection, Policy policy, String partition) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT generation,version,cursor_kind,cursor_value FROM checkpoint
                WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=? AND expires_ns>? AND category=?
                """)) {
            bindScope(statement, policy);
            statement.setString(3, partition);
            statement.setBigDecimal(4, epochNanos(clock.instant()));
            statement.setString(5, policy.category().name());
            try (var row = statement.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                var value = row.getString(4);
                var cursor = switch (row.getString(3)) {
                    case "ORDERED" -> new JournalRequest.Ordered(Long.parseLong(value));
                    case "OPAQUE" -> new JournalRequest.Opaque(value);
                    case "POLL" -> new JournalRequest.Poll(Instant.parse(value));
                    default -> throw new IllegalStateException("Unsupported persisted cursor");
                };
                return Optional.of(new Checkpoint(partition, row.getObject(1, java.util.UUID.class), row.getLong(2), cursor));
            }
        }
    }

    private record Pending(boolean sealed, String cursor, List<Long> ids) { }

    private static Pending pending(Connection connection, Policy policy, Checkpoint checkpoint) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT sealed,pending_cursor,pending_evidence FROM checkpoint WHERE provider=? AND dataset=?
                    AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=?
                """)) {
            bindScope(statement, policy);
            statement.setString(3, checkpoint.partition());
            try (var row = statement.executeQuery()) {
                row.next();
                var array = row.getArray(3);
                try {
                    var ids = array == null ? null : List.of((Long[]) array.getArray());
                    return new Pending(row.getBoolean(1), row.getString(2), ids);
                } finally {
                    if (array != null) {
                        array.free();
                    }
                }
            }
        }
    }

    private static void holdCheckpoint(Connection connection, Policy policy, Batch batch, List<Entry> entries) throws SQLException {
        boolean sealed = entries.stream().anyMatch(entry -> entry.id() == 0);
        try (var statement = connection.prepareStatement("""
                UPDATE checkpoint SET sealed=?,pending_cursor=?,pending_evidence=?
                WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=?
                """)) {
            statement.setBoolean(1, sealed);
            statement.setString(2, sealed ? null : batch.next().value());
            var ids = sealed ? null : connection.createArrayOf("bigint", entries.stream().map(Entry::id).toArray(Long[]::new));
            try {
                statement.setArray(3, ids);
                statement.setString(4, policy.dataset().id().provider().name());
                statement.setString(5, policy.dataset().id().name());
                statement.setString(6, batch.expected().partition());
                statement.executeUpdate();
            } finally {
                if (ids != null) {
                    ids.free();
                }
            }
        }
    }

    private static void updateCheckpoint(Connection connection, Policy policy, Batch batch, List<Entry> entries) throws SQLException {
        try (var statement = connection.prepareStatement("""
                UPDATE checkpoint SET version=version+1,cursor_value=?,expires_ns=least(expires_ns,?),pending_cursor=NULL,pending_evidence=NULL
                 WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC'
                   AND partition_id=? AND generation=? AND version=?
                """)) {
            statement.setString(1, batch.next().value());
            statement.setBigDecimal(2, epochNanos(entries.stream().map(Entry::expires).min(Instant::compareTo).orElseThrow()));
            statement.setString(3, policy.dataset().id().provider().name());
            statement.setString(4, policy.dataset().id().name());
            statement.setString(5, batch.expected().partition());
            statement.setObject(6, batch.expected().generation());
            statement.setLong(7, batch.expected().version());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Checkpoint comparison failed", "40001");
            }
        }
    }

    static void bindScope(PreparedStatement statement, Policy policy) throws SQLException {
        statement.setString(1, policy.dataset().id().provider().name());
        statement.setString(2, policy.dataset().id().name());
    }

    boolean canRead(Policy policy) {
        return permit(policy, Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.RESEARCH, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.RESEARCH, Destination.IN_MEMORY).allowed()
                && permit(policy, Operation.FINGERPRINT, Destination.IN_MEMORY).allowed();
    }

    Decision permit(Policy policy, Operation operation, Destination destination) {
        var retention = operation.boundary() == Entitlement.Boundary.OBSERVATION_RETENTION
                ? Optional.of(database.settings().retention()) : Optional.<Duration>empty();
        return policy.rights().evaluate(new Entitlement.Request(policy.scope(operation, destination), retention));
    }

    private Instant expiry(Connection connection, Decision retention) throws SQLException {
        Instant now;
        try (var statement = connection.createStatement(); var row = statement.executeQuery("SELECT clock_timestamp()")) {
            row.next();
            now = row.getObject(1, java.time.OffsetDateTime.class).toInstant();
        }
        var duration = database.settings().retention();
        var evaluation = retention.evaluatedAt();
        var limit = (now.isBefore(evaluation) ? now : evaluation).plus(duration);
        return retention.evidence().stream()
                .filter(grant -> retention.evaluatedAt().isBefore(grant.expiresAt()))
                .map(Entitlement.Grant::expiresAt).filter(at -> at.isBefore(limit)).min(Instant::compareTo).orElse(limit);
    }

    private static Instant instant(java.math.BigDecimal nanos) {
        var seconds = nanos.divideToIntegralValue(java.math.BigDecimal.valueOf(1_000_000_000L));
        return Instant.ofEpochSecond(seconds.longValueExact(), nanos.subtract(seconds.scaleByPowerOfTen(9)).longValueExact());
    }

    public FixtureOutbox outbox() {
        return new FixtureOutbox(database, this, clock, fault);
    }
}

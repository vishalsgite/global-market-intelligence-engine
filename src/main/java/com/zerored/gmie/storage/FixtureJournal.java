package com.zerored.gmie.storage;

import static com.zerored.gmie.storage.FixtureDatabase.epochNanos;

import com.zerored.gmie.acquisition.NewsCycle;
import com.zerored.gmie.acquisition.NewsReceipt;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.evidence.DeliveryReceipt;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Decision;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.storage.JournalRequest.AsOf;
import com.zerored.gmie.storage.JournalRequest.Batch;
import com.zerored.gmie.storage.JournalRequest.Checkpoint;
import com.zerored.gmie.storage.JournalRequest.Policy;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** PostgreSQL-authoritative synthetic evidence, reconciliation and cutoff views. */
public final class FixtureJournal {
    public enum Outcome {
        QUALIFIED, DUPLICATE, REPRINT, CORRECTION, WITHDRAWAL, CONFLICT, WITHHELD, RETENTION_PROHIBITED, UNAUTHORIZED, INVALID
    }
    public enum Progress { ADVANCED, UNRESOLVED, STALE_WRITER, INVALID_PROGRESS, UNAUTHORIZED }
    public enum QueryStatus { ELIGIBLE, WITHHELD, NOT_FOUND, UNAUTHORIZED, EXPIRED }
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
    public record PublisherFact(Policy policy, Observation observation) { }
    public record NewsProgress(Checkpoint checkpoint, List<NewsReceipt> receipts) {
        public NewsProgress { receipts = List.copyOf(receipts); }
    }
    private static final JsonMapper NEWS_JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public record View(QueryStatus status, Optional<Observation> observation, Optional<Eligibility.Decision> decision) { }
    public record ResearchView(QueryStatus status, Optional<Observation> observation, Optional<Eligibility.Decision> decision,
            Optional<Instant> journalVisibleAt, boolean knownLater) { }

    enum Boundary { AFTER_JOURNAL, BEFORE_CHECKPOINT, AFTER_COMMIT_BEFORE_VISIBILITY, BETWEEN_OUTPUT_AND_OUTBOX }
    @FunctionalInterface
    interface Fault { void at(Boundary boundary); }
    private record Entry(Disposition disposition, long id, Instant expires) { }
    record Stored(long id, QualifiedRevision revision, Instant expires, Optional<Instant> journalVisibleAt) { }
    record Selection(QueryStatus status, Stored stored, Eligibility.Decision decision, boolean knownLater) {
        Selection(QueryStatus status, Stored stored, Eligibility.Decision decision) {
            this(status, stored, decision, false);
        }
    }

    private enum ReferenceVisibility { MISSING, UNWITNESSED, LATER, VISIBLE }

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
        return database.write(connection -> openCheckpoint(connection, policy, start, false));
    }

    private boolean openCheckpoint(Connection connection, Policy policy, Checkpoint start, boolean news) throws SQLException {
        var retention = retention(policy);
        var now = FixtureRetention.storageNow(connection);
        if (!mayStore(policy) || !retention.allowed() || !retention.deadline(now, database.settings().retention()).isAfter(now)
                || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()) {
            return false;
        }
        var floor = replayFloor(connection, policy, null);
        if (floor != null && (!(start.cursor() instanceof JournalRequest.Poll poll)
                || !poll.watermark().isAfter(floor) || poll.watermark().isAfter(now))) {
            return false;
        }
        try (var statement = connection.prepareStatement("""
                INSERT INTO checkpoint(provider,dataset,route,environment,partition_id,generation,version,cursor_kind,
                        cursor_value,expires_ns,category,retention_evidence,news_cycle,sealed)
                VALUES (?,?,'IN_MEMORY','SYNTHETIC',?,?,0,?,?,?,?,?::jsonb,?,?) ON CONFLICT DO NOTHING
                """)) {
            bindScope(statement, policy);
            statement.setString(3, start.partition());
            statement.setObject(4, start.generation());
            statement.setString(5, start.cursor().format());
            statement.setString(6, start.cursor().value());
            statement.setBigDecimal(7, epochNanos(retention.deadline(now, database.settings().retention())));
            statement.setString(8, policy.category().name());
            statement.setString(9, EvidenceDocument.retention(retention));
            statement.setBoolean(10, news);
            statement.setBoolean(11, news);
            boolean opened = statement.executeUpdate() == 1;
            if (opened) {
                requireWriteRights(connection, policy, retention.deadline(now, database.settings().retention()), false);
            }
            return opened;
        }
    }

    public Optional<Checkpoint> checkpoint(Policy policy, String partition) {
        var key = com.zerored.gmie.source.SourceCatalog.identifier(partition);
        return database.read(connection -> {
            if (!canRead(policy) || !retentionActive(connection, policy)) {
                return Optional.empty();
            }
            var value = checkpoint(connection, policy, key);
            return canRead(policy) && retentionActive(connection, policy) ? value : Optional.empty();
        });
    }

    private static final String NEWS_OWNER = """
             WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=?
               AND news_cycle AND generation=? AND version=? AND cursor_value=?
               AND fixture_checkpoint_expiry(provider,dataset,partition_id)>fixture_now_ns()
            """;

    /** A fresh cycle cannot replace existing state. Explicit handoff changes ownership without extending the deadline. */
    public Optional<NewsProgress> claimNews(Policy policy, String partition, String planHash,
            Optional<Checkpoint> takeover, NewsCycle.Permit permit) {
        if (!planHash.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid news plan identifier");
        var cursor = new JournalRequest.Opaque(planHash);
        var next = new Checkpoint(partition, UUID.randomUUID(), takeover.map(Checkpoint::version).orElse(0L), cursor);
        if (takeover.filter(c -> !partition.equals(c.partition()) || !cursor.equals(c.cursor())).isPresent()) return Optional.empty();
        return database.write(connection -> {
            if (!newsAuthorized(connection, policy, next, permit)) return Optional.empty();
            var before = connection.setSavepoint();
            if (takeover.isEmpty()) {
                if (!openCheckpoint(connection, policy, next, true)) return Optional.empty();
            } else {
                try (var statement = connection.prepareStatement("UPDATE checkpoint SET generation=?" + NEWS_OWNER)) {
                    statement.setObject(1, next.generation());
                    bindNewsOwner(statement, 2, policy, takeover.orElseThrow());
                    if (statement.executeUpdate() != 1) return Optional.empty();
                }
            }
            var result = loadNews(connection, policy, next, permit);
            if (result.isEmpty()) connection.rollback(before);
            return result;
        });
    }

    /** Serialize current progress reads with handoff, including when invoked inside an older historical read snapshot. */
    public Optional<NewsProgress> readNews(Policy policy, Checkpoint expected, NewsCycle.Permit permit) {
        return database.write(connection -> newsAuthorized(connection, policy, expected, permit)
                ? loadNews(connection, policy, expected, permit) : Optional.empty());
    }

    private Optional<NewsProgress> loadNews(Connection connection, Policy policy, Checkpoint expected,
            NewsCycle.Permit permit) throws SQLException {
        if (!ownsNews(connection, policy, expected)) return Optional.empty();
        var receipts = new ArrayList<NewsReceipt>();
        try (var query = connection.prepareStatement("""
                SELECT version,receipt::text FROM news_receipt
                WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=?
                ORDER BY version
                """)) {
            bindScope(query, policy);
            query.setString(3, expected.partition());
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    if (rows.getLong(1) != receipts.size() + 1L) return Optional.empty();
                    NewsReceipt receipt;
                    try {
                        receipt = NEWS_JSON.readValue(rows.getString(2), NewsReceipt.class);
                    } catch (RuntimeException invalid) {
                        throw new FixtureDatabase.StorageUnavailable("news ledger validation", null);
                    }
                    if (!expected.cursor().value().equals(receipt.planHash())) return Optional.empty();
                    receipts.add(receipt);
                }
            }
        }
        if (receipts.size() != expected.version() || !permit.readable(receipts, this::canRead)
                || !newsAuthorized(connection, policy, expected, permit)
                || !ownsNews(connection, policy, expected)) return Optional.empty();
        return Optional.of(new NewsProgress(expected, receipts));
    }

    /** Persist the receipt, publisher evidence and progress under the existing fixture writer guard in one transaction. */
    public Optional<Checkpoint> commitNews(Policy policy, Checkpoint expected, NewsReceipt receipt,
            List<PublisherFact> facts, NewsCycle.Permit permit) {
        var supplied = List.copyOf(facts);
        if (expected.version() >= 512 || !expected.cursor().value().equals(receipt.planHash())
                || supplied.size() > database.settings().maxBatch()
                || !supplied.isEmpty() && receipt.outcome() != NewsReceipt.Outcome.ACCEPTED) return Optional.empty();
        var revisions = receipt.rows().stream().map(NewsReceipt.Row::publisherRevision).filter(id -> !id.isEmpty())
                .collect(java.util.stream.Collectors.toSet());
        if (!revisions.equals(supplied.stream().map(f -> f.observation().claim().revision().revisionId().key())
                .collect(java.util.stream.Collectors.toSet()))) return Optional.empty();
        var next = new Checkpoint(expected.partition(), expected.generation(), expected.version() + 1, expected.cursor());
        var entries = new ArrayList<Entry>();
        var committed = database.write(connection -> {
            if (!newsAuthorized(connection, policy, expected, permit) || !ownsNews(connection, policy, expected)) return false;
            var before = connection.setSavepoint();
            for (var fact : supplied) {
                if (fact.policy().category() != Category.PUBLICATION
                        || !SourceCatalog.NEWS_FIXTURE_SCHEMA.equals(fact.policy().dataset().definitionVersion())
                        || fact.observation().role() != Observation.Role.PUBLICATION_REFERENCE) {
                    connection.rollback(before);
                    return false;
                }
                var entry = append(connection, fact.policy(), fact.observation());
                if (!entry.disposition().resolved() || entry.disposition().outcome() == Outcome.WITHDRAWAL) {
                    connection.rollback(before);
                    return false;
                }
                entries.add(entry);
            }
            if (!entries.isEmpty()) protectCheckpoint(connection, policy, expected, entries);
            try (var statement = connection.prepareStatement("""
                    INSERT INTO news_receipt(provider,dataset,route,environment,partition_id,version,generation,receipt)
                    VALUES (?,?,'IN_MEMORY','SYNTHETIC',?,?,?,?::jsonb)
                    """)) {
                bindScope(statement, policy);
                statement.setString(3, next.partition());
                statement.setLong(4, next.version());
                statement.setObject(5, next.generation());
                statement.setString(6, NEWS_JSON.writeValueAsString(receipt));
                statement.executeUpdate();
            }
            fault.at(Boundary.BEFORE_CHECKPOINT);
            for (int i = 0; i < supplied.size(); i++) {
                requireWriteRights(connection, supplied.get(i).policy(), entries.get(i).expires(), true);
            }
            if (!newsAuthorized(connection, policy, expected, permit) || !ownsNews(connection, policy, expected)) {
                connection.rollback(before);
                return false;
            }
            try (var statement = connection.prepareStatement("""
                    UPDATE checkpoint SET version=version+1,
                        expires_ns=fixture_checkpoint_expiry(provider,dataset,partition_id)
                    """ + NEWS_OWNER)) {
                bindNewsOwner(statement, 1, policy, expected);
                if (statement.executeUpdate() != 1) {
                    connection.rollback(before);
                    return false;
                }
            }
            return true;
        });
        if (!committed) return Optional.empty();
        if (!entries.isEmpty()) {
            fault.at(Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
            var witnesses = new HashMap<Policy, List<Long>>();
            for (int i = 0; i < supplied.size(); i++) {
                witnesses.computeIfAbsent(supplied.get(i).policy(), ignored -> new ArrayList<>()).add(entries.get(i).id());
            }
            witnesses.forEach((publisher, ids) -> witness(publisher, ids.stream().distinct().toList()));
        }
        return Optional.of(next);
    }

    private boolean newsAuthorized(Connection connection, Policy policy, Checkpoint checkpoint, NewsCycle.Permit permit)
            throws SQLException {
        return policy.category() == Category.PUBLICATION
                && ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS.schema().equals(policy.dataset().definitionVersion())
                && checkpoint.cursor() instanceof JournalRequest.Opaque
                && permit.matches(policy, checkpoint.partition(), checkpoint.cursor().value())
                && canRead(policy) && mayStore(policy) && retentionActive(connection, policy)
                && permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()
                && replayFloor(connection, policy, null) == null && permit.authorized(database.settings().retention());
    }

    private boolean ownsNews(Connection connection, Policy policy, Checkpoint expected) throws SQLException {
        try (var statement = connection.prepareStatement("SELECT expires_ns FROM checkpoint" + NEWS_OWNER)) {
            bindNewsOwner(statement, 1, policy, expected);
            try (var result = statement.executeQuery()) {
                if (!result.next()) return false;
                var expiry = FixtureRetention.instant(result.getBigDecimal(1));
                var rights = retention(policy);
                return rights.allowed() && !rights.deadline(FixtureRetention.storageNow(connection),
                        database.settings().retention()).isBefore(expiry);
            }
        }
    }

    private static void bindNewsOwner(PreparedStatement statement, int index, Policy policy, Checkpoint expected) throws SQLException {
        statement.setString(index++, policy.dataset().id().provider().name());
        statement.setString(index++, policy.dataset().id().name());
        statement.setString(index++, expected.partition());
        statement.setObject(index++, expected.generation());
        statement.setLong(index++, expected.version());
        statement.setString(index, expected.cursor().value());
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
            if (!mayStore(policy) || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()
                    || !retentionActive(connection, policy)) {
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
            if (policy.guard().isPresent() && dispositions.stream().anyMatch(d -> d.outcome() == Outcome.UNAUTHORIZED)) {
                connection.rollback(retryBoundary);
                entries.clear();
                return new BatchResult(Progress.UNAUTHORIZED, List.of());
            }
            if (pending.ids() != null && !pending.ids().equals(entries.stream().map(Entry::id).toList())) {
                connection.rollback(retryBoundary);
                entries.clear();
                return new BatchResult(Progress.UNRESOLVED, List.of());
            }

            if (dispositions.stream().anyMatch(disposition -> !disposition.resolved())) {
                if (!mayStore(policy) || !retentionActive(connection, policy) || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()) {
                    connection.rollback(retryBoundary);
                    entries.clear();
                    return new BatchResult(Progress.UNAUTHORIZED, List.of());
                }
                protectCheckpoint(connection, policy, batch.expected(), entries);
                holdCheckpoint(connection, policy, batch, entries);
                return new BatchResult(Progress.UNRESOLVED, dispositions);
            }
            fault.at(Boundary.BEFORE_CHECKPOINT);
            var retention = retention(policy);
            var now = FixtureRetention.storageNow(connection);
            if (!mayStore(policy) || !retention.allowed() || !retention.deadline(now, database.settings().retention()).isAfter(now)
                    || entries.stream().anyMatch(entry -> entry.expires().isAfter(retention.deadline(now, database.settings().retention())))
                    || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()
                    || !permit(policy, Operation.FINGERPRINT, Destination.IN_MEMORY).allowed()) {
                connection.rollback(retryBoundary);
                entries.clear();
                return new BatchResult(Progress.UNAUTHORIZED, List.of());
            }
            protectCheckpoint(connection, policy, batch.expected(), entries);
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
        if (!acquisition.allowed() || !mayStore(policy) || !JournalRequest.matchesSource(policy, observation)) {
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
        var retained = retention(policy);
        if (!retained.normalized().allowed()) {
            aggregateDisposition(connection, Outcome.RETENTION_PROHIBITED, retained.normalized().reason().name());
            return denied(Outcome.RETENTION_PROHIBITED);
        }
        var now = FixtureRetention.storageNow(connection);
        if (!retained.allowed() || !retained.deadline(now, database.settings().retention()).isAfter(now)) {
            return denied(Outcome.UNAUTHORIZED);
        }
        var subject = observation.claim().revision().logicalId().key();
        if (subjectExpired(connection, subject) || !afterReplayFloor(connection, policy, observation, subject)) {
            return denied(Outcome.WITHHELD);
        }
        var candidate = qualify(policy, observation).orElse(null);
        if (candidate == null) {
            return denied(Outcome.UNAUTHORIZED);
        }
        var existing = load(connection, policy, subject, null);
        if (existing == null || existing.size() >= RevisionRules.MAX_HISTORY
                && existing.stream().noneMatch(row -> candidate.sameAssertion(row.revision()))) {
            return denied(Outcome.WITHHELD);
        }
        var expiry = retained.deadline(now, database.settings().retention());
        var integrity = permit(policy, Operation.RESEARCH, Destination.FIXTURE_STORAGE);
        var same = existing.stream().filter(row -> candidate.sameAssertion(row.revision())).findFirst();
        // A matching assertion digest does not establish rights to reuse its first receipt.
        if (same.filter(row -> !JournalRequest.matchesSource(policy, row.revision().observation())).isPresent()) {
            return denied(Outcome.UNAUTHORIZED);
        }
        if (observation.claim().predecessor().isPresent()) {
            var parent = observation.claim().predecessor().orElseThrow();
            var previous = existing.stream().map(row -> row.revision().observation())
                    .filter(o -> o.claim().revision().equals(parent)).findFirst();
            if (previous.filter(o -> !JournalRequest.matchesSource(policy, o)).isPresent()
                    || policy.guard().filter(g -> !g.validParent(previous, observation)).isPresent()) {
                return denied(Outcome.UNAUTHORIZED);
            }
        }
        long id = same.isPresent() ? same.orElseThrow().id() : insert(connection, candidate, acquisition, retained, integrity, expiry);
        var peers = existing.stream().filter(row -> row.id() != id).map(Stored::revision).toList();
        var revision = crossCategory(connection, policy, subject, null) ? RevisionRules.Status.CONFLICT
                : RevisionRules.evaluate(candidate, peers, java.util.Set.of());
        var outcome = classify(observation, revision, same.isPresent());
        recordDisposition(connection, id, outcome, revision);
        fault.at(Boundary.AFTER_JOURNAL);
        requireWriteRights(connection, policy, same.map(Stored::expires).orElse(expiry), true);
        if (same.isEmpty() && integrity.allowed() && !permit(policy, Operation.RESEARCH, Destination.FIXTURE_STORAGE).allowed()) {
            throw new FixtureDatabase.StorageUnavailable("integrity authorization at commit", null);
        }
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

    public <T> T withReadSnapshot(java.util.function.Supplier<T> work) {
        return database.withReadSnapshot(work);
    }

    public View asOf(Policy policy, AsOf query) {
        var selection = database.read(connection -> select(connection, policy, query));
        return new View(selection.status(), Optional.ofNullable(selection.stored()).map(row -> row.revision().observation()),
                Optional.ofNullable(selection.decision()));
    }

    /** A role-specific view is computed on read. It never adds a journal or outbox row. */
    public View asOf(Policy policy, AsOf query, Observation.Role role) {
        var selection = database.read(connection -> select(connection, policy, query, Optional.of(role), false, Optional.empty()));
        var observation = Optional.ofNullable(selection.stored()).map(row -> row.revision().observation())
                .map(evidence -> evidence.role() == role ? evidence : MarketContext.view(evidence, role));
        return new View(selection.status(), observation, Optional.ofNullable(selection.decision()));
    }

    /** Internal research read. A verified withdrawal carries its immutable claim and no value. */
    public ResearchView researchEvidenceAsOf(Policy policy, AsOf query, Optional<Observation.Role> role) {
        return researchEvidenceAsOf(policy, query, role, Optional.empty(), Optional.empty());
    }

    /** Exact synthetic constituent authority edition. */
    public ResearchView constituentReferenceAsOf(Policy policy, Observation.RevisionRef reference, TemporalEvidence.Cut cut) {
        if (!SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA.equals(policy.dataset().definitionVersion())) {
            throw new IllegalArgumentException("Invalid constituent reference schema");
        }
        return fixtureReferenceAsOf(policy, reference, cut);
    }

    /** Exact internal fixture edition, with explicit proof when it could not yet be known. */
    public ResearchView fixtureReferenceAsOf(Policy policy, Observation.RevisionRef reference, TemporalEvidence.Cut cut) {
        if (policy.category() != Category.PUBLICATION
                || !SourceCatalog.internalReferenceSchema(policy.dataset().definitionVersion())
                || !reference.scope().dataset().equals(policy.dataset().id())
                || cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT) {
            throw new IllegalArgumentException("Invalid internal fixture reference query");
        }
        return researchEvidenceAsOf(policy, new AsOf(reference.logicalId(), cut), Optional.of(Observation.Role.PUBLICATION_REFERENCE),
                Optional.empty(), Optional.of(reference));
    }

    /** News monitoring can read a retained exact receipt without obtaining an obsolete interpretation. */
    public DeliveryReceipt.Lookup newsReceiptAsOf(Policy policy, Observation.RevisionRef reference, TemporalEvidence.Cut cut) {
        if (!newsReceiptScope(policy, cut) || !reference.scope().dataset().equals(policy.dataset().id())) {
            return DeliveryReceipt.Lookup.unresolved();
        }
        return database.read(connection -> {
            var grant = permit(policy, Operation.DERIVE, Destination.IN_MEMORY);
            if (!grant.allowed() || cut.decisionAt().isAfter(grant.evaluatedAt())) return DeliveryReceipt.Lookup.unresolved();
            var query = new AsOf(reference.logicalId(), cut);
            var selected = select(connection, policy, query, Optional.of(Observation.Role.PUBLICATION_REFERENCE), true,
                    Optional.of(reference), true);
            if (selected.stored() == null) return new DeliveryReceipt.Lookup(Optional.empty(), selected.knownLater());
            var stored = selected.stored();
            if (!permit(policy, Operation.DERIVE, Destination.IN_MEMORY).allowed()) return DeliveryReceipt.Lookup.unresolved();
            return DeliveryReceipt.from(stored.revision().observation(), stored.journalVisibleAt());
        });
    }

    /** A scoped purge can erase deliveries within a monitored interval even if its proof survives. */
    public boolean newsReceiptHistoryRetained(Policy policy, TemporalEvidence.Cut cut, Instant intervalStart) {
        if (!newsReceiptScope(policy, cut) || intervalStart.isAfter(cut.decisionAt())) return false;
        return database.read(connection -> {
            var grant = permit(policy, Operation.DERIVE, Destination.IN_MEMORY);
            if (!grant.allowed() || cut.decisionAt().isAfter(grant.evaluatedAt()) || !canRead(policy)
                    || !retentionActive(connection, policy)) return false;
            var floor = replayFloor(connection, policy, null);
            return floor == null || floor.isBefore(intervalStart);
        });
    }

    private static boolean newsReceiptScope(Policy policy, TemporalEvidence.Cut cut) {
        return policy.category() == Category.PUBLICATION && SourceCatalog.NEWS_FIXTURE_SCHEMA.equals(policy.dataset().definitionVersion())
                && cut.mode() == TemporalEvidence.Mode.SYNTHETIC && cut.use() == TemporalEvidence.Use.KNOWN_CONTEXT;
    }

    /** Missing historical market evidence after a scoped purge cannot support an absence conclusion. */
    public ResearchView coverageEvidenceAsOf(Policy policy, AsOf query, Instant intervalStart) {
        if (policy.category() != Category.MARKET || !policy.dataset().definitionVersion().equals(MarketContext.NATIVE_SCHEMA)
                || query.cut().mode() != TemporalEvidence.Mode.SYNTHETIC || query.cut().use() != TemporalEvidence.Use.KNOWN_CONTEXT
                || intervalStart.isAfter(query.cut().decisionAt())) {
            throw new IllegalArgumentException("Invalid synthetic market coverage query");
        }
        return researchEvidenceAsOf(policy, query, Optional.of(Observation.Role.HISTORICAL_RESEARCH), Optional.of(intervalStart),
                Optional.empty());
    }

    private ResearchView researchEvidenceAsOf(Policy policy, AsOf query, Optional<Observation.Role> role,
            Optional<Instant> intervalStart, Optional<Observation.RevisionRef> reference) {
        var selection = database.read(connection -> {
            var derive = policy.scope(Operation.DERIVE, Destination.IN_MEMORY);
            var derivation = policy.rights().evaluate(Entitlement.Request.withoutRetention(derive));
            if (!derivation.allowed() || (reference.isPresent() && query.cut().decisionAt().isAfter(derivation.evaluatedAt()))) {
                return new Selection(QueryStatus.UNAUTHORIZED, null, null);
            }
            if (intervalStart.isPresent() && List.of(Operation.RESEARCH, Operation.DERIVE).stream().anyMatch(operation -> {
                var scope = MarketContext.scope(policy.scope(operation, Destination.IN_MEMORY), Observation.Role.HISTORICAL_RESEARCH);
                var permission = policy.rights().evaluate(Entitlement.Request.withoutRetention(scope));
                return !permission.allowed() || query.cut().decisionAt().isAfter(permission.evaluatedAt());
            })) {
                return new Selection(QueryStatus.UNAUTHORIZED, null, null);
            }
            var selected = select(connection, policy, query, role, true, reference);
            if (selected.status() == QueryStatus.NOT_FOUND && intervalStart.isPresent()) {
                var floor = replayFloor(connection, policy, query.subject().key());
                if (floor != null && !floor.isBefore(intervalStart.orElseThrow())) {
                    return new Selection(QueryStatus.EXPIRED, null, null);
                }
            }
            if (selected.stored() == null) {
                return selected;
            }
            if (policy.dataset().definitionVersion().equals(MarketContext.NATIVE_SCHEMA)) {
                derive = MarketContext.scope(derive, role.orElse(selected.stored().revision().observation().role()));
            }
            if (!policy.rights().evaluate(Entitlement.Request.withoutRetention(derive)).allowed()) {
                return new Selection(QueryStatus.UNAUTHORIZED, null, null);
            }
            return selected;
        });
        var evidence = Optional.ofNullable(selection.stored()).map(row -> row.revision().observation())
                .map(fact -> role.filter(requested -> requested != fact.role())
                        .map(requested -> MarketContext.view(fact, requested)).orElse(fact));
        return new ResearchView(selection.status(), evidence, Optional.ofNullable(selection.decision()),
                Optional.ofNullable(selection.stored()).flatMap(Stored::journalVisibleAt), selection.knownLater());
    }

    Selection select(Connection connection, Policy policy, AsOf query) throws SQLException {
        return select(connection, policy, query, Optional.empty(), false, Optional.empty());
    }

    private Selection select(Connection connection, Policy policy, AsOf query, Optional<Observation.Role> role,
            boolean includeWithdrawal, Optional<Observation.RevisionRef> reference) throws SQLException {
        return select(connection, policy, query, role, includeWithdrawal, reference, false);
    }

    private Selection select(Connection connection, Policy policy, AsOf query, Optional<Observation.Role> role,
            boolean includeWithdrawal, Optional<Observation.RevisionRef> reference, boolean receiptRead) throws SQLException {
        if (!canRead(policy) || !retentionActive(connection, policy)) {
            return new Selection(QueryStatus.UNAUTHORIZED, null, null);
        }
        var buffered = bufferedRows(connection, policy, query.subject().key());
        if (expired(connection, query.subject().key(), buffered)) {
            return new Selection(includeWithdrawal ? QueryStatus.EXPIRED : QueryStatus.WITHHELD, null, null);
        }
        if (buffered == null ? crossCategory(connection, policy, query.subject().key(), query.cut())
                : crossCategory(buffered, policy, query.cut())) {
            return new Selection(QueryStatus.WITHHELD, null, null);
        }
        var rows = buffered == null ? load(connection, policy, query.subject().key(), query.cut().decisionAt())
                : load(connection, policy, buffered, query.cut().decisionAt());
        if (rows == null) {
            return new Selection(QueryStatus.WITHHELD, null, null);
        }
        if (reference.isPresent()) {
            var visibility = buffered == null ? referenceVisibility(connection, policy, reference.orElseThrow(), query.cut().decisionAt())
                    : referenceVisibility(buffered, policy, reference.orElseThrow(), query.cut().decisionAt());
            if (visibility != ReferenceVisibility.VISIBLE) {
                if (!canRead(policy) || !retentionActive(connection, policy)) {
                    return new Selection(QueryStatus.UNAUTHORIZED, null, null);
                }
                if (expired(connection, query.subject().key(), buffered)) {
                    return new Selection(QueryStatus.EXPIRED, null, null);
                }
                return visibility == ReferenceVisibility.LATER ? new Selection(QueryStatus.WITHHELD, null, null, true)
                        : new Selection(QueryStatus.NOT_FOUND, null, null);
            }
        }
        if (rows.isEmpty()) {
            return new Selection(QueryStatus.NOT_FOUND, null, null);
        }
        var validator = new Eligibility(policy.rights(), policy.temporalPolicies());
        var history = rows.stream().map(Stored::revision).toList();
        var request = Entitlement.Request.withoutRetention(policy.scope(Operation.RESEARCH, Destination.IN_MEMORY));
        Selection accepted = null;
        Eligibility.Decision rejection = null;
        boolean exactEvaluated = false;
        boolean onlyKnownLater = true;
        for (var candidate : rows) {
            // Other assertions influence qualification, but the same assertion is never its own duplicate.
            var peers = history.stream().filter(other -> other != candidate.revision()).toList();
            var requestedRole = role.orElse(candidate.revision().observation().role());
            var decision = validator.evaluate(candidate.revision(), policy.dataset(), query.cut(), request, peers, requestedRole);
            var fact = candidate.revision().observation();
            boolean exact = reference.filter(fact.claim().revision()::equals).isPresent();
            if (exact) {
                exactEvaluated = true;
                onlyKnownLater &= decision.reason() == Eligibility.Reason.TEMPORAL
                        && decision.temporal().filter(clock -> fact.temporal().knownUnavailable(clock, query.cut())).isPresent();
            }
            boolean withdrawal = includeWithdrawal
                    && candidate.revision().observation().claim().change() == Observation.Change.WITHDRAWAL
                    && decision.reason() == Eligibility.Reason.REVISION
                    && decision.revision().filter(status -> status == RevisionRules.Status.WITHDRAWN).isPresent();
            if (receiptRead ? exact && DeliveryReceipt.qualified(decision) : decision.eligible() || withdrawal) {
                if (accepted != null) {
                    return new Selection(QueryStatus.WITHHELD, null, null);
                }
                accepted = new Selection(QueryStatus.ELIGIBLE, candidate, decision);
            } else if (reference.isEmpty() || exact) {
                rejection = decision;
            }
        }
        if (!canRead(policy) || !retentionActive(connection, policy)) {
            return new Selection(QueryStatus.UNAUTHORIZED, null, null);
        }
        // Source proofs are also used by economic and publication editions. Check them
        // on the selected as-known row before any research, consumer or outbox projection.
        if (accepted != null) {
            var chosen = role.orElse(accepted.stored().revision().observation().role());
            var fact = accepted.stored().revision().observation();
            if (history.stream().anyMatch(item -> !JournalRequest.matchesSource(policy, item.observation()))
                    || policy.guard().filter(g -> !g.mayProject(fact, chosen, query.cut().decisionAt())).isPresent()) {
                return new Selection(QueryStatus.UNAUTHORIZED, null, null);
            }
        }
        if (accepted != null && policy.dataset().definitionVersion().equals(MarketContext.NATIVE_SCHEMA)) {
            var chosen = role.orElse(accepted.stored().revision().observation().role());
            var projection = Entitlement.Request.withoutRetention(MarketContext.scope(request.scope(), chosen));
            if (!policy.rights().evaluate(projection).allowed()) {
                return new Selection(QueryStatus.UNAUTHORIZED, null, null);
            }
        }
        if (expired(connection, query.subject().key(), buffered)) {
            return new Selection(includeWithdrawal ? QueryStatus.EXPIRED : QueryStatus.WITHHELD, null, null);
        }
        if (accepted == null || (reference.isPresent()
                && !accepted.stored().revision().observation().claim().revision().equals(reference.orElseThrow()))) {
            return new Selection(QueryStatus.WITHHELD, null, rejection, exactEvaluated && onlyKnownLater);
        }
        return accepted;
    }

    private record ReadScope(com.zerored.gmie.source.SourceCatalog.DatasetId dataset, Category category) { }
    private record PayloadKey(long id) { }
    private record RawRow(long id, String category, String revision, String json, String fingerprint, BigDecimal expiry,
                          BigDecimal visible, boolean active, String integrity) { }

    /** A repeatable read may stage authorized stored rows, never a previous eligibility decision. */
    private List<RawRow> bufferedRows(Connection connection, Policy policy, String subject) throws SQLException {
        if (!database.inReadSnapshot(connection)) return null;
        var scope = new ReadScope(policy.dataset().id(), policy.category());
        var batch = database.readMemo(connection, scope, c -> fetchReadScope(c, policy));
        return batch == null ? null : batch.get(subject);
    }

    private java.util.Map<String, List<RawRow>> fetchReadScope(Connection connection, Policy policy) throws SQLException {
        try (var statement = connection.prepareStatement("""
                WITH candidates AS MATERIALIZED (
                    SELECT e.* FROM evidence e WHERE e.provider=? AND e.dataset=? ORDER BY e.evidence_id LIMIT 513
                ), permitted AS (
                    SELECT count(*)<=512 AND coalesce(sum(octet_length(source_evidence::text)),0)<=2097152 AS allowed FROM candidates
                )
                SELECT p.allowed,e.evidence_id,e.logical_id,e.category,e.revision_id,
                       CASE WHEN e.category=? AND d.expiry>fixture_now_ns() THEN e.source_evidence::text END,
                       CASE WHEN e.category=? THEN e.assertion_fingerprint END,
                       e.expires_ns,v.observed_ns,d.expiry>fixture_now_ns(),
                       CASE WHEN e.integrity_expires_ns>fixture_now_ns() THEN e.integrity_temporal::text END,
                       CASE WHEN d.expiry>fixture_now_ns() THEN d.expiry END,
                       CASE WHEN e.integrity_expires_ns>fixture_now_ns() THEN e.integrity_expires_ns END
                  FROM permitted p LEFT JOIN candidates e ON p.allowed
                  LEFT JOIN visibility v USING(evidence_id)
                  LEFT JOIN LATERAL (SELECT fixture_subject_expiry(e.logical_id) AS expiry) d ON true
                  ORDER BY e.evidence_id
                """)) {
            bindScope(statement, policy);
            statement.setString(3, policy.category().name());
            statement.setString(4, policy.category().name());
            var result = new java.util.HashMap<String, List<RawRow>>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    if (!rows.getBoolean(1)) return null;
                    var subject = rows.getString(3);
                    if (subject == null) continue;
                    for (int column : new int[] {12, 13}) {
                        var expiry = rows.getBigDecimal(column);
                        if (expiry != null) database.expireReadAt(connection, FixtureRetention.instant(expiry));
                    }
                    result.computeIfAbsent(subject, ignored -> new ArrayList<>()).add(new RawRow(rows.getLong(2), rows.getString(4),
                            rows.getString(5), rows.getString(6), rows.getString(7), rows.getBigDecimal(8), rows.getBigDecimal(9),
                            rows.getBoolean(10), rows.getString(11)));
                }
            }
            return result;
        }
    }

    private static boolean expired(Connection connection, String subject, List<RawRow> buffered) throws SQLException {
        return buffered == null ? subjectExpired(connection, subject) : !buffered.getFirst().active();
    }

    private static ReferenceVisibility referenceVisibility(List<RawRow> buffered, Policy policy, Observation.RevisionRef reference,
            Instant cutoff) {
        var boundary = epochNanos(cutoff);
        var result = ReferenceVisibility.MISSING;
        for (var row : buffered) {
            if (!policy.category().name().equals(row.category()) || !reference.revisionId().key().equals(row.revision())) continue;
            if (row.visible() == null) return ReferenceVisibility.UNWITNESSED;
            if (row.visible().compareTo(boundary) < 0) result = ReferenceVisibility.VISIBLE;
            else if (result == ReferenceVisibility.MISSING) result = ReferenceVisibility.LATER;
        }
        return result;
    }

    private static boolean crossCategory(List<RawRow> buffered, Policy policy, TemporalEvidence.Cut cut) {
        var contextCut = new TemporalEvidence.Cut(cut.decisionAt(), cut.validAt(), cut.mode(),
                TemporalEvidence.Use.KNOWN_CONTEXT, cut.position());
        var boundary = epochNanos(cut.decisionAt());
        int count = 0;
        for (var row : buffered) {
            if (policy.category().name().equals(row.category()) || row.visible() == null || row.visible().compareTo(boundary) >= 0) continue;
            if (++count > RevisionRules.MAX_HISTORY || row.integrity() == null) return true;
            var temporal = EvidenceDocument.integrity(row.integrity());
            if (!temporal.hasRequiredBounds(cut.mode())) return true;
            var decision = temporal.at(contextCut, Duration.ZERO);
            if (decision.reason() != TemporalEvidence.Reason.OUTSIDE_VALIDITY && !temporal.knownUnavailable(decision, contextCut)) return true;
        }
        return false;
    }

    private List<Stored> load(Connection connection, Policy policy, List<RawRow> buffered, Instant cutoff) throws SQLException {
        var boundary = epochNanos(cutoff);
        var result = new ArrayList<Stored>();
        int count = 0;
        for (var row : buffered) {
            if (!policy.category().name().equals(row.category()) || !row.active()) continue;
            if (++count > RevisionRules.MAX_HISTORY) return null;
            if (row.visible() == null || row.visible().compareTo(boundary) >= 0) continue;
            var observation = database.readMemo(connection, new PayloadKey(row.id()), ignored -> EvidenceDocument.decode(row.json()));
            var qualified = qualify(policy, observation);
            if (qualified.isEmpty() || !qualified.orElseThrow().assertionFingerprint().equals(row.fingerprint())) return null;
            result.add(new Stored(row.id(), qualified.orElseThrow(), FixtureRetention.instant(row.expiry()),
                    Optional.of(FixtureRetention.instant(row.visible()))));
        }
        return result;
    }

    private static ReferenceVisibility referenceVisibility(Connection connection, Policy policy, Observation.RevisionRef reference,
            Instant cutoff) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT v.observed_ns FROM evidence e LEFT JOIN visibility v USING(evidence_id)
                 WHERE e.provider=? AND e.dataset=? AND e.category=? AND e.logical_id=? AND e.revision_id=?
                """)) {
            bindScope(statement, policy);
            statement.setString(3, policy.category().name());
            statement.setString(4, reference.logicalId().key());
            statement.setString(5, reference.revisionId().key());
            var boundary = epochNanos(cutoff);
            var result = ReferenceVisibility.MISSING;
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    var committed = rows.getBigDecimal(1);
                    if (committed == null) return ReferenceVisibility.UNWITNESSED;
                    if (committed.compareTo(boundary) < 0) {
                        result = ReferenceVisibility.VISIBLE;
                    } else if (result == ReferenceVisibility.MISSING) {
                        result = ReferenceVisibility.LATER;
                    }
                }
            }
            return result;
        }
    }

    private static boolean crossCategory(Connection connection, Policy policy, String subject, TemporalEvidence.Cut cut)
            throws SQLException {
        if (cut == null) {
            try (var statement = connection.prepareStatement("""
                    SELECT EXISTS (SELECT 1 FROM evidence WHERE logical_id=? AND provider=? AND dataset=? AND category<>?)
                    """)) {
                bindConflictScope(statement, policy, subject);
                try (var row = statement.executeQuery()) {
                    row.next();
                    return row.getBoolean(1);
                }
            }
        }
        // Only admission-authorized clock metadata crosses the internal integrity boundary.
        var contextCut = new TemporalEvidence.Cut(cut.decisionAt(), cut.validAt(), cut.mode(),
                TemporalEvidence.Use.KNOWN_CONTEXT, cut.position());
        try (var statement = connection.prepareStatement("""
                SELECT CASE WHEN e.integrity_expires_ns>fixture_now_ns() THEN e.integrity_temporal::text END
                  FROM evidence e JOIN visibility v USING(evidence_id)
                 WHERE e.logical_id=? AND e.provider=? AND e.dataset=? AND e.category<>? AND v.observed_ns<?
                 ORDER BY e.evidence_id LIMIT ?
                """)) {
            bindConflictScope(statement, policy, subject);
            statement.setBigDecimal(5, epochNanos(cut.decisionAt()));
            statement.setInt(6, RevisionRules.MAX_HISTORY + 1);
            try (var rows = statement.executeQuery()) {
                int count = 0;
                while (rows.next()) {
                    var metadata = rows.getString(1);
                    if (++count > RevisionRules.MAX_HISTORY || metadata == null) {
                        return true;
                    }
                    var temporal = EvidenceDocument.integrity(metadata);
                    if (!temporal.hasRequiredBounds(cut.mode())) {
                        return true;
                    }
                    var decision = temporal.at(contextCut, Duration.ZERO);
                    if (decision.reason() != TemporalEvidence.Reason.OUTSIDE_VALIDITY
                            && !temporal.knownUnavailable(decision, contextCut)) {
                        return true;
                    }
                }
                return false;
            }
        }
    }

    private static void bindConflictScope(PreparedStatement statement, Policy policy, String subject) throws SQLException {
        statement.setString(1, subject);
        statement.setString(2, policy.dataset().id().provider().name());
        statement.setString(3, policy.dataset().id().name());
        statement.setString(4, policy.category().name());
    }

    private static final String READ_SUBJECT = """
            SELECT e.evidence_id,e.source_evidence::text,e.assertion_fingerprint,e.expires_ns,v.observed_ns
              FROM evidence e LEFT JOIN visibility v USING(evidence_id)
             WHERE e.provider=? AND e.dataset=? AND e.category=? AND e.logical_id=?
               AND fixture_subject_expiry(e.logical_id)>fixture_now_ns()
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
                    if (++count > RevisionRules.MAX_HISTORY) {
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
                    rows.add(new Stored(result.getLong(1), qualified.orElseThrow(), FixtureRetention.instant(result.getBigDecimal(4)),
                            Optional.ofNullable(witness).map(FixtureRetention::instant)));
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
            if (!retentionActive(connection, policy)) {
                return List.<Long>of();
            }
            try (var statement = connection.prepareStatement("""
                    SELECT e.evidence_id,e.source_evidence::text FROM evidence e LEFT JOIN visibility v USING(evidence_id)
                    WHERE e.provider=? AND e.dataset=? AND e.category=? AND v.evidence_id IS NULL AND fixture_subject_expiry(e.logical_id)>fixture_now_ns()
                      AND (?::text[] IS NULL OR e.source_evidence #>> '{clocks,QUALIFICATION,evidenceReference}' = ANY(?::text[]))
                    ORDER BY e.evidence_id LIMIT ?
                    """)) {
                bindScope(statement, policy);
                statement.setString(3, policy.category().name());
                var proofs = policy.guard().flatMap(JournalRequest.SourceGuard::recoveryProofs);
                var keys = proofs.isPresent() ? connection.createArrayOf("text", proofs.get().toArray()) : null;
                statement.setArray(4, keys);
                statement.setArray(5, keys);
                statement.setInt(6, database.settings().maxBatch());
                var rows = new ArrayList<Long>();
                try (var result = statement.executeQuery()) {
                    while (result.next()) {
                        if (JournalRequest.matchesSource(policy, EvidenceDocument.decode(result.getString(2)))) {
                            rows.add(result.getLong(1));
                        }
                    }
                }
                return rows;
            }
        });
        return witness(policy, ids);
    }

    private int witness(Policy policy, List<Long> ids) {
        if (ids.isEmpty() || !mayStore(policy) || !retention(policy).allowed()) {
            return 0;
        }
        return database.write(connection -> {
            int count = 0;
            try (var committed = connection.prepareStatement("SELECT clock_timestamp() FROM evidence WHERE evidence_id=? AND fixture_subject_expiry(logical_id)>fixture_now_ns()");
                 var visible = connection.prepareStatement("INSERT INTO visibility VALUES (?,?) ON CONFLICT DO NOTHING")) {
                for (long id : ids) {
                    committed.setLong(1, id);
                    try (var row = committed.executeQuery()) {
                        if (!row.next()) {
                            continue;
                        }
                        var observed = row.getObject(1, java.time.OffsetDateTime.class).toInstant().plusNanos(1_000);
                        var local = clock.instant();
                        var at = epochNanos(local.isAfter(observed) ? local : observed);
                        if (mayStore(policy) && retentionActive(connection, policy)) {
                            visible.setLong(1, id);
                            visible.setBigDecimal(2, at);
                            count += visible.executeUpdate();
                        }
                    }
                }
            }
            if (count > 0 && (!mayStore(policy) || !retentionActive(connection, policy))) {
                throw new FixtureDatabase.StorageUnavailable("witness retention at commit", null);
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
            FixtureRetention.Rights retention, Decision integrity, Instant expiry) throws SQLException {
        var observation = revision.observation();
        var reference = observation.claim().revision();
        try (var statement = connection.prepareStatement("""
                INSERT INTO evidence(provider,dataset,category,logical_id,revision_id,assertion_fingerprint,normalization_version,
                    source_evidence,acquisition_evidence,fingerprint_evidence,retention_evidence,expires_ns,
                    historical_retention_evidence,integrity_temporal,integrity_expires_ns,integrity_policy_evidence)
                VALUES (?,?,?,?,?,?,1,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?,?::jsonb,?::jsonb,?,?::jsonb) RETURNING evidence_id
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
            statement.setString(10, EvidenceDocument.decision(retention.normalized()));
            statement.setBigDecimal(11, epochNanos(expiry));
            statement.setString(12, EvidenceDocument.decision(retention.historical()));
            statement.setString(13, integrity.allowed() ? EvidenceDocument.integrity(observation.temporal()) : null);
            statement.setBigDecimal(14, integrity.allowed()
                    ? epochNanos(FixtureRetention.earlier(expiry, FixtureRetention.grantsExpire(integrity))) : null);
            statement.setString(15, integrity.allowed() ? EvidenceDocument.decision(integrity) : null);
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
                WHERE provider=? AND dataset=? AND route='IN_MEMORY' AND environment='SYNTHETIC' AND partition_id=? AND category=?
                  AND fixture_checkpoint_expiry(provider,dataset,partition_id)>fixture_now_ns()
                """)) {
            bindScope(statement, policy);
            statement.setString(3, partition);
            statement.setString(4, policy.category().name());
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

    private boolean mayStore(Policy policy) {
        return policy.guard().map(guard -> guard.mayStore(clock.instant(), database.settings().retention())).orElse(true);
    }

    boolean canRead(Policy policy) {
        if (policy.guard().filter(guard -> !guard.mayRead(clock.instant())).isPresent()) return false;
        return permit(policy, Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.RESEARCH, Destination.FIXTURE_STORAGE).allowed()
                && permit(policy, Operation.RESEARCH, Destination.IN_MEMORY).allowed()
                && permit(policy, Operation.FINGERPRINT, Destination.IN_MEMORY).allowed();
    }

    Decision permit(Policy policy, Operation operation, Destination destination) {
        if (operation.boundary() == Entitlement.Boundary.OBSERVATION_RETENTION && destination == Destination.FIXTURE_STORAGE) {
            return FixtureRetention.permission(policy, operation, database.settings().retention());
        }
        return policy.rights().evaluate(Entitlement.Request.withoutRetention(policy.scope(operation, destination)));
    }

    FixtureRetention.Rights retention(Policy policy) {
        return FixtureRetention.rights(policy, database.settings().retention());
    }

    boolean retentionActive(Connection connection, Policy policy) throws SQLException {
        var rights = retention(policy);
        var now = database.readTime(connection);
        if (!rights.allowed()) return false;
        var deadline = rights.deadline(now, database.settings().retention());
        database.expireReadAt(connection, deadline);
        return deadline.isAfter(now);
    }

    private void requireWriteRights(Connection connection, Policy policy, Instant expiry, boolean fingerprint) throws SQLException {
        var rights = retention(policy);
        var now = FixtureRetention.storageNow(connection);
        if (!mayStore(policy) || !expiry.isAfter(now) || !rights.allowed() || rights.deadline(now, database.settings().retention()).isBefore(expiry)
                || !permit(policy, Operation.AUTO_ACQUIRE, Destination.IN_MEMORY).allowed()
                || fingerprint && !permit(policy, Operation.FINGERPRINT, Destination.IN_MEMORY).allowed()) {
            throw new FixtureDatabase.StorageUnavailable("authorization or retention at commit", null);
        }
    }

    private static boolean subjectExpired(Connection connection, String subject) throws SQLException {
        try (var query = connection.prepareStatement("SELECT coalesce(fixture_subject_expiry(?) <= fixture_now_ns(),false)")) {
            query.setString(1, subject);
            try (var row = query.executeQuery()) {
                row.next();
                return row.getBoolean(1);
            }
        }
    }

    private static boolean afterReplayFloor(Connection connection, Policy policy, Observation observation, String subject)
            throws SQLException {
        var floor = replayFloor(connection, policy, subject);
        if (floor == null) {
            return true;
        }
        var clocks = observation.temporal().clocks();
        var fields = java.util.EnumSet.of(TemporalEvidence.Field.OCCURRENCE, TemporalEvidence.Field.ACTUAL_RELEASE,
                TemporalEvidence.Field.SOURCE_PUBLICATION, TemporalEvidence.Field.SOURCE_REVISION,
                TemporalEvidence.Field.SOURCE_UPDATE, TemporalEvidence.Field.PROVIDER_OBSERVATION,
                TemporalEvidence.Field.DISSEMINATION);
        return (clocks.containsKey(TemporalEvidence.Field.SOURCE_PUBLICATION)
                || clocks.containsKey(TemporalEvidence.Field.ACTUAL_RELEASE)
                || clocks.containsKey(TemporalEvidence.Field.PROVIDER_OBSERVATION))
                && clocks.entrySet().stream().filter(stamp -> fields.contains(stamp.getKey()))
                .allMatch(stamp -> stamp.getValue().origin() == TemporalEvidence.Origin.SYNTHETIC
                        && stamp.getValue().bounds().filter(bounds -> bounds.earliest().isAfter(floor)).isPresent());
    }

    private static Instant replayFloor(Connection connection, Policy policy, String subject) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT CASE WHEN fixture_subject_expiry(?) IS NULL THEN fixture_replay_floor(?,?) END
                """)) {
            query.setString(1, subject);
            query.setString(2, policy.dataset().id().provider().name());
            query.setString(3, policy.dataset().id().name());
            try (var row = query.executeQuery()) {
                row.next();
                var floor = row.getBigDecimal(1);
                return floor == null ? null : FixtureRetention.instant(floor);
            }
        }
    }

    private static void protectCheckpoint(Connection connection, Policy policy, Checkpoint expected, List<Entry> entries) throws SQLException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO checkpoint_dependency VALUES (?,?,'IN_MEMORY','SYNTHETIC',?,?) ON CONFLICT DO NOTHING
                """)) {
            bindScope(statement, policy);
            statement.setString(3, expected.partition());
            for (var entry : entries) {
                if (entry.id() != 0) {
                    statement.setLong(4, entry.id());
                    statement.addBatch();
                }
            }
            statement.executeBatch();
        }
    }

    public FixtureOutbox outbox() {
        return new FixtureOutbox(database, this, clock, fault);
    }
}

package com.zerored.gmie.storage;

import static com.zerored.gmie.storage.FixtureDatabase.epochNanos;

import com.zerored.gmie.evidence.ObservationIdentity.Kind;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.storage.JournalRequest.AsOf;
import com.zerored.gmie.storage.JournalRequest.Policy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Local repository only. No relay, scheduling or transport is registered. */
public final class FixtureOutbox {
    public enum State { PENDING, RETRY, EXHAUSTED, CONFIRMED }
    public enum Failure { TEMPORARY, PERMANENT }
    public record Ticket(String publicationId, UUID owner, long version, int attempts, State state) { }

    private final FixtureDatabase.Session database;
    private final FixtureJournal journal;
    private final Clock clock;
    private final FixtureJournal.Fault fault;

    FixtureOutbox(FixtureDatabase.Session database, FixtureJournal journal, Clock clock, FixtureJournal.Fault fault) {
        this.database = database;
        this.journal = journal;
        this.clock = clock;
        this.fault = fault;
    }

    public Optional<Ticket> prepare(Policy policy, AsOf query, UUID owner) {
        Objects.requireNonNull(owner);
        return database.write(connection -> {
            if (!journal.permit(policy, Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE).allowed()) {
                return Optional.empty();
            }
            var selected = journal.select(connection, policy, query);
            if (selected.status() != FixtureJournal.QueryStatus.ELIGIBLE) {
                return Optional.empty();
            }
            var preparation = journal.permit(policy, Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE);
            var archive = journal.permit(policy, Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE);
            var research = journal.permit(policy, Operation.RESEARCH, Destination.FIXTURE_STORAGE);
            if (!preparation.allowed() || !archive.allowed() || !research.allowed()) {
                return Optional.empty();
            }
            var row = selected.stored();
            var reference = row.revision().observation().claim().revision();
            var id = reference.scope().id(Kind.PUBLICATION, "v1-" + reference.revisionId().key()).key();
            try (var statement = connection.prepareStatement("""
                    INSERT INTO eligible_output(publication_id,evidence_id,contract_version,cut_ns,eligibility_evidence)
                    VALUES (?,?,1,?,?::jsonb) ON CONFLICT DO NOTHING
                    """)) {
                statement.setString(1, id);
                statement.setLong(2, row.id());
                statement.setBigDecimal(3, epochNanos(query.cut().decisionAt()));
                statement.setString(4, EvidenceDocument.eligibility(selected.decision(), query.cut(),
                        preparation, archive, research));
                if (statement.executeUpdate() == 1) {
                    fault.at(FixtureJournal.Boundary.BETWEEN_OUTPUT_AND_OUTBOX);
                    try (var queue = connection.prepareStatement("INSERT INTO outbox(publication_id,owner_generation) VALUES (?,?)")) {
                        queue.setString(1, id);
                        queue.setObject(2, owner);
                        queue.executeUpdate();
                    }
                }
            }
            return current(connection, policy, id, row.id()).map(Current::ticket).filter(ticket -> ticket.owner().equals(owner));
        });
    }

    public Optional<Ticket> load(Policy policy, String publicationId, UUID owner) {
        Objects.requireNonNull(owner);
        if (publicationId == null || !publicationId.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Invalid fixture publication identity");
        }
        return database.read(connection -> journal.canRead(policy)
                && journal.permit(policy, Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE).allowed()
                ? current(connection, policy, publicationId, null).map(Current::ticket)
                        .filter(ticket -> ticket.owner().equals(owner))
                : Optional.empty());
    }

    public Optional<Ticket> recordFailure(Policy policy, Ticket expected, Failure failure, Duration retryDelay) {
        Objects.requireNonNull(failure);
        Objects.requireNonNull(retryDelay);
        if (retryDelay.isNegative() || retryDelay.isZero() || retryDelay.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("Retry delay exceeds fixture bounds");
        }
        var exhausted = failure == Failure.PERMANENT || expected.attempts() + 1 >= database.settings().maxAttempts();
        return transition(policy, expected, exhausted ? State.EXHAUSTED : State.RETRY, failure, retryDelay);
    }

    /** Records only an acknowledgement supplied by the synthetic fixture caller. */
    public Optional<Ticket> confirmFixtureAttempt(Policy policy, Ticket expected) {
        return transition(policy, expected, State.CONFIRMED, null, Duration.ZERO);
    }

    private Optional<Ticket> transition(Policy policy, Ticket expected, State next, Failure failure, Duration delay) {
        return database.write(connection -> {
            if (!journal.canRead(policy) || !journal.permit(policy, Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE).allowed()) {
                return Optional.empty();
            }
            var current = current(connection, policy, expected.publicationId(), null);
            if (current.isEmpty() || !expected.equals(current.orElseThrow().ticket())
                    || expected.state() == State.EXHAUSTED || expected.state() == State.CONFIRMED
                    || current.orElseThrow().notDue()) {
                return Optional.empty();
            }
            try (var statement = connection.prepareStatement("""
                    UPDATE outbox SET version=version+1,attempts=attempts+1,state=?,retry_ns=?,last_error=?
                    WHERE publication_id=? AND owner_generation=? AND version=?
                    """)) {
                statement.setString(1, next.name());
                statement.setBigDecimal(2, next == State.RETRY ? epochNanos(clock.instant().plus(delay)) : null);
                statement.setString(3, failure == null ? null : failure.name());
                statement.setString(4, expected.publicationId());
                statement.setObject(5, expected.owner());
                statement.setLong(6, expected.version());
                if (statement.executeUpdate() != 1) {
                    return Optional.empty();
                }
            }
            return Optional.of(new Ticket(expected.publicationId(), expected.owner(), expected.version() + 1,
                    expected.attempts() + 1, next));
        });
    }

    private record Current(Ticket ticket, boolean notDue) { }

    private Optional<Current> current(Connection connection, Policy policy, String id, Long expectedEvidence) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT o.owner_generation,o.version,o.attempts,o.state,o.retry_ns,e.evidence_id
                FROM outbox o JOIN eligible_output q USING(publication_id) JOIN evidence e USING(evidence_id)
                WHERE o.publication_id=? AND e.provider=? AND e.dataset=? AND e.category=?
                  AND NOT EXISTS (SELECT 1 FROM evidence x WHERE x.logical_id=e.logical_id AND x.expires_ns<=?)
                """)) {
            statement.setString(1, id);
            statement.setString(2, policy.dataset().id().provider().name());
            statement.setString(3, policy.dataset().id().name());
            statement.setString(4, policy.category().name());
            statement.setBigDecimal(5, epochNanos(clock.instant()));
            try (var row = statement.executeQuery()) {
                if (!row.next() || expectedEvidence != null && expectedEvidence != row.getLong(6)) {
                    return Optional.empty();
                }
                var retry = row.getBigDecimal(5);
                return Optional.of(new Current(new Ticket(id, row.getObject(1, UUID.class), row.getLong(2),
                        row.getInt(3), State.valueOf(row.getString(4))),
                        retry != null && retry.compareTo(epochNanos(clock.instant())) > 0));
            }
        }
    }
}

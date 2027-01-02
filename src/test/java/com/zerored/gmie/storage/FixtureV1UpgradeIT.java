package com.zerored.gmie.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.sql.DriverManager;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/** Runs separately on a fresh, explicitly provisioned GMIE fixture. */
class FixtureV1UpgradeIT {
    @Test
    void upgradesPopulatedPublishedV1WithoutRewritingEvidenceOrChecksum() throws Exception {
        assertEquals("true", System.getProperty("gmie.fixture.it"));
        var retention = Duration.ofMinutes(10);
        var settings = new FixtureDatabase.Settings(true, Integer.parseInt(System.getenv("GMIE_FIXTURE_IT_PORT")),
                UUID.fromString(System.getenv("GMIE_FIXTURE_IT_INSTANCE")), System.getenv("GMIE_FIXTURE_IT_MIGRATOR"),
                System.getenv("GMIE_FIXTURE_IT_RUNTIME"), 16, 5000, retention, 3);
        var url = "jdbc:postgresql://127.0.0.1:" + settings.port() + "/gmie_fixture";
        Flyway.configure().dataSource(url, FixtureDatabase.MIGRATOR, settings.migrationPassword())
                .defaultSchema("gmie_fixture").schemas("gmie_fixture").createSchemas(false).cleanDisabled(true)
                .locations("classpath:db/gmie-fixture").target("1").load().migrate();
        var category = Category.ECONOMIC;
        var dataset = new DatasetId(new ProviderId(Family.SYNTHETIC, "upgrade-fixture"), "archive");
        var identity = new ObservationIdentity.Scope(dataset, ObservationIdentity.Namespace.SYNTHETIC);
        var original = new Observation.RevisionRef(identity, "invented-legacy", "initial");
        var missing = new Observation.RevisionRef(identity, "invented-purged-before-upgrade", "initial");
        var deadline = FixtureDatabase.epochNanos(Instant.now().plus(retention));
        int checksum;
        try (var connection = DriverManager.getConnection(url, FixtureDatabase.MIGRATOR, settings.migrationPassword())) {
            connection.setSchema("gmie_fixture");
            try (var command = connection.createStatement();
                 var row = command.executeQuery("SELECT checksum FROM flyway_schema_history WHERE version='1'")) {
                assertTrue(row.next());
                checksum = row.getInt(1);
            }
            try (var command = connection.prepareStatement("""
                    INSERT INTO evidence(provider,dataset,category,logical_id,revision_id,assertion_fingerprint,
                        normalization_version,source_evidence,acquisition_evidence,fingerprint_evidence,retention_evidence,expires_ns)
                    VALUES (?,?,?,?,?,repeat('0',64),1,'{"fixture":"v1-immutable"}','{}','{}','{}',?) RETURNING evidence_id
                    """)) {
                command.setString(1, dataset.provider().name());
                command.setString(2, dataset.name());
                command.setString(3, category.name());
                command.setString(4, original.logicalId().key());
                command.setString(5, original.revisionId().key());
                command.setBigDecimal(6, deadline);
                try (var row = command.executeQuery(); var visibility = connection.prepareStatement("INSERT INTO visibility VALUES (?,0)")) {
                    assertTrue(row.next());
                    visibility.setLong(1, row.getLong(1));
                    assertEquals(1, visibility.executeUpdate());
                }
            }
        }
        var priorTime = Instant.now().minusSeconds(2);
        Flyway.configure().dataSource(url, FixtureDatabase.MIGRATOR, settings.migrationPassword())
                .defaultSchema("gmie_fixture").schemas("gmie_fixture").createSchemas(false).cleanDisabled(true)
                .locations("classpath:db/gmie-fixture").target("2").load().migrate();
        var generation = UUID.randomUUID();
        try (var connection = DriverManager.getConnection(url, FixtureDatabase.MIGRATOR, settings.migrationPassword());
             var insert = connection.prepareStatement("""
                     INSERT INTO gmie_fixture.checkpoint(provider,dataset,route,environment,partition_id,
                        generation,version,cursor_kind,cursor_value,category,expires_ns,retention_evidence)
                     VALUES (?,?,'IN_MEMORY','SYNTHETIC','legacy',?,7,'OPAQUE','prior','ECONOMIC',?,'{}'::jsonb)
                     """)) {
            insert.setString(1, dataset.provider().name());
            insert.setString(2, dataset.name());
            insert.setObject(3, generation);
            insert.setBigDecimal(4, deadline);
            assertEquals(1, insert.executeUpdate());
        }
        var session = FixtureDatabase.activate(settings);
        var appTime = Instant.now().plusSeconds(10);
        var clock = Clock.fixed(appTime, ZoneOffset.UTC);
        var journal = new FixtureJournal(session, clock);
        var policy = policy(dataset, clock, retention);
        assertEquals(new JournalRequest.Checkpoint("legacy", generation, 7, new JournalRequest.Opaque("prior")),
                journal.checkpoint(policy, "legacy").orElseThrow());
        var cut = new TemporalEvidence.Cut(appTime, appTime, TemporalEvidence.Mode.SYNTHETIC,
                TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD,
                journal.asOf(policy, new JournalRequest.AsOf(original.logicalId(), cut)).status());
        assertEquals(FixtureJournal.Outcome.WITHHELD, journal.append(policy, observation(missing, priorTime)).outcome());
        try (var connection = DriverManager.getConnection(url, FixtureDatabase.RUNTIME, settings.runtimePassword());
             var statement = connection.createStatement();
             var rows = statement.executeQuery("""
                     SELECT count(*) FILTER (WHERE version='2' AND success),
                            max(checksum) FILTER (WHERE version='1' AND success),
                            (SELECT source_evidence->>'fixture' FROM gmie_fixture.evidence),
                            (SELECT expires_ns FROM gmie_fixture.evidence),
                            count(*) FILTER (WHERE version='3' AND success),
                            (SELECT count(*) FROM gmie_fixture.news_receipt)
                     FROM gmie_fixture.flyway_schema_history
                     """)) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
            assertEquals(checksum, rows.getInt(2));
            assertEquals("v1-immutable", rows.getString(3));
            assertEquals(deadline, rows.getBigDecimal(4));
            assertEquals(1, rows.getInt(5));
            assertEquals(0, rows.getInt(6));
        }
        assertEquals(1, journal.purgeExpired(256));
        assertEquals(FixtureJournal.Outcome.WITHHELD, journal.append(policy, observation(original, priorTime)).outcome());
        var fresh = new Observation.RevisionRef(identity, "invented-new", "initial");
        assertEquals(FixtureJournal.Outcome.QUALIFIED, journal.append(policy, observation(fresh, appTime.minusSeconds(1))).outcome());
    }

    private static JournalRequest.Policy policy(DatasetId id, Clock clock, Duration retention) {
        var trusted = new Entitlement.Evidence("upgrade-fixture", "v1", "invented");
        var now = clock.instant();
        var grants = List.of(Map.entry(Operation.AUTO_ACQUIRE, Destination.IN_MEMORY),
                Map.entry(Operation.FINGERPRINT, Destination.IN_MEMORY), Map.entry(Operation.RESEARCH, Destination.IN_MEMORY),
                Map.entry(Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE),
                Map.entry(Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE),
                Map.entry(Operation.RESEARCH, Destination.FIXTURE_STORAGE)).stream().map(operation -> {
            boolean retained = operation.getKey().boundary() == Entitlement.Boundary.OBSERVATION_RETENTION;
            var scope = new Entitlement.Scope(id, Route.IN_MEMORY, Category.ECONOMIC.name(), Entitlement.Environment.SYNTHETIC,
                    Entitlement.Purpose.FIXTURE, operation.getValue(), operation.getKey(), "upgrade-rights");
            return new Entitlement.Grant("upgrade-" + operation.getKey() + "-" + operation.getValue(), 1, scope,
                    retained ? Entitlement.Effect.CONDITIONAL : Entitlement.Effect.ALLOW, now.minusSeconds(100),
                    now.minusSeconds(100), now.plusSeconds(3600), trusted,
                    retained ? List.of(new Entitlement.MaximumRetention(retention)) : List.of());
        }).toList();
        return new JournalRequest.Policy(new Dataset(id, Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                Set.of(Category.ECONOMIC), Qualification.QUALIFIED, "fixture-schema", "upgrade-rights"), Category.ECONOMIC,
                new Entitlement(clock, Set.of(trusted), grants),
                Map.of(Observation.Role.MACRO_BACKGROUND, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
    }

    private static Observation observation(Observation.RevisionRef reference, Instant at) {
        var clocks = new EnumMap<TemporalEvidence.Field, TemporalEvidence.Stamp>(TemporalEvidence.Field.class);
        for (var field : List.of(TemporalEvidence.Field.SOURCE_PUBLICATION, TemporalEvidence.Field.AVAILABILITY,
                TemporalEvidence.Field.FIRST_OBSERVED, TemporalEvidence.Field.RECEIPT, TemporalEvidence.Field.FIRST_KNOWN,
                TemporalEvidence.Field.QUALIFICATION)) {
            clocks.put(field, TemporalEvidence.Stamp.exact(at, TemporalEvidence.Origin.SYNTHETIC, "upgrade-fixture-clock"));
        }
        return new Observation(new Observation.Claim(reference, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND, Optional.of(new Observation.EconomicValue(
                        "upgrade-fixture-series", LocalDate.of(2026, 1, 1), BigDecimal.ONE, Observation.Unit.PERCENT)),
                new TemporalEvidence(clocks, Optional.empty(), Optional.empty()), Optional.of(new Observation.Provenance(
                        Route.IN_MEMORY, Optional.empty(), "fixture-schema", "upgrade-fixture", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }
}

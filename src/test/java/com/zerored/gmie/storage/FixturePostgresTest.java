package com.zerored.gmie.storage;

import static com.zerored.gmie.storage.FixtureJournal.Outcome.*;
import static com.zerored.gmie.storage.FixtureJournal.Progress.*;
import static com.zerored.gmie.storage.JournalRequest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.DomesticRoute;
import com.zerored.gmie.source.india.DomesticDocument;
import com.zerored.gmie.source.india.MospiGdpOfflineMapper;
import com.zerored.gmie.acquisition.FixtureQuoteNormalization;
import com.zerored.gmie.acquisition.GlobalMarketRoute;
import com.zerored.gmie.acquisition.GlobalMaster;
import com.zerored.gmie.acquisition.NewsCycle;
import com.zerored.gmie.acquisition.NewsUniverseTest;
import com.zerored.gmie.acquisition.ProviderQualification;
import com.zerored.gmie.source.global.GlobalCalendar;
import com.zerored.gmie.acquisition.IngestionMarket;
import com.zerored.gmie.acquisition.OperationalIngestion;
import com.zerored.gmie.acquisition.OperationalIntelligence;
import com.zerored.gmie.integration.IntelligenceExchange;
import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.ConsumerTestAuthorization;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.consumer.ConsumerExchange;
import com.zerored.gmie.consumer.ConsumerFixture;
import com.zerored.gmie.consumer.ConsumerPolicy;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.news.FinancialTextInterpreter;
import com.zerored.gmie.news.NewsEngine;
import com.zerored.gmie.news.NewsEvidence;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.research.HorizonOutcomes;
import com.zerored.gmie.research.ImpactStudy;
import com.zerored.gmie.research.OutcomeAuthority;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.OfflineEconomicRelease;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.*;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Invented fixture evidence, exact fixture grants and an actual isolated PostgreSQL 16 process. */
@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
class FixturePostgresTest {
    private static final Duration RETENTION = Duration.ofMinutes(15);
    private static final Entitlement.Evidence TRUST = new Entitlement.Evidence("invented-authority", "v1", "fixture-only");
    private static final ProviderId PROVIDER = new ProviderId(Family.SYNTHETIC, "synthetic-db-fixture");
    private static FixtureDatabase.Settings configuration;
    private static FixtureDatabase.Session session;

    @BeforeAll
    static void migrateRealFixture() {
        configuration = new FixtureDatabase.Settings(true, Integer.parseInt(System.getenv("GMIE_FIXTURE_IT_PORT")),
                UUID.fromString(System.getenv("GMIE_FIXTURE_IT_INSTANCE")), System.getenv("GMIE_FIXTURE_IT_MIGRATOR"),
                System.getenv("GMIE_FIXTURE_IT_RUNTIME"), 32, 5000, RETENTION, 3);
        session = FixtureDatabase.activate(configuration);
    }

    @org.junit.jupiter.api.AfterEach
    void clearExpiredFixtureRowsBetweenCases() {
        new FixtureJournal(session, Clock.systemUTC()).purgeExpired(256);
    }

    @Test
    void reproducibleMigrationsFenceAndPermissions() throws Exception {
        assertNotNull(FixtureDatabase.activate(configuration));
        assertEquals(1, scalar("SELECT count(*) FROM gmie_fixture.flyway_schema_history WHERE version='1' AND success"));
        assertEquals(16, scalar("SELECT current_setting('server_version_num')::integer / 10000"));
        assertThrows(FixtureDatabase.StorageUnavailable.class, () -> FixtureDatabase.activate(settings(
                configuration.port(), UUID.randomUUID(), RETENTION)));
        try (var connection = database(); var command = connection.createStatement()) {
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> command.execute("DELETE FROM gmie_fixture.evidence")).getSQLState());
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> command.execute("UPDATE gmie_fixture.evidence SET provider='synthetic-denied'")).getSQLState());
            assertEquals("42501", assertThrows(SQLException.class,
                    () -> command.execute("CREATE TABLE gmie_fixture.forbidden(ignored int)")).getSQLState());
        }
        try (var port = new ServerSocket(0)) {
            assertThrows(FixtureDatabase.StorageUnavailable.class, () -> FixtureDatabase.activate(settings(
                    port.getLocalPort(), configuration.instance(), RETENTION)));
        }
    }

    @Test
    void insertsOnceAndPreservesExactDecimalAndKnowledgeCutAcrossRestart() throws Exception {
        var fixture = new Fixture("restart");
        var original = fixture.original("economic");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var coincident = fixture.query(original, fixture.clock.instant());
        assertEquals(FixtureJournal.QueryStatus.NOT_FOUND, fixture.journal.asOf(fixture.policy(), coincident).status());
        var earlierCut = fixture.advance();
        var accepted = fixture.journal.asOf(fixture.policy(), fixture.query(original, earlierCut));
        assertEquals(original, accepted.observation().orElseThrow());
        assertEquals(new BigDecimal("198724.123456789012300000"),
                ((Observation.EconomicValue) accepted.observation().orElseThrow().value().orElseThrow()).value());
        var restart = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(accepted.observation(), restart.asOf(fixture.policy(), fixture.query(original, earlierCut)).observation());
        assertEquals(DUPLICATE, restart.append(fixture.policy(), original).outcome());
        assertEquals(1, fixture.countEvidence());
        assertEquals(2, scalar("SELECT count(*) FROM gmie_fixture.disposition WHERE evidence_id IN "
                + "(SELECT evidence_id FROM gmie_fixture.evidence WHERE dataset='restart')"));
    }

    @Test
    void correctionWithdrawalAndCausalVisibilityReconstructHistoricalViews() {
        var fixture = new Fixture("corrections");
        var original = fixture.original("report");
        fixture.journal.append(fixture.policy(), original);
        var firstCut = fixture.advance();
        var correction = fixture.revision(original, "correction", Observation.Change.CORRECTION, original.claim().revision());
        correction = fixture.withPosition(correction, 11);
        fixture.journal.append(fixture.policy(), correction);
        var correctedCut = fixture.advance();
        var historical = fixture.query(original, firstCut);
        var causal = new AsOf(historical.subject(), new Cut(correctedCut, correctedCut, Mode.SYNTHETIC,
                Use.KNOWN_CONTEXT, Optional.of(new Position("synthetic-order", 10))));
        assertEquals(original, fixture.journal.asOf(fixture.policy(), causal).observation().orElseThrow());
        assertEquals(correction, fixture.journal.asOf(fixture.policy(), fixture.query(original, correctedCut)).observation().orElseThrow());
        var withdrawal = fixture.revision(original, "withdrawn", Observation.Change.WITHDRAWAL, correction.claim().revision());
        assertEquals(WITHDRAWAL, fixture.journal.append(fixture.policy(), withdrawal).outcome());
        var latest = fixture.advance();
        var restart = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(original, restart.asOf(fixture.policy(), historical).observation().orElseThrow());
        assertEquals(correction, restart.asOf(fixture.policy(), fixture.query(original, correctedCut)).observation().orElseThrow());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD,
                restart.asOf(fixture.policy(), fixture.query(original, latest)).status());
    }

    @Test
    void requestSnapshotRevalidatesAfterConcurrentRevisionWithoutContaminatingEarlierCut() {
        var fixture = new Fixture("read-window");
        var initial = fixture.original("subject");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), initial).outcome());
        var earlier = fixture.advance();
        var correction = fixture.revision(initial, "corrected", Observation.Change.CORRECTION, initial.claim().revision());
        var reconstructions = new java.util.concurrent.atomic.AtomicInteger();
        try (var writer = Executors.newSingleThreadExecutor()) {
            var retained = fixture.journal.withReadSnapshot(() -> {
                var read = fixture.journal.asOf(fixture.policy(), fixture.query(initial, earlier));
                if (reconstructions.incrementAndGet() == 1) {
                    var result = writer.submit(() -> fixture.journal.append(fixture.policy(), correction));
                    try {
                        assertEquals(FixtureJournal.Outcome.CORRECTION, result.get(10, TimeUnit.SECONDS).outcome());
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(interrupted);
                    } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failure) {
                        throw new AssertionError(failure);
                    }
                }
                return read.observation().orElseThrow();
            });
            assertEquals(initial, retained);
        }
        assertEquals(2, reconstructions.get());
        var later = fixture.advance();
        assertEquals(correction, fixture.journal.asOf(fixture.policy(), fixture.query(initial, later)).observation().orElseThrow());
    }

    @Test
    void outOfOrderReprintConflictsCyclesAndInvalidPredecessorsAreDurable() throws Exception {
        var fixture = new Fixture("lineage");
        var original = fixture.original("subject");
        var correction = fixture.revision(original, "next", Observation.Change.REVISION, original.claim().revision());
        assertEquals(WITHHELD, fixture.journal.append(fixture.policy(), correction).outcome());
        var beforeParent = fixture.advance();
        assertEquals(FixtureJournal.QueryStatus.WITHHELD,
                fixture.journal.asOf(fixture.policy(), fixture.query(original, beforeParent)).status());
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var reprint = fixture.revision(original, "report-again", Observation.Change.REPRINT, original.claim().revision());
        assertEquals(REPRINT, fixture.journal.append(fixture.policy(), reprint).outcome());
        var afterParent = fixture.advance();
        assertEquals(correction, fixture.journal.asOf(fixture.policy(), fixture.query(original, afterParent)).observation().orElseThrow());
        var conflicting = new Observation(correction.claim(), correction.category(), correction.role(),
                Optional.of(new Observation.EconomicValue("invented-series", LocalDate.of(2025, 1, 1),
                        BigDecimal.valueOf(2), Observation.Unit.PERCENT)), correction.temporal(), correction.provenance(),
                correction.quality(), correction.coverage());
        assertEquals(CONFLICT, fixture.journal.append(fixture.policy(), conflicting).outcome());
        var afterConflict = fixture.advance();
        assertEquals(correction, fixture.journal.asOf(fixture.policy(), fixture.query(original, afterParent)).observation().orElseThrow());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD,
                fixture.journal.asOf(fixture.policy(), fixture.query(original, afterConflict)).status());
        var cycle = fixture.original("cycle");
        var a = fixture.revision(cycle, "a", Observation.Change.CORRECTION, fixture.ref("cycle", "b"));
        var b = fixture.revision(cycle, "b", Observation.Change.CORRECTION, fixture.ref("cycle", "a"));
        assertEquals(WITHHELD, fixture.journal.append(fixture.policy(), a).outcome());
        assertEquals(CONFLICT, fixture.journal.append(fixture.policy(), b).outcome());
        var cross = fixture.revision(cycle, "cross", Observation.Change.CORRECTION, original.claim().revision());
        assertEquals(CONFLICT, fixture.journal.append(fixture.policy(), cross).outcome());
        assertEquals(7, fixture.countEvidence());
    }

    @Test
    void checkpointFaultsRollBackAndOrderedResumeUsesGenerationAndCas() throws Exception {
        var fixture = new Fixture("checkpoint");
        var start = fixture.checkpoint("part", new Ordered(0));
        assertTrue(fixture.journal.openCheckpoint(fixture.policy(), start));
        var first = fixture.original("first");
        var second = fixture.original("second");
        var batch = new Batch(start, new Ordered(2), List.of(new Delivery(first, Optional.of(new Ordered(1))),
                new Delivery(second, Optional.of(new Ordered(2)))));
        for (var boundary : List.of(FixtureJournal.Boundary.AFTER_JOURNAL, FixtureJournal.Boundary.BEFORE_CHECKPOINT)) {
            var fault = fixture.withFault(boundary);
            assertThrows(InjectedFailure.class, () -> fault.appendBatch(fixture.policy(), batch));
            assertEquals(0, fixture.countEvidence());
            assertEquals(start, fixture.journal.checkpoint(fixture.policy(), "part").orElseThrow());
        }
        var partialCount = new java.util.concurrent.atomic.AtomicInteger();
        var partial = new FixtureJournal(session, fixture.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.AFTER_JOURNAL && partialCount.incrementAndGet() == 2) {
                throw new InjectedFailure();
            }
        });
        assertThrows(InjectedFailure.class, () -> partial.appendBatch(fixture.policy(), batch));
        assertEquals(0, fixture.countEvidence());
        assertEquals(ADVANCED, fixture.journal.appendBatch(fixture.policy(), batch).progress());
        var restart = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(STALE_WRITER, restart.appendBatch(fixture.policy(), batch).progress());
        assertEquals(2, fixture.countEvidence());
        var saved = restart.checkpoint(fixture.policy(), "part").orElseThrow();
        assertEquals(new Ordered(2), saved.cursor());
        assertEquals(1, saved.version());
        var stale = new Checkpoint("part", UUID.randomUUID(), 1, new Ordered(2));
        assertEquals(STALE_WRITER, restart.appendBatch(fixture.policy(),
                new Batch(stale, new Ordered(3), List.of(new Delivery(first, Optional.of(new Ordered(3)))))).progress());
        assertEquals(INVALID_PROGRESS, restart.appendBatch(fixture.policy(),
                new Batch(saved, new Ordered(5), List.of(new Delivery(first, Optional.of(new Ordered(5)))))).progress());
        var resumed = restart.appendBatch(fixture.policy(),
                new Batch(saved, new Ordered(3), List.of(new Delivery(first, Optional.of(new Ordered(3))))));
        assertEquals(ADVANCED, resumed.progress());
        assertEquals(DUPLICATE, resumed.dispositions().getFirst().outcome());
    }

    @Test
    void opaqueAndPollingCursorsNeverAdvancePastUnresolvedEvidence() {
        var fixture = new Fixture("watermarks");
        var original = fixture.original("original");
        var revision = fixture.revision(original, "waiting", Observation.Change.CORRECTION, original.claim().revision());
        var opaque = fixture.checkpoint("opaque", new Opaque("invented-start"));
        assertTrue(fixture.journal.openCheckpoint(fixture.policy(), opaque));
        var batch = new Batch(opaque, new Opaque("invented-next"), List.of(new Delivery(revision)));
        assertEquals(UNRESOLVED, fixture.journal.appendBatch(fixture.policy(), batch).progress());
        assertEquals(opaque, fixture.journal.checkpoint(fixture.policy(), "opaque").orElseThrow());
        assertEquals(UNRESOLVED, fixture.journal.appendBatch(fixture.policy(),
                new Batch(opaque, new Opaque("invented-skip"), List.of(new Delivery(original)))).progress());
        assertEquals(UNRESOLVED, fixture.journal.appendBatch(fixture.policy(),
                new Batch(opaque, new Opaque("invented-next"), List.of(new Delivery(original)))).progress());
        fixture.journal.append(fixture.policy(), original);
        assertEquals(ADVANCED, fixture.journal.appendBatch(fixture.policy(), batch).progress());
        var poll = fixture.checkpoint("poll", new Poll(fixture.clock.instant()));
        assertTrue(fixture.journal.openCheckpoint(fixture.policy(), poll));
        var then = fixture.advance();
        var delivered = List.of(new Delivery(original));
        assertEquals(INVALID_PROGRESS, fixture.journal.appendBatch(fixture.policy(),
                new Batch(poll, new Poll(then.minusSeconds(20)), delivered)).progress());
        assertEquals(ADVANCED, fixture.journal.appendBatch(fixture.policy(), new Batch(poll, new Poll(then), delivered)).progress());
    }

    @Test
    void concurrentDeliveryAndCheckpointWritersAreIdempotent() throws Exception {
        var fixture = new Fixture("concurrent");
        var original = fixture.original("one");
        var start = fixture.checkpoint("writer", new Ordered(0));
        assertTrue(fixture.journal.openCheckpoint(fixture.policy(), start));
        var batch = new Batch(start, new Ordered(1), List.of(new Delivery(original, Optional.of(new Ordered(1)))));
        try (var executor = Executors.newFixedThreadPool(4)) {
            var tasks = List.<Callable<FixtureJournal.Progress>>of(() -> fixture.journal.appendBatch(fixture.policy(), batch).progress(),
                    () -> fixture.journal.appendBatch(fixture.policy(), batch).progress());
            var writes = executor.invokeAll(tasks, 15, TimeUnit.SECONDS);
            assertEquals(Set.of(ADVANCED, STALE_WRITER), Set.of(writes.get(0).get(), writes.get(1).get()));
            var duplicates = executor.invokeAll(java.util.Collections.nCopies(4,
                    () -> fixture.journal.append(fixture.policy(), original).outcome()), 15, TimeUnit.SECONDS);
            for (var duplicate : duplicates) {
                assertEquals(DUPLICATE, duplicate.get());
            }
        }
        assertEquals(1, fixture.countEvidence());
    }

    @Test
    void deniesRetentionWithoutRecordingRestrictedIdentifiersAndRechecksCurrentRights() throws Exception {
        var fixture = new Fixture("authority");
        var original = fixture.original("restricted-invented-identity");
        assertEquals(RETENTION_PROHIBITED, fixture.journal.append(fixture.policy(Operation.NORMALIZED_RETENTION), original).outcome());
        assertEquals(0, fixture.countEvidence());
        assertTrue(scalar("SELECT count(*) FROM gmie_fixture.anonymous_disposition WHERE outcome='RETENTION_PROHIBITED'") > 0);
        assertEquals(FixtureJournal.Outcome.UNAUTHORIZED, fixture.journal.append(fixture.policy(Operation.FINGERPRINT), original).outcome());
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var query = fixture.query(original, fixture.advance());
        assertEquals(FixtureJournal.QueryStatus.UNAUTHORIZED,
                fixture.journal.asOf(fixture.policy(Operation.HISTORICAL_RETENTION), query).status());
        assertEquals(FixtureJournal.QueryStatus.UNAUTHORIZED,
                fixture.journal.asOf(fixture.policy(Operation.RESEARCH), query).status());
        assertTrue(fixture.journal.outbox().prepare(fixture.policy(Operation.INTERNAL_PUBLISH), query, UUID.randomUUID()).isEmpty());
        var policy = fixture.policy();
        fixture.clock.move(fixture.clock.instant().plus(Duration.ofHours(3)));
        assertEquals(FixtureJournal.QueryStatus.UNAUTHORIZED, fixture.journal.asOf(policy, query).status());
    }

    @Test
    void outputAndOutboxAreAtomicAndRetriesSurviveRestart() throws Exception {
        var fixture = new Fixture("outbox");
        var original = fixture.original("publication");
        fixture.journal.append(fixture.policy(), original);
        var query = fixture.query(original, fixture.advance());
        var owner = UUID.randomUUID();
        var fault = fixture.withFault(FixtureJournal.Boundary.BETWEEN_OUTPUT_AND_OUTBOX);
        assertThrows(InjectedFailure.class, () -> fault.outbox().prepare(fixture.policy(), query, owner));
        assertEquals(0, fixture.countOutputs());
        var first = fixture.journal.outbox().prepare(fixture.policy(), query, owner).orElseThrow();
        assertEquals(1, fixture.countOutputs());
        var restart = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock).outbox();
        assertEquals(first, restart.prepare(fixture.policy(), query, owner).orElseThrow());
        assertTrue(restart.prepare(fixture.policy(), query, UUID.randomUUID()).isEmpty());
        var retry = restart.recordFailure(fixture.policy(), first, FixtureOutbox.Failure.TEMPORARY,
                Duration.ofSeconds(2)).orElseThrow();
        assertEquals(FixtureOutbox.State.RETRY, retry.state());
        var recovered = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock).outbox();
        assertEquals(retry, recovered.load(fixture.policy(), retry.publicationId(), owner).orElseThrow());
        assertTrue(recovered.load(fixture.policy(), retry.publicationId(), UUID.randomUUID()).isEmpty());
        assertTrue(restart.confirmFixtureAttempt(fixture.policy(), first).isEmpty());
        assertTrue(restart.confirmFixtureAttempt(fixture.policy(), retry).isEmpty());
        fixture.advance();
        var second = restart.recordFailure(fixture.policy(), retry, FixtureOutbox.Failure.TEMPORARY,
                Duration.ofSeconds(2)).orElseThrow();
        fixture.advance();
        var terminal = restart.recordFailure(fixture.policy(), second, FixtureOutbox.Failure.TEMPORARY,
                Duration.ofSeconds(2)).orElseThrow();
        assertEquals(FixtureOutbox.State.EXHAUSTED, terminal.state());
        assertEquals(3, terminal.attempts());
        assertTrue(restart.confirmFixtureAttempt(fixture.policy(), terminal).isEmpty());
        assertEquals(1, fixture.countOutputs());
    }

    @Test
    void cleanupRemovesExpiredSubjectAndItsProjections() throws Exception {
        var fixture = new Fixture("cleanup");
        var original = fixture.original("subject");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var ticket = fixture.journal.outbox().prepare(fixture.policy(), fixture.query(original, fixture.advance()),
                UUID.randomUUID()).orElseThrow();
        assertEquals(1, fixture.countOutputs());
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var expire = owner.prepareStatement("UPDATE gmie_fixture.evidence SET expires_ns=0 WHERE logical_id=?")) {
            // Move this disposable subject past server-time expiry without sleeping or weakening runtime permissions.
            expire.setString(1, original.claim().revision().logicalId().key());
            assertEquals(1, expire.executeUpdate());
        }
        assertTrue(fixture.journal.purgeExpired(256) >= 1);
        assertEquals(0, fixture.countEvidence());
        assertEquals(0, scalar("SELECT count(*) FROM gmie_fixture.eligible_output WHERE publication_id='" + ticket.publicationId() + "'"));
        assertEquals(0, scalar("SELECT count(*) FROM gmie_fixture.outbox WHERE publication_id='" + ticket.publicationId() + "'"));
    }

    @Test
    void reportsModerateSyntheticStorageGrowthAndPointInTimePlan() throws Exception {
        var fixture = new Fixture("measurement");
        var start = fixture.checkpoint("measurement", new Ordered(0));
        fixture.journal.openCheckpoint(fixture.policy(), start);
        long priorSize = scalar("SELECT pg_total_relation_size('gmie_fixture.evidence')");
        var elapsed = System.nanoTime();
        for (int block = 0; block < 3; block++) {
            var rows = new ArrayList<Delivery>();
            for (int i = 1; i <= 32; i++) {
                int offset = block * 32 + i;
                rows.add(new Delivery(fixture.original("invented-" + offset), Optional.of(new Ordered(offset))));
            }
            assertEquals(ADVANCED, fixture.journal.appendBatch(fixture.policy(),
                    new Batch(start, new Ordered((block + 1) * 32L), rows)).progress());
            start = fixture.journal.checkpoint(fixture.policy(), "measurement").orElseThrow();
        }
        long milliseconds = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - elapsed);
        long delta = scalar("SELECT pg_total_relation_size('gmie_fixture.evidence')") - priorSize;
        assertEquals(96, fixture.countEvidence());
        var original = fixture.original("invented-48");
        // Take the cut after PostgreSQL has recorded visibility for the completed batches.
        var observedAt = Instant.ofEpochSecond(0, scalar("SELECT gmie_fixture.fixture_now_ns()")).plusNanos(1);
        fixture.clock.move(observedAt);
        assertEquals(FixtureJournal.QueryStatus.ELIGIBLE,
                fixture.journal.asOf(fixture.policy(), fixture.query(original, observedAt)).status());
        System.out.printf("GMIE fixture measurement: 96 observations in %d ms, evidence relation growth %d bytes%n", milliseconds, delta);
        try (var connection = database(); var statement = connection.prepareStatement("""
                EXPLAIN (ANALYZE, BUFFERS)
                SELECT e.evidence_id,e.source_evidence::text,e.assertion_fingerprint,e.expires_ns,v.observed_ns,
                       min(e.expires_ns) OVER () AS subject_expiry
                FROM gmie_fixture.evidence e LEFT JOIN gmie_fixture.visibility v USING(evidence_id)
                WHERE e.provider=? AND e.dataset=? AND e.category=? AND e.logical_id=? ORDER BY e.evidence_id LIMIT 257
                """)) {
            statement.setString(1, PROVIDER.name());
            statement.setString(2, fixture.dataset.name());
            statement.setString(3, Category.ECONOMIC.name());
            statement.setString(4, original.claim().revision().logicalId().key());
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    System.out.println("GMIE fixture plan: " + result.getString(1));
                }
            }
        }
    }

    @Test
    void activatesThroughSpringAndRecoversACommittedRowWithoutBackdatingVisibility() throws Exception {
        var fixture = new Fixture("visibility-recovery");
        var original = fixture.original("recovery");
        var interrupted = fixture.withFault(FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
        assertThrows(InjectedFailure.class, () -> interrupted.append(fixture.policy(), original));
        assertEquals(1, fixture.countEvidence());
        var earlier = fixture.advance();
        try (var context = new org.springframework.boot.builder.SpringApplicationBuilder(com.zerored.gmie.GmieApplication.class)
                .web(org.springframework.boot.WebApplicationType.NONE)
                .properties(Map.of("gmie-fixture.enabled", "true", "gmie-fixture.port", configuration.port(),
                        "gmie-fixture.instance", configuration.instance().toString(),
                        "gmie-fixture.migration-password", configuration.migrationPassword(),
                        "gmie-fixture.runtime-password", configuration.runtimePassword(), "gmie-fixture.max-batch", "32",
                        "gmie-fixture.statement-timeout-millis", "5000", "gmie-fixture.retention", "PT15M",
                        "gmie-fixture.max-attempts", "3")).run()) {
            assertNotNull(context.getBean(FixtureJournal.class));
            var restart = new FixtureJournal(context.getBean(FixtureDatabase.Session.class), fixture.clock);
            assertEquals(FixtureJournal.QueryStatus.NOT_FOUND, restart.asOf(fixture.policy(), fixture.query(original, earlier)).status());
            fixture.advance();
            assertEquals(1, restart.recoverVisibility(fixture.policy()));
            assertEquals(0, restart.recoverVisibility(fixture.policy()));
            assertEquals(FixtureJournal.QueryStatus.NOT_FOUND, restart.asOf(fixture.policy(), fixture.query(original, earlier)).status());
            assertEquals(original, restart.asOf(fixture.policy(),
                    fixture.query(original, fixture.advance())).observation().orElseThrow());
        }
    }

    @Test
    void exactWindowAndDateOnlyEvidenceRemainDistinctAfterStorage() {
        var fixture = new Fixture("windows");
        var source = fixture.original("window");
        var when = fixture.clock.instant();
        var valid = new Window(when.minusSeconds(30), when.plusSeconds(30));
        var effective = new Window(when.plusSeconds(30), when.plusSeconds(60));
        var time = new TemporalEvidence(source.temporal().clocks(), Optional.of(valid), Optional.of(effective));
        var observation = new Observation(source.claim(), source.category(), source.role(), source.value(), time,
                source.provenance(), source.quality(), source.coverage());
        fixture.journal.append(fixture.policy(), observation);
        var later = fixture.advance();
        assertEquals(observation, fixture.journal.asOf(fixture.policy(),
                fixture.query(observation, later)).observation().orElseThrow());
        var validCut = new AsOf(source.claim().revision().logicalId(),
                new Cut(later, when.minusSeconds(31), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()));
        assertEquals(Reason.OUTSIDE_VALIDITY,
                fixture.journal.asOf(fixture.policy(), validCut).decision().orElseThrow().temporal().orElseThrow().reason());
        var effectiveCut = new AsOf(validCut.subject(),
                new Cut(later, when, Mode.SYNTHETIC, Use.EFFECTIVE_STATE, Optional.empty()));
        assertEquals(Reason.NOT_EFFECTIVE,
                fixture.journal.asOf(fixture.policy(), effectiveCut).decision().orElseThrow().temporal().orElseThrow().reason());
        var dates = fixture.original("dates");
        var dateClocks = new EnumMap<Field, Stamp>(Field.class);
        dateClocks.putAll(dates.temporal().clocks());
        dateClocks.put(Field.SOURCE_PUBLICATION, Stamp.date(LocalDate.of(2025, 1, 1),
                Optional.of(ZoneId.of("Asia/Kolkata")), Origin.SYNTHETIC, "invented-date"));
        var dateOnly = new Observation(dates.claim(), dates.category(), dates.role(), dates.value(),
                new TemporalEvidence(dateClocks, Optional.empty(), Optional.empty()), dates.provenance(),
                dates.quality(), dates.coverage());
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), dateOnly).outcome());
        assertEquals(Reason.INSUFFICIENT_PRECISION,
                fixture.journal.asOf(fixture.policy(), fixture.query(dateOnly, fixture.advance()))
                        .decision().orElseThrow().temporal().orElseThrow().reason());
    }

    @Test
    void migrationChecksumMismatchFailsBeforeApplicationServiceIsCreated() throws Exception {
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var statement = owner.createStatement()) {
            assertEquals(1, statement.executeUpdate("""
                    UPDATE gmie_fixture.flyway_schema_history SET checksum=checksum # 1 WHERE version='1'
                    """));
            try {
                assertThrows(FixtureDatabase.StorageUnavailable.class, () -> FixtureDatabase.activate(configuration));
            } finally {
                assertEquals(1, statement.executeUpdate("""
                        UPDATE gmie_fixture.flyway_schema_history SET checksum=checksum # 1 WHERE version='1'
                        """));
            }
        }
        assertNotNull(FixtureDatabase.activate(configuration));
    }

    @Test
    void malformedDelayedStaleAndUnsupportedReadingsPreserveDistinctQualityWithoutValues() throws Exception {
        var fixture = new Fixture("quality");
        var value = fixture.original("malformed");
        for (var expected : Map.of(Observation.Coverage.STALE, Observation.Finding.STALE,
                Observation.Coverage.NO_OBSERVATION_RECEIVED, Observation.Finding.MISSING,
                Observation.Coverage.DATASET_UNSUPPORTED, Observation.Finding.UNSUPPORTED,
                Observation.Coverage.DELAYED, Observation.Finding.PARTIAL).entrySet()) {
            var noValue = new Observation(value.claim(), value.category(), value.role(), Optional.empty(), value.temporal(),
                    value.provenance(), value.quality(), expected.getKey());
            var result = fixture.journal.append(fixture.policy(), noValue);
            assertEquals(INVALID, result.outcome());
            assertEquals(expected.getKey(), result.coverage().orElseThrow());
            assertTrue(result.quality().orElseThrow().findings().containsAll(
                    Set.of(expected.getValue(), Observation.Finding.MISSING_VALUE)));
        }
        assertEquals(0, fixture.countEvidence());
        assertEquals(4, scalar("SELECT count(*) FROM gmie_fixture.anonymous_disposition WHERE outcome='INVALID'"));
    }

    @Test
    void incompatibleCategoriesForOneNativeIdentityBecomeVisibleConflictOnlyLater() {
        var fixture = new Fixture("shape-conflict");
        var economic = fixture.original("fixture-subject");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), economic).outcome());
        var before = fixture.advance();
        var altered = new Observation(economic.claim(), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference("invented-reference")), economic.temporal(),
                economic.provenance(), economic.quality(), economic.coverage());
        assertEquals(CONFLICT, fixture.journal.append(fixture.policy(fixture.clock, null, Category.PUBLICATION), altered).outcome());
        assertEquals(economic, fixture.journal.asOf(fixture.policy(), fixture.query(economic, before)).observation().orElseThrow());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD, fixture.journal.asOf(fixture.policy(),
                fixture.query(economic, fixture.advance())).status());
    }


    @Test
    void reviewP101PersistsEarliestIndependentRetentionDeadline() throws Exception {
        var fixture = new Fixture("review-retention");
        var end = fixture.clock.instant().plusSeconds(120);
        var policy = reviewPolicy(fixture, Category.ECONOMIC, end, null);
        var original = fixture.original("independent-deadlines");
        var checkpoint = fixture.checkpoint("stream", new Ordered(0));
        assertTrue(fixture.journal.openCheckpoint(policy, checkpoint));
        assertEquals(QUALIFIED, fixture.journal.append(policy, original).outcome());
        var expected = FixtureDatabase.epochNanos(end);
        assertAll(
                () -> assertEquals(0, expected.compareTo(reviewDeadline("evidence", fixture.dataset.name()))),
                () -> assertEquals(0, expected.compareTo(reviewDeadline("checkpoint", fixture.dataset.name()))));
        // Hand these short-lived rows to the existing after-test purge before another test can count them.
        reviewExpire("evidence", fixture.dataset.name(), "0");
        reviewExpire("checkpoint", fixture.dataset.name(), "0");
    }

    @Test
    void reviewP102PurgedWithdrawalCannotBeUndoneByOldDelivery() throws Exception {
        var fixture = new Fixture("review-resurrection");
        var original = fixture.original("withdrawn-subject");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        fixture.advance();
        var withdrawal = fixture.revision(original, "withdrawal", Observation.Change.WITHDRAWAL,
                original.claim().revision());
        assertEquals(WITHDRAWAL, fixture.journal.append(fixture.policy(), withdrawal).outcome());
        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertEquals(2, fixture.journal.purgeExpired(256));
        assertEquals(0, fixture.countEvidence());
        var retry = fixture.journal.append(fixture.policy(), original);
        var eligibility = fixture.journal.asOf(fixture.policy(), fixture.query(original, fixture.advance()));
        assertAll(
                () -> assertFalse(retry.resolved(), () -> "expired delivery returned " + retry.outcome()),
                () -> assertNotEquals(FixtureJournal.QueryStatus.ELIGIBLE, eligibility.status()),
                () -> assertEquals(0, fixture.countEvidence()));
    }

    @Test
    void reviewP103ExpiryUsesDatabaseTimeAcrossJournalCheckpointAndOutbox() throws Exception {
        var fixture = new Fixture("review-clock");
        var original = fixture.original("expired-without-purge");
        var checkpoint = fixture.checkpoint("stream", new Ordered(0));
        assertTrue(fixture.journal.openCheckpoint(fixture.policy(), checkpoint));
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var later = fixture.advance();
        var query = fixture.query(original, later);
        var ticket = fixture.journal.outbox().prepare(fixture.policy(), query, UUID.randomUUID()).orElseThrow();
        // The deadline is past PostgreSQL's wall clock and ahead of the deliberately slow application clock.
        reviewExpire("evidence", fixture.dataset.name(), "trunc(extract(epoch FROM clock_timestamp())*1000000000)-2000000000");
        reviewExpire("checkpoint", fixture.dataset.name(), "trunc(extract(epoch FROM clock_timestamp())*1000000000)-2000000000");
        fixture.clock.move(later.minusSeconds(25));
        var policy = reviewPolicy(fixture, Category.ECONOMIC, later.plusSeconds(300), Clock.fixed(later, ZoneOffset.UTC));
        assertEquals(1, fixture.countEvidence());
        assertAll(
                () -> assertNotEquals(FixtureJournal.QueryStatus.ELIGIBLE, fixture.journal.asOf(policy, query).status()),
                () -> assertTrue(fixture.journal.checkpoint(policy, "stream").isEmpty()),
                () -> assertTrue(fixture.journal.outbox().load(policy, ticket.publicationId(), ticket.owner()).isEmpty()),
                () -> assertTrue(fixture.journal.outbox().recordFailure(policy, ticket, FixtureOutbox.Failure.PERMANENT,
                        Duration.ofSeconds(1)).isEmpty()),
                () -> assertTrue(fixture.journal.outbox().prepare(policy, query, ticket.owner()).isEmpty()));
    }

    @Test
    void reviewP104DatabaseVisibleConflictAfterCausalCutDoesNotRewriteHistory() throws Exception {
        var fixture = new Fixture("review-causal-conflict");
        var original = fixture.original("shared-native-identity");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        fixture.advance();
        var category = Category.PUBLICATION;
        var altered = fixture.withPosition(new Observation(original.claim(), category, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference("invented-restricted-reference")), original.temporal(),
                original.provenance(), original.quality(), original.coverage()), 11);
        assertEquals(CONFLICT, fixture.journal.append(fixture.policy(fixture.clock, null, category), altered).outcome());
        var decision = fixture.advance();
        var cutoff = new AsOf(original.claim().revision().logicalId(), new Cut(decision, decision, Mode.SYNTHETIC,
                Use.KNOWN_CONTEXT, Optional.of(new Position("synthetic-order", 10))));
        assertEquals(2, fixture.countEvidence());
        assertEquals(FixtureJournal.QueryStatus.ELIGIBLE, fixture.journal.asOf(fixture.policy(), cutoff).status());
    }

    private static Policy reviewPolicy(Fixture fixture, Category category, Instant historicalEnd, Clock authClock) {
        return reviewPolicy(fixture, category, historicalEnd, authClock, RETENTION, fixture.created.plusSeconds(3600));
    }

    private static Policy reviewPolicy(Fixture fixture, Category category, Instant historicalEnd, Clock authClock,
            Duration historicalWindow, Instant publicationEnd) {
        var clock = authClock == null ? fixture.clock : authClock;
        var base = fixture.policy(clock, null, category);
        var grants = new ArrayList<Entitlement.Grant>();
        for (var scope : List.of(base.scope(Operation.AUTO_ACQUIRE, Destination.IN_MEMORY),
                base.scope(Operation.FINGERPRINT, Destination.IN_MEMORY),
                base.scope(Operation.RESEARCH, Destination.IN_MEMORY),
                base.scope(Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE),
                base.scope(Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE),
                base.scope(Operation.RESEARCH, Destination.FIXTURE_STORAGE),
                base.scope(Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE))) {
            var historical = scope.operation() == Operation.HISTORICAL_RETENTION;
            var retention = scope.operation().boundary() == Entitlement.Boundary.OBSERVATION_RETENTION;
            grants.add(new Entitlement.Grant("review-" + scope.operation() + "-" + scope.destination(), 1, scope,
                    retention ? Entitlement.Effect.CONDITIONAL : Entitlement.Effect.ALLOW,
                    fixture.created.minusSeconds(600), fixture.created.minusSeconds(600),
                    historical ? historicalEnd : scope.operation() == Operation.INTERNAL_PUBLISH
                            ? publicationEnd : fixture.created.plusSeconds(3600), TRUST,
                    retention ? List.of(new Entitlement.MaximumRetention(historical ? historicalWindow : RETENTION)) : List.of()));
        }
        return new Policy(base.dataset(), category, new Entitlement(clock, Set.of(TRUST), grants), base.temporalPolicies());
    }


    @Test
    void r1ShortConditionsAndPublicationDeadlineNeverExtendOnRetry() throws Exception {
        var fixture = new Fixture("review-bounded-grants");
        var cutoff = fixture.clock.instant().plusSeconds(60);
        var rights = reviewPolicy(fixture, Category.ECONOMIC, cutoff.plusSeconds(600), null, Duration.ofMinutes(2), cutoff);
        var value = fixture.original("grant-subject");
        assertEquals(QUALIFIED, fixture.journal.append(rights, value).outcome());
        var stored = reviewDeadline("evidence", fixture.dataset.name());
        assertTrue(stored.compareTo(FixtureDatabase.epochNanos(cutoff.plusSeconds(75))) < 0);
        assertEquals(1, scalar("SELECT count(*) FROM gmie_fixture.evidence WHERE dataset='review-bounded-grants' "
                + "AND retention_evidence->'scope'->>'operation'='NORMALIZED_RETENTION' "
                + "AND historical_retention_evidence->'scope'->>'operation'='HISTORICAL_RETENTION'"));
        var query = fixture.query(value, fixture.advance());
        var ticket = fixture.journal.outbox().prepare(rights, query, UUID.randomUUID()).orElseThrow();
        assertEquals(1, scalar("SELECT count(*) FROM gmie_fixture.eligible_output WHERE publication_id='"
                + ticket.publicationId() + "' AND expires_ns=" + FixtureDatabase.epochNanos(cutoff).toPlainString()));
        assertEquals(DUPLICATE, fixture.journal.append(fixture.policy(), value).outcome());
        assertEquals(stored, reviewDeadline("evidence", fixture.dataset.name()));
        fixture.clock.move(cutoff.plusSeconds(1));
        assertTrue(fixture.journal.outbox().load(rights, ticket.publicationId(), ticket.owner()).isEmpty());
        assertTrue(fixture.journal.outbox().prepare(fixture.policy(), query, ticket.owner()).isPresent());
        assertEquals(1, scalar("SELECT count(*) FROM gmie_fixture.eligible_output WHERE publication_id='"
                + ticket.publicationId() + "' AND expires_ns=" + FixtureDatabase.epochNanos(cutoff).toPlainString()));
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var expire = owner.prepareStatement("UPDATE gmie_fixture.eligible_output SET expires_ns=0 WHERE publication_id=?")) {
            expire.setString(1, ticket.publicationId());
            assertEquals(1, expire.executeUpdate());
        }
        assertEquals(0, fixture.journal.purgeExpired(256));
        assertEquals(0, fixture.countOutputs());
        assertTrue(fixture.journal.outbox().prepare(fixture.policy(), query, ticket.owner()).isEmpty());
        assertEquals(1, fixture.countEvidence());
        fixture.clock.move(cutoff.plusSeconds(601));
        assertFalse(fixture.journal.append(rights, value).resolved());
        assertEquals(stored, reviewDeadline("evidence", fixture.dataset.name()));
        reviewExpire("evidence", fixture.dataset.name(), "0");
    }

    @Test
    void r1CleanupRejectsRestampedRetryAndAdmitsFreshAcquisitionInSameDataset() throws Exception {
        var fixture = new Fixture("review-replay-floor");
        var original = fixture.original("retired");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        reviewExpire("evidence", fixture.dataset.name(), "0");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var cleanup = executor.submit(() -> fixture.journal.purgeExpired(256));
            var retry = executor.submit(() -> fixture.journal.append(fixture.policy(), original).outcome());
            assertEquals(1, cleanup.get(15, TimeUnit.SECONDS));
            assertEquals(WITHHELD, retry.get(15, TimeUnit.SECONDS));
        }
        fixture.advance();
        fixture.advance();
        var oldClocks = new EnumMap<Field, Stamp>(Field.class);
        oldClocks.putAll(original.temporal().clocks());
        oldClocks.put(Field.RECEIPT, Stamp.exact(fixture.clock.instant(), Origin.SYNTHETIC, "invented-redelivery"));
        var restamped = new Observation(original.claim(), original.category(), original.role(), original.value(),
                new TemporalEvidence(oldClocks, Optional.empty(), Optional.empty()), original.provenance(),
                original.quality(), original.coverage());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(WITHHELD, restarted.append(fixture.policy(), restamped).outcome());
        var fresh = fixture.original("new-acquisition");
        assertEquals(QUALIFIED, restarted.append(fixture.policy(), fresh).outcome());
        assertEquals(fresh, restarted.asOf(fixture.policy(), fixture.query(fresh, fixture.advance())).observation().orElseThrow());
        assertEquals(1, fixture.countEvidence());
        assertEquals(3, scalar("SELECT count(*) FROM information_schema.columns WHERE table_schema='gmie_fixture' "
                + "AND table_name='replay_floor' AND column_name IN ('provider','dataset','floor_ns')"));
    }

    @Test
    void r1FastAppClockCannotExpireLiveStorageAndDatabaseExpiryClosesDependencies() throws Exception {
        var fixture = new Fixture("review-fast-clock");
        var original = fixture.original("live-subject");
        var start = fixture.checkpoint("part", new Ordered(0));
        var auth = Clock.fixed(fixture.clock.instant().plusSeconds(100), ZoneOffset.UTC);
        var policy = reviewPolicy(fixture, Category.ECONOMIC, fixture.clock.instant().plusSeconds(1200), auth);
        assertTrue(fixture.journal.openCheckpoint(policy, start));
        assertEquals(ADVANCED, fixture.journal.appendBatch(policy, new Batch(start, new Ordered(1),
                List.of(new Delivery(original, Optional.of(new Ordered(1)))))).progress());
        var cut = fixture.query(original, fixture.advance());
        var ticket = fixture.journal.outbox().prepare(policy, cut, UUID.randomUUID()).orElseThrow();

        fixture.clock.move(fixture.clock.instant().plusSeconds(1200));
        assertTrue(fixture.journal.checkpoint(policy, "part").isPresent());
        assertEquals(original, fixture.journal.asOf(policy, cut).observation().orElseThrow());
        assertTrue(fixture.journal.outbox().load(policy, ticket.publicationId(), ticket.owner()).isPresent());
        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertTrue(fixture.journal.checkpoint(policy, "part").isEmpty());
        var expected = new Checkpoint("part", start.generation(), 1, new Ordered(1));
        var second = new Batch(expected, new Ordered(2), List.of(new Delivery(original, Optional.of(new Ordered(2)))));
        assertEquals(STALE_WRITER, fixture.journal.appendBatch(policy, second).progress());
        assertTrue(fixture.journal.outbox().confirmFixtureAttempt(policy, ticket).isEmpty());
        assertEquals(1, fixture.journal.purgeExpired(256));
        assertEquals(0, scalar("SELECT count(*) FROM gmie_fixture.checkpoint WHERE dataset='review-fast-clock'"));
        assertFalse(fixture.journal.openCheckpoint(policy, start));
        assertFalse(fixture.journal.openCheckpoint(policy,
                fixture.checkpoint("part", new Poll(cut.cut().decisionAt().minusSeconds(20)))));
        var watermark = FixtureRetention.instant(BigDecimal.valueOf(scalar("SELECT gmie_fixture.fixture_now_ns()")));
        assertTrue(fixture.journal.openCheckpoint(policy, fixture.checkpoint("part", new Poll(watermark))));
    }

    @Test
    void r1RecoverySkipsExpiredUnwitnessedRowsAndAuthorizationLossRollsBack() throws Exception {
        var fixture = new Fixture("review-commit");
        var initial = fixture.clock.instant();
        var auth = new MutableClock(initial);
        var cutoff = initial.plusSeconds(120);
        var rights = reviewPolicy(fixture, Category.ECONOMIC, cutoff, auth);
        var observation = fixture.original("commit-boundary");
        var loss = new FixtureJournal(session, fixture.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.AFTER_JOURNAL) {
                auth.move(cutoff.plusSeconds(1));
            }
        });
        assertThrows(FixtureDatabase.StorageUnavailable.class, () -> loss.append(rights, observation));
        assertEquals(0, fixture.countEvidence());
        auth.move(initial);
        var interrupted = fixture.withFault(FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
        assertThrows(InjectedFailure.class, () -> interrupted.append(rights, observation));
        assertEquals(1, fixture.countEvidence());
        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertEquals(0, fixture.journal.recoverVisibility(rights));
        assertEquals(0, scalar("SELECT count(*) FROM gmie_fixture.visibility JOIN gmie_fixture.evidence USING(evidence_id) "
                + "WHERE dataset='review-commit'"));
    }

    @Test
    void r1DeferredDatabaseGuardChecksActualExpiryEvenWithoutAppValidation() throws Exception {
        var fixture = new Fixture("review-deferred");
        var original = fixture.original("commit-deadline");
        assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
        var ticket = fixture.journal.outbox().prepare(fixture.policy(), fixture.query(original, fixture.advance()),
                UUID.randomUUID()).orElseThrow();
        reviewExpire("evidence", fixture.dataset.name(), "0");
        try (var connection = database();
             var update = connection.prepareStatement("UPDATE gmie_fixture.outbox SET version=version+1 WHERE publication_id=?")) {
            connection.setSchema("gmie_fixture");
            connection.setAutoCommit(false);
            update.setString(1, ticket.publicationId());
            assertEquals(1, update.executeUpdate());
            var failure = assertThrows(SQLException.class, connection::commit);
            assertEquals("23514", failure.getSQLState());
            connection.rollback();
        }
        assertEquals(1, scalar("SELECT count(*) FROM gmie_fixture.outbox WHERE publication_id='"
                + ticket.publicationId() + "' AND version=0"));
    }

    @Test
    void r1CrossCategoryCutoffMatrixAndMetadataAuthorizationSurviveRestart() {
        var fixture = new Fixture("review-cross-matrix");
        var cutoffTime = fixture.clock.instant().plusSeconds(60);
        for (int i = 0; i < 7; i++) {
            var original = fixture.original("matrix-" + i);
            assertEquals(QUALIFIED, fixture.journal.append(fixture.policy(), original).outcome());
            boolean earlier = i == 0;
            boolean later = i == 1;
            var time = earlier ? cutoffTime.minusSeconds(1) : later ? cutoffTime.plusSeconds(1) : cutoffTime;
            var position = switch (i) {
                case 0, 2 -> Optional.of(new Position("review-stream", 9));
                case 3, 5, 6 -> Optional.of(new Position("review-stream", 11));
                case 4 -> Optional.of(new Position("other-stream", 11));
                default -> Optional.<Position>empty();
            };
            var clocks = new EnumMap<Field, Stamp>(Field.class);
            original.temporal().clocks().keySet().forEach(field -> clocks.put(field,
                    Stamp.exact(time, Origin.SYNTHETIC, "invented-private-clock-ref", position)));
            if (i == 5) {
                clocks.remove(Field.RECEIPT);
            }
            var conflict = new Observation(original.claim(), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference("fixture-private-content")),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()), original.provenance(),
                    original.quality(), original.coverage());
            var other = fixture.policy(fixture.clock, i == 6 ? Operation.RESEARCH : null, Category.PUBLICATION);
            assertEquals(CONFLICT, fixture.journal.append(other, conflict).outcome());
        }
        fixture.clock.move(cutoffTime.plusSeconds(5));
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        for (int i = 0; i < 7; i++) {
            var reference = fixture.ref("matrix-" + i, "original");
            var cut = new AsOf(reference.logicalId(), new Cut(cutoffTime, cutoffTime, Mode.SYNTHETIC,
                    Use.KNOWN_CONTEXT, Optional.of(new Position("review-stream", 10))));
            var expected = i == 1 || i == 3 ? FixtureJournal.QueryStatus.ELIGIBLE : FixtureJournal.QueryStatus.WITHHELD;
            assertEquals(expected, fixture.journal.asOf(fixture.policy(), cut).status(), "before restart case " + i);
            assertEquals(expected, restarted.asOf(fixture.policy(), cut).status(), "after restart case " + i);
            if (expected == FixtureJournal.QueryStatus.ELIGIBLE) {
                assertInstanceOf(Observation.EconomicValue.class, restarted.asOf(fixture.policy(), cut)
                        .observation().orElseThrow().value().orElseThrow());
            }
        }
    }


    private static BigDecimal reviewDeadline(String table, String dataset) throws SQLException {
        try (var connection = database();
             var query = connection.prepareStatement("SELECT expires_ns FROM gmie_fixture." + table + " WHERE dataset=?")) {
            query.setString(1, dataset);
            try (var row = query.executeQuery()) {
                assertTrue(row.next());
                return row.getBigDecimal(1);
            }
        }
    }

    private static void reviewExpire(String table, String dataset, String deadlineExpression) throws SQLException {
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var statement = owner.prepareStatement("UPDATE gmie_fixture." + table + " SET expires_ns="
                     + deadlineExpression + " WHERE dataset=?")) {
            statement.setString(1, dataset);
            assertTrue(statement.executeUpdate() > 0);
        }
    }


    @Test
    void syntheticIndianReleaseFactsRoundTripThroughTheReviewedJournal() {
        var cpiFixture = new Fixture("offline-india-cpi");
        var cpiPolicy = offlineMappingPolicy(cpiFixture, MospiCpiOfflineMapper.SCHEMA);
        var cpi = new MospiCpiOfflineMapper(cpiPolicy.dataset(), Set.of(2024));
        var period = java.time.YearMonth.of(2025, 1);
        var firstEdition = new OfflineEconomicRelease.Edition("fixture-first", Observation.Change.ORIGINAL, Optional.empty());
        var initial = cpi.map(new MospiCpiOfflineMapper.ExtractedRelease(
                offlinePublication(cpiFixture, cpiPolicy, "fixture-cpi-first"),
                new MospiCpiOfflineMapper.ExtractedRow(period, MospiCpiOfflineMapper.Population.COMBINED, 2024,
                        MospiCpiOfflineMapper.Stage.PROVISIONAL, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, firstEdition,
                        Optional.of(new OfflineEconomicRelease.DecimalField("107.1300", Observation.Unit.INDEX_POINTS)),
                        Optional.empty()), Optional.empty())).observations().getFirst();
        assertEquals(QUALIFIED, cpiFixture.journal.append(cpiPolicy, initial).outcome());
        assertEquals(DUPLICATE, cpiFixture.journal.append(cpiPolicy, initial).outcome());
        var earlier = cpiFixture.advance();

        var finalEdition = new OfflineEconomicRelease.Edition("fixture-second", Observation.Change.REVISION,
                Optional.of("fixture-first"));
        var revised = cpi.map(new MospiCpiOfflineMapper.ExtractedRelease(
                offlinePublication(cpiFixture, cpiPolicy, "fixture-cpi-final"),
                new MospiCpiOfflineMapper.ExtractedRow(period, MospiCpiOfflineMapper.Population.COMBINED, 2024,
                        MospiCpiOfflineMapper.Stage.FINAL, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, finalEdition,
                        Optional.of(new OfflineEconomicRelease.DecimalField("107.2300", Observation.Unit.INDEX_POINTS)),
                        Optional.empty()), Optional.empty())).observations().getFirst();
        assertEquals(CORRECTION, cpiFixture.journal.append(cpiPolicy, revised).outcome());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), cpiFixture.clock);
        assertEquals(initial, restarted.asOf(cpiPolicy, cpiFixture.query(initial, earlier)).observation().orElseThrow());
        assertEquals(revised, restarted.asOf(cpiPolicy, cpiFixture.query(initial, cpiFixture.advance())).observation().orElseThrow());

        var mpcFixture = new Fixture("offline-india-mpc");
        var mpcPolicy = offlineMappingPolicy(mpcFixture, RbiMpcOfflineMapper.SCHEMA);
        var mpc = new RbiMpcOfflineMapper(mpcPolicy.dataset());
        var release = offlinePublication(mpcFixture, mpcPolicy, "fixture-mpc-first");
        var repo = mpc.map(new RbiMpcOfflineMapper.ExtractedDecision(release, firstEdition,
                RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION, "fixture-mpc-rate", RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO,
                release.displayedDate(), Optional.empty(),
                new OfflineEconomicRelease.DecimalField("4.125", Observation.Unit.PERCENT), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty())).observations().getFirst();
        assertEquals(INVALID, mpcFixture.journal.append(mpcPolicy, initial).outcome());
        assertEquals(QUALIFIED, mpcFixture.journal.append(mpcPolicy, repo).outcome());
        assertEquals(repo, mpcFixture.journal.asOf(mpcPolicy, mpcFixture.query(repo, mpcFixture.advance())).observation().orElseThrow());
    }

    private static Policy offlineMappingPolicy(Fixture fixture, String schema) {
        var base = fixture.policy();
        var source = base.dataset();
        var configured = new Dataset(source.id(), source.route(), source.capabilities(), source.categories(),
                source.qualification(), schema, source.entitlementReference());
        return new Policy(configured, base.category(), base.rights(), base.temporalPolicies());
    }

    private static OfflineEconomicRelease.Publication offlinePublication(Fixture fixture, Policy policy, String document) {
        var at = fixture.clock.instant();
        return new OfflineEconomicRelease.Publication(policy.dataset().id(), policy.dataset().definitionVersion(),
                document, document, LocalDate.ofInstant(at, ZoneOffset.ofHoursMinutes(5, 30)), Optional.empty(),
                Optional.empty(), Optional.of(Stamp.exact(at.minusSeconds(1), Origin.SYNTHETIC, "invented-publication-clock")),
                Optional.of(at), Optional.of(at));
    }

    @Test
    void syntheticGlobalCandleAndCorrectionRoundTripWithDistinctClocks() {
        var fixture = new Fixture("offline-global-market-v2");
        var base = fixture.policy(fixture.clock, null, Category.MARKET);
        var source = base.dataset();
        var dataset = new Dataset(source.id(), source.route(), source.capabilities(), source.categories(),
                source.qualification(), GlobalMarketOfflineMapper.SCHEMA, source.entitlementReference());
        var policy = new Policy(dataset, Category.MARKET, base.rights(),
                Map.of(Observation.Role.CURRENT_MARKET, new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(5)))));
        var time = fixture.clock.instant();
        var date = LocalDate.ofInstant(time, ZoneOffset.UTC);
        var instrument = new GlobalMarketOfflineMapper.Instrument("fixture-world-index-v1", "fixture-global-venue",
                "fixture-calendar-v1", GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS,
                Optional.empty(), "fixture-index-definition");
        var session = new GlobalSession("fixture-window", instrument.venue(), instrument.calendarVersion(),
                ZoneOffset.UTC, date, GlobalSession.Segment.REGULAR,
                Optional.of(new TemporalEvidence.Window(time.minusSeconds(120), time.plusSeconds(120))));
        var mapper = new GlobalMarketOfflineMapper(dataset, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
        var interval = new GlobalMarketOfflineMapper.Candle(time.minusSeconds(64), time.minusSeconds(4));
        var candleEnd = Stamp.exact(interval.end(), Origin.SYNTHETIC, "fixture-bar-close");
        var original = syntheticCandle(mapper, policy, instrument, session, interval,
                new GlobalMarketOfflineMapper.Edition("fixture-original", Observation.Change.ORIGINAL, Optional.empty()),
                new BigDecimal("1024.0700"), new GlobalMarketClocks(Optional.of(candleEnd), Optional.empty(),
                        Optional.of(Stamp.exact(time.minusSeconds(3), Origin.SYNTHETIC, "fixture-update")),
                        Optional.of(Stamp.exact(time.minusSeconds(2), Origin.SYNTHETIC, "fixture-response")),
                        Stamp.exact(time.minusSeconds(1), Origin.SYNTHETIC, "fixture-receipt"),
                        Stamp.exact(time, Origin.SYNTHETIC, "fixture-first-known"),
                        Stamp.exact(time, Origin.SYNTHETIC, "fixture-qualified")));
        assertEquals(QUALIFIED, fixture.journal.append(policy, original).outcome());
        assertEquals(DUPLICATE, fixture.journal.append(policy, original).outcome());
        var originalCut = fixture.advance();
        var revisionAt = fixture.advance();
        var revision = syntheticCandle(mapper, policy, instrument, session, interval,
                new GlobalMarketOfflineMapper.Edition("fixture-correction", Observation.Change.CORRECTION, Optional.of("fixture-original")),
                new BigDecimal("1024.1700"), new GlobalMarketClocks(Optional.of(candleEnd),
                        Optional.of(Stamp.exact(revisionAt.minusSeconds(2), Origin.SYNTHETIC, "fixture-revision")),
                        Optional.of(Stamp.exact(revisionAt.minusSeconds(2), Origin.SYNTHETIC, "fixture-update")),
                        Optional.of(Stamp.exact(revisionAt.minusSeconds(1), Origin.SYNTHETIC, "fixture-response")),
                        Stamp.exact(revisionAt, Origin.SYNTHETIC, "fixture-receipt"),
                        Stamp.exact(revisionAt, Origin.SYNTHETIC, "fixture-first-known"),
                        Stamp.exact(revisionAt, Origin.SYNTHETIC, "fixture-qualified")));
        assertEquals(CORRECTION, fixture.journal.append(policy, revision).outcome());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(original, restarted.asOf(policy, fixture.query(original, originalCut)).observation().orElseThrow());
        assertEquals(revision, restarted.asOf(policy, fixture.query(original, fixture.advance())).observation().orElseThrow());
    }

    @Test
    void postCloseNativeCandleRestartsWithOneLineageAndPreservesRetentionFloor() throws Exception {
        var fixture = new Fixture("native-cross-session-v2");
        var start = fixture.clock.instant();
        var facts = crossSessionCandles(fixture, start);
        var policy = facts.policy();
        var original = facts.original();
        var correction = facts.correction();
        assertEquals(original.claim().revision(), correction.claim().predecessor().orElseThrow());
        assertEquals(original.temporal().clocks().get(Field.CANDLE_START), correction.temporal().clocks().get(Field.CANDLE_START));
        assertEquals(original.temporal().clocks().get(Field.CANDLE_END), correction.temporal().clocks().get(Field.CANDLE_END));
        assertEquals(QUALIFIED, fixture.journal.append(policy, original).outcome());
        var current = fixture.query(original, fixture.advance());
        assertEquals(original, fixture.journal.asOf(policy, current).observation().orElseThrow());
        fixture.clock.move(start.plusSeconds(11));
        assertEquals(CORRECTION, fixture.journal.append(policy, correction).outcome());
        assertEquals(DUPLICATE, fixture.journal.append(policy, MarketContext.view(original, Observation.Role.OVERNIGHT)).outcome());
        assertEquals(2, fixture.countEvidence());
        var later = fixture.query(original, fixture.advance());
        var beforeCorrection = fixture.query(original, start.plusSeconds(11).minusNanos(1));
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(original, restarted.asOf(policy, current).observation().orElseThrow());
        assertEquals(original.claim().revision(), restarted.asOf(policy, beforeCorrection, Observation.Role.HISTORICAL_RESEARCH)
                .observation().orElseThrow().claim().revision());
        var overnight = restarted.asOf(policy, later, Observation.Role.OVERNIGHT).observation().orElseThrow();
        assertEquals(correction, overnight);
        var rightsWithoutOvernight = fixture.policy(fixture.clock, null, Category.MARKET, Observation.Role.OVERNIGHT).rights();
        var restricted = new Policy(policy.dataset(), Category.MARKET, rightsWithoutOvernight, policy.temporalPolicies());
        assertEquals(Eligibility.Reason.ENTITLEMENT_DENIED, restarted.asOf(restricted, later, Observation.Role.OVERNIGHT)
                .decision().orElseThrow().reason());
        assertEquals(correction.claim().revision(), restarted.asOf(policy, later, Observation.Role.HISTORICAL_RESEARCH)
                .observation().orElseThrow().claim().revision());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD, restarted.asOf(policy, later, Observation.Role.CURRENT_MARKET).status());
        assertTrue(restarted.outbox().prepare(policy, later, UUID.randomUUID()).isEmpty());
        assertEquals(0, fixture.countOutputs());

        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertEquals(FixtureJournal.QueryStatus.WITHHELD, restarted.asOf(policy, later, Observation.Role.OVERNIGHT).status());
        assertEquals(2, restarted.purgeExpired(256));
        assertEquals(0, fixture.countEvidence());
        assertEquals(WITHHELD, restarted.append(policy, MarketContext.view(original, Observation.Role.OVERNIGHT)).outcome());
        assertEquals(WITHHELD, restarted.append(policy, correction).outcome());
    }

    @Test
    void outOfOrderCrossSessionCorrectionWaitsForItsDurableNativeParent() {
        var fixture = new Fixture("native-out-of-order-v2");
        var start = fixture.clock.instant();
        var facts = crossSessionCandles(fixture, start);
        fixture.clock.move(start.plusSeconds(11));
        var first = fixture.journal.append(facts.policy(), facts.correction());
        assertEquals(WITHHELD, first.outcome());
        assertEquals(RevisionRules.Status.MISSING_PREDECESSOR, first.revision().orElseThrow());
        var unresolved = fixture.query(facts.original(), fixture.advance());
        assertEquals(FixtureJournal.QueryStatus.WITHHELD,
                fixture.journal.asOf(facts.policy(), unresolved, Observation.Role.OVERNIGHT).status());
        fixture.advance();
        assertEquals(QUALIFIED, fixture.journal.append(facts.policy(), facts.original()).outcome());
        var afterParent = fixture.query(facts.original(), fixture.advance());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(FixtureJournal.QueryStatus.WITHHELD, restarted.asOf(facts.policy(), unresolved, Observation.Role.OVERNIGHT).status());
        assertEquals(facts.correction(), restarted.asOf(facts.policy(), afterParent, Observation.Role.OVERNIGHT).observation().orElseThrow());
    }

    @Test
    void legacyGlobalJournalRowsRetainTheirExactRoleScopedIdentityAndReadContract() {
        var fixture = new Fixture("legacy-global");
        var nativeFixture = new Fixture("isolated-native-v2");
        var candidate = crossSessionCandles(nativeFixture, nativeFixture.clock.instant()).original();
        var base = fixture.policy(fixture.clock, null, Category.MARKET);
        var originalMarket = (Observation.MarketValue) candidate.value().orElseThrow();
        var id = originalMarket.instrument();
        var legacyRef = fixture.ref(id.length() + ":" + id + ":CURRENT:fixture-source-bar", "fixture-original");
        var legacySchema = "fixture-global-market-v1";
        var dataset = new Dataset(base.dataset().id(), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT), Set.of(Category.MARKET),
                Qualification.QUALIFIED, legacySchema, base.dataset().entitlementReference());
        var viewPolicy = new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(5)));
        var policy = new Policy(dataset, Category.MARKET, base.rights(), Map.of(Observation.Role.CURRENT_MARKET, viewPolicy));
        var legacy = new Observation(new Observation.Claim(legacyRef, Observation.Change.ORIGINAL, Optional.empty(), "fixture-global-edition"),
                Category.MARKET, Observation.Role.CURRENT_MARKET, candidate.value(), candidate.temporal(),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-window"), legacySchema,
                        "fixture-global-market", Optional.of(legacySchema))), candidate.quality(), candidate.coverage());
        assertEquals(QUALIFIED, fixture.journal.append(policy, legacy).outcome());
        assertEquals(DUPLICATE, fixture.journal.append(policy, legacy).outcome());
        var query = fixture.query(legacy, fixture.advance());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(legacy, restarted.asOf(policy, query).observation().orElseThrow());
        assertTrue(restarted.asOf(policy, query, Observation.Role.OVERNIGHT).observation().isEmpty());
        assertFalse(legacyRef.sameSubject(candidate.claim().revision()));
    }

    @Test
    void offlineTransportToV2ContextPreservesDurableVisibilityAndIndependentRights() throws Exception {
        var fixture = new Fixture("fixture-provider-quote-v2");
        var start = fixture.created;
        var auth = fixture.policy(fixture.clock, null, Category.MARKET);
        var dataset = new Dataset(fixture.dataset, Route.IN_MEMORY, Set.of(Capability.SNAPSHOT), Set.of(Category.MARKET),
                Qualification.QUALIFIED, GlobalMarketOfflineMapper.SCHEMA, auth.dataset().entitlementReference());
        var catalog = new com.zerored.gmie.source.SourceCatalog(
                List.of(new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true)), List.of(dataset));
        var role = Observation.Role.CURRENT_MARKET;
        var policy = new Policy(dataset, Category.MARKET, auth.rights(),
                Map.of(role, new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(2)))));
        var instrument = new GlobalMarketOfflineMapper.Instrument("fixture-global-wire-index", "fixture-wire-venue", "fixture-wire-calendar",
                GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS, Optional.empty(), "fixture-wire-basis");
        var session = new GlobalSession("fixture-wire-session", instrument.venue(), instrument.calendarVersion(), ZoneOffset.UTC,
                LocalDate.ofInstant(start, ZoneOffset.UTC), GlobalSession.Segment.REGULAR, Optional.of(new Window(start, start.plusSeconds(180))));
        var mapper = new GlobalMarketOfflineMapper(dataset, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
        var wireKey = "GLOBAL_INDEX|Invented 42";
        var binding = new FixtureQuoteNormalization.Binding(wireKey, instrument, session, GlobalMarketOfflineMapper.Use.CURRENT);
        var request = ProviderRequest.quotes(List.of(wireKey));
        var plan = new ProviderAcquisition.Plan(dataset.id(), request, Entitlement.Environment.SYNTHETIC);
        var product = request.product();
        var budget = new ProviderAcquisition.Budget(8, Duration.ofSeconds(1));
        var routePolicy = new ProviderAcquisition.RoutePolicy(dataset.id().name(), product.schema(), Set.of(wireKey),
                List.of(budget), Duration.ofMillis(500), null, 8192, 8, 1, Duration.ofMillis(2), Duration.ofSeconds(1), true);
        var settings = new ProviderAcquisition.Settings(null, Map.of(Family.UPSTOX, new ProviderAcquisition.ProviderPolicy(
                List.of(budget), 1, 2, Duration.ofSeconds(3))), Map.of(product, routePolicy));
        var acquisition = new Entitlement.Scope(dataset.id(), Route.IN_MEMORY, "MARKET", Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, dataset.entitlementReference());
        var process = new Entitlement.Scope(dataset.id(), Route.IN_MEMORY, "wire-non-display", Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, Operation.DERIVE, dataset.entitlementReference());
        var baseGrants = List.of(acquisition, process).stream().map(scope -> new Entitlement.Grant(scope.artifactOrField(), 1,
                scope, Entitlement.Effect.ALLOW, start.minusSeconds(1), start.minusSeconds(1), start.plusSeconds(180), TRUST, List.of())).toList();
        var normalizationGrants = new ArrayList<>(baseGrants);
        normalizationGrants.add(new Entitlement.Grant("normalize", 1, acquisition.forOperation(Operation.DERIVE),
                Entitlement.Effect.ALLOW, start.minusSeconds(1), start.minusSeconds(1), start.plusSeconds(180), TRUST, List.of()));
        var body = """
                {"status":"success","data":{"versioned-display-key":{"instrument_token":"%s",
                "last_price":102.50,"last_trade_time":"%d","timestamp":"%s","prev_close_price":95}}}
                """.formatted(wireKey, start.plusSeconds(10).toEpochMilli(), start.plusSeconds(15));
        var responses = new java.util.concurrent.atomic.AtomicInteger();
        var transport = (ProviderAcquisition.Transport) (call, timeout, limit) -> {
            assertEquals(request.uri(), call.uri());
            responses.incrementAndGet();
            return new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(),
                    body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        };
        fixture.clock.move(start.plusSeconds(20));
        try (var withoutDerive = ProviderAcquisition.fixtures(settings, catalog,
                new Entitlement(fixture.clock, Set.of(TRUST), baseGrants), fixture.clock, transport)) {
            var result = FixtureQuoteNormalization.acquire(withoutDerive, plan, mapper, binding);
            assertEquals(ProviderAcquisition.State.COMPLETE, result.diagnostics().state());
            assertTrue(result.normalized().isEmpty());
        }
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog,
                new Entitlement(fixture.clock, Set.of(TRUST), normalizationGrants), fixture.clock, transport)) {
            var result = FixtureQuoteNormalization.acquire(runtime, plan, mapper, binding).normalized().orElseThrow();
            var observation = result.observation();
            var retaining = fixture.policy(fixture.clock, Operation.NORMALIZED_RETENTION, Category.MARKET);
            assertEquals(RETENTION_PROHIBITED, fixture.journal.append(
                    new Policy(dataset, Category.MARKET, retaining.rights(), policy.temporalPolicies()), observation).outcome());
            fixture.clock.move(start.plusSeconds(40));
            assertEquals(QUALIFIED, fixture.journal.append(policy, observation).outcome());
            fixture.clock.move(start.plusSeconds(50));
            var repeated = FixtureQuoteNormalization.acquire(runtime, plan, mapper, binding).normalized().orElseThrow().observation();
            assertEquals(observation.claim().revision(), repeated.claim().revision());
            assertEquals(DUPLICATE, fixture.journal.append(policy, repeated).outcome());
            var calendar = new ContextModel.Calendar("foreign", session.window().orElseThrow(), List.of(session), fixtureCalendarPointer("wire-source"));
            var recipe = new ContextModel.Recipe("wire-quote", role, new ContextModel.Market(result.binding(), "foreign",
                    ContextModel.MarketOrigin.EXTERNAL), List.of(eventPointer(observation)), Optional.empty());
            var cfg = new ContextModel.Policy("wire-context", "domestic", List.of(calendar), List.of(recipe), policy.temporalPolicies());
            var calendars = List.of(fixtureCalendarReader(calendar, start, false));
            var earlier = contextManifest(fixture.journal, policy, cfg, calendars, start.plusSeconds(30));
            assertTrue(earlier.cells().getFirst().evidence().isEmpty());
            var later = contextManifest(fixture.journal, policy, cfg, calendars, start.plusSeconds(45));
            var cell = later.cells().getFirst();
            assertEquals(observation.claim().revision(), cell.evidence().orElseThrow().fact().claim().revision());
            assertEquals(Duration.between(Instant.ofEpochMilli(start.plusSeconds(10).toEpochMilli()), start.plusSeconds(45)),
                    cell.age().orElseThrow().sourceAge());
            assertEquals(Optional.of(start.plusSeconds(40)), cell.evidence().orElseThrow().journalVisibleAt());
            var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
            assertEquals(earlier, contextManifest(reopened, policy, cfg, calendars, start.plusSeconds(30)));
            assertEquals(later, contextManifest(reopened, policy, cfg, calendars, start.plusSeconds(45)));
            assertEquals(1, fixture.countEvidence());
            assertEquals(0, fixture.countOutputs());
            assertTrue(reopened.outbox().prepare(policy, fixture.query(observation, start.plusSeconds(45)), UUID.randomUUID()).isEmpty());
            assertEquals(3, responses.get());
        }
    }

    @Test
    void scheduledOperationalIngestionCommitsQuoteThenReplaysItsNativeContextWithoutDuplicates() throws Exception {
        var wire = new OperationalWire("scheduled");
        var processed = new java.util.concurrent.CompletableFuture<OperationalIngestion.Report>();
        try (var ingestion = wire.ingestion(wire.fixture.journal, wire.quote("101.250"))) {
            var schedule = ingestion.schedule(wire.plan, () -> Optional.of(wire.plan), processed::complete).orElseThrow();
            var result = processed.get(5, TimeUnit.SECONDS);
            schedule.cancel(false);
            assertEquals(OperationalIngestion.Progress.ADVANCED, result.progress());
            var item = result.items().getFirst();
            assertEquals(OperationalIngestion.State.PERSISTED, item.state());
            assertEquals(wire.start.plusSeconds(20), result.commitObservedAt().orElseThrow());
            wire.fixture.clock.move(wire.start.plusSeconds(40));
            var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), wire.fixture.clock);
            var before = wire.context(wire.fixture.journal, item, wire.start.plusSeconds(15));
            var after = wire.context(wire.fixture.journal, item, wire.start.plusSeconds(40));
            assertTrue(before.cells().getFirst().evidence().isEmpty());
            var nativeFact = after.cells().getFirst().evidence().orElseThrow();
            assertEquals(item.edition().orElseThrow(), nativeFact.fact().claim().revision());
            assertEquals(Optional.of(wire.start.plusSeconds(20)), nativeFact.journalVisibleAt());
            assertEquals(0, new BigDecimal("101.250").compareTo(((Observation.MarketValue) nativeFact.fact().value().orElseThrow()).value()));
            assertEquals(Observation.PriceBasis.OBSERVATION, ((Observation.MarketValue) nativeFact.fact().value().orElseThrow()).basis());
            assertEquals(Duration.between(wire.observed, wire.start.plusSeconds(40)),
                    after.cells().getFirst().age().orElseThrow().sourceAge());
            assertEquals(after, wire.context(reopened, item, wire.start.plusSeconds(40)));
            var progress = reopened.checkpoint(wire.policy, wire.bootstrap.partition()).orElseThrow();
            assertEquals(new Poll(wire.observed), progress.cursor());
            assertEquals(1, progress.version());
            assertEquals(1, wire.fixture.countEvidence());
            assertEquals(0, wire.fixture.countOutputs());
            assertTrue(reopened.outbox().prepare(wire.policy,
                    wire.fixture.query(nativeFact.fact(), wire.start.plusSeconds(40)), UUID.randomUUID()).isEmpty());

            var replay = ingestion.acquire(wire.plan);
            assertEquals(OperationalIngestion.State.DUPLICATE, replay.items().getFirst().state());
            assertEquals(OperationalIngestion.Progress.NO_CHANGE, replay.progress());
            assertEquals(progress, reopened.checkpoint(wire.policy, wire.bootstrap.partition()).orElseThrow());
            assertEquals(1, wire.fixture.countEvidence());
        }
    }

    @Test
    void integrationScheduledOverlapStopsBeforeWireWhenDirectIngestionOwnsTheProduct() throws Exception {
        var wire = new OperationalWire("integration-owner");
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var clock = wire.fixture.clock;
        var route = wire.plan.request().product();
        var runtime = operationalRuntime(clock, Map.of(route, wire.policy.dataset()), Map.of(route, Set.of(wire.key)),
                (request, timeout, max) -> {
                    calls.incrementAndGet();
                    entered.countDown();
                    try {
                        if (!release.await(8, TimeUnit.SECONDS)) throw new AssertionError("Unreleased fixture wire");
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(exception);
                    }
                    return wireJson(wire.quote("103"));
                });
        try (var ingestion = new OperationalIngestion(runtime, wire.fixture.journal, Map.of(route, wire.lane));
             var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var direct = executor.submit(() -> ingestion.acquire(wire.plan));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                var report = new java.util.concurrent.CompletableFuture<OperationalIngestion.Report>();
                var task = ingestion.schedule(wire.plan, () -> Optional.of(wire.plan), report::complete).orElseThrow();
                var pause = report.get(5, TimeUnit.SECONDS);
                task.cancel(false);
                assertEquals(OperationalIngestion.State.BACKPRESSURE, pause.items().getFirst().state());
                assertEquals(1, calls.get());
                assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
            } finally {
                release.countDown();
            }
            assertEquals(OperationalIngestion.Progress.ADVANCED, direct.get(8, TimeUnit.SECONDS).progress());
            assertEquals(1, wire.fixture.countEvidence());
        }
    }

    @Test
    void completeResponseForOneQuoteBatchCannotAdvanceTheCohortCheckpoint() throws Exception {
        var wire = new OperationalWire("integration-batch-scope");
        var otherKey = "GLOBAL_INDEX|Invented secondary";
        var instrument = new GlobalMarketOfflineMapper.Instrument("invented-secondary-index", wire.instrument.venue(),
                wire.instrument.calendarVersion(), wire.instrument.basis(), wire.instrument.unit(), wire.instrument.currency(),
                "invented-secondary-authority");
        var mapper = new GlobalMarketOfflineMapper(wire.policy.dataset(), Map.of(wire.instrument.id(), wire.instrument, instrument.id(), instrument),
                Map.of(wire.session.id(), wire.session));
        var mapping = new IngestionMarket(mapper, List.of(
                new FixtureQuoteNormalization.Binding(wire.key, wire.instrument, wire.session, GlobalMarketOfflineMapper.Use.CURRENT),
                new FixtureQuoteNormalization.Binding(otherKey, instrument, wire.session, GlobalMarketOfflineMapper.Use.CURRENT)), List.of());
        var lane = new OperationalIngestion.MarketLane(wire.policy, mapping, Optional.of(wire.bootstrap));
        var route = wire.plan.request().product();
        var runtime = operationalRuntime(wire.fixture.clock, Map.of(route, wire.policy.dataset()), Map.of(route, Set.of(wire.key, otherKey)),
                (request, timeout, max) -> wireJson(request.uri().getQuery().contains(otherKey)
                        ? wire.quote("202").replace(wire.key, otherKey) : wire.quote("103")));
        var second = new ProviderAcquisition.Plan(wire.plan.dataset(), ProviderRequest.quotes(List.of(otherKey)), Entitlement.Environment.SYNTHETIC);
        try (var ingestion = new OperationalIngestion(runtime, wire.fixture.journal, Map.of(route, lane))) {
            for (var request : List.of(wire.plan, second)) {
                var result = ingestion.acquire(request);
                assertEquals(ProviderAcquisition.State.COMPLETE, result.acquisition().orElseThrow().state());
                assertEquals(OperationalIngestion.State.PERSISTED, result.items().getFirst().state());
                assertEquals(OperationalIngestion.Progress.NO_CHANGE, result.progress());
            }
            assertEquals(2, wire.fixture.countEvidence());
            assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
        }
    }

    @Test
    void operationalIngestionRollsBackProgressAndRecoversEvidenceAfterDurableFailures() throws Exception {
        var wire = new OperationalWire("rollback");
        var database = FixtureDatabase.activate(configuration);
        var failed = new FixtureJournal(database, wire.fixture.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.BEFORE_CHECKPOINT) throw new FixtureDatabase.StorageUnavailable("fixture failure", null);
        });
        try (var ingestion = wire.ingestion(failed, wire.quote("99.5"))) {
            var report = ingestion.acquire(wire.plan);
            assertEquals(OperationalIngestion.Progress.PENDING, report.progress());
            assertEquals(OperationalIngestion.State.DURABLE_PENDING, report.items().getFirst().state());
            assertTrue(report.commitObservedAt().isEmpty());
        }
        assertEquals(0, wire.fixture.countEvidence());
        assertEquals(wire.bootstrap, wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).orElseThrow());
        var afterCommit = new FixtureJournal(database, wire.fixture.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY) {
                throw new FixtureDatabase.StorageUnavailable("fixture witness failure", null);
            }
        });
        var reopened = new FixtureJournal(database, wire.fixture.clock);
        try (var ingestion = wire.ingestion(afterCommit, wire.quote("99.5"))) {
            assertEquals(OperationalIngestion.Progress.PENDING, ingestion.acquire(wire.plan).progress());
        }
        assertEquals(1, wire.fixture.countEvidence());
        assertEquals(1, reopened.checkpoint(wire.policy, wire.bootstrap.partition()).orElseThrow().version());
        wire.fixture.clock.move(wire.start.plusSeconds(40));
        try (var ingestion = wire.ingestion(reopened, wire.quote("99.5"))) {
            assertEquals(1, ingestion.recoverVisibility(wire.policy));
            wire.fixture.clock.move(wire.start.plusSeconds(45));
            var completed = ingestion.acquire(wire.plan);
            var selected = completed.items().getFirst();
            assertEquals(OperationalIngestion.State.DUPLICATE, selected.state());
            assertEquals(1, wire.fixture.countEvidence());
            assertTrue(wire.context(reopened, selected, wire.start.plusSeconds(30)).cells().getFirst().evidence().isEmpty());
            assertEquals(Optional.of(wire.start.plusSeconds(40)), wire.context(reopened, selected, wire.start.plusSeconds(45))
                    .cells().getFirst().evidence().orElseThrow().journalVisibleAt());
        }
        var changed = wire.fixture.created.plusSeconds(44);
        wire.fixture.clock.move(changed);
        try (var ingestion = wire.ingestion(reopened, wire.quote("103.5"))) {
            assertEquals(OperationalIngestion.State.CONFLICT, ingestion.acquire(wire.plan).items().getFirst().state());
            assertEquals(1, reopened.checkpoint(wire.policy, wire.bootstrap.partition()).orElseThrow().version());
        }
    }

    @Test
    void cancelledScheduledPayloadCannotCreateDurableEvidenceAndNextIndependentRouteSurvives() throws Exception {
        var wire = new OperationalWire("cancelled");
        var product = wire.plan.request().product();
        var pib = ProviderRequest.Product.PIB_PRESS_FEED;
        var discovery = new Dataset(new DatasetId(PROVIDER, "operational-cancel-rss"), Route.IN_MEMORY, Set.of(Capability.PUBLICATION),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "fixture-wire-rss", "invented-grant");
        var entered = new java.util.concurrent.CountDownLatch(1);
        var hold = new java.util.concurrent.CountDownLatch(1);
        var processed = new java.util.concurrent.CompletableFuture<OperationalIngestion.Report>();
        var quote = wire.quote("106.5");
        var runtime = operationalRuntime(wire.fixture.clock, Map.of(product, wire.policy.dataset(), pib, discovery),
                Map.of(product, Set.of(wire.key)), (request, timeout, maxBytes) -> {
                    if (request.product() == pib) {
                        return new ProviderAcquisition.WireResponse(200, "application/rss+xml", Optional.empty(), """
                                <rss version="2.0"><channel><item><link>https://pib.gov.in/independent-fixture</link></item></channel></rss>
                                """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                    entered.countDown();
                    try {
                        if (!hold.await(5, TimeUnit.SECONDS)) throw new AssertionError("Fixture worker was not cancelled");
                    } catch (InterruptedException consumed) {
                        // Simulate a provider completing after a caller cancellation.
                    }
                    return wireJson(quote);
                });
        try (var ingestion = new OperationalIngestion(runtime, wire.fixture.journal, Map.of(product, wire.lane))) {
            var scheduled = ingestion.schedule(wire.plan, () -> Optional.of(wire.plan), processed::complete).orElseThrow();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(scheduled.cancel(true));
            var rejected = processed.get(5, TimeUnit.SECONDS);
            assertEquals(OperationalIngestion.State.CANCELLED, rejected.items().getFirst().state());
            assertTrue(rejected.commitObservedAt().isEmpty());
            assertEquals(0, wire.fixture.countEvidence());
            assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
            var independent = ingestion.acquire(new ProviderAcquisition.Plan(discovery.id(), ProviderRequest.feed(pib),
                    Entitlement.Environment.SYNTHETIC));
            assertEquals(OperationalIngestion.State.DISCOVERY_ONLY, independent.items().getFirst().state());
        } finally {
            hold.countDown();
        }
    }

    @Test
    void qualifiedMarketHandoffStillWithholdsNormalizedRetentionWhenRightsAreAbsent() throws Exception {
        var wire = new OperationalWire("retention-denied");
        var omitted = wire.fixture.policy(wire.fixture.clock, Operation.NORMALIZED_RETENTION, Category.MARKET);
        var restricted = new Policy(wire.policy.dataset(), wire.policy.category(), omitted.rights(), wire.policy.temporalPolicies());
        var product = wire.plan.request().product();
        var runtime = operationalRuntime(wire.fixture.clock, Map.of(product, restricted.dataset()), Map.of(product, Set.of(wire.key)),
                (request, timeout, maxBytes) -> wireJson(wire.quote("106.70")));
        try (var ingestion = new OperationalIngestion(runtime, wire.fixture.journal, Map.of(product,
                new OperationalIngestion.MarketLane(restricted, wire.lane.mapping(), Optional.of(wire.bootstrap))))) {
            var result = ingestion.acquire(wire.plan);
            assertEquals(ProviderAcquisition.State.COMPLETE, result.acquisition().orElseThrow().state());
            assertEquals(OperationalIngestion.State.TRANSIENT_ONLY, result.items().getFirst().state());
            assertTrue(result.items().getFirst().edition().isEmpty());
            assertTrue(result.commitObservedAt().isEmpty());
            assertEquals(0, wire.fixture.countEvidence());
            assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
        }
    }

    @Test
    void operationalMissingClockAndPartialPayloadDoNotAdvancePollingProgress() throws Exception {
        var wire = new OperationalWire("partial");
        var missing = wire.quote("101.250").replaceAll("\"last_trade_time\":\"[0-9]+\",", "");
        try (var ingestion = wire.ingestion(wire.fixture.journal, missing)) {
            var outcome = ingestion.acquire(wire.plan);
            assertEquals(ProviderAcquisition.State.PARTIAL, outcome.acquisition().orElseThrow().state());
            assertEquals(OperationalIngestion.State.MISSING_CLOCK, outcome.items().getFirst().state());
            assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
            assertEquals(0, wire.fixture.countEvidence());
        }
        var another = "GLOBAL_INDEX|Unreturned 42";
        var partialPlan = new ProviderAcquisition.Plan(wire.policy.dataset().id(), ProviderRequest.quotes(List.of(wire.key, another)),
                Entitlement.Environment.SYNTHETIC);
        try (var ingestion = wire.ingestion(wire.fixture.journal, wire.quote("101.250"), Set.of(wire.key, another))) {
            var outcome = ingestion.acquire(partialPlan);
            assertEquals(ProviderAcquisition.State.PARTIAL, outcome.acquisition().orElseThrow().state());
            assertEquals(OperationalIngestion.State.PERSISTED, outcome.items().getFirst().state());
            assertNotEquals(OperationalIngestion.Progress.ADVANCED, outcome.progress());
            assertTrue(wire.fixture.journal.checkpoint(wire.policy, wire.bootstrap.partition()).isEmpty());
            assertEquals(1, wire.fixture.countEvidence());
        }
    }

    @Test
    void operationalHistoricalCandleRequiresCompletionAndUsesAnExplicitNonPollingLane() throws Exception {
        var wire = new OperationalWire("history");
        var end = wire.start.truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(86_400).plusSeconds(3600);
        var from = end.minusSeconds(3600);
        var session = new GlobalSession("fixture-history-bar", wire.instrument.venue(), wire.instrument.calendarVersion(), ZoneOffset.UTC,
                LocalDate.ofInstant(from, ZoneOffset.UTC), GlobalSession.Segment.REGULAR, Optional.of(new Window(from, end)));
        var source = wire.policy.dataset();
        var data = new Dataset(source.id(), Route.IN_MEMORY, Set.of(Capability.HISTORY), Set.of(Category.MARKET),
                Qualification.QUALIFIED, source.definitionVersion(), source.entitlementReference());
        var policy = new Policy(data, Category.MARKET, wire.policy.rights(), wire.policy.temporalPolicies());
        var mapper = new GlobalMarketOfflineMapper(data, Map.of(wire.instrument.id(), wire.instrument), Map.of(session.id(), session));
        var proof = new IngestionMarket.CompletedBar(wire.key, wire.instrument, session, from.atOffset(ZoneOffset.UTC), end, "fixture-day-01",
                new GlobalMarketOfflineMapper.Edition("first", Observation.Change.ORIGINAL, Optional.empty()), Optional.empty());
        var request = ProviderRequest.history(wire.key, ProviderRequest.Unit.DAYS, session.sessionDate(), session.sessionDate());
        var plan = new ProviderAcquisition.Plan(data.id(), request, Entitlement.Environment.SYNTHETIC);
        var response = """
                {"status":"success","data":{"candles":[["%s",99,103,98,102,30,0]]}}
                """.formatted(from);
        var product = request.product();
        var runtime = operationalRuntime(wire.fixture.clock, Map.of(product, data), Map.of(product, Set.of(wire.key)),
                (query, timeout, maxBytes) -> wireJson(response));
        try (var ingestion = new OperationalIngestion(runtime, wire.fixture.journal,
                Map.of(product, new OperationalIngestion.MarketLane(policy, new IngestionMarket(mapper, List.of(), List.of(proof)), Optional.empty())))) {
            assertTrue(ingestion.schedule(plan, () -> Optional.of(plan), ignored -> fail("Historical requests cannot be scheduled")).isEmpty());
            var result = ingestion.acquire(plan);
            assertEquals(OperationalIngestion.Lane.HISTORICAL, result.lane());
            assertEquals(OperationalIngestion.State.PERSISTED, result.items().getFirst().state());
            assertEquals(new GlobalMarketOfflineMapper.Candle(from, end), result.items().getFirst().market().orElseThrow().candle().orElseThrow());
            var ref = result.items().getFirst().edition().orElseThrow();
            var later = wire.start.plusSeconds(40);
            wire.fixture.clock.move(later);
            var research = wire.fixture.journal.researchEvidenceAsOf(policy,
                    new AsOf(ref.logicalId(), new Cut(later, later, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty())),
                    Optional.of(Observation.Role.HISTORICAL_RESEARCH));
            assertTrue(research.observation().isPresent());
            var current = wire.fixture.journal.asOf(policy,
                    new AsOf(ref.logicalId(), new Cut(later, later, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty())),
                    Observation.Role.CURRENT_MARKET);
            assertTrue(current.observation().isEmpty());
            assertTrue(wire.fixture.journal.checkpoint(policy, wire.bootstrap.partition()).isEmpty());
        }
    }

    @Test
    void operationalMixedAssessmentUsesIndependentMacroCompanySectorAndDomesticAuthority() throws Exception {
        var wire = new OperationalWire("mixed");
        var news = new NewsFixture("operational-mixed", true);
        var clock = wire.fixture.clock;
        var repository = wire.fixture.journal;
        var start = wire.start;
        var forecast = new Fixture("operational-cpi-consensus", new ProviderId(Family.SYNTHETIC, "operational-independent-survey"));
        forecast.clock.move(start.plusSeconds(4));
        var expected = changeValue(forecast.original("operational-cpi-forecast"), "5.50");
        assertEquals(QUALIFIED, forecast.journal.append(forecast.policy(), expected).outcome());

        var cpi = new Fixture("operational-cpi");
        cpi.clock.move(start.plusSeconds(26));
        var cpiPolicy = offlineMappingPolicy(cpi, MospiCpiOfflineMapper.SCHEMA);
        var cpiMapper = new MospiCpiOfflineMapper(cpiPolicy.dataset(), Set.of(2024));
        var originalEdition = new OfflineEconomicRelease.Edition("initial", Observation.Change.ORIGINAL, Optional.empty());
        var period = java.time.YearMonth.of(2025, 1);
        var cpiInput = new MospiCpiOfflineMapper.ExtractedRelease(offlinePublication(cpi, cpiPolicy, "fixture-cpi-release"),
                new MospiCpiOfflineMapper.ExtractedRow(period, MospiCpiOfflineMapper.Population.COMBINED, 2024,
                        MospiCpiOfflineMapper.Stage.PROVISIONAL, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, originalEdition,
                        Optional.empty(), Optional.of(new OfflineEconomicRelease.DecimalField("5.00", Observation.Unit.PERCENT))), Optional.empty());
        var inflation = cpiMapper.map(cpiInput).observations().getFirst();

        var rbi = new Fixture("operational-repo");
        rbi.clock.move(start.plusSeconds(27));
        var rbiPolicy = offlineMappingPolicy(rbi, RbiMpcOfflineMapper.SCHEMA);
        var repoMapper = new RbiMpcOfflineMapper(rbiPolicy.dataset());
        var release = offlinePublication(rbi, rbiPolicy, "fixture-repo-press");
        var mpcInput = new RbiMpcOfflineMapper.ExtractedDecision(release, originalEdition, RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION,
                "fixture-repo-decision", RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO, release.displayedDate(), Optional.empty(),
                new OfflineEconomicRelease.DecimalField("4.125", Observation.Unit.PERCENT), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty());
        var repo = repoMapper.map(mpcInput).observations().getFirst();

        var company = news.edition("initial", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 18);
        var industry = operationalNews(news, "sector", "Energy reported falling demand.", news.sector, NewsEvidence.Geography.DOMESTIC, 19);
        var supplier = operationalNews(news, "supplier", "Terra reported a supply disruption.", news.supply, NewsEvidence.Geography.INTERNATIONAL, 20);
        var articleUrl = java.net.URI.create("https://example.invalid/operational-fixture-company");
        var sourcePublication = company.marker().temporal().clocks().get(Field.SOURCE_PUBLICATION).bounds().orElseThrow().earliest();
        var publishedMillis = Instant.ofEpochMilli(sourcePublication.toEpochMilli());
        company = new NewsEdition(company.delivery(), withClock(company.marker(), Field.SOURCE_PUBLICATION, publishedMillis));
        var issuerInput = new OperationalIngestion.NewsLink("NSE_EQ|XY0000000011", articleUrl, publishedMillis, news.policy,
                company.delivery(), company.marker(), news.permissions(null));

        var newsDataset = new Dataset(new DatasetId(PROVIDER, "operational-wire-news"), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-news-wire", "invented-grant");
        var pibDataset = new Dataset(new DatasetId(PROVIDER, "operational-wire-pib"), Route.IN_MEMORY, Set.of(Capability.PUBLICATION),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-rss-wire", "invented-grant");
        var newsRoute = ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS;
        var pibRoute = ProviderRequest.Product.PIB_PRESS_FEED;
        var quoteRoute = wire.plan.request().product();
        var articleResponse = """
                {"status":"success","data":{"NSE_EQ|XY0000000011":[
                {"article_link":"%s","published_time":%d},
                {"article_link":"https://example.invalid/unknown-article","published_time":%d}]},
                "metadata":{"page":{"page_number":1,"page_size":10,"total_records":12,"total_pages":2}}}
                """.formatted(articleUrl, publishedMillis.toEpochMilli(), publishedMillis.toEpochMilli());
        var runtime = operationalRuntime(clock, Map.of(quoteRoute, wire.policy.dataset(), newsRoute, newsDataset, pibRoute, pibDataset),
                Map.of(quoteRoute, Set.of(wire.key)), (request, timeout, bytes) -> switch (request.product()) {
                    case UPSTOX_GLOBAL_QUOTE -> wireJson(wire.quote("110.125"));
                    case UPSTOX_INSTRUMENT_NEWS -> wireJson(articleResponse);
                    case PIB_PRESS_FEED -> new ProviderAcquisition.WireResponse(200, "application/rss+xml", Optional.empty(), """
                            <rss version="2.0"><channel><item><link>https://pib.gov.in/invented-announcement</link>
                            <title>Unqualified macroeconomic reference</title></item></channel></rss>
                            """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    default -> throw new AssertionError("Not a fixture route in this assessment");
                });
        clock.move(start.plusSeconds(35));
        news.fixture.clock.move(start.plusSeconds(35));
        cpi.clock.move(start.plusSeconds(35));
        rbi.clock.move(start.plusSeconds(35));
        forecast.clock.move(start.plusSeconds(35));
        try (var ingestion = new OperationalIngestion(runtime, repository, Map.of(quoteRoute, wire.lane), List.of(issuerInput))) {
            var market = ingestion.acquire(wire.plan);
            assertEquals(OperationalIngestion.State.PERSISTED, market.items().getFirst().state());
            assertEquals(OperationalIngestion.State.PERSISTED, ingestion.mpc(rbiPolicy, repoMapper, mpcInput).items().getFirst().state());
            assertEquals(OperationalIngestion.State.PERSISTED, ingestion.cpi(cpiPolicy, cpiMapper, cpiInput).items().getFirst().state());
            var discovery = ingestion.acquire(new ProviderAcquisition.Plan(pibDataset.id(), ProviderRequest.feed(pibRoute),
                    Entitlement.Environment.SYNTHETIC));
            assertEquals(OperationalIngestion.State.DISCOVERY_ONLY, discovery.items().getFirst().state());
            assertTrue(discovery.items().getFirst().edition().isEmpty());
            var plannedCut = operationalCut(start.plusSeconds(30));
            var tagged = ProviderRequest.constituentNews(news.planner, plannedCut,
                    List.of(new ProviderRequest.NewsInstrument(news.company, "XY0000000011")), 1, 10).orElseThrow();
            var request = new ProviderAcquisition.Plan(newsDataset.id(), tagged, Entitlement.Environment.SYNTHETIC);
            var routed = ingestion.acquire(request);
            assertEquals(ProviderAcquisition.State.PARTIAL, routed.acquisition().orElseThrow().state());
            assertEquals(List.of(OperationalIngestion.State.PERSISTED, OperationalIngestion.State.DISCOVERY_ONLY),
                    routed.items().stream().map(OperationalIngestion.Item::state).toList());
            assertEquals(company.marker().claim().revision(), routed.items().getFirst().edition().orElseThrow());
            assertEquals(OperationalIngestion.State.DUPLICATE, ingestion.acquire(request).items().getFirst().state());
            for (var separate : List.of(industry, supplier)) {
                assertEquals(OperationalIngestion.State.PERSISTED, ingestion.publisher(news.policy, separate.delivery(), separate.marker(),
                        news.permissions(null), plannedCut).items().getFirst().state());
            }
            assertEquals(3, news.fixture.countEvidence());

            var processed = start.plusSeconds(65);
            clock.move(processed);
            news.fixture.clock.move(processed);
            cpi.clock.move(processed);
            rbi.clock.move(processed);
            forecast.clock.move(processed);
            var cut = operationalCut(processed);
            var combined = new MixedOperationalAssessment(wire, market.items().getFirst(), news, cpiPolicy, inflation,
                    rbiPolicy, repo, forecast.policy(), expected);
            var original = combined.engine(repository, company, industry, supplier);
            var assembled = original.after(market, combined.request(cut)).orElseThrow();
            assertEquals(cut, assembled.decision());
            assertEquals(EventModel.Forecast.class, assembled.horizon().getClass());
            assertEquals(processed, assembled.assessedAt());
            assertEquals(2, assembled.events().events().size());
            assertEquals(ContextModel.State.QUALIFIED, assembled.context().domestic().calendar().state());
            assertEquals(ContextModel.State.QUALIFIED, assembled.context().cells().getFirst().state());
            assertEquals(SurpriseModel.Case.A_MATCHED, assembled.surprise().getFirst().outcome(),
                    () -> assembled.surprise().getFirst().actual().reason() + "/" + assembled.surprise().getFirst().initialSurprise().reason());
            assertEquals(new BigDecimal("-0.50"), assembled.surprise().getFirst().initialSurprise().value().orElseThrow().difference().value());
            assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, assembled.surprise().getLast().outcome());
            var report = assembled.news().orElseThrow();
            var companyView = report.items().stream().filter(item -> item.target().equals(news.watch.target())).findFirst().orElseThrow();
            var sectorView = report.items().stream().filter(item -> item.target().equals(news.sector.target())).findFirst().orElseThrow();
            assertEquals(2, companyView.events().size(), () -> companyView.dispositions().toString());
            assertTrue(companyView.events().stream().flatMap(value -> value.findings().stream()).anyMatch(value -> value.relationship().isPresent()));
            assertTrue(companyView.events().stream().anyMatch(value -> value.sentiment().filter(FinancialTextInterpreter.Sentiment.POSITIVE::equals).isPresent()));
            assertEquals(1, sectorView.events().size(), () -> sectorView.state() + "/" + sectorView.dispositions());
            assertEquals(Optional.of(FinancialTextInterpreter.Sentiment.NEGATIVE), sectorView.events().getFirst().sentiment());
            assertFalse(companyView.coverageSufficient());
            assertTrue(companyView.coverage().stream().noneMatch(value -> value.state() == ConsumerContract.CoverageState.NO_QUALIFYING_NEWS));

            var historical = combined.historical(cut);
            var before = original.reconstruct(historical);
            assertEquals(2, before.events().size());
            assertEquals(2, before.news().size());
            assertTrue(before.context().stream().anyMatch(value -> value.family() == HistoricalReconstruction.Family.GLOBAL
                    && value.evidence().isPresent()));

            var withdrawn = news.edition("withdrawn", Observation.Change.WITHDRAWAL, company, "Unused text", 75);
            var later = start.plusSeconds(95);
            clock.move(later);
            news.fixture.clock.move(later);
            cpi.clock.move(later);
            rbi.clock.move(later);
            forecast.clock.move(later);
            assertEquals(OperationalIngestion.State.PERSISTED, ingestion.publisher(news.policy, withdrawn.delivery(), withdrawn.marker(),
                    news.permissions(null), operationalCut(later)).items().getFirst().state());
            var reopened = combined.engine(new FixtureJournal(FixtureDatabase.activate(configuration), clock), company, industry, supplier, withdrawn);
            assertEquals(before, reopened.reconstruct(historical));
            var afterCut = later.plusSeconds(5);
            clock.move(afterCut);
            news.fixture.clock.move(afterCut);
            cpi.clock.move(afterCut);
            rbi.clock.move(afterCut);
            forecast.clock.move(afterCut);
            var after = reopened.assess(combined.request(operationalCut(afterCut), Optional.of(cut)));
            var revisedCompany = after.news().orElseThrow().items().stream().filter(item -> item.target().equals(news.watch.target())).findFirst().orElseThrow();
            assertTrue(revisedCompany.events().stream().anyMatch(value -> value.state() == ConsumerContract.EventState.WITHDRAWAL),
                    () -> revisedCompany.events().stream().map(value -> value.state()).toList() + "/" + revisedCompany.dispositions());
            assertTrue(revisedCompany.events().stream().noneMatch(event -> event.sentiment().filter(FinancialTextInterpreter.Sentiment.POSITIVE::equals).isPresent()));
            assertEquals(0, news.fixture.countOutputs());
            assertEquals(0, wire.fixture.countOutputs());

            var originalExchange = combined.wireExchange(repository, original, company, industry, supplier);
            var reopenedExchange = combined.wireExchange(new FixtureJournal(FixtureDatabase.activate(configuration), clock),
                    reopened, company, industry, supplier, withdrawn);
            var version = IntelligenceWire.VERSION;
            var feature = originalExchange.features(version, "feature-fixture", "s3-first", historical, Optional.of(combined.request(cut)));
            var featureRoundTrip = IntelligenceWire.decode(IntelligenceWire.encode(feature));
            assertEquals(feature, featureRoundTrip);
            var mockFeatures = new MockIntelligenceReceiver(afterCut, "feature-fixture");
            mockFeatures.receive(IntelligenceWire.encode(feature)).orElseThrow();
            mockFeatures.receive(IntelligenceWire.encode(feature)).orElseThrow();
            assertEquals(1, mockFeatures.accepted.size());
            assertTrue(new MockIntelligenceReceiver(cut.decisionAt().minusSeconds(1), "feature-fixture")
                    .receive(IntelligenceWire.encode(feature)).isEmpty());
            assertTrue(feature.rows().stream().noneMatch(row -> row.family().contains("OUTCOME")));
            var featureFamilies = feature.rows().stream().map(IntelligenceWire.Row::family).collect(java.util.stream.Collectors.toSet());
            assertTrue(featureFamilies.containsAll(Set.of("INDIA_MACRO_EVENT", "GLOBAL_CONTEXT", "EXPECTATION", "COMPANY_REFERENCE", "SECTOR_REFERENCE")),
                    () -> feature.rows().toString());
            assertTrue(feature.rows().stream().anyMatch(row -> "PERCENTAGE_POINTS".equals(row.fields().get("differenceUnit"))
                    && "-0.50".equals(row.fields().get("difference"))));
            assertFalse(new String(IntelligenceWire.encode(feature), java.nio.charset.StandardCharsets.UTF_8).contains("predicted"));
            var replay = reopenedExchange.features(version, "feature-fixture", "s3-replay", historical, Optional.of(combined.request(cut)));
            assertEquals(feature.assessmentId(), replay.assessmentId());
            assertEquals(feature.rows(), replay.rows());
            var oldNews = combined.request(cut).news().orElseThrow();
            var priorEnvelope = originalExchange.constituent(version, "constituent-fixture", oldNews);
            var newNews = combined.request(operationalCut(afterCut), Optional.of(cut)).news().orElseThrow();
            var latestEnvelope = reopenedExchange.constituent(version, "constituent-fixture", newNews);
            assertTrue(priorEnvelope.rows().stream().anyMatch(row -> row.family().equals("COMPANY_NEWS") && "POSITIVE".equals(row.fields().get("sentiment"))));
            assertTrue(priorEnvelope.rows().stream().anyMatch(row -> row.family().equals("SECTOR_NEWS") && "NEGATIVE".equals(row.fields().get("sentiment"))));
            assertTrue(priorEnvelope.rows().stream().anyMatch(row -> row.family().equals("COMPANY_FINDING") && row.fields().containsKey("relationship")));
            assertTrue(latestEnvelope.rows().stream().anyMatch(row -> row.family().equals("COMPANY_NEWS") && row.state().equals("WITHDRAWAL")));
            assertTrue(latestEnvelope.rows().stream().noneMatch(row -> "POSITIVE".equals(row.fields().get("sentiment"))));
            assertNotEquals(priorEnvelope.assessmentId(), latestEnvelope.assessmentId());
            assertFalse(new String(IntelligenceWire.encode(priorEnvelope), java.nio.charset.StandardCharsets.UTF_8).contains("Aurora reported"));
            var noSentiment = originalExchange.constituent(version, "restricted-fixture", oldNews);
            assertTrue(noSentiment.rows().stream().anyMatch(row -> "AUTHORIZATION_DENIED".equals(row.fields().get("sentimentState"))));
            assertTrue(noSentiment.rows().stream().noneMatch(row -> row.fields().containsKey("sentiment")));
            assertEquals(IntelligenceWire.State.INCOMPATIBLE, originalExchange.constituent("unsupported-v2", "constituent-fixture", oldNews).state());
            assertEquals(IntelligenceWire.DeliveryState.CONSUMER_UNAVAILABLE,
                    reopenedExchange.sendConstituent(version, "constituent-fixture", newNews, null).state());
            var mock = new MockIntelligenceReceiver(afterCut, "constituent-fixture");
            assertEquals(IntelligenceWire.DeliveryState.OBSERVED,
                    reopenedExchange.sendConstituent(version, "constituent-fixture", newNews, mock).state());
            mock.receive(IntelligenceWire.encode(latestEnvelope));
            assertEquals(1, mock.accepted.size());
            clock.move(afterCut.plusSeconds(400));
            assertEquals(IntelligenceWire.State.AUTHORIZATION_DENIED, reopenedExchange.constituent(version, "constituent-fixture", newNews).state());
        }
    }

    private static final class MockIntelligenceReceiver implements IntelligenceWire.FixtureRecipient {
        private final Instant observed;
        private final String name;
        private final Map<String, IntelligenceWire.Frame> accepted = new java.util.HashMap<>();

        MockIntelligenceReceiver(Instant observed, String name) { this.observed = observed; this.name = name; }

        @Override public Optional<IntelligenceWire.Receipt> receive(byte[] value) {
            var frame = IntelligenceWire.decode(value);
            if (!name.equals(frame.recipient()) || Instant.parse(frame.decision()).isAfter(observed)
                    || frame.expires() == null || !observed.isBefore(Instant.parse(frame.expires()))) return Optional.empty();
            accepted.putIfAbsent(frame.assessmentId(), frame);
            return Optional.of(new IntelligenceWire.Receipt(name, frame.assessmentId(), frame.attempt(), observed));
        }
    }

    private static NewsEdition operationalNews(NewsFixture news, String key, String headline, NewsPlanning.Watch watch,
            NewsEvidence.Geography geography, long at) {
        var story = new NewsEvidence.StoryId("invented-wire", key);
        return news.edition(story, new NewsEvidence.Attribution(NewsEvidence.Reporting.ORIGINAL, story, "independent-fixture-publisher"),
                Optional.empty(), "initial", Observation.Change.ORIGINAL, null, headline, at,
                new NewsPlanning.Scope(news.fixture.dataset, geography, watch));
    }

    private static Cut operationalCut(Instant at) { return new Cut(at, at, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()); }

    private static final class MixedOperationalAssessment {
        private final OperationalWire wire;
        private final NewsFixture news;
        private final Policy cpi;
        private final Policy rbi;
        private final Policy survey;
        private final Observation expected;
        private final EventModel.Policy eventPolicy;
        private final List<EventEvidence.Pointer> events;
        private final ContextModel.Policy contextPolicy;
        private final List<EventEvidence> calendars;
        private final ReleaseSeries.Key cpiKey;
        private final ReleaseSeries.Key rbiKey;
        private final Map<Observation.RevisionRef, ReleaseSeries.Key> actuals;
        private final ConstituentPlan.EventSpan relevant;
        private final List<ConsumerContract.Selection> targets;
        private final Set<ConsumerContract.Category> categories = Set.of(ConsumerContract.Category.COMPANY_NEWS,
                ConsumerContract.Category.SECTOR_NEWS, ConsumerContract.Category.RELATIONSHIP_NEWS);

        MixedOperationalAssessment(OperationalWire wire, OperationalIngestion.Item market, NewsFixture news, Policy cpi, Observation inflation,
                Policy rbi, Observation repo, Policy survey, Observation expected) {
            this.wire = wire;
            this.news = news;
            this.cpi = cpi;
            this.rbi = rbi;
            this.survey = survey;
            this.expected = expected;
            events = List.of(eventPointer(inflation), eventPointer(repo));
            var cpiDefinition = operationalDefinition(inflation, "fixture-mospi", EventTaxonomy.Kind.CPI_RELEASE,
                    "fixture-cpi-release", EventTaxonomy.Field.INFLATION, EventTaxonomy.Stage.PROVISIONAL, "headline-yoy", Optional.of(2024));
            var rbiDefinition = operationalDefinition(repo, "fixture-rbi", EventTaxonomy.Kind.SCHEDULED_MPC,
                    "fixture-repo-decision", EventTaxonomy.Field.REPO, EventTaxonomy.Stage.ANNOUNCED, "policy-level", Optional.empty());
            cpiKey = operationalKey(cpiDefinition, "headline-cpi-yoy", "combined", ReleaseSeries.Adjustment.UNADJUSTED, ReleaseSeries.Frequency.MONTHLY);
            rbiKey = operationalKey(rbiDefinition, "policy-rate", "eligible-facility", ReleaseSeries.Adjustment.NOT_APPLICABLE, ReleaseSeries.Frequency.DECISION);
            actuals = Map.of(inflation.claim().revision(), cpiKey, repo.claim().revision(), rbiKey);
            eventPolicy = new EventModel.Policy("operational-claims", 8,
                    Map.of(inflation.claim().revision(), cpiDefinition, repo.claim().revision(), rbiDefinition), Map.of(),
                    Set.of(journalEventAuthority(inflation, cpiDefinition), journalEventAuthority(repo, rbiDefinition)),
                    Set.of(), List.of(), List.of());

            var fixtureDay = LocalDate.ofInstant(wire.start, ZoneOffset.UTC);
            var domesticSession = new GlobalSession("fixture-nifty-session", "fixture-india", "fixture-nifty-calendar",
                    ZoneOffset.UTC, fixtureDay, GlobalSession.Segment.SPECIAL,
                    Optional.of(new Window(wire.start, wire.start.plusSeconds(180))));
            var domestic = new ContextModel.Calendar("domestic", domesticSession.window().orElseThrow(), List.of(domesticSession),
                    fixtureCalendarPointer("operational-domestic-mixed"));
            var recipe = new ContextModel.Recipe("global-context", Observation.Role.CURRENT_MARKET,
                    new ContextModel.Market(market.market().orElseThrow(), "foreign", ContextModel.MarketOrigin.EXTERNAL),
                    List.of(new EventEvidence.Pointer(market.edition().orElseThrow(), Category.MARKET, Optional.empty())), Optional.empty());
            contextPolicy = new ContextModel.Policy("operational-mixed-context", "domestic", List.of(domestic, wire.calendar),
                    List.of(recipe), wire.policy.temporalPolicies());
            calendars = List.of(fixtureCalendarReader(domestic, wire.start, true), wire.calendarReader);
            targets = List.of(new ConsumerContract.Selection(news.watch.target(), Optional.empty()),
                    new ConsumerContract.Selection(news.sector.target(), Optional.empty()));
            relevant = new ConstituentPlan.EventSpan(news.fixture.created.minusSeconds(10), news.fixture.created.plusSeconds(8));
        }

        OperationalIntelligence engine(FixtureJournal journal, NewsEdition... editions) {
            var settings = eventSettings();
            var readers = new ArrayList<EventEvidence>(List.of(new EventEvidence.Journal(journal, cpi),
                    new EventEvidence.Journal(journal, rbi), new EventEvidence.Journal(journal, survey)));
            var event = new EventEngine(settings, eventPolicy, readers);
            var expectation = new SurpriseModel.Expectation(eventPointer(expected), new SurpriseModel.Target(cpiKey,
                    EventTaxonomy.Stage.PROVISIONAL, Optional.empty()), "invented-series", ReleaseSeries.Unit.PERCENT_LEVEL,
                    SurpriseModel.ExpectationKind.INDIVIDUAL, "independent-operational-fixture", Optional.empty(),
                    SurpriseModel.Acquisition.CONTEMPORANEOUS_FIXTURE);
            var surprise = new SurpriseEngine(event, new SurpriseModel.Policy("operational-surprise", events, actuals,
                    List.of(expectation), Duration.ZERO, Duration.ofMinutes(5)), readers);
            readers.addAll(calendars);
            readers.add(new EventEvidence.Journal(journal, wire.policy));
            var context = new com.zerored.gmie.context.MarketContextEngine(settings, contextPolicy, readers, Optional.of(surprise));
            var exchange = news.consumer(journal, true, editions);
            var research = new HistoricalReconstruction(settings, new HistoricalReconstruction.Policy("operational-history", 8, events,
                    Optional.of(cpiKey), Optional.of(new HistoricalReconstruction.ConsumerSelection("invented-consumer-policy", targets, false))),
                    event, context, Optional.of(exchange));
            return new OperationalIntelligence(wire.fixture.clock, event, context, Optional.of(surprise), Optional.of(exchange), research);
        }

        OperationalIntelligence.Request request(Cut cut) { return request(cut, Optional.empty()); }

        OperationalIntelligence.Request request(Cut cut, Optional<Cut> comparison) {
            var horizon = new EventModel.Forecast(1);
            var eventRequest = new EventModel.Request(cut, comparison, horizon, events);
            var consumer = new ConsumerContract.Request(ConsumerContract.VERSION, "invented-consumer-policy", "mixed-operational-fixture",
                    ConsumerContract.Role.CONSTITUENT_ENGINE, ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH, ConstituentAuthority.INDEX,
                    targets, cut, relevant, comparison, horizon, categories,
                    ConsumerContract.CoverageRequirement.COMPLETE_DECLARED_SCOPES, Optional.empty());
            return new OperationalIntelligence.Request("mixed-operational-fixture", eventRequest, List.of(
                    new SurpriseModel.Request(cpiKey, cut, horizon, Optional.empty(), Optional.empty(), Optional.empty()),
                    new SurpriseModel.Request(rbiKey, cut, horizon, Optional.empty(), Optional.empty(), Optional.empty())), Optional.of(consumer));
        }

        IntelligenceExchange wireExchange(FixtureJournal journal, OperationalIntelligence intelligence, NewsEdition... editions) {
            var envelope = news.policy.dataset();
            var datasets = List.of(cpi.dataset(), rbi.dataset(), survey.dataset(), wire.policy.dataset(), envelope);
            var audience = IntelligenceWire.Audience.SERVICE_3;
            var consumer = IntelligenceWire.Audience.CONSTITUENT_ENGINE;
            var scope = Set.of(news.watch.target().key(), news.sector.target().key());
            var eligible = List.of(new IntelligenceExchange.Recipient("feature-fixture", audience, envelope, scope),
                    new IntelligenceExchange.Recipient("constituent-fixture", consumer, envelope, scope),
                    new IntelligenceExchange.Recipient("restricted-fixture", consumer, envelope, scope));
            var grants = new ArrayList<Entitlement.Grant>();
            for (var recipient : eligible) {
                for (var dataset : datasets) {
                    for (var field : List.of("envelope", "event", "event-value", "context", "context-value", "surprise", "news-reference",
                            "constituent", "sentiment", "context-reference")) {
                        if (recipient.id().equals("restricted-fixture") && field.equals("sentiment")) continue;
                        for (var operation : List.of(Operation.DERIVE, Operation.INTERNAL_PUBLISH)) {
                            var artifact = "wire:" + recipient.audience().name() + ":" + recipient.id() + ":" + field;
                            var permission = new Entitlement.Scope(dataset.id(), dataset.route(), artifact, Entitlement.Environment.SYNTHETIC,
                                    Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, operation, dataset.entitlementReference());
                            var grantedAt = wire.start.minusSeconds(100);
                            grants.add(new Entitlement.Grant(com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("test-wire-grant",
                                    artifact, dataset.id().name(), operation.name()), 1, permission, Entitlement.Effect.ALLOW, grantedAt,
                                    grantedAt, wire.start.plusSeconds(360), TRUST, List.of()));
                        }
                    }
                }
            }
            return new IntelligenceExchange("wire-fixture", wire.fixture.clock, eligible, datasets,
                    new Entitlement(wire.fixture.clock, Set.of(TRUST), grants), intelligence, Optional.of(news.consumer(journal, true, editions)));
        }

        HistoricalReconstruction.Request historical(Cut cut) {
            return new HistoricalReconstruction.Request(cut, relevant, new EventModel.Forecast(1),
                    Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    private static EventModel.Definition operationalDefinition(Observation actual, String issuer, EventTaxonomy.Kind kind,
            String release, EventTaxonomy.Field field, EventTaxonomy.Stage stage, String component, Optional<Integer> baseYear) {
        var value = (Observation.EconomicValue) actual.value().orElseThrow();
        var coordinates = new EventModel.Coordinates(issuer, "IN", component, kind, release, "fixture-national", Optional.of(value.period()));
        return new EventModel.Definition(coordinates, field, component, stage,
                Optional.of(new EventModel.Measurement(value.series(), Optional.of(value.period()), "all-india", "as-published",
                        baseYear, value.unit())), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
    }

    private static ReleaseSeries.Key operationalKey(EventModel.Definition definition, String concept, String population,
            ReleaseSeries.Adjustment adjustment, ReleaseSeries.Frequency frequency) {
        var measure = definition.measurement().orElseThrow();
        var series = new ReleaseSeries.Definition(measure.series(), definition.field(), definition.component(), concept,
                "all-india", population, Optional.empty(), ReleaseSeries.Unit.PERCENT_LEVEL, measure.baseYear(), adjustment,
                frequency, "as-published", "fixture-operational-method");
        return new ReleaseSeries.Key(definition.coordinates(), measure.period().orElseThrow(), series);
    }

    @Test
    void globalMasterThroughJournalReopensCompatibleChangeAndChecksCurrentRights() throws Exception {
        var wire = new OperationalWire("qualified");
        var clock = wire.fixture.clock;
        var start = wire.start;
        var q = ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE;
        var h = ProviderRequest.Product.UPSTOX_GLOBAL_HISTORY;
        var m = ProviderRequest.Product.UPSTOX_GLOBAL_MASTER;
        var directory = new Dataset(new DatasetId(PROVIDER, "qualified-master"), Route.IN_MEMORY,
                Set.of(Capability.SNAPSHOT), Set.of(Category.MARKET), Qualification.QUALIFIED, m.schema(), "invented-grant");
        var prior = new Fixture("qualified-history-v2");
        var bars = new Dataset(prior.dataset, Route.IN_MEMORY, Set.of(Capability.HISTORY), Set.of(Category.MARKET),
                Qualification.QUALIFIED, GlobalMarketOfflineMapper.SCHEMA, "invented-grant");
        var policy = new Policy(bars, Category.MARKET, prior.policy(clock, null, Category.MARKET).rights(),
                wire.policy.temporalPolicies());
        var datasets = Map.of(q, wire.policy.dataset(), m, directory, h, bars);
        var rights = new EnumMap<ProviderRequest.Product, ProviderQualification>(ProviderRequest.Product.class);
        var account = new ProviderQualification.Account("fixture-source", "fixture-account", "group", "in",
                "feature-fixture", Entitlement.Environment.SYNTHETIC);
        var revoked = new java.util.concurrent.atomic.AtomicBoolean();
        var window = new Window(start.minus(Duration.ofDays(3)), start.plusSeconds(3600));
        var selected = Set.of(wire.key);
        datasets.forEach((product, data) -> {
            var scope = new ProviderQualification.Scope(account, data, product, selected,
                    product == m ? Optional.empty() : Optional.of("analytics"), "permission-v1");
            var grant = new ProviderQualification.Grant(scope, window, start.minusSeconds(30),
                    java.util.EnumSet.allOf(ProviderQualification.Field.class),
                    java.util.EnumSet.allOf(ProviderQualification.Use.class), RETENTION, false);
            rights.put(product, new ProviderQualification(grant, () -> revoked.get() ? Optional.empty() : Optional.of(grant),
                    () -> Optional.of(new ProviderQualification.Credential(account.account(), "analytics", window, false))));
        });
        var from = start.truncatedTo(java.time.temporal.ChronoUnit.DAYS).minusSeconds(86400);
        var end = from.plusSeconds(3600);
        var previous = new GlobalSession("previous", wire.instrument.venue(), wire.instrument.calendarVersion(), ZoneOffset.UTC,
                LocalDate.ofInstant(from, ZoneOffset.UTC), GlobalSession.Segment.REGULAR, Optional.of(new Window(from, end)));
        var body = """
                [{"weekly":false,"segment":"GLOBAL_INDEX","name":"Invented","exchange":"GLOBAL","country":"Example",
                "latency":"20 Seconds","instrument_key":"%s","trading_symbol":"Test Benchmark",
                "start_time":"6.30AM Monday","end_time":"2.45AM Saturday","week_days":"Mon-Fri","mtf_enabled":false}]
                """.formatted(wire.key);
        var compressed = new java.io.ByteArrayOutputStream();
        try (var gzip = new java.util.zip.GZIPOutputStream(compressed)) {
            gzip.write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        var revised = new java.util.concurrent.atomic.AtomicBoolean();
        var runtime = operationalRuntime(clock, datasets, Map.of(m, selected, h, selected, q, selected),
                (request, timeout, maximum) -> switch (request.product()) {
                    case UPSTOX_GLOBAL_MASTER -> new ProviderAcquisition.WireResponse(200, "application/gzip",
                            Optional.empty(), compressed.toByteArray());
                    case UPSTOX_GLOBAL_QUOTE -> wireJson(wire.quote("101.250").replace("\"last_price\"",
                            "\"symbol\":\"Test Benchmark\",\"last_price\""));
                    case UPSTOX_GLOBAL_HISTORY -> wireJson("""
                            {"status":"success","data":{"candles":[["%s",90,105,89,%d,null,null]]}}
                            """.formatted(from.atOffset(ZoneOffset.UTC), revised.get() ? 101 : 100));
                    default -> throw new AssertionError("Unexpected route");
                }, rights);
        var result = runtime.fetch(new ProviderAcquisition.Plan(directory.id(), ProviderRequest.master(), account.environment()));
        assertEquals(1, result.items().size(), result.diagnostics().toString());
        var master = (GlobalMaster) result.items().getFirst();
        var head = master.dated(new GlobalMaster.Edition("file", Optional.empty(), master.digest(), start, from,
                window.until(), clock.instant(), "publication-proof"), Optional.empty());
        var definition = new GlobalMaster.Definition(wire.key, master.digest(), wire.instrument, "benchmark",
                "unadjusted", Optional.empty(), from, window.until(), start, "independent-definition");
        var calendar = new GlobalCalendar(wire.instrument.calendarVersion(), start, List.of(previous, wire.session), List.of());
        var selectedPlan = List.of(new GlobalMarketRoute.Subscription(definition, calendar, Duration.ofSeconds(45),
                Duration.ofSeconds(90), Duration.ofMinutes(5), false));
        var bucket = new GlobalMarketRoute.Bucket(wire.key, ProviderRequest.Unit.DAYS, from.atOffset(ZoneOffset.UTC),
                end, "prior-close", previous, end, new GlobalMarketOfflineMapper.Edition("first", Observation.Change.ORIGINAL,
                Optional.empty()), Optional.empty());
        var history = new GlobalMarketRoute(rights.get(m), rights.get(h), () -> head, selectedPlan, List.of(bucket));
        var quote = new GlobalMarketRoute(rights.get(m), rights.get(q), () -> head, selectedPlan, List.of());
        var hl = history.lane(policy, Optional.empty());
        var ql = quote.lane(wire.policy, Optional.of(wire.bootstrap));
        var interrupt = new java.util.concurrent.atomic.AtomicBoolean(true);
        var journal = new FixtureJournal(session, clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.BEFORE_CHECKPOINT && interrupt.getAndSet(false)) revoked.set(true);
        });
        try (var ingestion = new OperationalIngestion(runtime, journal, Map.of(q, ql, h, hl))) {
            var day = previous.sessionDate();
            var bar = ingestion.acquire(history.plan(ProviderRequest.history(wire.key, ProviderRequest.Unit.DAYS, day, day)));
            assertEquals(OperationalIngestion.State.PERSISTED, bar.items().getFirst().state(), bar.toString());
            var plan = quote.plan(wire.plan.request());
            var interrupted = ingestion.acquire(plan);
            assertEquals(OperationalIngestion.State.UNAUTHORIZED, interrupted.items().getFirst().state(), interrupted.toString());
            assertEquals(0, wire.fixture.countEvidence());
            revoked.set(false); // independent permission service available again, same pinned grant
            assertEquals(wire.bootstrap, journal.checkpoint(ql.retention(), wire.bootstrap.partition()).orElseThrow());
            var live = ingestion.acquire(plan);
            var item = live.items().getFirst();
            assertEquals(OperationalIngestion.State.PERSISTED, item.state(), live.toString());
            var a = new GlobalMarketRoute.Reference(hl, bar.items().getFirst());
            var b = new GlobalMarketRoute.Reference(ql, item);
            assertEquals(OperationalIngestion.State.DUPLICATE, ingestion.acquire(plan).items().getFirst().state());
            clock.move(start.plusSeconds(40));
            var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), clock);
            var cut = operationalCut(clock.instant());
            assertTrue(quote.read(reopened, b, operationalCut(start.plusSeconds(15))).observation().isEmpty());
            assertEquals(GlobalMarketRoute.Quality.COMPLETED_BAR, history.read(reopened, a, cut).quality());
            assertEquals(GlobalMarketRoute.Quality.CURRENT, quote.read(reopened, b, cut).quality());
            var change = quote.change(reopened, a, b, cut, false).orElseThrow();
            assertEquals(0, new java.math.BigDecimal("1.25").compareTo(change.absolute()));
            assertTrue(quote.change(reopened, a, b, cut, true).isEmpty());
            assertTrue(wire.context(reopened, item, cut.decisionAt(), ql.retention()).cells().getFirst().evidence().isPresent());
            assertEquals(Optional.of(window.until()), quote.releaseUntil("feature-fixture", clock.instant()));
            assertTrue(quote.releaseUntil("different-recipient", clock.instant()).isEmpty());
            var frame = globalFrame(wire, reopened, item, ql.retention(), cut);
            assertTrue(frame.rows().stream().anyMatch(row -> row.family().equals("GLOBAL_CONTEXT")
                    && new BigDecimal("101.25").compareTo(new BigDecimal(row.fields().getOrDefault("value", "0"))) == 0),
                    () -> frame.state() + " " + frame.rows().stream().map(r -> r.family() + r.fields()).toList());
            assertTrue(wire.context(reopened, item, cut.decisionAt()).cells().getFirst().evidence().isEmpty());
            revised.set(true);
            clock.move(start.plusSeconds(45));
            var correction = new GlobalMarketRoute.Bucket(wire.key, bucket.unit(), bucket.start(), end,
                    bucket.event(), previous, start.plusSeconds(43), new GlobalMarketOfflineMapper.Edition("second",
                    Observation.Change.CORRECTION, Optional.of("first")), Optional.of(start.plusSeconds(42)));
            var updated = new GlobalMarketRoute(rights.get(m), rights.get(h), () -> head, selectedPlan, List.of(correction));
            var correctedLane = updated.lane(policy, Optional.empty());
            try (var second = new OperationalIngestion(runtime, reopened, Map.of(h, correctedLane))) {
                var corrected = second.acquire(updated.plan(ProviderRequest.history(wire.key, bucket.unit(), day, day)));
                assertEquals(OperationalIngestion.State.PERSISTED, corrected.items().getFirst().state(), corrected.toString());
                clock.move(start.plusSeconds(50));
                var later = new GlobalMarketRoute.Reference(correctedLane, corrected.items().getFirst());
                assertEquals(0, new BigDecimal("0.25").compareTo(
                        quote.change(reopened, later, b, operationalCut(clock.instant()), false).orElseThrow().absolute()));
                assertEquals(change, quote.change(reopened, a, b, cut, false).orElseThrow());
            }
            clock.move(start.plusSeconds(70));
            assertTrue(wire.context(reopened, item, clock.instant(), ql.retention()).cells().getFirst().evidence().isEmpty());
            assertEquals(GlobalMarketRoute.Quality.DELAYED, quote.read(reopened, b, operationalCut(clock.instant())).quality());
            assertEquals(1, wire.fixture.countEvidence());
            revoked.set(true);
            assertTrue(quote.releaseUntil("feature-fixture", clock.instant()).isEmpty());
            assertTrue(quote.change(reopened, a, b, cut, false).isEmpty());
            assertTrue(quote.read(reopened, b, cut).observation().isEmpty());
            assertTrue(wire.context(reopened, item, cut.decisionAt(), ql.retention()).cells().getFirst().evidence().isEmpty());
        }
    }

    private static IntelligenceWire.Frame globalFrame(OperationalWire wire, FixtureJournal journal,
            OperationalIngestion.Item item, Policy policy, Cut cut) {
        var settings = eventSettings();
        var home = new GlobalSession("fixture-nifty-session", "fixture-india", "fixture-nifty-calendar", ZoneOffset.UTC,
                LocalDate.ofInstant(wire.start, ZoneOffset.UTC), GlobalSession.Segment.SPECIAL, wire.session.window());
        var domestic = new ContextModel.Calendar("domestic", home.window().orElseThrow(), List.of(home),
                fixtureCalendarPointer("qualified-home"));
        var recipe = new ContextModel.Recipe("qualified-context", Observation.Role.CURRENT_MARKET,
                new ContextModel.Market(item.market().orElseThrow(), "foreign", ContextModel.MarketOrigin.EXTERNAL),
                List.of(new EventEvidence.Pointer(item.edition().orElseThrow(), Category.MARKET, Optional.empty())), Optional.empty());
        var contextPolicy = new ContextModel.Policy("qualified-context", "domestic", List.of(domestic, wire.calendar),
                List.of(recipe), policy.temporalPolicies());
        var readers = List.of(fixtureCalendarReader(domestic, wire.start, true), wire.calendarReader,
                new EventEvidence.Journal(journal, policy));
        var context = new com.zerored.gmie.context.MarketContextEngine(settings, contextPolicy, readers, Optional.empty());
        var events = new EventEngine(settings, new EventModel.Policy("qualified-events", 8, Map.of(), Map.of(),
                Set.of(), Set.of(), List.of(), List.of()), readers);
        var history = new HistoricalReconstruction(settings, new HistoricalReconstruction.Policy("qualified-history", 8,
                List.of(), Optional.empty(), Optional.empty()), events, context, Optional.empty());
        var intelligence = new OperationalIntelligence(wire.fixture.clock, events, context, Optional.empty(), Optional.empty(), history);
        var recipient = new IntelligenceExchange.Recipient("feature-fixture", IntelligenceWire.Audience.SERVICE_3,
                policy.dataset(), Set.of());
        var datasets = new ArrayList<Dataset>();
        datasets.add(policy.dataset());
        for (var schedule : List.of(domestic, wire.calendar)) {
            var source = new Fixture(schedule.proof().key().dataset().name());
            datasets.add(source.policy(source.clock, null, Category.PUBLICATION).dataset());
        }
        var grants = new ArrayList<Entitlement.Grant>();
        for (var dataset : datasets) {
            for (var field : List.of("envelope", "context", "context-reference", "context-value")) {
                for (var operation : List.of(Operation.DERIVE, Operation.INTERNAL_PUBLISH)) {
                    var scope = new Entitlement.Scope(dataset.id(), dataset.route(), "wire:SERVICE_3:feature-fixture:" + field,
                            Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY,
                            operation, dataset.entitlementReference());
                    grants.add(operationalGrant(wire.fixture.clock, scope));
                }
            }
        }
        var exchange = new IntelligenceExchange("global-wire", wire.fixture.clock, List.of(recipient), datasets,
                new Entitlement(wire.fixture.clock, Set.of(TRUST), grants), intelligence, Optional.empty());
        var request = new HistoricalReconstruction.Request(cut, new ConstituentPlan.EventSpan(wire.start, wire.observed),
                new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        var frame = exchange.features(IntelligenceWire.VERSION, recipient.id(), "global-test", request, Optional.empty());
        return IntelligenceWire.decode(IntelligenceWire.encode(frame));
    }

    private static final class OperationalWire {
        final Fixture fixture;
        final Instant start;
        final Instant observed;
        final String key = "GLOBAL_INDEX|Invented GMIE";
        final Policy policy;
        final GlobalMarketOfflineMapper.Instrument instrument;
        final GlobalSession session;
        final OperationalIngestion.MarketLane lane;
        final Checkpoint bootstrap;
        final ProviderAcquisition.Plan plan;
        final ContextModel.Calendar calendar;
        final EventEvidence calendarReader;

        OperationalWire(String id) {
            fixture = new Fixture("phase-41e-" + id + "-v2");
            start = fixture.created;
            observed = Instant.ofEpochMilli(start.plusSeconds(10).toEpochMilli());
            fixture.clock.move(start.plusSeconds(20));
            var base = fixture.policy(fixture.clock, null, Category.MARKET);
            var data = new Dataset(fixture.dataset, Route.IN_MEMORY, Set.of(Capability.SNAPSHOT), Set.of(Category.MARKET),
                    Qualification.QUALIFIED, GlobalMarketOfflineMapper.SCHEMA, base.dataset().entitlementReference());
            var freshness = new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(5)));
            policy = new Policy(data, Category.MARKET, base.rights(), Map.of(Observation.Role.CURRENT_MARKET, freshness,
                    Observation.Role.HISTORICAL_RESEARCH, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty()), Observation.Role.OVERNIGHT, freshness));
            instrument = new GlobalMarketOfflineMapper.Instrument("fixture-operational-index", "fixture-global", "fixture-global-calendar",
                    GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS, Optional.empty(), "fixture-operational-basis");
            session = new GlobalSession("fixture-foreign-session", instrument.venue(), instrument.calendarVersion(), ZoneOffset.UTC,
                    LocalDate.ofInstant(start, ZoneOffset.UTC), GlobalSession.Segment.REGULAR, Optional.of(new Window(start, start.plusSeconds(180))));
            calendar = new ContextModel.Calendar("foreign", session.window().orElseThrow(), List.of(session),
                    fixtureCalendarPointer("operational-global-" + id));
            calendarReader = fixtureCalendarReader(calendar, start, false);
            bootstrap = new Checkpoint("fixture-provider-checkpoint", UUID.randomUUID(), 0, new Poll(start.minusSeconds(1)));
            var mapper = new GlobalMarketOfflineMapper(data, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
            lane = new OperationalIngestion.MarketLane(policy, new IngestionMarket(mapper,
                    List.of(new FixtureQuoteNormalization.Binding(key, instrument, session, GlobalMarketOfflineMapper.Use.CURRENT)), List.of()),
                    Optional.of(bootstrap));
            plan = new ProviderAcquisition.Plan(data.id(), ProviderRequest.quotes(List.of(key)), Entitlement.Environment.SYNTHETIC);
        }

        String quote(String price) {
            return """
                    {"status":"success","data":{"display-only":{"instrument_token":"%s","last_price":%s,
                    "last_trade_time":"%d","timestamp":"%s","prev_close_price":94}}}
                    """.formatted(key, price, observed.toEpochMilli(), start.plusSeconds(14));
        }

        OperationalIngestion ingestion(FixtureJournal journal, String json) { return ingestion(journal, json, Set.of(key)); }

        OperationalIngestion ingestion(FixtureJournal journal, String json, Set<String> keys) {
            var product = plan.request().product();
            var runtime = operationalRuntime(fixture.clock, Map.of(product, policy.dataset()), Map.of(product, keys),
                    (request, timeout, maximum) -> wireJson(json));
            return new OperationalIngestion(runtime, journal, Map.of(product, lane));
        }

        ContextModel.Manifest context(FixtureJournal journal, OperationalIngestion.Item item, Instant cutoff) {
            return context(journal, item, cutoff, policy);
        }

        ContextModel.Manifest context(FixtureJournal journal, OperationalIngestion.Item item, Instant cutoff, Policy policy) {
            var recipe = new ContextModel.Recipe("operational-quote", Observation.Role.CURRENT_MARKET,
                    new ContextModel.Market(item.market().orElseThrow(), "foreign", ContextModel.MarketOrigin.EXTERNAL),
                    List.of(new EventEvidence.Pointer(item.edition().orElseThrow(), Category.MARKET, Optional.empty())), Optional.empty());
            return contextManifest(journal, policy, new ContextModel.Policy("operational-context", "domestic", List.of(calendar),
                    List.of(recipe), policy.temporalPolicies()), List.of(calendarReader), cutoff);
        }
    }

    private static ProviderAcquisition operationalRuntime(Clock clock, Map<ProviderRequest.Product, Dataset> datasets,
            Map<ProviderRequest.Product, Set<String>> keys, ProviderAcquisition.Transport transport) {
        return operationalRuntime(clock, datasets, keys, transport, Map.of());
    }

    private static ProviderAcquisition operationalRuntime(Clock clock, Map<ProviderRequest.Product, Dataset> datasets,
            Map<ProviderRequest.Product, Set<String>> keys, ProviderAcquisition.Transport transport,
            Map<ProviderRequest.Product, ProviderQualification> permissions) {
        var providers = new EnumMap<Family, ProviderAcquisition.ProviderPolicy>(Family.class);
        var routes = new EnumMap<ProviderRequest.Product, ProviderAcquisition.RoutePolicy>(ProviderRequest.Product.class);
        var budget = new ProviderAcquisition.Budget(20, Duration.ofSeconds(1));
        for (var input : datasets.entrySet()) {
            var product = input.getKey();
            providers.put(product.provider(), new ProviderAcquisition.ProviderPolicy(List.of(budget), 1, 3, Duration.ofSeconds(2)));
            routes.put(product, new ProviderAcquisition.RoutePolicy(input.getValue().id().name(), product.schema(),
                    keys.getOrDefault(product, Set.of()), List.of(budget), Duration.ofMillis(500),
                    product == ProviderRequest.Product.UPSTOX_GLOBAL_HISTORY ? null
                            : Duration.ofSeconds(permissions.isEmpty() || product == ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS ? 1 : 20),
                    8192, 32, 1, Duration.ofMillis(2), Duration.ofSeconds(1), true));
        }
        var grants = new ArrayList<Entitlement.Grant>();
        for (var data : datasets.values()) {
            var category = data.categories().iterator().next().name();
            for (var operation : List.of(Operation.AUTO_ACQUIRE, Operation.DERIVE)) {
                var scope = new Entitlement.Scope(data.id(), Route.IN_MEMORY, category, Entitlement.Environment.SYNTHETIC,
                        Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, operation, data.entitlementReference());
                grants.add(operationalGrant(clock, scope));
            }
            if (!permissions.isEmpty() && data.equals(datasets.get(ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS))) {
                for (var field : List.of("news-headline", "news-summary", category)) {
                    for (var op : field.equals(category) ? List.of(Operation.FINGERPRINT)
                            : List.of(Operation.DERIVE, Operation.FINGERPRINT, Operation.RESEARCH)) {
                        grants.add(operationalGrant(clock, new Entitlement.Scope(data.id(), Route.IN_MEMORY, field,
                                Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY,
                                op, data.entitlementReference())));
                    }
                }
            }
            if (data.equals(datasets.get(ProviderRequest.Product.UPSTOX_GLOBAL_MASTER))) {
                grants.add(operationalGrant(clock, new Entitlement.Scope(data.id(), Route.IN_MEMORY, "MASTER",
                        Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY,
                        Operation.FINGERPRINT, data.entitlementReference())));
            }
            var processing = new Entitlement.Scope(data.id(), Route.IN_MEMORY, "wire-non-display",
                    Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, Operation.DERIVE, data.entitlementReference());
            grants.add(operationalGrant(clock, processing));
        }
        var catalog = new com.zerored.gmie.source.SourceCatalog(datasets.values().stream().map(data -> data.id().provider()).distinct()
                .map(provider -> new ProviderDefinition(provider, Qualification.QUALIFIED, true, true)).toList(), datasets.values());
        if (!permissions.isEmpty()) return ProviderAcquisition.qualifiedFixtures(
                new ProviderAcquisition.Settings(null, providers, routes), catalog,
                new Entitlement(clock, Set.of(TRUST), grants), clock, transport, permissions);
        return ProviderAcquisition.fixtures(new ProviderAcquisition.Settings(null, providers, routes), catalog,
                new Entitlement(clock, Set.of(TRUST), grants), clock, transport);
    }

    private static Entitlement.Grant operationalGrant(Clock clock, Entitlement.Scope scope) {
        return new Entitlement.Grant(scope.dataset().name() + "-" + scope.artifactOrField() + "-" + scope.operation(), 1, scope,
                Entitlement.Effect.ALLOW, clock.instant().minusSeconds(300), clock.instant().minusSeconds(300),
                clock.instant().plusSeconds(360), TRUST, List.of());
    }

    private static ProviderAcquisition.WireResponse wireJson(String content) {
        return new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(),
                content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void contextJournalReopensCrossSessionLineageAndRejectsRetrospectiveCorrectionVisibility() throws Exception {
        var fixture = new Fixture("context-lineage-v2");
        var start = fixture.clock.instant();
        var facts = crossSessionCandles(fixture, start);
        var first = facts.original();
        assertEquals(QUALIFIED, fixture.journal.append(facts.policy(), first).outcome());
        var syntheticRetrospectiveCommit = start.plusSeconds(18);
        fixture.clock.move(syntheticRetrospectiveCommit);
        assertEquals(CORRECTION, fixture.journal.append(facts.policy(), facts.correction()).outcome());
        var bounds = new TemporalEvidence.Window(start.minusSeconds(180), start.plusSeconds(180));
        var foreign = new com.zerored.gmie.context.ContextModel.Calendar("foreign", bounds,
                List.of(facts.binding().session()), fixtureCalendarPointer("context-foreign"));
        var domesticSession = new GlobalSession("fixture-nifty", "fixture-india", "fixture-cal", ZoneOffset.UTC,
                LocalDate.ofInstant(start, ZoneOffset.UTC), GlobalSession.Segment.SPECIAL,
                Optional.of(new TemporalEvidence.Window(start.plusSeconds(12), start.plusSeconds(120))));
        var domestic = new com.zerored.gmie.context.ContextModel.Calendar("domestic", bounds, List.of(domesticSession),
                fixtureCalendarPointer("context-domestic"));
        var calendarReaders = List.of(fixtureCalendarReader(foreign, start, false), fixtureCalendarReader(domestic, start, true));
        var policy = new com.zerored.gmie.context.ContextModel.Policy("fixture-context-restart", "domestic", List.of(foreign, domestic),
                List.of(contextRecipe("current", Observation.Role.CURRENT_MARKET, facts, first, facts.correction()),
                        contextRecipe("overnight", Observation.Role.OVERNIGHT, facts, first, facts.correction())), facts.policy().temporalPolicies());
        var preCut = start.plusSeconds(4);
        var delayedVisibilityCut = start.plusSeconds(15);
        var laterCut = start.plusSeconds(20);
        fixture.clock.move(laterCut);
        var current = contextManifest(fixture.journal, facts.policy(), policy, calendarReaders, preCut);
        var delayed = contextManifest(fixture.journal, facts.policy(), policy, calendarReaders, delayedVisibilityCut);
        var later = contextManifest(fixture.journal, facts.policy(), policy, calendarReaders, laterCut);
        var originalCarry = delayed.cells().getLast();
        var correctedCarry = later.cells().getLast();
        assertEquals(first.claim().revision(), current.cells().getFirst().evidence().orElseThrow().fact().claim().revision());
        assertEquals(first.claim().revision(), originalCarry.evidence().orElseThrow().fact().claim().revision());
        assertEquals(facts.correction().claim().revision(), correctedCarry.evidence().orElseThrow().fact().claim().revision());
        assertEquals(domesticSession, delayed.domestic().session().orElseThrow());
        assertEquals(Duration.ofSeconds(24), correctedCarry.age().orElseThrow().sourceAge());
        assertEquals(Duration.ofSeconds(2), correctedCarry.age().orElseThrow().availableAge());
        assertEquals(syntheticRetrospectiveCommit, correctedCarry.evidence().orElseThrow().journalVisibleAt().orElseThrow());
        assertEquals(List.of(first.claim().revision(), facts.correction().claim().revision()),
                correctedCarry.evidence().orElseThrow().lineage().stream().map(Eligibility.Edition::reference).toList());
        assertEquals(com.zerored.gmie.context.ContextModel.State.SESSION_CLOSED, later.cells().getFirst().state());

        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(current, contextManifest(reopened, facts.policy(), policy, calendarReaders, preCut));
        assertEquals(delayed, contextManifest(reopened, facts.policy(), policy, calendarReaders, delayedVisibilityCut));
        assertEquals(later, contextManifest(reopened, facts.policy(), policy, calendarReaders, laterCut));
        assertEquals(2, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
        assertTrue(reopened.outbox().prepare(facts.policy(), fixture.query(first, laterCut), UUID.randomUUID()).isEmpty());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void contextJournalRechecksWithdrawnExpiredAndPurgedSupportingEvidence() throws Exception {
        var fixture = new Fixture("context-expiry-v2");
        var start = fixture.clock.instant();
        var facts = crossSessionCandles(fixture, start);
        var first = facts.original();
        assertEquals(QUALIFIED, fixture.journal.append(facts.policy(), first).outcome());
        var firstContext = start.plusSeconds(9);
        fixture.clock.move(firstContext);
        var cfg = new com.zerored.gmie.context.ContextModel.Policy("fixture-context-expiry", "domestic", List.of(),
                List.of(contextRecipe("carry", Observation.Role.OVERNIGHT, facts, first)), facts.policy().temporalPolicies());
        assertEquals(com.zerored.gmie.context.ContextModel.State.QUALIFIED,
                contextManifest(fixture.journal, facts.policy(), cfg, List.of(), firstContext).cells().getFirst().state());
        var at = start.plusSeconds(13);
        fixture.clock.move(at);
        var marker = fixture.revision(first, "withdrawn", Observation.Change.WITHDRAWAL, first.claim().revision());
        var stamps = new EnumMap<Field, Stamp>(marker.temporal().clocks());
        for (var field : List.of(Field.PROVIDER_OBSERVATION, Field.CANDLE_START, Field.CANDLE_END)) {
            stamps.put(field, first.temporal().clocks().get(field));
        }
        var withdrawal = new Observation(marker.claim(), marker.category(), Observation.Role.OVERNIGHT, Optional.empty(),
                new TemporalEvidence(stamps, first.temporal().valid(), Optional.empty()),
                marker.provenance(), marker.quality(), marker.coverage());
        assertEquals(WITHDRAWAL, fixture.journal.append(facts.policy(), withdrawal).outcome());
        var later = fixture.advance();
        var result = contextManifest(fixture.journal, facts.policy(), cfg, List.of(), later).cells().getFirst();
        assertEquals(com.zerored.gmie.context.ContextModel.State.WITHDRAWN, result.state());
        assertTrue(result.evidence().isEmpty());
        assertEquals(com.zerored.gmie.context.ContextModel.State.QUALIFIED,
                contextManifest(fixture.journal, facts.policy(), cfg, List.of(), firstContext).cells().getFirst().state());

        reviewExpire("evidence", fixture.dataset.name(), "0");
        var expired = contextManifest(fixture.journal, facts.policy(), cfg, List.of(), firstContext).cells().getFirst();
        assertEquals(com.zerored.gmie.context.ContextModel.State.EXPIRED, expired.state());
        assertTrue(expired.evidence().isEmpty());
        assertEquals(2, fixture.journal.purgeExpired(256));
        assertEquals(WITHHELD, fixture.journal.append(facts.policy(), first).outcome());
        assertEquals(0, fixture.countEvidence());
        assertTrue(contextManifest(fixture.journal, facts.policy(), cfg, List.of(), later).cells().getFirst().evidence().isEmpty());
    }

    @Test
    void reviewContextDomesticAuthorityCannotBeBypassedWithPersistedIndiaVix() throws Exception {
        var fixture = new Fixture("review-domestic-authority-v2");
        var start = fixture.clock.instant();
        var facts = crossSessionCandles(fixture, start, "INDIA-VIX-FIXTURE");
        var first = withClock(facts.original(), Field.CONSUMER_DURABLE, start.plusSeconds(1));
        fixture.clock.move(start.plusSeconds(2));
        assertEquals(QUALIFIED, fixture.journal.append(facts.policy(), first).outcome());
        var reference = new Fixture("review-domestic-reference");
        var refPolicy = contextPublicationPolicy(reference);
        var bounds = new TemporalEvidence.Window(start.minusSeconds(180), start.plusSeconds(180));
        var session = facts.binding().session();
        var calendar = new ContextModel.Calendar("domestic", bounds, List.of(session),
                contextPublicationPointer(reference, "calendar"));
        var authority = new DomesticAuthority("fixture-s1-v1", facts.policy().dataset().id(), facts.binding().instrument(),
                DomesticAuthority.Underlying.INDIA_VIX, ContextModel.MarketOrigin.S1_INDIA_VIX, "domestic", reference.dataset,
                bounds, Set.of(Observation.Role.CURRENT_MARKET), contextPublicationPointer(reference, "authority"));
        appendContextPublication(reference, refPolicy, calendar.proof(), calendar.reference(), start.minusSeconds(7), true);
        appendContextPublication(reference, refPolicy, authority.proof(), authority.reference(), start.minusSeconds(6), true);
        var positive = new ContextModel.Recipe("india-vix", Observation.Role.CURRENT_MARKET,
                new ContextModel.Market(facts.binding(), "domestic", ContextModel.MarketOrigin.S1_INDIA_VIX),
                List.of(eventPointer(first)), Optional.empty());
        var wrong = new ContextModel.Recipe("nifty-spot", Observation.Role.CURRENT_MARKET,
                new ContextModel.Market(facts.binding(), "domestic", ContextModel.MarketOrigin.S1_NIFTY_SPOT),
                List.of(eventPointer(first)), Optional.empty());
        var policy = new ContextModel.Policy("fixture-authority", "domestic", List.of(calendar), List.of(positive, wrong),
                facts.policy().temporalPolicies(), Optional.of(new DomesticAuthority.Registry(reference.dataset, List.of(authority))));
        var at = start.plusSeconds(5);
        fixture.clock.move(at);
        reference.clock.move(at);
        var readers = List.<EventEvidence>of(new EventEvidence.Journal(reference.journal, refPolicy));
        var original = contextManifest(fixture.journal, facts.policy(), policy, readers, at);
        assertEquals(ContextModel.State.QUALIFIED, original.cells().getFirst().state());
        assertEquals(first, original.cells().getFirst().evidence().orElseThrow().fact());
        assertEquals(authority, original.cells().getFirst().domesticAuthority().orElseThrow().definition());
        assertEquals(ContextModel.State.INCOMPATIBLE, original.cells().getLast().state());
        assertTrue(original.cells().getLast().evidence().isEmpty());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var refRestart = new FixtureJournal(FixtureDatabase.activate(configuration), reference.clock);
        assertEquals(original, contextManifest(reopened, facts.policy(), policy,
                List.of(new EventEvidence.Journal(refRestart, refPolicy)), at));
        assertEquals(1, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void reviewContextScopedCoveragePreservesCheckKnowledgeAndWithholdsAfterPurge() throws Exception {
        for (boolean lateCommit : List.of(false, true)) {
            var fixture = new Fixture("review-context-coverage-" + lateCommit + "-v2");
            var start = fixture.clock.instant();
            var facts = crossSessionCandles(fixture, start);
            var check = start.plusSeconds(8);
            var interval = new TemporalEvidence.Window(start.minusSeconds(12), start.plusSeconds(5));
            var market = new ContextModel.Market(facts.binding(), "foreign", ContextModel.MarketOrigin.EXTERNAL);
            var monitor = new ContextModel.Monitoring("fixture-check", market.monitoringScope(),
                    ContextModel.MonitoringTime.SOURCE_OBSERVATION, ContextModel.Completeness.COMPLETE, Optional.of(check));
            var health = new ContextModel.Health(fixture.dataset, Observation.Coverage.NO_NEW_OBSERVATION,
                    ContextModel.Connection.CONNECTED, Optional.of(check), Optional.of(start.minusSeconds(15)), Optional.of(interval),
                    contextPublicationPointer(fixture, "coverage"), Optional.of(monitor));
            var proofPolicy = contextPublicationPolicy(fixture);
            fixture.clock.move(lateCommit ? start.plusSeconds(17) : start.plusSeconds(3));
            assertEquals(QUALIFIED, fixture.journal.append(facts.policy(), facts.original()).outcome());
            appendContextPublication(fixture, proofPolicy, health.proof(), health.reference(), start.plusSeconds(18), false);
            var at = start.plusSeconds(22);
            fixture.clock.move(at);
            var recipe = new ContextModel.Recipe("external", Observation.Role.OVERNIGHT, market,
                    List.of(eventPointer(facts.original())), Optional.of(health));
            var policy = new ContextModel.Policy("fixture-coverage-replay", "domestic", List.of(), List.of(recipe), facts.policy().temporalPolicies());
            var original = contextManifest(fixture.journal, facts.policy(), policy,
                    List.of(new EventEvidence.Journal(fixture.journal, proofPolicy)), at);
            var row = original.cells().getFirst();
            assertEquals(ContextModel.State.QUALIFIED, row.state());
            assertEquals(lateCommit ? ContextModel.State.QUALIFIED : ContextModel.State.CONFLICT, row.coverage().state());
            assertEquals(Duration.ofSeconds(26), row.age().orElseThrow().sourceAge());
            if (lateCommit) {
                assertTrue(row.evidence().orElseThrow().journalVisibleAt().orElseThrow().isAfter(check));
                assertTrue(row.coverage().health().isPresent());
            } else {
                assertTrue(row.evidence().orElseThrow().journalVisibleAt().orElseThrow().isBefore(check));
                assertTrue(row.coverage().health().isEmpty());
            }
            var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
            var readers = List.<EventEvidence>of(new EventEvidence.Journal(reopened, proofPolicy));
            assertEquals(original, contextManifest(reopened, facts.policy(), policy, readers, at));
            assertEquals(2, fixture.countEvidence());
            assertEquals(0, fixture.countOutputs());
            if (!lateCommit) {
                expireMarketOnly(fixture.dataset.name());
                var expired = contextManifest(reopened, facts.policy(), policy, readers, at).cells().getFirst();
                assertEquals(ContextModel.State.EXPIRED, expired.state());
                assertEquals(ContextModel.State.EXPIRED, expired.coverage().state());
                assertEquals(1, reopened.purgeExpired(256));
                var purged = contextManifest(reopened, facts.policy(), policy, readers, at).cells().getFirst();
                assertTrue(purged.evidence().isEmpty());
                assertEquals(ContextModel.State.EXPIRED, purged.coverage().state());
                assertEquals(WITHHELD, reopened.append(facts.policy(), facts.original()).outcome());
                assertEquals(1, fixture.countEvidence());
            }
        }
    }

    @Test
    void constituentAuthorityUsesCommittedVisibilityAndReopensHistoricalCorrections() throws Exception {
        var fixture = new Fixture("constituent-history");
        var start = fixture.clock.instant();
        var policy = constituentPolicy(fixture, null);
        var company = new ConstituentAuthority.CompanyId("synthetic-nifty-member");
        var covered = new Window(start.minusSeconds(5), start.plusSeconds(120));
        var legal = new ConstituentAuthority.Entity(company, ConstituentAuthority.EntityKind.LEGAL_COMPANY, covered, List.of());
        var original = new ConstituentAuthority.Membership("synthetic-v1", covered,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company),
                List.of(new ConstituentAuthority.MembershipRow(company, Optional.empty(), true, covered)));
        var corrected = new ConstituentAuthority.Membership("synthetic-v2", covered,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company), List.of(
                        new ConstituentAuthority.MembershipRow(company, Optional.empty(), true,
                                new Window(covered.from(), start.plusSeconds(9))),
                        new ConstituentAuthority.MembershipRow(company, Optional.empty(), false,
                                new Window(start.plusSeconds(9), covered.until()))));
        // The payload clocks intentionally precede the transaction visibility boundary.
        var legalFact = constituentFact(fixture, legal, "first", null, start);
        var root = constituentFact(fixture, original, "first", null, start);
        fixture.clock.move(start.plusSeconds(3));
        assertEquals(QUALIFIED, fixture.journal.append(policy, legalFact).outcome());
        assertEquals(QUALIFIED, fixture.journal.append(policy, root).outcome());
        assertEquals(DUPLICATE, fixture.journal.append(policy, root).outcome());
        var amended = constituentFact(fixture, corrected, "corrected", root.claim().revision(), start.plusSeconds(11));
        fixture.clock.move(start.plusSeconds(20));
        assertEquals(CORRECTION, fixture.journal.append(policy, amended).outcome());

        var registry = new ConstituentAuthority.Registry("fixture-authority", fixture.dataset, List.of(
                new ConstituentAuthority.Stream(ConstituentAuthority.Kind.ENTITY, legal.subject(),
                        List.of(constituentEdition(legalFact, legal))),
                new ConstituentAuthority.Stream(ConstituentAuthority.Kind.MEMBERSHIP, original.subject(),
                        List.of(constituentEdition(root, original), constituentEdition(amended, corrected)))));
        fixture.clock.move(start.plusSeconds(25));
        var early = constituentPlan(fixture.journal, policy, registry, company, start, start.plusSeconds(1));
        assertEquals(ConstituentPlan.State.HISTORICALLY_UNAVAILABLE, early.universe().state());
        assertTrue(early.independentTargets().isEmpty());
        var beforeCut = start.plusSeconds(16);
        var before = constituentPlan(fixture.journal, policy, registry, company, start.plusSeconds(10), beforeCut);
        assertEquals(List.of(company), before.independentTargets());
        assertEquals(root.claim().revision(), before.universe().proof().orElseThrow().publication().claim().revision());
        assertTrue(before.universe().proof().orElseThrow().journalVisibleAt().orElseThrow().isAfter(start.plusSeconds(1)));
        var after = constituentPlan(fixture.journal, policy, registry, company, start.plusSeconds(10), start.plusSeconds(25));
        assertTrue(after.monitoringTargets().isEmpty());
        assertEquals(ConstituentAuthority.MembershipStatus.NON_MEMBER, after.decisions().getFirst().atOccurrence());
        assertEquals(List.of(root.claim().revision(), amended.claim().revision()),
                after.universe().proof().orElseThrow().lineage().stream().map(Eligibility.Edition::reference).toList());

        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(early, constituentPlan(restarted, policy, registry, company, start, start.plusSeconds(1)));
        assertEquals(before, constituentPlan(restarted, policy, registry, company, start.plusSeconds(10), beforeCut));
        assertEquals(after, constituentPlan(restarted, policy, registry, company, start.plusSeconds(10), start.plusSeconds(25)));
        assertTrue(restarted.outbox().prepare(policy, fixture.query(root, beforeCut), UUID.randomUUID()).isEmpty());
        assertEquals(3, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void acquisitionRechecksCommittedMembershipRevisionWithoutChangingHistoricalInterpretation() throws Exception {
        var fixture = new Fixture("constituent-acquisition-review");
        var start = fixture.created;
        var policy = constituentPolicy(fixture, null);
        var company = new ConstituentAuthority.CompanyId("fixture-listed-member");
        var window = new Window(start.minusSeconds(5), start.plusSeconds(180));
        var isin = "XY0000000011";
        var instrument = new ProviderRequest.NewsInstrument(company, isin);
        var entity = new ConstituentAuthority.Entity(company, ConstituentAuthority.EntityKind.LEGAL_COMPANY, window,
                List.of(new ConstituentAuthority.Security("fixture-cash", Optional.of(isin), window,
                        List.of(new ConstituentAuthority.Listing("fixture-nse", "NSE", window)))));
        var first = new ConstituentAuthority.Membership("initial-cohort", window,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company),
                List.of(new ConstituentAuthority.MembershipRow(company, Optional.empty(), true, window)));
        var changed = new ConstituentAuthority.Membership("corrected-cohort", window,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company),
                List.of(new ConstituentAuthority.MembershipRow(company, Optional.empty(), true, new Window(window.from(), start.plusSeconds(90))),
                        new ConstituentAuthority.MembershipRow(company, Optional.empty(), false, new Window(start.plusSeconds(90), window.until()))));
        var identity = constituentFact(fixture, entity, "first", null, start.plusSeconds(2));
        var initial = constituentFact(fixture, first, "first", null, start.plusSeconds(3));
        fixture.clock.move(start.plusSeconds(10));
        assertEquals(QUALIFIED, fixture.journal.append(policy, identity).outcome());
        assertEquals(QUALIFIED, fixture.journal.append(policy, initial).outcome());
        var entityStream = new ConstituentAuthority.Stream(entity.kind(), entity.subject(), List.of(constituentEdition(identity, entity)));
        var firstEdition = constituentEdition(initial, first);
        var firstRegistry = new ConstituentAuthority.Registry("fixture-current-membership", fixture.dataset,
                List.of(entityStream, new ConstituentAuthority.Stream(first.kind(), first.subject(), List.of(firstEdition))));
        var planner = new ConstituentPlanner(eventSettings(), firstRegistry, Optional.of(new EventEvidence.Journal(fixture.journal, policy)));
        fixture.clock.move(start.plusSeconds(95));
        var planningTime = start.plusSeconds(65);
        var planningCut = new Cut(planningTime, planningTime, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var planned = ProviderRequest.constituentNews(planner, planningCut, List.of(instrument), 1, 5).orElseThrow();
        var historical = constituentPlan(fixture.journal, policy, firstRegistry, company, start.plusSeconds(95), start.plusSeconds(95));
        assertEquals(List.of(company), historical.independentTargets());

        // An earlier payload clock cannot make a correction acquired after the historical cutoff visible earlier.
        var correction = constituentFact(fixture, changed, "corrected", initial.claim().revision(), start.plusSeconds(70));
        fixture.clock.move(start.plusSeconds(100));
        assertEquals(CORRECTION, fixture.journal.append(policy, correction).outcome());
        var fullRegistry = new ConstituentAuthority.Registry(firstRegistry.version(), fixture.dataset, List.of(entityStream,
                new ConstituentAuthority.Stream(first.kind(), first.subject(), List.of(firstEdition, constituentEdition(correction, changed)))));
        fixture.clock.move(start.plusSeconds(101));
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(historical, constituentPlan(reopened, policy, fullRegistry, company, start.plusSeconds(95), start.plusSeconds(95)));
        var current = constituentPlan(reopened, policy, fullRegistry, company, fixture.clock.instant(), fixture.clock.instant());
        assertEquals(ConstituentAuthority.MembershipStatus.NON_MEMBER, current.decisions().getFirst().atDecision());
        assertEquals(Optional.of(start.plusSeconds(100)), current.universe().proof().orElseThrow().journalVisibleAt());

        var syntheticNews = new Dataset(new DatasetId(PROVIDER, "review-no-provider-news"), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-wire", "fixture-wire-rights");
        var catalog = new com.zerored.gmie.source.SourceCatalog(
                List.of(new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true)), List.of(syntheticNews));
        var product = planned.product();
        var budget = new ProviderAcquisition.Budget(5, Duration.ofSeconds(1));
        var configuration = new ProviderAcquisition.Settings(null, Map.of(Family.UPSTOX,
                new ProviderAcquisition.ProviderPolicy(List.of(budget), 1, 2, Duration.ofSeconds(5))),
                Map.of(product, new ProviderAcquisition.RoutePolicy(syntheticNews.id().name(), product.schema(), Set.of(), List.of(budget),
                        Duration.ofMillis(500), null, 4096, 5, 1, Duration.ofMillis(2), Duration.ofSeconds(1), true)));
        var grants = List.of("PUBLICATION", "wire-non-display").stream().map(field -> new Entitlement.Grant(field, 1,
                new Entitlement.Scope(syntheticNews.id(), Route.IN_MEMORY, field, Entitlement.Environment.SYNTHETIC,
                        Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY,
                        field.equals("PUBLICATION") ? Operation.AUTO_ACQUIRE : Operation.DERIVE, syntheticNews.entitlementReference()),
                Entitlement.Effect.ALLOW, window.from(), window.from(), window.until(), TRUST, List.of())).toList();
        var reopenedPlanner = new ConstituentPlanner(eventSettings(), fullRegistry, Optional.of(new EventEvidence.Journal(reopened, policy)));
        var reconstructed = ProviderRequest.constituentNews(reopenedPlanner, planningCut, List.of(instrument), 1, 5).orElseThrow();
        assertEquals(planned.uri(), reconstructed.uri());
        try (var runtime = ProviderAcquisition.fixtures(configuration, catalog,
                new Entitlement(fixture.clock, Set.of(TRUST), grants), fixture.clock,
                (request, timeout, maxBytes) -> fail("Superseded membership reached fixture transport"))) {
            for (var earlierPlan : List.of(planned, reconstructed)) {
                var result = runtime.fetch(new ProviderAcquisition.Plan(syntheticNews.id(), earlierPlan, Entitlement.Environment.SYNTHETIC));
                assertEquals(ProviderAcquisition.State.UNAUTHORIZED, result.diagnostics().state());
                assertEquals(0, result.diagnostics().attempts());
            }
        }
        assertEquals(3, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void constituentAuthorityRechecksAuthorizationExpiryAndPurgeBeforeAnyNewPlan() throws Exception {
        var fixture = new Fixture("constituent-retention");
        var start = fixture.clock.instant();
        var policy = constituentPolicy(fixture, null);
        var company = new ConstituentAuthority.CompanyId("retained-fixture-company");
        var covered = new Window(start.minusSeconds(5), start.plusSeconds(120));
        var legal = new ConstituentAuthority.Entity(company, ConstituentAuthority.EntityKind.LEGAL_COMPANY, covered, List.of());
        var definition = new ConstituentAuthority.Membership("retained-fixture-cohort", covered,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company),
                List.of(new ConstituentAuthority.MembershipRow(company, Optional.empty(), true, covered)));
        var legalFact = constituentFact(fixture, legal, "first", null, start);
        var membership = constituentFact(fixture, definition, "first", null, start);
        fixture.clock.move(start.plusSeconds(3));
        assertEquals(QUALIFIED, fixture.journal.append(policy, legalFact).outcome());
        assertEquals(QUALIFIED, fixture.journal.append(policy, membership).outcome());
        var registry = new ConstituentAuthority.Registry("fixture-authority", fixture.dataset, List.of(
                new ConstituentAuthority.Stream(ConstituentAuthority.Kind.ENTITY, legal.subject(),
                        List.of(constituentEdition(legalFact, legal))),
                new ConstituentAuthority.Stream(ConstituentAuthority.Kind.MEMBERSHIP, definition.subject(),
                        List.of(constituentEdition(membership, definition)))));
        var cut = start.plusSeconds(10);
        fixture.clock.move(cut);
        assertEquals(List.of(company), constituentPlan(fixture.journal, policy, registry, company, start, cut).independentTargets());
        var denied = constituentPlan(fixture.journal, constituentPolicy(fixture, Operation.DERIVE), registry, company, start, cut);
        assertEquals(ConstituentPlan.State.UNAUTHORIZED, denied.universe().state());
        assertTrue(denied.independentTargets().isEmpty());
        reviewExpire("evidence", fixture.dataset.name(), "0");
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var expired = constituentPlan(restarted, policy, registry, company, start, cut);
        assertEquals(ConstituentPlan.State.EXPIRED, expired.universe().state());
        assertTrue(expired.universe().proof().isEmpty());
        assertTrue(expired.independentTargets().isEmpty());
        assertEquals(2, restarted.purgeExpired(256));
        assertEquals(WITHHELD, restarted.append(policy, membership).outcome());
        assertEquals(WITHHELD, restarted.append(policy, legalFact).outcome());
        assertTrue(constituentPlan(restarted, policy, registry, company, start, cut).monitoringTargets().isEmpty());
        assertEquals(0, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void reviewConstituentOverlappingAliasRemainsUncertainAfterJournalReopening() throws Exception {
        verifyConstituentAliasVisibility("overlap", 33, false);
    }

    @Test
    void reviewConstituentBackdatedAliasCannotCrossLaterJournalVisibility() throws Exception {
        verifyConstituentAliasVisibility("later", 43, false);
    }

    @Test
    void reviewConstituentMissingCommitWitnessDoesNotEstablishHistoricalAbsence() throws Exception {
        verifyConstituentAliasVisibility("unwitnessed", 33, true);
    }

    private static void verifyConstituentAliasVisibility(String scenario, long appendAt, boolean interrupted) throws Exception {
        var fixture = new Fixture("review-constituent-" + scenario);
        var start = fixture.clock.instant();
        var policy = constituentPolicy(fixture, null);
        var window = new Window(start.minusSeconds(5), start.plusSeconds(120));
        var a = new ConstituentAuthority.CompanyId("invented-a");
        var b = new ConstituentAuthority.CompanyId("invented-b");
        var entityA = new ConstituentAuthority.Entity(a, ConstituentAuthority.EntityKind.LEGAL_COMPANY, window, List.of());
        var entityB = new ConstituentAuthority.Entity(b, ConstituentAuthority.EntityKind.LEGAL_COMPANY, window, List.of());
        var manifest = new ConstituentAuthority.Membership("invented-coverage", window,
                ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(a, b), List.of(
                        new ConstituentAuthority.MembershipRow(a, Optional.empty(), true, window),
                        new ConstituentAuthority.MembershipRow(b, Optional.empty(), true, window)));
        var first = new ConstituentAuthority.Alias("old-name", a, ConstituentAuthority.AliasKind.OFFICIAL_NAME, "SAME",
                Optional.empty(), window);
        var competing = new ConstituentAuthority.Alias("competing-name", b, ConstituentAuthority.AliasKind.OFFICIAL_NAME, "SAME",
                Optional.empty(), window);
        var streams = new ArrayList<ConstituentAuthority.Stream>();
        fixture.clock.move(start.plusSeconds(11));
        for (var definition : List.<ConstituentAuthority.Definition>of(entityA, entityB, manifest, first)) {
            var fact = constituentFact(fixture, definition, "first", null, start.plusSeconds(10));
            assertEquals(QUALIFIED, fixture.journal.append(policy, fact).outcome());
            streams.add(new ConstituentAuthority.Stream(definition.kind(), definition.subject(), List.of(constituentEdition(fact, definition))));
        }
        var original = constituentFact(fixture, competing, "first", null, start.plusSeconds(30));
        var stamps = new EnumMap<Field, Stamp>(original.temporal().clocks());
        var overlap = Stamp.bounded(start.plusSeconds(30), start.plusSeconds(40), Origin.SYNTHETIC, "fixture-uncertainty");
        stamps.put(Field.AVAILABILITY, overlap);
        stamps.put(Field.QUALIFICATION, overlap);
        stamps.put(Field.CONSUMER_DURABLE,
                Stamp.bounded(start.plusSeconds(31), start.plusSeconds(41), Origin.SYNTHETIC, "fixture-consumer"));
        boolean bounded = !interrupted && appendAt < 35;
        var competingFact = bounded ? new Observation(original.claim(), original.category(), original.role(), original.value(),
                new TemporalEvidence(stamps, Optional.empty(), Optional.empty()), original.provenance(), original.quality(), original.coverage())
                : original;
        streams.add(new ConstituentAuthority.Stream(competing.kind(), competing.subject(), List.of(constituentEdition(competingFact, competing))));
        var registry = new ConstituentAuthority.Registry("fixture-authority", fixture.dataset, streams);
        fixture.clock.move(start.plusSeconds(appendAt));
        if (interrupted) {
            var writer = fixture.withFault(FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY);
            assertThrows(InjectedFailure.class, () -> writer.append(policy, competingFact));
        } else {
            assertEquals(QUALIFIED, fixture.journal.append(policy, competingFact).outcome());
        }

        fixture.clock.move(start.plusSeconds(50));
        var cut = new Cut(start.plusSeconds(35), start.plusSeconds(35), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var before = new Cut(start.plusSeconds(25), start.plusSeconds(25), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var after = new Cut(start.plusSeconds(45), start.plusSeconds(45), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var proof = new EventEvidence.Journal(restarted, policy).readAt(eventPointer(competingFact), cut);
        if (interrupted) {
            assertEquals(EventEvidence.Status.MISSING, proof.status());
            assertFalse(proof.knownLater());
            assertEquals(ConstituentPlan.State.MISSING_EVIDENCE,
                    constituentAliasPlan(restarted, policy, registry, start, cut).decisions().getFirst().state());
            fixture.clock.move(start.plusSeconds(43));
            assertEquals(1, restarted.recoverVisibility(policy));
            fixture.clock.move(start.plusSeconds(50));
        } else {
            assertEquals(EventEvidence.Status.TEMPORAL, proof.status());
            assertEquals(appendAt > 35, proof.knownLater());
            if (appendAt < 35) assertEquals(Optional.of(Reason.FUTURE), proof.clockReason());
        }

        var historic = constituentAliasPlan(fixture.journal, policy, registry, start, cut);
        if (interrupted || appendAt > 35) {
            assertEquals(List.of(a), historic.independentTargets());
        } else {
            assertEquals(ConstituentPlan.State.TEMPORALLY_UNCERTAIN, historic.decisions().getFirst().state());
            assertTrue(historic.independentTargets().isEmpty());
        }
        assertEquals(List.of(a), constituentAliasPlan(restarted, policy, registry, start, before).independentTargets());
        assertEquals(historic, constituentAliasPlan(restarted, policy, registry, start, cut));
        var later = constituentAliasPlan(restarted, policy, registry, start, after);
        assertEquals(bounded ? ConstituentPlan.State.TEMPORALLY_UNCERTAIN : ConstituentPlan.State.AMBIGUOUS,
                later.decisions().getFirst().state());
        assertTrue(later.independentTargets().isEmpty());
        assertEquals(5, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    private static ConstituentPlan.Result constituentAliasPlan(FixtureJournal journal, Policy policy,
            ConstituentAuthority.Registry registry, Instant start, Cut cut) {
        return new ConstituentPlanner(eventSettings(), registry, Optional.of(new EventEvidence.Journal(journal, policy)))
                .plan(new ConstituentPlan.Request(ConstituentAuthority.INDEX, cut,
                        new ConstituentPlan.EventSpan(start.plusSeconds(20), start.plusSeconds(20)),
                        List.of(new ConstituentPlan.Mention(new ConstituentPlan.AliasText("SAME", Optional.empty(), Optional.empty()),
                                ConstituentPlan.MentionRole.DIRECT_SUBJECT, Optional.empty()))));
    }

    @Test
    void newsJournalCommittedVisibilityRevisionAndWithdrawalReopenAtExactCuts() throws Exception {
        var news = new NewsFixture("chronology");
        var fixture = news.fixture;
        var start = fixture.created;
        var first = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 12);
        var correction = news.edition("corrected", Observation.Change.CORRECTION, first, "Aurora reported lower profit.", 21);
        var withdrawn = news.edition("withdrawn", Observation.Change.WITHDRAWAL, correction, "", 46);
        fixture.clock.move(start.plusSeconds(18));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, first.marker()).outcome());
        assertEquals(DUPLICATE, fixture.journal.append(news.policy, first.marker()).outcome());
        fixture.clock.move(start.plusSeconds(40));
        assertEquals(CORRECTION, fixture.journal.append(news.policy, correction.marker()).outcome());
        fixture.clock.move(start.plusSeconds(55));
        assertEquals(WITHDRAWAL, fixture.journal.append(news.policy, withdrawn.marker()).outcome());
        fixture.clock.move(start.plusSeconds(85));
        var history = news.request(30, null, first, correction, withdrawn);
        var corrected = news.request(50, 30L, first, correction, withdrawn);
        var after = news.request(68, 50L, first, correction, withdrawn);
        var before = news.engine(fixture.journal, null).assess(history);
        assertEquals(1, before.events().size(), () -> before.sources().toString());
        assertEquals(FinancialTextInterpreter.Sentiment.POSITIVE, before.events().getFirst().sentiment());
        assertTrue(before.sources().stream().anyMatch(source -> source.edition().equals(correction.marker().claim().revision())
                && source.state() == NewsModel.State.LATER));
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var reopened = news.engine(restarted, null);
        assertEquals(before, reopened.assess(history));
        var amended = reopened.assess(corrected).events().getFirst();
        assertEquals(EventModel.Novelty.CORRECTION, amended.novelty());
        assertEquals(FinancialTextInterpreter.Sentiment.NEGATIVE, amended.sentiment());
        var support = amended.findings().getFirst().support();
        assertEquals(correction.marker().claim().revision(), support.revision());
        assertEquals(start.plusSeconds(40), support.journalVisibleAt().orElseThrow());
        assertEquals(start.plusSeconds(40), support.timing().availability().latest());
        assertEquals(NewsModel.State.WITHDRAWN, reopened.assess(after).events().getFirst().state());
        assertTrue(restarted.outbox().prepare(news.policy, fixture.query(first.marker(), start.plusSeconds(30)), UUID.randomUUID()).isEmpty());
        assertTrue(restarted.outbox().prepare(news.policy, fixture.query(correction.marker(), start.plusSeconds(50)), UUID.randomUUID()).isEmpty());
        assertEquals(3, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
        try (var connection = database();
                var statement = connection.prepareStatement("SELECT source_evidence::text FROM gmie_fixture.evidence WHERE dataset=?")) {
            statement.setString(1, fixture.dataset.name());
            try (var rows = statement.executeQuery()) {
                int count = 0;
                while (rows.next()) {
                    assertFalse(rows.getString(1).contains("Aurora reported"));
                    count++;
                }
                assertEquals(3, count);
            }
        }
    }

    @Test
    void newsJournalRechecksExpiredTextRightsAndRetentionAndBlocksReplayAfterPurge() throws Exception {
        var news = new NewsFixture("retention");
        var fixture = news.fixture;
        var start = fixture.created;
        // This assertion predates actual PostgreSQL purge time, independently of the application cutoff.
        var first = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported improved results.", -5);
        fixture.clock.move(start.plusSeconds(20));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, first.marker()).outcome());
        fixture.clock.move(start.plusSeconds(35));
        var request = news.request(25, null, first);
        var qualified = news.engine(fixture.journal, null).assess(request);
        assertEquals(1, qualified.events().size(), () -> qualified.sources().toString());
        assertEquals(FinancialTextInterpreter.Sentiment.POSITIVE, qualified.events().getFirst().sentiment());
        var denied = news.engine(fixture.journal, "news-headline").assess(request);
        assertEquals(NewsModel.State.UNAUTHORIZED, denied.sources().getFirst().state());
        assertTrue(denied.events().isEmpty());

        // The separately scoped headline grant expires at T+60 while the journal and other grants stay available.
        fixture.clock.move(start.plusSeconds(65));
        var expiredText = news.engine(fixture.journal, null).assess(request);
        assertEquals(NewsModel.State.UNAUTHORIZED, expiredText.sources().getFirst().state());
        assertTrue(expiredText.events().isEmpty());
        fixture.clock.move(start.plusSeconds(35));
        reviewExpire("evidence", fixture.dataset.name(), "0");
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var expiredFixture = news.engine(restarted, null).assess(request);
        assertEquals(NewsModel.State.EXPIRED, expiredFixture.sources().getFirst().state());
        assertTrue(expiredFixture.events().isEmpty());
        assertEquals(1, restarted.purgeExpired(256));
        assertEquals(WITHHELD, restarted.append(news.policy, first.marker()).outcome());
        assertTrue(news.engine(restarted, null).assess(request).events().isEmpty());
        assertEquals(0, fixture.countEvidence());
        assertEquals(0, fixture.countOutputs());
    }

    @Test
    void newsJournalMonitoringUsesReceiptAndTheActualCommitWitnessAtCheckTime() {
        var news = new NewsFixture("coverage");
        var fixture = news.fixture;
        var start = fixture.created;
        var story = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported improved results.", 12);
        var scope = story.delivery().scope();
        var ref = fixture.ref("invented-news-monitor", "one");
        var proof = new NewsModel.Monitor(scope, new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty()),
                NewsModel.MonitorState.COMPLETE, new Window(start.minusSeconds(10), start.plusSeconds(30)), start.plusSeconds(30), 0,
                "invented-news-route");
        var clocks = new EnumMap<Field, Stamp>(Field.class);
        for (var field : List.of(Field.FIRST_OBSERVED, Field.SOURCE_PUBLICATION, Field.RECEIPT, Field.FIRST_KNOWN,
                Field.AVAILABILITY, Field.QUALIFICATION)) {
            clocks.put(field, Stamp.exact(start.plusSeconds(31), Origin.SYNTHETIC, "invented-monitor-clock"));
        }
        var marker = new Observation(new Observation.Claim(ref, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(proof.reference())),
                new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("invented-monitor"),
                        com.zerored.gmie.source.SourceCatalog.NEWS_FIXTURE_SCHEMA, "invented", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        fixture.clock.move(start.plusSeconds(35));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, marker).outcome());
        fixture.clock.move(start.plusSeconds(40));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, story.marker()).outcome());
        fixture.clock.move(start.plusSeconds(65));
        var request = new NewsModel.Request(news.cut(60), Optional.empty(), new EventModel.Forecast(1),
                List.of(story.delivery()), Set.of(scope), List.of(proof));
        var current = news.engine(fixture.journal, null).assess(request);
        assertEquals(NewsModel.Coverage.NO_QUALIFYING_NEWS, current.coverage().get(scope).state());
        assertEquals(FinancialTextInterpreter.Sentiment.POSITIVE, current.events().getFirst().sentiment());
        assertEquals(start.plusSeconds(40), current.events().getFirst().findings().getFirst().support().timing().availability().latest());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(current, news.engine(reopened, null).assess(request));
    }

    @Test
    void newsReviewAttributedCopiesFollowTheCanonicalOriginAndItsLifecycleAfterReopening() {
        var news = new NewsFixture("review-origin");
        var fixture = news.fixture;
        var start = fixture.created;
        var origin = new NewsEvidence.Attribution(NewsEvidence.Reporting.ORIGINAL, news.story, "invented-origin");
        var identity = new EventModel.IdentityProof(new EventModel.Coordinates("invented-event-issuer", "IN", news.company.value(),
                EventTaxonomy.Kind.CORPORATE_DISCLOSURE, "invented-announcement", "invented-scope", Optional.empty()),
                "invented-event-proof", Stamp.exact(start.plusSeconds(8), Origin.SYNTHETIC, "invented-proof-clock"));
        var original = news.edition(news.story, origin, Optional.of(identity), "original", Observation.Change.ORIGINAL, null,
                "Aurora reported higher profit.", 14);
        var copy = news.edition(new NewsEvidence.StoryId("invented-other-wire", "copy"),
                new NewsEvidence.Attribution(NewsEvidence.Reporting.REPRINT, news.story, "invented-editorial-link"),
                Optional.empty(), "copy", Observation.Change.ORIGINAL, null, "Aurora reported higher profit than last year.", 29);
        var correction = news.edition("corrected", Observation.Change.CORRECTION, original, "Aurora issued a complex disclosure.", 47);
        var withdrawal = news.edition("withdrawal", Observation.Change.WITHDRAWAL, correction, "", 67);
        fixture.clock.move(start.plusSeconds(18));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, original.marker()).outcome());
        fixture.clock.move(start.plusSeconds(35));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, copy.marker()).outcome());
        fixture.clock.move(start.plusSeconds(52));
        assertEquals(CORRECTION, fixture.journal.append(news.policy, correction.marker()).outcome());
        fixture.clock.move(start.plusSeconds(70));
        assertEquals(WITHDRAWAL, fixture.journal.append(news.policy, withdrawal.marker()).outcome());
        fixture.clock.move(start.plusSeconds(85));
        var initial = news.request(45, null, original, copy, correction, withdrawal);
        var amended = news.request(60, 45L, original, copy, correction, withdrawal);
        var after = news.request(75, 45L, original, copy, correction, withdrawal);
        var engine = news.engine(fixture.journal, null);
        var before = engine.assess(initial);
        var event = before.events().getFirst();
        assertEquals(1, before.events().size());
        assertEquals(EventEngine.eventId(identity.coordinates()), event.id());
        assertEquals(Set.of(original.marker().claim().revision(), copy.marker().claim().revision()), event.contributors());
        assertEquals(FinancialTextInterpreter.Sentiment.POSITIVE, event.sentiment());
        var unresolved = engine.assess(amended);
        assertTrue(unresolved.events().isEmpty());
        assertTrue(unresolved.sources().stream().anyMatch(status -> status.edition().equals(copy.marker().claim().revision())
                && status.state() == NewsModel.State.ORIGIN_UNRESOLVED));
        var withdrawn = engine.assess(after);
        assertEquals(NewsModel.State.WITHDRAWN, withdrawn.events().getFirst().state());
        assertTrue(withdrawn.aggregates().getFirst().evidence().isEmpty());
        var reopened = news.engine(new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock), null);
        assertEquals(before, reopened.assess(initial));
        assertEquals(unresolved, reopened.assess(amended));
        assertEquals(withdrawn, reopened.assess(after));
    }

    @Test
    void newsReviewMonitoringCountsSupersededReceiptsAndHonorsTheCommitBoundary() {
        var news = new NewsFixture("review-monitor");
        var fixture = news.fixture;
        var start = fixture.created;
        var original = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 28);
        var correction = news.edition("corrected", Observation.Change.CORRECTION, original, "Aurora reported lower profit.", 52);
        var lateStory = new NewsEvidence.StoryId("invented-other-wire", "backdated");
        var late = news.edition(lateStory, new NewsEvidence.Attribution(NewsEvidence.Reporting.ORIGINAL, lateStory, "invented-origin"),
                Optional.empty(), "late", Observation.Change.ORIGINAL, null, "Aurora reported improved results.", 25);
        var scope = original.delivery().scope();
        fixture.clock.move(start.plusSeconds(31));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, original.marker()).outcome());
        fixture.clock.move(start.plusSeconds(54));
        assertEquals(CORRECTION, fixture.journal.append(news.policy, correction.marker()).outcome());
        fixture.clock.move(start.plusSeconds(60));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, late.marker()).outcome());
        var zero = news.monitor("zero", scope, 10, 56, 61, 62, 0);
        var one = news.monitor("one", scope, 10, 56, 61, 62, 1);
        fixture.clock.move(start.plusSeconds(70));
        var request = new NewsModel.Request(news.cut(65), Optional.empty(), new EventModel.Forecast(1),
                List.of(original.delivery(), original.delivery(), correction.delivery(), late.delivery()), Set.of(scope), List.of(zero));
        var before = news.engine(fixture.journal, null).assess(request);
        assertEquals(NewsModel.Coverage.CONFLICTED, before.coverage().get(scope).state());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(before, news.engine(reopened, null).assess(request));
        var exact = new EventEvidence.Journal(reopened, news.policy);
        assertEquals(EventEvidence.Status.SUPERSEDED, exact.readAt(original.delivery().edition().pointer(), news.cut(56)).status());
        var witness = exact.newsReceiptAt(original.delivery().edition().pointer(), news.cut(56)).witness().orElseThrow();
        assertEquals(original.marker().claim().revision(), witness.edition());
        assertEquals(start.plusSeconds(28), witness.received().latest());
        assertEquals(Optional.of(start.plusSeconds(31)), witness.journalVisibleAt());
        assertTrue(exact.newsReceiptAt(late.delivery().edition().pointer(), news.cut(56)).knownLater());
        var accurate = new NewsModel.Request(request.cut(), request.comparison(), request.horizon(), request.deliveries(),
                request.coverageScopes(), List.of(one));
        assertEquals(NewsModel.Coverage.FOUND_WITHHELD, news.engine(reopened, null).assess(accurate).coverage().get(scope).state());
    }

    @Test
    void newsReviewExpiredAndPurgedReceiptsCannotProveAnEmptyMonitoringInterval() throws Exception {
        var news = new NewsFixture("review-receipt-expiry");
        var fixture = news.fixture;
        var start = fixture.created;
        var original = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", -5);
        var scope = original.delivery().scope();
        fixture.clock.move(start.plusSeconds(10));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, original.marker()).outcome());
        var zero = news.monitor("empty", scope, -20, 26, 30, 32, 0);
        fixture.clock.move(start.plusSeconds(40));
        var present = new NewsModel.Request(news.cut(35), Optional.empty(), new EventModel.Forecast(1),
                List.of(original.delivery()), Set.of(scope), List.of(zero));
        assertEquals(NewsModel.Coverage.CONFLICTED, news.engine(fixture.journal, null).assess(present).coverage().get(scope).state());
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var statement = owner.prepareStatement("UPDATE gmie_fixture.evidence SET expires_ns=0 WHERE dataset=? AND logical_id=?")) {
            statement.setString(1, fixture.dataset.name());
            statement.setString(2, original.marker().claim().revision().logicalId().key());
            assertEquals(1, statement.executeUpdate());
        }
        assertEquals(NewsModel.Coverage.PARTIAL, news.engine(fixture.journal, null).assess(present).coverage().get(scope).state());
        // Purge is installation-wide. During a long run, earlier tests can reach their
        // actual retention deadlines between cleanups. Reconcile every deletion and
        // require exactly this one receipt in the targeted logical scope.
        var all = "SELECT count(*) FROM gmie_fixture.evidence";
        var target = all + " WHERE logical_id='" + original.marker().claim().revision().logicalId().key() + "'";
        long before = scalar(all);
        assertEquals(1, scalar(target));
        int removed = fixture.journal.purgeExpired(256);
        assertEquals(before - scalar(all), removed);
        assertEquals(0, scalar(target));
        assertEquals(WITHHELD, fixture.journal.append(news.policy, original.marker()).outcome());
        var omitted = new NewsModel.Request(present.cut(), present.comparison(), present.horizon(),
                List.of(), present.coverageScopes(), present.monitors());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var coverage = news.engine(reopened, null).assess(omitted).coverage().get(scope);
        assertEquals(NewsModel.Coverage.PARTIAL, coverage.state());
        assertEquals(Optional.of(zero.pointer().revision()), coverage.monitoringEdition());
    }

    static final class NewsRun {
        Clock clock() { return news.fixture.clock; }
        final NewsFixture news;
        final NewsEdition article;
        final Instant decision;
        final com.zerored.gmie.acquisition.NewsUniverse universe;
        final Policy progress;
        final NewsCycle.Config config = new NewsCycle.Config("bounded-wire", 30, 2, 3, 2, Duration.ofMinutes(3));
        final java.util.concurrent.atomic.AtomicBoolean revoked = new java.util.concurrent.atomic.AtomicBoolean();
        final List<OperationalIngestion.NewsLink> links;
        final List<String> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        final String row;

        NewsRun(String name) {
            news = new NewsFixture(name, true);
            var source = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 18);
            var published = news.fixture.created.plusSeconds(15).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
            article = new NewsEdition(source.delivery(), withClock(source.marker(), Field.SOURCE_PUBLICATION, published));
            var url = java.net.URI.create("https://example.invalid/report");
            links = List.of(new OperationalIngestion.NewsLink("NSE_EQ|XY0000000011", url, published, news.policy,
                    article.delivery(), article.marker(), news.permissions(null)));
            decision = news.fixture.created.plusSeconds(35);
            news.fixture.clock.move(decision);
            universe = NewsUniverseTest.universe(decision);
            var base = new Fixture("b005-" + name).policy(news.fixture.clock, null, Category.PUBLICATION);
            var dataset = new Dataset(base.dataset().id(), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                    Set.of(Category.PUBLICATION), Qualification.QUALIFIED,
                    ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS.schema(), "invented-grant");
            progress = new Policy(dataset, Category.PUBLICATION, base.rights(), base.temporalPolicies());
            row = """
                    {"article_link":"%s","published_time":%d,"heading":"Aurora reported higher profit."}
                    """.formatted(url, published.toEpochMilli()).strip();
        }

        OperationalIngestion ingestion(FixtureJournal journal, ProviderAcquisition.Transport transport) {
            return ingestion(journal, transport, links);
        }

        OperationalIngestion ingestion(FixtureJournal journal, ProviderAcquisition.Transport transport,
                List<OperationalIngestion.NewsLink> selected) {
            var product = ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS;
            var account = new ProviderQualification.Account("fixture", "wire-account", "cohort", "in", "local",
                    Entitlement.Environment.SYNTHETIC);
            var scope = new ProviderQualification.Scope(account, progress.dataset(), product, Set.copyOf(universe.keys()),
                    Optional.of("invented-token-reference"), "wire-v1");
            var window = new Window(decision.minusSeconds(60), decision.plusSeconds(3600));
            var grant = new ProviderQualification.Grant(scope, window, decision.minusSeconds(1),
                    java.util.EnumSet.allOf(ProviderQualification.Field.class),
                    java.util.EnumSet.allOf(ProviderQualification.Use.class), RETENTION, false);
            var permission = new ProviderQualification(grant, () -> revoked.get() ? Optional.empty() : Optional.of(grant),
                    () -> Optional.of(new ProviderQualification.Credential(account.account(), scope.credential().orElseThrow(), window, false)));
            var runtime = operationalRuntime(news.fixture.clock, Map.of(product, progress.dataset()), Map.of(), transport,
                    Map.of(product, permission));
            return new OperationalIngestion(runtime, journal, Map.of(), selected);
        }

        ProviderAcquisition.WireResponse response(ProviderRequest request, Duration timeout, int maxBytes) {
            boolean second = request.uri().getQuery().contains("page_number=2");
            requests.add(request.instrumentCount() + "/" + (second ? 2 : 1));
            var data = request.instrumentCount() == 20 ? "\"NSE_EQ|XY0000000031\":[]"
                    : second ? "\"NSE_EQ|XY0000000020\":[" + row.replace("report\"", "other\"") + "]"
                    : "\"NSE_EQ|XY0000000011\":[" + row + "],\"NSE_EQ|XY0000000012\":[" + row + "]";
            return wireJson("""
                    {"status":"success","data":{%s},
                     "metadata":{"page":{"page_number":%d,"page_size":2,"total_records":%d,"total_pages":%d}}}
                    """.formatted(data, second ? 2 : 1, request.instrumentCount() == 20 ? 0 : 3, request.instrumentCount() == 20 ? 0 : 2));
        }

        Checkpoint checkpoint() {
            return news.fixture.journal.checkpoint(progress, config.partition()).orElseThrow();
        }
    }

    @Test
    void newsCycleScheduledTraversalReopensWithSeparateTransportAndPublisherPopulations() throws Exception {
        var run = new NewsRun("scheduled");
        var f = run.news.fixture;
        try (var ingestion = run.ingestion(f.journal, run::response)) {
            var cycle = ingestion.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            var completion = new java.util.concurrent.CompletableFuture<NewsCycle.Status>();
            cycle.schedule(status -> {
                if (status != NewsCycle.Status.PROGRESSED) completion.complete(status);
            }).orElseThrow();
            assertEquals(NewsCycle.Status.FINISHED, completion.get(20, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(List.of("30/1", "20/1", "30/2"), run.requests);
            var coverage = cycle.coverage().orElseThrow();
            assertEquals(50, coverage.expected().size());
            assertEquals(coverage.expected(), coverage.requested());
            assertEquals(Set.of("NSE_EQ|XY0000000011", "NSE_EQ|XY0000000012", "NSE_EQ|XY0000000020"), coverage.observed());
            assertEquals(Set.of("NSE_EQ|XY0000000031"), coverage.explicitEmpty());
            assertEquals(46, coverage.omitted().size());
            assertEquals(47, coverage.unresolved().size());
            assertEquals(3, coverage.deliveries());
            assertEquals(2, coverage.distinctProjections());
            assertEquals(3, coverage.associations());
            assertEquals(1, coverage.publisherRevisions());
            assertEquals(1, f.countEvidence());
            f.clock.move(run.decision.plusSeconds(30));
            var consumer = run.news.consumer(f.journal, true, run.article);
            var before = run.news.consumerRequest(30, null);
            var after = run.news.consumerRequest(50, null);
            assertTrue(consumer.retrieve(before).items().getFirst().events().isEmpty());
            var events = consumer.retrieve(after).items().getFirst().events();
            assertEquals(1, events.size());
            assertEquals(Optional.of(run.decision), events.getFirst().editions().getFirst().journalVisible());
            var journal = new FixtureJournal(FixtureDatabase.activate(configuration), f.clock);
            assertEquals(consumer.retrieve(after), run.news.consumer(journal, true, run.article).retrieve(after));
            var recovered = ingestion.newsCycle(run.universe, run.progress, run.config);
            assertTrue(recovered.claim(Optional.of(run.checkpoint())));
            assertEquals(coverage, recovered.coverage().orElseThrow());
            assertEquals(NewsCycle.Status.FENCED, cycle.step());
            assertEquals(NewsCycle.Status.FINISHED, recovered.step());
            run.revoked.set(true);
            assertTrue(recovered.coverage().isEmpty());
            assertEquals(NewsCycle.Status.UNAUTHORIZED, recovered.step());
        }
    }

    @Test
    void newsCycleRollsBackBeforeCheckpointAndFencesAnInFlightOldWriter() throws Exception {
        var run = new NewsRun("interrupt");
        var f = run.news.fixture;
        try (var faulty = run.ingestion(f.withFault(FixtureJournal.Boundary.BEFORE_CHECKPOINT), run::response)) {
            var cycle = faulty.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertThrows(InjectedFailure.class, cycle::step);
            assertEquals(0, run.checkpoint().version());
            assertEquals(0, f.countEvidence());
        }
        var received = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var paused = run.ingestion(f.journal, (req, timeout, max) -> {
            received.countDown();
            if (!release.await(20, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException();
            return run.response(req, timeout, max);
        }); var next = run.ingestion(new FixtureJournal(FixtureDatabase.activate(configuration), f.clock), run::response)) {
            var former = paused.newsCycle(run.universe, run.progress, run.config);
            var replacement = next.newsCycle(run.universe, run.progress, run.config);
            assertTrue(former.claim(Optional.of(run.checkpoint())));
            var pending = java.util.concurrent.CompletableFuture.supplyAsync(former::step);
            try {
                assertTrue(received.await(10, java.util.concurrent.TimeUnit.SECONDS));
                var prior = run.checkpoint();
                assertTrue(replacement.claim(Optional.of(prior)));
                assertNotEquals(prior.generation(), run.checkpoint().generation());
                assertFalse(next.newsCycle(run.universe, run.progress, run.config).claim(Optional.of(prior)));
                assertEquals(NewsCycle.Status.PROGRESSED, replacement.step());
            } finally {
                release.countDown();
            }
            assertEquals(NewsCycle.Status.FENCED, pending.get(15, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1, run.checkpoint().version());
            assertEquals(1, f.countEvidence());
            var resumed = next.newsCycle(run.universe, run.progress, run.config);
            assertTrue(resumed.claim(Optional.of(run.checkpoint())));
            assertEquals(NewsCycle.Status.PROGRESSED, resumed.step());
            assertEquals("20/1", run.requests.getLast());
            assertEquals(NewsCycle.Status.PROGRESSED, resumed.step());
            assertEquals("30/2", run.requests.getLast());
            assertTrue(resumed.coverage().orElseThrow().paginationCompleted());
            f.clock.move(run.decision.plus(run.config.validFor()));
            assertEquals(NewsCycle.Status.STALE, resumed.step());
            assertTrue(resumed.coverage().isEmpty());
        }
    }

    @Test
    void newsCycleRevocationDuringTransactionRollsBackPublisherAndPage() throws SQLException {
        var run = new NewsRun("revoke");
        var f = run.news.fixture;
        var guarded = new FixtureJournal(session, f.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.BEFORE_CHECKPOINT) run.revoked.set(true);
        });
        try (var ingestion = run.ingestion(guarded, run::response)) {
            var cycle = ingestion.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertEquals(NewsCycle.Status.UNAUTHORIZED, cycle.step());
            assertEquals(0, run.checkpoint().version());
            assertEquals(0, f.countEvidence());
            assertTrue(cycle.coverage().isEmpty());
        }
    }

    @Test
    void newsCyclePostCommitInterruptionReconcilesFromJournalAndPurgeRemovesReceipts() throws Exception {
        var run = new NewsRun("lost-ack");
        var f = run.news.fixture;
        try (var first = run.ingestion(f.withFault(FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY), run::response)) {
            var cycle = first.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertThrows(InjectedFailure.class, cycle::step);
            assertEquals(1, f.countEvidence());
            assertEquals(1, run.checkpoint().version());
        }
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), f.clock);
        try (var next = run.ingestion(reopened, run::response)) {
            var resumed = next.newsCycle(run.universe, run.progress, run.config);
            assertTrue(resumed.claim(Optional.of(run.checkpoint())));
            f.clock.move(run.decision.plusSeconds(15));
            assertEquals(1, reopened.recoverVisibility(run.news.policy));
            assertEquals(0, reopened.recoverVisibility(run.news.policy));
            assertEquals(NewsCycle.Status.PROGRESSED, resumed.step());
            assertEquals(List.of("30/1", "20/1"), run.requests);
            assertEquals(2, resumed.coverage().orElseThrow().receipts().size());
            assertEquals(2, scalar("SELECT count(*) FROM gmie_fixture.news_receipt WHERE dataset='b005-lost-ack'"));
            reviewExpire("evidence", f.dataset.name(), "0");
            assertTrue(resumed.coverage().isEmpty());
            reopened.purgeExpired(256);
            assertEquals(0, scalar("SELECT count(*) FROM gmie_fixture.news_receipt WHERE dataset='b005-lost-ack'"));
            assertTrue(reopened.checkpoint(run.progress, run.config.partition()).isEmpty());
            assertFalse(next.newsCycle(run.universe, run.progress, run.config).claim(Optional.empty()));
        }
    }

    @Test
    void newsCycleAllFiftyObservedOnTwoIndependentTraversalsContributeOnlyOneAttestedStory() throws Exception {
        var run = new NewsRun("repeat");
        var f = run.news.fixture;
        var groups = new ArrayList<Integer>();
        try (var worker = run.ingestion(f.journal, (request, timeout, limit) -> {
            groups.add(request.instrumentCount());
            var query = request.uri().getQuery();
            var tags = run.universe.keys().stream().filter(query::contains)
                    .map(tag -> "\"" + tag + "\":[" + (tag.endsWith("11") ? run.row : run.row.replace("report\"", tag.substring(7) + "\"")) + "]")
                    .collect(java.util.stream.Collectors.joining(","));
            return wireJson("""
                    {"status":"success","data":{%s},
                     "metadata":{"page":{"page_number":1,"page_size":20,"total_records":%d,"total_pages":1}}}
                    """.formatted(tags, request.instrumentCount()));
        })) {
            for (int repeat = 1; repeat <= 2; repeat++) {
                var config = new NewsCycle.Config("cohort-" + repeat, 20, 20, 1, 1, Duration.ofMinutes(2));
                var cycle = worker.newsCycle(run.universe, run.progress, config);
                assertTrue(cycle.claim(Optional.empty()));
                for (int i = 0; i < 3; i++) assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
                assertEquals(NewsCycle.Status.FINISHED, cycle.step());
                var report = cycle.coverage().orElseThrow();
                assertEquals(50, report.expected().size());
                assertEquals(report.expected(), report.requested());
                assertEquals(report.expected(), report.observed());
                assertTrue(report.unresolved().isEmpty());
                assertEquals(50, report.deliveries());
                assertEquals(50, report.distinctProjections());
                assertEquals(50, report.associations());
                assertEquals(1, report.publisherRevisions());
                assertEquals(1, f.countEvidence());
            }
            assertEquals(List.of(20, 20, 10, 20, 20, 10), groups);
        }
    }

    @Test
    void newsCycleTakeoverRequiresCurrentIndependentPublisherAndUnchangedPlan() {
        var run = new NewsRun("denied");
        var f = run.news.fixture;
        var link = run.links.getFirst();
        var denied = new OperationalIngestion.NewsLink(link.tag(), link.document(), link.publication(), link.publisherPolicy(),
                link.delivery(), link.attestation(), run.news.permissions("news-headline"));
        try (var first = run.ingestion(f.journal, run::response);
             var peer = run.ingestion(f.journal, run::response, List.of(denied));
             var missing = run.ingestion(f.journal, run::response, List.of())) {
            var cycle = first.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            var expected = run.checkpoint();
            var changed = new NewsCycle.Config(run.config.partition(), 20, 2, 3, 2, run.config.validFor());
            assertFalse(first.newsCycle(run.universe, run.progress, changed).claim(Optional.of(expected)));
            assertFalse(peer.newsCycle(run.universe, run.progress, run.config).claim(Optional.of(expected)));
            assertFalse(missing.newsCycle(run.universe, run.progress, run.config).claim(Optional.of(expected)));
            assertEquals(expected, run.checkpoint());
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
        }
    }

    @Test
    void newsCycleRetainsAccountBackoffAcrossTakeoverAndRejectsMovingTail() {
        var run = new NewsRun("retry");
        var f = run.news.fixture;
        try (var first = run.ingestion(f.journal, (request, timeout, max) ->
                new ProviderAcquisition.WireResponse(429, "application/json", Optional.of("7"), new byte[0]))) {
            var cycle = first.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            assertEquals(ProviderAcquisition.State.THROTTLED,
                    cycle.coverage().orElseThrow().receipts().getFirst().transport());
        }
        try (var next = run.ingestion(f.journal, (request, timeout, max) -> {
            var reply = run.response(request, timeout, max);
            if (!request.uri().getQuery().contains("page_number=2")) return reply;
            return wireJson("""
                    {"status":"success","data":{"NSE_EQ|XY0000000011":[%s],"NSE_EQ|XY0000000012":[%s]},
                     "metadata":{"page":{"page_number":2,"page_size":2,"total_records":4,"total_pages":2}}}
                    """.formatted(run.row, run.row));
        })) {
            var cycle = next.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.of(run.checkpoint())));
            f.clock.move(run.decision.plusSeconds(7).minusNanos(1));
            assertEquals(NewsCycle.Status.WAITING, cycle.step());
            assertTrue(run.requests.isEmpty());
            f.clock.move(run.decision.plusSeconds(7));
            for (int i = 0; i < 3; i++) assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            assertEquals(List.of("20/1", "30/1", "30/2"), run.requests);
            assertEquals(NewsCycle.Status.PARTIAL, cycle.step());
            var report = cycle.coverage().orElseThrow();
            assertEquals(List.of(new NewsCycle.Obligation(0, 2, true)), report.remaining());
            assertEquals(com.zerored.gmie.acquisition.NewsReceipt.Outcome.INCONSISTENT, report.receipts().getLast().outcome());
            assertEquals(50, report.unresolved().size());
            assertEquals(4, report.deliveries());
            assertEquals(2, report.associations());
            assertEquals(1, report.publisherRevisions());
        }
    }

    @Test
    void newsCyclePublisherCorrectionAndWithdrawalRespectStrictNanosecondWitnessCuts() {
        var run = new NewsRun("witness-cuts");
        var news = run.news;
        var f = news.fixture;
        try (var worker = run.ingestion(f.journal, run::response)) {
            var cycle = worker.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
        }
        var correction = news.edition("amended", Observation.Change.CORRECTION, run.article,
                "Aurora reported lower profit.", 42);
        var withdrawal = news.edition("withdrawn", Observation.Change.WITHDRAWAL, correction, "", 62);
        var second = f.created.plusSeconds(50);
        var third = f.created.plusSeconds(70);
        f.clock.move(second);
        assertEquals(CORRECTION, f.journal.append(news.policy, correction.marker()).outcome());
        f.clock.move(third);
        assertEquals(WITHDRAWAL, f.journal.append(news.policy, withdrawal.marker()).outcome());
        f.clock.move(third.plusSeconds(2));
        var engine = news.engine(f.journal, null);
        var reopened = news.engine(new FixtureJournal(FixtureDatabase.activate(configuration), f.clock), null);
        var deliveries = List.of(run.article.delivery(), correction.delivery(), withdrawal.delivery());
        for (var witness : List.of(run.decision, second, third)) {
            for (int nanos = -1; nanos <= 1; nanos++) {
                var at = witness.plusNanos(nanos);
                var request = new NewsModel.Request(operationalCut(at), Optional.empty(), new EventModel.Forecast(1),
                        deliveries, Set.of(), List.of());
                var report = engine.assess(request);
                assertEquals(report, reopened.assess(request));
                if (!at.isAfter(run.decision)) {
                    assertTrue(report.events().isEmpty());
                } else if (at.isAfter(third)) {
                    // The current snapshot drops the story. A withdrawal event requires a prior snapshot.
                    assertTrue(report.events().isEmpty());
                    assertTrue(report.sources().stream().anyMatch(s -> s.state() == NewsModel.State.WITHDRAWN));
                    var compared = new NewsModel.Request(operationalCut(at), Optional.of(operationalCut(third)),
                            new EventModel.Forecast(1), deliveries, Set.of(), List.of());
                    var delta = engine.assess(compared);
                    assertEquals(delta, reopened.assess(compared));
                    assertEquals(1, delta.events().size());
                    assertEquals(NewsModel.State.WITHDRAWN, delta.events().getFirst().state());
                } else {
                    var expected = at.isAfter(second) ? correction : run.article;
                    assertEquals(1, report.events().size());
                    assertEquals(expected.marker().claim().revision(),
                            report.events().getFirst().findings().getFirst().support().revision());
                }
            }
        }
    }

    private record NewsEdition(NewsModel.Delivery delivery, Observation marker) { }

    @Test
    void consumerExchangeExcludesLaterCommitAndReproducesExactRevisionsAfterReopen() {
        var news = new NewsFixture("consumer-history");
        var fixture = news.fixture;
        var start = fixture.created;
        var first = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 12);
        var correction = news.edition("corrected", Observation.Change.CORRECTION, first, "Aurora reported lower profit.", 21);
        var withdrawal = news.edition("withdrawn", Observation.Change.WITHDRAWAL, correction, "", 56);
        fixture.clock.move(start.plusSeconds(18));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, first.marker()).outcome());
        fixture.clock.move(start.plusSeconds(40));
        assertEquals(CORRECTION, fixture.journal.append(news.policy, correction.marker()).outcome());
        fixture.clock.move(start.plusSeconds(61));
        assertEquals(WITHDRAWAL, fixture.journal.append(news.policy, withdrawal.marker()).outcome());
        fixture.clock.move(start.plusSeconds(85));
        var historical = news.consumerRequest(30, null);
        var latest = news.consumerRequest(51, 30L);
        var withdrawn = news.consumerRequest(75, 51L);
        var exchange = news.consumer(fixture.journal, true, first, correction, withdrawal);
        var original = exchange.retrieve(historical).items().getFirst().events().getFirst();
        assertEquals(Optional.of(FinancialTextInterpreter.Sentiment.POSITIVE), original.sentiment());
        assertEquals(Optional.of(start.plusSeconds(18)), original.editions().getFirst().journalVisible());
        var amendment = exchange.retrieve(latest).items().getFirst().events().getFirst();
        assertEquals(ConsumerContract.EventState.CORRECTION, amendment.state());
        assertEquals(original.economicId(), amendment.economicId());
        assertEquals(original.newsAssessmentId(), amendment.previousNewsAssessmentId());
        assertEquals(Optional.of(original.editions().getFirst().edition()), amendment.editions().getFirst().predecessor());
        assertEquals(Optional.of(start.plusSeconds(40)), amendment.editions().getFirst().journalVisible());
        var withdrawalResult = exchange.retrieve(withdrawn).items().getFirst().events().getFirst();
        assertEquals(ConsumerContract.EventState.WITHDRAWAL, withdrawalResult.state());
        assertTrue(withdrawalResult.sentiment().isEmpty());

        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var rebuilt = news.consumer(reopened, true, first, correction, withdrawal);
        assertEquals(exchange.retrieve(historical), rebuilt.retrieve(historical));
        assertEquals(exchange.retrieve(latest), rebuilt.retrieve(latest));
        assertEquals(exchange.retrieve(withdrawn), rebuilt.retrieve(withdrawn));
        assertTrue(reopened.outbox().prepare(news.policy, fixture.query(first.marker(), start.plusSeconds(30)), UUID.randomUUID()).isEmpty());
    }

    @Test
    void consumerExchangeRechecksIndependentRightsAndCannotReplayExpiredEvidence() throws Exception {
        var news = new NewsFixture("consumer-retention");
        var fixture = news.fixture;
        var start = fixture.created;
        var story = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", -5);
        fixture.clock.move(start.plusSeconds(20));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, story.marker()).outcome());
        fixture.clock.move(start.plusSeconds(36));
        var request = news.consumerRequest(30, null);
        var exchange = news.consumer(fixture.journal, true, story);
        assertFalse(exchange.retrieve(request).items().getFirst().events().isEmpty());
        assertEquals(ConsumerContract.ResponseState.AUTHORIZATION_DENIED,
                news.consumer(fixture.journal, false, story).retrieve(request).state());

        // Clear any earlier case that expired during this assessment before expiring the selected dataset.
        fixture.journal.purgeExpired(256);
        reviewExpire("evidence", fixture.dataset.name(), "0");
        var expired = exchange.retrieve(request).items().getFirst();
        assertEquals(ConsumerContract.State.HISTORICAL_EVIDENCE_UNAVAILABLE, expired.state());
        assertTrue(expired.events().isEmpty());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(1, reopened.purgeExpired(256));
        assertEquals(WITHHELD, reopened.append(news.policy, story.marker()).outcome());
        assertTrue(news.consumer(reopened, true, story).retrieve(request).items().getFirst().events().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void consumerRejectsConflictingIndependentlyQualifiedJournals(boolean monitoring) {
        var news = new NewsFixture(monitoring ? "consumer-peer-monitor" : "consumer-peer-story");
        var fixture = news.fixture;
        var peerConfiguration = new FixtureDatabase.Settings(true, Integer.parseInt(System.getenv("GMIE_FIXTURE_IT_PEER_PORT")),
                UUID.fromString(System.getenv("GMIE_FIXTURE_IT_PEER_INSTANCE")), System.getenv("GMIE_FIXTURE_IT_PEER_MIGRATOR"),
                System.getenv("GMIE_FIXTURE_IT_PEER_RUNTIME"), 32, 5000, RETENTION, 3);
        assertNotEquals(configuration.port(), peerConfiguration.port());
        var peer = new FixtureJournal(FixtureDatabase.activate(peerConfiguration), fixture.clock);
        var scope = new NewsPlanning.Scope(fixture.dataset, NewsEvidence.Geography.DOMESTIC, news.watch);
        var request = news.consumerRequest(65, null);
        var preferred = news.edition("first", Observation.Change.ORIGINAL, null, "Aurora reported improved results.", 12);
        List<NewsModel.Monitor> monitors;
        List<NewsModel.Delivery> deliveries;
        EventEvidence.Pointer pointer;
        if (monitoring) {
            var complete = news.monitor(fixture.journal, NewsModel.MonitorState.COMPLETE, "monitor", scope, 10, 55, 57, 59, 0);
            news.monitor(peer, NewsModel.MonitorState.FAILED, "monitor", scope, 10, 55, 57, 59, 0);
            monitors = List.of(complete);
            deliveries = List.of();
            pointer = complete.pointer();
        } else {
            var alternative = news.edition("first", Observation.Change.ORIGINAL, null, "Aurora reported lower profit.", 12);
            fixture.clock.move(fixture.created.plusSeconds(18));
            assertEquals(QUALIFIED, fixture.journal.append(news.policy, preferred.marker()).outcome());
            assertEquals(QUALIFIED, peer.append(news.policy, alternative.marker()).outcome());
            monitors = List.of();
            deliveries = List.of(preferred.delivery());
            pointer = preferred.delivery().edition().pointer();
        }
        fixture.clock.move(fixture.created.plusSeconds(80));
        var primaryRead = new EventEvidence.Journal(fixture.journal, news.policy).readAt(pointer, request.decision());
        var peerRead = new EventEvidence.Journal(peer, news.policy).readAt(pointer, request.decision());
        assertEquals(EventEvidence.Status.AVAILABLE, primaryRead.status());
        assertEquals(EventEvidence.Status.AVAILABLE, peerRead.status());
        assertEquals(primaryRead.journalVisibleAt(), peerRead.journalVisibleAt());
        assertNotEquals(primaryRead.binding(), peerRead.binding());
        var same = news.consumer(fixture.journal, fixture.journal, true, deliveries, Set.of(scope), monitors).retrieve(request).items().getFirst();
        assertTrue(same.coverageSufficient());
        var mismatch = news.consumer(fixture.journal, peer, true, deliveries, Set.of(scope), monitors).retrieve(request);
        var withheld = mismatch.items().getFirst();
        assertTrue(withheld.events().isEmpty());
        assertFalse(withheld.coverageSufficient());
        if (monitoring) {
            assertEquals(ConsumerContract.CoverageState.NO_QUALIFYING_NEWS, same.coverage().getFirst().state());
            assertEquals(ConsumerContract.CoverageState.CONFLICT, withheld.coverage().getFirst().state());
            assertConsumerWitnessCannotEnterOutbox();
        } else {
            assertEquals(Optional.of(FinancialTextInterpreter.Sentiment.POSITIVE), same.events().getFirst().sentiment());
            assertTrue(withheld.dispositions().stream().anyMatch(value -> value.state() == NewsModel.State.CONFLICTED));
        }
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var reopenedPeer = new FixtureJournal(FixtureDatabase.activate(peerConfiguration), fixture.clock);
        assertEquals(mismatch, news.consumer(reopened, reopenedPeer, true, deliveries, Set.of(scope), monitors).retrieve(request));
    }

    private static void assertConsumerWitnessCannotEnterOutbox() {
        var fixture = new Fixture("consumer-peer-witness-fence");
        var base = fixture.policy(fixture.clock, null, Category.PUBLICATION);
        var original = base.dataset();
        var schema = com.zerored.gmie.source.SourceCatalog.CONSUMER_WITNESS_SCHEMA;
        var dataset = new Dataset(original.id(), original.route(), original.capabilities(), original.categories(),
                original.qualification(), schema, original.entitlementReference());
        var policy = new Policy(dataset, Category.PUBLICATION, base.rights(),
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
        var marker = new Observation(new Observation.Claim(fixture.ref("invented-consumer-receipt", "first"),
                Observation.Change.ORIGINAL, Optional.empty(), "invented"), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference("invented-consumer-receipt")), fixture.clocks(),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-only"), schema, "invented", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        assertEquals(QUALIFIED, fixture.journal.append(policy, marker).outcome());
        var query = fixture.query(marker, fixture.advance());
        var pointer = new EventEvidence.Pointer(marker.claim().revision(), Category.PUBLICATION, Optional.empty());
        assertEquals(EventEvidence.Status.AVAILABLE, new EventEvidence.Journal(fixture.journal, policy).readAt(pointer, query.cut()).status());
        assertTrue(fixture.journal.outbox().prepare(policy, query, UUID.randomUUID()).isEmpty());
    }

    @Test
    void historicalConstituentManifestReopensAndExcludesBackdatedCorrections() {
        var news = new NewsFixture("historical-chronology");
        var fixture = news.fixture;
        var start = fixture.created;
        var first = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", 12);
        var correction = news.edition("corrected", Observation.Change.CORRECTION, first, "Aurora reported lower profit.", 21);
        var withdrawal = news.edition("withdrawn", Observation.Change.WITHDRAWAL, correction, "", 56);
        fixture.clock.move(start.plusSeconds(18));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, first.marker()).outcome());
        var request = historicalRequest(start, 30, null);
        fixture.clock.move(start.plusSeconds(32));
        var original = historicalNews(news, fixture.journal, first).reconstruct(request);
        var earlier = original.news().getFirst().events().getFirst();
        assertEquals(Optional.of(FinancialTextInterpreter.Sentiment.POSITIVE), earlier.sentiment());
        assertEquals(Optional.of(start.plusSeconds(18)), earlier.editions().getFirst().journalVisible());
        fixture.clock.move(start.plusSeconds(40));
        assertEquals(CORRECTION, fixture.journal.append(news.policy, correction.marker()).outcome());
        fixture.clock.move(start.plusSeconds(61));
        assertEquals(WITHDRAWAL, fixture.journal.append(news.policy, withdrawal.marker()).outcome());
        fixture.clock.move(start.plusSeconds(90));
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var live = historicalNews(news, fixture.journal, first, correction, withdrawal);
        var replay = historicalNews(news, reopened, first, correction, withdrawal);
        assertEquals(original, live.reconstruct(request));
        assertEquals(original, replay.reconstruct(new HistoricalReconstruction.Request(request.decision(), request.effective(), request.horizon(),
                request.comparison(), Optional.empty(), Optional.of(original.id()))));
        var amendedRequest = historicalRequest(start, 51, 30L);
        var amended = replay.reconstruct(amendedRequest).news().getFirst().events().getFirst();
        assertEquals(Optional.of(FinancialTextInterpreter.Sentiment.NEGATIVE), amended.sentiment());
        assertEquals(Optional.of(earlier.editions().getFirst().edition()), amended.editions().getFirst().predecessor());
        assertEquals(Optional.of(start.plusSeconds(40)), amended.editions().getFirst().journalVisible());
        var withdrawalRequest = historicalRequest(start, 75, 51L);
        var removed = replay.reconstruct(withdrawalRequest).news().getFirst().events().getFirst();
        assertEquals(ConsumerContract.EventState.WITHDRAWAL, removed.state());
        assertTrue(removed.sentiment().isEmpty());
        assertEquals(live.reconstruct(amendedRequest), replay.reconstruct(amendedRequest));
        assertEquals(live.reconstruct(withdrawalRequest), replay.reconstruct(withdrawalRequest));
    }

    @Test
    void historicalPinAndStudyRecheckExpiryAndReplayFloor() throws Exception {
        var news = new NewsFixture("historical-retention");
        var fixture = news.fixture;
        var start = fixture.created;
        var first = news.edition("original", Observation.Change.ORIGINAL, null, "Aurora reported higher profit.", -5);
        fixture.clock.move(start.plusSeconds(20));
        assertEquals(QUALIFIED, fixture.journal.append(news.policy, first.marker()).outcome());
        fixture.clock.move(start.plusSeconds(42));
        var request = historicalRequest(start, 30, null);
        var engine = historicalNews(news, fixture.journal, first);
        var original = engine.reconstruct(request);
        assertFalse(original.news().getFirst().events().isEmpty());
        var pinned = new HistoricalReconstruction.Request(request.decision(), request.effective(), request.horizon(), request.comparison(),
                Optional.empty(), Optional.of(original.id()));
        var population = engine.reconstructAll(List.of(pinned));

        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertEquals(HistoricalReconstruction.State.PIN_UNAVAILABLE, engine.reconstruct(pinned).state());
        var outcomeFixture = new Fixture("fixture-outcome-history-guard");
        var outcomePolicy = outcomeFixture.policy();
        var retainedOutcome = outcomeFixture.original("sample");
        assertEquals(QUALIFIED, outcomeFixture.journal.append(outcomePolicy, retainedOutcome).outcome());
        var outcomeQuery = outcomeFixture.query(retainedOutcome, outcomeFixture.advance());
        assertTrue(outcomeFixture.journal.asOf(outcomePolicy, outcomeQuery).observation().isPresent());
        assertTrue(outcomeFixture.journal.outbox().prepare(outcomePolicy, outcomeQuery, UUID.randomUUID()).isEmpty());
        var outcomeSeries = new HorizonOutcomes.Series(outcomeFixture.dataset, "invented-index-liquidity", "fixture-measure",
                HorizonOutcomes.Instrument.NIFTY_SPOT, HorizonOutcomes.Measure.LIQUIDITY, Observation.Unit.COUNT, Optional.empty());
        var lane = new HorizonOutcomes(new HorizonOutcomes.SchedulePolicy("fixture", Optional.empty(), Optional.empty()),
                List.of(new EventEvidence.Journal(outcomeFixture.journal, outcomePolicy)));
        var protocol = new ImpactStudy.Protocol("fixture-study", start, start.plusSeconds(100), start.plusSeconds(200), start.plusSeconds(400),
                Duration.ZERO, "fixture", Set.of(HistoricalReconstruction.Family.COMPANY), 1);
        var track = new HorizonOutcomes.Track(outcomeSeries, List.of(new HorizonOutcomes.Sample(start.plusSeconds(30),
                new EventEvidence.Pointer(retainedOutcome.claim().revision(), Category.ECONOMIC, Optional.empty()))));
        var study = new ImpactStudy(protocol, lane).evaluate(population,
                new ImpactStudy.Request(track, HorizonOutcomes.Anchor.INFORMATION, Optional.empty(), news.cut(120)));
        assertEquals(ImpactStudy.State.SUPPORT_CHANGED, study.state());
        assertTrue(study.rows().isEmpty());

        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(1, reopened.purgeExpired(256));
        assertEquals(WITHHELD, reopened.append(news.policy, first.marker()).outcome());
        var replay = historicalNews(news, reopened, first).reconstruct(pinned);
        assertEquals(HistoricalReconstruction.State.PIN_UNAVAILABLE, replay.state());
        assertTrue(replay.news().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"399,15,true", "400,15,false", "450,15,false", "399,85,false"})
    void outcomeFreezeAndNativeAuthorityUseTheirOwnCommittedCutoffs(long outcomeCommit, long authorityCommit, boolean qualifies) {
        var fixture = new Fixture("fixture-outcome-reviewed-" + outcomeCommit + "-" + authorityCommit);
        var start = fixture.created;
        var calendarSource = new Fixture("review-research-calendar-" + outcomeCommit + "-" + authorityCommit);
        var calendarPolicy = contextPublicationPolicy(calendarSource);
        var session = new GlobalSession("review-session", "invented-nifty", "review-calendar-v1", ZoneOffset.UTC,
                LocalDate.ofInstant(start, ZoneOffset.UTC), GlobalSession.Segment.REGULAR,
                Optional.of(new Window(start, start.plusSeconds(300))));
        var calendar = new ContextModel.Calendar("domestic", new Window(start.minusSeconds(20), start.plusSeconds(1400)),
                List.of(session), contextPublicationPointer(calendarSource, "calendar"));
        appendContextPublication(calendarSource, calendarPolicy, calendar.proof(), calendar.reference(), start.plusSeconds(11), true);

        var authoritySource = new Fixture("review-outcome-authority-" + outcomeCommit + "-" + authorityCommit);
        var baseAuthority = contextPublicationPolicy(authoritySource);
        var data = baseAuthority.dataset();
        var authorityPolicy = new Policy(new Dataset(data.id(), data.route(), data.capabilities(), data.categories(), data.qualification(),
                com.zerored.gmie.source.SourceCatalog.OUTCOME_AUTHORITY_SCHEMA, data.entitlementReference()),
                baseAuthority.category(), baseAuthority.rights(), baseAuthority.temporalPolicies());
        var base = fixture.policy(fixture.clock, null, Category.MARKET);
        var outcomePolicy = new Policy(base.dataset(), base.category(), base.rights(),
                Map.of(Observation.Role.HISTORICAL_RESEARCH, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
        var series = new HorizonOutcomes.Series(fixture.dataset, "fixture-verified-spot", "fixture-series-definition",
                HorizonOutcomes.Instrument.NIFTY_SPOT, HorizonOutcomes.Measure.PRICE, Observation.Unit.INDEX_POINTS, Optional.empty());
        var authority = new OutcomeAuthority.Definition("approved-synthetic-series", series, outcomePolicy.dataset().definitionVersion(),
                DomesticAuthority.Underlying.NIFTY_50, calendar.name(), calendarPolicy.dataset().id(), session.venue(), session.calendarVersion(),
                new Window(start, start.plusSeconds(300)), Set.of(Observation.PriceBasis.OBSERVATION),
                contextPublicationPointer(authoritySource, "authority"));
        appendContextPublication(authoritySource, authorityPolicy, authority.publication(), authority.reference(), start.plusSeconds(authorityCommit), false);

        var first = appendResearchQuote(fixture, outcomePolicy, series, 65, 70, 75, "first", "100", null);
        var end = appendResearchQuote(fixture, outcomePolicy, series, 125, 130, outcomeCommit, "first", "102", null);
        fixture.clock.move(start.plusSeconds(1601));
        calendarSource.clock.move(fixture.clock.instant());
        authoritySource.clock.move(fixture.clock.instant());
        var settings = eventSettings();
        var scope = historicalRequest(start, 65, null);
        var eventPolicy = new EventModel.Policy("review-outcome-events", 1, Map.of(), Map.of(), Set.of(), Set.of(), List.of(), List.of());
        var context = new com.zerored.gmie.context.MarketContextEngine(settings,
                new ContextModel.Policy("review-context", calendar.name(), List.of(calendar), List.of(), Map.of()),
                List.of(new EventEvidence.Journal(calendarSource.journal, calendarPolicy)), Optional.empty());
        var population = new HistoricalReconstruction(settings, new HistoricalReconstruction.Policy("review-reconstruction", 2, List.of(),
                Optional.empty(), Optional.empty()), new EventEngine(settings, eventPolicy, List.of()), context, Optional.empty())
                .reconstructAll(List.of(scope));
        assertTrue(population.cuts().getFirst().calendar().isPresent());
        var schedule = new HorizonOutcomes.SchedulePolicy("review-schedule", Optional.empty(), Optional.empty());
        var protocol = new ImpactStudy.Protocol("review-freeze", start, start.plusSeconds(400), start.plusSeconds(950), start.plusSeconds(1500),
                Duration.ZERO, "fixture", Set.of(HistoricalReconstruction.Family.COMPANY), 1);
        var cut = new Cut(start.plusSeconds(1600), start.plusSeconds(1600), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var samples = List.of(outcomeSample(start.plusSeconds(65), first), outcomeSample(start.plusSeconds(125), end));
        var request = new ImpactStudy.Request(new HorizonOutcomes.Track(series, samples), HorizonOutcomes.Anchor.INFORMATION, Optional.empty(), cut);
        var engine = outcomeStudy(protocol, schedule, fixture.journal, outcomePolicy, authoritySource.journal, authorityPolicy, authority);
        var assessment = engine.evaluate(population, request);
        var row = assessment.rows().getFirst();
        assertEquals(qualifies, row.label().isPresent());
        assertEquals(qualifies ? 1 : 0, assessment.pairs().size());
        assertEquals(qualifies ? 1 : 0, assessment.counts().getFirst().eligibleRows());
        if (authorityCommit > 65) {
            assertEquals(HorizonOutcomes.State.AUTHORITY_UNAVAILABLE, row.outcome().state());
        } else {
            assertEquals(HorizonOutcomes.State.OBSERVED, row.outcome().state());
            var proof = row.outcome().authority().orElseThrow().evidence();
            assertEquals(Optional.of(start.plusSeconds(authorityCommit)), proof.committed());
            var point = row.outcome().end().orElseThrow();
            assertEquals(Optional.of(start.plusSeconds(outcomeCommit)), point.evidence().committed());
            assertEquals(start.plusSeconds(129), point.evidence().clock(Field.QUALIFICATION).orElseThrow().bounds().orElseThrow().latest());
        }
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        assertEquals(assessment, outcomeStudy(protocol, schedule, reopened, outcomePolicy, reopened, authorityPolicy, authority)
                .evaluate(population, request));

        if (qualifies) {
            var label = row.label().orElseThrow();
            assertEquals(start.plusSeconds(400), label.cutoff().decisionAt());
            var future = new HorizonOutcomes.Series(series.dataset(), series.key(), "forged-future", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                    series.measure(), series.unit(), Optional.of(start.plusSeconds(800)));
            var mismatch = engine.evaluate(population, new ImpactStudy.Request(new HorizonOutcomes.Track(future, samples),
                    HorizonOutcomes.Anchor.INFORMATION, Optional.empty(), cut));
            assertEquals(HorizonOutcomes.State.INCOMPATIBLE, mismatch.rows().getFirst().outcome().state());
            assertTrue(mismatch.pairs().isEmpty());

            var corrected = appendResearchQuote(fixture, outcomePolicy, series, 125, 510, 550, "corrected", "108", end);
            fixture.clock.move(start.plusSeconds(1601));
            var after = new ImpactStudy.Request(new HorizonOutcomes.Track(series, List.of(samples.getFirst(), samples.getLast(),
                    outcomeSample(start.plusSeconds(125), corrected))), HorizonOutcomes.Anchor.INFORMATION, Optional.empty(), cut);
            var revised = outcomeStudy(protocol, schedule, reopened, outcomePolicy, reopened, authorityPolicy, authority).evaluate(population, after);
            assertEquals(new BigDecimal("0.08"), revised.rows().getFirst().outcome().simpleReturn().orElseThrow());
            assertEquals(label, revised.pairs().getFirst().label());
            var authorityTime = start.plusSeconds(65);
            var authorityQuery = new AsOf(authority.publication().revision().logicalId(),
                    new Cut(authorityTime, authorityTime, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()));
            assertTrue(reopened.outbox().prepare(authorityPolicy, authorityQuery, UUID.randomUUID()).isEmpty());
        }
    }

    private static ImpactStudy outcomeStudy(ImpactStudy.Protocol protocol, HorizonOutcomes.SchedulePolicy schedule,
            FixtureJournal outcomeJournal, Policy outcomePolicy, FixtureJournal authorityJournal, Policy authorityPolicy,
            OutcomeAuthority.Definition authority) {
        return new ImpactStudy(protocol, new HorizonOutcomes(schedule, List.of(new EventEvidence.Journal(outcomeJournal, outcomePolicy)),
                Optional.of(new OutcomeAuthority.Registry(new EventEvidence.Journal(authorityJournal, authorityPolicy), List.of(authority)))));
    }

    private static HorizonOutcomes.Sample outcomeSample(Instant timestamp, Observation fact) {
        return new HorizonOutcomes.Sample(timestamp, new EventEvidence.Pointer(fact.claim().revision(), Category.MARKET, Optional.empty()));
    }

    private static Observation appendResearchQuote(Fixture fixture, Policy policy, HorizonOutcomes.Series series,
            long observed, long declared, long committed, String edition, String value, Observation predecessor) {
        var start = fixture.created;
        fixture.clock.move(start.plusSeconds(declared));
        var clocks = new EnumMap<Field, Stamp>(fixture.clocks().clocks());
        clocks.put(Field.PROVIDER_OBSERVATION, Stamp.exact(start.plusSeconds(observed), Origin.SYNTHETIC, "fixture-provider-clock"));
        var quote = new Observation(new Observation.Claim(fixture.ref("outcome-" + observed, edition),
                predecessor == null ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION,
                Optional.ofNullable(predecessor).map(fact -> fact.claim().revision()), "fixture-quote"),
                Category.MARKET, Observation.Role.HISTORICAL_RESEARCH, Optional.of(new Observation.MarketValue(series.key(),
                        new BigDecimal(value), series.unit(), Observation.PriceBasis.OBSERVATION, Optional.empty())),
                new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("invented-market-evidence"),
                        policy.dataset().definitionVersion(), "fixture", Optional.empty())), new Observation.Quality(Set.of()),
                Observation.Coverage.OBSERVED);
        fixture.clock.move(start.plusSeconds(committed));
        assertEquals(predecessor == null ? QUALIFIED : CORRECTION, fixture.journal.append(policy, quote).outcome());
        return quote;
    }

    private static HistoricalReconstruction historicalNews(NewsFixture news, FixtureJournal journal, NewsEdition... editions) {
        var settings = eventSettings();
        var policy = new EventModel.Policy("history-events", 1, Map.of(), Map.of(), Set.of(), Set.of(), List.of(), List.of());
        var market = new com.zerored.gmie.context.MarketContextEngine(settings,
                new ContextModel.Policy("history-context", "domestic", List.of(), List.of(), Map.of()), List.of(), Optional.empty());
        var targets = new HistoricalReconstruction.ConsumerSelection("invented-consumer-policy",
                List.of(new ConsumerContract.Selection(news.watch.target(), Optional.empty())), false);
        return new HistoricalReconstruction(settings, new HistoricalReconstruction.Policy("historical-journal", 8, List.of(),
                Optional.empty(), Optional.of(targets)), new EventEngine(settings, policy, List.of()), market,
                Optional.of(news.consumer(journal, true, editions)));
    }

    private static HistoricalReconstruction.Request historicalRequest(Instant start, long second, Long comparison) {
        var cut = start.plusSeconds(second);
        return new HistoricalReconstruction.Request(new Cut(cut, cut, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()),
                new ConstituentPlan.EventSpan(start.minusSeconds(20), start.plusSeconds(8)), new EventModel.Forecast(1),
                Optional.ofNullable(comparison).map(start::plusSeconds).map(value -> new Cut(value, value, Mode.SYNTHETIC,
                        Use.KNOWN_CONTEXT, Optional.empty())), Optional.empty(), Optional.empty());
    }

    private static final class NewsFixture {
        final Fixture fixture;
        final Policy policy;
        final ConstituentAuthority.CompanyId company = new ConstituentAuthority.CompanyId("invented-aurora");
        final NewsPlanning.CompanyWatch watch = new NewsPlanning.CompanyWatch(new NewsPlanning.CompanyTarget(company), Optional.empty());
        final NewsEvidence.StoryId story = new NewsEvidence.StoryId("invented-wire", "invented-story");
        final ConstituentPlanner planner;
        final Fixture authority;
        final Policy authorityPolicy;
        final ConstituentAuthority.Registry authorityRegistry;
        final boolean expireText;
        final boolean operational;
        final NewsPlanning.SectorWatch sector = new NewsPlanning.SectorWatch(new NewsPlanning.SectorTarget("fixture-industry", "v1",
                new ConstituentAuthority.Taxon("energy", Optional.empty())), company);
        final ConstituentAuthority.CompanyId supplier = new ConstituentAuthority.CompanyId("invented-foreign-supplier");
        final NewsPlanning.RelationshipWatch supply = new NewsPlanning.RelationshipWatch("Terra", watch.target());

        NewsFixture(String name) { this(name, false); }

        NewsFixture(String name, boolean operational) {
            this.operational = operational;
            fixture = new Fixture("news-fixture-" + name);
            expireText = name.equals("retention");
            var base = fixture.policy(fixture.clock, null, Category.PUBLICATION);
            var definition = base.dataset();
            var source = new Dataset(definition.id(), definition.route(), definition.capabilities(), definition.categories(), definition.qualification(),
                    com.zerored.gmie.source.SourceCatalog.NEWS_FIXTURE_SCHEMA, definition.entitlementReference());
            policy = new Policy(source, Category.PUBLICATION, base.rights(),
                    Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
            var start = fixture.created;
            authority = new Fixture("news-pg-authority-" + name);
            authority.clock.move(start.minusSeconds(4));
            authorityPolicy = constituentPolicy(authority, null);
            var window = new Window(start.minusSeconds(60), start.plusSeconds(180));
            var listings = operational ? List.of(new ConstituentAuthority.Security("listed-share", Optional.of("XY0000000011"), window,
                    List.of(new ConstituentAuthority.Listing("synthetic-nse", "NSE", window)))) : List.<ConstituentAuthority.Security>of();
            var legal = new ConstituentAuthority.Entity(company, ConstituentAuthority.EntityKind.LEGAL_COMPANY, window, listings);
            var alias = new ConstituentAuthority.Alias("aurora", company, ConstituentAuthority.AliasKind.OFFICIAL_NAME, "Aurora", Optional.empty(), window);
            var manifest = new ConstituentAuthority.Membership("invented-membership", window,
                    ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(company),
                    List.of(new ConstituentAuthority.MembershipRow(company, Optional.empty(), true, window)));
            var streams = new ArrayList<ConstituentAuthority.Stream>();
            var definitions = new ArrayList<>(List.<ConstituentAuthority.Definition>of(legal, alias, manifest));
            if (operational) {
                definitions.add(new ConstituentAuthority.Taxonomy(sector.target().taxonomy(), sector.target().version(), Set.of(sector.target().taxon())));
                definitions.add(new ConstituentAuthority.SectorAssignment("energy-assignment", company, sector.target().taxonomy(),
                        sector.target().version(), sector.target().taxon(), ConstituentAuthority.Classification.PRIMARY, window));
                definitions.add(new ConstituentAuthority.Entity(supplier, ConstituentAuthority.EntityKind.LEGAL_COMPANY, window, List.of()));
                definitions.add(new ConstituentAuthority.Alias("terra", supplier, ConstituentAuthority.AliasKind.OFFICIAL_NAME,
                        "Terra", Optional.empty(), window));
                definitions.add(new ConstituentAuthority.Relationship("fixture-supply", supplier, company, company,
                        ConstituentAuthority.RelationKind.SUPPLIER_TO, ConstituentAuthority.Certainty.VERIFIED, "fixture-contract", window));
            }
            for (var item : definitions) {
                var marker = constituentFact(authority, item, "original", null, start.minusSeconds(9));
                assertEquals(QUALIFIED, authority.journal.append(authorityPolicy, marker).outcome());
                streams.add(new ConstituentAuthority.Stream(item.kind(), item.subject(), List.of(constituentEdition(marker, item))));
            }
            authority.clock.move(start.plusSeconds(100));
            authorityRegistry = new ConstituentAuthority.Registry("invented-news-authority", authority.dataset, streams);
            planner = new ConstituentPlanner(eventSettings(), authorityRegistry, Optional.of(new EventEvidence.Journal(authority.journal, authorityPolicy)));
        }

        NewsEdition edition(String id, Observation.Change change, NewsEdition prior, String headline, long declared) {
            return edition(story, new NewsEvidence.Attribution(NewsEvidence.Reporting.ORIGINAL, story, "invented-origin"),
                    Optional.empty(), id, change, prior, headline, declared);
        }

        NewsEdition edition(NewsEvidence.StoryId story, NewsEvidence.Attribution attribution, Optional<EventModel.IdentityProof> identity,
                String id, Observation.Change change, NewsEdition prior, String headline, long declared) {
            return edition(story, attribution, identity, id, change, prior, headline, declared,
                    new NewsPlanning.Scope(fixture.dataset, NewsEvidence.Geography.DOMESTIC, watch));
        }

        NewsEdition edition(NewsEvidence.StoryId story, NewsEvidence.Attribution attribution, Optional<EventModel.IdentityProof> identity,
                String id, Observation.Change change, NewsEdition prior, String headline, long declared, NewsPlanning.Scope scope) {
            var revision = fixture.ref(story.key(), id);
            var start = fixture.created;
            var occurrence = start.plusSeconds(Math.min(7, declared - 4));
            var event = new ConstituentPlan.EventSpan(occurrence, occurrence);
            var article = change == Observation.Change.WITHDRAWAL ? Optional.<NewsEvidence.Article>empty() : Optional.of(
                    new NewsEvidence.Article(scope.geography(), "en", headline, Optional.empty(), "invented-news-document", event,
                            attribution, NewsEvidence.Authority.INDEPENDENT_REPORT, identity));
            var edition = new NewsEvidence.Edition(story, new EventEvidence.Pointer(revision, Category.PUBLICATION, Optional.empty()), article);
            var processing = start.plusSeconds(declared);
            var clocks = new EnumMap<Field, Stamp>(Field.class);
            clocks.put(Field.SOURCE_PUBLICATION, Stamp.exact(processing.minusSeconds(3), Origin.SYNTHETIC, "invented-news-publisher-clock"));
            for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION)) {
                clocks.put(field, Stamp.exact(processing, Origin.SYNTHETIC, "invented-news-processing-clock"));
            }
            if (prior != null) clocks.put(Field.SOURCE_REVISION, clocks.get(Field.SOURCE_PUBLICATION));
            var marker = new Observation(new Observation.Claim(revision, change, Optional.ofNullable(prior).map(value -> value.marker().claim().revision()),
                    "invented"), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    edition.marker(policy.dataset(), permissions(null), cut(0)).map(Observation.Value.class::cast),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("invented-news-document"),
                            com.zerored.gmie.source.SourceCatalog.NEWS_FIXTURE_SCHEMA, "invented", Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            return new NewsEdition(new NewsModel.Delivery(edition, scope), marker);
        }

        NewsModel.Monitor monitor(String id, NewsPlanning.Scope scope, long from, long checked, long known, long committed, int count) {
            return monitor(fixture.journal, NewsModel.MonitorState.COMPLETE, id, scope, from, checked, known, committed, count);
        }

        NewsModel.Monitor monitor(FixtureJournal journal, NewsModel.MonitorState state, String id, NewsPlanning.Scope scope,
                long from, long checked, long known, long committed, int count) {
            var start = fixture.created;
            var ref = fixture.ref(id, "one");
            var pointer = new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty());
            var monitor = new NewsModel.Monitor(scope, pointer, state,
                    new Window(start.plusSeconds(from), start.plusSeconds(from + 40)), start.plusSeconds(checked), count, "invented-news-route");
            var clocks = new EnumMap<Field, Stamp>(Field.class);
            for (var field : List.of(Field.FIRST_OBSERVED, Field.SOURCE_PUBLICATION, Field.RECEIPT, Field.FIRST_KNOWN,
                    Field.AVAILABILITY, Field.QUALIFICATION)) {
                clocks.put(field, Stamp.exact(start.plusSeconds(known), Origin.SYNTHETIC, "invented-monitor-clock"));
            }
            var marker = new Observation(new Observation.Claim(ref, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                    Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference(monitor.reference())),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("invented-monitor"),
                            com.zerored.gmie.source.SourceCatalog.NEWS_FIXTURE_SCHEMA, "invented", Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            fixture.clock.move(start.plusSeconds(committed));
            assertEquals(QUALIFIED, journal.append(policy, marker).outcome());
            return monitor;
        }

        Cut cut(long seconds) {
            var time = fixture.created.plusSeconds(seconds);
            return new Cut(time, time, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        }

        NewsModel.Request request(long seconds, Long before, NewsEdition... editions) {
            return new NewsModel.Request(cut(seconds), Optional.ofNullable(before).map(this::cut), new EventModel.Forecast(1),
                    java.util.Arrays.stream(editions).map(NewsEdition::delivery).toList(), Set.of(), List.of());
        }

        ConsumerContract.Request consumerRequest(long seconds, Long comparison) {
            var start = fixture.created;
            return new ConsumerContract.Request(ConsumerContract.VERSION, "invented-consumer-policy", "invented-attempt",
                    ConsumerContract.Role.CONSTITUENT_ENGINE, ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH, ConstituentAuthority.INDEX,
                    List.of(new ConsumerContract.Selection(watch.target(), Optional.empty())), cut(seconds),
                    new ConstituentPlan.EventSpan(start.minusSeconds(20), start.plusSeconds(8)), Optional.ofNullable(comparison).map(this::cut),
                    new EventModel.Forecast(1), Set.of(ConsumerContract.Category.COMPANY_NEWS), ConsumerContract.CoverageRequirement.BEST_EFFORT,
                    Optional.empty());
        }

        ConsumerExchange consumer(FixtureJournal journal, boolean permitted, NewsEdition... editions) {
            var deliveries = java.util.Arrays.stream(editions).map(NewsEdition::delivery).toList();
            return consumer(journal, journal, permitted, deliveries,
                    deliveries.stream().map(NewsModel.Delivery::scope).collect(java.util.stream.Collectors.toSet()), List.of());
        }

        ConsumerExchange consumer(FixtureJournal journal, FixtureJournal recipient, boolean permitted, List<NewsModel.Delivery> deliveries,
                Set<NewsPlanning.Scope> scopes, List<NewsModel.Monitor> monitors) {
            var key = ConsumerPolicy.Binding.forDataset(policy.dataset());
            var authorityBinding = ConsumerPolicy.Binding.forDataset(authorityPolicy.dataset());
            var exchangePolicy = new ConsumerPolicy("invented-consumer-policy", "invented-pg-consumer", key,
                    Map.of(key.dataset(), key, authorityBinding.dataset(), authorityBinding),
                    operational ? Map.of(sector.target(), company) : Map.of(), 2);
            var rights = ConsumerTestAuthorization.rights(exchangePolicy, fixture.clock, fixture.created.minusSeconds(120),
                    fixture.created.plusSeconds(900), operational ? List.of(watch.target(), sector.target()) : List.of(watch.target()), ignored -> permitted);
            var config = new ConsumerFixture(deliveries, scopes, monitors, List.of(new EventEvidence.Journal(recipient, policy)),
                    Optional.empty(), List.of());
            var revalidatedAuthority = new ConstituentPlanner(eventSettings(), authorityRegistry,
                    Optional.of(new EventEvidence.Journal(journal == fixture.journal ? authority.journal
                            : new FixtureJournal(FixtureDatabase.activate(configuration), authority.clock), authorityPolicy)));
            return new ConsumerExchange(eventSettings(), exchangePolicy, config, revalidatedAuthority, engine(journal, null, revalidatedAuthority), rights);
        }

        NewsEngine engine(FixtureJournal journal, String deniedField) {
            return engine(journal, deniedField, planner);
        }

        private NewsEngine engine(FixtureJournal journal, String deniedField, ConstituentPlanner referencePlanner) {
            var route = new NewsPlanning.RoutePolicy(policy.dataset(), "invented-news-route", operational
                    ? Set.of(NewsPlanning.ScopeKind.COMPANY, NewsPlanning.ScopeKind.SECTOR, NewsPlanning.ScopeKind.RELATIONSHIP)
                    : Set.of(NewsPlanning.ScopeKind.COMPANY), operational ? Set.of(NewsEvidence.Geography.DOMESTIC, NewsEvidence.Geography.INTERNATIONAL)
                    : Set.of(NewsEvidence.Geography.DOMESTIC), Set.of("en"), Set.of(NewsEvidence.TextField.HEADLINE), 2, 16,
                    Duration.ofSeconds(40), Duration.ofMinutes(3), Set.of("invented-event-issuer"), Set.of());
            return new NewsEngine(eventSettings(), new NewsModel.Policy("invented-news-policy",
                    Stamp.exact(fixture.created.minusSeconds(20), Origin.SYNTHETIC, "invented-model"), 16), referencePlanner, List.of(route),
                    List.of(new EventEvidence.Journal(journal, policy)), permissions(deniedField),
                    new FinancialTextInterpreter.FixtureEnglish(Set.of(FinancialTextInterpreter.Component.values())), Optional.empty());
        }

        Entitlement permissions(String deniedField) {
            var start = fixture.created;
            var grants = new ArrayList<Entitlement.Grant>();
            for (var field : List.of("news-headline", "news-metadata", "news-interpretation")) {
                for (var operation : List.of(Operation.FINGERPRINT, Operation.DERIVE, Operation.RESEARCH)) {
                    if (field.equals(deniedField) && operation == Operation.DERIVE) continue;
                    var scope = new Entitlement.Scope(fixture.dataset, Route.IN_MEMORY, field, Entitlement.Environment.SYNTHETIC,
                            Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, operation, policy.dataset().entitlementReference());
                    var expires = start.plusSeconds(expireText && field.equals("news-headline") && operation == Operation.DERIVE ? 60 : 3600);
                    grants.add(new Entitlement.Grant(field + "-" + operation, 1, scope, Entitlement.Effect.ALLOW,
                            start.minusSeconds(60), start.minusSeconds(60), expires, TRUST, List.of()));
                }
            }
            return new Entitlement(fixture.clock, Set.of(TRUST), grants);
        }
    }

    private static Policy constituentPolicy(Fixture fixture, Operation omitted) {
        var base = fixture.policy(fixture.clock, omitted, Category.PUBLICATION);
        var source = base.dataset();
        var dataset = new Dataset(source.id(), source.route(), source.capabilities(), source.categories(),
                source.qualification(), com.zerored.gmie.source.SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, source.entitlementReference());
        return new Policy(dataset, Category.PUBLICATION, base.rights(),
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
    }

    private static Observation constituentFact(Fixture fixture, ConstituentAuthority.Definition definition, String edition,
            Observation.RevisionRef predecessor, Instant declared) {
        var ref = fixture.ref(ConstituentAuthority.sourceSubject(definition.kind(), definition.subject()), edition);
        var stamps = new EnumMap<Field, Stamp>(Field.class);
        for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION,
                Field.CONSUMER_DURABLE)) {
            stamps.put(field, Stamp.exact(declared, Origin.SYNTHETIC, "fixture-declared"));
        }
        stamps.put(Field.SOURCE_PUBLICATION, Stamp.exact(declared.minusSeconds(1), Origin.SYNTHETIC, "fixture-source"));
        if (predecessor != null) {
            stamps.put(Field.SOURCE_REVISION, Stamp.exact(declared.minusSeconds(1), Origin.SYNTHETIC, "fixture-revision"));
        }
        return new Observation(new Observation.Claim(ref, predecessor == null ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION,
                Optional.ofNullable(predecessor), "invented"), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference(definition.reference())),
                new TemporalEvidence(stamps, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-constituent-document"),
                        com.zerored.gmie.source.SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, "invented", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }

    private static ConstituentAuthority.Edition constituentEdition(Observation fact, ConstituentAuthority.Definition definition) {
        return new ConstituentAuthority.Edition(eventPointer(fact), Optional.of(definition));
    }

    private static ConstituentPlan.Result constituentPlan(FixtureJournal journal, Policy policy, ConstituentAuthority.Registry registry,
            ConstituentAuthority.CompanyId company, Instant occurrence, Instant cutoff) {
        var cut = new Cut(cutoff, cutoff, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        return new ConstituentPlanner(eventSettings(), registry, Optional.of(new EventEvidence.Journal(journal, policy)))
                .plan(new ConstituentPlan.Request(ConstituentAuthority.INDEX, cut, new ConstituentPlan.EventSpan(occurrence, occurrence),
                        List.of(new ConstituentPlan.Mention(new ConstituentPlan.Company(company),
                                ConstituentPlan.MentionRole.DIRECT_SUBJECT, Optional.empty()))));
    }

    private static Policy contextPublicationPolicy(Fixture fixture) {
        var base = fixture.policy(fixture.clock, null, Category.PUBLICATION);
        return new Policy(base.dataset(), base.category(), base.rights(),
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
    }

    private static EventEvidence.Pointer contextPublicationPointer(Fixture fixture, String subject) {
        return new EventEvidence.Pointer(fixture.ref(subject, "first"), Category.PUBLICATION, Optional.empty());
    }

    private static void appendContextPublication(Fixture fixture, Policy policy, EventEvidence.Pointer pointer,
            String reference, Instant at, boolean consumerDurable) {
        fixture.clock.move(at);
        var clocks = fixture.clocks();
        if (consumerDurable) {
            var stamps = new EnumMap<Field, Stamp>(clocks.clocks());
            stamps.put(Field.CONSUMER_DURABLE, Stamp.exact(at, Origin.SYNTHETIC, "fixture-consumer-boundary"));
            clocks = new TemporalEvidence(stamps, Optional.empty(), Optional.empty());
        }
        var proof = new Observation(new Observation.Claim(pointer.revision(), Observation.Change.ORIGINAL, Optional.empty(), "fixture"),
                Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(reference)),
                clocks, Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of(reference), policy.dataset().definitionVersion(),
                        "fixture-publication", Optional.empty())), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        assertEquals(QUALIFIED, fixture.journal.append(policy, proof).outcome());
    }

    private static void expireMarketOnly(String dataset) throws SQLException {
        try (var owner = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.MIGRATOR, configuration.migrationPassword());
             var statement = owner.prepareStatement("UPDATE gmie_fixture.evidence SET expires_ns=0 WHERE dataset=? AND category='MARKET'")) {
            statement.setString(1, dataset);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private static com.zerored.gmie.context.ContextModel.Recipe contextRecipe(String key, Observation.Role role, NativeCandles facts,
            Observation... editions) {
        var market = new com.zerored.gmie.context.ContextModel.Market(facts.binding(), "foreign",
                com.zerored.gmie.context.ContextModel.MarketOrigin.EXTERNAL);
        return new com.zerored.gmie.context.ContextModel.Recipe(key, role, market, java.util.Arrays.stream(editions)
                .map(FixturePostgresTest::eventPointer).toList(), Optional.empty());
    }

    private static com.zerored.gmie.context.ContextModel.Manifest contextManifest(FixtureJournal journal, Policy policy,
            com.zerored.gmie.context.ContextModel.Policy settings, List<EventEvidence> otherSources, Instant asOf) {
        var sources = new ArrayList<>(otherSources);
        sources.add(new EventEvidence.Journal(journal, policy));
        return new com.zerored.gmie.context.MarketContextEngine(eventSettings(), settings, sources, Optional.empty())
                .evaluate(new com.zerored.gmie.context.ContextModel.Request("fixture-attempt",
                        new Cut(asOf, asOf, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()),
                        new EventModel.Forecast(1), Optional.empty())).manifest();
    }

    private static EventEvidence.Pointer fixtureCalendarPointer(String name) {
        var id = new DatasetId(PROVIDER, name);
        var scope = new ObservationIdentity.Scope(id, ObservationIdentity.Namespace.SYNTHETIC);
        return new EventEvidence.Pointer(new Observation.RevisionRef(scope, "calendar", "first"), Category.PUBLICATION, Optional.empty());
    }

    private static EventEvidence fixtureCalendarReader(com.zerored.gmie.context.ContextModel.Calendar definition, Instant start, boolean domestic) {
        var fixture = new Fixture(definition.proof().key().dataset().name());
        fixture.clock.move(start.minusSeconds(7));
        var base = fixture.policy(fixture.clock, null, Category.PUBLICATION);
        var calendarPolicy = new Policy(base.dataset(), base.category(), base.rights(),
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
        var dates = fixture.clocks();
        if (domestic) {
            var stamps = new EnumMap<Field, Stamp>(dates.clocks());
            stamps.put(Field.CONSUMER_DURABLE, Stamp.exact(start.minusSeconds(7), Origin.SYNTHETIC, "fixture-consumer-boundary"));
            dates = new TemporalEvidence(stamps, Optional.empty(), Optional.empty());
        }
        var proof = new Observation(new Observation.Claim(definition.proof().revision(), Observation.Change.ORIGINAL, Optional.empty(), "fixture"),
                Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(definition.reference())),
                dates, Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of(definition.reference()),
                        base.dataset().definitionVersion(), "fixture-calendar", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        assertEquals(QUALIFIED, fixture.journal.append(calendarPolicy, proof).outcome());
        fixture.clock.move(start.plusSeconds(120));
        return new EventEvidence.Journal(fixture.journal, calendarPolicy);
    }

    private record NativeCandles(Policy policy, Observation original, Observation correction,
            GlobalMarketOfflineMapper.NativeBinding binding) { }

    private static NativeCandles crossSessionCandles(Fixture fixture, Instant at) {
        return crossSessionCandles(fixture, at, "fixture-world-index-v1");
    }

    private static NativeCandles crossSessionCandles(Fixture fixture, Instant at, String instrumentId) {
        var base = fixture.policy(fixture.clock, null, Category.MARKET);
        var dataset = new Dataset(base.dataset().id(), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT), Set.of(Category.MARKET),
                Qualification.QUALIFIED, GlobalMarketOfflineMapper.SCHEMA, base.dataset().entitlementReference());
        var limit = new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(5)));
        var policy = new Policy(dataset, Category.MARKET, base.rights(), Map.of(Observation.Role.CURRENT_MARKET, limit,
                Observation.Role.OVERNIGHT, limit, Observation.Role.HISTORICAL_RESEARCH, limit));
        var instrument = new GlobalMarketOfflineMapper.Instrument(instrumentId, "fixture-global-venue",
                "fixture-calendar-v1", GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS,
                Optional.empty(), "fixture-index-definition");
        var session = new GlobalSession("fixture-window", instrument.venue(), instrument.calendarVersion(), ZoneOffset.UTC,
                LocalDate.ofInstant(at, ZoneOffset.UTC), GlobalSession.Segment.REGULAR,
                Optional.of(new TemporalEvidence.Window(at.minusSeconds(120), at.plusSeconds(7))));
        var mapper = new GlobalMarketOfflineMapper(dataset, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
        var bar = new GlobalMarketOfflineMapper.Candle(at.minusSeconds(64), at.minusSeconds(4));
        var observed = Stamp.exact(bar.end(), Origin.SYNTHETIC, "fixture-candle-end");
        var before = Stamp.exact(at, Origin.SYNTHETIC, "fixture-local-availability");
        var after = Stamp.exact(at.plusSeconds(11), Origin.SYNTHETIC, "fixture-corrected-availability");
        var revision = Stamp.exact(at.plusSeconds(9), Origin.SYNTHETIC, "fixture-source-revision");
        var original = syntheticCandle(mapper, policy, instrument, session, bar,
                new GlobalMarketOfflineMapper.Edition("fixture-original", Observation.Change.ORIGINAL, Optional.empty()),
                new BigDecimal("1024.07"), new GlobalMarketClocks(Optional.of(observed), Optional.empty(), Optional.empty(),
                        Optional.empty(), before, before, before));
        var correction = syntheticCandle(mapper, policy, instrument, session, bar, GlobalMarketOfflineMapper.Use.OVERNIGHT,
                new GlobalMarketOfflineMapper.Edition("fixture-correction", Observation.Change.CORRECTION, Optional.of("fixture-original")),
                new BigDecimal("1024.17"), new GlobalMarketClocks(Optional.of(observed), Optional.of(revision), Optional.empty(),
                        Optional.empty(), after, after, after));
        return new NativeCandles(policy, original, correction, new GlobalMarketOfflineMapper.NativeBinding(instrument, session,
                GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE, "fixture-source-bar", Optional.of(bar)));
    }

    private static Observation syntheticCandle(GlobalMarketOfflineMapper mapper, Policy policy,
            GlobalMarketOfflineMapper.Instrument instrument, GlobalSession session, GlobalMarketOfflineMapper.Candle interval,
            GlobalMarketOfflineMapper.Edition edition, BigDecimal price, GlobalMarketClocks clocks) {
        return syntheticCandle(mapper, policy, instrument, session, interval, GlobalMarketOfflineMapper.Use.CURRENT,
                edition, price, clocks);
    }

    private static Observation syntheticCandle(GlobalMarketOfflineMapper mapper, Policy policy,
            GlobalMarketOfflineMapper.Instrument instrument, GlobalSession session, GlobalMarketOfflineMapper.Candle interval,
            GlobalMarketOfflineMapper.Use use, GlobalMarketOfflineMapper.Edition edition, BigDecimal price, GlobalMarketClocks clocks) {
        return mapper.map(new GlobalMarketOfflineMapper.Sample(policy.dataset().id(), policy.dataset().definitionVersion(),
                instrument.id(), instrument.basis(), instrument.unit(), instrument.currency(),
                GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE, use,
                "fixture-source-bar", edition, Optional.of(price), Observation.Coverage.OBSERVED,
                session.id(), session.sessionDate(), Optional.of(interval), Optional.empty(), clocks))
                .normalized().orElseThrow().observation();
    }

    @Test
    void eventResearchRechecksJournalAuthorityVisibilityRetentionAndWithdrawal() throws Exception {
        var fixture = new Fixture("event-research-boundary");
        var original = fixture.original("output-release");
        var category = original.category();
        var policy = fixture.policy();
        assertEquals(QUALIFIED, fixture.journal.append(policy, original).outcome());
        var early = fixture.advance();
        var correction = fixture.revision(original, "corrected", Observation.Change.CORRECTION, original.claim().revision());
        assertEquals(CORRECTION, fixture.journal.append(policy, correction).outcome());
        var afterCorrection = fixture.advance();
        var withdrawal = fixture.revision(original, "withdrawn", Observation.Change.WITHDRAWAL, correction.claim().revision());
        assertEquals(WITHDRAWAL, fixture.journal.append(policy, withdrawal).outcome());
        var afterWithdrawal = fixture.advance();
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var coordinates = new EventModel.Coordinates("invented-issuer", "fixture-region", "output",
                EventTaxonomy.Kind.OTHER_INDIAN_RELEASE, "release", "default", Optional.empty());
        var value = (Observation.EconomicValue) original.value().orElseThrow();
        var definition = new EventModel.Definition(coordinates, EventTaxonomy.Field.OUTPUT, "production",
                EventTaxonomy.Stage.CONFIRMED, Optional.of(new EventModel.Measurement(value.series(), Optional.of(value.period()),
                "fixture-region", "fixture-series", Optional.empty(), value.unit())), Optional.empty(),
                EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
        var definitions = Map.of(original.claim().revision(), definition, correction.claim().revision(), definition,
                withdrawal.claim().revision(), definition);
        var authority = new EventModel.Authority(fixture.dataset, coordinates.issuer(), coordinates.jurisdiction(),
                coordinates.kind(), definition.field(), Optional.of(value.series()));
        var config = new EventModel.Policy("journal-event-policy", 8, definitions, Map.of(), Set.of(authority), Set.of(), List.of(), List.of());
        var engine = new EventEngine(eventSettings(), config, List.of(new EventEvidence.Journal(restarted, policy)));
        var refs = List.of(original, correction, withdrawal).stream()
                .map(fact -> new EventEvidence.Pointer(fact.claim().revision(), category, Optional.empty())).toList();
        var first = engine.evaluate(eventRequest(fixture, original, early, refs)).events().getFirst();
        var corrected = engine.evaluate(eventRequest(fixture, original, afterCorrection, refs)).events().getFirst();
        var withdrawn = engine.evaluate(eventRequest(fixture, original, afterWithdrawal, refs)).events().getFirst();
        assertEquals(first.id(), corrected.id());
        assertNotEquals(first.revision(), corrected.revision());
        assertEquals(List.of(original.claim().revision()), corrected.lifecycle().nativePredecessors());
        assertEquals(EventModel.EvidenceState.WITHDRAWN, withdrawn.lifecycle().evidence());
        assertEquals(List.of(correction.claim().revision()), withdrawn.lifecycle().nativePredecessors());
        assertTrue(restarted.asOf(policy, fixture.query(original, afterWithdrawal)).observation().isEmpty());

        var denied = new EventEngine(eventSettings(), config, List.of(new EventEvidence.Journal(restarted, fixture.policy(Operation.DERIVE))));
        assertTrue(denied.evaluate(eventRequest(fixture, original, early, refs)).withheld().stream()
                .allMatch(gap -> gap.status() == EventEvidence.Status.UNAUTHORIZED));
        assertThrows(IllegalArgumentException.class, () -> new EventEvidence.Memory(policy.dataset(), category, policy.rights(),
                policy.temporalPolicies(), List.of(original)));
        reviewExpire("evidence", fixture.dataset.name(), "0");
        assertTrue(engine.evaluate(eventRequest(fixture, original, early, refs)).events().isEmpty());
        assertEquals(3, restarted.purgeExpired(256));
        assertTrue(engine.evaluate(eventRequest(fixture, original, early, refs)).events().isEmpty());
        assertEquals(WITHHELD, restarted.append(policy, original).outcome());
    }

    @Test
    void nativeV2EventJournalResearchDoesNotOpenTheOutbox() {
        var fixture = new Fixture("event-native-market-v2");
        var at = fixture.clock.instant();
        var candles = crossSessionCandles(fixture, at);
        var original = candles.original();
        var policy = candles.policy();
        assertEquals(QUALIFIED, fixture.journal.append(policy, original).outcome());
        var before = fixture.advance();
        fixture.clock.move(at.plusSeconds(11));
        assertEquals(CORRECTION, fixture.journal.append(policy, candles.correction()).outcome());
        var after = fixture.advance();
        var value = (Observation.MarketValue) original.value().orElseThrow();
        var coordinates = new EventModel.Coordinates("invented-venue", "fixture-region", "global-index",
                EventTaxonomy.Kind.GLOBAL_OBSERVATION, "bar", "native", Optional.empty());
        var definition = new EventModel.Definition(coordinates, EventTaxonomy.Field.EQUITY, "close",
                EventTaxonomy.Stage.ANNOUNCED, Optional.of(new EventModel.Measurement(value.instrument(), Optional.empty(),
                "fixture-region", "cash-index", Optional.empty(), value.unit())), Optional.empty(), EventModel.Scope.GLOBAL,
                Optional.empty(), List.of());
        var config = new EventModel.Policy("native-event-research", 8,
                Map.of(original.claim().revision(), definition, candles.correction().claim().revision(), definition),
                Map.of(), Set.of(), Set.of(), List.of(), List.of());
        var newJournal = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var engine = new EventEngine(eventSettings(), config, List.of(new EventEvidence.Journal(newJournal, policy)));
        var live = new EventEvidence.Pointer(original.claim().revision(), Category.MARKET, Optional.of(Observation.Role.CURRENT_MARKET));
        var overnight = new EventEvidence.Pointer(candles.correction().claim().revision(), Category.MARKET, Optional.of(Observation.Role.OVERNIGHT));
        var first = engine.evaluate(eventRequest(fixture, original, before, List.of(live, overnight))).events().getFirst();
        var second = engine.evaluate(eventRequest(fixture, original, after, List.of(live, overnight))).events().getFirst();
        assertEquals(first.id(), second.id());
        assertEquals(List.of(original.claim().revision()), second.lifecycle().nativePredecessors());
        assertTrue(newJournal.outbox().prepare(policy, fixture.query(original, after), UUID.randomUUID()).isEmpty());
    }

    @Test
    void canonicalEventRootProofSurvivesDurableOutOfOrderChainAndWithdrawal() {
        var fixture = new Fixture("event-durable-ancestry");
        var policy = fixture.policy();
        var root = fixture.original("official-release");
        assertEquals(QUALIFIED, fixture.journal.append(policy, root).outcome());
        var firstAt = fixture.advance();
        var second = fixture.revision(root, "second", Observation.Change.CORRECTION, root.claim().revision());
        assertEquals(CORRECTION, fixture.journal.append(policy, second).outcome());
        var secondAt = fixture.advance();
        var third = fixture.revision(second, "third", Observation.Change.CORRECTION, second.claim().revision());
        fixture.advance();
        var fourth = fixture.revision(third, "fourth", Observation.Change.CORRECTION, third.claim().revision());
        assertEquals(WITHHELD, fixture.journal.append(policy, fourth).outcome());
        var orphanAt = fixture.advance();
        assertEquals(CORRECTION, fixture.journal.append(policy, third).outcome());
        var completeAt = fixture.advance();
        var withdrawal = fixture.revision(fourth, "withdrawal", Observation.Change.WITHDRAWAL, fourth.claim().revision());
        assertEquals(WITHDRAWAL, fixture.journal.append(policy, withdrawal).outcome());
        var withdrawalAt = fixture.advance();
        var repeatedAt = fixture.advance();

        var revisions = List.of(root, second, third, fourth, withdrawal);
        var definition = journalEventDefinition(root);
        var definitions = new java.util.HashMap<Observation.RevisionRef, EventModel.Definition>();
        revisions.forEach(fact -> definitions.put(fact.claim().revision(), definition));
        var proof = new EventModel.IdentityProof(definition.coordinates(), "root-issuer-record",
                Stamp.exact(firstAt.minusSeconds(1), Origin.SYNTHETIC, "invented-proof-clock"));
        var settings = new EventModel.Policy("ancestry-r1", 8, definitions, Map.of(root.claim().revision(), proof),
                Set.of(journalEventAuthority(root, definition)), Set.of(), List.of(), List.of());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), fixture.clock);
        var engine = new EventEngine(eventSettings(), settings, List.of(new EventEvidence.Journal(restarted, policy)));
        var refs = revisions.stream().map(FixturePostgresTest::eventPointer).toList();

        var first = engine.evaluate(eventRequest(fixture, root, firstAt, refs)).events().getFirst();
        var prior = engine.evaluate(eventRequest(fixture, root, secondAt, refs)).events().getFirst();
        assertEquals(first.id(), prior.id());
        assertTrue(engine.evaluate(eventRequest(fixture, root, orphanAt, refs)).events().isEmpty());
        var reconstructed = engine.evaluate(eventCompare(fixture, root, completeAt, secondAt, refs)).events().getFirst();
        assertEquals(first.id(), reconstructed.id());
        assertEquals(Optional.of(prior.revision()), reconstructed.comparedRevision());
        assertEquals(4, reconstructed.components().getFirst().preferred().orElseThrow().verifiedLineage().size());
        var marked = engine.evaluate(eventCompare(fixture, root, withdrawalAt, completeAt, refs)).events().getFirst();
        var unchanged = engine.evaluate(eventCompare(fixture, root, repeatedAt, withdrawalAt, refs)).events().getFirst();
        assertEquals(first.id(), marked.id());
        assertEquals(Set.of(EventModel.Novelty.WITHDRAWAL), marked.relevance().novelty());
        assertEquals(EventModel.EvidenceState.WITHDRAWN, unchanged.lifecycle().evidence());
        assertEquals(Set.of(EventModel.Novelty.UNCHANGED), unchanged.relevance().novelty());
        assertEquals(marked.revision(), unchanged.revision());
    }

    @Test
    void persistedLateIdentityMergerRetainsPriorViewsUntilComparisonEvidenceExpires() throws Exception {
        var first = new Fixture("event-identity-expiring");
        var second = new Fixture("event-identity-retained");
        var a = first.original("one-publisher");
        var b = second.original("second-publisher");
        assertEquals(QUALIFIED, first.journal.append(first.policy(), a).outcome());
        assertEquals(QUALIFIED, second.journal.append(second.policy(), b).outcome());
        var early = first.advance();
        var timely = first.advance();
        second.clock.move(first.clock.instant());
        var definition = journalEventDefinition(a);
        var proof = new EventModel.IdentityProof(definition.coordinates(), "late-release-reconciliation",
                Stamp.exact(early.plusSeconds(1), Origin.SYNTHETIC, "identity-proof"));
        var config = new EventModel.Policy("compare-r1", 8, Map.of(a.claim().revision(), definition, b.claim().revision(), definition),
                Map.of(a.claim().revision(), proof, b.claim().revision(), proof), Set.of(), Set.of(), List.of(), List.of());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), first.clock);
        var engine = new EventEngine(eventSettings(), config, List.of(new EventEvidence.Journal(restarted, first.policy()),
                new EventEvidence.Journal(restarted, second.policy())));
        var refs = List.of(eventPointer(a), eventPointer(b));
        var initial = engine.evaluate(eventRequest(first, a, early, refs));
        assertEquals(2, initial.events().size());
        var joined = engine.evaluate(eventCompare(first, a, timely, early, refs)).events().getFirst();
        assertEquals(Set.of(EventModel.Novelty.UNCHANGED), joined.relevance().novelty());
        assertEquals(2, joined.identityAdjudications().size());
        assertEquals(initial, engine.evaluate(eventRequest(first, a, early, refs)));

        reviewExpire("evidence", first.dataset.name(), "0");
        var restricted = engine.evaluate(eventCompare(first, a, timely, early, refs)).events().getFirst();
        assertEquals(EventModel.ComparisonState.UNAVAILABLE, restricted.comparison().state());
        assertEquals(Set.of(EventModel.Novelty.COMPARISON_UNAVAILABLE), restricted.relevance().novelty());
        assertEquals(EventModel.EvidenceState.QUALIFIED, restricted.lifecycle().evidence());
        assertEquals(1, restarted.purgeExpired(256));
        assertEquals(WITHHELD, restarted.append(first.policy(), a).outcome());
        assertEquals(EventModel.ComparisonState.UNAVAILABLE,
                engine.evaluate(eventCompare(first, a, timely, early, refs)).events().getFirst().comparison().state());
    }

    private static EventEvidence.Pointer eventPointer(Observation observation) {
        return new EventEvidence.Pointer(observation.claim().revision(), observation.category(), Optional.empty());
    }

    private static EventModel.Request eventCompare(Fixture fixture, Observation observation, Instant cutoff, Instant before,
            List<EventEvidence.Pointer> refs) {
        return new EventModel.Request(fixture.query(observation, cutoff).cut(), Optional.of(fixture.query(observation, before).cut()),
                new EventModel.Forecast(1), refs);
    }

    private static EventModel.Definition journalEventDefinition(Observation observation) {
        var coordinates = new EventModel.Coordinates("invented-issuer", "fixture-region", "output",
                EventTaxonomy.Kind.OTHER_INDIAN_RELEASE, "release", "default", Optional.empty());
        var value = (Observation.EconomicValue) observation.value().orElseThrow();
        var measure = new EventModel.Measurement(value.series(), Optional.of(value.period()), "fixture-region", "fixture-series",
                Optional.empty(), value.unit());
        return new EventModel.Definition(coordinates, EventTaxonomy.Field.OUTPUT, "production", EventTaxonomy.Stage.CONFIRMED,
                Optional.of(measure), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
    }

    private static EventModel.Authority journalEventAuthority(Observation observation, EventModel.Definition definition) {
        var coordinates = definition.coordinates();
        return new EventModel.Authority(observation.claim().revision().scope().dataset(), coordinates.issuer(), coordinates.jurisdiction(),
                coordinates.kind(), definition.field(), definition.measurement().map(EventModel.Measurement::series));
    }

    @Test
    void surpriseJournalReconstructsPreReleaseEditionAndRevisionAfterRestart() throws Exception {
        var actuals = new Fixture("surprise-actual");
        var forecasts = new Fixture("surprise-expectation", new ProviderId(Family.SYNTHETIC, "independent-fixture-survey"));
        var origin = forecasts.clock.instant();
        var prior = changeValue(forecasts.original("forecast"), "5.50");
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), prior).outcome());
        actuals.clock.move(origin.plusSeconds(12));
        var original = changeValue(actuals.original("economic-output"), "5.00");
        assertEquals(QUALIFIED, actuals.journal.append(actuals.policy(), original).outcome());
        var initialCut = origin.plusSeconds(22);
        forecasts.clock.move(origin.plusSeconds(16));
        var amendment = changeValue(forecasts.revision(prior, "late-amendment", Observation.Change.CORRECTION,
                prior.claim().revision()), "5.00");
        assertEquals(CORRECTION, forecasts.journal.append(forecasts.policy(), amendment).outcome());
        forecasts.clock.move(origin.plusSeconds(20));
        var revisionForecast = changeValue(forecasts.original("revision-survey"), "5.10");
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), revisionForecast).outcome());
        actuals.clock.move(origin.plusSeconds(28));
        var revision = changeValue(actuals.revision(original, "revised", Observation.Change.CORRECTION, original.claim().revision()), "5.20");
        assertEquals(CORRECTION, actuals.journal.append(actuals.policy(), revision).outcome());
        var later = actuals.advance();
        forecasts.clock.move(later);

        var key = journalSurpriseKey(original);
        var expectations = List.of(journalExpectation(prior, key, Optional.empty()), journalExpectation(amendment, key, Optional.empty()),
                journalExpectation(revisionForecast, key, Optional.of(revision.claim().revision())));
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), actuals.clock);
        var engine = journalSurpriseEngine(reopened, actuals.policy(), forecasts.policy(), key, List.of(original, revision), expectations);
        var early = journalSurpriseRequest(key, actuals, original, origin.plusSeconds(10), Optional.empty());
        assertEquals(SurpriseModel.Case.C_ACTUAL_UNAVAILABLE, engine.evaluate(early).outcome());
        var initial = engine.evaluate(journalSurpriseRequest(key, actuals, original, initialCut, Optional.empty()));
        var current = journalSurpriseRequest(key, actuals, original, later, Optional.of(initialCut));
        var revised = engine.evaluate(current);
        assertEquals(SurpriseModel.Case.A_MATCHED, initial.outcome());
        assertEquals(prior.claim().revision(), initial.initialSurprise().value().orElseThrow().difference().comparison());
        assertEquals(initial.initialSurprise().value().orElseThrow().difference(), revised.initialSurprise().value().orElseThrow().difference());
        assertEquals(new BigDecimal("0.20"), revised.revisionMagnitude().value().orElseThrow().value());
        assertEquals(new BigDecimal("0.10"), revised.revisionSurprise().value().orElseThrow().difference().value());
        assertEquals(SurpriseModel.Case.A_MATCHED, revised.outcome());
        var denied = journalSurpriseEngine(reopened, actuals.policy(), forecasts.policy(Operation.DERIVE), key,
                List.of(original, revision), expectations);
        assertEquals(SurpriseModel.Reason.UNAUTHORIZED, denied.evaluate(current).initialSurprise().reason());

        reviewExpire("evidence", forecasts.dataset.name(), "0");
        assertEquals(SurpriseModel.Reason.EXPIRED, engine.evaluate(current).initialSurprise().reason());
        assertEquals(3, reopened.purgeExpired(256));
        assertEquals(SurpriseModel.Reason.MISSING, engine.evaluate(current).initialSurprise().reason());
        assertEquals(WITHHELD, reopened.append(forecasts.policy(), prior).outcome());
        assertTrue(engine.evaluate(current).revisionMagnitude().value().isPresent());
    }

    @Test
    void surpriseJournalRejectsBackdatedPayloadWhenFirstCommittedAfterRelease() {
        var actuals = new Fixture("surprise-visibility-actual");
        var forecasts = new Fixture("surprise-visibility-survey", new ProviderId(Family.SYNTHETIC, "second-fixture-survey"));
        var start = forecasts.clock.instant();
        var earlyPayload = changeValue(forecasts.original("late-journal-observation"), "5.50");
        actuals.clock.move(start.plusSeconds(10));
        var original = changeValue(actuals.original("published-release"), "5.00");
        assertEquals(QUALIFIED, actuals.journal.append(actuals.policy(), original).outcome());
        forecasts.clock.move(start.plusSeconds(15));
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), earlyPayload).outcome());
        var latest = start.plusSeconds(22);
        actuals.clock.move(latest);
        forecasts.clock.move(latest);
        var key = journalSurpriseKey(original);
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), actuals.clock);
        var engine = journalSurpriseEngine(reopened, actuals.policy(), forecasts.policy(), key, List.of(original),
                List.of(journalExpectation(earlyPayload, key, Optional.empty())));
        var result = engine.evaluate(journalSurpriseRequest(key, actuals, original, latest, Optional.empty()));
        assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, result.outcome());
        assertEquals(SurpriseModel.Reason.LATE_SYSTEM_KNOWLEDGE, result.initialSurprise().reason());
        var timing = result.expectationTiming().getFirst();
        var actualPublication = result.actual().value().orElseThrow().published().bounds().orElseThrow().earliest();
        assertTrue(timing.declaredAvailability().orElseThrow().bounds().orElseThrow().latest().isBefore(actualPublication));
        assertTrue(timing.journalVisibleAt().orElseThrow().isAfter(actualPublication));
        assertTrue(reopened.asOf(forecasts.policy(), forecasts.query(earlyPayload, latest)).observation().isPresent());
    }

    @Test
    void surpriseJournalPreservesOriginalAndRevisionPublicationBoundariesAfterRestart() {
        var actuals = new Fixture("surprise-causality-actual");
        var forecasts = new Fixture("surprise-causality-survey", new ProviderId(Family.SYNTHETIC, "causality-fixture-survey"));
        var start = forecasts.clock.instant();
        forecasts.clock.move(start.plusSeconds(96));
        var lateInitial = changeValue(forecasts.original("late-initial"), "5.50");
        lateInitial = withClock(lateInitial, Field.SOURCE_PUBLICATION, start.plusSeconds(94));
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), lateInitial).outcome());
        actuals.clock.move(start.plusSeconds(104));
        var first = changeValue(actuals.original("clock-tested-output"), "5.00");
        first = withClock(first, Field.SOURCE_PUBLICATION, start.plusSeconds(90));
        first = withClock(first, Field.ACTUAL_RELEASE, start.plusSeconds(100));
        assertEquals(QUALIFIED, actuals.journal.append(actuals.policy(), first).outcome());

        forecasts.clock.move(start.plusSeconds(146));
        var lateRevision = changeValue(forecasts.original("late-revision"), "5.10");
        lateRevision = withClock(lateRevision, Field.SOURCE_PUBLICATION, start.plusSeconds(144));
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), lateRevision).outcome());
        actuals.clock.move(start.plusSeconds(154));
        var correction = changeValue(actuals.revision(first, "corrected", Observation.Change.CORRECTION, first.claim().revision()), "5.20");
        correction = withClock(correction, Field.SOURCE_PUBLICATION, start.plusSeconds(140));
        correction = withClock(correction, Field.SOURCE_REVISION, start.plusSeconds(150));
        correction = withClock(correction, Field.ACTUAL_RELEASE, start.plusSeconds(100));
        assertEquals(CORRECTION, actuals.journal.append(actuals.policy(), correction).outcome());

        var initialCut = start.plusSeconds(125);
        var latest = start.plusSeconds(170);
        actuals.clock.move(latest);
        forecasts.clock.move(latest);
        var key = journalSurpriseKey(first);
        var actualFacts = List.of(first, correction);
        var expectations = List.of(journalExpectation(lateInitial, key, Optional.empty()),
                journalExpectation(lateRevision, key, Optional.of(correction.claim().revision())));
        var priorRequest = journalSurpriseRequest(key, actuals, first, initialCut, Optional.empty());
        var currentRequest = journalSurpriseRequest(key, actuals, first, latest, Optional.of(initialCut));
        var engine = journalSurpriseEngine(actuals.journal, actuals.policy(), forecasts.policy(), key, actualFacts, expectations);
        var before = engine.evaluate(priorRequest);
        var after = engine.evaluate(currentRequest);
        assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, before.outcome());
        assertEquals(SurpriseModel.Reason.AFTER_RELEASE, before.initialSurprise().reason());
        assertEquals(first.claim().revision(), before.actual().value().orElseThrow().edition());
        assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, after.outcome());
        assertEquals(SurpriseModel.Reason.AFTER_RELEASE, after.revisionSurprise().reason());
        assertEquals(new BigDecimal("0.20"), after.revisionMagnitude().value().orElseThrow().value());
        assertEquals(start.plusSeconds(90), before.actual().value().orElseThrow().published().bounds().orElseThrow().earliest());
        assertEquals(start.plusSeconds(140), after.actual().value().orElseThrow().published().bounds().orElseThrow().earliest());

        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), actuals.clock);
        var rebuilt = journalSurpriseEngine(restarted, actuals.policy(), forecasts.policy(), key, actualFacts, expectations);
        assertEquals(before, rebuilt.evaluate(priorRequest));
        assertEquals(after, rebuilt.evaluate(currentRequest));
        assertEquals(first, restarted.asOf(actuals.policy(), actuals.query(first, initialCut)).observation().orElseThrow());
        assertEquals(correction, restarted.asOf(actuals.policy(), actuals.query(first, latest)).observation().orElseThrow());
    }

    @Test
    void surpriseJournalRejectsManifestPopulationContradictingNativeCpiAfterRestart() {
        var actuals = new Fixture("surprise-native-cpi");
        var forecasts = new Fixture("surprise-native-cpi-survey", new ProviderId(Family.SYNTHETIC, "native-cpi-fixture-survey"));
        var cpiPolicy = offlineMappingPolicy(actuals, MospiCpiOfflineMapper.SCHEMA);
        var forecast = changeValue(forecasts.original("statistical-forecast"), "5.50");
        assertEquals(QUALIFIED, forecasts.journal.append(forecasts.policy(), forecast).outcome());
        actuals.clock.move(forecasts.clock.instant().plusSeconds(12));
        var first = new MospiCpiOfflineMapper(cpiPolicy.dataset(), Set.of(2024)).map(new MospiCpiOfflineMapper.ExtractedRelease(
                offlinePublication(actuals, cpiPolicy, "fixture-combined-cpi"),
                new MospiCpiOfflineMapper.ExtractedRow(java.time.YearMonth.of(2025, 1), MospiCpiOfflineMapper.Population.COMBINED, 2024,
                        MospiCpiOfflineMapper.Stage.PROVISIONAL, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED,
                        new OfflineEconomicRelease.Edition("first", Observation.Change.ORIGINAL, Optional.empty()),
                        Optional.empty(), Optional.of(new OfflineEconomicRelease.DecimalField("5.00", Observation.Unit.PERCENT))),
                Optional.empty())).observations().getFirst();
        assertEquals(QUALIFIED, actuals.journal.append(cpiPolicy, first).outcome());
        assertEquals(DUPLICATE, actuals.journal.append(cpiPolicy, first).outcome());
        var at = actuals.advance();
        forecasts.clock.move(at);
        var period = LocalDate.of(2025, 1, 1);
        var nativeSeries = ((Observation.EconomicValue) first.value().orElseThrow()).series();
        var coords = new EventModel.Coordinates("fixture-cpi-authority", "IN", "headline", EventTaxonomy.Kind.CPI_RELEASE,
                "fixture-combined-cpi", "headline", Optional.of(period));
        var base = new EventModel.Definition(coords, EventTaxonomy.Field.INFLATION, "headline-yoy", EventTaxonomy.Stage.PROVISIONAL,
                Optional.of(new EventModel.Measurement(nativeSeries, Optional.of(period), "all-india", "as-published",
                        Optional.of(2024), Observation.Unit.PERCENT)), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), actuals.clock);
        for (var population : List.of("combined", "rural")) {
            var series = new ReleaseSeries.Definition(nativeSeries, base.field(), base.component(), "headline-cpi-yoy",
                    "all-india", population, Optional.empty(), ReleaseSeries.Unit.PERCENT_LEVEL, Optional.of(2024),
                    ReleaseSeries.Adjustment.UNADJUSTED, ReleaseSeries.Frequency.MONTHLY, "as-published", "fixture-cpi-method");
            var key = new ReleaseSeries.Key(coords, period, series);
            var expectation = new SurpriseModel.Expectation(eventPointer(forecast),
                    new SurpriseModel.Target(key, EventTaxonomy.Stage.PROVISIONAL, Optional.empty()),
                    "invented-series", ReleaseSeries.Unit.PERCENT_LEVEL, SurpriseModel.ExpectationKind.INDIVIDUAL,
                    "independent-fixture-publication", Optional.empty(), SurpriseModel.Acquisition.CONTEMPORANEOUS_FIXTURE);
            var request = journalSurpriseRequest(key, actuals, first, at, Optional.empty());
            var before = journalSurpriseEngine(actuals.journal, cpiPolicy, forecasts.policy(), key, List.of(first),
                    List.of(expectation), base).evaluate(request);
            var after = journalSurpriseEngine(restarted, cpiPolicy, forecasts.policy(), key, List.of(first),
                    List.of(expectation), base).evaluate(request);
            assertEquals(before, after);
            if (population.equals("combined")) {
                assertEquals(SurpriseModel.Case.A_MATCHED, after.outcome());
                assertEquals(new BigDecimal("-0.50"), after.initialSurprise().value().orElseThrow().difference().value());
            } else {
                assertEquals(SurpriseModel.Case.C_ACTUAL_UNAVAILABLE, after.outcome());
                assertEquals(SurpriseModel.Reason.INCOMPATIBLE, after.actual().reason());
                assertTrue(after.initialSurprise().value().isEmpty());
            }
        }
        assertEquals(first, restarted.asOf(cpiPolicy, actuals.query(first, at)).observation().orElseThrow());
    }

    private static Observation withClock(Observation fact, Field field, Instant at) {
        var clocks = new EnumMap<Field, Stamp>(fact.temporal().clocks());
        clocks.put(field, Stamp.exact(at, Origin.SYNTHETIC, "invented-edition-clock"));
        return new Observation(fact.claim(), fact.category(), fact.role(), fact.value(),
                new TemporalEvidence(clocks, fact.temporal().valid(), fact.temporal().effective()),
                fact.provenance(), fact.quality(), fact.coverage());
    }

    private static Observation changeValue(Observation observation, String amount) {
        var value = (Observation.EconomicValue) observation.value().orElseThrow();
        return new Observation(observation.claim(), observation.category(), observation.role(),
                Optional.of(new Observation.EconomicValue(value.series(), value.period(), new BigDecimal(amount), value.unit())),
                observation.temporal(), observation.provenance(), observation.quality(), observation.coverage());
    }

    private static ReleaseSeries.Key journalSurpriseKey(Observation observation) {
        var base = journalEventDefinition(observation);
        var measure = base.measurement().orElseThrow();
        var series = new ReleaseSeries.Definition(measure.series(), base.field(), base.component(), "synthetic-output-rate",
                measure.geography(), "fixture-population", Optional.empty(), ReleaseSeries.Unit.PERCENT_LEVEL, Optional.empty(),
                ReleaseSeries.Adjustment.NOT_APPLICABLE, ReleaseSeries.Frequency.MONTHLY, measure.basis(), "invented-method");
        return new ReleaseSeries.Key(base.coordinates(), measure.period().orElseThrow(), series);
    }

    private static SurpriseModel.Expectation journalExpectation(Observation fact, ReleaseSeries.Key key,
            Optional<Observation.RevisionRef> edition) {
        var target = new SurpriseModel.Target(key, EventTaxonomy.Stage.CONFIRMED, edition);
        return new SurpriseModel.Expectation(eventPointer(fact), target, "invented-series", ReleaseSeries.Unit.PERCENT_LEVEL,
                SurpriseModel.ExpectationKind.INDIVIDUAL, "independent-fixture-publication", Optional.empty(),
                SurpriseModel.Acquisition.CONTEMPORANEOUS_FIXTURE);
    }

    private static SurpriseEngine journalSurpriseEngine(FixtureJournal journal, Policy actualPolicy, Policy expectationPolicy,
            ReleaseSeries.Key key, List<Observation> actuals, List<SurpriseModel.Expectation> expectations) {
        return journalSurpriseEngine(journal, actualPolicy, expectationPolicy, key, actuals, expectations,
                journalEventDefinition(actuals.getFirst()));
    }

    private static SurpriseEngine journalSurpriseEngine(FixtureJournal journal, Policy actualPolicy, Policy expectationPolicy,
            ReleaseSeries.Key key, List<Observation> actuals, List<SurpriseModel.Expectation> expectations, EventModel.Definition base) {
        var classifications = new java.util.HashMap<Observation.RevisionRef, EventModel.Definition>();
        var keys = new java.util.HashMap<Observation.RevisionRef, ReleaseSeries.Key>();
        actuals.forEach(fact -> {
            classifications.put(fact.claim().revision(), base);
            keys.put(fact.claim().revision(), key);
        });
        var eventPolicy = new EventModel.Policy("fixture-surprise-event-policy", 16, classifications, Map.of(),
                Set.of(journalEventAuthority(actuals.getFirst(), base)), Set.of(), List.of(), List.of());
        var events = new EventEngine(eventSettings(), eventPolicy, List.of(new EventEvidence.Journal(journal, actualPolicy)));
        return new SurpriseEngine(events, new SurpriseModel.Policy("synthetic-surprise-journal", actuals.stream()
                .map(FixturePostgresTest::eventPointer).toList(), keys, expectations, Duration.ZERO, Duration.ofMinutes(5)),
                List.of(new EventEvidence.Journal(journal, expectationPolicy)));
    }

    private static SurpriseModel.Request journalSurpriseRequest(ReleaseSeries.Key key, Fixture fixture,
            Observation observation, Instant cutoff, Optional<Instant> original) {
        return new SurpriseModel.Request(key, fixture.query(observation, cutoff).cut(), new EventModel.Forecast(1),
                original.map(at -> fixture.query(observation, at).cut()), Optional.empty(), Optional.empty());
    }

    private static GmieProperties eventSettings() {
        return new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1), Set.of(), null, null);
    }

    private static EventModel.Request eventRequest(Fixture fixture, Observation reference, Instant cutoff, List<EventEvidence.Pointer> refs) {
        return new EventModel.Request(fixture.query(reference, cutoff).cut(), Optional.empty(), new EventModel.Forecast(1), refs);
    }

    private static FixtureDatabase.Settings settings(int port, UUID marker, Duration retention) {
        return new FixtureDatabase.Settings(true, port, marker, configuration.migrationPassword(),
                configuration.runtimePassword(), 32, 5000, retention, 3);
    }

    private static java.sql.Connection database() throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + configuration.port() + "/gmie_fixture",
                FixtureDatabase.RUNTIME, configuration.runtimePassword());
    }

    private static long scalar(String query) throws SQLException {
        try (var connection = database(); var statement = connection.createStatement(); var result = statement.executeQuery(query)) {
            assertTrue(result.next());
            return result.getLong(1);
        }
    }

    private static final class InjectedFailure extends RuntimeException { }

    private static final class MutableClock extends Clock {
        private volatile Instant instant;
        MutableClock(Instant instant) { this.instant = instant; }
        void move(Instant next) { instant = next; }
        public Instant instant() { return instant; }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return Clock.fixed(instant, zone); }
    }

    @Test
    void domesticGuardedEvidenceCannotBypassGuard() {
        var f = new Fixture("domestic-guard-probe");
        var base = f.policy();
        var original = f.original("protected");
        var clocks = new EnumMap<Field, Stamp>(original.temporal().clocks());
        clocks.put(Field.QUALIFICATION, Stamp.exact(f.created, Origin.SYNTHETIC, "source-grant-v1:protected"));
        var protectedFact = new Observation(original.claim(), original.category(), original.role(), original.value(),
                new TemporalEvidence(clocks, Optional.empty(), Optional.empty()), original.provenance(), original.quality(), original.coverage());
        var guard = new JournalRequest.SourceGuard() {
            public boolean mayStore(Instant now, Duration retention) { return true; }
            public boolean mayRead(Instant now) { return true; }
            public boolean mayProject(Observation o, Observation.Role role, Instant decision) { return false; }
            public boolean matchesProof(Observation o) { return protectedFact.equals(o); }
            public Optional<Instant> releaseUntil(String recipient, Instant now) { return Optional.empty(); }
        };
        var policy = new Policy(base.dataset(), base.category(), base.rights(), base.temporalPolicies(), Optional.of(guard));
        assertEquals(QUALIFIED, f.journal.append(policy, protectedFact).outcome());
        var query = f.query(protectedFact, f.advance());
        assertEquals(FixtureJournal.QueryStatus.UNAUTHORIZED, f.journal.asOf(base, query).status());
        assertEquals(FixtureJournal.QueryStatus.UNAUTHORIZED, f.journal.asOf(policy, query).status());
    }

    /** Invented manifests plus the production acquisition lane and real fixture checkpoints. */
    static final class DomesticRun {
        final Fixture f;
        final Policy base;
        final DomesticDocument.Channel channel;
        final Dataset wire;
        final ProviderRequest.Product product;
        final Checkpoint start;
        final java.util.concurrent.atomic.AtomicBoolean current = new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

        DomesticRun(String name, DomesticDocument.Channel channel, String schema) {
            f = new Fixture("domestic-" + name);
            this.channel = channel;
            start = f.checkpoint("release-review", new Opaque("start"));
            if (schema.equals(DomesticDocument.NOTICE_SCHEMA)) {
                var original = f.policy(f.clock, null, Category.PUBLICATION);
                var dataset = new Dataset(f.dataset, Route.IN_MEMORY, Set.of(Capability.PUBLICATION), Set.of(Category.PUBLICATION),
                        Qualification.QUALIFIED, schema, "invented-grant");
                base = new Policy(dataset, Category.PUBLICATION, original.rights(), Map.of(Observation.Role.PUBLICATION_REFERENCE,
                        new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
            } else {
                base = offlineMappingPolicy(f, schema);
            }
            product = switch (channel) {
                case PIB -> ProviderRequest.Product.PIB_PRESS_FEED;
                case SEBI -> ProviderRequest.Product.SEBI_FEED;
                case RBI, MOSPI -> ProviderRequest.Product.RBI_PRESS_FEED; // no dispatch for press-note fields
            };
            wire = new Dataset(new DatasetId(PROVIDER, "discovery-" + name), Route.IN_MEMORY, Set.of(Capability.PUBLICATION),
                    Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-feed-wire", "invented-grant");
        }

        DomesticDocument document(String id, String official, DomesticDocument.Kind kind, Optional<String> parent,
                Optional<LocalDate> effective) {
            var pub = offlinePublication(f, base, id);
            var host = channel == DomesticDocument.Channel.RBI ? "www.rbi.org.in"
                    : channel.name().toLowerCase(java.util.Locale.ROOT) + ".gov.in";
            boolean mirror = channel == DomesticDocument.Channel.PIB && kind == DomesticDocument.Kind.MPC_RESOLUTION;
            return new DomesticDocument(pub, channel, java.net.URI.create("https://" + host + "/invented/" + id), "en",
                    mirror ? "RBI" : channel == DomesticDocument.Channel.PIB ? "GOI.finance" : channel.name(),
                    official, kind, mirror ? DomesticDocument.Relation.REPUBLICATION : DomesticDocument.Relation.ORIGINAL,
                    id, parent, effective, "market", Optional.empty(), Optional.of("financial-services"));
        }

        DomesticRoute route(DomesticRoute.Extract... manifest) {
            return new DomesticRoute(base, new DomesticRoute.Grant("approved-v1", f.created.minusSeconds(120),
                    f.created.plusSeconds(3500), RETENTION, Set.of(DomesticRoute.Use.values()), current::get),
                    List.of(manifest), channel == DomesticDocument.Channel.MOSPI ? Optional.empty() :
                    Optional.of(new ProviderAcquisition.Plan(wire.id(), ProviderRequest.feed(product),
                            Entitlement.Environment.SYNTHETIC)));
        }

        OperationalIngestion worker(FixtureJournal journal, String links) {
            var runtime = operationalRuntime(f.clock, Map.of(product, wire), Map.of(), (request, timeout, bytes) -> {
                calls.incrementAndGet();
                assertEquals(product, request.product());
                String xml = "<rss version=\"2.0\"><channel>" + links + "</channel></rss>";
                return new ProviderAcquisition.WireResponse(200, "application/rss+xml", Optional.empty(),
                        xml.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            });
            return new OperationalIngestion(runtime, journal, Map.of());
        }

        FixtureJournal.BatchResult send(FixtureJournal journal, DomesticRoute route, Checkpoint checkpoint,
                DomesticRoute.Extract extract) {
            try (var worker = worker(journal, link(extract))) {
                return worker.domestic(route, checkpoint, extract);
            }
        }

        static String link(DomesticRoute.Extract e) {
            return "<item><link>" + e.document().link() + "</link><title>Invented reference</title></item>";
        }

        DomesticRoute.Extract cpi(String edition, String value, Optional<String> previous) {
            var doc = document(edition, "cpi-january", DomesticDocument.Kind.CPI, Optional.empty(), Optional.empty());
            var version = new OfflineEconomicRelease.Edition(edition, previous.isEmpty()
                    ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION, previous);
            return new DomesticRoute.Extract(doc, new DomesticDocument.Cpi(new MospiCpiOfflineMapper.ExtractedRelease(
                    doc.publication(), new MospiCpiOfflineMapper.ExtractedRow(java.time.YearMonth.of(2025, 1),
                    MospiCpiOfflineMapper.Population.COMBINED, 2024, MospiCpiOfflineMapper.Stage.PROVISIONAL,
                    MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, version, Optional.empty(), Optional.of(
                            new OfflineEconomicRelease.DecimalField(value, Observation.Unit.PERCENT))), Optional.empty())));
        }

        Clock clock() { return f.clock; }

        DomesticRoute interrupted(FixtureDatabase.Session restartDatabase) {
            var input = cpi("interrupted", "4.50", Optional.empty());
            var route = route(input);
            var beforeRestart = new FixtureJournal(restartDatabase, f.clock, boundary -> {
                if (boundary == FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY) throw new InjectedFailure();
            });
            assertTrue(route.open(beforeRestart, start));
            assertThrows(InjectedFailure.class, () -> send(beforeRestart, route, start, input));
            assertEquals(1, beforeRestart.checkpoint(route.policy(), start.partition()).orElseThrow().version());
            return route;
        }

        void recoverAfterRestart(FixtureJournal reopened, DomesticRoute route) {
            var ref = f.ref("cpi:general:all-india:COMBINED:2024:yoy:2025-01", "interrupted");
            f.clock.move(Instant.now());
            var gap = operationalCut(f.advance());
            assertTrue(route.read(reopened, ref, gap).isEmpty());
            assertEquals(1, reopened.checkpoint(route.policy(), start.partition()).orElseThrow().version());
            assertEquals(1, route.recover(reopened));
            assertEquals(0, route.recover(reopened));
            assertTrue(route.read(reopened, ref, gap).isEmpty());
            assertTrue(route.read(reopened, ref, operationalCut(f.advance())).isPresent());
        }

        Observation.RevisionRef reference(DomesticRoute.Extract input) {
            return input.document().extract(base.dataset(), input.body(), "identity-only").getFirst().claim().revision();
        }

        DomesticRoute.Evidence admit(DomesticRoute.Extract input) {
            var route = route(input);
            assertTrue(route.open(f.journal, start));
            assertEquals(FixtureJournal.Progress.ADVANCED, send(f.journal, route, start, input).progress());
            return route.read(f.journal, reference(input), operationalCut(f.advance())).orElseThrow();
        }
    }

    @Test
    void domesticOriginalIssuerAndPibCopyHaveOneEconomicIdentity() throws Exception {
        var r = new DomesticRun("rbi-resolution", DomesticDocument.Channel.RBI, RbiMpcOfflineMapper.SCHEMA);
        var resolution = r.document("v1", "decision-17", DomesticDocument.Kind.MPC_RESOLUTION,
                Optional.empty(), Optional.empty());
        var pct = new OfflineEconomicRelease.DecimalField("6.50", Observation.Unit.PERCENT);
        var input = new DomesticRoute.Extract(resolution, new DomesticDocument.Repo(new RbiMpcOfflineMapper.ExtractedDecision(
                resolution.publication(), new OfflineEconomicRelease.Edition("v1", Observation.Change.ORIGINAL, Optional.empty()),
                RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION, "decision-17", RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO,
                resolution.publication().displayedDate(), Optional.empty(), pct, Optional.of(pct),
                Optional.of(new OfflineEconomicRelease.DecimalField("0", Observation.Unit.BASIS_POINTS)),
                Optional.of("neutral"), Optional.empty(), Optional.empty())));
        var original = r.admit(input);
        assertEquals(3, r.f.countEvidence());
        assertEquals(1, r.calls.get());
        assertEquals(r.f.created, original.fact().temporal().clocks().get(Field.DISCOVERY).bounds().orElseThrow().latest());
        assertEquals(new BigDecimal("6.50"), ((Observation.EconomicValue) original.fact().value().orElseThrow()).value());
        var pib = new DomesticRun("pib-copy", DomesticDocument.Channel.PIB, DomesticDocument.NOTICE_SCHEMA);
        var mirror = pib.document("v1", "decision-17", DomesticDocument.Kind.MPC_RESOLUTION, Optional.empty(), Optional.empty());
        var copy = pib.admit(new DomesticRoute.Extract(mirror, new DomesticDocument.Notice(Observation.Change.ORIGINAL, Optional.empty())));
        assertEquals(DomesticDocument.Effect.COPY_ONLY, copy.effect());
        assertEquals(DomesticRoute.Reconciliation.RELATED_COPY, DomesticRoute.compare(original, copy));
        assertInstanceOf(Observation.PublicationReference.class, copy.fact().value().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> mirror.extract(pib.base.dataset(), input.body(), "wrong"));
    }

    @Test
    void domesticGovernmentAndRegulationRequireExactDiscoveryAndSeparateEffectiveDates() {
        var pib = new DomesticRun("cabinet", DomesticDocument.Channel.PIB, DomesticDocument.NOTICE_SCHEMA);
        var notice = new DomesticDocument.Notice(Observation.Change.ORIGINAL, Optional.empty());
        var cabinet = pib.document("cabinet-1", "cabinet", DomesticDocument.Kind.ANNOUNCEMENT, Optional.empty(), Optional.empty());
        var release = pib.admit(new DomesticRoute.Extract(cabinet, notice));
        assertEquals("GOI.finance", release.document().issuer());
        var r = new DomesticRun("sebi", DomesticDocument.Channel.SEBI, DomesticDocument.NOTICE_SCHEMA);
        var day = r.f.created.atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate().plusDays(1);
        var paper = new DomesticRoute.Extract(r.document("draft", "consultation", DomesticDocument.Kind.CONSULTATION,
                Optional.empty(), Optional.empty()), notice);
        var rule = new DomesticRoute.Extract(r.document("rule", "circular-1", DomesticDocument.Kind.CIRCULAR,
                Optional.of("consultation"), Optional.of(day)), notice);
        var route = r.route(paper, rule);
        assertTrue(route.open(r.f.journal, r.start));
        for (String invalid : List.of("", DomesticRun.link(rule), DomesticRun.link(paper) + "<item><link>broken</link></item>")) {
            try (var worker = r.worker(r.f.journal, invalid)) {
                assertEquals(FixtureJournal.Progress.UNRESOLVED, worker.domestic(route, r.start, paper).progress());
            }
            assertEquals(r.start, r.f.journal.checkpoint(route.policy(), r.start.partition()).orElseThrow());
        }
        assertEquals(FixtureJournal.Progress.ADVANCED, r.send(r.f.journal, route, r.start, paper).progress());
        var next = r.f.journal.checkpoint(route.policy(), r.start.partition()).orElseThrow();
        assertEquals(FixtureJournal.Progress.ADVANCED, r.send(r.f.journal, route, next, rule).progress());
        var at = r.f.advance();
        assertEquals(DomesticDocument.Effect.PROPOSED, route.read(r.f.journal, r.reference(paper), operationalCut(at)).orElseThrow().effect());
        assertEquals(DomesticDocument.Effect.ANNOUNCED, route.read(r.f.journal, r.reference(rule), operationalCut(at)).orElseThrow().effect());
        for (var input : List.of(paper, rule)) {
            var observation = route.read(r.f.journal, r.reference(input), operationalCut(at)).orElseThrow().fact();
            var pointer = new EventEvidence.Pointer(observation.claim().revision(), Category.PUBLICATION, Optional.empty());
            for (var stage : List.of(EventTaxonomy.Stage.PROPOSAL, EventTaxonomy.Stage.NOTIFIED)) {
                var coordinates = new EventModel.Coordinates("SEBI", "IN", "derivatives", EventTaxonomy.Kind.REGULATORY_RULE,
                        input.document().officialReference(), "consultation-and-response", Optional.empty());
                var definition = new EventModel.Definition(coordinates, EventTaxonomy.Field.CIRCULAR, "notice", stage,
                        Optional.empty(), Optional.of("fixture-clause"), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
                var config = new EventModel.Policy("sebi-test", 4, Map.of(pointer.revision(), definition), Map.of(),
                        Set.of(journalEventAuthority(observation, definition)), Set.of(), List.of(), List.of());
                var engine = new EventEngine(eventSettings(), config, List.of(new EventEvidence.Journal(r.f.journal, route.policy())));
                var response = engine.evaluate(eventRequest(r.f, observation, at, List.of(pointer)));
                assertEquals(input == paper ? stage == EventTaxonomy.Stage.PROPOSAL : stage == EventTaxonomy.Stage.NOTIFIED,
                        !response.events().isEmpty());
            }
        }
        var valid = day.atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant();
        assertTrue(route.read(r.f.journal, r.reference(rule),
                new Cut(at, valid, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty())).isEmpty());
        assertEquals(DomesticDocument.Effect.EFFECTIVE_DATE_REACHED, rule.document().effect(day));
        assertEquals(DomesticDocument.Effect.ANNOUNCED, rule.document().effect(day.minusDays(1)));
    }

    @Test
    void domesticCpiVisibilitySurpriseCorrectionWithdrawalAndReopenedHistory() throws Exception {
        var run = new DomesticRun("cpi", DomesticDocument.Channel.MOSPI, MospiCpiOfflineMapper.SCHEMA);
        var f = run.f;
        var survey = new Fixture("invented-consensus", new ProviderId(Family.SYNTHETIC, "survey"));
        var forecast = changeValue(survey.original("expectation"), "4.80");
        assertEquals(QUALIFIED, survey.journal.append(survey.policy(), forecast).outcome());
        f.clock.move(survey.created.plusSeconds(20));
        var first = run.cpi("initial", "5.00", Optional.empty());
        var initial = run.reference(first);
        var route = run.route(first);
        assertTrue(route.open(f.journal, run.start));
        var batch = run.send(f.journal, route, run.start, first);
        assertEquals(FixtureJournal.Progress.ADVANCED, batch.progress());
        assertEquals(FixtureJournal.Progress.STALE_WRITER, run.send(f.journal, route, run.start, first).progress());
        var at = f.advance();
        survey.clock.move(at);
        var original = route.read(f.journal, initial, operationalCut(at)).orElseThrow();
        var clock = first.document().publication().qualified().orElseThrow();
        assertTrue(route.read(f.journal, initial, operationalCut(clock.minusNanos(1))).isEmpty());
        var boundary = clock.isAfter(original.visibleAt()) ? clock : original.visibleAt();
        assertTrue(route.read(f.journal, initial, operationalCut(boundary.minusNanos(1))).isEmpty());
        assertTrue(route.read(f.journal, initial, operationalCut(boundary)).isEmpty());
        assertFalse(original.fact().temporal().clocks().containsKey(Field.DISCOVERY));
        assertTrue(route.read(f.journal, initial, operationalCut(boundary.plusNanos(1))).isPresent());
        assertTrue(f.journal.asOf(run.base, f.query(original.fact(), at)).observation().isEmpty());
        assertTrue(f.journal.outbox().prepare(route.policy(), f.query(original.fact(), at), UUID.randomUUID()).isEmpty());
        var period = LocalDate.of(2025, 1, 1);
        var series = ((Observation.EconomicValue) original.fact().value().orElseThrow()).series();
        var coords = new EventModel.Coordinates("MOSPI", "IN", "headline", EventTaxonomy.Kind.CPI_RELEASE,
                "cpi-january", "headline", Optional.of(period));
        var definition = new EventModel.Definition(coords, EventTaxonomy.Field.INFLATION, "headline-yoy",
                EventTaxonomy.Stage.PROVISIONAL, Optional.of(new EventModel.Measurement(series, Optional.of(period),
                "all-india", "as-published", Optional.of(2024), Observation.Unit.PERCENT)), Optional.empty(),
                EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
        var key = new ReleaseSeries.Key(coords, period, new ReleaseSeries.Definition(series, definition.field(),
                definition.component(), "headline-cpi-yoy", "all-india", "combined", Optional.empty(),
                ReleaseSeries.Unit.PERCENT_LEVEL, Optional.of(2024), ReleaseSeries.Adjustment.UNADJUSTED,
                ReleaseSeries.Frequency.MONTHLY, "as-published", "fixture-cpi-method"));
        var expectation = new SurpriseModel.Expectation(eventPointer(forecast),
                new SurpriseModel.Target(key, EventTaxonomy.Stage.PROVISIONAL, Optional.empty()),
                "invented-series", ReleaseSeries.Unit.PERCENT_LEVEL, SurpriseModel.ExpectationKind.INDIVIDUAL,
                "independent-survey", Optional.empty(), SurpriseModel.Acquisition.CONTEMPORANEOUS_FIXTURE);
        var request = journalSurpriseRequest(key, f, original.fact(), at, Optional.empty());
        var actualOnly = journalSurpriseEngine(f.journal, route.policy(), survey.policy(), key,
                List.of(original.fact()), List.of(), definition).evaluate(request);
        assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, actualOnly.outcome());
        assertTrue(actualOnly.initialSurprise().value().isEmpty());
        var surprise = journalSurpriseEngine(f.journal, route.policy(), survey.policy(), key,
                List.of(original.fact()), List.of(expectation), definition).evaluate(request);
        assertEquals(SurpriseModel.Case.A_MATCHED, surprise.outcome(), surprise.initialSurprise().reason().name());
        assertEquals(new BigDecimal("0.20"), surprise.initialSurprise().value().orElseThrow().difference().value());

        f.advance();
        var revision = run.cpi("corrected", "5.30", Optional.of("initial"));
        var second = run.route(first, revision);
        var next = f.journal.checkpoint(second.policy(), run.start.partition()).orElseThrow();
        assertEquals(CORRECTION, run.send(f.journal, second, next, revision).dispositions().getFirst().outcome());
        var revisedAt = f.advance();
        var corrected = second.read(f.journal, initial, operationalCut(revisedAt)).orElseThrow();
        assertEquals(new BigDecimal("5.30"), ((Observation.EconomicValue) corrected.fact().value().orElseThrow()).value());
        f.advance();
        var retract = new DomesticRoute.Extract(run.document("withdrawn", "errata", DomesticDocument.Kind.WITHDRAWAL,
                Optional.of("cpi-january"), Optional.empty()), new DomesticDocument.Retract(run.reference(revision)));
        var all = run.route(first, revision, retract);
        var last = f.journal.checkpoint(all.policy(), run.start.partition()).orElseThrow();
        assertEquals(FixtureJournal.Outcome.WITHDRAWAL, run.send(f.journal, all, last, retract).dispositions().getFirst().outcome());
        var reopened = new FixtureJournal(FixtureDatabase.activate(configuration), f.clock);
        assertTrue(all.read(reopened, initial, operationalCut(f.advance())).isEmpty());
        assertEquals(original, all.read(reopened, initial, operationalCut(at)).orElseThrow());
        assertEquals(corrected, all.read(reopened, initial, operationalCut(revisedAt)).orElseThrow());
        assertEquals(surprise, journalSurpriseEngine(reopened, all.policy(), survey.policy(), key,
                List.of(original.fact()), List.of(expectation), definition).evaluate(request));
        assertEquals(3, f.countEvidence());
        assertEquals(0, run.calls.get());
        run.current.set(false);
        assertTrue(all.read(reopened, initial, operationalCut(at)).isEmpty());
        assertTrue(reopened.checkpoint(all.policy(), run.start.partition()).isEmpty());
        reviewExpire("evidence", f.dataset.name(), "0");
        assertTrue(f.journal.purgeExpired(256) > 0);
        assertEquals(0, f.countEvidence());
    }

    @Test
    void domesticGdpAtomicDocumentAndInterruptedRecovery() throws Exception {
        var r = new DomesticRun("gdp", DomesticDocument.Channel.MOSPI, MospiGdpOfflineMapper.SCHEMA);
        var doc = r.document("stmt-1", "quarter2", DomesticDocument.Kind.NATIONAL_ACCOUNTS, Optional.empty(), Optional.empty());
        var fields = new MospiGdpOfflineMapper.ExtractedRow(new MospiGdpOfflineMapper.Period(2025, MospiGdpOfflineMapper.Span.Q2),
                MospiGdpOfflineMapper.Aggregate.GDP, MospiGdpOfflineMapper.Prices.CONSTANT, 2022,
                MospiGdpOfflineMapper.Vintage.QUARTERLY, new OfflineEconomicRelease.Edition("QUARTERLY:v1",
                Observation.Change.ORIGINAL, Optional.empty()), Optional.of(new OfflineEconomicRelease.DecimalField("100.25",
                Observation.Unit.INR_CRORE)), Optional.of(new OfflineEconomicRelease.DecimalField("6.8", Observation.Unit.PERCENT)));
        var input = new DomesticRoute.Extract(doc, new DomesticDocument.Accounts(
                new MospiGdpOfflineMapper.ExtractedRelease(doc.publication(), List.of(fields))));
        var route = r.route(input);
        var f = r.f;
        assertTrue(route.open(f.journal, r.start));
        for (var fault : List.of(FixtureJournal.Boundary.AFTER_JOURNAL, FixtureJournal.Boundary.BEFORE_CHECKPOINT)) {
            assertThrows(InjectedFailure.class, () -> r.send(f.withFault(fault), route, r.start, input));
            assertEquals(0, f.countEvidence());
            assertEquals(r.start, f.journal.checkpoint(route.policy(), r.start.partition()).orElseThrow());
        }
        var revoking = new FixtureJournal(session, f.clock, boundary -> {
            if (boundary == FixtureJournal.Boundary.BEFORE_CHECKPOINT) r.current.set(false);
        });
        assertEquals(FixtureJournal.Progress.UNAUTHORIZED, r.send(revoking, route, r.start, input).progress());
        assertEquals(0, f.countEvidence());
        r.current.set(true);
        assertThrows(InjectedFailure.class, () -> r.send(f.withFault(FixtureJournal.Boundary.AFTER_COMMIT_BEFORE_VISIBILITY),
                route, r.start, input));
        var restarted = new FixtureJournal(FixtureDatabase.activate(configuration), f.clock);
        assertEquals(2, f.countEvidence());
        var subject = r.reference(input);
        assertTrue(route.read(restarted, subject, operationalCut(f.advance())).isEmpty());
        assertEquals(0, restarted.recoverVisibility(r.base));
        assertEquals(2, route.recover(restarted));
        assertEquals(FixtureJournal.Progress.STALE_WRITER, r.send(restarted, route, r.start, input).progress());
        assertEquals(1, restarted.checkpoint(route.policy(), r.start.partition()).orElseThrow().version());
        var fact = route.read(restarted, subject, operationalCut(f.advance())).orElseThrow().fact();
        assertEquals(new BigDecimal("100.25"), ((Observation.EconomicValue) fact.value().orElseThrow()).value());
        f.clock.move(f.created.plusSeconds(3500));
        assertTrue(route.read(restarted, subject, operationalCut(f.created.plusSeconds(10))).isEmpty());
    }

    @Test
    void domesticConcurrentRecheckMissingParentAndConflictCannotSkipDocuments() throws Exception {
        var r = new DomesticRun("competing", DomesticDocument.Channel.MOSPI, MospiCpiOfflineMapper.SCHEMA);
        var f = r.f;
        var early = r.cpi("too-early", "5.4", Optional.of("first"));
        f.advance();
        var first = r.cpi("first", "5.0", Optional.empty());
        f.advance();
        var late = r.cpi("later", "5.4", Optional.of("first"));
        var route = r.route(early, first, late);
        assertTrue(route.open(f.journal, r.start));
        assertEquals(FixtureJournal.Progress.UNAUTHORIZED, r.send(f.journal, route, r.start, late).progress());
        assertEquals(0, f.countEvidence());
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> r.send(f.journal, route, r.start, first).progress());
            var right = executor.submit(() -> r.send(f.journal, route, r.start, first).progress());
            assertEquals(Set.of(FixtureJournal.Progress.ADVANCED, FixtureJournal.Progress.STALE_WRITER),
                    Set.of(left.get(10, TimeUnit.SECONDS), right.get(10, TimeUnit.SECONDS)));
        }
        var next = f.journal.checkpoint(route.policy(), r.start.partition()).orElseThrow();
        assertEquals(FixtureJournal.Progress.UNAUTHORIZED, r.send(f.journal, route, next, early).progress());
        assertEquals(1, f.countEvidence());
        var repeated = f.checkpoint("second-listing", new Opaque("start"));
        assertTrue(route.open(f.journal, repeated));
        assertEquals(DUPLICATE, r.send(f.journal, route, repeated, first).dispositions().getFirst().outcome());
        assertEquals(1, f.countEvidence());
        var before = operationalCut(f.advance());
        var ref = r.reference(first);
        var persisted = route.read(f.journal, ref, before).orElseThrow();
        f.advance();
        var conflicting = r.cpi("first", "4.8", Optional.empty());
        var changed = r.route(conflicting);
        // A different extract was never approved by this manifest.
        assertEquals(FixtureJournal.Progress.UNAUTHORIZED, r.send(f.journal, route, next, conflicting).progress());
        var other = f.checkpoint("other-listing", new Opaque("start"));
        assertTrue(changed.open(f.journal, other));
        var result = r.send(f.journal, changed, other, conflicting);
        assertEquals(FixtureJournal.Progress.UNRESOLVED, result.progress());
        assertEquals(FixtureJournal.Outcome.CONFLICT, result.dispositions().getFirst().outcome());
        assertEquals(other, f.journal.checkpoint(changed.policy(), other.partition()).orElseThrow());
        assertEquals(persisted, route.read(f.journal, ref, before).orElseThrow());
        assertTrue(route.read(f.journal, ref, operationalCut(f.advance())).isEmpty());
        assertEquals(2, f.countEvidence());
    }

    private static final class Fixture {
        private final DatasetId dataset;
        private final MutableClock clock = new MutableClock(Instant.now());
        private final Instant created = clock.instant();
        private final FixtureJournal journal = new FixtureJournal(session, clock);

        Fixture(String id) { this(id, PROVIDER); }

        Fixture(String id, ProviderId provider) { dataset = new DatasetId(provider, id); }

        FixtureJournal withFault(FixtureJournal.Boundary target) {
            return new FixtureJournal(session, clock, actual -> { if (actual == target) throw new InjectedFailure(); });
        }

        long countEvidence() throws SQLException {
            return scalar("SELECT count(*) FROM gmie_fixture.evidence WHERE dataset='" + dataset.name() + "'");
        }

        long countOutputs() throws SQLException {
            return scalar("SELECT count(*) FROM gmie_fixture.eligible_output q JOIN gmie_fixture.evidence e USING(evidence_id) "
                    + "WHERE e.dataset='" + dataset.name() + "'");
        }

        Instant advance() { clock.move(clock.instant().plusSeconds(3)); return clock.instant(); }

        Checkpoint checkpoint(String partition, Cursor cursor) {
            return new Checkpoint(partition, UUID.randomUUID(), 0, cursor);
        }

        Policy policy() { return policy(clock, null); }
        Policy policy(Operation excluded) { return policy(clock, excluded); }

        Policy policy(Clock authClock, Operation excluded) {
            return policy(authClock, excluded, Category.ECONOMIC);
        }

        Policy policy(Clock authClock, Operation excluded, Category category) {
            return policy(authClock, excluded, category, null);
        }

        Policy policy(Clock authClock, Operation excluded, Category category, Observation.Role excludedRole) {
            var grants = new ArrayList<Entitlement.Grant>();
            for (var entitlement : List.of(Map.entry(Operation.AUTO_ACQUIRE, Destination.IN_MEMORY),
                    Map.entry(Operation.FINGERPRINT, Destination.IN_MEMORY), Map.entry(Operation.RESEARCH, Destination.IN_MEMORY),
                    Map.entry(Operation.DERIVE, Destination.IN_MEMORY), Map.entry(Operation.NORMALIZED_RETENTION, Destination.FIXTURE_STORAGE),
                    Map.entry(Operation.HISTORICAL_RETENTION, Destination.FIXTURE_STORAGE),
                    Map.entry(Operation.RESEARCH, Destination.FIXTURE_STORAGE),
                    Map.entry(Operation.INTERNAL_PUBLISH, Destination.FIXTURE_STORAGE))) {
                if (entitlement.getKey() == excluded) {
                    continue;
                }
                var scope = new Entitlement.Scope(dataset, Route.IN_MEMORY, category.name(),
                        Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, entitlement.getValue(),
                        entitlement.getKey(), "invented-grant");
                boolean retention = entitlement.getKey().boundary() == Entitlement.Boundary.OBSERVATION_RETENTION;
                grants.add(new Entitlement.Grant("fixture-" + entitlement.getKey() + "-" + entitlement.getValue(), 1,
                        scope, retention ? Entitlement.Effect.CONDITIONAL : Entitlement.Effect.ALLOW,
                        created.minusSeconds(600), created.minusSeconds(600), created.plus(Duration.ofHours(1)), TRUST,
                        retention ? List.of(new Entitlement.MaximumRetention(RETENTION)) : List.of()));
            }
            if (category == Category.MARKET && dataset.name().endsWith("-v2")) {
                for (var operation : List.of(Operation.RESEARCH, Operation.DERIVE)) {
                    if (operation == excluded) continue;
                    var base = new Entitlement.Scope(dataset, Route.IN_MEMORY, category.name(),
                            Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY,
                            operation, "invented-grant");
                    for (var role : List.of(Observation.Role.CURRENT_MARKET, Observation.Role.OVERNIGHT,
                            Observation.Role.LAST_VERIFIED_CLOSE, Observation.Role.HISTORICAL_RESEARCH)) {
                        if (role == excludedRole) continue;
                        grants.add(new Entitlement.Grant("fixture-role-" + role.name() + "-" + operation.name(), 1,
                                MarketContext.scope(base, role), Entitlement.Effect.ALLOW, created.minusSeconds(600),
                                created.minusSeconds(600), created.plus(Duration.ofHours(1)), TRUST, List.of()));
                    }
                }
            }
            var definition = new Dataset(dataset, Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                    Set.of(category), Qualification.QUALIFIED, "invented-schema-v1", "invented-grant");
            return new Policy(definition, category, new Entitlement(authClock, Set.of(TRUST), grants),
                    Map.of(Observation.Role.MACRO_BACKGROUND, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
        }

        Observation.RevisionRef ref(String subject, String edition) {
            return new Observation.RevisionRef(new ObservationIdentity.Scope(dataset, ObservationIdentity.Namespace.SYNTHETIC),
                    subject, edition);
        }

        Observation original(String subject) {
            var value = new Observation.EconomicValue("invented-series", LocalDate.of(2025, 1, 1),
                    new BigDecimal("198724.123456789012300000"), Observation.Unit.PERCENT);
            return new Observation(new Observation.Claim(ref(subject, "original"), Observation.Change.ORIGINAL,
                    Optional.empty(), "invented"), Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND, Optional.of(value),
                    clocks(), Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("invented-document"),
                    "invented-schema-v1", "invented-qualification", Optional.of("invented-transform-v1"))),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        }

        Observation revision(Observation original, String edition, Observation.Change change, Observation.RevisionRef parent) {
            return new Observation(new Observation.Claim(ref(original.claim().revision().sourceObservation(), edition),
                    change, Optional.of(parent), "invented-revision"), original.category(), original.role(),
                    change == Observation.Change.WITHDRAWAL ? Optional.empty() : original.value(), clocks(),
                    original.provenance(), original.quality(), original.coverage());
        }

        Observation withPosition(Observation observation, long offset) {
            var temporal = observation.temporal();
            var fields = new EnumMap<Field, Stamp>(Field.class);
            fields.putAll(temporal.clocks());
            var time = fields.get(Field.AVAILABILITY).bounds().orElseThrow().latest();
            fields.put(Field.AVAILABILITY, Stamp.exact(time, Origin.SYNTHETIC, "ordered-invented",
                    Optional.of(new Position("synthetic-order", offset))));
            return new Observation(observation.claim(), observation.category(), observation.role(), observation.value(),
                    new TemporalEvidence(fields, temporal.valid(), temporal.effective()), observation.provenance(),
                    observation.quality(), observation.coverage());
        }

        private TemporalEvidence clocks() {
            var at = clock.instant().minusSeconds(1);
            var map = new EnumMap<Field, Stamp>(Field.class);
            for (var field : List.of(Field.AVAILABILITY, Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN,
                    Field.QUALIFICATION, Field.SOURCE_PUBLICATION, Field.SOURCE_REVISION)) {
                map.put(field, Stamp.exact(at, Origin.SYNTHETIC, "invented-clock"));
            }
            return new TemporalEvidence(map, Optional.empty(), Optional.empty());
        }

        AsOf query(Observation original, Instant at) {
            return new AsOf(original.claim().revision().logicalId(), new Cut(at, at, Mode.SYNTHETIC,
                    Use.KNOWN_CONTEXT, Optional.empty()));
        }
    }
}

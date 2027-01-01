package com.zerored.gmie.acquisition;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.storage.OperationalRepository.Edition;
import com.zerored.gmie.storage.OperationalRepository.Environment;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.postgresql.ds.PGSimpleDataSource;

@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
class OperationalQuotePostgresTest {
    private static final String KEY = "GLOBAL_INDEX|Invented 50";
    private static final Duration LEASE = Duration.ofSeconds(20);
    private static final Duration GAP = Duration.ofSeconds(1);
    private static final Duration WIRE = Duration.ofSeconds(2);
    private static final String FIXTURE_VALUE = "invented-offline-credential";
    private static UUID marker;
    private static int operationalPort;
    private static ReviewQuote migratedV1;

    @BeforeAll
    static void migrate() throws Exception {
        marker = UUID.fromString(System.getenv("GMIE_OPS_IT_MARKER"));
        operationalPort = Integer.parseInt(System.getenv("GMIE_OPS_IT_PORT"));
        org.flywaydb.core.Flyway.configure().dataSource(db("migrator")).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .target("1").load().migrate();
        UUID legacy = route(UUID.randomUUID(), "legacy-quote");
        approve(legacy, false);
        var store = open();
        var lease = store.acquire(legacy, UUID.randomUUID(), LEASE).orElseThrow();
        var id = UUID.randomUUID();
        try (var connection = db("runtime").getConnection(); var statement = connection.prepareStatement(
                "SELECT gmie_operational.reserve(?,?,?,?,?,?)")) {
            statement.setObject(1, legacy);
            statement.setObject(2, lease.owner());
            statement.setLong(3, lease.fence());
            statement.setObject(4, id);
            statement.setInt(5, 1000);
            statement.setInt(6, 2000);
            try (var row = statement.executeQuery()) {
                assertTrue(row.next());
                assertEquals("edition-1", row.getString(1));
            }
        }
        var dispatch = new OperationalRepository.Dispatch(lease, id, "edition-1");
        assertEquals(Admission.STORED, store.append(store.route(legacy).orElseThrow(), dispatch,
                edition(Instant.now().minusSeconds(2), "original", null, Observation.Change.ORIGINAL, "106")));
        assertEquals(1, store.recoverVisibility(legacy, 16));
        assertTrue(store.progress(legacy).isPresent(), "Populated V1 checkpoint required");
        migratedV1 = new ReviewQuote(legacy, "", Instant.now());
        org.flywaydb.core.Flyway.configure().dataSource(db("migrator")).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .target("5").load().migrate();
        assertTrue(open().asOf(legacy,migratedV1.decision()).isPresent(), "Retained evidence must populate the reviewed schema");
        OperationalRepository.migrate(db("migrator"), marker, Environment.VERIFICATION);
    }

    @Test
    void operationalV1UpgradeKeepsQualifiedEvidenceAndRetiresUnscopedProgress() {
        var view = open().asOf(migratedV1.route(), migratedV1.decision()).orElseThrow();
        assertEquals(0, view.amount().orElseThrow().compareTo(new BigDecimal("106")));
        assertTrue(open().progress(migratedV1.route()).isEmpty());
    }

    @Test
    void allAssignedRoutesMustHaveCurrentCoverage() throws Exception {
        UUID account = UUID.randomUUID();
        UUID first = route(account, "first-required"), second = route(account, "second-required","GLOBAL_INDEX|Invented second");
        approve(first);
        approve(second);
        var settings = new OperationalQuoteWorker.Settings(List.of(first, second), Optional.of(account), GAP,
                Duration.ofMillis(400), WIRE, LEASE, new com.zerored.gmie.evidence.Eligibility.RolePolicy(
                        Duration.ZERO, Optional.of(Duration.ofMinutes(1))));
        try (var worker = OperationalQuoteWorker.offline(open(),settings, ignored -> Optional.of(FIXTURE_VALUE),Clock.systemUTC(),
                (request, timeout, bound, credential) -> quote(Instant.now().minusSeconds(1),"103",request.keys().getFirst()))) {
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
            assertFalse(worker.hasCurrentCoverage(), "One of two assigned routes has not been polled");
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
            assertTrue(worker.hasCurrentCoverage());
            admin("UPDATE usage_permission SET revoked_at=clock_timestamp() WHERE route_id='"+first+"'");
            assertFalse(worker.hasCurrentCoverage());
        }
    }

    @Test
    void reviewedScheduledRoutesSharingAnAccountMustBothProgress() throws Exception {
        UUID account = UUID.randomUUID();
        UUID first = route(account, "first-global-quotes");
        UUID second = route(account, "second-global-quotes", "GLOBAL_INDEX|Invented second");
        approve(first);
        approve(second);
        admin("UPDATE account_budget SET per_second=1 WHERE account_id='" + account + "'");
        var firstPoll = new CountDownLatch(2);
        var secondPoll = new CountDownLatch(2);
        var competingRequests = new AtomicInteger();
        var freshness = new com.zerored.gmie.evidence.Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(1)));
        var settings = new OperationalQuoteWorker.Settings(List.of(first, second), Optional.of(account), GAP,
                Duration.ofMillis(400), WIRE, LEASE, freshness);
        try (var coordinator = OperationalQuoteWorker.offline(open(), settings, ignored -> Optional.of(FIXTURE_VALUE), Clock.systemUTC(),
                (request, timeout, bound, credential) -> {
                    var instrument = request.keys().getFirst();
                    if (instrument.equals(KEY)) firstPoll.countDown();
                    else secondPoll.countDown();
                    return quote(Instant.now().minusSeconds(1), "103", instrument);
                });
             var peer = worker(second, ignored -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) -> {
                 competingRequests.incrementAndGet();
                 return quote(Instant.now().minusSeconds(1), "104", request.keys().getFirst());
             })) {
            coordinator.start();
            long wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (firstPoll.getCount() == 2 && System.nanoTime() < wait) Thread.sleep(40);
            assertTrue(firstPoll.getCount() < 2, "The first route must establish account ownership");
            peer.start();
            assertTrue(firstPoll.await(12, TimeUnit.SECONDS), "First route failed to progress");
            assertTrue(secondPoll.await(12, TimeUnit.SECONDS), "Second route failed to progress");
            assertEquals(0, competingRequests.get());
            assertEquals(OperationalQuoteWorker.Result.BUSY, peer.state());
        }
        assertTrue(open().progress(first).isPresent());
        assertTrue(open().progress(second).isPresent());
        admin("UPDATE lease SET expires_at=clock_timestamp()-interval '1 second' WHERE account_id='" + account + "'");
        try (var next = worker(second, ignored -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) -> {
            competingRequests.incrementAndGet();
            return quote(Instant.now().minusSeconds(1), "105", request.keys().getFirst());
        })) {
            long wait = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            while (competingRequests.get() == 0 && System.nanoTime() < wait) {
                next.poll();
                Thread.sleep(100);
            }
            assertEquals(1, competingRequests.get(), "A new runtime must take over the expired lease");
        }
    }

    @Test
    void reviewedProgressCannotOutliveItsEvidenceOrPurge() throws Exception {
        UUID route = approvedRoute();
        var store = open();
        try (var running = worker(route, ignored -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) ->
                quote(Instant.now().minusSeconds(1), "103"))) {
            assertEquals(OperationalQuoteWorker.Result.STORED, running.poll());
        }
        assertTrue(store.progress(route).isPresent());
        admin("UPDATE usage_permission SET retention_seconds=1 WHERE route_id='" + route + "'");
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (store.asOf(route, Instant.now()).isPresent() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertTrue(store.asOf(route, Instant.now()).isEmpty());
        var beforePurge = store.progress(route);
        assertEquals(1, OperationalRepository.purge(db("janitor"), marker, Environment.VERIFICATION, route, 16));
        var afterPurge = open().progress(route);
        assertAll(() -> assertTrue(beforePurge.isEmpty(), () -> "Expired checkpoint was disclosed " + beforePurge),
                () -> assertTrue(afterPurge.isEmpty(), () -> "Purged checkpoint was disclosed " + afterPurge));
    }

    @Test
    void independentRouteGatesAndSecureCredentialEditionsFailClosed() throws Exception {
        UUID route = route(UUID.randomUUID(), "global-quote-v3");
        var reads = new AtomicInteger();
        var requests = new AtomicInteger();
        try (var worker = worker(route, edition -> {
            reads.incrementAndGet();
            return Optional.of("invalid newline\nvalue");
        }, (request, timeout, bound, credential) -> {
            requests.incrementAndGet();
            throw new AssertionError("Unqualified credentials reached transport");
        })) {
            assertEquals(OperationalQuoteWorker.Result.DISABLED, worker.poll());
            assertEquals(0, reads.get());
            approve(route);
            assertEquals(OperationalQuoteWorker.Result.SECRET_UNAVAILABLE, worker.poll());
            assertEquals(1, reads.get());
            assertEquals(0, requests.get());
            admin("UPDATE usage_permission SET process=false WHERE route_id='" + route + "'");
            assertEquals(OperationalQuoteWorker.Result.DISABLED, worker.poll());
            assertEquals(1, reads.get());
        }
        assertTrue(MountedQuoteCredential.token((FIXTURE_VALUE + "\r\n").getBytes(StandardCharsets.US_ASCII)).isPresent());
        assertTrue(MountedQuoteCredential.token(new byte[4100]).isEmpty());
        assertTrue(MountedQuoteCredential.token(new byte[]{(byte) 255}).isEmpty());
        assertTrue(MountedQuoteCredential.token("two secrets".getBytes(StandardCharsets.US_ASCII)).isEmpty());
        assertThrows(OperationalRepository.Unavailable.class, () ->
                OperationalRepository.open(db("runtime"), marker, Environment.PRODUCTION));
        try (var connection = db("runtime").getConnection(); var statement = connection.createStatement()) {
            var rejected = assertThrows(SQLException.class, () -> statement.executeQuery("SELECT * FROM gmie_operational.evidence"));
            assertEquals("42501", rejected.getSQLState());
            rejected = assertThrows(SQLException.class, () -> statement.executeUpdate("UPDATE gmie_operational.usage_permission SET acquire=true"));
            assertEquals("42501", rejected.getSQLState());
        }
    }

    @Test
    void pendingNewSampleCannotChangeAnAlreadyWitnessedAsOfResult() throws Exception {
        var route = approvedRoute();
        var store = open();
        var binding = store.route(route).orElseThrow();
        var lease = store.acquire(route, UUID.randomUUID(), LEASE).orElseThrow();
        var source = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MILLIS);
        var dispatch = store.reserve(lease,GAP,WIRE).orElseThrow();
        assertEquals(Admission.STORED, store.append(binding,dispatch,edition(source,"original",null,Observation.Change.ORIGINAL,"100")));
        assertEquals(1,store.recoverVisibility(route,16));
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + dispatch.attempt() + "'");
        var prior = store.asOf(route,Instant.now()).orElseThrow();
        var next = store.reserve(lease,GAP,WIRE).orElseThrow();
        assertEquals(Admission.STORED,store.append(binding,next,edition(source.plusSeconds(1),"original",null,Observation.Change.ORIGINAL,"101")));
        var cut = Instant.now();
        var during = store.asOf(route,cut);
        assertEquals(1,store.recoverVisibility(route,16));
        assertEquals(prior.revisionId(),open().asOf(route,cut).orElseThrow().revisionId());
        assertEquals(source.plusSeconds(1),store.asOf(route,Instant.now()).orElseThrow().source());
        assertEquals(Optional.of(prior),during,"A pending new source timestamp must not rewrite an earlier snapshot");
    }

    @Test
    void injectedFullQuotePersistsOnceAndRecoversExactAsOfEvidence() throws Exception {
        UUID route = approvedRoute();
        var source = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MILLIS);
        var requests = new AtomicInteger();
        try (var worker = worker(route, edition -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) -> {
            assertEquals(List.of(KEY), request.keys());
            assertEquals("api.upstox.com", request.uri().getHost());
            assertEquals("/v3/market-quote/quotes", request.uri().getPath());
            assertTrue(credential.isPresent());
            requests.incrementAndGet();
            return quote(source, "104.125");
        })) {
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
            assertEquals(OperationalQuoteWorker.Result.THROTTLED, worker.poll());
            admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE route_id='" + route + "'");
            assertEquals(OperationalQuoteWorker.Result.DUPLICATE, worker.poll());
        }
        var reopened = open();
        var restored = reopened.asOf(route, Instant.now().minusMillis(2)).orElseThrow();
        assertEquals(0, restored.amount().orElseThrow().compareTo(new BigDecimal("104.125")));
        assertEquals(source, restored.source());
        assertTrue(restored.generated().isBefore(restored.received()));
        assertFalse(restored.committed().isBefore(restored.received()));
        assertFalse(restored.visible().isBefore(restored.committed()));
        assertTrue(reopened.asOf(route, restored.visible()).isEmpty());
        assertEquals(1, reopened.progress(route).orElseThrow().editions());
        assertEquals(2, requests.get());
    }

    @Test
    void activeOwnerAndRollingAccountBudgetAreSharedAcrossRoutesAndFenced() throws Exception {
        var account = UUID.randomUUID();
        UUID first = route(account, "global-quote-first"), second = route(account, "global-quote-second");
        approve(first);
        approve(second);
        admin("UPDATE account_budget SET per_minute=1 WHERE account_id='" + account + "'");
        var original = open();
        var peer = open();
        var owner = UUID.randomUUID();
        var other = UUID.randomUUID();
        var lease = original.acquire(first, owner, LEASE).orElseThrow();
        assertTrue(peer.acquire(second, other, LEASE).isEmpty());
        var dispatch = original.reserve(lease, GAP, WIRE).orElseThrow();
        var secondLease = original.acquire(second, owner, LEASE).orElseThrow();
        assertEquals(lease.fence(), secondLease.fence());
        assertTrue(peer.reserve(secondLease, GAP, WIRE).isEmpty());
        admin("UPDATE lease SET expires_at=clock_timestamp()-interval '1 second' WHERE account_id='" + account + "'");
        var afterLoss = peer.acquire(second, other, LEASE).orElseThrow();
        assertTrue(afterLoss.fence() > lease.fence());
        assertFalse(original.dispatchAllowed(dispatch));
        assertTrue(original.reserve(lease, GAP, WIRE).isEmpty());
        assertTrue(peer.reserve(afterLoss, GAP, WIRE).isEmpty());
        original.throttle(dispatch, Duration.ofMinutes(5));
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '61 seconds' WHERE route_id='" + first + "'");
        var next = peer.reserve(afterLoss, GAP, WIRE).orElseThrow();
        peer.throttle(next, Duration.ofMinutes(5));
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '61 seconds' WHERE route_id='" + second + "'");
        assertTrue(open().reserve(afterLoss, GAP, WIRE).isEmpty());
    }

    @Test
    void unauthorizedProviderEditionIsPausedUntilRotationAndRevocationRemainsEffective() throws Exception {
        UUID route = approvedRoute();
        var calls = new AtomicInteger();
        OperationalQuoteWorker.OfflineTransport transport = (request, timeout, bound, credential) -> {
            calls.incrementAndGet();
            return new ProviderAcquisition.WireResponse(401, "application/json", Optional.empty(), new byte[0]);
        };
        try (var running = worker(route, edition -> Optional.of(FIXTURE_VALUE), transport)) {
            assertEquals(OperationalQuoteWorker.Result.AUTHENTICATION_FAILED, running.poll());
        }
        var reopened = open();
        assertTrue(reopened.route(route).isEmpty());
        admin("""
                UPDATE credential SET edition='edition-2',ends_at=clock_timestamp()+interval '1 hour' WHERE route_id='%s';
                UPDATE lease SET expires_at=clock_timestamp()-interval '1 second'
                 WHERE account_id=(SELECT account_id FROM route WHERE id='%s');
                UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE route_id='%s';
                """.formatted(route, route, route));
        try (var running = worker(route, edition -> {
            assertEquals("edition-2", edition);
            return Optional.of(FIXTURE_VALUE);
        }, transport)) {
            assertEquals(OperationalQuoteWorker.Result.AUTHENTICATION_FAILED, running.poll());
            assertEquals(2, calls.get());
            admin("UPDATE credential SET edition='edition-3', revoked_at=clock_timestamp() WHERE route_id='" + route + "'");
            assertEquals(OperationalQuoteWorker.Result.DISABLED, running.poll());
        }
        assertEquals(2, calls.get());
    }

    @Test
    void independentlyAttestedCorrectionAndWithdrawalRetainTheirOwnCutoffsAndReplayFloor() throws Exception {
        UUID route = approvedRoute();
        var store = open();
        var binding = store.route(route).orElseThrow();
        var lease = store.acquire(route, UUID.randomUUID(), LEASE).orElseThrow();
        var source = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MILLIS);
        var first = store.reserve(lease, GAP, WIRE).orElseThrow();
        var original = edition(source, "original", null, Observation.Change.ORIGINAL, "100");
        assertEquals(Admission.STORED, store.append(binding, first, original));
        var unwitnessed = Instant.now();
        assertTrue(store.asOf(route, unwitnessed).isEmpty());
        Instant beforeWitnessCommit;
        try (var held = db("runtime").getConnection()) {
            held.setAutoCommit(false);
            try (var witness = held.prepareStatement("SELECT gmie_operational.witness_visible(?,?)")) {
                witness.setObject(1, route);
                witness.setInt(2, 16);
                try (var row = witness.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals(1, row.getInt(1));
                }
            }
            beforeWitnessCommit = Instant.now();
            assertTrue(open().asOf(route, beforeWitnessCommit).isEmpty());
            held.commit();
        }
        var prior = Instant.now();
        assertEquals("original", store.asOf(route, prior).orElseThrow().edition());
        assertTrue(open().asOf(route, beforeWitnessCommit).isEmpty());
        assertTrue(store.asOf(route, unwitnessed).isEmpty());
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + first.attempt() + "'");
        var correction = store.reserve(lease, GAP, WIRE).orElseThrow();
        var updated = edition(source, "corrected", "original", Observation.Change.CORRECTION, "102");
        assertEquals(Admission.DENIED, store.append(binding, correction, updated));
        approveRevision(route, updated);
        assertEquals(Admission.STORED, store.append(binding, correction, updated));
        var pendingAmendment = Instant.now();
        assertTrue(store.asOf(route,pendingAmendment).isEmpty());
        assertEquals(1, store.recoverVisibility(route, 16));
        assertTrue(open().asOf(route,pendingAmendment).isEmpty());
        assertEquals("original",open().asOf(route,prior).orElseThrow().edition());
        var revised = Instant.now();
        assertEquals("corrected", open().asOf(route, revised).orElseThrow().edition());
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + correction.attempt() + "'");
        var withdrawal = store.reserve(lease, GAP, WIRE).orElseThrow();
        var withdrawn = edition(source, "withdrawn", "corrected", Observation.Change.WITHDRAWAL, null);
        approveRevision(route, withdrawn);
        assertEquals(Admission.STORED, store.append(binding, withdrawal, withdrawn));
        var pendingWithdrawal = Instant.now();
        assertTrue(store.asOf(route,pendingWithdrawal).isEmpty());
        assertEquals(1, store.recoverVisibility(route, 16));
        assertTrue(open().asOf(route,pendingWithdrawal).isEmpty());
        assertTrue(open().asOf(route, Instant.now()).orElseThrow().amount().isEmpty());
        assertEquals("corrected", open().asOf(route, revised).orElseThrow().edition());
        assertEquals("original", open().asOf(route, prior).orElseThrow().edition());
        admin("UPDATE usage_permission SET revoked_at=clock_timestamp() WHERE route_id='" + route + "'");
        assertTrue(open().asOf(route, prior).isEmpty());
        assertEquals(3, OperationalRepository.purge(db("janitor"), marker, Environment.VERIFICATION, route, 16));
        admin("UPDATE usage_permission SET revoked_at=NULL WHERE route_id='" + route + "';"
                + " UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + withdrawal.attempt() + "'");
        var replay = store.reserve(lease, GAP, WIRE).orElseThrow();
        assertEquals(Admission.REPLAY, store.append(binding, replay, edition(source, "original", null, Observation.Change.ORIGINAL, "100")));
        assertTrue(open().asOf(route, prior).isEmpty());
    }

    @Test
    void recipientRotationDisclosureAndExpiryApplyToEachAudienceIndependently() throws Exception {
        UUID route = approvedRoute();
        var source = Instant.now().minusSeconds(2);
        try (var worker = worker(route, edition -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) ->
                quote(source, "109.5"))) {
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
        }
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        String tokenA = fixtureDigest(), tokenB = fixtureDigest(), nextToken = fixtureDigest();
        admin("""
                SET ROLE gmie_ops_rights;
                INSERT INTO quote_disclosure VALUES
                  ('%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true),
                  ('%1$s','CONSTITUENT_ENGINE',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,false);
                INSERT INTO recipient_credential VALUES
                  ('%2$s','%3$s','%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true),
                  ('%4$s','%5$s','%1$s','CONSTITUENT_ENGINE',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true);
                """.formatted(route, tokenA, first, tokenB, second));
        var cutoff = Instant.now();
        var store = open();
        var s3 = OperationalRepository.Audience.SERVICE_3;
        var constituent = OperationalRepository.Audience.CONSTITUENT_ENGINE;
        var qualified = store.recipientQuote(s3, tokenA, route, cutoff).orElseThrow();
        assertEquals(first, qualified.recipient());
        assertEquals(0, qualified.amount().compareTo(new BigDecimal("109.5")));
        var restricted = store.recipientQuote(constituent, tokenB, route, cutoff).orElseThrow();
        assertEquals(second, restricted.recipient());
        assertEquals(qualified.revisionId(), restricted.revisionId());
        assertNull(restricted.amount());
        assertTrue(store.recipientQuote(s3, tokenB, route, cutoff).isEmpty());
        assertTrue(store.recipientQuote(constituent, tokenA, route, cutoff).isEmpty());
        assertTrue(store.recipientQuote(s3, tokenA, UUID.randomUUID(), cutoff).isEmpty());
        admin("""
                SET ROLE gmie_ops_rights;
                UPDATE recipient_credential SET revoked_at=clock_timestamp() WHERE digest='%2$s';
                INSERT INTO recipient_credential VALUES
                  ('%3$s','%4$s','%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true);
                """.formatted(route, tokenA, nextToken, first));
        assertTrue(open().recipientQuote(s3, tokenA, route, cutoff).isEmpty());
        assertEquals(qualified.revisionId(), open().recipientQuote(s3, nextToken, route, cutoff).orElseThrow().revisionId());
        admin("UPDATE usage_permission SET retention_seconds=1 WHERE route_id='" + route + "'");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        OperationalRepository.ReleasedQuote withheld;
        do {
            withheld = store.recipientQuote(s3, nextToken, route, cutoff).orElseThrow();
        } while (withheld.state() != OperationalRepository.Disclosure.UNAVAILABLE && System.nanoTime() < deadline);
        assertEquals(OperationalRepository.Disclosure.UNAVAILABLE, withheld.state());
        assertNull(withheld.amount());
        assertNull(withheld.revisionId());
        assertEquals(1, OperationalRepository.purge(db("janitor"), marker, Environment.VERIFICATION, route, 16));
    }

    static String fixtureDigest() {
        return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void springHttpsContractUsesIndependentCredentialsAndThePersistedConflictBoundary(@org.junit.jupiter.api.io.TempDir java.nio.file.Path temp)
            throws Exception {
        UUID route = approvedRoute();
        var store = open();
        var binding = store.route(route).orElseThrow();
        var lease = store.acquire(route, UUID.randomUUID(), LEASE).orElseThrow();
        var first = store.reserve(lease, GAP, WIRE).orElseThrow();
        var source = Instant.now().minusSeconds(3);
        assertEquals(Admission.STORED, store.append(binding, first, edition(source, "original", null, Observation.Change.ORIGINAL, "104")));
        assertEquals(1, store.recoverVisibility(route, 16));
        var prior = Instant.now();
        var credential = fixtureDigest();
        var separate = fixtureDigest();
        admin("""
                SET ROLE gmie_ops_rights;
                INSERT INTO quote_disclosure VALUES
                  ('%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true),
                  ('%1$s','CONSTITUENT_ENGINE',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,false);
                INSERT INTO recipient_credential VALUES
                  ('%2$s','%3$s','%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true),
                  ('%4$s','%5$s','%1$s','CONSTITUENT_ENGINE',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true);
                """.formatted(route, hash(credential), UUID.randomUUID(), hash(separate), UUID.randomUUID()));
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + first.attempt() + "'");
        var next = store.reserve(lease, GAP, WIRE).orElseThrow();
        assertEquals(Admission.CONFLICT, store.append(binding, next, edition(source, "original", null, Observation.Change.ORIGINAL, "99")));
        var current = Instant.now();
        assertTrue(store.asOf(route, current).isEmpty());
        assertEquals(0, store.asOf(route, prior).orElseThrow().amount().orElseThrow().compareTo(new BigDecimal("104")));

        var oldQuote = reviewQuote(store, Instant.now().minusSeconds(180), false);
        var closedQuote = reviewQuote(store, Instant.now().minusSeconds(3), true);
        withHttps(store, Optional.empty(), temp, (client, port) -> {
            String query = "?schema=gmie-operational-global-context-v1&route=" + route + "&horizon=1&decision=";
            var feature = "/v1/operational/features/global-context" + query;
            var context = "/v1/operational/constituents/global-context" + query;
            var historical = get(client, port, feature + prior, credential);
            assertEquals(200, historical.statusCode());
            var tree = tools.jackson.databind.json.JsonMapper.builder().build().readTree(historical.body());
            assertEquals("QUALIFIED", tree.path("context").path("state").stringValue());
            assertEquals(prior, Instant.parse(tree.path("decision").stringValue()));
            assertTrue(tree.path("assessmentId").stringValue().matches("operational-context-assessment-v1:[a-f0-9]{64}"));
            assertFalse(Instant.parse(tree.path("generated").stringValue()).isBefore(prior));
            assertTrue(Instant.parse(tree.path("context").path("visible").stringValue()).isBefore(prior));
            assertEquals(0, tree.path("context").path("amount").decimalValue().compareTo(new BigDecimal("104")));
            assertEquals(tree.path("assessmentId").stringValue(), tools.jackson.databind.json.JsonMapper.builder().build()
                    .readTree(get(client, port, feature + prior, credential).body()).path("assessmentId").stringValue());
            var conflict = get(client, port, feature + current, credential);
            assertEquals(200, conflict.statusCode());
            assertTrue(conflict.body().contains("\"state\":\"CONFLICTING\""));
            assertTrue(conflict.body().contains("\"amount\":null"));
            var secondAudience = get(client, port, context + prior, separate);
            assertEquals(200, secondAudience.statusCode());
            assertTrue(secondAudience.body().contains("\"amount\":null"));
            assertEquals(401, get(client, port, context + prior, credential).statusCode());
            assertEquals(401, get(client, port, feature + prior, separate).statusCode());
            assertEquals(400, get(client, port, feature + prior + "&horizon=1", credential).statusCode());
            assertFalse(conflict.body().contains("rights-record"));
            assertFalse(secondAudience.body().contains(separate));
            var old = contextFrom(client, port, oldQuote);
            var closed = contextFrom(client, port, closedQuote);
            assertAll(() -> assertEquals("STALE", old.path("state").stringValue(), "Retained old quote received as current"),
                    () -> assertTrue(old.path("amount").isNull(), "Stale amount was disclosed"),
                    () -> assertEquals("SESSION_CLOSED", closed.path("state").stringValue(), "Closed session quote received as current"),
                    () -> assertTrue(closed.path("amount").isNull(), "Closed session amount was disclosed"));
            assertTrue(store.asOf(oldQuote.route(), oldQuote.decision()).isPresent(), "Retained history remains independently accessible");
            assertTrue(store.asOf(closedQuote.route(), closedQuote.decision()).isPresent(), "Closed-session quote remains retained");
        });
    }

    @FunctionalInterface
    interface HttpsCheck { void run(java.net.http.HttpClient client, int port) throws Exception; }

    static void withHttps(OperationalRepository store,
            Optional<com.zerored.gmie.operational.OperationalIntelligencePlans> plans, java.nio.file.Path temp,
            HttpsCheck check, String... extraSettings) throws Exception {
        var keyStore = temp.resolve("invented-localhost.p12");
        String password = UUID.randomUUID().toString();
        var program = java.nio.file.Path.of(System.getProperty("java.home"), "bin", System.getProperty("os.name").startsWith("Windows")
                ? "keytool.exe" : "keytool");
        var keys = new ProcessBuilder(program.toString(), "-genkeypair", "-alias", "gmie-fixture",
                "-keyalg", "EC", "-dname", "CN=localhost", "-ext", "SAN=IP:127.0.0.1", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", keyStore.toString(), "-storepass", password)
                .redirectErrorStream(true).start();
        assertTrue(keys.waitFor(20, TimeUnit.SECONDS));
        assertEquals(0, keys.exitValue(), "Could not create the invented loopback HTTPS fixture");
        var trusted = java.security.KeyStore.getInstance(keyStore.toFile(), password.toCharArray());
        var trust = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        var tls = javax.net.ssl.SSLContext.getInstance("TLS");
        tls.init(null, trust.getTrustManagers(), null);
        try (var client = java.net.http.HttpClient.newBuilder().sslContext(tls).connectTimeout(Duration.ofSeconds(4)).build()) {
            var spring = new org.springframework.boot.SpringApplication(com.zerored.gmie.GmieApplication.class);
            spring.addInitializers(context -> ((org.springframework.context.support.GenericApplicationContext) context)
                    .registerBean("verifiedOperationalStore", OperationalRepository.class, () -> store));
            plans.ifPresent(plan -> spring.addInitializers(context -> ((org.springframework.context.support.GenericApplicationContext) context)
                    .registerBean(com.zerored.gmie.operational.OperationalIntelligencePlans.class, () -> plan)));
            var springSettings = new java.util.ArrayList<>(List.of("--spring.profiles.active=operational", "--server.port=0", "--server.ssl.enabled=true",
                    "--server.ssl.key-store=" + keyStore.toUri(), "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + password,
                    "--gmie-operational.enabled=true", "--gmie-operational.output-enabled=true"));
            springSettings.addAll(List.of(extraSettings));
            try (var running = spring.run(springSettings.toArray(String[]::new))) {
                var port = ((org.springframework.boot.web.server.context.WebServerApplicationContext) running).getWebServer().getPort();
                check.run(client, port);
            }
        }
    }

    @Test
    void bothOperationalAudiencesAssessEveryDistinctConstituentThroughDurableEvidence(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path temp) throws Exception {
        var store = open();
        var featureCredential = fixtureDigest();
        var constituentCredential = fixtureDigest();
        var featureDigest = hash(featureCredential);
        var fixture = com.zerored.gmie.verification.OperationalCohortFixture.initialize(
                store, OperationalQuotePostgresTest::admin, featureDigest, hash(constituentCredential));
        UUID concurrentQuote = approvedRoute();
        withHttps(store, Optional.of(fixture.plans()), temp, (client, port) -> {
            var companyFindings = new java.util.HashSet<String>();
            var sectorFindings = new java.util.HashSet<String>();
            var featureTargets = new java.util.HashSet<String>();
            for (var page : fixture.pages()) {
                var constituent = intelligence(client, port, false, page.constituents(), fixture.decision(), constituentCredential);
                var features = intelligence(client, port, true, page.features(), fixture.decision(), featureCredential);
                constituent.rows().stream().filter(row -> row.family().equals("COMPANY_FINDING") && !row.evidence().isEmpty())
                        .forEach(row -> companyFindings.add(row.fields().get("target")));
                constituent.rows().stream().filter(row -> row.family().equals("SECTOR_FINDING") && !row.evidence().isEmpty())
                        .forEach(row -> sectorFindings.add(row.fields().get("target")));
                features.rows().stream().filter(row -> row.family().equals("COMPANY_REFERENCE"))
                        .forEach(row -> featureTargets.add(row.subject()));
                assertTrue(features.rows().stream().anyMatch(row -> row.family().equals("SURPRISE")
                        && "0.3".equals(row.fields().get("value"))), () -> features.rows().toString());
                assertTrue(features.rows().stream().anyMatch(row -> row.family().equals("GLOBAL_CONTEXT") && row.fields().containsKey("value")));
                assertTrue(features.rows().stream().anyMatch(row -> row.family().equals("DOMESTIC_CONTEXT") && row.fields().containsKey("value")));
            }
            assertEquals(50, companyFindings.size(), () -> "Companies with independently qualified stories " + companyFindings);
            assertEquals(companyFindings, featureTargets);
            assertEquals(3, sectorFindings.size(), () -> "Sectors with separate stories " + sectorFindings);
            var first = fixture.pages().getFirst();
            var warm = intelligence(client, port, true, first.features(), fixture.decision(), featureCredential);
            assertEquals(warm.assessmentId(), intelligence(client, port, true, first.features(), fixture.decision(), featureCredential).assessmentId());
            assertEquals(401, get(client, port, intelligencePath(false, first.constituents(), fixture.decision()), featureCredential).statusCode());
            try (var writer = worker(concurrentQuote, ignored -> Optional.of(FIXTURE_VALUE),
                    (request, timeout, bound, bearer) -> quote(Instant.now().minusSeconds(1), "110"))) {
                writer.start();
                measureIntelligence(client, port, store, fixture, List.of(fixture.ordinary()), "ordinary",
                        featureCredential, constituentCredential);
                measureIntelligence(client, port, store, fixture, fixture.pages(), "cohort_pages",
                        featureCredential, constituentCredential);
                measureFullCohort(client, port, fixture, featureCredential, constituentCredential);
            }
            assertTrue(store.progress(concurrentQuote).isPresent());
            long retries = store.snapshotRetries();
            fixture.afterFeatures().set(() -> changeRights("""
                    UPDATE evidence_permission SET revoked_at=clock_timestamp()
                    WHERE stream_id IN (SELECT id FROM evidence_stream WHERE dataset LIKE 'verification-cpi-%')
                    """));
            var duringSourceRevocation = intelligence(client, port, true, first.features(), fixture.decision(), featureCredential);
            assertTrue(store.snapshotRetries() > retries, "A relevant source change must invalidate the active snapshot");
            assertFalse(duringSourceRevocation.rows().stream().anyMatch(row -> row.family().equals("SURPRISE")
                    && row.fields().containsKey("value")), "Revoked evidence must not escape the active assessment");
            fixture.afterFeatures().set(() -> changeRights(
                    "UPDATE intelligence_permission SET revoked_at=clock_timestamp() WHERE digest='" + featureDigest + "'"));
            assertEquals(401, get(client, port, intelligencePath(true, first.features(), fixture.decision()), featureCredential).statusCode());
            assertEquals(200, get(client, port, intelligencePath(false, first.constituents(), fixture.decision()), constituentCredential).statusCode());
        });
    }

    private static void changeRights(String statement) {
        try {
            admin(statement);
        } catch (Exception unavailable) {
            throw new IllegalStateException("Could not change isolated test rights", unavailable);
        }
    }

    private static void measureIntelligence(java.net.http.HttpClient client, int port, OperationalRepository store,
            com.zerored.gmie.verification.OperationalCohortFixture.Ready fixture,
            List<com.zerored.gmie.verification.OperationalCohortFixture.Page> pages, String workload,
            String features, String constituents) throws Exception {
        int count = Integer.getInteger("gmie.operational.workload.requests", 24);
        assertTrue(count >= 12 && count <= 128);
        var stats = new java.util.ArrayList<Long>();
        var failures = new AtomicInteger();
        var reference = new java.util.HashMap<UUID, String>();
        for (var page : pages) {
            for (boolean feature : List.of(true, false)) {
                UUID plan = feature ? page.features() : page.constituents();
                var frame = intelligence(client, port, feature, plan, fixture.decision(), feature ? features : constituents);
                assertFalse(frame.rows().isEmpty());
                assertEquals(feature ? "SERVICE_3" : "CONSTITUENT_ENGINE", frame.audience().name());
                assertEquals(fixture.decision(), Instant.parse(frame.decision()));
                reference.put(plan, frame.assessmentId());
            }
        }
        long retries = store.snapshotRetries();
        long queries = store.snapshotQueries();
        long attempts = store.snapshotAttempts();
        long garbageCollection = gcMillis();
        var cpu = (com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean();
        long startedCpu = cpu.getProcessCpuTime();
        long start = System.nanoTime();
        try (var threads = Executors.newFixedThreadPool(4)) {
            var work = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
            for (int i = 0; i < count; i++) {
                var page = pages.get((i / 2) % pages.size());
                boolean feature = i % 2 == 0;
                work.add(threads.submit(() -> {
                    long task = System.nanoTime();
                    var plan = feature ? page.features() : page.constituents();
                    var response = get(client, port, intelligencePath(feature, plan, fixture.decision()), feature ? features : constituents);
                    if (response.statusCode() != 200) {
                        failures.incrementAndGet();
                        System.out.printf("GMIE operational rejected workload=%s status=%d%n", workload, response.statusCode());
                    } else {
                        var frame = com.zerored.gmie.integration.IntelligenceWire.decode(response.body().getBytes(StandardCharsets.UTF_8));
                        assertEquals(reference.get(plan), frame.assessmentId());
                        assertEquals(fixture.decision(), Instant.parse(frame.decision()));
                        assertFalse(frame.rows().isEmpty());
                    }
                    return System.nanoTime() - task;
                }));
            }
            for (var task : work) stats.add(task.get(60, TimeUnit.SECONDS));
        }
        stats.sort(Long::compareTo);
        double elapsed = (System.nanoTime() - start) / 1e9;
        System.out.printf(java.util.Locale.ROOT,
                "GMIE operational workload=%s requests=%d workers=4 errors=%d snapshot_retries=%d evidence_queries=%d assessment_transactions=%d p50_ms=%.1f p95_ms=%.1f p99_ms=%.1f rps=%.2f cpu_ms=%.1f gc_ms=%d heap_bytes=%d%n",
                workload, stats.size(), failures.get(), store.snapshotRetries() - retries, store.snapshotQueries() - queries,
                store.snapshotAttempts() - attempts, percentile(stats, .50), percentile(stats, .95), percentile(stats, .99),
                stats.size() / elapsed, (cpu.getProcessCpuTime() - startedCpu) / 1e6, gcMillis() - garbageCollection,
                java.lang.management.ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
        assertEquals(0, failures.get());
    }

    private static long gcMillis() {
        return java.lang.management.ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(bean -> Math.max(0, bean.getCollectionTime())).sum();
    }

    private static void measureFullCohort(java.net.http.HttpClient client, int port,
            com.zerored.gmie.verification.OperationalCohortFixture.Ready fixture, String features, String constituents) throws Exception {
        long cohortStart = System.nanoTime();
        int cohortFailures = 0;
        for (var page : fixture.pages()) {
            if (get(client, port, intelligencePath(true, page.features(), fixture.decision()), features).statusCode() != 200) cohortFailures++;
            if (get(client, port, intelligencePath(false, page.constituents(), fixture.decision()), constituents).statusCode() != 200) cohortFailures++;
        }
        System.out.printf(java.util.Locale.ROOT, "GMIE operational full_cohort companies=50 audiences=2 pages=%d errors=%d wall_ms=%.1f%n",
                fixture.pages().size() * 2, cohortFailures, (System.nanoTime() - cohortStart) / 1e6);
        assertEquals(0, cohortFailures);
    }

    private static double percentile(List<Long> sorted, double p) {
        return sorted.get((int)Math.ceil(sorted.size() * p) - 1) / 1e6;
    }

    private static String intelligencePath(boolean feature, UUID plan, Instant cut) {
        return "/v1/operational/" + (feature ? "features" : "constituents") + "/intelligence?schema=gmie-intelligence-v1"
                + "&plan=" + plan + "&horizon=1&attempt=operational-regression&decision=" + cut;
    }

    private static com.zerored.gmie.integration.IntelligenceWire.Frame intelligence(java.net.http.HttpClient client,
            int port, boolean features, UUID plan, Instant cut, String credential) throws Exception {
        var response = get(client, port, intelligencePath(features, plan, cut), credential);
        assertEquals(200, response.statusCode(), response::body);
        return com.zerored.gmie.integration.IntelligenceWire.decode(response.body().getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @EnabledIfSystemProperty(named = "gmie.broker.it", matches = "true")
    void authenticatedMbdcBrokerDeliveryCommitsEvidenceAndPositionTogether() throws Exception {
        com.zerored.gmie.integration.MbdcBrokerFixture.run(open(), OperationalQuotePostgresTest::admin);
    }

    @Test
    void retainedRevisionHistoryPreservesOriginalKnowledgeAndPhysicalRevocation() throws Exception {
        com.zerored.gmie.verification.OperationalHistoryFixture.run(open(), OperationalQuotePostgresTest::admin,
                scope -> OperationalRepository.purgeNormalized(db("janitor"), marker, Environment.VERIFICATION, scope, 128));
    }

    @Test
    void withdrawalIsTerminalAcrossOldAndNewCuts() throws Exception {
        com.zerored.gmie.verification.OperationalHistoryFixture.terminal(open(), OperationalQuotePostgresTest::admin);
    }

    @Test
    void pendingAmendmentPreservesBothEarlierAndUnresolvedCuts() throws Exception {
        com.zerored.gmie.verification.OperationalHistoryFixture.pendingAmendment(open(), OperationalQuotePostgresTest::admin);
    }

    @Test
    void normalizedDecimalScaleAndChangedUnitHaveDistinctOutcomes() throws Exception {
        com.zerored.gmie.verification.OperationalHistoryFixture.equivalentValues(open(), OperationalQuotePostgresTest::admin);
    }

    @Test
    void operationalDatabaseRestartRestoresRetainedEvidenceAndCheckpoint() throws Exception {
        UUID route = approvedRoute();
        var repository = open();
        try (var running = worker(route, ignored -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, bearer) ->
                quote(Instant.now().minusSeconds(2), "107"))) {
            assertEquals(OperationalQuoteWorker.Result.STORED, running.poll());
        }
        var cutoff = Instant.now();
        var before = repository.asOf(route, cutoff).orElseThrow();
        var progress = repository.progress(route).orElseThrow();
        String container = System.getenv("GMIE_OPS_IT_CONTAINER");
        String label = System.getenv("GMIE_OPS_IT_LABEL");
        assertEquals(container, docker("ps", "-q", "--no-trunc", "--filter", "id=" + container, "--filter", "label=gmie.fixture=" + label));
        long start = System.nanoTime();
        docker("restart", "--time", "12", container);
        var endpoint = docker("port", container, "5432/tcp");
        assertTrue(endpoint.matches("127\\.0\\.0\\.1:[0-9]+"));
        operationalPort = Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1));
        var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        OperationalRepository recovered = null;
        do {
            try {
                recovered = open();
            } catch (OperationalRepository.Unavailable unavailable) {
                Thread.sleep(100);
            }
        } while (recovered == null && System.nanoTime() < deadline);
        assertNotNull(recovered);
        assertEquals(before, recovered.asOf(route, cutoff).orElseThrow());
        assertEquals(progress, recovered.progress(route).orElseThrow());
        System.out.printf(java.util.Locale.ROOT, "GMIE operational database_restart_ms=%.1f%n", (System.nanoTime() - start) / 1e6);
    }

    static String docker(String... arguments) throws Exception {
        var command = new java.util.ArrayList<String>();
        command.add("docker");
        command.addAll(List.of(arguments));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Docker fixture command timed out");
        assertEquals(0, process.exitValue(), "Docker fixture command failed");
        return new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    }

    private record ReviewQuote(UUID route, String credential, Instant decision) { }

    private static ReviewQuote reviewQuote(OperationalRepository store, Instant source, boolean closeSession) throws Exception {
        UUID route = approvedRoute();
        var lease = store.acquire(route, UUID.randomUUID(), LEASE).orElseThrow();
        var dispatch = store.reserve(lease, GAP, WIRE).orElseThrow();
        assertEquals(Admission.STORED, store.append(store.route(route).orElseThrow(), dispatch,
                edition(source, "original", null, Observation.Change.ORIGINAL, "110")));
        assertEquals(1, store.recoverVisibility(route, 16));
        String credential = fixtureDigest();
        admin("""
                SET ROLE gmie_ops_rights;
                INSERT INTO quote_disclosure VALUES('%1$s','SERVICE_3',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true);
                INSERT INTO recipient_credential VALUES('%2$s','%3$s','%1$s','SERVICE_3',
                    clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true);
                """.formatted(route, hash(credential), UUID.randomUUID()));
        if (closeSession) admin("UPDATE route SET closes_at=clock_timestamp() WHERE id='" + route + "'");
        return new ReviewQuote(route, credential, Instant.now());
    }

    private static tools.jackson.databind.JsonNode contextFrom(java.net.http.HttpClient client, int port, ReviewQuote review) throws Exception {
        var entry = "/v1/operational/features/global-context?schema=gmie-operational-global-context-v1&horizon=1&route="
                + review.route() + "&decision=" + review.decision();
        var response = get(client, port, entry, review.credential());
        assertEquals(200, response.statusCode());
        return tools.jackson.databind.json.JsonMapper.builder().build().readTree(response.body()).path("context");
    }

    static java.net.http.HttpResponse<String> get(java.net.http.HttpClient client, int port, String route, String credential)
            throws Exception {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://127.0.0.1:" + port + route))
                .header("Authorization", "Bearer " + credential).timeout(Duration.ofSeconds(8)).GET().build();
        return client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    static String hash(String credential) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(credential.getBytes(StandardCharsets.US_ASCII)));
    }

    @Test
    void interruptedNonCooperativeTransportCannotAdvanceOperationalCheckpoint() throws Exception {
        UUID route = approvedRoute();
        var entered = new CountDownLatch(1);
        var receivedInterrupt = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor();
             var running = worker(route, edition -> Optional.of(FIXTURE_VALUE), (request, timeout, bound, credential) -> {
                 entered.countDown();
                 try {
                     if (!receivedInterrupt.await(5, TimeUnit.SECONDS)) throw new AssertionError("Worker did not cancel");
                 } catch (InterruptedException deliberate) {
                     receivedInterrupt.countDown();
                 }
                 return quote(Instant.now().minusSeconds(1), "105");
             })) {
            var result = executor.submit(running::poll);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            running.close();
            assertTrue(receivedInterrupt.await(5, TimeUnit.SECONDS));
            assertEquals(OperationalQuoteWorker.Result.CANCELLED, result.get(5, TimeUnit.SECONDS));
            assertTrue(open().progress(route).isEmpty());
            assertTrue(open().asOf(route, Instant.now()).isEmpty());
        }
    }

    static Edition edition(Instant source, String nativeEdition, String predecessor, Observation.Change action, String amount) {
        var received = Instant.now();
        return new Edition(source, received, received, nativeEdition, Optional.ofNullable(predecessor), action,
                Optional.ofNullable(amount).map(BigDecimal::new));
    }

    private static void approveRevision(UUID route, Edition edition) throws Exception {
        admin("""
                SET ROLE gmie_ops_rights;
                INSERT INTO revision_approval VALUES('%s','%s','%s','%s','%s',%s,'invented-revision-proof',clock_timestamp()+interval '1 hour');
                """.formatted(route, edition.source(), edition.edition(), edition.predecessor().orElseThrow(),
                edition.action().name(), edition.amount().map(BigDecimal::toPlainString).orElse("NULL")));
    }

    private static ProviderAcquisition.WireResponse quote(Instant source, String value) {
        return quote(source, value, KEY);
    }

    static ProviderAcquisition.WireResponse quote(Instant source, String value, String instrument) {
        var body = """
                {"status":"success","data":{"invented":{"instrument_token":"%s","last_price":%s,
                "last_trade_time":"%d","timestamp":"%s"}}}
                """.formatted(instrument, value, source.toEpochMilli(), source.plusMillis(100));
        return new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(), body.getBytes(StandardCharsets.UTF_8));
    }

    private static OperationalQuoteWorker worker(UUID route, OperationalQuoteWorker.Credential credential,
                                                  OperationalQuoteWorker.OfflineTransport transport) {
        return OperationalQuoteWorker.offline(open(), new OperationalQuoteWorker.Settings(route, Duration.ofSeconds(1),
                Duration.ofMillis(400), WIRE, LEASE), credential, Clock.systemUTC(), transport);
    }

    private static UUID approvedRoute() throws Exception {
        UUID route = route(UUID.randomUUID(), "global-quote-v3");
        approve(route);
        return route;
    }

    private static UUID route(UUID account, String dataset) throws Exception {
        return route(account, dataset, KEY);
    }

    private static UUID route(UUID account, String dataset, String instrument) throws Exception {
        var route = UUID.randomUUID();
        admin("""
                INSERT INTO account_budget VALUES('%s',10,100,1000) ON CONFLICT DO NOTHING;
                INSERT INTO route VALUES('%s','%s','%s','%s','invented-definition','invented-calendar',
                    clock_timestamp()-interval '5 minutes',clock_timestamp()+interval '1 hour',
                    'CASH_INDEX','INDEX_POINTS','invented-source-clock-witness',100);
                """.formatted(account, route, account, dataset, instrument));
        return route;
    }

    private static void approve(UUID route) throws Exception {
        approve(route, true);
    }

    private static void approve(UUID route, boolean progressPermission) throws Exception {
        admin("""
                SET ROLE gmie_ops_authorizer;
                INSERT INTO owner_approval VALUES('%s','invented-owner-approval',clock_timestamp(),clock_timestamp(),
                    clock_timestamp()+interval '1 hour',NULL);
                RESET ROLE;
                SET ROLE gmie_ops_rights;
                INSERT INTO usage_permission VALUES('%s','invented-rights-record',clock_timestamp(),clock_timestamp(),
                    clock_timestamp()+interval '1 hour',NULL,true,true,true,true,true,600);
                INSERT INTO credential VALUES('%s','edition-1',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL);
                """.formatted(route, route, route));
        if (progressPermission) admin("""
                SET ROLE gmie_ops_rights;
                INSERT INTO checkpoint_permission VALUES('%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,600);
                """.formatted(route, UUID.randomUUID()));
    }

    private static OperationalRepository open() {
        return OperationalRepository.open(db("runtime"), marker, Environment.VERIFICATION);
    }

    private static PGSimpleDataSource db(String role) { return db(role, "GMIE_OPS_IT_"); }

    static PGSimpleDataSource db(String role, String fixture) {
        var data = new PGSimpleDataSource();
        data.setServerNames(new String[]{"127.0.0.1"});
        data.setPortNumbers(new int[]{"GMIE_OPS_IT_".equals(fixture) ? operationalPort : Integer.parseInt(System.getenv(fixture + "PORT"))});
        data.setDatabaseName("gmie_operational");
        data.setUser("gmie_ops_" + role);
        data.setPassword(System.getenv(fixture + role.toUpperCase(java.util.Locale.ROOT)));
        data.setConnectTimeout(3);
        return data;
    }

    private static void admin(String sql) throws Exception { admin(sql, "GMIE_OPS_IT_"); }

    static void admin(String sql, String fixture) throws Exception {
        String container = System.getenv(fixture + "CONTAINER");
        String label = System.getenv(fixture + "LABEL");
        assertTrue(container.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        var inspect = new ProcessBuilder("docker", "ps", "-q", "--no-trunc", "--filter", "id=" + container,
                "--filter", "label=gmie.fixture=" + label).start();
        assertEquals(container, new String(inspect.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim());
        assertTrue(inspect.waitFor(5, TimeUnit.SECONDS));
        var process = new ProcessBuilder("docker", "exec", "-i", container, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1",
                "-U", "postgres", "-d", "gmie_operational").redirectErrorStream(true).start();
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        try {
            var output=process.inputReader(StandardCharsets.UTF_8);
            try (var stdin=process.getOutputStream()) {
                submitWhenReady(stdin,output,deadline,sql);
            }
            assertTrue(process.waitFor(deadline-System.nanoTime(),TimeUnit.NANOSECONDS),
                    "Fixture SQL acknowledgement missing. Inspect the isolated database before any retry.");
            assertEquals(0,process.exitValue(),() -> String.join("\n",output.lines().toList()));
        } finally {
            if(process.isAlive()) process.destroyForcibly();
        }
    }

    // Withhold all mutations until the disposable server actually answers. A delayed
    // docker exec can otherwise receive the entire command after the test timed out.
    private static void submitWhenReady(java.io.OutputStream input,java.io.BufferedReader response,
                                        long deadline,String sql) throws Exception {
        input.write("SET search_path=gmie_operational,pg_catalog;\nSELECT 'fixture-ready';\n".getBytes(StandardCharsets.UTF_8));
        input.flush();
        var ack=new java.util.concurrent.FutureTask<>(response::readLine);
        Thread.startVirtualThread(ack);
        assertEquals("fixture-ready",ack.get(deadline-System.nanoTime(),TimeUnit.NANOSECONDS));
        if(System.nanoTime()>=deadline) throw new java.util.concurrent.TimeoutException("Fixture startup budget expired");
        input.write((sql+";\n").getBytes(StandardCharsets.UTF_8));
    }

    @Test void lateProvisioningCannotReceiveTheMutationAfterTimeout() {
        var sent=new java.io.ByteArrayOutputStream();
        var ready=new java.io.BufferedReader(new java.io.StringReader("fixture-ready\n"));
        assertThrows(java.util.concurrent.TimeoutException.class,
                () -> submitWhenReady(sent,ready,System.nanoTime(),"SELECT 'late-command'"));
        assertFalse(sent.toString(StandardCharsets.UTF_8).contains("late-command"));
    }
}

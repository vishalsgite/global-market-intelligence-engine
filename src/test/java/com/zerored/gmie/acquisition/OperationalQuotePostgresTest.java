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

    @BeforeAll
    static void migrate() {
        marker = UUID.fromString(System.getenv("GMIE_OPS_IT_MARKER"));
        OperationalRepository.migrate(db("migrator"), marker, Environment.VERIFICATION);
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
        assertEquals(1, store.recoverVisibility(route, 16));
        var revised = Instant.now();
        assertEquals("corrected", open().asOf(route, revised).orElseThrow().edition());
        admin("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE id='" + correction.attempt() + "'");
        var withdrawal = store.reserve(lease, GAP, WIRE).orElseThrow();
        var withdrawn = edition(source, "withdrawn", "corrected", Observation.Change.WITHDRAWAL, null);
        approveRevision(route, withdrawn);
        assertEquals(Admission.STORED, store.append(binding, withdrawal, withdrawn));
        assertEquals(1, store.recoverVisibility(route, 16));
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

    private static String fixtureDigest() {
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
            try (var running = spring.run("--spring.profiles.active=operational", "--server.port=0", "--server.ssl.enabled=true",
                    "--server.ssl.key-store=" + keyStore.toUri(), "--server.ssl.key-store-type=PKCS12", "--server.ssl.key-store-password=" + password,
                    "--gmie-operational.enabled=true", "--gmie-operational.output-enabled=true")) {
                var port = ((org.springframework.boot.web.server.context.WebServerApplicationContext) running).getWebServer().getPort();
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
            }
        }
    }

    private static java.net.http.HttpResponse<String> get(java.net.http.HttpClient client, int port, String route, String credential)
            throws Exception {
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://127.0.0.1:" + port + route))
                .header("Authorization", "Bearer " + credential).timeout(Duration.ofSeconds(8)).GET().build();
        return client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    private static String hash(String credential) throws Exception {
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

    private static Edition edition(Instant source, String nativeEdition, String predecessor, Observation.Change action, String amount) {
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
        var body = """
                {"status":"success","data":{"invented":{"instrument_token":"%s","last_price":%s,
                "last_trade_time":"%d","timestamp":"%s"}}}
                """.formatted(KEY, value, source.toEpochMilli(), source.plusMillis(100));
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
        var route = UUID.randomUUID();
        admin("""
                INSERT INTO account_budget VALUES('%s',10,100,1000) ON CONFLICT DO NOTHING;
                INSERT INTO route VALUES('%s','%s','%s','%s','invented-definition','invented-calendar',
                    clock_timestamp()-interval '5 minutes',clock_timestamp()+interval '1 hour',
                    'CASH_INDEX','INDEX_POINTS','invented-source-clock-witness',100);
                """.formatted(account, route, account, dataset, KEY));
        return route;
    }

    private static void approve(UUID route) throws Exception {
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
    }

    private static OperationalRepository open() {
        return OperationalRepository.open(db("runtime"), marker, Environment.VERIFICATION);
    }

    private static PGSimpleDataSource db(String role) {
        var data = new PGSimpleDataSource();
        data.setServerNames(new String[]{"127.0.0.1"});
        data.setPortNumbers(new int[]{Integer.parseInt(System.getenv("GMIE_OPS_IT_PORT"))});
        data.setDatabaseName("gmie_operational");
        data.setUser("gmie_ops_" + role);
        data.setPassword(System.getenv("GMIE_OPS_IT_" + role.toUpperCase(java.util.Locale.ROOT)));
        data.setConnectTimeout(3);
        return data;
    }

    private static void admin(String sql) throws Exception {
        String container = System.getenv("GMIE_OPS_IT_CONTAINER");
        String label = System.getenv("GMIE_OPS_IT_LABEL");
        assertTrue(container.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        var inspect = new ProcessBuilder("docker", "ps", "-q", "--no-trunc", "--filter", "id=" + container,
                "--filter", "label=gmie.fixture=" + label).start();
        assertEquals(container, new String(inspect.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim());
        assertTrue(inspect.waitFor(5, TimeUnit.SECONDS));
        var process = new ProcessBuilder("docker", "exec", "-i", container, "psql", "-Xq", "-v", "ON_ERROR_STOP=1",
                "-U", "postgres", "-d", "gmie_operational").redirectErrorStream(true).start();
        try (var stdin = process.getOutputStream()) {
            stdin.write(("SET search_path=gmie_operational,pg_catalog;\n" + sql + ";\n").getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(process.waitFor(10, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
}

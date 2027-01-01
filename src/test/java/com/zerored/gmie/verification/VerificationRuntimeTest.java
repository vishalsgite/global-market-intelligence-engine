package com.zerored.gmie.verification;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.GmieApplication;
import com.zerored.gmie.integration.IntelligenceWire;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;

@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
class VerificationRuntimeTest {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String featureToken = token();
    private final String constituentToken = token();
    private String databasePort = env("PORT");

    @Test
    void standaloneRuntimeServesBothAudiencesAndReopensQualifiedHistoryWithANewOwner() throws Exception {
        var anchor = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant before;
        Instant newsBefore;
        List<IntelligenceWire.Row> historical;
        long started = System.nanoTime();
        try (var app = open(anchor, true)) {
            int port = port(app);
            assertTrue(get(port, "/actuator/health/liveness").contains("\"UP\""));
            assertTrue(await(() -> get(port, "/v1/verification/status"), result -> result.contains("\"READY\"")).contains("\"acquisitionOwner\":true"));
            assertEquals(401, post(port, "features", null, query(anchor, Instant.now(), "first", "")).statusCode());
            assertEquals(401, post(port, "features", constituentToken, query(anchor, Instant.now(), "first", "")).statusCode());
            assertEquals(400, post(port, "features", featureToken, query(anchor, Instant.now(), "first", ",\"horizon\":\"MINUTES:5\"")).statusCode());
            assertEquals(400, post(port, "features", featureToken, query(anchor, Instant.now(), "first", ",\"unknown\":true")).statusCode());
            assertEquals(413, post(port, "features", featureToken, "x".repeat(8193)).statusCode());
            assertEquals(403, post(port, "constituents", constituentToken, query(anchor, Instant.now(), "outside", ",\"targets\":[\"outside\"]")).statusCode());
            await(() -> get(port, "/v1/verification/status"), value -> value.contains("\"economicReleaseAdmitted\":true"));

            before = Instant.now();
            var body = query(anchor, before, "first", "");
            var frame = decode(post(port, "features", featureToken, body));
            assertTrue(frame.rows().stream().anyMatch(row -> row.family().equals("GLOBAL_CONTEXT") && row.fields().containsKey("value")), frame.rows().toString());
            assertTrue(frame.rows().stream().anyMatch(row -> row.family().equals("INDIA_MACRO_EVENT")), frame.rows().toString());
            assertTrue(frame.rows().stream().anyMatch(row -> "FISCAL_MEASURE".equals(row.fields().get("kind"))));
            assertTrue(frame.rows().stream().anyMatch(row -> "REGULATORY_RULE".equals(row.fields().get("kind"))
                    && "PROPOSAL".equals(row.fields().get("stage")) && !row.fields().containsKey("value")));
            assertTrue(frame.rows().stream().anyMatch(row -> row.family().equals("GLOBAL_EVENT")
                    && "INTERNATIONAL_DEVELOPMENT".equals(row.fields().get("kind"))));
            var cpi = frame.rows().stream().filter(row -> row.family().equals("SURPRISE") && row.state().equals("QUALIFIED"))
                    .findFirst().orElseThrow(() -> new AssertionError("Expected a qualified CPI surprise"));
            assertEquals("0.3", cpi.fields().get("value"));
            assertEquals("PERCENTAGE_POINTS", cpi.fields().get("unit"));
            assertEquals(2, cpi.evidence().size());
            var release = Instant.parse(cpi.fields().get("preReleaseCut"));
            assertTrue(Instant.parse(cpi.evidence().getLast().committed()).isBefore(release));
            assertTrue(Instant.parse(cpi.evidence().getFirst().committed()).isAfter(release));
            assertTrue(frame.rows().stream().anyMatch(row -> row.family().equals("ACTUAL")
                    && "6.25".equals(row.fields().get("value"))), "Policy rate should remain available without an expectation");
            assertTrue(frame.rows().stream().anyMatch(row -> row.subject().equals("verification-nifty") && row.fields().containsKey("value")), frame.rows().toString());
            assertTrue(frame.rows().stream().anyMatch(row -> row.subject().equals("verification-qfae") && row.fields().containsKey("value")), frame.rows().toString());
            historical = frame.rows();
            var targets = ",\"targets\":[\"company\",\"sector\"]";
            var constituents = decode(post(port, "constituents", constituentToken,
                    query(anchor, before, "constituent", targets)));
            var sector = constituents.rows().stream().filter(row -> row.family().equals("SECTOR_NEWS")
                    && row.state().equals("QUALIFIED")).findFirst().orElseThrow(() -> new AssertionError(constituents.rows()));
            // The sector original follows the company original in the journal. Later editions can already be visible on a slow start.
            newsBefore = sector.evidence().stream().map(IntelligenceWire.Evidence::committed)
                    .map(Instant::parse).max(Instant::compareTo).orElseThrow().plusNanos(1);
            var originalNews = decode(post(port, "constituents", constituentToken,
                    query(anchor, newsBefore, "original-news", targets)));
            assertTrue(originalNews.rows().stream().anyMatch(row -> row.family().equals("COMPANY_NEWS")
                    && row.state().equals("QUALIFIED")), originalNews.rows().toString());
            assertTrue(originalNews.rows().stream().anyMatch(row -> row.family().equals("SECTOR_NEWS")
                    && row.state().equals("QUALIFIED")), originalNews.rows().toString());
            assertFalse(new String(IntelligenceWire.encode(constituents), StandardCharsets.UTF_8).contains("Aurora reported"));
            var monitored = await(() -> get(port, "/actuator/prometheus"),
                    metrics -> gauge(metrics, "gmie_verification_fixture_news_batch_instruments_sum") >= 50
                            && gauge(metrics, "gmie_verification_fixture_news_distinct") == 50
                            && gauge(metrics, "gmie_verification_fixture_news_last_checked") == 50);
            assertEquals(50.0, gauge(monitored, "gmie_verification_fixture_news_distinct"));
            assertEquals(50.0, gauge(monitored, "gmie_verification_fixture_news_last_empty"));
            assertTrue(gauge(monitored, "gmie_verification_fixture_news_cycles") >= 1);
            assertTrue(monitored.contains("gmie_verification_authority_seconds_count"));
            assertTrue(monitored.contains("gmie_verification_dispatch_lag_seconds_count"));
            assertEquals(20.0, gauge(monitored, "gmie_verification_fixture_news_batch_instruments_max"));
            assertTrue(monitored.contains("route=\"UPSTOX_INSTRUMENT_NEWS\""));
            assertTrue(monitored.contains("gmie_verification_wire_attempts_total"));
            assertTrue(monitored.contains("gmie_verification_transport"));

            var timings = new ArrayList<Long>();
            long workloadStarted = System.nanoTime();
            var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
            long cpuStarted = os.getProcessCpuTime();
            try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2)) {
                var jobs = new ArrayList<java.util.concurrent.Future<Long>>();
                for (int i = 0; i < 8; i++) {
                    jobs.add(workers.submit(() -> {
                        long time = System.nanoTime();
                        var response = decode(post(port, "features", featureToken, body));
                        assertEquals(frame.assessmentId(), response.assessmentId());
                        return System.nanoTime() - time;
                    }));
                }
                // Allow the full fixture suite to measure slow requests without imposing a live SLA.
                for (var job : jobs) timings.add(job.get(150, TimeUnit.SECONDS));
            }
            timings.sort(Long::compareTo);
            double elapsed = (System.nanoTime() - workloadStarted) / 1e9;
            long gc = ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
            System.out.printf(java.util.Locale.ROOT,
                    "GMIE workload requests=%d total_test_ms=%.1f request_wall_ms=%.1f requests_per_second=%.2f p50_ms=%.1f p95_ms=%.1f p99_ms=%.1f process_cpu_ms=%.1f heap_bytes=%d gc_count=%d%n",
                    timings.size(), (System.nanoTime() - started) / 1e6, elapsed * 1000, timings.size() / elapsed, percentile(timings, .50),
                    percentile(timings, .95), percentile(timings, .99), (os.getProcessCpuTime() - cpuStarted) / 1e6,
                    ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(), gc);
            get(port, "/actuator/prometheus").lines().filter(line -> line.startsWith("gmie_verification_")
                    && line.contains("quantile=")).forEach(line -> System.out.println("GMIE stage " + line));
            await(() -> get(port, "/v1/verification/status"), value -> value.contains("\"newsEditionsAdmitted\":4") && value.contains("\"READY\""));
            assertTrue(get(port, "/actuator/prometheus").contains("gmie_verification_fixture_provider_interruption_total"));
            var withdrawn = decode(post(port, "constituents", constituentToken, query(anchor, Instant.now(), "withdrawn",
                    ",\"comparison\":\"" + newsBefore + "\",\"targets\":[\"company\"]")));
            assertTrue(withdrawn.rows().stream().anyMatch(row -> row.family().equals("COMPANY_NEWS") && row.state().equals("WITHDRAWAL")),
                    () -> withdrawn.rows().toString());
            try (var standby = open(anchor, true)) {
                assertTrue(get(port(standby), "/v1/verification/status").contains("\"STANDBY\""));
                var readiness = HttpRequest.newBuilder(uri(port(standby), "/actuator/health/readiness")).GET().build();
                assertEquals(503, http.send(readiness, HttpResponse.BodyHandlers.discarding()).statusCode());
            }
            int additional = Integer.getInteger("gmie.fixture.benchmark.requests", 0);
            if (additional > 0) {
                assertTrue(additional >= 50 && additional <= 500, "Benchmark must remain bounded");
                benchmark(port, anchor, before, additional, 2, false);
                benchmark(port, anchor, before, additional, 4, true);
            }
            verifyDatabaseInterruption(port, anchor);
        }
        try (var reopened = open(anchor, true)) {
            int port = port(reopened);
            assertTrue(await(() -> get(port, "/v1/verification/status"), result -> result.contains("\"READY\"")).contains("\"acquisitionOwner\":true"));
            var retained = decode(post(port, "features", featureToken, query(anchor, before, "replayed", "")));
            assertEquals(historical, retained.rows());
            var precommit = decode(post(port, "features", featureToken,
                    query(anchor, anchor.minusMillis(1), "precommit", "")));
            assertFalse(precommit.rows().stream().anyMatch(row -> row.fields().containsKey("value")));
        }
    }

    private void benchmark(int port, Instant anchor, Instant historical, int count, int concurrency, boolean fixedCut) throws Exception {
        var timers = new ArrayList<Long>();
        var failures = new java.util.concurrent.atomic.AtomicInteger();
        var process = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        long startCpu = process.getProcessCpuTime();
        long startGc = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
        long startTime = System.nanoTime();
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(concurrency)) {
            var jobs = new ArrayList<java.util.concurrent.Future<Long>>();
            for (int index = 0; index < count; index++) {
                int item = index;
                jobs.add(workers.submit(() -> {
                    var cutoff = fixedCut ? historical : Instant.now();
                    var input = query(anchor, cutoff, "benchmark-" + item, "").replace("MINUTES:1",
                            List.of("MINUTES:1", "MINUTES:3", "MINUTES:15").get(item % 3));
                    long started = System.nanoTime();
                    var reply = post(port, "features", featureToken, input);
                    if (reply.statusCode() == 200) {
                        assertEquals(cutoff.toString(), decode(reply).decision());
                    } else {
                        assertEquals(503, reply.statusCode());
                        failures.incrementAndGet();
                    }
                    return System.nanoTime() - started;
                }));
            }
            for (var job : jobs) timers.add(job.get(150, TimeUnit.SECONDS));
        }
        timers.sort(Long::compareTo);
        double elapsed = (System.nanoTime() - startTime) / 1e9;
        long endGc = ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionCount).sum();
        System.out.printf(java.util.Locale.ROOT,
                "GMIE sustained historical=%b workers=%d requests=%d errors=%d seconds=%.2f throughput=%.2f p50_ms=%.1f p95_ms=%.1f p99_ms=%.1f cpu_ms=%.1f heap_bytes=%d gc=%d%n",
                fixedCut, concurrency, count, failures.get(), elapsed, count / elapsed, percentile(timers, .50),
                percentile(timers, .95), percentile(timers, .99), (process.getProcessCpuTime() - startCpu) / 1e6,
                ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(), endGc - startGc);
        assertEquals(0, failures.get(), "Warm qualified requests should survive concurrent acquisition");
    }

    private void verifyDatabaseInterruption(int port, Instant anchor) throws Exception {
        var container = System.getenv("GMIE_VERIFICATION_PG_CONTAINER");
        var label = System.getenv("GMIE_VERIFICATION_PG_LABEL");
        if (container == null && label == null) return; // Unmanaged PostgreSQL fixtures have no Docker lifecycle contract.
        assertNotNull(container);
        assertNotNull(label);
        assertTrue(container.matches("[a-f0-9]{12,64}") && label.matches("[a-f0-9]{32}"));
        var owned = docker("ps", "-aq", "--no-trunc", "--filter", "id=" + container, "--filter", "label=gmie.fixture=" + label);
        assertEquals(container, owned);
        var counters = docker("exec", container, "psql", "-XAt", "-U", "postgres", "-d", "gmie_fixture", "-c",
                "SELECT xact_commit,xact_rollback,blks_read,blks_hit,temp_bytes FROM pg_stat_database WHERE datname=current_database()");
        assertTrue(counters.matches("[0-9]+(\\|[0-9]+){4}"));
        System.out.println("GMIE database activity commits|rollbacks|reads|hits|temp_bytes " + counters);
        long start = System.nanoTime();
        docker("stop", "--time", "10", container);
        try {
            var result = post(port, "features", featureToken, query(anchor, Instant.now(), "database-outage", ""));
            if (result.statusCode() == 200) assertEquals(IntelligenceWire.State.DEGRADED, decode(result).state());
            else assertEquals(503, result.statusCode());
            await(() -> get(port, "/v1/verification/status"), value -> value.contains("\"STORAGE_UNAVAILABLE\""));
        } finally {
            docker("start", container);
            await(() -> {
                try { return docker("exec", container, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", "-d", "gmie_fixture"); }
                catch (AssertionError unavailable) { return ""; }
            }, value -> value.contains("accepting connections"));
            var binding = docker("port", container, "5432/tcp");
            assertTrue(binding.matches("127\\.0\\.0\\.1:[0-9]+"), "Fixture must publish on loopback only");
            databasePort = binding.substring(binding.lastIndexOf(':') + 1);
            await(() -> {
                try (var probe = new java.net.Socket()) {
                    probe.connect(new java.net.InetSocketAddress("127.0.0.1", Integer.parseInt(databasePort)), 500);
                    return "ready";
                } catch (java.io.IOException unavailable) { return ""; }
            }, "ready"::equals);
        }
        System.out.printf(java.util.Locale.ROOT, "GMIE database outage and recovery window_ms=%.1f%n", (System.nanoTime() - start) / 1e6);
    }

    private static String docker(String... arguments) throws Exception {
        var command = new ArrayList<String>();
        command.add("docker");
        command.addAll(List.of(arguments));
        var child = new ProcessBuilder(command).redirectErrorStream(true).start();
        if (!child.waitFor(25, TimeUnit.SECONDS)) {
            child.destroyForcibly();
            throw new AssertionError("Fixture Docker command timed out");
        }
        var response = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, child.exitValue(), "Fixture Docker command failed");
        return response;
    }

    private org.springframework.context.ConfigurableApplicationContext open(Instant anchor, boolean active) {
        var app = new SpringApplication(GmieApplication.class);
        return app.run("--spring.profiles.active=verification", "--server.port=0",
                "--gmie-fixture.enabled=true", "--gmie-fixture.port=" + databasePort, "--gmie-fixture.instance=" + env("INSTANCE"),
                "--gmie-fixture.migration-password=" + env("MIGRATOR"), "--gmie-fixture.runtime-password=" + env("RUNTIME"),
                "--gmie-fixture.max-batch=32", "--gmie-fixture.statement-timeout-millis=4000",
                "--gmie-fixture.retention=PT15M", "--gmie-fixture.max-attempts=2",
                "--gmie-verification.anchor=" + anchor, "--gmie-verification.acquisition-enabled=" + active,
                "--gmie-verification.poll-interval=PT5S", "--gmie-verification.news-poll-interval=PT12S", "--gmie-verification.feature-token-hash=" + hash(featureToken),
                "--gmie-verification.constituent-token-hash=" + hash(constituentToken));
    }

    private static String env(String key) {
        String dedicated = System.getenv("GMIE_FIXTURE_IT_VERIFICATION_" + key);
        return dedicated != null ? dedicated : java.util.Objects.requireNonNull(System.getenv("GMIE_FIXTURE_IT_" + key));
    }
    private static int port(org.springframework.context.ConfigurableApplicationContext ctx) {
        return ((WebServerApplicationContext) ctx).getWebServer().getPort();
    }
    private static String token() { return UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", ""); }
    private static String hash(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.US_ASCII))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static String query(Instant anchor, Instant cut, String attempt, String extra) {
        return """
                {"schema":"gmie-intelligence-v1","attempt":"%s","decision":"%s","effectiveFrom":"%s","horizon":"MINUTES:1"%s}
                """.formatted(attempt, cut, anchor.minusSeconds(20), extra);
    }

    private String get(int port, String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(port, path)).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private HttpResponse<byte[]> post(int port, String route, String token, String body) throws Exception {
        var builder = HttpRequest.newBuilder(uri(port, "/v1/verification/" + route)).timeout(Duration.ofSeconds(100))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static URI uri(int port, String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private static IntelligenceWire.Frame decode(HttpResponse<byte[]> response) {
        assertEquals(200, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
        return IntelligenceWire.decode(response.body());
    }

    private static double gauge(String body, String metric) {
        return body.lines().filter(line -> line.startsWith(metric + "{"))
                .mapToDouble(line -> Double.parseDouble(line.substring(line.lastIndexOf(' ') + 1)))
                .findFirst().orElse(0);
    }

    private static double percentile(List<Long> sorted, double p) { return sorted.get((int) Math.ceil(sorted.size() * p) - 1) / 1e6; }

    @FunctionalInterface private interface Probe { String get() throws Exception; }
    private static String await(Probe probe, Predicate<String> done) throws Exception {
        var end = Instant.now().plusSeconds(70);
        String last;
        do {
            last = probe.get();
            if (done.test(last)) return last;
            Thread.sleep(150);
        } while (Instant.now().isBefore(end));
        throw new AssertionError("Verification did not reach the expected state: " + last);
    }
}

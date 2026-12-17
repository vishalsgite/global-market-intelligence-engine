package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static com.zerored.gmie.acquisition.ProviderRequest.Product.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.ProviderAcquisition.Budget;
import com.zerored.gmie.acquisition.ProviderAcquisition.Plan;
import com.zerored.gmie.acquisition.ProviderAcquisition.ProviderPolicy;
import com.zerored.gmie.acquisition.ProviderAcquisition.RoutePolicy;
import com.zerored.gmie.acquisition.ProviderAcquisition.Settings;
import com.zerored.gmie.acquisition.ProviderAcquisition.State;
import com.zerored.gmie.acquisition.ProviderAcquisition.WireResponse;
import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.*;
import java.math.BigDecimal;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProviderAcquisitionTest {
    static final String KEY = "GLOBAL_INDEX|Invented 50";
    static final Instant NOW = Instant.parse("2025-01-03T10:00:00Z");
    static final String QUOTE = """
            {"status":"success","data":{"GLOBAL_INDEX:Invented 50":{"instrument_token":"GLOBAL_INDEX|Invented 50",
            "last_price":105.125,"timestamp":"2025-01-03T15:29:59+05:30",
            "last_trade_time":"1735898390000","prev_close_price":100}}}
            """;
    private static final Budget GENEROUS = new Budget(30, Duration.ofMinutes(1));

    @Test
    void disabledAndUnauthorizedPathsNeitherCallTransportNorResolveCredentials() {
        var calls = new AtomicInteger();
        var transport = (ProviderAcquisition.Transport) (request, timeout, limit) -> { calls.incrementAndGet(); return json(QUOTE); };
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
        for (var routeEnabled : List.of(false, true)) {
            try (var runtime = runtime(new MutableClock(), data, route(UPSTOX_GLOBAL_QUOTE, data, routeEnabled, 2, GENEROUS),
                    Set.of(), transport)) {
                var reply = runtime.fetch(plan, () -> fail("Credential lookup must never happen"));
                assertEquals(routeEnabled ? UNAUTHORIZED : DISABLED, reply.diagnostics().state());
                assertTrue(reply.items().isEmpty());
            }
        }
        var clock = new MutableClock();
        try (var runtime = ProviderAcquisition.fixtures(settings(UPSTOX_GLOBAL_QUOTE,
                route(UPSTOX_GLOBAL_QUOTE, data, true, 2, GENEROUS)), catalog(data),
                new Entitlement(clock, Set.of(), List.of()), clock, transport)) {
            assertEquals(UNAUTHORIZED, runtime.fetch(plan).diagnostics().state());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void liveAndHistoricalEnvironmentsCannotBorrowFixtureAuthority() {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var request = ProviderRequest.quotes(List.of(KEY));
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, c) -> fail("Unexpected transport call"))) {
            for (var environment : List.of(Entitlement.Environment.LIVE, Entitlement.Environment.HISTORICAL)) {
                assertEquals(WRONG_SCOPE, runtime.fetch(new Plan(data.id(), request, environment)).diagnostics().state());
            }
        }
        var provider = new ProviderId(Family.UPSTOX, "UPSTOX");
        var real = new Dataset(new DatasetId(provider, data.id().name()), Route.REST, Set.of(Capability.SNAPSHOT),
                Set.of(Category.MARKET), Qualification.CONDITIONAL, UPSTOX_GLOBAL_QUOTE.schema(), "test-real-scope");
        var catalog = new SourceCatalog(List.of(new ProviderDefinition(provider, Qualification.CONDITIONAL, true, false)), List.of(real));
        var clock = new MutableClock();
        try (var runtime = ProviderAcquisition.dormant(settings(UPSTOX_GLOBAL_QUOTE,
                route(UPSTOX_GLOBAL_QUOTE, data, true, 2, GENEROUS)), catalog, rights(clock, data, Set.of("wire-non-display")), clock)) {
            assertEquals(DISABLED, runtime.fetch(new Plan(real.id(), request, Entitlement.Environment.LIVE),
                    () -> fail("Disabled real source asked for a token")).diagnostics().state());
            assertEquals(WRONG_SCOPE, runtime.fetch(new Plan(real.id(), request, Entitlement.Environment.HISTORICAL)).diagnostics().state());
        }
    }

    @Test
    void hostAndRequestCoordinatesAreClosedAndBounded() {
        var request = ProviderRequest.quotes(List.of(KEY));
        assertEquals("https://api.upstox.com/v3/market-quote/quotes?instrument_key=GLOBAL_INDEX%7CInvented%2050", request.uri().toASCIIString());
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.quotes(List.of("NSE_EQ|NotQualified")));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.quotes(List.of("GLOBAL_INDEX|bad?next=/")));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.feed(UPSTOX_GLOBAL_HISTORY));
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var original = route(UPSTOX_GLOBAL_QUOTE, data, true, 2, GENEROUS);
        var wrongSchema = new RoutePolicy(original.dataset(), "unknown-v2", original.instruments(), original.budgets(),
                original.responseTimeout(), original.pollInterval(), original.maxResponseBytes(), original.maxItems(),
                original.maxAttempts(), original.retryBase(), original.maxRetryDelay(), true);
        assertThrows(IllegalArgumentException.class, () -> settings(UPSTOX_GLOBAL_QUOTE, wrongSchema));
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, c) -> fail("Unexpected transport call"))) {
            var unknown = ProviderRequest.quotes(List.of("GLOBAL_INDEX|Other"));
            assertEquals(WRONG_SCOPE, runtime.fetch(plan(data, unknown)).diagnostics().state());
        }
    }

    @Test
    void quoteParserKeepsNativeClockAndUnverifiedPreviousCloseSeparate() {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var clock = new MutableClock();
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, clock, (a, b, c) -> json(QUOTE))) {
            clock.move(Duration.ofSeconds(40));
            var result = runtime.fetch(plan(data, ProviderRequest.quotes(List.of(KEY))));
            assertEquals(COMPLETE, result.diagnostics().state());
            var quote = assertInstanceOf(ProviderPayloads.Quote.class, result.items().getFirst());
            assertEquals(new BigDecimal("105.125"), quote.value());
            assertEquals(Instant.parse("2025-01-03T09:59:50Z"), quote.lastTrade().orElseThrow());
            assertEquals(NOW.minusSeconds(1), quote.generated().orElseThrow());
            assertEquals(clock.instant(), quote.received());
            assertEquals(BigDecimal.valueOf(100), quote.previousClose().orElseThrow());
            assertEquals(quote.lastTrade(), result.diagnostics().lastObserved());
        }
    }

    @Test
    void missingSourceClockAndSuccessfulEmptyRemainDistinct() {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var calls = new AtomicInteger();
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, c) -> calls.getAndIncrement() == 0
                ? json(QUOTE.replace("\"last_trade_time\":\"1735898390000\",", ""))
                : json("{\"status\":\"success\",\"data\":{}}"))) {
            var request = plan(data, ProviderRequest.quotes(List.of(KEY)));
            var partial = runtime.fetch(request);
            assertEquals(PARTIAL, partial.diagnostics().state());
            assertTrue(partial.items().getFirst().sourceTime().isEmpty());
            var empty = runtime.fetch(request);
            assertEquals(EMPTY_UNCONFIRMED, empty.diagnostics().state());
            assertTrue(empty.items().isEmpty());
            assertEquals(Optional.of(NOW), empty.diagnostics().lastSuccessfulCheck());
            assertTrue(empty.diagnostics().lastObserved().isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{\"status\":\"success\",\"data\":[]}",
        "{\"status\":\"success\",\"status\":\"error\",\"data\":{}}",
        "{\"status\":\"success\",\"data\":{}} {}",
        "{\"status\":\"success\",\"data\":{\"item\":{\"instrument_token\":\"GLOBAL_INDEX|Unrequested\",\"last_price\":42}}}"
    })
    void changedSchemasWithholdPayloadWithoutUpdatingSuccessfulCoverage(String payload) {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, c) -> json(payload))) {
            var reply = runtime.fetch(plan(data, ProviderRequest.quotes(List.of(KEY))));
            assertEquals(SCHEMA_WITHHELD, reply.diagnostics().state());
            assertTrue(reply.diagnostics().lastSuccessfulCheck().isEmpty());
            assertTrue(reply.items().isEmpty());
            assertFalse(reply.toString().contains(payload));
        }
    }

    @Test
    void historicalCandleUsesExactContractAndNeverSchedulesBackfill() {
        var data = dataset(UPSTOX_GLOBAL_HISTORY);
        var history = ProviderRequest.history(KEY, ProviderRequest.Unit.DAYS, LocalDate.parse("2025-01-01"), LocalDate.parse("2025-01-02"));
        try (var runtime = standard(UPSTOX_GLOBAL_HISTORY, data, new MutableClock(), (call, timeout, bytes) -> {
            assertEquals("/v3/historical-candle/GLOBAL_INDEX%7CInvented%2050/days/1/2025-01-02/2025-01-01", call.uri().getRawPath());
            return json("""
                    {"status":"success","data":{"candles":[["2025-01-02T00:00:00+05:30",100,107,98,102,80,0]]}}
                    """);
        })) {
            var plan = plan(data, history);
            var reply = runtime.fetch(plan);
            assertEquals(COMPLETE, reply.diagnostics().state());
            var row = assertInstanceOf(ProviderPayloads.Candle.class, reply.items().getFirst());
            assertEquals(Instant.parse("2025-01-01T18:30:00Z"), row.sourceTime().orElseThrow());
            assertEquals(BigDecimal.valueOf(102), row.close());
            assertTrue(runtime.schedule(plan, () -> Optional.of(plan), Optional::empty, ignored -> fail()).isEmpty());
            assertEquals(UNQUALIFIED, runtime.fetch(plan(data, ProviderRequest.quotes(List.of(KEY)))).diagnostics().state());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 404, 302})
    void terminalHttpStatusesDoNotRetryOrExposeBodies(int code) {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, c) ->
                response(code, "application/json", "invented-private-provider-message", null))) {
            var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
            var reply = runtime.fetch(plan);
            assertEquals(code == 401 || code == 403 ? AUTHENTICATION_FAILED : REJECTED, reply.diagnostics().state());
            assertEquals(1, reply.diagnostics().attempts());
            assertFalse(reply.toString().contains("invented-private"));
            if (code == 401 || code == 403) assertEquals(CIRCUIT_OPEN, runtime.fetch(plan).diagnostics().state());
        }
    }

    @Test
    void timeoutAndTransientRetryAreBoundedAndOpenCircuitWithoutBlockingOtherProviders() {
        var a = dataset(UPSTOX_GLOBAL_QUOTE);
        var b = dataset(SEBI_FEED);
        var clock = new MutableClock();
        var settings = new Settings(Duration.ofSeconds(1), Map.of(Family.UPSTOX, provider(2), Family.SEBI, provider(2)),
                Map.of(UPSTOX_GLOBAL_QUOTE, route(UPSTOX_GLOBAL_QUOTE, a, true, 2, GENEROUS),
                        SEBI_FEED, route(SEBI_FEED, b, true, 2, GENEROUS)));
        var calls = new AtomicInteger();
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings, catalog(a, b),
                rights(clock, a, Set.of("wire-non-display"), b), clock, (request, timeout, limit) -> {
                    assertEquals(Duration.ofMillis(200), timeout);
                    if (request.product() == SEBI_FEED) return response(200, "application/rss+xml", "<rss version=\"2.0\"><channel/></rss>", null);
                    if (calls.incrementAndGet() == 1) throw new HttpTimeoutException("invented");
                    return response(503, "application/json", "", null);
                }, clock::move)) {
            var up = plan(a, ProviderRequest.quotes(List.of(KEY)));
            assertEquals(2, runtime.fetch(up).diagnostics().attempts());
            assertEquals(CIRCUIT_OPEN, runtime.fetch(up).diagnostics().state());
            assertEquals(EMPTY_UNCONFIRMED, runtime.fetch(plan(b, ProviderRequest.feed(SEBI_FEED))).diagnostics().state());
            assertEquals(2, calls.get());
        }
    }

    @Test
    void retryAfterAndEveryAttemptCountTowardsBudgets() {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var clock = new MutableClock();
        var calls = new AtomicInteger();
        var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
        var sleeps = new ArrayList<Duration>();
        var route = route(UPSTOX_GLOBAL_QUOTE, data, true, 4, new Budget(2, Duration.ofSeconds(5)));
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings(UPSTOX_GLOBAL_QUOTE, route), catalog(data),
                rights(clock, data, Set.of("wire-non-display")), clock, (a, b, c) -> calls.incrementAndGet() == 1
                        ? response(429, "application/json", "", "2") : json(QUOTE),
                wait -> { sleeps.add(wait); clock.move(wait); })) {
            assertEquals(COMPLETE, runtime.fetch(plan).diagnostics().state());
            assertEquals(List.of(Duration.ofSeconds(2)), sleeps);
            assertEquals(THROTTLED, runtime.fetch(plan).diagnostics().state());
            assertEquals(2, calls.get());
            clock.move(Duration.ofSeconds(5));
            assertEquals(COMPLETE, runtime.fetch(plan).diagnostics().state());
        }
    }

    @Test
    void longerRetryAfterReturnsImmediatelyAndFencesSubsequentCalls() {
        var clock = new MutableClock();
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, clock, (a, b, c) ->
                response(429, "application/json", "", "Fri, 3 Jan 2025 10:15:00 GMT"))) {
            var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
            var result = runtime.fetch(plan);
            assertEquals(THROTTLED, result.diagnostics().state());
            assertEquals(Optional.of(NOW.plusSeconds(900)), result.diagnostics().retryNotBefore());
            assertEquals(0, runtime.fetch(plan).diagnostics().attempts());
        }
    }

    @Test
    void providerBudgetIsSharedAcrossLiveQuoteAndHistoricalDatasetRequests() {
        var clock = new MutableClock();
        var quote = dataset(UPSTOX_GLOBAL_QUOTE);
        var history = dataset(UPSTOX_GLOBAL_HISTORY);
        var small = new ProviderPolicy(List.of(new Budget(1, Duration.ofSeconds(5))), 2, 3, Duration.ofSeconds(2));
        var settings = new Settings(null, Map.of(Family.UPSTOX, small), Map.of(
                UPSTOX_GLOBAL_QUOTE, route(UPSTOX_GLOBAL_QUOTE, quote, true, 2, GENEROUS),
                UPSTOX_GLOBAL_HISTORY, route(UPSTOX_GLOBAL_HISTORY, history, true, 2, GENEROUS)));
        var requests = new AtomicInteger();
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog(quote, history), rights(clock, quote, Set.of("wire-non-display"), history),
                clock, (a, b, c) -> { requests.incrementAndGet(); return json(QUOTE); })) {
            assertEquals(COMPLETE, runtime.fetch(plan(quote, ProviderRequest.quotes(List.of(KEY)))).diagnostics().state());
            var day = LocalDate.parse("2025-01-02");
            var historyPlan = plan(history, ProviderRequest.history(KEY, ProviderRequest.Unit.DAYS, day, day));
            assertEquals(THROTTLED, runtime.fetch(historyPlan).diagnostics().state());
            assertEquals(1, requests.get());
        }
    }

    @Test
    void oneScheduledRegistrationPerProductAndShutdownInterruptsActiveFixture() throws Exception {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var clock = new MutableClock();
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, clock, (a, b, c) -> {
            started.countDown();
            try { TimeUnit.SECONDS.sleep(30); } finally { interrupted.countDown(); }
            return json(QUOTE);
        })) {
            var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
            var observed = new FutureTask<State>(() -> runtime.fetch(plan).diagnostics().state());
            var worker = Thread.startVirtualThread(observed);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            assertEquals(BUSY, runtime.fetch(plan).diagnostics().state());
            var scheduled = runtime.schedule(plan, () -> Optional.of(plan), Optional::empty, ignored -> {}).orElseThrow();
            assertTrue(runtime.schedule(plan, () -> Optional.of(plan), Optional::empty, ignored -> {}).isEmpty());
            runtime.close();
            assertTrue(interrupted.await(2, TimeUnit.SECONDS));
            worker.join(Duration.ofSeconds(2));
            assertEquals(CANCELLED, observed.get(2, TimeUnit.SECONDS));
            assertTrue(scheduled.isCancelled());
            assertEquals(CANCELLED, runtime.fetch(plan).diagnostics().state());
        }
    }

    @Test
    void reviewShutdownRejectsValidRssReturnedAfterTransportSwallowsInterruption() throws Exception {
        var data = dataset(PIB_PRESS_FEED);
        var entered = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var waitForShutdown = new CountDownLatch(1);
        try (var runtime = standard(PIB_PRESS_FEED, data, new MutableClock(), (request, timeout, maximum) -> {
            entered.countDown();
            try {
                if (!waitForShutdown.await(5, TimeUnit.SECONDS)) throw new AssertionError("Shutdown did not interrupt fixture");
            } catch (InterruptedException consumed) {
                interrupted.countDown();
            }
            return response(200, "application/rss+xml", """
                    <rss version="2.0"><channel><item>
                    <link>https://www.pib.gov.in/invented-publication</link>
                    <pubDate>Fri, 3 Jan 2025 09:59:00 GMT</pubDate>
                    </item></channel></rss>
                    """, null);
        })) {
            var plan = plan(data, ProviderRequest.feed(PIB_PRESS_FEED));
            var task = new FutureTask<>(() -> runtime.fetch(plan));
            Thread.startVirtualThread(task);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            runtime.close();
            assertTrue(interrupted.await(5, TimeUnit.SECONDS));
            var result = task.get(5, TimeUnit.SECONDS);
            assertAll(
                    () -> assertEquals(CANCELLED, result.diagnostics().state()),
                    () -> assertEquals(0, result.items().size()),
                    () -> assertTrue(result.diagnostics().lastSuccessfulCheck().isEmpty()),
                    () -> assertTrue(result.diagnostics().lastObserved().isEmpty()));
        } finally {
            waitForShutdown.countDown();
        }
    }

    @Test
    void cancellationDuringDecodingKeepsAnEarlierCompletedResultAndItsCoverage() throws Exception {
        var data = dataset(PIB_PRESS_FEED);
        var clock = new MutableClock();
        var decoding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var decoderCalls = new AtomicInteger();
        var plan = plan(data, ProviderRequest.feed(PIB_PRESS_FEED));
        var policy = route(PIB_PRESS_FEED, data, true, 1, GENEROUS);
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings(PIB_PRESS_FEED, policy), catalog(data),
                rights(clock, data, Set.of("wire-non-display")), clock, (request, timeout, max) -> inventedRss(), Thread::sleep,
                (request, wire, max, receipt, fields) -> {
                    var value = ProviderPayloads.decode(request, wire, max, receipt, fields);
                    if (decoderCalls.incrementAndGet() == 2) {
                        decoding.countDown();
                        awaitIgnoringInterrupt(release);
                    }
                    return value;
                })) {
            var completed = runtime.fetch(plan);
            assertEquals(COMPLETE, completed.diagnostics().state());
            assertEquals(1, completed.items().size());
            clock.move(Duration.ofSeconds(2));
            var task = new FutureTask<>(() -> runtime.fetch(plan));
            Thread.startVirtualThread(task);
            assertTrue(decoding.await(5, TimeUnit.SECONDS));
            runtime.close();
            runtime.close();
            release.countDown();

            var cancelled = task.get(5, TimeUnit.SECONDS);
            assertEquals(CANCELLED, cancelled.diagnostics().state());
            assertTrue(cancelled.items().isEmpty());
            assertEquals(completed.diagnostics().lastSuccessfulCheck(), cancelled.diagnostics().lastSuccessfulCheck());
            assertEquals(completed.diagnostics().lastObserved(), cancelled.diagnostics().lastObserved());
            assertEquals(Optional.of(NOW), completed.diagnostics().lastSuccessfulCheck());
            assertEquals(COMPLETE, completed.diagnostics().state());
            var afterClose = runtime.fetch(plan);
            assertEquals(CANCELLED, afterClose.diagnostics().state());
            assertEquals(0, afterClose.diagnostics().attempts());
            assertEquals(2, decoderCalls.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void shutdownDuringRetryDelayCannotDispatchASecondAttempt() throws Exception {
        var data = dataset(PIB_PRESS_FEED);
        var clock = new MutableClock();
        var delaying = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var plan = plan(data, ProviderRequest.feed(PIB_PRESS_FEED));
        var policy = route(PIB_PRESS_FEED, data, true, 2, GENEROUS);
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings(PIB_PRESS_FEED, policy), catalog(data),
                rights(clock, data, Set.of("wire-non-display")), clock, (request, timeout, max) -> {
                    calls.incrementAndGet();
                    return response(503, "application/json", "", null);
                }, delay -> {
                    delaying.countDown();
                    awaitIgnoringInterrupt(release);
                    clock.move(delay);
                })) {
            var task = new FutureTask<>(() -> runtime.fetch(plan));
            Thread.startVirtualThread(task);
            assertTrue(delaying.await(5, TimeUnit.SECONDS));
            runtime.close();
            release.countDown();
            var cancelled = task.get(5, TimeUnit.SECONDS);
            assertEquals(CANCELLED, cancelled.diagnostics().state());
            assertEquals(1, cancelled.diagnostics().attempts());
            assertEquals(1, calls.get());
            assertTrue(cancelled.diagnostics().lastSuccessfulCheck().isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test
    void shutdownDuringCredentialResolutionPreventsTransportAndDoesNotSpendAnAttempt() throws Exception {
        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        var clock = new MutableClock();
        var resolving = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, clock, (a, b, c) -> fail("Closed runtime dispatched"))) {
            var plan = plan(data, ProviderRequest.quotes(List.of(KEY)));
            var task = new FutureTask<>(() -> runtime.fetch(plan, () -> {
                resolving.countDown();
                awaitIgnoringInterrupt(release);
                return Optional.empty();
            }));
            Thread.startVirtualThread(task);
            assertTrue(resolving.await(5, TimeUnit.SECONDS));
            runtime.close();
            release.countDown();
            var reply = task.get(5, TimeUnit.SECONDS);
            assertEquals(CANCELLED, reply.diagnostics().state());
            assertEquals(0, reply.diagnostics().attempts());
            assertTrue(reply.items().isEmpty());
        } finally {
            release.countDown();
        }
    }

    @Test
    void activePollCancellationWithoutInterruptionFencesTheResponseAndAllowsOtherAcquisition() throws Exception {
        var data = dataset(PIB_PRESS_FEED);
        var clock = new MutableClock();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var reported = new java.util.concurrent.CompletableFuture<ProviderAcquisition.Diagnostics>();
        var plan = plan(data, ProviderRequest.feed(PIB_PRESS_FEED));
        var calls = new AtomicInteger();
        try (var runtime = standard(PIB_PRESS_FEED, data, clock, (a, b, c) -> {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
            }
            return inventedRss();
        })) {
            var poll = runtime.schedule(plan, () -> Optional.of(plan), Optional::empty, reported::complete).orElseThrow();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(poll.cancel(false));
            assertTrue(runtime.schedule(plan, () -> Optional.of(plan), Optional::empty, ignored -> fail()).isEmpty());
            release.countDown();
            var cancelled = reported.get(5, TimeUnit.SECONDS);
            assertEquals(CANCELLED, cancelled.state());
            assertTrue(cancelled.lastSuccessfulCheck().isEmpty());
            assertEquals(COMPLETE, runtime.fetch(plan).diagnostics().state());
            assertEquals(2, calls.get());
        } finally {
            release.countDown();
        }
    }

    @Test
    void shutdownFencesTwoProvidersIncludingActiveScheduledWorkAndStopsItsWorker() throws Exception {
        var pib = dataset(PIB_PRESS_FEED);
        var sebi = dataset(SEBI_FEED);
        var clock = new MutableClock();
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var reported = new java.util.concurrent.CompletableFuture<ProviderAcquisition.Diagnostics>();
        var scheduledThread = new java.util.concurrent.atomic.AtomicReference<Thread>();
        var settings = new Settings(null, Map.of(Family.PIB, provider(3), Family.SEBI, provider(3)),
                Map.of(PIB_PRESS_FEED, route(PIB_PRESS_FEED, pib, true, 1, GENEROUS),
                        SEBI_FEED, route(SEBI_FEED, sebi, true, 1, GENEROUS)));
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog(pib, sebi), rights(clock, pib, Set.of("wire-non-display"), sebi),
                clock, (request, timeout, max) -> {
                    if (request.product() == PIB_PRESS_FEED) scheduledThread.set(Thread.currentThread());
                    entered.countDown();
                    awaitIgnoringInterrupt(release);
                    return response(200, "application/rss+xml", "<rss version=\"2.0\"><channel/></rss>", null);
                })) {
            var scheduled = plan(pib, ProviderRequest.feed(PIB_PRESS_FEED));
            var poll = runtime.schedule(scheduled, () -> Optional.of(scheduled), Optional::empty, reported::complete).orElseThrow();
            var direct = new FutureTask<>(() -> runtime.fetch(plan(sebi, ProviderRequest.feed(SEBI_FEED))));
            Thread.startVirtualThread(direct);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            runtime.close();
            release.countDown();
            assertTrue(poll.isCancelled());
            var polled = reported.get(5, TimeUnit.SECONDS);
            var fetched = direct.get(5, TimeUnit.SECONDS).diagnostics();
            assertEquals(CANCELLED, polled.state());
            assertEquals(CANCELLED, fetched.state());
            assertTrue(polled.lastSuccessfulCheck().isEmpty());
            assertTrue(fetched.lastSuccessfulCheck().isEmpty());
            assertTrue(scheduledThread.get().join(Duration.ofSeconds(5)));
            assertTrue(runtime.schedule(scheduled, () -> Optional.of(scheduled), Optional::empty, ignored -> fail()).isEmpty());
        } finally {
            release.countDown();
        }
    }

    private static void awaitIgnoringInterrupt(CountDownLatch release) {
        var until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        for (long remaining = until - System.nanoTime(); remaining > 0; remaining = until - System.nanoTime()) {
            try {
                if (release.await(remaining, TimeUnit.NANOSECONDS)) return;
            } catch (InterruptedException consumed) {
                // Exercise cancellation independently of the worker thread's interrupt flag.
            }
        }
        throw new AssertionError("Fixture did not release");
    }

    private static WireResponse inventedRss() {
        return response(200, "application/rss+xml", """
                <rss version="2.0"><channel><item><link>https://pib.gov.in/invented-item</link>
                <pubDate>Fri, 3 Jan 2025 09:59:00 GMT</pubDate></item></channel></rss>
                """, null);
    }

    @Test
    void subscriberAndRuntimeRejectOversizedBodies() {
        var subscriber = new ProviderHttpTransport.BoundedBody(3);
        var cancelled = new AtomicInteger();
        subscriber.onSubscribe(new Flow.Subscription() {
            @Override public void request(long amount) { }
            @Override public void cancel() { cancelled.incrementAndGet(); }
        });
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[2])));
        subscriber.onNext(List.of(ByteBuffer.wrap(new byte[2])));
        assertEquals(1, cancelled.get());
        assertInstanceOf(ProviderHttpTransport.ResponseLimit.class, assertThrows(java.util.concurrent.CompletionException.class,
                () -> subscriber.getBody().toCompletableFuture().join()).getCause());

        var data = dataset(UPSTOX_GLOBAL_QUOTE);
        try (var runtime = standard(UPSTOX_GLOBAL_QUOTE, data, new MutableClock(), (a, b, limit) ->
                new WireResponse(200, "application/json", Optional.empty(), new byte[limit + 1]))) {
            assertEquals(RESPONSE_LIMIT, runtime.fetch(plan(data, ProviderRequest.quotes(List.of(KEY)))).diagnostics().state());
        }
    }

    @Test
    void rssDiscoveryPreservesItemPublicationWithoutFollowingLinksOrPromotingPolicy() {
        var data = dataset(PIB_PRESS_FEED);
        var body = """
                <rss version="2.0"><channel><item><title>Invented government announcement</title>
                <link>https://www.pib.gov.in/invented-document</link><guid>invented-edition</guid>
                <pubDate>Fri, 3 Jan 2025 09:55:00 GMT</pubDate></item></channel></rss>
                """;
        var calls = new AtomicInteger();
        try (var runtime = standard(PIB_PRESS_FEED, data, new MutableClock(), (request, b, c) -> {
            assertEquals("ModId=6&Lang=1&Regid=1", request.uri().getQuery());
            calls.incrementAndGet();
            return response(200, "application/rss+xml", body, null);
        })) {
            var reply = runtime.fetch(plan(data, ProviderRequest.feed(PIB_PRESS_FEED)));
            assertEquals(COMPLETE, reply.diagnostics().state());
            var publication = assertInstanceOf(ProviderPayloads.Publication.class, reply.items().getFirst());
            assertEquals(Optional.of("invented-edition"), publication.guid());
            assertEquals(Optional.of(NOW.minusSeconds(300)), publication.published());
            assertEquals(1, calls.get());
            assertFalse(reply.toString().contains("invented-document"));
        }
    }

    @Test
    void legacyCpiReaderKeepsSubgroupAndMissingInflationWithoutInventingAnActualRelease() {
        var contents = """
                {"data":[{"year":2025,"month":"January","state":"All India","sector":"Combined",
                "group":"Invented subgroup parent","subgroup":"Invented subgroup","index":103.10,"inflation":null,"status":"P"}]}
                """;
        var parsed = ProviderPayloads.readInventedLegacyCpiRows(contents.getBytes(StandardCharsets.UTF_8), 2).orElseThrow();
        assertEquals(java.time.YearMonth.of(2025, 1), parsed.getFirst().period());
        assertEquals("Combined", parsed.getFirst().population());
        assertEquals(Optional.of("Invented subgroup"), parsed.getFirst().subgroup());
        assertEquals("P", parsed.getFirst().stage());
        assertTrue(parsed.getFirst().inflation().isEmpty());
        assertTrue(ProviderPayloads.readInventedLegacyCpiRows(contents.replace("\"P\"", "\"!\"")
                .getBytes(StandardCharsets.UTF_8), 2).isEmpty());
    }

    static ProviderAcquisition standard(Product product, Dataset data, MutableClock clock, ProviderAcquisition.Transport transport) {
        return runtime(clock, data, route(product, data, true, 2, GENEROUS), Set.of("wire-non-display"), transport);
    }

    private static ProviderAcquisition runtime(MutableClock clock, Dataset data, RoutePolicy route, Set<String> permissions,
            ProviderAcquisition.Transport transport) {
        var product = Product.valueOf(data.id().name());
        return ProviderAcquisition.fixtures(settings(product, route), catalog(data), rights(clock, data, permissions), clock, transport);
    }

    static Dataset dataset(Product product) {
        return new Dataset(new DatasetId(new ProviderId(Family.SYNTHETIC, "invented-wire"), product.name()), Route.IN_MEMORY,
                Set.of(product.capability), Set.of(product.category), Qualification.QUALIFIED, "fixture-wire-contract", "fixture-transport-rights");
    }

    static Plan plan(Dataset dataset, ProviderRequest request) { return new Plan(dataset.id(), request, Entitlement.Environment.SYNTHETIC); }

    static RoutePolicy route(Product product, Dataset dataset, boolean enabled, int count, Budget budget) {
        return new RoutePolicy(dataset.id().name(), product.schema(), product.category == Category.MARKET ? Set.of(KEY) : Set.of(),
                List.of(budget), Duration.ofMillis(200), product.historical() ? null : Duration.ofSeconds(1),
                4096, 32, count, Duration.ofMillis(2), Duration.ofSeconds(4), enabled);
    }

    static ProviderPolicy provider(int failures) { return new ProviderPolicy(List.of(GENEROUS), 1, failures, Duration.ofSeconds(10)); }

    static Settings settings(Product product, RoutePolicy route) {
        return new Settings(Duration.ofSeconds(1), Map.of(product.provider(), provider(3)), Map.of(product, route));
    }

    static SourceCatalog catalog(Dataset first, Dataset... additional) {
        var all = new ArrayList<Dataset>();
        all.add(first);
        all.addAll(List.of(additional));
        return new SourceCatalog(List.of(new ProviderDefinition(first.id().provider(), Qualification.QUALIFIED, true, true)), all);
    }

    static Entitlement rights(Clock clock, Dataset first, Set<String> fields, Dataset... additional) {
        var evidence = new Entitlement.Evidence("fixture", "v1", "offline-route-only");
        var grants = new ArrayList<Entitlement.Grant>();
        var datasets = new ArrayList<Dataset>();
        datasets.add(first);
        datasets.addAll(List.of(additional));
        for (var data : datasets) {
            var acquisition = data.categories().iterator().next().name();
            grants.add(grant(data, evidence, acquisition, Operation.AUTO_ACQUIRE));
            for (var field : fields) grants.add(grant(data, evidence, field, Operation.DERIVE));
        }
        return new Entitlement(clock, Set.of(evidence), grants);
    }

    private static Entitlement.Grant grant(Dataset data, Entitlement.Evidence evidence, String field, Operation operation) {
        var scope = new Entitlement.Scope(data.id(), Route.IN_MEMORY, field, Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE,
                Entitlement.Destination.IN_MEMORY, operation, data.entitlementReference());
        return new Entitlement.Grant(operation.name() + "-" + field + "-" + data.id().name(), 1, scope, Entitlement.Effect.ALLOW,
                NOW.minusSeconds(3600), NOW.minusSeconds(3600), NOW.plusSeconds(3600), evidence, List.of());
    }

    static WireResponse json(String payload) { return response(200, "application/json", payload, null); }

    static WireResponse response(int status, String media, String payload, String retryAfter) {
        return new WireResponse(status, media, Optional.ofNullable(retryAfter), payload.getBytes(StandardCharsets.UTF_8));
    }

    static final class MutableClock extends Clock {
        private Instant now = NOW;
        synchronized void move(Duration duration) { now = now.plus(duration); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public synchronized Instant instant() { return now; }
    }
}

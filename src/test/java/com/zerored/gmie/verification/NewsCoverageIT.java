package com.zerored.gmie.verification;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.storage.FixtureDatabase;
import com.zerored.gmie.storage.FixtureJournal;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Explicit, isolated A17 probe. A pinned synthetic universe, no HTTP and no real provider credentials. */
@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
public final class NewsCoverageIT {
    private static String env(String key) {
        return Objects.requireNonNull(System.getenv("GMIE_FIXTURE_IT_VERIFICATION_" + key));
    }

    // Pause exactly once at entry to the specified fixture transport while its provider slot is held.
    private static final class Probe extends SimpleMeterRegistry implements AutoCloseable {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicBoolean pending = new AtomicBoolean(true);
        final String route;
        Probe(String route) { this.route = route; }

        @Override public Timer timer(String name, String... tags) {
            if (name.equals("gmie.verification.transport") && Arrays.asList(tags).contains(route)
                    && pending.compareAndSet(true, false)) {
                entered.countDown();
                try { assertTrue(release.await(12, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
            }
            return super.timer(name, tags);
        }
        int distinct() { return (int)get("gmie.verification.fixture.news.distinct").gauge().value(); }
    }

    public static void pressure(CountDownLatch ready,CountDownLatch finish) throws Exception {
        var database=database();
        var clock=Clock.systemUTC();
        var scenario=scenario(database,clock);
        var cohort=scenario.news.plan(clock.instant(),20);
        assertTrue(cohort.withheld().isEmpty());
        var quote=scenario.quotePlan();
        var news=new java.util.concurrent.atomic.AtomicInteger();
        var quotes=new java.util.concurrent.atomic.AtomicInteger();
        var busy=new java.util.concurrent.atomic.AtomicInteger();
        try (var owner=database.tryAcquisitionOwner().orElseThrow();
             var metrics=new Probe("no-delay");
             var worker=scenario.ingestion(clock,owner,metrics)) {
            worker.scheduleNewsCohort(scenario.providerNews().id(),() -> cohort,report -> {
                var state=report.acquisition().orElseThrow().state();
                if (state==EMPTY_UNCONFIRMED) news.incrementAndGet();
                if (state==BUSY || state==THROTTLED) busy.incrementAndGet();
            }).orElseThrow();
            worker.schedule(quote,() -> Optional.of(quote),report -> {
                var state=report.acquisition().orElseThrow().state();
                if (state==COMPLETE) quotes.incrementAndGet();
                if (state==BUSY || state==THROTTLED) busy.incrementAndGet();
            }).orElseThrow();
            ready.countDown();
            assertTrue(finish.await(100,TimeUnit.SECONDS));
            var rounds=metrics.get("gmie.verification.fixture.news.cycles").gauge().value();
            var checked=metrics.get("gmie.verification.fixture.news.last.checked").gauge().value();
            var empty=metrics.get("gmie.verification.fixture.news.last.empty").gauge().value();
            System.out.printf("GMIE03B overlap cycles=%.0f transport=%.0f empty=%.0f news=%d quotes=%d busy=%d%n",
                    rounds,checked,empty,news.get(),quotes.get(),busy.get());
            assertTrue(quotes.get()>1);
            assertTrue(rounds>=2);
            assertEquals(50,checked);
            assertEquals(50,empty);
        }
    }

    private static FixtureDatabase.Session database() {
        return FixtureDatabase.activate(new FixtureDatabase.Settings(true, Integer.parseInt(env("PORT")),
                UUID.fromString(env("INSTANCE")), env("MIGRATOR"), env("RUNTIME"), 32, 4000, Duration.ofMinutes(15), 2));
    }

    private static VerificationScenario scenario(FixtureDatabase.Session database, Clock clock) {
        var properties = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 3, 5, 10, 15, 25),
                EnumSet.allOf(GmieProperties.ResearchWindow.class), null, null);
        var settings = new VerificationSettings(clock.instant().minusSeconds(15), true, Duration.ofSeconds(1),
                Duration.ofSeconds(1), 20, "a".repeat(64), "b".repeat(64));
        var scenario = new VerificationScenario(properties, settings, clock, new FixtureJournal(database, clock));
        scenario.initialize();
        return scenario;
    }

    @Test void competitionInBothDirectionsThenRestartAtPartialCoverage() throws Exception {
        var database = database();
        var clock = Clock.systemUTC();
        var scenario = scenario(database, clock);
        var cohort = scenario.news.plan(clock.instant(), 20);
        assertTrue(cohort.withheld().isEmpty());
        assertEquals(3, cohort.requests().size());
        var quote = scenario.quotePlan();
        var dataset = scenario.providerNews().id();
        try (var owner = database.tryAcquisitionOwner().orElseThrow();
             var probe = new Probe("UPSTOX_GLOBAL_QUOTE");
             var worker = scenario.ingestion(clock, owner, probe);
             var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> worker.acquire(quote));
            var states = new ArrayBlockingQueue<ProviderAcquisition.State>(20);
            try {
                assertTrue(probe.entered.await(5, TimeUnit.SECONDS));
                worker.scheduleNewsCohort(dataset, () -> cohort, report ->
                        states.add(report.acquisition().orElseThrow().state())).orElseThrow();
                assertEquals(BUSY, states.poll(6, TimeUnit.SECONDS));
                assertEquals(0, probe.distinct());
            } finally { probe.release.countDown(); }
            assertEquals(COMPLETE, first.get(5, TimeUnit.SECONDS).acquisition().orElseThrow().state());
            assertEquals(EMPTY_UNCONFIRMED, states.poll(8, TimeUnit.SECONDS));
            assertEquals(20, probe.distinct());
        }
        try (var owner = database.tryAcquisitionOwner().orElseThrow();
             var probe = new Probe("UPSTOX_INSTRUMENT_NEWS");
             var worker = scenario.ingestion(clock, owner, probe);
             var executor = Executors.newSingleThreadExecutor()) {
            long start = System.nanoTime();
            var counts = new ArrayBlockingQueue<Integer>(32);
            var news = worker.scheduleNewsCohort(dataset, () -> cohort, report -> {
                if (report.acquisition().orElseThrow().state() == EMPTY_UNCONFIRMED) counts.add(probe.distinct());
            }).orElseThrow();
            try {
                assertTrue(probe.entered.await(8, TimeUnit.SECONDS));
                assertEquals(0, probe.distinct());
                assertEquals(BUSY, worker.acquire(quote).acquisition().orElseThrow().state());
            } finally { probe.release.countDown(); }
            var competition = executor.submit(() -> {
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (System.nanoTime() < until) Thread.onSpinWait();
            });
            for (int size : List.of(20, 40, 50)) assertEquals(size, counts.poll(10, TimeUnit.SECONDS));
            competition.get(4, TimeUnit.SECONDS);
            System.out.printf(Locale.ROOT, "GMIE03A busy=2 partial=20 restart=0 after=50 ms=%.1f%n",
                    (System.nanoTime()-start)/1e6);
            assertEquals(50, probe.get("gmie.verification.fixture.news.last.checked").gauge().value());
            assertEquals(50, probe.get("gmie.verification.fixture.news.last.empty").gauge().value());
            assertTrue(news.cancel(false));
            var quotes = new ArrayBlockingQueue<ProviderAcquisition.State>(8);
            worker.schedule(quote, () -> Optional.of(quote), report ->
                    quotes.add(report.acquisition().orElseThrow().state())).orElseThrow();
            // Respect the configured retry window following the second quote's intentional HTTP 503.
            for (var state : List.of(COMPLETE, TRANSIENT_FAILURE, COMPLETE)) {
                assertEquals(state, quotes.poll(5, TimeUnit.SECONDS));
            }
            assertEquals(50, probe.distinct());
        }
    }
}

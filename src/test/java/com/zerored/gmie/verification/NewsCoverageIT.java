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
final class NewsCoverageIT {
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

    @Test void competitionInBothDirectionsThenRestartAtPartialCoverage() throws Exception {
        var database = FixtureDatabase.activate(new FixtureDatabase.Settings(true, Integer.parseInt(env("PORT")),
                UUID.fromString(env("INSTANCE")), env("MIGRATOR"), env("RUNTIME"), 32, 4000, Duration.ofMinutes(15), 2));
        var clock = Clock.systemUTC();
        var properties = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 3, 5, 10, 15, 25),
                EnumSet.allOf(GmieProperties.ResearchWindow.class), null, null);
        var settings = new VerificationSettings(clock.instant().minusSeconds(15), true, Duration.ofSeconds(1),
                Duration.ofSeconds(1), 20, "a".repeat(64), "b".repeat(64));
        var scenario = new VerificationScenario(properties, settings, clock, new FixtureJournal(database, clock));
        scenario.initialize();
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

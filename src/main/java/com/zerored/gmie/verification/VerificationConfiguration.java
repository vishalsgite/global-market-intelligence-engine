package com.zerored.gmie.verification;

import com.zerored.gmie.acquisition.OperationalIngestion;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.storage.FixtureDatabase;
import com.zerored.gmie.storage.FixtureJournal;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("verification")
@EnableConfigurationProperties(VerificationSettings.class)
class VerificationConfiguration {
    @Bean(initMethod = "start", destroyMethod = "close")
    VerificationRuntime verificationRuntime(Environment environment, GmieProperties properties, VerificationSettings settings,
            FixtureDatabase.Session database, FixtureJournal journal, MeterRegistry meters) {
        if (!"127.0.0.1".equals(environment.getProperty("server.address")) || environment.matchesProfiles("local", "integration")) {
            throw new IllegalStateException("GMIE verification requires an isolated loopback listener");
        }
        return new VerificationRuntime(properties, settings, database, journal, meters);
    }

    @Bean
    HealthIndicator verificationOperational(VerificationRuntime runtime) {
        return () -> switch (runtime.state()) {
            case READY, PAUSED, STANDBY -> Health.up().build();
            default -> Health.outOfService().build();
        };
    }
}

final class VerificationRuntime implements AutoCloseable {
    enum State { STARTING, PAUSED, STANDBY, ACQUIRING, READY, DEGRADED, STORAGE_UNAVAILABLE, STOPPED }
    final Clock clock = Clock.systemUTC();
    final VerificationSettings settings;
    final VerificationScenario scenario;
    final GmieProperties properties;
    final MeterRegistry meters;
    private final FixtureDatabase.Session database;
    private final AtomicReference<State> state = new AtomicReference<>(State.STARTING);
    private final AtomicInteger owning = new AtomicInteger();
    private FixtureDatabase.AcquisitionOwner owner;
    private OperationalIngestion ingestion;
    private ScheduledFuture<?> quoteTask;
    private ScheduledFuture<?> newsTask;

    VerificationRuntime(GmieProperties properties, VerificationSettings settings, FixtureDatabase.Session database,
            FixtureJournal journal, MeterRegistry meters) {
        this.properties = properties;
        this.settings = settings;
        this.database = database;
        this.meters = meters;
        var now = clock.instant();
        if (settings.anchor().isBefore(now.minus(Duration.ofHours(2))) || settings.anchor().isAfter(now.plusSeconds(5))) {
            throw new IllegalArgumentException("Isolated scenario anchor is outside the supported verification interval");
        }
        scenario = new VerificationScenario(properties, settings, clock, journal);
        meters.gauge("gmie.verification.acquisition.owner", owning);
    }

    void start() {
        if (!settings.acquisitionEnabled()) { state.set(State.PAUSED); return; }
        owner = database.tryAcquisitionOwner().orElse(null);
        if (owner == null) { state.set(State.STANDBY); return; }
        owning.set(1);
        try {
            meters.timer("gmie.verification.initialization").record(scenario::initialize);
            scenario.news.advance(clock.instant());
            ingestion = scenario.ingestion(clock, owner, meters);
            state.set(State.ACQUIRING);
            quoteTask = ingestion.schedule(scenario.quotePlan(),
                    () -> ownerHeld() && !clock.instant().isBefore(settings.anchor()) ? Optional.of(scenario.quotePlan()) : Optional.empty(),
                    this::quoteCompleted).orElseThrow();
            // Every transport invocation still passes the existing current membership and scope recheck.
            var planned = scenario.news.plan(clock.instant(), settings.newsBatchSize());
            newsTask = ingestion.scheduleNewsCohort(scenario.providerNews().id(), () -> planned, this::metrics).orElseThrow();
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private boolean ownerHeld() {
        if (owner.held()) return true;
        owning.set(0);
        state.updateAndGet(value -> value == State.STOPPED ? value : State.STORAGE_UNAVAILABLE);
        return false;
    }

    private void quoteCompleted(OperationalIngestion.Report report) {
        metrics(report);
        if (!ownerHeld()) return;
        try {
            meters.timer("gmie.verification.reference.refresh").record(() -> scenario.news.advance(clock.instant()));
            boolean resolved = report.items().stream().anyMatch(item -> item.state() == OperationalIngestion.State.PERSISTED
                    || item.state() == OperationalIngestion.State.DUPLICATE);
            state.updateAndGet(value -> value == State.STOPPED ? value : resolved ? State.READY : State.DEGRADED);
        } catch (FixtureDatabase.StorageUnavailable offline) {
            state.updateAndGet(value -> value == State.STOPPED ? value : State.STORAGE_UNAVAILABLE);
            meters.counter("gmie.verification.database.failure").increment();
        } catch (IllegalStateException rejectedReference) {
            state.updateAndGet(value -> value == State.STOPPED ? value : State.DEGRADED);
            meters.counter("gmie.verification.reference.withheld").increment();
        }
    }

    private void metrics(OperationalIngestion.Report report) {
        var route = report.route().map(Enum::name).orElse("LOCAL");
        report.acquisition().ifPresent(attempt -> meters.counter("gmie.verification.wire.attempts", "route", route).increment(attempt.attempts()));
        report.items().forEach(item -> meters.counter("gmie.verification.ingestion.item", "route", route, "outcome", item.state().name()).increment());
        meters.timer("gmie.verification.ingestion.handoff", "route", route).record(report.handoffDelay());
    }

    State state() { return state.get(); }
    boolean ownsAcquisition() { return owning.get() == 1; }

    @Override public void close() {
        state.set(State.STOPPED);
        if (quoteTask != null) quoteTask.cancel(true);
        if (newsTask != null) newsTask.cancel(true);
        if (ingestion != null) ingestion.close();
        if (owner != null) owner.close();
        owning.set(0);
    }
}

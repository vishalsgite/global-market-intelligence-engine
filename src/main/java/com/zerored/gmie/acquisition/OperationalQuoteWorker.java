package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.storage.OperationalRepository.Dispatch;
import com.zerored.gmie.storage.OperationalRepository.Environment;
import com.zerored.gmie.storage.OperationalRepository.Route;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** One qualified Upstox read-only quote route. Live use requires independent operational authorizations. */
public final class OperationalQuoteWorker implements AutoCloseable {
    public enum Result { STORED, DUPLICATE, WITHHELD, DISABLED, SECRET_UNAVAILABLE, AUTHENTICATION_FAILED,
        THROTTLED, TRANSIENT_FAILURE, STORAGE_UNAVAILABLE, BUSY, CANCELLED }

    public record Settings(UUID route, Duration pollInterval, Duration connectTimeout, Duration wireTimeout, Duration leaseDuration) {
        public Settings {
            Objects.requireNonNull(route);
            bounded(pollInterval, Duration.ofSeconds(1), Duration.ofHours(1));
            bounded(connectTimeout, Duration.ofMillis(100), Duration.ofSeconds(10));
            bounded(wireTimeout, connectTimeout, Duration.ofSeconds(10));
            bounded(leaseDuration, Duration.ofSeconds(5), Duration.ofMinutes(5));
            if (leaseDuration.toSeconds() * 1000 < wireTimeout.toMillis() + 2000) {
                throw new IllegalArgumentException("The lease must cover the bounded wire attempt");
            }
        }

        private static void bounded(Duration value, Duration low, Duration high) {
            Objects.requireNonNull(value);
            if (value.compareTo(low) < 0 || value.compareTo(high) > 0) throw new IllegalArgumentException("Invalid quote worker timing");
        }
    }

    @FunctionalInterface
    public interface Credential { Optional<String> resolve(String edition); }

    @FunctionalInterface
    interface OfflineTransport {
        ProviderAcquisition.WireResponse get(ProviderRequest request, Duration timeout, int maxBytes, Optional<String> bearer)
                throws IOException, InterruptedException;
    }

    private static final int MAX_BYTES = 32_768;
    private final OperationalRepository store;
    private final Settings settings;
    private final Credential credentials;
    private final Clock clock;
    private final OfflineTransport transport;
    private final Runnable stopTransport;
    private final UUID owner = UUID.randomUUID();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(task ->
            Thread.ofPlatform().daemon().name("gmie-operational-quote").unstarted(task));
    private volatile Result state = Result.DISABLED;
    private volatile Instant nextAttempt = Instant.MIN;
    private Thread running;
    private boolean started;
    private boolean closed;

    static OperationalQuoteWorker offline(OperationalRepository store, Settings settings, Credential credentials, Clock clock,
                                          OfflineTransport transport) {
        if (store.environment() != Environment.VERIFICATION) throw new IllegalArgumentException("Offline responses require the operational verification database");
        return new OperationalQuoteWorker(store, settings, credentials, clock, transport, () -> { });
    }

    public static OperationalQuoteWorker production(OperationalRepository store, Settings settings, MountedQuoteCredential credentials,
                                                     Clock clock) {
        if (store.environment() != Environment.PRODUCTION) throw new IllegalArgumentException("Real transport requires the production installation");
        var transport = new ProviderHttpTransport(settings.connectTimeout());
        return new OperationalQuoteWorker(store, settings, credentials, clock, transport::get, transport::close);
    }

    private OperationalQuoteWorker(OperationalRepository store, Settings settings, Credential credentials, Clock clock,
                                   OfflineTransport transport, Runnable stopTransport) {
        this.store = Objects.requireNonNull(store);
        this.settings = Objects.requireNonNull(settings);
        this.credentials = Objects.requireNonNull(credentials);
        this.clock = Objects.requireNonNull(clock);
        this.transport = Objects.requireNonNull(transport);
        this.stopTransport = Objects.requireNonNull(stopTransport);
    }

    public synchronized void start() {
        if (started || closed) throw new IllegalStateException("Quote worker cannot be registered twice");
        started = true;
        scheduler.scheduleWithFixedDelay(this::poll, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
    }

    public Result state() { return state; }

    public Result poll() {
        synchronized (this) {
            if (closed) return Result.CANCELLED;
            if (running != null) return Result.BUSY;
            running = Thread.currentThread();
        }
        try {
            return record(acquire());
        } catch (OperationalRepository.Unavailable unavailable) {
            return record(Result.STORAGE_UNAVAILABLE);
        } catch (IOException failed) {
            return record(Result.TRANSIENT_FAILURE);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return record(Result.CANCELLED);
        } catch (RuntimeException malformedOrUnavailable) {
            return record(Result.WITHHELD);
        } finally {
            synchronized (this) { running = null; }
        }
    }

    private Result acquire() throws IOException, InterruptedException {
        if (clock.instant().isBefore(nextAttempt)) return Result.THROTTLED;
        var route = store.route(settings.route());
        if (route.isEmpty()) return Result.DISABLED;
        var configured = route.orElseThrow();
        var request = ProviderRequest.quotes(List.of(configured.instrument()));
        var lease = store.acquire(configured.id(), owner, settings.leaseDuration());
        if (lease.isEmpty()) return Result.BUSY;
        store.recoverVisibility(configured.id(), 64);
        var reserve = store.reserve(lease.orElseThrow(), settings.pollInterval(), settings.wireTimeout());
        if (reserve.isEmpty()) return Result.THROTTLED;
        var dispatch = reserve.orElseThrow();
        if (cancelled()) return Result.CANCELLED;
        var token = credentials.resolve(dispatch.credentialEdition()).filter(ProviderHttpTransport::validToken);
        if (token.isEmpty()) return Result.SECRET_UNAVAILABLE;
        if (!store.dispatchAllowed(dispatch) || cancelled()) return Result.CANCELLED;
        var response = transport.get(request, settings.wireTimeout(), MAX_BYTES, token);
        if (cancelled()) return Result.CANCELLED;
        if (response.status() == 401 || response.status() == 403) {
            store.authFailure(dispatch);
            return Result.AUTHENTICATION_FAILED;
        }
        if (response.status() == 429) {
            var delay = retryDelay(response.retryAfter());
            nextAttempt = clock.instant().plus(delay);
            store.throttle(dispatch, delay);
            return Result.THROTTLED;
        }
        if (response.status() >= 500) return Result.TRANSIENT_FAILURE;
        if (response.status() != 200 || response.body().length > MAX_BYTES) return Result.WITHHELD;
        var decoded = ProviderPayloads.decode(request, response, 1, clock.instant(), new ProviderPayloads.TextPermissions(false, false));
        if (decoded.state() != ProviderAcquisition.State.COMPLETE || decoded.items().size() != 1
                || !(decoded.items().getFirst() instanceof ProviderPayloads.Quote quote)
                || quote.lastTrade().isEmpty() || quote.generated().isEmpty()) return Result.WITHHELD;
        return accept(configured, dispatch, new OperationalRepository.Edition(quote.lastTrade().orElseThrow(),
                quote.generated().orElseThrow(), quote.received(), "original", Optional.empty(), Observation.Change.ORIGINAL,
                Optional.of(quote.value())));
    }

    private Duration retryDelay(Optional<String> value) {
        if (value.isEmpty() || value.orElseThrow().length() > 40) return settings.pollInterval();
        String text = value.orElseThrow();
        try {
            if (text.matches("[0-9]{1,10}")) return clamp(Duration.ofSeconds(Long.parseLong(text)));
            return clamp(Duration.between(clock.instant(), java.time.ZonedDateTime.parse(text,
                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()));
        } catch (RuntimeException invalid) {
            return settings.pollInterval();
        }
    }

    private Duration clamp(Duration delay) {
        if (delay.compareTo(Duration.ofDays(1)) > 0) return Duration.ofDays(1);
        return delay.compareTo(settings.pollInterval()) < 0 ? settings.pollInterval() : delay;
    }

    private synchronized Result accept(Route route, Dispatch dispatch, OperationalRepository.Edition edition) {
        if (cancelled()) return Result.CANCELLED;
        Admission outcome = store.append(route, dispatch, edition);
        if (outcome != Admission.STORED && outcome != Admission.DUPLICATE) return Result.WITHHELD;
        store.recoverVisibility(route.id(), 64);
        return outcome == Admission.STORED ? Result.STORED : Result.DUPLICATE;
    }

    private synchronized Result record(Result result) {
        if (closed) {
            return result == Result.STORED || result == Result.DUPLICATE ? result : Result.CANCELLED;
        }
        state = result;
        return result;
    }

    private synchronized boolean cancelled() { return closed || Thread.currentThread().isInterrupted(); }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        state = Result.CANCELLED;
        if (running != null) running.interrupt();
        scheduler.shutdownNow();
        stopTransport.run();
    }
}

package com.zerored.gmie.acquisition;

import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.Resolution;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/** Bounded single-process HTTP lifecycle. Real requests still require existing, independently closed gates. */
public final class ProviderAcquisition implements AutoCloseable {
    public enum State {
        COMPLETE, PARTIAL, EMPTY_UNCONFIRMED, UNCONFIGURED, LICENSING_BLOCKED, DISABLED, UNQUALIFIED,
        UNAUTHORIZED, WRONG_SCOPE, BUSY, THROTTLED, CIRCUIT_OPEN, AUTHENTICATION_FAILED, REJECTED,
        TRANSIENT_FAILURE, SCHEMA_WITHHELD, RESPONSE_LIMIT, CANCELLED
    }

    public record Budget(int requests, Duration window) {
        public Budget {
            if (requests < 1 || requests > 2048 || !bounded(window, Duration.ofSeconds(1), Duration.ofHours(1))) {
                throw new IllegalArgumentException("Invalid local request budget");
            }
        }
    }

    public record ProviderPolicy(List<Budget> budgets, int concurrency, int failureThreshold, Duration cooldown) {
        public ProviderPolicy {
            budgets = checkedBudgets(budgets);
            if (concurrency < 1 || concurrency > 4 || failureThreshold < 1 || failureThreshold > 8
                    || !bounded(cooldown, Duration.ofSeconds(1), Duration.ofHours(1))) {
                throw new IllegalArgumentException("Invalid provider isolation settings");
            }
        }
    }

    public record RoutePolicy(String dataset, String schema, Set<String> instruments, List<Budget> budgets,
            Duration responseTimeout, Duration pollInterval, int maxResponseBytes, int maxItems,
            int maxAttempts, Duration retryBase, Duration maxRetryDelay, boolean enabled) {
        public RoutePolicy {
            dataset = SourceCatalog.identifier(dataset);
            schema = SourceCatalog.identifier(schema);
            instruments = Set.copyOf(instruments == null ? Set.of() : instruments);
            instruments.forEach(ProviderRequest::checkGlobalKey);
            budgets = checkedBudgets(budgets);
            if (instruments.size() > 64 || !bounded(responseTimeout, Duration.ofMillis(50), Duration.ofSeconds(30))
                    || pollInterval != null && !bounded(pollInterval, Duration.ofSeconds(1), Duration.ofHours(24))
                    || maxResponseBytes < 128 || maxResponseBytes > 1_048_576 || maxItems < 1 || maxItems > 512
                    || maxAttempts < 1 || maxAttempts > 4 || !bounded(retryBase, Duration.ofMillis(1), Duration.ofSeconds(30))
                    || !bounded(maxRetryDelay, retryBase, Duration.ofSeconds(30))) {
                throw new IllegalArgumentException("Invalid bounded acquisition route settings");
            }
        }
    }

    public record Settings(Duration connectionTimeout, Map<Family, ProviderPolicy> providers, Map<Product, RoutePolicy> routes) {
        public Settings {
            connectionTimeout = connectionTimeout == null ? Duration.ofSeconds(3) : connectionTimeout;
            providers = Map.copyOf(providers == null ? Map.of() : providers);
            routes = Map.copyOf(routes == null ? Map.of() : routes);
            if (!bounded(connectionTimeout, Duration.ofMillis(50), Duration.ofSeconds(10))
                    || providers.containsKey(Family.SYNTHETIC)) {
                throw new IllegalArgumentException("Invalid acquisition configuration");
            }
            var datasets = new HashSet<String>();
            for (var item : routes.entrySet()) {
                var product = item.getKey();
                var route = item.getValue();
                boolean market = product.category == SourceCatalog.Category.MARKET;
                if (!providers.containsKey(product.provider()) || !route.schema().equals(product.schema())
                        || market == route.instruments().isEmpty() || product.historical() && route.pollInterval() != null
                        || !datasets.add(product.provider().name() + ":" + route.dataset())) {
                    throw new IllegalArgumentException("Unsupported provider, schema, instrument scope or historical schedule");
                }
            }
        }
    }

    public record Plan(DatasetId dataset, ProviderRequest request, Entitlement.Environment environment) {
        public Plan {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(request);
            Objects.requireNonNull(environment);
        }
    }

    public record Diagnostics(State state, int attempts, Optional<Instant> lastSuccessfulCheck,
            Optional<Instant> lastObserved, Optional<Instant> retryNotBefore) { }

    /** Typed fields admitted for transient non-display use. Wire bytes never become output. */
    public record Result(Diagnostics diagnostics, List<ProviderPayloads.Item> items) {
        public Result { items = List.copyOf(items); }
        @Override public String toString() { return "ProviderResult[" + diagnostics + ", items=" + items.size() + "]"; }
    }

    @FunctionalInterface
    public interface Transport {
        WireResponse get(ProviderRequest request, Duration timeout, int maximumBytes) throws IOException, InterruptedException;
    }

    public record WireResponse(int status, String contentType, Optional<String> retryAfter, byte[] body) {
        public WireResponse {
            Objects.requireNonNull(contentType);
            Objects.requireNonNull(retryAfter);
            Objects.requireNonNull(body);
        }
        @Override public String toString() { return "WireResponse[status=" + status + "]"; }
    }

    @FunctionalInterface
    interface Delay { void waitFor(Duration delay) throws InterruptedException; }

    private static final class Lane {
        final List<Budget> budgets;
        final ArrayDeque<Instant> attempts = new ArrayDeque<>();
        int inFlight;
        int failures;
        Instant retryAt = Instant.MIN;
        Instant circuitUntil = Instant.MIN;
        Optional<Instant> checked = Optional.empty();
        Optional<Instant> observed = Optional.empty();

        Lane(List<Budget> budgets) { this.budgets = budgets; }

        boolean hasBudget(Instant now) {
            var longest = budgets.stream().map(Budget::window).max(Duration::compareTo).orElseThrow();
            while (!attempts.isEmpty() && !attempts.peekFirst().isAfter(now.minus(longest))) attempts.removeFirst();
            return budgets.stream().allMatch(budget -> attempts.stream()
                    .filter(at -> at.isAfter(now.minus(budget.window()))).count() < budget.requests());
        }
    }

    private final Settings settings;
    private final SourceCatalog catalog;
    private final Entitlement rights;
    private final Clock clock;
    private final Optional<Transport> fixture;
    private final Delay delay;
    private final Optional<ProviderHttpTransport> http;
    private final Map<Family, Lane> providers = new EnumMap<>(Family.class);
    private final Map<Product, Lane> routes = new EnumMap<>(Product.class);
    private final Map<Product, ScheduledFuture<?>> schedules = new EnumMap<>(Product.class);
    private final Set<Thread> running = new HashSet<>();
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(4,
            Thread.ofPlatform().daemon().name("gmie-acquisition-", 0).factory());
    private boolean closed;

    public static ProviderAcquisition dormant(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock) {
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.empty(), Thread::sleep);
    }

    public static ProviderAcquisition fixtures(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport) {
        return fixtureRuntime(settings, catalog, rights, clock, transport, Thread::sleep);
    }

    static ProviderAcquisition fixtureRuntime(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport, Delay delay) {
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.of(transport), delay);
    }

    private ProviderAcquisition(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Optional<Transport> fixture, Delay delay) {
        this.settings = Objects.requireNonNull(settings);
        this.catalog = Objects.requireNonNull(catalog);
        this.rights = Objects.requireNonNull(rights);
        this.clock = Objects.requireNonNull(clock);
        this.fixture = fixture;
        this.delay = delay;
        this.http = fixture.isEmpty() ? Optional.of(new ProviderHttpTransport(settings.connectionTimeout())) : Optional.empty();
        settings.providers().forEach((key, policy) -> providers.put(key, new Lane(policy.budgets())));
        settings.routes().forEach((key, policy) -> routes.put(key, new Lane(policy.budgets())));
        scheduler.setRemoveOnCancelPolicy(true);
    }

    public Resolution sourceStatus(DatasetId id, SourceCatalog.Capability capability) {
        return catalog.resolve(id, capability, false).resolution();
    }

    Instant fixtureTime() { return clock.instant(); }

    boolean fixtureQuoteAllowed(Plan plan) {
        return fixture.isPresent() && plan.dataset().provider().synthetic()
                && plan.environment() == Entitlement.Environment.SYNTHETIC && plan.request().product() == Product.UPSTOX_GLOBAL_QUOTE;
    }

    synchronized boolean canNormalize(Plan plan) {
        if (closed || Thread.currentThread().isInterrupted()) return false;
        var product = plan.request().product();
        return authorize(plan, settings.routes().get(product)).isEmpty()
                && catalog.resolve(plan.dataset(), product.capability, true).dataset()
                        .filter(dataset -> permits(dataset, plan.environment(), product.category.name(), Operation.DERIVE)).isPresent();
    }

    public Result fetch(Plan plan) { return fetch(plan, Optional.empty()); }

    /** The token resolver is invoked only after all actual request gates pass. */
    public Result fetch(Plan plan, java.util.function.Supplier<Optional<String>> bearer) {
        return fetch(plan, Optional.of(bearer));
    }

    private Result fetch(Plan plan, Optional<java.util.function.Supplier<Optional<String>>> bearer) {
        var product = plan.request().product();
        var route = settings.routes().get(product);
        var refused = authorize(plan, route);
        if (refused.isPresent()) return result(product, refused.orElseThrow(), 0, List.of());
        synchronized (this) {
            if (closed || Thread.currentThread().isInterrupted()) return result(product, State.CANCELLED, 0, List.of());
            var provider = providers.get(product.provider());
            if (provider.inFlight >= settings.providers().get(product.provider()).concurrency()
                    || routes.get(product).inFlight != 0 || !running.add(Thread.currentThread())) {
                return result(product, State.BUSY, 0, List.of());
            }
            provider.inFlight++;
            routes.get(product).inFlight++;
        }
        try {
            return perform(plan, route, bearer);
        } finally {
            synchronized (this) {
                providers.get(product.provider()).inFlight--;
                routes.get(product).inFlight--;
                running.remove(Thread.currentThread());
            }
        }
    }

    private Optional<State> authorize(Plan plan, RoutePolicy route) {
        var product = plan.request().product();
        var fixtureRun = fixture.isPresent();
        var environment = fixtureRun ? Entitlement.Environment.SYNTHETIC
                : product.historical() ? Entitlement.Environment.HISTORICAL : Entitlement.Environment.LIVE;
        if (plan.environment() != environment || plan.dataset().provider().synthetic() != fixtureRun
                || !fixtureRun && plan.dataset().provider().family() != product.provider()) return Optional.of(State.WRONG_SCOPE);
        var lookup = catalog.resolve(plan.dataset(), product.capability, true);
        if (lookup.resolution() != Resolution.RESOLVED) return Optional.of(switch (lookup.resolution()) {
            case LICENSING_BLOCKED -> State.LICENSING_BLOCKED;
            case PROVIDER_DISABLED -> State.DISABLED;
            case PROVIDER_UNREGISTERED, DATASET_UNSUPPORTED -> State.UNCONFIGURED;
            default -> State.UNQUALIFIED;
        });
        if (route == null || !route.dataset().equals(plan.dataset().name())) return Optional.of(State.UNCONFIGURED);
        if (!route.enabled()) return Optional.of(State.DISABLED);
        var dataset = lookup.dataset().orElseThrow();
        if (!dataset.categories().contains(product.category) || !fixtureRun && (!route.schema().equals(dataset.definitionVersion())
                || dataset.route() != product.route())
                || product.category == SourceCatalog.Category.MARKET && !route.instruments().containsAll(plan.request().keys())) {
            return Optional.of(State.WRONG_SCOPE);
        }
        if (!permits(dataset, environment, product.category.name(), Operation.AUTO_ACQUIRE)
                || !permits(dataset, environment, "wire-non-display", Operation.DERIVE)
                || !plan.request().stillAuthorized()) return Optional.of(State.UNAUTHORIZED);
        return Optional.empty();
    }

    private boolean permits(SourceCatalog.Dataset dataset, Entitlement.Environment environment, String artifact, Operation operation) {
        var synthetic = environment == Entitlement.Environment.SYNTHETIC;
        var scope = new Entitlement.Scope(dataset.id(), dataset.route(), artifact, environment,
                synthetic ? Entitlement.Purpose.FIXTURE : Entitlement.Purpose.OPERATIONS,
                synthetic ? Entitlement.Destination.IN_MEMORY : Entitlement.Destination.INTERNAL,
                operation, dataset.entitlementReference());
        return rights.evaluate(Entitlement.Request.withoutRetention(scope)).allowed();
    }

    private Result perform(Plan plan, RoutePolicy policy, Optional<java.util.function.Supplier<Optional<String>>> bearer) {
        var request = plan.request();
        var product = request.product();
        var attempts = 0;
        try {
            for (int retry = 0; retry < policy.maxAttempts(); retry++) {
                var refused = authorize(plan, policy).or(() -> admit(product));
                if (refused.isPresent()) return result(product, refused.orElseThrow(), attempts, List.of());
                Optional<String> credential;
                try {
                    credential = fixture.isPresent() || !product.requiresToken() ? Optional.empty()
                            : bearer.flatMap(java.util.function.Supplier::get);
                } catch (RuntimeException unavailable) {
                    isolateAuthentication(product);
                    return result(product, State.AUTHENTICATION_FAILED, attempts, List.of());
                }
                if (fixture.isEmpty() && product.requiresToken() && credential.filter(ProviderHttpTransport::validToken).isEmpty()) {
                    return result(product, State.AUTHENTICATION_FAILED, attempts, List.of());
                }
                attempts++;
                State state;
                Optional<Instant> remoteDelay = Optional.empty();
                try {
                    var response = fixture.isPresent() ? fixture.orElseThrow().get(request, policy.responseTimeout(), policy.maxResponseBytes())
                            : http.orElseThrow().get(request, policy.responseTimeout(), policy.maxResponseBytes(), credential);
                    var receipt = clock.instant();
                    if (response.status() >= 200 && response.status() < 300) {
                        if (response.body().length > policy.maxResponseBytes()) return result(product, State.RESPONSE_LIMIT, attempts, List.of());
                        var processing = authorize(plan, policy);
                        if (processing.isPresent()) return result(product, processing.orElseThrow(), attempts, List.of());
                        var dataset = catalog.resolve(plan.dataset(), product.capability, true).dataset().orElseThrow();
                        var textPermissions = new ProviderPayloads.TextPermissions(
                                permits(dataset, plan.environment(), "news-headline", Operation.DERIVE),
                                permits(dataset, plan.environment(), "news-summary", Operation.DERIVE));
                        var decoded = ProviderPayloads.decode(request, response, policy.maxItems(), receipt, textPermissions);
                        success(product, decoded);
                        return result(product, decoded.state(), attempts, decoded.items());
                    }
                    state = status(response.status());
                    if (state == State.THROTTLED || state == State.TRANSIENT_FAILURE) {
                        remoteDelay = response.retryAfter().flatMap(value -> retryAfter(value, clock.instant()));
                    }
                } catch (ProviderHttpTransport.ResponseLimit ignored) {
                    return result(product, State.RESPONSE_LIMIT, attempts, List.of());
                } catch (IOException ignored) {
                    state = State.TRANSIENT_FAILURE;
                } catch (ProviderPayloads.InvalidPayload ignored) {
                    return result(product, State.SCHEMA_WITHHELD, attempts, List.of());
                }
                if (state == State.AUTHENTICATION_FAILED) {
                    isolateAuthentication(product);
                    return result(product, state, attempts, List.of());
                }
                if (state != State.TRANSIENT_FAILURE && state != State.THROTTLED) return result(product, state, attempts, List.of());
                var now = clock.instant();
                var localDelay = jitter(policy, retry);
                var retryAt = remoteDelay.orElse(now.plus(localDelay));
                if (retryAt.isBefore(now.plus(localDelay))) retryAt = now.plus(localDelay);
                failure(product, state, retryAt);
                var wait = Duration.between(now, retryAt);
                if (retry + 1 >= policy.maxAttempts() || wait.compareTo(policy.maxRetryDelay()) > 0) {
                    return result(product, state, attempts, List.of());
                }
                delay.waitFor(wait);
            }
            throw new IllegalStateException("Unreachable acquisition retry state");
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return result(product, State.CANCELLED, attempts, List.of());
        }
    }

    private synchronized Optional<State> admit(Product product) {
        if (closed || Thread.currentThread().isInterrupted()) return Optional.of(State.CANCELLED);
        var now = clock.instant();
        var provider = providers.get(product.provider());
        var route = routes.get(product);
        if (now.isBefore(provider.circuitUntil)) return Optional.of(State.CIRCUIT_OPEN);
        if (now.isBefore(provider.retryAt) || now.isBefore(route.retryAt) || !provider.hasBudget(now) || !route.hasBudget(now)) {
            return Optional.of(State.THROTTLED);
        }
        provider.attempts.addLast(now);
        route.attempts.addLast(now);
        return Optional.empty();
    }

    private synchronized void success(Product product, ProviderPayloads.Decoded decoded) {
        providers.get(product.provider()).failures = 0;
        var route = routes.get(product);
        route.checked = Optional.of(decoded.received());
        decoded.items().stream().flatMap(item -> item.sourceTime().stream()).max(Instant::compareTo)
                .filter(value -> route.observed.filter(previous -> !value.isAfter(previous)).isEmpty())
                .ifPresent(value -> route.observed = Optional.of(value));
    }

    private synchronized void failure(Product product, State state, Instant retryAt) {
        var route = routes.get(product);
        route.retryAt = retryAt;
        var provider = providers.get(product.provider());
        if (state == State.THROTTLED && retryAt.isAfter(provider.retryAt)) provider.retryAt = retryAt;
        if (state == State.TRANSIENT_FAILURE && ++provider.failures >= settings.providers().get(product.provider()).failureThreshold()) {
            provider.circuitUntil = clock.instant().plus(settings.providers().get(product.provider()).cooldown());
            provider.failures = 0;
        }
    }

    private synchronized void isolateAuthentication(Product product) {
        providers.get(product.provider()).circuitUntil = clock.instant().plus(settings.providers().get(product.provider()).cooldown());
    }

    private synchronized Result result(Product product, State state, int attempts, List<ProviderPayloads.Item> items) {
        var route = routes.get(product);
        if (route == null) return new Result(new Diagnostics(state, attempts, Optional.empty(), Optional.empty(), Optional.empty()), items);
        var provider = providers.get(product.provider());
        var retry = java.util.stream.Stream.of(route.retryAt, provider.retryAt, provider.circuitUntil)
                .filter(value -> value.isAfter(clock.instant())).max(Instant::compareTo);
        return new Result(new Diagnostics(state, attempts, route.checked, route.observed, retry), items);
    }

    /** Fixed delay, bounded to one active registration per product. Historical work is explicitly requested. */
    public synchronized Optional<ScheduledFuture<?>> schedule(Plan registration, java.util.function.Supplier<Optional<Plan>> next,
            java.util.function.Supplier<Optional<String>> bearer, java.util.function.Consumer<Diagnostics> monitor) {
        var product = registration.request().product();
        var route = settings.routes().get(product);
        var current = schedules.get(product);
        if (closed || route == null || route.pollInterval() == null || current != null && !current.isDone()
                || authorize(registration, route).isPresent()) return Optional.empty();
        var future = scheduler.scheduleWithFixedDelay(() -> {
            var outcome = next.get().filter(plan -> plan.dataset().equals(registration.dataset())
                    && plan.request().product() == product && plan.environment() == registration.environment())
                    .map(plan -> fetch(plan, bearer)).orElseGet(() -> result(product, State.WRONG_SCOPE, 0, List.of()));
            monitor.accept(outcome.diagnostics());
        }, 0, route.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        schedules.put(product, future);
        return Optional.of(future);
    }

    @Override public synchronized void close() {
        closed = true;
        schedules.values().forEach(task -> task.cancel(true));
        scheduler.shutdownNow();
        running.stream().filter(thread -> thread != Thread.currentThread()).forEach(Thread::interrupt);
        http.ifPresent(ProviderHttpTransport::close);
    }

    private static State status(int code) {
        if (code == 401 || code == 403) return State.AUTHENTICATION_FAILED;
        if (code == 429) return State.THROTTLED;
        if (code == 408 || code == 500 || code == 502 || code == 503 || code == 504) return State.TRANSIENT_FAILURE;
        return State.REJECTED;
    }

    private static Optional<Instant> retryAfter(String value, Instant now) {
        if (value.length() > 60) return Optional.empty();
        try {
            if (value.matches("[0-9]{1,10}")) return Optional.of(now.plusSeconds(Long.parseLong(value)));
            return Optional.of(ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (java.time.DateTimeException ignored) {
            return Optional.empty();
        }
    }

    private static Duration jitter(RoutePolicy policy, int step) {
        long maximum = policy.maxRetryDelay().toMillis();
        long target = Math.min(maximum, policy.retryBase().multipliedBy(1L << step).toMillis());
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(Math.max(1, target / 2), target + 1));
    }

    private static List<Budget> checkedBudgets(List<Budget> budgets) {
        var copy = List.copyOf(budgets == null ? List.of() : budgets);
        if (copy.isEmpty() || copy.size() > 4) throw new IllegalArgumentException("Invalid number of rate budgets");
        return copy;
    }

    private static boolean bounded(Duration value, Duration min, Duration max) {
        return value != null && value.compareTo(min) >= 0 && value.compareTo(max) <= 0;
    }
}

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
import java.util.concurrent.Delayed;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Bounded single-process HTTP lifecycle. Real requests still require existing, independently closed gates. */
public final class ProviderAcquisition implements AutoCloseable {
    public enum State {
        COMPLETE, PARTIAL, EMPTY_UNCONFIRMED, UNCONFIGURED, LICENSING_BLOCKED, DISABLED, UNQUALIFIED,
        UNAUTHORIZED, WRONG_SCOPE, BUSY, THROTTLED, CIRCUIT_OPEN, AUTHENTICATION_FAILED, REJECTED,
        TRANSIENT_FAILURE, SCHEMA_WITHHELD, RESPONSE_LIMIT, CALLBACK_FAILED, CANCELLED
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

    public record Plan(DatasetId dataset, ProviderRequest request, Entitlement.Environment environment,
                       Optional<GlobalMarketRoute> market) {
        public Plan(DatasetId dataset, ProviderRequest request, Entitlement.Environment environment) {
            this(dataset, request, environment, Optional.empty());
        }

        public Plan {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(request);
            Objects.requireNonNull(environment);
            Objects.requireNonNull(market);
        }
    }

    public record Diagnostics(State state, int attempts, Optional<Instant> lastSuccessfulCheck,
            Optional<Instant> lastObserved, Optional<Instant> retryNotBefore) { }

    /** Typed fields admitted for transient non-display use. Wire bytes never become output. */
    public record Result(Diagnostics diagnostics, List<ProviderPayloads.Item> items,
                         Optional<ProviderPayloads.NewsPage> newsPage) {
        public Result(Diagnostics diagnostics, List<ProviderPayloads.Item> items) {
            this(diagnostics, items, Optional.empty());
        }
        public Result { items = List.copyOf(items); }
        @Override public String toString() { return "ProviderResult[" + diagnostics + ", items=" + items.size() + "]"; }
    }

    /** One local handoff from the acquisition lane. Only this runtime can issue it. */
    final class Handoff {
        private final Plan plan;
        private final Result accepted;
        private final Optional<Poll> poll;
        private final Instant offeredAt;

        private Handoff(Plan plan, Result accepted, Optional<Poll> poll) {
            this.plan = plan;
            this.accepted = accepted;
            this.poll = poll;
            this.offeredAt = clock.instant();
        }

        Plan plan() { return plan; }
        Result accepted() { return accepted; }
        Instant offeredAt() { return offeredAt; }

        Optional<State> blocked(Entitlement.Operation operation, String artifact) {
            var route = settings.routes().get(plan.request().product());
            var problem = recheck(plan, route, poll);
            if (problem.isPresent()) return problem;
            var product = plan.request().product();
            var dataset = catalog.resolve(plan.dataset(), product.capability, true).dataset().orElseThrow();
            if (!permits(dataset, plan.environment(), artifact, operation)) return Optional.of(State.UNAUTHORIZED);
            // This is the durable dispatch boundary. Work admitted here may finish before close returns to the caller.
            return cancelled(poll) ? Optional.of(State.CANCELLED) : Optional.empty();
        }
    }

    Handoff acquireForIngestion(Plan plan) {
        return new Handoff(plan, fetch(plan), Optional.empty());
    }

    boolean fixtureOnly() { return fixture.isPresent(); }

    boolean openForLocalAdmission() { return !cancelled(Optional.empty()); }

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

    @FunctionalInterface
    interface Decoder {
        ProviderPayloads.Decoded decode(ProviderRequest request, WireResponse response, int maximum, Instant received,
                ProviderPayloads.TextPermissions fields);
    }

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

    private final Map<Product, ProviderQualification> qualifications;
    private final Settings settings;
    private final SourceCatalog catalog;
    private final Entitlement rights;
    private final Clock clock;
    private final Optional<Transport> fixture;
    private final Delay delay;
    private final Decoder decoder;
    private final Optional<io.micrometer.core.instrument.MeterRegistry> meters;
    private final Optional<ProviderHttpTransport> http;
    private final Map<Family, Lane> providers = new EnumMap<>(Family.class);
    private final Map<Product, Lane> routes = new EnumMap<>(Product.class);
    private final Map<Product, Poll> schedules = new EnumMap<>(Product.class);
    private final Set<Thread> running = new HashSet<>();
    private final ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(4,
            Thread.ofPlatform().daemon().name("gmie-acquisition-", 0).factory());
    private boolean closed;

    public static ProviderAcquisition dormant(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock) {
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.empty(), Thread::sleep, ProviderPayloads::decode);
    }

    public static ProviderAcquisition fixtures(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport) {
        return fixtureRuntime(settings, catalog, rights, clock, transport, Thread::sleep);
    }

    public static ProviderAcquisition fixtures(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport, io.micrometer.core.instrument.MeterRegistry meters) {
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.of(transport), Thread::sleep,
                (request, response, maximum, receipt, permissions) -> meters.timer("gmie.verification.parsing", "route", request.product().name())
                        .record(() -> ProviderPayloads.decode(request, response, maximum, receipt, permissions)), Optional.of(meters));
    }

    static ProviderAcquisition fixtureRuntime(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport, Delay delay) {
        return fixtureRuntime(settings, catalog, rights, clock, transport, delay, ProviderPayloads::decode);
    }

    static ProviderAcquisition fixtureRuntime(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Transport transport, Delay delay, Decoder decoder) {
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.of(transport), delay, decoder);
    }

    private ProviderAcquisition(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Optional<Transport> fixture, Delay delay, Decoder decoder) {
        this(settings, catalog, rights, clock, fixture, delay, decoder, Optional.empty());
    }

    private ProviderAcquisition(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Optional<Transport> fixture, Delay delay, Decoder decoder, Optional<io.micrometer.core.instrument.MeterRegistry> meters) {
        this(settings, catalog, rights, clock, fixture, delay, decoder, meters, Map.of());
    }

    /** A single bounded runtime owns the account budget across all configured market routes. */
    public static ProviderAcquisition qualifiedFixtures(Settings settings, SourceCatalog catalog, Entitlement rights,
            Clock clock, Transport transport, Map<Product, ProviderQualification> qualifications) {
        if (qualifications.isEmpty() || !settings.routes().keySet().equals(qualifications.keySet())) {
            throw new IllegalArgumentException("Each configured product requires independent authority");
        }
        var directory = qualifications.get(Product.UPSTOX_GLOBAL_MASTER);
        if (directory == null && !qualifications.keySet().equals(Set.of(Product.UPSTOX_INSTRUMENT_NEWS))) {
            throw new IllegalArgumentException("Missing independent directory authority");
        }
        var account = qualifications.values().iterator().next().scope().account();
        qualifications.forEach((product, permission) -> {
            var route = settings.routes().get(product);
            var scope = permission.scope();
            // The news route takes its listing set from the effective membership proof, never a global directory.
            boolean news = product == Product.UPSTOX_INSTRUMENT_NEWS;
            if (product != scope.product() || !scope.account().equals(account)
                    || !news && (!scope.instruments().equals(route.instruments())
                        || !directory.scope().instruments().containsAll(scope.instruments()))
                    || !scope.dataset().id().name().equals(route.dataset())
                    || !news && product.category != SourceCatalog.Category.MARKET || product.provider() != Family.UPSTOX) {
                throw new IllegalArgumentException("Mismatched account or product permission");
            }
            // Polling can advance only on complete coverage in one bounded response.
            if (product == Product.UPSTOX_GLOBAL_QUOTE) {
                ProviderRequest.quotes(List.copyOf(scope.instruments()));
                if (route.maxItems() < scope.instruments().size()) {
                    throw new IllegalArgumentException("Quote scope exceeds response capacity");
                }
            }
        });
        return new ProviderAcquisition(settings, catalog, rights, clock, Optional.of(transport), Thread::sleep,
                ProviderPayloads::decode, Optional.empty(), qualifications);
    }

    ProviderQualification qualification(Product product) { return qualifications.get(product); }

    private ProviderAcquisition(Settings settings, SourceCatalog catalog, Entitlement rights, Clock clock,
            Optional<Transport> fixture, Delay delay, Decoder decoder, Optional<io.micrometer.core.instrument.MeterRegistry> meters,
            Map<Product, ProviderQualification> qualifications) {
        this.qualifications = Map.copyOf(qualifications);
        this.meters = meters;
        this.settings = Objects.requireNonNull(settings);
        this.catalog = Objects.requireNonNull(catalog);
        this.rights = Objects.requireNonNull(rights);
        this.clock = Objects.requireNonNull(clock);
        this.fixture = fixture;
        this.delay = Objects.requireNonNull(delay);
        this.decoder = Objects.requireNonNull(decoder);
        this.http = fixture.isEmpty() ? Optional.of(new ProviderHttpTransport(settings.connectionTimeout())) : Optional.empty();
        settings.providers().forEach((key, policy) -> {
            var budgets = new java.util.ArrayList<>(policy.budgets());
            if (key == Family.UPSTOX && !this.qualifications.isEmpty()) {
                // Apply the standard ceilings conservatively across the entire account, including retries.
                budgets.add(new Budget(50, Duration.ofSeconds(1)));
                budgets.add(new Budget(500, Duration.ofMinutes(1)));
                budgets.add(new Budget(2000, Duration.ofMinutes(30)));
            }
            providers.put(key, new Lane(List.copyOf(budgets)));
        });
        settings.routes().forEach((key, policy) -> routes.put(key, new Lane(policy.budgets())));
        scheduler.setRemoveOnCancelPolicy(true);
    }

    public Resolution sourceStatus(DatasetId id, SourceCatalog.Capability capability) {
        return catalog.resolve(id, capability, false).resolution();
    }

    boolean newsStorageAllowed(Plan plan, SourceCatalog.Dataset dataset, ProviderPayloads.TextPermissions projection) {
        if (!projection.equals(textPermissions(plan, dataset))) return false;
        for (var op : List.of(Operation.FINGERPRINT, Operation.RESEARCH)) {
            if (projection.headline() && !permits(dataset, plan.environment(), "news-headline", op)
                    || projection.summary() && !permits(dataset, plan.environment(), "news-summary", op)) return false;
        }
        return true;
    }

    boolean newsCapacity(int pageSize) {
        var route = settings.routes().get(Product.UPSTOX_INSTRUMENT_NEWS);
        return route != null && route.maxItems() >= pageSize;
    }

    Instant fixtureTime() { return clock.instant(); }

    boolean fixtureQuoteAllowed(Plan plan) {
        return qualifications.isEmpty() && plan.market().isEmpty() && fixture.isPresent() && plan.dataset().provider().synthetic()
                && plan.environment() == Entitlement.Environment.SYNTHETIC && plan.request().product() == Product.UPSTOX_GLOBAL_QUOTE;
    }

    synchronized boolean canNormalize(Plan plan) {
        if (closed || Thread.currentThread().isInterrupted()) return false;
        var product = plan.request().product();
        return authorize(plan, settings.routes().get(product)).isEmpty()
                && catalog.resolve(plan.dataset(), product.capability, true).dataset()
                        .filter(dataset -> permits(dataset, plan.environment(), product.category.name(), Operation.DERIVE)).isPresent();
    }

    public Result fetch(Plan plan) { return fetch(plan, Optional.empty(), Optional.empty()); }

    /** The token resolver is invoked only after all actual request gates pass. */
    public Result fetch(Plan plan, java.util.function.Supplier<Optional<String>> bearer) {
        return fetch(plan, Optional.of(bearer), Optional.empty());
    }

    private Result fetch(Plan plan, Optional<java.util.function.Supplier<Optional<String>>> bearer, Optional<Poll> poll) {
        var product = plan.request().product();
        var route = settings.routes().get(product);
        var refused = recheck(plan, route, poll);
        if (refused.isPresent()) return finish(product, poll, refused.orElseThrow(), 0);
        synchronized (this) {
            if (cancelled(poll)) return finish(product, poll, State.CANCELLED, 0);
            var provider = providers.get(product.provider());
            if (provider.inFlight >= settings.providers().get(product.provider()).concurrency()
                    || routes.get(product).inFlight != 0 || !running.add(Thread.currentThread())) {
                return finish(product, poll, State.BUSY, 0);
            }
            provider.inFlight++;
            routes.get(product).inFlight++;
        }
        try {
            return perform(plan, route, bearer, poll);
        } finally {
            synchronized (this) {
                providers.get(product.provider()).inFlight--;
                routes.get(product).inFlight--;
                running.remove(Thread.currentThread());
            }
        }
    }

    private synchronized boolean cancelled(Optional<Poll> poll) {
        return closed || Thread.currentThread().isInterrupted() || poll.filter(Poll::isCancelled).isPresent();
    }

    private Optional<State> recheck(Plan plan, RoutePolicy route, Optional<Poll> poll) {
        if (cancelled(poll)) return Optional.of(State.CANCELLED);
        if (meters.isEmpty()) return authorize(plan, route);
        return meters.get().timer("gmie.verification.authority", "route", plan.request().product().name())
                .record(() -> authorize(plan, route));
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
        var qualification = qualifications.get(product);
        if (qualification == null && (product == Product.UPSTOX_GLOBAL_MASTER || product == Product.UPSTOX_GLOBAL_INTRADAY)
                || qualification != null && (!dataset.equals(qualification.scope().dataset())
                || !qualification.dispatch(plan, clock.instant()))
                || product == Product.UPSTOX_GLOBAL_MASTER && !permits(dataset, environment, "MASTER", Operation.FINGERPRINT)) {
            return Optional.of(State.UNAUTHORIZED);
        }
        if (qualification != null && product == Product.UPSTOX_INSTRUMENT_NEWS
                && !permits(dataset, environment, product.category.name(), Operation.FINGERPRINT)) {
            return Optional.of(State.UNAUTHORIZED);
        }
        if (qualification != null && product.category == SourceCatalog.Category.MARKET && product != Product.UPSTOX_GLOBAL_MASTER) {
            if (plan.market().isEmpty() || !plan.market().orElseThrow().approved(qualification,
                    qualifications.get(Product.UPSTOX_GLOBAL_MASTER), plan.request(), route, clock.instant())) {
                return Optional.of(State.UNQUALIFIED);
            }
        } else if (plan.market().isPresent()) return Optional.of(State.WRONG_SCOPE);
        if (!permits(dataset, environment, product.category.name(), Operation.AUTO_ACQUIRE)
                || !permits(dataset, environment, "wire-non-display", Operation.DERIVE)
                || !plan.request().permitsAcquisitionAt(clock.instant())) return Optional.of(State.UNAUTHORIZED);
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

    private Result perform(Plan plan, RoutePolicy policy, Optional<java.util.function.Supplier<Optional<String>>> bearer,
            Optional<Poll> poll) {
        var request = plan.request();
        var product = request.product();
        var attempts = 0;
        try {
            for (int retry = 0; retry < policy.maxAttempts(); retry++) {
                var refused = recheck(plan, policy, poll).or(() -> attemptGate(product, poll, false));
                if (refused.isPresent()) return finish(product, poll, refused.orElseThrow(), attempts);
                Optional<String> credential;
                try {
                    credential = request.product().requiresToken() ? bearer.flatMap(java.util.function.Supplier::get) : Optional.empty();
                } catch (RuntimeException unavailable) {
                    return authenticationFailed(product, poll, attempts);
                }
                // Authority or lifecycle can change while a credential supplier is running.
                refused = recheck(plan, policy, poll);
                if (refused.isPresent()) return finish(product, poll, refused.orElseThrow(), attempts);
                if (fixture.isEmpty() && product.requiresToken() && credential.filter(ProviderHttpTransport::validToken).isEmpty()) {
                    return finish(product, poll, State.AUTHENTICATION_FAILED, attempts);
                }
                refused = attemptGate(product, poll, true);
                if (refused.isPresent()) return finish(product, poll, refused.orElseThrow(), attempts);
                attempts++;
                State state;
                Optional<Instant> remoteDelay = Optional.empty();
                try {
                    var response = fixture.isPresent() ? fixture.orElseThrow().get(request, policy.responseTimeout(), policy.maxResponseBytes())
                            : http.orElseThrow().get(request, policy.responseTimeout(), policy.maxResponseBytes(), credential);
                    var receipt = clock.instant();
                    var processing = recheck(plan, policy, poll);
                    if (processing.isPresent()) return finish(product, poll, processing.orElseThrow(), attempts);
                    if (response.status() >= 200 && response.status() < 300) {
                        if (response.body().length > policy.maxResponseBytes()) return finish(product, poll, State.RESPONSE_LIMIT, attempts);
                        var dataset = catalog.resolve(plan.dataset(), product.capability, true).dataset().orElseThrow();
                        var textPermissions = textPermissions(plan, dataset);
                        var decoded = decoder.decode(request, response, policy.maxItems(), receipt, textPermissions);
                        var permission = qualifications.get(product);
                        if (permission != null && !decoded.items().stream().allMatch(permission::accepts)) {
                            return finish(product, poll, State.UNAUTHORIZED, attempts);
                        }
                        var acceptance = recheck(plan, policy, poll);
                        if (acceptance.isPresent()) return finish(product, poll, acceptance.orElseThrow(), attempts);
                        if (!textPermissions.equals(textPermissions(plan, dataset))) return finish(product, poll, State.UNAUTHORIZED, attempts);
                        return accept(product, poll, attempts, decoded);
                    }
                    state = status(response.status());
                    if (state == State.THROTTLED || state == State.TRANSIENT_FAILURE) {
                        remoteDelay = response.retryAfter().flatMap(value -> retryAfter(value, clock.instant()));
                    }
                } catch (ProviderHttpTransport.ResponseLimit ignored) {
                    return finish(product, poll, State.RESPONSE_LIMIT, attempts);
                } catch (IOException ignored) {
                    state = State.TRANSIENT_FAILURE;
                } catch (ProviderPayloads.InvalidPayload ignored) {
                    return finish(product, poll, State.SCHEMA_WITHHELD, attempts);
                }
                if (state == State.AUTHENTICATION_FAILED) return authenticationFailed(product, poll, attempts);
                if (state != State.TRANSIENT_FAILURE && state != State.THROTTLED) return finish(product, poll, state, attempts);
                var now = clock.instant();
                var localDelay = jitter(policy, retry);
                var retryAt = remoteDelay.orElse(now.plus(localDelay));
                if (retryAt.isBefore(now.plus(localDelay))) retryAt = now.plus(localDelay);
                if (!failure(product, poll, state, retryAt)) return finish(product, poll, State.CANCELLED, attempts);
                var wait = Duration.between(now, retryAt);
                if (retry + 1 >= policy.maxAttempts() || wait.compareTo(policy.maxRetryDelay()) > 0) {
                    return finish(product, poll, state, attempts);
                }
                delay.waitFor(wait);
            }
            throw new IllegalStateException("Unreachable acquisition retry state");
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
            return finish(product, poll, State.CANCELLED, attempts);
        }
    }

    ProviderPayloads.TextPermissions textPermissions(Plan plan, SourceCatalog.Dataset dataset) {
        var grant = qualifications.get(plan.request().product());
        return new ProviderPayloads.TextPermissions(
                (grant == null || grant.includes(ProviderQualification.Field.HEADLINE))
                        && permits(dataset, plan.environment(), "news-headline", Operation.DERIVE),
                (grant == null || grant.includes(ProviderQualification.Field.SUMMARY))
                        && permits(dataset, plan.environment(), "news-summary", Operation.DERIVE));
    }

    private synchronized Optional<State> attemptGate(Product product, Optional<Poll> poll, boolean dispatch) {
        if (cancelled(poll)) return Optional.of(State.CANCELLED);
        var now = clock.instant();
        var provider = providers.get(product.provider());
        var route = routes.get(product);
        if (now.isBefore(provider.circuitUntil)) return Optional.of(State.CIRCUIT_OPEN);
        if (now.isBefore(provider.retryAt) || now.isBefore(route.retryAt) || !provider.hasBudget(now) || !route.hasBudget(now)) {
            return Optional.of(State.THROTTLED);
        }
        if (dispatch) {
            provider.attempts.addLast(now);
            route.attempts.addLast(now);
        }
        return Optional.empty();
    }

    /** Result acceptance and successful coverage use the same lock as runtime and individual poll cancellation. */
    private synchronized Result accept(Product product, Optional<Poll> poll, int attempts, ProviderPayloads.Decoded decoded) {
        if (cancelled(poll)) return result(product, State.CANCELLED, attempts, List.of());
        providers.get(product.provider()).failures = 0;
        var route = routes.get(product);
        route.checked = Optional.of(decoded.received());
        decoded.items().stream().flatMap(item -> item.sourceTime().stream()).max(Instant::compareTo)
                .filter(value -> route.observed.filter(previous -> !value.isAfter(previous)).isEmpty())
                .ifPresent(value -> route.observed = Optional.of(value));
        var accepted = result(product, decoded.state(), attempts, decoded.items());
        return new Result(accepted.diagnostics(), accepted.items(), decoded.newsPage());
    }

    private synchronized boolean failure(Product product, Optional<Poll> poll, State state, Instant retryAt) {
        if (cancelled(poll)) return false;
        var route = routes.get(product);
        route.retryAt = retryAt;
        var provider = providers.get(product.provider());
        if (state == State.THROTTLED && retryAt.isAfter(provider.retryAt)) provider.retryAt = retryAt;
        if (state == State.TRANSIENT_FAILURE && ++provider.failures >= settings.providers().get(product.provider()).failureThreshold()) {
            provider.circuitUntil = clock.instant().plus(settings.providers().get(product.provider()).cooldown());
            provider.failures = 0;
        }
        return true;
    }

    private synchronized Result authenticationFailed(Product product, Optional<Poll> poll, int attempts) {
        if (cancelled(poll)) return result(product, State.CANCELLED, attempts, List.of());
        providers.get(product.provider()).circuitUntil = clock.instant().plus(settings.providers().get(product.provider()).cooldown());
        return result(product, State.AUTHENTICATION_FAILED, attempts, List.of());
    }

    private synchronized Result finish(Product product, Optional<Poll> poll, State state, int attempts) {
        return result(product, cancelled(poll) ? State.CANCELLED : state, attempts, List.of());
    }

    // Called only with the lifecycle lock held.
    private Result result(Product product, State state, int attempts, List<ProviderPayloads.Item> items) {
        var route = routes.get(product);
        if (route == null) return new Result(new Diagnostics(state, attempts, Optional.empty(), Optional.empty(), Optional.empty()), items);
        var provider = providers.get(product.provider());
        var retry = java.util.stream.Stream.of(route.retryAt, provider.retryAt, provider.circuitUntil)
                .filter(value -> value.isAfter(clock.instant())).max(Instant::compareTo);
        return new Result(new Diagnostics(state, attempts, route.checked, route.observed, retry), items);
    }

    /** Fixed delay, bounded to one active registration per product. Historical work is explicitly requested. */
    public Optional<ScheduledFuture<?>> schedule(Plan registration, java.util.function.Supplier<Optional<Plan>> next,
            java.util.function.Supplier<Optional<String>> bearer, java.util.function.Consumer<Diagnostics> monitor) {
        return register(registration, next, bearer, (outcome, handoff) -> monitor.accept(outcome.diagnostics()));
    }

    Optional<ScheduledFuture<?>> scheduleForIngestion(Plan registration, java.util.function.Supplier<Optional<Plan>> next,
            java.util.function.BiConsumer<Result, Optional<Handoff>> monitor) {
        return register(registration, next, Optional::empty, monitor);
    }

    private Optional<ScheduledFuture<?>> register(Plan registration, java.util.function.Supplier<Optional<Plan>> next,
            java.util.function.Supplier<Optional<String>> bearer, java.util.function.BiConsumer<Result, Optional<Handoff>> monitor) {
        var product = registration.request().product();
        var route = settings.routes().get(product);
        if (route == null || route.pollInterval() == null || recheck(registration, route, Optional.empty()).isPresent()) {
            return Optional.empty();
        }
        synchronized (this) {
            var current = schedules.get(product);
            if (closed || current != null && (!current.isDone() || current.running)) return Optional.empty();
            var poll = new Poll();
            var scope = Optional.of(poll);
            poll.due = System.nanoTime();
            poll.task = scheduler.scheduleWithFixedDelay(() -> {
                long started = System.nanoTime();
                synchronized (this) {
                    if (cancelled(scope)) return;
                    poll.running = true;
                }
                try {
                    Optional<Handoff> handoff;
                    Result outcome;
                    try {
                        handoff = next.get().filter(plan -> plan.dataset().equals(registration.dataset())
                                && plan.request().product() == product && plan.environment() == registration.environment()
                                && plan.market().equals(registration.market()))
                                .map(plan -> new Handoff(plan, fetch(plan, Optional.of(bearer), scope), scope));
                        outcome = handoff.map(Handoff::accepted).orElseGet(() -> finish(product, scope, State.WRONG_SCOPE, 0));
                    } catch (RuntimeException failure) {
                        handoff = Optional.empty();
                        outcome = finish(product, scope, State.CALLBACK_FAILED, 0);
                    }
                    monitor.accept(outcome, handoff);
                } finally {
                    long finished = System.nanoTime();
                    synchronized (this) { poll.running = false; }
                    meters.ifPresent(registry -> {
                        registry.timer("gmie.verification.dispatch.lag", "route", product.name())
                                .record(Math.max(0, started - poll.due), TimeUnit.NANOSECONDS);
                        registry.timer("gmie.verification.dispatch.work", "route", product.name())
                                .record(finished - started, TimeUnit.NANOSECONDS);
                    });
                    poll.due = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(route.pollInterval().toMillis());
                }
            }, 0, route.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
            schedules.put(product, poll);
            return Optional.of(poll);
        }
    }

    private final class Poll implements ScheduledFuture<Object> {
        // Published by the runtime lock before the scheduled callback or returned handle can use it.
        private ScheduledFuture<?> task;
        private long due;
        private boolean running;

        @Override public boolean cancel(boolean mayInterrupt) {
            synchronized (ProviderAcquisition.this) { return task.cancel(mayInterrupt); }
        }
        @Override public boolean isCancelled() { return task.isCancelled(); }
        @Override public boolean isDone() { return task.isDone(); }
        @Override public Object get() throws InterruptedException, ExecutionException { return task.get(); }
        @Override public Object get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
            return task.get(timeout, unit);
        }
        @Override public long getDelay(TimeUnit unit) { return task.getDelay(unit); }
        @Override public int compareTo(Delayed other) { return task.compareTo(other instanceof Poll poll ? poll.task : other); }
    }

    @Override public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            schedules.values().forEach(task -> task.cancel(true));
            schedules.clear();
            scheduler.shutdownNow();
            running.stream().filter(thread -> thread != Thread.currentThread()).forEach(Thread::interrupt);
        }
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

package com.zerored.gmie.acquisition;

import com.zerored.gmie.acquisition.ProviderAcquisition.Handoff;
import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.NativeBinding;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.storage.FixtureDatabase;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** One GMIE acquisition owner, an isolated fixture journal, and bounded synchronous payload handoff. */
public final class OperationalIngestion implements AutoCloseable {
    public static final String VERSION = "fixture-operational-ingestion-v1";
    private static final int MAX_ITEMS = 32;

    public enum Lane { LIVE_SHAPED, HISTORICAL, STRUCTURED }
    public enum State {
        QUALIFIED, PERSISTED, DISCOVERY_ONLY, DUPLICATE, CONFLICT, UNSUPPORTED, MISSING_CLOCK,
        MISSING_AUTHORITY, UNAUTHORIZED, TRANSIENT_ONLY, WITHHELD, CANCELLED, BACKPRESSURE, DURABLE_PENDING, CALLBACK_FAILED
    }
    public enum Progress { NOT_APPLICABLE, NO_CHANGE, ADVANCED, UNRESOLVED, PENDING }

    /** Only transport metadata. It has no qualification or publisher-edition semantics. */
    public record Discovery(URI reference, Optional<String> instrumentTag, Optional<Instant> reportedPublication) {
        @Override public String toString() { return "Discovery[publication=" + reportedPublication + "]"; }
    }

    public record Item(int ordinal, State state, Optional<Observation.RevisionRef> edition,
            Optional<NativeBinding> market, Optional<Discovery> discovery) { }

    public record Report(String version, DatasetId dataset, Lane lane, Optional<Product> route,
            Optional<ProviderAcquisition.Diagnostics> acquisition, List<Item> items, Progress progress,
            Optional<Instant> qualifiedAt, Optional<Instant> commitObservedAt, Duration handoffDelay) {
        public Report { items = List.copyOf(items); }
    }

    /** Bounded monitoring view with no source-native identifiers or retained article fields. */
    public record Diagnostics(Optional<ProviderAcquisition.Diagnostics> acquisition, Map<State, Long> outcomes,
            Progress progress, Duration handoffDelay, Optional<Instant> lastQualified, Optional<Instant> lastCommitted,
            int activeProcessing, boolean callbackFailed) {
        public Diagnostics { outcomes = Map.copyOf(outcomes); }
    }

    public record MarketLane(JournalRequest.Policy retention, IngestionMarket mapping, Optional<JournalRequest.Checkpoint> bootstrap) {
        public MarketLane {
            Objects.requireNonNull(retention);
            Objects.requireNonNull(mapping);
            Objects.requireNonNull(bootstrap);
            if (retention.category() != SourceCatalog.Category.MARKET || bootstrap.stream().anyMatch(value ->
                    value.version() != 0 || !(value.cursor() instanceof JournalRequest.Poll))) {
                throw new IllegalArgumentException("Expected a synthetic market policy and an initial polling checkpoint");
            }
        }
    }

    /** Out-of-band, invented publisher qualification. A wire match selects it and never builds it. */
    public record NewsLink(String tag, URI document, Instant publication, JournalRequest.Policy publisherPolicy,
            NewsModel.Delivery delivery, Observation attestation, Entitlement textRights) {
        public NewsLink {
            Objects.requireNonNull(tag);
            Objects.requireNonNull(document);
            Objects.requireNonNull(publication);
            Objects.requireNonNull(publisherPolicy);
            Objects.requireNonNull(delivery);
            Objects.requireNonNull(attestation);
            Objects.requireNonNull(textRights);
            var source = attestation.temporal().clocks().get(TemporalEvidence.Field.SOURCE_PUBLICATION);
            if (!tag.matches("NSE_EQ\\|[A-Z0-9]{12}") || !"https".equals(document.getScheme()) || document.getHost() == null
                    || !publisherPolicy.dataset().definitionVersion().equals(SourceCatalog.NEWS_FIXTURE_SCHEMA)
                    || !publisherPolicy.dataset().id().equals(delivery.scope().dataset())
                    || !delivery.edition().pointer().revision().equals(attestation.claim().revision())
                    || source == null || source.bounds().filter(bounds -> bounds.earliest().equals(publication)
                            && bounds.latest().equals(publication)).isEmpty()
                    || delivery.edition().article().isEmpty()) {
                throw new IllegalArgumentException("News routing needs an exact independently supplied publisher assertion");
            }
        }

        boolean matches(ProviderRequest request, ProviderPayloads.News wire) {
            var company = switch (delivery.scope().watch()) {
                case NewsPlanning.CompanyWatch companyWatch -> companyWatch.target().company();
                case NewsPlanning.SectorWatch sectorWatch -> sectorWatch.membershipWitness();
                case NewsPlanning.RelationshipWatch relationship -> relationship.target().company();
            };
            return tag.equals(wire.instrumentTag()) && document.equals(wire.document()) && publication.equals(wire.published())
                    && request.routesNewsFor(tag, company);
        }
    }

    private record Candidate(int ordinal, Observation observation, Optional<NativeBinding> binding) {
        Item item(State state) { return new Item(ordinal, state, Optional.of(observation.claim().revision()), binding, Optional.empty()); }
    }

    private final ProviderAcquisition runtime;
    private final FixtureJournal journal;
    private final Optional<io.micrometer.core.instrument.MeterRegistry> meters;
    private final Map<Product, MarketLane> market;
    private final List<NewsLink> news;
    private final Map<Product, ReentrantLock> dispatch = new EnumMap<>(Product.class);
    private final Map<Product, Diagnostics> diagnostics = new EnumMap<>(Product.class);
    private volatile NewsTurns newsTurns = new NewsTurns();
    private final AtomicInteger inProcessing = new AtomicInteger();

    public OperationalIngestion(ProviderAcquisition runtime, FixtureJournal journal, Map<Product, MarketLane> market) {
        this(runtime, journal, market, List.of());
    }

    public OperationalIngestion(ProviderAcquisition runtime, FixtureJournal journal, Map<Product, MarketLane> market,
            List<NewsLink> news) {
        this(runtime, journal, market, news, Optional.empty());
    }

    public OperationalIngestion(ProviderAcquisition runtime, FixtureJournal journal, Map<Product, MarketLane> market,
            List<NewsLink> news, Optional<io.micrometer.core.instrument.MeterRegistry> meters) {
        this.meters = Objects.requireNonNull(meters);
        this.runtime = Objects.requireNonNull(runtime);
        this.journal = Objects.requireNonNull(journal);
        this.market = Map.copyOf(market);
        this.news = List.copyOf(news);
        if (!runtime.fixtureOnly() || news.size() > 128 || market.entrySet().stream().anyMatch(entry -> {
            var product = entry.getKey();
            var lane = entry.getValue();
            return product != Product.UPSTOX_GLOBAL_QUOTE && product != Product.UPSTOX_GLOBAL_HISTORY
                    && product != Product.UPSTOX_GLOBAL_INTRADAY
                    || lane.mapping().route().filter(bound -> !bound.matches(runtime.qualification(product), lane.retention())).isPresent()
                    || (runtime.qualification(product) != null) != lane.mapping().route().isPresent()
                    || product.historical() && lane.bootstrap().isPresent();
        })) throw new IllegalArgumentException("Ingestion is available only with authorized fixture infrastructure");
        for (var product : Product.values()) dispatch.put(product, new ReentrantLock());
        meters.ifPresent(m -> {
            String prefix = "gmie.verification.fixture.news.";
            m.gauge(prefix + "distinct", this, worker -> worker.newsTurns.distinct());
            m.gauge(prefix + "cycle.checked", this, worker -> worker.newsTurns.current());
            m.gauge(prefix + "last.checked", this, worker -> worker.newsTurns.last());
            m.gauge(prefix + "last.empty", this, worker -> worker.newsTurns.lastEmpty());
            m.gauge(prefix + "cycles", this, worker -> worker.newsTurns.rounds());
            m.gauge(prefix + "last.age.ms", this, worker -> worker.newsTurns.lastAgeMs());
        });
    }

    public Report acquire(ProviderAcquisition.Plan plan) {
        requireSynthetic(plan);
        var product = plan.request().product();
        var owner = dispatch.get(product);
        if (owner.isHeldByCurrentThread() || !owner.tryLock()) return preflight(plan, State.BACKPRESSURE);
        try {
            return handoff(plan, runtime.acquireForIngestion(plan));
        } catch (RuntimeException failure) {
            var report = failedCallback(plan);
            remember(product, report, true);
            return report;
        } finally {
            owner.unlock();
        }
    }

    /** A fixed-delay tick retains ownership through durable processing. Failure reports carry no raw body. */
    public Optional<ScheduledFuture<?>> schedule(ProviderAcquisition.Plan registration,
            Supplier<Optional<ProviderAcquisition.Plan>> next, Consumer<Report> observer) {
        requireSynthetic(registration);
        Objects.requireNonNull(next);
        Objects.requireNonNull(observer);
        var product = registration.request().product();
        var owner = dispatch.get(product);
        var planningState = new java.util.concurrent.atomic.AtomicReference<State>();
        return runtime.scheduleForIngestion(registration, () -> {
            planningState.set(null);
            // Reserve processing before permitting another wire request for this product.
            if (!owner.tryLock()) {
                planningState.set(State.BACKPRESSURE);
                return Optional.empty();
            }
            try {
                return next.get();
            } catch (RuntimeException unavailable) {
                planningState.set(State.CALLBACK_FAILED);
                return Optional.empty();
            }
        }, (result, accepted) -> {
            Report report;
            try {
                var beforeDispatch = planningState.get();
                report = beforeDispatch == null
                        ? accepted.map(handoff -> handoff(handoff.plan(), handoff)).orElseGet(() ->
                                report(registration, result.diagnostics(), List.of(simple(0, transport(result.diagnostics().state()))),
                                    Progress.NOT_APPLICABLE, Optional.empty(), Optional.empty(), Duration.ZERO))
                        : preflight(registration, beforeDispatch);
            } finally {
                if (owner.isHeldByCurrentThread()) owner.unlock();
            }
            try {
                observer.accept(report);
            } catch (RuntimeException unavailable) {
                remember(product, report, true);
            }
        });
    }

    /** Round-robin within one explicitly selected page. Every tick obtains a new authorized cohort plan. */
    public Optional<ScheduledFuture<?>> scheduleNewsCohort(DatasetId dataset, Supplier<NewsCohortPlan> planner,
            Consumer<Report> observer) {
        var initial = planner.get().requests();
        if (initial.isEmpty()) return Optional.empty();
        var registration = new ProviderAcquisition.Plan(dataset, initial.getFirst(), Entitlement.Environment.SYNTHETIC);
        var turns = new NewsTurns();
        var registered = schedule(registration, () -> {
            newsTurns = turns;
            return turns.next(planner.get().requests())
                    .map(request -> new ProviderAcquisition.Plan(dataset, request, Entitlement.Environment.SYNTHETIC));
        }, report -> {
            turns.complete(report.acquisition());
            observer.accept(report);
        });
        if (registered.isPresent()) newsTurns = turns;
        return registered;
    }

    // One serialized scheduler per product. Keep pinned-plan history separate from a single
    // traversal. A successful transport can still be empty or cover only part of an issuer.
    static final class NewsTurns {
        private List<ProviderRequest> plan = List.of();
        private final java.util.Set<String> checked = new java.util.HashSet<>();
        private final java.util.Set<String> cycle = new java.util.HashSet<>();
        private final java.util.Set<String> empty = new java.util.HashSet<>();
        private volatile int distinct, current, last = -1, lastEmpty = -1;
        private volatile long rounds, finishedAt;
        private int cursor, visited;
        private ProviderRequest pending;

        Optional<ProviderRequest> next(List<ProviderRequest> requests) {
            if (!plan.equals(requests)) {
                if (requests.size() > 64) throw new IllegalArgumentException("Unbounded news cohort");
                plan = List.copyOf(requests);
                checked.clear();
                distinct = visited = 0;
                rounds = finishedAt = 0;
                last = lastEmpty = -1;
                // A freshly re-planned cohort must not repeatedly select only the first batch.
                cursor = plan.isEmpty() ? 0 : cursor % plan.size();
            }
            if (visited == 0) {
                cycle.clear();
                empty.clear();
                current = 0;
            }
            pending = plan.isEmpty() ? null : plan.get(cursor);
            return Optional.ofNullable(pending);
        }

        int distinct() { return distinct; }
        int current() { return current; }
        int last() { return last; }
        int lastEmpty() { return lastEmpty; }
        long rounds() { return rounds; }
        long lastAgeMs() {
            long ended = finishedAt;
            return ended == 0 ? -1 : java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - ended);
        }

        void complete(Optional<ProviderAcquisition.Diagnostics> result) {
            var request = pending;
            pending = null;
            if (request == null || result.isEmpty()) return;
            var diagnostic = result.get();
            if (diagnostic.attempts() == 0 && (diagnostic.state() == ProviderAcquisition.State.BUSY
                    || diagnostic.state() == ProviderAcquisition.State.THROTTLED)) return;
            cursor = (cursor + 1) % plan.size();
            if (diagnostic.attempts() > 0 && (diagnostic.state() == ProviderAcquisition.State.COMPLETE
                    || diagnostic.state() == ProviderAcquisition.State.EMPTY_UNCONFIRMED)) {
                checked.addAll(request.keys());
                cycle.addAll(request.keys());
                if (diagnostic.state() == ProviderAcquisition.State.EMPTY_UNCONFIRMED) empty.addAll(request.keys());
                distinct = checked.size();
                current = cycle.size();
            }
            if (++visited == plan.size()) {
                last = current;
                lastEmpty = empty.size();
                current = 0;
                finishedAt = System.nanoTime();
                rounds++;
                visited = 0;
            }
        }
    }

    public synchronized Optional<Diagnostics> last(Product route) { return Optional.ofNullable(diagnostics.get(route)); }

    private Report handoff(ProviderAcquisition.Plan plan, Handoff accepted) {
        var delay = nonnegative(Duration.between(accepted.offeredAt(), runtime.fixtureTime()));
        inProcessing.incrementAndGet();
        try {
            return process(plan, accepted, delay);
        } catch (RuntimeException failure) {
            // The item counts survive a bad handler. No exception text or provider body enters diagnostics.
            return report(plan, accepted.accepted().diagnostics(), rejectedItems(accepted, State.CALLBACK_FAILED),
                    Progress.PENDING, Optional.empty(), Optional.empty(), delay);
        } finally {
            inProcessing.decrementAndGet();
        }
    }

    private Report process(ProviderAcquisition.Plan plan, Handoff accepted, Duration delay) {
        var response = accepted.accepted();
        if (plan.request().product() == Product.UPSTOX_INSTRUMENT_NEWS
                && runtime.qualification(Product.UPSTOX_INSTRUMENT_NEWS) != null) {
            // A qualified route may persist only through its generation-fenced page transaction.
            return report(plan, response.diagnostics(), List.of(simple(0, State.MISSING_AUTHORITY)),
                    Progress.PENDING, Optional.empty(), Optional.empty(), delay);
        }
        if (response.items().isEmpty()) {
            return report(plan, response.diagnostics(), List.of(simple(0, transport(response.diagnostics().state()))),
                    Progress.NO_CHANGE, Optional.empty(), Optional.empty(), delay);
        }
        if (response.items().size() > MAX_ITEMS) {
            return report(plan, response.diagnostics(), rejectedItems(accepted, State.BACKPRESSURE), Progress.PENDING,
                    Optional.empty(), Optional.empty(), delay);
        }
        var product = plan.request().product();
        var marketLane = market.get(product);
        if (marketLane != null && (!marketLane.mapping().route().equals(plan.market())
                || plan.market().filter(bound -> !bound.matchesResponse(plan.request(), response.items())).isPresent())) {
            return report(plan, response.diagnostics(), rejectedItems(accepted, State.MISSING_AUTHORITY),
                    Progress.UNRESOLVED, Optional.empty(), Optional.empty(), delay);
        }
        var candidates = new ArrayList<Candidate>();
        var items = new ArrayList<Item>();
        Optional<Instant> newsQualified = Optional.empty();
        for (int i = 0; i < response.items().size(); i++) {
            int ordinal = i + 1;
            var payload = response.items().get(i);
            var blocked = accepted.blocked(Operation.DERIVE, product.category.name());
            if (blocked.isPresent()) {
                items.add(simple(ordinal, transport(blocked.orElseThrow())));
            } else if (payload instanceof ProviderPayloads.Publication publication) {
                items.add(discovery(ordinal, new Discovery(publication.document(), Optional.empty(), publication.published())));
            } else if (payload instanceof ProviderPayloads.News headline) {
                var links = news.stream().filter(link -> link.matches(plan.request(), headline)).toList();
                if (links.isEmpty()) {
                    items.add(discovery(ordinal, new Discovery(headline.document(), Optional.of(headline.instrumentTag()), Optional.of(headline.published()))));
                } else if (links.size() > 1) {
                    items.add(simple(ordinal, State.CONFLICT));
                } else {
                    var routeCheck = accepted.blocked(Operation.DERIVE, product.category.name());
                    if (routeCheck.isPresent()) {
                        items.add(simple(ordinal, transport(routeCheck.orElseThrow())));
                        continue;
                    }
                    var link = links.getFirst();
                    var now = runtime.fixtureTime();
                    var cut = new TemporalEvidence.Cut(now, now, TemporalEvidence.Mode.SYNTHETIC,
                            TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
                    var admission = publisher(link.publisherPolicy(), link.delivery(), link.attestation(), link.textRights(), cut);
                    var admitted = admission.items().getFirst();
                    items.add(new Item(ordinal, admitted.state(), admitted.edition(), Optional.empty(), Optional.empty()));
                    if (admission.qualifiedAt().isPresent()) newsQualified = admission.qualifiedAt();
                }
            } else if (marketLane == null || !marketLane.retention().dataset().id().equals(plan.dataset())) {
                items.add(simple(ordinal, State.MISSING_AUTHORITY));
            } else {
                try {
                    var outcome = timed("normalization", product,
                            () -> marketLane.mapping().map(plan.dataset(), plan.request(), payload, runtime.fixtureTime()));
                    if (outcome.normalized().isPresent()) {
                        var normalized = outcome.normalized().orElseThrow();
                        candidates.add(new Candidate(ordinal, normalized.observation(), Optional.of(normalized.binding())));
                    } else {
                        items.add(simple(ordinal, outcome.state()));
                    }
                } catch (IllegalArgumentException invalid) {
                    items.add(simple(ordinal, State.WITHHELD));
                }
            }
        }
        if (candidates.isEmpty()) {
            return report(plan, response.diagnostics(), items, Progress.NO_CHANGE, newsQualified, committed(items), delay);
        }
        var blocked = accepted.blocked(Operation.DERIVE, product.category.name());
        if (blocked.isPresent()) {
            return report(plan, response.diagnostics(), rejectedItems(accepted, transport(blocked.orElseThrow())),
                    Progress.NO_CHANGE, Optional.empty(), Optional.empty(), delay);
        }
        var qualified = Optional.of(runtime.fixtureTime());
        boolean full = items.isEmpty() && response.diagnostics().state() == ProviderAcquisition.State.COMPLETE
                && marketLane.mapping().completeQuoteScope(plan.request().keys());
        var progress = timed("journal", product, () -> persistMarket(marketLane, candidates, items, full));
        return report(plan, response.diagnostics(), items, progress, qualified, committed(items), delay);
    }

    private <T> T timed(String stage, Product route, Supplier<T> work) {
        if (meters.isEmpty()) return work.get();
        return meters.orElseThrow().timer("gmie.verification." + stage, "route", route.name()).record(work);
    }

    private Progress persistMarket(MarketLane lane, List<Candidate> candidates, List<Item> items, boolean full) {
        if (!full || lane.bootstrap().isEmpty()) {
            append(lane.retention(), candidates, items);
            return unresolved(items) ? Progress.UNRESOLVED : Progress.NO_CHANGE;
        }
        var policy = lane.retention();
        var bootstrap = lane.bootstrap().orElseThrow();
        try {
            var saved = journal.checkpoint(policy, bootstrap.partition());
            if (saved.isEmpty() && journal.openCheckpoint(policy, bootstrap)) saved = journal.checkpoint(policy, bootstrap.partition());
            if (saved.isEmpty()) {
                append(policy, candidates, items);
                return Progress.UNRESOLVED;
            }
            var checkpoint = saved.orElseThrow();
            if (!checkpoint.generation().equals(bootstrap.generation()) || !(checkpoint.cursor() instanceof JournalRequest.Poll previous)) {
                candidates.forEach(candidate -> items.add(simple(candidate.ordinal(), State.WITHHELD)));
                return Progress.UNRESOLVED;
            }
            var latest = candidates.stream().flatMap(candidate -> observationTime(candidate.observation()).stream())
                    .max(Instant::compareTo).orElseThrow();
            if (!latest.isAfter(previous.watermark())) {
                append(policy, candidates, items);
                return unresolved(items) ? Progress.UNRESOLVED : Progress.NO_CHANGE;
            }
            // Native revision order makes retries of the same authorized set reconstructible.
            var ordered = candidates.stream().sorted(Comparator.comparing(candidate -> candidate.observation().claim().revision().revisionId().key())).toList();
            var batch = new JournalRequest.Batch(checkpoint, new JournalRequest.Poll(latest),
                    ordered.stream().map(candidate -> new JournalRequest.Delivery(candidate.observation())).toList());
            var written = journal.appendBatch(policy, batch);
            for (int i = 0; i < ordered.size(); i++) {
                var candidate = ordered.get(i);
                items.add(i < written.dispositions().size() ? disposition(candidate, written.dispositions().get(i).outcome())
                        : simple(candidate.ordinal(), written.progress() == FixtureJournal.Progress.UNAUTHORIZED ? State.UNAUTHORIZED : State.WITHHELD));
            }
            return written.progress() == FixtureJournal.Progress.ADVANCED ? Progress.ADVANCED : Progress.UNRESOLVED;
        } catch (FixtureDatabase.StorageUnavailable | IllegalArgumentException failure) {
            candidates.forEach(candidate -> items.add(simple(candidate.ordinal(), State.DURABLE_PENDING)));
            return Progress.PENDING;
        }
    }

    /** Only locally witnessed commits are recovered; fixture storage chooses visibility and replay bounds. */
    public int recoverVisibility(JournalRequest.Policy policy) { return journal.recoverVisibility(policy); }

    /** Structured document handoff uses the same feed owner and provider account budget as discovery. */
    public FixtureJournal.BatchResult domestic(DomesticRoute route, JournalRequest.Checkpoint expected,
            DomesticRoute.Extract reviewed) {
        var owner = route.feed().map(plan -> dispatch.get(plan.request().product()));
        if (owner.isPresent() && (owner.get().isHeldByCurrentThread() || !owner.get().tryLock())) {
            return new FixtureJournal.BatchResult(FixtureJournal.Progress.UNRESOLVED, List.of());
        }
        try {
            return route.admit(runtime, journal, expected, reviewed);
        } finally {
            owner.ifPresent(ReentrantLock::unlock);
        }
    }

    public Report mpc(JournalRequest.Policy policy, RbiMpcOfflineMapper mapper, RbiMpcOfflineMapper.ExtractedDecision decision) {
        return structured(policy, () -> mapper.map(decision).observations());
    }

    public Report cpi(JournalRequest.Policy policy, MospiCpiOfflineMapper mapper, MospiCpiOfflineMapper.ExtractedRelease release) {
        return structured(policy, () -> mapper.map(release).observations());
    }

    /** Separate publisher evidence path. Provider instrument tags and copies never supply these fields. */
    public Report publisher(JournalRequest.Policy policy, NewsModel.Delivery published, Observation attestation,
            Entitlement textRights, TemporalEvidence.Cut cut) {
        return structured(policy, () -> {
            checkPublisher(runtime, policy, published, attestation, textRights, cut);
            return List.of(attestation);
        });
    }

    static void checkPublisher(ProviderAcquisition runtime, JournalRequest.Policy policy, NewsModel.Delivery published,
            Observation attestation, Entitlement textRights, TemporalEvidence.Cut cut) {
        var edition = published.edition();
        if (!policy.dataset().definitionVersion().equals(SourceCatalog.NEWS_FIXTURE_SCHEMA)
                || !edition.pointer().revision().equals(attestation.claim().revision())
                || cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT
                || cut.decisionAt().isAfter(runtime.fixtureTime())
                || !attestation.temporal().clocks().containsKey(TemporalEvidence.Field.SOURCE_PUBLICATION)) {
            throw new IllegalArgumentException("Publisher evidence lacks scope or qualified source time");
        }
        if (attestation.claim().change() == Observation.Change.WITHDRAWAL) {
            if (edition.article().isPresent() || attestation.value().isPresent()) throw new IllegalArgumentException("Invalid withdrawal");
        } else if (edition.marker(policy.dataset(), textRights, cut).filter(marker -> attestation.value().filter(marker::equals).isPresent()).isEmpty()) {
            throw new IllegalArgumentException("Publisher assertion is not independently attested");
        }
    }

    /** Explicit bounded traversal. No scheduling or network activity on construction. */
    public NewsCycle newsCycle(NewsUniverse universe, JournalRequest.Policy progress, NewsCycle.Config config) {
        return new NewsCycle(runtime, journal, news, universe, progress, config);
    }

    private Report structured(JournalRequest.Policy policy, Supplier<List<Observation>> normalized) {
        var scope = new Entitlement.Scope(policy.dataset().id(), policy.dataset().route(), policy.category().name(),
                Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                Operation.DERIVE, policy.dataset().entitlementReference());
        var items = new ArrayList<Item>();
        Optional<Instant> qualified = Optional.empty();
        if (!runtime.openForLocalAdmission()) {
            items.add(simple(0, State.CANCELLED));
        } else if (!policy.rights().evaluate(Entitlement.Request.withoutRetention(scope)).allowed()) {
            items.add(simple(0, State.UNAUTHORIZED));
        } else {
            try {
                var facts = normalized.get();
                if (facts.isEmpty() || facts.size() > MAX_ITEMS) throw new IllegalArgumentException("Invalid structured input count");
                var candidates = new ArrayList<Candidate>();
                for (int i = 0; i < facts.size(); i++) {
                    var fact = facts.get(i);
                    if (!fact.claim().revision().scope().dataset().equals(policy.dataset().id()) || fact.category() != policy.category()
                            || fact.temporal().clocks().get(TemporalEvidence.Field.AVAILABILITY) == null) {
                        items.add(simple(i + 1, State.MISSING_CLOCK));
                    } else {
                        candidates.add(new Candidate(i + 1, fact, Optional.empty()));
                    }
                }
                if (!candidates.isEmpty()) {
                    qualified = Optional.of(runtime.fixtureTime());
                    if (runtime.openForLocalAdmission() && policy.rights().evaluate(Entitlement.Request.withoutRetention(scope)).allowed()) {
                        append(policy, candidates, items);
                    } else {
                        candidates.forEach(candidate -> items.add(simple(candidate.ordinal(), State.WITHHELD)));
                    }
                }
            } catch (IllegalArgumentException inconsistent) {
                items.add(simple(0, State.MISSING_AUTHORITY));
            }
        }
        return new Report(VERSION, policy.dataset().id(), Lane.STRUCTURED, Optional.empty(), Optional.empty(),
                ordered(items), Progress.NOT_APPLICABLE, qualified, committed(items), Duration.ZERO);
    }

    private void append(JournalRequest.Policy policy, List<Candidate> candidates, List<Item> items) {
        for (var candidate : candidates) {
            try {
                items.add(disposition(candidate, journal.append(policy, candidate.observation()).outcome()));
            } catch (FixtureDatabase.StorageUnavailable failure) {
                items.add(simple(candidate.ordinal(), State.DURABLE_PENDING));
            }
        }
    }

    private static Item disposition(Candidate candidate, FixtureJournal.Outcome outcome) {
        return switch (outcome) {
            case QUALIFIED, CORRECTION, WITHDRAWAL -> candidate.item(State.PERSISTED);
            case DUPLICATE, REPRINT -> candidate.item(State.DUPLICATE);
            case CONFLICT -> simple(candidate.ordinal(), State.CONFLICT);
            case RETENTION_PROHIBITED -> simple(candidate.ordinal(), State.TRANSIENT_ONLY);
            case UNAUTHORIZED -> simple(candidate.ordinal(), State.UNAUTHORIZED);
            default -> simple(candidate.ordinal(), State.WITHHELD);
        };
    }

    private Optional<Instant> committed(List<Item> items) {
        return items.stream().anyMatch(item -> item.state() == State.PERSISTED) ? Optional.of(runtime.fixtureTime()) : Optional.empty();
    }

    private static boolean unresolved(List<Item> items) {
        return items.stream().anyMatch(item -> item.state() != State.PERSISTED && item.state() != State.DUPLICATE);
    }

    private static Optional<Instant> observationTime(Observation observation) {
        return Optional.ofNullable(observation.temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION))
                .flatMap(TemporalEvidence.Stamp::bounds).map(TemporalEvidence.Bounds::latest);
    }

    private static Item simple(int ordinal, State state) { return new Item(ordinal, state, Optional.empty(), Optional.empty(), Optional.empty()); }

    private static Item discovery(int ordinal, Discovery value) {
        return new Item(ordinal, State.DISCOVERY_ONLY, Optional.empty(), Optional.empty(), Optional.of(value));
    }

    private static List<Item> rejectedItems(Handoff accepted, State state) {
        return java.util.stream.IntStream.rangeClosed(1, Math.max(1, accepted.accepted().items().size()))
                .mapToObj(index -> simple(index, state)).toList();
    }

    private static List<Item> ordered(List<Item> items) { return items.stream().sorted(Comparator.comparingInt(Item::ordinal)).toList(); }

    private static State transport(ProviderAcquisition.State status) {
        return switch (status) {
            case CANCELLED -> State.CANCELLED;
            case DISABLED, UNAUTHORIZED, LICENSING_BLOCKED, WRONG_SCOPE -> State.UNAUTHORIZED;
            case SCHEMA_WITHHELD, RESPONSE_LIMIT -> State.UNSUPPORTED;
            case BUSY, THROTTLED -> State.BACKPRESSURE;
            case CALLBACK_FAILED -> State.CALLBACK_FAILED;
            default -> State.WITHHELD;
        };
    }

    private Report report(ProviderAcquisition.Plan plan, ProviderAcquisition.Diagnostics state, List<Item> items,
            Progress progress, Optional<Instant> qualified, Optional<Instant> committed, Duration delay) {
        var product = plan.request().product();
        var report = new Report(VERSION, plan.dataset(), product.historical() ? Lane.HISTORICAL : Lane.LIVE_SHAPED,
                Optional.of(product), Optional.of(state), ordered(items), progress, qualified, committed, delay);
        remember(product, report, false);
        return report;
    }

    private Report preflight(ProviderAcquisition.Plan plan, State state) {
        var report = new Report(VERSION, plan.dataset(), plan.request().product().historical() ? Lane.HISTORICAL : Lane.LIVE_SHAPED,
                Optional.of(plan.request().product()), Optional.empty(), List.of(simple(0, state)), Progress.PENDING,
                Optional.empty(), Optional.empty(), Duration.ZERO);
        remember(plan.request().product(), report, state == State.CALLBACK_FAILED);
        return report;
    }

    private static Report failedCallback(ProviderAcquisition.Plan plan) {
        return new Report(VERSION, plan.dataset(), plan.request().product().historical() ? Lane.HISTORICAL : Lane.LIVE_SHAPED,
                Optional.of(plan.request().product()), Optional.empty(),
                List.of(simple(0, State.CALLBACK_FAILED)), Progress.PENDING, Optional.empty(), Optional.empty(), Duration.ZERO);
    }

    private synchronized void remember(Product product, Report report, boolean failure) {
        var previous = diagnostics.get(product);
        var counts = new EnumMap<State, Long>(State.class);
        report.items().forEach(item -> counts.merge(item.state(), 1L, Long::sum));
        if (failure && !counts.containsKey(State.CALLBACK_FAILED)) counts.put(State.CALLBACK_FAILED, 1L);
        diagnostics.put(product, new Diagnostics(report.acquisition(), counts, report.progress(), report.handoffDelay(),
                report.qualifiedAt().or(() -> previous == null ? Optional.empty() : previous.lastQualified()),
                report.commitObservedAt().or(() -> previous == null ? Optional.empty() : previous.lastCommitted()),
                inProcessing.get(), failure));
    }

    private static Duration nonnegative(Duration delay) { return delay.isNegative() ? Duration.ZERO : delay; }

    private static void requireSynthetic(ProviderAcquisition.Plan plan) {
        if (plan.environment() != Entitlement.Environment.SYNTHETIC || !plan.dataset().provider().synthetic()) {
            throw new IllegalArgumentException("Operational ingestion only accepts scoped synthetic plans");
        }
    }

    @Override public void close() { runtime.close(); }
}

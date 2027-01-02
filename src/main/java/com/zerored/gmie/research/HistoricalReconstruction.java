package com.zerored.gmie.research;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.consumer.ConsumerExchange;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Bounded synthetic reconstruction. Only qualified feature ports enter this class. */
public final class HistoricalReconstruction {
    public static final String VERSION = "fixture-reconstruction-v1";
    public enum State { AVAILABLE, PIN_UNAVAILABLE, SUPPORT_CHANGED }
    public enum Family { INDIA_MACRO, SURPRISE, GLOBAL, COMPANY, SECTOR, DOMESTIC }
    public enum Availability { QUALIFIED, PARTIAL, CONFIRMED_NO_NEWS, MISSING, WITHHELD }
    public enum AuthorityState { UNAVAILABLE }

    public record ConsumerSelection(String exchangePolicy, List<ConsumerContract.Selection> targets, boolean requireConsumerAvailability,
            Set<ConsumerContract.Category> categories) {
        public ConsumerSelection(String exchangePolicy, List<ConsumerContract.Selection> targets, boolean requireConsumerAvailability) {
            this(exchangePolicy, targets, requireConsumerAvailability, Set.of(ConsumerContract.Category.COMPANY_NEWS,
                    ConsumerContract.Category.RELATIONSHIP_NEWS, ConsumerContract.Category.SECTOR_NEWS));
        }

        public ConsumerSelection {
            exchangePolicy = identifier(exchangePolicy);
            targets = List.copyOf(targets);
            categories = Set.copyOf(categories);
            var news = Set.of(ConsumerContract.Category.COMPANY_NEWS, ConsumerContract.Category.RELATIONSHIP_NEWS, ConsumerContract.Category.SECTOR_NEWS);
            if (targets.isEmpty() || targets.size() > 32 || categories.isEmpty() || !news.containsAll(categories))
                throw new IllegalArgumentException("Invalid historical target bounds or categories");
        }
    }

    public record Policy(String version, int maximumCuts, List<EventEvidence.Pointer> events,
            Optional<ReleaseSeries.Key> surprise, Optional<ConsumerSelection> consumer) {
        public Policy {
            version = identifier(version);
            if (events.size() > 128) throw new IllegalArgumentException("Too many historical event inputs");
            events = events.stream().distinct().sorted(Comparator.comparing(value -> value.revision().revisionId().key()
                    + value.category() + value.role())).toList();
            Objects.requireNonNull(surprise);
            Objects.requireNonNull(consumer);
            if (maximumCuts < 1 || maximumCuts > 128
                    || events.stream().map(EventEvidence.Pointer::key).map(EventEvidence.Key::dataset).anyMatch(HistoricalReconstruction::outcomeDataset)) {
                throw new IllegalArgumentException("Invalid historical research bounds or outcome input");
            }
        }
    }

    /** A pin identifies the entire qualified view initially issued for these coordinates. */
    public record Request(Cut decision, EventSpan effective, EventModel.Horizon horizon, Optional<Cut> comparison,
            Optional<Cut> producerCut, Optional<String> pin) {
        public Request {
            knowledgeCut(decision);
            Objects.requireNonNull(effective);
            Objects.requireNonNull(horizon);
            Objects.requireNonNull(comparison);
            Objects.requireNonNull(producerCut);
            pin = pin.map(com.zerored.gmie.source.SourceCatalog::identifier);
            if (effective.through().isAfter(decision.decisionAt())) throw new IllegalArgumentException("Future effective interval");
            comparison.ifPresent(earlier -> {
                knowledgeCut(earlier);
                if (!earlier.decisionAt().isBefore(producerCut.orElse(decision).decisionAt())) throw new IllegalArgumentException("Invalid comparison cut");
            });
            producerCut.ifPresent(earlier -> {
                knowledgeCut(earlier);
                if (!earlier.decisionAt().isBefore(decision.decisionAt()) || effective.through().isAfter(earlier.decisionAt()))
                    throw new IllegalArgumentException("Invalid producer cut");
            });
        }
    }

    public record Clock(TemporalEvidence.Field field, TemporalEvidence.Precision precision, TemporalEvidence.Origin origin,
            Optional<TemporalEvidence.Bounds> bounds, Optional<java.time.LocalDate> sourceDate,
            Optional<java.time.ZoneId> sourceZone, Optional<TemporalEvidence.Position> position) { }
    public record Grant(String reference, int version, Instant expires) { }
    public record Evidence(DatasetId dataset, String revision, Optional<String> predecessor, List<String> lineage,
            List<Clock> clocks, Optional<TemporalEvidence.Window> valid, Optional<TemporalEvidence.Window> effective,
            Optional<Instant> committed, List<Grant> grants, Observation.Coverage coverage) {
        public Evidence {
            lineage = List.copyOf(lineage);
            clocks = List.copyOf(clocks);
            grants = List.copyOf(grants);
        }
        public Optional<Clock> clock(TemporalEvidence.Field field) { return clocks.stream().filter(value -> value.field() == field).findFirst(); }
    }
    public record Quantity(String series, BigDecimal value, String unit, Optional<String> basis) { }
    public record Claim(EventTaxonomy.Field field, EventTaxonomy.Stage stage, EventModel.ComponentState state,
            Optional<Quantity> value, List<Evidence> evidence) {
        public Claim { evidence = List.copyOf(evidence); }
    }
    public record Event(String canonical, String edition, Optional<String> previous, EventTaxonomy.Kind kind,
            EventModel.EvidenceState state, EventModel.Exposure exposure, List<String> exposureReferences,
            List<EventModel.Novelty> novelty, List<EventModel.Channel> channels, List<Claim> claims) {
        public Event {
            exposureReferences = List.copyOf(exposureReferences);
            novelty = List.copyOf(novelty);
            channels = List.copyOf(channels);
            claims = List.copyOf(claims);
        }
    }
    public record Slice(String cell, Optional<String> definition, Family family, String role, ContextModel.State state,
            Optional<Quantity> value, Optional<Evidence> evidence, ContextModel.SessionRelation alignment,
            Optional<GlobalSession> sourceSession, Optional<GlobalSession> targetSession, Optional<ContextModel.Age> age,
            ContextModel.State coverageState, Optional<Observation.Coverage> observationCoverage, Optional<Evidence> coverageEvidence,
            Optional<Evidence> domesticAuthority) {
        public String edition() { return versionedSourceKey("historical-cell-v1", toString()); }
    }
    public record Calendar(String name, TemporalEvidence.Window coverage, List<GlobalSession> sessions, Evidence proof) {
        public Calendar { sessions = List.copyOf(sessions); }
    }
    public record Difference(String id, SurpriseModel.DifferenceKind kind, Quantity value, Evidence actual, Evidence expected, Cut expectationCut) { }
    public record Gap(Family family, String key, String reason) { }
    public record FamilyCoverage(Family family, Availability state, List<String> reasons) {
        public FamilyCoverage { reasons = List.copyOf(reasons); }
    }

    /** Immutable minimized result. Pinned failures carry no fallback features. */
    public record Manifest(String id, String algorithm, String policy, Cut decision, EventSpan effective, EventModel.Horizon horizon,
            Optional<Cut> comparison, Optional<Cut> producerCut, State state, List<String> versions, Optional<Calendar> calendar,
            List<Event> events, List<Slice> context, List<Difference> surprises, List<ConsumerContract.Item> news,
            List<Gap> gaps, List<FamilyCoverage> coverage, AuthorityState weights) {
        public Manifest {
            versions = List.copyOf(versions);
            events = List.copyOf(events);
            context = List.copyOf(context);
            surprises = List.copyOf(surprises);
            news = List.copyOf(news);
            gaps = List.copyOf(gaps);
            coverage = List.copyOf(coverage);
        }
    }

    /** Only the reconstructor can assemble a population for impact studies. */
    public static final class Population {
        private final HistoricalReconstruction owner;
        private final List<Request> requests;
        private final List<Manifest> cuts;
        private Population(HistoricalReconstruction owner, List<Request> requests, List<Manifest> cuts) {
            this.owner = owner;
            this.requests = List.copyOf(requests);
            this.cuts = List.copyOf(cuts);
        }
        public List<Manifest> cuts() { return cuts; }
        boolean stillQualified() {
            return java.util.stream.IntStream.range(0, cuts.size()).allMatch(index -> {
                var manifest = cuts.get(index);
                return manifest.state() != State.AVAILABLE || manifest.equals(owner.reconstruct(requests.get(index)));
            });
        }
    }

    private record FeatureSet(List<Event> events, List<Slice> context, List<Difference> surprises, List<ConsumerContract.Item> news,
            List<Gap> gaps, List<String> versions, Optional<Calendar> calendar) { }

    private final GmieProperties settings;
    private final Policy policy;
    private final EventEngine events;
    private final MarketContextEngine context;
    private final Optional<ConsumerExchange> consumer;

    public Optional<Instant> releaseUntil(DatasetId dataset, String recipient, Instant now) {
        return context.releaseUntil(dataset, recipient, now);
    }

    public HistoricalReconstruction(GmieProperties settings, Policy policy, EventEngine events, MarketContextEngine context,
            Optional<ConsumerExchange> consumer) {
        this.settings = Objects.requireNonNull(settings);
        this.policy = Objects.requireNonNull(policy);
        this.events = Objects.requireNonNull(events);
        this.context = Objects.requireNonNull(context);
        this.consumer = Objects.requireNonNull(consumer);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || !settings.enabledProviders().isEmpty()
                || policy.consumer().isPresent() != consumer.isPresent()
                || consumer.stream().flatMap(exchange -> exchange.evidenceDatasets().stream()).anyMatch(HistoricalReconstruction::outcomeDataset))
            throw new IllegalArgumentException("Invalid synthetic historical plan");
    }

    public Population reconstructAll(List<Request> requests) {
        if (requests.isEmpty() || requests.size() > policy.maximumCuts()) throw new IllegalArgumentException("Unbounded historical cuts");
        var ordered = requests.stream().sorted(Comparator.comparing((Request request) -> request.decision().decisionAt())
                .thenComparing(request -> request.horizon().toString())).toList();
        if (ordered.stream().map(request -> List.of(request.decision(), request.horizon())).distinct().count() != ordered.size()) {
            throw new IllegalArgumentException("Unbounded or duplicate historical cuts");
        }
        return new Population(this, ordered, ordered.stream().map(this::reconstruct).toList());
    }

    public Manifest reconstruct(Request request) {
        if (!supports(request.horizon(), settings)) throw new IllegalArgumentException("Unconfigured historical horizon");
        var first = read(request);
        if (!first.equals(read(request))) return withheld(request, State.SUPPORT_CHANGED);
        var manifest = manifest(request, State.AVAILABLE, first);
        return request.pin().filter(pin -> !pin.equals(manifest.id())).isPresent() ? withheld(request, State.PIN_UNAVAILABLE) : manifest;
    }

    private FeatureSet read(Request request) {
        var viewed = events.evaluate(new EventModel.Request(request.decision(), request.comparison(), request.horizon(), policy.events()));
        var surprise = policy.surprise().map(key -> new SurpriseModel.Request(key, request.decision(), request.horizon(),
                request.comparison(), Optional.empty(), Optional.empty()));
        var market = context.evaluate(new ContextModel.Request("historical-fixture", request.decision(), request.horizon(), surprise)).manifest();
        var gaps = new ArrayList<Gap>();
        var versions = new ArrayList<>(List.of(viewed.policy(), viewed.taxonomy(), market.policy()));
        viewed.withheld().forEach(gap -> {
            // A future, unproven source reference can never alter an earlier manifest.
            if (!viewed.knownLater().contains(gap.pointer().revision()) && gap.status() != EventEvidence.Status.SUPERSEDED
                    && gap.status() != EventEvidence.Status.OTHER_EDITION)
                gaps.add(new Gap(eventGapFamily(gap.pointer()), gap.pointer().revision().logicalId().key(), gap.status().name()));
        });
        var eventViews = viewed.events().stream().map(HistoricalReconstruction::event).sorted(Comparator.comparing(Event::canonical)).toList();
        var cells = market.cells().stream().map(this::slice).sorted(Comparator.comparing(Slice::cell)).toList();
        cells.stream().filter(cell -> cell.state() != ContextModel.State.QUALIFIED).forEach(cell ->
                gaps.add(new Gap(cell.family(), cell.cell(), cell.state().name())));
        var calendar = market.domestic().calendar().definition().flatMap(def ->
                market.domestic().calendar().support().map(support -> new Calendar(def.name(), def.covered(), def.sessions(), evidence(support))));
        if (calendar.isEmpty()) gaps.add(new Gap(Family.DOMESTIC, "calendar", market.domestic().calendar().state().name()));
        var differences = new ArrayList<Difference>();
        market.surprise().ifPresent(assessment -> {
            versions.add(assessment.policy());
            versions.add(assessment.seriesContract());
            assessment.initialSurprise().value().map(HistoricalReconstruction::difference).ifPresent(differences::add);
            assessment.revisionSurprise().value().map(HistoricalReconstruction::difference).ifPresent(differences::add);
            if (assessment.initialSurprise().value().isEmpty()) gaps.add(new Gap(Family.SURPRISE, "initial", assessment.initialSurprise().reason().name()));
        });
        if (surprise.isPresent() && market.surprise().isEmpty()) gaps.add(new Gap(Family.SURPRISE, "release", market.surpriseState().name()));
        var news = readNews(request, gaps, versions);
        var scopedEvidence = java.util.stream.Stream.concat(eventViews.stream().flatMap(event -> event.claims().stream())
                .flatMap(claim -> claim.evidence().stream()), cells.stream().flatMap(cell -> cell.evidence().stream()));
        var sources = java.util.stream.Stream.concat(scopedEvidence, java.util.stream.Stream.concat(
                calendar.stream().map(Calendar::proof), java.util.stream.Stream.concat(cells.stream().flatMap(cell -> cell.coverageEvidence().stream()),
                        differences.stream().flatMap(difference -> java.util.stream.Stream.of(difference.actual(), difference.expected())))));
        if (sources.anyMatch(value -> outcomeDataset(value.dataset()))) throw new IllegalArgumentException("Outcome dataset in feature plan");
        return new FeatureSet(eventViews, cells, List.copyOf(differences), news, gaps.stream().distinct()
                .sorted(Comparator.comparing(Gap::family).thenComparing(Gap::key).thenComparing(Gap::reason)).toList(),
                versions.stream().distinct().sorted().toList(), calendar);
    }

    private List<ConsumerContract.Item> readNews(Request request, List<Gap> gaps, List<String> versions) {
        if (consumer.isEmpty()) return List.of();
        var config = policy.consumer().orElseThrow();
        var producer = request.producerCut().orElse(request.decision());
        if (config.requireConsumerAvailability() && request.producerCut().isEmpty()) {
            gaps.add(new Gap(Family.COMPANY, "consumer", "CONSUMER_AVAILABILITY_REQUIRED"));
            gaps.add(new Gap(Family.SECTOR, "consumer", "CONSUMER_AVAILABILITY_REQUIRED"));
            return List.of();
        }
        var response = consumer.orElseThrow().retrieve(new ConsumerContract.Request(ConsumerContract.VERSION, config.exchangePolicy(),
                "historical-fixture", ConsumerContract.Role.CONSTITUENT_ENGINE, ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH,
                ConstituentAuthority.INDEX, config.targets(), producer, request.effective(), request.comparison(), request.horizon(),
                config.categories(), ConsumerContract.CoverageRequirement.BEST_EFFORT, request.producerCut().map(ignored -> request.decision())));
        if (response.state() != ConsumerContract.ResponseState.AVAILABLE) {
            gaps.add(new Gap(Family.COMPANY, "exchange", response.state().name()));
            gaps.add(new Gap(Family.SECTOR, "exchange", response.state().name()));
        }
        response.newsPolicy().ifPresent(versions::add);
        response.interpreter().ifPresent(versions::add);
        versions.add(response.policyVersion());
        return response.items().stream().filter(item -> {
            if (config.requireConsumerAvailability() && item.consumerAvailability().isEmpty()) {
                gaps.add(new Gap(newsFamily(item), item.target().key(), "CONSUMER_AVAILABILITY_UNPROVEN"));
                return false;
            }
            return true;
        }).map(HistoricalReconstruction::historicalNews).peek(item -> {
            if (item.state() != ConsumerContract.State.QUALIFIED)
                gaps.add(new Gap(newsFamily(item), item.target().key(), item.state().name()));
        }).sorted(Comparator.comparing(HistoricalReconstruction::newsFamily).thenComparing(item -> item.target().key())).toList();
    }

    private static ConsumerContract.Item historicalNews(ConsumerContract.Item item) {
        if (item.consumerAvailability().isPresent()) return item;
        // The exchange can diagnose a definitely later delivery. An as-of manifest carries only its known view.
        var statuses = item.dispositions().stream().filter(status -> status.state() != com.zerored.gmie.news.NewsModel.State.LATER)
                .map(status -> status.category() == ConsumerContract.Category.RELATIONSHIP_NEWS
                        && status.state() == com.zerored.gmie.news.NewsModel.State.OUT_OF_SCOPE
                            ? new ConsumerContract.Disposition(status.scope(), status.category(), com.zerored.gmie.news.NewsModel.State.MEMBERSHIP_UNAVAILABLE)
                            : status).distinct().toList();
        var state = item.state() == ConsumerContract.State.TEMPORALLY_UNAVAILABLE && statuses.isEmpty()
                ? ConsumerContract.State.DEGRADED : item.state();
        var id = versionedSourceKey("historical-news-v1", item.target().key(), state.name(), item.authority().toString(),
                item.events().toString(), item.coverage().toString(), statuses.toString(), Boolean.toString(item.coverageSufficient()),
                item.grants().toString());
        return new ConsumerContract.Item(id, item.target(), state, item.authority(), item.events(), item.coverage(), statuses,
                item.coverageSufficient(), item.grants(), item.earliestGrantExpiry(), item.consumerAvailability());
    }

    static Family newsFamily(ConsumerContract.Item item) {
        return item.target() instanceof com.zerored.gmie.news.NewsPlanning.SectorTarget ? Family.SECTOR : Family.COMPANY;
    }

    static Family family(EventTaxonomy.Kind kind) {
        return switch (kind.family()) {
            case GLOBAL_MARKET, GLOBAL_MACRO, GEOPOLITICAL -> Family.GLOBAL;
            case CORPORATE -> kind == EventTaxonomy.Kind.SECTOR_DEVELOPMENT ? Family.SECTOR : Family.COMPANY;
            default -> Family.INDIA_MACRO;
        };
    }

    private static Family eventGapFamily(EventEvidence.Pointer pointer) {
        return pointer.category() == com.zerored.gmie.source.SourceCatalog.Category.MARKET ? Family.GLOBAL : Family.INDIA_MACRO;
    }

    private static Event event(EventModel.Event event) {
        var claims = event.components().stream().map(component -> new Claim(component.field(), component.stage(), component.state(),
                component.preferred().flatMap(value -> quantity(value.evidence())), component.claims().stream()
                        .map(value -> evidence(value.evidence(), value.binding().revisions(), value.permissionEvidence(),
                                value.binding().journalVisibleAt())).sorted(Comparator.comparing(Evidence::revision)).toList()))
                .sorted(Comparator.comparing(Claim::field).thenComparing(Claim::toString)).toList();
        return new Event(event.id(), event.revision(), event.comparedRevision(), event.coordinates().kind(), event.relevance().evidence(),
                event.relevance().exposure(), event.relevance().exposureEvidence().stream().map(value -> value.revisionId().key()).sorted().toList(),
                event.relevance().novelty().stream().sorted().toList(), event.hypotheses().stream().map(EventModel.Hypothesis::channel)
                        .distinct().sorted().toList(), claims);
    }

    private Slice slice(ContextModel.Cell cell) {
        var family = switch (context.domain(cell.key())) {
            case GLOBAL -> Family.GLOBAL;
            case DOMESTIC -> Family.DOMESTIC;
            case INDIA_MACRO -> Family.INDIA_MACRO;
        };
        return new Slice(cell.key(), cell.description().map(ContextModel.Description::version), family, cell.role().name(), cell.state(),
                cell.evidence().flatMap(value -> quantity(value.fact())), cell.evidence().map(HistoricalReconstruction::evidence),
                cell.alignment().relationship(), cell.alignment().sourceSession(), cell.alignment().target(), cell.age(), cell.coverage().state(),
                cell.coverage().health().map(ContextModel.Health::coverage), cell.coverage().proof().map(HistoricalReconstruction::evidence),
                cell.domesticAuthority().map(authority -> evidence(authority.evidence())));
    }

    static Optional<Quantity> quantity(Observation observation) {
        return observation.value().flatMap(value -> switch (value) {
            case Observation.MarketValue v -> Optional.of(new Quantity(v.instrument(), v.value(), v.unit().name(), Optional.of(v.basis().name())));
            case Observation.EconomicValue v -> Optional.of(new Quantity(v.series(), v.value(), v.unit().name(), Optional.empty()));
            case Observation.ReportValue v -> Optional.of(new Quantity(v.series(), v.value(), v.unit().name(), Optional.empty()));
            default -> Optional.empty();
        });
    }

    private static Difference difference(SurpriseModel.Surprise surprise) {
        var actual = surprise.actual();
        var expected = surprise.expectation();
        var difference = surprise.difference();
        return new Difference(difference.evidenceId(), difference.kind(),
                new Quantity(actual.release().series().nativeSeries(), difference.value(), difference.unit().name(), Optional.empty()),
                evidence(actual.edition(), actual.predecessor(), actual.binding().revisions(), actual.clocks(), actual.grants(),
                        actual.binding().journalVisibleAt(), actual.coverage()), evidence(expected.declaration().pointer().revision(),
                        expected.binding().revisions().reversed().stream().skip(1).findFirst(), expected.binding().revisions(),
                        expected.clocks(), expected.grants(), expected.journalVisibleAt(), expected.coverage()), expected.preReleaseCut());
    }

    static Evidence evidence(EventEvidence.Read read) {
        return evidence(read.observation().orElseThrow(), read.lineage().stream().map(Eligibility.Edition::reference).toList(),
                read.grants(), read.journalVisibleAt());
    }

    private static Evidence evidence(ContextModel.Support support) {
        return evidence(support.fact(), support.lineage().stream().map(Eligibility.Edition::reference).toList(), support.grants(), support.journalVisibleAt());
    }

    private static Evidence evidence(Observation fact, List<RevisionRef> lineage, List<EventEvidence.GrantWitness> grants,
            Optional<Instant> committed) {
        return evidence(fact.claim().revision(), fact.claim().predecessor(), lineage, fact.temporal(), grants, committed, fact.coverage());
    }

    private static Evidence evidence(RevisionRef revision, Optional<RevisionRef> predecessor, List<RevisionRef> lineage,
            TemporalEvidence temporal, List<EventEvidence.GrantWitness> grants, Optional<Instant> committed, Observation.Coverage coverage) {
        var clocks = temporal.clocks().entrySet().stream().sorted(java.util.Map.Entry.comparingByKey()).map(entry ->
                new Clock(entry.getKey(), entry.getValue().precision(), entry.getValue().origin(), entry.getValue().bounds(),
                        entry.getValue().sourceDate(), entry.getValue().sourceZone(), entry.getValue().position())).toList();
        return new Evidence(revision.scope().dataset(), revision.revisionId().key(), predecessor.map(value -> value.revisionId().key()),
                lineage.stream().map(value -> value.revisionId().key()).toList(), clocks, temporal.valid(), temporal.effective(), committed,
                grants.stream().map(grant -> new Grant(versionedSourceKey("historical-grant-v1", grant.grant(), grant.operation().name(), grant.artifact()),
                        grant.revision(), grant.expiresAt())).sorted(Comparator.comparing(Grant::reference).thenComparingInt(Grant::version)
                                .thenComparing(Grant::expires)).toList(), coverage);
    }

    private Manifest withheld(Request request, State state) {
        return manifest(request, state, new FeatureSet(List.of(), List.of(), List.of(), List.of(),
                java.util.Arrays.stream(Family.values()).map(family -> new Gap(family, "reconstruction", state.name())).toList(),
                List.of(), Optional.empty()));
    }

    private Manifest manifest(Request request, State state, FeatureSet evidence) {
        var completeness = java.util.Arrays.stream(Family.values()).map(family -> coverage(family, evidence, request.effective())).toList();
        var id = versionedSourceKey(VERSION, policy.version(), request.decision().toString(), request.effective().toString(), request.horizon().toString(),
                request.comparison().toString(), request.producerCut().toString(), state.name(), evidence.toString(), completeness.toString());
        return new Manifest(id, VERSION, policy.version(), request.decision(), request.effective(), request.horizon(), request.comparison(),
                request.producerCut(), state, evidence.versions(), evidence.calendar(), evidence.events(), evidence.context(), evidence.surprises(),
                evidence.news(), evidence.gaps(), completeness, AuthorityState.UNAVAILABLE);
    }

    private static FamilyCoverage coverage(Family family, FeatureSet evidence, EventSpan effective) {
        var reasons = new TreeSet<String>();
        evidence.gaps().stream().filter(gap -> gap.family() == family).map(Gap::reason).forEach(reasons::add);
        var news = evidence.news().stream().filter(item -> newsFamily(item) == family).toList();
        news.stream().flatMap(item -> item.coverage().stream()).filter(coverage -> coverage.state() != ConsumerContract.CoverageState.OBSERVED
                && coverage.state() != ConsumerContract.CoverageState.NO_QUALIFYING_NEWS).map(coverage -> coverage.state().name()).forEach(reasons::add);
        boolean observed = evidence.events().stream().anyMatch(event -> family(event.kind()) == family && event.state() == EventModel.EvidenceState.QUALIFIED)
                || evidence.context().stream().anyMatch(slice -> slice.family() == family && slice.state() == ContextModel.State.QUALIFIED)
                || news.stream().flatMap(item -> item.events().stream()).anyMatch(event -> event.state() == ConsumerContract.EventState.QUALIFIED
                        || event.state() == ConsumerContract.EventState.CORRECTION)
                || family == Family.SURPRISE && !evidence.surprises().isEmpty();
        boolean quiet = !news.isEmpty() && news.stream().allMatch(item -> item.coverageSufficient() && !item.coverage().isEmpty()
                && item.events().isEmpty() && item.coverage().stream().allMatch(coverage -> coverage.state() == ConsumerContract.CoverageState.NO_QUALIFYING_NEWS
                        && coverage.interval().filter(interval -> interval.contains(effective.from()) && interval.contains(effective.through())).isPresent()));
        var state = observed ? (reasons.isEmpty() ? Availability.QUALIFIED : Availability.PARTIAL)
                : quiet && reasons.isEmpty() ? Availability.CONFIRMED_NO_NEWS : reasons.isEmpty() ? Availability.MISSING : Availability.WITHHELD;
        return new FamilyCoverage(family, state, List.copyOf(reasons));
    }

    static boolean outcomeDataset(DatasetId dataset) {
        return com.zerored.gmie.source.SourceCatalog.researchOutcomeDataset(dataset);
    }

    static boolean supports(EventModel.Horizon horizon, GmieProperties settings) {
        return switch (horizon) {
            case EventModel.Forecast forecast -> settings.forecastMinutes().contains(forecast.minutes());
            case EventModel.Research research -> settings.researchWindows().contains(research.window());
        };
    }

    static void knowledgeCut(Cut cut) {
        if (!com.zerored.gmie.news.NewsModel.Request.valid(cut)) throw new IllegalArgumentException("Synthetic knowledge cut required");
    }
}

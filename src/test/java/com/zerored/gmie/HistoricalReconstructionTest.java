package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.NewsEngineTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.news.NewsEvidence;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.research.HistoricalReconstruction.*;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence.*;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class HistoricalReconstructionTest {
    static final GmieProperties CONFIG = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 3, 5, 10, 15, 25),
            Set.of(GmieProperties.ResearchWindow.values()), null, null);
    static final DatasetId MACRO = new DatasetId(PROVIDER, "event-memory-history-macro");

    @Test
    void equivalentAndFutureInputPlansProduceTheSameEarlierManifest() {
        var original = economic(MACRO, "release", 15);
        var correction = revised(original, "second", Observation.Change.CORRECTION, original.claim().revision(), at(75));
        var future = economic(MACRO, "other", 72);
        var old = build(List.of(original), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()));
        var newer = build(List.of(future, correction, original), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()));
        var request = request(60);
        var first = old.reconstruct(request);
        assertEquals(State.AVAILABLE, first.state());
        assertEquals(1, first.events().size());
        assertEquals(first, old.reconstruct(request));
        assertEquals(first, newer.reconstruct(request));
        assertEquals(first, newer.reconstruct(pin(request, first.id())));
        assertTrue(first.events().getFirst().exposureReferences().isEmpty());
        assertEquals(AuthorityState.UNAVAILABLE, first.weights());
        var atCorrection = newer.reconstruct(request(85));
        assertNotEquals(first.events().getFirst().edition(), atCorrection.events().stream()
                .filter(event -> event.canonical().equals(first.events().getFirst().canonical())).findFirst().orElseThrow().edition());
        assertEquals(State.PIN_UNAVAILABLE, old.reconstruct(pin(request(85), atCorrection.id())).state());
        assertTrue(old.reconstruct(pin(request(85), atCorrection.id())).events().isEmpty());
    }

    @Test
    void companyReconstructionDoesNotPromoteContextOrImpendingRemovalAndPreservesWithdrawals() {
        var fixture = new Fixture(true);
        var first = fixture.story("Aurora reported higher profit.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var peer = fixture.story("Terra reported a supply disruption.", SUPPLY_WATCH, NewsEvidence.Geography.INTERNATIONAL);
        var direct = new NewsModel.Delivery(peer.edition(), fixture.scope(SUPPLIER_WATCH, NewsEvidence.Geography.INTERNATIONAL));
        var revision = fixture.change(first, Observation.Change.CORRECTION, "Aurora reported lower profit.", 64);
        var withdrawal = fixture.change(revision, Observation.Change.WITHDRAWAL, "", 79);
        var deliveries = List.of(first, peer, direct, revision, withdrawal);
        var engine = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions()));
        var earlier = engine.reconstruct(request(58));
        assertTrue(earlier.news().getFirst().events().stream().anyMatch(event ->
                event.sentiment().orElseThrow() == com.zerored.gmie.news.FinancialTextInterpreter.Sentiment.POSITIVE));
        assertTrue(earlier.news().getFirst().events().stream().flatMap(event -> event.findings().stream()).anyMatch(finding -> finding.relationship().isPresent()));
        assertTrue(earlier.news().stream().filter(item -> item.target().equals(SUPPLIER_WATCH.target())).allMatch(item -> item.events().isEmpty()));
        var later = engine.reconstruct(request(88, Optional.of(cut(74))));
        assertTrue(later.news().getFirst().events().stream().anyMatch(event ->
                event.state() == ConsumerContract.EventState.WITHDRAWAL && event.sentiment().isEmpty()));
        assertTrue(engine.reconstruct(request(115)).news().getFirst().events().isEmpty());
        assertEquals(earlier, engine.reconstruct(pin(request(58), earlier.id())));
    }

    @Test
    void missingCoverageCannotBecomeNeutralOrQuietAndConsumerKnowledgeIsIndependent() {
        var fixture = new Fixture();
        var scope = fixture.scope(A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var check = fixture.monitor(scope, NewsModel.MonitorState.COMPLETE, 0);
        var missing = build(List.of(), List.of(), Set.of(scope), List.of(), fixture, false, context(sessions())).reconstruct(request(66));
        var monitoring = build(List.of(), List.of(), Set.of(scope), List.of(check), fixture, false, context(sessions()));
        assertNotEquals(Availability.CONFIRMED_NO_NEWS, company(monitoring.reconstruct(request(66))));
        var covered = new Request(cut(66), new EventSpan(at(10), at(25)), new EventModel.Forecast(1),
                Optional.empty(), Optional.empty(), Optional.empty());
        var quiet = monitoring.reconstruct(covered);
        assertNotEquals(Availability.CONFIRMED_NO_NEWS, company(missing));
        assertEquals(Availability.CONFIRMED_NO_NEWS, company(quiet));
        assertTrue(quiet.news().stream().allMatch(item -> item.events().isEmpty()));

        var delivery = fixture.story("Aurora published its routine AGM notice.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var feature = build(List.of(), List.of(delivery), Set.of(scope), List.of(), fixture, false, context(sessions())).reconstruct(request(66));
        assertEquals(com.zerored.gmie.news.FinancialTextInterpreter.Sentiment.NEUTRAL, feature.news().getFirst().events().getFirst().sentiment().orElseThrow());
        var consumerOnly = build(List.of(), List.of(delivery), Set.of(scope), List.of(), fixture, true, context(sessions()));
        var unavailable = consumerOnly.reconstruct(new Request(cut(70), request(66).effective(), new EventModel.Forecast(1),
                Optional.empty(), Optional.of(cut(66)), Optional.empty()));
        assertTrue(unavailable.news().isEmpty());
        assertTrue(unavailable.gaps().stream().anyMatch(gap -> gap.reason().equals("CONSUMER_AVAILABILITY_UNPROVEN")));
    }

    @Test
    void supportedSurvivorshipAliasSectorAndRelationshipViewsRemainCutSpecific() {
        var fixture = new Fixture();
        fixture.authority(new com.zerored.gmie.constituent.ConstituentAuthority.Alias("ambiguous-new", B_WATCH.target().company(),
                com.zerored.gmie.constituent.ConstituentAuthority.AliasKind.OFFICIAL_NAME, "Aurora", Optional.empty(), COVERED), 70);
        var story = fixture.story("Aurora reported higher profit.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var energy = fixture.story("Energy reported falling demand.", ENERGY, NewsEvidence.Geography.DOMESTIC);
        var deliveries = List.of(story, energy);
        var research = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions()));
        var earlier = research.reconstruct(request(60));
        assertTrue(earlier.news().stream().filter(item -> item.target().equals(ENERGY.target())).anyMatch(item ->
                item.authority().orElseThrow().assignments().stream().anyMatch(a -> a.sector().version().equals("v1"))));
        assertFalse(earlier.news().getFirst().events().isEmpty());
        assertTrue(research.reconstruct(request(90)).news().getFirst().events().isEmpty());
        assertEquals(earlier, research.reconstruct(pin(request(60), earlier.id())));
    }

    @Test
    void qualifiedSectorAndRelationshipCorrectionsAffectOnlyLaterCuts() {
        var fixture = new Fixture();
        var companyB = B_WATCH.target().company();
        var exposure = new NewsPlanning.RelationshipWatch("Terra", B_WATCH.target());
        var report = fixture.story("Terra reported a supply disruption.", exposure, NewsEvidence.Geography.INTERNATIONAL);
        var sector = fixture.story("Energy reported falling demand.", ENERGY, NewsEvidence.Geography.DOMESTIC);
        var deliveries = List.of(report, sector);
        var old = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions())).reconstruct(request(65));
        fixture.authority(new com.zerored.gmie.constituent.ConstituentAuthority.SectorAssignment("first-energy", A, "fixture", "v1",
                new com.zerored.gmie.constituent.ConstituentAuthority.Taxon("services", Optional.empty()),
                com.zerored.gmie.constituent.ConstituentAuthority.Classification.PRIMARY, COVERED),
                75, Observation.Change.CORRECTION, fixture.sectorRevision);
        fixture.authority(new com.zerored.gmie.constituent.ConstituentAuthority.Relationship("supplier-b",
                SUPPLIER_WATCH.target().company(), companyB, companyB,
                com.zerored.gmie.constituent.ConstituentAuthority.RelationKind.SUPPLIER_TO,
                com.zerored.gmie.constituent.ConstituentAuthority.Certainty.VERIFIED, "invented-supply", COVERED), 75);
        var research = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions()));
        assertEquals(old, research.reconstruct(request(65)));
        assertTrue(old.news().getFirst().events().isEmpty());
        assertFalse(old.news().getLast().events().isEmpty());
        var current = research.reconstruct(request(85));
        assertTrue(current.news().getFirst().events().stream().flatMap(event -> event.findings().stream()).anyMatch(finding -> finding.relationship().isPresent()));
        assertTrue(current.news().getLast().events().isEmpty());
    }

    @Test
    void membershipAdditionAndHistoricalNameEvidenceDoNotQualifyBeforeTheirCuts() {
        var fixture = new Fixture(true);
        fixture.authority(new com.zerored.gmie.constituent.ConstituentAuthority.Alias("renamed-boreal",
                B_WATCH.target().company(), com.zerored.gmie.constituent.ConstituentAuthority.AliasKind.OFFICIAL_NAME, "Boreal Renewed",
                Optional.empty(), new Window(at(100), at(1200))), 141);
        var before = fixture.story("Boreal reported higher profit.", B_WATCH, NewsEvidence.Geography.DOMESTIC);
        var later = fixture.add(new NewsEvidence.StoryId("wire", "post-addition"), Observation.Change.ORIGINAL, null, NewsEvidence.Geography.DOMESTIC,
                B_WATCH, "Boreal Renewed reported higher profit.", Optional.empty(), "en", NewsEvidence.Authority.INDEPENDENT_REPORT,
                null, null, 130, 137);
        var deliveries = List.of(before, later);
        var engine = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions()));
        assertTrue(engine.reconstruct(request(65)).news().getFirst().events().isEmpty());
        var scope = new EventSpan(at(128), at(133));
        var early = new Request(cut(140), scope, new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        var eligible = new Request(cut(150), scope, new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        assertTrue(engine.reconstruct(early).news().getFirst().events().isEmpty());
        assertFalse(engine.reconstruct(eligible).news().getFirst().events().isEmpty());
    }

    static HistoricalReconstruction build(List<Observation> facts, List<NewsModel.Delivery> deliveries, Set<NewsPlanning.Scope> scopes,
            List<NewsModel.Monitor> monitors, Fixture fixture, boolean requireReceipt, MarketContextEngine context) {
        var inputs = facts.stream().map(HistoricalReconstructionTest::pointer).toList();
        var definitions = new LinkedHashMap<Observation.RevisionRef, EventModel.Definition>();
        var authorities = new java.util.LinkedHashSet<EventModel.Authority>();
        for (var fact : facts) {
            var revision = fact.claim().revision();
            var coordinates = new EventModel.Coordinates("invented-office", "IN", "output", EventTaxonomy.Kind.OTHER_INDIAN_RELEASE,
                    revision.sourceObservation(), "invented-scope", Optional.empty());
            var definition = new EventModel.Definition(coordinates, EventTaxonomy.Field.OUTPUT, "production", EventTaxonomy.Stage.CONFIRMED,
                    Optional.of(new EventModel.Measurement("fixture-series", Optional.of(LocalDate.of(2024, 12, 1)), "IN", "fixture-series",
                            Optional.empty(), Observation.Unit.PERCENT)), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
            definitions.put(revision, definition);
            authorities.add(new EventModel.Authority(MACRO, coordinates.issuer(), coordinates.jurisdiction(), coordinates.kind(),
                    definition.field(), Optional.of("fixture-series")));
        }
        var policy = new EventModel.Policy("history-event-fixture", 64, definitions, Map.of(), authorities, Set.of(), List.of(), List.of());
        var event = new EventEngine(CONFIG, policy, List.of(reader(MACRO, Category.ECONOMIC, facts)));
        var selections = scopes.stream().map(scope -> scope.watch().target()).distinct().sorted(java.util.Comparator.comparing(NewsPlanning.Target::key))
                .map(target -> new ConsumerContract.Selection(target, Optional.empty())).toList();
        // The test exchange permits up to three targets. Order A then Terra then sector where present.
        var config = selections.isEmpty() ? Optional.<ConsumerSelection>empty()
                : Optional.of(new ConsumerSelection("fixture-exchange-policy", selections, requireReceipt));
        var consumer = config.map(unused -> ConstituentConsumerTest.exchange(fixture, deliveries, scopes, monitors,
                ignored -> true, Map.of(), List.of(), Optional.empty(), List.of()));
        return new HistoricalReconstruction(CONFIG, new Policy("history-fixture-policy", 64, inputs, Optional.empty(), config),
                event, context, consumer);
    }

    static Observation economic(DatasetId dataset, String subject, long second) {
        var base = SyntheticFixtures.economic(at(second));
        return new Observation(new Observation.Claim(ref(dataset, subject, "first"), Observation.Change.ORIGINAL, Optional.empty(), "original"),
                base.category(), base.role(), base.value(), base.temporal(), base.provenance(), base.quality(), base.coverage());
    }

    static EventEvidence.Pointer pointer(Observation fact) {
        return new EventEvidence.Pointer(fact.claim().revision(), fact.category(), Optional.empty());
    }

    static EventEvidence reader(DatasetId dataset, Category category, List<Observation> facts) {
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(Entitlement.Operation.RESEARCH, Entitlement.Operation.DERIVE,
                Entitlement.Operation.FINGERPRINT).stream().map(op -> grant(scope(dataset, category, op))).toList());
        return new EventEvidence.Memory(SyntheticFixtures.dataset(dataset), category, rights, policies(), facts);
    }

    static List<GlobalSession> sessions() {
        return List.of(session("one", 0, 400), session("two", 500, 900), session("three", 1000, 1450));
    }

    static GlobalSession session(String id, long from, long until) {
        return new GlobalSession(id, "invented-nifty", "calendar-v1", ZoneOffset.UTC, LocalDate.ofInstant(at(from), ZoneOffset.UTC),
                GlobalSession.Segment.REGULAR, Optional.of(new Window(at(from), at(until))));
    }

    static MarketContextEngine context(List<GlobalSession> sessions) { return context(sessions, List.of()); }

    static MarketContextEngine context(List<GlobalSession> sessions, List<Observation> macro) {
        var source = new DatasetId(PROVIDER, "event-memory-history-calendar");
        var ref = ref(source, "domestic-calendar", "first");
        var pointer = new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty());
        var origin = sessions.stream().flatMap(session -> session.window().stream()).map(Window::from).min(java.time.Instant::compareTo).orElse(at(0));
        var calendar = new ContextModel.Calendar("domestic", new Window(origin.minusSeconds(120), at(8500)), sessions, pointer);
        var observation = new Observation(new Observation.Claim(ref, Observation.Change.ORIGINAL, Optional.empty(), "fixture"),
                Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(calendar.reference())),
                clock(clocks(origin.minusSeconds(30)), Field.CONSUMER_DURABLE, stamp(origin.minusSeconds(29))),
                provenance(), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        var recipes = macro.isEmpty() ? List.<ContextModel.Recipe>of() : List.of(new ContextModel.Recipe("macro-level", Observation.Role.MACRO_BACKGROUND,
                ContextModel.Basic.MACRO, macro.stream().map(HistoricalReconstructionTest::pointer).toList(), Optional.empty()));
        var config = new ContextModel.Policy("history-context-fixture", "domestic", List.of(calendar), recipes, policies());
        return new MarketContextEngine(CONFIG, config, List.of(reader(source, Category.PUBLICATION, List.of(observation)),
                reader(MACRO, Category.ECONOMIC, macro)), Optional.empty());
    }

    static Request request(long when) { return request(when, Optional.empty()); }

    static Request request(long when, Optional<Cut> comparison) {
        return new Request(cut(when), new EventSpan(at(0), at(25)), new EventModel.Forecast(1), comparison, Optional.empty(), Optional.empty());
    }

    private static Request pin(Request request, String pin) {
        return new Request(request.decision(), request.effective(), request.horizon(), request.comparison(), request.producerCut(), Optional.of(pin));
    }

    static Set<NewsPlanning.Scope> scopes(List<NewsModel.Delivery> news) {
        return news.stream().map(NewsModel.Delivery::scope).collect(Collectors.toSet());
    }

    private static Availability company(Manifest manifest) {
        return manifest.coverage().stream().filter(family -> family.family() == Family.COMPANY).findFirst().orElseThrow().state();
    }
}

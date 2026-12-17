package com.zerored.gmie;

import static com.zerored.gmie.NewsEngineTest.*;
import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.consumer.ConsumerContract.Category.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.consumer.ConsumerContract.*;
import com.zerored.gmie.consumer.ConsumerExchange;
import com.zerored.gmie.consumer.ConsumerFixture;
import com.zerored.gmie.consumer.ConsumerPolicy;
import com.zerored.gmie.consumer.ConsumerPolicy.Binding;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.news.FinancialTextInterpreter.Sentiment;
import com.zerored.gmie.news.NewsEvidence;
import com.zerored.gmie.news.NewsEvidence.Geography;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsModel.Delivery;
import com.zerored.gmie.news.NewsModel.MonitorState;
import com.zerored.gmie.news.NewsPlanning.Scope;
import com.zerored.gmie.news.NewsPlanning.SectorTarget;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConstituentConsumerTest {
    private static final Binding NEWS_GRANT = Binding.forDataset(NEWS);
    private static final Binding AUTHORITY_GRANT = Binding.forDataset(AUTHORITY);
    private static final String POLICY = "fixture-exchange-policy";
    private static final String CONSUMER = "invented-constituent-consumer";
    private static final SourceCatalog.Category PUBLICATION = SourceCatalog.Category.PUBLICATION;

    @Test
    void reviewProducerArticleMustMatchConsumerAssertion() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var story = producer.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var conflicting = alternative.story("Aurora reported lower profit.", A_WATCH, Geography.DOMESTIC);
        assertEquals(story.edition().pointer().revision(), conflicting.edition().pointer().revision());
        assertNotEquals(producer.news.getFirst().value(), alternative.news.getFirst().value());
        assertEquals(EventEvidence.Status.AVAILABLE, newsReader(alternative).readAt(story.edition().pointer(), cut(65)).status());

        var item = exchange(producer, alternative, List.of(story), Set.of(story.scope()), List.of(), ignored -> true,
                Map.of(), List.of(), Optional.empty(), List.of()).retrieve(request(65, null, A_TARGET, COMPANY_NEWS)).items().getFirst();
        assertTrue(item.events().isEmpty(), () -> "Returned sentiments " + item.events().stream().map(Event::sentiment).toList()
                + ", item state " + item.state());
        assertFalse(item.coverageSufficient());
        assertTrue(item.dispositions().stream().anyMatch(value -> value.state() == NewsModel.State.CONFLICTED));
        var forged = exchange(producer, alternative, List.of(story), Set.of(story.scope()), List.of(), ignored -> true,
                Map.of(), List.of(), Optional.empty(), List.of());
        var manifest = historical(forged, false).reconstruct(HistoricalReconstructionTest.request(65));
        assertTrue(manifest.news().getFirst().events().isEmpty());
    }

    @Test
    void reviewProducerMonitorMustMatchConsumerAssertion() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var scope = producer.scope(A_WATCH, Geography.DOMESTIC);
        var monitor = producer.monitor(scope, MonitorState.COMPLETE, 0);
        var conflicting = alternative.monitor(scope, MonitorState.FAILED, 0);
        assertEquals(monitor.pointer().revision(), conflicting.pointer().revision());
        assertNotEquals(producer.news.getFirst().value(), alternative.news.getFirst().value());
        assertEquals(EventEvidence.Status.AVAILABLE, newsReader(alternative).readAt(monitor.pointer(), cut(65)).status());

        var requested = request("review", 65, null, List.of(selection(A_TARGET)), Set.of(COMPANY_NEWS),
                CoverageRequirement.COMPLETE_DECLARED_SCOPES, null);
        var item = exchange(producer, alternative, List.of(), Set.of(scope), List.of(monitor), ignored -> true,
                Map.of(), List.of(), Optional.empty(), List.of()).retrieve(requested).items().getFirst();
        assertNotEquals(CoverageState.NO_QUALIFYING_NEWS, item.coverage().getFirst().state(),
                () -> "Coverage " + item.coverage().getFirst().state() + ", sufficient " + item.coverageSufficient());
        assertFalse(item.coverageSufficient());
        assertTrue(Set.of(CoverageState.CONFLICT, CoverageState.PARTIAL).contains(item.coverage().getFirst().state()));
    }

    @Test
    void sameCorrectionWithDifferentVerifiedParentIsWithheld() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var original = producer.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var competingParent = alternative.story("Aurora reported lower revenue.", A_WATCH, Geography.DOMESTIC);
        var correction = producer.change(original, Observation.Change.CORRECTION, "Aurora reported lower profit.", 55);
        var competingCorrection = alternative.change(competingParent, Observation.Change.CORRECTION, "Aurora reported lower profit.", 55);
        var producerRead = newsReader(producer).readAt(correction.edition().pointer(), cut(65));
        var alternativeRead = newsReader(alternative).readAt(competingCorrection.edition().pointer(), cut(65));
        assertEquals(EventEvidence.Status.AVAILABLE, producerRead.status());
        assertEquals(EventEvidence.Status.AVAILABLE, alternativeRead.status());
        assertEquals(producerRead.lineage().getLast(), alternativeRead.lineage().getLast());
        assertNotEquals(producerRead.lineage().getFirst(), alternativeRead.lineage().getFirst());
        var exchange = exchange(producer, alternative, List.of(original, correction), Set.of(original.scope()), List.of(),
                ignored -> true, Map.of(), List.of(), Optional.empty(), List.of());
        var item = exchange.retrieve(request(65, null, A_TARGET, COMPANY_NEWS)).items().getFirst();
        assertTrue(item.events().isEmpty());
        assertTrue(item.dispositions().stream().anyMatch(value -> value.state() == NewsModel.State.CONFLICTED));
        assertTrue(exchange.retrieve(request(65, 45L, A_TARGET, COMPANY_NEWS)).items().getFirst().events().isEmpty());
    }

    @Test
    void aQualifiedCorrectionCannotServeAsTheProducerWithdrawal() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var original = producer.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var matchingParent = alternative.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var withdrawal = producer.change(original, Observation.Change.WITHDRAWAL, "", 55);
        var correction = alternative.change(matchingParent, Observation.Change.CORRECTION, "Aurora reported lower profit.", 55);
        assertEquals(withdrawal.edition().pointer(), correction.edition().pointer());
        assertEquals(EventEvidence.Status.AVAILABLE, newsReader(alternative).readAt(withdrawal.edition().pointer(), cut(65)).status());
        var item = exchange(producer, alternative, List.of(original, withdrawal), Set.of(original.scope()), List.of(),
                ignored -> true, Map.of(), List.of(), Optional.empty(), List.of()).retrieve(request(65, 45L, A_TARGET, COMPANY_NEWS)).items().getFirst();
        assertFalse(item.coverageSufficient());
        assertTrue(item.events().stream().noneMatch(value -> value.sentiment().isPresent() || value.state() == EventState.WITHDRAWAL));
        assertTrue(item.dispositions().stream().anyMatch(value -> value.state() == NewsModel.State.CONFLICTED));
    }

    @Test
    void aMatchingCanonicalContributorCannotHideAConflictingContributor() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var original = producer.canonical("wire-one", "release-a", "Aurora reported higher profit.", NewsEvidence.Authority.INDEPENDENT_REPORT, 30);
        var second = producer.canonical("wire-two", "release-b", "Aurora reported higher profit than last year.",
                NewsEvidence.Authority.INDEPENDENT_REPORT, 40);
        alternative.canonical("wire-one", "release-a", "Aurora reported higher profit.", NewsEvidence.Authority.INDEPENDENT_REPORT, 30);
        alternative.canonical("wire-two", "release-b", "Aurora reported lower profit.", NewsEvidence.Authority.INDEPENDENT_REPORT, 40);
        assertEquals(2, producer.assess(65, null, List.of(original, second)).events().getFirst().contributors().size());
        var monitor = producer.monitor(original.scope(), MonitorState.COMPLETE, 2);
        alternative.monitor(original.scope(), MonitorState.COMPLETE, 2);
        var item = exchange(producer, alternative, List.of(original, second), Set.of(original.scope()), List.of(monitor),
                ignored -> true, Map.of(), List.of(), Optional.empty(), List.of()).retrieve(request(65, null, A_TARGET, COMPANY_NEWS)).items().getFirst();
        assertTrue(item.events().isEmpty());
        assertFalse(item.coverageSufficient());
        assertEquals(CoverageState.CONFLICT, item.coverage().getFirst().state());
        assertTrue(item.coverage().getFirst().latestEligiblePublication().isEmpty());
    }

    @Test
    void equivalentClockCoordinatesPermitDistinctTransportWitnessLabels() {
        var producer = new Fixture();
        var alternative = new Fixture();
        var story = producer.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var redelivery = alternative.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        alternative.clock(redelivery, Field.RECEIPT,
                com.zerored.gmie.temporal.TemporalEvidence.Stamp.exact(at(28),
                        com.zerored.gmie.temporal.TemporalEvidence.Origin.SYNTHETIC, "another-receipt-proof"));
        assertNotEquals(producer.news.getFirst().temporal(), alternative.news.getFirst().temporal());
        var item = exchange(producer, alternative, List.of(story), Set.of(story.scope()), List.of(),
                ignored -> true, Map.of(), List.of(), Optional.empty(), List.of()).retrieve(request(65, null, A_TARGET, COMPANY_NEWS)).items().getFirst();
        assertEquals(Optional.of(Sentiment.POSITIVE), item.events().getFirst().sentiment());
        assertFalse(item.toString().contains("qualified evidence binding"));
    }

    @Test
    void activeMemberGetsDirectNewsWithoutArticleText() {
        var f = new Fixture();
        var text = "Aurora reported higher profit but weakened its outlook.";
        var story = f.story(text, A_WATCH, Geography.DOMESTIC);
        var response = exchange(f, List.of(story)).retrieve(request(65, null, A_TARGET, COMPANY_NEWS));
        var item = response.items().getFirst();
        assertEquals(ResponseState.AVAILABLE, response.state());
        assertEquals(CohortCoverage.COMPLETE_DECLARED_FIXTURE_COHORT, item.authority().orElseThrow().cohortCoverage().orElseThrow());
        assertTrue(item.authority().orElseThrow().membership().isPresent());
        var event = item.events().getFirst();
        assertEquals(Optional.of(Sentiment.MIXED), event.sentiment());
        assertEquals(2, event.findings().size());
        assertEquals(at(20), event.findings().getFirst().timing().occurrence().from());
        assertTrue(event.findings().getFirst().timing().originalPublication().isPresent());
        assertTrue(event.findings().getFirst().publication().isPresent());
        assertFalse(response.toString().contains(text));
        assertFalse(response.toString().contains("fixture-news-document"));
        assertTrue(item.earliestGrantExpiry().isPresent());
    }

    @Test
    void supplierContextRetainsDirectionButCannotBecomeAnIndependentTarget() {
        var f = new Fixture();
        var linked = f.story("Terra reported a supply disruption.", SUPPLY_WATCH, Geography.INTERNATIONAL);
        var direct = new Delivery(linked.edition(), f.scope(SUPPLIER_WATCH, Geography.INTERNATIONAL));
        var exchange = exchange(f, List.of(linked, direct));
        var response = exchange.retrieve(request("supplier", 65, null,
                List.of(selection(A_TARGET), selection(SUPPLIER_WATCH.target())), Set.of(COMPANY_NEWS, RELATIONSHIP_NEWS),
                CoverageRequirement.BEST_EFFORT, null));
        var item = response.items().getFirst();
        var finding = item.events().getFirst().findings().getFirst();
        assertEquals(Optional.of(Sentiment.UNCERTAIN), item.events().getFirst().sentiment());
        assertEquals(NewsModel.Relevance.CONTEXTUAL_EXPOSURE, finding.relevance());
        assertTrue(finding.relationship().orElseThrow().actorToConstituent());
        assertEquals(Optional.of(SUPPLIER_WATCH.target().company().value()), finding.relationship().orElseThrow().actor());
        assertEquals(State.EXCLUDED, response.items().getLast().state());
        assertTrue(response.items().getLast().events().isEmpty());
    }

    @Test
    void separateSectorTargetRequiresExactTaxonomyAndDoesNotBroadcast() {
        var f = new Fixture();
        var sectorStory = f.story("Energy reported falling demand.", ENERGY, Geography.DOMESTIC);
        var unsupported = new SectorTarget("fixture", "v2", ENERGY.target().taxon());
        var exchange = exchange(f, List.of(sectorStory));
        var response = exchange.retrieve(request("sectors", 65, null,
                List.of(selection(ENERGY.target()), selection(A_TARGET), selection(unsupported)), Set.of(COMPANY_NEWS, SECTOR_NEWS),
                CoverageRequirement.BEST_EFFORT, null));
        assertEquals(Optional.of(Sentiment.NEGATIVE), response.items().getFirst().events().getFirst().sentiment());
        assertEquals("v1", response.items().getFirst().authority().orElseThrow().assignments().getFirst().sector().version());
        assertTrue(response.items().get(1).events().isEmpty());
        assertEquals(State.UNSUPPORTED_TAXONOMY, response.items().getLast().state());
    }

    @Test
    void membershipAndAliasAreEffectiveAtOccurrenceAndKnownAtCutoff() {
        var f = new Fixture(true);
        var news = f.story("Aurora raised its guidance.", A_WATCH, Geography.DOMESTIC);
        f.authority(new ConstituentAuthority.Alias("late-alias", A, ConstituentAuthority.AliasKind.OFFICIAL_NAME,
                "Aurora New", Optional.empty(), COVERED), 70);
        var lateAlias = new Selection(A_TARGET, Optional.of(new ConstituentPlan.AliasText("Aurora New", Optional.empty(), Optional.empty())));
        var historical = request(65, null, A_TARGET, COMPANY_NEWS);
        var historicalAlias = request("alias", 65, null, List.of(lateAlias), Set.of(COMPANY_NEWS), CoverageRequirement.BEST_EFFORT, null);
        assertTrue(exchange(f, List.of(news)).retrieve(historicalAlias).items().getFirst().events().isEmpty());
        assertFalse(exchange(f, List.of(news)).retrieve(historical).items().getFirst().events().isEmpty());
        f.authority(new ConstituentAuthority.Alias("collision", B_WATCH.target().company(), ConstituentAuthority.AliasKind.OFFICIAL_NAME,
                "Aurora New", Optional.empty(), COVERED), 76);
        var ambiguous = request("ambiguous", 90, null, List.of(lateAlias), Set.of(COMPANY_NEWS), CoverageRequirement.BEST_EFFORT, null);
        var exchange = exchange(f, List.of(news));
        assertEquals(State.AMBIGUOUS_IDENTITY, exchange.retrieve(ambiguous).items().getFirst().state());
        assertEquals(State.EXCLUDED, exchange.retrieve(request(110, null, A_TARGET, COMPANY_NEWS)).items().getFirst().state());
        assertFalse(exchange.retrieve(historical).items().getFirst().events().isEmpty());
    }

    @Test
    void deduplicatesReprintAndPreservesCorrectionAndWithdrawalAcrossRetrievals() {
        var f = new Fixture();
        var original = f.canonical("wire-one", "original", "Aurora reported higher profit.", NewsEvidence.Authority.INDEPENDENT_REPORT, 30);
        var copy = f.copy(original, "later-wire", NewsEvidence.Reporting.REPRINT, 40);
        var correction = f.change(original, Observation.Change.CORRECTION, "Aurora reported lower profit.", 60);
        var withdrawal = f.change(correction, Observation.Change.WITHDRAWAL, "", 80);
        var exchange = exchange(f, List.of(original, original, copy, correction, withdrawal));
        var first = exchange.retrieve(request(50, null, A_TARGET, COMPANY_NEWS)).items().getFirst();
        var repeated = exchange.retrieve(request("again", 50, null, List.of(selection(A_TARGET)), Set.of(COMPANY_NEWS),
                CoverageRequirement.BEST_EFFORT, null)).items().getFirst();
        assertEquals(first, repeated);
        assertEquals(1, first.events().size());
        assertEquals(2, first.events().getFirst().editions().size());
        assertEquals(Optional.of(Sentiment.POSITIVE), first.events().getFirst().sentiment());
        var updated = exchange.retrieve(request(70, 50L, A_TARGET, COMPANY_NEWS)).items().getFirst();
        var corrected = updated.events().getFirst();
        assertEquals(EventState.CORRECTION, corrected.state());
        assertEquals(Optional.of(Sentiment.NEGATIVE), corrected.sentiment());
        assertEquals(Optional.of(first.events().getFirst().economicId()), corrected.previousEconomicId());
        assertEquals(first.events().getFirst().newsAssessmentId(), corrected.previousNewsAssessmentId());
        assertTrue(corrected.editions().stream().anyMatch(ref -> ref.predecessor().isPresent()));
        assertNotEquals(first.assessmentId(), updated.assessmentId());
        var removed = exchange.retrieve(request(90, 70L, A_TARGET, COMPANY_NEWS)).items().getFirst().events().getFirst();
        assertEquals(EventState.WITHDRAWAL, removed.state());
        assertTrue(removed.sentiment().isEmpty());
        assertEquals(corrected.economicId(), removed.economicId());
    }

    @Test
    void independentCorroborationCanSurviveAnOriginWithdrawal() {
        var f = new Fixture();
        var first = f.canonical("wire-one", "original", "Aurora reported higher profit.", NewsEvidence.Authority.INDEPENDENT_REPORT, 30);
        var second = f.canonical("wire-two", "independent", "Aurora reported higher profit than last year.",
                NewsEvidence.Authority.INDEPENDENT_REPORT, 40);
        var copy = f.copy(first, "copied-wire", NewsEvidence.Reporting.SYNDICATED, 41);
        var withdrawn = f.change(first, Observation.Change.WITHDRAWAL, "", 70);
        var response = exchange(f, List.of(first, second, copy, withdrawn)).retrieve(request(75, 55L, A_TARGET, COMPANY_NEWS));
        var event = response.items().getFirst().events().getFirst();
        assertEquals(Optional.of(Sentiment.POSITIVE), event.sentiment());
        assertEquals(List.of(second.edition().pointer().revision().revisionId().key()), event.editions().stream().map(EvidenceRef::edition).toList());
    }

    @Test
    void uninterpretableCorrectionInvalidatesTheOldAssessment() {
        var f = new Fixture();
        var first = f.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var copy = f.copy(first, "copy-publisher", NewsEvidence.Reporting.REPRINT, 40);
        var correction = f.change(first, Observation.Change.CORRECTION, "Aurora issued a complex disclosure.", 60);
        var value = exchange(f, List.of(first, copy, correction)).retrieve(request(75, 50L, A_TARGET, COMPANY_NEWS))
                .items().getFirst().events().getFirst();
        assertEquals(EventState.UNRESOLVED_REPLACEMENT, value.state());
        assertTrue(value.sentiment().isEmpty());
        assertTrue(value.previousNewsAssessmentId().isPresent());
        assertEquals(correction.edition().pointer().revision().revisionId().key(), value.editions().getFirst().edition());
    }

    @ParameterizedTest
    @CsvSource({"COMPLETE,NO_QUALIFYING_NEWS", "PARTIAL,PARTIAL", "FAILED,MONITORING_FAILED", "UNAVAILABLE,SOURCE_UNAVAILABLE"})
    void coverageStatesDoNotCreateNeutralSentiment(MonitorState monitorState, CoverageState expected) {
        var f = new Fixture();
        var scope = f.scope(A_WATCH, Geography.DOMESTIC);
        var monitoring = f.monitor(scope, monitorState, 0);
        var response = exchange(f, List.of(), Set.of(scope), List.of(monitoring), ignored -> true).retrieve(request(65, null, A_TARGET, COMPANY_NEWS));
        var item = response.items().getFirst();
        assertEquals(expected, item.coverage().getFirst().state());
        assertEquals(expected == CoverageState.NO_QUALIFYING_NEWS, item.coverageSufficient());
        assertTrue(item.events().isEmpty());
    }

    @Test
    void consumerFixtureKeepsCompanyAnalyticsSeparateAndHandlesDegradedCoverageAndLifecycle() {
        var f = new Fixture();
        var neutral = f.story("Aurora published its routine AGM notice.", A_WATCH, Geography.DOMESTIC);
        var correction = f.change(neutral, Observation.Change.CORRECTION, "Aurora raised its guidance.", 72);
        var withdrawal = f.change(correction, Observation.Change.WITHDRAWAL, "", 88);
        var sector = f.story("Energy reported falling demand.", ENERGY, Geography.DOMESTIC);
        var monitored = f.monitor(neutral.scope(), MonitorState.COMPLETE, 1);
        var sectorMonitor = f.monitor(sector.scope(), MonitorState.COMPLETE, 1);
        var missing = f.scope(B_WATCH, Geography.DOMESTIC);
        var exchange = exchange(f, List.of(neutral, correction, withdrawal, sector), Set.of(neutral.scope(), missing, sector.scope()),
                List.of(monitored, sectorMonitor), ignored -> true);
        var consumer = new ResearchConsumer(Map.of(A_TARGET, "invented-company-analytics-r17"));
        var target = List.of(selection(A_TARGET), selection(B_WATCH.target()), selection(ENERGY.target()));
        var categories = Set.of(COMPANY_NEWS, SECTOR_NEWS);
        var first = exchange.retrieve(request("initial", 65, null, target, categories, CoverageRequirement.COMPLETE_DECLARED_SCOPES, null));
        consumer.accept(first);
        consumer.accept(first);
        assertEquals("invented-company-analytics-r17", consumer.analytics().get(A_TARGET));
        assertEquals(2, consumer.current().size());
        assertTrue(first.items().getFirst().coverageSufficient());
        assertEquals(CoverageState.MISSING, first.items().get(1).coverage().getFirst().state());
        assertFalse(first.items().get(1).coverageSufficient());
        assertTrue(first.items().get(1).events().isEmpty());
        assertEquals(Optional.of(Sentiment.NEUTRAL), first.items().getFirst().events().getFirst().sentiment());
        assertEquals(Optional.of(Sentiment.NEGATIVE), first.items().getLast().events().getFirst().sentiment());
        consumer.accept(exchange.retrieve(request("correction", 83, 65L, target, categories, CoverageRequirement.BEST_EFFORT, null)));
        assertEquals(Optional.of(Sentiment.POSITIVE), consumer.current().entrySet().stream()
                .filter(entry -> entry.getKey().target().equals(A_TARGET)).findFirst().orElseThrow().getValue().sentiment());
        consumer.accept(exchange.retrieve(request("withdrawal", 96, 83L, target, categories, CoverageRequirement.BEST_EFFORT, null)));
        assertEquals(List.of(ENERGY.target()), consumer.current().keySet().stream().map(Subject::target).toList());
        assertEquals(first, exchange.retrieve(request("initial", 65, null, target, categories, CoverageRequirement.COMPLETE_DECLARED_SCOPES, null)));
    }

    @Test
    void consumerAndProvenanceRightsAreIndependentOfProducerRights() {
        var f = new Fixture();
        var story = f.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var req = request(65, null, A_TARGET, COMPANY_NEWS);
        var declared = Set.of(story.scope());
        assertEquals(ResponseState.AUTHORIZATION_DENIED, exchange(f, List.of(story), declared, List.of(), scope -> false).retrieve(req).state());
        var policy = policy(Map.of(NEWS.id(), NEWS_GRANT, AUTHORITY.id(), AUTHORITY_GRANT));
        var targetRight = policy.grantScope(NEWS_GRANT, Optional.of(A_TARGET), ConsumerPolicy.Field.DERIVATION);
        var blocked = exchange(f, List.of(story), declared, List.of(), scope -> !scope.equals(targetRight)).retrieve(req).items().getFirst();
        assertEquals(State.AUTHORIZATION_DENIED, blocked.state());
        var provenance = policy.grantScope(NEWS_GRANT, Optional.of(A_TARGET), ConsumerPolicy.Field.PROVENANCE);
        var limited = exchange(f, List.of(story), declared, List.of(), scope -> !scope.equals(provenance)).retrieve(req).items().getFirst();
        var finding = limited.events().getFirst().findings().getFirst();
        assertEquals(Sentiment.POSITIVE, finding.sentiment());
        assertTrue(finding.publication().isEmpty());
        assertFalse(limited.toString().contains(story.edition().story().nativeId()));
    }

    @Test
    void consumerAvailabilityRequiresAnIndependentExactLaterWitness() {
        var f = new Fixture();
        var story = f.story("Aurora reported higher profit.", A_WATCH, Geography.DOMESTIC);
        var request = request(65, null, A_TARGET, COMPANY_NEWS);
        var first = exchange(f, List.of(story)).retrieve(request).items().getFirst();
        assertTrue(first.consumerAvailability().isEmpty());
        var source = dataset("event-memory-consumer-receipts", SourceCatalog.CONSUMER_WITNESS_SCHEMA);
        var revision = ref(source.id(), "invented-consumer-receipt", "original");
        var pointer = new EventEvidence.Pointer(revision, PUBLICATION, Optional.empty());
        var witness = new ConsumerFixture.AvailabilityWitness(CONSUMER, ConsumerContract.VERSION, A_TARGET, first.assessmentId(), pointer, at(70));
        var marker = fact(source, revision, Observation.Change.ORIGINAL, null,
                Optional.of(new Observation.PublicationReference(witness.reference())), "invented-consumer-receipt", 69);
        var durable = time(marker, clock(marker.temporal(), Field.CONSUMER_DURABLE, stamp(at(70))));
        var reader = new EventEvidence.Memory(source, PUBLICATION, rights(source, null), policies(), List.of(durable));
        var exchange = exchange(f, List.of(story), Set.of(story.scope()), List.of(), ignored -> true,
                Map.of(source.id(), Binding.forDataset(source)), List.of(reader), Optional.empty(), List.of(witness));
        var tooEarly = request("early", 65, null, List.of(selection(A_TARGET)), Set.of(COMPANY_NEWS), CoverageRequirement.BEST_EFFORT, 70L);
        assertTrue(exchange.retrieve(tooEarly).items().getFirst().consumerAvailability().isEmpty());
        var after = request("after", 65, null, List.of(selection(A_TARGET)), Set.of(COMPANY_NEWS), CoverageRequirement.BEST_EFFORT, 75L);
        var finalResult = exchange.retrieve(after).items().getFirst();
        assertEquals(first.assessmentId(), finalResult.assessmentId());
        assertEquals(at(70), finalResult.consumerAvailability().orElseThrow().availableAt());
        assertNotEquals(finalResult.events().getFirst().findings().getFirst().timing().available().latest(),
                finalResult.consumerAvailability().orElseThrow().availableAt());
        var reconstruction = historical(exchange, true);
        var spec = new com.zerored.gmie.research.HistoricalReconstruction.Request(cut(75), request.effective(), request.horizon(),
                Optional.empty(), Optional.of(cut(65)), Optional.empty());
        var historical = reconstruction.reconstruct(spec);
        assertEquals(first.assessmentId(), historical.news().getFirst().assessmentId());
        assertEquals(at(70), historical.news().getFirst().consumerAvailability().orElseThrow().availableAt());
        assertTrue(reconstruction.reconstruct(new com.zerored.gmie.research.HistoricalReconstruction.Request(cut(70), request.effective(),
                request.horizon(), Optional.empty(), Optional.of(cut(65)), Optional.empty())).news().isEmpty());
    }

    @Test
    void crossDomainSessionIsAnExplicitRequestLevelReference() {
        var f = new Fixture();
        var calendar = dataset("event-memory-news-calendar", "fixture-calendar");
        var exchange = exchange(f, List.of(), Set.of(), List.of(), ignored -> true, Map.of(calendar.id(), Binding.forDataset(calendar)),
                List.of(), Optional.of(new ConsumerFixture.Context(f.context(), Map.of(), Optional.empty())), List.of());
        var withSession = exchange.retrieve(request(65, null, A_TARGET, SESSION, MACRO));
        assertEquals(ContextState.QUALIFIED, withSession.context().stream().filter(item -> item.category() == SESSION).findFirst().orElseThrow().state());
        assertEquals(ContextState.UNAVAILABLE, withSession.context().stream().filter(item -> item.category() == MACRO).findFirst().orElseThrow().state());
        assertTrue(withSession.items().getFirst().events().isEmpty());
        assertTrue(exchange.retrieve(request(65, null, A_TARGET, COMPANY_NEWS)).context().isEmpty());
    }

    @Test
    void rejectsIncompatibleRequestsAndBudgetExceededWithoutReturningPartialTargetLists() {
        var f = new Fixture();
        var exchange = exchange(f, List.of());
        var tooMany = List.of(selection(A_TARGET), selection(B_WATCH.target()), selection(ENERGY.target()), selection(SUPPLIER_WATCH.target()));
        assertEquals(ResponseState.INCOMPATIBLE, exchange.retrieve(request("budget", 65, null, tooMany, Set.of(COMPANY_NEWS),
                CoverageRequirement.BEST_EFFORT, null)).state());
        var valid = request(65, null, A_TARGET, COMPANY_NEWS);
        var incompatible = new Request("other-version", valid.policyVersion(), "invalid", Role.CONSTITUENT_ENGINE,
                Purpose.HISTORICAL_FEATURE_RESEARCH, valid.index(), valid.targets(), valid.decision(), valid.effective(), valid.comparison(),
                valid.horizon(), valid.categories(), valid.coverage(), valid.consumerKnowledge());
        assertTrue(exchange.retrieve(incompatible).items().isEmpty());
    }

    private record Subject(Target target, String economicId) { }

    private record ResearchConsumer(Map<Target, String> analytics, Map<Subject, Event> current) {
        ResearchConsumer(Map<Target, String> analytics) { this(Map.copyOf(analytics), new LinkedHashMap<>()); }
        void accept(Response response) {
            for (var item : response.items()) {
                for (var event : item.events()) {
                    var subject = new Subject(item.target(), event.economicId());
                    event.previousEconomicId().filter(id -> !id.equals(event.economicId()))
                            .ifPresent(id -> current.remove(new Subject(item.target(), id)));
                    switch (event.state()) {
                        case WITHDRAWAL, UNRESOLVED_REPLACEMENT, CONFLICT -> current.remove(subject);
                        case QUALIFIED, CORRECTION -> current.put(subject, event);
                    }
                }
            }
        }
    }

    static Request request(long decision, Long comparison, Target target, Category... categories) {
        return request("retrieval", decision, comparison, List.of(selection(target)), Set.of(categories), CoverageRequirement.BEST_EFFORT, null);
    }

    private static com.zerored.gmie.research.HistoricalReconstruction historical(ConsumerExchange exchange, boolean requireWitness) {
        var settings = HistoricalReconstructionTest.CONFIG;
        var policy = new EventModel.Policy("historical-exchange-events", 2, Map.of(), Map.of(), Set.of(), Set.of(), List.of(), List.of());
        var selection = new com.zerored.gmie.research.HistoricalReconstruction.ConsumerSelection(POLICY, List.of(selection(A_TARGET)),
                requireWitness, Set.of(COMPANY_NEWS));
        return new com.zerored.gmie.research.HistoricalReconstruction(settings,
                new com.zerored.gmie.research.HistoricalReconstruction.Policy("historical-exchange", 4, List.of(), Optional.empty(), Optional.of(selection)),
                new com.zerored.gmie.event.EventEngine(settings, policy, List.of()),
                HistoricalReconstructionTest.context(HistoricalReconstructionTest.sessions()), Optional.of(exchange));
    }

    private static Request request(String attempt, long decision, Long comparison, List<Selection> targets, Set<Category> categories,
            CoverageRequirement coverage, Long known) {
        return new Request(ConsumerContract.VERSION, POLICY, attempt, Role.CONSTITUENT_ENGINE, Purpose.HISTORICAL_FEATURE_RESEARCH,
                ConstituentAuthority.INDEX, targets, cut(decision), new EventSpan(at(0), at(45).isAfter(at(decision)) ? at(decision) : at(45)),
                Optional.ofNullable(comparison).map(SyntheticFixtures::cut), new EventModel.Forecast(1), categories, coverage,
                Optional.ofNullable(known).map(SyntheticFixtures::cut));
    }

    private static Selection selection(Target target) { return new Selection(target, Optional.empty()); }

    private static ConsumerPolicy policy(Map<SourceCatalog.DatasetId, Binding> sources) {
        return new ConsumerPolicy(POLICY, CONSUMER, NEWS_GRANT, sources, Map.of(ENERGY.target(), A), 3);
    }

    private static ConsumerExchange exchange(Fixture f, List<Delivery> news) {
        return exchange(f, news, news.stream().map(Delivery::scope).collect(java.util.stream.Collectors.toSet()), List.of(), ignored -> true);
    }

    private static ConsumerExchange exchange(Fixture f, List<Delivery> news, Set<Scope> scopes, List<NewsModel.Monitor> monitoring,
            Predicate<Entitlement.Scope> enabled) {
        return exchange(f, news, scopes, monitoring, enabled, Map.of(), List.of(), Optional.empty(), List.of());
    }

    static ConsumerExchange exchange(Fixture f, List<Delivery> news, Set<Scope> scopes, List<NewsModel.Monitor> monitoring,
            Predicate<Entitlement.Scope> enabled, Map<SourceCatalog.DatasetId, Binding> additional, List<EventEvidence> readers,
            Optional<ConsumerFixture.Context> context, List<ConsumerFixture.AvailabilityWitness> availability) {
        return exchange(f, f, news, scopes, monitoring, enabled, additional, readers, context, availability);
    }

    private static EventEvidence newsReader(Fixture fixture) {
        return new EventEvidence.Memory(NEWS, PUBLICATION, rights(NEWS, null), policies(), fixture.news);
    }

    private static ConsumerExchange exchange(Fixture f, Fixture recipient, List<Delivery> news, Set<Scope> scopes, List<NewsModel.Monitor> monitoring,
            Predicate<Entitlement.Scope> enabled, Map<SourceCatalog.DatasetId, Binding> additional, List<EventEvidence> readers,
            Optional<ConsumerFixture.Context> context, List<ConsumerFixture.AvailabilityWitness> availability) {
        var sources = new LinkedHashMap<>(additional);
        sources.put(NEWS.id(), NEWS_GRANT);
        sources.put(AUTHORITY.id(), AUTHORITY_GRANT);
        var policy = policy(sources);
        var grants = ConsumerTestAuthorization.rights(policy, Clock.fixed(NOW, ZoneOffset.UTC), at(-1800), NOW.plusSeconds(500),
                List.of(A_TARGET, B_WATCH.target(), SUPPLIER_WATCH.target(), ENERGY.target(), new SectorTarget("fixture", "v2", ENERGY.target().taxon())), enabled);
        var configured = new ArrayList<>(readers);
        configured.add(newsReader(recipient));
        return new ConsumerExchange(SETTINGS, policy, new ConsumerFixture(news, scopes, monitoring, configured, context, availability),
                f.planner(), f.engine(), grants);
    }
}

package com.zerored.gmie;

import static com.zerored.gmie.HistoricalReconstructionTest.*;
import static com.zerored.gmie.NewsEngineTest.*;
import static com.zerored.gmie.SyntheticFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.news.NewsEvidence;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.research.HorizonOutcomes;
import com.zerored.gmie.research.ImpactStudy;
import com.zerored.gmie.research.OutcomeAuthority;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import com.zerored.gmie.temporal.TemporalEvidence.Position;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ImpactStudyTest {
    private static final DatasetId PRICE = new DatasetId(PROVIDER, "event-memory-outcome-nifty");
    private static final HorizonOutcomes.Series SPOT = new HorizonOutcomes.Series(PRICE, "invented-nifty-spot", "fixture-close-policy",
            HorizonOutcomes.Instrument.NIFTY_SPOT, HorizonOutcomes.Measure.PRICE, Observation.Unit.INDEX_POINTS, Optional.empty());

    @Test
    void reviewDescriptiveReactionBeforeDecisionCannotEnterPredictivePairs() {
        var fixture = new Fixture();
        var story = fixture.story("Aurora reported higher profit.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var history = build(List.of(), List.of(story), Set.of(story.scope()), List.of(), fixture, false, context(sessions()));
        var population = history.reconstructAll(List.of(history(100, 10, 45, new EventModel.Forecast(1))));
        var event = population.cuts().getFirst().news().getFirst().events().getFirst().economicId();
        var prices = points(quote(20, "100"), quote(80, "102"));
        var result = studyFor(protocol(400, 950, 0), prices)
                .evaluate(population, outcomeRequest(SPOT, prices, HorizonOutcomes.Anchor.OCCURRENCE, event, 200));
        var row = result.rows().getFirst();
        assertEquals(HorizonOutcomes.State.OBSERVED, row.outcome().state());
        assertEquals(at(20), row.outcome().window().orElseThrow().from());
        assertEquals(at(80), row.outcome().window().orElseThrow().until());
        assertEquals(at(100), row.decision().decisionAt());
        assertEquals(new BigDecimal("0.02"), row.outcome().simpleReturn().orElseThrow());
        assertTrue(result.pairs().isEmpty(), () -> "Predictive pairs=" + result.pairs().size()
                + ", inclusion=" + row.inclusion() + ", eligible training rows=" + result.counts().getFirst().eligibleRows());
        assertNotEquals(ImpactStudy.Inclusion.ELIGIBLE, row.inclusion());
        assertEquals(0, result.counts().getFirst().eligibleRows());
        assertTrue(result.trainingScales().isEmpty());
    }

    @Test
    void reviewOutcomeLearnedAfterValidationBoundaryCannotEnterTrainingPairs() {
        var population = build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()))
                .reconstructAll(List.of(request(65)));
        var late = time(quote(125, "102"), clock(clocks(at(450)),
                com.zerored.gmie.temporal.TemporalEvidence.Field.PROVIDER_OBSERVATION, stamp(at(125))));
        var result = evaluate(population, protocol(400, 950, 0), SPOT, points(quote(65, "100"), late));
        var row = result.rows().getFirst();
        assertEquals(HorizonOutcomes.State.OBSERVED, row.outcome().state());
        assertEquals(ImpactStudy.Split.TRAINING, row.split());
        assertTrue(result.pairs().isEmpty(), () -> "Predictive pairs=" + result.pairs().size()
                + ", inclusion=" + row.inclusion() + ", eligible training rows=" + result.counts().getFirst().eligibleRows()
                + ", scales=" + result.trainingScales().size());
        assertNotEquals(ImpactStudy.Inclusion.ELIGIBLE, row.inclusion());
        assertEquals(0, result.counts().getFirst().eligibleRows());
        assertTrue(result.trainingScales().isEmpty());
    }

    @Test
    void reviewCallerCannotReinterpretGenuineSpotAsFuture() {
        var population = build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()))
                .reconstructAll(List.of(request(65)));
        var prices = points(quote(65, "100"), quote(125, "102"));
        var spot = evaluate(population, protocol(400, 950, 0), SPOT, prices);
        assertEquals(new BigDecimal("0.02"), spot.rows().getFirst().outcome().simpleReturn().orElseThrow());

        var conflicting = new HorizonOutcomes.Series(PRICE, SPOT.key(), "invented-other-future-definition", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                HorizonOutcomes.Measure.PRICE, Observation.Unit.INDEX_POINTS, Optional.of(at(800)));
        var result = evaluate(population, protocol(400, 950, 0), conflicting, prices);
        var row = result.rows().getFirst();
        assertTrue(row.outcome().simpleReturn().isEmpty(), () -> "State=" + row.outcome().state()
                + ", simple return=" + row.outcome().simpleReturn());
        assertTrue(result.pairs().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = Field.class, names = {"SOURCE_PUBLICATION", "RECEIPT", "FIRST_KNOWN", "QUALIFICATION"})
    void eachKnowledgeClockIndependentlyGatesTheTrainingFreeze(Field field) {
        var population = forecastPopulation(65);
        var first = quote(65, "100");
        var before = endpointWithClock(field, stamp(at(399)));
        var overlapping = endpointWithClock(field, Stamp.bounded(at(398), at(400), Origin.SYNTHETIC, "review-boundary"));
        var accepted = evaluate(population, protocol(400, 950, 0), SPOT, points(first, before));
        var withheld = evaluate(population, protocol(400, 950, 0), SPOT, points(first, overlapping));
        assertEquals(ImpactStudy.Inclusion.ELIGIBLE, accepted.rows().getFirst().inclusion());
        assertEquals(1, accepted.counts().getFirst().eligibleRows());
        assertEquals(accepted.rows().getFirst().label().orElseThrow(), accepted.pairs().getFirst().label());
        assertEquals(cut(400), accepted.pairs().getFirst().label().cutoff());
        assertFalse(accepted.trainingScales().isEmpty());
        assertEquals(HorizonOutcomes.State.OBSERVED, withheld.rows().getFirst().outcome().state());
        assertEquals(ImpactStudy.Inclusion.OUTCOME_UNAVAILABLE_AT_FREEZE, withheld.rows().getFirst().inclusion());
        assertEquals(Optional.of(HorizonOutcomes.State.TEMPORAL), withheld.rows().getFirst().labelState());
        assertEquals(0, withheld.counts().getFirst().eligibleRows());
        assertTrue(withheld.pairs().isEmpty());
        assertTrue(withheld.trainingScales().isEmpty());
        assertEquals(accepted.rows().getFirst().manifest(), withheld.rows().getFirst().manifest());
    }

    @Test
    void exactFreezeEqualityUsesTheExistingCausalPositionRules() {
        var population = forecastPopulation(65);
        var defaults = protocol(400, 950, 0);
        var ordered = new ImpactStudy.Protocol(defaults.version(), defaults.trainingFrom(), defaults.validationFrom(), defaults.holdoutFrom(),
                defaults.holdoutUntil(), defaults.embargo(), defaults.embargoRationale(), defaults.quietFamilies(),
                defaults.minimumIndependentControls(), orderedCut(400, 5), cut(950));
        var plain = endpointWithClock(Field.AVAILABILITY, stamp(at(400)));
        assertTrue(evaluate(population, defaults, SPOT, points(quote(65, "100"), plain)).pairs().isEmpty());

        for (var offset : List.of(4L, 5L, 6L)) {
            var disambiguated = endpointWithClock(Field.AVAILABILITY, Stamp.exact(at(400), Origin.SYNTHETIC, "ordered-label",
                    Optional.of(new Position("outcome-positions", offset))));
            var result = evaluate(population, ordered, SPOT, points(quote(65, "100"), disambiguated));
            assertEquals(offset == 4, result.rows().getFirst().label().isPresent(), () -> "Outcome offset " + offset);
        }
        var earlierWallTime = endpointWithClock(Field.AVAILABILITY, Stamp.exact(at(399), Origin.SYNTHETIC, "ordered-label",
                Optional.of(new Position("outcome-positions", 6))));
        assertTrue(evaluate(population, ordered, SPOT, points(quote(65, "100"), earlierWallTime)).pairs().isEmpty());
    }

    @Test
    void aLaterCorrectionChangesTheObservationButPreservesTheTrainingLabelIdentity() {
        var population = forecastPopulation(65);
        var start = quote(65, "100");
        var end = quote(125, "102");
        var edit = revised(end, "correction", Observation.Change.CORRECTION, end.claim().revision(), at(520));
        var correction = new Observation(edit.claim(), edit.category(), edit.role(),
                Optional.of(new Observation.MarketValue(SPOT.key(), new BigDecimal("110"), SPOT.unit(), Observation.PriceBasis.OBSERVATION, Optional.empty())),
                clock(edit.temporal(), Field.PROVIDER_OBSERVATION, stamp(at(125))), edit.provenance(), edit.quality(), edit.coverage());
        var initial = evaluate(population, protocol(400, 950, 0), SPOT, points(start, end));
        var after = evaluate(population, protocol(400, 950, 0), SPOT, points(start, end, correction));
        assertEquals(0, new BigDecimal("0.10").compareTo(after.rows().getFirst().outcome().simpleReturn().orElseThrow()));
        assertEquals(initial.pairs().getFirst().label(), after.pairs().getFirst().label());
        assertEquals(new BigDecimal("0.02"), after.pairs().getFirst().label().outcome().simpleReturn().orElseThrow());
        assertEquals(initial.trainingScales(), after.trainingScales());
        assertEquals(initial.counts(), after.counts());
        assertNotEquals(initial.id(), after.id());
        var missingOrigin = evaluate(population, protocol(400, 950, 0), SPOT, points(start, correction));
        assertTrue(missingOrigin.pairs().isEmpty());
    }

    @Test
    void validationAndLockedHoldoutUseDifferentCutoffs() {
        var research = build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()));
        var population = research.reconstructAll(List.of(request(565), request(1065)));
        var validationEnd = time(quote(625, "102"), clock(clocks(at(951)), Field.PROVIDER_OBSERVATION, stamp(at(625))));
        var holdoutEnd = time(quote(1125, "102"), clock(clocks(at(1250)), Field.PROVIDER_OBSERVATION, stamp(at(1125))));
        var facts = points(quote(565, "100"), validationEnd, quote(1065, "100"), holdoutEnd);
        var study = studyFor(protocol(400, 950, 0), facts);
        var observation = outcomeRequest(SPOT, facts, HorizonOutcomes.Anchor.INFORMATION, null, 1600);
        var early = study.evaluate(population, new ImpactStudy.Request(observation.outcomes(), observation.anchor(), observation.event(),
                observation.outcomeCut(), Optional.of(cut(1200))));
        var later = study.evaluate(population, new ImpactStudy.Request(observation.outcomes(), observation.anchor(), observation.event(),
                observation.outcomeCut(), Optional.of(cut(1300))));
        assertEquals(Optional.of(cut(950)), early.rows().getFirst().labelCut());
        assertEquals(Optional.of(cut(1200)), early.rows().getLast().labelCut());
        assertTrue(early.pairs().isEmpty());
        assertEquals(0, later.counts().get(1).eligibleRows());
        assertEquals(1, later.counts().getLast().eligibleRows());
        assertEquals(cut(1300), later.pairs().getFirst().label().cutoff());
        assertEquals(ImpactStudy.Split.LOCKED_HOLDOUT, later.rows().getLast().split());
        var noHoldout = study.evaluate(population, new ImpactStudy.Request(observation.outcomes(), observation.anchor(), observation.event(),
                observation.outcomeCut(), Optional.empty()));
        assertEquals(ImpactStudy.Inclusion.FREEZE_UNAVAILABLE, noHoldout.rows().getLast().inclusion());
    }

    @Test
    void nativeFutureAuthorityBindsTypeDefinitionExpiryAndThePriceBasis() {
        var population = forecastPopulation(65);
        var future = new HorizonOutcomes.Series(PRICE, "invented-nifty-future", "invented-june-contract", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                HorizonOutcomes.Measure.PRICE, Observation.Unit.INDEX_POINTS, Optional.of(at(800)));
        var facts = points(quote(future, 65, "100"), quote(future, 125, "103"), quote(65, "110"), quote(125, "112"));
        var lane = outcomeLane(List.of(reader(PRICE, Category.MARKET, facts)), List.of(authority(future), authority(SPOT)));
        var engine = new ImpactStudy(protocol(400, 950, 0), lane);
        var futureFacts = facts.subList(0, 2);
        assertEquals(new BigDecimal("0.03"), engine.evaluate(population, outcomeRequest(future, futureFacts, HorizonOutcomes.Anchor.INFORMATION,
                null, 1600)).pairs().getFirst().label().outcome().simpleReturn().orElseThrow());
        var spot = engine.evaluate(population, outcomeRequest(SPOT, facts.subList(2, 4), HorizonOutcomes.Anchor.INFORMATION, null, 1600));
        assertEquals(HorizonOutcomes.Instrument.NIFTY_SPOT, spot.pairs().getFirst().label().outcome().authority().orElseThrow().definition().series().instrument());

        var wrongType = new HorizonOutcomes.Series(PRICE, future.key(), future.definition(), HorizonOutcomes.Instrument.NIFTY_SPOT,
                future.measure(), future.unit(), Optional.empty());
        var wrongExpiry = new HorizonOutcomes.Series(PRICE, future.key(), future.definition(), future.instrument(),
                future.measure(), future.unit(), Optional.of(at(900)));
        for (var declaration : List.of(wrongType, wrongExpiry)) {
            var result = engine.evaluate(population, outcomeRequest(declaration, futureFacts, HorizonOutcomes.Anchor.INFORMATION, null, 1600));
            assertEquals(HorizonOutcomes.State.INCOMPATIBLE, result.rows().getFirst().outcome().state());
            assertTrue(result.pairs().isEmpty());
        }

        var expired = new HorizonOutcomes.Series(PRICE, future.key(), future.definition(), future.instrument(),
                future.measure(), future.unit(), Optional.of(at(100)));
        var expiringLane = outcomeLane(List.of(reader(PRICE, Category.MARKET, facts)), List.of(authority(expired)));
        var result = new ImpactStudy(protocol(400, 950, 0), expiringLane).evaluate(population,
                outcomeRequest(expired, futureFacts, HorizonOutcomes.Anchor.INFORMATION, null, 1600));
        assertEquals(HorizonOutcomes.State.CONTRACT_EXPIRED, result.rows().getFirst().outcome().state());
        assertTrue(result.pairs().isEmpty());
    }

    @Test
    void missingConflictingAndWrongSessionAuthoritiesWithholdReturns() {
        var population = forecastPopulation(65);
        var points = points(quote(65, "100"), quote(125, "102"));
        var market = reader(PRICE, Category.MARKET, points);
        var request = outcomeRequest(SPOT, points, HorizonOutcomes.Anchor.INFORMATION, null, 1600);
        var none = new HorizonOutcomes(new HorizonOutcomes.SchedulePolicy("fixture", Optional.empty(), Optional.empty()), List.of(market));
        assertEquals(HorizonOutcomes.State.AUTHORITY_UNAVAILABLE,
                new ImpactStudy(protocol(400, 950, 0), none).evaluate(population, request).rows().getFirst().outcome().state());

        var base = authority(SPOT);
        var wrongVenue = new OutcomeAuthority.Definition("fixture-wrong-venue", SPOT, base.schema(), base.underlying(), base.calendar(),
                base.calendarDataset(), "wrong-venue", base.calendarVersion(), base.effective(), base.priceBases(),
                new EventEvidence.Pointer(ref(AUTHORITY_PUBLISHER.id(), "another-authority", "first"), Category.PUBLICATION, Optional.empty()));
        var wrong = new ImpactStudy(protocol(400, 950, 0), outcomeLane(List.of(market), List.of(wrongVenue))).evaluate(population, request);
        assertEquals(HorizonOutcomes.State.INCOMPATIBLE, wrong.rows().getFirst().outcome().state());
        var conflict = new ImpactStudy(protocol(400, 950, 0), outcomeLane(List.of(market), List.of(base, wrongVenue))).evaluate(population, request);
        assertEquals(HorizonOutcomes.State.CONFLICT, conflict.rows().getFirst().outcome().state());
        assertTrue(conflict.pairs().isEmpty());
    }

    @Test
    void callerMeasureCannotOverrideAuthorizedNumericSummary() {
        var dataset = new DatasetId(PROVIDER, "event-memory-outcome-review-basis");
        var nativeSeries = new HorizonOutcomes.Series(dataset, "invented-basis", "fixture-basis", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                HorizonOutcomes.Measure.BASIS, Observation.Unit.BASIS_POINTS, Optional.of(at(600)));
        var forged = new HorizonOutcomes.Series(dataset, nativeSeries.key(), nativeSeries.definition(), nativeSeries.instrument(),
                HorizonOutcomes.Measure.LIQUIDITY, nativeSeries.unit(), nativeSeries.expiry());
        var facts = java.util.stream.LongStream.of(65, 125).mapToObj(second -> {
            var fact = economic(dataset, "summary-" + second, second + 5);
            return new Observation(fact.claim(), fact.category(), fact.role(),
                    Optional.of(new Observation.EconomicValue(nativeSeries.key(), java.time.LocalDate.of(2025, 1, 3),
                            BigDecimal.valueOf(second), nativeSeries.unit())), fact.temporal(), fact.provenance(), fact.quality(), fact.coverage());
        }).toList();
        var engine = new ImpactStudy(protocol(400, 950, 0),
                outcomeLane(List.of(reader(dataset, Category.ECONOMIC, facts)), List.of(authority(nativeSeries))));
        var population = forecastPopulation(65);
        assertEquals(BigDecimal.valueOf(60), engine.evaluate(population, outcomeRequest(nativeSeries, facts, HorizonOutcomes.Anchor.INFORMATION,
                null, 1600)).pairs().getFirst().label().outcome().movement().orElseThrow());
        var mismatch = engine.evaluate(population, outcomeRequest(forged, facts, HorizonOutcomes.Anchor.INFORMATION, null, 1600));
        assertEquals(HorizonOutcomes.State.INCOMPATIBLE, mismatch.rows().getFirst().outcome().state());
        assertTrue(mismatch.pairs().isEmpty());
    }

    private static HistoricalReconstruction.Population forecastPopulation(long second) {
        return build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false,
                context(sessions(), List.of(economic(MACRO, "fixture-training-feature", 12))))
                .reconstructAll(List.of(request(second)));
    }

    private static Observation endpointWithClock(Field field, Stamp stamp) {
        var end = quote(125, "102");
        var evidence = clock(clocks(at(399)), Field.PROVIDER_OBSERVATION, SyntheticFixtures.stamp(at(125)));
        for (var processing : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION))
            evidence = clock(evidence, processing, SyntheticFixtures.stamp(at(399)));
        return time(end, clock(evidence, field, stamp));
    }

    private static Cut orderedCut(long second, long offset) {
        return new Cut(at(second), at(second), TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT,
                Optional.of(new Position("outcome-positions", offset)));
    }

    @Test
    void futureOutcomeChangesDoNotEnterFeaturesAndPositiveNewsAllowsNegativeZeroOrMissing() {
        var fixture = new Fixture();
        var news = fixture.story("Aurora reported higher profit.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var reconstructor = build(List.of(), List.of(news), Set.of(news.scope()), List.of(), fixture, false, context(sessions()));
        var population = reconstructor.reconstructAll(List.of(request(65)));
        var historical = population.cuts().getFirst();
        var negative = evaluate(population, protocol(400, 950, 0), SPOT, points(quote(65, "100"), quote(95, "102"), quote(125, "99")));
        var zero = evaluate(population, protocol(400, 950, 0), SPOT, points(quote(65, "100"), quote(95, "100"), quote(125, "100")));
        var none = evaluate(population, protocol(400, 950, 0), SPOT, points(quote(65, "100"), quote(124, "99")));
        assertEquals(historical, reconstructor.reconstruct(request(65)));
        assertEquals(historical.id(), negative.rows().getFirst().manifest());
        assertEquals(historical.id(), zero.rows().getFirst().manifest());
        assertEquals(historical.id(), none.rows().getFirst().manifest());
        assertEquals(com.zerored.gmie.news.FinancialTextInterpreter.Sentiment.POSITIVE,
                historical.news().getFirst().events().getFirst().sentiment().orElseThrow());
        assertEquals(new BigDecimal("-0.01"), negative.rows().getFirst().outcome().simpleReturn().orElseThrow());
        assertEquals(HorizonOutcomes.PathState.REVERSAL, negative.rows().getFirst().outcome().path());
        assertEquals(new BigDecimal("2"), negative.rows().getFirst().outcome().excursion().orElseThrow().maximum());
        assertEquals(HorizonOutcomes.State.OBSERVED_ZERO, zero.rows().getFirst().outcome().state());
        assertEquals(HorizonOutcomes.State.PARTIAL, none.rows().getFirst().outcome().state());
        assertTrue(none.rows().getFirst().outcome().movement().isEmpty());
        assertEquals(ImpactStudy.Empirical.UNAVAILABLE, negative.inference());
        assertEquals(ImpactStudy.Empirical.UNAVAILABLE, zero.inference());
    }

    @Test
    void exactEndpointUnitsExpiryAndClosedSessionsAreEnforced() {
        var none = new Fixture();
        var reconstruction = build(List.of(), List.of(), Set.of(), List.of(), none, false, context(sessions()));
        var normal = reconstruction.reconstructAll(List.of(request(65)));
        var wrong = evaluate(normal, protocol(400, 950, 0), SPOT,
                points(quote(65, "100"), quote(125, "102", Observation.Unit.INR_PER_USD, Observation.PriceBasis.OBSERVATION)));
        assertEquals(HorizonOutcomes.State.INCOMPATIBLE, wrong.rows().getFirst().outcome().state());
        var future = new HorizonOutcomes.Series(PRICE, SPOT.key(), "invented-expiry-v1", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                HorizonOutcomes.Measure.PRICE, Observation.Unit.INDEX_POINTS, Optional.of(at(120)));
        assertEquals(HorizonOutcomes.State.INCOMPATIBLE, evaluate(normal, protocol(400, 950, 0), future,
                points(quote(65, "100"), quote(125, "102"))).rows().getFirst().outcome().state());
        var close = reconstruction.reconstructAll(List.of(request(380), request(450)));
        var study = evaluate(close, protocol(400, 950, 0), SPOT, points(quote(380, "100"), quote(440, "102"), quote(450, "100")));
        assertEquals(HorizonOutcomes.State.NO_EXACT_ENDPOINT, study.rows().getFirst().outcome().state());
        assertEquals(HorizonOutcomes.State.CLOSED, study.rows().getLast().outcome().state());
        assertEquals(ImpactStudy.Cohort.COVERAGE_UNAVAILABLE, study.rows().getFirst().cohort());
        var readTooEarly = studyFor(protocol(400, 950, 0), points(quote(65, "100"), quote(125, "102")))
                .evaluate(normal, outcomeRequest(SPOT, points(quote(65, "100"), quote(125, "102")), HorizonOutcomes.Anchor.INFORMATION, null, 125));
        assertEquals(HorizonOutcomes.State.TEMPORAL, readTooEarly.rows().getFirst().outcome().state());
    }

    @Test
    void overnightGapUsesVerifiedCloseAndOneTradingDayUsesTheNextExchangeDate() {
        var fixture = new Fixture();
        var news = fixture.add(new NewsEvidence.StoryId("invented-wire", "overnight"), Observation.Change.ORIGINAL, null,
                NewsEvidence.Geography.DOMESTIC, A_WATCH, "Aurora reported higher profit.", Optional.empty(), "en",
                NewsEvidence.Authority.INDEPENDENT_REPORT, null, null, 450, 456);
        var reconstruction = build(List.of(), List.of(news), Set.of(news.scope()), List.of(), fixture, false, context(sessions()));
        var overnight = reconstruction.reconstructAll(List.of(history(480, 430, 460, new EventModel.Research(GmieProperties.ResearchWindow.NEXT_SESSION_OPEN))));
        var key = overnight.cuts().getFirst().news().getFirst().events().getFirst().economicId();
        var observations = points(quote(400, "100", Observation.Unit.INDEX_POINTS, Observation.PriceBasis.VERIFIED_CLOSE), quote(500, "101"));
        var engine = studyFor(protocol(900, 1400, 0), observations);
        var descriptive = engine.evaluate(overnight, outcomeRequest(SPOT, observations, HorizonOutcomes.Anchor.OCCURRENCE, key, 600)).rows().getFirst();
        assertTrue(descriptive.outcome().window().orElseThrow().overnightGap());
        assertEquals(at(400), descriptive.outcome().window().orElseThrow().from());
        assertEquals(at(500), descriptive.outcome().window().orElseThrow().until());
        assertEquals(new BigDecimal("0.01"), descriptive.outcome().simpleReturn().orElseThrow());
        var predictive = engine.evaluate(overnight, outcomeRequest(SPOT, observations, HorizonOutcomes.Anchor.INFORMATION, null, 600)).rows().getFirst();
        assertEquals(HorizonOutcomes.State.CLOSED, predictive.outcome().state());

        var calendar = context(List.of(session("previous-session", -68_000, -67_600), session("after-holiday", 500, 900)));
        var noNews = build(List.of(), List.of(), Set.of(), List.of(), fixture, false, calendar);
        var first = history(-67_935, -67_950, -67_940, new EventModel.Research(GmieProperties.ResearchWindow.ONE_TRADING_DAY));
        var population = noNews.reconstructAll(List.of(first));
        var prices = points(quote(-67_935, "100"), quote(565, "102"));
        var ranged = new ImpactStudy.Protocol("long-window", at(-70_000), at(900), at(950), at(1600), Duration.ZERO, "fixture",
                Set.of(HistoricalReconstruction.Family.COMPANY), 1);
        var oneDay = evaluate(population, ranged, SPOT, prices).rows().getFirst().outcome();
        assertEquals(at(565), oneDay.window().orElseThrow().until());
        assertTrue(oneDay.window().orElseThrow().acrossClosure());
        assertEquals(new BigDecimal("0.02"), oneDay.simpleReturn().orElseThrow());
    }

    @Test
    void overlappingAndRepeatedEventsStayInOneBlockAndDoNotLeakAcrossSplits() {
        var fixture = new Fixture();
        var original = fixture.story("Aurora reported higher profit.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var copy = fixture.copy(original, "invented-reprint", NewsEvidence.Reporting.REPRINT, 40);
        var simultaneous = fixture.story("Aurora raised its guidance.", A_WATCH, NewsEvidence.Geography.DOMESTIC);
        var deliveries = List.of(original, original, copy, simultaneous);
        var reconstruction = build(List.of(), deliveries, scopes(deliveries), List.of(), fixture, false, context(sessions()));
        var population = reconstruction.reconstructAll(List.of(request(70), request(65)));
        var prices = points(quote(65, "100"), quote(125, "101"), quote(70, "100"), quote(130, "102"));
        var conflict = evaluate(population, protocol(70, 950, 0), SPOT, prices);
        assertEquals(1, conflict.rows().stream().map(ImpactStudy.Row::block).distinct().count());
        assertEquals(2, conflict.rows().getFirst().events().size());
        assertTrue(conflict.rows().stream().allMatch(row -> row.inclusion() == ImpactStudy.Inclusion.CLUSTER_SPANS_SPLITS));
        var included = evaluate(population, protocol(400, 950, 0), SPOT, prices);
        assertEquals(2, included.counts().getFirst().eligibleRows());
        assertEquals(1, included.counts().getFirst().independentEventBlocks());
    }

    @Test
    void purgeAndEmbargoUseDeterministicExactBoundaries() {
        var fixture = new Fixture();
        var population = build(List.of(), List.of(), Set.of(), List.of(), fixture, false, context(sessions())).reconstructAll(List.of(request(65)));
        var prices = points(quote(65, "100"), quote(125, "101"));
        var purge = evaluate(population, protocol(125, 950, 0), SPOT, prices);
        var embargo = evaluate(population, protocol(60, 950, 10), SPOT, prices);
        assertEquals(ImpactStudy.Inclusion.PURGED, purge.rows().getFirst().inclusion());
        assertEquals(ImpactStudy.Inclusion.EMBARGOED, embargo.rows().getFirst().inclusion());
        assertEquals(purge, evaluate(population, protocol(125, 950, 0), SPOT, prices));
    }

    @Test
    void matchedControlsUseOnlyTrainingAndPairTheSameTargetsWhileHoldingOutNormalization() {
        var fixture = new Fixture();
        var story = fixture.add(new NewsEvidence.StoryId("invented-wire", "event-session"), Observation.Change.ORIGINAL, null,
                NewsEvidence.Geography.DOMESTIC, A_WATCH, "Aurora reported higher profit.", Optional.empty(), "en",
                NewsEvidence.Authority.INDEPENDENT_REPORT, null, null, 520, 535);
        var monitor = fixture.monitor(story.scope(), NewsModel.MonitorState.COMPLETE, 0);
        var fixtureHistory = List.of(history(65, 10, 25, new EventModel.Forecast(1)), history(565, 510, 550, new EventModel.Forecast(1)),
                history(1065, 1010, 1040, new EventModel.Forecast(1)));
        var first = economic(MACRO, "feature-level", 12);
        var delayed = revised(first, "later-vintage", Observation.Change.CORRECTION, first.claim().revision(), at(1045));
        var change = new Observation(delayed.claim(), delayed.category(), delayed.role(), Optional.of(new Observation.EconomicValue("fixture-series",
                java.time.LocalDate.of(2024, 12, 1), new BigDecimal("99"), Observation.Unit.PERCENT)), delayed.temporal(),
                delayed.provenance(), delayed.quality(), delayed.coverage());
        var early = build(List.of(), List.of(story), Set.of(story.scope()), List.of(monitor), fixture, false, context(sessions(), List.of(first)))
                .reconstructAll(fixtureHistory);
        var late = build(List.of(), List.of(story), Set.of(story.scope()), List.of(monitor), fixture, false, context(sessions(), List.of(first, change)))
                .reconstructAll(fixtureHistory);
        var prices = points(quote(65, "100"), quote(125, "102"), quote(565, "100"), quote(625, "101"),
                quote(1065, "100"), quote(1125, "105"));
        var a = evaluate(early, protocol(400, 950, 0), SPOT, prices);
        var b = evaluate(late, protocol(400, 950, 0), SPOT, prices);
        assertEquals(early.cuts().getFirst(), late.cuts().getFirst());
        assertNotEquals(early.cuts().getLast().id(), late.cuts().getLast().id());
        assertFalse(a.trainingScales().isEmpty());
        assertEquals(a.trainingScales(), b.trainingScales());
        assertEquals(ImpactStudy.Cohort.MONITORED_CONTROL, a.rows().getFirst().cohort());
        assertEquals(ImpactStudy.Split.LOCKED_HOLDOUT, a.rows().getLast().split());
        var compare = a.comparisons().getFirst();
        assertEquals(ImpactStudy.Support.DESCRIPTIVE, compare.support());
        assertEquals(1, compare.independentControls());
        assertEquals(new BigDecimal("0.02"), compare.expected().orElseThrow());
        assertEquals(new BigDecimal("-0.01"), compare.abnormal().orElseThrow());
        for (var pair : a.pairs()) {
            var row = a.rows().stream().filter(candidate -> candidate.manifest().equals(pair.manifest())).findFirst().orElseThrow();
            assertEquals(pair.decision(), row.decision());
            assertEquals(pair.target(), row.outcome().window().orElseThrow());
            assertTrue(pair.augmented().containsAll(pair.domestic()));
            assertFalse(pair.without(HistoricalReconstruction.Family.COMPANY).contains(HistoricalReconstruction.Family.COMPANY));
        }
        assertEquals(3, a.pairs().size());
        var backfilled = time(quote(125, "102"), clock(clocks(at(450)),
                com.zerored.gmie.temporal.TemporalEvidence.Field.PROVIDER_OBSERVATION, stamp(at(125))));
        var lateTrainingOutcome = points(quote(65, "100"), backfilled, quote(565, "100"), quote(625, "101"),
                quote(1065, "100"), quote(1125, "105"));
        var excluded = evaluate(early, protocol(400, 950, 0), SPOT, lateTrainingOutcome);
        assertEquals(ImpactStudy.Support.INSUFFICIENT_INDEPENDENT_CONTROLS, excluded.comparisons().getFirst().support());
        assertTrue(excluded.trainingScales().isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 3, 5, 10, 15, 25})
    void allConfiguredForecastHorizonsUseExactElapsedEndpoints(int minutes) {
        var population = build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false,
                context(List.of(session("long-session", 0, 1800))))
                .reconstructAll(List.of(history(65, 10, 25, new EventModel.Forecast(minutes))));
        var endpoint = 65 + minutes * 60;
        var result = evaluate(population, protocol(400, 950, 0), SPOT, points(quote(65, "100"), quote(endpoint, "103"))).rows().getFirst().outcome();
        assertEquals(at(endpoint), result.end().orElseThrow().at());
        assertEquals(new BigDecimal("0.03"), result.simpleReturn().orElseThrow());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = HorizonOutcomes.Measure.class, names = {"VOLATILITY", "BASIS", "LIQUIDITY"})
    void qualifiedSyntheticS2LikeOutcomesKeepNativeUnits(HorizonOutcomes.Measure measure) {
        var dataset = new DatasetId(PROVIDER, "event-memory-outcome-measure");
        var unit = switch (measure) {
            case VOLATILITY -> Observation.Unit.PERCENT;
            case BASIS -> Observation.Unit.BASIS_POINTS;
            case LIQUIDITY -> Observation.Unit.COUNT;
            default -> throw new AssertionError(measure);
        };
        var series = new HorizonOutcomes.Series(dataset, "invented-measure", "fixture-s2-measure", HorizonOutcomes.Instrument.NIFTY_FUTURE,
                measure, unit, Optional.of(at(8500)));
        var facts = java.util.stream.LongStream.of(65, 125).mapToObj(second -> {
            var nativeFact = economic(dataset, "summary-" + second, second + 5);
            return new Observation(nativeFact.claim(), nativeFact.category(), nativeFact.role(), Optional.of(new Observation.EconomicValue(
                    series.key(), java.time.LocalDate.of(2025, 1, 3), BigDecimal.valueOf(second), unit)), nativeFact.temporal(), nativeFact.provenance(),
                    nativeFact.quality(), nativeFact.coverage());
        }).toList();
        var population = build(List.of(), List.of(), Set.of(), List.of(), new Fixture(), false, context(sessions()))
                .reconstructAll(List.of(request(65)));
        var inputs = outcomeLane(List.of(reader(dataset, Category.ECONOMIC, facts)), List.of(authority(series)));
        var function = new ImpactStudy(protocol(400, 950, 0), inputs);
        var result = function.evaluate(population, outcomeRequest(series, facts, HorizonOutcomes.Anchor.INFORMATION, null, 200))
                .rows().getFirst().outcome();
        assertEquals(BigDecimal.valueOf(60), result.movement().orElseThrow());
        assertEquals(unit.name(), result.end().orElseThrow().unit());
        assertTrue(result.simpleReturn().isEmpty());
    }

    private static HistoricalReconstruction.Request history(long decision, long from, long until, EventModel.Horizon horizon) {
        return new HistoricalReconstruction.Request(cut(decision), new EventSpan(at(from), at(until)), horizon,
                Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ImpactStudy.Protocol protocol(long validation, long holdout, int embargo) {
        return new ImpactStudy.Protocol("invented-protocol", at(0), at(validation), at(holdout), at(1500), Duration.ofSeconds(embargo),
                "fixture-window-overlap-check", Set.of(HistoricalReconstruction.Family.COMPANY), 1);
    }

    private static ImpactStudy.Result evaluate(HistoricalReconstruction.Population population, ImpactStudy.Protocol policy,
            HorizonOutcomes.Series series, List<Observation> facts) {
        return studyFor(policy, facts).evaluate(population, outcomeRequest(series, facts, HorizonOutcomes.Anchor.INFORMATION, null, 1600));
    }

    private static ImpactStudy studyFor(ImpactStudy.Protocol policy, List<Observation> facts) {
        return new ImpactStudy(policy, outcomeLane(List.of(reader(PRICE, Category.MARKET, facts)), List.of(authority(SPOT))));
    }

    private static final SourceCatalog.Dataset AUTHORITY_PUBLISHER =
            dataset("event-memory-research-outcome-authority", SourceCatalog.OUTCOME_AUTHORITY_SCHEMA);

    private static OutcomeAuthority.Definition authority(HorizonOutcomes.Series series) {
        var reference = ref(AUTHORITY_PUBLISHER.id(), series.key() + "-" + series.definition(), "first");
        return new OutcomeAuthority.Definition("fixture-native-authority", series, "fixture-schema", DomesticAuthority.Underlying.NIFTY_50,
                "domestic", new DatasetId(PROVIDER, "event-memory-history-calendar"), "invented-nifty", "calendar-v1",
                new Window(at(-69_000), at(8500)), series.measure() == HorizonOutcomes.Measure.PRICE
                        ? Set.of(Observation.PriceBasis.OBSERVATION, Observation.PriceBasis.VERIFIED_CLOSE) : Set.of(),
                new EventEvidence.Pointer(reference, Category.PUBLICATION, Optional.empty()));
    }

    private static HorizonOutcomes outcomeLane(List<EventEvidence> sources, List<OutcomeAuthority.Definition> definitions) {
        var markers = definitions.stream().map(definition -> new Observation(new Observation.Claim(definition.publication().revision(),
                Observation.Change.ORIGINAL, Optional.empty(), "fixture-authority"), Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference(definition.reference())), clocks(at(-70_000)),
                Optional.of(new Observation.Provenance(SourceCatalog.Route.IN_MEMORY, Optional.of("invented-series-authority"),
                        SourceCatalog.OUTCOME_AUTHORITY_SCHEMA, "fixture", Optional.empty())), new Observation.Quality(Set.of()),
                Observation.Coverage.OBSERVED)).toList();
        var publisher = new EventEvidence.Memory(AUTHORITY_PUBLISHER, Category.PUBLICATION, rights(AUTHORITY_PUBLISHER, null), policies(), markers);
        return new HorizonOutcomes(new HorizonOutcomes.SchedulePolicy("fixture-horizon-v1", Optional.of(Duration.ofMinutes(30)),
                Optional.of(Duration.ofSeconds(30))), sources, Optional.of(new OutcomeAuthority.Registry(publisher, definitions)));
    }

    private static ImpactStudy.Request outcomeRequest(HorizonOutcomes.Series series, List<Observation> facts, HorizonOutcomes.Anchor anchor,
            String event, long cutoff) {
        var samples = facts.stream().map(fact -> new HorizonOutcomes.Sample(fact.temporal().clocks().get(
                com.zerored.gmie.temporal.TemporalEvidence.Field.PROVIDER_OBSERVATION).bounds().orElseThrow().latest(), pointer(fact))).toList();
        return new ImpactStudy.Request(new HorizonOutcomes.Track(series, samples), anchor, Optional.ofNullable(event), cut(cutoff));
    }

    private static List<Observation> points(Observation... observations) { return Arrays.asList(observations); }

    private static Observation quote(long second, String value) {
        return quote(second, value, Observation.Unit.INDEX_POINTS, Observation.PriceBasis.OBSERVATION);
    }

    private static Observation quote(long second, String value, Observation.Unit unit, Observation.PriceBasis basis) {
        return quote(SPOT, second, value, unit, basis);
    }

    private static Observation quote(HorizonOutcomes.Series series, long second, String value) {
        return quote(series, second, value, series.unit(), Observation.PriceBasis.OBSERVATION);
    }

    private static Observation quote(HorizonOutcomes.Series series, long second, String value, Observation.Unit unit, Observation.PriceBasis basis) {
        var original = market(series.dataset(), series.key() + "-point-" + (second + 100000), at(second + 5));
        return new Observation(original.claim(), Category.MARKET, Observation.Role.HISTORICAL_RESEARCH,
                Optional.of(new Observation.MarketValue(series.key(), new BigDecimal(value), unit, basis,
                        basis == Observation.PriceBasis.VERIFIED_CLOSE ? Optional.of("invented-close-proof") : Optional.empty())),
                original.temporal(), original.provenance(), original.quality(), original.coverage());
    }
}

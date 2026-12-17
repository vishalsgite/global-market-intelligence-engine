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
        var inputs = new HorizonOutcomes(new HorizonOutcomes.SchedulePolicy("fixture-s2", Optional.empty(), Optional.empty()),
                List.of(reader(dataset, Category.ECONOMIC, facts)));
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
        return new ImpactStudy(policy, new HorizonOutcomes(new HorizonOutcomes.SchedulePolicy("fixture-horizon-v1", Optional.of(Duration.ofMinutes(30)),
                Optional.of(Duration.ofSeconds(30))), List.of(reader(PRICE, Category.MARKET, facts))));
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
        var original = market(PRICE, "point-" + (second + 100000), at(second + 5));
        return new Observation(original.claim(), Category.MARKET, Observation.Role.HISTORICAL_RESEARCH,
                Optional.of(new Observation.MarketValue(SPOT.key(), new BigDecimal(value), unit, basis,
                        basis == Observation.PriceBasis.VERIFIED_CLOSE ? Optional.of("invented-close-proof") : Optional.empty())),
                original.temporal(), original.provenance(), original.quality(), original.coverage());
    }
}

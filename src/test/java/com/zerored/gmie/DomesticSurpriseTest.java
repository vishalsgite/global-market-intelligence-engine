package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.event.SurpriseModel.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy.Field;
import com.zerored.gmie.event.EventTaxonomy.Kind;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.ReleaseSeries.Adjustment;
import com.zerored.gmie.event.ReleaseSeries.Frequency;
import com.zerored.gmie.event.ReleaseSeries.Key;
import com.zerored.gmie.event.ReleaseSeries.Unit;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.MospiGdpOfflineMapper;
import com.zerored.gmie.source.india.OfflineEconomicRelease.DecimalField;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Edition;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Invented domestic releases. Each numerical input takes the authorized event or independent estimate path. */
class DomesticSurpriseTest {
    private static final Dataset PRICE = source("prices", MospiCpiOfflineMapper.SCHEMA);
    private static final Dataset OUTPUT = source("output", MospiGdpOfflineMapper.SCHEMA);
    private static final Dataset RATE = source("rates", RbiMpcOfflineMapper.SCHEMA);
    private static final Dataset ESTIMATES = source("survey", "invented-estimates");
    private static final LocalDate DEC = LocalDate.of(2024, 12, 1);
    private static final Key CPI = cpi(DEC, false, false);
    private static final Key NOV = cpi(DEC.minusMonths(1), false, false);
    private static final Edition FIRST = new Edition("first", Change.ORIGINAL, Optional.empty());
    private static final Edition FINAL = new Edition("final", Change.REVISION, Optional.of("first"));

    @Test
    void aCpiRevisionPublishedAlongsideActualNeverSubstitutesForPreReleasePrior() {
        var run = new Releases(PRICE);
        run.add(NOV, Stage.PROVISIONAL, price(NOV, FIRST, "5.2", 15));
        run.add(NOV, Stage.CONFIRMED, price(NOV, FINAL, "5.3", 100));
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5.0", 100));
        run.expect(CPI, Stage.PROVISIONAL, "4.8", 65, ExpectationKind.MARKET_CONSENSUS);
        var result = run.assess(CPI, 125, NOV);
        var surprise = result.initialSurprise().value().orElseThrow();
        assertEquals(ExpectationKind.MARKET_CONSENSUS, surprise.expectation().declaration().kind());
        decimal("0.2", surprise.difference().value());
        assertEquals(Unit.PERCENTAGE_POINTS, surprise.difference().unit());
        assertTrue(surprise.relativePercent().isEmpty());
        var prior = result.prior();
        decimal("5.2", prior.asKnown().value().orElseThrow().value());
        decimal("5.3", prior.revised().value().orElseThrow().value());
        decimal("-0.2", prior.change().value().orElseThrow().value());
        decimal("-0.2", prior.changeVsOriginal().value().orElseThrow().value());
        decimal("-0.3", prior.changeVsRevised().value().orElseThrow().value());
        decimal("0.1", prior.revisionMagnitude().value().orElseThrow().value());
        assertEquals(prior.revised().value().orElseThrow().edition(), prior.changeVsRevised().value().orElseThrow().comparison());
        var late = run.assess(CPI, 125, new Prior(NOV, Optional.of(cut(30)), cut(120)), Optional.empty());
        assertEquals(Reason.UNPROVEN_TIME, late.prior().asKnown().reason());
        assertTrue(late.prior().change().value().isEmpty());
    }

    @Test
    void bUnchangedRepoHasZeroMoveAndPositiveTwentyFiveBasisPointSurprise() {
        var run = new Releases(RATE);
        var prior = repo(DEC.minusMonths(2));
        var current = repo(DEC);
        run.add(prior, Stage.ANNOUNCED, decision(prior, "6.50", 15));
        run.add(current, Stage.ANNOUNCED, decision(current, "6.50", 100));
        run.expect(current, Stage.ANNOUNCED, "6.25", 65, ExpectationKind.ANALYST_FORECAST);
        var result = run.assess(current, 125, prior);
        decimal("0", result.prior().change().value().orElseThrow().basisPoints().orElseThrow());
        var surprise = result.initialSurprise().value().orElseThrow();
        decimal("0.25", surprise.difference().value());
        decimal("25", surprise.difference().basisPoints().orElseThrow());
        assertTrue(surprise.relativePercent().isEmpty());
        assertTrue(result.prior().revised().value().isEmpty());
    }

    @ParameterizedTest
    @CsvSource({"6.0,6.5,6.8,0.3,0.8", "-2.0,-3.0,-2.5,0.5,-0.5", "0,0,0,0,0"})
    void cGdpGrowthIsComparedInPercentagePoints(String prior, String expected, String actual, String surprise, String change) {
        var run = new Releases(OUTPUT);
        var first = gdp(4, "constant-prices", 2011, Adjustment.UNADJUSTED);
        var second = gdp(7, "constant-prices", 2011, Adjustment.UNADJUSTED);
        run.add(first, Stage.PROVISIONAL, output(MospiGdpOfflineMapper.Span.Q1, prior, 15));
        run.add(second, Stage.PROVISIONAL, output(MospiGdpOfflineMapper.Span.Q2, actual, 100));
        run.expect(second, Stage.PROVISIONAL, expected, 65, ExpectationKind.SURVEY_MEDIAN);
        var result = run.assess(second, 125, first);
        var pair = result.initialSurprise().value().orElseThrow();
        decimal(surprise, pair.difference().value());
        decimal(change, result.prior().change().value().orElseThrow().value());
        assertTrue(pair.relativePercent().isEmpty());
    }

    @Test
    void dMissingExpectationAndRevisedPreReleasePriorStaySeparate() {
        var run = new Releases(PRICE);
        run.add(NOV, Stage.PROVISIONAL, price(NOV, FIRST, "5.2", 15));
        run.add(NOV, Stage.CONFIRMED, price(NOV, FINAL, "5.3", 50));
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
        var result = run.assess(CPI, 125, NOV);
        assertEquals(Case.B_ACTUAL_ONLY, result.outcome());
        assertEquals(Reason.MISSING, result.initialSurprise().reason());
        assertEquals(Reason.NOT_APPLICABLE, result.prior().later().reason());
        decimal("5.3", result.prior().asKnown().value().orElseThrow().value());
        decimal("-0.3", result.prior().changeVsRevised().value().orElseThrow().value());
    }

    @Test
    void aMonthlyYoySeriesCannotSkipAnUnobservedPreviousMonth() {
        var run = new Releases(PRICE);
        var october = cpi(DEC.minusMonths(2), false, false);
        run.add(october, Stage.PROVISIONAL, price(october, FIRST, "5.2", 15));
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
        var prior = run.assess(CPI, 125, october).prior();
        assertEquals(Reason.INCOMPATIBLE, prior.change().reason());
        assertEquals(Reason.INCOMPATIBLE, prior.changeVsOriginal().reason());
    }

    @Test
    void ePostReleaseExpectationCannotCreateASurprise() {
        var run = new Releases(PRICE);
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
        run.expect(CPI, Stage.PROVISIONAL, "4.8", 101, ExpectationKind.MODEL_FORECAST);
        var result = run.assess(CPI, 125, null);
        assertEquals(Reason.AFTER_RELEASE, result.initialSurprise().reason());
        assertTrue(result.initialSurprise().value().isEmpty());
    }

    @Test
    void fLaterCpiCorrectionCannotRewriteAnEarlierDecisionOrBorrowItsExpectation() {
        var run = new Releases(PRICE);
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "-0.50", 100));
        run.expect(CPI, Stage.PROVISIONAL, "0", 60, ExpectationKind.INDIVIDUAL);
        var first = run.assess(CPI, 125, null);
        run.add(CPI, Stage.CONFIRMED, price(CPI, FINAL, "-0.30", 150));
        var replay = run.assess(CPI, 125, null);
        assertEquals(first.initialSurprise(), replay.initialSurprise());
        var current = run.assess(CPI, 170, null, Optional.of(cut(125)));
        decimal("-0.50", current.initialSurprise().value().orElseThrow().difference().value());
        decimal("0.20", current.revisionMagnitude().value().orElseThrow().value());
        assertEquals(Reason.MISSING, current.revisionSurprise().reason());
    }

    @Test
    void realNominalBasePeriodAndAdjustmentMustMatchTheIndependentGdpSeries() {
        var actual = output(MospiGdpOfflineMapper.Span.Q2, "6.8", 100);
        for (var incompatible : List.of(gdp(7, "current-prices", 2011, Adjustment.UNADJUSTED),
                gdp(7, "constant-prices", 2022, Adjustment.UNADJUSTED),
                gdp(7, "constant-prices", 2011, Adjustment.SEASONALLY_ADJUSTED),
                gdp(4, "constant-prices", 2011, Adjustment.UNADJUSTED))) {
            var run = new Releases(OUTPUT);
            run.add(incompatible, Stage.PROVISIONAL, actual);
            run.expect(incompatible, Stage.PROVISIONAL, "6.5", 65, ExpectationKind.SURVEY_MEAN);
            assertTrue(run.assess(incompatible, 125, null).actual().value().isEmpty());
        }
    }

    @Test
    void declaredForecastKindsChangeAuditMetadataWithoutChangingTheNativeDifference() {
        var kinds = List.of(ExpectationKind.OFFICIAL_FORECAST, ExpectationKind.CENTRAL_BANK_FORECAST,
                ExpectationKind.ANALYST_FORECAST, ExpectationKind.MODEL_FORECAST, ExpectationKind.MARKET_CONSENSUS);
        var ids = new HashSet<String>();
        var economicIds = new HashSet<String>();
        for (var kind : kinds) {
            var run = new Releases(PRICE);
            run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
            run.expect(CPI, Stage.PROVISIONAL, "4.8", 65, kind);
            var assessment = run.assess(CPI, 125, null);
            ids.add(assessment.id());
            var pair = assessment.initialSurprise().value().orElseThrow();
            assertEquals(kind, pair.expectation().declaration().kind());
            economicIds.add(pair.difference().evidenceId());
        }
        assertEquals(kinds.size(), ids.size());
        assertEquals(1, economicIds.size());
    }

    @Test
    void incompatibleEstimateUnitAndDisagreeingSourcesNeverProduceASyntheticConsensus() {
        var wrong = new Releases(PRICE);
        wrong.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
        wrong.expect(CPI, Stage.PROVISIONAL, "500", 60, ExpectationKind.INDIVIDUAL, Unit.BASIS_POINTS);
        assertEquals(Reason.INCOMPATIBLE, wrong.assess(CPI, 125, null).initialSurprise().reason());
        var conflicting = new Releases(PRICE);
        conflicting.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, "5", 100));
        conflicting.expect(CPI, Stage.PROVISIONAL, "4.8", 65, ExpectationKind.MARKET_CONSENSUS);
        conflicting.expect(CPI, Stage.PROVISIONAL, "5.2", 70, ExpectationKind.OFFICIAL_FORECAST);
        assertEquals(Reason.CONFLICT, conflicting.assess(CPI, 125, null).initialSurprise().reason());
    }

    @Test
    void foodPriceSeriesAndGuardedStageCannotBeRelabelledAsHeadlineOrProvisional() {
        var food = cpi(DEC, false, true);
        var initial = guarded(price(food, FIRST, "4.5", 100), "domestic-cpi-PROVISIONAL");
        var revision = guarded(price(food, FINAL, "4.6", 150), "domestic-cpi-FINAL");
        var run = new Releases(PRICE);
        run.add(food, Stage.PROVISIONAL, initial);
        run.add(food, Stage.CONFIRMED, revision);
        run.expect(food, Stage.PROVISIONAL, "4.2", 65, ExpectationKind.SURVEY_MEAN);
        decimal("0.3", run.assess(food, 125, null).initialSurprise().value().orElseThrow().difference().value());
        decimal("0.1", run.assess(food, 170, null).revisionMagnitude().value().orElseThrow().value());
        var changedStage = new Releases(PRICE);
        changedStage.add(food, Stage.PROVISIONAL, initial);
        changedStage.add(food, Stage.PROVISIONAL, revision);
        assertEquals(Reason.INCOMPATIBLE, changedStage.assess(food, 170, null).actual().reason());
        var changedFamily = new Releases(PRICE);
        changedFamily.add(CPI, Stage.PROVISIONAL, initial);
        assertTrue(changedFamily.assess(CPI, 125, null).actual().value().isEmpty());
    }

    @Test
    void exactSignedDecimalsAgainstAnIndependentScaledIntegerOracle() {
        var random = new SplittableRandom(0x4B03L);
        for (int i = 0; i < 128; i++) {
            long rate = random.nextLong(-99_000_000, 99_000_000);
            long consensus = random.nextLong(-99_000_000, 99_000_000);
            int scale = random.nextInt(6, 19);
            var run = new Releases(PRICE);
            run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, BigDecimal.valueOf(rate, scale).toPlainString(), 100));
            run.expect(CPI, Stage.PROVISIONAL, BigDecimal.valueOf(consensus, scale).toPlainString(), 65, ExpectationKind.SURVEY_MEAN);
            var pair = run.assess(CPI, 125, null).initialSurprise().value().orElseThrow();
            var units = BigInteger.valueOf(rate - consensus);
            assertEquals(units, pair.difference().value().setScale(scale).unscaledValue());
            assertEquals(units, pair.difference().basisPoints().orElseThrow().setScale(scale - 2).unscaledValue());
        }
    }

    @ParameterizedTest
    @CsvSource({"6.250000000000000001,6.25,0.000000000000000001,0.0000000000000001",
            "999999999999.999999999999999999,0,999999999999.999999999999999999,99999999999999.9999999999999999",
            "0,-0.0001,0.0001,0.01"})
    void noRoundingOfRawDecimalsOrBasisPoints(String rate, String expected, String points, String bp) {
        var run = new Releases(PRICE);
        run.add(CPI, Stage.PROVISIONAL, price(CPI, FIRST, rate, 100));
        run.expect(CPI, Stage.PROVISIONAL, expected, 65, ExpectationKind.SURVEY_MEAN);
        var difference = run.assess(CPI, 125, null).initialSurprise().value().orElseThrow().difference();
        decimal(points, difference.value());
        decimal(bp, difference.basisPoints().orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({"120,125,-4", "101,99,2.020202020202020202020202020202020", "120,0,", "120,-2,"})
    void relativePercentageRequiresAPositiveComparableIndex(String level, String estimate, String expected) {
        var run = new Releases(PRICE);
        var key = cpi(DEC, true, false);
        run.add(key, Stage.PROVISIONAL, price(key, FIRST, level, 100));
        run.expect(key, Stage.PROVISIONAL, estimate, 65, ExpectationKind.SURVEY_MEAN);
        var surprise = run.assess(key, 125, null).initialSurprise().value().orElseThrow();
        assertTrue(surprise.difference().basisPoints().isEmpty());
        if (expected == null) assertTrue(surprise.relativePercent().isEmpty());
        else decimal(expected, surprise.relativePercent().orElseThrow());
    }

    private static void decimal(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> expected + " versus " + actual);
    }

    private static Dataset source(String id, String schema) {
        var dataset = new DatasetId(new ProviderId(Family.SYNTHETIC, "invented-" + id), "event-memory-" + id);
        return new Dataset(dataset, Route.IN_MEMORY, CAPABILITIES, Set.of(Category.ECONOMIC), Qualification.QUALIFIED, schema, AGREEMENT);
    }

    private static Key key(Kind kind, LocalDate date, ReleaseSeries.Definition definition) {
        var event = new EventModel.Coordinates("invented-office", "IN", definition.component(), kind,
                "release-" + date, "domestic", Optional.of(date));
        return new Key(event, date, definition);
    }

    private static Key cpi(LocalDate date, boolean level, boolean food) {
        var measure = level ? "index" : "yoy";
        var family = food ? "food" : "general";
        var concept = (food ? "food-cpi-" : "headline-cpi-") + measure;
        return key(Kind.CPI_RELEASE, date, new ReleaseSeries.Definition("cpi:" + family + ":all-india:COMBINED:2012:" + measure,
                level ? Field.CPI_INDEX : Field.INFLATION, concept, concept, "all-india", "combined", Optional.empty(),
                level ? Unit.INDEX_POINTS : Unit.PERCENT_LEVEL, Optional.of(2012), Adjustment.UNADJUSTED, Frequency.MONTHLY,
                "as-published", "fixture-cpi"));
    }

    private static Key repo(LocalDate date) {
        return key(Kind.SCHEDULED_MPC, date, new ReleaseSeries.Definition("laf-policy-repo:announced", Field.REPO, "repo-level",
                "policy-rate", "all-india", "eligible-facility", Optional.empty(), Unit.PERCENT_LEVEL, Optional.empty(),
                Adjustment.NOT_APPLICABLE, Frequency.DECISION, "as-published", "fixture-rate"));
    }

    private static Key gdp(int month, String basis, int base, Adjustment adjustment) {
        return key(Kind.GDP_RELEASE, LocalDate.of(2024, month, 1),
                new ReleaseSeries.Definition("nas:all-india:GDP:CONSTANT:2011:QUARTERLY:yoy", Field.GDP, "gdp", "gdp-market-yoy",
                        "all-india", "total-economy", Optional.empty(), Unit.PERCENT_LEVEL, Optional.of(base), adjustment,
                        Frequency.QUARTERLY, basis, "fixture-output"));
    }

    private static Publication published(Dataset dataset, int at) {
        var instant = START.plusSeconds(at);
        return new Publication(dataset.id(), dataset.definitionVersion(), "invented-" + at, "fixture-" + at,
                LocalDate.of(2025, 1, 3), Optional.empty(), Optional.empty(), Optional.of(stamp(instant)),
                Optional.of(instant.plusSeconds(1)), Optional.of(instant.plusSeconds(2)));
    }

    private static Observation price(Key key, Edition edition, String amount, int at) {
        var level = key.series().unit() == Unit.INDEX_POINTS;
        var field = Optional.of(new DecimalField(amount, key.series().unit().observationUnit()));
        var row = new MospiCpiOfflineMapper.ExtractedRow(YearMonth.from(key.period()), MospiCpiOfflineMapper.Population.COMBINED,
                2012, edition.change() == Change.ORIGINAL ? MospiCpiOfflineMapper.Stage.PROVISIONAL : MospiCpiOfflineMapper.Stage.FINAL,
                MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, edition, level ? field : Optional.empty(), level ? Optional.empty() : field);
        var mapper = new MospiCpiOfflineMapper(PRICE, Set.of(2012));
        var release = new MospiCpiOfflineMapper.ExtractedRelease(published(PRICE, at), row, Optional.empty());
        return (key.series().nativeSeries().startsWith("cpi:food:") ? mapper.mapFood(release) : mapper.map(release))
                .observations().getFirst();
    }

    private static Observation guarded(Observation original, String reason) {
        var claim = original.claim();
        return new Observation(new Observation.Claim(claim.revision(), claim.change(), claim.predecessor(), reason),
                original.category(), original.role(), original.value(), original.temporal(), original.provenance(),
                original.quality(), original.coverage());
    }

    private static Observation decision(Key key, String amount, int at) {
        var input = new RbiMpcOfflineMapper.ExtractedDecision(published(RATE, at), FIRST, RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION,
                key.event().release(), RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO, key.period(), Optional.empty(),
                new DecimalField(amount, Observation.Unit.PERCENT), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty());
        return new RbiMpcOfflineMapper(RATE).map(input).observations().getFirst();
    }

    private static Observation output(MospiGdpOfflineMapper.Span span, String growth, int at) {
        var row = new MospiGdpOfflineMapper.ExtractedRow(new MospiGdpOfflineMapper.Period(2024, span),
                MospiGdpOfflineMapper.Aggregate.GDP, MospiGdpOfflineMapper.Prices.CONSTANT, 2011,
                MospiGdpOfflineMapper.Vintage.QUARTERLY, new Edition("QUARTERLY:v1", Change.ORIGINAL, Optional.empty()),
                Optional.of(new DecimalField("12345", Observation.Unit.INR_CRORE)),
                Optional.of(new DecimalField(growth, Observation.Unit.PERCENT)));
        return new MospiGdpOfflineMapper(OUTPUT, Set.of(2011)).map(
                new MospiGdpOfflineMapper.ExtractedRelease(published(OUTPUT, at), List.of(row))).observations().getLast();
    }

    private static EventEvidence reader(Dataset dataset, List<Observation> observations) {
        var grants = List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE).stream()
                .map(op -> grant(scope(dataset.id(), Category.ECONOMIC, op))).toList();
        return new EventEvidence.Memory(dataset, Category.ECONOMIC, new Entitlement(CLOCK, Set.of(TRUSTED), grants),
                policies(), observations);
    }

    private static EventEvidence.Pointer pointer(Observation value) {
        return new EventEvidence.Pointer(value.claim().revision(), Category.ECONOMIC, Optional.empty());
    }

    private static final class Releases {
        private final Dataset publisher;
        private final List<Observation> actuals = new ArrayList<>();
        private final HashMap<Observation.RevisionRef, Key> releases = new HashMap<>();
        private final HashMap<Observation.RevisionRef, EventModel.Definition> components = new HashMap<>();
        private final HashMap<Observation.RevisionRef, EventModel.IdentityProof> identities = new HashMap<>();
        private final HashSet<EventModel.Authority> authorities = new HashSet<>();
        private final List<Observation> forecasts = new ArrayList<>();
        private final List<Expectation> declarations = new ArrayList<>();

        Releases(Dataset publisher) { this.publisher = publisher; }

        void add(Key key, Stage stage, Observation fact) {
            var ref = fact.claim().revision();
            var series = key.series();
            var measurement = new EventModel.Measurement(series.nativeSeries(), Optional.of(key.period()),
                    series.geography(), series.basis(), series.baseYear(), series.unit().observationUnit());
            components.put(ref, new EventModel.Definition(key.event(), series.field(), series.component(), stage,
                    Optional.of(measurement), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of()));
            identities.put(ref, new EventModel.IdentityProof(key.event(), "fixture-match", stamp(START)));
            authorities.add(new EventModel.Authority(publisher.id(), key.event().issuer(), "IN", key.event().kind(),
                    series.field(), Optional.of(series.nativeSeries())));
            actuals.add(fact);
            releases.put(ref, key);
        }

        void expect(Key key, Stage stage, String amount, int at, ExpectationKind kind) {
            expect(key, stage, amount, at, kind, key.series().unit());
        }

        void expect(Key key, Stage stage, String amount, int at, ExpectationKind kind, Unit unit) {
            var reference = ref(ESTIMATES.id(), "estimate-" + at, "first");
            var value = new Observation.EconomicValue("estimate", key.period(), new BigDecimal(amount), unit.observationUnit());
            var origin = new Observation.Provenance(Route.IN_MEMORY, Optional.of("study-" + at), ESTIMATES.definitionVersion(),
                    "fixture-estimate", Optional.empty());
            var fact = new Observation(new Observation.Claim(reference, Change.ORIGINAL, Optional.empty(), "published"),
                    Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND, Optional.of(value), published(ESTIMATES, at).temporal(),
                    Optional.of(origin), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            forecasts.add(fact);
            declarations.add(new Expectation(pointer(fact), new Target(key, stage, Optional.empty()), "estimate", unit, kind,
                    "independent-estimate", Optional.of(new TemporalEvidence.Window(START, START.plusSeconds(25))),
                    Acquisition.CONTEMPORANEOUS_FIXTURE));
        }

        Assessment assess(Key key, int at, Key prior) {
            return assess(key, at, prior == null ? null : new Prior(prior, Optional.of(cut(30)), cut(95)), Optional.empty());
        }

        Assessment assess(Key key, int at, Prior prior, Optional<TemporalEvidence.Cut> initial) {
            var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 5),
                    Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);
            var policy = new EventModel.Policy("events-v1", 128, components, identities, authorities, Set.of(), List.of(), List.of());
            var events = new EventEngine(settings, policy, List.of(reader(publisher, actuals)));
            var scope = new Policy("surprise-v1", actuals.stream().map(DomesticSurpriseTest::pointer).toList(), releases,
                    declarations, Duration.ZERO, Duration.ofMinutes(5));
            var engine = new SurpriseEngine(events, scope, forecasts.isEmpty() ? List.of() : List.of(reader(ESTIMATES, forecasts)));
            return engine.evaluate(new Request(key, cut(at), new EventModel.Forecast(1), initial, Optional.ofNullable(prior), Optional.empty()));
        }
    }
}

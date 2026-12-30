package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.event.SurpriseModel.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.ReleaseSeries.Key;
import com.zerored.gmie.event.ReleaseSeries.Unit;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.OfflineEconomicRelease;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Invented defined series and independently scoped publication examples. */
class SurpriseEngineTest {
    private static final LocalDate PERIOD = LocalDate.of(2024, 12, 1);
    private static final Dataset PUBLISHER = dataset("statistical-office", "release", MospiCpiOfflineMapper.SCHEMA);
    private static final Dataset FORECASTER = dataset("survey-publisher", "expectation", "fixture-survey");
    private static final ReleaseSeries.Definition CPI = new ReleaseSeries.Definition("cpi:general:all-india:COMBINED:2024:yoy",
            EventTaxonomy.Field.INFLATION, "headline-yoy", "headline-cpi-yoy", "all-india", "combined", Optional.empty(),
            Unit.PERCENT_LEVEL, Optional.of(2024), ReleaseSeries.Adjustment.UNADJUSTED, ReleaseSeries.Frequency.MONTHLY,
            "as-published", "invented-cpi-method");
    private static final Key CURRENT = key("dec-release", PERIOD, CPI);
    private static final GmieProperties SETTINGS = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 5),
            Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);

    @ParameterizedTest
    @CsvSource({"5.00,4.99,0.01,ABOVE", "5.00,5.50,-0.50,BELOW", "5.000,5.00,0,INLINE",
            "5.000000000000000001,5.000000000000000000,0.000000000000000001,ABOVE", "-0.50,0.25,-0.75,BELOW"})
    void exactMatchedNumbersHaveAStatisticalSignAndNoMarketDirection(String actual, String forecast, String difference, Sign sign) {
        var f = new Fixture();
        var release = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, actual, 100), CURRENT, Stage.PROVISIONAL);
        var evidence = f.expect(expectation(FORECASTER, "survey", "first", null, PERIOD, forecast, Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var assessed = f.at(CURRENT, 125);
        assertEquals(Case.A_MATCHED, assessed.outcome());
        var value = value(assessed.initialSurprise());
        assertDecimal(difference, value.difference());
        assertEquals(Unit.PERCENTAGE_POINTS, value.difference().unit());
        assertEquals(sign, value.difference().sign());
        assertEquals(release.claim().revision(), value.difference().actual());
        assertEquals(evidence.pointer().revision(), value.difference().comparison());
        assertEquals(ExpectationKind.SURVEY_MEDIAN, value.expectation().declaration().kind());
        assertFalse(value.actual().grants().isEmpty());
        assertFalse(value.expectation().grants().isEmpty());
        assertEquals(EventModel.EmpiricalAssessment.UNAVAILABLE, assessed.impact());
    }

    @Test
    void randomizedSignedHundredthsMatchIndependentIntegerOracle() {
        var generator = new java.util.Random(41_001);
        for (int i=0;i<128;i++) {
            int actual = generator.nextInt(-500,2001);
            int expectation = generator.nextInt(-500,2001);
            exactMatchedNumbersHaveAStatisticalSignAndNoMarketDirection(BigDecimal.valueOf(actual,2).toPlainString(),
                    BigDecimal.valueOf(expectation,2).toPlainString(), BigDecimal.valueOf(actual-expectation,2).toPlainString(),
                    actual == expectation ? Sign.INLINE : actual > expectation ? Sign.ABOVE : Sign.BELOW);
        }
    }

    @Test
    void scheduleAndMissingInputsDoNotBecomeActualOrExpectation() {
        var f = new Fixture();
        f.schedule(CURRENT, 20, 100);
        var empty = f.at(CURRENT, 102);
        assertEquals(Case.C_ACTUAL_UNAVAILABLE, empty.outcome());
        assertEquals(1, empty.schedules().size());
        assertTrue(empty.actual().value().isEmpty());
        assertTrue(empty.initialSurprise().value().isEmpty());

        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        assertEquals(Case.C_ACTUAL_UNAVAILABLE, f.at(CURRENT, 102).outcome());
        var actual = f.at(CURRENT, 115);
        assertEquals(Case.B_ACTUAL_ONLY, actual.outcome());
        assertEquals(Reason.MISSING, actual.initialSurprise().reason());
        assertEquals(Reason.MISSING, actual.prior().change().reason());
        assertEquals(1, actual.schedules().size());
    }

    @Test
    void latePublicationLateReceiptAndRetrospectiveAcquisitionHaveDistinctReasons() {
        assertEquals(Reason.AFTER_RELEASE,
                singleExpectation(110, 114, Acquisition.CONTEMPORANEOUS_FIXTURE).initialSurprise().reason());
        assertEquals(Reason.LATE_SYSTEM_KNOWLEDGE,
                singleExpectation(80, 115, Acquisition.CONTEMPORANEOUS_FIXTURE).initialSurprise().reason());
        assertEquals(Reason.RETROSPECTIVE,
                singleExpectation(80, 85, Acquisition.RETROSPECTIVE_FIXTURE).initialSurprise().reason());
    }

    @Test
    void overlappingAndDateOnlyClocksWithholdAndSameStreamOrderingCanResolveAnExactTie() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var overlap = expectation(FORECASTER, "overlap", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 98, 108);
        overlap = time(overlap, clock(overlap.temporal(), Field.SOURCE_PUBLICATION,
                Stamp.bounded(START.plusSeconds(98), START.plusSeconds(101), TemporalEvidence.Origin.SYNTHETIC, "overlap")));
        f.expect(overlap, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.UNPROVEN_TIME, f.at(CURRENT, 125).initialSurprise().reason());

        var date = new Fixture();
        date.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var daily = expectation(FORECASTER, "date", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 90, 94);
        daily = time(daily, clock(daily.temporal(), Field.SOURCE_PUBLICATION,
                Stamp.date(PERIOD, Optional.of(ZoneOffset.UTC), TemporalEvidence.Origin.SYNTHETIC, "display-only")));
        date.expect(daily, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.UNPROVEN_TIME, date.at(CURRENT, 125).initialSurprise().reason());

        var tied = new Fixture();
        var release = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        release = time(release, clock(release.temporal(), Field.SOURCE_PUBLICATION, positioned(100, 9)));
        tied.actual(release, CURRENT, Stage.PROVISIONAL);
        var concurrent = expectation(FORECASTER, "ordered", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 100, 100);
        var temporal = concurrent.temporal();
        for (var field : List.of(Field.SOURCE_PUBLICATION, Field.FIRST_OBSERVED, Field.RECEIPT,
                Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION)) {
            temporal = clock(temporal, field, positioned(100, field == Field.SOURCE_PUBLICATION ? 1 : 2));
        }
        tied.expect(time(concurrent, temporal), target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Case.A_MATCHED, tied.at(CURRENT, 125).outcome());
        var unproven = new Fixture();
        unproven.actual(time(release, clock(release.temporal(), Field.SOURCE_PUBLICATION, stamp(START.plusSeconds(100)))),
                CURRENT, Stage.PROVISIONAL);
        unproven.expect(time(concurrent, temporal), target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.UNPROVEN_TIME, unproven.at(CURRENT, 125).initialSurprise().reason());
    }

    @Test
    void actualUncertaintyUsesItsEarliestBoundAndLateReceiptsRemainUnavailableAtBothCuts() {
        var f = new Fixture();
        var actual = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        actual = time(actual, clock(actual.temporal(), Field.SOURCE_PUBLICATION,
                Stamp.bounded(START.plusSeconds(98), START.plusSeconds(102), TemporalEvidence.Origin.SYNTHETIC, "release-window")));
        f.actual(actual, CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "inside-release-window", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 99, 99),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.AFTER_RELEASE, f.at(CURRENT, 120).initialSurprise().reason());

        var late = new Fixture();
        late.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        late.expect(expectation(FORECASTER, "late-system-receipt", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 80, 115),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.LATE_SYSTEM_KNOWLEDGE, late.at(CURRENT, 110).initialSurprise().reason());
        var afterReceipt = late.at(CURRENT, 125);
        assertEquals(Reason.LATE_SYSTEM_KNOWLEDGE, afterReceipt.initialSurprise().reason());
        var diagnostic = afterReceipt.expectationTiming().getFirst();
        assertEquals(START.plusSeconds(80), diagnostic.publication().orElseThrow().bounds().orElseThrow().earliest());
        assertEquals(START.plusSeconds(115), diagnostic.firstKnown().orElseThrow().bounds().orElseThrow().earliest());
    }

    @Test
    void postReleaseExpectationAmendmentDoesNotReplaceTheEligibleEdition() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var first = expectation(FORECASTER, "amended-survey", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 60, 64);
        var late = expectation(FORECASTER, "amended-survey", "second", first, PERIOD, "5.00", Unit.PERCENT_LEVEL, 105, 109);
        f.expect(first, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        f.expect(late, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var a = f.at(CURRENT, 105);
        var b = f.at(CURRENT, 135);
        assertEquals(first.claim().revision(), value(b.initialSurprise()).difference().comparison());
        assertDecimal("-0.50", value(b.initialSurprise()).difference());
        assertEquals(value(a.initialSurprise()).difference().evidenceId(), value(b.initialSurprise()).difference().evidenceId());
        var tooEarly = f.at(CURRENT, 63);
        assertEquals(Case.C_ACTUAL_UNAVAILABLE, tooEarly.outcome());
        assertTrue(tooEarly.initialSurprise().value().isEmpty());
    }

    @Test
    void conflictingAndAmbiguousExpectationsDoNotCreateAConsensus() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "median", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var competing = expectation(dataset("other-publisher", "other", "fixture-survey"), "alternative", "first",
                null, PERIOD, "6.0", Unit.PERCENT_LEVEL, 61, 65);
        f.expect(competing, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.CONFLICT, f.at(CURRENT, 120).initialSurprise().reason());
        f.facts.remove(competing);
        f.facts.add(new Observation(competing.claim(), competing.category(), competing.role(),
                Optional.of(new Observation.EconomicValue("survey-value", PERIOD, new BigDecimal("5.50"), Observation.Unit.PERCENT)),
                competing.temporal(), competing.provenance(), competing.quality(), competing.coverage()));
        assertEquals(Reason.AMBIGUOUS, f.at(CURRENT, 120).initialSurprise().reason());
    }

    @Test
    void incompatiblePeriodCpiBaseConceptAdjustmentPopulationAndCoverageStaySeparate() {
        var variants = List.of(
                key("dec-release", PERIOD.minusMonths(1), CPI),
                key("dec-release", PERIOD, altered(CPI, "headline-cpi-yoy", 2012, "combined", ReleaseSeries.Adjustment.UNADJUSTED)),
                key("dec-release", PERIOD, altered(CPI, "core-cpi-yoy", 2024, "combined", ReleaseSeries.Adjustment.UNADJUSTED)),
                key("dec-release", PERIOD, altered(CPI, "headline-cpi-yoy", 2024, "combined", ReleaseSeries.Adjustment.SEASONALLY_ADJUSTED)),
                key("dec-release", PERIOD, altered(CPI, "headline-cpi-yoy", 2024, "rural", ReleaseSeries.Adjustment.UNADJUSTED)));
        for (var incompatible : variants) {
            var f = new Fixture();
            f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
            f.expect(expectation(FORECASTER, "different-definition", "first", null, incompatible.period(), "5.5",
                    Unit.PERCENT_LEVEL, 60, 64), target(incompatible), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
            var result = f.at(CURRENT, 120);
            assertEquals(Case.B_ACTUAL_ONLY, result.outcome(), incompatible.toString());
            assertEquals(Reason.INCOMPATIBLE, result.initialSurprise().reason());
        }
    }

    @Test
    void rateChangeAllowsBasisPointsWhileRbiRateLevelRejectsThem() {
        var rate = new ReleaseSeries.Definition("laf-policy-repo:announced", EventTaxonomy.Field.REPO, "repo-level", "policy-rate",
                "all-india", "eligible-facility", Optional.empty(), Unit.PERCENT_LEVEL, Optional.empty(),
                ReleaseSeries.Adjustment.NOT_APPLICABLE, ReleaseSeries.Frequency.DECISION, "as-published", "invented-policy-method");
        var key = new Key(new EventModel.Coordinates("invented-mpc", "IN", "policy", EventTaxonomy.Kind.SCHEDULED_MPC,
                "fixture-meeting", "policy", Optional.empty()), PERIOD, rate);
        var source = dataset("policy-issuer", "decision", RbiMpcOfflineMapper.SCHEMA);
        var issued = new RbiMpcOfflineMapper(source).map(new RbiMpcOfflineMapper.ExtractedDecision(
                publication(source, "invented-resolution", 100), new OfflineEconomicRelease.Edition("first", Observation.Change.ORIGINAL,
                Optional.empty()), RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION, "fixture-meeting", RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO,
                PERIOD, Optional.empty(), decimal("6.25", Observation.Unit.PERCENT), Optional.of(decimal("6.50", Observation.Unit.PERCENT)),
                Optional.of(decimal("-25", Observation.Unit.BASIS_POINTS)), Optional.empty(), Optional.empty(), Optional.empty())).observations();
        var f = new Fixture();
        f.actual(issued.getFirst(), key, Stage.ANNOUNCED);
        f.expect(expectation(FORECASTER, "bad-level-conversion", "first", null, PERIOD, "625", Unit.BASIS_POINTS, 60, 64),
                new Target(key, Stage.ANNOUNCED, Optional.empty()), Unit.BASIS_POINTS, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.INCOMPATIBLE, f.at(key, 120).initialSurprise().reason());
        assertEquals(Reason.MISSING, f.at(key, 120).prior().change().reason());

        var move = new ReleaseSeries.Definition("laf-policy-repo:announced-move", EventTaxonomy.Field.REPO, "repo-change",
                "repo-decision-change", "all-india", "eligible-facility", Optional.empty(), Unit.BASIS_POINTS, Optional.empty(),
                ReleaseSeries.Adjustment.NOT_APPLICABLE, ReleaseSeries.Frequency.DECISION, "as-published", "invented-policy-method");
        var moveKey = new Key(key.event(), PERIOD, move);
        var moves = new Fixture();
        var change = issued.stream().filter(o -> ((Observation.EconomicValue) o.value().orElseThrow()).series().equals(move.nativeSeries()))
                .findFirst().orElseThrow();
        moves.actual(change, moveKey, Stage.ANNOUNCED);
        moves.expect(expectation(FORECASTER, "expected-change", "first", null, PERIOD, "-0.10", Unit.PERCENTAGE_POINTS, 60, 64),
                new Target(moveKey, Stage.ANNOUNCED, Optional.empty()), Unit.PERCENTAGE_POINTS, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var asMatched = value(moves.at(moveKey, 120).initialSurprise());
        assertEquals(Unit.BASIS_POINTS, asMatched.difference().unit());
        assertDecimal("-15", asMatched.difference());

        var relabeled = new ReleaseSeries.Definition(rate.nativeSeries(), rate.field(), move.component(), move.concept(),
                rate.geography(), rate.population(), rate.currency(), Unit.PERCENTAGE_POINTS, rate.baseYear(), rate.adjustment(),
                rate.frequency(), rate.basis(), rate.methodology());
        var relabeledKey = new Key(key.event(), PERIOD, relabeled);
        var invalid = new Fixture();
        invalid.actual(issued.getFirst(), relabeledKey, Stage.ANNOUNCED);
        invalid.expect(expectation(FORECASTER, "relabeled-level", "first", null, PERIOD, "-0.10", Unit.PERCENTAGE_POINTS, 60, 64),
                new Target(relabeledKey, Stage.ANNOUNCED, Optional.empty()), Unit.PERCENTAGE_POINTS, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(Reason.INCOMPATIBLE, invalid.at(relabeledKey, 120).actual().reason());
        assertEquals(0, asMatched.expectation().matchedValue().compareTo(new BigDecimal("-10")));
    }

    @Test
    void originalPriorAndLaterPreviousRevisionRemainSeparateWithoutForecastSubstitution() {
        var f = new Fixture();
        var november = key("nov-release", PERIOD.minusMonths(1), CPI);
        var previous = f.actual(cpi(november, "first", Observation.Change.ORIGINAL, null, "5.50", 30), november, Stage.PROVISIONAL);
        var amended = f.actual(cpi(november, "second", Observation.Change.CORRECTION, "first", "5.45", 130), november, Stage.CONFIRMED);
        var current = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var query = new Prior(november, Optional.of(cut(50)), cut(95));
        var result = f.assess(CURRENT, 145, new EventModel.Forecast(1), Optional.empty(), Optional.of(query), Optional.empty());
        assertEquals(Case.B_ACTUAL_ONLY, result.outcome());
        assertEquals(Reason.MISSING, result.initialSurprise().reason());
        assertEquals(previous.claim().revision(), value(result.prior().original()).edition());
        assertEquals(previous.claim().revision(), value(result.prior().asKnown()).edition());
        assertEquals(amended.claim().revision(), value(result.prior().later()).edition());
        assertEquals(current.claim().revision(), value(result.prior().change()).actual());
        assertDecimal("-0.50", value(result.prior().change()));
        var tooLate = f.assess(CURRENT, 145, new EventModel.Forecast(1), Optional.empty(),
                Optional.of(new Prior(november, Optional.of(cut(50)), cut(140))), Optional.empty());
        assertEquals(Reason.UNPROVEN_TIME, tooLate.prior().change().reason());
    }

    @Test
    void revisionMagnitudeDoesNotReplaceInitialSurpriseAndUsesItsOwnExpectation() {
        var f = new Fixture();
        var first = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var revised = f.actual(cpi(CURRENT, "second", Observation.Change.CORRECTION, "first", "5.20", 150), CURRENT, Stage.CONFIRMED);
        f.expect(expectation(FORECASTER, "initial", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var earlier = f.at(CURRENT, 125);
        var withoutRevisionForecast = f.assess(CURRENT, 170, new EventModel.Forecast(1), Optional.of(cut(125)), Optional.empty(), Optional.empty());
        assertEquals(Case.B_ACTUAL_ONLY, withoutRevisionForecast.outcome());
        assertEquals(Reason.MISSING, withoutRevisionForecast.revisionSurprise().reason());
        assertEquals(first.claim().revision(), value(withoutRevisionForecast.original()).edition());
        assertEquals(revised.claim().revision(), value(withoutRevisionForecast.actual()).edition());
        assertDecimal("0.20", value(withoutRevisionForecast.revisionMagnitude()));
        assertDecimal("-0.50", value(withoutRevisionForecast.initialSurprise()).difference());
        assertEquals(value(earlier.initialSurprise()).difference().evidenceId(),
                value(withoutRevisionForecast.initialSurprise()).difference().evidenceId());

        f.expect(expectation(FORECASTER, "revision-specific", "first", null, PERIOD, "5.10", Unit.PERCENT_LEVEL, 130, 135),
                new Target(CURRENT, Stage.CONFIRMED, Optional.of(revised.claim().revision())), Unit.PERCENT_LEVEL,
                Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.assess(CURRENT, 170, new EventModel.Forecast(1), Optional.of(cut(125)), Optional.empty(), Optional.empty());
        assertEquals(Case.A_MATCHED, result.outcome());
        assertDecimal("0.10", value(result.revisionSurprise()).difference());
        assertDecimal("0.20", value(result.revisionMagnitude()));
        assertDecimal("-0.50", value(result.initialSurprise()).difference());
        assertEquals(Reason.MISSING, f.at(CURRENT, 170).initialSurprise().reason());
    }

    @Test
    void unresolvedActualConflictAndWithdrawalDisableNumericalAssessment() {
        var f = new Fixture();
        var first = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var second = new Observation(new Observation.Claim(ref(dataset("independent-issuer", "report", "fixture-copy").id(),
                "inconsistent", "first"), Observation.Change.ORIGINAL, Optional.empty(), "disputed"),
                Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue(CPI.nativeSeries(), PERIOD, new BigDecimal("5.5"), Observation.Unit.PERCENT)),
                first.temporal(), Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("conflicting-doc"),
                "fixture-copy", "fixture", Optional.empty())), first.quality(), first.coverage());
        f.actual(second, CURRENT, Stage.PROVISIONAL);
        assertEquals(Reason.CONFLICT, f.at(CURRENT, 125).actual().reason());
        f.facts.remove(second);
        f.definitions.remove(second.claim().revision());
        f.identities.remove(second.claim().revision());
        f.actuals.remove(second.claim().revision());
        var withdrawn = revised(first, "withdrawn", Observation.Change.WITHDRAWAL, first.claim().revision(), START.plusSeconds(135));
        f.actual(withdrawn, CURRENT, Stage.PROVISIONAL);
        assertEquals(Reason.WITHDRAWN, f.at(CURRENT, 155).actual().reason());
        assertEquals(Case.C_ACTUAL_UNAVAILABLE, f.at(CURRENT, 155).outcome());
    }

    @Test
    void authorizationExpiryAndForecastAgeWithholdExpectedValues() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var expected = f.expect(expectation(FORECASTER, "restricted", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        f.denied.add(expected.pointer().key().dataset());
        assertEquals(Reason.UNAUTHORIZED, f.at(CURRENT, 125).initialSurprise().reason());
        f.denied.clear();
        f.expired.add(expected.pointer().key().dataset());
        assertEquals(Reason.UNAUTHORIZED, f.at(CURRENT, 125).initialSurprise().reason());
        f.expired.clear();
        f.age = Duration.ofSeconds(15);
        assertEquals(Reason.STALE, f.at(CURRENT, 125).initialSurprise().reason());
    }

    @Test
    void lateEventIdentityAndNewHorizonPreserveTheSameEconomicSurprise() {
        var f = new Fixture();
        var first = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        f.identities.put(first.claim().revision(), new EventModel.IdentityProof(CURRENT.event(), "late-event-proof", stamp(START.plusSeconds(130))));
        f.facts.add(first);
        f.expect(expectation(FORECASTER, "stable", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var before = f.at(CURRENT, 125);
        var after = f.assess(CURRENT, 140, new EventModel.Forecast(5), Optional.empty(), Optional.empty(), Optional.empty());
        assertNotEquals(value(before.actual()).eventId(), value(after.actual()).eventId());
        assertEquals(value(before.actual()).edition(), value(after.actual()).edition());
        assertEquals(value(before.initialSurprise()).difference().evidenceId(), value(after.initialSurprise()).difference().evidenceId());
        assertNotEquals(before.id(), after.id());
        assertEquals(1, f.engine().evaluate(new Request(CURRENT, cut(140), new EventModel.Research(GmieProperties.ResearchWindow.ONE_TRADING_DAY),
                Optional.empty(), Optional.empty(), Optional.empty())).initialSurprise().value().stream().count());
    }

    @Test
    void standardizationHasNoQualifiedDenominatorAndCannotProvideNiftyDirection() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "scale", "first", null, PERIOD, "5.5", Unit.PERCENT_LEVEL, 60, 64),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        assertEquals(ScaleStatus.MISSING, f.at(CURRENT, 125).standardizedSurprise());
        for (var number : List.of(BigDecimal.ZERO, BigDecimal.ONE.negate(), BigDecimal.ONE)) {
            var use = f.assess(CURRENT, 125, new EventModel.Forecast(1), Optional.empty(), Optional.empty(),
                    Optional.of(new Scale(number, ScaleMethod.SURVEY_DISPERSION, "synthetic-only")));
            assertEquals(number.signum() > 0 ? ScaleStatus.UNQUALIFIED : ScaleStatus.INVALID, use.standardizedSurprise());
            assertEquals(EventModel.EmpiricalAssessment.UNAVAILABLE, use.impact());
            assertEquals(Sign.BELOW, value(use.initialSurprise()).difference().sign());
        }
    }

    @Test
    void reviewP101OriginalPublicationPrecedesDeclaredReleaseAndBlocksLaterExpectation() {
        var f = new Fixture();
        var release = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 90);
        f.actual(withQualifiedClock(release, Field.ACTUAL_RELEASE, 100, 104), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "after-original-publication", "first", null, PERIOD, "5.50",
                Unit.PERCENT_LEVEL, 94, 96), target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.at(CURRENT, 125);
        assertAll(() -> assertEquals(Case.B_ACTUAL_ONLY, result.outcome(), () -> reproduction(result.initialSurprise())),
                () -> assertEquals(Reason.AFTER_RELEASE, result.initialSurprise().reason()),
                () -> assertEquals(new BigDecimal("5.00"), value(result.actual()).value()));
    }

    @Test
    void reviewP101RevisedPublicationPrecedesDeclaredRevisionAndBlocksLaterExpectation() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        var correction = cpi(CURRENT, "second", Observation.Change.CORRECTION, "first", "5.20", 140);
        f.actual(withQualifiedClock(correction, Field.SOURCE_REVISION, 150, 154), CURRENT, Stage.CONFIRMED);
        f.expect(expectation(FORECASTER, "after-revised-publication", "first", null, PERIOD, "5.10",
                Unit.PERCENT_LEVEL, 144, 146), new Target(CURRENT, Stage.CONFIRMED, Optional.of(correction.claim().revision())),
                Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.assess(CURRENT, 170, new EventModel.Forecast(1), Optional.of(cut(125)), Optional.empty(), Optional.empty());
        assertAll(() -> assertEquals(Case.B_ACTUAL_ONLY, result.outcome(), () -> reproduction(result.revisionSurprise())),
                () -> assertEquals(Reason.AFTER_RELEASE, result.revisionSurprise().reason()),
                () -> assertDecimal("0.20", value(result.revisionMagnitude())));
    }

    @Test
    void reviewP102IdenticalRuralDeclarationsCannotOverrideCombinedNativeSeries() {
        var f = new Fixture();
        var rural = key("dec-release", PERIOD,
                altered(CPI, "headline-cpi-yoy", 2024, "rural", ReleaseSeries.Adjustment.UNADJUSTED));
        var combined = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        f.actual(combined, rural, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "incorrectly-rural", "first", null, PERIOD, "5.50",
                Unit.PERCENT_LEVEL, 60, 64), target(rural), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.at(rural, 125);
        assertAll(() -> assertEquals(Case.C_ACTUAL_UNAVAILABLE, result.outcome(), () -> reproduction(result.initialSurprise())),
                () -> assertEquals(Reason.INCOMPATIBLE, result.actual().reason()),
                () -> assertTrue(result.initialSurprise().value().isEmpty()));
    }

    @Test
    void earlierDeclaredReleaseIsConservativeAndEarlierExpectationsStillMatch() {
        var actual = withQualifiedClock(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100),
                Field.ACTUAL_RELEASE, 90, 104);
        var f = new Fixture();
        f.actual(actual, CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "between-witnesses", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 94, 96),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        f.expect(expectation(FORECASTER, "before-both", "first", null, PERIOD, "5.75", Unit.PERCENT_LEVEL, 80, 86),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.at(CURRENT, 125);
        assertEquals(Case.A_MATCHED, result.outcome());
        assertDecimal("-0.75", value(result.initialSurprise()).difference());
        assertEquals(START.plusSeconds(90), value(result.actual()).published().bounds().orElseThrow().earliest());
        assertTrue(result.expectationTiming().stream().anyMatch(timing -> timing.reason() == Reason.AFTER_RELEASE));
    }

    @Test
    void overlappingOrReversedActualWitnessesWithholdSurpriseButPreserveTheValue() {
        var original = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        var overlap = clock(original.temporal(), Field.SOURCE_PUBLICATION,
                Stamp.bounded(START.plusSeconds(97), START.plusSeconds(101), TemporalEvidence.Origin.SYNTHETIC, "publisher-window"));
        overlap = clock(overlap, Field.ACTUAL_RELEASE,
                Stamp.bounded(START.plusSeconds(99), START.plusSeconds(102), TemporalEvidence.Origin.SYNTHETIC, "release-window"));
        var reverse = clock(original.temporal(), Field.SOURCE_PUBLICATION, positioned(90, 14));
        reverse = clock(reverse, Field.ACTUAL_RELEASE, positioned(100, 12));
        for (var clocks : List.of(overlap, reverse)) {
            var f = new Fixture();
            f.actual(time(original, clocks), CURRENT, Stage.PROVISIONAL);
            f.expect(expectation(FORECASTER, "early", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84),
                    target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
            var result = f.at(CURRENT, 125);
            assertEquals(Case.B_ACTUAL_ONLY, result.outcome());
            assertEquals(new BigDecimal("5.00"), value(result.actual()).value());
            assertEquals(Reason.RELEASE_CLOCK_CONFLICT, result.initialSurprise().reason());
            assertTrue(value(result.actual()).releaseTiming().witness().isEmpty());
        }
    }

    @Test
    void tiedActualWitnessesRequireSharedAuthorityForExpectationOrdering() {
        var original = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        var publication = clock(original.temporal(), Field.SOURCE_PUBLICATION, positioned(100, 9));
        var forecast = expectation(FORECASTER, "tied", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 100, 100);
        var clocks = forecast.temporal();
        for (var field : List.of(Field.SOURCE_PUBLICATION, Field.FIRST_OBSERVED, Field.RECEIPT,
                Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION)) {
            clocks = clock(clocks, field, positioned(100, field == Field.SOURCE_PUBLICATION ? 1 : 3));
        }
        var unrelated = Stamp.exact(START.plusSeconds(100), TemporalEvidence.Origin.SYNTHETIC, "unrelated",
                Optional.of(new TemporalEvidence.Position("unrelated-release-sequence", 10)));
        for (var witness : List.of(positioned(100, 10), unrelated, stamp(START.plusSeconds(100)), positioned(100, 2))) {
            var f = new Fixture();
            f.actual(time(original, clock(publication, Field.ACTUAL_RELEASE, witness)), CURRENT, Stage.PROVISIONAL);
            f.expect(time(forecast, clocks), target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
            var result = f.at(CURRENT, 125);
            assertEquals(witness.equals(positioned(100, 10)) ? Case.A_MATCHED : Case.B_ACTUAL_ONLY,
                    result.outcome(), witness.toString());
        }
    }

    @Test
    void scheduleOccurrenceEffectiveTimeAndEmbargoDoNotProvePublicRelease() {
        var original = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        var stamps = new EnumMap<Field, Stamp>(original.temporal().clocks());
        stamps.remove(Field.SOURCE_PUBLICATION);
        stamps.put(Field.SCHEDULED, stamp(START.plusSeconds(90)));
        stamps.put(Field.OCCURRENCE, stamp(START.plusSeconds(95)));
        var effective = new TemporalEvidence.Window(START.plusSeconds(92), START.plusSeconds(160));
        var f = new Fixture();
        f.actual(time(original, new TemporalEvidence(stamps, Optional.empty(), Optional.of(effective))), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "early", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var result = f.at(CURRENT, 125);
        assertEquals(Case.B_ACTUAL_ONLY, result.outcome());
        assertEquals(Reason.UNPROVEN_TIME, result.initialSurprise().reason());
        var embargoOnly = new OfflineEconomicRelease.Publication(PUBLISHER.id(), PUBLISHER.definitionVersion(),
                "embargo", "embargo", PERIOD, Optional.of(START.plusSeconds(90)), Optional.of(START.plusSeconds(90)),
                Optional.empty(), Optional.of(START.plusSeconds(107)), Optional.of(START.plusSeconds(108)));
        assertEquals(TemporalEvidence.Precision.DATE_ONLY, embargoOnly.temporal().clocks().get(Field.SOURCE_PUBLICATION).precision());
        assertFalse(embargoOnly.temporal().clocks().containsKey(Field.ACTUAL_RELEASE));
    }

    @Test
    void correctionUsesItsOwnPublicationAndPreservesEarlierSnapshot() {
        var f = new Fixture();
        var first = f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100),
                CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "initial", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var originalAssessment = f.at(CURRENT, 125);
        var revision = withQualifiedClock(cpi(CURRENT, "revised", Observation.Change.CORRECTION, "first", "5.20", 140),
                Field.SOURCE_REVISION, 150, 154);
        revision = time(revision, clock(revision.temporal(), Field.ACTUAL_RELEASE, stamp(START.plusSeconds(100))));
        f.actual(revision, CURRENT, Stage.CONFIRMED);
        f.expect(expectation(FORECASTER, "revision", "first", null, PERIOD, "5.10", Unit.PERCENT_LEVEL, 130, 134),
                new Target(CURRENT, Stage.CONFIRMED, Optional.of(revision.claim().revision())), Unit.PERCENT_LEVEL,
                Acquisition.CONTEMPORANEOUS_FIXTURE);
        var engine = f.engine();
        var historical = new Request(CURRENT, cut(125), new EventModel.Forecast(1),
                Optional.empty(), Optional.empty(), Optional.empty());
        var before = engine.evaluate(historical);
        assertNotEquals(originalAssessment.id(), before.id());
        // A separate manifest gets a separate audit ID. All qualified historical output fields are identical.
        assertEquals(withAuditId(originalAssessment, before.id()), before);
        var result = engine.evaluate(new Request(CURRENT, cut(170), new EventModel.Forecast(1),
                Optional.of(cut(125)), Optional.empty(), Optional.empty()));
        assertEquals(first.claim().revision(), value(result.original()).edition());
        assertEquals(value(before.initialSurprise()).difference(), value(result.initialSurprise()).difference());
        assertEquals(START.plusSeconds(140), value(result.actual()).published().bounds().orElseThrow().earliest());
        assertDecimal("0.10", value(result.revisionSurprise()).difference());
        assertDecimal("0.20", value(result.revisionMagnitude()));
        assertEquals(before, engine.evaluate(historical));
    }

    @Test
    void correctionClockAloneCannotEstablishPublicRevisionArithmetic() {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "initial", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84),
                target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var revision = withQualifiedClock(cpi(CURRENT, "revised", Observation.Change.CORRECTION, "first", "5.20", 140),
                Field.SOURCE_REVISION, 150, 154);
        var clocks = new EnumMap<Field, Stamp>(revision.temporal().clocks());
        clocks.remove(Field.SOURCE_PUBLICATION);
        f.actual(time(revision, new TemporalEvidence(clocks, Optional.empty(), Optional.empty())), CURRENT, Stage.CONFIRMED);
        var result = f.engine().evaluate(new Request(CURRENT, cut(170), new EventModel.Forecast(1),
                Optional.of(cut(125)), Optional.empty(), Optional.empty()));
        assertEquals(new BigDecimal("5.20"), value(result.actual()).value());
        assertDecimal("-0.50", value(result.initialSurprise()).difference());
        assertEquals(Reason.UNPROVEN_TIME, result.revisionMagnitude().reason());
        assertEquals(Reason.UNPROVEN_TIME, result.revisionSurprise().reason());
    }

    @Test
    void supportedCpiPopulationsAndIndexLevelsStayDistinct() {
        for (var population : MospiCpiOfflineMapper.Population.values()) {
            var name = population.name().toLowerCase(java.util.Locale.ROOT);
            var series = new ReleaseSeries.Definition("cpi:general:all-india:" + population + ":2024:yoy",
                    EventTaxonomy.Field.INFLATION, CPI.component(), CPI.concept(), CPI.geography(), name, Optional.empty(),
                    Unit.PERCENT_LEVEL, CPI.baseYear(), CPI.adjustment(), CPI.frequency(), CPI.basis(), CPI.methodology());
            var target = key("dec-release", PERIOD, series);
            var f = new Fixture();
            f.actual(cpi(target, "first", Observation.Change.ORIGINAL, null, "5.00", 100, population, false),
                    target, Stage.PROVISIONAL);
            f.expect(expectation(FORECASTER, "forecast-" + name, "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84),
                    target(target), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
            assertDecimal("-0.50", value(f.at(target, 125).initialSurprise()).difference());
        }
        var series = new ReleaseSeries.Definition("cpi:general:all-india:COMBINED:2024:index", EventTaxonomy.Field.CPI_INDEX,
                "index-level", "headline-cpi-index", CPI.geography(), CPI.population(), Optional.empty(), Unit.INDEX_POINTS,
                CPI.baseYear(), CPI.adjustment(), CPI.frequency(), CPI.basis(), CPI.methodology());
        var key = key("dec-release", PERIOD, series);
        var f = new Fixture();
        f.actual(cpi(key, "first", Observation.Change.ORIGINAL, null, "107.10", 100, MospiCpiOfflineMapper.Population.COMBINED, true),
                key, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "index-forecast", "first", null, PERIOD, "106.60", Unit.INDEX_POINTS, 80, 84),
                target(key), Unit.INDEX_POINTS, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var difference = value(f.at(key, 125).initialSurprise()).difference();
        assertDecimal("0.50", difference);
        assertEquals(Unit.INDEX_POINTS, difference.unit());
    }

    @Test
    void matchingMetadataCannotRelabelKnownNativeCpiEvidence() {
        var variants = List.of(
                altered(CPI, "core-cpi-yoy", 2024, "combined", CPI.adjustment()),
                altered(CPI, CPI.concept(), 2012, "combined", CPI.adjustment()),
                altered(CPI, CPI.concept(), 2024, "combined", ReleaseSeries.Adjustment.SEASONALLY_ADJUSTED),
                new ReleaseSeries.Definition(CPI.nativeSeries(), CPI.field(), CPI.component(), CPI.concept(), "region",
                        CPI.population(), CPI.currency(), CPI.unit(), CPI.baseYear(), CPI.adjustment(), CPI.frequency(), CPI.basis(), CPI.methodology()),
                new ReleaseSeries.Definition(CPI.nativeSeries(), CPI.field(), CPI.component(), CPI.concept(), CPI.geography(),
                        CPI.population(), CPI.currency(), CPI.unit(), CPI.baseYear(), CPI.adjustment(), ReleaseSeries.Frequency.QUARTERLY,
                        CPI.basis(), CPI.methodology()),
                new ReleaseSeries.Definition(CPI.nativeSeries(), CPI.field(), CPI.component(), CPI.concept(), CPI.geography(),
                        CPI.population(), CPI.currency(), CPI.unit(), CPI.baseYear(), CPI.adjustment(), CPI.frequency(),
                        "linked-back-series", CPI.methodology()),
                new ReleaseSeries.Definition(CPI.nativeSeries(), CPI.field(), CPI.component(), "headline-cpi-index", CPI.geography(),
                        CPI.population(), CPI.currency(), Unit.PERCENTAGE_POINTS, CPI.baseYear(), CPI.adjustment(), CPI.frequency(),
                        CPI.basis(), CPI.methodology()));
        var actual = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        var keys = new ArrayList<>(variants.stream().map(series -> key("dec-release", PERIOD, series)).toList());
        keys.add(key("dec-release", PERIOD.minusMonths(1), CPI));
        for (var mismatched : keys) {
            var f = new Fixture();
            f.actual(actual, mismatched, Stage.PROVISIONAL);
            f.expect(expectation(FORECASTER, "wrong-forecast", "first", null, mismatched.period(), "5.50",
                    mismatched.series().unit(), 80, 84), target(mismatched), mismatched.series().unit(),
                    Acquisition.CONTEMPORANEOUS_FIXTURE);
            var result = f.at(mismatched, 125);
            assertEquals(Case.C_ACTUAL_UNAVAILABLE, result.outcome(), mismatched.series().toString());
            assertTrue(result.initialSurprise().value().isEmpty());
        }
    }

    @Test
    void nativeSeriesNeedsRecognizedSchemaAndQualifiedReleaseStage() {
        var actual = cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100);
        var provenance = actual.provenance().orElseThrow();
        var genericSchema = new Observation(actual.claim(), actual.category(), actual.role(), actual.value(), actual.temporal(),
                Optional.of(new Observation.Provenance(provenance.route(), provenance.documentReference(), "unqualified-cpi-schema",
                        provenance.qualificationEvidence(), provenance.transformVersion())), actual.quality(), actual.coverage());
        var noNativeContract = new Fixture();
        noNativeContract.actual(genericSchema, CURRENT, Stage.PROVISIONAL);
        assertEquals(Reason.INCOMPATIBLE, noNativeContract.at(CURRENT, 125).actual().reason());
        var falseFinal = new Fixture();
        falseFinal.actual(actual, CURRENT, Stage.CONFIRMED);
        assertEquals(Reason.INCOMPATIBLE, falseFinal.at(CURRENT, 125).actual().reason());
    }

    private static Assessment withAuditId(Assessment result, String id) {
        return new Assessment(id, result.policy(), result.seriesContract(), result.cut(), result.horizon(), result.outcome(),
                result.actual(), result.original(), result.schedules(), result.initialSurprise(), result.revisionPredecessor(),
                result.revisionMagnitude(), result.revisionSurprise(), result.prior(), result.expectationTiming(), result.standardizedSurprise());
    }

    @Test
    void contextManifestCarriesOriginalSurpriseBoundaryAndWithholdsIncompatibleNativeSeries() {
        var root = withQualifiedClock(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 90),
                Field.ACTUAL_RELEASE, 100, 104);
        var context = new com.zerored.gmie.context.ContextModel.Policy("fixture-context", "domestic", List.of(), List.of(), Map.of());
        var expected = expectation(FORECASTER, "verified-early", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84);
        var f = new Fixture();
        f.actual(root, CURRENT, Stage.PROVISIONAL);
        f.expect(expected, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var input = new Request(CURRENT, cut(125), new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        var result = new com.zerored.gmie.context.MarketContextEngine(SETTINGS, context, List.of(), Optional.of(f.engine()))
                .evaluate(new com.zerored.gmie.context.ContextModel.Request("first", input.cut(), input.horizon(), Optional.of(input))).manifest();
        var qualified = value(result.surprise().orElseThrow().initialSurprise());
        assertEquals(START.plusSeconds(90), qualified.expectation().preReleaseCut().decisionAt());
        assertEquals(f.engine().evaluate(input), result.surprise().orElseThrow());
        assertDecimal("-0.50", qualified.difference());
        var manifestSource = new com.zerored.gmie.context.MarketContextEngine(SETTINGS, context, List.of(), Optional.of(f.engine()));
        var historical = new com.zerored.gmie.research.HistoricalReconstruction(SETTINGS,
                new com.zerored.gmie.research.HistoricalReconstruction.Policy("history-surprise", 4, List.of(), Optional.of(CURRENT), Optional.empty()),
                new EventEngine(SETTINGS, new EventModel.Policy("no-historical-events", 2, Map.of(), Map.of(), Set.of(), Set.of(), List.of(), List.of()),
                        List.of()), manifestSource, Optional.empty());
        var surprise = historical.reconstruct(HistoricalReconstructionTest.request(125)).surprises().getFirst();
        assertEquals(0, new BigDecimal("-0.50").compareTo(surprise.value().value()));
        assertEquals(qualified.expectation().preReleaseCut(), surprise.expectationCut());
        assertEquals(root.claim().revision().revisionId().key(), surprise.actual().revision());
        assertEquals(expected.claim().revision().revisionId().key(), surprise.expected().revision());
        assertTrue(historical.reconstruct(HistoricalReconstructionTest.request(100)).surprises().isEmpty());

        var wrong = key("dec-release", PERIOD, altered(CPI, CPI.concept(), 2024, "rural", CPI.adjustment()));
        var incompatible = new Fixture();
        incompatible.actual(root, wrong, Stage.PROVISIONAL);
        incompatible.expect(expected, target(wrong), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var badInput = new Request(wrong, cut(125), new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        var badResult = new com.zerored.gmie.context.MarketContextEngine(SETTINGS, context, List.of(), Optional.of(incompatible.engine()))
                .evaluate(new com.zerored.gmie.context.ContextModel.Request("other", badInput.cut(), badInput.horizon(), Optional.of(badInput)))
                .manifest().surprise().orElseThrow();
        assertEquals(Reason.INCOMPATIBLE, badResult.actual().reason());
        assertTrue(badResult.initialSurprise().value().isEmpty());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void reviewSurpriseContextCannotMixDistinctQualifiedAssertions(boolean replaceActual) {
        var producer = new Fixture();
        var alternative = new Fixture();
        var actual = producer.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 90), CURRENT, Stage.PROVISIONAL);
        var forecast = expectation(FORECASTER, "verified-early", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, 80, 84);
        var declared = producer.expect(forecast, target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var actualKey = pointer(actual).key();
        var expectedKey = declared.pointer().key();
        alternative.actual(replaceActual ? cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.70", 90) : actual,
                CURRENT, Stage.PROVISIONAL);
        alternative.expect(replaceActual ? forecast : expectation(FORECASTER, "verified-early", "first", null, PERIOD, "4.80",
                Unit.PERCENT_LEVEL, 80, 84), target(CURRENT), Unit.PERCENT_LEVEL, Acquisition.CONTEMPORANEOUS_FIXTURE);
        var evaluation = producer.at(CURRENT, 125);
        var original = value(evaluation.initialSurprise());
        var replacedPointer = replaceActual ? pointer(actual) : declared.pointer();
        var reread = alternative.source(replacedPointer.key()).readAt(replacedPointer, replaceActual ? cut(125) : original.expectation().preReleaseCut());
        assertEquals(EventEvidence.Status.AVAILABLE, reread.status());
        assertNotEquals(replaceActual ? original.actual().assertion() : original.expectation().assertion(),
                reread.lineage().getLast().assertionFingerprint());
        var context = new com.zerored.gmie.context.ContextModel.Policy("fixture-context", "domestic", List.of(), List.of(), Map.of());
        var market = new com.zerored.gmie.context.MarketContextEngine(SETTINGS, context, List.of(), Optional.of(producer.engine()));
        var fixture = new com.zerored.gmie.consumer.ConsumerFixture.Context(market, Map.of(), Optional.of(CURRENT));
        var category = com.zerored.gmie.consumer.ConsumerContract.Category.SURPRISE;
        var sources = Map.of(PUBLISHER.id(), com.zerored.gmie.consumer.ConsumerPolicy.Binding.forDataset(PUBLISHER),
                FORECASTER.id(), com.zerored.gmie.consumer.ConsumerPolicy.Binding.forDataset(FORECASTER));
        var request = ConstituentConsumerTest.request(125, null, NewsEngineTest.A_TARGET, category);
        var authority = new NewsEngineTest.Fixture();
        var exchange = ConstituentConsumerTest.exchange(authority, List.of(), Set.of(), List.of(), ignored -> true, sources,
                List.of(alternative.source(actualKey), alternative.source(expectedKey)), Optional.of(fixture), List.of());
        var result = exchange.retrieve(request).context().getFirst();
        assertEquals(com.zerored.gmie.consumer.ConsumerContract.ContextState.UNAVAILABLE, result.state());
        assertTrue(result.evidence().isEmpty());
        var matching = ConstituentConsumerTest.exchange(authority, List.of(), Set.of(), List.of(), ignored -> true, sources,
                List.of(producer.source(actualKey), producer.source(expectedKey)), Optional.of(fixture), List.of());
        assertEquals(com.zerored.gmie.consumer.ConsumerContract.ContextState.QUALIFIED, matching.retrieve(request).context().getFirst().state());
    }

    private static Observation withQualifiedClock(Observation fact, Field clockField, int timestamp, int available) {
        var temporal = clock(fact.temporal(), clockField, stamp(START.plusSeconds(timestamp)));
        for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY)) {
            temporal = clock(temporal, field, stamp(START.plusSeconds(available)));
        }
        return time(fact, temporal);
    }

    private static String reproduction(Result<Surprise> result) {
        return result.reason() + " " + result.value().map(surprise ->
                surprise.difference().value() + " " + surprise.difference().unit()).orElse("no difference");
    }

    private static Assessment singleExpectation(int published, int available, Acquisition acquisition) {
        var f = new Fixture();
        f.actual(cpi(CURRENT, "first", Observation.Change.ORIGINAL, null, "5.00", 100), CURRENT, Stage.PROVISIONAL);
        f.expect(expectation(FORECASTER, "timed-expectation", "first", null, PERIOD, "5.50", Unit.PERCENT_LEVEL, published, available),
                target(CURRENT), Unit.PERCENT_LEVEL, acquisition);
        return f.at(CURRENT, 130);
    }

    private static Dataset dataset(String authority, String name, String schema) {
        return new Dataset(new DatasetId(new ProviderId(Family.SYNTHETIC, authority), "event-memory-" + name), Route.IN_MEMORY,
                CAPABILITIES, Set.of(Category.values()), Qualification.QUALIFIED, schema, AGREEMENT);
    }

    private static Key key(String release, LocalDate period, ReleaseSeries.Definition series) {
        return new Key(new EventModel.Coordinates("invented-statistics", "IN", "headline-inflation", EventTaxonomy.Kind.CPI_RELEASE,
                release, "headline", Optional.of(period)), period, series);
    }

    private static ReleaseSeries.Definition altered(ReleaseSeries.Definition base, String concept, int baseYear, String population,
            ReleaseSeries.Adjustment adjustment) {
        return new ReleaseSeries.Definition(base.nativeSeries(), base.field(), base.component(), concept, base.geography(), population,
                base.currency(), base.unit(), Optional.of(baseYear), adjustment, base.frequency(), base.basis(), base.methodology());
    }

    private static Target target(Key key) { return new Target(key, Stage.PROVISIONAL, Optional.empty()); }

    private static Stamp positioned(int seconds, long offset) {
        return Stamp.exact(START.plusSeconds(seconds), TemporalEvidence.Origin.SYNTHETIC, "invented-order",
                Optional.of(new TemporalEvidence.Position("explicit-coordination", offset)));
    }

    private static Observation expectation(Dataset dataset, String id, String edition, Observation previous,
            LocalDate period, String amount, Unit nativeUnit, int published, int acquired) {
        var ref = ref(dataset.id(), id, edition);
        var claim = new Observation.Claim(ref, previous == null ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION,
                Optional.ofNullable(previous).map(value -> value.claim().revision()), "invented-expectation");
        var received = stamp(START.plusSeconds(acquired));
        var publication = stamp(START.plusSeconds(published));
        var stamps = new EnumMap<Field, Stamp>(Field.class);
        stamps.put(Field.SOURCE_PUBLICATION, publication);
        if (previous != null) stamps.put(Field.SOURCE_REVISION, publication);
        for (var field : List.of(Field.FIRST_OBSERVED, Field.FIRST_KNOWN, Field.RECEIPT, Field.QUALIFICATION, Field.AVAILABILITY)) {
            stamps.put(field, received);
        }
        return new Observation(claim, Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue("survey-value", period, new BigDecimal(amount), nativeUnit.observationUnit())),
                new TemporalEvidence(stamps, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of(id + "-" + edition), dataset.definitionVersion(),
                        "invented", Optional.empty())), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }

    private static OfflineEconomicRelease.Publication publication(Dataset dataset, String id, int at) {
        var published = START.plusSeconds(at);
        return new OfflineEconomicRelease.Publication(dataset.id(), dataset.definitionVersion(), id, id, PERIOD,
                Optional.empty(), Optional.empty(), Optional.of(stamp(published)), Optional.of(published.plusSeconds(2)),
                Optional.of(published.plusSeconds(4)));
    }

    private static OfflineEconomicRelease.DecimalField decimal(String amount, Observation.Unit unit) {
        return new OfflineEconomicRelease.DecimalField(amount, unit);
    }

    private static Observation cpi(Key release, String edition, Observation.Change change, String predecessor, String amount, int at) {
        return cpi(release, edition, change, predecessor, amount, at, MospiCpiOfflineMapper.Population.COMBINED, false);
    }

    private static Observation cpi(Key release, String edition, Observation.Change change, String predecessor,
            String amount, int at, MospiCpiOfflineMapper.Population population, boolean index) {
        var status = change == Observation.Change.ORIGINAL ? MospiCpiOfflineMapper.Stage.PROVISIONAL : MospiCpiOfflineMapper.Stage.FINAL;
        var fields = new MospiCpiOfflineMapper.ExtractedRow(YearMonth.from(release.period()), population,
                2024, status, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED,
                new OfflineEconomicRelease.Edition(edition, change, Optional.ofNullable(predecessor)),
                index ? Optional.of(decimal(amount, Observation.Unit.INDEX_POINTS)) : Optional.empty(),
                index ? Optional.empty() : Optional.of(decimal(amount, Observation.Unit.PERCENT)));
        return new MospiCpiOfflineMapper(PUBLISHER, Set.of(2024)).map(new MospiCpiOfflineMapper.ExtractedRelease(
                publication(PUBLISHER, release.event().release() + "-" + edition, at), fields, Optional.empty())).observations().getFirst();
    }

    private static Pointer pointer(Observation observation) {
        return new Pointer(observation.claim().revision(), observation.category(), Optional.empty());
    }

    private static <T> T value(Result<T> result) {
        assertEquals(Reason.AVAILABLE, result.reason());
        return result.value().orElseThrow();
    }

    private static void assertDecimal(String expected, Difference result) {
        assertEquals(0, new BigDecimal(expected).compareTo(result.value()), () -> expected + " versus " + result.value());
    }

    private static final class Fixture {
        final List<Observation> facts = new ArrayList<>();
        final Map<Observation.RevisionRef, Key> actuals = new HashMap<>();
        final Map<Observation.RevisionRef, EventModel.Definition> definitions = new HashMap<>();
        final Map<Observation.RevisionRef, EventModel.IdentityProof> identities = new HashMap<>();
        final Set<EventModel.Authority> authorities = new HashSet<>();
        final List<Expectation> expectations = new ArrayList<>();
        final Set<DatasetId> denied = new HashSet<>();
        final Set<DatasetId> expired = new HashSet<>();
        Duration age = Duration.ofMinutes(5);

        Observation actual(Observation observation, Key key, Stage stage) {
            var definition = key.series();
            var measurement = new EventModel.Measurement(definition.nativeSeries(), Optional.of(key.period()), definition.geography(),
                    definition.basis(), definition.baseYear(), definition.unit().observationUnit());
            actuals.put(observation.claim().revision(), key);
            event(observation, key, new EventModel.Definition(key.event(), definition.field(), definition.component(), stage,
                    Optional.of(measurement), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of()));
            return observation;
        }

        void schedule(Key key, int available, int scheduled) {
            var dataset = dataset("invented-calendar", "calendar", "fixture-calendar");
            var observation = new Observation(new Observation.Claim(ref(dataset.id(), "release-calendar", "first"),
                    Observation.Change.ORIGINAL, Optional.empty(), "fixture"), Category.SCHEDULE, Observation.Role.SCHEDULED_EVENT,
                    Optional.of(new Observation.ScheduleReference("calendar-release")),
                    clock(clocks(START.plusSeconds(available)), Field.SCHEDULED, stamp(START.plusSeconds(scheduled))),
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("calendar"), dataset.definitionVersion(),
                            "invented", Optional.empty())), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            event(observation, key, new EventModel.Definition(key.event(), EventTaxonomy.Field.CALENDAR, "release-date", Stage.SCHEDULED,
                    Optional.empty(), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of()));
        }

        void event(Observation observation, Key key, EventModel.Definition definition) {
            var ref = observation.claim().revision();
            facts.add(observation);
            definitions.put(ref, definition);
            identities.put(ref, new EventModel.IdentityProof(key.event(), "fixture-match", stamp(START)));
            authorities.add(new EventModel.Authority(ref.scope().dataset(), key.event().issuer(), key.event().jurisdiction(), key.event().kind(),
                    definition.field(), definition.measurement().map(EventModel.Measurement::series)));
        }

        Expectation expect(Observation value, Target target, Unit nativeUnit, Acquisition acquisition) {
            facts.add(value);
            var declaration = new Expectation(pointer(value), target, "survey-value", nativeUnit, ExpectationKind.SURVEY_MEDIAN,
                    "invented-published-median", Optional.of(new TemporalEvidence.Window(START.minusSeconds(60), START.plusSeconds(30))), acquisition);
            expectations.add(declaration);
            return declaration;
        }

        EventEvidence source(EventEvidence.Key key) {
            var observations = facts.stream().filter(fact -> fact.claim().revision().scope().dataset().equals(key.dataset())).toList();
            var schema = observations.getFirst().provenance().orElseThrow().schemaVersion();
            var dataset = new Dataset(key.dataset(), Route.IN_MEMORY, CAPABILITIES, Set.of(Category.values()), Qualification.QUALIFIED, schema, AGREEMENT);
            var grants = new ArrayList<Entitlement.Grant>();
            for (var operation : List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE)) {
                if (operation == Operation.DERIVE && denied.contains(dataset.id())) continue;
                var grant = grant(scope(dataset.id(), key.category(), operation));
                grants.add(operation == Operation.DERIVE && expired.contains(dataset.id())
                        ? new Entitlement.Grant(grant.id(), grant.revision(), grant.scope(), grant.effect(), grant.knownAt(),
                                grant.effectiveFrom(), START.plusSeconds(50), grant.evidence(), grant.conditions()) : grant);
            }
            return new EventEvidence.Memory(dataset, key.category(), new Entitlement(CLOCK, Set.of(TRUSTED), grants), policies(), observations);
        }

        SurpriseEngine engine() {
            var inputs = facts.stream().filter(f -> definitions.containsKey(f.claim().revision())).map(SurpriseEngineTest::pointer).toList();
            var eventSources = inputs.stream().map(Pointer::key).distinct().map(this::source).toList();
            var sourceInputs = expectations.stream().map(Expectation::pointer).map(Pointer::key).distinct().map(this::source).toList();
            var events = new EventEngine(SETTINGS, new EventModel.Policy("fixture-event-policy", 128, definitions, identities,
                    authorities, Set.of(), List.of(), List.of()), eventSources);
            return new SurpriseEngine(events, new Policy("fixture-release-policy", inputs, actuals, expectations, Duration.ofSeconds(5), age),
                    sourceInputs);
        }

        Assessment at(Key key, int at) {
            return assess(key, at, new EventModel.Forecast(1), Optional.empty(), Optional.empty(), Optional.empty());
        }

        Assessment assess(Key key, int at, EventModel.Horizon horizon, Optional<TemporalEvidence.Cut> original,
                Optional<Prior> prior, Optional<Scale> scale) {
            return engine().evaluate(new Request(key, cut(at), horizon, original, prior, scale));
        }
    }
}

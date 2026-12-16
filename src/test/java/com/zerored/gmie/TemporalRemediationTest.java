package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.policy.Entitlement.Request;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class TemporalRemediationTest {
    private static final Duration MAX_WIDTH = Duration.ofSeconds(1);

    @ParameterizedTest
    @EnumSource(Field.class)
    void everyFieldHasAnExplicitFutureCutoffPolicy(Field field) {
        var evidence = clock(clocks(START), field, stamp(START.plusSeconds(40)));
        var decision = evidence.at(cut(10), MAX_WIDTH);

        if (field == Field.SCHEDULED) {
            assertTrue(decision.eligible(), () -> "Future schedule is known context: " + decision);
        } else {
            assertEquals(Reason.FUTURE, decision.reason());
            assertEquals(Optional.of(field), decision.field());
        }
    }

    @Test
    void reportedDateOnlyOrUnboundedSourceUpdateCannotUseAnOlderReceipt() {
        var dateOnly = Stamp.date(LocalDate.of(2025, 1, 3), Optional.empty(), Origin.SYNTHETIC, "fixture-date");
        var unknown = Stamp.unknown("fixture-unknown-source-update");
        var estimated = Stamp.bounded(START.minusSeconds(5), START.minusSeconds(4),
                Origin.ESTIMATED, "fixture-estimate");
        for (var sourceUpdate : List.of(dateOnly, unknown, estimated)) {
            var evidence = clock(clocks(START), Field.SOURCE_UPDATE, sourceUpdate);
            var expected = sourceUpdate == dateOnly ? Reason.INSUFFICIENT_PRECISION : Reason.UNKNOWN_AVAILABILITY;
            assertEquals(new Decision(expected, Optional.of(Field.SOURCE_UPDATE)), evidence.at(cut(10), MAX_WIDTH));
        }

        var crossesCut = Stamp.bounded(START.minusSeconds(3), START.plusSeconds(11),
                Origin.SYNTHETIC, "fixture-source-update-range");
        var bounded = clock(clocks(START), Field.SOURCE_UPDATE, crossesCut);
        assertEquals(new Decision(Reason.FUTURE, Optional.of(Field.SOURCE_UPDATE)), bounded.at(cut(10), MAX_WIDTH));
        var enclosed = Stamp.bounded(START.minusSeconds(5), START.minusSeconds(4),
                Origin.SYNTHETIC, "fixture-source-update-range");
        assertTrue(clock(clocks(START), Field.SOURCE_UPDATE, enclosed).at(cut(10), MAX_WIDTH).eligible());
    }

    @Test
    void sourceUpdateAfterObservationIsContradictoryEvenWhenBothPrecedeCut() {
        var evidence = clock(clocks(START), Field.SOURCE_UPDATE, stamp(START.plusSeconds(1)));
        assertEquals(Reason.INVALID_CLOCK_ORDER, evidence.at(cut(10), MAX_WIDTH).reason());
    }

    @Test
    void scheduleOnlyEnvelopeRemainsContextEvenAfterScheduledTimeHasPassed() {
        var schedule = clock(clocks(START), Field.SCHEDULED, stamp(START.plusSeconds(30)));
        var scheduleWindow = new TemporalEvidence(schedule.clocks(), Optional.empty(),
                Optional.of(new Window(START.plusSeconds(30), START.plusSeconds(60))));
        var observation = new Observation(new Observation.Claim(ref(DATASET, "fixture-schedule", "first"),
                Observation.Change.ORIGINAL, Optional.empty(), "schedule"), Category.SCHEDULE,
                Observation.Role.SCHEDULED_EVENT, Optional.of(new Observation.ScheduleReference("fixture-release")),
                scheduleWindow, provenance(), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        var rights = privileges(DATASET, Category.SCHEDULE);
        var revision = qualify(observation, rights);
        var request = Request.withoutRetention(scope(DATASET, Category.SCHEDULE, Operation.RESEARCH));
        var evaluator = new Eligibility(rights, policies());

        assertTrue(evaluator.evaluate(revision, dataset(DATASET), cut(10), request, List.of()).eligible());
        assertTrue(evaluator.evaluate(revision, dataset(DATASET), cut(45), request, List.of()).eligible());
        var effective = new Cut(cut(45).decisionAt(), cut(45).validAt(), Mode.SYNTHETIC,
                Use.EFFECTIVE_STATE, Optional.empty());
        assertEquals(Eligibility.Reason.SCHEDULE_ONLY,
                evaluator.evaluate(revision, dataset(DATASET), effective, request, List.of()).reason());
        assertFalse(scheduleWindow.clocks().containsKey(Field.ACTUAL_RELEASE));
    }

    @Test
    void futureCorrectionLeavesOriginalEligibleUntilLaterAssertionIsAvailable() {
        var original = economic(START);
        var changed = revised(original, "later", Observation.Change.CORRECTION,
                original.claim().revision(), START.plusSeconds(30));
        // SOURCE_UPDATE is earlier than first observation of this revision, but later than the first decision cut.
        var correction = time(changed, clock(changed.temporal(), Field.SOURCE_UPDATE, stamp(START.plusSeconds(26))));
        var rights = privileges(DATASET, Category.ECONOMIC);
        var oldVersion = qualify(original, rights);
        var newVersion = qualify(correction, rights);
        var evaluator = new Eligibility(rights, policies());
        var request = Request.withoutRetention(scope(DATASET, Category.ECONOMIC, Operation.RESEARCH));

        assertTrue(evaluator.evaluate(oldVersion, dataset(DATASET), cut(10), request, List.of(newVersion)).eligible());
        var latestCut = cut(35);
        var earlierDecision = evaluator.evaluate(oldVersion, dataset(DATASET), latestCut, request, List.of(newVersion));
        assertEquals(Optional.of(RevisionRules.Status.SUPERSEDED), earlierDecision.revision());
        assertTrue(evaluator.evaluate(newVersion, dataset(DATASET), latestCut, request, List.of(oldVersion)).eligible());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("causalCases")
    void causalPositionAndWallClockMustBothSupportTheCut(String scenario, int secondsFromCut,
            Optional<Position> evidencePosition, Optional<Position> cutoffPosition, Reason expected) {
        var cutoff = new Cut(START.plusSeconds(1), START.plusSeconds(1), Mode.SYNTHETIC,
                Use.KNOWN_CONTEXT, cutoffPosition);
        var available = Stamp.exact(cutoff.decisionAt().plusSeconds(secondsFromCut), Origin.SYNTHETIC,
                "fixture-availability", evidencePosition);
        var evidence = clock(clocks(START), Field.AVAILABILITY, available);
        var direct = TemporalEvidence.check(Field.AVAILABILITY, available, cutoff, Duration.ZERO);
        var view = evidence.at(cutoff, Duration.ZERO);

        assertEquals(expected, direct.reason(), scenario);
        assertEquals(expected, view.reason(), scenario);
        assertEquals(expected == Reason.ELIGIBLE ? Optional.empty() : Optional.of(Field.AVAILABILITY), view.field());
    }

    @Test
    void comparablePositionsMustAlsoSupportTheOrderBetweenClockWitnesses() {
        var evidence = clock(clocks(START), Field.FIRST_OBSERVED,
                Stamp.exact(START.minusSeconds(3), Origin.SYNTHETIC, "fixture-observed", position("fixture-a", 11)));
        var contradicted = clock(evidence, Field.RECEIPT,
                Stamp.exact(START.minusSeconds(2), Origin.SYNTHETIC, "fixture-receipt", position("fixture-a", 10)));
        var unrelated = clock(evidence, Field.RECEIPT,
                Stamp.exact(START.minusSeconds(2), Origin.SYNTHETIC, "fixture-receipt", position("fixture-b", 10)));

        assertEquals(Reason.INVALID_CLOCK_ORDER, contradicted.at(cut(10), MAX_WIDTH).reason());
        assertTrue(unrelated.at(cut(10), MAX_WIDTH).eligible());
    }

    @Test
    void sparseResearchClocksCannotHideContradictionsBehindMissingIntermediateWitnesses() {
        var clocks = java.util.Map.of(
                Field.AVAILABILITY, Stamp.exact(START.minusSeconds(5), Origin.RECONSTRUCTED, "fixture-bound"),
                Field.SOURCE_UPDATE, Stamp.exact(START.minusSeconds(1), Origin.RECONSTRUCTED, "fixture-update"),
                Field.RECEIPT, Stamp.exact(START.minusSeconds(2), Origin.RECONSTRUCTED, "fixture-receipt"));
        var evidence = new TemporalEvidence(clocks, Optional.empty(), Optional.empty());
        var cutoff = new Cut(cut(10).decisionAt(), cut(10).validAt(), Mode.HISTORICAL_RESEARCH,
                Use.KNOWN_CONTEXT, Optional.empty());

        assertEquals(Reason.INVALID_CLOCK_ORDER, evidence.at(cutoff, MAX_WIDTH).reason());
        var repaired = clock(evidence, Field.RECEIPT, Stamp.exact(START, Origin.RECONSTRUCTED, "fixture-receipt"));
        assertTrue(repaired.at(cutoff, MAX_WIDTH).eligible());
    }

    private static Stream<Arguments> causalCases() {
        var earlier = position("fixture-a", 9);
        var equal = position("fixture-a", 10);
        var later = position("fixture-a", 11);
        var unrelated = position("fixture-b", 99);
        return Stream.of(
                Arguments.of("earlier clock, earlier offset", -1, earlier, equal, Reason.ELIGIBLE),
                Arguments.of("earlier clock, equal offset", -1, equal, equal, Reason.ORDER_NOT_BEFORE),
                Arguments.of("earlier clock, later offset", -1, later, equal, Reason.ORDER_NOT_BEFORE),
                Arguments.of("equal clock, earlier offset", 0, earlier, equal, Reason.ELIGIBLE),
                Arguments.of("equal clock, equal offset", 0, equal, equal, Reason.ORDER_UNPROVEN),
                Arguments.of("equal clock, later offset", 0, later, equal, Reason.ORDER_UNPROVEN),
                Arguments.of("future clock, earlier offset", 1, earlier, equal, Reason.FUTURE),
                Arguments.of("earlier clock, evidence position missing", -1, Optional.empty(), equal, Reason.ELIGIBLE),
                Arguments.of("equal clock, evidence position missing", 0, Optional.empty(), equal, Reason.ORDER_UNPROVEN),
                Arguments.of("earlier clock, cutoff position missing", -1, later, Optional.empty(), Reason.ELIGIBLE),
                Arguments.of("equal clock, cutoff position missing", 0, earlier, Optional.empty(), Reason.ORDER_UNPROVEN),
                Arguments.of("earlier clock, unrelated stream", -1, unrelated, equal, Reason.ELIGIBLE),
                Arguments.of("equal clock, unrelated stream", 0, unrelated, equal, Reason.ORDER_UNPROVEN));
    }

    private static Optional<Position> position(String stream, long offset) {
        return Optional.of(new Position(stream, offset));
    }
}

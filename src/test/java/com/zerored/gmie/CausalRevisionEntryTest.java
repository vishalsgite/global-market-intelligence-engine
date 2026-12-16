package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.policy.Entitlement.Request;
import com.zerored.gmie.source.SourceCatalog.Category;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CausalRevisionEntryTest {
    @Test
    void laterComparableCorrectionDoesNotWithholdEligibleOriginal() {
        var original = economic(START);
        var cutoff = orderedCut(10, Optional.of(new Position("fixture-revision-stream", 10)));
        var correction = successor(original, Observation.Change.CORRECTION, START.plusSeconds(2),
                Optional.of(new Position("fixture-revision-stream", 11)));
        assertEquals(Reason.ORDER_NOT_BEFORE, correction.temporal().at(cutoff, Duration.ZERO).reason());
        var decision = decide(original, correction, cutoff);

        assertTrue(decision.eligible(), () -> "4.1D entry reproduction: original returned " + decision.reason()
                + " with " + decision.temporal());
    }

    @Test
    void comparesOnlyAuthoritativePositionsAtAndBeforeCutoff() {
        var original = economic(START);
        var position = new Position("fixture-revision-stream", 10);
        var cut = orderedCut(10, Optional.of(position));
        for (var change : List.of(Observation.Change.CORRECTION, Observation.Change.WITHDRAWAL)) {
            for (int seconds : List.of(2, 10)) {
                for (long offset : List.of(9L, 10L, 11L)) {
                    var revision = successor(original, change, START.plusSeconds(seconds),
                            Optional.of(new Position(position.stream(), offset)));
                    assertEquals(offset >= 10 ? Eligibility.Reason.ELIGIBLE : Eligibility.Reason.REVISION,
                            decide(original, revision, cut).reason(),
                            change + " at " + seconds + " offset " + offset);
                }
            }
            for (var unrelated : List.of(Optional.<Position>empty(),
                    Optional.of(new Position("fixture-unrelated-stream", 4)))) {
                var revision = successor(original, change, START.plusSeconds(10), unrelated);
                assertEquals(Eligibility.Reason.HISTORY_UNRESOLVED, decide(original, revision, cut).reason());
                var earlier = successor(original, change, START.plusSeconds(2), unrelated);
                assertEquals(Eligibility.Reason.REVISION, decide(original, earlier, cut).reason());
            }
        }
    }

    @Test
    void contradictoryAndOverlappingBoundsWithholdEarlierView() {
        var original = economic(START);
        var cut = orderedCut(10, Optional.of(new Position("fixture-revision-stream", 10)));
        var revision = successor(original, Observation.Change.CORRECTION, START.plusSeconds(2),
                Optional.of(new Position("fixture-revision-stream", 11)));
        var contradiction = time(revision, clock(revision.temporal(), Field.SOURCE_UPDATE,
                Stamp.exact(START.plusSeconds(3), Origin.SYNTHETIC, "fixture-contradiction")));
        assertEquals(Eligibility.Reason.HISTORY_UNRESOLVED, decide(original, contradiction, cut).reason());
        var overlapping = time(revision, clock(revision.temporal(), Field.AVAILABILITY,
                Stamp.bounded(START.plusSeconds(9), START.plusSeconds(11), Origin.SYNTHETIC, "fixture-bound")));
        assertEquals(Eligibility.Reason.HISTORY_UNRESOLVED, decide(original, overlapping, cut).reason());
    }

    private static Cut orderedCut(int seconds, Optional<Position> position) {
        var time = START.plusSeconds(seconds);
        return new Cut(time, time, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, position);
    }

    private static Observation successor(Observation original, Observation.Change change, java.time.Instant available,
            Optional<Position> position) {
        var revision = revised(original, "successor", change, original.claim().revision(), available);
        var asserted = Stamp.exact(available, Origin.SYNTHETIC, "fixture-ordered-revision", position);
        return time(revision, clock(clock(revision.temporal(), Field.AVAILABILITY, asserted), Field.QUALIFICATION, asserted));
    }

    private static Eligibility.Decision decide(Observation original, Observation successor, Cut cut) {
        var rights = privileges(DATASET, Category.ECONOMIC);
        var evaluator = new Eligibility(rights, policies());
        return evaluator.evaluate(qualify(original, rights), dataset(DATASET), cut,
                Request.withoutRetention(scope(DATASET, Category.ECONOMIC, Operation.RESEARCH)),
                List.of(qualify(successor, rights)));
    }
}

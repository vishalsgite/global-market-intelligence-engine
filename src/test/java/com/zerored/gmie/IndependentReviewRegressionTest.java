package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.policy.Entitlement.Request;
import com.zerored.gmie.source.SourceCatalog.Category;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IndependentReviewRegressionTest {
    @Test
    void futureSourceUpdateCannotQualifyAtAnEarlierCut() {
        var observation = economic(START);
        var cutoff = cut(10);
        var updated = time(observation, clock(observation.temporal(), Field.SOURCE_UPDATE,
                stamp(cutoff.decisionAt().plusSeconds(30))));
        var rights = privileges(DATASET, Category.ECONOMIC);
        var decision = new Eligibility(rights, policies()).evaluate(qualify(updated, rights), dataset(DATASET),
                cutoff, Request.withoutRetention(scope(DATASET, Category.ECONOMIC, Operation.RESEARCH)), List.of());

        assertFalse(decision.eligible(), () -> "P1-01 actual decision: " + decision.reason()
                + ", temporal: " + decision.temporal());
    }

    @Test
    void fingerprintGrantCannotAuthorizeDirectEligibility() {
        var observation = economic(START);
        var rights = privileges(DATASET, Category.ECONOMIC);
        var decision = new Eligibility(rights, policies()).evaluate(qualify(observation, rights), dataset(DATASET),
                cut(10), Request.withoutRetention(scope(DATASET, Category.ECONOMIC, Operation.FINGERPRINT)), List.of());

        assertFalse(decision.eligible(), () -> "P1-02 actual decision: " + decision.reason());
    }

    @Test
    void earlierWallClockCannotOverrideLaterComparableOffset() {
        var cutoff = new Cut(START.plusSeconds(1), START.plusSeconds(1), Mode.SYNTHETIC,
                Use.KNOWN_CONTEXT, Optional.of(new Position("fixture-a", 10)));
        var laterOffset = Stamp.exact(START, Origin.SYNTHETIC, "fixture-availability",
                Optional.of(new Position("fixture-a", 11)));
        var evidence = clock(clocks(START), Field.AVAILABILITY, laterOffset);
        var decision = evidence.at(cutoff, java.time.Duration.ZERO);

        assertFalse(decision.eligible(), () -> "P1-03 actual decision: " + decision.reason());
    }
}

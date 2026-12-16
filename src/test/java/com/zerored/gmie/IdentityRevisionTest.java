package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Kind;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.evidence.ObservationIdentity.Scope;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.evidence.RevisionRules.Status;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.ProviderId;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IdentityRevisionTest {
    @Test void canonicalEncodingMatchesIndependentSha256VectorAndSeparatesNamespaces() {
        var fixture = ref(DATASET, "fixture-record", "first");
        assertEquals(fixture.logicalId(), ref(DATASET, "fixture-record", "second").logicalId());
        assertNotEquals(fixture.revisionId(), ref(DATASET, "fixture-record", "second").revisionId());
        assertEquals("b55a05672838a64136f67c4288443528ccdfe398b73cc4a3f7d50eefc08a9306", fixture.logicalId().key());
        assertNotEquals(fixture.logicalId(), ref(DATASET, "other-record", "first").logicalId());
        assertEquals(Kind.SOURCE_DOCUMENT, market(DATASET, "fixture-record", START).sourceDocumentId().orElseThrow().kind());
        assertNotEquals(fixture.logicalId(), ref(new DatasetId(PROVIDER, "other-dataset"), "fixture-record", "first").logicalId());
        var otherProvider = new ProviderId(Family.SYNTHETIC, "other-provider");
        assertNotEquals(fixture.logicalId(), ref(new DatasetId(otherProvider, DATASET.name()), "fixture-record", "first").logicalId());
        var real = new DatasetId(new ProviderId(Family.UPSTOX, PROVIDER.name()), DATASET.name());
        assertNotEquals(new Scope(real, Namespace.LIVE).id(Kind.EVENT, "fixture-record"),
                new Scope(real, Namespace.HISTORICAL).id(Kind.EVENT, "fixture-record"));
        assertNotEquals(fixture.logicalId(), new Scope(real, Namespace.HISTORICAL).id(Kind.LOGICAL_OBSERVATION, "fixture-record"));
        assertThrows(IllegalArgumentException.class, () -> new Scope(real, Namespace.SYNTHETIC));
        assertThrows(IllegalArgumentException.class, () -> new Scope(DATASET, Namespace.LIVE));
    }

    @Test void ambiguousComponentsAndInvalidValuesCannotAlias() {
        var a = new DatasetId(new ProviderId(Family.SYNTHETIC, "ab"), "c");
        var b = new DatasetId(new ProviderId(Family.SYNTHETIC, "a"), "bc");
        assertNotEquals(ref(a, "x", "first").sourceId(), ref(b, "x", "first").sourceId());
        assertThrows(IllegalArgumentException.class, () -> ref(DATASET, " ", "first"));
        assertThrows(IllegalArgumentException.class, () -> ref(DATASET, "https://host.invalid/path", "first"));
        assertThrows(IllegalArgumentException.class, () -> ref(DATASET, "x".repeat(121), "first"));
    }

    @Test void retriesAreIdempotentButSourceAssertionsCannotReuseAnIdForChangedContent() {
        var rights = privileges(DATASET, Category.MARKET);
        var observation = market(DATASET, "duplicate", START);
        var a = qualify(observation, rights);
        var correctedReceipt = clock(observation.temporal(), com.zerored.gmie.temporal.TemporalEvidence.Field.RECEIPT,
                stamp(START.minusSeconds(1)));
        var retry = qualify(time(withValue(observation, new BigDecimal("10.000")), correctedReceipt), rights);
        assertEquals(Status.DUPLICATE_DELIVERY, RevisionRules.evaluate(retry, List.of(a), Set.of()));
        var collision = qualify(withValue(observation, BigDecimal.ONE), rights);
        assertEquals(Status.CONFLICT, RevisionRules.evaluate(collision, List.of(a), Set.of()));
    }

    @Test void reprintRevisionCorrectionAndWithdrawalAreDistinct() {
        var rights = privileges(DATASET, Category.MARKET);
        var first = market(DATASET, "events", START);
        var original = qualify(first, rights);
        var ref = first.claim().revision();
        var reprint = qualify(revised(first, "reprint", Observation.Change.REPRINT, ref, START.plusSeconds(5)), rights);
        assertEquals(Status.REPEATED_PUBLICATION, RevisionRules.evaluate(reprint, List.of(original), Set.of()));
        assertEquals(Status.CURRENT, RevisionRules.evaluate(original, List.of(reprint), Set.of()));
        var revision = qualify(revised(first, "second", Observation.Change.REVISION, ref, START.plusSeconds(5)), rights);
        var correction = qualify(revised(first, "third", Observation.Change.CORRECTION,
                revision.observation().claim().revision(), START.plusSeconds(10)), rights);
        assertEquals(Status.CURRENT, RevisionRules.evaluate(revision, List.of(original), Set.of()));
        assertEquals(Status.SUPERSEDED, RevisionRules.evaluate(original, List.of(revision), Set.of()));
        assertEquals(Status.CURRENT, RevisionRules.evaluate(correction, List.of(revision, original), Set.of()));
        var withdrawal = qualify(revised(first, "withdrawn", Observation.Change.WITHDRAWAL,
                correction.observation().claim().revision(), START.plusSeconds(15)), rights);
        assertEquals(Status.WITHDRAWN, RevisionRules.evaluate(correction, List.of(revision, original, withdrawal), Set.of()));
        assertEquals(Status.WITHDRAWN, RevisionRules.evaluate(withdrawal, List.of(revision, original, correction), Set.of()));
    }

    @Test void branchesCyclesMissingAndCrossSubjectRelationshipsAreHandledWithoutArrivalOrder() {
        var rights = privileges(DATASET, Category.MARKET);
        var first = market(DATASET, "branches", START);
        var parent = first.claim().revision();
        var original = qualify(first, rights);
        var left = qualify(revised(first, "left", Observation.Change.CORRECTION, parent, START.plusSeconds(5)), rights);
        var right = qualify(revised(first, "right", Observation.Change.CORRECTION, parent, START.plusSeconds(6)), rights);
        assertEquals(Status.MISSING_PREDECESSOR, RevisionRules.evaluate(left, List.of(), Set.of()));
        assertEquals(Status.OUT_OF_ORDER, RevisionRules.evaluate(left, List.of(), Set.of(parent)));
        assertEquals(Status.CONFLICT, RevisionRules.evaluate(left, List.of(original, right), Set.of()));
        assertEquals(Status.CONFLICT, RevisionRules.evaluate(left, List.of(right, original), Set.of()));
        var wrong = ref(DATASET, "different-event", "first");
        var cross = qualify(revised(first, "invalid", Observation.Change.REVISION, wrong, START.plusSeconds(10)), rights);
        assertEquals(Status.INVALID_RELATIONSHIP, RevisionRules.evaluate(cross, List.of(original), Set.of()));
        var leftRef = left.observation().claim().revision();
        var rightRef = right.observation().claim().revision();
        var cycleA = qualify(revised(first, "left", Observation.Change.REVISION, rightRef, START.plusSeconds(5)), rights);
        var cycleB = qualify(revised(first, "right", Observation.Change.REVISION, leftRef, START.plusSeconds(6)), rights);
        assertEquals(Status.CYCLE, RevisionRules.evaluate(cycleA, List.of(cycleB), Set.of()));
    }

    static Observation withValue(Observation source, BigDecimal value) {
        return new Observation(source.claim(), source.category(), source.role(),
                Optional.of(new Observation.MarketValue("fixture-index", value, Observation.Unit.INDEX_POINTS,
                        Observation.PriceBasis.OBSERVATION, Optional.empty())),
                source.temporal(), source.provenance(), source.quality(), source.coverage());
    }
}

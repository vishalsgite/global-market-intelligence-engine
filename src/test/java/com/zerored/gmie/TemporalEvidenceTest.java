package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class TemporalEvidenceTest {
    private static final Duration WIDTH = Duration.ofMinutes(1);

    @Test void earlierEvidenceQualifiesAndFutureOrDelayedEvidenceDoesNot() {
        assertTrue(clocks(START).at(cut(1), WIDTH).eligible());
        var late = clock(clocks(START.plusSeconds(10)), Field.SOURCE_PUBLICATION, stamp(START.minusSeconds(20)));
        assertEquals(Reason.FUTURE, late.at(cut(5), WIDTH).reason());
        assertEquals(Reason.FUTURE, clocks(START.plusSeconds(2)).at(cut(1), WIDTH).reason());
    }

    @Test void equalityRequiresSameOrderedStreamWithEarlierPosition() {
        var atCut = cut(0);
        var evidence = clocks(START);
        assertEquals(Reason.ORDER_UNPROVEN, evidence.at(atCut, WIDTH).reason());
        var position = new Position("fixture-ordered-stream", 4);
        var witnessed = Stamp.exact(START, Origin.SYNTHETIC, "fixture-equal", Optional.of(position));
        evidence = clock(clock(evidence, Field.AVAILABILITY, witnessed), Field.QUALIFICATION, witnessed);
        assertTrue(evidence.at(sameTime("fixture-ordered-stream", 5), WIDTH).eligible());
        assertEquals(Reason.ORDER_UNPROVEN, evidence.at(sameTime("fixture-ordered-stream", 4), WIDTH).reason());
        assertEquals(Reason.ORDER_UNPROVEN, evidence.at(sameTime("different-stream", 5), WIDTH).reason());
    }

    @Test void boundedAvailabilityUsesUpperBoundAndEnforcesPrecision() {
        var bounded = Stamp.bounded(START.minusSeconds(6), START.plusSeconds(6), Origin.SYNTHETIC, "fixture-range");
        var evidence = clock(clocks(START), Field.AVAILABILITY, bounded);
        assertEquals(Reason.FUTURE, evidence.at(cut(4), WIDTH).reason());
        assertEquals(Reason.ORDER_UNPROVEN, evidence.at(cut(6), WIDTH).reason());
        assertEquals(Reason.INSUFFICIENT_PRECISION, evidence.at(cut(7), Duration.ofSeconds(10)).reason());
        assertTrue(evidence.at(cut(7), WIDTH).eligible());
        assertThrows(IllegalArgumentException.class, () -> new Bounds(START, START.minusSeconds(1)));
    }

    @Test void unknownAndDateOnlyAreNotPromotedToMinuteAvailability() {
        var date = Stamp.date(LocalDate.of(2025, 1, 3), Optional.of(ZoneId.of("Asia/Kolkata")),
                Origin.SYNTHETIC, "fixture-date");
        assertEquals(Reason.INSUFFICIENT_PRECISION, clock(clocks(START), Field.AVAILABILITY, date).at(cut(11), WIDTH).reason());
        assertEquals(Reason.UNKNOWN_AVAILABILITY, clock(clocks(START), Field.AVAILABILITY,
                Stamp.unknown("fixture-missing")).at(cut(11), WIDTH).reason());
        assertEquals(Reason.MISSING_EVIDENCE, clock(clocks(START), Field.AVAILABILITY, null).at(cut(11), WIDTH).reason());
        assertTrue(date.bounds().isEmpty());
        var estimated = Stamp.bounded(START.minusSeconds(1), START, Origin.ESTIMATED, "fixture-estimate");
        assertEquals(Reason.UNKNOWN_AVAILABILITY, clock(clocks(START), Field.AVAILABILITY, estimated).at(cut(11), WIDTH).reason());
    }

    @Test void localClockRequiresZoneAndDisambiguatesDstWithoutAssumptions() {
        var fold = LocalDateTime.of(2024, 11, 3, 1, 30);
        assertEquals(ParseFailure.MISSING_ZONE, parsed(fold, null, Optional.empty()).failure().orElseThrow());
        assertEquals(ParseFailure.INVALID_TIME_OR_ZONE, parsed(fold, "Unknown/Fiction", Optional.empty()).failure().orElseThrow());
        assertEquals(ParseFailure.AMBIGUOUS_LOCAL_TIME, parsed(fold, "America/New_York", Optional.empty()).failure().orElseThrow());
        var early = parsed(fold, "America/New_York", Optional.of(ZoneOffset.ofHours(-4))).stamp().orElseThrow();
        var late = parsed(fold, "America/New_York", Optional.of(ZoneOffset.ofHours(-5))).stamp().orElseThrow();
        assertEquals(Duration.ofHours(1), Duration.between(early.bounds().orElseThrow().earliest(), late.bounds().orElseThrow().earliest()));
        assertEquals(ZoneId.of("America/New_York"), early.sourceZone().orElseThrow());
        assertEquals(Duration.ofNanos(59_999_999_999L), early.bounds().orElseThrow().width());
        assertEquals(ParseFailure.NONEXISTENT_LOCAL_TIME, parsed(LocalDateTime.of(2024, 3, 10, 2, 30),
                "America/New_York", Optional.empty()).failure().orElseThrow());
    }

    @Test void explicitOvernightAndWeekendInstantsRemainDatesOfTheirOwnClocks() {
        var close = parsed(LocalDateTime.of(2025, 1, 3, 21, 30), "America/New_York", Optional.empty()).stamp().orElseThrow();
        assertEquals(Instant.parse("2025-01-04T02:30:00Z"), close.bounds().orElseThrow().earliest());
        var weekend = clocks(close.bounds().orElseThrow().latest());
        assertTrue(weekend.at(new Cut(Instant.parse("2025-01-06T04:00:00Z"), Instant.parse("2025-01-06T04:00:00Z"),
                Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty()), WIDTH).eligible());
    }

    @Test void futureScheduleAndLegalEffectAreSeparateFromWhatWasKnown() {
        var schedule = clock(clocks(START), Field.SCHEDULED, stamp(START.plusSeconds(500)));
        var evidence = new TemporalEvidence(schedule.clocks(), Optional.empty(),
                Optional.of(new Window(START.plusSeconds(500), START.plusSeconds(700))));
        assertTrue(evidence.at(cut(20), WIDTH).eligible());
        assertFalse(evidence.clocks().containsKey(Field.ACTUAL_RELEASE));
        var early = new Cut(cut(20).decisionAt(), cut(20).validAt(), Mode.SYNTHETIC, Use.EFFECTIVE_STATE, Optional.empty());
        assertEquals(Reason.NOT_EFFECTIVE, evidence.at(early, WIDTH).reason());
        var effective = new Cut(cut(500).decisionAt(), cut(500).validAt(), Mode.SYNTHETIC, Use.EFFECTIVE_STATE, Optional.empty());
        assertTrue(evidence.at(effective, WIDTH).eligible());
        var expired = new Cut(cut(700).decisionAt(), cut(700).validAt(), Mode.SYNTHETIC, Use.EFFECTIVE_STATE, Optional.empty());
        assertEquals(Reason.NOT_EFFECTIVE, evidence.at(expired, WIDTH).reason());
    }

    @Test void liveRequiresBothDurabilityWitnessesAndChecksSourceRevisionKnowledge() {
        var stamped = new EnumMap<Field, Stamp>(Field.class);
        clocks(START).clocks().forEach((field, time) -> stamped.put(field,
                Stamp.exact(time.bounds().orElseThrow().latest(), Origin.CONTEMPORANEOUS, "fixture-actual")));
        var live = new Cut(cut(10).decisionAt(), cut(10).validAt(), Mode.LIVE, Use.KNOWN_CONTEXT, Optional.empty());
        var evidence = new TemporalEvidence(stamped, Optional.empty(), Optional.empty());
        assertEquals(Optional.of(Field.PRODUCER_DURABLE), evidence.at(live, WIDTH).field());
        evidence = clock(evidence, Field.PRODUCER_DURABLE, Stamp.exact(START, Origin.CONTEMPORANEOUS, "fixture-producer"));
        assertEquals(Optional.of(Field.CONSUMER_DURABLE), evidence.at(live, WIDTH).field());
        evidence = clock(evidence, Field.CONSUMER_DURABLE, Stamp.exact(START.plusSeconds(3), Origin.CONTEMPORANEOUS, "fixture-consumer"));
        assertTrue(evidence.at(live, WIDTH).eligible());
        var futureTimes = new EnumMap<Field, Stamp>(Field.class);
        for (var field : evidence.clocks().keySet()) {
            var time = evidence.clocks().get(field).bounds().orElseThrow().latest().plusSeconds(20);
            futureTimes.put(field, Stamp.exact(time, Origin.CONTEMPORANEOUS, "fixture-later-revision"));
        }
        futureTimes.put(Field.SOURCE_REVISION, Stamp.exact(START.plusSeconds(16),
                Origin.CONTEMPORANEOUS, "fixture-revision"));
        var future = new TemporalEvidence(futureTimes, Optional.empty(), Optional.empty());
        assertEquals(Reason.FUTURE, future.at(live, WIDTH).reason());
        assertEquals(Reason.INCOMPATIBLE_ORIGIN, clocks(START).at(live, WIDTH).reason());
    }

    @Test void archivalReconstructionIsDistinctFromDurableReplay() {
        var reconstruction = new TemporalEvidence(Map.of(Field.AVAILABILITY, Stamp.bounded(START.minusSeconds(1),
                START, Origin.RECONSTRUCTED, "fixture-archive")), Optional.empty(), Optional.empty());
        var research = new Cut(cut(3).decisionAt(), cut(3).validAt(), Mode.HISTORICAL_RESEARCH, Use.KNOWN_CONTEXT, Optional.empty());
        assertTrue(reconstruction.at(research, WIDTH).eligible());
        var replay = new Cut(research.decisionAt(), research.validAt(), Mode.HISTORICAL_REPLAY, Use.KNOWN_CONTEXT, Optional.empty());
        assertEquals(Reason.INCOMPATIBLE_ORIGIN, reconstruction.at(replay, WIDTH).reason());
    }

    @Test void clockOrderCannotShowQualificationBeforeReceipt() {
        var broken = clock(clocks(START), Field.RECEIPT, stamp(START.plusSeconds(5)));
        assertEquals(Reason.INVALID_CLOCK_ORDER, broken.at(cut(10), WIDTH).reason());
    }

    private static Cut sameTime(String stream, int offset) {
        return new Cut(START, START, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.of(new Position(stream, offset)));
    }

    private static ParseResult parsed(LocalDateTime time, String zone, Optional<ZoneOffset> offset) {
        return Stamp.local(time, zone, offset, Precision.MINUTE, Origin.SYNTHETIC, "fixture-local");
    }
}

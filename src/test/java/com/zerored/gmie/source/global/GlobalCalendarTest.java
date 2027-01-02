package com.zerored.gmie.source.global;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.source.global.GlobalSession.Segment;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GlobalCalendarTest {
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final Instant KNOWN = Instant.parse("2026-01-01T00:00:00Z");
    private static final LocalDate DAY = LocalDate.of(2026, 11, 2);

    @Test
    void giftFutidxDatedNormalSegmentsAreNotOneWeeklyEnvelope() {
        // Synthetic roster following NSEIFSC/TRADE/2756 section A and /2794 effective 2 November 2026.
        var early = local("first", DAY, Segment.REGULAR, 5, 15, 15, 40);
        var late = GlobalSession.fromLocal("second", "venue", "v1", IST, DAY, Segment.REGULAR,
                DAY.atTime(16, 5), Optional.empty(), DAY.plusDays(1).atTime(2, 45), Optional.empty());
        var calendar = new GlobalCalendar("v1", Instant.parse("2026-11-01T00:00:00Z"), List.of(late, early), List.of());
        var open = Instant.parse("2026-11-01T23:45:00Z");
        var firstClose = Instant.parse("2026-11-02T10:10:00Z");
        var nextOpen = Instant.parse("2026-11-02T10:35:00Z");
        var close = Instant.parse("2026-11-02T21:15:00Z");
        assertTrue(calendar.active(open.minusNanos(1)).isEmpty());
        assertEquals(early, calendar.active(open).orElseThrow());
        assertTrue(calendar.uninterrupted(open, firstClose));
        assertTrue(calendar.active(firstClose).isEmpty());
        assertTrue(calendar.active(nextOpen.minusNanos(1)).isEmpty());
        assertEquals(late, calendar.active(nextOpen).orElseThrow());
        assertFalse(calendar.uninterrupted(firstClose.minusNanos(1), nextOpen.plusNanos(1)));
        assertEquals(DAY, calendar.active(close.minusNanos(1)).orElseThrow().sessionDate());
        assertTrue(calendar.active(close).isEmpty());
        assertFalse(calendar.consecutive(early, late));
    }

    @Test
    void aHaltExcludesEveryIntersectingCandleEvenIfBothEndpointsAreTradable() {
        var first = local("first", DAY, Segment.REGULAR, 9, 0, 11, 0);
        var second = local("second", DAY, Segment.SPECIAL, 11, 0, 11, 30);
        var open = first.window().orElseThrow().from();
        var split = second.window().orElseThrow().from();
        var halt = new Window(open.plusSeconds(20), open.plusSeconds(40));
        var calendar = new GlobalCalendar("v1", KNOWN, List.of(first, second), List.of(halt));
        assertFalse(calendar.suspended(halt.from().minusNanos(1)));
        assertTrue(calendar.suspended(halt.from()));
        assertTrue(calendar.active(halt.until().minusNanos(1)).isEmpty());
        assertEquals(first, calendar.active(halt.until()).orElseThrow());
        assertTrue(calendar.uninterrupted(open, halt.from()));
        assertFalse(calendar.uninterrupted(open, halt.from().plusNanos(1)));
        assertFalse(calendar.uninterrupted(open, halt.until().plusSeconds(1)));
        assertFalse(calendar.uninterrupted(open, open));
        assertTrue(calendar.uninterrupted(halt.until(), split));
        assertEquals(second, calendar.active(split).orElseThrow());
        assertFalse(calendar.uninterrupted(halt.until(), split.plusNanos(1)));
    }

    @Test
    void adjacentTradingDatesRequireExplicitHolidayEvidenceAndUninterruptedCloseAndOpen() {
        var morning = local("morning", DAY, Segment.REGULAR, 8, 0, 12, 0);
        var last = local("last", DAY, Segment.REGULAR, 13, 0, 16, 0);
        var holiday = new GlobalSession("holiday", "venue", "v1", IST, DAY.plusDays(1), Segment.CLOSED, Optional.empty());
        var special = local("short", DAY.plusDays(2), Segment.SPECIAL, 10, 0, 10, 30);
        var next = local("resume", DAY.plusDays(2), Segment.REGULAR, 11, 0, 12, 0);
        var roster = List.of(special, morning, next, last, holiday);
        var calendar = new GlobalCalendar("v1", KNOWN, roster, List.of());
        assertTrue(calendar.consecutive(last, special));
        assertFalse(calendar.consecutive(morning, special));
        assertFalse(calendar.consecutive(last, next));
        assertFalse(calendar.consecutive(last, holiday));
        assertFalse(calendar.consecutive(special, last));
        assertFalse(new GlobalCalendar("v1", KNOWN, List.of(last, special), List.of()).consecutive(last, special));
        var close = last.window().orElseThrow().until();
        var open = special.window().orElseThrow().from();
        for (var halt : List.of(new Window(close.minusSeconds(10), close), new Window(open, open.plusSeconds(10)))) {
            assertFalse(new GlobalCalendar("v1", KNOWN, roster, List.of(halt)).consecutive(last, special));
        }
    }

    @Test
    void namedZoneShiftsAcrossDstAndRequiresEvidenceForFoldAndGap() {
        var ny = ZoneId.of("America/New_York");
        var friday = LocalDate.of(2026, 3, 6);
        var monday = friday.plusDays(3);
        var winter = GlobalSession.fromLocal("winter", "venue", "v1", ny, friday, Segment.REGULAR,
                friday.atTime(9, 30), Optional.empty(), friday.atTime(16, 0), Optional.empty());
        var summer = GlobalSession.fromLocal("summer", "venue", "v1", ny, monday, Segment.REGULAR,
                monday.atTime(9, 30), Optional.empty(), monday.atTime(16, 0), Optional.empty());
        var calendar = new GlobalCalendar("v1", KNOWN, List.of(winter, summer), List.of());
        assertEquals(winter, calendar.active(Instant.parse("2026-03-06T14:30:00Z")).orElseThrow());
        assertEquals(summer, calendar.active(Instant.parse("2026-03-09T13:30:00Z")).orElseThrow());
        var gap = friday.plusDays(2);
        assertThrows(IllegalArgumentException.class, () -> GlobalSession.fromLocal("gap", "venue", "v1", ny, gap,
                Segment.SPECIAL, gap.atTime(2, 30), Optional.empty(), gap.atTime(4, 0), Optional.empty()));
        var fold = DAY.minusDays(1);
        assertThrows(IllegalArgumentException.class, () -> GlobalSession.fromLocal("fold", "venue", "v1", ny, fold,
                Segment.SPECIAL, fold.atTime(1, 30), Optional.empty(), fold.atTime(3, 0), Optional.empty()));
        var explicit = GlobalSession.fromLocal("fold", "venue", "v1", ny, fold, Segment.SPECIAL,
                fold.atTime(1, 30), Optional.of(ZoneOffset.ofHours(-5)), fold.atTime(3, 0), Optional.empty());
        assertEquals(Instant.parse("2026-11-01T06:30:00Z"), explicit.window().orElseThrow().from());
    }

    @Test
    void contradictionsAndOversizedSchedulesFailBeforeUse() {
        var first = local("first", DAY, Segment.REGULAR, 8, 0, 10, 0);
        var window = first.window().orElseThrow();
        for (var conflict : List.of(first, local("overlap", DAY, Segment.SPECIAL, 9, 59, 12, 0),
                new GlobalSession("closed", "venue", "v1", IST, DAY, Segment.CLOSED, Optional.empty()),
                new GlobalSession("zone", "venue", "v1", ZoneOffset.UTC, DAY.plusDays(1), Segment.CLOSED, Optional.empty()),
                new GlobalSession("edition", "venue", "v2", IST, DAY.plusDays(1), Segment.CLOSED, Optional.empty()),
                new GlobalSession("venue", "different", "v1", IST, DAY.plusDays(1), Segment.CLOSED, Optional.empty()))) {
            assertThrows(IllegalArgumentException.class, () -> new GlobalCalendar("v1", KNOWN, List.of(first, conflict), List.of()));
        }
        assertThrows(IllegalArgumentException.class, () -> new GlobalCalendar("v1", KNOWN, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new GlobalCalendar("v1", KNOWN, Collections.nCopies(4097, first), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new GlobalCalendar("v1", KNOWN, List.of(first), List.of(window, window)));
        assertThrows(IllegalArgumentException.class, () -> new GlobalCalendar("v1", KNOWN, List.of(first),
                List.of(new Window(window.until(), window.until().plusSeconds(1)))));
    }

    private static GlobalSession local(String id, LocalDate day, Segment segment, int hour, int minute, int endHour, int endMinute) {
        return GlobalSession.fromLocal(id, "venue", "v1", IST, day, segment, day.atTime(hour, minute),
                Optional.empty(), day.atTime(endHour, endMinute), Optional.empty());
    }
}

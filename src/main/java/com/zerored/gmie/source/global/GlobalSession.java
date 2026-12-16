package com.zerored.gmie.source.global;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;

/** Explicit versioned venue evidence for one session segment or a non-trading day. */
public record GlobalSession(String id, String venue, String calendarVersion, ZoneId zone,
        LocalDate sessionDate, Segment segment, Optional<TemporalEvidence.Window> window) {
    public enum Segment { REGULAR, PRE_MARKET, AFTER_HOURS, SPECIAL, CLOSED }

    public GlobalSession {
        id = identifier(id);
        venue = identifier(venue);
        calendarVersion = identifier(calendarVersion);
        Objects.requireNonNull(zone);
        Objects.requireNonNull(sessionDate);
        Objects.requireNonNull(segment);
        Objects.requireNonNull(window);
        if ((segment == Segment.CLOSED) == window.isPresent()) {
            throw new IllegalArgumentException("Session window must match calendar segment");
        }
        if (window.isPresent()) {
            var bounds = window.orElseThrow();
            var openDate = LocalDate.ofInstant(bounds.from(), zone);
            var endDate = LocalDate.ofInstant(bounds.until(), zone);
            if (sessionDate.isBefore(openDate) || sessionDate.isAfter(endDate)) {
                throw new IllegalArgumentException("Trading date falls outside its evidenced session dates");
            }
        }
    }

    public static GlobalSession fromLocal(String id, String venue, String calendarVersion, ZoneId zone,
            LocalDate sessionDate, Segment segment, LocalDateTime open, Optional<ZoneOffset> openOffset,
            LocalDateTime close, Optional<ZoneOffset> closeOffset) {
        return new GlobalSession(id, venue, calendarVersion, zone, sessionDate, segment,
                Optional.of(new TemporalEvidence.Window(exactBoundary(open, zone, openOffset, id),
                        exactBoundary(close, zone, closeOffset, id))));
    }

    private static Instant exactBoundary(LocalDateTime local, ZoneId zone, Optional<ZoneOffset> offset, String reference) {
        var parsed = TemporalEvidence.Stamp.local(local, zone.getId(), offset,
                TemporalEvidence.Precision.EXACT, TemporalEvidence.Origin.SYNTHETIC, reference);
        return parsed.stamp().orElseThrow(() -> new IllegalArgumentException(
                "Unresolved session clock: " + parsed.failure().orElseThrow())).bounds().orElseThrow().earliest();
    }
}

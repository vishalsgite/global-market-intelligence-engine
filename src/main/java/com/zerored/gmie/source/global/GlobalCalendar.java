package com.zerored.gmie.source.global;

import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One instrument's dated venue calendar. Lookups use event time. The caller must independently verify
 * that this version was known by the decision cutoff. A missing trading date never implies a holiday.
 */
public record GlobalCalendar(String version, Instant knownAt, List<GlobalSession> sessions, List<Window> suspensions) {
    public GlobalCalendar {
        SourceCatalog.identifier(version);
        Objects.requireNonNull(knownAt);
        if (sessions.isEmpty() || sessions.size() > 4096 || suspensions.size() > 512) {
            throw new IllegalArgumentException("Invalid calendar size");
        }
        sessions = sessions.stream().sorted(Comparator.comparing(GlobalSession::sessionDate)
                .thenComparing(s -> s.window().map(Window::from).orElse(Instant.MIN))).toList();
        var reference = sessions.getFirst();
        var ids = new HashSet<String>();
        GlobalSession previous = null;
        Instant lastEnd = null;
        for (var session : sessions) {
            if (!ids.add(session.id()) || !session.calendarVersion().equals(version)
                    || !session.venue().equals(reference.venue()) || !session.zone().equals(reference.zone())) {
                throw new IllegalArgumentException("Duplicate or incompatible trading calendar entry");
            }
            if (previous != null && previous.sessionDate().equals(session.sessionDate())
                    && (previous.window().isEmpty() || session.window().isEmpty())) {
                throw new IllegalArgumentException("Contradictory trading day closure");
            }
            if (session.window().isPresent()) {
                var window = session.window().get();
                var opened = LocalDate.ofInstant(window.from(), reference.zone());
                var closed = LocalDate.ofInstant(window.until(), reference.zone());
                if (lastEnd != null && window.from().isBefore(lastEnd) || ChronoUnit.DAYS.between(opened, closed) > 1) {
                    throw new IllegalArgumentException("Overlapping, reversed or multi-day trading segment");
                }
                lastEnd = window.until();
            }
            previous = session;
        }

        suspensions = suspensions.stream().sorted(Comparator.comparing(Window::from)).toList();
        lastEnd = null;
        for (var halt : suspensions) {
            if (lastEnd != null && halt.from().isBefore(lastEnd)
                    || sessions.stream().flatMap(s -> s.window().stream()).noneMatch(w -> overlaps(halt, w.from(), w.until()))) {
                throw new IllegalArgumentException("Suspensions overlap or fall outside the trading calendar");
            }
            lastEnd = halt.until();
        }
    }

    public boolean suspended(Instant at) {
        return suspensions.stream().anyMatch(halt -> halt.contains(at));
    }

    public Optional<GlobalSession> active(Instant at) {
        if (suspended(at)) return Optional.empty();
        return sessions.stream().filter(s -> s.window().filter(w -> w.contains(at)).isPresent()).findFirst();
    }

    /** A single candle [from,end) must fit in one open segment, including any intraday suspension checks. */
    public boolean uninterrupted(Instant from, Instant end) {
        return from.isBefore(end) && active(from).filter(s -> !end.isAfter(s.window().orElseThrow().until())).isPresent()
                && suspensions.stream().noneMatch(halt -> overlaps(halt, from, end));
    }

    private static boolean overlaps(Window window, Instant from, Instant until) {
        return from.isBefore(window.until()) && until.isAfter(window.from());
    }

    /** Last close to first open on distinct trading dates, with each intervening date explicitly closed. */
    public boolean consecutive(GlobalSession previous, GlobalSession next) {
        int left = sessions.indexOf(previous);
        int right = sessions.indexOf(next);
        if (left < 0 || right <= left || previous.window().isEmpty() || next.window().isEmpty()
                || ChronoUnit.DAYS.between(previous.sessionDate(), next.sessionDate()) != right - left) return false;
        for (int i = left + 1; i < right; i++) {
            if (sessions.get(i).window().isPresent()) return false;
        }
        var close = previous.window().orElseThrow().until();
        var open = next.window().orElseThrow().from();
        return !suspended(open) && suspensions.stream().noneMatch(h -> h.from().isBefore(close) && !h.until().isBefore(close));
    }
}

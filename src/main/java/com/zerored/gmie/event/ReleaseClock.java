package com.zerored.gmie.event;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.SurpriseModel.Reason;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/** Public assertion timing for one qualified native numerical edition. */
public final class ReleaseClock {
    public static final String VERSION = "fixture-release-clock-v1";

    private ReleaseClock() { }

    public record Decision(Reason reason, Optional<Stamp> witness) {
        public Decision {
            Objects.requireNonNull(reason);
            Objects.requireNonNull(witness);
            if ((reason == Reason.AVAILABLE) != witness.isPresent()) {
                throw new IllegalArgumentException("Inconsistent release boundary");
            }
        }

        Optional<Cut> before(Cut assessment) {
            return witness.map(stamp -> {
                var earliest = stamp.bounds().orElseThrow().earliest();
                return new Cut(earliest, earliest, assessment.mode(), assessment.use(), stamp.position());
            });
        }
    }

    static Decision adjudicate(Observation edition, Duration maximumWidth) {
        var clocks = edition.temporal().clocks();
        var publication = clocks.get(Field.SOURCE_PUBLICATION);
        // A revision clock alone can describe an internal change. Establish publication of the revised edition first.
        var additional = switch (edition.claim().change()) {
            case ORIGINAL -> clocks.get(Field.ACTUAL_RELEASE);
            case CORRECTION, REVISION -> clocks.get(Field.SOURCE_REVISION);
            case REPRINT, WITHDRAWAL -> null;
        };
        if ((publication == null && (additional == null || edition.claim().change() != Observation.Change.ORIGINAL))
                || (publication != null && !bounded(publication, maximumWidth))
                || (additional != null && !bounded(additional, maximumWidth))) {
            return withheld(Reason.UNPROVEN_TIME);
        }
        if (publication == null) return available(additional);
        if (additional == null || publication.equals(additional)) return available(publication);

        var published = publication.bounds().orElseThrow();
        var alternate = additional.bounds().orElseThrow();
        if (published.latest().isBefore(alternate.earliest())) return disjoint(publication, additional);
        if (alternate.latest().isBefore(published.earliest())) return disjoint(additional, publication);
        if (!published.equals(alternate)) return withheld(Reason.RELEASE_CLOCK_CONFLICT);
        if (!published.width().isZero()) return available(publication);

        var first = publication.position();
        var second = additional.position();
        if (comparable(publication, additional)) {
            return available(first.orElseThrow().offset() <= second.orElseThrow().offset() ? publication : additional);
        }
        // At a tied instant every applicable witness must support the same sequence before offsets can establish strict order.
        return available(new Stamp(publication.precision(), publication.origin(), publication.bounds(), publication.sourceDate(),
                publication.sourceZone(), Optional.empty(), publication.evidenceReference()));
    }

    static boolean bounded(Stamp stamp, Duration maximumWidth) {
        return stamp.origin() == Origin.SYNTHETIC
                && stamp.bounds().filter(bounds -> bounds.width().compareTo(maximumWidth) <= 0).isPresent();
    }

    private static Decision disjoint(Stamp earlier, Stamp later) {
        if (comparable(earlier, later)
                && earlier.position().orElseThrow().offset() >= later.position().orElseThrow().offset()) {
            return withheld(Reason.RELEASE_CLOCK_CONFLICT);
        }
        return available(earlier);
    }

    private static boolean comparable(Stamp first, Stamp second) {
        return first.position().isPresent() && second.position().isPresent()
                && first.position().orElseThrow().stream().equals(second.position().orElseThrow().stream());
    }

    private static Decision withheld(Reason reason) {
        return new Decision(reason, Optional.empty());
    }

    private static Decision available(Stamp stamp) {
        return new Decision(Reason.AVAILABLE, Optional.of(stamp));
    }
}

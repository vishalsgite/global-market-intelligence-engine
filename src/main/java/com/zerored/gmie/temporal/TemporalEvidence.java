package com.zerored.gmie.temporal;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Explicit clock evidence. All intervals use conservative inclusive observation bounds. */
public record TemporalEvidence(Map<Field, Stamp> clocks, Optional<Window> valid, Optional<Window> effective) {
    public enum Field {
        OCCURRENCE, SCHEDULED, ACTUAL_RELEASE, SOURCE_PUBLICATION, SOURCE_REVISION, SOURCE_UPDATE,
        PROVIDER_OBSERVATION, PROVIDER_UPDATE, RESPONSE_GENERATED, DISSEMINATION, RECEIPT, FIRST_OBSERVED, FIRST_KNOWN, CANDLE_START, CANDLE_END,
        AVAILABILITY, QUALIFICATION, ASSESSMENT, PRODUCER_DURABLE, CONSUMER_DURABLE, SUPERSESSION, DISCOVERY
    }
    public enum Precision { EXACT, SECOND, MINUTE, DATE_ONLY, BOUNDED, UNKNOWN }
    public enum Origin { CONTEMPORANEOUS, RECONSTRUCTED, ESTIMATED, SYNTHETIC, UNKNOWN }
    public enum ParseFailure { MISSING_TIME, MISSING_ZONE, INVALID_TIME_OR_ZONE, AMBIGUOUS_LOCAL_TIME, NONEXISTENT_LOCAL_TIME }
    public enum Mode { SYNTHETIC, LIVE, HISTORICAL_RESEARCH, HISTORICAL_REPLAY }
    public enum Use { KNOWN_CONTEXT, EFFECTIVE_STATE }
    public enum Reason {
        ELIGIBLE, FUTURE, ORDER_UNPROVEN, ORDER_NOT_BEFORE, UNKNOWN_AVAILABILITY, INSUFFICIENT_PRECISION,
        MISSING_EVIDENCE, INVALID_CLOCK_ORDER, OUTSIDE_VALIDITY, NOT_EFFECTIVE, INCOMPATIBLE_ORIGIN
    }

    public record Bounds(Instant earliest, Instant latest) {
        public Bounds {
            Objects.requireNonNull(earliest);
            Objects.requireNonNull(latest);
            if (latest.isBefore(earliest)) {
                throw new IllegalArgumentException("Invalid clock bounds");
            }
        }

        public Duration width() {
            return Duration.between(earliest, latest);
        }
    }

    public record Position(String stream, long offset) {
        public Position {
            stream = identifier(stream);
            if (offset < 0) {
                throw new IllegalArgumentException("Invalid ordering position");
            }
        }
    }

    public record Stamp(Precision precision, Origin origin, Optional<Bounds> bounds,
            Optional<LocalDate> sourceDate, Optional<ZoneId> sourceZone, Optional<Position> position,
            String evidenceReference) {
        public Stamp {
            Objects.requireNonNull(precision);
            Objects.requireNonNull(origin);
            Objects.requireNonNull(bounds);
            Objects.requireNonNull(sourceDate);
            Objects.requireNonNull(sourceZone);
            Objects.requireNonNull(position);
            evidenceReference = identifier(evidenceReference);
            if (((precision == Precision.UNKNOWN || precision == Precision.DATE_ONLY) == bounds.isPresent())
                    || ((precision == Precision.DATE_ONLY) != sourceDate.isPresent())
                    || ((precision == Precision.UNKNOWN) != (origin == Origin.UNKNOWN))
                    || (precision == Precision.EXACT && !bounds.orElseThrow().width().isZero())
                    || (precision == Precision.SECOND && !bounds.orElseThrow().width().equals(Duration.ofNanos(999_999_999)))
                    || (precision == Precision.MINUTE && !bounds.orElseThrow().width().equals(Duration.ofNanos(59_999_999_999L)))
                    || (position.isPresent() && precision != Precision.EXACT)) {
                throw new IllegalArgumentException("Clock precision, provenance or ordering is inconsistent");
            }
        }

        public static Stamp exact(Instant instant, Origin origin, String reference) {
            return exact(instant, origin, reference, Optional.empty());
        }

        public static Stamp exact(Instant instant, Origin origin, String reference, Optional<Position> position) {
            return new Stamp(Precision.EXACT, origin, Optional.of(new Bounds(instant, instant)),
                    Optional.empty(), Optional.empty(), position, reference);
        }

        public static Stamp bounded(Instant lower, Instant upper, Origin origin, String reference) {
            return new Stamp(Precision.BOUNDED, origin, Optional.of(new Bounds(lower, upper)),
                    Optional.empty(), Optional.empty(), Optional.empty(), reference);
        }

        public static Stamp date(LocalDate day, Optional<ZoneId> zone, Origin origin, String reference) {
            return new Stamp(Precision.DATE_ONLY, origin, Optional.empty(), Optional.of(day),
                    zone, Optional.empty(), reference);
        }

        public static Stamp unknown(String reference) {
            return new Stamp(Precision.UNKNOWN, Origin.UNKNOWN, Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(), reference);
        }

        public static ParseResult local(LocalDateTime time, String zone, Optional<ZoneOffset> offset,
                Precision precision, Origin origin, String reference) {
            Objects.requireNonNull(offset);
            if (time == null) {
                return ParseResult.failure(ParseFailure.MISSING_TIME);
            }
            if (zone == null || zone.isBlank()) {
                return ParseResult.failure(ParseFailure.MISSING_ZONE);
            }
            if ((precision == Precision.SECOND && time.getNano() != 0)
                    || (precision == Precision.MINUTE && (time.getSecond() != 0 || time.getNano() != 0))) {
                return ParseResult.failure(ParseFailure.INVALID_TIME_OR_ZONE);
            }
            try {
                var sourceZone = ZoneId.of(zone);
                var offsets = sourceZone.getRules().getValidOffsets(time);
                if (offsets.isEmpty()) {
                    return ParseResult.failure(ParseFailure.NONEXISTENT_LOCAL_TIME);
                }
                if (offsets.size() > 1 && offset.isEmpty()) {
                    return ParseResult.failure(ParseFailure.AMBIGUOUS_LOCAL_TIME);
                }
                var selected = offset.orElseGet(offsets::getFirst);
                if (!offsets.contains(selected)) {
                    return ParseResult.failure(ParseFailure.INVALID_TIME_OR_ZONE);
                }
                var from = time.toInstant(selected);
                var upper = switch (precision) {
                    case EXACT -> from;
                    case SECOND -> from.plusSeconds(1).minusNanos(1);
                    case MINUTE -> from.plusSeconds(60).minusNanos(1);
                    default -> throw new DateTimeException("Unsupported local time precision");
                };
                return new ParseResult(Optional.of(new Stamp(precision, origin, Optional.of(new Bounds(from, upper)),
                        Optional.empty(), Optional.of(sourceZone), Optional.empty(), reference)), Optional.empty());
            } catch (DateTimeException invalid) {
                return ParseResult.failure(ParseFailure.INVALID_TIME_OR_ZONE);
            }
        }
    }

    public record ParseResult(Optional<Stamp> stamp, Optional<ParseFailure> failure) {
        private static ParseResult failure(ParseFailure reason) {
            return new ParseResult(Optional.empty(), Optional.of(reason));
        }
    }

    /** Valid/effective windows are half-open. */
    public record Window(Instant from, Instant until) {
        public Window {
            Objects.requireNonNull(from);
            Objects.requireNonNull(until);
            if (!from.isBefore(until)) {
                throw new IllegalArgumentException("Invalid validity window");
            }
        }

        public boolean contains(Instant time) {
            return !time.isBefore(from) && time.isBefore(until);
        }
    }

    public record Cut(Instant decisionAt, Instant validAt, Mode mode, Use use, Optional<Position> position) {
        public Cut {
            Objects.requireNonNull(decisionAt);
            Objects.requireNonNull(validAt);
            Objects.requireNonNull(mode);
            Objects.requireNonNull(use);
            Objects.requireNonNull(position);
        }
    }

    public record Decision(Reason reason, Optional<Field> field) {
        public boolean eligible() {
            return reason == Reason.ELIGIBLE;
        }
    }

    public TemporalEvidence {
        clocks = Map.copyOf(clocks);
        Objects.requireNonNull(valid);
        Objects.requireNonNull(effective);
    }

    public Decision at(Cut cut, Duration maximumUncertainty) {
        Objects.requireNonNull(maximumUncertainty);
        if (maximumUncertainty.isNegative()) {
            throw new IllegalArgumentException("Clock uncertainty limit cannot be negative");
        }
        var required = requiredFields(cut.mode());
        for (var field : required) {
            var stamp = clocks.get(field);
            if (stamp == null) {
                return new Decision(Reason.MISSING_EVIDENCE, Optional.of(field));
            }
            var decision = check(field, stamp, cut, maximumUncertainty);
            if (!decision.eligible()) {
                return decision;
            }
        }
        // Required gates are evaluated first. An unavailable revision must not affect an earlier knowledge view.
        for (var field : Field.values()) {
            if (required.contains(field) || !isAssertionOrProcessingClock(field)) {
                continue;
            }
            var stamp = clocks.get(field);
            if (stamp != null) {
                var decision = check(field, stamp, cut, maximumUncertainty);
                if (!decision.eligible()) {
                    return decision;
                }
            }
        }
        if (hasContradictoryClockOrder()) {
            return new Decision(Reason.INVALID_CLOCK_ORDER, Optional.empty());
        }
        if (cut.validAt().isAfter(cut.decisionAt()) || valid.filter(window -> !window.contains(cut.validAt())).isPresent()) {
            return new Decision(Reason.OUTSIDE_VALIDITY, Optional.empty());
        }
        if (cut.use() == Use.EFFECTIVE_STATE && effective.filter(window -> window.contains(cut.validAt())).isEmpty()) {
            return new Decision(Reason.NOT_EFFECTIVE, Optional.empty());
        }
        return new Decision(Reason.ELIGIBLE, Optional.empty());
    }

    /** Internal conflict proof requires every mandatory clock even when an earlier gate decides exclusion. */
    public boolean hasRequiredBounds(Mode mode) {
        return requiredFields(mode).stream().allMatch(field -> {
            var stamp = clocks.get(field);
            return stamp != null && stamp.bounds().isPresent() && compatible(stamp.origin(), mode);
        });
    }

    public static Decision check(Field field, Stamp stamp, Cut cut, Duration maximumUncertainty) {
        var reason = Reason.ELIGIBLE;
        if (stamp.precision() == Precision.DATE_ONLY) {
            reason = Reason.INSUFFICIENT_PRECISION;
        } else if (stamp.bounds().isEmpty() || stamp.origin() == Origin.ESTIMATED) {
            reason = Reason.UNKNOWN_AVAILABILITY;
        } else if (!compatible(stamp.origin(), cut.mode())) {
            reason = Reason.INCOMPATIBLE_ORIGIN;
        } else {
            var bounds = stamp.bounds().orElseThrow();
            if (bounds.latest().isAfter(cut.decisionAt())) {
                reason = Reason.FUTURE;
            } else if (bounds.width().compareTo(maximumUncertainty) > 0) {
                reason = Reason.INSUFFICIENT_PRECISION;
            } else {
                var order = comparePositions(stamp.position(), cut.position());
                if (bounds.latest().equals(cut.decisionAt()) && order.orElse(0) >= 0) {
                    reason = Reason.ORDER_UNPROVEN;
                } else if (order.isPresent() && order.get() >= 0) {
                    reason = Reason.ORDER_NOT_BEFORE;
                }
            }
        }
        return new Decision(reason, reason == Reason.ELIGIBLE ? Optional.empty() : Optional.of(field));
    }

    /** A known cutoff exclusion is safe to omit from a historical revision view. */
    public boolean knownUnavailable(Decision rejection, Cut cut) {
        if (rejection.field().isEmpty() || hasContradictoryClockOrder()) {
            return false;
        }
        var stamp = clocks.get(rejection.field().orElseThrow());
        return switch (rejection.reason()) {
            case FUTURE -> stamp.bounds().orElseThrow().earliest().isAfter(cut.decisionAt());
            case ORDER_NOT_BEFORE, ORDER_UNPROVEN ->
                comparePositions(stamp.position(), cut.position()).filter(order -> order >= 0).isPresent();
            default -> false;
        };
    }

    private boolean hasContradictoryClockOrder() {
        for (int i = 0; i < PROCESSING_ORDER.size(); i++) {
            var later = PROCESSING_ORDER.get(i);
            if (SOURCE_ASSERTIONS.stream().anyMatch(earlier -> contradicts(earlier, later))) {
                return true;
            }
            for (int previous = 0; previous < i; previous++) {
                if (contradicts(PROCESSING_ORDER.get(previous), later)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean contradicts(Field earlier, Field later) {
        var left = clocks.get(earlier);
        var right = clocks.get(later);
        if (left == null || right == null || left.bounds().isEmpty() || right.bounds().isEmpty()) {
            return false;
        }
        return left.bounds().orElseThrow().earliest().isAfter(right.bounds().orElseThrow().latest())
                || comparePositions(left.position(), right.position()).filter(order -> order > 0).isPresent();
    }

    private static Optional<Integer> comparePositions(Optional<Position> earlier, Optional<Position> later) {
        return earlier.flatMap(left -> later
                .filter(right -> left.stream().equals(right.stream()))
                .map(right -> Long.compare(left.offset(), right.offset())));
    }

    private static boolean isAssertionOrProcessingClock(Field field) {
        return switch (field) {
            case SCHEDULED -> false;
            case OCCURRENCE, ACTUAL_RELEASE, SOURCE_PUBLICATION, SOURCE_REVISION, SOURCE_UPDATE,
                    PROVIDER_OBSERVATION, PROVIDER_UPDATE, RESPONSE_GENERATED, DISSEMINATION, RECEIPT, FIRST_OBSERVED, FIRST_KNOWN, CANDLE_START, CANDLE_END,
                    AVAILABILITY, QUALIFICATION, ASSESSMENT, PRODUCER_DURABLE, CONSUMER_DURABLE, SUPERSESSION, DISCOVERY -> true;
        };
    }

    private static boolean compatible(Origin origin, Mode mode) {
        return switch (mode) {
            case LIVE, HISTORICAL_REPLAY -> origin == Origin.CONTEMPORANEOUS;
            case SYNTHETIC -> origin == Origin.SYNTHETIC;
            case HISTORICAL_RESEARCH -> origin == Origin.CONTEMPORANEOUS || origin == Origin.RECONSTRUCTED;
        };
    }

    private static final List<Field> SOURCE_ASSERTIONS = List.of(Field.OCCURRENCE, Field.ACTUAL_RELEASE,
            Field.SOURCE_PUBLICATION, Field.SOURCE_REVISION, Field.SOURCE_UPDATE, Field.PROVIDER_OBSERVATION,
            Field.PROVIDER_UPDATE, Field.RESPONSE_GENERATED, Field.DISSEMINATION, Field.CANDLE_START, Field.CANDLE_END);
    private static final List<Field> PROCESSING_ORDER = List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN,
            Field.QUALIFICATION, Field.ASSESSMENT, Field.PRODUCER_DURABLE, Field.CONSUMER_DURABLE);
    private static final List<Field> SYNTHETIC_REQUIRED = List.of(
            Field.AVAILABILITY, Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION);
    private static final List<Field> DURABLE_REQUIRED = List.of(
            Field.AVAILABILITY, Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION,
            Field.PRODUCER_DURABLE, Field.CONSUMER_DURABLE);
    private static final List<Field> RESEARCH_REQUIRED = List.of(Field.AVAILABILITY);

    private static List<Field> requiredFields(Mode mode) {
        return switch (mode) {
            case SYNTHETIC -> SYNTHETIC_REQUIRED;
            case LIVE, HISTORICAL_REPLAY -> DURABLE_REQUIRED;
            case HISTORICAL_RESEARCH -> RESEARCH_REQUIRED;
        };
    }
}

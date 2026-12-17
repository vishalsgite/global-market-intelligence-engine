package com.zerored.gmie.research;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Separately qualified synthetic domestic outcomes, accessible only from the study layer. */
public final class HorizonOutcomes {
    static final MathContext MATH = MathContext.DECIMAL128;

    public enum Anchor { OCCURRENCE, PUBLICATION, INFORMATION }
    public enum Measure { PRICE, VOLATILITY, BASIS, LIQUIDITY }
    public enum Instrument { NIFTY_SPOT, NIFTY_FUTURE }
    public enum State { OBSERVED, OBSERVED_ZERO, PARTIAL, MISSING, INCOMPATIBLE, CONFLICT, UNAUTHORIZED,
        EXPIRED, TEMPORAL, CALENDAR_UNAVAILABLE, CLOSED, NO_EXACT_ENDPOINT, UNQUALIFIED_ANCHOR, AUTHORITY_UNAVAILABLE, CONTRACT_EXPIRED }
    public enum PathState { IMMEDIATE, DELAYED, CONTINUATION, REVERSAL, FLAT, UNAVAILABLE }

    public record Series(DatasetId dataset, String key, String definition, Instrument instrument, Measure measure,
            Observation.Unit unit, Optional<Instant> expiry) {
        public Series {
            key = identifier(key);
            definition = identifier(definition);
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(measure);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(expiry);
            if (!dataset.provider().synthetic() || !HistoricalReconstruction.outcomeDataset(dataset)
                    || instrument == Instrument.NIFTY_SPOT && expiry.isPresent()
                    || instrument == Instrument.NIFTY_FUTURE && expiry.isEmpty()
                    || measure == Measure.PRICE && unit != Observation.Unit.INDEX_POINTS) {
                throw new IllegalArgumentException("Outcome series must be an authorized synthetic NIFTY endpoint series");
            }
        }
        Category category() { return measure == Measure.PRICE ? Category.MARKET : Category.ECONOMIC; }
    }

    /** A bounded set of exact sampled editions supplied by the approved synthetic outcome fixture. */
    public record Track(Series series, List<Sample> samples) {
        public Track {
            Objects.requireNonNull(series);
            if (samples.isEmpty() || samples.size() > 256) throw new IllegalArgumentException("Invalid bounded outcome track");
            samples = samples.stream().sorted(Comparator.comparing(Sample::at).thenComparing(value ->
                    value.pointer().revision().revisionId().key())).toList();
            if (samples.stream().distinct().count() != samples.size()
                    || samples.stream().anyMatch(sample -> !sample.pointer().key().dataset().equals(series.dataset())
                        || sample.pointer().category() != series.category() || sample.pointer().role().isPresent()))
                throw new IllegalArgumentException("Invalid bounded outcome track");
        }
    }

    public record Sample(Instant at, EventEvidence.Pointer pointer) {
        public Sample { Objects.requireNonNull(at); Objects.requireNonNull(pointer); }
    }

    public record SchedulePolicy(String version, Optional<Duration> longerIntraday, Optional<Duration> immediateAt) {
        public SchedulePolicy {
            version = identifier(version);
            check(longerIntraday);
            check(immediateAt);
        }
        private static void check(Optional<Duration> interval) {
            if (interval.filter(value -> value.isNegative() || value.isZero() || value.compareTo(Duration.ofDays(1)) >= 0).isPresent())
                throw new IllegalArgumentException("Invalid research-only interval");
        }
    }

    public record Window(Instant from, Instant until, String startSession, String endSession, String calendarVersion,
            GlobalSession.Segment startSegment, Duration elapsedAtStart, boolean acrossClosure, boolean overnightGap) {
        public Window { if (!from.isBefore(until)) throw new IllegalArgumentException("Invalid outcome window"); }
    }
    public record Point(Instant at, BigDecimal value, String unit, HistoricalReconstruction.Evidence evidence) { }
    public record Excursion(BigDecimal maximum, BigDecimal minimum, int observedPoints) { }
    public record Result(State state, Series series, Anchor anchor, Optional<Instant> anchorEvidence,
            Optional<Window> window, Optional<Point> start, Optional<Point> end, Optional<BigDecimal> movement,
            Optional<BigDecimal> simpleReturn, PathState path, Optional<Excursion> excursion, Optional<OutcomeAuthority.Proof> authority) { }
    private record Plan(State state, Optional<Window> window) { }
    private record Read(State state, Optional<Point> point) { }
    private record Path(PathState state, Optional<Excursion> excursion) { }

    private final SchedulePolicy policy;
    private final Map<EventEvidence.Key, EventEvidence> readers;
    private final Optional<OutcomeAuthority.Registry> authority;

    public HorizonOutcomes(SchedulePolicy policy, List<EventEvidence> readers) {
        this(policy, readers, Optional.empty());
    }

    public HorizonOutcomes(SchedulePolicy policy, List<EventEvidence> readers, Optional<OutcomeAuthority.Registry> authority) {
        this.authority = Objects.requireNonNull(authority);
        this.policy = Objects.requireNonNull(policy);
        if (readers.isEmpty() || readers.size() > 32 || readers.stream().map(EventEvidence::key)
                .map(EventEvidence.Key::dataset).anyMatch(dataset -> !HistoricalReconstruction.outcomeDataset(dataset)))
            throw new IllegalArgumentException("Outcome readers must be in their own bounded fixture lane");
        this.readers = readers.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(EventEvidence::key, reader -> reader));
    }

    String version() { return policy.version(); }

    Result measure(HistoricalReconstruction.Manifest manifest, Track track, Anchor anchor, Optional<String> selectedEvent, Cut outcomeCut) {
        var source = readers.get(new EventEvidence.Key(track.series().dataset(), track.series().category()));
        var windows = anchor == Anchor.INFORMATION ? Optional.of(manifest.decision().decisionAt()) : descriptive(manifest, selectedEvent, anchor);
        if (windows.isEmpty()) return unavailable(State.UNQUALIFIED_ANCHOR, track.series(), anchor, Optional.empty(), Optional.empty());
        var plan = plan(manifest, windows.orElseThrow(), anchor);
        if (plan.window().isEmpty()) return unavailable(plan.state(), track.series(), anchor, windows, Optional.empty());
        var window = plan.window().orElseThrow();
        if (source == null) return unavailable(State.MISSING, track.series(), anchor, windows, plan.window());
        if (!window.until().isBefore(outcomeCut.decisionAt()))
            return unavailable(State.TEMPORAL, track.series(), anchor, windows, plan.window());
        var qualified = authority.map(registry -> registry.qualify(track.series(), source.schema(), manifest, window))
                .orElseGet(() -> new OutcomeAuthority.Qualification(State.AUTHORITY_UNAVAILABLE, Optional.empty()));
        if (qualified.proof().isEmpty()) return unavailable(qualified.state(), track.series(), anchor, windows, plan.window());
        var proof = qualified.proof().orElseThrow();
        if (proof.definition().series().expiry().filter(expiry -> !window.until().isBefore(expiry)).isPresent())
            return unavailable(State.CONTRACT_EXPIRED, track.series(), anchor, windows, plan.window());

        var start = read(track, window.from(), outcomeCut, source, window.overnightGap(), proof.definition());
        var end = read(track, window.until(), outcomeCut, source, false, proof.definition());
        if (start.point().isEmpty() || end.point().isEmpty()) {
            var state = failed(start, end);
            return new Result(state, track.series(), anchor, windows, plan.window(), start.point(), end.point(),
                    Optional.empty(), Optional.empty(), PathState.UNAVAILABLE, Optional.empty(), qualified.proof());
        }
        var movement = end.point().orElseThrow().value().subtract(start.point().orElseThrow().value());
        var simpleReturn = track.series().measure() == Measure.PRICE
                ? Optional.of(movement.divide(start.point().orElseThrow().value(), MATH)) : Optional.<BigDecimal>empty();
        var path = path(track, window, outcomeCut, source, start.point().orElseThrow(), end.point().orElseThrow(), movement, proof.definition());
        return new Result(movement.signum() == 0 ? State.OBSERVED_ZERO : State.OBSERVED, track.series(), anchor, windows,
                plan.window(), start.point(), end.point(), Optional.of(movement), simpleReturn, path.state(), path.excursion(), qualified.proof());
    }

    private static Optional<Instant> descriptive(HistoricalReconstruction.Manifest manifest, Optional<String> selected, Anchor anchor) {
        if (selected.isEmpty()) return Optional.empty();
        var id = selected.orElseThrow();
        var clock = anchor == Anchor.OCCURRENCE ? TemporalEvidence.Field.OCCURRENCE : TemporalEvidence.Field.SOURCE_PUBLICATION;
        var eventTimes = manifest.events().stream().filter(event -> event.canonical().equals(id)
                && event.state() == EventModel.EvidenceState.QUALIFIED).flatMap(event -> event.claims().stream())
                .flatMap(claim -> claim.evidence().stream()).flatMap(value -> value.clock(clock).stream())
                .flatMap(value -> value.bounds().stream());
        var newsTimes = manifest.news().stream().flatMap(item -> item.events().stream()).filter(event -> event.economicId().equals(id)
                && (event.state() == ConsumerContract.EventState.QUALIFIED || event.state() == ConsumerContract.EventState.CORRECTION))
                .flatMap(event -> event.findings().stream()).flatMap(finding -> anchor == Anchor.OCCURRENCE
                        ? java.util.stream.Stream.of(new TemporalEvidence.Bounds(finding.timing().occurrence().from(), finding.timing().occurrence().through()))
                        : finding.timing().originalPublication().stream());
        var times = java.util.stream.Stream.concat(eventTimes, newsTimes).distinct().toList();
        if (times.size() != 1 || !times.getFirst().earliest().equals(times.getFirst().latest())) return Optional.empty();
        return Optional.of(times.getFirst().earliest());
    }

    private Plan plan(HistoricalReconstruction.Manifest manifest, Instant selected, Anchor anchor) {
        var calendar = manifest.calendar().orElse(null);
        if (calendar == null || !calendar.coverage().contains(selected)) return new Plan(State.CALENDAR_UNAVAILABLE, Optional.empty());
        var sessions = calendar.sessions().stream().filter(value -> value.segment() == GlobalSession.Segment.REGULAR
                || value.segment() == GlobalSession.Segment.SPECIAL).sorted(Comparator.comparing(HorizonOutcomes::open)).toList();
        var active = sessions.stream().filter(session -> session.window().orElseThrow().contains(selected)).toList();
        var research = manifest.horizon() instanceof EventModel.Research horizon ? horizon.window() : null;
        if (active.isEmpty() && research == GmieProperties.ResearchWindow.NEXT_SESSION_OPEN && anchor != Anchor.INFORMATION) {
            var previous = sessions.stream().filter(session -> !close(session).isAfter(selected)).reduce((first, second) -> second);
            var next = sessions.stream().filter(session -> open(session).isAfter(selected)).findFirst();
            if (previous.isPresent() && next.isPresent())
                return window(calendar, previous.orElseThrow(), next.orElseThrow(), close(previous.orElseThrow()), open(next.orElseThrow()), true);
        }
        if (active.size() != 1) return new Plan(active.isEmpty() ? State.CLOSED : State.CONFLICT, Optional.empty());
        var start = active.getFirst();
        if (manifest.horizon() instanceof EventModel.Forecast horizon)
            return window(calendar, start, start, selected, selected.plus(Duration.ofMinutes(horizon.minutes())), false);
        return switch (research) {
            case LONGER_INTRADAY -> policy.longerIntraday().map(amount -> window(calendar, start, start, selected, selected.plus(amount), false))
                    .orElseGet(() -> new Plan(State.NO_EXACT_ENDPOINT, Optional.empty()));
            case REMAINING_SESSION -> window(calendar, start, start, selected, close(start), false);
            case NEXT_SESSION_OPEN, ONE_TRADING_DAY -> {
                // Exchange-days and venue are taken from the cutoff-qualified calendar, including holiday gaps.
                var next = sessions.stream().filter(candidate -> candidate.venue().equals(start.venue())
                        && candidate.sessionDate().isAfter(start.sessionDate())).findFirst();
                if (next.isEmpty()) yield new Plan(State.CALENDAR_UNAVAILABLE, Optional.empty());
                var end = next.orElseThrow();
                var endpoint = research == GmieProperties.ResearchWindow.NEXT_SESSION_OPEN ? open(end)
                        : open(end).plus(Duration.between(open(start), selected));
                yield window(calendar, start, end, selected, endpoint, false);
            }
        };
    }

    private static Plan window(HistoricalReconstruction.Calendar calendar, GlobalSession start, GlobalSession end,
            Instant from, Instant until, boolean gap) {
        if (!start.venue().equals(end.venue()) || !start.calendarVersion().equals(end.calendarVersion())
                || !calendar.coverage().contains(until)) return new Plan(State.CALENDAR_UNAVAILABLE, Optional.empty());
        if (!until.isAfter(from) || until.isAfter(close(end))) return new Plan(State.NO_EXACT_ENDPOINT, Optional.empty());
        return new Plan(State.OBSERVED, Optional.of(new Window(from, until, start.id(), end.id(), start.calendarVersion(),
                start.segment(), Duration.between(open(start), from), !start.id().equals(end.id()), gap)));
    }

    private static Instant open(GlobalSession session) { return session.window().orElseThrow().from(); }
    private static Instant close(GlobalSession session) { return session.window().orElseThrow().until(); }

    private static Read read(Track track, Instant timestamp, Cut cut, EventEvidence reader, boolean closeOnly,
            OutcomeAuthority.Definition authority) {
        var samples = track.samples().stream().filter(value -> value.at().equals(timestamp)).toList();
        if (samples.isEmpty()) return new Read(State.NO_EXACT_ENDPOINT, Optional.empty());
        var points = new ArrayList<Point>();
        var failure = State.MISSING;
        for (var sample : samples) {
            var result = reader.readAt(sample.pointer(), cut);
            if (result.status() != EventEvidence.Status.AVAILABLE) {
                failure = switch (result.status()) {
                    case UNAUTHORIZED -> State.UNAUTHORIZED;
                    case EXPIRED -> State.EXPIRED;
                    case TEMPORAL, STALE -> State.TEMPORAL;
                    case SUPERSEDED, OTHER_EDITION -> failure;
                    case IDENTITY_CONFLICT, UNRESOLVED -> State.CONFLICT;
                    case INCOMPATIBLE, WITHDRAWAL -> State.INCOMPATIBLE;
                    default -> State.MISSING;
                };
                if (Set.of(State.CONFLICT, State.UNAUTHORIZED, State.EXPIRED, State.INCOMPATIBLE).contains(failure))
                    return new Read(failure, Optional.empty());
                continue;
            }
            var observation = result.observation().orElseThrow();
            var value = HistoricalReconstruction.quantity(observation).filter(quantity ->
                    quantity.series().equals(authority.series().key()) && quantity.unit().equals(authority.series().unit().name()));
            var timestampProof = Optional.ofNullable(observation.temporal().clocks().get(TemporalEvidence.Field.PROVIDER_OBSERVATION))
                    .flatMap(TemporalEvidence.Stamp::bounds).filter(bounds -> bounds.earliest().equals(timestamp) && bounds.latest().equals(timestamp));
            if (value.isEmpty() || timestampProof.isEmpty() || observation.coverage() != Observation.Coverage.OBSERVED
                    || observation.provenance().filter(item -> item.schemaVersion().equals(authority.schema())).isEmpty()
                    || !observation.quality().findings().isEmpty()
                    || (track.series().measure() == Measure.PRICE && (!(observation.value().orElseThrow() instanceof Observation.MarketValue quote)
                            || !authority.priceBases().contains(quote.basis())
                            || quote.basis() != (closeOnly ? Observation.PriceBasis.VERIFIED_CLOSE : Observation.PriceBasis.OBSERVATION)
                            || quote.value().signum() <= 0))
                    || (track.series().measure() != Measure.PRICE && !(observation.value().orElseThrow() instanceof Observation.EconomicValue))) {
                return new Read(State.INCOMPATIBLE, Optional.empty());
            }
            var numeric = value.orElseThrow();
            points.add(new Point(timestamp, numeric.value(), numeric.unit(), HistoricalReconstruction.evidence(result)));
        }
        if (points.size() != 1) return new Read(points.isEmpty() ? failure : State.CONFLICT, Optional.empty());
        return new Read(State.OBSERVED, Optional.of(points.getFirst()));
    }

    private static State failed(Read start, Read end) {
        for (var failure : List.of(State.CONFLICT, State.UNAUTHORIZED, State.INCOMPATIBLE, State.EXPIRED, State.TEMPORAL)) {
            if (start.state() == failure || end.state() == failure) return failure;
        }
        if (start.point().isPresent() || end.point().isPresent()) return State.PARTIAL;
        return start.state() == State.NO_EXACT_ENDPOINT || end.state() == State.NO_EXACT_ENDPOINT ? State.NO_EXACT_ENDPOINT : State.MISSING;
    }

    private Path path(Track track, Window window, Cut cut, EventEvidence source, Point start, Point end, BigDecimal movement,
            OutcomeAuthority.Definition authority) {
        if (window.acrossClosure() || policy.immediateAt().isEmpty()) return new Path(PathState.UNAVAILABLE, Optional.empty());
        var intermediate = window.from().plus(policy.immediateAt().orElseThrow());
        if (!intermediate.isBefore(window.until())) return new Path(PathState.UNAVAILABLE, Optional.empty());
        var earlier = read(track, intermediate, cut, source, false, authority);
        if (earlier.point().isEmpty()) return new Path(PathState.UNAVAILABLE, Optional.empty());
        var response = earlier.point().orElseThrow().value().subtract(start.value());
        var following = end.value().subtract(earlier.point().orElseThrow().value());
        PathState kind;
        if (response.signum() == 0) kind = movement.signum() == 0 ? PathState.FLAT : PathState.DELAYED;
        else if (following.signum() == 0) kind = PathState.IMMEDIATE;
        else kind = following.signum() == response.signum() ? PathState.CONTINUATION : PathState.REVERSAL;
        return new Path(kind, Optional.of(new Excursion(BigDecimal.ZERO.max(response).max(movement),
                BigDecimal.ZERO.min(response).min(movement), 3)));
    }

    private static Result unavailable(State state, Series series, Anchor anchor, Optional<Instant> time, Optional<Window> window) {
        return new Result(state, series, anchor, time, window, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), PathState.UNAVAILABLE, Optional.empty(), Optional.empty());
    }
}

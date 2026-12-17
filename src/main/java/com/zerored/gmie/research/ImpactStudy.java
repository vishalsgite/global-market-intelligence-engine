package com.zerored.gmie.research;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.research.HorizonOutcomes.MATH;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Deterministic descriptive fixture study. S3 retains ownership of target and feature construction. */
public final class ImpactStudy {
    public static final String VERSION = "fixture-impact-study-v2";
    public enum Cohort { EVENT, MONITORED_CONTROL, COVERAGE_UNAVAILABLE, HISTORICAL_VIEW_UNAVAILABLE }
    public enum Split { TRAINING, VALIDATION, LOCKED_HOLDOUT, OUTSIDE }
    public enum Inclusion { ELIGIBLE, DESCRIPTIVE_ONLY, OUTSIDE, UNQUALIFIED, CLUSTER_SPANS_SPLITS, PURGED, EMBARGOED,
        FREEZE_UNAVAILABLE, OUTCOME_UNAVAILABLE_AT_FREEZE }
    public enum State { COMPLETE, SUPPORT_CHANGED }
    public enum Support { DESCRIPTIVE, INSUFFICIENT_INDEPENDENT_CONTROLS, UNAVAILABLE }
    public enum Empirical { UNAVAILABLE }

    public record Protocol(String version, Instant trainingFrom, Instant validationFrom, Instant holdoutFrom, Instant holdoutUntil,
            Duration embargo, String embargoRationale, Set<HistoricalReconstruction.Family> quietFamilies,
            int minimumIndependentControls, Cut trainingFreeze, Cut validationFreeze) {
        public Protocol(String version, Instant trainingFrom, Instant validationFrom, Instant holdoutFrom, Instant holdoutUntil,
                Duration embargo, String embargoRationale, Set<HistoricalReconstruction.Family> quietFamilies, int minimumIndependentControls) {
            this(version, trainingFrom, validationFrom, holdoutFrom, holdoutUntil, embargo, embargoRationale, quietFamilies,
                    minimumIndependentControls, cutoff(validationFrom), cutoff(holdoutFrom));
        }

        public Protocol {
            version = identifier(version);
            embargoRationale = identifier(embargoRationale);
            quietFamilies = Set.copyOf(quietFamilies);
            Objects.requireNonNull(embargo);
            HistoricalReconstruction.knowledgeCut(trainingFreeze);
            HistoricalReconstruction.knowledgeCut(validationFreeze);
            if (!trainingFrom.isBefore(validationFrom) || !validationFrom.isBefore(holdoutFrom) || !holdoutFrom.isBefore(holdoutUntil)
                    || embargo.isNegative() || embargo.compareTo(Duration.between(validationFrom, holdoutFrom)) >= 0
                    || embargo.compareTo(Duration.between(holdoutFrom, holdoutUntil)) >= 0
                    || !trainingFreeze.decisionAt().isAfter(trainingFrom) || trainingFreeze.decisionAt().isAfter(validationFrom)
                    || !validationFreeze.decisionAt().isAfter(validationFrom) || validationFreeze.decisionAt().isAfter(holdoutFrom)
                    || quietFamilies.isEmpty() || minimumIndependentControls < 1 || minimumIndependentControls > 128)
                throw new IllegalArgumentException("Invalid chronological fixture study protocol");
        }
        Split split(Instant cut) {
            if (cut.isBefore(trainingFrom) || !cut.isBefore(holdoutUntil)) return Split.OUTSIDE;
            if (cut.isBefore(validationFrom)) return Split.TRAINING;
            return cut.isBefore(holdoutFrom) ? Split.VALIDATION : Split.LOCKED_HOLDOUT;
        }
        TemporalEvidence.Window interval(Split split) {
            return switch (split) {
                case TRAINING -> new TemporalEvidence.Window(trainingFrom, validationFrom);
                case VALIDATION -> new TemporalEvidence.Window(validationFrom, holdoutFrom);
                case LOCKED_HOLDOUT -> new TemporalEvidence.Window(holdoutFrom, holdoutUntil);
                case OUTSIDE -> throw new IllegalArgumentException("No interval outside study");
            };
        }
    }

    public record Request(HorizonOutcomes.Track outcomes, HorizonOutcomes.Anchor anchor, Optional<String> event, Cut outcomeCut,
            Optional<Cut> holdoutEvaluation) {
        public Request(HorizonOutcomes.Track outcomes, HorizonOutcomes.Anchor anchor, Optional<String> event, Cut outcomeCut) {
            this(outcomes, anchor, event, outcomeCut, Optional.of(outcomeCut));
        }

        public Request {
            Objects.requireNonNull(outcomes);
            Objects.requireNonNull(anchor);
            event = event.map(com.zerored.gmie.source.SourceCatalog::identifier);
            HistoricalReconstruction.knowledgeCut(outcomeCut);
            holdoutEvaluation.ifPresent(cut -> {
                HistoricalReconstruction.knowledgeCut(cut);
                if (!reached(cut, outcomeCut)) throw new IllegalArgumentException("Holdout cutoff exceeds the authorized observation cut");
            });
            if (anchor != HorizonOutcomes.Anchor.INFORMATION && event.isEmpty()) throw new IllegalArgumentException("Exact event anchor required");
        }
    }

    public record FrozenLabel(String id, Cut cutoff, HorizonOutcomes.Result outcome) { }

    public record Row(String manifest, Cut decision, EventModel.Horizon horizon, Cohort cohort, List<String> events, String block,
            Optional<Instant> latestSupportingAvailability, Split split, Inclusion inclusion, HorizonOutcomes.Result outcome,
            Optional<Cut> labelCut, Optional<HorizonOutcomes.State> labelState, Optional<FrozenLabel> label) {
        public Row { events = List.copyOf(events); }
    }
    public record Pair(String manifest, Cut decision, EventModel.Horizon horizon, HorizonOutcomes.Series series,
            HorizonOutcomes.Window target, FrozenLabel label, Set<HistoricalReconstruction.Family> domestic,
            Set<HistoricalReconstruction.Family> augmented, List<HistoricalReconstruction.FamilyCoverage> coverage) {
        public Pair {
            domestic = Set.copyOf(domestic);
            augmented = Set.copyOf(augmented);
            coverage = List.copyOf(coverage);
        }
        public Set<HistoricalReconstruction.Family> without(HistoricalReconstruction.Family group) {
            return augmented.stream().filter(family -> family != group).collect(Collectors.toUnmodifiableSet());
        }
    }
    public record Comparison(String manifest, Optional<BigDecimal> observed, Optional<BigDecimal> expected,
            Optional<BigDecimal> abnormal, int independentControls, Support support) { }
    public record Scale(int independentTrainingBlocks, BigDecimal mean, Optional<BigDecimal> populationDeviation) { }
    public record Count(Split split, int eligibleRows, int independentBlocks, int independentEventBlocks, int independentControlBlocks) { }
    public record Result(String id, String protocol, String outcomePolicy, State state, List<Row> rows, List<Pair> pairs,
            Map<String, Scale> trainingScales, List<Comparison> comparisons, List<Count> counts, Empirical inference) {
        public Result {
            rows = List.copyOf(rows);
            pairs = List.copyOf(pairs);
            trainingScales = Collections.unmodifiableMap(new TreeMap<>(trainingScales));
            comparisons = List.copyOf(comparisons);
            counts = List.copyOf(counts);
        }
    }

    private record Candidate(HistoricalReconstruction.Manifest manifest, Cohort cohort, List<String> eventIds,
            HorizonOutcomes.Result outcome, Split split) { }

    private final Protocol protocol;
    private final HorizonOutcomes outcomes;

    public ImpactStudy(Protocol protocol, HorizonOutcomes outcomes) {
        this.protocol = Objects.requireNonNull(protocol);
        this.outcomes = Objects.requireNonNull(outcomes);
    }

    public Result evaluate(HistoricalReconstruction.Population features, Request request) {
        Objects.requireNonNull(features);
        if (!features.stillQualified()) return changed(request);
        var first = study(features, request);
        var check = study(features, request);
        return first.equals(check) && features.stillQualified() ? first : changed(request);
    }

    private Result study(HistoricalReconstruction.Population population, Request request) {
        var candidates = new ArrayList<Candidate>();
        var keyed = new LinkedHashMap<String, HistoricalReconstruction.Manifest>();
        for (var manifest : population.cuts()) {
            keyed.put(manifest.id(), manifest);
            var active = eventIds(manifest);
            var cohort = cohort(manifest, active);
            // Failed historical pins disclose neither features nor outcomes.
            var outcome = manifest.state() == HistoricalReconstruction.State.AVAILABLE
                    ? outcomes.measure(manifest, request.outcomes(), request.anchor(), request.event(), request.outcomeCut())
                    : new HorizonOutcomes.Result(HorizonOutcomes.State.MISSING, request.outcomes().series(),
                            request.anchor(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                            Optional.empty(), Optional.empty(), HorizonOutcomes.PathState.UNAVAILABLE, Optional.empty(), Optional.empty());
            candidates.add(new Candidate(manifest, cohort, active, outcome, protocol.split(manifest.decision().decisionAt())));
        }
        var components = independentBlocks(candidates);
        var rows = new ArrayList<Row>();
        for (int i = 0; i < candidates.size(); i++) {
            var candidate = candidates.get(i);
            var cluster = components.get(i);
            var split = candidate.split();
            var reason = inclusion(candidate, cluster, request.anchor());
            var freeze = reason == Inclusion.ELIGIBLE ? labelCut(split, request) : Optional.<Cut>empty();
            var frozen = freeze.map(cut -> cut.equals(request.outcomeCut()) ? candidate.outcome()
                    : outcomes.measure(candidate.manifest(), request.outcomes(), request.anchor(), request.event(), cut));
            if (reason == Inclusion.ELIGIBLE && freeze.isEmpty()) reason = Inclusion.FREEZE_UNAVAILABLE;
            if (reason == Inclusion.ELIGIBLE && frozen.flatMap(HorizonOutcomes.Result::movement).isEmpty())
                reason = Inclusion.OUTCOME_UNAVAILABLE_AT_FREEZE;
            var label = reason == Inclusion.ELIGIBLE ? Optional.of(frozenLabel(candidate, freeze.orElseThrow(), frozen.orElseThrow()))
                    : Optional.<FrozenLabel>empty();
            var block = versionedSourceKey("fixture-study-block-v1", cluster.stream().map(value -> value.manifest().id())
                    .sorted().toArray(String[]::new));
            rows.add(new Row(candidate.manifest().id(), candidate.manifest().decision(), candidate.manifest().horizon(),
                    candidate.cohort(), candidate.eventIds(), block, informationTime(candidate), split, reason, candidate.outcome(),
                    freeze, frozen.map(HorizonOutcomes.Result::state), label));
        }
        var pairs = rows.stream().filter(ImpactStudy::included).map(row -> pair(row, keyed.get(row.manifest()))).toList();
        var scales = fit(rows, keyed);
        var comparisons = rows.stream().filter(row -> row.cohort() == Cohort.EVENT).map(row -> compare(row, rows, keyed, request)).toList();
        var counts = java.util.Arrays.stream(Split.values()).filter(split -> split != Split.OUTSIDE).map(split -> count(split, rows)).toList();
        return result(request, State.COMPLETE, rows, pairs, scales, comparisons, counts);
    }

    private static List<String> eventIds(HistoricalReconstruction.Manifest manifest) {
        var active = new TreeSet<String>();
        manifest.events().stream().filter(event -> event.state() == EventModel.EvidenceState.QUALIFIED && inScope(event, manifest.effective()))
                .map(HistoricalReconstruction.Event::canonical).forEach(active::add);
        manifest.news().stream().flatMap(item -> item.events().stream())
                .filter(event -> event.state() == ConsumerContract.EventState.QUALIFIED || event.state() == ConsumerContract.EventState.CORRECTION)
                .forEach(event -> {
                    active.add(event.economicId());
                    event.previousEconomicId().ifPresent(active::add);
                });
        return List.copyOf(active);
    }

    private static Optional<Instant> informationTime(Candidate candidate) {
        var events = candidate.eventIds();
        var structured = candidate.manifest().events().stream().filter(event -> events.contains(event.canonical()))
                .flatMap(event -> event.claims().stream()).flatMap(claim -> claim.evidence().stream())
                .flatMap(value -> java.util.stream.Stream.concat(value.committed().stream(), value.clock(TemporalEvidence.Field.AVAILABILITY)
                        .flatMap(HistoricalReconstruction.Clock::bounds).map(TemporalEvidence.Bounds::latest).stream()));
        var news = candidate.manifest().news().stream().filter(item -> item.events().stream().anyMatch(event -> events.contains(event.economicId())))
                .flatMap(item -> java.util.stream.Stream.concat(item.consumerAvailability().map(ConsumerContract.ConsumerAvailability::availableAt).stream(),
                        item.events().stream().filter(event -> events.contains(event.economicId())).flatMap(event -> event.findings().stream())
                                .map(finding -> finding.timing().available().latest())));
        return java.util.stream.Stream.concat(structured, news).max(Instant::compareTo);
    }

    private static boolean inScope(HistoricalReconstruction.Event event, com.zerored.gmie.constituent.ConstituentPlan.EventSpan scope) {
        var clocks = event.claims().stream().flatMap(claim -> claim.evidence().stream()).flatMap(evidence ->
                evidence.clock(TemporalEvidence.Field.OCCURRENCE).or(() -> evidence.clock(TemporalEvidence.Field.SOURCE_PUBLICATION)).stream())
                .flatMap(clock -> clock.bounds().stream()).toList();
        // Unknown occurrence cannot establish a quiet window.
        return clocks.isEmpty() || clocks.stream().anyMatch(clock -> !clock.latest().isBefore(scope.from()) && !clock.earliest().isAfter(scope.through()));
    }

    private Cohort cohort(HistoricalReconstruction.Manifest manifest, List<String> active) {
        if (manifest.state() != HistoricalReconstruction.State.AVAILABLE) return Cohort.HISTORICAL_VIEW_UNAVAILABLE;
        if (!active.isEmpty()) return Cohort.EVENT;
        var confirmed = manifest.coverage().stream().filter(coverage -> coverage.state() == HistoricalReconstruction.Availability.CONFIRMED_NO_NEWS)
                .map(HistoricalReconstruction.FamilyCoverage::family).collect(Collectors.toSet());
        boolean blocked = manifest.news().stream().flatMap(item -> item.events().stream()).anyMatch(event ->
                event.state() == ConsumerContract.EventState.CONFLICT || event.state() == ConsumerContract.EventState.UNRESOLVED_REPLACEMENT);
        return confirmed.containsAll(protocol.quietFamilies()) && !blocked ? Cohort.MONITORED_CONTROL : Cohort.COVERAGE_UNAVAILABLE;
    }

    /** Connected components preserve dependency through shared events, sessions or overlapping labels. */
    private static List<List<Candidate>> independentBlocks(List<Candidate> candidates) {
        var parents = new int[candidates.size()];
        java.util.Arrays.setAll(parents, i -> i);
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = 0; j < i; j++) {
                if (related(candidates.get(i), candidates.get(j))) parents[root(parents, i)] = root(parents, j);
            }
        }
        var groups = new TreeMap<Integer, List<Candidate>>();
        for (int i = 0; i < candidates.size(); i++) groups.computeIfAbsent(root(parents, i), ignored -> new ArrayList<>()).add(candidates.get(i));
        return java.util.stream.IntStream.range(0, candidates.size()).mapToObj(i -> groups.get(root(parents, i))).toList();
    }

    private static int root(int[] parents, int i) {
        while (parents[i] != i) i = parents[i];
        return i;
    }

    private static boolean related(Candidate left, Candidate right) {
        if (left.eventIds().stream().anyMatch(right.eventIds()::contains)) return true;
        return left.outcome().window().flatMap(a -> right.outcome().window().map(b ->
                a.startSession().equals(b.startSession()) || (!a.until().isBefore(b.from()) && !b.until().isBefore(a.from())))).orElse(false);
    }

    private Inclusion inclusion(Candidate candidate, List<Candidate> cluster, HorizonOutcomes.Anchor anchor) {
        if (anchor != HorizonOutcomes.Anchor.INFORMATION)
            return candidate.outcome().movement().isPresent() ? Inclusion.DESCRIPTIVE_ONLY : Inclusion.UNQUALIFIED;
        var split = candidate.split();
        if (split == Split.OUTSIDE) return Inclusion.OUTSIDE;
        if (cluster.stream().map(Candidate::split).distinct().count() > 1) return Inclusion.CLUSTER_SPANS_SPLITS;
        if (candidate.outcome().window().isEmpty() || candidate.cohort() == Cohort.HISTORICAL_VIEW_UNAVAILABLE) return Inclusion.UNQUALIFIED;
        var window = candidate.outcome().window().orElseThrow();
        if (!window.from().equals(candidate.manifest().decision().decisionAt()) || window.overnightGap()) return Inclusion.UNQUALIFIED;
        var interval = protocol.interval(split);
        if (!interval.contains(window.from()) || !interval.contains(window.until())) return Inclusion.PURGED;
        if (split != Split.TRAINING && (window.from().isBefore(interval.from().plus(protocol.embargo()))
                || candidate.manifest().decision().decisionAt().isBefore(interval.from().plus(protocol.embargo())))) return Inclusion.EMBARGOED;
        return Inclusion.ELIGIBLE;
    }

    private Optional<Cut> labelCut(Split split, Request request) {
        var cutoff = switch (split) {
            case TRAINING -> Optional.of(protocol.trainingFreeze());
            case VALIDATION -> Optional.of(protocol.validationFreeze());
            case LOCKED_HOLDOUT -> request.holdoutEvaluation();
            case OUTSIDE -> Optional.<Cut>empty();
        };
        return cutoff.filter(value -> reached(value, request.outcomeCut()));
    }

    private static Cut cutoff(Instant value) {
        return new Cut(value, value, TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
    }

    private static boolean reached(Cut freeze, Cut asOf) {
        return freeze.equals(asOf) || TemporalEvidence.check(TemporalEvidence.Field.AVAILABILITY,
                TemporalEvidence.Stamp.exact(freeze.decisionAt(), TemporalEvidence.Origin.SYNTHETIC, "research-freeze", freeze.position()),
                asOf, Duration.ZERO).eligible();
    }

    private FrozenLabel frozenLabel(Candidate candidate, Cut cut, HorizonOutcomes.Result view) {
        return new FrozenLabel(versionedSourceKey("fixture-frozen-label-v1", protocol.version(), outcomes.version(),
                candidate.manifest().id(), candidate.split().name(), cut.toString(), view.toString()), cut, view);
    }

    private static boolean included(Row row) { return row.label().isPresent(); }

    private static Pair pair(Row row, HistoricalReconstruction.Manifest manifest) {
        // Calendar position is an admissible domestic baseline input. All paired lanes share the exact target and cut.
        var domestic = Set.of(HistoricalReconstruction.Family.DOMESTIC);
        var augmented = EnumSet.copyOf(domestic);
        manifest.coverage().stream().filter(value -> value.state() == HistoricalReconstruction.Availability.QUALIFIED
                || value.state() == HistoricalReconstruction.Availability.PARTIAL).map(HistoricalReconstruction.FamilyCoverage::family).forEach(augmented::add);
        var label = row.label().orElseThrow();
        return new Pair(row.manifest(), row.decision(), row.horizon(), label.outcome().series(), label.outcome().window().orElseThrow(),
                label, domestic, augmented, manifest.coverage());
    }

    private static Map<String, Scale> fit(List<Row> rows, Map<String, HistoricalReconstruction.Manifest> manifests) {
        var values = new TreeMap<String, Map<String, BigDecimal>>();
        rows.stream().filter(row -> included(row) && row.split() == Split.TRAINING).forEach(row -> {
            var manifest = manifests.get(row.manifest());
            manifest.context().forEach(cell -> cell.value().ifPresent(value -> add(values,
                    cell.family() + ":" + cell.cell() + ":" + value.series() + ":" + value.unit(), row.block(), value.value())));
            manifest.surprises().forEach(surprise -> add(values, "SURPRISE:" + surprise.kind() + ":"
                    + surprise.value().series() + ":" + surprise.value().unit(), row.block(), surprise.value().value()));
        });
        var result = new TreeMap<String, Scale>();
        values.forEach((key, byBlock) -> {
            var observations = byBlock.values();
            var mean = mean(observations);
            var dispersion = mean(observations.stream().map(value -> value.subtract(mean, MATH).pow(2, MATH)).toList());
            result.put(key, new Scale(observations.size(), mean, dispersion.signum() == 0
                    ? Optional.empty() : Optional.of(dispersion.sqrt(MATH))));
        });
        return result;
    }

    private static void add(Map<String, Map<String, BigDecimal>> values, String feature, String block, BigDecimal number) {
        values.computeIfAbsent(feature, ignored -> new TreeMap<>()).putIfAbsent(block, number);
    }

    private Comparison compare(Row row, List<Row> rows, Map<String, HistoricalReconstruction.Manifest> manifests, Request request) {
        var observed = response(row);
        if (!included(row) || observed.isEmpty()) return new Comparison(row.manifest(), observed, Optional.empty(), Optional.empty(), 0, Support.UNAVAILABLE);
        var controls = new TreeMap<String, BigDecimal>();
        rows.stream().filter(candidate -> included(candidate) && candidate.split() == Split.TRAINING
                && candidate.cohort() == Cohort.MONITORED_CONTROL && !candidate.block().equals(row.block())
                && candidate.horizon().equals(row.horizon()) && candidate.outcome().series().equals(row.outcome().series())
                && sameCalendarPosition(candidate, row) && usableControl(candidate, row.decision(), manifests.get(candidate.manifest()), request))
                .forEach(control -> response(control).ifPresent(value -> controls.putIfAbsent(control.block(), value)));
        if (controls.size() < protocol.minimumIndependentControls())
            return new Comparison(row.manifest(), observed, Optional.empty(), Optional.empty(), controls.size(), Support.INSUFFICIENT_INDEPENDENT_CONTROLS);
        var expected = mean(controls.values());
        return new Comparison(row.manifest(), observed, Optional.of(expected),
                Optional.of(observed.orElseThrow().subtract(expected, MATH)), controls.size(), Support.DESCRIPTIVE);
    }

    private boolean usableControl(Row control, Cut comparison, HistoricalReconstruction.Manifest manifest, Request request) {
        var label = control.label().orElseThrow();
        if (reached(label.cutoff(), comparison)) return true;
        var earlier = outcomes.measure(manifest, request.outcomes(), request.anchor(), request.event(), comparison);
        return earlier.movement().isPresent() && earlier.start().equals(label.outcome().start())
                && earlier.end().equals(label.outcome().end()) && earlier.authority().equals(label.outcome().authority());
    }

    private static Optional<BigDecimal> response(Row row) {
        return row.label().flatMap(label -> label.outcome().series().measure() == HorizonOutcomes.Measure.PRICE
                ? label.outcome().simpleReturn() : label.outcome().movement());
    }

    private static boolean sameCalendarPosition(Row candidate, Row event) {
        var a = candidate.label().orElseThrow().outcome().window().orElseThrow();
        var b = event.label().orElseThrow().outcome().window().orElseThrow();
        return a.calendarVersion().equals(b.calendarVersion()) && a.startSegment() == b.startSegment()
                && a.elapsedAtStart().equals(b.elapsedAtStart()) && a.acrossClosure() == b.acrossClosure();
    }

    private static BigDecimal mean(java.util.Collection<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal.valueOf(values.size()), MATH);
    }

    private static Count count(Split split, List<Row> rows) {
        var eligible = rows.stream().filter(row -> row.split() == split && included(row)).toList();
        return new Count(split, eligible.size(), distinct(eligible, Optional.empty()),
                distinct(eligible, Optional.of(Cohort.EVENT)), distinct(eligible, Optional.of(Cohort.MONITORED_CONTROL)));
    }

    private static int distinct(List<Row> rows, Optional<Cohort> cohort) {
        return (int) rows.stream().filter(row -> cohort.map(value -> value == row.cohort()).orElse(true)).map(Row::block).distinct().count();
    }

    private Result changed(Request request) {
        return result(request, State.SUPPORT_CHANGED, List.of(), List.of(), Map.of(), List.of(), List.of());
    }

    private Result result(Request request, State state, List<Row> rows, List<Pair> pairs,
            Map<String, Scale> scales, List<Comparison> comparisons, List<Count> counts) {
        var id = versionedSourceKey(VERSION, protocol.version(), protocol.trainingFrom().toString(), protocol.validationFrom().toString(),
                protocol.holdoutFrom().toString(), protocol.holdoutUntil().toString(), protocol.embargo().toString(), protocol.embargoRationale(),
                protocol.quietFamilies().stream().sorted().toList().toString(), Integer.toString(protocol.minimumIndependentControls()),
                protocol.trainingFreeze().toString(), protocol.validationFreeze().toString(), outcomes.version(), request.outcomeCut().toString(),
                request.holdoutEvaluation().toString(), request.anchor().name(), request.event().toString(), state.name(), rows.toString(),
                new TreeMap<>(scales).toString(), comparisons.toString());
        return new Result(id, protocol.version(), outcomes.version(), state, rows, pairs, scales, comparisons, counts, Empirical.UNAVAILABLE);
    }
}

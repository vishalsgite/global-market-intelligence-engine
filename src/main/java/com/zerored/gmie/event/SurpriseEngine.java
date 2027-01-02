package com.zerored.gmie.event;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventEvidence.Read;
import com.zerored.gmie.event.EventEvidence.Status;
import com.zerored.gmie.event.EventModel.ComponentState;
import com.zerored.gmie.event.EventModel.Contributor;
import com.zerored.gmie.event.EventModel.Disposition;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.event.ReleaseSeries.Key;
import com.zerored.gmie.event.SurpriseModel.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Stateless point-in-time arithmetic over requalified synthetic evidence. */
public final class SurpriseEngine {
    private record ReadKey(Pointer pointer, Cut cut) { }
    private record Failure(Reason reason, boolean couldCompete) { }

    private final EventEngine events;
    private final Policy policy;
    private final Map<EventEvidence.Key, EventEvidence> sources;

    public SurpriseEngine(EventEngine events, Policy policy, List<EventEvidence> expectationSources) {
        this.events = Objects.requireNonNull(events);
        this.policy = Objects.requireNonNull(policy);
        if (expectationSources.size() > 128) throw new IllegalArgumentException("Unbounded expectation sources");
        this.sources = expectationSources.stream().collect(Collectors.toUnmodifiableMap(EventEvidence::key, Function.identity()));
    }

    public Assessment evaluate(Request request) {
        var run = new Evaluation(request);
        var now = run.eventsAt(request.cut());
        var actual = actual(request.release(), now);
        var schedules = schedules(request.release(), now);
        var initial = original(request, run, actual);
        var initialSurprise = initial.eligible()
                ? run.surprise(initial.value().orElseThrow(), DifferenceKind.INITIAL_SURPRISE) : Result.<Surprise>withheld(initial.reason());
        var predecessor = Result.<Actual>withheld(Reason.NOT_APPLICABLE);
        var magnitude = Result.<Difference>withheld(Reason.NOT_APPLICABLE);
        var revisionSurprise = Result.<Surprise>withheld(Reason.NOT_APPLICABLE);
        if (actual.value().filter(value -> corrected(value.change())).isPresent()) {
            var revised = actual.value().orElseThrow();
            var earlier = revised.releaseTiming().before(revised.eligibleAt())
                    .map(cut -> actual(request.release(), run.eventsAt(cut)))
                    .orElseGet(() -> Result.withheld(revised.releaseTiming().reason()));
            predecessor = earlier.eligible() && !earlier.value().map(Actual::edition).equals(revised.predecessor())
                    ? Result.withheld(Reason.INCOMPATIBLE) : earlier;
            if (predecessor.eligible()) {
                var previous = predecessor.value().orElseThrow();
                magnitude = Result.available(difference(revised, previous.edition(), previous.assertion(), previous.value(),
                        DifferenceKind.REVISION_MAGNITUDE));
                revisionSurprise = run.surprise(revised, DifferenceKind.REVISION_SURPRISE);
            } else {
                magnitude = Result.withheld(predecessor.reason());
                revisionSurprise = Result.withheld(predecessor.reason());
            }
        }
        var prior = priorValues(request, run, actual, initial);
        var currentSurprise = actual.value().filter(value -> corrected(value.change())).isPresent() ? revisionSurprise : initialSurprise;
        var outcome = !actual.eligible() ? Case.C_ACTUAL_UNAVAILABLE : currentSurprise.eligible() ? Case.A_MATCHED : Case.B_ACTUAL_ONLY;
        if (!run.unchanged()) {
            return new Assessment(run.id(Case.C_ACTUAL_UNAVAILABLE, Reason.SUPPORT_CHANGED), policy.version(), ReleaseSeries.VERSION,
                    request.cut(), request.horizon(), Case.C_ACTUAL_UNAVAILABLE, Result.withheld(Reason.SUPPORT_CHANGED),
                    Result.withheld(Reason.SUPPORT_CHANGED), List.of(), Result.withheld(Reason.SUPPORT_CHANGED),
                    Result.withheld(Reason.SUPPORT_CHANGED), Result.withheld(Reason.SUPPORT_CHANGED),
                    Result.withheld(Reason.SUPPORT_CHANGED), emptyPrior(Reason.SUPPORT_CHANGED), List.of(), scale(request));
        }
        return new Assessment(run.id(outcome, currentSurprise.reason()), policy.version(), ReleaseSeries.VERSION, request.cut(),
                request.horizon(), outcome, actual, initial, schedules, initialSurprise, predecessor, magnitude, revisionSurprise,
                prior, List.copyOf(run.diagnostics), scale(request));
    }

    private Result<Actual> original(Request request, Evaluation run, Result<Actual> current) {
        if (!current.eligible()) return Result.withheld(current.reason());
        var head = current.value().orElseThrow();
        if (!corrected(head.change())) return current;
        if (request.originalCut().isEmpty()) return Result.withheld(Reason.MISSING);
        var cut = request.originalCut().orElseThrow();
        var candidate = onlyOriginal(actual(request.release(), run.eventsAt(cut)));
        if (candidate.value().filter(value -> !head.lineage().contains(value.edition())).isPresent()) {
            return Result.withheld(Reason.INCOMPATIBLE);
        }
        return candidate;
    }

    private static Result<Actual> onlyOriginal(Result<Actual> candidate) {
        return candidate.value().filter(value -> value.change() != Observation.Change.ORIGINAL).isPresent()
                ? Result.withheld(Reason.INCOMPATIBLE) : candidate;
    }

    private static PriorValues emptyPrior(Reason reason) {
        return new PriorValues(Result.withheld(reason), Result.withheld(reason), Result.withheld(reason), Result.withheld(reason),
                Result.withheld(reason), Result.withheld(reason), Result.withheld(reason), Result.withheld(reason));
    }

    private PriorValues priorValues(Request request, Evaluation run, Result<Actual> actual, Result<Actual> initial) {
        if (request.prior().isEmpty()) return emptyPrior(Reason.MISSING);
        var prior = request.prior().orElseThrow();
        if (!request.release().comparablePrior(prior.release())) return emptyPrior(Reason.INCOMPATIBLE);
        if (!initial.eligible()) return emptyPrior(initial.reason());
        var original = initial.value().orElseThrow();
        var boundary = original.releaseTiming().before(original.eligibleAt());
        if (boundary.isEmpty()) return emptyPrior(original.releaseTiming().reason());
        var before = boundary.orElseThrow();
        var asKnown = priorBefore(prior.release(), prior.knownCut(), before, run);
        var first = prior.originalCut().map(cut -> onlyOriginal(priorBefore(prior.release(), cut, before, run)))
                .orElseGet(() -> onlyOriginal(asKnown));
        if (first.eligible() && asKnown.eligible()
                && !asKnown.value().orElseThrow().lineage().contains(first.value().orElseThrow().edition())) {
            return emptyPrior(Reason.INCOMPATIBLE);
        }
        var latest = revisedPrior(asKnown, first, actual(prior.release(), run.eventsAt(request.cut())));
        // "Later" is relative to the supplied pre-release cut. A revision may already have been known there.
        var revised = latest.reason() == Reason.NOT_APPLICABLE ? asKnown : latest;
        if (revised.value().filter(value -> !corrected(value.change())).isPresent()) {
            revised = Result.withheld(Reason.NOT_APPLICABLE);
        }
        return new PriorValues(first, asKnown, latest, comparison(actual, asKnown, DifferenceKind.ACTUAL_VS_PRIOR),
                revised, comparison(actual, first, DifferenceKind.ACTUAL_VS_ORIGINAL_PRIOR),
                comparison(actual, revised, DifferenceKind.ACTUAL_VS_REVISED_PRIOR),
                comparison(revised, first, DifferenceKind.PRIOR_REVISION_MAGNITUDE));
    }

    private Result<Actual> priorBefore(Key key, Cut cut, Cut boundary, Evaluation run) {
        if (cut.decisionAt().isAfter(boundary.decisionAt())) return Result.withheld(Reason.UNPROVEN_TIME);
        var selected = actual(key, run.eventsAt(cut));
        if (!selected.eligible()) return selected;
        var prior = selected.value().orElseThrow();
        if (prior.releaseTiming().witness().isEmpty()) return Result.withheld(prior.releaseTiming().reason());
        return earlierSupport(prior, boundary) ? selected : Result.withheld(Reason.UNPROVEN_TIME);
    }

    private Result<Difference> comparison(Result<Actual> left, Result<Actual> right, DifferenceKind kind) {
        if (!left.eligible()) return Result.withheld(left.reason());
        if (!right.eligible()) return Result.withheld(right.reason());
        var current = left.value().orElseThrow();
        var reference = right.value().orElseThrow();
        if (current.releaseTiming().witness().isEmpty()) return Result.withheld(current.releaseTiming().reason());
        if (reference.releaseTiming().witness().isEmpty()) return Result.withheld(reference.releaseTiming().reason());
        // Explicit vintage comparisons may span provisional and confirmed stages. Keep the as-known
        // comparison stage-matched and the prior revision bound to its own original lineage.
        if (kind == DifferenceKind.ACTUAL_VS_PRIOR && current.stage() != reference.stage()
                || kind == DifferenceKind.PRIOR_REVISION_MAGNITUDE && !current.lineage().contains(reference.edition())) {
            return Result.withheld(Reason.INCOMPATIBLE);
        }
        return Result.available(difference(current, reference.edition(), reference.assertion(), reference.value(), kind));
    }

    private boolean earlierSupport(Actual prior, Cut boundary) {
        return prior.releaseTiming().witness().filter(stamp -> TemporalEvidence.check(Field.SOURCE_PUBLICATION,
                stamp, boundary, policy.maximumReleaseClockWidth()).eligible()).isPresent()
                && eligibleBefore(prior.clocks(), boundary);
    }

    private static Result<Actual> revisedPrior(Result<Actual> asKnown, Result<Actual> original, Result<Actual> latest) {
        if (!latest.eligible()) return latest;
        var prior = asKnown.value().or(() -> original.value());
        if (prior.isEmpty()) return Result.withheld(Reason.MISSING);
        var known = prior.orElseThrow();
        var current = latest.value().orElseThrow();
        if (known.edition().equals(current.edition())) return Result.withheld(Reason.NOT_APPLICABLE);
        return current.lineage().contains(known.edition()) ? latest : Result.withheld(Reason.INCOMPATIBLE);
    }

    private Result<Actual> actual(Key key, EventModel.Assessment snapshot) {
        var actuals = new ArrayList<Actual>();
        var reason = diagnostic(key, snapshot);
        if (reason == Reason.CONFLICT || reason == Reason.AMBIGUOUS) return Result.withheld(reason);
        for (var event : snapshot.events()) {
            if (!key.event().equals(event.coordinates())) continue;
            for (var component : event.components()) {
                if (component.field() != key.series().field() || !component.name().equals(key.series().component())) continue;
                if (component.claims().stream().noneMatch(fact -> key.equals(policy.actualDefinitions().get(fact.revision())))) {
                    reason = Reason.INCOMPATIBLE;
                    continue;
                }
                if (component.state() == ComponentState.WITHDRAWN) return Result.withheld(Reason.WITHDRAWN);
                if (component.state() == ComponentState.CONFLICTED || event.relevance().disposition() == Disposition.CONFLICTED) {
                    return Result.withheld(Reason.CONFLICT);
                }
                var contributor = component.preferred().filter(Contributor::authoritative).orElse(null);
                if (contributor == null) {
                    reason = Reason.INCOMPATIBLE;
                    continue;
                }
                if (!key.equals(policy.actualDefinitions().get(contributor.revision()))
                        || component.measurement().filter(value -> key.series().matches(value, key.period())).isEmpty()
                        || !numericStage(component.stage())
                        || !(contributor.evidence().value().orElse(null) instanceof Observation.EconomicValue value)
                        || !NativeReleaseSeries.matches(key, component.stage(), contributor.evidence(), value)
                        || contributor.verifiedLineage().stream().anyMatch(edition ->
                                !key.equals(policy.actualDefinitions().get(edition.reference())))) {
                    reason = Reason.INCOMPATIBLE;
                    continue;
                }
                var evidence = contributor.evidence();
                var releaseTiming = ReleaseClock.adjudicate(evidence, policy.maximumReleaseClockWidth());
                actuals.add(new Actual(key, component.stage(), evidence.claim().change(), value.value(), contributor.revision(),
                        evidence.claim().predecessor(), contributor.verifiedLineage().getLast().assertionFingerprint(), event.id(),
                        event.revision(), contributor.document(), evidence.temporal(), releaseTiming, snapshot.cut(),
                        evidence.coverage(), contributor.verifiedLineage().stream().map(com.zerored.gmie.evidence.Eligibility.Edition::reference).toList(),
                        contributor.permissionEvidence(), contributor.binding()));
            }
        }
        if (actuals.size() > 1) return Result.withheld(Reason.AMBIGUOUS);
        return actuals.isEmpty() ? Result.withheld(reason) : Result.available(actuals.getFirst());
    }

    private Reason diagnostic(Key key, EventModel.Assessment snapshot) {
        var causes = snapshot.withheld().stream().filter(gap -> key.equals(policy.actualDefinitions().get(gap.pointer().revision())))
                .map(gap -> reason(gap.status())).toList();
        for (var candidate : List.of(Reason.CONFLICT, Reason.AMBIGUOUS, Reason.UNAUTHORIZED, Reason.EXPIRED, Reason.UNPROVEN_TIME, Reason.STALE, Reason.INCOMPATIBLE)) {
            if (causes.contains(candidate)) return candidate;
        }
        return Reason.MISSING;
    }

    private static List<Schedule> schedules(Key key, EventModel.Assessment snapshot) {
        return snapshot.events().stream().filter(event -> key.event().equals(event.coordinates()))
                .flatMap(event -> event.components().stream().filter(component -> component.stage() == Stage.SCHEDULED)
                        .flatMap(component -> component.preferred().filter(Contributor::authoritative).stream())
                        .map(fact -> new Schedule(event.id(), fact.revision(),
                                fact.evidence().temporal().clocks().get(Field.SCHEDULED), fact.permissionEvidence())))
                .toList();
    }

    private static boolean numericStage(Stage stage) {
        return stage == Stage.ANNOUNCED || stage == Stage.PROVISIONAL || stage == Stage.CONFIRMED;
    }

    private static boolean corrected(Observation.Change change) {
        return change == Observation.Change.CORRECTION || change == Observation.Change.REVISION;
    }

    private boolean eligibleBefore(TemporalEvidence clocks, Cut boundary) {
        return clocks.at(boundary, policy.maximumReleaseClockWidth()).eligible();
    }

    private static ScaleStatus scale(Request request) {
        return request.scale().map(scale -> scale.value().signum() > 0 && scale.value().precision() <= 30
                && scale.value().scale() >= -18 && scale.value().scale() <= 18
                ? ScaleStatus.UNQUALIFIED : ScaleStatus.INVALID).orElse(ScaleStatus.MISSING);
    }

    private Difference difference(Actual actual, Observation.RevisionRef reference, String assertion, BigDecimal previous,
            DifferenceKind kind) {
        var value = actual.value().subtract(previous);
        var sign = value.signum() < 0 ? Sign.BELOW : value.signum() > 0 ? Sign.ABOVE : Sign.INLINE;
        var unit = actual.release().series().unit().differenceUnit();
        var id = ObservationIdentity.versionedSourceKey("fixture-release-difference-v1", ReleaseSeries.VERSION, actual.release().series().toString(), kind.name(),
                actual.edition().revisionId().key(), actual.assertion(), reference.revisionId().key(), assertion,
                unit.name(), value.stripTrailingZeros().toPlainString());
        return new Difference(id, kind, value, unit, sign, actual.edition(), reference);
    }

    private static Reason reason(Status status) {
        return switch (status) {
            case MISSING, SUPERSEDED, OTHER_EDITION -> Reason.MISSING;
            case UNAUTHORIZED -> Reason.UNAUTHORIZED;
            case TEMPORAL -> Reason.UNPROVEN_TIME;
            case STALE -> Reason.STALE;
            case EXPIRED -> Reason.EXPIRED;
            case WITHDRAWAL -> Reason.WITHDRAWN;
            case INCOMPATIBLE -> Reason.INCOMPATIBLE;
            case UNRESOLVED -> Reason.AMBIGUOUS;
            case IDENTITY_CONFLICT -> Reason.CONFLICT;
            case AVAILABLE -> throw new IllegalArgumentException("Available evidence requires qualification");
        };
    }

    private static boolean needsResolution(Reason reason) {
        return reason == Reason.CONFLICT || reason == Reason.AMBIGUOUS || reason == Reason.UNAUTHORIZED
                || reason == Reason.UNPROVEN_TIME;
    }

    private Reason timing(Expectation declared, Observation evidence, Cut before) {
        if (declared.acquisition() == Acquisition.RETROSPECTIVE_FIXTURE) return Reason.RETROSPECTIVE;
        var clocks = evidence.temporal().clocks();
        var published = clocks.get(Field.SOURCE_PUBLICATION);
        if (published == null || !ReleaseClock.bounded(published, policy.maximumReleaseClockWidth())) return Reason.UNPROVEN_TIME;
        var bounds = published.bounds().orElseThrow();
        if (declared.collection().filter(window -> window.until().isAfter(bounds.earliest())).isPresent()) {
            return Reason.UNPROVEN_TIME;
        }
        for (var field : List.of(Field.SOURCE_PUBLICATION, Field.SOURCE_REVISION)) {
            var stamp = clocks.get(field);
            if (stamp == null) continue;
            if (!ReleaseClock.bounded(stamp, policy.maximumReleaseClockWidth())) return Reason.UNPROVEN_TIME;
            if (stamp.bounds().orElseThrow().earliest().isAfter(before.decisionAt())) return Reason.AFTER_RELEASE;
            if (!TemporalEvidence.check(field, stamp, before, policy.maximumReleaseClockWidth()).eligible()) {
                return Reason.UNPROVEN_TIME;
            }
        }
        if (!eligibleBefore(evidence.temporal(), before)) return Reason.LATE_SYSTEM_KNOWLEDGE;
        var ageAnchor = declared.collection().map(window -> window.until()).orElse(bounds.earliest());
        return Duration.between(ageAnchor, before.decisionAt()).compareTo(policy.maximumExpectationAge()) > 0
                ? Reason.STALE : Reason.AVAILABLE;
    }

    private final class Evaluation {
        private final Request request;
        private final Map<Cut, EventModel.Assessment> snapshots = new LinkedHashMap<>();
        private final Map<ReadKey, Optional<Read>> reads = new LinkedHashMap<>();
        private final List<ExpectationTiming> diagnostics = new ArrayList<>();
        private final List<Expectation> declarations = new ArrayList<>();

        Evaluation(Request request) { this.request = request; }

        EventModel.Assessment eventsAt(Cut cut) {
            return snapshots.computeIfAbsent(cut, this::eventSnapshot);
        }

        private EventModel.Assessment eventSnapshot(Cut cut) {
            return events.evaluate(new EventModel.Request(cut, Optional.empty(), request.horizon(), policy.eventInputs()));
        }

        private Optional<Read> read(ReadKey key) {
            return Optional.ofNullable(sources.get(key.pointer().key())).map(source -> source.read(key.pointer(), key.cut()));
        }

        private Optional<Read> expectationAt(Pointer input, Cut cut) {
            return reads.computeIfAbsent(new ReadKey(input, cut), this::read);
        }

        boolean unchanged() {
            return snapshots.entrySet().stream().allMatch(entry -> entry.getValue().equals(eventSnapshot(entry.getKey())))
                    && reads.entrySet().stream().allMatch(entry -> entry.getValue().equals(read(entry.getKey())));
        }

        String id(Case outcome, Reason reason) {
            var values = new ArrayList<>(List.of(policy.version(), ReleaseSeries.VERSION, ReleaseClock.VERSION,
                    NativeReleaseSeries.VERSION, request.release().toString(),
                    request.cut().toString(), request.horizon().toString(), request.originalCut().toString(), request.prior().toString(),
                    scale(request).name(), outcome.name(), reason.name()));
            snapshots.values().stream().map(EventModel.Assessment::id).forEach(values::add);
            for (var entry : reads.entrySet()) {
                values.add(entry.getKey().pointer().revision().revisionId().key());
                values.add(entry.getKey().cut().toString());
                entry.getValue().ifPresent(qualified -> {
                    values.add(qualified.status().name());
                    values.add(qualified.journalVisibleAt().toString());
                    qualified.lineage().forEach(edition -> values.add(edition.assertionFingerprint()));
                    qualified.grants().forEach(grant -> values.add(grant.toString()));
                    qualified.observation().ifPresent(fact -> fact.temporal().clocks().entrySet().stream()
                            .sorted(Map.Entry.comparingByKey()).forEach(clock -> values.add(clock.getKey().name() + ":" + clock.getValue())));
                });
            }
            // Preserve the distinction between, for example, a declared model estimate and a survey
            // without changing the identity of the arithmetic on the same two native observations.
            declarations.stream().map(Object::toString).forEach(values::add);
            diagnostics.stream().map(Object::toString).forEach(values::add);
            return ObservationIdentity.versionedSourceKey("fixture-surprise-assessment-v2", values.toArray(String[]::new));
        }

        Result<Surprise> surprise(Actual actual, DifferenceKind kind) {
            var boundary = actual.releaseTiming().before(actual.eligibleAt());
            if (boundary.isEmpty()) return Result.withheld(actual.releaseTiming().reason());
            var before = boundary.orElseThrow();
            var target = new Target(actual.release(), actual.stage(),
                    kind == DifferenceKind.REVISION_SURPRISE ? Optional.of(actual.edition()) : Optional.empty());
            var candidates = new ArrayList<Expected>();
            var failures = new ArrayList<Failure>();
            boolean incompatible = false;
            for (var declared : policy.expectations()) {
                var candidate = declared.target();
                if (candidate.equals(target)) {
                    var result = qualify(declared, actual, before);
                    recordTiming(declared, before, kind, result.reason());
                    result.value().ifPresent(candidates::add);
                    if (!result.eligible()) {
                        boolean knownLater = expectationAt(declared.pointer(), before).filter(Read::knownLater).isPresent();
                        failures.add(new Failure(result.reason(), !knownLater && needsResolution(result.reason())));
                    }
                } else if (candidate.release().sameReleaseIdentity(actual.release())
                        && candidate.revision().equals(target.revision())) {
                    incompatible = true;
                }
            }
            if (candidates.size() > 1) {
                boolean disagreement = candidates.stream().anyMatch(value ->
                        value.matchedValue().compareTo(candidates.getFirst().matchedValue()) != 0);
                return Result.withheld(disagreement ? Reason.CONFLICT : Reason.AMBIGUOUS);
            }
            var blockers = failures.stream().filter(failure -> candidates.isEmpty() || failure.couldCompete())
                    .map(Failure::reason).toList();
            if (candidates.isEmpty() || !blockers.isEmpty()) {
                for (var preferred : List.of(Reason.CONFLICT, Reason.AMBIGUOUS, Reason.UNAUTHORIZED, Reason.RETROSPECTIVE,
                        Reason.AFTER_RELEASE, Reason.LATE_SYSTEM_KNOWLEDGE, Reason.UNPROVEN_TIME, Reason.STALE, Reason.EXPIRED, Reason.WITHDRAWN, Reason.INCOMPATIBLE)) {
                    if (blockers.contains(preferred)) return Result.withheld(preferred);
                }
                return Result.withheld(incompatible ? Reason.INCOMPATIBLE : Reason.MISSING);
            }
            var expected = candidates.getFirst();
            return Result.available(new Surprise(actual, expected, difference(actual, expected.declaration().pointer().revision(),
                    expected.assertion(), expected.matchedValue(), kind)));
        }

        private void recordTiming(Expectation declaration, Cut before, DifferenceKind kind, Reason reason) {
            declarations.add(declaration);
            var pointer = declaration.pointer();
            var qualified = reads.getOrDefault(new ReadKey(pointer, before), Optional.empty())
                    .filter(read -> read.observation().isPresent())
                    .or(() -> reads.getOrDefault(new ReadKey(pointer, request.cut()), Optional.empty())
                            .filter(read -> read.observation().isPresent()));
            var fact = qualified.flatMap(Read::observation);
            diagnostics.add(new ExpectationTiming(pointer.revision(), kind, declaration.acquisition(), reason,
                    fact.map(observation -> observation.temporal().clocks().get(Field.SOURCE_PUBLICATION)),
                    fact.map(observation -> observation.temporal().clocks().get(Field.FIRST_KNOWN)),
                    fact.map(observation -> observation.temporal().clocks().get(Field.AVAILABILITY)),
                    qualified.flatMap(Read::journalVisibleAt)));
        }

        private Result<Expected> qualify(Expectation declared, Actual actual, Cut before) {
            if (declared.pointer().revision().scope().dataset().provider().equals(actual.edition().scope().dataset().provider())) {
                return Result.withheld(Reason.INCOMPATIBLE);
            }
            var read = expectationAt(declared.pointer(), before);
            if (read.isEmpty()) return Result.withheld(Reason.MISSING);
            var qualified = read.orElseThrow();
            if (qualified.status() != Status.AVAILABLE) {
                if (qualified.status() == Status.OTHER_EDITION || qualified.status() == Status.SUPERSEDED) {
                    return Result.withheld(Reason.MISSING);
                }
                if (qualified.status() == Status.UNAUTHORIZED || qualified.status() == Status.UNRESOLVED) {
                    return Result.withheld(reason(qualified.status()));
                }
                // A later read can explain why a candidate failed. It supplies no pre-release value.
                var later = expectationAt(declared.pointer(), request.cut()).filter(value -> value.status() == Status.AVAILABLE)
                        .flatMap(Read::observation);
                if (later.isPresent()) {
                    var cause = timing(declared, later.orElseThrow(), before);
                    return Result.withheld(cause == Reason.AVAILABLE ? Reason.LATE_SYSTEM_KNOWLEDGE : cause);
                }
                return Result.withheld(qualified.knownLater() ? Reason.LATE_SYSTEM_KNOWLEDGE : reason(qualified.status()));
            }
            var fact = qualified.observation().orElseThrow();
            var reason = timing(declared, fact, before);
            if (reason != Reason.AVAILABLE) return Result.withheld(reason);
            if (!(fact.value().orElse(null) instanceof Observation.EconomicValue value)
                    || !value.series().equals(declared.nativeSeries()) || !value.period().equals(actual.release().period())
                    || value.unit() != declared.unit().observationUnit() || fact.sourceDocumentId().isEmpty()
                    || !NativeReleaseSeries.independentSeries(fact, value)) {
                return Result.withheld(Reason.INCOMPATIBLE);
            }
            var matched = declared.unit().convert(value.value(), actual.release().series().unit());
            if (matched.isEmpty()) return Result.withheld(Reason.INCOMPATIBLE);
            return Result.available(new Expected(declared, value.value(), matched.orElseThrow(),
                    qualified.lineage().getLast().assertionFingerprint(), fact.sourceDocumentId(),
                    fact.temporal(), before, qualified.journalVisibleAt(), fact.coverage(), qualified.grants(), qualified.binding().orElseThrow()));
        }
    }
}

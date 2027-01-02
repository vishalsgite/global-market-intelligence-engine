package com.zerored.gmie.event;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.evidence.ObservationIdentity.Id;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel.Horizon;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.event.ReleaseSeries.Key;
import com.zerored.gmie.event.ReleaseSeries.Unit;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Bounded, ephemeral contract for explicitly invented research evidence. */
public final class SurpriseModel {
    private SurpriseModel() { }

    public enum Case { A_MATCHED, B_ACTUAL_ONLY, C_ACTUAL_UNAVAILABLE }
    public enum Reason {
        AVAILABLE, MISSING, UNAUTHORIZED, CONFLICT, AMBIGUOUS, INCOMPATIBLE, UNPROVEN_TIME, AFTER_RELEASE,
        LATE_SYSTEM_KNOWLEDGE, RETROSPECTIVE, STALE, WITHDRAWN, EXPIRED, NOT_APPLICABLE, SUPPORT_CHANGED, RELEASE_CLOCK_CONFLICT
    }
    public enum Sign { ABOVE, INLINE, BELOW }
    public enum DifferenceKind {
        INITIAL_SURPRISE, REVISION_SURPRISE, REVISION_MAGNITUDE, ACTUAL_VS_PRIOR,
        ACTUAL_VS_ORIGINAL_PRIOR, ACTUAL_VS_REVISED_PRIOR, PRIOR_REVISION_MAGNITUDE
    }
    public enum ExpectationKind {
        INDIVIDUAL, SURVEY_CONSENSUS, SURVEY_MEDIAN, SURVEY_MEAN, MARKET_IMPLIED, RESEARCH_PROXY,
        MARKET_CONSENSUS, OFFICIAL_FORECAST, CENTRAL_BANK_FORECAST, ANALYST_FORECAST, MODEL_FORECAST
    }
    public enum Acquisition { CONTEMPORANEOUS_FIXTURE, RETROSPECTIVE_FIXTURE }
    public enum ScaleMethod { HISTORICAL_MATCHED_ERRORS, SURVEY_DISPERSION }
    public enum ScaleStatus { MISSING, INVALID, UNQUALIFIED }

    public record Result<T>(Reason reason, Optional<T> value) {
        public Result {
            Objects.requireNonNull(reason);
            Objects.requireNonNull(value);
            if ((reason == Reason.AVAILABLE) != value.isPresent()) {
                throw new IllegalArgumentException("Inconsistent qualification result");
            }
        }
        static <T> Result<T> available(T value) { return new Result<>(Reason.AVAILABLE, Optional.of(value)); }
        static <T> Result<T> withheld(Reason reason) { return new Result<>(reason, Optional.empty()); }
        boolean eligible() { return value.isPresent(); }
    }

    /** Empty revision targets the original edition. A revision target is an exact native edition. */
    public record Target(Key release, Stage stage, Optional<RevisionRef> revision) {
        public Target {
            Objects.requireNonNull(release);
            Objects.requireNonNull(stage);
            Objects.requireNonNull(revision);
            if (stage != Stage.ANNOUNCED && stage != Stage.PROVISIONAL && stage != Stage.CONFIRMED
                    || revision.filter(ref -> !ref.scope().dataset().provider().synthetic()).isPresent()) {
                throw new IllegalArgumentException("Expectation target requires a synthetic numerical release stage");
            }
        }
    }

    /** A configured synthetic declaration about an exact independently published edition. */
    public record Expectation(Pointer pointer, Target target, String nativeSeries, Unit unit, ExpectationKind kind,
            String methodology, Optional<Window> collection, Acquisition acquisition) {
        public Expectation {
            Objects.requireNonNull(pointer);
            Objects.requireNonNull(target);
            nativeSeries = identifier(nativeSeries);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(kind);
            methodology = identifier(methodology);
            Objects.requireNonNull(collection);
            Objects.requireNonNull(acquisition);
            if (pointer.category() != Category.ECONOMIC || switch (kind) {
                case SURVEY_CONSENSUS, SURVEY_MEDIAN, SURVEY_MEAN, MARKET_CONSENSUS -> collection.isEmpty();
                default -> false;
            }) {
                throw new IllegalArgumentException("Expectation requires economic evidence and applicable collection window");
            }
        }
    }

    public record Policy(String version, List<Pointer> eventInputs, Map<RevisionRef, Key> actualDefinitions,
            List<Expectation> expectations,
            Duration maximumReleaseClockWidth, Duration maximumExpectationAge) {
        public Policy {
            version = identifier(version);
            eventInputs = List.copyOf(eventInputs);
            actualDefinitions = Map.copyOf(actualDefinitions);
            expectations = List.copyOf(expectations);
            Objects.requireNonNull(maximumReleaseClockWidth);
            Objects.requireNonNull(maximumExpectationAge);
            var eventDatasets = eventInputs.stream().map(pointer -> pointer.key().dataset()).collect(java.util.stream.Collectors.toSet());
            var numeric = eventInputs.stream().filter(pointer -> pointer.category() == Category.ECONOMIC)
                    .map(Pointer::revision).collect(java.util.stream.Collectors.toSet());
            if (eventInputs.size() > 128 || expectations.size() > 128 || !numeric.equals(actualDefinitions.keySet())
                    || maximumReleaseClockWidth.isNegative()
                    || maximumExpectationAge.isZero() || maximumExpectationAge.isNegative()
                    || expectations.stream().map(Expectation::pointer).map(Pointer::revision).distinct().count() != expectations.size()
                    || expectations.stream().map(expectation -> expectation.pointer().key().dataset()).anyMatch(eventDatasets::contains)) {
                throw new IllegalArgumentException("Invalid surprise policy, source separation or cohort bounds");
            }
        }
    }

    public record Prior(Key release, Optional<Cut> originalCut, Cut knownCut) {
        public Prior {
            Objects.requireNonNull(release);
            Objects.requireNonNull(originalCut);
            requireCut(knownCut);
            originalCut.ifPresent(cut -> {
                requireCut(cut);
                if (cut.decisionAt().isAfter(knownCut.decisionAt())) {
                    throw new IllegalArgumentException("Prior original cut follows the as-known cut");
                }
            });
        }
    }

    /** Scale metadata may be reviewed synthetically. This phase has no qualified denominator source. */
    public record Scale(BigDecimal value, ScaleMethod method, String methodology) {
        public Scale {
            Objects.requireNonNull(value);
            Objects.requireNonNull(method);
            methodology = identifier(methodology);
        }
    }

    public record Request(Key release, Cut cut, Horizon horizon, Optional<Cut> originalCut, Optional<Prior> prior,
            Optional<Scale> scale) {
        public Request {
            Objects.requireNonNull(release);
            requireCut(cut);
            Objects.requireNonNull(horizon);
            Objects.requireNonNull(originalCut);
            Objects.requireNonNull(prior);
            Objects.requireNonNull(scale);
            originalCut.ifPresent(SurpriseModel::requireCut);
            if (originalCut.filter(earlier -> earlier.decisionAt().isAfter(cut.decisionAt())).isPresent()
                    || prior.filter(p -> p.knownCut().decisionAt().isAfter(cut.decisionAt())).isPresent()) {
                throw new IllegalArgumentException("Historical measurement cuts cannot follow assessment");
            }
        }
    }

    private static void requireCut(Cut cut) {
        if (cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT
                || cut.validAt().isAfter(cut.decisionAt())) {
            throw new IllegalArgumentException("Surprise requires a synthetic knowledge cut");
        }
    }

    public record Actual(Key release, Stage stage, Observation.Change change, BigDecimal value, RevisionRef edition,
            Optional<RevisionRef> predecessor, String assertion, String eventId, String eventRevision,
            Optional<Id> document, TemporalEvidence clocks, ReleaseClock.Decision releaseTiming, Cut eligibleAt, Observation.Coverage coverage,
            List<RevisionRef> lineage, List<GrantWitness> grants, EventEvidence.Binding binding) {
        /** A qualified public witness when timing is available. See releaseTiming for unavailable states. */
        public Stamp published() { return releaseTiming.witness().orElseThrow(); }
    }

    public record Expected(Expectation declaration, BigDecimal nativeValue, BigDecimal matchedValue, String assertion, Optional<Id> document,
            TemporalEvidence clocks, Cut preReleaseCut, Optional<Instant> journalVisibleAt, Observation.Coverage coverage,
            List<GrantWitness> grants, EventEvidence.Binding binding) { }

    /** Authorized timing diagnostic only. An excluded edition supplies no comparable value. */
    public record ExpectationTiming(RevisionRef edition, DifferenceKind context, Acquisition acquisition, Reason reason,
            Optional<Stamp> publication, Optional<Stamp> firstKnown, Optional<Stamp> declaredAvailability,
            Optional<Instant> journalVisibleAt) { }

    public record Difference(String evidenceId, DifferenceKind kind, BigDecimal value, Unit unit, Sign sign,
            RevisionRef actual, RevisionRef comparison) {
        /** Exact conversion of a difference. A percentage level is never itself a movement. */
        public Optional<BigDecimal> basisPoints() {
            return switch (unit) {
                case PERCENTAGE_POINTS -> Optional.of(value.movePointRight(2));
                case BASIS_POINTS -> Optional.of(value);
                default -> Optional.empty();
            };
        }
    }

    public record Surprise(Actual actual, Expected expectation, Difference difference) {
        /** Relative forecast error on a positive, matched CPI level. Round only the final division. */
        public Optional<BigDecimal> relativePercent() {
            var series = actual.release().series();
            if (series.field() != EventTaxonomy.Field.CPI_INDEX || series.unit() != Unit.INDEX_POINTS
                    || difference.unit() != Unit.INDEX_POINTS || actual.value().signum() <= 0
                    || expectation.matchedValue().signum() <= 0) return Optional.empty();
            return Optional.of(difference.value().movePointRight(2)
                    .divide(expectation.matchedValue(), MathContext.DECIMAL128));
        }
    }

    public record Schedule(String eventId, RevisionRef edition, Stamp when, List<GrantWitness> grants) { }

    public record PriorValues(Result<Actual> original, Result<Actual> asKnown, Result<Actual> later,
            Result<Difference> change, Result<Actual> revised, Result<Difference> changeVsOriginal,
            Result<Difference> changeVsRevised, Result<Difference> revisionMagnitude) {
        public PriorValues(Result<Actual> original, Result<Actual> asKnown, Result<Actual> later,
                Result<Difference> change) {
            this(original, asKnown, later, change, Result.withheld(Reason.NOT_APPLICABLE),
                    Result.withheld(Reason.NOT_APPLICABLE), Result.withheld(Reason.NOT_APPLICABLE),
                    Result.withheld(Reason.NOT_APPLICABLE));
        }
    }

    public record Assessment(String id, String policy, String seriesContract, Cut cut, Horizon horizon, Case outcome,
            Result<Actual> actual, Result<Actual> original, List<Schedule> schedules, Result<Surprise> initialSurprise,
            Result<Actual> revisionPredecessor, Result<Difference> revisionMagnitude, Result<Surprise> revisionSurprise,
            PriorValues prior, List<ExpectationTiming> expectationTiming, ScaleStatus standardizedSurprise) {
        public EventModel.EmpiricalAssessment impact() { return EventModel.EmpiricalAssessment.UNAVAILABLE; }
    }
}

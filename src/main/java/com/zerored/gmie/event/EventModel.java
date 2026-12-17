package com.zerored.gmie.event;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.config.GmieProperties.ResearchWindow;
import com.zerored.gmie.evidence.Eligibility.Edition;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.evidence.ObservationIdentity.Id;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventTaxonomy.Field;
import com.zerored.gmie.event.EventTaxonomy.Kind;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Internal structured fixture contracts. Published or persisted event schemas require separate design. */
public final class EventModel {
    private EventModel() { }

    public enum Scope { NIFTY_EXPLICIT, INDIA_WIDE, GLOBAL, OUTSIDE, UNRESOLVED }
    public enum Exposure { VERIFIED_MEMBER, VERIFIED_SECTOR, OUTSIDE, UNRESOLVED, NOT_APPLICABLE }

    public enum Relation {
        EXACT_REDELIVERY, SAME_NATIVE_CONTEXT, REPRINT, TRANSLATION, AGREES, CORROBORATES, AUTHORITATIVE_CORRECTION,
        CONTRADICTS, INCOMPARABLE, POSSIBLE_DUPLICATE, RELATED_DISTINCT, ADDITIONAL_COMPONENT, SAME_EPISODE, COMMON_DRIVER_HYPOTHESIS
    }

    public enum Channel {
        DISCOUNT_RATES, INFLATION_EXPECTATIONS, GROWTH, EARNINGS, ENERGY_IMPORT_COSTS, EXCHANGE_RATES, CAPITAL_FLOWS,
        LIQUIDITY, RISK_APPETITE, REGULATORY_CONSTRAINTS, VOLATILITY, TAIL_RISK
    }

    public enum Novelty {
        FIRST_IN_VIEW, UNCHANGED, REPEATED, AGREEMENT_ADDED, SUPPORT_ADDED, DISAGREEMENT_ADDED, ADDITIONAL_COMPONENT,
        CORRECTION, WITHDRAWAL, CONFLICT, CONFLICT_RESOLVED, COMPARISON_NOT_REQUESTED, COMPARISON_UNAVAILABLE
    }

    public enum ComparisonState { NOT_REQUESTED, COMPLETE, UNAVAILABLE }

    public enum ComponentState { AGREED, AUTHORITY_WITH_DISSENT, CONFLICTED, WITHDRAWN }
    public enum Disposition { CONFIRMED_SCOPE, PLAUSIBLE, OUTSIDE, EXPOSURE_UNRESOLVED, INSUFFICIENT, CONFLICTED, WITHDRAWN }
    public enum EvidenceState { QUALIFIED, WITHDRAWN, CONFLICTED, INSUFFICIENT }
    public enum Expectation { UNAVAILABLE }
    public enum EmpiricalAssessment { UNAVAILABLE }

    /** Later validation can refer to these distinct outcomes. This phase never instantiates an empirical finding. */
    public enum ResearchOutcome {
        DIRECTIONAL, VOLATILITY, LIQUIDITY, DELAYED, TEMPORARY, REVERSAL, INCORPORATED, REDUNDANT,
        NEGLIGIBLE, INDETERMINATE, MISSING_EVIDENCE, UNQUALIFIED
    }

    public sealed interface Horizon permits Forecast, Research { }
    public record Forecast(int minutes) implements Horizon { }
    public record Research(ResearchWindow window) implements Horizon {
        public Research { Objects.requireNonNull(window); }
    }

    public record Coordinates(String issuer, String jurisdiction, String subject, Kind kind, String release,
            String decisionScope, Optional<LocalDate> referencePeriod) {
        public Coordinates {
            issuer = identifier(issuer);
            jurisdiction = identifier(jurisdiction);
            subject = identifier(subject);
            Objects.requireNonNull(kind);
            release = identifier(release);
            decisionScope = identifier(decisionScope);
            Objects.requireNonNull(referencePeriod);
        }
    }

    public record Measurement(String series, Optional<LocalDate> period, String geography, String basis,
            Optional<Integer> baseYear, Observation.Unit unit) {
        public Measurement {
            series = identifier(series);
            Objects.requireNonNull(period);
            geography = identifier(geography);
            basis = identifier(basis);
            Objects.requireNonNull(baseYear);
            Objects.requireNonNull(unit);
            if (baseYear.filter(year -> year < 1900 || year > 2100).isPresent()) {
                throw new IllegalArgumentException("Invalid measurement base year");
            }
        }
    }

    public record Mechanism(Channel channel, String rationale) {
        public Mechanism {
            Objects.requireNonNull(channel);
            rationale = identifier(rationale);
        }
    }

    /** Manifest annotation on one exact qualified native edition, never a text classifier. */
    public record Definition(Coordinates coordinates, Field field, String component, Stage stage, Optional<Measurement> measurement,
            Optional<String> clause, Scope scope, Optional<String> sector, List<Mechanism> mechanisms) {
        public Definition {
            Objects.requireNonNull(coordinates);
            Objects.requireNonNull(field);
            component = identifier(component);
            Objects.requireNonNull(stage);
            Objects.requireNonNull(measurement);
            clause = clause.map(com.zerored.gmie.source.SourceCatalog::identifier);
            Objects.requireNonNull(scope);
            sector = sector.map(com.zerored.gmie.source.SourceCatalog::identifier);
            mechanisms = List.copyOf(mechanisms);
            if (!coordinates.kind().fields().contains(field) || (field == Field.CALENDAR) != (stage == Stage.SCHEDULED)
                    || mechanisms.size() > Channel.values().length || measurement.isPresent() && clause.isPresent()) {
                throw new IllegalArgumentException("Incompatible event component definition");
            }
        }
    }

    public record IdentityProof(Coordinates coordinates, String reference, TemporalEvidence.Stamp known) {
        public IdentityProof {
            Objects.requireNonNull(coordinates);
            reference = identifier(reference);
            Objects.requireNonNull(known);
        }
    }

    public record Authority(DatasetId dataset, String issuer, String jurisdiction, Kind kind, Field field,
            Optional<String> series) {
        public Authority {
            Objects.requireNonNull(dataset);
            issuer = identifier(issuer);
            jurisdiction = identifier(jurisdiction);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(field);
            series = series.map(com.zerored.gmie.source.SourceCatalog::identifier);
            if (!dataset.provider().synthetic() || !kind.fields().contains(field)) {
                throw new IllegalArgumentException("Invalid synthetic scoped claim authority");
            }
        }
    }

    /** Reviewed synthetic encoding for an explicitly NIFTY-specific institutional report series. */
    public record ReportScope(DatasetId dataset, String series) {
        public ReportScope {
            Objects.requireNonNull(dataset);
            series = identifier(series);
            if (!dataset.provider().synthetic()) {
                throw new IllegalArgumentException("Report scope requires synthetic evidence");
            }
        }
    }

    public record ExposureProof(String subject, Pointer pointer, String document, Exposure exposure) {
        public ExposureProof {
            subject = identifier(subject);
            Objects.requireNonNull(pointer);
            document = identifier(document);
            if (pointer.category() != com.zerored.gmie.source.SourceCatalog.Category.PUBLICATION
                    || !Set.of(Exposure.VERIFIED_MEMBER, Exposure.VERIFIED_SECTOR, Exposure.OUTSIDE).contains(exposure)) {
                throw new IllegalArgumentException("Exposure evidence requires a concrete relationship");
            }
        }
    }

    /** Exact, conservatively timestamped synthetic adjudication. These edges cannot merge event identities. */
    public record Link(RevisionRef left, RevisionRef right, Relation relation, String reference, TemporalEvidence.Stamp known) {
        public Link {
            Objects.requireNonNull(left);
            Objects.requireNonNull(right);
            reference = identifier(reference);
            Objects.requireNonNull(known);
            if (left.equals(right) || !Set.of(Relation.REPRINT, Relation.TRANSLATION, Relation.CORROBORATES, Relation.POSSIBLE_DUPLICATE,
                    Relation.RELATED_DISTINCT, Relation.SAME_EPISODE, Relation.COMMON_DRIVER_HYPOTHESIS).contains(relation)) {
                throw new IllegalArgumentException("Unsupported adjudication edge");
            }
        }
    }

    public record Policy(String version, int maximumInputs, Map<RevisionRef, Definition> definitions,
            Map<RevisionRef, IdentityProof> identities, Set<Authority> authorities, Set<ReportScope> niftyReports,
            List<ExposureProof> exposures, List<Link> links) {
        public Policy {
            version = identifier(version);
            definitions = Map.copyOf(definitions);
            identities = Map.copyOf(identities);
            authorities = Set.copyOf(authorities);
            niftyReports = Set.copyOf(niftyReports);
            exposures = List.copyOf(exposures);
            links = List.copyOf(links);
            var configuredDefinitions = definitions;
            if (maximumInputs < 1 || maximumInputs > 128 || definitions.size() > 256 || links.size() > 256
                    || authorities.size() > 256 || niftyReports.size() > 128 || exposures.size() > 128
                    || !definitions.keySet().containsAll(identities.keySet())
                    || identities.entrySet().stream().anyMatch(entry ->
                            !entry.getValue().coordinates().equals(configuredDefinitions.get(entry.getKey()).coordinates()))
                    || definitions.keySet().stream().anyMatch(ref -> !ref.scope().dataset().provider().synthetic())
                    || links.stream().anyMatch(link -> !configuredDefinitions.containsKey(link.left()) || !configuredDefinitions.containsKey(link.right()))) {
                throw new IllegalArgumentException("Invalid or unbounded event policy");
            }
        }
    }

    public record Request(Cut cut, Optional<Cut> comparison, Horizon horizon, List<Pointer> inputs) {
        public Request {
            Objects.requireNonNull(cut);
            Objects.requireNonNull(comparison);
            Objects.requireNonNull(horizon);
            inputs = List.copyOf(inputs);
            if (cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT
                    || comparison.filter(previous -> previous.mode() != cut.mode() || previous.use() != cut.use()
                            || !previous.decisionAt().isBefore(cut.decisionAt())).isPresent()) {
                throw new IllegalArgumentException("Event interpretation requires synthetic knowledge cuts in chronological order");
            }
        }
    }

    public record Contributor(Observation evidence, Optional<Id> document, Definition classification, boolean authoritative,
            Optional<String> identityProof, List<EventEvidence.GrantWitness> permissionEvidence,
            List<Edition> verifiedLineage, EventEvidence.Binding binding) {
        public RevisionRef revision() { return evidence.claim().revision(); }
    }

    public record Component(Field field, String name, Stage stage, Optional<Measurement> measurement, List<Contributor> claims,
            Optional<Contributor> preferred, ComponentState state) { }

    public record Edge(RevisionRef left, RevisionRef right, Relation relation, Optional<String> adjudication) { }
    public record EvidenceGap(Pointer pointer, EventEvidence.Status status) { }
    public record Hypothesis(Channel channel, String rationale, RevisionRef supportingRevision) { }

    public record Lifecycle(Set<Stage> stages, EvidenceState evidence, boolean scheduleKnown, boolean actualKnown,
            Set<TemporalEvidence.Window> legalEffect, List<RevisionRef> nativePredecessors) { }

    public record Relevance(Disposition disposition, Set<Scope> declaredScopes, Set<String> jurisdictions,
            Set<String> subjects, Set<String> sectors, Exposure exposure, List<RevisionRef> exposureEvidence,
            Set<Observation.Coverage> coverage, Set<Novelty> novelty, boolean hasAuthority, EvidenceState evidence) { }

    /** An earlier view is retained as a reference, with the native subjects that prove continuity. */
    public record PriorEvent(String id, String revision, List<Id> sharedSubjects) {
        public PriorEvent { sharedSubjects = List.copyOf(sharedSubjects); }
    }

    public record Comparison(ComparisonState state, List<PriorEvent> earlier, List<EvidenceGap> gaps) {
        public Comparison {
            earlier = List.copyOf(earlier);
            gaps = List.copyOf(gaps);
        }
    }

    public record Event(String id, String revision, Comparison comparison, Coordinates coordinates,
            Lifecycle lifecycle, List<Component> components, Relevance relevance, List<Hypothesis> hypotheses) {
        public Optional<String> comparedRevision() {
            return comparison.earlier().size() == 1
                    ? Optional.of(comparison.earlier().getFirst().revision()).filter(previous -> !previous.equals(revision))
                    : Optional.empty();
        }
        public List<PriorEvent> identityAdjudications() {
            return comparison.earlier().stream().filter(previous -> !previous.id().equals(id)).toList();
        }
        public Expectation expectation() { return Expectation.UNAVAILABLE; }
        public EmpiricalAssessment impact() { return EmpiricalAssessment.UNAVAILABLE; }
    }

    public record Assessment(String id, String taxonomy, String policy, Cut cut, Optional<Cut> comparison, Horizon horizon, List<Event> events,
            List<Edge> relationships, List<EvidenceGap> withheld, Set<RevisionRef> knownLater) { }
}

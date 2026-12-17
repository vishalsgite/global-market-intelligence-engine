package com.zerored.gmie.news;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel.Channel;
import com.zerored.gmie.event.EventModel.EmpiricalAssessment;
import com.zerored.gmie.event.EventModel.Horizon;
import com.zerored.gmie.event.EventModel.Novelty;
import com.zerored.gmie.event.EventModel.Relation;
import com.zerored.gmie.news.FinancialTextInterpreter.*;
import com.zerored.gmie.news.NewsEvidence.Authority;
import com.zerored.gmie.news.NewsEvidence.Edition;
import com.zerored.gmie.news.NewsEvidence.Reporting;
import com.zerored.gmie.news.NewsEvidence.StoryId;
import com.zerored.gmie.news.NewsPlanning.Scope;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.temporal.TemporalEvidence.*;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class NewsModel {
    private NewsModel() { }

    public enum State {
        QUALIFIED, WITHDRAWN, LATER, SUPERSEDED, TEMPORAL, MISSING, EXPIRED, UNAUTHORIZED, INCOMPATIBLE,
        STALE, LANGUAGE_UNSUPPORTED, MODEL_UNAVAILABLE, MEMBERSHIP_UNAVAILABLE, OUT_OF_SCOPE,
        ABSTAINED, CONFLICTED, AMBIGUOUS_EVENT, SUPPORT_CHANGED, ORIGIN_WITHDRAWN, ORIGIN_UNRESOLVED
    }
    public enum Coverage {
        OBSERVED, NO_QUALIFYING_NEWS, MONITORING_FAILED, SOURCE_UNAVAILABLE, PARTIAL, NOT_AUTHORIZED,
        MEMBERSHIP_UNAVAILABLE, FOUND_WITHHELD, MISSING, CONFLICTED
    }
    public enum MonitorState { COMPLETE, PARTIAL, FAILED, UNAVAILABLE }
    public enum SessionTiming { IN_TARGET_SESSION, BEFORE_TARGET_SESSION, CROSSES_SESSION_BOUNDARY, OUTSIDE_TARGET_SESSION, UNRESOLVED }
    public enum Certainty { SCOPED_OFFICIAL, REPORTED, ATTRIBUTED_OPINION, UNVERIFIED, DISPUTED, DENIED }
    public enum Relevance { DIRECT_BUSINESS, CONTEXTUAL_EXPOSURE, SECTOR_CONTEXT }

    public record Policy(String version, Stamp interpreterKnown, int maximumInputs) {
        public Policy {
            version = identifier(version);
            Objects.requireNonNull(interpreterKnown);
            if (interpreterKnown.origin() != Origin.SYNTHETIC || maximumInputs < 1 || maximumInputs > 128) {
                throw new IllegalArgumentException("Invalid synthetic interpretation policy");
            }
        }
    }

    public record Delivery(Edition edition, Scope scope) {
        public Delivery {
            Objects.requireNonNull(edition);
            Objects.requireNonNull(scope);
            if (!edition.pointer().key().dataset().equals(scope.dataset())
                    || edition.article().filter(value -> value.geography() != scope.geography()).isPresent()) {
                throw new IllegalArgumentException("Story does not match delivery scope");
            }
        }
    }

    /** Authorized monitoring assertion for one exact query, based on receipt during a half-open interval. */
    public record Monitor(Scope scope, Pointer pointer, MonitorState state, Window interval, Instant checked, int delivered,
            String routeVersion) {
        public Monitor {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(pointer);
            Objects.requireNonNull(state);
            Objects.requireNonNull(interval);
            Objects.requireNonNull(checked);
            routeVersion = identifier(routeVersion);
            if (!scope.dataset().equals(pointer.key().dataset())
                    || pointer.category() != com.zerored.gmie.source.SourceCatalog.Category.PUBLICATION || pointer.role().isPresent()
                    || checked.isBefore(interval.until()) || delivered < 0 || delivered > 128
                    || (state == MonitorState.FAILED || state == MonitorState.UNAVAILABLE) && delivered != 0) {
                throw new IllegalArgumentException("Invalid news monitoring assertion");
            }
        }

        public String reference() {
            return versionedSourceKey("news-monitor-v1", scope.key(), state.name(), interval.from().toString(),
                    interval.until().toString(), checked.toString(), Integer.toString(delivered), routeVersion);
        }
    }

    public record Request(Cut cut, Optional<Cut> comparison, Horizon horizon, List<Delivery> deliveries, Set<Scope> coverageScopes,
            List<Monitor> monitors) {
        public Request {
            Objects.requireNonNull(cut);
            Objects.requireNonNull(comparison);
            Objects.requireNonNull(horizon);
            var declaredScopes = Set.copyOf(coverageScopes);
            if (!valid(cut) || comparison.filter(earlier -> !valid(earlier) || !earlier.decisionAt().isBefore(cut.decisionAt())).isPresent()
                    || deliveries.size() > 128 || coverageScopes.size() > 32 || monitors.size() > 32
                    || monitors.stream().anyMatch(monitor -> !declaredScopes.contains(monitor.scope()))) {
                throw new IllegalArgumentException("Invalid bounded synthetic news request");
            }
            deliveries = List.copyOf(deliveries);
            coverageScopes = declaredScopes;
            monitors = List.copyOf(monitors);
        }

        public static boolean valid(Cut cut) {
            return cut.mode() == Mode.SYNTHETIC && cut.use() == Use.KNOWN_CONTEXT && cut.validAt().equals(cut.decisionAt());
        }
    }

    public record Timing(Bounds published, Bounds availability, Duration publicationAge, Duration availableAge,
            SessionTiming session, SessionTiming availabilitySession, Optional<Instant> decisionSessionClose, Optional<Duration> remainingSession,
            Optional<ContextModel.HorizonFit> horizonFit, Duration routeMaximumPublicationAge) { }

    public record Support(Observation marker, List<Eligibility.Edition> lineage, List<GrantWitness> grants,
            Optional<Instant> journalVisibleAt, StoryId story, StoryId origin, Reporting reporting, String attributionEvidence,
            String language, String document, EventSpan occurrence, Timing timing, ConstituentPlan.Result scopeProof) {
        public Support {
            lineage = List.copyOf(lineage);
            grants = List.copyOf(grants);
        }
        public RevisionRef revision() { return marker.claim().revision(); }
    }

    public record Finding(Component component, Optional<String> segment, Assertion assertion, Sentiment sentiment,
            Materiality materiality, Severity severity, Urgency urgency, Certainty certainty, Authority sourceAuthority,
            Relevance relevance, Optional<Channel> possibleChannel, Span subject, Span clause, Optional<Span> commentator,
            Optional<Span> mentionedEntity, String meaning, Support support) { }

    public record SourceStatus(Scope scope, RevisionRef edition, State state, Optional<ConstituentPlan.State> authority) { }

    public record Event(String id, String assessmentId, Target target, State state, Sentiment sentiment, Novelty novelty,
            Optional<Bounds> originalPublication, List<Finding> findings, Set<Relation> relationships, Set<RevisionRef> contributors) {
        public Event {
            findings = List.copyOf(findings);
            relationships = Set.copyOf(relationships);
            contributors = Set.copyOf(contributors);
        }
    }

    public record CoverageView(Coverage state, Optional<Window> interval, Optional<Instant> checked,
            Optional<Instant> latestPublication, Optional<RevisionRef> monitoringEdition,
            Optional<EventEvidence.Binding> monitoringBinding) { }
    public record Aggregate(Target target, List<Event> events, Set<Sentiment> evidence, boolean unresolved,
            Optional<Instant> latestPublication, Set<Coverage> coverage) {
        public Aggregate {
            events = List.copyOf(events);
            evidence = Set.copyOf(evidence);
            coverage = Set.copyOf(coverage);
        }
    }

    public record Assessment(String policy, String interpreter, Cut cut, Horizon horizon, State state, List<Event> events,
            List<SourceStatus> sources, Map<Scope, CoverageView> coverage, List<Aggregate> aggregates,
            Map<RevisionRef, EventEvidence.Binding> bindings, Map<RevisionRef, EventEvidence.Binding> comparisonBindings) {
        public Assessment {
            events = List.copyOf(events);
            sources = List.copyOf(sources);
            coverage = Map.copyOf(coverage);
            aggregates = List.copyOf(aggregates);
            bindings = Map.copyOf(bindings);
            comparisonBindings = Map.copyOf(comparisonBindings);
        }

        public EmpiricalAssessment empirical() { return EmpiricalAssessment.UNAVAILABLE; }
    }
}

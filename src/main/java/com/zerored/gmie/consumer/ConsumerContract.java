package com.zerored.gmie.consumer;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentAuthority.MembershipStatus;
import com.zerored.gmie.constituent.ConstituentAuthority.RelationKind;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.context.ContextModel.HorizonFit;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventModel.Channel;
import com.zerored.gmie.event.EventModel.Novelty;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.news.FinancialTextInterpreter.*;
import com.zerored.gmie.news.NewsEvidence.Geography;
import com.zerored.gmie.news.NewsEvidence.Reporting;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning.SectorTarget;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.temporal.TemporalEvidence.Bounds;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Precision;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Immutable in-process fixture exchange. Independent of a transport or persistence protocol. */
public final class ConsumerContract {
    public static final String VERSION = "constituent-exchange-v1";
    private ConsumerContract() { }

    public enum Role { CONSTITUENT_ENGINE, OPERATIONS }
    public enum Purpose { HISTORICAL_FEATURE_RESEARCH, LIVE_FORECAST }
    public enum Category { COMPANY_NEWS, RELATIONSHIP_NEWS, SECTOR_NEWS, MACRO, GLOBAL_MARKET, SURPRISE, SESSION }
    public enum CoverageRequirement { BEST_EFFORT, COMPLETE_DECLARED_SCOPES }
    public enum ResponseState { AVAILABLE, INCOMPATIBLE, AUTHORIZATION_DENIED, SUPPORT_CHANGED }
    public enum State {
        QUALIFIED, DEGRADED, UNSUPPORTED_TAXONOMY, EXCLUDED, AMBIGUOUS_IDENTITY, MEMBERSHIP_UNAVAILABLE,
        TEMPORALLY_UNAVAILABLE, AUTHORIZATION_DENIED, SCOPE_MISMATCH, HISTORICAL_EVIDENCE_UNAVAILABLE
    }
    public enum EventState { QUALIFIED, CORRECTION, WITHDRAWAL, CONFLICT, UNRESOLVED_REPLACEMENT }
    public enum CoverageState {
        OBSERVED, NO_QUALIFYING_NEWS, FOUND_WITHHELD, PARTIAL, MISSING, MONITORING_FAILED, SOURCE_UNAVAILABLE,
        AUTHORIZATION_DENIED, MEMBERSHIP_UNAVAILABLE, CONFLICT
    }
    public enum ContextState { QUALIFIED, UNAVAILABLE, AUTHORIZATION_DENIED }
    public enum CohortCoverage { COMPLETE_DECLARED_FIXTURE_COHORT }

    /** The optional qualifier must resolve exactly to the specified company at the requested cutoff. */
    public record Selection(Target target, Optional<ConstituentPlan.AliasText> alias) {
        public Selection {
            Objects.requireNonNull(target);
            Objects.requireNonNull(alias);
            if (target instanceof SectorTarget && alias.isPresent()) throw new IllegalArgumentException("Sector alias is unsupported");
        }
    }

    /** The evidence window is inclusive on both ends. Monitoring intervals retain their own half-open bounds. */
    public record Request(String version, String policyVersion, String attemptId, Role role, Purpose purpose, String index,
            List<Selection> targets, Cut decision, EventSpan effective, Optional<Cut> comparison, EventModel.Horizon horizon,
            Set<Category> categories, CoverageRequirement coverage, Optional<Cut> consumerKnowledge) {
        public Request {
            version = identifier(version);
            policyVersion = identifier(policyVersion);
            attemptId = identifier(attemptId);
            index = identifier(index);
            Objects.requireNonNull(role);
            Objects.requireNonNull(purpose);
            Objects.requireNonNull(horizon);
            Objects.requireNonNull(coverage);
            Objects.requireNonNull(effective);
            targets = List.copyOf(targets);
            categories = Set.copyOf(categories);
            if (targets.isEmpty() || targets.size() > 32 || targets.stream().map(Selection::target).distinct().count() != targets.size()
                    || categories.isEmpty() || !NewsModel.Request.valid(decision) || effective.through().isAfter(decision.decisionAt())
                    || comparison.filter(value -> !NewsModel.Request.valid(value) || !value.decisionAt().isBefore(decision.decisionAt())).isPresent()
                    || consumerKnowledge.filter(value -> !NewsModel.Request.valid(value)
                        || value.decisionAt().isBefore(decision.decisionAt())).isPresent()) {
                throw new IllegalArgumentException("Invalid bounded point-in-time constituency request");
            }
        }
    }

    public record GrantRef(String id, int revision, Instant expires) { }
    public record EvidenceRef(String edition, Optional<String> predecessor, List<String> lineage, Optional<Instant> journalVisible) {
        public EvidenceRef { lineage = List.copyOf(lineage); }
    }
    public record Clock(Bounds bounds, Precision precision) { }
    public record Timing(EventSpan occurrence, Optional<Bounds> originalPublication, Clock editionPublication, Clock receipt,
            Clock firstKnown, Clock qualification, Bounds available, Duration publicationAge) { }
    public record Publication(String provider, String dataset, String route, String publisher, String story,
            String originPublisher, String originStory, Reporting reporting) { }
    public record Relation(RelationKind type, boolean actorToConstituent, Optional<String> actor, EvidenceRef authority) { }
    public record Finding(Component component, Assertion assertion, Sentiment sentiment, Materiality materiality,
            Severity severity, Urgency urgency, NewsModel.Certainty certainty, NewsModel.Relevance relevance, Optional<Channel> channel,
            Optional<String> segment, Optional<Relation> relationship, EvidenceRef evidence,
            Optional<Publication> publication, Timing timing, List<GrantRef> grants) {
        public Finding { grants = List.copyOf(grants); }
    }

    public record Event(String economicId, Optional<String> newsAssessmentId, EventState state, Optional<Sentiment> sentiment, Novelty novelty,
            Optional<String> previousEconomicId, Optional<String> previousNewsAssessmentId, Optional<Bounds> originalPublication,
            List<EvidenceRef> editions, List<Finding> findings, List<GrantRef> grants) {
        public Event {
            editions = List.copyOf(editions);
            findings = List.copyOf(findings);
            grants = List.copyOf(grants);
        }
    }

    public record Assignment(SectorTarget sector, ConstituentAuthority.Classification classification,
            EvidenceRef assignment, EvidenceRef taxonomy) { }
    public record Authority(ConstituentPlan.State state, MembershipStatus atEffective, MembershipStatus atDecision,
            Optional<CohortCoverage> cohortCoverage, String version, Optional<EvidenceRef> membership, Optional<EvidenceRef> identity,
            List<Assignment> assignments, List<GrantRef> grants) {
        public Authority {
            assignments = List.copyOf(assignments);
            grants = List.copyOf(grants);
        }
    }

    public record Coverage(String scope, Category category, Geography geography, CoverageState state, Optional<Window> interval,
            Optional<Instant> checked, Optional<Instant> latestEligiblePublication, Optional<EvidenceRef> monitoring,
            List<GrantRef> grants) {
        public Coverage { grants = List.copyOf(grants); }
    }
    public record Disposition(String scope, Category category, NewsModel.State state) { }
    public record ConsumerAvailability(Instant availableAt, Cut witnessedAt, EvidenceRef witness, List<GrantRef> grants) {
        public ConsumerAvailability { grants = List.copyOf(grants); }
    }

    public record Item(String assessmentId, Target target, State state, Optional<Authority> authority,
            List<Event> events, List<Coverage> coverage, List<Disposition> dispositions, boolean coverageSufficient,
            List<GrantRef> grants, Optional<Instant> earliestGrantExpiry, Optional<ConsumerAvailability> consumerAvailability) {
        public Item {
            events = List.copyOf(events);
            coverage = List.copyOf(coverage);
            dispositions = List.copyOf(dispositions);
            grants = List.copyOf(grants);
        }
    }

    public record ContextEvidence(EvidenceRef reference, Optional<Clock> source, Optional<Clock> availability) { }
    public record Session(String id, String calendarVersion, LocalDate tradingDate, GlobalSession.Segment segment,
            Optional<Window> window, HorizonFit horizonFit) { }

    /** Request-level context. No constituent sentiment or company-level impact is attached to these references. */
    public record Context(Category category, ContextState state, Optional<String> assessmentId,
            List<ContextEvidence> evidence, Optional<Session> session, List<GrantRef> grants) {
        public Context {
            evidence = List.copyOf(evidence);
            grants = List.copyOf(grants);
        }
    }

    public record Response(String version, String policyVersion, String attemptId, Role role, Purpose purpose, String index,
            Cut decision, EventSpan effective, Optional<Cut> comparison, EventModel.Horizon horizon, Set<Category> categories,
            CoverageRequirement coverageRequirement, ResponseState state, Optional<String> newsPolicy, Optional<String> interpreter,
            List<Item> items, List<Context> context) {
        public Response {
            categories = Set.copyOf(categories);
            items = List.copyOf(items);
            context = List.copyOf(context);
        }
    }
}

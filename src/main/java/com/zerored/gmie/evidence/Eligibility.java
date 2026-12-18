package com.zerored.gmie.evidence;

import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class Eligibility {
    public enum Reason {
        ELIGIBLE, UNSUPPORTED_OPERATION, SCHEDULE_ONLY, ENTITLEMENT_DENIED, SCOPE_MISMATCH, SOURCE_NOT_QUALIFIED,
        FUTURE_CUTOFF, POLICY_MISSING, TEMPORAL, STALE, HISTORY_UNRESOLVED, REVISION
    }

    /** Age is measured from the oldest possible provider observation time. */
    public record RolePolicy(Duration maximumClockWidth, Optional<Duration> maximumObservationAge) {
        public RolePolicy {
            Objects.requireNonNull(maximumClockWidth);
            Objects.requireNonNull(maximumObservationAge);
            if (maximumClockWidth.isNegative() || maximumObservationAge.filter(age -> age.isZero() || age.isNegative()).isPresent()) {
                throw new IllegalArgumentException("Invalid temporal or freshness policy");
            }
        }

        public boolean stale(Duration age) {
            return maximumObservationAge.filter(limit -> age.compareTo(limit) > 0).isPresent();
        }
    }

    /** Authorized references only, ordered from the original edition to the evaluated head. */
    public record Edition(RevisionRef reference, String assertionFingerprint) { }

    public record Decision(Reason reason, Entitlement.Decision entitlement,
            Optional<TemporalEvidence.Decision> temporal, Optional<RevisionRules.Status> revision, List<Edition> lineage) {
        public Decision {
            lineage = List.copyOf(lineage);
        }

        public Decision(Reason reason, Entitlement.Decision entitlement,
                Optional<TemporalEvidence.Decision> temporal, Optional<RevisionRules.Status> revision) {
            this(reason, entitlement, temporal, revision, List.of());
        }

        public boolean eligible() {
            return reason == Reason.ELIGIBLE;
        }
    }

    private final Entitlement entitlements;
    private final Map<Role, RolePolicy> policies;

    public Eligibility(Entitlement entitlements, Map<Role, RolePolicy> policies) {
        this.entitlements = Objects.requireNonNull(entitlements);
        this.policies = Map.copyOf(policies);
        validatePolicies(this.policies);
    }

    public static void validatePolicies(Map<Role, RolePolicy> policies) {
        if (policies.containsKey(Role.CURRENT_MARKET)
                && policies.get(Role.CURRENT_MARKET).maximumObservationAge().isEmpty()) {
            throw new IllegalArgumentException("A current-market role requires an explicit age limit");
        }
    }

    public Decision evaluate(QualifiedRevision candidate, Dataset dataset, Cut cut, Entitlement.Request request,
            Collection<QualifiedRevision> history) {
        return evaluate(candidate, dataset, cut, request, history, candidate.observation().role());
    }

    public Decision evaluate(QualifiedRevision candidate, Dataset dataset, Cut cut, Entitlement.Request request,
            Collection<QualifiedRevision> history, Role role) {
        Objects.requireNonNull(role);
        var grant = entitlements.evaluate(request);
        var observation = candidate.observation();
        var scope = request.scope();
        if (!scope.operation().boundary().acceptsObservationEligibility()) {
            return result(Reason.UNSUPPORTED_OPERATION, grant);
        }
        if (!grant.allowed()) {
            return result(Reason.ENTITLEMENT_DENIED, grant);
        }
        var origin = candidate.fingerprintPermission().scope();
        if (!matches(scope, observation, dataset) || !matches(origin, observation, dataset)
                || cut.mode() != TemporalEvidence.Mode.SYNTHETIC) {
            return result(Reason.SCOPE_MISMATCH, grant);
        }
        if (dataset.qualification() != Qualification.QUALIFIED) {
            return result(Reason.SOURCE_NOT_QUALIFIED, grant);
        }
        if (cut.decisionAt().isAfter(grant.evaluatedAt())) {
            return result(Reason.FUTURE_CUTOFF, grant);
        }

        if (observation.category() == Category.SCHEDULE && cut.use() == TemporalEvidence.Use.EFFECTIVE_STATE) {
            return result(Reason.SCHEDULE_ONLY, grant);
        }

        boolean nativeMarket = MarketContext.nativeMarket(observation);
        if (nativeMarket) {
            if (!MarketContext.supports(observation, role)) {
                return result(Reason.SCOPE_MISMATCH, grant);
            }
            grant = entitlements.evaluate(Entitlement.Request.withoutRetention(MarketContext.scope(scope, role)));
            if (!grant.allowed()) {
                return result(Reason.ENTITLEMENT_DENIED, grant);
            }
            if (cut.decisionAt().isAfter(grant.evaluatedAt())) {
                return result(Reason.FUTURE_CUTOFF, grant);
            }
        } else if (role != observation.role()) {
            return result(Reason.SCOPE_MISMATCH, grant);
        }

        var policy = policies.get(role);
        if (policy == null) {
            return result(Reason.POLICY_MISSING, grant);
        }
        var clocks = nativeMarket ? MarketContext.knowledgeClocks(observation) : observation.temporal();
        var temporal = clocks.at(cut, policy.maximumClockWidth());
        if (!temporal.eligible()) {
            return new Decision(Reason.TEMPORAL, grant, Optional.of(temporal), Optional.empty());
        }
        if (nativeMarket && !MarketContext.applies(observation, role, cut)
                || !nativeMarket && role == Role.CURRENT_MARKET
                    && observation.temporal().valid().filter(session -> !session.contains(cut.decisionAt())).isPresent()) {
            var closed = new TemporalEvidence.Decision(TemporalEvidence.Reason.OUTSIDE_VALIDITY, Optional.empty());
            return new Decision(Reason.TEMPORAL, grant, Optional.of(closed), Optional.empty());
        }
        if (observation.category() == Category.MARKET
                && (role != Role.HISTORICAL_RESEARCH || policy.maximumObservationAge().isPresent())
                && observation.claim().change() != Observation.Change.WITHDRAWAL) {
            var observed = observation.temporal().clocks().get(Field.PROVIDER_OBSERVATION);
            var observedTime = observed == null
                    ? new TemporalEvidence.Decision(TemporalEvidence.Reason.MISSING_EVIDENCE, Optional.of(Field.PROVIDER_OBSERVATION))
                    : TemporalEvidence.check(Field.PROVIDER_OBSERVATION, observed, cut, policy.maximumClockWidth());
            if (!observedTime.eligible()) {
                return new Decision(Reason.TEMPORAL, grant, Optional.of(observedTime), Optional.empty());
            }
            var age = Duration.between(observed.bounds().orElseThrow().earliest(), cut.decisionAt());
            if (policy.stale(age)) {
                return result(Reason.STALE, grant);
            }
        }

        if (history.size() > RevisionRules.MAX_HISTORY) {
            throw new IllegalArgumentException("Revision history exceeds foundation limit");
        }
        var visible = new ArrayList<QualifiedRevision>();
        var unavailable = new HashSet<RevisionRef>();
        var historicalCut = new Cut(cut.decisionAt(), cut.validAt(), cut.mode(),
                TemporalEvidence.Use.KNOWN_CONTEXT, cut.position());
        var target = observation.claim().revision();
        for (var previous : history) {
            var evidence = previous.observation();
            if (!target.sameSubject(evidence.claim().revision())) {
                continue;
            }
            if (!matches(previous.fingerprintPermission().scope(), evidence, dataset) || evidence.category() != observation.category()
                    || MarketContext.nativeMarket(evidence) != nativeMarket) {
                return result(Reason.HISTORY_UNRESOLVED, grant);
            }
            // The request's policy applies to native lineage. The predecessor's earlier view is irrelevant.
            var previousPolicy = nativeMarket ? policy : policies.get(evidence.role());
            if (previousPolicy == null) {
                return result(Reason.HISTORY_UNRESOLVED, grant);
            }
            var historyClocks = nativeMarket ? MarketContext.knowledgeClocks(evidence) : evidence.temporal();
            var clock = historyClocks.at(historicalCut, previousPolicy.maximumClockWidth());
            if (clock.eligible()) {
                visible.add(previous);
            } else if (historyClocks.knownUnavailable(clock, historicalCut)) {
                unavailable.add(evidence.claim().revision());
            } else if (clock.reason() != TemporalEvidence.Reason.OUTSIDE_VALIDITY) {
                return new Decision(Reason.HISTORY_UNRESOLVED, grant, Optional.of(clock), Optional.empty());
            }
        }
        var revision = RevisionRules.evaluate(candidate, visible, unavailable);
        boolean verified = revision == RevisionRules.Status.CURRENT || revision == RevisionRules.Status.WITHDRAWN
                && observation.claim().change() == Observation.Change.WITHDRAWAL;
        return new Decision(revision == RevisionRules.Status.CURRENT ? Reason.ELIGIBLE : Reason.REVISION,
                grant, Optional.of(temporal), Optional.of(revision),
                verified ? RevisionRules.lineage(candidate, visible) : List.of());
    }

    public static boolean matches(Entitlement.Scope scope, Observation observation, Dataset dataset) {
        return scope.dataset().equals(dataset.id()) && scope.route() == dataset.route()
                && scope.entitlementReference().equals(dataset.entitlementReference())
                && scope.artifactOrField().equals(observation.category().name())
                && observation.claim().revision().scope().dataset().equals(dataset.id());
    }

    private static Decision result(Reason reason, Entitlement.Decision grant) {
        return new Decision(reason, grant, Optional.empty(), Optional.empty());
    }
}

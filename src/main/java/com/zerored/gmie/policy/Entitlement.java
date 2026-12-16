package com.zerored.gmie.policy;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Route;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Exact-scope policy snapshot. Phase 4.1A authorizes synthetic actions exclusively. */
public final class Entitlement {
    public enum Operation {
        AUTO_ACQUIRE(Boundary.ACQUISITION),
        MANUAL_ACQUIRE(Boundary.ACQUISITION),
        FINGERPRINT(Boundary.FINGERPRINT),
        RAW_RETENTION(Boundary.RAW_RETENTION),
        NORMALIZED_RETENTION(Boundary.OBSERVATION_RETENTION),
        HISTORICAL_RETENTION(Boundary.OBSERVATION_RETENTION),
        DERIVE(Boundary.ANALYTICS),
        FEATURE(Boundary.ANALYTICS),
        TRAIN(Boundary.ANALYTICS),
        INTERNAL_PUBLISH(Boundary.INTERNAL_PUBLICATION),
        EXTERNAL_PUBLISH(Boundary.EXTERNAL_TRANSFER),
        REDISTRIBUTE(Boundary.EXTERNAL_TRANSFER),
        RESEARCH(Boundary.ANALYTICS);

        private final Boundary boundary;

        Operation(Boundary boundary) {
            this.boundary = boundary;
        }

        public Boundary boundary() {
            return boundary;
        }
    }

    public enum Boundary {
        ACQUISITION, FINGERPRINT, RAW_RETENTION, OBSERVATION_RETENTION, ANALYTICS,
        INTERNAL_PUBLICATION, EXTERNAL_TRANSFER;

        public boolean acceptsObservationEligibility() {
            return this == OBSERVATION_RETENTION || this == ANALYTICS || this == INTERNAL_PUBLICATION;
        }

        private boolean requiresRetentionLimit() {
            return this == RAW_RETENTION || this == OBSERVATION_RETENTION;
        }
    }
    public enum Purpose { FIXTURE, RESEARCH, FORECAST, OPERATIONS }
    public enum Environment { SYNTHETIC, LIVE, HISTORICAL }
    public enum Destination { IN_MEMORY, INTERNAL, EXTERNAL, FIXTURE_STORAGE }
    public enum Effect { ALLOW, CONDITIONAL, DENY, REVOKE }
    public enum Status { ALLOWED, ALLOWED_WITH_CONDITIONS, DENIED, UNKNOWN, EXPIRED, REVOKED, NOT_APPLICABLE }
    public enum Reason {
        MATCH, NO_GRANT, NOT_YET_EFFECTIVE, EXPIRED, REVOKED, EXPLICIT_DENIAL, CONFLICT,
        UNTRUSTED_EVIDENCE, CONDITION_UNKNOWN, CONDITION_FAILED, SYNTHETIC_FENCE
    }

    public record Scope(DatasetId dataset, Route route, String artifactOrField, Environment environment,
            Purpose purpose, Destination destination, Operation operation, String entitlementReference) {
        public Scope {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(route);
            artifactOrField = identifier(artifactOrField);
            Objects.requireNonNull(environment);
            Objects.requireNonNull(purpose);
            Objects.requireNonNull(destination);
            Objects.requireNonNull(operation);
            entitlementReference = identifier(entitlementReference);
        }

        public Scope forOperation(Operation nextOperation) {
            return new Scope(dataset, route, artifactOrField, environment, purpose, destination,
                    nextOperation, entitlementReference);
        }
    }

    public record Request(Scope scope, Optional<Duration> retention) {
        public Request {
            Objects.requireNonNull(scope);
            Objects.requireNonNull(retention);
            if (retention.filter(Duration::isNegative).isPresent()) {
                throw new IllegalArgumentException("Retention duration cannot be negative");
            }
        }

        public static Request withoutRetention(Scope scope) {
            return new Request(scope, Optional.empty());
        }
    }

    public sealed interface Condition permits MaximumRetention, Unenforceable { }

    public record MaximumRetention(Duration duration) implements Condition {
        public MaximumRetention {
            Objects.requireNonNull(duration);
            if (duration.isNegative()) {
                throw new IllegalArgumentException("Invalid maximum retention");
            }
        }
    }

    public record Unenforceable(String reference) implements Condition {
        public Unenforceable {
            reference = identifier(reference);
        }
    }

    public record Evidence(String authority, String version, String reference) {
        public Evidence {
            authority = identifier(authority);
            version = identifier(version);
            reference = identifier(reference);
        }
    }

    public record Grant(String id, int revision, Scope scope, Effect effect, Instant knownAt,
            Instant effectiveFrom, Instant expiresAt, Evidence evidence, List<Condition> conditions) {
        public Grant {
            id = identifier(id);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(effect);
            Objects.requireNonNull(knownAt);
            Objects.requireNonNull(effectiveFrom);
            Objects.requireNonNull(expiresAt);
            Objects.requireNonNull(evidence);
            conditions = List.copyOf(conditions);
            if (revision < 1 || !effectiveFrom.isBefore(expiresAt) || conditions.size() > 16
                    || (effect == Effect.CONDITIONAL) != !conditions.isEmpty()) {
                throw new IllegalArgumentException("Invalid grant revision, validity, or conditions");
            }
        }
    }

    public record Decision(Scope scope, Instant evaluatedAt, Status status, Reason reason, List<Grant> evidence) {
        public Decision {
            evidence = List.copyOf(evidence);
        }

        public boolean allowed() {
            return status == Status.ALLOWED || status == Status.ALLOWED_WITH_CONDITIONS;
        }
    }

    private final Clock clock;
    private final Set<Evidence> trustedEvidence;
    private final List<Grant> grants;

    public Entitlement(Clock clock, Set<Evidence> trustedEvidence, Collection<Grant> grants) {
        if (grants.size() > 1024 || trustedEvidence.size() > 1024) {
            throw new IllegalArgumentException("Entitlement snapshot exceeds foundation limits");
        }
        this.clock = Objects.requireNonNull(clock);
        this.trustedEvidence = Set.copyOf(trustedEvidence);
        this.grants = List.copyOf(grants);
        var scopes = new HashMap<String, Scope>();
        for (var grant : this.grants) {
            var existing = scopes.putIfAbsent(grant.id(), grant.scope());
            if (existing != null && !existing.equals(grant.scope())) {
                throw new IllegalArgumentException("Grant revisions cannot change scope");
            }
        }
    }

    public Decision evaluate(Request request) {
        var scope = request.scope();
        var now = clock.instant();
        if (!scope.dataset().provider().synthetic() || scope.route() != Route.IN_MEMORY
                || scope.environment() != Environment.SYNTHETIC || !syntheticDestinationAllowed(scope)
                || scope.purpose() != Purpose.FIXTURE
                || scope.operation().boundary() == Boundary.EXTERNAL_TRANSFER) {
            return decision(scope, now, Status.NOT_APPLICABLE, Reason.SYNTHETIC_FENCE, List.of());
        }

        var matching = grants.stream().filter(grant -> grant.scope().equals(scope)).toList();
        var selected = new HashMap<String, Grant>();
        var effective = matching.stream().filter(grant -> !grant.knownAt().isAfter(now)
                && !grant.effectiveFrom().isAfter(now)).toList();
        for (var grant : effective) {
            selected.merge(grant.id(), grant, (a, b) -> a.revision() >= b.revision() ? a : b);
        }
        var latest = new ArrayList<>(selected.values());
        latest.sort(Comparator.comparing(Grant::id));
        if (latest.isEmpty()) {
            return decision(scope, now, Status.UNKNOWN,
                    matching.isEmpty() ? Reason.NO_GRANT : Reason.NOT_YET_EFFECTIVE, latest);
        }
        if (effective.stream().anyMatch(grant -> {
            var head = selected.get(grant.id());
            return grant.revision() == head.revision() && !grant.equals(head);
        })) {
            return decision(scope, now, Status.DENIED, Reason.CONFLICT, effective.stream()
                    .filter(grant -> grant.revision() == selected.get(grant.id()).revision())
                    .distinct().sorted(Comparator.comparing(Grant::id).thenComparing(Grant::toString)).toList());
        }
        if (latest.stream().anyMatch(grant -> !trustedEvidence.contains(grant.evidence()))) {
            return decision(scope, now, Status.UNKNOWN, Reason.UNTRUSTED_EVIDENCE, latest);
        }
        if (latest.stream().anyMatch(grant -> grant.effect() == Effect.REVOKE)) {
            return decision(scope, now, Status.REVOKED, Reason.REVOKED, latest);
        }
        var active = latest.stream().filter(grant -> now.isBefore(grant.expiresAt())).toList();
        if (active.isEmpty()) {
            return decision(scope, now, Status.EXPIRED, Reason.EXPIRED, latest);
        }
        if (active.stream().anyMatch(grant -> grant.effect() == Effect.DENY)) {
            return decision(scope, now, Status.DENIED, Reason.EXPLICIT_DENIAL, latest);
        }
        var conditions = active.stream().flatMap(grant -> grant.conditions().stream()).toList();
        var retentionRequired = scope.operation().boundary().requiresRetentionLimit();
        var bounds = conditions.stream().filter(MaximumRetention.class::isInstance)
                .map(MaximumRetention.class::cast).toList();
        if (conditions.stream().anyMatch(Unenforceable.class::isInstance)
                || (retentionRequired && bounds.isEmpty())
                || (!bounds.isEmpty() && request.retention().isEmpty())) {
            return decision(scope, now, Status.DENIED, Reason.CONDITION_UNKNOWN, latest);
        }
        if (bounds.stream().anyMatch(bound -> request.retention().orElseThrow().compareTo(bound.duration()) > 0)) {
            return decision(scope, now, Status.DENIED, Reason.CONDITION_FAILED, latest);
        }
        return decision(scope, now, conditions.isEmpty() ? Status.ALLOWED : Status.ALLOWED_WITH_CONDITIONS,
                Reason.MATCH, latest);
    }

    private static boolean syntheticDestinationAllowed(Scope scope) {
        return switch (scope.destination()) {
            case IN_MEMORY -> true;
            case FIXTURE_STORAGE -> switch (scope.operation()) {
                case NORMALIZED_RETENTION, HISTORICAL_RETENTION, RESEARCH, INTERNAL_PUBLISH -> true;
                default -> false;
            };
            case INTERNAL, EXTERNAL -> false;
        };
    }

    private static Decision decision(Scope scope, Instant now, Status status, Reason reason, List<Grant> evidence) {
        return new Decision(scope, now, status, reason, evidence);
    }
}

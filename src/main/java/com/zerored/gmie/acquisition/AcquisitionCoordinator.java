package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.evidence.Observation.Quality;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Resolution;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Synthetic-only authorization, read, validation and purpose-specific evaluation. */
public final class AcquisitionCoordinator {
    public enum Outcome { ACCEPTED, REJECTED, WITHHELD }

    public record Plan(SourceAdapter.Query query, Entitlement.Scope scope, Entitlement.Request use, Cut cut) {
        public Plan {
            Objects.requireNonNull(query);
            Objects.requireNonNull(scope);
            Objects.requireNonNull(use);
            Objects.requireNonNull(cut);
        }
    }

    // Only the coordinator can create a permit, immediately after the acquisition check.
    public static final class ReadPermit {
        private final SourceAdapter.Query query;

        private ReadPermit(SourceAdapter.Query query) {
            this.query = query;
        }

        SourceAdapter.Query query() {
            return query;
        }
    }

    public record Item(Outcome outcome, Quality quality, Optional<Entitlement.Decision> fingerprintPermission,
            Optional<Eligibility.Decision> eligibility, Optional<QualifiedRevision> accepted) { }

    public record Batch(Coverage coverage, Resolution resolution, Optional<Entitlement.Decision> acquisition,
            List<Item> items) {
        public Batch {
            items = List.copyOf(items);
        }
    }

    private final SourceCatalog catalog;
    private final Entitlement entitlements;
    private final EvidenceValidator validator;
    private final Eligibility eligibility;
    private final Map<DatasetId, SourceAdapter> sources;
    private final MeterRegistry metrics;

    public AcquisitionCoordinator(SourceCatalog catalog, Entitlement entitlements,
            Map<Role, Eligibility.RolePolicy> rolePolicies, Collection<? extends SourceAdapter> sources, MeterRegistry metrics) {
        this.catalog = Objects.requireNonNull(catalog);
        this.entitlements = Objects.requireNonNull(entitlements);
        this.validator = new EvidenceValidator(entitlements);
        this.eligibility = new Eligibility(entitlements, rolePolicies);
        this.metrics = Objects.requireNonNull(metrics);
        if (sources.size() > 64) {
            throw new IllegalArgumentException("Synthetic adapter count exceeds foundation limit");
        }
        var index = new HashMap<DatasetId, SourceAdapter>();
        for (var source : sources) {
            if (index.putIfAbsent(source.dataset(), source) != null) {
                throw new IllegalArgumentException("Duplicate synthetic adapter");
            }
        }
        this.sources = Map.copyOf(index);
    }

    public Batch acquire(Plan plan, Collection<QualifiedRevision> history) {
        if (history.size() > RevisionRules.MAX_HISTORY - plan.query().limit()) {
            throw new IllegalArgumentException("Revision history exceeds foundation limit");
        }
        var snapshot = List.copyOf(history);
        var scope = plan.scope();
        var source = sources.get(plan.query().dataset());
        var lookup = catalog.resolve(plan.query().dataset(), plan.query().capability(),
                source != null && source.supports(plan.query().capability()));
        if (lookup.resolution() != Resolution.RESOLVED) {
            metrics.counter("gmie.synthetic.acquisition", "result", lookup.resolution().name()).increment();
            return new Batch(coverage(lookup.resolution()), lookup.resolution(), Optional.empty(), List.of());
        }
        var dataset = lookup.dataset().orElseThrow();
        if (!matchesPlan(plan, dataset)) {
            metrics.counter("gmie.synthetic.acquisition", "result", "SCOPE_MISMATCH").increment();
            return new Batch(Coverage.PROVIDER_UNAUTHORIZED, Resolution.RESOLVED, Optional.empty(), List.of());
        }

        var acquisition = entitlements.evaluate(Entitlement.Request.withoutRetention(scope));
        metrics.counter("gmie.synthetic.entitlement", "status", acquisition.status().name()).increment();
        if (!acquisition.allowed()) {
            return new Batch(Coverage.PROVIDER_UNAUTHORIZED, Resolution.RESOLVED, Optional.of(acquisition), List.of());
        }
        var response = Objects.requireNonNull(source).read(new ReadPermit(plan.query()));
        var items = new ArrayList<Item>();
        var checked = response.observations().stream()
                .map(observation -> validator.qualify(observation, dataset, scope)).toList();
        var observedVersions = checked.stream().flatMap(result -> result.revision().stream()).toList();
        var acceptedEarlier = new ArrayList<QualifiedRevision>();
        for (var evidence : checked) {
            if (!evidence.quality().valid() || evidence.revision().isEmpty()) {
                var outcome = evidence.quality().valid() ? Outcome.WITHHELD : Outcome.REJECTED;
                items.add(new Item(outcome, evidence.quality(), evidence.permission(), Optional.empty(), Optional.empty()));
                metrics.counter("gmie.synthetic.validation", "result", outcome.name()).increment();
                continue;
            }
            var revision = evidence.revision().orElseThrow();
            var workingHistory = new ArrayList<>(snapshot);
            var ref = revision.observation().claim().revision();
            observedVersions.stream().filter(other -> !revision.sameAssertion(other)).forEach(workingHistory::add);
            acceptedEarlier.stream().filter(previous -> ref.equals(previous.observation().claim().revision()))
                    .findFirst().ifPresent(workingHistory::add);
            var decision = eligibility.evaluate(revision, dataset, plan.cut(), plan.use(), workingHistory);
            var outcome = decision.eligible() ? Outcome.ACCEPTED : Outcome.WITHHELD;
            if (decision.eligible()) {
                acceptedEarlier.add(revision);
            }
            items.add(new Item(outcome, evidence.quality(), evidence.permission(), Optional.of(decision),
                    decision.eligible() ? Optional.of(revision) : Optional.empty()));
            metrics.counter("gmie.synthetic.eligibility", "result", decision.reason().name()).increment();
        }
        return new Batch(response.coverage(), Resolution.RESOLVED, Optional.of(acquisition), items);
    }

    private static boolean matchesPlan(Plan plan, Dataset dataset) {
        var scope = plan.scope();
        var operation = scope.operation();
        var use = plan.use().scope();
        return scope.forOperation(use.operation()).equals(use)
                && (operation == Entitlement.Operation.AUTO_ACQUIRE || operation == Entitlement.Operation.MANUAL_ACQUIRE)
                && switch (use.operation()) {
                    case DERIVE, FEATURE, TRAIN, RESEARCH, NORMALIZED_RETENTION, HISTORICAL_RETENTION,
                            INTERNAL_PUBLISH -> true;
                    default -> false;
                }
                && plan.cut().mode() == com.zerored.gmie.temporal.TemporalEvidence.Mode.SYNTHETIC
                && scope.dataset().equals(dataset.id()) && scope.route() == dataset.route()
                && scope.entitlementReference().equals(dataset.entitlementReference())
                && scope.artifactOrField().equals(plan.query().category().name())
                && dataset.categories().contains(plan.query().category());
    }

    private static Coverage coverage(Resolution resolution) {
        return switch (resolution) {
            case LICENSING_BLOCKED -> Coverage.LICENSING_BLOCKED;
            case PROVIDER_DISABLED -> Coverage.PROVIDER_DISABLED;
            case NOT_QUALIFIED -> Coverage.PROVIDER_UNAUTHORIZED;
            case IMPLEMENTATION_UNAVAILABLE -> Coverage.PROVIDER_UNAVAILABLE;
            case PROVIDER_UNREGISTERED, DATASET_UNSUPPORTED, UNSUPPORTED_CAPABILITY -> Coverage.DATASET_UNSUPPORTED;
            case RESOLVED -> throw new IllegalArgumentException("Resolved lookup needs a read outcome");
        };
    }
}

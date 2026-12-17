package com.zerored.gmie.consumer;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentAuthority.CompanyId;
import com.zerored.gmie.news.NewsPlanning.CompanyTarget;
import com.zerored.gmie.news.NewsPlanning.SectorTarget;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Route;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Server-fixed identity and finite authority bindings for the synthetic consumer. */
public record ConsumerPolicy(String version, String consumer, Binding exchange, Map<DatasetId, Binding> sources,
        Map<SectorTarget, CompanyId> sectorWitnesses, int maximumTargets) {
    public enum Field { ACCESS, DERIVATION, PROVENANCE, CONTEXT, AVAILABILITY }

    public record Binding(DatasetId dataset, String agreement) {
        public Binding {
            Objects.requireNonNull(dataset);
            agreement = identifier(agreement);
            if (!dataset.provider().synthetic()) throw new IllegalArgumentException("Consumer grants require a synthetic dataset");
        }

        public static Binding forDataset(Dataset dataset) { return new Binding(dataset.id(), dataset.entitlementReference()); }
    }

    public ConsumerPolicy {
        version = identifier(version);
        consumer = identifier(consumer);
        Objects.requireNonNull(exchange);
        sources = Map.copyOf(sources);
        sectorWitnesses = Map.copyOf(sectorWitnesses);
        if (sources.size() > 64 || sources.entrySet().stream().anyMatch(entry -> !entry.getKey().equals(entry.getValue().dataset()))
                || sectorWitnesses.size() > 32 || maximumTargets < 1 || maximumTargets > 32) {
            throw new IllegalArgumentException("Invalid bounded synthetic consumer policy");
        }
    }

    /** Exact consumer and dataset grant. A grant for one target or projection cannot authorize another. */
    public Entitlement.Scope grantScope(Binding binding, Optional<Target> target, Field field) {
        var artifact = versionedSourceKey("constituent-exchange-v1", version, consumer, ConsumerContract.Role.CONSTITUENT_ENGINE.name(),
                ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH.name(), target.map(ConsumerPolicy::targetKey).orElse("exchange"),
                field.name());
        return new Entitlement.Scope(binding.dataset(), Route.IN_MEMORY, artifact, Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                field == Field.DERIVATION ? Operation.DERIVE : Operation.RESEARCH, binding.agreement());
    }

    static String targetKey(Target target) {
        return (target instanceof CompanyTarget ? "company:" : "sector:") + target.key();
    }
}

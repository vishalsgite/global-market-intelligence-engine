package com.zerored.gmie.consumer;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.consumer.ConsumerContract.GrantRef;
import com.zerored.gmie.consumer.ConsumerPolicy.Binding;
import com.zerored.gmie.consumer.ConsumerPolicy.Field;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Request-scoped current grants. A decision changing before return invalidates the exchange. */
final class ConsumerAuthorization {
    private record Check(Entitlement.Scope scope, Cut cut) { }

    private final ConsumerPolicy policy;
    private final Entitlement rights;
    private final Map<Check, Optional<List<GrantRef>>> evaluated = new LinkedHashMap<>();

    ConsumerAuthorization(ConsumerPolicy policy, Entitlement rights) {
        this.policy = policy;
        this.rights = rights;
    }

    Optional<List<GrantRef>> access(Optional<Target> target, Cut cut) {
        return authorize(policy.exchange(), target, cut, Field.ACCESS, Field.DERIVATION);
    }

    Optional<List<GrantRef>> evidence(DatasetId dataset, Optional<Target> target, Cut cut) {
        return source(dataset, target, cut, Field.ACCESS, Field.DERIVATION);
    }

    Optional<List<GrantRef>> source(DatasetId dataset, Optional<Target> target, Cut cut, Field... fields) {
        return Optional.ofNullable(policy.sources().get(dataset)).flatMap(binding -> authorize(binding, target, cut, fields));
    }

    Optional<List<GrantRef>> exchange(Optional<Target> target, Cut cut, Field field) {
        return authorize(policy.exchange(), target, cut, field);
    }

    private Optional<List<GrantRef>> authorize(Binding binding, Optional<Target> target, Cut cut, Field... fields) {
        var combined = new ArrayList<GrantRef>();
        for (var field : fields) {
            var check = new Check(policy.grantScope(binding, target, field), cut);
            var grants = evaluated.computeIfAbsent(check, this::current);
            if (grants.isEmpty()) return Optional.empty();
            combined.addAll(grants.orElseThrow());
        }
        return Optional.of(List.copyOf(combined));
    }

    private Optional<List<GrantRef>> current(Check check) {
        var grant = rights.evaluate(Entitlement.Request.withoutRetention(check.scope()));
        if (!grant.allowed() || check.cut().decisionAt().isAfter(grant.evaluatedAt())) return Optional.empty();
        return Optional.of(sorted(grant.evidence().stream().map(item ->
                new GrantRef(versionedSourceKey("consumer-grant-v1", item.id(), check.scope().artifactOrField()), item.revision(), item.expiresAt())).toList()));
    }

    boolean stable() {
        return evaluated.entrySet().stream().allMatch(entry -> entry.getValue().equals(current(entry.getKey())));
    }

    static List<GrantRef> witnesses(List<GrantWitness> witnesses) {
        return sorted(witnesses.stream().map(witness -> new GrantRef(
                versionedSourceKey("producer-grant-v1", witness.grant(), witness.operation().name(), witness.artifact()),
                witness.revision(), witness.expiresAt())).toList());
    }

    static List<GrantRef> sorted(List<GrantRef> grants) {
        return grants.stream().distinct().sorted(Comparator.comparing(GrantRef::id).thenComparingInt(GrantRef::revision)
                .thenComparing(GrantRef::expires)).toList();
    }
}

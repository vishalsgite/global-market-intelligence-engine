package com.zerored.gmie;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.consumer.ConsumerPolicy;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.policy.Entitlement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

public final class ConsumerTestAuthorization {
    private static final Entitlement.Evidence TRUST = new Entitlement.Evidence("invented-consumer-reviewer", "v1", "fixture-only");

    private ConsumerTestAuthorization() { }

    public static Entitlement rights(ConsumerPolicy policy, Clock clock, Instant from, Instant until, List<Target> targets,
            Predicate<Entitlement.Scope> allowed) {
        var grants = new ArrayList<Entitlement.Grant>();
        var bindings = Stream.concat(Stream.of(policy.exchange()), policy.sources().values().stream()).distinct().toList();
        var scopes = Stream.concat(Stream.of(Optional.<Target>empty()), targets.stream().map(Optional::of)).toList();
        for (var binding : bindings) {
            for (var target : scopes) {
                for (var field : ConsumerPolicy.Field.values()) {
                    var scope = policy.grantScope(binding, target, field);
                    if (allowed.test(scope)) {
                        grants.add(new Entitlement.Grant(versionedSourceKey("invented-consumer-grant", binding.dataset().name(), scope.artifactOrField()),
                                1, scope, Entitlement.Effect.ALLOW,
                                from, from, until, TRUST, List.of()));
                    }
                }
            }
        }
        return new Entitlement(clock, Set.of(TRUST), grants);
    }
}

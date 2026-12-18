package com.zerored.gmie.operational;

import com.zerored.gmie.integration.IntelligenceWire;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Installed, bounded plans bind requests to the existing intelligence engines and approved scopes. */
public final class OperationalIntelligencePlans {
    public record Key(UUID plan, IntelligenceWire.Audience audience) { }
    public record Query(String recipient, String attempt, Instant decision, int horizonMinutes) { }

    @FunctionalInterface
    public interface Plan {
        IntelligenceWire.Frame evaluate(Query query);
    }

    private final Map<Key, Plan> plans;

    public OperationalIntelligencePlans(Map<Key, Plan> plans) {
        if (plans.size() > 64) throw new IllegalArgumentException("Too many intelligence plans");
        this.plans = Map.copyOf(plans);
    }

    Optional<Plan> find(UUID plan, IntelligenceWire.Audience audience) {
        return Optional.ofNullable(plans.get(new Key(plan, audience)));
    }
}

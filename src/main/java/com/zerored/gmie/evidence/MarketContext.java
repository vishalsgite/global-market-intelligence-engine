package com.zerored.gmie.evidence;

import com.zerored.gmie.evidence.Observation.MarketValue;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.util.Optional;

/** View rules for the versioned synthetic native-market record. The session window remains native evidence. */
public final class MarketContext {
    public static final String NATIVE_SCHEMA = "fixture-global-market-v2";

    private MarketContext() { }

    static boolean nativeMarket(Observation observation) {
        return observation.category() == Category.MARKET
                && observation.provenance().filter(p -> p.schemaVersion().equals(NATIVE_SCHEMA)).isPresent();
    }

    static boolean supports(Observation observation, Role role) {
        if (observation.claim().change() == Observation.Change.WITHDRAWAL && observation.value().isEmpty()) {
            // A tombstone carries no price or basis to reclassify. The caller still needs exact-role grants and lineage.
            return role == Role.CURRENT_MARKET || role == Role.OVERNIGHT || role == Role.LAST_VERIFIED_CLOSE
                    || role == Role.HISTORICAL_RESEARCH;
        }
        if (!(observation.value().orElse(null) instanceof MarketValue market)) {
            return false;
        }
        return switch (role) {
            case CURRENT_MARKET, OVERNIGHT -> market.basis() == Observation.PriceBasis.OBSERVATION;
            case LAST_VERIFIED_CLOSE -> market.basis() == Observation.PriceBasis.VERIFIED_CLOSE;
            case HISTORICAL_RESEARCH -> true;
            default -> false;
        };
    }

    static boolean applies(Observation observation, Role role, Cut cut) {
        return observation.temporal().valid().filter(session -> switch (role) {
            case CURRENT_MARKET -> session.contains(cut.decisionAt()) && session.contains(cut.validAt());
            case OVERNIGHT -> !cut.decisionAt().isBefore(session.until());
            default -> true;
        }).isPresent();
    }

    static TemporalEvidence knowledgeClocks(Observation observation) {
        var temporal = observation.temporal();
        return new TemporalEvidence(temporal.clocks(), Optional.empty(), temporal.effective());
    }

    /** Same dataset, operation, purpose, destination and entitlement reference with an additional exact role scope. */
    public static Entitlement.Scope scope(Entitlement.Scope base, Role role) {
        return new Entitlement.Scope(base.dataset(), base.route(), base.artifactOrField() + ":" + role.name(),
                base.environment(), base.purpose(), base.destination(), base.operation(), base.entitlementReference());
    }

    /** A view of an already evaluated edition. The edition and all native evidence stay identical. */
    public static Observation view(Observation observation, Role role) {
        if (!nativeMarket(observation) || !supports(observation, role)) {
            throw new IllegalArgumentException("Unsupported native market projection");
        }
        return new Observation(observation.claim(), observation.category(), role, observation.value(),
                observation.temporal(), observation.provenance(), observation.quality(), observation.coverage());
    }
}

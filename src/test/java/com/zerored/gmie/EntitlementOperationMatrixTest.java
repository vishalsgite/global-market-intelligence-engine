package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.AcquisitionCoordinator;
import com.zerored.gmie.acquisition.SourceAdapter;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Effect;
import com.zerored.gmie.policy.Entitlement.Grant;
import com.zerored.gmie.policy.Entitlement.MaximumRetention;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.policy.Entitlement.Request;
import com.zerored.gmie.source.SourceCatalog.Category;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class EntitlementOperationMatrixTest {
    @ParameterizedTest
    @EnumSource(Operation.class)
    void explicitGrantDoesNotTurnIncompatibleOperationsIntoObservationEligibility(Operation operation) {
        var eligibleUse = allowedForObservation(operation);
        var use = request(operation);
        var acquisition = grant(scope(DATASET, Category.ECONOMIC, Operation.AUTO_ACQUIRE));
        var fingerprint = grant(scope(DATASET, Category.ECONOMIC, Operation.FINGERPRINT));
        var operationGrant = operation == Operation.AUTO_ACQUIRE ? acquisition : grantForUse(use);
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(acquisition, fingerprint, operationGrant));
        var observation = economic(START);

        var policyDecision = rights.evaluate(use);
        assertEquals(operation != Operation.EXTERNAL_PUBLISH && operation != Operation.REDISTRIBUTE,
                policyDecision.allowed());

        var direct = new Eligibility(rights, policies()).evaluate(qualify(observation, rights), dataset(DATASET),
                cut(10), use, List.of());
        assertEquals(eligibleUse ? Eligibility.Reason.ELIGIBLE : Eligibility.Reason.UNSUPPORTED_OPERATION,
                direct.reason());

        var coordinated = coordinator(rights, observation).acquire(plan(use, Operation.AUTO_ACQUIRE), List.of());
        if (eligibleUse) {
            assertTrue(coordinated.acquisition().orElseThrow().allowed());
            assertEquals(AcquisitionCoordinator.Outcome.ACCEPTED, coordinated.items().getFirst().outcome());
        } else {
            assertEquals(Observation.Coverage.PROVIDER_UNAUTHORIZED, coordinated.coverage());
            assertTrue(coordinated.acquisition().isEmpty());
            assertTrue(coordinated.items().isEmpty());
        }
    }

    @ParameterizedTest
    @EnumSource(value = Operation.class, names = {
        "DERIVE", "FEATURE", "TRAIN", "RESEARCH", "NORMALIZED_RETENTION", "HISTORICAL_RETENTION", "INTERNAL_PUBLISH"})
    void acquisitionAndFingerprintGrantsNeverAuthorizeADifferentUse(Operation operation) {
        var use = request(operation);
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(
                grant(scope(DATASET, Category.ECONOMIC, Operation.AUTO_ACQUIRE)),
                grant(scope(DATASET, Category.ECONOMIC, Operation.FINGERPRINT))));
        var observation = economic(START);

        var decision = new Eligibility(rights, policies()).evaluate(qualify(observation, rights),
                dataset(DATASET), cut(10), use, List.of());
        assertEquals(Eligibility.Reason.ENTITLEMENT_DENIED, decision.reason());
        assertEquals(Entitlement.Reason.NO_GRANT, decision.entitlement().reason());

        var result = coordinator(rights, observation).acquire(plan(use, Operation.AUTO_ACQUIRE), List.of());
        assertTrue(result.acquisition().orElseThrow().allowed());
        assertEquals(AcquisitionCoordinator.Outcome.WITHHELD, result.items().getFirst().outcome());
        assertTrue(result.items().getFirst().accepted().isEmpty());
    }

    @ParameterizedTest
    @EnumSource(Operation.class)
    void onlyAcquisitionOperationsCanOpenTheCoordinatorReadBoundary(Operation operation) {
        var use = request(Operation.RESEARCH);
        var action = request(operation);
        var fingerprint = grant(scope(DATASET, Category.ECONOMIC, Operation.FINGERPRINT));
        var actionGrant = operation == Operation.RESEARCH ? grantForUse(use) : grantForUse(action);
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(fingerprint, grantForUse(use), actionGrant));
        var result = coordinator(rights, economic(START)).acquire(plan(use, operation), List.of());

        if (operation == Operation.AUTO_ACQUIRE || operation == Operation.MANUAL_ACQUIRE) {
            assertTrue(result.acquisition().orElseThrow().allowed());
            assertEquals(AcquisitionCoordinator.Outcome.ACCEPTED, result.items().getFirst().outcome());
        } else {
            assertEquals(Observation.Coverage.PROVIDER_UNAUTHORIZED, result.coverage());
            assertTrue(result.acquisition().isEmpty());
            assertTrue(result.items().isEmpty());
        }
    }

    private static boolean allowedForObservation(Operation operation) {
        return switch (operation) {
            case DERIVE, FEATURE, TRAIN, RESEARCH, NORMALIZED_RETENTION, HISTORICAL_RETENTION, INTERNAL_PUBLISH -> true;
            case AUTO_ACQUIRE, MANUAL_ACQUIRE, FINGERPRINT, RAW_RETENTION, EXTERNAL_PUBLISH, REDISTRIBUTE -> false;
        };
    }

    private static Request request(Operation operation) {
        var scope = scope(DATASET, Category.ECONOMIC, operation);
        return switch (operation) {
            case RAW_RETENTION, NORMALIZED_RETENTION, HISTORICAL_RETENTION ->
                new Request(scope, Optional.of(Duration.ofSeconds(10)));
            default -> Request.withoutRetention(scope);
        };
    }

    private static Grant grantForUse(Request request) {
        if (request.retention().isEmpty()) {
            return grant(request.scope());
        }
        var baseline = grant(request.scope());
        return new Grant(baseline.id(), baseline.revision(), request.scope(), Effect.CONDITIONAL,
                baseline.knownAt(), baseline.effectiveFrom(), baseline.expiresAt(), TRUSTED,
                List.of(new MaximumRetention(Duration.ofSeconds(20))));
    }

    private static AcquisitionCoordinator coordinator(Entitlement rights, Observation observation) {
        return new AcquisitionCoordinator(catalog(DATASET), rights, policies(),
                List.of(source(DATASET, SourceAdapter.Health.AVAILABLE, observation)), new SimpleMeterRegistry());
    }

    private static AcquisitionCoordinator.Plan plan(Request use, Operation operation) {
        var base = SyntheticFixtures.plan(DATASET, Category.ECONOMIC, 10);
        return new AcquisitionCoordinator.Plan(base.query(), base.scope().forOperation(operation), use, base.cut());
    }
}

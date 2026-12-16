package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.policy.Entitlement.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.policy.Entitlement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EntitlementTest {
    private static final Scope ACQUIRE = scope(DATASET, Category.MARKET, Operation.AUTO_ACQUIRE);

    @Test void exactGrantCarriesCurrentValueAndEvidence() {
        var grant = grant(ACQUIRE);
        var decision = evaluator(grant).evaluate(Request.withoutRetention(ACQUIRE));
        assertTrue(decision.allowed());
        assertEquals(Status.ALLOWED, decision.status());
        assertEquals(List.of(grant), decision.evidence());
        assertEquals(ACQUIRE, decision.scope());
        assertEquals(NOW, decision.evaluatedAt());
    }

    @Test void missingPermissionAndScopeMismatchesFailClosed() {
        var rights = evaluator(grant(ACQUIRE));
        var another = new ProviderId(Family.SYNTHETIC, "fixture-other");
        var mismatch = List.of(
                scope(new DatasetId(PROVIDER, "wrong-dataset"), Category.MARKET, Operation.AUTO_ACQUIRE),
                scope(new DatasetId(another, DATASET.name()), Category.MARKET, Operation.AUTO_ACQUIRE),
                new Scope(DATASET, Route.REST, ACQUIRE.artifactOrField(), Environment.SYNTHETIC,
                        Purpose.FIXTURE, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, AGREEMENT),
                new Scope(DATASET, Route.IN_MEMORY, ACQUIRE.artifactOrField(), Environment.SYNTHETIC,
                        Purpose.RESEARCH, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, AGREEMENT),
                new Scope(DATASET, Route.IN_MEMORY, ACQUIRE.artifactOrField(), Environment.SYNTHETIC,
                        Purpose.FIXTURE, Destination.INTERNAL, Operation.AUTO_ACQUIRE, AGREEMENT),
                scope(DATASET, Category.ECONOMIC, Operation.AUTO_ACQUIRE),
                new Scope(DATASET, Route.IN_MEMORY, "price-field", Environment.SYNTHETIC,
                        Purpose.FIXTURE, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, AGREEMENT),
                new Scope(DATASET, Route.IN_MEMORY, ACQUIRE.artifactOrField(), Environment.SYNTHETIC,
                        Purpose.FIXTURE, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, "different-agreement"));
        for (var scope : mismatch) {
            assertFalse(rights.evaluate(Request.withoutRetention(scope)).allowed());
        }
        assertEquals(Reason.NO_GRANT, evaluator().evaluate(Request.withoutRetention(ACQUIRE)).reason());
    }

    @Test void explicitDenialAndConflictingScopedGrantsFailClosedIndependentlyOfOrder() {
        var deny = terms("fixture-denial", 1, ACQUIRE, Effect.DENY, START, NOW.plusSeconds(1), TRUSTED, List.of());
        assertEquals(Reason.EXPLICIT_DENIAL, evaluator(grant(ACQUIRE), deny).evaluate(Request.withoutRetention(ACQUIRE)).reason());
        assertEquals(evaluator(grant(ACQUIRE), deny).evaluate(Request.withoutRetention(ACQUIRE)),
                evaluator(deny, grant(ACQUIRE)).evaluate(Request.withoutRetention(ACQUIRE)));
        var sameRevision = terms(deny.id(), 1, ACQUIRE, Effect.ALLOW, START, NOW.plusSeconds(1), TRUSTED, List.of());
        assertEquals(Reason.CONFLICT, evaluator(deny, sameRevision).evaluate(Request.withoutRetention(ACQUIRE)).reason());
    }

    @Test void expiresExclusivelyAndFutureOrUnknownRevisionsDoNotGrantRights() {
        var expires = terms("fixture-expiry", 1, ACQUIRE, Effect.ALLOW, START, NOW, TRUSTED, List.of());
        assertEquals(Status.EXPIRED, evaluator(expires).evaluate(Request.withoutRetention(ACQUIRE)).status());
        var future = terms("fixture-future", 1, ACQUIRE, Effect.ALLOW, NOW.plusSeconds(1), NOW.plusSeconds(2), TRUSTED, List.of());
        assertEquals(Reason.NOT_YET_EFFECTIVE, evaluator(future).evaluate(Request.withoutRetention(ACQUIRE)).reason());
        var untrusted = terms("fixture-untrusted", 1, ACQUIRE, Effect.ALLOW, START, NOW.plusSeconds(1),
                new Evidence("unknown-author", "v1", "fixture-unknown"), List.of());
        assertEquals(Reason.UNTRUSTED_EVIDENCE, evaluator(untrusted).evaluate(Request.withoutRetention(ACQUIRE)).reason());
        var notYetKnown = new Grant("fixture-unknown-arrival", 1, ACQUIRE, Effect.ALLOW, NOW.plusSeconds(1),
                START, NOW.plusSeconds(2), TRUSTED, List.of());
        assertEquals(Reason.NOT_YET_EFFECTIVE, evaluator(notYetKnown).evaluate(Request.withoutRetention(ACQUIRE)).reason());
    }

    @Test void expiredSuccessorDoesNotReactivatePredecessor() {
        var allow = grant(ACQUIRE);
        var shortSuccessor = terms(allow.id(), 2, ACQUIRE, Effect.ALLOW, START, NOW, TRUSTED, List.of());
        assertEquals(Status.EXPIRED, evaluator(allow, shortSuccessor).evaluate(Request.withoutRetention(ACQUIRE)).status());
    }

    @Test void revokeTakesEffectAtCurrentAuthorizationClock() {
        var allow = grant(ACQUIRE);
        var revoke = new Grant(allow.id(), 2, ACQUIRE, Effect.REVOKE, NOW, NOW, NOW.plusSeconds(1), TRUSTED, List.of());
        var clock = Clock.fixed(NOW.minusNanos(1), ZoneOffset.UTC);
        assertTrue(new Entitlement(clock, Set.of(TRUSTED), List.of(allow, revoke)).evaluate(Request.withoutRetention(ACQUIRE)).allowed());
        assertEquals(Status.REVOKED, evaluator(allow, revoke).evaluate(Request.withoutRetention(ACQUIRE)).status());
        assertEquals(Status.REVOKED, new Entitlement(Clock.offset(CLOCK, Duration.ofSeconds(2)),
                Set.of(TRUSTED), List.of(allow, revoke)).evaluate(Request.withoutRetention(ACQUIRE)).status());
    }

    @Test void enforceRetentionAndUnknownConditionsWithoutGrantingOtherOperations() {
        var retain = ACQUIRE.forOperation(Operation.NORMALIZED_RETENTION);
        var bounded = terms("fixture-retain", 1, retain, Effect.CONDITIONAL, START, NOW.plusSeconds(5), TRUSTED,
                List.of(new MaximumRetention(Duration.ofSeconds(2))));
        var rights = evaluator(grant(ACQUIRE), bounded);
        assertEquals(Status.ALLOWED_WITH_CONDITIONS,
                rights.evaluate(new Request(retain, Optional.of(Duration.ofSeconds(2)))).status());
        assertEquals(Reason.CONDITION_FAILED, rights.evaluate(new Request(retain, Optional.of(Duration.ofSeconds(3)))).reason());
        assertEquals(Reason.CONDITION_UNKNOWN, rights.evaluate(Request.withoutRetention(retain)).reason());
        assertEquals(Reason.CONDITION_UNKNOWN, evaluator(grant(retain))
                .evaluate(new Request(retain, Optional.of(Duration.ZERO))).reason());
        var obscure = terms("fixture-obscure", 1, ACQUIRE, Effect.CONDITIONAL, START, NOW.plusSeconds(1), TRUSTED,
                List.of(new Unenforceable("unknown-requirement")));
        assertEquals(Reason.CONDITION_UNKNOWN, evaluator(grant(ACQUIRE), obscure).evaluate(Request.withoutRetention(ACQUIRE)).reason());
        assertFalse(rights.evaluate(Request.withoutRetention(retain.forOperation(Operation.TRAIN))).allowed());
    }

    @Test void acquisitionAndPublicationAndHistoricalRightsAreIndependent() {
        var publish = ACQUIRE.forOperation(Operation.INTERNAL_PUBLISH);
        var historical = ACQUIRE.forOperation(Operation.HISTORICAL_RETENTION);
        var rights = evaluator(grant(ACQUIRE), grant(publish),
                terms("fixture-history", 1, historical, Effect.CONDITIONAL, START, NOW.plusSeconds(1), TRUSTED,
                        List.of(new MaximumRetention(Duration.ofMinutes(1)))));
        assertTrue(rights.evaluate(Request.withoutRetention(ACQUIRE)).allowed());
        assertTrue(rights.evaluate(Request.withoutRetention(publish)).allowed());
        assertFalse(rights.evaluate(Request.withoutRetention(ACQUIRE.forOperation(Operation.NORMALIZED_RETENTION))).allowed());
        assertFalse(rights.evaluate(Request.withoutRetention(publish.forOperation(Operation.REDISTRIBUTE))).allowed());
        assertTrue(rights.evaluate(new Request(historical, Optional.of(Duration.ZERO))).allowed());
        assertFalse(rights.evaluate(Request.withoutRetention(historical.forOperation(Operation.RESEARCH))).allowed());
    }

    @Test void evenExplicitFixtureGrantsCannotAuthorizeRealProvidersOrProductionDestinations() {
        var real = new DatasetId(new ProviderId(Family.UPSTOX, "UPSTOX"), "conditional");
        var scope = new Scope(real, Route.REST, "MARKET", Environment.SYNTHETIC,
                Purpose.FIXTURE, Destination.IN_MEMORY, Operation.AUTO_ACQUIRE, AGREEMENT);
        assertEquals(Reason.SYNTHETIC_FENCE, evaluator(grant(scope)).evaluate(Request.withoutRetention(scope)).reason());
        var publishLive = new Scope(DATASET, Route.IN_MEMORY, "MARKET", Environment.LIVE,
                Purpose.FORECAST, Destination.EXTERNAL, Operation.INTERNAL_PUBLISH, AGREEMENT);
        assertFalse(evaluator(grant(publishLive)).evaluate(Request.withoutRetention(publishLive)).allowed());
    }

    @Test void immutableSnapshotsProduceIdenticalConcurrentResults() throws Exception {
        var mutable = new ArrayList<>(List.of(grant(ACQUIRE)));
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), mutable);
        mutable.clear();
        var request = Request.withoutRetention(ACQUIRE);
        var expected = rights.evaluate(request);
        assertTrue(expected.allowed());
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var calls = java.util.Collections.nCopies(64,
                    (java.util.concurrent.Callable<Decision>) () -> rights.evaluate(request));
            for (var result : executor.invokeAll(calls)) {
                assertEquals(expected, result.get());
            }
        }
    }

    private static Entitlement evaluator(Grant... grants) {
        return new Entitlement(CLOCK, Set.of(TRUSTED), List.of(grants));
    }

    private static Grant terms(String id, int version, Scope scope, Effect effect, Instant from, Instant to,
            Evidence evidence, List<Condition> conditions) {
        return new Grant(id, version, scope, effect, START, from, to, evidence, conditions);
    }
}

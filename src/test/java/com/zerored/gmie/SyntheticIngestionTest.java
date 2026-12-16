package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.acquisition.AcquisitionCoordinator.Outcome.*;
import static com.zerored.gmie.policy.Entitlement.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.AcquisitionCoordinator;
import com.zerored.gmie.acquisition.InMemorySource;
import com.zerored.gmie.acquisition.SourceAdapter;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SyntheticIngestionTest {
    @Test void scenario01PermittedObservationQualifiesAfterAvailability() {
        var value = market(DATASET, "market-one", START);
        var coordinator = coordinator(value);
        assertEquals(WITHHELD, item(coordinator, value, 0).outcome());
        var accepted = item(coordinator, value, 1);
        assertEquals(ACCEPTED, accepted.outcome());
        assertTrue(accepted.accepted().orElseThrow().fingerprintPermission().allowed());
        assertEquals(START, accepted.accepted().orElseThrow().observation().temporal().clocks()
                .get(Field.AVAILABILITY).bounds().orElseThrow().latest());
    }

    @Test void scenario02PublishedBeforeCutButReceivedAfterIsWithheld() {
        var value = market(DATASET, "late", START.plusSeconds(9));
        value = time(value, clock(value.temporal(), Field.SOURCE_PUBLICATION, stamp(START)));
        var result = item(coordinator(value), value, 3);
        assertEquals(WITHHELD, result.outcome());
        assertEquals(TemporalEvidence.Reason.FUTURE, result.eligibility().orElseThrow().temporal().orElseThrow().reason());
    }

    @Test void scenario03OldMacroStateRemainsBackground() {
        var value = economic(START);
        assertEquals(ACCEPTED, item(coordinator(value), value, 3_600).outcome());
    }

    @Test void scenario04StaleQuoteAndEligibleOlderReferenceAreDifferentUses() {
        var value = market(DATASET, "stale", START);
        var stale = item(coordinator(value), value, 300);
        assertEquals(Eligibility.Reason.STALE, stale.eligibility().orElseThrow().reason());
        var background = role(value, Observation.Role.HISTORICAL_RESEARCH);
        var relabeledQuote = role(value, Observation.Role.LAST_VERIFIED_CLOSE);
        assertEquals(REJECTED, item(coordinator(relabeledQuote), relabeledQuote, 300).outcome());
        var closePrice = new Observation.MarketValue("fixture-index", java.math.BigDecimal.TEN,
                Observation.Unit.INDEX_POINTS, Observation.PriceBasis.VERIFIED_CLOSE, Optional.of("fixture-session-close"));
        var verifiedClose = new Observation(value.claim(), value.category(), Observation.Role.LAST_VERIFIED_CLOSE,
                Optional.of(closePrice), value.temporal(), value.provenance(), value.quality(), value.coverage());
        assertEquals(ACCEPTED, item(coordinator(background), background, 300).outcome());
        assertEquals(ACCEPTED, item(coordinator(verifiedClose), verifiedClose, 300).outcome());
    }

    @Test void scenario05ConfiguredSourceWithoutAcquisitionGrantIsWithheldBeforeRead() {
        var value = market(DATASET, "no-grant", START);
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED),
                List.of(grant(scope(DATASET, Category.MARKET, Operation.RESEARCH))));
        var source = new InMemorySource(DATASET, CAPABILITIES, SourceAdapter.Health.UNAVAILABLE,
                List.of(value), Coverage.NO_OBSERVATION_RECEIVED);
        var result = coordinator(catalog(DATASET), rights, source).acquire(plan(DATASET, Category.MARKET, 2), List.of());
        assertEquals(Coverage.PROVIDER_UNAUTHORIZED, result.coverage());
        assertEquals(Status.UNKNOWN, result.acquisition().orElseThrow().status());
        assertTrue(result.items().isEmpty());
    }

    @Test void scenario06AcquisitionPermittedButRetentionIsNot() {
        var value = market(DATASET, "retain-denied", START);
        var scope = scope(DATASET, Category.MARKET, Operation.NORMALIZED_RETENTION);
        var base = plan(DATASET, Category.MARKET, 3);
        var request = new Request(scope, Optional.of(Duration.ZERO));
        var result = coordinator(value).acquire(
                new AcquisitionCoordinator.Plan(base.query(), base.scope(), request, base.cut()), List.of());
        assertTrue(result.acquisition().orElseThrow().allowed());
        assertEquals(WITHHELD, result.items().getFirst().outcome());
        assertEquals(Eligibility.Reason.ENTITLEMENT_DENIED, result.items().getFirst().eligibility().orElseThrow().reason());
        assertTrue(result.items().getFirst().accepted().isEmpty());
    }

    @Test void scenario07CorrectionHasNoEffectOnOriginalAsOfAnEarlierCut() {
        var original = economic(START);
        var correction = revised(original, "second", Observation.Change.CORRECTION,
                original.claim().revision(), START.plusSeconds(20));
        var rights = privileges(DATASET, Category.ECONOMIC);
        var originalView = qualify(original, rights);
        var correctedView = qualify(correction, rights);
        var a = coordinator(original).acquire(plan(DATASET, Category.ECONOMIC, 5), List.of(correctedView));
        var b = coordinator(original).acquire(plan(DATASET, Category.ECONOMIC, 25), List.of(correctedView));
        var c = coordinator(correction).acquire(plan(DATASET, Category.ECONOMIC, 25), List.of(originalView));
        assertEquals(ACCEPTED, a.items().getFirst().outcome());
        assertEquals(RevisionRules.Status.SUPERSEDED, b.items().getFirst().eligibility().orElseThrow().revision().orElseThrow());
        assertEquals(ACCEPTED, c.items().getFirst().outcome());
    }

    @Test void scenario08DateOnlyEvidenceCannotProveMinuteAvailability() {
        var original = economic(START);
        var date = Stamp.date(LocalDate.of(2025, 1, 3), Optional.empty(), Origin.SYNTHETIC, "fixture-date");
        var value = time(original, clock(clock(original.temporal(), Field.SOURCE_PUBLICATION, date), Field.AVAILABILITY, date));
        assertEquals(TemporalEvidence.Reason.INSUFFICIENT_PRECISION, item(coordinator(value), value, 30)
                .eligibility().orElseThrow().temporal().orElseThrow().reason());
    }

    @Test void scenario09UnrelatedSourceFailuresDoNotStopHealthyFixture() {
        var left = new DatasetId(new ProviderId(Family.SYNTHETIC, "fixture-left"), "left");
        var right = new DatasetId(new ProviderId(Family.SYNTHETIC, "fixture-right"), "right");
        var grants = List.of(grant(scope(left, Category.MARKET, Operation.AUTO_ACQUIRE)),
                grant(scope(right, Category.MARKET, Operation.AUTO_ACQUIRE)),
                grant(scope(DATASET, Category.MARKET, Operation.AUTO_ACQUIRE)),
                grant(scope(DATASET, Category.MARKET, Operation.FINGERPRINT)),
                grant(scope(DATASET, Category.MARKET, Operation.RESEARCH)));
        var coordinator = coordinator(catalog(left, right, DATASET), new Entitlement(CLOCK, Set.of(TRUSTED), grants),
                source(left, SourceAdapter.Health.UNAVAILABLE), source(right, SourceAdapter.Health.UNAVAILABLE),
                source(DATASET, SourceAdapter.Health.AVAILABLE, market(DATASET, "healthy", START)));
        for (var id : List.of(left, right)) {
            assertEquals(Coverage.PROVIDER_UNAVAILABLE, coordinator.acquire(plan(id, Category.MARKET, 5), List.of()).coverage());
        }
        assertEquals(ACCEPTED, coordinator.acquire(plan(DATASET, Category.MARKET, 5), List.of()).items().getFirst().outcome());
    }

    @Test void scenario10RealBlockedEnablementAndSyntheticAdapterSubstitutionAreRejected() {
        var real = new ProviderId(Family.FRED, "FRED");
        var dataset = new DatasetId(real, "fixture-like");
        assertThrows(IllegalArgumentException.class, () -> new ProviderDefinition(real, Qualification.BLOCKED, true, true));
        assertThrows(IllegalArgumentException.class, () -> source(dataset, SourceAdapter.Health.AVAILABLE));
        var registry = new SourceCatalog(List.of(new ProviderDefinition(real, Qualification.BLOCKED, true, false)), List.of());
        var blocked = coordinator(registry, new Entitlement(CLOCK, Set.of(), List.of()))
                .acquire(plan(dataset, Category.MARKET, 5), List.of());
        assertEquals(Coverage.LICENSING_BLOCKED, blocked.coverage());
        assertTrue(blocked.acquisition().isEmpty());
    }

    @Test void scenario11RevocationRecheckedBetweenOperations() {
        var acquire = grant(scope(DATASET, Category.MARKET, Operation.AUTO_ACQUIRE));
        var research = grant(scope(DATASET, Category.MARKET, Operation.RESEARCH));
        var revoked = new Grant(research.id(), 2, research.scope(), Effect.REVOKE, NOW, NOW,
                NOW.plusSeconds(2), TRUSTED, List.of());
        var fingerprint = grant(scope(DATASET, Category.MARKET, Operation.FINGERPRINT));
        var clock = new TestClock(NOW.minusNanos(1));
        var rights = new Entitlement(clock, Set.of(TRUSTED), List.of(acquire, research, fingerprint, revoked));
        var value = market(DATASET, "revoked", START);
        var coordinator = coordinator(catalog(DATASET), rights, source(DATASET, SourceAdapter.Health.AVAILABLE, value));
        assertEquals(ACCEPTED, item(coordinator, value, 5).outcome());
        clock.now = NOW;
        var second = item(coordinator, value, 5);
        assertEquals(WITHHELD, second.outcome());
        assertEquals(Status.REVOKED, second.eligibility().orElseThrow().entitlement().status());
    }

    @Test void scenario12SyntheticResultCannotClaimLiveDurabilityOrReplayPublication() {
        var value = market(DATASET, "synthetic-only", START);
        var accepted = item(coordinator(value), value, 2).accepted().orElseThrow();
        assertFalse(accepted.observation().temporal().clocks().containsKey(Field.PRODUCER_DURABLE));
        assertFalse(accepted.observation().temporal().clocks().containsKey(Field.CONSUMER_DURABLE));
        for (var mode : List.of(Mode.LIVE, Mode.HISTORICAL_REPLAY)) {
            var liveCut = new Cut(cut(2).decisionAt(), cut(2).validAt(), mode, Use.KNOWN_CONTEXT, Optional.empty());
            assertFalse(value.temporal().at(liveCut, Duration.ofSeconds(1)).eligible());
            var configured = plan(DATASET, Category.MARKET, 2);
            var denied = coordinator(value).acquire(new AcquisitionCoordinator.Plan(configured.query(), configured.scope(),
                    Request.withoutRetention(configured.use().scope().forOperation(Operation.INTERNAL_PUBLISH)), liveCut),
                    List.of());
            assertEquals(Coverage.PROVIDER_UNAUTHORIZED, denied.coverage());
        }
    }

    @Test void malformedObservationDoesNotCorruptOtherInputsAndReportsMultipleFindings() {
        var first = market(DATASET, "broken", START);
        var invalid = new Observation(first.claim(), first.category(), first.role(), Optional.empty(),
                clock(first.temporal(), Field.PROVIDER_OBSERVATION, null), Optional.empty(),
                new Observation.Quality(Set.of(Observation.Finding.CONFLICTED)), Coverage.PARTIAL);
        var valid = market(DATASET, "healthy", START);
        var coordinator = coordinator(catalog(DATASET), privileges(DATASET, Category.MARKET),
                source(DATASET, SourceAdapter.Health.AVAILABLE, invalid, valid));
        var items = coordinator.acquire(plan(DATASET, Category.MARKET, 4), List.of()).items();
        assertEquals(REJECTED, items.getFirst().outcome());
        assertEquals(Set.of(Observation.Finding.MISSING_PROVENANCE, Observation.Finding.MISSING_VALUE,
                        Observation.Finding.PARTIAL, Observation.Finding.CONFLICTED),
                items.getFirst().quality().findings());
        assertEquals(ACCEPTED, items.getLast().outcome());
    }

    @Test void noNewObservationCoverageAndMissingFingerprintAreDistinct() {
        var coordinator = coordinator(catalog(DATASET), privileges(DATASET, Category.MARKET),
                source(DATASET, SourceAdapter.Health.AVAILABLE));
        assertEquals(Coverage.NO_NEW_OBSERVATION, coordinator.acquire(plan(DATASET, Category.MARKET, 4), List.of()).coverage());
        var scope = scope(DATASET, Category.MARKET, Operation.AUTO_ACQUIRE);
        var onlyRead = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(grant(scope)));
        var observation = market(DATASET, "unfingerprinted", START);
        var evidence = new EvidenceValidator(onlyRead).qualify(observation, dataset(DATASET), scope);
        assertEquals(Status.UNKNOWN, evidence.permission().orElseThrow().status());
        assertTrue(evidence.revision().isEmpty());
        var withheld = item(coordinator(catalog(DATASET), onlyRead, source(DATASET, SourceAdapter.Health.AVAILABLE, observation)),
                observation, 4);
        assertEquals(WITHHELD, withheld.outcome());
        assertTrue(withheld.accepted().isEmpty());
    }

    @Test void sameBatchRetriesAreIdempotentAndConflictingClaimsFailClosed() {
        var value = market(DATASET, "batch-identity", START);
        var retry = coordinator(catalog(DATASET), privileges(DATASET, Category.MARKET),
                source(DATASET, SourceAdapter.Health.AVAILABLE, value, value));
        var repeated = retry.acquire(plan(DATASET, Category.MARKET, 3), List.of()).items();
        assertEquals(ACCEPTED, repeated.getFirst().outcome());
        assertEquals(RevisionRules.Status.DUPLICATE_DELIVERY,
                repeated.getLast().eligibility().orElseThrow().revision().orElseThrow());
        var conflicting = IdentityRevisionTest.withValue(value, java.math.BigDecimal.ONE);
        var ambiguous = coordinator(catalog(DATASET), privileges(DATASET, Category.MARKET),
                source(DATASET, SourceAdapter.Health.AVAILABLE, value, conflicting));
        var conflicts = ambiguous.acquire(plan(DATASET, Category.MARKET, 3), List.of()).items();
        assertTrue(conflicts.stream().allMatch(item -> item.outcome() == WITHHELD
                && item.eligibility().orElseThrow().revision().orElseThrow() == RevisionRules.Status.CONFLICT));
    }

    @Test void fieldGrantCannotAuthorizeFingerprintingWholeObservation() {
        var field = new Scope(DATASET, Route.IN_MEMORY, "price-field", Environment.SYNTHETIC,
                Purpose.FIXTURE, Destination.IN_MEMORY, Operation.FINGERPRINT, AGREEMENT);
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(grant(field)));
        assertTrue(rights.evaluate(Request.withoutRetention(field)).allowed());
        var result = new EvidenceValidator(rights).qualify(market(DATASET, "whole-artifact", START),
                dataset(DATASET), field);
        assertTrue(result.revision().isEmpty());
        assertTrue(result.permission().isEmpty());
    }

    private static AcquisitionCoordinator coordinator(Observation value) {
        var id = value.claim().revision().scope().dataset();
        return coordinator(catalog(id), privileges(id, value.category()), source(id, SourceAdapter.Health.AVAILABLE, value));
    }

    private static AcquisitionCoordinator coordinator(SourceCatalog catalog, Entitlement rights, InMemorySource... adapters) {
        return new AcquisitionCoordinator(catalog, rights, policies(), List.of(adapters), new SimpleMeterRegistry());
    }

    private static AcquisitionCoordinator.Item item(AcquisitionCoordinator coordinator, Observation value, long second) {
        return coordinator.acquire(plan(value.claim().revision().scope().dataset(), value.category(), second), List.of())
                .items().getFirst();
    }

    private static final class TestClock extends Clock {
        private Instant now;
        private TestClock(Instant now) { this.now = now; }
        @Override public Instant instant() { return now; }
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return Clock.fixed(now, zone); }
    }
}

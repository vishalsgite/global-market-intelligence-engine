package com.zerored.gmie.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class FixtureStorageContractTest {
    private static final Instant NOW = Instant.parse("2025-01-03T14:00:00.123456789Z");
    private static final DatasetId INVENTED = new DatasetId(new ProviderId(Family.SYNTHETIC, "fixture-codec"), "invented");
    private static final Entitlement.Evidence TRUST = new Entitlement.Evidence("fixture-policy", "v1", "invented");

    @Test
    void allTypedValuesAndTheirUnitsSurviveNormalization() {
        var amount = new BigDecimal("1.234567890123450000");
        Map<Category, Observation.Value> values = Map.of(
                Category.MARKET, new Observation.MarketValue("invented-instrument", amount, Observation.Unit.INDEX_POINTS,
                        Observation.PriceBasis.VERIFIED_CLOSE, Optional.of("invented-close")),
                Category.ECONOMIC, new Observation.EconomicValue("invented-series", LocalDate.of(2024, 10, 1),
                        amount, Observation.Unit.PERCENT),
                Category.PUBLICATION, new Observation.PublicationReference("invented-document"),
                Category.SCHEDULE, new Observation.ScheduleReference("invented-release"),
                Category.DELAYED_REPORT, new Observation.ReportValue("invented-report", LocalDate.of(2025, 1, 1),
                        amount, Observation.Unit.INR_CRORE));
        values.forEach((category, value) -> {
            var identity = new Observation.RevisionRef(
                    new ObservationIdentity.Scope(INVENTED, ObservationIdentity.Namespace.SYNTHETIC), "fixture-subject", "first");
            var clocks = Map.of(
                    TemporalEvidence.Field.AVAILABILITY, TemporalEvidence.Stamp.bounded(NOW, NOW.plusNanos(1),
                            TemporalEvidence.Origin.SYNTHETIC, "fixture-bound"),
                    TemporalEvidence.Field.SCHEDULED, TemporalEvidence.Stamp.date(LocalDate.of(2025, 1, 4),
                            Optional.of(ZoneId.of("Asia/Kolkata")), TemporalEvidence.Origin.SYNTHETIC, "fixture-date"));
            var source = new Observation(new Observation.Claim(identity, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                    category, Observation.Role.HISTORICAL_RESEARCH, Optional.of(value),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.empty(), "fixture-v1", "invented", Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            assertEquals(source, EvidenceDocument.decode(EvidenceDocument.encode(source)));
        });
    }

    @Test
    void reviewedFixtureBoundaryDoesNotAuthorizeOtherOperationsOrRealSources() {
        var clock = Clock.fixed(NOW, ZoneOffset.UTC);
        var grants = EnumSet.of(Operation.NORMALIZED_RETENTION, Operation.HISTORICAL_RETENTION,
                Operation.RESEARCH, Operation.INTERNAL_PUBLISH);
        for (var operation : Operation.values()) {
            var scope = new Entitlement.Scope(INVENTED, Route.IN_MEMORY, "ECONOMIC", Entitlement.Environment.SYNTHETIC,
                    Entitlement.Purpose.FIXTURE, Destination.FIXTURE_STORAGE, operation, "invented");
            assertEquals(grants.contains(operation) ? Entitlement.Reason.NO_GRANT : Entitlement.Reason.SYNTHETIC_FENCE,
                    new Entitlement(clock, Set.of(), List.of()).evaluate(Entitlement.Request.withoutRetention(scope)).reason(),
                    operation.name());
            var real = new Entitlement.Scope(new DatasetId(new ProviderId(Family.UPSTOX, "upstox"), "invented"),
                    Route.IN_MEMORY, "ECONOMIC", Entitlement.Environment.SYNTHETIC,
                    Entitlement.Purpose.FIXTURE, Destination.FIXTURE_STORAGE, operation, "invented");
            var attempted = new Entitlement.Grant("forged-fixture-scope", 1, real, Entitlement.Effect.ALLOW,
                    NOW.minusSeconds(60), NOW.minusSeconds(60), NOW.plusSeconds(60), TRUST, List.of());
            assertEquals(Entitlement.Reason.SYNTHETIC_FENCE, new Entitlement(clock, Set.of(TRUST), List.of(attempted))
                    .evaluate(Entitlement.Request.withoutRetention(real)).reason(), operation.name());
        }
    }
}

package com.zerored.gmie.integration;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class IntelligenceWireTest {
    private static final Instant DECISION = Instant.parse("2025-01-03T14:00:00Z");
    private static final Instant NOW = DECISION.plusSeconds(1);
    private static final Instant EXPIRES = DECISION.plusSeconds(90);

    @Test
    void publishedExamplesRoundTripAndPreserveDecimalsAndWithdrawal() throws Exception {
        var features = example("service3-intelligence-v1.json");
        var constituents = example("constituent-intelligence-v1.json");
        assertEquals(IntelligenceWire.Audience.SERVICE_3, features.audience());
        assertEquals("-0.50", features.rows().getFirst().fields().get("value"));
        assertEquals(IntelligenceWire.Audience.CONSTITUENT_ENGINE, constituents.audience());
        assertEquals("WITHDRAWAL", constituents.rows().getFirst().state());
        assertNotNull(constituents.rows().getFirst().predecessor());
        assertEquals(constituents, IntelligenceWire.decode(IntelligenceWire.encode(constituents)));
    }

    @Test
    void wireRejectsUnknownSchemaTamperedAssessmentAndOversizePayload() {
        var bytes = IntelligenceWire.encode(frame("first", "scope-1", "MINUTES:5", NOW));
        var json = new String(bytes, StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> IntelligenceWire.decode(json.replace("gmie-intelligence-v1", "unsupported-v2").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> IntelligenceWire.decode(json.replace("-0.50", "9.50").getBytes(StandardCharsets.UTF_8)));
        assertThrows(IllegalArgumentException.class, () -> IntelligenceWire.decode(new byte[262145]));
    }

    @Test
    void rejectsScalarsInStringFieldsEvenWhenCoercionWouldPreserveTheAssessmentIdentity() {
        var row = new IntelligenceWire.Row("SURPRISE", "release", "difference", null, "QUALIFIED",
                Map.of("decimal", "-0.50", "count", "7", "eligible", "true"), List.of());
        var frame = IntelligenceWire.frame(IntelligenceWire.Audience.SERVICE_3, "fixture-feature-reader", "policy", DECISION,
                "MINUTES:5", Optional.empty(), "scope-1", "first", NOW, Optional.of(EXPIRES), IntelligenceWire.State.AVAILABLE, List.of(row));
        var json = new String(IntelligenceWire.encode(frame), StandardCharsets.UTF_8);
        for (var value : List.of("-0.50", "7", "true")) {
            var malformed = json.replace("\"" + value + "\"", value).getBytes(StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class, () -> IntelligenceWire.decode(malformed));
        }
        assertEquals(frame, IntelligenceWire.decode(json.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void decisionIdentityIncludesScopeAndHorizonAndExcludesDeliveryAttempt() {
        var first = frame("first", "scope-1", "MINUTES:5", NOW);
        var again = frame("second", "scope-1", "MINUTES:5", NOW.plusSeconds(1));
        assertEquals(first.decisionId(), again.decisionId());
        assertEquals(first.assessmentId(), again.assessmentId());
        assertNotEquals(first.attempt(), again.attempt());
        assertNotEquals(first.decisionId(), frame("first", "scope-2", "MINUTES:5", NOW).decisionId());
        assertNotEquals(first.decisionId(), frame("first", "scope-1", "MINUTES:15", NOW).decisionId());
    }

    @Test
    void acknowledgedConsumerClockIsIndependentAndCannotBackdateOrReferenceAnotherAssessment() {
        var frame = frame("first", "scope-1", "MINUTES:5", NOW);
        assertEquals(IntelligenceWire.DeliveryState.CONSUMER_UNAVAILABLE, IntelligenceWire.deliver(frame, NOW, null).state());
        var denied = IntelligenceWire.frame(frame.audience(), frame.recipient(), frame.policy(), DECISION, frame.horizon(),
                Optional.empty(), frame.scope(), frame.attempt(), NOW, Optional.empty(), IntelligenceWire.State.AUTHORIZATION_DENIED, List.of());
        assertEquals(IntelligenceWire.DeliveryState.AUTHORIZATION_DENIED, IntelligenceWire.deliver(denied, NOW, value -> fail("Denied wire sent")).state());
        assertEquals(IntelligenceWire.DeliveryState.INVALID_RECEIPT, IntelligenceWire.deliver(frame, NOW, value ->
                Optional.of(new IntelligenceWire.Receipt(frame.recipient(), frame.assessmentId(), frame.attempt(), DECISION))).state());
        assertEquals(IntelligenceWire.DeliveryState.INVALID_RECEIPT, IntelligenceWire.deliver(frame, NOW, value ->
                Optional.of(new IntelligenceWire.Receipt(frame.recipient(), "other-assessment", frame.attempt(), NOW))).state());
        assertEquals(IntelligenceWire.DeliveryState.EXPIRED, IntelligenceWire.deliver(frame, EXPIRES, value -> fail("Expired wire sent")).state());
        var received = NOW.plusSeconds(2);
        var delivery = IntelligenceWire.deliver(frame, NOW, value -> {
            var decoded = IntelligenceWire.decode(value);
            return Optional.of(new IntelligenceWire.Receipt(decoded.recipient(), decoded.assessmentId(), decoded.attempt(), received));
        });
        assertEquals(IntelligenceWire.DeliveryState.OBSERVED, delivery.state());
        assertEquals(Optional.of(received), delivery.consumerObservedAt());
    }

    private static IntelligenceWire.Frame example(String name) throws Exception {
        return IntelligenceWire.decode(Files.readAllBytes(Path.of("docs", "contracts", "examples", name)));
    }

    private static IntelligenceWire.Frame frame(String attempt, String scope, String horizon, Instant now) {
        var row = new IntelligenceWire.Row("SURPRISE", "release", "difference", null, "QUALIFIED",
                Map.of("value", "-0.50", "unit", "PERCENTAGE_POINTS"), List.of());
        return IntelligenceWire.frame(IntelligenceWire.Audience.SERVICE_3, "fixture-feature-reader", "policy", DECISION, horizon,
                Optional.empty(), scope, attempt, now, Optional.of(EXPIRES), IntelligenceWire.State.AVAILABLE, List.of(row));
    }
}

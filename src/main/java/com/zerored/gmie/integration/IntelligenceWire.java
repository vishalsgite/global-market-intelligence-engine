package com.zerored.gmie.integration;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/** Bounded synthetic request/reply protocol. No connector, outbox, raw text or assertion digest. */
public final class IntelligenceWire {
    public static final String VERSION = "gmie-intelligence-v1";
    public static final String APPROVED_VERSION = "gmie-intelligence-v2";
    private static final int MAX_BYTES = 262_144;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual, text -> text
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();
    private IntelligenceWire() { }

    public enum Audience { SERVICE_3, CONSTITUENT_ENGINE }
    public enum State { AVAILABLE, DEGRADED, INCOMPATIBLE, AUTHORIZATION_DENIED, LIMIT_EXCEEDED }
    public enum DeliveryState { OBSERVED, CONSUMER_UNAVAILABLE, AUTHORIZATION_DENIED, OUTPUT_UNAVAILABLE, EXPIRED, INVALID_RECEIPT }

    /** Null predecessor and committed time mean the corresponding evidence is absent. */
    public record Evidence(String revision, String predecessor, List<String> lineage, String committed, Map<String, String> clocks) {
        public Evidence {
            text(revision, 200);
            if (predecessor != null) text(predecessor, 200);
            if (committed != null) Instant.parse(committed);
            lineage = List.copyOf(lineage);
            if (lineage.size() > 256) throw new IllegalArgumentException("Excessive lineage");
            lineage.forEach(value -> text(value, 200));
            clocks = attributes(clocks);
        }
    }

    public record Row(String family, String subject, String revision, String predecessor, String state,
            Map<String, String> fields, List<Evidence> evidence) {
        public Row {
            identifier(family);
            identifier(state);
            text(subject, 200);
            text(revision, 200);
            if (predecessor != null) text(predecessor, 200);
            fields = attributes(fields);
            evidence = List.copyOf(evidence);
            if (evidence.size() > 256) throw new IllegalArgumentException("Excessive evidence");
        }
    }

    public record Frame(String schema, String mode, Audience audience, String recipient, String policy,
            String underlying, String decision, String horizon, String comparison, String scope, String decisionId, String assessmentId,
            String attempt, String generated, String expires, State state, List<Row> rows) {
        public Frame {
            rows = List.copyOf(rows);
            if (!(VERSION.equals(schema) && "SYNTHETIC".equals(mode)
                    || APPROVED_VERSION.equals(schema) && ("OPERATIONAL".equals(mode) || "SYNTHETIC".equals(mode))) || !"NIFTY".equals(underlying)
                    || rows.size() > 256 || audience == null || state == null) throw new IllegalArgumentException("Unsupported intelligence frame");
            identifier(recipient); identifier(policy); identifier(attempt); identifier(scope);
            identifier(horizon); identifier(decisionId); identifier(assessmentId);
            if (Instant.parse(generated).isBefore(Instant.parse(decision))
                    || comparison != null && !Instant.parse(comparison).isBefore(Instant.parse(decision))
                    || ((state == State.AVAILABLE || state == State.DEGRADED) != (expires != null))
                    || expires != null && !Instant.parse(generated).isBefore(Instant.parse(expires))
                    || expires == null && !rows.isEmpty()) throw new IllegalArgumentException("Invalid intelligence availability");
            if (!decisionKey(schema, mode, audience, recipient, policy, decision, horizon, comparison, scope).equals(decisionId)
                    || !assessmentKey(decisionId, state, rows, expires).equals(assessmentId)) {
                throw new IllegalArgumentException("Invalid assessment identity");
            }
        }
    }

    private static Map<String, String> attributes(Map<String, String> values) {
        if (values.size() > 125) throw new IllegalArgumentException("Excessive attributes");
        values.values().forEach(value -> text(value, 600));
        return Collections.unmodifiableMap(new TreeMap<>(values));
    }

    private static void text(String value, int maximum) {
        if (value == null || value.codePointCount(0, value.length()) > maximum) {
            throw new IllegalArgumentException("Invalid wire string");
        }
    }

    static Frame frame(Audience audience, String recipient, String policy, Instant decision, String horizon,
            Optional<Instant> comparison, String scope, String attempt, Instant now, Optional<Instant> until, State state, List<Row> content) {
        return frame(VERSION, "SYNTHETIC", audience, recipient, policy, decision, horizon, comparison, scope, attempt, now, until, state, content);
    }

    public static Frame approvedFrame(boolean production, Audience audience, String recipient, String policy, Instant decision,
            String horizon, String scope, String attempt, Instant now, Instant until, List<Row> content) {
        return frame(APPROVED_VERSION, production ? "OPERATIONAL" : "SYNTHETIC", audience, recipient, policy,
                decision, horizon, Optional.empty(), scope, attempt, now, Optional.of(until), State.DEGRADED, content);
    }

    private static Frame frame(String schema, String mode, Audience audience, String recipient, String policy, Instant decision,
            String horizon, Optional<Instant> comparison, String scope, String attempt, Instant now, Optional<Instant> until,
            State state, List<Row> content) {
        var earlier = comparison.map(Instant::toString).orElse(null);
        var key = decisionKey(schema, mode, audience, recipient, policy, decision.toString(), horizon, earlier, scope);
        var rows = content.stream().sorted(Comparator.comparing(Row::family).thenComparing(Row::subject)
                .thenComparing(Row::revision).thenComparing(JSON::writeValueAsString)).toList();
        var expiry = until.map(Instant::toString).orElse(null);
        return new Frame(schema, mode, audience, recipient, policy, "NIFTY", decision.toString(), horizon,
                earlier, scope, key, assessmentKey(key, state, rows, expiry), attempt, now.toString(), expiry, state, rows);
    }

    private static String decisionKey(String schema, String mode, Audience audience, String recipient, String policy, String decision,
                                      String horizon, String comparison, String scope) {
        if (VERSION.equals(schema)) return versionedSourceKey("consumer-decision-v1", audience.name(), recipient, policy, decision,
                horizon, comparison == null ? "" : comparison, scope);
        return versionedSourceKey("consumer-decision-v2", mode, audience.name(), recipient, policy, decision,
                horizon, comparison == null ? "" : comparison, scope);
    }

    private static String assessmentKey(String decision, State state, List<Row> rows, String expires) {
        // This checksum covers only the already disclosed wire view. It is not a source assertion fingerprint.
        try {
            var bytes = JSON.writeValueAsBytes(List.of(decision, state.name(), expires == null ? "" : expires, rows));
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            return "consumer-assessment-v1:" + java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    /** Restrict a released frame to a separately checked outer recipient grant. */
    public static Frame capExpiry(Frame view, Instant deadline) {
        if (view.expires() == null || !deadline.isBefore(Instant.parse(view.expires()))) return view;
        var generated = Instant.parse(view.generated());
        boolean allowed = generated.isBefore(deadline);
        return frame(view.schema(), view.mode(), view.audience(), view.recipient(), view.policy(), Instant.parse(view.decision()), view.horizon(),
                Optional.ofNullable(view.comparison()).map(Instant::parse), view.scope(), view.attempt(), generated,
                allowed ? Optional.of(deadline) : Optional.empty(), allowed ? view.state() : State.AUTHORIZATION_DENIED,
                allowed ? view.rows() : List.of());
    }

    public static byte[] encode(Frame frame) {
        var wire = JSON.writeValueAsBytes(frame);
        if (wire.length > MAX_BYTES) throw new IllegalArgumentException("Intelligence frame exceeds its bound");
        return wire;
    }

    public static Frame decode(byte[] wire) {
        if (wire.length == 0 || wire.length > MAX_BYTES) throw new IllegalArgumentException("Invalid frame size");
        try {
            return JSON.readValue(wire, Frame.class);
        } catch (RuntimeException malformed) {
            throw new IllegalArgumentException("Invalid intelligence frame", malformed);
        }
    }

    @FunctionalInterface
    public interface FixtureRecipient { Optional<Receipt> receive(byte[] value); }
    public record Receipt(String recipient, String assessmentId, String attempt, Instant observedAt) { }
    public record Delivery(DeliveryState state, Optional<Instant> consumerObservedAt) { }

    /** No retries, durable commitment claims or queue. The receiver independently supplies its observation clock. */
    static Delivery deliver(Frame frame, Instant now, FixtureRecipient target) {
        if (frame.state() == State.AUTHORIZATION_DENIED) return new Delivery(DeliveryState.AUTHORIZATION_DENIED, Optional.empty());
        if (frame.expires() == null) return new Delivery(DeliveryState.OUTPUT_UNAVAILABLE, Optional.empty());
        if (!now.isBefore(Instant.parse(frame.expires()))) return new Delivery(DeliveryState.EXPIRED, Optional.empty());
        if (target == null) return new Delivery(DeliveryState.CONSUMER_UNAVAILABLE, Optional.empty());
        Optional<Receipt> receipt;
        try {
            receipt = target.receive(encode(frame));
        } catch (RuntimeException unavailable) {
            return new Delivery(DeliveryState.CONSUMER_UNAVAILABLE, Optional.empty());
        }
        if (receipt.isEmpty()) return new Delivery(DeliveryState.CONSUMER_UNAVAILABLE, Optional.empty());
        var observed = receipt.orElseThrow();
        if (!frame.recipient().equals(observed.recipient()) || !frame.assessmentId().equals(observed.assessmentId())
                || !frame.attempt().equals(observed.attempt()) || observed.observedAt() == null
                || observed.observedAt().isBefore(now) || !observed.observedAt().isBefore(Instant.parse(frame.expires()))) {
            return new Delivery(DeliveryState.INVALID_RECEIPT, Optional.empty());
        }
        return new Delivery(DeliveryState.OBSERVED, Optional.of(observed.observedAt()));
    }
}

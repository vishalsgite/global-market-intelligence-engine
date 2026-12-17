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
import tools.jackson.databind.json.JsonMapper;

/** Bounded synthetic request/reply protocol. No connector, outbox, raw text or assertion digest. */
public final class IntelligenceWire {
    public static final String VERSION = "gmie-intelligence-v1";
    private static final int MAX_BYTES = 262_144;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private IntelligenceWire() { }

    public enum Audience { SERVICE_3, CONSTITUENT_ENGINE }
    public enum State { AVAILABLE, DEGRADED, INCOMPATIBLE, AUTHORIZATION_DENIED, LIMIT_EXCEEDED }
    public enum DeliveryState { OBSERVED, CONSUMER_UNAVAILABLE, AUTHORIZATION_DENIED, OUTPUT_UNAVAILABLE, EXPIRED, INVALID_RECEIPT }

    /** Null predecessor and committed time mean the corresponding evidence is absent. */
    public record Evidence(String revision, String predecessor, List<String> lineage, String committed, Map<String, String> clocks) {
        public Evidence {
            lineage = List.copyOf(lineage);
            clocks = Collections.unmodifiableMap(new TreeMap<>(clocks));
        }
    }

    public record Row(String family, String subject, String revision, String predecessor, String state,
            Map<String, String> fields, List<Evidence> evidence) {
        public Row {
            fields = Collections.unmodifiableMap(new TreeMap<>(fields));
            evidence = List.copyOf(evidence);
        }
    }

    public record Frame(String schema, String mode, Audience audience, String recipient, String policy,
            String underlying, String decision, String horizon, String comparison, String scope, String decisionId, String assessmentId,
            String attempt, String generated, String expires, State state, List<Row> rows) {
        public Frame {
            rows = List.copyOf(rows);
            if (!VERSION.equals(schema) || !"SYNTHETIC".equals(mode) || !"NIFTY".equals(underlying)
                    || rows.size() > 256 || audience == null || state == null) throw new IllegalArgumentException("Unsupported intelligence frame");
            identifier(recipient); identifier(policy); identifier(attempt); identifier(scope);
            if (Instant.parse(generated).isBefore(Instant.parse(decision))
                    || comparison != null && !Instant.parse(comparison).isBefore(Instant.parse(decision))
                    || ((state == State.AVAILABLE || state == State.DEGRADED) != (expires != null))
                    || expires != null && !Instant.parse(generated).isBefore(Instant.parse(expires))
                    || expires == null && !rows.isEmpty()) throw new IllegalArgumentException("Invalid intelligence availability");
            if (!decisionKey(audience, recipient, policy, decision, horizon, comparison, scope).equals(decisionId)
                    || !assessmentKey(decisionId, state, rows, expires).equals(assessmentId)) {
                throw new IllegalArgumentException("Invalid assessment identity");
            }
        }
    }

    static Frame frame(Audience audience, String recipient, String policy, Instant decision, String horizon,
            Optional<Instant> comparison, String scope, String attempt, Instant now, Optional<Instant> until, State state, List<Row> content) {
        var earlier = comparison.map(Instant::toString).orElse(null);
        var key = decisionKey(audience, recipient, policy, decision.toString(), horizon, earlier, scope);
        var rows = content.stream().sorted(Comparator.comparing(Row::family).thenComparing(Row::subject)
                .thenComparing(Row::revision).thenComparing(JSON::writeValueAsString)).toList();
        var expiry = until.map(Instant::toString).orElse(null);
        return new Frame(VERSION, "SYNTHETIC", audience, recipient, policy, "NIFTY", decision.toString(), horizon,
                earlier, scope, key, assessmentKey(key, state, rows, expiry), attempt, now.toString(), expiry, state, rows);
    }

    private static String decisionKey(Audience audience, String recipient, String policy, String decision, String horizon, String comparison, String scope) {
        return versionedSourceKey("consumer-decision-v1", audience.name(), recipient, policy, decision, horizon,
                comparison == null ? "" : comparison, scope);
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

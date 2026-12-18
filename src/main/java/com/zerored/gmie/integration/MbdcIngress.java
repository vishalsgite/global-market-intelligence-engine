package com.zerored.gmie.integration;

import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Authenticated, detached MBDC port for admitted upstream fixtures. A live connection requires a released transport. */
public final class MbdcIngress {
    public enum Status { UNAUTHORIZED, OUTSIDE_SCOPE, DECODED }
    public record Receipt(Status status, Optional<MbdcInput.Market> market) { }

    public record Grant(String digest, Set<UUID> instruments, Set<String> topics, Instant starts, Instant ends) {
        public Grant {
            instruments = Set.copyOf(instruments);
            topics = Set.copyOf(topics);
            if (digest == null || !digest.matches("[0-9a-f]{64}") || instruments.isEmpty() || instruments.size() > 32
                    || topics.isEmpty() || topics.size() > 5 || starts == null || ends == null || !starts.isBefore(ends)) {
                throw new IllegalArgumentException("Invalid MBDC consumer grant");
            }
        }
        @Override public String toString() { return "MBDC upstream grant"; }
    }

    private final Clock clock;
    private final List<Grant> grants;
    private final Map<UUID, MbdcInput.Binding> bindings;
    private final GlobalMarketOfflineMapper mapper;

    public MbdcIngress(Clock clock, List<Grant> grants, Map<UUID, MbdcInput.Binding> bindings, GlobalMarketOfflineMapper mapper) {
        this.clock = Objects.requireNonNull(clock);
        this.grants = List.copyOf(grants);
        this.bindings = Map.copyOf(bindings);
        this.mapper = Objects.requireNonNull(mapper);
        if (this.grants.isEmpty() || this.grants.size() > 16 || this.bindings.isEmpty() || this.bindings.size() > 32
                || this.bindings.entrySet().stream().anyMatch(pair -> !pair.getKey().equals(pair.getValue().canonical()))
                || this.grants.stream().map(Grant::digest).distinct().count() != this.grants.size()) {
            throw new IllegalArgumentException("Invalid MBDC upstream authorization");
        }
    }

    public Receipt receive(String credential, byte[] wire, MbdcInput.Delivery delivery, UUID instrument, MbdcInput.Arrival arrival,
                           Optional<MbdcInput.Market> predecessor) {
        if (credential == null || !credential.matches("[A-Za-z0-9_-]{43,128}")) return withheld(Status.UNAUTHORIZED);
        var token = HexFormat.of().parseHex(digest(credential));
        var now = clock.instant();
        var match = grants.stream().filter(grant -> MessageDigest.isEqual(token, HexFormat.of().parseHex(grant.digest())))
                .filter(grant -> !now.isBefore(grant.starts()) && now.isBefore(grant.ends())).findFirst();
        if (match.isEmpty()) return withheld(Status.UNAUTHORIZED);
        var grant = match.orElseThrow();
        var binding = bindings.get(instrument);
        if (delivery == null || binding == null || !grant.instruments().contains(instrument) || !grant.topics().contains(delivery.topic())
                || delivery.lane() != MbdcInput.DeliveryLane.ACCEPTED_STREAM_FIXTURE
                || arrival.consumerDurable().isAfter(now)) return withheld(Status.OUTSIDE_SCOPE);
        return new Receipt(Status.DECODED, Optional.of(MbdcInput.acceptedFixture(wire, delivery, binding, arrival, mapper, predecessor)));
    }

    private static Receipt withheld(Status status) { return new Receipt(status, Optional.empty()); }

    /** Hashes a supplied high-entropy upstream bearer reference, never source payloads. */
    public static String digest(String credential) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(credential.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("MBDC authentication unavailable", unavailable);
        }
    }
}

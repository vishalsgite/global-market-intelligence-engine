package com.zerored.gmie.acquisition;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.acquisition.ProviderPayloads.InvalidPayload;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** B001. A complete synthetic directory is one item. The wire supplies neither a publication time nor economic authority. */
public final class GlobalMaster implements ProviderPayloads.Item {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    private static final Pattern ENVELOPE = Pattern.compile(
            "(?:0?[1-9]|1[0-2])\\.[0-5][0-9](?:AM|PM) (?:Monday|Tuesday|Wednesday|Thursday|Friday|Saturday|Sunday)");
    private static final String DAY = "(?:Mon|Tue|Wed|Thu|Fri|Sat|Sun)";
    private static final Pattern DAYS = Pattern.compile(DAY + "-" + DAY);
    private static final Set<String> EMPTY = Set.of("isin", "instrument_type", "asset_symbol", "underlying_symbol",
            "exchange_token", "asset_key", "underlying_key", "asset_type", "underlying_type", "price_quote_unit");
    private static final Set<String> ZERO = Set.of("lot_size", "freeze_quantity", "minimum_lot", "tick_size",
            "strike_price", "qty_multiplier", "mtf_bracket");

    /** These are display and refresh hints. Named sessions and executable price bases need separate proof. */
    public record Entry(String key, String name, String tradingSymbol, String segment, String country, String exchange,
            Duration refresh, String startTime, String endTime, String weekDays) {
        @Override public String toString() { return "GlobalMaster.Entry[" + segment + "]"; }
    }

    private final Map<String, Entry> entries;
    private final String digest;
    private final Instant received;

    private GlobalMaster(Map<String, Entry> entries, String digest, Instant received) {
        this.entries = Map.copyOf(entries);
        this.digest = digest;
        this.received = Objects.requireNonNull(received);
    }

    public Map<String, Entry> entries() { return entries; }
    public String digest() { return digest; }
    @Override public Instant received() { return received; }
    @Override public Optional<Instant> sourceTime() { return Optional.empty(); }

    /** For the authorized synthetic lane. Fingerprint decompressed bytes so gzip headers cannot change edition identity. */
    static GlobalMaster decode(byte[] compressed, int maxDecodedBytes, int maxRows, Instant received) {
        if (compressed == null || compressed.length > 1_048_576 || maxDecodedBytes < 1 || maxDecodedBytes > 1_048_576
                || maxRows < 1 || maxRows > 512) throw new InvalidPayload();
        try {
            var bytes = decompress(compressed, maxDecodedBytes);
            var rows = JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
            if (!rows.isArray() || rows.isEmpty() || rows.size() > maxRows) throw new InvalidPayload();
            var entries = new HashMap<String, Entry>();
            for (var row : rows) {
                var entry = parse(row);
                if (entries.putIfAbsent(entry.key(), entry) != null) throw new InvalidPayload();
            }
            var hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            return new GlobalMaster(entries, HexFormat.of().formatHex(hash), received);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        } catch (DataFormatException | CharacterCodingException | RuntimeException invalid) {
            // Never propagate parser excerpts or file headers into acquisition diagnostics.
            throw new InvalidPayload();
        }
    }

    // Require exactly one member, including its trailer. GZIPInputStream accepts concatenated members and trailing junk.
    private static byte[] decompress(byte[] bytes, int limit) throws DataFormatException {
        var input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (input.getShort() != (short) 0x8b1f || input.get() != 8) throw new InvalidPayload();
        int flags = Byte.toUnsignedInt(input.get());
        if ((flags & 0xe0) != 0) throw new InvalidPayload();
        input.position(10);
        if ((flags & 4) != 0) {
            int extra = Short.toUnsignedInt(input.getShort());
            input.position(input.position() + extra);
        }
        if ((flags & 8) != 0) skipHeaderText(input);
        if ((flags & 16) != 0) skipHeaderText(input);
        var crc = new CRC32();
        if ((flags & 2) != 0) {
            crc.update(bytes, 0, input.position());
            if ((short) crc.getValue() != input.getShort()) throw new InvalidPayload();
            crc.reset();
        }
        int size = input.getInt(bytes.length - 4);
        if (size < 1 || size > limit) throw new InvalidPayload();
        var result = new byte[size];
        var inflater = new Inflater(true);
        try {
            inflater.setInput(input);
            if (inflater.inflate(result) != size) throw new InvalidPayload();
            // A full output buffer may leave an end marker. Reject any actual byte past the declared size.
            if (!inflater.finished() && inflater.inflate(new byte[1]) != 0) throw new InvalidPayload();
            if (!inflater.finished() || input.remaining() != 8) throw new InvalidPayload();
        } finally {
            inflater.end();
        }
        crc.update(result);
        if (input.getInt() != (int) crc.getValue()) throw new InvalidPayload();
        return result;
    }

    private static void skipHeaderText(ByteBuffer input) {
        while (input.get() != 0) { /* bounded by the compressed body */ }
    }

    private static Entry parse(JsonNode row) {
        // The announcement has the short form. The instrument guide additionally shows blank and zero placeholders.
        if (!row.isObject() || !isFalse(row.path("weekly")) || !isFalse(row.path("mtf_enabled"))) throw new InvalidPayload();
        if (row.size() != 12) {
            if (row.size() != 12 + EMPTY.size() + ZERO.size()) throw new InvalidPayload();
            for (var name : EMPTY) {
                if (!row.path(name).isString() || !row.path(name).stringValue().isEmpty()) throw new InvalidPayload();
            }
            for (var name : ZERO) {
                if (!row.path(name).isNumber() || row.path(name).decimalValue().signum() != 0) throw new InvalidPayload();
            }
        }
        var key = text(row, "instrument_key");
        ProviderRequest.checkGlobalKey(key);
        var segment = text(row, "segment");
        var country = text(row, "country");
        var start = text(row, "start_time");
        var end = text(row, "end_time");
        var days = text(row, "week_days");
        if (!key.startsWith(segment + "|") || !"GLOBAL".equals(text(row, "exchange"))
                || country.isEmpty() != segment.equals("GLOBAL_INDICATOR")
                || !ENVELOPE.matcher(start).matches() || !ENVELOPE.matcher(end).matches() || !DAYS.matcher(days).matches()) {
            throw new InvalidPayload();
        }
        var refresh = Duration.ofSeconds(switch (text(row, "latency")) {
            case "20 Seconds" -> 20;
            case "120 Seconds" -> 120;
            case "900 Seconds" -> 900;
            default -> throw new InvalidPayload();
        });
        return new Entry(key, text(row, "name"), text(row, "trading_symbol"), segment, country, "GLOBAL", refresh, start, end, days);
    }

    private static boolean isFalse(JsonNode value) {
        return value.isBoolean() && !value.booleanValue();
    }

    private static String text(JsonNode row, String name) {
        var node = row.path(name);
        if (!node.isString()) throw new InvalidPayload();
        var value = node.stringValue();
        if (value.length() > 128 || !value.equals(value.strip()) || value.isEmpty() && !name.equals("country")
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.SURROGATE
                        || Character.getType(c) == Character.FORMAT)) throw new InvalidPayload();
        return value;
    }

    /** Externally evidenced publication, half-open validity and knowledge time for one complete file. */
    public record Edition(String id, Optional<String> predecessor, String digest, Instant published,
            Instant effectiveFrom, Instant effectiveUntil, Instant verified, String timeEvidence) {
        public Edition {
            identifier(id);
            predecessor.ifPresent(SourceCatalog::identifier);
            identifier(timeEvidence);
            if (predecessor.filter(id::equals).isPresent() || !digest.matches("[0-9a-f]{64}")
                    || !effectiveFrom.isBefore(effectiveUntil) || published.isAfter(verified)) {
                throw new IllegalArgumentException("Invalid global master edition");
            }
        }
    }

    /**
     * The independent instrument authority pins the file and opaque key. Specification identifies the exact contract,
     * index variant or construction methodology. Naming a row, venue or symbol alone cannot authorize any basis.
     */
    public record Definition(String key, String masterDigest, Instrument instrument, String underlying,
            String specification, Optional<Instant> expiry, Instant from, Instant until, Instant verified, String timeEvidence) {
        public Definition {
            ProviderRequest.checkGlobalKey(key);
            identifier(underlying);
            identifier(specification);
            identifier(timeEvidence);
            Objects.requireNonNull(verified);
            if (!masterDigest.matches("[0-9a-f]{64}") || !from.isBefore(until)
                    || (instrument.basis() == Basis.FUTURES_CONTRACT) != expiry.isPresent()
                    || expiry.filter(at -> !from.isBefore(at)).isPresent()) {
                throw new IllegalArgumentException("Invalid independent global instrument definition");
            }
        }

        /** Stable across master refreshes, label changes and rechecks of the same economic definition. */
        public Instrument boundInstrument() {
            var identity = ObservationIdentity.versionedSourceKey("global-definition-v1", key, instrument.id(),
                    instrument.identityEvidence(), instrument.venue(), instrument.calendarVersion(), instrument.basis().name(),
                    instrument.unit().name(), instrument.currency().map(Currency::getCurrencyCode).orElse(""),
                    underlying, specification, expiry.map(Instant::toString).orElse(""));
            return new Instrument(instrument.id(), instrument.venue(), instrument.calendarVersion(),
                    instrument.basis(), instrument.unit(), instrument.currency(), identity);
        }
    }

    /** Retain the first receipt for an exact retry. Reject conflicts and missing parents against the supplied chain head. */
    public Dated dated(Edition edition, Optional<Dated> previous) {
        if (!digest.equals(edition.digest()) || edition.published().isAfter(received)) {
            throw new IllegalArgumentException("Master content or publication mismatch");
        }
        var parent = previous.orElse(null);
        if (parent != null && parent.edition.equals(edition) && !received.isBefore(parent.master.received)) return parent;
        if (received.isAfter(edition.verified()) || !edition.predecessor().equals(previous.map(p -> p.edition.id()))
                || parent != null && (edition.published().isBefore(parent.edition.published())
                || !edition.verified().isAfter(parent.edition.verified())
                || edition.effectiveFrom().isBefore(parent.edition.effectiveFrom()))) {
            throw new IllegalArgumentException("Unproven master succession");
        }
        int depth = 1;
        for (var prior = parent; prior != null; prior = prior.previous) {
            if (++depth > 64 || prior.edition.id().equals(edition.id())) {
                throw new IllegalArgumentException("Master replay window exceeded or edition already used");
            }
        }
        return new Dated(this, edition, parent);
    }

    /** Bounded offline history. Callers must supply the complete approved chain head for their decision. */
    public static final class Dated {
        private final GlobalMaster master;
        private final Edition edition;
        private final Dated previous;

        private Dated(GlobalMaster master, Edition edition, Dated previous) {
            this.master = master;
            this.edition = edition;
            this.previous = previous;
        }

        public GlobalMaster master() { return master; }
        public Edition edition() { return edition; }

        public Optional<Dated> at(Instant start, Instant asOf) {
            if (start.isAfter(asOf)) return Optional.empty();
            for (var current = this; current != null; current = current.previous) {
                var version = current.edition;
                if (!version.verified().isAfter(asOf) && !start.isBefore(version.effectiveFrom())) {
                    // Once superseded, a row cannot reappear when a later file expires or removes it.
                    return start.isBefore(version.effectiveUntil()) ? Optional.of(current) : Optional.empty();
                }
            }
            return Optional.empty();
        }

        /** A point has equal endpoints. A candle spans [start,end) and must have a single definition throughout. */
        public Optional<Instrument> bind(Definition definition, Instant start, Instant end, Instant asOf) {
            if (end.isBefore(start) || end.isAfter(asOf) || definition.verified().isAfter(asOf)
                    || start.isBefore(definition.from()) || !start.isBefore(definition.until()) || end.isAfter(definition.until())
                    || definition.expiry().filter(at -> !start.isBefore(at) || end.isAfter(at)).isPresent()) return Optional.empty();
            var selected = at(start, asOf).orElse(null);
            if (selected == null || end.isAfter(selected.edition.effectiveUntil())
                    || !selected.master.digest.equals(definition.masterDigest())) return Optional.empty();
            var entry = selected.master.entries.get(definition.key());
            if (entry == null || entry.segment().equals("GLOBAL_INDEX")
                    != (definition.instrument().unit() == Observation.Unit.INDEX_POINTS)) return Optional.empty();
            for (var later = this; later != selected; later = later.previous) {
                if (!later.edition.verified().isAfter(asOf) && later.edition.effectiveFrom().isBefore(end)) return Optional.empty();
            }
            return Optional.of(definition.boundInstrument());
        }
    }
}

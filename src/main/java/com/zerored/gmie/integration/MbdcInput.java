package com.zerored.gmie.integration;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Edition;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Normalized;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Detached decoder for the pinned MBDC v1 contracts. Transport verification and fixture grants are external prerequisites. */
public final class MbdcInput {
    public static final String CONTRACT = "mbdc-v1-fixture";
    private static final ZoneId NSE_ZONE = ZoneId.of("Asia/Kolkata");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Map<String, Integer> FRAMES = Map.of("ONE_MINUTE", 1, "FIVE_MINUTE", 5, "FIFTEEN_MINUTE", 15);
    private MbdcInput() { }

    public enum Segment { NSE_EQUITY, NSE_FNO }
    public enum State { QUALIFIED_FIXTURE, QUALIFIED, INCOMPATIBLE, MISSING_SOURCE_CLOCK, MISSING_PREDECESSOR, UNAVAILABLE }

    public record Arrival(String reference, Instant received, Instant firstKnown, Instant qualified, Instant consumerDurable,
                          TemporalEvidence.Origin origin) {
        public Arrival(String reference, Instant received, Instant firstKnown, Instant qualified, Instant consumerDurable) {
            this(reference, received, firstKnown, qualified, consumerDurable, TemporalEvidence.Origin.SYNTHETIC);
        }

        public Arrival {
            reference = SourceCatalog.identifier(reference);
            if ((origin != TemporalEvidence.Origin.SYNTHETIC && origin != TemporalEvidence.Origin.CONTEMPORANEOUS)
                    || received.isAfter(firstKnown) || firstKnown.isAfter(qualified) || qualified.isAfter(consumerDurable)) {
                throw new IllegalArgumentException("Conflicting local availability");
            }
        }
    }

    public enum DeliveryLane { ACCEPTED_STREAM_FIXTURE, AUTHENTICATED_BROKER, HISTORICAL_REPLAY, LEGACY }

    /** Separately attested transport coordinates. Only the isolated fixture harness is a caller in this phase. */
    public record Delivery(DeliveryLane lane, String provider, String topic, String key, int partition, long offset) { }

    public static Market acceptedFixture(byte[] bytes, Delivery delivery, Binding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        if (arrival.origin()!=TemporalEvidence.Origin.SYNTHETIC
                || delivery.lane() != DeliveryLane.ACCEPTED_STREAM_FIXTURE || !"KITE".equals(delivery.provider())
                || delivery.partition() < 0 || delivery.offset() < 0 || !binding.canonical().toString().equals(delivery.key())) {
            return withheld(State.INCOMPATIBLE);
        }
        // The detached decoder verifies exact topic, token, instrument, edition and correction predecessor.
        return market(bytes, delivery.topic(), binding, arrival, mapper, previous);
    }

    record ExclusionKey(UUID instrument, long token, Instant observed) { }

    /** Validates a canonical tick before its identity can be used for a metadata-only exclusion. */
    static Optional<ExclusionKey> exclusionKey(byte[] wire, Delivery delivery, Instant received) {
        if (!"marketdata.ticks.normalized".equals(delivery.topic())) return Optional.empty();
        try {
            var envelope = parse(wire);
            var metadata = envelope.path("metadata");
            var payload = envelope.path("payload");
            var instrument = uuid(metadata, "canonicalInstrumentId");
            var token = integer(metadata, "instrumentToken");
            var observed = time(payload, "exchangeTimestamp");
            var ingress = time(payload, "systemIngressTimestamp");
            var published = time(metadata, "timestamp");
            uuid(metadata, "eventId");
            decimal(payload, "lastPrice");
            if (instrument.toString().equals(delivery.key()) && integer(metadata, "schemaVersion") == 1
                    && "TICK_NORMALIZED".equals(string(metadata, "eventType")) && token > 0
                    && token == integer(payload, "instrumentToken") && "EXCHANGE_WIRE".equals(string(payload, "timestampSource"))
                    && !observed.isAfter(ingress) && !ingress.isAfter(published) && !published.isAfter(received)) {
                return Optional.of(new ExclusionKey(instrument, token, observed));
            }
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    static Optional<ExclusionKey> authorizationKey(byte[] wire, Delivery delivery, Instant received) {
        if ("marketdata.ticks.normalized".equals(delivery.topic())) return exclusionKey(wire,delivery,received);
        try {
            var envelope=parse(wire);
            var metadata=envelope.path("metadata");
            var payload=envelope.path("payload");
            var instrument=uuid(metadata,"canonicalInstrumentId");
            var token=integer(metadata,"instrumentToken");
            var publication=time(metadata,"timestamp");
            var type=string(metadata,"eventType");
            if (!instrument.toString().equals(delivery.key()) || integer(metadata,"schemaVersion")!=1 || token<1
                    || token!=integer(payload,"instrumentToken") || publication.isAfter(received)) return Optional.empty();
            boolean correction="CANDLE_CORRECTED".equals(type) && "marketdata.candles.corrected".equals(delivery.topic());
            var body=correction ? payload.path("correctedCandle") : payload;
            var frame=string(body,"timeFrame");
            var end=time(body,"bucketEndTime");
            if (FRAMES.get(frame)==null || token!=integer(body,"instrumentToken") || end.isAfter(publication)
                    || !correction && !(type.equals("CANDLE_"+frame)
                        && delivery.topic().equals("marketdata.candles."+FRAMES.get(frame)+"m"))) return Optional.empty();
            return Optional.of(new ExclusionKey(instrument,token,end));
        } catch (RuntimeException incompatible) {
            return Optional.empty();
        }
    }

    public record CalendarResult(ContextModel.Calendar calendar, Observation proof) { }
    public record Market(State state, Optional<Normalized> decoded, Optional<Observation> fact, Optional<Bar> bar, int sequence) {
        public ContextModel.Recipe recipe(String key, DomesticAuthority authority) {
            var mapped = decoded.orElseThrow();
            var observation = fact.orElseThrow();
            if (!authority.marketDataset().equals(observation.claim().revision().scope().dataset())
                    || !authority.instrument().equals(mapped.instrument())) throw new IllegalArgumentException("Wrong domestic authority");
            return new ContextModel.Recipe(key, observation.role(), new ContextModel.Market(mapped.binding(), authority.calendar(),
                    authority.origin()), List.of(new EventEvidence.Pointer(observation.claim().revision(), observation.category(), Optional.empty())), Optional.empty());
        }
    }

    public sealed interface MarketBinding permits Binding, BrokerBinding {
        UUID canonical();
        long token();
        GlobalSession session();
        GlobalMarketOfflineMapper.Instrument instrument();
        SourceCatalog.DatasetId dataset();
        Window effective();
    }

    public record Binding(DomesticAuthority authority, UUID canonical, long token, Segment segment, GlobalSession session)
            implements MarketBinding {
        public Binding {
            Objects.requireNonNull(authority);
            if (token < 1 || !authority.instrument().id().equals(canonical.toString())
                    || !authority.instrument().venue().equals(session.venue())
                    || !authority.instrument().calendarVersion().equals(session.calendarVersion())
                    || !NSE_ZONE.equals(session.zone())
                    || (authority.origin() == ContextModel.MarketOrigin.S1_NIFTY_FUTURES) != (segment == Segment.NSE_FNO)) {
                throw new IllegalArgumentException("Incompatible MBDC reference");
            }
        }
        @Override public GlobalMarketOfflineMapper.Instrument instrument() { return authority.instrument(); }
        @Override public SourceCatalog.DatasetId dataset() { return authority.marketDataset(); }
        @Override public Window effective() { return authority.effective(); }
    }

    public record BrokerBinding(UUID canonical, long token, Segment segment, GlobalSession session,
                                GlobalMarketOfflineMapper.Instrument instrument, SourceCatalog.DatasetId dataset,
                                Window effective, String provider, String sourceInstance, DomesticAuthority.Underlying underlying,
                                ContextModel.MarketOrigin origin) implements MarketBinding {
        public BrokerBinding {
            provider = SourceCatalog.identifier(provider);
            sourceInstance = SourceCatalog.identifier(sourceInstance);
            if (dataset.provider().family()!=SourceCatalog.Family.MBDC || token<1 || !canonical.toString().equals(instrument.id())
                    || !instrument.venue().equals(session.venue()) || !instrument.calendarVersion().equals(session.calendarVersion())
                    || !NSE_ZONE.equals(session.zone()) || session.window().isEmpty()
                    || !DomesticAuthority.matches(underlying,origin,instrument)
                    || (origin == ContextModel.MarketOrigin.S1_NIFTY_FUTURES) != (segment == Segment.NSE_FNO)) {
                throw new IllegalArgumentException("Incompatible authenticated MBDC binding");
            }
        }
    }

    public static Market acceptedBroker(byte[] bytes, Delivery delivery, BrokerBinding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        if (arrival.origin()!=TemporalEvidence.Origin.CONTEMPORANEOUS || delivery.lane()!=DeliveryLane.AUTHENTICATED_BROKER
                || !binding.provider().equals(delivery.provider()) || !binding.canonical().toString().equals(delivery.key())
                || delivery.partition()<0 || delivery.offset()<0) return withheld(State.INCOMPATIBLE);
        return market(bytes, delivery.topic(), binding, arrival, mapper, previous);
    }

    public static Optional<CalendarResult> calendar(byte[] bytes, Segment segment, String name, String venue, String calendarVersion,
            SourceCatalog.Dataset dataset, Arrival arrival) {
        try {
            boolean synthetic = arrival.origin()==TemporalEvidence.Origin.SYNTHETIC;
            boolean rightTransport = synthetic ? dataset.id().provider().synthetic() && dataset.route()==SourceCatalog.Route.IN_MEMORY
                    : dataset.id().provider().family()==SourceCatalog.Family.MBDC && dataset.route()==SourceCatalog.Route.OFFICIAL_PUBLICATION;
            if (!rightTransport || !dataset.categories().contains(SourceCatalog.Category.PUBLICATION)) return Optional.empty();
            var response = parse(bytes);
            if (!"COMPLETE".equals(string(response, "status")) || !segment.name().equals(string(response, "segment"))) return Optional.empty();
            var knownBy = time(response, "knownBy");
            var endDate = LocalDate.parse(string(response, "endDate"));
            var covered = response.path("coveredDays");
            var trading = response.path("sessions");
            if (!covered.isArray() || covered.isEmpty() || covered.size() > 64 || !trading.isArray() || trading.isEmpty()
                    || trading.size() > 32 || knownBy.isAfter(arrival.received())) return Optional.empty();
            var date = endDate.minusDays(covered.size() - 1L);
            var startDate = date;
            var sessions = new ArrayList<GlobalSession>();
            var accepted = new ArrayList<JsonNode>();
            Instant latestRecorded = Instant.MIN;
            for (var day : covered) {
                if (!date.equals(LocalDate.parse(string(day, "date")))) return Optional.empty();
                var id = uuid(day, "evidenceId").toString();
                var type = GlobalSession.Segment.valueOf(string(day, "type"));
                var recorded = time(day, "recordedAt");
                if (recorded.isAfter(knownBy) || !day.path("publishedAt").isNull() && !day.path("publishedAt").isMissingNode()
                        && time(day, "publishedAt").isAfter(recorded)) return Optional.empty();
                if (recorded.isAfter(latestRecorded)) latestRecorded = recorded;
                Optional<Window> window;
                if (type == GlobalSession.Segment.CLOSED) {
                    if (!day.path("start").isNull() || !day.path("end").isNull()) return Optional.empty();
                    window = Optional.empty();
                } else {
                    if (type != GlobalSession.Segment.REGULAR && type != GlobalSession.Segment.SPECIAL) return Optional.empty();
                    window = Optional.of(new Window(time(day, "start"), time(day, "end")));
                    accepted.add(day);
                }
                sessions.add(new GlobalSession(id, venue, calendarVersion, NSE_ZONE, date, type, window));
                date = date.plusDays(1);
            }
            var actual = new ArrayList<JsonNode>();
            trading.forEach(actual::add);
            if (!actual.equals(accepted)) return Optional.empty();
            var scope = new ObservationIdentity.Scope(dataset.id(),
                    synthetic ? ObservationIdentity.Namespace.SYNTHETIC : ObservationIdentity.Namespace.LIVE);
            var revision = new Observation.RevisionRef(scope, versionedSourceKey("mbdc-calendar-subject-v1", segment.name(), name, endDate.toString()),
                    versionedSourceKey("mbdc-calendar-edition-v1", sessions.stream().map(GlobalSession::id).toArray(String[]::new)));
            var pointer = new EventEvidence.Pointer(revision, SourceCatalog.Category.PUBLICATION, Optional.empty());
            var result = new ContextModel.Calendar(name, new Window(startDate.atStartOfDay(NSE_ZONE).toInstant(),
                    date.atStartOfDay(NSE_ZONE).toInstant()), sessions, pointer);
            var clocks = local(arrival);
            clocks.put(Field.PROVIDER_UPDATE, stamp(latestRecorded, arrival));
            if (!synthetic) {
                clocks.put(Field.PROVIDER_OBSERVATION, stamp(latestRecorded, arrival));
                // Use the actual observation of verified, retained upstream evidence as its conservative durability witness.
                clocks.put(Field.PRODUCER_DURABLE, Stamp.exact(arrival.qualified(), arrival.origin(), "mbdc-calendar-read-witness"));
            }
            var contract = synthetic ? CONTRACT : "mbdc-verified-calendar-v1";
            var past = new Observation(new Observation.Claim(revision, Observation.Change.ORIGINAL, Optional.empty(), contract),
                    SourceCatalog.Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference(result.reference())),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                    Optional.of(new Observation.Provenance(dataset.route(), Optional.empty(), dataset.definitionVersion(), contract, Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            return Optional.of(new CalendarResult(result, past));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public static Market market(byte[] bytes, String topic, Binding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        if (arrival.origin()!=TemporalEvidence.Origin.SYNTHETIC) return withheld(State.INCOMPATIBLE);
        return market(bytes, topic, (MarketBinding)binding, arrival, mapper, previous);
    }

    private static Market market(byte[] bytes, String topic, MarketBinding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        try {
            var envelope = parse(bytes);
            var meta = envelope.path("metadata");
            var payload = envelope.path("payload");
            var published = time(meta, "timestamp");
            var type = string(meta, "eventType");
            if (integer(meta, "schemaVersion") != 1 || !uuid(meta, "canonicalInstrumentId").equals(binding.canonical())
                    || integer(meta, "instrumentToken") != binding.token() || integer(payload, "instrumentToken") != binding.token()
                    || published.isAfter(arrival.received()) || binding instanceof BrokerBinding broker
                        && !broker.sourceInstance().equals(string(meta, "sourceInstanceId"))) return withheld(State.INCOMPATIBLE);
            var event = uuid(meta, "eventId").toString();
            if ("TICK_NORMALIZED".equals(type) && "marketdata.ticks.normalized".equals(topic)) {
                if (!"EXCHANGE_WIRE".equals(string(payload, "timestampSource")) || payload.path("exchangeTimestamp").isNull()
                        || payload.path("exchangeTimestamp").isMissingNode()) return withheld(State.MISSING_SOURCE_CLOCK);
                var observed = time(payload, "exchangeTimestamp");
                var ingress = time(payload, "systemIngressTimestamp");
                if (observed.isAfter(ingress) || ingress.isAfter(published) || !binding.effective().contains(observed)) {
                    return withheld(State.INCOMPATIBLE);
                }
                return map(binding, arrival, mapper, event, new Edition(event, Observation.Change.ORIGINAL, Optional.empty()),
                        observed, Optional.empty(), ingress, published, decimal(payload, "lastPrice"), Optional.empty(), 0);
            }
            if ("CANDLE_CORRECTED".equals(type) && "marketdata.candles.corrected".equals(topic)) {
                var before = bar(payload.path("originalCandle"), binding);
                var after = bar(payload.path("correctedCandle"), binding);
                int sequence = Math.toIntExact(integer(payload, "correctionSequence"));
                var applied = time(payload, "appliedAt");
                if (sequence<1 || !before.bucket().equals(after.bucket()) || !before.frame().equals(after.frame())
                        || !time(payload, "bucketStartTime").equals(after.bucket().start()) || !string(payload, "timeFrame").equals(after.frame())
                        || applied.isBefore(after.generated()) || published.isBefore(applied)
                        || !binding.effective().contains(after.bucket().start())) return withheld(State.INCOMPATIBLE);
                var correction = uuid(payload, "correctionId").toString();
                if (previous.isEmpty()) return withheld(binding instanceof BrokerBinding ? State.MISSING_PREDECESSOR : State.INCOMPATIBLE);
                var prior = previous.orElseThrow();
                if (prior.bar().filter(before::equals).isEmpty() || sequence != prior.sequence() + 1) return withheld(State.INCOMPATIBLE);
                var predecessor = prior.decoded().orElseThrow().sample();
                if (!predecessor.dataset().equals(binding.dataset()) || !predecessor.instrument().equals(binding.canonical().toString())) {
                    return withheld(State.INCOMPATIBLE);
                }
                return map(binding, arrival, mapper, predecessor.sourceEvent(),
                        new Edition(correction, Observation.Change.CORRECTION, Optional.of(predecessor.edition().id())),
                        after.bucket().end(), Optional.of(applied), published, published, after.close(), Optional.of(after), sequence);
            }
            var candle = bar(payload, binding);
            var minutes = FRAMES.get(candle.frame());
            if (!type.equals("CANDLE_" + candle.frame()) || !topic.equals("marketdata.candles." + minutes + "m")
                    || published.isBefore(candle.generated()) || !binding.effective().contains(candle.bucket().start())) {
                return withheld(State.INCOMPATIBLE);
            }
            var bucketIdentity = versionedSourceKey("mbdc-candle-v1", binding.canonical().toString(), Long.toString(binding.token()),
                    candle.frame(), candle.bucket().start().toString(), candle.bucket().end().toString());
            var subject = UUID.nameUUIDFromBytes(bucketIdentity.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            return map(binding, arrival, mapper, subject, new Edition(event, Observation.Change.ORIGINAL, Optional.empty()),
                    candle.bucket().end(), Optional.empty(), candle.generated(), published, candle.close(), Optional.of(candle), 0);
        } catch (RuntimeException invalid) {
            return withheld(State.INCOMPATIBLE);
        }
    }

    private static Market map(MarketBinding binding, Arrival arrival, GlobalMarketOfflineMapper mapper, String event, Edition edition,
            Instant observed, Optional<Instant> revision, Instant ingress, Instant published, BigDecimal value, Optional<Bar> bar, int sequence) {
        var instrument = binding.instrument();
        var session = binding.session();
        var clocks = new GlobalMarketClocks(Optional.of(stamp(observed, arrival)), revision.map(at -> stamp(at, arrival)),
                Optional.of(stamp(ingress, arrival)), Optional.of(stamp(published, arrival)), stamp(arrival.received(), arrival),
                stamp(arrival.firstKnown(), arrival), stamp(arrival.qualified(), arrival));
        var use = arrival.qualified().isBefore(session.window().orElseThrow().until())
                ? GlobalMarketOfflineMapper.Use.CURRENT : GlobalMarketOfflineMapper.Use.OVERNIGHT;
        var category = bar.isPresent() ? GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE : GlobalMarketOfflineMapper.Category.QUOTE;
        var mapped = mapper.map(new GlobalMarketOfflineMapper.Sample(binding.dataset(), GlobalMarketOfflineMapper.SCHEMA,
                instrument.id(), instrument.basis(), instrument.unit(), instrument.currency(), category, use, event, edition, Optional.of(value),
                Observation.Coverage.OBSERVED, session.id(), session.sessionDate(), bar.map(Bar::bucket), Optional.empty(), clocks)).normalized();
        if (mapped.isEmpty()) return withheld(State.UNAVAILABLE);
        var fact = mapped.orElseThrow().observation();
        var joined = new EnumMap<>(fact.temporal().clocks());
        boolean synthetic = arrival.origin()==TemporalEvidence.Origin.SYNTHETIC;
        if (synthetic) joined.put(Field.CONSUMER_DURABLE, stamp(arrival.consumerDurable(), arrival));
        else joined.put(Field.PRODUCER_DURABLE, Stamp.exact(arrival.qualified(), arrival.origin(), "mbdc-authenticated-broker-read-witness"));
        joined.put(Field.SOURCE_PUBLICATION, stamp(published, arrival));
        var evidence = new Observation(fact.claim(), fact.category(), fact.role(), fact.value(),
                new TemporalEvidence(joined, fact.temporal().valid(), fact.temporal().effective()), fact.provenance(), fact.quality(), fact.coverage());
        return new Market(synthetic ? State.QUALIFIED_FIXTURE : State.QUALIFIED, mapped, Optional.of(evidence), bar, sequence);
    }

    public record Bar(GlobalMarketOfflineMapper.Candle bucket, String frame, Instant generated, BigDecimal open, BigDecimal high,
            BigDecimal low, BigDecimal close, long volume, Optional<Long> openInterest, long ticks) { }

    private static Bar bar(JsonNode node, MarketBinding binding) {
        var frame = string(node, "timeFrame");
        var bucket = new GlobalMarketOfflineMapper.Candle(time(node, "bucketStartTime"), time(node, "bucketEndTime"));
        var generated = time(node, "generatedAt");
        var open = decimal(node, "open");
        var low = decimal(node, "low");
        var high = decimal(node, "high");
        var close = decimal(node, "close");
        long volume = integer(node, "volume");
        long ticks = integer(node, "tickCount");
        var oi = node.path("openInterest");
        if (integer(node, "instrumentToken") != binding.token() || !node.path("isClosed").equals(tools.jackson.databind.node.BooleanNode.TRUE)
                || !node.path("isSynthetic").equals(tools.jackson.databind.node.BooleanNode.FALSE)
                || !Duration.between(bucket.start(), bucket.end()).equals(Duration.ofMinutes(FRAMES.get(frame)))
                || generated.isBefore(bucket.end()) || low.compareTo(open.min(close)) > 0 || high.compareTo(open.max(close)) < 0
                || volume < 0 || ticks < 1 || !oi.isNull() && (!oi.isIntegralNumber() || !oi.canConvertToLong() || oi.longValue() < 0)) {
            throw new IllegalArgumentException("Incompatible candle");
        }
        return new Bar(bucket, frame, generated, open, high, low, close, volume, oi.isNull() ? Optional.empty() : Optional.of(oi.longValue()), ticks);
    }

    private static JsonNode parse(byte[] bytes) {
        if (bytes.length < 1 || bytes.length > 65_536) throw new IllegalArgumentException("Input bound");
        return JSON.readTree(bytes);
    }

    private static String string(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.stringValue().isBlank() || value.stringValue().length() > 120) throw new IllegalArgumentException(field);
        return value.stringValue();
    }

    private static UUID uuid(JsonNode node, String field) { return UUID.fromString(string(node, field)); }
    private static Instant time(JsonNode node, String field) { return Instant.parse(string(node, field)); }

    private static long integer(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong()) throw new IllegalArgumentException(field);
        return value.longValue();
    }

    private static BigDecimal decimal(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isNumber()) throw new IllegalArgumentException(field);
        var decimal = value.decimalValue();
        if (decimal.signum() <= 0 || decimal.precision() > 30 || Math.abs((long) decimal.scale()) > 18) throw new IllegalArgumentException(field);
        return decimal.stripTrailingZeros();
    }

    private static Market withheld(State state) { return new Market(state, Optional.empty(), Optional.empty(), Optional.empty(), 0); }
    private static Stamp stamp(Instant at, Arrival arrival) { return Stamp.exact(at, arrival.origin(), arrival.reference()); }

    private static EnumMap<Field, Stamp> local(Arrival arrival) {
        var values = new EnumMap<Field, Stamp>(Field.class);
        values.put(Field.RECEIPT, stamp(arrival.received(), arrival));
        values.put(Field.FIRST_OBSERVED, stamp(arrival.received(), arrival));
        values.put(Field.FIRST_KNOWN, stamp(arrival.firstKnown(), arrival));
        values.put(Field.QUALIFICATION, stamp(arrival.qualified(), arrival));
        values.put(Field.AVAILABILITY, stamp(arrival.qualified(), arrival));
        values.put(Field.CONSUMER_DURABLE, stamp(arrival.consumerDurable(), arrival));
        return values;
    }
}

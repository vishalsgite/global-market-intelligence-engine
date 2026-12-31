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
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
            .enable(tools.jackson.databind.cfg.JsonNodeFeature.WRITE_PROPERTIES_SORTED)
            .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Map<String, Integer> FRAMES = Map.of("ONE_MINUTE", 1, "FIVE_MINUTE", 5, "FIFTEEN_MINUTE", 15);
    private MbdcInput() { }

    public enum Segment { NSE_EQUITY, NSE_FNO }
    /** QUALIFIED describes transport decoding only, never analytics, coverage or rights. */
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

    public record CaptureEpoch(UUID master, UUID generation) {
        public CaptureEpoch {
            Objects.requireNonNull(master);
            Objects.requireNonNull(generation);
        }
    }

    record ExclusionKey(UUID instrument, long token, Instant observed, Instant start, String instance, Optional<CaptureEpoch> epoch) {
        String exclusion() {
            return epoch.map(e -> exclusionReference(instance,e))
                    .orElseGet(() -> exclusionReference(instance));
        }
    }

    public static String exclusionReference(String instance, CaptureEpoch epoch) {
        return versionedSourceKey("mbdc-exclusion-v1",sourceInstance(instance,true),
                epoch.master().toString(),epoch.generation().toString());
    }

    public static String exclusionReference(String instance) {
        return versionedSourceKey("mbdc-exclusion-v1",sourceInstance(instance,instance.contains("/")));
    }

    private static final String KITE_LIVE = "/kite/accepted-live-v1";

    private static String sourceInstance(String source, boolean tick) {
        if (!tick) return SourceCatalog.identifier(source);
        if (source == null || source.length() > 120 || !source.endsWith(KITE_LIVE)) {
            throw new IllegalArgumentException("Expected an accepted-live Kite source");
        }
        return SourceCatalog.identifier(source.substring(0, source.length() - KITE_LIVE.length())) + KITE_LIVE;
    }

    /** Validates a canonical tick before its identity can be used for a metadata-only exclusion. */
    static Optional<ExclusionKey> exclusionKey(byte[] wire, Delivery delivery, Instant received) {
        if (!"KITE".equals(delivery.provider())) return Optional.empty();
        if (!"marketdata.ticks.normalized".equals(delivery.topic())) return candleKey(wire,delivery,received);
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
            String instance = null;
            var epoch = Optional.<CaptureEpoch>empty();
            if (delivery.lane() == DeliveryLane.AUTHENTICATED_BROKER) {
                instance = sourceInstance(string(metadata,"sourceInstanceId"),true);
                epoch = captureEpoch(payload,capture(payload));
            }
            if (instrument.toString().equals(delivery.key()) && integer(metadata, "schemaVersion") == 1
                    && "TICK_NORMALIZED".equals(string(metadata, "eventType")) && token > 0
                    && token == integer(payload, "instrumentToken") && "EXCHANGE_WIRE".equals(string(payload, "timestampSource"))
                    && !observed.isAfter(ingress) && !ingress.isAfter(published) && !published.isAfter(received)) {
                return Optional.of(new ExclusionKey(instrument,token,observed,observed,instance,epoch));
            }
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    // Delivery.key() in MBDC, independent of the publishing envelope. A legacy
    // observation without capture coordinates cannot prove cross-envelope equality.
    private static Optional<String> capture(JsonNode payload) {
        var wire = payload.path("wireObservation");
        if (wire.isMissingNode() || wire.isNull()) return Optional.empty();
        var fields = wire.path("fields");
        if (!"KITE_V3".equals(string(wire,"protocol")) || !fields.isObject()
                || !time(payload,"exchangeTimestamp").equals(wireInstant(fields,"exchangeSeconds"))
                || !Objects.equals(payload.path("lastTradedTimestamp").isNull() ? null : time(payload,"lastTradedTimestamp"),
                        wireInstant(fields,"lastTradeSeconds"))) {
            throw new IllegalArgumentException("Contradictory tick clock");
        }
        var delivery = wire.path("delivery");
        if (delivery.isMissingNode() || delivery.isNull()) return Optional.empty();
        var generation = uuid(delivery,"generation");
        long frame = integer(delivery,"frame");
        int packet = Math.toIntExact(integer(delivery,"packet"));
        int component = Math.toIntExact(integer(delivery,"component"));
        if (!"KITE".equals(string(delivery,"provider")) || frame <= 0 || packet < 0 || component < 0
                || integer(wire,"packetIndex") != packet) {
            throw new IllegalArgumentException("Contradictory capture coordinates");
        }
        return Optional.of("v1:KITE:"+generation+":"+frame+":"+packet+":"+component);
    }

    private static Optional<CaptureEpoch> captureEpoch(JsonNode payload, Optional<String> capture) {
        var wire=payload.path("wireObservation");
        if (wire.isMissingNode() || wire.isNull()) return Optional.empty();
        if (capture.isEmpty()) throw new IllegalArgumentException("Missing capture generation");
        return Optional.of(new CaptureEpoch(uuid(wire,"masterVersion"),uuid(wire.path("delivery"),"generation")));
    }

    private static Instant wireInstant(JsonNode fields, String key) {
        if (fields.path(key).isNull()) return null;
        long seconds = integer(fields,key);
        if (seconds < 0 || seconds > 0xffff_ffffL) throw new IllegalArgumentException("Invalid Kite wire epoch");
        return seconds == 0 ? null : Instant.ofEpochSecond(seconds);
    }

    private static Optional<ExclusionKey> candleKey(byte[] wire, Delivery delivery, Instant received) {
        try {
            var envelope = parse(wire);
            var metadata = envelope.path("metadata");
            var payload = envelope.path("payload");
            var instrument = uuid(metadata,"canonicalInstrumentId");
            var token = integer(metadata,"instrumentToken");
            var publication = time(metadata,"timestamp");
            var type = string(metadata,"eventType");
            var instance = sourceInstance(string(metadata,"sourceInstanceId"),false);
            var event = uuid(metadata,"eventId");
            if (!instrument.toString().equals(delivery.key()) || integer(metadata,"schemaVersion") != 1 || token < 1
                    || token != integer(payload,"instrumentToken") || publication.isAfter(received)) return Optional.empty();
            boolean correction = "CANDLE_CORRECTED".equals(type) && "marketdata.candles.corrected".equals(delivery.topic());
            var after = bar(correction ? payload.path("correctedCandle") : payload,token);
            if (correction) {
                var before = bar(payload.path("originalCandle"),token);
                if (!event.equals(uuid(payload,"correctionId")) || !validCorrection(payload,before,after,publication)) {
                    return Optional.empty();
                }
            } else if (!type.equals("CANDLE_"+after.frame()) || publication.isBefore(after.generated())
                    || !delivery.topic().equals("marketdata.candles."+FRAMES.get(after.frame())+"m")) return Optional.empty();
            return Optional.of(new ExclusionKey(instrument,token,after.bucket().end(),after.bucket().start(),instance,Optional.empty()));
        } catch (RuntimeException incompatible) {
            return Optional.empty();
        }
    }

    private static boolean validCorrection(JsonNode payload, Bar before, Bar after, Instant published) {
        var applied = time(payload,"appliedAt");
        return Math.toIntExact(integer(payload,"correctionSequence")) > 0 && before.bucket().equals(after.bucket())
                && before.frame().equals(after.frame()) && time(payload,"bucketStartTime").equals(after.bucket().start())
                && string(payload,"timeFrame").equals(after.frame()) && !applied.isBefore(before.generated())
                && !applied.isBefore(after.generated()) && !published.isBefore(applied);
    }

    public record CalendarResult(ContextModel.Calendar calendar, Observation proof, Segment segment,
                                 Map<LocalDate,Instant> expiringIndexEnds) {
        public CalendarResult {
            expiringIndexEnds = Map.copyOf(expiringIndexEnds);
        }

        /** A segment close is not an expiry cutoff. Expiry must come from the authorized contract edition. */
        public Optional<GlobalSession> indexFutureSession(LocalDate tradingDate, LocalDate expiry) {
            if (segment != Segment.NSE_FNO || tradingDate.isAfter(expiry)) return Optional.empty();
            return calendar.sessions().stream().filter(s -> tradingDate.equals(s.sessionDate()) && s.window().isPresent())
                    .findFirst().flatMap(session -> {
                        if (tradingDate.isBefore(expiry)) return Optional.of(session);
                        return Optional.ofNullable(expiringIndexEnds.get(tradingDate)).map(end -> new GlobalSession(
                                session.id(), session.venue(), session.calendarVersion(), session.zone(), tradingDate,
                                session.segment(), Optional.of(new Window(session.window().orElseThrow().from(), end))));
                    });
        }
    }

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
                                ContextModel.MarketOrigin origin, Set<CaptureEpoch> captures, boolean legacyTicks) implements MarketBinding {
        public BrokerBinding(UUID canonical, long token, Segment segment, GlobalSession session,
                             GlobalMarketOfflineMapper.Instrument instrument, SourceCatalog.DatasetId dataset,
                             Window effective, String provider, String sourceInstance, DomesticAuthority.Underlying underlying,
                             ContextModel.MarketOrigin origin) {
            this(canonical,token,segment,session,instrument,dataset,effective,provider,sourceInstance,underlying,origin,Set.of(),false);
        }

        public BrokerBinding {
            Objects.requireNonNull(effective);
            captures = Set.copyOf(captures);
            provider = SourceCatalog.identifier(provider);
            if (!"KITE".equals(provider)) throw new IllegalArgumentException("Unsupported MBDC provider");
            sourceInstance = MbdcInput.sourceInstance(sourceInstance, sourceInstance != null && sourceInstance.contains("/"));
            if (captures.size()>64 || !sourceInstance.endsWith(KITE_LIVE) && (!captures.isEmpty() || legacyTicks)
                    || dataset.provider().family()!=SourceCatalog.Family.MBDC || token<1 || !canonical.toString().equals(instrument.id())
                    || !instrument.venue().equals(session.venue()) || !instrument.calendarVersion().equals(session.calendarVersion())
                    || !NSE_ZONE.equals(session.zone()) || session.window().isEmpty()
                    || session.segment()!=GlobalSession.Segment.REGULAR && session.segment()!=GlobalSession.Segment.SPECIAL
                    || underlying==null || !DomesticAuthority.matches(underlying,origin,instrument)
                    // v1 carries neither a contract expiry witness nor a join to the verified V46 calendar.
                    // Never authorize a derivative using the segment close alone.
                    || origin == ContextModel.MarketOrigin.S1_NIFTY_FUTURES || segment != Segment.NSE_EQUITY) {
                throw new IllegalArgumentException("Incompatible authenticated MBDC binding");
            }
        }

        public String reference() {
            var window = session.window().orElseThrow();
            return versionedSourceKey("mbdc-binding-v1",provider,sourceInstance,dataset.provider().name(),dataset.name(),
                    canonical.toString(),Long.toString(token),segment.name(),underlying.name(),origin.name(),
                    instrument.identityEvidence(),instrument.venue(),instrument.basis().name(),instrument.unit().name(),
                    instrument.currency().map(java.util.Currency::getCurrencyCode).orElse(""),session.calendarVersion(),
                    session.id(),session.zone().getId(),session.sessionDate().toString(),session.segment().name(),
                    window.from().toString(),window.until().toString(),effective.from().toString(),effective.until().toString(),
                    Boolean.toString(legacyTicks),captures.stream().map(e -> e.master()+":"+e.generation()).sorted().toList().toString());
        }

        boolean covers(ExclusionKey key) {
            if (!canonical.equals(key.instrument()) || token!=key.token() || !sourceInstance.equals(key.instance())) return false;
            if (key.start().equals(key.observed()) && !key.epoch().map(captures::contains).orElse(legacyTicks)) return false;
            var window=session.window().orElseThrow();
            return effective.contains(key.start()) && window.contains(key.start())
                    && !key.observed().isAfter(effective.until()) && !key.observed().isAfter(window.until());
        }
    }

    public static Market acceptedBroker(byte[] bytes, Delivery delivery, BrokerBinding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        return acceptedBroker(bytes,delivery,binding,arrival,mapper,previous,Optional.empty());
    }

    record History(java.time.Clock clock,
                   java.util.function.Function<ObservationIdentity.Id,List<OperationalEvidenceJournal.Entry>> lookup) {
        Arrival qualified(Arrival receipt) {
            var now = clock.instant();
            return new Arrival(receipt.reference(),receipt.received(),receipt.firstKnown(),now,now,receipt.origin());
        }
    }

    static Market acceptedBroker(byte[] bytes, Delivery delivery, BrokerBinding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous, Optional<History> history) {
        if (arrival.origin()!=TemporalEvidence.Origin.CONTEMPORANEOUS || delivery.lane()!=DeliveryLane.AUTHENTICATED_BROKER
                || !binding.provider().equals(delivery.provider()) || !binding.canonical().toString().equals(delivery.key())
                || delivery.partition()<0 || delivery.offset()<0) return withheld(State.INCOMPATIBLE);
        return market(bytes, delivery.topic(), binding, arrival, mapper, previous, history);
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
            var expiration = new java.util.TreeMap<LocalDate,Instant>();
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
                var cutoff = day.path("expiringIndexContractsEnd");
                if (!cutoff.isMissingNode() && !cutoff.isNull()) {
                    if (segment != Segment.NSE_FNO || window.isEmpty()) return Optional.empty();
                    var end = time(day,"expiringIndexContractsEnd");
                    var tradingWindow = window.orElseThrow();
                    if (!end.isAfter(tradingWindow.from()) || end.isAfter(tradingWindow.until())) return Optional.empty();
                    expiration.put(date,end);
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
            // A changed cutoff under the same source IDs must conflict, never deduplicate silently.
            var reference = expiration.isEmpty() ? result.reference()
                    : versionedSourceKey("mbdc-calendar-expiry-v1",result.reference(),expiration.toString());
            var past = new Observation(new Observation.Claim(revision, Observation.Change.ORIGINAL, Optional.empty(), contract),
                    SourceCatalog.Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference(reference)),
                    new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                    Optional.of(new Observation.Provenance(dataset.route(), Optional.empty(), dataset.definitionVersion(), contract, Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
            return Optional.of(new CalendarResult(result, past, segment, expiration));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public static Market market(byte[] bytes, String topic, Binding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous) {
        if (arrival.origin()!=TemporalEvidence.Origin.SYNTHETIC) return withheld(State.INCOMPATIBLE);
        return market(bytes, topic, (MarketBinding)binding, arrival, mapper, previous, Optional.empty());
    }

    private static Market market(byte[] bytes, String topic, MarketBinding binding, Arrival arrival,
            GlobalMarketOfflineMapper mapper, Optional<Market> previous, Optional<History> history) {
        try {
            var envelope = parse(bytes);
            var meta = envelope.path("metadata");
            var payload = envelope.path("payload");
            var published = time(meta, "timestamp");
            var type = string(meta, "eventType");
            if (integer(meta, "schemaVersion") != 1 || !uuid(meta, "canonicalInstrumentId").equals(binding.canonical())
                    || integer(meta, "instrumentToken") != binding.token() || integer(payload, "instrumentToken") != binding.token()
                    || published.isAfter(arrival.received()) || binding instanceof BrokerBinding broker
                        && !broker.sourceInstance().equals(sourceInstance(string(meta, "sourceInstanceId"),
                                "TICK_NORMALIZED".equals(type)))) return withheld(State.INCOMPATIBLE);
            var event = uuid(meta, "eventId").toString();
            if ("TICK_NORMALIZED".equals(type) && "marketdata.ticks.normalized".equals(topic)) {
                if (!"EXCHANGE_WIRE".equals(string(payload, "timestampSource")) || payload.path("exchangeTimestamp").isNull()
                        || payload.path("exchangeTimestamp").isMissingNode()) return withheld(State.MISSING_SOURCE_CLOCK);
                var observed = time(payload, "exchangeTimestamp");
                var ingress = time(payload, "systemIngressTimestamp");
                if (observed.isAfter(ingress) || ingress.isAfter(published) || !binding.effective().contains(observed)) {
                    return withheld(State.INCOMPATIBLE);
                }
                var capture = binding instanceof BrokerBinding ? capture(payload) : Optional.<String>empty();
                if (binding instanceof BrokerBinding broker && !captureEpoch(payload,capture)
                        .map(broker.captures()::contains).orElse(broker.legacyTicks())) return withheld(State.INCOMPATIBLE);
                var subject = capture.map(key -> UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.US_ASCII)).toString()).orElse(event);
                return map(binding, history.map(h -> h.qualified(arrival)).orElse(arrival), mapper, subject,
                        new Edition(capture.orElse(event), Observation.Change.ORIGINAL, Optional.empty()),
                        observed, Optional.empty(), ingress, published, decimal(payload, "lastPrice"), Optional.empty(), 0,
                        capture.map(key -> tickWitness(payload)));
            }
            if ("CANDLE_CORRECTED".equals(type) && "marketdata.candles.corrected".equals(topic)) {
                var before = bar(payload.path("originalCandle"), binding.token());
                var after = bar(payload.path("correctedCandle"), binding.token());
                int sequence = Math.toIntExact(integer(payload, "correctionSequence"));
                var correction = uuid(payload, "correctionId").toString();
                if (!validCorrection(payload,before,after,published) || !coversBar(binding,after)
                        || binding instanceof BrokerBinding && !correction.equals(event)) return withheld(State.INCOMPATIBLE);
                var subject = candleEvent(binding,after);
                String parent;
                if (history.isPresent()) {
                    var nativeKey = new GlobalMarketOfflineMapper.NativeBinding(binding.instrument(),binding.session(),
                            GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE,subject,Optional.of(before.bucket()));
                    var scope = new ObservationIdentity.Scope(binding.dataset(), ObservationIdentity.Namespace.LIVE);
                    var entries = history.get().lookup().apply(scope.id(ObservationIdentity.Kind.LOGICAL_OBSERVATION,nativeKey.subject()));
                    if (sequence > entries.size() || entries.stream().anyMatch(e -> e.observation().isEmpty())) {
                        return withheld(State.MISSING_PREDECESSOR);
                    }
                    // Equal or regressing database stamps cannot order editions. Walk the one
                    // bounded chain from its native root, consuming each retained link exactly once.
                    var successors = new java.util.HashMap<Optional<Observation.RevisionRef>,Observation>();
                    for (var row : entries) {
                        var fact = row.observation().orElseThrow();
                        if (!nativeKey.matches(fact) || successors.put(fact.claim().predecessor(),fact)!=null) {
                            return withheld(State.INCOMPATIBLE);
                        }
                    }
                    Optional<Observation.RevisionRef> link = Optional.empty();
                    var chain = new ArrayList<Observation>(entries.size());
                    for (int i=0;i<entries.size();i++) {
                        var next = successors.remove(link);
                        if (next==null || !next.claim().reason().startsWith("mbdc-bar-v1:"+i+":")) {
                            return withheld(State.MISSING_PREDECESSOR);
                        }
                        chain.add(next);
                        link = Optional.of(next.claim().revision());
                    }
                    var prior = chain.get(sequence-1);
                    if (!prior.claim().reason().equals(before.witness(sequence-1))
                            || chain.size() > sequence && !chain.get(sequence).claim().revision().sourceEdition().equals(correction)) {
                        return withheld(State.INCOMPATIBLE);
                    }
                    parent = prior.claim().revision().sourceEdition();
                } else {
                    if (previous.isEmpty()) return withheld(binding instanceof BrokerBinding ? State.MISSING_PREDECESSOR : State.INCOMPATIBLE);
                    var prior = previous.orElseThrow();
                    if (prior.bar().filter(before::equals).isEmpty() || sequence != prior.sequence()+1) return withheld(State.INCOMPATIBLE);
                    var predecessor = prior.decoded().orElseThrow().sample();
                    if (!predecessor.dataset().equals(binding.dataset()) || !predecessor.instrument().equals(binding.canonical().toString())
                            || !subject.equals(predecessor.sourceEvent()) || !binding.session().equals(prior.decoded().orElseThrow().session())) {
                        return withheld(State.INCOMPATIBLE);
                    }
                    parent = predecessor.edition().id();
                }
                return map(binding, history.map(h -> h.qualified(arrival)).orElse(arrival), mapper, subject,
                        new Edition(correction, Observation.Change.CORRECTION, Optional.of(parent)),
                        after.bucket().end(), Optional.of(time(payload,"appliedAt")), published, published, after.close(), Optional.of(after), sequence, Optional.empty());
            }
            var candle = bar(payload, binding.token());
            var minutes = FRAMES.get(candle.frame());
            if (!type.equals("CANDLE_" + candle.frame()) || !topic.equals("marketdata.candles." + minutes + "m")
                    || published.isBefore(candle.generated()) || !coversBar(binding,candle)) {
                return withheld(State.INCOMPATIBLE);
            }
            var subject = candleEvent(binding,candle);
            return map(binding, history.map(h -> h.qualified(arrival)).orElse(arrival), mapper, subject, new Edition(event, Observation.Change.ORIGINAL, Optional.empty()),
                    candle.bucket().end(), Optional.empty(), candle.generated(), published, candle.close(), Optional.of(candle), 0, Optional.empty());
        } catch (com.zerored.gmie.storage.OperationalRepository.Unavailable unavailable) {
            throw unavailable;
        } catch (RuntimeException invalid) {
            return withheld(State.INCOMPATIBLE);
        }
    }

    private static boolean coversBar(MarketBinding binding, Bar bar) {
        var bucket=bar.bucket();
        var session=binding.session().window().orElseThrow();
        var elapsed=Duration.between(session.from(),bucket.start());
        return binding.effective().contains(bucket.start()) && !bucket.end().isAfter(binding.effective().until())
                && session.contains(bucket.start()) && !bucket.end().isAfter(session.until())
                && elapsed.getNano()==0 && elapsed.getSeconds()%(60L*FRAMES.get(bar.frame()))==0;
    }

    private static String candleEvent(MarketBinding binding, Bar candle) {
        var identity = versionedSourceKey("mbdc-candle-v1", binding.canonical().toString(), Long.toString(binding.token()),
                candle.frame(), candle.bucket().start().toString(), candle.bucket().end().toString());
        return UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static Market map(MarketBinding binding, Arrival arrival, GlobalMarketOfflineMapper mapper, String event, Edition edition,
            Instant observed, Optional<Instant> revision, Instant ingress, Instant published, BigDecimal value, Optional<Bar> bar, int sequence, Optional<String> captureProof) {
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
        if (mapped.filter(m -> m.session().equals(session) && m.instrument().equals(instrument)).isEmpty()) {
            return withheld(State.UNAVAILABLE);
        }
        var fact = mapped.orElseThrow().observation();
        var joined = new EnumMap<>(fact.temporal().clocks());
        boolean synthetic = arrival.origin()==TemporalEvidence.Origin.SYNTHETIC;
        if (synthetic) joined.put(Field.CONSUMER_DURABLE, stamp(arrival.consumerDurable(), arrival));
        else if (binding instanceof BrokerBinding broker) {
            // Retained with the first delivery, outside the economic assertion and its retry comparison.
            joined.put(Field.PRODUCER_DURABLE, Stamp.exact(arrival.qualified(), arrival.origin(), broker.reference()));
        } else return withheld(State.INCOMPATIBLE);
        joined.put(Field.SOURCE_PUBLICATION, stamp(published, arrival));
        var claim = fact.claim();
        if (!synthetic && (bar.isPresent() || captureProof.isPresent())) {
            var witness = captureProof.orElseGet(() -> bar.orElseThrow().witness(sequence));
            claim = new Observation.Claim(claim.revision(),claim.change(),claim.predecessor(),witness);
        }
        var evidence = new Observation(claim, fact.category(), fact.role(), fact.value(),
                new TemporalEvidence(joined, fact.temporal().valid(), fact.temporal().effective()), fact.provenance(), fact.quality(), fact.coverage());
        var normalized = mapped.map(valueAtSource -> new Normalized(valueAtSource.sample(),instrument,session,evidence));
        return new Market(synthetic ? State.QUALIFIED_FIXTURE : State.QUALIFIED, normalized, Optional.of(evidence), bar, sequence);
    }

    public record Bar(GlobalMarketOfflineMapper.Candle bucket, String frame, Instant generated, BigDecimal open, BigDecimal high,
            BigDecimal low, BigDecimal close, long volume, Optional<Long> openInterest, long ticks) {
        // Normalized assertion under the stream fingerprint grant. No broker bytes or delivery clocks.
        String witness(int sequence) {
            var canonical = String.join("|",frame,bucket.start().toString(),bucket.end().toString(),generated.toString(),
                    open.toPlainString(),high.toPlainString(),low.toPlainString(),close.toPlainString(),Long.toString(volume),
                    openInterest.map(Object::toString).orElse("absent"),Long.toString(ticks));
            return "mbdc-bar-v1:" + sequence + ":" + fingerprint(canonical.getBytes(StandardCharsets.US_ASCII));
        }
    }

    // Only S1 BigDecimal fields have scale-independent identity. Keep every integer,
    // capture coordinate, null, clock and unknown property in the sorted payload.
    private static String tickWitness(JsonNode payload) {
        var copy = payload.deepCopy();
        canonicalPrice(copy, "lastPrice");
        canonicalPrice(copy, "averagePrice");
        var fields = copy.path("wireObservation").path("fields");
        for (var field : List.of("dayOpen", "dayHigh", "dayLow", "close")) canonicalPrice(fields, field);
        for (var side : List.of("bids", "asks")) {
            for (var level : copy.path("marketDepth").path(side)) canonicalPrice(level, "price");
        }
        return "mbdc-tick-v2:" + fingerprint(JSON.writeValueAsBytes(copy));
    }

    private static void canonicalPrice(JsonNode parent, String field) {
        if (!(parent instanceof tools.jackson.databind.node.ObjectNode node) || !node.path(field).isNumber()) return;
        var price = node.path(field).decimalValue();
        if (price.precision() > 30 || Math.abs((long)price.scale()) > 18) throw new IllegalArgumentException(field);
        node.put(field, new BigDecimal(price.stripTrailingZeros().toPlainString()));
    }

    private static String fingerprint(byte[] normalized) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256").digest(normalized);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static Bar bar(JsonNode node, long token) {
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
        if (integer(node, "instrumentToken") != token || !node.path("isClosed").equals(tools.jackson.databind.node.BooleanNode.TRUE)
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

    private static UUID uuid(JsonNode node, String field) {
        var text = string(node,field);
        var id = UUID.fromString(text);
        if (!id.toString().equals(text)) throw new IllegalArgumentException(field);
        return id;
    }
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

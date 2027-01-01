package com.zerored.gmie.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Invented records serialized by the pinned upstream JacksonConfig and Spring Kafka JsonSerializer. */
class MbdcWireTest {
    @Test void incompleteMetadataCannotProveOrReplaceThePin() {
        var approved=Set.of("fixture:9092");
        var broker=new org.apache.kafka.common.Node(1,"fixture",9092);
        var foreign=new org.apache.kafka.common.Node(2,"fixture",9093);
        assertThrows(org.apache.kafka.common.errors.BrokerNotAvailableException.class,
                () -> MbdcBrokerInput.pinnedNodes(java.util.List.of(),approved));
        assertTrue(MbdcBrokerInput.pinnedNodes(java.util.List.of(broker),approved));
        assertFalse(MbdcBrokerInput.pinnedNodes(java.util.List.of(broker,foreign),approved));
        assertEquals(MbdcBrokerInput.Status.UNAVAILABLE,MbdcBrokerInput.metadataFailure(
                new org.apache.kafka.common.errors.UnknownTopicOrPartitionException()));
        assertEquals(MbdcBrokerInput.Status.UNAUTHORIZED,MbdcBrokerInput.metadataFailure(
                new org.apache.kafka.common.errors.TopicAuthorizationException(Set.of("fixture"))));
    }

    private static final String BASE = "invented-node";
    private static final String LIVE = BASE + "/kite/accepted-live-v1";
    private static final String TICKS = "marketdata.ticks.normalized";
    private static final String BARS = "marketdata.candles.5m";
    private static final String CHANGES = "marketdata.candles.corrected";
    private static final Instant START = Instant.parse("2026-01-07T04:00:00Z");
    private static final Instant NOW = START.plusSeconds(600);
    private static final UUID ID = new UUID(123,99);
    private final GlobalSession session = new GlobalSession("session","invented","cal", ZoneId.of("Asia/Kolkata"),
            LocalDate.of(2026,1,7), GlobalSession.Segment.REGULAR, Optional.of(new TemporalEvidence.Window(START,START.plusSeconds(900))));
    private final SourceCatalog.Dataset dataset = new SourceCatalog.Dataset(new SourceCatalog.DatasetId(
            new SourceCatalog.ProviderId(SourceCatalog.Family.MBDC,"MBDC"),"test-v2"), SourceCatalog.Route.STREAM,
            Set.of(SourceCatalog.Capability.STREAM), Set.of(SourceCatalog.Category.MARKET),
            SourceCatalog.Qualification.CONDITIONAL, GlobalMarketOfflineMapper.SCHEMA,"invented");
    private final GlobalMarketOfflineMapper.Instrument instrument = new GlobalMarketOfflineMapper.Instrument(ID.toString(),
            session.venue(),session.calendarVersion(),GlobalMarketOfflineMapper.Basis.CASH_INDEX,
            Observation.Unit.INDEX_POINTS,Optional.empty(),"invented");
    private final GlobalMarketOfflineMapper mapper = GlobalMarketOfflineMapper.mbdc(dataset,Map.of(ID.toString(),instrument),
            Map.of(session.id(),session));

    private MbdcInput.BrokerBinding binding(String instance) {
        return new MbdcInput.BrokerBinding(ID,234,MbdcInput.Segment.NSE_EQUITY,session,instrument,dataset.id(),
                session.window().orElseThrow(),"KITE",instance,DomesticAuthority.Underlying.NIFTY_50,ContextModel.MarketOrigin.S1_NIFTY_SPOT,
                LIVE.equals(instance) ? Set.of(new MbdcInput.CaptureEpoch(new UUID(123,765),new UUID(123,901))) : Set.of(),
                LIVE.equals(instance));
    }

    private static byte[] wire(String name) throws Exception {
        try (var in = MbdcWireTest.class.getResourceAsStream("/mbdc/" + name + ".json")) {
            return in.readAllBytes();
        }
    }

    @Test void wholeBucketNeedsOneDefinitionAndCannotBecomeAnAnalyticalView() throws Exception {
        var bytes=wire("bar");
        var arrival=new MbdcInput.Arrival("receipt",NOW,NOW,NOW,NOW,TemporalEvidence.Origin.CONTEMPORANEOUS);
        var shortened=new MbdcInput.BrokerBinding(ID,234,MbdcInput.Segment.NSE_EQUITY,session,instrument,dataset.id(),
                new TemporalEvidence.Window(START,START.plusSeconds(300).minusNanos(1)),"KITE",BASE,
                DomesticAuthority.Underlying.NIFTY_50,ContextModel.MarketOrigin.S1_NIFTY_SPOT);
        var stale=new GlobalMarketOfflineMapper.Instrument(ID.toString(),session.venue(),session.calendarVersion(),
                instrument.basis(),instrument.unit(),instrument.currency(),"other-master");
        var wrong=GlobalMarketOfflineMapper.mbdc(dataset,Map.of(ID.toString(),stale),Map.of(session.id(),session));
        var original=read(bytes,BARS,BASE,null);
        var change=read(wire("change1"),CHANGES,BASE,original);
        assertAll(
                () -> assertTrue(MbdcInput.acceptedBroker(bytes,delivery(BARS),shortened,arrival,mapper,Optional.empty()).fact().isEmpty()),
                () -> assertTrue(MbdcInput.acceptedBroker(bytes,delivery(BARS),binding(BASE),arrival,wrong,Optional.empty()).fact().isEmpty()),
                () -> assertThrows(IllegalArgumentException.class,() -> com.zerored.gmie.evidence.MarketContext.view(
                        original.fact().orElseThrow(),Observation.Role.OVERNIGHT)),
                () -> assertThrows(IllegalArgumentException.class,() -> com.zerored.gmie.evidence.MarketContext.view(
                        change.fact().orElseThrow(),Observation.Role.HISTORICAL_RESEARCH)));
    }

    private static MbdcInput.Delivery delivery(String topic) {
        return new MbdcInput.Delivery(MbdcInput.DeliveryLane.AUTHENTICATED_BROKER,"KITE",topic,ID.toString(),0,0);
    }

    private MbdcInput.Market read(byte[] bytes, String topic, String instance, MbdcInput.Market previous) {
        return MbdcInput.acceptedBroker(bytes,delivery(topic),binding(instance),
                new MbdcInput.Arrival("receipt",NOW,NOW,NOW,NOW,TemporalEvidence.Origin.CONTEMPORANEOUS),mapper,Optional.ofNullable(previous));
    }

    @Test void captureCoordinatesSurviveEnvelopeChangesAndBindThePayload() throws Exception {
        var bytes = wire("identified");
        var original = read(bytes,TICKS,LIVE,null).fact().orElseThrow().claim();
        var json = new String(bytes,StandardCharsets.UTF_8);
        var replayedPacket = json.replace("000000000009","000000000010").getBytes(StandardCharsets.UTF_8);
        var repeated = read(replayedPacket,TICKS,LIVE,null).fact().orElseThrow().claim();
        assertEquals(original.revision(),repeated.revision());
        assertEquals("v1:KITE:00000000-0000-007b-0000-000000000385:12:3:0",original.revision().sourceEdition());
        var changed = read(json.replace("-22","22").getBytes(StandardCharsets.UTF_8),TICKS,LIVE,null).fact().orElseThrow();
        assertEquals(original.revision(),changed.claim().revision());
        assertNotEquals(original.reason(),changed.claim().reason());
        var other = read(json.replace("\"frame\":12","\"frame\":13").getBytes(StandardCharsets.UTF_8),TICKS,LIVE,null);
        assertNotEquals(original.revision(),other.fact().orElseThrow().claim().revision());
        for (var invalid : new String[]{json.replace("\"packet\":3","\"packet\":4"),json.replace("1767758411","1767758410"),
                json.replace("\"KITE\"","\"DHAN\""),json.replace("\"frame\":12","\"frame\":0")}) {
            var malformed = invalid.getBytes(StandardCharsets.UTF_8);
            assertEquals(MbdcInput.State.INCOMPATIBLE,read(malformed,TICKS,LIVE,null).state());
            assertTrue(MbdcInput.exclusionKey(malformed,delivery(TICKS),NOW).isEmpty());
        }
    }

    @Test void segmentAloneCannotAuthorizeAnIndexFuture() {
        var future = new GlobalMarketOfflineMapper.Instrument(ID.toString(),session.venue(),session.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.FUTURES_CONTRACT,Observation.Unit.INDEX_POINTS,
                Optional.of(java.util.Currency.getInstance("INR")),"invented");
        assertThrows(IllegalArgumentException.class, () -> new MbdcInput.BrokerBinding(ID,234,MbdcInput.Segment.NSE_FNO,
                session,future,dataset.id(),session.window().orElseThrow(),"KITE",LIVE,
                DomesticAuthority.Underlying.NIFTY_50,ContextModel.MarketOrigin.S1_NIFTY_FUTURES));
    }

    @Test void captureMustMatchBothMasterAndGeneration() throws Exception {
        var body = new String(wire("identified"),StandardCharsets.UTF_8);
        for (var foreign : Set.of(body.replace("0000000002fd","0000000002fe"),body.replace("000000000385","000000000386"))) {
            var bytes=foreign.getBytes(StandardCharsets.UTF_8);
            assertTrue(read(bytes,TICKS,LIVE,null).fact().isEmpty());
            assertNotEquals(MbdcInput.exclusionReference(LIVE),MbdcInput.exclusionKey(bytes,delivery(TICKS),NOW).orElseThrow().exclusion());
        }
    }

    @Test void acceptedLivePreservesDecimalAndExactInstance() throws Exception {
        var live = read(wire("live"),TICKS,LIVE,null);
        assertEquals(MbdcInput.State.QUALIFIED,live.state());
        assertEquals(new BigDecimal("123.123456789012345"),live.decoded().orElseThrow().sample().value().orElseThrow());
        assertEquals(MbdcInput.State.INCOMPATIBLE,read(wire("live"),TICKS,"other"+LIVE,null).state());
        assertEquals(MbdcInput.State.INCOMPATIBLE,read(wire("replay"),TICKS,LIVE,null).state());
    }

    @Test void bareReplayCannotMasqueradeAsLive() throws Exception {
        assertEquals(MbdcInput.State.INCOMPATIBLE,read(wire("replay"),TICKS,BASE,null).state());
    }

    @Test void malformedAndForeignSuffixesFailClosed() {
        for (var bad : new String[]{"",BASE+"/dhan/accepted-live-v1",LIVE+"/extra",LIVE+LIVE,"/kite/accepted-live-v1"}) {
            assertThrows(IllegalArgumentException.class,()->binding(bad));
        }
        assertThrows(IllegalArgumentException.class,()->SourceCatalog.identifier(LIVE));
    }

    @Test void scopeHeaderMustBeUniqueAndKnown() {
        var record = new org.apache.kafka.clients.consumer.ConsumerRecord<>(BARS,0,0L,ID.toString(),new byte[0]);
        assertFalse(MbdcBrokerInput.compatibleHeaders(record));
        record.headers().add("mbdc-candle-scope","UNVERIFIED_V1".getBytes(StandardCharsets.US_ASCII));
        assertTrue(MbdcBrokerInput.compatibleHeaders(record));
        record.headers().add("mbdc-candle-scope","VERIFIED".getBytes(StandardCharsets.US_ASCII));
        assertFalse(MbdcBrokerInput.compatibleHeaders(record));
        record.headers().remove("mbdc-candle-scope").add("mbdc-candle-scope",null);
        assertFalse(MbdcBrokerInput.compatibleHeaders(record));
        for (var topic : java.util.List.of(BARS,CHANGES)) {
            var packet=new org.apache.kafka.clients.consumer.ConsumerRecord<>(topic,0,0L,ID.toString(),new byte[0]);
            for (var forged : Set.of("VERIFIED_V1","UNVERIFIED_V2","LOCAL_INVENTORY_V1")) {
                packet.headers().remove("mbdc-candle-scope").add("mbdc-candle-scope",forged.getBytes(StandardCharsets.US_ASCII));
                assertFalse(MbdcBrokerInput.compatibleHeaders(packet));
            }
            var marker="UNVERIFIED_V1".getBytes(StandardCharsets.US_ASCII);
            packet.headers().remove("mbdc-candle-scope").add("mbdc-candle-scope",marker).add("mbdc-candle-scope",marker);
            assertFalse(MbdcBrokerInput.compatibleHeaders(packet));
        }
    }

    @Test void badCandleIsNotAnExclusionAndShiftedWindowIsNotAScheduledBar() throws Exception {
        var body=new String(wire("bar"),StandardCharsets.UTF_8);
        for (var bad : java.util.List.of(body.replace("\"isClosed\":true","\"isClosed\":false"),
                body.replace("\"isSynthetic\":false","\"isSynthetic\":true"),body.replace("04:05:00Z","04:04:59Z"),
                body.replace("04:05:00Z","04:35:00Z"),body.replace("\"schemaVersion\":1","\"schemaVersion\":2"),
                body.replace("\"instrumentToken\":234","\"instrumentToken\":null"))) {
            assertNotEquals(body,bad);
            var bytes=bad.getBytes(StandardCharsets.UTF_8);
            assertTrue(read(bytes,BARS,BASE,null).fact().isEmpty());
            assertTrue(MbdcInput.exclusionKey(bytes,delivery(BARS),NOW).isEmpty());
        }
        var shifted=body.replace("04:00:00Z","04:00:01Z").replace("04:05:00Z","04:05:01Z");
        assertTrue(read(shifted.getBytes(StandardCharsets.UTF_8),BARS,BASE,null).fact().isEmpty());
        for (var role:Observation.Role.values()) {
            var fact=read(wire("bar"),BARS,BASE,null).fact().orElseThrow();
            assertThrows(IllegalArgumentException.class,() -> com.zerored.gmie.evidence.MarketContext.view(fact,role));
        }
    }

    @Test void eligibleExclusionIdentityIncludesBothCandleKinds() throws Exception {
        assertTrue(MbdcInput.exclusionKey(wire("bar"),delivery(BARS),NOW).isPresent());
        assertTrue(MbdcInput.exclusionKey(wire("change1"),delivery(CHANGES),NOW).isPresent());
        assertTrue(MbdcInput.exclusionKey(wire("change1"),delivery(BARS),NOW).isEmpty());
    }

    @Test void correctionsRequireTheExactSequenceAndBar() throws Exception {
        var bar = read(wire("bar"),BARS,BASE,null);
        var first = read(wire("change1"),CHANGES,BASE,bar);
        var second = read(wire("change2"),CHANGES,BASE,first);
        assertEquals(MbdcInput.State.QUALIFIED,second.state());
        assertEquals(first.fact().orElseThrow().claim().revision(),second.fact().orElseThrow().claim().predecessor().orElseThrow());
        assertEquals(MbdcInput.State.MISSING_PREDECESSOR,read(wire("change2"),CHANGES,BASE,null).state());
        assertEquals(MbdcInput.State.INCOMPATIBLE,read(wire("change2"),CHANGES,BASE,bar).state());
        var changed = new String(wire("change1"), StandardCharsets.UTF_8).replace("127","126");
        assertEquals(MbdcInput.State.INCOMPATIBLE,read(changed.getBytes(StandardCharsets.UTF_8),CHANGES,BASE,bar).state());
    }

    @Test void durableSequenceFollowsLinksEvenWhenAdmissionTimesTieOrRegress() throws Exception {
        var bar=read(wire("bar"),BARS,BASE,null);
        var first=read(wire("change1"),CHANGES,BASE,bar);
        var root=visible(bar);
        var child=visible(first);
        var clock=java.time.Clock.fixed(NOW,java.time.ZoneOffset.UTC);
        var arrival=new MbdcInput.Arrival("receipt",NOW,NOW,NOW,NOW,TemporalEvidence.Origin.CONTEMPORANEOUS);
        for (var order:java.util.List.of(java.util.List.of(root,child),java.util.List.of(child,root))) {
            var history=new MbdcInput.History(clock,ignored -> order);
            var result=MbdcInput.acceptedBroker(wire("change2"),delivery(CHANGES),binding(BASE),arrival,mapper,
                    Optional.empty(),Optional.of(history));
            assertEquals(MbdcInput.State.QUALIFIED,result.state());
            assertEquals(first.fact().orElseThrow().claim().revision(),
                    result.fact().orElseThrow().claim().predecessor().orElseThrow());
        }
        var fork=new MbdcInput.History(clock,ignored -> java.util.List.of(root,child,child));
        assertNotEquals(MbdcInput.State.QUALIFIED,MbdcInput.acceptedBroker(wire("change2"),delivery(CHANGES),
                binding(BASE),arrival,mapper,Optional.empty(),Optional.of(fork)).state());
    }

    private static OperationalEvidenceJournal.Entry visible(MbdcInput.Market market) {
        return new OperationalEvidenceJournal.Entry(
                market.fact().orElseThrow().claim().revision().revisionId().key(),
                OperationalEvidenceJournal.Disposition.VISIBLE,
                Optional.of(NOW.minusSeconds(1)),Optional.of(NOW.plusSeconds(60)),market.fact());
    }
}

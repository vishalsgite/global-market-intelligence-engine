package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerMarketIdentity;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalEvidenceJournal.Stream;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcReplayPostgresTest {
    static final String FIXTURE="GMIE_OPS_IT_PRODUCTION_";
    static final Instant OPEN=Instant.parse("2026-01-07T04:00:00Z");
    static final Instant CLOSE=OPEN.plusSeconds(1800);
    static final UUID ID=new UUID(123,99);
    static final String TICKS="marketdata.ticks.normalized";
    static final String BARS="marketdata.candles.5m";
    static final String CHANGES="marketdata.candles.corrected";
    static final Set<MbdcInput.CaptureEpoch> CAPTURES=Set.of(
            new MbdcInput.CaptureEpoch(new UUID(123,765),new UUID(123,901)),
            new MbdcInput.CaptureEpoch(new UUID(123,765),new UUID(123,902)));

    // Legacy direct calls model a single effective owner across connection and reader restarts.
    static final class Owners {
        private final UUID instance=UUID.randomUUID();
        private final Map<UUID,OperationalEvidenceJournal.Lease> leases=new java.util.concurrent.ConcurrentHashMap<>();

        OperationalEvidenceJournal bind(OperationalEvidenceJournal journal,BrokerPin pin) {
            return journal.owned(leases.computeIfAbsent(pin.subscription(),
                    id -> journal.acquire(pin,instance,Duration.ofMinutes(4)).orElseThrow()));
        }

        int witness(OperationalEvidenceJournal journal,Stream stream) {
            return leases.values().stream().mapToInt(owner -> journal.owned(owner).witness(stream)).sum();
        }
    }

    static final class Feed {
        final Owners owners=new Owners();
        final UUID installation=UUID.fromString(System.getenv(FIXTURE+"MARKER"));
        final Stream stream;
        final GlobalMarketOfflineMapper mapper;
        final GlobalSession session;
        final GlobalMarketOfflineMapper.Instrument instrument;

        Feed(String name, boolean migrate) throws Exception {
            this(name,migrate,CLOSE);
        }

        Feed(String name, boolean migrate,Instant until) throws Exception {
            if (migrate) OperationalRepository.migrate(db("migrator",FIXTURE),installation,OperationalRepository.Environment.PRODUCTION);
            stream=stream(new SourceCatalog.ProviderId(SourceCatalog.Family.MBDC,"MBDC"),name+"-v2",
                    SourceCatalog.Category.MARKET,SourceCatalog.Route.STREAM,SourceCatalog.Capability.STREAM,GlobalMarketOfflineMapper.SCHEMA);
            session=new GlobalSession("test","venue","calendar",ZoneId.of("Asia/Kolkata"),LocalDate.of(2026,1,7),
                    GlobalSession.Segment.REGULAR,Optional.of(new TemporalEvidence.Window(OPEN,until)));
            instrument=new GlobalMarketOfflineMapper.Instrument(ID.toString(),session.venue(),session.calendarVersion(),
                    GlobalMarketOfflineMapper.Basis.CASH_INDEX,Observation.Unit.INDEX_POINTS,Optional.empty(),"test-pin");
            mapper=GlobalMarketOfflineMapper.mbdc(stream.dataset(),Map.of(ID.toString(),instrument),Map.of(session.id(),session));
        }

        MbdcInput.BrokerBinding binding(String topic) {
            var instance=switch(topic) {
                case TICKS -> "invented-node/kite/accepted-live-v1";
                case BARS, CHANGES -> "invented-node";
                default -> "invented-mbdc-process";
            };
            return new MbdcInput.BrokerBinding(ID,234,MbdcInput.Segment.NSE_EQUITY,session,instrument,
                    stream.dataset().id(),session.window().orElseThrow(),"KITE",instance,DomesticAuthority.Underlying.NIFTY_50,
                    ContextModel.MarketOrigin.S1_NIFTY_SPOT,topic.equals(TICKS) ? CAPTURES : Set.of(),topic.equals(TICKS));
        }

        OperationalEvidenceJournal reopen() {
            return new OperationalEvidenceJournal(OperationalRepository.open(db("runtime",FIXTURE),installation,
                    OperationalRepository.Environment.PRODUCTION),Clock.systemUTC());
        }

        BrokerPin grant(String topic, String cluster, String topicId) throws Exception {
            var pin=new BrokerPin(UUID.randomUUID(),cluster,topicId,topic,0);
            sql("""
                    INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',0,0,clock_timestamp()+interval '10 minutes',NULL);
                    SET ROLE gmie_ops_rights;
                    INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                        effective_from,effective_to,known_at,ends_at,authority_ref)
                    VALUES('%s','%s','KITE','%s',234,'INCLUDED','%s','%s','%s',clock_timestamp()+interval '10 minutes','%s');
                    """.formatted(pin.subscription(),stream.id(),cluster,topicId,topic,UUID.randomUUID(),pin.subscription(),
                            ID,OPEN,session.window().orElseThrow().until(),OPEN,binding(topic).reference()));
            return pin;
        }

        BrokerPin grant(String topic) throws Exception {
            return grant(topic,UUID.randomUUID().toString(),UUID.randomUUID().toString());
        }

        MbdcInput.Market decode(byte[] wire,String topic,long offset,Instant at,Optional<MbdcInput.Market> parent) {
            return MbdcInput.acceptedBroker(wire,new MbdcInput.Delivery(MbdcInput.DeliveryLane.AUTHENTICATED_BROKER,
                    "KITE",topic,ID.toString(),0,offset),binding(topic),new MbdcInput.Arrival("mbdc-broker-receipt",at,at,at,at,
                    TemporalEvidence.Origin.CONTEMPORANEOUS),mapper,parent);
        }

        Admission append(OperationalEvidenceJournal journal,BrokerPin pin,long offset,Observation fact) {
            return append(journal,pin,offset,fact,binding(pin.topic()).reference());
        }

        Admission append(OperationalEvidenceJournal journal,BrokerPin pin,long offset,Observation fact,String reference) {
            var at=fact.temporal().clocks().get(TemporalEvidence.Field.RECEIPT).bounds().orElseThrow().latest();
            return (reference.isEmpty() ? journal : owners.bind(journal,pin)).appendAuthenticatedBroker(stream,fact,pin,offset,new BrokerMarketIdentity("KITE",ID,234,at,reference));
        }

        void counts(int facts,int conflicts,int deliveries) throws Exception {
            sql("""
                    DO $$ BEGIN
                      IF (SELECT count(*) FROM normalized_evidence WHERE stream_id='%1$s')<>%2$d
                        OR (SELECT count(*) FROM normalized_conflict WHERE stream_id='%1$s')<>%3$d
                        OR (SELECT count(*) FROM mbdc_delivery WHERE stream_id='%1$s')<>%4$d
                        THEN RAISE EXCEPTION 'Unexpected admission cardinality'; END IF;
                    END $$;
                    """.formatted(stream.id(),facts,conflicts,deliveries));
        }
    }

    @Test void sameFinalizedCandleThroughAuthenticatedReadersAcrossClose() throws Exception {
        var feed=new Feed("replay-close",true);
        String topic="marketdata.candles.15m";
        byte[] wire=new String(candle(ID,234,OPEN,OPEN.plusSeconds(900)),StandardCharsets.UTF_8)
                .replace("FIVE_MINUTE","FIFTEEN_MINUTE").getBytes(StandardCharsets.UTF_8);
        var first=feed.decode(wire,topic,0,CLOSE.minusNanos(1),Optional.empty()).fact().orElseThrow();
        var later=feed.decode(wire,topic,1,CLOSE,Optional.empty()).fact().orElseThrow();
        assertEquals(first.claim(),later.claim());
        assertEquals(Observation.Role.CURRENT_MARKET,first.role());
        assertEquals(Observation.Role.OVERNIGHT,later.role());
        String wireAddress="127.0.0.1:"+System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
        String brokerSecret=System.getenv("GMIE_FIXTURE_BROKER_SECRET");
        var trust=Path.of(System.getenv("GMIE_FIXTURE_BROKER_TLS_CA"));
        var policy=new MbdcBrokerInput.TlsPolicy(List.of(wireAddress),Set.of(wireAddress),trust,"KITE",MbdcBrokerInput.Authentication.PLAIN);
        var kafka=Map.<String,Object>of("bootstrap.servers",wireAddress,"security.protocol","SASL_SSL",
                "ssl.endpoint.identification.algorithm","https","ssl.truststore.location",trust.toString(),"ssl.truststore.type","PEM",
                "sasl.mechanism","PLAIN","sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password="+brokerSecret+";");
        try (var admin=Admin.create(kafka); var producer=new KafkaProducer<>(kafka,new StringSerializer(),new ByteArraySerializer())) {
            admin.createTopics(List.of(new NewTopic(topic,1,(short)1))).all().get(10,TimeUnit.SECONDS);
            var pin=feed.grant(topic,admin.describeCluster().clusterId().get(10,TimeUnit.SECONDS),
                    admin.describeTopics(List.of(topic)).allTopicNames().get(10,TimeUnit.SECONDS).get(topic).topicId().toString());
            var subject=first.claim().revision().logicalId();
            OperationalEvidenceJournal.Entry original=null;
            int sent=0;
            for (var at : List.of(CLOSE.minusNanos(1),CLOSE,CLOSE.plus(Duration.ofDays(1)),CLOSE.plus(Duration.ofDays(5)))) {
                producer.send(record(topic,ID,wire)).get(10,TimeUnit.SECONDS);
                var journal=feed.reopen();
                if (at.equals(CLOSE)) {
                    var fixed=Clock.fixed(at,ZoneOffset.UTC);
                    var repository=OperationalRepository.open(db("runtime",FIXTURE),feed.installation,
                            OperationalRepository.Environment.PRODUCTION);
                    var frozen=new OperationalEvidenceJournal(repository,fixed);
                    try (var reader=MbdcBrokerInput.authenticated(feed.owners.bind(frozen,pin),feed.stream,pin,policy,"gmie_fixture",brokerSecret,
                            feed.binding(topic),feed.mapper,fixed)) {
                        assertEquals(MbdcBrokerInput.Status.ORDER_UNPROVEN,observe(reader));
                        assertEquals(1L,journal.nextPosition(feed.stream,pin).orElseThrow());
                        feed.counts(1,0,1);
                    }
                }
                try (var reader=MbdcBrokerInput.authenticated(feed.owners.bind(journal,pin),feed.stream,pin,policy,"gmie_fixture",brokerSecret,
                        feed.binding(topic),feed.mapper,Clock.fixed(at,ZoneOffset.UTC))) {
                    var status=observe(reader);
                    long next=journal.nextPosition(feed.stream,pin).orElseThrow();
                    var entry=journal.history(feed.stream,subject,cut(Instant.now())).getFirst();
                    System.out.printf("GMIE02A boundary=%s status=%s next=%d history=%s%n",at,status,next,entry.disposition());
                    if (status==MbdcBrokerInput.Status.CONTRADICTORY) feed.counts(1,1,sent);
                    assertEquals(MbdcBrokerInput.Status.STORED,status);
                    assertEquals(++sent,next);
                    assertEquals(OperationalEvidenceJournal.Disposition.VISIBLE,entry.disposition());
                    if (original==null) original=entry;
                    assertEquals(original,entry,"First knowledge, qualification, visibility and expiry must survive redelivery");
                }
            }
            feed.counts(1,0,4);
        }
    }

    static Observation packet(Feed feed,long offset,Instant received,String... changes) throws Exception {
        String body=new String(fixture("identified"),StandardCharsets.UTF_8);
        for (int i=0;i<changes.length;i+=2) {
            assertTrue(body.contains(changes[i]));
            body=body.replace(changes[i],changes[i+1]);
        }
        return feed.decode(body.getBytes(StandardCharsets.UTF_8),TICKS,offset,received,Optional.empty()).fact().orElseThrow();
    }

    @Test void preciseCutAndWitnessAcrossAdmissionAndRestart() throws Exception {
        var feed=new Feed("strict-cut",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var fact=packet(feed,0,CLOSE);
        var subject=fact.claim().revision().logicalId();
        var past=cut(Instant.now());
        assertEquals(Admission.STORED,feed.append(journal,pin,0,fact));
        assertEquals(1L,journal.nextPosition(feed.stream,pin).orElseThrow());
        var restarted=feed.reopen();
        assertEquals(OperationalEvidenceJournal.Disposition.UNRESOLVED,
                restarted.history(feed.stream,subject,cut(Instant.now())).getFirst().disposition());
        assertEquals(1,feed.owners.witness(restarted,feed.stream));
        assertEquals(0,feed.owners.witness(restarted,feed.stream));
        var row=restarted.history(feed.stream,subject,cut(Instant.now())).getFirst();
        var visible=row.visible().orElseThrow();
        assertEquals(OperationalEvidenceJournal.Disposition.LATER,restarted.history(feed.stream,subject,past).getFirst().disposition());
        for (long delta : new long[]{-1,0,1,499,500,999,1000}) {
            var at=cut(visible.plusNanos(delta));
            assertEquals(delta>0,restarted.history(feed.stream,subject,at).getFirst().observation().isPresent(),"ns from visible "+delta);
        }
    }

    @Test void conflictCannotBeClearedByRetryOfOriginalBytes() throws Exception {
        var feed=new Feed("sticky",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var first=packet(feed,0,CLOSE);
        var id=first.claim().revision().logicalId();
        assertEquals(Admission.STORED,feed.append(journal,pin,0,first));
        feed.owners.witness(journal,feed.stream);
        var before=cut(Instant.now());
        var original=journal.history(feed.stream,id,before).getFirst();
        assertTrue(original.observation().isPresent());
        var changed=packet(feed,1,CLOSE,"04:05:19Z","04:05:20Z");
        assertEquals(first.claim(),changed.claim());
        assertEquals(Admission.CONFLICT,feed.append(journal,pin,1,changed),"different S1 publication");
        assertEquals(original,journal.history(feed.stream,id,before).getFirst());
        assertEquals(OperationalEvidenceJournal.Disposition.CONFLICT,
                journal.history(feed.stream,id,cut(Instant.now())).getFirst().disposition());
        assertEquals(Admission.CONFLICT,feed.append(feed.reopen(),pin,1,first));
        assertEquals(1L,journal.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(1,1,1);
    }

    @Test void grantChangeCannotConsumeExpiredEvidenceOrResetReplayFloor() throws Exception {
        var feed=new Feed("grant-change",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var first=packet(feed,0,CLOSE);
        assertEquals(Admission.STORED,feed.append(journal,pin,0,first));
        feed.owners.witness(journal,feed.stream);
        sql("UPDATE evidence_permission SET edition=gen_random_uuid() WHERE stream_id='"+feed.stream.id()+"'");
        assertEquals(OperationalEvidenceJournal.Disposition.EXPIRED,
                journal.history(feed.stream,first.claim().revision().logicalId(),cut(Instant.now())).getFirst().disposition());
        assertEquals(Admission.REPLAY,feed.append(journal,pin,1,first));
        assertEquals(1,OperationalRepository.purgeNormalized(db("janitor",FIXTURE),feed.installation,
                OperationalRepository.Environment.PRODUCTION,feed.stream.id(),128));
        assertEquals(Admission.REPLAY,feed.append(feed.reopen(),pin,1,first));
        assertEquals(1L,journal.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(0,0,0);
    }

    @Test void unprovenClockHasNoSideEffects() throws Exception {
        var feed=new Feed("tied",true);
        var pin=feed.grant(TICKS);
        var repo=OperationalRepository.open(db("runtime",FIXTURE),feed.installation,OperationalRepository.Environment.PRODUCTION);
        var first=packet(feed,0,CLOSE);
        var real=feed.reopen();
        assertEquals(Admission.STORED,feed.append(real,pin,0,first));
        for (var time : List.of(CLOSE.minusNanos(1),CLOSE)) {
            var clock=Clock.fixed(time,ZoneOffset.UTC);
            var stalled=new OperationalEvidenceJournal(repo,clock);
            assertEquals(time.equals(CLOSE) ? Admission.ORDER_UNPROVEN : Admission.INCOMPATIBLE,feed.append(stalled,pin,1,first));
            assertEquals(1L,stalled.nextPosition(feed.stream,pin).orElseThrow());
        }
        var advancing=new SampleClock(CLOSE);
        assertEquals(Admission.DUPLICATE,feed.append(new OperationalEvidenceJournal(repo,advancing),pin,1,first));
        assertEquals(2,advancing.samples);
        feed.counts(1,0,2);
    }

    private static final class SampleClock extends Clock {
        private final Instant first;
        private int samples;
        SampleClock(Instant first) { this.first=first; }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
        public Instant instant() { return samples++==0 ? first : first.plusMillis(1); }
    }

    @Test void coincidentSourceAndReceiptNeedAProvenLaterAdmission() throws Exception {
        var feed=new Feed("simultaneous",true);
        var pin=feed.grant(TICKS);
        var at=OPEN.plusSeconds(11);
        var fact=packet(feed,0,at,"04:05:19Z","04:00:11Z","04:00:12Z","04:00:11Z");
        var repo=OperationalRepository.open(db("runtime",FIXTURE),feed.installation,OperationalRepository.Environment.PRODUCTION);
        assertEquals(Admission.ORDER_UNPROVEN,feed.append(new OperationalEvidenceJournal(repo,Clock.fixed(at,ZoneOffset.UTC)),pin,0,fact));
        var clock=new SampleClock(at);
        assertEquals(Admission.STORED,feed.append(new OperationalEvidenceJournal(repo,clock),pin,0,fact));
        assertEquals(2,clock.samples);
        feed.counts(1,0,1);
    }

    @Test void concurrentCopiesAndCompetingAssertionsSerializeOnTheStream() throws Exception {
        var feed=new Feed("concurrent",true);
        var pin=feed.grant(TICKS);
        var j=feed.reopen();
        var original=packet(feed,0,CLOSE.minusSeconds(1));
        var after=packet(feed,0,CLOSE,"123.12","123.1200","000000000009","000000000010");
        assertEquals(original.claim(),after.claim());
        var start=new java.util.concurrent.CyclicBarrier(8);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var results=new ArrayList<java.util.concurrent.Future<Admission>>();
            for (int i=0;i<8;i++) {
                var fact=i%2==0 ? original : after;
                results.add(pool.submit(() -> {
                    start.await(10,TimeUnit.SECONDS);
                    return feed.append(j,pin,0,fact);
                }));
            }
            var counts=new EnumMap<Admission,Integer>(Admission.class);
            for (var result:results) counts.merge(result.get(20,TimeUnit.SECONDS),1,Integer::sum);
            assertEquals(Map.of(Admission.STORED,1,Admission.DUPLICATE,7),counts);
        }
        assertEquals(1,feed.owners.witness(j,feed.stream));
        var first=j.history(feed.stream,original.claim().revision().logicalId(),cut(Instant.now())).getFirst();
        assertEquals(Admission.DUPLICATE,feed.append(feed.reopen(),pin,1,after));
        assertEquals(first,j.history(feed.stream,original.claim().revision().logicalId(),cut(Instant.now())).getFirst());
        var epoch=packet(feed,2,CLOSE,"000000000385","000000000386");
        var changed=packet(feed,2,CLOSE,"000000000385","000000000386","123.12","123.13");
        assertNotEquals(original.claim().revision(),epoch.claim().revision());
        var race=new java.util.concurrent.CyclicBarrier(2);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a=pool.submit(() -> { race.await(10,TimeUnit.SECONDS); return feed.append(j,pin,2,epoch); });
            var b=pool.submit(() -> { race.await(10,TimeUnit.SECONDS); return feed.append(j,pin,2,changed); });
            assertEquals(Set.of(Admission.STORED,Admission.CONFLICT),
                    Set.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS)));
        }
        feed.owners.witness(j,feed.stream);
        assertEquals(OperationalEvidenceJournal.Disposition.CONFLICT,
                j.history(feed.stream,epoch.claim().revision().logicalId(),cut(Instant.now())).getFirst().disposition());
        assertEquals(3L,j.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(2,1,3);
    }

    @Test void offsetFailureRollsBackEvidenceAndDeliveryTogether() throws Exception {
        var feed=new Feed("atomic",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var fact=packet(feed,0,CLOSE);
        sql("""
                CREATE FUNCTION fail_one_position() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'injected offset interruption'; END $$;
                CREATE TRIGGER interrupt_position BEFORE INSERT ON mbdc_position
                    FOR EACH ROW WHEN (NEW.subscription='%s') EXECUTE FUNCTION fail_one_position()
                """.formatted(pin.subscription()));
        try {
            assertThrows(OperationalRepository.Unavailable.class,() -> feed.append(journal,pin,0,fact));
            feed.counts(0,0,0);
            assertEquals(0L,journal.nextPosition(feed.stream,pin).orElseThrow());
        } finally {
            sql("DROP TRIGGER interrupt_position ON mbdc_position; DROP FUNCTION fail_one_position()");
        }
        assertEquals(Admission.INCOMPATIBLE,feed.append(journal,pin,1,fact));
        assertEquals(Admission.STORED,feed.append(feed.reopen(),pin,0,fact));
        assertEquals(Admission.DUPLICATE,feed.append(feed.reopen(),pin,0,fact));
        assertEquals(1L,journal.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(1,0,1);
    }

    @Test void correctionsCanRaceOriginalButCannotAdvanceWithoutParent() throws Exception {
        var feed=new Feed("chain",true);
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var original=feed.decode(fixture("bar"),BARS,0,CLOSE.minusSeconds(1),Optional.empty());
        var first=feed.decode(fixture("change1"),CHANGES,0,CLOSE.minusSeconds(1),Optional.of(original));
        var second=feed.decode(fixture("change2"),CHANGES,1,CLOSE,Optional.of(first));
        var j=feed.reopen();
        var id=original.fact().orElseThrow().claim().revision().logicalId();
        var barrier=new java.util.concurrent.CyclicBarrier(2);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var o=pool.submit(() -> { barrier.await(10,TimeUnit.SECONDS); return feed.append(j,bars,0,original.fact().orElseThrow()); });
            var c=pool.submit(() -> { barrier.await(10,TimeUnit.SECONDS); return feed.append(j,changes,0,first.fact().orElseThrow()); });
            assertEquals(Admission.STORED,o.get(20,TimeUnit.SECONDS));
            var admitted=c.get(20,TimeUnit.SECONDS);
            if (admitted==Admission.INCOMPATIBLE) {
                assertEquals(0L,j.nextPosition(feed.stream,changes).orElseThrow());
                assertEquals(Admission.STORED,feed.append(feed.reopen(),changes,0,first.fact().orElseThrow()));
            } else assertEquals(Admission.STORED,admitted);
        }
        feed.owners.witness(j,feed.stream);
        var cut1=cut(Instant.now());
        assertEquals(2,j.history(feed.stream,id,cut1).size());
        assertEquals(Admission.STORED,feed.append(j,changes,1,second.fact().orElseThrow()));
        feed.owners.witness(j,feed.stream);
        var repeated=feed.decode(fixture("change1"),CHANGES,2,CLOSE.plusSeconds(3600),Optional.of(original));
        assertEquals(Admission.DUPLICATE,feed.append(feed.reopen(),changes,2,repeated.fact().orElseThrow()));
        assertEquals(Admission.DUPLICATE,feed.append(j,bars,1,original.fact().orElseThrow()));
        assertEquals(2,j.history(feed.stream,id,cut1).stream().filter(e -> e.observation().isPresent()).count());
        var history=feed.reopen().history(feed.stream,id,cut(Instant.now()));
        assertEquals(3,history.size());
        for (int i=0;i<3;i++) {
            var fact=history.get(i).observation().orElseThrow();
            assertEquals(Integer.toString(123+i),((Observation.MarketValue)fact.value().orElseThrow()).value().toPlainString());
            if (i>0) assertEquals(history.get(i-1).revision(),fact.claim().predecessor().orElseThrow().revisionId().key());
        }
        assertEquals(3L,j.nextPosition(feed.stream,changes).orElseThrow());
        feed.counts(3,0,5);
    }

    @Test void secondOriginalCannotEscapeAsARetryableDatabaseOutage() throws Exception {
        var feed=new Feed("second-root",true);
        var pin=feed.grant(BARS);
        var j=feed.reopen();
        var original=fixture("bar");
        var alternate=new String(original,StandardCharsets.UTF_8).replace("000000000000\"","000000000012\"")
                .replace("\"close\":123","\"close\":128").replace("\"high\":127","\"high\":130")
                .getBytes(StandardCharsets.UTF_8);
        var one=feed.decode(original,BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        var two=feed.decode(alternate,BARS,1,CLOSE,Optional.empty()).fact().orElseThrow();
        var subject=one.claim().revision().logicalId();
        assertEquals(subject,two.claim().revision().logicalId());
        assertNotEquals(one.claim().revision(),two.claim().revision());
        assertEquals(Admission.STORED,feed.append(j,pin,0,one));
        feed.owners.witness(j,feed.stream);
        var before=cut(Instant.now());
        assertEquals(Admission.CONFLICT,feed.append(j,pin,1,two));
        assertTrue(j.history(feed.stream,subject,before).getFirst().observation().isPresent());
        assertEquals(OperationalEvidenceJournal.Disposition.CONFLICT,j.history(feed.stream,subject,cut(Instant.now())).getFirst().disposition());
        assertEquals(1L,j.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(1,1,1);
    }

    @Test void cannotAttachCorrectionToAContradictedParentAtAdmission() throws Exception {
        var feed=new Feed("blocked-parent",true);
        var pin=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var j=feed.reopen();
        var one=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty());
        var child=feed.decode(fixture("change1"),CHANGES,0,CLOSE,Optional.of(one)).fact().orElseThrow();
        var changed=new String(fixture("bar"),StandardCharsets.UTF_8)
                .replace("\"volume\":100","\"volume\":101").getBytes(StandardCharsets.UTF_8);
        assertEquals(Admission.STORED,feed.append(j,pin,0,one.fact().orElseThrow()));
        feed.owners.witness(j,feed.stream);
        assertEquals(Admission.CONFLICT,feed.append(j,pin,1,feed.decode(changed,BARS,1,CLOSE,Optional.empty()).fact().orElseThrow()));
        assertEquals(Admission.CONFLICT,feed.append(feed.reopen(),changes,0,child));
        assertEquals(0L,j.nextPosition(feed.stream,changes).orElseThrow());
        feed.counts(1,1,1);
    }

    @Test void wholeCandleRequiresOneEditionButNotItsExclusiveEndpoint() throws Exception {
        var feed=new Feed("interval",true);
        var pin=feed.grant(BARS);
        var j=feed.reopen();
        var fact=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        sql("UPDATE mbdc_instrument_scope SET effective_from='"+OPEN.plusSeconds(1)+"' WHERE subscription='"+pin.subscription()+"'");
        var partial=feed.append(j,pin,0,fact);
        var next=j.nextPosition(feed.stream,pin).orElseThrow();
        var exact=feed.grant(BARS);
        sql("UPDATE mbdc_instrument_scope SET effective_to='"+OPEN.plusSeconds(300)+"' WHERE subscription='"+exact.subscription()+"'");
        var full=feed.append(j,exact,0,fact);
        assertAll(() -> assertEquals(Admission.DENIED,partial), () -> assertEquals(0L,next),
                () -> assertEquals(Admission.STORED,full), () -> assertEquals(1L,j.nextPosition(feed.stream,exact).orElseThrow()));
    }

    @Test void aNewInstanceCannotInheritAnUnrelatedParentOrRewriteTheEpoch() throws Exception {
        var feed=new Feed("foreign-parent",true);
        var root=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var journal=feed.reopen();
        var first=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty());
        var correction=feed.decode(fixture("change1"),CHANGES,0,CLOSE,Optional.of(first)).fact().orElseThrow();
        var original=first.fact().orElseThrow();
        assertEquals(Admission.DENIED,journal.append(feed.stream,original));
        assertEquals(Admission.STORED,feed.append(journal,root,0,original));
        var other=feed.binding("another-instance").reference();
        sql("UPDATE mbdc_instrument_scope SET authority_ref='"+other+"' WHERE subscription='"+changes.subscription()+"'");
        assertEquals(Admission.DENIED,feed.append(journal,changes,0,correction,other));
        var wrong=new BrokerPin(root.subscription(),root.cluster(),UUID.randomUUID().toString(),BARS,0);
        assertTrue(journal.readerPosition(feed.stream,wrong).isEmpty());
        try (var connection=db("migrator",FIXTURE).getConnection(); var statement=connection.createStatement()) {
            var failure=assertThrows(java.sql.SQLException.class,() -> statement.executeUpdate(
                    "UPDATE gmie_operational.mbdc_subscription SET topic_id='"+wrong.topicId()+"' WHERE id='"+root.subscription()+"'"));
            assertEquals("P0001",failure.getSQLState());
        }
        assertEquals(0L,journal.nextPosition(feed.stream,changes).orElseThrow());
        assertEquals(1L,journal.nextPosition(feed.stream,root).orElseThrow());
        feed.counts(1,0,1);
    }

    @Test void anotherPublisherCannotAcquireParentAuthorityByRetransmission() throws Exception {
        var feed=new Feed("second-publisher",true);
        var root=feed.grant(BARS);
        var copy=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var other=feed.binding("another-instance");
        sql("UPDATE mbdc_instrument_scope SET authority_ref='"+other.reference()+"' WHERE subscription IN ('"
                +copy.subscription()+"','"+changes.subscription()+"')");
        var journal=feed.reopen();
        var original=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.STORED,feed.append(journal,root,0,original));
        var retransmission=otherPublisher(feed,other,"bar",BARS,Optional.empty());
        assertEquals(original.claim(),retransmission.fact().orElseThrow().claim());
        var correction=otherPublisher(feed,other,"change1",CHANGES,Optional.of(retransmission));
        var duplicate=feed.append(journal,copy,0,retransmission.fact().orElseThrow(),other.reference());
        var child=feed.append(feed.reopen(),changes,0,correction.fact().orElseThrow(),other.reference());
        assertAll(() -> assertEquals(Admission.DENIED,duplicate), () -> assertEquals(Admission.DENIED,child),
                () -> assertEquals(0L,journal.nextPosition(feed.stream,copy).orElseThrow()),
                () -> assertEquals(0L,journal.nextPosition(feed.stream,changes).orElseThrow()));
        feed.counts(1,0,1);
    }

    private static MbdcInput.Market otherPublisher(Feed feed,MbdcInput.BrokerBinding other,String name,String topic,
                                                   Optional<MbdcInput.Market> parent) throws Exception {
        var wire=new String(fixture(name),StandardCharsets.UTF_8).replace("invented-node",other.sourceInstance());
        return MbdcInput.acceptedBroker(wire.getBytes(StandardCharsets.UTF_8),new MbdcInput.Delivery(
                MbdcInput.DeliveryLane.AUTHENTICATED_BROKER,"KITE",topic,ID.toString(),0,0),other,
                new MbdcInput.Arrival("mbdc-broker-receipt",CLOSE,CLOSE,CLOSE,CLOSE,
                        TemporalEvidence.Origin.CONTEMPORANEOUS),feed.mapper,parent);
    }

    @Test void preflightCannotChangeGrantOrScopeBetweenReadAndWrite() throws Exception {
        var feed=new Feed("decision-editions",true);
        var journal=feed.reopen();
        var pin=feed.grant(BARS);
        var identity=new BrokerMarketIdentity("KITE",ID,234,CLOSE,feed.binding(BARS).reference());
        var fact=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        var end=OPEN.plusSeconds(300);
        var grant=journal.brokerDecision(feed.stream,pin,identity,OPEN,end,"");
        assertEquals(OperationalEvidenceJournal.BrokerScope.INCLUDED,grant.scope());
        sql("UPDATE evidence_permission SET edition=gen_random_uuid() WHERE stream_id='"+feed.stream.id()+"'");
        assertEquals(Admission.DENIED,feed.owners.bind(journal,pin).appendAuthenticatedBroker(feed.stream,fact,pin,0,identity.pinned(grant)));
        var scope=journal.brokerDecision(feed.stream,pin,identity,OPEN,end,"");
        assertNotEquals(grant.permissionEdition(),scope.permissionEdition());
        replaceScope(pin,"INCLUDED",identity.reference());
        assertEquals(Admission.DENIED,feed.owners.bind(journal,pin).appendAuthenticatedBroker(feed.stream,fact,pin,0,identity.pinned(scope)));
        var approval=journal.brokerDecision(feed.stream,pin,identity,OPEN,end,"");
        assertNotEquals(scope.scopeEdition(),approval.scopeEdition());
        assertEquals(0L,journal.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(0,0,0);
        assertEquals(Admission.STORED,feed.owners.bind(journal,pin).appendAuthenticatedBroker(feed.stream,fact,pin,0,identity.pinned(approval)));
        feed.counts(1,0,1);

        var excluded=feed.grant(BARS);
        var exclusion=MbdcInput.exclusionReference("invented-node");
        replaceScope(excluded,"EXCLUDED",exclusion);
        var skip=journal.brokerDecision(feed.stream,excluded,identity,OPEN,end,exclusion);
        assertEquals(OperationalEvidenceJournal.BrokerScope.EXCLUDED,skip.scope());
        replaceScope(excluded,"EXCLUDED",exclusion);
        assertFalse(feed.owners.bind(journal,excluded).excludeBroker(feed.stream,excluded,0,identity.pinned(skip),OPEN,end,exclusion));
        assertEquals(0L,journal.nextPosition(feed.stream,excluded).orElseThrow());
        var fresh=journal.brokerDecision(feed.stream,excluded,identity,OPEN,end,exclusion);
        assertTrue(feed.owners.bind(journal,excluded).excludeBroker(feed.stream,excluded,0,identity.pinned(fresh),OPEN,end,exclusion));
        assertEquals(1L,journal.nextPosition(feed.stream,excluded).orElseThrow());
        feed.counts(1,0,1);
    }

    @Test void scopeRevocationWhileAdmissionWaitsCannotAdvanceTheOffset() throws Exception {
        var feed=new Feed("revocation-wait",true);
        var pin=feed.grant(BARS);
        var journal=feed.reopen();
        var identity=new BrokerMarketIdentity("KITE",ID,234,CLOSE,feed.binding(BARS).reference());
        var decision=journal.brokerDecision(feed.stream,pin,identity,OPEN,OPEN.plusSeconds(300),"");
        assertEquals(OperationalEvidenceJournal.BrokerScope.INCLUDED,decision.scope());
        var fact=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        try (var pool=java.util.concurrent.Executors.newSingleThreadExecutor();
             var rights=db("migrator",FIXTURE).getConnection();
             var statement=rights.createStatement()) {
            feed.owners.bind(journal,pin);
            rights.setAutoCommit(false);
            assertEquals(1,statement.executeUpdate("UPDATE gmie_operational.mbdc_instrument_scope "
                    +"SET revoked_at=clock_timestamp() WHERE edition='"+decision.scopeEdition()+"'"));
            var writer=pool.submit(() -> feed.owners.bind(journal,pin).appendAuthenticatedBroker(feed.stream,fact,pin,0,identity.pinned(decision)));
            // Confirm an actual lock wait before releasing the change. A scheduling delay proves nothing.
            boolean waiting=false;
            var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);
            for (int probe=0;probe<512 && !waiting && System.nanoTime()<deadline;probe++) {
                try (var rows=statement.executeQuery("""
                        SELECT 1 FROM pg_locks WHERE NOT granted
                          AND pg_backend_pid()=ANY(pg_blocking_pids(pid)) LIMIT 1
                        """)) {
                    waiting=rows.next();
                }
            }
            rights.commit();
            assertTrue(waiting);
            assertEquals(Admission.DENIED,writer.get(5,TimeUnit.SECONDS));
        }
        assertEquals(0L,journal.nextPosition(feed.stream,pin).orElseThrow());
        feed.counts(0,0,0);
    }

    private static void replaceScope(BrokerPin pin,String disposition,String reference) throws Exception {
        sql("""
                SET ROLE gmie_ops_rights;
                UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp()
                    WHERE subscription='%1$s' AND revoked_at IS NULL;
                INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                    effective_from,effective_to,known_at,ends_at,authority_ref)
                VALUES(gen_random_uuid(),'%1$s','KITE','%2$s',234,'%3$s','%4$s','%5$s','%4$s',
                    clock_timestamp()+interval '10 minutes','%6$s');
                """.formatted(pin.subscription(),ID,disposition,OPEN,CLOSE,reference));
    }

    @Test void generatedScopeTransitionsAgainstIntegerIntervalOracle() throws Exception {
        var feed=new Feed("scope-model",true);
        var seed=20261231L;
        var random=new SplittableRandom(seed);
        var pins=List.of(feed.grant(BARS),feed.grant(CHANGES));
        var exclusion=MbdcInput.exclusionReference("invented-node");
        var reference=feed.binding(BARS).reference();
        // Independent integer model: one minute per cell. Touching a second edition never fills a gap.
        for (var pin:pins) {
            sql("""
                    UPDATE mbdc_instrument_scope SET effective_to='%2$s' WHERE subscription='%1$s';
                    INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                         effective_from,effective_to,known_at,ends_at,revoked_at,authority_ref)
                    VALUES('%3$s','%1$s','KITE','%4$s',234,'EXCLUDED','%2$s','%5$s','%6$s',clock_timestamp()+interval '5 minutes',NULL,'%7$s'),
                          ('%8$s','%1$s','KITE','%4$s',234,'INCLUDED','%5$s','%9$s','%6$s',clock_timestamp()+interval '5 minutes',clock_timestamp(),'%10$s'),
                          ('%11$s','%1$s','KITE','%4$s',234,'INCLUDED','%9$s','%12$s','%6$s','%12$s',NULL,'%10$s');
                    """.formatted(pin.subscription(),OPEN.plusSeconds(600),UUID.randomUUID(),ID,OPEN.plusSeconds(1200),OPEN,
                            exclusion,UUID.randomUUID(),OPEN.plusSeconds(1500),reference,UUID.randomUUID(),CLOSE));
        }
        int included=0,excluded=0;
        try (var connection=db("runtime",FIXTURE).getConnection(); var query=connection.prepareStatement("""
                SELECT * FROM gmie_operational.mbdc_decision(?, 'KITE', ?, ?, ?, ?, ?, ?, ?)
                """)) {
            query.setQueryTimeout(5);
            int start=0, width=0;
            for (int i=0;i<12288;i++) {
                var pin=pins.get(random.nextInt(2));
                boolean duplicate=i%7==6;
                if (!duplicate) {
                    start=random.nextInt(-5,32);
                    width=pin.topic().equals(BARS) ? 5 : new int[]{1,5,15}[random.nextInt(3)];
                }
                int end=start+width;
                int identity=random.nextInt(8);
                boolean stale=random.nextInt(5)==0, missing=random.nextInt(7)==0;
                var expected="UNKNOWN";
                if (!missing && start<20 && end>0 && identity!=0) {
                    if (identity<3 || start<10 && end>10) expected="CONTRADICTORY";
                    else if (!stale && start>=0 && end<=10) expected="INCLUDED";
                    else if (!stale && start>=10 && end<=20) expected="EXCLUDED";
                }
                query.setObject(1,missing ? new UUID(0,i) : pin.subscription());
                query.setObject(2,identity==0 || identity==1 ? new UUID(1,2) : ID);
                query.setLong(3,identity==0 || identity==2 ? 999 : 234);
                query.setObject(4,OPEN.plusSeconds(60L*start).atOffset(ZoneOffset.UTC));
                query.setObject(5,OPEN.plusSeconds(60L*end).atOffset(ZoneOffset.UTC));
                query.setObject(6,CLOSE.plusSeconds(3600).atOffset(ZoneOffset.UTC));
                query.setString(7,stale ? "unapproved" : reference);
                query.setString(8,stale ? "foreign" : exclusion);
                try (var rows=query.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(expected,rows.getString(1),"seed="+seed+" transition="+i);
                    boolean decided=expected.equals("INCLUDED") || expected.equals("EXCLUDED");
                    assertEquals(decided,rows.getObject(2)!=null);
                    assertEquals(decided,rows.getObject(3)!=null);
                    assertFalse(rows.next());
                }
                if (expected.equals("INCLUDED")) included++;
                if (expected.equals("EXCLUDED")) excluded++;
            }
        }
        assertTrue(included>0 && excluded>0);
        System.out.printf("GMIE02B seed=%d transitions=12288 included=%d excluded=%d%n",seed,included,excluded);
        feed.counts(0,0,0);
    }

    @Test void databaseScopeRespectsHalfOpenNanosecondBoundaries() throws Exception {
        var feed=new Feed("scope-precision",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var included=OperationalEvidenceJournal.BrokerScope.INCLUDED;
        var unknown=OperationalEvidenceJournal.BrokerScope.UNKNOWN;
        var ticks=new BrokerMarketIdentity("KITE",ID,234,CLOSE.plusSeconds(60),feed.binding(TICKS).reference());
        var bars=feed.grant(BARS);
        var candle=new BrokerMarketIdentity("KITE",ID,234,CLOSE.plusSeconds(60),feed.binding(BARS).reference());
        for (long delta : new long[]{-1,0,1}) {
            var at=CLOSE.plusNanos(delta);
            assertEquals(delta<0 ? included : unknown,journal.brokerDecision(feed.stream,pin,ticks,at,at,"").scope());
            assertEquals(delta<=0 ? included : unknown,
                    journal.brokerDecision(feed.stream,bars,candle,at.minusSeconds(300),at,"").scope());
            var start=OPEN.plusNanos(delta);
            assertEquals(delta>=0 ? included : unknown,
                    journal.brokerDecision(feed.stream,bars,candle,start,start.plusSeconds(300),"").scope());
        }
        assertAll(
                () -> assertEquals(unknown,journal.brokerScope(feed.stream,pin,"KITE",ID,234,OPEN.minusNanos(1),CLOSE)),
                () -> assertEquals(included,journal.brokerScope(feed.stream,pin,"KITE",ID,234,OPEN,CLOSE)),
                () -> assertEquals(included,journal.brokerScope(feed.stream,pin,"KITE",ID,234,CLOSE.minusNanos(1),CLOSE)),
                () -> assertEquals(unknown,journal.brokerScope(feed.stream,pin,"KITE",ID,234,CLOSE,CLOSE)),
                () -> assertEquals(unknown,journal.brokerScope(feed.stream,pin,"KITE",ID,234,OPEN,OPEN)),
                () -> assertEquals(included,journal.brokerScope(feed.stream,pin,"KITE",ID,234,OPEN,OPEN.plusNanos(1))),
                () -> assertEquals(unknown,journal.brokerScope(feed.stream,pin,"KITE",ID,234,OPEN.plusNanos(2),OPEN.plusNanos(1))));
    }

    @Test void olderIndependentPacketDoesNotRefreshOrRestoreAnExpiredEdition() throws Exception {
        var feed=new Feed("late",true);
        var pin=feed.grant(TICKS);
        var j=feed.reopen();
        var newer=packet(feed,0,CLOSE);
        var older=packet(feed,1,CLOSE.plusSeconds(1),"04:00:11Z","04:00:10Z","1767758411","1767758410",
                "\"frame\":12","\"frame\":11");
        assertEquals(Admission.STORED,feed.append(j,pin,0,newer));
        feed.owners.witness(j,feed.stream);
        var early=cut(Instant.now());
        var subject=newer.claim().revision().logicalId();
        var original=j.history(feed.stream,subject,early).getFirst();
        assertTrue(original.observation().isPresent());
        assertEquals(Admission.STORED,feed.append(j,pin,1,older));
        feed.owners.witness(j,feed.stream);
        var late=older.claim().revision().logicalId();
        assertNotEquals(subject,late);
        assertEquals(OperationalEvidenceJournal.Disposition.LATER,j.history(feed.stream,late,early).getFirst().disposition());
        assertEquals(original,j.history(feed.stream,subject,cut(Instant.now())).getFirst());
        sql("UPDATE normalized_evidence SET expires_at=clock_timestamp() WHERE stream_id='"+feed.stream.id()
                +"' AND revision='"+older.claim().revision().revisionId().key()+"'");
        assertEquals(Admission.REPLAY,feed.append(j,pin,2,older));
        assertEquals(1,OperationalRepository.purgeNormalized(db("janitor",FIXTURE),feed.installation,
                OperationalRepository.Environment.PRODUCTION,feed.stream.id(),128));
        assertEquals(Admission.REPLAY,feed.append(feed.reopen(),pin,2,older));
        assertEquals(2L,j.nextPosition(feed.stream,pin).orElseThrow());
        assertEquals(original,j.history(feed.stream,subject,cut(Instant.now())).getFirst());
        feed.counts(1,0,1);
    }
}

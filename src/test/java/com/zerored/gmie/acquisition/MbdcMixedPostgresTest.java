package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.integration.MbdcBrokerInput.Status;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.integration.MbdcInput.BrokerBinding;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcMixedPostgresTest {
    private static final int PARTITION=2;
    private static final UUID B=new UUID(123,100);
    private static final UUID VIX=new UUID(123,101);
    private static final UUID D=new UUID(123,102);

    @Test void mixedPartitionHoldsUnknownAndReplaysOnlyUnderCurrentAuthority() throws Exception {
        var feed=new Feed("mixed-candles",true);
        var nifty=feed.binding(BARS);
        var volatility=new GlobalMarketOfflineMapper.Instrument(VIX.toString(),feed.session.venue(),feed.session.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX,Observation.Unit.INDEX_POINTS,Optional.empty(),"invented-vix-pin");
        var vix=new BrokerBinding(VIX,236,MbdcInput.Segment.NSE_EQUITY,feed.session,volatility,feed.stream.dataset().id(),
                feed.session.window().orElseThrow(),"KITE","invented-node",DomesticAuthority.Underlying.INDIA_VIX,
                ContextModel.MarketOrigin.S1_INDIA_VIX);
        var mapper=GlobalMarketOfflineMapper.mbdc(feed.stream.dataset(),Map.of(ID.toString(),feed.instrument,VIX.toString(),volatility),
                Map.of(feed.session.id(),feed.session));
        var address="127.0.0.1:"+System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
        var secret=System.getenv("GMIE_FIXTURE_BROKER_SECRET");
        var trust=Path.of(System.getenv("GMIE_FIXTURE_BROKER_TLS_CA"));
        var policy=new MbdcBrokerInput.TlsPolicy(List.of(address),Set.of(address),trust,"KITE",MbdcBrokerInput.Authentication.PLAIN);
        var kafka=Map.<String,Object>of("bootstrap.servers",address,"security.protocol","SASL_SSL",
                "ssl.endpoint.identification.algorithm","https","ssl.truststore.location",trust.toString(),"ssl.truststore.type","PEM",
                "sasl.mechanism","PLAIN","sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password="+secret+";");
        try (var admin=Admin.create(kafka); var producer=new KafkaProducer<>(kafka,new StringSerializer(),new ByteArraySerializer())) {
            var bars=subscribe(admin,feed,BARS);
            var changes=subscribe(admin,feed,CHANGES);
            include(bars,nifty);
            exclude(bars,B,235);
            include(bars,vix);
            include(changes,nifty);
            class Reader {
                MbdcBrokerInput open(BrokerPin pin) {
                    return MbdcBrokerInput.authenticated(feed.owners.bind(feed.reopen(),pin),feed.stream,pin,policy,"gmie_fixture",secret,
                            List.of(nifty,vix),mapper,Clock.systemUTC());
                }
                void send(BrokerPin pin,long offset,UUID id,byte[] body) throws Exception {
                    var source=record(pin.topic(),id,body);
                    var sent=producer.send(new ProducerRecord<>(pin.topic(),pin.partition(),source.key(),body,source.headers()))
                            .get(10,TimeUnit.SECONDS);
                    assertEquals(offset,sent.offset(),pin.topic());
                }
                void positions(long nextBar,long nextChange) {
                    var journal=feed.reopen();
                    assertEquals(nextBar,journal.nextPosition(feed.stream,bars).orElseThrow(),BARS);
                    assertEquals(nextChange,journal.nextPosition(feed.stream,changes).orElseThrow(),CHANGES);
                }
            }
            var reader=new Reader();
            var a=fixture("bar");
            var b=bar(B,235);
            var c=bar(VIX,236);
            try (var input=reader.open(bars)) {
                reader.send(bars,0,ID,a);
                assertEquals(Status.STORED,observe(input));
                reader.positions(1,0);
                reader.send(bars,1,B,b);
                assertEquals(Status.EXCLUDED,observe(input));
                reader.positions(2,0);
                feed.counts(1,0,1);
                reader.send(bars,2,VIX,c);
                assertEquals(Status.STORED,observe(input));
                reader.positions(3,0);
                reader.send(bars,3,D,bar(D,237));
                reader.send(bars,4,VIX,c);
                assertEquals(Status.UNAUTHORIZED,observe(input));
            }
            reader.positions(3,0);
            feed.counts(2,0,2);
            excludedOffsets(bars,"1");
            var before=cut(Instant.now());
            var original=feed.reopen().history(feed.stream,subject(nifty),before).getFirst();
            var firstVix=feed.reopen().history(feed.stream,subject(vix),before).getFirst();
            assertTrue(original.observation().isPresent());
            assertTrue(firstVix.observation().isPresent());
            assertNotEquals(original.revision(),firstVix.revision());

            try (var restart=reader.open(bars)) {
                assertEquals(Status.UNAUTHORIZED,observe(restart));
                reader.positions(3,0);
                exclude(bars,D,237);
                // Kafka may return the held record and the queued duplicate in separate polls.
                var resumed=observe(restart);
                if (resumed==Status.EXCLUDED) {
                    reader.positions(4,0);
                    resumed=observe(restart);
                }
                assertEquals(Status.STORED,resumed);
            }
            reader.positions(5,0);
            feed.counts(2,0,3);
            excludedOffsets(bars,"1,3");
            assertEquals(List.of(firstVix),feed.reopen().history(feed.stream,subject(vix),cut(Instant.now())));

            var correction=fixture("change1");
            reader.send(changes,0,ID,correction);
            try (var input=reader.open(changes)) {
                assertEquals(Status.STORED,observe(input));
            }
            reader.positions(5,1);
            feed.counts(3,0,4);
            var history=feed.reopen().history(feed.stream,subject(nifty),cut(Instant.now()));
            assertEquals(2,history.size());
            assertEquals(original,history.getFirst());
            var corrected=history.getLast().observation().orElseThrow();
            assertEquals(original.revision(),corrected.claim().predecessor().orElseThrow().revisionId().key());
            assertEquals("124",((Observation.MarketValue)corrected.value().orElseThrow()).value().toPlainString());
            assertEquals(List.of(original),feed.reopen().history(feed.stream,subject(nifty),before).stream()
                    .filter(entry -> entry.observation().isPresent()).toList());

            try (var input=reader.open(bars)) {
                reader.send(bars,5,ID,a);
                assertEquals(Status.STORED,observe(input));
                reader.positions(6,1);
                assertEquals(history,feed.reopen().history(feed.stream,subject(nifty),cut(Instant.now())));
                reader.send(bars,6,B,new String(b,StandardCharsets.UTF_8).replace("invented-node","foreign-node")
                        .getBytes(StandardCharsets.UTF_8));
                assertBlocked(observe(input));
            }
            reader.positions(6,1);
            feed.counts(3,0,5);
            excludedOffsets(bars,"1,3");

            reader.send(changes,1,ID,correction);
            try (var input=reader.open(changes)) {
                sql("UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='"+changes.subscription()+"'");
                assertEquals(Status.UNAUTHORIZED,observe(input));
                reader.positions(6,1);
                var replacement=new GlobalMarketOfflineMapper.Instrument(ID.toString(),feed.session.venue(),feed.session.calendarVersion(),
                        GlobalMarketOfflineMapper.Basis.CASH_INDEX,Observation.Unit.INDEX_POINTS,Optional.empty(),"replacement-pin");
                var current=new BrokerBinding(ID,nifty.token(),nifty.segment(),feed.session,replacement,nifty.dataset(),nifty.effective(),
                        nifty.provider(),nifty.sourceInstance(),nifty.underlying(),nifty.origin());
                assertNotEquals(nifty.reference(),current.reference());
                include(changes,current);
                assertBlocked(observe(input));
            }
            reader.positions(6,1);
            feed.counts(3,0,5);
            assertEquals(history,feed.reopen().history(feed.stream,subject(nifty),cut(Instant.now())));
            assertEquals(List.of(firstVix),feed.reopen().history(feed.stream,subject(vix),cut(Instant.now())));
        }
    }

    private static void assertBlocked(Status status) {
        assertTrue(status==Status.UNAUTHORIZED || status==Status.UNQUALIFIED || status==Status.CONTRADICTORY,
                () -> "Expected binding rejection, got "+status);
    }

    private static BrokerPin subscribe(Admin admin,Feed feed,String topic) throws Exception {
        if (!admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(topic)) {
            admin.createTopics(List.of(new NewTopic(topic,3,(short)1))).all().get(10,TimeUnit.SECONDS);
        }
        var description=admin.describeTopics(List.of(topic)).allTopicNames().get(10,TimeUnit.SECONDS).get(topic);
        if (description.partitions().size()==2) {
            admin.createPartitions(Map.of(topic,NewPartitions.increaseTo(3))).all().get(10,TimeUnit.SECONDS);
        } else {
            assertEquals(3,description.partitions().size(),topic);
        }
        var partition=new TopicPartition(topic,PARTITION);
        var latest=admin.listOffsets(Map.of(partition,OffsetSpec.latest())).partitionResult(partition).get(10,TimeUnit.SECONDS);
        assertEquals(0L,latest.offset(),"Mixed fixture requires a fresh "+partition);
        var pin=new BrokerPin(UUID.randomUUID(),admin.describeCluster().clusterId().get(10,TimeUnit.SECONDS),
                description.topicId().toString(),topic,PARTITION);
        sql("""
                INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',%d,0,clock_timestamp()+interval '10 minutes',NULL)
                """.formatted(pin.subscription(),feed.stream.id(),pin.cluster(),pin.topicId(),topic,PARTITION));
        return pin;
    }

    private static void include(BrokerPin pin,BrokerBinding binding) throws Exception {
        scope(pin,binding.canonical(),binding.token(),"INCLUDED",binding.reference());
    }

    private static void exclude(BrokerPin pin,UUID id,long token) throws Exception {
        scope(pin,id,token,"EXCLUDED",MbdcInput.exclusionReference("invented-node"));
    }

    private static void scope(BrokerPin pin,UUID id,long token,String disposition,String reference) throws Exception {
        sql("""
                SET ROLE gmie_ops_rights;
                INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                    effective_from,effective_to,known_at,ends_at,authority_ref)
                VALUES('%s','%s','KITE','%s',%d,'%s','%s','%s',clock_timestamp(),clock_timestamp()+interval '10 minutes','%s')
                """.formatted(UUID.randomUUID(),pin.subscription(),id,token,disposition,OPEN,CLOSE,reference));
    }

    private static void excludedOffsets(BrokerPin pin,String offsets) throws Exception {
        sql("""
                DO $$ BEGIN
                  IF ARRAY(SELECT source_offset FROM mbdc_cursor_disposition WHERE subscription='%s' ORDER BY source_offset)
                    <> ARRAY[%s]::bigint[] THEN RAISE EXCEPTION 'Unexpected excluded offsets'; END IF;
                END $$;
                """.formatted(pin.subscription(),offsets));
    }

    private static byte[] bar(UUID id,long token) throws Exception {
        return new String(fixture("bar"),StandardCharsets.UTF_8).replace(ID.toString(),id.toString())
                .replace(new UUID(123,0).toString(),new UUID(123,token).toString())
                .replace("\"instrumentToken\":234","\"instrumentToken\":"+token).getBytes(StandardCharsets.UTF_8);
    }

    private static ObservationIdentity.Id subject(BrokerBinding binding) {
        var end=OPEN.plusSeconds(300);
        var key=ObservationIdentity.versionedSourceKey("mbdc-candle-v1",binding.canonical().toString(),Long.toString(binding.token()),
                "FIVE_MINUTE",OPEN.toString(),end.toString());
        var nativeKey=new GlobalMarketOfflineMapper.NativeBinding(binding.instrument(),binding.session(),
                GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE,UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString(),
                Optional.of(new GlobalMarketOfflineMapper.Candle(OPEN,end)));
        return new ObservationIdentity.Scope(binding.dataset(),ObservationIdentity.Namespace.LIVE)
                .id(ObservationIdentity.Kind.LOGICAL_OBSERVATION,nativeKey.subject());
    }
}
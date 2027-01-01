package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.zerored.gmie.source.global.GlobalSession;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcProductionContractPostgresTest {
    private static final String FIXTURE="GMIE_OPS_IT_PRODUCTION_";
    private static final String TOPIC="marketdata.candles.5m";

    @Test
    void authenticatedCalendarAndFinalizedCandleReachTheLiveJournalOnlyWithIndependentScope(@TempDir Path directory) throws Exception {
        var installation=UUID.fromString(System.getenv(FIXTURE+"MARKER"));
        OperationalRepository.migrate(db("migrator",FIXTURE),installation,OperationalRepository.Environment.PRODUCTION);
        var repository=OperationalRepository.open(db("runtime",FIXTURE),installation,OperationalRepository.Environment.PRODUCTION);
        var journal=new OperationalEvidenceJournal(repository,Clock.systemUTC());
        var upstream=new SourceCatalog.ProviderId(SourceCatalog.Family.MBDC,"MBDC");
        var calendar=stream(upstream,"verified-calendar",SourceCatalog.Category.PUBLICATION,SourceCatalog.Route.OFFICIAL_PUBLICATION,
                SourceCatalog.Capability.PUBLICATION,"mbdc-calendar-v1");
        var market=stream(upstream,"mbdc-nifty-candle-v2",SourceCatalog.Category.MARKET,SourceCatalog.Route.STREAM,
                SourceCatalog.Capability.STREAM,GlobalMarketOfflineMapper.SCHEMA);
        var date=LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(2);
        var open=date.atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().plus(Duration.ofHours(9));
        var end=open.plus(Duration.ofHours(6));
        var knownBy=Instant.now().minusSeconds(2);
        var credential="invented-calendar-service-bearer";
        var received=new AtomicInteger();
        var tls=localTls(directory);
        var server=HttpsServer.create(new InetSocketAddress("127.0.0.1",0),1);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/api/v1/calendar/evidence/NSE_EQUITY/sessions",exchange -> {
            try (exchange) {
                received.incrementAndGet();
                if (!("Bearer "+credential).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !exchange.getRequestURI().getRawQuery().equals("endDate="+date+"&knownBy="+knownBy+"&count=1")) {
                    exchange.sendResponseHeaders(403,-1);
                    return;
                }
                String day="""
                        {"evidenceId":"%s","date":"%s","type":"REGULAR","start":"%s","end":"%s",
                         "sourceReference":"invented-calendar-reference","publishedAt":null,"recordedAt":"%s"}
                        """.formatted(UUID.randomUUID(),date,open,end,knownBy.minusSeconds(30));
                var body="""
                        {"status":"COMPLETE","segment":"NSE_EQUITY","endDate":"%s","knownBy":"%s",
                         "sessions":[%s],"coveredDays":[%s]}
                        """.formatted(date,knownBy,day,day).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        MbdcInput.CalendarResult verified;
        try (var http=new MbdcCalendarInput(journal, ignored -> Optional.of(credential), Clock.systemUTC(), tls)) {
            var origin=URI.create("https://127.0.0.1:"+server.getAddress().getPort());
            var route=new MbdcCalendarInput.Route(origin,MbdcInput.Segment.NSE_EQUITY,"nifty","invented-nse","invented-cal-v1",
                    calendar,"invented-credential");
            assertTrue(http.fetch(route,date,knownBy,1).isEmpty());
            assertEquals(0,received.get(),"A missing route grant must produce no HTTP request");
            sql("""
                    SET ROLE gmie_ops_authorizer;
                    INSERT INTO mbdc_calendar_permission(stream_id,segment,origin,calendar,venue,version,authority_ref,starts_at,ends_at)
                      VALUES('%s','NSE_EQUITY','%s','nifty','invented-nse','invented-cal-v1','invented-authority',
                        clock_timestamp(),clock_timestamp()+interval '10 minutes')
                    """.formatted(calendar.id(),origin));
            verified=http.fetch(route,date,knownBy,1).orElseThrow();
            assertEquals(1,received.get());
            var proof=verified.proof().claim().revision();
            assertEquals(Namespace.LIVE,proof.scope().namespace());
            assertTrue(journal.history(calendar,proof.logicalId(),cut(knownBy)).getFirst().observation().isEmpty());
            assertTrue(journal.history(calendar,proof.logicalId(),cut(Instant.now())).getFirst().observation().isPresent());
            sql("UPDATE mbdc_calendar_permission SET revoked_at=clock_timestamp() WHERE stream_id='"+calendar.id()+"'");
            assertTrue(http.fetch(route,date,knownBy,1).isEmpty());
            assertEquals(1,received.get(),"Revocation must prevent a second request");
        } finally {
            server.stop(0);
        }
        var session=verified.calendar().sessions().getFirst();
        var canonical=UUID.randomUUID();
        long token=234;
        var instrument=new GlobalMarketOfflineMapper.Instrument(canonical.toString(),session.venue(),session.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX,Observation.Unit.INDEX_POINTS,Optional.empty(),"invented-canonical-pin");
        var binding=new MbdcInput.BrokerBinding(canonical,token,MbdcInput.Segment.NSE_EQUITY,session,instrument,market.dataset().id(),
                session.window().orElseThrow(),"KITE","invented-mbdc-process",DomesticAuthority.Underlying.NIFTY_50,
                ContextModel.MarketOrigin.S1_NIFTY_SPOT);
        var mapper=GlobalMarketOfflineMapper.mbdc(market.dataset(),Map.of(canonical.toString(),instrument),Map.of(session.id(),session));
        String wireAddress="127.0.0.1:"+System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
        String brokerSecret=System.getenv("GMIE_FIXTURE_BROKER_SECRET");
        var trust=Path.of(System.getenv("GMIE_FIXTURE_BROKER_TLS_CA"));
        var policy=new MbdcBrokerInput.TlsPolicy(List.of(wireAddress),Set.of(wireAddress),trust,"KITE",MbdcBrokerInput.Authentication.PLAIN);
        var kafka=Map.<String,Object>of("bootstrap.servers",wireAddress,"security.protocol","SASL_SSL",
                "ssl.endpoint.identification.algorithm","https","ssl.truststore.location",trust.toString(),"ssl.truststore.type","PEM",
                "sasl.mechanism","PLAIN","sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password="+brokerSecret+";");
        try (var admin=Admin.create(kafka); var producer=new KafkaProducer<>(kafka,new StringSerializer(),new ByteArraySerializer())) {
            if (!admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(TOPIC)) {
                admin.createTopics(List.of(new NewTopic(TOPIC,2,(short)1))).all().get(30,TimeUnit.SECONDS);
            }
            var pin=new OperationalEvidenceJournal.BrokerPin(UUID.randomUUID(),admin.describeCluster().clusterId().get(6,TimeUnit.SECONDS),
                    admin.describeTopics(List.of(TOPIC)).allTopicNames().get(6,TimeUnit.SECONDS).get(TOPIC).topicId().toString(),TOPIC,0);
            sql("""
                    INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',0,0,clock_timestamp()+interval '10 minutes',NULL)
                    """.formatted(pin.subscription(),market.id(),pin.cluster(),pin.topicId(),TOPIC));
            var before=Instant.now();
            var candle=open.plusSeconds(300);
            var wire=candle(canonical,token,open,candle);
            producer.send(record(TOPIC,canonical,wire)).get(10,TimeUnit.SECONDS);
            var owners=new MbdcReplayPostgresTest.Owners();
            try (var denied=MbdcBrokerInput.authenticated(owners.bind(journal,pin),market,pin,policy,"gmie_fixture",brokerSecret,binding,mapper,Clock.systemUTC())) {
                assertEquals(MbdcBrokerInput.Status.UNAUTHORIZED,observe(denied));
                assertEquals(0L,journal.nextPosition(market,pin).orElseThrow());
            }
            sql("""
                    SET ROLE gmie_ops_rights;
                    INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                        effective_from,effective_to,ends_at,authority_ref)
                    VALUES('%s','%s','KITE','%s',%d,'INCLUDED','%s','%s',clock_timestamp()+interval '10 minutes','%s')
                    """.formatted(UUID.randomUUID(),pin.subscription(),canonical,token,open,end,binding.reference()));
            try (var qualified=MbdcBrokerInput.authenticated(owners.bind(journal,pin),market,pin,policy,"gmie_fixture",brokerSecret,binding,mapper,Clock.systemUTC())) {
                assertEquals(MbdcBrokerInput.Status.STORED,observe(qualified));
                assertEquals(1L,journal.nextPosition(market,pin).orElseThrow());
            }
            var at=Instant.now();
            var claim=MbdcInput.acceptedBroker(wire,new MbdcInput.Delivery(MbdcInput.DeliveryLane.AUTHENTICATED_BROKER,
                    "KITE",TOPIC,canonical.toString(),0,0),binding,new MbdcInput.Arrival("reference",at,at,at,at,
                    TemporalEvidence.Origin.CONTEMPORANEOUS),mapper,Optional.empty()).fact().orElseThrow().claim().revision();
            assertEquals(Namespace.LIVE,claim.scope().namespace());
            assertTrue(journal.history(market,claim.logicalId(),cut(before)).getFirst().observation().isEmpty());
            var fact=journal.history(market,claim.logicalId(),cut(Instant.now())).getFirst().observation().orElseThrow();
            assertEquals(Observation.Role.OVERNIGHT,fact.role());
            assertEquals(candle,fact.temporal().clocks().get(TemporalEvidence.Field.CANDLE_END).bounds().orElseThrow().latest());
            sql("UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='"+pin.subscription()+"'");
            producer.send(record(TOPIC,canonical,wire)).get(10,TimeUnit.SECONDS);
            try (var restart=MbdcBrokerInput.authenticated(owners.bind(journal,pin),market,pin,policy,"gmie_fixture",brokerSecret,binding,mapper,Clock.systemUTC())) {
                assertEquals(MbdcBrokerInput.Status.UNAUTHORIZED,observe(restart));
                assertEquals(1L,journal.nextPosition(market,pin).orElseThrow());
            }
        }
    }

    static ProducerRecord<String,byte[]> record(String topic,UUID id,byte[] value) {
        var record = new ProducerRecord<>(topic,0,id.toString(),value);
        if (!topic.equals("marketdata.ticks.normalized")) {
            record.headers().add("mbdc-candle-scope","UNVERIFIED_V1".getBytes(StandardCharsets.US_ASCII));
        }
        return record;
    }

    static byte[] fixture(String name) throws Exception {
        try (var input = MbdcProductionContractPostgresTest.class.getResourceAsStream("/mbdc/"+name+".json")) {
            return input.readAllBytes();
        }
    }

    @Test void missingThenRecoveredParentAcrossReadersAndSubscriptionExpiry() throws Exception {
        var installation = UUID.fromString(System.getenv(FIXTURE+"MARKER"));
        OperationalRepository.migrate(db("migrator",FIXTURE),installation,OperationalRepository.Environment.PRODUCTION);
        var stream = stream(new SourceCatalog.ProviderId(SourceCatalog.Family.MBDC,"MBDC"),"recovery-v2",
                SourceCatalog.Category.MARKET,SourceCatalog.Route.STREAM,SourceCatalog.Capability.STREAM,GlobalMarketOfflineMapper.SCHEMA);
        var start = Instant.parse("2026-01-07T04:00:00Z");
        var window = new TemporalEvidence.Window(start,start.plusSeconds(900));
        var session = new GlobalSession("test","venue","calendar",ZoneId.of("Asia/Kolkata"),LocalDate.of(2026,1,7),
                GlobalSession.Segment.REGULAR,Optional.of(window));
        var id = new UUID(123,99);
        var instrument = new GlobalMarketOfflineMapper.Instrument(id.toString(),session.venue(),session.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX,Observation.Unit.INDEX_POINTS,Optional.empty(),"test-pin");
        var mapper = GlobalMarketOfflineMapper.mbdc(stream.dataset(),Map.of(id.toString(),instrument),Map.of(session.id(),session));
        var ticks = "marketdata.ticks.normalized";
        var changes = "marketdata.candles.corrected";
        String wireAddress="127.0.0.1:"+System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
        String brokerSecret=System.getenv("GMIE_FIXTURE_BROKER_SECRET");
        var trust=Path.of(System.getenv("GMIE_FIXTURE_BROKER_TLS_CA"));
        var policy=new MbdcBrokerInput.TlsPolicy(List.of(wireAddress),Set.of(wireAddress),trust,"KITE",MbdcBrokerInput.Authentication.PLAIN);
        var kafka=Map.<String,Object>of("bootstrap.servers",wireAddress,"security.protocol","SASL_SSL",
                "ssl.endpoint.identification.algorithm","https","ssl.truststore.location",trust.toString(),"ssl.truststore.type","PEM",
                "sasl.mechanism","PLAIN","sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password="+brokerSecret+";");
        try (var admin=Admin.create(kafka); var producer=new KafkaProducer<>(kafka,new StringSerializer(),new ByteArraySerializer())) {
            // Dedicated production-shaped fixture database. Other fixture tests may share a topic name
            // on partition zero. Use independent pinned partitions and never reset their offsets.
            var pins = new java.util.HashMap<String,OperationalEvidenceJournal.BrokerPin>();
            var bindings = new java.util.HashMap<String,MbdcInput.BrokerBinding>();
            var other = UUID.randomUUID();
            for (var topic : List.of(TOPIC,changes,ticks)) {
                if (!admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(topic)) {
                    admin.createTopics(List.of(new NewTopic(topic,2,(short)1))).all().get(10,TimeUnit.SECONDS);
                }
                var pin = new OperationalEvidenceJournal.BrokerPin(UUID.randomUUID(),admin.describeCluster().clusterId().get(10,TimeUnit.SECONDS),
                        admin.describeTopics(List.of(topic)).allTopicNames().get(10,TimeUnit.SECONDS).get(topic).topicId().toString(),topic,1);
                pins.put(topic,pin);
                var binding = new MbdcInput.BrokerBinding(id,234,MbdcInput.Segment.NSE_EQUITY,session,instrument,
                        stream.dataset().id(),window,"KITE",topic.equals(ticks) ? "invented-node/kite/accepted-live-v1" : "invented-node",
                        DomesticAuthority.Underlying.NIFTY_50,ContextModel.MarketOrigin.S1_NIFTY_SPOT,
                        topic.equals(ticks) ? MbdcReplayPostgresTest.CAPTURES : Set.of(),topic.equals(ticks));
                bindings.put(topic,binding);
                sql("""
                        BEGIN;
                        INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',1,0,clock_timestamp()+interval '10 minutes',NULL);
                        SET ROLE gmie_ops_rights;
                        INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                            effective_from,effective_to,ends_at,authority_ref)
                        VALUES('%s','%s','KITE','%s',234,'INCLUDED','%s','%s',clock_timestamp()+interval '10 minutes','%s'),
                              ('%s','%s','KITE','%s',235,'EXCLUDED','%s','%s',clock_timestamp()+interval '10 minutes','%s');
                        COMMIT;
                        """.formatted(pin.subscription(),stream.id(),pin.cluster(),pin.topicId(),topic,
                            UUID.randomUUID(),pin.subscription(),id,start,window.until(),binding.reference(),
                            UUID.randomUUID(),pin.subscription(),other,start,window.until(),MbdcInput.exclusionReference(binding.sourceInstance())));
            }
            class Reader {
                final MbdcReplayPostgresTest.Owners owners=new MbdcReplayPostgresTest.Owners();
                OperationalEvidenceJournal reopen() {
                    return new OperationalEvidenceJournal(OperationalRepository.open(db("runtime",FIXTURE),installation,
                            OperationalRepository.Environment.PRODUCTION),Clock.systemUTC());
                }
                void send(String topic,String name,boolean excluded) throws Exception {
                    var body = fixture(name);
                    if (excluded) body = new String(body,StandardCharsets.UTF_8).replace(id.toString(),other.toString())
                            .replace("234,","235,").getBytes(StandardCharsets.UTF_8);
                    var source = record(topic,excluded ? other : id,body);
                    producer.send(new ProducerRecord<>(topic,1,source.key(),body,source.headers())).get(10,TimeUnit.SECONDS);
                }
                void check(String topic, MbdcBrokerInput.Status expected, long next) {
                    var journal = reopen();
                    try (var input = MbdcBrokerInput.authenticated(owners.bind(journal,pins.get(topic)),stream,pins.get(topic),policy,
                            "gmie_fixture",brokerSecret,bindings.get(topic),mapper,Clock.systemUTC())) {
                        assertEquals(expected,observe(input),topic);
                        assertEquals(next,journal.nextPosition(stream,pins.get(topic)).orElseThrow());
                    }
                }
            }
            var reader = new Reader();
            reader.send(ticks,"live",false);
            reader.check(ticks,MbdcBrokerInput.Status.STORED,1);
            reader.send(ticks,"live",false);
            reader.check(ticks,MbdcBrokerInput.Status.STORED,2);
            reader.send(ticks,"identified",false);
            reader.check(ticks,MbdcBrokerInput.Status.STORED,3);
            var repeated = new String(fixture("identified"),StandardCharsets.UTF_8)
                    .replace("000000000009","000000000010").getBytes(StandardCharsets.UTF_8);
            producer.send(new ProducerRecord<>(ticks,1,id.toString(),repeated)).get(10,TimeUnit.SECONDS);
            reader.check(ticks,MbdcBrokerInput.Status.STORED,4);
            reader.send(ticks,"replay",false);
            reader.check(ticks,MbdcBrokerInput.Status.UNQUALIFIED,4);
            reader.send(changes,"change1",true);
            reader.check(changes,MbdcBrokerInput.Status.EXCLUDED,1);
            reader.send(changes,"change1",false);
            reader.check(changes,MbdcBrokerInput.Status.MISSING_PREDECESSOR,1);
            reader.send(TOPIC,"bar",true);
            reader.check(TOPIC,MbdcBrokerInput.Status.EXCLUDED,1);
            reader.send(TOPIC,"bar",false);
            reader.check(TOPIC,MbdcBrokerInput.Status.STORED,2);
            var originalCut = Instant.now();
            reader.check(changes,MbdcBrokerInput.Status.STORED,2);
            reader.send(changes,"change1",false);
            reader.check(changes,MbdcBrokerInput.Status.STORED,3);
            reader.send(changes,"change2",false);
            reader.check(changes,MbdcBrokerInput.Status.STORED,4);
            var pin = pins.get(changes);
            var journal = reader.reopen();
            var scope = new com.zerored.gmie.evidence.ObservationIdentity.Scope(stream.dataset().id(),Namespace.LIVE);
            var tickId = new GlobalMarketOfflineMapper.NativeBinding(instrument,session,GlobalMarketOfflineMapper.Category.QUOTE,
                    new UUID(123,7).toString(),Optional.empty()).subject();
            var tick = journal.history(stream,scope.id(com.zerored.gmie.evidence.ObservationIdentity.Kind.LOGICAL_OBSERVATION,tickId),
                    cut(Instant.now())).getFirst().observation().orElseThrow();
            assertEquals("123.123456789012345",((Observation.MarketValue)tick.value().orElseThrow()).value().toPlainString());
            var capture = "v1:KITE:00000000-0000-007b-0000-000000000385:12:3:0";
            var captureId = new GlobalMarketOfflineMapper.NativeBinding(instrument,session,GlobalMarketOfflineMapper.Category.QUOTE,
                    UUID.nameUUIDFromBytes(capture.getBytes(StandardCharsets.US_ASCII)).toString(),Optional.empty()).subject();
            var packet = journal.history(stream,scope.id(com.zerored.gmie.evidence.ObservationIdentity.Kind.LOGICAL_OBSERVATION,captureId),
                    cut(Instant.now()));
            assertEquals(1,packet.size());
            assertEquals(capture,packet.getFirst().observation().orElseThrow().claim().revision().sourceEdition());
            var key = com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("mbdc-candle-v1",id.toString(),
                    "234","FIVE_MINUTE",start.toString(),start.plusSeconds(300).toString());
            var nativeKey = new GlobalMarketOfflineMapper.NativeBinding(instrument,session,
                    GlobalMarketOfflineMapper.Category.COMPLETED_CANDLE_CLOSE,UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString(),
                    Optional.of(new GlobalMarketOfflineMapper.Candle(start,start.plusSeconds(300))));
            var logical = scope.id(com.zerored.gmie.evidence.ObservationIdentity.Kind.LOGICAL_OBSERVATION,nativeKey.subject());
            assertEquals(1,journal.history(stream,logical,cut(originalCut)).stream().filter(e->e.observation().isPresent()).count());
            var history = journal.history(stream,logical,cut(Instant.now()));
            assertEquals(3,history.size());
            for (int i=0;i<3;i++) {
                var fact = history.get(i).observation().orElseThrow();
                assertEquals(Integer.toString(123+i),((Observation.MarketValue)fact.value().orElseThrow()).value().toPlainString());
                if (i>0) assertEquals(history.get(i-1).revision(),fact.claim().predecessor().orElseThrow().revisionId().key());
            }
            // The same bar is no longer admissible once a second authority contradicts the inclusion.
            var finalPin = pins.get(TOPIC);
            reader.send(TOPIC,"bar",false);
            sql("""
                    SET ROLE gmie_ops_rights;
                    INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                        effective_from,effective_to,ends_at,authority_ref)
                    VALUES('%s','%s','KITE','%s',234,'EXCLUDED','%s','%s',clock_timestamp()+interval '10 minutes','other');
                    """.formatted(UUID.randomUUID(),finalPin.subscription(),id,start,window.until()));
            reader.check(TOPIC,MbdcBrokerInput.Status.CONTRADICTORY,2);
            sql("UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='"+finalPin.subscription()+"'");
            reader.check(TOPIC,MbdcBrokerInput.Status.UNAUTHORIZED,2);

            // New, exclusive fixture topic. Refuse any preexisting topic and only truncate the two
            // invented offsets acknowledged here. Partition zero and all shared topics remain untouched.
            String lost = "marketdata.candles.1m";
            admin.createTopics(List.of(new NewTopic(lost,2,(short)1))).all().get(10,TimeUnit.SECONDS);
            var created = admin.describeTopics(List.of(lost)).allTopicNames().get(10,TimeUnit.SECONDS).get(lost);
            var lossPin = new OperationalEvidenceJournal.BrokerPin(UUID.randomUUID(),pin.cluster(),created.topicId().toString(),lost,1);
            pins.put(lost,lossPin);
            bindings.put(lost,bindings.get(TOPIC));
            sql("""
                    INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',1,1,clock_timestamp()+interval '10 minutes',NULL)
                    """.formatted(lossPin.subscription(),stream.id(),lossPin.cluster(),lossPin.topicId(),lost));
            reader.check(lost,MbdcBrokerInput.Status.GAP,1);
            for (long i=0; i<2; i++) {
                assertEquals(i,producer.send(new ProducerRecord<>(lost,1,id.toString(),new byte[]{0})).get(10,TimeUnit.SECONDS).offset());
            }
            reader.check(lost,MbdcBrokerInput.Status.GAP,1);
            assertEquals(created.topicId(),admin.describeTopics(List.of(lost)).allTopicNames().get(10,TimeUnit.SECONDS).get(lost).topicId());
            var partition = new org.apache.kafka.common.TopicPartition(lost,1);
            var truncation = org.apache.kafka.clients.admin.RecordsToDelete.beforeOffset(2);
            admin.deleteRecords(Map.of(partition,truncation)).all().get(10,TimeUnit.SECONDS);
            reader.check(lost,MbdcBrokerInput.Status.RETENTION_LOST,1);

            sql("UPDATE mbdc_subscription SET position_grant_ends=clock_timestamp() WHERE id='"+pin.subscription()+"'");
            OperationalRepository.purgeSubscription(db("janitor",FIXTURE),installation,OperationalRepository.Environment.PRODUCTION,pin.subscription());
            assertTrue(reader.reopen().nextPosition(stream,pin).isEmpty());
            sql("""
                    DO $$ BEGIN
                      IF EXISTS(SELECT 1 FROM mbdc_position WHERE subscription='%1$s')
                        OR EXISTS(SELECT 1 FROM mbdc_delivery WHERE subscription='%1$s')
                        OR EXISTS(SELECT 1 FROM mbdc_cursor_disposition WHERE subscription='%1$s')
                        THEN RAISE EXCEPTION 'Expired broker metadata'; END IF;
                    END $$;
                    """.formatted(pin.subscription()));
        }
    }

    static MbdcBrokerInput.Status observe(MbdcBrokerInput broker) {
        var deadline=System.nanoTime()+Duration.ofSeconds(8).toNanos();
        MbdcBrokerInput.Status status;
        do status=broker.poll(Duration.ofMillis(600)); while(status==MbdcBrokerInput.Status.IDLE && System.nanoTime()<deadline);
        return status;
    }

    static byte[] candle(UUID canonical,long token,Instant start,Instant end) {
        return """
                {"metadata":{"eventId":"%s","eventType":"CANDLE_FIVE_MINUTE","schemaVersion":1,
                    "canonicalInstrumentId":"%s","instrumentToken":%d,"timestamp":"%s","sourceInstanceId":"invented-mbdc-process"},
                 "payload":{"instrumentToken":%d,"timeFrame":"FIVE_MINUTE","bucketStartTime":"%s","bucketEndTime":"%s",
                    "generatedAt":"%s","open":120,"high":124,"low":118,"close":123,"volume":100,"tickCount":4,
                    "openInterest":null,"isClosed":true,"isSynthetic":false}}
                """.formatted(UUID.randomUUID(),canonical,token,end.plusSeconds(2),token,start,end,end.plusSeconds(1))
                .getBytes(StandardCharsets.UTF_8);
    }

    static OperationalEvidenceJournal.Stream stream(SourceCatalog.ProviderId source, String name, SourceCatalog.Category category,
            SourceCatalog.Route route, SourceCatalog.Capability capability, String schema) throws Exception {
        var dataset=new SourceCatalog.Dataset(new SourceCatalog.DatasetId(source,name),route,Set.of(capability),Set.of(category),
                SourceCatalog.Qualification.CONDITIONAL,schema,"invented-stream-rights");
        var stream=new OperationalEvidenceJournal.Stream(UUID.randomUUID(),dataset,category,Namespace.LIVE);
        sql("""
                INSERT INTO evidence_stream VALUES('%1$s','MBDC','MBDC','%2$s','%3$s','%4$s','%5$s','invented-stream-rights','LIVE');
                SET ROLE gmie_ops_rights;
                INSERT INTO evidence_permission VALUES('%1$s','%6$s',clock_timestamp(),clock_timestamp()+interval '10 minutes',
                  NULL,true,true,true,true,600)
                """.formatted(stream.id(),name,route,category,schema,UUID.randomUUID()));
        return stream;
    }

    private static SSLContext localTls(Path directory) throws Exception {
        var key=directory.resolve("calendar.p12");
        String password=UUID.randomUUID().toString();
        var tool=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"keytool.exe":"keytool");
        var process=new ProcessBuilder(tool.toString(),"-genkeypair","-alias","fixture","-keyalg","EC","-dname","CN=localhost",
                "-ext","SAN=IP:127.0.0.1","-validity","1","-storetype","PKCS12","-keystore",key.toString(),"-storepass",password)
                .redirectErrorStream(true).start();
        assertTrue(process.waitFor(15,TimeUnit.SECONDS));
        assertEquals(0,process.exitValue());
        var store=KeyStore.getInstance(key.toFile(),password.toCharArray());
        var keys=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store,password.toCharArray());
        var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var tls=SSLContext.getInstance("TLS");
        tls.init(keys.getKeyManagers(),trust.getTrustManagers(),null);
        return tls;
    }

    static TemporalEvidence.Cut cut(Instant at) {
        return new TemporalEvidence.Cut(at,at,TemporalEvidence.Mode.LIVE,TemporalEvidence.Use.KNOWN_CONTEXT,Optional.empty());
    }

    static void sql(String command) throws Exception { admin(command,FIXTURE); }
}

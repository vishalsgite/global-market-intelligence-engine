package com.zerored.gmie.integration;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.verification.OperationalCohortFixture.Provision;
import java.nio.charset.StandardCharsets;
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
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;

public final class MbdcBrokerFixture {
    private static final String TOPIC = "marketdata.ticks.normalized";
    private static final Duration WAIT = Duration.ofMillis(500);

    public static void run(OperationalRepository repository, Provision provision) throws Exception {
        var bootstrap = "127.0.0.1:" + System.getenv("GMIE_FIXTURE_BROKER_PORT");
        var invented = System.getenv("GMIE_FIXTURE_BROKER_SECRET");
        assertTrue(bootstrap.matches("127\\.0\\.0\\.1:[0-9]{1,5}") && invented.matches("[a-f0-9]{32}"));
        var jaas = "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password=" + invented + ";";
        Map<String, Object> config = Map.of("bootstrap.servers", bootstrap, "security.protocol", "SASL_PLAINTEXT",
                "sasl.mechanism", "PLAIN", "sasl.jaas.config", jaas, "request.timeout.ms", "5000");
        try (var admin = Admin.create(config); var producer = new KafkaProducer<>(config, new StringSerializer(), new ByteArraySerializer())) {
            if (!admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(TOPIC)) {
                admin.createTopics(List.of(new NewTopic(TOPIC, 2, (short)1))).all().get(40, TimeUnit.SECONDS);
            }
            var cluster = admin.describeCluster().clusterId().get(10, TimeUnit.SECONDS);
            var topicId = admin.describeTopics(List.of(TOPIC)).allTopicNames().get(10, TimeUnit.SECONDS).get(TOPIC).topicId().toString();
            var scope = bind(provision, cluster, topicId);
            var observation = new AtomicReference<Observation.RevisionRef>();
            MbdcBrokerInput.Decoder decoder = (wire, delivery, received) -> scope.ingress().receive(scope.credential(), wire, delivery, scope.canonical(),
                    new MbdcInput.Arrival("invented-broker-receipt", received, received, received, received), Optional.empty())
                    .market().flatMap(MbdcInput.Market::fact).map(fact -> {
                        observation.set(fact.claim().revision());
                        return fact;
                    });
            var database = new OperationalEvidenceJournal(repository, Clock.systemUTC());
            var beforeKafka = Instant.now();
            var observed = Instant.now().minusSeconds(5);
            var wire = payload(scope.canonical(), observed);
            var key = scope.canonical().toString();
            assertEquals(0, producer.send(new ProducerRecord<>(TOPIC, 0, key, wire)).get(10, TimeUnit.SECONDS).offset());
            assertEquals(1, producer.send(new ProducerRecord<>(TOPIC, 0, key, wire)).get(10, TimeUnit.SECONDS).offset());
            try (var consumer = MbdcBrokerInput.verification(database, scope.stream(), scope.pin(), bootstrap, jaas, decoder, Clock.systemUTC())) {
                awaitPosition(consumer, database, scope, 2);
            }
            var ref = observation.get();
            assertNotNull(ref);
            assertEquals(OperationalEvidenceJournal.Disposition.LATER,
                    database.history(scope.stream(), ref.logicalId(), cut(beforeKafka)).getFirst().disposition());
            var read = database.history(scope.stream(), ref.logicalId(), cut(Instant.now()));
            assertEquals(1, read.size(), "Repeated broker deliveries must keep one economic observation");
            assertEquals(ref, read.getFirst().observation().orElseThrow().claim().revision());
            assertEquals(observed, read.getFirst().observation().orElseThrow().temporal().clocks()
                    .get(TemporalEvidence.Field.PROVIDER_OBSERVATION).bounds().orElseThrow().earliest());
            assertTrue(read.getFirst().visible().orElseThrow().isAfter(beforeKafka));
            var excluded = UUID.randomUUID();
            provision.sql("""
                    SET ROLE gmie_ops_rights;
                    INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                        effective_from,effective_to,ends_at,authority_ref)
                    VALUES('%s','%s','KITE','%s',22,'EXCLUDED',clock_timestamp()-interval '5 minutes',
                        clock_timestamp()+interval '1 hour',clock_timestamp()+interval '1 hour','invented-contract-exclusion');
                    """.formatted(UUID.randomUUID(), scope.pin().subscription(), excluded));
            assertEquals(2, producer.send(new ProducerRecord<>(TOPIC, 0, excluded.toString(),
                    payload(excluded, 22, observed.plusSeconds(1)))).get(10, TimeUnit.SECONDS).offset());
            assertEquals(3, producer.send(new ProducerRecord<>(TOPIC, 0, key,
                    payload(scope.canonical(), observed.plusSeconds(2)))).get(10, TimeUnit.SECONDS).offset());
            var tlsAddress = "127.0.0.1:" + System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
            var tls = new MbdcBrokerInput.TlsPolicy(List.of(tlsAddress), Set.of(tlsAddress),
                    java.nio.file.Path.of(System.getenv("GMIE_FIXTURE_BROKER_TLS_CA")), "KITE", MbdcBrokerInput.Authentication.PLAIN);
            try (var mixed = MbdcBrokerInput.authenticated(database, scope.stream(), scope.pin(), tls,
                    "gmie_fixture", invented, decoder, Clock.systemUTC())) {
                awaitPosition(mixed, database, scope, 4);
            }
            assertNotEquals(ref, observation.get(), "The later eligible NIFTY observation must be admitted");
            provision.sql("""
                    DO $$ BEGIN
                        IF (SELECT count(*) FROM mbdc_cursor_disposition WHERE subscription='%s' AND source_offset=2
                            AND disposition='EXCLUDED')<>1 OR
                           (SELECT count(*) FROM mbdc_delivery WHERE subscription='%s' AND source_offset=2)<>0 THEN
                            RAISE EXCEPTION 'Unrelated payload must not be admitted';
                        END IF;
                    END $$;
                    """.formatted(scope.pin().subscription(), scope.pin().subscription()));
            assertTrue(database.history(scope.stream(), ref.logicalId(), cut(Instant.now())).getFirst().observation().isPresent());
            assertEquals(4, producer.send(new ProducerRecord<>(TOPIC, 0, "kite:11", wire)).get(10, TimeUnit.SECONDS).offset());
            try (var restarted = MbdcBrokerInput.authenticated(database, scope.stream(), scope.pin(), tls,
                    "gmie_fixture", invented, decoder, Clock.systemUTC())) {
                MbdcBrokerInput.Status state;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
                do state = restarted.poll(WAIT);
                while (state == MbdcBrokerInput.Status.IDLE && System.nanoTime() < deadline);
                assertEquals(MbdcBrokerInput.Status.UNQUALIFIED, state);
                assertEquals(4, database.nextPosition(scope.stream(), scope.pin()).orElseThrow());
            }
        }
    }

    private static void awaitPosition(MbdcBrokerInput input, OperationalEvidenceJournal journal, Scope scope, long position) {
        long deadline = System.nanoTime() + Duration.ofSeconds(18).toNanos();
        MbdcBrokerInput.Status state;
        do {
            state = input.poll(WAIT);
            if (journal.nextPosition(scope.stream(), scope.pin()).orElseThrow() >= position) return;
        } while (System.nanoTime() < deadline && state != MbdcBrokerInput.Status.UNQUALIFIED);
        fail("MBDC durable position did not advance past " + journal.nextPosition(scope.stream(), scope.pin()).orElseThrow()
                + ". Last disposition " + state);
    }

    private record Scope(UUID canonical, String credential, MbdcIngress ingress,
                         OperationalEvidenceJournal.Stream stream, OperationalEvidenceJournal.BrokerPin pin) { }

    private static Scope bind(Provision provision, String cluster, String topicId) throws Exception {
        var source = new SourceCatalog.ProviderId(SourceCatalog.Family.SYNTHETIC, "mbdc-broker-verification");
        var dataset = new SourceCatalog.Dataset(new SourceCatalog.DatasetId(source, "mbdc-market-v2"), SourceCatalog.Route.IN_MEMORY,
                Set.of(SourceCatalog.Capability.SNAPSHOT), Set.of(Category.MARKET), SourceCatalog.Qualification.QUALIFIED,
                GlobalMarketOfflineMapper.SCHEMA, "invented-upstream-agreement");
        var calendarSource = new SourceCatalog.DatasetId(source, "mbdc-calendar");
        var canonical = UUID.randomUUID();
        var now = Instant.now();
        var zone = ZoneId.of("Asia/Kolkata");
        var window = new TemporalEvidence.Window(now.minusSeconds(300), now.plusSeconds(1200));
        var session = new GlobalSession("invented-nse-session", "invented-nse", "invented-calendar", zone,
                LocalDate.now(zone), GlobalSession.Segment.SPECIAL, Optional.of(window));
        var instrument = new GlobalMarketOfflineMapper.Instrument(canonical.toString(), session.venue(), session.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS, Optional.empty(), "invented-nifty-identity");
        var ref = new Observation.RevisionRef(new ObservationIdentity.Scope(calendarSource, ObservationIdentity.Namespace.SYNTHETIC),
                "invented-nifty-references", "first");
        var authority = new DomesticAuthority("invented-nifty-verified", dataset.id(), instrument, DomesticAuthority.Underlying.NIFTY_50,
                ContextModel.MarketOrigin.S1_NIFTY_SPOT, "domestic", calendarSource, window,
                Set.of(Observation.Role.CURRENT_MARKET), new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty()));
        var mapper = new GlobalMarketOfflineMapper(dataset, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
        var binding = new MbdcInput.Binding(authority, canonical, 11, MbdcInput.Segment.NSE_EQUITY, session);
        var credential = UUID.randomUUID().toString() + UUID.randomUUID();
        var ingress = new MbdcIngress(Clock.systemUTC(),
                List.of(new MbdcIngress.Grant(MbdcIngress.digest(credential), Set.of(canonical), Set.of(TOPIC), window.from(), window.until())),
                Map.of(canonical, binding), mapper);
        var stream = new OperationalEvidenceJournal.Stream(UUID.randomUUID(), dataset, Category.MARKET, ObservationIdentity.Namespace.SYNTHETIC);
        var pin = new OperationalEvidenceJournal.BrokerPin(UUID.randomUUID(), cluster, topicId, TOPIC, 0);
        provision.sql("""
                INSERT INTO evidence_stream VALUES('%s','SYNTHETIC','%s','%s','IN_MEMORY','MARKET','%s','%s','SYNTHETIC');
                INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',0,0,clock_timestamp()+interval '1 hour',NULL);
                SET ROLE gmie_ops_rights;
                INSERT INTO evidence_permission VALUES('%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',
                    NULL,true,true,true,true,3600);
                """.formatted(stream.id(), source.name(), dataset.id().name(), dataset.definitionVersion(), dataset.entitlementReference(),
                pin.subscription(), stream.id(), cluster, topicId, TOPIC, stream.id(), UUID.randomUUID()));
        return new Scope(canonical, credential, ingress, stream, pin);
    }

    private static byte[] payload(UUID instrument, Instant observed) { return payload(instrument, 11, observed); }

    private static byte[] payload(UUID instrument, long token, Instant observed) {
        return """
                {"metadata":{"eventId":"%s","eventType":"TICK_NORMALIZED","schemaVersion":1,
                 "canonicalInstrumentId":"%s","instrumentToken":%d,"timestamp":"%s"},
                 "payload":{"instrumentToken":%d,"lastPrice":118.70,"exchangeTimestamp":"%s",
                 "systemIngressTimestamp":"%s","timestampSource":"EXCHANGE_WIRE"}}
                """.formatted(UUID.randomUUID(), instrument, token, observed.plusMillis(2), token, observed, observed.plusMillis(1))
                .getBytes(StandardCharsets.UTF_8);
    }

    private static TemporalEvidence.Cut cut(Instant at) {
        return new TemporalEvidence.Cut(at, at, TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
    }
}

package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReaderSupervisor.State.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.integration.MbdcBrokerInput.Status;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcSupervisorPostgresTest {
    static final String PREFIX="gmie-operational.mbdc.";
    static final UUID OTHER=new UUID(123,777);
    static final String ADDRESS="127.0.0.1:"+System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT");
    static final String TRUST=System.getenv("GMIE_FIXTURE_BROKER_TLS_CA");
    static final String SECRET=System.getenv("GMIE_FIXTURE_BROKER_SECRET");

    static Map<String,Object> broker() {
        return Map.of("bootstrap.servers",ADDRESS,"security.protocol","SASL_SSL",
                "ssl.endpoint.identification.algorithm","https","ssl.truststore.location",TRUST,"ssl.truststore.type","PEM",
                "sasl.mechanism","PLAIN","sasl.jaas.config",
                "org.apache.kafka.common.security.plain.PlainLoginModule required username=gmie_fixture password="+SECRET+";");
    }

    static BrokerPin subscribe(Admin admin,Feed feed,String topic,int partition) throws Exception {
        return subscribe(admin,feed,topic,partition,10);
    }

    static BrokerPin subscribe(Admin admin,Feed feed,String topic,int partition,int grantMinutes) throws Exception {
        assertTrue(grantMinutes==10 || grantMinutes==45);
        if (!admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(topic)) {
            admin.createTopics(List.of(new NewTopic(topic,3,(short)1))).all().get(15,TimeUnit.SECONDS);
        }
        var description=admin.describeTopics(List.of(topic)).allTopicNames().get(10,TimeUnit.SECONDS).get(topic);
        if (description.partitions().size()<=partition)
            admin.createPartitions(Map.of(topic,NewPartitions.increaseTo(partition+1))).all().get(10,TimeUnit.SECONDS);
        var pin=new BrokerPin(UUID.randomUUID(),admin.describeCluster().clusterId().get(10,TimeUnit.SECONDS),
                description.topicId().toString(),topic,partition);
        var binding=feed.binding(topic);
        String excluded=topic.equals(TICKS)
                ? com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("mbdc-exclusion-v1",binding.sourceInstance(),
                        new UUID(123,765).toString(),new UUID(123,901).toString())
                : MbdcInput.exclusionReference(binding.sourceInstance());
        sql("""
                INSERT INTO mbdc_subscription VALUES('%s','%s','%s','%s','%s',%d,0,clock_timestamp()+interval '10 minutes',NULL);
                SET ROLE gmie_ops_rights;
                INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                    effective_from,effective_to,known_at,ends_at,authority_ref)
                VALUES('%s','%s','KITE','%s',234,'INCLUDED','%s','%s','%s',clock_timestamp()+interval '10 minutes','%s'),
                      ('%s','%s','KITE','%s',235,'EXCLUDED','%s','%s','%s',clock_timestamp()+interval '10 minutes','%s')
                """.replace("10 minutes",grantMinutes+" minutes").formatted(pin.subscription(),feed.stream.id(),pin.cluster(),pin.topicId(),topic,partition,
                UUID.randomUUID(),pin.subscription(),ID,OPEN,CLOSE,OPEN,binding.reference(),
                UUID.randomUUID(),pin.subscription(),OTHER,OPEN,CLOSE,OPEN,excluded));
        return pin;
    }

    static void send(KafkaProducer<String,byte[]> producer,BrokerPin pin,long offset,String name,boolean skip) throws Exception {
        UUID key=skip ? OTHER : ID;
        byte[] wire=fixture(name);
        if (skip) wire=new String(wire,StandardCharsets.UTF_8).replace(ID.toString(),OTHER.toString())
                .replace("234,","235,").getBytes(StandardCharsets.UTF_8);
        var value=record(pin.topic(),key,wire);
        assertEquals(offset,producer.send(new ProducerRecord<>(pin.topic(),pin.partition(),value.key(),wire,value.headers()))
                .get(12,TimeUnit.SECONDS).offset());
    }

    static Map<String,Object> properties(Feed feed,BrokerPin... pins) throws Exception {
        var settings=new HashMap<String,Object>();
        settings.put("gmie-operational.enabled","true");
        settings.put("gmie-operational.mbdc-enabled","true");
        settings.put(PREFIX+"instance",UUID.randomUUID().toString());
        settings.put(PREFIX+"principal","gmie_fixture");
        settings.put(PREFIX+"credential-edition","fixture");
        settings.put(PREFIX+"immutable-topics","true");
        settings.put(PREFIX+"tls.bootstrap",ADDRESS);
        settings.put(PREFIX+"tls.advertised",ADDRESS);
        settings.put(PREFIX+"tls.trust-pem",TRUST);
        settings.put(PREFIX+"tls.source-provider","KITE");
        settings.put(PREFIX+"tls.authentication","PLAIN");
        settings.put(PREFIX+"poll","200ms");
        settings.put(PREFIX+"renew","1s");
        settings.put(PREFIX+"batch","3");
        settings.put(PREFIX+"backoff","500ms");
        settings.put(PREFIX+"max-backoff","2s");
        try (var connection=db("migrator",FIXTURE).getConnection(); var stmt=connection.createStatement()) {
            for (int i=0;i<pins.length;i++) {
                var pin=pins[i];
                var prefix=PREFIX+"assignments["+i+"].";
                var binding=feed.binding(pin.topic());
                try (var rows=stmt.executeQuery("SELECT g.edition,i.edition FROM gmie_operational.evidence_permission g JOIN "
                        +"gmie_operational.mbdc_instrument_scope i ON i.subscription='"+pin.subscription()
                        +"' WHERE g.stream_id='"+feed.stream.id()+"'")) {
                    int count=0;
                    while (rows.next()) {
                        settings.put(prefix+"permission",rows.getString(1));
                        settings.put(prefix+"scopes["+(count++)+"]",rows.getString(2));
                    }
                    assertEquals(2,count);
                }
                settings.put(prefix+"pin.subscription",pin.subscription().toString());
                settings.put(prefix+"pin.cluster",pin.cluster());
                settings.put(prefix+"pin.topic-id",pin.topicId());
                settings.put(prefix+"pin.topic",pin.topic());
                settings.put(prefix+"pin.partition",Integer.toString(pin.partition()));
                settings.put(prefix+"stream-id",feed.stream.id().toString());
                settings.put(prefix+"dataset-name",feed.stream.dataset().id().name());
                settings.put(prefix+"entitlement",feed.stream.dataset().entitlementReference());
                settings.put(prefix+"source-instance",binding.sourceInstance());
                settings.put(prefix+"legacy-ticks",Boolean.toString(binding.legacyTicks()));
                int ordinal=0;
                for (var capture:binding.captures()) {
                    var item=prefix+"captures["+(ordinal++)+"].";
                    settings.put(item+"master",capture.master().toString());
                    settings.put(item+"generation",capture.generation().toString());
                }
                settings.put(prefix+"session-id",feed.session.id());
                settings.put(prefix+"venue",feed.session.venue());
                settings.put(prefix+"calendar",feed.session.calendarVersion());
                settings.put(prefix+"zone",feed.session.zone().getId());
                settings.put(prefix+"date",feed.session.sessionDate().toString());
                settings.put(prefix+"segment",feed.session.segment().name());
                settings.put(prefix+"opens",OPEN.toString());
                settings.put(prefix+"closes",CLOSE.toString());
                var field=prefix+"instruments[0].";
                settings.put(field+"canonical",ID.toString());
                settings.put(field+"token","234");
                settings.put(field+"definition",feed.instrument.identityEvidence());
                settings.put(field+"underlying",binding.underlying().name());
                settings.put(field+"origin",binding.origin().name());
                settings.put(field+"effective-from",OPEN.toString());
                settings.put(field+"effective-until",CLOSE.toString());
            }
        }
        return settings;
    }

    static AnnotationConfigApplicationContext context(Feed feed,DataSource data,Map<String,Object> properties) throws Exception {
        var context=new AnnotationConfigApplicationContext();
        context.getEnvironment().setActiveProfiles("operational");
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated",properties));
        var repo=OperationalRepository.open(data,feed.installation,OperationalRepository.Environment.PRODUCTION);
        context.registerBean(OperationalRepository.class,() -> repo);
        context.registerBean(OperationalQuoteWorker.Credential.class,() -> edition -> Optional.of(SECRET));
        context.register(Class.forName("com.zerored.gmie.operational.OperationalRuntimeConfiguration"));
        context.refresh();
        return context;
    }

    static long await(BooleanSupplier condition,MbdcReaderSupervisor... workers) throws Exception {
        long start=System.nanoTime();
        while (System.nanoTime()-start<TimeUnit.SECONDS.toNanos(45)) {
            if (condition.getAsBoolean()) return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
            TimeUnit.MILLISECONDS.sleep(40);
        }
        throw new AssertionError(Arrays.stream(workers).map(w -> w.snapshots().toString()).toList());
    }

    static MbdcReaderSupervisor.Snapshot first(MbdcReaderSupervisor s) { return s.snapshots().getFirst(); }

    @Test void validFetchedPrefixIsWitnessedButBlockedSuffixIsStillOwedOnRestart() throws Exception {
        var feed=new Feed("prefix-stop",true);
        var journal=feed.reopen();
        try(var admin=Admin.create(broker());var producer=MbdcFreshCapacityIT.offers();
            var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            var pin=subscribe(admin,feed,TICKS,7);
            for(int i=0;i<6;i++) {
                var wire=MbdcFreshCapacityIT.tick(i==1?0:i);
                var packet=MbdcFreshCapacityIT.message(pin,wire,i==2);
                if (i==4) {
                    var unknown=new UUID(123,789).toString();
                    var missing=new String(wire,StandardCharsets.UTF_8).replace(ID.toString(),unknown)
                            .replace("\"instrumentToken\":234,","\"instrumentToken\":237,");
                    packet=new ProducerRecord<>(TICKS,pin.partition(),unknown,missing.getBytes(StandardCharsets.UTF_8));
                }
                assertEquals(i,producer.send(packet).get(12,TimeUnit.SECONDS).offset());
            }
            for(int run=0;run<2;run++) {
                try(var app=context(feed,pool,properties(feed,pin))) {
                    var reader=app.getBean(MbdcReaderSupervisor.class);
                    await(() -> first(reader).state()==BLOCKED,reader);
                    var state=first(reader);
                    assertEquals(Status.UNAUTHORIZED,state.outcome());
                    assertFalse(state.ready());
                    assertEquals(4,state.next());
                    assertEquals(4,journal.nextPosition(feed.stream,pin).orElseThrow());
                    assertEquals(run==0?2:0,state.stored());
                    assertEquals(state.stored(),state.witnessed());
                    assertEquals(run==0?1:0,state.duplicates());
                    assertEquals(state.duplicates(),state.excluded());
                    feed.counts(2,0,3);
                }
            }
        }
    }

    @Test void twoSpringContextsHandoffWithPrefetchRetriesAndIndependentProgress() throws Exception {
        var feed=new Feed("supervised",true);
        var bars=feed.grant(BARS);
        var journal=feed.reopen();
        var bar=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        try (var admin=Admin.create(broker());var producer=new KafkaProducer<>(broker(),new StringSerializer(),new ByteArraySerializer())) {
            var changes=subscribe(admin,feed,CHANGES,0);
            var ticks=subscribe(admin,feed,TICKS,2);
            var config=properties(feed,changes,ticks);
            var standby=properties(feed,changes);
            send(producer,changes,0,"change1",true);
            send(producer,changes,1,"change1",false);
            send(producer,ticks,0,"identified",false);
            try (var leftPool = MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE));
                 var left=context(feed,leftPool,config)) {
                var a=left.getBean(MbdcReaderSupervisor.class);
                await(() -> first(a).retries()>0 && a.snapshots().getLast().next()==1,a);
                assertEquals(1,journal.nextPosition(feed.stream,changes).orElseThrow());
                assertEquals(Admission.STORED,feed.append(journal,bars,0,bar));
                var original=cut(Instant.now());
                assertEquals(1,feed.owners.witness(journal,feed.stream));
                await(() -> first(a).ready() && first(a).next()==2,a);
                assertEquals(1,first(a).excluded());
                assertEquals(1,first(a).stored());
                var visible=cut(Instant.now());
                var subject=bar.claim().revision().logicalId();
                var before=journal.history(feed.stream,subject,visible);
                assertEquals(2,before.size());
                try (var rightPool = MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE));
                     var right=context(feed,rightPool,standby)) {
                    var b=right.getBean(MbdcReaderSupervisor.class);
                    await(() -> first(b).state()==STANDBY,b);
                    assertFalse(first(b).ready());
                    long priorGeneration=first(a).generation();
                    var initial=System.nanoTime();
                    for (int i=2;i<34;i++) send(producer,changes,i,"change1",false);
                    await(() -> first(a).next()==34,a,b);
                    long competing=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-initial);
                    assertEquals(32,first(a).duplicates());
                    assertEquals(0,first(b).duplicates());
                    sql("UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription='"+changes.subscription()+"'");
                    long takeover=await(() -> first(a).state()==FENCED && first(b).ready(),a,b);
                    assertTrue(first(b).generation()>priorGeneration);
                    assertEquals(1,first(a).fences());
                    long start=System.nanoTime();
                    for (int i=34;i<66;i++) send(producer,changes,i,"change1",false);
                    await(() -> first(b).next()==66,b);
                    long single=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                    right.stop();
                    assertEquals(STOPPED,first(b).state());
                    long parallelStart=System.nanoTime();
                    for (int i=66;i<98;i++) {
                        send(producer,changes,i,"change1",false);
                        send(producer,ticks,i-65,"identified",false);
                    }
                    send(producer,changes,98,"change2",false);
                    right.start();
                    await(() -> first(b).next()==99 && a.snapshots().getLast().next()==33,a,b);
                    long parallel=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-parallelStart);
                    assertEquals(64,first(b).duplicates());
                    assertEquals(1,first(b).stored());
                    assertEquals(0,first(b).retries());
                    assertEquals(32,a.snapshots().getLast().duplicates());
                    assertEquals(1,a.snapshots().getLast().stored());
                    assertEquals(3,journal.history(feed.stream,subject,cut(Instant.now())).size());
                    MbdcOwnershipPostgresTest.assertPast(before,journal.history(feed.stream,subject,visible));
                    assertTrue(journal.history(feed.stream,subject,original).stream().noneMatch(e -> e.observation().isPresent()));
                    assertEquals(99,journal.nextPosition(feed.stream,changes).orElseThrow());
                    feed.counts(4,0,132);
                    sql("UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='"+changes.subscription()+"'");
                    await(() -> first(b).state()==BLOCKED,b);
                    assertEquals(Status.UNAUTHORIZED,first(b).outcome());
                    send(producer,changes,99,"change2",false);
                    send(producer,ticks,33,"identified",false);
                    await(() -> a.snapshots().getLast().next()==34,a);
                    assertEquals(99,journal.nextPosition(feed.stream,changes).orElseThrow());
                    feed.counts(4,0,133);
                    System.out.printf("GMIE02C firstCorrectionCopies=96 competing32Ms=%d single32Ms=%d parallel65Ms=%d takeoverMs=%d gen=%d retries=%d%n",
                            competing,single,parallel,takeover,priorGeneration,first(a).retries());
                }
            }
        }
    }

    @Test void simultaneousContextStartsAndRepeatedGracefulHandoffsKeepResourcesBounded() throws Exception {
        var feed=new Feed("supervisor-handoffs",true);
        try (var admin=Admin.create(broker());var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var pin=subscribe(admin,feed,TICKS,6);
            var configA=properties(feed,pin);
            var configB=properties(feed,pin);
            var a=new MbdcFailurePostgresTest.Faults();
            var b=new MbdcFailurePostgresTest.Faults();
            var barrier=new java.util.concurrent.CyclicBarrier(2);
            var left=pool.submit(() -> { barrier.await(5,TimeUnit.SECONDS); return context(feed,a.source(),configA); });
            var right=pool.submit(() -> { barrier.await(5,TimeUnit.SECONDS); return context(feed,b.source(),configB); });
            try (var firstApp=left.get(20,TimeUnit.SECONDS);var secondApp=right.get(20,TimeUnit.SECONDS)) {
                var x=firstApp.getBean(MbdcReaderSupervisor.class);
                var y=secondApp.getBean(MbdcReaderSupervisor.class);
                await(() -> first(x).ready() && first(y).state()==STANDBY || first(y).ready() && first(x).state()==STANDBY,x,y);
                var leader=first(x).ready() ? firstApp : secondApp;
                var follower=leader==firstApp ? secondApp : firstApp;
                var os=java.lang.management.ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
                long cpu=os.getProcessCpuTime();
                long heap=used();
                int initial=a.queries.get()+b.queries.get();
                long elapsed=await(() -> a.queries.get()+b.queries.get()>=initial+60,x,y);
                System.out.printf(Locale.ROOT,"GMIE02C idleMs=%d statements=%d cpuMs=%.2f heapDelta=%d workers=%d%n",
                        elapsed,a.queries.get()+b.queries.get()-initial,(os.getProcessCpuTime()-cpu)/1e6,used()-heap,workers());
                assertEquals(2,workers());
                for (int i=1;i<=3;i++) {
                    var active=leader.getBean(MbdcReaderSupervisor.class);
                    var standby=follower.getBean(MbdcReaderSupervisor.class);
                    assertEquals(i,first(active).generation());
                    leader.stop();
                    assertEquals(STOPPED,first(active).state());
                    await(() -> first(standby).ready(),standby);
                    assertEquals(i+1,first(standby).generation());
                    assertEquals(1,workers());
                    leader.start();
                    await(() -> first(active).state()==STANDBY,active);
                    assertEquals(2,workers());
                    var tmp=leader;
                    leader=follower;
                    follower=tmp;
                }
            }
            assertEquals(0,workers());
            assertEquals(a.opened.get(),a.closed.get());
            assertEquals(b.opened.get(),b.closed.get());
            assertEquals(0,feed.reopen().nextPosition(feed.stream,pin).orElseThrow());
            feed.counts(0,0,0);
            System.out.printf("GMIE02C simultaneous opens=%d closes=%d%n",a.opened.get()+b.opened.get(),a.closed.get()+b.closed.get());
        }
    }

    private static long workers() {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().startsWith("gmie-mbdc-")).count();
    }

    private static long used() {
        return Runtime.getRuntime().totalMemory()-Runtime.getRuntime().freeMemory();
    }
}

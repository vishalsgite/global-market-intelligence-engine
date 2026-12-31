package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReaderSupervisor.State.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.integration.MbdcBrokerInput.Status;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Explicit selector only. Never share this invocation with another broker or operational test. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcInterruptionIT {
    @Test void restartsRecoverFromDatabaseOnlyAndTopicReplacementCannotInheritCursor() throws Exception {
        var database=System.getenv(FIXTURE+"CONTAINER");
        var label=System.getenv(FIXTURE+"LABEL");
        assertTrue(database.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        var kafka=docker("ps","-q","--no-trunc","--filter","name=^/gmie-41d-"+label+"-broker$","--filter","label=gmie.fixture="+label);
        assertTrue(kafka.matches("[a-f0-9]{64}"));
        assertEquals(database,docker("ps","-q","--no-trunc","--filter","id="+database,"--filter","label=gmie.fixture="+label));
        assertEquals(ADDRESS,docker("port",kafka,"9192/tcp"));
        assertEquals("127.0.0.1:"+System.getenv(FIXTURE+"PORT"),docker("port",database,"5432/tcp"));
        var feed=new Feed("interrupt",true);
        var runtime=db("runtime",FIXTURE);
        runtime.setSocketTimeout(5);
        try (var admin=Admin.create(broker());var producer=new KafkaProducer<>(broker(),new StringSerializer(),new ByteArraySerializer())) {
            assertFalse(admin.listTopics().names().get(10,TimeUnit.SECONDS).contains(TICKS));
            var pin=subscribe(admin,feed,TICKS,0);
            var settings=properties(feed,pin);
            settings.put(PREFIX+"retries","30");
            settings.put(PREFIX+"budget","120s");
            settings.put(PREFIX+"lease","15s");
            settings.put(PREFIX+"health-age","5s");
            send(producer,pin,0,"identified",false);
            try (var pool = MbdcPoolPostgresTest.limits(2).open(runtime);
                 var context=context(feed,pool,settings)) {
                var active=context.getBean(MbdcReaderSupervisor.class);
                await(() -> first(active).ready() && first(active).next()==1,active);
                var initial=first(active).generation();
                long start=System.nanoTime();
                docker("stop","--time","12",kafka);
                try {
                    await(() -> first(active).retries()>0 && !first(active).ready(),active);
                    assertEquals(1,feed.reopen().nextPosition(feed.stream,pin).orElseThrow());
                } finally { docker("start",kafka); }
                long kafkaRecovery=await(() -> first(active).ready() && first(active).generation()>initial,active);
                long interrupted=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                send(producer,pin,1,"identified",false);
                await(() -> first(active).next()==2,active);
                long attempts=first(active).retries();
                var previous=first(active).generation();
                docker("stop","--time","12",database);
                try {
                    await(() -> first(active).retries()>attempts && !first(active).ready(),active);
                    send(producer,pin,2,"identified",false);
                    send(producer,pin,3,"identified",false);
                    docker("pause",kafka);
                    try {
                        context.stop();
                        assertEquals(STOPPED,first(active).state());
                    } finally { docker("unpause",kafka); }
                } finally { docker("start",database); }
                var endpoint=docker("port",database,"5432/tcp");
                assertTrue(endpoint.matches("127[.]0[.]0[.]1:[0-9]+"));
                runtime.setPortNumbers(new int[]{Integer.parseInt(endpoint.substring(endpoint.indexOf(':')+1))});
                context.start();
                long pgRecovery=await(() -> first(active).ready() && first(active).generation()>previous
                        && first(active).next()==4,active);
                var journal=new OperationalEvidenceJournal(context.getBean(OperationalRepository.class),Clock.systemUTC());
                assertEquals(4,journal.nextPosition(feed.stream,pin).orElseThrow());
                assertEquals(1,first(active).stored());
                assertEquals(3,first(active).duplicates());
                feed.counts(1,0,4);
                // Only remove the topic created by this method on the uniquely owned disposable broker.
                assertEquals(pin.topicId(),admin.describeTopics(List.of(TICKS)).allTopicNames().get(10,TimeUnit.SECONDS)
                        .get(TICKS).topicId().toString());
                admin.deleteTopics(List.of(TICKS)).all().get(15,TimeUnit.SECONDS);
                admin.createTopics(List.of(new NewTopic(TICKS,3,(short)1))).all().get(20,TimeUnit.SECONDS);
                await(() -> first(active).state()==BLOCKED,active);
                assertEquals(Status.SCOPE_CHANGED,first(active).outcome());
                assertFalse(first(active).ready());
                assertEquals(4,journal.nextPosition(feed.stream,pin).orElseThrow());
                context.stop();
                context.start();
                await(() -> first(active).state()==BLOCKED,active);
                assertEquals(Status.SCOPE_CHANGED,first(active).outcome());
                assertEquals(4,journal.nextPosition(feed.stream,pin).orElseThrow());
                System.out.printf("GMIE02C brokerOutageMs=%d brokerRestartToReadyMs=%d databaseRestartAndTwoMs=%d%n",
                        interrupted,kafkaRecovery,pgRecovery);
            }
        }
    }
}

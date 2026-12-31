package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReaderSupervisor.State.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcFailurePostgresTest {
    // Delegate all SQL to real PostgreSQL. Lose the result only after the autocommit connection closes.
    static final class Faults {
        final DataSource database=db("runtime",FIXTURE);
        final AtomicInteger opened=new AtomicInteger(),closed=new AtomicInteger(),queries=new AtomicInteger();
        final AtomicBoolean pauseAdmission=new AtomicBoolean();
        final CountDownLatch selected=new CountDownLatch(1),delayed=new CountDownLatch(1);
        final AtomicBoolean loseAdmission=new AtomicBoolean(true),unavailable=new AtomicBoolean();
        final CountDownLatch witnessStarted=new CountDownLatch(1),resume=new CountDownLatch(1);

        DataSource source() {
            return (DataSource)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{DataSource.class},
                    (proxy,method,args) -> {
                        if (!method.getName().equals("getConnection")) return call(database,method,args);
                        if (unavailable.get()) throw new SQLTransientConnectionException("test capacity","53300");
                        var real=(Connection)call(database,method,args);
                        opened.incrementAndGet();
                        var admission=new AtomicBoolean();
                        return Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Connection.class},
                                (ignored,m,values) -> {
                                    if (m.getName().equals("prepareStatement")) {
                                        queries.incrementAndGet();
                                        var sql=(String)values[0];
                                        if (sql.contains("admit_owned_mbdc")) {
                                            admission.set(true);
                                            if (pauseAdmission.compareAndSet(true,false)) {
                                                selected.countDown();
                                                assertTrue(delayed.await(20,TimeUnit.SECONDS));
                                            }
                                        }
                                        if (!loseAdmission.get() && sql.contains("witness_owned_mbdc")) {
                                            witnessStarted.countDown();
                                            assertTrue(resume.await(15,TimeUnit.SECONDS));
                                        }
                                    }
                                    var result=call(real,m,values);
                                    if (m.getName().equals("close")) {
                                        closed.incrementAndGet();
                                        if (admission.get() && loseAdmission.compareAndSet(true,false))
                                            throw new SQLTransientConnectionException("test lost response","08006");
                                    }
                                    return result;
                                });
                    });
        }

        private static Object call(Object target,Method method,Object[] args) throws Throwable {
            try { return method.invoke(target,args); }
            catch (InvocationTargetException failure) { throw failure.getCause(); }
        }
    }

    @Test void lostCommitAckCancellationDuringWitnessAndRetryExhaustion() throws Exception {
        var feed=new Feed("lost-ack",true);
        var journal=feed.reopen();
        var sample=packet(feed,0,CLOSE);
        var faults=new Faults();
        try (var admin=Admin.create(broker());var producer=new KafkaProducer<>(broker(),new StringSerializer(),new ByteArraySerializer())) {
            var pin=subscribe(admin,feed,TICKS,3);
            var settings=properties(feed,pin);
            settings.put(PREFIX+"retries","2");
            settings.put(PREFIX+"backoff","150ms");
            send(producer,pin,0,"identified",false);
            send(producer,pin,1,"identified",false);
            try (var app=context(feed,faults.source(),settings);var pool=Executors.newSingleThreadExecutor()) {
                var supervisor=app.getBean(MbdcReaderSupervisor.class);
                try {
                    assertTrue(faults.witnessStarted.await(20,TimeUnit.SECONDS),() -> first(supervisor).toString());
                    assertEquals(1,journal.nextPosition(feed.stream,pin).orElseThrow());
                    feed.counts(1,0,1);
                    var cut=cut(Instant.now());
                    var subject=sample.claim().revision().logicalId();
                    var unresolved=journal.history(feed.stream,subject,cut);
                    assertEquals(com.zerored.gmie.storage.OperationalEvidenceJournal.Disposition.UNRESOLVED,
                            unresolved.getFirst().disposition());
                    var stop=pool.submit((Runnable)app::stop);
                    await(() -> first(supervisor).state()==STOPPING,supervisor);
                    faults.resume.countDown();
                    stop.get(10,TimeUnit.SECONDS);
                    assertEquals(STOPPED,first(supervisor).state());
                    assertEquals(1,journal.nextPosition(feed.stream,pin).orElseThrow());
                    app.start();
                    await(() -> first(supervisor).ready() && first(supervisor).next()==2,supervisor);
                    assertEquals(1,first(supervisor).duplicates());
                    assertEquals(unresolved,journal.history(feed.stream,subject,cut));
                    assertTrue(journal.history(feed.stream,subject,cut(Instant.now())).getFirst().observation().isPresent());
                    feed.counts(1,0,2);
                    long previous=first(supervisor).retries();
                    faults.unavailable.set(true);
                    await(() -> first(supervisor).state()==EXHAUSTED,supervisor);
                    assertFalse(first(supervisor).ready());
                    assertEquals(previous+2,first(supervisor).retries());
                    assertEquals(2,journal.nextPosition(feed.stream,pin).orElseThrow());
                    assertEquals(faults.opened.get(),faults.closed.get());
                    System.out.printf("GMIE02C ack retries=%d opens=%d closes=%d statements=%d%n",previous,
                            faults.opened.get(),faults.closed.get(),faults.queries.get());
                } finally { faults.resume.countDown(); }
            }
        }
    }

    @Test void delayedOwnerResumesAfterSuccessorCommitsAndCannotTouchPosition() throws Exception {
        var feed=new Feed("paused",true);
        var journal=feed.reopen();
        var fault=new Faults();
        fault.pauseAdmission.set(true);
        fault.loseAdmission.set(false);
        fault.resume.countDown();
        try (var admin=Admin.create(broker());var producer=new KafkaProducer<>(broker(),new StringSerializer(),new ByteArraySerializer())) {
            var pin=subscribe(admin,feed,TICKS,4);
            send(producer,pin,0,"identified",false);
            var right=properties(feed,pin);
            try (var left=context(feed,fault.source(),properties(feed,pin))) {
                var a=left.getBean(MbdcReaderSupervisor.class);
                try {
                    assertTrue(fault.selected.await(15,TimeUnit.SECONDS));
                    try (var successor=context(feed,db("runtime",FIXTURE),right)) {
                        var b=successor.getBean(MbdcReaderSupervisor.class);
                        await(() -> first(b).state()==STANDBY,b);
                        assertEquals(0,journal.nextPosition(feed.stream,pin).orElseThrow());
                        sql("UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription='"+pin.subscription()+"'");
                        await(() -> first(b).next()==1 && first(b).ready(),a,b);
                        assertEquals(2,first(b).generation());
                        fault.delayed.countDown();
                        await(() -> first(a).state()==FENCED,a);
                        assertEquals(0,first(a).stored()+first(a).duplicates());
                        assertEquals(1,first(a).fences());
                        assertNotNull(first(a).lastFault().timing().firstSample());
                        assertEquals(1,journal.nextPosition(feed.stream,pin).orElseThrow());
                        assertEquals(fault.opened.get(),fault.closed.get());
                        send(producer,pin,1,"identified",true);
                        await(() -> first(b).next()==2,b);
                        assertEquals(1,first(b).excluded());
                        feed.counts(1,0,1);
                        sql("UPDATE evidence_permission SET edition='"+java.util.UUID.randomUUID()+"' WHERE stream_id='"+feed.stream.id()+"'");
                        await(() -> first(b).state()==BLOCKED,b);
                        assertEquals(com.zerored.gmie.integration.MbdcBrokerInput.Status.UNAUTHORIZED,first(b).outcome());
                    }
                } finally { fault.delayed.countDown(); }
            }
        }
    }

    @Test void differentCaptureCannotInheritAnExcludedEpochOrStartPolling() throws Exception {
        var feed=new Feed("wrong-epoch",true);
        try (var admin=Admin.create(broker())) {
            var pin=subscribe(admin,feed,TICKS,5);
            var other=com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey("mbdc-exclusion-v1",
                    feed.binding(TICKS).sourceInstance(),new java.util.UUID(123,765).toString(),new java.util.UUID(123,903).toString());
            sql("UPDATE mbdc_instrument_scope SET authority_ref='"+other+"' WHERE subscription='"+pin.subscription()
                    +"' AND disposition='EXCLUDED'");
            var meters=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            try (var app=context(feed,db("runtime",FIXTURE),properties(feed,pin))) {
                var reader=app.getBean(MbdcReaderSupervisor.class);
                reader.bind(meters);
                await(() -> first(reader).state()==BLOCKED,reader);
                assertEquals(0,first(reader).attempts());
                assertEquals(0,first(reader).retries());
                assertEquals(0,meters.get("gmie.mbdc.ready").tag("slot","0").gauge().value());
                assertEquals(1,meters.get("gmie.mbdc.state").tag("state","BLOCKED").gauge().value());
                assertEquals("OUT_OF_SERVICE",app.getBean("operationalReadiness",
                        org.springframework.boot.health.contributor.HealthIndicator.class).health().getStatus().getCode());
                assertEquals(0,feed.reopen().nextPosition(feed.stream,pin).orElseThrow());
            } finally { meters.close(); }
        }
    }
}

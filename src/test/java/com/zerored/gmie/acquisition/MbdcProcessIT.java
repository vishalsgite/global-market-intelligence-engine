package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.ReaderChild.plan;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.sql.Connection;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Run alone with the packaged archive and a disposable production-contract database. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcProcessIT {
    private record Durable(UUID owner,long generation,long remaining,long next,long unique,long proofs,
                           long deliveries,long skips,long conflicts,Instant renewed,Instant expires) {}

    private static Durable snapshot(Connection observer,BrokerPin pin) throws Exception {
        try (var query=observer.prepareStatement("""
                SELECT instance_id,generation,extract(epoch FROM(valid_until-clock_timestamp()))*1000,
                   coalesce(p.next_offset,0),
                   (SELECT count(*) FROM normalized_evidence WHERE stream_id=s.stream_id),
                   (SELECT count(*) FROM normalized_witness WHERE stream_id=s.stream_id),
                   (SELECT count(*) FROM mbdc_delivery WHERE subscription=l.subscription),
                   (SELECT count(*) FROM mbdc_cursor_disposition WHERE subscription=l.subscription),
                   (SELECT count(*) FROM normalized_conflict WHERE stream_id=s.stream_id),
                   pg_xact_commit_timestamp(l.xmin),valid_until
                FROM mbdc_reader_lease l JOIN mbdc_subscription s ON l.subscription=s.id
                LEFT JOIN mbdc_position p USING(subscription) WHERE l.subscription=?
                """)) {
            query.setQueryTimeout(3);
            query.setObject(1,pin.subscription());
            try (var r=query.executeQuery()) {
                assertTrue(r.next());
                var snapshot=new Durable(r.getObject(1,UUID.class),r.getLong(2),r.getLong(3),r.getLong(4),
                        r.getLong(5),r.getLong(6),r.getLong(7),r.getLong(8),r.getLong(9),
                        r.getTimestamp(10).toInstant(),r.getTimestamp(11).toInstant());
                assertEquals(snapshot.next,snapshot.deliveries+snapshot.skips);
                assertEquals(0,snapshot.conflicts);
                return snapshot;
            }
        }
    }

    private static void standby(ReaderChild other) throws Exception {
        assertFalse(other.until(0,v -> v.state().equals("STANDBY")).ready());
    }

    private static long ms(long from) { return (System.nanoTime()-from)/1000000; }

    private static void transfer(String mode,Connection observer,BrokerPin pin,ReaderChild old,ReaderChild replacement,
                                 Durable previous,long target,long unique,long start) throws Exception {
        Durable now;
        long acquired=-1,admitted=-1,witnessed=-1,ready=-1;
        do {
            now=snapshot(observer,pin);
            assertTrue(now.next>=previous.next && now.next<=target);
            assertTrue(now.generation>=previous.generation);
            if (replacement.instance.equals(now.owner)) {
                if (acquired<0) acquired=ms(start);
                if (ready<0 && replacement.view(0).ready()) ready=ms(start);
            }
            if (now.next==target && admitted<0) admitted=ms(start);
            if (now.proofs==unique && admitted>=0 && witnessed<0) witnessed=ms(start);
            if (ready>=0 && witnessed>=0) break;
            assertTrue(ms(start)<30000,mode+" "+now+" "+replacement.view(0));
            TimeUnit.MILLISECONDS.sleep(25);
        } while (true);
        var active=replacement.ready(target);
        assertEquals(old.instance,previous.owner);
        assertEquals(previous.generation+1,now.generation);
        assertEquals(now.generation,active.generation());
        assertEquals(unique,now.unique);
        assertEquals(0,active.retries());
        System.out.printf("GMIE03B handoff=%s pids=%d/%d gen=%d/%d cursor=%d/%d facts=%d proof=%d renewed=%s expires=%s remaining=%d owner=%d ready=%d committed=%d visible=%d complete=%d%n",
                mode,old.pid,replacement.pid,previous.generation,now.generation,previous.next,now.next,now.unique,now.proofs,
                previous.renewed,previous.expires,previous.remaining,acquired,ready,admitted,witnessed,ms(start));
    }

    @Test void competeReleaseAndResumeAcrossIndependentJvms() throws Exception {
        var feed=new Feed("transfers",true);
        try (var admin=Admin.create(broker());var producer=offers();var db=db("migrator",FIXTURE).getConnection()) {
            db.setSchema("gmie_operational");
            var pin=subscribe(admin,feed,TICKS,0);
            try (var a=new ReaderChild(plan(feed,pin));var b=new ReaderChild(plan(feed,pin));
                 var startup=Executors.newFixedThreadPool(2)) {
                assertNotEquals(a.pid,b.pid);
                assertNotEquals(a.instance,b.instance);
                assertEquals(a.artifact,b.artifact);
                a.ready(0);
                standby(b);
                assertEquals("UP AVAILABLE READY false 1",a.health());
                assertEquals("OUT_OF_SERVICE AVAILABLE UNAVAILABLE false 0",b.health());
                b.run("STOP");
                a.run("STOP");
                var gate=new CyclicBarrier(2);
                List<Future<Void>> starts=new ArrayList<>();
                for (var app:List.of(a,b)) starts.add(startup.submit(() -> {
                    gate.await(5,TimeUnit.SECONDS);
                    app.run("START");
                    return null;
                }));
                for (var result:starts) result.get(15,TimeUnit.SECONDS);
                a.until(0,v -> v.ready() || v.state().equals("STANDBY"));
                var owner=a.view(0).ready()?a:b;
                var other=owner==a?b:a;
                owner.ready(0);
                for (int i=0;i<30;i++) {
                    standby(other);
                    // Vary standby phase against its one-second acquisition interval.
                    TimeUnit.MILLISECONDS.sleep((i%5)*180L);
                    var before=snapshot(db,pin);
                    assertEquals(i,before.next);
                    long start=System.nanoTime();
                    owner.run("STOP");
                    assertEquals(i,producer.send(message(pin,tick(i),false)).get(10,TimeUnit.SECONDS).offset());
                    transfer("release"+(i%5),db,pin,owner,other,before,i+1,i+1,start);
                    owner.run("START");
                    var previous=owner;
                    owner=other;
                    other=previous;
                }
                long offset=30, unique=30;
                for (String type:List.of("original","duplicate","exclusion","witness","renewal")) {
                    standby(other);
                    String step=switch(type) {
                        case "renewal" -> "before-mbdc_reader_lease_at";
                        case "exclusion" -> "before-exclude_owned_mbdc";
                        case "witness" -> "before-witness_owned_mbdc";
                        default -> "before-admit_owned_mbdc";
                    };
                    owner.run("ARM "+step);
                    boolean beforePoll=type.equals("witness") || type.equals("renewal");
                    if (beforePoll) owner.until(0,v -> v.paused().equals(step));
                    var bytes=tick(type.equals("duplicate")?30:offset);
                    if (!type.equals("duplicate") && !type.equals("exclusion")) unique++;
                    assertEquals(offset,producer.send(message(pin,bytes,type.equals("exclusion"))).get(10,TimeUnit.SECONDS).offset());
                    if (!beforePoll) owner.until(0,v -> v.paused().equals(step));
                    var before=snapshot(db,pin);
                    assertEquals(offset,before.next);
                    transfer(type,db,pin,owner,other,before,++offset,unique,System.nanoTime());
                    assertFalse(owner.view(0).ready());
                    owner.run("RESUME");
                    assertFalse(owner.until(0,v -> v.state().equals("FENCED")).ready());
                    assertEquals(offset,snapshot(db,pin).next);
                    owner.run("STOP");
                    owner.run("START");
                    var previous=owner;
                    owner=other;
                    other=previous;
                }
                var end=snapshot(db,pin);
                assertEquals(1,end.skips);
                assertEquals(1,end.deliveries-end.unique);
                assertEquals(5,a.view(0).fences()+b.view(0).fences());
                feed.counts(33,0,34);
                System.out.printf("GMIE03B afterTransfers left=%s right=%s%n",a.stats(),b.stats());
            }
        }
    }

    @Test void abruptExitAndInFlightSqlHaveOnlyDurableOrAbsentEffects() throws Exception {
        var feed=new Feed("process-cuts",true);
        try (var admin=Admin.create(broker());var producer=offers();var db=db("migrator",FIXTURE).getConnection()) {
            db.setSchema("gmie_operational");
            var pin=subscribe(admin,feed,TICKS,1);
            long next=0;
            // Barrier inside this disposable database only. Leave commit vs rollback to PostgreSQL.
            try (var replacement=new ReaderChild(plan(feed,pin))) {
                replacement.ready(0);
                replacement.run("STOP");
                for (String cut:List.of("after-mbdc_reader_plan","before-mbdc_decision","after-mbdc_decision",
                        "before-admit_owned_mbdc","sql-normalized_evidence","sql-mbdc_position",
                        "after-admit_owned_mbdc","before-proof","after-proof","before-mbdc_reader_lease_at",
                        "shutdown","backlog")) {
                    try (var victim=new ReaderChild(plan(feed,pin))) {
                        assertEquals(victim.artifact,replacement.artifact);
                        victim.ready(next);
                        replacement.run("START");
                        standby(replacement);
                        String step=switch (cut) {
                            case "before-proof","after-proof","backlog" -> "after-admit_owned_mbdc";
                            case "shutdown" -> "before-admit_owned_mbdc";
                            default -> cut;
                        };
                        boolean prePoll=cut.equals("after-mbdc_reader_plan") || cut.equals("before-mbdc_reader_lease_at");
                        boolean inSql=step.startsWith("sql-");
                        if (inSql) lockStep(db,step.substring(4));
                        else victim.run("ARM "+step);
                        if (prePoll) victim.until(0,v -> v.paused().equals(step));
                        int batch=cut.equals("backlog")?16:1;
                        for (int i=0;i<batch;i++) assertEquals(next+i,
                                producer.send(message(pin,tick(next+i),false)).get(10,TimeUnit.SECONDS).offset());
                        if (inSql) waitForSql(db);
                        else if (!prePoll) victim.until(0,v -> v.paused().equals(step));
                        if (cut.endsWith("-proof")) {
                            String proof=cut.replace("proof","witness_owned_mbdc");
                            victim.run("ARM "+proof);
                            victim.run("RESUME");
                            victim.until(0,v -> v.paused().equals(proof));
                        }
                        var before=snapshot(db,pin);
                        var subject=feed.decode(tick(next),TICKS,next,CLOSE,Optional.empty())
                                .fact().orElseThrow().claim().revision().logicalId();
                        assertEquals(next+(step.equals("after-admit_owned_mbdc")?1:0),before.next);
                        assertEquals(next+(cut.equals("after-proof")?1:0),before.proofs);
                        if (cut.equals("shutdown")) victim.beginShutdown();
                        long injection=System.nanoTime();
                        victim.kill();
                        if (inSql) releaseStep(db,step.substring(4),pin);
                        var persisted=snapshot(db,pin);
                        assertTrue(persisted.next==before.next || inSql && persisted.next==next+1);
                        assertEquals(persisted.next,persisted.unique);
                        var historical=cut(Instant.now());
                        var journal=feed.reopen();
                        var prior=journal.history(feed.stream,subject,historical);
                        System.out.printf("GMIE03B kill=%s before=%d after=%d proofs=%d%n",
                                cut,before.next,persisted.next,persisted.proofs);
                        next+=batch;
                        transfer("kill-"+cut,db,pin,victim,replacement,before,next,next,injection);
                        var original=journal.history(feed.stream,subject,historical);
                        if (persisted.next==next-batch) {
                            // No row at the cut. A subsequent insert is reported as LATER by V13.
                            var missing=com.zerored.gmie.storage.OperationalEvidenceJournal.Disposition.MISSING;
                            assertEquals(1,prior.size());
                            assertEquals(missing,prior.getFirst().disposition());
                            MbdcOwnershipPostgresTest.assertPast(List.of(),original);
                        } else {
                            assertEquals(prior,original);
                            if (persisted.proofs<persisted.next) {
                                assertEquals(com.zerored.gmie.storage.OperationalEvidenceJournal.Disposition.UNRESOLVED,
                                        original.getFirst().disposition());
                                assertTrue(original.getFirst().observation().isEmpty());
                                assertTrue(original.getFirst().visible().isEmpty());
                            }
                        }
                        assertTrue(journal.history(feed.stream,subject,cut(Instant.now())).getFirst().observation().isPresent());
                        assertEquals(next,producer.send(message(pin,tick(next),false)).get(10,TimeUnit.SECONDS).offset());
                        replacement.ready(++next);
                        feed.counts((int)next,0,(int)next);
                        replacement.run("STOP");
                    }
                }
            }
        }
    }

    private static void lockStep(Connection db,String table) throws Exception {
        assertTrue(Set.of("normalized_evidence","mbdc_position").contains(table));
        sql("""
                CREATE FUNCTION fixture_hold() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN PERFORM pg_advisory_xact_lock(30857); RETURN NEW; END $$;
                CREATE TRIGGER fixture_wait AFTER INSERT OR UPDATE ON %s
                    FOR EACH ROW EXECUTE FUNCTION fixture_hold()
                """.formatted(table));
        try (var stmt=db.createStatement()) {
            stmt.execute("SELECT pg_advisory_lock(30857)");
        }
    }

    private static void waitForSql(Connection db) throws Exception {
        long began=System.nanoTime();
        try (var stmt=db.createStatement()) {
            while (ms(began)<10000) {
                try (var r=stmt.executeQuery("""
                        SELECT count(*) FROM pg_locks WHERE locktype='advisory' AND objid=30857 AND NOT granted
                          AND pg_backend_pid()=ANY(pg_blocking_pids(pid))
                        """)) {
                    assertTrue(r.next());
                    if (r.getInt(1)==1) return;
                }
                TimeUnit.MILLISECONDS.sleep(10);
            }
        }
        fail("No database waiter at the requested cut");
    }

    private static void releaseStep(Connection db,String table,BrokerPin pin) throws Exception {
        try (var stmt=db.createStatement()) {
            stmt.setQueryTimeout(5);
            stmt.execute("SELECT pg_advisory_unlock(30857)");
            // The terminated process's server-side transaction must resolve before inspecting its effects.
            stmt.execute("SELECT id FROM mbdc_subscription WHERE id='"+pin.subscription()+"' FOR UPDATE");
        }
        sql("DROP TRIGGER fixture_wait ON "+table+"; DROP FUNCTION fixture_hold()");
    }

    @Test void correctionResumeAndFirstEditionDuplicatesAcrossTransfers() throws Exception {
        var feed=new Feed("process-corrections",true);
        var journal=feed.reopen();
        var bars=feed.grant(BARS);
        var root=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.STORED,feed.append(journal,bars,0,root));
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        var subject=root.claim().revision().logicalId();
        var original=cut(Instant.now());
        var known=journal.history(feed.stream,subject,original);
        try (var admin=Admin.create(broker());var producer=offers();var db=db("migrator",FIXTURE).getConnection()) {
            db.setSchema("gmie_operational");
            var pin=subscribe(admin,feed,CHANGES,0);
            try (var a=new ReaderChild(plan(feed,pin));var b=new ReaderChild(plan(feed,pin))) {
                a.ready(0);
                standby(b);
                a.run("ARM before-admit_owned_mbdc");
                send(producer,pin,0,"change1",false);
                a.until(0,v -> v.paused().equals("before-admit_owned_mbdc"));
                var before=snapshot(db,pin);
                transfer("correction",db,pin,a,b,before,1,2,System.nanoTime());
                a.run("RESUME");
                assertEquals(1,a.until(0,v -> v.state().equals("FENCED")).fences());
                var firstCut=cut(Instant.now());
                var current=journal.history(feed.stream,subject,firstCut);
                MbdcOwnershipPostgresTest.assertPast(known,journal.history(feed.stream,subject,original));
                a.run("STOP");
                a.run("START");
                var owner=b;
                var other=a;
                int next=1;
                for (int group=0;group<4;group++) {
                    standby(other);
                    before=snapshot(db,pin);
                    long start=System.nanoTime();
                    owner.run("STOP");
                    for (int i=0;i<32;i++) send(producer,pin,next++,"change1",false);
                    transfer("F31",db,pin,owner,other,before,next,2,start);
                    assertEquals(next-1,a.view(0).duplicates()+b.view(0).duplicates());
                    assertEquals(current,journal.history(feed.stream,subject,firstCut));
                    owner.run("START");
                    var old=owner;
                    owner=other;
                    other=old;
                }
                send(producer,pin,next,"change2",false);
                owner.ready(next+1);
                MbdcOwnershipPostgresTest.assertPast(current,journal.history(feed.stream,subject,firstCut));
                assertEquals(3,journal.history(feed.stream,subject,cut(Instant.now())).size());
                feed.counts(3,0,next+2);
                System.out.println("GMIE03B firstCorrectionCopies="+(next-1)+" conflict=0 resumeFenced=1");
            }
        }
    }
}

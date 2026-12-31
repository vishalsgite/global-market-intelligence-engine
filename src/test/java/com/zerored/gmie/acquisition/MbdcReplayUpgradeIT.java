package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.cut;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Explicit -Dtest only. A fresh, separately labelled, disposable production-contract fixture is required. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcReplayUpgradeIT {
    @Test void populatedV10RemainsReadableAndConflictsStayQuarantinedAfterRestart() throws Exception {
        var container=System.getenv(FIXTURE+"CONTAINER");
        var label=System.getenv(FIXTURE+"LABEL");
        assertTrue(container.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        assertEquals(container,docker("ps","-q","--no-trunc","--filter","id="+container,"--filter","label=gmie.fixture="+label));
        var migrator=db("migrator",FIXTURE);
        var old=Flyway.configure().dataSource(migrator).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .cleanDisabled(true).target("10").load();
        assertEquals(10,old.migrate().migrationsExecuted);
        var feed=new Feed("upgrade",false);
        var prior=feed.reopen();
        var pin=feed.grant(TICKS);
        // Digest measured with the original V10 mapper on the unpadded identified vector.
        var decoded=packet(feed,0,CLOSE.minusSeconds(1));
        var digest="66f725e7d18bd091d351538c41d1bb8546cb029be678422aa6332019c8395b87";
        assertEquals("mbdc-tick-v2:"+digest,decoded.claim().reason());
        var oldClaim=new Observation.Claim(decoded.claim().revision(),decoded.claim().change(),
                decoded.claim().predecessor(),"mbdc-tick-v1:"+digest);
        var oldClocks=new java.util.EnumMap<>(decoded.temporal().clocks());
        var field=TemporalEvidence.Field.PRODUCER_DURABLE;
        var stamp=oldClocks.get(field);
        oldClocks.put(field,TemporalEvidence.Stamp.exact(stamp.bounds().orElseThrow().latest(),
                stamp.origin(),"mbdc-authenticated-broker-read-witness"));
        var legacy=new TemporalEvidence(oldClocks,decoded.temporal().valid(),decoded.temporal().effective());
        var current=new Observation(oldClaim,decoded.category(),decoded.role(),decoded.value(),legacy,
                decoded.provenance(),decoded.quality(),decoded.coverage());
        var id=current.claim().revision().logicalId();
        var other=packet(feed,1,CLOSE.minusSeconds(1),"000000000385","000000000386");
        var otherId=other.claim().revision().logicalId();
        assertEquals(Admission.STORED,feed.append(prior,pin,0,current,""));
        assertEquals(Admission.STORED,feed.append(prior,pin,1,other,""));
        assertEquals(2,prior.witness(feed.stream));
        var at=cut(Instant.now());
        var historical=prior.history(feed.stream,id,at);
        var previous=prior.history(feed.stream,otherId,at);
        assertTrue(historical.getFirst().observation().isPresent());
        assertTrue(previous.getFirst().observation().isPresent());
        assertEquals(Admission.CONFLICT,feed.append(prior,pin,2,
                packet(feed,2,CLOSE.minusSeconds(1),"000000000385","000000000386","123.12","123.13"),""));
        feed.counts(2,1,2);
        // Seed the old JDBC nearest-microsecond index projection without touching the exact document.
        var timed=new Feed("legacy-clock",false);
        var tick=timed.grant(TICKS);
        var wire=new String(MbdcProductionContractPostgresTest.fixture("live"),java.nio.charset.StandardCharsets.UTF_8)
                .replace("04:00:11Z","04:00:11.999999999Z").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var precise=timed.decode(wire,TICKS,0,CLOSE,java.util.Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.STORED,timed.append(prior,tick,0,precise,""));
        MbdcProductionContractPostgresTest.sql("UPDATE normalized_evidence SET source_at='2026-01-07T04:00:12Z' WHERE stream_id='"
                +timed.stream.id()+"'");
        assertEquals(1,prior.witness(timed.stream));
        OperationalRepository.migrate(migrator,feed.installation,OperationalRepository.Environment.PRODUCTION);
        var upgraded=feed.reopen();
        assertEquals(Admission.DUPLICATE,timed.append(upgraded,tick,1,precise));
        var different=timed.decode(new String(wire,java.nio.charset.StandardCharsets.UTF_8)
                .replace("999999999","999999998").getBytes(java.nio.charset.StandardCharsets.UTF_8),
                TICKS,2,CLOSE,java.util.Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.CONFLICT,timed.append(upgraded,tick,2,different));
        timed.counts(1,1,2);
        assertEquals(Admission.CONFLICT,feed.append(upgraded,pin,2,other));
        assertEquals(2L,upgraded.nextPosition(feed.stream,pin).orElseThrow());
        var overnight=packet(feed,0,CLOSE);
        assertEquals(Admission.DUPLICATE,feed.append(upgraded,pin,0,overnight));
        assertEquals(historical,upgraded.history(feed.stream,id,at));
        feed.counts(2,1,2);

        var start=System.nanoTime();
        docker("stop","--time","12",container);
        assertThrows(OperationalRepository.Unavailable.class,() -> upgraded.nextPosition(feed.stream,pin));
        docker("start",container);
        var endpoint=docker("port",container,"5432/tcp");
        assertTrue(endpoint.matches("127[.]0[.]0[.]1:[0-9]+"));
        var runtime=db("runtime",FIXTURE);
        runtime.setPortNumbers(new int[]{Integer.parseInt(endpoint.substring(endpoint.indexOf(':')+1))});
        var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(20);
        OperationalRepository recovered=null;
        while (System.nanoTime()<deadline) {
            try {
                recovered=OperationalRepository.open(runtime,feed.installation,OperationalRepository.Environment.PRODUCTION);
                break;
            } catch (OperationalRepository.Unavailable starting) {
                // Bounded readiness backoff only, never used to qualify evidence.
                TimeUnit.MILLISECONDS.sleep(100);
            }
        }
        assertNotNull(recovered);
        var restarted=new OperationalEvidenceJournal(recovered,Clock.systemUTC());
        assertEquals(2L,restarted.nextPosition(feed.stream,pin).orElseThrow());
        long recoveredAt=System.nanoTime();
        assertEquals(Admission.DUPLICATE,feed.append(restarted,pin,0,overnight));
        assertEquals(historical,restarted.history(feed.stream,id,at));
        assertEquals(previous,restarted.history(feed.stream,otherId,at));
        assertEquals(OperationalEvidenceJournal.Disposition.CONFLICT,
                restarted.history(feed.stream,otherId,cut(Instant.now())).getFirst().disposition());
        System.out.printf(java.util.Locale.ROOT,"GMIE02A restartMs=%.1f replayAndThreeReadsMs=%.1f%n",
                (recoveredAt-start)/1e6,(System.nanoTime()-recoveredAt)/1e6);
        feed.counts(2,1,2);
    }
}

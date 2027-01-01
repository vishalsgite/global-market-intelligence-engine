package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.tick;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.cut;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Separate fresh project. Compare the same retained rows, approval editions and active lease. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcWitnessUpgradeIT {
    @Test void pendingEvidenceSurvivesUpgradeAndCostsRemainObservable() throws Exception {
        var migrator=db("migrator",FIXTURE);
        var old=Flyway.configure().dataSource(migrator).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .cleanDisabled(true).target("16").load();
        assertEquals(16,old.migrate().migrationsExecuted);
        var feed=new Feed("sweep",false);
        var pin=feed.grant(TICKS);
        try (var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            var app=OperationalRepository.open(pool,feed.installation,OperationalRepository.Environment.PRODUCTION);
            var journal=new OperationalEvidenceJournal(app,Clock.systemUTC());
            for (int i=0;i<2400;i++) {
                var fact=feed.decode(tick(i),TICKS,i,CLOSE,Optional.empty()).fact().orElseThrow();
                assertEquals(Admission.STORED,feed.append(journal,pin,i,fact));
                if ((i+1)%200==0) assertEquals(200,feed.owners.witness(journal,feed.stream));
                if (i==199 || i==2399) measure("initial"+(i+1),feed,journal,pin);
            }
            var first=feed.decode(tick(0),TICKS,0,CLOSE,Optional.empty()).fact().orElseThrow();
            var pending=feed.decode(tick(2400),TICKS,2400,CLOSE,Optional.empty()).fact().orElseThrow();
            assertEquals(Admission.STORED,feed.append(journal,pin,2400,pending));
            assertEquals(Admission.DUPLICATE,feed.append(journal,pin,2401,pending));
            var at=cut(Instant.now());
            var original=journal.history(feed.stream,first.claim().revision().logicalId(),at);
            var subject=pending.claim().revision().logicalId();
            var known=journal.history(feed.stream,subject,at);
            assertEquals(OperationalEvidenceJournal.Disposition.UNRESOLVED,known.getFirst().disposition());
            OperationalRepository.migrate(migrator,feed.installation,OperationalRepository.Environment.PRODUCTION);
            try (var session=migrator.getConnection();var stmt=session.createStatement();
                 var version=stmt.executeQuery("SELECT count(*) FROM gmie_operational.flyway_schema_history WHERE version='17' AND success")) {
                assertTrue(version.next());
                assertEquals(1,version.getInt(1));
            }
            assertEquals(2402,journal.nextPosition(feed.stream,pin).orElseThrow());
            assertEquals(1,feed.owners.witness(journal,feed.stream));
            assertEquals(known,journal.history(feed.stream,subject,at));
            assertEquals(original,journal.history(feed.stream,first.claim().revision().logicalId(),at));
            assertTrue(journal.history(feed.stream,subject,cut(Instant.now())).getFirst().observation().isPresent());
            assertEquals(Admission.DUPLICATE,feed.append(journal,pin,2402,pending));
            measure("upgraded2401",feed,journal,pin);
            feed.counts(2401,0,2403);
        }
    }

    private static void measure(String phase,Feed feed,OperationalEvidenceJournal journal,
                                OperationalEvidenceJournal.BrokerPin pin) throws Exception {
        try (var db=db("migrator",FIXTURE).getConnection();var stmt=db.createStatement()) {
            db.setSchema("gmie_operational");
            for (String table:List.of("normalized_evidence","mbdc_delivery","normalized_witness")) stmt.execute("ANALYZE "+table);
            String query;
            try (var rows=stmt.executeQuery("""
                    SELECT prosrc FROM pg_proc WHERE proname='witness_owned_mbdc'
                        AND pronamespace='gmie_operational'::regnamespace
                    """)) {
                assertTrue(rows.next());
                query=rows.getString(1);
            }
            // SELECT only. This constant-argument plan can differ from the cached PL/pgSQL statement.
            query=query.substring(query.indexOf("INSERT INTO normalized_witness")+"INSERT INTO normalized_witness".length(),
                    query.indexOf("ON CONFLICT DO NOTHING")).replace("p_subscription","'"+pin.subscription()+"'::uuid")
                    .replace("p_stream","'"+feed.stream.id()+"'::uuid").replace("p_batch","256");
            try (var rows=stmt.executeQuery("EXPLAIN (ANALYZE,BUFFERS,TIMING OFF) "+query)) {
                while (rows.next()) {
                    var line=rows.getString(1);
                    if (line.contains("actual rows") || line.contains("Execution Time") || line.contains("Buffers:"))
                        System.out.println("GMIE03B plan="+phase+" "+line.strip());
                }
            }
        }
        long[] cost=new long[60];
        for (int i=-5;i<cost.length;i++) {
            long start=System.nanoTime();
            assertEquals(0,feed.owners.witness(journal,feed.stream));
            if (i>=0) cost[i]=System.nanoTime()-start;
        }
        Arrays.sort(cost);
        System.out.printf(Locale.ROOT,"GMIE03B sweep=%s n=60 p50=%.3f p95=%.3f max=%.3f%n",
                phase,cost[29]/1e6,cost[56]/1e6,cost[59]/1e6);
    }
}

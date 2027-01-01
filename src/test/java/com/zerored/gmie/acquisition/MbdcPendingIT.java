package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcWitnessGrowthIT.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Cross-subscription cost of a known, deliberately unsettled population. No synthetic bulk row is served. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcPendingIT {
    @Test void foreignPendingRowsCannotConsumeTheEligibleBatch() throws Exception {
        var migrator=db("migrator",FIXTURE);
        var previous=Flyway.configure().dataSource(migrator).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .cleanDisabled(true).target("18").load();
        assertEquals(18,previous.migrate().migrationsExecuted);
        var feed=new Feed("deferred",false);
        var foreign=feed.grant(TICKS);
        var pin=feed.grant(TICKS);
        try(var c=db("migrator",FIXTURE).getConnection();var s=c.createStatement();
            var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            c.setSchema("gmie_operational");
            var journal=new OperationalEvidenceJournal(OperationalRepository.supervised(pool,feed.installation),Clock.systemUTC());
            var current=feed.owners.bind(journal,pin);
            int n=0,offset=0;
            for(int size:new int[]{0,1000,10000,50000,100000}) {
                for(int i=n;i<size;i+=2000) add(c,feed,foreign,i,Math.min(size,i+2000));
                n=size;
                s.execute("ANALYZE mbdc_pending_witness");
                var fact=feed.decode(MbdcFreshCapacityIT.tick(offset),TICKS,offset,CLOSE,Optional.empty()).fact().orElseThrow();
                assertEquals(OperationalRepository.Admission.STORED,feed.append(journal,pin,offset++,fact));
                if (size==0) {
                    OperationalRepository.migrate(migrator,feed.installation,OperationalRepository.Environment.PRODUCTION);
                    assertEquals(1,journal.nextPosition(feed.stream,pin).orElseThrow());
                }
                plan(c,feed,pin,"foreign-"+size);
                long start=System.nanoTime();
                assertEquals(1,current.witness(feed.stream));
                long first=System.nanoTime();
                assertEquals(0,current.witness(feed.stream));
                System.out.printf("GMIE03D pending=%d oneUs=%d idleUs=%d%n",size,(first-start)/1000,(System.nanoTime()-first)/1000);
                assertEquals(offset,journal.nextPosition(feed.stream,pin).orElseThrow());
            }
            assertEquals(n,journal.nextPosition(feed.stream,foreign).orElseThrow());
            var denied=feed.owners.bind(journal,foreign);
            // An eligible row behind an expired prefix must remain reachable.
            assertEquals(512,s.executeUpdate("""
                    UPDATE normalized_evidence SET expires_at=admitted_at
                    WHERE revision<lpad(to_hex(512),64,'0') AND document='{}'::jsonb
                    """));
            plan(c,feed,foreign,"eligible-tail");
            assertEquals(256,denied.witness(feed.stream));
            try(var r=s.executeQuery("SELECT min(revision),max(revision) FROM normalized_witness WHERE revision<lpad(to_hex(100000),64,'0')")) {
                assertTrue(r.next());
                assertEquals("%064x".formatted(512),r.getString(1));
                assertEquals("%064x".formatted(767),r.getString(2));
            }
            MbdcProductionContractPostgresTest.sql("UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='"
                    +foreign.subscription()+"'");
            long start=System.nanoTime();
            assertEquals(0,denied.witness(feed.stream));
            System.out.println("GMIE03D revokedUs="+(System.nanoTime()-start)/1000);
            try(var r=s.executeQuery("SELECT count(*) FROM mbdc_pending_witness")) {
                assertTrue(r.next());
                assertEquals(n-256,r.getInt(1));
            }
            feed.counts(n+offset,0,n+offset);
            long cleanup=System.nanoTime();
            for(int i=0;i<2;i++) {
                try(var r=s.executeQuery("SELECT purge_normalized('"+feed.stream.id()+"',256)")) {
                    assertTrue(r.next());
                    assertEquals(256,r.getInt(1));
                }
            }
            long vacuum=System.nanoTime();
            s.execute("VACUUM (ANALYZE) mbdc_pending_witness");
            System.out.printf("GMIE03D purgeUs=%d vacuumUs=%d%n",(vacuum-cleanup)/1000,(System.nanoTime()-vacuum)/1000);
            try(var r=s.executeQuery("SELECT count(*) FROM mbdc_pending_witness")) {
                assertTrue(r.next());
                assertEquals(n-768,r.getInt(1));
            }
            feed.counts(n+offset-512,0,n+offset-512);
            assertEquals(n,journal.nextPosition(feed.stream,foreign).orElseThrow());
        }
    }
}

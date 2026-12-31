package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.V15MarketFixture;
import java.time.Instant;
import java.util.Optional;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Explicit selector only. Requires the verifier's fresh database. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcLeaseUpgradeIT {
    @Test void populatedV15KeepsOffsetsLineageHistoryAndRemovesOldWritePrivileges() throws Exception {
        var migrator=db("migrator",FIXTURE);
        var old=Flyway.configure().dataSource(migrator).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational").createSchemas(false)
                .cleanDisabled(true).target("15").load();
        assertEquals(15,old.migrate().migrationsExecuted);
        var feed=new Feed("lease-upgrade",false);
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var bar=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty());
        var first=feed.decode(fixture("change1"),CHANGES,0,CLOSE,Optional.of(bar));
        var child=feed.decode(fixture("change2"),CHANGES,1,CLOSE,Optional.of(first));
        var before=feed.reopen();
        try (var runtime=db("runtime",FIXTURE).getConnection()) {
            assertEquals("STORED",V15MarketFixture.write(runtime,feed.stream,bars,bar.fact().orElseThrow(),0,
                    OPEN,OPEN.plusSeconds(300),CLOSE,feed.binding(BARS).reference()));
            assertEquals("STORED",V15MarketFixture.write(runtime,feed.stream,changes,first.fact().orElseThrow(),0,
                    OPEN,OPEN.plusSeconds(300),CLOSE,feed.binding(CHANGES).reference()));
            assertEquals(2,before.witness(feed.stream));
        }
        var at=cut(Instant.now());
        var subject=bar.fact().orElseThrow().claim().revision().logicalId();
        var historic=before.history(feed.stream,subject,at);
        assertEquals(2,historic.size());
        OperationalRepository.migrate(migrator,feed.installation,OperationalRepository.Environment.PRODUCTION);
        var upgraded=feed.reopen();
        assertEquals(1,upgraded.nextPosition(feed.stream,bars).orElseThrow());
        assertEquals(1,upgraded.nextPosition(feed.stream,changes).orElseThrow());
        assertEquals(historic,upgraded.history(feed.stream,subject,at));
        try (var runtime=db("runtime",FIXTURE).getConnection(); var stmt=runtime.createStatement();
                var result=stmt.executeQuery("""
                  SELECT count(*),bool_or(has_function_privilege(current_user,p.oid,'EXECUTE'))
                  FROM pg_proc p WHERE pronamespace='gmie_operational'::regnamespace
                    AND proname IN ('admit_pinned_mbdc','exclude_pinned_mbdc','witness_independent','mbdc_assert_owner')
                  """)) {
            assertTrue(result.next());
            assertEquals(4,result.getInt(1));
            assertFalse(result.getBoolean(2));
        }
        assertEquals(OperationalRepository.Admission.DUPLICATE,feed.append(upgraded,bars,1,bar.fact().orElseThrow()));
        assertEquals(OperationalRepository.Admission.STORED,feed.append(upgraded,changes,1,child.fact().orElseThrow()));
        assertEquals(1,feed.owners.witness(upgraded,feed.stream));
        MbdcOwnershipPostgresTest.assertPast(historic,upgraded.history(feed.stream,subject,at));
        assertEquals(3,upgraded.history(feed.stream,subject,cut(Instant.now())).size());
        feed.counts(3,0,4);
        try (var connection=migrator.getConnection(); var stmt=connection.createStatement()) {
            for (String query:java.util.List.of(
                    "SELECT id FROM gmie_operational.mbdc_subscription WHERE id='"+bars.subscription()+"' FOR UPDATE",
                    "SELECT generation FROM gmie_operational.mbdc_reader_lease WHERE subscription='"+bars.subscription()+"'")) {
                try (var plan=stmt.executeQuery("EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF, SUMMARY OFF) "+query)) {
                    boolean singleton=false;
                    while (plan.next()) {
                        var line=plan.getString(1);
                        if (line.contains("Scan")) {
                            singleton|=line.contains("actual rows=1 loops=1");
                            System.out.println("GMIE02C plan="+line.strip());
                        }
                    }
                    assertTrue(singleton);
                }
            }
        }
    }
}

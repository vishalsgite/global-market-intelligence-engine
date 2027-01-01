package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.sql.Connection;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** SQL cardinality probe only. Payload-free synthetic rows are never decoded or served. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcWitnessGrowthIT {
    private static void add(Connection c,Feed feed,BrokerPin pin,int start,int end) throws Exception {
        try(var stmt=c.createStatement()) {
            stmt.setQueryTimeout(60);
            assertEquals(end-start,stmt.executeUpdate("""
                WITH ins AS (
                    INSERT INTO normalized_evidence
                    SELECT p.stream_id,lpad(to_hex(n),64,'0'),lpad(to_hex(n),64,'0'),NULL,'ORIGINAL',
                       '%1$s'::timestamptz+n*interval '10 milliseconds',statement_timestamp(),
                       LEAST(p.ends_at,statement_timestamp()+make_interval(secs=>p.retention_seconds)),
                       '{}'::jsonb,'{}'::jsonb,p.edition
                    FROM evidence_permission p CROSS JOIN generate_series(%2$d,%3$d-1) n
                    WHERE p.stream_id='%4$s' RETURNING stream_id,revision)
                INSERT INTO mbdc_delivery(subscription,source_offset,stream_id,revision,scope_edition)
                SELECT i.subscription,('x'||right(e.revision,8))::bit(32)::int,e.stream_id,e.revision,i.edition
                    FROM ins e CROSS JOIN mbdc_instrument_scope i WHERE i.subscription='%5$s'
                """.formatted(OPEN,start,end,feed.stream.id(),pin.subscription())));
            stmt.execute("INSERT INTO mbdc_position VALUES('"+pin.subscription()+"',"+end
                    +") ON CONFLICT(subscription) DO UPDATE SET next_offset=excluded.next_offset");
        }
    }

    private static void plan(Connection c,Feed feed,BrokerPin pin,String tag) throws Exception {
        try(var stmt=c.createStatement()) {
            stmt.setQueryTimeout(30);
            for(var name:List.of("normalized_evidence","normalized_witness","mbdc_delivery"))
                stmt.execute("ANALYZE "+name);
            String body;
            try(var rows=stmt.executeQuery("SELECT prosrc FROM pg_proc WHERE proname='witness_owned_mbdc' AND pronamespace='gmie_operational'::regnamespace")) {
                assertTrue(rows.next());
                body=rows.getString(1);
            }
            var phrase="INSERT INTO normalized_witness";
            var q=body.substring(body.indexOf(phrase)+phrase.length(),body.indexOf("ON CONFLICT DO NOTHING"))
                    .replace("p_subscription","'"+pin.subscription()+"'::uuid")
                    .replace("p_stream","'"+feed.stream.id()+"'::uuid").replace("p_batch","256");
            try(var rows=stmt.executeQuery("EXPLAIN (ANALYZE,BUFFERS,TIMING OFF) "+q)) {
                while(rows.next()) {
                    String row=rows.getString(1).strip();
                    if(row.contains("actual rows") || row.contains("Buffers:") || row.contains("Execution Time") || row.contains("Sort Method"))
                        System.out.println("GMIE03C plan="+tag+" "+row);
                }
            }
        }
    }

    private static void measure(OperationalEvidenceJournal owner,Feed feed,String tag) {
        long[] costs=new long[11];
        for(int i=-2;i<costs.length;i++) {
            long start=System.nanoTime();
            assertEquals(0,owner.witness(feed.stream));
            if(i>=0) costs[i]=System.nanoTime()-start;
        }
        Arrays.sort(costs);
        System.out.printf(Locale.ROOT,"GMIE03C trial=%s p50=%.3f max=%.3f%n",tag,costs[5]/1e6,costs[10]/1e6);
    }

    @Test void retainedHistoryAndBacklog() throws Exception {
        var migrator=db("migrator",FIXTURE);
        var old=Flyway.configure().dataSource(migrator).defaultSchema("gmie_operational")
                .schemas("gmie_operational").locations("classpath:db/gmie-operational")
                .createSchemas(false).cleanDisabled(true).target("17").load();
        assertEquals(17,old.migrate().migrationsExecuted);
        var feed=new Feed("scale",false);
        var provision=java.nio.file.Files.readString(java.nio.file.Path.of("scripts","operational-continuity.sql"));
        assertThrows(OperationalRepository.Unavailable.class,feed::reopen);
        var rejected=assertThrows(AssertionError.class,() -> MbdcProductionContractPostgresTest.sql(provision));
        assertTrue(rejected.getMessage().contains("Unverified legacy installation"));
        // The test administrator takes the independent source measurements.
        MbdcProductionContractPostgresTest.sql("""
                SELECT concat_ws(':',g.installation,g.environment,c.system_identifier,d.oid,
                    'gmie_operational.normalized_evidence'::regclass::oid,k.timeline_id,pg_current_wal_insert_lsn()) pin
                FROM public.gmie_operational_installation g,pg_control_system() c,
                     pg_control_checkpoint() k,pg_database d WHERE d.datname=current_database() \\gset
                SET gmie.v17_anchor=:'pin';
                """+provision);
        var pin=feed.grant(TICKS);
        try(var c=migrator.getConnection();var s=c.createStatement();
            var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            c.setSchema("gmie_operational");
            var repository=OperationalRepository.open(pool,feed.installation,OperationalRepository.Environment.PRODUCTION);
            var journal=new OperationalEvidenceJournal(repository,Clock.systemUTC());
            var owner=feed.owners.bind(journal,pin);
            int count=0;
            for(int size:new int[]{0,1000,10000,50000,100000}) {
                if(size>0) {
                    for(int i=count;i<size;i+=2000) add(c,feed,pin,i,Math.min(i+2000,size));
                    for(int i=count;i<size;i+=2000) assertEquals(Math.min(size-i,2000),s.executeUpdate("""
                        INSERT INTO normalized_witness
                        SELECT stream_id,revision,pg_xact_commit_timestamp(xmin),clock_timestamp()
                        FROM normalized_evidence WHERE stream_id='%s' AND revision>=lpad(to_hex(%d),64,'0')
                                                AND revision<lpad(to_hex(%d),64,'0')
                        """.formatted(feed.stream.id(),i,Math.min(size,i+2000))));
                }
                count=size;
                plan(c,feed,pin,"v17-"+size);
                measure(owner,feed,"v17-"+size);
            }
            add(c,feed,pin,count,count+2048);
            plan(c,feed,pin,"pending");
            long migration=System.nanoTime();
            OperationalRepository.migrate(migrator,feed.installation,OperationalRepository.Environment.PRODUCTION);
            System.out.println("GMIE03C migrationMs="+(System.nanoTime()-migration)/1000000);
            s.execute("ANALYZE mbdc_pending_witness");
            plan(c,feed,pin,"v18-2048");
            for(int i=0;i<8;i++) {
                long start=System.nanoTime();
                assertEquals(256,owner.witness(feed.stream));
                System.out.println("GMIE03C backlog="+i+" us="+(System.nanoTime()-start)/1000);
            }
            plan(c,feed,pin,"v18-drained");
            measure(owner,feed,"drained");
            add(c,feed,pin,count+2048,count+2049);
            plan(c,feed,pin,"v18-tail");
            assertEquals(1,owner.witness(feed.stream));
            try(var rows=s.executeQuery("SELECT count(*) FROM mbdc_pending_witness")) {
                assertTrue(rows.next());
                assertEquals(0,rows.getInt(1));
            }
            feed.counts(count+2049,0,count+2049);
            try(var rows=s.executeQuery("""
                SELECT pg_total_relation_size('mbdc_pending_witness'),pg_total_relation_size('normalized_evidence'),
                    pg_total_relation_size('normalized_witness'),temp_files,temp_bytes FROM pg_stat_database
                    WHERE datname=current_database()
                """)) {
                assertTrue(rows.next());
                System.out.printf("GMIE03C bytes pending=%d evidence=%d proofs=%d dbTempFiles=%d dbTempBytes=%d%n",
                        rows.getLong(1),rows.getLong(2),rows.getLong(3),rows.getLong(4),rows.getLong(5));
            }
        }
    }
}

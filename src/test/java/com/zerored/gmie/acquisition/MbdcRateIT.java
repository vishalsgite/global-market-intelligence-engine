package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.util.*;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** One disposable broker per invocation. A saturated rung drains before any other population. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcRateIT {
    private static void sample(String label,Connection observer,ReaderChild child) throws Exception {
        var sizes=new StringJoiner(" ");
        try(var s=observer.createStatement()) {
            s.setQueryTimeout(5);
            try(var rows=s.executeQuery("""
                    SELECT relname,pg_table_size(oid),pg_indexes_size(oid),pg_wal_lsn_diff(pg_current_wal_lsn(),'0/0')
                    FROM pg_class WHERE relnamespace='gmie_operational'::regnamespace AND relkind='r'
                    AND relname IN ('mbdc_delivery','mbdc_position','normalized_evidence','normalized_witness',
                        'mbdc_pending_witness','mbdc_cursor_disposition') ORDER BY relname
                    """)) {
                long wal=0;
                while(rows.next()) {
                    sizes.add(rows.getString(1)+"="+rows.getLong(2)+"/"+rows.getLong(3));
                    wal=rows.getLong(4);
                }
                assertTrue(wal>0);
                sizes.add("wal="+wal);
            }
            try(var rows=s.executeQuery("""
                    SELECT sum(n_dead_tup),sum(autovacuum_count),
                        (SELECT temp_bytes FROM pg_stat_database WHERE datname=current_database()),
                        (SELECT count(*) FROM pg_locks WHERE NOT granted AND database=
                            (SELECT oid FROM pg_database WHERE datname=current_database()))
                    FROM pg_stat_user_tables WHERE schemaname='gmie_operational'
                    """)) {
                assertTrue(rows.next());
                sizes.add("dead="+rows.getLong(1)).add("vacuums="+rows.getLong(2))
                        .add("tempBytes="+rows.getLong(3)).add("waiting="+rows.getLong(4));
            }
        }
        System.out.println("GMIE03D resources="+label+" "+sizes+" "+child.stats());
    }

    @Test void ladder() throws Exception {
        boolean soak=Boolean.getBoolean("gmie.reader.soak");
        int steady=Integer.getInteger("gmie.steady",5);
        assertTrue(Set.of(2,5,8).contains(steady));
        var feed=new Feed("ladder",true);
        if (soak) sql("SET ROLE gmie_ops_rights; UPDATE evidence_permission SET ends_at=clock_timestamp()+interval '45 minutes' WHERE stream_id='"+feed.stream.id()+"'");
        try(var admin=Admin.create(broker());var producer=offers();var observer=db("migrator",FIXTURE).getConnection()) {
            var pin=subscribe(admin,feed,TICKS,0,soak?45:10);
            var cfg=ReaderChild.plan(feed,pin);
            try(var child=new ReaderChild(cfg)) {
                child.ready(0);
                window("warm",observer,producer,pin,0,30,5,i->message(pin,tick(i),false));
                int count=30;
                if (!soak) child.run("PROFILE");
                sample("warm",observer,child);
                int[] rates={2,10,25,50,100,150,200,250,500,1000};
                var total=new LatencyLedger(18000);
                long begin=System.nanoTime();
                for(int i=0;i<(soak?30:rates.length);i++) {
                    int rate=soak?steady:rates[i];
                    int n=soak?rate*60:Math.min(1000,rate*(rate==10?12:6));
                    int from=count;
                    int late=measure("fresh"+i,observer,producer,pin,from,n,rate,
                            j->message(pin,tick(from+j),false),soak?total:null);
                    count+=n;
                    var v=child.ready(count);
                    assertEquals(count,v.stored());
                    assertEquals(count,v.witnessed());
                    assertEquals(0,v.duplicates()+v.excluded()+v.fences()+v.retries());
                    sample("fresh"+i,observer,child);
                    if (late>n/5) {
                        System.out.printf("GMIE03D stop rate=%d outstanding=%d/%d%n",rate,late,n);
                        break;
                    }
                }
                feed.counts(count,0,count);
                if (soak) {
                    assertEquals(steady*1800+30,count);
                    System.out.printf("GMIE03D soak n=%d wallMs=%d %s%n",count-30,(System.nanoTime()-begin)/1000000,total);
                } else {
                    int base=count;
                    int copies=100;
                    window("duplicate",observer,producer,pin,base,copies,10,i->message(pin,tick(base-1),false));
                    sample("duplicate",observer,child);
                    window("exclusion",observer,producer,pin,base+copies,copies,10,i->message(pin,tick(base+i),true));
                    sample("exclusion",observer,child);
                    var observed=child.ready(base+copies*2);
                    assertEquals(copies,observed.excluded());
                    assertEquals(copies,observed.duplicates());
                    assertEquals(count,observed.witnessed());
                    assertEquals(0,observed.fences()+observed.retries());
                    feed.counts(count,0,count+copies);
                    System.out.println("GMIE03D profile "+child.profile());
                }
                System.out.println("GMIE03D final "+child.view(0));
            }
        }
    }
}

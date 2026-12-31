package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.fixture;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Explicit -Dtest only. Same marker-checked, disposable installation as the broker contract suite. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcAdmissionCostIT {
    private static final int WARM=32, N=200;
    private static final int[] STAMPS={0,300,301,302,310,311};

    private static byte[] shifted(String wire,int bucket) {
        // Replace later instants first so bucket 1 cannot be shifted twice.
        for (int i=STAMPS.length-1;i>=0;i--) {
            var at=OPEN.plusSeconds(STAMPS[i]);
            wire=wire.replace(at.toString(),at.plusSeconds(bucket*300L).toString());
        }
        return wire.getBytes(StandardCharsets.UTF_8);
    }

    @Test void measure() throws Exception {
        var until=OPEN.plusSeconds(72000);
        var feed=new Feed("cost",true,until);
        if (!Boolean.getBoolean("gmie.cost.pooled")) {
            measure(feed, until, feed.reopen());
            return;
        }
        var limits = new com.zerored.gmie.storage.OperationalConnections(4, java.time.Duration.ofSeconds(3),
                java.time.Duration.ofMinutes(10));
        try (var pool = limits.open(OperationalQuotePostgresTest.db("runtime", FIXTURE))) {
            var store = OperationalRepository.open(pool, feed.installation, OperationalRepository.Environment.PRODUCTION);
            measure(feed, until, new com.zerored.gmie.storage.OperationalEvidenceJournal(store, java.time.Clock.systemUTC()));
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
            System.out.println("GMIE03A physicalAtEnd=" + pool.getHikariPoolMXBean().getTotalConnections());
        }
    }

    private void measure(Feed feed, java.time.Instant until,
                         com.zerored.gmie.storage.OperationalEvidenceJournal journal) throws Exception {
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var bar=new String(fixture("bar"),StandardCharsets.UTF_8);
        var change=new String(fixture("change1"),StandardCharsets.UTF_8);
        var wal = diagnostics(feed, bars.subscription(), null);
        var mx=ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        long cpu=0,bytes=0;
        long[][] ns=new long[4][N];
        for (int i=0;i<WARM+N;i++) {
            if (i==WARM) {
                cpu=mx.getCurrentThreadCpuTime();
                bytes=mx.getCurrentThreadAllocatedBytes();
            }
            var wire=shifted(bar,i);
            var revision=shifted(change,i);
            long a=System.nanoTime();
            var original=feed.decode(wire,BARS,2L*i,until,Optional.empty());
            var correction=feed.decode(revision,CHANGES,i,until,Optional.of(original));
            long b=System.nanoTime();
            var first=feed.append(journal,bars,2L*i,original.fact().orElseThrow());
            long c=System.nanoTime();
            var corrected=feed.append(journal,changes,i,correction.fact().orElseThrow());
            long d=System.nanoTime();
            var duplicate=feed.append(journal,bars,2L*i+1,original.fact().orElseThrow());
            long e=System.nanoTime();
            assertEquals(Admission.STORED,first);
            assertEquals(Admission.STORED,corrected);
            assertEquals(Admission.DUPLICATE,duplicate);
            if (i>=WARM) {
                ns[0][i-WARM]=b-a;
                ns[1][i-WARM]=c-b;
                ns[2][i-WARM]=d-c;
                ns[3][i-WARM]=e-d;
            }
        }
        System.out.printf(Locale.ROOT,"GMIE02A threadCpuMs=%.2f allocated=%d%n",
                (mx.getCurrentThreadCpuTime()-cpu)/1e6,mx.getCurrentThreadAllocatedBytes()-bytes);
        feed.counts(2*(WARM+N),0,3*(WARM+N));
        int k=0;
        for (String stage : new String[]{"decodePair","original","correction","duplicate"}) {
            var sample=ns[k++];
            Arrays.sort(sample);
            ReaderMeasurements.print(stage, Arrays.stream(sample).boxed().toList());
            System.out.printf(Locale.ROOT,"GMIE02A %s n=%d p50=%.3f p95=%.3f p99=%.3f ms rate=%.1f/s%n",
                    stage,N,sample[99]/1e6,sample[189]/1e6,sample[197]/1e6,N*1e9/Arrays.stream(sample).sum());
        }
        diagnostics(feed, bars.subscription(), wal);
    }

    // Keep statistics, fresh-table and retained-history plan checks outside the timed loop.
    private static String diagnostics(Feed feed, java.util.UUID subscription, String initial) throws Exception {
        try (var session = OperationalQuotePostgresTest.db("migrator", FIXTURE).getConnection();
             var query = session.createStatement()) {
            session.setSchema("gmie_operational");
            String mark;
            try (var rows = query.executeQuery("SELECT pg_current_wal_lsn(), current_setting('fsync'), current_setting('synchronous_commit')")) {
                rows.next();
                mark = rows.getString(1);
                assertEquals("on", rows.getString(2));
                assertEquals("on", rows.getString(3));
            }
            if (initial != null) {
                try (var wal = session.prepareStatement("SELECT pg_wal_lsn_diff(?::pg_lsn,?::pg_lsn)")) {
                    wal.setString(1, mark);
                    wal.setString(2, initial);
                    try (var rows = wal.executeQuery()) {
                        rows.next();
                        System.out.println("GMIE03A clusterWalBytes=" + rows.getLong(1));
                    }
                }
                try (var rows = query.executeQuery("""
                        SELECT relname,n_live_tup,n_dead_tup,autovacuum_count FROM pg_stat_user_tables
                        WHERE schemaname='gmie_operational' AND relname IN ('mbdc_position','normalized_evidence','mbdc_delivery')
                        """)) {
                    while (rows.next()) System.out.printf("GMIE03A table=%s live=%d dead=%d auto=%d%n",
                            rows.getString(1),rows.getLong(2),rows.getLong(3),rows.getLong(4));
                }
            }
            for (String table : java.util.List.of("mbdc_delivery", "normalized_evidence")) {
                String select = table.equals("mbdc_delivery")
                        ? "SELECT revision FROM mbdc_delivery WHERE subscription=? AND source_offset=100"
                        : "SELECT admitted_at FROM normalized_evidence WHERE stream_id=? AND expires_at<=now()";
                try (var plan = session.prepareStatement("EXPLAIN (ANALYZE, BUFFERS, TIMING OFF) " + select)) {
                    plan.setObject(1, table.equals("mbdc_delivery") ? subscription : feed.stream.id());
                    try (var rows = plan.executeQuery()) {
                        while (rows.next()) {
                            String line = rows.getString(1).strip();
                            if (line.contains(" Scan ") || line.startsWith("Buffers:") || line.startsWith("Execution Time:"))
                                System.out.printf("GMIE03A loaded=%b %s%n",initial != null,line);
                        }
                    }
                }
            }
            return mark;
        }
    }
}

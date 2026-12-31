package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.fixture;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var journal=feed.reopen();
        var bar=new String(fixture("bar"),StandardCharsets.UTF_8);
        var change=new String(fixture("change1"),StandardCharsets.UTF_8);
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
            System.out.printf(Locale.ROOT,"GMIE02A %s n=%d p50=%.3f p95=%.3f p99=%.3f ms rate=%.1f/s%n",
                    stage,N,sample[99]/1e6,sample[189]/1e6,sample[197]/1e6,N*1e9/Arrays.stream(sample).sum());
        }
    }
}

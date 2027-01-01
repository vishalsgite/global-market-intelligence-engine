package com.zerored.gmie.acquisition;

import java.util.Arrays;

/** Bounded test-only controller times in ns. DB deltas remain in their own clock domain. */
final class LatencyLedger {
    private static final int[] LIMITS={10,25,50,100,250,500,1000,2000};
    private final long[][] samples;
    private final int[] bins=new int[LIMITS.length+1];
    private int used,worst;
    LatencyLedger(int capacity) {
        if (capacity<1 || capacity>18000) throw new IllegalArgumentException();
        samples=new long[5][capacity];
    }

    void add(long due,long send,long ack,long commit,long seen,long proof) {
        if (send<due || ack<send || commit<send || seen<commit || proof<0 || used>=samples[0].length)
            throw new IllegalArgumentException("Invalid controller timing or exceeded sample limit");
        samples[0][used]=seen-due;
        samples[1][used]=send-due;
        samples[2][used]=ack-send;
        samples[3][used]=commit-send;
        samples[4][used]=proof;
        if (samples[0][used]>samples[0][worst]) worst=used;
        int i=0;
        while (i<LIMITS.length && samples[0][used]>LIMITS[i]*1_000_000L) i++;
        bins[i]++;
        used++;
    }

    private long rank(long[] sorted,int partsPerThousand) {
        if (used*partsPerThousand<1000 || used*(1000-partsPerThousand)<1000) return -1;
        return sorted[(used*partsPerThousand+999)/1000-1]/1000;
    }

    int[] buckets() { return bins.clone(); }

    @Override public String toString() {
        if (used==0) throw new IllegalStateException("No samples");
        var result=new StringBuilder("bins=").append(Arrays.toString(bins)).append(" worst=").append(worst);
        String[] stages={"due","dispatch","publish","commit","proof"};
        for(int i=0;i<samples.length;i++) {
            var sorted=Arrays.copyOf(samples[i],used);
            Arrays.sort(sorted);
            result.append(' ').append(stages[i]).append("Us=");
            for(int p:new int[]{500,900,950,990,999}) result.append(rank(sorted,p)).append('/');
            result.append(sorted[used-1]/1000).append('/').append(samples[i][worst]/1000);
        }
        return result.toString();
    }
}

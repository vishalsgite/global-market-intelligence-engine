package com.zerored.gmie.acquisition;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class LatencyLedgerTest {
    @Test void boundariesAreInclusiveAndMissesCannotDisappear() {
        var ledger=new LatencyLedger(16);
        for(long ms:new int[]{10,25,50,100,250,500,1000,2000}) {
            long end=ms*1_000_000;
            for(int i=0;i<=1;i++) ledger.add(0,1,3,2,end+i,0);
        }
        assertArrayEquals(new int[]{1,2,2,2,2,2,2,2,1},ledger.buckets());
        assertTrue(ledger.toString().contains("dueUs=100000/2000000/-1/-1/-1/2000000/"));
        assertThrows(IllegalArgumentException.class,()->ledger.add(0,1,2,3,4,0));
        assertThrows(IllegalArgumentException.class,()->new LatencyLedger(1).add(0,2,1,3,4,0));
    }
}

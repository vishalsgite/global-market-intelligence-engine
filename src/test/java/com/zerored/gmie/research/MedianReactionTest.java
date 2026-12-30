package com.zerored.gmie.research;

import static com.zerored.gmie.research.MedianReaction.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MedianReactionTest {
    private static final Protocol PLAN = new Protocol("test","spot-5m","fraction","fixture-margin","fixture-power",
            new BigDecimal("0.01"),new BigDecimal("0.05"),8);
    private static Block block(int id, String number) {
        return new Block("b"+id,PLAN.stratum(),PLAN.unit(),Support.COMPLETE,Optional.of(new BigDecimal(number)));
    }
    private static ArrayList<Block> vector(String... values) {
        var result = new ArrayList<Block>();
        for (String v : values) result.add(block(result.size(),v));
        return result;
    }

    @Test void exactIntervalsKeepMaterialitySeparateFromDifference() {
        var result = evaluate(PLAN,vector("0.003","0.004","0.002","0.002","0.003","0.005","0.001","0.006"));
        // For eight independent signs the tail masses are 1/256, 9/256, 37/256.
        assertEquals(new Interval(new BigDecimal("0.002"),new BigDecimal("0.005")),result.equivalenceInterval().orElseThrow());
        assertEquals(new Interval(new BigDecimal("0.001"),new BigDecimal("0.006")),result.differenceInterval().orElseThrow());
        assertEquals(Equivalence.INSIDE,result.equivalence());
    }

    @Test void wideNullAndBoundaryAreNotEquivalent() {
        for (var limit : new String[]{"0.01","0.20"}) {
            var result = evaluate(PLAN,vector("-"+limit,"-"+limit,"0","0","0","0",limit,limit));
            assertEquals(Equivalence.NOT_ESTABLISHED,result.equivalence());
        }
    }

    @Test void adverseSupportCannotDisappearFromTheDenominator() {
        var sample = vector("0","0","0","0","0","0","0");
        assertEquals(Equivalence.INSUFFICIENT_EVIDENCE,evaluate(PLAN,sample).equivalence());
        sample.add(block(7,"0"));
        for (var support : new Support[]{Support.CONFOUNDED,Support.MISSING,Support.DEPENDENT}) {
            sample.add(new Block("extra",PLAN.stratum(),PLAN.unit(),support,Optional.empty()));
            var result = evaluate(PLAN,sample);
            assertEquals(9,result.planned());
            assertEquals(8,result.complete());
            assertTrue(result.equivalenceInterval().isEmpty());
            sample.removeLast();
        }
        sample.add(sample.getFirst());
        assertThrows(IllegalArgumentException.class,()->evaluate(PLAN,sample));
        sample.removeLast();
        sample.add(new Block("other",PLAN.stratum(),"points",Support.COMPLETE,Optional.of(BigDecimal.ZERO)));
        assertThrows(IllegalArgumentException.class,()->evaluate(PLAN,sample));
    }

    @Test void enumerateIndependentSignsAgainstExactTailCoverage() {
        for (int n=8;n<=16;n++) {
            var sample = new ArrayList<Block>();
            for (int k=0;k<n;k++) sample.add(block(k,Integer.toString(k)));
            var result = evaluate(PLAN,sample);
            var lower = result.equivalenceInterval().orElseThrow().lower().intValueExact();
            int missed = 0, tighter = 0;
            for (int pattern=0;pattern<(1<<n);pattern++) {
                if (Integer.bitCount(pattern)<=lower) missed++;
                if (Integer.bitCount(pattern)<=lower+1) tighter++;
            }
            assertTrue(20*missed <= (1<<n));
            assertTrue(20*tighter > (1<<n));
        }
    }
}

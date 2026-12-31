package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.Category;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

final class ReplaySequenceTest {
    private static final long SEED=0x020A2026L;

    @Test void chronologicalPrefixOracleAgainstShuffledDeliveriesAndHistoricalCuts() {
        var random=new Random(SEED);
        var rights=privileges(DATASET,Category.MARKET);
        var request=Entitlement.Request.withoutRetention(scope(DATASET,Category.MARKET,Entitlement.Operation.RESEARCH));
        var eligibility=new Eligibility(rights,policies());
        var dataset=dataset(DATASET);
        int eligible=0;
        for (int trial=0;trial<512;trial++) {
            // Four editions and a terminal withdrawal. Each is first known ten seconds apart.
            var original=market(DATASET,"trial-"+trial,START);
            var chain=new ArrayList<QualifiedRevision>();
            chain.add(qualify(original,rights));
            for (int i=1;i<=4;i++) {
                var change=i==4 ? Observation.Change.WITHDRAWAL : Observation.Change.CORRECTION;
                var fact=revised(original,"edition-"+i,change,chain.getLast().observation().claim().revision(),START.plusSeconds(i*10L));
                chain.add(qualify(i==4 ? fact : IdentityRevisionTest.withValue(fact,BigDecimal.valueOf(10+i)),rights));
            }
            var delivered=new ArrayList<Integer>();
            for (int step=0;step<24;step++) {
                delivered.add(random.nextInt(5));
                if (step%4==0) Collections.shuffle(delivered,random);
                int candidate=delivered.get(random.nextInt(delivered.size()));
                int second=random.nextInt(17)*10+1;
                // Independent integer model. Use first-known seconds and a set of visible indices.
                // Gaps in a prefix invalidate it. Repetition cannot extend the 120 s age budget.
                int mask=0;
                var history=new ArrayList<QualifiedRevision>();
                for (int edition:delivered) {
                    if (edition*10<second) mask|=1<<edition;
                    if (edition!=candidate) history.add(chain.get(edition));
                }
                boolean expected=candidate<4 && mask==(2<<candidate)-1 && second-(candidate*10-5)<=120;
                var result=eligibility.evaluate(chain.get(candidate),dataset,cut(second),request,history);
                assertEquals(expected,result.eligible(),"seed="+SEED+" trial="+trial+" step="+step);
                if (expected) {
                    eligible++;
                    assertEquals(candidate+1,result.lineage().size());
                    for (int i=0;i<=candidate;i++) assertEquals(chain.get(i).observation().claim().revision(),
                            result.lineage().get(i).reference());
                }
                Collections.reverse(history);
                assertEquals(result.eligible(),eligibility.evaluate(chain.get(candidate),dataset,cut(second),request,history).eligible());
            }
            var reinstated=revised(original,"invalid",Observation.Change.CORRECTION,
                    chain.getLast().observation().claim().revision(),START.plusSeconds(50));
            assertEquals(RevisionRules.Status.INVALID_RELATIONSHIP,
                    RevisionRules.evaluate(qualify(reinstated,rights),chain,Set.of()));
            var changed=IdentityRevisionTest.withValue(original,BigDecimal.valueOf(11));
            assertEquals(RevisionRules.Status.CONFLICT,RevisionRules.evaluate(qualify(changed,rights),chain,Set.of()));
            assertEquals(RevisionRules.Status.DUPLICATE_DELIVERY,
                    RevisionRules.evaluate(chain.getFirst(),List.of(chain.getFirst()),Set.of()));
        }
        assertTrue(eligible>0);
        System.out.printf("GMIE02A seed=%d transitions=12288 eligible=%d%n",SEED,eligible);
    }
}

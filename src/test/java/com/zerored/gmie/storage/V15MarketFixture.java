package com.zerored.gmie.storage;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.Set;

/** Invoke the released V15 entry point on the legacy installation only. */
public final class V15MarketFixture {
    private V15MarketFixture() { }

    private static String document(Observation fact,boolean assertion) {
        var times=fact.temporal();
        var clocks=new EnumMap<Field,TemporalEvidence.Stamp>(Field.class);
        clocks.putAll(times.clocks());
        clocks.remove(Field.CONSUMER_DURABLE);
        if (assertion) clocks.keySet().removeAll(Set.of(Field.RESPONSE_GENERATED,Field.RECEIPT,Field.FIRST_OBSERVED,
                Field.FIRST_KNOWN,Field.QUALIFICATION,Field.AVAILABILITY,Field.ASSESSMENT,Field.PRODUCER_DURABLE));
        return EvidenceDocument.encode(new Observation(fact.claim(),fact.category(),fact.role(),fact.value(),
                new TemporalEvidence(clocks,times.valid(),times.effective()),fact.provenance(),fact.quality(),fact.coverage()));
    }

    public static String write(Connection runtime,OperationalEvidenceJournal.Stream stream,
                               OperationalEvidenceJournal.BrokerPin pin,Observation fact,long offset,
                               Instant start,Instant end,Instant receipt,String binding) throws SQLException {
        var dataset=stream.dataset();
        var key=new String[]{"MBDC","MBDC",dataset.id().name(),"STREAM","MARKET",dataset.definitionVersion(),
                dataset.entitlementReference(),"LIVE"};
        var claim=fact.claim();
        try (var stmt=runtime.prepareStatement("""
                SELECT gmie_operational.admit_pinned_mbdc(?,?,?,?,?,?,?,?::text[],?,?,?,?,?,?::jsonb,?::jsonb,
                    'KITE',?,234,?,?,?,?,NULL,NULL)
                """)) {
            var args=new Object[]{pin.subscription(),pin.cluster(),pin.topicId(),pin.topic(),pin.partition(),offset,
                    stream.id(),key,claim.revision().logicalId().key(),claim.revision().revisionId().key(),
                    claim.predecessor().map(r -> r.revisionId().key()).orElse(null),claim.change().name(),
                    end.atOffset(ZoneOffset.UTC),document(fact,false),document(fact,true),new java.util.UUID(123,99),
                    receipt.atOffset(ZoneOffset.UTC),start.atOffset(ZoneOffset.UTC),end.atOffset(ZoneOffset.UTC),binding};
            for (int i=0;i<args.length;i++) stmt.setObject(i+1,args[i]);
            try (var result=stmt.executeQuery()) {
                result.next();
                return result.getString(1);
            }
        }
    }
}

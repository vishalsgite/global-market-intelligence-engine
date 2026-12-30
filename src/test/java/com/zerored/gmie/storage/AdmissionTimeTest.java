package com.zerored.gmie.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.*;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AdmissionTimeTest {
    @Test void onlyAnObservedAdvanceCanResolveAnAuthenticatedAdmissionTie() {
        var now = Instant.EPOCH;
        var stamp = TemporalEvidence.Stamp.exact(now, TemporalEvidence.Origin.CONTEMPORANEOUS, "receipt");
        var field = TemporalEvidence.Field.QUALIFICATION;
        var evidence = new TemporalEvidence(Map.of(field,stamp),Optional.empty(),Optional.empty());
        var frozen = Clock.fixed(now,ZoneOffset.UTC);
        var stalled = OperationalEvidenceJournal.admissionTime(frozen,evidence,true);
        var cut = new TemporalEvidence.Cut(stalled,stalled,TemporalEvidence.Mode.LIVE,
                TemporalEvidence.Use.KNOWN_CONTEXT,Optional.empty());
        assertEquals(TemporalEvidence.Reason.ORDER_UNPROVEN,TemporalEvidence.check(field,stamp,cut,Duration.ZERO).reason());
        var advancing = new Clock() {
            private int reads;
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
            public Instant instant() { return now.plusMillis(7L * reads++); }
        };
        assertEquals(now.plusMillis(7),OperationalEvidenceJournal.admissionTime(advancing,evidence,true));
        assertEquals(now.minusSeconds(1),OperationalEvidenceJournal.admissionTime(
                Clock.offset(frozen,Duration.ofSeconds(-1)),evidence,true));
    }
}

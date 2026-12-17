package com.zerored.gmie.evidence;

import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.temporal.TemporalEvidence.Bounds;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Receipt-only proof for authorized synthetic news monitoring. Carries no article or current interpretation. */
public record DeliveryReceipt(RevisionRef edition, Bounds received, Optional<Instant> journalVisibleAt) {
    public DeliveryReceipt {
        Objects.requireNonNull(edition);
        Objects.requireNonNull(received);
        Objects.requireNonNull(journalVisibleAt);
    }

    public record Lookup(Optional<DeliveryReceipt> witness, boolean knownLater) {
        public Lookup {
            Objects.requireNonNull(witness);
            if (witness.isPresent() && knownLater) throw new IllegalArgumentException("A witnessed receipt cannot be excluded");
        }

        public static Lookup unresolved() { return new Lookup(Optional.empty(), false); }
    }

    public static Lookup from(Observation fact, Optional<Instant> journalVisibleAt) {
        return new Lookup(Optional.ofNullable(fact.temporal().clocks().get(Field.RECEIPT)).flatMap(Stamp::bounds)
                .map(bounds -> new DeliveryReceipt(fact.claim().revision(), bounds, journalVisibleAt)), false);
    }

    /** Existing qualification must reach a valid revision decision before an obsolete edition can prove delivery. */
    public static boolean qualified(Eligibility.Decision decision) {
        return decision.eligible() || decision.reason() == Eligibility.Reason.REVISION && decision.revision()
                .filter(Set.of(RevisionRules.Status.SUPERSEDED, RevisionRules.Status.WITHDRAWN,
                        RevisionRules.Status.REPEATED_PUBLICATION)::contains).isPresent();
    }
}

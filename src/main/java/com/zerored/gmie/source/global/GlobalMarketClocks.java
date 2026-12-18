package com.zerored.gmie.source.global;

import static com.zerored.gmie.temporal.TemporalEvidence.Field.*;

import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Objects;
import java.util.Optional;

/** Source assertion, delivery, and qualification clocks remain independent. */
public record GlobalMarketClocks(Optional<Stamp> observed, Optional<Stamp> revision, Optional<Stamp> providerUpdate,
        Optional<Stamp> responseGenerated, Stamp received, Stamp firstKnown, Stamp qualified) {
    public GlobalMarketClocks {
        Objects.requireNonNull(observed);
        Objects.requireNonNull(revision);
        Objects.requireNonNull(providerUpdate);
        Objects.requireNonNull(responseGenerated);
        Objects.requireNonNull(received);
        Objects.requireNonNull(firstKnown);
        Objects.requireNonNull(qualified);
    }

    boolean knownWithOrigin(TemporalEvidence.Origin origin) {
        return observed.isPresent() && sourceOrder().stream().allMatch(stamp ->
                stamp.origin() == origin && stamp.bounds().isPresent());
    }

    boolean consistent() {
        var evidence = sourceOrder();
        for (int i = 1; i < evidence.size(); i++) {
            var later = evidence.get(i);
            for (int j = 0; j < i; j++) {
                var earlier = evidence.get(j);
                if (earlier.bounds().orElseThrow().latest().isAfter(later.bounds().orElseThrow().earliest())
                        || earlier.position().filter(left -> later.position()
                                .filter(right -> right.stream().equals(left.stream()) && right.offset() < left.offset())
                                .isPresent()).isPresent()) {
                    return false;
                }
            }
        }
        return true;
    }

    private java.util.List<Stamp> sourceOrder() {
        var evidence = new ArrayList<Stamp>(7);
        observed.ifPresent(evidence::add);
        revision.ifPresent(evidence::add);
        providerUpdate.ifPresent(evidence::add);
        responseGenerated.ifPresent(evidence::add);
        evidence.add(received);
        evidence.add(firstKnown);
        evidence.add(qualified);
        return evidence;
    }

    TemporalEvidence temporal(Optional<TemporalEvidence.Window> validity) {
        var stamps = new EnumMap<Field, Stamp>(Field.class);
        stamps.put(PROVIDER_OBSERVATION, observed.orElseThrow());
        revision.ifPresent(stamp -> stamps.put(SOURCE_REVISION, stamp));
        providerUpdate.ifPresent(stamp -> stamps.put(PROVIDER_UPDATE, stamp));
        responseGenerated.ifPresent(stamp -> stamps.put(RESPONSE_GENERATED, stamp));
        stamps.put(FIRST_OBSERVED, received);
        stamps.put(RECEIPT, received);
        stamps.put(FIRST_KNOWN, firstKnown);
        stamps.put(QUALIFICATION, qualified);
        // The qualifier stamp is the conservative local bound after the independently checked source and delivery chain.
        stamps.put(AVAILABILITY, qualified);
        return new TemporalEvidence(stamps, validity, Optional.empty());
    }
}

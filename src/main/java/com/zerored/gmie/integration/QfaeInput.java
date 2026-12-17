package com.zerored.gmie.integration;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog;
import java.util.List;
import java.util.Optional;

/** Optional released-analytics port. The private QFAE shadow and its legacy transports are outside this port. */
public final class QfaeInput {
    private QfaeInput() { }

    public static ContextModel.Recipe summary(String key, ContextModel.Analytics definition,
            DomesticAuthority nifty, List<EventEvidence.Pointer> editions) {
        if (nifty.underlying() != DomesticAuthority.Underlying.NIFTY_50
                || !definition.instrument().equals(nifty.instrument().id())
                || definition.authorityReference().filter(nifty.reference()::equals).isEmpty()
                || definition.access() == ContextModel.Access.RELEASED_FIXTURE && editions.isEmpty() || editions.size() > 32
                || editions.stream().anyMatch(pointer -> !pointer.key().dataset().provider().synthetic()
                    || pointer.category() != SourceCatalog.Category.ECONOMIC)) {
            throw new IllegalArgumentException("Unqualified released-analytics fixture scope");
        }
        // The context engine independently verifies the exact authorized definition marker and clocks.
        return new ContextModel.Recipe(key, Observation.Role.MACRO_BACKGROUND, definition, editions, Optional.empty());
    }
}

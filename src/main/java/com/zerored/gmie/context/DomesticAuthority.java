package com.zerored.gmie.context;

import static com.zerored.gmie.context.ContextModel.key;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.context.ContextModel.MarketOrigin;
import com.zerored.gmie.context.ContextModel.Support;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Synthetic domestic reference definition. The authorized publication must attest its entire versioned binding. */
public record DomesticAuthority(String version, DatasetId marketDataset, Instrument instrument, Underlying underlying,
        MarketOrigin origin, String calendar, DatasetId calendarDataset, Window effective, Set<Role> permittedRoles, Pointer proof) {

    public enum Underlying { NIFTY_50, INDIA_VIX }

    public DomesticAuthority {
        version = identifier(version);
        Objects.requireNonNull(marketDataset);
        Objects.requireNonNull(instrument);
        Objects.requireNonNull(underlying);
        Objects.requireNonNull(origin);
        calendar = identifier(calendar);
        Objects.requireNonNull(calendarDataset);
        Objects.requireNonNull(effective);
        Objects.requireNonNull(proof);
        permittedRoles = Set.copyOf(permittedRoles);
        if (!matches(underlying, origin, instrument) || !marketDataset.provider().synthetic() || !calendarDataset.provider().synthetic()
                || proof.category() != Category.PUBLICATION || proof.role().isPresent()
                || proof.key().dataset().equals(marketDataset) || permittedRoles.isEmpty()
                || !Set.of(Role.CURRENT_MARKET, Role.OVERNIGHT, Role.LAST_VERIFIED_CLOSE, Role.HISTORICAL_RESEARCH)
                        .containsAll(permittedRoles)) {
            throw new IllegalArgumentException("Invalid synthetic domestic instrument authority");
        }
    }

    public static boolean matches(Underlying underlying, MarketOrigin origin, Instrument instrument) {
        return switch (origin) {
            case S1_NIFTY_SPOT -> underlying == Underlying.NIFTY_50 && instrument.basis() == Basis.CASH_INDEX;
            case S1_NIFTY_FUTURES -> underlying == Underlying.NIFTY_50 && instrument.basis() == Basis.FUTURES_CONTRACT;
            case S1_INDIA_VIX -> underlying == Underlying.INDIA_VIX && instrument.basis() == Basis.CASH_INDEX;
            case EXTERNAL -> false;
        };
    }

    public String reference() {
        return key("ctx-domestic-v1", version, marketDataset.toString(), instrument.toString(), underlying.name(), origin.name(),
                calendar, calendarDataset.toString(), effective.toString(),
                permittedRoles.stream().map(Enum::name).sorted().toList().toString());
    }

    /** A separate reference publisher is pinned by the fixture configuration. Market recipes cannot grant authority. */
    public record Registry(DatasetId publisher, List<DomesticAuthority> definitions) {
        public Registry {
            Objects.requireNonNull(publisher);
            if (!publisher.provider().synthetic() || definitions.size() > 64
                    || definitions.stream().anyMatch(definition -> !definition.proof().key().dataset().equals(publisher))) {
                throw new IllegalArgumentException("Untrusted synthetic domestic definition publisher");
            }
            definitions = definitions.stream().sorted(Comparator.comparing(DomesticAuthority::reference)
                    .thenComparing(value -> value.proof().revision().revisionId().key())).toList();
        }
    }

    public record Proof(DomesticAuthority definition, Support evidence) { }
}

package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Category;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Edition;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Normalized;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Sample;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Use;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** The only transport-to-observation bridge in this phase. The existing v2 mapper owns native identity. */
public final class FixtureQuoteNormalization {
    public record Binding(String upstreamKey, Instrument instrument, GlobalSession session, Use role) {
        public Binding {
            ProviderRequest.checkGlobalKey(upstreamKey);
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(session);
            if (role != Use.CURRENT && role != Use.OVERNIGHT) throw new IllegalArgumentException("A quote cannot attest a verified close");
        }
    }

    public record Result(ProviderAcquisition.Diagnostics diagnostics, Optional<Normalized> normalized) { }

    private FixtureQuoteNormalization() { }

    public static Result acquire(ProviderAcquisition runtime, ProviderAcquisition.Plan plan, GlobalMarketOfflineMapper mapper,
            Binding binding) {
        if (!runtime.fixtureQuoteAllowed(plan)) throw new IllegalArgumentException("Quote normalization requires a synthetic transport lane");
        var result = runtime.fetch(plan);
        var normalized = result.items().stream().filter(ProviderPayloads.Quote.class::isInstance)
                .map(ProviderPayloads.Quote.class::cast).filter(item -> item.instrument().equals(binding.upstreamKey())).findFirst()
                .flatMap(quote -> quote.lastTrade().filter(ignored -> runtime.canNormalize(plan))
                        .flatMap(observed -> map(plan.dataset(), mapper, binding, quote, observed, runtime.fixtureTime()).normalized()));
        return new Result(result.diagnostics(), normalized);
    }

    static GlobalMarketOfflineMapper.Result map(SourceCatalog.DatasetId dataset, GlobalMarketOfflineMapper mapper, Binding binding,
            ProviderPayloads.Quote quote, Instant observed, Instant qualified) {
        return map(dataset, mapper, binding, quote, observed, qualified, "wire-qualification");
    }

    static GlobalMarketOfflineMapper.Result map(SourceCatalog.DatasetId dataset, GlobalMarketOfflineMapper mapper, Binding binding,
            ProviderPayloads.Quote quote, Instant observed, Instant qualified, String proof) {
        var instrument = binding.instrument();
        var source = stamp(observed, "wire-observation");
        var receipt = stamp(quote.received(), "wire-receipt");
        // This single response supplies neither an edition nor a revision marker. Conflicting content with the same
        // observation time is withheld by existing exact-edition conflict rules rather than manufacturing a correction.
        var clocks = new GlobalMarketClocks(Optional.of(source), Optional.empty(), Optional.empty(),
                quote.generated().map(value -> stamp(value, "wire-generation")), receipt, receipt, stamp(qualified, proof));
        return mapper.map(new Sample(dataset, GlobalMarketOfflineMapper.SCHEMA, instrument.id(), instrument.basis(),
                instrument.unit(), instrument.currency(), Category.QUOTE, binding.role(), "quote-" + observed.toEpochMilli(),
                new Edition("first", Observation.Change.ORIGINAL, Optional.empty()), Optional.of(quote.value()),
                Observation.Coverage.OBSERVED, binding.session().id(), binding.session().sessionDate(), Optional.empty(),
                Optional.empty(), clocks));
    }

    private static Stamp stamp(Instant value, String witness) { return Stamp.exact(value, Origin.SYNTHETIC, witness); }
}

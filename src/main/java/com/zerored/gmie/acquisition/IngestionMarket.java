package com.zerored.gmie.acquisition;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Category;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Edition;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Normalized;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Sample;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Use;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Configured fixture instrument and completion evidence. Wire data cannot certify a session or a final bar. */
public record IngestionMarket(GlobalMarketOfflineMapper mapper, List<FixtureQuoteNormalization.Binding> quoteBindings,
        List<CompletedBar> bars, Optional<GlobalMarketRoute> route) {
    public IngestionMarket(GlobalMarketOfflineMapper mapper, List<FixtureQuoteNormalization.Binding> quoteBindings,
                           List<CompletedBar> bars) {
        this(mapper, quoteBindings, bars, Optional.empty());
    }
    public IngestionMarket {
        Objects.requireNonNull(mapper);
        quoteBindings = List.copyOf(quoteBindings);
        bars = List.copyOf(bars);
        if (quoteBindings.size() > 64 || bars.size() > 256
                || route.isPresent() != (quoteBindings.isEmpty() && bars.isEmpty())
                || route.filter(bound -> bound.mapper() != mapper).isPresent()) {
            throw new IllegalArgumentException("Invalid bounded market authority");
        }
    }

    /** A single independently configured daily session. Multi-session aggregation needs a separate authority. */
    public record CompletedBar(String upstreamKey, Instrument instrument, GlobalSession session, OffsetDateTime start,
            Instant end, String sourceEvent, Edition edition, Optional<Stamp> sourceRevision) {
        public CompletedBar {
            ProviderRequest.checkGlobalKey(upstreamKey);
            Objects.requireNonNull(instrument);
            Objects.requireNonNull(session);
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            sourceEvent = com.zerored.gmie.source.SourceCatalog.identifier(sourceEvent);
            Objects.requireNonNull(edition);
            Objects.requireNonNull(sourceRevision);
            if (session.window().filter(window -> window.from().equals(start.toInstant()) && window.until().equals(end)).isEmpty()
                    || !session.venue().equals(instrument.venue()) || !session.calendarVersion().equals(instrument.calendarVersion())
                    || !session.zone().getRules().getOffset(start.toInstant()).equals(start.getOffset())) {
                throw new IllegalArgumentException("Daily candle requires an exact fixture session");
            }
        }
    }

    record Outcome(OperationalIngestion.State state, Optional<Normalized> normalized) { }

    boolean completeQuoteScope(List<String> keys) {
        if (route.isPresent()) return route.get().completeScope(keys);
        return !quoteBindings.isEmpty() && java.util.Set.copyOf(keys).equals(
                quoteBindings.stream().map(FixtureQuoteNormalization.Binding::upstreamKey)
                        .collect(java.util.stream.Collectors.toSet()));
    }

    Outcome map(DatasetId dataset, ProviderRequest request, ProviderPayloads.Item payload, Instant now) {
        if (route.isPresent()) return route.get().map(request, payload, now);
        if (payload instanceof ProviderPayloads.Quote quote) {
            if (quote.lastTrade().isEmpty()) return withheld(OperationalIngestion.State.MISSING_CLOCK);
            var observed = quote.lastTrade().orElseThrow();
            var eligible = quoteBindings.stream().filter(binding -> binding.upstreamKey().equals(quote.instrument())
                    && binding.session().window().filter(window -> window.contains(observed)
                            && (binding.role() == Use.CURRENT ? window.contains(now) : !now.isBefore(window.until()))).isPresent()).toList();
            if (eligible.size() != 1) return withheld(OperationalIngestion.State.MISSING_AUTHORITY);
            return outcome(FixtureQuoteNormalization.map(dataset, mapper, eligible.getFirst(), quote, observed, now));
        }
        if (!(payload instanceof ProviderPayloads.Candle candle)) return withheld(OperationalIngestion.State.UNSUPPORTED);
        if (request.historyUnit().filter(ProviderRequest.Unit.DAYS::equals).isEmpty()) {
            return withheld(OperationalIngestion.State.MISSING_AUTHORITY);
        }
        var matching = bars.stream().filter(bar -> bar.upstreamKey().equals(candle.instrument()) && bar.start().equals(candle.start())
                && candle.received().isAfter(bar.end())).toList();
        if (matching.size() != 1) return withheld(OperationalIngestion.State.MISSING_AUTHORITY);
        var proof = matching.getFirst();
        var instrument = proof.instrument();
        var receipt = exact(candle.received(), "wire-candle-receipt");
        var clocks = new GlobalMarketClocks(Optional.of(exact(proof.end(), proof.session().id())), proof.sourceRevision(),
                Optional.empty(), Optional.empty(), receipt, receipt, exact(now, "wire-candle-qualification"));
        return outcome(mapper.map(new Sample(dataset, GlobalMarketOfflineMapper.SCHEMA, instrument.id(), instrument.basis(),
                instrument.unit(), instrument.currency(), Category.COMPLETED_CANDLE_CLOSE, Use.OVERNIGHT, proof.sourceEvent(),
                proof.edition(), Optional.of(candle.close()), Observation.Coverage.OBSERVED, proof.session().id(), proof.session().sessionDate(),
                Optional.of(new GlobalMarketOfflineMapper.Candle(candle.start().toInstant(), proof.end())), Optional.empty(), clocks)));
    }

    private static Stamp exact(Instant clock, String reference) { return Stamp.exact(clock, TemporalEvidence.Origin.SYNTHETIC, reference); }

    static Outcome outcome(GlobalMarketOfflineMapper.Result result) {
        return new Outcome(switch (result.disposition()) {
            case MAPPED -> OperationalIngestion.State.QUALIFIED;
            case MISSING_CLOCK -> OperationalIngestion.State.MISSING_CLOCK;
            case SOURCE_MISMATCH, UNKNOWN_INSTRUMENT, UNSUPPORTED_BASIS, UNIT_MISMATCH, SESSION_MISMATCH -> OperationalIngestion.State.MISSING_AUTHORITY;
            default -> OperationalIngestion.State.WITHHELD;
        }, result.normalized());
    }

    static Outcome withheld(OperationalIngestion.State state) { return new Outcome(state, Optional.empty()); }
}

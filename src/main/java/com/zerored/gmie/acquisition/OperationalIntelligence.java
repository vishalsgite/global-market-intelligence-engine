package com.zerored.gmie.acquisition;

import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.consumer.ConsumerExchange;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Internal assessment at a common cutoff. All evidence is read again through the configured engines. */
public final class OperationalIntelligence {
    public static final String VERSION = "fixture-operational-intelligence-v1";
    public enum State { AVAILABLE, DEGRADED }

    public record Request(String attempt, EventModel.Request events, List<SurpriseModel.Request> surprise,
            Optional<ConsumerContract.Request> news) {
        public Request {
            attempt = SourceCatalog.identifier(attempt);
            Objects.requireNonNull(events);
            surprise = List.copyOf(surprise);
            Objects.requireNonNull(news);
            if (surprise.size() > 16 || surprise.stream().anyMatch(value -> !value.cut().equals(events.cut())
                    || !value.horizon().equals(events.horizon()))
                    || news.filter(value -> !value.decision().equals(events.cut()) || !value.horizon().equals(events.horizon())).isPresent()) {
                throw new IllegalArgumentException("Intelligence requires one qualified decision cutoff and horizon");
            }
        }
    }

    public record Assessment(String version, Cut decision, EventModel.Horizon horizon, State state, Instant assessedAt,
            Duration assessmentDuration, EventModel.Assessment events, ContextModel.Manifest context,
            List<SurpriseModel.Assessment> surprise, Optional<ConsumerContract.Response> news) {
        public Assessment { surprise = List.copyOf(surprise); }
    }

    private final Clock clock;
    private final EventEngine events;
    private final MarketContextEngine context;
    private final Optional<SurpriseEngine> surprise;
    private final Optional<ConsumerExchange> news;
    private final HistoricalReconstruction history;

    public OperationalIntelligence(Clock clock, EventEngine events, MarketContextEngine context,
            Optional<SurpriseEngine> surprise, Optional<ConsumerExchange> news, HistoricalReconstruction history) {
        this.clock = Objects.requireNonNull(clock);
        this.events = Objects.requireNonNull(events);
        this.context = Objects.requireNonNull(context);
        this.surprise = Objects.requireNonNull(surprise);
        this.news = Objects.requireNonNull(news);
        this.history = Objects.requireNonNull(history);
    }

    /** Scheduled callers can gate assessment on an earlier observed commit; the engines still qualify each exact reference. */
    public Optional<Assessment> after(OperationalIngestion.Report report, Request request) {
        return report.commitObservedAt().filter(at -> at.isBefore(request.events().cut().decisionAt())).map(ignored -> assess(request));
    }

    public Assessment assess(Request request) {
        var started = clock.instant();
        var cut = request.events().cut();
        var horizon = request.events().horizon();
        if (cut.decisionAt().isAfter(started)) throw new IllegalArgumentException("Decision is after assessment start");
        var eventView = events.evaluate(request.events());
        var contextView = context.evaluate(new ContextModel.Request(request.attempt(), cut, horizon, Optional.empty())).manifest();
        var surprises = surprise.map(engine -> request.surprise().stream().map(engine::evaluate).toList()).orElseGet(List::of);
        var newsView = request.news().flatMap(query -> news.map(exchange -> exchange.retrieve(query)));
        var stamp = clock.instant();
        var elapsed = Duration.between(started, stamp);
        var degraded = !eventView.withheld().isEmpty()
                || contextView.domestic().calendar().state() != ContextModel.State.QUALIFIED
                || contextView.cells().stream().anyMatch(cell -> cell.state() != ContextModel.State.QUALIFIED)
                || surprises.size() != request.surprise().size()
                || surprises.stream().anyMatch(value -> value.outcome() != SurpriseModel.Case.A_MATCHED)
                || request.news().isPresent() && newsView.filter(view -> view.state() == ConsumerContract.ResponseState.AVAILABLE
                        && view.items().stream().allMatch(item -> item.coverageSufficient())).isEmpty();
        return new Assessment(VERSION, cut, horizon, degraded ? State.DEGRADED : State.AVAILABLE, stamp,
                elapsed.isNegative() ? Duration.ZERO : elapsed, eventView, contextView, surprises, newsView);
    }

    public Optional<Instant> releaseUntil(SourceCatalog.DatasetId dataset, String recipient, Instant now) {
        return history.releaseUntil(dataset, recipient, now);
    }

    public HistoricalReconstruction.Manifest reconstruct(HistoricalReconstruction.Request request) { return history.reconstruct(request); }
}

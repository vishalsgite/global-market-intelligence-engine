package com.zerored.gmie.consumer;

import static com.zerored.gmie.consumer.ConsumerAuthorization.sorted;
import static com.zerored.gmie.consumer.ConsumerAuthorization.witnesses;

import com.zerored.gmie.consumer.ConsumerContract.*;
import com.zerored.gmie.consumer.ConsumerPolicy.Field;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class ConsumerContext {
    private final Optional<ConsumerFixture.Context> configuration;
    private final Map<EventEvidence.Key, EventEvidence> readers;

    ConsumerContext(Optional<ConsumerFixture.Context> configuration, Map<EventEvidence.Key, EventEvidence> readers) {
        this.configuration = configuration;
        this.readers = readers;
    }

    List<Context> references(Request request, ConsumerAuthorization security) {
        var categories = request.categories().stream().filter(category -> switch (category) {
            case MACRO, GLOBAL_MARKET, SURPRISE, SESSION -> true;
            default -> false;
        }).sorted().toList();
        if (categories.isEmpty()) return List.of();
        var rights = security.exchange(Optional.empty(), request.decision(), Field.CONTEXT);
        if (rights.isEmpty()) return categories.stream().map(category -> unavailable(category, ContextState.AUTHORIZATION_DENIED)).toList();
        if (configuration.isEmpty()) return categories.stream().map(category -> unavailable(category, ContextState.UNAVAILABLE)).toList();

        var configured = configuration.orElseThrow();
        var surprise = categories.contains(Category.SURPRISE) ? configured.surpriseRelease().map(release ->
                new SurpriseModel.Request(release, request.decision(), request.horizon(), Optional.empty(), Optional.empty(), Optional.empty()))
                : Optional.<SurpriseModel.Request>empty();
        var manifest = configured.engine().evaluate(new ContextModel.Request(request.attemptId(), request.decision(), request.horizon(), surprise)).manifest();
        var output = new ArrayList<Context>();
        for (var category : categories) {
            if (category == Category.SURPRISE) {
                var result = manifest.surprise().flatMap(value -> surprise(value, request, security, rights.orElseThrow()));
                output.add(result.orElseGet(() -> unavailable(category, ContextState.UNAVAILABLE)));
            } else if (category == Category.SESSION) {
                var session = manifest.domestic().session().map(value -> new Session(value.id(), value.calendarVersion(), value.sessionDate(),
                        value.segment(), value.window(), manifest.domestic().fit()));
                output.add(manifest.domestic().calendar().support()
                        .map(value -> reference(category, manifest.id(), value, session, request, security, rights.orElseThrow()))
                        .orElseGet(() -> unavailable(category, ContextState.UNAVAILABLE)));
            } else {
                var selected = manifest.cells().stream().filter(cell -> configured.cells().get(cell.key()) == category).toList();
                if (selected.isEmpty()) output.add(unavailable(category, ContextState.UNAVAILABLE));
                selected.forEach(cell -> output.add(cell.state() == ContextModel.State.QUALIFIED && appropriate(category, cell)
                        ? cell.evidence().map(value -> reference(category, manifest.id(), value, Optional.empty(), request, security, rights.orElseThrow()))
                            .orElseGet(() -> unavailable(category, ContextState.UNAVAILABLE))
                        : unavailable(category, ContextState.UNAVAILABLE)));
            }
        }
        return List.copyOf(output);
    }

    private static boolean appropriate(Category category, ContextModel.Cell cell) {
        return cell.description().filter(description -> category == Category.MACRO && description == ContextModel.Basic.MACRO
                || category == Category.GLOBAL_MARKET && description instanceof ContextModel.Market market
                    && market.origin() == ContextModel.MarketOrigin.EXTERNAL).isPresent();
    }

    private static Context reference(Category category, String assessment, ContextModel.Support support, Optional<Session> session, Request request,
            ConsumerAuthorization security, List<GrantRef> exchangeRights) {
        var fact = support.fact();
        var permission = security.source(fact.claim().revision().scope().dataset(), Optional.empty(), request.decision(),
                Field.ACCESS, Field.DERIVATION, Field.CONTEXT);
        if (permission.isEmpty()) return unavailable(category, ContextState.AUTHORIZATION_DENIED);
        var grants = new ArrayList<>(exchangeRights);
        grants.addAll(permission.orElseThrow());
        grants.addAll(witnesses(support.grants()));
        var evidence = ConsumerExchange.reference(fact, support.lineage(), support.journalVisibleAt());
        var source = category == Category.GLOBAL_MARKET ? TemporalEvidence.Field.PROVIDER_OBSERVATION : TemporalEvidence.Field.SOURCE_PUBLICATION;
        return new Context(category, ContextState.QUALIFIED, Optional.of(assessment),
                List.of(timed(evidence, fact.temporal(), source)), session, sorted(grants));
    }

    private Optional<Context> surprise(SurpriseModel.Assessment result, Request request, ConsumerAuthorization security,
            List<GrantRef> exchangeRights) {
        var difference = result.revisionSurprise().value().or(result.initialSurprise()::value);
        if (difference.isEmpty()) return Optional.empty();
        var value = difference.orElseThrow();
        var actual = value.actual();
        var expected = value.expectation();
        var expectation = expected.declaration().pointer();
        var actualKey = new EventEvidence.Pointer(actual.edition(), com.zerored.gmie.source.SourceCatalog.Category.ECONOMIC, Optional.empty());
        var actualReader = readers.get(actualKey.key());
        var expectedReader = readers.get(expectation.key());
        var actualRights = security.source(actualKey.key().dataset(), Optional.empty(), request.decision(), Field.ACCESS, Field.DERIVATION, Field.CONTEXT);
        var expectedRights = security.source(expectation.key().dataset(), Optional.empty(), request.decision(), Field.ACCESS, Field.DERIVATION, Field.CONTEXT);
        if (actualRights.isEmpty() || expectedRights.isEmpty()) return Optional.of(unavailable(Category.SURPRISE, ContextState.AUTHORIZATION_DENIED));
        if (actualReader == null || expectedReader == null) return Optional.empty();
        var read = actualReader.readAt(actualKey, actual.eligibleAt());
        var preRelease = expectedReader.readAt(expectation, expected.preReleaseCut());
        if (!read.binding().filter(actual.binding()::equals).isPresent()
                || !preRelease.binding().filter(expected.binding()::equals).isPresent()) return Optional.empty();
        var grants = new ArrayList<>(exchangeRights);
        grants.addAll(actualRights.orElseThrow());
        grants.addAll(expectedRights.orElseThrow());
        grants.addAll(witnesses(actual.grants()));
        grants.addAll(witnesses(expected.grants()));
        grants.addAll(witnesses(read.grants()));
        var actualRef = ConsumerExchange.reference(read.observation().orElseThrow(), read.lineage(), read.journalVisibleAt());
        grants.addAll(witnesses(preRelease.grants()));
        var expectedRef = ConsumerExchange.reference(preRelease.observation().orElseThrow(), preRelease.lineage(), preRelease.journalVisibleAt());
        return Optional.of(new Context(Category.SURPRISE, ContextState.QUALIFIED, Optional.of(result.id()), List.of(
                timed(actualRef, actual.clocks(), TemporalEvidence.Field.SOURCE_PUBLICATION),
                timed(expectedRef, expected.clocks(), TemporalEvidence.Field.SOURCE_PUBLICATION)), Optional.empty(), sorted(grants)));
    }

    private static ContextEvidence timed(EvidenceRef evidence, TemporalEvidence clocks, TemporalEvidence.Field source) {
        return new ContextEvidence(evidence, clock(clocks, source), clock(clocks, TemporalEvidence.Field.AVAILABILITY));
    }

    private static Optional<Clock> clock(TemporalEvidence clocks, TemporalEvidence.Field field) {
        return Optional.ofNullable(clocks.clocks().get(field)).flatMap(stamp -> stamp.bounds().map(bounds -> new Clock(bounds, stamp.precision())));
    }

    private static Context unavailable(Category category, ContextState state) {
        return new Context(category, state, Optional.empty(), List.of(), Optional.empty(), List.of());
    }
}

package com.zerored.gmie.integration;

import static com.zerored.gmie.source.SourceCatalog.identifier;
import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.acquisition.OperationalIntelligence;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.consumer.ConsumerExchange;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Fresh projection of accepted engines. Public methods cannot release a cached result or choose a transport destination. */
public final class IntelligenceExchange {
    public record Recipient(String id, IntelligenceWire.Audience audience, Dataset envelope, Set<String> targets) {
        public Recipient {
            id = identifier(id);
            Objects.requireNonNull(audience);
            targets = Set.copyOf(targets);
            if (!envelope.id().provider().synthetic() || targets.size() > 32) throw new IllegalArgumentException("Invalid fixture recipient");
        }
    }

    private final String policy;
    private final Clock clock;
    private final Map<String, Recipient> recipients;
    private final Map<DatasetId, Dataset> datasets;
    private final Entitlement rights;
    private final OperationalIntelligence intelligence;
    private final Optional<ConsumerExchange> constituents;

    public IntelligenceExchange(String policy, Clock clock, List<Recipient> recipients, List<Dataset> datasets,
            Entitlement rights, OperationalIntelligence intelligence, Optional<ConsumerExchange> constituents) {
        this.policy = identifier(policy);
        this.clock = Objects.requireNonNull(clock);
        this.rights = Objects.requireNonNull(rights);
        this.intelligence = Objects.requireNonNull(intelligence);
        this.constituents = Objects.requireNonNull(constituents);
        if (recipients.size() > 8 || datasets.size() > 128 || datasets.stream().anyMatch(value -> !value.id().provider().synthetic())) {
            throw new IllegalArgumentException("Invalid fixture release authority");
        }
        this.recipients = recipients.stream().collect(Collectors.toUnmodifiableMap(Recipient::id, value -> value));
        this.datasets = datasets.stream().collect(Collectors.toUnmodifiableMap(Dataset::id, value -> value));
    }

    public IntelligenceWire.Frame features(String version, String recipient, String attempt,
            HistoricalReconstruction.Request request, Optional<OperationalIntelligence.Request> live) {
        if (live.filter(value -> !value.events().cut().equals(request.decision()) || !value.events().horizon().equals(request.horizon())).isPresent()) {
            throw new IllegalArgumentException("Mixed decision coordinates");
        }
        return issue(version, recipient, attempt, IntelligenceWire.Audience.SERVICE_3, request.decision().decisionAt(), request.horizon(),
                request.comparison().map(cut -> cut.decisionAt()), versionedSourceKey("s3-request-v1",
                        request.decision().toString(), request.effective().toString(), request.comparison().toString(), request.producerCut().toString(),
                        live.map(value -> value.surprise().toString()).orElse("")), view -> {
                    var historical = intelligence.reconstruct(request);
                    FeatureProjection.historical(view, historical);
                    if (historical.state() == HistoricalReconstruction.State.AVAILABLE) {
                        live.ifPresent(value -> intelligence.assess(value).surprise().forEach(result -> FeatureProjection.surprise(view, result)));
                    }
                });
    }

    public IntelligenceWire.Frame constituent(String version, String recipient, ConsumerContract.Request request) {
        return issue(version, recipient, request.attemptId(), IntelligenceWire.Audience.CONSTITUENT_ENGINE,
                request.decision().decisionAt(), request.horizon(), request.comparison().map(cut -> cut.decisionAt()),
                versionedSourceKey("cie-request-v1", request.decision().toString(), request.effective().toString(), request.comparison().toString(),
                        request.consumerKnowledge().toString(), request.policyVersion(), request.role().name(), request.purpose().name(),
                        request.index(), request.targets().stream().map(Object::toString).sorted().toList().toString(),
                        request.categories().stream().map(Enum::name).sorted().toList().toString(), request.coverage().name()), view -> {
                    if (!request.targets().stream().allMatch(target -> view.recipient.targets().contains(target.target().key()))) {
                        view.denied = true;
                    } else if (constituents.isEmpty()) {
                        view.missing("CONSTITUENT", "UNAVAILABLE");
                    } else {
                        ConstituentProjection.project(view, constituents.orElseThrow().retrieve(request));
                    }
                });
    }

    public IntelligenceWire.Delivery sendFeatures(String version, String recipient, String attempt,
            HistoricalReconstruction.Request request, Optional<OperationalIntelligence.Request> current, IntelligenceWire.FixtureRecipient sink) {
        return IntelligenceWire.deliver(features(version, recipient, attempt, request, current), clock.instant(), sink);
    }

    public IntelligenceWire.Delivery sendConstituent(String version, String recipient,
            ConsumerContract.Request request, IntelligenceWire.FixtureRecipient sink) {
        return IntelligenceWire.deliver(constituent(version, recipient, request), clock.instant(), sink);
    }

    private IntelligenceWire.Frame issue(String version, String id, String attempt, IntelligenceWire.Audience audience,
            Instant decision, EventModel.Horizon horizon, Optional<Instant> comparison, String scope, Consumer<Projection> build) {
        var recipient = recipients.get(identifier(id));
        var name = switch (horizon) {
            case EventModel.Forecast value -> "MINUTES:" + value.minutes();
            case EventModel.Research value -> value.window().name();
        };
        if (clock.instant().isBefore(decision)) throw new IllegalArgumentException("Future decision");
        if (!IntelligenceWire.VERSION.equals(version) || recipient == null || recipient.audience() != audience) {
            return IntelligenceWire.frame(audience, id, policy, decision, name, comparison, scope, attempt, clock.instant(),
                    Optional.empty(), IntelligenceWire.State.INCOMPATIBLE, List.of());
        }
        var view = new Projection(recipient);
        if (view.permit("envelope")) build.accept(view);
        else view.denied = true;
        var now = clock.instant();
        boolean grantsCurrent = view.checked.entrySet().stream().allMatch(entry ->
                grant(recipient, entry.getKey().dataset(), entry.getKey().field()).equals(Optional.of(entry.getValue())));
        var state = view.denied || !grantsCurrent || !now.isBefore(view.expiry) ? IntelligenceWire.State.AUTHORIZATION_DENIED
                : view.limited ? IntelligenceWire.State.LIMIT_EXCEEDED
                : view.degraded ? IntelligenceWire.State.DEGRADED : IntelligenceWire.State.AVAILABLE;
        boolean released = state == IntelligenceWire.State.AVAILABLE || state == IntelligenceWire.State.DEGRADED;
        var frame = IntelligenceWire.frame(audience, id, policy, decision, name, comparison, scope, attempt, now,
                released ? Optional.of(view.expiry) : Optional.empty(), state, released ? view.rows : List.of());
        try {
            IntelligenceWire.encode(frame);
            return frame;
        } catch (IllegalArgumentException exceeded) {
            return IntelligenceWire.frame(audience, id, policy, decision, name, comparison, scope, attempt, now,
                    Optional.empty(), IntelligenceWire.State.LIMIT_EXCEEDED, List.of());
        }
    }

    private Optional<Instant> grant(Recipient recipient, Dataset dataset, String field) {
        var artifact = "wire:" + recipient.audience().name() + ":" + recipient.id() + ":" + field;
        var scope = new Entitlement.Scope(dataset.id(), dataset.route(), artifact, Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY, Operation.INTERNAL_PUBLISH, dataset.entitlementReference());
        var release = rights.evaluate(Entitlement.Request.withoutRetention(scope));
        var use = rights.evaluate(Entitlement.Request.withoutRetention(scope.forOperation(Operation.DERIVE)));
        if (!release.allowed() || !use.allowed()) return Optional.empty();
        var limit = intelligence.releaseUntil(dataset.id(), recipient.id(), clock.instant());
        if (limit.isEmpty()) return Optional.empty();
        return java.util.stream.Stream.concat(release.evidence().stream(), use.evidence().stream())
                .map(Entitlement.Grant::expiresAt).min(Instant::compareTo)
                .map(end -> limit.get().isBefore(end) ? limit.get() : end);
    }

    private record Permission(Dataset dataset, String field) { }

    final class Projection {
        final Recipient recipient;
        final List<IntelligenceWire.Row> rows = new ArrayList<>();
        final Map<Permission, Instant> checked = new HashMap<>();
        Instant expiry = Instant.MAX;
        boolean degraded, denied, limited;

        Projection(Recipient recipient) { this.recipient = recipient; }

        boolean permit(String field) { return permit(recipient.envelope(), field); }

        private boolean permit(Dataset dataset, String field) {
            var until = grant(recipient, dataset, field);
            until.ifPresent(value -> {
                checked.put(new Permission(dataset, field), value);
                limit(value);
            });
            return until.isPresent();
        }

        void limit(Instant at) { if (at.isBefore(expiry)) expiry = at; }

        boolean support(List<HistoricalReconstruction.Evidence> sources, String field) {
            return !sources.isEmpty() && sources.stream().allMatch(value -> support(value.dataset(), field,
                    value.grants().stream().map(HistoricalReconstruction.Grant::expires).toList()));
        }

        boolean support(DatasetId dataset, String field, List<Instant> upstreamGrants) {
            var definition = datasets.get(dataset);
            if (definition == null || upstreamGrants.isEmpty() || upstreamGrants.stream().anyMatch(at -> !clock.instant().isBefore(at))
                    || !permit(definition, field)) return false;
            upstreamGrants.forEach(this::limit);
            return true;
        }

        void add(IntelligenceWire.Row row) {
            if (rows.size() >= 256) limited = true;
            else rows.add(row);
        }

        void missing(String family, String state) {
            degraded = true;
            var row = new IntelligenceWire.Row(family, "UNAVAILABLE", state, null, state, Map.of(), List.of());
            if (!rows.contains(row)) add(row);
        }
    }
}

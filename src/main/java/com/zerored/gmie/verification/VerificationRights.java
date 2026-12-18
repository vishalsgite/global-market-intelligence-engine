package com.zerored.gmie.verification;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

final class VerificationRights {
    static final ProviderId PROVIDER = new ProviderId(Family.SYNTHETIC, "gmie-verification");
    static final Entitlement.Evidence TRUST = new Entitlement.Evidence("gmie-verification", "v1", "invented-only");
    private final Clock clock;
    private final Instant from;
    private final Instant until;

    VerificationRights(Clock clock, Instant anchor) {
        this.clock = clock;
        from = anchor.minus(Duration.ofHours(1));
        until = anchor.plus(Duration.ofHours(4));
    }

    static Dataset dataset(String name, Category category, Capability capability, String schema) {
        return new Dataset(new DatasetId(PROVIDER, name), Route.IN_MEMORY, Set.of(capability), Set.of(category),
                Qualification.QUALIFIED, schema, "verification-agreement");
    }

    TemporalEvidence.Cut currentCut() { return cut(clock.instant()); }

    Entitlement rights(List<Entitlement.Grant> grants) { return new Entitlement(clock, Set.of(TRUST), grants); }

    Entitlement.Grant grant(Entitlement.Scope scope) {
        boolean retention = scope.operation() == Operation.NORMALIZED_RETENTION || scope.operation() == Operation.HISTORICAL_RETENTION;
        return new Entitlement.Grant(versionedSourceKey("verification-grant-v1", scope.toString()), 1, scope,
                retention ? Entitlement.Effect.CONDITIONAL : Entitlement.Effect.ALLOW, from, from, until, TRUST,
                retention ? List.of(new Entitlement.MaximumRetention(Duration.ofHours(4))) : List.of());
    }

    static Entitlement.Scope scope(Dataset data, String field, Operation operation, Destination destination) {
        return new Entitlement.Scope(data.id(), data.route(), field, Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, destination, operation, data.entitlementReference());
    }

    JournalRequest.Policy journal(Dataset data, Category category) {
        var grants = new ArrayList<Entitlement.Grant>();
        for (var action : List.of(Operation.FINGERPRINT, Operation.AUTO_ACQUIRE, Operation.DERIVE, Operation.RESEARCH)) {
            var base = scope(data, category.name(), action, Destination.IN_MEMORY);
            grants.add(grant(base));
            if (category == Category.MARKET && (action == Operation.RESEARCH || action == Operation.DERIVE)) {
                for (var role : List.of(Observation.Role.CURRENT_MARKET, Observation.Role.OVERNIGHT, Observation.Role.HISTORICAL_RESEARCH)) {
                    grants.add(grant(MarketContext.scope(base, role)));
                }
            }
        }
        for (var action : List.of(Operation.RESEARCH, Operation.NORMALIZED_RETENTION, Operation.HISTORICAL_RETENTION)) {
            grants.add(grant(scope(data, category.name(), action, Destination.FIXTURE_STORAGE)));
        }
        return new JournalRequest.Policy(data, category, rights(grants), Map.of(
                Observation.Role.CURRENT_MARKET, new Eligibility.RolePolicy(Duration.ZERO, Optional.of(Duration.ofMinutes(15))),
                Observation.Role.OVERNIGHT, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty()),
                Observation.Role.HISTORICAL_RESEARCH, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty()),
                Observation.Role.MACRO_BACKGROUND, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty()),
                Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())));
    }

    static EventEvidence.Pointer pointer(Dataset data, String subject, String edition) {
        var ns = new ObservationIdentity.Scope(data.id(), ObservationIdentity.Namespace.SYNTHETIC);
        return new EventEvidence.Pointer(new Observation.RevisionRef(ns, subject, edition),
                data.categories().iterator().next(), Optional.empty());
    }

    static TemporalEvidence.Stamp stamp(Instant at) { return TemporalEvidence.Stamp.exact(at, TemporalEvidence.Origin.SYNTHETIC, "verification-clock"); }

    static TemporalEvidence.Cut cut(Instant at) {
        return new TemporalEvidence.Cut(at, at, TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
    }

    static Observation fact(Dataset data, EventEvidence.Pointer pointer, Observation.Role role, Optional<Observation.Value> value,
            String document, Instant observed, Instant known, Observation.Change change, Optional<Observation.RevisionRef> parent,
            Map<Field, TemporalEvidence.Stamp> fields) {
        var clocks = new EnumMap<Field, TemporalEvidence.Stamp>(Field.class);
        clocks.put(Field.SOURCE_PUBLICATION, stamp(observed));
        for (var field : List.of(Field.FIRST_OBSERVED, Field.FIRST_KNOWN, Field.AVAILABILITY, Field.RECEIPT, Field.QUALIFICATION)) {
            clocks.put(field, stamp(known));
        }
        clocks.putAll(fields);
        return new Observation(new Observation.Claim(pointer.revision(), change, parent, "verification-v1"),
                pointer.category(), role, value, new TemporalEvidence(clocks, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(data.route(), Optional.of(document), data.definitionVersion(),
                        "verification-v1", Optional.empty())), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }
}

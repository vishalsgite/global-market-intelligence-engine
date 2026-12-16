package com.zerored.gmie;

import static com.zerored.gmie.evidence.Observation.Coverage.OBSERVED;
import static com.zerored.gmie.policy.Entitlement.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;

import com.zerored.gmie.acquisition.AcquisitionCoordinator;
import com.zerored.gmie.acquisition.InMemorySource;
import com.zerored.gmie.acquisition.SourceAdapter;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Invented observations, policy evidence, instrument and dataset. No provider wire schema. */
final class SyntheticFixtures {
    static final Instant START = Instant.parse("2025-01-03T14:00:00Z");
    static final Instant NOW = START.plusSeconds(10_000);
    static final ProviderId PROVIDER = new ProviderId(Family.SYNTHETIC, "fixture-provider");
    static final DatasetId DATASET = new DatasetId(PROVIDER, "fixture-data");
    static final String AGREEMENT = "fixture-policy";
    static final Evidence TRUSTED = new Evidence("fixture-authority", "v1", "fixture-evidence");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final Set<Capability> CAPABILITIES = Set.of(Capability.SNAPSHOT, Capability.HISTORY,
            Capability.SCHEDULE, Capability.PUBLICATION, Capability.HEALTH);

    private SyntheticFixtures() { }

    static Dataset dataset(DatasetId id) {
        return new Dataset(id, Route.IN_MEMORY, CAPABILITIES, Set.of(Category.values()),
                Qualification.QUALIFIED, "fixture-schema", AGREEMENT);
    }

    static SourceCatalog catalog(DatasetId... ids) {
        var providers = java.util.Arrays.stream(ids).map(DatasetId::provider).distinct()
                .map(id -> new ProviderDefinition(id, Qualification.QUALIFIED, true, true)).toList();
        return new SourceCatalog(providers, java.util.Arrays.stream(ids).map(SyntheticFixtures::dataset).toList());
    }

    static Scope scope(DatasetId dataset, Category category, Operation op) {
        return new Scope(dataset, Route.IN_MEMORY, category.name(), Environment.SYNTHETIC,
                Purpose.FIXTURE, Destination.IN_MEMORY, op, AGREEMENT);
    }

    static Grant grant(Scope scope) {
        return new Grant("fixture-" + scope.dataset().name() + "-" + scope.artifactOrField() + "-" + scope.operation(),
                1, scope, Effect.ALLOW, START.minusSeconds(10), START.minusSeconds(10), NOW.plusSeconds(100),
                TRUSTED, List.of());
    }

    static Entitlement privileges(DatasetId dataset, Category category) {
        return new Entitlement(CLOCK, Set.of(TRUSTED), List.of(
                grant(scope(dataset, category, Operation.AUTO_ACQUIRE)), grant(scope(dataset, category, Operation.FINGERPRINT)),
                grant(scope(dataset, category, Operation.RESEARCH)), grant(scope(dataset, category, Operation.INTERNAL_PUBLISH))));
    }

    static Observation.RevisionRef ref(DatasetId dataset, String record, String edition) {
        return new Observation.RevisionRef(new ObservationIdentity.Scope(dataset, ObservationIdentity.Namespace.SYNTHETIC),
                record, edition);
    }

    static Observation market(DatasetId dataset, String record, Instant available) {
        return new Observation(new Observation.Claim(ref(dataset, record, "first"), Observation.Change.ORIGINAL,
                Optional.empty(), "initial"), Category.MARKET, Observation.Role.CURRENT_MARKET,
                Optional.of(new Observation.MarketValue("fixture-index", BigDecimal.TEN, Observation.Unit.INDEX_POINTS,
                        Observation.PriceBasis.OBSERVATION, Optional.empty())),
                clocks(available), provenance(), new Observation.Quality(Set.of()), OBSERVED);
    }

    static Observation economic(Instant available) {
        return new Observation(new Observation.Claim(ref(DATASET, "fixture-economic", "first"),
                Observation.Change.ORIGINAL, Optional.empty(), "initial"), Category.ECONOMIC,
                Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue("fixture-series", java.time.LocalDate.of(2024, 12, 1),
                        BigDecimal.ONE, Observation.Unit.PERCENT)), clocks(available), provenance(),
                new Observation.Quality(Set.of()), OBSERVED);
    }

    static Observation revised(Observation source, String edition, Observation.Change change,
            Observation.RevisionRef parent, Instant available) {
        var old = source.claim().revision();
        var temporal = clock(clocks(available), Field.SOURCE_REVISION, stamp(available.minusSeconds(3)));
        var claim = new Observation.Claim(ref(old.scope().dataset(), old.sourceObservation(), edition), change,
                Optional.of(parent), "fixture-revision");
        return new Observation(claim, source.category(), source.role(), change == Observation.Change.WITHDRAWAL
                ? Optional.empty() : source.value(), temporal, source.provenance(), source.quality(), source.coverage());
    }

    static Observation time(Observation observation, TemporalEvidence temporal) {
        return new Observation(observation.claim(), observation.category(), observation.role(), observation.value(),
                temporal, observation.provenance(), observation.quality(), observation.coverage());
    }

    static Observation role(Observation observation, Observation.Role role) {
        return new Observation(observation.claim(), observation.category(), role, observation.value(),
                observation.temporal(), observation.provenance(), observation.quality(), observation.coverage());
    }

    static Optional<Observation.Provenance> provenance() {
        return Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-document"),
                "fixture-schema", "fixture-qualification", Optional.empty()));
    }

    static Stamp stamp(Instant instant) {
        return Stamp.exact(instant, Origin.SYNTHETIC, "fixture-clock");
    }

    static TemporalEvidence clocks(Instant time) {
        return new TemporalEvidence(Map.of(Field.PROVIDER_OBSERVATION, stamp(time.minusSeconds(5)),
                Field.SOURCE_PUBLICATION, stamp(time.minusSeconds(4)), Field.FIRST_OBSERVED, stamp(time.minusSeconds(3)),
                Field.RECEIPT, stamp(time.minusSeconds(2)), Field.FIRST_KNOWN, stamp(time.minusSeconds(1)),
                Field.AVAILABILITY, stamp(time), Field.QUALIFICATION, stamp(time)), Optional.empty(), Optional.empty());
    }

    static TemporalEvidence clock(TemporalEvidence evidence, Field key, Stamp stamp) {
        var map = new EnumMap<Field, Stamp>(Field.class);
        map.putAll(evidence.clocks());
        if (stamp == null) {
            map.remove(key);
        } else {
            map.put(key, stamp);
        }
        return new TemporalEvidence(map, evidence.valid(), evidence.effective());
    }

    static Cut cut(long second) {
        return new Cut(START.plusSeconds(second), START.plusSeconds(second), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
    }

    static Map<Observation.Role, Eligibility.RolePolicy> policies() {
        var policies = new EnumMap<Observation.Role, Eligibility.RolePolicy>(Observation.Role.class);
        for (var role : Observation.Role.values()) {
            policies.put(role, new Eligibility.RolePolicy(Duration.ofMinutes(1), Optional.empty()));
        }
        policies.put(Observation.Role.CURRENT_MARKET,
                new Eligibility.RolePolicy(Duration.ofSeconds(10), Optional.of(Duration.ofMinutes(2))));
        return policies;
    }

    static AcquisitionCoordinator.Plan plan(DatasetId id, Category category, long second) {
        return new AcquisitionCoordinator.Plan(new SourceAdapter.Query(id, Capability.SNAPSHOT, category, 16),
                scope(id, category, Operation.AUTO_ACQUIRE),
                Request.withoutRetention(scope(id, category, Operation.RESEARCH)), cut(second));
    }

    static InMemorySource source(DatasetId id, SourceAdapter.Health health, Observation... observations) {
        return new InMemorySource(id, CAPABILITIES, health, List.of(observations), Observation.Coverage.NO_NEW_OBSERVATION);
    }

    static EvidenceValidator.QualifiedRevision qualify(Observation observation, Entitlement rights) {
        var id = observation.claim().revision().scope().dataset();
        return new EvidenceValidator(rights).qualify(observation, dataset(id),
                scope(id, observation.category(), Operation.FINGERPRINT)).revision().orElseThrow();
    }
}

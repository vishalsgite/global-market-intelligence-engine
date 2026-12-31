package com.zerored.gmie.evidence;

import com.zerored.gmie.evidence.Observation.Finding;
import com.zerored.gmie.evidence.Observation.Quality;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;

/** Structural checks and authorized fingerprints. Does not retain or log source values. */
public final class EvidenceValidator {
    public static final class QualifiedRevision {
        private final Observation observation;
        private final String contentFingerprint;
        private final String assertionFingerprint;
        private final Entitlement.Decision fingerprintPermission;

        private QualifiedRevision(Observation observation, String contentFingerprint,
                String assertionFingerprint, Entitlement.Decision fingerprintPermission) {
            this.observation = observation;
            this.contentFingerprint = contentFingerprint;
            this.assertionFingerprint = assertionFingerprint;
            this.fingerprintPermission = fingerprintPermission;
        }

        public Observation observation() { return observation; }
        public Entitlement.Decision fingerprintPermission() { return fingerprintPermission; }
        public String assertionFingerprint() { return assertionFingerprint; }
        String contentFingerprint() { return contentFingerprint; }
        public boolean sameAssertion(QualifiedRevision other) {
            return observation.claim().revision().equals(other.observation.claim().revision())
                    && assertionFingerprint.equals(other.assertionFingerprint);
        }
    }

    public record Result(Quality quality, Optional<Entitlement.Decision> permission,
            Optional<QualifiedRevision> revision) { }

    private final Entitlement entitlements;

    public EvidenceValidator(Entitlement entitlements) {
        this.entitlements = Objects.requireNonNull(entitlements);
    }

    public Result qualify(Observation observation, Dataset dataset, Entitlement.Scope scope) {
        var quality = validate(observation, dataset);
        if (!quality.valid() || !dataset.id().equals(scope.dataset()) || dataset.route() != scope.route()
                || !dataset.entitlementReference().equals(scope.entitlementReference())
                || !scope.artifactOrField().equals(observation.category().name())) {
            return new Result(quality.valid() ? new Quality(java.util.Set.of(Finding.INVALID)) : quality,
                    Optional.empty(), Optional.empty());
        }
        var decision = entitlements.evaluate(Entitlement.Request.withoutRetention(
                scope.forOperation(Entitlement.Operation.FINGERPRINT)));
        if (!decision.allowed()) {
            return new Result(quality, Optional.of(decision), Optional.empty());
        }

        var fields = new ArrayList<String>();
        fields.add(observation.category().name());
        fields.addAll(observation.value().map(Observation::canonicalValue).orElseGet(java.util.List::of));
        String content = ObservationIdentity.hash("gmie.synthetic.value.v1", fields.toArray(String[]::new));
        var claim = observation.claim();
        var provenance = observation.provenance().orElseThrow();
        fields.clear();
        fields.add(content);
        fields.add(claim.change().name());
        fields.add(claim.reason());
        fields.add(claim.predecessor().map(ref -> ref.revisionId().toString()).orElse(""));
        fields.add(provenance.route().name());
        fields.add(provenance.documentReference().orElse(""));
        fields.add(provenance.schemaVersion());
        fields.add(provenance.transformVersion().orElse(""));
        addWindow(fields, observation.temporal().valid());
        addWindow(fields, observation.temporal().effective());
        for (var sourceField : new Field[] {Field.OCCURRENCE, Field.SCHEDULED, Field.ACTUAL_RELEASE,
                Field.SOURCE_PUBLICATION, Field.SOURCE_REVISION, Field.PROVIDER_OBSERVATION,
                Field.DISSEMINATION, Field.SOURCE_UPDATE, Field.SUPERSESSION, Field.CANDLE_START, Field.CANDLE_END}) {
            var stamp = observation.temporal().clocks().get(sourceField);
            if (stamp == null && (sourceField == Field.SUPERSESSION || sourceField == Field.CANDLE_START
                    || sourceField == Field.CANDLE_END)) {
                continue;
            }
            fields.add(sourceField.name());
            fields.add(stamp == null ? "" : stamp.precision().name());
            fields.add(stamp == null ? "" : stamp.origin().name());
            fields.add(stamp == null ? "" : stamp.bounds().map(bound -> bound.earliest().toString()).orElse(""));
            fields.add(stamp == null ? "" : stamp.bounds().map(bound -> bound.latest().toString()).orElse(""));
            fields.add(stamp == null ? "" : stamp.sourceDate().map(Object::toString).orElse(""));
            fields.add(stamp == null ? "" : stamp.sourceZone().map(java.time.ZoneId::getId).orElse(""));
        }
        String assertion = ObservationIdentity.hash("gmie.synthetic.assertion.v1", fields.toArray(String[]::new));
        return new Result(quality, Optional.of(decision),
                Optional.of(new QualifiedRevision(observation, content, assertion, decision)));
    }

    public static Quality validate(Observation observation, Dataset dataset) {
        var findings = EnumSet.noneOf(Finding.class);
        findings.addAll(observation.quality().findings());
        if (!observation.claim().revision().scope().dataset().equals(dataset.id())) {
            findings.add(Finding.IDENTITY_MISMATCH);
        }
        if (!dataset.categories().contains(observation.category())) {
            findings.add(Finding.UNSUPPORTED);
        }
        if (MarketContext.nativeMarket(observation) && (!MarketContext.compatibleBasis(observation, observation.role())
                || observation.temporal().valid().isEmpty()
                || !dataset.id().name().endsWith("-v2"))) {
            findings.add(Finding.INVALID);
        }
        if (observation.provenance().isEmpty()) {
            findings.add(Finding.MISSING_PROVENANCE);
        } else {
            var provenance = observation.provenance().orElseThrow();
            if (provenance.route() != dataset.route()) {
                findings.add(Finding.INVALID);
            }
            if (!provenance.schemaVersion().equals(dataset.definitionVersion())) {
                findings.add(Finding.SCHEMA_MISMATCH);
            }
        }
        if (observation.claim().change() == Observation.Change.WITHDRAWAL) {
            if (observation.value().isPresent()) {
                findings.add(Finding.INVALID);
            }
        } else if (observation.value().isEmpty()) {
            findings.add(Finding.MISSING_VALUE);
        } else if (!categoryMatches(observation)) {
            findings.add(Finding.INVALID);
        }
        if (observation.value().orElse(null) instanceof Observation.MarketValue market
                && ((observation.role() == Observation.Role.LAST_VERIFIED_CLOSE
                     && market.basis() != Observation.PriceBasis.VERIFIED_CLOSE)
                    || (observation.role() == Observation.Role.CURRENT_MARKET
                        && market.basis() != Observation.PriceBasis.OBSERVATION))) {
            findings.add(Finding.INVALID);
        }
        if (!roleMatches(observation)) {
            findings.add(Finding.INVALID);
        }
        if (observation.role() == Observation.Role.SCHEDULED_EVENT && !clockPresent(observation, Field.SCHEDULED)
                || (observation.role() == Observation.Role.CURRENT_MARKET
                    || observation.role() == Observation.Role.LAST_VERIFIED_CLOSE)
                   && !clockPresent(observation, Field.PROVIDER_OBSERVATION)) {
            findings.add(Finding.PARTIAL);
        }
        if (observation.coverage() != Observation.Coverage.OBSERVED) {
            findings.add(switch (observation.coverage()) {
                case DELAYED, PARTIAL -> Finding.PARTIAL;
                case STALE -> Finding.STALE;
                case UNKNOWN -> Finding.UNKNOWN;
                case DATASET_UNSUPPORTED -> Finding.UNSUPPORTED;
                default -> Finding.MISSING;
            });
        }
        return new Quality(findings);
    }

    private static void addWindow(ArrayList<String> fields,
            Optional<com.zerored.gmie.temporal.TemporalEvidence.Window> window) {
        fields.add(window.map(value -> value.from().toString()).orElse(""));
        fields.add(window.map(value -> value.until().toString()).orElse(""));
    }

    private static boolean clockPresent(Observation observation, Field field) {
        var stamp = observation.temporal().clocks().get(field);
        return stamp != null && (stamp.bounds().isPresent() || stamp.sourceDate().isPresent());
    }

    private static boolean categoryMatches(Observation observation) {
        return switch (observation.category()) {
            case MARKET -> observation.value().orElseThrow() instanceof Observation.MarketValue;
            case ECONOMIC -> observation.value().orElseThrow() instanceof Observation.EconomicValue;
            case PUBLICATION -> observation.value().orElseThrow() instanceof Observation.PublicationReference;
            case SCHEDULE -> observation.value().orElseThrow() instanceof Observation.ScheduleReference;
            case DELAYED_REPORT -> observation.value().orElseThrow() instanceof Observation.ReportValue;
        };
    }

    private static boolean roleMatches(Observation observation) {
        return switch (observation.role()) {
            case CURRENT_MARKET, LAST_VERIFIED_CLOSE, OVERNIGHT -> observation.category()
                    == Category.MARKET;
            case MACRO_BACKGROUND -> observation.category() == Category.ECONOMIC;
            case PUBLICATION_REFERENCE -> observation.category() == Category.PUBLICATION;
            case SCHEDULED_EVENT -> observation.category() == Category.SCHEDULE;
            case DELAYED_INSTITUTIONAL -> observation.category() == Category.DELAYED_REPORT;
            case HISTORICAL_RESEARCH -> true;
        };
    }
}

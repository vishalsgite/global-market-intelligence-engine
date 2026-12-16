package com.zerored.gmie.evidence;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.ObservationIdentity.Id;
import com.zerored.gmie.evidence.ObservationIdentity.Kind;
import com.zerored.gmie.evidence.ObservationIdentity.Scope;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Provider-neutral evidence composition. This is not a Kafka or provider wire schema. */
public record Observation(Claim claim, Category category, Role role, Optional<Value> value,
        TemporalEvidence temporal, Optional<Provenance> provenance, Quality quality, Coverage coverage) {

    public enum Role { CURRENT_MARKET, LAST_VERIFIED_CLOSE, OVERNIGHT, MACRO_BACKGROUND, PUBLICATION_REFERENCE,
        SCHEDULED_EVENT, DELAYED_INSTITUTIONAL, HISTORICAL_RESEARCH }
    public enum PriceBasis { OBSERVATION, VERIFIED_CLOSE }
    public enum Unit { INDEX_POINTS, INR_PER_USD, USD_PER_BARREL, PERCENT, BASIS_POINTS, INR_CRORE, COUNT }
    public enum Change { ORIGINAL, REPRINT, REVISION, CORRECTION, WITHDRAWAL }
    public enum Finding { INVALID, MISSING, PARTIAL, STALE, UNKNOWN, CONFLICTED, TEMPORALLY_INELIGIBLE,
        UNSUPPORTED, WITHDRAWN, MISSING_PROVENANCE, MISSING_VALUE, IDENTITY_MISMATCH, SCHEMA_MISMATCH }
    public enum Coverage {
        OBSERVED, PROVIDER_DISABLED, PROVIDER_UNAVAILABLE, PROVIDER_UNAUTHORIZED, DATASET_UNSUPPORTED,
        LICENSING_BLOCKED, NO_OBSERVATION_RECEIVED, NO_NEW_OBSERVATION, DELAYED, STALE, PARTIAL, UNKNOWN
    }

    public record RevisionRef(Scope scope, String sourceObservation, String sourceEdition) {
        public RevisionRef {
            Objects.requireNonNull(scope);
            sourceObservation = identifier(sourceObservation);
            sourceEdition = identifier(sourceEdition);
        }

        public boolean sameSubject(RevisionRef other) {
            return scope.equals(other.scope) && sourceObservation.equals(other.sourceObservation);
        }

        public Id logicalId() {
            return scope.id(Kind.LOGICAL_OBSERVATION, sourceObservation);
        }

        public Id sourceId() {
            return scope.id(Kind.SOURCE_OBSERVATION, sourceObservation);
        }

        public Id revisionId() {
            return scope.revision(logicalId(), sourceEdition);
        }
    }

    public record Claim(RevisionRef revision, Change change, Optional<RevisionRef> predecessor, String reason) {
        public Claim {
            Objects.requireNonNull(revision);
            Objects.requireNonNull(change);
            Objects.requireNonNull(predecessor);
            reason = identifier(reason);
        }
    }

    public record Provenance(Route route, Optional<String> documentReference, String schemaVersion,
            String qualificationEvidence, Optional<String> transformVersion) {
        public Provenance {
            Objects.requireNonNull(route);
            documentReference = documentReference.map(com.zerored.gmie.source.SourceCatalog::identifier);
            schemaVersion = identifier(schemaVersion);
            qualificationEvidence = identifier(qualificationEvidence);
            transformVersion = transformVersion.map(com.zerored.gmie.source.SourceCatalog::identifier);
        }
    }

    public sealed interface Value permits MarketValue, EconomicValue, PublicationReference, ScheduleReference, ReportValue { }

    public record MarketValue(String instrument, BigDecimal value, Unit unit, PriceBasis basis,
            Optional<String> basisEvidence) implements Value {
        public MarketValue {
            instrument = identifier(instrument);
            numeric(value, unit);
            Objects.requireNonNull(basis);
            basisEvidence = basisEvidence.map(com.zerored.gmie.source.SourceCatalog::identifier);
            if (basis == PriceBasis.VERIFIED_CLOSE && basisEvidence.isEmpty()) {
                throw new IllegalArgumentException("Verified close requires a provenance reference");
            }
        }
    }

    public record EconomicValue(String series, LocalDate period, BigDecimal value, Unit unit) implements Value {
        public EconomicValue {
            series = identifier(series);
            Objects.requireNonNull(period);
            numeric(value, unit);
        }
    }

    public record PublicationReference(String document) implements Value {
        public PublicationReference {
            document = identifier(document);
        }
    }

    public record ScheduleReference(String release) implements Value {
        public ScheduleReference {
            release = identifier(release);
        }
    }

    public record ReportValue(String series, LocalDate reportDate, BigDecimal value, Unit unit) implements Value {
        public ReportValue {
            series = identifier(series);
            Objects.requireNonNull(reportDate);
            numeric(value, unit);
        }
    }

    public record Quality(Set<Finding> findings) {
        public Quality {
            findings = Set.copyOf(findings);
        }

        public boolean valid() {
            return findings.isEmpty();
        }
    }

    public Observation {
        Objects.requireNonNull(claim);
        Objects.requireNonNull(category);
        Objects.requireNonNull(role);
        Objects.requireNonNull(value);
        Objects.requireNonNull(temporal);
        Objects.requireNonNull(provenance);
        Objects.requireNonNull(quality);
        Objects.requireNonNull(coverage);
    }

    public Optional<Id> sourceDocumentId() {
        return provenance.flatMap(Provenance::documentReference)
                .map(reference -> claim.revision().scope().id(Kind.SOURCE_DOCUMENT, reference));
    }

    static List<String> canonicalValue(Value value) {
        return switch (value) {
            case MarketValue market -> List.of("market", market.instrument(), decimal(market.value()),
                    market.unit().name(), market.basis().name(), market.basisEvidence().orElse(""));
            case EconomicValue economic -> List.of("economic", economic.series(), economic.period().toString(),
                    decimal(economic.value()), economic.unit().name());
            case PublicationReference publication -> List.of("publication", publication.document());
            case ScheduleReference schedule -> List.of("schedule", schedule.release());
            case ReportValue report -> List.of("report", report.series(), report.reportDate().toString(),
                    decimal(report.value()), report.unit().name());
        };
    }

    private static String decimal(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static void numeric(BigDecimal value, Unit unit) {
        Objects.requireNonNull(value);
        Objects.requireNonNull(unit);
        if (value.precision() > 30 || value.scale() > 18 || value.scale() < -18) {
            throw new IllegalArgumentException("Numeric value exceeds envelope bounds");
        }
    }
}

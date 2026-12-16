package com.zerored.gmie.source.india;

import static com.zerored.gmie.source.SourceCatalog.identifier;
import static com.zerored.gmie.temporal.TemporalEvidence.Field.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Document fields supplied offline as invented fixture inputs. No source transport is defined. */
public final class OfflineEconomicRelease {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    public enum Expectation { UNAVAILABLE }

    public record Publication(SourceCatalog.DatasetId dataset, String schema, String releaseId, String document,
            LocalDate displayedDate, Optional<Instant> scheduled, Optional<Instant> embargoUntil,
            Optional<TemporalEvidence.Stamp> published, Optional<Instant> received, Optional<Instant> qualified) {
        public Publication {
            Objects.requireNonNull(dataset);
            if (!dataset.provider().synthetic()) {
                throw new IllegalArgumentException("Offline release input requires a synthetic dataset");
            }
            schema = identifier(schema);
            releaseId = identifier(releaseId);
            document = identifier(document);
            Objects.requireNonNull(displayedDate);
            Objects.requireNonNull(scheduled);
            Objects.requireNonNull(embargoUntil);
            Objects.requireNonNull(published);
            Objects.requireNonNull(received);
            Objects.requireNonNull(qualified);
            if (published.filter(at -> at.origin() != TemporalEvidence.Origin.SYNTHETIC
                        && at.origin() != TemporalEvidence.Origin.UNKNOWN).isPresent()
                    || qualified.isPresent() && (received.isEmpty() || qualified.orElseThrow().isBefore(received.orElseThrow()))
                    || embargoUntil.filter(bound -> published.flatMap(TemporalEvidence.Stamp::bounds)
                            .filter(actual -> actual.earliest().isBefore(bound)).isPresent()
                            || received.filter(at -> at.isBefore(bound)).isPresent()).isPresent()) {
                throw new IllegalArgumentException("Inconsistent offline publication evidence");
            }
        }

        public TemporalEvidence temporal() {
            var clocks = new EnumMap<TemporalEvidence.Field, TemporalEvidence.Stamp>(TemporalEvidence.Field.class);
            scheduled.ifPresent(at -> clocks.put(SCHEDULED, exact(at, "fixture-calendar")));
            var actual = published.orElseGet(() -> TemporalEvidence.Stamp.date(displayedDate, Optional.of(INDIA),
                    TemporalEvidence.Origin.SYNTHETIC, "fixture-displayed-date"));
            clocks.put(SOURCE_PUBLICATION, actual);
            received.ifPresent(at -> {
                var stamp = exact(at, "fixture-first-receipt");
                clocks.put(RECEIPT, stamp);
                clocks.put(FIRST_OBSERVED, stamp);
                clocks.put(FIRST_KNOWN, stamp);
            });
            qualified.ifPresent(at -> {
                clocks.put(QUALIFICATION, exact(at, "fixture-qualification"));
                actual.bounds().ifPresent(bounds -> {
                    var upper = at.isAfter(bounds.latest()) ? at : bounds.latest();
                    clocks.put(AVAILABILITY, exact(upper, "fixture-qualified-availability"));
                });
            });
            return new TemporalEvidence(clocks, Optional.empty(), Optional.empty());
        }

        private static TemporalEvidence.Stamp exact(Instant at, String proof) {
            return TemporalEvidence.Stamp.exact(at, TemporalEvidence.Origin.SYNTHETIC, proof);
        }
    }

    public record Edition(String version, Observation.Change change, Optional<String> predecessor) {
        public Edition {
            version = identifier(version);
            Objects.requireNonNull(change);
            predecessor = predecessor.map(SourceCatalog::identifier);
            if (change == Observation.Change.WITHDRAWAL
                    || (change == Observation.Change.ORIGINAL) == predecessor.isPresent()
                    || predecessor.filter(version::equals).isPresent()) {
                throw new IllegalArgumentException("Unsupported or inconsistent offline edition");
            }
        }
    }

    /** Plain decimal text from a synthetic extracted field plus its explicit source unit. */
    public record DecimalField(String text, Observation.Unit unit) {
        public DecimalField {
            Objects.requireNonNull(unit);
            if (text == null || text.length() > 32 || !text.matches("[+-]?[0-9]+(\\.[0-9]+)?")) {
                throw new IllegalArgumentException("Expected a bounded decimal field");
            }
            var decimal = new BigDecimal(text);
            if (decimal.precision() > 30 || decimal.scale() > 18) {
                throw new IllegalArgumentException("Decimal field exceeds observation precision");
            }
        }

        BigDecimal in(Observation.Unit expected) {
            if (unit != expected) {
                throw new IllegalArgumentException("Unexpected source field unit");
            }
            return new BigDecimal(text);
        }
    }

    public record Normalized<T>(T contract, List<Observation> observations) {
        public Normalized {
            Objects.requireNonNull(contract);
            observations = List.copyOf(observations);
        }
    }

    static SourceCatalog.Dataset bind(SourceCatalog.Dataset dataset, String schema) {
        if (dataset.route() != SourceCatalog.Route.IN_MEMORY || !dataset.id().provider().synthetic()
                || dataset.qualification() != SourceCatalog.Qualification.QUALIFIED
                || !dataset.categories().contains(SourceCatalog.Category.ECONOMIC)
                || !dataset.definitionVersion().equals(schema)) {
            throw new IllegalArgumentException("Offline mapper requires its configured synthetic economic schema");
        }
        return dataset;
    }

    static void check(SourceCatalog.Dataset dataset, Publication publication) {
        if (!dataset.id().equals(publication.dataset()) || !dataset.definitionVersion().equals(publication.schema())) {
            throw new IllegalArgumentException("Offline release dataset or schema differs from mapper configuration");
        }
    }

    static Observation fact(Publication publication, Edition edition, String subject, Observation.EconomicValue value) {
        var scope = new ObservationIdentity.Scope(publication.dataset(), ObservationIdentity.Namespace.SYNTHETIC);
        var claim = new Observation.Claim(new Observation.RevisionRef(scope, subject, edition.version()), edition.change(),
                edition.predecessor().map(previous -> new Observation.RevisionRef(scope, subject, previous)),
                "fixture-edition");
        var provenance = new Observation.Provenance(SourceCatalog.Route.IN_MEMORY, Optional.of(publication.document()),
                publication.schema(), "offline-invented-fields", Optional.of(publication.schema()));
        return new Observation(claim, SourceCatalog.Category.ECONOMIC, Observation.Role.MACRO_BACKGROUND,
                Optional.of(value), publication.temporal(), Optional.of(provenance), new Observation.Quality(Set.of()),
                Observation.Coverage.OBSERVED);
    }

    private OfflineEconomicRelease() { }
}

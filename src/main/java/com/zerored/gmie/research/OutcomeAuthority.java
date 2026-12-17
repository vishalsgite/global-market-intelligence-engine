package com.zerored.gmie.research;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.research.HorizonOutcomes.Measure;
import com.zerored.gmie.research.HorizonOutcomes.Series;
import com.zerored.gmie.research.HorizonOutcomes.State;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Exact synthetic source authority, attested by a separate configured publication. */
public final class OutcomeAuthority {
    private OutcomeAuthority() { }

    public record Definition(String version, Series series, String schema, DomesticAuthority.Underlying underlying,
            String calendar, DatasetId calendarDataset, String venue, String calendarVersion, Window effective,
            Set<Observation.PriceBasis> priceBases, EventEvidence.Pointer publication) {
        public Definition {
            version = identifier(version);
            schema = identifier(schema);
            calendar = identifier(calendar);
            venue = identifier(venue);
            calendarVersion = identifier(calendarVersion);
            Objects.requireNonNull(series);
            Objects.requireNonNull(calendarDataset);
            Objects.requireNonNull(effective);
            Objects.requireNonNull(publication);
            var orderedBases = EnumSet.noneOf(Observation.PriceBasis.class);
            orderedBases.addAll(priceBases);
            priceBases = Collections.unmodifiableSet(orderedBases);
            if (underlying != DomesticAuthority.Underlying.NIFTY_50 || !calendarDataset.provider().synthetic()
                    || publication.category() != SourceCatalog.Category.PUBLICATION || publication.role().isPresent()
                    || publication.key().dataset().equals(calendarDataset) || publication.key().dataset().equals(series.dataset())
                    || (series.measure() == Measure.PRICE) != !priceBases.isEmpty()) {
                throw new IllegalArgumentException("Invalid synthetic outcome authority definition");
            }
        }

        public String reference() {
            return versionedSourceKey("outcome-authority-v1", version, series.toString(), schema, underlying.name(), calendar,
                    calendarDataset.toString(), venue, calendarVersion, effective.toString(), priceBases.stream().sorted().toList().toString());
        }

        private boolean applies(HistoricalReconstruction.Calendar calendarView, HorizonOutcomes.Window range) {
            return calendar.equals(calendarView.name()) && calendarDataset.equals(calendarView.proof().dataset())
                    && calendarVersion.equals(range.calendarVersion())
                    && effective.contains(range.from()) && effective.contains(range.until())
                    && calendarView.sessions().stream().anyMatch(session -> session.id().equals(range.startSession()) && session.venue().equals(venue))
                    && calendarView.sessions().stream().anyMatch(session -> session.id().equals(range.endSession()) && session.venue().equals(venue));
        }
    }

    public record Proof(Definition definition, HistoricalReconstruction.Evidence evidence) { }
    record Qualification(State state, Optional<Proof> proof) { }

    public record Registry(EventEvidence publisher, List<Definition> definitions) {
        public Registry {
            Objects.requireNonNull(publisher);
            definitions = List.copyOf(definitions);
            if (definitions.size() > 64 || publisher.key().category() != SourceCatalog.Category.PUBLICATION
                    || !publisher.schema().equals(SourceCatalog.OUTCOME_AUTHORITY_SCHEMA)
                    || HistoricalReconstruction.outcomeDataset(publisher.key().dataset())
                    || definitions.stream().anyMatch(definition -> !definition.publication().key().equals(publisher.key()))) {
                throw new IllegalArgumentException("Invalid synthetic outcome authority registry");
            }
        }

        Qualification qualify(Series request, String schema, HistoricalReconstruction.Manifest manifest, HorizonOutcomes.Window range) {
            var calendar = manifest.calendar().orElseThrow();
            var candidates = definitions.stream().filter(definition -> definition.series().dataset().equals(request.dataset())
                    && definition.series().key().equals(request.key()) && range.from().isBefore(definition.effective().until())
                    && !range.until().isBefore(definition.effective().from())).distinct().toList();
            var qualified = new ArrayList<Proof>();
            for (var candidate : candidates) {
                // Instrument and measure identity are known by the feature decision, even when labels are read later.
                var read = publisher.readAt(candidate.publication(), manifest.decision());
                if (read.knownLater() || read.status() == EventEvidence.Status.SUPERSEDED || read.status() == EventEvidence.Status.OTHER_EDITION) continue;
                if (read.status() != EventEvidence.Status.AVAILABLE) {
                    return new Qualification(switch (read.status()) {
                        case UNAUTHORIZED -> State.UNAUTHORIZED;
                        case EXPIRED -> State.EXPIRED;
                        case IDENTITY_CONFLICT, UNRESOLVED -> State.CONFLICT;
                        default -> State.AUTHORITY_UNAVAILABLE;
                    }, Optional.empty());
                }
                var marker = read.observation().orElseThrow();
                if (marker.role() != Observation.Role.PUBLICATION_REFERENCE
                        || !marker.value().equals(Optional.of(new Observation.PublicationReference(candidate.reference())))) {
                    return new Qualification(State.CONFLICT, Optional.empty());
                }
                qualified.add(new Proof(candidate, HistoricalReconstruction.evidence(read)));
            }
            if (qualified.isEmpty()) return new Qualification(State.AUTHORITY_UNAVAILABLE, Optional.empty());
            if (qualified.size() > 1) return new Qualification(State.CONFLICT, Optional.empty());
            var proof = qualified.getFirst();
            var definition = proof.definition();
            if (!definition.series().equals(request) || !definition.schema().equals(schema) || !definition.applies(calendar, range)) {
                return new Qualification(State.INCOMPATIBLE, Optional.empty());
            }
            return new Qualification(State.OBSERVED, Optional.of(proof));
        }
    }
}

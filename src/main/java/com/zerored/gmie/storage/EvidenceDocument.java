package com.zerored.gmie.storage;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Version 1 normalized journal representation. Only the existing typed value is encoded. */
final class EvidenceDocument {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record NativeRef(String provider, String dataset, String subject, String edition) {
        static NativeRef from(Observation.RevisionRef value) {
            var dataset = value.scope().dataset();
            return new NativeRef(dataset.provider().name(), dataset.name(), value.sourceObservation(), value.sourceEdition());
        }
        Observation.RevisionRef toRef() {
            var providerId = new SourceCatalog.ProviderId(SourceCatalog.Family.SYNTHETIC, provider);
            var id = new SourceCatalog.DatasetId(providerId, dataset);
            return toRef(new ObservationIdentity.Scope(id, ObservationIdentity.Namespace.SYNTHETIC));
        }
        Observation.RevisionRef toRef(ObservationIdentity.Scope scope) {
            if (!scope.dataset().provider().name().equals(provider) || !scope.dataset().name().equals(dataset)) {
                throw new IllegalArgumentException("Stored evidence differs from its registered stream");
            }
            return new Observation.RevisionRef(scope, subject, edition);
        }
    }

    record SavedStamp(TemporalEvidence.Precision precision, TemporalEvidence.Origin origin,
            String earliest, String latest, String sourceDate, String zone,
            TemporalEvidence.Position position, String evidenceReference) {
        static SavedStamp from(TemporalEvidence.Stamp stamp) {
            return new SavedStamp(stamp.precision(), stamp.origin(),
                    stamp.bounds().map(bound -> bound.earliest().toString()).orElse(null),
                    stamp.bounds().map(bound -> bound.latest().toString()).orElse(null),
                    stamp.sourceDate().map(LocalDate::toString).orElse(null),
                    stamp.sourceZone().map(ZoneId::getId).orElse(null), stamp.position().orElse(null), stamp.evidenceReference());
        }
        TemporalEvidence.Stamp toStamp() {
            return new TemporalEvidence.Stamp(precision, origin,
                    Optional.ofNullable(earliest).map(start -> new TemporalEvidence.Bounds(Instant.parse(start), Instant.parse(latest))),
                    Optional.ofNullable(sourceDate).map(LocalDate::parse), Optional.ofNullable(zone).map(ZoneId::of),
                    Optional.ofNullable(position), evidenceReference);
        }
    }

    record Window(String from, String until) {
        static Window from(TemporalEvidence.Window window) {
            return new Window(window.from().toString(), window.until().toString());
        }
        TemporalEvidence.Window domain() {
            return new TemporalEvidence.Window(Instant.parse(from), Instant.parse(until));
        }
    }

    record Source(SourceCatalog.Route route, String document, String schema, String qualification, String transform) {
        static Source from(Observation.Provenance value) {
            return new Source(value.route(), value.documentReference().orElse(null), value.schemaVersion(),
                    value.qualificationEvidence(), value.transformVersion().orElse(null));
        }
        Observation.Provenance domain() {
            return new Observation.Provenance(route, Optional.ofNullable(document), schema, qualification,
                    Optional.ofNullable(transform));
        }
    }

    record JournalRow(NativeRef revision, NativeRef predecessor, Observation.Change change, String reason,
            SourceCatalog.Category category, Observation.Role role, JsonNode value, Source source,
            Map<TemporalEvidence.Field, SavedStamp> clocks, Window valid, Window effective,
            List<Observation.Finding> quality, Observation.Coverage coverage) { }

    static String encode(Observation observation) {
        var clocks = new EnumMap<TemporalEvidence.Field, SavedStamp>(TemporalEvidence.Field.class);
        observation.temporal().clocks().forEach((field, stamp) -> clocks.put(field, SavedStamp.from(stamp)));
        var claim = observation.claim();
        return JSON.writeValueAsString(new JournalRow(NativeRef.from(claim.revision()),
                claim.predecessor().map(NativeRef::from).orElse(null), claim.change(), claim.reason(),
                observation.category(), observation.role(), observation.value().map(EvidenceDocument::encodeValue).orElse(null),
                observation.provenance().map(Source::from).orElseThrow(), clocks,
                observation.temporal().valid().map(Window::from).orElse(null),
                observation.temporal().effective().map(Window::from).orElse(null),
                observation.quality().findings().stream().sorted().toList(), observation.coverage()));
    }

    private static JsonNode encodeValue(Observation.Value value) {
        tools.jackson.databind.node.ObjectNode node = JSON.valueToTree(value);
        switch (value) {
            case Observation.MarketValue market -> node.put("value", market.value().toString());
            case Observation.EconomicValue economic -> node.put("value", economic.value().toString());
            case Observation.ReportValue report -> node.put("value", report.value().toString());
            case Observation.PublicationReference ignored -> { }
            case Observation.ScheduleReference ignored -> { }
        }
        return node;
    }

    static Observation decode(String text) {
        return decode(JSON.readValue(text, JournalRow.class), NativeRef::toRef);
    }

    static Observation decode(String text, ObservationIdentity.Scope scope) {
        return decode(JSON.readValue(text, JournalRow.class), reference -> reference.toRef(scope));
    }

    private static Observation decode(JournalRow row, java.util.function.Function<NativeRef, Observation.RevisionRef> reference) {
        var clocks = new EnumMap<TemporalEvidence.Field, TemporalEvidence.Stamp>(TemporalEvidence.Field.class);
        row.clocks().forEach((field, stamp) -> clocks.put(field, stamp.toStamp()));
        Observation.Value value = row.value() == null || row.value().isNull() ? null : switch (row.category()) {
            case MARKET -> JSON.treeToValue(row.value(), Observation.MarketValue.class);
            case ECONOMIC -> JSON.treeToValue(row.value(), Observation.EconomicValue.class);
            case PUBLICATION -> JSON.treeToValue(row.value(), Observation.PublicationReference.class);
            case SCHEDULE -> JSON.treeToValue(row.value(), Observation.ScheduleReference.class);
            case DELAYED_REPORT -> JSON.treeToValue(row.value(), Observation.ReportValue.class);
        };
        return new Observation(new Observation.Claim(reference.apply(row.revision()), row.change(),
                Optional.ofNullable(row.predecessor()).map(reference), row.reason()), row.category(),
                row.role(), Optional.ofNullable(value), new TemporalEvidence(clocks,
                Optional.ofNullable(row.valid()).map(Window::domain), Optional.ofNullable(row.effective()).map(Window::domain)),
                Optional.of(row.source().domain()), new Observation.Quality(java.util.Set.copyOf(row.quality())), row.coverage());
    }

    private record IntegrityClocks(Map<TemporalEvidence.Field, SavedStamp> clocks, Window valid) { }

    static String integrity(TemporalEvidence temporal) {
        var clocks = new EnumMap<TemporalEvidence.Field, SavedStamp>(TemporalEvidence.Field.class);
        temporal.clocks().forEach((field, stamp) -> {
            if (field != TemporalEvidence.Field.SCHEDULED) {
                var saved = SavedStamp.from(stamp);
                clocks.put(field, new SavedStamp(saved.precision(), saved.origin(), saved.earliest(), saved.latest(),
                        saved.sourceDate(), saved.zone(), saved.position(), "fixture-integrity-clock"));
            }
        });
        return JSON.writeValueAsString(new IntegrityClocks(clocks, temporal.valid().map(Window::from).orElse(null)));
    }

    static TemporalEvidence integrity(String document) {
        var proof = JSON.readValue(document, IntegrityClocks.class);
        var clocks = new EnumMap<TemporalEvidence.Field, TemporalEvidence.Stamp>(TemporalEvidence.Field.class);
        proof.clocks().forEach((field, stamp) -> clocks.put(field, stamp.toStamp()));
        return new TemporalEvidence(clocks, Optional.ofNullable(proof.valid()).map(Window::domain), Optional.empty());
    }

    static String retention(FixtureRetention.Rights rights) {
        return JSON.writeValueAsString(Map.of("normalized", rights.normalized(), "historical", rights.historical()));
    }

    static String decision(Entitlement.Decision decision) {
        return JSON.writeValueAsString(decision);
    }

    static String eligibility(com.zerored.gmie.evidence.Eligibility.Decision decision, TemporalEvidence.Cut cut,
            Entitlement.Decision preparation, Entitlement.Decision historicalRetention, Entitlement.Decision research) {
        return JSON.writeValueAsString(Map.of("cut", cut, "eligibility", decision, "publicationPreparation", preparation,
                "historicalRetention", historicalRetention, "storedResearch", research));
    }

    private EvidenceDocument() { }
}

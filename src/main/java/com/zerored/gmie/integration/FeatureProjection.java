package com.zerored.gmie.integration;

import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.news.NewsPlanning.CompanyTarget;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

final class FeatureProjection {
    private FeatureProjection() { }

    static void historical(IntelligenceExchange.Projection out, HistoricalReconstruction.Manifest snapshot) {
        if (snapshot.state() != HistoricalReconstruction.State.AVAILABLE) {
            out.missing("MANIFEST", snapshot.state().name());
            return;
        }
        put(out, "MANIFEST", "RECONSTRUCTION", snapshot.algorithm(), null, "AVAILABLE",
                Map.of("reconstructionPolicy", snapshot.policy()), List.of());
        snapshot.coverage().forEach(value -> {
            if (value.state().name().equals("QUALIFIED")) {
                put(out, value.family().name() + "_COVERAGE", "COVERAGE", value.state().name(), null, value.state().name(), Map.of(), List.of());
            } else out.missing(value.family().name() + "_COVERAGE", value.state().name());
        });
        snapshot.events().forEach(value -> event(out, value));
        snapshot.context().forEach(value -> context(out, value));
        snapshot.calendar().ifPresent(calendar -> {
            if (!out.support(List.of(calendar.proof()), "context")) { out.missing("SESSION", "AUTHORIZATION_DENIED"); return; }
            calendar.sessions().forEach(session -> {
                var fields = new TreeMap<String, String>(Map.of("calendarVersion", session.calendarVersion(),
                        "session", session.segment().name(), "tradingDate", session.sessionDate().toString()));
                session.window().ifPresent(window -> {
                    fields.put("opensAt", window.from().toString());
                    fields.put("closesAt", window.until().toString());
                });
                put(out, "SESSION", session.id(), calendar.proof().revision(), calendar.proof().predecessor().orElse(null),
                        "QUALIFIED", fields, List.of(evidence(calendar.proof())));
            });
        });
        snapshot.surprises().forEach(value -> {
            var facts = List.of(value.actual(), value.expected());
            if (!out.support(facts, "surprise")) { out.missing("SURPRISE", "AUTHORIZATION_DENIED"); return; }
            put(out, "SURPRISE", value.actual().revision(), value.id(), null, "QUALIFIED",
                    Map.of("kind", value.kind().name(), "value", value.value().value().toPlainString(), "unit", value.value().unit(),
                            "preReleaseCut", value.expectationCut().decisionAt().toString()), facts.stream().map(FeatureProjection::evidence).toList());
        });
        snapshot.news().forEach(item -> {
            var family = item.target() instanceof CompanyTarget ? "COMPANY" : "SECTOR";
            if (out.recipient.targets().contains(item.target().key()) && item.authority().isPresent()
                    && item.earliestGrantExpiry().isPresent() && out.permit("news-reference")) {
                item.earliestGrantExpiry().ifPresent(out::limit);
                put(out, family + "_REFERENCE", item.target().key(), item.assessmentId(), null, item.state().name(),
                        Map.of("coverageSufficient", Boolean.toString(item.coverageSufficient())), List.of());
            } else out.missing(family, "UNAVAILABLE");
        });
    }

    private static void event(IntelligenceExchange.Projection out, HistoricalReconstruction.Event event) {
        var facts = event.claims().stream().flatMap(claim -> claim.evidence().stream()).distinct().toList();
        if (!out.support(facts, "event")) { out.missing("EVENT", "AUTHORIZATION_DENIED"); return; }
        var family = switch (event.kind().family()) {
            case GLOBAL_MARKET, GLOBAL_MACRO, GEOPOLITICAL -> "GLOBAL_EVENT";
            case CORPORATE -> "CORPORATE_EVENT";
            default -> "INDIA_MACRO_EVENT";
        };
        event.claims().forEach(claim -> {
            var fields = new TreeMap<String, String>(Map.of("kind", event.kind().name(), "component", claim.field().name(),
                    "stage", claim.stage().name(), "claimState", claim.state().name(), "exposure", event.exposure().name(),
                    "novelty", event.novelty().toString(), "transmissionChannels", event.channels().toString()));
            discloseValue(out, fields, facts, "event-value", claim.value());
            put(out, family, event.canonical(), event.edition(), event.previous().orElse(null), event.state().name(),
                    fields, facts.stream().map(FeatureProjection::evidence).toList());
        });
    }

    private static void context(IntelligenceExchange.Projection out, HistoricalReconstruction.Slice cell) {
        var family = cell.family().name() + "_CONTEXT";
        var facts = Stream.of(cell.evidence(), cell.coverageEvidence(), cell.domesticAuthority()).flatMap(java.util.Optional::stream).toList();
        if (facts.isEmpty()) { out.missing(family, cell.state().name()); return; }
        if (!out.support(facts, "context")) { out.missing(family, "AUTHORIZATION_DENIED"); return; }
        var fields = new TreeMap<String, String>(Map.of("role", cell.role(), "coverage", cell.coverageState().name(),
                "alignment", cell.alignment().name()));
        cell.sourceSession().ifPresent(session -> fields.put("sourceSession", session.id()));
        cell.targetSession().ifPresent(session -> fields.put("targetSession", session.id()));
        cell.age().ifPresent(age -> {
            fields.put("sourceAge", age.sourceAge().toString());
            fields.put("availableAge", age.availableAge().toString());
            age.maximumAgeBoundary().ifPresent(until -> fields.put("freshUntil", until.toString()));
        });
        discloseValue(out, fields, facts, "context-value", cell.value());
        put(out, family, cell.cell(), cell.edition(), cell.evidence().flatMap(HistoricalReconstruction.Evidence::predecessor).orElse(null),
                cell.state().name(), fields, facts.stream().map(FeatureProjection::evidence).toList());
    }

    private static void discloseValue(IntelligenceExchange.Projection out, Map<String, String> fields,
            List<HistoricalReconstruction.Evidence> facts, String field, java.util.Optional<HistoricalReconstruction.Quantity> quantity) {
        quantity.ifPresent(value -> {
            if (!out.support(facts, field)) { fields.put("valueState", "AUTHORIZATION_DENIED"); out.degraded = true; return; }
            fields.put("value", value.value().toPlainString());
            fields.put("unit", value.unit());
            value.basis().ifPresent(basis -> fields.put("basis", basis));
        });
    }

    static void surprise(IntelligenceExchange.Projection out, SurpriseModel.Assessment view) {
        actual(out, "ACTUAL", view.actual());
        actual(out, "ORIGINAL_ACTUAL", view.original());
        actual(out, "PRIOR_AS_KNOWN", view.prior().asKnown());
        actual(out, "PRIOR_ORIGINAL", view.prior().original());
        actual(out, "PRIOR_LATER", view.prior().later());
        actual(out, "REVISION_PREDECESSOR", view.revisionPredecessor());
        for (var result : List.of(view.initialSurprise(), view.revisionSurprise())) {
            if (result.value().isEmpty()) { out.missing("EXPECTATION", result.reason().name()); continue; }
            var pair = result.value().orElseThrow();
            var expected = pair.expectation();
            var ref = expected.declaration().pointer().revision();
            if (!eligible(out, pair.actual()) || !out.support(ref.scope().dataset(), "surprise",
                    expected.grants().stream().map(grant -> grant.expiresAt()).toList())) {
                out.missing("EXPECTATION", "AUTHORIZATION_DENIED");
                continue;
            }
            var proof = new IntelligenceWire.Evidence(ref.revisionId().key(), null,
                    expected.binding().revisions().stream().map(refValue -> refValue.revisionId().key()).toList(),
                    expected.journalVisibleAt().map(Instant::toString).orElse(null), clocks(expected.clocks()));
            put(out, "EXPECTATION", pair.actual().eventId(), pair.difference().evidenceId(), null, "QUALIFIED",
                    Map.of("value", expected.matchedValue().toPlainString(), "unit", pair.actual().release().series().unit().name(),
                            "difference", pair.difference().value().toPlainString(), "differenceUnit", pair.difference().unit().name(),
                            "kind", pair.difference().kind().name()), List.of(evidence(pair.actual()), proof));
        }
        difference(out, view.revisionMagnitude(), view.actual(), view.revisionPredecessor());
        difference(out, view.prior().change(), view.actual(), view.prior().asKnown());
    }

    private static void actual(IntelligenceExchange.Projection out, String family, SurpriseModel.Result<SurpriseModel.Actual> result) {
        if (result.value().isEmpty()) { out.missing(family, result.reason().name()); return; }
        var value = result.value().orElseThrow();
        if (!eligible(out, value)) { out.missing(family, "AUTHORIZATION_DENIED"); return; }
        put(out, family, value.eventId(), value.edition().revisionId().key(),
                value.predecessor().map(ref -> ref.revisionId().key()).orElse(null), "QUALIFIED",
                Map.of("value", value.value().toPlainString(), "unit", value.release().series().unit().name(),
                        "stage", value.stage().name()), List.of(evidence(value)));
    }

    private static void difference(IntelligenceExchange.Projection out, SurpriseModel.Result<SurpriseModel.Difference> result,
            SurpriseModel.Result<SurpriseModel.Actual> actual, SurpriseModel.Result<SurpriseModel.Actual> prior) {
        if (result.value().isEmpty() || actual.value().isEmpty() || prior.value().isEmpty()) return;
        var left = actual.value().orElseThrow();
        var right = prior.value().orElseThrow();
        var value = result.value().orElseThrow();
        if (!eligible(out, left) || !eligible(out, right)) { out.missing(value.kind().name(), "AUTHORIZATION_DENIED"); return; }
        put(out, value.kind().name(), left.eventId(), value.evidenceId(), null, "QUALIFIED",
                Map.of("value", value.value().toPlainString(), "unit", value.unit().name()), List.of(evidence(left), evidence(right)));
    }

    private static boolean eligible(IntelligenceExchange.Projection out, SurpriseModel.Actual value) {
        return out.support(value.edition().scope().dataset(), "surprise", value.grants().stream().map(grant -> grant.expiresAt()).toList());
    }

    private static IntelligenceWire.Evidence evidence(SurpriseModel.Actual actual) {
        return new IntelligenceWire.Evidence(actual.edition().revisionId().key(), actual.predecessor().map(ref -> ref.revisionId().key()).orElse(null),
                actual.lineage().stream().map(ref -> ref.revisionId().key()).toList(),
                actual.binding().journalVisibleAt().map(Instant::toString).orElse(null), clocks(actual.clocks()));
    }

    private static IntelligenceWire.Evidence evidence(HistoricalReconstruction.Evidence value) {
        var fields = new TreeMap<String, String>();
        value.clocks().forEach(stamp -> stamp.bounds().ifPresent(bounds -> {
            fields.put(stamp.field().name() + ".earliest", bounds.earliest().toString());
            fields.put(stamp.field().name() + ".latest", bounds.latest().toString());
            fields.put(stamp.field().name() + ".precision", stamp.precision().name());
        }));
        value.valid().ifPresent(window -> fields.put("validUntil", window.until().toString()));
        return new IntelligenceWire.Evidence(value.revision(), value.predecessor().orElse(null), value.lineage(),
                value.committed().map(Instant::toString).orElse(null), fields);
    }

    private static Map<String, String> clocks(TemporalEvidence value) {
        var fields = new TreeMap<String, String>();
        value.clocks().forEach((field, stamp) -> stamp.bounds().ifPresent(bounds -> {
            fields.put(field.name() + ".earliest", bounds.earliest().toString());
            fields.put(field.name() + ".latest", bounds.latest().toString());
            fields.put(field.name() + ".precision", stamp.precision().name());
        }));
        return fields;
    }

    static void put(IntelligenceExchange.Projection out, String family, String subject, String revision, String previous, String state,
            Map<String, String> values, List<IntelligenceWire.Evidence> evidence) {
        out.add(new IntelligenceWire.Row(family, subject, revision, previous, state, values, evidence));
    }
}

package com.zerored.gmie.integration;

import static com.zerored.gmie.integration.FeatureProjection.put;

import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.news.NewsPlanning.SectorTarget;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

final class ConstituentProjection {
    private ConstituentProjection() { }

    static void project(IntelligenceExchange.Projection out, ConsumerContract.Response response) {
        if (response.state() == ConsumerContract.ResponseState.AUTHORIZATION_DENIED) { out.denied = true; return; }
        if (response.state() != ConsumerContract.ResponseState.AVAILABLE) {
            out.missing("CONSTITUENT", response.state().name());
            return;
        }
        if (!out.permit("constituent")) { out.denied = true; return; }
        response.items().forEach(item -> item(out, response, item));
        for (var context : response.context()) {
            if (!out.permit("context-reference")) { out.missing(context.category().name(), "AUTHORIZATION_DENIED"); continue; }
            context.grants().forEach(grant -> out.limit(grant.expires()));
            put(out, "EXTERNAL_REFERENCE", context.category().name(), context.assessmentId().orElse(context.state().name()), null,
                    context.state().name(), Map.of(), context.evidence().stream().map(value -> evidence(value.reference())).toList());
        }
    }

    private static void item(IntelligenceExchange.Projection out, ConsumerContract.Response response, ConsumerContract.Item item) {
        var family = item.target() instanceof SectorTarget ? "SECTOR" : "COMPANY";
        var target = item.target().key();
        var authority = item.authority().orElse(null);
        if (authority == null || (item.state() != ConsumerContract.State.QUALIFIED && item.state() != ConsumerContract.State.DEGRADED)) {
            put(out, family, target, item.state().name(), null, item.state().name(), Map.of(), List.of());
            out.degraded = true;
            return;
        }
        item.earliestGrantExpiry().ifPresent(out::limit);
        item.grants().forEach(grant -> out.limit(grant.expires()));
        var fields = new TreeMap<String, String>(Map.of("authorityVersion", authority.version(),
                "effectiveMembership", authority.atEffective().name(), "decisionMembership", authority.atDecision().name(),
                "coverageSufficient", Boolean.toString(item.coverageSufficient()), "exchangePolicy", response.policyVersion()));
        response.interpreter().ifPresent(value -> fields.put("interpreter", value));
        item.consumerAvailability().ifPresent(value -> fields.put("consumerAvailableAt", value.availableAt().toString()));
        if (item.target() instanceof SectorTarget value) {
            fields.put("taxonomy", value.taxonomy());
            fields.put("taxonomyVersion", value.version());
        }
        var proofs = Stream.concat(Stream.of(authority.membership(), authority.identity()).flatMap(Optional::stream),
                authority.assignments().stream().flatMap(value -> Stream.of(value.assignment(), value.taxonomy())))
                .map(ConstituentProjection::evidence).toList();
        put(out, family, target, item.assessmentId(), null, item.state().name(), fields, proofs);
        out.degraded |= item.state() == ConsumerContract.State.DEGRADED || !item.coverageSufficient();
        item.coverage().forEach(coverage -> {
            var detail = new TreeMap<String, String>(Map.of("category", coverage.category().name(), "geography", coverage.geography().name()));
            coverage.checked().ifPresent(value -> detail.put("checkedAt", value.toString()));
            coverage.latestEligiblePublication().ifPresent(value -> detail.put("latestEligiblePublication", value.toString()));
            coverage.interval().ifPresent(value -> {
                detail.put("from", value.from().toString());
                detail.put("until", value.until().toString());
            });
            put(out, family + "_COVERAGE", target, coverage.scope(), null, coverage.state().name(), detail,
                    coverage.monitoring().stream().map(ConstituentProjection::evidence).toList());
        });
        for (var event : item.events()) news(out, family, target, item.assessmentId(), event);
    }

    private static void news(IntelligenceExchange.Projection out, String family, String target, String assessment, ConsumerContract.Event event) {
        var fields = new TreeMap<String, String>(Map.of("target", target, "novelty", event.novelty().name()));
        var revision = event.newsAssessmentId().orElse(assessment);
        boolean sentiment = out.permit("sentiment");
        if (sentiment) event.sentiment().ifPresent(value -> fields.put("sentiment", value.name()));
        else { fields.put("sentimentState", "AUTHORIZATION_DENIED"); out.degraded = true; }
        put(out, family + "_NEWS", event.economicId(), revision, event.previousNewsAssessmentId().orElse(null),
                event.state().name(), fields, event.editions().stream().map(ConstituentProjection::evidence).toList());
        if (!sentiment) return;
        for (var finding : event.findings()) {
            var detail = new TreeMap<String, String>();
            detail.put("target", target);
            detail.put("eventRevision", revision);
            detail.put("component", finding.component().name());
            detail.put("assertion", finding.assertion().name());
            detail.put("sentiment", finding.sentiment().name());
            detail.put("materiality", finding.materiality().name());
            detail.put("severity", finding.severity().name());
            detail.put("urgency", finding.urgency().name());
            detail.put("certainty", finding.certainty().name());
            detail.put("relevance", finding.relevance().name());
            detail.put("occurrenceFrom", finding.timing().occurrence().from().toString());
            detail.put("occurrenceThrough", finding.timing().occurrence().through().toString());
            detail.put("editionPublication", finding.timing().editionPublication().bounds().latest().toString());
            detail.put("receipt", finding.timing().receipt().bounds().latest().toString());
            detail.put("firstKnown", finding.timing().firstKnown().bounds().latest().toString());
            detail.put("qualification", finding.timing().qualification().bounds().latest().toString());
            detail.put("availability", finding.timing().available().latest().toString());
            detail.put("publicationAge", finding.timing().publicationAge().toString());
            finding.channel().ifPresent(value -> detail.put("transmissionChannel", value.name()));
            var lineage = new ArrayList<>(List.of(evidence(finding.evidence())));
            finding.relationship().ifPresent(value -> {
                detail.put("relationship", value.type().name());
                detail.put("actorToConstituent", Boolean.toString(value.actorToConstituent()));
                lineage.add(evidence(value.authority()));
            });
            put(out, family + "_FINDING", event.economicId(), finding.evidence().edition(), null, finding.certainty().name(), detail, lineage);
        }
    }

    private static IntelligenceWire.Evidence evidence(ConsumerContract.EvidenceRef value) {
        return new IntelligenceWire.Evidence(value.edition(), value.predecessor().orElse(null), value.lineage(),
                value.journalVisible().map(Instant::toString).orElse(null), Map.of());
    }
}

package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.source.india.DomesticDocument.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.DomesticRoute;
import com.zerored.gmie.acquisition.DomesticRoute.Extract;
import com.zerored.gmie.acquisition.DomesticRoute.Reconciliation;
import com.zerored.gmie.acquisition.DomesticRoute.Use;
import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.india.DomesticDocument;
import com.zerored.gmie.source.india.OfflineEconomicRelease.DecimalField;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Edition;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Invented review artifacts only. A document URL is inert metadata. */
class DomesticDocumentTest {
    private static final LocalDate DAY = LocalDate.of(2025, 1, 3);
    private static final Dataset NOTICES = dataset("notices", NOTICE_SCHEMA);
    private static final Dataset RATES = dataset("levels", RATES_SCHEMA);
    private static final String SEBI = "https://www.sebi.gov.in/invented";
    private static final String PIB = "https://pib.gov.in/invented";
    private static final String RBI = "https://www.rbi.org.in/invented";
    private static final Notice ORIGINAL = new Notice(Change.ORIGINAL, Optional.empty());
    private static final Edition FIRST = new Edition("first", Change.ORIGINAL, Optional.empty());

    @Test
    void publishedBoundsMustFitIndianDisplayDateAndPrecedeReceiptAndQualification() {
        var qualified = START.plusSeconds(3);
        var valid = circular(publication(NOTICES, "clock", Optional.of(Stamp.bounded(START, START.plusSeconds(1),
                TemporalEvidence.Origin.SYNTHETIC, "fixture-range"))));
        assertFalse(valid.established(qualified.minusNanos(1)));
        assertTrue(valid.established(qualified));
        assertFalse(circular(publication(NOTICES, "date-only", Optional.empty())).established(NOW));
        assertFalse(circular(publication(NOTICES, "wrong-day", Optional.of(stamp(START.minus(Duration.ofDays(1)))))).established(NOW));
        assertFalse(circular(publication(NOTICES, "late", Optional.of(Stamp.bounded(START, START.plusSeconds(2).plusNanos(1),
                TemporalEvidence.Origin.SYNTHETIC, "fixture-late")))).established(NOW));
        var crossing = new Publication(NOTICES.id(), NOTICE_SCHEMA, "midnight", "crossing", DAY, Optional.empty(),
                Optional.empty(), Optional.of(Stamp.bounded(Instant.parse("2025-01-03T18:29:59Z"),
                Instant.parse("2025-01-03T18:30:00Z"), TemporalEvidence.Origin.SYNTHETIC, "fixture-midnight")),
                Optional.of(START.plusSeconds(20_000)), Optional.of(START.plusSeconds(20_001)));
        assertFalse(circular(crossing).established(START.plusSeconds(20_002)));
        assertThrows(IllegalArgumentException.class, () -> new Publication(NOTICES.id(), NOTICE_SCHEMA,
                "embargo", "embargo-note", DAY, Optional.empty(), Optional.of(START.plusSeconds(1)),
                Optional.of(stamp(START)), Optional.of(START.plusSeconds(2)), Optional.of(qualified)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://www.sebi.gov.in/invented", "https://sebi.gov.in.example.invalid/invented",
            "https://sebi.gov.in:443/invented", "https://sebi.gov.in/invented#part",
            "https://sebi.gov.in/first/../second", "https://pib.gov.in/invented"})
    void unboundOrAmbiguousDocumentLinksFailClosed(String uri) {
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.SEBI, uri, "SEBI", Kind.CIRCULAR,
                Relation.ORIGINAL, "securities", "first", null, null));
    }

    @Test
    void issuerLineageProposalAndMonetaryStageRemainDistinct() {
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.SEBI, SEBI, "RBI", Kind.CIRCULAR,
                Relation.ORIGINAL, "wrong", "first", null, null));
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.PIB, PIB, "SEBI", Kind.CIRCULAR,
                Relation.ORIGINAL, "wrong", "first", null, null));
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.RBI, RBI, "RBI", Kind.CPI,
                Relation.ORIGINAL, "wrong", "first", null, null));
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.RBI, RBI, "RBI", Kind.MPC_MINUTES,
                Relation.ORIGINAL, "minutes", "first", null, null));
        var minutes = notice(Channel.RBI, RBI, "RBI", Kind.MPC_MINUTES, Relation.ORIGINAL, "minutes", "first", "decision", null);
        assertEquals(Effect.INFORMATION, minutes.effect(DAY));
        assertThrows(IllegalArgumentException.class, () -> minutes.extract(NOTICES, ratio(Rate.SDF, "5"), AGREEMENT));
        assertThrows(IllegalArgumentException.class, () -> notice(Channel.SEBI, SEBI, "SEBI", Kind.AMENDMENT,
                Relation.ORIGINAL, "same", "first", "same", null));
        for (var kind : List.of(Kind.CONSULTATION, Kind.DRAFT)) {
            var draft = notice(Channel.SEBI, SEBI, "SEBI", kind, Relation.ORIGINAL, "draft", "first", null, null);
            assertEquals(Effect.PROPOSED, draft.effect(DAY.plusYears(1)));
            assertThrows(IllegalArgumentException.class, () -> notice(Channel.SEBI, SEBI, "SEBI", kind,
                    Relation.ORIGINAL, "draft", "first", null, DAY));
        }
    }

    @Test
    void copiesRetainOneOfficialDevelopmentAndCannotConferLegalEffect() {
        var original = notice(Channel.SEBI, SEBI, "SEBI", Kind.CIRCULAR, Relation.ORIGINAL, "rules", "first", null, DAY);
        var hindi = notice(Channel.SEBI, SEBI, "SEBI", Kind.CIRCULAR, Relation.TRANSLATION, "rules", "first", null, DAY);
        var republication = notice(Channel.PIB, PIB, "SEBI", Kind.CIRCULAR, Relation.REPUBLICATION, "rules", "first", null, DAY);
        var changedDate = notice(Channel.PIB, PIB, "SEBI", Kind.CIRCULAR, Relation.REPUBLICATION,
                "rules", "first", null, DAY.plusDays(1));
        assertEquals(Effect.ANNOUNCED, original.effect(DAY.minusDays(1)));
        assertEquals(Effect.EFFECTIVE_DATE_REACHED, original.effect(DAY));
        assertEquals(Effect.DATE_UNKNOWN, circular(publication(NOTICES, "missing-date", Optional.of(stamp(START)))).effect(DAY));
        var fact = evidence(original, ORIGINAL);
        assertEquals(Reconciliation.SAME_EDITION, DomesticRoute.compare(fact, fact));
        for (var copy : List.of(hindi, republication)) {
            assertEquals(Effect.COPY_ONLY, copy.effect(DAY));
            assertEquals(original.development(), copy.development());
            assertNotEquals(original.binding(), copy.binding());
            assertEquals(Reconciliation.RELATED_COPY, DomesticRoute.compare(fact, evidence(copy, ORIGINAL)));
        }
        assertEquals(Reconciliation.CONFLICT, DomesticRoute.compare(fact, evidence(changedDate, ORIGINAL)));
        var independent = notice(Channel.PIB, PIB, "GOI.FINANCE", Kind.POLICY_DECISION, Relation.ORIGINAL,
                "rules", "first", null, DAY);
        assertEquals(Reconciliation.DIFFERENT_DEVELOPMENT, DomesticRoute.compare(fact, evidence(independent, ORIGINAL)));
    }

    @Test
    void correctionsAndWithdrawalsRequireExplicitPredecessors() {
        var original = notice(Channel.SEBI, SEBI, "SEBI", Kind.CIRCULAR, Relation.ORIGINAL, "rules", "first", null, DAY);
        var second = notice(Channel.SEBI, SEBI, "SEBI", Kind.CIRCULAR, Relation.ORIGINAL, "rules", "second", null, DAY);
        var first = evidence(original, ORIGINAL);
        var parent = first.fact().claim().revision();
        var changed = evidence(second, new Notice(Change.CORRECTION, Optional.of("first")));
        assertEquals(Optional.of(parent), changed.fact().claim().predecessor());
        assertTrue(changed.fact().temporal().clocks().containsKey(Field.SOURCE_REVISION));
        assertFalse(changed.fact().temporal().clocks().containsKey(Field.ACTUAL_RELEASE));
        assertEquals(Reconciliation.DISTINCT_EDITION, DomesticRoute.compare(first, changed));
        assertThrows(IllegalArgumentException.class, () -> second.extract(NOTICES,
                new Notice(Change.CORRECTION, Optional.empty()), AGREEMENT));
        var withdrawal = notice(Channel.SEBI, SEBI, "SEBI", Kind.WITHDRAWAL, Relation.ORIGINAL,
                "cancellation", "third", "rules", null);
        var retract = new Retract(parent);
        assertThrows(IllegalArgumentException.class, () -> withdrawal.extract(NOTICES, ORIGINAL, AGREEMENT));
        var tombstone = evidence(withdrawal, retract).fact();
        assertEquals(Change.WITHDRAWAL, tombstone.claim().change());
        assertEquals(Optional.of(parent), tombstone.claim().predecessor());
        assertTrue(tombstone.value().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> withdrawal.extract(NOTICES,
                new Retract(ref(RATES.id(), "different", "first")), AGREEMENT));
        var source = new Extract(original, ORIGINAL);
        var removed = new Extract(withdrawal, retract);
        var allowed = permission(new AtomicBoolean(true), EnumSet.allOf(Use.class));
        assertThrows(IllegalArgumentException.class, () -> route(List.of(removed), allowed, Product.SEBI_FEED, true));
        assertDoesNotThrow(() -> route(List.of(source, removed), allowed, Product.SEBI_FEED, true));
    }

    @ParameterizedTest
    @EnumSource(Rate.class)
    void individuallyBoundRatesArePercentageLevelsAndConflictingValuesAreNeverAveraged(Rate rate) {
        var document = rates();
        var observation = evidence(document, ratio(rate, "6.25"));
        var value = assertInstanceOf(Observation.EconomicValue.class, observation.fact().value().orElseThrow());
        assertEquals("rbi-policy:" + rate, value.series());
        assertEquals(new BigDecimal("6.25"), value.value());
        assertEquals(Unit.PERCENT, value.unit());
        assertEquals(Reconciliation.SAME_EDITION, DomesticRoute.compare(observation, evidence(document, ratio(rate, "6.250"))));
        assertEquals(Reconciliation.CONFLICT, DomesticRoute.compare(observation, evidence(document, ratio(rate, "6.50"))));
        for (var invalid : List.of("-0.01", "100.0001")) {
            assertThrows(IllegalArgumentException.class, () -> document.extract(RATES, ratio(rate, invalid), AGREEMENT));
        }
        assertThrows(IllegalArgumentException.class, () -> document.extract(RATES,
                new Ratio(rate, new DecimalField("625", Unit.BASIS_POINTS), FIRST), AGREEMENT));
        assertThrows(IllegalArgumentException.class, () -> document.extract(RATES,
                new Ratio(rate, new DecimalField("6.25", Unit.PERCENT),
                        new Edition("copy", Change.REPRINT, Optional.of("first"))), AGREEMENT));
    }

    @Test
    void twoRatesInOnePublicationRemainIndependentMeasurements() {
        var doc = rates();
        var sdf = evidence(doc, ratio(Rate.SDF, "5.75"));
        var msf = evidence(doc, ratio(Rate.MSF, "6.25"));
        assertEquals(Reconciliation.DISTINCT_MEASURE, DomesticRoute.compare(sdf, msf));
        assertThrows(NullPointerException.class, () -> ratio(null, "5.75"));
    }

    @Test
    void reviewedManifestAndIndependentSourceEntitlementsAreBothRequired() {
        var source = new Extract(circular(publication(NOTICES, "approved", Optional.of(stamp(START)))), ORIGINAL);
        var current = new AtomicBoolean(true);
        var allowed = permission(current, EnumSet.allOf(Use.class));
        var manifest = List.of(source);
        var reader = route(manifest, allowed, Product.SEBI_FEED, true).policy().guard().orElseThrow();
        assertTrue(reader.mayRead(START));
        assertFalse(reader.mayRead(START.minusNanos(1)));
        assertFalse(reader.mayRead(NOW));
        assertFalse(reader.allowFixtureOutput());
        assertTrue(reader.releaseUntil("consumer", START).isEmpty());
        assertFalse(reader.mayStore(START, Duration.ofSeconds(1)));
        var fact = source.document().extract(NOTICES, source.body(), "wrong-grant").getFirst();
        assertFalse(reader.matchesProof(fact));
        assertFalse(reader.mayProject(fact, Observation.Role.MACRO_BACKGROUND, START));
        assertFalse(route(manifest, allowed, Product.SEBI_FEED, false).policy().guard().orElseThrow().mayRead(START));
        var missing = permission(current, Set.of(Use.READ, Use.DERIVE));
        assertFalse(route(manifest, missing, Product.SEBI_FEED, true).policy().guard().orElseThrow().mayRead(START));
        var unavailable = new DomesticRoute.Grant("review-v1", START, NOW, Duration.ofSeconds(10), EnumSet.allOf(Use.class),
                () -> { throw new IllegalStateException("unavailable grant witness"); });
        assertFalse(route(manifest, unavailable, Product.SEBI_FEED, true).policy().guard().orElseThrow().mayRead(START));
        current.set(false);
        assertFalse(reader.mayRead(START));
        assertThrows(IllegalArgumentException.class, () -> route(manifest, allowed, Product.RBI_PRESS_FEED, true));
        assertThrows(IllegalArgumentException.class, () -> route(manifest, allowed, null, true));
        assertThrows(IllegalArgumentException.class, () -> route(List.of(source, source), allowed, Product.SEBI_FEED, true));
        assertThrows(IllegalArgumentException.class, () -> permission(current, Set.of(), START));
    }

    private static Dataset dataset(String id, String schema) {
        return new Dataset(new DatasetId(PROVIDER, "invented-" + id), Route.IN_MEMORY, CAPABILITIES,
                Set.of(Category.PUBLICATION, Category.ECONOMIC), Qualification.QUALIFIED, schema, AGREEMENT);
    }

    private static Publication publication(Dataset dataset, String name, Optional<Stamp> published) {
        return new Publication(dataset.id(), dataset.definitionVersion(), name, name, DAY, Optional.empty(),
                Optional.empty(), published, Optional.of(START.plusSeconds(2)), Optional.of(START.plusSeconds(3)));
    }

    private static DomesticDocument circular(Publication release) {
        return new DomesticDocument(release, Channel.SEBI, URI.create(SEBI), "en", "SEBI", "rules", Kind.CIRCULAR,
                Relation.ORIGINAL, "first", Optional.empty(), Optional.empty(), "equities", Optional.empty(), Optional.empty());
    }

    private static DomesticDocument notice(Channel channel, String link, String issuer, Kind kind, Relation relation,
            String reference, String edition, String parent, LocalDate effective) {
        var document = publication(NOTICES, "notice-" + reference + "-" + edition, Optional.of(stamp(START)));
        return new DomesticDocument(document, channel, URI.create(link), relation == Relation.TRANSLATION ? "hi" : "en",
                issuer, reference, kind, relation, edition, Optional.ofNullable(parent), Optional.ofNullable(effective),
                "equities", Optional.empty(), Optional.empty());
    }

    private static DomesticDocument rates() {
        return new DomesticDocument(publication(RATES, "policy", Optional.of(stamp(START))), Channel.RBI, URI.create(RBI),
                "en", "RBI", "rates", Kind.POLICY_RATES, Relation.ORIGINAL, "first", Optional.empty(),
                Optional.of(DAY), "banking", Optional.empty(), Optional.of("financial-services"));
    }

    private static Ratio ratio(Rate rate, String value) {
        return new Ratio(rate, new DecimalField(value, Unit.PERCENT), FIRST);
    }

    private static DomesticRoute.Evidence evidence(DomesticDocument doc, Body body) {
        var fact = doc.extract(body instanceof Ratio ? RATES : NOTICES, body, AGREEMENT).getFirst();
        return new DomesticRoute.Evidence(doc, fact, START.plusSeconds(5), doc.effect(DAY));
    }

    private static DomesticRoute.Grant permission(AtomicBoolean current, Set<Use> uses) {
        return permission(current, uses, NOW);
    }

    private static DomesticRoute.Grant permission(AtomicBoolean current, Set<Use> uses, Instant until) {
        return new DomesticRoute.Grant("review-v1", START, until, Duration.ofSeconds(10), uses, current::get);
    }

    private static DomesticRoute route(List<Extract> manifest, DomesticRoute.Grant grant, Product product, boolean derive) {
        var permission = grant(scope(NOTICES.id(), Category.PUBLICATION, Entitlement.Operation.DERIVE));
        var rights = new Entitlement(CLOCK, Set.of(TRUSTED), derive ? List.of(permission) : List.of());
        var base = new JournalRequest.Policy(NOTICES, Category.PUBLICATION, rights, policies());
        var feed = Optional.ofNullable(product).map(route -> new ProviderAcquisition.Plan(DATASET, ProviderRequest.feed(route),
                Entitlement.Environment.SYNTHETIC));
        return new DomesticRoute(base, grant, manifest, feed);
    }
}

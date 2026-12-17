package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.constituent.ConstituentAuthority.*;
import static com.zerored.gmie.constituent.ConstituentPlan.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.acquisition.ProviderPayloads;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** All legal names, instrument references and relationships in this suite are invented. */
class ConstituentPlannerTest {
    private static final CompanyId A = new CompanyId("fixture-a");
    private static final CompanyId B = new CompanyId("fixture-b");
    private static final CompanyId C = new CompanyId("fixture-c");
    private static final CompanyId SUPPLIER = new CompanyId("fixture-overseas-supplier");
    private static final CompanyId CUSTOMER = new CompanyId("fixture-customer");
    private static final CompanyId COMPETITOR = new CompanyId("fixture-competitor");
    private static final CompanyId GROUP = new CompanyId("fixture-group");
    private static final Window COVERED = window(0, 300);
    private static final Dataset SOURCE = new Dataset(new DatasetId(PROVIDER, "event-memory-constituent"), Route.IN_MEMORY,
            CAPABILITIES, Set.of(Category.PUBLICATION), Qualification.QUALIFIED, SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, AGREEMENT);
    private static final GmieProperties SETTINGS = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 5),
            Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);

    @Test
    void activeUnknownAndExplicitNonMemberStayDistinct() {
        var f = standard();
        var missing = new CompanyId("unknown-company");
        var result = f.plan(30, 35, direct(A), direct(missing), direct(C));
        assertEquals(List.of(A), result.monitoringTargets());
        assertEquals(List.of(A), result.independentTargets());
        assertEquals(Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, result.universe().coverage().orElseThrow());
        assertEquals(3, result.universe().declaredFixtureCompanies());
        assertEquals(State.QUALIFIED, result.decisions().get(0).state());
        assertEquals(State.UNKNOWN, result.decisions().get(1).state());
        assertEquals(MembershipStatus.UNAVAILABLE, result.decisions().get(1).atOccurrence());
        assertEquals(State.NOT_MEMBER, result.decisions().get(2).state());
        assertEquals(MembershipStatus.NON_MEMBER, result.decisions().get(2).atDecision());
    }

    @Test
    void advertisedAdditionBecomesEffectiveHalfOpenAndDoesNotAuthorizeAnEarlierEvent() {
        var f = standard();
        assertEquals(MembershipStatus.NON_MEMBER, f.plan(40, 59, direct(B)).decisions().getFirst().atDecision());
        var earlierEvent = f.plan(59, 60, direct(B));
        assertEquals(List.of(B), earlierEvent.monitoringTargets());
        assertTrue(earlierEvent.independentTargets().isEmpty());
        assertEquals(MembershipStatus.NON_MEMBER, earlierEvent.decisions().getFirst().atOccurrence());
        assertEquals(MembershipStatus.MEMBER, earlierEvent.decisions().getFirst().atDecision());
        assertEquals(List.of(B), f.plan(60, 60, direct(B)).independentTargets());
    }

    @Test
    void removalStopsTrackingButEarlierHistoryAndContinuousCoverageRemainReconstructable() {
        var f = standard();
        var earlier = f.plan(90, 99, direct(A));
        var now = f.plan(90, 100, direct(A));
        assertEquals(List.of(A), earlier.independentTargets());
        assertEquals(MembershipStatus.MEMBER, now.decisions().getFirst().atOccurrence());
        assertEquals(MembershipStatus.NON_MEMBER, now.decisions().getFirst().atDecision());
        assertTrue(now.monitoringTargets().isEmpty());
        assertEquals(earlier, f.plan(90, 99, direct(A)));
        var across = f.plan(ConstituentAuthority.INDEX, 99, 100, 110, direct(A));
        assertEquals(State.MEMBERSHIP_TRANSITION, across.decisions().getFirst().state());
        assertTrue(across.independentTargets().isEmpty());
        assertEquals(List.of(B), f.plan(ConstituentAuthority.INDEX, 70, 90, 110, direct(B)).independentTargets());
    }

    @Test
    void lateMembershipPublicationAndMissingConsumerWitnessCannotAuthorizeEarlierUse() {
        var f = new Fixture();
        f.original(entity(A), 5);
        f.original(manifest("late", Set.of(A), active(A)), 40);
        assertEquals(State.HISTORICALLY_UNAVAILABLE, f.plan(20, 35, direct(A)).universe().state());
        assertEquals(List.of(A), f.plan(20, 45, direct(A)).independentTargets());

        var g = new Fixture();
        g.original(entity(A), 5);
        var publication = g.original(manifest("unwitnessed", Set.of(A), active(A)), 10);
        g.facts.remove(publication);
        g.facts.add(time(publication, clock(publication.temporal(), Field.CONSUMER_DURABLE, null)));
        assertEquals(State.INCOMPATIBLE, g.plan(20, 30, direct(A)).universe().state());
        assertTrue(g.plan(20, 30, direct(A)).monitoringTargets().isEmpty());
    }

    @Test
    void conflictingOrGappedIntervalsCannotBeDeclaredCompleteAndPartialDoesNotPromoteAnyCompany() {
        var conflict = new Fixture();
        conflict.original(entity(A), 5);
        conflict.original(manifest("overlap", Set.of(A), row(A, true, 0, 180), row(A, false, 170, 300)), 10);
        assertEquals(State.CONFLICT, conflict.plan(20, 30, direct(A)).universe().state());
        assertTrue(conflict.plan(20, 30, direct(A)).universe().coverage().isEmpty());

        var gap = new Fixture();
        gap.original(entity(A), 5);
        gap.original(manifest("gap", Set.of(A), row(A, true, 0, 180), row(A, true, 200, 300)), 10);
        var gapped = gap.plan(20, 30, direct(A));
        assertEquals(State.INCOMPLETE, gapped.universe().state());
        assertEquals(Completeness.PARTIAL, gapped.universe().coverage().orElseThrow());
        assertTrue(gapped.independentTargets().isEmpty());

        var partial = new Fixture();
        partial.original(entity(A), 5);
        partial.original(new Membership("partial", COVERED, Completeness.PARTIAL, Set.of(A), List.of(active(A))), 10);
        assertEquals(State.INCOMPLETE, partial.plan(20, 30, direct(A)).universe().state());
        assertTrue(partial.plan(20, 30, direct(A)).monitoringTargets().isEmpty());
    }

    @Test
    void correctedMembershipDoesNotRewriteAnEarlierCutAndWithdrawalStopsPlans() {
        var f = new Fixture();
        f.original(entity(A), 5);
        var original = f.original(manifest("first", Set.of(A), active(A)), 10);
        var earlier = f.plan(20, 35, direct(A));
        var corrected = f.edition(manifest("correction", Set.of(A), row(A, true, 0, 25), row(A, false, 25, 300)),
                Change.CORRECTION, original, 50);
        assertEquals(List.of(A), earlier.independentTargets());
        assertEquals(earlier, f.plan(20, 35, direct(A)));
        var after = f.plan(20, 60, direct(A));
        assertEquals(MembershipStatus.MEMBER, after.decisions().getFirst().atOccurrence());
        assertEquals(MembershipStatus.NON_MEMBER, after.decisions().getFirst().atDecision());
        assertEquals(List.of(original.claim().revision(), corrected.claim().revision()),
                after.universe().proof().orElseThrow().lineage().stream().map(com.zerored.gmie.evidence.Eligibility.Edition::reference).toList());
        f.withdraw(corrected, 70);
        var withdrawn = f.plan(20, 80, direct(A));
        assertEquals(State.WITHDRAWN, withdrawn.universe().state());
        assertTrue(withdrawn.independentTargets().isEmpty());
        assertEquals(earlier, f.plan(20, 35, direct(A)));
    }

    @Test
    void tickerAndLegalNameChangesPreserveTheSameIdentityAtHistoricalOccurrence() {
        var f = standard();
        var identity = new Fixture();
        identity.original(entity(A, new Security("ordinary", Optional.of("XY0000000011"), COVERED,
                List.of(new Listing("exchange-listing", "fixture-venue", COVERED)))), 5);
        identity.original(manifest("first", Set.of(A), active(A)), 10);
        identity.original(alias("old-ticker", A, AliasKind.TICKER, "OLD", "exchange-listing", 0, 50), 10);
        identity.original(alias("new-ticker", A, AliasKind.TICKER, "NEW", "exchange-listing", 50, 300), 45);
        identity.original(alias("old-name", A, AliasKind.HISTORICAL_NAME, "Invented   Former Company", null, 0, 50), 10);
        identity.original(alias("new-name", A, AliasKind.OFFICIAL_NAME, "Invented Company", null, 50, 300), 45);
        var old = identity.plan(40, 75, direct(new AliasText(" old ", Optional.of(AliasKind.TICKER), Optional.of("fixture-venue"))));
        var renamed = identity.plan(50, 75, direct(new AliasText("new", Optional.of(AliasKind.TICKER), Optional.empty())));
        assertEquals(List.of(A), old.independentTargets());
        assertEquals(List.of(A), renamed.independentTargets());
        assertEquals(old.decisions().getFirst().identity().company(), renamed.decisions().getFirst().identity().company());
        assertEquals("exchange-listing", old.decisions().getFirst().identity().selectedListing().orElseThrow());
        assertEquals(List.of(A), identity.plan(40, 75, direct(new AliasText("invented former company",
                Optional.of(AliasKind.HISTORICAL_NAME), Optional.empty()))).independentTargets());
        assertEquals(List.of(A), identity.plan(50, 75, direct(new AliasText("Invented Company",
                Optional.of(AliasKind.OFFICIAL_NAME), Optional.empty()))).independentTargets());
        assertEquals(State.UNKNOWN, f.plan(40, 75, direct(new AliasText("invented unknown", Optional.empty(), Optional.empty())))
                .decisions().getFirst().identity().state());
    }

    @Test
    void aliasCollisionCanBeDisambiguatedOnlyByQualifiedListingAndLateAliasDoesNotBlockHistory() {
        var f = new Fixture();
        f.original(entity(A, security("first", "XY0000000011", "listing-a", "venue-a")), 5);
        f.original(entity(B, security("second", "XY0000000012", "listing-b", "venue-b")), 5);
        f.original(manifest("m", Set.of(A, B), active(A), active(B)), 10);
        f.original(alias("a-ticker", A, AliasKind.TICKER, "BOTH", "listing-a", 0, 300), 10);
        f.original(alias("b-ticker", B, AliasKind.TICKER, "BOTH", "listing-b", 0, 300), 50);
        f.original(alias("new-brand", B, AliasKind.BRAND, "new brand", null, 0, 300), 50);
        var unscoped = direct(new AliasText("BOTH", Optional.of(AliasKind.TICKER), Optional.empty()));
        assertEquals(List.of(A), f.plan(20, 35, unscoped).independentTargets());
        assertEquals(State.AMBIGUOUS, f.plan(20, 65, unscoped).decisions().getFirst().state());
        var scoped = direct(new AliasText("BOTH", Optional.of(AliasKind.TICKER), Optional.of("venue-b")));
        assertEquals(List.of(B), f.plan(20, 65, scoped).independentTargets());
        var brand = direct(new AliasText("new brand", Optional.of(AliasKind.BRAND), Optional.empty()));
        assertEquals(State.HISTORICALLY_UNAVAILABLE, f.plan(20, 35, brand).decisions().getFirst().state());
        assertEquals(List.of(B), f.plan(20, 65, brand).independentTargets());
    }

    @Test
    void distinguishSecuritiesAndRejectCrossCompanyIsinCollisions() {
        var f = new Fixture();
        f.original(entity(A, security("ordinary", "XY0000000011", "listing-one", "venue-a"),
                security("additional", "XY0000000022", "listing-two", "venue-b")), 5);
        f.original(entity(B, security("other", "XY0000000022", "listing-other", "venue-a")), 50);
        f.original(manifest("m", Set.of(A, B), active(A), active(B)), 10);
        var first = direct(new Isin("XY0000000011"));
        var second = direct(new Isin("XY0000000022"));
        var view = f.plan(20, 35, first, second);
        assertEquals(List.of(A), view.independentTargets());
        assertEquals("ordinary", view.decisions().get(0).identity().selectedSecurity().orElseThrow());
        assertEquals("additional", view.decisions().get(1).identity().selectedSecurity().orElseThrow());
        assertEquals(view.decisions().get(0).identity().company(), view.decisions().get(1).identity().company());
        assertEquals(State.AMBIGUOUS, f.plan(20, 70, second).decisions().getFirst().state());
    }

    @Test
    void companyAndGroupRemainDistinctEvenWhenNamesAndRelationshipsOverlap() {
        var f = standard();
        f.original(new Entity(GROUP, EntityKind.COMPANY_GROUP, COVERED, List.of()), 5);
        f.original(alias("group-label", GROUP, AliasKind.OFFICIAL_NAME, "Invented Group", null, 0, 300), 10);
        f.original(alias("company-label", A, AliasKind.OFFICIAL_NAME, "Invented Group", null, 0, 300), 10);
        f.original(relation("parent", SUPPLIER, A, A, RelationKind.PARENT_OF, 0, 300), 10);
        var scope = f.plan(30, 40, direct(A), direct(SUPPLIER), context(SUPPLIER, A), direct(GROUP),
                direct(new AliasText("Invented Group", Optional.empty(), Optional.empty())));
        assertEquals(List.of(A), scope.independentTargets());
        assertNotEquals(scope.decisions().get(0).identity().company(), scope.decisions().get(1).identity().company());
        assertEquals(Treatment.CONTEXT_ONLY, scope.decisions().get(2).treatment());
        assertEquals(RelationKind.PARENT_OF, scope.contextualAssociations().getFirst().relationship().definition().relation());
        assertEquals(State.NOT_MEMBER, scope.decisions().get(3).state());
        assertEquals(State.AMBIGUOUS, scope.decisions().get(4).state());
    }

    @Test
    void effectiveSectorReassignmentUsesQualifiedTaxonomyAndSeparatesBusinessExposure() {
        var f = standard();
        var industrial = new Taxon("industry", Optional.of("equipment"));
        var services = new Taxon("services", Optional.of("operations"));
        var exposure = new Taxon("industry", Optional.of("materials"));
        f.original(new Taxonomy("invented", "v1", Set.of(industrial, services, exposure)), 10);
        f.original(sector("a-old", A, industrial, Classification.PRIMARY, 0, 50), 10);
        f.original(sector("a-new", A, services, Classification.PRIMARY, 50, 300), 45);
        f.original(sector("a-exposure", A, exposure, Classification.BUSINESS_EXPOSURE, 0, 300), 10);
        var old = f.plan(45, 75, direct(A)).decisions().getFirst().sectors();
        var current = f.plan(50, 75, direct(A)).decisions().getFirst().sectors();
        assertEquals(State.QUALIFIED, old.state());
        assertEquals(Set.of(industrial, exposure), old.assignments().stream().map(value -> value.definition().taxon())
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals(Set.of(services, exposure), current.assignments().stream().map(value -> value.definition().taxon())
                .collect(java.util.stream.Collectors.toSet()));
        assertEquals("v1", current.taxonomies().getFirst().definition().version());
        assertEquals(State.INCOMPLETE, f.plan(ConstituentAuthority.INDEX, 49, 50, 75, direct(A)).decisions().getFirst().sectors().state());
    }

    @Test
    void sectorConflictDoesNotCreateUniformExposureOrExpandAssessmentTargets() {
        var f = standard();
        var industrial = new Taxon("industry", Optional.empty());
        var services = new Taxon("services", Optional.empty());
        f.original(new Taxonomy("invented", "v1", Set.of(industrial, services)), 10);
        f.original(sector("a-primary", A, industrial, Classification.PRIMARY, 0, 300), 10);
        f.original(sector("b-primary", B, industrial, Classification.PRIMARY, 0, 300), 10);
        var mentioned = new Mention(new Company(B), MentionRole.POTENTIALLY_AFFECTED_CONSTITUENT, Optional.empty());
        var shared = f.plan(65, 70, direct(A), mentioned);
        assertEquals(List.of(A), shared.independentTargets());
        assertEquals(Treatment.MENTION_ONLY, shared.decisions().getLast().treatment());
        assertEquals(industrial, shared.decisions().getLast().sectors().assignments().getFirst().definition().taxon());
        f.original(sector("b-contradiction", B, services, Classification.PRIMARY, 0, 300), 75);
        var conflict = f.plan(65, 85, direct(A), direct(B));
        assertEquals(State.QUALIFIED, conflict.decisions().getFirst().sectors().state());
        assertEquals(State.CONFLICT, conflict.decisions().getLast().sectors().state());
        assertTrue(conflict.decisions().getLast().sectors().assignments().isEmpty());
    }

    @Test
    void supplierCustomerAndCompetitorStayContextOnlyForTheirExpresslyAffectedMembers() {
        var f = standard();
        f.original(relation("overseas", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 300), 10);
        f.original(relation("customer", CUSTOMER, B, B, RelationKind.CUSTOMER_OF, 0, 300), 10);
        f.original(relation("competition", COMPETITOR, A, A, RelationKind.COMPETITOR_OF, 0, 300), 10);
        var result = f.plan(65, 75, context(SUPPLIER, A), context(CUSTOMER, B), context(COMPETITOR, A),
                context(COMPETITOR, B), direct(SUPPLIER), new Mention(new Company(CUSTOMER), MentionRole.MENTIONED_ENTITY, Optional.empty()));
        assertEquals(List.of(A, B, A), result.contextualAssociations().stream().map(Association::affected).toList());
        assertEquals(List.of(RelationKind.SUPPLIER_TO, RelationKind.CUSTOMER_OF, RelationKind.COMPETITOR_OF),
                result.contextualAssociations().stream().map(value -> value.relationship().definition().relation()).toList());
        assertEquals(State.RELATIONSHIP_UNAVAILABLE, result.decisions().get(3).state());
        assertTrue(result.decisions().get(3).association().isEmpty());
        assertEquals(Treatment.WITHHELD, result.decisions().get(4).treatment());
        assertEquals(Treatment.MENTION_ONLY, result.decisions().get(5).treatment());
        assertTrue(result.monitoringTargets().isEmpty());
        assertTrue(result.independentTargets().isEmpty());
    }

    @Test
    void expiredAmbiguousOrUnaffectedRelationshipsCannotAuthorizeAnAssociation() {
        var f = standard();
        f.original(relation("expired", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 45), 10);
        f.original(relation("conflict-a", CUSTOMER, A, A, RelationKind.CUSTOMER_OF, 0, 300), 10);
        f.original(relation("conflict-b", CUSTOMER, A, A, RelationKind.COMPETITOR_OF, 0, 300), 10);
        f.original(relation("chain", COMPETITOR, SUPPLIER, SUPPLIER, RelationKind.OVERSEAS_PEER_OF, 0, 300), 10);
        var result = f.plan(30, 55, context(SUPPLIER, A), context(CUSTOMER, A), context(COMPETITOR, A), context(COMPETITOR, SUPPLIER));
        assertEquals(State.RELATIONSHIP_UNAVAILABLE, result.decisions().get(0).state());
        assertEquals(State.AMBIGUOUS, result.decisions().get(1).state());
        assertEquals(State.RELATIONSHIP_UNAVAILABLE, result.decisions().get(2).state());
        assertEquals(State.HISTORICALLY_UNAVAILABLE, result.decisions().get(3).state());
        assertTrue(result.contextualAssociations().isEmpty());
    }

    @Test
    void unavailableMembershipOrUnsupportedIndexCannotBeBypassedThroughRelationships() {
        var f = new Fixture();
        f.original(entity(A), 5);
        f.original(entity(SUPPLIER), 5);
        f.original(relation("supp", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 300), 10);
        assertTrue(f.plan(25, 35, context(SUPPLIER, A)).contextualAssociations().isEmpty());
        assertEquals(State.UNKNOWN, f.plan(25, 35, context(SUPPLIER, A)).decisions().getFirst().state());
        var wrong = f.plan("BANKNIFTY", 25, 25, 35, direct(A));
        assertEquals(State.UNSUPPORTED_INDEX, wrong.universe().state());
        assertTrue(wrong.monitoringTargets().isEmpty());
    }

    @Test
    void deniedGrantStopsNewPlansAndDuplicateDeliveryRetainsNativeProof() {
        var f = standard();
        var before = f.plan(25, 40, direct(A));
        f.facts.add(f.facts.getLast());
        var duplicate = f.plan(25, 40, direct(A));
        assertEquals(before, duplicate);
        assertEquals(before.universe().proof().orElseThrow().lineage(), duplicate.universe().proof().orElseThrow().lineage());
        f.denied = Optional.of(Operation.DERIVE);
        var denied = f.plan(25, 40, direct(A));
        assertEquals(State.UNAUTHORIZED, denied.universe().state());
        assertTrue(denied.universe().proof().isEmpty());
        assertTrue(denied.monitoringTargets().isEmpty());
    }

    private static Security security(String id, String isin, String listing, String venue) {
        return new Security(id, Optional.of(isin), COVERED, List.of(new Listing(listing, venue, COVERED)));
    }

    private static Alias alias(String id, CompanyId company, AliasKind kind, String label, String listing, long from, long until) {
        return new Alias(id, company, kind, label, Optional.ofNullable(listing), window(from, until));
    }

    private static SectorAssignment sector(String id, CompanyId company, Taxon taxon, Classification kind, long from, long until) {
        return new SectorAssignment(id, company, "invented", "v1", taxon, kind, window(from, until));
    }

    private static Relationship relation(String id, CompanyId from, CompanyId to, CompanyId affected, RelationKind type, long start, long end) {
        return new Relationship(id, from, to, affected, type, Certainty.VERIFIED, "fixture-evidence-" + id, window(start, end));
    }

    @Test
    void aPublishedDigestCannotAuthorizeDifferentFixtureMembership() {
        var f = new Fixture();
        f.original(entity(A), 5);
        var fact = f.original(manifest("bound", Set.of(A), active(A)), 10);
        var unrelated = manifest("different", Set.of(A), row(A, false, 0, 300));
        f.facts.remove(fact);
        f.facts.add(new Observation(fact.claim(), fact.category(), fact.role(),
                Optional.of(new Observation.PublicationReference(unrelated.reference())), fact.temporal(),
                fact.provenance(), fact.quality(), fact.coverage()));
        var result = f.plan(25, 40, direct(A));
        assertEquals(State.INCOMPATIBLE, result.universe().state());
        assertTrue(result.independentTargets().isEmpty());
        assertTrue(result.universe().proof().isEmpty());
    }

    @Test
    void sectorCorrectionsAndWithdrawalsKeepEarlierClassificationAsOfEvidence() {
        var f = standard();
        var industrial = new Taxon("industry", Optional.empty());
        var services = new Taxon("services", Optional.empty());
        f.original(new Taxonomy("invented", "v1", Set.of(industrial, services)), 10);
        var original = f.original(sector("primary", A, industrial, Classification.PRIMARY, 0, 300), 10);
        var before = f.plan(25, 35, direct(A));
        var corrected = f.edition(sector("primary", A, services, Classification.PRIMARY, 0, 300), Change.CORRECTION, original, 40);
        assertEquals(services, f.plan(25, 50, direct(A)).decisions().getFirst().sectors().assignments().getFirst().definition().taxon());
        f.withdraw(corrected, 60);
        var after = f.plan(25, 75, direct(A));
        assertEquals(State.WITHDRAWN, after.decisions().getFirst().sectors().state());
        assertTrue(after.decisions().getFirst().sectors().assignments().isEmpty());
        assertEquals(List.of(A), after.independentTargets());
        assertEquals(before, f.plan(25, 35, direct(A)));
    }

    @Test
    void reviewP101OverlappingAliasCannotAuthorizeUniqueCompany() {
        var f = bothMembers();
        f.original(entity(A), 10);
        f.original(entity(B), 10);
        f.original(alias("first-name", A, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 10);
        f.overlapping(alias("competing-name", B, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300));
        var result = f.plan(20, 35, direct(new AliasText("SAME", Optional.empty(), Optional.empty())));
        var decision = result.decisions().getFirst();
        assertAll(() -> assertTrue(decision.identity().company().isEmpty(), () -> "alias decision " + decision.state()),
                () -> assertTrue(result.independentTargets().isEmpty(), () -> "assessment targets " + result.independentTargets()),
                () -> assertTrue(result.monitoringTargets().isEmpty(), () -> "monitoring targets " + result.monitoringTargets()));
    }

    @Test
    void reviewP101OverlappingIsinCannotAuthorizeUniqueCompany() {
        var f = bothMembers();
        f.original(entity(A, security("first", "XY0000000011", "listing-a", "venue-a")), 10);
        f.overlapping(entity(B, security("second", "XY0000000011", "listing-b", "venue-b")));
        var result = f.plan(20, 35, direct(new Isin("XY0000000011")));
        var decision = result.decisions().getFirst();
        assertAll(() -> assertTrue(decision.identity().company().isEmpty(), () -> "ISIN decision " + decision.state()),
                () -> assertTrue(result.independentTargets().isEmpty(), () -> "assessment targets " + result.independentTargets()),
                () -> assertTrue(result.monitoringTargets().isEmpty(), () -> "monitoring targets " + result.monitoringTargets()));
    }

    @Test
    void reviewP101OverlappingPrimarySectorWithholdsOnlyClassification() {
        var f = standard();
        var industrial = new Taxon("industry", Optional.empty());
        var services = new Taxon("services", Optional.empty());
        f.original(new Taxonomy("invented", "v1", Set.of(industrial, services)), 10);
        f.original(sector("first-primary", A, industrial, Classification.PRIMARY, 0, 300), 10);
        f.overlapping(sector("competing-primary", A, services, Classification.PRIMARY, 0, 300));
        var result = f.plan(20, 35, direct(A));
        var decision = result.decisions().getFirst();
        assertAll(() -> assertNotEquals(State.QUALIFIED, decision.sectors().state()),
                () -> assertTrue(decision.sectors().assignments().isEmpty()),
                () -> assertEquals(List.of(A), result.independentTargets()),
                () -> assertEquals(List.of(A), result.monitoringTargets()));
    }

    @Test
    void reviewP101OverlappingRelationshipCannotAuthorizeAssociation() {
        var f = standard();
        f.original(relation("first-relation", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 300), 10);
        f.overlapping(relation("competing-relation", SUPPLIER, A, A, RelationKind.CUSTOMER_OF, 0, 300));
        var result = f.plan(20, 35, context(SUPPLIER, A));
        assertAll(() -> assertTrue(result.contextualAssociations().isEmpty(),
                        () -> "relationship decision " + result.decisions().getFirst().state()),
                () -> assertTrue(result.independentTargets().isEmpty()),
                () -> assertTrue(result.monitoringTargets().isEmpty()));
    }

    @Test
    void provenLaterAliasAndIsinPreserveEarlierResolutionThenBecomeAmbiguous() {
        var f = bothMembers();
        var isin = "XY0000000011";
        f.original(entity(A, security("first", isin, "listing-a", "venue-a")), 10);
        f.original(entity(B, security("second", isin, "listing-b", "venue-b")), 40);
        f.original(alias("first-name", A, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 10);
        f.original(alias("competing-name", B, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 40);
        var alias = direct(new AliasText("SAME", Optional.empty(), Optional.empty()));
        var security = direct(new Isin(isin));

        assertEquals(List.of(A), f.plan(20, 35, alias, security).independentTargets());
        assertEquals(List.of(State.QUALIFIED, State.QUALIFIED),
                f.plan(20, 35, alias, security).decisions().stream().map(Decision::state).toList());
        var later = f.plan(20, 45, alias, security);
        assertTrue(later.independentTargets().isEmpty());
        assertEquals(List.of(State.AMBIGUOUS, State.AMBIGUOUS), later.decisions().stream().map(Decision::state).toList());
    }

    @Test
    void provenLaterSectorAndRelationshipPreserveEarlierResultsThenConflict() {
        var f = standard();
        var industrial = new Taxon("industry", Optional.empty());
        var services = new Taxon("services", Optional.empty());
        f.original(new Taxonomy("invented", "v1", Set.of(industrial, services)), 10);
        f.original(sector("first-primary", A, industrial, Classification.PRIMARY, 0, 300), 10);
        f.original(sector("competing-primary", A, services, Classification.PRIMARY, 0, 300), 40);
        f.original(relation("first-relation", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 300), 10);
        f.original(relation("competing-relation", SUPPLIER, A, A, RelationKind.CUSTOMER_OF, 0, 300), 40);

        var earlier = f.plan(20, 35, direct(A), context(SUPPLIER, A));
        assertEquals(State.QUALIFIED, earlier.decisions().getFirst().sectors().state());
        assertEquals(1, earlier.contextualAssociations().size());
        var later = f.plan(20, 45, direct(A), context(SUPPLIER, A));
        assertEquals(State.CONFLICT, later.decisions().getFirst().sectors().state());
        assertEquals(State.AMBIGUOUS, later.decisions().getLast().state());
        assertTrue(later.contextualAssociations().isEmpty());
        assertEquals(List.of(A), later.independentTargets());
    }

    @Test
    void overlappingClockIsRejectedWithoutProofOfLaterAvailability() {
        var f = bothMembers();
        f.original(entity(A), 10);
        f.original(entity(B), 10);
        f.original(alias("first-name", A, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 10);
        f.overlapping(alias("competing-name", B, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300));
        var competing = f.facts.getLast();
        var pointer = new Pointer(competing.claim().revision(), Category.PUBLICATION, Optional.empty());
        var read = f.reader().readAt(pointer, cut(35));
        assertEquals(EventEvidence.Status.TEMPORAL, read.status());
        assertEquals(Optional.of(TemporalEvidence.Reason.FUTURE), read.clockReason());
        assertFalse(read.knownLater());
        var mention = direct(new AliasText("SAME", Optional.empty(), Optional.empty()));
        assertEquals(State.TEMPORALLY_UNCERTAIN, f.plan(20, 35, mention).decisions().getFirst().state());
        // Even after the overlap passes, this fixture role requires an exact consumer witness.
        assertUnresolvedIdentity(f, mention, State.TEMPORALLY_UNCERTAIN);
        assertEquals(State.INCOMPATIBLE, f.plan(20, 45, mention).decisions().getFirst().state());
    }

    @Test
    void missingUnknownContradictoryAndUnorderedTiedCompetitorsCannotProveUniqueness() {
        var f = bothMembers();
        f.original(entity(A), 10);
        f.original(entity(B), 10);
        f.original(alias("first-name", A, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 10);
        var competing = f.original(alias("competing-name", B, AliasKind.OFFICIAL_NAME, "SAME", null, 0, 300), 35);
        var mention = direct(new AliasText("SAME", Optional.empty(), Optional.empty()));
        var pointer = new Pointer(competing.claim().revision(), Category.PUBLICATION, Optional.empty());

        var tied = f.reader().readAt(pointer, cut(35));
        assertEquals(Optional.of(TemporalEvidence.Reason.ORDER_UNPROVEN), tied.clockReason());
        assertFalse(tied.knownLater());
        assertUnresolvedIdentity(f, mention, State.TEMPORALLY_UNCERTAIN);
        f.facts.remove(competing);
        assertUnresolvedIdentity(f, mention, State.MISSING_EVIDENCE);

        var temporal = competing.temporal();
        for (var unsafe : List.of(
                clock(temporal, Field.AVAILABILITY, null),
                clock(temporal, Field.AVAILABILITY, Stamp.unknown("fixture-unknown")),
                clock(temporal, Field.SOURCE_PUBLICATION, stamp(at(50))))) {
            var variant = time(competing, unsafe);
            f.facts.add(variant);
            var read = f.reader().readAt(pointer, cut(35));
            assertFalse(read.knownLater(), () -> "unsafe clock " + read);
            var state = f.plan(20, 35, mention).decisions().getFirst().state();
            assertTrue(Set.of(State.MISSING_EVIDENCE, State.TEMPORALLY_UNCERTAIN, State.INCOMPATIBLE).contains(state),
                    () -> "unsafe state " + state);
            assertUnresolvedIdentity(f, mention, state);
            f.facts.remove(variant);
        }
    }

    private static void assertUnresolvedIdentity(Fixture f, Mention mention, State state) {
        var plan = f.plan(20, 35, mention);
        assertEquals(state, plan.decisions().getFirst().state());
        assertTrue(plan.decisions().getFirst().identity().company().isEmpty());
        assertTrue(plan.independentTargets().isEmpty());
        assertTrue(plan.monitoringTargets().isEmpty());
    }

    private static Fixture bothMembers() {
        var f = new Fixture();
        f.original(manifest("both-members", Set.of(A, B), active(A), active(B)), 10);
        return f;
    }

    @Test
    void upstoxRequestsUseEffectiveNseListingsAndKeepNewsCoverageAndRightsSeparate() {
        var fixture = new Fixture();
        var aIsin = "XY0000000011";
        var bIsin = "XY0000000029";
        var thirdIsin = "XY0000000037";
        fixture.original(entity(A, security("a-shares", aIsin, "a-nse", "NSE")), 5);
        fixture.original(entity(B, security("b-shares", bIsin, "b-nse", "NSE")), 5);
        fixture.original(entity(SUPPLIER, security("supplier-shares", thirdIsin, "supplier-other", "OTHER")), 5);
        fixture.original(manifest("news-roster", Set.of(A, B, SUPPLIER),
                row(A, true, 0, 100), row(A, false, 100, 300),
                row(B, false, 0, 60), row(B, true, 60, 300), row(SUPPLIER, false, 0, 300)), 10);
        fixture.original(relation("overseas", SUPPLIER, A, A, RelationKind.SUPPLIER_TO, 0, 300), 10);
        var a = new ProviderRequest.NewsInstrument(A, aIsin);
        var b = new ProviderRequest.NewsInstrument(B, bIsin);
        var supplier = new ProviderRequest.NewsInstrument(SUPPLIER, thirdIsin);
        var planner = fixture.planner();
        assertTrue(ProviderRequest.constituentNews(planner, cut(59), List.of(b), 1, 10).isEmpty());
        assertTrue(ProviderRequest.constituentNews(planner, cut(60), List.of(b), 1, 10).isPresent());
        assertTrue(ProviderRequest.constituentNews(planner, cut(100), List.of(a), 1, 10).isEmpty());
        assertTrue(ProviderRequest.constituentNews(planner, cut(65), List.of(a, supplier), 1, 10).isEmpty());
        assertTrue(ProviderRequest.constituentNews(planner, cut(65), List.of(new ProviderRequest.NewsInstrument(B, aIsin)), 1, 10).isEmpty());
        var request = ProviderRequest.constituentNews(planner, cut(65), List.of(a), 1, 10).orElseThrow();
        assertEquals("category=instrument_keys&instrument_keys=NSE_EQ%7C" + aIsin + "&page_number=1&page_size=10",
                request.uri().getRawQuery());

        var product = request.product();
        var news = new Dataset(new DatasetId(PROVIDER, "invented-wire-news"), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-wire", AGREEMENT);
        var catalog = new SourceCatalog(List.of(new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true)), List.of(news));
        var clock = java.time.Clock.fixed(at(65), java.time.ZoneOffset.UTC);
        var budget = new ProviderAcquisition.Budget(8, java.time.Duration.ofSeconds(1));
        var policy = new ProviderAcquisition.RoutePolicy(news.id().name(), product.schema(), Set.of(), List.of(budget),
                java.time.Duration.ofMillis(500), null, 8192, 20, 1, java.time.Duration.ofMillis(2), java.time.Duration.ofSeconds(1), true);
        var settings = new ProviderAcquisition.Settings(null, Map.of(Family.UPSTOX, new ProviderAcquisition.ProviderPolicy(
                List.of(budget), 1, 2, java.time.Duration.ofSeconds(1))), Map.of(product, policy));
        var witness = new Entitlement.Evidence("fixture", "v1", "planned-news-only");
        var grants = new ArrayList<Entitlement.Grant>();
        for (var key : List.of("PUBLICATION", "wire-non-display", "news-headline")) {
            var scope = new Entitlement.Scope(news.id(), Route.IN_MEMORY, key, Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE,
                    Entitlement.Destination.IN_MEMORY, key.equals("PUBLICATION") ? Operation.AUTO_ACQUIRE : Operation.DERIVE, AGREEMENT);
            grants.add(new Entitlement.Grant(key, 1, scope, Entitlement.Effect.ALLOW, at(0), at(0), at(190), witness, List.of()));
        }
        var article = """
                {"heading":"Invented headline","summary":"invented-restricted-summary",
                "article_link":"https://example.invalid/invented-news","published_time":%d}
                """.formatted(at(55).toEpochMilli());
        var response = """
                {"status":"success","data":{"NSE_EQ|%s":[%s,%s]},
                "metadata":{"page":{"page_number":1,"page_size":10,"total_records":12,"total_pages":2}}}
                """.formatted(aIsin, article, article);
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog, new Entitlement(clock, Set.of(witness), grants), clock,
                (query, timeout, maximum) -> new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(),
                        response.getBytes(java.nio.charset.StandardCharsets.UTF_8)))) {
            var result = runtime.fetch(new ProviderAcquisition.Plan(news.id(), request, Entitlement.Environment.SYNTHETIC));
            assertEquals(ProviderAcquisition.State.PARTIAL, result.diagnostics().state());
            assertEquals(1, result.items().size());
            var item = assertInstanceOf(ProviderPayloads.News.class, result.items().getFirst());
            assertEquals(at(55), item.published());
            assertEquals(Optional.of("Invented headline"), item.headline());
            assertTrue(item.summary().isEmpty());
            assertFalse(result.toString().contains("Invented headline"));
        }
    }

    @Test
    void reviewOldNewsRequestCannotAcquireAfterConstituentRemoval() {
        var fixture = new Fixture();
        var isin = "XY0000000011";
        fixture.original(entity(A, security("a-shares", isin, "a-nse", "NSE")), 5);
        fixture.original(manifest("news-removal", Set.of(A), row(A, true, 0, 100), row(A, false, 100, 300)), 10);
        var instrument = new ProviderRequest.NewsInstrument(A, isin);
        var planner = fixture.planner();
        var request = ProviderRequest.constituentNews(planner, cut(65), List.of(instrument), 1, 10).orElseThrow();
        assertTrue(ProviderRequest.constituentNews(planner, cut(100), List.of(instrument), 1, 10).isEmpty());

        var product = request.product();
        var data = new Dataset(new DatasetId(PROVIDER, "review-removal-news"), Route.IN_MEMORY, Set.of(Capability.SNAPSHOT),
                Set.of(Category.PUBLICATION), Qualification.QUALIFIED, "invented-wire", AGREEMENT);
        var catalog = new SourceCatalog(List.of(new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true)), List.of(data));
        var clock = java.time.Clock.fixed(at(101), java.time.ZoneOffset.UTC);
        var budget = new ProviderAcquisition.Budget(8, java.time.Duration.ofSeconds(1));
        var policy = new ProviderAcquisition.RoutePolicy(data.id().name(), product.schema(), Set.of(), List.of(budget),
                java.time.Duration.ofMillis(500), null, 4096, 20, 1, java.time.Duration.ofMillis(2), java.time.Duration.ofSeconds(1), true);
        var settings = new ProviderAcquisition.Settings(null, Map.of(Family.UPSTOX, new ProviderAcquisition.ProviderPolicy(
                List.of(budget), 1, 2, java.time.Duration.ofSeconds(1))), Map.of(product, policy));
        var evidence = new Entitlement.Evidence("fixture", "v1", "review-removal-news");
        var grants = new ArrayList<Entitlement.Grant>();
        for (var key : List.of("PUBLICATION", "wire-non-display")) {
            var scope = new Entitlement.Scope(data.id(), Route.IN_MEMORY, key, Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE,
                    Entitlement.Destination.IN_MEMORY, key.equals("PUBLICATION") ? Operation.AUTO_ACQUIRE : Operation.DERIVE, AGREEMENT);
            grants.add(new Entitlement.Grant(key, 1, scope, Entitlement.Effect.ALLOW, at(0), at(0), at(190), evidence, List.of()));
        }
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog, new Entitlement(clock, Set.of(evidence), grants), clock,
                (query, timeout, maximum) -> {
                    calls.incrementAndGet();
                    return new ProviderAcquisition.WireResponse(404, "application/json", Optional.empty(), new byte[0]);
                })) {
            var result = runtime.fetch(new ProviderAcquisition.Plan(data.id(), request, Entitlement.Environment.SYNTHETIC));
            assertAll(
                    () -> assertEquals(0, calls.get()),
                    () -> assertEquals(ProviderAcquisition.State.UNAUTHORIZED, result.diagnostics().state()));
        }
    }

    @Test
    void operationalCohortPagingCoversFiftyEffectiveMembersWithDeterministicBoundedBatches() {
        var fixture = new Fixture();
        var candidates = new ArrayList<ProviderRequest.NewsInstrument>();
        var roster = new java.util.HashSet<CompanyId>();
        var membership = new ArrayList<MembershipRow>();
        for (int i = 0; i < 52; i++) {
            var company = new CompanyId("invented-cohort-" + i);
            var isin = "XY%010d".formatted(i);
            fixture.original(entity(company, security("security-" + i, isin, "listing-" + i, "NSE")), 5);
            candidates.add(new ProviderRequest.NewsInstrument(company, isin));
            roster.add(company);
            membership.add(i < 50 ? active(company) : row(company, false, 0, 300));
        }
        fixture.original(manifest("complete-invented-operational-cohort", roster, membership.toArray(MembershipRow[]::new)), 12);
        var planner = fixture.planner();
        var page = com.zerored.gmie.acquisition.NewsCohortPlan.page(planner, cut(65), candidates, 20, 2, 10, 3);
        var reverse = new ArrayList<>(candidates);
        java.util.Collections.reverse(reverse);
        var repeated = com.zerored.gmie.acquisition.NewsCohortPlan.page(planner, cut(65), reverse, 20, 2, 10, 3);
        var uris = page.requests().stream().map(ProviderRequest::uri).toList();
        assertEquals(uris, repeated.requests().stream().map(ProviderRequest::uri).toList());
        assertEquals(List.of(candidates.get(50), candidates.get(51)), page.withheld());
        assertEquals(List.of(20L, 20L, 10L), uris.stream().map(uri -> uri.getQuery().split(",").length * 1L).toList());
        assertTrue(uris.stream().allMatch(uri -> uri.getQuery().endsWith("page_number=2&page_size=10")));
        assertThrows(IllegalArgumentException.class,
                () -> com.zerored.gmie.acquisition.NewsCohortPlan.page(planner, cut(65), candidates, 20, 4, 10, 3));
    }

    private static Fixture standard() {
        var f = new Fixture();
        for (var company : List.of(A, B, C, SUPPLIER, CUSTOMER, COMPETITOR)) f.original(entity(company), 5);
        f.original(manifest("first", Set.of(A, B, C),
                row(A, true, 0, 100), row(A, false, 100, 300),
                row(B, false, 0, 60), row(B, true, 60, 300), row(C, false, 0, 300)), 10);
        return f;
    }

    private static Entity entity(CompanyId company, Security... securities) {
        return new Entity(company, EntityKind.LEGAL_COMPANY, COVERED, List.of(securities));
    }

    private static Membership manifest(String version, Set<CompanyId> cohort, MembershipRow... rows) {
        return new Membership(version, COVERED, Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, cohort, List.of(rows));
    }

    private static MembershipRow active(CompanyId company) { return row(company, true, 0, 300); }

    private static MembershipRow row(CompanyId company, boolean member, long from, long until) {
        return new MembershipRow(company, Optional.empty(), member, window(from, until));
    }

    private static Mention direct(CompanyId company) { return direct(new Company(company)); }

    private static Mention direct(Selector selector) {
        return new Mention(selector, MentionRole.DIRECT_SUBJECT, Optional.empty());
    }

    private static Mention context(CompanyId actor, CompanyId target) {
        return new Mention(new Company(actor), MentionRole.CONTEXTUAL_ACTOR, Optional.of(target));
    }

    private static Window window(long from, long until) { return new Window(at(from), at(until)); }

    private static Instant at(long seconds) { return START.plusSeconds(seconds); }

    private static final class Fixture {
        final List<Observation> facts = new ArrayList<>();
        final Map<String, List<Edition>> streams = new LinkedHashMap<>();
        final Map<String, Definition> definitions = new LinkedHashMap<>();
        Optional<Operation> denied = Optional.empty();

        Observation original(Definition definition, long known) {
            return edition(definition, Change.ORIGINAL, null, known);
        }

        void overlapping(Definition definition) {
            var original = original(definition, 30);
            var temporal = clock(original.temporal(), Field.AVAILABILITY,
                    com.zerored.gmie.temporal.TemporalEvidence.Stamp.bounded(at(30), at(40),
                            com.zerored.gmie.temporal.TemporalEvidence.Origin.SYNTHETIC, "fixture-availability"));
            temporal = clock(temporal, Field.QUALIFICATION,
                    com.zerored.gmie.temporal.TemporalEvidence.Stamp.bounded(at(30), at(40),
                            com.zerored.gmie.temporal.TemporalEvidence.Origin.SYNTHETIC, "fixture-qualification"));
            temporal = clock(temporal, Field.CONSUMER_DURABLE,
                    com.zerored.gmie.temporal.TemporalEvidence.Stamp.bounded(at(31), at(41),
                            com.zerored.gmie.temporal.TemporalEvidence.Origin.SYNTHETIC, "fixture-consumer"));
            facts.remove(original);
            facts.add(time(original, temporal));
        }

        Observation edition(Definition definition, Change change, Observation predecessor, long known) {
            var sourceSubject = sourceSubject(definition.kind(), definition.subject());
            definitions.putIfAbsent(sourceSubject, definition);
            return add(sourceSubject, Optional.of(definition), change, predecessor, known);
        }

        void withdraw(Observation prior, long known) {
            add(prior.claim().revision().sourceObservation(), Optional.empty(), Change.WITHDRAWAL, prior, known);
        }

        private Observation add(String subject, Optional<Definition> definition, Change change, Observation predecessor, long known) {
            var registered = streams.computeIfAbsent(subject, ignored -> new ArrayList<>());
            var revision = ref(SOURCE.id(), subject, "edition-" + registered.size());
            var clock = clock(clocks(at(known)), Field.CONSUMER_DURABLE, stamp(at(known + 1)));
            if (predecessor != null) clock = clock(clock, Field.SOURCE_REVISION, stamp(at(known - 4)));
            var fact = new Observation(new Observation.Claim(revision, change,
                    Optional.ofNullable(predecessor).map(value -> value.claim().revision()), "invented"),
                    Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    definition.map(record -> new Observation.PublicationReference(record.reference())),
                    clock, Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-publication"),
                            SOURCE.definitionVersion(), "fixture-authority", Optional.empty())), new Observation.Quality(Set.of()),
                    Observation.Coverage.OBSERVED);
            facts.add(fact);
            registered.add(new Edition(new Pointer(revision, Category.PUBLICATION, Optional.empty()), definition));
            return fact;
        }

        Registry registry() {
            return new Registry("fixture-v1", SOURCE.id(), streams.entrySet().stream().map(entry -> {
                var definition = definitions.get(entry.getKey());
                return new Stream(definition.kind(), definition.subject(), entry.getValue());
            }).toList());
        }

        EventEvidence.Memory reader() {
            var grants = List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE).stream()
                    .filter(operation -> denied.filter(operation::equals).isEmpty())
                    .map(operation -> grant(scope(SOURCE.id(), Category.PUBLICATION, operation))).toList();
            return new EventEvidence.Memory(SOURCE, Category.PUBLICATION,
                    new Entitlement(CLOCK, Set.of(TRUSTED), grants), policies(), facts);
        }

        ConstituentPlanner planner() {
            return new ConstituentPlanner(SETTINGS, registry(), Optional.of(reader()));
        }

        Result plan(long occurrence, long decision, Mention... mentions) {
            return plan(ConstituentAuthority.INDEX, occurrence, occurrence, decision, mentions);
        }

        Result plan(String index, long from, long through, long decision, Mention... mentions) {
            return planner().plan(new Request(index, cut(decision), new EventSpan(at(from), at(through)), List.of(mentions)));
        }
    }
}

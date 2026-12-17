package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.event.EventModel.*;
import static com.zerored.gmie.event.EventTaxonomy.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.OfflineEconomicRelease;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Invented claims, policy and source values. */
class EventEngineTest {
    private static final LocalDate PERIOD = LocalDate.of(2024, 12, 1);
    static final GmieProperties SETTINGS = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 5),
            Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);

    @Test
    void mpcScheduleAndActualRequireEvidenceAndSeparateActionFromGuidance() {
        var f = new Fixture();
        var key = key(Kind.SCHEDULED_MPC, "meeting");
        var schedule = fact(data("calendar"), "calendar", Category.SCHEDULE, Role.SCHEDULED_EVENT,
                new Observation.ScheduleReference("meeting"), 10);
        schedule = time(schedule, clock(schedule.temporal(), TemporalEvidence.Field.SCHEDULED, stamp(START.plusSeconds(100))));
        var a = f.add(schedule, def(key, Field.CALENDAR, "meeting", Stage.SCHEDULED, Scope.INDIA_WIDE), true, true);
        var mpc = data("rbi", RbiMpcOfflineMapper.SCHEMA);
        var rate = new RbiMpcOfflineMapper(mpc).map(new RbiMpcOfflineMapper.ExtractedDecision(
                publication(mpc, "mpc-doc", 115), edition(), RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION,
                "meeting", RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO, PERIOD, Optional.empty(),
                new OfflineEconomicRelease.DecimalField("6.25", Unit.PERCENT), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty())).observations().getFirst();
        var b = f.add(rate, numeric(key, Field.REPO, "action", Stage.ANNOUNCED, Scope.INDIA_WIDE, rate, null), true, true);
        var c = f.add(pub("guidance", 116), def(key, Field.GUIDANCE, "path", Stage.ANNOUNCED, Scope.INDIA_WIDE), true, true);
        var earlier = f.at(110, null, a, b, c).events().getFirst();
        assertTrue(earlier.lifecycle().scheduleKnown());
        assertFalse(earlier.lifecycle().actualKnown());
        var result = f.at(125, 110L, a, b, c);
        assertEquals(1, result.events().size());
        var later = result.events().getFirst();
        assertEquals(earlier.id(), later.id());
        assertEquals(Optional.of(earlier.revision()), later.comparedRevision());
        assertTrue(later.lifecycle().actualKnown());
        assertEquals(3, later.components().size());
        assertEquals(Expectation.UNAVAILABLE, later.expectation());
        assertEquals(EmpiricalAssessment.UNAVAILABLE, later.impact());
        assertTrue(later.relevance().novelty().contains(Novelty.ADDITIONAL_COMPONENT));
        var contributor = later.components().stream().filter(component -> component.field() == Field.REPO)
                .findFirst().orElseThrow().preferred().orElseThrow();
        assertTrue(contributor.document().isPresent());
        assertEquals(Set.of(Operation.RESEARCH, Operation.DERIVE, Operation.FINGERPRINT), contributor.permissionEvidence().stream()
                .map(EventEvidence.GrantWitness::operation).collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void cpiRevisionPreservesPriorCutAndSeparatesBaseAndReferencePeriod() {
        var f = new Fixture();
        var source = data("cpi", MospiCpiOfflineMapper.SCHEMA);
        var key = new Coordinates("mospi", "IN", "cpi", Kind.CPI_RELEASE, "dec-release", "headline", Optional.of(PERIOD));
        var initial = cpi(source, PERIOD, 2012, edition(), "5.1", 20);
        var corrected = cpi(source, PERIOD, 2012,
                new OfflineEconomicRelease.Edition("second", Observation.Change.CORRECTION, Optional.of("first")), "4.9", 50);
        var rebased = cpi(source, PERIOD, 2024, edition(), "6.0", 25);
        var otherPeriod = cpi(source, PERIOD.minusMonths(1), 2012, edition(), "4.6", 25);
        var a = f.add(initial, numeric(key, Field.INFLATION, "yoy", Stage.PROVISIONAL, Scope.INDIA_WIDE, initial, 2012), true, true);
        var b = f.add(corrected, numeric(key, Field.INFLATION, "yoy", Stage.CONFIRMED, Scope.INDIA_WIDE, corrected, 2012), false, true);
        var c = f.add(rebased, numeric(key, Field.INFLATION, "yoy", Stage.PROVISIONAL, Scope.INDIA_WIDE, rebased, 2024), true, true);
        var d = f.add(otherPeriod, numeric(key, Field.INFLATION, "yoy", Stage.PROVISIONAL, Scope.INDIA_WIDE, otherPeriod, 2012), true, true);
        var before = f.at(40, null, a, b, c, d);
        assertEquals(2, before.events().getFirst().components().size());
        assertTrue(has(before, Relation.INCOMPARABLE));
        assertFalse(has(before, Relation.CONTRADICTS));
        assertTrue(before.withheld().contains(new EvidenceGap(d, EventEvidence.Status.INCOMPATIBLE)));
        var after = f.at(60, 40L, a, b, c);
        assertTrue(after.events().getFirst().lifecycle().nativePredecessors().contains(a.revision()));
        assertTrue(after.events().getFirst().relevance().novelty().contains(Novelty.CORRECTION));
        assertTrue(has(after, Relation.AUTHORITATIVE_CORRECTION));
        assertEquals(1, after.events().size());
        assertEquals(before.events().getFirst().id(), after.events().getFirst().id());
        assertTrue(after.withheld().contains(new EvidenceGap(a, EventEvidence.Status.SUPERSEDED)));
    }

    @Test
    void fiscalStagesScopeAndDelayedAggregateReportsRemainDistinct() {
        var f = new Fixture();
        var budget = key(Kind.UNION_BUDGET, "budget");
        var notice = pub("notice", 40);
        var effect = new Window(START.plusSeconds(400), START.plusSeconds(800));
        notice = time(notice, new TemporalEvidence(notice.temporal().clocks(), Optional.empty(), Optional.of(effect)));
        var a = f.add(pub("draft", 20), def(budget, Field.TAX, "tax", Stage.PROPOSAL, Scope.INDIA_WIDE), true, true);
        var b = f.add(notice, def(budget, Field.TAX, "tax", Stage.NOTIFIED, Scope.INDIA_WIDE), true, true);
        var explicit = f.add(pub("rule", 20), def(key(Kind.REGULATORY_RULE, "rule"), Field.POSITION_LIMIT, "limit",
                Stage.NOTIFIED, Scope.NIFTY_EXPLICIT), true, true);
        var uncertain = f.add(pub("scope-unknown", 20), def(key(Kind.REGULATORY_RULE, "scope-unknown"), Field.MARGIN, "margin",
                Stage.ANNOUNCED, Scope.UNRESOLVED), true, false);
        var report = fact(data("flows"), "aggregate", Category.DELAYED_REPORT, Role.DELAYED_INSTITUTIONAL,
                new Observation.ReportValue("aggregate-index", PERIOD, BigDecimal.TEN, Unit.INR_CRORE), 60);
        var institutional = f.add(report, numeric(key(Kind.INSTITUTIONAL_REPORT, "flows"), Field.DERIVATIVE_POSITION,
                "positions", Stage.PROVISIONAL, Scope.NIFTY_EXPLICIT, report, null), true, true);
        var before = f.at(50, null, a, b, explicit, uncertain, institutional);
        assertTrue(before.withheld().contains(new EvidenceGap(institutional, EventEvidence.Status.TEMPORAL)));
        var government = event(before, "budget");
        assertEquals(Set.of(Stage.PROPOSAL, Stage.NOTIFIED), government.lifecycle().stages());
        assertEquals(Set.of(effect), government.lifecycle().legalEffect());
        assertFalse(effect.contains(START.plusSeconds(50)));
        assertEquals(Disposition.CONFIRMED_SCOPE, event(before, "rule").relevance().disposition());
        assertEquals(Disposition.INSUFFICIENT, event(before, "scope-unknown").relevance().disposition());
        assertEquals(Disposition.INSUFFICIENT, event(f.at(80, null, institutional), "flows").relevance().disposition());
    }

    @Test
    void corporateExposureRequiresEligibleEvidenceAtOccurrence() {
        var f = new Fixture();
        var key = key(Kind.CORPORATE_DISCLOSURE, "earnings");
        var actual = f.add(pub("earnings", 20), def(key, Field.EARNINGS, "results", Stage.ANNOUNCED, Scope.NIFTY_EXPLICIT), true, true);
        assertEquals(Disposition.EXPOSURE_UNRESOLVED, f.at(40, null, actual).events().getFirst().relevance().disposition());
        var future = exposure(f, key, "future-weights", 30);
        assertEquals(Disposition.EXPOSURE_UNRESOLVED, f.at(40, null, actual).events().getFirst().relevance().disposition());
        var historical = exposure(f, key, "historical-weights", 0);
        var relevance = f.at(40, null, actual).events().getFirst().relevance();
        assertEquals(Disposition.CONFIRMED_SCOPE, relevance.disposition());
        assertEquals(List.of(historical.revision()), relevance.exposureEvidence());
        assertFalse(relevance.exposureEvidence().contains(future.revision()));
    }

    @Test
    void repeatedReportsAddSupportAndNewClausesRemainSubstantive() {
        var f = new Fixture();
        var key = key(Kind.SCHEDULED_MPC, "meeting-claim");
        var definition = def(key, Field.GUIDANCE, "path", Stage.ANNOUNCED, Scope.INDIA_WIDE);
        var a = f.add(pub("first", 10), definition, true, true);
        var b = f.add(pub("translated", 20), definition, true, false);
        var c = f.add(pub("more", 25), def(key, Field.GUIDANCE, "liquidity-clause", Stage.ANNOUNCED, Scope.INDIA_WIDE), true, false);
        var independent = f.add(pub("independently-confirmed", 21), definition, true, false);
        f.links.add(new Link(a.revision(), b.revision(), Relation.TRANSLATION, "translation", stamp(START.plusSeconds(22))));
        f.links.add(new Link(b.revision(), a.revision(), Relation.REPRINT, "same-text", stamp(START.plusSeconds(22))));
        f.links.add(new Link(a.revision(), b.revision(), Relation.CORROBORATES, "copy-is-not-independent", stamp(START.plusSeconds(22))));
        f.links.add(new Link(a.revision(), independent.revision(), Relation.CORROBORATES, "independent-source", stamp(START.plusSeconds(22))));
        var supported = f.at(24, 15L, a, a, b, independent);
        assertEquals(Set.of(Novelty.SUPPORT_ADDED, Novelty.REPEATED), supported.events().getFirst().relevance().novelty());
        assertEquals(1, supported.relationships().stream().filter(edge -> edge.relation() == Relation.CORROBORATES).count());
        for (var relation : List.of(Relation.EXACT_REDELIVERY, Relation.CORROBORATES, Relation.TRANSLATION, Relation.REPRINT)) {
            assertTrue(has(supported, relation), relation.name());
        }
        var later = f.at(30, 24L, a, b, c, independent);
        assertEquals(2, later.events().getFirst().components().size());
        assertTrue(has(later, Relation.ADDITIONAL_COMPONENT));
        assertEquals(Set.of(Novelty.ADDITIONAL_COMPONENT), later.events().getFirst().relevance().novelty());
        assertEquals(later, f.at(30, 24L, c, b, independent, a));
    }

    @Test
    void disagreementRequiresScopedAuthorityAndTentativeLinksNeverMerge() {
        var f = new Fixture();
        var key = key(Kind.FISCAL_MEASURE, "same");
        var definition = def(key, Field.TAX, "tax", Stage.NOTIFIED, Scope.INDIA_WIDE);
        var different = new Definition(key, Field.TAX, "tax", Stage.NOTIFIED, Optional.empty(), Optional.of("disagrees"),
                Scope.INDIA_WIDE, Optional.empty(), List.of());
        var original = pub("authority", 10);
        var a = f.add(original, definition, true, false);
        var b = f.add(pub("commentary", 40), different, true, false);
        var conflicted = f.at(50, null, a, b);
        assertTrue(has(conflicted, Relation.CONTRADICTS));
        assertEquals(Disposition.CONFLICTED, conflicted.events().getFirst().relevance().disposition());
        f.authorities.add(authority(original, definition));
        var selected = f.at(50, null, a, b).events().getFirst().components().getFirst();
        assertEquals(ComponentState.AUTHORITY_WITH_DISSENT, selected.state());
        assertEquals(a.revision(), selected.preferred().orElseThrow().revision());
        var ambiguous = f.add(pub("ambiguous", 10), definition, false, false);
        var independent = f.add(pub("independent", 10), def(key(Kind.FISCAL_MEASURE, "other"), Field.TAX, "tax",
                Stage.NOTIFIED, Scope.INDIA_WIDE), true, false);
        f.links.add(new Link(a.revision(), independent.revision(), Relation.COMMON_DRIVER_HYPOTHESIS, "possible-driver", stamp(START)));
        f.links.add(new Link(a.revision(), independent.revision(), Relation.SAME_EPISODE, "same-episode", stamp(START)));
        f.links.add(new Link(a.revision(), independent.revision(), Relation.RELATED_DISTINCT, "different", stamp(START)));
        var linked = f.at(50, null, a, ambiguous, independent);
        assertEquals(3, linked.events().size());
        for (var relation : List.of(Relation.POSSIBLE_DUPLICATE, Relation.COMMON_DRIVER_HYPOTHESIS, Relation.SAME_EPISODE, Relation.RELATED_DISTINCT)) {
            assertTrue(has(linked, relation), relation.name());
        }
    }

    @Test
    void incompatibleAuthoritativeScopeRemainsConflictedEvenWhenClaimContentsAgree() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "contradictory-scope");
        var a = f.add(pub("nifty-mandate", 10), def(key, Field.MARGIN, "margin", Stage.NOTIFIED,
                Scope.NIFTY_EXPLICIT), true, true);
        var b = f.add(pub("outside-claim", 15), def(key, Field.MARGIN, "margin", Stage.NOTIFIED,
                Scope.OUTSIDE), true, true);
        var view = f.at(30, null, a, b).events().getFirst();
        assertEquals(ComponentState.AGREED, view.components().getFirst().state());
        assertEquals(Set.of(Scope.NIFTY_EXPLICIT, Scope.OUTSIDE), view.relevance().declaredScopes());
        assertEquals(Disposition.CONFLICTED, view.relevance().disposition());
    }

    @Test
    void futureIdentityProofCannotRetrospectivelyCoalesceIndependentReports() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "review-after-cut");
        var definition = def(key, Field.CIRCULAR, "rule", Stage.NOTIFIED, Scope.UNRESOLVED);
        var a = f.add(pub("early-document", 10), definition, true, true);
        var b = f.add(pub("different-report", 12), definition, false, false);
        f.identities.put(b.revision(), new IdentityProof(key, "reviewed-release-match", stamp(START.plusSeconds(25))));
        var early = f.at(20, null, a, b);
        assertEquals(2, early.events().size());
        assertTrue(has(early, Relation.POSSIBLE_DUPLICATE));
        assertEquals(2, f.at(25, null, a, b).events().size());
        var late = f.at(30, 20L, a, b);
        assertEquals(1, late.events().size());
        assertEquals(Set.of(Novelty.UNCHANGED), late.events().getFirst().relevance().novelty());
    }

    @Test
    void nativeMarketContextAndOvernightCarryKeepTheSameEditionAndNovelty() {
        var f = new Fixture();
        var raw = global();
        var key = key(Kind.GLOBAL_OBSERVATION, "market-tick");
        var live = f.add(raw, numeric(key, Field.EQUITY, "price", Stage.ANNOUNCED, Scope.GLOBAL, raw, null), false, true);
        var overnight = new Pointer(live.revision(), Category.MARKET, Optional.of(Role.OVERNIGHT));
        var history = new Pointer(live.revision(), Category.MARKET, Optional.of(Role.HISTORICAL_RESEARCH));
        var first = f.at(25, null, live, history);
        assertTrue(has(first, Relation.SAME_NATIVE_CONTEXT));
        assertEquals(1, first.events().size());
        var later = f.at(85, 25L, live, overnight, history);
        assertEquals(1, later.events().size());
        assertEquals(first.events().getFirst().id(), later.events().getFirst().id());
        assertEquals(first.events().getFirst().revision(), later.events().getFirst().revision());
        assertEquals(Set.of(Novelty.UNCHANGED), later.events().getFirst().relevance().novelty());
        assertTrue(later.withheld().contains(new EvidenceGap(live, EventEvidence.Status.TEMPORAL)));
    }

    @Test
    void lateDateOnlyStaleOrphanAndUnauthorizedClaimsStayWithheld() {
        var f = new Fixture();
        var definition = def(key(Kind.REGULATORY_RULE, "pending"), Field.CIRCULAR, "rule", Stage.ANNOUNCED, Scope.UNRESOLVED);
        var dateOnly = pub("date-only", 30);
        dateOnly = time(dateOnly, clock(dateOnly.temporal(), TemporalEvidence.Field.SOURCE_PUBLICATION,
                TemporalEvidence.Stamp.date(PERIOD, Optional.of(ZoneOffset.UTC), TemporalEvidence.Origin.SYNTHETIC, "displayed")));
        var denied = pub("denied", 20);
        f.denied.add(denied.claim().revision().scope().dataset());
        var predecessor = pub("orphan", 12);
        var orphan = revised(predecessor, "second", Observation.Change.CORRECTION, predecessor.claim().revision(), START.plusSeconds(30));
        var market = global();
        f.marketAge = Duration.ofSeconds(5);
        var a = f.add(pub("late", 95), definition, true, true);
        var b = f.add(dateOnly, definition, true, true);
        var c = f.add(denied, definition, true, true);
        var d = f.add(orphan, definition, true, true);
        var e = f.add(market, numeric(key(Kind.GLOBAL_OBSERVATION, "price"), Field.EQUITY, "price",
                Stage.ANNOUNCED, Scope.GLOBAL, market, null), false, true);
        var result = f.at(60, null, a, b, c, d, e);
        assertTrue(result.events().isEmpty());
        assertEquals(Set.of(new EvidenceGap(a, EventEvidence.Status.TEMPORAL), new EvidenceGap(b, EventEvidence.Status.TEMPORAL),
                new EvidenceGap(c, EventEvidence.Status.UNAUTHORIZED), new EvidenceGap(d, EventEvidence.Status.UNRESOLVED),
                new EvidenceGap(e, EventEvidence.Status.STALE)), Set.copyOf(result.withheld()));
        assertEquals(EmpiricalAssessment.UNAVAILABLE, f.at(101, null, a).events().getFirst().impact());
        assertThrows(IllegalArgumentException.class, () -> f.engine().evaluate(new Request(cut(120), Optional.empty(), new Forecast(3), List.of(a))));
    }

    @Test
    void authoritativeWithdrawalUsesOriginalNativeLineageAndChangesOnlyLaterCut() {
        var f = new Fixture();
        var definition = def(key(Kind.MARKET_OPERATION, "closure"), Field.CLOSURE, "closure", Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var original = pub("market-closure", 12);
        var tombstone = revised(original, "withdrawn", Observation.Change.WITHDRAWAL, original.claim().revision(), START.plusSeconds(24));
        var a = f.add(original, definition, true, true);
        var b = f.add(tombstone, definition, true, true);
        assertTrue(f.at(20, null, a, b).events().getFirst().lifecycle().actualKnown());
        var after = f.at(32, 20L, a, b).events().getFirst();
        assertEquals(EvidenceState.WITHDRAWN, after.lifecycle().evidence());
        assertFalse(after.lifecycle().actualKnown());
        assertEquals(List.of(a.revision()), after.lifecycle().nativePredecessors());
    }

    @Test
    void reviewP101SecondCorrectionPreservesRootCanonicalProof() {
        var f = new Fixture();
        var definition = def(key(Kind.MARKET_OPERATION, "revision-root"), Field.CLOSURE, "closure",
                Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var root = pub("revision-root", 12);
        var second = revised(root, "second", Observation.Change.CORRECTION, root.claim().revision(), START.plusSeconds(24));
        var third = revised(second, "third", Observation.Change.CORRECTION, second.claim().revision(), START.plusSeconds(36));
        var a = f.add(root, definition, true, true);
        var b = f.add(second, definition, false, true);
        var c = f.add(third, definition, false, true);
        var firstView = f.at(20, null, a, b, c).events().getFirst();
        var secondView = f.at(28, 20L, a, b, c).events().getFirst();
        var thirdView = f.at(40, 28L, a, b, c).events().getFirst();
        assertEquals(firstView.id(), secondView.id());
        assertAll(() -> assertEquals(secondView.id(), thirdView.id()),
                () -> assertEquals(Optional.of(secondView.revision()), thirdView.comparedRevision()));
    }

    @Test
    void reviewP102LateIdentityProofPreservesComparisonWithoutCreatingAnEvent() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "identity-late");
        var fact = pub("identity-late", 12);
        var a = f.add(fact, def(key, Field.CIRCULAR, "rule", Stage.NOTIFIED, Scope.UNRESOLVED), false, true);
        f.identities.put(a.revision(), new IdentityProof(key, "later-adjudication", stamp(START.plusSeconds(24))));
        var earlier = f.at(20, null, a).events().getFirst();
        var later = f.at(32, 20L, a).events().getFirst();
        assertNotEquals(earlier.id(), later.id());
        assertAll(() -> assertFalse(later.relevance().novelty().contains(Novelty.FIRST_IN_VIEW),
                        () -> later.relevance().novelty().toString()),
                () -> assertEquals(Optional.of(earlier.revision()), later.comparedRevision()));
    }

    @Test
    void reviewP103PersistentWithdrawalIsUnchanged() {
        var f = new Fixture();
        var definition = def(key(Kind.MARKET_OPERATION, "persistent-withdrawal"), Field.CLOSURE, "closure",
                Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var root = pub("persistent-withdrawal", 12);
        var withdrawal = revised(root, "withdrawn", Observation.Change.WITHDRAWAL, root.claim().revision(), START.plusSeconds(24));
        var a = f.add(root, definition, true, true);
        var b = f.add(withdrawal, definition, false, true);
        var initial = f.at(30, 20L, a, b).events().getFirst();
        var repeated = f.at(40, 30L, a, b).events().getFirst();
        assertEquals(Set.of(Novelty.WITHDRAWAL), initial.relevance().novelty());
        assertEquals(initial.revision(), repeated.revision());
        assertEquals(EvidenceState.WITHDRAWN, repeated.lifecycle().evidence());
        assertEquals(Set.of(Novelty.UNCHANGED), repeated.relevance().novelty());
    }

    @Test
    void multipleCorrectionsAndWithdrawalKeepVerifiedRootAndNewInformationOnlyOnce() {
        var f = new Fixture();
        var definition = def(key(Kind.MARKET_OPERATION, "multi-correction"), Field.CLOSURE, "closure", Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var first = pub("multi-correction", 12);
        var second = revised(first, "second", Observation.Change.CORRECTION, first.claim().revision(), START.plusSeconds(24));
        var third = revised(second, "third", Observation.Change.CORRECTION, second.claim().revision(), START.plusSeconds(36));
        var fourth = revised(third, "fourth", Observation.Change.CORRECTION, third.claim().revision(), START.plusSeconds(48));
        var fifth = revised(fourth, "fifth", Observation.Change.WITHDRAWAL, fourth.claim().revision(), START.plusSeconds(60));
        var a = f.add(first, definition, true, true);
        var b = f.add(second, clause(definition, "amended-two"), false, true);
        var c = f.add(third, clause(definition, "amended-three"), false, true);
        var d = f.add(fourth, clause(definition, "amended-four"), false, true);
        var e = f.add(fifth, definition, false, true);
        var cuts = List.of(20L, 30L, 42L, 54L, 66L);
        var events = cuts.stream().map(at -> f.at(at, null, e, d, c, b, a).events().getFirst()).toList();
        assertEquals(1, events.stream().map(Event::id).distinct().count());
        assertEquals(5, events.stream().map(Event::revision).distinct().count());
        assertEquals(5, events.getLast().components().getFirst().claims().getFirst().verifiedLineage().size());
        assertEquals(List.of(a.revision(), b.revision(), c.revision(), d.revision(), e.revision()),
                events.getLast().components().getFirst().claims().getFirst().verifiedLineage().stream()
                        .map(com.zerored.gmie.evidence.Eligibility.Edition::reference).toList());
        assertEquals(Set.of(Novelty.CORRECTION), f.at(54, 42L, e, d, c, b, a).events().getFirst().relevance().novelty());
        assertEquals(Set.of(Novelty.UNCHANGED), f.at(56, 54L, e, d, c, b, a).events().getFirst().relevance().novelty());
        assertEquals(Set.of(Novelty.WITHDRAWAL), f.at(66, 54L, e, d, c, b, a).events().getFirst().relevance().novelty());
    }

    @Test
    void ancestryWithMissingLateOrCyclicIntermediateFailsClosed() {
        var def = def(key(Kind.MARKET_OPERATION, "incomplete"), Field.CLOSURE, "closure", Stage.NOTIFIED, Scope.UNRESOLVED);
        var root = pub("incomplete", 12);
        var lateMiddle = revised(root, "middle", Observation.Change.CORRECTION, root.claim().revision(), START.plusSeconds(45));
        var leaf = revised(lateMiddle, "leaf", Observation.Change.CORRECTION, lateMiddle.claim().revision(), START.plusSeconds(32));
        var f = new Fixture();
        var a = f.add(root, def, true, true);
        var c = f.add(leaf, def, false, true);
        assertTrue(f.at(55, null, a, c).events().isEmpty());
        assertTrue(f.at(55, null, c).withheld().contains(new EvidenceGap(c, EventEvidence.Status.UNRESOLVED)));
        var b = f.add(lateMiddle, def, false, true);
        assertTrue(f.at(38, null, a, b, c).withheld().contains(new EvidenceGap(c, EventEvidence.Status.UNRESOLVED)));
        assertEquals(c.revision(), f.at(56, null, c).events().getFirst().components().getFirst().preferred().orElseThrow().revision());

        var cycle = new Fixture();
        var left = revised(root, "left", Observation.Change.CORRECTION,
                ref(root.claim().revision().scope().dataset(), root.claim().revision().sourceObservation(), "right"), START.plusSeconds(30));
        var right = revised(root, "right", Observation.Change.CORRECTION, left.claim().revision(), START.plusSeconds(40));
        var p = cycle.add(left, def, true, true);
        var q = cycle.add(right, def, false, true);
        assertTrue(cycle.at(55, null, p, q).events().isEmpty());
    }

    @Test
    void conflictingProofsAndIncompatibleIntermediateDefinitionsWithholdNativeEvent() {
        var f = new Fixture();
        var one = def(key(Kind.MARKET_OPERATION, "release-one"), Field.CLOSURE, "closure", Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var two = def(key(Kind.MARKET_OPERATION, "release-two"), Field.CLOSURE, "closure", Stage.NOTIFIED, Scope.NIFTY_EXPLICIT);
        var root = pub("disputed-binding", 12);
        var middle = revised(root, "middle", Observation.Change.CORRECTION, root.claim().revision(), START.plusSeconds(24));
        var leaf = revised(middle, "leaf", Observation.Change.CORRECTION, middle.claim().revision(), START.plusSeconds(36));
        var a = f.add(root, one, true, true);
        var b = f.add(middle, two, true, true);
        var c = f.add(leaf, one, false, true);
        assertEquals(1, f.at(20, null, a, b, c).events().size());
        assertTrue(f.at(42, null, a, b, c).withheld().contains(new EvidenceGap(c, EventEvidence.Status.IDENTITY_CONFLICT)));
        f.identities.remove(b.revision());
        assertTrue(f.at(42, null, a, b, c).withheld().contains(new EvidenceGap(c, EventEvidence.Status.INCOMPATIBLE)));
    }

    @Test
    void laterMergerKeepsBothPriorViewsAndNewClauseRemainsNovel() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "later-merger");
        var def = def(key, Field.MARGIN, "margin", Stage.NOTIFIED, Scope.UNRESOLVED);
        var a = f.add(pub("late-merge-a", 10), def, false, true);
        var b = f.add(pub("late-merge-b", 12), def, false, true);
        var c = f.add(pub("late-new-clause", 40),
                def(key, Field.POSITION_LIMIT, "limits", Stage.NOTIFIED, Scope.UNRESOLVED), true, true);
        for (var pointer : List.of(a, b)) {
            f.identities.put(pointer.revision(), new IdentityProof(key, "match", stamp(START.plusSeconds(24))));
        }
        var earlier = f.at(20, null, a, b, c);
        assertEquals(2, earlier.events().size());
        assertTrue(has(earlier, Relation.POSSIBLE_DUPLICATE));
        var joined = f.at(30, 20L, a, b, c).events().getFirst();
        assertEquals(2, joined.identityAdjudications().size());
        assertEquals(Set.of(Novelty.UNCHANGED), joined.relevance().novelty());
        assertEquals(earlier.events().stream().map(Event::revision).collect(java.util.stream.Collectors.toSet()),
                joined.comparison().earlier().stream().map(PriorEvent::revision).collect(java.util.stream.Collectors.toSet()));
        var later = f.at(48, 20L, a, b, c);
        var comparedLater = f.at(48, 30L, a, b, c);
        assertEquals(Set.of(Novelty.ADDITIONAL_COMPONENT), later.events().getFirst().relevance().novelty());
        assertEquals(later.events().getFirst().revision(), comparedLater.events().getFirst().revision());
        assertNotEquals(later.id(), comparedLater.id());
        assertEquals(later, f.at(48, 20L, c, b, a));
        assertEquals(earlier, f.at(20, null, c, b, a));
    }

    @Test
    void conflictTransitionsDistinguishNewPersistentAndResolvedDisagreement() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "conflict-state");
        var definition = def(key, Field.MARGIN, "margin", Stage.NOTIFIED, Scope.UNRESOLVED);
        var a = f.add(pub("initial-agreement", 10), definition, true, false);
        var b = f.add(pub("later-dispute", 20), clause(definition, "different-margin"), true, false);
        var c = f.add(pub("eventual-authority", 40), definition, true, true);
        var created = f.at(30, 15L, a, b, c).events().getFirst();
        assertEquals(Set.of(Novelty.CONFLICT), created.relevance().novelty());
        assertEquals(EvidenceState.CONFLICTED, created.lifecycle().evidence());
        var repeated = f.at(35, 30L, a, b, c).events().getFirst();
        assertEquals(created.revision(), repeated.revision());
        assertEquals(EvidenceState.CONFLICTED, repeated.lifecycle().evidence());
        assertEquals(Set.of(Novelty.UNCHANGED), repeated.relevance().novelty());
        var resolved = f.at(45, 35L, a, b, c).events().getFirst();
        assertEquals(ComponentState.AUTHORITY_WITH_DISSENT, resolved.components().getFirst().state());
        assertTrue(resolved.relevance().novelty().contains(Novelty.CONFLICT_RESOLVED));
        assertFalse(resolved.relevance().novelty().contains(Novelty.CONFLICT));
    }

    @Test
    void agreementAndLaterProvenCorroborationAreDifferentTransitions() {
        var f = new Fixture();
        var definition = def(key(Kind.REGULATORY_RULE, "agreement"), Field.MARGIN, "margin", Stage.NOTIFIED, Scope.UNRESOLVED);
        var a = f.add(pub("first-report", 10), definition, true, false);
        var b = f.add(pub("same-value", 20), definition, true, false);
        f.links.add(new Link(a.revision(), b.revision(), Relation.CORROBORATES, "independently-confirmed", stamp(START.plusSeconds(40))));
        assertEquals(Set.of(Novelty.AGREEMENT_ADDED), f.at(30, 15L, a, b).events().getFirst().relevance().novelty());
        assertEquals(Set.of(Novelty.SUPPORT_ADDED), f.at(50, 30L, a, b).events().getFirst().relevance().novelty());
        assertEquals(Set.of(Novelty.UNCHANGED), f.at(60, 50L, a, b).events().getFirst().relevance().novelty());
    }

    @Test
    void ancestryAndAssessmentInputBoundsAreEnforcedBeforeEvaluation() {
        var source = data("bounded");
        var item = pub("bounded", 12);
        assertThrows(IllegalArgumentException.class, () -> new EventEvidence.Memory(source, Category.PUBLICATION,
                privileges(source.id(), Category.PUBLICATION), Map.of(),
                java.util.Collections.nCopies(com.zerored.gmie.evidence.RevisionRules.MAX_HISTORY + 1, item)));
        var fixture = new Fixture();
        var p = fixture.add(item, def(key(Kind.REGULATORY_RULE, "bound"), Field.CIRCULAR, "rule",
                Stage.NOTIFIED, Scope.UNRESOLVED), true, true);
        assertThrows(IllegalArgumentException.class, () -> fixture.engine().evaluate(new Request(cut(40),
                Optional.empty(), new Forecast(1), java.util.Collections.nCopies(65, p))));
    }

    @Test
    void unauthorizedOrMissingComparisonIsNotNewInformationOrWithdrawal() {
        var f = new Fixture();
        var key = key(Kind.REGULATORY_RULE, "partial-comparison");
        var def = def(key, Field.MARGIN, "margin", Stage.NOTIFIED, Scope.UNRESOLVED);
        var denied = pub("denied-prior", 10);
        var a = f.add(denied, def, true, true);
        var b = f.add(pub("current-authorized", 40), def, true, true);
        f.denied.add(denied.claim().revision().scope().dataset());
        var result = f.at(50, 20L, a, b).events().getFirst();
        assertEquals(ComparisonState.UNAVAILABLE, result.comparison().state());
        assertEquals(Set.of(Novelty.COMPARISON_UNAVAILABLE), result.relevance().novelty());
        assertTrue(result.comparison().gaps().contains(new EvidenceGap(a, EventEvidence.Status.UNAUTHORIZED)));
        f.facts.remove(denied);
        var missing = f.at(50, 20L, a, b).events().getFirst();
        assertTrue(missing.comparison().gaps().contains(new EvidenceGap(a, EventEvidence.Status.MISSING)));
        assertEquals(EvidenceState.QUALIFIED, missing.lifecycle().evidence());
    }

    @Test
    void assessmentIdentityCapturesChangedReceiptWithoutChangingTheEconomicRevision() {
        var f = new Fixture();
        var source = pub("receipt-version", 12);
        var pointer = f.add(source, def(key(Kind.REGULATORY_RULE, "receipt"), Field.CIRCULAR, "rule",
                Stage.NOTIFIED, Scope.UNRESOLVED), true, true);
        var first = f.at(30, null, pointer);
        assertEquals(Set.of(Novelty.COMPARISON_NOT_REQUESTED), first.events().getFirst().relevance().novelty());
        assertEquals(Set.of(Novelty.FIRST_IN_VIEW), f.at(30, 5L, pointer).events().getFirst().relevance().novelty());
        var correctedReceipt = clock(source.temporal(), TemporalEvidence.Field.RECEIPT, stamp(START.plusSeconds(10).plusNanos(5)));
        f.facts.set(0, time(source, correctedReceipt));
        var second = f.at(30, null, pointer);
        assertEquals(first.events().getFirst().revision(), second.events().getFirst().revision());
        assertNotEquals(first.id(), second.id());
    }

    private static Definition clause(Definition source, String clause) {
        return new Definition(source.coordinates(), source.field(), source.component(), source.stage(), source.measurement(),
                Optional.of(clause), source.scope(), source.sector(), source.mechanisms());
    }

    @Test
    void hypothesesCarryEvidenceAndEmpiricalResultsStayUnavailable() {
        var f = new Fixture();
        var key = key(Kind.INTERNATIONAL_DEVELOPMENT, "oil-supply");
        var definition = new Definition(key, Field.SUPPLY, "supply", Stage.ROUTINE, Optional.empty(), Optional.of("fixture-change"),
                Scope.GLOBAL, Optional.empty(), List.of(new Mechanism(Channel.ENERGY_IMPORT_COSTS, "input-costs"),
                        new Mechanism(Channel.INFLATION_EXPECTATIONS, "pass-through")));
        var p = f.add(pub("supply", 20), definition, true, true);
        var assessed = f.at(40, null, p).events().getFirst();
        assertEquals(2, assessed.hypotheses().size());
        assertTrue(assessed.hypotheses().stream().allMatch(h -> h.supportingRevision().equals(p.revision())));
        assertEquals(EmpiricalAssessment.UNAVAILABLE, assessed.impact());
        assertArrayEquals(new EmpiricalAssessment[]{EmpiricalAssessment.UNAVAILABLE}, EmpiricalAssessment.values());
        assertNotEquals(ResearchOutcome.NEGLIGIBLE, ResearchOutcome.MISSING_EVIDENCE);
        assertThrows(IllegalArgumentException.class, () -> new JournalRequest.Policy(data("reserved"), Category.PUBLICATION,
                privileges(data("reserved").id(), Category.PUBLICATION), Map.of()));
        assertArrayEquals(new GmieProperties.Underlying[]{GmieProperties.Underlying.NIFTY}, GmieProperties.Underlying.values());
        assertTrue(SETTINGS.enabledProviders().isEmpty());
    }

    private static Pointer exposure(Fixture fixture, Coordinates key, String document, int from) {
        var source = pub(document, 10);
        source = time(source, new TemporalEvidence(source.temporal().clocks(),
                Optional.of(new Window(START.plusSeconds(from), START.plusSeconds(150))), Optional.empty()));
        fixture.facts.add(source);
        var pointer = pointer(source);
        fixture.exposures.add(new ExposureProof(key.subject(), pointer, document, Exposure.VERIFIED_MEMBER));
        return pointer;
    }

    private static Observation global() {
        var source = data("global-v2", GlobalMarketOfflineMapper.SCHEMA);
        var instrument = new GlobalMarketOfflineMapper.Instrument("invented-index", "invented-venue", "calendar",
                GlobalMarketOfflineMapper.Basis.CASH_INDEX, Unit.INDEX_POINTS, Optional.empty(), "identity");
        var session = new GlobalSession("session", instrument.venue(), instrument.calendarVersion(), ZoneOffset.UTC,
                LocalDate.ofInstant(START, ZoneOffset.UTC), GlobalSession.Segment.REGULAR,
                Optional.of(new Window(START.minusSeconds(120), START.plusSeconds(70))));
        var mapper = new GlobalMarketOfflineMapper(source, Map.of(instrument.id(), instrument), Map.of(session.id(), session));
        var clocks = new GlobalMarketClocks(Optional.of(stamp(START.plusSeconds(10))), Optional.empty(), Optional.empty(),
                Optional.empty(), stamp(START.plusSeconds(12)), stamp(START.plusSeconds(14)), stamp(START.plusSeconds(15)));
        return mapper.map(new GlobalMarketOfflineMapper.Sample(source.id(), source.definitionVersion(), instrument.id(), instrument.basis(),
                instrument.unit(), instrument.currency(), GlobalMarketOfflineMapper.Category.QUOTE, GlobalMarketOfflineMapper.Use.CURRENT,
                "tick", new GlobalMarketOfflineMapper.Edition("first", Observation.Change.ORIGINAL, Optional.empty()), Optional.of(BigDecimal.TEN),
                Observation.Coverage.OBSERVED, session.id(), session.sessionDate(), Optional.empty(), Optional.empty(), clocks))
                .normalized().orElseThrow().observation();
    }

    private static Observation cpi(Dataset dataset, LocalDate period, int base, OfflineEconomicRelease.Edition edition, String value, int at) {
        var stage = edition.change() == Observation.Change.ORIGINAL ? MospiCpiOfflineMapper.Stage.PROVISIONAL : MospiCpiOfflineMapper.Stage.FINAL;
        var input = new MospiCpiOfflineMapper.ExtractedRow(YearMonth.from(period), MospiCpiOfflineMapper.Population.COMBINED,
                base, stage, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, edition, Optional.empty(),
                Optional.of(new OfflineEconomicRelease.DecimalField(value, Unit.PERCENT)));
        return new MospiCpiOfflineMapper(dataset, Set.of(2012, 2024)).map(new MospiCpiOfflineMapper.ExtractedRelease(
                publication(dataset, "cpi-doc-" + at, at), input, Optional.empty())).observations().getFirst();
    }

    private static OfflineEconomicRelease.Publication publication(Dataset dataset, String document, int at) {
        var time = START.plusSeconds(at);
        return new OfflineEconomicRelease.Publication(dataset.id(), dataset.definitionVersion(), document, document, PERIOD,
                Optional.empty(), Optional.empty(), Optional.of(stamp(time.minusSeconds(2))), Optional.of(time), Optional.of(time));
    }

    private static OfflineEconomicRelease.Edition edition() {
        return new OfflineEconomicRelease.Edition("first", Observation.Change.ORIGINAL, Optional.empty());
    }

    private static Coordinates key(Kind kind, String release) {
        return new Coordinates("fixture-issuer", "fixture-region", "fixture-subject", kind, release, "fixture-scope", Optional.empty());
    }

    private static Definition def(Coordinates key, Field field, String name, Stage stage, Scope scope) {
        return new Definition(key, field, name, stage, Optional.empty(),
                field == Field.CALENDAR ? Optional.empty() : Optional.of("asserted-" + name), scope, Optional.empty(), List.of());
    }

    private static Definition numeric(Coordinates key, Field field, String name, Stage stage, Scope scope, Observation fact, Integer base) {
        var value = switch (fact.value().orElseThrow()) {
            case Observation.EconomicValue v -> new Measurement(v.series(), Optional.of(v.period()), base == null ? "fixture-region" : "all-india", "as-published",
                    Optional.ofNullable(base), v.unit());
            case Observation.ReportValue v -> new Measurement(v.series(), Optional.of(v.reportDate()), "fixture-region", "aggregate",
                    Optional.empty(), v.unit());
            case Observation.MarketValue v -> new Measurement(v.instrument(), Optional.empty(), "fixture-region", "cash-index",
                    Optional.empty(), v.unit());
            default -> throw new IllegalArgumentException("Synthetic numeric value expected");
        };
        return new Definition(key, field, name, stage, Optional.of(value), Optional.empty(), scope, Optional.empty(), List.of());
    }

    private static Dataset data(String name) { return data(name, "fixture-schema"); }

    private static Dataset data(String name, String schema) {
        return new Dataset(new DatasetId(PROVIDER, "event-memory-" + name), Route.IN_MEMORY, CAPABILITIES, Set.of(Category.values()),
                Qualification.QUALIFIED, schema, AGREEMENT);
    }

    private static Observation fact(Dataset dataset, String id, Category category, Role role, Observation.Value value, int at) {
        return new Observation(new Observation.Claim(ref(dataset.id(), id, "first"), Observation.Change.ORIGINAL, Optional.empty(), "fixture"),
                category, role, Optional.of(value), clocks(START.plusSeconds(at)), Optional.of(new Observation.Provenance(Route.IN_MEMORY,
                Optional.of(id), dataset.definitionVersion(), "fixture-qualified", Optional.empty())),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
    }

    private static Observation pub(String id, int at) {
        return fact(data(id), id, Category.PUBLICATION, Role.PUBLICATION_REFERENCE, new Observation.PublicationReference(id), at);
    }

    private static Pointer pointer(Observation fact) {
        return new Pointer(fact.claim().revision(), fact.category(), Optional.empty());
    }

    private static Authority authority(Observation fact, Definition def) {
        var key = def.coordinates();
        return new Authority(fact.claim().revision().scope().dataset(), key.issuer(), key.jurisdiction(), key.kind(), def.field(),
                def.measurement().map(Measurement::series));
    }

    private static boolean has(Assessment a, Relation relation) {
        return a.relationships().stream().anyMatch(edge -> edge.relation() == relation);
    }

    private static Event event(Assessment a, String release) {
        return a.events().stream().filter(e -> e.coordinates().release().equals(release)).findFirst().orElseThrow();
    }

    private static final class Fixture {
        final Map<Observation.RevisionRef, Definition> definitions = new HashMap<>();
        final Map<Observation.RevisionRef, IdentityProof> identities = new HashMap<>();
        final Set<Authority> authorities = new HashSet<>();
        final Set<DatasetId> denied = new HashSet<>();
        final List<ExposureProof> exposures = new ArrayList<>();
        final List<Link> links = new ArrayList<>();
        final List<Observation> facts = new ArrayList<>();
        Duration marketAge = Duration.ofMinutes(10);

        Pointer add(Observation fact, Definition def, boolean proven, boolean authorized) {
            facts.add(fact);
            var ref = fact.claim().revision();
            definitions.put(ref, def);
            if (proven) identities.put(ref, new IdentityProof(def.coordinates(), "issuer-release-proof", stamp(START)));
            if (authorized) authorities.add(authority(fact, def));
            return pointer(fact);
        }

        private EventEvidence source(EventEvidence.Key key) {
            var input = facts.stream().filter(o -> o.claim().revision().scope().dataset().equals(key.dataset())).toList();
            var schema = input.stream().filter(o -> o.category() == key.category()).findFirst().orElseThrow()
                    .provenance().orElseThrow().schemaVersion();
            var dataset = new Dataset(key.dataset(), Route.IN_MEMORY, CAPABILITIES, Set.of(Category.values()),
                    Qualification.QUALIFIED, schema, AGREEMENT);
            var grants = new ArrayList<Entitlement.Grant>();
            for (var operation : List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE)) {
                if (operation == Operation.DERIVE && denied.contains(key.dataset())) continue;
                var scope = scope(key.dataset(), key.category(), operation);
                grants.add(grant(scope));
                if (schema.equals(MarketContext.NATIVE_SCHEMA)) {
                    for (var role : List.of(Role.CURRENT_MARKET, Role.OVERNIGHT, Role.HISTORICAL_RESEARCH)) {
                        grants.add(grant(MarketContext.scope(scope, role)));
                    }
                }
            }
            var roles = new java.util.EnumMap<Role, Eligibility.RolePolicy>(Role.class);
            for (var role : Role.values()) roles.put(role, new Eligibility.RolePolicy(Duration.ZERO, Optional.of(marketAge)));
            return new EventEvidence.Memory(dataset, key.category(), new Entitlement(CLOCK, Set.of(TRUSTED), grants), roles, input);
        }

        EventEngine engine() {
            var sources = facts.stream().map(EventEngineTest::pointer).map(Pointer::key).distinct().map(this::source).toList();
            return new EventEngine(SETTINGS, new Policy("policy-v1", 64, definitions, identities, authorities, Set.of(), exposures, links), sources);
        }

        Assessment at(long at, Long before, Pointer... inputs) {
            return engine().evaluate(new Request(cut(at), Optional.ofNullable(before).map(SyntheticFixtures::cut), new Forecast(1), List.of(inputs)));
        }
    }
}

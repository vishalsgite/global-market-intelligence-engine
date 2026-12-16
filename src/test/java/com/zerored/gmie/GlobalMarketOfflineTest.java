package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.evidence.Observation.Role.CURRENT_MARKET;
import static com.zerored.gmie.evidence.Observation.Unit.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Disposition.*;
import static com.zerored.gmie.temporal.TemporalEvidence.Field.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Candle;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Category;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Edition;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Sample;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Use;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.source.global.GlobalSession.Segment;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import com.zerored.gmie.temporal.TemporalEvidence.Position;
import com.zerored.gmie.temporal.TemporalEvidence.Precision;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Invented fixtures. Times, product names and numbers are not a provider response or schedule. */
class GlobalMarketOfflineTest {
    private static final ZoneId NY = ZoneId.of("America/New_York");
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final LocalDate DAY = LocalDate.of(2025, 1, 3);
    private static final String SCHEMA = GlobalMarketOfflineMapper.SCHEMA;
    private static final Dataset GLOBAL = new Dataset(new DatasetId(PROVIDER, "fixture-global-v2"), Route.IN_MEMORY,
            Set.of(Capability.SNAPSHOT, Capability.HISTORY), Set.of(com.zerored.gmie.source.SourceCatalog.Category.MARKET),
            Qualification.QUALIFIED, SCHEMA, AGREEMENT);
    private static final Instrument INDEX = instrument("fixture-index-v1");
    private static final GlobalSession REGULAR = new GlobalSession("fixture-day-window", INDEX.venue(),
            INDEX.calendarVersion(), NY, DAY, Segment.REGULAR,
            Optional.of(new TemporalEvidence.Window(START.minusSeconds(1800), START.plusSeconds(3600))));
    private static final Edition ORIGINAL = new Edition("fixture-v1", Observation.Change.ORIGINAL, Optional.empty());
    private static final BigDecimal PRICE = new BigDecimal("1234.567800");

    @Test
    void mapsInventedQuoteAndPreservesAllDistinctClocksAndNativePrice() {
        var sample = quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-tick",
                ORIGINAL, REGULAR, trace(START, 4, null));
        var result = mapper(REGULAR).map(sample);
        assertEquals(MAPPED, result.disposition());
        var fact = result.normalized().orElseThrow();
        assertEquals(INDEX, fact.instrument());
        assertEquals(REGULAR, fact.session());
        var market = (Observation.MarketValue) fact.observation().value().orElseThrow();
        assertEquals(PRICE, market.value());
        assertEquals(INDEX_POINTS, market.unit());
        assertEquals(START, instant(fact.observation(), PROVIDER_OBSERVATION));
        assertEquals(START.plusSeconds(1), instant(fact.observation(), PROVIDER_UPDATE));
        assertEquals(START.plusSeconds(2), instant(fact.observation(), RESPONSE_GENERATED));
        assertEquals(START.plusSeconds(4), instant(fact.observation(), RECEIPT));
        assertEquals(START.plusSeconds(5), instant(fact.observation(), FIRST_KNOWN));
        assertEquals(START.plusSeconds(6), instant(fact.observation(), AVAILABILITY));
        assertEquals(instant(fact.observation(), QUALIFICATION), instant(fact.observation(), AVAILABILITY));
        assertFalse(fact.observation().temporal().clocks().containsKey(CONSUMER_DURABLE));
    }

    @Test
    void rejectsUnknownInstrumentUnqualifiedBasisWrongUnitAndUnsupportedCategory() {
        var mapper = mapper(REGULAR);
        var times = trace(START, 4, null);
        assertEquals(UNKNOWN_INSTRUMENT, mapper.map(quote("fixture-unknown", Basis.CASH_INDEX, INDEX_POINTS,
                Use.CURRENT, "fixture-tick", ORIGINAL, REGULAR, times)).disposition());
        assertEquals(UNSUPPORTED_BASIS, mapper.map(quote(INDEX.id(), Basis.UNQUALIFIED, INDEX_POINTS,
                Use.CURRENT, "fixture-tick", ORIGINAL, REGULAR, times)).disposition());
        assertEquals(UNIT_MISMATCH, mapper.map(quote(INDEX.id(), Basis.CASH_INDEX, USD_PER_BARREL,
                Use.CURRENT, "fixture-tick", ORIGINAL, REGULAR, times)).disposition());
        assertEquals(UNSUPPORTED_CATEGORY, mapper.map(sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(),
                Category.UNSUPPORTED, Use.CURRENT, "fixture-tick", ORIGINAL, REGULAR, times, Optional.of(PRICE),
                Observation.Coverage.OBSERVED, Optional.empty(), Optional.empty())).disposition());
        assertThrows(IllegalArgumentException.class, () -> new Instrument("fixture-bad-fx", INDEX.venue(),
                INDEX.calendarVersion(), Basis.SPOT_FX, INR_PER_USD, Optional.of(Currency.getInstance("USD")), "fixture-bad-proof"));
    }

    @Test
    void missingSourceAndMissingValueRemainExplicitAndTransportClockCannotReplaceSource() {
        var existing = trace(START, 4, null);
        var empty = new GlobalMarketClocks(Optional.empty(), Optional.empty(), existing.providerUpdate(),
                existing.responseGenerated(), existing.received(), existing.firstKnown(), existing.qualified());
        var mapper = mapper(REGULAR);
        assertEquals(MISSING_CLOCK, mapper.map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS,
                Use.CURRENT, "fixture-no-source", ORIGINAL, REGULAR, empty)).disposition());
        var missing = mapper.map(sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(), Category.QUOTE,
                Use.CURRENT, "fixture-no-value", ORIGINAL, REGULAR, existing, Optional.empty(),
                Observation.Coverage.NO_NEW_OBSERVATION, Optional.empty(), Optional.empty()));
        assertEquals(MISSING_VALUE, missing.disposition());
        assertEquals(Observation.Coverage.NO_NEW_OBSERVATION, missing.coverage());
        assertTrue(missing.normalized().isEmpty());
        assertEquals(COVERAGE_WITHHELD, mapper.map(sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(),
                Category.QUOTE, Use.CURRENT, "fixture-delayed", ORIGINAL, REGULAR, existing, Optional.of(PRICE),
                Observation.Coverage.DELAYED, Optional.empty(), Optional.empty())).disposition());
    }

    @Test
    void freshResponseDoesNotReplaceOldObservationAndPoliciesRemainCallerConfigured() {
        var observed = START.minusSeconds(80);
        var freshDelivery = new GlobalMarketClocks(Optional.of(stamp(observed)), Optional.empty(),
                Optional.of(stamp(START)), Optional.of(stamp(START.plusSeconds(1))), stamp(START.plusSeconds(2)),
                stamp(START.plusSeconds(3)), stamp(START.plusSeconds(4)));
        var fact = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-old-source",
                ORIGINAL, REGULAR, freshDelivery), REGULAR);
        var requested = cut(5);
        assertEquals(Eligibility.Reason.STALE, evaluate(fact, requested, List.of(), Duration.ofSeconds(60)).reason());
        assertTrue(evaluate(fact, requested, List.of(), Duration.ofMinutes(3)).eligible());
    }

    @Test
    void equalPricesAreDuplicateOnRedeliveryAndDistinctOnlyWithNewSourceAssertion() {
        var original = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-tick",
                ORIGINAL, REGULAR, trace(START, 4, null)), REGULAR);
        var retry = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-tick",
                ORIGINAL, REGULAR, trace(START, 20, null)), REGULAR);
        var other = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-next-tick",
                ORIGINAL, REGULAR, trace(START.plusSeconds(3), 24, null)), REGULAR);
        assertEquals(RevisionRules.Status.DUPLICATE_DELIVERY, RevisionRules.evaluate(
                qualified(retry), List.of(qualified(original)), Set.of()));
        assertNotEquals(original.claim().revision().logicalId(), other.claim().revision().logicalId());
        assertEquals(original.value(), other.value());
    }

    @Test
    void verifiedCloseRemainsContextAndCannotBePresentedAsLive() {
        var close = REGULAR.window().orElseThrow().until();
        var times = trace(close, 3610, null);
        var closing = sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(), Category.OFFICIAL_CLOSE,
                Use.VERIFIED_CLOSE, "fixture-verified-close", ORIGINAL, REGULAR, times, Optional.of(PRICE),
                Observation.Coverage.OBSERVED, Optional.empty(), Optional.of("fixture-close-attestation"));
        var result = mapper(REGULAR).map(closing).normalized().orElseThrow();
        assertEquals(Observation.Role.LAST_VERIFIED_CLOSE, result.observation().role());
        assertEquals(Observation.PriceBasis.VERIFIED_CLOSE, ((Observation.MarketValue) result.observation().value().orElseThrow()).basis());
        assertTrue(evaluate(result.observation(), cut(3613), List.of(), Duration.ofHours(2)).eligible());
        var noProof = sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(), Category.OFFICIAL_CLOSE,
                Use.VERIFIED_CLOSE, "fixture-unproved-close", ORIGINAL, REGULAR, times, Optional.of(PRICE),
                Observation.Coverage.OBSERVED, Optional.empty(), Optional.empty());
        assertEquals(VERIFIED_CLOSE_REQUIRED, mapper(REGULAR).map(noProof).disposition());
        assertEquals(SESSION_MISMATCH, mapper(REGULAR).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS,
                Use.CURRENT, "fixture-past-close", ORIGINAL, REGULAR, trace(close.minusSeconds(1), 3610, null))).disposition());
        assertEquals(Observation.Role.OVERNIGHT, mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS,
                Use.OVERNIGHT, "fixture-past-close", ORIGINAL, REGULAR, trace(close.minusSeconds(1), 3610, null)), REGULAR).role());
        var priorLive = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-prior",
                ORIGINAL, REGULAR, trace(close.minusSeconds(10), 3595, null)), REGULAR);
        var misleading = new Cut(close.plusSeconds(2), close.minusSeconds(1), TemporalEvidence.Mode.SYNTHETIC,
                TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        assertEquals(TemporalEvidence.Reason.OUTSIDE_VALIDITY, evaluate(priorLive, misleading, List.of(), Duration.ofHours(2))
                .temporal().orElseThrow().reason());
    }

    @Test
    void windowsCrossMidnightAndDoNotDeriveTradingDateFromIndiaDate() {
        var segment = GlobalSession.fromLocal("fixture-overnight", INDEX.venue(), INDEX.calendarVersion(), NY, DAY.plusDays(1),
                Segment.SPECIAL, LocalDateTime.of(2025, 1, 3, 22, 0), Optional.empty(),
                LocalDateTime.of(2025, 1, 4, 2, 0), Optional.empty());
        assertEquals(Instant.parse("2025-01-04T03:00:00Z"), segment.window().orElseThrow().from());
        assertEquals(Duration.ofHours(4), Duration.between(segment.window().orElseThrow().from(), segment.window().orElseThrow().until()));
        var overseasBeforeMidnight = Instant.parse("2025-01-04T03:15:00Z");
        assertNotEquals(LocalDate.ofInstant(overseasBeforeMidnight, NY), LocalDate.ofInstant(overseasBeforeMidnight, INDIA));
        var sample = quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-date-test", ORIGINAL,
                segment, trace(overseasBeforeMidnight, Math.toIntExact(Duration.between(START, overseasBeforeMidnight).toSeconds()) + 4, null));
        assertEquals(MAPPED, mapper(segment).map(sample).disposition());
        var wrongDate = new GlobalSession(segment.id(), segment.venue(), segment.calendarVersion(), NY, DAY,
                segment.segment(), segment.window());
        assertEquals(SESSION_MISMATCH, mapper(wrongDate).map(sample).disposition());
    }

    @Test
    void usesExplicitForeignOffsetsAndRejectsDstGapsAndUnresolvedOverlaps() {
        var march7 = localSession("fixture-pre-dst", LocalDate.of(2025, 3, 7));
        var march10 = localSession("fixture-post-dst", LocalDate.of(2025, 3, 10));
        assertEquals(14, march7.window().orElseThrow().from().atZone(ZoneOffset.UTC).getHour());
        assertEquals(13, march10.window().orElseThrow().from().atZone(ZoneOffset.UTC).getHour());
        var gap = LocalDateTime.of(2025, 3, 9, 2, 30);
        var ambiguous = LocalDateTime.of(2025, 11, 2, 1, 30);
        assertEquals(TemporalEvidence.ParseFailure.NONEXISTENT_LOCAL_TIME, Stamp.local(gap, NY.getId(), Optional.empty(),
                Precision.EXACT, Origin.SYNTHETIC, "fixture-gap").failure().orElseThrow());
        assertEquals(TemporalEvidence.ParseFailure.AMBIGUOUS_LOCAL_TIME, Stamp.local(ambiguous, NY.getId(), Optional.empty(),
                Precision.EXACT, Origin.SYNTHETIC, "fixture-overlap").failure().orElseThrow());
        var resolved = GlobalSession.fromLocal("fixture-resolved", INDEX.venue(), INDEX.calendarVersion(), NY,
                ambiguous.toLocalDate(), Segment.SPECIAL, ambiguous, Optional.of(ZoneOffset.ofHours(-5)),
                ambiguous.plusHours(1), Optional.empty());
        assertEquals(Instant.parse("2025-11-02T06:30:00Z"), resolved.window().orElseThrow().from());
        assertThrows(IllegalArgumentException.class, () -> GlobalSession.fromLocal("fixture-gap", INDEX.venue(),
                INDEX.calendarVersion(), NY, gap.toLocalDate(), Segment.SPECIAL, gap, Optional.empty(), gap.plusHours(1), Optional.empty()));
    }

    @Test
    void qualifiedCandlePreservesIntervalAndWithholdsUnfinishedOrOutOfSessionBars() {
        var bar = new Candle(START.minusSeconds(60), START);
        var sample = sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(), Category.COMPLETED_CANDLE_CLOSE,
                Use.CURRENT, "fixture-candle", ORIGINAL, REGULAR, trace(START, 4, null), Optional.of(PRICE),
                Observation.Coverage.OBSERVED, Optional.of(bar), Optional.empty());
        var fact = mapper(REGULAR).map(sample).normalized().orElseThrow().observation();
        assertEquals(bar.start(), instant(fact, CANDLE_START));
        assertEquals(bar.end(), instant(fact, CANDLE_END));
        assertTrue(evaluate(fact, cut(7), List.of(), Duration.ofMinutes(5)).eligible());
        for (var invalid : List.of(new Candle(START.minusSeconds(3600), START), new Candle(START, START.plusSeconds(60)))) {
            assertEquals(SESSION_MISMATCH, mapper(REGULAR).map(sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(),
                    Category.COMPLETED_CANDLE_CLOSE, Use.CURRENT, "fixture-invalid-bar", ORIGINAL, REGULAR, trace(START, 4, null),
                    Optional.of(PRICE), Observation.Coverage.OBSERVED, Optional.of(invalid), Optional.empty())).disposition());
        }
    }

    @Test
    void closedHolidayAndEarlyClosingUseConfiguredWindows() {
        var holiday = new GlobalSession("fixture-holiday", INDEX.venue(), INDEX.calendarVersion(), NY, DAY, Segment.CLOSED, Optional.empty());
        assertEquals(SESSION_MISMATCH, mapper(holiday).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT,
                "fixture-calendar", ORIGINAL, holiday, trace(START, 4, null))).disposition());
        var early = new GlobalSession("fixture-early", INDEX.venue(), INDEX.calendarVersion(), NY, DAY, Segment.SPECIAL,
                Optional.of(new TemporalEvidence.Window(START.minusSeconds(30), START.plusSeconds(5))));
        assertEquals(SESSION_MISMATCH, mapper(early).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT,
                "fixture-calendar", ORIGINAL, early, trace(START, 4, null))).disposition());
    }

    @Test
    void checksContradictoryClocksAndRequiresUnambiguousCorrectionLineage() {
        var stamp = stamp(START);
        var inverted = new GlobalMarketClocks(Optional.of(stamp), Optional.empty(), Optional.empty(), Optional.of(stamp(START.minusSeconds(1))),
                stamp(START.plusSeconds(2)), stamp(START.plusSeconds(3)), stamp(START.plusSeconds(4)));
        assertEquals(CONTRADICTORY_CLOCKS, mapper(REGULAR).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS,
                Use.CURRENT, "fixture-tick", ORIGINAL, REGULAR, inverted)).disposition());
        var correction = new Edition("fixture-v2", Observation.Change.CORRECTION, Optional.of("fixture-v1"));
        assertEquals(AMBIGUOUS_EDITION, mapper(REGULAR).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS,
                Use.CURRENT, "fixture-tick", correction, REGULAR, trace(START, 4, null))).disposition());
        var initial = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-tick",
                ORIGINAL, REGULAR, trace(START, 4, null)), REGULAR);
        var clocks = new GlobalMarketClocks(Optional.of(stamp), Optional.of(stamp(START.plusSeconds(18))),
                Optional.of(stamp(START.plusSeconds(19))), Optional.of(stamp(START.plusSeconds(20))),
                stamp(START.plusSeconds(21)), stamp(START.plusSeconds(22)), stamp(START.plusSeconds(23)));
        var changed = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-tick",
                correction, REGULAR, clocks), REGULAR);
        assertEquals(initial.claim().revision(), changed.claim().predecessor().orElseThrow());
        assertFalse(evaluate(changed, cut(10), List.of(initial), Duration.ofMinutes(5)).eligible());
        assertTrue(evaluate(initial, cut(10), List.of(changed), Duration.ofMinutes(5)).eligible());
        assertTrue(evaluate(changed, cut(24), List.of(initial), Duration.ofMinutes(5)).eligible());
    }

    @Test
    void equalityAtCutoffNeedsAuthoritativeOrderingProof() {
        var at = START.plusSeconds(6);
        var original = trace(START, 4, null);
        var positioned = new GlobalMarketClocks(original.observed(), original.revision(), original.providerUpdate(),
                original.responseGenerated(), original.received(), original.firstKnown(),
                Stamp.exact(at, Origin.SYNTHETIC, "fixture-qualified-clock", Optional.of(new Position("fixture-stream", 7))));
        var fact = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-equality",
                ORIGINAL, REGULAR, positioned), REGULAR);
        assertFalse(evaluate(fact, cut(6), List.of(), Duration.ofMinutes(1)).eligible());
        var ordered = new Cut(at, at, TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT,
                Optional.of(new Position("fixture-stream", 8)));
        assertTrue(evaluate(fact, ordered, List.of(), Duration.ofMinutes(1)).eligible());
    }

    @Test
    void syntheticPolicyCannotAuthorizeOrActivateAnyRealFamilyAndScopeRemainsNifty() {
        for (var family : Family.values()) {
            if (family == Family.SYNTHETIC) {
                continue;
            }
            var provider = new ProviderId(family, "fixture-denied");
            var id = new DatasetId(provider, "fixture-denied");
            assertThrows(IllegalArgumentException.class, () -> new ProviderDefinition(provider, Qualification.RESEARCH_ONLY, true, true));
            var forged = scope(id, com.zerored.gmie.source.SourceCatalog.Category.MARKET, Entitlement.Operation.RESEARCH);
            assertEquals(Entitlement.Reason.SYNTHETIC_FENCE,
                    new Entitlement(CLOCK, Set.of(TRUSTED), List.of(grant(forged)))
                            .evaluate(Entitlement.Request.withoutRetention(forged)).reason());
        }
        assertArrayEquals(new GmieProperties.Underlying[]{GmieProperties.Underlying.NIFTY}, GmieProperties.Underlying.values());
    }

    @Test
    void crossSessionCorrectionResolvesTheNativeOriginalWithoutAnOvernightReplay() {
        var observed = START.plusSeconds(3570);
        var original = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-cross-session",
                ORIGINAL, REGULAR, trace(observed, 3578, null)), REGULAR);
        assertTrue(evaluate(original, cut(3581), List.of(), Duration.ofMinutes(5)).eligible());
        var edition = new Edition("fixture-correction", Observation.Change.CORRECTION, Optional.of(ORIGINAL.id()));
        var sameSession = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-cross-session",
                edition, REGULAR, correctionTrace(observed, 3586)), REGULAR);
        assertTrue(evaluate(sameSession, cut(3589), List.of(original), Duration.ofMinutes(5)).eligible());

        var clocks = correctionTrace(observed, 3610);
        assertEquals(SESSION_MISMATCH, mapper(REGULAR).map(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT,
                "fixture-cross-session", edition, REGULAR, clocks)).disposition());
        var afterClose = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.OVERNIGHT, "fixture-cross-session",
                edition, REGULAR, clocks), REGULAR);
        var replayedOriginal = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.OVERNIGHT, "fixture-cross-session",
                ORIGINAL, REGULAR, trace(observed, 3603, null)), REGULAR);
        assertTrue(evaluate(afterClose, cut(3613), List.of(replayedOriginal), Duration.ofMinutes(5)).eligible());
        var nativeOnly = evaluate(afterClose, cut(3613), List.of(original), Duration.ofMinutes(5));
        assertTrue(nativeOnly.eligible(), () -> "Same-session correction and artificial overnight replay succeeded. "
                + "Post-close CURRENT rejected. Post-close OVERNIGHT with only native original: "
                + nativeOnly.reason() + " " + nativeOnly.revision() + ", sameSubject="
                + afterClose.claim().revision().sameSubject(original.claim().revision()));
    }

    @Test
    void oneEditionCanBeViewedInDifferentRolesWithoutChangingSourceAgeOrInventingAuthority() {
        var original = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-one-source",
                ORIGINAL, REGULAR, trace(START, 4, null)), REGULAR);
        var overnight = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.OVERNIGHT, "fixture-one-source",
                ORIGINAL, REGULAR, trace(START, 3610, null)), REGULAR);
        assertNotEquals(original.role(), overnight.role());
        assertEquals(original.claim().revision(), overnight.claim().revision());
        assertEquals(original.temporal().valid(), overnight.temporal().valid());
        assertEquals(RevisionRules.Status.DUPLICATE_DELIVERY, RevisionRules.evaluate(qualified(overnight), List.of(qualified(original)), Set.of()));
        var requested = cut(3620);
        var role = Observation.Role.OVERNIGHT;
        var projection = MarketContext.view(original, role);
        assertEquals(original.claim().revision(), projection.claim().revision());
        assertEquals(instant(original, PROVIDER_OBSERVATION), instant(projection, PROVIDER_OBSERVATION));
        assertEquals(Eligibility.Reason.STALE, evaluate(original, requested, List.of(), Duration.ofMinutes(10), role, true).reason());
        assertTrue(evaluate(original, requested, List.of(), Duration.ofHours(2), role, true).eligible());
        assertEquals(Eligibility.Reason.ENTITLEMENT_DENIED,
                evaluate(original, requested, List.of(), Duration.ofHours(2), role, false).reason());
        assertEquals(Eligibility.Reason.TEMPORAL,
                evaluate(overnight, requested, List.of(), Duration.ofHours(2), CURRENT_MARKET, true).reason());
        assertThrows(IllegalArgumentException.class, () -> MarketContext.view(original, Observation.Role.LAST_VERIFIED_CLOSE));
    }

    @Test
    void conflictsAndBindingChangesDoNotTurnIntoContextDuplicates() {
        var original = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-bound",
                ORIGINAL, REGULAR, trace(START, 4, null)), REGULAR);
        var conflicting = mapped(sample(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Optional.empty(), Category.QUOTE,
                Use.OVERNIGHT, "fixture-bound", ORIGINAL, REGULAR, trace(START, 3610, null), Optional.of(PRICE.add(BigDecimal.ONE)),
                Observation.Coverage.OBSERVED, Optional.empty(), Optional.empty()), REGULAR);
        assertEquals(RevisionRules.Status.CONFLICT, RevisionRules.evaluate(qualified(conflicting), List.of(qualified(original)), Set.of()));

        var venue = INDEX.venue();
        var rebinding = new Instrument(INDEX.id(), venue, "fixture-calendar-v2", Basis.CASH_INDEX, INDEX_POINTS,
                Optional.empty(), INDEX.identityEvidence());
        var updatedCalendar = new GlobalSession(REGULAR.id(), venue, rebinding.calendarVersion(), NY,
                REGULAR.sessionDate(), REGULAR.segment(), REGULAR.window());
        var sample = quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-bound",
                ORIGINAL, updatedCalendar, trace(START, 4, null));
        assertEquals(SESSION_MISMATCH, mapper(updatedCalendar).map(sample).disposition());
        var newBinding = new GlobalMarketOfflineMapper(GLOBAL, Map.of(INDEX.id(), rebinding),
                Map.of(updatedCalendar.id(), updatedCalendar));
        var changed = newBinding.map(sample).normalized().orElseThrow().observation();
        assertFalse(changed.claim().revision().sameSubject(original.claim().revision()));
        var differentBasis = new Instrument(INDEX.id(), venue, INDEX.calendarVersion(), Basis.FUTURES_CONTRACT,
                INDEX_POINTS, Optional.of(Currency.getInstance("USD")), INDEX.identityEvidence());
        var differentMapper = new GlobalMarketOfflineMapper(GLOBAL, Map.of(INDEX.id(), differentBasis), Map.of(REGULAR.id(), REGULAR));
        var futures = sample(INDEX.id(), differentBasis.basis(), INDEX_POINTS, differentBasis.currency(), Category.QUOTE,
                Use.CURRENT, "fixture-bound", ORIGINAL, REGULAR, trace(START, 4, null), Optional.of(PRICE),
                Observation.Coverage.OBSERVED, Optional.empty(), Optional.empty());
        assertFalse(differentMapper.map(futures).normalized().orElseThrow().observation().claim().revision()
                .sameSubject(original.claim().revision()));
    }

    @Test
    void earlierCutKeepsOriginalAndUnknownPredecessorWithholdsCorrection() {
        var observed = START.plusSeconds(3570);
        var original = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.CURRENT, "fixture-cut",
                ORIGINAL, REGULAR, trace(observed, 3578, null)), REGULAR);
        var edition = new Edition("fixture-fix", Observation.Change.CORRECTION, Optional.of(ORIGINAL.id()));
        var changed = mapped(quote(INDEX.id(), Basis.CASH_INDEX, INDEX_POINTS, Use.OVERNIGHT, "fixture-cut",
                edition, REGULAR, correctionTrace(observed, 3610)), REGULAR);
        var since = instant(changed, AVAILABILITY);
        var before = new Cut(since.minusNanos(1), since.minusNanos(1), TemporalEvidence.Mode.SYNTHETIC,
                TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        var after = cut(3613);
        var role = Observation.Role.HISTORICAL_RESEARCH;
        var age = Duration.ofMinutes(5);
        assertTrue(evaluate(original, before, List.of(changed), age, role, true).eligible());
        assertFalse(evaluate(changed, before, List.of(original), age, role, true).eligible());
        assertEquals(RevisionRules.Status.MISSING_PREDECESSOR, evaluate(changed, after, List.of(), age, role, true)
                .revision().orElseThrow());
        assertTrue(evaluate(changed, after, List.of(original), age, role, true).eligible());
        assertEquals(RevisionRules.Status.SUPERSEDED, evaluate(original, after, List.of(changed), age, role, true)
                .revision().orElseThrow());
    }

    private static GlobalMarketClocks correctionTrace(Instant observed, int receivedAt) {
        return new GlobalMarketClocks(Optional.of(stamp(observed)), Optional.of(stamp(START.plusSeconds(receivedAt - 3))),
                Optional.of(stamp(START.plusSeconds(receivedAt - 2))), Optional.of(stamp(START.plusSeconds(receivedAt - 1))),
                stamp(START.plusSeconds(receivedAt)), stamp(START.plusSeconds(receivedAt + 1)), stamp(START.plusSeconds(receivedAt + 2)));
    }

    private static GlobalSession localSession(String id, LocalDate day) {
        return GlobalSession.fromLocal(id, INDEX.venue(), INDEX.calendarVersion(), NY, day, Segment.REGULAR,
                day.atTime(9, 30), Optional.empty(), day.atTime(16, 0), Optional.empty());
    }

    private static GlobalMarketClocks trace(Instant observed, int receiptOffset, Stamp revision) {
        return new GlobalMarketClocks(Optional.of(stamp(observed)), Optional.ofNullable(revision),
                Optional.of(stamp(observed.plusSeconds(1))), Optional.of(stamp(observed.plusSeconds(2))),
                stamp(START.plusSeconds(receiptOffset)), stamp(START.plusSeconds(receiptOffset + 1)),
                stamp(START.plusSeconds(receiptOffset + 2)));
    }

    private static Instrument instrument(String id) {
        return new Instrument(id, "fixture-venue", "fixture-calendar-v1", Basis.CASH_INDEX, INDEX_POINTS,
                Optional.empty(), "fixture-instrument-proof");
    }

    private static GlobalMarketOfflineMapper mapper(GlobalSession session) {
        return new GlobalMarketOfflineMapper(GLOBAL, Map.of(INDEX.id(), INDEX), Map.of(session.id(), session));
    }

    private static Sample quote(String instrument, Basis basis, Observation.Unit unit, Use use, String event,
            Edition edition, GlobalSession session, GlobalMarketClocks clocks) {
        return sample(instrument, basis, unit, Optional.empty(), Category.QUOTE, use, event, edition,
                session, clocks, Optional.of(PRICE), Observation.Coverage.OBSERVED, Optional.empty(), Optional.empty());
    }

    private static Sample sample(String instrument, Basis basis, Observation.Unit unit, Optional<Currency> currency, Category category,
            Use use, String event, Edition edition, GlobalSession session, GlobalMarketClocks clocks, Optional<BigDecimal> value,
            Observation.Coverage coverage, Optional<Candle> candle, Optional<String> closeEvidence) {
        return new Sample(GLOBAL.id(), SCHEMA, instrument, basis, unit, currency, category, use, event, edition, value,
                coverage, session.id(), session.sessionDate(), candle, closeEvidence, clocks);
    }

    private static Observation mapped(Sample sample, GlobalSession session) {
        var result = mapper(session).map(sample);
        assertEquals(MAPPED, result.disposition());
        return result.normalized().orElseThrow().observation();
    }

    private static Instant instant(Observation fact, TemporalEvidence.Field field) {
        return fact.temporal().clocks().get(field).bounds().orElseThrow().latest();
    }

    private static EvidenceValidator.QualifiedRevision qualified(Observation observation) {
        var policy = privileges(GLOBAL.id(), observation.category());
        return new EvidenceValidator(policy).qualify(observation, GLOBAL,
                scope(GLOBAL.id(), observation.category(), Entitlement.Operation.FINGERPRINT)).revision().orElseThrow();
    }

    private static Eligibility.Decision evaluate(Observation observation, Cut cut, List<Observation> history, Duration age) {
        return evaluate(observation, cut, history, age, observation.role(), true);
    }

    private static Eligibility.Decision evaluate(Observation observation, Cut cut, List<Observation> history, Duration age,
            Observation.Role requested, boolean roleGrant) {
        var scope = scope(GLOBAL.id(), observation.category(), Entitlement.Operation.RESEARCH);
        var grants = new java.util.ArrayList<>(List.of(grant(scope)));
        if (roleGrant) {
            grants.add(grant(MarketContext.scope(scope, requested)));
        }
        var policy = new Entitlement(CLOCK, Set.of(TRUSTED), grants);
        var role = new Eligibility.RolePolicy(Duration.ZERO, Optional.of(age));
        return new Eligibility(policy, Map.of(CURRENT_MARKET, role, Observation.Role.OVERNIGHT, role,
                Observation.Role.LAST_VERIFIED_CLOSE, role, Observation.Role.HISTORICAL_RESEARCH, role))
                .evaluate(qualified(observation), GLOBAL, cut, Entitlement.Request.withoutRetention(scope),
                        history.stream().map(GlobalMarketOfflineTest::qualified).toList(), requested);
    }
}

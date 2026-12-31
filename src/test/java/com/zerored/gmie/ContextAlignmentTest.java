package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.context.ContextModel.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.ContextModel.Calendar;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.integration.MbdcIngress;
import com.zerored.gmie.integration.QfaeInput;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.evidence.Eligibility.RolePolicy;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.evidence.Observation.Coverage;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Normalized;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Use;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.source.global.GlobalSession.Segment;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ContextAlignmentTest {
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final ZoneId US = ZoneId.of("America/New_York");
    private static final Dataset CALENDAR = dataset("calendar", "fixture-calendar");
    private static final Dataset GLOBAL = dataset("foreign-v2", GlobalMarketOfflineMapper.SCHEMA);
    private static final Dataset DOMESTIC = dataset("domestic-v2", GlobalMarketOfflineMapper.SCHEMA);
    private static final Dataset DOMESTIC_OTHER = dataset("domestic-other-v2", GlobalMarketOfflineMapper.SCHEMA);
    private static final Dataset OTHER = dataset("context", "fixture-context");
    private static final Dataset S2 = dataset("s2", "fixture-analytics");
    private static final Dataset S2_PRIVATE = dataset("s2-private", "fixture-analytics");
    private static final Map<Role, RolePolicy> ROLES = rolePolicies();
    private static final GmieProperties SETTINGS = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 5),
            Set.of(GmieProperties.ResearchWindow.NEXT_SESSION_OPEN, GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);

    private static Optional<MbdcInput.CalendarResult> calendarWithCutoff(MbdcInput.Segment segment, String end) {
        var day = """
                {"evidenceId":"40000000-0000-0000-0000-000000000001","date":"2025-01-03","type":"REGULAR",
                 "start":"%s","end":"%s","sourceReference":"invented-market-calendar","publishedAt":null,
                 "recordedAt":"%s","expiringIndexContractsEnd":%s}
                """.formatted(instant(0),instant(400),instant(-90),end);
        var body = """
                {"status":"COMPLETE","segment":"%s","endDate":"2025-01-03","knownBy":"%s",
                 "sessions":[%s],"coveredDays":[%s]}
                """.formatted(segment,instant(-70),day,day);
        return MbdcInput.calendar(wire(body),segment,"domestic","fixture-india","calendar-v1",CALENDAR,arrival(-65));
    }

    @Test
    void derivativesCutoffMustBelongToAnOpenDerivativeSession() {
        assertTrue(calendarWithCutoff(MbdcInput.Segment.NSE_EQUITY, "\"" + instant(300) + "\"").isEmpty());
        for (int seconds : new int[]{-1,0,401}) {
            assertTrue(calendarWithCutoff(MbdcInput.Segment.NSE_FNO, "\"" + instant(seconds) + "\"").isEmpty());
        }
    }

    @Test
    void expiryAndNonExpiryHaveSeparateEndBoundsAndProofs() {
        var date = LocalDate.of(2025,1,3);
        var first = calendarWithCutoff(MbdcInput.Segment.NSE_FNO,"\"" + instant(300) + "\"").orElseThrow();
        var amended = calendarWithCutoff(MbdcInput.Segment.NSE_FNO,"\"" + instant(400) + "\"").orElseThrow();
        var unknown = calendarWithCutoff(MbdcInput.Segment.NSE_FNO,"null").orElseThrow();
        assertEquals(first.proof().claim(),amended.proof().claim());
        assertNotEquals(first.proof(),amended.proof());
        var expiring = first.indexFutureSession(date,date).orElseThrow().window().orElseThrow();
        assertTrue(expiring.contains(instant(299)));
        assertTrue(expiring.contains(instant(300).minusNanos(1)));
        assertFalse(expiring.contains(instant(300)));
        assertFalse(expiring.contains(instant(300).plusNanos(1)));
        assertTrue(first.indexFutureSession(date,date.plusDays(1)).orElseThrow().window().orElseThrow().contains(instant(300)));
        assertEquals(instant(400),amended.indexFutureSession(date,date).orElseThrow().window().orElseThrow().until());
        assertTrue(unknown.indexFutureSession(date,date).isEmpty());
        assertTrue(first.indexFutureSession(date,date.minusDays(1)).isEmpty());
        assertTrue(first.indexFutureSession(date.plusDays(1),date.plusDays(1)).isEmpty());
        assertTrue(calendarWithCutoff(MbdcInput.Segment.NSE_EQUITY,"null").orElseThrow().indexFutureSession(date,date).isEmpty());
    }

    @Test
    void mbdcWireCalendarTickAndCandleEditionsEnterExactDomesticCuts() {
        var f = new Fixture();
        var sessionId = "40000000-0000-0000-0000-000000000001";
        var day = """
                {"evidenceId":"%s","date":"2025-01-03","type":"SPECIAL","start":"%s","end":"%s",
                 "sourceReference":"invented-market-calendar","publishedAt":null,"recordedAt":"%s","expiringIndexContractsEnd":null}
                """.formatted(sessionId, instant(0), instant(400), instant(-90));
        var calendarJson = """
                {"status":"COMPLETE","segment":"NSE_EQUITY","endDate":"2025-01-03","knownBy":"%s",
                 "sessions":[%s],"coveredDays":[%s]}
                """.formatted(instant(-70), day, day);
        var parsed = MbdcInput.calendar(wire(calendarJson), MbdcInput.Segment.NSE_EQUITY, "domestic", "fixture-india",
                "calendar-v1", CALENDAR, arrival(-65)).orElseThrow();
        f.calendars.add(parsed.calendar());
        f.facts.add(parsed.proof());
        assertTrue(MbdcInput.calendar(wire(calendarJson.replace("COMPLETE", "UNAVAILABLE")), MbdcInput.Segment.NSE_EQUITY,
                "domestic", "fixture-india", "calendar-v1", CALENDAR, arrival(-65)).isEmpty());
        var session = parsed.calendar().sessions().getFirst();
        var nifty = java.util.UUID.fromString("40000000-0000-0000-0000-000000000002");
        var vix = java.util.UUID.fromString("40000000-0000-0000-0000-000000000003");
        var niftyDefinition = f.market(DOMESTIC, session, nifty.toString(), "unused-reference", 5, 7, Use.CURRENT);
        var vixDefinition = f.market(DOMESTIC, session, vix.toString(), "unused-vix-reference", 5, 7, Use.CURRENT);
        var spot = f.authorize(niftyDefinition, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_SPOT, -45);
        var volatility = f.authorize(vixDefinition, DomesticAuthority.Underlying.INDIA_VIX, MarketOrigin.S1_INDIA_VIX, -45);
        var mapper = new GlobalMarketOfflineMapper(DOMESTIC, Map.of(nifty.toString(), spot.instrument(), vix.toString(), volatility.instrument()),
                Map.of(session.id(), session));
        var spotBinding = new MbdcInput.Binding(spot, nifty, 11, MbdcInput.Segment.NSE_EQUITY, session);
        var vixBinding = new MbdcInput.Binding(volatility, vix, 12, MbdcInput.Segment.NSE_EQUITY, session);
        var tick = """
                {"instrumentToken":11,"lastPrice":101.23,"exchangeTimestamp":"%s","systemIngressTimestamp":"%s","timestampSource":"EXCHANGE_WIRE"}
                """.formatted(instant(31), instant(32));
        var original = envelope(nifty, 11, "TICK_NORMALIZED", instant(34), 11, tick);
        for (var lane : List.of(MbdcInput.DeliveryLane.HISTORICAL_REPLAY, MbdcInput.DeliveryLane.LEGACY)) {
            var replay = new MbdcInput.Delivery(lane, "KITE", "marketdata.ticks.normalized", nifty.toString(), 0, 10);
            assertEquals(MbdcInput.State.INCOMPATIBLE,
                    MbdcInput.acceptedFixture(wire(original), replay, spotBinding, arrival(40), mapper, Optional.empty()).state());
        }
        var delivery = new MbdcInput.Delivery(MbdcInput.DeliveryLane.ACCEPTED_STREAM_FIXTURE, "KITE",
                "marketdata.ticks.normalized", nifty.toString(), 0, 10);
        var quote = MbdcInput.acceptedFixture(wire(original), delivery, spotBinding, arrival(40), mapper, Optional.empty());
        assertEquals(MbdcInput.State.QUALIFIED_FIXTURE, quote.state());
        f.facts.add(quote.fact().orElseThrow());
        f.recipes.add(quote.recipe("mbdc-spot", spot));
        var vixWire = envelope(vix, 12, "TICK_NORMALIZED", instant(34), 12,
                tick.replace("101.23", "14.21").replace("Token\":11", "Token\":12"));
        var vixQuote = MbdcInput.market(wire(vixWire), "marketdata.ticks.normalized", vixBinding, arrival(40), mapper, Optional.empty());
        var authenticated = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID();
        var listener = new MbdcIngress(java.time.Clock.fixed(instant(45), ZoneOffset.UTC),
                List.of(new MbdcIngress.Grant(MbdcIngress.digest(authenticated), Set.of(nifty, vix), Set.of(delivery.topic()),
                        instant(0), instant(50))), Map.of(nifty, spotBinding, vix, vixBinding), mapper);
        var vixDelivery = new MbdcInput.Delivery(delivery.lane(), delivery.provider(), delivery.topic(), vix.toString(), 0, 11);
        assertEquals(quote.fact(), listener.receive(authenticated, wire(original), delivery, nifty, arrival(40), Optional.empty())
                .market().orElseThrow().fact());
        assertEquals(vixQuote.fact(), listener.receive(authenticated, wire(vixWire), vixDelivery, vix, arrival(40), Optional.empty())
                .market().orElseThrow().fact());
        assertEquals(MbdcIngress.Status.UNAUTHORIZED,
                listener.receive(authenticated + "wrong", wire(original), delivery, nifty, arrival(40), Optional.empty()).status());
        var replay = new MbdcInput.Delivery(MbdcInput.DeliveryLane.HISTORICAL_REPLAY, "KITE", delivery.topic(), nifty.toString(), 0, 10);
        assertEquals(MbdcIngress.Status.OUTSIDE_SCOPE,
                listener.receive(authenticated, wire(original), replay, nifty, arrival(40), Optional.empty()).status());
        assertEquals(MbdcInput.State.INCOMPATIBLE,
                listener.receive(authenticated, wire(vixWire), delivery, nifty, arrival(40), Optional.empty()).market().orElseThrow().state());
        f.facts.add(vixQuote.fact().orElseThrow());
        f.recipes.add(vixQuote.recipe("mbdc-vix", volatility));
        assertThrows(IllegalArgumentException.class, () -> vixQuote.recipe("bad-spot", spot));
        assertEquals(MbdcInput.State.INCOMPATIBLE, MbdcInput.market(wire(vixWire), "marketdata.ticks.normalized",
                spotBinding, arrival(40), mapper, Optional.empty()).state());
        assertEquals(MbdcInput.State.MISSING_SOURCE_CLOCK, MbdcInput.market(wire(original.replace("EXCHANGE_WIRE", "LAST_TRADED_FALLBACK")),
                "marketdata.ticks.normalized", spotBinding, arrival(40), mapper, Optional.empty()).state());
        assertEquals(State.TEMPORAL, cell(f.at(42), "mbdc-spot").state());
        assertEquals(State.QUALIFIED, cell(f.at(45), "mbdc-spot").state());
        assertEquals(State.QUALIFIED, cell(f.at(45), "mbdc-vix").state());

        var baseBar = candle(61, "103");
        var laterBar = candle(69, "104");
        var candle = MbdcInput.market(wire(envelope(nifty, 11, "CANDLE_ONE_MINUTE", instant(63), 13, baseBar)),
                "marketdata.candles.1m", spotBinding, arrival(65), mapper, Optional.empty());
        assertEquals(MbdcInput.State.QUALIFIED_FIXTURE, candle.state());
        var correctionPayload = """
                {"correctionId":"40000000-0000-0000-0000-000000000005","instrumentToken":11,
                 "bucketStartTime":"%s","timeFrame":"ONE_MINUTE","correctionSequence":1,
                 "appliedAt":"%s","originalCandle":%s,"correctedCandle":%s}
                """.formatted(instant(0), instant(70), baseBar, laterBar);
        var correctionWire = wire(envelope(nifty, 11, "CANDLE_CORRECTED", instant(71), 14, correctionPayload));
        assertEquals(MbdcInput.State.INCOMPATIBLE, MbdcInput.market(correctionWire, "marketdata.candles.corrected",
                spotBinding, arrival(75), mapper, Optional.empty()).state());
        var corrected = MbdcInput.market(correctionWire, "marketdata.candles.corrected", spotBinding, arrival(75), mapper, Optional.of(candle));
        assertEquals(MbdcInput.State.QUALIFIED_FIXTURE, corrected.state());
        var first = candle.fact().orElseThrow();
        var latest = corrected.fact().orElseThrow();
        f.facts.addAll(List.of(first, latest));
        var recipe = corrected.recipe("mbdc-candle", spot);
        f.recipes.add(new Recipe(recipe.key(), recipe.role(), recipe.description(), List.of(pointer(first), pointer(latest)), Optional.empty()));
        assertEquals(first.claim().revision(), cell(f.at(70), "mbdc-candle").evidence().orElseThrow().fact().claim().revision());
        assertEquals(latest.claim().revision(), cell(f.at(80), "mbdc-candle").evidence().orElseThrow().fact().claim().revision());
        assertEquals(Optional.of(first.claim().revision()), latest.claim().predecessor());
    }

    private static String candle(long generated, String close) {
        return """
                {"instrumentToken":11,"bucketStartTime":"%s","bucketEndTime":"%s","timeFrame":"ONE_MINUTE","open":101,"high":105,
                 "low":100,"close":%s,"volume":112,"openInterest":null,"tickCount":4,"isClosed":true,
                 "isSynthetic":false,"generatedAt":"%s"}
                """.formatted(instant(0), instant(60), close, instant(generated));
    }

    private static String envelope(java.util.UUID canonical, long token, String type, Instant published, int event, String payload) {
        return """
                {"metadata":{"eventId":"50000000-0000-0000-0000-%012d","eventType":"%s","schemaVersion":1,
                 "canonicalInstrumentId":"%s","instrumentToken":%d,"timestamp":"%s"},"payload":%s}
                """.formatted(event, type, canonical, token, published, payload);
    }

    private static MbdcInput.Arrival arrival(long received) {
        return new MbdcInput.Arrival("invented-mbdc-delivery", instant(received), instant(received), instant(received + 1), instant(received + 2));
    }

    private static byte[] wire(String json) { return json.getBytes(java.nio.charset.StandardCharsets.UTF_8); }

    @Test
    void closedAndOpenMarketsUseIndependentClocksAndExactBoundaries() {
        var f = new Fixture();
        var indian = regular("india", INDIA, 50, 150);
        var foreign = regular("foreign", US, -100, 40);
        f.calendar("domestic", indian);
        f.calendar("foreign", foreign);
        var trade = f.market(GLOBAL, foreign, "fixture-us-index", "trade", -10, -5, Use.CURRENT);
        f.recipe("current", trade, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.recipe("overnight", trade, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT);
        var precut = f.at(10);
        assertEquals(MarketState.CLOSED, precut.domestic().calendar().marketState());
        assertEquals(HorizonFit.BEFORE_TARGET, precut.domestic().fit());
        var current = cell(precut, "current");
        assertEquals(State.QUALIFIED, current.state());
        assertEquals(MarketState.OPEN, current.alignment().source().orElseThrow().marketState());
        assertEquals(SessionRelation.BEFORE_TARGET, current.alignment().relationship());
        assertEquals(State.QUALIFIED, cell(f.at(39), "current").state());
        assertEquals(State.SESSION_CLOSED, cell(f.at(40), "current").state());
        var after = f.at(50);
        assertEquals(indian, after.domestic().calendar().active().orElseThrow());
        var carry = cell(after, "overnight");
        assertEquals(MarketState.CLOSED, carry.alignment().source().orElseThrow().marketState());
        assertEquals(Duration.ofSeconds(60), carry.age().orElseThrow().sourceAge());
        assertEquals(current.evidence().orElseThrow().lineage(), carry.evidence().orElseThrow().lineage());
        assertEquals(HorizonFit.REACHES_OR_CROSSES_CLOSE, f.at(100).domestic().fit());
        assertTrue(f.at(150).domestic().calendar().active().isEmpty());
    }

    @Test
    void previousOfficialCloseAndNewAsianQuoteKeepTheirOwnProviderTimes() {
        var f = new Fixture();
        var us = regular("america", US, -200, -100);
        var asia = regular("asia", ZoneId.of("Asia/Tokyo"), -25, 300);
        f.calendar("domestic", regular("india", INDIA, 50, 600));
        f.calendar("america", us);
        f.calendar("asia", asia);
        var close = f.market(GLOBAL, us, "fixture-us-index", "official", -100, -97, Use.VERIFIED_CLOSE);
        var quote = f.market(GLOBAL, asia, "fixture-asia-index", "trade", 12, 14, Use.CURRENT);
        f.recipe("us-close", close, "america", MarketOrigin.EXTERNAL, Role.LAST_VERIFIED_CLOSE);
        f.recipe("asia-live", quote, "asia", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.recipe("fake-close", quote, "asia", MarketOrigin.EXTERNAL, Role.LAST_VERIFIED_CLOSE);
        var first = cell(f.at(5), "us-close");
        var result = f.at(25);
        var verified = cell(result, "us-close");
        var active = cell(result, "asia-live");
        assertEquals(Duration.ofSeconds(125), verified.age().orElseThrow().sourceAge());
        assertEquals(Duration.ofSeconds(13), active.age().orElseThrow().sourceAge());
        assertEquals(Observation.PriceBasis.VERIFIED_CLOSE, ((Observation.MarketValue) verified.evidence().orElseThrow()
                .fact().value().orElseThrow()).basis());
        assertEquals(first.evidence(), verified.evidence());
        assertEquals(close.observation().claim().revision(), verified.evidence().orElseThrow().lineage().getLast().reference());
        assertNotEquals(verified.version(), active.version());
        assertEquals(State.UNSUPPORTED_ROLE, cell(result, "fake-close").state());
    }

    @Test
    void weekendIndianHolidayAndSpecialSessionUseTheSuppliedCalendar() {
        var f = new Fixture();
        var monday = 3L * 86_400;
        var weekend = new GlobalSession("closed-date", "india", "calendar-v1", INDIA,
                LocalDate.ofInstant(instant(86_400), INDIA), Segment.CLOSED, Optional.empty());
        var holiday = new GlobalSession("holiday", "india", "calendar-v1", INDIA,
                LocalDate.ofInstant(instant(172_800), INDIA), Segment.CLOSED, Optional.empty());
        var special = session("india-special", "india", INDIA, monday, monday + 900, Segment.SPECIAL);
        f.calendar("domestic", -500, monday + 1800, -300, weekend, holiday, special);
        var foreign = regular("foreign", US, 172_700, 173_700);
        f.calendar("foreign", 172_500, 174_000, -300, foreign);
        var active = f.market(GLOBAL, foreign, "fixture-index", "holiday-trade", 172_790, 172_794, Use.CURRENT);
        f.recipe("external", active, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.schedule("weekend", 86_410, 86_800);
        assertEquals(State.QUALIFIED, cell(f.at(86_500), "weekend").state());
        assertEquals(special, cell(f.at(86_500), "weekend").alignment().target().orElseThrow());
        var onHoliday = f.at(172_800);
        assertEquals(MarketState.CLOSED, onHoliday.domestic().calendar().marketState());
        assertEquals(State.QUALIFIED, cell(onHoliday, "external").state());
        assertEquals(special, onHoliday.domestic().session().orElseThrow());
        assertEquals(Segment.SPECIAL, f.at(monday).domestic().calendar().active().orElseThrow().segment());
    }

    @Test
    void foreignHolidayAndDomesticPreMarketAndAfterHoursDoNotBecomeRegularSessions() {
        var f = new Fixture();
        var holiday = new GlobalSession("holiday", "foreign", "calendar-v1", US,
                LocalDate.ofInstant(instant(12), US), Segment.CLOSED, Optional.empty());
        var before = regular("foreign", US, -90_000, -89_950);
        var pre = session("pre", "india", INDIA, -60, 0, Segment.PRE_MARKET);
        var cash = session("cash", "india", INDIA, 0, 45, Segment.REGULAR);
        var post = session("post", "india", INDIA, 45, 85, Segment.AFTER_HOURS);
        f.calendar("domestic", pre, cash, post);
        f.calendar("foreign", -95_000, 1_000, -300, before, holiday);
        var carry = f.market(GLOBAL, before, "fixture-index", "previous", -89_980, -89_977, Use.CURRENT);
        f.recipe("carry", carry, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT);
        assertEquals(Segment.PRE_MARKET, f.at(-1).domestic().calendar().active().orElseThrow().segment());
        assertEquals(cash, f.at(0).domestic().calendar().active().orElseThrow());
        var closed = cell(f.at(12), "carry");
        assertEquals(State.QUALIFIED, closed.state());
        assertEquals(MarketState.CLOSED, closed.alignment().source().orElseThrow().marketState());
        assertEquals(Segment.AFTER_HOURS, f.at(45).domestic().calendar().active().orElseThrow().segment());
        assertTrue(f.at(45).domestic().session().isEmpty());
    }

    @Test
    void overnightSourceCanCrossMidnightAndDstFoldRequiresExplicitOffset() {
        var f = new Fixture();
        var cross = session("midnight", "fx", ZoneOffset.UTC, -52_000, -49_000, Segment.REGULAR);
        assertNotEquals(LocalDate.ofInstant(cross.window().orElseThrow().from(), ZoneOffset.UTC),
                LocalDate.ofInstant(cross.window().orElseThrow().until(), ZoneOffset.UTC));
        f.calendar("foreign", -60_000, -46_000, -65_000, cross);
        var trade = f.market(GLOBAL, cross, "fixture-cross-midnight", "trade", -50_000, -49_997, Use.CURRENT);
        f.recipe("cross", trade, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        assertEquals(State.QUALIFIED, cell(f.at(-49_991), "cross").state());

        var date = LocalDate.of(2025, 11, 2);
        var fold = LocalDateTime.of(2025, 11, 2, 1, 30);
        assertThrows(IllegalArgumentException.class, () -> GlobalSession.fromLocal("fold", "us", "v1", US, date, Segment.SPECIAL,
                fold, Optional.empty(), fold.plusHours(1), Optional.empty()));
        var explicit = GlobalSession.fromLocal("fold", "us", "v1", US, date, Segment.SPECIAL,
                fold, Optional.of(ZoneOffset.ofHours(-4)), fold.plusHours(1), Optional.empty());
        assertEquals(Duration.ofHours(2), Duration.between(explicit.window().orElseThrow().from(), explicit.window().orElseThrow().until()));
    }

    @Test
    void missingConflictingOrLaterCalendarCannotInventAlignment() {
        var f = new Fixture();
        var foreign = regular("foreign", US, -100, 200);
        var trade = f.market(GLOBAL, foreign, "fixture-index", "trade", 10, 15, Use.CURRENT);
        f.recipe("external", trade, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        assertEquals(State.QUALIFIED, cell(f.at(25), "external").state());
        assertEquals(State.MISSING, cell(f.at(25), "external").alignment().state());
        f.calendar("foreign", foreign);
        f.calendar("domestic", -500, 1000, 50, regular("india", INDIA, 0, 150));
        assertEquals(State.MISSING, cell(f.at(25), "external").alignment().state());
        assertEquals(State.QUALIFIED, cell(f.at(55), "external").alignment().state());
        f.calendar("domestic", regular("different-coverage", INDIA, 0, 100));
        assertEquals(State.CONFLICT, f.at(55).domestic().calendar().state());
        assertEquals(State.QUALIFIED, cell(f.at(55), "external").state());
    }

    @Test
    void exactNativeMarketBindingRejectsAnIncompatibleInstrumentOrPriceBasis() {
        var f = new Fixture();
        var source = regular("foreign", US, -100, 100);
        f.calendar("foreign", source);
        var sample = f.market(GLOBAL, source, "fixture-index", "trade", 12, 16, Use.CURRENT);
        var other = f.market(GLOBAL, source, "different-instrument", "trade-2", 15, 18, Use.CURRENT);
        f.recipes.add(new Recipe("bad", Role.CURRENT_MARKET, new Market(other.binding(), "foreign", MarketOrigin.EXTERNAL),
                List.of(pointer(sample.observation())), Optional.empty()));
        var fixed = sample.binding();
        var proxy = new GlobalMarketOfflineMapper.Instrument(fixed.instrument().id(), fixed.instrument().venue(),
                fixed.instrument().calendarVersion(), Basis.CONTINUOUS_INDICATOR, Unit.INDEX_POINTS, Optional.empty(), "fixture-contract");
        var proxyBinding = new GlobalMarketOfflineMapper.NativeBinding(proxy, source, fixed.category(), fixed.sourceEvent(), fixed.candle());
        f.recipes.add(new Recipe("proxy", Role.CURRENT_MARKET, new Market(proxyBinding, "foreign", MarketOrigin.EXTERNAL),
                List.of(pointer(sample.observation())), Optional.empty()));
        assertEquals(State.INCOMPATIBLE, cell(f.at(27), "bad").state());
        assertTrue(cell(f.at(27), "bad").evidence().isEmpty());
        assertEquals(State.INCOMPATIBLE, cell(f.at(27), "proxy").state());
    }

    @Test
    void roleAuthorizationAndDuplicateDeliveryPreserveNativeEconomicIdentity() {
        var f = new Fixture();
        var source = regular("foreign", US, -100, 40);
        f.calendar("foreign", source);
        f.calendar("domestic", regular("india", INDIA, 70, 600));
        var sample = f.market(GLOBAL, source, "fixture-index", "trade", 1, 4, Use.CURRENT);
        f.recipe("carry", sample, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT);
        var first = f.at(75);
        f.facts.add(sample.observation());
        assertEquals(first, f.at(75));
        f.deniedRole = Optional.of(Role.OVERNIGHT);
        assertEquals(State.UNAUTHORIZED, cell(f.at(75), "carry").state());
    }

    @Test
    void correctionAndWithdrawalChangeOnlyLaterCutsAndCannotBeForwardFilled() {
        var f = new Fixture();
        var source = regular("foreign", US, -100, 100);
        f.calendar("foreign", source);
        f.calendar("domestic", regular("india", INDIA, 0, 500));
        var original = f.market(GLOBAL, source, "fixture-index", "trade", 4, 8, Use.CURRENT);
        var corrected = f.amend(original.observation(), Change.CORRECTION, 23, 27);
        var withdrawn = f.amend(corrected, Change.WITHDRAWAL, 37, 39);
        f.recipes.add(new Recipe("live", Role.CURRENT_MARKET, new Market(original.binding(), "foreign", MarketOrigin.EXTERNAL),
                List.of(pointer(original.observation()), pointer(corrected), pointer(withdrawn)), Optional.empty()));
        assertEquals(State.TEMPORAL, cell(f.at(5), "live").state());
        var earlier = f.at(20);
        assertEquals(original.observation().claim().revision(), cell(earlier, "live").evidence().orElseThrow().fact().claim().revision());
        assertEquals(corrected.claim().revision(), cell(f.at(32), "live").evidence().orElseThrow().fact().claim().revision());
        assertEquals(2, cell(f.at(32), "live").evidence().orElseThrow().lineage().size());
        var later = cell(f.at(45), "live");
        assertEquals(State.WITHDRAWN, later.state());
        assertTrue(later.evidence().isEmpty());
        assertEquals(earlier, f.at(20));
    }

    @Test
    void coverageChecksDistinguishClosedOutageNoUpdateDelayAndOriginalAge() {
        var f = new Fixture();
        f.calendar("domestic", regular("india", INDIA, 50, 500));
        var open = regular("open", US, 10, 450);
        var closed = regular("past", US, -100, 0);
        f.calendar("source-open", open);
        f.calendar("source-closed", closed);
        var trade = f.market(GLOBAL, closed, "fixture-closed", "closed", -8, -5, Use.CURRENT);
        var older = f.market(GLOBAL, open, "fixture-open", "old", 11, 51, Use.CURRENT);
        var down = f.health("down", Coverage.PROVIDER_UNAVAILABLE, Connection.DISCONNECTED, 41, 11, Optional.empty(), 48);
        var checked = f.healthFor(older, "checked", 65, 11, 12, 62, 67);
        var delayed = f.health("delayed", Coverage.DELAYED, Connection.CONNECTED, 65, 11, Optional.empty(), 67);
        f.recipe("closed", trade, "source-closed", MarketOrigin.EXTERNAL, Role.OVERNIGHT);
        f.recipe("disconnected", older, "source-open", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(down));
        f.recipe("no-update", older, "source-open", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(checked));
        f.recipe("delayed", older, "source-open", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(delayed));
        f.recipe("reference", older, "source-open", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH);
        var result = f.at(80);
        assertEquals(MarketState.CLOSED, cell(result, "closed").alignment().source().orElseThrow().marketState());
        assertEquals(MarketState.OPEN, cell(result, "disconnected").alignment().source().orElseThrow().marketState());
        assertEquals(Connection.DISCONNECTED, cell(result, "disconnected").coverage().health().orElseThrow().connection());
        assertEquals(Coverage.NO_NEW_OBSERVATION, cell(result, "no-update").coverage().health().orElseThrow().coverage());
        assertEquals(instant(65), cell(result, "no-update").coverage().health().orElseThrow().lastSuccessfulCheck().orElseThrow());
        assertEquals(instant(11), cell(result, "no-update").coverage().health().orElseThrow().lastObserved().orElseThrow());
        assertEquals(Coverage.DELAYED, cell(result, "delayed").coverage().health().orElseThrow().coverage());
        assertEquals(State.STALE, cell(result, "delayed").state());
        assertTrue(cell(result, "delayed").evidence().isEmpty());
        assertEquals(State.MISSING, cell(result, "reference").coverage().state());
        assertEquals(Duration.ofSeconds(69), cell(result, "reference").age().orElseThrow().sourceAge());
        assertEquals(Duration.ofSeconds(29), cell(result, "reference").age().orElseThrow().availableAge());
    }

    @Test
    void dateOnlyObservationAndAbsentValueStayDistinctFromStaleOrZero() {
        var f = new Fixture();
        var source = regular("foreign", US, -80, 300);
        f.calendar("foreign", source);
        var sample = f.market(GLOBAL, source, "fixture-index", "trade", 10, 21, Use.CURRENT);
        var observation = sample.observation();
        var dateOnly = Stamp.date(source.sessionDate(), Optional.of(source.zone()), TemporalEvidence.Origin.SYNTHETIC, "day-only");
        f.replace(observation, time(observation, clock(observation.temporal(), Field.PROVIDER_OBSERVATION, dateOnly)));
        f.recipe("imprecise", sample, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.recipes.add(new Recipe("missing", Role.MACRO_BACKGROUND, Basic.MACRO, List.of(), Optional.empty()));
        var result = f.at(32);
        assertEquals(State.PRECISION, cell(result, "imprecise").state());
        assertEquals(State.MISSING, cell(result, "missing").state());
        assertTrue(cell(result, "imprecise").evidence().isEmpty());
        assertTrue(cell(result, "missing").evidence().isEmpty());
    }

    @Test
    void delayedReportAndPastScheduledTimeCannotBecomeExecutionOrActual() {
        var f = new Fixture();
        f.calendar("domestic", regular("india", INDIA, 10, 300));
        f.schedule("announcement", 5, 15);
        var report = new Institutional("MARKET_AGGREGATE", "marketwide-flow", LocalDate.of(2025, 1, 2), ReportStage.PROVISIONAL);
        var fact = f.fact(OTHER, Category.DELAYED_REPORT, Role.DELAYED_INSTITUTIONAL, "report", report.version(),
                new Observation.ReportValue(report.series(), report.period(), BigDecimal.TEN, Unit.INR_CRORE), 30);
        f.recipes.add(new Recipe("daily", Role.DELAYED_INSTITUTIONAL, report, List.of(pointer(fact)), Optional.empty()));
        f.recipes.add(new Recipe("intraday", Role.CURRENT_MARKET, report, List.of(pointer(fact)), Optional.empty()));
        assertEquals(State.TEMPORAL, cell(f.at(25), "daily").state());
        var result = f.at(40);
        assertInstanceOf(Observation.ScheduleReference.class, cell(result, "announcement").evidence().orElseThrow().fact().value().orElseThrow());
        assertInstanceOf(Observation.ReportValue.class, cell(result, "daily").evidence().orElseThrow().fact().value().orElseThrow());
        assertEquals(State.UNSUPPORTED_ROLE, cell(result, "intraday").state());
        assertEquals(report.period(), ((Institutional) cell(result, "daily").description().orElseThrow()).period());
    }

    @Test
    void preOpeningAndLaterS1CorrectionCannotCrossConsumerCutoffAndVixStaysScoped() {
        var f = new Fixture();
        var indian = regular("india", INDIA, 50, 200);
        f.calendar("domestic", indian);
        var nifty = f.market(DOMESTIC, indian, "NIFTY-FIXTURE", "open", 50, 55, Use.CURRENT);
        var corrected = f.amend(nifty.observation(), Change.CORRECTION, 69, 74);
        var vix = f.market(DOMESTIC, indian, "INDIA-VIX-FIXTURE", "vix", 52, 57, Use.CURRENT);
        f.authorize(nifty, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_SPOT, -200);
        f.authorize(vix, DomesticAuthority.Underlying.INDIA_VIX, MarketOrigin.S1_INDIA_VIX, -200);
        f.recipes.add(new Recipe("spot", Role.CURRENT_MARKET, new Market(nifty.binding(), "domestic", MarketOrigin.S1_NIFTY_SPOT),
                List.of(pointer(nifty.observation()), pointer(corrected)), Optional.empty()));
        f.recipe("vix", vix, "domestic", MarketOrigin.S1_INDIA_VIX, Role.CURRENT_MARKET);
        assertEquals(State.TEMPORAL, cell(f.at(49), "spot").state());
        assertTrue(cell(f.at(50), "spot").evidence().isEmpty());
        assertTrue(cell(f.at(56), "spot").evidence().isEmpty());
        assertEquals(nifty.observation().claim().revision(), cell(f.at(65), "spot").evidence().orElseThrow().fact().claim().revision());
        assertEquals(corrected.claim().revision(), cell(f.at(80), "spot").evidence().orElseThrow().fact().claim().revision());
        assertEquals(MarketOrigin.S1_INDIA_VIX, ((Market) cell(f.at(65), "vix").description().orElseThrow()).origin());
        assertThrows(IllegalArgumentException.class, () -> f.recipe("BANK-NIFTY", nifty, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET));
    }

    @Test
    void optionalS2ComputedLaterOrPrivateCannotInvalidateExternalEvidence() {
        var f = new Fixture();
        var foreign = regular("foreign", US, -40, 300);
        f.calendar("foreign", foreign);
        f.calendar("domestic", regular("india", INDIA, 20, 500));
        var price = f.market(GLOBAL, foreign, "fixture-index", "trade", 27, 30, Use.CURRENT);
        f.recipe("external", price, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        var index = f.market(DOMESTIC, regular("india", INDIA, 20, 500), "NIFTY", "reference", 28, 30, Use.CURRENT);
        var authority = f.authorize(index, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_SPOT, -200);
        var released = new Analytics(Access.RELEASED_FIXTURE, Measure.IMPLIED_VOLATILITY, "iv-context", "NIFTY", Unit.PERCENT,
                instant(42), instant(52), "fixture-calc", Optional.of(authority.reference()));
        var fact = f.fact(S2, Category.ECONOMIC, Role.MACRO_BACKGROUND, "summary", released.version(),
                new Observation.EconomicValue(released.definition(), LocalDate.of(2025, 1, 3), BigDecimal.TEN, released.unit()), 60);
        var times = clock(fact.temporal(), Field.PROVIDER_OBSERVATION, stamp(released.observedThrough()));
        times = clock(times, Field.PROVIDER_UPDATE, stamp(released.computedAt()));
        times = clock(times, Field.CONSUMER_DURABLE, stamp(instant(65)));
        f.replace(fact, time(fact, times));
        f.recipes.add(QfaeInput.summary("s2", released, authority, List.of(pointer(fact))));
        var privateInput = new Analytics(Access.PRIVATE, Measure.OPEN_INTEREST, "private-oi", "NIFTY", Unit.COUNT,
                instant(42), instant(52), "private-def");
        var privateFact = f.fact(S2_PRIVATE, Category.ECONOMIC, Role.MACRO_BACKGROUND, "private-summary", privateInput.version(),
                new Observation.EconomicValue(privateInput.definition(), LocalDate.of(2025, 1, 3), BigDecimal.TEN, privateInput.unit()), 49);
        f.recipes.add(new Recipe("private", Role.MACRO_BACKGROUND, privateInput, List.of(pointer(privateFact)), Optional.empty()));
        var missing = new Analytics(Access.UNAVAILABLE, Measure.LIQUIDITY, "missing-liquidity", "NIFTY", Unit.COUNT,
                instant(42), instant(52), "missing-def", Optional.of(authority.reference()));
        f.recipes.add(QfaeInput.summary("unavailable", missing, authority, List.of()));
        var early = f.at(50);
        assertEquals(State.QUALIFIED, cell(early, "external").state());
        assertEquals(State.TEMPORAL, cell(early, "s2").state());
        assertEquals(State.UNAUTHORIZED, cell(early, "private").state());
        assertEquals(State.MISSING, cell(early, "unavailable").state());
        assertEquals(State.TEMPORAL, cell(f.at(64), "s2").state());
        assertEquals(State.QUALIFIED, cell(f.at(70), "s2").state());
        assertEquals(Duration.ofSeconds(28), cell(f.at(70), "s2").age().orElseThrow().sourceAge());
        assertTrue(cell(f.at(70), "private").description().isEmpty());
        f.recipes.add(new Recipe("aliased-private", Role.MACRO_BACKGROUND, Basic.MACRO, List.of(pointer(privateFact)), Optional.empty()));
        assertThrows(IllegalArgumentException.class, f::policy);
    }

    @Test
    void exactManifestIdentityExcludesAttemptsAndHorizonsDoNotControlFreshness() {
        var f = new Fixture();
        var source = regular("foreign", US, -100, 20);
        var target = regular("india", INDIA, 50, 500);
        f.calendar("foreign", source);
        f.calendar("domestic", target, session("next", "india", INDIA, 700, 900, Segment.REGULAR));
        var market = f.market(GLOBAL, source, "fixture-index", "trade", -12, -3, Use.CURRENT);
        f.recipe("overnight", market, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT);
        var engine = f.engine();
        var now = new ContextModel.Request("one", cut(100), new EventModel.Forecast(1), Optional.empty());
        var another = new ContextModel.Request("another", cut(100), new EventModel.Forecast(1), Optional.empty());
        var longer = new ContextModel.Request("longer", cut(100), new EventModel.Forecast(5), Optional.empty());
        assertEquals(engine.evaluate(now).manifest(), engine.evaluate(another).manifest());
        assertNotEquals(engine.evaluate(now).attempt(), engine.evaluate(another).attempt());
        assertNotEquals(engine.evaluate(now).manifest().id(), engine.evaluate(longer).manifest().id());
        assertEquals(cell(engine.evaluate(now).manifest(), "overnight"), cell(engine.evaluate(longer).manifest(), "overnight"));
        assertEquals(Duration.ofSeconds(112), cell(engine.evaluate(now).manifest(), "overnight").age().orElseThrow().sourceAge());
        var next = new ContextModel.Request("next", cut(100), new EventModel.Research(GmieProperties.ResearchWindow.NEXT_SESSION_OPEN),
                Optional.empty());
        assertEquals("next", engine.evaluate(next).manifest().domestic().session().orElseThrow().id());
        assertThrows(IllegalArgumentException.class, () -> engine.evaluate(new ContextModel.Request("invalid", cut(100),
                new EventModel.Forecast(2), Optional.empty())));
        assertThrows(IllegalArgumentException.class, () -> new MarketContextEngine(
                new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(GmieProperties.Provider.UPSTOX), List.of(1),
                        Set.of(), null, null), f.policy(), List.of(), Optional.empty()));
    }

    @Test
    void aGrantExpiringDuringRecheckWithholdsOnlyItsSupportingFact() {
        var f = new Fixture();
        var source = regular("foreign", US, -30, 200);
        var market = f.market(GLOBAL, source, "fixture-index", "trade", 12, 16, Use.CURRENT);
        f.recipe("external", market, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.schedule("calendar", 10, 80);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var allowedCalls = new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE);
        f.marketGrantClock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
            @Override public Instant instant() {
                return ContextAlignmentTest.instant(calls.incrementAndGet() <= allowedCalls.get() ? 500_000 : 700_000);
            }
        };
        var engine = f.engine();
        var request = new ContextModel.Request("reauthorize", cut(50), new EventModel.Forecast(1), Optional.empty());
        assertEquals(State.QUALIFIED, cell(engine.evaluate(request).manifest(), "external").state());
        int onePass = calls.get() / 2;
        assertTrue(onePass > 0);
        assertEquals(0, calls.get() % 2);
        allowedCalls.set(onePass);
        calls.set(0);
        var result = engine.evaluate(request).manifest();
        assertEquals(State.SUPPORT_CHANGED, cell(result, "external").state());
        assertTrue(cell(result, "external").evidence().isEmpty());
        assertEquals(State.QUALIFIED, cell(result, "calendar").state());
    }

    @Test
    void reviewP101IndiaVixCannotBeRelabeledAsNiftySpot() {
        assertRejectedSpot("INDIA-VIX-FIXTURE");
    }

    @Test
    void reviewP101ArbitraryCashIndexCannotBeRelabeledAsNiftySpot() {
        assertRejectedSpot("OTHER-INDEX-FIXTURE");
    }

    private static void assertRejectedSpot(String nativeInstrument) {
        var f = new Fixture();
        var indian = regular("india", INDIA, 0, 200);
        f.calendar("domestic", indian);
        var result = f.market(DOMESTIC, indian, nativeInstrument, "native-spot", 40, 42, Use.CURRENT);
        f.recipe("declared-spot", result, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        var cell = cell(f.at(70), "declared-spot");
        assertNotEquals(State.QUALIFIED, cell.state(), () -> "Cell qualified as S1_NIFTY_SPOT for " + nativeInstrument);
        assertTrue(cell.evidence().isEmpty());
    }

    @Test
    void reviewP102KnownObservationContradictsSameScopeNoUpdate() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 200);
        f.calendar("foreign", source);
        var market = f.market(GLOBAL, source, "fixture-index", "known-update", 40, 42, Use.CURRENT);
        var proof = f.healthFor(market, "no-update", 65, 11, 12, 62, 67);
        f.recipe("live", market, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(proof));
        var result = cell(f.at(70), "live");
        assertEquals(State.QUALIFIED, result.state());
        assertEquals(Duration.ofSeconds(30), result.age().orElseThrow().sourceAge());
        assertEquals(State.CONFLICT, result.coverage().state(),
                () -> "Coverage was " + result.coverage().health().map(Health::coverage).orElse(Coverage.UNKNOWN));
        assertTrue(result.coverage().health().isEmpty());
    }

    @Test
    void domesticAuthorityBindsDatasetVenueNativeDefinitionAndExactRole() {
        var f = new Fixture();
        var india = regular("india", INDIA, 0, 200);
        var otherVenue = regular("other-venue", INDIA, 0, 200);
        f.calendar("domestic", india);
        var spot = f.market(DOMESTIC, india, "NIFTY-FIXTURE", "spot", 40, 42, Use.CURRENT);
        var vix = f.market(DOMESTIC, india, "INDIA-VIX-FIXTURE", "vix", 40, 42, Use.CURRENT);
        var future = f.market(DOMESTIC, india, "NIFTY-FUTURE-FIXTURE", "future", 40, 42, Use.CURRENT, Basis.FUTURES_CONTRACT);
        var unrelated = f.market(DOMESTIC, india, "UNRELATED-FUTURE", "other", 40, 42, Use.CURRENT, Basis.FUTURES_CONTRACT);
        var wrongDataset = f.market(DOMESTIC_OTHER, india, "NIFTY-FIXTURE", "copy", 40, 42, Use.CURRENT);
        var wrongVenue = f.market(DOMESTIC, otherVenue, "NIFTY-FIXTURE", "wrong-venue", 40, 42, Use.CURRENT);
        var spotAuthority = f.authorize(spot, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_SPOT, -200);
        f.authorize(vix, DomesticAuthority.Underlying.INDIA_VIX, MarketOrigin.S1_INDIA_VIX, -200);
        f.authorize(future, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_FUTURES, -200);
        f.recipe("spot", spot, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        f.recipe("spot-as-vix", spot, "domestic", MarketOrigin.S1_INDIA_VIX, Role.CURRENT_MARKET);
        f.recipe("vix-as-spot", vix, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        f.recipe("vix", vix, "domestic", MarketOrigin.S1_INDIA_VIX, Role.CURRENT_MARKET);
        f.recipe("future", future, "domestic", MarketOrigin.S1_NIFTY_FUTURES, Role.CURRENT_MARKET);
        f.recipe("unrelated", unrelated, "domestic", MarketOrigin.S1_NIFTY_FUTURES, Role.CURRENT_MARKET);
        f.recipe("wrong-dataset", wrongDataset, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        f.recipe("wrong-venue", wrongVenue, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        var external = f.market(GLOBAL, otherVenue, "external-index", "external", 40, 42, Use.CURRENT);
        f.recipe("external", external, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        var manifest = f.at(70);
        for (var key : List.of("spot", "vix", "future", "external")) assertEquals(State.QUALIFIED, cell(manifest, key).state(), key);
        for (var key : List.of("spot-as-vix", "vix-as-spot", "wrong-dataset", "wrong-venue")) {
            assertEquals(State.INCOMPATIBLE, cell(manifest, key).state(), key);
            assertTrue(cell(manifest, key).evidence().isEmpty(), key);
        }
        assertEquals(State.MISSING, cell(manifest, "unrelated").state());
        var qualified = cell(manifest, "spot");
        assertEquals(spotAuthority, qualified.domesticAuthority().orElseThrow().definition());
        assertEquals(spot.observation(), qualified.evidence().orElseThrow().fact());
        assertEquals(Duration.ofSeconds(30), qualified.age().orElseThrow().sourceAge());
        assertTrue(qualified.evidence().orElseThrow().lineage().getLast().assertionFingerprint().matches("[0-9a-f]{64}"));
    }

    @Test
    void s2RequiresExactKnownAuthorityAndCannotAdoptAnImproperlyDeclaredInstrument() {
        var f = new Fixture();
        var india = regular("india", INDIA, 0, 200);
        f.calendar("domestic", india);
        var vix = f.market(DOMESTIC, india, "VIX-FIXTURE", "vix", 30, 34, Use.CURRENT);
        var spot = f.market(DOMESTIC, india, "NIFTY-FIXTURE", "spot", 30, 34, Use.CURRENT);
        var vixAuthority = f.authorize(vix, DomesticAuthority.Underlying.INDIA_VIX, MarketOrigin.S1_INDIA_VIX, -10);
        var spotAuthority = f.authorize(spot, DomesticAuthority.Underlying.NIFTY_50, MarketOrigin.S1_NIFTY_SPOT, 75);
        f.recipe("false-spot", vix, "domestic", MarketOrigin.S1_NIFTY_SPOT, Role.CURRENT_MARKET);
        f.summary("wrong-s2", vix.instrument().id(), Optional.of(vixAuthority.reference()));
        f.summary("unbound-s2", spot.instrument().id(), Optional.empty());
        f.summary("valid-s2", spot.instrument().id(), Optional.of(spotAuthority.reference()));
        var before = f.at(70);
        assertEquals(State.INCOMPATIBLE, cell(before, "false-spot").state());
        assertEquals(State.INCOMPATIBLE, cell(before, "wrong-s2").state());
        assertEquals(State.UNRESOLVED, cell(before, "valid-s2").state());
        var after = f.at(80);
        assertEquals(State.QUALIFIED, cell(after, "valid-s2").state());
        assertEquals(State.INCOMPATIBLE, cell(after, "unbound-s2").state());
        assertTrue(cell(after, "wrong-s2").evidence().isEmpty());
        assertEquals(before, f.at(70));
    }

    @Test
    void scopedCoverageIgnoresOtherInstrumentsCategoriesAndOutsideIntervalObservations() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 62);
        var follow = session("following", "foreign", US, 62, 140, Segment.SPECIAL);
        f.calendar("foreign", source, follow);
        var old = f.market(GLOBAL, source, "fixture-index", "prior", 11, 11, Use.CURRENT);
        var other = f.market(GLOBAL, source, "different-index", "other", 40, 42, Use.CURRENT);
        var close = f.market(GLOBAL, source, "fixture-index", "official", 62, 63, Use.VERIFIED_CLOSE);
        var outside = f.market(GLOBAL, follow, "fixture-index", "next", 62, 63, Use.CURRENT);
        var proof = f.healthFor(old, "no-update", 65, 11, 12, 63, 68);
        var sameCategoryProof = f.healthFor(old, "no-trades-before-close", 65, 11, 12, 62, 68);
        f.recipe("other", other, "foreign", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH);
        f.recipe("close", close, "foreign", MarketOrigin.EXTERNAL, Role.LAST_VERIFIED_CLOSE);
        f.recipe("outside", outside, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        f.recipe("monitor", old, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT, Optional.of(sameCategoryProof));
        f.recipe("broader-window", old, "foreign", MarketOrigin.EXTERNAL, Role.OVERNIGHT, Optional.of(proof));
        f.recipe("different-monitor", other, "foreign", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH, Optional.of(proof));
        var manifest = f.at(70);
        assertEquals(State.QUALIFIED, cell(manifest, "monitor").coverage().state());
        assertEquals(State.CONFLICT, cell(manifest, "broader-window").coverage().state());
        assertEquals(State.INCOMPATIBLE, cell(manifest, "different-monitor").coverage().state());

        f.recipes.removeIf(recipe -> recipe.key().equals("outside"));
        f.facts.remove(outside.observation());
        assertEquals(State.QUALIFIED, cell(f.at(70), "broader-window").coverage().state());
        assertEquals(State.QUALIFIED, cell(f.at(70), "close").state());
    }

    @Test
    void undefinedOrIncompleteMonitoringCannotEstablishAbsenceAndReceiptIsIndependent() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 200);
        var old = f.market(GLOBAL, source, "scope-index", "prior", 11, 42, Use.CURRENT);
        var unknown = f.health("unscoped", Coverage.NO_NEW_OBSERVATION, Connection.CONNECTED, 65, 11,
                Optional.of(new Window(instant(12), instant(62))), 67);
        var incomplete = f.healthFor(old, "partial", 65, 11, 12, 62, 67, MonitoringTime.SOURCE_OBSERVATION, Completeness.PARTIAL);
        var complete = f.healthFor(old, "source-check", 65, 11, 12, 62, 67);
        var arrivals = f.healthFor(old, "arrival-check", 65, 11, 12, 62, 67, MonitoringTime.RECEIPT, Completeness.COMPLETE);
        f.recipe("unscoped", old, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(unknown));
        f.recipe("partial", old, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(incomplete));
        f.recipe("source", old, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(complete));
        f.recipe("receipt", old, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET, Optional.of(arrivals));
        f.recipe("missing", old, "foreign", MarketOrigin.EXTERNAL, Role.CURRENT_MARKET);
        var result = f.at(70);
        assertEquals(State.UNRESOLVED, cell(result, "unscoped").coverage().state());
        assertEquals(State.UNRESOLVED, cell(result, "partial").coverage().state());
        assertEquals(State.QUALIFIED, cell(result, "source").coverage().state());
        assertEquals(State.CONFLICT, cell(result, "receipt").coverage().state());
        assertEquals(State.QUALIFIED, cell(result, "receipt").state());
        assertEquals(State.MISSING, cell(result, "missing").coverage().state());
    }

    @Test
    void lateArrivalAndLaterCorrectionsOrWithdrawalsCannotRewriteTheMonitoringCheck() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 200);
        var old = f.market(GLOBAL, source, "fixture-index", "pre-interval", 11, 11, Use.CURRENT);
        var late = f.market(GLOBAL, source, "fixture-index", "late", 40, 74, Use.CURRENT);
        var changed = f.amend(late.observation(), Change.CORRECTION, 82, 84);
        var withdrawn = f.amend(changed, Change.WITHDRAWAL, 90, 92);
        var health = f.healthFor(old, "complete-check", 65, 11, 12, 62, 67);
        f.recipe("monitor", old, "foreign", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH, Optional.of(health));
        f.recipes.add(new Recipe("late", Role.HISTORICAL_RESEARCH, new Market(late.binding(), "foreign", MarketOrigin.EXTERNAL),
                List.of(pointer(late.observation()), pointer(changed), pointer(withdrawn)), Optional.empty()));
        var atCheck = f.at(70);
        assertEquals(State.QUALIFIED, cell(atCheck, "monitor").coverage().state());
        assertEquals(State.QUALIFIED, cell(f.at(76), "late").state());
        assertEquals(changed.claim().revision(), cell(f.at(85), "late").evidence().orElseThrow().fact().claim().revision());
        assertEquals(State.WITHDRAWN, cell(f.at(96), "late").state());
        assertEquals(State.QUALIFIED, cell(f.at(96), "monitor").coverage().state());
        assertEquals(atCheck, f.at(70));
    }

    @Test
    void attestedMonitoringWitnessCanRefuteAbsenceWithoutAnOutputCell() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 200);
        var old = f.market(GLOBAL, source, "fixture-index", "pre-interval", 11, 11, Use.CURRENT);
        var known = f.market(GLOBAL, source, "fixture-index", "already-known", 40, 42, Use.CURRENT);
        var scope = MonitoringScope.market(old.binding());
        var monitor = new Monitoring("fixture-check", scope, MonitoringTime.SOURCE_OBSERVATION, Completeness.COMPLETE,
                Optional.of(instant(65)), List.of(new MarketWitness(known.binding(), pointer(known.observation()))));
        var health = f.health("inventory", Coverage.NO_NEW_OBSERVATION, Connection.CONNECTED, 65, 11,
                Optional.of(new Window(instant(12), instant(62))), 67, Optional.of(monitor));
        f.recipe("monitor", old, "foreign", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH, Optional.of(health));
        var result = f.at(70);
        assertEquals(1, result.cells().size());
        assertEquals(State.CONFLICT, cell(result, "monitor").coverage().state());
        assertEquals(State.QUALIFIED, cell(result, "monitor").state());
    }

    @Test
    void monitoringUsesTheEarlierKnownNativeHeadEvenWhenOnlyALaterCorrectionIsRequested() {
        var f = new Fixture();
        var source = regular("foreign", US, 0, 200);
        var old = f.market(GLOBAL, source, "fixture-index", "pre-interval", 11, 11, Use.CURRENT);
        var known = f.market(GLOBAL, source, "fixture-index", "already-known", 40, 42, Use.CURRENT);
        var later = f.amend(known.observation(), Change.CORRECTION, 82, 84);
        var health = f.healthFor(old, "complete-check", 65, 11, 12, 62, 67);
        f.recipe("monitor", old, "foreign", MarketOrigin.EXTERNAL, Role.HISTORICAL_RESEARCH, Optional.of(health));
        f.recipes.add(new Recipe("changed", Role.HISTORICAL_RESEARCH, new Market(known.binding(), "foreign", MarketOrigin.EXTERNAL),
                List.of(pointer(later)), Optional.empty()));
        assertEquals(State.CONFLICT, cell(f.at(70), "monitor").coverage().state());
        assertEquals(State.CONFLICT, cell(f.at(85), "monitor").coverage().state());
        assertEquals(State.QUALIFIED, cell(f.at(85), "monitor").state());
    }

    private static Cell cell(Manifest manifest, String key) {
        return manifest.cells().stream().filter(value -> value.key().equals(key)).findFirst().orElseThrow();
    }
    private static Instant instant(long seconds) { return START.plusSeconds(seconds); }
    private static Pointer pointer(Observation fact) { return new Pointer(fact.claim().revision(), fact.category(), Optional.empty()); }
    private static GlobalSession regular(String venue, ZoneId zone, long from, long until) {
        return session(venue, venue, zone, from, until, Segment.REGULAR);
    }
    private static GlobalSession session(String id, String venue, ZoneId zone, long from, long until, Segment segment) {
        return new GlobalSession(id, venue, "calendar-v1", zone, LocalDate.ofInstant(instant(from), zone), segment,
                Optional.of(new Window(instant(from), instant(until))));
    }
    private static Dataset dataset(String id, String schema) {
        return new Dataset(new DatasetId(PROVIDER, "event-memory-" + id), Route.IN_MEMORY, CAPABILITIES,
                Set.of(Category.values()), Qualification.QUALIFIED, schema, AGREEMENT);
    }
    private static Map<Role, RolePolicy> rolePolicies() {
        var rules = new EnumMap<Role, RolePolicy>(Role.class);
        for (var role : Role.values()) rules.put(role, new RolePolicy(Duration.ZERO, Optional.of(Duration.ofDays(4))));
        rules.put(Role.CURRENT_MARKET, new RolePolicy(Duration.ZERO, Optional.of(Duration.ofSeconds(60))));
        return Map.copyOf(rules);
    }

    private static final class Fixture {
        final List<Observation> facts = new ArrayList<>();
        final List<Calendar> calendars = new ArrayList<>();
        final List<DomesticAuthority> domestic = new ArrayList<>();
        final List<Recipe> recipes = new ArrayList<>();
        Optional<Role> deniedRole = Optional.empty();
        Clock marketGrantClock = Clock.fixed(instant(500_000), ZoneOffset.UTC);

        void calendar(String name, GlobalSession... sessions) { calendar(name, -1000, 1000, -300, sessions); }

        void calendar(String name, long from, long until, long known, GlobalSession... sessions) {
            var id = "calendar-" + facts.size();
            var ref = ref(CALENDAR.id(), id, "first");
            var calendar = new Calendar(name, new Window(instant(from), instant(until)), List.of(sessions),
                    new Pointer(ref, Category.PUBLICATION, Optional.empty()));
            var marker = fact(CALENDAR, Category.PUBLICATION, Role.PUBLICATION_REFERENCE, id, calendar.reference(),
                    new Observation.PublicationReference(calendar.reference()), known);
            if (name.equals("domestic")) replace(marker, time(marker, clock(marker.temporal(), Field.CONSUMER_DURABLE, stamp(instant(known + 1)))));
            calendars.add(calendar);
        }

        Health healthFor(Normalized market, String id, long checked, long lastData, long begin, long end, long known) {
            return healthFor(market, id, checked, lastData, begin, end, known, MonitoringTime.SOURCE_OBSERVATION, Completeness.COMPLETE);
        }

        Health healthFor(Normalized market, String id, long checked, long lastData, long begin, long end, long known,
                MonitoringTime time, Completeness completeness) {
            var scope = new Market(market.binding(), "foreign", MarketOrigin.EXTERNAL).monitoringScope();
            var monitor = new Monitoring("fixture-monitor", scope, time, completeness, Optional.of(instant(checked)));
            return health(id, Coverage.NO_NEW_OBSERVATION, Connection.CONNECTED, checked, lastData,
                    Optional.of(new Window(instant(begin), instant(end))), known, Optional.of(monitor));
        }

        Health health(String id, Coverage data, Connection connection, long checked, long lastData, Optional<Window> interval, long known) {
            return health(id, data, connection, checked, lastData, interval, known, Optional.empty());
        }

        Health health(String id, Coverage data, Connection connection, long checked, long lastData, Optional<Window> interval,
                long known, Optional<Monitoring> monitoring) {
            var health = new Health(GLOBAL.id(), data, connection, Optional.of(instant(checked)), Optional.of(instant(lastData)),
                    interval, new Pointer(ref(GLOBAL.id(), id, "first"), Category.PUBLICATION, Optional.empty()), monitoring);
            fact(GLOBAL, Category.PUBLICATION, Role.PUBLICATION_REFERENCE, id, health.reference(),
                    new Observation.PublicationReference(health.reference()), known);
            return health;
        }

        void schedule(String key, long known, long when) {
            var schedule = fact(OTHER, Category.SCHEDULE, Role.SCHEDULED_EVENT, key, key, new Observation.ScheduleReference(key), known);
            replace(schedule, time(schedule, clock(schedule.temporal(), Field.SCHEDULED, stamp(instant(when)))));
            recipes.add(new Recipe(key, Role.SCHEDULED_EVENT, Basic.SCHEDULE, List.of(pointer(schedule)), Optional.empty()));
        }

        void replace(Observation old, Observation replacement) {
            facts.remove(old);
            facts.add(replacement);
        }

        Observation fact(Dataset dataset, Category category, Role role, String id, String document, Observation.Value value, long known) {
            var fact = new Observation(new Observation.Claim(ref(dataset.id(), id, "first"), Change.ORIGINAL, Optional.empty(), "fixture"),
                    category, role, Optional.of(value), clocks(instant(known)),
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of(document), dataset.definitionVersion(),
                            "fixture-qualification", Optional.empty())), new Observation.Quality(Set.of()), Coverage.OBSERVED);
            facts.add(fact);
            return fact;
        }

        Normalized market(Dataset dataset, GlobalSession session, String instrumentId, String sourceEvent, long observed, long known, Use use) {
            return market(dataset, session, instrumentId, sourceEvent, observed, known, use, Basis.CASH_INDEX);
        }

        Normalized market(Dataset dataset, GlobalSession session, String instrumentId, String sourceEvent, long observed, long known,
                Use use, Basis basis) {
            var currency = basis == Basis.FUTURES_CONTRACT ? Optional.of(java.util.Currency.getInstance("INR"))
                    : Optional.<java.util.Currency>empty();
            var instrument = new GlobalMarketOfflineMapper.Instrument(instrumentId, session.venue(), session.calendarVersion(), basis,
                    Unit.INDEX_POINTS, currency, "fixture-contract");
            var mapper = new GlobalMarketOfflineMapper(dataset, Map.of(instrumentId, instrument), Map.of(session.id(), session));
            var category = use == Use.VERIFIED_CLOSE ? GlobalMarketOfflineMapper.Category.OFFICIAL_CLOSE : GlobalMarketOfflineMapper.Category.QUOTE;
            var bound = stamp(instant(known));
            var clocks = new GlobalMarketClocks(Optional.of(stamp(instant(observed))), Optional.empty(), Optional.empty(),
                    Optional.empty(), bound, bound, bound);
            var edition = new GlobalMarketOfflineMapper.Edition("first", Change.ORIGINAL, Optional.empty());
            var sample = new GlobalMarketOfflineMapper.Sample(dataset.id(), dataset.definitionVersion(), instrumentId,
                    instrument.basis(), instrument.unit(), instrument.currency(), category, use, sourceEvent, edition,
                    Optional.of(new BigDecimal("102")), Coverage.OBSERVED, session.id(), session.sessionDate(), Optional.empty(),
                    use == Use.VERIFIED_CLOSE ? Optional.of("fixture-close-attestation") : Optional.empty(), clocks);
            var normalized = mapper.map(sample).normalized().orElseThrow(() -> new AssertionError(mapper.map(sample).disposition()));
            var fact = normalized.observation();
            if (dataset.equals(DOMESTIC) || dataset.equals(DOMESTIC_OTHER)) {
                fact = time(fact, clock(fact.temporal(), Field.CONSUMER_DURABLE, stamp(instant(known + 2))));
                normalized = new Normalized(sample, instrument, session, fact);
            }
            facts.add(fact);
            return normalized;
        }

        Observation amend(Observation root, Change change, long revisedAt, long known) {
            var ref = root.claim().revision();
            var temporal = clock(root.temporal(), Field.SOURCE_REVISION, stamp(instant(revisedAt)));
            for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY)) {
                temporal = clock(temporal, field, stamp(instant(known)));
            }
            if (temporal.clocks().containsKey(Field.CONSUMER_DURABLE)) {
                temporal = clock(temporal, Field.CONSUMER_DURABLE, stamp(instant(known + 2)));
            }
            var value = Optional.<Observation.Value>empty();
            if (change == Change.CORRECTION) {
                var price = (Observation.MarketValue) root.value().orElseThrow();
                value = Optional.of(new Observation.MarketValue(price.instrument(), new BigDecimal("103.00"),
                        price.unit(), price.basis(), price.basisEvidence()));
            }
            var fact = new Observation(new Observation.Claim(new Observation.RevisionRef(ref.scope(), ref.sourceObservation(), change.name()),
                    change, Optional.of(ref), "fixture"), root.category(), root.role(), value, temporal, root.provenance(),
                    root.quality(), root.coverage());
            facts.add(fact);
            return fact;
        }

        void summary(String key, String instrument, Optional<String> reference) {
            var summary = new Analytics(Access.RELEASED_FIXTURE, Measure.IMPLIED_VOLATILITY, "iv-context", instrument, Unit.PERCENT,
                    instant(32), instant(45), "fixture-calc", reference);
            var fact = fact(S2, Category.ECONOMIC, Role.MACRO_BACKGROUND, key, summary.version(),
                    new Observation.EconomicValue(summary.definition(), LocalDate.of(2025, 1, 3), BigDecimal.TEN, summary.unit()), 50);
            var clocks = clock(fact.temporal(), Field.PROVIDER_OBSERVATION, stamp(summary.observedThrough()));
            clocks = clock(clocks, Field.PROVIDER_UPDATE, stamp(summary.computedAt()));
            clocks = clock(clocks, Field.CONSUMER_DURABLE, stamp(instant(52)));
            replace(fact, time(fact, clocks));
            recipes.add(new Recipe(key, Role.MACRO_BACKGROUND, summary, List.of(pointer(fact)), Optional.empty()));
        }

        void recipe(String key, Normalized market, String calendar, MarketOrigin origin, Role role) {
            recipe(key, market, calendar, origin, role, Optional.empty());
        }

        void recipe(String key, Normalized market, String calendar, MarketOrigin origin, Role role, Optional<Health> health) {
            recipes.add(new Recipe(key, role, new Market(market.binding(), calendar, origin), List.of(pointer(market.observation())), health));
        }

        DomesticAuthority authorize(Normalized market, DomesticAuthority.Underlying underlying, MarketOrigin origin, long known) {
            var id = "authority-" + domestic.size();
            var pointer = new Pointer(ref(CALENDAR.id(), id, "first"), Category.PUBLICATION, Optional.empty());
            var authority = new DomesticAuthority("fixture-s1-v1", market.sample().dataset(), market.instrument(), underlying,
                    origin, "domestic", CALENDAR.id(), new Window(instant(-1000), instant(1000)),
                    Set.of(Role.CURRENT_MARKET, Role.OVERNIGHT, Role.LAST_VERIFIED_CLOSE, Role.HISTORICAL_RESEARCH), pointer);
            var proof = fact(CALENDAR, Category.PUBLICATION, Role.PUBLICATION_REFERENCE, id, authority.reference(),
                    new Observation.PublicationReference(authority.reference()), known);
            replace(proof, time(proof, clock(proof.temporal(), Field.CONSUMER_DURABLE, stamp(instant(known + 1)))));
            domestic.add(authority);
            return authority;
        }

        Policy policy() {
            var registry = new DomesticAuthority.Registry(CALENDAR.id(), domestic);
            return new Policy("fixture-context", "domestic", calendars, recipes, ROLES,
                    domestic.isEmpty() ? Optional.empty() : Optional.of(registry));
        }

        MarketContextEngine engine() {
            var sources = new ArrayList<EventEvidence>();
            for (var dataset : List.of(CALENDAR, GLOBAL, DOMESTIC, DOMESTIC_OTHER, OTHER, S2, S2_PRIVATE)) {
                for (var category : Category.values()) {
                    var rows = facts.stream().filter(fact -> fact.category() == category
                            && fact.claim().revision().scope().dataset().equals(dataset.id())).toList();
                    if (rows.isEmpty()) continue;
                    var grants = new ArrayList<Entitlement.Grant>();
                    for (var operation : List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE)) {
                        var base = scope(dataset.id(), category, operation);
                        grants.add(allowed(base));
                        if (dataset.definitionVersion().equals(GlobalMarketOfflineMapper.SCHEMA) && operation != Operation.FINGERPRINT) {
                            for (var role : Role.values()) {
                                if (deniedRole.filter(role::equals).isEmpty()) grants.add(allowed(MarketContext.scope(base, role)));
                            }
                        }
                    }
                    var authorizationClock = dataset.equals(GLOBAL) ? marketGrantClock : Clock.fixed(instant(500_000), ZoneOffset.UTC);
                    var rights = new Entitlement(authorizationClock, Set.of(TRUSTED), grants);
                    sources.add(new EventEvidence.Memory(dataset, category, rights, ROLES, rows));
                }
            }
            return new MarketContextEngine(SETTINGS, policy(), sources, Optional.empty());
        }

        private static Entitlement.Grant allowed(Entitlement.Scope base) {
            var fixture = grant(base);
            return new Entitlement.Grant(fixture.id(), fixture.revision(), base, fixture.effect(), instant(-900_000),
                    instant(-900_000), instant(600_000), TRUSTED, List.of());
        }

        Manifest at(long seconds) {
            return engine().evaluate(new ContextModel.Request("fixture-attempt", cut(seconds), new EventModel.Forecast(1),
                    Optional.empty())).manifest();
        }
    }
}

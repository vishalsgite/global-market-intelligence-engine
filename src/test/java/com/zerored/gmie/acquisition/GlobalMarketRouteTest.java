package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.GlobalMarketRoute.Quality.*;
import static com.zerored.gmie.acquisition.OperationalIngestion.State.*;
import static com.zerored.gmie.acquisition.ProviderRequest.Product.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.GlobalMarketRoute.Bucket;
import com.zerored.gmie.acquisition.GlobalMarketRoute.Subscription;
import com.zerored.gmie.acquisition.ProviderQualification.Field;
import com.zerored.gmie.acquisition.ProviderQualification.Use;
import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalCalendar;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

class GlobalMarketRouteTest {
    private static final Instant OPEN = Instant.parse("2026-10-08T09:00:00Z");
    private static final Instant CLOSE = OPEN.plusSeconds(120);
    private static final Window VALID = new Window(OPEN.minusSeconds(3600), OPEN.plusSeconds(3600));
    private static final String KEY = "GLOBAL_INDEX|Invented";
    private static final String SYMBOL = "Current label";
    private static final ProviderRequest QUOTE = ProviderRequest.quotes(List.of(KEY));
    private static final ProviderRequest MINUTES = ProviderRequest.intraday(KEY, OPEN.atOffset(ZoneOffset.UTC).toLocalDate());
    private static final GlobalSession FIRST = segment("a", OPEN, CLOSE);
    private static final GlobalSession SECOND = segment("b", OPEN.plusSeconds(240), OPEN.plusSeconds(360));
    private static final GlobalCalendar CALENDAR = new GlobalCalendar("calendar", VALID.from(), List.of(FIRST, SECOND), List.of());
    private static final ProviderQualification DIRECTORY = permission(UPSTOX_GLOBAL_MASTER);

    @Test
    void dispatchRespectsEveryRefreshLabelButFreshnessDependsOnTheActualObservation() {
        for (int seconds : List.of(20, 120, 900)) {
            var market = quotes(seconds, VALID.until(), CALENDAR);
            var interval = Duration.ofSeconds(seconds);
            assertFalse(market.approved(QUOTE, interval.minusNanos(1), OPEN));
            assertTrue(market.approved(QUOTE, interval, OPEN));
            assertEquals(CURRENT, market.sub.quality(OPEN, OPEN.plusSeconds(5)));
            assertEquals(DELAYED, market.sub.quality(OPEN, OPEN.plusSeconds(5).plusNanos(1)));
            assertEquals(DELAYED, market.sub.quality(OPEN, OPEN.plusSeconds(30)));
            assertEquals(STALE, market.sub.quality(OPEN, OPEN.plusSeconds(30).plusNanos(1)));
            assertEquals(WITHHELD, market.route.map(QUOTE, quote(OPEN, SYMBOL), OPEN.plusSeconds(6)).state());
        }
    }

    @Test
    void tradingBreakReopenAndHaltDoNotMakeAQuoteFreshAgain() {
        var market = quotes(20, VALID.until(), CALENDAR);
        var last = CLOSE.minusMillis(1);
        var payload = quote(last, SYMBOL);
        var current = market.route.map(QUOTE, payload, last).normalized().orElseThrow();
        var overnight = market.route.map(QUOTE, payload, CLOSE).normalized().orElseThrow();
        assertEquals(GlobalMarketOfflineMapper.Use.CURRENT, current.sample().use());
        assertEquals(GlobalMarketOfflineMapper.Use.OVERNIGHT, overnight.sample().use());
        assertEquals(current.observation().claim(), overnight.observation().claim());
        assertEquals(UNVERIFIED, market.sub.quality(CLOSE, CLOSE));
        assertEquals(CLOSED_SESSION, market.sub.quality(last, OPEN.plusSeconds(240)));
        assertEquals(WITHHELD, market.route.map(QUOTE, payload, OPEN.plusSeconds(240)).state());
        var halt = new Window(OPEN.plusSeconds(1), OPEN.plusSeconds(2));
        var halted = quotes(20, VALID.until(), new GlobalCalendar("calendar", VALID.from(), List.of(FIRST), List.of(halt)));
        assertEquals(CLOSED_SESSION, halted.sub.quality(OPEN, halt.from()));
        assertEquals(STALE, halted.sub.quality(OPEN, halt.until()));
        assertEquals(WITHHELD, halted.route.map(QUOTE, quote(OPEN, SYMBOL), halt.until()).state());
        assertEquals(QUALIFIED, halted.route.map(QUOTE, quote(halt.until(), SYMBOL), halt.until()).state());
    }

    @Test
    void wrongOrMissingSymbolClockAndTemporalContradictionNeverNormalize() {
        var route = quotes(20, VALID.until(), CALENDAR).route;
        for (var symbol : List.of("Invented", "current label", "Current label ")) {
            assertEquals(MISSING_AUTHORITY, route.map(QUOTE, quote(OPEN, symbol), OPEN).state());
        }
        assertEquals(MISSING_AUTHORITY, route.map(QUOTE, quote(OPEN, null), OPEN).state());
        var missing = new ProviderPayloads.Quote(KEY, BigDecimal.TEN, Optional.of(OPEN), Optional.empty(), Optional.empty(), OPEN);
        assertEquals(MISSING_CLOCK, route.map(QUOTE, missing, OPEN).state());
        assertTrue(route.map(QUOTE, quote(OPEN, SYMBOL), OPEN.minusNanos(1)).normalized().isEmpty());
        assertTrue(route.map(QUOTE, quote(CLOSE, SYMBOL), CLOSE).normalized().isEmpty());
    }

    @Test
    void refreshedMasterCannotAuthorizeOldBufferedWorkAndExpiryIsExclusive() {
        var market = quotes(20, VALID.until(), CALENDAR);
        var item = quote(OPEN, SYMBOL);
        var newKey = master("GLOBAL_INDEX|Replacement", 20, OPEN.plusSeconds(1));
        var changed = new GlobalMaster.Edition("next", Optional.of("first"), newKey.digest(), OPEN, OPEN.plusSeconds(1),
                VALID.until(), OPEN.plusSeconds(2), "clock");
        market.versions.set(newKey.dated(changed, Optional.of(market.versions.get())));
        assertEquals(QUALIFIED, market.route.map(QUOTE, item, OPEN.plusSeconds(2).minusNanos(1)).state());
        assertEquals(MISSING_AUTHORITY, market.route.map(QUOTE, item, OPEN.plusSeconds(2)).state());
        assertFalse(market.route.mayStore(OPEN.plusSeconds(2), Duration.ofSeconds(1)));
        market.versions.set(null);
        assertTrue(market.route.map(QUOTE, item, OPEN.plusSeconds(3)).normalized().isEmpty());
        var expiry = OPEN.plusSeconds(3);
        var contract = quotes(20, expiry, CALENDAR);
        assertEquals(QUALIFIED, contract.route.map(QUOTE, item, expiry.minusNanos(1)).state());
        assertEquals(MISSING_AUTHORITY, contract.route.map(QUOTE, item, expiry).state());
        assertFalse(contract.approved(QUOTE, Duration.ofSeconds(20), expiry));
    }

    @Test
    void completeReverseOrderedBarsMatchByKeyAndExactOffsetWithIndependentFinality() {
        var early = bucket(0);
        var late = bucket(1);
        var market = route(UPSTOX_GLOBAL_INTRADAY, 20, VALID.until(), CALENDAR, List.of(early, late));
        var release = late.finalized();
        assertFalse(market.approved(MINUTES, null, release.minusNanos(1)));
        assertTrue(market.approved(MINUTES, null, release));
        var body = rows(release, late.start().toString(), early.start().toString());
        assertEquals(ProviderAcquisition.State.COMPLETE, body.state());
        assertTrue(market.route.matchesResponse(MINUTES, body.items()));
        for (var item : body.items()) {
            var row = (ProviderPayloads.Candle) item;
            var expected = row.start().equals(early.start()) ? early : late;
            var result = market.route.map(MINUTES, row, release).normalized().orElseThrow();
            assertEquals(expected.event(), result.sample().sourceEvent());
            assertEquals(expected.end(), result.sample().candle().orElseThrow().end());
            assertEquals(release, result.sample().clocks().received().bounds().orElseThrow().earliest());
            assertEquals(new BigDecimal("12"), result.sample().value().orElseThrow());
        }
        var tooEarly = rows(release.minusNanos(1), late.start().toString()).items().getFirst();
        assertEquals(MISSING_AUTHORITY, market.route.map(MINUTES, tooEarly, release).state());
    }

    @Test
    void missingUnfinishedAndWrongOffsetBarsCannotSatisfyTheRequestedRoster() {
        var early = bucket(0);
        var late = bucket(1);
        var market = route(UPSTOX_GLOBAL_INTRADAY, 20, VALID.until(), CALENDAR, List.of(early, late));
        var a = early.start().toString();
        var b = late.start().toString();
        var missing = rows(late.finalized(), a);
        assertFalse(market.route.matchesResponse(MINUTES, missing.items()));
        var partial = rows(CLOSE.minusNanos(1), a, b);
        assertEquals(ProviderAcquisition.State.PARTIAL, partial.state());
        assertFalse(market.route.matchesResponse(MINUTES, partial.items()));
        var shifted = early.start().withOffsetSameInstant(ZoneOffset.ofHours(1)).toString();
        var wrong = rows(late.finalized(), shifted, b);
        assertFalse(market.route.matchesResponse(MINUTES, wrong.items()));
        assertEquals(MISSING_AUTHORITY, market.route.map(MINUTES, wrong.items().getFirst(), late.finalized()).state());
        var halt = new Window(OPEN.plusSeconds(10), OPEN.plusSeconds(11));
        var calendar = new GlobalCalendar("calendar", VALID.from(), List.of(FIRST), List.of(halt));
        assertThrows(IllegalArgumentException.class, () ->
                route(UPSTOX_GLOBAL_INTRADAY, 20, VALID.until(), calendar, List.of(early)));
        assertThrows(IllegalArgumentException.class, () ->
                route(UPSTOX_GLOBAL_INTRADAY, 20, VALID.until(), CALENDAR, List.of(early, early)));
    }

    private static ProviderPayloads.Quote quote(Instant time, String symbol) {
        return new ProviderPayloads.Quote(KEY, BigDecimal.TEN, Optional.of(time), Optional.of(time), Optional.empty(), time,
                Optional.ofNullable(symbol), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ProviderPayloads.Decoded rows(Instant received, String... timestamps) {
        var candles = java.util.Arrays.stream(timestamps).map(t -> "[\"" + t + "\",10,14,9,12,null,null]")
                .collect(java.util.stream.Collectors.joining(","));
        var body = "{\"status\":\"success\",\"data\":{\"candles\":[" + candles + "]}}";
        return ProviderPayloads.decode(MINUTES, new ProviderAcquisition.WireResponse(200, "application/json",
                Optional.empty(), body.getBytes(UTF_8)), 4, received, new ProviderPayloads.TextPermissions(false, false));
    }

    @Test
    void aggregateNeedsEveryTradingDateIncludingTheExplicitNonTradingDays() {
        var day = FIRST.sessionDate();
        for (var unit : List.of(ProviderRequest.Unit.WEEKS, ProviderRequest.Unit.MONTHS)) {
            var lower = unit == ProviderRequest.Unit.WEEKS ? day.with(java.time.DayOfWeek.MONDAY) : day.withDayOfMonth(1);
            var upper = unit == ProviderRequest.Unit.WEEKS ? lower.plusWeeks(1) : lower.plusMonths(1);
            var roster = lower.datesUntil(upper).map(date -> date.equals(day) ? FIRST :
                    new GlobalSession("off-" + date, "venue", "calendar", ZoneOffset.UTC,
                            date, GlobalSession.Segment.CLOSED, Optional.empty())).toList();
            var calendar = new GlobalCalendar("calendar", VALID.from(), roster, List.of());
            var bar = new Bucket(KEY, unit, OPEN.atOffset(ZoneOffset.UTC), CLOSE, "aggregate", FIRST, CLOSE,
                    new GlobalMarketOfflineMapper.Edition("v1", Observation.Change.ORIGINAL, Optional.empty()), Optional.empty());
            var plan = route(UPSTOX_GLOBAL_HISTORY, 120, VALID.until(), calendar, List.of(bar));
            var request = ProviderRequest.history(KEY, unit, lower, day);
            assertTrue(plan.approved(request, null, CLOSE));
            var gap = new GlobalCalendar("calendar", VALID.from(), roster.subList(1, roster.size()), List.of());
            assertThrows(IllegalArgumentException.class, () ->
                    route(UPSTOX_GLOBAL_HISTORY, 120, VALID.until(), gap, List.of(bar)));
        }
    }

    @Test
    void longAgeLimitCannotBridgeAnUnknownTradingDate() {
        var market = quotes(20, VALID.until(), new GlobalCalendar("calendar", VALID.from(), List.of(FIRST), List.of()));
        var policy = new Subscription(market.sub.definition(), market.sub.calendar(), Duration.ofSeconds(1),
                Duration.ofSeconds(5), Duration.ofDays(3), false);
        assertEquals(UNVERIFIED, policy.quality(OPEN, OPEN.plus(Duration.ofDays(1))));
        assertTrue(market.route.releaseUntil("recipient", OPEN).isEmpty());
    }

    private static Bucket bucket(int minute) {
        var start = OPEN.atOffset(ZoneOffset.UTC).plusMinutes(minute);
        var end = start.toInstant().plusSeconds(60);
        return new Bucket(KEY, ProviderRequest.Unit.MINUTES, start, end, "minute-" + minute, FIRST, end.plusSeconds(1),
                new GlobalMarketOfflineMapper.Edition("v1", Observation.Change.ORIGINAL, Optional.empty()), Optional.empty());
    }

    private static GlobalSession segment(String id, Instant start, Instant end) {
        return new GlobalSession(id, "venue", "calendar", ZoneOffset.UTC, start.atOffset(ZoneOffset.UTC).toLocalDate(),
                GlobalSession.Segment.REGULAR, Optional.of(new Window(start, end)));
    }

    private record Market(GlobalMarketRoute route, Subscription sub, ProviderQualification product,
                          AtomicReference<GlobalMaster.Dated> versions) {
        boolean approved(ProviderRequest request, Duration interval, Instant decision) {
            var settings = new ProviderAcquisition.RoutePolicy(product.scope().dataset().id().name(), request.product().schema(),
                    Set.of(KEY), List.of(new ProviderAcquisition.Budget(1, Duration.ofMinutes(1))), Duration.ofSeconds(1),
                    interval, 4096, 4, 1, Duration.ofSeconds(1), Duration.ofSeconds(1), true);
            return route.approved(product, DIRECTORY, request, settings, decision);
        }
    }

    private static Market quotes(int seconds, Instant expiry, GlobalCalendar calendar) {
        return route(UPSTOX_GLOBAL_QUOTE, seconds, expiry, calendar, List.of());
    }

    private static Market route(Product product, int seconds, Instant expiry, GlobalCalendar calendar, List<Bucket> buckets) {
        var master = master(KEY, seconds, VALID.from());
        var initial = new GlobalMaster.Edition("first", Optional.empty(), master.digest(), VALID.from(),
                VALID.from(), VALID.until(), VALID.from(), "clock");
        var versions = new AtomicReference<>(master.dated(initial, Optional.empty()));
        var instrument = new GlobalMarketOfflineMapper.Instrument("contract", "venue", "calendar",
                GlobalMarketOfflineMapper.Basis.FUTURES_CONTRACT, Observation.Unit.INDEX_POINTS,
                Optional.of(Currency.getInstance("USD")), "proof");
        var definition = new GlobalMaster.Definition(KEY, master.digest(), instrument, "underlying", "spec",
                Optional.of(expiry), VALID.from(), VALID.until(), VALID.from(), "clock");
        var sub = new Subscription(definition, calendar, Duration.ofSeconds(5), Duration.ofSeconds(30),
                Duration.ofSeconds(180), false);
        var permission = permission(product);
        return new Market(new GlobalMarketRoute(DIRECTORY, permission, versions::get, List.of(sub), buckets),
                sub, permission, versions);
    }

    private static ProviderQualification permission(Product product) {
        var account = new ProviderQualification.Account("test", "account", "group", "region", "recipient",
                Entitlement.Environment.SYNTHETIC);
        var provider = new SourceCatalog.ProviderId(SourceCatalog.Family.SYNTHETIC, "example");
        var dataset = new SourceCatalog.Dataset(new SourceCatalog.DatasetId(provider, product.name() + "-v2"),
                SourceCatalog.Route.IN_MEMORY, Set.of(product.capability), Set.of(product.category),
                SourceCatalog.Qualification.QUALIFIED, GlobalMarketOfflineMapper.SCHEMA, "right");
        var scope = new ProviderQualification.Scope(account, dataset, product, Set.of(KEY),
                product.requiresToken() ? Optional.of("token-ref") : Optional.empty(), "edition");
        var grant = new ProviderQualification.Grant(scope, VALID, VALID.from(), EnumSet.allOf(Field.class),
                Set.of(Use.DISPATCH, Use.NORMALIZE, Use.READ, Use.FINGERPRINT, Use.STORE, Use.HISTORY),
                Duration.ofMinutes(10), false);
        return new ProviderQualification(grant, () -> Optional.of(grant),
                () -> Optional.of(new ProviderQualification.Credential("account", "token-ref", VALID, false)));
    }

    private static GlobalMaster master(String key, int refresh, Instant received) {
        var content = """
                [{"weekly":false,"segment":"GLOBAL_INDEX","name":"Example","exchange":"GLOBAL","country":"Example",
                  "latency":"%d Seconds","instrument_key":"%s","trading_symbol":"Current label",
                  "start_time":"6.30AM Monday","end_time":"2.45AM Saturday","week_days":"Mon-Fri","mtf_enabled":false}]
                """.formatted(refresh, key);
        var bytes = new ByteArrayOutputStream();
        try (var archive = new GZIPOutputStream(bytes)) {
            archive.write(content.getBytes(UTF_8));
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return GlobalMaster.decode(bytes.toByteArray(), 4096, 1, received);
    }
}

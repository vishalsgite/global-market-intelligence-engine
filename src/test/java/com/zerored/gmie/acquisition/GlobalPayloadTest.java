package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.COMPLETE;
import static com.zerored.gmie.acquisition.ProviderAcquisition.State.EMPTY_UNCONFIRMED;
import static com.zerored.gmie.acquisition.ProviderAcquisition.State.PARTIAL;
import static com.zerored.gmie.acquisition.ProviderRequest.Unit.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Invented wire data only. A complete response is not a session, finality or entitlement decision. */
class GlobalPayloadTest {
    private static final String KEY = "GLOBAL_INDEX|Invented 50";
    private static final String OTHER = "GLOBAL_INDICATOR|^Test & One";
    private static final LocalDate DATE = LocalDate.of(2025, 1, 3);
    private static final Instant RECEIVED = Instant.parse("2025-01-03T10:00:00Z");
    private static final String QUOTE = """
            "instrument_token":"GLOBAL_INDEX|Invented 50","last_price":123.00000000000041,
            "timestamp":"2025-01-03T15:29:59.123456789+05:30","last_trade_time":"1735898390000"
            """;
    private static final String BAR = """
            ["2025-01-03T00:00:00+05:30",100,101,98,100.00000000000001,null,null]
            """.strip();
    private static final ProviderRequest QUOTES = ProviderRequest.quotes(List.of(KEY));
    private static final ProviderRequest HISTORY = ProviderRequest.history(KEY, DAYS, DATE, DATE);
    private static final ProviderRequest INTRADAY = ProviderRequest.intraday(KEY, DATE);

    @Test
    void masterIsAClosedUnauthenticatedRouteAndCannotBeRequestedAsAFeed() {
        var request = ProviderRequest.master();
        assertEquals("https://assets.upstox.com/market-quote/instruments/exchange/global.json.gz",
                request.uri().toASCIIString());
        assertEquals(0, request.instrumentCount());
        assertEquals("upstox-global-master", request.product().schema());
        assertFalse(request.product().requiresToken());
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.feed(request.product()));
        assertThrows(ProviderPayloads.InvalidPayload.class, () -> decode(request, "{}", 1));
    }

    @Test
    void currentDayAndHistoricalProductsCannotImpersonateOneAnother() {
        var minute = ProviderRequest.intraday(OTHER, DATE);
        assertEquals("https://api.upstox.com/v3/historical-candle/intraday/GLOBAL_INDICATOR%7C%5ETest%20%26%20One/minutes/1",
                minute.uri().toASCIIString());
        assertEquals(Optional.of(MINUTES), minute.historyUnit());
        assertEquals("upstox-intraday-v3", minute.product().schema());
        assertTrue(minute.product().requiresToken());
        assertTrue(minute.product().historical());
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.history(OTHER, MINUTES, DATE, DATE));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.history(OTHER, DAYS, DATE.minusDays(366), DATE));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.intraday("NSE_INDEX|Invented", DATE));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.intraday(KEY + "/../", DATE));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.intraday(KEY, LocalDate.MAX));
    }

    @Test
    void quotePreservesSeparateTradeGenerationReceiptAndOhlcStartWithExactPrices() {
        var reply = decode(QUOTES, quote(QUOTE + """
                ,"symbol":"Alias","prev_close_price":98.01,"volume":21,"oi":0,
                "ohlc":{"open":97.5,"high":130,"low":95,"close":120,"volume":3,"ts":1735898340000},
                "indicative_equilibrium_price":800
                """), 1);
        assertEquals(COMPLETE, reply.state());
        var item = assertInstanceOf(ProviderPayloads.Quote.class, reply.items().getFirst());
        assertEquals(KEY, item.instrument());
        assertEquals("Alias", item.symbol().orElseThrow());
        assertEquals(new BigDecimal("123.00000000000041"), item.value());
        assertEquals(RECEIVED, item.received());
        assertEquals(RECEIVED.minusSeconds(10), item.sourceTime().orElseThrow());
        assertEquals(Instant.parse("2025-01-03T09:59:59.123456789Z"), item.generated().orElseThrow());
        assertEquals(new BigDecimal("98.01"), item.previousClose().orElseThrow());
        assertEquals(BigDecimal.valueOf(21), item.volume().orElseThrow());
        assertEquals(BigDecimal.ZERO, item.openInterest().orElseThrow());
        var ohlc = item.ohlc().orElseThrow();
        assertEquals(RECEIVED.minusSeconds(60), ohlc.start().orElseThrow());
        assertEquals(BigDecimal.valueOf(120), ohlc.close());
        assertEquals(BigDecimal.valueOf(3), ohlc.volume().orElseThrow());
    }

    @Test
    void absentOrNullOptionalFieldsNeverManufactureZerosOrPriorClose() {
        for (var raw : List.of(QUOTE, QUOTE + """
                ,"symbol":null,"prev_close_price":null,"volume":null,"oi":null,"ohlc":null
                """)) {
            var reply = decode(QUOTES, quote(raw), 1);
            assertEquals(COMPLETE, reply.state());
            var item = assertInstanceOf(ProviderPayloads.Quote.class, reply.items().getFirst());
            assertTrue(item.symbol().isEmpty());
            assertTrue(item.volume().isEmpty());
            assertTrue(item.openInterest().isEmpty());
            assertTrue(item.ohlc().isEmpty());
            assertTrue(item.previousClose().isEmpty());
        }
        var noGeneration = QUOTE.replace("\"2025-01-03T15:29:59.123456789+05:30\"", "null");
        assertEquals(PARTIAL, decode(QUOTES, quote(noGeneration), 1).state());
        var noTrade = decode(QUOTES, quote(QUOTE.replace("\"1735898390000\"", "null")), 1);
        assertEquals(PARTIAL, noTrade.state());
        assertTrue(noTrade.items().getFirst().sourceTime().isEmpty());
    }

    @Test
    void rowLevelFailuresDoNotAuthorizeSubstitutesOrInvalidateIndependentKeys() {
        var both = ProviderRequest.quotes(List.of(KEY, OTHER));
        var second = QUOTE.replace(KEY, OTHER);
        for (var broken : List.of(QUOTE.replace("1735898390000", "1735898400000"),
                QUOTE.replace("15:29:59", "15:30:00"), QUOTE.replace("+05:30", ""),
                QUOTE.replace("123.00000000000041", "null"), QUOTE.replace("123.00000000000041", "1e-19"),
                QUOTE.replace("123.00000000000041", "1e20"), QUOTE + ",\"volume\":-2", QUOTE + ",\"oi\":0.1",
                QUOTE + ",\"ohlc\":{\"open\":99,\"high\":100,\"low\":98,\"close\":101}",
                QUOTE + ",\"ohlc\":{\"open\":99,\"high\":100,\"low\":98,\"close\":99,\"ts\":1735898400001}")) {
            var result = decode(both, quote(broken + "},\"second\":{" + second), 2);
            assertEquals(PARTIAL, result.state());
            assertEquals(1, result.items().size());
            assertEquals(OTHER, assertInstanceOf(ProviderPayloads.Quote.class, result.items().getFirst()).instrument());
        }
        assertEquals(PARTIAL, decode(both, quote(QUOTE), 2).state());
        assertEquals(EMPTY_UNCONFIRMED, decode(both, "{}", 2).state());
    }

    @Test
    void contradictoryIdentitiesAndUnreviewedEconomicsWithholdTheWholeEnvelope() {
        for (var data : List.of(quote(QUOTE.replace(KEY, OTHER)), quote(QUOTE + "},\"copy\":{" + QUOTE),
                quote(QUOTE + ",\"last_price\":1"), quote(QUOTE).replace("display", "GLOBAL_INDEX:Different"),
                quote(QUOTE).replace("display", "GLOBAL_INDICATOR:Invented 50"),
                quote(QUOTE + ",\"currency\":\"USD\""), quote(QUOTE + ",\"unit\":\"cents\""),
                quote(QUOTE + ",\"instrument_key\":\"other\""))) {
            assertThrows(ProviderPayloads.InvalidPayload.class, () -> decode(QUOTES, data, 2));
        }
    }

    @Test
    void historicalScopeUsesSourceOffsetDateAndKeepsNullCountsDifferentFromZero() {
        for (var unit : List.of(DAYS, WEEKS, MONTHS)) {
            var request = ProviderRequest.history(KEY, unit, DATE, DATE);
            assertTrue(request.uri().getRawPath().endsWith("/" + unit.name().toLowerCase(java.util.Locale.ROOT)
                    + "/1/2025-01-03/2025-01-03"));
            var reply = decode(request, bars(BAR), 1);
            assertEquals(COMPLETE, reply.state());
            var item = assertInstanceOf(ProviderPayloads.Candle.class, reply.items().getFirst());
            assertEquals(Instant.parse("2025-01-02T18:30:00Z"), item.sourceTime().orElseThrow());
            assertEquals(new BigDecimal("100.00000000000001"), item.close());
            assertTrue(item.volume().isEmpty());
            assertTrue(item.openInterest().isEmpty());
        }
        var zero = decode(HISTORY, bars(BAR.replace("null,null", "0,0")), 1);
        var bar = assertInstanceOf(ProviderPayloads.Candle.class, zero.items().getFirst());
        assertEquals(BigDecimal.ZERO, bar.openInterest().orElseThrow());
        assertEquals(BigDecimal.ZERO, bar.volume().orElseThrow());
        assertEquals(PARTIAL, decode(HISTORY, bars(BAR.replace("01-03", "01-02")), 1).state());
    }

    @Test
    void intradayHoldsFutureOrUnfinishedMinutesAndCannotBackfillEarlierDays() {
        var finished = BAR.replace("00:00:00+05:30", "09:59:00Z");
        assertEquals(COMPLETE, decode(INTRADAY, bars(finished), 1).state());
        for (var invalid : List.of("10:00:00Z", "10:01:00Z", "09:58:59Z")) {
            var reply = decode(INTRADAY, bars(finished + "," + finished.replace("09:59:00Z", invalid)), 2);
            assertEquals(PARTIAL, reply.state());
            assertEquals(1, reply.items().size());
        }
        var stale = decode(ProviderRequest.intraday(KEY, DATE.minusDays(1)),
                bars(finished.replace("01-03", "01-02")), 1);
        assertEquals(PARTIAL, stale.state());
        assertTrue(stale.items().isEmpty());
    }

    @Test
    void malformedTupleWrongCountOrRepeatedInstantIsNeverSilentlyRepaired() {
        for (var invalid : List.of(BAR.replace("100,101", "102,101"), BAR.replace("101,98", "101,101"),
                BAR.replace(",null,null", ""), BAR.replace("null,null", "100"), BAR.replace("null,null", "0,1,2"),
                BAR.replace("+05:30", ""), BAR.replace("null,null", "-1,2"), BAR.replace("null,null", "1,2.1"),
                BAR.replace("100,101", "\"100\",101"), BAR + "," + BAR.replace("00:00:00+05:30", "01:00:00+06:30"))) {
            assertThrows(ProviderPayloads.InvalidPayload.class, () -> decode(HISTORY, bars(invalid), 2));
        }
        assertThrows(ProviderPayloads.InvalidPayload.class, () -> decode(HISTORY, bars(BAR + "," + BAR), 1));
        assertEquals(EMPTY_UNCONFIRMED, decode(HISTORY, bars(""), 1).state());
    }

    private static String quote(String fields) { return "{\"display\":{" + fields + "}}"; }
    private static String bars(String rows) { return "{\"candles\":[" + rows + "]}"; }

    private static ProviderPayloads.Decoded decode(ProviderRequest request, String data, int maximum) {
        var body = ("{\"status\":\"success\",\"data\":" + data + "}").getBytes(StandardCharsets.UTF_8);
        var response = new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(), body);
        return ProviderPayloads.decode(request, response, maximum, RECEIVED, new ProviderPayloads.TextPermissions(false, false));
    }
}

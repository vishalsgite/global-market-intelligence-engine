package com.zerored.gmie.acquisition;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.GlobalMaster.Definition;
import com.zerored.gmie.acquisition.GlobalMaster.Edition;
import com.zerored.gmie.acquisition.ProviderPayloads.InvalidPayload;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;

class GlobalMasterTest {
    private static final Instant T = Instant.parse("2025-07-01T09:00:00Z");
    private static final String KEY = "GLOBAL_INDEX|Old Alias";
    private static final String INDEX = """
            {"weekly":false,"segment":"GLOBAL_INDEX","name":"Invented","exchange":"GLOBAL","country":"Example",
             "latency":"120 Seconds","instrument_key":"GLOBAL_INDEX|Old Alias","trading_symbol":"New Alias",
             "start_time":"6.30AM Monday","end_time":"2.45AM Saturday","week_days":"Mon-Fri","mtf_enabled":false}
            """.strip();
    private static final String INDICATOR = """
            {"weekly":false,"segment":"GLOBAL_INDICATOR","name":"Invented oil","exchange":"GLOBAL","country":"",
             "latency":"20 Seconds","instrument_key":"GLOBAL_INDICATOR|Example","trading_symbol":"Example",
             "start_time":"3.30AM Sunday","end_time":"2.35AM Saturday","week_days":"Sun-Fri","mtf_enabled":false,
             "isin":"","instrument_type":"","asset_symbol":"","underlying_symbol":"","exchange_token":"",
             "asset_key":"","underlying_key":"","asset_type":"","underlying_type":"","price_quote_unit":"",
             "lot_size":0,"freeze_quantity":0.0,"minimum_lot":0,"tick_size":0.0,"strike_price":0.0,
             "qty_multiplier":0.0,"mtf_bracket":0.0}
            """.strip();
    private static final Instrument CASH = new Instrument("cash", "venue", "holidays", Basis.CASH_INDEX,
            Unit.INDEX_POINTS, Optional.empty(), "evidence");

    @Test
    void compactAndExtendedExamplesPreserveOpaqueKeysAndRefreshLabelsWithoutInferringAuthority() {
        var master = decode(INDEX + "," + INDICATOR, T);
        assertTrue(master.sourceTime().isEmpty());
        assertEquals(T, master.received());
        assertEquals(2, master.entries().size());
        var row = master.entries().get(KEY);
        assertEquals("New Alias", row.tradingSymbol());
        assertEquals(Duration.ofSeconds(120), row.refresh());
        assertEquals(Duration.ofSeconds(20), master.entries().get("GLOBAL_INDICATOR|Example").refresh());
        assertEquals(Duration.ofSeconds(900), decode(INDEX.replace("120", "900"), T).entries().get(KEY).refresh());
        assertFalse(row.toString().contains("Invented"));
        assertThrows(UnsupportedOperationException.class, () -> master.entries().clear());
    }

    @Test
    void malformedOrDuplicateRowsInvalidateTheEntireMaster() {
        for (var row : List.of(INDEX, INDEX.replace("120", "900"),
                INDICATOR.replace("20 Seconds", "15 Seconds"), INDICATOR.replace("\"country\":\"\"", "\"country\":\"Example\""),
                INDICATOR.replace("\"lot_size\":0", "\"lot_size\":1"), INDICATOR.replace("\"isin\":\"\"", "\"isin\":null"),
                INDICATOR.replace("\"mtf_bracket\":0.0", "\"other\":0.0"), INDICATOR.replace("3.30AM", "3.60AM"),
                INDICATOR.replace("Sun-Fri", "Sat?"), INDICATOR.replace("\"weekly\":false", "\"weekly\":true"),
                INDICATOR.replace("\"mtf_enabled\":false", "\"mtf_enabled\":0"), INDICATOR.replace("\"exchange\":\"GLOBAL\",", ""),
                INDICATOR.replace("GLOBAL_INDICATOR|", "GLOBAL_INDEX|"), INDICATOR.replace("\"exchange\":\"GLOBAL\"", "\"exchange\":\"XX\""),
                INDICATOR.replace("\"country\":\"\"", "\"country\":\"\",\"country\":\"\""),
                INDICATOR.replace("\"name\":\"Invented oil\",", ""), INDICATOR.replace("Invented oil", "Bad\\nLine"))) {
            assertThrows(InvalidPayload.class, () -> decode(INDEX + "," + row, T));
        }
        assertThrows(InvalidPayload.class, () -> decode("", T));
        assertThrows(InvalidPayload.class, () -> decode(INDEX + "][ " + INDICATOR, T));
        assertThrows(InvalidPayload.class, () -> GlobalMaster.decode(gzip(INDEX), 4096, 1, T));
    }

    @Test
    void boundedSingleMemberRequiresCompleteTrailerCrcContentAndStrictUtf8() {
        var json = "[" + INDEX + "]";
        var file = gzip(json);
        assertEquals(1, GlobalMaster.decode(file, json.length(), 1, T).entries().size());
        var named = Arrays.copyOf(file, file.length + 2);
        named[3] = 8;
        named[10] = 'x';
        named[11] = 0;
        System.arraycopy(file, 10, named, 12, file.length - 10);
        assertEquals(decode(INDEX, T).digest(), GlobalMaster.decode(named, json.length(), 1, T).digest());
        assertThrows(InvalidPayload.class, () -> GlobalMaster.decode(file, json.length() - 1, 1, T));
        assertThrows(InvalidPayload.class, () -> GlobalMaster.decode(gzip("[" + INDEX + "," + INDICATOR + "]"), 4096, 1, T));
        var trailing = Arrays.copyOf(file, file.length + 1);
        var badCrc = file.clone();
        badCrc[file.length - 8] ^= 1;
        var wrongSize = file.clone();
        wrongSize[file.length - 4] ^= 1;
        var noMember = Arrays.copyOfRange(file, 10, file.length);
        var members = Arrays.copyOf(file, 2 * file.length);
        System.arraycopy(file, 0, members, file.length, file.length);
        var malformed = json.getBytes(UTF_8);
        malformed[json.indexOf("Invented")] = (byte) 0xff;
        for (var data : List.of(trailing, badCrc, wrongSize, noMember, members, gzip(malformed), Arrays.copyOf(file, 6),
                Arrays.copyOf(file, file.length - 1), gzip(json + " ".repeat(5000)), gzip("[" + INDEX))) {
            var error = assertThrows(InvalidPayload.class, () -> GlobalMaster.decode(data, 4096, 1, T));
            assertNull(error.getMessage());
            assertNull(error.getCause());
        }
    }

    @Test
    void retryKeepsFirstReceiptAndMissingConflictingOrRegressingEditionsCannotAdvance() {
        var master = decode(INDEX, T);
        var initial = first(master);
        var retry = gzip("[" + INDEX + "]");
        retry[4] ^= 1; // The archive modification time is neither economic time nor a revision.
        assertSame(initial, GlobalMaster.decode(retry, 4096, 1, T.plusSeconds(5)).dated(initial.edition(), Optional.of(initial)));
        assertThrows(IllegalArgumentException.class, () -> decode(INDICATOR, T).dated(initial.edition(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> decode(INDEX, T.minusSeconds(5)).dated(initial.edition(), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> decode(INDEX, T.plusSeconds(5)).dated(initial.edition(), Optional.empty()));
        var next = decode(INDICATOR, T.plusSeconds(2));
        var second = new Edition("v2", Optional.of("v1"), next.digest(), T, T, T.plusSeconds(10), T.plusSeconds(2), "clock");
        assertThrows(IllegalArgumentException.class, () -> next.dated(second, Optional.empty()));
        var revised = next.dated(second, Optional.of(initial));
        for (var invalid : List.of(new Edition("v1", Optional.of("v2"), next.digest(), T, T,
                        T.plusSeconds(10), T.plusSeconds(3), "clock"),
                new Edition("v3", Optional.of("v2"), next.digest(), T, T, T.plusSeconds(10), T.plusSeconds(2), "clock"),
                new Edition("v3", Optional.of("v2"), next.digest(), T, T.minusSeconds(1), T.plusSeconds(10), T.plusSeconds(3), "clock"))) {
            assertThrows(IllegalArgumentException.class, () -> next.dated(invalid, Optional.of(revised)));
        }
    }

    @Test
    void futureAmendmentsCannotChangeEarlierKnowledgeOrResurrectRemovedKeys() {
        var before = decode(INDEX, T);
        var replacement = decode(INDICATOR, T.plusSeconds(2));
        var change = T.plusSeconds(1);
        var visible = T.plusSeconds(3);
        var dated = replacement.dated(new Edition("v2", Optional.of("v1"), replacement.digest(), change, change,
                T.plusSeconds(5), visible, "clock"), Optional.of(first(before)));
        var old = definition(KEY, before, CASH);
        assertTrue(dated.bind(old, change, change, visible.minusNanos(1)).isPresent());
        assertTrue(dated.bind(old, change, change, visible).isEmpty());
        assertTrue(dated.bind(old, T, change, visible).isPresent());
        assertTrue(dated.bind(old, T, change.plusNanos(1), visible).isEmpty());
        assertTrue(dated.at(T.plusSeconds(5), T.plusSeconds(6)).isEmpty());
        assertTrue(dated.bind(definition(KEY, replacement, CASH), change, change, visible).isEmpty());
        var indicator = new Instrument("energy", "venue", "holidays", Basis.CONTINUOUS_INDICATOR,
                Unit.USD_PER_BARREL, Optional.of(Currency.getInstance("USD")), "proof");
        var added = definition("GLOBAL_INDICATOR|Example", replacement, indicator);
        assertTrue(dated.bind(added, change, change, visible.minusNanos(1)).isEmpty());
        assertTrue(dated.bind(added, change, change, visible).isPresent());
        assertTrue(dated.bind(definition("GLOBAL_INDICATOR|Example", replacement, CASH), change, change, visible).isEmpty());
        assertTrue(dated.bind(added, change, visible.plusNanos(1), visible).isEmpty());
    }

    @Test
    void exactKeyAndEditionRequiredButEquivalentEconomicDefinitionsRemainStableAcrossRefreshes() {
        var before = decode(INDEX, T);
        var after = decode(INDEX.replace("New Alias", "Another Alias"), T.plusSeconds(1));
        var revised = after.dated(new Edition("v2", Optional.of("v1"), after.digest(), T, T, T.plusSeconds(10),
                T.plusSeconds(1), "clock"), Optional.of(first(before)));
        var old = definition(KEY, before, CASH);
        var current = definition(KEY, after, CASH);
        var now = T.plusSeconds(2);
        assertTrue(revised.bind(old, T, T, now).isEmpty());
        assertEquals(old.boundInstrument(), revised.bind(current, T, T, now).orElseThrow());
        assertTrue(revised.bind(definition("GLOBAL_INDEX|Another Alias", after, CASH), T, T, now).isEmpty());
        for (var changed : List.of(new Definition(KEY, after.digest(), CASH, "u2", "s1", Optional.empty(), T, now, T, "proof"),
                new Definition(KEY, after.digest(), CASH, "u1", "s2", Optional.empty(), T, now, T, "proof"),
                definition(KEY, after, new Instrument("cash", "other", "holidays", Basis.CASH_INDEX, Unit.INDEX_POINTS,
                        Optional.empty(), "evidence")), definition("GLOBAL_INDEX|Another Alias", after, CASH))) {
            assertNotEquals(current.boundInstrument().identityEvidence(), changed.boundInstrument().identityEvidence());
        }
    }

    @Test
    void expiryAndDefinitionApplyToEachPointAndTheWholeHalfOpenCandle() {
        var master = decode(INDEX, T);
        var dated = first(master);
        var future = new Instrument("future", "venue", "holidays", Basis.FUTURES_CONTRACT, Unit.INDEX_POINTS,
                Optional.of(Currency.getInstance("USD")), "contract");
        var expiry = T.plusSeconds(3);
        var known = T.plusSeconds(4);
        var until = T.plusSeconds(10);
        var contract = new Definition(KEY, master.digest(), future, "u1", "s1", Optional.of(expiry), T, until, known, "clock");
        assertThrows(IllegalArgumentException.class, () -> definition(KEY, master, future));
        assertTrue(dated.bind(contract, T, expiry, known.minusNanos(1)).isEmpty());
        assertTrue(dated.bind(contract, T, expiry, known).isPresent());
        assertTrue(dated.bind(contract, T.minusNanos(1), expiry, known).isEmpty());
        assertTrue(dated.bind(contract, T, expiry.plusNanos(1), known).isEmpty());
        assertTrue(dated.bind(contract, expiry, expiry, known).isEmpty());
        var roll = new Definition(KEY, master.digest(), future, "u1", "s1", Optional.of(until), T, until, known, "clock");
        assertNotEquals(roll.boundInstrument().identityEvidence(), contract.boundInstrument().identityEvidence());
    }

    @Test
    void finiteHistoryRefusesOverflowWithoutSilentlyDroppingEarlierEditions() {
        var master = decode(INDEX, T);
        var head = first(master);
        for (int i = 2; i <= 64; i++) {
            var edition = new Edition("v" + i, Optional.of(head.edition().id()), master.digest(), T, T,
                    T.plusSeconds(100), T.plusSeconds(i), "clock");
            head = master.dated(edition, Optional.of(head));
        }
        var prior = Optional.of(head);
        var overflow = new Edition("v65", Optional.of("v64"), master.digest(), T, T, T.plusSeconds(100), T.plusSeconds(65), "clock");
        assertThrows(IllegalArgumentException.class, () -> master.dated(overflow, prior));
        assertEquals("v1", head.at(T, T).orElseThrow().edition().id());
        assertEquals("v64", head.at(T, T.plusSeconds(64)).orElseThrow().edition().id());
    }

    private static Definition definition(String key, GlobalMaster master, Instrument instrument) {
        return new Definition(key, master.digest(), instrument, "u1", "s1", Optional.empty(), T, T.plusSeconds(20), T, "proof");
    }

    private static GlobalMaster.Dated first(GlobalMaster master) {
        return master.dated(new Edition("v1", Optional.empty(), master.digest(), T.minusSeconds(1),
                T.minusSeconds(1), T.plusSeconds(20), T, "clock"), Optional.empty());
    }

    private static GlobalMaster decode(String rows, Instant received) {
        return GlobalMaster.decode(gzip("[" + rows + "]"), 4096, 4, received);
    }

    private static byte[] gzip(String json) {
        return gzip(json.getBytes(UTF_8));
    }

    private static byte[] gzip(byte[] bytes) {
        var sink = new ByteArrayOutputStream();
        try (var archive = new GZIPOutputStream(sink)) {
            archive.write(bytes);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return sink.toByteArray();
    }
}

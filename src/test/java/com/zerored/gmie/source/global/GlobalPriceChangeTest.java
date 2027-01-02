package com.zerored.gmie.source.global;

import static com.zerored.gmie.evidence.Observation.Unit.*;
import static com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis.*;
import static com.zerored.gmie.source.global.GlobalPriceChange.compare;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class GlobalPriceChangeTest {
    private static final Optional<Currency> USD = Optional.of(Currency.getInstance("USD"));
    private static final Instrument INDEX = new Instrument("index", "venue", "cal1",
            CASH_INDEX, INDEX_POINTS, Optional.empty(), "edition");
    private static final Instrument OIL = new Instrument("contract", "venue", "cal1",
            FUTURES_CONTRACT, USD_PER_BARREL, USD, "expiry1");
    private static final Instrument YIELD = new Instrument("rate", "venue", "cal1",
            YIELD_PERCENT, PERCENT, USD, "tenor1");

    @Test
    void gainsAndLossesCompoundOnThePriorAnchor() {
        var up = compare(INDEX, new BigDecimal("100"), INDEX, new BigDecimal("110")).orElseThrow();
        var down = compare(INDEX, new BigDecimal("110"), INDEX, new BigDecimal("99")).orElseThrow();
        assertEquals(new BigDecimal("10"), up.absolute());
        assertEquals(new BigDecimal("-11"), down.absolute());
        assertEquals(0, up.percentage().orElseThrow().compareTo(BigDecimal.TEN));
        assertEquals(0, down.percentage().orElseThrow().compareTo(BigDecimal.TEN.negate()));
        assertEquals(0.09531017980432486, up.logReturn().orElseThrow(), 1e-15);
        assertEquals(-0.01005033585350145, up.logReturn().orElseThrow() + down.logReturn().orElseThrow(), 1e-15);
        assertEquals(0, new BigDecimal("0.1").compareTo(up.ratio().orElseThrow()));
        assertTrue(up.basisPoints().isEmpty());
    }

    @Test
    void decimalDifferenceSurvivesNearEqualPricesAndLogarithmSurvivesNearTotalLoss() {
        var start = new BigDecimal("10000000000000000000");
        var tiny = compare(INDEX, start, INDEX, start.add(BigDecimal.ONE)).orElseThrow();
        assertEquals(BigDecimal.ONE, tiny.absolute());
        assertEquals(0, tiny.percentage().orElseThrow().compareTo(new BigDecimal("1e-17")));
        assertEquals(1e-19, tiny.logReturn().orElseThrow(), 1e-33);
        var fall = compare(INDEX, start, INDEX, new BigDecimal("0.000000000000000001")).orElseThrow();
        assertEquals(-85.19564844077969, fall.logReturn().orElseThrow(), 1e-12);
    }

    @Test
    void signedYieldsUseExactBasisPointsInsteadOfPriceReturns() {
        var yieldMove = compare(YIELD, new BigDecimal("0.125"), YIELD, new BigDecimal("-0.150")).orElseThrow();
        assertEquals(new BigDecimal("-0.275"), yieldMove.absolute());
        assertTrue(yieldMove.ratio().isEmpty());
        assertEquals(new BigDecimal("-27.5"), yieldMove.basisPoints().orElseThrow());
        assertTrue(yieldMove.logReturn().isEmpty());
        assertTrue(yieldMove.percentage().isEmpty());
        var positive = compare(YIELD, new BigDecimal("4.01"), YIELD, new BigDecimal("4.11")).orElseThrow();
        assertEquals(BigDecimal.TEN, positive.basisPoints().orElseThrow());
        assertTrue(positive.percentage().isEmpty());
        assertTrue(positive.logReturn().isEmpty());
    }

    @Test
    void nonPositiveFuturesOnlyHaveNativeDifferences() {
        for (var low : List.of(BigDecimal.ZERO, BigDecimal.TEN.negate())) {
            for (var change : List.of(compare(OIL, low, OIL, BigDecimal.ONE).orElseThrow(),
                    compare(OIL, BigDecimal.ONE, OIL, low).orElseThrow())) {
                assertEquals(BigDecimal.ONE.subtract(low), change.absolute().abs());
                assertTrue(change.logReturn().isEmpty());
                assertTrue(change.percentage().isEmpty());
                assertTrue(change.basisPoints().isEmpty());
            }
            assertTrue(compare(INDEX, low, INDEX, BigDecimal.ONE).isEmpty());
            assertTrue(compare(INDEX, BigDecimal.ONE, INDEX, low).isEmpty());
        }
    }

    @Test
    void missingValuesOversizeNumbersAndDefinitionChangesFailClosed() {
        for (var replacement : List.of(
                new Instrument("other", "venue", "cal1", FUTURES_CONTRACT, USD_PER_BARREL, USD, "expiry1"),
                new Instrument("contract", "venue2", "cal1", FUTURES_CONTRACT, USD_PER_BARREL, USD, "expiry1"),
                new Instrument("contract", "venue", "cal2", FUTURES_CONTRACT, USD_PER_BARREL, USD, "expiry1"),
                new Instrument("contract", "venue", "cal1", FUTURES_CONTRACT, USD_PER_BARREL, USD, "expiry2"),
                new Instrument("contract", "venue", "cal1", CONTINUOUS_INDICATOR, USD_PER_BARREL, USD, "expiry1"),
                new Instrument("contract", "venue", "cal1", FUTURES_CONTRACT, INDEX_POINTS, USD, "expiry1"))) {
            assertTrue(compare(OIL, BigDecimal.ONE, replacement, BigDecimal.TEN).isEmpty());
        }
        var foreign = new Instrument("rate", "venue", "cal1", YIELD_PERCENT, PERCENT,
                Optional.of(Currency.getInstance("INR")), "tenor1");
        assertTrue(compare(YIELD, BigDecimal.ONE, foreign, BigDecimal.ONE).isEmpty());
        assertTrue(compare(INDEX, BigDecimal.ONE, INDEX, null).isEmpty());
        assertTrue(compare(INDEX, new BigDecimal("1E+99999"), INDEX, BigDecimal.ONE).isEmpty());
        assertTrue(compare(INDEX, BigDecimal.ONE, INDEX, new BigDecimal("1E-99999")).isEmpty());
    }
}

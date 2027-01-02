package com.zerored.gmie.source.global;

import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Basis;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper.Instrument;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Optional;
import java.util.OptionalDouble;

/** B014 arithmetic for two independently qualified observations. No session, roll or close authority is inferred. */
public final class GlobalPriceChange {
    private GlobalPriceChange() { }

    /** Absolute is signed current minus previous in native units. Percentage is 100 times simple price return. */
    public record Result(BigDecimal absolute, Optional<BigDecimal> percentage, OptionalDouble logReturn,
                         Optional<BigDecimal> basisPoints) {
        /** Dimensionless B014 ratio, distinct from a percent or a yield delta. */
        public Optional<BigDecimal> ratio() { return percentage.map(value -> value.movePointLeft(2)); }
    }

    public static Optional<Result> compare(Instrument previous, BigDecimal previousValue,
                                           Instrument current, BigDecimal currentValue) {
        if (previous == null || !previous.equals(current) || !bounded(previousValue) || !bounded(currentValue)) {
            return Optional.empty();
        }
        var change = currentValue.subtract(previousValue);
        if (current.basis() == Basis.YIELD_PERCENT && current.unit() == Unit.PERCENT) {
            return Optional.of(new Result(change, Optional.empty(), OptionalDouble.empty(),
                    Optional.of(change.movePointRight(2))));
        }
        if (previousValue.signum() <= 0 || currentValue.signum() <= 0) {
            if (current.basis() != Basis.FUTURES_CONTRACT || current.unit() != Unit.USD_PER_BARREL) {
                return Optional.empty();
            }
            return Optional.of(new Result(change, Optional.empty(), OptionalDouble.empty(), Optional.empty()));
        }
        var percent = change.movePointRight(2).divide(previousValue, MathContext.DECIMAL128);
        // Form the bounded relative move in decimal first. For a fall, invert the ratio so a
        // near-total loss cannot round to -1 in binary64. Only the logarithm is approximate.
        var relative = change.abs().divide(previousValue.min(currentValue), MathContext.DECIMAL128);
        double logarithm = change.signum() * StrictMath.log1p(relative.doubleValue());
        return Optional.of(new Result(change, Optional.of(percent), OptionalDouble.of(logarithm), Optional.empty()));
    }

    private static boolean bounded(BigDecimal value) {
        return value != null && value.precision() <= 30 && Math.abs((long) value.scale()) <= 18;
    }
}

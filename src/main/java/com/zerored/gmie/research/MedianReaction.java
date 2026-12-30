package com.zerored.gmie.research;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Offline sensitivity calculation for one predeclared, matched, independent-block stratum.
 * Does not qualify a population, estimate power, infer causation or emit a feature.
 */
public final class MedianReaction {
    private MedianReaction() { }

    public enum Support { COMPLETE, MISSING, CONFOUNDED, DEPENDENT }
    public enum Equivalence { INSIDE, NOT_ESTABLISHED, INSUFFICIENT_EVIDENCE }
    public record Protocol(String version, String stratum, String unit, String marginEvidence, String powerStudy,
                           BigDecimal margin, BigDecimal alpha, int minimumBlocks) {
        public Protocol {
            identifier(version);
            identifier(stratum);
            identifier(unit);
            identifier(marginEvidence);
            identifier(powerStudy);
            bounded(margin);
            bounded(alpha);
            if (margin.signum() <= 0 || alpha.signum() <= 0 || alpha.compareTo(new BigDecimal("0.5")) >= 0
                    || minimumBlocks < 2 || minimumBlocks > 4096) throw new IllegalArgumentException("Invalid protocol");
        }
    }

    /** One frozen abnormal response per independent event block. Include every planned block. */
    public record Block(String id, String stratum, String unit, Support support, Optional<BigDecimal> abnormal) {
        public Block {
            identifier(id);
            identifier(stratum);
            identifier(unit);
            Objects.requireNonNull(support);
            abnormal.ifPresent(MedianReaction::bounded);
            if ((support == Support.COMPLETE) != abnormal.isPresent()) throw new IllegalArgumentException("Invalid support");
        }
    }
    public record Interval(BigDecimal lower, BigDecimal upper) { }
    public record Result(Protocol protocol, int planned, int complete, Optional<Interval> equivalenceInterval,
                         Optional<Interval> differenceInterval, Equivalence equivalence) { }

    public static Result evaluate(Protocol protocol, List<Block> population) {
        Objects.requireNonNull(protocol);
        if (population.size() > 4096) throw new IllegalArgumentException("Unbounded study");
        var blocks = List.copyOf(population);
        var seen = new HashSet<String>();
        for (var block : blocks) {
            if (!protocol.unit().equals(block.unit()) || !protocol.stratum().equals(block.stratum()) || !seen.add(block.id())) {
                throw new IllegalArgumentException("Mixed or repeated block");
            }
        }
        var sample = blocks.stream().flatMap(b -> b.abnormal().stream()).sorted().toList();
        if (sample.size() < protocol.minimumBlocks() || sample.size() != blocks.size()) {
            return new Result(protocol,blocks.size(),sample.size(),Optional.empty(),Optional.empty(),Equivalence.INSUFFICIENT_EVIDENCE);
        }
        var equivalence = interval(sample,protocol.alpha());
        var difference = interval(sample,protocol.alpha().divide(BigDecimal.TWO));
        var decision = equivalence.map(ci -> ci.lower().compareTo(protocol.margin().negate()) > 0
                && ci.upper().compareTo(protocol.margin()) < 0 ? Equivalence.INSIDE : Equivalence.NOT_ESTABLISHED);
        return new Result(protocol,blocks.size(),sample.size(),equivalence,difference,decision.orElse(Equivalence.INSUFFICIENT_EVIDENCE));
    }

    // Invert the sign test. Choose the narrowest central interval whose exact binomial tails
    // do not exceed the predeclared one-sided size. Never interpolate discrete order statistics.
    private static Optional<Interval> interval(List<BigDecimal> sample, BigDecimal tail) {
        int n = sample.size();
        var limit = tail.multiply(new BigDecimal(BigInteger.ONE.shiftLeft(n))).toBigInteger();
        var cumulative = BigInteger.ZERO;
        var coefficient = BigInteger.ONE;
        int index = -1;
        for (int k=0; k<n/2; k++) {
            cumulative = cumulative.add(coefficient);
            if (cumulative.compareTo(limit) > 0) break;
            index = k;
            coefficient = coefficient.multiply(BigInteger.valueOf(n-k)).divide(BigInteger.valueOf(k+1));
        }
        return index < 0 ? Optional.empty() : Optional.of(new Interval(sample.get(index),sample.get(n-1-index)));
    }

    private static void bounded(BigDecimal value) {
        if (value.precision() > 40 || Math.abs((long)value.scale()) > 60) throw new IllegalArgumentException("Numeric bound");
    }
}

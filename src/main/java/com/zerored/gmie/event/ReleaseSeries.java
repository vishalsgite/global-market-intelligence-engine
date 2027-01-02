package com.zerored.gmie.event;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventModel.Coordinates;
import com.zerored.gmie.event.EventModel.Measurement;
import com.zerored.gmie.event.EventTaxonomy.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.Objects;
import java.util.Optional;

/** Exact fixture series definitions and the only supported unit conversion. */
public final class ReleaseSeries {
    public static final String VERSION = "fixture-release-series-v1";

    private ReleaseSeries() { }

    public enum Frequency { DECISION, MONTHLY, QUARTERLY, ANNUAL, OTHER }
    public enum Adjustment { SEASONALLY_ADJUSTED, UNADJUSTED, NOT_APPLICABLE }

    public enum Unit {
        PERCENT_LEVEL(Observation.Unit.PERCENT), PERCENTAGE_POINTS(Observation.Unit.PERCENT),
        BASIS_POINTS(Observation.Unit.BASIS_POINTS), INDEX_POINTS(Observation.Unit.INDEX_POINTS),
        INR_CRORE(Observation.Unit.INR_CRORE), COUNT(Observation.Unit.COUNT);

        private final Observation.Unit observation;

        Unit(Observation.Unit observation) {
            this.observation = observation;
        }

        public Observation.Unit observationUnit() { return observation; }

        Optional<BigDecimal> convert(BigDecimal value, Unit target) {
            if (this == target) return Optional.of(value);
            if (this == BASIS_POINTS && target == PERCENTAGE_POINTS) return Optional.of(value.movePointLeft(2));
            if (this == PERCENTAGE_POINTS && target == BASIS_POINTS) return Optional.of(value.movePointRight(2));
            return Optional.empty();
        }

        Unit differenceUnit() { return this == PERCENT_LEVEL ? PERCENTAGE_POINTS : this; }
    }

    public record Definition(String nativeSeries, Field field, String component, String concept, String geography,
            String population, Optional<Currency> currency, Unit unit, Optional<Integer> baseYear, Adjustment adjustment,
            Frequency frequency, String basis, String methodology) {
        public Definition {
            nativeSeries = identifier(nativeSeries);
            Objects.requireNonNull(field);
            component = identifier(component);
            concept = identifier(concept);
            geography = identifier(geography);
            population = identifier(population);
            Objects.requireNonNull(currency);
            Objects.requireNonNull(unit);
            Objects.requireNonNull(baseYear);
            Objects.requireNonNull(adjustment);
            Objects.requireNonNull(frequency);
            basis = identifier(basis);
            methodology = identifier(methodology);
            if ((unit == Unit.INR_CRORE) != currency.filter(c -> c.getCurrencyCode().equals("INR")).isPresent()
                    || unit != Unit.INR_CRORE && currency.isPresent()
                    || baseYear.filter(year -> year < 1900 || year > 2100).isPresent()) {
                throw new IllegalArgumentException("Unsupported release currency, unit or base year");
            }
        }

        boolean matches(Measurement value, LocalDate period) {
            return nativeSeries.equals(value.series()) && unit.observationUnit() == value.unit()
                    && value.period().equals(Optional.of(period)) && geography.equals(value.geography())
                    && basis.equals(value.basis()) && baseYear.equals(value.baseYear());
        }
    }

    /** Coordinates belong to the existing event model. They select evidence and never mint a second event identity. */
    public record Key(Coordinates event, LocalDate period, Definition series) {
        public Key {
            Objects.requireNonNull(event);
            Objects.requireNonNull(period);
            Objects.requireNonNull(series);
            if (event.referencePeriod().filter(date -> !date.equals(period)).isPresent()
                    || !event.kind().fields().contains(series.field()) || series.field() == Field.CALENDAR) {
                throw new IllegalArgumentException("Inconsistent release period or component");
            }
        }

        boolean sameReleaseIdentity(Key other) {
            return sameFamily(other) && event.release().equals(other.event.release());
        }

        boolean comparablePrior(Key previous) {
            if (!previous.period.isBefore(period) || !series.equals(previous.series) || !sameFamily(previous)) return false;
            // A monthly YoY rate is still reported monthly. Do not bridge a missing release by
            // treating an older value as the previous period. Decisions have no inferred cadence.
            var months = ChronoUnit.MONTHS.between(YearMonth.from(previous.period), YearMonth.from(period));
            return switch (series.frequency()) {
                case MONTHLY -> months == 1;
                case QUARTERLY -> months == 3;
                case ANNUAL -> months == 12;
                case DECISION, OTHER -> true;
            };
        }

        private boolean sameFamily(Key previous) {
            return event.issuer().equals(previous.event.issuer()) && event.jurisdiction().equals(previous.event.jurisdiction())
                    && event.kind() == previous.event.kind() && event.subject().equals(previous.event.subject())
                    && event.decisionScope().equals(previous.event.decisionScope());
        }
    }
}

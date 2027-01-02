package com.zerored.gmie.event;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.EconomicValue;
import com.zerored.gmie.event.EventTaxonomy.Field;
import com.zerored.gmie.event.EventTaxonomy.Kind;
import com.zerored.gmie.event.EventTaxonomy.Stage;
import com.zerored.gmie.event.ReleaseSeries.Adjustment;
import com.zerored.gmie.event.ReleaseSeries.Frequency;
import com.zerored.gmie.event.ReleaseSeries.Key;
import com.zerored.gmie.event.ReleaseSeries.Unit;
import com.zerored.gmie.source.india.DomesticDocument;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.MospiGdpOfflineMapper;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Checks known native contracts before an edition-scoped fixture definition can authorize arithmetic. */
final class NativeReleaseSeries {
    static final String VERSION = "fixture-native-release-series-v2";
    private static final Pattern CPI = Pattern.compile("cpi:(general|food):all-india:(COMBINED|RURAL|URBAN):(2012|2024):(index|yoy)");
    private static final Pattern GDP = Pattern.compile("nas:all-india:(GDP|GVA):(CONSTANT|CURRENT):(2011|2022):(QUARTERLY|ANNUAL):(level|yoy)");

    private NativeReleaseSeries() { }

    static boolean matches(Key key, Stage stage, Observation observation, EconomicValue value) {
        var series = key.series();
        if (observation.sourceDocumentId().isEmpty() || !value.series().equals(series.nativeSeries())
                || !value.period().equals(key.period()) || value.unit() != series.unit().observationUnit()) {
            return false;
        }
        var schema = observation.provenance().orElseThrow().schemaVersion();
        if (schema.equals(MospiCpiOfflineMapper.SCHEMA)) return cpi(key, stage, observation, value);
        if (schema.equals(MospiGdpOfflineMapper.SCHEMA)) return gdp(key, value);
        if (schema.equals(RbiMpcOfflineMapper.SCHEMA)) return repo(key, stage, observation, value);
        // Reserved native series and families cannot bypass known contract checks via a generic schema.
        return !reservedSeries(value.series()) && key.event().kind() != Kind.CPI_RELEASE
                && key.event().kind() != Kind.GDP_RELEASE && series.field() != Field.REPO;
    }

    static boolean independentSeries(Observation fact, EconomicValue value) {
        return !reservedSeries(value.series()) && fact.provenance().filter(source ->
                !source.schemaVersion().equals(MospiCpiOfflineMapper.SCHEMA)
                        && !source.schemaVersion().equals(MospiGdpOfflineMapper.SCHEMA)
                        && !source.schemaVersion().equals(DomesticDocument.RATES_SCHEMA)
                        && !source.schemaVersion().equals(RbiMpcOfflineMapper.SCHEMA)).isPresent();
    }

    private static boolean reservedSeries(String value) {
        return value.startsWith("cpi:general:") || value.startsWith("cpi:food:")
                || value.startsWith("nas:all-india:") || value.startsWith("laf-policy-repo:") || value.startsWith("rbi-policy:");
    }

    /** The event view also needs the edition stage and price basis before any numerical pairing. */
    static boolean eventCompatible(EventModel.Definition definition, EventModel.Measurement measurement,
            Observation fact, EconomicValue value) {
        var schema = fact.provenance().map(Observation.Provenance::schemaVersion).orElse("");
        if (value.series().startsWith("cpi:food:") && !schema.equals(MospiCpiOfflineMapper.SCHEMA)) return false;
        if (schema.equals(MospiCpiOfflineMapper.SCHEMA)) {
            var reason = fact.claim().reason();
            if (!reason.startsWith("domestic-")) return true;
            return definition.coordinates().kind() == Kind.CPI_RELEASE && switch (reason) {
                case "domestic-cpi-PROVISIONAL" -> definition.stage() == Stage.PROVISIONAL;
                case "domestic-cpi-FINAL" -> definition.stage() == Stage.CONFIRMED && fact.claim().change() != Observation.Change.ORIGINAL;
                default -> false;
            };
        }
        if (!schema.equals(MospiGdpOfflineMapper.SCHEMA)) return !value.series().startsWith("nas:all-india:");
        var nativeSeries = GDP.matcher(value.series());
        if (!nativeSeries.matches()) return false;
        var ref = fact.claim().revision();
        var period = value.period();
        var quarterly = nativeSeries.group(4).equals("QUARTERLY");
        var level = nativeSeries.group(5).equals("level");
        return definition.coordinates().kind() == Kind.GDP_RELEASE && definition.coordinates().jurisdiction().equals("IN")
                && definition.coordinates().referencePeriod().equals(Optional.of(period)) && definition.field() == Field.GDP
                && period.getDayOfMonth() == 1 && (quarterly ? period.getMonthValue() % 3 == 1 : period.getMonthValue() == 4)
                && ref.sourceObservation().equals(value.series() + ":" + period)
                && definition.component().equals(nativeSeries.group(1).toLowerCase(Locale.ROOT))
                && measurement.geography().equals("all-india")
                && measurement.basis().equals(nativeSeries.group(2).equals("CONSTANT") ? "constant-prices" : "current-prices")
                && measurement.baseYear().equals(Optional.of(Integer.valueOf(nativeSeries.group(3))))
                && value.unit() == (level ? Observation.Unit.INR_CRORE : Observation.Unit.PERCENT)
                && (level ? value.value().signum() > 0 : value.value().compareTo(BigDecimal.valueOf(-100)) > 0)
                && MospiGdpOfflineMapper.vintage(ref.sourceEdition())
                        .filter(v -> v.quarterly() == quarterly && definition.stage() == (v.revised() ? Stage.CONFIRMED : Stage.PROVISIONAL)
                                && (!v.revised() || fact.claim().change() != Observation.Change.ORIGINAL)).isPresent();
    }

    private static boolean cpi(Key key, Stage stage, Observation fact, EconomicValue value) {
        var nativeSeries = CPI.matcher(value.series());
        if (!nativeSeries.matches()) return false;
        var series = key.series();
        var month = YearMonth.from(value.period());
        var index = nativeSeries.group(4).equals("index");
        var concept = nativeSeries.group(1).equals("general") ? "headline-cpi-" : "food-cpi-";
        return key.event().kind() == Kind.CPI_RELEASE && key.event().jurisdiction().equals("IN")
                && key.event().referencePeriod().equals(Optional.of(month.atDay(1))) && value.period().equals(month.atDay(1))
                && fact.claim().revision().sourceObservation().equals(value.series() + ":" + month)
                && series.geography().equals("all-india") && series.basis().equals("as-published")
                && series.population().equals(nativeSeries.group(2).toLowerCase(Locale.ROOT))
                && series.baseYear().equals(Optional.of(Integer.valueOf(nativeSeries.group(3))))
                && series.frequency() == Frequency.MONTHLY && series.adjustment() == Adjustment.UNADJUSTED
                && series.field() == (index ? Field.CPI_INDEX : Field.INFLATION)
                && series.concept().equals(concept + nativeSeries.group(4))
                && series.unit() == (index ? Unit.INDEX_POINTS : Unit.PERCENT_LEVEL)
                && (index ? value.value().signum() > 0 : value.value().compareTo(BigDecimal.valueOf(-100)) > 0)
                && (stage == Stage.PROVISIONAL || stage == Stage.CONFIRMED
                        && fact.claim().change() != Observation.Change.ORIGINAL);
    }

    private static boolean gdp(Key key, EconomicValue value) {
        var nativeSeries = GDP.matcher(value.series());
        if (!nativeSeries.matches()) return false;
        var series = key.series();
        var quarterly = nativeSeries.group(4).equals("QUARTERLY");
        var level = nativeSeries.group(5).equals("level");
        var concept = nativeSeries.group(1).equals("GDP") ? "gdp-market-" : "gva-basic-";
        return series.population().equals("total-economy")
                && series.frequency() == (quarterly ? Frequency.QUARTERLY : Frequency.ANNUAL)
                && series.adjustment() == Adjustment.UNADJUSTED && series.field() == Field.GDP
                && series.concept().equals(concept + nativeSeries.group(5))
                && series.unit() == (level ? Unit.INR_CRORE : Unit.PERCENT_LEVEL);
    }

    private static boolean repo(Key key, Stage stage, Observation fact, EconomicValue value) {
        var level = value.series().equals("laf-policy-repo:announced");
        if (!level && !value.series().equals("laf-policy-repo:announced-move")) return false;
        var series = key.series();
        return key.event().jurisdiction().equals("IN")
                && (key.event().kind() == Kind.SCHEDULED_MPC || key.event().kind() == Kind.OFF_CYCLE_MPC)
                && fact.claim().revision().sourceObservation().equals(key.event().release() + (level ? ":announced" : ":announced-move"))
                && stage == Stage.ANNOUNCED && series.field() == Field.REPO
                && series.concept().equals(level ? "policy-rate" : "repo-decision-change")
                && series.unit() == (level ? Unit.PERCENT_LEVEL : Unit.BASIS_POINTS)
                && series.baseYear().isEmpty() && series.frequency() == Frequency.DECISION
                && series.adjustment() == Adjustment.NOT_APPLICABLE && series.basis().equals("as-published")
                && series.geography().equals("all-india") && series.population().equals("eligible-facility");
    }
}

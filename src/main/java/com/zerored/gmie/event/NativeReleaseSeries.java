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
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import java.time.YearMonth;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Checks known native contracts before an edition-scoped fixture definition can authorize arithmetic. */
final class NativeReleaseSeries {
    static final String VERSION = "fixture-native-release-series-v1";
    private static final Pattern CPI = Pattern.compile("cpi:general:all-india:(COMBINED|RURAL|URBAN):(2012|2024):(index|yoy)");

    private NativeReleaseSeries() { }

    static boolean matches(Key key, Stage stage, Observation observation, EconomicValue value) {
        var series = key.series();
        if (observation.sourceDocumentId().isEmpty() || !value.series().equals(series.nativeSeries())
                || !value.period().equals(key.period()) || value.unit() != series.unit().observationUnit()) {
            return false;
        }
        var schema = observation.provenance().orElseThrow().schemaVersion();
        if (schema.equals(MospiCpiOfflineMapper.SCHEMA)) return cpi(key, stage, observation, value);
        if (schema.equals(RbiMpcOfflineMapper.SCHEMA)) return repo(key, stage, observation, value);
        // Reserved native series and families cannot bypass known contract checks via a generic schema.
        return !reservedSeries(value.series()) && key.event().kind() != Kind.CPI_RELEASE && series.field() != Field.REPO;
    }

    static boolean independentSeries(Observation fact, EconomicValue value) {
        return !reservedSeries(value.series()) && fact.provenance().filter(source ->
                !source.schemaVersion().equals(MospiCpiOfflineMapper.SCHEMA)
                        && !source.schemaVersion().equals(RbiMpcOfflineMapper.SCHEMA)).isPresent();
    }

    private static boolean reservedSeries(String value) {
        return value.startsWith("cpi:general:") || value.startsWith("laf-policy-repo:");
    }

    private static boolean cpi(Key key, Stage stage, Observation fact, EconomicValue value) {
        var nativeSeries = CPI.matcher(value.series());
        if (!nativeSeries.matches()) return false;
        var series = key.series();
        var month = YearMonth.from(value.period());
        var index = nativeSeries.group(3).equals("index");
        return key.event().kind() == Kind.CPI_RELEASE && key.event().jurisdiction().equals("IN")
                && key.event().referencePeriod().equals(Optional.of(month.atDay(1))) && value.period().equals(month.atDay(1))
                && fact.claim().revision().sourceObservation().equals(value.series() + ":" + month)
                && series.geography().equals("all-india") && series.basis().equals("as-published")
                && series.population().equals(nativeSeries.group(1).toLowerCase(Locale.ROOT))
                && series.baseYear().equals(Optional.of(Integer.valueOf(nativeSeries.group(2))))
                && series.frequency() == Frequency.MONTHLY && series.adjustment() == Adjustment.UNADJUSTED
                && series.field() == (index ? Field.CPI_INDEX : Field.INFLATION)
                && series.concept().equals(index ? "headline-cpi-index" : "headline-cpi-yoy")
                && series.unit() == (index ? Unit.INDEX_POINTS : Unit.PERCENT_LEVEL)
                && (stage == Stage.PROVISIONAL || stage == Stage.CONFIRMED
                        && fact.claim().change() != Observation.Change.ORIGINAL);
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

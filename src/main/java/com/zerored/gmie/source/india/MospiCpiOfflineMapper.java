package com.zerored.gmie.source.india;

import static com.zerored.gmie.evidence.Observation.Unit.INDEX_POINTS;
import static com.zerored.gmie.evidence.Observation.Unit.PERCENT;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.india.OfflineEconomicRelease.DecimalField;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Edition;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Expectation;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Normalized;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Offline All-India general CPI and consumer food price fields. Release identity and statistical series are separate. */
public final class MospiCpiOfflineMapper {
    public static final String SCHEMA = "fixture-cpi-general-fields-v1";

    public enum Population { RURAL, URBAN, COMBINED }
    public enum Geography { ALL_INDIA }
    public enum Stage { PROVISIONAL, FINAL }
    public enum SeriesBasis { AS_PUBLISHED, LINKED_BACK_SERIES }

    public record ExtractedRow(YearMonth period, Population population, int baseYear, Stage stage,
            SeriesBasis basis, Edition edition, Optional<DecimalField> index, Optional<DecimalField> inflation) { }

    public record ExtractedRelease(Publication publication, ExtractedRow headline,
            Optional<ExtractedRow> previousPeriodRevision) { }

    public record Row(YearMonth period, Geography geography, Population population, int baseYear,
            Stage stage, Edition edition, Optional<BigDecimal> indexPoints, Optional<BigDecimal> reportedInflationPercent) { }

    public record Release(Publication publication, Row headline, Optional<Row> previousPeriodRevision,
            Expectation expectation) { }

    private final SourceCatalog.Dataset dataset;
    private final Set<Integer> qualifiedFixtureBases;

    public MospiCpiOfflineMapper(SourceCatalog.Dataset dataset, Set<Integer> qualifiedFixtureBases) {
        this.dataset = OfflineEconomicRelease.bind(dataset, SCHEMA);
        this.qualifiedFixtureBases = Set.copyOf(qualifiedFixtureBases);
        if (this.qualifiedFixtureBases.isEmpty() || !Set.of(2012, 2024).containsAll(this.qualifiedFixtureBases)) {
            throw new IllegalArgumentException("Unsupported headline CPI base configuration");
        }
    }

    public Normalized<Release> map(ExtractedRelease input) {
        return map(input, "general");
    }

    /** Consumer Food Price Index. Separate native population, never a substitute for headline CPI. */
    public Normalized<Release> mapFood(ExtractedRelease input) {
        return map(input, "food");
    }

    private Normalized<Release> map(ExtractedRelease input, String group) {
        var publication = input.publication();
        OfflineEconomicRelease.check(dataset, publication);
        var headline = row(input.headline());
        var previous = input.previousPeriodRevision().map(this::row);
        if (previous.filter(p -> !p.period().equals(headline.period().minusMonths(1))
                || p.baseYear() != headline.baseYear() || p.population() != headline.population()
                || p.edition().change() == Observation.Change.ORIGINAL
                || p.edition().change() == Observation.Change.REPRINT).isPresent()) {
            throw new IllegalArgumentException("Previous-period revision differs from the headline series or lineage");
        }
        var facts = new ArrayList<Observation>(4);
        addFacts(group, publication, headline, facts);
        previous.ifPresent(row -> addFacts(group, publication, row, facts));
        return new Normalized<>(new Release(publication, headline, previous, Expectation.UNAVAILABLE), facts);
    }

    private Row row(ExtractedRow source) {
        if (!qualifiedFixtureBases.contains(source.baseYear()) || source.basis() != SeriesBasis.AS_PUBLISHED) {
            throw new IllegalArgumentException("CPI base is unqualified or represents linked historical values");
        }
        var stage = Objects.requireNonNull(source.stage());
        var edition = Objects.requireNonNull(source.edition());
        if (stage == Stage.FINAL && edition.change() == Observation.Change.ORIGINAL) {
            throw new IllegalArgumentException("Final CPI requires explicit predecessor evidence");
        }
        var index = source.index().map(field -> field.in(INDEX_POINTS));
        var inflation = source.inflation().map(field -> field.in(PERCENT));
        if (index.filter(value -> value.signum() <= 0).isPresent()
                || inflation.filter(value -> value.compareTo(BigDecimal.valueOf(-100)) <= 0).isPresent()
                || index.isEmpty() && inflation.isEmpty()) {
            throw new IllegalArgumentException("CPI row lacks valid headline measures");
        }
        return new Row(Objects.requireNonNull(source.period()), Geography.ALL_INDIA,
                Objects.requireNonNull(source.population()), source.baseYear(), stage, edition, index, inflation);
    }

    private static void addFacts(String group, Publication publication, Row row, List<Observation> facts) {
        row.indexPoints().ifPresent(value -> facts.add(fact(group, publication, row, "index", value, INDEX_POINTS)));
        row.reportedInflationPercent().ifPresent(value -> facts.add(fact(group, publication, row, "yoy", value, PERCENT)));
    }

    private static Observation fact(String group, Publication publication, Row row, String measure, BigDecimal value, Observation.Unit unit) {
        var series = "cpi:" + group + ":all-india:" + row.population().name() + ":" + row.baseYear() + ":" + measure;
        return OfflineEconomicRelease.fact(publication, row.edition(), series + ":" + row.period(),
                new Observation.EconomicValue(series, row.period().atDay(1), value, unit));
    }
}

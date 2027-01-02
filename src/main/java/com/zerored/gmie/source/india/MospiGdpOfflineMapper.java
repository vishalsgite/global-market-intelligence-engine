package com.zerored.gmie.source.india;

import static com.zerored.gmie.evidence.Observation.Unit.INR_CRORE;
import static com.zerored.gmie.evidence.Observation.Unit.PERCENT;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.india.OfflineEconomicRelease.DecimalField;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Edition;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Expectation;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Normalized;
import com.zerored.gmie.source.india.OfflineEconomicRelease.Publication;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Invented, explicitly extracted all-India statement totals. No PDF reader, back-series splice or inferred growth. */
public final class MospiGdpOfflineMapper {
    public static final String SCHEMA = "fixture-gdp-fields-v1";
    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    public enum Aggregate { GDP, GVA } // GDP at market prices and GVA at basic prices
    public enum Prices { CONSTANT, CURRENT }
    public enum Span { Q1, Q2, Q3, Q4, FY }

    public enum Vintage {
        QUARTERLY, QUARTERLY_REVISED, FIRST_ADVANCE, SECOND_ADVANCE, PROVISIONAL, FIRST_REVISED, FINAL;

        public boolean quarterly() { return this == QUARTERLY || this == QUARTERLY_REVISED; }
        public boolean revised() { return this == QUARTERLY_REVISED || this == FIRST_REVISED || this == FINAL; }
    }

    /** The first year in the April–March label, including for Q4 in the following calendar year. */
    public record Period(int fiscalYear, Span span) {
        public Period {
            Objects.requireNonNull(span);
            if (fiscalYear < 2011 || fiscalYear > 2100) throw new IllegalArgumentException("Unsupported fiscal year");
        }

        public LocalDate start() {
            return LocalDate.of(fiscalYear, 4, 1).plusMonths(switch (span) {
                case Q1, FY -> 0;
                case Q2 -> 3;
                case Q3 -> 6;
                case Q4 -> 9;
            });
        }

        public LocalDate until() { return start().plusMonths(span == Span.FY ? 12 : 3); }
    }

    public record ExtractedRow(Period period, Aggregate aggregate, Prices prices, int baseYear, Vintage vintage,
            Edition edition, Optional<DecimalField> level, Optional<DecimalField> yoy) { }

    public record ExtractedRelease(Publication publication, List<ExtractedRow> rows) {
        public ExtractedRelease {
            if (rows.isEmpty() || rows.size() > 64) throw new IllegalArgumentException("Expected bounded statement rows");
            rows = List.copyOf(rows);
        }
    }

    public record Row(Period period, Aggregate aggregate, Prices prices, int baseYear, Vintage vintage,
            Edition edition, Optional<BigDecimal> levelInrCrore, Optional<BigDecimal> reportedYoyPercent) { }

    public record Release(Publication publication, List<Row> rows, Expectation expectation) {
        public Release { rows = List.copyOf(rows); }
    }

    private final SourceCatalog.Dataset dataset;
    private final Set<Integer> bases;

    public MospiGdpOfflineMapper(SourceCatalog.Dataset dataset, Set<Integer> qualifiedFixtureBases) {
        this.dataset = OfflineEconomicRelease.bind(dataset, SCHEMA);
        bases = Set.copyOf(qualifiedFixtureBases);
        if (bases.isEmpty() || !Set.of(2011, 2022).containsAll(bases)) {
            throw new IllegalArgumentException("Unsupported national accounts base");
        }
    }

    /** The stage travels with the edition, leaving the series and logical identity stable during ordinary revisions. */
    public static Optional<Vintage> vintage(String edition) {
        int split = edition.indexOf(':');
        if (split < 1 || !edition.substring(split + 1).matches("[A-Za-z0-9][A-Za-z0-9_.-]*")) return Optional.empty();
        try {
            return Optional.of(Vintage.valueOf(edition.substring(0, split)));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }

    public Normalized<Release> map(ExtractedRelease input) {
        var publication = input.publication();
        OfflineEconomicRelease.check(dataset, publication);
        publication.published().flatMap(stamp -> stamp.bounds()).ifPresent(bounds -> {
            if (!publication.displayedDate().equals(LocalDate.ofInstant(bounds.earliest(), INDIA))
                    || !publication.displayedDate().equals(LocalDate.ofInstant(bounds.latest(), INDIA))
                    || publication.received().filter(at -> at.isBefore(bounds.earliest())).isPresent()) {
                throw new IllegalArgumentException("Inconsistent national accounts release clocks");
            }
        });
        var rows = new ArrayList<Row>();
        var observations = new ArrayList<Observation>();
        record Coordinate(Period period, Aggregate aggregate, Prices prices) { }
        var seen = new HashSet<Coordinate>();
        int base = input.rows().getFirst().baseYear();
        for (var raw : input.rows()) {
            if (!bases.contains(base) || raw.baseYear() != base || raw.period().fiscalYear() < base
                    || !seen.add(new Coordinate(raw.period(), raw.aggregate(), raw.prices()))) {
                throw new IllegalArgumentException("Unqualified base, back series or duplicate statement coordinate");
            }
            checkVintage(raw, publication.displayedDate());
            var level = raw.level().map(field -> field.in(INR_CRORE));
            var growth = raw.yoy().map(field -> field.in(PERCENT));
            if (level.isEmpty() && growth.isEmpty() || level.filter(value -> value.signum() <= 0).isPresent()
                    || growth.filter(value -> value.compareTo(BigDecimal.valueOf(-100)) <= 0).isPresent()) {
                throw new IllegalArgumentException("Expected a positive aggregate or a reported year-on-year change");
            }
            var row = new Row(raw.period(), Objects.requireNonNull(raw.aggregate()), Objects.requireNonNull(raw.prices()),
                    base, raw.vintage(), raw.edition(), level, growth);
            rows.add(row);
            level.ifPresent(value -> observations.add(fact(publication, row, "level", value, INR_CRORE)));
            growth.ifPresent(value -> observations.add(fact(publication, row, "yoy", value, PERCENT)));
        }
        return new Normalized<>(new Release(publication, rows, Expectation.UNAVAILABLE), observations);
    }

    private static void checkVintage(ExtractedRow row, LocalDate date) {
        var stage = Objects.requireNonNull(row.vintage());
        var edition = row.edition();
        boolean advance = stage == Vintage.FIRST_ADVANCE || stage == Vintage.SECOND_ADVANCE;
        if (stage.quarterly() != (row.period().span() != Span.FY)
                || date.isBefore(advance ? row.period().start() : row.period().until())
                || vintage(edition.version()).orElse(null) != stage) {
            throw new IllegalArgumentException("Mismatched vintage, reference period or edition");
        }
        var previous = edition.predecessor().flatMap(MospiGdpOfflineMapper::vintage).orElse(null);
        boolean valid = switch (edition.change()) {
            case ORIGINAL -> stage == Vintage.QUARTERLY || stage == Vintage.FIRST_ADVANCE;
            case CORRECTION, REPRINT -> previous == stage;
            case REVISION -> previous == stage || switch (stage) {
                case QUARTERLY_REVISED -> previous == Vintage.QUARTERLY;
                case SECOND_ADVANCE -> previous == Vintage.FIRST_ADVANCE;
                case PROVISIONAL -> previous == Vintage.SECOND_ADVANCE;
                case FIRST_REVISED -> previous == Vintage.PROVISIONAL;
                case FINAL -> previous == Vintage.FIRST_REVISED;
                default -> false;
            };
            case WITHDRAWAL -> false;
        };
        if (!valid) throw new IllegalArgumentException("Unsupported national accounts predecessor");
    }

    private static Observation fact(Publication publication, Row row, String measure, BigDecimal value, Observation.Unit unit) {
        var series = "nas:all-india:" + row.aggregate() + ":" + row.prices() + ":" + row.baseYear()
                + (row.vintage().quarterly() ? ":QUARTERLY:" : ":ANNUAL:") + measure;
        var start = row.period().start();
        return OfflineEconomicRelease.fact(publication, row.edition(), series + ":" + start,
                new Observation.EconomicValue(series, start, value, unit));
    }
}

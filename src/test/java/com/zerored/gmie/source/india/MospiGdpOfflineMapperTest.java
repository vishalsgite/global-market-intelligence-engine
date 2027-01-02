package com.zerored.gmie.source.india;

import static com.zerored.gmie.evidence.Observation.Change.*;
import static com.zerored.gmie.evidence.Observation.Unit.*;
import static com.zerored.gmie.source.india.MospiGdpOfflineMapper.*;
import static com.zerored.gmie.source.india.MospiGdpOfflineMapper.Aggregate.*;
import static com.zerored.gmie.source.india.MospiGdpOfflineMapper.Prices.*;
import static com.zerored.gmie.source.india.MospiGdpOfflineMapper.Span.*;
import static com.zerored.gmie.source.india.MospiGdpOfflineMapper.Vintage.*;
import static com.zerored.gmie.source.india.OfflineEconomicRelease.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.temporal.TemporalEvidence.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MospiGdpOfflineMapperTest {
    private static final Dataset DATA = new Dataset(new DatasetId(new ProviderId(Family.SYNTHETIC, "fixture"),
            "event-memory-gdp"), Route.IN_MEMORY, Set.of(Capability.PUBLICATION), Set.of(Category.ECONOMIC),
            Qualification.QUALIFIED, SCHEMA, "test-only");
    private static final MospiGdpOfflineMapper MAPPER = new MospiGdpOfflineMapper(DATA, Set.of(2011, 2022));
    private static final Instant AT = Instant.parse("2026-11-30T10:30:00Z");
    private static final LocalDate DATE = LocalDate.of(2026, 11, 30);
    private static final Edition INITIAL = new Edition("QUARTERLY:v1", ORIGINAL, Optional.empty());
    private static final Period QUARTER = new Period(2026, Q2);
    private static final Optional<DecimalField> LEVEL = Optional.of(new DecimalField("1234567.25", INR_CRORE));
    private static final Optional<DecimalField> GROWTH = Optional.of(new DecimalField("-1.375", PERCENT));

    @Test
    void fourDistinctAggregatesPreserveSourcePrecisionAndUnitsWithoutInferringAnExpectation() {
        var rows = new ArrayList<ExtractedRow>();
        for (var aggregate : List.of(GDP, GVA)) {
            for (var prices : List.of(CURRENT, CONSTANT)) {
                rows.add(new ExtractedRow(QUARTER, aggregate, prices, 2022, QUARTERLY, INITIAL, LEVEL, GROWTH));
            }
        }
        var result = MAPPER.map(new ExtractedRelease(publication(), rows));
        assertEquals(Expectation.UNAVAILABLE, result.contract().expectation());
        assertEquals(8, result.observations().stream().map(o -> o.claim().revision().logicalId()).distinct().count());
        assertEquals("nas:all-india:GDP:CURRENT:2022:QUARTERLY:level:2026-07-01",
                result.observations().getFirst().claim().revision().sourceObservation());
        for (var fact : result.observations()) {
            var value = assertInstanceOf(Observation.EconomicValue.class, fact.value().orElseThrow());
            assertEquals(LocalDate.of(2026, 7, 1), value.period());
            boolean level = value.series().endsWith(":level");
            assertEquals(level ? INR_CRORE : PERCENT, value.unit());
            assertEquals(new BigDecimal(level ? "1234567.25" : "-1.375"), value.value());
            assertEquals("fixture-document", fact.provenance().orElseThrow().documentReference().orElseThrow());
        }
    }

    @Test
    void aprilYearAndFirstQuarterAreDifferentSeriesAndFourthQuarterCrossesCalendarYear() {
        assertEquals(LocalDate.of(2026, 1, 1), new Period(2025, Q4).start());
        assertEquals(LocalDate.of(2026, 4, 1), new Period(2025, Q4).until());
        var quarterly = row(new Period(2025, Q1), QUARTERLY, INITIAL);
        var annual = row(new Period(2025, FY), FIRST_ADVANCE, new Edition("FIRST_ADVANCE:v1", ORIGINAL, Optional.empty()));
        var facts = map(quarterly, annual);
        assertEquals(2, facts.size());
        assertNotEquals(facts.getFirst().claim().revision().logicalId(), facts.getLast().claim().revision().logicalId());
        assertEquals("nas:all-india:GDP:CONSTANT:2022:ANNUAL:yoy:2025-04-01",
                facts.getLast().claim().revision().sourceObservation());
    }

    @Test
    void subsequentAnnualEstimatesAndQuarterlyRevisionsStayOnTheirOwnLineage() {
        var period = new Period(2023, FY);
        Observation previous = null;
        for (var stage : List.of(FIRST_ADVANCE, SECOND_ADVANCE, PROVISIONAL, FIRST_REVISED, FINAL)) {
            var parent = Optional.ofNullable(previous).map(o -> o.claim().revision().sourceEdition());
            var edition = new Edition(stage + ":v1", previous == null ? ORIGINAL : REVISION, parent);
            var current = map(row(period, stage, edition)).getFirst();
            if (previous != null) assertEquals(previous.claim().revision(), current.claim().predecessor().orElseThrow());
            assertEquals(stage, vintage(current.claim().revision().sourceEdition()).orElseThrow());
            previous = current;
        }
        var first = map(row(QUARTER, QUARTERLY, INITIAL)).getFirst();
        var change = new Edition("QUARTERLY_REVISED:v2", REVISION, Optional.of(INITIAL.version()));
        var revised = map(row(QUARTER, QUARTERLY_REVISED, change)).getFirst();
        assertEquals(first.claim().revision(), revised.claim().predecessor().orElseThrow());
        var fix = new Edition("QUARTERLY_REVISED:v3", CORRECTION, Optional.of(change.version()));
        assertEquals(revised.claim().revision(), map(row(QUARTER, QUARTERLY_REVISED, fix)).getFirst()
                .claim().predecessor().orElseThrow());
    }

    @Test
    void samePeriodOnAnotherBaseIsNotARevisionOrALinkedBackSeries() {
        var one = row(QUARTER, QUARTERLY, INITIAL);
        var old = new ExtractedRow(QUARTER, GDP, CONSTANT, 2011, QUARTERLY, INITIAL, Optional.empty(), GROWTH);
        assertNotEquals(map(one).getFirst().claim().revision().logicalId(), map(old).getFirst().claim().revision().logicalId());
        assertThrows(IllegalArgumentException.class, () -> map(old, one));
        assertThrows(IllegalArgumentException.class, () -> map(row(new Period(2021, Q1), QUARTERLY, INITIAL)));
        assertThrows(IllegalArgumentException.class, () -> new MospiGdpOfflineMapper(DATA, Set.of(2024)));
        var restricted = new MospiGdpOfflineMapper(DATA, Set.of(2022));
        assertThrows(IllegalArgumentException.class, () -> restricted.map(new ExtractedRelease(publication(), List.of(old))));
    }

    @Test
    void contradictoryCoordinatesUnitsMeasuresAndStagesDoNotProducePartialFacts() {
        var good = row(QUARTER, QUARTERLY, INITIAL);
        assertThrows(IllegalArgumentException.class, () -> map(good, good));
        for (var bad : List.of(row(new Period(2026, Q3), QUARTERLY, INITIAL),
                row(new Period(2025, FY), QUARTERLY, INITIAL),
                row(QUARTER, QUARTERLY_REVISED, INITIAL),
                row(QUARTER, QUARTERLY_REVISED, new Edition("QUARTERLY_REVISED:v2", REVISION, Optional.of("FINAL:v1"))),
                row(new Period(2025, FY), FINAL, new Edition("FINAL:v1", ORIGINAL, Optional.empty())),
                new ExtractedRow(QUARTER, GDP, CURRENT, 2022, QUARTERLY, INITIAL, Optional.empty(), Optional.empty()),
                new ExtractedRow(QUARTER, GDP, CURRENT, 2022, QUARTERLY, INITIAL, GROWTH, LEVEL),
                new ExtractedRow(QUARTER, GDP, CURRENT, 2022, QUARTERLY, INITIAL, LEVEL,
                        Optional.of(new DecimalField("-100", PERCENT))),
                new ExtractedRow(QUARTER, GDP, CURRENT, 2022, QUARTERLY, INITIAL,
                        Optional.of(new DecimalField("0", INR_CRORE)), GROWTH))) {
            assertThrows(IllegalArgumentException.class, () -> map(bad));
        }
    }

    @Test
    void plannedDateAndEmbargoAreNeitherActualPublicationNorQualifiedReceipt() {
        var row = row(QUARTER, QUARTERLY, INITIAL);
        var temporal = map(row).getFirst().temporal();
        assertEquals(AT.plusSeconds(1), temporal.clocks().get(Field.SOURCE_PUBLICATION).bounds().orElseThrow().earliest());
        assertFalse(temporal.at(cut(AT.plusSeconds(3)), Duration.ZERO).eligible());
        assertTrue(temporal.at(cut(AT.plusSeconds(3).plusNanos(1)), Duration.ZERO).eligible());
        var dateOnly = new Publication(DATA.id(), SCHEMA, "release", "document", DATE,
                Optional.of(AT), Optional.of(AT), Optional.empty(), Optional.of(AT.plusSeconds(2)), Optional.of(AT.plusSeconds(3)));
        var unresolved = MAPPER.map(new ExtractedRelease(dateOnly, List.of(row))).observations().getFirst().temporal();
        assertFalse(unresolved.clocks().containsKey(Field.AVAILABILITY));
        assertFalse(unresolved.at(cut(AT.plusSeconds(120)), Duration.ZERO).eligible());
        var wrongDay = new Publication(DATA.id(), SCHEMA, "release", "document", DATE.minusDays(1),
                Optional.empty(), Optional.empty(), publication().published(), Optional.empty(), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> MAPPER.map(new ExtractedRelease(wrongDay, List.of(row))));
        var early = new Publication(DATA.id(), SCHEMA, "release", "document", DATE,
                Optional.empty(), Optional.empty(), publication().published(), Optional.of(AT), Optional.of(AT));
        assertThrows(IllegalArgumentException.class, () -> MAPPER.map(new ExtractedRelease(early, List.of(row))));
    }

    private static ExtractedRow row(Period period, Vintage stage, Edition edition) {
        return new ExtractedRow(period, GDP, CONSTANT, 2022, stage, edition, Optional.empty(), GROWTH);
    }

    private static List<Observation> map(ExtractedRow... rows) {
        return MAPPER.map(new ExtractedRelease(publication(), List.of(rows))).observations();
    }

    private static Publication publication() {
        return new Publication(DATA.id(), SCHEMA, "fixture-release", "fixture-document", DATE,
                Optional.of(AT.minusSeconds(30)), Optional.of(AT),
                Optional.of(Stamp.exact(AT.plusSeconds(1), Origin.SYNTHETIC, "published")),
                Optional.of(AT.plusSeconds(2)), Optional.of(AT.plusSeconds(3)));
    }

    private static Cut cut(Instant time) {
        return new Cut(time, time, Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
    }
}

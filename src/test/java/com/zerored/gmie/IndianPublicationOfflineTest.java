package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.evidence.Observation.Unit.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper.*;
import com.zerored.gmie.source.india.OfflineEconomicRelease.*;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Invented field inputs. No test contains an official provider payload or fetches a document. */
class IndianPublicationOfflineTest {
    private static final LocalDate DAY = LocalDate.of(2025, 1, 3);
    private static final YearMonth MONTH = YearMonth.of(2024, 12);
    private static final Dataset MPC = offline("fixture-mpc", RbiMpcOfflineMapper.SCHEMA);
    private static final Dataset CPI = offline("fixture-cpi", MospiCpiOfflineMapper.SCHEMA);
    private static final Edition ORIGINAL = edition("first", Observation.Change.ORIGINAL, null);

    @Test
    void mpcResolutionPreservesReportedUnitsAndThreeDistinctFacts() {
        var release = publication(MPC, "fixture-decision-document", 1, 4, 5);
        var result = new RbiMpcOfflineMapper(MPC).map(mpc(release, DocumentKind.MPC_RESOLUTION, ORIGINAL,
                amount("4.125", PERCENT), Optional.of(amount("4.00", PERCENT)), Optional.of(amount("12.50", BASIS_POINTS))));
        assertEquals(new BigDecimal("4.125"), result.contract().announcedPercent());
        assertEquals(new BigDecimal("4.00"), result.contract().previousPercent().orElseThrow());
        assertEquals(new BigDecimal("12.50"), result.contract().announcedBasisPoints().orElseThrow());
        assertEquals(Expectation.UNAVAILABLE, result.contract().expectation());
        assertEquals("fixture-effective-note", result.contract().effectiveDateReference().orElseThrow());
        assertEquals("fixture-calendar", result.contract().scheduledMeeting().orElseThrow().scheduleReference());
        assertEquals(List.of(PERCENT, PERCENT, BASIS_POINTS), result.observations().stream().map(this::value).map(Observation.EconomicValue::unit).toList());
        assertEquals(3, result.observations().stream().map(fact -> fact.claim().revision().logicalId()).distinct().count());
        assertEquals(release.document(), result.observations().getFirst().provenance().orElseThrow().documentReference().orElseThrow());
    }

    @Test
    void mpcOnlyAcceptsResolutionsAndPreservesUnavailablePreviousRateAndMove() {
        var release = publication(MPC, "fixture-decision-document", 1, 4, 5);
        var mapper = new RbiMpcOfflineMapper(MPC);
        for (var kind : DocumentKind.values()) {
            var input = mpc(release, kind, ORIGINAL, amount("4.25", PERCENT), Optional.empty(), Optional.empty());
            if (kind == DocumentKind.MPC_RESOLUTION) {
                var result = mapper.map(input);
                assertTrue(result.contract().previousPercent().isEmpty());
                assertTrue(result.contract().announcedBasisPoints().isEmpty());
                assertEquals(1, result.observations().size());
            } else {
                assertThrows(IllegalArgumentException.class, () -> mapper.map(input));
            }
        }
    }

    @Test
    void wrongUnitsAndInconsistentRepoMoveAreRejected() {
        var mapper = new RbiMpcOfflineMapper(MPC);
        var release = publication(MPC, "fixture-unit", 1, 4, 5);
        assertThrows(IllegalArgumentException.class, () -> mapper.map(mpc(release, DocumentKind.MPC_RESOLUTION, ORIGINAL,
                amount("4", BASIS_POINTS), Optional.empty(), Optional.empty())));
        assertThrows(IllegalArgumentException.class, () -> mapper.map(mpc(release, DocumentKind.MPC_RESOLUTION, ORIGINAL,
                amount("4.25", PERCENT), Optional.of(amount("4.00", PERCENT)), Optional.of(amount("0.25", BASIS_POINTS)))));
        assertThrows(IllegalArgumentException.class, () -> mapper.map(mpc(release, DocumentKind.MPC_RESOLUTION, ORIGINAL,
                null, Optional.empty(), Optional.empty())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " 1", "NaN", "1e2", "1,000", "1.2%", "1.1234567890123456789"})
    void malformedOrOverscaledDecimalFieldsAreRejected(String value) {
        assertThrows(IllegalArgumentException.class, () -> amount(value, PERCENT));
    }

    @Test
    void cpiKeepsPopulationBaseAndMeasureIdentityAndPreservesNegativeInflation() {
        var mapper = cpiMapper();
        var release = publication(CPI, "fixture-cpi-document", 1, 4, 5);
        var head = row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "105.20", "-0.45");
        var result = mapper.map(new ExtractedRelease(release, head, Optional.empty()));
        assertEquals(MONTH, result.contract().headline().period());
        assertEquals(Geography.ALL_INDIA, result.contract().headline().geography());
        assertEquals(new BigDecimal("105.20"), result.contract().headline().indexPoints().orElseThrow());
        assertEquals(new BigDecimal("-0.45"), result.contract().headline().reportedInflationPercent().orElseThrow());
        assertEquals(Expectation.UNAVAILABLE, result.contract().expectation());
        var ids = result.observations().stream().map(o -> o.claim().revision().logicalId()).toList();
        assertNotEquals(ids.get(0), ids.get(1));
        for (var other : List.of(row(MONTH, Population.RURAL, 2024, Stage.PROVISIONAL, ORIGINAL, "105.20", null),
                row(MONTH, Population.COMBINED, 2012, Stage.PROVISIONAL, ORIGINAL, "105.20", null))) {
            var changed = mapper.map(new ExtractedRelease(release, other, Optional.empty()));
            assertEquals(1, changed.observations().size());
            assertFalse(ids.contains(changed.observations().getFirst().claim().revision().logicalId()));
        }
    }

    @Test
    void cpiRejectsMissingMeasuresWrongUnitsInvalidIndexAndUnqualifiedVintages() {
        var release = publication(CPI, "fixture-invalid-cpi", 1, 4, 5);
        var mapper = cpiMapper();
        for (var invalid : List.of(row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, null, null),
                row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "0", "0.0"),
                row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, null, "-100"),
                row(MONTH, Population.COMBINED, 2015, Stage.PROVISIONAL, ORIGINAL, "105", null),
                row(MONTH, Population.COMBINED, 2024, Stage.FINAL, ORIGINAL, "105", null),
                new ExtractedRow(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, SeriesBasis.LINKED_BACK_SERIES,
                        ORIGINAL, Optional.of(amount("105", INDEX_POINTS)), Optional.empty()),
                new ExtractedRow(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, SeriesBasis.AS_PUBLISHED,
                        ORIGINAL, Optional.of(amount("105", PERCENT)), Optional.empty()))) {
            assertThrows(IllegalArgumentException.class, () -> mapper.map(new ExtractedRelease(release, invalid, Optional.empty())));
        }
    }

    @Test
    void delayedReceiptUsesQualifiedAvailabilityAndNeverUsesTheCalendarOrEmbargoAsProof() {
        var publication = publication(CPI, "fixture-delayed", 3, 55, 60);
        var observation = cpiMapper().map(new ExtractedRelease(publication,
                row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "109", null), Optional.empty()))
                .observations().getFirst();
        assertEquals(START.minusSeconds(60), observation.temporal().clocks().get(Field.SCHEDULED).bounds().orElseThrow().latest());
        assertEquals(START, publication.embargoUntil().orElseThrow());
        assertEquals(START.plusSeconds(3), observation.temporal().clocks().get(Field.SOURCE_PUBLICATION).bounds().orElseThrow().latest());
        assertFalse(eligibility(observation, CPI, 4, List.of()).eligible());
        assertFalse(eligibility(observation, CPI, 60, List.of()).eligible());
        assertTrue(eligibility(observation, CPI, 61, List.of()).eligible());
        assertFalse(observation.temporal().clocks().containsKey(Field.CONSUMER_DURABLE));
    }

    @Test
    void dateOnlyPublicationAndMissingReceiptStayIneligibleAndEarlyEmbargoEvidenceIsRejected() {
        var plain = new Publication(CPI.id(), CPI.definitionVersion(), "fixture-release", "fixture-date-only", DAY,
                Optional.of(START), Optional.of(START), Optional.empty(), Optional.of(START.plusSeconds(2)),
                Optional.of(START.plusSeconds(3)));
        var head = row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "109", null);
        var obs = cpiMapper().map(new ExtractedRelease(plain, head, Optional.empty())).observations().getFirst();
        assertEquals(TemporalEvidence.Precision.DATE_ONLY, obs.temporal().clocks().get(Field.SOURCE_PUBLICATION).precision());
        assertFalse(obs.temporal().clocks().containsKey(Field.AVAILABILITY));
        assertFalse(eligibility(obs, CPI, 200, List.of()).eligible());
        var unreceived = new Publication(CPI.id(), CPI.definitionVersion(), "fixture-release", "fixture-reference-only", DAY,
                Optional.of(START), Optional.of(START), Optional.of(stamp(START)), Optional.empty(), Optional.empty());
        assertFalse(eligibility(cpiMapper().map(new ExtractedRelease(unreceived, head, Optional.empty()))
                .observations().getFirst(), CPI, 200, List.of()).eligible());
        assertThrows(IllegalArgumentException.class, () -> new Publication(CPI.id(), CPI.definitionVersion(),
                "fixture-release", "fixture-early", DAY, Optional.empty(), Optional.of(START), Optional.of(stamp(START.minusSeconds(1))),
                Optional.of(START.plusSeconds(1)), Optional.of(START.plusSeconds(2))));
    }

    @Test
    void cpiNextReleaseCarriesFinalPreviousPeriodWithoutRewritingEarlierView() {
        var mapper = cpiMapper();
        var original = mapper.map(new ExtractedRelease(publication(CPI, "fixture-original", 1, 2, 3),
                row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "101.2", null), Optional.empty()))
                .observations().getFirst();
        var revision = row(MONTH, Population.COMBINED, 2024, Stage.FINAL, edition("second", Observation.Change.REVISION, "first"),
                "101.3", null);
        var next = mapper.map(new ExtractedRelease(publication(CPI, "fixture-next-release", 21, 22, 23),
                row(MONTH.plusMonths(1), Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "101.5", null), Optional.of(revision)));
        var corrected = next.observations().getLast();
        assertEquals(Stage.FINAL, next.contract().previousPeriodRevision().orElseThrow().stage());
        assertEquals(original.claim().revision().logicalId(), corrected.claim().revision().logicalId());
        assertEquals(original.claim().revision(), corrected.claim().predecessor().orElseThrow());
        assertTrue(eligibility(original, CPI, 15, List.of(corrected)).eligible());
        assertFalse(eligibility(original, CPI, 24, List.of(corrected)).eligible());
        assertTrue(eligibility(corrected, CPI, 24, List.of(original)).eligible());
    }

    @Test
    void identicalReleaseIsDuplicateAndRbiCorrectionKeepsPublisherLineage() {
        var mapper = new RbiMpcOfflineMapper(MPC);
        var input = mpc(publication(MPC, "fixture-original", 1, 2, 3), DocumentKind.MPC_RESOLUTION, ORIGINAL,
                amount("4.25", PERCENT), Optional.empty(), Optional.empty());
        var first = mapper.map(input).observations().getFirst();
        var repeated = mapper.map(input).observations().getFirst();
        var policy = privileges(MPC.id(), Category.ECONOMIC);
        assertEquals(RevisionRules.Status.DUPLICATE_DELIVERY, RevisionRules.evaluate(
                qualified(repeated, MPC, policy), List.of(qualified(first, MPC, policy)), Set.of()));
        var correction = mapper.map(mpc(publication(MPC, "fixture-correction", 21, 22, 23), DocumentKind.MPC_RESOLUTION,
                edition("second", Observation.Change.CORRECTION, "first"), amount("4.50", PERCENT), Optional.empty(), Optional.empty()))
                .observations().getFirst();
        assertEquals(first.claim().revision(), correction.claim().predecessor().orElseThrow());
        assertTrue(eligibility(first, MPC, 10, List.of(correction)).eligible());
        assertTrue(eligibility(correction, MPC, 24, List.of(first)).eligible());
    }

    @Test
    void datasetSchemaAndRealProviderFencesDenyMismatchedInputsAndFixtureGrants() {
        var oldSchema = new Publication(CPI.id(), "fixture-obsolete-schema", "fixture-release", "fixture-document", DAY,
                Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        var head = row(MONTH, Population.COMBINED, 2024, Stage.PROVISIONAL, ORIGINAL, "109", null);
        assertThrows(IllegalArgumentException.class, () -> cpiMapper().map(new ExtractedRelease(oldSchema, head, Optional.empty())));
        assertThrows(IllegalArgumentException.class, () -> cpiMapper().map(new ExtractedRelease(
                publication(MPC, "fixture-cross-dataset", 1, 4, 5), head, Optional.empty())));
        assertThrows(IllegalArgumentException.class, () -> new RbiMpcOfflineMapper(CPI));
        for (var family : List.of(Family.RBI, Family.MOSPI)) {
            var real = new ProviderId(family, "fixture-denied");
            var id = new DatasetId(real, "fixture-release");
            assertThrows(IllegalArgumentException.class, () -> new ProviderDefinition(real, Qualification.RESEARCH_ONLY, true, true));
            assertThrows(IllegalArgumentException.class, () -> new Publication(id, CPI.definitionVersion(),
                    "fixture-release", "fixture-document", DAY, Optional.empty(), Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty()));
            var forge = scope(id, Category.ECONOMIC, Entitlement.Operation.RESEARCH);
            var entitlements = new Entitlement(CLOCK, Set.of(TRUSTED), List.of(grant(forge)));
            assertEquals(Entitlement.Reason.SYNTHETIC_FENCE, entitlements.evaluate(Entitlement.Request.withoutRetention(forge)).reason());
        }
        var observed = cpiMapper().map(new ExtractedRelease(publication(CPI, "fixture-explicit-rights", 1, 2, 3),
                head, Optional.empty())).observations().getFirst();
        assertTrue(new EvidenceValidator(new Entitlement(CLOCK, Set.of(), List.of())).qualify(observed, CPI,
                scope(CPI.id(), Category.ECONOMIC, Entitlement.Operation.FINGERPRINT)).revision().isEmpty());
    }

    private Observation.EconomicValue value(Observation observation) {
        return (Observation.EconomicValue) observation.value().orElseThrow();
    }

    private static MospiCpiOfflineMapper cpiMapper() { return new MospiCpiOfflineMapper(CPI, Set.of(2012, 2024)); }

    private static Dataset offline(String name, String schema) {
        return new Dataset(new DatasetId(PROVIDER, name), Route.IN_MEMORY, Set.of(Capability.PUBLICATION),
                Set.of(Category.ECONOMIC), Qualification.QUALIFIED, schema, AGREEMENT);
    }

    private static DecimalField amount(String text, Observation.Unit unit) { return new DecimalField(text, unit); }

    private static Edition edition(String version, Observation.Change change, String predecessor) {
        return new Edition(version, change, Optional.ofNullable(predecessor));
    }

    private static Publication publication(Dataset dataset, String document, int actual, int receipt, int qualification) {
        return new Publication(dataset.id(), dataset.definitionVersion(), "fixture-release", document, DAY,
                Optional.of(START.minusSeconds(60)), Optional.of(START), Optional.of(stamp(START.plusSeconds(actual))),
                Optional.of(START.plusSeconds(receipt)), Optional.of(START.plusSeconds(qualification)));
    }

    private static ExtractedDecision mpc(Publication publication, DocumentKind kind, Edition edition, DecimalField rate,
            Optional<DecimalField> previous, Optional<DecimalField> move) {
        return new ExtractedDecision(publication, edition, kind, "fixture-mpc-identity", Instrument.LAF_POLICY_REPO,
                DAY, Optional.of(new Meeting(DAY.minusDays(2), DAY, "fixture-calendar")), rate, previous, move,
                Optional.of("Invented stance"), Optional.of(DAY.plusDays(4)), Optional.of("fixture-effective-note"));
    }

    private static ExtractedRow row(YearMonth period, Population population, int base, Stage stage, Edition edition,
            String index, String inflation) {
        return new ExtractedRow(period, population, base, stage, SeriesBasis.AS_PUBLISHED, edition,
                Optional.ofNullable(index).map(v -> amount(v, INDEX_POINTS)), Optional.ofNullable(inflation).map(v -> amount(v, PERCENT)));
    }

    private static EvidenceValidator.QualifiedRevision qualified(Observation observation, Dataset dataset, Entitlement policy) {
        return new EvidenceValidator(policy).qualify(observation, dataset,
                scope(dataset.id(), Category.ECONOMIC, Entitlement.Operation.FINGERPRINT)).revision().orElseThrow();
    }

    private static Eligibility.Decision eligibility(Observation candidate, Dataset dataset, int offset, List<Observation> history) {
        var policy = privileges(dataset.id(), Category.ECONOMIC);
        return new Eligibility(policy, policies()).evaluate(qualified(candidate, dataset, policy), dataset, cut(offset),
                Entitlement.Request.withoutRetention(scope(dataset.id(), Category.ECONOMIC, Entitlement.Operation.RESEARCH)),
                history.stream().map(o -> qualified(o, dataset, policy)).toList());
    }
}

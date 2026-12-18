package com.zerored.gmie.verification;

import static com.zerored.gmie.verification.VerificationRights.*;
import static com.zerored.gmie.evidence.Observation.Unit.PERCENT;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.ProviderId;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.source.india.MospiCpiOfflineMapper;
import com.zerored.gmie.source.india.OfflineEconomicRelease;
import com.zerored.gmie.source.india.RbiMpcOfflineMapper;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Invented structured releases and an independently journaled expectation. */
final class VerificationEconomics {
    private static final String GEOGRAPHY = "all-india";
    private static final String BASIS = "as-published";
    private static final String SURVEY = "verification-cpi-estimate";
    private static final OfflineEconomicRelease.Edition ORIGINAL = new OfflineEconomicRelease.Edition(
            "original", Observation.Change.ORIGINAL, Optional.empty());

    private final FixtureJournal journal;
    private final LocalDate day;
    private final YearMonth month;
    private final Series cpi;
    private final Series rbi;
    private final Observation repo;
    private final JournalRequest.Policy surveyPolicy;
    private final EventEvidence.Journal surveyReader;
    private final EventEvidence.Pointer expected;
    private final Observation expectation;
    private volatile boolean cpiAdmitted;

    VerificationEconomics(VerificationRights rights, FixtureJournal journal, Instant anchor, LocalDate day, String suffix) {
        this.journal = journal;
        this.day = day;
        month = YearMonth.from(day).minusMonths(1);
        var cpiDataset = dataset("verification-cpi-" + suffix, Category.ECONOMIC, Capability.PUBLICATION, MospiCpiOfflineMapper.SCHEMA);
        var rbiDataset = dataset("verification-mpc-" + suffix, Category.ECONOMIC, Capability.PUBLICATION, RbiMpcOfflineMapper.SCHEMA);
        var survey = new Dataset(new DatasetId(new ProviderId(Family.SYNTHETIC, "verification-independent-survey"), "cpi-" + suffix),
                Route.IN_MEMORY, Set.of(Capability.PUBLICATION), Set.of(Category.ECONOMIC), Qualification.QUALIFIED,
                "verification-survey-v1", "verification-survey-agreement");
        cpi = series(rights.journal(cpiDataset, Category.ECONOMIC), cpi(cpiDataset, anchor),
                "verification-mospi", "headline-yoy", "verification-cpi-release", EventTaxonomy.Kind.CPI_RELEASE,
                EventTaxonomy.Field.INFLATION, EventTaxonomy.Stage.PROVISIONAL, "headline-cpi-yoy", "combined", Optional.of(2024),
                ReleaseSeries.Adjustment.UNADJUSTED, ReleaseSeries.Frequency.MONTHLY);
        var mpc = publication(rbiDataset, "verification-mpc-resolution", anchor.minusSeconds(14));
        repo = new RbiMpcOfflineMapper(rbiDataset).map(new RbiMpcOfflineMapper.ExtractedDecision(mpc, ORIGINAL,
                RbiMpcOfflineMapper.DocumentKind.MPC_RESOLUTION, mpc.releaseId(), RbiMpcOfflineMapper.Instrument.LAF_POLICY_REPO,
                day, Optional.empty(), percent("6.25"), Optional.empty(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty())).observations().getFirst();
        rbi = series(rights.journal(rbiDataset, Category.ECONOMIC), repo,
                "verification-rbi", "policy-level", mpc.releaseId(), EventTaxonomy.Kind.SCHEDULED_MPC, EventTaxonomy.Field.REPO,
                EventTaxonomy.Stage.ANNOUNCED, "policy-rate", "eligible-facility", Optional.empty(),
                ReleaseSeries.Adjustment.NOT_APPLICABLE, ReleaseSeries.Frequency.DECISION);
        surveyPolicy = rights.journal(survey, Category.ECONOMIC);
        surveyReader = new EventEvidence.Journal(journal, surveyPolicy);
        expected = pointer(survey, SURVEY, "original");
        expectation = fact(survey, expected, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue(SURVEY, month.atDay(1), new BigDecimal("4.1"), PERCENT)),
                "verification-independent-estimate", anchor.minusSeconds(30), anchor.minusSeconds(29),
                Observation.Change.ORIGINAL, Optional.empty(), Map.of());
    }

    void initialize() {
        VerificationNews.admit(journal, surveyPolicy, expectation);
        VerificationNews.admit(journal, rbi.policy(), repo);
        journal.recoverVisibility(surveyPolicy);
    }

    void advance(Instant now) {
        if (cpiAdmitted) return;
        var evidence = surveyReader.readAt(expected, cut(now));
        if (evidence.status() != EventEvidence.Status.AVAILABLE || evidence.journalVisibleAt().isEmpty()) return;
        // The retained estimate witness makes the synthetic release strictly later and stable on restart.
        var published = evidence.journalVisibleAt().orElseThrow().plusSeconds(1);
        if (!published.plusMillis(200).isBefore(now)) return;
        VerificationNews.admit(journal, cpi.policy(), cpi(cpi.policy().dataset(), published));
        cpiAdmitted = true;
    }

    boolean ready() { return cpiAdmitted; }
    Series cpi() { return cpi; }
    Series rbi() { return rbi; }

    List<EventEvidence> readers() {
        return List.of(new EventEvidence.Journal(journal, cpi.policy()), new EventEvidence.Journal(journal, rbi.policy()));
    }

    List<Dataset> datasets() {
        return List.of(cpi.policy().dataset(), rbi.policy().dataset(), surveyPolicy.dataset());
    }

    SurpriseModel.Policy surprisePolicy() {
        var estimate = new SurpriseModel.Expectation(expected,
                new SurpriseModel.Target(cpi.key(), cpi.definition().stage(), Optional.empty()), SURVEY,
                ReleaseSeries.Unit.PERCENT_LEVEL, SurpriseModel.ExpectationKind.INDIVIDUAL, "verification-independent-estimate",
                Optional.empty(), SurpriseModel.Acquisition.CONTEMPORANEOUS_FIXTURE);
        return new SurpriseModel.Policy("verification-releases-v1", List.of(cpi.pointer(), rbi.pointer()),
                Map.of(cpi.pointer().revision(), cpi.key(), rbi.pointer().revision(), rbi.key()),
                List.of(estimate), Duration.ZERO, Duration.ofHours(2));
    }

    List<EventEvidence> expectationReaders() { return List.of(surveyReader); }

    private Observation cpi(Dataset source, Instant published) {
        var row = new MospiCpiOfflineMapper.ExtractedRow(month, MospiCpiOfflineMapper.Population.COMBINED, 2024,
                MospiCpiOfflineMapper.Stage.PROVISIONAL, MospiCpiOfflineMapper.SeriesBasis.AS_PUBLISHED, ORIGINAL,
                Optional.empty(), Optional.of(percent("4.4")));
        var release = new MospiCpiOfflineMapper.ExtractedRelease(publication(source, "verification-cpi-release", published),
                row, Optional.empty());
        return new MospiCpiOfflineMapper(source, Set.of(2024)).map(release).observations().getFirst();
    }

    private OfflineEconomicRelease.Publication publication(Dataset source, String id, Instant published) {
        return new OfflineEconomicRelease.Publication(source.id(), source.definitionVersion(), id, id, day,
                Optional.empty(), Optional.empty(), Optional.of(stamp(published)), Optional.of(published.plusMillis(100)),
                Optional.of(published.plusMillis(200)));
    }

    private static OfflineEconomicRelease.DecimalField percent(String value) {
        return new OfflineEconomicRelease.DecimalField(value, PERCENT);
    }

    private static Series series(JournalRequest.Policy policy, Observation draft, String issuer, String component, String release,
            EventTaxonomy.Kind kind, EventTaxonomy.Field field, EventTaxonomy.Stage stage, String concept, String population,
            Optional<Integer> base, ReleaseSeries.Adjustment adjustment, ReleaseSeries.Frequency frequency) {
        var value = (Observation.EconomicValue) draft.value().orElseThrow();
        var coordinates = new EventModel.Coordinates(issuer, "IN", component, kind, release, "verification-national",
                Optional.of(value.period()));
        var measure = new EventModel.Measurement(value.series(), Optional.of(value.period()), GEOGRAPHY, BASIS, base, value.unit());
        var definition = new EventModel.Definition(coordinates, field, component, stage, Optional.of(measure),
                Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
        var series = new ReleaseSeries.Definition(value.series(), field, component, concept, GEOGRAPHY, population, Optional.empty(),
                ReleaseSeries.Unit.PERCENT_LEVEL, base, adjustment, frequency, BASIS, "verification-release-method");
        return new Series(policy, new EventEvidence.Pointer(draft.claim().revision(), draft.category(), Optional.empty()),
                definition, new ReleaseSeries.Key(coordinates, value.period(), series));
    }

    record Series(JournalRequest.Policy policy, EventEvidence.Pointer pointer, EventModel.Definition definition, ReleaseSeries.Key key) {
        EventModel.Authority authority() {
            var coordinates = definition.coordinates();
            return new EventModel.Authority(policy.dataset().id(), coordinates.issuer(), coordinates.jurisdiction(), coordinates.kind(),
                    definition.field(), definition.measurement().map(EventModel.Measurement::series));
        }
    }
}

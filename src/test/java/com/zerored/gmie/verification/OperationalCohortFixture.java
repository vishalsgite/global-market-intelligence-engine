package com.zerored.gmie.verification;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.operational.OperationalIntelligencePlans;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Runs the same accepted business engines over operational PostgreSQL using invented evidence only. */
public final class OperationalCohortFixture {
    @FunctionalInterface
    public interface Provision { void sql(String command) throws Exception; }

    public record Page(UUID features, UUID constituents) { }
    public record Ready(OperationalIntelligencePlans plans, List<Page> pages, Page ordinary, Instant decision,
                        java.util.concurrent.atomic.AtomicReference<Runnable> afterFeatures) { }

    public static Ready initialize(OperationalRepository repo, Provision provision, String featureDigest, String constituentDigest)
            throws Exception {
        var clock = Clock.systemUTC();
        var anchor = clock.instant().minusSeconds(15);
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1, 3, 5, 10, 15, 25),
                EnumSet.allOf(GmieProperties.ResearchWindow.class), null, null);
        var verification = new VerificationSettings(anchor, false, Duration.ofSeconds(1), Duration.ofSeconds(2), 20,
                featureDigest, constituentDigest);
        var journal = new OperationalEvidenceJournal(repo, clock);
        var evidence = new Evidence(journal, provision);
        var scenario = new VerificationScenario(settings, verification, clock, evidence);
        scenario.initialize();
        scenario.news.advance(clock.instant());
        var deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        do {
            scenario.economics.advance(clock.instant());
            if (scenario.economics.ready()) break;
            Thread.sleep(70);
        } while (System.nanoTime() < deadline);
        if (!scenario.economics.ready() || scenario.news.editionsAdmitted() != 53) {
            throw new AssertionError("Operational scenario did not commit its distinct publications");
        }
        var targets = scenario.news.targets();
        var plans = new HashMap<OperationalIntelligencePlans.Key, OperationalIntelligencePlans.Plan>();
        var selections = new ArrayList<List<Target>>();
        for (int start = 0; start < targets.size(); start += 10) {
            selections.add(List.copyOf(targets.subList(start, Math.min(start + 10, targets.size()))));
        }
        selections.add(List.of(targets.getFirst()));
        var pages = new ArrayList<Page>();
        var afterFeatures = new java.util.concurrent.atomic.AtomicReference<Runnable>();
        for (var page : selections) {
            var exchange = scenario.exchange(page);
            var features = UUID.randomUUID();
            var constituents = UUID.randomUUID();
            var s3 = IntelligenceWire.Audience.SERVICE_3;
            var cie = IntelligenceWire.Audience.CONSTITUENT_ENGINE;
            provision.sql("""
                    SET ROLE gmie_ops_rights;
                    INSERT INTO intelligence_permission VALUES
                      ('%s','SERVICE_3','%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL),
                      ('%s','CONSTITUENT_ENGINE','%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL);
                    """.formatted(features, VerificationScenario.FEATURE_RECIPIENT, featureDigest,
                    constituents, VerificationScenario.CONSTITUENT_RECIPIENT, constituentDigest));
            plans.put(new OperationalIntelligencePlans.Key(features, s3), query -> {
                var horizon = new EventModel.Forecast(query.horizonMinutes());
                var featuresView = exchange.features(IntelligenceWire.VERSION, query.recipient(), query.attempt(),
                        VerificationScenario.features(query.decision(), anchor.minusSeconds(20), horizon, Optional.empty()),
                        Optional.of(scenario.policyRate(query.attempt(), query.decision(), horizon, Optional.empty())));
                var interveningChange = afterFeatures.getAndSet(null);
                if (interveningChange != null) interveningChange.run();
                return featuresView;
            });
            plans.put(new OperationalIntelligencePlans.Key(constituents, cie), query -> exchange.constituent(
                    IntelligenceWire.VERSION, query.recipient(), constituent(query, page, anchor)));
            pages.add(new Page(features, constituents));
        }
        var ordinary = pages.removeLast();
        return new Ready(new OperationalIntelligencePlans(plans), List.copyOf(pages), ordinary, clock.instant(), afterFeatures);
    }

    private static ConsumerContract.Request constituent(OperationalIntelligencePlans.Query query, List<Target> page, Instant anchor) {
        return new ConsumerContract.Request(ConsumerContract.VERSION, VerificationNews.POLICY, query.attempt(),
                ConsumerContract.Role.CONSTITUENT_ENGINE, ConsumerContract.Purpose.HISTORICAL_FEATURE_RESEARCH,
                ConstituentAuthority.INDEX, page.stream().map(target -> new ConsumerContract.Selection(target, Optional.empty())).toList(),
                VerificationRights.cut(query.decision()), new ConstituentPlan.EventSpan(anchor.minusSeconds(20), query.decision()),
                Optional.empty(), new EventModel.Forecast(query.horizonMinutes()),
                Set.of(ConsumerContract.Category.COMPANY_NEWS, ConsumerContract.Category.SECTOR_NEWS),
                ConsumerContract.CoverageRequirement.BEST_EFFORT, Optional.empty());
    }

    private static final class Evidence implements VerificationEvidence {
        private final OperationalEvidenceJournal journal;
        private final Provision provision;
        private final Map<EventEvidence.Key, OperationalEvidenceJournal.Stream> streams = new HashMap<>();

        private Evidence(OperationalEvidenceJournal journal, Provision provision) {
            this.journal = journal;
            this.provision = provision;
        }

        @Override public EventEvidence reader(JournalRequest.Policy policy) {
            return new EventEvidence.Operational(journal, stream(policy), policy.rights(), policy.temporalPolicies());
        }

        @Override public void admit(JournalRequest.Policy policy, Observation fact) {
            var result = journal.append(stream(policy), fact);
            if (result != OperationalRepository.Admission.STORED && result != OperationalRepository.Admission.DUPLICATE) {
                throw new AssertionError("Operational fixture admission " + result + " for " + policy.dataset().id().name());
            }
        }

        @Override public void witness(JournalRequest.Policy policy) { journal.witness(stream(policy)); }
        @Override public <T> T snapshot(Supplier<T> work) { return journal.snapshot(work); }

        private OperationalEvidenceJournal.Stream stream(JournalRequest.Policy policy) {
            return streams.computeIfAbsent(new EventEvidence.Key(policy.dataset().id(), policy.category()), key -> {
                UUID id = UUID.randomUUID();
                var dataset = policy.dataset();
                try {
                    provision.sql("""
                            INSERT INTO evidence_stream VALUES('%s','%s','%s','%s','%s','%s','%s','%s','SYNTHETIC');
                            SET ROLE gmie_ops_rights;
                            INSERT INTO evidence_permission VALUES('%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',
                                NULL,true,true,true,true,3600);
                            """.formatted(id, dataset.id().provider().family(), dataset.id().provider().name(), dataset.id().name(),
                            dataset.route(), key.category(), dataset.definitionVersion(), dataset.entitlementReference(), id, UUID.randomUUID()));
                } catch (Exception unavailable) {
                    throw new IllegalStateException("Isolated stream provisioning failed", unavailable);
                }
                return new OperationalEvidenceJournal.Stream(id, dataset, key.category(), Namespace.SYNTHETIC);
            });
        }
    }
}

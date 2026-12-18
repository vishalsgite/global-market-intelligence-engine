package com.zerored.gmie.verification;

import static com.zerored.gmie.verification.VerificationRights.*;
import com.zerored.gmie.acquisition.NewsCohortPlan;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority.*;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.consumer.*;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.news.*;
import com.zerored.gmie.news.NewsPlanning.*;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

final class VerificationNews {
    static final String POLICY = "verification-consumer-v1";
    static final CompanyTarget COMPANY = new CompanyTarget(new CompanyId("verification-company-1"));
    static final SectorTarget SECTOR = new SectorTarget("verification-industries", "v1", new Taxon("energy", Optional.empty()));
    static final List<Target> TARGETS = List.of(COMPANY, SECTOR);
    private final FixtureJournal journal;
    private final Instant anchor;
    private final Entitlement text;
    private final TemporalEvidence.Cut markerCut;
    private final Dataset publication;
    private final JournalRequest.Policy newsPolicy;
    private final List<Seed> seeds;
    private final List<AuthoritySeed> authoritySeeds;
    private final JournalRequest.Policy authorityPolicy;
    private final List<ProviderRequest.NewsInstrument> instruments;
    private final ConstituentPlanner planner;
    private final ConsumerExchange exchange;
    private volatile int admitted;

    VerificationNews(GmieProperties properties, VerificationRights rights, FixtureJournal journal, Instant anchor) {
        this.journal = journal;
        this.anchor = anchor;
        var suffix = "d" + LocalDate.ofInstant(anchor, ZoneOffset.UTC).toEpochDay() + "-t" + anchor.getEpochSecond();
        var authority = VerificationRights.dataset("verification-authority-" + suffix, Category.PUBLICATION, Capability.PUBLICATION, SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA);
        publication = VerificationRights.dataset("verification-news-" + suffix, Category.PUBLICATION, Capability.PUBLICATION, SourceCatalog.NEWS_FIXTURE_SCHEMA);
        authorityPolicy = rights.journal(authority, Category.PUBLICATION);
        newsPolicy = rights.journal(publication, Category.PUBLICATION);
        var effective = new Window(anchor.minusSeconds(60), anchor.plusSeconds(7200));
        var listings = new ArrayList<ProviderRequest.NewsInstrument>();
        var definitions = new ArrayList<Definition>();
        var members = new ArrayList<MembershipRow>();
        var cohort = new TreeSet<>(Comparator.comparing(CompanyId::value));
        for (int i = 1; i <= 50; i++) {
            var company = new CompanyId("verification-company-" + i);
            var isin = String.format(Locale.ROOT, "XY%010d", i);
            listings.add(new ProviderRequest.NewsInstrument(company, isin));
            cohort.add(company);
            members.add(new MembershipRow(company, Optional.empty(), true, effective));
            definitions.add(new Entity(company, EntityKind.LEGAL_COMPANY, effective, List.of(
                    new Security("verification-security-" + i, Optional.of(isin), effective,
                            List.of(new Listing("verification-listing-" + i, "NSE", effective))))));
        }
        instruments = List.copyOf(listings);
        definitions.add(new Membership("verification-membership-v1", effective, Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, cohort, members));
        definitions.add(new Alias("aurora", COMPANY.company(), AliasKind.OFFICIAL_NAME, "Aurora", Optional.empty(), effective));
        definitions.add(new Taxonomy(SECTOR.taxonomy(), SECTOR.version(), Set.of(SECTOR.taxon())));
        definitions.add(new SectorAssignment("verification-energy", COMPANY.company(), SECTOR.taxonomy(),
                SECTOR.version(), SECTOR.taxon(), Classification.PRIMARY, effective));
        var registry = new ArrayList<Stream>();
        var attestations = new ArrayList<AuthoritySeed>();
        for (var definition : definitions) {
            var p = pointer(authority, com.zerored.gmie.constituent.ConstituentAuthority.sourceSubject(definition.kind(), definition.subject()), "original");
            var marker = fact(authority, p, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference(definition.reference())), "verification-constituent",
                    anchor.minusSeconds(35), anchor.minusSeconds(30), Observation.Change.ORIGINAL, Optional.empty(),
                    Map.of(Field.CONSUMER_DURABLE, stamp(anchor.minusSeconds(29))));
            attestations.add(new AuthoritySeed(marker));
            registry.add(new Stream(definition.kind(), definition.subject(), List.of(new Edition(p, Optional.of(definition)))));
        }
        authoritySeeds = List.copyOf(attestations);
        planner = new ConstituentPlanner(properties, new Registry("verification-cohort-v1", authority.id(), registry),
                Optional.of(new EventEvidence.Journal(journal, authorityPolicy)));
        var fields = new ArrayList<Entitlement.Grant>();
        for (var field : List.of("news-metadata", "news-headline", "news-interpretation")) {
            for (var action : List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE)) {
                fields.add(rights.grant(scope(publication, field, action, Destination.IN_MEMORY)));
            }
        }
        text = rights.rights(fields);
        markerCut = rights.currentCut();
        var companyScope = new Scope(publication.id(), NewsEvidence.Geography.DOMESTIC, new CompanyWatch(COMPANY, Optional.empty()));
        var sectorScope = new Scope(publication.id(), NewsEvidence.Geography.INTERNATIONAL, new SectorWatch(SECTOR, COMPANY.company()));
        var original = story(companyScope, "aurora", "initial", "Aurora reported higher profit.", anchor.minusSeconds(10), Optional.empty(), Observation.Change.ORIGINAL);
        var correction = story(companyScope, "aurora", "correction", "Aurora reported lower profit.", anchor.plusSeconds(45),
                Optional.of(original.marker().claim().revision()), Observation.Change.CORRECTION);
        var withdrawal = story(companyScope, "aurora", "withdrawal", "", anchor.plusSeconds(65),
                Optional.of(correction.marker().claim().revision()), Observation.Change.WITHDRAWAL);
        seeds = List.of(original, story(sectorScope, "energy", "initial", "Energy reported falling demand.", anchor.minusSeconds(9),
                Optional.empty(), Observation.Change.ORIGINAL), correction, withdrawal);
        var reader = new EventEvidence.Journal(journal, newsPolicy);
        var route = new RoutePolicy(publication, "verification-news-route", Set.of(ScopeKind.COMPANY, ScopeKind.SECTOR),
                Set.of(NewsEvidence.Geography.DOMESTIC, NewsEvidence.Geography.INTERNATIONAL), Set.of("en"),
                Set.of(NewsEvidence.TextField.HEADLINE), 2, 16, Duration.ofMinutes(2), Duration.ofMinutes(30), Set.of(), Set.of());
        var engine = new NewsEngine(properties, new NewsModel.Policy("verification-interpreter", stamp(anchor.minusSeconds(40)), 16),
                planner, List.of(route), List.of(reader), text,
                new FinancialTextInterpreter.FixtureEnglish(Set.of(FinancialTextInterpreter.Component.values())), Optional.empty());
        var binding = ConsumerPolicy.Binding.forDataset(publication);
        var reference = ConsumerPolicy.Binding.forDataset(authority);
        var policy = new ConsumerPolicy(POLICY, "verification-constituent", binding,
                Map.of(binding.dataset(), binding, reference.dataset(), reference), Map.of(SECTOR, COMPANY.company()), 2);
        var grants = new ArrayList<Entitlement.Grant>();
        for (var source : policy.sources().values()) {
            for (var field : ConsumerPolicy.Field.values()) {
                grants.add(rights.grant(policy.grantScope(source, Optional.empty(), field)));
                TARGETS.forEach(target -> grants.add(rights.grant(policy.grantScope(source, Optional.of(target), field))));
            }
        }
        var fixture = new ConsumerFixture(seeds.stream().map(Seed::delivery).toList(), Set.of(companyScope, sectorScope), List.of(),
                List.of(reader), Optional.empty(), List.of());
        var planned = seeds.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                seed -> seed.delivery().edition().pointer().revision(), Seed::known));
        exchange = new ConsumerExchange(properties, policy, fixture, planner, engine, rights.rights(grants), (delivery, cut) -> {
            var ref = delivery.edition().pointer();
            var scheduled = planned.get(ref.revision());
            if (!scheduled.isBefore(cut.decisionAt())) return false;
            if (!scheduled.isAfter(anchor)) return true;
            var evidence = reader.readAt(ref, cut);
            return evidence.status() != EventEvidence.Status.MISSING && !evidence.knownLater();
        });
    }

    Dataset dataset() { return publication; }
    ConsumerExchange exchange() { return exchange; }
    int editionsAdmitted() { return admitted; }

    NewsCohortPlan plan(Instant now, int size) {
        var requests = new ArrayList<ProviderRequest>();
        for (int start = 0; start < instruments.size(); start += size) {
            var batch = instruments.subList(start, Math.min(start + size, instruments.size()));
            var request = ProviderRequest.constituentNews(planner, cut(now), batch, 1, 16);
            if (request.isEmpty()) return NewsCohortPlan.page(planner, cut(now), instruments, size, 1, 16, 1);
            requests.add(request.orElseThrow());
        }
        return new NewsCohortPlan(requests, List.of());
    }

    void initialize() {
        for (var seed : authoritySeeds) admit(journal, authorityPolicy, seed.marker());
        journal.recoverVisibility(authorityPolicy);
        journal.recoverVisibility(newsPolicy);
    }

    void advance(Instant now) {
        while (admitted < seeds.size() && seeds.get(admitted).known().isBefore(now)) {
            admit(journal, newsPolicy, seeds.get(admitted).marker());
            admitted++;
        }
    }

    private Seed story(Scope source, String id, String edition, String headline, Instant known,
            Optional<Observation.RevisionRef> parent, Observation.Change change) {
        var story = new NewsEvidence.StoryId("verification-publisher", id);
        var occurrence = anchor.minusSeconds(15);
        var article = change == Observation.Change.WITHDRAWAL ? Optional.<NewsEvidence.Article>empty() : Optional.of(new NewsEvidence.Article(
                source.geography(), "en", headline, Optional.empty(), "verification-story", new ConstituentPlan.EventSpan(occurrence, occurrence),
                new NewsEvidence.Attribution(NewsEvidence.Reporting.ORIGINAL, story, "verification-origin"),
                NewsEvidence.Authority.INDEPENDENT_REPORT, Optional.empty()));
        var value = new NewsEvidence.Edition(story, pointer(publication, story.key(), edition), article);
        var published = known.minusSeconds(2);
        var marker = fact(publication, value.pointer(), Observation.Role.PUBLICATION_REFERENCE,
                value.marker(publication, text, markerCut).map(Observation.Value.class::cast),
                "verification-story", published, known, change, parent,
                parent.isPresent() ? Map.of(Field.SOURCE_REVISION, stamp(published)) : Map.of());
        return new Seed(new NewsModel.Delivery(value, source), marker, known);
    }

    static void admit(FixtureJournal journal, JournalRequest.Policy policy, Observation fact) {
        var outcome = journal.append(policy, fact).outcome();
        if (!Set.of(FixtureJournal.Outcome.QUALIFIED, FixtureJournal.Outcome.DUPLICATE, FixtureJournal.Outcome.CORRECTION,
                FixtureJournal.Outcome.WITHDRAWAL).contains(outcome)) throw new IllegalStateException("Fixture evidence withheld: " + outcome);
    }

    private record Seed(NewsModel.Delivery delivery, Observation marker, Instant known) { }
    private record AuthoritySeed(Observation marker) { }
}

package com.zerored.gmie.verification;

import static com.zerored.gmie.verification.VerificationRights.*;
import com.zerored.gmie.acquisition.*;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.consumer.ConsumerContract;
import com.zerored.gmie.context.*;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.*;
import com.zerored.gmie.integration.*;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.research.HistoricalReconstruction;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketClocks;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.news.NewsPlanning.Target;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.storage.*;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

final class VerificationScenario {
    static final String FEATURE_RECIPIENT = "verification-feature";
    static final String CONSTITUENT_RECIPIENT = "verification-constituent";
    private static final String GLOBAL_KEY = "GLOBAL_INDEX|Invented Verification";
    private final Optional<FixtureJournal> journal;
    private final VerificationEvidence evidence;
    private final List<Seed> seeds = new ArrayList<>();
    private final VerificationRights rights;
    private final VerificationSettings settings;
    private final Instant anchor;
    private final JournalRequest.Policy quotePolicy;
    private final Dataset providerNews;
    private final ProviderAcquisition.Plan quotePlan;
    private final OperationalIngestion.MarketLane lane;
    final VerificationNews news;
    final VerificationEconomics economics;
    final IntelligenceExchange exchange;
    private final java.util.function.Function<List<Target>, IntelligenceExchange> exchanges;

    VerificationScenario(GmieProperties properties, VerificationSettings settings, Clock clock, FixtureJournal journal) {
        this(properties, settings, clock, Optional.of(journal), VerificationEvidence.fixture(journal), false);
    }

    VerificationScenario(GmieProperties properties, VerificationSettings settings, Clock clock, VerificationEvidence evidence) {
        this(properties, settings, clock, Optional.empty(), evidence, true);
    }

    private VerificationScenario(GmieProperties properties, VerificationSettings settings, Clock clock,
                                 Optional<FixtureJournal> journal, VerificationEvidence evidence, boolean fullCohort) {
        this.journal = journal;
        this.evidence = evidence;
        this.settings = settings;
        this.anchor = settings.anchor().truncatedTo(ChronoUnit.MILLIS);
        rights = new VerificationRights(clock, anchor);
        String suffix = Long.toString(anchor.getEpochSecond()) + "-" + anchor.getNano();
        var market = dataset("verification-global-" + suffix + "-v2", Category.MARKET, Capability.SNAPSHOT, GlobalMarketOfflineMapper.SCHEMA);
        providerNews = dataset("verification-news-wire-" + suffix, Category.PUBLICATION, Capability.SNAPSHOT, "verification-news-wire-v1");
        var calendars = dataset("verification-calendar-" + suffix, Category.PUBLICATION, Capability.PUBLICATION, "verification-calendar-v1");
        var domestic = dataset("verification-domestic-" + suffix + "-v2", Category.MARKET, Capability.SNAPSHOT, GlobalMarketOfflineMapper.SCHEMA);
        var macro = dataset("verification-domestic-macro-" + suffix, Category.ECONOMIC, Capability.PUBLICATION, "verification-macro-v1");
        var analytics = dataset("verification-analytics-" + suffix, Category.ECONOMIC, Capability.SNAPSHOT, "verification-analytics-v1");
        quotePolicy = rights.journal(market, Category.MARKET);
        var sessionRange = new Window(anchor.minusSeconds(120), anchor.plusSeconds(7200));
        var foreign = session("verification-foreign", "verification-global-venue", ZoneOffset.UTC, sessionRange);
        var india = session("verification-india", "verification-india-venue", ZoneId.of("Asia/Kolkata"), sessionRange);
        var externalCalendar = calendar("foreign", foreign, calendars, sessionRange);
        var indianCalendar = calendar("domestic", india, calendars, sessionRange);

        var external = new GlobalMarketOfflineMapper.Instrument("verification-index", foreign.venue(), foreign.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS, Optional.empty(), "verification-market");
        var map = new GlobalMarketOfflineMapper(market, Map.of(external.id(), external), Map.of(foreign.id(), foreign));
        var stored = new GlobalMarketOfflineMapper.NativeBinding(external, foreign, GlobalMarketOfflineMapper.Category.QUOTE,
                "quote-" + anchor.toEpochMilli(), Optional.empty());
        var extRecipe = new ContextModel.Recipe("verification-quote", Observation.Role.CURRENT_MARKET,
                new ContextModel.Market(stored, "foreign", ContextModel.MarketOrigin.EXTERNAL),
                List.of(pointer(market, stored.subject(), "first")), Optional.empty());
        if (fullCohort) {
            var observed = stamp(anchor);
            var mapped = map.map(new GlobalMarketOfflineMapper.Sample(market.id(), GlobalMarketOfflineMapper.SCHEMA,
                    external.id(), external.basis(), external.unit(), external.currency(), GlobalMarketOfflineMapper.Category.QUOTE,
                    GlobalMarketOfflineMapper.Use.CURRENT, "quote-" + anchor.toEpochMilli(),
                    new GlobalMarketOfflineMapper.Edition("first", Observation.Change.ORIGINAL, Optional.empty()),
                    Optional.of(new BigDecimal("123.4")), Observation.Coverage.OBSERVED, foreign.id(), foreign.sessionDate(),
                    Optional.empty(), Optional.empty(), new GlobalMarketClocks(Optional.of(observed), Optional.empty(),
                            Optional.empty(), Optional.of(observed), observed, observed, observed)));
            seeds.add(new Seed(quotePolicy, mapped.normalized().orElseThrow().observation()));
        }
        var checkpoint = new JournalRequest.Checkpoint("verification-quote", UUID.nameUUIDFromBytes(suffix.getBytes(StandardCharsets.UTF_8)),
                0, new JournalRequest.Poll(anchor.minusSeconds(1)));
        lane = new OperationalIngestion.MarketLane(quotePolicy, new IngestionMarket(map, List.of(new FixtureQuoteNormalization.Binding(
                GLOBAL_KEY, external, foreign, GlobalMarketOfflineMapper.Use.CURRENT)), List.of()), Optional.of(checkpoint));
        quotePlan = new ProviderAcquisition.Plan(market.id(), ProviderRequest.quotes(List.of(GLOBAL_KEY)), Entitlement.Environment.SYNTHETIC);

        var canonical = UUID.fromString("15000000-0000-0000-0000-000000000001");
        var index = new GlobalMarketOfflineMapper.Instrument(canonical.toString(), india.venue(), india.calendarVersion(),
                GlobalMarketOfflineMapper.Basis.CASH_INDEX, Observation.Unit.INDEX_POINTS, Optional.empty(), "verification-nifty-identity");
        var authority = new DomesticAuthority("verification-nifty-v1", domestic.id(), index, DomesticAuthority.Underlying.NIFTY_50,
                ContextModel.MarketOrigin.S1_NIFTY_SPOT, "domestic", calendars.id(), sessionRange,
                Set.of(Observation.Role.CURRENT_MARKET), pointer(calendars, "domestic-authority", "original"));
        var calendarPolicy = rights.journal(calendars, Category.PUBLICATION);
        seeds.add(new Seed(calendarPolicy, attestation(calendars, authority.proof(), authority.reference())));
        var domesticMap = new GlobalMarketOfflineMapper(domestic, Map.of(index.id(), index), Map.of(india.id(), india));
        var wire = """
                {"metadata":{"eventId":"15000000-0000-0000-0000-000000000002","eventType":"TICK_NORMALIZED","schemaVersion":1,
                 "canonicalInstrumentId":"%s","instrumentToken":11,"timestamp":"%s"},"payload":{"instrumentToken":11,"lastPrice":110.70,
                 "exchangeTimestamp":"%s","systemIngressTimestamp":"%s","timestampSource":"EXCHANGE_WIRE"}}
                """.formatted(canonical, anchor.minusSeconds(10), anchor.minusSeconds(12), anchor.minusSeconds(11));
        var delivery = new MbdcInput.Delivery(MbdcInput.DeliveryLane.ACCEPTED_STREAM_FIXTURE, "KITE", "marketdata.ticks.normalized",
                canonical.toString(), 0, 11);
        var binding = new MbdcInput.Binding(authority, canonical, 11, MbdcInput.Segment.NSE_EQUITY, india);
        var fixtureCredential = UUID.randomUUID().toString() + UUID.randomUUID();
        var ingress = new MbdcIngress(clock,
                List.of(new MbdcIngress.Grant(MbdcIngress.digest(fixtureCredential), Set.of(canonical), Set.of(delivery.topic()),
                        anchor.minusSeconds(30), anchor.plusSeconds(7200))), Map.of(canonical, binding), domesticMap);
        var mapped = ingress.receive(fixtureCredential, wire.getBytes(StandardCharsets.UTF_8), delivery, canonical,
                new MbdcInput.Arrival("verification-mbdc", anchor.minusSeconds(8), anchor.minusSeconds(8), anchor.minusSeconds(7),
                        anchor.minusSeconds(6)), Optional.empty()).market().orElseThrow();
        var domesticPolicy = rights.journal(domestic, Category.MARKET);
        seeds.add(new Seed(domesticPolicy, mapped.fact().orElseThrow()));
        var niftyRecipe = mapped.recipe("verification-nifty", authority);
        var qfae = new ContextModel.Analytics(ContextModel.Access.RELEASED_FIXTURE, ContextModel.Measure.IMPLIED_VOLATILITY,
                "verification-volatility", index.id(), Observation.Unit.PERCENT, anchor.minusSeconds(13), anchor.minusSeconds(10),
                "verification-qfae-v1", Optional.of(authority.reference()));
        var qfaePointer = pointer(analytics, "verification-iv", "original");
        var qfaePolicy = rights.journal(analytics, Category.ECONOMIC);
        seeds.add(new Seed(qfaePolicy, fact(analytics, qfaePointer, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue(qfae.definition(), india.sessionDate(), new BigDecimal("13.25"), qfae.unit())),
                qfae.version(), anchor.minusSeconds(9), anchor.minusSeconds(7), Observation.Change.ORIGINAL, Optional.empty(),
                Map.of(Field.PROVIDER_OBSERVATION, stamp(qfae.observedThrough()), Field.PROVIDER_UPDATE, stamp(qfae.computedAt()),
                        Field.CONSUMER_DURABLE, stamp(anchor.minusSeconds(6))))));
        var qfaeRecipe = QfaeInput.summary("verification-qfae", qfae, authority, List.of(qfaePointer));

        var economy = rights.journal(macro, Category.ECONOMIC);
        var gdp = pointer(macro, "verification-gdp", "original");
        var series = new Observation.EconomicValue("verification-gdp", india.sessionDate(), new BigDecimal("5.3"), Observation.Unit.PERCENT);
        seeds.add(new Seed(economy, fact(macro, gdp, Observation.Role.MACRO_BACKGROUND, Optional.of(series), "verification-release",
                anchor.minusSeconds(13), anchor.minusSeconds(11), Observation.Change.ORIGINAL, Optional.empty(), Map.of())));
        var coordinates = new EventModel.Coordinates("verification-statistics", "IN", "verification-production", EventTaxonomy.Kind.GDP_RELEASE,
                "verification-release", "india", Optional.of(series.period()));
        var measure = new EventModel.Measurement(series.series(), Optional.of(series.period()), "india", "real",
                Optional.empty(), series.unit());
        var event = new EventModel.Definition(coordinates, EventTaxonomy.Field.GDP, "production", EventTaxonomy.Stage.CONFIRMED,
                Optional.of(measure), Optional.empty(), EventModel.Scope.INDIA_WIDE, Optional.empty(), List.of());
        economics = new VerificationEconomics(rights, evidence, anchor, india.sessionDate(), suffix);
        var cpi = economics.cpi();
        var rbi = economics.rbi();
        var publications = dataset("verification-structured-documents-" + suffix, Category.PUBLICATION, Capability.PUBLICATION,
                "verification-structured-documents-v1");
        var publicationPolicy = rights.journal(publications, Category.PUBLICATION);
        var documents = List.of(
                document(publicationPolicy, "verification-treasury", "IN", "fiscal-announcement", EventTaxonomy.Kind.FISCAL_MEASURE,
                        EventTaxonomy.Field.SPENDING, EventTaxonomy.Stage.ANNOUNCED, EventModel.Scope.INDIA_WIDE, List.of()),
                document(publicationPolicy, "verification-regulator", "IN", "margin-proposal", EventTaxonomy.Kind.REGULATORY_RULE,
                        EventTaxonomy.Field.MARGIN, EventTaxonomy.Stage.PROPOSAL, EventModel.Scope.INDIA_WIDE, List.of()),
                document(publicationPolicy, "verification-foreign-authority", "GLOBAL", "supply-announcement",
                        EventTaxonomy.Kind.INTERNATIONAL_DEVELOPMENT, EventTaxonomy.Field.SUPPLY, EventTaxonomy.Stage.ANNOUNCED,
                        EventModel.Scope.GLOBAL, List.of(new EventModel.Mechanism(EventModel.Channel.ENERGY_IMPORT_COSTS, "input-costs"))));
        var definitions = new HashMap<>(Map.of(gdp.revision(), event, cpi.pointer().revision(), cpi.definition(),
                rbi.pointer().revision(), rbi.definition()));
        var eventAuthorities = new HashSet<>(Set.of(new EventModel.Authority(macro.id(), coordinates.issuer(), coordinates.jurisdiction(),
                coordinates.kind(), event.field(), Optional.of(series.series())), cpi.authority(), rbi.authority()));
        var eventInputs = new ArrayList<>(List.of(gdp, cpi.pointer(), rbi.pointer()));
        for (var document : documents) {
            definitions.put(document.pointer().revision(), document.definition());
            eventAuthorities.add(document.authority());
            eventInputs.add(document.pointer());
        }
        var eventReaders = new ArrayList<EventEvidence>(economics.readers());
        eventReaders.add(evidence.reader(economy));
        eventReaders.add(evidence.reader(publicationPolicy));
        var events = new EventEngine(properties, new EventModel.Policy("verification-events-v2", 16,
                definitions, Map.of(), eventAuthorities, Set.of(), List.of(), List.of()), eventReaders);
        var surprise = new SurpriseEngine(events, economics.surprisePolicy(), economics.expectationReaders());
        var context = new MarketContextEngine(properties, new ContextModel.Policy("verification-context", "domestic",
                List.of(indianCalendar, externalCalendar), List.of(extRecipe, niftyRecipe, qfaeRecipe), quotePolicy.temporalPolicies(),
                Optional.of(new DomesticAuthority.Registry(calendars.id(), List.of(authority)))),
                List.of(evidence.reader(quotePolicy), evidence.reader(domesticPolicy),
                        evidence.reader(calendarPolicy), evidence.reader(qfaePolicy)), Optional.of(surprise));
        news = new VerificationNews(properties, rights, evidence, anchor, fullCohort);
        var sources = new ArrayList<>(List.of(market, domestic, calendars, macro, analytics, news.dataset(), publications));
        sources.addAll(economics.datasets());
        exchanges = targets -> exchange(properties, clock, targets, eventInputs, cpi, events, context, surprise, sources);
        exchange = exchanges.apply(VerificationNews.TARGETS);
    }

    IntelligenceExchange exchange(List<Target> targets) { return exchanges.apply(List.copyOf(targets)); }

    private IntelligenceExchange exchange(GmieProperties properties, Clock clock, List<Target> targets,
            List<EventEvidence.Pointer> eventInputs, VerificationEconomics.Series cpi, EventEngine events,
            MarketContextEngine context, SurpriseEngine surprise, List<Dataset> sources) {
        var selection = new HistoricalReconstruction.ConsumerSelection(VerificationNews.POLICY,
                targets.stream().map(target -> new ConsumerContract.Selection(target, Optional.empty())).toList(), false);
        var newsExchange = news.exchange(targets);
        var history = new HistoricalReconstruction(properties,
                new HistoricalReconstruction.Policy("verification-history-v2", 16, eventInputs,
                        Optional.of(cpi.key()), Optional.of(selection)), events, context, Optional.of(newsExchange));
        var intelligence = new OperationalIntelligence(clock, events, context, Optional.of(surprise), Optional.of(newsExchange), history);
        var scope = targets.stream().map(com.zerored.gmie.news.NewsPlanning.Target::key)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        var recipients = List.of(new IntelligenceExchange.Recipient(FEATURE_RECIPIENT, IntelligenceWire.Audience.SERVICE_3, news.dataset(), scope),
                new IntelligenceExchange.Recipient(CONSTITUENT_RECIPIENT, IntelligenceWire.Audience.CONSTITUENT_ENGINE, news.dataset(), scope));
        var grants = new ArrayList<Entitlement.Grant>();
        for (var source : sources) {
            for (var recipient : recipients) {
                for (var field : List.of("envelope", "event", "event-value", "context", "context-value", "news-reference",
                        "constituent", "sentiment", "context-reference", "surprise")) {
                    var artifact = "wire:" + recipient.audience().name() + ":" + recipient.id() + ":" + field;
                    grants.add(rights.grant(scope(source, artifact, Operation.INTERNAL_PUBLISH, Destination.IN_MEMORY)));
                    grants.add(rights.grant(scope(source, artifact, Operation.DERIVE, Destination.IN_MEMORY)));
                }
            }
        }
        return new IntelligenceExchange("verification-http-v1", clock, recipients, sources, rights.rights(grants),
                intelligence, Optional.of(newsExchange));
    }

    private StructuredDocument document(JournalRequest.Policy policy, String issuer, String jurisdiction, String id,
            EventTaxonomy.Kind kind, EventTaxonomy.Field field, EventTaxonomy.Stage stage, EventModel.Scope scope,
            List<EventModel.Mechanism> hypotheses) {
        var source = policy.dataset();
        var pointer = pointer(source, id, "original");
        seeds.add(new Seed(policy, fact(source, pointer, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference(id)), id, anchor.minusSeconds(15), anchor.minusSeconds(12),
                Observation.Change.ORIGINAL, Optional.empty(), Map.of())));
        var coordinates = new EventModel.Coordinates(issuer, jurisdiction, id, kind, id, "verification-jurisdiction", Optional.empty());
        var definition = new EventModel.Definition(coordinates, field, field.name(), stage, Optional.empty(), Optional.of(id), scope,
                Optional.empty(), hypotheses);
        return new StructuredDocument(pointer, definition, new EventModel.Authority(source.id(), issuer, jurisdiction, kind, field,
                Optional.empty()));
    }

    private record StructuredDocument(EventEvidence.Pointer pointer, EventModel.Definition definition, EventModel.Authority authority) { }

    private GlobalSession session(String id, String venue, ZoneId zone, Window bounds) {
        return new GlobalSession(id, venue, "verification-calendar-v1", zone, LocalDate.ofInstant(anchor, zone),
                GlobalSession.Segment.SPECIAL, Optional.of(bounds));
    }

    private ContextModel.Calendar calendar(String id, GlobalSession session, Dataset source, Window range) {
        var definition = new ContextModel.Calendar(id, range, List.of(session), pointer(source, id, "original"));
        seeds.add(new Seed(rights.journal(source, Category.PUBLICATION), attestation(source, definition.proof(), definition.reference())));
        return definition;
    }

    private Observation attestation(Dataset source, EventEvidence.Pointer pointer, String marker) {
        return fact(source, pointer, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(marker)),
                "verification-reference", anchor.minusSeconds(35), anchor.minusSeconds(32), Observation.Change.ORIGINAL, Optional.empty(),
                Map.of(Field.CONSUMER_DURABLE, stamp(anchor.minusSeconds(31))));
    }

    void initialize() {
        for (var seed : seeds) evidence.admit(seed.policy(), seed.fact());
        seeds.stream().map(Seed::policy).distinct().forEach(evidence::witness);
        news.initialize();
        economics.initialize();
        evidence.witness(quotePolicy);
    }

    <T> T readSnapshot(java.util.function.Supplier<T> work) { return evidence.snapshot(work); }

    ProviderAcquisition.Plan quotePlan() { return quotePlan; }
    Dataset providerNews() { return providerNews; }

    OperationalIngestion ingestion(Clock clock, FixtureDatabase.AcquisitionOwner owner, io.micrometer.core.instrument.MeterRegistry metrics) {
        var market = quotePolicy.dataset();
        var routes = new EnumMap<ProviderRequest.Product, ProviderAcquisition.RoutePolicy>(ProviderRequest.Product.class);
        var grants = new ArrayList<Entitlement.Grant>();
        var budget = new ProviderAcquisition.Budget(20, Duration.ofSeconds(10));
        for (var product : List.of(ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE, ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS)) {
            var ds = product == ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE ? market : providerNews;
            routes.put(product, new ProviderAcquisition.RoutePolicy(ds.id().name(), product.schema(),
                    ds == market ? Set.of(GLOBAL_KEY) : Set.of(), List.of(budget), Duration.ofSeconds(1),
                    ds == market ? settings.pollInterval() : settings.newsPollInterval(), 8192, 32,
                    1, Duration.ofMillis(25), Duration.ofSeconds(2), true));
            grants.add(rights.grant(scope(ds, ds.categories().iterator().next().name(), Operation.AUTO_ACQUIRE, Destination.IN_MEMORY)));
            grants.add(rights.grant(scope(ds, ds.categories().iterator().next().name(), Operation.DERIVE, Destination.IN_MEMORY)));
            grants.add(rights.grant(scope(ds, "wire-non-display", Operation.DERIVE, Destination.IN_MEMORY)));
        }
        var settings = new ProviderAcquisition.Settings(null,
                Map.of(Family.UPSTOX, new ProviderAcquisition.ProviderPolicy(List.of(budget), 1, 3, Duration.ofSeconds(4))), routes);
        var catalog = new SourceCatalog(List.of(new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true)), List.of(market, providerNews));
        var quoteAttempts = new java.util.concurrent.atomic.AtomicInteger();
        var runtime = ProviderAcquisition.fixtures(settings, catalog, rights.rights(grants), clock, (request, timeout, limit) -> {
            if (!owner.held()) throw new java.io.IOException("Fixture acquisition ownership unavailable");
            return metrics.timer("gmie.verification.transport", "route", request.product().name()).record(() -> {
                if (request.product() == ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE && quoteAttempts.incrementAndGet() == 2) {
                    metrics.counter("gmie.verification.fixture.provider.interruption").increment();
                    return new ProviderAcquisition.WireResponse(503, "application/json", Optional.empty(), new byte[0]);
                }
                String payload = switch (request.product()) {
                    case UPSTOX_GLOBAL_QUOTE -> """
                            {"status":"success","data":{"invented":{"instrument_token":"%s","last_price":123.4,
                             "last_trade_time":"%d","timestamp":"%s"}}}
                            """.formatted(GLOBAL_KEY, anchor.toEpochMilli(), anchor);
                    case UPSTOX_INSTRUMENT_NEWS -> {
                        metrics.summary("gmie.verification.fixture.news.batch.instruments").record(request.instrumentCount());
                        yield """
                                {"status":"success","data":{},"metadata":{"page":{"page_number":1,"page_size":16,
                                  "total_pages":0,"total_records":0}}}
                                """;
                    }
                    default -> throw new IllegalArgumentException("Unconfigured fixture route");
                };
                return new ProviderAcquisition.WireResponse(200, "application/json", Optional.empty(), payload.getBytes(StandardCharsets.UTF_8));
            });
        }, metrics);
        return new OperationalIngestion(runtime, journal.orElseThrow(), Map.of(quotePlan.request().product(), lane), List.of(), Optional.of(metrics));
    }

    OperationalIntelligence.Request policyRate(String attempt, Instant at, EventModel.Horizon horizon, Optional<Instant> comparison) {
        var decision = cut(at);
        var release = economics.rbi();
        var events = new EventModel.Request(decision, comparison.map(VerificationRights::cut), horizon, List.of(release.pointer()));
        var surprise = new SurpriseModel.Request(release.key(), decision, horizon, Optional.empty(), Optional.empty(), Optional.empty());
        return new OperationalIntelligence.Request(attempt, events, List.of(surprise), Optional.empty());
    }

    static HistoricalReconstruction.Request features(Instant at, Instant effective, EventModel.Horizon horizon, Optional<Instant> comparison) {
        return new HistoricalReconstruction.Request(cut(at), new ConstituentPlan.EventSpan(effective, at), horizon,
                comparison.map(VerificationRights::cut), Optional.empty(), Optional.empty());
    }

    private record Seed(JournalRequest.Policy policy, Observation fact) { }
}

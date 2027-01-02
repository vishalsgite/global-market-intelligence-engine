package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static com.zerored.gmie.acquisition.ProviderAcquisitionTest.*;
import static com.zerored.gmie.acquisition.ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS;
import static com.zerored.gmie.constituent.ConstituentAuthority.*;
import static com.zerored.gmie.temporal.TemporalEvidence.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class ProviderNewsScopeTest {
    private static final CompanyId A = new CompanyId("review-company-a");
    private static final CompanyId B = new CompanyId("review-company-b");
    private static final String A_ISIN = "XY0000000011";
    private static final String B_ISIN = "XY0000000029";
    private static final ProviderRequest.NewsInstrument A_KEY = new ProviderRequest.NewsInstrument(A, A_ISIN);
    private static final ProviderRequest.NewsInstrument B_KEY = new ProviderRequest.NewsInstrument(B, B_ISIN);
    private static final Window COVERED = new Window(at(0), at(300));
    private static final Dataset NEWS = dataset(UPSTOX_INSTRUMENT_NEWS);

    @Test
    void failedDispatchAndRepeatedPagesCannotStandInForAnotherCompany() {
        var planner = planner(clockAt(60), Optional.empty(), true, 300, 200);
        var a = news(planner, 60, A_KEY).orElseThrow();
        var b = news(planner, 60, B_KEY).orElseThrow();
        var batches = List.of(a, a, b);
        var turns = new OperationalIngestion.NewsTurns();
        var empty = Optional.of(new ProviderAcquisition.Diagnostics(EMPTY_UNCONFIRMED, 1,
                Optional.of(at(60)), Optional.empty(), Optional.empty()));
        for (int i = 0; i < 2; i++) {
            assertSame(a, turns.next(batches).orElseThrow());
            turns.complete(empty);
            assertEquals(1, turns.distinct());
        }
        for (var reason : List.of(BUSY, THROTTLED)) {
            assertSame(b, turns.next(batches).orElseThrow());
            turns.complete(Optional.of(new ProviderAcquisition.Diagnostics(reason, 0,
                    Optional.empty(), Optional.empty(), Optional.empty())));
            assertEquals(1, turns.distinct());
        }
        assertSame(b, turns.next(batches).orElseThrow());
        turns.complete(empty);
        assertEquals(2, turns.distinct());
        turns.next(List.of(a, b));
        turns.complete(empty);
        assertEquals(1, turns.distinct());
        assertSame(b, turns.next(List.of(news(planner, 60, A_KEY).orElseThrow(), b)).orElseThrow());
        turns.complete(Optional.of(new ProviderAcquisition.Diagnostics(UNAUTHORIZED, 1,
                Optional.empty(), Optional.empty(), Optional.empty())));
        assertEquals(0, turns.distinct());
    }

    @Test
    void laterCycleCannotBorrowAnEarlierTransportSuccess() {
        var planner = planner(clockAt(60), Optional.empty(), true, 300, 200);
        var a = news(planner, 60, A_KEY).orElseThrow();
        var b = news(planner, 60, B_KEY).orElseThrow();
        var plan = List.of(a, b);
        var turns = new OperationalIngestion.NewsTurns();
        var empty = Optional.of(new ProviderAcquisition.Diagnostics(EMPTY_UNCONFIRMED, 1,
                Optional.of(at(60)), Optional.empty(), Optional.empty()));
        for (var request : plan) {
            assertSame(request, turns.next(plan).orElseThrow());
            turns.complete(empty);
        }
        assertEquals(2, turns.distinct());
        assertSame(a, turns.next(plan).orElseThrow());
        turns.complete(empty);
        assertSame(b, turns.next(plan).orElseThrow());
        turns.complete(Optional.of(new ProviderAcquisition.Diagnostics(PARTIAL, 1,
                Optional.of(at(61)), Optional.empty(), Optional.empty())));
        assertEquals(2, turns.distinct());
        assertEquals(2, turns.rounds());
        assertTrue(turns.lastAgeMs() >= 0);
        assertEquals(0, turns.current());
        assertEquals(1, turns.last());
        assertEquals(1, turns.lastEmpty());
        assertSame(a, turns.next(plan).orElseThrow());
        assertEquals(0, turns.current());
        turns.complete(Optional.empty());
        assertSame(a, turns.next(plan).orElseThrow());
        assertEquals(1, turns.last());
        turns.complete(empty);
        assertSame(b, turns.next(plan).orElseThrow());
        turns.complete(empty);
        assertEquals(2, turns.last());
        assertEquals(2, turns.lastEmpty());
        turns.next(List.of(b, a));
        assertEquals(-1, turns.last());
        assertEquals(-1, turns.lastAgeMs());
        assertEquals(0, turns.rounds());
        assertEquals(0, turns.current());
        assertEquals(0, turns.distinct());
    }

    @Test
    void declaredZeroCannotDeliverAnArticleOrCountAsACheckedKey() {
        var clock = clockAt(65);
        var request = news(planner(clock, Optional.empty(), true, 300, 200), 65, A_KEY).orElseThrow();
        var inconsistent = page(A_ISIN).replace("total_records\":1", "total_records\":0")
                .replace("total_pages\":1", "total_pages\":0");
        try (var runtime = runtime(clock, (a, b, c) -> json(inconsistent))) {
            var response = runtime.fetch(plan(NEWS, request));
            assertEquals(SCHEMA_WITHHELD, response.diagnostics().state());
            assertTrue(response.items().isEmpty());
            var turns = new OperationalIngestion.NewsTurns();
            turns.next(List.of(request));
            turns.complete(Optional.of(response.diagnostics()));
            assertEquals(0, turns.last());
        }
    }

    @Test
    void singlePageShortfallCannotClaimTransportCompleteness() {
        var clock = clockAt(65);
        var request = news(planner(clock, Optional.empty(), true, 300, 200), 65, A_KEY).orElseThrow();
        try (var runtime = runtime(clock, (a, b, c) -> json(page(A_ISIN).replace("total_records\":1", "total_records\":2")))) {
            var response = runtime.fetch(plan(NEWS, request));
            assertEquals(PARTIAL, response.diagnostics().state());
            assertEquals(1, response.items().size());
        }
    }

    @Test
    void repeatedRowCannotSatisfyTwoDeclaredStories() {
        var clock = clockAt(65);
        var request = news(planner(clock, Optional.empty(), true, 300, 200), 65, A_KEY).orElseThrow();
        var repeated = """
                {"article_link":"https://example.invalid/repeated","published_time":%d}
                """.formatted(at(55).toEpochMilli());
        var body = """
                {"status":"success","data":{"NSE_EQ|%s":[%s,%s]},
                "metadata":{"page":{"page_number":1,"page_size":10,"total_records":2,"total_pages":1}}}
                """.formatted(A_ISIN, repeated, repeated);
        try (var runtime = runtime(clock, (a, b, c) -> json(body))) {
            var response = runtime.fetch(plan(NEWS, request));
            assertEquals(PARTIAL, response.diagnostics().state());
            assertEquals(1, response.items().size());
            var turns = new OperationalIngestion.NewsTurns();
            turns.next(List.of(request));
            turns.complete(Optional.of(response.diagnostics()));
            assertEquals(0, turns.last());
        }
    }

    @Test
    void currentAdditionAndRemovalUseHalfOpenEffectiveBoundaries() {
        var clock = clockAt(59);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        assertTrue(news(planner, 59, B_KEY).isEmpty());
        var calls = new AtomicInteger();
        try (var runtime = runtime(clock, (a, b, c) -> { calls.incrementAndGet(); return json(page(B_ISIN)); })) {
            clock.move(Duration.ofSeconds(1));
            assertEquals(COMPLETE, runtime.fetch(plan(NEWS, news(planner, 60, B_KEY).orElseThrow())).diagnostics().state());
            var aPlan = plan(NEWS, news(planner, 60, A_KEY).orElseThrow());
            clock.move(Duration.ofSeconds(40));
            assertEquals(UNAUTHORIZED, runtime.fetch(aPlan).diagnostics().state());
            assertTrue(news(planner, 100, A_KEY).isEmpty());
            assertTrue(news(planner, 60, A_KEY).isPresent());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void retryRechecksConstituentAuthorityAfterTheDelay() {
        var clock = clockAt(65);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        var route = newsRoute();
        var calls = new AtomicInteger();
        var delays = new AtomicInteger();
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings(UPSTOX_INSTRUMENT_NEWS, route), catalog(NEWS),
                rights(clock, NEWS, Set.of("wire-non-display")), clock, (request, timeout, maximum) -> {
                    calls.incrementAndGet();
                    return response(503, "application/json", "", null);
                }, ignored -> {
                    delays.incrementAndGet();
                    clock.move(Duration.ofSeconds(35));
                })) {
            var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
            var result = runtime.fetch(query);
            assertEquals(UNAUTHORIZED, result.diagnostics().state());
            assertEquals(1, result.diagnostics().attempts());
            assertEquals(1, calls.get());
            assertEquals(1, delays.get());
        }
    }

    @Test
    void pageTwoCannotInheritPageOnePermissionAfterRemoval() {
        var clock = clockAt(60);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        var first = news(planner, 60, A_KEY).orElseThrow();
        var second = ProviderRequest.constituentNews(planner, new Cut(at(60), at(60), Mode.SYNTHETIC, Use.KNOWN_CONTEXT,
                Optional.empty()), List.of(A_KEY), 2, 10).orElseThrow();
        var calls = new AtomicInteger();
        try (var runtime = runtime(clock, (a,b,c) -> {
            calls.incrementAndGet();
            return json(page(A_ISIN));
        })) {
            assertEquals(COMPLETE, runtime.fetch(plan(NEWS, first)).diagnostics().state());
            clock.move(Duration.ofSeconds(40));
            var denied = runtime.fetch(plan(NEWS, second)).diagnostics();
            assertEquals(UNAUTHORIZED, denied.state());
            assertEquals(0, denied.attempts());
            assertEquals(1, calls.get());
        }
    }

    @Test
    void scheduledPollRechecksAnEarlierPlanAfterRemoval() throws Exception {
        var clock = clockAt(65);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
        var report = new CompletableFuture<ProviderAcquisition.Diagnostics>();
        try (var runtime = runtime(clock, (a, b, c) -> fail("Obsolete scheduled request reached transport"))) {
            var tick = runtime.schedule(query, () -> {
                clock.move(Duration.ofSeconds(35));
                return Optional.of(query);
            }, () -> fail("Obsolete scheduled request reached credential resolution"), report::complete).orElseThrow();
            assertEquals(UNAUTHORIZED, report.get(5, TimeUnit.SECONDS).state());
            assertTrue(tick.cancel(false));
            assertTrue(runtime.schedule(query, () -> Optional.of(query), Optional::empty, ignored -> fail()).isEmpty());
        }
    }

    @Test
    void membershipChangeDuringCredentialResolutionPreventsDispatch() {
        var clock = clockAt(65);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
        try (var runtime = runtime(clock, (a, b, c) -> fail("Obsolete request reached transport"))) {
            var result = runtime.fetch(query, () -> {
                clock.move(Duration.ofSeconds(35));
                return Optional.empty();
            });
            assertEquals(UNAUTHORIZED, result.diagnostics().state());
            assertEquals(0, result.diagnostics().attempts());
        }
    }

    @Test
    void validWirePayloadIsWithheldIfMembershipChangesBeforeResultAcceptance() {
        var clock = clockAt(65);
        var planner = planner(clock, Optional.empty(), true, 300, 200);
        var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
        var route = newsRoute();
        try (var runtime = ProviderAcquisition.fixtureRuntime(settings(UPSTOX_INSTRUMENT_NEWS, route), catalog(NEWS),
                rights(clock, NEWS, Set.of("wire-non-display")), clock,
                (request, timeout, maximum) -> json(page(A_ISIN)), Thread::sleep,
                (request, wire, max, received, fields) -> {
                    var decoded = ProviderPayloads.decode(request, wire, max, received, fields);
                    assertEquals(1, decoded.items().size());
                    clock.move(Duration.ofSeconds(35));
                    return decoded;
                })) {
            var result = runtime.fetch(query);
            assertEquals(UNAUTHORIZED, result.diagnostics().state());
            assertEquals(1, result.diagnostics().attempts());
            assertTrue(result.items().isEmpty());
            assertTrue(result.diagnostics().lastSuccessfulCheck().isEmpty());
        }
    }

    @Test
    void discontinuedListingCannotAuthorizeAcquisitionEvenWithContinuingMembership() {
        var clock = clockAt(65);
        var planner = planner(clock, Optional.empty(), false, 100, 200);
        var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
        try (var runtime = runtime(clock, (a, b, c) -> fail("Discontinued listing reached transport"))) {
            clock.move(Duration.ofSeconds(35));
            assertEquals(UNAUTHORIZED, runtime.fetch(query).diagnostics().state());
            assertTrue(news(planner, 100, A_KEY).isEmpty());
            assertTrue(news(planner, 100, B_KEY).isPresent());
        }
    }

    @Test
    void expiredOrLaterKnownConflictingAuthorityCannotAuthorizeExistingRequest() {
        var conflicted = membership("conflicting-cohort", List.of(row(A, true, 0, 300), row(A, false, 90, 300),
                row(B, false, 0, 60), row(B, true, 60, 300)));
        for (boolean expires : List.of(false, true)) {
            var clock = clockAt(65);
            var planner = planner(clock, expires ? Optional.empty() : Optional.of(conflicted), false, 300, expires ? 100 : 200);
            var query = plan(NEWS, news(planner, 65, A_KEY).orElseThrow());
            try (var runtime = runtime(clock, (a, b, c) -> fail("Unavailable authority reached transport"))) {
                clock.move(Duration.ofSeconds(35));
                assertEquals(UNAUTHORIZED, runtime.fetch(query).diagnostics().state());
                if (!expires) assertTrue(news(planner, 65, A_KEY).isPresent());
            }
        }
    }

    private static ProviderAcquisition runtime(MutableClock clock, ProviderAcquisition.Transport transport) {
        return ProviderAcquisition.fixtures(settings(UPSTOX_INSTRUMENT_NEWS, newsRoute()), catalog(NEWS),
                rights(clock, NEWS, Set.of("wire-non-display")), clock, transport);
    }

    private static ProviderAcquisition.RoutePolicy newsRoute() {
        return route(UPSTOX_INSTRUMENT_NEWS, NEWS, true, 2, new ProviderAcquisition.Budget(8, Duration.ofSeconds(1)));
    }

    private static Optional<ProviderRequest> news(ConstituentPlanner planner, long cutoff, ProviderRequest.NewsInstrument instrument) {
        return ProviderRequest.constituentNews(planner, new Cut(at(cutoff), at(cutoff), Mode.SYNTHETIC, Use.KNOWN_CONTEXT,
                Optional.empty()), List.of(instrument), 1, 10);
    }

    private static String page(String isin) {
        return """
                {"status":"success","data":{"NSE_EQ|%s":[{"article_link":"https://example.invalid/invented-story","published_time":%d}]},
                "metadata":{"page":{"page_number":1,"page_size":10,"total_records":1,"total_pages":1}}}
                """.formatted(isin, at(55).toEpochMilli());
    }

    private static MutableClock clockAt(long second) {
        var clock = new MutableClock();
        clock.move(Duration.ofSeconds(second));
        return clock;
    }

    private static Instant at(long second) { return NOW.plusSeconds(second); }

    private static MembershipRow row(CompanyId company, boolean member, long from, long until) {
        return new MembershipRow(company, Optional.empty(), member, new Window(at(from), at(until)));
    }

    private static Membership membership(String version, List<MembershipRow> rows) {
        return new Membership(version, COVERED, Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(A, B), rows);
    }

    private static Entity entity(CompanyId company, String isin, long listingEnd) {
        return new Entity(company, EntityKind.LEGAL_COMPANY, COVERED, List.of(new Security("fixture-shares", Optional.of(isin),
                COVERED, List.of(new Listing("fixture-nse", "NSE", new Window(at(0), at(listingEnd)))))));
    }

    private static ConstituentPlanner planner(MutableClock clock, Optional<Membership> later, boolean removeA, long listingEnd,
            long grantExpiry) {
        var publisher = new Dataset(new DatasetId(NEWS.id().provider(), "event-memory-news-scope-authority"), Route.IN_MEMORY,
                Set.of(Capability.PUBLICATION), Set.of(Category.PUBLICATION), Qualification.QUALIFIED,
                SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, NEWS.entitlementReference());
        var authority = new Entitlement.Evidence("fixture", "v1", "review-listed-cohort");
        var grants = List.of(Entitlement.Operation.FINGERPRINT, Entitlement.Operation.RESEARCH, Entitlement.Operation.DERIVE)
                .stream().map(op -> new Entitlement.Grant(op.name(), 1, new Entitlement.Scope(publisher.id(), Route.IN_MEMORY,
                        "PUBLICATION", Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                        op, publisher.entitlementReference()), Entitlement.Effect.ALLOW, at(0), at(0), at(grantExpiry), authority, List.of()))
                .toList();
        var rows = new ArrayList<>(List.of(row(B, false, 0, 60), row(B, true, 60, 300)));
        rows.add(row(A, true, 0, removeA ? 100 : 300));
        if (removeA) rows.add(row(A, false, 100, 300));
        var facts = new ArrayList<Observation>();
        var streams = new ArrayList<Stream>();
        for (var entity : List.of(entity(A, A_ISIN, listingEnd), entity(B, B_ISIN, 300))) {
            streams.add(new Stream(entity.kind(), entity.subject(), List.of(publish(publisher, entity, 5, facts))));
        }
        var initial = membership("original-cohort", rows);
        var editions = new ArrayList<>(List.of(publish(publisher, initial, 10, facts)));
        later.ifPresent(value -> editions.add(publish(publisher, value, 90, facts)));
        streams.add(new Stream(initial.kind(), initial.subject(), editions));
        var reader = new EventEvidence.Memory(publisher, Category.PUBLICATION, new Entitlement(clock, Set.of(authority), grants),
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())), facts);
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1), Set.of(), null, null);
        return new ConstituentPlanner(settings, new Registry("review-authority-v1", publisher.id(), streams), Optional.of(reader));
    }

    private static Edition publish(Dataset publisher, Definition value, long known, List<Observation> facts) {
        var subject = sourceSubject(value.kind(), value.subject());
        var ref = new Observation.RevisionRef(new ObservationIdentity.Scope(publisher.id(), ObservationIdentity.Namespace.SYNTHETIC),
                subject, "edition-" + known);
        var stamps = new EnumMap<Field, Stamp>(Field.class);
        for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION,
                Field.CONSUMER_DURABLE)) {
            stamps.put(field, Stamp.exact(at(known), Origin.SYNTHETIC, "fixture-current-authority"));
        }
        stamps.put(Field.SOURCE_PUBLICATION, Stamp.exact(at(known - 1), Origin.SYNTHETIC, "fixture-publication"));
        var fact = new Observation(new Observation.Claim(ref, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference(value.reference())),
                new com.zerored.gmie.temporal.TemporalEvidence(stamps, Optional.empty(), Optional.empty()),
                Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-authority"), publisher.definitionVersion(),
                        "invented", Optional.empty())), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);
        facts.add(fact);
        return new Edition(new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty()), Optional.of(value));
    }
}

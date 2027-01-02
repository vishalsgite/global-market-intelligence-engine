package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static com.zerored.gmie.acquisition.ProviderAcquisitionTest.*;
import static com.zerored.gmie.acquisition.ProviderQualification.Field.*;
import static com.zerored.gmie.acquisition.ProviderQualification.Use.*;
import static com.zerored.gmie.acquisition.ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.ProviderAcquisition.Budget;
import com.zerored.gmie.acquisition.ProviderAcquisition.Plan;
import com.zerored.gmie.acquisition.ProviderAcquisition.Transport;
import com.zerored.gmie.acquisition.ProviderAcquisition.WireResponse;
import com.zerored.gmie.acquisition.ProviderQualification.Account;
import com.zerored.gmie.acquisition.ProviderQualification.Credential;
import com.zerored.gmie.acquisition.ProviderQualification.Field;
import com.zerored.gmie.acquisition.ProviderQualification.Grant;
import com.zerored.gmie.acquisition.ProviderQualification.Scope;
import com.zerored.gmie.acquisition.ProviderQualification.Use;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** Synthetic account, permission editions and transport only. No token or HTTP client. */
class NewsQualificationTest {
    private static final Dataset DATA = dataset(UPSTOX_INSTRUMENT_NEWS);
    private static final NewsUniverse ROSTER = NewsUniverseTest.universe(NOW);
    private static final Plan FIRST = plan(DATA, ROSTER.page(1, 1, 1, NOW).orElseThrow().getFirst());
    private static final Account ACCOUNT = new Account("fixture", "invented", "group", "IN", "internal",
            Entitlement.Environment.SYNTHETIC);
    private static final Window WINDOW = new Window(NOW.minusSeconds(1), NOW.plusSeconds(60));
    private static final Credential VALID = new Credential(ACCOUNT.account(), "ref", WINDOW, false);
    private static final Set<Field> REQUIRED = Set.of(CLOCKS, NEWS_URL, NEWS_TAG, NEWS_PAGE);
    private static final Set<Field> ALL = Set.of(CLOCKS, NEWS_URL, NEWS_TAG, NEWS_PAGE, HEADLINE, SUMMARY);
    private static final Set<Use> USES = Set.of(DISPATCH, NORMALIZE, FINGERPRINT, DERIVE);
    private static final Grant GRANT = grant(scope(Set.copyOf(ROSTER.keys())), ALL, USES);
    private static final Transport NO_DISPATCH = (request, timeout, max) -> fail("Unauthorized transport");

    @Test
    void overlappingBatchCannotUseASubstitutedOrIncompleteRoster() {
        var changed = new HashSet<>(ROSTER.keys());
        changed.remove(ROSTER.keys().getLast());
        assertThrows(IllegalArgumentException.class, () -> scope(changed));
        changed.add("NSE_EQ|XY0000000051");
        assertTrue(changed.containsAll(FIRST.request().keys()));
        var replacement = grant(scope(changed), ALL, USES);
        var qualification = new ProviderQualification(replacement, () -> Optional.of(replacement),
                () -> fail("Reject the roster before credential lookup"));
        denied(qualification);
    }

    @Test
    void eachMetadataGrantAndEachUseIsRequiredBeforeDispatch() {
        for (var field : REQUIRED) {
            var fields = EnumSet.copyOf(ALL);
            fields.remove(field);
            denied(permission(grant(GRANT.scope(), fields, USES)));
        }
        for (var use : USES) {
            var uses = EnumSet.copyOf(USES);
            uses.remove(use);
            denied(permission(grant(GRANT.scope(), ALL, uses)));
        }
        for (var missing : List.of("wire-non-display", "fingerprint", "acquire")) {
            var clock = new MutableClock();
            try (var acquisition = runtime(clock, permission(GRANT), Set.of(missing), NO_DISPATCH)) {
                assertEquals(UNAUTHORIZED, acquisition.fetch(FIRST).diagnostics().state());
            }
        }
    }

    @Test
    void fieldMaskIsTheIntersectionOfProductAndIndependentEntitlement() {
        for (var permitted : List.of(ALL, REQUIRED, Set.of(CLOCKS, NEWS_URL, NEWS_TAG, NEWS_PAGE, SUMMARY))) {
            var qualification = permission(grant(GRANT.scope(), permitted, USES));
            var clock = new MutableClock();
            for (var withheld : List.of("news-headline", "news-summary", "none")) {
                try (var acquisition = runtime(clock, qualification, Set.of(withheld), (r, t, b) -> article(r, 1))) {
                    var result = acquisition.fetch(FIRST);
                    assertEquals(COMPLETE, result.diagnostics().state());
                    assertTrue(result.newsPage().orElseThrow().consistent());
                    var item = assertInstanceOf(ProviderPayloads.News.class, result.items().getFirst());
                    assertEquals(permitted.contains(HEADLINE) && !withheld.equals("news-headline"), item.headline().isPresent());
                    assertEquals(permitted.contains(SUMMARY) && !withheld.equals("news-summary"), item.summary().isPresent());
                    assertFalse(result.toString().contains("Invented"));
                }
            }
        }
    }

    @Test
    void normalizationRequiresSeparatePublicationDerivationAndDoesNotConferRetentionOrTraining() {
        var policy = permission(GRANT);
        assertFalse(policy.storageAllowed(NOW, Duration.ofSeconds(1)));
        assertFalse(policy.permits(TRAIN, NOW));
        for (boolean allowed : List.of(true, false)) {
            var missing = allowed ? Set.<String>of() : Set.of("derive");
            try (var acquisition = runtime(new MutableClock(), policy, missing, (r, t, b) -> article(r, 1))) {
                assertEquals(COMPLETE, acquisition.fetch(FIRST).diagnostics().state());
                assertEquals(allowed, acquisition.canNormalize(FIRST));
            }
        }
    }

    @Test
    void invalidTokenOrRevokedGrantCannotReachTransport() {
        for (var credential : List.of(new Credential("other", "ref", WINDOW, false),
                new Credential("invented", "wrong-ref", WINDOW, false),
                new Credential("invented", "ref", WINDOW, true),
                new Credential("invented", "ref", new Window(WINDOW.from(), NOW), false))) {
            denied(new ProviderQualification(GRANT, () -> Optional.of(GRANT), () -> Optional.of(credential)));
        }
        denied(new ProviderQualification(GRANT, () -> Optional.of(GRANT), Optional::empty));
        denied(new ProviderQualification(GRANT, Optional::empty, () -> Optional.of(VALID)));
        denied(permission(new Grant(GRANT.scope(), WINDOW, NOW, ALL, USES, Duration.ZERO, true)));
    }

    @Test
    void replacementDuringTransportWithholdsBothItemsAndPaginationMetadata() {
        for (boolean membershipChange : List.of(false, true)) {
            var current = new AtomicReference<>(GRANT);
            var permission = new ProviderQualification(GRANT, () -> Optional.of(current.get()), () -> Optional.of(VALID));
            var clock = new MutableClock();
            var changing = NewsUniverseTest.replacement(NOW, NOW.plusSeconds(10));
            // The last batch's key is unchanged when the first member leaves.
            var plan = plan(DATA, changing.page(1, 1, 1, NOW).orElseThrow().getLast());
            try (var acquisition = runtime(clock, permission, Set.of(), (r, t, b) -> {
                if (membershipChange) clock.move(Duration.ofSeconds(10));
                else current.set(grant(GRANT.scope(), REQUIRED, USES));
                return article(r, 1);
            })) {
                var result = acquisition.fetch(plan);
                assertEquals(UNAUTHORIZED, result.diagnostics().state());
                assertEquals(1, result.diagnostics().attempts());
                assertTrue(result.diagnostics().lastSuccessfulCheck().isEmpty());
                assertTrue(result.newsPage().isEmpty());
                assertTrue(result.items().isEmpty());
            }
        }
    }

    @Test
    void partialPageConsumesAccountBudgetEvenWhenRouteBudgetRemains() {
        var clock = new MutableClock();
        var calls = new AtomicInteger();
        var next = plan(DATA, ROSTER.page(1, 2, 1, NOW).orElseThrow().getFirst());
        var account = new ProviderAcquisition.ProviderPolicy(List.of(new Budget(1, Duration.ofSeconds(1))),
                1, 3, Duration.ofSeconds(10));
        try (var acquisition = runtime(clock, permission(GRANT), Set.of(), (r, t, b) -> {
            calls.incrementAndGet();
            return article(r, 2);
        }, account)) {
            assertEquals(PARTIAL, acquisition.fetch(FIRST).diagnostics().state());
            clock.move(Duration.ofSeconds(1).minusNanos(1));
            var held = acquisition.fetch(next).diagnostics();
            assertEquals(THROTTLED, held.state());
            assertEquals(0, held.attempts());
            assertEquals(1, calls.get());
            clock.move(Duration.ofNanos(1));
            assertEquals(PARTIAL, acquisition.fetch(next).diagnostics().state());
            assertEquals(2, calls.get());
        }
    }

    @Test
    void partialPageDoesNotBypassRetryAfterAcrossBatches() {
        var clock = new MutableClock();
        var calls = new AtomicInteger();
        var next = plan(DATA, ROSTER.page(1, 2, 1, NOW).orElseThrow().getFirst());
        var other = plan(DATA, ROSTER.page(1, 1, 1, NOW).orElseThrow().getLast());
        try (var acquisition = runtime(clock, permission(GRANT), Set.of(), (r, t, b) ->
                calls.incrementAndGet() == 2 ? response(429, "application/json", "", "20") : article(r, 2))) {
            var first = acquisition.fetch(FIRST);
            assertEquals(PARTIAL, first.diagnostics().state());
            assertTrue(first.newsPage().orElseThrow().consistent());
            var throttled = acquisition.fetch(next);
            assertEquals(THROTTLED, throttled.diagnostics().state());
            assertTrue(throttled.newsPage().isEmpty());
            clock.move(Duration.ofSeconds(20).minusNanos(1));
            var held = acquisition.fetch(other).diagnostics();
            assertEquals(THROTTLED, held.state());
            assertEquals(0, held.attempts());
            assertEquals(Optional.of(NOW.plusSeconds(20)), held.retryNotBefore());
            assertEquals(2, calls.get());
            clock.move(Duration.ofNanos(1));
            var second = acquisition.fetch(next);
            assertEquals(PARTIAL, second.diagnostics().state());
            assertEquals(2, second.newsPage().orElseThrow().number());
            assertEquals(3, calls.get());
        }
    }

    private static Scope scope(Set<String> keys) {
        return new Scope(ACCOUNT, DATA, UPSTOX_INSTRUMENT_NEWS, keys, Optional.of("ref"), "edition");
    }

    private static Grant grant(Scope scope, Set<Field> fields, Set<Use> uses) {
        return new Grant(scope, WINDOW, NOW, fields, uses, Duration.ZERO, false);
    }

    private static ProviderQualification permission(Grant grant) {
        return new ProviderQualification(grant, () -> Optional.of(grant), () -> Optional.of(VALID));
    }

    private static void denied(ProviderQualification policy) {
        try (var acquisition = runtime(new MutableClock(), policy, Set.of(), NO_DISPATCH)) {
            var result = acquisition.fetch(FIRST, () -> fail("Unauthorized credential resolution"));
            assertEquals(UNAUTHORIZED, result.diagnostics().state());
            assertEquals(0, result.diagnostics().attempts());
            assertTrue(result.newsPage().isEmpty());
            assertTrue(result.items().isEmpty());
        }
    }

    private static ProviderAcquisition runtime(MutableClock clock, ProviderQualification policy, Set<String> missing,
            Transport transport) {
        return runtime(clock, policy, missing, transport, provider(3));
    }

    private static ProviderAcquisition runtime(MutableClock clock, ProviderQualification policy, Set<String> missing,
            Transport transport, ProviderAcquisition.ProviderPolicy account) {
        var evidence = new Entitlement.Evidence("fixture", "v1", "offline-news");
        var grants = new ArrayList<Entitlement.Grant>();
        var operations = Map.of("acquire", Operation.AUTO_ACQUIRE, "fingerprint", Operation.FINGERPRINT,
                "derive", Operation.DERIVE, "wire-non-display", Operation.DERIVE,
                "news-headline", Operation.DERIVE, "news-summary", Operation.DERIVE);
        operations.forEach((id, operation) -> {
            if (missing.contains(id)) return;
            var artifact = id.contains("-") ? id : "PUBLICATION";
            var scope = new Entitlement.Scope(DATA.id(), DATA.route(), artifact, ACCOUNT.environment(),
                    Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY, operation, DATA.entitlementReference());
            grants.add(new Entitlement.Grant(id, 1, scope, Entitlement.Effect.ALLOW, NOW, WINDOW.from(), WINDOW.until(),
                    evidence, List.of()));
        });
        var rights = new Entitlement(clock, Set.of(evidence), grants);
        var route = route(UPSTOX_INSTRUMENT_NEWS, DATA, true, 1, new Budget(10, Duration.ofMinutes(1)));
        var settings = new ProviderAcquisition.Settings(null, Map.of(UPSTOX_INSTRUMENT_NEWS.provider(), account),
                Map.of(UPSTOX_INSTRUMENT_NEWS, route));
        return ProviderAcquisition.qualifiedFixtures(settings, catalog(DATA),
                rights, clock, transport, Map.of(UPSTOX_INSTRUMENT_NEWS, policy));
    }

    private static WireResponse article(ProviderRequest request, int pages) {
        return json("""
                {"status":"success","data":{"%s":[{"heading":"Invented title","summary":"Invented summary",
                 "article_link":"https://example.invalid/invented-%d","published_time":%d}]},
                 "metadata":{"page":{"page_number":%d,"page_size":1,"total_records":%d,"total_pages":%d}}}
                """.formatted(request.keys().getFirst(), request.page(), NOW.minusMillis(1).toEpochMilli(),
                request.page(), pages, pages));
    }
}

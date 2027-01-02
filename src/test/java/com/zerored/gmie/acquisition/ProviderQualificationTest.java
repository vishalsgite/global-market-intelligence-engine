package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderAcquisition.State.*;
import static com.zerored.gmie.acquisition.ProviderAcquisitionTest.*;
import static com.zerored.gmie.acquisition.ProviderQualification.Field.*;
import static com.zerored.gmie.acquisition.ProviderQualification.Use.*;
import static com.zerored.gmie.acquisition.ProviderRequest.Product.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.ProviderAcquisition.Budget;
import com.zerored.gmie.acquisition.ProviderAcquisition.Plan;
import com.zerored.gmie.acquisition.ProviderAcquisition.Settings;
import com.zerored.gmie.acquisition.ProviderQualification.Account;
import com.zerored.gmie.acquisition.ProviderQualification.Credential;
import com.zerored.gmie.acquisition.ProviderQualification.Field;
import com.zerored.gmie.acquisition.ProviderQualification.Grant;
import com.zerored.gmie.acquisition.ProviderQualification.Scope;
import com.zerored.gmie.acquisition.ProviderQualification.Use;
import com.zerored.gmie.acquisition.ProviderRequest.Product;
import com.zerored.gmie.policy.Entitlement.Environment;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ProviderQualificationTest {
    private static final Account ACCOUNT = new Account("installation", "invented", "group", "IN",
            "internal", Environment.SYNTHETIC);
    private static final Window VALIDITY = new Window(NOW.minusSeconds(20), NOW.plusSeconds(60));
    private static final Credential CREDENTIAL = new Credential("invented", "ref", VALIDITY, false);
    private static final Plan REQUEST = plan(dataset(UPSTOX_GLOBAL_QUOTE), ProviderRequest.quotes(List.of(KEY)));
    private static final Set<Field> CORE = Set.of(PRICE, SYMBOL, CLOCKS);
    private static final Set<Use> WIRE = Set.of(DISPATCH, NORMALIZE);

    @Test
    void grantNeedsBothEffectiveAndKnownTimeAndCannotSurviveRevocationOrReplacement() {
        var pinned = grant(UPSTOX_GLOBAL_QUOTE, CORE, WIRE);
        var current = new AtomicReference<>(pinned);
        var policy = new ProviderQualification(pinned, () -> Optional.ofNullable(current.get()), () -> Optional.of(CREDENTIAL));
        assertFalse(policy.dispatch(REQUEST, NOW.minusNanos(1)));
        assertTrue(policy.dispatch(REQUEST, NOW));
        assertTrue(policy.dispatch(REQUEST, VALIDITY.until().minusNanos(1)));
        assertFalse(policy.dispatch(REQUEST, VALIDITY.until()));
        current.set(new Grant(pinned.scope(), VALIDITY, NOW, CORE, WIRE, pinned.retention(), true));
        assertFalse(policy.dispatch(REQUEST, NOW));
        assertFalse(policy(current.get()).dispatch(REQUEST, NOW));
        var changed = new Scope(ACCOUNT, pinned.scope().dataset(), UPSTOX_GLOBAL_QUOTE,
                Set.of(KEY), Optional.of("ref"), "other-edition");
        current.set(new Grant(changed, VALIDITY, NOW, CORE, WIRE, pinned.retention(), false));
        assertFalse(policy.dispatch(REQUEST, NOW));
        current.set(grant(UPSTOX_GLOBAL_QUOTE, Set.of(PRICE, SYMBOL), WIRE));
        assertFalse(policy.dispatch(REQUEST, NOW));
        current.set(null);
        assertFalse(policy.dispatch(REQUEST, NOW));
        var unavailable = new ProviderQualification(pinned, () -> { throw new IllegalStateException(); },
                () -> fail("No credential lookup without permission"));
        assertFalse(unavailable.dispatch(REQUEST, NOW));
    }

    @Test
    void invalidCredentialsDenyDispatchButDoNotManufactureOrEraseReadPermission() {
        var pinned = grant(UPSTOX_GLOBAL_QUOTE, CORE, Set.of(DISPATCH, NORMALIZE, READ));
        for (var invalid : List.of(new Credential("another", "ref", VALIDITY, false),
                new Credential("invented", "replaced", VALIDITY, false),
                new Credential("invented", "ref", VALIDITY, true),
                new Credential("invented", "ref", new Window(NOW.minusSeconds(1), NOW), false),
                new Credential("invented", "ref", new Window(NOW.plusNanos(1), VALIDITY.until()), false))) {
            var policy = new ProviderQualification(pinned, () -> Optional.of(pinned), () -> Optional.of(invalid));
            assertFalse(policy.dispatch(REQUEST, NOW));
            assertTrue(policy.permits(READ, NOW));
            assertFalse(policy.permits(DERIVE, NOW));
        }
        var missing = new ProviderQualification(pinned, () -> Optional.of(pinned), Optional::empty);
        assertFalse(missing.dispatch(REQUEST, NOW));
        var unavailable = new ProviderQualification(pinned, () -> Optional.of(pinned), () -> { throw new IllegalStateException(); });
        assertFalse(unavailable.dispatch(REQUEST, NOW));
        assertFalse(policy(grant(UPSTOX_GLOBAL_QUOTE, CORE, WIRE)).permits(READ, NOW));
    }

    @Test
    void dispatchChecksProductDatasetEnvironmentInstrumentAndEachMandatoryField() {
        var policy = policy(grant(UPSTOX_GLOBAL_QUOTE, CORE, WIRE));
        var day = LocalDate.of(2025, 1, 3);
        assertFalse(policy.dispatch(new Plan(REQUEST.dataset(), REQUEST.request(), Environment.LIVE), NOW));
        assertFalse(policy.dispatch(plan(dataset(UPSTOX_GLOBAL_HISTORY), REQUEST.request()), NOW));
        assertFalse(policy.dispatch(plan(dataset(UPSTOX_GLOBAL_QUOTE), ProviderRequest.intraday(KEY, day)), NOW));
        assertFalse(policy.dispatch(plan(dataset(UPSTOX_GLOBAL_QUOTE),
                ProviderRequest.quotes(List.of(KEY, "GLOBAL_INDEX|Other"))), NOW));
        for (var field : CORE) {
            var missing = EnumSet.copyOf(CORE);
            missing.remove(field);
            assertFalse(policy(grant(UPSTOX_GLOBAL_QUOTE, missing, WIRE)).dispatch(REQUEST, NOW));
        }
        for (var single : WIRE) {
            assertFalse(policy(grant(UPSTOX_GLOBAL_QUOTE, CORE, Set.of(single))).dispatch(REQUEST, NOW));
        }
        assertThrows(IllegalArgumentException.class, () -> new Scope(ACCOUNT, dataset(UPSTOX_GLOBAL_QUOTE),
                UPSTOX_GLOBAL_QUOTE, Set.of(KEY), Optional.empty(), "edition"));
    }

    @Test
    void optionalQuoteFieldsRequireIndependentRightsEvenWhenAReportedCountIsZero() {
        var zero = Optional.of(BigDecimal.ZERO);
        var noCount = Optional.<BigDecimal>empty();
        var present = Optional.of(NOW);
        var price = BigDecimal.TEN;
        var nested = new ProviderPayloads.Ohlc(price, price, price, price, zero, present);
        var quote = new ProviderPayloads.Quote(KEY, price, present, present, Optional.of(price), NOW,
                Optional.of("Alias"), zero, zero, Optional.of(nested));
        assertTrue(policy(grant(UPSTOX_GLOBAL_QUOTE, EnumSet.allOf(Field.class), WIRE)).accepts(quote));
        for (var field : List.of(OHLC, VOLUME, OPEN_INTEREST, PREVIOUS_CLOSE)) {
            assertFalse(policy(grant(UPSTOX_GLOBAL_QUOTE, EnumSet.complementOf(EnumSet.of(field)), WIRE)).accepts(quote));
        }
        var nestedOnly = new ProviderPayloads.Quote(KEY, price, present, present, noCount, NOW,
                Optional.of("Alias"), noCount, noCount, Optional.of(nested));
        var policy = policy(grant(UPSTOX_GLOBAL_QUOTE, Set.of(PRICE, SYMBOL, CLOCKS, OHLC), WIRE));
        assertFalse(policy.accepts(nestedOnly));
        assertTrue(policy.accepts(new ProviderPayloads.Quote(KEY, price, present, present, noCount, NOW,
                Optional.of("Alias"), noCount, noCount, Optional.empty())));
    }

    @Test
    void historyAndIntradayRequireExplicitHistoryRightsAndFieldGrants() {
        var day = LocalDate.of(2025, 1, 3);
        var fields = Set.of(PRICE, CLOCKS, OHLC);
        var uses = Set.of(DISPATCH, NORMALIZE, HISTORY);
        var amount = BigDecimal.ONE;
        var candle = new ProviderPayloads.Candle(KEY, NOW.minusSeconds(60).atOffset(ZoneOffset.UTC),
                amount, amount, amount, amount, Optional.of(amount), Optional.of(BigDecimal.ZERO), NOW);
        for (var request : List.of(ProviderRequest.history(KEY, ProviderRequest.Unit.DAYS, day, day),
                ProviderRequest.intraday(KEY, day))) {
            var product = request.product();
            var plan = plan(dataset(product), request);
            assertFalse(policy(grant(product, fields, WIRE)).dispatch(plan, NOW));
            assertFalse(policy(grant(product, CORE, uses)).dispatch(plan, NOW));
            assertTrue(policy(grant(product, fields, uses)).dispatch(plan, NOW));
            assertFalse(policy(grant(product, Set.of(PRICE, CLOCKS, OHLC, VOLUME), uses)).accepts(candle));
            assertFalse(policy(grant(product, Set.of(PRICE, CLOCKS, OHLC, OPEN_INTEREST), uses)).accepts(candle));
            assertTrue(policy(grant(product, Set.of(PRICE, CLOCKS, OHLC, VOLUME, OPEN_INTEREST), uses)).accepts(candle));
        }
    }

    @Test
    void masterNeedsFingerprintAuthorityAndNeverNeedsACredential() {
        var plan = plan(dataset(UPSTOX_GLOBAL_MASTER), ProviderRequest.master());
        assertFalse(policy(grant(UPSTOX_GLOBAL_MASTER, Set.of(MASTER), WIRE)).dispatch(plan, NOW));
        var grant = grant(UPSTOX_GLOBAL_MASTER, Set.of(MASTER), Set.of(DISPATCH, NORMALIZE, FINGERPRINT));
        var policy = new ProviderQualification(grant, () -> Optional.of(grant), () -> fail("No master token"));
        assertTrue(policy.dispatch(plan, NOW));
        assertThrows(IllegalArgumentException.class, () -> new Scope(ACCOUNT, dataset(UPSTOX_GLOBAL_MASTER),
                UPSTOX_GLOBAL_MASTER, Set.of(KEY), Optional.of("ref"), "edition"));
    }

    @Test
    void storageCannotOutliveEitherGrantOrRetentionAndNeverImpliesTrainingOrBackup() {
        var policy = policy(grant(UPSTOX_GLOBAL_QUOTE, CORE, EnumSet.allOf(Use.class)));
        assertFalse(policy.storageAllowed(NOW, Duration.ofNanos(-1)));
        assertFalse(policy.storageAllowed(NOW, Duration.ZERO));
        assertTrue(policy.storageAllowed(NOW, Duration.ofSeconds(30)));
        assertFalse(policy.storageAllowed(NOW, Duration.ofSeconds(30).plusNanos(1)));
        assertTrue(policy.storageAllowed(VALIDITY.until().minusSeconds(1), Duration.ofSeconds(1)));
        assertFalse(policy.storageAllowed(VALIDITY.until().minusSeconds(1), Duration.ofSeconds(1).plusNanos(1)));
        assertFalse(policy(grant(UPSTOX_GLOBAL_QUOTE, CORE, Set.of(STORE))).storageAllowed(NOW, Duration.ofSeconds(1)));
        assertFalse(policy.permits(TRAIN, NOW));
        assertFalse(policy.permits(BACKUP, NOW));
    }

    @Test
    void retryAfterOnQuotesAlsoDefersIndependentHistoryUntilExactBoundary() {
        var clock = new MutableClock();
        var quotes = dataset(UPSTOX_GLOBAL_QUOTE);
        var history = dataset(UPSTOX_GLOBAL_HISTORY);
        var budget = new Budget(10, Duration.ofMinutes(1));
        var settings = new Settings(null, Map.of(Family.UPSTOX, provider(3)), Map.of(
                UPSTOX_GLOBAL_QUOTE, route(UPSTOX_GLOBAL_QUOTE, quotes, true, 1, budget),
                UPSTOX_GLOBAL_HISTORY, route(UPSTOX_GLOBAL_HISTORY, history, true, 1, budget)));
        var calls = new AtomicInteger();
        var date = LocalDate.of(2025, 1, 2);
        var backfill = plan(history, ProviderRequest.history(KEY, ProviderRequest.Unit.DAYS, date, date));
        try (var runtime = ProviderAcquisition.fixtures(settings, catalog(quotes, history),
                rights(clock, quotes, Set.of("wire-non-display"), history), clock, (request, timeout, limit) -> {
                    calls.incrementAndGet();
                    return request.product() == UPSTOX_GLOBAL_QUOTE ? response(429, "application/json", "", "20")
                            : json("{\"status\":\"success\",\"data\":{\"candles\":[]}}");
                })) {
            assertEquals(THROTTLED, runtime.fetch(REQUEST).diagnostics().state());
            clock.move(Duration.ofSeconds(20).minusNanos(1));
            var held = runtime.fetch(backfill).diagnostics();
            assertEquals(THROTTLED, held.state());
            assertEquals(Optional.of(NOW.plusSeconds(20)), held.retryNotBefore());
            assertEquals(0, held.attempts());
            assertEquals(1, calls.get());
            clock.move(Duration.ofNanos(1));
            assertEquals(EMPTY_UNCONFIRMED, runtime.fetch(backfill).diagnostics().state());
            assertEquals(2, calls.get());
        }
    }

    @Test
    void qualifiedQuoteGroupMustFitOneRequestAndOneResponseBeforeAnyDispatch() {
        var clock = new MutableClock();
        var m = UPSTOX_GLOBAL_MASTER;
        var q = UPSTOX_GLOBAL_QUOTE;
        var master = dataset(m);
        var quotes = dataset(q);
        for (var size : List.of(2, 32, 33)) {
            var keys = java.util.stream.IntStream.range(0, size).mapToObj(i -> "GLOBAL_INDEX|Example " + i)
                    .collect(java.util.stream.Collectors.toSet());
            var permissions = new java.util.EnumMap<Product, ProviderQualification>(Product.class);
            var routes = new java.util.EnumMap<Product, ProviderAcquisition.RoutePolicy>(Product.class);
            for (var product : List.of(m, q)) {
                var data = product == m ? master : quotes;
                var scope = new Scope(ACCOUNT, data, product, keys,
                        product == q ? Optional.of("ref") : Optional.empty(), "edition");
                permissions.put(product, policy(new Grant(scope, VALIDITY, NOW, CORE, WIRE, Duration.ZERO, false)));
                routes.put(product, new ProviderAcquisition.RoutePolicy(data.id().name(), product.schema(), keys,
                        List.of(new Budget(10, Duration.ofMinutes(1))), Duration.ofSeconds(1), Duration.ofSeconds(120),
                        4096, product == q && size == 2 ? 1 : 64, 1, Duration.ofSeconds(1), Duration.ofSeconds(2), true));
            }
            var settings = new Settings(null, Map.of(Family.UPSTOX, provider(3)), routes);
            java.util.function.Supplier<ProviderAcquisition> build = () -> ProviderAcquisition.qualifiedFixtures(settings,
                    catalog(quotes, master), rights(clock, quotes, Set.of("wire-non-display"), master), clock,
                    (request, timeout, limit) -> fail("Configuration must not dispatch"), permissions);
            if (size == 32) {
                assertDoesNotThrow(() -> build.get().close());
            } else {
                assertThrows(IllegalArgumentException.class, build::get);
            }
        }
    }

    private static Grant grant(Product product, Set<Field> fields, Set<Use> uses) {
        var scope = new Scope(ACCOUNT, dataset(product), product, Set.of(KEY),
                product.requiresToken() ? Optional.of("ref") : Optional.empty(), "edition");
        return new Grant(scope, VALIDITY, NOW, fields, uses, Duration.ofSeconds(30), false);
    }

    private static ProviderQualification policy(Grant grant) {
        return new ProviderQualification(grant, () -> Optional.of(grant), () -> Optional.of(CREDENTIAL));
    }
}

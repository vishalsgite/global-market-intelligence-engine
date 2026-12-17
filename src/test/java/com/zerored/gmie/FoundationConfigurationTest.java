package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.source.SourceCatalog.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.AcquisitionCoordinator;
import com.zerored.gmie.acquisition.InMemorySource;
import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.acquisition.SourceAdapter;
import com.zerored.gmie.config.FoundationSettings;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindException;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

class FoundationConfigurationTest {
    @Test void defensiveCopiesProtectExistingConfigurationInputsAndAccessors() {
        var enabled = new HashSet<GmieProperties.Provider>();
        var horizons = new ArrayList<>(List.of(1, 3, 5));
        var windows = new HashSet<>(Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY));
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, enabled, horizons, windows,
                new GmieProperties.Infrastructure(GmieProperties.Mode.FOUNDATION, null, null),
                new FoundationSettings(false, List.of(), Map.of()));
        enabled.add(GmieProperties.Provider.FRED);
        horizons.add(60);
        windows.clear();
        assertTrue(settings.enabledProviders().isEmpty());
        assertEquals(List.of(1, 3, 5), settings.forecastMinutes());
        assertEquals(Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), settings.researchWindows());
        assertThrows(UnsupportedOperationException.class, () -> settings.enabledProviders().add(GmieProperties.Provider.UPSTOX));
        assertThrows(UnsupportedOperationException.class, () -> settings.forecastMinutes().add(60));
        assertThrows(UnsupportedOperationException.class, () -> settings.researchWindows().clear());
        var mutableRoles = new java.util.EnumMap<Observation.Role, FoundationSettings.ConfiguredRolePolicy>(Observation.Role.class);
        mutableRoles.put(Observation.Role.MACRO_BACKGROUND, new FoundationSettings.ConfiguredRolePolicy(Duration.ZERO, null));
        var foundation = new FoundationSettings(false, List.of(), mutableRoles);
        mutableRoles.clear();
        assertTrue(foundation.roles().containsKey(Observation.Role.MACRO_BACKGROUND));
        assertThrows(UnsupportedOperationException.class, () -> foundation.roles().clear());
    }

    @Test void validatedCatalogBindsOneDatasetWhileAllEightProvidersRemainDisabled() {
        try (var context = configure(datasetArgs())) {
            var settings = context.getBean(GmieProperties.class);
            var catalog = context.getBean(SourceCatalog.class);
            var id = new DatasetId(new ProviderId(Family.UPSTOX, "UPSTOX"), "fixture-reference");
            assertEquals(8, catalog.providers().size());
            assertTrue(catalog.providers().get(id.provider()).configured());
            assertEquals(Qualification.CONDITIONAL, catalog.providers().get(id.provider()).qualification());
            assertTrue(catalog.providers().values().stream().noneMatch(ProviderDefinition::enabled));
            assertEquals(Resolution.PROVIDER_DISABLED, catalog.resolve(id, Capability.SNAPSHOT, true).resolution());
            assertThrows(UnsupportedOperationException.class, () -> settings.foundation().datasets().clear());
            assertThrows(UnsupportedOperationException.class, () -> settings.foundation().datasets().getFirst().capabilities().clear());
            assertThrows(UnsupportedOperationException.class, () -> settings.foundation().datasets().getFirst().purposes().clear());
            assertThrows(UnsupportedOperationException.class, () -> catalog.providers().clear());
        }
    }

    @Test void duplicateProviderAndDatasetUnsupportedCapabilityAndInvalidIdsAreRejected() {
        var provider = new ProviderDefinition(PROVIDER, Qualification.QUALIFIED, true, true);
        assertThrows(IllegalArgumentException.class, () -> new SourceCatalog(List.of(provider, provider), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SourceCatalog(List.of(provider),
                List.of(dataset(DATASET), dataset(DATASET))));
        assertThrows(IllegalArgumentException.class, () -> new ProviderId(Family.SYNTHETIC, "bad provider"));
        var catalog = catalog(DATASET);
        assertEquals(Resolution.UNSUPPORTED_CAPABILITY, catalog.resolve(DATASET, Capability.STREAM, true).resolution());
        assertEquals(Resolution.DATASET_UNSUPPORTED, catalog.resolve(
                new DatasetId(PROVIDER, "unregistered"), Capability.SNAPSHOT, true).resolution());
        assertEquals(Resolution.IMPLEMENTATION_UNAVAILABLE, catalog.resolve(DATASET, Capability.SNAPSHOT, false).resolution());
    }

    @Test void invalidDatasetScopeTimingAndQualificationFailBinding() {
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("id", "../bad")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("provider", "INVALID")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("qualification", "UNKNOWN")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("qualification", "QUALIFIED")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("entitlement-reference", "")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(replaceDataset("capabilities", "STREAM")));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--gmie.foundation.roles.MACRO_BACKGROUND.maximum-clock-width=-1s"));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--gmie.foundation.roles.CURRENT_MARKET.maximum-clock-width=0s"));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--gmie.foundation.roles.CURRENT_MARKET.maximum-clock-width=0s",
                "--gmie.foundation.roles.CURRENT_MARKET.maximum-observation-age=0s"));
        var duplicates = java.util.stream.Stream.concat(java.util.Arrays.stream(datasetArgs()),
                java.util.Arrays.stream(datasetArgs()).map(value -> value.replace("[0]", "[1]"))).toArray(String[]::new);
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(duplicates));
    }

    @Test void syntheticModeAndBlockedOrConditionalProviderEnvironmentOverridesFailClosed() {
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.foundation.synthetic-processing-enabled=true"));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=broker.invalid:9093",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://db.invalid/gmie",
                "--gmie.foundation.synthetic-processing-enabled=true"));
        for (String provider : List.of("UPSTOX", "FRED", "NSE")) {
            var env = new StandardEnvironment();
            env.getPropertySources().addFirst(new SystemEnvironmentPropertySource("fixture-environment",
                    Map.of("GMIE_ENABLED_PROVIDERS", provider)));
            var app = application();
            app.setEnvironment(env);
            assertThrows(ConfigurationPropertiesBindException.class, app::run);
        }
    }

    @Test void stagedHttpRouteBindsButAConfigurationOverrideCannotEnableIt() {
        var route = "--gmie.acquisition.routes.UPSTOX_GLOBAL_QUOTE.";
        var provider = "--gmie.acquisition.providers.UPSTOX.";
        var setup = List.of(provider + "budgets[0].requests=2", provider + "budgets[0].window=1s",
                provider + "concurrency=1", provider + "failure-threshold=2", provider + "cooldown=30s",
                route + "dataset=fixture-reference", route + "schema=upstox-full-quote-v3",
                route + "instruments[0]=GLOBAL_INDEX|Invented 50", route + "budgets[0].requests=1",
                route + "budgets[0].window=1s", route + "response-timeout=500ms", route + "poll-interval=5s",
                route + "max-response-bytes=4096", route + "max-items=16", route + "max-attempts=2",
                route + "retry-base=50ms", route + "max-retry-delay=200ms");
        try (var context = configure(setup.toArray(String[]::new))) {
            var settings = context.getBean(GmieProperties.class);
            assertFalse(settings.acquisition().routes().get(ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE).enabled());
            var runtime = context.getBean(ProviderAcquisition.class);
            var id = new DatasetId(new ProviderId(Family.UPSTOX, "UPSTOX"), "fixture-reference");
            assertEquals(Resolution.PROVIDER_DISABLED, runtime.sourceStatus(id, Capability.SNAPSHOT));
        }
        var enabled = java.util.stream.Stream.concat(setup.stream(), java.util.stream.Stream.of(route + "enabled=true"))
                .toArray(String[]::new);
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(enabled));
    }

    @Test void coverageAndUnsupportedReasonRemainDistinctAndMetricsHaveBoundedTags() {
        var metrics = new SimpleMeterRegistry();
        var data = catalog(DATASET);
        var rights = privileges(DATASET, Category.MARKET);
        var adapter = source(DATASET, SourceAdapter.Health.AVAILABLE);
        var coordinator = new AcquisitionCoordinator(data, rights, policies(), List.of(adapter), metrics);
        var base = plan(DATASET, Category.MARKET, 5);
        var stream = new SourceAdapter.Query(DATASET, Capability.STREAM, Category.MARKET, 2);
        var result = coordinator.acquire(new AcquisitionCoordinator.Plan(stream, base.scope(), base.use(), base.cut()), List.of());
        assertEquals(Observation.Coverage.DATASET_UNSUPPORTED, result.coverage());
        assertEquals(Resolution.UNSUPPORTED_CAPABILITY, result.resolution());
        assertEquals(1.0, metrics.get("gmie.synthetic.acquisition").tag("result", "UNSUPPORTED_CAPABILITY").counter().count());

        var empty = new InMemorySource(DATASET, CAPABILITIES, SourceAdapter.Health.AVAILABLE, List.of(),
                Observation.Coverage.NO_OBSERVATION_RECEIVED);
        var noObservation = new AcquisitionCoordinator(data, rights, policies(), List.of(empty), metrics)
                .acquire(base, List.of());
        assertEquals(Observation.Coverage.NO_OBSERVATION_RECEIVED, noObservation.coverage());
        assertTrue(noObservation.items().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new Entitlement.MaximumRetention(Duration.ofSeconds(-1)));
    }

    private static String[] datasetArgs() {
        return new String[]{
                "--gmie.foundation.datasets[0].provider=UPSTOX", "--gmie.foundation.datasets[0].id=fixture-reference",
                "--gmie.foundation.datasets[0].route=REST", "--gmie.foundation.datasets[0].capabilities=SNAPSHOT",
                "--gmie.foundation.datasets[0].categories=MARKET", "--gmie.foundation.datasets[0].qualification=CONDITIONAL",
                "--gmie.foundation.datasets[0].definition-version=fixture-v1",
                "--gmie.foundation.datasets[0].entitlement-reference=fixture-policy",
                "--gmie.foundation.datasets[0].purposes=RESEARCH", "--gmie.foundation.datasets[0].destinations=INTERNAL"};
    }

    private static String[] replaceDataset(String key, String value) {
        var args = datasetArgs();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--gmie.foundation.datasets[0]." + key + "=")) {
                args[i] = "--gmie.foundation.datasets[0]." + key + "=" + value;
            }
        }
        return args;
    }

    private static SpringApplication application() {
        var app = new SpringApplication(GmieApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        return app;
    }

    private static ConfigurableApplicationContext configure(String... args) {
        return application().run(args);
    }

}

package com.zerored.gmie.prelive;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.GmieApplication;
import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Family;
import com.zerored.gmie.source.SourceCatalog.ProviderId;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import tools.jackson.databind.json.JsonMapper;

class PreLiveConfigurationTest {
    private static final String KEY = "GLOBAL_INDEX|Invented Dry Quote";
    private static final String DATASET = "verification-quote-candidate";
    private static final String ROUTE = "--gmie.acquisition.routes.UPSTOX_GLOBAL_QUOTE.";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void validatesTheDisabledQuoteDraftWhileLivenessAndReadinessRemainIndependent() throws Exception {
        try (var app = new SpringApplication(GmieApplication.class).run(configured());
                var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            assertEquals(200, read(client, port, "/actuator/health/liveness").statusCode());
            assertEquals(503, read(client, port, "/actuator/health/readiness").statusCode());
            assertEquals(404, read(client, port, "/v1/verification/status").statusCode());
            var response = read(client, port, "/actuator/gmieprelive");
            assertEquals(200, response.statusCode());
            var status = JSON.readTree(response.body());
            assertEquals("VALIDATED_DRAFT", status.path("routeConfiguration").stringValue());
            assertEquals("DISABLED", status.path("acquisition").stringValue());
            assertEquals("https://api.upstox.com/v3/market-quote/quotes", status.path("endpoint").stringValue());
            assertTrue(response.body().contains("ROUTE_RIGHTS_UNVERIFIED"));
            assertTrue(response.body().contains("OWNER_AUTHORIZATION_REQUIRED"));
            assertFalse(response.body().contains("Invented Dry Quote"));
            assertFalse(response.body().contains(DATASET));

            var acquisition = app.getBean(ProviderAcquisition.class);
            var id = new DatasetId(new ProviderId(Family.UPSTOX, "UPSTOX"), DATASET);
            var disabled = acquisition.fetch(new ProviderAcquisition.Plan(id, ProviderRequest.quotes(List.of(KEY)), Entitlement.Environment.LIVE),
                    () -> fail("A disabled route must not resolve credentials"));
            assertEquals(ProviderAcquisition.State.DISABLED, disabled.diagnostics().state());
            assertEquals(0, disabled.diagnostics().attempts());
            assertTrue(disabled.items().isEmpty());
        }
    }

    @Test
    void rejectsNonLoopbackFixtureStorageAndMixedProfilesBeforeConnecting() {
        for (var option : List.of("--server.address=0.0.0.0", "--gmie-fixture.enabled=true",
                "--spring.profiles.include=verification")) {
            var app = new SpringApplication(GmieApplication.class);
            app.setWebApplicationType(WebApplicationType.NONE);
            assertThrows(IllegalStateException.class, () -> app.run("--spring.profiles.active=prelive", option));
        }
    }

    @Test
    void anUnconfiguredDraftIsVisibleAndAnIncompatibleDatasetCannotValidate() {
        var app = new SpringApplication(GmieApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (var context = app.run("--spring.profiles.active=prelive")) {
            var status = context.getBean(PreLiveConfiguration.PreLiveStatus.class);
            assertEquals("UNCONFIGURED", status.routeConfiguration());
            assertEquals("DISABLED", status.acquisition());
            assertTrue(status.endpoint().isEmpty());
        }
        var incompatible = configured();
        for (int i = 0; i < incompatible.length; i++) {
            if (incompatible[i].startsWith("--gmie.foundation.datasets[0].definition-version=")) {
                incompatible[i] = "--gmie.foundation.datasets[0].definition-version=unknown-v4";
            }
        }
        assertThrows(org.springframework.beans.factory.BeanCreationException.class, () -> app.run(incompatible));
    }

    private static HttpResponse<String> read(HttpClient client, int port, String path) throws Exception {
        var uri = URI.create("http://127.0.0.1:" + port + path);
        return client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String[] configured() {
        var provider = "--gmie.acquisition.providers.UPSTOX.";
        var source = "--gmie.foundation.datasets[0].";
        var options = new ArrayList<>(List.of("--spring.profiles.active=prelive", "--server.port=0",
                source + "provider=UPSTOX", source + "id=" + DATASET, source + "route=REST",
                source + "capabilities=SNAPSHOT", source + "categories=MARKET", source + "qualification=CONDITIONAL",
                source + "definition-version=upstox-full-quote-v3", source + "entitlement-reference=invented-approval",
                source + "purposes=OPERATIONS", source + "destinations=INTERNAL",
                provider + "budgets[0].requests=2", provider + "budgets[0].window=1s",
                provider + "concurrency=1", provider + "failure-threshold=2", provider + "cooldown=30s",
                ROUTE + "dataset=" + DATASET, ROUTE + "schema=upstox-full-quote-v3", ROUTE + "instruments[0]=" + KEY,
                ROUTE + "budgets[0].requests=1", ROUTE + "budgets[0].window=1s", ROUTE + "response-timeout=500ms",
                ROUTE + "max-response-bytes=4096", ROUTE + "max-items=1", ROUTE + "max-attempts=1",
                ROUTE + "retry-base=50ms", ROUTE + "max-retry-delay=200ms"));
        return options.toArray(String[]::new);
    }
}

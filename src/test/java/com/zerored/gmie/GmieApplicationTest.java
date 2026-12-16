package com.zerored.gmie;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.config.GmieProperties.Mode;
import com.zerored.gmie.config.GmieProperties.Underlying;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesBindException;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

class GmieApplicationTest {

    @Test
    void startsWithoutProviderCredentialsAndExposesOnlyFoundationEndpoints() throws Exception {
        try (var context = SpringApplication.run(GmieApplication.class,
                "--server.port=0", "--server.address=127.0.0.1",
                "--spring.profiles.active=local",
                "--gmie.infrastructure.kafka-bootstrap-servers=127.0.0.1:19084",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://127.0.0.1:15484/gmie")) {
            var properties = context.getBean(GmieProperties.class);
            assertEquals(Underlying.NIFTY, properties.underlying());
            assertEquals(Mode.STANDALONE, properties.infrastructure().mode());
            assertTrue(properties.enabledProviders().isEmpty());
            assertEquals(List.of(1, 3, 5, 10, 15, 25), properties.forecastMinutes());

            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            try (var client = HttpClient.newHttpClient()) {
                var health = get(client, port, "/actuator/health");
                assertEquals(200, health.statusCode());
                assertTrue(health.body().contains("\"status\":\"UP\""));
                assertEquals(200, get(client, port, "/actuator/health/readiness").statusCode());
                assertTrue(get(client, port, "/actuator/metrics").body().contains("jvm.memory.used"));
                var metrics = get(client, port, "/actuator/prometheus");
                assertEquals(200, metrics.statusCode());
                assertTrue(metrics.body().contains("jvm_memory_used_bytes"));
                assertEquals(404, get(client, port, "/actuator/env").statusCode());
            }
        }
    }

    @Test
    void integrationProfileBindsExplicitSharedEndpoints() {
        try (var context = configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=broker.invalid:9093,[::1]:9094",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://db.invalid/gmie",
                "--gmie.forecast-minutes=1,10,25")) {
            var properties = context.getBean(GmieProperties.class);
            assertEquals(Mode.SHARED, properties.infrastructure().mode());
            assertEquals("broker.invalid:9093,[::1]:9094", properties.infrastructure().kafkaBootstrapServers());
            assertEquals("jdbc:postgresql://db.invalid/gmie", properties.infrastructure().postgresJdbcUrl());
            assertEquals(List.of(1, 10, 25), properties.forecastMinutes());
        }
    }

    @Test
    void integrationRejectsMissingSharedEndpoints() {
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=",
                "--gmie.infrastructure.postgres-jdbc-url="));
    }

    @Test
    void rejectsAnotherUnderlying() {
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.underlying=BANKNIFTY"));
    }

    @Test
    void rejectsProviderActivation() {
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.enabled-providers=UPSTOX"));
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.enabled-providers=UNAPPROVED"));
    }

    @Test
    void rejectsUnsupportedOrDuplicateForecastHorizons() {
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.forecast-minutes=1,1,25"));
        assertThrows(ConfigurationPropertiesBindException.class,
                () -> configure("--gmie.forecast-minutes=1,60"));
    }

    @Test
    void rejectsBothInfrastructureProfilesInEitherOrder() {
        for (String profiles : List.of("local,integration", "integration,local")) {
            var failure = assertThrows(IllegalStateException.class,
                    () -> configure("--spring.profiles.active=" + profiles));
            assertTrue(failure.getMessage().contains("mutually exclusive"));
        }
    }

    @Test
    void rejectsModeOverridesThatMismatchTheProfile() {
        var failure = assertThrows(IllegalStateException.class, () -> configure(
                "--spring.profiles.active=integration", "--gmie.infrastructure.mode=FOUNDATION"));
        assertTrue(failure.getMessage().contains("must match the selected profile"));
    }

    @Test
    void rejectsMalformedSharedEndpoints() {
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=broker.invalid:65536",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://db.invalid/gmie"));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=broker.invalid:9093",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://?"));
        assertThrows(ConfigurationPropertiesBindException.class, () -> configure(
                "--spring.profiles.active=integration",
                "--gmie.infrastructure.kafka-bootstrap-servers=broker.invalid:9093",
                "--gmie.infrastructure.postgres-jdbc-url=jdbc:postgresql://db.invalid/gmie?user=placeholder"));
    }

    private static ConfigurableApplicationContext configure(String... arguments) {
        var app = new SpringApplication(GmieApplication.class);
        app.setWebApplicationType(org.springframework.boot.WebApplicationType.NONE);
        return app.run(arguments);
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}

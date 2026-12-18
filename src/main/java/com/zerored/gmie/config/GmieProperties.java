package com.zerored.gmie.config;

import com.zerored.gmie.acquisition.ProviderAcquisition;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "gmie", ignoreUnknownFields = false)
public record GmieProperties(
        @NotNull Underlying underlying,
        @NotNull @Size(max = 0, message = "real providers must remain disabled before authorized live qualification")
        Set<Provider> enabledProviders,
        @NotEmpty List<Integer> forecastMinutes,
        @NotEmpty Set<ResearchWindow> researchWindows,
        @NotNull @Valid Infrastructure infrastructure,
        @NotNull @Valid @DefaultValue FoundationSettings foundation,
        @NotNull @Valid @DefaultValue ProviderAcquisition.Settings acquisition) {

    public GmieProperties(Underlying underlying, Set<Provider> enabledProviders, List<Integer> forecastMinutes,
            Set<ResearchWindow> researchWindows, Infrastructure infrastructure, FoundationSettings foundation) {
        this(underlying, enabledProviders, forecastMinutes, researchWindows, infrastructure, foundation,
                new ProviderAcquisition.Settings(null, null, null));
    }

    private static final List<Integer> SUPPORTED_FORECAST_MINUTES = List.of(1, 3, 5, 10, 15, 25);

    @ConstructorBinding
    public GmieProperties {
        enabledProviders = enabledProviders == null ? null : Set.copyOf(enabledProviders);
        forecastMinutes = forecastMinutes == null ? null : List.copyOf(forecastMinutes);
        researchWindows = researchWindows == null ? null : Set.copyOf(researchWindows);
    }

    @AssertTrue(message = "forecast minutes must be a strictly increasing subset of 1, 3, 5, 10, 15, 25")
    public boolean isForecastConfigurationValid() {
        return forecastMinutes == null || SUPPORTED_FORECAST_MINUTES.stream()
                .filter(forecastMinutes::contains)
                .toList()
                .equals(forecastMinutes);
    }

    @AssertTrue(message = "Provider route setup cannot enable network access in the current phase")
    public boolean isAcquisitionSafelyDisabled() {
        return acquisition == null || acquisition.routes().values().stream().noneMatch(ProviderAcquisition.RoutePolicy::enabled);
    }

    public enum Underlying { NIFTY }

    public enum Provider { UPSTOX, FRED, RBI, SEBI, NSE, NSDL, PIB, MOSPI }

    public enum ResearchWindow { LONGER_INTRADAY, REMAINING_SESSION, NEXT_SESSION_OPEN, ONE_TRADING_DAY }

    public enum Mode { FOUNDATION, STANDALONE, SHARED }

    public record Infrastructure(
            @NotNull Mode mode,
            String kafkaBootstrapServers,
            String postgresJdbcUrl) {

        private static final String POSTGRES_PREFIX = "jdbc:postgresql://";

        @AssertTrue(message = "standalone and shared modes require Kafka host:port entries and a PostgreSQL JDBC URL with a database and no credentials or parameters")
        public boolean isConnectionConfigurationValid() {
            return mode == Mode.FOUNDATION || mode == null
                    || (validEndpoints(kafkaBootstrapServers, true) && validPostgresUrl(postgresJdbcUrl));
        }

        private static boolean validPostgresUrl(String url) {
            if (url == null || !url.startsWith(POSTGRES_PREFIX)) {
                return false;
            }
            String target = url.substring(POSTGRES_PREFIX.length());
            int databaseSeparator = target.indexOf('/');
            return databaseSeparator > 0
                    && validEndpoints(target.substring(0, databaseSeparator), false)
                    && target.substring(databaseSeparator + 1).matches("[A-Za-z0-9_.-]+");
        }

        private static boolean validEndpoints(String endpoints, boolean portRequired) {
            return endpoints != null && Arrays.stream(endpoints.split(",", -1))
                    .allMatch(endpoint -> validEndpoint(endpoint.trim(), portRequired));
        }

        private static boolean validEndpoint(String endpoint, boolean portRequired) {
            try {
                URI address = new URI("gmie://" + endpoint);
                int port = address.getPort();
                if (address.getHost() == null || address.getRawUserInfo() != null
                        || !address.getRawPath().isEmpty() || address.getRawQuery() != null
                        || address.getRawFragment() != null || endpoint.endsWith(":")) {
                    return false;
                }
                return port == -1 ? !portRequired : port >= 1 && port <= 65535;
            } catch (URISyntaxException invalidEndpoint) {
                return false;
            }
        }
    }
}

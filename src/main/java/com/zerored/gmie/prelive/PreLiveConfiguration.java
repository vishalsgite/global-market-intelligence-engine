package com.zerored.gmie.prelive;

import com.zerored.gmie.acquisition.ProviderRequest;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Purpose;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.ProviderId;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Validates the initial quote route draft without opening any acquisition or storage boundary. */
@Configuration(proxyBeanMethods = false)
@Profile("prelive")
class PreLiveConfiguration {
    private static final ProviderRequest.Product QUOTE = ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE;

    @Bean
    PreLiveStatus preLiveStatus(GmieProperties settings, SourceCatalog catalog) {
        var configured = settings.acquisition().routes().get(QUOTE);
        if (configured == null) return PreLiveStatus.unconfigured();

        var provider = new ProviderId(QUOTE.provider(), QUOTE.provider().name());
        var id = new DatasetId(provider, configured.dataset());
        var source = catalog.resolve(id, Capability.SNAPSHOT, false);
        var dataset = source.dataset().orElseThrow(PreLiveConfiguration::invalidQuoteScope);
        var scope = settings.foundation().datasets().stream()
                .filter(item -> item.provider() == provider.family() && item.id().equals(id.name()))
                .findFirst().orElseThrow(PreLiveConfiguration::invalidQuoteScope);
        if (configured.enabled() || source.resolution() != SourceCatalog.Resolution.PROVIDER_DISABLED
                || dataset.qualification() != Qualification.CONDITIONAL || dataset.route() != QUOTE.route()
                || !dataset.definitionVersion().equals(configured.schema()) || !dataset.capabilities().contains(Capability.SNAPSHOT)
                || !dataset.categories().contains(Category.MARKET) || !scope.purposes().contains(Purpose.OPERATIONS)
                || !scope.destinations().contains(Destination.INTERNAL) || configured.instruments().size() != 1) {
            throw invalidQuoteScope();
        }

        // Use the same allowlisted request constructor as the adapter. Disclose no instrument key or query.
        var uri = ProviderRequest.quotes(List.copyOf(configured.instruments())).uri();
        return new PreLiveStatus("VALIDATED_DRAFT", Optional.of(uri.getScheme() + "://" + uri.getHost() + uri.getPath()),
                "DISABLED", gates());
    }

    @Bean
    HealthIndicator preLiveReadiness(PreLiveStatus status) {
        return () -> Health.outOfService().withDetail("routeConfiguration", status.routeConfiguration()).build();
    }

    @Bean
    PreLiveEndpoint preLiveEndpoint(PreLiveStatus status) {
        return new PreLiveEndpoint(status);
    }

    private static IllegalStateException invalidQuoteScope() {
        return new IllegalStateException("Invalid disabled Upstox global quote candidate");
    }

    private static List<String> gates() {
        return List.of("OWNER_AUTHORIZATION_REQUIRED", "ROUTE_RIGHTS_UNVERIFIED", "REAL_CREDENTIAL_BINDING_UNAVAILABLE",
                "ACCOUNT_OWNERSHIP_UNQUALIFIED", "OPERATIONAL_REPOSITORY_UNAVAILABLE", "ACTUAL_SOURCE_CONTRACT_UNVERIFIED");
    }

    record PreLiveStatus(String routeConfiguration, Optional<String> endpoint, String acquisition, List<String> blockers) {
        static PreLiveStatus unconfigured() {
            return new PreLiveStatus("UNCONFIGURED", Optional.empty(), "DISABLED", gates());
        }
    }

    @Endpoint(id = "gmieprelive")
    static class PreLiveEndpoint {
        private final PreLiveStatus status;

        PreLiveEndpoint(PreLiveStatus status) { this.status = status; }

        @ReadOperation
        public PreLiveStatus status() { return status; }
    }
}

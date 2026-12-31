package com.zerored.gmie;

import com.zerored.gmie.acquisition.ProviderAcquisition;
import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.policy.Entitlement;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import com.zerored.gmie.config.GmieProperties.Mode;
import com.zerored.gmie.source.SourceCatalog;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;

@SpringBootApplication
@EnableConfigurationProperties(GmieProperties.class)
public class GmieApplication {

    public static void main(String[] args) {
        SpringApplication.run(GmieApplication.class, args);
    }

    @Bean
    @Lazy
    SourceCatalog sourceCatalog(GmieProperties properties) {
        return properties.foundation().catalog();
    }

    @Bean
    @Lazy
    ProviderAcquisition providerAcquisition(GmieProperties properties, SourceCatalog catalog) {
        var clock = Clock.systemUTC();
        return ProviderAcquisition.dormant(properties.acquisition(), catalog, new Entitlement(clock, Set.of(), List.of()), clock);
    }

    @Bean
    static BeanFactoryPostProcessor deploymentProfileGuard(Environment environment) {
        return beanFactory -> {
            boolean local = environment.matchesProfiles("local");
            boolean integration = environment.matchesProfiles("integration");
            boolean verification = environment.matchesProfiles("verification");
            boolean preLive = environment.matchesProfiles("prelive");
            boolean operational = environment.matchesProfiles("operational");
            boolean maintenance = environment.matchesProfiles("operational-maintenance");
            long selected = java.util.stream.Stream.of(local, integration, verification, preLive, operational, maintenance)
                    .filter(Boolean::booleanValue).count();
            if (selected > 1) {
                throw new IllegalStateException("GMIE deployment profiles are mutually exclusive");
            }
            if ((verification || preLive) && !"127.0.0.1".equals(environment.getProperty("server.address"))) {
                throw new IllegalStateException("GMIE verification and pre-live require an isolated loopback listener");
            }
            if ((preLive || operational || maintenance) && environment.getProperty("gmie-fixture.enabled", Boolean.class, false)) {
                throw new IllegalStateException("GMIE production-shaped profiles cannot activate fixture storage");
            }
            if (operational && environment.getProperty("gmie-operational.output-enabled", Boolean.class, false)
                    && !environment.getProperty("server.ssl.enabled", Boolean.class, false)) {
                throw new IllegalStateException("GMIE operational output requires TLS");
            }
            if (!operational && environment.getProperty("gmie-operational.enabled", Boolean.class, false)) {
                throw new IllegalStateException("GMIE operational database requires the operational profile");
            }

            if (environment.getProperty("gmie-operational.mbdc-enabled", Boolean.class, false)
                    && (!operational || !environment.getProperty("gmie-operational.enabled", Boolean.class, false))) {
                throw new IllegalStateException("MBDC requires the operational profile and database");
            }

            boolean migrate = environment.getProperty("gmie-operational.migrate-enabled", Boolean.class, false);
            boolean purge = environment.getProperty("gmie-operational.purge-enabled", Boolean.class, false);
            if ((migrate || purge) && (!maintenance || migrate && purge)) {
                throw new IllegalStateException("GMIE operational maintenance requires an exclusive job and profile");
            }

            Mode expected = Mode.FOUNDATION;
            if (local) {
                expected = Mode.STANDALONE;
            } else if (integration) {
                expected = Mode.SHARED;
            }
            if (!expected.name().equalsIgnoreCase(environment.getProperty("gmie.infrastructure.mode"))) {
                throw new IllegalStateException("GMIE infrastructure mode must match the selected profile: " + expected);
            }
        };
    }
}

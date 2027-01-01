package com.zerored.gmie.operational;

import com.zerored.gmie.acquisition.MountedQuoteCredential;
import com.zerored.gmie.acquisition.MbdcReaderSettings;
import com.zerored.gmie.acquisition.MbdcReaderSupervisor;
import com.zerored.gmie.acquisition.OperationalQuoteWorker;
import com.zerored.gmie.storage.OperationalConnections;
import com.zerored.gmie.storage.OperationalRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile({"operational", "operational-maintenance"})
@org.springframework.boot.context.properties.EnableConfigurationProperties(OperationalConnections.class)
class OperationalRuntimeConfiguration {
    private static final String PREFIX = "gmie-operational.";

    @Bean
    @Profile("operational")
    @ConditionalOnProperty(prefix = "gmie-operational", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(OperationalRepository.class)
    HikariDataSource operationalPool(Environment settings, OperationalConnections limits) {
        return limits.open(operationalDatasource(settings, "runtime"));
    }

    @Bean
    @Profile("operational")
    @ConditionalOnProperty(prefix = "gmie-operational", name = "enabled", havingValue = "true")
    @ConditionalOnMissingBean(OperationalRepository.class)
    OperationalRepository operationalRepository(Environment settings, HikariDataSource pool) {
        if (settings.getProperty(PREFIX+"mbdc-enabled",Boolean.class,false)
                && !settings.getProperty(PREFIX+"quote-enabled",Boolean.class,false)
                && !settings.getProperty(PREFIX+"output-enabled",Boolean.class,false)) {
            return OperationalRepository.supervised(pool,installation(settings));
        }
        return OperationalRepository.open(pool, installation(settings),
                OperationalRepository.Environment.PRODUCTION);
    }

    @Bean
    @Profile("operational")
    @ConditionalOnProperty(prefix = "gmie-operational", name = {"enabled", "output-enabled", "intelligence-v2-enabled"}, havingValue = "true")
    ApprovedIntelligencePlans approvedIntelligencePlans(OperationalRepository repository, Environment settings) {
        return new ApprovedIntelligencePlans(repository, Clock.systemUTC(), required(settings, "approved-plans"));
    }

    private static PGSimpleDataSource operationalDatasource(Environment settings, String role) {
        var host = required(settings, "database-host");
        int port = settings.getRequiredProperty(PREFIX + "database-port", Integer.class);
        if (!host.matches("[a-zA-Z0-9](?:[a-zA-Z0-9.-]{0,250}[a-zA-Z0-9])?") || port < 1 || port > 65535) {
            throw new IllegalArgumentException("Invalid GMIE operational database destination");
        }
        var credentials = new MountedQuoteCredential(path(settings, "database-secret-directory"));
        var datasource = new PGSimpleDataSource();
        datasource.setServerNames(new String[]{host});
        datasource.setPortNumbers(new int[]{port});
        datasource.setDatabaseName("gmie_operational");
        datasource.setUser("gmie_ops_" + role);
        datasource.setPassword(credentials.resolve(role).orElseThrow(() -> new IllegalStateException("Operational database secret unavailable")));
        datasource.setSslMode("verify-full");
        datasource.setSslRootCert(path(settings, "database-root-certificate").toString());
        datasource.setConnectTimeout(3);
        datasource.setSocketTimeout(5);
        datasource.setApplicationName("gmie-operational");
        return datasource;
    }

    @Bean
    @Profile("operational-maintenance")
    @ConditionalOnProperty(prefix = "gmie-operational", name = "migrate-enabled", havingValue = "true")
    org.springframework.boot.ApplicationRunner operationalMigration(Environment settings) {
        return args -> OperationalRepository.migrate(operationalDatasource(settings, "migrator"), installation(settings),
                OperationalRepository.Environment.PRODUCTION);
    }

    @Bean
    @Profile("operational-maintenance")
    @ConditionalOnProperty(prefix = "gmie-operational", name = "purge-enabled", havingValue = "true")
    org.springframework.boot.ApplicationRunner operationalPurge(Environment settings) {
        return args -> {
            var route = settings.getProperty(PREFIX + "purge-route");
            var stream = settings.getProperty(PREFIX + "purge-stream");
            var subscription = settings.getProperty(PREFIX + "purge-subscription");
            if (java.util.stream.Stream.of(route,stream,subscription).filter(java.util.Objects::nonNull).count() != 1) {
                throw new IllegalArgumentException("Select exactly one operational purge scope");
            }
            var janitor = operationalDatasource(settings, "janitor");
            if (route != null) {
                OperationalRepository.purge(janitor, installation(settings), OperationalRepository.Environment.PRODUCTION, UUID.fromString(route), 256);
            } else if (subscription != null) {
                OperationalRepository.purgeSubscription(janitor,installation(settings),OperationalRepository.Environment.PRODUCTION,
                        UUID.fromString(subscription));
            } else {
                OperationalRepository.purgeNormalized(janitor, installation(settings), OperationalRepository.Environment.PRODUCTION, UUID.fromString(stream), 256);
            }
        };
    }

    private static UUID installation(Environment settings) {
        return UUID.fromString(required(settings, "installation"));
    }

    @Bean(initMethod = "start", destroyMethod = "close")
    @Profile("operational")
    @ConditionalOnProperty(prefix = "gmie-operational", name = {"enabled", "quote-enabled"}, havingValue = "true")
    OperationalQuoteWorker operationalQuoteWorker(OperationalRepository repository, Environment settings) {
        var list = settings.getProperty(PREFIX + "quote-routes");
        var legacy = settings.getProperty(PREFIX + "quote-route");
        if ((list == null) == (legacy == null)) throw new IllegalArgumentException("Select one quote route setting");
        var routes = Arrays.stream((list == null ? legacy : list).split(",", -1)).map(String::strip).map(UUID::fromString).toList();
        var account = Optional.ofNullable(settings.getProperty(PREFIX + "quote-account")).map(UUID::fromString);
        var worker = new OperationalQuoteWorker.Settings(routes, account, seconds(settings, "poll-seconds", 10),
                seconds(settings, "connect-seconds", 2), seconds(settings, "wire-seconds", 5), seconds(settings, "lease-seconds", 15),
                OperationalContextController.quotePolicy(settings.getProperty(PREFIX + "current-quote-age-seconds", Integer.class, 60)));
        return OperationalQuoteWorker.production(repository, worker, new MountedQuoteCredential(path(settings, "provider-secret-directory")),
                Clock.systemUTC());
    }

    @Configuration(proxyBeanMethods=false)
    @Profile("operational")
    @ConditionalOnProperty(prefix="gmie-operational",name={"enabled","mbdc-enabled"},havingValue="true")
    @org.springframework.boot.context.properties.EnableConfigurationProperties(MbdcReaderSettings.class)
    static class Readers {
        @Bean
        @ConditionalOnMissingBean(OperationalQuoteWorker.Credential.class)
        OperationalQuoteWorker.Credential mbdcCredential(Environment settings) {
            return new MountedQuoteCredential(path(settings,"mbdc-secret-directory"));
        }

        @Bean
        io.micrometer.core.instrument.binder.MeterBinder mbdcMetrics(MbdcReaderSupervisor readers) {
            return readers::bind;
        }

        @Bean
        MbdcReaderSupervisor mbdcReaderSupervisor(OperationalRepository repository, MbdcReaderSettings settings,
                                                   OperationalQuoteWorker.Credential credential) {
            return new MbdcReaderSupervisor(repository,settings,credential,Clock.systemUTC());
        }
    }

    @Bean
    @Profile("operational")
    HealthIndicator operationalReadiness(org.springframework.beans.factory.ObjectProvider<OperationalQuoteWorker> worker,
                                         org.springframework.beans.factory.ObjectProvider<OperationalRepository> storage,
                                         org.springframework.beans.factory.ObjectProvider<MbdcReaderSupervisor> readers,
                                         org.springframework.beans.factory.ObjectProvider<OperationalContextController> output) {
        return () -> {
            var active = worker.getIfAvailable();
            var repository = storage.getIfAvailable();
            try {
                if (repository == null || !repository.storageAvailable()) {
                    return Health.outOfService().withDetail("storage", "UNAVAILABLE").build();
                }
                boolean serving = output.getIfAvailable() != null;
                var coverage = active == null ? new OperationalQuoteWorker.Coverage(0,0) : active.coverage();
                var supervisor=readers.getIfAvailable();
                var snapshots=supervisor==null ? java.util.List.<MbdcReaderSupervisor.Snapshot>of() : supervisor.snapshots();
                long available=snapshots.stream().filter(MbdcReaderSupervisor.Snapshot::ready).count();
                boolean ready=(active!=null || serving || supervisor!=null) && (active==null || coverage.complete())
                        && available==snapshots.size();
                var health=ready ? Health.up() : Health.outOfService();
                return health.withDetail("mbdcAcquisition",supervisor==null ? "DISABLED"
                                : available==snapshots.size() ? "READY" : "UNAVAILABLE")
                        .withDetail("mbdcReaders",snapshots).withDetail("mbdcReady",available)
                        .withDetail("storage","AVAILABLE").withDetail("servingEnabled",serving)
                        .withDetail("quoteAcquisition",active == null ? "DISABLED" : active.state().name())
                        .withDetail("requiredRoutes",coverage.required()).withDetail("currentRoutes",coverage.current())
                        .withDetail("planCoverage","CHECK_PER_RESPONSE").withDetail("forecastEligible",false).build();
            } catch (OperationalRepository.Unavailable unavailable) {
                if (unavailable.quarantined()) return Health.outOfService().withDetail("storage","QUARANTINED")
                        .withDetail("recovery","REATTESTATION_REQUIRED").withDetail("forecastEligible",false).build();
                return Health.outOfService().withDetail("storage", "UNAVAILABLE").build();
            }
        };
    }

    private static Path path(Environment settings, String key) {
        var path = Path.of(required(settings, key));
        if (!path.isAbsolute() || !path.normalize().equals(path)) throw new IllegalArgumentException("Invalid operational mount path");
        return path;
    }

    private static String required(Environment settings, String key) {
        return settings.getRequiredProperty(PREFIX + key);
    }

    private static Duration seconds(Environment settings, String key, int defaultValue) {
        return Duration.ofSeconds(settings.getProperty(PREFIX + key, Integer.class, defaultValue));
    }
}

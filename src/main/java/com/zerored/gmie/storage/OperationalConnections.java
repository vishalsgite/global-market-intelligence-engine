package com.zerored.gmie.storage;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** One bounded runtime pool per installation. Maintenance roles never share its connections. */
@ConfigurationProperties(prefix = "gmie-operational.pool", ignoreUnknownFields = false)
public record OperationalConnections(@DefaultValue("4") int size, @DefaultValue("3s") Duration waitTimeout,
                                     @DefaultValue("10m") Duration lifetime) {
    public OperationalConnections {
        if (size < 1 || size > 16 || waitTimeout == null || waitTimeout.compareTo(Duration.ofMillis(500)) < 0
                || waitTimeout.compareTo(Duration.ofSeconds(5)) > 0 || lifetime == null
                || lifetime.compareTo(Duration.ofMinutes(1)) < 0 || lifetime.compareTo(Duration.ofMinutes(30)) > 0) {
            throw new IllegalArgumentException("Invalid operational connection limits");
        }
    }

    public HikariDataSource open(PGSimpleDataSource runtime) {
        if (!"gmie_ops_runtime".equals(runtime.getUser()) || !"gmie_operational".equals(runtime.getDatabaseName())) {
            throw new IllegalArgumentException("Operational pool requires the runtime role and database");
        }
        var config = new HikariConfig();
        config.setDataSource(runtime);
        config.setMaximumPoolSize(size);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(waitTimeout.toMillis());
        config.setValidationTimeout(Math.min(1000, waitTimeout.toMillis() / 2));
        config.setMaxLifetime(lifetime.toMillis());
        config.setKeepaliveTime(0);
        config.setIdleTimeout(Math.min(60000, lifetime.toMillis() / 2));
        // Reader-only startup tolerates a missing dependency. Repository verification still
        // runs on every checkout before any application query, including snapshot transactions.
        config.setInitializationFailTimeout(-1);
        return new HikariDataSource(config);
    }
}

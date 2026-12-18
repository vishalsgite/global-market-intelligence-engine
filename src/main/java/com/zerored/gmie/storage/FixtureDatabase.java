package com.zerored.gmie.storage;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Explicitly activated PostgreSQL connection and migration boundary for disposable GMIE fixtures. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "gmie-fixture", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(FixtureDatabase.Settings.class)
public class FixtureDatabase {
    static final String SCHEMA = "gmie_fixture";
    static final String MIGRATOR = "gmie_fixture_migrator";
    static final String RUNTIME = "gmie_fixture_runtime";
    private static final Duration MAX_RETENTION = Duration.ofDays(1);

    @ConfigurationProperties(prefix = "gmie-fixture", ignoreUnknownFields = false)
    public record Settings(boolean enabled, int port, UUID instance, String migrationPassword, String runtimePassword,
            int maxBatch, int statementTimeoutMillis, Duration retention, int maxAttempts) {
        public Settings {
            if (!enabled || port < 1024 || port > 65535 || instance == null
                    || migrationPassword == null || migrationPassword.length() < 24
                    || runtimePassword == null || runtimePassword.length() < 24
                    || migrationPassword.equals(runtimePassword) || maxBatch < 1 || maxBatch > 256
                    || statementTimeoutMillis < 100 || statementTimeoutMillis > 15000
                    || retention == null || retention.isNegative() || retention.isZero()
                    || retention.compareTo(MAX_RETENTION) > 0 || maxAttempts < 1 || maxAttempts > 10) {
                throw new IllegalArgumentException("Invalid isolated GMIE fixture settings");
            }
        }

        @Override
        public String toString() {
            return "GMIE fixture settings (credentials omitted)";
        }
    }

    public static final class StorageUnavailable extends RuntimeException {
        private final String sqlState;

        StorageUnavailable(String action, String sqlState) {
            super("GMIE fixture " + action + " failed" + (sqlState == null ? "" : " (SQLSTATE " + sqlState + ")"));
            this.sqlState = sqlState;
        }

        public String sqlState() {
            return sqlState;
        }
    }

    @Bean
    public Session gmieFixtureSession(Settings settings) {
        return activate(settings);
    }

    @Bean
    public FixtureJournal gmieFixtureJournal(Session session) {
        return new FixtureJournal(session, Clock.systemUTC());
    }

    public static Session activate(Settings settings) {
        Objects.requireNonNull(settings);
        var migration = source(settings, MIGRATOR, settings.migrationPassword());
        var runtime = source(settings, RUNTIME, settings.runtimePassword());
        verifyInstance(migration, settings.instance(), MIGRATOR);
        verifyInstance(runtime, settings.instance(), RUNTIME);
        try {
            var flyway = Flyway.configure().dataSource(migration).defaultSchema(SCHEMA).schemas(SCHEMA)
                    .createSchemas(false).cleanDisabled(true).validateMigrationNaming(true).ignoreMigrationPatterns(new String[0])
                    .target("2").locations("classpath:db/gmie-fixture").load();
            flyway.migrate();
            flyway.validate();
            var current = flyway.info().current();
            if (current == null || !current.getVersion().getVersion().equals("2")) {
                throw new StorageUnavailable("schema compatibility", null);
            }
        } catch (FlywayException failure) {
            throw new StorageUnavailable("migration", null);
        }
        return new Session(runtime, settings);
    }

    private static PGSimpleDataSource source(Settings settings, String user, String password) {
        var source = new PGSimpleDataSource();
        source.setServerNames(new String[]{"127.0.0.1"});
        source.setPortNumbers(new int[]{settings.port()});
        source.setDatabaseName(SCHEMA);
        source.setUser(user);
        source.setPassword(password);
        source.setSslMode("disable");
        source.setConnectTimeout(3);
        source.setSocketTimeout(20);
        source.setApplicationName("gmie-isolated-fixture");
        return source;
    }

    private static void verifyInstance(PGSimpleDataSource source, UUID marker, String role) {
        try (var connection = source.getConnection()) {
            verifyInstance(connection, marker, role);
        } catch (SQLException failure) {
            throw new StorageUnavailable("instance qualification", failure.getSQLState());
        }
    }

    private static void verifyInstance(Connection connection, UUID marker, String role) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT current_database(), current_user, current_setting('server_version_num')::integer,
                       instance, EXISTS (SELECT 1 FROM pg_namespace n JOIN pg_roles r ON n.nspowner=r.oid
                                         WHERE n.nspname='gmie_fixture' AND r.rolname='gmie_fixture_migrator')
                FROM public.gmie_fixture_guard
                """)) {
            statement.setQueryTimeout(3);
            try (var row = statement.executeQuery()) {
                if (!row.next() || !SCHEMA.equals(row.getString(1)) || !role.equals(row.getString(2))
                        || row.getInt(3) / 10000 != 16 || !marker.equals(row.getObject(4, UUID.class))
                        || !row.getBoolean(5) || row.next()) {
                    throw new StorageUnavailable("instance qualification", null);
                }
            }
        }
    }

    @FunctionalInterface
    interface Transaction<T> {
        T run(Connection connection) throws SQLException;
    }

    public static final class Session {
        private final PGSimpleDataSource source;
        private final Settings settings;

        private Session(PGSimpleDataSource source, Settings settings) {
            this.source = source;
            this.settings = settings;
        }

        Settings settings() { return settings; }

        /** One synthetic scheduler per qualified GMIE database. A disconnected owner never reacquires implicitly. */
        public Optional<AcquisitionOwner> tryAcquisitionOwner() {
            Connection connection = null;
            try {
                connection = source.getConnection();
                verifyInstance(connection, settings.instance(), RUNTIME);
                try (var statement = connection.prepareStatement("SELECT pg_try_advisory_lock(1196247365, 44)")) {
                    statement.setQueryTimeout(3);
                    try (var row = statement.executeQuery()) {
                        if (row.next() && row.getBoolean(1)) return Optional.of(new AcquisitionOwner(connection));
                    }
                }
                connection.close();
                return Optional.empty();
            } catch (SQLException | RuntimeException failure) {
                if (connection != null) {
                    try { connection.close(); } catch (SQLException ignored) { }
                }
                throw new StorageUnavailable("acquisition ownership", failure instanceof SQLException sql ? sql.getSQLState() : null);
            }
        }

        <T> T write(Transaction<T> operation) {
            return transact(true, operation);
        }

        <T> T read(Transaction<T> operation) {
            return transact(false, operation);
        }

        private <T> T transact(boolean write, Transaction<T> operation) {
            try (var connection = source.getConnection()) {
                connection.setSchema(SCHEMA);
                connection.setAutoCommit(false);
                if (!write) {
                    connection.setReadOnly(true);
                    connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                }
                try {
                    try (var statement = connection.prepareStatement("""
                            SELECT set_config('statement_timeout', ?, true), set_config('lock_timeout', ?, true)
                            """)) {
                        statement.setString(1, settings.statementTimeoutMillis() + "ms");
                        statement.setString(2, settings.statementTimeoutMillis() + "ms");
                        statement.execute();
                    }
                    verifyInstance(connection, settings.instance(), RUNTIME);
                    if (write) {
                        try (var statement = connection.createStatement()) {
                            try (var guard = statement.executeQuery("SELECT id FROM writer_guard WHERE id=1 FOR UPDATE")) {
                                if (!guard.next()) {
                                    throw new StorageUnavailable("writer qualification", null);
                                }
                            }
                        }
                    }
                    T result = operation.run(connection);
                    connection.commit();
                    return result;
                } catch (SQLException | RuntimeException failure) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollback) {
                        // A broken connection has no confirmed commit. Do not expose JDBC diagnostics.
                    }
                    throw failure;
                }
            } catch (SQLException failure) {
                throw new StorageUnavailable("transaction", failure.getSQLState());
            }
        }
    }

    public static final class AcquisitionOwner implements AutoCloseable {
        private final Connection connection;
        private boolean lost;

        private AcquisitionOwner(Connection connection) { this.connection = connection; }

        public synchronized boolean held() {
            if (lost) return false;
            try {
                if (connection.isValid(2)) return true;
            } catch (SQLException ignored) {
                // A failed liveness check cannot authorize another attempt.
            }
            close();
            return false;
        }

        @Override public synchronized void close() {
            if (lost) return;
            lost = true;
            try { connection.close(); } catch (SQLException ignored) { }
        }
    }

    static BigDecimal epochNanos(Instant instant) {
        return BigDecimal.valueOf(instant.getEpochSecond()).scaleByPowerOfTen(9).add(BigDecimal.valueOf(instant.getNano()));
    }
}

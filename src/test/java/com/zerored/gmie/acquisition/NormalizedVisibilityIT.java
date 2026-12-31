package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.admin;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Environment;
import com.zerored.gmie.verification.OperationalHistoryFixture;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.postgresql.ds.PGSimpleDataSource;

/** Explicit -Dtest only: the isolated verification PostgreSQL fixture is restarted. */
@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
final class NormalizedVisibilityIT {
    private static final String FIXTURE = "GMIE_OPS_IT_";

    @Test
    void normalizedKnowledgeIsStableAcrossWitnessAndDatabaseRestart() throws Exception {
        var container = System.getenv(FIXTURE + "CONTAINER");
        var label = System.getenv(FIXTURE + "LABEL");
        var marker = UUID.fromString(System.getenv(FIXTURE + "MARKER"));
        int port = port(container, label);
        assertEquals(Integer.parseInt(System.getenv(FIXTURE + "PORT")), port);
        var migrator = source("migrator", port);
        OperationalRepository.migrate(migrator, marker, Environment.VERIFICATION);
        var repository = OperationalRepository.open(source("runtime", port), marker, Environment.VERIFICATION);
        OperationalHistoryFixture.visibility(repository, sql -> admin(sql, FIXTURE), migrator, () -> {
            assertEquals(port, port(container, label));
            docker("restart", "--time", "12", container);
            var runtime = source("runtime", port(container, label));
            var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            do {
                try {
                    return OperationalRepository.open(runtime, marker, Environment.VERIFICATION);
                } catch (OperationalRepository.Unavailable starting) {
                    TimeUnit.MILLISECONDS.sleep(100);
                }
            } while (System.nanoTime() < deadline);
            throw new AssertionError("Verification PostgreSQL did not recover after restart");
        });
    }

    private static int port(String container, String label) throws Exception {
        assertTrue(container.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        assertEquals(container, docker("ps", "-q", "--no-trunc", "--filter", "id=" + container,
                "--filter", "label=gmie.fixture=" + label));
        var endpoint = docker("port", container, "5432/tcp");
        assertTrue(endpoint.matches("127[.]0[.]0[.]1:[0-9]+"));
        return Integer.parseInt(endpoint.substring(endpoint.indexOf(':') + 1));
    }

    private static PGSimpleDataSource source(String role, int port) {
        var data = db(role, FIXTURE);
        data.setPortNumbers(new int[]{port});
        return data;
    }
}
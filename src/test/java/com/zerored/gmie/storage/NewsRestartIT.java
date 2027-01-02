package com.zerored.gmie.storage;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.acquisition.NewsCycle;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** Standalone verifier run only. Never run alongside the verification application sharing its disposable database. */
class NewsRestartIT {
    @Test
    void databaseStopsWithAnUncommittedSecondBatchAndResumesWithoutSkippingIt() throws Exception {
        assertEquals("true", System.getProperty("gmie.fixture.it"));
        var container = System.getenv("GMIE_VERIFICATION_PG_CONTAINER");
        var label = System.getenv("GMIE_VERIFICATION_PG_LABEL");
        assertTrue(container.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        assertEquals(container, docker("ps", "-q", "--no-trunc", "--filter", "id=" + container,
                "--filter", "label=gmie.fixture=" + label));
        assertEquals("127.0.0.1:" + env("PORT"), docker("port", container, "5432/tcp"));

        FixturePostgresTest.migrateRealFixture();
        var domestic = new FixturePostgresTest.DomesticRun("real-restart",
                com.zerored.gmie.source.india.DomesticDocument.Channel.MOSPI,
                com.zerored.gmie.source.india.MospiCpiOfflineMapper.SCHEMA);
        var database = connect(Integer.parseInt(env("PORT")));
        var interrupted = domestic.interrupted(database);
        var run = new FixturePostgresTest.NewsRun("real-restart");
        var interrupt = new AtomicBoolean();
        var stopped = new AtomicBoolean();
        var journal = new FixtureJournal(database, run.clock(), boundary -> {
            if (boundary == FixtureJournal.Boundary.BEFORE_CHECKPOINT && interrupt.get()) {
                docker("stop", "--time", "10", container);
                stopped.set(true);
            }
        });
        JournalRequest.Checkpoint committed;
        try (var worker = run.ingestion(journal, run::response)) {
            var cycle = worker.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.empty()));
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            committed = journal.checkpoint(run.progress, run.config.partition()).orElseThrow();
            assertEquals(1, committed.version());
            interrupt.set(true);
            assertThrows(FixtureDatabase.StorageUnavailable.class, cycle::step);
            assertTrue(stopped.get());
            assertThrows(FixtureDatabase.StorageUnavailable.class, cycle::coverage);
            assertThrows(FixtureDatabase.StorageUnavailable.class, () -> interrupted.recover(journal));
        } finally {
            if (stopped.get()) docker("start", container);
        }
        var binding = docker("port", container, "5432/tcp");
        assertTrue(binding.matches("127[.]0[.]0[.]1:[0-9]+"));
        int port = Integer.parseInt(binding.substring(binding.lastIndexOf(':') + 1));
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        while (!docker("exec", container, "sh", "-c", "pg_isready -h 127.0.0.1 -U postgres -d gmie_fixture || true")
                .contains("accepting connections")) {
            assertTrue(System.nanoTime() < end);
            Thread.sleep(200);
        }
        var replacementDatabase = connect(port);
        domestic.recoverAfterRestart(new FixtureJournal(replacementDatabase, domestic.clock()), interrupted);
        var reopened = new FixtureJournal(replacementDatabase, run.clock());
        assertEquals(committed, reopened.checkpoint(run.progress, run.config.partition()).orElseThrow());
        try (var replacement = run.ingestion(reopened, run::response)) {
            var cycle = replacement.newsCycle(run.universe, run.progress, run.config);
            assertTrue(cycle.claim(Optional.of(committed)));
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            assertEquals(NewsCycle.Status.PROGRESSED, cycle.step());
            assertEquals(NewsCycle.Status.FINISHED, cycle.step());
            assertEquals(List.of("30/1", "20/1", "20/1", "30/2"), run.requests);
            var report = cycle.coverage().orElseThrow();
            assertEquals(3, report.receipts().size());
            assertEquals(1, report.publisherRevisions());
        }
    }

    private static String env(String name) {
        return System.getenv("GMIE_FIXTURE_IT_VERIFICATION_" + name);
    }

    private static FixtureDatabase.Session connect(int port) {
        return FixtureDatabase.activate(new FixtureDatabase.Settings(true, port, UUID.fromString(env("INSTANCE")),
                env("MIGRATOR"), env("RUNTIME"), 32, 5000, Duration.ofMinutes(15), 3));
    }

    private static String docker(String... args) {
        var command = new ArrayList<String>();
        command.add("docker");
        command.addAll(List.of(args));
        try {
            var child = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!child.waitFor(25, TimeUnit.SECONDS)) {
                child.destroyForcibly();
                throw new AssertionError("Fixture command timed out");
            }
            assertEquals(0, child.exitValue(), "Fixture command failed");
            return new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        } catch (IOException failure) {
            throw new AssertionError(failure);
        }
    }
}

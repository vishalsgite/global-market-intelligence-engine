package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalConnections;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Environment;
import java.sql.Connection;
import java.sql.SQLTransientConnectionException;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it", matches="true")
final class MbdcPoolPostgresTest {
    static OperationalConnections limits(int size) {
        return new OperationalConnections(size, Duration.ofSeconds(3), Duration.ofMinutes(10));
    }

    @Test void onePhysicalSessionResetsTransactionsAndRechecksInstallationOnEveryCheckout() throws Exception {
        var feed = new Feed("pool-isolation", true);
        var pin = feed.grant(TICKS);
        var source = db("runtime", FIXTURE);
        var limits = new OperationalConnections(1, Duration.ofMillis(600), Duration.ofMinutes(2));
        try (var pool = limits.open(source)) {
            var repo = OperationalRepository.open(pool, feed.installation, Environment.PRODUCTION);
            var journal = new OperationalEvidenceJournal(repo, Clock.systemUTC());
            var owner = journal.acquire(pin, UUID.randomUUID(), Duration.ofSeconds(30)).orElseThrow();
            int backend;
            try (var conn = pool.getConnection()) {
                backend = conn.unwrap(org.postgresql.PGConnection.class).getBackendPID();
                conn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
                conn.setAutoCommit(false);
                try (var release = conn.prepareStatement("SELECT gmie_operational.mbdc_reader_lease_at(?,?,?,?,0)")) {
                    release.setObject(1, pin.subscription());
                    release.setObject(2, owner.instance());
                    release.setObject(3, owner.incarnation());
                    release.setLong(4, owner.generation());
                    try (var row = release.executeQuery()) {
                        assertTrue(row.next());
                        assertEquals(owner.generation(), row.getLong(1));
                    }
                }
                // Abandon the transaction. Closing a logical handle must roll the release back.
            }
            assertTrue(journal.renew(owner, Duration.ofSeconds(30)));
            assertThrows(IllegalStateException.class, () -> repo.readSnapshot(() -> {
                assertTrue(journal.nextPosition(feed.stream,pin).isPresent());
                throw new IllegalStateException("cancelled assessment");
            }));
            try (var next = pool.getConnection()) {
                assertEquals(backend, next.unwrap(org.postgresql.PGConnection.class).getBackendPID());
                assertTrue(next.getAutoCommit());
                assertFalse(next.isReadOnly());
                assertEquals(Connection.TRANSACTION_READ_COMMITTED, next.getTransactionIsolation());
            }
            var wrong = OperationalRepository.supervised(pool, UUID.randomUUID());
            var untrusted = new OperationalEvidenceJournal(wrong, Clock.systemUTC());
            assertTrue(assertThrows(OperationalRepository.Unavailable.class,
                    () -> untrusted.release(owner)).denied());
            assertThrows(OperationalRepository.Unavailable.class,
                    () -> OperationalRepository.open(pool, feed.installation, Environment.VERIFICATION));
            assertTrue(journal.release(owner));
            assertEquals(0L, journal.nextPosition(feed.stream,pin).orElseThrow());
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void exhaustionIsBoundedThenRecoversWithoutGrowingThePool() throws Exception {
        var feed = new Feed("pool-exhaustion", true);
        var pin = feed.grant(BARS);
        var limits = new OperationalConnections(1, Duration.ofMillis(600), Duration.ofMinutes(2));
        var pool = limits.open(db("runtime", FIXTURE));
        try (pool) {
            var repo = OperationalRepository.open(pool, feed.installation, Environment.PRODUCTION);
            var journal = new OperationalEvidenceJournal(repo, Clock.systemUTC());
            try (var held = pool.getConnection()) {
                long start = System.nanoTime();
                var failure = assertThrows(OperationalRepository.Unavailable.class,
                        () -> journal.nextPosition(feed.stream, pin));
                assertFalse(failure.denied());
                assertTrue(Duration.ofNanos(System.nanoTime()-start).compareTo(limits.waitTimeout().minusMillis(50)) >= 0);
                assertEquals(1, pool.getHikariPoolMXBean().getTotalConnections());
                assertFalse(held.isClosed());
                assertThrows(SQLTransientConnectionException.class, pool::getConnection);
            }
            assertEquals(0L, journal.nextPosition(feed.stream,pin).orElseThrow());
            assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
        }
        assertTrue(pool.isClosed());
    }

    @Test void blockedSubscriptionLeavesIndependentSlotFree() throws Exception {
        var feed = new Feed("pool-lock", true);
        var locked = feed.grant(TICKS);
        var other = feed.grant(BARS);
        try (var pool = limits(2).open(db("runtime", FIXTURE));
             var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
             var control = db("migrator", FIXTURE).getConnection();
             var lock = control.prepareStatement("SELECT id FROM gmie_operational.mbdc_subscription WHERE id=? FOR UPDATE");
             var observe = control.prepareStatement("""
                     SELECT EXISTS(SELECT FROM pg_locks WHERE NOT granted AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                     """)) {
            var store = OperationalRepository.open(pool,feed.installation,Environment.PRODUCTION);
            var journal = new OperationalEvidenceJournal(store,Clock.systemUTC());
            control.setAutoCommit(false);
            lock.setObject(1,locked.subscription());
            try (var rows = lock.executeQuery()) { assertTrue(rows.next()); }
            long start = System.nanoTime();
            var waiting = executor.submit(() -> journal.acquire(locked, UUID.randomUUID(), Duration.ofSeconds(30)));
            while (true) {
                try (var rows = observe.executeQuery()) {
                    assertTrue(rows.next());
                    if (rows.getBoolean(1)) break;
                }
                assertTrue(System.nanoTime()-start < Duration.ofSeconds(3).toNanos(), "Expected lock contention");
                java.util.concurrent.locks.LockSupport.parkNanos(5_000_000);
            }
            long observed = System.nanoTime();
            var free = journal.acquire(other, UUID.randomUUID(), Duration.ofSeconds(30)).orElseThrow();
            assertFalse(waiting.isDone());
            control.rollback();
            var owner = waiting.get(5, java.util.concurrent.TimeUnit.SECONDS).orElseThrow();
            long done = System.nanoTime();
            System.out.printf("GMIE03A lock acquireUs=%d observedToDoneUs=%d%n",(done-start)/1000,(done-observed)/1000);
            assertTrue(journal.release(free));
            assertTrue(journal.release(owner));
            assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void settingsAndMaintenanceRolesAreRejectedBeforePoolStartup() {
        assertThrows(IllegalArgumentException.class, () -> limits(0));
        assertThrows(IllegalArgumentException.class, () -> limits(17));
        assertThrows(IllegalArgumentException.class, () -> new OperationalConnections(1,
                Duration.ofMillis(400), Duration.ofMinutes(2)));
        assertThrows(IllegalArgumentException.class, () -> new OperationalConnections(1,
                Duration.ofSeconds(1), Duration.ofSeconds(30)));
        for (var role : new String[]{"migrator","janitor"}) {
            assertThrows(IllegalArgumentException.class, () -> limits(1).open(db(role, FIXTURE)));
        }
    }
}

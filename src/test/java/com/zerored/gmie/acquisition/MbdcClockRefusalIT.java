package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.FIXTURE;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Brand new negative installation, before any Flyway or application query. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcClockRefusalIT {
    @Test void correctIdentityWithoutCommitTrackingCannotBootstrapOrServe() throws Exception {
        var id=UUID.fromString(System.getenv(FIXTURE+"MARKER"));
        var runtime=db("runtime",FIXTURE);
        var migrator=db("migrator",FIXTURE);
        try (var pool=MbdcPoolPostgresTest.limits(1).open(runtime)) {
            try (var connection=pool.getConnection();var stmt=connection.createStatement();
                 var rows=stmt.executeQuery("SHOW track_commit_timestamp")) {
                assertTrue(rows.next());
                assertEquals("off",rows.getString(1));
            }
            var prod=OperationalRepository.Environment.PRODUCTION;
            assertTrue(assertThrows(OperationalRepository.Unavailable.class,
                    () -> OperationalRepository.migrate(migrator,id,prod)).denied());
            assertTrue(assertThrows(OperationalRepository.Unavailable.class,
                    () -> OperationalRepository.open(pool,id,prod)).denied());
            var supervisor=OperationalRepository.supervised(pool,id);
            for (int i=0;i<3;i++) {
                assertTrue(assertThrows(OperationalRepository.Unavailable.class,supervisor::storageAvailable).denied());
                assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());
            }
        }
    }
}

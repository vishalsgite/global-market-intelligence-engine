package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReaderSupervisor.Action.*;
import static com.zerored.gmie.integration.MbdcBrokerInput.Status.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.GmieApplication;
import com.zerored.gmie.context.ContextModel.MarketOrigin;
import com.zerored.gmie.context.DomesticAuthority.Underlying;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;

final class MbdcReaderSettingsTest {
    @Test void operationalBootHasNoReaderByDefaultAndRejectsUnqualifiedActivation() {
        var app=new SpringApplication(GmieApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        try (var boot=app.run("--spring.profiles.active=operational")) {
            assertTrue(boot.getBeansOfType(MbdcReaderSupervisor.class).isEmpty());
            assertTrue(boot.getBeansOfType(MbdcReaderSettings.class).isEmpty());
            assertTrue(boot.getBeansOfType(com.zaxxer.hikari.HikariDataSource.class).isEmpty());
            assertEquals(4,boot.getBean(com.zerored.gmie.storage.OperationalConnections.class).size());
        }
        for (String profile:List.of("operational","local","prelive")) {
            assertThrows(IllegalStateException.class,() -> app.run("--spring.profiles.active="+profile,
                    "--gmie-operational.mbdc-enabled=true"));
        }
    }

    @Test void runtimeRequiresQualifiedMountBeforeAnyConnection(@TempDir Path directory) {
        var app = new SpringApplication(GmieApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        var failure = assertThrows(org.springframework.beans.factory.BeanCreationException.class, () ->
                app.run("--spring.profiles.active=operational", "--gmie-operational.enabled=true",
                        "--gmie-operational.pool.size=1", "--gmie-operational.database-host=127.0.0.1",
                        "--gmie-operational.database-port=1", "--gmie-operational.database-secret-directory=" + directory));
        assertEquals("Operational database secret unavailable", failure.getMostSpecificCause().getMessage());
    }

    @Test void outcomesAndRetryCeilingAreExplicit() {
        var outcomes=java.util.Map.of(CONTINUE,Set.of(IDLE,STORED,EXCLUDED),
                RETRY,Set.of(ORDER_UNPROVEN,UNAVAILABLE,MISSING_PREDECESSOR),FENCE,Set.of(FENCED),STOP,Set.of(CANCELLED),
                BLOCK,Set.of(UNAUTHORIZED,UNQUALIFIED,CONTRADICTORY,SCOPE_CHANGED,RETENTION_LOST,GAP));
        for (var status:MbdcBrokerInput.Status.values())
            assertTrue(outcomes.get(MbdcReaderSupervisor.action(status)).contains(status));
        long expected=250;
        for (int i=1;i<=50;i++) {
            assertEquals(expected,MbdcReaderSupervisor.delayMillis(250,5000,i));
            expected=Math.min(5000,expected*2);
        }
    }

    @Test void duplicateAssignmentsProviderAndUnsafeBoundsFailBeforeConstruction(@TempDir Path temp) throws Exception {
        var trust=Files.createFile(temp.resolve("offline.pem"));
        var open=Instant.parse("2026-01-07T04:00:00Z");
        var close=open.plusSeconds(300);
        var instrument=new MbdcReaderSettings.Instrument(UUID.randomUUID(),123,"verified",Underlying.NIFTY_50,
                MarketOrigin.S1_NIFTY_SPOT,open,close);
        var pin=new BrokerPin(UUID.randomUUID(),UUID.randomUUID().toString(),UUID.randomUUID().toString(),
                "marketdata.candles.5m",0);
        var assignment=new MbdcReaderSettings.Assignment(pin,UUID.randomUUID(),"stream","entitlement",
                UUID.randomUUID(),List.of(UUID.randomUUID()),"example",List.of(),false,"session","venue","version",
                ZoneId.of("Asia/Kolkata"),LocalDate.of(2026,1,7),GlobalSession.Segment.REGULAR,open,close,List.of(instrument));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"KITE",true,2,10,List.of(assignment,assignment)));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"DHAN",true,1,10,List.of(assignment)));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"KITE",false,1,10,List.of(assignment)));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"KITE",true,0,10,List.of(assignment)));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"KITE",true,1,30,List.of(assignment)));
        assertThrows(IllegalArgumentException.class,() -> settings(trust,"KITE",true,1,10,List.of()));
    }

    private static MbdcReaderSettings settings(Path path,String provider,boolean immutable,int maximum,int renew,
                                               List<MbdcReaderSettings.Assignment> assignments) {
        var tls=new MbdcBrokerInput.TlsPolicy(List.of("localhost:9192"),Set.of("localhost:9192"),path,provider,
                MbdcBrokerInput.Authentication.SCRAM_SHA_512);
        return new MbdcReaderSettings(UUID.randomUUID(),tls,"reader","mounted",immutable,assignments,maximum,
                8,Duration.ofSeconds(1),Duration.ofSeconds(2),Duration.ofSeconds(30),Duration.ofSeconds(renew),
                Duration.ofSeconds(5),Duration.ofSeconds(20),Duration.ofSeconds(25),5,Duration.ofMillis(250),
                Duration.ofSeconds(5),Duration.ofMinutes(1));
    }
}

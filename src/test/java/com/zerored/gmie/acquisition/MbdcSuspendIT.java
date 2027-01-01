package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcSuspendIT {
    @Test void pauseJvmWithPendingMutations() throws Exception {
        var feed=new Feed("cgroup",true);
        try(var admin=Admin.create(broker())) {
            var pin=subscribe(admin,feed,TICKS,0);
            exercise(feed.installation,ReaderChild.plan(feed,pin),pin,5432,db("runtime",FIXTURE).getPortNumbers()[0],
                    0,List.of("original","duplicate","exclusion","witness","renewal"));
            feed.counts(3,0,4);
            var corrected=new Feed("cgroup-bars",false);
            var journal=corrected.reopen();
            var root=corrected.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
            assertEquals(Admission.STORED,corrected.append(journal,corrected.grant(BARS),0,root));
            assertEquals(1,corrected.owners.witness(journal,corrected.stream));
            var changes=subscribe(admin,corrected,CHANGES,0);
            exercise(corrected.installation,ReaderChild.plan(corrected,changes),changes,5432,db("runtime",FIXTURE).getPortNumbers()[0],
                    0,List.of("correction"));
            corrected.counts(2,0,2);
        }
    }

    static void exercise(UUID marker,Map<String,Object> settings,BrokerPin pin,int internal,int port,
                         long offset,List<String> scenarios) throws Exception {
        var standby=new HashMap<>(settings);
        standby.put(PREFIX+"instance",UUID.randomUUID().toString());
        try(var producer=offers();var container=new PausableReader();
            var active=new ReaderChild(settings,internal,marker,container);
            var next=new ReaderChild(standby,port,marker)) {
            assertEquals(active.artifact,next.artifact);
            var turns=scenarios.iterator();
            while(turns.hasNext()) {
                String test=turns.next();
                var before=active.ready(offset);
                next.until(0,v -> v.state().equals("STANDBY"));
                String step=switch(test) {
                    case "exclusion" -> "before-exclude_owned_mbdc";
                    case "witness" -> "before-witness_owned_mbdc";
                    case "renewal" -> "before-mbdc_reader_lease_at";
                    default -> "before-admit_owned_mbdc";
                };
                active.run("ARM "+step);
                boolean early=Set.of("witness","renewal").contains(test);
                if(early) active.until(0,v -> v.paused().equals(step));
                if(test.equals("correction")) send(producer,pin,offset,"change1",false);
                else assertEquals(offset,producer.send(message(pin,tick(test.equals("duplicate")?100:offset+100),
                        test.equals("exclusion"))).get(12,TimeUnit.SECONDS).offset());
                if(!early) active.until(0,v -> v.paused().equals(step));
                long started=System.nanoTime();
                try(var paused=container.pause()) {
                    var replacement=next.ready(++offset);
                    assertEquals(before.generation()+1,replacement.generation());
                    System.out.printf("GMIE03C paused=%s generation=%d next=%d takeoverMs=%d%n",
                            test,replacement.generation(),offset,(System.nanoTime()-started)/1000000);
                }
                active.run("RESUME");
                assertFalse(active.until(0,v -> v.state().equals("FENCED")).ready());
                active.run("STOP");
                next.ready(offset);
                if(turns.hasNext()) {
                    next.run("STOP");
                    active.run("START");
                    active.ready(offset);
                    next.run("START");
                }
            }
        }
    }
}

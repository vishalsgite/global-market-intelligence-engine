package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.DomesticAuthority;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.verification.NewsCoverageIT;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/** Full fixture project. Named selectors stay out of the ordinary suite's shared topics. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcMixedCapacityIT {
    static final UUID VIX=new UUID(123,101);

    static void includeVix(Map<String,Object> config,Feed feed,BrokerPin pin,int slot) throws Exception {
        var definition=new GlobalMarketOfflineMapper.Instrument(VIX.toString(),feed.session.venue(),
                feed.session.calendarVersion(),GlobalMarketOfflineMapper.Basis.CASH_INDEX,
                Observation.Unit.INDEX_POINTS,Optional.empty(),"invented-vix-pin");
        var route=feed.binding(pin.topic());
        var binding=new MbdcInput.BrokerBinding(VIX,236,MbdcInput.Segment.NSE_EQUITY,feed.session,definition,
                feed.stream.dataset().id(),feed.session.window().orElseThrow(),"KITE",route.sourceInstance(),
                DomesticAuthority.Underlying.INDIA_VIX,ContextModel.MarketOrigin.S1_INDIA_VIX,route.captures(),route.legacyTicks());
        var scope=UUID.randomUUID();
        sql("""
                SET ROLE gmie_ops_rights;
                INSERT INTO mbdc_instrument_scope(edition,subscription,provider,instrument,provider_token,disposition,
                    effective_from,effective_to,known_at,ends_at,authority_ref)
                VALUES('%s','%s','KITE','%s',236,'INCLUDED','%s','%s','%s',clock_timestamp()+interval '10 minutes','%s')
                """.formatted(scope,pin.subscription(),VIX,OPEN,CLOSE,OPEN,binding.reference()));
        String prefix=PREFIX+"assignments["+slot+"].";
        config.put(prefix+"scopes[2]",scope.toString());
        String field=prefix+"instruments[1].";
        config.put(field+"canonical",VIX.toString());
        config.put(field+"token","236");
        config.put(field+"definition",definition.identityEvidence());
        config.put(field+"underlying",binding.underlying().name());
        config.put(field+"origin",binding.origin().name());
        config.put(field+"effective-from",OPEN.toString());
        config.put(field+"effective-until",CLOSE.toString());
    }

    private static ProducerRecord<String,byte[]> edition(BrokerPin pin,int bucket,int sequence,boolean vix) throws Exception {
        String text=new String(fixture(sequence==0?"bar":"change"+sequence),StandardCharsets.UTF_8);
        for (int t:new int[]{312,311,310,303,302,301,300,0}) {
            var at=OPEN.plusSeconds(t);
            text=text.replace(at.toString(),at.plusSeconds(300L*bucket).toString());
        }
        var key=vix?VIX:ID;
        if (vix) text=text.replace(ID.toString(),VIX.toString()).replace("\"instrumentToken\":234","\"instrumentToken\":236");
        text=text.replace(new UUID(123,sequence).toString(),new UUID(300+sequence,bucket*2L+(vix?1:0)).toString());
        var msg=record(pin.topic(),key,text.getBytes(StandardCharsets.UTF_8));
        return new ProducerRecord<>(pin.topic(),pin.partition(),msg.key(),msg.value(),msg.headers());
    }

    @Test void transportAndServingHaveIndependentDenominators(@TempDir Path temp) throws Exception {
        var feed=new Feed("mixed-capacity",true);
        try (var admin=Admin.create(broker());var producer=offers();var observer=db("migrator",FIXTURE).getConnection();
             var workers=Executors.newFixedThreadPool(4)) {
            var ticks=subscribe(admin,feed,TICKS,0);
            var bars=subscribe(admin,feed,BARS,1);
            var amendments=subscribe(admin,feed,CHANGES,2);
            var config=ReaderChild.plan(feed,ticks,bars,amendments);
            config.put(PREFIX+"max-readers","3");
            config.put(PREFIX+"lease","15s");
            includeVix(config,feed,bars,1);
            try (var app=new ReaderChild(config)) {
                for (int i=0;i<3;i++) app.until(i,v -> v.ready() && v.next()==0);
                window("bars",observer,producer,bars,0,12,4,i -> edition(bars,i/2,0,i%2==1));
                assertEquals(12,app.until(1,v -> v.next()==12).stored());
                var root=feed.decode(edition(bars,0,0,false).value(),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
                var subject=root.claim().revision().logicalId();
                var cut=cut(Instant.now());
                var journal=feed.reopen();
                var original=journal.history(feed.stream,subject,cut);
                assertEquals(1,original.size());
                window("changes",observer,producer,amendments,0,6,3,i -> edition(amendments,i,1,false));
                window("copies",observer,producer,amendments,6,50,10,i -> edition(amendments,0,1,false));
                assertEquals(50,app.until(2,v -> v.next()==56).duplicates());
                MbdcOwnershipPostgresTest.assertPast(original,journal.history(feed.stream,subject,cut));
                window("changes2",observer,producer,amendments,56,6,3,i -> edition(amendments,i,2,false));
                assertEquals(12,app.until(2,v -> v.next()==62).stored());
                var fixed=cut(Instant.now());
                var history=journal.history(feed.stream,subject,fixed);
                assertEquals(3,history.size());
                window("excluded",observer,producer,ticks,0,30,10,i -> message(ticks,tick(i),true));
                assertEquals(30,app.ready(30).excluded());

                var begin=new CountDownLatch(2);
                var end=new CountDownLatch(1);
                var news=workers.submit(() -> { NewsCoverageIT.pressure(begin,end); return true; });
                var https=workers.submit(() -> {
                    new ApprovedIntelligencePostgresTest().exercise(temp,begin::countDown);
                    return true;
                });
                var reads=workers.submit(() -> {
                    int count=0;
                    while (!end.await(200,TimeUnit.MILLISECONDS) && count<300) {
                        assertEquals(history,journal.history(feed.stream,subject,fixed));
                        count++;
                    }
                    return count;
                });
                try {
                    if (!begin.await(75,TimeUnit.SECONDS)) {
                        if (https.isDone()) https.get();
                        if (news.isDone()) news.get();
                        fail("Unconfirmed concurrent workload");
                    }
                    window("mixed",observer,producer,ticks,30,100,5,i ->
                            message(ticks,tick(i%10==8?30+i-1:30+i),i%10==9));
                    var status=app.ready(130);
                    assertEquals(80,status.stored());
                    assertEquals(10,status.duplicates());
                    assertEquals(40,status.excluded());
                    assertEquals(0,status.retries()+status.fences());
                    assertTrue(https.get(30,TimeUnit.SECONDS));
                } finally { end.countDown(); }
                assertTrue(news.get(15,TimeUnit.SECONDS));
                int checks=reads.get(10,TimeUnit.SECONDS);
                assertTrue(checks>0);
                // Suspend this reader at a selected admission and let open-loop offers continue during catch-up.
                app.run("ARM before-admit_owned_mbdc");
                var withheld=workers.submit(() -> {
                    app.until(0,v -> v.paused().equals("before-admit_owned_mbdc"));
                    TimeUnit.SECONDS.sleep(2);
                    app.run("RESUME");
                    return true;
                });
                window("recovery",observer,producer,ticks,130,50,5,i -> message(ticks,tick(130+i),false));
                assertTrue(withheld.get(10,TimeUnit.SECONDS));
                var status=app.ready(180);
                assertEquals(130,status.stored());
                assertEquals(130,status.witnessed());
                assertEquals(0,status.retries()+status.fences());
                feed.counts(154,0,214);
                app.run("STOP");
                System.out.println("GMIE03B historyChecks="+checks+" firstCorrectionCopies=50 "+status+" "+app.stats());
            }
        }
    }
}

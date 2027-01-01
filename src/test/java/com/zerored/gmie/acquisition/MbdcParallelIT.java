package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcMixedCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.record;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Compare two explicit assignments in one or two packaged readers, without replaying a shared economic event. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcParallelIT {
    private static ProducerRecord<String,byte[]> packet(BrokerPin pin,int index) throws Exception {
        if (pin.partition()==0) return message(pin,tick(2L*index),false);
        var bytes=new String(tick(2L*index+1),StandardCharsets.UTF_8).replace(ID.toString(),VIX.toString())
                .replace("\"instrumentToken\":234,","\"instrumentToken\":236,").getBytes(StandardCharsets.UTF_8);
        var msg=record(TICKS,VIX,bytes);
        return new ProducerRecord<>(TICKS,pin.partition(),msg.key(),bytes,msg.headers());
    }

    @Test void twoIndependentPartitionsShareAnEvidenceStream() throws Exception {
        var feed=new Feed("parallel",true);
        try(var admin=Admin.create(broker());var producer=offers();var workers=Executors.newFixedThreadPool(2)) {
            var a=subscribe(admin,feed,TICKS,0);
            var b=subscribe(admin,feed,TICKS,1);
            var joint=ReaderChild.plan(feed,a,b);
            var left=ReaderChild.plan(feed,a);
            var right=ReaderChild.plan(feed,b);
            includeVix(joint,feed,b,1);
            joint.forEach((k,v) -> {
                if (k.startsWith(PREFIX+"assignments[1].")) right.put(k.replace("assignments[1]","assignments[0]"),v);
            });
            int next=0;
            for (boolean split:new boolean[]{false,true}) {
                String mode=split?"two":"one";
                int base=next;
                try(var first=new ReaderChild(split?left:joint);var second=split?new ReaderChild(right):null) {
                    var other=split?second:first;
                    int slot=split?0:1;
                    first.ready(base);
                    other.until(slot,v -> v.ready() && v.next()==base);
                    if (split) {
                        assertEquals(first.artifact,other.artifact);
                        assertNotEquals(first.pid,other.pid);
                    }
                    for(int rate:new int[]{5,10,25}) {
                        int count=rate*8,offset=next;
                        var gate=new CyclicBarrier(2);
                        var tasks=new java.util.ArrayList<Future<Integer>>();
                        long start=System.nanoTime();
                        for(var pin:java.util.List.of(a,b)) tasks.add(workers.submit(() -> {
                            try(var observer=db("migrator",FIXTURE).getConnection()) {
                                gate.await(10,TimeUnit.SECONDS);
                                return window(mode+"-"+rate+"-"+pin.partition(),observer,producer,pin,offset,count,rate,
                                        i -> packet(pin,offset+i));
                            }
                        }));
                        int late=Math.max(tasks.getFirst().get(90,TimeUnit.SECONDS),tasks.getLast().get(90,TimeUnit.SECONDS));
                        long elapsed=System.nanoTime()-start;
                        next+=count;
                        int expected=next;
                        var x=first.ready(expected);
                        var y=other.until(slot,v -> v.ready() && v.next()==expected);
                        for(var v:java.util.List.of(x,y)) {
                            assertEquals(expected-base,v.stored());
                            assertEquals(v.stored(),v.witnessed());
                            assertEquals(0,v.fences()+v.retries()+v.duplicates()+v.excluded());
                        }
                        System.out.printf("GMIE03D parallel=%s offered=%d delivered=%d wallUs=%d %s %s%n",
                                mode,rate*2,count*2,elapsed/1000,first.stats(),split?other.stats():"");
                        feed.counts(next*2,0,next*2);
                        if (late>count/5) break;
                    }
                }
            }
        }
    }
}

package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalRepository;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/** Explicit selector. Use one new verifier project per mode. No provider, receiver or production throughput claim. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcCapacityIT {
    private final ReaderMeasurements metrics = new ReaderMeasurements();
    private final com.sun.management.OperatingSystemMXBean os =
            ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
    private int next, skipped;

    @Test void openLoopCorrectionsAndHistory(@TempDir Path dir) throws Exception {
        boolean pooled = !Boolean.getBoolean("gmie.cost.direct");
        var feed = new Feed("open-loop",true);
        var bars = feed.grant(BARS);
        var original = feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        var journal = feed.reopen();
        assertEquals(OperationalRepository.Admission.STORED, feed.append(journal,bars,0,original));
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        var subject = original.claim().revision().logicalId();
        var one = cut(Instant.now());
        var before = journal.history(feed.stream,subject,one);
        assertEquals(1,before.size());
        var source = new ReaderMeasurements.Sessions(db("runtime", FIXTURE));
        int ceiling = Integer.getInteger("gmie.cost.ceiling",250);
        int steady = Integer.getInteger("gmie.cost.steady",5);
        assertTrue(Set.of(10,25,50,100,250).contains(ceiling));
        assertTrue(Set.of(5,10,15,20).contains(steady));
        var options = new HashMap<>(broker());
        options.put("linger.ms",0);
        try (var pool = pooled ? MbdcPoolPostgresTest.limits(2).open(source) : null;
             var admin = Admin.create(broker());
             var producer = new KafkaProducer<>(options,new StringSerializer(),new ByteArraySerializer());
             var flight = ReaderMeasurements.start()) {
            var data = metrics.observe(pooled ? pool : source);
            var pin = subscribe(admin,feed,CHANGES,0);
            var config = properties(feed,pin);
            config.put(PREFIX+"batch","8");
            var reader = OperationalRepository.open(data,feed.installation,OperationalRepository.Environment.PRODUCTION);
            var history = new OperationalEvidenceJournal(reader,Clock.systemUTC());
            try (var app = context(feed,data,config)) {
                var worker = app.getBean(MbdcReaderSupervisor.class);
                await(() -> first(worker).ready(),worker);
                send(producer,pin,next++,"change1",false);
                await(() -> first(worker).next()==next,worker);
                var both = cut(Instant.now());
                var visible = history.history(feed.stream,subject,both);
                assertEquals(2,visible.size());
                for (int i=0;i<8;i++) send(producer,pin,next++,"change1",false);
                await(() -> first(worker).next()==next,worker);
                var active = new AtomicBoolean(true);
                try (var executor = Executors.newSingleThreadExecutor()) {
                    var reads = executor.submit(() -> {
                        int n=0;
                        while (active.get() && n<1500) {
                            long start = System.nanoTime();
                            assertEquals(visible,history.history(feed.stream,subject,both));
                            metrics.add("historicalRead",System.nanoTime()-start);
                            n++;
                            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(100));
                        }
                        return n;
                    });
                    try {
                        for (int rate : new int[]{1,5,10,25,50,100,250}) {
                            int count = Math.min(250,rate*4);
                            if (window(producer,pin,worker,rate,count) > 2000 || rate==ceiling) break;
                        }
                        app.stop();
                        app.start();
                        await(() -> first(worker).ready() && first(worker).next()==next,worker);
                        window(producer,pin,worker,10,40);
                        if (pooled && Boolean.getBoolean("gmie.cost.sustain")) {
                            for (int cycle=1;cycle<=3;cycle++) {
                                if (window(producer,pin,worker,steady,steady*20)>2000) break;
                                idle(worker,cycle);
                            }
                        }
                    } finally { active.set(false); }
                    assertTrue(reads.get(10,TimeUnit.SECONDS)>0);
                }
                send(producer,pin,next++,"change2",false);
                await(() -> first(worker).next()==next,worker);
                var result = first(worker);
                assertEquals(2,result.stored());
                assertEquals(2,result.witnessed());
                assertEquals(next-2-skipped,result.duplicates());
                assertEquals(skipped,result.excluded());
                assertEquals(0,result.rejections()+result.fences()+result.retries(), result::toString);
                assertEquals(next,history.nextPosition(feed.stream,pin).orElseThrow());
                assertEquals(next,metrics.completions().size());
                var earlier = history.history(feed.stream,subject,one);
                assertEquals(3,earlier.size());
                MbdcOwnershipPostgresTest.assertPast(before,earlier.subList(0,2));
                MbdcOwnershipPostgresTest.assertPast(earlier.subList(0,2),earlier);
                MbdcOwnershipPostgresTest.assertPast(visible,history.history(feed.stream,subject,both));
                assertEquals(3,history.history(feed.stream,subject,cut(Instant.now())).size());
                feed.counts(3,0,1+next-skipped);
                System.out.printf("GMIE03A pooled=%s next=%d duplicate=%d excluded=%d generation=%d physicalAtEnd=%d%n",
                        pooled,next,result.duplicates(),skipped,result.generation(),pooled ? pool.getHikariPoolMXBean().getTotalConnections() : 0);
            }
            metrics.finish(flight,dir.resolve("reader.jfr"));
            if (pooled) assertEquals(0,pool.getHikariPoolMXBean().getActiveConnections());
        }
        source.verifyClosed(metrics.checkouts(),pooled);
    }

    private static void idle(MbdcReaderSupervisor worker,int cycle) throws Exception {
        long last=first(worker).next();
        Thread.sleep(2000); // Deliberate quiet measurement window, no timing-based correctness decision.
        System.gc();
        var memory=ManagementFactory.getMemoryMXBean();
        System.out.printf("GMIE03A cycle=%d liveHeap=%d threads=%d%n",cycle,memory.getHeapMemoryUsage().getUsed(),
                ManagementFactory.getThreadMXBean().getThreadCount());
        assertEquals(last,first(worker).next());
    }

    private long window(KafkaProducer<String,byte[]> producer,BrokerPin pin,MbdcReaderSupervisor worker,int rate,int count)
            throws Exception {
        byte[] accepted=fixture("change1");
        byte[] excluded=new String(accepted,StandardCharsets.UTF_8).replace(ID.toString(),OTHER.toString())
                .replace("234,","235,").getBytes(StandardCharsets.UTF_8);
        long[] sent=new long[count];
        var results=new ArrayList<Future<RecordMetadata>>();
        int base=next;
        long cpu=os.getProcessCpuTime(), start=System.nanoTime();
        for(int i=0;i<count;i++) {
            long due=start+i*1_000_000_000L/rate;
            while (System.nanoTime()<due) LockSupport.parkNanos(due-System.nanoTime());
            boolean skip=i%10==9;
            if (skip) skipped++;
            var packet=record(pin.topic(),skip ? OTHER : ID,skip ? excluded : accepted);
            sent[i]=System.nanoTime();
            long offered=sent[i];
            results.add(producer.send(packet,(metadata,error)->metrics.add("producerAck",System.nanoTime()-offered)));
            next++;
        }
        long end=start+count*1_000_000_000L/rate;
        while (System.nanoTime()<end) LockSupport.parkNanos(end-System.nanoTime());
        for (int i=0;i<count;i++) assertEquals(base+i,results.get(i).get(15,TimeUnit.SECONDS).offset());
        await(() -> first(worker).next()==next,worker);
        var done=metrics.completions();
        assertEquals(next,done.size());
        int timely=0,finished=0,peak=0;
        long maxLag=0;
        var elapsed=new ArrayList<Long>();
        for (int i=0;i<count;i++) {
            long at=done.get(base+i);
            while (finished<i && done.get(base+finished)<=sent[i]) finished++;
            peak=Math.max(peak,i+1-finished);
            if (at<=end) timely++;
            long latency=at-sent[i];
            assertTrue(latency>0);
            elapsed.add(latency);
            metrics.add("sendToCommit",latency);
            maxLag=Math.max(maxLag,sent[i]-(start+i*1_000_000_000L/rate));
        }
        long drain=Math.max(0,done.getLast()-end);
        System.out.printf(Locale.ROOT,"GMIE03A rate=%d n=%d onWindow=%d peak=%d drainMs=%.1f lagMs=%.1f cpuMs=%.1f rps=%.2f%n",
                rate,count,timely,peak,drain/1e6,maxLag/1e6,(os.getProcessCpuTime()-cpu)/1e6,count*1e9/(end+drain-start));
        ReaderMeasurements.print("completion"+base,elapsed);
        return drain/1000000;
    }
}

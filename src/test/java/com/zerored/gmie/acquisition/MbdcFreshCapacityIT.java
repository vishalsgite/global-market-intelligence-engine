package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Selector only. Parent JVM measures offer through external observation. No cross-JVM elapsed clock arithmetic. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcFreshCapacityIT {
    static byte[] tick(long sequence) throws Exception {
        // Exchange seconds are coarse. Each distinct packet has its own frame, ingress and event.
        var at=OPEN.plusMillis(11000+sequence*100);
        var seconds=at.getEpochSecond();
        assertTrue(at.isBefore(CLOSE));
        return new String(fixture("identified"),StandardCharsets.UTF_8)
                .replace(new UUID(123,9).toString(),new UUID(321,sequence+1).toString())
                .replace("\"frame\":12","\"frame\":"+(sequence+13))
                .replace("1767758411",Long.toString(seconds))
                .replace("2026-01-07T04:05:19Z",at.plusMillis(2).toString())
                .replace("2026-01-07T04:00:12Z",at.plusMillis(1).toString())
                .replace("2026-01-07T04:00:11Z",java.time.Instant.ofEpochSecond(seconds).toString())
                .replace("\"producerEpochNanos\":123","\"producerEpochNanos\":"+(123+sequence))
                .getBytes(StandardCharsets.UTF_8);
    }

    static ProducerRecord<String,byte[]> message(BrokerPin pin,byte[] bytes,boolean exclude) {
        var key=exclude?OTHER:ID;
        if (exclude) bytes=new String(bytes,StandardCharsets.UTF_8).replace(ID.toString(),OTHER.toString())
                .replace("\"instrumentToken\":234,","\"instrumentToken\":235,").getBytes(StandardCharsets.UTF_8);
        var value=record(pin.topic(),key,bytes);
        return new ProducerRecord<>(pin.topic(),pin.partition(),value.key(),bytes,value.headers());
    }

    static KafkaProducer<String,byte[]> offers() {
        var config=new HashMap<>(broker());
        config.put("linger.ms","0");
        config.put("max.block.ms","10000");
        return new KafkaProducer<>(config,new StringSerializer(),new ByteArraySerializer());
    }

    private static final class Distribution {
        final int[] bins=new int[7];
        long worst;
        void add(long nanos) {
            assertTrue(nanos>=0);
            int bin=0;
            for (long limit:new int[]{50,100,250,500,1000,2000}) if (nanos>limit*1000000) bin++;
            bins[bin]++;
            worst=Math.max(worst,nanos);
        }
        public String toString() { return Arrays.toString(bins)+"/"+worst/1000000; }
    }

    interface Payload { ProducerRecord<String,byte[]> at(int index) throws Exception; }

    static int window(String name,Connection observer,KafkaProducer<String,byte[]> producer,BrokerPin pin,
                      int start,int size,int rate,Payload payload) throws Exception {
        return measure(name,observer,producer,pin,start,size,rate,payload,null);
    }

    static int measure(String name,Connection observer,KafkaProducer<String,byte[]> producer,BrokerPin pin,
                       int start,int size,int rate,Payload payload,LatencyLedger total) throws Exception {
        assertTrue(size>0 && size<=1000 && rate>=1 && rate<=1000);
        var records=new ArrayList<ProducerRecord<String,byte[]>>();
        for (int i=0;i<size;i++) records.add(payload.at(i));
        long[] sent=new long[size],ack=new long[size],committed=new long[size],visible=new long[size];
        var offered=new AtomicInteger();
        var proofLag=new Distribution();
        long[] proof=new long[size];
        int priorProof=0,excluded=0;
        long step=1000000000L/rate;
        try (var executor=Executors.newSingleThreadExecutor();var read=observer.prepareStatement("""
                SELECT d.source_offset,w.revision IS NOT NULL,pg_xact_commit_timestamp(w.xmin) IS NOT NULL,
                    extract(epoch FROM pg_xact_commit_timestamp(w.xmin)-pg_xact_commit_timestamp(d.xmin))*1000000000
                FROM gmie_operational.mbdc_delivery d LEFT JOIN gmie_operational.normalized_witness w
                  ON w.stream_id=d.stream_id AND w.revision=d.revision
                WHERE d.subscription=? AND d.source_offset>=?
                UNION ALL SELECT source_offset,true,true,NULL FROM gmie_operational.mbdc_cursor_disposition
                WHERE subscription=? AND source_offset>=? ORDER BY 1
                """)) {
            read.setQueryTimeout(3);
            read.setObject(1,pin.subscription());
            read.setObject(3,pin.subscription());
            long origin=System.nanoTime()+20000000;
            long end=origin+size*step;
            var producing=executor.submit(() -> {
                List<Future<RecordMetadata>> futures=new ArrayList<>();
                for (int i=0;i<size;i++) {
                    TimeUnit.NANOSECONDS.sleep(origin+i*step-System.nanoTime());
                    sent[i]=System.nanoTime();
                    int index=i;
                    offered.incrementAndGet();
                    futures.add(producer.send(records.get(i),(metadata,error) -> ack[index]=System.nanoTime()));
                }
                for (int i=0;i<size;i++) assertEquals(start+i,futures.get(i).get(20,TimeUnit.SECONDS).offset());
                return true;
            });
            int done=0,peak=0;
            while (done<size) {
                if (producing.isDone()) producing.get();
                if (System.nanoTime()>end+60000000000L) fail(name+" unresolved="+(size-done));
                int outstanding=offered.get()-done;
                peak=Math.max(peak,outstanding);
                if (outstanding>0) {
                    read.setInt(2,start+done);
                    read.setInt(4,start+done);
                    try (var rows=read.executeQuery()) {
                        while (rows.next()) {
                            int i=rows.getInt(1)-start;
                            if (committed[i]==0) committed[i]=System.nanoTime();
                            if (rows.getBoolean(2) && rows.getBoolean(3) && visible[i]==0) {
                                visible[i]=System.nanoTime();
                                long nanos=rows.getLong(4);
                                if (rows.wasNull()) excluded++;
                                else if (nanos<0) priorProof++;
                                else {
                                    proof[i]=nanos;
                                    proofLag.add(nanos);
                                }
                            }
                        }
                    }
                    while (done<size && visible[done]!=0) done++;
                }
                if (done<size) TimeUnit.MILLISECONDS.sleep(12);
            }
            assertTrue(producing.get(25,TimeUnit.SECONDS));
            TimeUnit.NANOSECONDS.sleep(end-System.nanoTime());
            var dispatch=new Distribution();
            var publish=new Distribution();
            var commit=new Distribution();
            var deadline=new Distribution();
            int late=0,delivered=0,accepted=0;
            var window=new LatencyLedger(size);
            long last=0;
            for (int i=0;i<size;i++) {
                long due=origin+i*step;
                dispatch.add(sent[i]-due);
                publish.add(ack[i]-sent[i]);
                commit.add(committed[i]-sent[i]);
                deadline.add(visible[i]-due);
                if (visible[i]>end) late++;
                if (committed[i]<=end) delivered++;
                if (ack[i]<=end) accepted++;
                last=Math.max(last,visible[i]);
                window.add(due,sent[i],ack[i],committed[i],visible[i],proof[i]);
                if (total!=null) total.add(due,sent[i],ack[i],committed[i],visible[i],proof[i]);
            }
            System.out.printf("GMIE03B window=%s rate=%d ack=%d observed=%d late=%d peak=%d drain=%d dispatch=%s pub=%s commit=%s due=%s%n",
                    name,rate,size,done,late,peak,Math.max(0,visible[size-1]-end)/1000000,dispatch,publish,commit,deadline);
            System.out.printf("GMIE03B db=%s earlierProof=%d metadataOnly=%d commitToProof=%s%n",
                    name,priorProof,excluded,proofLag);
            long duration=Math.max(last,end)-origin;
            System.out.printf(Locale.ROOT,"GMIE03D name=%s rate=%d n=%d ackByEnd=%d committedByEnd=%d visibleByEnd=%d peak=%d drainUs=%d elapsedUs=%d %s%n",
                    name,rate,size,accepted,delivered,size-late,peak,Math.max(0,last-end)/1000,duration/1000,window);
            return late;
        }
    }

    private static void sample(ReaderChild child,Connection observer,int count) throws Exception {
        try (var stmt=observer.createStatement();var r=stmt.executeQuery("""
                SELECT pg_current_wal_lsn(),pg_table_size('gmie_operational.normalized_evidence'),
                    pg_indexes_size('gmie_operational.normalized_evidence'),
                    (SELECT count(*) FROM gmie_operational.normalized_evidence)
                """)) {
            assertTrue(r.next());
            System.out.printf("GMIE03B sample=%d time=%s wal=%s table=%d index=%d rows=%d %s%n",
                    count,java.time.Instant.now(),r.getString(1),r.getLong(2),r.getLong(3),r.getInt(4),child.stats());
            assertEquals(count,r.getInt(4));
        }
    }

    @Test void freshTraffic() throws Exception {
        boolean soak=Boolean.getBoolean("gmie.reader.soak");
        var feed=new Feed("fresh",true);
        if (soak) sql("SET ROLE gmie_ops_rights; UPDATE evidence_permission SET ends_at=clock_timestamp()+interval '45 minutes' WHERE stream_id='"+feed.stream.id()+"'");
        try (var admin=Admin.create(broker());var producer=offers();var observer=db("migrator",FIXTURE).getConnection()) {
            var pin=subscribe(admin,feed,TICKS,0,soak?45:10);
            var config=ReaderChild.plan(feed,pin);
            try (var child=new ReaderChild(config)) {
                child.ready(0);
                window("warm",observer,producer,pin,0,10,5,i -> message(pin,tick(i),false));
                int count=10;
                sample(child,observer,count);
                for (int i=0;i<(soak?30:7);i++) {
                    int rate=soak ? 2 : new int[]{1,5,10,15,20,25,50}[i];
                    int n=rate*(soak?60:6);
                    int from=count;
                    int late=window("fresh"+i,observer,producer,pin,from,n,rate,j -> message(pin,tick(from+j),false));
                    count+=n;
                    var status=child.ready(count);
                    assertEquals(count,status.stored());
                    assertEquals(count,status.witnessed());
                    assertEquals(0,status.duplicates()+status.excluded()+status.fences());
                    sample(child,observer,count);
                    if (late>n/5) break;
                }
                feed.counts(count,0,count);
                System.out.println("GMIE03B final "+child.ready(count));
                if (soak) {
                    assertEquals(3610,count);
                    TimeUnit.SECONDS.sleep(10);
                    sample(child,observer,count);
                }
            }
        }
    }
}

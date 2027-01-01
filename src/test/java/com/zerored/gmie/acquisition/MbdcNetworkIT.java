package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.docker;
import static com.zerored.gmie.acquisition.ReaderChild.plan;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.io.IOException;
import java.net.*;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** Opaque loopback links only. Run alone on the verifier's uniquely labelled project. */
@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcNetworkIT {
    private static final class Link implements AutoCloseable {
        private final ServerSocket listener;
        private final Set<Socket> sockets=new HashSet<>();
        private final AtomicInteger opens=new AtomicInteger(),closed=new AtomicInteger();
        private final Thread acceptor;
        private boolean up=true;
        private volatile int destination;
        private volatile int latencyMs;
        private volatile boolean discardReplies;

        Link(int port) throws IOException {
            destination=port;
            listener=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
            acceptor=Thread.startVirtualThread(() -> {
                while (!listener.isClosed()) {
                    try {
                        var inbound=listener.accept();
                        synchronized (this) {
                            if (!up || sockets.size()>=16) { inbound.close(); continue; }
                            var outbound=new Socket();
                            sockets.add(inbound);
                            sockets.add(outbound);
                            opens.incrementAndGet();
                            Thread.startVirtualThread(() -> bridge(inbound,outbound));
                        }
                    } catch (IOException stopped) { return; }
                }
            });
        }

        int port() { return listener.getLocalPort(); }

        private void bridge(Socket inbound,Socket outbound) {
            try (inbound;outbound) {
                outbound.connect(new InetSocketAddress("127.0.0.1",destination),1500);
                inbound.setTcpNoDelay(true);
                outbound.setTcpNoDelay(true);
                Thread.startVirtualThread(() -> copy(inbound,outbound,false));
                copy(outbound,inbound,true);
            } catch (IOException unavailable) {
                // A failed connect must close the accepted peer as well.
            } finally {
                synchronized (this) {
                    sockets.remove(inbound);
                    sockets.remove(outbound);
                    closed.incrementAndGet();
                }
            }
        }

        private void copy(Socket in,Socket out,boolean reply) {
            try (in;out) {
                byte[] buffer=new byte[16384];
                var source=in.getInputStream();
                var sink=out.getOutputStream();
                for (int n;(n=source.read(buffer))!=-1;) {
                    if (reply && discardReplies) continue;
                    if (latencyMs>0) TimeUnit.MILLISECONDS.sleep(latencyMs);
                    sink.write(buffer,0,n);
                }
            } catch (IOException disconnected) {
                // Both directions terminate on a cut.
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }

        synchronized void down() throws Exception {
            up=false;
            for (var socket:sockets) socket.close();
        }
        synchronized void restore() { up=true; }

        public void close() throws Exception {
            listener.close();
            down();
            acceptor.join(2000);
            assertFalse(acceptor.isAlive());
            await(() -> opens.get()==closed.get());
            System.out.printf("GMIE03B relay opens=%d closes=%d%n",opens.get(),closed.get());
        }
    }

    private static long elapsed(long start) { return (System.nanoTime()-start)/1000000; }

    private static void failed(ReaderChild app,long retries) throws Exception {
        var failure=app.until(0,v -> v.retries()>retries && !v.ready());
        assertEquals("UNAVAILABLE",failure.outcome());
        System.out.printf("GMIE03B fault stage=%s state=%s retries=%d next=%d%n",
                failure.stage(),failure.state(),failure.retries(),failure.next());
    }

    private static void recovered(String name,ReaderChild app,int next,long generation,long start) throws Exception {
        var status=app.ready(next);
        assertTrue(status.generation()>generation);
        assertEquals(0,status.fences());
        System.out.printf("GMIE03B restored=%s ms=%d next=%d gen=%d retries=%d %s%n",
                name,elapsed(start),next,status.generation(),status.retries(),app.stats());
    }

    @Test void networkLossAndRestartAcrossPoolAndBroker() throws Exception {
        var database=System.getenv(FIXTURE+"CONTAINER");
        var label=System.getenv(FIXTURE+"LABEL");
        assertTrue(database.matches("[a-f0-9]{64}") && label.matches("[a-f0-9]{32}"));
        var kafka=docker("ps","-q","--no-trunc","--filter","name=^/gmie-41d-"+label+"-broker$","--filter","label=gmie.fixture="+label);
        assertTrue(kafka.matches("[a-f0-9]{64}"));
        assertEquals(database,docker("ps","-q","--no-trunc","--filter","id="+database,"--filter","label=gmie.fixture="+label));
        assertEquals(ADDRESS,docker("port",kafka,"9192/tcp"));
        assertEquals("127.0.0.1:"+System.getenv(FIXTURE+"PORT"),docker("port",database,"5432/tcp"));
        var feed=new Feed("link-recovery",true);
        var journal=feed.reopen();
        var bars=feed.grant(BARS);
        var root=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.STORED,feed.append(journal,bars,0,root));
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        try (var admin=Admin.create(broker());var producer=offers();
             var pg=new Link(Integer.parseInt(System.getenv(FIXTURE+"PORT")));
             var bootstrap=new Link(Integer.parseInt(System.getenv("GMIE_FIXTURE_BROKER_TLS_PORT")))) {
            var pin=subscribe(admin,feed,CHANGES,0);
            var config=plan(feed,pin);
            String address="127.0.0.1:"+bootstrap.port();
            config.put(PREFIX+"tls.bootstrap",address);
            config.put(PREFIX+"tls.advertised",address+","+ADDRESS);
            config.put(PREFIX+"lease","12s");
            config.put(PREFIX+"retries","20");
            config.put(PREFIX+"budget","120s");
            pg.down();
            bootstrap.down();
            send(producer,pin,0,"change1",false);
            int next=1;
            try (var app=new ReaderChild(config,pg.port())) {
                failed(app,0);
                pg.restore();
                var connecting=app.until(0,v -> v.generation()>0);
                assertFalse(connecting.ready());
                failed(app,connecting.retries());
                assertEquals(0,journal.nextPosition(feed.stream,pin).orElseThrow());
                bootstrap.restore();
                recovered("startup",app,1,connecting.generation(),System.nanoTime());
                var subject=root.claim().revision().logicalId();
                var original=cut(Instant.now());
                var known=journal.history(feed.stream,subject,original);
                assertEquals(2,known.size());
                for (String boundary:List.of("before-admit_owned_mbdc","before-mbdc_reader_lease_at",
                        "after-admit_owned_mbdc","before-mbdc_reader_position")) {
                    var prior=app.ready(next);
                    app.run("ARM "+boundary);
                    boolean admission=boundary.contains("admit");
                    if (admission) send(producer,pin,next,"change1",false);
                    app.until(0,v -> v.paused().equals(boundary));
                    if (!admission) send(producer,pin,next,"change1",false);
                    pg.down();
                    app.run("RESUME");
                    failed(app,prior.retries());
                    int expected=next+(boundary.startsWith("after-")?1:0);
                    assertEquals(expected,journal.nextPosition(feed.stream,pin).orElseThrow());
                    for (int i=1;i<8;i++) send(producer,pin,next+i,"change1",false);
                    next+=8;
                    pg.restore();
                    recovered(boundary,app,next,prior.generation(),System.nanoTime());
                    assertEquals(known,journal.history(feed.stream,subject,original));
                    feed.counts(2,0,next+1);
                }
                // The driver has verified its checkout. Lose only the ensuing server response.
                var ambiguous=app.ready(next);
                app.run("ARM before-admit_owned_mbdc");
                send(producer,pin,next++,"change1",false);
                app.until(0,v -> v.paused().equals("before-admit_owned_mbdc"));
                pg.discardReplies=true;
                app.run("RESUME");
                int durable=next;
                await(() -> journal.nextPosition(feed.stream,pin).orElseThrow()==durable);
                assertEquals(durable-1,app.view(0).next());
                pg.down();
                pg.discardReplies=false;
                failed(app,ambiguous.retries());
                pg.restore();
                recovered("lost-response",app,next,ambiguous.generation(),System.nanoTime());
                assertEquals(known,journal.history(feed.stream,subject,original));
                feed.counts(2,0,next+1);
                pg.latencyMs=8;
                long delayed=System.nanoTime();
                for (int i=0;i<8;i++) send(producer,pin,next++,"change1",false);
                app.ready(next);
                pg.latencyMs=0;
                System.out.println("GMIE03B delayed8msEachWay copies=8 elapsedMs="+elapsed(delayed));
                var before=app.ready(next);
                app.run("ARM after-admit_owned_mbdc");
                for (int i=0;i<16;i++) send(producer,pin,next+i,"change1",false);
                app.until(0,v -> v.paused().equals("after-admit_owned_mbdc"));
                docker("pause",kafka);
                try {
                    app.run("RESUME");
                    failed(app,before.retries());
                    assertEquals(next+1,journal.nextPosition(feed.stream,pin).orElseThrow());
                } finally { docker("unpause",kafka); }
                next+=16;
                recovered("partial",app,next,before.generation(),System.nanoTime());
                var stable=app.ready(next);
                docker("pause",kafka);
                try {
                    pg.down();
                    failed(app,stable.retries());
                    assertFalse(app.view(0).ready());
                    pg.restore();
                    app.until(0,v -> v.generation()>stable.generation() && !v.ready());
                } finally { docker("unpause",kafka); }
                recovered("both",app,next,stable.generation(),System.nanoTime());
                var live=app.ready(next);
                long interrupted=System.nanoTime();
                docker("stop","--time","12",database);
                try {
                    failed(app,live.retries());
                    for (int i=0;i<16;i++) send(producer,pin,next++,"change1",false);
                } finally { docker("start",database); }
                String current=docker("port",database,"5432/tcp");
                assertTrue(current.matches("127[.]0[.]0[.]1:[0-9]+"));
                pg.destination=Integer.parseInt(current.substring(current.indexOf(':')+1));
                recovered("database",app,next,live.generation(),interrupted);
                // One committed duplicate had no client response. Only the delivery ledger counts it.
                assertEquals(next-2,app.view(0).duplicates());
                assertEquals(1,app.view(0).stored());
                feed.counts(2,0,next+1);
                System.out.println("GMIE03B network firstCorrectionCopies="+(next-1));
            }
            config.put(PREFIX+"retries","1");
            pg.down();
            try (var restored=new ReaderChild(config,pg.port())) {
                var exhausted=restored.until(0,v -> v.state().equals("EXHAUSTED"));
                assertFalse(exhausted.ready());
                assertEquals("OUT_OF_SERVICE UNAVAILABLE null null 0",restored.health());
                assertEquals(1,exhausted.retries());
                pg.restore();
                send(producer,pin,next++,"change1",false);
                assertEquals("EXHAUSTED",restored.view(0).state());
                restored.run("STOP");
                restored.run("START");
                restored.ready(next);
                assertEquals("UP AVAILABLE READY false 1",restored.health());
                assertEquals(1,restored.view(0).duplicates());
                feed.counts(2,0,next+1);
                System.out.println("GMIE03B explicitRecovery next="+next+" "+restored.stats());
            }
        }
    }
}

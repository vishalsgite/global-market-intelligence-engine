package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.FIXTURE;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

/** Single private stdin/stdout channel per owned process. No process-name matching or external control port. */
final class ReaderChild implements AutoCloseable {
    private final Process process;
    private final PausableReader container;
    private final DataOutputStream commands;
    private final BlockingQueue<String> replies=new ArrayBlockingQueue<>(8);
    final UUID instance;
    final long pid;
    final String artifact;

    static Map<String,Object> plan(MbdcReplayPostgresTest.Feed feed,BrokerPin... pins) throws Exception {
        var config=properties(feed,pins);
        config.put(PREFIX+"batch","8");
        config.put(PREFIX+"lease","5s");
        config.put(PREFIX+"health-age","3s");
        return config;
    }

    ReaderChild(Map<String,Object> properties) throws Exception {
        this(properties,Integer.parseInt(System.getenv(FIXTURE+"PORT")));
    }

    ReaderChild(Map<String,Object> properties,int port) throws Exception {
        this(properties,port,UUID.fromString(System.getenv(FIXTURE+"MARKER")));
    }

    ReaderChild(Map<String,Object> properties,int port,UUID marker) throws Exception {
        this(properties,port,marker,null);
    }

    ReaderChild(Map<String,Object> properties,int port,UUID marker,PausableReader container) throws Exception {
        this.container=container;
        var jar=Path.of("reader-fixture.jar").toAbsolutePath();
        var hash=MessageDigest.getInstance("SHA-256");
        try (var stream=new java.security.DigestInputStream(Files.newInputStream(jar),hash)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        artifact=HexFormat.of().formatHex(hash.digest());
        instance=UUID.fromString(properties.get(PREFIX+"instance").toString());
        String nonce=UUID.randomUUID().toString();
        var builder=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-Xmx112m","-XX:ActiveProcessorCount=2","-XX:+UseSerialGC","-Dloader.path=target/test-classes/",
                "-Dloader.main="+ReaderProcess.class.getName(),"-cp",jar.toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher",nonce);
        builder.environment().keySet().removeIf(k -> k.startsWith("GMIE_") &&
                !Set.of(FIXTURE+"LABEL",FIXTURE+"MARKER",FIXTURE+"RUNTIME","GMIE_FIXTURE_BROKER_SECRET").contains(k));
        builder.environment().put(FIXTURE+"MARKER",marker.toString());
        if(container!=null) {
            properties=new HashMap<>(properties);
            properties.put(PREFIX+"tls.trust-pem","/run/fixture/ca.pem");
            builder.command(container.create(builder,jar));
        }
        process=builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        pid=process.pid();
        commands=new DataOutputStream(new BufferedOutputStream(process.getOutputStream()));
        Thread.startVirtualThread(() -> {
            try (var lines=process.inputReader()) {
                for (String line;(line=lines.readLine())!=null;) if (!replies.offer(line)) break;
            } catch (IOException ignored) { /* closed by parent */ }
            finally { replies.offer("EOF"); }
        });
        try {
            assertEquals((container==null?pid:1)+" "+nonce+" "+ReaderProcess.artifact(),reply());
            commands.writeShort(properties.size());
            for (var entry:properties.entrySet()) {
                commands.writeUTF(entry.getKey());
                commands.writeUTF(entry.getValue().toString());
            }
            commands.writeInt(port);
            commands.flush();
            assertEquals("STARTED",reply());
            if(container==null) System.out.printf("GMIE03B pid=%d instance=%s jar=%s%n",pid,instance,artifact);
            else System.out.printf("GMIE03C isolated reader container pid=1 instance=%s jar=%s%n",instance,artifact);
        } catch (Throwable t) {
            kill();
            throw t;
        }
    }

    private String reply() throws Exception {
        String value=replies.poll(35,TimeUnit.SECONDS);
        if (value==null || value.equals("EOF") || value.startsWith("FAIL")) throw new AssertionError(pid+" "+value);
        return value;
    }

    private String ask(String message) throws Exception {
        commands.writeUTF(message);
        commands.flush();
        return reply();
    }

    void run(String command) throws Exception { assertEquals("OK",ask(command)); }
    String health() throws Exception { return ask("HEALTH"); }
    String profile() throws Exception { return ask("SUMMARY"); }
    String stats() throws Exception { return ask("STATS"); }

    record View(String state,long generation,long next,boolean ready,long retries,long fences,long stored,
                long duplicates,long excluded,long witnessed,String paused,String stage,String outcome,long backlog) {}
    View view(int slot) throws Exception {
        String[] a=ask("SNAP "+slot).split(" ");
        return new View(a[0],Long.parseLong(a[1]),Long.parseLong(a[2]),Boolean.parseBoolean(a[3]),
                Long.parseLong(a[4]),Long.parseLong(a[5]),Long.parseLong(a[6]),Long.parseLong(a[7]),
                Long.parseLong(a[8]),Long.parseLong(a[9]),a[10],a[11],a[12],Long.parseLong(a[13]));
    }

    View until(int slot,Predicate<View> ok) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(45);
        View v;
        do {
            v=view(slot);
            if (ok.test(v)) return v;
            if (Set.of("FAILED","BLOCKED","EXHAUSTED").contains(v.state())) break;
            TimeUnit.MILLISECONDS.sleep(30);
        } while (System.nanoTime()<deadline);
        throw new AssertionError(pid+" "+v);
    }

    View ready(long offset) throws Exception { return until(0,v -> v.ready && v.next==offset); }

    void beginShutdown() throws Exception {
        commands.writeUTF("SHUTDOWN");
        commands.flush();
        assertEquals("STOPPING",reply());
    }

    void kill() throws Exception {
        assertEquals(pid,process.pid());
        if(container!=null) container.close();
        process.destroyForcibly();
        assertTrue(process.waitFor(15,TimeUnit.SECONDS));
        assertNotEquals(0,process.exitValue());
    }

    public void close() throws Exception {
        try {
            if (process.isAlive()) {
                commands.writeUTF("EXIT");
                commands.flush();
                assertTrue(process.waitFor(35,TimeUnit.SECONDS));
                assertEquals(0,process.exitValue());
            }
        } finally {
            if (process.isAlive()) kill();
            commands.close();
        }
    }
}

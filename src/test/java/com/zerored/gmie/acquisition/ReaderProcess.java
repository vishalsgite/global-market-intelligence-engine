package com.zerored.gmie.acquisition;

import com.zerored.gmie.storage.OperationalConnections;
import com.zerored.gmie.storage.OperationalRepository;
import com.zaxxer.hikari.HikariDataSource;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.sql.DataSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Test classpath only. Loaded against the repackaged Boot archive, with no main-source fault switches. */
public final class ReaderProcess {
    static final String FIXTURE="GMIE_OPS_IT_PRODUCTION_";
    private final AtomicReference<String> barrier=new AtomicReference<>("");
    private final Semaphore permit=new Semaphore(0);
    private volatile String paused="-";
    private final AtomicLong borrows=new AtomicLong(),returns=new AtomicLong(),longest=new AtomicLong();
    private final Set<Integer> backends=ConcurrentHashMap.newKeySet();

    static String artifact() throws Exception {
        try (var input=MbdcReaderSupervisor.class.getResourceAsStream("MbdcReaderSupervisor.class")) {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.readAllBytes()));
        }
    }

    public static void main(String[] args) throws Exception {
        PrintStream control=System.out;
        System.setOut(System.err);
        try (var input=new DataInputStream(new BufferedInputStream(System.in))) {
            if (!System.getenv(FIXTURE+"LABEL").matches("[a-f0-9]{32}") ||
                    !MbdcReaderSupervisor.class.getResource("MbdcReaderSupervisor.class").toString().contains("BOOT-INF/classes"))
                throw new IllegalStateException("Requires packaged fixture");
            control.println(ProcessHandle.current().pid()+" "+args[0]+" "+artifact());
            new ReaderProcess().run(input,control);
        } catch (EOFException disconnected) {
            // Parent gone. Spring closes the supervisor and pool.
        } catch (Throwable failure) {
            for (var error=failure;error!=null;error=error.getCause()) {
                control.println("FAIL "+error.getClass().getSimpleName()+" "+error.getStackTrace()[0]);
            }
            System.exit(1);
        }
    }

    private void run(DataInputStream input,PrintStream out) throws Exception {
        var settings=new HashMap<String,Object>();
        int count=input.readUnsignedShort();
        for (int i=0;i<count;i++) settings.put(input.readUTF(),input.readUTF());
        var source=new PGSimpleDataSource();
        String host=Boolean.getBoolean("gmie.fixture.container")
                ? "gmie-41d-"+System.getenv(FIXTURE+"LABEL")+"-production-contract" : "127.0.0.1";
        source.setServerNames(new String[]{host});
        source.setPortNumbers(new int[]{input.readInt()});
        source.setDatabaseName("gmie_operational");
        source.setUser("gmie_ops_runtime");
        source.setPassword(System.getenv(FIXTURE+"RUNTIME"));
        source.setConnectTimeout(3);
        source.setSocketTimeout(5);
        var limits=new OperationalConnections(2,Duration.ofSeconds(2),Duration.ofMinutes(1));
        try (var sampler=new ReaderProfile();var pool=limits.open(source);var app=new AnnotationConfigApplicationContext()) {
            app.getEnvironment().setActiveProfiles("operational");
            app.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture",settings));
            var repository=OperationalRepository.supervised(observe(pool),UUID.fromString(System.getenv(FIXTURE+"MARKER")));
            app.registerBean(OperationalRepository.class,() -> repository);
            app.registerBean(OperationalQuoteWorker.Credential.class,
                    () -> edition -> Optional.of(System.getenv("GMIE_FIXTURE_BROKER_SECRET")));
            app.register(Class.forName("com.zerored.gmie.operational.OperationalRuntimeConfiguration"));
            app.refresh();
            var readers=app.getBean(MbdcReaderSupervisor.class);
            var health=app.getBean("operationalReadiness",org.springframework.boot.health.contributor.HealthIndicator.class);
            var metrics=new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
            app.getBean("mbdcMetrics",io.micrometer.core.instrument.binder.MeterBinder.class).bindTo(metrics);
            out.println("STARTED");
            while (true) {
                String command=input.readUTF();
                switch(command) {
                    case "EXIT" -> { permit.release(); return; }
                    case "STOP" -> {
                        app.stop();
                        if (pool.getHikariPoolMXBean().getActiveConnections()!=0 || borrows.get()!=returns.get())
                            throw new IllegalStateException("Borrow still outstanding after reader stop");
                    }
                    case "SHUTDOWN" -> {
                        Thread.startVirtualThread(app::stop);
                        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                        while (readers.snapshots().getFirst().state()!=MbdcReaderSupervisor.State.STOPPING) {
                            if (System.nanoTime()>until) throw new TimeoutException();
                            TimeUnit.MILLISECONDS.sleep(5);
                        }
                        out.println("STOPPING");
                        continue;
                    }
                    case "START" -> app.start();
                    case "RESUME" -> permit.release();
                    case "HEALTH" -> {
                        var h=health.health();
                        var details=h.getDetails();
                        var ready=metrics.get("gmie.mbdc.ready").tag("slot","0").gauge().value();
                        out.println(h.getStatus().getCode()+" "+details.get("storage")+" "+details.get("mbdcAcquisition")
                                +" "+details.get("forecastEligible")+" "+(int)ready);
                        continue;
                    }
                    case "PROFILE" -> sampler.start();
                    case "SUMMARY" -> { out.println(sampler.finish()); continue; }
                    case "STATS" -> { out.println(stats(pool)); continue; }
                    default -> {
                        if (command.startsWith("ARM ")) barrier.set(command.substring(4));
                        else if (command.startsWith("SNAP ")) {
                            var s=readers.snapshots().get(Integer.parseInt(command.substring(5)));
                            out.println(s.state()+" "+s.generation()+" "+s.next()+" "+s.ready()+" "+s.retries()
                                    +" "+s.fences()+" "+s.stored()+" "+s.duplicates()+" "+s.excluded()+" "+s.witnessed()
                                    +" "+paused+" "+s.stage()+" "+s.outcome()+" "+s.backlog());
                            continue;
                        } else throw new IllegalArgumentException();
                    }
                }
                out.println("OK");
            }
        }
    }

    private String stats(HikariDataSource pool) {
        var os=ManagementFactory.getPlatformMXBean(com.sun.management.OperatingSystemMXBean.class);
        var threads=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        long before=ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
        System.gc();
        var bean=pool.getHikariPoolMXBean();
        return "cpuMs="+os.getProcessCpuTime()/1000000+" threads="+threads.getThreadCount()
                +" heap="+before+" gcHeap="+ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed()
                +" alloc="+threads.getTotalThreadAllocatedBytes()+" gcMs="+ManagementFactory.getGarbageCollectorMXBeans()
                .stream().mapToLong(java.lang.management.GarbageCollectorMXBean::getCollectionTime).sum()
                +" pool="+bean.getTotalConnections()+" active="+bean.getActiveConnections()+" sessions="+backends.size()
                +" borrowed="+borrows+" returned="+returns+" longestUs="+longest.get()/1000;
    }

    private void gate(String step) throws Exception {
        String expected=barrier.get();
        if (!step.equals(expected) || !barrier.compareAndSet(expected,"")) return;
        paused=step;
        if (!permit.tryAcquire(60,TimeUnit.SECONDS)) throw new java.sql.SQLTimeoutException();
        paused="-";
    }

    private DataSource observe(HikariDataSource pool) {
        return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{DataSource.class},
                (p,m,a) -> {
                    try {
                        long requested=System.nanoTime();
                        var result=m.invoke(pool,a);
                        if (!(result instanceof java.sql.Connection connection)) return result;
                        long start=System.nanoTime();
                        ReaderProfile.record("checkout",requested,start);
                        borrows.incrementAndGet();
                        if (backends.size()<256) backends.add(connection.unwrap(org.postgresql.PGConnection.class).getBackendPID());
                        return Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{java.sql.Connection.class},
                                new java.lang.reflect.InvocationHandler() {
                            String step;
                            long prepared;
                            String query;
                            public Object invoke(Object p,java.lang.reflect.Method m,Object[] a) throws Throwable {
                                try {
                                    if (m.getName().equals("prepareStatement") && !barrier.get().isEmpty()) {
                                        for (String fn:List.of("admit_owned_mbdc","exclude_owned_mbdc","witness_owned_mbdc",
                                                "mbdc_reader_lease_at","mbdc_decision","mbdc_reader_position","mbdc_reader_plan"))
                                            if (((String)a[0]).contains(fn)) {
                                                step=fn;
                                                gate("before-"+step);
                                            }
                                    }
                                    boolean prepare=m.getName().equals("prepareStatement");
                                    long begin=System.nanoTime();
                                    if (prepared!=0 && (prepare || m.getName().equals("close"))) {
                                        ReaderProfile.record(query,prepared,begin);
                                        prepared=0;
                                    }
                                    var value=m.invoke(connection,a);
                                    if (prepare && ReaderProfile.enabled()) {
                                        prepared=System.nanoTime();
                                        query=ReaderProfile.operation((String)a[0]);
                                        ReaderProfile.record("prepare",begin,prepared);
                                    }
                                    if (m.getName().equals("close")) {
                                        returns.incrementAndGet();
                                        longest.accumulateAndGet(System.nanoTime()-start,Math::max);
                                        if (step!=null) gate("after-"+step);
                                    }
                                    return value;
                                } catch (InvocationTargetException ex) { throw ex.getCause(); }
                            }
                        });
                    } catch (InvocationTargetException ex) { throw ex.getCause(); }
                });
    }
}

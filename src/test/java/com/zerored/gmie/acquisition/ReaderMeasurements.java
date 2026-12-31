package com.zerored.gmie.acquisition;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.*;
import javax.sql.DataSource;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;

/** Selector-only recorder. Retain elapsed times and counts, never SQL arguments, credentials or payloads. */
final class ReaderMeasurements {
    /** Count actual driver sessions below the pool, separately from application checkouts. */
    static final class Sessions extends org.postgresql.ds.PGSimpleDataSource {
        private final java.util.concurrent.atomic.AtomicInteger open = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicInteger closed = new java.util.concurrent.atomic.AtomicInteger();

        Sessions(org.postgresql.ds.PGSimpleDataSource fixture) throws Exception {
            initializeFrom(fixture);
        }

        @Override public Connection getConnection(String user, String password) throws java.sql.SQLException {
            var actual = super.getConnection(user,password);
            open.incrementAndGet();
            var returned = new java.util.concurrent.atomic.AtomicBoolean();
            return (Connection)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy,op,args) -> {
                        var result = call(actual,op,args);
                        if ((op.getName().equals("close") || op.getName().equals("abort"))
                                && returned.compareAndSet(false,true)) closed.incrementAndGet();
                        return result;
                    });
        }

        void verifyClosed(int checkouts, boolean pooled) {
            System.out.printf("GMIE03A physicalOpened=%d physicalClosed=%d logical=%d%n",open.get(),closed.get(),checkouts);
            org.junit.jupiter.api.Assertions.assertEquals(open.get(),closed.get());
            org.junit.jupiter.api.Assertions.assertTrue(open.get()>0);
            if (pooled) org.junit.jupiter.api.Assertions.assertTrue(open.get()<checkouts);
            else org.junit.jupiter.api.Assertions.assertEquals(checkouts,open.get());
        }
    }

    int checkouts() { return checkouts; }

    private final Map<String,List<Long>> samples = new TreeMap<>();
    private final List<Long> commits = new ArrayList<>();
    private int checkouts, returns, statements;
    private long checkoutNanos;

    synchronized void add(String label, long elapsed) {
        var points = samples.computeIfAbsent(label, ignored -> new ArrayList<>());
        if (points.size() >= 50000) throw new AssertionError("Observation budget exceeded");
        points.add(elapsed);
    }

    synchronized List<Long> completions() { return List.copyOf(commits); }

    private static Object call(Object target, Method method, Object[] args) throws Throwable {
        try { return method.invoke(target,args); }
        catch (InvocationTargetException e) { throw e.getCause(); }
    }

    DataSource observe(DataSource db) {
        return (DataSource)Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy,m,args) -> {
                    if (!m.getName().equals("getConnection")) return call(db,m,args);
                    long start = System.nanoTime();
                    var connection = (Connection)call(db,m,args);
                    long elapsed = System.nanoTime()-start;
                    synchronized (this) {
                        checkouts++;
                        checkoutNanos += elapsed;
                        add("checkout", elapsed);
                    }
                    return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Connection.class},
                            (unused,op,values) -> {
                                var result = call(connection,op,values);
                                if (op.getName().equals("close")) synchronized (this) { returns++; }
                                if (!op.getName().equals("prepareStatement")) return result;
                                String sql = (String)values[0];
                                String label = "other";
                                for (var key : List.of("current_database","mbdc_reader_plan","mbdc_reader_position",
                                        "mbdc_decision","mbdc_reader_lease_at","witness_owned_mbdc","normalized_history",
                                        "admit_owned_mbdc","exclude_owned_mbdc")) {
                                    if (sql.contains(key)) { label = key; break; }
                                }
                                return timed((PreparedStatement)result,label);
                            });
                });
    }

    private Object timed(PreparedStatement stmt, String label) {
        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{PreparedStatement.class}, (p,m,a) -> {
            if (!m.getName().equals("executeQuery")) return call(stmt,m,a);
            long start = System.nanoTime();
            var value = call(stmt,m,a);
            long now = System.nanoTime();
            synchronized (this) {
                statements++;
                add(label,now-start);
                if (label.equals("admit_owned_mbdc") || label.equals("exclude_owned_mbdc")) commits.add(now);
            }
            return value;
        });
    }

    static Recording start() {
        var recording = new Recording();
        recording.setMaxSize(32L << 20);
        recording.enable("gmie.ReaderStep");
        recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(10));
        recording.enable("jdk.ObjectAllocationSample").with("throttle","80/s");
        recording.enable("jdk.GarbageCollection");
        recording.enable("jdk.ThreadPark").withThreshold(Duration.ofMillis(20)).withoutStackTrace();
        recording.start();
        return recording;
    }

    void finish(Recording recording, Path output) throws Exception {
        recording.stop();
        recording.dump(output);
        var hot = new HashMap<String,Integer>();
        var allocations = new HashMap<String,Long>();
        int offered = 0, empty = 0;
        try (var file = new RecordingFile(output)) {
            while (file.hasMoreEvents()) {
                var event = file.readEvent();
                switch (event.getEventType().getName()) {
                    case "gmie.ReaderStep" -> {
                        String stage = event.getString("operation");
                        add(stage, event.getDuration().toNanos());
                        if (stage.equals("poll")) {
                            int count = event.getInt("count");
                            offered += count;
                            if (count == 0) empty++;
                        }
                    }
                    case "jdk.GarbageCollection" -> add("gc",event.getDuration().toNanos());
                    case "jdk.ThreadPark" -> add("park",event.getDuration().toNanos());
                    case "jdk.ObjectAllocationSample" -> allocations.merge(event.getClass("objectClass").getName(),
                            event.getLong("weight"),Long::sum);
                    case "jdk.ExecutionSample" -> {
                        var stack = event.getStackTrace();
                        if (stack == null || stack.getFrames().isEmpty()) continue;
                        var method = stack.getFrames().getFirst().getMethod();
                        hot.merge(method.getType().getName()+"."+method.getName(),1,Integer::sum);
                    }
                }
            }
        }
        System.out.printf("GMIE03A fetched=%d empty=%d checkouts=%d returns=%d statements=%d checkoutMs=%d%n",
                offered,empty,checkouts,returns,statements,checkoutNanos/1000000);
        System.out.println("GMIE03A cpuSamples="+hot.entrySet().stream().sorted(Map.Entry.<String,Integer>comparingByValue()
                .reversed()).limit(6).toList());
        System.out.println("GMIE03A allocationWeights="+allocations.entrySet().stream()
                .sorted(Map.Entry.<String,Long>comparingByValue().reversed()).limit(5).toList());
        samples.forEach(ReaderMeasurements::print);
        org.junit.jupiter.api.Assertions.assertTrue(offered >= commits.size());
        org.junit.jupiter.api.Assertions.assertEquals(checkouts, returns);
    }

    static void print(String name, List<Long> values) {
        var sorted = values.stream().mapToLong(Long::longValue).sorted().toArray();
        int n = sorted.length;
        System.out.printf(Locale.ROOT,"GMIE03A step=%s n=%d mean=%.3f p50=%.3f p90=%s p95=%s p99=%s max=%.3f%n",
                name,n,Arrays.stream(sorted).average().orElseThrow()/1e6,sorted[(n-1)/2]/1e6,
                percentile(sorted,90,20),percentile(sorted,95,40),percentile(sorted,99,200),sorted[n-1]/1e6);
    }

    private static String percentile(long[] values,int p,int minimum) {
        return values.length < minimum ? "-" : String.format(Locale.ROOT,"%.3f",values[(p*values.length-1)/100]/1e6);
    }
}

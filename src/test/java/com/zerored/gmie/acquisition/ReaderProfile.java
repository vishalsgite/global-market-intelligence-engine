package com.zerored.gmie.acquisition;

import java.nio.file.Files;
import java.util.*;
import jdk.jfr.*;
import jdk.jfr.consumer.RecordingFile;

/** Opt-in, fixed labels only. No statement text, credentials, stack traces or wire content. */
final class ReaderProfile implements AutoCloseable {
    @Name("gmie.JdbcStep")
    @Enabled(false)
    @StackTrace(false)
    static class Step extends Event {
        String operation;
        long nanos;
    }

    private static volatile boolean active;
    private Recording recording;

    static boolean enabled() { return active; }

    static String operation(String sql) {
        if (sql.contains("current_database()")) return "identity";
        for (var name:List.of("mbdc_reader_position","mbdc_reader_plan","mbdc_reader_lease_at",
                "mbdc_decision","admit_owned_mbdc","exclude_owned_mbdc","witness_owned_mbdc"))
            if (sql.contains(name)) return name;
        return "other";
    }

    static void record(String label,long from,long to) {
        if (!active) return;
        var step=new Step();
        step.operation=label;
        step.nanos=to-from;
        step.commit();
    }

    void start() {
        recording=new Recording();
        recording.setMaxSize(16L<<20);
        recording.enable("gmie.ReaderStep").withoutStackTrace();
        recording.enable(Step.class).withoutStackTrace();
        recording.enable("jdk.GCPhasePause").withoutStackTrace();
        recording.start();
        active=true;
    }

    String finish() throws Exception {
        active=false;
        recording.stop();
        var file=Files.createTempFile("gmie-reader-",".jfr");
        try {
            recording.dump(file);
            var totals=new TreeMap<String,LongSummaryStatistics>();
            try (var events=new RecordingFile(file)) {
                while(events.hasMoreEvents()) {
                    var e=events.readEvent();
                    String type=e.getEventType().getName();
                    boolean sql=type.equals("gmie.JdbcStep");
                    boolean kafka=type.equals("gmie.ReaderStep");
                    if (!sql && !kafka && !type.equals("jdk.GCPhasePause")) continue;
                    String key=sql || kafka ? e.getString("operation") : "gc";
                    totals.computeIfAbsent(key,k->new LongSummaryStatistics()).accept(
                            sql?e.getLong("nanos"):e.getDuration().toNanos());
                    if (kafka && key.equals("poll")) totals.computeIfAbsent("records",k->new LongSummaryStatistics())
                            .accept(e.getInt("count"));
                }
            }
            var result=new StringJoiner(" ");
            totals.forEach((k,s) -> result.add(k+"="+s.getCount()+"/"+s.getSum()+"/"+s.getMax()));
            return result.toString();
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Override public void close() {
        active=false;
        if (recording!=null) recording.close();
    }
}

package com.zerored.gmie.acquisition;

import com.zerored.gmie.acquisition.MbdcReaderSettings.Plan;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.integration.MbdcBrokerInput.Status;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.Lease;
import com.zerored.gmie.storage.OperationalRepository;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import org.springframework.context.SmartLifecycle;

/** Manual assignment only. Each long-lived worker owns all client calls except wakeup. */
public final class MbdcReaderSupervisor implements SmartLifecycle {
    public enum State { STARTING, VALIDATING, ACQUIRING, STANDBY, RUNNING, BACKING_OFF, BLOCKED,
        FENCED, EXHAUSTED, FAILED, STOPPING, STOPPED }
    public enum Action { CONTINUE, RETRY, BLOCK, FENCE, STOP }

    public static Action action(Status status) {
        return switch (status) {
            case IDLE, STORED, EXCLUDED -> Action.CONTINUE;
            case ORDER_UNPROVEN, MISSING_PREDECESSOR, UNAVAILABLE -> Action.RETRY;
            case GAP, RETENTION_LOST, SCOPE_CHANGED, CONTRADICTORY, UNAUTHORIZED, UNQUALIFIED -> Action.BLOCK;
            case FENCED -> Action.FENCE;
            case CANCELLED -> Action.STOP;
        };
    }

    /** No identifiers, exception strings, source data or unbounded labels. Times are monotonic elapsed ms. */
    public record Snapshot(State state,Status outcome,String stage,boolean ready,long attempts,long generation,
            long next,long backlog,long stored,long duplicates,long excluded,long witnessed,long rejections,long fences,
            long retries,long pollAgeMs,long progressAgeMs,long unresolvedMs,long recoveryMs,long shutdownMs,
            MbdcBrokerInput.Diagnostic lastFault) { }

    private final OperationalEvidenceJournal journal;
    private final OperationalQuoteWorker.Credential credentials;
    private final MbdcReaderSettings settings;
    private final Clock clock;
    private final List<Worker> workers;
    private volatile boolean running;

    public MbdcReaderSupervisor(OperationalRepository repository, MbdcReaderSettings settings,
                                 OperationalQuoteWorker.Credential credentials, Clock clock) {
        this.settings=Objects.requireNonNull(settings);
        this.credentials=Objects.requireNonNull(credentials);
        this.clock=Objects.requireNonNull(clock);
        if (repository.environment()!=OperationalRepository.Environment.PRODUCTION)
            throw new IllegalArgumentException("MBDC supervision requires an operational installation");
        this.journal=new OperationalEvidenceJournal(repository,clock);
        // Compile every plan before starting any thread or opening any Kafka connection.
        workers=settings.assignments().stream().map(a -> new Worker(a.compile(settings.batch(),settings.work(),
                settings.tls().sourceProvider()))).toList();
    }

    @Override public synchronized void start() {
        if (running) return;
        if (workers.stream().anyMatch(w -> w.thread!=null && w.thread.isAlive()))
            throw new IllegalStateException("Previous reader still stopping");
        running=true;
        for (int i=0;i<workers.size();i++) {
            Worker w=workers.get(i);
            w.terminated=new CompletableFuture<>();
            w.stopping=0;
            w.state=State.STARTING;
            w.thread=Thread.ofPlatform().daemon().name("gmie-mbdc-"+i).start(w);
        }
    }

    @Override public synchronized void stop(Runnable callback) {
        stop();
        // An in-flight JDBC call may outlast our local join budget. Signal Spring only after disposal.
        CompletableFuture.allOf(workers.stream().map(w -> w.terminated).toArray(CompletableFuture[]::new))
                .thenRun(callback);
    }

    @Override public synchronized void stop() {
        running=false;
        long start=System.nanoTime();
        workers.forEach(Worker::cancel);
        for (var w:workers) {
            long left=settings.shutdown().toNanos()-(System.nanoTime()-start);
            if (w.thread!=null && left>0) {
                try { w.thread.join(Duration.ofNanos(left)); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
            }
            if (w.thread!=null && !w.thread.isAlive()) w.state=State.STOPPED;
        }
    }

    /** Slot is a bounded local ordinal. No deployment or subscription identifiers are tags. */
    public void bind(MeterRegistry registry) {
        for (int i=0;i<workers.size();i++) {
            var worker=workers.get(i);
            String slot=Integer.toString(i);
            for (var state:State.values()) {
                Gauge.builder("gmie.mbdc.state",worker,w -> w.state==state ? 1 : 0)
                        .tags("slot",slot,"state",state.name()).register(registry);
            }
            worker.metric(registry,slot,"ready",w -> w.snapshot().ready() ? 1 : 0);
            worker.metric(registry,slot,"generation",w -> w.generation);
            worker.metric(registry,slot,"attempts",w -> w.attempts);
            worker.metric(registry,slot,"offset",w -> w.next);
            worker.metric(registry,slot,"backlog",w -> w.backlog);
            worker.metric(registry,slot,"stored",w -> w.stored);
            worker.metric(registry,slot,"duplicates",w -> w.duplicates);
            worker.metric(registry,slot,"excluded",w -> w.excluded);
            worker.metric(registry,slot,"witnessed",w -> w.witnessed);
            worker.metric(registry,slot,"blocked",w -> w.rejections);
            worker.metric(registry,slot,"fences",w -> w.fences);
            worker.metric(registry,slot,"retries",w -> w.retries);
            worker.metric(registry,slot,"unresolved.ms",w -> age(w.unresolved));
            worker.metric(registry,slot,"poll.age.ms",w -> age(w.lastPoll));
            worker.metric(registry,slot,"progress.age.ms",w -> age(w.lastProgress));
            worker.metric(registry,slot,"recovery.ms",w -> w.recovery);
            worker.metric(registry,slot,"shutdown.ms",w -> w.shutdown);
        }
    }

    @Override public boolean isRunning() { return running; }
    public List<Snapshot> snapshots() { return workers.stream().map(Worker::snapshot).toList(); }

    static long delayMillis(long first,long maximum,int attempt) {
        return Math.min(maximum,first << Math.min(16,attempt-1));
    }

    private static long age(long then) {
        return then==0 ? -1 : TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-then);
    }

    private final class Worker implements Runnable {
        final Plan plan;
        volatile Thread thread;
        volatile CompletableFuture<Void> terminated=CompletableFuture.completedFuture(null);
        volatile State state=State.STOPPED;
        volatile Status outcome;
        volatile MbdcBrokerInput.Diagnostic lastFault;
        volatile String stage="START";
        volatile long attempts,generation,leaseStart,next=-1,backlog=-1,stored,duplicates,excluded,witnessed,
                rejections,fences,retries,lastPoll,lastProgress,unresolved,recovery=-1,stopping,shutdown=-1;
        private MbdcBrokerInput client;
        private int failures;
        private Lease held;

        Worker(Plan plan) { this.plan=plan; }

        void metric(MeterRegistry registry,String slot,String name,java.util.function.ToDoubleFunction<Worker> read) {
            Gauge.builder("gmie.mbdc."+name,this,read).tag("slot",slot).register(registry);
        }

        Snapshot snapshot() {
            long pollAge=age(lastPoll);
            boolean ready=running && state==State.RUNNING && pollAge>=0 && pollAge<settings.healthAge().toMillis()
                    && generation>0 && age(leaseStart)<settings.lease().toMillis();
            return new Snapshot(state,outcome,stage,ready,attempts,generation,next,backlog,stored,duplicates,excluded,
                    witnessed,rejections,fences,retries,pollAge,age(lastProgress),age(unresolved),recovery,shutdown,lastFault);
        }

        synchronized void cancel() {
            if (thread==null) return;
            stopping=System.nanoTime();
            if (thread.isAlive()) state=State.STOPPING;
            if (client!=null) client.cancel();
            LockSupport.unpark(thread);
        }

        private void pause(long millis) {
            long start=System.nanoTime(),left=TimeUnit.MILLISECONDS.toNanos(millis);
            while (running && left>0 && !Thread.currentThread().isInterrupted()) {
                LockSupport.parkNanos(left);
                left=TimeUnit.MILLISECONDS.toNanos(millis)-(System.nanoTime()-start);
            }
        }

        @Override public void run() {
            failures=0;
            unresolved=lastPoll=0;
            try {
                while (running && !Thread.currentThread().isInterrupted()) {
                    Status status;
                    try { status=attempt(); }
                    catch (OperationalEvidenceJournal.Fenced fenced) { status=Status.FENCED; }
                    catch (OperationalRepository.Unavailable unavailable) {
                        status=unavailable.denied() ? Status.UNAUTHORIZED : Status.UNAVAILABLE;
                    }
                    finally { dispose(); }
                    if (!running || status==Status.CANCELLED) break;
                    if (status==null) { // Standby never creates a client or consumes the fault budget.
                        state=State.STANDBY;
                        pause(settings.renew().toMillis());
                        continue;
                    }
                    outcome=status;
                    if (unresolved==0) unresolved=System.nanoTime();
                    if (action(status)==Action.FENCE) { fences++; state=State.FENCED; return; }
                    if (action(status)==Action.BLOCK) { rejections++; state=State.BLOCKED; return; }
                    long cap=delayMillis(settings.backoff().toMillis(),settings.maxBackoff().toMillis(),++failures);
                    long delay=ThreadLocalRandom.current().nextLong(cap/2,cap+1);
                    if (failures>settings.retries() || age(unresolved)+delay>=settings.budget().toMillis()) {
                        state=State.EXHAUSTED;
                        return;
                    }
                    retries++;
                    state=State.BACKING_OFF;
                    pause(delay);
                    if (age(unresolved)>=settings.budget().toMillis()) { state=State.EXHAUSTED; return; }
                }
            } catch (RuntimeException failure) {
                // The diagnostic stage is safe. Library exception messages may contain connection material.
                state=State.FAILED;
            } finally {
                if (!running) {
                    shutdown=age(stopping);
                    state=State.STOPPED;
                }
                terminated.complete(null);
            }
        }

        private Status attempt() {
            long started=System.nanoTime();
            state=State.VALIDATING;
            stage="PLAN";
            var position=journal.readerPosition(plan.stream(),plan.pin());
            if (position.isEmpty() || !plan.control().approved(journal,plan.stream(),plan.pin())) return Status.UNAUTHORIZED;
            next=position.get().next();
            if (!position.get().completePrefix()) return Status.GAP;
            if (!running) return Status.CANCELLED;
            state=State.ACQUIRING;
            stage="ACQUIRE";
            attempts++;
            leaseStart=System.nanoTime();
            var grant=journal.acquire(plan.pin(),settings.instance(),settings.lease());
            if (grant.isEmpty()) return null;
            held=grant.get();
            generation=held.generation();
            if (!running) return Status.CANCELLED;
            stage="CREDENTIAL";
            var credential=credentials.resolve(settings.credentialEdition());
            if (credential.isEmpty()) return Status.UNAUTHORIZED;
            if (!running) return Status.CANCELLED;
            if (age(started)>=settings.startup().toMillis()) return Status.UNAVAILABLE;
            stage="CONNECT";
            var input=MbdcBrokerInput.authenticated(journal.owned(held),plan.stream(),plan.pin(),settings.tls(),
                    settings.principal(),credential.get(),plan.bindings(),plan.mapper(),clock);
            synchronized (this) {
                client=input;
                if (!running) return Status.CANCELLED;
            }
            boolean first=true;
            while (running) {
                if (first && age(started)>=settings.startup().toMillis()) return Status.UNAVAILABLE;
                if (age(leaseStart)>=settings.renew().toMillis()) {
                    stage="RENEW";
                    long now=System.nanoTime();
                    if (!journal.renew(held,settings.lease())) return Status.FENCED;
                    leaseStart=now;
                }
                if (!running) break;
                stage="POLL";
                var result=input.poll(settings.poll(),plan.control());
                var p=input.progress();
                stored+=p.stored();
                duplicates+=p.duplicates();
                excluded+=p.excluded();
                witnessed+=p.witnessed();
                if (p.stored()+p.duplicates()+p.excluded()>0) lastProgress=System.nanoTime();
                next=p.next();
                backlog=next<0 || p.highWater()<0 ? -1 : Math.max(0,p.highWater()-next);
                stage=p.stage();
                outcome=result;
                if (action(result)!=Action.CONTINUE) {
                    if (result!=Status.CANCELLED) lastFault=input.diagnostic();
                    return result;
                }
                if (first && age(started)>=settings.startup().toMillis()) return Status.UNAVAILABLE;
                first=false;
                if (unresolved!=0) recovery=age(unresolved);
                unresolved=0;
                failures=0;
                lastPoll=System.nanoTime();
                state=State.RUNNING;
            }
            return Status.CANCELLED;
        }

        private void dispose() {
            if (state==State.RUNNING) state=State.VALIDATING;
            MbdcBrokerInput closing;
            synchronized (this) {
                closing=client;
                client=null;
            }
            try {
                if (closing!=null) closing.close();
            } finally {
                if (held!=null) {
                    try { journal.release(held); }
                    catch (OperationalRepository.Unavailable lost) { /* Independent database expiry fences this nonce. */ }
                    held=null;
                    generation=0;
                }
            }
        }
    }
}

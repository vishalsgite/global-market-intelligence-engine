package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.integration.IntelligenceWire;
import com.zerored.gmie.storage.OperationalRepository;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

@EnabledIfSystemProperty(named = "gmie.fixture.it", matches = "true")
final class ApprovedIntelligencePostgresTest {
    private static final String FIXTURE = "GMIE_OPS_IT_PRODUCTION_";
    private static final Duration GAP = Duration.ofSeconds(1);
    private static final Duration WIRE = Duration.ofSeconds(2);
    private static final Duration LEASE = Duration.ofSeconds(18);

    @Test
    void approvedOperationalPlanUsesTheWorkersOriginalJournalAndIndependentRights(@TempDir Path temp) throws Exception {
        exercise(temp, () -> {});
    }

    @Test void strictVisibilityAndInclusiveMinimumDecisionUseDifferentBounds() throws Exception {
        var marker=UUID.fromString(System.getenv(FIXTURE+"MARKER"));
        OperationalRepository.migrate(db("migrator",FIXTURE),marker,OperationalRepository.Environment.PRODUCTION);
        var repo=OperationalRepository.open(db("runtime",FIXTURE),marker,OperationalRepository.Environment.PRODUCTION);
        var instrument="GLOBAL_INDEX|Invented 77";
        var route=route(instrument,Duration.ofMinutes(5));
        var live=new AtomicReference<>(new Sample(Instant.now().minusSeconds(1),"101",instrument));
        try(var worker=worker(repo,route,live)) { assertEquals(OperationalQuoteWorker.Result.STORED,worker.poll()); }
        var view=repo.asOf(route,Instant.now()).orElseThrow();
        for(int n:new int[]{-1,0,1,499,500,999,1000})
            assertEquals(n>0,repo.asOf(route,view.visible().plusNanos(n)).isPresent(),"ns from visibility "+n);
        var plan=new Access(UUID.randomUUID(),UUID.randomUUID(),"SERVICE_3",fixtureDigest());
        approve(plan,route,route("GLOBAL_INDEX|Invented 78",Duration.ofMinutes(5)),
                route("GLOBAL_INDEX|Invented 79",Duration.ofMinutes(5)),true,true);
        Instant minimum;
        try(var c=db("migrator",FIXTURE).getConnection();var q=c.prepareStatement(
                "SELECT minimum_cut,sealed_at FROM gmie_operational.intelligence_plan_v2 WHERE plan_id=?")) {
            q.setObject(1,plan.plan());
            try(var r=q.executeQuery()) {
                assertTrue(r.next());
                minimum=r.getTimestamp(1).toInstant();
                assertTrue(minimum.isAfter(r.getTimestamp(2).toInstant()));
            }
        }
        var until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(Instant.now().isBefore(minimum)) {
            assertTrue(System.nanoTime()<until);
            java.util.concurrent.TimeUnit.MILLISECONDS.sleep(10);
        }
        for(int n:new int[]{-1,0,1}) {
            var rows=repo.intelligenceQuotes(plan.plan(),plan.edition(),plan.audience(),hash(plan.token()),minimum.plusNanos(n),1);
            assertEquals(n<0?0:3,rows.size(),"ns from minimum "+n);
        }
    }

    void exercise(Path temp, Runnable pressureReady) throws Exception {
        var marker = UUID.fromString(System.getenv(FIXTURE + "MARKER"));
        OperationalRepository.migrate(db("migrator", FIXTURE), marker, OperationalRepository.Environment.PRODUCTION);
        var repository = OperationalRepository.open(db("runtime", FIXTURE), marker, OperationalRepository.Environment.PRODUCTION);
        assertThrows(IllegalArgumentException.class, () -> new com.zerored.gmie.operational.ApprovedIntelligencePlans(repository,
                Clock.systemUTC(), "duplicate"));
        var source = route("GLOBAL_INDEX|Invented 50", Duration.ofMinutes(10));
        var closed = route("GLOBAL_INDEX|Invented closed", Duration.ofSeconds(18));
        var stale = route("GLOBAL_INDEX|Invented stale", Duration.ofMinutes(10));
        var feature = new Access(UUID.randomUUID(), UUID.randomUUID(), "SERVICE_3", fixtureDigest());
        var constituent = new Access(UUID.randomUUID(), UUID.randomUUID(), "CONSTITUENT_ENGINE", fixtureDigest());
        approve(feature, source, closed, stale, true);
        approve(constituent, source, closed, stale, false);
        assertThrows(AssertionError.class, () -> sql("""
                SET ROLE gmie_ops_authorizer;
                INSERT INTO intelligence_quote_v2(plan_id,edition,audience,cell,route_id,dataset,definition,instrument,
                  basis,unit,calendar,clock_authority,role,fresh_seconds)
                SELECT '%s','%s','SERVICE_3','late-scope',id,dataset,definition,instrument,basis,unit,calendar,clock_authority,'CURRENT_MARKET',60
                FROM route WHERE id='%s'
                """.formatted(feature.plan(), feature.edition(), source)));
        var unknownEdition = UUID.randomUUID();
        var planned = "--gmie-operational.approved-plans=" + feature.binding() + "," + constituent.binding()
                + "," + feature.plan() + ":CONSTITUENT_ENGINE:" + unknownEdition;
        var earlier = Instant.now();
        try (var earlyEnd = worker(repository, closed, new AtomicReference<>(new Sample(Instant.now().minusSeconds(1), "110", "GLOBAL_INDEX|Invented closed")));
                var old = worker(repository, stale, new AtomicReference<>(new Sample(Instant.now().minusSeconds(180), "112", "GLOBAL_INDEX|Invented stale")))) {
            assertEquals(OperationalQuoteWorker.Result.STORED, earlyEnd.poll());
            assertEquals(OperationalQuoteWorker.Result.STALE, old.poll());
        }
        var live = new AtomicReference<>(new Sample(Instant.now().minusSeconds(2), "101", "GLOBAL_INDEX|Invented 50"));
        try (var worker = worker(repository, source, live)) {
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
            permitNextAttempt(source);
            assertEquals(OperationalQuoteWorker.Result.DUPLICATE, worker.poll());
        }
        var firstCut = Instant.now();
        try (var worker = workerAfterExpiry(repository, source, live)) {
            live.set(new Sample(Instant.now().minusSeconds(1), "107", "GLOBAL_INDEX|Invented 50"));
            assertEquals(OperationalQuoteWorker.Result.STORED, worker.poll());
        }
        var changedCut = Instant.now();
        var view = repository.asOf(source, changedCut).orElseThrow();
        try (var restarted = workerAfterExpiry(repository, source, live)) {
            assertEquals(OperationalQuoteWorker.Result.DUPLICATE, restarted.poll());
        }

        var runtime = db("runtime", FIXTURE);
        try (var pool = Boolean.getBoolean("gmie.cost.direct") ? null : MbdcPoolPostgresTest.limits(4).open(runtime)) {
            var reopened = OperationalRepository.open(pool == null ? runtime : pool, marker, OperationalRepository.Environment.PRODUCTION);
            withHttps(reopened, Optional.empty(), temp, (client, port) -> {
                assertEquals(403, get(client, port, constituent.path(1, firstCut), feature.token()).statusCode());
                assertEquals(403, get(client, port, feature.path(3, firstCut), feature.token()).statusCode());
                assertEquals(403, get(client, port, feature.path(1, earlier.minusSeconds(600)), feature.token()).statusCode());
                assertEquals(200,get(client,port,"/actuator/health/readiness",feature.token()).statusCode());
                var first = frame(client, port, feature, firstCut);
                // Independent representative S3 reader. Only synthetic frames and no credential on disk.
                var body = get(client,port,feature.path(1,firstCut),feature.token()).body();
                var received = Instant.now();
                var copy = temp.resolve("receipt.json");
                try (var file = java.nio.channels.FileChannel.open(copy,java.nio.file.StandardOpenOption.CREATE_NEW,
                        java.nio.file.StandardOpenOption.WRITE)) {
                    var bytes = StandardCharsets.UTF_8.encode(body);
                    while (bytes.hasRemaining()) file.write(bytes);
                    file.force(true);
                }
                var durable = Instant.now();
                var parsed = tools.jackson.databind.json.JsonMapper.builder().build().readTree(java.nio.file.Files.readString(copy));
                assertEquals("gmie-intelligence-v2",parsed.path("schema").asString());
                assertEquals("OPERATIONAL",parsed.path("mode").asString());
                assertEquals("SERVICE_3",parsed.path("audience").asString());
                assertEquals("NIFTY",parsed.path("underlying").asString());
                assertEquals(feature.edition().toString(),parsed.path("scope").asString());
                assertEquals("MINUTES:1",parsed.path("horizon").asString());
                assertEquals("DEGRADED",parsed.path("state").asString());
                assertEquals(first.assessmentId(),parsed.path("assessmentId").asString());
                assertEquals(firstCut,Instant.parse(parsed.path("decision").asString()));
                assertFalse(received.isBefore(Instant.parse(parsed.path("generated").asString())));
                assertFalse(durable.isBefore(received));
                var expiry = Instant.parse(parsed.path("expires").asString());
                java.util.function.Predicate<Instant> known = when -> durable.isBefore(when) && when.isBefore(expiry);
                assertFalse(known.test(firstCut));
                assertFalse(known.test(durable));
                assertTrue(known.test(durable.plusNanos(1)));
                assertFalse(known.test(expiry));
                int observed = 0;
                for (var cell : parsed.path("rows")) {
                    if ("permitted-market".equals(cell.path("subject").asString())) {
                        assertEquals("101",cell.path("fields").path("value").asString());
                        assertEquals("INDEX_POINTS",cell.path("fields").path("unit").asString());
                        observed++;
                    } else if ("closed-market".equals(cell.path("subject").asString()) && cell.path("fields").has("value")) {
                        // This second session can still be open at the early cut.
                        assertEquals("110",cell.path("fields").path("value").asString());
                    } else assertFalse(cell.path("fields").has("value"));
                }
                assertEquals(1,observed);
                assertEquals("OPERATIONAL", first.mode());
                assertEquals("101", row(first, "permitted-market").fields().get("value"));
                assertEquals(first.assessmentId(), frame(client, port, feature, firstCut).assessmentId());
                var updated = frame(client, port, feature, changedCut);
                assertEquals("107", row(updated, "permitted-market").fields().get("value"));
                assertEquals(view.revisionId(), row(updated, "permitted-market").evidence().getFirst().revision());
                assertEquals(view.visible(), Instant.parse(row(updated, "permitted-market").evidence().getFirst().committed()));
                assertFalse(row(frame(client, port, constituent, changedCut), "permitted-market").fields().containsKey("value"));
                var closedAt = reopened.accountRoute(closed).orElseThrow().session().until();
                while (Instant.now().isBefore(closedAt)) Thread.sleep(40);
                var now = frame(client, port, feature, Instant.now());
                assertEquals("UNAVAILABLE", row(frame(client, port, feature, earlier), "permitted-market").state());
                assertEquals("SESSION_CLOSED", row(now, "closed-market").state());
                assertFalse(row(now, "closed-market").fields().containsKey("value"));
                assertEquals("STALE", row(now, "stale-market").state());
                assertFalse(row(now, "stale-market").fields().containsKey("value"));

                var afterCorrection = applyEdition(reopened, source, view.source(), "correction", "original", Observation.Change.CORRECTION, "109");
                var revised = row(frame(client, port, feature, afterCorrection), "permitted-market");
                assertEquals("CORRECTED", revised.state());
                assertEquals(view.revisionId(),revised.fields().get("parentRevisionV1"),
                        "Native label " + revised.predecessor() + " cannot be joined to parent ID");
                assertEquals("109", revised.fields().get("value"));
                assertEquals("107", row(frame(client, port, feature, changedCut), "permitted-market").fields().get("value"));
                assertEquals(view.logicalId(),revised.fields().get("logicalObservationV1"));
                var secondCut = applyEdition(reopened, source, view.source(), "second", "correction", Observation.Change.CORRECTION,"110");
                var second = row(frame(client,port,feature,secondCut),"permitted-market");
                assertEquals("110",second.fields().get("value"));
                assertEquals(revised.revision(),second.fields().get("parentRevisionV1"));
                assertEquals("109",row(frame(client,port,feature,afterCorrection),"permitted-market").fields().get("value"));
                var afterWithdrawal = applyEdition(reopened, source, view.source(), "withdrawal", "second", Observation.Change.WITHDRAWAL, null);
                var withdrawn = row(frame(client, port, feature, afterWithdrawal), "permitted-market");
                assertEquals("WITHDRAWN", withdrawn.state());
                assertEquals(second.revision(),withdrawn.fields().get("parentRevisionV1"));
                assertEquals("second",withdrawn.predecessor());
                assertEquals(view.logicalId(),withdrawn.fields().get("logicalObservationV1"));
                assertFalse(withdrawn.fields().containsKey("value"));

                cancellationDuringRead(client,port,feature);
                pressureReady.run();
                measureSameRoute(client, port, reopened, source, live, feature, constituent);
                sql("UPDATE route SET calendar='invented-contradictory-calendar' WHERE id='" + source + "'");
                assertEquals("AUTHORITY_MISMATCH", row(frame(client, port, feature, Instant.now()), "permitted-market").state());
                sql("UPDATE route SET calendar='invented-calendar' WHERE id='" + source + "'");
                sql("UPDATE usage_permission SET revoked_at=clock_timestamp() WHERE route_id='" + source + "'");
                var deniedSource = row(frame(client, port, feature, afterCorrection), "permitted-market");
                assertEquals("SOURCE_UNAVAILABLE", deniedSource.state());
                assertTrue(deniedSource.evidence().isEmpty());
                sql("UPDATE intelligence_recipient_v2 SET revoked_at=clock_timestamp() WHERE plan_id='" + feature.plan() + "'");
                assertEquals(403, get(client, port, feature.path(1, changedCut), feature.token()).statusCode());
                assertEquals(200, get(client, port, constituent.path(1, changedCut), constituent.token()).statusCode());
                sql("UPDATE intelligence_plan_v2 SET revoked_at=clock_timestamp() WHERE plan_id='" + constituent.plan() + "'");
                assertEquals(403, get(client, port, constituent.path(1, changedCut), constituent.token()).statusCode());
            }, "--gmie-operational.intelligence-v2-enabled=true", planned);
            if (pool != null) assertEquals(0, pool.getHikariPoolMXBean().getActiveConnections());
        }
    }

    static Instant applyEdition(OperationalRepository repository, UUID route, Instant source, String edition,
                                        String predecessor, Observation.Change action, String amount) throws Exception {
        permitNextAttempt(route);
        sql("UPDATE lease SET expires_at=clock_timestamp()-interval '1 second' WHERE account_id=(SELECT account_id FROM route WHERE id='" + route + "')");
        var lease = repository.acquire(route, UUID.randomUUID(), LEASE).orElseThrow();
        var dispatch = repository.reserve(lease, GAP, WIRE).orElseThrow();
        var correction = edition(source, edition, predecessor, action, amount);
        sql("""
                SET ROLE gmie_ops_rights;
                INSERT INTO revision_approval VALUES('%s','%s','%s','%s','%s',%s,
                    'invented-independent-edition',clock_timestamp()+interval '1 hour')
                """.formatted(route, correction.source(), edition, predecessor, action, Optional.ofNullable(amount).orElse("NULL")));
        assertEquals(OperationalRepository.Admission.STORED, repository.append(repository.route(route).orElseThrow(), dispatch, correction));
        assertEquals(1, repository.recoverVisibility(route, 16));
        return Instant.now();
    }

    private static void cancellationDuringRead(java.net.http.HttpClient client,int port,Access feature) throws Exception {
        try (var db=db("migrator",FIXTURE).getConnection();var lock=db.createStatement()) {
            db.setAutoCommit(false);
            lock.setQueryTimeout(3);
            try {
                lock.execute("LOCK TABLE gmie_operational.intelligence_plan_v2 IN ACCESS EXCLUSIVE MODE");
                var path=feature.path(1,Instant.now());
                var request=java.net.http.HttpRequest.newBuilder(java.net.URI.create("https://127.0.0.1:"+port+path))
                        .header("Authorization","Bearer "+feature.token()).timeout(Duration.ofSeconds(8)).GET().build();
                var future=client.sendAsync(request,java.net.http.HttpResponse.BodyHandlers.discarding());
                long start=System.nanoTime();
                while (true) {
                    try (var rows=lock.executeQuery("""
                            SELECT EXISTS (SELECT 1 FROM pg_locks WHERE NOT granted
                              AND relation='gmie_operational.intelligence_plan_v2'::regclass
                              AND pg_backend_pid()=ANY(pg_blocking_pids(pid)))
                            """)) {
                        assertTrue(rows.next());
                        if (rows.getBoolean(1)) break;
                    }
                    assertTrue(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(2),"No waiting intelligence read");
                    TimeUnit.MILLISECONDS.sleep(10);
                }
                assertTrue(future.cancel(true));
                // HttpClient may complete the exchange exceptionally before cancelling its wrapper.
                var failure=assertThrows(Exception.class,() -> future.get(2,TimeUnit.SECONDS));
                var cause=failure instanceof java.util.concurrent.ExecutionException ? failure.getCause() : failure;
                assertInstanceOf(java.util.concurrent.CancellationException.class,cause);
                System.out.println("GMIE03B client cancellation="+failure.getClass().getSimpleName()
                        +" cause="+cause.getClass().getSimpleName());
            } finally {
                db.rollback();
            }
        }
    }

    private static void measureSameRoute(java.net.http.HttpClient client, int port, OperationalRepository repository, UUID route,
            AtomicReference<Sample> live, Access feature, Access constituent) throws Exception {
        var before = repository.progress(route).orElseThrow().editions();
        var measurements = new ArrayList<Long>();
        var errors = new AtomicInteger();
        var disclosed = new AtomicInteger();
        var withdrawn = new AtomicInteger();
        var masked = new AtomicInteger();
        var deadline = new AtomicInteger();
        var values = new java.util.concurrent.ConcurrentHashMap<Instant,String>();
        long started = System.nanoTime();
        try (var writer = workerAfterExpiry(repository, route, live); var threads = Executors.newFixedThreadPool(4)) {
            writer.start();
            for (int batch=0; batch<8; batch++) {
                var sample = new Sample(Instant.now().minusSeconds(1), Integer.toString(120+batch), "GLOBAL_INDEX|Invented 50");
                values.put(Instant.ofEpochMilli(sample.source().toEpochMilli()),sample.value());
                live.set(sample);
                var pending = new ArrayList<java.util.concurrent.Future<Long>>();
                for (int request=0; request<8; request++) {
                    var target = request%2==0 ? feature : constituent;
                    pending.add(threads.submit(() -> {
                        long at = System.nanoTime();
                        var cut = Instant.now();
                        var response = get(client, port, target.path(1, cut), target.token());
                        if (response.statusCode()!=200) {
                            System.out.printf("GMIE rejection status=%d audience=%s%n",response.statusCode(),target.audience());
                            errors.incrementAndGet();
                        } else {
                            var frame = IntelligenceWire.decode(response.body().getBytes(StandardCharsets.UTF_8));
                            assertEquals("OPERATIONAL",frame.mode());
                            assertEquals(target.audience(),frame.audience().name());
                            assertEquals(target.edition().toString(),frame.scope());
                            assertEquals(cut,Instant.parse(frame.decision()));
                            assertEquals(IntelligenceWire.State.DEGRADED,frame.state());
                            assertEquals(4,frame.rows().size());
                            assertEquals("UNAVAILABLE",row(frame,"unbound-intelligence-categories").state());
                            for (var cell : List.of("stale-market","closed-market")) {
                                var withheld = row(frame,cell);
                                assertEquals(cell.startsWith("stale") ? "STALE" : "SESSION_CLOSED",withheld.state());
                                assertFalse(withheld.fields().containsKey("value"));
                            }
                            var quote = row(frame,"permitted-market");
                            var proof = quote.evidence().getFirst();
                            assertTrue(Instant.parse(proof.committed()).isBefore(cut));
                            assertTrue(Instant.now().isBefore(Instant.parse(frame.expires())));
                            if ("WITHDRAWN".equals(quote.state())) {
                                assertFalse(quote.fields().containsKey("value"));
                                withdrawn.incrementAndGet();
                            } else {
                                assertEquals("QUALIFIED",quote.state());
                                var expected = values.get(Instant.parse(proof.clocks().get("source")));
                                assertNotNull(expected);
                                if (target == feature) {
                                    assertEquals(expected,quote.fields().get("value"));
                                    assertEquals("INDEX_POINTS",quote.fields().get("unit"));
                                    disclosed.incrementAndGet();
                                    if (System.nanoTime()-at <= TimeUnit.SECONDS.toNanos(1)) deadline.incrementAndGet();
                                } else {
                                    assertFalse(quote.fields().containsKey("value"));
                                    assertEquals("AUTHORIZATION_DENIED",quote.fields().get("valueState"));
                                    masked.incrementAndGet();
                                }
                            }
                        }
                        return System.nanoTime()-at;
                    }));
                }
                for (var item : pending) measurements.add(item.get(12, TimeUnit.SECONDS));
                Thread.sleep(550);
            }
        }
        measurements.sort(Long::compareTo);
        var editions = repository.progress(route).orElseThrow().editions() - before;
        assertTrue(editions>=3, "The same approved route must advance during the measured requests");
        System.out.printf(java.util.Locale.ROOT,
                "GMIE approved requests=%d editions=%d errors=%d wall_ms=%.1f p50_ms=%.1f p95_ms=%.1f p99_ms=%.1f%n",
                measurements.size(), editions, errors.get(), (System.nanoTime()-started)/1e6, measurements.get(31)/1e6,
                measurements.get(60)/1e6, measurements.get(63)/1e6);
        assertEquals(0, errors.get());
        assertEquals(64,disclosed.get()+masked.get()+withdrawn.get());
        assertTrue(disclosed.get()>0 && masked.get()>0);
        System.out.printf(java.util.Locale.ROOT,
                "GMIE cells=256 disclosed=%d masked=%d withdrawn=%d stale=64 closed=64 unavailable=64 decoded_within_1s=%d p90_ms=%.1f%n",
                disclosed.get(),masked.get(),withdrawn.get(),deadline.get(),measurements.get(57)/1e6);
    }

    record Sample(Instant source, String value, String instrument) { }
    record Access(UUID plan, UUID edition, String audience, String token) {
        String binding() { return plan + ":" + audience + ":" + edition; }
        String path(int horizon, Instant decision) {
            return "/v1/operational/" + (audience.equals("SERVICE_3") ? "features" : "constituents")
                    + "/intelligence?schema=gmie-intelligence-v2&plan=" + plan + "&decision=" + decision
                    + "&horizon=" + horizon + "&attempt=verified-operational";
        }
    }

    private static IntelligenceWire.Frame frame(java.net.http.HttpClient client, int port, Access grant, Instant cut) throws Exception {
        var response = get(client, port, grant.path(1, cut), grant.token());
        assertEquals(200, response.statusCode(), response::body);
        return IntelligenceWire.decode(response.body().getBytes(StandardCharsets.UTF_8));
    }

    private static IntelligenceWire.Row row(IntelligenceWire.Frame frame, String cell) {
        return frame.rows().stream().filter(row -> row.subject().equals(cell)).findFirst().orElseThrow();
    }

    static OperationalQuoteWorker worker(OperationalRepository repository, UUID route, AtomicReference<Sample> live) {
        return new OperationalQuoteWorker(repository, new OperationalQuoteWorker.Settings(route, GAP, Duration.ofMillis(400), WIRE, LEASE),
                ignored -> Optional.of("invented-contract-only"), Clock.systemUTC(), (request, timeout, bound, bearer) -> {
                    var sample = live.get();
                    return quote(sample.source(), sample.value(), sample.instrument());
                }, () -> { });
    }

    private static OperationalQuoteWorker workerAfterExpiry(OperationalRepository repository, UUID route, AtomicReference<Sample> live)
            throws Exception {
        permitNextAttempt(route);
        sql("UPDATE lease SET expires_at=clock_timestamp()-interval '1 second' WHERE account_id=(SELECT account_id FROM route WHERE id='" + route + "')");
        return worker(repository, route, live);
    }

    private static void permitNextAttempt(UUID route) throws Exception {
        sql("UPDATE attempt SET dispatched_at=clock_timestamp()-interval '2 seconds' WHERE route_id='" + route + "'");
    }

    static UUID route(String instrument, Duration sessionTime) throws Exception {
        var route = UUID.randomUUID();
        var account = UUID.randomUUID();
        sql("""
                INSERT INTO account_budget VALUES('%1$s',10,100,1000);
                INSERT INTO route VALUES('%2$s','%1$s','global-quote-v3','%3$s','documented-v3','invented-calendar',
                    clock_timestamp()-interval '5 minutes',clock_timestamp()+make_interval(secs=>%4$d),
                    'CASH_INDEX','INDEX_POINTS','invented-source-clock-witness',100);
                SET ROLE gmie_ops_authorizer;
                INSERT INTO owner_approval VALUES('%2$s','invented-owner-approval',clock_timestamp(),clock_timestamp(),
                    clock_timestamp()+interval '1 hour',NULL);
                RESET ROLE;
                SET ROLE gmie_ops_rights;
                INSERT INTO usage_permission VALUES('%2$s','invented-rights-record',clock_timestamp(),clock_timestamp(),
                    clock_timestamp()+interval '1 hour',NULL,true,true,true,true,true,600);
                INSERT INTO credential VALUES('%2$s','edition-1',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL);
                INSERT INTO checkpoint_permission VALUES('%2$s','%5$s',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,600);
                """.formatted(account, route, instrument, sessionTime.toSeconds(), UUID.randomUUID()));
        return route;
    }

    static void approve(Access binding, UUID route, UUID closed, UUID stale, boolean disclose) throws Exception {
        approve(binding,route,closed,stale,disclose,false);
    }

    private static void approve(Access binding, UUID route, UUID closed, UUID stale, boolean disclose,
                                boolean delayedMinimum) throws Exception {
        sql("""
                SET ROLE gmie_ops_authorizer;
                INSERT INTO intelligence_plan_v2(plan_id,edition,audience,policy,authority_ref,horizons,minimum_cut,expires_at)
                VALUES('%1$s','%2$s','%3$s','approved-v2','invented-plan-authority',ARRAY[1],clock_timestamp()+make_interval(secs=>%9$d),clock_timestamp()+interval '1 hour');
                INSERT INTO intelligence_quote_v2(plan_id,edition,audience,cell,route_id,dataset,definition,instrument,
                    basis,unit,calendar,clock_authority,role,fresh_seconds)
                SELECT '%1$s','%2$s','%3$s',CASE id WHEN '%4$s' THEN 'permitted-market' WHEN '%5$s' THEN 'closed-market'
                    ELSE 'stale-market' END,id,dataset,definition,instrument,basis,unit,calendar,clock_authority,'CURRENT_MARKET',60
                  FROM route WHERE id IN ('%4$s','%5$s','%6$s');
                SELECT seal_intelligence_plan('%1$s','%2$s','%3$s');
                RESET ROLE;
                SET ROLE gmie_ops_rights;
                INSERT INTO intelligence_recipient_v2(plan_id,edition,audience,digest,recipient,starts_at,ends_at,disclose_value)
                VALUES('%1$s','%2$s','%3$s','%7$s','invented-recipient',clock_timestamp(),clock_timestamp()+interval '1 hour',%8$s);
                INSERT INTO quote_disclosure
                    SELECT id,'%3$s',clock_timestamp(),clock_timestamp()+interval '1 hour',NULL,true
                    FROM route WHERE id IN ('%4$s','%5$s','%6$s');
                """.formatted(binding.plan(), binding.edition(), binding.audience(), route, closed, stale, hash(binding.token()), disclose, delayedMinimum?1:0));
    }

    private static void sql(String value) throws Exception { admin(value, FIXTURE); }
}

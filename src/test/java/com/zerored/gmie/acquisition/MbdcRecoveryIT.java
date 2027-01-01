package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcFreshCapacityIT.*;
import static com.zerored.gmie.acquisition.MbdcSupervisorPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.fixtureDigest;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.hash;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
@EnabledIfSystemProperty(named="gmie.broker.it",matches="true")
final class MbdcRecoveryIT {
    private static final Duration TTL=Duration.ofMinutes(4);
    private static final String COUNTS="""
            SELECT (SELECT count(*) FROM evidence),(SELECT count(*) FROM normalized_evidence),
              (SELECT count(*) FROM mbdc_position),(SELECT count(*) FROM intelligence_plan_v2),
              (SELECT count(*) FROM flyway_schema_history WHERE success)
            """;
    private static long ms(long start) { return (System.nanoTime()-start)/1000000; }

    private List<UUID> populate(OperationalRepository repo,List<ApprovedIntelligencePostgresTest.Access> plans) throws Exception {
        var ids=new ArrayList<UUID>();
        for(int i=0;i<13;i++) {
            String instrument="GLOBAL_INDEX|Invented "+(50+i);
            var id=ApprovedIntelligencePostgresTest.route(instrument,Duration.ofMinutes(10));
            var sample=new ApprovedIntelligencePostgresTest.Sample(Instant.now().minusSeconds(1),"101",instrument);
            try(var worker=ApprovedIntelligencePostgresTest.worker(repo,id,new AtomicReference<>(sample))) {
                assertEquals(OperationalQuoteWorker.Result.STORED,worker.poll());
            }
            ids.add(id);
        }
        for(var audience:List.of("SERVICE_3","CONSTITUENT_ENGINE")) {
            var grant=new ApprovedIntelligencePostgresTest.Access(UUID.randomUUID(),UUID.randomUUID(),audience,fixtureDigest());
            plans.add(grant);
            ApprovedIntelligencePostgresTest.approve(grant,ids.get(0),ids.get(1),ids.get(2),audience.equals("SERVICE_3"));
        }
        return ids;
    }

    private List<List<PlanQuote>> project(OperationalRepository repository,
            List<ApprovedIntelligencePostgresTest.Access> plans,List<Instant> decisions) throws Exception {
        var frames=new ArrayList<List<PlanQuote>>();
        for(var plan:plans) for(var decision:decisions) {
            var rows=repository.intelligenceQuotes(plan.plan(),plan.edition(),plan.audience(),hash(plan.token()),decision,1);
            assertEquals(3,rows.size());
            var market=rows.stream().filter(q -> q.cell().equals("permitted-market")).findFirst().orElseThrow();
            if(plan.audience().equals("CONSTITUENT_ENGINE")) assertNull(market.amount());
            if(decision.equals(decisions.getLast())) {
                assertEquals("WITHDRAWN",market.state());
                assertNull(market.amount());
            }
            frames.add(rows);
        }
        return frames;
    }

    private static final String PROOF="""
            SELECT revision_id,committed_at,visible_at,pg_xact_commit_timestamp(xmin)
            FROM evidence ORDER BY revision_id
            """;

    private static void refused(RecoveryFixture infra,int port,String query,String reason) throws Exception {
        infra.control(port,"""
                DO $guard$
                BEGIN
                    PERFORM %s;
                    RAISE EXCEPTION 'Unexpected acceptance';
                EXCEPTION WHEN raise_exception THEN
                    IF SQLERRM<>'%s' THEN RAISE; END IF;
                END $guard$
                """.formatted(query.substring("SELECT ".length()),reason));
    }

    @Test void recovery() throws Exception {
        var infra=new RecoveryFixture();
        var feed=new Feed("restore",true);
        var repo=OperationalRepository.open(db("runtime",FIXTURE),feed.installation,Environment.PRODUCTION);
        var journal=feed.reopen();
        var plans=new ArrayList<ApprovedIntelligencePostgresTest.Access>();
        var quotes=populate(repo,plans);
        OperationalEvidenceJournal.BrokerPin pin;
        try(var admin=Admin.create(broker())) { pin=subscribe(admin,feed,TICKS,0); }
        var plan=ReaderChild.plan(feed,pin);
        // Two genuine broker deliveries form one of the three original positions.
        try(var producer=offers();var writer=new ReaderChild(plan)) {
            assertEquals(1,writer.ready(0).generation());
            for(int i=0;i<2;i++) assertEquals(i,producer.send(message(pin,tick(10+i),false)).get(15,TimeUnit.SECONDS).offset());
            writer.ready(2);
            writer.until(0,v -> v.witnessed()==2);
        }
        for(int i=2;i<10;i++) assertTrue(journal.release(journal.acquire(pin,UUID.randomUUID(),TTL).orElseThrow()));
        var held=journal.acquire(pin,UUID.randomUUID(),TTL).orElseThrow();
        assertEquals(10,held.generation());
        for(int p=0;p<2;p++) {
            var extra=feed.grant(TICKS);
            for(int j=0;j<2;j++) {
                var fact=feed.decode(tick(2*p+j),TICKS,j,CLOSE,Optional.empty()).fact().orElseThrow();
                assertEquals(Admission.STORED,feed.append(journal,extra,j,fact));
            }
        }
        assertEquals(4,feed.owners.witness(journal,feed.stream));
        var at=Instant.now();
        var originalQuotes=quotes.stream().map(id -> repo.asOf(id,at).orElseThrow()).toList();
        for(int i=0;i<quotes.size();i++) {
            assertTrue(repo.asOf(quotes.get(i),originalQuotes.get(i).visible()).isEmpty());
            assertEquals(originalQuotes.get(i),repo.asOf(quotes.get(i),originalQuotes.get(i).visible().plusNanos(1)).orElseThrow());
        }
        var originalProof=infra.scalar(5432,PROOF).lines().toList();
        assertEquals(13,originalProof.size());
        String expected=infra.scalar(5432,COUNTS);
        System.out.println("GMIE03C original="+expected);
        infra.refuseBlockedBackup();
        var start=System.nanoTime();
        infra.dump();
        System.out.println("GMIE03C dumpMs="+ms(start));
        start=System.nanoTime();
        infra.physicalBackup();
        System.out.println("GMIE03C baseMs="+ms(start));
        assertTrue(journal.release(held));
        try(var producer=offers();var writer=new ReaderChild(plan)) {
            assertEquals(11,writer.ready(2).generation());
            for(int i=2;i<5;i++) assertEquals(i,producer.send(message(pin,tick(i==3?10:10+i),i==4)).get(15,TimeUnit.SECONDS).offset());
            var advanced=writer.ready(5);
            assertEquals(1,advanced.duplicates());
            assertEquals(1,advanced.excluded());
            writer.until(0,v -> v.witnessed()==1);
        }
        var last=journal.acquire(pin,UUID.randomUUID(),TTL).orElseThrow();
        assertEquals(12,last.generation());
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var original=feed.decode(fixture("bar"),BARS,0,CLOSE.minusSeconds(1),Optional.empty());
        var first=feed.decode(fixture("change1"),CHANGES,0,CLOSE.minusSeconds(1),Optional.of(original));
        var second=feed.decode(fixture("change2"),CHANGES,1,CLOSE,Optional.of(first));
        var subject=original.fact().orElseThrow().claim().revision().logicalId();
        List<Instant> cuts=new ArrayList<>();
        for(var packet:List.of(original,first,second)) {
            var fact=packet.fact().orElseThrow();
            assertEquals(Admission.STORED,feed.append(journal,packet==original?bars:changes,packet==second?1:0,fact));
            cuts.add(Instant.now());
            assertEquals(1,feed.owners.witness(journal,feed.stream));
            var entry=journal.history(feed.stream,subject,cut(Instant.now())).getLast();
            var committed=Instant.parse(infra.scalar(5432,"SELECT to_char(committed_at AT TIME ZONE 'UTC',"+
                    "'YYYY-MM-DD\"T\"HH24:MI:SS.US\"Z\"') FROM normalized_witness WHERE revision='"+entry.revision()+"'"));
            for(var instant:List.of(committed,entry.visible().orElseThrow()))
                for(int n=-1;n<=1;n++) cuts.add(instant.plusNanos(n));
        }
        assertEquals(Admission.DUPLICATE,feed.append(journal,changes,2,first.fact().orElseThrow()));
        var history=cuts.stream().map(c -> journal.history(feed.stream,subject,cut(c))).toList();
        infra.scalar(5432,"UPDATE usage_permission SET revoked_at=clock_timestamp() WHERE route_id='"+quotes.getLast()+"'");
        assertTrue(repo.asOf(quotes.getLast(),at).isEmpty());
        var deleted=quotes.get(11);
        infra.scalar(5432,"UPDATE usage_permission SET revoked_at=clock_timestamp() WHERE route_id='"+deleted+"'");
        assertEquals(1,OperationalRepository.purge(db("janitor",FIXTURE),feed.installation,Environment.PRODUCTION,deleted,16));
        var route=quotes.getFirst();
        var observed=originalQuotes.getFirst().source();
        var quoteCuts=new ArrayList<Instant>();
        for(String name:List.of("corrected","amended","withdrawn")) {
            var previous=repo.asOf(route,Instant.now()).orElseThrow();
            boolean withdraw=name.equals("withdrawn");
            Instant later=ApprovedIntelligencePostgresTest.applyEdition(repo,route,observed,name,previous.edition(),
                    withdraw?Observation.Change.WITHDRAWAL:Observation.Change.CORRECTION,
                    withdraw?null:name.equals("corrected")?"109":"110");
            var view=repo.asOf(route,later).orElseThrow();
            assertEquals(name,view.edition());
            assertEquals(previous.edition(),repo.asOf(route,view.committed()).orElseThrow().edition());
            assertTrue(repo.asOf(route,view.committed().plusNanos(1)).isEmpty());
            assertTrue(repo.asOf(route,view.visible()).isEmpty());
            assertEquals(view,repo.asOf(route,view.visible().plusNanos(1)).orElseThrow());
            for(var boundary:List.of(view.committed(),view.visible()))
                for(int n=-1;n<=1;n++) quoteCuts.add(boundary.plusNanos(n));
            quoteCuts.add(later);
        }
        var quoted=quoteCuts.stream().map(t -> repo.asOf(route,t)).toList();
        assertTrue(quoted.getLast().orElseThrow().amount().isEmpty());
        var challengePin=feed.grant(TICKS);
        var disputed=packet(feed,0,CLOSE);
        var dispute=disputed.claim().revision().logicalId();
        assertEquals(Admission.STORED,feed.append(journal,challengePin,0,disputed));
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        var altered=packet(feed,1,CLOSE,"04:05:19Z","04:05:20Z");
        assertEquals(Admission.CONFLICT,feed.append(journal,challengePin,1,altered));
        var unresolved=feed.grant(TICKS);
        var pending=feed.decode(tick(301),TICKS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        assertEquals(Admission.STORED,feed.append(journal,unresolved,0,pending));
        var beforeRecovery=cut(Instant.now());
        var decisions=List.of(at,quoteCuts.get(6),quoteCuts.get(13),quoteCuts.getLast());
        var output=project(repo,plans,decisions);
        infra.archive(false);
        try(var producer=offers()) {
            for(int i=0;i<5;i++) assertEquals(5+i,producer.send(message(pin,tick(20+i),i==3)).get(15,TimeUnit.SECONDS).offset());
        }
        start=System.nanoTime();
        infra.logical();
        System.out.println("GMIE03C logicalMs="+ms(start));
        assertEquals(expected,infra.scalar(5541,COUNTS));
        var source=feed.installation;
        var manifest="SELECT pg_temp.gmie_manifest('"+source+"')";
        try(var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            assertTrue(OperationalRepository.open(pool,source,Environment.PRODUCTION).storageAvailable());
            refused(infra,5432,manifest,"Not an isolated current installation");
        }
        var fingerprint=infra.control(5432,manifest);
        assertTrue(fingerprint.matches("[0-9a-f]{64}"));
        for(int port=5541;port<=5543;port++) {
            start=System.nanoTime();
            if(port!=5541) infra.recover(port,false);
            long duration=ms(start);
            var ds=infra.source(port,"runtime");
            var reason=infra.scalar(port,"SELECT public.gmie_recovery_state()");
            long exact=infra.scalar(port,PROOF).lines().filter(originalProof::contains).count();
            String snapshot=infra.scalar(port,"SELECT generation FROM mbdc_reader_lease WHERE subscription='"+pin.subscription()+"'")+"|"+exact;
            System.out.printf("GMIE03C port=%d restoreMs=%d state=%s genAndProof=%s%n",port,duration,reason,snapshot);
            assertEquals(port==5541?"IDENTITY_CHANGED":"QUARANTINED",reason);
            assertEquals(switch(port){ case 5541 -> "10|0"; case 5542 -> "10|13"; default -> "12|12"; },snapshot);
            assertTrue(assertThrows(Unavailable.class,() -> OperationalRepository.open(ds,feed.installation,Environment.PRODUCTION)).quarantined());
        }
        for(int port:new int[]{5541,5542,5543}) assertEquals(port==5543?"5":"2",
                infra.scalar(port,"SELECT next_offset FROM mbdc_position WHERE subscription='"+pin.subscription()+"'"));
        assertNotEquals(fingerprint,infra.control(5542,manifest));
        assertEquals(fingerprint,infra.control(5543,manifest));
        var challenge="SELECT pg_temp.gmie_challenge('"+source+"')";
        var target=UUID.randomUUID();
        for(String corrupt:List.of("UPDATE mbdc_position SET next_offset=next_offset+1",
                "DELETE FROM mbdc_delivery WHERE source_offset=0",
                "DELETE FROM mbdc_pending_witness")) {
            infra.control(5543,"BEGIN; "+corrupt+"; "+"""
                    DO $guard$
                    BEGIN
                      PERFORM pg_temp.gmie_manifest('%s');
                      RAISE EXCEPTION 'Invalid state accepted';
                    EXCEPTION WHEN raise_exception THEN
                      IF SQLERRM<>'Incomplete evidence, position or schema' THEN RAISE; END IF;
                    END $guard$;
                    ROLLBACK
                    """.formatted(source));
        }
        infra.scalar(5543,"""
            DO $guard$
            BEGIN
                DELETE FROM mbdc_position;
                RAISE EXCEPTION 'Unsealed checkpoint deletion accepted';
            EXCEPTION WHEN SQLSTATE 'P0R01' THEN NULL;
            END $guard$
            """);
        try(var blocked=new ReaderChild(plan,infra.source(5543,"runtime").getPortNumbers()[0])) {
            assertFalse(blocked.until(0,v -> v.state().equals("BLOCKED")).ready());
            assertEquals("OUT_OF_SERVICE QUARANTINED null false 0",blocked.health());
        }
        var wrong=infra.control(5542,manifest);
        refused(infra,5432,"SELECT pg_temp.gmie_retire('"+source+"','"+target+"','"+wrong+"')","Source or candidate changed");
        String retire="SELECT pg_temp.gmie_retire('"+source+"','"+target+"','"+fingerprint+"')";
        infra.control(5432,"BEGIN; "+retire+"; ROLLBACK");
        assertEquals("ACTIVE",infra.scalar(5432,"SELECT public.gmie_recovery_state()"));
        infra.control(5432,retire);
        var receipt=infra.scalar(5432,"SELECT manifest FROM public.gmie_retirement WHERE installation='"+source+
                "' AND successor='"+target+"' AND pg_xact_commit_timestamp(xmin) IS NOT NULL");
        assertEquals(fingerprint,receipt);
        assertTrue(assertThrows(Unavailable.class,() -> repo.asOf(quotes.getFirst(),at)).quarantined());
        var commit=infra.scalar(5432,"SELECT pg_xact_commit_timestamp(xmin) FROM public.gmie_retirement WHERE installation='"+source+"'");
        String activateTemplate="SELECT pg_temp.gmie_activate('"+source+"','"+target+"','%s','"+receipt+"','"+commit+"')";
        refused(infra,5543,activateTemplate.formatted(infra.control(5543,challenge)),"Unattested recovery");
        infra.archive(true);
        start=System.nanoTime();
        infra.rewindFromSeed();
        System.out.printf("GMIE03C retiredPitrMs=%d timeline=%s%n",ms(start),infra.scalar(5543,"SELECT timeline_id FROM pg_control_checkpoint()"));
        var nonce=UUID.fromString(infra.control(5543,challenge));
        assertEquals(nonce.toString(),infra.control(5543,challenge));
        refused(infra,5543,activateTemplate.formatted(UUID.randomUUID()),"Unattested recovery");
        String activate=activateTemplate.formatted(nonce);
        refused(infra,5543,activate.replace(receipt,wrong),"Unattested recovery");
        for(String revoked:List.of("UPDATE usage_permission SET revoked_at=NULL",
                "UPDATE evidence_permission SET ends_at=ends_at-interval '1 minute'",
                "UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp()")) {
            infra.control(5543,"BEGIN; "+revoked+"; "+"""
                    DO $guard$
                    BEGIN
                      PERFORM %s;
                      RAISE EXCEPTION 'Changed authority accepted';
                    EXCEPTION WHEN raise_exception THEN
                      IF SQLERRM<>'Unattested recovery' THEN RAISE; END IF;
                    END $guard$;
                    ROLLBACK
                    """.formatted(activate.substring("SELECT ".length())));
        }
        infra.control(5543,"BEGIN; "+activate+"; ROLLBACK");
        assertEquals("QUARANTINED",infra.scalar(5543,"SELECT public.gmie_recovery_state()"));
        start=System.nanoTime();
        infra.control(5543,activate);
        System.out.println("GMIE03C activateMs="+ms(start));
        refused(infra,5543,activate,"Not an isolated current installation");
        infra.scalar(5543,"VACUUM (FREEZE, ANALYZE) normalized_evidence; REINDEX TABLE normalized_witness");
        infra.recover(5543,true);
        var recoveredDs=infra.source(5543,"runtime");
        assertTrue(assertThrows(Unavailable.class,() -> OperationalRepository.open(recoveredDs,source,Environment.PRODUCTION)).denied());
        var recovered=OperationalRepository.open(recoveredDs,target,Environment.PRODUCTION);
        var replacement=new OperationalEvidenceJournal(recovered,Clock.systemUTC());
        assertFalse(replacement.renew(held,TTL));
        assertFalse(replacement.renew(last,TTL));
        assertThrows(OperationalEvidenceJournal.Fenced.class,() -> replacement.owned(held).witness(feed.stream));
        assertEquals(OperationalEvidenceJournal.Disposition.CONFLICT,
                replacement.history(feed.stream,dispute,beforeRecovery).getFirst().disposition());
        assertEquals(OperationalEvidenceJournal.Disposition.UNRESOLVED,
                replacement.history(feed.stream,pending.claim().revision().logicalId(),beforeRecovery).getFirst().disposition());
        assertEquals(1,replacement.nextPosition(feed.stream,challengePin).orElseThrow());
        assertTrue(recovered.asOf(deleted,at).isEmpty());
        assertEquals("0|1",infra.scalar(5543,"SELECT (SELECT count(*) FROM evidence WHERE route_id='"+deleted+
                "'),(SELECT count(*) FROM replay_floor WHERE route_id='"+deleted+"')"));
        for(int i=0;i<quoteCuts.size();i++) assertEquals(quoted.get(i),recovered.asOf(route,quoteCuts.get(i)));
        for(int i=0;i<quotes.size()-2;i++) assertEquals(originalQuotes.get(i),recovered.asOf(quotes.get(i),at).orElseThrow());
        assertTrue(recovered.asOf(quotes.getLast(),at).isEmpty());
        for(int i=0;i<cuts.size();i++) assertEquals(history.get(i),replacement.history(feed.stream,subject,cut(cuts.get(i))));
        assertEquals(output,project(recovered,plans,decisions));
        System.out.printf("GMIE03C historicalCuts=%d amendmentCuts=21 quotes=11 revoked=1 deleted=1%n",cuts.size());
        int port=recoveredDs.getPortNumbers()[0];
        start=System.nanoTime();
        try(var child=new ReaderChild(plan,port,target);var producer=offers()) {
            System.out.println("GMIE03C startupMs="+ms(start));
            var current=child.ready(10);
            assertEquals(13,current.generation());
            assertEquals(4,current.stored());
            assertEquals(1,current.excluded());
            child.until(0,v -> v.witnessed()==4);
            System.out.printf("GMIE03C replayReadyMs=%d generation=%d%n",ms(start),current.generation());
            assertEquals(10,producer.send(message(pin,tick(25),false)).get(15,TimeUnit.SECONDS).offset());
            child.ready(11);
            child.until(0,v -> v.witnessed()==5);
        }
        assertEquals(11,replacement.nextPosition(feed.stream,pin).orElseThrow());
        var pendingOwner=replacement.acquire(unresolved,UUID.randomUUID(),TTL).orElseThrow();
        var pendingWork=replacement.owned(pendingOwner);
        assertEquals(1,pendingWork.witness(feed.stream));
        assertEquals(OperationalEvidenceJournal.Disposition.UNRESOLVED,
                replacement.history(feed.stream,pending.claim().revision().logicalId(),beforeRecovery).getFirst().disposition());
        assertTrue(replacement.history(feed.stream,pending.claim().revision().logicalId(),cut(Instant.now()))
                .getFirst().observation().isPresent());
        MbdcSuspendIT.exercise(target,plan,pin,5543,port,11,List.of("original"));
        assertEquals(12,replacement.nextPosition(feed.stream,pin).orElseThrow());
        try(var producer=offers();var admin=Admin.create(broker())) {
            var part=new org.apache.kafka.common.TopicPartition(pin.topic(),pin.partition());
            for(int i=12;i<14;i++) assertEquals(i,producer.send(message(pin,tick(50+i),false)).get(15,TimeUnit.SECONDS).offset());
            var truncate=org.apache.kafka.clients.admin.RecordsToDelete.beforeOffset(13);
            admin.deleteRecords(Map.of(part,truncate)).all().get(15,TimeUnit.SECONDS);
            try(var blocked=new ReaderChild(plan,port,target)) {
                var state=blocked.until(0,v -> v.state().equals("BLOCKED"));
                assertEquals("RETENTION_LOST",state.outcome());
                assertFalse(state.ready());
                assertEquals(12,replacement.nextPosition(feed.stream,pin).orElseThrow());
            }
        }
    }
}

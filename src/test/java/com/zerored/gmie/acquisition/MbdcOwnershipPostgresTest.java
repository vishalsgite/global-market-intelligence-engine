package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.MbdcProductionContractPostgresTest.*;
import static com.zerored.gmie.acquisition.MbdcReplayPostgresTest.*;
import static com.zerored.gmie.acquisition.OperationalQuotePostgresTest.db;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerMarketIdentity;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalEvidenceJournal.Fenced;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@EnabledIfSystemProperty(named="gmie.fixture.it",matches="true")
final class MbdcOwnershipPostgresTest {
    private static final Duration TTL=Duration.ofSeconds(20);

    static void assertPast(java.util.List<OperationalEvidenceJournal.Entry> known,
                           java.util.List<OperationalEvidenceJournal.Entry> replay) {
        assertEquals(known.size()+1,replay.size());
        assertEquals(known,replay.subList(0,known.size()));
        assertEquals(OperationalEvidenceJournal.Disposition.LATER,replay.getLast().disposition());
        assertTrue(replay.getLast().visible().isEmpty());
        assertTrue(replay.getLast().observation().isEmpty());
    }

    static Admission write(Feed feed,OperationalEvidenceJournal writer,BrokerPin pin,long offset,Observation fact) {
        return writer.appendAuthenticatedBroker(feed.stream,fact,pin,offset,
                new BrokerMarketIdentity("KITE",ID,234,CLOSE,feed.binding(pin.topic()).reference()));
    }

    @Test void recoveryBindingIsInstallerOnlyAndUnsealedReadsAndMutationsFailClosed() throws Exception {
        var feed=new Feed("recovery-seal",true);
        var pin=feed.grant(TICKS);
        assertTrue(feed.reopen().acquire(pin,UUID.randomUUID(),TTL).isPresent());
        for(String name:java.util.List.of("runtime","migrator","janitor")) {
            try(var c=db(name,FIXTURE).getConnection();var stmt=c.createStatement();
                var r=stmt.executeQuery("""
                    SELECT public.gmie_recovery_state(),
                      has_table_privilege('public.gmie_continuity','SELECT,INSERT,UPDATE,DELETE,TRUNCATE'),
                      has_table_privilege('public.gmie_candidate','SELECT,INSERT,UPDATE,DELETE,TRUNCATE'),
                      has_table_privilege('public.gmie_retirement','SELECT,INSERT,UPDATE,DELETE,TRUNCATE')
                    """)) {
                assertTrue(r.next());
                assertEquals("ACTIVE",r.getString(1));
                for(int i=2;i<=4;i++) assertFalse(r.getBoolean(i));
            }
        }
        sql("""
            BEGIN;
            DELETE FROM public.gmie_continuity WHERE installation='%s';
            DO $probe$
            BEGIN
                IF public.gmie_recovery_state()<>'QUARANTINED' OR EXISTS(SELECT FROM normalized_access)
                   OR EXISTS(SELECT FROM permissions_now) THEN RAISE EXCEPTION 'Exposed unsealed data'; END IF;
                BEGIN
                    UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription='%s';
                    RAISE EXCEPTION 'Unsealed lease accepted';
                EXCEPTION WHEN SQLSTATE 'P0R01' THEN NULL;
                END;
            END $probe$;
            ROLLBACK
            """.formatted(feed.installation,pin.subscription()));
        assertEquals(0,feed.reopen().nextPosition(feed.stream,pin).orElseThrow());
    }

    @Test void pendingWitnessFollowsRollbackDuplicateAndDeletionWithoutChangingEvidenceTime() throws Exception {
        var feed=new Feed("pending-atomic",true);
        var pin=feed.grant(TICKS);
        var journal=feed.reopen();
        var first=packet(feed,0,CLOSE);
        assertEquals(Admission.STORED,feed.append(journal,pin,0,first));
        assertEquals(Admission.DUPLICATE,feed.append(journal,pin,1,first));
        var gap=cut(Instant.now());
        String probe="""
            DO $probe$
            BEGIN
                IF (SELECT count(*) FROM mbdc_pending_witness WHERE stream_id='%s')<>%d THEN
                    RAISE EXCEPTION 'Wrong worklist cardinality';
                END IF;
            END $probe$;
            """;
        sql(probe.formatted(feed.stream.id(),1)+"""
            BEGIN;
            INSERT INTO normalized_witness
                SELECT stream_id,revision,pg_xact_commit_timestamp(xmin),clock_timestamp()
                FROM normalized_evidence WHERE stream_id='%s';
            """.formatted(feed.stream.id())+probe.formatted(feed.stream.id(),0)+"ROLLBACK;"+
            probe.formatted(feed.stream.id(),1)+"BEGIN; DELETE FROM normalized_evidence WHERE stream_id='"+
            feed.stream.id()+"';"+probe.formatted(feed.stream.id(),0)+"ROLLBACK;");
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        sql(probe.formatted(feed.stream.id(),0));
        var subject=first.claim().revision().logicalId();
        assertEquals(OperationalEvidenceJournal.Disposition.UNRESOLVED,journal.history(feed.stream,subject,gap).getFirst().disposition());
        assertTrue(journal.history(feed.stream,subject,cut(Instant.now())).getFirst().observation().isPresent());
        feed.counts(1,0,2);
    }

    @Test void witnessLimitAppliesOnlyToCurrentPermittedDeliveriesOnThisSubscription() throws Exception {
        var feed=new Feed("pending-scope",true);
        var other=feed.grant(TICKS);
        var pin=feed.grant(TICKS);
        var revoked=feed.grant(TICKS);
        try (var pool=MbdcPoolPostgresTest.limits(2).open(db("runtime",FIXTURE))) {
            var journal=new OperationalEvidenceJournal(com.zerored.gmie.storage.OperationalRepository.supervised(
                    pool,feed.installation),Clock.systemUTC());
            for (int i=0;i<260;i++) {
                var fact=feed.decode(MbdcFreshCapacityIT.tick(i),TICKS,i,CLOSE,Optional.empty()).fact().orElseThrow();
                var target=i==0?other:i==1?revoked:pin;
                assertEquals(Admission.STORED,feed.append(journal,target,i<2?0:i-2,fact));
            }
            sql("""
                    UPDATE mbdc_instrument_scope SET revoked_at=clock_timestamp() WHERE subscription='%s';
                    UPDATE normalized_evidence SET expires_at=clock_timestamp() WHERE stream_id='%s'
                      AND revision=(SELECT revision FROM mbdc_delivery WHERE subscription='%s' AND source_offset=0)
                    """.formatted(revoked.subscription(),feed.stream.id(),pin.subscription()));
            var active=feed.owners.bind(journal,pin);
            assertEquals(256,active.witness(feed.stream));
            assertEquals(1,active.witness(feed.stream));
            assertEquals(0,active.witness(feed.stream));
            assertEquals(0,feed.owners.bind(journal,revoked).witness(feed.stream));
            assertEquals(1,feed.owners.bind(journal,other).witness(feed.stream));
            assertEquals(258,journal.nextPosition(feed.stream,pin).orElseThrow());
            feed.counts(260,0,260);
        }
    }

    @Test void simultaneousClaimThenExpiryFencesEveryMutationAndRelease() throws Exception {
        var feed=new Feed("takeover",true);
        var a=feed.reopen();
        var b=feed.reopen();
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var skip=feed.grant(BARS);
        var exclusion=MbdcInput.exclusionReference("invented-node");
        sql("UPDATE mbdc_instrument_scope SET disposition='EXCLUDED',authority_ref='"+exclusion
                +"' WHERE subscription='"+skip.subscription()+"'");
        var original=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty());
        var bar=original.fact().orElseThrow();
        var child=feed.decode(fixture("change1"),CHANGES,0,CLOSE,Optional.of(original)).fact().orElseThrow();
        var barrier=new CyclicBarrier(2);
        OperationalEvidenceJournal.Lease winner;
        try (var pool=Executors.newFixedThreadPool(2)) {
            var x=pool.submit(() -> { barrier.await(5,TimeUnit.SECONDS); return a.acquire(bars,UUID.randomUUID(),TTL); });
            var y=pool.submit(() -> { barrier.await(5,TimeUnit.SECONDS); return b.acquire(bars,UUID.randomUUID(),TTL); });
            var one=x.get(10,TimeUnit.SECONDS);
            var two=y.get(10,TimeUnit.SECONDS);
            assertNotEquals(one.isPresent(),two.isPresent());
            winner=one.orElseGet(two::orElseThrow);
        }
        assertEquals(1,winner.generation());
        var oldChild=a.acquire(changes,winner.instance(),TTL).orElseThrow();
        var oldSkip=a.acquire(skip,winner.instance(),TTL).orElseThrow();
        var prior=a.owned(winner);
        assertEquals(Admission.STORED,write(feed,prior,bars,0,bar));
        var unresolved=cut(Instant.now());
        assertTrue(a.history(feed.stream,bar.claim().revision().logicalId(),unresolved).getFirst().observation().isEmpty());
        assertThrows(Fenced.class,() -> a.witness(feed.stream));
        assertThrows(Fenced.class,() -> write(feed,a,bars,1,bar));
        sql("UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription IN ('"
                +bars.subscription()+"','"+changes.subscription()+"','"+skip.subscription()+"')");
        var successor=UUID.randomUUID();
        var next=b.acquire(bars,successor,TTL).orElseThrow();
        var patch=b.acquire(changes,successor,TTL).orElseThrow();
        var omit=b.acquire(skip,successor,TTL).orElseThrow();
        var key=new BrokerMarketIdentity("KITE",ID,234,CLOSE,feed.binding(BARS).reference());
        var end=OPEN.plusSeconds(300);
        var decision=key.pinned(b.brokerDecision(feed.stream,skip,key,OPEN,end,exclusion));
        assertEquals(2,next.generation());
        assertFalse(a.renew(winner,TTL));
        assertFalse(a.release(winner));
        assertThrows(Fenced.class,() -> prior.witness(feed.stream));
        assertThrows(Fenced.class,() -> write(feed,prior,bars,0,bar));
        assertThrows(Fenced.class,() -> write(feed,prior,bars,1,bar));
        assertThrows(Fenced.class,() -> write(feed,a.owned(oldChild),changes,0,child));
        assertThrows(Fenced.class,() -> a.owned(oldSkip).excludeBroker(feed.stream,skip,0,decision,OPEN,end,exclusion));
        assertEquals(1,b.nextPosition(feed.stream,bars).orElseThrow());
        assertEquals(0,b.nextPosition(feed.stream,changes).orElseThrow());
        assertEquals(0,b.nextPosition(feed.stream,skip).orElseThrow());
        feed.counts(1,0,1);
        assertEquals(0,b.owned(patch).witness(feed.stream));
        assertEquals(1,b.owned(next).witness(feed.stream));
        assertEquals(Admission.DUPLICATE,write(feed,b.owned(next),bars,1,bar));
        assertEquals(Admission.STORED,write(feed,b.owned(patch),changes,0,child));
        assertEquals(1,b.owned(patch).witness(feed.stream));
        assertTrue(b.owned(omit).excludeBroker(feed.stream,skip,0,decision,OPEN,end,exclusion));
        assertEquals(1,b.nextPosition(feed.stream,skip).orElseThrow());
        assertEquals(2,b.nextPosition(feed.stream,bars).orElseThrow());
        assertEquals(1,b.nextPosition(feed.stream,changes).orElseThrow());
        assertTrue(b.history(feed.stream,bar.claim().revision().logicalId(),unresolved).getFirst().observation().isEmpty());
        var history=b.history(feed.stream,bar.claim().revision().logicalId(),cut(Instant.now()));
        assertEquals(bar.claim().revision(),history.getLast().observation().orElseThrow().claim().predecessor().orElseThrow());
        feed.counts(2,0,3);
        assertTrue(b.release(next));
        var restarted=a.acquire(bars,winner.instance(),TTL).orElseThrow();
        assertEquals(3,restarted.generation());
        assertThrows(Fenced.class,() -> write(feed,b.owned(next),bars,2,bar));
    }

    @Test void expiresInsideTransactionAfterCheckpointRollsBackEntireAdmission() throws Exception {
        var feed=new Feed("expiry-in-write",true);
        var bars=feed.grant(BARS);
        var journal=feed.reopen();
        var bar=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty()).fact().orElseThrow();
        // Advance only this synthetic lease after V4 has written its position. The outer guard must roll it all back.
        sql("""
            CREATE FUNCTION expire_during_progress() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
                UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription=NEW.subscription;
                RETURN NEW;
            END $$;
            CREATE TRIGGER expire_during_progress AFTER INSERT ON mbdc_position FOR EACH ROW
                WHEN (NEW.subscription='%s') EXECUTE FUNCTION expire_during_progress();
            """.formatted(bars.subscription()));
        var lease=journal.acquire(bars,UUID.randomUUID(),TTL).orElseThrow();
        try {
            assertThrows(Fenced.class,() -> write(feed,journal.owned(lease),bars,0,bar));
            feed.counts(0,0,0);
            assertEquals(0,journal.nextPosition(feed.stream,bars).orElseThrow());
        } finally {
            sql("DROP TRIGGER expire_during_progress ON mbdc_position; DROP FUNCTION expire_during_progress()");
        }
        assertEquals(Admission.STORED,write(feed,journal.owned(lease),bars,0,bar));
        feed.counts(1,0,1);
    }

    @Test void generatedOwnershipTransitionsAgainstPostgres() throws Exception {
        var feed=new Feed("ownership-model",true);
        var pin=feed.grant(BARS);
        var random=new SplittableRandom(20261231);
        // Independent single-slot oracle. Force expiry in the fixture instead of relying on scheduling.
        long generation=0;
        int active=-1,granted=0,denied=0;
        long[] token={0,0,0};
        UUID[] nonce={UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID()};
        try (var connection=db("migrator",FIXTURE).getConnection(); var stmt=connection.createStatement()) {
            stmt.execute("SET search_path=gmie_operational,pg_catalog");
            stmt.setQueryTimeout(10);
            for (int group=0;group<96;group++) {
                var block=new StringBuilder("DO $$ BEGIN\n");
                for (int i=0;i<128;i++) {
                    int who=random.nextInt(3),action=random.nextInt(10);
                    var sub="'"+pin.subscription()+"'";
                    if (action==0) {
                        block.append("UPDATE mbdc_reader_lease SET valid_until=clock_timestamp() WHERE subscription=")
                                .append(sub).append(";\n");
                        active=-1;
                    } else if (action<=5) {
                        long expected;
                        boolean claim=action<=3;
                        long proof=claim ? 0 : Math.max(token[who],1);
                        var attempt=claim ? UUID.randomUUID() : nonce[who];
                        if (claim && active<0) {
                            active=who;
                            nonce[who]=attempt;
                            expected=token[who]=++generation;
                        } else if (claim) expected=0;
                        else if (active!=who) expected=-1;
                        else {
                            expected=generation;
                            if (action==5) active=-1;
                        }
                        block.append("IF mbdc_reader_lease_at(").append(sub).append(",").append(sub).append(",'")
                                .append(attempt).append("',").append(proof).append(",").append(action==5 ? 0 : 300000)
                                .append(") IS DISTINCT FROM ").append(expected).append(" THEN RAISE EXCEPTION 'step ")
                                .append(group*128+i).append("'; END IF;\n");
                    } else {
                        boolean valid=active==who;
                        if (valid) granted++; else denied++;
                        block.append("BEGIN PERFORM mbdc_assert_owner(").append(sub).append(",'").append(feed.stream.id())
                                .append("','").append(nonce[who]).append("',").append(token[who]).append(");")
                                .append(valid ? "" : "RAISE EXCEPTION 'stale owner';")
                                .append(" EXCEPTION WHEN SQLSTATE 'P0F01' THEN ")
                                .append(valid ? "RAISE;" : "NULL;").append(" END;\n");
                    }
                }
                stmt.execute(block.append("END $$").toString());
            }
        }
        assertTrue(granted>0 && denied>0);
        System.out.printf("GMIE02C seed=20261231 steps=12288 generations=%d allowed=%d fenced=%d%n",generation,granted,denied);
        feed.counts(0,0,0);
    }

    @Test void firstCorrectionClockBoundariesAcrossFourGenerations() throws Exception {
        var feed=new Feed("correction-clock",true);
        var bars=feed.grant(BARS);
        var changes=feed.grant(CHANGES);
        var root=feed.decode(fixture("bar"),BARS,0,CLOSE,Optional.empty());
        var first=feed.decode(fixture("change1"),CHANGES,0,CLOSE,Optional.of(root));
        var fact=first.fact().orElseThrow();
        var journal=feed.reopen();
        assertEquals(Admission.STORED,feed.append(journal,bars,0,root.fact().orElseThrow()));
        assertEquals(1,feed.owners.witness(journal,feed.stream));
        long offset=0;
        var random=new SplittableRandom(3102);
        for (int round=1;round<=4;round++) {
            var repo=com.zerored.gmie.storage.OperationalRepository.open(db("runtime",FIXTURE),feed.installation,
                    com.zerored.gmie.storage.OperationalRepository.Environment.PRODUCTION);
            var lease=journal.acquire(changes,UUID.randomUUID(),TTL).orElseThrow();
            assertEquals(round,lease.generation());
            if (round==1) {
                assertEquals(Admission.STORED,write(feed,journal.owned(lease),changes,offset++,fact));
                assertEquals(1,journal.owned(lease).witness(feed.stream));
            }
            for (int i=0;i<8;i++) {
                var regressed=new OperationalEvidenceJournal(repo,Clock.fixed(CLOSE.minusNanos(1),ZoneOffset.UTC)).owned(lease);
                assertEquals(Admission.INCOMPATIBLE,write(feed,regressed,changes,offset,fact));
                assertNull(regressed.timing().resample());
                var frozen=new OperationalEvidenceJournal(repo,Clock.fixed(CLOSE,ZoneOffset.UTC)).owned(lease);
                assertEquals(Admission.ORDER_UNPROVEN,write(feed,frozen,changes,offset,fact));
                assertEquals(CLOSE,frozen.timing().qualification());
                assertEquals(CLOSE,frozen.timing().firstSample());
                assertEquals(CLOSE,frozen.timing().resample());
                assertEquals(offset,journal.nextPosition(feed.stream,changes).orElseThrow());
                var later=CLOSE.plusNanos(switch(random.nextInt(3)) {
                    case 0 -> 1;
                    case 1 -> 1000;
                    default -> 1000000;
                });
                // Test clock presents two independently specified samples. Production samples its actual clock.
                var samples=new Clock() {
                    private int calls;
                    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
                    @Override public Clock withZone(ZoneId zone) { throw new UnsupportedOperationException(); }
                    @Override public Instant instant() { return calls++==0 ? CLOSE : later; }
                };
                var advancing=new OperationalEvidenceJournal(repo,samples).owned(lease);
                assertEquals(Admission.DUPLICATE,write(feed,advancing,changes,offset++,fact));
                assertEquals(later,advancing.timing().resample());
                assertEquals(2,samples.calls);
            }
            assertTrue(journal.release(lease));
        }
        assertEquals(33,journal.nextPosition(feed.stream,changes).orElseThrow());
        var subject=fact.claim().revision().logicalId();
        var history=journal.history(feed.stream,subject,cut(Instant.now()));
        assertEquals(2,history.size());
        assertEquals(fact.claim(),history.getLast().observation().orElseThrow().claim());
        feed.counts(2,0,34);
    }
}

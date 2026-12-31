package com.zerored.gmie.verification;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToIntFunction;

public final class OperationalHistoryFixture {
    public static void run(OperationalRepository repository, OperationalCohortFixture.Provision provision, ToIntFunction<UUID> purge)
            throws Exception {
        var context=prepare(repository,provision,"long-normalized-evidence");
        var anchor=context.anchor();
        var stream=context.stream();
        var source=stream.dataset();
        var journal=context.journal();
        var reader=context.reader();
        var initial = VerificationRights.pointer(source, "release", "initial");
        var original = claim(initial, stream, anchor, Optional.empty(), 100);
        assertEquals(OperationalRepository.Admission.STORED, journal.append(stream, original));
        journal.witness(stream);
        var early = VerificationRights.cut(Instant.now());
        var previous = initial;
        for (int index = 1; index <= 32; index++) {
            var next = VerificationRights.pointer(source, "release", "revision-" + index);
            var correction = claim(next, stream, anchor, Optional.of(previous.revision()), 100 + index);
            assertEquals(OperationalRepository.Admission.STORED, journal.append(stream, correction));
            assertEquals(OperationalRepository.Admission.DUPLICATE, journal.append(stream, correction));
            previous = next;
        }
        journal.witness(stream);
        var head = previous;
        var latest = VerificationRights.cut(Instant.now());
        long started = System.nanoTime();
        var qualified = journal.snapshot(() -> reader.readAt(head, latest));
        assertEquals(EventEvidence.Status.AVAILABLE, qualified.status());
        assertEquals(33, qualified.lineage().size());
        assertEquals(EventEvidence.Status.AVAILABLE, reader.readAt(initial, early).status());
        assertTrue(reader.readAt(head, early).knownLater());
        System.out.printf(java.util.Locale.ROOT, "GMIE operational revision_history editions=33 reconstruction_ms=%.1f%n",
                (System.nanoTime() - started) / 1e6);
        provision.sql("UPDATE evidence_permission SET revoked_at=clock_timestamp() WHERE stream_id='" + stream.id() + "'");
        assertEquals(EventEvidence.Status.UNAUTHORIZED, reader.readAt(head, latest).status());
        assertEquals(33, purge.applyAsInt(stream.id()));
        provision.sql("UPDATE evidence_permission SET revoked_at=NULL WHERE stream_id='" + stream.id() + "'");
        assertEquals(OperationalRepository.Admission.REPLAY, journal.append(stream, original));
    }

    private record History(Instant anchor, OperationalEvidenceJournal.Stream stream, OperationalEvidenceJournal journal,
                           EventEvidence.Operational reader) { }

    private static History prepare(OperationalRepository repository, OperationalCohortFixture.Provision provision, String name)
            throws Exception {
        var anchor = Instant.now().minusSeconds(8);
        var source = VerificationRights.dataset(name, Category.ECONOMIC, Capability.PUBLICATION, "fixture-long-economic");
        var rights = new VerificationRights(Clock.systemUTC(), anchor).journal(source, Category.ECONOMIC);
        var stream = new OperationalEvidenceJournal.Stream(UUID.randomUUID(), source, Category.ECONOMIC, Namespace.SYNTHETIC);
        var grant = UUID.randomUUID();
        provision.sql("""
                INSERT INTO evidence_stream VALUES('%s','SYNTHETIC','%s','%s','IN_MEMORY','ECONOMIC','%s','%s','SYNTHETIC');
                SET ROLE gmie_ops_rights;
                INSERT INTO evidence_permission VALUES('%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',
                    NULL,true,true,true,true,3600);
                """.formatted(stream.id(), source.id().provider().name(), source.id().name(), source.definitionVersion(),
                source.entitlementReference(), stream.id(), grant));
        var journal = new OperationalEvidenceJournal(repository, Clock.systemUTC());
        var reader = new EventEvidence.Operational(journal, stream, rights.rights(), rights.temporalPolicies());
        return new History(anchor,stream,journal,reader);
    }

    public static void terminal(OperationalRepository repository, OperationalCohortFixture.Provision provision) throws Exception {
        var context=prepare(repository,provision,"withdrawal-chronology");
        var at=context.anchor();
        var stream=context.stream();
        var journal=context.journal();
        var source=stream.dataset();
        var initial=VerificationRights.pointer(source,"release","original");
        var amended=VerificationRights.pointer(source,"release","amended");
        var removed=VerificationRights.pointer(source,"release","withdrawn");
        var first=claim(initial,stream,at,Optional.empty(),100);
        var change=claim(amended,stream,at,Optional.of(initial.revision()),98);
        var withdrawal=VerificationRights.fact(source,removed,Observation.Role.MACRO_BACKGROUND,Optional.empty(),
                "invented-release",at,Instant.now().minusMillis(10),Observation.Change.WITHDRAWAL,Optional.of(amended.revision()),
                Map.of(Field.SOURCE_REVISION,VerificationRights.stamp(at.plusSeconds(2))));
        assertEquals(Admission.INCOMPATIBLE,journal.append(stream,change));
        assertEquals(Admission.STORED,journal.append(stream,first));
        journal.witness(stream);
        var before=VerificationRights.cut(Instant.now());
        assertEquals(Admission.STORED,journal.append(stream,change));
        journal.witness(stream);
        var middle=VerificationRights.cut(Instant.now());
        assertEquals(Admission.STORED,journal.append(stream,withdrawal));
        journal.witness(stream);
        var after=VerificationRights.cut(Instant.now());
        var reader=context.reader();
        assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(initial,before).status());
        assertTrue(reader.readAt(removed,before).knownLater());
        assertEquals(EventEvidence.Status.SUPERSEDED,reader.readAt(initial,middle).status());
        assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(amended,middle).status());
        assertEquals(EventEvidence.Status.SUPERSEDED,reader.readAt(amended,after).status());
        assertEquals(EventEvidence.Status.WITHDRAWAL,reader.readAt(removed,after).status());
        assertTrue(reader.readAt(removed,after).observation().orElseThrow().value().isEmpty());
        for (var item : java.util.List.of(first,change,withdrawal)) assertEquals(Admission.DUPLICATE,journal.append(stream,item));
        var restore=VerificationRights.pointer(source,"release","unsupported");
        assertEquals(Admission.INCOMPATIBLE,journal.append(stream,claim(restore,stream,at,Optional.of(removed.revision()),110)));
        assertEquals(Admission.INCOMPATIBLE,journal.append(stream,claim(restore,stream,at,Optional.of(amended.revision()),110)));
        assertEquals(EventEvidence.Status.WITHDRAWAL,reader.readAt(removed,VerificationRights.cut(Instant.now())).status());
    }

    public static void pendingAmendment(OperationalRepository repository, OperationalCohortFixture.Provision provision) throws Exception {
        var context=prepare(repository,provision,"fixed-cut");
        var at=context.anchor();
        var stream=context.stream();
        var journal=context.journal();
        var first=VerificationRights.pointer(stream.dataset(),"release","original");
        var next=VerificationRights.pointer(stream.dataset(),"release","amendment");
        var reader=context.reader();
        assertEquals(Admission.STORED,journal.append(stream,claim(first,stream,at,Optional.empty(),100)));
        journal.witness(stream);
        var before=VerificationRights.cut(Instant.now());
        assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(first,before).status());
        assertEquals(Admission.STORED,journal.append(stream,claim(next,stream,at,Optional.of(first.revision()),98)));
        var historicalDuring=reader.readAt(first,before).status();
        var during=VerificationRights.cut(Instant.now());
        var masked=reader.readAt(first,during).status();
        assertEquals(1,journal.witness(stream));
        var after=VerificationRights.cut(Instant.now());
        var replay=reader.readAt(first,during).status();
        System.out.printf("GMIE02A earlierDuring=%s gap=%s gapReplay=%s%n",historicalDuring,masked,replay);
        assertAll(
                () -> assertEquals(EventEvidence.Status.AVAILABLE,historicalDuring),
                () -> assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(first,before).status()),
                () -> assertEquals(EventEvidence.Status.UNRESOLVED,masked),
                () -> assertEquals(masked,replay),
                () -> assertTrue(reader.readAt(next,during).observation().isEmpty()),
                () -> assertEquals(EventEvidence.Status.SUPERSEDED,reader.readAt(first,after).status()),
                () -> assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(next,after).status()));

        var removed=VerificationRights.pointer(stream.dataset(),"release","terminal");
        var withdrawal=VerificationRights.fact(stream.dataset(),removed,Observation.Role.MACRO_BACKGROUND,Optional.empty(),
                "invented-release",at,Instant.now().minusMillis(10),Observation.Change.WITHDRAWAL,Optional.of(next.revision()),
                Map.of(Field.SOURCE_REVISION,VerificationRights.stamp(at.plusSeconds(2))));
        assertEquals(Admission.STORED,journal.append(stream,withdrawal));
        assertEquals(EventEvidence.Status.AVAILABLE,reader.readAt(next,after).status());
        var held=VerificationRights.cut(Instant.now());
        assertEquals(EventEvidence.Status.UNRESOLVED,reader.readAt(next,held).status());
        assertEquals(1,journal.witness(stream));
        assertEquals(EventEvidence.Status.UNRESOLVED,reader.readAt(next,held).status());
        assertEquals(EventEvidence.Status.WITHDRAWAL,reader.readAt(removed,VerificationRights.cut(Instant.now())).status());
    }

    public static void equivalentValues(OperationalRepository repository, OperationalCohortFixture.Provision provision) throws Exception {
        var context=prepare(repository,provision,"decimal-replay");
        var stream=context.stream();
        var initial=VerificationRights.pointer(stream.dataset(),"release","original");
        var first=claim(initial,stream,context.anchor(),Optional.empty(),100);
        var value=(Observation.EconomicValue)first.value().orElseThrow();
        var equivalent=new Observation(first.claim(),first.category(),first.role(),Optional.of(new Observation.EconomicValue(
                value.series(),value.period(),new BigDecimal("100.00"),value.unit())),first.temporal(),first.provenance(),
                first.quality(),first.coverage());
        assertEquals(Admission.STORED,context.journal().append(stream,first));
        assertEquals(Admission.DUPLICATE,context.journal().append(stream,equivalent));
        var changed=new Observation(first.claim(),first.category(),first.role(),Optional.of(new Observation.EconomicValue(
                value.series(),value.period(),value.value(),Observation.Unit.BASIS_POINTS)),first.temporal(),first.provenance(),
                first.quality(),first.coverage());
        assertEquals(Admission.CONFLICT,context.journal().append(stream,changed));
    }

    private static Observation claim(EventEvidence.Pointer pointer, OperationalEvidenceJournal.Stream stream, Instant sourceAt,
                                     Optional<Observation.RevisionRef> previous, long value) {
        return VerificationRights.fact(stream.dataset(), pointer, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue("invented-economic-series", LocalDate.of(2026, 1, 1),
                        BigDecimal.valueOf(value), Observation.Unit.PERCENT)), "invented-release", sourceAt,
                Instant.now().minusMillis(10), previous.isEmpty() ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION,
                previous, previous.isEmpty() ? Map.of() : Map.of(Field.SOURCE_REVISION, VerificationRights.stamp(sourceAt.plusSeconds(1))));
    }
}

package com.zerored.gmie.verification;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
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
        var anchor = Instant.now().minusSeconds(8);
        var source = VerificationRights.dataset("long-normalized-evidence", Category.ECONOMIC, Capability.PUBLICATION, "fixture-long-economic");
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

    private static Observation claim(EventEvidence.Pointer pointer, OperationalEvidenceJournal.Stream stream, Instant sourceAt,
                                     Optional<Observation.RevisionRef> previous, long value) {
        return VerificationRights.fact(stream.dataset(), pointer, Observation.Role.MACRO_BACKGROUND,
                Optional.of(new Observation.EconomicValue("invented-economic-series", LocalDate.of(2026, 1, 1),
                        BigDecimal.valueOf(value), Observation.Unit.PERCENT)), "invented-release", sourceAt,
                Instant.now().minusMillis(10), previous.isEmpty() ? Observation.Change.ORIGINAL : Observation.Change.CORRECTION,
                previous, previous.isEmpty() ? Map.of() : Map.of(Field.SOURCE_REVISION, VerificationRights.stamp(sourceAt.plusSeconds(1))));
    }
}

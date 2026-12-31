package com.zerored.gmie.verification;

import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.Pointer;
import com.zerored.gmie.event.EventEvidence.Status;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.event.EventTaxonomy;
import com.zerored.gmie.event.ReleaseSeries;
import com.zerored.gmie.event.SurpriseEngine;
import com.zerored.gmie.event.SurpriseModel;
import com.zerored.gmie.source.SourceCatalog.Capability;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalEvidenceJournal.Disposition;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.storage.OperationalRepository.Admission;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.function.Executable;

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
        var stream = new OperationalEvidenceJournal.Stream(UUID.randomUUID(), source, Category.ECONOMIC, Namespace.SYNTHETIC);
        var grant = UUID.randomUUID();
        provision.sql("""
                INSERT INTO evidence_stream VALUES('%s','SYNTHETIC','%s','%s','IN_MEMORY','ECONOMIC','%s','%s','SYNTHETIC');
                SET ROLE gmie_ops_rights;
                INSERT INTO evidence_permission VALUES('%s','%s',clock_timestamp(),clock_timestamp()+interval '1 hour',
                    NULL,true,true,true,true,3600);
                """.formatted(stream.id(), source.id().provider().name(), source.id().name(), source.definitionVersion(),
                source.entitlementReference(), stream.id(), grant));
        return history(repository, anchor, stream);
    }

    private static History history(OperationalRepository repository, Instant anchor, OperationalEvidenceJournal.Stream stream) {
        var rights = new VerificationRights(Clock.systemUTC(), anchor).journal(stream.dataset(), Category.ECONOMIC);
        var journal = new OperationalEvidenceJournal(repository, Clock.systemUTC());
        var reader = new EventEvidence.Operational(journal, stream, rights.rights(), rights.temporalPolicies());
        return new History(anchor,stream,journal,reader);
    }

    @FunctionalInterface
    public interface Restart { OperationalRepository reopen() throws Exception; }

    private record Boundary(Instant commit, Instant sampled, Optional<Instant> visible) { }

    // Independent fixture clock oracle. Only runtime journal reads supply evidence to the engines.
    private static Boundary boundary(DataSource owner, UUID stream, Pointer pointer) throws Exception {
        try (var connection = owner.getConnection(); var query = connection.prepareStatement("""
                SELECT pg_xact_commit_timestamp(e.xmin), clock_timestamp(), w.committed_at,
                       w.witnessed_at, pg_xact_commit_timestamp(w.xmin)
                FROM gmie_operational.normalized_evidence e
                LEFT JOIN gmie_operational.normalized_witness w USING (stream_id, revision)
                WHERE e.stream_id=? AND e.revision=?
                """)) {
            query.setQueryTimeout(5);
            query.setObject(1, stream);
            query.setString(2, pointer.revision().revisionId().key());
            try (var row = query.executeQuery()) {
                assertTrue(row.next());
                var commit = row.getObject(1, OffsetDateTime.class).toInstant();
                var sampled = row.getObject(2, OffsetDateTime.class).toInstant();
                var retained = row.getObject(3, OffsetDateTime.class);
                if (retained == null) return new Boundary(commit, sampled, Optional.empty());
                assertEquals(commit, retained.toInstant());
                var witnessed = row.getObject(4, OffsetDateTime.class).toInstant();
                var durable = row.getObject(5, OffsetDateTime.class).toInstant();
                return new Boundary(commit, sampled, Optional.of(durable.isAfter(witnessed) ? durable : witnessed));
            }
        }
    }

    // An uncommitted replacement tuple has an xmin without a commit timestamp.
    // Roll it back after probing the actual SQL reader. This is not an XID aging simulation.
    private static void missingCommit(DataSource owner, UUID stream, Pointer pointer, boolean witness) throws Exception {
        var table = witness ? "normalized_witness" : "normalized_evidence";
        try (var connection = owner.getConnection()) {
            connection.setAutoCommit(false);
            try (var update = connection.prepareStatement("UPDATE gmie_operational." + table
                    + " SET revision=revision WHERE stream_id=? AND revision=?");
                 var query = connection.prepareStatement("""
                         SELECT pg_xact_commit_timestamp(t.xmin),h.disposition,h.visible,h.document
                         FROM gmie_operational.%s t
                         JOIN gmie_operational.normalized_evidence e USING(stream_id,revision)
                         JOIN gmie_operational.evidence_stream s ON s.id=t.stream_id
                         CROSS JOIN LATERAL gmie_operational.normalized_history(s.id,
                             ARRAY[s.family,s.provider,s.dataset,s.route,s.category,s.schema_version,
                                   s.entitlement_ref,s.namespace]::text[],e.subject,clock_timestamp()) h
                         WHERE t.stream_id=? AND t.revision=? AND h.revision=t.revision
                         """.formatted(table))) {
                for (var statement : List.of(update,query)) {
                    statement.setObject(1,stream);
                    statement.setString(2,pointer.revision().revisionId().key());
                }
                assertEquals(1,update.executeUpdate());
                try (var row=query.executeQuery()) {
                    assertTrue(row.next());
                    assertNull(row.getObject(1));
                    assertEquals("UNRESOLVED",row.getString(2));
                    assertNull(row.getObject(3));
                    assertNull(row.getString(4));
                    assertFalse(row.next());
                }
            } finally {
                connection.rollback();
            }
        }
    }

    public static void visibility(OperationalRepository repository, OperationalCohortFixture.Provision provision,
                                  DataSource owner, Restart restart) throws Exception {
        var context = prepare(repository, provision, "normalized-visibility");
        var stream = context.stream();
        var source = stream.dataset();
        var at = context.anchor();
        var first = VerificationRights.pointer(source, "release", "original");
        var next = VerificationRights.pointer(source, "release", "correction");
        var revised = VerificationRights.pointer(source, "release", "second-correction");
        var removed = VerificationRights.pointer(source, "release", "withdrawal");
        var editions = List.of(claim(first, stream, at, Optional.empty(), 100),
                claim(next, stream, at, Optional.of(first.revision()), 98),
                claim(revised, stream, at, Optional.of(next.revision()), 99),
                VerificationRights.fact(source, removed, Observation.Role.MACRO_BACKGROUND, Optional.empty(),
                        "invented-release", at, Instant.now().minusMillis(10), Observation.Change.WITHDRAWAL,
                        Optional.of(revised.revision()), Map.of(Field.SOURCE_REVISION, VerificationRights.stamp(at.plusSeconds(2)))));
        var probes = new ArrayList<Probe>();
        for (int i = 0; i < editions.size(); i++) {
            var inputs = List.of(first, next, revised, removed).subList(0, i + 1);
            assertEquals(Admission.STORED, context.journal().append(stream, editions.get(i)));
            missingCommit(owner,stream.id(),inputs.getLast(),false);
            var before = boundary(owner, stream.id(), inputs.getLast());
            assertTrue(before.visible().isEmpty());
            var commit = before.commit();
            assertTrue(before.sampled().isAfter(commit.plusNanos(1)));
            var pending = new LinkedHashMap<Instant, View>();
            for (var cut : List.of(commit.minusNanos(1), commit, commit.plusNanos(1), before.sampled())) {
                pending.put(cut, assess(context, inputs, cut));
            }
            assertEquals(1, context.journal().witness(stream));
            missingCommit(owner,stream.id(),inputs.getLast(),true);
            var after = boundary(owner, stream.id(), inputs.getLast());
            assertEquals(commit, after.commit());
            var visible = after.visible().orElseThrow();
            assertTrue(visible.isAfter(before.sampled()));
            var cuts = new ArrayList<>(pending.keySet());
            cuts.addAll(List.of(visible.minusNanos(1), visible, visible.plusNanos(1)));
            for (var cut : cuts) {
                var expected = !cut.isAfter(commit) ? Disposition.LATER
                        : !cut.isAfter(visible) ? Disposition.UNRESOLVED : Disposition.VISIBLE;
                probes.add(new Probe(inputs, editions.get(i).claim().change(), cut, expected, visible,
                        Optional.ofNullable(pending.get(cut)), assess(context, inputs, cut)));
            }
            System.out.printf("GMIE-02A-R01 action=%s commit=%s gap=%s visible=%s%n",
                    editions.get(i).claim().change(), commit, before.sampled(), visible);
        }
        var recovered = history(restart.reopen(), at, stream);
        assertAll("GMIE-02A-R01", probes.stream().map(probe -> (Executable) () -> probe.verify(recovered)));
    }

    private record View(OperationalEvidenceJournal.Entry entry, List<EventEvidence.Read> reads,
                        EventModel.Assessment events, SurpriseModel.Assessment surprise) {
        @Override public String toString() {
            return "entry=" + entry.disposition() + " visible=" + entry.visible() + " reads="
                    + reads.stream().map(EventEvidence.Read::status).toList() + " gaps="
                    + events.withheld().stream().map(EventModel.EvidenceGap::status).toList()
                    + " knownLater=" + events.knownLater().size() + " actual=" + surprise.actual().reason();
        }
    }

    private static View assess(History context, List<Pointer> inputs, Instant at) {
        var period = LocalDate.of(2026, 1, 1);
        var coordinates = new EventModel.Coordinates("invented-office", "IN", "output",
                EventTaxonomy.Kind.OTHER_INDIAN_RELEASE, "invented-release", "national", Optional.of(period));
        var measure = new EventModel.Measurement("invented-economic-series", Optional.of(period), "all-india",
                "as-published", Optional.empty(), Observation.Unit.PERCENT);
        var definition = new EventModel.Definition(coordinates, EventTaxonomy.Field.OUTPUT, "output",
                EventTaxonomy.Stage.ANNOUNCED, Optional.of(measure), Optional.empty(), EventModel.Scope.INDIA_WIDE,
                Optional.empty(), List.of());
        var key = new ReleaseSeries.Key(coordinates, period, new ReleaseSeries.Definition(measure.series(),
                definition.field(), definition.component(), "output-level", measure.geography(), "national", Optional.empty(),
                ReleaseSeries.Unit.PERCENT_LEVEL, measure.baseYear(), ReleaseSeries.Adjustment.UNADJUSTED,
                ReleaseSeries.Frequency.MONTHLY, measure.basis(), "invented-method"));
        var authority = new EventModel.Authority(context.stream().dataset().id(), coordinates.issuer(),
                coordinates.jurisdiction(), coordinates.kind(), definition.field(), Optional.of(measure.series()));
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1),
                Set.of(GmieProperties.ResearchWindow.ONE_TRADING_DAY), null, null);
        var events = new EventEngine(settings, new EventModel.Policy("visibility-events", 4,
                inputs.stream().collect(Collectors.toMap(Pointer::revision, ignored -> definition)), Map.of(),
                Set.of(authority), Set.of(), List.of(), List.of()), List.of(context.reader()));
        var surprise = new SurpriseEngine(events, new SurpriseModel.Policy("visibility-release", inputs,
                inputs.stream().collect(Collectors.toMap(Pointer::revision, ignored -> key)), List.of(),
                Duration.ZERO, Duration.ofHours(1)), List.of());
        var cut = VerificationRights.cut(at);
        var horizon = new EventModel.Forecast(1);
        var target = inputs.getLast().revision();
        return context.journal().snapshot(() -> {
            var entry = context.journal().history(context.stream(), target.logicalId(), cut).stream()
                    .filter(row -> target.revisionId().key().equals(row.revision())).findFirst().orElseThrow();
            return new View(entry, inputs.stream().map(input -> context.reader().readAt(input, cut)).toList(),
                    events.evaluate(new EventModel.Request(cut, Optional.empty(), horizon, inputs)),
                    surprise.evaluate(new SurpriseModel.Request(key, cut, horizon, Optional.empty(), Optional.empty(), Optional.empty())));
        });
    }

    private record Probe(List<Pointer> inputs, Observation.Change action, Instant cut, Disposition expected,
                         Instant visible, Optional<View> pending, View witnessed) {
        void verify(History recovered) {
            var replay = assess(recovered, inputs, cut);
            var visibleAt = expected == Disposition.VISIBLE ? Optional.of(visible) : Optional.<Instant>empty();
            assertAll(action + " at " + cut + " expected " + expected,
                    () -> pending.ifPresent(before -> assertEquals(before, witnessed, "Witness changed a fixed cut")),
                    () -> assertEquals(witnessed, replay, "Restart changed a fixed cut"),
                    () -> assertEquals(expected, witnessed.entry().disposition()),
                    () -> assertEquals(visibleAt, witnessed.entry().visible()),
                    () -> assertEquals(visibleAt, witnessed.reads().getLast().journalVisibleAt()),
                    () -> assertEquals(expected == Disposition.VISIBLE, witnessed.entry().observation().isPresent()),
                    () -> assertEquals(visibleAt, witnessed.entry().observation().map(fact -> fact.temporal().clocks()
                            .get(Field.CONSUMER_DURABLE).bounds().orElseThrow().latest())),
                    this::verifyAssessments);
        }

        private void verifyAssessments() {
            int last = inputs.size() - 1;
            int head = expected == Disposition.VISIBLE ? last : expected == Disposition.LATER ? last - 1 : -1;
            boolean withdrawn = expected == Disposition.VISIBLE && action == Observation.Change.WITHDRAWAL;
            var gaps = new HashSet<EventModel.EvidenceGap>();
            for (int i = 0; i <= last; i++) {
                var input = inputs.get(i);
                var read = witnessed.reads().get(i);
                var status = expected == Disposition.UNRESOLVED ? Status.UNRESOLVED
                        : i == head ? (withdrawn ? Status.WITHDRAWAL : Status.AVAILABLE)
                        : i == last ? Status.TEMPORAL : Status.SUPERSEDED;
                assertEquals(status, read.status());
                assertEquals(status == Status.TEMPORAL, read.knownLater());
                assertEquals(i == head, read.observation().isPresent());
                assertEquals(i == head, read.journalVisibleAt().isPresent());
                if (i != head) gaps.add(new EventModel.EvidenceGap(input, status));
            }
            var events = witnessed.events();
            assertEquals(cut, events.cut().decisionAt());
            assertEquals(gaps.size(), events.withheld().size());
            assertEquals(gaps, Set.copyOf(events.withheld()));
            assertEquals(expected == Disposition.LATER ? Set.of(inputs.getLast().revision()) : Set.of(), events.knownLater());
            assertEquals(head < 0 ? 0 : 1, events.events().size());
            if (head >= 0) {
                assertEquals(1, events.events().getFirst().components().size());
                var component = events.events().getFirst().components().getFirst();
                assertEquals(withdrawn ? EventModel.ComponentState.WITHDRAWN : EventModel.ComponentState.AGREED, component.state());
                assertEquals(List.of(inputs.get(head).revision()), component.claims().stream().map(EventModel.Contributor::revision).toList());
            }
            var surprise = witnessed.surprise();
            assertEquals(events.cut(), surprise.cut());
            if (head < 0 || withdrawn) {
                assertEquals(SurpriseModel.Case.C_ACTUAL_UNAVAILABLE, surprise.outcome());
                assertEquals(withdrawn ? SurpriseModel.Reason.WITHDRAWN : expected == Disposition.LATER
                        ? SurpriseModel.Reason.UNPROVEN_TIME : SurpriseModel.Reason.AMBIGUOUS, surprise.actual().reason());
                assertTrue(surprise.actual().value().isEmpty());
            } else {
                assertEquals(SurpriseModel.Case.B_ACTUAL_ONLY, surprise.outcome());
                var actual = surprise.actual().value().orElseThrow();
                assertEquals(inputs.get(head).revision(), actual.edition());
                assertEquals(events.events().getFirst().revision(), actual.eventRevision());
                assertEquals(0, BigDecimal.valueOf(List.of(100,98,99).get(head)).compareTo(actual.value()));
            }
            assertTrue(surprise.initialSurprise().value().isEmpty());
            assertTrue(surprise.revisionSurprise().value().isEmpty());
        }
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

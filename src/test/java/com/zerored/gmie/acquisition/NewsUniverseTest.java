package com.zerored.gmie.acquisition;

import static com.zerored.gmie.constituent.ConstituentAuthority.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Stamp;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Inventory, grant and clock evidence is entirely invented. The fixed rights clock bounds later simulation cuts. */
public class NewsUniverseTest {
    private static final Instant T = Instant.parse("2026-01-02T10:00:00Z");
    private static final SourceCatalog.Dataset PUBLISHER = new SourceCatalog.Dataset(new SourceCatalog.DatasetId(
            new SourceCatalog.ProviderId(SourceCatalog.Family.SYNTHETIC, "invented-news"), "event-memory-news-directory"),
            Route.IN_MEMORY, Set.of(SourceCatalog.Capability.PUBLICATION), Set.of(Category.PUBLICATION),
            SourceCatalog.Qualification.QUALIFIED, SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, "fixture-right");

    private enum Case { STANDARD, INCOMPLETE, DUPLICATE_KEY, AMBIGUOUS_LISTING, WRONG_SECURITY, CORRECTED }

    public static NewsUniverse universe(Instant decision) {
        return NewsUniverse.plan(planner(decision, null, Case.STANDARD), cut(decision)).orElseThrow();
    }

    public static NewsUniverse replacement(Instant decision, Instant effective) {
        return NewsUniverse.plan(planner(decision, effective, Case.STANDARD), cut(decision)).orElseThrow();
    }

    @Test
    void wholeCohortIsSortedIndependentOfBatchSizeAndDoesNotAcceptSubstitution() {
        var universe = universe(T);
        var expected = IntStream.rangeClosed(1, 50).mapToObj(NewsUniverseTest::key).toList();
        assertEquals(expected, universe.keys());
        assertEquals(50, universe.instruments().stream().map(ProviderRequest.NewsInstrument::company).distinct().count());
        assertEquals(Optional.of(new CompanyId("invented-aurora")), universe.company(key(11)));
        assertTrue(universe.company(key(51)).isEmpty());
        for (int size : List.of(1, 20, 30)) {
            var page = universe.page(size, 2, 10, T).orElseThrow();
            assertEquals(expected, page.stream().flatMap(r -> r.keys().stream()).toList());
            assertEquals((50 + size - 1) / size, page.size());
            assertTrue(page.stream().allMatch(r -> r.page() == 2 && r.pageSize() == 10 && r.instrumentCount() <= size));
            assertEquals(50 % size == 0 ? size : 50 % size, page.getLast().instrumentCount());
        }
        var forged = new ProviderRequest.NewsInstrument(new CompanyId("issuer-2"), isin(1));
        assertThrows(IllegalArgumentException.class, () -> ProviderRequest.pinnedNews(universe, List.of(forged), 1, 5));
        assertThrows(IllegalArgumentException.class, () -> universe.page(31, 1, 10, T));
        assertThrows(IllegalArgumentException.class, () -> universe.page(20, 0, 10, T));
    }

    @Test
    void halfOpenReconstitutionInvalidatesEvenUnchangedBatchesAndKeepsPublicationSeparate() {
        var switchAt = T.plusSeconds(10);
        var planner = planner(T, switchAt, Case.STANDARD);
        var before = NewsUniverse.plan(planner, cut(T)).orElseThrow();
        var second = before.page(30, 1, 5, T).orElseThrow().getLast();
        assertFalse(second.keys().contains(key(1)));
        assertTrue(second.permitsAcquisitionAt(switchAt.minusNanos(1)));
        assertFalse(second.permitsAcquisitionAt(switchAt));
        assertTrue(before.page(30, 2, 5, switchAt).isEmpty());
        var after = NewsUniverse.plan(planner, cut(switchAt)).orElseThrow();
        assertFalse(after.keys().contains(key(1)));
        assertTrue(after.keys().contains(key(51)));
        assertNotEquals(before.edition(), after.edition());
        assertEquals(before.edition(), NewsUniverse.plan(planner, cut(T.plusSeconds(1))).orElseThrow().edition());
        var then = after.interpret(key(51), T, cut(switchAt)).orElseThrow().decisions().getFirst();
        assertEquals(MembershipStatus.NON_MEMBER, then.atOccurrence());
        assertEquals(MembershipStatus.MEMBER, then.atDecision());
        assertEquals(ConstituentPlan.Treatment.WITHHELD, then.treatment());
        assertTrue(after.interpret(key(51), switchAt.plusNanos(1), cut(switchAt)).isEmpty());
        var sector = after.interpret(key(11), T, cut(switchAt)).orElseThrow().decisions().getFirst().sectors();
        assertEquals(ConstituentPlan.State.QUALIFIED, sector.state());
        assertEquals("illustrative", sector.assignments().getFirst().definition().taxon().sector());
    }

    @Test
    void sameMembersWithNewlyKnownAuthorityCannotInheritOlderPageApproval() {
        var planner = planner(T, null, Case.CORRECTED);
        var original = NewsUniverse.plan(planner, cut(T)).orElseThrow();
        var first = original.page(20, 1, 5, T).orElseThrow().getFirst();
        var now = T.plusSeconds(11);
        var corrected = NewsUniverse.plan(planner, cut(now)).orElseThrow();
        assertEquals(original.keys(), corrected.keys());
        assertNotEquals(original.edition(), corrected.edition());
        assertEquals("roster-v2", corrected.version());
        assertFalse(first.permitsAcquisitionAt(now));
        assertEquals(original.edition(), NewsUniverse.plan(planner, cut(T)).orElseThrow().edition());
    }

    @Test
    void publicationAloneCannotAuthorizeDispatchBeforeConsumerKnowledge() {
        var planner = planner(T, null, Case.STANDARD);
        var durable = T.minusSeconds(60);
        assertTrue(NewsUniverse.plan(planner, cut(durable.minusNanos(1))).isEmpty());
        assertTrue(NewsUniverse.plan(planner, cut(durable)).isEmpty());
        var approved = NewsUniverse.plan(planner, cut(durable.plusNanos(1))).orElseThrow();
        assertFalse(approved.current(durable));
        assertTrue(approved.current(T));
    }

    @Test
    void incompleteRosterAndAmbiguousOrUnlistedSecuritiesNeverBecomeAFullPlan() {
        for (var problem : List.of(Case.INCOMPLETE, Case.DUPLICATE_KEY, Case.AMBIGUOUS_LISTING, Case.WRONG_SECURITY)) {
            assertTrue(NewsUniverse.plan(planner(T, null, problem), cut(T)).isEmpty(), problem.name());
        }
    }

    private static String isin(int i) { return String.format(Locale.ROOT, "XY%010d", i); }
    private static String key(int i) { return "NSE_EQ|" + isin(i); }
    private static Cut cut(Instant at) {
        return new Cut(at, at, TemporalEvidence.Mode.SYNTHETIC, TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
    }

    private static ConstituentPlanner planner(Instant at, Instant replacement, Case scenario) {
        var covered = new Window(at.minusSeconds(86400), at.plusSeconds(86400));
        var facts = new ArrayList<Observation>();
        var streams = new ArrayList<Stream>();
        var members = new ArrayList<MembershipRow>();
        var cohort = new HashSet<CompanyId>();
        var initial = at.minusSeconds(60);
        for (int i = 51; i >= 1; i--) {
            var company = new CompanyId(i == 11 ? "invented-aurora" : "issuer-" + i);
            cohort.add(company);
            var share = Optional.of("share-" + i);
            if (replacement != null && (i == 1 || i == 51)) {
                members.add(new MembershipRow(company, share, i == 1, new Window(covered.from(), replacement)));
                members.add(new MembershipRow(company, share, i == 51, new Window(replacement, covered.until())));
            } else {
                members.add(new MembershipRow(company, share, i <= 50 && (scenario != Case.INCOMPLETE || i != 50), covered));
            }
            var listings = new ArrayList<>(List.of(new Listing("main", "NSE", covered)));
            if (scenario == Case.AMBIGUOUS_LISTING && i == 4) listings.add(new Listing("other", "NSE", covered));
            var security = new Security(scenario == Case.WRONG_SECURITY && i == 4 ? "unrelated" : share.orElseThrow(),
                    Optional.of(isin(scenario == Case.DUPLICATE_KEY && i == 4 ? 5 : i)), covered, listings);
            var entity = new Entity(company, EntityKind.LEGAL_COMPANY, covered, List.of(security));
            streams.add(stream(entity, initial, facts));
            if (i == 11) {
                var taxon = new Taxon("illustrative", Optional.empty());
                streams.add(stream(new Taxonomy("taxonomy", "v1", Set.of(taxon)), initial, facts));
                streams.add(stream(new SectorAssignment("sector", company, "taxonomy", "v1",
                        taxon, Classification.PRIMARY, covered), initial, facts));
            }
        }
        var complete = Completeness.COMPLETE_DECLARED_FIXTURE_COHORT;
        var manifest = new Membership("roster-v1", covered, complete, cohort, members);
        var original = publish(manifest, initial, Optional.empty(), facts);
        var editions = new ArrayList<>(List.of(original));
        if (scenario == Case.CORRECTED) {
            var corrected = new Membership("roster-v2", covered, complete, cohort, members);
            editions.add(publish(corrected, at.plusSeconds(10), Optional.of(original.pointer().revision()), facts));
        }
        streams.add(new Stream(manifest.kind(), manifest.subject(), editions));

        var authority = new Entitlement.Evidence("fixture", "v1", "reviewed");
        var grants = List.of(Entitlement.Operation.FINGERPRINT, Entitlement.Operation.RESEARCH, Entitlement.Operation.DERIVE)
                .stream().map(op -> new Entitlement.Grant(op.name(), 1, new Entitlement.Scope(PUBLISHER.id(), Route.IN_MEMORY,
                        "PUBLICATION", Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                        op, PUBLISHER.entitlementReference()), Entitlement.Effect.ALLOW, covered.from(), covered.from(),
                        covered.until(), authority, List.of())).toList();
        var clock = Clock.fixed(at.plusSeconds(43200), ZoneOffset.UTC);
        var rights = new Entitlement(clock, Set.of(authority), grants);
        var reader = new EventEvidence.Memory(PUBLISHER, Category.PUBLICATION, rights,
                Map.of(Observation.Role.PUBLICATION_REFERENCE, new Eligibility.RolePolicy(Duration.ZERO, Optional.empty())), facts);
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1), Set.of(), null, null);
        var registry = new Registry("directory-v1", PUBLISHER.id(), streams);
        return new ConstituentPlanner(settings, registry, Optional.of(reader));
    }

    private static Stream stream(Definition definition, Instant known, List<Observation> facts) {
        return new Stream(definition.kind(), definition.subject(), List.of(publish(definition, known, Optional.empty(), facts)));
    }

    private static Edition publish(Definition definition, Instant durable, Optional<Observation.RevisionRef> previous,
                                   List<Observation> facts) {
        var subject = sourceSubject(definition.kind(), definition.subject());
        var revision = new Observation.RevisionRef(new ObservationIdentity.Scope(PUBLISHER.id(), ObservationIdentity.Namespace.SYNTHETIC),
                subject, previous.isPresent() ? "replacement" : "initial");
        var stamps = new EnumMap<Field, Stamp>(Field.class);
        for (var field : List.of(Field.FIRST_OBSERVED, Field.RECEIPT, Field.FIRST_KNOWN, Field.AVAILABILITY, Field.QUALIFICATION)) {
            stamps.put(field, Stamp.exact(durable.minusSeconds(1), TemporalEvidence.Origin.SYNTHETIC, "fixture-known"));
        }
        stamps.put(Field.CONSUMER_DURABLE, Stamp.exact(durable, TemporalEvidence.Origin.SYNTHETIC, "fixture-durable"));
        var published = Stamp.exact(durable.minusSeconds(2), TemporalEvidence.Origin.SYNTHETIC, "fixture-publication");
        stamps.put(Field.SOURCE_PUBLICATION, published);
        if (previous.isPresent()) stamps.put(Field.SOURCE_REVISION, published);
        var claim = new Observation.Claim(revision, previous.isPresent() ? Observation.Change.CORRECTION : Observation.Change.ORIGINAL,
                previous, "invented");
        var provenance = new Observation.Provenance(Route.IN_MEMORY, Optional.of("fixture-authority"), PUBLISHER.definitionVersion(),
                "invented", Optional.empty());
        facts.add(new Observation(claim, Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                Optional.of(new Observation.PublicationReference(definition.reference())),
                new TemporalEvidence(stamps, Optional.empty(), Optional.empty()), Optional.of(provenance),
                new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED));
        return new Edition(new EventEvidence.Pointer(revision, Category.PUBLICATION, Optional.empty()), Optional.of(definition));
    }
}

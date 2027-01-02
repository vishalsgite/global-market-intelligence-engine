package com.zerored.gmie;

import static com.zerored.gmie.SyntheticFixtures.*;
import static com.zerored.gmie.constituent.ConstituentAuthority.*;
import static com.zerored.gmie.constituent.ConstituentPlan.*;
import static com.zerored.gmie.constituent.DomesticExposure.Exposure.*;
import static org.junit.jupiter.api.Assertions.*;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.constituent.DomesticExposure;
import com.zerored.gmie.constituent.DomesticExposure.ReviewedSubjects;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.*;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DomesticExposureTest {
    private static final Dataset RELEASES = dataset(new DatasetId(PROVIDER, "event-memory-domestic"));
    private static final Dataset DIRECTORY = new Dataset(new DatasetId(PROVIDER, "event-memory-domestic-directory"),
            Route.IN_MEMORY, Set.of(Capability.PUBLICATION), Set.of(Category.PUBLICATION), Qualification.QUALIFIED,
            SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA, AGREEMENT);
    private static final CompanyId A = new CompanyId("member-a");
    private static final CompanyId B = new CompanyId("new-member");
    private static final CompanyId OTHER = new CompanyId("supplier");
    private static final Window ALL = window(0, 200);
    private static final Mention DIRECT_A = new Mention(new Company(A), MentionRole.DIRECT_SUBJECT, Optional.empty());
    private static final Observation NOTICE = new Observation(new Observation.Claim(ref(RELEASES.id(), "notice", "initial"),
            Observation.Change.ORIGINAL, Optional.empty(), "invented"), Category.PUBLICATION,
            Observation.Role.PUBLICATION_REFERENCE, Optional.of(new Observation.PublicationReference("fixture-document")),
            clocks(START.plusSeconds(40)), provenance(), new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED);

    @Test
    void releaseAndDecisionUseDifferentEffectiveSectorDatesAndNoCurrentMemberBackfill() {
        var links = links(50, DIRECT_A, new Mention(new Company(B), MentionRole.DIRECT_SUBJECT, Optional.empty()));
        var view = DomesticExposure.review(planner(), source(NOTICE), NOTICE, cut(90), links).orElseThrow();
        assertEquals(Field.SOURCE_PUBLICATION, view.anchor());
        assertEquals(START.plusSeconds(36), view.atOccurrence().event().from());
        assertEquals(List.of(DIRECT, UNKNOWN), view.exposures());
        var old = view.atOccurrence().decisions();
        var now = view.atDecision().decisions();
        assertEquals("old", old.getFirst().sectors().assignments().getFirst().definition().taxon().sector());
        assertEquals("new", now.getFirst().sectors().assignments().getFirst().definition().taxon().sector());
        assertEquals(MembershipStatus.NON_MEMBER, old.getLast().atOccurrence());
        assertEquals(MembershipStatus.MEMBER, old.getLast().atDecision());
        assertEquals(List.of(A), view.atOccurrence().independentTargets());
    }

    @Test
    void indirectRequiresVerifiedRelationshipAndAmbiguousAliasesCannotCreateSubjects() {
        var actor = new Company(OTHER);
        var links = links(50,
                new Mention(actor, MentionRole.CONTEXTUAL_ACTOR, Optional.of(A)),
                new Mention(new Company(A), MentionRole.MENTIONED_ENTITY, Optional.empty()),
                new Mention(new AliasText("shared", Optional.empty(), Optional.empty()),
                        MentionRole.DIRECT_SUBJECT, Optional.empty()),
                new Mention(new Company(new CompanyId("unresolved")), MentionRole.DIRECT_SUBJECT, Optional.empty()),
                new Mention(actor, MentionRole.CONTEXTUAL_ACTOR, Optional.of(B)));
        var view = DomesticExposure.review(planner(), source(NOTICE), NOTICE, cut(90), links).orElseThrow();
        assertEquals(List.of(INDIRECT, CONTEXTUAL, AMBIGUOUS, UNKNOWN, UNKNOWN), view.exposures());
        assertEquals(A, view.atOccurrence().contextualAssociations().getFirst().affected());
        assertTrue(view.atOccurrence().independentTargets().isEmpty());
    }

    @Test
    void explicitOccurrencePrecedesPublicationAndMissingPublicationCannotBeInferred() {
        var fact = time(NOTICE, clock(NOTICE.temporal(), Field.OCCURRENCE, stamp(START.plusSeconds(15))));
        var view = DomesticExposure.review(planner(), source(fact), fact, cut(90), links(50, DIRECT_A)).orElseThrow();
        assertEquals(Field.OCCURRENCE, view.anchor());
        assertEquals(START.plusSeconds(15), view.atOccurrence().event().from());
        var unsupported = time(fact, clock(fact.temporal(), Field.SOURCE_PUBLICATION, null));
        assertTrue(DomesticExposure.review(planner(), source(unsupported), unsupported, cut(90), links(50, DIRECT_A)).isEmpty());
    }

    @Test
    void reviewAndReleaseMustBothBeKnownBeforeTheDecisionWithMatchingContentAndRights() {
        var planner = planner();
        var source = source(NOTICE);
        for (var reviewAt : List.of(39, 40, 90, 91)) {
            assertTrue(DomesticExposure.review(planner, source, NOTICE, cut(90), links(reviewAt, DIRECT_A)).isEmpty());
        }
        var altered = time(NOTICE, clock(NOTICE.temporal(), Field.SOURCE_PUBLICATION, stamp(START.plusSeconds(32))));
        assertTrue(DomesticExposure.review(planner, source, altered, cut(90), links(50, DIRECT_A)).isEmpty());
        var denied = new EventEvidence.Memory(RELEASES, Category.PUBLICATION, new Entitlement(CLOCK, Set.of(), List.of()),
                policies(), List.of(NOTICE));
        assertTrue(DomesticExposure.review(planner, denied, NOTICE, cut(90), links(50, DIRECT_A)).isEmpty());
    }

    @Test
    void laterCorrectionPreservesEarlierReviewButCannotInheritIt() {
        var correction = revised(NOTICE, "second", Observation.Change.CORRECTION, NOTICE.claim().revision(),
                START.plusSeconds(80));
        var source = source(NOTICE, correction);
        var planner = planner();
        assertTrue(DomesticExposure.review(planner, source, NOTICE, cut(70), links(50, DIRECT_A)).isPresent());
        assertTrue(DomesticExposure.review(planner, source, NOTICE, cut(90), links(50, DIRECT_A)).isEmpty());
        assertTrue(DomesticExposure.review(planner, source, correction, cut(90), links(50, DIRECT_A)).isEmpty());
    }

    private static ReviewedSubjects links(int known, Mention... mentions) {
        return new ReviewedSubjects(NOTICE.claim().revision(), "review", START.plusSeconds(known), List.of(mentions));
    }

    private static EventEvidence source(Observation... facts) {
        return reader(RELEASES, List.of(facts));
    }

    private static EventEvidence reader(Dataset source, List<Observation> facts) {
        var grants = List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE).stream()
                .map(op -> grant(scope(source.id(), Category.PUBLICATION, op))).toList();
        return new EventEvidence.Memory(source, Category.PUBLICATION, new Entitlement(CLOCK, Set.of(TRUSTED), grants),
                policies(), facts);
    }

    private static Window window(long from, long until) {
        return new Window(START.plusSeconds(from), START.plusSeconds(until));
    }

    private static ConstituentPlanner planner() {
        var old = new Taxon("old", Optional.empty());
        var current = new Taxon("new", Optional.empty());
        var rows = List.of(new MembershipRow(A, Optional.empty(), true, ALL),
                new MembershipRow(B, Optional.empty(), false, window(0, 60)),
                new MembershipRow(B, Optional.empty(), true, window(60, 200)));
        var definitions = List.<Definition>of(
                new Membership("version", ALL, Completeness.COMPLETE_DECLARED_FIXTURE_COHORT, Set.of(A, B), rows),
                new Entity(A, EntityKind.LEGAL_COMPANY, ALL, List.of()),
                new Entity(B, EntityKind.LEGAL_COMPANY, ALL, List.of()),
                new Entity(OTHER, EntityKind.LEGAL_COMPANY, ALL, List.of()),
                new Alias("first", A, AliasKind.BRAND, "Shared", Optional.empty(), ALL),
                new Alias("second", B, AliasKind.BRAND, "Shared", Optional.empty(), ALL),
                new Taxonomy("fixture", "v1", Set.of(old, current)),
                new SectorAssignment("early", A, "fixture", "v1", old, Classification.PRIMARY, window(0, 60)),
                new SectorAssignment("later", A, "fixture", "v1", current, Classification.PRIMARY, window(60, 200)),
                new Relationship("chain", OTHER, A, A, RelationKind.SUPPLIER_TO, Certainty.VERIFIED, "contract", ALL));
        var streams = new ArrayList<Stream>();
        var facts = new ArrayList<Observation>();
        for (var item : definitions) {
            var ref = ref(DIRECTORY.id(), sourceSubject(item.kind(), item.subject()), "edition");
            var edition = new Edition(new EventEvidence.Pointer(ref, Category.PUBLICATION, Optional.empty()), Optional.of(item));
            streams.add(new Stream(item.kind(), item.subject(), List.of(edition)));
            var clocks = clock(clocks(START.plusSeconds(10)), Field.CONSUMER_DURABLE, stamp(START.plusSeconds(11)));
            facts.add(new Observation(new Observation.Claim(ref, Observation.Change.ORIGINAL, Optional.empty(), "invented"),
                    Category.PUBLICATION, Observation.Role.PUBLICATION_REFERENCE,
                    Optional.of(new Observation.PublicationReference(item.reference())), clocks,
                    Optional.of(new Observation.Provenance(Route.IN_MEMORY, Optional.of("directory"),
                            DIRECTORY.definitionVersion(), "fixture", Optional.empty())),
                    new Observation.Quality(Set.of()), Observation.Coverage.OBSERVED));
        }
        var settings = new GmieProperties(GmieProperties.Underlying.NIFTY, Set.of(), List.of(1), Set.of(), null, null);
        return new ConstituentPlanner(settings, new Registry("fixture", DIRECTORY.id(), streams),
                Optional.of(reader(DIRECTORY, facts)));
    }
}

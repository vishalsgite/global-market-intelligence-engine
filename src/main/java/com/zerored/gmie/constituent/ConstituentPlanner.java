package com.zerored.gmie.constituent;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority.*;
import com.zerored.gmie.constituent.ConstituentPlan.*;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Read-only structured planning path. Every run qualifies current evidence at the requested knowledge cut. */
public final class ConstituentPlanner {
    private final Registry registry;
    private final Optional<EventEvidence> source;

    public ConstituentPlanner(GmieProperties settings, Registry registry, Optional<EventEvidence> source) {
        this.registry = Objects.requireNonNull(registry);
        this.source = Objects.requireNonNull(source);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || settings.enabledProviders() == null
                || !settings.enabledProviders().isEmpty() || source.filter(reader ->
                        !reader.key().equals(new EventEvidence.Key(registry.publisher(), Category.PUBLICATION))).isPresent()) {
            throw new IllegalArgumentException("Constituent planning requires the pinned synthetic NIFTY authority source");
        }
    }

    public Result plan(Request request) {
        Objects.requireNonNull(request);
        if (!ConstituentAuthority.INDEX.equals(request.index())) return withheld(request, State.UNSUPPORTED_INDEX);
        var first = snapshot(() -> new Run(request).evaluate());
        var second = snapshot(() -> new Run(request).evaluate());
        return first.equals(second) ? first : withheld(request, State.SUPPORT_CHANGED);
    }

    public record NseMember(MembershipRow row, Verified<Entity> issuer, Security security, Listing listing) { }

    public record NseRoster(String policy, Verified<Membership> membership, List<NseMember> members) {
        public NseRoster { members = List.copyOf(members); }
    }

    /** Discover the full dated roster from the verified publication, independently of any caller's requested keys. */
    public Optional<NseRoster> nseRoster(TemporalEvidence.Cut cut) {
        var point = new EventSpan(cut.decisionAt(), cut.decisionAt());
        var request = new Request(ConstituentAuthority.INDEX, cut, point, List.of());
        var first = snapshot(() -> new Run(request).nseRoster());
        return first.isPresent() && first.equals(snapshot(() -> new Run(request).nseRoster())) ? first : Optional.empty();
    }

    private <T> T snapshot(Supplier<T> work) {
        // Reuse the fixture's validated read transaction for one pass only. A retry must rebuild
        // the Run, including its map of evidence reads. Never carry it to the next authority gate.
        if (source.orElse(null) instanceof EventEvidence.Journal journal) {
            return journal.snapshot(work);
        }
        return work.get();
    }

    private Result withheld(Request request, State reason) {
        return new Result(registry.version(), request.index(), request.cut(), request.event(), universe(reason),
                request.mentions().stream().map(mention -> new Decision(mention.role(), reason, Treatment.WITHHELD, identity(reason),
                        MembershipStatus.UNAVAILABLE, MembershipStatus.UNAVAILABLE, sectors(reason), Optional.empty())).toList(),
                List.of(), List.of(), List.of());
    }

    private record Loaded(State state, Optional<Verified<Definition>> value) {
        static Loaded blocked(State state) { return new Loaded(state, Optional.empty()); }
    }

    private record AliasMatch(Verified<Alias> alias, Verified<Entity> entity, Optional<String> security) { }

    private final class Run {
        private final Request request;
        private final Map<Stream, Loaded> reads = new LinkedHashMap<>();

        Run(Request request) { this.request = request; }

        Optional<NseRoster> nseRoster() {
            var proof = get(Kind.MEMBERSHIP, ConstituentAuthority.INDEX).value().map(v -> typed(v, Membership.class));
            if (proof.isEmpty()) return Optional.empty();
            var manifest = proof.orElseThrow().definition();
            var point = request.event();
            if (manifest.integrity() != ManifestIntegrity.COMPLETE || !point.within(manifest.covered())) return Optional.empty();
            var active = manifest.rows().stream().filter(r -> r.member() && point.within(r.effective())).toList();
            if (active.size() != 50) return Optional.empty();
            var members = new ArrayList<NseMember>();
            for (var row : active) {
                var issuer = entity(row.company()).company().orElse(null);
                if (issuer == null || issuer.definition().entityKind() != EntityKind.LEGAL_COMPANY) return Optional.empty();
                var candidates = new ArrayList<NseMember>();
                for (var security : issuer.definition().securities()) {
                    if (!point.within(security.effective()) || row.security().filter(id -> !id.equals(security.id())).isPresent()) {
                        continue;
                    }
                    for (var listing : security.listings()) {
                        if (listing.venue().equals("NSE") && point.within(listing.effective())) {
                            candidates.add(new NseMember(row, issuer, security, listing));
                        }
                    }
                }
                var member = only(candidates).orElse(null);
                if (member == null || member.security().isin().isEmpty()) return Optional.empty();
                // Reuse global ISIN resolution to catch a collision even with an issuer outside the active cohort.
                var resolved = security(member.security().isin().orElseThrow());
                if (resolved.company().filter(issuer::equals).isEmpty()
                        || resolved.selectedSecurity().filter(member.security().id()::equals).isEmpty()) return Optional.empty();
                members.add(member);
            }
            members.sort(Comparator.comparing(m -> m.security().isin().orElseThrow()));
            return Optional.of(new NseRoster(registry.version(), proof.orElseThrow(), members));
        }

        Result evaluate() {
            var membership = get(Kind.MEMBERSHIP, ConstituentAuthority.INDEX);
            var qualified = membership.value().map(value -> typed(value, Membership.class));
            var universe = qualified.map(value -> {
                var manifest = value.definition();
                var state = switch (manifest.integrity()) {
                    case COMPLETE -> State.QUALIFIED;
                    case CONFLICT -> State.CONFLICT;
                    case INCOMPLETE -> State.INCOMPLETE;
                };
                var coverage = switch (state) {
                    case QUALIFIED -> Optional.of(Completeness.COMPLETE_DECLARED_FIXTURE_COHORT);
                    case INCOMPLETE -> Optional.of(Completeness.PARTIAL);
                    default -> Optional.<Completeness>empty();
                };
                return new Universe(state, coverage, manifest.cohort().size(), Optional.of(value.proof()));
            }).orElseGet(() -> universe(membership.state()));
            var decisions = request.mentions().stream().map(mention -> decide(mention, universe, qualified)).toList();
            var targets = decisions.stream().filter(decision -> decision.treatment() == Treatment.INDEPENDENT)
                    .map(decision -> decision.identity().company().orElseThrow().definition().company()).distinct().toList();
            var monitoring = decisions.stream().filter(Decision::monitoringAllowed)
                    .map(decision -> decision.identity().company().orElseThrow().definition().company()).distinct().toList();
            var context = decisions.stream().flatMap(decision -> decision.association().stream()).distinct().toList();
            return new Result(registry.version(), request.index(), request.cut(), request.event(), universe, decisions, monitoring, targets, context);
        }

        private Decision decide(Mention mention, Universe universe, Optional<Verified<Membership>> manifest) {
            var identity = resolve(mention.selector());
            if (identity.company().isEmpty()) {
                return new Decision(mention.role(), identity.state(), Treatment.WITHHELD, identity, MembershipStatus.UNAVAILABLE,
                        MembershipStatus.UNAVAILABLE, sectors(identity.state()), Optional.empty());
            }
            var entity = identity.company().orElseThrow();
            var atEvent = membership(entity.definition(), manifest, universe,
                    request.event());
            var instant = request.cut().decisionAt();
            var atDecision = membership(entity.definition(), manifest, universe, new EventSpan(instant, instant));
            var classified = classify(entity.definition());
            var eligibility = eligibility(atEvent, atDecision, universe);
            if (mention.role() == MentionRole.CONTEXTUAL_ACTOR) {
                return contextual(mention, identity, classified, atEvent, atDecision, universe, manifest);
            }
            if (mention.role() != MentionRole.DIRECT_SUBJECT) {
                return new Decision(mention.role(), eligibility, Treatment.MENTION_ONLY, identity, atEvent, atDecision, classified, Optional.empty());
            }
            return new Decision(mention.role(), eligibility, eligibility == State.QUALIFIED ? Treatment.INDEPENDENT : Treatment.WITHHELD,
                    identity, atEvent, atDecision, classified, Optional.empty());
        }

        private Decision contextual(Mention mention, Identity identity, SectorView sector, MembershipStatus atEvent,
                MembershipStatus atDecision, Universe universe, Optional<Verified<Membership>> manifest) {
            var actor = identity.company().orElseThrow().definition();
            var affected = mention.affected().orElseThrow();
            var target = entity(affected);
            var state = target.state();
            Optional<Association> association = Optional.empty();
            if (actor.company().equals(affected) || actor.entityKind() != EntityKind.LEGAL_COMPANY) {
                state = State.INCOMPATIBLE;
            } else if (target.company().isPresent()) {
                var company = target.company().orElseThrow();
                var now = request.cut().decisionAt();
                var eventMembership = membership(company.definition(), manifest, universe, request.event());
                var currentMembership = membership(company.definition(), manifest, universe, new EventSpan(now, now));
                state = eligibility(eventMembership, currentMembership, universe);
                if (state == State.QUALIFIED) {
                    var matching = related(actor.company(), affected);
                    state = matching.state();
                    association = matching.value().map(value -> new Association(affected, company.proof(), typed(value, Relationship.class)));
                }
            }
            return new Decision(mention.role(), state, association.isPresent() ? Treatment.CONTEXT_ONLY : Treatment.WITHHELD,
                    identity, atEvent, atDecision, sector, association);
        }

        private Loaded get(Kind kind, String subject) {
            return registry.streams().stream().filter(stream -> stream.kind() == kind && stream.subject().equals(subject))
                    .findFirst().map(this::get).orElseGet(() -> Loaded.blocked(State.UNKNOWN));
        }

        private Loaded get(Stream stream) { return reads.computeIfAbsent(stream, this::load); }

        private Loaded load(Stream stream) {
            if (source.isEmpty()) return Loaded.blocked(State.HISTORICALLY_UNAVAILABLE);
            var blocked = State.HISTORICALLY_UNAVAILABLE;
            Verified<Definition> accepted = null;
            boolean withdrawn = false;
            for (var edition : stream.editions()) {
                var read = source.orElseThrow().readAt(edition.pointer(), request.cut());
                if (read.knownLater()) continue;
                if (read.status() == EventEvidence.Status.SUPERSEDED || read.status() == EventEvidence.Status.OTHER_EDITION) {
                    continue;
                }
                if (read.observation().isEmpty()) {
                    blocked = strongest(blocked, status(read));
                    continue;
                }
                var fact = read.observation().orElseThrow();
                if (!publication(fact)) {
                    blocked = strongest(blocked, State.INCOMPATIBLE);
                    continue;
                }
                if (read.status() == EventEvidence.Status.WITHDRAWAL && edition.payload().isEmpty()) {
                    withdrawn = true;
                } else if (read.status() != EventEvidence.Status.AVAILABLE || edition.payload().isEmpty()
                        || !(fact.value().orElse(null) instanceof Observation.PublicationReference marker)
                        || !marker.document().equals(edition.payload().orElseThrow().reference())) {
                    blocked = strongest(blocked, State.INCOMPATIBLE);
                } else {
                    if (accepted != null) return Loaded.blocked(State.CONFLICT);
                    accepted = new Verified<>(edition.payload().orElseThrow(),
                            new Proof(fact, read.lineage(), read.grants(), read.journalVisibleAt()));
                }
            }
            if (blocked != State.HISTORICALLY_UNAVAILABLE) return Loaded.blocked(blocked);
            if (withdrawn) return Loaded.blocked(accepted == null ? State.WITHDRAWN : State.CONFLICT);
            if (accepted == null) return Loaded.blocked(blocked);
            return new Loaded(State.QUALIFIED, Optional.of(accepted));
        }

        private boolean publication(Observation fact) {
            var clocks = fact.temporal().clocks();
            var publication = clocks.get(Field.SOURCE_PUBLICATION);
            var durable = clocks.get(Field.CONSUMER_DURABLE);
            return fact.role() == Observation.Role.PUBLICATION_REFERENCE && fact.category() == Category.PUBLICATION
                    && fact.provenance().filter(provenance -> provenance.schemaVersion().equals(SourceCatalog.CONSTITUENT_FIXTURE_SCHEMA)
                            && provenance.documentReference().isPresent()).isPresent()
                    && fact.temporal().valid().isEmpty() && fact.temporal().effective().isEmpty()
                    && publication != null && publication.origin() == Origin.SYNTHETIC && publication.bounds().isPresent()
                    && durable != null && durable.origin() == Origin.SYNTHETIC
                    && TemporalEvidence.check(Field.CONSUMER_DURABLE, durable, request.cut(), Duration.ZERO).eligible();
        }

        private Identity resolve(Selector selector) {
            return switch (selector) {
                case Company company -> entity(company.id());
                case AliasText alias -> alias(alias);
                case Isin isin -> security(isin.value());
            };
        }

        private Identity entity(CompanyId id) {
            var found = get(Kind.ENTITY, id.value());
            if (found.value().isEmpty()) return identity(found.state());
            var entity = typed(found.value().orElseThrow(), Entity.class);
            return request.event().within(entity.definition().effective())
                    ? new Identity(State.QUALIFIED, Optional.of(entity), List.of(), Optional.empty(), Optional.empty())
                    : identity(State.HISTORICALLY_UNAVAILABLE);
        }

        private Identity security(String isin) {
            var matching = new ArrayList<Identity>();
            var blocked = State.UNKNOWN;
            Predicate<Entity> declared = entity -> entity.securities().stream().anyMatch(security -> security.isin().filter(isin::equals).isPresent());
            for (var stream : candidates(Kind.ENTITY, Entity.class, declared)) {
                var verified = entity(new CompanyId(stream.subject()));
                if (verified.company().isEmpty()) {
                    blocked = strongest(blocked, verified.state());
                    continue;
                }
                var value = verified.company().orElseThrow();
                for (var security : value.definition().securities()) {
                    if (security.isin().filter(isin::equals).isPresent() && request.event().within(security.effective())) {
                        matching.add(new Identity(State.QUALIFIED, Optional.of(value), List.of(), Optional.of(security.id()), Optional.empty()));
                    }
                }
            }
            if (matching.size() > 1) return identity(State.AMBIGUOUS);
            if (matching.isEmpty() || hardBlock(blocked)) return identity(blocked);
            return matching.getFirst();
        }

        private Identity alias(AliasText query) {
            var matching = new ArrayList<AliasMatch>();
            var blocked = State.UNKNOWN;
            Predicate<Alias> declared = alias -> query.text().equals(alias.normalized())
                    && query.kind().filter(kind -> kind != alias.aliasKind()).isEmpty()
                    && request.event().within(alias.effective());
            for (var stream : candidates(Kind.ALIAS, Alias.class, declared)) {
                var loaded = get(stream);
                if (loaded.value().isEmpty()) {
                    blocked = strongest(blocked, loaded.state());
                    continue;
                }
                var alias = typed(loaded.value().orElseThrow(), Alias.class);
                if (!declared.test(alias.definition())) continue;
                var subject = entity(alias.definition().company());
                if (subject.company().isEmpty()) {
                    blocked = strongest(blocked, subject.state());
                    continue;
                }
                var entity = subject.company().orElseThrow();
                if (alias.definition().listing().isEmpty()) {
                    matching.add(new AliasMatch(alias, entity, Optional.empty()));
                    continue;
                }
                var listingId = alias.definition().listing().orElseThrow();
                var security = entity.definition().securities().stream().filter(item -> request.event().within(item.effective())
                        && item.listings().stream().anyMatch(listing -> listing.id().equals(listingId)
                                && request.event().within(listing.effective())
                                && query.venue().filter(venue -> !venue.equals(listing.venue())).isEmpty())).findFirst();
                security.ifPresent(item -> matching.add(new AliasMatch(alias, entity, Optional.of(item.id()))));
            }
            if (matching.stream().map(match -> match.entity().definition().company()).distinct().count() > 1) {
                return identity(State.AMBIGUOUS);
            }
            if (matching.isEmpty() || hardBlock(blocked)) return identity(blocked);
            var securities = matching.stream().flatMap(match -> match.security().stream()).distinct().toList();
            var listings = matching.stream().flatMap(match -> match.alias().definition().listing().stream()).distinct().toList();
            return new Identity(State.QUALIFIED, Optional.of(matching.getFirst().entity()), matching.stream().map(AliasMatch::alias).toList(),
                    only(securities), only(listings));
        }

        private <T extends Definition> List<Stream> candidates(Kind kind, Class<T> type, Predicate<T> declared) {
            // Unqualified configuration is a lookup hint. It cannot return a payload or change a qualified match.
            return registry.streams().stream().filter(stream -> stream.kind() == kind && stream.editions().stream()
                    .flatMap(edition -> edition.payload().stream()).map(type::cast).anyMatch(declared)).toList();
        }

        private SectorView classify(Entity company) {
            var assignments = new ArrayList<Verified<SectorAssignment>>();
            var taxonomies = new ArrayList<Verified<Taxonomy>>();
            var blocked = State.UNKNOWN;
            for (var stream : candidates(Kind.SECTOR, SectorAssignment.class,
                    item -> item.company().equals(company.company()) && request.event().overlaps(item.effective()))) {
                var loaded = get(stream);
                if (loaded.value().isEmpty()) {
                    blocked = strongest(blocked, loaded.state());
                    continue;
                }
                var assignment = typed(loaded.value().orElseThrow(), SectorAssignment.class);
                var definition = assignment.definition();
                if (!definition.company().equals(company.company()) || !request.event().overlaps(definition.effective())) continue;
                if (!request.event().within(definition.effective())) {
                    blocked = strongest(blocked, State.INCOMPLETE);
                    continue;
                }
                var taxonomy = get(Kind.TAXONOMY, definition.taxonomySubject());
                if (taxonomy.value().isEmpty()) {
                    blocked = strongest(blocked, taxonomy.state());
                    continue;
                }
                var catalog = typed(taxonomy.value().orElseThrow(), Taxonomy.class);
                if (!catalog.definition().codes().contains(definition.taxon())) {
                    blocked = strongest(blocked, State.INCOMPATIBLE);
                    continue;
                }
                assignments.add(assignment);
                taxonomies.add(catalog);
            }
            if (assignments.stream().map(Verified::definition).filter(value -> value.classification() == Classification.PRIMARY)
                    .map(value -> List.of(value.taxonomySubject(), value.taxon().reference())).distinct().count() > 1) {
                return sectors(State.CONFLICT);
            }
            return assignments.isEmpty() || hardBlock(blocked) ? sectors(blocked)
                    : new SectorView(State.QUALIFIED, assignments, taxonomies.stream().distinct().toList());
        }

        private Loaded related(CompanyId actor, CompanyId affected) {
            Predicate<Relationship> applicable = relation -> relation.contextualActor().equals(actor)
                    && relation.affected().equals(affected) && request.event().within(relation.effective())
                    && relation.effective().contains(request.cut().decisionAt());
            var found = new ArrayList<Verified<Definition>>();
            var blocked = State.RELATIONSHIP_UNAVAILABLE;
            for (var stream : candidates(Kind.RELATIONSHIP, Relationship.class, applicable)) {
                var loaded = get(stream);
                if (loaded.value().isEmpty()) {
                    blocked = strongest(blocked, loaded.state());
                    continue;
                }
                var relation = (Relationship) loaded.value().orElseThrow().definition();
                if (applicable.test(relation)) {
                    if (relation.certainty() == Certainty.VERIFIED) found.add(loaded.value().orElseThrow());
                    else blocked = strongest(blocked, State.AMBIGUOUS);
                }
            }
            if (found.size() > 1) return Loaded.blocked(State.AMBIGUOUS);
            if (found.isEmpty() || hardBlock(blocked)) return Loaded.blocked(blocked);
            return new Loaded(State.QUALIFIED, only(found));
        }
    }

    private static MembershipStatus membership(Entity entity, Optional<Verified<Membership>> manifest, Universe universe, EventSpan when) {
        if (universe.state() == State.INCOMPLETE) return MembershipStatus.INCOMPLETE;
        if (universe.state() == State.CONFLICT) return MembershipStatus.CONFLICT;
        if (manifest.isEmpty() || universe.state() != State.QUALIFIED) return MembershipStatus.UNAVAILABLE;
        if (!when.within(entity.effective())) return MembershipStatus.UNAVAILABLE;
        if (entity.entityKind() != EntityKind.LEGAL_COMPANY) return MembershipStatus.NON_MEMBER;
        var directory = manifest.orElseThrow().definition();
        if (!when.within(directory.covered())) return MembershipStatus.OUTSIDE_COVERAGE;
        if (!directory.cohort().contains(entity.company())) return MembershipStatus.UNKNOWN;
        var rows = directory.timeline(entity.company()).stream().filter(row -> when.overlaps(row.effective())).toList();
        if (rows.stream().map(MembershipRow::member).distinct().count() > 1) return MembershipStatus.TRANSITION;
        if (!rows.getFirst().member()) return MembershipStatus.NON_MEMBER;
        for (var row : rows) {
            if (row.security().isEmpty()) continue;
            var start = when.from().isAfter(row.effective().from()) ? when.from() : row.effective().from();
            var through = when.through().isBefore(row.effective().until()) ? when.through() : row.effective().until().minusNanos(1);
            if (entity.securities().stream().noneMatch(security -> row.security().orElseThrow().equals(security.id())
                    && security.effective().contains(start) && security.effective().contains(through))) {
                return MembershipStatus.UNAVAILABLE;
            }
        }
        return MembershipStatus.MEMBER;
    }

    private static State eligibility(MembershipStatus occurrence, MembershipStatus decision, Universe universe) {
        if (universe.state() != State.QUALIFIED) return universe.state();
        if (occurrence == MembershipStatus.TRANSITION) return State.MEMBERSHIP_TRANSITION;
        if (occurrence == MembershipStatus.NON_MEMBER || decision == MembershipStatus.NON_MEMBER) return State.NOT_MEMBER;
        return occurrence == MembershipStatus.MEMBER && decision == MembershipStatus.MEMBER ? State.QUALIFIED : State.HISTORICALLY_UNAVAILABLE;
    }

    private static State status(EventEvidence.Read read) {
        if (read.revisionStatus().filter(value -> value == RevisionRules.Status.CONFLICT).isPresent()) return State.CONFLICT;
        if (read.revisionStatus().filter(value -> value == RevisionRules.Status.MISSING_PREDECESSOR
                || value == RevisionRules.Status.INVALID_RELATIONSHIP || value == RevisionRules.Status.CYCLE).isPresent()) {
            return State.INCOMPATIBLE;
        }
        return switch (read.status()) {
            case UNAUTHORIZED -> State.UNAUTHORIZED;
            case EXPIRED, STALE -> State.EXPIRED;
            case IDENTITY_CONFLICT, UNRESOLVED -> State.CONFLICT;
            case INCOMPATIBLE -> State.INCOMPATIBLE;
            case TEMPORAL -> State.TEMPORALLY_UNCERTAIN;
            case MISSING -> State.MISSING_EVIDENCE;
            default -> State.HISTORICALLY_UNAVAILABLE;
        };
    }

    private static final List<State> FAILURE_PRIORITY = List.of(State.UNAUTHORIZED, State.EXPIRED, State.CONFLICT,
            State.AMBIGUOUS, State.INCOMPATIBLE, State.TEMPORALLY_UNCERTAIN, State.MISSING_EVIDENCE,
            State.INCOMPLETE, State.WITHDRAWN, State.HISTORICALLY_UNAVAILABLE,
            State.RELATIONSHIP_UNAVAILABLE, State.UNKNOWN);

    private static State strongest(State current, State other) {
        return FAILURE_PRIORITY.indexOf(current) <= FAILURE_PRIORITY.indexOf(other) ? current : other;
    }

    private static boolean hardBlock(State state) {
        return FAILURE_PRIORITY.indexOf(state) < FAILURE_PRIORITY.indexOf(State.WITHDRAWN);
    }

    private static <T extends Definition> Verified<T> typed(Verified<Definition> value, Class<T> type) {
        return new Verified<>(type.cast(value.definition()), value.proof());
    }

    private static <T> Optional<T> only(List<T> values) {
        return values.size() == 1 ? Optional.of(values.getFirst()) : Optional.empty();
    }

    private static Universe universe(State state) { return new Universe(state, Optional.empty(), 0, Optional.empty()); }

    private static Identity identity(State state) {
        return new Identity(state, Optional.empty(), List.of(), Optional.empty(), Optional.empty());
    }

    private static SectorView sectors(State state) { return new SectorView(state, List.of(), List.of()); }
}

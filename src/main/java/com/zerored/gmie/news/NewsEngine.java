package com.zerored.gmie.news;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.toUnmodifiableMap;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.context.ContextModel;
import com.zerored.gmie.context.MarketContextEngine;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.event.EventEngine;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.event.EventModel.Forecast;
import com.zerored.gmie.event.EventModel.Novelty;
import com.zerored.gmie.event.EventModel.Relation;
import com.zerored.gmie.event.EventModel.Research;
import com.zerored.gmie.news.FinancialTextInterpreter.*;
import com.zerored.gmie.news.NewsEvidence.*;
import com.zerored.gmie.news.NewsModel.*;
import com.zerored.gmie.news.NewsPlanning.*;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.*;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Ephemeral synthetic interpretation. Raw text and learned state never leave the caller's fixture. */
public final class NewsEngine {
    private final GmieProperties settings;
    private final NewsModel.Policy policy;
    private final NewsPlanning planning;
    private final Entitlement rights;
    private final Map<DatasetId, RoutePolicy> routes;
    private final Map<DatasetId, EventEvidence> readers;
    private final FinancialTextInterpreter interpreter;
    private final String interpreterVersion;
    private final Set<String> interpreterLanguages;
    private final Optional<MarketContextEngine> context;

    public NewsEngine(GmieProperties settings, NewsModel.Policy policy, ConstituentPlanner authority,
            List<RoutePolicy> routes, List<EventEvidence> readers, Entitlement rights, FinancialTextInterpreter interpreter,
            Optional<MarketContextEngine> context) {
        this.settings = Objects.requireNonNull(settings);
        this.policy = Objects.requireNonNull(policy);
        this.planning = new NewsPlanning(authority, routes, rights);
        this.rights = Objects.requireNonNull(rights);
        this.interpreter = Objects.requireNonNull(interpreter);
        this.interpreterVersion = SourceCatalog.identifier(interpreter.version());
        this.interpreterLanguages = Set.copyOf(interpreter.languages());
        this.context = Objects.requireNonNull(context);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || settings.enabledProviders() == null
                || !settings.enabledProviders().isEmpty() || readers.size() > routes.size()
                || readers.stream().anyMatch(reader -> !SourceCatalog.NEWS_FIXTURE_SCHEMA.equals(reader.schema())
                        || reader.key().category() != SourceCatalog.Category.PUBLICATION
                        || routes.stream().noneMatch(route -> route.dataset().id().equals(reader.key().dataset())))) {
            throw new IllegalArgumentException("News requires the qualified synthetic NIFTY publication boundary");
        }
        this.routes = routes.stream().collect(toUnmodifiableMap(route -> route.dataset().id(), identity()));
        this.readers = readers.stream().collect(toUnmodifiableMap(reader -> reader.key().dataset(), identity()));
    }

    public NewsPlanning.Plan plan(Cut cut, List<Watch> watches) {
        if (!NewsModel.Request.valid(cut)) throw new IllegalArgumentException("Invalid synthetic news cutoff");
        return planning.plan(cut, watches);
    }

    public Assessment assess(NewsModel.Request request) {
        boolean horizonAllowed = switch (request.horizon()) {
            case Forecast forecast -> settings.forecastMinutes().contains(forecast.minutes());
            case Research research -> settings.researchWindows().contains(research.window());
        };
        if (!horizonAllowed || request.deliveries().size() > policy.maximumInputs()) {
            throw new IllegalArgumentException("Unconfigured news horizon or input limit exceeded");
        }
        var first = evaluate(request);
        var checked = evaluate(request);
        return first.equals(checked) ? first : new Assessment(policy.version(), interpreterVersion, request.cut(), request.horizon(),
                State.SUPPORT_CHANGED, List.of(), List.of(), Map.of(), List.of(), Map.of(), Map.of());
    }

    private record Interpreted(Delivery delivery, boolean canonical, String event, String textDigest, List<Finding> findings) { }
    private record Read(Delivery delivery, State state, Optional<ConstituentPlan.State> authority,
            Optional<EventEvidence.Read> evidence, Optional<Interpreted> interpretation) {
        SourceStatus status() { return new SourceStatus(delivery.scope(), delivery.edition().pointer().revision(), state, authority); }
    }
    private record Group(Target target, String event) { }
    private record Snapshot(List<Read> reads, Map<Group, List<Interpreted>> groups, Set<Group> identityConflicts) {
        Map<RevisionRef, EventEvidence.Binding> bindings() {
            var bindings = new LinkedHashMap<RevisionRef, EventEvidence.Binding>();
            var conflicts = new LinkedHashSet<RevisionRef>();
            for (var read : reads) {
                var binding = read.evidence().flatMap(EventEvidence.Read::binding);
                if (binding.isEmpty()) continue;
                var revision = read.delivery().edition().pointer().revision();
                var earlier = bindings.putIfAbsent(revision, binding.orElseThrow());
                if (earlier != null && !earlier.equals(binding.orElseThrow())) conflicts.add(revision);
            }
            conflicts.forEach(bindings::remove);
            return Map.copyOf(bindings);
        }
    }

    private Assessment evaluate(NewsModel.Request request) {
        var domestic = context.map(engine -> engine.evaluate(new ContextModel.Request("news-assessment", request.cut(),
                request.horizon(), Optional.empty())).manifest().domestic());
        var current = snapshot(request, request.cut(), domestic);
        var before = request.comparison().map(cut -> snapshot(request, cut, Optional.empty()));
        var possibleDuplicates = possibleDuplicates(current);
        var events = current.groups().entrySet().stream()
                .map(group -> event(request, group.getKey(), group.getValue(), before, possibleDuplicates.contains(group.getKey()),
                        current.identityConflicts().contains(group.getKey())))
                .collect(Collectors.toCollection(ArrayList::new));
        before.ifPresent(prior -> withdrawals(request, prior, current, events));
        events.sort(Comparator.comparing((Event event) -> targetKey(event.target())).thenComparing(Event::id));
        var coverage = coverage(request, current);
        var summaries = aggregate(request.cut(), events, coverage, current);
        return new Assessment(policy.version(), interpreterVersion, request.cut(), request.horizon(),
                State.QUALIFIED, events, current.reads().stream().map(Read::status).toList(), coverage, summaries,
                current.bindings(), before.map(Snapshot::bindings).orElseGet(Map::of));
    }

    private Snapshot snapshot(NewsModel.Request request, Cut cut, Optional<ContextModel.Target> domestic) {
        var inputs = request.deliveries().stream().distinct().sorted(Comparator
                .comparing((Delivery value) -> value.edition().pointer().revision().revisionId().key())
                .thenComparing(value -> value.scope().key())).toList();
        var variants = inputs.stream().collect(Collectors.groupingBy(value -> value.edition().pointer().revision(),
                Collectors.mapping(Delivery::edition, Collectors.toSet())));
        var overBudget = inputs.stream().collect(Collectors.groupingBy(value -> value.scope().dataset(),
                Collectors.mapping(value -> value.edition().pointer().revision(), Collectors.toSet())));
        var rawReads = inputs.stream().map(input -> {
            var route = routes.get(input.scope().dataset());
            if (variants.get(input.edition().pointer().revision()).size() > 1) return blocked(input, State.CONFLICTED);
            if (route != null && overBudget.get(input.scope().dataset()).size() > route.maximumStories()) {
                return blocked(input, State.INCOMPATIBLE);
            }
            return read(input, cut, domestic);
        }).toList();
        return resolveOrigins(rawReads);
    }

    private record Origin(Target target, StoryId story) { }

    private static Snapshot resolveOrigins(List<Read> rawReads) {
        var stories = rawReads.stream().collect(Collectors.groupingBy(read -> read.delivery().edition().story()));
        var reads = rawReads.stream().map(read -> applyOriginLifecycle(read, stories)).toList();
        var origins = new LinkedHashMap<Origin, List<Interpreted>>();
        for (var read : reads) {
            read.interpretation().ifPresent(value -> {
                var origin = new Origin(value.delivery().scope().watch().target(), article(value).attribution().origin());
                origins.computeIfAbsent(origin, ignored -> new ArrayList<>()).add(value);
            });
        }

        var groups = new LinkedHashMap<Group, List<Interpreted>>();
        var identityConflicts = new LinkedHashSet<Group>();
        for (var entry : origins.entrySet()) {
            var origin = entry.getKey();
            var items = entry.getValue();
            var canonical = items.stream().filter(Interpreted::canonical).map(Interpreted::event).distinct().toList();
            var group = new Group(origin.target(), canonical.size() == 1 ? canonical.getFirst() : origin.story().key());
            if (canonical.size() > 1) identityConflicts.add(group);
            groups.computeIfAbsent(group, ignored -> new ArrayList<>()).addAll(items);
        }
        return new Snapshot(reads, groups, Set.copyOf(identityConflicts));
    }

    private static Read applyOriginLifecycle(Read read, Map<StoryId, List<Read>> stories) {
        if (read.interpretation().isEmpty()) return read;
        var value = read.interpretation().orElseThrow();
        var attribution = article(value).attribution();
        var origin = stories.getOrDefault(attribution.origin(), List.of());
        if (origin.stream().anyMatch(candidate -> candidate.state() == State.WITHDRAWN)) {
            var state = attribution.reporting() == Reporting.ORIGINAL ? State.ORIGIN_UNRESOLVED : State.ORIGIN_WITHDRAWN;
            return rejected(read.delivery(), state, read.evidence().orElseThrow());
        }
        if (attribution.reporting() != Reporting.ORIGINAL && !origin.isEmpty()
                && origin.stream().anyMatch(candidate -> candidate.state() != State.LATER)) {
            var live = origin.stream().anyMatch(candidate -> candidate.interpretation().filter(item ->
                    article(item).attribution().reporting() == Reporting.ORIGINAL
                            && item.delivery().scope().watch().target().equals(value.delivery().scope().watch().target())).isPresent());
            var undetermined = origin.stream().anyMatch(candidate ->
                    !Set.of(State.LATER, State.SUPERSEDED, State.QUALIFIED, State.OUT_OF_SCOPE).contains(candidate.state()));
            if (!live || undetermined) return rejected(read.delivery(), State.ORIGIN_UNRESOLVED, read.evidence().orElseThrow());
        }
        return read;
    }

    private Read read(Delivery delivery, Cut cut, Optional<ContextModel.Target> domestic) {
        var scope = delivery.scope();
        var route = routes.get(scope.dataset());
        var source = readers.get(scope.dataset());
        if (route == null || !route.scopes().contains(scope.watch().kind()) || !route.geographies().contains(scope.geography())) {
            return blocked(delivery, State.INCOMPATIBLE);
        }
        if (source == null) return blocked(delivery, State.MISSING);
        var witnesses = permissions(route, cut, delivery.edition().article());
        if (witnesses.isEmpty()) return blocked(delivery, State.UNAUTHORIZED);
        var evidence = source.readAt(delivery.edition().pointer(), cut);
        if (evidence.status() != EventEvidence.Status.AVAILABLE) {
            return new Read(delivery, state(evidence), Optional.empty(), Optional.of(evidence), Optional.empty());
        }
        var edition = delivery.edition();
        var article = edition.article().orElse(null);
        var fact = evidence.observation().orElseThrow();
        if (article == null || !fact.provenance().flatMap(Observation.Provenance::documentReference).equals(Optional.of(article.document()))) {
            return rejected(delivery, State.INCOMPATIBLE, evidence);
        }
        var marker = edition.marker(route.dataset(), rights, cut);
        if (marker.isEmpty()) return blocked(delivery, State.UNAUTHORIZED);
        if (!fact.value().equals(marker.map(Observation.Value.class::cast))) return rejected(delivery, State.INCOMPATIBLE, evidence);
        if (article.occurrence().through().isAfter(cut.decisionAt())) return rejected(delivery, State.TEMPORAL, evidence);
        var timing = timing(fact, evidence.journalVisibleAt(), cut, domestic, route.maximumPublicationAge());
        if (timing.isEmpty()) return rejected(delivery, State.TEMPORAL, evidence);
        if (timing.orElseThrow().publicationAge().compareTo(route.maximumPublicationAge()) > 0) {
            return rejected(delivery, State.STALE, evidence);
        }
        if (!route.languages().contains(article.language()) || !interpreterLanguages.contains(article.language())) {
            return rejected(delivery, State.LANGUAGE_UNSUPPORTED, evidence);
        }
        if (!TemporalEvidence.check(Field.ASSESSMENT, policy.interpreterKnown(), cut, Duration.ZERO).eligible()) {
            return rejected(delivery, State.MODEL_UNAVAILABLE, evidence);
        }
        var claims = claims(article, route);
        var grants = new ArrayList<>(evidence.grants());
        grants.addAll(witnesses.orElseThrow());
        var findings = new ArrayList<Finding>();
        Optional<ConstituentPlan.State> authority = Optional.empty();
        for (var claim : claims) {
            var resolved = planning.authorize(scope.watch(), Optional.of(claim.subject()), cut, article.occurrence());
            if (resolved.isPresent() && resolved.orElseThrow().universe().state() != ConstituentPlan.State.QUALIFIED) {
                authority = Optional.of(resolved.orElseThrow().universe().state());
                continue;
            }
            if (resolved.isEmpty()) continue;
            var plan = resolved.orElseThrow();
            if (!NewsPlanning.supported(scope.watch(), plan)) {
                if (authority.isEmpty()) {
                    authority = Optional.of(scope.watch() instanceof SectorWatch ? plan.decisions().getFirst().sectors().state()
                            : plan.decisions().getFirst().state());
                }
                continue;
            }
            findings.add(finding(route, scope.watch(), claim, article, evidence, grants, timing.orElseThrow(), plan, edition.story()));
        }
        if (findings.isEmpty()) {
            var state = authority.filter(value -> value == ConstituentPlan.State.TEMPORALLY_UNCERTAIN
                    || value == ConstituentPlan.State.MISSING_EVIDENCE || value == ConstituentPlan.State.HISTORICALLY_UNAVAILABLE
                    || value == ConstituentPlan.State.UNAUTHORIZED || value == ConstituentPlan.State.EXPIRED
                    || value == ConstituentPlan.State.INCOMPLETE || value == ConstituentPlan.State.INCOMPATIBLE).isPresent()
                            ? State.MEMBERSHIP_UNAVAILABLE : claims.isEmpty() ? State.ABSTAINED : State.OUT_OF_SCOPE;
            return new Read(delivery, state, authority, Optional.of(evidence), Optional.empty());
        }
        var canonical = article.canonical().filter(proof -> route.eventIssuers().contains(proof.coordinates().issuer())
                        && proof.coordinates().subject().equals(scope.watch().target().key())
                        && findings.stream().anyMatch(claim -> claim.component().kind() == proof.coordinates().kind())
                        && TemporalEvidence.check(Field.QUALIFICATION, proof.known(), cut, Duration.ZERO).eligible())
                .map(proof -> EventEngine.eventId(proof.coordinates()));
        var event = canonical.orElseGet(() -> article.attribution().origin().key());
        String textDigest = versionedSourceKey("news-text-match-v1", NewsEvidence.digest(article.headline().strip()),
                article.body().map(text -> NewsEvidence.digest(text.strip())).orElse(""));
        return new Read(delivery, State.QUALIFIED, Optional.of(ConstituentPlan.State.QUALIFIED), Optional.of(evidence),
                Optional.of(new Interpreted(delivery, canonical.isPresent(), event, textDigest, List.copyOf(findings))));
    }

    private List<Claim> claims(Article article, RoutePolicy route) {
        var result = new ArrayList<Claim>();
        for (var field : route.fields().stream().sorted().toList()) {
            var text = article.text(field);
            if (text.isEmpty()) continue;
            var claims = List.copyOf(interpreter.interpret(field, text));
            if (claims.size() > 64 || claims.stream().anyMatch(claim -> claim.subject() == null
                    || !spanWithin(claim.mention(), field, text) || !spanWithin(claim.clause(), field, text)
                    || claim.commentator().filter(span -> !spanWithin(span, field, text)).isPresent()
                    || claim.mentionedEntity().filter(span -> !spanWithin(span, field, text) || span.start() < claim.clause().start()
                            || span.end() > claim.clause().end()).isPresent()
                    || !text.substring(claim.mention().start(), claim.mention().end()).strip().equals(claim.subject())
                    || claim.mention().start() >= claim.clause().end())) {
                return List.of();
            }
            result.addAll(claims);
        }
        return result;
    }

    private static boolean spanWithin(Span span, TextField field, String text) {
        return span != null && span.field() == field && span.end() <= text.length();
    }

    private Optional<List<GrantWitness>> permissions(RoutePolicy route, Cut cut, Optional<Article> article) {
        var fields = new ArrayList<>(List.of("news-metadata"));
        if (article.isPresent()) {
            fields.add("news-interpretation");
            fields.add(NewsEvidence.artifact(TextField.HEADLINE));
            if (article.orElseThrow().body().isPresent()) fields.add(NewsEvidence.artifact(TextField.BODY));
        }
        var grants = new ArrayList<GrantWitness>();
        for (var field : fields) {
            for (var operation : List.of(Operation.RESEARCH, Operation.DERIVE)) {
                var permission = NewsEvidence.permission(route.dataset(), rights, cut, operation, field);
                if (permission.isEmpty()) return Optional.empty();
                permission.orElseThrow().evidence().forEach(grant ->
                        grants.add(new GrantWitness(operation, field, grant.id(), grant.revision(), grant.expiresAt())));
            }
        }
        if (article.isPresent() && (!route.fields().contains(TextField.HEADLINE)
                || article.orElseThrow().body().isPresent() && !route.fields().contains(TextField.BODY))) return Optional.empty();
        return Optional.of(List.copyOf(grants));
    }

    private static Finding finding(RoutePolicy route, Watch watch, Claim claim, Article article, EventEvidence.Read evidence,
            List<GrantWitness> grants, Timing timing, ConstituentPlan.Result proof, StoryId story) {
        var authority = article.authority();
        if (authority == Authority.OFFICIAL_STATEMENT && (watch instanceof RelationshipWatch
                || !route.official().contains(new OfficialScope(story.publisher(), watch.target(), claim.component())))) {
            authority = Authority.UNVERIFIED;
        }
        var relevance = switch (watch) {
            case CompanyWatch ignored -> Relevance.DIRECT_BUSINESS;
            case RelationshipWatch ignored -> Relevance.CONTEXTUAL_EXPOSURE;
            case SectorWatch ignored -> Relevance.SECTOR_CONTEXT;
        };
        var certainty = certainty(authority, claim.assertion());
        boolean signed = relevance != Relevance.CONTEXTUAL_EXPOSURE
                && (certainty == Certainty.REPORTED || certainty == Certainty.SCOPED_OFFICIAL);
        return new Finding(claim.component(), claim.segment(), claim.assertion(),
                claim.sentiment() == Sentiment.CONDITIONAL || signed ? claim.sentiment() : Sentiment.UNCERTAIN,
                signed ? claim.materiality() : Materiality.UNRESOLVED,
                signed ? claim.severity() : Severity.UNRESOLVED,
                signed || claim.urgency() == Urgency.CONTINGENT ? claim.urgency() : Urgency.UNRESOLVED,
                certainty, authority, relevance, claim.channel(), claim.mention(), claim.clause(), claim.commentator(),
                claim.mentionedEntity(), claim.meaning(),
                new Support(evidence.observation().orElseThrow(), evidence.lineage(), grants, evidence.journalVisibleAt(), story,
                        article.attribution().origin(), article.attribution().reporting(), article.attribution().evidence(),
                        article.language(), article.document(), article.occurrence(), timing, proof));
    }

    private static Certainty certainty(Authority authority, Assertion assertion) {
        if (authority == Authority.OFFICIAL_STATEMENT && assertion == Assertion.DENIAL) return Certainty.DENIED;
        if (assertion == Assertion.ATTRIBUTED || authority == Authority.ATTRIBUTED_COMMENTARY || authority == Authority.OPINION) {
            return Certainty.ATTRIBUTED_OPINION;
        }
        if (assertion == Assertion.RUMOUR || assertion == Assertion.DENIAL || authority == Authority.RUMOUR
                || authority == Authority.UNVERIFIED) return Certainty.UNVERIFIED;
        return authority == Authority.OFFICIAL_STATEMENT ? Certainty.SCOPED_OFFICIAL : Certainty.REPORTED;
    }

    private static Optional<Timing> timing(Observation fact, Optional<Instant> journalVisibleAt, Cut cut,
            Optional<ContextModel.Target> domestic, Duration maxAge) {
        var clocks = fact.temporal().clocks();
        if (!List.of(Field.SOURCE_PUBLICATION, Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY).stream()
                .allMatch(field -> clocks.containsKey(field) && clocks.get(field).bounds().isPresent())) {
            return Optional.empty();
        }
        if ((fact.claim().change() == Change.CORRECTION || fact.claim().change() == Change.REVISION)
                && !clocks.containsKey(Field.SOURCE_REVISION) && !clocks.containsKey(Field.SOURCE_UPDATE)) return Optional.empty();
        var published = clocks.get(Field.SOURCE_PUBLICATION).bounds().orElseThrow();
        var decision = cut.decisionAt();
        var available = availability(clocks, journalVisibleAt);
        var window = domestic.flatMap(ContextModel.Target::session).flatMap(GlobalSession::window);
        var relation = window.map(session -> relation(published, session)).orElse(SessionTiming.UNRESOLVED);
        var availableRelation = window.map(session -> relation(available, session)).orElse(SessionTiming.UNRESOLVED);
        var close = window.map(Window::until);
        var remaining = window.filter(session -> session.contains(decision)).map(session -> Duration.between(decision, session.until()));
        return Optional.of(new Timing(published, available, Duration.between(published.earliest(), decision),
                Duration.between(available.latest(), decision), relation, availableRelation, close, remaining,
                domestic.map(ContextModel.Target::fit), maxAge));
    }

    private static Bounds availability(Map<Field, Stamp> clocks, Optional<Instant> journalVisibleAt) {
        var witnesses = new ArrayList<Bounds>();
        for (var field : List.of(Field.RECEIPT, Field.FIRST_KNOWN, Field.QUALIFICATION, Field.AVAILABILITY, Field.CONSUMER_DURABLE)) {
            Optional.ofNullable(clocks.get(field)).flatMap(Stamp::bounds).ifPresent(witnesses::add);
        }
        journalVisibleAt.map(time -> new Bounds(time, time)).ifPresent(witnesses::add);
        return new Bounds(witnesses.stream().map(Bounds::earliest).max(Instant::compareTo).orElseThrow(),
                witnesses.stream().map(Bounds::latest).max(Instant::compareTo).orElseThrow());
    }

    private static SessionTiming relation(Bounds published, Window target) {
        if (published.latest().isBefore(target.from())) return SessionTiming.BEFORE_TARGET_SESSION;
        if (!published.earliest().isBefore(target.until())) return SessionTiming.OUTSIDE_TARGET_SESSION;
        return target.contains(published.earliest()) && target.contains(published.latest())
                ? SessionTiming.IN_TARGET_SESSION : SessionTiming.CROSSES_SESSION_BOUNDARY;
    }

    private record TextMatch(Target target, String digest) { }

    private static Set<Group> possibleDuplicates(Snapshot snapshot) {
        var candidates = new LinkedHashMap<TextMatch, Map<Group, Boolean>>();
        snapshot.groups().forEach((group, items) -> {
            boolean proved = items.stream().anyMatch(item -> item.canonical() && item.event().equals(group.event()));
            items.forEach(item -> candidates.computeIfAbsent(new TextMatch(group.target(), item.textDigest()), ignored -> new LinkedHashMap<>())
                    .put(group, proved));
        });
        return candidates.values().stream().filter(groups -> groups.size() > 1 && groups.containsValue(false))
                .flatMap(groups -> groups.entrySet().stream().filter(entry -> !entry.getValue())
                        .map(Map.Entry::getKey)).collect(Collectors.toUnmodifiableSet());
    }

    private Event event(NewsModel.Request request, Group group, List<Interpreted> items, Optional<Snapshot> before,
            boolean possibleDuplicate, boolean identityConflict) {
        var reconciliation = reconcile(items);
        var findings = reconciliation.findings();
        var previous = before.map(snapshot -> relatedGroups(snapshot, group, items)).orElseGet(List::of);
        var earlier = previous.isEmpty() ? Optional.<Reconciliation>empty() : Optional.of(reconcile(previous));
        var novelty = (possibleDuplicate || identityConflict) && before.isPresent() ? Novelty.COMPARISON_UNAVAILABLE
                : novelty(group, items, before, earlier, reconciliation);
        var relations = EnumSet.noneOf(Relation.class);
        relations.addAll(reconciliation.relations());
        if (possibleDuplicate) relations.add(Relation.POSSIBLE_DUPLICATE);
        if (identityConflict) relations.add(Relation.CONTRADICTS);
        if (novelty == Novelty.CORRECTION) relations.add(Relation.AUTHORITATIVE_CORRECTION);
        if (novelty == Novelty.ADDITIONAL_COMPONENT) relations.add(Relation.ADDITIONAL_COMPONENT);
        if (request.deliveries().stream().filter(input -> sameEventDelivery(input, items)).count() > items.stream()
                .map(Interpreted::delivery).distinct().count()
                || items.stream().map(value -> value.delivery().edition().pointer().revision()).distinct().count() < items.size()) {
            relations.add(Relation.EXACT_REDELIVERY);
        }
        var refs = new LinkedHashSet<>(reconciliation.refs());
        var state = reconciliation.conflict() || identityConflict ? State.CONFLICTED
                : possibleDuplicate ? State.AMBIGUOUS_EVENT : State.QUALIFIED;
        var original = originalPublication(items).or(() -> originalPublication(previous));
        return new Event(group.event(), assessmentId(request, group, state, novelty, relations, findings, refs, original), group.target(),
                state, summary(findings, state != State.QUALIFIED), novelty, original, findings, relations, refs);
    }

    private static Optional<Bounds> originalPublication(List<Interpreted> items) {
        var originals = items.stream().flatMap(item -> item.findings().stream())
                .filter(finding -> finding.support().reporting() == Reporting.ORIGINAL
                        && finding.support().marker().claim().change() == Change.ORIGINAL)
                .map(finding -> finding.support().timing().published()).distinct().toList();
        return originals.size() == 1 ? Optional.of(originals.getFirst()) : Optional.empty();
    }

    private static boolean sameEventDelivery(Delivery input, List<Interpreted> items) {
        return items.stream().anyMatch(item -> item.delivery().equals(input));
    }

    private record Reconciliation(List<Finding> findings, Set<Relation> relations, Set<RevisionRef> refs,
            Set<StoryId> origins, Set<String> meanings, boolean conflict) { }

    private static Reconciliation reconcile(List<Interpreted> items) {
        var relations = EnumSet.noneOf(Relation.class);
        var refs = new LinkedHashSet<RevisionRef>();
        var originContent = new LinkedHashMap<StoryId, Interpreted>();
        var byOrigin = items.stream().sorted(Comparator.comparing((Interpreted item) -> article(item).attribution().reporting() != Reporting.ORIGINAL)
                .thenComparing(item -> item.delivery().edition().pointer().revision().revisionId().key())).toList();
        boolean divergentCopies = false;
        for (var item : byOrigin) {
            refs.add(item.delivery().edition().pointer().revision());
            var attribution = article(item).attribution();
            switch (attribution.reporting()) {
                case TRANSLATED -> relations.add(Relation.TRANSLATION);
                case REPRINT, SYNDICATED -> relations.add(Relation.REPRINT);
                default -> { }
            }
            var first = originContent.putIfAbsent(attribution.origin(), item);
            if (first != null && article(first).attribution().reporting() != Reporting.ORIGINAL
                    && !meaningSet(first.findings()).equals(meaningSet(item.findings()))) divergentCopies = true;
        }
        // Keep distinct contributors for audit. A copy with identical text supplies no independent support.
        var texts = new LinkedHashSet<String>();
        var findings = new ArrayList<Finding>();
        var origins = new LinkedHashSet<StoryId>();
        for (var item : originContent.values()) {
            if (!texts.add(item.textDigest())) {
                relations.add(Relation.REPRINT);
                continue;
            }
            if (article(item).attribution().reporting() == Reporting.ORIGINAL) origins.add(article(item).attribution().origin());
            var interpretations = new LinkedHashMap<String, Finding>();
            items.stream().filter(delivery -> delivery.delivery().edition().pointer().revision().equals(item.delivery().edition().pointer().revision()))
                    .flatMap(delivery -> delivery.findings().stream()).forEach(finding ->
                            interpretations.putIfAbsent(meaningKey(finding) + ":" + finding.relevance(), finding));
            findings.addAll(interpretations.values());
        }
        if (origins.size() > 1 && corroborated(findings)) relations.add(Relation.CORROBORATES);
        boolean conflict = divergentCopies || contradictory(findings);
        if (conflict) relations.add(Relation.CONTRADICTS);
        if (conflict) {
            // Retain claim-level evidence. The event-level sentiment abstains.
            return new Reconciliation(List.copyOf(findings), relations, refs, origins, meaningSet(findings), true);
        }
        var adjudicated = findings.stream().map(finding -> denied(finding, findings) ? disputed(finding) : finding).toList();
        return new Reconciliation(adjudicated, relations, refs, origins, meaningSet(adjudicated), false);
    }

    private static Article article(Interpreted item) {
        return item.delivery().edition().article().orElseThrow();
    }

    private static boolean corroborated(List<Finding> findings) {
        return findings.stream().filter(NewsEngine::factual).anyMatch(left -> findings.stream().filter(NewsEngine::factual)
                .anyMatch(right -> independent(left, right) && meaningKey(left).equals(meaningKey(right))));
    }

    private static boolean contradictory(List<Finding> findings) {
        return findings.stream().filter(NewsEngine::factual).anyMatch(left -> findings.stream().filter(NewsEngine::factual)
                .anyMatch(right -> independent(left, right) && componentKey(left).equals(componentKey(right))
                        && ((left.sentiment() == Sentiment.POSITIVE && right.sentiment() == Sentiment.NEGATIVE)
                            || (left.sentiment() == Sentiment.NEGATIVE && right.sentiment() == Sentiment.POSITIVE))));
    }

    private static boolean factual(Finding value) {
        return value.assertion() == Assertion.REPORTED && (value.certainty() == Certainty.REPORTED || value.certainty() == Certainty.SCOPED_OFFICIAL);
    }

    private static boolean independent(Finding left, Finding right) {
        return left.support().reporting() == Reporting.ORIGINAL && right.support().reporting() == Reporting.ORIGINAL
                && !left.support().story().publisher().equals(right.support().story().publisher());
    }

    private static boolean denied(Finding claim, List<Finding> findings) {
        return claim.certainty() != Certainty.DENIED && findings.stream().anyMatch(denial ->
                denial.certainty() == Certainty.DENIED && componentKey(claim).equals(componentKey(denial))
                        && denial.meaning().equals(claim.meaning()));
    }

    private static Finding disputed(Finding value) {
        return new Finding(value.component(), value.segment(), value.assertion(), Sentiment.UNCERTAIN, Materiality.UNRESOLVED,
                Severity.UNRESOLVED, Urgency.UNRESOLVED, Certainty.DISPUTED, value.sourceAuthority(), value.relevance(),
                value.possibleChannel(), value.subject(), value.clause(), value.commentator(), value.mentionedEntity(), value.meaning(), value.support());
    }

    private static String componentKey(Finding item) {
        var meaning = item.meaning();
        int polarity = meaning.lastIndexOf(':');
        return versionedSourceKey("news-component-v1", item.component().name(), item.segment().orElse(""),
                polarity < 0 ? meaning : meaning.substring(0, polarity));
    }

    private static String meaningKey(Finding item) {
        return versionedSourceKey("news-meaning-v1", componentKey(item), item.meaning(),
                item.assertion().name(), item.sentiment().name());
    }

    private static Set<String> meaningSet(List<Finding> findings) {
        return findings.stream().map(NewsEngine::meaningKey).collect(Collectors.toUnmodifiableSet());
    }

    private static List<Interpreted> relatedGroups(Snapshot snapshot, Group current, List<Interpreted> items) {
        var origins = items.stream().map(item -> article(item).attribution().origin()).collect(Collectors.toUnmodifiableSet());
        var proved = items.stream().anyMatch(Interpreted::canonical);
        return snapshot.groups().entrySet().stream().filter(entry -> entry.getKey().target().equals(current.target()))
                .filter(entry -> entry.getKey().event().equals(current.event())
                        || (!proved || entry.getValue().stream().noneMatch(Interpreted::canonical))
                            && entry.getValue().stream().anyMatch(item -> origins.contains(article(item).attribution().origin())))
                .flatMap(entry -> entry.getValue().stream()).distinct().toList();
    }

    private static Novelty novelty(Group group, List<Interpreted> current, Optional<Snapshot> before,
            Optional<Reconciliation> earlier, Reconciliation now) {
        if (before.isEmpty()) return Novelty.COMPARISON_NOT_REQUESTED;
        if (before.orElseThrow().reads().stream().anyMatch(item -> item.delivery().scope().watch().target().equals(group.target())
                && !Set.of(State.QUALIFIED, State.WITHDRAWN, State.LATER, State.SUPERSEDED, State.OUT_OF_SCOPE).contains(item.state()))) {
            return Novelty.COMPARISON_UNAVAILABLE;
        }
        if (earlier.isEmpty()) {
            if (current.stream().noneMatch(item -> article(item).attribution().reporting() == Reporting.ORIGINAL
                    && item.findings().getFirst().support().marker().claim().change() == Change.ORIGINAL)) {
                return Novelty.COMPARISON_UNAVAILABLE;
            }
            return now.conflict() ? Novelty.CONFLICT : Novelty.FIRST_IN_VIEW;
        }
        var prior = earlier.orElseThrow();
        if (now.conflict() != prior.conflict()) return now.conflict() ? Novelty.CONFLICT : Novelty.CONFLICT_RESOLVED;
        if (now.meanings().equals(prior.meanings())) {
            if (now.relations().contains(Relation.CORROBORATES) && !prior.origins().containsAll(now.origins())) {
                return Novelty.SUPPORT_ADDED;
            }
            return now.refs().equals(prior.refs()) ? Novelty.UNCHANGED : Novelty.REPEATED;
        }
        if (current.stream().flatMap(item -> item.findings().stream()).anyMatch(finding -> {
            var claim = finding.support().marker().claim();
            return (claim.change() == Change.CORRECTION || claim.change() == Change.REVISION) && !prior.refs().contains(claim.revision())
                    && finding.support().lineage().stream().anyMatch(parent -> prior.refs().contains(parent.reference()));
        })) return Novelty.CORRECTION;
        if (now.meanings().containsAll(prior.meanings())) return Novelty.ADDITIONAL_COMPONENT;
        return Novelty.DISAGREEMENT_ADDED;
    }

    private void withdrawals(NewsModel.Request request, Snapshot prior, Snapshot current, List<Event> events) {
        for (var entry : prior.groups().entrySet()) {
            var group = entry.getKey();
            if (!relatedGroups(current, group, entry.getValue()).isEmpty()) continue;
            var stories = new LinkedHashSet<StoryId>();
            entry.getValue().forEach(item -> {
                stories.add(item.delivery().edition().story());
                stories.add(article(item).attribution().origin());
            });
            var withdrawn = current.reads().stream().filter(read -> read.state() == State.WITHDRAWN)
                    .filter(read -> stories.contains(read.delivery().edition().story())).toList();
            var withdrawnStories = withdrawn.stream().map(read -> read.delivery().edition().story()).collect(Collectors.toUnmodifiableSet());
            if (entry.getValue().stream().anyMatch(item -> !withdrawnStories.contains(item.delivery().edition().story())
                    && !withdrawnStories.contains(article(item).attribution().origin()))) continue;
            var revisions = withdrawn.stream().map(read -> read.delivery().edition().pointer().revision()).collect(Collectors.toSet());
            var original = originalPublication(entry.getValue());
            events.add(new Event(group.event(), assessmentId(request, group, State.WITHDRAWN, Novelty.WITHDRAWAL, Set.of(),
                    List.of(), revisions, original), group.target(), State.WITHDRAWN, Sentiment.UNAVAILABLE, Novelty.WITHDRAWAL,
                    original, List.of(), Set.of(), revisions));
        }
    }

    private static Sentiment summary(List<Finding> findings, boolean conflict) {
        if (conflict) return Sentiment.UNCERTAIN;
        var values = findings.stream().map(Finding::sentiment).collect(Collectors.toSet());
        if (values.contains(Sentiment.MIXED) || values.contains(Sentiment.POSITIVE) && values.contains(Sentiment.NEGATIVE)) {
            return Sentiment.MIXED;
        }
        for (var candidate : List.of(Sentiment.POSITIVE, Sentiment.NEGATIVE, Sentiment.CONDITIONAL, Sentiment.UNCERTAIN, Sentiment.NEUTRAL)) {
            if (values.contains(candidate)) return candidate;
        }
        return Sentiment.UNAVAILABLE;
    }

    private String assessmentId(NewsModel.Request request, Group group, State state, Novelty novelty, Set<Relation> relations,
            List<Finding> findings, Set<RevisionRef> refs, Optional<Bounds> original) {
        var coordinates = new ArrayList<>(List.of(policy.version(), interpreterVersion, targetKey(group.target()), group.event(),
                request.cut().toString(), request.comparison().toString(), request.horizon().toString(), state.name(), novelty.name(),
                original.toString()));
        relations.stream().map(Enum::name).sorted().forEach(coordinates::add);
        refs.stream().map(ref -> ref.revisionId().key()).sorted().forEach(coordinates::add);
        for (var finding : findings) {
            coordinates.add(meaningKey(finding));
            coordinates.add(finding.certainty().name());
            coordinates.add(finding.materiality().name());
            coordinates.add(finding.severity().name());
            coordinates.add(finding.urgency().name());
            coordinates.add(finding.sourceAuthority().name());
            coordinates.add(finding.relevance().name());
            coordinates.add(finding.possibleChannel().map(Enum::name).orElse(""));
            coordinates.add(finding.subject().toString());
            coordinates.add(finding.clause().toString());
            coordinates.add(finding.commentator().toString());
            coordinates.add(finding.mentionedEntity().toString());
            var support = finding.support();
            coordinates.add(routes.get(support.revision().scope().dataset()).version());
            coordinates.add(support.occurrence().toString());
            coordinates.add(support.timing().toString());
            support.lineage().forEach(edition -> coordinates.add(edition.reference().revisionId().key()));
            var authority = support.scopeProof();
            authority.universe().proof().ifPresent(proof -> appendProof(coordinates, proof));
            for (var decision : authority.decisions()) {
                decision.identity().company().ifPresent(value -> appendProof(coordinates, value.proof()));
                decision.identity().aliases().forEach(value -> appendProof(coordinates, value.proof()));
                decision.sectors().assignments().forEach(value -> appendProof(coordinates, value.proof()));
                decision.sectors().taxonomies().forEach(value -> appendProof(coordinates, value.proof()));
                decision.association().ifPresent(value -> {
                    appendProof(coordinates, value.affectedIdentity());
                    appendProof(coordinates, value.relationship().proof());
                });
            }
        }
        return versionedSourceKey("news-assessment-v1", coordinates.toArray(String[]::new));
    }

    private static void appendProof(List<String> coordinates, ConstituentPlan.Proof proof) {
        coordinates.add(proof.publication().claim().revision().revisionId().key());
        coordinates.add(proof.journalVisibleAt().toString());
    }

    private static String targetKey(Target target) {
        return (target instanceof CompanyTarget ? "company:" : "sector:") + target.key();
    }

    private Map<Scope, CoverageView> coverage(NewsModel.Request request, Snapshot snapshot) {
        var result = new LinkedHashMap<Scope, CoverageView>();
        for (var scope : request.coverageScopes().stream().sorted(Comparator.comparing(Scope::key)).toList()) {
            var cut = request.cut();
            var route = routes.get(scope.dataset());
            if (route == null || !route.scopes().contains(scope.watch().kind()) || !route.geographies().contains(scope.geography())) {
                result.put(scope, emptyCoverage(Coverage.MISSING));
                continue;
            }
            var source = readers.get(scope.dataset());
            var span = new EventSpan(cut.decisionAt(), cut.decisionAt());
            if (planning.authority(scope.watch(), NewsPlanning.querySubject(scope.watch()), cut, span).isEmpty()) {
                result.put(scope, emptyCoverage(Coverage.MEMBERSHIP_UNAVAILABLE));
                continue;
            }
            if (!NewsEvidence.permits(route.dataset(), rights, cut, Operation.RESEARCH, "news-metadata")
                    || !NewsEvidence.permits(route.dataset(), rights, cut, Operation.DERIVE, "news-metadata")) {
                result.put(scope, emptyCoverage(Coverage.NOT_AUTHORIZED));
                continue;
            }
            var scoped = snapshot.reads().stream().filter(read -> read.delivery().scope().equals(scope)).toList();
            var monitors = request.monitors().stream().filter(monitor -> monitor.scope().equals(scope)).distinct().toList();
            var latest = latest(scoped);
            if (source == null || monitors.isEmpty()) {
                result.put(scope, coverageWithoutProof(scoped, latest));
                continue;
            }
            var active = monitors.stream().map(monitor -> monitorAuthorized(monitor, route, cut, source)
                    .map(binding -> new MonitorProof(monitor, binding))).flatMap(Optional::stream).toList();
            if (active.size() != 1) {
                result.put(scope, active.size() > 1 ? emptyCoverage(Coverage.CONFLICTED) : coverageWithoutProof(scoped, latest));
                continue;
            }
            var witness = active.getFirst();
            var monitor = witness.monitor();
            var state = switch (monitor.state()) {
                case FAILED -> Coverage.MONITORING_FAILED;
                case UNAVAILABLE -> Coverage.SOURCE_UNAVAILABLE;
                case PARTIAL -> Coverage.PARTIAL;
                case COMPLETE -> completeCoverage(monitor, scoped, source);
            };
            result.put(scope, new CoverageView(state, Optional.of(monitor.interval()), Optional.of(monitor.checked()),
                    latest, Optional.of(monitor.pointer().revision()), Optional.of(witness.binding())));
        }
        return Map.copyOf(result);
    }

    private record MonitorProof(Monitor monitor, EventEvidence.Binding binding) { }

    private static Optional<EventEvidence.Binding> monitorAuthorized(Monitor monitor, RoutePolicy route, Cut cut, EventEvidence source) {
        if (!monitor.routeVersion().equals(route.version()) || !monitor.checked().isBefore(cut.decisionAt())
                || Duration.between(monitor.interval().from(), monitor.interval().until()).compareTo(route.monitoringInterval()) != 0
                || Duration.between(monitor.checked(), cut.decisionAt()).compareTo(route.monitoringInterval()) > 0
                || monitor.delivered() > route.maximumStories()) return Optional.empty();
        var read = source.readAt(monitor.pointer(), cut);
        return read.status() == EventEvidence.Status.AVAILABLE && read.observation().orElseThrow().value()
                .equals(Optional.of(new Observation.PublicationReference(monitor.reference())))
                && read.observation().orElseThrow().temporal().clocks().getOrDefault(Field.RECEIPT, Stamp.unknown("missing-monitor-receipt"))
                        .bounds().filter(value -> !value.earliest().isBefore(monitor.checked())).isPresent() ? read.binding() : Optional.empty();
    }

    private static Coverage completeCoverage(Monitor monitor, List<Read> scoped, EventEvidence source) {
        var atCheck = new Cut(monitor.checked(), monitor.checked(), Mode.SYNTHETIC, Use.KNOWN_CONTEXT, Optional.empty());
        var arrivals = new ArrayList<Read>();
        boolean unresolved = false;
        for (var read : scoped) {
            if (Set.of(State.UNAUTHORIZED, State.CONFLICTED, State.INCOMPATIBLE, State.EXPIRED).contains(read.state())) {
                unresolved = true;
                continue;
            }
            var evidence = source.newsReceiptAt(read.delivery().edition().pointer(), atCheck);
            if (evidence.knownLater()) continue;
            var receipt = evidence.witness().map(com.zerored.gmie.evidence.DeliveryReceipt::received);
            if (receipt.isEmpty()) {
                unresolved = true;
                continue;
            }
            var bounds = receipt.orElseThrow();
            if (monitor.interval().contains(bounds.earliest()) && monitor.interval().contains(bounds.latest())) {
                arrivals.add(read);
            } else if (!bounds.latest().isBefore(monitor.interval().from()) && bounds.earliest().isBefore(monitor.interval().until())) {
                unresolved = true;
            }
        }
        long deliveries = arrivals.stream().map(read -> read.delivery().edition().pointer().revision()).distinct().count();
        if (deliveries > monitor.delivered()) return Coverage.CONFLICTED;
        if (unresolved || deliveries < monitor.delivered()) return Coverage.PARTIAL;
        if (monitor.delivered() == 0) return source.newsReceiptHistoryRetained(atCheck, monitor.interval().from())
                ? Coverage.NO_QUALIFYING_NEWS : Coverage.PARTIAL;
        return arrivals.stream().anyMatch(read -> read.state() == State.QUALIFIED) ? Coverage.OBSERVED : Coverage.FOUND_WITHHELD;
    }

    private static CoverageView coverageWithoutProof(List<Read> scoped, Optional<Instant> latest) {
        var state = scoped.stream().anyMatch(read -> read.state() == State.QUALIFIED) ? Coverage.PARTIAL
                : scoped.stream().anyMatch(read -> read.state() == State.UNAUTHORIZED) ? Coverage.NOT_AUTHORIZED
                : scoped.stream().anyMatch(read -> read.evidence().flatMap(EventEvidence.Read::observation).isPresent())
                        ? Coverage.FOUND_WITHHELD : Coverage.MISSING;
        return new CoverageView(state, Optional.empty(), Optional.empty(), latest, Optional.empty(), Optional.empty());
    }

    private static Optional<Instant> latest(List<Read> reads) {
        return reads.stream().flatMap(read -> read.interpretation().stream()).flatMap(item -> item.findings().stream())
                .map(finding -> finding.support().timing().published().latest()).max(Instant::compareTo);
    }

    private static CoverageView emptyCoverage(Coverage state) {
        return new CoverageView(state, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private List<Aggregate> aggregate(Cut cut, List<Event> events, Map<Scope, CoverageView> coverage, Snapshot snapshot) {
        var targets = new LinkedHashSet<Target>();
        events.stream().filter(event -> event.state() != State.WITHDRAWN).forEach(event -> targets.add(event.target()));
        var now = new EventSpan(cut.decisionAt(), cut.decisionAt());
        var watches = new LinkedHashSet<Watch>();
        coverage.keySet().forEach(scope -> watches.add(scope.watch()));
        snapshot.reads().forEach(read -> watches.add(read.delivery().scope().watch()));
        watches.stream().filter(watch -> planning.authority(watch, NewsPlanning.querySubject(watch), cut, now).isPresent())
                .forEach(watch -> targets.add(watch.target()));
        return targets.stream().sorted(Comparator.comparing(NewsEngine::targetKey)).map(target -> {
            var scoped = events.stream().filter(event -> event.target().equals(target)).toList();
            var statuses = coverage.entrySet().stream().filter(entry -> entry.getKey().watch().target().equals(target))
                    .map(entry -> entry.getValue().state()).collect(Collectors.toUnmodifiableSet());
            var signs = EnumSet.noneOf(Sentiment.class);
            for (var event : scoped) {
                if (event.state() == State.WITHDRAWN) continue;
                signs.add(event.sentiment());
                if (event.state() == State.QUALIFIED) event.findings().forEach(finding -> signs.add(finding.sentiment()));
            }
            var latest = latest(snapshot.reads().stream().filter(read -> read.delivery().scope().watch().target().equals(target)).toList());
            boolean unresolved = statuses.isEmpty() || statuses.stream().anyMatch(state ->
                    state != Coverage.OBSERVED && state != Coverage.NO_QUALIFYING_NEWS)
                    || scoped.stream().anyMatch(event -> event.state() == State.CONFLICTED || event.state() == State.AMBIGUOUS_EVENT
                        || event.findings().stream().anyMatch(finding -> finding.sentiment() == Sentiment.UNCERTAIN))
                    || snapshot.reads().stream().anyMatch(read -> read.delivery().scope().watch().target().equals(target)
                        && !Set.of(State.QUALIFIED, State.LATER, State.SUPERSEDED, State.WITHDRAWN).contains(read.state()));
            return new Aggregate(target, scoped, signs, unresolved, latest, statuses);
        }).toList();
    }

    private static Read blocked(Delivery delivery, State state) {
        return new Read(delivery, state, Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static Read rejected(Delivery delivery, State state, EventEvidence.Read evidence) {
        return new Read(delivery, state, Optional.empty(), Optional.of(evidence), Optional.empty());
    }

    private static State state(EventEvidence.Read read) {
        return switch (read.status()) {
            case AVAILABLE -> State.QUALIFIED;
            case WITHDRAWAL -> State.WITHDRAWN;
            case MISSING -> State.MISSING;
            case UNAUTHORIZED -> State.UNAUTHORIZED;
            case TEMPORAL -> read.knownLater() ? State.LATER : State.TEMPORAL;
            case STALE -> State.STALE;
            case SUPERSEDED, OTHER_EDITION -> State.SUPERSEDED;
            case UNRESOLVED, IDENTITY_CONFLICT -> State.CONFLICTED;
            case EXPIRED -> State.EXPIRED;
            case INCOMPATIBLE -> State.INCOMPATIBLE;
        };
    }
}

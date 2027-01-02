package com.zerored.gmie.consumer;

import static com.zerored.gmie.consumer.ConsumerAuthorization.sorted;
import static com.zerored.gmie.consumer.ConsumerAuthorization.witnesses;
import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.config.GmieProperties;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlan.Proof;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.consumer.ConsumerContract.*;
import com.zerored.gmie.consumer.ConsumerPolicy.Field;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.event.EventModel;
import com.zerored.gmie.news.NewsEngine;
import com.zerored.gmie.news.NewsModel;
import com.zerored.gmie.news.NewsPlanning.*;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Precision;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Provider-neutral constituent exchange. Its only output is a minimized, in-process fixture response. */
public final class ConsumerExchange {
    private final GmieProperties settings;
    private final ConsumerPolicy policy;
    private final ConsumerFixture fixture;
    private final ConstituentPlanner authority;
    private final NewsEngine news;
    private final Entitlement rights;
    private final Map<EventEvidence.Key, EventEvidence> readers;
    private final java.util.function.BiPredicate<NewsModel.Delivery, Cut> admitted;

    public ConsumerExchange(GmieProperties settings, ConsumerPolicy policy, ConsumerFixture fixture,
            ConstituentPlanner authority, NewsEngine news, Entitlement rights) {
        this(settings, policy, fixture, authority, news, rights, (delivery, cut) -> true);
    }

    /** An upstream selector can omit delivery plans that were not yet offered at the requested cut. */
    public ConsumerExchange(GmieProperties settings, ConsumerPolicy policy, ConsumerFixture fixture,
            ConstituentPlanner authority, NewsEngine news, Entitlement rights,
            java.util.function.BiPredicate<NewsModel.Delivery, Cut> admitted) {
        this.admitted = Objects.requireNonNull(admitted);
        this.settings = Objects.requireNonNull(settings);
        this.policy = Objects.requireNonNull(policy);
        this.fixture = Objects.requireNonNull(fixture);
        this.authority = Objects.requireNonNull(authority);
        this.news = Objects.requireNonNull(news);
        this.rights = Objects.requireNonNull(rights);
        if (settings.underlying() != GmieProperties.Underlying.NIFTY || settings.enabledProviders() == null
                || !settings.enabledProviders().isEmpty()) throw new IllegalArgumentException("Consumer exchange is synthetic NIFTY only");
        if (fixture.readers().stream().anyMatch(reader -> reader instanceof EventEvidence.Journal journal
                && journal.sourceGuard().filter(guard -> !guard.allowFixtureOutput()).isPresent())) {
            throw new IllegalArgumentException("Research-only source cannot enter consumer exchange");
        }
        this.readers = fixture.readers().stream().collect(Collectors.toUnmodifiableMap(EventEvidence::key, reader -> reader));
    }

    /** Trusted source scope, independent of which provenance fields a recipient can see. */
    public Set<com.zerored.gmie.source.SourceCatalog.DatasetId> evidenceDatasets() { return policy.sources().keySet(); }

    public Response retrieve(Request request) {
        if (!supported(request)) return response(request, ResponseState.INCOMPATIBLE, Optional.empty(), List.of(), List.of());
        var security = new ConsumerAuthorization(policy, rights);
        if (security.access(Optional.empty(), request.decision()).isEmpty()) {
            return response(request, ResponseState.AUTHORIZATION_DENIED, Optional.empty(), List.of(), List.of());
        }
        var targets = new LinkedHashMap<Target, Gate>();
        request.targets().forEach(selection -> targets.put(selection.target(), authorize(selection, request, security)));
        var scoped = fixture.scopes().stream().filter(scope -> {
            var gate = targets.get(scope.watch().target());
            return gate != null && gate.state() == State.QUALIFIED && request.categories().contains(category(scope));
        }).collect(Collectors.toUnmodifiableSet());
        var selected = assessment(request, scoped, request.decision(), request.comparison());
        var comparison = request.comparison().flatMap(cut -> assessment(request, scoped, cut, Optional.empty()));
        var items = targets.entrySet().stream().map(entry -> item(request, entry.getKey(), entry.getValue(), scoped,
                selected, comparison, security)).toList();
        var context = new ConsumerContext(fixture.context(), readers).references(request, security);
        return security.stable() ? response(request, ResponseState.AVAILABLE, selected, items, context)
                : response(request, ResponseState.SUPPORT_CHANGED, Optional.empty(), List.of(), List.of());
    }

    private boolean supported(Request request) {
        boolean horizon = switch (request.horizon()) {
            case EventModel.Forecast forecast -> settings.forecastMinutes().contains(forecast.minutes());
            case EventModel.Research research -> settings.researchWindows().contains(research.window());
        };
        return ConsumerContract.VERSION.equals(request.version()) && policy.version().equals(request.policyVersion())
                && request.role() == Role.CONSTITUENT_ENGINE && request.purpose() == Purpose.HISTORICAL_FEATURE_RESEARCH
                && ConstituentAuthority.INDEX.equals(request.index()) && request.targets().size() <= policy.maximumTargets() && horizon;
    }

    private Optional<NewsModel.Assessment> assessment(Request request, Set<Scope> scopes, Cut cut, Optional<Cut> comparison) {
        if (scopes.isEmpty()) return Optional.empty();
        return Optional.of(news.assess(new NewsModel.Request(cut, comparison, request.horizon(),
                fixture.deliveries().stream().filter(input -> scopes.contains(input.scope()) && admitted.test(input, cut)).toList(), scopes,
                fixture.monitors().stream().filter(monitor -> scopes.contains(monitor.scope())).toList())));
    }

    private record Gate(State state, Optional<Authority> authority, List<GrantRef> grants) { }
    private record Released(EvidenceRef reference, EventEvidence.Read read, List<GrantRef> grants) { }
    private record Prior(NewsModel.Event event, List<GrantRef> grants) { }
    private record Proofs(NewsModel.State state, List<Released> released) { }

    private Gate authorize(Selection selection, Request request, ConsumerAuthorization security) {
        var target = selection.target();
        var access = security.access(Optional.of(target), request.decision());
        if (access.isEmpty()) return new Gate(State.AUTHORIZATION_DENIED, Optional.empty(), List.of());
        var company = target instanceof CompanyTarget member ? member.company() : policy.sectorWitnesses().get((SectorTarget) target);
        if (company == null) return new Gate(State.UNSUPPORTED_TAXONOMY, Optional.empty(), access.orElseThrow());
        var selector = selection.alias().<ConstituentPlan.Selector>map(value -> value).orElseGet(() -> new ConstituentPlan.Company(company));
        var plan = authority.plan(new ConstituentPlan.Request(request.index(), request.decision(), request.effective(),
                List.of(new ConstituentPlan.Mention(selector, ConstituentPlan.MentionRole.DIRECT_SUBJECT, Optional.empty()))));
        var decision = plan.decisions().getFirst();
        var state = authorityState(plan, decision, company);
        var proofs = new ArrayList<Proof>();
        plan.universe().proof().ifPresent(proofs::add);
        decision.identity().company().ifPresent(value -> proofs.add(value.proof()));
        decision.identity().aliases().forEach(value -> proofs.add(value.proof()));
        var grants = new ArrayList<>(access.orElseThrow());
        if (!authorizeProofs(proofs, target, request.decision(), security, grants)) {
            return new Gate(State.AUTHORIZATION_DENIED, Optional.empty(), access.orElseThrow());
        }
        var assignments = assignments(decision.sectors(), target, request.decision(), security, grants);
        if (target instanceof SectorTarget && state == State.QUALIFIED && assignments.isEmpty()) state = State.UNSUPPORTED_TAXONOMY;
        var view = new Authority(decision.state(), decision.atOccurrence(), decision.atDecision(),
                plan.universe().coverage().filter(value -> value == ConstituentAuthority.Completeness.COMPLETE_DECLARED_FIXTURE_COHORT)
                        .map(value -> CohortCoverage.COMPLETE_DECLARED_FIXTURE_COHORT),
                plan.referencePolicy(), plan.universe().proof().map(ConsumerExchange::reference),
                target instanceof CompanyTarget && state == State.QUALIFIED
                        ? decision.identity().company().map(item -> reference(item.proof())) : Optional.empty(),
                state == State.QUALIFIED ? assignments : List.of(), sorted(grants));
        return new Gate(state, Optional.of(view), sorted(grants));
    }

    private static State authorityState(ConstituentPlan.Result plan, ConstituentPlan.Decision decision,
            ConstituentAuthority.CompanyId expected) {
        if (decision.state() == ConstituentPlan.State.AMBIGUOUS) return State.AMBIGUOUS_IDENTITY;
        if (decision.state() == ConstituentPlan.State.UNAUTHORIZED) return State.AUTHORIZATION_DENIED;
        if (Set.of(ConstituentPlan.State.HISTORICALLY_UNAVAILABLE, ConstituentPlan.State.TEMPORALLY_UNCERTAIN).contains(decision.state())) {
            return State.TEMPORALLY_UNAVAILABLE;
        }
        if (decision.identity().company().filter(value -> !value.definition().company().equals(expected)).isPresent()) return State.SCOPE_MISMATCH;
        if (plan.independentTargets().contains(expected)) return State.QUALIFIED;
        return decision.atDecision() == ConstituentAuthority.MembershipStatus.NON_MEMBER
                || decision.atOccurrence() == ConstituentAuthority.MembershipStatus.NON_MEMBER ? State.EXCLUDED : State.MEMBERSHIP_UNAVAILABLE;
    }

    private static List<Assignment> assignments(ConstituentPlan.SectorView sectors, Target target, Cut cut,
            ConsumerAuthorization security, List<GrantRef> grants) {
        var allowed = new ArrayList<Assignment>();
        if (sectors.state() != ConstituentPlan.State.QUALIFIED) return List.of();
        for (var value : sectors.assignments()) {
            var definition = value.definition();
            var sector = new SectorTarget(definition.taxonomy(), definition.version(), definition.taxon());
            if (target instanceof SectorTarget && !target.equals(sector)) continue;
            sectors.taxonomies().stream().filter(it -> it.definition().subject().equals(definition.taxonomySubject()))
                    .findFirst().ifPresent(taxonomy -> {
                        if (authorizeProofs(List.of(value.proof(), taxonomy.proof()), target, cut, security, grants)) {
                            allowed.add(new Assignment(sector, definition.classification(), reference(value.proof()), reference(taxonomy.proof())));
                        }
                    });
        }
        return List.copyOf(allowed);
    }

    private static boolean authorizeProofs(List<Proof> proofs, Target target, Cut cut, ConsumerAuthorization security,
            List<GrantRef> grants) {
        var combined = new ArrayList<GrantRef>();
        for (var proof : proofs) {
            var access = security.evidence(proof.publication().claim().revision().scope().dataset(), Optional.of(target), cut);
            if (access.isEmpty()) return false;
            combined.addAll(access.orElseThrow());
            combined.addAll(witnesses(proof.grants()));
        }
        grants.addAll(combined);
        return true;
    }

    private Item item(Request request, Target target, Gate gate, Set<Scope> scopes, Optional<NewsModel.Assessment> selected,
            Optional<NewsModel.Assessment> comparison, ConsumerAuthorization security) {
        if (gate.state() != State.QUALIFIED) {
            return result(request, target, gate, gate.state(), List.of(), List.of(), List.of(), false, security, gate.grants());
        }
        var targetScopes = scopes.stream().filter(scope -> scope.watch().target().equals(target))
                .sorted(Comparator.comparing(ConsumerExchange::scopeId)).toList();
        var coverage = targetScopes.stream().map(scope -> coverage(scope, selected, request, security)).toList();
        var dispositions = new ArrayList<>(dispositions(selected, target, request.decision(), security));
        var grants = new ArrayList<>(gate.grants());
        coverage.forEach(view -> grants.addAll(view.grants()));
        var events = new ArrayList<Event>();
        if (selected.filter(value -> value.state() == NewsModel.State.QUALIFIED).isPresent()) {
            var assessment = selected.orElseThrow();
            var earlier = previous(comparison, assessment, target, request, security);
            if (earlier.isEmpty()) {
                dispositions.add(new Disposition("comparison-withheld", category(target), NewsModel.State.ABSTAINED));
            } else {
                for (var event : assessment.events()) {
                    if (!event.target().equals(target) || event.state() != NewsModel.State.WITHDRAWN && !within(event, request)) continue;
                    var proofs = releases(event, target, request.decision(), security, assessment.bindings());
                    if (proofs.state() != NewsModel.State.QUALIFIED) {
                        dispositions.add(new Disposition("projection-withheld", category(target), proofs.state()));
                        continue;
                    }
                    var projected = project(event, target, request, security, earlier.orElseThrow(), proofs.released());
                    projected.ifPresent(events::add);
                    if (projected.isEmpty()) {
                        dispositions.add(new Disposition("projection-withheld", category(target), NewsModel.State.ABSTAINED));
                    }
                }
                unresolvedReplacements(assessment, target, request, security, earlier.orElseThrow(), events);
            }
        }
        events.forEach(event -> grants.addAll(event.grants()));
        boolean complete = !coverage.isEmpty() && coverage.stream().allMatch(view ->
                view.state() == CoverageState.OBSERVED || view.state() == CoverageState.NO_QUALIFYING_NEWS);
        boolean unresolved = !complete || events.stream().anyMatch(value -> value.state() == EventState.CONFLICT
                || value.state() == EventState.UNRESOLVED_REPLACEMENT)
                || dispositions.stream().anyMatch(value -> degraded(value.state()));
        State state = state(unresolved, events, dispositions);
        boolean sufficient = request.coverage() == CoverageRequirement.COMPLETE_DECLARED_SCOPES
                ? complete && !unresolved : !events.isEmpty() && events.stream().anyMatch(value ->
                    value.state() == EventState.QUALIFIED || value.state() == EventState.CORRECTION) || complete && !unresolved;
        return result(request, target, gate, state, events, coverage, dispositions, sufficient, security, grants);
    }

    private static State state(boolean unresolved, List<Event> events, List<Disposition> dispositions) {
        if (!unresolved) return State.QUALIFIED;
        if (events.isEmpty()) {
            if (dispositions.stream().anyMatch(value -> value.state() == NewsModel.State.EXPIRED || value.state() == NewsModel.State.MISSING)) {
                return State.HISTORICAL_EVIDENCE_UNAVAILABLE;
            }
            if (dispositions.stream().anyMatch(value -> value.state() == NewsModel.State.TEMPORAL || value.state() == NewsModel.State.LATER)) {
                return State.TEMPORALLY_UNAVAILABLE;
            }
        }
        return State.DEGRADED;
    }

    private static boolean degraded(NewsModel.State state) {
        return switch (state) {
            case QUALIFIED, WITHDRAWN, SUPERSEDED, LATER, OUT_OF_SCOPE, ORIGIN_WITHDRAWN -> false;
            default -> true;
        };
    }

    private Optional<List<Prior>> previous(Optional<NewsModel.Assessment> history, NewsModel.Assessment current,
            Target target, Request request, ConsumerAuthorization security) {
        if (history.isEmpty()) return Optional.of(List.of());
        var earlier = history.orElseThrow();
        if (earlier.state() != NewsModel.State.QUALIFIED) return Optional.empty();
        var historyCut = request.comparison().orElseThrow();
        var matched = new ArrayList<Prior>();
        for (var event : earlier.events()) {
            if (!event.target().equals(target)) continue;
            var proofs = releases(event, target, historyCut, security, current.comparisonBindings());
            if (proofs.state() != NewsModel.State.QUALIFIED || event.contributors().stream().anyMatch(revision ->
                    !Objects.equals(earlier.bindings().get(revision), current.comparisonBindings().get(revision)))) return Optional.empty();
            var grants = new ArrayList<GrantRef>();
            proofs.released().forEach(release -> grants.addAll(release.grants()));
            if (!event.findings().stream().allMatch(value -> authorizeProofs(supportProofs(value.support().scopeProof()),
                    target, historyCut, security, grants))) return Optional.empty();
            if (event.state() == NewsModel.State.QUALIFIED && within(event, request)) matched.add(new Prior(event, sorted(grants)));
        }
        return Optional.of(List.copyOf(matched));
    }

    private static boolean within(NewsModel.Event event, Request request) {
        return !event.findings().isEmpty() && event.findings().stream().allMatch(finding -> inside(finding.support().occurrence(), request.effective()));
    }

    private static boolean inside(ConstituentPlan.EventSpan event, ConstituentPlan.EventSpan scope) {
        return !event.from().isBefore(scope.from()) && !event.through().isAfter(scope.through());
    }

    private Optional<Event> project(NewsModel.Event event, Target target, Request request, ConsumerAuthorization security,
            List<Prior> previous, List<Released> proofs) {
        var earlier = previous.stream().filter(prior -> related(prior.event(), event)).toList();
        boolean withdrawal = event.state() == NewsModel.State.WITHDRAWN;
        if (withdrawal ? earlier.size() != 1 : !within(event, request)) return Optional.empty();
        var findings = new ArrayList<Finding>();
        for (var value : event.findings()) {
            var finding = finding(value, event.originalPublication(), target, request, security);
            if (finding.isEmpty()) return Optional.empty();
            findings.add(finding.orElseThrow());
        }
        var grants = new ArrayList<GrantRef>();
        proofs.forEach(released -> grants.addAll(released.grants()));
        findings.forEach(finding -> grants.addAll(finding.grants()));
        if (earlier.size() == 1) grants.addAll(earlier.getFirst().grants());
        var state = switch (event.state()) {
            case WITHDRAWN -> EventState.WITHDRAWAL;
            case CONFLICTED, AMBIGUOUS_EVENT -> EventState.CONFLICT;
            default -> event.novelty() == EventModel.Novelty.CORRECTION || proofs.stream().anyMatch(
                    value -> value.reference().predecessor().isPresent()
                    && Set.of(Observation.Change.CORRECTION, Observation.Change.REVISION)
                            .contains(value.read().observation().orElseThrow().claim().change()))
                            ? EventState.CORRECTION : EventState.QUALIFIED;
        };
        var prior = earlier.size() == 1 ? Optional.of(earlier.getFirst().event()) : Optional.<NewsModel.Event>empty();
        return Optional.of(new Event(event.id(), Optional.of(event.assessmentId()), state,
                withdrawal ? Optional.empty() : Optional.of(event.sentiment()), event.novelty(),
                prior.map(NewsModel.Event::id), prior.map(NewsModel.Event::assessmentId), event.originalPublication(),
                proofs.stream().map(Released::reference).toList(), findings, sorted(grants)));
    }

    private static boolean related(NewsModel.Event previous, NewsModel.Event current) {
        return previous.id().equals(current.id()) || current.contributors().stream().anyMatch(previous.contributors()::contains)
                || current.findings().stream().flatMap(finding -> finding.support().lineage().stream())
                    .map(Eligibility.Edition::reference).anyMatch(previous.contributors()::contains);
    }

    private Proofs releases(NewsModel.Event event, Target target, Cut cut, ConsumerAuthorization security,
            Map<RevisionRef, EventEvidence.Binding> bindings) {
        var released = new ArrayList<Released>();
        for (var revision : event.contributors().stream().sorted(Comparator.comparing(value -> value.revisionId().key())).toList()) {
            var item = release(new EventEvidence.Pointer(revision, SourceCatalog.Category.PUBLICATION, Optional.empty()),
                    Optional.of(target), cut, security);
            if (item.isEmpty()) return new Proofs(NewsModel.State.MISSING, List.of());
            var binding = bindings.get(revision);
            if (!matches(item.orElseThrow(), binding)) return new Proofs(NewsModel.State.CONFLICTED, List.of());
            released.add(item.orElseThrow());
        }
        return new Proofs(released.isEmpty() ? NewsModel.State.MISSING : NewsModel.State.QUALIFIED, List.copyOf(released));
    }

    private static boolean matches(Released released, EventEvidence.Binding binding) {
        return binding != null && released.read().binding().filter(binding::equals).isPresent();
    }

    private Optional<Released> release(EventEvidence.Pointer pointer, Optional<Target> target, Cut cut, ConsumerAuthorization security) {
        var grant = security.evidence(pointer.key().dataset(), target, cut);
        var reader = readers.get(pointer.key());
        if (grant.isEmpty() || reader == null) return Optional.empty();
        var read = reader.readAt(pointer, cut);
        if (read.status() != EventEvidence.Status.AVAILABLE && read.status() != EventEvidence.Status.WITHDRAWAL) return Optional.empty();
        var grants = new ArrayList<>(grant.orElseThrow());
        grants.addAll(witnesses(read.grants()));
        return Optional.of(new Released(reference(read.observation().orElseThrow(), read.lineage(), read.journalVisibleAt()), read, sorted(grants)));
    }

    static EvidenceRef reference(Observation observation, List<Eligibility.Edition> lineage, Optional<Instant> visible) {
        var claim = observation.claim();
        return new EvidenceRef(claim.revision().revisionId().key(), claim.predecessor().map(value -> value.revisionId().key()),
                lineage.stream().map(value -> value.reference().revisionId().key()).toList(), visible);
    }

    private Optional<Finding> finding(NewsModel.Finding value, Optional<TemporalEvidence.Bounds> originalPublication,
            Target target, Request request, ConsumerAuthorization security) {
        var support = value.support();
        var source = support.revision().scope().dataset();
        var grants = new ArrayList<>(witnesses(support.grants()));
        if (!authorizeProofs(supportProofs(support.scopeProof()), target, request.decision(), security, grants)) return Optional.empty();
        var provenance = security.exchange(Optional.of(target), request.decision(), Field.PROVENANCE);
        var sourceProvenance = security.source(source, Optional.of(target), request.decision(), Field.PROVENANCE);
        boolean disclose = provenance.isPresent() && sourceProvenance.isPresent();
        Optional<Publication> publication = Optional.empty();
        if (disclose) {
            grants.addAll(provenance.orElseThrow());
            grants.addAll(sourceProvenance.orElseThrow());
            var route = support.marker().provenance().orElseThrow().route();
            publication = Optional.of(new Publication(source.provider().name(), source.name(), route.name(),
                    support.story().publisher(), support.story().nativeId(), support.origin().publisher(), support.origin().nativeId(), support.reporting()));
        }

        var decision = support.scopeProof().decisions().getFirst();
        var relationship = decision.association().map(link -> {
            var definition = link.relationship().definition();
            var actorAccess = security.source(link.relationship().proof().publication().claim().revision().scope().dataset(),
                    Optional.of(target), request.decision(), Field.PROVENANCE);
            boolean discloseActor = disclose && actorAccess.isPresent();
            if (discloseActor) grants.addAll(actorAccess.orElseThrow());
            return new Relation(definition.relation(), definition.from().equals(definition.contextualActor()),
                    discloseActor ? Optional.of(definition.contextualActor().value()) : Optional.empty(), reference(link.relationship().proof()));
        });
        var timing = new Timing(support.occurrence(), originalPublication, clock(support.marker(), TemporalEvidence.Field.SOURCE_PUBLICATION),
                clock(support.marker(), TemporalEvidence.Field.RECEIPT), clock(support.marker(), TemporalEvidence.Field.FIRST_KNOWN),
                clock(support.marker(), TemporalEvidence.Field.QUALIFICATION), support.timing().availability(), support.timing().publicationAge());
        return Optional.of(new Finding(value.component(), value.assertion(), value.sentiment(),
                value.materiality(), value.severity(), value.urgency(), value.certainty(), value.relevance(), value.possibleChannel(),
                disclose ? value.segment() : Optional.empty(), relationship, reference(support.marker(), support.lineage(), support.journalVisibleAt()),
                publication, timing, sorted(grants)));
    }

    private static Clock clock(Observation fact, TemporalEvidence.Field field) {
        var stamp = fact.temporal().clocks().get(field);
        return new Clock(stamp.bounds().orElseThrow(), stamp.precision());
    }

    private static List<Proof> supportProofs(ConstituentPlan.Result plan) {
        var result = new ArrayList<Proof>();
        plan.universe().proof().ifPresent(result::add);
        for (var decision : plan.decisions()) {
            decision.identity().company().ifPresent(value -> result.add(value.proof()));
            decision.identity().aliases().forEach(value -> result.add(value.proof()));
            decision.sectors().assignments().forEach(value -> result.add(value.proof()));
            decision.sectors().taxonomies().forEach(value -> result.add(value.proof()));
            decision.association().ifPresent(value -> {
                result.add(value.affectedIdentity());
                result.add(value.relationship().proof());
            });
        }
        return result.stream().distinct().toList();
    }

    private void unresolvedReplacements(NewsModel.Assessment current, Target target, Request request, ConsumerAuthorization security,
            List<Prior> earlier, List<Event> output) {
        for (var prior : earlier) {
            if (output.stream().anyMatch(event -> event.economicId().equals(prior.event().id())
                    || event.previousNewsAssessmentId().filter(prior.event().assessmentId()::equals).isPresent())) continue;
            var superseded = current.sources().stream().filter(value -> value.scope().watch().target().equals(target)
                    && value.state() == NewsModel.State.SUPERSEDED && prior.event().contributors().contains(value.edition())).toList();
            if (superseded.isEmpty()) continue;
            var replacement = current.sources().stream().filter(value -> value.scope().watch().target().equals(target)
                    && value.state() != NewsModel.State.SUPERSEDED && superseded.stream().anyMatch(old -> old.edition().sameSubject(value.edition())))
                    .map(value -> release(new EventEvidence.Pointer(value.edition(), SourceCatalog.Category.PUBLICATION, Optional.empty()),
                            Optional.of(target), request.decision(), security)
                            .filter(released -> matches(released, current.bindings().get(value.edition())))).flatMap(Optional::stream)
                    .filter(value -> value.read().status() == EventEvidence.Status.AVAILABLE).distinct().toList();
            var grants = new ArrayList<>(prior.grants());
            replacement.forEach(value -> grants.addAll(value.grants()));
            output.add(new Event(prior.event().id(), Optional.empty(), EventState.UNRESOLVED_REPLACEMENT, Optional.empty(),
                    EventModel.Novelty.COMPARISON_UNAVAILABLE, Optional.of(prior.event().id()), Optional.of(prior.event().assessmentId()),
                    prior.event().originalPublication(),
                    replacement.stream().map(Released::reference).toList(), List.of(), sorted(grants)));
        }
    }

    private Coverage coverage(Scope scope, Optional<NewsModel.Assessment> assessment, Request request, ConsumerAuthorization security) {
        var grant = security.evidence(scope.dataset(), Optional.of(scope.watch().target()), request.decision());
        if (grant.isEmpty()) return blankCoverage(scope, CoverageState.AUTHORIZATION_DENIED);
        var proof = assessment.map(value -> value.coverage().get(scope));
        if (proof.isEmpty()) return blankCoverage(scope, CoverageState.MISSING);
        var record = proof.orElseThrow();
        var assessed = assessment.orElseThrow();
        if (record.latestPublication().isPresent()) {
            // Publication freshness comes from article reads, while the monitoring claim has its own witness.
            var publications = assessed.sources().stream().filter(value -> value.scope().equals(scope)
                    && value.state() == NewsModel.State.QUALIFIED).map(NewsModel.SourceStatus::edition).distinct().toList();
            for (var edition : publications) {
                var publication = release(new EventEvidence.Pointer(edition, SourceCatalog.Category.PUBLICATION, Optional.empty()),
                        Optional.of(scope.watch().target()), request.decision(), security);
                if (publication.isEmpty()) return blankCoverage(scope, CoverageState.PARTIAL);
                if (!matches(publication.orElseThrow(), assessed.bindings().get(edition))) return blankCoverage(scope, CoverageState.CONFLICT);
            }
        }
        var state = switch (record.state()) {
            case OBSERVED -> CoverageState.OBSERVED;
            case NO_QUALIFYING_NEWS -> CoverageState.NO_QUALIFYING_NEWS;
            case FOUND_WITHHELD -> CoverageState.FOUND_WITHHELD;
            case PARTIAL -> CoverageState.PARTIAL;
            case MISSING -> CoverageState.MISSING;
            case MONITORING_FAILED -> CoverageState.MONITORING_FAILED;
            case SOURCE_UNAVAILABLE -> CoverageState.SOURCE_UNAVAILABLE;
            case NOT_AUTHORIZED -> CoverageState.AUTHORIZATION_DENIED;
            case MEMBERSHIP_UNAVAILABLE -> CoverageState.MEMBERSHIP_UNAVAILABLE;
            case CONFLICTED -> CoverageState.CONFLICT;
        };
        var monitor = record.monitoringEdition().flatMap(edition -> release(
                new EventEvidence.Pointer(edition, SourceCatalog.Category.PUBLICATION, Optional.empty()),
                Optional.of(scope.watch().target()), request.decision(), security));
        if (record.monitoringEdition().isPresent() && monitor.isEmpty()) return blankCoverage(scope, CoverageState.PARTIAL);
        if (monitor.filter(value -> !matches(value, record.monitoringBinding().orElse(null))).isPresent()) {
            return blankCoverage(scope, CoverageState.CONFLICT);
        }
        var grants = new ArrayList<>(grant.orElseThrow());
        monitor.ifPresent(value -> grants.addAll(value.grants()));
        return new Coverage(scopeId(scope), category(scope), scope.geography(), state, record.interval(), record.checked(),
                record.latestPublication(), monitor.map(Released::reference), sorted(grants));
    }

    private static Coverage blankCoverage(Scope scope, CoverageState state) {
        return new Coverage(scopeId(scope), category(scope), scope.geography(), state, Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), List.of());
    }

    private static List<Disposition> dispositions(Optional<NewsModel.Assessment> assessment, Target target, Cut cut,
            ConsumerAuthorization security) {
        return assessment.stream().flatMap(value -> value.sources().stream())
                .filter(value -> value.scope().watch().target().equals(target))
                .map(value -> new Disposition(scopeId(value.scope()), category(value.scope()),
                        security.evidence(value.scope().dataset(), Optional.of(target), cut).isPresent()
                                ? value.state() : NewsModel.State.UNAUTHORIZED))
                .distinct().sorted(Comparator.comparing(Disposition::scope).thenComparing(value -> value.state().name())).toList();
    }

    private static Category category(Scope scope) {
        return switch (scope.watch().kind()) {
            case COMPANY, ALIAS -> Category.COMPANY_NEWS;
            case RELATIONSHIP -> Category.RELATIONSHIP_NEWS;
            case SECTOR -> Category.SECTOR_NEWS;
        };
    }

    private static Category category(Target target) {
        return target instanceof SectorTarget ? Category.SECTOR_NEWS : Category.COMPANY_NEWS;
    }

    private static String scopeId(Scope scope) {
        return versionedSourceKey("consumer-monitor-v1", scope.dataset().provider().name(), scope.dataset().name(),
                scope.watch().key(), scope.geography().name());
    }

    private Item result(Request request, Target target, Gate gate, State state, List<Event> events, List<Coverage> coverage,
            List<Disposition> dispositions, boolean sufficient, ConsumerAuthorization security, List<GrantRef> grants) {
        var stableGrants = sorted(grants);
        var stableEvents = events.stream().sorted(Comparator.comparing(Event::economicId)
                .thenComparing(event -> event.newsAssessmentId().orElse(""))).toList();
        var id = versionedSourceKey("consumer-assessment-v1", request.version(), request.policyVersion(), policy.consumer(),
                request.role().name(), request.purpose().name(), request.index(), ConsumerPolicy.targetKey(target),
                request.decision().toString(), request.comparison().toString(), request.effective().toString(), request.horizon().toString(),
                request.categories().stream().sorted().toList().toString(), request.coverage().name(), state.name(), Boolean.toString(sufficient),
                gate.authority().toString(), stableEvents.toString(), coverage.toString(), dispositions.toString(), stableGrants.toString());
        var consumer = gate.state() == State.QUALIFIED ? consumerAvailability(request, target, id, security) : Optional.<ConsumerAvailability>empty();
        var allGrants = new ArrayList<>(stableGrants);
        consumer.ifPresent(value -> allGrants.addAll(value.grants()));
        return new Item(id, target, state, gate.authority(), stableEvents, coverage, dispositions, sufficient, sorted(allGrants),
                allGrants.stream().map(GrantRef::expires).min(Instant::compareTo), consumer);
    }

    private Optional<ConsumerAvailability> consumerAvailability(Request request, Target target, String assessmentId,
            ConsumerAuthorization security) {
        if (request.consumerKnowledge().isEmpty()) return Optional.empty();
        var cut = request.consumerKnowledge().orElseThrow();
        var permission = security.exchange(Optional.of(target), cut, Field.AVAILABILITY);
        if (permission.isEmpty()) return Optional.empty();
        var qualified = new ArrayList<ConsumerAvailability>();
        for (var witness : fixture.availability()) {
            if (!witness.consumer().equals(policy.consumer()) || !witness.version().equals(request.version())
                    || !witness.target().equals(target) || !witness.assessmentId().equals(assessmentId)
                    || !witness.available().isAfter(request.decision().decisionAt())) continue;
            var reader = readers.get(witness.pointer().key());
            if (reader == null || !reader.schema().equals(SourceCatalog.CONSUMER_WITNESS_SCHEMA)) continue;
            var source = security.source(witness.pointer().key().dataset(), Optional.of(target), cut, Field.AVAILABILITY);
            var released = release(witness.pointer(), Optional.of(target), cut, security);
            if (source.isEmpty() || released.isEmpty()) continue;
            var fact = released.orElseThrow().read().observation().orElseThrow();
            var clock = fact.temporal().clocks().get(TemporalEvidence.Field.CONSUMER_DURABLE);
            if (!fact.value().equals(Optional.of(new Observation.PublicationReference(witness.reference())))
                    || clock == null || clock.precision() != Precision.EXACT
                    || !clock.bounds().orElseThrow().latest().equals(witness.available())) continue;
            var grants = new ArrayList<>(permission.orElseThrow());
            grants.addAll(source.orElseThrow());
            grants.addAll(released.orElseThrow().grants());
            qualified.add(new ConsumerAvailability(witness.available(), cut, released.orElseThrow().reference(), sorted(grants)));
        }
        var distinct = qualified.stream().distinct().toList();
        return distinct.size() == 1 ? Optional.of(distinct.getFirst()) : Optional.empty();
    }

    private static Response response(Request request, ResponseState state, Optional<NewsModel.Assessment> news,
            List<Item> items, List<Context> context) {
        return new Response(ConsumerContract.VERSION, request.policyVersion(), request.attemptId(), request.role(), request.purpose(),
                request.index(), request.decision(), request.effective(), request.comparison(), request.horizon(), request.categories(),
                request.coverage(), state, news.map(NewsModel.Assessment::policy), news.map(NewsModel.Assessment::interpreter), items, context);
    }

    private static EvidenceRef reference(Proof proof) {
        return reference(proof.publication(), proof.lineage(), proof.journalVisibleAt());
    }
}

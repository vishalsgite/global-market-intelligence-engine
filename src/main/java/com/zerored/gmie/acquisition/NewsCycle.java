package com.zerored.gmie.acquisition;

import static com.zerored.gmie.acquisition.ProviderRequest.Product.UPSTOX_INSTRUMENT_NEWS;
import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.acquisition.NewsReceipt.Outcome;
import com.zerored.gmie.acquisition.OperationalIngestion.NewsLink;
import com.zerored.gmie.acquisition.ProviderAcquisition.Handoff;
import com.zerored.gmie.acquisition.ProviderAcquisition.Plan;
import com.zerored.gmie.acquisition.ProviderQualification.Use;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest.Checkpoint;
import com.zerored.gmie.storage.JournalRequest.Policy;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Consumer;

/** One finite, synthetic B005 traversal. Every turn starts with durable progress, including after restart. */
public final class NewsCycle {
    public record Config(String partition, int batchSize, int pageSize, int maxPages, int maxTries, Duration validFor) {
        public Config {
            SourceCatalog.identifier(partition);
            if (batchSize < 1 || batchSize > 30 || pageSize < 1 || pageSize > 100 || maxPages < 1 || maxPages > 100
                    || maxTries < 1 || maxTries > 4 || Math.ceilDiv(50, batchSize) * maxPages * maxTries > 512
                    || !validFor.isPositive() || validFor.compareTo(Duration.ofDays(1)) > 0) {
                throw new IllegalArgumentException("Unbounded news traversal");
            }
        }
    }

    public record Obligation(int batch, int page, boolean failed) { }
    /** Even successful traversal does not prove absence, provenance or complete economic coverage. */
    public record Coverage(Set<String> expected, Set<String> requested, Set<String> observed,
                           Set<String> explicitEmpty, Set<String> omitted, Set<String> unresolved,
                           List<Obligation> remaining, int deliveries, int distinctProjections,
                           int associations, int publisherRevisions, List<NewsReceipt> receipts) {
        public boolean paginationCompleted() { return remaining.isEmpty(); }
        @Override public String toString() { return "NewsCoverage[remaining=" + remaining.size() + "]"; }
    }

    public enum Status { PROGRESSED, FINISHED, PARTIAL, WAITING, STALE, UNAUTHORIZED, FENCED, STORAGE_FAILURE }

    /** A caller cannot supply an unconditional storage predicate or reuse the capability on another checkpoint. */
    public static final class Permit {
        private final NewsCycle cycle;
        private final Plan plan;
        private final Optional<Handoff> accepted;
        private final List<NewsLink> selected;

        private Permit(NewsCycle cycle, Plan plan, Optional<Handoff> accepted, List<NewsLink> selected) {
            this.cycle = cycle;
            this.plan = plan;
            this.accepted = accepted;
            this.selected = List.copyOf(selected);
        }

        public boolean matches(Policy policy, String partition, String planHash) {
            return cycle.policy.equals(policy) && cycle.config.partition().equals(partition) && cycle.hash.equals(planHash);
        }

        public boolean authorized(Duration retention) {
            var now = cycle.runtime.fixtureTime();
            if (!cycle.authorized(plan) || !cycle.grant.storageAllowed(now, retention)
                    || accepted.flatMap(h -> h.blocked(Operation.DERIVE, plan.request().product().category.name())).isPresent()) {
                return false;
            }
            return selected.stream().allMatch(cycle::publisherAllowed);
        }

        public boolean readable(List<NewsReceipt> receipts, java.util.function.Predicate<Policy> readable) {
            var keys = cycle.universe.keys();
            var verified = new java.util.HashSet<NewsLink>();
            for (var receipt : receipts) {
                if (receipt.checked().isAfter(cycle.runtime.fixtureTime())) return false;
                for (var row : receipt.rows()) {
                    if (row.publisherRevision().isEmpty()) continue;
                    var matches = cycle.links.stream().filter(link -> link.tag().equals(keys.get(row.key()))
                            && link.publication().equals(row.published())
                            && link.attestation().claim().revision().revisionId().key().equals(row.publisherRevision())).toList();
                    if (matches.size() != 1) return false;
                    var match = matches.getFirst();
                    if (verified.add(match) && (!readable.test(match.publisherPolicy()) || !cycle.publisherAllowed(match))) {
                        return false;
                    }
                }
            }
            return true;
        }
    }

    private boolean publisherAllowed(NewsLink link) {
        var p = link.publisherPolicy();
        var scope = new Entitlement.Scope(p.dataset().id(), p.dataset().route(), p.category().name(),
                Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                Operation.DERIVE, p.dataset().entitlementReference());
        if (!p.rights().evaluate(Entitlement.Request.withoutRetention(scope)).allowed()) return false;
        var now = cut(runtime.fixtureTime());
        try {
            OperationalIngestion.checkPublisher(runtime, p, link.delivery(), link.attestation(), link.textRights(), now);
            return com.zerored.gmie.news.NewsEvidence.canCompareHeadline(p.dataset(), link.textRights(), now);
        } catch (IllegalArgumentException denied) {
            return false;
        }
    }

    private final ProviderAcquisition runtime;
    private final FixtureJournal journal;
    private final List<NewsLink> links;
    private final NewsUniverse universe;
    private final Policy policy;
    private final Config config;
    private final ProviderQualification grant;
    private final String hash;
    private final Instant expires;
    private final ProviderPayloads.TextPermissions projection;
    private Checkpoint owner;
    private ScheduledFuture<?> task;
    private Work work;

    NewsCycle(ProviderAcquisition runtime, FixtureJournal journal, List<NewsLink> links,
              NewsUniverse universe, Policy policy, Config config) {
        this.runtime = runtime;
        this.journal = journal;
        this.links = links;
        this.universe = universe;
        this.policy = policy;
        this.config = config;
        grant = runtime.qualification(UPSTOX_INSTRUMENT_NEWS);
        if (grant == null || !grant.scope().dataset().equals(policy.dataset())
                || !grant.scope().instruments().equals(Set.copyOf(universe.keys()))
                || policy.category() != SourceCatalog.Category.PUBLICATION || !runtime.newsCapacity(config.pageSize())) {
            throw new IllegalArgumentException("News plan lacks an exact authorized route");
        }
        expires = universe.cut().decisionAt().plus(config.validFor());
        var scope = grant.scope();
        var a = scope.account();
        projection = runtime.textPermissions(plan(0, 1).orElseThrow(), policy.dataset());
        var id = versionedSourceKey("news-cycle-v1", universe.edition(), universe.cut().decisionAt().toString(),
                config.partition(), Integer.toString(config.batchSize()), Integer.toString(config.pageSize()),
                Integer.toString(config.maxPages()), Integer.toString(config.maxTries()), expires.toString(),
                a.installation(), a.account(), a.group(), a.geography(), a.recipient(), a.environment().name(),
                policy.dataset().definitionVersion(), policy.dataset().entitlementReference(),
                scope.permissionEdition(), scope.credential().orElseThrow(), grant.projection(),
                Boolean.toString(projection.headline()), Boolean.toString(projection.summary()));
        hash = id.substring(id.indexOf(':') + 1);
    }

    private boolean authorized(Plan plan) {
        var now = runtime.fixtureTime();
        return now.isBefore(expires) && grant.permits(Use.READ, now) && grant.permits(Use.HISTORY, now)
                && runtime.canNormalize(plan)
                && runtime.newsStorageAllowed(plan, policy.dataset(), projection);
    }

    private Optional<Plan> plan(int batch, int page) {
        return universe.page(config.batchSize(), page, config.pageSize(), runtime.fixtureTime())
                .map(requests -> new Plan(policy.dataset().id(), requests.get(batch), Entitlement.Environment.SYNTHETIC));
    }

    /** Empty for first admission. A replacement must explicitly present the last observed generation AND version. */
    public synchronized boolean claim(Optional<Checkpoint> previous) {
        if (owner != null) return false;
        owner = plan(0, 1).filter(this::authorized).flatMap(p -> journal.claimNews(policy, config.partition(),
                hash, previous, new Permit(this, p, Optional.empty(), List.of())))
                .map(FixtureJournal.NewsProgress::checkpoint).orElse(null);
        return owner != null;
    }

    private Optional<NewsTraversal> read(Plan plan) {
        if (owner == null) return Optional.empty();
        return journal.readNews(policy, owner, new Permit(this, plan, Optional.empty(), List.of()))
                .map(progress -> new NewsTraversal(universe.keys(), config, hash, progress.receipts()));
    }

    public synchronized Optional<Coverage> coverage() {
        return plan(0, 1).filter(this::authorized).flatMap(this::read).map(NewsTraversal::coverage);
    }

    private record Work(NewsTraversal traversal, NewsTraversal.Turn turn, Plan plan) { }

    private Status prepare() {
        if (!runtime.fixtureTime().isBefore(expires)) return Status.STALE;
        var check = plan(0, 1).filter(this::authorized);
        if (check.isEmpty()) return Status.UNAUTHORIZED;
        var read = read(check.get());
        if (read.isEmpty()) return Status.FENCED;
        var traversal = read.get();
        var next = traversal.next();
        if (next.isEmpty()) return traversal.coverage().paginationCompleted() ? Status.FINISHED : Status.PARTIAL;
        if (runtime.fixtureTime().isBefore(traversal.retryAt())) return Status.WAITING;
        var turn = next.get();
        var plan = plan(turn.batch(), turn.page());
        if (plan.isEmpty()) return Status.UNAUTHORIZED;
        work = new Work(traversal, turn, plan.get());
        return Status.PROGRESSED;
    }

    /** Deterministic one-turn entry point using the same provider lane and acceptance path as fixed-delay calls. */
    public synchronized Status step() {
        if (task != null && !task.isDone()) return Status.WAITING;
        var status = prepare();
        if (status != Status.PROGRESSED) return status;
        try {
            return finish(runtime.acquireForIngestion(work.plan()));
        } finally {
            work = null;
        }
    }

    private Status scheduled;

    public synchronized Optional<ScheduledFuture<?>> schedule(Consumer<Status> observer) {
        if (owner == null || task != null && !task.isDone()) return Optional.empty();
        return plan(0, 1).flatMap(registration ->
                runtime.scheduleForIngestion(registration, this::scheduledPlan, (ignored, accepted) -> {
                    Status status;
                    synchronized (this) {
                        status = scheduled;
                        if (status == Status.PROGRESSED) {
                            try {
                                status = accepted.map(this::finish).orElse(Status.UNAUTHORIZED);
                            } catch (RuntimeException unavailable) {
                                status = Status.STORAGE_FAILURE;
                            }
                        }
                        work = null;
                        if (status != Status.PROGRESSED && status != Status.WAITING) task.cancel(false);
                    }
                    observer.accept(status);
                })).map(handle -> task = handle);
    }

    private synchronized Optional<Plan> scheduledPlan() {
        scheduled = Status.STORAGE_FAILURE;
        scheduled = prepare();
        return scheduled == Status.PROGRESSED ? Optional.of(work.plan()) : Optional.empty();
    }

    private static TemporalEvidence.Cut cut(Instant now) {
        return new TemporalEvidence.Cut(now, now, TemporalEvidence.Mode.SYNTHETIC,
                TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
    }

    private Status finish(Handoff handoff) {
        var pending = work;
        work = null;
        var plan = pending.plan();
        if (plan != handoff.plan() || !authorized(plan)
                || handoff.blocked(Operation.DERIVE, UPSTOX_INSTRUMENT_NEWS.category.name()).isPresent()) {
            return Status.UNAUTHORIZED;
        }
        var result = handoff.accepted();
        var diagnostics = result.diagnostics();
        var page = result.newsPage().orElse(null);
        var rows = new ArrayList<NewsReceipt.Row>();
        var selected = new ArrayList<NewsLink>();
        var now = runtime.fixtureTime();
        if (now.isBefore(pending.traversal().retryAt()) || now.isBefore(handoff.offeredAt())) return Status.STALE;
        Outcome outcome;
        if (page == null) {
            outcome = switch (diagnostics.state()) {
                case TRANSIENT_FAILURE, THROTTLED, BUSY, CIRCUIT_OPEN -> Outcome.RETRY;
                default -> Outcome.FAILED;
            };
        } else {
            var keys = universe.keys();
            boolean ambiguous = false;
            for (var item : result.items()) {
                var news = (ProviderPayloads.News) item;
                if (news.received().isAfter(now)) return Status.STALE;
                var id = NewsDeliveryIdentity.of(news);
                var matches = links.stream().filter(link -> link.matches(plan.request(), news)).toList();
                String revision = "";
                if (!matches.isEmpty()) {
                    // A route hint is insufficient. Require an independent assertion, including exact licensed text.
                    var link = matches.getFirst();
                    if (!publisherAllowed(link)) return Status.UNAUTHORIZED;
                    var article = link.delivery().edition().article().orElseThrow();
                    if (matches.size() != 1 || !link.document().toString().equals(news.document().toString())
                            || news.headline().filter(article.headline()::equals).isEmpty()
                            || universe.interpret(news.instrumentTag(), news.published(), cut(now))
                                    .filter(r -> r.decisions().getFirst().monitoringAllowed()
                                            && r.decisions().getFirst().atOccurrence()
                                            == com.zerored.gmie.constituent.ConstituentAuthority.MembershipStatus.MEMBER).isEmpty()) {
                        ambiguous = true;
                    } else {
                        selected.add(link);
                        revision = link.attestation().claim().revision().revisionId().key();
                    }
                }
                rows.add(new NewsReceipt.Row(keys.indexOf(news.instrumentTag()), news.published(), news.received(),
                        id.exact(), id.association(), id.originCandidate(), id.headlineCandidate().orElse(""), revision));
            }
            outcome = ambiguous ? Outcome.AMBIGUOUS : pending.traversal().assess(pending.turn(), page, rows);
        }
        if (outcome != Outcome.ACCEPTED) {
            selected.clear();
            rows.clear();
        }
        var turn = pending.turn();
        var receipt = new NewsReceipt(hash, turn.batch(), turn.page(), now, diagnostics.attempts(), diagnostics.state(),
                outcome, diagnostics.retryNotBefore().orElse(now), page == null ? 0 : page.totalPages(),
                page == null ? 0 : page.totalRecords(), page == null ? 0 : page.delivered(),
                page == null ? List.of() : page.returnedKeys().stream().map(universe.keys()::indexOf).sorted().toList(), rows);
        var facts = selected.stream().map(link -> new FixtureJournal.PublisherFact(link.publisherPolicy(), link.attestation()))
                .distinct().toList();
        var changed = journal.commitNews(policy, owner, receipt, facts, new Permit(this, plan, Optional.of(handoff), selected));
        if (changed.isEmpty()) return authorized(plan) ? Status.FENCED : Status.UNAUTHORIZED;
        owner = changed.get();
        return Status.PROGRESSED;
    }
}

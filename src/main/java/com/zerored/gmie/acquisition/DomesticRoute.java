package com.zerored.gmie.acquisition;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;
import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.india.DomesticDocument;
import com.zerored.gmie.source.india.DomesticDocument.Channel;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.storage.JournalRequest.Policy;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** One bounded, independently reviewed synthetic document manifest. No provider document retrieval. */
public final class DomesticRoute {
    public enum Use { DISCOVER, READ, EXTRACT, NORMALIZED_STORAGE, RETAIN_REVISIONS, REPLAY, DERIVE }
    public record Grant(String edition, Instant from, Instant until, Duration retention, Set<Use> uses,
            BooleanSupplier current) {
        public Grant {
            edition = identifier(edition);
            uses = Set.copyOf(uses);
            Objects.requireNonNull(current);
            if (!until.isAfter(from) || retention.isNegative() || retention.isZero()) {
                throw new IllegalArgumentException("Invalid domestic permission interval");
            }
        }

        boolean permits(Instant at, Use... required) {
            try {
                return !at.isBefore(from) && at.isBefore(until) && uses.containsAll(List.of(required)) && current.getAsBoolean();
            } catch (RuntimeException unavailable) {
                return false;
            }
        }
    }

    /** A reviewed structured extract, independent of a wire headline or matching publication URL. */
    public record Extract(DomesticDocument document, DomesticDocument.Body body) {
        public Extract {
            Objects.requireNonNull(document);
            Objects.requireNonNull(body);
        }

        @Override public String toString() { return "Extract[domestic]"; }
    }

    public record Evidence(DomesticDocument document, Observation fact, Instant visibleAt, DomesticDocument.Effect effect) { }
    public enum Reconciliation { SAME_EDITION, RELATED_COPY, DIFFERENT_DEVELOPMENT, DISTINCT_EDITION, DISTINCT_MEASURE, CONFLICT }

    private final Policy base;
    private final Grant grant;
    private final List<Extract> manifest;
    private final Optional<ProviderAcquisition.Plan> feed;
    private final String proof;

    public DomesticRoute(Policy base, Grant grant, List<Extract> manifest, Optional<ProviderAcquisition.Plan> feed) {
        this.base = base;
        this.grant = grant;
        this.manifest = List.copyOf(manifest);
        this.feed = feed;
        if (base.guard().isPresent() || manifest.isEmpty() || manifest.size() > 128
                || manifest.stream().map(e -> e.document().publication().document()).distinct().count() != manifest.size()) {
            throw new IllegalArgumentException("Invalid domestic review manifest");
        }
        var channel = manifest.getFirst().document().channel();
        for (var extract : this.manifest) {
            var doc = extract.document();
            var publication = doc.publication();
            if (doc.channel() != channel || !publication.dataset().equals(base.dataset().id())
                    || !publication.schema().equals(base.dataset().definitionVersion())
                    || (base.category() != (publication.schema().equals(DomesticDocument.NOTICE_SCHEMA)
                        ? SourceCatalog.Category.PUBLICATION : SourceCatalog.Category.ECONOMIC))) {
                throw new IllegalArgumentException("Domestic dataset or source mismatch");
            }
            if (extract.body() instanceof DomesticDocument.Retract retract && manifest.stream().noneMatch(parent ->
                    parent.document().issuer().equals(doc.issuer())
                    && parent.document().relation() == DomesticDocument.Relation.ORIGINAL
                    && doc.parentReference().filter(parent.document().officialReference()::equals).isPresent()
                    && !(parent.body() instanceof DomesticDocument.Retract)
                    && retract.parent().scope().dataset().equals(base.dataset().id()))) {
                throw new IllegalArgumentException("Unbound withdrawal");
            }
        }
        if (feed.isEmpty() ? channel != Channel.MOSPI : feed.get().environment() != Entitlement.Environment.SYNTHETIC
                || !feed.get().dataset().provider().synthetic() || !feed.get().request().product().rss()
                || !feed.get().request().product().provider().name().equals(channel.name())) {
            throw new IllegalArgumentException("Unapproved domestic discovery route");
        }
        proof = versionedSourceKey("domestic-review-v1", base.dataset().entitlementReference(), grant.edition(),
                channel.name(), feed.map(p -> p.dataset().provider().toString()).orElse("manual"),
                feed.map(p -> p.dataset().name()).orElse("review"));
    }

    public boolean open(FixtureJournal journal, JournalRequest.Checkpoint start) {
        return start.cursor() instanceof JournalRequest.Opaque && journal.openCheckpoint(guarded(() -> true), start);
    }

    /** Recover committed rows only. A read policy cannot initiate a new write. */
    public int recover(FixtureJournal journal) {
        return journal.recoverVisibility(guarded(() -> true));
    }

    public Policy policy() { return guarded(() -> false); }

    private Policy guarded(BooleanSupplier dispatch) {
        var guard = new JournalRequest.SourceGuard() {
            public boolean mayStore(Instant now, Duration retention) {
                return dispatch.getAsBoolean() && authorized(now) && retention.compareTo(grant.retention()) <= 0
                        && !now.plus(retention).isAfter(grant.until());
            }
            public boolean mayRead(Instant now) {
                return grant.permits(now, Use.READ, Use.REPLAY, Use.DERIVE) && derive();
            }
            public boolean matchesProof(Observation o) { return reviewed(o).isPresent(); }
            public boolean mayProject(Observation o, Observation.Role role, Instant decision) {
                return role == o.role() && grant.permits(decision, Use.READ, Use.REPLAY, Use.DERIVE)
                        && !decision.isAfter(derivation().evaluatedAt());
            }
            public Optional<Instant> releaseUntil(String recipient, Instant now) { return Optional.empty(); }
            public boolean allowFixtureOutput() { return false; }
            public Optional<List<String>> recoveryProofs() {
                return Optional.of(manifest.stream().map(e -> e.document().permissionProof(proof)).toList());
            }
            public boolean validParent(Optional<Observation> previous, Observation next) {
                var parent = previous.flatMap(DomesticRoute.this::reviewed);
                var child = reviewed(next);
                if (child.isEmpty() || parent.isEmpty()) return false;
                var before = parent.get();
                var after = child.get();
                if (!before.issuer().equals(after.issuer())
                        || previous.orElseThrow().claim().change() == Observation.Change.WITHDRAWAL
                        || after.kind() == DomesticDocument.Kind.WITHDRAWAL
                            && !after.parentReference().filter(before.officialReference()::equals).isPresent()) return false;
                var published = before.publication().published().orElseThrow().bounds().orElseThrow();
                return published.latest().isBefore(after.publication().published().orElseThrow().bounds().orElseThrow().earliest());
            }
        };
        return new Policy(base.dataset(), base.category(), base.rights(), base.temporalPolicies(), Optional.of(guard));
    }

    private boolean derive() { return derivation().allowed(); }

    private Entitlement.Decision derivation() {
        var scope = new Entitlement.Scope(base.dataset().id(), base.dataset().route(), base.category().name(),
                Entitlement.Environment.SYNTHETIC, Entitlement.Purpose.FIXTURE, Entitlement.Destination.IN_MEMORY,
                Entitlement.Operation.DERIVE, base.dataset().entitlementReference());
        return base.rights().evaluate(Entitlement.Request.withoutRetention(scope));
    }

    private boolean authorized(Instant now) {
        return grant.permits(now, Use.DISCOVER, Use.READ, Use.EXTRACT, Use.NORMALIZED_STORAGE,
                Use.RETAIN_REVISIONS, Use.DERIVE) && derive();
    }

    private Optional<DomesticDocument> reviewed(Observation fact) {
        // Discovery is local delivery evidence. A recheck can see the same release later.
        var marker = fact.temporal().clocks().get(TemporalEvidence.Field.DISCOVERY);
        if (feed.isPresent() != (marker != null)) return Optional.empty();
        return manifest.stream().filter(extract -> fact.provenance().flatMap(Observation.Provenance::transformVersion)
                .filter(extract.document().binding()::equals).isPresent()
                && (marker == null || marker.precision() == TemporalEvidence.Precision.EXACT
                    && marker.origin() == TemporalEvidence.Origin.SYNTHETIC
                    && marker.evidenceReference().equals(extract.document().binding())
                    && !marker.bounds().orElseThrow().earliest().isBefore(extract.document().publication()
                            .published().orElseThrow().bounds().orElseThrow().latest()))
                && extract.document().extract(base.dataset(), extract.body(), proof).contains(withDiscovery(fact, null)))
                .map(Extract::document).findFirst();
    }

    private static Observation withDiscovery(Observation fact, TemporalEvidence.Stamp marker) {
        var time = fact.temporal();
        var clocks = new java.util.EnumMap<>(time.clocks());
        if (marker == null) clocks.remove(TemporalEvidence.Field.DISCOVERY);
        else clocks.put(TemporalEvidence.Field.DISCOVERY, marker);
        return new Observation(fact.claim(), fact.category(), fact.role(), fact.value(),
                new TemporalEvidence(clocks, time.valid(), time.effective()), fact.provenance(), fact.quality(), fact.coverage());
    }

    public Optional<Evidence> read(FixtureJournal journal, Observation.RevisionRef subject, Cut cut) {
        if (!subject.scope().dataset().equals(base.dataset().id())) return Optional.empty();
        var result = journal.researchEvidenceAsOf(policy(), new JournalRequest.AsOf(subject.logicalId(), cut), Optional.empty());
        if (result.status() != FixtureJournal.QueryStatus.ELIGIBLE || result.journalVisibleAt().isEmpty()) return Optional.empty();
        return result.observation().filter(o -> o.claim().change() != Observation.Change.WITHDRAWAL)
                .flatMap(fact -> reviewed(fact).map(doc -> new Evidence(doc, fact, result.journalVisibleAt().orElseThrow(),
                        doc.effect(cut.validAt().atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDate()))));
    }

    /** Compare already visible claims. Never choose a winner by arrival order. */
    public static Reconciliation compare(Evidence a, Evidence b) {
        var left = a.document();
        var right = b.document();
        if (!left.development().equals(right.development())) return Reconciliation.DIFFERENT_DEVELOPMENT;
        if (!left.edition().equals(right.edition())) return Reconciliation.DISTINCT_EDITION;
        if (left.kind() != right.kind() || !left.segment().equals(right.segment())
                || disagree(left.entity(), right.entity()) || disagree(left.sector(), right.sector())
                || disagree(left.parentReference(), right.parentReference()) || left.effectiveDate().isPresent() && right.effectiveDate().isPresent()
                && !left.effectiveDate().equals(right.effectiveDate())) return Reconciliation.CONFLICT;
        if (a.fact().value().orElse(null) instanceof Observation.EconomicValue x
                && b.fact().value().orElse(null) instanceof Observation.EconomicValue y) {
            if (!x.series().equals(y.series()) || !x.period().equals(y.period())) return Reconciliation.DISTINCT_MEASURE;
            if (x.unit() != y.unit() || x.value().compareTo(y.value()) != 0) return Reconciliation.CONFLICT;
        }
        return left.binding().equals(right.binding()) ? Reconciliation.SAME_EDITION : Reconciliation.RELATED_COPY;
    }

    private static boolean disagree(Optional<String> a, Optional<String> b) {
        return a.isPresent() && b.isPresent() && !a.equals(b);
    }

    Optional<ProviderAcquisition.Plan> feed() { return feed; }

    private static FixtureJournal.BatchResult blocked(FixtureJournal.Progress why) {
        return new FixtureJournal.BatchResult(why, List.of());
    }

    FixtureJournal.BatchResult admit(ProviderAcquisition runtime, FixtureJournal journal, JournalRequest.Checkpoint expected,
            Extract input) {
        var doc = input.document();
        if (!runtime.openForLocalAdmission() || !authorized(runtime.fixtureTime()) || !manifest.contains(input)
                || !grant.permits(doc.publication().received().orElse(Instant.MIN), Use.READ, Use.EXTRACT)) {
            return blocked(FixtureJournal.Progress.UNAUTHORIZED);
        }
        if (!(expected.cursor() instanceof JournalRequest.Opaque) || !doc.established(runtime.fixtureTime())) {
            return blocked(FixtureJournal.Progress.UNRESOLVED);
        }
        var next = new JournalRequest.Opaque(doc.binding());
        var accepted = feed.map(runtime::acquireForIngestion);
        BooleanSupplier active = () -> runtime.openForLocalAdmission() && accepted.map(h -> h.blocked(
                Entitlement.Operation.DERIVE, SourceCatalog.Category.PUBLICATION.name()).isEmpty()).orElse(true);
        Optional<TemporalEvidence.Stamp> discovery = Optional.empty();
        if (accepted.isPresent()) {
            var response = accepted.get().accepted();
            var links = response.items().stream().filter(ProviderPayloads.Publication.class::isInstance)
                    .map(ProviderPayloads.Publication.class::cast).filter(p -> p.document().equals(doc.link())).toList();
            if (response.diagnostics().state() != ProviderAcquisition.State.COMPLETE || links.size() != 1
                    || !doc.established(links.getFirst().received())
                    || links.getFirst().published().filter(at -> at.isBefore(doc.publication().published()
                        .orElseThrow().bounds().orElseThrow().earliest().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))).isPresent()) {
                return blocked(FixtureJournal.Progress.UNRESOLVED);
            }
            discovery = Optional.of(TemporalEvidence.Stamp.exact(links.getFirst().received(),
                    TemporalEvidence.Origin.SYNTHETIC, doc.binding()));
        }
        if (!active.getAsBoolean() || !authorized(runtime.fixtureTime())) return blocked(FixtureJournal.Progress.UNAUTHORIZED);
        List<Observation> facts;
        try {
            var marker = discovery.orElse(null);
            facts = doc.extract(base.dataset(), input.body(), proof).stream().map(f -> withDiscovery(f, marker)).toList();
        } catch (IllegalArgumentException invalid) {
            return blocked(FixtureJournal.Progress.UNRESOLVED);
        }
        if (facts.isEmpty() || facts.size() > 32 || facts.stream().anyMatch(f -> f.category() != base.category())) {
            return blocked(FixtureJournal.Progress.UNRESOLVED);
        }
        return journal.appendBatch(guarded(active), new JournalRequest.Batch(expected, next,
                facts.stream().map(JournalRequest.Delivery::new).toList()));
    }
}

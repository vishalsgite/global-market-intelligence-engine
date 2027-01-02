package com.zerored.gmie.event;

import com.zerored.gmie.evidence.DeliveryReceipt;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.EvidenceValidator;
import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.MarketContext;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import com.zerored.gmie.evidence.Observation.Role;
import com.zerored.gmie.evidence.RevisionRules;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.DatasetId;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Typed evidence readers for the accepted interpretation engines. */
public abstract sealed class EventEvidence permits EventEvidence.Memory, EventEvidence.Journal, EventEvidence.Operational {
    public enum Status {
        AVAILABLE, WITHDRAWAL, MISSING, UNAUTHORIZED, TEMPORAL, STALE, SUPERSEDED, OTHER_EDITION, UNRESOLVED, INCOMPATIBLE,
        IDENTITY_CONFLICT, EXPIRED
    }

    public record Key(DatasetId dataset, Category category) { }

    public record Pointer(RevisionRef revision, Category category, Optional<Role> role) {
        public Pointer {
            Objects.requireNonNull(revision);
            Objects.requireNonNull(category);
            Objects.requireNonNull(role);
            if (!revision.scope().dataset().provider().synthetic()
                    && revision.scope().dataset().provider().family() != SourceCatalog.Family.MBDC) {
                throw new IllegalArgumentException("Unsupported reference identity");
            }
        }

        public Key key() { return new Key(revision.scope().dataset(), category); }
    }

    public record GrantWitness(Operation operation, String artifact, String grant, int revision, java.time.Instant expiresAt) { }

    /** Internal equality witness using fingerprints already produced by the authorized reader. */
    public static final class Binding {
        private record Coordinates(Status status, List<Eligibility.Edition> lineage, Role role,
                Map<Field, TemporalEvidence.Stamp> clocks, Observation.Quality quality,
                Observation.Coverage coverage, Optional<java.time.Instant> journalVisibleAt) { }

        private final Coordinates coordinates;

        private Binding(Read read) {
            var fact = read.observation().orElseThrow();
            var clocks = new java.util.EnumMap<Field, TemporalEvidence.Stamp>(Field.class);
            fact.temporal().clocks().forEach((field, stamp) -> {
                if (field != Field.RESPONSE_GENERATED) {
                    clocks.put(field, new TemporalEvidence.Stamp(stamp.precision(), stamp.origin(), stamp.bounds(),
                            stamp.sourceDate(), stamp.sourceZone(), stamp.position(), "source-clock"));
                }
            });
            coordinates = new Coordinates(read.status(), read.lineage(), fact.role(), Map.copyOf(clocks), fact.quality(),
                    fact.coverage(), read.journalVisibleAt());
        }

        public Optional<java.time.Instant> journalVisibleAt() { return coordinates.journalVisibleAt(); }
        public List<RevisionRef> revisions() { return coordinates.lineage().stream().map(Eligibility.Edition::reference).toList(); }

        @Override public boolean equals(Object other) {
            return other instanceof Binding binding && coordinates.equals(binding.coordinates);
        }
        @Override public int hashCode() { return coordinates.hashCode(); }
        @Override public String toString() { return "[qualified evidence binding]"; }
    }

    public record Read(Status status, Optional<Observation> observation, List<GrantWitness> grants,
            List<Eligibility.Edition> lineage, boolean knownLater, Optional<Instant> journalVisibleAt,
            Optional<TemporalEvidence.Reason> clockReason, Optional<RevisionRules.Status> revisionStatus) {
        public Read {
            grants = List.copyOf(grants);
            lineage = List.copyOf(lineage);
        }

        public Optional<Binding> binding() {
            return observation.isPresent() && !lineage.isEmpty() && (status == Status.AVAILABLE || status == Status.WITHDRAWAL)
                    ? Optional.of(new Binding(this)) : Optional.empty();
        }

        private Read(Status status, Optional<Observation> observation, List<GrantWitness> grants,
                List<Eligibility.Edition> lineage, boolean knownLater, Optional<Instant> journalVisibleAt) {
            this(status, observation, grants, lineage, knownLater, journalVisibleAt, Optional.empty(), Optional.empty());
        }

        static Read rejected(Status status, boolean knownLater, Eligibility.Decision reason) {
            return new Read(status, Optional.empty(), List.of(), List.of(), knownLater, Optional.empty(),
                    reason.temporal().filter(clock -> !clock.eligible()).map(TemporalEvidence.Decision::reason), reason.revision());
        }

        static Read blocked(Status status) { return blocked(status, false); }
        static Read blocked(Status status, boolean knownLater) {
            return new Read(status, Optional.empty(), List.of(), List.of(), knownLater, Optional.empty());
        }
    }

    final Dataset dataset;
    final Category category;
    final Entitlement rights;

    private EventEvidence(Dataset dataset, Category category, Entitlement rights) {
        if (!dataset.id().provider().synthetic() || dataset.route() != Route.IN_MEMORY
                || dataset.qualification() != Qualification.QUALIFIED || !dataset.categories().contains(category)) {
            throw new IllegalArgumentException("Event evidence requires a qualified synthetic dataset and category");
        }
        this.dataset = dataset;
        this.category = category;
        this.rights = Objects.requireNonNull(rights);
    }

    public final Key key() { return new Key(dataset.id(), category); }

    public final String schema() { return dataset.definitionVersion(); }

    /** Shared internal synthetic evidence gate for event, surprise and context readers. */
    public final Read readAt(Pointer pointer, Cut cut) {
        if (!key().equals(pointer.key()) || cut.mode() != TemporalEvidence.Mode.SYNTHETIC
                || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT) {
            return Read.blocked(Status.INCOMPATIBLE);
        }
        return read(pointer, cut);
    }

    /** Reconcile one scoped market edition at the monitor's check, using existing historical-role rights. */
    public final Read readForCoverage(Pointer pointer, Cut cut, Instant intervalStart) {
        if (!key().equals(pointer.key()) || category != Category.MARKET || !dataset.definitionVersion().equals(MarketContext.NATIVE_SCHEMA)
                || cut.mode() != TemporalEvidence.Mode.SYNTHETIC || cut.use() != TemporalEvidence.Use.KNOWN_CONTEXT
                || intervalStart.isAfter(cut.decisionAt())) {
            return Read.blocked(Status.INCOMPATIBLE);
        }
        var role = Role.HISTORICAL_RESEARCH;
        if (!researchAllowed(role, cut) || !derivationAllowed(role, cut) || !permitted(scope(Operation.FINGERPRINT), cut)) {
            return Read.blocked(Status.UNAUTHORIZED);
        }
        var historical = new Pointer(pointer.revision(), pointer.category(), Optional.of(role));
        return switch (this) {
            case Journal journal -> journal.coverageRead(historical, cut, intervalStart);
            case Memory memory -> memory.read(historical, cut, false);
            case Operational ignored -> Read.blocked(Status.UNRESOLVED);
        };
    }

    /** Read only the exact authorized edition's receipt at a synthetic news monitor's cutoff. */
    public final DeliveryReceipt.Lookup newsReceiptAt(Pointer pointer, Cut cut) {
        if (!key().equals(pointer.key()) || pointer.role().isPresent() || !newsReceiptScope(cut)) {
            return DeliveryReceipt.Lookup.unresolved();
        }
        return switch (this) {
            case Journal journal -> journal.journal.newsReceiptAsOf(journal.policy, pointer.revision(), cut);
            case Operational operational -> operational.receipt(pointer, cut);
            case Memory memory -> {
                var read = memory.read(pointer, cut, true, true);
                yield read.observation().map(fact -> DeliveryReceipt.from(fact, Optional.empty()))
                        .orElseGet(() -> new DeliveryReceipt.Lookup(Optional.empty(), read.knownLater()));
            }
        };
    }

    public final boolean newsReceiptHistoryRetained(Cut cut, Instant intervalStart) {
        if (!newsReceiptScope(cut) || intervalStart.isAfter(cut.decisionAt())) return false;
        return switch (this) {
            case Journal journal -> journal.journal.newsReceiptHistoryRetained(journal.policy, cut, intervalStart);
            case Memory ignored -> true;
            case Operational ignored -> false;
        };
    }

    private boolean newsReceiptScope(Cut cut) {
        return category == Category.PUBLICATION && SourceCatalog.NEWS_FIXTURE_SCHEMA.equals(dataset.definitionVersion())
                && cut.mode() == TemporalEvidence.Mode.SYNTHETIC && cut.use() == TemporalEvidence.Use.KNOWN_CONTEXT
                && permitted(scope(Operation.FINGERPRINT), cut) && permitted(scope(Operation.RESEARCH), cut)
                && permitted(scope(Operation.DERIVE), cut);
    }

    abstract Read read(Pointer pointer, Cut cut);

    final Entitlement.Scope scope(Operation operation) {
        return new Entitlement.Scope(dataset.id(), dataset.route(), category.name(), Entitlement.Environment.SYNTHETIC,
                Entitlement.Purpose.FIXTURE, Destination.IN_MEMORY, operation, dataset.entitlementReference());
    }

    final boolean permitted(Entitlement.Scope scope, Cut cut) {
        var decision = rights.evaluate(Entitlement.Request.withoutRetention(scope));
        return decision.allowed() && !cut.decisionAt().isAfter(decision.evaluatedAt());
    }

    final boolean derivationAllowed(Role role, Cut cut) {
        var scope = scope(Operation.DERIVE);
        return permitted(scope, cut) && (!dataset.definitionVersion().equals(MarketContext.NATIVE_SCHEMA)
                || permitted(MarketContext.scope(scope, role), cut));
    }

    final boolean researchAllowed(Role role, Cut cut) {
        var scope = scope(Operation.RESEARCH);
        return permitted(scope, cut) && (!dataset.definitionVersion().equals(MarketContext.NATIVE_SCHEMA)
                || permitted(MarketContext.scope(scope, role), cut));
    }

    final Read supported(Observation fact, Cut cut, List<Eligibility.Edition> lineage, Optional<Instant> journalVisibleAt) {
        if (lineage.isEmpty() || !lineage.getLast().reference().equals(fact.claim().revision())) {
            return Read.blocked(Status.UNRESOLVED);
        }
        var checks = new ArrayList<Entitlement.Scope>();
        for (var operation : List.of(Operation.FINGERPRINT, Operation.RESEARCH, Operation.DERIVE)) {
            var scope = scope(operation);
            checks.add(scope);
            if (operation != Operation.FINGERPRINT && dataset.definitionVersion().equals(MarketContext.NATIVE_SCHEMA)) {
                checks.add(MarketContext.scope(scope, fact.role()));
            }
        }
        var witnesses = new ArrayList<GrantWitness>();
        for (var scope : checks) {
            var decision = rights.evaluate(Entitlement.Request.withoutRetention(scope));
            if (!decision.allowed() || cut.decisionAt().isAfter(decision.evaluatedAt())) {
                return Read.blocked(Status.UNAUTHORIZED);
            }
            for (var grant : decision.evidence()) {
                witnesses.add(new GrantWitness(scope.operation(), scope.artifactOrField(), grant.id(), grant.revision(), grant.expiresAt()));
            }
        }
        var status = fact.claim().change() == Observation.Change.WITHDRAWAL ? Status.WITHDRAWAL : Status.AVAILABLE;
        return new Read(status, Optional.of(fact), List.copyOf(witnesses), lineage, false, journalVisibleAt);
    }

    public static final class Memory extends EventEvidence {
        private final Eligibility eligibility;
        private final List<Observation> observations;

        /** Invented inputs only. Journal-derived facts must be resolved through Journal on every evaluation. */
        public Memory(Dataset dataset, Category category, Entitlement rights, Map<Role, Eligibility.RolePolicy> roles,
                List<Observation> observations) {
            this(dataset, category, rights, roles, observations, true);
        }

        private Memory(Dataset dataset, Category category, Entitlement rights, Map<Role, Eligibility.RolePolicy> roles,
                       List<Observation> observations, boolean independentlyInvented) {
            super(dataset, category, rights);
            if (independentlyInvented && !SourceCatalog.eventMemoryDataset(dataset.id()) || observations.size() > RevisionRules.MAX_HISTORY
                    || observations.stream().anyMatch(o ->
                    !o.claim().revision().scope().dataset().equals(dataset.id()))) {
                throw new IllegalArgumentException("Invalid synthetic evidence history scope or size");
            }
            this.eligibility = new Eligibility(rights, roles);
            this.observations = List.copyOf(observations);
        }

        @Override Read read(Pointer pointer, Cut cut) {
            return read(pointer, cut, true);
        }

        private Read read(Pointer pointer, Cut cut, boolean exactEdition) {
            return read(pointer, cut, exactEdition, false);
        }

        private Read read(Pointer pointer, Cut cut, boolean exactEdition, boolean receiptRead) {
            if (!permitted(scope(Operation.RESEARCH), cut) || !permitted(scope(Operation.DERIVE), cut)) {
                return Read.blocked(Status.UNAUTHORIZED);
            }
            var target = pointer.revision();
            var validator = new EvidenceValidator(rights);
            var history = new ArrayList<QualifiedRevision>();
            for (var observation : observations) {
                if (!observation.claim().revision().sameSubject(target)) {
                    continue;
                }
                if (observation.category() != category) {
                    return Read.blocked(Status.UNRESOLVED);
                }
                var qualified = validator.qualify(observation, dataset, scope(Operation.FINGERPRINT));
                if (qualified.revision().isEmpty()) {
                    return Read.blocked(qualified.permission().isPresent() ? Status.UNAUTHORIZED : Status.UNRESOLVED);
                }
                history.add(qualified.revision().orElseThrow());
            }
            Observation accepted = null;
            List<Eligibility.Edition> lineage = List.of();
            boolean ambiguousDelivery = false;
            boolean evaluated = false;
            boolean onlyKnownLater = true;
            Status rejected = Status.MISSING;
            Eligibility.Decision rejection = null;
            for (var candidate : history) {
                var fact = candidate.observation();
                if (exactEdition && !fact.claim().revision().equals(target)) {
                    continue;
                }
                var role = pointer.role().orElse(fact.role());
                if (!researchAllowed(role, cut) || !derivationAllowed(role, cut)) {
                    return Read.blocked(Status.UNAUTHORIZED);
                }
                var peers = history.stream().filter(other -> !candidate.sameAssertion(other)).toList();
                var decision = eligibility.evaluate(candidate, dataset, cut,
                        Entitlement.Request.withoutRetention(scope(Operation.DERIVE)), peers, role);
                evaluated = true;
                onlyKnownLater &= decision.reason() == Eligibility.Reason.TEMPORAL && decision.temporal()
                        .filter(clock -> fact.temporal().knownUnavailable(clock, cut)).isPresent();
                if (receiptRead ? DeliveryReceipt.qualified(decision) : decision.eligible() || verifiedWithdrawal(fact, decision)) {
                    var projected = fact.role() == role ? fact : MarketContext.view(fact, role);
                    if (accepted != null && !accepted.claim().revision().equals(projected.claim().revision())) {
                        return Read.blocked(Status.UNRESOLVED);
                    }
                    if (accepted == null || availability(projected).isBefore(availability(accepted))) {
                        accepted = projected;
                        lineage = decision.lineage();
                        ambiguousDelivery = false;
                    } else if (availability(projected).equals(availability(accepted)) && !projected.equals(accepted)) {
                        ambiguousDelivery = true;
                    }
                } else {
                    var status = status(decision);
                    if (rejected == Status.MISSING || status == Status.UNRESOLVED) {
                        rejected = status;
                        rejection = decision;
                    }
                }
            }
            if (ambiguousDelivery) {
                return Read.blocked(Status.UNRESOLVED);
            }
            if (accepted != null) {
                if (receiptRead) return new Read(Status.AVAILABLE, Optional.of(accepted), List.of(), List.of(), false, Optional.empty());
                return supported(accepted, cut, lineage, Optional.empty());
            }
            return rejection == null ? Read.blocked(rejected, evaluated && onlyKnownLater)
                    : Read.rejected(rejected, evaluated && onlyKnownLater, rejection);
        }

        private static java.time.Instant availability(Observation fact) {
            return fact.temporal().clocks().get(TemporalEvidence.Field.AVAILABILITY).bounds().orElseThrow().latest();
        }
    }

    /** Use the same valuation and revision rules over independently admitted operational verification data. */
    public static final class Operational extends EventEvidence {
        private final OperationalEvidenceJournal journal;
        private final OperationalEvidenceJournal.Stream stream;
        private final Map<Role, Eligibility.RolePolicy> roles;

        public Operational(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                           Entitlement rights, Map<Role, Eligibility.RolePolicy> roles) {
            super(stream.dataset(), stream.category(), rights);
            if (journal.environment() != OperationalRepository.Environment.VERIFICATION) {
                throw new IllegalArgumentException("This interpretation schema requires a verification installation");
            }
            this.journal = journal;
            this.stream = stream;
            this.roles = Map.copyOf(roles);
            Eligibility.validatePolicies(this.roles);
        }

        @Override Read read(Pointer pointer, Cut cut) { return evaluate(pointer, cut, false); }

        private Read evaluate(Pointer pointer, Cut cut, boolean receipt) {
            if (!permitted(scope(Operation.RESEARCH), cut) || !permitted(scope(Operation.DERIVE), cut)
                    || !permitted(scope(Operation.FINGERPRINT), cut)) return Read.blocked(Status.UNAUTHORIZED);
            var ref = pointer.revision();
            var rows = journal.history(stream, ref.logicalId(), cut);
            if (rows.isEmpty()) return Read.blocked(Status.UNAUTHORIZED);
            var selected = rows.stream().filter(row -> ref.revisionId().key().equals(row.revision())).findFirst();
            if (selected.isEmpty()) return Read.blocked(Status.MISSING);
            var target = selected.orElseThrow();
            switch (target.disposition()) {
                case LATER -> { return Read.blocked(Status.TEMPORAL, true); }
                case EXPIRED -> { return Read.blocked(Status.EXPIRED); }
                case CONFLICT -> { return Read.blocked(Status.IDENTITY_CONFLICT); }
                case MISSING -> { return Read.blocked(Status.MISSING); }
                case UNRESOLVED -> { return Read.blocked(Status.UNRESOLVED); }
                case VISIBLE -> { }
            }
            if (rows.stream().anyMatch(entry -> entry.disposition() == OperationalEvidenceJournal.Disposition.CONFLICT
                    || entry.disposition() == OperationalEvidenceJournal.Disposition.UNRESOLVED)) {
                return Read.blocked(Status.UNRESOLVED);
            }
            var facts = rows.stream().flatMap(row -> row.observation().stream()).toList();
            var verified = new Memory(dataset, category, rights, roles, facts, false).read(pointer, cut, true, receipt);
            if (verified.observation().isEmpty()) return verified;
            var grants = new ArrayList<>(verified.grants());
            rows.stream().filter(row -> row.observation().isPresent()).flatMap(row -> row.expires().stream())
                    .min(Instant::compareTo).ifPresent(expiry ->
                        grants.add(new GrantWitness(Operation.DERIVE, category.name(), "operational-retention", 1, expiry)));
            return new Read(verified.status(), verified.observation(), grants, verified.lineage(), false, target.visible());
        }

        private DeliveryReceipt.Lookup receipt(Pointer pointer, Cut cut) {
            var read = evaluate(pointer, cut, true);
            return read.observation().map(fact -> DeliveryReceipt.from(fact, read.journalVisibleAt()))
                    .orElseGet(() -> new DeliveryReceipt.Lookup(Optional.empty(), read.knownLater()));
        }
    }

    public static final class Journal extends EventEvidence {
        private final FixtureJournal journal;
        private final JournalRequest.Policy policy;

        public Journal(FixtureJournal journal, JournalRequest.Policy policy) {
            super(policy.dataset(), policy.category(), policy.rights());
            this.journal = Objects.requireNonNull(journal);
            this.policy = policy;
        }

        public Optional<JournalRequest.SourceGuard> sourceGuard() { return policy.guard(); }

        /** Only for pure reads. The fixture journal can replay the work if the snapshot changes. */
        public <T> T snapshot(java.util.function.Supplier<T> work) {
            return journal.withReadSnapshot(work);
        }

        @Override Read read(Pointer pointer, Cut cut) {
            if (!permitted(scope(Operation.DERIVE), cut)) {
                return Read.blocked(Status.UNAUTHORIZED);
            }
            if (SourceCatalog.internalReferenceSchema(dataset.definitionVersion())) {
                if (!researchAllowed(Role.PUBLICATION_REFERENCE, cut) || !permitted(scope(Operation.FINGERPRINT), cut)) {
                    return Read.blocked(Status.UNAUTHORIZED);
                }
                if (pointer.role().filter(role -> role != Role.PUBLICATION_REFERENCE).isPresent()) {
                    return Read.blocked(Status.INCOMPATIBLE);
                }
                return fromView(pointer, cut, journal.fixtureReferenceAsOf(policy, pointer.revision(), cut), true);
            }
            return fromView(pointer, cut, journal.researchEvidenceAsOf(policy,
                    new JournalRequest.AsOf(pointer.revision().logicalId(), cut), pointer.role()), true);
        }

        private Read coverageRead(Pointer pointer, Cut cut, Instant intervalStart) {
            return fromView(pointer, cut, journal.coverageEvidenceAsOf(policy,
                    new JournalRequest.AsOf(pointer.revision().logicalId(), cut), intervalStart), false);
        }

        private Read fromView(Pointer pointer, Cut cut, FixtureJournal.ResearchView view, boolean exactEdition) {
            if (view.observation().isEmpty()) {
                if (view.knownLater()) {
                    return view.decision().map(reason -> Read.rejected(Status.TEMPORAL, true, reason))
                            .orElseGet(() -> Read.blocked(Status.TEMPORAL, true));
                }
                return switch (view.status()) {
                    case NOT_FOUND -> Read.blocked(Status.MISSING);
                    case UNAUTHORIZED -> Read.blocked(Status.UNAUTHORIZED);
                    case EXPIRED -> Read.blocked(Status.EXPIRED);
                    default -> view.decision().map(reason -> Read.rejected(status(reason), false, reason))
                            .orElseGet(() -> Read.blocked(Status.UNRESOLVED));
                };
            }
            var fact = view.observation().orElseThrow();
            if (exactEdition && !fact.claim().revision().equals(pointer.revision())) {
                return Read.rejected(fact.claim().predecessor().filter(pointer.revision()::equals).isPresent()
                        ? Status.SUPERSEDED : Status.OTHER_EDITION, false, view.decision().orElseThrow());
            }
            return supported(fact, cut, view.decision().orElseThrow().lineage(), view.journalVisibleAt());
        }
    }

    private static boolean verifiedWithdrawal(Observation fact, Eligibility.Decision decision) {
        return fact.claim().change() == Observation.Change.WITHDRAWAL && decision.reason() == Eligibility.Reason.REVISION
                && decision.revision().filter(status -> status == RevisionRules.Status.WITHDRAWN).isPresent();
    }

    private static Status status(Eligibility.Decision decision) {
        return switch (decision.reason()) {
            case ENTITLEMENT_DENIED -> Status.UNAUTHORIZED;
            case TEMPORAL, SCHEDULE_ONLY, FUTURE_CUTOFF -> Status.TEMPORAL;
            case STALE -> Status.STALE;
            case SCOPE_MISMATCH, SOURCE_NOT_QUALIFIED, POLICY_MISSING, UNSUPPORTED_OPERATION -> Status.INCOMPATIBLE;
            case REVISION -> decision.revision().filter(r -> r == RevisionRules.Status.SUPERSEDED
                    || r == RevisionRules.Status.WITHDRAWN).isPresent() ? Status.SUPERSEDED
                        : decision.revision().filter(r -> r == RevisionRules.Status.REPEATED_PUBLICATION).isPresent()
                            ? Status.OTHER_EDITION : Status.UNRESOLVED;
            default -> Status.UNRESOLVED;
        };
    }
}

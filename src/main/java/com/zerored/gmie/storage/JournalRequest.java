package com.zerored.gmie.storage;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity;
import com.zerored.gmie.policy.Entitlement;
import com.zerored.gmie.policy.Entitlement.Destination;
import com.zerored.gmie.policy.Entitlement.Operation;
import com.zerored.gmie.source.SourceCatalog.Category;
import com.zerored.gmie.source.SourceCatalog.Dataset;
import com.zerored.gmie.source.SourceCatalog.Qualification;
import com.zerored.gmie.source.SourceCatalog.Route;
import com.zerored.gmie.temporal.TemporalEvidence;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Explicit synthetic scope and immutable inputs shared by the fixture tools and journal. */
public final class JournalRequest {
    private JournalRequest() { }

    /** Optional stricter source grant, in addition to the existing journal entitlements. */
    public interface SourceGuard {
        boolean mayStore(Instant now, java.time.Duration retention);
        boolean mayRead(Instant now);
        boolean mayProject(Observation observation, Observation.Role role, Instant decision);
        boolean matchesProof(Observation observation);
        default boolean validParent(Optional<Observation> previous, Observation next) { return true; }
        default Optional<List<String>> recoveryProofs() { return Optional.empty(); }
        default boolean allowFixtureOutput() { return true; }
        Optional<Instant> releaseUntil(String recipient, Instant now);
    }

    // A guarded qualification cannot be replayed through a legacy unguarded policy.
    static boolean matchesSource(Policy policy, Observation observation) {
        var proof = observation.temporal().clocks().get(TemporalEvidence.Field.QUALIFICATION);
        if (policy.guard().isPresent()) return policy.guard().get().matchesProof(observation);
        return proof == null || !proof.evidenceReference().startsWith("source-grant-v1:");
    }

    public record Policy(Dataset dataset, Category category, Entitlement rights,
            Map<Observation.Role, Eligibility.RolePolicy> temporalPolicies, Optional<SourceGuard> guard) {
        public Policy(Dataset dataset, Category category, Entitlement rights,
                      Map<Observation.Role, Eligibility.RolePolicy> temporalPolicies) {
            this(dataset, category, rights, temporalPolicies, Optional.empty());
        }

        public Policy {
            Objects.requireNonNull(dataset);
            Objects.requireNonNull(category);
            Objects.requireNonNull(rights);
            Objects.requireNonNull(guard);
            temporalPolicies = Map.copyOf(temporalPolicies);
            if (!dataset.id().provider().synthetic() || dataset.route() != Route.IN_MEMORY
                    || com.zerored.gmie.source.SourceCatalog.eventMemoryDataset(dataset.id())
                    || dataset.qualification() != Qualification.QUALIFIED || !dataset.categories().contains(category)) {
                throw new IllegalArgumentException("Journal policy requires a qualified invented dataset");
            }
            Eligibility.validatePolicies(temporalPolicies);
        }

        Entitlement.Scope scope(Operation operation, Destination destination) {
            return new Entitlement.Scope(dataset.id(), dataset.route(), category.name(), Entitlement.Environment.SYNTHETIC,
                    Entitlement.Purpose.FIXTURE, destination, operation, dataset.entitlementReference());
        }

        boolean matches(Observation observation) {
            return Eligibility.matches(scope(Operation.FINGERPRINT, Destination.IN_MEMORY), observation, dataset)
                    && observation.temporal().clocks().values().stream().allMatch(stamp ->
                    stamp.origin() == TemporalEvidence.Origin.SYNTHETIC || stamp.origin() == TemporalEvidence.Origin.UNKNOWN)
                    && observation.claim().predecessor().map(parent -> parent.scope().dataset().provider().synthetic())
                            .orElse(true);
        }
    }

    public record AsOf(ObservationIdentity.Id subject, TemporalEvidence.Cut cut) {
        public AsOf {
            Objects.requireNonNull(subject);
            Objects.requireNonNull(cut);
            if (subject.kind() != ObservationIdentity.Kind.LOGICAL_OBSERVATION || cut.mode() != TemporalEvidence.Mode.SYNTHETIC) {
                throw new IllegalArgumentException("Query requires a synthetic logical observation and cutoff");
            }
        }
    }

    public sealed interface Cursor permits Ordered, Opaque, Poll {
        String format();
        String value();
    }

    public record Ordered(long offset) implements Cursor {
        public Ordered {
            if (offset < 0) {
                throw new IllegalArgumentException("Ordered offset must be nonnegative");
            }
        }
        public String format() { return "ORDERED"; }
        public String value() { return Long.toString(offset); }
    }

    public record Opaque(String token) implements Cursor {
        public Opaque { token = identifier(token); }
        public String format() { return "OPAQUE"; }
        public String value() { return token; }
    }

    public record Poll(Instant watermark) implements Cursor {
        public Poll { Objects.requireNonNull(watermark); }
        public String format() { return "POLL"; }
        public String value() { return watermark.toString(); }
    }

    public record Checkpoint(String partition, UUID generation, long version, Cursor cursor) {
        public Checkpoint {
            partition = identifier(partition);
            Objects.requireNonNull(generation);
            Objects.requireNonNull(cursor);
            if (version < 0 || version == Long.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid checkpoint version");
            }
        }
    }

    public record Delivery(Observation observation, Optional<Ordered> ordered) {
        public Delivery {
            Objects.requireNonNull(observation);
            Objects.requireNonNull(ordered);
        }
        public Delivery(Observation observation) { this(observation, Optional.empty()); }
    }

    public record Batch(Checkpoint expected, Cursor next, List<Delivery> deliveries) {
        public Batch {
            Objects.requireNonNull(expected);
            Objects.requireNonNull(next);
            deliveries = List.copyOf(deliveries);
            if (deliveries.isEmpty() || deliveries.size() > 256 || !expected.cursor().format().equals(next.format())) {
                throw new IllegalArgumentException("Invalid fixture batch");
            }
        }

        boolean progresses() {
            if (next instanceof Ordered end && expected.cursor() instanceof Ordered start) {
                long offset = start.offset();
                for (var delivery : deliveries) {
                    if (offset == Long.MAX_VALUE || delivery.ordered().isEmpty()
                            || delivery.ordered().orElseThrow().offset() != ++offset) {
                        return false;
                    }
                }
                return end.offset() == offset;
            }
            if (deliveries.stream().anyMatch(delivery -> delivery.ordered().isPresent())) {
                return false;
            }
            return next instanceof Poll poll
                    ? poll.watermark().isAfter(((Poll) expected.cursor()).watermark())
                    : !next.equals(expected.cursor());
        }
    }
}

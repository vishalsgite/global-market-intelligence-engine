package com.zerored.gmie.constituent;

import static com.zerored.gmie.source.SourceCatalog.identifier;

import com.zerored.gmie.constituent.ConstituentAuthority.*;
import com.zerored.gmie.evidence.Eligibility;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence.GrantWitness;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Mode;
import com.zerored.gmie.temporal.TemporalEvidence.Use;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Structured input and ephemeral decisions for synthetic downstream planning. */
public final class ConstituentPlan {
    private ConstituentPlan() { }

    public enum State {
        QUALIFIED, UNKNOWN, AMBIGUOUS, UNAUTHORIZED, HISTORICALLY_UNAVAILABLE, INCOMPATIBLE,
        CONFLICT, WITHDRAWN, EXPIRED, INCOMPLETE, NOT_MEMBER, MEMBERSHIP_TRANSITION, RELATIONSHIP_UNAVAILABLE,
        UNSUPPORTED_INDEX, SUPPORT_CHANGED, TEMPORALLY_UNCERTAIN, MISSING_EVIDENCE
    }

    public enum Treatment { INDEPENDENT, CONTEXT_ONLY, MENTION_ONLY, WITHHELD }

    public enum MentionRole { DIRECT_SUBJECT, MENTIONED_ENTITY, CONTEXTUAL_ACTOR, POTENTIALLY_AFFECTED_CONSTITUENT }

    public sealed interface Selector permits Company, AliasText, Isin { }

    public record Company(CompanyId id) implements Selector {
        public Company { Objects.requireNonNull(id); }
    }

    /** An independent venue qualifier can resolve ticker collisions. No approximate matching is used. */
    public record AliasText(String text, Optional<AliasKind> kind, Optional<String> venue) implements Selector {
        public AliasText {
            text = ConstituentAuthority.normalize(text);
            Objects.requireNonNull(kind);
            venue = venue.map(com.zerored.gmie.source.SourceCatalog::identifier);
            if (venue.isPresent() && !kind.equals(Optional.of(AliasKind.TICKER))) {
                throw new IllegalArgumentException("Only an exact ticker supports a venue qualifier");
            }
        }
    }

    public record Isin(String value) implements Selector {
        public Isin { value = ConstituentAuthority.isin(value); }
    }

    /** Inclusive occurrence bounds; an instant has identical endpoints. */
    public record EventSpan(Instant from, Instant through) {
        public EventSpan {
            Objects.requireNonNull(from);
            Objects.requireNonNull(through);
            if (through.isBefore(from)) throw new IllegalArgumentException("Invalid occurrence interval");
        }

        public boolean within(Window effective) { return effective.contains(from) && effective.contains(through); }
        public boolean overlaps(Window effective) { return !through.isBefore(effective.from()) && from.isBefore(effective.until()); }
    }

    public record Mention(Selector selector, MentionRole role, Optional<CompanyId> affected) {
        public Mention {
            Objects.requireNonNull(selector);
            Objects.requireNonNull(role);
            Objects.requireNonNull(affected);
            if ((role == MentionRole.CONTEXTUAL_ACTOR) != affected.isPresent()) {
                throw new IllegalArgumentException("Contextual requests must name exactly one affected company");
            }
        }
    }

    public record Request(String index, Cut cut, EventSpan event, List<Mention> mentions) {
        public Request {
            index = identifier(index);
            Objects.requireNonNull(cut);
            Objects.requireNonNull(event);
            if (cut.mode() != Mode.SYNTHETIC || cut.use() != Use.KNOWN_CONTEXT || !cut.validAt().equals(cut.decisionAt())
                    || event.through().isAfter(cut.decisionAt()) || mentions.size() > 64) {
                throw new IllegalArgumentException("Constituent planning requires a bounded synthetic knowledge cutoff and a nonfuture occurrence");
            }
            mentions = List.copyOf(mentions);
        }
    }

    /** Carries only the authorized reference publication, with native clocks and verified revision lineage. */
    public record Proof(Observation publication, List<Eligibility.Edition> lineage, List<GrantWitness> grants,
            Optional<Instant> journalVisibleAt) {
        public Proof {
            lineage = List.copyOf(lineage);
            grants = List.copyOf(grants);
        }
    }

    public record Verified<T extends Definition>(T definition, Proof proof) { }

    public record Universe(State state, Optional<Completeness> coverage, int declaredFixtureCompanies,
            Optional<Proof> proof) { }

    public record Identity(State state, Optional<Verified<Entity>> company, List<Verified<Alias>> aliases,
            Optional<String> selectedSecurity, Optional<String> selectedListing) {
        public Identity { aliases = List.copyOf(aliases); }
    }

    public record SectorView(State state, List<Verified<SectorAssignment>> assignments, List<Verified<Taxonomy>> taxonomies) {
        public SectorView {
            assignments = List.copyOf(assignments);
            taxonomies = List.copyOf(taxonomies);
        }
    }

    public record Association(CompanyId affected, Proof affectedIdentity, Verified<Relationship> relationship) { }

    public record Decision(MentionRole suppliedRole, State state, Treatment treatment, Identity identity,
            MembershipStatus atOccurrence, MembershipStatus atDecision, SectorView sectors, Optional<Association> association) {
        public boolean monitoringAllowed() {
            return suppliedRole == MentionRole.DIRECT_SUBJECT && identity.state() == State.QUALIFIED && atDecision == MembershipStatus.MEMBER;
        }
    }

    /** The two target lists are intentionally distinct. Only independently eligible direct subjects can be monitored. */
    public record Result(String referencePolicy, String index, Cut cut, EventSpan event, Universe universe,
            List<Decision> decisions, List<CompanyId> monitoringTargets, List<CompanyId> independentTargets,
            List<Association> contextualAssociations) {
        public Result {
            decisions = List.copyOf(decisions);
            monitoringTargets = List.copyOf(monitoringTargets);
            independentTargets = List.copyOf(independentTargets);
            contextualAssociations = List.copyOf(contextualAssociations);
        }
    }
}

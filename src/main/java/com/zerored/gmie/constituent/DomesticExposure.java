package com.zerored.gmie.constituent;

import com.zerored.gmie.constituent.ConstituentPlan.Decision;
import com.zerored.gmie.constituent.ConstituentPlan.EventSpan;
import com.zerored.gmie.constituent.ConstituentPlan.Mention;
import com.zerored.gmie.constituent.ConstituentPlan.Request;
import com.zerored.gmie.constituent.ConstituentPlan.Result;
import com.zerored.gmie.constituent.ConstituentPlan.State;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import com.zerored.gmie.temporal.TemporalEvidence.Field;
import com.zerored.gmie.temporal.TemporalEvidence.Mode;
import com.zerored.gmie.temporal.TemporalEvidence.Origin;
import com.zerored.gmie.temporal.TemporalEvidence.Use;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Offline review of supplied subject links. Neither a company mention nor an exposure establishes a market effect. */
public final class DomesticExposure {
    private DomesticExposure() { }

    public enum Exposure { DIRECT, INDIRECT, CONTEXTUAL, AMBIGUOUS, UNKNOWN }

    /** The caller supplies an independently reviewed fixture annotation for this exact release edition. */
    public record ReviewedSubjects(Observation.RevisionRef revision, String reference, Instant availableAt,
            List<Mention> mentions) {
        public ReviewedSubjects {
            Objects.requireNonNull(revision);
            reference = SourceCatalog.identifier(reference);
            Objects.requireNonNull(availableAt);
            if (mentions.isEmpty() || mentions.size() > 64) throw new IllegalArgumentException("Expected bounded subjects");
            mentions = List.copyOf(mentions);
        }
    }

    /** Both views use the same decision-time knowledge cut. Their effective identity and sector dates differ. */
    public record Review(ReviewedSubjects subjects, Field anchor, EventEvidence.Binding source, Result atOccurrence,
            Result atDecision, List<Exposure> exposures) {
        public Review { exposures = List.copyOf(exposures); }
    }

    public static Optional<Review> review(ConstituentPlanner planner, EventEvidence source, Observation fact,
            Cut cut, ReviewedSubjects subjects) {
        if (cut.mode() != Mode.SYNTHETIC || cut.use() != Use.KNOWN_CONTEXT || !cut.decisionAt().equals(cut.validAt())
                || !subjects.revision().equals(fact.claim().revision()) || !subjects.availableAt().isBefore(cut.decisionAt())
                || fact.sourceDocumentId().isEmpty() || SourceCatalog.internalReferenceSchema(source.schema())
                || fact.category() == SourceCatalog.Category.MARKET || fact.category() == SourceCatalog.Category.SCHEDULE) {
            return Optional.empty();
        }
        var pointer = new EventEvidence.Pointer(subjects.revision(), fact.category(), Optional.empty());
        var reviewCut = new Cut(subjects.availableAt(), subjects.availableAt(), cut.mode(), cut.use(), Optional.empty());
        var read = source.readAt(pointer, reviewCut);
        if (read.status() != EventEvidence.Status.AVAILABLE || read.observation().filter(fact::equals).isEmpty()
                || read.binding().isEmpty() || !read.equals(source.readAt(pointer, cut))) return Optional.empty();

        var clocks = fact.temporal().clocks();
        var publication = clocks.get(Field.SOURCE_PUBLICATION);
        if (publication == null || publication.origin() != Origin.SYNTHETIC || publication.bounds().isEmpty()) {
            return Optional.empty();
        }
        var anchor = clocks.containsKey(Field.OCCURRENCE) ? Field.OCCURRENCE : Field.SOURCE_PUBLICATION;
        var stamp = clocks.get(anchor);
        if (stamp.origin() != Origin.SYNTHETIC || stamp.bounds().isEmpty()) return Optional.empty();
        var bounds = stamp.bounds().orElseThrow();
        var event = new EventSpan(bounds.earliest(), bounds.latest());
        var decision = new EventSpan(cut.decisionAt(), cut.decisionAt());
        var then = planner.plan(new Request(ConstituentAuthority.INDEX, cut, event, subjects.mentions()));
        var now = planner.plan(new Request(ConstituentAuthority.INDEX, cut, decision, subjects.mentions()));
        if (!then.universe().equals(now.universe()) || !read.equals(source.readAt(pointer, cut))) return Optional.empty();
        var exposures = new ArrayList<Exposure>();
        for (int i = 0; i < subjects.mentions().size(); i++) {
            exposures.add(classify(then.decisions().get(i), now.decisions().get(i)));
        }
        return Optional.of(new Review(subjects, anchor, read.binding().orElseThrow(), then, now, exposures));
    }

    private static Exposure classify(Decision then, Decision now) {
        if (ambiguous(then.state()) || ambiguous(now.state())) return Exposure.AMBIGUOUS;
        if (then.state() != State.QUALIFIED || now.state() != State.QUALIFIED) return Exposure.UNKNOWN;
        if (!then.identity().company().equals(now.identity().company())
                || !then.identity().selectedSecurity().equals(now.identity().selectedSecurity())
                || !then.association().equals(now.association())) return Exposure.AMBIGUOUS;
        if (then.treatment() != now.treatment()) return Exposure.UNKNOWN;
        return switch (then.treatment()) {
            case INDEPENDENT -> Exposure.DIRECT;
            case CONTEXT_ONLY -> then.association().isPresent() ? Exposure.INDIRECT : Exposure.UNKNOWN;
            case MENTION_ONLY -> Exposure.CONTEXTUAL;
            case WITHHELD -> Exposure.UNKNOWN;
        };
    }

    private static boolean ambiguous(State state) {
        return state == State.AMBIGUOUS || state == State.CONFLICT || state == State.MEMBERSHIP_TRANSITION;
    }
}

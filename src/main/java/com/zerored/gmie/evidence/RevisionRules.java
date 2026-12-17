package com.zerored.gmie.evidence;

import com.zerored.gmie.evidence.EvidenceValidator.QualifiedRevision;
import com.zerored.gmie.evidence.Observation.Change;
import com.zerored.gmie.evidence.Observation.Claim;
import com.zerored.gmie.evidence.Observation.RevisionRef;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Pure evaluation of one bounded, caller-supplied as-of history. No changes to a journal. */
public final class RevisionRules {
    public static final int MAX_HISTORY = 256;

    public enum Status {
        CURRENT, DUPLICATE_DELIVERY, REPEATED_PUBLICATION, SUPERSEDED, WITHDRAWN,
        CONFLICT, MISSING_PREDECESSOR, OUT_OF_ORDER, INVALID_RELATIONSHIP, CYCLE
    }

    private RevisionRules() { }

    public static Status evaluate(QualifiedRevision candidate, Collection<QualifiedRevision> visible,
            Set<RevisionRef> unavailableAtCut) {
        if (visible.size() + unavailableAtCut.size() > MAX_HISTORY) {
            throw new IllegalArgumentException("Revision history exceeds foundation limit");
        }
        var target = candidate.observation().claim().revision();
        var byRef = new HashMap<RevisionRef, QualifiedRevision>();
        for (var version : visible) {
            var ref = version.observation().claim().revision();
            if (!ref.sameSubject(target)) {
                continue;
            }
            var existing = byRef.putIfAbsent(ref, version);
            if (existing != null && !existing.sameAssertion(version)) {
                return Status.CONFLICT;
            }
        }
        var stored = byRef.putIfAbsent(target, candidate);
        if (stored != null && !stored.sameAssertion(candidate)) {
            return Status.CONFLICT;
        }

        if (byRef.values().stream().anyMatch(version -> !relationshipValid(version.observation().claim()))) {
            return Status.INVALID_RELATIONSHIP;
        }
        if (byRef.keySet().stream().anyMatch(ref -> hasCycle(ref, byRef))) {
            return Status.CYCLE;
        }
        var missing = new HashSet<RevisionRef>();
        var successor = new HashMap<RevisionRef, QualifiedRevision>();
        int origins = 0;
        for (var version : byRef.values()) {
            var claim = version.observation().claim();
            if (claim.change() == Change.ORIGINAL) {
                origins++;
                continue;
            }
            var parentRef = claim.predecessor().orElseThrow();
            var parent = byRef.get(parentRef);
            if (parent == null) {
                missing.add(parentRef);
            } else if (parent.observation().claim().change() == Change.REPRINT
                    || parent.observation().claim().change() == Change.WITHDRAWAL) {
                return Status.INVALID_RELATIONSHIP;
            } else if (claim.change() == Change.REPRINT) {
                if (!parent.contentFingerprint().equals(version.contentFingerprint())) {
                    return Status.CONFLICT;
                }
            } else if (successor.putIfAbsent(parentRef, version) != null) {
                return Status.CONFLICT;
            }
        }
        if (origins > 1) {
            return Status.CONFLICT;
        }
        if (!missing.isEmpty()) {
            return missing.stream().allMatch(unavailableAtCut::contains)
                    ? Status.OUT_OF_ORDER : Status.MISSING_PREDECESSOR;
        }
        if (candidate.observation().claim().change() == Change.REPRINT) {
            return Status.REPEATED_PUBLICATION;
        }
        if (candidate.observation().claim().change() == Change.WITHDRAWAL) {
            return Status.WITHDRAWN;
        }
        var child = successor.get(target);
        if (child != null) {
            return child.observation().claim().change() == Change.WITHDRAWAL
                    ? Status.WITHDRAWN : Status.SUPERSEDED;
        }
        return stored == null ? Status.CURRENT : Status.DUPLICATE_DELIVERY;
    }

    /** Called only for a verified current edition or terminal withdrawal, using the same visible history. */
    static List<Eligibility.Edition> lineage(QualifiedRevision head, Collection<QualifiedRevision> visible) {
        var history = new HashMap<RevisionRef, QualifiedRevision>();
        visible.forEach(edition -> history.put(edition.observation().claim().revision(), edition));
        var editions = new ArrayList<Eligibility.Edition>();
        for (var current = head; current != null;) {
            var claim = current.observation().claim();
            editions.add(new Eligibility.Edition(claim.revision(), current.assertionFingerprint()));
            current = claim.predecessor().map(parent -> Objects.requireNonNull(history.get(parent))).orElse(null);
        }
        return List.copyOf(editions.reversed());
    }

    private static boolean relationshipValid(Claim claim) {
        if ((claim.change() == Change.ORIGINAL) == claim.predecessor().isPresent()) {
            return false;
        }
        return claim.predecessor().filter(parent -> !parent.sameSubject(claim.revision())).isEmpty();
    }

    private static boolean hasCycle(RevisionRef start, Map<RevisionRef, QualifiedRevision> revisions) {
        var visited = new HashSet<RevisionRef>();
        for (var current = Optional.of(start); current.isPresent();) {
            var ref = current.get();
            if (!visited.add(ref)) {
                return true;
            }
            var revision = revisions.get(ref);
            current = revision == null ? Optional.empty() : revision.observation().claim().predecessor();
        }
        return false;
    }

}

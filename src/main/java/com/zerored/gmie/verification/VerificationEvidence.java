package com.zerored.gmie.verification;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.event.EventEvidence;
import com.zerored.gmie.storage.FixtureJournal;
import com.zerored.gmie.storage.JournalRequest;
import java.util.function.Supplier;

/** Shared invented verification scenario over either approved journal. */
interface VerificationEvidence {
    EventEvidence reader(JournalRequest.Policy policy);
    void admit(JournalRequest.Policy policy, Observation fact);
    void witness(JournalRequest.Policy policy);
    <T> T snapshot(Supplier<T> work);

    static VerificationEvidence fixture(FixtureJournal journal) {
        return new VerificationEvidence() {
            @Override public EventEvidence reader(JournalRequest.Policy policy) { return new EventEvidence.Journal(journal, policy); }
            @Override public void admit(JournalRequest.Policy policy, Observation fact) {
                var outcome = journal.append(policy, fact).outcome();
                switch (outcome) {
                    case QUALIFIED, DUPLICATE, CORRECTION, WITHDRAWAL -> { }
                    default -> throw new IllegalStateException("Fixture evidence withheld: " + outcome);
                }
            }
            @Override public void witness(JournalRequest.Policy policy) { journal.recoverVisibility(policy); }
            @Override public <T> T snapshot(Supplier<T> work) { return journal.withReadSnapshot(work); }
        };
    }
}

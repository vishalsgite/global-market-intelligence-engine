# Phase 4.2C.4-R.1 — Consumer evidence integrity closure

Independent review reference **GMIE-4.2C.4-IR-001**. The clean local checkout and public remote `main` matched the reviewed baseline `e8d8541b0d4775570b6d0ebd8fe7666c0ebdb8e0` before edits. This remediation is limited to Service 4 synthetic verification and awaits independent re-review.

## Reproduced defects and closure

| Case | Executed against reviewed production code | Expected regression and corrected result |
| --- | --- | --- |
| P1-01 article | Both fixture routes qualified the same revision ID with different publication markers. The consumer returned `POSITIVE` and item state `DEGRADED` while its reader held the negative article. | The unchanged assertion requires no released event and insufficient coverage. The exchange exposes a conflicting supporting assertion. |
| P1-02 monitor | Both routes qualified the same monitoring revision ID. The producer marker was COMPLETE and the independent marker FAILED. The exchange returned `NO_QUALIFYING_NEWS` and sufficient coverage. | The unchanged assertion requires withholding no-news and complete coverage. The exchange reports conflict with insufficient coverage. |
| Adjacent surprise actual | The actual reader independently qualified a different value under the same release revision. The consumer returned qualified surprise context. | The identical test now withholds the whole surprise reference. The matched assertion control remains qualified. |
| Adjacent surprise expectation | The expectation reader independently qualified a different pre-release value under the same expectation revision. The consumer returned qualified context. | The identical test now withholds surprise context. The matched assertion control remains qualified. |

The root cause of all four reproductions was independent rereading by revision identity alone. The reader now supplies a redacted internal equality witness using the already authorized assertion fingerprint and full ordered predecessor fingerprint chain. It also binds role, quality, coverage, qualified clock coordinates and causal positions, and committed visibility. Claim type, predecessor identity and native markers are part of the established assertion fingerprint. Transport response-generation metadata and textual clock-witness labels do not establish different assertions. The change neither generates fingerprints independently nor returns them in the consumer envelope.

## Adjacent-path audit

- A reconciled news event releases only after every exact contributor matches, including copies and contributors not represented by a surviving finding. Historical comparisons match both the producer's comparison snapshot and the independently evaluated earlier view. Corrections and withdrawals retain ordered lineage. A replacement candidate whose evidence does not match cannot supply a replacement edition to an unresolved result.
- Monitoring compares the exact qualified producer monitor. It also verifies the qualified publications behind coverage freshness. The producer's existing historical receipt reconciliation, superseded and withdrawn delivery evidence, and replay-floor checks still determine coverage. Missing reader evidence withholds completeness. A contradictory assertion yields conflict instead of a replacement monitoring result.
- Surprise uses distinct verified binds for actual and expectation. The recipient rereads the actual at the actual's eligible cutoff and the expectation at the original pre-release cutoff. A different actual, expectation, lineage or relevant committed visibility withholds the context reference.
- Authority and relationships carry the constituent planner's qualified proof and require current recipient grants for each disclosed dependency. These projection paths retain the original proof and do not replace it with a second read by ID. The consumer availability marker supplies one separately qualified read whose content and durable clock must match the exact eligible assessment and witness scope. Existing tests cover those gates. No equivalent ID-only assertion reread was found there.

## Executed regressions

| Requirement | Evidence |
| --- | --- |
| 1–2. Unchanged reviewer assertions before and after | `ConstituentConsumerTest#reviewProducer*` failed both cases before the fix and passed both after it. |
| 3–4. Equivalent evidence qualifies and a different article marker is withheld | Consumer active-member and equivalent-clock-label controls, the reviewer article case and the dual-journal article case. |
| 5. Contradictory type or predecessor lineage | `aQualifiedCorrectionCannotServeAsTheProducerWithdrawal` and `sameCorrectionWithDifferentVerifiedParentIsWithheld`. The latter qualifies the same head on each reader with a different verified ancestor. |
| 6–7. Conflicting and correct zero-result monitoring | Reviewer monitoring case and dual-journal COMPLETE/FAILED case, including a correct complete zero-results control and neutral-story baseline. |
| 8. Missing or expired support | Existing degraded-coverage, retention and purge/replay controls. |
| 9–10. Correction and withdrawal chronology | Existing retrieval, canonical-copy and PostgreSQL historical tests and the new conflicting-withdrawal control. |
| 11. Multiple contributors | Two independent canonical contributors remain one producer event. One mismatched contributor withholds the event and coverage freshness even when the monitoring marker agrees. |
| 12. Independent current permissions | Existing producer text, source and recipient rights denials, including PostgreSQL. |
| 13. Committed-visibility boundary | Existing journal consumer test excludes a later commit at the earlier cut. New dual-journal cases compare different independently qualified assertions with equal committed visibility. |
| 14. Consumer availability | Existing exact-witness test checks that the earlier cut remains unavailable and a later witness preserves the eligible assessment identity. |
| 15. Output minimization | Existing body, private document and provenance controls plus the redacted-binding output check. Evidence fingerprints remain internal. |
| 16. Publication fences | PostgreSQL checks for native v2, constituent, and news, and the explicit internal consumer-witness control. The witness remains readable through the journal while outbox preparation is withheld. |

The dual-journal regressions appended the competing assertions independently using normal journal writes, proved both available for the same revision and commit time, and reproduced the withheld consumer results after both journals reopened. Each journal used its own schema, storage, loopback port and authorization guard.

## Build and isolation

| Command | Executed result |
| --- | --- |
| `mvn -B -ntp -o -Dtest=ConstituentConsumerTest#reviewProducer* test` | Both unchanged reviewer regressions failed against the reviewed implementation. |
| `mvn -B -ntp -o -Dtest=SurpriseEngineTest#reviewSurprise* test` | Both adjacent surprise regressions failed against the reviewed implementation. |
| `mvn -B -ntp -o -Dtest=ConstituentConsumerTest,SurpriseEngineTest,NewsEngineTest,EventEngineTest test` | 120 passed after the binding correction, including all four original and adjacent repros. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Executed `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. The full run after the coverage change passed all **405 tests**, including **395 baseline tests** and **58 PostgreSQL cases**, with zero failures, errors or skips. The ten additions comprise eight offline cases and two PostgreSQL cases. |
| Same isolated script with `MAVEN_ARGS=-Dtest=ConstituentConsumerTest,SurpriseEngineTest,NewsEngineTest,EventEngineTest,FixturePostgresTest#consumerRejectsConflictingIndependentlyQualifiedJournals` | **126 passed**, including the two dual-journal cases and the final internal-witness outbox assertion. Zero failures, errors or skips. Label `gmie.fixture=b3dbdab2bc29461687b9d9ea94bb67df`, loopback ports 58438 and 58441, zero resources after cleanup. |
| `docker compose -f compose.yaml config --quiet` | Passed without deployment. |

The final fixture group was `gmie.fixture=c7fe021f62814b859f26ee3f39455c7a` with dynamic loopback ports 56669 and 56673. PostgreSQL 16.16 reported `fsync=on` and `synchronous_commit=on` for both journals. Exact-label checks returned zero containers, networks and volumes after cleanup. The first full run used label `gmie.fixture=f1b3b4ee040d436f8857e4235dbfa6ea` and also left zero resources.

Compose validated without deployment. Flyway V1 `d84223f425fe74ba99556c29f7107b2b1413899d` and V2 `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca` matched the reviewed files byte-for-byte. GMIE remains NIFTY-only with contextual India VIX, inactive BANKNIFTY and all eight provider routes disabled. No upstream service, persistent contract, upstream resource or production publication changed.

## Changed files and remaining gates

- `ConsumerExchange.java`, `ConsumerContext.java`, `NewsEngine.java` and `NewsModel.java` bind producer evidence to consumer release.
- `EventEvidence.java`, `EventEngine.java`, `EventModel.java`, `SurpriseEngine.java` and `SurpriseModel.java` carry qualified opaque assertions.
- `ConstituentConsumerTest.java`, `SurpriseEngineTest.java`, `FixturePostgresTest.java` and `scripts/verify-phase-4.1d.ps1` run controlled offline and isolated PostgreSQL checks.
- The exchange contract, news architecture, verification ledger, roadmap and changelog record the remediation and review gate.

The contract applies to declared synthetic evidence and remains ephemeral. Production access, rights, transport and empirical effects require separate evidence and approval. Independent acceptance, Phase 4.3A and downstream operation remain gated.

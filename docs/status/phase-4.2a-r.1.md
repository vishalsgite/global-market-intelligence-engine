# Phase 4.2A-R.1 canonical event continuity and novelty remediation

**Review reference:** GMIE-4.2A-IR-001. Starting revision `8cd681cd8d42fc06bc1cbaeeb22fc13587a6b979` on `main`. The independent reviewer verified the published change and reproduced the three findings with Java 21 in-memory execution and dependency stubs. That independent run did not exercise PostgreSQL. The scope here is the bounded synthetic GMIE research slice.

## Baseline and corrected results

The focused three-case suite ran on the starting implementation after adding only tests. It produced three expected failures. The same test bodies passed after remediation and in the final full verification.

| Finding | Reviewed baseline behavior | Remediated behavior |
| --- | --- | --- |
| P1-01 | The original and first correction shared the canonical event. A second correction fell back to the native ID and returned an empty earlier revision reference. | Eligible original, corrections and terminal withdrawal resolve through their verified native ancestry. The second correction retains the original event and the comparison to the first correction. |
| P1-02 | A later eligible identity proof converted a fallback ID into a canonical ID and returned `FIRST_IN_VIEW` with no previous revision reference for unchanged source evidence. | The later view records the earlier fallback and verified shared native subjects. Economic novelty is `UNCHANGED` for the same information. Earlier separation remains reproducible. |
| P1-03 | Two cutoffs shared the same withdrawal edition and event revision. Each assessment still reported `WITHDRAWAL`. | First qualifying transition reports `WITHDRAWAL`. The later unchanged cut remains lifecycle `WITHDRAWN` and reports `UNCHANGED`. New, persistent and resolved disputes are tested separately. |

## Chosen boundaries

- The existing source gate returns a bounded summary of the verified root-to-head editions and their authorized fingerprints. It produces that summary only after native revision closure, causal visibility, entitlement and applicable retention checks. The event engine uses compatible configured definitions and eligible proofs on those exact verified entries. It withholds incompatible or contradictory chains, without traversing policy as if it were source history.
- As-of comparison associates a later canonical event with earlier fallback events through common verified native subjects. It retains each prior event and evidence revision referenced by that comparison. It returns typed comparison gaps when matching evidence is unavailable, unauthorized, expired, or uncertain. For an omitted comparison, the result explicitly states that no comparison was requested.
- Event evidence revision v2 includes the native edition manifest and authorized ancestry fingerprints. An assessment ID separately binds its cut and optional comparison, eligible clocks, permission evidence, adjudications and results. A receipt-only change, different comparison, or late proof can therefore produce a different assessment without inventing a new native observation.
- Novelty reports transitions within complete authorized comparison evidence. New agreement, independently supported corroboration, dissent, additional components, correction, withdrawal, conflict creation and conflict resolution stay distinct. Loss of coverage supplies no authoritative withdrawal or market-awareness inference. See the [implemented contract](../architecture/lld/event-interpretation.md).

## Required regression ledger

| # | Scenario and executed assertion |
| --- | --- |
| 1–3 | The original, first and second corrections, and a third successive correction keep one canonical ID. Supported ancestry is ordered from the original to the eligible head. |
| 4 | Withdrawal after the multigeneration chain keeps the same ID and binds its native predecessor. Tested in PostgreSQL as well as memory. |
| 5–6 | Missing and out-of-order predecessors withhold the event. A complete later chain is usable. Historical orphan visibility stays withheld after PostgreSQL restart. |
| 7–8 | Contradictory eligible identity proofs and any incompatible native ancestor definition yield explicit withheld statuses. Cycles and over-bound inputs are also covered. |
| 9–11 | An identity proof available only after the first eligible observation leaves the earlier fallback intact. Later confirmation links it without first-in-view novelty. |
| 12–13 | Two unresolved candidates stay separate through the earlier cut. Eligible later matching retains both earlier comparison references. Ambiguous relationship alone never merges them. |
| 14 | A new substantive clause after matching remains an additional component. Same-cut assessments with different comparison evidence have different assessment IDs. |
| 15–16 | First authoritative withdrawal reports a transition. An unchanged withdrawal remains withdrawn, with no repeated transition. |
| 17–19 | New conflict, unchanged unresolved conflict and resolution by an applicable authority produce distinct outcomes. Dissent remains visible. |
| 20 | A new correction can be substantive. Reevaluation of the same correction stays unchanged. |
| 21 | Unauthorized, missing and expired comparison evidence withholds novelty. A still-qualified current observation stays visible and gains no withdrawal. |
| 22 | Native v2 market context roles preserve the source event and novelty. |
| 23–24 | Real PostgreSQL restart reconstructs durable revision closure and historic visibility. Expired/purged evidence is unavailable, and the replay floor prevents stale restoration. |
| 25–26 | Existing native v2 outbox, eight real-provider activation and NIFTY-only regression fences remain in force. |

The exact reproduction and additional matrix are in [EventEngineTest](../../src/test/java/com/zerored/gmie/EventEngineTest.java). [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java) covers durability, comparison expiry, and the preserved outbox behavior.

## Executed verification

- Baseline: `mvn -B -ntp -o -Dtest=EventEngineTest#reviewP101SecondCorrectionPreservesRootCanonicalProof+reviewP102LateIdentityProofPreservesComparisonWithoutCreatingAnEvent+reviewP103PersistentWithdrawalIsUnchanged test` reported 3 tests and 3 expected failures on the original implementation.
- The first focused after run `mvn -B -ntp -o -Dtest=EventEngineTest test` passed all 15 cases then present. The expanded offline suite and real PostgreSQL cases ran in the final build.

| Verification | Result |
| --- | --- |
| Identical three-case repro command after remediation | 3 passed, 0 failed, 0 errors, 0 skipped. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` on the final code. **230 passed, 0 failures, 0 errors, 0 skipped**, including all 216 baseline tests. Added 12 in-memory event cases and two PostgreSQL cases. Total PostgreSQL integration tests 35. Build completed in 1m08s. |
| Isolated database | PostgreSQL 16.16 fixture `gmie-41d-bea8af555d884d759b0fcbc3bfc55fa2` on dynamic loopback port 52368, with its own network and volume, fsync on, and synchronous commit on. Cleanup left zero labeled containers, networks and volumes. |
| Static checks | Compose config and staged diff validation passed. Both published Flyway migration files are byte-for-byte equal to the reviewed baseline. |

The existing Flyway migrations, schema, evidence rows, dependencies and shared infrastructure were preserved. Event evidence revision v2 applies to ephemeral research results through this implementation. Native observation and publisher edition IDs, journal schema and original evidence bytes stay unchanged.

## Scope and remaining review

Only GMIE changed. NIFTY and existing India VIX context remain within scope. BANKNIFTY and all eight real providers remain inactive. No provider access, account operations, credentials, downstream publication, persistent event graph or empirical impact model were introduced. The result still depends on the supplied authorized evidence cohort and reviewed manifest. It makes no claim about real market awareness, complete source coverage or predictive effects. Independent re-review and owner authorization are prerequisites for Phase 4.2B.

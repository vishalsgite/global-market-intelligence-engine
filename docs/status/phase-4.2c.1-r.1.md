# Phase 4.2C.1-R.1 constituent temporal ambiguity remediation

Independent review **GMIE-4.2C.1-IR-001** identified P1-01 at `e1785b1360b2718b46c2d106a1a29c3f3c6538c2`. The four exact offline reproductions failed before production code changed. The same assertions passed after remediation. Independent acceptance is pending.

## Before and after

All cases use event occurrence T+20 and cutoff T+35. The competing edition was created at T+30. Synthetic availability and qualification were bounded by T+30 and T+40. Consumer durability was bounded by T+31 and T+41. The temporal gate returned `FUTURE` with `knownLater=false` because the relevant bounds overlapped the cutoff.

| Reviewer case | Reviewed baseline | After remediation |
| --- | --- | --- |
| A. Competing official name | Company A qualified and entered both target lists. | Identity withheld. Assessment and monitoring target lists are empty. |
| B. Competing ISIN | Company A qualified and entered both target lists. | Identity withheld. Assessment and monitoring target lists are empty. |
| C. Competing primary sector | Primary sector was qualified. | Classification withheld. A remains eligible for independent assessment and monitoring. |
| D. Competing relationship | One contextual association was qualified. | Association withheld. No independent or monitoring target is created for the supplier. |

## Root cause and contract

The planner converted unresolved temporal rejections to `HISTORICALLY_UNAVAILABLE`, a nonblocking state in uniqueness decisions. A rejected competitor could therefore disappear even when the evidence could have been available at the cutoff.

The planner now skips a temporal candidate only when its qualified evidence read proves cutoff exclusion. It reports `TEMPORALLY_UNCERTAIN` for a temporal rejection without that proof and `MISSING_EVIDENCE` for a registered reference without readable evidence. Both states withhold a unique result. Conflict, withdrawal, expiry and authorization retain separate dispositions. Membership remains independently usable when a sector assignment or contextual relationship is withheld.

The synthetic constituent journal path reads scoped visibility for the exact revision under the same repeatable-read transaction as the authorized history. A witness at or after the cutoff proves the edition was outside the strict-before view. A missing row or visibility witness gives no such proof. When the edition is already journal-visible, the existing temporal evaluator still governs source and processing clocks. The journal does not decode a later row to infer its availability. The planner still re-evaluates its supporting reads. Accepted identity and fingerprint contracts, retention, replay floors and outbox restrictions continue to apply.

## Executed verification

| Command | Result |
| --- | --- |
| `mvn -B -ntp -o '-Dtest=ConstituentPlannerTest#reviewP101*' test` on the reviewed production baseline | 4 executed, 4 expected assertion failures, 0 errors, 0 skipped. |
| Identical command after remediation | 4 passed, 0 failures, 0 errors, 0 skipped. |
| `mvn -B -ntp -o '-Dtest=ConstituentPlannerTest,ContextAlignmentTest,SurpriseEngineTest,EventEngineTest,GlobalMarketOfflineTest' test` | 125 passed, 0 failures, 0 errors, 0 skipped. |
| `MAVEN_ARGS=-Dtest=FixturePostgresTest#reviewConstituent*+constituentAuthority*` with `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | 5 PostgreSQL tests passed, including the 3 new cases. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | 327 passed, including 48 PostgreSQL cases, with 0 failures, 0 errors and 0 skips. All 316 baseline cases ran. Added 8 offline and 3 PostgreSQL cases. |
| `docker compose -f compose.yaml config --quiet` and migration blob comparison | Compose validation succeeded without deployment. Flyway V1 and V2 matched the reviewed Git blobs. |

The new offline controls cover genuinely later alias, ISIN, sector and relationship publications and the transition to ambiguity or conflict after competing evidence qualifies. They also cover missing and unknown availability, contradictory clocks and an exact cutoff tie without comparable ordering. The bounded fixture does not gain the exact consumer witness required for qualification merely because its range has passed.

PostgreSQL 16.16 ran with `fsync=on` and `synchronous_commit=on`. The new cases cover committed evidence with overlapping clocks, backdated payload clocks with later committed visibility, and fault injection between commit and the visibility witness. Recovery provides a later witness and cannot backdate knowledge. Reopening reproduces the applicable historical plans. Existing historical correction, withdrawal, authorization, expiry, purge, replay-floor and publication tests ran in the full suite. The targeted fixture label was `gmie.fixture=c5ba3c0c0a0648d4a5b52412cec9b35d` and the full fixture label was `gmie.fixture=95f54cfba40a461db249af2e8375a2bc`. Each had a dedicated container, network, volume and dynamic loopback port. Exact-label checks found zero containers, networks and volumes after cleanup.

During implementation, a missed internal method argument caused a compile error and was fixed before verification. A new control initially expected a bounded consumer clock to become qualified after its range ended. The finalized test asserts the existing exact-witness policy. The four reviewer assertions and the baseline assertions were preserved.

## Changed files

- `ConstituentPlan.java` and `ConstituentPlanner.java` add and enforce the two withholding states.
- `EventEvidence.java` and `FixtureJournal.java` carry exact-edition visibility proof through the authorized synthetic read.
- `ConstituentPlannerTest.java` and `FixturePostgresTest.java` reproduce the four cases and test timing, recovery and reopening controls.
- `docs/architecture/lld/constituent-authority.md`, `docs/roadmap/phases.md`, `docs/testing/verification.md`, `CHANGELOG.md` and this report record the contract, execution evidence and review gate.

This change is limited to Service 4. NIFTY remains the sole forecast underlying, India VIX remains contextual, BANKNIFTY remains inactive and all eight actual providers remain disabled. No real acquisition, dependencies, migrations, publishing or shared infrastructure changes were introduced. The synthetic tests establish neither actual authority coverage nor provider rights. The intended combined Phase 4.2C.2 and 4.2C.3 prompt remains gated on independent acceptance and separate owner authorization.

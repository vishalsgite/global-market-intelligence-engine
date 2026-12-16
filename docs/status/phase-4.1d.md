# Phase 4.1D execution and independent review handoff

## Entry decision and reproduction

Approved baseline `ff84c5e424a2588af081623fc00f5dc923edc072` on `main`. Independent approval with conditions **GMIE-4.1A-R.1-IR-001** and separate owner authorization cover this isolated fixture implementation. Work began with a clean tree and a matching origin branch.

| Step | Executed evidence |
|---|---|
| Baseline reproduction | `mvn -B -ntp -o -Dtest=CausalRevisionEntryTest test` on the approved production code with the new test. One test failed. Correction returned `ORDER_NOT_BEFORE` and original was incorrectly withheld with `HISTORY_UNRESOLVED`. |
| Entry fix verification | The identical reproduction and two additional matrix tests passed before persistence implementation. Comparable equal/later offsets are outside a strict earlier cut. Earlier qualifying offsets permit a successor, including at equal timestamps. Missing or unrelated positions at timestamp equality, overlapping uncertainty and contradictory assertion clocks remain unresolved. Corrections and withdrawals share the cutoff rules. |
| Scope freeze | [Fixture schema, ownership, transaction contract, retention and recovery](../architecture/lld/phase-4.1d-storage.md) were recorded before persistence implementation. |

`TemporalEvidence.knownUnavailable` explicitly classifies demonstrable exclusion. `Eligibility.evaluate` omits those successors from the earlier revision graph while retaining predecessor visibility information. A future upper bound that overlaps the cutoff cannot establish known exclusion.

## Implemented boundaries and test trace

| Criterion | Disposition | Executed verification |
|---|---|---|
| D01. Causal entry remediation | PASS | Baseline fail and corrected suite with `CausalRevisionEntryTest`. |
| D02. PostgreSQL bootstrap and deterministic migration | PASS | `reproducibleMigrationsFenceAndPermissions`, `migrationChecksumMismatchFailsBeforeApplicationServiceIsCreated`; separate logins, isolated marker, DB version, repeated migration, migration checksum rejection, runtime DDL and evidence mutation denied. |
| D03. Default startup and disabled providers | PASS | Existing `GmieApplicationTest`, `FoundationConfigurationTest`, and synthetic entitlement matrix; fixture activation additionally exercised through Spring. |
| D04. Typed normalization, structural validation and quality | PASS | `FixtureStorageContractTest`; exact normalized economics, typed market/publication/report/schedule values, units, precision and source clocks; explicit quality/coverage without rejected payloads. |
| D05. Durable identity and append-only dispositions | PASS | `insertsOnceAndPreservesExactDecimalAndKnowledgeCutAcrossRestart`, `concurrentDeliveryAndCheckpointWritersAreIdempotent`; exact retry journal idempotency, first evidence retained and duplicate delivery recorded. |
| D06. Revision reconciliation and conflict safety | PASS | `outOfOrderReprintConflictsCyclesAndInvalidPredecessorsAreDurable`, `incompatibleCategoriesForOneNativeIdentityBecomeVisibleConflictOnlyLater`, `correctionWithdrawalAndCausalVisibilityReconstructHistoricalViews`. Missing predecessors, cycles, reprints, cross-observation parents, conflicting revisions and withdrawals are independently exercised. |
| D07. Known-as-of reads and restart | PASS | `exactWindowAndDateOnlyEvidenceRemainDistinctAfterStorage`, `activatesThroughSpringAndRecoversACommittedRowWithoutBackdatingVisibility`, cutoff reconstruction before correction and through withdrawals, and restart equality tests. |
| D08. Progress CAS and unresolved batches | PASS | `checkpointFaultsRollBackAndOrderedResumeUsesGenerationAndCas`, `opaqueAndPollingCursorsNeverAdvancePastUnresolvedEvidence`, `concurrentDeliveryAndCheckpointWritersAreIdempotent`. Same-stream stale generation, out-of-order ordered offsets, opaque retry identity and polling progress verified. |
| D09. Atomicity and failure recovery | PASS | Injected failure before journal commit, on a second batch item, between journal and cursor, after commit before witness, between output and outbox, and during retry. Checked no advancement on rollback or unresolved replacement input. Unavailable database and migration corruption cause explicit failure. |
| D10. Entitlement and retention | PASS | `FixtureStorageContractTest`, `deniesRetentionWithoutRecordingRestrictedIdentifiersAndRechecksCurrentRights`, `cleanupRemovesExpiredSubjectAndItsProjections`. Conditions and expiry verified with synthetic grants and database permissions. |
| D11. Outbox atomicity and recovery | PASS | `outputAndOutboxAreAtomicAndRetriesSurviveRestart`; one output and outbox, duplicate idempotency, restart after retry, stale/foreign owner handling, exhausted state and retry timing. |
| D12. Resource limits and measurements | PASS | `reportsModerateSyntheticStorageGrowthAndPointInTimePlan`; test settings 32 items/batch, bounded JDBC timeouts, capped fixture, observed EXPLAIN plan. |
| D13. Production source access, entitlement and Kafka delivery | NOT APPLICABLE | Explicitly outside this authorization. The fixture does not establish legal provider rights, producer or consumer availability, or cross-system exactly-once delivery. |
| D14. Independent code, durability and architecture acceptance | PENDING | Phase 4.1D requires independent review before any later implementation. |

## Executed verification

- Ran `powershell -NoProfile -ExecutionPolicy Bypass -File scripts/verify-phase-4.1d.ps1 -Offline`, which runs `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. **149 tests passed**, including the unchanged 128 baseline tests. Zero failures, errors or skips. Maven elapsed **1 min 9 s**.
- The fixture used the existing pin for PostgreSQL 16.16 on a dedicated Docker bridge, loopback port and named volume. PostgreSQL reported `fsync=on` and `synchronous_commit=on`. A successful run tears down only the resources with the exact fixture label and matching identity. Checked the stopped fixture resources were removed.
- The 96-observation workload inserted three batches of 32. Measured **2,123 ms** for writes, checkpoint transactions and visibility confirmation, and **385,024 bytes** in the evidence relation, including indexes and TOAST. The point-in-time subject query used `evidence_scope_cut` and `visibility_pkey`. PostgreSQL EXPLAIN ANALYZE reported **0.525 ms** execution with warm local buffers. This small synthetic measurement provides no production capacity or latency guarantee.
- Maven Surefire XML/text is generated under `target/surefire-reports`. The phase transcript is `gmie-phase-4.1d-published-verification.log` in the host temporary directory. The relevant measurements above are preserved here without committing build products, runtime logs or fixture secrets.
- Rendered three Mermaid diagrams using Mermaid CLI 12.2.0 and verified `docker compose -f compose.yaml config --quiet`. The fixture provisioner uses an independent bridge because the installed Docker engine did not publish from an internal network. During development, real PostgreSQL also exposed a missing runtime schema `USAGE` grant. Both were corrected before final verification.

## Remaining boundaries

The fixture uses a single bounded writer lane and explicit expiry cleanup. Acquisition authorization, fingerprinting, normalized retention, historical retention, stored research and output preparation use separate exact grants. Rejected coverage and denied retention store only anonymous reason codes and counts. Revocation and expiry deny current operations with the supplied trusted entitlement snapshot. Production dynamic policy provenance, regulated deletion/restore compliance, storage crash qualification across infrastructure loss and full artifact vulnerability scanning remain open.

GMIE preserved NIFTY-first scope. All eight production provider families remain disabled. Service 1, Service 2, Service 3, other services and shared resources were untouched. There were no provider or broker calls, Kafka topics, consumer effects, forecasts or directional scoring.

The owner-approved destination is the existing public `vishal-gite/global-market-intelligence-engine` repository. Publication verification compares the exact final local SHA with `refs/heads/main` after the fast-forward push. The exact result accompanies the final execution report. Independent review remains mandatory before a later phase.

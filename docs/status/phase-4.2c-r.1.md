# Phase 4.2C-R.1 domestic authority and negative coverage remediation

Independent review **GMIE-4.2C-IR-001** applies to the reviewed commit `110f74314bb0e6e54d95b54617b77406bd1117cd`. Local `main` began clean and matched public GitHub `main`. The independent review reported 89 focused offline passes and three reproduced failures. The published prior full suite reported 284 tests, including 41 PostgreSQL cases.

## Review reproductions and fixes

The three `reviewP10*` assertions ran against the unchanged reviewed production code. Only the test file had changed at that point. The same assertion command ran after remediation. The no-update fixture keeps the same observation and check times and now explicitly attests the monitored instrument, native category and clock semantics.

| Reproduction | Baseline behavior | Remediated behavior |
| --- | --- | --- |
| A. Native `INDIA-VIX-FIXTURE` declared as S1 NIFTY spot | Cell `QUALIFIED`; the assertion requiring withholding failed. | Spot cell withheld and market evidence absent. Separate tests prove a valid VIX binding qualifies only in its applicable role. |
| B. Native `OTHER-INDEX-FIXTURE` declared as S1 NIFTY spot | Cell `QUALIFIED`; the assertion requiring withholding failed. | Spot cell withheld and market evidence absent. |
| C. Known T+40 update, known at T+42, in a claimed empty T+12 to T+62 interval checked at T+65 | Fact and `NO_NEW_OBSERVATION` both `QUALIFIED`; coverage conflict assertion failed. Fact age was 30 seconds at T+70. | Fact and its 30-second age remain qualified. Coverage is `CONFLICT` with no qualified negative assertion. |

P1-01 used a recipe label and price basis to establish domestic market role and allowed S2 instrument text to inherit authority from a recipe. The correction adds an independently qualified synthetic publication registry and validates the entire dataset/instrument/underlying/role/calendar binding and applicable times. The exact proof and grants accompany a qualified cell and participate in the consistency recheck. S2 needs the exact qualified NIFTY authority reference in its attested definition.

P1-02 treated health and the observation as independent even when they described the same monitored population. The correction binds monitoring scope, clock semantics, successful check/retrieval, completeness and known proof. The engine evaluates in-scope evidence at the strict successful-check knowledge cut. Both the bounded output recipes and independent proof inventory may provide eligible witnesses. PostgreSQL visibility and the existing purge floor prevent backdating or requalifying absence over erased evidence. [Context contract](../architecture/lld/context-alignment.md).

## Executed remediation matrix

The offline cases are in [ContextAlignmentTest](../../src/test/java/com/zerored/gmie/ContextAlignmentTest.java). The durable cases are in [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java). Short case names below point to those suites.

| # | Executed regression | Evidence |
| --- | --- | --- |
| 1 | `reviewP101IndiaVix...` | Baseline assertion failed. Identical after assertion passed. Persisted case separately withholds VIX declared as spot. |
| 2 | `reviewP101ArbitraryCashIndex...` | Baseline assertion failed. Identical after assertion passed. |
| 3 | `domesticAuthorityBinds...` | Independently attested NIFTY spot qualifies. |
| 4 | `domesticAuthorityBinds...` | India VIX qualifies under its role and is rejected as spot. Spot is rejected as VIX. |
| 5 | `domesticAuthorityBinds...` | The separately attested NIFTY futures fixture qualifies with its native basis and currency. |
| 6 | `domesticAuthorityBinds...` | Unrelated futures contract has missing authority even with matched native futures basis. |
| 7 | `domesticAuthorityBinds...` | The same instrument name on an unapproved market dataset is withheld. |
| 8 | `domesticAuthorityBinds...` | A same-label binding from another venue/session cannot use the domestic authority. |
| 9 | `domesticAuthorityBinds...` and persisted VIX case | Contradictory roles do not override authenticated native evidence. |
| 10 | `s2RequiresExactKnownAuthority...` | An India VIX-to-spot recipe supplies no eligible S2 NIFTY authority. Valid S2 reference becomes eligible only once its own independent binding is known. |
| 11 | `domesticAuthorityBinds...` and `s2RequiresExactKnownAuthority...` | Missing or late authority is explicitly withheld. |
| 12 | `domesticAuthorityBinds...` | Independent external context still qualifies. |
| 13 | `domesticAuthorityBinds...`, prior role and journal cases | Original observation equality, age, fingerprint, lineage and role projection remain preserved. |
| 14 | `reviewP102KnownObservation...` | Baseline coverage assertion failed. Identical after assertion passed. |
| 15 | `coverageChecksDistinguish...` and `scopedCoverageIgnores...` | Complete healthy scoped proof remains qualified when there is no eligible interval observation. |
| 16 | `reviewP102KnownObservation...`, `attestedMonitoringWitness...` | Then-known same-scope interval evidence conflicts even when the witness is not an output cell. |
| 17 | `scopedCoverageIgnores...` | A different instrument does not refute the valid scope. An incorrectly attached proof is incompatible. |
| 18 | `scopedCoverageIgnores...` | An official close within the wider interval is distinct from quote coverage. |
| 19 | `undefinedOrIncompleteMonitoring...` | Missing scope and partial monitors cannot assert no update. |
| 20 | `scopedCoverageIgnores...` | A quote at the exclusive end of a monitored interval does not create a conflict. |
| 21 | `lateArrivalAndLaterCorrections...` and durable coverage case | A historical observation that was unavailable at the successful check cannot refute the earlier view. PostgreSQL checks actual committed visibility. |
| 22 | `lateArrivalAndLaterCorrections...`, `monitoringUsesTheEarlierKnownNativeHead...` | Later corrections and withdrawals preserve monitoring knowledge. A correction-only recipe still checks the earlier authoritative head. |
| 23 | `undefinedOrIncompleteMonitoring...` | Missing coverage remains distinct from confirmed no update. |
| 24 | `coverageChecksDistinguish...` | Calendar closure and provider disconnection remain independent. |
| 25 | Existing precision/no-value, coverage and review cases | Withheld evidence remains absent. No zero is synthesized. |
| 26 | `reviewP102KnownObservation...` and durable coverage case | Conflicting monitoring proof leaves the eligible observation independently usable. |
| 27 | `ContextAlignmentTest` | All 16 original tests plus the new tests execute. Valid domestic and monitoring fixtures carry explicit proof. |
| 28 | `SurpriseEngineTest` | All 32 published cases execute, including native-series and look-ahead controls. |
| 29 | `EventEngineTest` | All 24 published cases execute. |
| 30 | `roleAuthorizationAndDuplicateDelivery...` and full entitlement matrix | Exact role and current permissions continue to be enforced. |
| 31 | `reviewContextScopedCoverage...` and existing journal tests | Later committed receipts do not backdate visibility. |
| 32 | Both `reviewContext*` PostgreSQL cases | Equivalent manifests reconstructed after reopening the journal. |
| 33 | `reviewContextScopedCoverage...` and existing retention cases | Expiry and purge withhold negative coverage and replay cannot restore the expired subject. |
| 34 | Existing native v2 journal/outbox tests and the new authority case | Context reads add no output rows and v2 publication remains blocked. |
| 35 | Existing foundation/application/provider tests and scope audit | All eight real providers remain disabled. The NIFTY and India VIX scope is preserved with BANKNIFTY inactive. |

## Planned constituent work and limitations

[Mandatory requirements and ownership](../requirements/requirements.md#r11-mandatory-nifty-50-constituent-and-sector-intelligence) and the [gated roadmap](../roadmap/phases.md) add 4.2C.1 through 4.2C.4. They cover entity and membership authority, company/sector news evidence, sentiment interpretation and a constituent-engine consumer boundary. The 4.3A historical feature population must include qualified constituent and sector intelligence before empirical validation. Documentary endpoint availability conveys no entitlement. News acquisition, source-route verification, entity association, text sentiment and actual downstream publication are future work requiring independent acceptance and separate authorization.

All runtime changes are Service 4 only, synthetic and read-only with respect to the existing journal, using the existing PostgreSQL migrations and fixture boundaries. No company engine, upstream services or shared infrastructure were changed. No new forecast underlying, credentials, provider acquisition, external integration or impact estimates were introduced. Coverage reconciliation is bounded to explicitly configured evidence and independent proof inventory at the fixture check. It establishes neither provider-wide completeness nor production news coverage. The PostgreSQL tests reopen journal instances on retained fixture evidence and do not test a server crash.

## Verification, isolation and delivery

**Ready for independent re-review in the synthetic scope.** Phase 4.2C can be independently accepted after review of this remediation. No later implementation phase has started.

| Executed check | Result |
| --- | --- |
| `mvn -B -ntp -o '-Dtest=ContextAlignmentTest#reviewP10*' test` | Reviewed baseline produced 3 failures from 3 tests. Identical test selection and assertions after remediation passed all 3. |
| `mvn -B -ntp -o '-Dtest=ContextAlignmentTest,SurpriseEngineTest,EventEngineTest,GlobalMarketOfflineTest' test` | Final focused verification passed 99 tests, zero failures, errors or skips. |
| `MAVEN_ARGS=-Dtest=FixturePostgresTest#reviewContext*` with the existing isolated verifier | First launch stopped in test compilation before execution because a pre-existing candle fixture constant was accidentally changed during parameterization. Restored that constant. The rerun passed both review cases against PostgreSQL 16.16 on loopback port 65195. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Executed Maven `clean verify` with fixture integrations enabled. 296 passed in 1m25s, including 43 actual PostgreSQL cases. Zero failures, errors or skips. All 284 baseline cases ran, plus ten new offline and two new PostgreSQL tests. |
| Isolated infrastructure | Full run used PostgreSQL 16.16 on dynamic loopback port 62707, fsync and synchronous commit, fixture `gmie-41d-e91d1d42dd0f48ec93b32a2ffc7b77b9`, its own network and volume. Label-scoped checks for the failed compile fixture `3f01adaf27eb46e4b4b0f19ddcc3e627`, successful targeted fixture `58ce1823f1e04537a1d2b9d96b5392cb` and full fixture `e91d1d42dd0f48ec93b32a2ffc7b77b9` found zero remaining containers, networks and volumes. |
| Static and migration checks | `docker compose -f compose.yaml config --quiet` passed without deployment. Existing Flyway V1/V2 blobs, Compose, Maven dependencies and Spring configuration remain unchanged. |

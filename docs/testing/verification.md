# Verification and performance strategy

[Phase 4.4A-R.2](../status/phase-4.4a-r.2.md) records the three unchanged-baseline reproductions, the populated operational V1 upgrade, isolated Kafka and PostgreSQL verification, both authenticated audiences, scope-aware revalidation under continuous writes, and the exact packaged-image security inventory and scan.

Phase 4.0A runs Java 21 Maven verify with JUnit context and live embedded HTTP tests. Positive checks cover startup with no provider credentials, active NIFTY, profile and horizon binding, health/readiness, Prometheus and minimal Actuator exposure. Negative checks cover missing shared connection descriptors, unsupported underlying or providers and unsupported/duplicate horizons. Validate Docker build and both default and standalone Compose rendering. Test isolated infrastructure and keep actual service connectivity out of foundation claims. Render Mermaid via a real renderer where available. Verify document links, no unintended repo changes, no credentials and no adapters or trading endpoints. See [execution evidence](../status/phase-4.0a.md).

Future fixtures use explicit expected outcomes, separate provenance, correction scenarios and actual approved payloads with restricted fields removed. Cover unknown clocks, weekend and daylight-saving boundaries, revisions, stale data, duplicate/out-of-order events, contract identity and scope, calendar supersession, mixed evidence, no-impact categories and replay determinism. Integrate against version-pinned disposable Kafka/PostgreSQL to test auth, outage, rebalance, interrupted transactions, idempotency, outbox stability, lost acknowledgements, restore and downstream shadow compatibility. Exercise S3/S5 fallback and S7 replay exclusion using approved consumer contracts. Owner-approved manual authentication is required for live provider tests.

For future performance qualification, first obtain representative rates, payload mix, source delays, useful horizons, downstream timing budgets and resource constraints. Run baseline domestic workloads alongside bounded live-like numerical, release bursts, text parsing and competing replay. Measure per-stage latency distributions and tail, provider-to-eligible lag, queue depth, rejections, catch-up time, CPU, memory/GC, disk and network, plus impact on S1/S2. Distinguish provider delay from GMIE processing and consumer delivery. Include throttling, transient outages and historical recovery. Record workload seed, environment, image and dataset revisions. No business workload benchmark belongs to the skeleton phase.

## 4.0A-R executable evidence

Baseline `mvn clean verify` passed six tests. It exercised embedded HTTP for the local profile and context binding for shared descriptors, plus rejection of missing shared endpoints, unsupported scope, enabled providers and invalid horizons. Three standalone jar probes still exposed profile overlap, mode overrides and malformed descriptor tolerance. The final suite added targeted regression tests for these cases and passed nine. Expected negative-test startup logs report failures of the tested configurations. The Maven build and all test methods succeeded. No skipped test required a reason.

The final embedded server logged completion of graceful shutdown when the test closed the Spring context. The host process health check was run separately and released its loopback port after it was stopped. This covers application lifecycle and ordinary context shutdown. A sustained in-flight drain and an actual Docker stop/SIGTERM test remain unverified. Two Compose renders succeeded. Docker engine runtime checks failed before containers could be inspected or an image built. See the [verification record](../status/phase-4.0a-r.md) for exact dates, console excerpts and evidence file names.


## 4.0A-R.1 isolated runtime evidence

The [closure report](../status/phase-4.0a-r.1.md) records fresh Maven, Compose, container, persistence and security coverage separately. The fixtures use a generated GMIE-only PostgreSQL password and deterministic infrastructure test values. Runtime output and generated files remain ignored. The application has no infrastructure clients. A broker or database pass therefore establishes infrastructure behavior only.

## 4.0B documentation verification

The [phase report](../status/phase-4.0b.md) records the baseline and lightweight documentation checks. The [provider test blueprint](../data-providers/testing.md) reserves actual private fixtures, access checks and measured timing for approved later qualification.

## 4.0C design verification plan

No provider or business tests were implemented during 4.0C. Use the [provider fixture blueprint](../data-providers/testing.md), [temporal contract](../temporal-model/point-in-time.md) and [hypothetical scenarios](../architecture/lld/scenarios.md) as test traceability. Synthetic fixtures with deterministic clocks assess software behavior. A fixture cannot validate empirical market impact.

| Gate | Scenarios and faults | Independent oracle and acceptance |
| --- | --- | --- |
| Gate T1 source contract and policy | Official documentation example, independently obtained and permitted real authenticated snapshots, schema drift, unsupported instruments/units, expiry, disabled/auth/429/delay and malformed untrusted content. | Independent provider documentation and written grant + fixture manifest. No network or durable cache on denied policy. Schema/units and rights checked per action. |
| T2 temporal/identity invariants | DST, uncertain timestamps, clock skew, occurrence vs reception, same-cut commit, date-only, weekend and halt, delayed and retroactive corrections, duplicate/reprint vs substantive changes, merge/split conflicts. | Hand-authored expected per-cut outputs plus append-only replay from original eligible evidence. Inject future records, assert earlier outputs unchanged. Missing retains typed reason. |
| T3 financial behavior/precision | Verified vs missing consensus, unsigned direction, no detectable vs negligible equivalence, expiry/cohort/basis/quote age, market state fallback, quality and stale/no-update difference. | Calculation reference independent of implementation, explicit lineage and exact S1/S2 contract fixtures under authority. Numerical algorithms only under separately authorized phase. No fixed-direction rule. |
| T4 durability and recovery | Kill/restart at allow/commit, checkpoint, outbox ACK, counter/retry, parent reordering, broker/DB unavailability, quarantine and replay routing. | Isolated GMIE DB/Kafka ledger and consumer-durable logs. No skipped revision, prohibited cache, unsupported schema, read of upstream internal state or duplicate semantic effect. Recovery and permission controls measured independently. |
| T5 cross-service and degraded operation | Authorized S1/S2 snapshots and corrections, shared lineage, unauthorized private data, S3 point-in-time joins, S5 feature masks and domestic-only fallback, S7 retraction if separately opted in. | Golden cut manifests and consumer acceptance. Source failure cannot stop S1/S2. Replay credentials physically disallow live publication. |
| T6 research and incremental value | Clock proofs, chronological replay, placebo, exact rank of observation age, duplicate cluster, leakage checks, equivalence, support metrics and paired S3/S5/S8 evaluation by regime. | Locked preregistered evaluation and independent S8/owner review with observed performance. Fail publication of unverified models or evidence of unacceptable degradation. |
| T7 workload and live qualification | Local synthetic and permitted measured rates, source burst, resource saturation, per-source queues, rights revocation, schema drift and graceful degradation. | GMIE-owned isolated quotas, query plans, queue/cutoff misses and cutoff witness timings. No upstream benchmarks. Qualify source-to-feature value, not only internal speed. |

## Phase 4.1A executed evidence

See the [Phase 4.1A status](../status/phase-4.1a.md) for test totals, command results, all twelve synthetic scenarios and requirement-to-test traceability. Results verify Java and in-memory fixture behavior. Real source rights, persistence and predictive accuracy remain separate qualification work.

## Phase 4.1A-R.1 independent-review regressions

The same three `IndependentReviewRegressionTest` cases ran before and after the code edits. The [remediation record](../status/phase-4.1a-r.1.md) records both outcomes, the full Maven regression, the operation and clock matrices, and all original scenario results. Fixture evidence remains distinct from live or durable qualification.

## Phase 4.1D PostgreSQL evidence

Run `powershell -NoProfile -File scripts/verify-phase-4.1d.ps1 -Offline` to exercise Maven `clean verify` with PostgreSQL tests and a disposable, uniquely scoped PostgreSQL 16 fixture. Running Maven without the fixture switch exercises the non-database suite and intentionally skips the gated PostgreSQL group. See [the phase report](../status/phase-4.1d.md) for the result, failure injection, isolation and measurement.

## Phase 4.1D-R.1 independent review regressions

Use the fixture verifier from the GMIE repository root. The normal run exercises all prior tests plus the new storage regressions. For a separate populated upgrade run, set `MAVEN_ARGS=-Dtest=FixtureV1UpgradeIT` in the child shell before running the same verifier. It provisions V1, seeds it, and activates V2 in a separate disposable PostgreSQL instance. The four reproduction methods can be selected using `-Dtest=FixturePostgresTest#reviewP1*`. [Before-and-after ledger](../status/phase-4.1d-r.1.md)

## Phase 4.1B.0 offline qualification verification

Use the existing isolated fixture verifier from GMIE root to run the full suite. The new `IndianPublicationOfflineTest` exercises document-level field contracts with invented inputs. `FixturePostgresTest.syntheticIndianReleaseFactsRoundTripThroughTheReviewedJournal` independently exercises compatibility with the reviewed PostgreSQL journal and revision visibility. See [the acceptance ledger](../status/phase-4.1b.0.md) for executed counts, scope and unverified real-provider behavior.

## Phase 4.1C.0 global offline and PostgreSQL regression

Executed the [Phase 4.1D fixture verifier](../../scripts/verify-phase-4.1d.ps1) with `-Offline`. The verifier ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` on PostgreSQL 16.16. **195 passed, 0 failures, 0 errors, 0 skipped**, including all 177 baseline cases, 13 new global offline tests, one new PostgreSQL test and four new temporal matrix executions. There were 28 PostgreSQL integration tests in total. The added storage test covers invented completed candle deduplication, correction, restart and unchanged historical cutoff outcome. The [phase ledger](../status/phase-4.1c.0.md) traces the twenty requested scenarios and records infrastructure cleanup. Provider network and market usefulness were outside execution scope.

## Phase 4.1C.0-R.1 native identity and cross-session correction

The focused reproduction ran against the reviewed implementation with one expected failure. It found `MISSING_PREDECESSOR` for a post-close correction when only the original CURRENT projection existed. The same regression then passed using the native V2 evidence model. The full isolated PostgreSQL Maven verify ran **202 tests with zero failures, errors or skips**. All 195 previous tests ran, including the 28 existing PostgreSQL cases. Three new PostgreSQL tests verify cross-session candle lineage, separate authorization, restart, historical cuts, original V1-role-scoped row compatibility, out-of-order delivery and expiry replay protection. See the [before/after evidence and 20-scenario ledger](../status/phase-4.1c.0-r.1.md).

## Phase 4.2A synthetic event interpretation

Entered from independently accepted `a8b63471e4a3a9a3808d43d3ad198fa43a53e295` under **GMIE-4.1C.0-R.1-IR-001**. The complete isolated PostgreSQL Maven verification passed **216 tests, zero failures, errors or skips**, keeping all 202 existing tests and adding 12 offline event cases and two real PostgreSQL boundary cases. The [35-scenario ledger](../status/phase-4.2a.md) links the commands, fixture, evidence and remaining scope. No provider acquisition, empirical impact estimation, or downstream publication was verified.

## Phase 4.2A-R.1 canonical continuity and novelty

The exact three-case reproduction reported three failures at the reviewed baseline and three passes after remediation, under **GMIE-4.2A-IR-001**. Final complete isolated PostgreSQL verification passed **230 tests with zero failures, errors or skips**, including all 216 prior cases, 12 added offline cases and two added PostgreSQL cases. Total PostgreSQL integration cases: 35. The [26-scenario execution ledger](../status/phase-4.2a-r.1.md) records the commands, fixture and evidence for revision ancestry, cutoff-controlled identity matching, transition-based novelty and retention.

## Phase 4.2B point-in-time expectations and surprise

Entry acceptance **GMIE-4.2A-R.1-IR-001** identified `b83cb1f61bd181aa47b72f7e317feadc8e71c538`. Final isolated PostgreSQL verification passed **251 tests with zero failures, errors or skips**, including all 230 baseline cases, 19 added offline cases and two added PostgreSQL cases. Total PostgreSQL cases: 37. The [38-scenario ledger](../status/phase-4.2b.md) records release matching, temporal gates, revisions, committed visibility, retention cleanup and the unqualified expectation/empirical boundaries.

## Phase 4.2B-R.1 release-clock and native-series remediation

The three **GMIE-4.2B-IR-001** reproductions failed on `c022208070da95ced5457c33c06fa86dd60bad35` and passed unchanged after remediation. All 265 tests passed, including 39 actual PostgreSQL integrations, with zero failures, errors or skips. The [38-scenario remediation ledger](../status/phase-4.2b-r.1.md) records commands, fixture cleanup, edition-clock and native-series cases, and unchanged migration and governance boundaries.

## Phase 4.2C context and cross-session alignment

Entry reference **GMIE-4.2B-R.1-IR-001** applies to `93629e8bc3e3296a0758044f003aff0a00124eef`. The focused offline suite passed 89 tests. Full isolated PostgreSQL verification passed 284 tests, including 41 PostgreSQL cases, with zero failures, errors or skips. All 265 baseline tests ran. [Executed 50-scenario ledger and fixture cleanup](../status/phase-4.2c.md).

## Phase 4.2C-R.1 context authority and coverage integrity

All three **GMIE-4.2C-IR-001** assertions failed against unchanged reviewed production code and passed after the remediation. The final focused suite passed 99 cases. Full verification passed 296 cases, including 43 actual PostgreSQL integrations, with zero failures, errors or skips. All 284 baseline cases executed. The [35-scenario ledger](../status/phase-4.2c-r.1.md) records domestic authority, coverage and cutoff cases, failed test compilation and correction, isolated fixture cleanup and the future constituent roadmap.

## Phase 4.2C.1 constituent coverage and entity authority

The focused suite passed 117 tests. Full isolated PostgreSQL verification passed 316 tests, including 45 PostgreSQL cases, with zero failures, errors or skips. All 296 baseline cases ran. The [executed 38-scenario ledger](../status/phase-4.2c.1.md) records membership, aliases, sectors, directed relationship context, historical visibility, retention, publication fencing and fixture-specific cleanup.

## Phase 4.2C.1-R.1 constituent temporal ambiguity

All four **GMIE-4.2C.1-IR-001** assertions failed on the reviewed production baseline and passed unchanged after remediation. The focused offline suite passed 125 cases. Full isolated verification passed 327 cases, including 48 PostgreSQL tests, with zero failures, errors or skips. The [remediation ledger](../status/phase-4.2c.1-r.1.md) records the exact commands, timing controls, journal reopening and recovery, migration parity, and fixture cleanup.

## Combined Phase 4.2C.2 and 4.2C.3 news and sentiment

The offline focused suite passed 157 tests. Full isolated verification passed 362 cases with zero failures, errors or skips, including 51 PostgreSQL tests and all 327 baseline cases. Added 32 offline cases and three actual PostgreSQL cases. The [45-scenario ledger](../status/phase-4.2c.2-4.2c.3.md#executed-scenario-ledger) records source-scope qualification, raw-text interpretation, revision and monitoring reconstruction, text-rights and retention denial, replay-floor and outbox restrictions, and fixture cleanup.

## Phase 4.2C.4 constituent intelligence exchange

Full offline Maven verification passed 395 tests, including 56 actual PostgreSQL cases and all 377 baseline tests. The 18 added cases comprise 16 focused consumer cases and two PostgreSQL cases. There were zero failures, errors or skips on the final run. The first run identified a shared fixture purge-count interference. Per-test short-retention cleanup resolved it with original assertions preserved. The [30-scenario ledger](../status/phase-4.2c.4.md) records commands, authority and lifecycle checks, visibility and replay, migration parity and Docker isolation.

## Phase 4.2C.4-R.1 consumer assertion integrity

Both reviewer cases under **GMIE-4.2C.4-IR-001** and two adjacent surprise cases failed on the reviewed production code and passed after remediation. Full isolated verification passed 405 cases, including all 395 baseline cases and 58 PostgreSQL cases. The final focused run passed 126 cases including both independent-journal regressions and the internal-witness outbox control. No failures, errors or skips remained. [Execution and evidence ledger](../status/phase-4.2c.4-r.1.md).

## Phase 4.3A and 4.2D synthetic research

Historical reconstruction passed its focused gate before implementation of the study consumer. Final focused offline verification passed 230 cases. Full isolated verification passed 428 cases, including all 405 baseline cases and 60 PostgreSQL cases. Added 21 offline cases and two actual PostgreSQL cases. Zero failures, errors or skips remained. [4.3A executed scenarios](../status/phase-4.3a.md) · [4.2D executed scenarios](../status/phase-4.2d.md) · [Historical population blockers](../financial-research/historical-data-readiness.md).

## Phase 4.3A–4.2D-R.1 research leakage and outcome authority

All three **GMIE-4.3A-4.2D-IR-001** assertions failed on the reviewed production baseline `acdc39816e6fe28cd231a8ff9ba7bab058701b74` and passed unchanged after remediation. The focused isolated suite passed 143 cases. Full offline Maven verification passed 445 cases, including all 428 baseline cases and 64 actual PostgreSQL integrations, with zero failures, errors or skips. Added 13 offline cases and four PostgreSQL cases. The [remediation ledger](../status/phase-4.3a-4.2d-r.1.md) records stage freezes, native outcome authority, before-and-after commands, exact migration hashes and fixture cleanup.

## Phase 4.1B.1 + 4.1C.1 provider acquisition foundation

Entry **GMIE-4.3A-4.2D-R.1-IR-001** accepted `790d3149ed0472a3896f244e78c5e504481f07ae`. The focused isolated run passed 169 cases, including two real PostgreSQL fixture cases. Full offline Maven verification passed 470 cases, including all 445 baseline cases and 65 PostgreSQL cases, with zero failures, errors or skips. Added 24 offline cases and one PostgreSQL case. The [phase record](../status/phase-4.1b.1-4.1c.1.md) records route and rights limits, verified synthetic lifecycle behavior, migration comparison and exact fixture cleanup. No actual provider requests occurred.

## Phase 4.1B.1 + 4.1C.1-R.1 acquisition lifecycle and current constituent scope

Both **GMIE-4.1B.1-4.1C.1-IR-001** regressions failed on the unchanged reviewed production code at `ec81f372defb4f3e544cb0511d6ae0787d558dd3` and passed with unchanged assertions after remediation. The focused suite passed 150 cases, including three PostgreSQL cases. The complete offline Maven verification passed 485 cases, including all 470 baseline cases and 66 isolated PostgreSQL integrations, with zero failures, errors or skips. Added 14 offline cases and one PostgreSQL case. The [remediation ledger](../status/phase-4.1b.1-4.1c.1-r.1.md) records the before/after observations, cancellation ordering, acquisition-clock authority, historical replay, migration parity and exact-label cleanup.

## Phase 4.1E operational ingestion

The complete isolated command `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` passed 493 cases, including the 485 baseline tests and 73 PostgreSQL integration cases. It added one offline case and seven PostgreSQL cases. The focused run passed 43 cases, including seven PostgreSQL cases. Both final runs completed with zero failures, errors or skips. The [phase verification record](../status/phase-4.1e.md) maps the acquisition-to-intelligence scenarios to executable tests and records fixture cleanup, Compose validation, migration parity, and live-readiness gates.

## Phase 4.3C standalone upstream and consumer readiness

Phase 4.1E was independently accepted at `f18d5599ead9522a88fbdc63e71003252fbdaf4e` (GMIE-4.1E-IR-001). The phase preserved all 493 baseline cases and added five offline and two PostgreSQL cases. Final `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` passed 500 tests, including 75 PostgreSQL tests, with zero failures, errors or skips. The [phase ledger](../status/phase-4.3c.md) records the pinned upstream revisions, mock consumer checks, startup and outage behavior, unchanged migrations and exact-label cleanup.

## Phase 4.4A-R.1 production engineering verification

`OperationalQuotePostgresTest` uses the separate operational migrations, least-privilege roles and invented Full Quote V3 responses to exercise rights, credentials, quotas, fencing, committed availability, corrections, withdrawals, recipient separation and physical purge. The HTTPS test reaches the Spring application over loopback with an invented certificate. The fixture journal concurrency regression commits a real revision during a read snapshot and revalidates the retained historical cut. MBDC regression cases cover authenticated NIFTY and India VIX fixture messages, a mismatched native instrument, and replay exclusion.

The complete regression, before-and-after performance, two sustained synthetic workloads, image verification and security evidence are recorded in the [Phase 4.4A-R.1 ledger](../status/phase-4.4a-r.1.md).

## Phase 4.4A standalone operational verification

`VerificationRuntimeTest.standaloneRuntimeServesBothAudiencesAndReopensQualifiedHistoryWithANewOwner` exercises the Spring fixture lifecycle, scheduled acquisition, authenticated HTTP and actual PostgreSQL restart. `ContextAlignmentTest.mbdcWireCalendarTickAndCandleEditionsEnterExactDomesticCuts` checks the accepted-stream, replay and legacy distinction. The final `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` passed 501 cases, including 76 PostgreSQL cases, with zero failures, errors or skips. All 500 baseline cases ran. The [phase ledger](../status/phase-4.4a.md) records the command, fixture setup fixes, package check, isolated cleanup, measured performance and remaining implementation blockers.

The resumed implementation passed 505 cases, including 76 PostgreSQL cases, from the same full command with three isolated fixtures and the two-CPU test cap. All original cases continued to run. There were zero failures, errors and skips. The [resumption evidence](../status/phase-4.4a.md#resumption-verification) records the strict decoder, disabled quote rehearsal, operational macroeconomic assertions and the remaining security and deployment gates.

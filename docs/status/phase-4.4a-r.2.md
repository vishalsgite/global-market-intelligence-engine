# Phase 4.4A-R.2 operational intelligence remediation

**PRE-LIVE ENGINEERING PARTIALLY COMPLETE — SPECIFIC BLOCKERS REMAIN.**

Reviewed baseline `6089cb7fe700029070f1302d7cea1d548eabc1e6`, review `GMIE-4.4A-R.1-IR-001`. Local `main` and remote `main` matched that revision before changes. The working tree was clean and the reviewed artifacts recorded 514 passing tests, including 85 using PostgreSQL. The revision containing this report is the remediation candidate for independent review.

## Reviewer reproductions

All three tests below ran against unchanged reviewed production sources before the fix. The combined reproduction ran three tests with three expected assertion failures and zero errors or skips. The assertions were retained.

| Finding | Reviewed behavior | Remediated behavior and executable evidence |
| --- | --- | --- |
| P1-01 account route starvation | Actual independently configured scheduled workers on one account called transport five and zero times. The second worker stayed fenced. | `reviewedScheduledRoutesSharingAnAccountMustBothProgress` schedules both routes through one account owner under a one-per-second account limit. Each completes at least two transport calls and establishes durable progress. The competing worker makes zero calls until it can take over under a new fence. |
| P1-02 retained evidence released as current | Actual HTTPS returned `QUALIFIED` with a number for both stale source data and a cut after the configured session close. | `springHttpsContractUsesIndependentCredentialsAndThePersistedConflictBoundary` returns `STALE` and `SESSION_CLOSED` with no amount. Retained evidence can still support its earlier eligible cut. A fresh response and observed conflict behavior retain their existing semantics. |
| P1-03 evidence-dependent progress outlived evidence | PostgreSQL returned the old source watermark and count after expiry and after evidence purge with effective route rights. | `reviewedProgressCannotOutliveItsEvidenceOrPurge` withholds both and retains the separate replay boundary. `operationalV1UpgradeKeepsQualifiedEvidenceAndRetiresUnscopedProgress` migrates a populated V1 installation and confirms both retained evidence and retired unscoped progress. |

The account UUID is shared by all authorized routes in one acquisition owner. Routes take bounded turns under one lease. Separate route and dataset limits and account-wide cooldown still apply. PostgreSQL fences every admission. A previously dispatched HTTP request can complete after lease loss or cancellation and the admission fence prevents a stale owner from using it. The operational quote controller applies the shared role freshness and session rules to provider source time. Repeated delivery cannot refresh the source clock. The checkpoint has independent scope and expiry and cannot outlive its support. A watermark describes one route's admitted editions, with no claim of full coverage. [Operational architecture](../architecture/lld/operational-evidence.md).

## Evidence, upstream and consumer behavior

- Operational migrations V2 through V5 add an account scheduler reservation disposition, checkpoint retention, normalized evidence and provenance, committed witness, independent replay and erasure, MBDC offsets and recipient grants, and transactional read revalidation. The database verifies installation, environment and restricted roles. Actual source and witness commits are required for visibility. Stored fixtures use an isolated verification namespace. Published migrations remain intact.
- The existing event, context, surprise, constituent, news and historical engines read the operational normalized journal in the verification installation. The journal preserves original revision scope and source clocks, and rechecks current rights and retention. `retainedRevisionHistoryPreservesOriginalKnowledgeAndPhysicalRevocation` uses 33 retained editions with duplicate deliveries, an earlier immutable view, revocation, an actual purge and replay rejection.
- The MBDC published contract was read at revision `136c1f8137abed3a53a4a896a983cac57a8e9db9`. `authenticatedMbdcBrokerDeliveryCommitsEvidenceAndPositionTogether` uses an isolated authenticated broker and a canonical invented NIFTY tick. It verifies identical redelivery, atomic position advance, later commit visibility, reopening, and denial of an ineligible key. Existing decoder tests cover India VIX, finalized candles, correction lineage and replay/legacy boundary cases. Real upstream TLS and ACLs, independent native identity and calendar authority and the complete candle and correction path through the broker require further work. QFAE's released-summary port remains optional and private shadow streams remain outside the installed scope. [Pinned upstream contracts](../contracts/phase-4.3c-upstream.md).
- `bothOperationalAudiencesAssessEveryDistinctConstituentThroughDurableEvidence` checks independently authenticated HTTPS retrieval of 50 invented companies with distinct qualified stories, three qualified sectors, domestic and global context, and CPI surprise arithmetic of 0.3. The same-cut assessment ID is stable. The test verifies a concurrent source revocation withholds dependent values and a concurrent recipient revocation denies that response while independent constituent access remains. No actual downstream component is required. Both general endpoints require installed verification plans. The production profile withholds those plans. [API and schemas](../contracts/operational-intelligence.md).

## Route and dataset readiness

| Route or dataset | Verified engineering | Remaining dependency |
| --- | --- | --- |
| Upstox Global Full Quote V3 | Production-purpose transport and persistence candidate, injected responses, fenced account and route budgets, qualified current context and separately retained as-of evidence | Exact key, unit and timestamp qualification, written rights, owner activation, mounted approved token, actual response and quota behavior |
| Upstox candles and instrument news | Documented offline parsing and entitled earlier fixture lanes. News tags supply discovery and eligibility routing | Route-specific operational mapping, publisher and revision proof, independent membership and instrument authority, exact rights and bounded actual coverage |
| RBI MPC and MoSPI CPI | Independent invented normalized economic records, timeline and actual/expectation joins in the operational assessment. Existing qualified offline mappers | Real authorized structured numerical delivery and release-stage, clock and correction proof. Separate verified pre-release expectation archive |
| PIB and SEBI | Offline discovery and invented qualified policy and publication evidence | Authorized machine access, original assertion and effective date, correction, retention and field proof. Discovery alone cannot establish a release |
| FRED/ALFRED, NSE and NSDL | Existing disabled source decisions remain in force | FRED automated retention and ML-use permission, licensed NSE contract, authorized delayed NSDL publication route |
| MBDC and QFAE | MBDC broker path for invented canonical ticks. Independently referenced S1/S2-shaped journal context | Actual authorized MBDC installation and durable candle/calendar/correction integration. Released, approved QFAE summaries remain optional |
| Company, sector, policy and geopolitical evidence | Existing engines and both HTTPS schemas exercised over invented operational journal evidence | Production-qualified plan, taxonomy, licensed historical membership, publisher relationship evidence, text analysis validation and lawful retention |

[Provider routes, accounts and rights](../data-providers/adapter-readiness.md) · [Historical-data blockers](../financial-research/historical-data-readiness.md).

## Performance and recovery

Measurements use a Windows host with an Intel Core i7-1355U, 10 cores, 12 logical CPUs and 15.7 GiB RAM. Docker allocates roughly 7.6 GiB, and each PostgreSQL 16 fixture has a two-CPU cap with `fsync` and `synchronous_commit` enabled. HTTPS tests use both audiences. Ten targets at most are served in each bounded page of the 50-company study. The writer concurrently acquires and commits invented Upstox responses. Latency statistics include every response, including HTTP errors. DB queries below count normalized snapshot evidence and generation reads and exclude connection verification, transport and duplicate quota transactions.

The reviewed matched fixture's earlier p95 improved from 17,074 ms to 291 ms. The R.2 operational workload first showed a separate bottleneck. With four concurrent requests and an independent quote writer, database-wide snapshot comparison invalidated assessments on unrelated commits. A 24-request diagnostic yielded p95 2,768.5 ms, five unavailable responses and 35 retries. Scoped generations remove those false retries while revalidating consulted streams and all applicable expiry before release. An intermediate 24-request matched cohort yielded p95 965.5 ms, zero errors and zero retries. A read-only PostgreSQL plan in the disposable fixture used `normalized_subject` for the exact stream and subject and executed in 0.325 ms. The per-request workload includes many such lookups and business evaluation. Folding the scope-generation lookup into the normalized history read removes another round trip per scope. Exact histories are memoized only within the evaluation transaction.

| Final workload | Samples | p50 | p95 | p99 | req/s | HTTP errors | Snapshot attempts / retries | Evidence queries |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Ordinary warm, four workers with concurrent acquisition | 64 | 198.3 ms | 322.8 ms | 330.6 ms | 19.31 | 0 | 64 / 0 | 864 |
| Cohort pages, four workers with concurrent acquisition | 64 | 413.7 ms | 685.1 ms | 774.3 ms | 8.46 | 0 | 64 / 0 | 2,832 |

The ordinary workload used 9.86 CPU-seconds, 29 ms in GC and 57.2 MB sampled JVM heap. The cohort workload used 21.56 CPU-seconds, 87 ms in GC and 236.8 MB sampled heap. Full two-audience traversal completed 12 requests for 50 independently assessed companies and three sectors in 4,120.8 ms with zero HTTP errors. The separately profiled 33-edition revision history took 239.0 ms. The operational database restart, rebind and retained view verification took 871.1 ms. Source and recipient revocation during an active assessment were exercised separately from the steady-state timing.

The final comparable eight-request verification fixture retained the earlier latency improvement at 215.6 ms p95 and p99. Under the existing concurrent verification fixture, 64 current requests measured 252.5 ms p95 and 345.6 ms p99. The 64 historical requests measured 351.0 ms p95 and 412.1 ms p99. Both had zero HTTP errors. The separate Spring database outage and recovery window measured 4,802.3 ms. At the measured Spring DB checkpoint, cumulative statistics were 6,423 commits, 146 rollbacks, 431 physical blocks read and 1,787,913 shared buffer hits. Those are instance counters, including fixture setup and writes.

The ordinary warm benchmark is the request class used for the provisional 500 ms p95 and 1,000 ms p99 targets. Full-cohort fan-out, long histories, and recovery have separately reported results. These workloads use retained invented evidence. They do not establish production capacity, observation latency, an equivalence threshold or any forecasting accuracy. The open performance work is sustained testing with production-shaped authority and publication volumes, instrument and broker failover at load, and reducing remaining per-subject history and repeated full-cohort evaluation work. The full-cohort wall time measures one complete traversal of both audiences. The individual page distributions are from the sustained run. The isolated owner and restart cases establish fencing and reconstruction. They do not establish externally lossless delivery during a partition.

## Regression, packaging and security

The final run passed **521 tests**, including **all 514 reviewed cases** and **seven new PostgreSQL cases**. Actual PostgreSQL ran in 92 cases (76 fixture journal, 15 operational and one Spring lifecycle), including the isolated Kafka-to-PostgreSQL scenario. There were zero failures, errors or skips. The Maven command took 8 minutes and 45 seconds. The focused initial closure also passed 38 tests. The separate scoped-revalidation focus verified the same operational endpoints during concurrent source and recipient revocation.

```powershell
$env:MAVEN_ARGS = '-Dgmie.operational.workload.requests=64 -Dgmie.fixture.benchmark.requests=64'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2 -Broker
```

The wrapper invoked `mvn -B -ntp -Dgmie.fixture.it=true -Dgmie.broker.it=true -o clean verify`. The final exact fixture label was `gmie.fixture=478987995a4f441782bde99c66a3f8c5`. The dedicated PostgreSQL containers bound to loopback ports 55035, 55040, 55041 and 64547. The separately authenticated broker bound to 64549. An independent label-filtered check found zero containers, networks and volumes after cleanup. The `app` and `standalone` profiles both passed `docker compose --env-file .env.example --profile <profile> config --quiet` without deployment.

The first full run found two peer-journal connection errors when Docker changed a shared fixture port during the operational restart. Giving the operational database its own container preserved both unchanged peer tests. Another isolated run exposed a startup fault when an invented hex fixture password began with a digit and was parsed as a JAAS token. The wrapper now generates a word-compatible credential and requires broker readiness before Maven. The exact earlier fixture labels also have zero remaining resources. Previous schema and behavioral assertions remained in force.

Published source migrations match the reviewed bytes.

- Fixture V1 `3b961c048c69241da642675e58c58a82798f3f640057a9967258745c8f298fa1`
- Fixture V2 `f5298d3151c5bac69e84e397f1411dec324ac852e03491d3b08627e87364020f`
- Operational V1 `0d70f480fedf3f8096d08289e7a43b3c7c3130ede7223c9303184bfc8d30db5a`

The packaged application uses the pinned Temurin linux/amd64 base and nine SHA-verified Alpine updates. The image reported Alpine 3.24.4 and Eclipse Temurin 21.0.13.1+2. Its built OCI index is `sha256:44f085689ee0c61c23fa6715192207f3a19b93797832c62e168fc8a694774509`, the linux/amd64 manifest is `sha256:632c9f7b53dd2ba57f356a493499659d78433e91dd0dcc38f2a8345fa0d1f95d`, and the scanned archive SHA-256 is `193d26324ed138d9f92ea9dab104f6ca4e38ed16f8423b5f890c777a7b253b90`. The executable JAR SHA-256 is `60d5c7c608ac069f873176ea12479ec897934fafe5c5a8ed822204e715039af2`.

| Profile | Loopback liveness | Acquisition readiness | Cold liveness | SIGTERM shutdown | Exact fixture label value |
| --- | --- | --- | ---: | ---: | --- |
| Default | HTTP 200 | Safe defaults | 9,109 ms | 194 ms | `0de175c1f91344f285a182a4b08ae4fe` |
| Pre-live | HTTP 200 | HTTP 503, disabled | 9,258 ms | 156 ms | `e075adf163bf418081a74fdcc8555803` |
| Operational | HTTP 200 | HTTP 503, disabled | 9,115 ms | 173 ms | `ac2a6c0a84934fb68f6953156d66b75a` |

These are single cold-start samples through the packaged image's readiness probe interval. Each ran as UID/GID `10001:10001` with no network, a read-only filesystem, dropped capabilities and no-new-privileges. All exited 143 on SIGTERM. Exact-label checks returned zero containers, images, networks and volumes. [Package and dependency inventory](../operations/phase-4.4a-r.2-package-inventory.md).

The independent Trivy 0.77.0 scan at 12:48 IST checked the actual exported image, 73 installed Alpine packages and 63 indexed Java artifacts. It returned zero advisory matches across the enabled severities. The vulnerability database was v2, updated 2026-12-18 01:19:06 UTC. The Java index was v1, updated 2026-12-18 01:05:16 UTC. The archived executable contains 62 dependency JARs and the application itself. The result covers scanner-indexed packages and the recorded databases. Proprietary deployment and real-network security remain separate qualification scopes. [Trivy release](https://github.com/aquasecurity/trivy/releases/tag/v0.77.0) · [Image scanning](https://trivy.dev/docs/latest/target/container_image/).

No live provider, upstream service, shared broker, production publication or downstream application was used. The independently qualified universe remains NIFTY 50. India VIX remains context. BANKNIFTY remains inactive. The only edits are in GMIE. Mock Service 3 and constituent audiences do not make either actual consumer a required startup dependency.

## Readiness and handover

| Decision | Disposition |
| --- | --- |
| Engineering readiness | Partial. The three reviewer findings are closed in isolated execution. Finish production semantic plans, route-specific authority and complete monitoring coverage, actual GMIE-owned authenticated MBDC calendar and candle/correction integration, and sustained full operational capacity and recovery verification. |
| Individual provider route readiness | Upstox Global Full Quote V3 is the strongest narrow technical candidate. The other families retain the exact offline or blocked scopes above. |
| Real source rights and accounts | Pending. Approval must cover the exact source role, key or publication, credentials, processing, retention and disclosure. No empirical or ML grant was inferred. |
| Controlled live testing | Gated on independent review and separate authorization. Full intelligence remains unavailable in the production installation. |
| Empirical predictive effectiveness | Unassessed. Qualified real historical coverage, legitimate as-of inputs and the separate research phase are prerequisites. |

The [owner handover](../operations/phase-4.4b-handover.md) covers configuration, activation conditions and rollback. Phase 4.4B has not started.

## Changed files

- `CHANGELOG.md`
- `docs/architecture/lld/operational-evidence.md`
- `docs/contracts/operational-global-context.md`
- `docs/contracts/operational-intelligence.md`
- `docs/contracts/schemas/operational-global-context-v1.json`
- `docs/data-providers/adapter-readiness.md`
- `docs/operations/configuration.md`
- `docs/operations/phase-4.4a-r.2-package-inventory.md`
- `docs/operations/phase-4.4b-handover.md`
- `docs/operations/runbook.md`
- `docs/roadmap/phases.md`
- `docs/status/phase-4.4a-r.2.md`
- `docs/testing/verification.md`
- `pom.xml`
- `scripts/verify-phase-4.1d.ps1`
- `scripts/verify-phase-4.4a-package.ps1`
- `src/main/java/com/zerored/gmie/acquisition/OperationalQuoteWorker.java`
- `src/main/java/com/zerored/gmie/context/MarketContextEngine.java`
- `src/main/java/com/zerored/gmie/event/EventEvidence.java`
- `src/main/java/com/zerored/gmie/evidence/Eligibility.java`
- `src/main/java/com/zerored/gmie/evidence/MarketContext.java`
- `src/main/java/com/zerored/gmie/integration/IntelligenceWire.java`
- `src/main/java/com/zerored/gmie/integration/MbdcBrokerInput.java`
- `src/main/java/com/zerored/gmie/operational/OperationalContextController.java`
- `src/main/java/com/zerored/gmie/operational/OperationalIntelligenceController.java`
- `src/main/java/com/zerored/gmie/operational/OperationalIntelligencePlans.java`
- `src/main/java/com/zerored/gmie/operational/OperationalRuntimeConfiguration.java`
- `src/main/java/com/zerored/gmie/storage/EvidenceDocument.java`
- `src/main/java/com/zerored/gmie/storage/OperationalEvidenceJournal.java`
- `src/main/java/com/zerored/gmie/storage/OperationalRepository.java`
- `src/main/java/com/zerored/gmie/verification/VerificationEconomics.java`
- `src/main/java/com/zerored/gmie/verification/VerificationEvidence.java`
- `src/main/java/com/zerored/gmie/verification/VerificationNews.java`
- `src/main/java/com/zerored/gmie/verification/VerificationScenario.java`
- `src/main/resources/application-operational.yml`
- `src/main/resources/db/gmie-operational/V2__account_coordination_and_quote_scope.sql`
- `src/main/resources/db/gmie-operational/V3__normalized_evidence.sql`
- `src/main/resources/db/gmie-operational/V4__bound_intelligence_and_broker_positions.sql`
- `src/main/resources/db/gmie-operational/V5__operational_snapshot_revalidation.sql`
- `src/test/java/com/zerored/gmie/acquisition/OperationalQuotePostgresTest.java`
- `src/test/java/com/zerored/gmie/integration/MbdcBrokerFixture.java`
- `src/test/java/com/zerored/gmie/verification/OperationalCohortFixture.java`
- `src/test/java/com/zerored/gmie/verification/OperationalHistoryFixture.java`

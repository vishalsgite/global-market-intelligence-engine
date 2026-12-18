# Phase 4.4A-R.3 final production intelligence and integration closure

**PRE-LIVE ENGINEERING PARTIALLY COMPLETE — EXACT LOCAL BLOCKERS REMAIN.**

The reviewed revision was `1ffeac81bded9270e5c95ef522f06e7eeeab73b7` under `GMIE-4.4A-R.2-IR-001`. Local `main`, its remote tracking reference and the approved public `main` were identical and the checkout was clean. The previous report on disk recorded 521 tests and 92 PostgreSQL cases. The initial label inventory found zero GMIE fixture containers, images, networks and volumes. The commit containing this ledger is the candidate for independent re-review.

## Reviewer regression and authority boundaries

On unchanged production sources, the isolated broker admitted the NIFTY record and an exact redelivery, then stopped at durable position 2 on a valid record from a different instrument with its own key and token. It reported `UNQUALIFIED` and did not admit the next NIFTY observation. The reproduction ran one test with one expected assertion failure and zero errors or skips. The retained assertion requires position 4 and later eligible evidence.

The revised transport checks an independent effective instrument classification, the broker's exact cluster and topic IDs and the canonical record key. A recipient's connection cannot advance the database over an unproven offset. For the witnessed normal tick case, an explicitly approved exclusion advances the expected offset atomically. Only the disposition, position and expiry are stored for the excluded record. The regression verifies that the next NIFTY record reaches the journal, the earlier record remains visible, and the malformed fallback-key record remains blocking after reopening the TLS reader. TLS hostname verification, broker allowlists, per-assignment metadata rights, broker retention loss and offset mismatch have separate controls. Excluding a structure with unresolved candle correction lineage remains withheld.

Existing quote account scheduling, stale and closed-session current-role withholding, expired checkpoint retention and full prior authorization fences remain covered by the baseline suite. The test migrates retained V1 evidence through a populated V5 installation before installing V6 through V8. All published migrations are unchanged.

## Approved plans and operational quote dependency

An operator installs explicit versioned plan UUID, audience and edition references. A separate PostgreSQL authority defines exact source dataset, instrument, definition, basis, unit, calendar, clock authority, current-market role and permitted horizons. Sealing closes source scope before a separate rights role issues any recipient grant. Expiry and revocation apply independently to the plan, recipient and source. Missing and contradictory binding data give no market value. A second PostgreSQL read rechecks the authorized result at the fixed cut before release.

The v2 HTTPS endpoints both use the original route-specific quote journal. The fixture injects different documented V3 responses through the actual worker and verifies the changed price at a later cut, unchanged earlier view, redelivery, reading after reopening, stale and closed-session withholding and independent source and recipient revocation. It also applies independently authorized correction and withdrawal editions using the existing quote admission contract. Upstox's wire response is not treated as a source of correction proof. The constituent-engine audience is deliberately granted metadata only in the test. The shared current-context rules enforce the role and source age. [v2 contract](../contracts/operational-intelligence.md).

The production plan installs only the bounded global quote context supported by the worker’s operational journal. Full macroeconomic, surprise, policy and transmission hypotheses, and company and sector assessments continue to use the fenced v1 synthetic engines. Production authority readers, statement provenance, effective membership and relationship sources, and end-to-end projection for those families remain local engineering gaps.

## MBDC and other sources

MBDC's current published revision was `136c1f8137abed3a53a4a896a983cac57a8e9db9`. The consumer uses the verified-calendar read contract, scoped TLS/SASL Kafka transport and independently approved native identity. The input code checks NIFTY spot, NIFTY futures and India VIX role/basis rules, and retains separate exchange, source, received, qualified and committed clocks. The checked native candle schema preserves exact interval and close evidence for 1, 5 and 15-minute finalized messages. The broker regression exercises a canonical mixed tick partition. The isolated production-contract case admits verified calendar evidence and a finalized five-minute candle and checks historical availability and revocation. Resolving actual candle predecessors from durable state on restart, recording a distinct broker disposition for missing predecessors, general S1 acquisition lifecycle configuration and projecting S1 evidence through authorized v2 plans remain local engineering tasks. Actual MBDC host, certificates, ACL and source bindings require separate qualification. QFAE remains optional. [Published upstream contracts](../contracts/phase-4.3c-upstream.md) · [Kafka configuration](https://kafka.apache.org/43/configuration/consumer-configs/).

| Route | Disposition | Remaining dependency |
| --- | --- | --- |
| Upstox Global Full Quote V3, scoped current context | Engineering complete — awaits external authorization/live qualification for this bounded route | Approve exact keys and price semantics, acquisition/retention/disclosure rights, credential, budget and actual response. [Upstox contract](https://upstox.com/developer/api-documentation/get-full-market-quote-v3/). |
| Upstox history candles | Engineering incomplete | Wire documented historical subsets to operational session, revision and research authority. Per-symbol coverage and access remain separate. |
| Upstox recent news | Engineering incomplete | Operational effective-membership discovery and independently evidenced article/relationship interpretation are pending. Publisher reuse terms and actual coverage are separate. |
| RBI | Engineering incomplete | Existing offline RSS discovery and MPC mappers require operational bindings. The feed supplies no verified numerical-delivery contract. |
| MoSPI | Engineering incomplete for structured interface, current numerical route unsupported | Existing CPI mapping requires an operational attested release or expectations source. No new numerical endpoint was inferred. |
| PIB | Engineering incomplete | Offline document discovery requires operational scopes and source-qualified subsequent assertions. Feed access and reuse are separate. |
| SEBI | Engineering incomplete | Offline document discovery requires operational scopes and qualified notice editions. Reproduction and retention rights remain separate. |
| FRED/ALFRED | Unsupported or prohibited route | Existing series-use restrictions remain. |
| NSE public automation | Unsupported or prohibited route | Licensed delivery requires its own exact approved contract and rights. |
| NSDL | Unsupported operational route | No approved machine interface for the delayed institutional reports. |
| MBDC | Engineering incomplete | Broker and calendar contract components are independently guarded. Complete the operational scheduling, durable predecessor resolution and full plan projection before claiming the route complete. |
| QFAE | Optional dependency | Only a separately released, approved summary is eligible. |

NIFTY remains the only forecast underlying. India VIX is contextual and BANKNIFTY is inactive. The v1 synthetic cohort retains independent effective constituent and relationship gating. The v2 quote contract does not infer constituent coverage from a market index or news tag. The downstream applications are not startup prerequisites. [Full provider matrix](../data-providers/adapter-readiness.md).

## Execution and measurements

The final offline build passed **523 tests**, including all **521 reviewed cases** and **two new cases using PostgreSQL**. The 94 PostgreSQL cases comprise 76 fixture journal cases, 15 operational cases, two new production-contract cases with invented evidence, and one Spring lifecycle case. Failures, errors and skips were all zero. Maven elapsed time was 10 minutes 26 seconds.

```powershell
$env:MAVEN_ARGS = '-Dgmie.operational.workload.requests=64 -Dgmie.fixture.benchmark.requests=64'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2 -Broker
```

The wrapper ran `mvn -B -ntp -Dgmie.fixture.it=true -Dgmie.broker.it=true -o clean verify`. The focused run executed four cases with zero failures, errors or skips. It covered the two new PostgreSQL cases, the populated-schema upgrade and the extended broker regression.

| Evidence | Executed case |
| --- | --- |
| Reviewed baseline halted at offset 2. After remediation the cursor reached 4 and both eligible editions survived a reader restart. The fallback-key record stayed blocked. | `OperationalQuotePostgresTest#authenticatedMbdcBrokerDeliveryCommitsEvidenceAndPositionTogether` |
| Upgrade preserved retained evidence and retired unqualified progress. | `OperationalQuotePostgresTest#operationalV1UpgradeKeepsQualifiedEvidenceAndRetiresUnscopedProgress` |
| Documented injected quotes changed the authorized Service 3 value from 101 to 107. The constituent audience received metadata only under its separate grant. Exact redelivery, earlier cuts, stale or closed sessions, correction and withdrawal were exercised. | `ApprovedIntelligencePostgresTest#approvedOperationalPlanUsesTheWorkersOriginalJournalAndIndependentRights` |
| Verified-calendar HTTPS and an authenticated five-minute finalized candle reached the live-shaped journal. Delayed visibility was excluded from an earlier cut, and revocation blocked subsequent use. | `MbdcProductionContractPostgresTest#authenticatedCalendarAndFinalizedCandleReachTheLiveJournalOnlyWithIndependentScope` |
| Existing concurrent route progress, lease takeover, progress retention, temporal eligibility, replay, correction and publication fences passed. | Complete Maven regression |

During the focused iterations, explicit PostgreSQL column permissions were added for recipient grants. The assertions were aligned to the stored numeric scale and the correction's actual receipt order. The calendar read witness was placed at qualification, in causal order with receipt. The final build includes the atomic database recheck of calendar permission at admission.

The final exact fixture label was `gmie.fixture=0cdcc774aa774639bf7cb9c992350cbe`. The five PostgreSQL 16.16 containers used loopback ports 64133, 64143, 64144, 64145 and 64151. The isolated Kafka fixture used loopback ports 64156 and 64157 with the transport regression on TLS. Exact-label checks found zero containers, images, networks and volumes for the reviewed reproduction, failed focused iteration, passing focus and final run. The matching temporary broker TLS directories were absent. Compose passed `docker compose --env-file .env.example --profile app config --quiet` and the equivalent `standalone` profile without deployment.

Published migration SHA-256 values matched the checked-out baseline.

| Migration | SHA-256 |
| --- | --- |
| Fixture V1 | `3b961c048c69241da642675e58c58a82798f3f640057a9967258745c8f298fa1` |
| Fixture V2 | `f5298d3151c5bac69e84e397f1411dec324ac852e03491d3b08627e87364020f` |
| Operational V1 | `0d70f480fedf3f8096d08289e7a43b3c7c3130ede7223c9303184bfc8d30db5a` |
| Operational V2 | `296810750401278bc99a6128f7520607530660ac3a2ef54ce2ca36e3cc4e9580` |
| Operational V3 | `5d773de00c47efd8ec14db77956adfa83969ddd1b1916bdfebf03e5478dcc7c9` |
| Operational V4 | `c7e96b8b925b133a0f62a9364967af1d7db06fe42bbc4111d4488c53abe9c318` |
| Operational V5 | `3d37cd0aa0a2b2451848226ff0d151081ba1d157b082d2190f18040c79d8f939` |

Measurements use the same Windows host class as R.2, with an Intel Core i7-1355U, 12 logical CPUs, 15.7 GiB RAM and a two-CPU cap per PostgreSQL fixture. Each distribution includes every response in the sample.

| Workload | Requests | p50 | p95 | p99 | Requests/s | HTTP errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Approved v2 quote with six new commits to the assessed route | 64 | 134.4 ms | 208.2 ms | 282.8 ms | 8.82 | 0 |
| Existing v1 ordinary, four workers | 64 | 318.9 ms | 502.0 ms | 551.0 ms | 12.37 | 0 |
| Existing v1 cohort pages, four workers | 64 | 640.6 ms | 1,003.7 ms | 1,061.4 ms | 6.04 | 0 |
| Existing eight-request comparison fixture | 8 | 180.4 ms | 203.7 ms | 203.7 ms | 10.56 | 0 |
| Spring verification, sustained current | 64 | 204.3 ms | 284.4 ms | 579.0 ms | 9.12 | 0 |
| Spring verification, sustained historical | 64 | 290.7 ms | 680.8 ms | 718.1 ms | 11.76 | 0 |

The approved quote sample met both provisional warm targets. The v1 ordinary run exceeded the 500 ms p95 target by 2 ms and met the 1,000 ms p99 target. R.2 reported 322.8 ms ordinary p95 and 685.1 ms cohort-page p95. The comparable eight-request fixture retained the earlier optimization at 203.7 ms p95. The whole v1 cohort traversal assessed 50 distinct invented companies in 12 requests across both audiences in 5,333.4 ms. Its R.2 comparison was 4,120.8 ms.

The v1 ordinary and cohort samples recorded zero snapshot retries, 64 assessment transactions each and 864 and 2,832 evidence queries respectively. They used 9.53 and 23.64 process CPU seconds, 36 and 105 ms of GC, and 104.6 and 52.8 MB sampled heap. Reconstructing a 33-edition history took 175.2 ms. The operational PostgreSQL restart took 859.9 ms. The Spring fixture database outage and recovery took 1,981.2 ms. Baseline integration cases also verify acquisition-owner takeover. A simultaneous real-shape 50-company news or membership workload and broker recovery under that load still require implementation and measurement.

The v2 latency sample uses both audiences and new observations in the same assessed operational quote route. The separate v1 workload exercises the prior 50-company synthetic evidence and gives a compatibility comparison. The full 50-company traversal results are individual cycles. A sustained 50-company production-plan benchmark with normalized news and membership updates, correction bursts and recovery joins remains unverified. No measured response establishes external data latency or empirical predictive effectiveness.

## Packaging and security

The packaged default, pre-live and operational profiles started from the pinned Temurin build with nine SHA-verified Alpine updates. Each ran as UID/GID `10001:10001` with networking disabled, a read-only filesystem, no added capabilities and no-new-privileges. All reached HTTP 200 liveness and exited 143 on SIGTERM.

| Packaged profile | Acquisition readiness | Cold liveness | Shutdown | Exact fixture label value |
| --- | --- | ---: | ---: | --- |
| Default | Safe defaults | 12,096 ms | 193 ms | `22e632496e82460d8ada196174d33d86` |
| Pre-live | HTTP 503, disabled | 12,601 ms | 213 ms | `d3acdda7e52b41a1b387792b01ceb2bd` |
| Operational | HTTP 503, disabled | 11,341 ms | 205 ms | `2392ba8e7cb847848aa764134a4859f7` |

The verifier used `scripts/prepare-runtime-apk.ps1 -Offline` and `scripts/verify-phase-4.4a-package.ps1 -FixtureLabel <label>`, adding `-PreLive` and `-Operational -Inventory -ExportArchive` for their respective runs. Independent exact-label checks confirmed zero containers, images, networks and volumes after each run.

| Scanned artifact | SHA-256 |
| --- | --- |
| Built OCI index | `ce5399a784c43477ff16c9d9425575d7ea450cc33586fd129d1fe6786087e3ce` |
| Built linux/amd64 manifest | `30cf12d0324191005cf6976bb164ed722e71a3bc252f6c99fe0de56b5ead870a` |
| Exported image archive | `d2a2167416110d7dfb73d988b2fc8331fdc96314f66efb69ebcc9c70b78f1e75` |
| Executable JAR | `a462b49529cf9bf6e996b56862696eeb447e5208c44f88772ef9ff53d7f027b1` |

Trivy 0.77.0 scanned the actual exported image on 2026-12-18 at 14:15 IST and indexed 73 Alpine packages and 63 Java artifacts. It found zero advisory matches across the enabled severities. The vulnerability database v2 was updated 2026-12-18 01:19:06 UTC and the Java index v1 was updated at 01:05:16 UTC. The scanned package names and versions and all 62 embedded dependency JAR names match the published dependency inventory. The result covers those packages and database versions. [Package and Maven dependency inventory](../operations/phase-4.4a-r.2-package-inventory.md) · [Trivy 0.77.0](https://github.com/aquasecurity/trivy/releases/tag/v0.77.0).

```powershell
trivy image --input <local-image.tar> --cache-dir <local-db-cache> --scanners vuln --skip-db-update --skip-java-db-update --offline-scan --list-all-pkgs --ignore-unfixed=false --severity UNKNOWN,LOW,MEDIUM,HIGH,CRITICAL --format json --output <local-report.json> --timeout 3m
```

## Exit status

| Decision | Status |
| --- | --- |
| Engineering | Partial. The approved quote plan and shared-partition remediation are ready for independent review. General MBDC scheduling, durable candle correction recovery and full intelligence plan composition remain open. |
| Provider routes | The scoped Global Full Quote V3 path can undergo technical review. The route table gives the remaining local engineering for other adapters. |
| Real access and permitted use | Pending exact source scope, account, rights, underlying instrument authority, and live verification. |
| Controlled live testing | Gated on engineering closure, independent acceptance and separate owner authorization. All real providers and production publication remained disabled. |
| Empirical predictive effectiveness | Unverified. Requires an authorized point-in-time population and separate research qualification. |

## Changed files

- `CHANGELOG.md`
- `docs/architecture/lld/operational-evidence.md`
- `docs/contracts/operational-intelligence.md`
- `docs/contracts/schemas/gmie-intelligence-v2.json`
- `docs/data-providers/adapter-readiness.md`
- `docs/operations/configuration.md`
- `docs/operations/phase-4.4b-handover.md`
- `docs/operations/runbook.md`
- `docs/roadmap/phases.md`
- `docs/status/phase-4.4a-r.3.md`
- `scripts/verify-phase-4.1d.ps1`
- `src/main/java/com/zerored/gmie/acquisition/MbdcCalendarInput.java`
- `src/main/java/com/zerored/gmie/acquisition/OperationalQuoteWorker.java`
- `src/main/java/com/zerored/gmie/config/FoundationSettings.java`
- `src/main/java/com/zerored/gmie/context/DomesticAuthority.java`
- `src/main/java/com/zerored/gmie/event/EventEvidence.java`
- `src/main/java/com/zerored/gmie/integration/IntelligenceWire.java`
- `src/main/java/com/zerored/gmie/integration/MbdcBrokerInput.java`
- `src/main/java/com/zerored/gmie/integration/MbdcInput.java`
- `src/main/java/com/zerored/gmie/operational/ApprovedIntelligencePlans.java`
- `src/main/java/com/zerored/gmie/operational/OperationalIntelligenceController.java`
- `src/main/java/com/zerored/gmie/operational/OperationalRuntimeConfiguration.java`
- `src/main/java/com/zerored/gmie/source/SourceCatalog.java`
- `src/main/java/com/zerored/gmie/source/global/GlobalMarketClocks.java`
- `src/main/java/com/zerored/gmie/source/global/GlobalMarketOfflineMapper.java`
- `src/main/java/com/zerored/gmie/storage/OperationalEvidenceJournal.java`
- `src/main/java/com/zerored/gmie/storage/OperationalRepository.java`
- `src/main/resources/application-operational.yml`
- `src/main/resources/db/gmie-operational/V6__mbdc_cursor_authority.sql`
- `src/main/resources/db/gmie-operational/V7__approved_intelligence_plans.sql`
- `src/main/resources/db/gmie-operational/V8__mbdc_calendar_authority.sql`
- `src/test/java/com/zerored/gmie/acquisition/ApprovedIntelligencePostgresTest.java`
- `src/test/java/com/zerored/gmie/acquisition/MbdcProductionContractPostgresTest.java`
- `src/test/java/com/zerored/gmie/acquisition/OperationalQuotePostgresTest.java`
- `src/test/java/com/zerored/gmie/integration/MbdcBrokerFixture.java`

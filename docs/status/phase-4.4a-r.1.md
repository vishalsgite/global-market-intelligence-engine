# Phase 4.4A-R.1 production engineering and performance

**PRE-LIVE ENGINEERING PARTIALLY COMPLETE — SPECIFIC BLOCKERS REMAIN.**

The reviewed base is `04c3c91328c2193609cdacfa94751261ab18cd6a`. The baseline working tree was clean, local `main` matched the approved remote, and the recorded 505 tests included 76 PostgreSQL cases. The initial inventory found no residual GMIE fixture resources. The published change is confined to Service 4.

The operational repository, lease and quote route are implemented for one exact Upstox V3 global-quote scope per worker. The safe default, disabled operational profile and invented-data verification remain separate. A future quote smoke test requires independent review and distinct owner authorization. Production-grade MBDC transport and broader operational intelligence integration remain open.

## Engineering and access

| Area | Verified engineering evidence and remaining dependency |
| --- | --- |
| Evidence | A separate production-purpose Flyway schema enforces database roles, immutable identity, admission checkpoints, committed visibility, retention, revision authority and audited replay protection. The actual database tests used invented records in an installation marked VERIFICATION. |
| Activation | Disabled by default. An exact route, owner approval, use rights, effective session and credential edition, quota and current lease gate ingress independently. The sole real transport candidate is Upstox Full Quote V3. Functional testing used injected HTTP responses. Approved account access, rights, limits, costs and provider clock/response verification are external. |
| Coordination | Separate PostgreSQL sessions exercised account leases, supersession, account budgets across datasets and persisted cooldown. Durable quota reservations and admission fencing survive owner turnover. Retained in-flight requests can finish externally across a partition. Database restart and cancellation were exercised in the broader isolated Spring fixture. |
| S1 and S2 | The authenticated detached MBDC port routes qualified NIFTY and India VIX fixtures through the pinned decoder, preserves provenance and rejects replay and wrong instrument binding. Live S1 transport and durable operational admission are open. Released S2 summaries remain optional. The private QFAE shadow remains unavailable. |
| S3 and constituent consumers | Both independent audience credentials accessed the operational global-context HTTPS projection over loopback with an invented certificate. Scope, conflict, field denial and stable assessment identity were exercised. The existing full business contracts remain executable on the synthetic Spring path. Full macro, news, company and sector assessments still require operational repository integration. |
| Business scope | The isolated Spring run retained MPC actual-only context, CPI surprise with a prior expectation, fiscal and regulatory discovery scope, global and international context, company and sector disclosures, corrections, withdrawals and historical reconstruction. The separate news and constituent regressions exercise foreign supplier context, effective membership and duplicate or syndicated reports. These cases use invented authority and events. |
| Research | Lawful point-in-time archive coverage, approved weights and source rights are still needed for real historical population. Empirical Phase 4.3B has its own prerequisites. Sentiment and arithmetic surprise carry no claimed price-impact calibration. |

[Operational evidence architecture](../architecture/lld/operational-evidence.md) · [Configuration](../operations/configuration.md#operational-quote-profile) · [HTTPS contract](../contracts/operational-global-context.md)

## Performance investigation

The unchanged baseline ran `VerificationRuntimeTest` on dedicated PostgreSQL resources at two CPUs each, with JFR recording at the profile setting. It reproduced the high latency. Of 630 execution samples, 212 HTTP-worker samples involved fixture database transactions, 153 involved constituent planning and 127 involved PostgreSQL connection setup. Of the timed socket-read events, 346 occurred within journal access, 214 beneath constituent planning and 36 during JDBC authentication. These counts overlap. SCRAM connection setup and repeated authority reads dominated the observed path.

The request now uses one bounded repeatable-read PostgreSQL snapshot, stages authorized rows by exact dataset and category, and memoizes immutable decoding only for the current request. Per-use rights, exact revision and fingerprint checks, cutoff and expiry still run. A fresh PostgreSQL snapshot and clock check guard against releasing a view across commits or expiry. High-volume scopes fall back to bounded existing subject reads. A concurrent correction test verifies the snapshot is recomputed and the earlier cut remains reproducible. A read-only `EXPLAIN (ANALYZE, BUFFERS)` in the disposable suite used the existing `evidence_scope_cut` index for a 14-edition batch. The query touched six shared buffers and executed in 0.092 ms. [PostgreSQL transaction isolation](https://www.postgresql.org/docs/16/transaction-iso.html).

| Workload | Requests | p50 | p95 | p99 | req/s | errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Unchanged baseline, matched warm fixture | 8 | 14,144 ms | 17,074 ms | 17,074 ms | 0.14 | 0 |
| Snapshot, same matched workload under JFR | 8 | 261.3 ms | 290.9 ms | 290.9 ms | 7.46 | 0 |
| Focused current feature workload, 2 workers | 64 | 333.7 ms | 444.0 ms | 907.3 ms | 5.61 | 0 |
| Focused historical cutoff workload, 4 workers | 64 | 381.9 ms | 469.7 ms | 522.7 ms | 10.11 | 0 |

The matched JFR workloads used about 30.78 and 4.19 process CPU-seconds. Cumulative PostgreSQL database statistics at the corresponding test checkpoints were 25,284 and 5,666 commits, and 6,585,268 and 1,465,289 shared buffer hits. Those statistics include startup and acquisition transactions. The focused current and historical workloads used 21.31 and 15.23 CPU-seconds, sampled 199 MB and 117 MB of heap, and recorded 31 and 29 JVM collections. Their profiles ran while the fixture worker remained active. No per-query production cost or capacity is inferred from these results.

The 50-member fixture monitors the full declared synthetic cohort in bounded batches. The HTTP feature benchmark uses the fixture's declared company and sector evidence. Full 50-company output with independent company stories, long retained production histories, a sustained correction storm and operational database failover under load still need representative measurements.

## Complete verification

The final isolated run passed **514 tests**, including all 505 baseline cases and nine new PostgreSQL cases. In total, 85 cases used actual PostgreSQL (76 fixture-journal tests, eight operational repository tests, and one Spring lifecycle test). Failures, errors and required skips were all zero. The command ran through the GMIE fixture wrapper in 7 minutes and 16 seconds.

```powershell
$env:MAVEN_ARGS = '-Dgmie.fixture.benchmark.requests=64'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2
```

The wrapper invoked `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. Docker allocated dedicated loopback PostgreSQL bindings on ports 62211, 62214 and 62215 for this run. Container, network and volume counts were zero after cleanup for `gmie.fixture=a77dd2c168064acba449e096cd39db8a`. Both Compose profiles validated with `docker compose --env-file .env.example --profile <app or standalone> config --quiet`.

| Final workload | Requests | p50 | p95 | p99 | req/s | errors |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Matched warm fixture | 8 | 169.0 ms | 216.1 ms | 216.1 ms | 10.90 | 0 |
| Current, 2 workers | 64 | 136.7 ms | 227.9 ms | 262.6 ms | 13.24 | 0 |
| Historical, 4 workers | 64 | 177.4 ms | 245.9 ms | 256.5 ms | 21.43 | 0 |

Both sustained fixture workloads met the provisional warm engineering targets. They recorded 10.52 and 8.59 process CPU-seconds, sampled 448 MB and 407 MB of heap, and observed 33 and 24 GC collections. The final PostgreSQL checkpoint reported 6,490 commits, 142 rollbacks, 431 block reads, 1,773,931 buffer hits and zero temporary bytes. The fixture PostgreSQL outage and recovery interval was 1.291 seconds. Feature assessment p95 was 213.910 ms, quote journal p95 was 138.412 ms, and feature serialization p95 was 0.516 ms. These stage metrics come from the isolated application and include earlier calls in the same run.

| Scenario | Executed evidence |
| --- | --- |
| Independent approval, authorized source, mounted secret validation, scoped runtime access | `OperationalQuotePostgresTest.independentRouteGatesAndSecureCredentialEditionsFailClosed` and `unauthorizedProviderEditionIsPausedUntilRotationAndRevocationRemainsEffective` |
| Exact quote, identity, committed visibility and reopen | `OperationalQuotePostgresTest.injectedFullQuotePersistsOnceAndRecoversExactAsOfEvidence` and `independentlyAttestedCorrectionAndWithdrawalRetainTheirOwnCutoffsAndReplayFloor`. The latter held the witness transaction open, then repeated the earlier cut after the actual commit. |
| Quota, lease and cancellation | `OperationalQuotePostgresTest.activeOwnerAndRollingAccountBudgetAreSharedAcrossRoutesAndFenced` and `interruptedNonCooperativeTransportCannotAdvanceOperationalCheckpoint` |
| Audience, fields, rotation, storage expiry, actual TLS codec and conflicts | `OperationalQuotePostgresTest.recipientRotationDisclosureAndExpiryApplyToEachAudienceIndependently` and `springHttpsContractUsesIndependentCredentialsAndThePersistedConflictBoundary` |
| Concurrent correction versus earlier cut and upstream scope | `FixturePostgresTest.requestSnapshotRevalidatesAfterConcurrentRevisionWithoutContaminatingEarlierCut` and `ContextAlignmentTest.mbdcWireCalendarTickAndCandleEditionsEnterExactDomesticCuts` |
| Spring lifecycle, MPC, CPI, disclosure, scheduled acquisition, historical replay and database restart | `VerificationRuntimeTest.standaloneRuntimeServesBothAudiencesAndReopensQualifiedHistoryWithANewOwner` |
| Supplier role, syndication, novelty, withdrawn origin and independent reporting | `NewsEngineTest.contextualSupplierCanOnlySupportTheEvidencedConstituent`, `syndicationTranslationAndRedeliveryDoNotInflateEconomicEvidence`, `reviewP101WithdrawnOriginCannotSurviveThroughSyndication`, and `ConstituentConsumerTest.supplierContextRetainsDirectionButCannotBecomeAnIndependentTarget` |
| Coverage, calendar and empirical separation | `NewsEngineTest.successfulNoNewsFailureMissingCoverageAndQualifiedNeutralAreDifferent`, `calendarSeparatesOvernightPublicationFromInSessionAvailabilityAtOpenAndClose`, and the existing historical reconstruction and outcome suites |

The focused runs identified a dispatch-gap fixture below the database minimum and an assertion that expected a generic result from a valid correction. The tests now exercise the supported one-second minimum and the exact correction disposition. A second full run covered the final visibility witness commit check.

Published fixture-migration SHA-256 values matched the baseline bytes.

- `V1__fixture_evidence.sql` `3b961c048c69241da642675e58c58a82798f3f640057a9967258745c8f298fa1`
- `V2__retention_and_conflict_boundaries.sql` `f5298d3151c5bac69e84e397f1411dec324ac852e03491d3b08627e87364020f`

## Image and dependency security

The linux/amd64 image uses the pinned Eclipse Temurin 21 JRE Alpine base index `sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70`. The former image's Ubuntu source package matches were retired with the replaced base. Nine Alpine binaries are pinned by SHA-256, downloaded only as public packages, then verified and installed without build network access. Alpine package signatures remain enforced. The Compose application retains non-root execution, read-only filesystem, dropped capabilities and no-new-privileges.

The candidate Alpine packages matched 28 vendor fixed-version advisories across five source packages, including 1 critical, 14 high, 12 medium and 1 low at the highest published score. The advisory ledger records the versions and individual dispositions. Match counts describe published version comparisons and do not establish exploitability. [Alpine vendor notices](https://secdb.alpinelinux.org/v3.24/), [CVE records](https://www.cve.org/).

The exact networkless application image was built from final `gmie.jar` SHA-256 `4aa9d7d2b716d113fa67cdb10a31ace3710320771b95592c91c26c7c3a725323`. The amd64 image manifest was `sha256:4cdae75065d93cd5ad22aa16295853882e970e4058429a121e37c1a594349acd` and the locally built index was `sha256:6e41e98702d783266d4455770ef696eceea545a0a2e99b1ef568e809dc8773dc`. The container reported Eclipse Temurin 21.0.13.1+2. Default, pre-live and operational packaged modes all returned HTTP 200 from liveness and terminated on SIGTERM with exit 143 as UID/GID 10001:10001. The two disabled acquisition profiles returned HTTP 503 from readiness. Each ran with no Docker network.

Run `scripts/prepare-runtime-apk.ps1` to fetch the exact patches, or use `-Offline` with the verified inputs. The image checks ran `scripts/verify-phase-4.4a-package.ps1` in default mode, with `-PreLive`, and with `-Operational -Inventory -Advisories`. Labels `ed0e68eb4bed4a7989de4a74c3429919`, `ee9377d13cd840db8c1213d75c7c82b3`, `876f89726b3546f9992115163b637d1f` and the inventory comparison label `e92c73462d5843b392f3fbad40903f92` had zero remaining owned resources.

The installed Alpine inventory contained 73 packages across 49 origin/version pairs. The official vendor comparison evaluated 375 fixed-version conditions and found zero remaining matches. The exact 58 Maven libraries in the packaged JAR matched the OSV query coordinates and returned zero records. Docker Scout required Docker sign-in and returned exit 1. The recorded results cover the checked Alpine advisories and Maven OSV data. Broader independent image scanning and production deployment attestation remain open. [Temurin release](https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13.1%2B2), [Alpine notices](https://secdb.alpinelinux.org/v3.24/), [OSV batch API](https://google.github.io/osv.dev/post-v1-querybatch/).

[Installed package inventory](phase-4.4a-r.1-inventory.csv) · [Version and severity dispositions](phase-4.4a-r.1-advisories.csv)

## Remaining gates

Engineering work remains for actual MBDC authenticated transport and operational storage, full business feature and constituent output over qualified production evidence, representative operational resiliency and the broader performance cases above. S2 released access, approved provider account and route rights, real response qualification, archive rights and availability, and empirical predictive evaluation are separate dependencies. Actual downstream service deployment is unnecessary for standalone GMIE verification.

No provider request, production Kafka publication, other service change or shared infrastructure change was made. Proceed to independent review of this increment. Keep Phase 4.4B and production activation gated.

## Changed files

- `.dockerignore`
- `CHANGELOG.md`
- `Dockerfile`
- `compose.yaml`
- `docker/runtime-apk.sha256`
- `docs/architecture/adr/decisions.md`
- `docs/architecture/lld/operational-evidence.md`
- `docs/contracts/operational-global-context.md`
- `docs/contracts/schemas/operational-global-context-v1.json`
- `docs/data-providers/adapter-readiness.md`
- `docs/operations/configuration.md`
- `docs/operations/phase-4.4b-handover.md`
- `docs/operations/runbook.md`
- `docs/roadmap/phases.md`
- `docs/status/phase-4.4a-r.1-advisories.csv`
- `docs/status/phase-4.4a-r.1-inventory.csv`
- `docs/status/phase-4.4a-r.1.md`
- `docs/testing/verification.md`
- `scripts/prepare-runtime-apk.ps1`
- `scripts/verify-phase-4.1d.ps1`
- `scripts/verify-phase-4.4a-package.ps1`
- `src/main/java/com/zerored/gmie/GmieApplication.java`
- `src/main/java/com/zerored/gmie/acquisition/MountedQuoteCredential.java`
- `src/main/java/com/zerored/gmie/acquisition/OperationalQuoteWorker.java`
- `src/main/java/com/zerored/gmie/integration/MbdcIngress.java`
- `src/main/java/com/zerored/gmie/operational/OperationalContextController.java`
- `src/main/java/com/zerored/gmie/operational/OperationalRuntimeConfiguration.java`
- `src/main/java/com/zerored/gmie/storage/FixtureDatabase.java`
- `src/main/java/com/zerored/gmie/storage/FixtureJournal.java`
- `src/main/java/com/zerored/gmie/storage/OperationalRepository.java`
- `src/main/java/com/zerored/gmie/verification/VerificationController.java`
- `src/main/java/com/zerored/gmie/verification/VerificationScenario.java`
- `src/main/resources/application-operational-maintenance.yml`
- `src/main/resources/application-operational.yml`
- `src/main/resources/db/gmie-operational/V1__operational_quote.sql`
- `src/test/java/com/zerored/gmie/ContextAlignmentTest.java`
- `src/test/java/com/zerored/gmie/acquisition/OperationalQuotePostgresTest.java`
- `src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java`
- `src/test/java/com/zerored/gmie/verification/VerificationRuntimeTest.java`

# GMIE-03B · Process resilience and evidence deadlines

2027-01-01 IST · [Current scope](../project/VERYATHIS_CONTEXT.md) · [Gates](../project/GMIE_ROADMAP.md) · [Control](gmie-03a.md) · [Operating response](../operations/runbook.md#gmie-03b-process-recovery)

**Offline synthetic qualification only. Production activation held.** G2 remains open. The broker tests use a local production-contract installation filled with invented, independently scoped observations. The phase grants no real account, stream, inference, historical reuse or execution rights. No S1 or domestic processing dependency changes.

## Baseline and findings

Baseline GMIE `main` at `c094e360b8077a3dd567032ef2bc5721afe2ea78`, local and remote equal with a clean checkout, parent `8852ad6ed884fe150abc90256a63820eccb66758`. Read-only MBDC reference `6bc1fb9537c72c5a9665abd0a3ebd56eb7ed47cb`. S1 acquisition, publisher authority, historical candle qualification and topic immutability stay upstream. This is a GMIE fixture exercise. S1 did not participate at runtime.

| ID, priority, trace | Control and consequence | Change and acceptance |
|---|---|---|
| 03B-01 P1 · R01/R02/R10 F02 | The supervised control started two application contexts sharing a JVM. It could not establish the effect of killing an owner during an independent database transaction. | [ReaderChild](../../src/test/java/com/zerored/gmie/acquisition/ReaderChild.java), [ReaderProcess](../../src/test/java/com/zerored/gmie/acquisition/ReaderProcess.java) and [MbdcProcessIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcProcessIT.java). Require monotone cursor, new incarnation and generation, exact ledger and rejection of every stale mutation. |
| 03B-02 P1 · R07/R09 | A process death can leave committed work with no response or witness. Treating death as proof of rollback risks an invalid retry. | Keep V16. Kill after verified database waits and inspect from another session. Re-read position and recover a permitted witness. Preserve V13 at each cut. |
| 03B-03 P1 · R01/R10 | The previous interruption restarted fixtures. It did not cut a borrowed connection or discard a committed server response on the wire. | [MbdcNetworkIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcNetworkIT.java). Require bounded unavailability, correct restart point, no silent retry of an exhausted slot and no extra economic edition. |
| 03B-04 P1 · R02/R07/R10 | V16 fresh-data latency grew during the sustained run. An empty witness sweep checked deliveries for already witnessed revisions and repeatedly searched the witness set. This delays evidence availability and consumes lease time. | [V17](../../src/main/resources/db/gmie-operational/V17__mbdc_pending_witness.sql), [MbdcWitnessUpgradeIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcWitnessUpgradeIT.java), [MbdcOwnershipPostgresTest](../../src/test/java/com/zerored/gmie/acquisition/MbdcOwnershipPostgresTest.java). Compare loaded sweep cost and retain exact authority, batch, history and fencing results. |
| 03B-05 P1 · R01/R10 A17 | The existing distinct-key meter could remain full on a later partial cycle. The pre-change two-key reproduction expected one current success and read two. The meter described cumulative checks on a pinned plan. | [OperationalIngestion.NewsTurns](../../src/main/java/com/zerored/gmie/acquisition/OperationalIngestion.java) keeps the original diagnostic and measures separate traversals. [ProviderNewsScopeTest](../../src/test/java/com/zerored/gmie/acquisition/ProviderNewsScopeTest.java) distinguishes partial, empty, unsuccessful, busy, replaced and repeated turns. Historical A17 attribution stays open. |
| 03B-06 P1 · R02/R07/R09/R10 | 03A counted mostly replay and exclusions at one end-of-window cutoff. That can hide late records and unique-write costs. | [MbdcFreshCapacityIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcFreshCapacityIT.java) and [MbdcMixedCapacityIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcMixedCapacityIT.java). Reconcile unique editions, duplicate deliveries, amendments, exclusions, proof and drain separately. |
| 03B-07 P1 · R07/R09 F31 | The original first-correction duplicate rejection lacks a causal trace. | Retain the existing clock, receipt and predecessor diagnostics. Count only first-correction copies, including after handoff. No attribution by elimination. |
| 03B-08 P1 · R09/R10 | A consumer may leave during a blocked read. HTTP success alone cannot establish a usable fact. | [ApprovedIntelligencePostgresTest](../../src/test/java/com/zerored/gmie/acquisition/ApprovedIntelligencePostgresTest.java). Observe the blocked server read, cancel the client, release the test lock, verify subsequent rights-aware responses under concurrent work. |

## Reproduction

Windows 11, i7-1355U, 12 logical CPUs, 16 GiB. Oracle JDK 21.0.9, Maven 3.9.12, Spring Boot 4.1.3, Kafka client/broker 4.3.2, pgJDBC 42.7.14, PostgreSQL 16.16 and HikariCP 7.0.2. Docker 29.9.3, Linux VM 12 CPUs and 8,162,918,400 bytes. PostgreSQL 2 CPUs / 384 MiB per container with fsync and synchronous commit. Kafka 2 CPUs / 850 MiB. Host memory availability varied with unrelated desktop activity. Kept major projects serial. No fixed CPU reservation or production target.

Use a new, ignored snapshot under GMIE for each selector. The [verifier](../../scripts/verify-phase-4.1d.ps1) creates a fresh random label, network, volumes, broker identity, credentials, certificate and loopback ports. Each project tears down only its own resources. The ordinary enabled suite uses all five databases. `-ReaderOnly` limits explicitly selected process probes to the one production-contract database. The negative clock probe alone uses a fresh server with default commit tracking off and must refuse migration. All acceptance installations require commit tracking on.

```powershell
# From the GMIE root, select one workload per invocation.
$selector = 'MbdcProcessIT'
$work = 'target/g03b-' + [guid]::NewGuid().ToString('N')
New-Item -ItemType Directory -Path $work -ErrorAction Stop | Out-Null
Copy-Item -Recurse src,scripts,docs,pom.xml,compose.yaml,README.md,Dockerfile -Destination $work
Push-Location $work
try {
    $env:MAVEN_OPTS = '-Xmx320m'
    $env:COMPOSE_PROJECT_NAME = 'gmie03b-' + [guid]::NewGuid().ToString('N')
    mvn -o -B -ntp '-Dmaven.test.skip=true' package
    if ($LASTEXITCODE) { throw 'Package failed' }
    Copy-Item target/gmie.jar reader-fixture.jar
    $env:MAVEN_ARGS = "-Dtest=$selector -DargLine=-Xmx224m"
    powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -Broker -DatabaseCpus 2 -ReaderOnly
    if ($LASTEXITCODE) { throw 'Selector failed' }
} finally {
    Pop-Location
}
```

Use a new PowerShell session so selector flags cannot affect a later ordinary suite. For each of `MbdcProcessIT`, `MbdcNetworkIT`, `MbdcClockRefusalIT`, `MbdcWitnessUpgradeIT`, `MbdcFreshCapacityIT` use the selector above. Add ` -Dgmie.reader.soak=true` to MAVEN_ARGS for the sustained run. For `MbdcMixedCapacityIT` omit `-ReaderOnly` and use `-DargLine=-Xmx384m`. The first packaging pass only supplies the archive to fork. The verifier runs clean verify with the indicated tests. Never put the loader options, probes, disposable attachment or fixture environment in a service configuration.

## Process and authority boundary

Both children use the same immutable Boot archive via [PropertiesLauncher](https://docs.spring.io/spring-boot/specification/executable-jar/property-launcher.html). Only the test main comes from test classes. The harness checks PID, challenge, archive digest equality and supervisor class bytes against the test build. Each process has its own Spring operational configuration, instance UUID, generated lease nonce, native SASL_SSL client, Java 21 VM, two-connection runtime pool and shutdown. JVM flags `-Xmx112m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC`. Only the test bootstrap supplies the synthetic credential resolver and observed runtime data source. Deployment-secret mounts and PostgreSQL verify-full remain separate gates. The test does not bootstrap the entire deployed web service in each fork.

The parent communicates over the child streams. No debug endpoint, host firewall rule, arbitrary PID selection or production fault flag. [Java Process](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Process.html) forcible termination is followed by bounded wait and exit checking. Reader pauses block a selected JDBC boundary inside the old JVM while its control channel remains responsive. Those tests model a stopped writer, without claiming whole-OS process suspension. [Docker pause](https://docs.docker.com/reference/cli/docker/container/pause/) freezes the verifier broker only after ID, label and binding checks. Loopback relays forward opaque streams to verified fixture ports. Kafka bootstrap and advertised broker connectivity are distinct. A broker freeze tests the latter.

Manual assignment and [Kafka seek](https://kafka.apache.org/43/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html) recover at GMIE's PostgreSQL position. Ownership and mutations share the subscription lock. Epoch, provider and topic identity, independent grants and V15 editions remain mandatory. Authoritative mutation and cursor share one statement. Witnessing has its own transaction. PostgreSQL [commit timestamps](https://www.postgresql.org/docs/16/functions-info.html) and [locks](https://www.postgresql.org/docs/16/explicit-locking.html) provide separate proof. No Kafka and PostgreSQL atomicity assumption. `UNVERIFIED_V1` remains transport-only. No MBDC row here authorizes downstream forecasting or training.

## Witness cost and migration

V16 control used 10 fresh warm-up ticks followed by 30 one-minute windows at 2/s. All 3,600 offers settled. Scheduled-to-observed proof was at most 102 ms in minute one, over 250 ms for every offer in minute 30, 370 ms maximum overall. This motivated a separate database reproduction. Growing latency alone cannot identify a memory leak or the cost of lease fencing.

`MbdcWitnessUpgradeIT` uses real delivery and duplicate history, five warm-ups then 60 empty sweeps per cell on the same installed stream. Each call includes JDBC. Values in ms, nearest rank p95. The 2,400-delivery control contains 2,400 witnessed revisions. The plan reports an average 1,200 rows per inner scan. The first trial retained V16 for both larger reads. The next two migrated in place.

| Run | Delivered | Function | Median | p95 | Maximum |
|---|---:|---|---:|---:|---:|
| Control | 200 | V16 | 8.171 | 9.717 | 22.715 |
| Control | 2,400 | V16 | 103.856 | 110.509 | 138.458 |
| Control repeat | 2,403 | V16 | 101.657 | 165.848 | 187.433 |
| Upgrade | 200 | V16 | 8.272 | 10.140 | 12.527 |
| Upgrade | 2,400 | V16 | 101.473 | 163.781 | 220.044 |
| Upgrade | 2,403 | V17 | 6.116 | 9.259 | 12.288 |
| Final repeat | 200 | V16 | 9.250 | 11.278 | 12.753 |
| Final repeat | 2,400 | V16 | 104.412 | 111.996 | 113.917 |
| Final repeat | 2,403 | V17 | 7.957 | 9.447 | 11.849 |

The SELECT portion measured with EXPLAIN (ANALYZE, BUFFERS, TIMING OFF) on synthetic rows changed from 112.218 to 1.445 ms and from 114.739 to 1.586 ms on the final repeat. V16 probed 2,400 deliveries and repeatedly scanned the materialized witness list in a nested loop anti join. V17 first finds missing revisions in a [materialized query](https://www.postgresql.org/docs/16/queries-with.html). The observed hash anti join left zero delivery probes on this empty sweep. Query plans can vary. Still scans retained history, with temporary storage possible for large pending sets. No cross-transaction cache, new index, lifetime change or weaker owner check.

[Function replacement](https://www.postgresql.org/docs/16/sql-createfunction.html) preserves the signature and grants. The statement retains scope and permission locks, both owner assertions, expiry, commit proof, included delivery, deterministic order and the 1–256 limit **after** qualification. The populated upgrade checks continuity at position 2,402, recovers an outstanding witness, preserves the historical unresolved view and exercises a later duplicate. A separate batch regression includes expired, revoked and foreign-subscription candidates ahead of 257 permitted records. Never edit an applied migration. Stop the reader and investigate migration state, cursor and lease if an upgrade fails. Use a reviewed forward repair. Recovery from a restored backup remains 03C.

## Network, pool and commit ambiguity

The first V17 network selector used reader PID 19792, then 8344, archive `d0d3d8a82ec0419361585b2e497ed891526cea28f385f5d13958c3036bc73d15`. One separately seeded original, one corrected revision, 74 first-correction redeliveries including the explicit restart. No additional economic revision. A 12 s lease and 20 retries within 120 s applied before the deliberate exhaustion test. One reader reacquired through generation 10. These intervals start at restoration unless indicated. They include renewal waits, new connections, revalidation, readiness and drain. They have different starting points from the process kill measurements.

| Fault, observed failing stage | Durable next position before → settled | Generation after | ms | Evidence |
|---|---:|---:|---:|---|
| PG unavailable at plan, Kafka unavailable at metadata | 0 → 1 | 2 | 1,550 | Restored PG first. Stayed unready with position 0 until bootstrap restored. |
| Drop sockets at admission | 1 → 9 | 3 | 9,361 | No pre-commit progress |
| Loss on renewal | 9 → 17 | 4 | 9,349 | Reacquired for eight copies |
| Cut after admission, witness unavailable | 17 → 25 | 5 | 9,271 | 18 durable before restoration |
| Cut position read | 25 → 33 | 6 | 10,575 | Previous position unchanged |
| Suppress server replies during admission | 33 → 34 | 7 | 9,190 | 34 durable, client still at 33, then socket closed |
| Delay PG by 8 ms each way | 34 → 42 | 7 | 2,634 | Eight copies including sends, no reconnect required |
| Broker freeze in partial batch | 42 → 58 | 8 | 1,409 | Only 43 settled while cut. Restarted from there. |
| Both cut, PG first | 58 → 58 | 9 | 285 | Timed from broker thaw. New owner unready until broker returned. |
| Stop/start actual PG during operation | 58 → 74 | 10 | 14,753 | From stop through all 16 continuing offers. Rebound relay after loopback port check. |
| New process, PG withheld, one retry | 74 → 75 | new lease | — | EXHAUSTED and out of service after budget. Only explicit STOP/START consumed the copy. |

The child reported 72 duplicate responses for 73 durable duplicates before restart. A client counter cannot reconcile a lost acknowledgement. The separate ledger check counted every delivery and zero conflicts. A reader must load the durable position before replay. The test checks fixed-cut history on recovery. No automatic cursor reset or fabricated value.

Both test relays closed all accepted pairs (20/20 and 18/18). The first process reported eight observed physical sessions and 584/584 borrows/returns at 74. The replacement showed 15/15 at 75. An active borrow at an intermediate sample is expected. [HikariCP configuration](https://github.com/brettwooldridge/HikariCP#configuration-knobs-baby) is bounded per process. The production connection wrapper still verifies installation and role. `MbdcPoolPostgresTest` covers a held size-one pool, 600 ms acquisition timeout, rollback, isolation reset, role separation, identity refusal and subsequent progress. `MbdcClockRefusalIT` tests installation with commit tracking off. Process loss covers abandoned connections, while PostgreSQL stop/start and the long run exercise replacement. Physical session counts are distinct observed backend identities. They do not count every physical close. No production secret rotation, proxy, OS firewall or remote TLS deployment was exercised.

The exact final source rerun used PIDs 23144 and 7164, with archive `07c77ddb95c939cf2a624beb1ee560d90a3a02a65820139f2206ae9b7768faca`. Both processes reused a configured instance ID across restart, with independent incarnations. It reached the same positions and generations. In table order the ten measured durations were 1,381 / 9,411 / 9,440 / 9,301 / 10,349 / 9,182 / 2,863 / 1,287 / 282 / 13,110 ms. The combined loss first surfaced at metadata this time. There were 581/581 and 16/16 borrow/return pairs at the two final snapshots, eight and one observed backend IDs, and again 38/38 relay pairs closed. An isolated PgJDBC session can fail on a different operation depending on timing. Reconcile the durable position before recovery regardless of that stage.

## Transfers and abrupt termination

The V16 control (cuts) and first V17 replay (handoff17) each used two warm independent processes competing for the same subscription. With the first owner running, introduce the second and assert standby. Stop both supervisors, simultaneously restart both through a barrier, then alternate 30 explicit graceful stops. Inject at five standby phases, six repetitions each. A STOP drains the Spring lifecycle inside a retained JVM. The kill group instead terminates 12 distinct owner processes. The stale group blocks the old processing thread across lease expiry and resumes it against the new owner. The F31 group transfers a backlog of 32 copies per release.

Times in ms. Min through SD are for completion, measured from injection until the expected cursor, proof count and replacement readiness. Other columns are medians. Left is remaining database lease at the pre-cut sample. Claim, ready, cursor and proof are first **observations** from the same monotonic parent clock, sampled about every 25 ms plus JDBC and IPC. Ready includes assignment and polling. Cursor/proof can precede replacement ownership if the old transaction settled. Tail ranks only for n ≥ 20. Last column uses paired differences.

| Trial | n | Min | Median | p90 | p95 | Max | SD | Left | Claim | Ready | Cursor | Proof | After claim |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| cuts release | 30 | 399 | 808.0 | 1176 | 1191 | 1743 | 298.4 | 4423.0 | 632.0 | 807.5 | 785.0 | 792.5 | 168.0 |
| cuts stale | 6 | 4496 | 5199.0 | — | — | 5769 | 379.8 | 4547.5 | 4898.0 | 5199.0 | 5189.0 | 5189.0 | 155.0 |
| cuts kill | 12 | 4178 | 5156.0 | — | — | 5865 | 392.9 | 4708.0 | 4864.5 | 5155.5 | 4589.5 | 5007.0 | 305.0 |
| cuts F31 | 4 | 2251 | 2602.5 | — | — | 2797 | 204.9 | 4594.0 | 1011.0 | 1512.5 | 2581.0 | 2581.0 | 1585.5 |
| handoff17 release | 30 | 407 | 832.5 | 1171 | 1220 | 1728 | 305.8 | 4425.0 | 647.0 | 832.5 | 804.5 | 818.5 | 169.0 |
| handoff17 stale | 6 | 4158 | 5186.0 | — | — | 6027 | 589.2 | 4402.0 | 4938.0 | 5186.0 | 5186.0 | 5186.0 | 154.5 |
| handoff17 kill | 12 | 4172 | 5056.0 | — | — | 5598 | 307.3 | 4684.0 | 4833.0 | 5056.0 | 4566.0 | 4988.5 | 291.0 |
| handoff17 F31 | 4 | 2295 | 2459.5 | — | — | 2721 | 152.6 | 4615.5 | 992.5 | 1464.0 | 2459.5 | 2459.5 | 1465.0 |

With offsets of 0 / 180 / 360 / 540 / 720 ms from observed standby, release medians were 1180.5 / 977.0 / 784.0 / 621.5 / 445.0 ms on V16 and 1193.5 / 990.5 / 817.5 / 620.0 / 419.5 ms on V17. The unexpired 5 s lease dominates the kills. Release time tracks where the standby is in its one-second retry cadence. The two earlier 693 and 1,219 ms same-JVM forced-transfer observations do not isolate a pool regression. These are different experiments. No lease reduction. Checkout, installation verification, TLS handshake, assignment and first seek were not timed independently inside the children.

### V17 failure ledger

PID pairs are old → replacement. Positions are exclusive next offsets from the pre-injection snapshot to the recovery target. Stop is immediately observed durable position / proofs after termination and SQL resolution. Each kill target was followed by a further unique healthy observation before the next cut. The histories include that progression. Generations restart only in separate subscriptions. One subscription advances through all twelve kills. The complete graceful sequence advanced generations 2–32 and positions 0–30 by one each time. Every stale resume reached FENCED with zero protected stale commits observed.

| Action | PID pair | Generations | Positions | Stop | Final editions / proofs | Left ms | Claim ms | Ready ms | Cursor ms | Proof ms | Complete ms |
|---|---|---|---|---|---|---:|---:|---:|---:|---:|---:|
| original | 3396/8460 | 32/33 | 30/31 | — | 31/31 | 4757 | 5202 | 5646 | 5613 | 5646 | 5646 |
| duplicate | 8460/3396 | 33/34 | 31/32 | — | 31/31 | 4321 | 5066 | 5177 | 5177 | 5177 | 5177 |
| exclusion | 3396/8460 | 34/35 | 32/33 | — | 31/31 | 4713 | 5056 | 5195 | 5195 | 5195 | 5195 |
| witness | 8460/3396 | 35/36 | 33/34 | — | 32/32 | 4352 | 4719 | 4858 | 4858 | 4858 | 4858 |
| renewal | 3396/8460 | 36/37 | 34/35 | — | 33/33 | 3648 | 3988 | 4158 | 4130 | 4158 | 4158 |
| kill-after-mbdc_reader_plan | 18244/28764 | 2/3 | 0/1 | 0/0 | 1/1 | 4426 | 4530 | 4988 | 4960 | 4988 | 4989 |
| kill-before-mbdc_decision | 28932/28764 | 4/5 | 2/3 | 2/2 | 3/3 | 4842 | 4975 | 5114 | 5114 | 5114 | 5114 |
| kill-after-mbdc_decision | 22788/28764 | 6/7 | 4/5 | 4/4 | 5/5 | 4823 | 4974 | 5140 | 5112 | 5112 | 5140 |
| kill-before-admit_owned_mbdc | 692/28764 | 8/9 | 6/7 | 6/6 | 7/7 | 4745 | 4883 | 5020 | 5020 | 5020 | 5020 |
| kill-sql-normalized_evidence | 7908/28764 | 10/11 | 8/9 | 9/8 | 9/9 | 4467 | 4633 | 4945 | 260 | 4720 | 4945 |
| kill-sql-mbdc_position | 30528/28764 | 12/13 | 10/11 | 11/10 | 11/11 | 4546 | 4709 | 5017 | 243 | 4792 | 5018 |
| kill-after-admit_owned_mbdc | 28296/28764 | 14/15 | 13/13 | 13/12 | 13/13 | 4732 | 4907 | 5184 | 46 | 4989 | 5184 |
| kill-before-proof | 21084/28764 | 16/17 | 15/15 | 15/14 | 15/15 | 4637 | 4787 | 5092 | 46 | 4871 | 5092 |
| kill-after-proof | 25972/28764 | 18/19 | 17/17 | 17/17 | 17/17 | 4728 | 4864 | 5169 | 44 | 44 | 5169 |
| kill-before-mbdc_reader_lease_at | 18596/28764 | 20/21 | 18/19 | 18/18 | 19/19 | 3911 | 4062 | 4172 | 4172 | 4172 | 4172 |
| kill-shutdown | 3580/28764 | 22/23 | 20/21 | 20/20 | 21/21 | 4748 | 4880 | 5019 | 5019 | 5019 | 5019 |
| kill-backlog | 17388/28764 | 24/25 | 23/38 | 23/22 | 38/38 | 4640 | 4802 | 5102 | 5598 | 5598 | 5598 |
| correction | 9600/9192 | 1/2 | 0/1 | — | 2/2 | 4452 | 4820 | 6027 | 6027 | 6027 | 6027 |
| F31 | 9192/9600 | 2/3 | 1/33 | — | 2/2 | 4864 | 1008 | 1477 | 2458 | 2458 | 2458 |
| F31 | 9600/9192 | 3/4 | 33/65 | — | 2/2 | 4594 | 981 | 1451 | 2461 | 2461 | 2461 |
| F31 | 9192/9600 | 4/5 | 65/97 | — | 2/2 | 4605 | 988 | 1371 | 2294 | 2294 | 2295 |
| F31 | 9600/9192 | 5/6 | 97/129 | — | 2/2 | 4626 | 997 | 1500 | 2720 | 2720 | 2721 |

The matched transfer children shared SHA-256 `bf00909dc0b53a97e38f1e5ed1c69db6f49db0ffbd9cb28d15494db763308cb3`. PIDs 3396 and 8460 exercised simultaneous supervisor startup in already booted processes. The owner reported UP, storage AVAILABLE, acquisition READY, forecastEligible false and ready gauge 1. Standby reported OUT_OF_SERVICE, storage AVAILABLE, acquisition UNAVAILABLE, forecastEligible false and 0. Across 35 delivery obligations, 33 unique observations, one duplicate and one metadata-only exclusion advanced exactly once. The corrections stream retained the root, first and second revisions after a stale attempt and four transfers. The kill stream finished at 39 distinct ticks including each post-recovery check.

**Meaning of the cuts.** `after-mbdc_reader_plan` and `before-mbdc_reader_lease_at` stop between polls. The decision cuts bracket scope lookup after Kafka receipt and key decoding. `before-admit_owned_mbdc` follows full decoding, authority and the topic recheck. The SQL cuts use AFTER triggers waiting for a parent-held advisory lock. The harness confirms the exact blocked backend before killing the client, releases the barrier and serializes on the subscription before reading committed state. Both V17 transactions committed after client death. At offsets 9 and 11 the proof still lagged by one. No partial evidence-only transaction survived. The remaining barriers exercise return from admission, each side of witness commit, STOPPING and an interrupted 16-record backlog. An in-flight COMMIT packet was not separately timestamped. The discarded reply was a distinct network injection.

The parent reads the fixed historical decision again after recovery. Missing rows can change from MISSING to LATER on a subsequent insertion. Both withhold value and visibility. Already committed rows lacking a witness remain UNRESOLVED at that decision after confirmation. A witnessed row remains unchanged. A current read after recovery must return the observation. This establishes transport history within retention, without promoting a candle into analytical use.

## Open-loop offers and per-record deadlines

Generate a new frame, event, producer sequence and ingress for each unique tick on a pinned NIFTY identity. Preserve the coarse exchange second and the original event clock. The 100 ms fixture spacing is independent of the replay offer rate. Prebuild each bounded window, send to Kafka on a separate thread and assert every acknowledged partition offset. The same parent measures scheduled and actual sends, acknowledgement callbacks and the first external PostgreSQL observations of delivery and witness commits. The reader is in another JVM. No cross-process nanoTime subtraction. The queries sample about every 12 ms plus execution and scheduling. This gives conservative observable completion including observer delay. Internal receipt, decode, authority and individual network legs cannot be recovered by subtraction.

Completion means the delivery is durable and its witness visible, or a durable metadata-only exclusion. A duplicate reuses the previous proof. There is no assertion of analytical eligibility. The diagnostic buckets are **mutually exclusive**, measured from scheduled offer through observed settlement, right endpoints included. Maxima are floored ms for dispatch lag / send-to-ack / send-to-observed delivery / schedule-to-settlement. End counts settled inside the offer window. Late equals obligations outstanding at its end. Peak is maximum sampled sent minus settled contiguous prefix. The last maximum bounds the oldest scheduled obligation including time spent waiting. Drain uses the last offset after window end. All listed windows finished with zero outstanding. No production SLA is assigned.

Ten warm-up ticks at 5/s before each fresh run are excluded below and included in final ledger counts. Each ramp step is six seconds. Stop increasing after more than a fifth miss the window or at 50/s. The two control workloads used the V16 function. New measurements add a separate same-server commit timestamp comparison. Host scheduling, monitoring costs and different cumulative history sizes limit causal comparisons.

| Trial | /s | Ack | End | Late | Peak | Drain ms | Maxima ms | ≤50 | ≤100 | ≤250 | ≤500 | ≤1s | ≤2s | >2s |
|---|---:|---:|---:|---:|---:|---:|---|---:|---:|---:|---:|---:|---:|---:|
| V16 fresh0 | 1 | 6 | 6 | 0 | 1 | 0 | 1/10/78/79 | 0 | 6 | 0 | 0 | 0 | 0 | 0 |
| V16 fresh1 | 5 | 30 | 30 | 0 | 1 | 0 | 1/8/68/71 | 0 | 30 | 0 | 0 | 0 | 0 | 0 |
| V16 fresh2 | 10 | 60 | 60 | 0 | 1 | 0 | 1/8/78/92 | 3 | 57 | 0 | 0 | 0 | 0 | 0 |
| V16 fresh3 | 15 | 90 | 88 | 2 | 3 | 93 | 1/5/158/169 | 34 | 41 | 15 | 0 | 0 | 0 | 0 |
| V16 fresh4 | 20 | 120 | 118 | 2 | 4 | 63 | 15/8/175/183 | 0 | 1 | 119 | 0 | 0 | 0 | 0 |
| V16 fresh5 | 25 | 150 | 147 | 3 | 9 | 111 | 13/4/347/359 | 0 | 2 | 93 | 55 | 0 | 0 | 0 |
| V16 fresh6 | 50 | 300 | 158 | 142 | 143 | 4871 | 15/4/4876/4891 | 1 | 1 | 10 | 17 | 30 | 51 | 190 |
| V17 fresh0 | 1 | 6 | 6 | 0 | 1 | 0 | 1/6/71/86 | 0 | 6 | 0 | 0 | 0 | 0 | 0 |
| V17 fresh1 | 5 | 30 | 30 | 0 | 3 | 0 | 37/215/430/447 | 1 | 20 | 5 | 4 | 0 | 0 | 0 |
| V17 fresh2 | 10 | 60 | 60 | 0 | 1 | 0 | 15/6/63/78 | 26 | 34 | 0 | 0 | 0 | 0 | 0 |
| V17 fresh3 | 15 | 90 | 89 | 1 | 2 | 0 | 2/4/80/82 | 34 | 56 | 0 | 0 | 0 | 0 | 0 |
| V17 fresh4 | 20 | 120 | 119 | 1 | 2 | 3 | 16/4/68/73 | 51 | 69 | 0 | 0 | 0 | 0 | 0 |
| V17 fresh5 | 25 | 150 | 147 | 3 | 7 | 75 | 13/5/237/248 | 2 | 8 | 140 | 0 | 0 | 0 | 0 |
| V17 fresh6 | 50 | 300 | 204 | 96 | 97 | 3062 | 15/5/3082/3082 | 1 | 2 | 8 | 23 | 61 | 115 | 90 |
| V17 bars | 4 | 12 | 12 | 0 | 2 | 0 | 2/57/274/289 | 0 | 8 | 3 | 1 | 0 | 0 | 0 |
| V17 changes | 3 | 6 | 6 | 0 | 1 | 0 | 0/12/167/168 | 0 | 5 | 1 | 0 | 0 | 0 | 0 |
| V17 copies | 10 | 50 | 50 | 0 | 1 | 0 | 1/6/85/85 | 8 | 42 | 0 | 0 | 0 | 0 | 0 |
| V17 changes2 | 3 | 6 | 6 | 0 | 1 | 0 | 0/5/66/70 | 0 | 6 | 0 | 0 | 0 | 0 | 0 |
| V17 excluded | 10 | 30 | 30 | 0 | 1 | 0 | 1/11/64/65 | 24 | 6 | 0 | 0 | 0 | 0 | 0 |
| V17 mixed | 5 | 100 | 100 | 0 | 1 | 0 | 15/42/96/97 | 33 | 67 | 0 | 0 | 0 | 0 | 0 |
| V17 recovery | 5 | 50 | 50 | 0 | 11 | 0 | 14/5/2059/2074 | 28 | 9 | 1 | 2 | 3 | 6 | 1 |

The V17 ramp ended at 766/766 unique, stored and witnessed including warm-up. No rejects, exclusions, duplicates, retries, fences or unresolved offsets. PostgreSQL delivery-commit to proof-commit was ≤50 ms for 756/756 measured, max 41 ms. At 15/s one missed by a fraction of a millisecond, shown as 0 ms after flooring. At 5/s one publication took up to 215 ms. At 25/s both versions completed 147/150 by window end. At 50/s V17 reached 204/300 versus 158/300, then took 3,062 versus 4,871 ms to drain. The burst peaked at 97 outstanding with V17. Its eventual average including drain was about 33.1/s. No higher rate was attempted. This is local saturation evidence. Only the sustained experiment tests continuous unique arrivals beyond a short window.

### Mixed traffic and fairness

One child (PID 27072) ran three explicit assignments on partitions 0/1/2 for ticks, finalized bars and corrections with a 15 s lease. The broker messages use a synthetic historical session. Twelve distinct five-minute bars span six NIFTY and six India VIX buckets. Six first revisions and six valid successors correct only NIFTY bars. Their 50 first-correction copies reuse the verified revision identity. The 100 concurrent tick offers comprise 80 unique, ten copied and ten excluded. Another 30 were dedicated exclusions. During recovery, block at admission for two seconds while 50 new ticks keep arriving at 5/s. The peak of 11 drains within the offer window. One record exceeded 2 s. A test solely at window end would miss it.

| Reconciliation after drain | Count |
|---|---:|
| Sent, acknowledged, observed, assigned a durable disposition | 254 each |
| Authorized journal deliveries | 214 |
| Distinct revisions with new proofs | 154 (130 ticks, 12 bars, 12 corrections) |
| Earlier proof reused | 60 |
| Exclusion metadata only | 40 |
| Conflicts, rejected, dropped or unresolved | 0 |
| Positive analytical or training grants demonstrated | 0 |

Commit-to-proof maximum for 154 new revisions was 15 ms. The verifier checks the fixed history before and after corrections and during load (175 reads). Atomic effect and checkpoint are the coverage criteria. This fixture has no independent per-message tap inside the process for every validation stage. The independent observer cannot count attempts that fail before PostgreSQL. All required obligations reconciled in this run.

The three-slot child reported four observed backends over the trial, two pool connections and zero active at stop, 2,640 borrows and returns and longest held 2,033,777 µs including the deliberate hold. The reader used the production-contract database. The quote writer and HTTPS requests used that installation with distinct rights. Scheduled synthetic news and quotes used the verification database on the same host. This avoids introducing a runtime channel between synthetic and operational evidence.

### A17 and HTTPS

`NewsCoverageIT.pressure` recorded seven completed traversals, 23 news reports, 22 quote reports and eight busy or throttled responses. The last traversal checked 50 distinct transport keys. All 50 were EMPTY_UNCONFIRMED. This proves no issuer search completeness, article availability, sentiment, or forecast value. Distinct instrument keys, full pagination, mapping to effective issuers and permitted financial content remain separate questions.

On a fixed request list, the historical union survives a failed second round. A second round of one successful empty check and one partial result gives last.checked=1, last.empty=1 and distinct=2. Missing dispatch and zero-attempt BUSY or THROTTLED preserve the turn. Failed attempts can finish a traversal with fewer successes. A changed request list, including a reorder or regenerated authority objects, clears prior progress. A restart cannot inherit the previous successful traversal. A plan that continually changes may never report a full cycle. The age is time since the last traversal ended, including partial traversals. It cannot prove a key remains fresh or entitled. Recheck rights before each use. No extended test deadline. The incident that once stopped at 40/50 remains unattributed.

In the simultaneous workload, 64/64 HTTP 200 responses decoded with the correct audience, cutoff, scope, degraded status and four rows. Of 256 rows, 28 values were disclosed within one second, 28 masked, eight withdrawn, 64 stale, 64 closed and 64 unavailable. Five quote editions advanced. Wall 5,350 ms with scheduled gaps. Request p50/p90/p95/max were 26.4/40.6/57.5/74.2 ms. The existing logger labels the 64th sample p99. Treat it as a maximum. Separate assertions exercise revisions, earlier decisions, calendar mismatch, current revocation and expected 403s.

The cancellation fixture holds only the disposable plan table, observes an actual blocked backend with `pg_blocking_pids`, cancels the HTTPS client, rolls back the fixture lock and requires continued serving. The intermediate run failed on `isCancelled()` even though cancel returned true. The JDK 21 HttpClient wrapper reported ExecutionException with CancellationException as its cause. The final test accepts only a direct or wrapped cancellation and rejects a successful response, timeout or unrelated failure. This checks [client cancellation](https://docs.oracle.com/en/java/javase/21/docs/api/java.net.http/java/net/http/HttpClient.html) and subsequent recovery. Server-side work can still finish. The earlier isolated non-200 incident has no confirmed cause.

## Verification ledger

For a source comparison normalize CRLF to LF, hash each file as a Git blob and take SHA-256 of the sorted UTF-8 lines `relative/path SPACE blob-id LF`. Count src, scripts, pom.xml, Dockerfile and compose.yaml. The historical 03A-enabled snapshot matched all 192 tracked inputs at the stated revision. The current 201-input fingerprint is `09ee8d706db3eba7a8bcb891234c59f56e38d6a07aebfb71883b237d653da7be`. Documentation and ignored output do not enter this hash. The unchanged runtime APK lock was checked separately. Archive hashes identify individual builds. Compare the same build between competitors, not different build timestamps.

| Population | Verified result |
|---|---|
| Archived enabled control | 589 passing identities with both fixture options true, no test selector. Historical XML reused for identity comparison. |
| `mvn -B -ntp verify` | 37.765 s. 587 reported, 457 passed, 130 gated skips, no failures or errors. Two gated parameterized methods expand to six when enabled. |
| Fresh full verifier, `-Offline -Broker -DatabaseCpus 2`, no selector | 8 min 14 s, 591 passed, zero failures, errors or skips. Exact multiset comparison by fully qualified class and JUnit case name retained 589, removed/renamed zero. Only `witnessLimitAppliesOnlyToCurrentPermittedDeliveriesOnThisSubscription` and `laterCycleCannotBorrowAnEarlierTransportSuccess` added. |
| PostgreSQL-gated subset | 134 including the pre-connection rejection case. 76 fixture, 20 operational quote, 19 replay, five ownership, four pool, three failure, two production contract, two supervised, one approved plan, one mixed partition, one standalone. Ten overlapping real Kafka cases, nine record paths and one metadata case. |
| Within tests, no additional JUnit credit | 12,288 each for temporal transitions (seed 34218022, 691 eligible), authority comparisons and ownership transitions (seed 20261231, 1,146 generations, 3,840 inactive/stale rejections). No observed stale write. |
| Enabled serving and supervisor | 64/64 approved, p50 25.2 ms and p95 81.8 ms with five advancing editions. Twelve cohort pages across two audiences in 2,979.5 ms, zero errors. Standalone eight requests in 902.8 ms and outage through recovery 4,550.2 ms. Same-JVM takeover 1,156 ms. 32 competing copies in 3,006 ms, 32 single in 3,010 ms and 65 parallel deliveries in 3,967 ms. These workloads differ from a unique-write ramp. |
| Separate enabled selectors, fresh projects | `MbdcLeaseUpgradeIT,NormalizedVisibilityIT` 2/2 including V15 upgrade, indexed lease and subscription lookup, restart and original, two corrections and withdrawal. `NewsCoverageIT,MbdcReplayUpgradeIT` 2/2 including populated V10, restart 936.4 ms, replay with three reads 115.4 ms. News measured two busy responses, 20 checked before restart, zero inherited and 50 checked after, 3,423 ms diagnostic. |
| `MbdcInterruptionIT` | 1/1. Broker outage 8,895 ms, restart through ready 4,429 ms, database restart through two more deliveries 11,251 ms. One original and three copies. Topic UUID replacement stayed BLOCKED / SCOPE_CHANGED at 4 across restart. |
| `MbdcClockRefusalIT` | 1/1. Missing tracking denied migration, ordinary open and three supervised attempts. Zero remaining active borrows. |
| Packaging | `docker compose --profile app --profile standalone config --quiet` and `scripts/prepare-runtime-apk.ps1 -Offline` passed. `scripts/verify-phase-4.4a-package.ps1 -Operational` isolated network none, UID/GID 10001, liveness in 10,699 ms, disabled acquisition 503, SIGTERM exit 143 in 229 ms. This disabled image and the loader-based active process tests have distinct purposes. |

**Intermediate results retained.** The initial unit compilation needed test utility imports. The corrected focused tests passed 10/10. The baseline two-key A17 diagnostic failed 1/1, returning two instead of one. The capacity pilot failed 1/1 with six unresolved in its first step after ten warm-ups. Text replacement changed the coincident ingress in the generated frame. Replace the later clocks first and preserve the actual timestamp constraints. The initial process test passed 2/3 with the missing versus later assertion described above. The corrected V16 control passed 3/3. The initial mixed V17 selector passed, then the added cancellation assertion errored 1/1, followed by the explicit cause check and success. These runs do not enter the final enabled population.

## Sustained unique observations

Two separate 30-minute runs used a single active child, no competitor, 10 warm-up records and 30 × 120 scheduled fresh ticks at 2/s with a short sampling interval between minutes. Each minute comprises 60 s of offers. V16 elapsed 1,802.0 s and V17 (PID 2040) 1,802.5 s between warm and loaded samples. A final 10 s idle interval follows. Synthetic grant duration was 45 minutes for these two runs only. Evidence retention stayed at 600 s. Expired rows can remain physically present until maintenance. No purge or long-term grant was tested. These are transport workloads, independent of broker source time and unrelated to live demand.

| Run, 3,600 measured | ≤50 | ≤100 | ≤250 | ≤500 | ≤1s | ≤2s | >2s | Max ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| V16 schedule to settlement | 146 | 774 | 2,304 | 376 | 0 | 0 | 0 | 370 |
| V17 schedule to settlement | 1,204 | 2,352 | 36 | 7 | 1 | 0 | 0 | 833 |
| V17 schedule to send | 3,596 | 1 | 2 | 1 | 0 | 0 | 0 | 323 |
| V17 send to producer acknowledgement | 3,599 | 1 | 0 | 0 | 0 | 0 | 0 | 51 |
| V17 send to externally observed delivery | 2,297 | 1,284 | 14 | 4 | 1 | 0 | 0 | 823 |
| V17 delivery commit to witness commit in PG | 3,598 | 0 | 1 | 1 | 0 | 0 | 0 | 266 |

Both ended at 3,610 unique deliveries and witnesses including warm-up. Every minute drained within that window. Both peaked at two sampled outstanding and ended at generation one, zero backlog, retries, duplicates, exclusions or fences. V17 settled 3,556/3,600 within 100 ms versus 920/3,600. In the final five minutes V16 had 351/600 above 250 ms, V17 zero. The V17 maximum increased. Minute 18 had up to 323 ms dispatch delay, up to 7 ms send-to-ack and up to 18 ms commit-to-proof. The 833 ms end-to-end outlier lies in this window. These maxima cannot be summed or attributed to one record. Commit-to-proof alone cannot explain it. The cause of the pre-commit or observer delay is unresolved.

| Child / isolated PG measure | V16 | V17 |
|---|---:|---:|
| CPU ms, warm to post-idle | 35,031 | 39,406 |
| Thread allocation counter delta, bytes | 1,358,174,352 | 1,352,296,656 |
| GC time delta ms, includes forced observations | 847 | 1,042 |
| Sampled pre-GC heap min–max bytes | 15,306,640–37,471,520 | 15,563,632–36,977,040 |
| Post-GC warm / loaded / post-idle bytes | 14,915,960 / 13,053,648 / 13,056,192 | 14,907,944 / 13,572,144 / 13,147,176 |
| Sampled platform threads | 13–14 | 13–15 |
| Distinct observed backend PIDs | 35 | 35 |
| Pool size sampled / active at sample | 1 / 0 | 0–1 / 0 |
| Final borrows = returns | 23,153 | 23,151 |
| Longest borrow µs | 198,549 | 269,173 |
| Normalized table bytes, warm → final | 98,304 → 10,027,008 | 98,304 → 10,027,008 |
| Table indexes bytes, warm → final | 57,344 → 1,310,720 | 57,344 → 1,310,720 |
| Installation WAL LSN delta, bytes | 27,003,560 | 26,982,064 |

The V17 JVM used more CPU and GC time in this pair. This is no evidence of a CPU improvement. Database work, the external observer, the Kafka broker and child process have separate costs. The V17 observer additionally sampled commit timestamps. Once-per-minute samples request GC with SerialGC. A sampled zero borrower count is not a peak bound. PG session turnover is consistent with one-minute lifetime configuration. The table and index retain the expected physical population. No persistent post-GC increase or unreturned borrower was evident at these cutoffs. No assertion about a trading day, native allocations, handle count, individual GC pause tails or absence of leaks. The recorder caps each offer window at 1,000 entries, the process reply queue at eight and the observed backend set at 256.

## Final process replay on the regression snapshot

Independent replay of the transfer test after the cancellation fixture fix. All 201 build inputs match the enabled run. The earlier matched comparison remains above. Counts below are independent of those earlier trials. Same timing convention, including client disposal and new progress after a kill.

| Trial | n | Min | Median | p90 | p95 | Max | SD | Left | Claim | Ready | Cursor | Proof | After claim |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| handoff18 release | 30 | 417 | 821.0 | 1176 | 1220 | 1875 | 319.9 | 4408.5 | 649.5 | 821.0 | 821.0 | 821.0 | 169.0 |
| handoff18 stale | 6 | 4175 | 5179.0 | — | — | 5743 | 471.3 | 4531.0 | 4879.0 | 5179.0 | 5165.0 | 5165.0 | 139.5 |
| handoff18 kill | 12 | 4199 | 5096.5 | — | — | 5737 | 328.1 | 4688.5 | 4847.0 | 5096.5 | 4517.0 | 4950.5 | 304.0 |
| handoff18 F31 | 4 | 2441 | 2662.5 | — | — | 2868 | 151.0 | 4516.5 | 1018.5 | 1501.0 | 2626.0 | 2626.0 | 1642.0 |

Within this selector every child used the same packaged archive, SHA-256 792e738bc5b313f49c7e0685f54b1f676ab3d73dcf3b46bad9f100f86fc89127. Each recorded generation increased by exactly one within its subscription.

<details>
<summary>All final process transfers, lease clocks and settlement observations</summary>

Lease timestamps use UTC on 2027-01-01. Pairs progress left to right. Stop gives position / proofs after an abrupt exit. Final gives distinct editions / proofs. Expiry is the pre-injection scheduled expiry. A graceful stop releases early. Zero elapsed is the parent injection boundary, independent of the PostgreSQL clock. Each row also checks the authorized next position and zero conflicts. A ready timestamp is the first externally observed ready state. No individual internal poll timestamp is inferred.

| Action | PIDs | Gen | Cursor | Renewed UTC | Expiry UTC | Stop | Final | Left ms | Claim ms | Ready ms | Cursor ms | Proof ms | Total ms |
|---|---|---|---|---|---|---|---|---:|---:|---:|---:|---:|---:|
| release0 | 20648/33684 | 2/3 | 0/1 | 05:01:24.388541Z | 05:01:29.387575Z | — | 1/1 | 4585 | 614 | 1875 | 1846 | 1875 | 1875 |
| release1 | 33684/20648 | 3/4 | 1/2 | 05:01:26.666861Z | 05:01:31.666369Z | — | 2/2 | 4750 | 810 | 1157 | 1129 | 1157 | 1157 |
| release2 | 20648/33684 | 4/5 | 2/3 | 05:01:27.716410Z | 05:01:32.715939Z | — | 3/3 | 4234 | 661 | 950 | 921 | 950 | 950 |
| release3 | 33684/20648 | 5/6 | 3/4 | 05:01:29.119452Z | 05:01:34.118511Z | — | 4/4 | 4094 | 461 | 663 | 635 | 663 | 663 |
| release4 | 20648/33684 | 6/7 | 4/5 | 05:01:30.469362Z | 05:01:35.469163Z | — | 5/5 | 4009 | 267 | 498 | 498 | 498 | 498 |
| release0 | 33684/20648 | 7/8 | 5/6 | 05:01:31.723544Z | 05:01:36.723344Z | — | 6/6 | 4719 | 1012 | 1181 | 1153 | 1153 | 1181 |
| release1 | 20648/33684 | 8/9 | 6/7 | 05:01:32.990245Z | 05:01:37.990044Z | — | 7/7 | 4573 | 809 | 1009 | 1009 | 1009 | 1009 |
| release2 | 33684/20648 | 9/10 | 7/8 | 05:01:34.215068Z | 05:01:39.214885Z | — | 8/8 | 4386 | 646 | 816 | 816 | 816 | 816 |
| release3 | 20648/33684 | 10/11 | 8/9 | 05:01:35.454152Z | 05:01:40.453993Z | — | 9/9 | 4215 | 439 | 607 | 607 | 607 | 608 |
| release4 | 33684/20648 | 11/12 | 9/10 | 05:01:36.670347Z | 05:01:41.670169Z | — | 10/10 | 4053 | 297 | 465 | 437 | 465 | 465 |
| release0 | 20648/33684 | 12/13 | 10/11 | 05:01:37.890895Z | 05:01:42.890716Z | — | 11/11 | 4763 | 1007 | 1175 | 1148 | 1175 | 1176 |
| release1 | 33684/20648 | 13/14 | 11/12 | 05:01:39.115678Z | 05:01:44.115526Z | — | 12/12 | 4590 | 834 | 1005 | 1005 | 1005 | 1005 |
| release2 | 20648/33684 | 14/15 | 12/13 | 05:01:40.341040Z | 05:01:45.340652Z | — | 13/13 | 4404 | 653 | 826 | 826 | 826 | 826 |
| release3 | 33684/20648 | 15/16 | 13/14 | 05:01:41.567314Z | 05:01:46.567155Z | — | 14/14 | 4211 | 472 | 643 | 643 | 643 | 643 |
| release4 | 20648/33684 | 16/17 | 14/15 | 05:01:42.803337Z | 05:01:47.803156Z | — | 15/15 | 4027 | 279 | 421 | 421 | 421 | 421 |
| release0 | 33684/20648 | 17/18 | 15/16 | 05:01:44.028534Z | 05:01:49.028347Z | — | 16/16 | 4788 | 1012 | 1220 | 1220 | 1220 | 1220 |
| release1 | 20648/33684 | 18/19 | 16/17 | 05:01:45.233177Z | 05:01:50.232891Z | — | 17/17 | 4544 | 833 | 1002 | 974 | 974 | 1002 |
| release2 | 33684/20648 | 19/20 | 17/18 | 05:01:46.500652Z | 05:01:51.500506Z | — | 18/18 | 4413 | 644 | 811 | 811 | 811 | 811 |
| release3 | 20648/33684 | 20/21 | 18/19 | 05:01:47.727270Z | 05:01:52.727105Z | — | 19/19 | 4243 | 452 | 621 | 593 | 593 | 621 |
| release4 | 33684/20648 | 21/22 | 19/20 | 05:01:48.926377Z | 05:01:53.926244Z | — | 20/20 | 4040 | 280 | 451 | 451 | 451 | 451 |
| release0 | 20648/33684 | 22/23 | 20/21 | 05:01:50.144840Z | 05:01:55.144632Z | — | 21/21 | 4764 | 1007 | 1146 | 1119 | 1146 | 1146 |
| release1 | 33684/20648 | 23/24 | 21/22 | 05:01:51.366620Z | 05:01:56.366368Z | — | 22/22 | 4617 | 827 | 965 | 965 | 965 | 965 |
| release2 | 20648/33684 | 24/25 | 22/23 | 05:01:52.564426Z | 05:01:57.564147Z | — | 23/23 | 4449 | 660 | 833 | 833 | 833 | 833 |
| release3 | 33684/20648 | 25/26 | 23/24 | 05:01:53.751112Z | 05:01:58.750692Z | — | 24/24 | 4217 | 450 | 589 | 589 | 589 | 589 |
| release4 | 20648/33684 | 26/27 | 24/25 | 05:01:54.977614Z | 05:01:59.977410Z | — | 25/25 | 4087 | 277 | 417 | 389 | 389 | 417 |
| release0 | 33684/20648 | 27/28 | 25/26 | 05:01:56.146885Z | 05:02:01.146732Z | — | 26/26 | 4806 | 1012 | 1153 | 1153 | 1153 | 1153 |
| release1 | 20648/33684 | 28/29 | 26/27 | 05:01:57.347695Z | 05:02:02.347253Z | — | 27/27 | 4622 | 827 | 938 | 938 | 938 | 938 |
| release2 | 33684/20648 | 29/30 | 27/28 | 05:01:58.526965Z | 05:02:03.526798Z | — | 28/28 | 4462 | 660 | 799 | 771 | 771 | 799 |
| release3 | 20648/33684 | 30/31 | 28/29 | 05:01:59.696485Z | 05:02:04.696321Z | — | 29/29 | 4241 | 457 | 599 | 599 | 599 | 599 |
| release4 | 33684/20648 | 31/32 | 29/30 | 05:02:00.900484Z | 05:02:05.900331Z | — | 30/30 | 4085 | 280 | 448 | 448 | 448 | 448 |
| original | 20648/33684 | 32/33 | 30/31 | 05:02:02.087813Z | 05:02:07.087660Z | — | 31/31 | 4742 | 5060 | 5200 | 5200 | 5200 | 5200 |
| duplicate | 33684/20648 | 33/34 | 31/32 | 05:02:07.387480Z | 05:02:12.387326Z | — | 31/31 | 4700 | 5055 | 5166 | 5166 | 5166 | 5166 |
| exclusion | 20648/33684 | 34/35 | 32/33 | 05:02:12.714971Z | 05:02:17.714816Z | — | 31/31 | 4728 | 5053 | 5192 | 5164 | 5164 | 5192 |
| witness | 33684/20648 | 35/36 | 33/34 | 05:02:18.018885Z | 05:02:23.018723Z | — | 32/32 | 4362 | 4705 | 4874 | 4846 | 4874 | 4874 |
| renewal | 20648/33684 | 36/37 | 34/35 | 05:02:23.354675Z | 05:02:28.353539Z | — | 33/33 | 3624 | 4036 | 4175 | 4175 | 4175 | 4175 |
| kill-after-mbdc_reader_plan | 30436/21836 | 2/3 | 0/1 | 05:02:36.837275Z | 05:02:41.836696Z | 0/0 | 1/1 | 4413 | 4499 | 4835 | 4835 | 4835 | 4835 |
| kill-before-mbdc_decision | 18500/21836 | 4/5 | 2/3 | 05:02:45.833636Z | 05:02:50.833094Z | 2/2 | 3/3 | 4838 | 4990 | 5129 | 5129 | 5129 | 5129 |
| kill-after-mbdc_decision | 7296/21836 | 6/7 | 4/5 | 05:02:54.558467Z | 05:02:59.558028Z | 4/4 | 5/5 | 4809 | 4959 | 5127 | 5098 | 5127 | 5127 |
| kill-before-admit_owned_mbdc | 32596/21836 | 8/9 | 6/7 | 05:03:03.072715Z | 05:03:08.072239Z | 6/6 | 7/7 | 4745 | 4901 | 5066 | 5039 | 5039 | 5066 |
| kill-sql-normalized_evidence | 31260/21836 | 10/11 | 8/9 | 05:03:11.643510Z | 05:03:16.643028Z | 9/8 | 9/9 | 4481 | 4645 | 4992 | 263 | 4762 | 4992 |
| kill-sql-mbdc_position | 16460/21836 | 12/13 | 10/11 | 05:03:20.729451Z | 05:03:25.729002Z | 11/10 | 11/11 | 4455 | 4669 | 4976 | 263 | 4781 | 4976 |
| kill-after-admit_owned_mbdc | 11604/21836 | 14/15 | 13/13 | 05:03:29.720339Z | 05:03:34.719816Z | 13/12 | 13/13 | 4701 | 4852 | 5157 | 51 | 4963 | 5157 |
| kill-before-proof | 23472/21836 | 16/17 | 15/15 | 05:03:39.210840Z | 05:03:44.210353Z | 15/14 | 15/15 | 4687 | 4828 | 5131 | 52 | 4938 | 5131 |
| kill-after-proof | 27020/21836 | 18/19 | 17/17 | 05:03:47.903874Z | 05:03:52.903405Z | 17/17 | 17/17 | 4686 | 4842 | 5149 | 51 | 51 | 5149 |
| kill-before-mbdc_reader_lease_at | 13220/21836 | 20/21 | 18/19 | 05:03:56.625035Z | 05:04:01.624364Z | 18/18 | 19/19 | 3918 | 4062 | 4199 | 4199 | 4199 | 4199 |
| kill-shutdown | 3332/21836 | 22/23 | 20/21 | 05:04:05.306316Z | 05:04:10.305808Z | 20/20 | 21/21 | 4715 | 4861 | 5028 | 5000 | 5000 | 5028 |
| kill-backlog | 28160/21836 | 24/25 | 23/38 | 05:04:13.894545Z | 05:04:18.893699Z | 23/22 | 38/38 | 4690 | 4862 | 5245 | 5709 | 5736 | 5737 |
| correction | 33312/29376 | 1/2 | 0/1 | 05:04:25.006440Z | 05:04:30.005668Z | — | 2/2 | 3782 | 4582 | 5743 | 5743 | 5743 | 5743 |
| F31 | 29376/33312 | 2/3 | 1/33 | 05:04:31.966376Z | 05:04:36.966181Z | — | 2/2 | 4826 | 1020 | 1518 | 2624 | 2624 | 2662 |
| F31 | 33312/29376 | 3/4 | 33/65 | 05:04:34.419327Z | 05:04:39.418857Z | — | 2/2 | 4552 | 1017 | 1639 | 2823 | 2823 | 2868 |
| F31 | 29376/33312 | 4/5 | 65/97 | 05:04:36.938178Z | 05:04:41.937929Z | — | 2/2 | 4139 | 1021 | 1436 | 2628 | 2628 | 2663 |
| F31 | 33312/29376 | 5/6 | 97/129 | 05:04:40.023764Z | 05:04:45.023387Z | — | 2/2 | 4481 | 1012 | 1484 | 2440 | 2440 | 2441 |

</details>

## Acceptance and outstanding gates

The exact 201-file regression snapshot was also used for the final **14 passing selector executions** across ten new projects, 13 distinct cases. The same FreshCapacity case runs in both modes. Three process cases, one relay/network, one mixed, two fresh, one V16 upgrade, one untracked clock, one broker/PG interruption, two other populated upgrades, one restart visibility and one news competition case. No failures, errors or skips in this set. This is separate from 591. Controls and intermediate results above are separate again.

**F31 · 03B-07 · original cause unproven.** Count confirmed first-correction copies at new offsets only, excluding the first successful correction, subsequent editions, generic duplicates, test setup, excluded records and retry attempts at the same coordinate.

| Mutually exclusive population | Copies |
|---|---:|
| Final enabled same-JVM supervisor | 96 |
| Final process transfers (4 × 32), network (73 plus one), mixed (50) | 252 |
| Earlier V16 process runs (128 each, including the completed correction case in the failed history run), relay (72 plus one) | 329 |
| Earlier V17 process comparison (128), relay (74), mixed probes (50 each, both completed before cancellation evaluation) | 302 |

There were 348 in the exact final snapshot and 979 in all listed runs. No unexplained UNQUALIFIED duplicate. The network response loss is visible in client counters and reconciled in PostgreSQL. Clock equality and failed ordering proof have their own ORDER_UNPROVEN cases. Keep them distinct from the historical reject. Continue to capture the original stage, receipt, authority, history disposition, both clock samples, retry class, generation and durable cursor on any recurrence. No generic retry of authorization failures. No inference of independent statistical trials.

**Decision.** The fixture-level fixes in 03B-04 and 03B-05 are verified within the tested scope. 03B-01/02/03/06/08 have direct isolated evidence with the limits below. The A17 and F31 historical triggers remain open. No observation of a stale commit, cursor rollback or lost authorized obligation in completed reconciliations. Finite tests cannot establish a universal safety bound.

* **03B remaining qualification.** Recheck whole-process suspension, precise wire and in-process boundaries, deployment credentials and TLS rotation, startup and recovery with the installed service topology, delayed metadata on the advertised endpoint, and sustained overload on the intended host. No per-stage causal attribution of the 833 ms maximum. No promise that mixed acquisition and serving can sustain a specified operating envelope. Repeat blocked or exhausted cases with the approved operating budgets. No automatic recovery of terminal failures.
* **03C can begin under separate authorization.** Preserve V17 and the recorded workload baselines. Qualify backup restoration, immutable historical visibility, retained prefixes, cursor floors, non-reused ownership generations and final recovery after database discontinuity. Restarts tested here use the same durable storage.
* **External gates.** S1 must provide enforceable stream identity and separate historical qualification. Provider pricing, fields, rights and availability stay with 04. The live use of all providers remains disabled. Lawful historical datasets, independent event counts and point-in-time learning start with 05 and later statistical qualification. No real-world prediction claim or deployment approval.

Post-verification audit found 23 distinct verifier labels plus one package label. No remaining containers, volumes, networks, images or temporary broker certificate directories matched those owners. Ignored private snapshots and generated logs remain outside Git.

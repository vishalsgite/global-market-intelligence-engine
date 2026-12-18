# Phase 4.4A operational readiness

Entry validated at `bb242c4636a7dfbc412fe6e6a94aebb5d4027b3a` under GMIE-4.3C-IR-001. This audit precedes implementation. It covers the application and configuration, acquisition and entitlement, fixture journal, context and reconstruction, consumer exchange, deployment and executable evidence.

| Boundary | Entry finding | Classification |
| --- | --- | --- |
| Default startup | Profiles validate infrastructure addresses. Spring creates only a dormant acquisition bean and no automatic connections. | Existing and verified at 4.3C |
| Lifecycle | Direct and scheduled acquisition, cutoff and shutdown exist in callable components. Spring has no operational scheduler or assessment wiring. | Implementation required |
| Real acquisition | Catalog/configuration and entitlement are explicitly synthetic at the operational boundary. No approved real route, production normalizer or enforcement of a real account budget. | Implementation required and external rights dependency |
| Durable storage | The UUID-guarded, role-separated PostgreSQL fixture supports atomic checkpoints, witnesses, expiry and replay. A real retention and production migration boundary is absent. | Existing fixture verified. Production implementation required |
| HTTP output | Recipient-scoped intelligence and deterministic in-process frame codec exist. Independent HTTP auth, schema validation and request bounds are absent. | Implementation required |
| MBDC | Pinned detached decoder accepts shape and synthetic authority. Delivery lane and live/replay provenance must be guarded before any runtime input. | Implementation required and external access dependency |
| QFAE | Released summary fixture port exists. NIFTY-first private shadow has no GMIE access grant. | External authority and live qualification required |
| Accounts and field rights | All eight real families remain disabled. Provider documentation and permitted scopes have been inventoried. Route-specific accounts and grants require independent evidence. | External authority dependency |
| Runtime verification | Previous coverage is offline and includes real PostgreSQL fixtures. Packaged restart, simultaneous owners and a measured workload remain to be exercised. | Implementation and verification required |
| Historical archives and prediction | Point-in-time contracts exist. Actual archive population, rights and measured predictive benefit are separate. | External dependency and empirical research dependency |

## Resumed qualification

Recovery verified that local and remote `main` were already at `7029fb469f355d42b63b45d7c5d72e023eaf515a`. The index and working tree were clean, including untracked paths. The saved log and 26 Surefire XML reports agreed on 501 passing tests, including 76 PostgreSQL cases. The packaged liveness and shutdown checks had completed. No GMIE application, build, or labeled fixture was active. The available evidence establishes that publication had finished before the interruption was reported. It does not establish an earlier network failure point.

Work resumed from the open engineering and verification items. The `prelive` profile now validates an exact, disabled Upstox global quote draft and reports readiness and remaining gates without credentials, outbound calls or shared infrastructure. The Spring fixture uses the accepted RBI and MoSPI structured mappers, an independently retained CPI expectation and point-in-time CPI surprise. Its fiscal, regulatory proposal and geopolitical documents exercise the existing event model. The provider and source authorities for these observations are invented. The consumer wire decoder rejects numbers and booleans in JSON string fields. A packaged example previously accepted an unquoted number because Jackson coerced it to text before checking the assessment identity.

The public OSV advisory API received only the Maven package names and versions of the 58 nested libraries in the recovered GMIE jar. The inventory matched archive bytes to the local Maven artifacts, including the nested Spring Boot jarmode tooling. OSV returned no matches for the submitted exact versions. [OSV batch API](https://google.github.io/osv.dev/post-v1-querybatch/).

A networkless inspection of the pinned Temurin image found Ubuntu 26.04 LTS and Temurin JRE 21.0.13.1+2. The Adoptium release identifies this JRE build as including its November security fixes. The Ubuntu OSV check returned 121 distinct records, including 15 Ubuntu Security Notices, across 23 of the 90 installed source-package versions. CVE records and notices can overlap. An OSV match establishes a package-level advisory, with application reachability and patch availability evaluated separately. The inventory fixture label `gmie.fixture=bffe291ff96a4e42b760353588315465` had zero remaining containers. [Ubuntu OSV source-package method](https://documentation.ubuntu.com/security/security-updates/osv/) · [Adoptium release](https://adoptium.net/news/2026/11/eclipse-temurin-8u514-110331-170211-210131-25051-27011-available).

The official `eclipse-temurin:21-jre` tag still resolved to the configured digest `sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b` at the time of the check. The pin is retained for isolated reproduction. A remediated, reproducible runtime image and renewed advisory checks are required for production readiness.

| Installed Ubuntu source package | Installed version | Published fixed version for the cited issue |
| --- | --- | --- |
| OpenSSL | `3.5.5-1ubuntu3.7` | `3.5.5-1ubuntu3.8`. [USN-9466-1](https://ubuntu.com/security/notices/USN-9466-1) |
| glibc | `2.43-2ubuntu2.7` | `2.43-2ubuntu2.8`. [USN-9730-1](https://ubuntu.com/security/notices/USN-9730-1) |
| curl | `8.18.0-1ubuntu2.8` | `8.18.0-1ubuntu2.9`. [CVE-2026-125700](https://ubuntu.com/security/CVE-2026-125700) |
| Wget | `1.25.0-2ubuntu4.4` | `1.25.0-2ubuntu4.5`. [USN-9811-1](https://ubuntu.com/security/notices/USN-9811-1) |
| shadow | `1:4.17.4-2ubuntu3` | `1:4.17.4-2ubuntu3.2`. [USN-9867-1](https://ubuntu.com/security/notices/USN-9867-1) |

## Resumption verification

The final command was `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2`. It ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` in 9 minutes and 3 seconds of Maven time. All 500 original baseline cases and the existing Phase 4.4A runtime case ran. The resumed work added three pre-live profile cases and one wire contract case and expanded the PostgreSQL-backed runtime assertions. The final run passed **505 tests, including 76 PostgreSQL cases**, with zero failures, errors and skips. The final focused run passed 16 tests with the same dispositions. Focused fixture label `1f50ff6541224821bcef32ecb36bf80a` and complete-run label `459409c1ce804c05a1bdb3d850e33602` each had zero remaining containers, networks and volumes.

| Scenario | Evidence |
| --- | --- |
| Controlled quote rehearsal and startup isolation | `PreLiveConfigurationTest` verifies independent liveness and acquisition readiness, exact disabled quote scope, zero attempts and zero credential resolver calls, no fixture access, profile exclusion and incompatible-scope rejection. |
| Application wire schema | `IntelligenceWireTest` retains the published payloads and rejects a numeric or boolean scalar in a string field. The encoded assessment identity and valid-decimal round trip remain stable. |
| Operational business trace | `VerificationRuntimeTest` decodes authenticated HTTP responses for both audiences. It verifies a CPI surprise of 0.3 percentage points with the expectation committed before the release, and the RBI policy-rate actual at 6.25% without a comparable expectation. It verifies a fiscal event, a regulatory proposal without a numerical effect, an international development, the two domestic context authorities and independent company and sector results. |
| Capacity, outage and history | The runtime case observes at least 50 instrument slots across bounded news requests for the declared 50-member fixture cohort, monitors the provider error and recovery, checks standby readiness, interrupts its own PostgreSQL fixture and reconstructs the earlier view after reopening. The case preserves prior withholding and withdrawal assertions. |

The final workload used two client workers and eight requests. It measured 0.15 requests/s and p50 12.424 s, p95 16.328 s, and p99 16.328 s. The client workload used 22.328 process CPU-seconds over 53.460 wall seconds, about 42% of one core. The JVM sampled 312,161,944 used heap bytes and 140 cumulative collections. The fixture PostgreSQL counters were 25,075 commits, 0 rollbacks, 428 blocks read, 6,556,001 hits and 0 temporary bytes. The stop-to-reachable database interval was 5.632 s. Feature assessment, quote journal and feature serialization measured 16.106 s, 180.355 ms and 0.471 ms at p95. This small, concurrent fixture sample measures the implemented stages. Sustained release bursts, long-history contention, prolonged recovery and live-provider timings remain unqualified.

## Business trace

| Business boundary | Standalone fixture path | Remaining production engineering or authority |
| --- | --- | --- |
| Global market and domestic context | Scheduled invented quote → accepted typed mapper → durable journal → time-aligned market context → HTTP. Independently witnessed synthetic MBDC accepted-stream quote and separately attested QFAE implied volatility join that context. | Authenticated upstream transport and approved data scope. No actual QFAE shadow read. |
| Indian economics, policy, inflation and economic surprise | The standalone scenario journals an invented GDP release, structured RBI policy-rate and MoSPI CPI releases and an independent CPI expectation. Qualified arithmetic and actual-only policy-rate evidence reach the consumer contract. | Real admitted sources, live normalizers and comparable expectation provenance remain required. |
| Government, regulatory, geopolitical and global macro | Independently attested invented fiscal, regulatory proposal and geopolitical evidence reach the consumer contract. These inputs exercise the structured event path. | Qualified real source material, verified field semantics and dataset-specific production routes remain open. |
| Effective constituent work, domestic/international context and sector sentiment | The installed scheduler plans a 50-member invented cohort. Company and international sector publisher evidence is independently attested and retained. Both consumer types read qualified projections. | Authorized publishers, multilingual and country coverage, full source retention and monitored availability. The existing relationship, syndicated/duplicate and contradiction behavior continues through baseline tests. |
| Novelty, correction, withdrawal and history | Exact journal versions and committed visibility govern earlier and later output. Current scope and entitlement are rechecked. | Complete multi-shape runtime burst verification and independently verified real incident/replay provenance. |
| Impact, freshness and overnight | Accepted context applies forecast-horizon and freshness rules. Existing test timelines cover intraday and overnight semantics. | This phase establishes no empirical performance or real historical population. |

## Runtime acceptance evidence

| Scenario | Executable evidence |
| --- | --- |
| Spring startup, validation, dependency readiness and safe default | `VerificationRuntimeTest` starts real loopback Spring contexts. The package probe exercises default liveness and shutdown with no network. Existing application tests exercise rejected profiles, provider settings and infrastructure descriptors. |
| Bounded scheduling and journal qualification | The runtime test waits for an admitted quote before reading a numeric global context row. It observes the independent effective-cohort news lane and reads persisted company and sector results. The two-consumer applications are represented only by HTTP clients. |
| Independent domestic context | The mixed feature frame includes invented NIFTY MBDC-shaped and independently attested QFAE-shaped evidence. `ContextAlignmentTest` admits the matching synthetic accepted-stream delivery and rejects equivalent replay and legacy shapes at the same boundary. |
| Mixed decision and disclosure | Both audience endpoints serialize and decode eligible frames. The runtime test rejects wrong-audience or absent credentials, unsupported targets, oversized requests and duplicate or unknown JSON fields. It confirms raw news text is absent. |
| Historical integrity | The scheduled fixture advances an original, correction and withdrawal. The current company frame returns a withdrawal and the prior feature frame is identical after journaling the later editions and restarting. A precommit cut exposes no future numeric evidence. |
| Provider and storage failure | An injected quote failure is followed by recovery and continued operation. A second runtime sees standby. The verifier stops only the separately labeled restart fixture, observes degradation, restarts it, resolves its dynamic loopback binding and reopens the application against retained evidence. |
| Cancellation and publication | Runtime shutdown cancels workers. The regression suite retains lifecycle, rights and outbox tests. Verification transport and source grants are fixture-scoped. The packaged default is tested without network and no provider or production Kafka calls are part of either run. |

The database restart test uses its own instance so a dynamically remapped host port cannot affect the other journal tests. The historical selector excludes fixture delivery plans that were not offered by the requested cutoff and accepts later revisions only once that exact edition is eligible at that cut.

## Executed regression

The final command was `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2`. The wrapper executed `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` and completed in 11 minutes of Maven time. All 500 baseline tests ran, plus one new PostgreSQL and Spring operational integration case. The 501 total included 76 PostgreSQL cases. There were zero failures, errors and skips. A focused run previously passed five cases, comprising four wire tests and the standalone operational case. The final run also exercised all 27 context cases, including the accepted-stream, replay and legacy tests.

The full run used PostgreSQL 16.16, fsync and synchronous commit enabled, and three isolated loopback bindings, one each on ports 51612, 51636 and 51637. The recorded outage-to-reachable window was 4.589 s. After restart, the application reopened the same qualified instance and reproduced the earlier view. Exact label `gmie.fixture=9065757cf5df440b880e05a74d898dd8` had zero remaining containers, networks and volumes.

## Operational performance

The focused Spring run on Java 21.0.9 and PostgreSQL 16.16 used two client workers and eight repeat feature requests while the 50-member synthetic fixture scheduler was enabled. Client latency was 15.303 s p50 and 20.605 s p95/p99, at 0.12 requests/s. The process used 22.109 CPU-seconds during the 64.102-second client workload, about 34% of one core. Used JVM heap was 75,093,680 bytes at the sample and the JVM had recorded 102 collections. Those process figures include the test client and embedded server. The restart check took 2.58 s from just before stop to the reachable PostgreSQL service. This interval excludes reopening the Spring application and reading historical output.

Focus-run Micrometer histogram estimates for the same fixture are in seconds. Long-lived cumulative database counters were 20,267 commits, 0 rollbacks, 428 blocks read, 5,319,047 hits and 0 temporary bytes in its dedicated database at the measurement. The separate rollback regression cases do not use this database.

| Stage | p50 | p95 | p99 |
| --- | ---: | ---: | ---: |
| Synthetic global quote parsing | 0.000385 | 0.001958 | 0.001958 |
| Synthetic global quote normalization | 0.000242 | 0.001438 | 0.001438 |
| Global quote journal operation | 0.2265 | 0.3272 | 0.3272 |
| Feature assessment | 15.032 | 20.938 | 20.938 |

The final full-run sample recorded 9.429 s p50 and 11.208 s p95/p99 at 0.20 requests/s. It used 16.922 process CPU-seconds over 39.978 workload-seconds, about 42% of one core, and sampled 175,618,424 bytes of used heap with 211 JVM collections recorded since the full test process started. At measurement, PostgreSQL showed 19,897 commits, 0 rollbacks, 428 blocks read, 5,284,857 hits and 0 temporary bytes. Global quote transport, parsing and normalization measured 0.104 ms, 0.582 ms and 0.336 ms at p95. Journal, assessment and serialization measured 155.189 ms, 10.737 s and 0.236 ms at p95. These are fixture observations with a small sample.

The first full run completed all 500 baseline tests, then one concurrent HTTP request hit the new verifier's 40-second client deadline. A slower second run exposed two pre-existing fixture timing assumptions and a new test that selected its initial company view after a later edition. The verifier keeps the eight requests, two workers and response assertions, and extends only the test measurement deadline. The storage growth test now takes its cut from PostgreSQL after the batches commit. The expiry test clears already-expired prior cases before deliberately expiring its own dataset. The consumer replay case uses initial journal visibility to select the original company and sector view, even when startup takes long enough for later editions to be admitted. The final run allows two CPUs per isolated PostgreSQL fixture. These samples show that historical assessment dominates latency. The samples do not establish capacity for concurrent live demand, sustained database contention, long-history replay, large correction bursts or real-provider latency. Some stage sample counts and timeout distributions are too small for a reliable tail estimate.

## Package and isolation checks

`powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.4a-package.ps1 -Advisories` built the published Dockerfile using the pinned cached base. The application ran as UID/GID `10001:10001`, returned HTTP 200 from its liveness probe with Docker network mode `none`, and shut down on SIGTERM with the expected exit status 143. Exact label `gmie.fixture=76fa7458afe54183b2fed2f5850f8226` had zero remaining containers and images. The first package attempt found a Windows quoting error in cleanup, which was fixed. That label also had zero remaining resources after recovery. Both `docker compose --profile app config --quiet` and `docker compose --profile standalone config --quiet` passed without deployment.

Byte-for-byte comparison against the accepted Git revision matched both Flyway migrations. SHA-256 is `3b961c048c69241da642675e58c58a82798f3f640057a9967258745c8f298fa1` for V1 and `f5298d3151c5bac69e84e397f1411dec324ac852e03491d3b08627e87364020f` for V2.

The packaged jar contains Spring Boot 4.1.3, Spring Web 7.0.11, Tomcat 11.0.30, Jackson Databind 3.1.8, PostgreSQL JDBC 42.7.14, Flyway 12.4.0 and Micrometer 1.17.3. Docker Scout 1.28.0 required Docker authentication for its advisory check and exited 1. A full package advisory scan remains unverified. The upstream and provider reviews used documentation and synthetic fixtures, with zero actual provider requests and no production publication.

## Readiness decisions

| Area | Decision |
| --- | --- |
| Business functionality | Accepted research and interpretation engines remain reachable through the scoped fixture paths. A live source for each business capability and a full operational route inventory remain open. |
| Spring runtime | Isolated verification lifecycle implemented. Default acquisition is dormant. Neither downstream application is required. |
| Acquisition | Quote and recent-news fixture schedules are connected. The pre-live profile rehearses disabled quote configuration. Route grants, approved real normalizers and authenticated transport remain gated. |
| Durable storage | Fixture persistence and restart are exercised against PostgreSQL. Production schema, migration ownership and real retention are open. |
| Upstream | The accepted MBDC delivery class and independently attested QFAE shape are exercised. Actual authenticated interfaces and QFAE shadow access are unqualified. |
| Downstream | Both recipient scopes are accessible on loopback using versioned synthetic envelopes. Production recipient transport and identity infrastructure are open. |
| Security | Fixture token isolation, wire schema and data minimization are covered. Maven package versions were checked against OSV. Production trust, rotation and revocation remain open. The pinned base has Ubuntu advisory matches and requires remediation before operational exposure. |
| Recovery and performance | Isolated PostgreSQL loss, restart and owner exclusion are exercised. Production performance, account fencing and prolonged outage recovery remain unqualified. |
| Docker | Safe default image and isolated deployment configuration have their own evidence below. |
| Accounts and rights | No real route is approved. Route-by-route account and lawful use dependencies are in the owner handover. |
| Historical population | The historical research contract remains fixture-qualified. Actual access, archive and retention prerequisites remain open. |
| Empirical effectiveness | No real predictive qualification. |
| Controlled live testing | Ineligible until the remaining engineering, entitlement and independent review gates are satisfied. |

## Deployment boundary and engineering verdict

**PRE-LIVE ENGINEERING NOT READY — SPECIFIC REMAINING IMPLEMENTATION REQUIRED.**

The operating verification profile proves the Spring wiring, single synthetic acquisition owner, fixture journal and HTTP contracts. It deliberately retains the synthetic evidence and storage fences. A separate real-purpose, least-privilege storage repository and migrations, enforceable route grants and owner-approved activation, managed provider secret binding, production normalizers and transport authority, durable acquisition ownership for real account scope, and non-loopback production recipient authentication remain implementation work. End-to-end hardening and capacity testing over a representative release, revision and history workload remain open. Provider rights, real data availability, account setup and empirical performance remain separate.

The Spring and Apache notices provide targeted version evidence. The resumed Maven and Ubuntu inventory checks add package-level advisory evidence. A complete vulnerability disposition and a remediated production image remain engineering prerequisites. [Spring Boot advisory](https://spring.io/security/cve-2026-59378/), [Apache Tomcat 11 advisories](https://tomcat.apache.org/security-11), [pgJDBC advisories](https://pgjdbc.github.io/pgjdbcdocs/security/).

See the [standalone architecture](../architecture/lld/standalone-verification.md) and [owner handover](../operations/phase-4.4b-handover.md).

## Changed files

All changes belong to GMIE. No upstream or downstream service, provider account, shared deployment or production publication was modified.

- `.env.example`
- `CHANGELOG.md`
- `compose.yaml`
- `docs/architecture/lld/standalone-verification.md`
- `docs/contracts/integration.md`
- `docs/contracts/phase-4.3c-consumers.md`
- `docs/contracts/schemas/verification-constituents-request-v1.json`
- `docs/contracts/schemas/verification-features-request-v1.json`
- `docs/data-providers/adapter-readiness.md`
- `docs/operations/configuration.md`
- `docs/operations/phase-4.4b-handover.md`
- `docs/operations/runbook.md`
- `docs/requirements/requirements.md`
- `docs/roadmap/phases.md`
- `docs/status/phase-4.4a.md`
- `docs/testing/verification.md`
- `scripts/verify-phase-4.1d.ps1`
- `scripts/verify-phase-4.4a-package.ps1`
- `src/main/java/com/zerored/gmie/acquisition/OperationalIngestion.java`
- `src/main/java/com/zerored/gmie/acquisition/ProviderAcquisition.java`
- `src/main/java/com/zerored/gmie/consumer/ConsumerExchange.java`
- `src/main/java/com/zerored/gmie/integration/IntelligenceWire.java`
- `src/main/java/com/zerored/gmie/integration/MbdcInput.java`
- `src/main/java/com/zerored/gmie/storage/FixtureDatabase.java`
- `src/main/java/com/zerored/gmie/verification/VerificationConfiguration.java`
- `src/main/java/com/zerored/gmie/verification/VerificationController.java`
- `src/main/java/com/zerored/gmie/verification/VerificationNews.java`
- `src/main/java/com/zerored/gmie/verification/VerificationRights.java`
- `src/main/java/com/zerored/gmie/verification/VerificationScenario.java`
- `src/main/java/com/zerored/gmie/verification/VerificationSettings.java`
- `src/main/resources/application-verification.yml`
- `src/test/java/com/zerored/gmie/ContextAlignmentTest.java`
- `src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java`
- `src/test/java/com/zerored/gmie/verification/VerificationRuntimeTest.java`

The final packaged jar passed `scripts/verify-phase-4.4a-package.ps1` in default mode and with `-PreLive`. Both ran as UID/GID 10001:10001 with Docker network mode `none`. Both returned HTTP 200 from liveness and terminated on SIGTERM. The pre-live profile separately returned HTTP 503 from readiness. Exact labels `c1de6a649c76493eb31496e942a6a751` and `c507b3aece8146e7a8622036792a0812` each had zero remaining resources. Both Compose profiles rendered using the placeholder environment file, and the byte comparisons against the original accepted revision matched both migrations. No upstream or downstream service was changed. Real-provider requests and production publications were zero.

### Resumption changes

This follow-up kept the published Phase 4.4A commit in history. Its exact changed files follow.

- `CHANGELOG.md`
- `docs/architecture/lld/standalone-verification.md`
- `docs/data-providers/adapter-readiness.md`
- `docs/operations/configuration.md`
- `docs/operations/phase-4.4b-handover.md`
- `docs/operations/runbook.md`
- `docs/roadmap/phases.md`
- `docs/status/phase-4.4a.md`
- `docs/testing/verification.md`
- `scripts/verify-phase-4.4a-package.ps1`
- `src/main/java/com/zerored/gmie/GmieApplication.java`
- `src/main/java/com/zerored/gmie/acquisition/ProviderRequest.java`
- `src/main/java/com/zerored/gmie/config/FoundationSettings.java`
- `src/main/java/com/zerored/gmie/config/GmieProperties.java`
- `src/main/java/com/zerored/gmie/integration/IntelligenceWire.java`
- `src/main/java/com/zerored/gmie/prelive/PreLiveConfiguration.java`
- `src/main/java/com/zerored/gmie/verification/VerificationConfiguration.java`
- `src/main/java/com/zerored/gmie/verification/VerificationController.java`
- `src/main/java/com/zerored/gmie/verification/VerificationEconomics.java`
- `src/main/java/com/zerored/gmie/verification/VerificationScenario.java`
- `src/main/resources/application-prelive.yml`
- `src/test/java/com/zerored/gmie/integration/IntelligenceWireTest.java`
- `src/test/java/com/zerored/gmie/prelive/PreLiveConfigurationTest.java`
- `src/test/java/com/zerored/gmie/verification/VerificationRuntimeTest.java`

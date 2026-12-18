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

## Business trace

| Business boundary | Standalone fixture path | Remaining production engineering or authority |
| --- | --- | --- |
| Global market and domestic context | Scheduled invented quote → accepted typed mapper → durable journal → time-aligned market context → HTTP. Independently witnessed synthetic MBDC accepted-stream quote and separately attested QFAE implied volatility join that context. | Authenticated upstream transport and approved data scope. No actual QFAE shadow read. |
| Indian economics, policy, inflation and economic surprise | The standalone scenario journals an invented GDP release and projects it as a qualified event. Existing offline and PostgreSQL suites exercise RBI MPC, MoSPI CPI and surprise arithmetic through their scoped accepted mappers. | Real admitted source, live normalizer and retained comparable expectation provenance. No operating RBI/MoSPI/surprise schedule in this profile. |
| Government, regulatory, geopolitical and global macro | Accepted discovery and event models remain available in the existing contracts. These categories are outside the deployed fixture scenario. | Qualified source material, field semantics and a complete runtime route for each dataset. |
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
| Acquisition | Quote and recent-news fixture schedules are connected. Real route configuration, route grants, approved production normalizers and authenticated transport remain gated. |
| Durable storage | Fixture persistence and restart are exercised against PostgreSQL. Production schema, migration ownership and real retention are open. |
| Upstream | The accepted MBDC delivery class and independently attested QFAE shape are exercised. Actual authenticated interfaces and QFAE shadow access are unqualified. |
| Downstream | Both recipient scopes are accessible on loopback using versioned synthetic envelopes. Production recipient transport and identity infrastructure are open. |
| Security | Fixture token isolation and data minimization are covered. Production trust, rotation and revocation controls and complete advisory triage are open. |
| Recovery and performance | Isolated PostgreSQL loss, restart and owner exclusion are exercised. Production performance, account fencing and prolonged outage recovery remain unqualified. |
| Docker | Safe default image and isolated deployment configuration have their own evidence below. |
| Accounts and rights | No real route is approved. Route-by-route account and lawful use dependencies are in the owner handover. |
| Historical population | The historical research contract remains fixture-qualified. Actual access, archive and retention prerequisites remain open. |
| Empirical effectiveness | No real predictive qualification. |
| Controlled live testing | Ineligible until the remaining engineering, entitlement and independent review gates are satisfied. |

## Deployment boundary and engineering verdict

**PRE-LIVE ENGINEERING NOT READY — SPECIFIC REMAINING IMPLEMENTATION REQUIRED.**

The operating verification profile proves the Spring wiring, single synthetic acquisition owner, fixture journal and HTTP contracts. It deliberately retains the synthetic evidence and storage fences. A separate real-purpose, least-privilege storage repository and migrations, enforceable route grants and owner-approved activation, managed provider secret binding, production normalizers and transport authority, durable acquisition ownership for real account scope, and non-loopback production recipient authentication remain implementation work. End-to-end hardening and capacity testing over a representative release, revision and history workload remain open. Provider rights, real data availability, account setup and empirical performance remain separate.

The reviewed published Spring and Apache advisories provide targeted version evidence. They do not establish an exhaustive dependency or image vulnerability scan. This phase does not claim an exhaustive vulnerability disposition. [Spring Boot advisory](https://spring.io/security/cve-2026-59378/), [Apache Tomcat 11 advisories](https://tomcat.apache.org/security-11), [pgJDBC advisories](https://pgjdbc.github.io/pgjdbcdocs/security/).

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

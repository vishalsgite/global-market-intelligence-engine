# Phase 4.0A execution record

This preserves the initial execution evidence. The [4.0A-R record](phase-4.0a-r.md) provides the current verification status.

Executed 2026-12-16 from `C:\Users\vshls\Downloads\global-market-intelligence-engine`. The isolated project is Zerored Service 4, version 0.1.0-SNAPSHOT. A local Git repository on branch `main` has no commits or remote. Source integration, wire contracts, data collection and research execution are deferred. See the [requirements trace](../requirements/requirements.md), [provider registry](../data-providers/registry.md), [ADR](../architecture/adr/decisions.md) and [roadmap](../roadmap/phases.md).

| Classification | Command or review | Observed outcome |
| --- | --- | --- |
| PASS | Downloads inventory, `git status --short`, Docker inventory and Windows listener/exclusion checks | No GMIE or equivalent found. The `zero-red` project identified itself as market-data-service; S1 and S2 working trees returned no status entries on final checks. S1 HEAD was `f103186d8121160a5946eadc8dd2f1477dc79972` before and after. No S1Ã¢â‚¬â€œS3 workspace writes or use of S1's environment file. |
| PASS | `java -version`, `mvn -v`, `mvn -B -ntp verify` | Oracle 21.0.9, Maven 3.9.12; compiled with release 21. `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0`. `BUILD SUCCESS`. Repackaged `target/gmie.jar`. |
| PASS | `mvn -B -ntp dependency:tree` with JUnit/Jakarta filters | JUnit Jupiter 5.14.4, JUnit Platform 1.14.4, Jakarta Validation 3.1.1. `BUILD SUCCESS`. Packaged dependencies checked with `jar tf target/gmie.jar`. |
| PASS | `java -jar target/gmie.jar --spring.profiles.active=local` and Actuator requests | Windows startup under Java 21.0.9; health `UP`; JVM metric present. Boot JSON console logs observed. Profile tests also validated shared properties using reserved dummy hosts, missing property rejection, NIFTY-only scope and disabled providers. |
| PASS | `docker compose config --quiet`, `docker compose --profile standalone config --quiet`, and service listing | Both resolved successfully. Unprofiled listing empty; standalone listing `kafka` and `postgres`. Final default project name is `gmie-local`. |
| PASS | `docker compose --profile standalone up -d --wait --wait-timeout 85` under verification project `gmie` | Both healthy; loopback bindings 19084 and 15484 succeeded. SQL `select current_database(), current_user;` returned `gmie\|gmie`. PostgreSQL 16.15. Kafka topic listing exited successfully and was empty. Kafka CLI returned 3.9.0. No existing-platform service was stopped. |
| PASS | `docker build --check .`, `docker build --tag gmie:phase-4.0a .`, `docker run ... --spring.profiles.active=local` | Build check reported `Check complete, no warnings found.` Built and ran on Temurin 21.0.13.1. Health/readiness HTTP 200 and `UP`; Prometheus HTTP 200 with `jvm_memory_used_bytes`; runtime UID 10001. Docker emitted a transient pipe message before the successful checks. |
| PASS | Mermaid CLI 12.2.0, `mmdc -i docs/architecture/hld/design.md -o target/architecture-rendered.md` | One chart found and rendered to SVG with local Chrome. |
| PASS | Source/configuration inspection and `git check-ignore .env .env.local config/private/sample.txt target/gmie.jar` | Sensitive file paths and artifacts ignored. The example environment file has variable names with blank values. Only the Actuator operational surface and configuration code exist. A local script checked all 38 project files and validated relative Markdown links and anchors, whitespace and the blank environment placeholders. |
| BLOCKED | Authenticated Upstox and FRED checks | Upstox token unavailable and FRED account/key unavailable. Official documents reviewed; no accounts created and no requests made using provider credentials. |
| BLOCKED | Final repeat Docker container inventory | The daemon returned HTTP 500 for two post-stop filtered list requests. Successful startup, health and stop outputs were captured earlier. Final TCP inspection showed the selected host ports free. |
| BLOCKED | NSE automated collection | Website terms prohibit systematic collection. A qualified acquisition and use agreement remains open. |
| NOT RUN | HTTP runtime checks for the other providers and shared infrastructure connectivity | Source rights and integration contracts remain to be verified. Some public feed bodies could not be opened with the web research tool; see provider records. |
| DEFERRED | Historical data research, latency benchmarks, empirical evaluation and deployment qualification | Methodology, prerequisites and roadmap recorded. |
| NOT IN SCOPE | Provider adapters, ingestion, business tables, Kafka business publishers and consumers, live risk, financial algorithms and order placement | Application contains only entry point and configuration classes. |

The first Maven run caught a test context interface that could not be used in try-with-resources. It was corrected to close the configurable application context, then the full verification passed. The app container was stopped after the smoke test. The `gmie` verification broker and database were stopped with their isolated volumes retained; use default project `gmie-local` for new owner-managed volumes and credentials. The Docker runtime app was exercised separately from the two infrastructure containers because the app has no broker or database clients. This evidence does not establish populated-data correctness or shared-platform compatibility.

## Resolved dev image digests

| Image | Resolved SHA-256 |
| --- | --- |
| `apache/kafka:3.9.0` | `fbc7d7c428e3755cf36518d4976596002477e4c052d1f80b5b9eafd06d0fff2f` |
| `postgres:16-alpine` | `aa6cb33cf4c19c765cefcf48d96176258800870a9a1e930ad126200f9d825139` |
| `eclipse-temurin:21-jre` | `29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b` |

## Open decisions and handoff

The owner must authorize 4.0B. Begin with blocked and unresolved claims in the provider records, including usage rights and cost, unsupported market/product identities, actual publication timing, archive coverage and direct official geopolitical and U.S. policy evidence gaps. Qualify credentials only when available through owner-controlled processes. Confirm authorization with the service owners for S1/S2 scoped summaries, S3 control and fallback, S7 urgent evidence and S8 evaluation workflows. Measure shared cluster versions and negotiate namespaces, security, schemas and caps before wiring any connection. Complete field-level qualification and representative real fixtures before implementing source clients. The approved source scope and active instrument scope remain fixed for this phase.

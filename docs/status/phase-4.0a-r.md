# Phase 4.0A-R foundation verification

## Defect register and remediation plan

Baseline reproductions on 2026-12-16 used the unmodified executable jar in non-web mode. Exit zero in these probes meant the application context initialized.

| ID | Severity and component | Reproduction and cause | Risk, change and verification plan |
| --- | --- | --- | --- |
| R-01 | P1, Spring profile isolation | `--spring.profiles.active=integration,local` started. `--spring.profiles.active=integration --gmie.infrastructure.mode=FOUNDATION` also started with missing endpoints. Profile overlays and the separately bindable mode were independent. | Later shared startup could silently select development or skip shared prerequisites. Reject both profiles in either order and reject mismatch between selected profile and bound mode. Test valid and invalid selections. |
| R-02 | P1, infrastructure descriptor validation | Integration with broker `bad` and URL `jdbc:postgresql://?` started when required fields were present. Only nonblank and prefix checks were applied. | Invalid targets passed readiness. Validate inert host and port descriptors and explicit database names with no embedded user info or parameters. Retest malformed and valid multi-host descriptors. |
| R-03 | P2, Docker build reproducibility | Dockerfile and Compose used mutable tags. Digests were only observed in prior evidence. | Rebuilding may resolve different contents. Treat dependency/image pinning and patch review as a bounded deployment follow-up when a Docker engine can independently verify the resulting image set. |
| R-04 | P2, local Docker engine | Read-only API requests for version, container, network and volume lists returned HTTP 500 over the Desktop Linux pipe. | Current runtime and actual disk placement cannot be inferred from rendered Compose or historical evidence. Record exact evidence and await a healthy isolated Docker engine, without restarting the shared daemon. |
| R-05 | P3, upstream handbook numbering | QFAE onboarding, AGENTS and HLD assign forecasting to S4. | Readers may design the wrong producer or consumer. Record exact references and current responsibility mapping in GMIE. Defer changes to each upstream owner. |


## Repository baseline

| Repository or state | Baseline and final disposition |
| --- | --- |
| MBDC local | `C:\Users\vshls\Downloads\market-data-service\market-data-service`, clean `main` at `f103186d8121160a5946eadc8dd2f1477dc79972`. Configured `origin` matched the requested GitHub repository and advertised main matched local. |
| QFAE local | `C:\Users\vshls\Downloads\market-analytics-service\market-analytics-service`, clean `main` started at `3093f68e9c18e4f85d84df1fac20806143c1a348` and finished at independently advanced `0cc8331c322250f55a03aba842838070eab1f9d5`. GMIE made no changes to this checkout. Configured `origin` matched the requested GitHub repository. |
| QFAE latest advertised | `0cc8331c322250f55a03aba842838070eab1f9d5` was read from an isolated GitHub snapshot under ignored `target/qfae-review`. The diff from local main was four documentation files. GMIE used no write operations on the original checkout. |
| GMIE | Working directory and Git root `C:\Users\vshls\Downloads\global-market-intelligence-engine`. Unborn `main`, zero tracked entries and 38 untracked project files before review. No remote. Ignored IDE state and generated outputs stayed out of the review. Baseline inspection included hashes of the 38 source and documentation files. |
| GMIE final | Unborn `main`, 39 review files untracked, no remote or publication. Initial commit is conditional on all applicable checks passing. Independent Docker verification and broad vulnerability scanning remain incomplete. |
| Toolchain | Oracle Java 21.0.9, Maven 3.9.12, Docker CLI 29.9.3, Compose v5.7.0, Windows x64. No Maven Wrapper. Docker Desktop selected Linux context. |

## Previous claims reconciled

| 4.0A claim | 4.0A-R result and discrepancy |
| --- | --- |
| 38 project files and isolated Git | Verified against baseline inventory and unborn main. No changed upstream working trees. |
| Java 21, Boot 4.1.3 and Maven | Verified with actual resolution, compilation, jar packaging and host execution. |
| Six passing tests | Reproduced. Three baseline configuration defects remained outside the original coverage. |
| Local and shared profiles; validated configuration | Verified bindings, then corrected mixed-profile acceptance, mode override bypass and malformed descriptors. Shared binding has no connection side effects. |
| Health, readiness and metrics | Executed hosted app and embedded HTTP tests. Probe scope is application lifecycle. Provider, data and downstream health are deferred. |
| Kafka 3.9.0 and PostgreSQL 16.15; loopback-bound local services | Kafka 3.9.0 and PostgreSQL 16 Alpine declarations and loopback binding verified by resolved Compose. PostgreSQL 16.15 was a previous mutable-tag runtime result. Running versions and actual stores could not be reverified. |
| Docker application and UID 10001 | Copy-only context, Dockerfile UID/GID and exec command verified by inspection. The Docker Linux API blocked build and runtime verification. |
| Providers disabled; no upstream clients or business logic | Verified main sources, packaged dependencies and negative configuration tests. No credentials requested or read, no source requests or Service 1/2 application calls performed. |

## Remediation and outstanding items

- **R-01 resolved** in `GmieApplication.java:20–37`. Spring's pre-instantiation guard rejects mixed profiles and mode overrides. Final tests exercise both profile orders and a shared profile attempting to bypass required endpoints.
- **R-02 resolved** in `GmieProperties.java:49–88`. Shared and standalone descriptors get syntactic host, port and explicit database validation with no credentials or parameters. Tests cover invalid port, absent database and query parameters; valid multi-host and IPv6 values bind. Connectivity, database ownership and server configuration still require future platform validation.
- **R-03 deferred**. Reproducibility remains limited by mutable tags. Verify and pin patched images on an isolated Docker engine. The [technology review](../architecture/adr/decisions.md#40a-r-technology-and-infrastructure-compatibility-review) identifies material broker advisories for Kafka 3.9.0 as a local operational concern and a gate before wider use.
- **R-04 blocked**. `docker version`, `docker ps -a`, `docker network ls` and `docker volume ls` returned HTTP 500 on the Docker Desktop Linux pipe. `docker build --check .` returned HTTP 500 at `/_ping`. Desktop/backend processes were visible. The newer QFAE tracker also records the unreachable backend and preservation gate. No reset, restart or container operation was attempted in this phase. Actual resource ownership, container filesystem, startup/readiness, graceful stop and persistence paths require a working isolated engine.
- **R-05 deferred upstream**. The [alignment report](../contracts/integration.md#deferred-upstream-documentation-alignment) records QFAE's old service numbering and MBDC's stale contract examples. GMIE uses the current responsibilities.
- **R-06 blocked, P2 scan coverage**. Docker Scout is installed, but automatic approval review rejected `docker scout cves` against the private jar because it could send artifact-derived data to an external service. The command did not execute. No dedicated local scanner was available. Offline dependency inventory and public advisory review completed. A fuller scanner result requires a local scanner or separate authorization for artifact-metadata egress.

## Commands and evidence

| Check | Outcome and evidence |
| --- | --- |
| `mvn clean verify`, baseline | Started `10:28:25.9767232+05:30`, finished `10:28:47.0164487+05:30`. Discovered/executed/passed 6/6/6, zero failures, errors or skips; `BUILD SUCCESS`. Ignored root log `4.0a-r-baseline.log`. |
| Baseline jar probes using `--spring.main.web-application-type=none` | The overlapping profile, malformed descriptor and mode bypass each exited zero before fixes. Ignored root logs `4.0a-r-config-before-1.log` through `-3.log`. |
| `mvn -B -ntp dependency:tree -Dverbose -DoutputFile=4.0a-r-dependencies.log` | `BUILD SUCCESS`. No conflicting versions in the report. Boot Jackson 3.1.8, Tomcat 11.0.27, Jakarta Validation 3.1.1 and JUnit 5.14.4 corroborated. No Spring Kafka, Kafka client, JDBC driver or Flyway. |
| `mvn clean verify`, final | Started `10:33:49.6826936+05:30`, finished `10:34:05.8406869+05:30`. Discovered/executed/passed 9/9/9, zero failures, errors or skips; `BUILD SUCCESS`. No Maven warning lines in the summary. Spring's expected negative-test warnings/errors are visible in `4.0a-r-final.log`. Surefire XML and text under `target/surefire-reports` contain final methods and counts. |
| `java -jar target/gmie.jar --spring.main.web-application-type=none` and Windows host smoke with `--spring.profiles.active=local --server.port=28084` | Baseline profile exited zero without credentials. Host app listened at 127.0.0.1:28084. Health, liveness and readiness returned UP; Prometheus HTTP 200. Application logged JSON. The owned Windows process was stopped and the port released. A separate packaged launch with the default port returned HTTP 200 and health UP at 127.0.0.1:18084 (4.0a-r-default-port.log). Embedded Tomcat logged graceful shutdown complete on context close. In-flight draining and container SIGTERM remain unverified. |
| `docker compose config --quiet` and `docker compose --profile standalone config --quiet` | Exit zero for both. Filtered model inspection showed no default services, standalone Kafka on 127.0.0.1:19084 and PostgreSQL on 127.0.0.1:15484, KRaft 29093 and internal Kafka 29092. App file default is 127.0.0.1:18084. The selected ports were not occupied during inventory. Password presence was false; no real or test credentials were generated. |
| `docker build --check .` | Blocked by Docker Desktop Linux API HTTP 500 at `/_ping`. Exact error recorded in `4.0a-r-docker-build.log`. No Docker infrastructure was started. |

## Readiness and private review

Code, host runtime, Compose static validation and cross-service source review are complete. Docker runtime, production-like security assurance and private publication remain open. Keep the working tree local and preserve the ignored review snapshot and logs. After a healthy isolated Docker runtime passes the applicable checks, inspect the source diff and staged allowlist, then make the initial commit. Keep the owner-approved private remote separate from upstream origins.

For external review, have the owner create an empty **private** GitHub repository and confirm the intended audience and repository visibility. Connect it using the exact URL from that repository:

```powershell
git remote add origin <owner-approved-private-repository-url>
git remote -v
```

Push `main` only after the initial commit, explicit publication approval and verification of the remote and staging boundaries. Grant the reviewer read access through the owner-approved mechanism. The current workspace is available locally for inspection. It is not available to an external reviewer through a Git remote. [Phase 4.0B entry criteria](../roadmap/phases.md#40b-entry-criteria)

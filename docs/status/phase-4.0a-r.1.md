
# Phase 4.0A-R.1 foundation closure

**Disposition.** The local GMIE foundation meets the closure criteria. Independent reviewer access and authorization for Phase 4.0B remain pending. The security review has defined scope and residual limitations. GMIE still has no Kafka or PostgreSQL application clients, provider adapters or market intelligence processing.

## Starting state and safety

GMIE at `C:\Users\vshls\Downloads\global-market-intelligence-engine` started on unborn `main` with 39 untracked project files, zero tracked files and no remote. The inventory matched the 4.0A-R deliverable list, and prior logs and both P1 fixes were present. The only changes in this phase were in GMIE. MBDC and QFAE remained read-only. Their active work and the running `nifty-f4-20261216-01` resources were left alone. No upstream connection, provider access, credentials from the attached environment file or external market payloads were used.

## Findings and remediation

| ID | Prior status | Current evidence and disposition |
| --- | --- | --- |
| R-01 | Resolved | **Resolved.** Final regression retained rejection of overlapping profiles and an inconsistent mode override. |
| R-02 | Resolved | **Resolved.** Final regression retained malformed endpoint rejection and valid shared descriptor binding. |
| R-03 | Deferred | **Resolved for reviewed local images.** Registry indexes pinned, Apache Kafka 4.3.2 and PostgreSQL 16.16 tested, and Temurin 21.0.13.1+2 verified in the built application. Also updated embedded Tomcat to 11.0.30 as a same-line security patch and verified all three resolved embedded modules. [Decision and digests](../architecture/adr/decisions.md#adr-005-pin-the-standalone-images-and-patch-embedded-tomcat) |
| R-04 | Blocked | **Resolved for this run.** Docker CLI and server responded. The historical HTTP 500 was consistent with the documented Desktop Linux backend outage. Its low-level cause was not independently established in this phase. |
| R-05 | Deferred | **Deferred upstream.** GMIE numbering and ownership remain documented. |
| R-06 | Blocked | **Limitations documented.** No approved local scanner installed. Targeted public advisory review and local dependency, image and repository inspection were completed. Full scan remains outstanding and its residual risk is available for owner review. [Security disposition](../../SECURITY.md#40a-r1-disposition) |

Initial qualification reproduced two additional configuration issues. The original Kafka API-versions healthcheck timed out at 8 seconds although Kafka had logged broker startup. The fresh configuration uses a topic-list metadata check with a smaller client heap and a 25-second deadline. The initial PostgreSQL fixture accepted in-container TCP without a password because its loopback host rules used trust. Fresh initialization now explicitly requires SCRAM-SHA-256 for host connections. The new fixture rejected passwordless loopback TCP and accepted authenticated TCP. Existing volumes were preserved. Bootstrap options do not retrofit existing HBA rules.

## Executed infrastructure and application verification

- Docker Desktop responded on `desktop-linux` with server 29.9.3, Linux amd64 and Compose v5.7.0. WSL listed `docker-desktop` running on WSL 2. Preflight verified the fixture namespaces were unused and the intended ports were free. No engine or WSL restart, cleanup or shared configuration change ran.
- `docker build --check .` reported no warnings. `docker build -t gmie:phase-4.0a-r.1 .` built application image index `sha256:f3149d4038ab8bacffd9853d5744545fa1dbd7fa7da0994ec152ee8e5699c69a`. The context transferred only the packaged artifact and build definition inputs. The test app used one CPU, 384 MiB, a read-only root filesystem, writable tmpfs at /tmp, dropped capabilities and no-new-privileges.
- Container inspection and `id` confirmed effective UID/GID `10001:10001`. The JAR was present and readable and the service user could not write to it. Temurin reported 21.0.13.1+2 and the log confirmed the local profile. At `127.0.0.1:18084`, Actuator health, liveness and readiness were UP; Prometheus returned HTTP 200 with JVM metrics. Docker stop delivered SIGTERM and the application logged graceful shutdown complete. Exit was 143 with no OOM kill. The JVM user and group are numeric and have no name entries.
- The final project `gmie-r1-20261216b` started both infrastructure containers healthy using a dedicated bridge. PostgreSQL 16.16 responded to `pg_isready`. Authenticated TCP connected to database and owner `gmie`. `SHOW data_directory` returned `/var/lib/postgresql/data`, matching the `gmie-r1-20261216b_postgres-data` mount. Host rules were SCRAM-SHA-256. Unix socket trust was separately observed. The synthetic row `gmie-static-persistence-r1` remained readable after a graceful container restart using the same volume. The published database address was `127.0.0.1:15484`.
- Kafka 4.3.2 reported controller leader 1, internal broker `kafka:29092` and controller `kafka:29093`. A Windows Kafka 4.2.2 test admin client verified external advertised metadata at `127.0.0.1:19084`; no client dependency was added to GMIE. `kafka-log-dirs.sh` located the fixture partition under `/var/lib/kafka/data`, matching the dedicated named volume. `meta.properties` recorded KRaft cluster `5L6g3nShT-eMCtK--X86sw`, directory `u_1Kb3o10cqn2XNIzkLvqQ` and node 1. Topic `gmie-r1-20261216b-fixture` retained ID `SHGRWX8kSaKqAKKLIqBs8A` and the same payload at partition 0, offset 0 after restart. The verifier group retained next offset 1 and lag 0. Image-managed auxiliary mounts were distinct from the broker data volume. This single-node run establishes fixture persistence and readiness.
- The GMIE app and both GMIE infrastructure fixture projects were stopped. Named volumes and the app image remain local. Do not start the earlier disposable project as a development environment. The tested baseline does not establish application-to-infrastructure integration, external provider readiness or business processing.

If Docker Desktop fails again, capture client/server version, context and read-only engine/WSL inventory. Preserve incumbent state. Use a separate available engine or obtain explicit owner approval and verify workload quiescence before any shared Desktop maintenance.

## Regression and evidence

| Command or check | Result |
| --- | --- |
| First `mvn clean verify` | Failed to delete a Git object index in the ignored prior review snapshot under `target`. Moved the surviving scratch directory to ignored `config/private`; the source tree and prior root logs were preserved. Subsequent clean builds succeeded. |
| Final `mvn clean verify` | 2026-12-16, 15:36:21–15:37:17 IST. Maven total 46.887 s. **9 passed, 0 failed, 0 errors, 0 skipped. BUILD SUCCESS.** |
| `docker compose config --quiet` and `docker compose --profile standalone config --quiet` | Both passed. Default services 0; standalone PostgreSQL and Kafka only. Shared descriptor tests used inert targets. |
| Local evidence | `4.0a-r.1-maven-closure.log`, `4.0a-r.1-maven-patched.log`, `4.0a-r.1-app-final.log`, `4.0a-r.1-infra-verified.log`, and `target/surefire-reports`. Earlier unsuccessful fixture attempts remain separate. |

Files changed in this phase are the container build and standalone Compose definitions, POM, README, agent instructions, security, changelog, ADR, operations configuration and runbook, testing strategy, roadmap, and this report. Initial staging found trailing blank lines in eight Markdown files. Removed those lines without changing historical results, including in the prior review, research methodology and point-in-time model. Java production and test sources remain the 4.0A-R baseline.

## Acceptance ledger

| ID | Disposition | Evidence |
| --- | --- | --- |
| A01 | PASS | Nine passing tests |
| A02 | PASS | Profile and endpoint regression retained |
| A03 | PASS | Operational Linux amd64 Docker server |
| A04 | PASS | Successful build check and application image build |
| A05 | PASS | Runtime UID/GID 10001:10001 and filesystem checks |
| A06 | PASS | Actuator and Prometheus verified in container |
| A07 | PASS | PostgreSQL 16.16 healthy, SCRAM TCP verified |
| A08 | PASS | Effective named volume and row retained on restart |
| A09 | PASS | Kafka 4.3.2 healthy, KRaft and both listener views verified |
| A10 | PASS | Topic, payload, cluster identity and committed offset retained |
| A11 | PASS | Patched pinned images and advisory disposition recorded |
| A12 | PASS | Exact scan limitation and residual risk documented for owner review |
| A13 | PASS | Explicit tracked path allowlist, manual sensitive-file review and signature checks |
| A14 | PASS | Provider activation remains rejected |
| A15 | PASS | Foundation-only source |
| A16 | PASS | GMIE-only actions and upstream resources untouched |
| A17 | PASS | Current report and separate historical evidence |
| A18 | PASS | Initial local review commit, identified by `git rev-parse HEAD` |
| A19 | PASS | Independent reviewer access explicitly pending private publication approval |

## Private review handoff

The local `main` review baseline is intended for a private GitHub repository named `global-market-intelligence-engine`. No approved remote exists. The owner can create an empty private repository without generated starter files, verify its owner and visibility, and supply its actual Git URL. Once publication is approved, connect it using `git remote add origin <approved-private-url>`, verify ownership and visibility, run `git push -u origin main`, and compare `git ls-remote origin refs/heads/main` with the local SHA. Grant the independent reviewer read access through the approved mechanism. No source or private artifacts have been published in this phase.

Phase 4.0B awaits owner authorization, review disposition and reviewer access. [Roadmap](../roadmap/phases.md#40b-entry-criteria)

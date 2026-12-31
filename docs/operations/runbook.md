# Operations runbook

## GMIE-only operational verification

Run `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` from the GMIE checkout. The wrapper provisions five dedicated PostgreSQL containers on dynamic loopback ports, including a local production-contract installation used only with invented data. Two run the independent evidence regression journals. The Spring and operational integration suites each have their own PostgreSQL container so their restart tests leave the other journals and ports intact. After a fixture restart, the verifier resolves the new loopback binding before reopening the application. The verifier defaults to a one-CPU cap per fixture. On a machine with capacity to spare, `-DatabaseCpus 2` raises that cap for repeatable runs of the real-clock PostgreSQL tests. The wrapper labels and removes only its own containers, networks and volumes. Add `-Broker` to include the authenticated MBDC fixture and its required JUnit case. The isolated broker uses fresh loopback coordinates, a generated fixture credential and a disposable TLS trust anchor. The TLS listener exercises hostname verification with no shared broker or external provider connection.

After the Maven build, run `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/prepare-runtime-apk.ps1` to fetch the publicly available locked Alpine updates. Add `-Offline` to verify an existing package directory without downloads. Then run `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.4a-package.ps1` to build the pinned application image, probe its default liveness in a networkless container, send SIGTERM and verify label-scoped cleanup. Use the same package script with `-PreLive` to check that the packaged profile is live while its acquisition readiness returns HTTP 503. Use `-Operational -Inventory` to check disabled operational readiness and export the installed-package inventory to the temporary directory. Add `-ExportArchive` to save the actual built image for an independent offline scanner before exact-label image removal. `docker compose --profile app config --quiet` validates the Compose application independently of deployment.

During an isolated verification outage, readiness stops claiming a qualified owning lane. A lost PostgreSQL owner does not silently reacquire. Check the fixture database, role guard, active owner and available evidence. Restart one verification application using the same fixture UUID and scenario anchor. Confirm retained earlier views and new observations at later eligible cutoffs. Change the scenario anchor only to create a separate invented workload and evidence scope. Read-only standby remains available for retained journal assessments.

See [configuration](configuration.md#isolated-verification-profile) and the [owner handover](phase-4.4b-handover.md) for the separately gated controlled live qualification.

Use JDK 21, Maven and Docker Desktop with Linux containers. Work from the GMIE project root. Inspect current listeners and Docker inventory before startup, then override a published port if needed. The foundation app works on its own in either app profile, subject to configuration checks.

For an operational migration rehearsal start on a dedicated copy of the operational V1 installation. Run the separate migration job against its installation UUID and `gmie_ops_migrator` credential. Reauthorize checkpoint metadata separately for each intended route, since V1 permitted no independently scoped checkpoint. After a restart verify the current lease, available evidence, scope expiry and monotonic broker position. Broken predecessor or missing offset evidence leaves the affected stream unresolved. Use the [R.2 ledger](../status/phase-4.4a-r.2.md) for the engineering and live-qualification blockers.

## Standalone development

Set `GMIE_POSTGRES_PASSWORD` for Compose through a secure environment or a private GMIE-only `.env`. Keep that value for the named volume. Set alternate ports only if needed. Use the same values in the app environment when overriding Compose ports.

```powershell
docker compose --profile standalone config --quiet
docker compose --profile standalone up -d --wait
docker compose --profile standalone ps
mvn -B -ntp verify
java -jar target/gmie.jar --spring.profiles.active=local
```

| Component | Host binding | Container identity and storage |
| --- | --- | --- |
| Spring Boot (host default) | 127.0.0.1:18084 | Packaged jar, no infrastructure client |
| PostgreSQL | 127.0.0.1:15484 → 5432 | `gmie-local-postgres-1`; `gmie-local_postgres-data`; local database/owner `gmie` |
| Kafka KRaft | 127.0.0.1:19084 → 9092 | `gmie-local-kafka-1`; `gmie-local_kafka-data`; internal Kafka 29092 and controller 29093 |
| Network | Compose bridge | `gmie-local_dev`; local plaintext broker isolated from existing platform networks |

An explicit Compose project name changes the container, volume and network prefixes. Initial verification used `gmie` and a throwaway password. The default `gmie-local` uses separate volumes for owner-managed development.

```powershell
Invoke-RestMethod http://127.0.0.1:18084/actuator/health
Invoke-RestMethod http://127.0.0.1:18084/actuator/health/readiness
Invoke-RestMethod http://127.0.0.1:18084/actuator/metrics
Invoke-WebRequest -UseBasicParsing http://127.0.0.1:18084/actuator/prometheus
docker compose --profile standalone exec -T postgres psql -U gmie -d gmie -tAc "select current_database(), current_user;"
docker compose --profile standalone exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list
```

Foundation readiness reports successful startup and lifecycle acceptance of traffic. Liveness reports the local lifecycle state. Infrastructure health, provider connectivity and freshness, processing readiness, analytics eligibility and downstream readiness require independent checks when those components exist. Compose checks broker and database availability independently. Confirm scrape output through a private Micrometer/Prometheus-compatible endpoint. Future metrics include age and gap buckets, ingest and queue timings, outbox lag, drops/quarantine and degraded states with bounded cardinality. Correlate via structured logs and use only approved operational sinks.

To stop, use Ctrl+C for the host application and `docker compose --profile standalone stop` for GMIE services. Volumes remain. On unhealthy startup use `docker compose --profile standalone ps` and filtered GMIE logs. Check port conflicts, image availability, memory budgets, and PostgreSQL password/configuration. Restore the known local password configuration for persisted data and avoid volume resets. In Kafka, verify advertised addresses from the caller's network. Missing credentials for disabled external providers do not affect the app. A binding exception identifies invalid GMIE settings.

## Operational database, recovery and rollback

Provision a dedicated PostgreSQL database named `gmie_operational` with commit timestamp tracking enabled. Assign `gmie_operational` schema ownership to `gmie_ops_migrator` and create the remaining unprivileged roles documented in the [operational architecture](../architecture/lld/operational-evidence.md). Restrict database access to the dedicated role logins. The installer owns `public.gmie_operational_installation(installation uuid PRIMARY KEY, environment text NOT NULL)` and grants SELECT to the runtime, migrator and janitor. Register a separately assigned production installation UUID with environment `PRODUCTION`. The verification script uses `VERIFICATION` and a disposable database.

Run the separate `operational-maintenance` profile with only `gmie-operational.migrate-enabled=true` and the operator's approved TLS and migrator settings. The application validates the installation before applying its operational migrations. For retention, run the maintenance profile with only `gmie-operational.purge-enabled=true`, the janitor mount and the exact `purge-route`. Schedule that job with the operational retention cadence before a live route is approved. Repeat bounded purges until the required stale population has been removed, and check deletion audit and replay floor. [Runtime configuration](configuration.md#operational-quote-profile).

Use one stable account UUID per provider account in an operational installation. During an outage, keep the scope and retained attempt counters intact. Once the database is reachable, the next authorized worker may acquire ownership after the lease expires and witness earlier committed rows. The original checkpoint remains scoped to each route. Preserve the installation and replay floors during recovery.

For rollback, revoke applicable account/route authority and stop the GMIE quote worker. Retire the mounted edition and disable the operational acquisition property. Recheck readiness and acquisition diagnostics. Requests already dispatched may complete externally. Quota reservation and PostgreSQL fencing remain effective for admission. The audit and lawful retention obligations continue after shutdown.

## Shared platform

Set `GMIE_KAFKA_BOOTSTRAP_SERVERS` and `GMIE_POSTGRES_JDBC_URL` with authorized GMIE descriptors, and start only the app. No Compose profile is needed.

```powershell
java -jar target/gmie.jar --spring.profiles.active=integration
```

GMIE validates exclusive profile selection, matching infrastructure mode and endpoint syntax without connecting. Production credentials, TLS, Kafka ACLs and ownership, database permissions, and environment topology must be reconciled first. Keep deployment separately authorized, even when infrastructure is shared.

## Application image

```powershell
mvn -B -ntp verify
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/prepare-runtime-apk.ps1
docker build --check --platform linux/amd64 .
docker build --platform linux/amd64 --network none -t gmie:local .
docker run --rm --name gmie-app -p 127.0.0.1:18084:18084 gmie:local --spring.profiles.active=local
```

The image packages the verified jar and runs as a non-root user. For future connectivity inside the standalone network, container-side descriptors must reference service DNS and the internal Kafka listener. Host loopback within the app container addresses only that app container. Check operational and image versions in the [ADR](../architecture/adr/decisions.md). For a repeat of the 4.0A-R.1 verification, select a unique GMIE-only Compose project with fresh volumes and inspect existing containers, network ownership and port bindings before starting. The Kafka major version changed for this local fixture. Preserve old volumes and use a fresh project until an isolated upgrade has been separately qualified. Inspect broker log and KRaft metadata paths against volume mounts and query SHOW data_directory in the isolated PostgreSQL database. Verify fixture identities and consumer positions before and after restarting only owned containers. The [closure report](../status/phase-4.0a-r.1.md) records actual outcomes and the Docker backend recovery procedure.

## Phase 4.1D-R.1 fixture recovery

1. Use only the explicitly isolated GMIE PostgreSQL fixture. Check the marker, verify Flyway applied V2 without changing the V1 checksum, then confirm the verifier's cleanup labels after shutdown.
2. Treat physically expired or unproven V1 rows as withheld. Use bounded `purgeExpired` calls under the fixture authority. Cleanup removes eligible output, outbox and referenced checkpoint state with subject expiry, and records a dataset replay floor. Leave the floor intact after restart.
3. Resume a retained checkpoint only under its existing scope and generation. A purged dependency invalidates the checkpoint. Reinitialize with an explicitly fresh polling watermark between the floor and PostgreSQL time, then accept only lawful new source assertions proven newer than the floor. Changing receipt, qualification or application time is insufficient to replay old evidence.
4. If a write loses current authorization before commit or fails a deferred expiry constraint, the transaction rolls back. If an approved journal write committed before an interruption, recover visibility for retained evidence under current grants. Recovery does not backdate the witness.
5. Preserve the distinction between a slow or fast application clock and PostgreSQL storage expiry. The historical cut also continues to enforce source assertions and same-stream ordering. Production purge, replay after restores, and shared Kafka recovery require separate qualification.

## GMIE-01 offline release safeguards

1. Keep all approved endpoints and grants disabled outside uniquely provisioned fixtures. Verify exact installation ID and environment, role, TLS trust, retention clocks and commit timestamp tracking. Capture approved build, configuration, grants, schema checksums and recovery point. Run [isolated verification](../status/gmie-01.md) before rollout. Apply immutable migrations in order through V12 with a separate migrator. V9 requires unambiguous normalized candle chains. Stop on a conflict or invalid legacy state. Preserve the old database for authorized rollback.
2. Start a distinct subscription epoch for a changed authority, capture identity policy, retained floor or topic incarnation. Compare cluster and topic UUID, partition, committed position, Kafka beginning and end, source scope, available predecessor and position grant. Do not auto-reset. Quarantine missing prefix, missing predecessor, competing corrections, revoked authority, unknown schema and assignment change. Restore the same independently attested prefix or open an authorized new baseline. Reconcile economic revision IDs and immutable decision manifests. Keep publication off.
3. Separate liveness from storage reachability, serving configuration, current required routes, optional coverage, per-plan status, research sufficiency and forecast eligibility. All assigned routes are required in this worker version. On a partial failure alert with numerator, denominator, age, lease and rejection reason. No healthy aggregate from a single successful poll. Output-only health can be up with a reachable installation and registered handler even when no decision cell is usable. Enforce coverage from the response and cutoff, never infer it from Actuator.
4. A separately authorized janitor runs one scope per maintenance invocation. For expired positions select only `gmie-operational.purge-subscription` with `gmie-operational.purge-enabled`. Audit the targeted position, delivery and exclusion counts before and after via the authorized operator. The returned procedure count covers initial expired exclusions only. Reconcile normalized retention separately. Never infer permission to restart from zero. Measure lock duration and backlog before scheduling.
5. After loss, isolate the restored copy with acquisition and delivery disabled. Verify grants and revocations against current independent authority. Verify tracking, witness provenance, topic identity and floors. A logical dump resets transaction IDs and cannot authenticate original visibility. Require independently verified recovery manifests, economic replay equality, controlled failover and rollback drill. If unavailable, remain blocked. Roll back by disabling routes, revoking recipient access, draining and restoring a separately validated compatible artifact and store. Never rewrite applied migrations, expose backup content or roll back an authorization revocation.

## GMIE-02A admission recovery

1. Keep acquisition off. Stop writers and capture the approved installation, stream, topic UUID, partition, next offset, grant edition, versions and permitted backup reference. Check commit timestamp tracking and the oldest retained offset. Use the separate migrator, validate through V12 and confirm the version in `gmie_operational.flyway_schema_history`. No data rewrite, added retention or automatic removal of conflict markers. Do not mix the new writer with a pre-V12 store or alternate old and new packet policies within a running epoch.
2. On interruption reconnect to the same installation. Verify scope and permission, recover committed but unwitnessed rows, then seek the database position. Compare with broker beginning and end. A transaction failure rolls back delivery, evidence and checkpoint together. After an ambiguous acknowledgement inspect the stored position before retry. A prior delivery must still prove the same revision.
3. On `ORDER_UNPROVEN` retain the offset. Check clock resolution, skew, regression and scheduling, then allow a bounded later poll under the same authority. Do not advance the cutoff or relabel the observation. On conflict, mismatched epoch, replay floor, expired rights, missing parent, retention loss or a gap, hold that obligation and escalate to the source and journal owners. A duplicate cannot clear a recorded conflict. Check the earlier cutoff and later masked view separately.
4. For legacy rows never regenerate a missing assertion, timestamp or conflict cause. A previous conflict could be genuine. The disputed payload was not retained, so automatic repair cannot be justified. Use a separately approved, provable source prefix or a new isolated baseline with documented loss. Preserve the erasure floor. A pre-V11 scale-sensitive packet digest that cannot prove equivalence also requires review.
5. On failed migration stop before serving. Preserve the source installation, Flyway history, purge and revocation evidence. Repair forward through a reviewed migration or recover the previous compatible application and authorized snapshot in a distinct installation. Do not run Flyway clean, reverse a published checksum, assume restored transaction timestamps survived or reopen a revoked right. Requalify history, current grants, visibility and broker positions before any release. The [offline evidence](../status/gmie-02a.md) covers restart on the original volume. Restore qualification belongs to GMIE-03.

## GMIE-02B authority recovery

1. Stop the reader and keep provider routes disabled. Record installation marker, Flyway history, database settings, configured stream, cluster and topic UUID, partition, PostgreSQL next offset, broker beginning and end, and approval editions using only authorized metadata. Never copy restricted payloads to incident logs.
2. Validate tracking of commit timestamps, the installed [V13–V15 functions and grants](../status/gmie-02b.md) and the complete-prefix condition. Confirm original witness and replay floor continuity. Upgrade only with verified backups, isolated restore rehearsal and readers stopped. V15 revokes older writer entry points. An old reader is not a rollback target on the newer database. If upgrade validation fails, keep the reader off and apply a reviewed forward repair or recover a consistent prior database and matching binary separately with current rights and deletion reconciliation.
3. On `GAP`, `SCOPE_CHANGED` or `RETENTION_LOST` stop at the obligation. Request independently authorized recovery from S1. Never choose the broker's latest offset, insert a synthetic baseline, reuse a topic name as a UUID, reset an epoch or create an exclusion for an unknown record.
4. On `UNAUTHORIZED` or `CONTRADICTORY` compare the original source binding, instrument, calendar, master/generation and whole interval with current authority. Resolve disputes separately. Re-read the same offset under a fresh decision after an independently approved change. If the parent binding or visibility is unprovable, withhold the correction and investigate the missing evidence. A matching price cannot establish ancestry.
5. Check pre- and post-cut history, visibility, lineage, scope edition, conflict count and next position independently after restart. Excluded offsets must contain only disposition metadata. Keep historical and live paths separate. Escalate ownership and fencing to GMIE-02C and restoration, aged commit evidence and capacity to GMIE-03. Do not grant analytical use from a transport repair.

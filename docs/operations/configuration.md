# Configuration

[GMIE-04A](../status/gmie-04a.md) adds no operational setting. Keep all provider and acquisition switches closed. The research CSVs are offline inputs to `python scripts/check-04a.py` only. Never supply them as grants, application settings or deployment overrides.

[GMIE-02C](../status/gmie-02c.md) requires operational Flyway through V16. The [GMIE-02B](../status/gmie-02b.md) baseline used V15. See [reader prerequisites](#gmie-02b-reader-prerequisites). [GMIE-02A](../status/gmie-02a.md) introduced V11 admission and V12 history. V13 supersedes the historical visibility rule. Keep commit tracking enabled and preserve independent scope, stream epoch, position and evidence grants. No new property, worker, retry count or retention override. The authenticated broker samples a tied clock at most once more during the existing connection check. See [recovery](runbook.md#gmie-02a-admission-recovery).

## Controlled pre-live configuration check

Start the packaged application with `--spring.profiles.active=prelive` on loopback. The profile is exclusive with `verification`, `local` and `integration`. The default provider list stays empty and the fixture database must be disabled. No provider account, application credential, PostgreSQL server, Kafka broker or downstream application is needed for this check.

Use the [disabled route example](#phase-41b1--41c1-staged-acquisition) to rehearse the initial quote route. Configure one explicit global instrument key, the exact Upstox V3 schema, a matching conditional REST snapshot dataset, and bounded timeouts and quotas. Keep the route disabled. The route validation uses GMIE's allowlisted request constructor. It exposes only the endpoint without the query string and reports missing production gates at `/actuator/gmieprelive`. Process liveness is available, and acquisition readiness remains HTTP 503. Without a staged route the diagnostic reports `UNCONFIGURED`.

A validated draft establishes consistency of the configuration. Actual account ownership, source and recipient authority, provider secrets, real retention, and authorization for a live attempt each require independent qualification. Supply no provider token to the pre-live process. Any later authorized binding must resolve a GMIE-only mounted secret or approved external supplier after the route and acquisition gates have passed. [Full Quote V3](https://upstox.com/developer/api-documentation/get-full-market-quote-v3/) · [Analytics Token](https://upstox.com/developer/api-documentation/analytics-token/).

## Operational quote profile

`operational` is exclusive and defaults to disabled. It accepts an external Spring configuration file. The following example describes configuration names with invented host and installation coordinates.

```yaml
gmie-operational:
  enabled: false
  quote-enabled: false
  output-enabled: false
  database-host: gmie-db.invalid
  database-port: 5432
  database-root-certificate: /run/gmie-ca/postgresql.pem
  database-secret-directory: /run/gmie-db-secret
  installation: 00000000-0000-0000-0000-000000000001
  quote-route: 00000000-0000-0000-0000-000000000002
  provider-secret-directory: /run/gmie-provider-secret
  current-quote-age-seconds: 60
  poll-seconds: 10
  connect-seconds: 2
  wire-seconds: 5
  lease-seconds: 15
```

Set the approved PostgreSQL server identity and mount its CA certificate. A runtime connects with TLS hostname verification using the mounted `runtime` password file. Credentials must use regular files on a POSIX mount, without group or other write, without public read, and without symlink traversal. A route's provider secret filename is the opaque credential edition authorized in the database. Rotate by provisioning a fresh file and credential edition, then retiring the prior grant. The database stores edition names and assertion provenance, while the provider token stays in the mount. Quote acquisition requires the current independently recorded owner and source permissions in the [operational schema](../architecture/lld/operational-evidence.md).

Replace `quote-route` with `quote-routes`, a comma-separated list of distinct installed route UUIDs, and set `quote-account` to their common installed account UUID for multi-route coordination. Use one stable UUID for that account throughout the installation. `current-quote-age-seconds` controls the qualified current-quote age independent of retention.

Set `output-enabled` only with Spring TLS configured and exact recipient and source disclosure records. The global quote and full intelligence endpoints use separate grants. General intelligence plans are available through the isolated verification installation. [Operational intelligence contract](../contracts/operational-intelligence.md).

The exclusive `operational-maintenance` profile has separate `migrate-enabled` and `purge-enabled` settings. One job may be selected at a time. Use distinct mounted `migrator` or `janitor` password files and the installed operational UUID and TLS settings. Purge selects exactly one UUID with `purge-route` for quotes, `purge-stream` for normalized evidence or `purge-subscription` for MBDC cursor metadata. Route and stream jobs request up to 256 rows. The subscription procedure serializes on that subscription and can erase its full expired position history in a single transaction. Size and monitor it separately. Checkpoint rights are independently provisioned in the operational database.

## Approved operational intelligence v2

The disabled `gmie-operational.intelligence-v2-enabled` gate also requires the operational and output gates. `gmie-operational.approved-plans` is a comma-separated deployment list of canonical `plan-uuid:audience:edition-uuid` entries. Each points to an independently installed, sealed database authority. Exact source scope precedes sealing. Recipient grants are tied to that audience and edition. These properties grant neither a provider subscription nor permission to acquire data.

MBDC TLS configuration binds bootstrap and approved advertised endpoints, cluster and topic identities, and explicit partitions. The calendar GET requires its own approved HTTPS origin and credential edition. Real application scheduling and durable candle correction resolution remain open. [R.3 contract](../contracts/operational-intelligence.md).

## Isolated verification profile

Use this profile only with a dedicated PostgreSQL 16 GMIE fixture provisioned by the verification script. It requires the `gmie-fixture` port, instance UUID, migration and runtime secret values, maximum batch, statement timeout, retention and attempts. The fixture repository verifies all connection coordinates before any migration or read. Supply secrets through an access-restricted external Spring configuration source. The runtime accepts only its expected loopback address and fixture database and roles.

| Property | Purpose |
| --- | --- |
| `gmie-verification.anchor` | Stable near-current UTC instant for the invented scenario. Preserve it across a verification restart. |
| `gmie-verification.acquisition-enabled` | Explicit fixture worker activation. Default false. |
| `gmie-verification.poll-interval` | Fixed delay, default 5 seconds, range 1–60 seconds. Each fixture request also consumes provider and route quotas. |
| `gmie-verification.news-poll-interval` | Fixed delay for the independent news lane, default 15 seconds. |
| `gmie-verification.news-batch-size` | Effective constituent batch, default 20, maximum 30. |
| `gmie-verification.feature-token-hash` and `gmie-verification.constituent-token-hash` | Distinct lowercase SHA-256 hex digests of independently generated 64-character lowercase hex bearer tokens. Provision the tokens separately to the two mock recipients. |
| `server.address` | Exactly `127.0.0.1` in verification mode. |

The verification role hashes and fixture database secrets belong to GMIE. Preserve the safe default when running the application without a fixture. Rotation or revocation is applied by replacing the affected verifier and restarting the bounded verification application. Production credentials and real dataset routes remain unbound. [Standalone contract](../architecture/lld/standalone-verification.md).

[Staged acquisition properties and disabled placeholder configuration](#phase-41b1--41c1-staged-acquisition)

Spring Boot binds `gmie.*` with Bean Validation and rejects unknown settings under that prefix. Environment variables replace the explicit placeholders shown below. Use the baseline mode or select one of the local, integration, verification and pre-live profiles. GMIE rejects overlapping operational profiles and an infrastructure mode inconsistent with the selected profile.

| Implemented setting | Default and validation |
| --- | --- |
| `GMIE_BIND_ADDRESS`, `GMIE_HTTP_PORT` | Host loopback and 18084. Dockerfile sets container binding to 0.0.0.0; publish only loopback on the host. |
| `gmie.underlying` | NIFTY, the only supported deployment underlying in 4.0A |
| `gmie.enabled-providers` | Empty. All real provider enablement attempts fail startup. |
| `gmie.forecast-minutes` | 1, 3, 5, 10, 15, 25. Must be an increasing nonempty subset without duplicates. This is a configuration baseline pending downstream confirmation. |
| `gmie.research-windows` | Longer intraday, remaining session, next session open and one trading day. A nonempty set of known categories. Actual intervals and session rules await qualification. |
| `gmie.infrastructure.mode` | FOUNDATION by default, STANDALONE with `local`, SHARED with `integration` |
| `GMIE_KAFKA_BOOTSTRAP_SERVERS` | Local default loopback and `GMIE_KAFKA_PORT` (19084). Shared requires a comma-separated list of host:port endpoints. Bracket IPv6 literals. |
| `GMIE_POSTGRES_JDBC_URL` | Local default database `gmie` on loopback and `GMIE_POSTGRES_PORT` (15484). Shared requires a PostgreSQL JDBC descriptor with a host, optional port, and explicit database name. A comma-separated host list is supported. Send no credentials or query parameters in this URL. |
| `GMIE_POSTGRES_PASSWORD` | Local Compose bootstrap password. Supply before first start, retain securely for that volume. PostgreSQL refuses empty initialization. Spring does not bind this value. |
| Logging and Actuator | Boot JSON logs using Logstash format; health, metrics and Prometheus only. Standard `logging.level.*` settings apply. |

The app accepts inert infrastructure references. They have syntactic endpoint checks, including port range and an explicit PostgreSQL database name. There is currently no address reachability, authentication, database, broker or provider check in readiness. The other names in `.env.example` are placeholders. Spring does not load a Compose dotenv file automatically. Export only the variables needed by the selected process, and leave defaults unset rather than exporting empty values. `GMIE_POSTGRES_USERNAME`, `GMIE_UPSTOX_ANALYTICS_TOKEN` and `GMIE_FRED_API_KEY` are reserved for later qualification.

## Proposed categories and validation

These are design placeholders. Introduce concrete binding only when a component and its external contract are qualified. Leave all unresolved values unset.

| Category | Future keys or values to qualify | Validation |
| --- | --- | --- |
| Provider identity and acquisition | source enablement, account secret reference, allowlisted endpoints and permissions, capabilities, external instrument assignments | Eight-source allowlist, explicit credential for enabled auth sources, approved HTTPS host/path and redirects, effective identity/currency/units/product and rights scope; hard failure for enabled misconfiguration |
| Live and historical execution | operating mode, calendar/version, IANA timezone, scenario and research intervals, retention/archival policy | Separate ACLs and namespaces; bounded intervals; provable availability; retention permitted and consistent with mode and rights |
| Provider scheduling and quality | polling intervals, quotas/burst budgets, request and total timeouts, retries, freshness, source health | Positive finite timeouts, retry limits, provider ceilings, workable cadence versus freshness, session and delay-aware validation |
| Taxonomy and analytics | taxonomy revision, expectation policy, horizon mapping, research match/calibration policies | Versioned effective config, valid enumerations, no active new periods or inferred production weights; require approved evidence |
| Worker and resource budgets | concurrency by lane, bounded queues, batch limits, CPU/memory, replay quota | Positive finite and cross-checked against provider and shared cluster budgets; isolated live/replay numerical/text pools |
| Kafka and PostgreSQL | authentication, TLS, service role, schema, topic namespace, groups, retention/security quotas and migrations | Verify deployed versions, owned namespaces, writer/reader scopes, ACLs, transaction and migration behavior before readiness admits traffic |
| Risk and forecasting gates | feature-group qualification reference, risk destination, publication permissions, expiry, fallback revision | Deny by default, explicit authorization, supported horizons and evidence references; never risk-publish from replay |
| Monitoring and logging | level, endpoint exposure, private scrape route, alert configuration | Bounded metric labels, redact secrets, restricted operator access and no raw evidence payloads |

No provider thresholds, numerical financial weights or feature promotion criteria are populated in runtime settings.

## Standalone fixture authentication and readiness

Fresh PostgreSQL volumes initialize TCP access with SCRAM-SHA-256, including loopback TCP inside the container. The Unix socket retains the official image's local authentication policy. Initialization options apply to new volumes. Preserve existing databases and verify their effective host rules separately. The bounded Kafka readiness check lists topics through the internal listener with its own small JVM heap. The host connection uses the separate advertised loopback listener.

## 4.0B research settings

The [provider configuration and verification blueprint](../data-providers/testing.md) records future per-family settings, credential references, usage gates and unresolved values. No source settings are active.

## 4.0C proposed validation boundaries

Future profiles declare source/dataset/purpose grants, typed selectors and effective mappings, dedicated live/replay identities, rate/deadline/budget knobs, role-specific timestamp precision/freshness and calendar revision, event expiry/supersession policy, research windows, dependency contract versions and S3 model capability. Validate at startup and policy changes that defaults deny, that rights and dataset scope and instruments agree, that configured timing roles and requested horizons fit consumer contracts, and that queued work cannot bypass a new policy. Make versions and activation approval reproducible. Event horizons, retained history, frequency and persistence are independent settings. Numerical model parameters require calibrated artifact evidence and owner approval, even when configured. No existing property or container setting changes in 4.0C.

## Phase 4.1A discovery and synthetic boundary

Under `gmie.foundation`, validated `datasets` entries carry provider family, unique dataset ID within that family, route, supported capabilities and observation categories, qualification, definition version and entitlement reference, and declared purpose/destination allowlists. A declared scope never creates a grant. Provider-level qualification ceilings and actual disablement remain enforced. The definition version is the schema discriminator used by the current fixture validator.

The optional `roles` map declares maximum clock width and optional maximum observation age using durations. A current-market role requires an age cap. No production thresholds are populated. The development and integration profiles preserve the existing exclusivity and descriptor rules. `synthetic-processing-enabled=true` fails validation in every Spring profile. Controlled tests construct the fixture pipeline explicitly. All configuration collection values are defensively copied.

## Phase 4.1D PostgreSQL fixture

By default GMIE starts without database connectivity. The separate `gmie-fixture` namespace activates only when `enabled=true` and all values below are valid. The application generates a descriptor using `127.0.0.1`, the specified port and fixed database `gmie_fixture`. Local and integration infrastructure descriptors do not activate the journal.

| Key under `gmie-fixture` | Required value |
|---|---|
| `enabled` | Explicit `true` for a disposable GMIE fixture. |
| `port`, `instance` | Dynamically published loopback port and matching pre-provisioned fixture marker UUID. |
| `migration-password`, `runtime-password` | Distinct generated fixture secrets, at least 24 characters, for the two fixed database roles. Pass in memory from a secure fixture runner. |
| `max-batch` | 1–256 deliveries, 32 in qualification. |
| `statement-timeout-millis` | 100–15,000 ms for database statements and locks, 5,000 ms in qualification. Connect and socket ceilings are separately fixed at 3 and 20 seconds. |
| `retention` | Positive duration up to one day and within the evaluated grant. |
| `max-attempts` | 1–10 synthetic outbox attempts, 3 in qualification. |

The verifier provisions roles and marker, runs Maven and removes only its own labeled resources. It checks local PostgreSQL identity independently for migration and runtime. The fixture connection uses loopback and does not configure TLS. Use [the storage contract](../architecture/lld/phase-4.1d-storage.md) for authority, SQL permissions and cleanup.

## Phase 4.2A fixture interpretation policy

`EventEngine` accepts the existing validated NIFTY forecast minutes and research windows, plus a bounded caller-supplied immutable synthetic manifest. It creates no Spring properties, environment switches or provider permissions. Each source requires exact synthetic RESEARCH and DERIVE grants, fingerprint rights, and per-role grants for native v2 when applicable. Reserved `event-memory-*` datasets are fixture-only and cannot be used with the journal policy. [Policy and source boundaries](../architecture/lld/event-interpretation.md#input-and-authority).

## Phase 4.2B synthetic surprise policy

Caller-supplied bounded manifests bind exact source editions to release-series definitions, expected edition targets, configured clock precision and maximum expectation age. The existing configured forecast minutes and research windows apply. No new Spring settings, dependencies, environment switches, provider credentials or production use grants are added. [Policy details](../architecture/lld/surprise.md).

## Phase 4.2C synthetic context policy

`ContextModel.Policy` is an explicit immutable fixture configuration. It accepts at most 64 cell recipes, 16 exact editions per cell, 64 calendar definitions and 128 segments per definition. It uses the existing validated configured NIFTY forecast minutes and research windows, and explicit per-role `Eligibility.RolePolicy` precision and freshness settings. Vault credentials, market-hour defaults, provider intervals, topics and production activation switches are unchanged. [Role and scope configuration](../architecture/lld/context-alignment.md).

## Phase 4.2C-R.1 authority and coverage configuration

Configuration can pin up to 64 domestic authority definitions from a dedicated synthetic publication dataset. It does not derive authority from an instrument string, recipe label or price basis. Provision separate immutable current grants and versioned proof for each applicable market/calendar definition. A scoped complete monitor binds exact native definition/category, observation or receipt semantics, interval, completed check and retrieval and separate coverage evidence. Exact historical role rights and qualified visibility apply during reconciliation. Scope and window rules are fixture inputs. No new Spring properties, providers, topics or published interfaces are enabled. [Context configuration and validation](../architecture/lld/context-alignment.md).

## Phase 4.2C.1 synthetic constituent configuration

The planner uses a pinned synthetic publication dataset and an in-process immutable catalogue. Each catalogue is bounded to 256 streams and 16 exact editions per stream. A fixture membership manifest is bounded to 128 named cohort entities and 512 dated rows, including former and explicitly excluded companies. Qualified intervals may contain no more than 50 simultaneous members. Each planning request permits at most 64 structured mentions. These limits and the declared cohort are not claims about production data coverage. No Spring activation, source-account setting, new dependency or storage infrastructure is introduced. [Authority and scope rules](../architecture/lld/constituent-authority.md).

## Combined Phase 4.2C.2 and 4.2C.3 synthetic news policy

An immutable caller-supplied policy specifies up to eight synthetic routes with independent scopes, geography, languages, permitted fields, query and story limits, monitoring interval, publication age and exact authority bindings. A request accepts at most 128 deliveries under its configured bound, 32 coverage scopes and 32 monitor markers. A planning call accepts at most 32 watches. The interpreter and its supported components carry a version and a synthetic earliest qualification witness. The existing NIFTY settings provide forecast and research horizons. GMIE acquires no credentials, adds no Spring properties and exposes no activation switch for real news. [News policy and evidence](../architecture/lld/news-intelligence.md).

## Phase 4.1B.1 + 4.1C.1 staged acquisition

`gmie.acquisition.connection-timeout` defaults to 3 seconds. The provider map is keyed by approved family, and each entry defines `budgets` (requests and window), `concurrency`, `failure-threshold` and `cooldown`. The route map is keyed by a closed product enum with an exact `dataset` identity from `gmie.foundation.datasets`, `schema`, explicit native `instruments` for global market data, route `budgets`, `response-timeout`, optional `poll-interval`, `max-response-bytes`, `max-items`, `max-attempts`, `retry-base`, `max-retry-delay` and `enabled`. Historical requests cannot set a poll interval. One dataset per configured product within a family keeps quota and coverage accounting independent. Hosts and paths come from the closed route contracts. There is no property for an arbitrary endpoint, body, credential or alternate provider.

The [operational ingestion fixture](../architecture/lld/operational-ingestion.md) uses explicit synthetic runtime, dataset, instrument, calendar and journal configuration supplied by the test owner. Polling and historical requests have separate plans. One fixture acquisition owner controls the local budgets and checkpoint. No new live route properties or automatic scheduler registration are required.

This placeholder-only example binds a route descriptor. The real provider list is empty and the route must remain disabled under every Spring profile. No scheduler registration or credential resolution occurs from configuration. Future account names and secure-supplier integration are independent approval items. Documented provider limits and actual account quotas must be confirmed before selecting operator budgets.

```yaml
gmie:
  enabled-providers: []
  foundation:
    datasets:
      - provider: UPSTOX
        id: placeholder-global-quote
        route: REST
        capabilities: [SNAPSHOT]
        categories: [MARKET]
        qualification: CONDITIONAL
        definition-version: upstox-full-quote-v3
        entitlement-reference: placeholder-dataset-rights
        purposes: [OPERATIONS]
        destinations: [INTERNAL]
  acquisition:
    connection-timeout: 3s
    providers:
      UPSTOX:
        budgets:
          - {requests: 2, window: 1s}
          - {requests: 10, window: 1m}
        concurrency: 1
        failure-threshold: 3
        cooldown: 30s
    routes:
      UPSTOX_GLOBAL_QUOTE:
        dataset: placeholder-global-quote
        schema: upstox-full-quote-v3
        instruments: ['GLOBAL_INDEX|Placeholder']
        budgets:
          - {requests: 1, window: 5s}
        response-timeout: 2s
        poll-interval: 5s
        max-response-bytes: 16384
        max-items: 16
        max-attempts: 2
        retry-base: 250ms
        max-retry-delay: 2s
        enabled: false
```

[Provider and dataset readiness checklist](../data-providers/adapter-readiness.md) · [Runtime gates and evidence bridge](../architecture/lld/provider-acquisition.md)

## GMIE-02B reader prerequisites

At GMIE-02B the authenticated reader required V15 and had no runtime supervisor. Apply the V16 settings below for the current implementation. The [authority matrix](../status/gmie-02b.md) governs the bounded Java reader. Keep it disconnected from shared infrastructure. A production-shaped installation in the tests is disposable and receives invented records only.

* Provision an immutable subscription with the exact stream, cluster, topic identity, partition and authorized complete prefix. A topic name alone cannot authorize a new epoch. New nonzero starts have no supported prefix certificate.
* Independently approve the exact `BrokerBinding.reference()` for each inclusion and `mbdc-exclusion-v1` for each exclusion. Compare the underlying definition with the authoritative inventory before granting it. A digest supplied by a worker cannot authorize itself. Use one provider and source instance per plan, at most 64 bindings, and at most 64 exact master/generation pairs per binding. Legacy ticks require explicit approval. The old convenience constructor grants no tick captures by default.
* Use a new scope UUID for a replacement. Rights operators may insert or revoke scopes and cannot rewrite the definition in place. Issue a distinct permission edition when replacing a grant. Never clear a revocation to recover offsets. Coordinate database and reader upgrades with writers stopped. [Recovery checks](runbook.md#gmie-02b-authority-recovery) apply before resumption.

## GMIE-02C supervised reader

Keep `gmie-operational.mbdc-enabled=false`. The operational profile also defaults storage, quote acquisition and serving to off. No actual broker or new provider is authorized. Boot rejects MBDC activation without the exclusive `operational` profile and `gmie-operational.enabled=true`. The maintenance profile cannot start a reader.

Only an independently approved installation may supply an immutable subject inventory, TLS trust, restricted credentials and the broker continuity guarantee. The switch controls just the assigned MBDC market reader. Quoting, calendar HTTP, consumer APIs and maintenance have separate contracts. No discovery by topic pattern, hot configuration reload or consumer group occurs. A new assignment, changed grant, master or calendar requires a reviewed plan and a controlled restart.

### Binding reference

The [settings record](../../src/main/java/com/zerored/gmie/acquisition/MbdcReaderSettings.java) accepts these fields under `gmie-operational.mbdc` when enabled. Unknown nested properties fail binding. Use a distinct instance UUID for each deployment. One assignment is one pinned partition, worker, consumer, Admin client and at most one fetched batch. Each worker executes serial SQL calls without a task queue. Reader, quote and serving checkouts share the [runtime pool](#gmie-03a-runtime-connections). The reader cap bounds the number of simultaneous reader borrowers, and does not reserve capacity for them.

| Setting | Default and validation |
| --- | --- |
| `instance`, `principal`, `credential-edition` | Required UUID, 1–80 permitted identifier characters and restricted mount filename. Put the broker secret in its own restricted POSIX directory set by the sibling `gmie-operational.mbdc-secret-directory`. Resolve this edition on each client construction. Never put the token in configuration or a log. |
| `tls.bootstrap`, `tls.advertised`, `tls.trust-pem`, `tls.authentication`, `tls.source-provider` | One to eight bootstrap endpoints within at most sixteen approved advertised endpoints. Absolute normalized regular PEM file. SASL over TLS with hostname verification. `PLAIN` or `SCRAM_SHA_512`. Only the existing `KITE` source contract. |
| `immutable-topics` | No implicit approval. Require an operator guarantee of stable cluster, topic UUID, append-only history, partition identity and restricted administration across the entire acquisition interval. A flag cannot independently prove broker policy. |
| `max-readers`, `batch` | 2 and 8. From 1 to 16 each. Kafka may fetch 16. The processing budget can leave a suffix. The reader re-seeks the durable next offset. |
| `poll`, `work` | 500 ms and 3 s. Poll 100–4000 ms. Work 100 ms–30 s from receipt of a batch, checked between records. One transaction that has started may complete. It still needs the SQL fence. |
| `lease`, `renew` | 30 s and 8 s. Lease 5–300 s, renewal 500 ms–120 s. Renewal plus poll plus work must be less than the lease. Select headroom for dependency stalls and commit tails. Database time decides expiry. Standbys retry at the renewal cadence. |
| `startup`, `shutdown` | 20 s and 25 s. Each 1–120 s. Startup bounds reaching the first successful polling cycle per attempt. Local join uses one budget across workers. Spring completion waits for disposal. Coordinate the Spring shutdown phase and external grace period with JDBC and Kafka timeouts. |
| `retries`, `backoff`, `max-backoff`, `budget` | 8 retries after the first attempt, 250 ms, 5 s and 90 s. 1–50 retries, initial 100 ms–10 s, maximum from the initial delay to 60 s and budget from the maximum delay to 600 s. Apply random half-to-full capped exponential delay. No clock resampling waits. |
| `health-age` | 15 s, 500 ms–300 s, longer than the poll and at most the lease. A fresh successful cycle with a locally unexpired grant is necessary. Health is sampled and never used to authorize writes. |

Use the existing verified operational PostgreSQL installation, database certificate and runtime secret settings. Reader-only boot performs database identity checks at each use inside the retry boundary. Quote or output boot retains its eager qualification. JDBC connect/socket bounds are 3/5 s, identity and query timeouts 3/5 s. Kafka requests have a 3.5 s limit and client API operations use 4 s. These are individual operation bounds. Do not infer a guaranteed end-to-end deadline.

### Example structure

The following disabled illustration has unresolved placeholders. Provision independent subscription and rights rows first. Use one `assignments` item per distinct subscription and topic partition on the same cluster. No automatic new instrument selection is allowed. For a candle plan omit captures and leave `legacy-ticks` false. An accepted-live tick plan needs the exact approved source suffix and at least one capture pair or explicit legacy authority. A capture-specific exclusion must use the exact publisher, master and generation.

```yaml
gmie-operational:
  enabled: false
  mbdc-enabled: false
  mbdc-secret-directory: ${READER_SECRET_MOUNT}
  mbdc:
    instance: ${READER_INSTANCE_UUID}
    principal: ${READER_PRINCIPAL}
    credential-edition: ${READER_SECRET_FILE}
    immutable-topics: false
    tls:
      bootstrap: [ "${PINNED_BROKER}" ]
      advertised: [ "${PINNED_BROKER}" ]
      trust-pem: ${READER_CA_PATH}
      authentication: SCRAM_SHA_512
      source-provider: KITE
    assignments:
      - pin:
          subscription: ${SUBSCRIPTION_UUID}
          cluster: ${CLUSTER_ID}
          topic-id: ${TOPIC_UUID}
          topic: marketdata.ticks.normalized
          partition: ${PARTITION_NUMBER}
        stream-id: ${STREAM_UUID}
        dataset-name: ${APPROVED_DATASET}
        entitlement: ${ENTITLEMENT_REFERENCE}
        permission: ${PERMISSION_EDITION_UUID}
        scopes: [ "${INCLUSION_EDITION_UUID}" ]
        source-instance: ${EXACT_S1_ACCEPTED_LIVE_INSTANCE}
        legacy-ticks: false
        captures:
          - master: ${MASTER_UUID}
            generation: ${GENERATION_UUID}
        session-id: ${SESSION_ID}
        venue: ${VENUE}
        calendar: ${CALENDAR_VERSION}
        zone: Asia/Kolkata
        date: ${SESSION_DATE}
        segment: REGULAR
        opens: ${OPEN_UTC_INSTANT}
        closes: ${CLOSE_UTC_INSTANT}
        instruments:
          - canonical: ${S1_CANONICAL_UUID}
            token: ${AUTHORIZED_TOKEN}
            definition: ${DEFINITION_EVIDENCE}
            underlying: NIFTY_50
            origin: S1_NIFTY_SPOT
            effective-from: ${EFFECTIVE_START_UTC}
            effective-until: ${EXCLUSIVE_END_UTC}
```

The plan describes one session and one publisher per partition, 1–64 distinct instruments and tokens, at most 64 capture pairs and 1–128 exact current scope editions including exclusions. V16 checks membership and binding references before subscribing. V15 rechecks each effective interval and edition under the write locks. Current v1 authority supports the approved cash-index representation for spot and contextual India VIX only. No derivative eligibility can be inferred from a segment close.

## GMIE-03A runtime connections

Only an enabled `operational` profile creates the [Hikari runtime pool](../../src/main/java/com/zerored/gmie/storage/OperationalConnections.java). One instance connects to one approved installation as `gmie_ops_runtime`. The standalone reader tolerates an initially unavailable database. Combined serving or quote startup verifies it eagerly. The migrator, janitor and fixture journals remain independent. No extra database permission is required.

```yaml
gmie-operational:
  enabled: false
  mbdc-enabled: false
  quote-enabled: false
  output-enabled: false
  pool:
    size: 4
    wait-timeout: 3s
    lifetime: 10m
```

Use 1–16 connections, checkout 500 ms–5 s and maximum lifetime 1–30 minutes. Unknown pool keys fail binding. The minimum idle count is zero. Idle retirement uses the smaller of one minute and half the configured lifetime. Validation uses half the checkout timeout up to one second. Housekeeping and an active borrower can delay retirement. There is no acquisition or connection keepalive obligation when disabled. Preserve `verify-full` and the restricted POSIX mount. A reused database connection has already authenticated. Rotate a mounted credential by draining and restarting the enabled application with the new approved mount. Expire or revoke the database role separately as required. The pool cannot rotate secrets on its own.

Four is a starting bound for offline qualification. Budget the sum across replicas, active assignments, overlapping consumer reads, quote work, migration and administrative reserve against the installation limit. Size from measured simultaneous borrowers and tail waits. A connection shortage may leave a reader without a timely renewal. Preserve the V16 rejection, expose unavailability and requalify the durable cursor. Do not use a larger lease or pool to hide sustained overload. See [evidence and limits](../status/gmie-03a.md).

## GMIE-03B qualification settings

[GMIE-03B](../status/gmie-03b.md) applies operational Flyway through V17. No application property or permission changes. Preserve preflight, role and installation checks on each pool checkout. The `-ReaderOnly` switch belongs exclusively to the disposable PowerShell verifier and requires a named selector plus `-Broker`. Never load test classes, child-process harnesses, relays or fixture credentials on operational hosts. The negative clock test must fail closed before installing tables.

A verification runtime exposes the following bounded gauges under `gmie.verification.fixture.news.`. They describe only an authorized list of fixture batches. No meter can authorize text, issuers or a forecast.

| Suffix | Interpretation |
|---|---|
| `distinct` | Historical union of keys in attempted COMPLETE or EMPTY_UNCONFIRMED batches for this pinned list. |
| `cycle.checked` | Progress in the traversal underway, reset at the end of a traversal. |
| `cycles` | Finished traversals, including traversals with failed batches. Compare at successive scrapes to detect stalled work. |
| `last.checked` | Distinct keys in successful or unconfirmed empty transport batches of the last finished traversal. |
| `last.empty` | Subset of those keys requested in at least one unconfirmed empty batch. Counts may overlap nonempty attempts for repeated keys. |
| `last.age.ms` | Local monotonic elapsed time since traversal completion. It has no source-time or issuer freshness meaning. |

Last-traversal values start at −1. Plan replacement, reorder or a fresh schedule resets the history. A zero-attempt BUSY or THROTTLED holds the pending turn. An unsuccessful attempted batch consumes the turn without adding a key. Empty, partial, denied and unresolved dispatches cannot establish publication completeness. Scrapes are diagnostic snapshots. Check successive cycles and underlying rights and pagination evidence before attributing missingness.

## GMIE-03C installation continuity

Keep all operational switches off. There is no trust-on-restore property or recovery endpoint. V18 requires the [installer interlock](../../scripts/operational-continuity.sql) and a separately maintained installation UUID. Never source the expected UUID from the server being checked. Use the [runbook](runbook.md#gmie-03c-recovery) for the one-time original V17 pin and after any discontinuity. The interlock is required in both verification and production-shaped operational profiles. The fixture journal has a different owner and no right to supply operational evidence.

| Signal | Interpretation and disposition |
| --- | --- |
| `public.gmie_recovery_state() = ACTIVE` | Local continuity precondition only. Check the deployed UUID, environment, approved credentials and routes, current grants and broker history separately. |
| `RECOVERING`, `QUARANTINED` or `IDENTITY_CHANGED` | Withhold application access. An unclean stop can remove the unlogged interlock. A logical import can copy an obsolete registration. Keep the externally enforced site fence and investigate the history. |
| `storage=QUARANTINED`, `recovery=REATTESTATION_REQUIRED` | A running supervised reader reports out of service and denies forecast eligibility. A profile that verifies on open can instead fail startup. No automatic retry of a denied identity. A missing installer surface or wrong deployed UUID also denies access. |
| `P0R01` / `P0F01` | Protected operation refused / MBDC lease fenced. Do not repair by editing ownership or resetting the cursor. |
| `mbdc_pending_witness` | Derived keys for transport visibility. A pending row can be unauthorized, expired or missing commit proof. Do not equate table count with eligible coverage. Apply normal maintenance after authorized release. |

Installer-only tables and session helpers must remain inaccessible to runtime roles. Control the original primary, backup, archived WAL, timeline and isolated target outside the application. The additional verification process uses a pinned local JRE and task-owned container labels. Its test-only network namespace and temporary TLS files are independent of production configuration.

## GMIE-03D reader capacity

The [capacity verification](../status/gmie-03d.md) introduces no new activation flag. Keep reader and providers disabled. Existing `gmie-operational.mbdc` settings bound each explicit assignment. The default batch is eight, maximum sixteen. A supervised tick prefix can share a subsequent witness call. For individual confirmation between adjacent ticks use `batch=1` and repeat the measurements. Smaller turns reduce the number of earlier commits waiting behind later work. Longer turns consume lease and freshness budgets. Check the worst admission, metadata, scope, witness, scheduler and renewal delays together.

Provision PostgreSQL and apply forward migrations in order through V19. V19 changes the owned witness function only. Follow the [V18 interlock](runbook.md#gmie-03c-recovery) on both new and existing installations. The recovery manifest still requires V18 and rejects failed or unknown future migrations. Match the source manifest and exact schema version before recovery. Apply any later upgrade separately. Replay and provider rights remain independent.

The isolated [capacity procedure](runbook.md#gmie-03d-capacity) uses test selectors, never Spring activation defaults. `-Dgmie.reader.soak=true -Dgmie.steady=5` is for `MbdcRateIT` only. It selects 30 one-minute windows. Permitted fixture rates are 2, 5 or 8 per second. No production grant or retention limit changes.

## GMIE-04B.1 global market fixtures

Keep `gmie.enabled-providers: []`. No new environment switch, account, mount, production scheduler or database migration. Use the typed fixture configuration shown in [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java), method `globalMasterThroughJournalReopensCompatibleChangeAndChecksCurrentRights`. The following abbreviated Java example uses placeholders and a deliberately disabled route.

```java
var selected = Set.of("GLOBAL_INDEX|Invented");
var product = ProviderRequest.Product.UPSTOX_GLOBAL_QUOTE;
var limits = List.of(new ProviderAcquisition.Budget(2, Duration.ofMinutes(1)));
var route = new ProviderAcquisition.RoutePolicy("example-quote-v2", product.schema(),
        selected, limits, Duration.ofSeconds(2), Duration.ofSeconds(120),
        8192, 32, 1, Duration.ofSeconds(1), Duration.ofSeconds(2), false);
var account = new ProviderQualification.Account("source-ref", "account-ref",
        "group-ref", "region-ref", "recipient-ref", Entitlement.Environment.SYNTHETIC);
```

* Pair `Settings` and enabled **invented** fixture routes with an independently approved catalog and Entitlement. Define one Product, matching dataset, product schema, exact nonempty selector set, permission edition, known and effective interval, fields, uses and retention per route. Master needs a whole-file field grant, fingerprint rights and no bearer. API products take an opaque credential reference plus current account, expiry and revocation metadata. Test code must never resolve an owner secret.
* Share **one** `ProviderAcquisition.qualifiedFixtures` per account with the same installation, group, geography and recipient. Provider and route budgets both apply across retries. This factory additionally caps the combined account at 50/s, 500/min and 2,000/30 min within that runtime. Use smaller ceilings to allow for other users. A direct fixture call is an explicit test delivery or replay. Scheduled polling must respect the slowest selected master refresh. Do not create parallel copies to multiply the budget. The synthetic in-process limiter cannot coordinate a live account across processes.
* Configure response size caps of 128–1,048,576 bytes, item limits of 1–512, 1–4 attempts, a 50 ms–30 s response deadline and bounded retry delays. Configure no poll interval for either history product. Use up to 32 keys per qualified quote group and request with `maxItems` at least the group size. Other market products can select up to 64 keys. Configure no more than 256 expected bars and a maximum difference of 365 days between history bounds. See the [product register](../data-providers/04b1-upstox.md). Split longer history deliberately. Empty or partial results leave gaps.
* Provide versioned definition and calendar evidence, explicit fresh, delayed and overnight durations, and signed-price permission only for a supported contract. The strictest lane maximum age applies to projected context. Use separate compatible plans where a common maximum is too restrictive. Require the preceding trading session’s exact finalized daily bar for B014.
* Rebuild the plan when a permission, contract, calendar or directory changes. An unavailable grant source blocks processing. Honor account-wide Retry-After on throttling. Transient failures delay the affected route and can open the provider circuit. Stop on scope or credential failure and withhold unverified evidence. Never repair a missing selector by symbol search or by using domestic market hours. Retain original knowledge on replay. Source rights for release, retention, history, backups and training remain separate.

## GMIE-04B.2 constituent news

The [B005 traversal](../status/gmie-04b2.md) is an explicit Java fixture entry point. There is no new application switch, live profile, ambient account or secret. Leave the existing real provider gates closed. Use a fresh verifier project and an invented qualified synthetic dataset on `IN_MEMORY` with `SNAPSHOT`, `PUBLICATION` and `upstox-instrument-news-v2`. Use a separate invented publisher dataset and the existing publisher evidence policy. Never supply an actual URL list, article or credential.

1. Build `NewsUniverse.plan(planner, cut)` for a synthetic knowledge cut. Require all 50 effective issuers with unambiguous dated NSE listings. Select the complete sorted roster. Keep route instruments empty for this non-market product. Pin **all** its keys in `ProviderQualification.Scope`. Supply explicit synthetic installation, account, group, geography, recipient, permission edition and credential reference, a current grant lookup and current credential metadata. A market directory grants no news access.
2. Call `ProviderAcquisition.qualifiedFixtures` once for the account, sharing the provider budget across configured products. The route needs an enabled synthetic policy, response limit, `maxItems` at least the requested page size, provider and route budgets and a positive fixed delay for scheduled use. The scripted transport alone supplies responses. The existing standard ceilings are applied conservatively as additional limits. Use lower limits until the actual account and News quota are established. The fixture has no distributed account limiter.
3. Bind the progress policy and independent `NewsLink` assertions in `OperationalIngestion`. Require `NEWS_PAGE`, `NEWS_TAG`, `NEWS_URL` and `CLOCKS`. `HEADLINE` and `SUMMARY` are separate. A cycle needs dispatch, normalization, derivation, fingerprinting, storage, history and read permission, plus the existing dataset, publication and text checks. Unknown or expired grants withhold the affected use. The configured fixture retention must fit the current permission interval. No body, image, raw archive, embedding, backup or training route exists here.
4. Use a new opaque partition per bounded cycle. The following assumes already qualified, invented dependencies. Follow the [integration example](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java) for construction.

```java
var config = new NewsCycle.Config("invented-cycle-001", 20, 25, 4, 2, Duration.ofMinutes(5));
var cycle = ingestion.newsCycle(universe, progressPolicy, config);
if (!cycle.claim(Optional.empty())) throw new IllegalStateException("No fresh checkpoint");
var task = cycle.schedule(statusObserver).orElseThrow();
```

The integers are keys per batch (1–30), page size (1–100), maximum pages per batch (1–100) and turns per page (1–4). Require `ceil(50 / batchSize) × maxPages × maxTries ≤ 512`. The existing per-request retry limit applies within each turn. A receipt can contain at most 100 admitted rows. Cap simultaneous publisher facts at the journal batch bound. A cycle expires in (0, 24 hours] from its original decision. Choose a validity interval long enough for authorized delay, backoff and fair rotation. Never infer the forecast horizon, retention or freshness from these values.

### Restart and intervention

* Stop the scheduled task before an orderly handoff. On an ambiguous commit or storage loss, reopen the verified fixture database. Read `journal.checkpoint(progressPolicy, config.partition())`. Recreate the same roster cut, plan and permissions, then call `replacement.claim(saved)` with the exact present checkpoint. Empty means new work only. A failed comparison, changed scope or authorization failure requires investigation. Never reset a cursor to override it.
* Run the existing `recoverVisibility` under each affected independent publisher policy after a lost witness. Recheck eligibility at the decision cut. A page receipt provides no substitute for that witness. Use `coverage()` only as a current operational view. `PROGRESSED` means an attempt was recorded. Inspect the receipt outcome and remaining obligations. `FINISHED` means all page sequences closed, even when many keys were omitted. `PARTIAL` retains failed obligations. Wait through throttling, and investigate stale, denied, fenced or unavailable state before starting further work.
* Retire the cycle on a membership or permission change. Replan from current independently authorized evidence. Never relabel historical coverage. Purge through the normal bounded fixture maintenance procedure. The opaque plan cannot cross a replay floor. A purged dependency can close this whole synthetic progress dataset. Keep it closed and require independent authority for any subsequent dataset. Never evade a floor by renaming data.

## GMIE-04B.3 domestic releases

This is a Java fixture interface. There is no production switch or account to configure. Use only an isolated GMIE verification database and synthetic datasets. [Authority and channel decisions](../data-providers/04b3-domestic.md) and [worked verification](../status/gmie-04b3.md#verification) describe the limits.

1. Create one qualified in-memory dataset per schema and reviewed channel. Use category `ECONOMIC` for `RbiMpcOfflineMapper.SCHEMA`, `DomesticDocument.RATES_SCHEMA`, `MospiCpiOfflineMapper.SCHEMA` or `MospiGdpOfflineMapper.SCHEMA`. Use `PUBLICATION` with `DomesticDocument.NOTICE_SCHEMA` for notices and mirrors. Bind the corresponding `MACRO_BACKGROUND` or `PUBLICATION_REFERENCE` role, permitted source-clock uncertainty and independent journal entitlements. Use zero clock width for the precise examples.
2. Supply the authoritative synthetic `DomesticDocument` with issuer, reference, edition, immutable document ID, jurisdiction-appropriate civil date, language, scope, parent if applicable and inert HTTPS selector. Independently review the exact typed extract. Use a fresh document ID for each edition and include all required predecessor extracts. Bind the same permission edition, native definitions and exact reviewed contents after restart. A changed source agreement requires separate requalification. No file downloader, credentials or real URL requests are needed.
3. Configure `DomesticRoute` with 1–128 distinct reviewed documents, an explicit `Grant` and a fail-closed current authority check. The seven synthetic uses are discovery, read, extraction, normalized storage, revision retention, replay and derivation. Grant only approved uses. A write requires the entire configured fixture retention interval to fit the remaining grant. A replay additionally requires current and decision-time authority. Revoke the current witness on rights or authority changes. Invalidate retained fixtures and purge expired rows using the existing maintenance path. Denied reads confer no right to retain the review material.
4. Use `ProviderRequest.feed` with the matching RBI, PIB or SEBI product and the existing account budget in `ProviderAcquisition.fixtures`. Only MoSPI accepts no feed plan. Its press-note fields are explicitly supplied for independent offline review. Do not configure the legacy B013 parser as a release feed. `OperationalIngestion.domestic` checks the current manifest, the returned item and the derived fields. Each reviewed extract may produce at most 32 observations, bounded further by journal settings. Keep larger releases unavailable unless separately scoped and reviewed.
5. Open one dedicated opaque partition via `route.open` with a fresh generation and version zero. On resumption use `journal.checkpoint(route.policy(), partition)`. Never reopen absent or expired progress as a new stream. Submit the expected checkpoint and exact extract. `ADVANCED` acknowledges only that reviewed extract. On stale owner, ambiguous commit or interruption reread the checkpoint. Retry only outstanding work with the original evidence. Stop on authorization loss. Keep conflicts unresolved until independently adjudicated. Do not advance manually, infer complete coverage or redownload historical fields under current authority.
6. Use `route.recover` with the original authorized manifest for bounded pending visibility work. Recovering a row establishes a new witness at recovery. It cannot move the boundary back into the outage. `route.read` selects the as-known head for a logical subject, while `EventEvidence.Journal` can check the exact edition. The unguarded policy cannot project these rows. Keep recipient delivery, live operations and training disabled.

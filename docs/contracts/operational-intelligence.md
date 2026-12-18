# Operational intelligence exchange

The default-disabled operational profile provides separate HTTPS request/reply endpoints for Service 3 and the Constituent Intelligence Engine. Phase 4.4A-R.2 verifies them against the operational PostgreSQL schema in a dedicated `VERIFICATION` installation with installed, bounded plans and invented evidence. The v1 fixture contract returns `PLAN_UNAVAILABLE` in a `PRODUCTION` installation. The independently approved v2 contract uses a separate edition, source registry and recipient grant. The [global quote context contract](operational-global-context.md) retains its own route and approval scope.

| Recipient | GET path | Output contract |
| --- | --- | --- |
| Service 3 | `/v1/operational/features/intelligence` | [Service 3 v1 schema](schemas/service3-intelligence-v1.json) and [example](examples/service3-intelligence-v1.json) |
| Constituent Intelligence Engine | `/v1/operational/constituents/intelligence` | [Constituent v1 schema](schemas/constituent-intelligence-v1.json) and [example](examples/constituent-intelligence-v1.json) |

Provide `Authorization: Bearer <recipient token>` over TLS. Provision permissions independently for the recipient, plan UUID and audience. A plan owns its scope of targets, calendars, admissible sources, and the specific interpretation policies. A client supplies the following query parameters exactly once. No request body is accepted.

| Parameter | Value |
| --- | --- |
| `schema` | `gmie-intelligence-v1` for the fixture contract or `gmie-intelligence-v2` for a sealed quote plan |
| `plan` | Canonical UUID of a plan granted to this audience and token |
| `decision` | Exact UTC instant, no later than the server clock |
| `horizon` | An installed forecast horizon in minutes |
| `attempt` | Bounded opaque identifier for the retrieval attempt |

The existing intelligence codec validates the frame and caps it at 256 KiB. The service bounds the query string to 1,024 characters and admits at most four simultaneous assessments. HTTP 400 indicates a malformed request, 401 a missing, mismatched or revoked grant, 403 a TLS or interpretation-permission failure, 429 a busy service, and 503 an unavailable plan, evidence or response. Successful responses may still contain degraded, insufficient, conflicting or withdrawn rows. Gaps and unqualified numerical values are represented explicitly, without zero filling.

The response preserves the effective evidence pin, independent decision and generation instants, horizon, evidence and evaluation states, policy references, correction or withdrawal lineage, and bounded expiration. Two attempts at an equivalent cut may retrieve the same assessment identity. A later eligible revision or applicable rights change can alter the assessment. Clients record their own time of receipt. Request time, generation time and the HTTP attempt do not establish downstream availability. Recipient authorization is rechecked after projection. Provision a replacement credential digest before retiring the earlier grant. The same token does not grant access to the other audience without a separate exact permission.

The existing domain controls enforce rights per source and field. The company response preserves separate direct and sector assessments and qualified contextual relations. Financial statements, company market analytics, index weights and forecasting remain with the corresponding owners. Both clients are optional. The output service has no publication queue or Kafka producer. This phase's verification grants authorize invented data only. See the [phase ledger](../status/phase-4.4a-r.2.md) for operational and external blockers.

## Approved operational quote plans

The [v2 response schema](schemas/gmie-intelligence-v2.json) distinguishes `OPERATIONAL` installations from separately isolated `SYNTHETIC` verification. Both audiences can retrieve a sealed quote plan on the same authenticated HTTPS paths. A configured plan UUID must name one audience and versioned edition. The authority first registers an exact bounded route, dataset, instrument, definition, basis, unit, calendar, role and maximum age. Sealing closes source scope before a recipient grant can be entered. Separate rights records gate normalized reads, revisions, a source's disclosure and disclosure of each recipient's quote value.

The selected evidence is the committed worker-written quote row selected at the requested cutoff. Its native revision, predecessor and knowledge clocks remain independently identifiable. The API uses the shared market freshness, source session and cutoff rules. Before returning a response it confirms the same authorized view at that cut with PostgreSQL. A denied plan or changed authorization returns `APPROVED_PLAN_UNAVAILABLE`. Missing or unqualified market context has a distinct state and no amount. The v2 plans in this phase emit a coverage gap for families without a production-qualified plan. Existing synthetic macro, surprise, company and sector verification stays on v1.

## MBDC input boundary

GMIE pins the [published S1 contracts](phase-4.3c-upstream.md) from MBDC revision `136c1f8137abed3a53a4a896a983cac57a8e9db9`. The GMIE-owned, loopback verification consumer authenticates to its dedicated Kafka broker, verifies exact cluster and topic IDs and the canonical key, and invokes the established MBDC v1 decoder. Kafka records have partition and offset identities. GMIE stores the normalized revision and admitted position in one PostgreSQL transaction and establishes durable visibility in a subsequent commit witness. After an uncertain acknowledgment the reader restarts from the database's next position. Exact redelivery does not become a new economic observation. Gaps, unmatched lineage, incompatible routing and unauthorized inputs withhold further scoped progress. The installed scope and retention of the broker position have a separate authorization and erasure boundary.

The TLS broker preflight pins the cluster ID, authorized advertised addresses, topic ID and partition. A canonical tick that is conclusively excluded by an independent effective instrument reference can advance the exact next position without persisting its payload or identity in cursor history. Unproven scope, contradictory references, malformed records and gaps remain blocking. Broker retention loss is distinct from an excluded offset. Broker positions remain governed by the independently approved retention scope.

The verified-calendar GET uses a separate origin, stream, credential and authority. Its end date and knowledge cut must match the response before GMIE admits a calendar reference. Production evidence uses an upstream MBDC identity separate from the external provider registry. Application-owned scheduling, durable correction-predecessor lookup and broad MBDC projection into the v2 plan remain engineering work. Actual service access, TLS trust, broker ACLs and operator authority remain external qualification gates. QFAE is optional. Its private shadow remains outside scope.

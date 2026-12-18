# Operational intelligence exchange

The default-disabled operational profile provides separate HTTPS request/reply endpoints for Service 3 and the Constituent Intelligence Engine. Phase 4.4A-R.2 verifies them against the operational PostgreSQL schema in a dedicated `VERIFICATION` installation with installed, bounded plans and invented evidence. The general exchange returns `PLAN_UNAVAILABLE` in a `PRODUCTION` installation. The [global quote context contract](operational-global-context.md) retains its own route and approval scope.

| Recipient | GET path | Output contract |
| --- | --- | --- |
| Service 3 | `/v1/operational/features/intelligence` | [Service 3 v1 schema](schemas/service3-intelligence-v1.json) and [example](examples/service3-intelligence-v1.json) |
| Constituent Intelligence Engine | `/v1/operational/constituents/intelligence` | [Constituent v1 schema](schemas/constituent-intelligence-v1.json) and [example](examples/constituent-intelligence-v1.json) |

Provide `Authorization: Bearer <recipient token>` over TLS. Provision permissions independently for the recipient, plan UUID and audience. A plan owns its scope of targets, calendars, admissible sources, and the specific interpretation policies. A client supplies the following query parameters exactly once. No request body is accepted.

| Parameter | Value |
| --- | --- |
| `schema` | `gmie-intelligence-v1` |
| `plan` | Canonical UUID of a plan granted to this audience and token |
| `decision` | Exact UTC instant, no later than the server clock |
| `horizon` | An installed forecast horizon in minutes |
| `attempt` | Bounded opaque identifier for the retrieval attempt |

The existing intelligence codec validates the frame and caps it at 256 KiB. The service bounds the query string to 1,024 characters and admits at most four simultaneous assessments. HTTP 400 indicates a malformed request, 401 a missing, mismatched or revoked grant, 403 a TLS or interpretation-permission failure, 429 a busy service, and 503 an unavailable plan, evidence or response. Successful responses may still contain degraded, insufficient, conflicting or withdrawn rows. Gaps and unqualified numerical values are represented explicitly, without zero filling.

The response preserves the effective evidence pin, independent decision and generation instants, horizon, evidence and evaluation states, policy references, correction or withdrawal lineage, and bounded expiration. Two attempts at an equivalent cut may retrieve the same assessment identity. A later eligible revision or applicable rights change can alter the assessment. Clients record their own time of receipt. Request time, generation time and the HTTP attempt do not establish downstream availability. Recipient authorization is rechecked after projection. Provision a replacement credential digest before retiring the earlier grant. The same token does not grant access to the other audience without a separate exact permission.

The existing domain controls enforce rights per source and field. The company response preserves separate direct and sector assessments and qualified contextual relations. Financial statements, company market analytics, index weights and forecasting remain with the corresponding owners. Both clients are optional. The output service has no publication queue or Kafka producer. This phase's verification grants authorize invented data only. See the [phase ledger](../status/phase-4.4a-r.2.md) for operational and external blockers.

## MBDC input boundary

GMIE pins the [published S1 contracts](phase-4.3c-upstream.md) from MBDC revision `136c1f8137abed3a53a4a896a983cac57a8e9db9`. The GMIE-owned, loopback verification consumer authenticates to its dedicated Kafka broker, verifies exact cluster and topic IDs and the canonical key, and invokes the established MBDC v1 decoder. Kafka records have partition and offset identities. GMIE stores the normalized revision and admitted position in one PostgreSQL transaction and establishes durable visibility in a subsequent commit witness. After an uncertain acknowledgment the reader restarts from the database's next position. Exact redelivery does not become a new economic observation. Gaps, unmatched lineage, incompatible routing and unauthorized inputs withhold further scoped progress. The installed scope and retention of the broker position have a separate authorization and erasure boundary.

The executable broker scenario verifies canonical NIFTY tick admission, restart, committed visibility and rejection of a fallback key. Existing decoder tests cover India VIX, finalized candle and correction contracts, and the rejection of replay or legacy evidence as accepted live-shaped input. Operational S1 TLS deployment and ACL qualification, independently verified instrument/session authority, and full end-to-end candle and correction processing are still needed. Production transport remains disabled. QFAE's released-summary port is optional. Its private shadow is out of scope, and absence produces missing S2 analytics.

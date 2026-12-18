# Operational quote evidence

Phase 4.4A-R.1 introduces a production-purpose boundary for the documented Upstox Global Full Quote V3 route. It uses the existing request builder, bounded Java HTTP transport, quote decoder and observation identity derivation. Exact installed route scope supplies the instrument, price basis, unit, definition, clock authority and applicable session. The route requires both a last-trade source time and a provider generation time. An observed previous-close field supplies no independent closing assertion. [Full Quote V3 contract](https://upstox.com/developer/api-documentation/get-full-market-quote/).

## Ownership and storage

| Database role | Scope |
| --- | --- |
| Dedicated database installer | Creates the database, five unprivileged roles, installation marker and schema ownership. Seeds qualified account budgets and immutable session route definitions. |
| `gmie_ops_migrator` | Owns the operational schema and its Flyway history. Migrates through the separate job profile. |
| `gmie_ops_authorizer` | Provisions and revokes exact owner-approval records. |
| `gmie_ops_rights` | Provisions permitted operations, expiry, credential editions, explicit revision attestations and recipient disclosure. |
| `gmie_ops_runtime` | Uses scoped read and fenced write functions. Direct evidence writes and direct reads of rights or credential tables are denied. |
| `gmie_ops_janitor` | Calls bounded purges and reads deletion counts and replay floors. |

The repository verifies the database, installation UUID, environment, schema owner, privilege restrictions and PostgreSQL commit timestamp setting before use. Operational migrations live in `db/gmie-operational`. Verification uses a distinct installation provisioned in the exact-labeled PostgreSQL fixture. The synthetic entitlement system and its existing two migrations retain their published boundaries.

An accepted edition and its checkpoint commit together. A subsequent transaction records the PostgreSQL commit time and the time GMIE actually witnessed it. The exact source and delivery clocks remain separate. As-of reads require both the edition commit and the actual witness transaction's commit to precede the cutoff. An unwitnessed or uncommitted edition remains unavailable. Redelivery uses the same observation identity, and recovery can witness previously committed rows without advancing the edition count again. Changed value or incompatible lineage under a previously admitted edition records a conflict without storing the conflicting source payload. As-of reads before a later known correction or conflict remain reproducible. A correction or withdrawal requires its own independently approved predecessor and evidence. Quote replies do not supply a verified provider correction mechanism.

Current route rights and PostgreSQL-authoritative expiry govern every read. Purge deletes expired or revoked evidence in bounded source groups, preserves the authorized replay floor and stores deletion counts without payloads. A smaller retention grant applies to existing records at read and purge time. Commit-timestamp evidence that has aged out before recovery yields unavailable evidence. The checkpoint describes admitted editions and their source watermark for one route. It supplies no full-instrument coverage guarantee.

## Admission, quotas and cancellation

Configuration selects an exact route UUID. The runtime requires a still-effective owner approval, a separately effective usage record, scoped processing and retention rights, a current credential edition, a compatible calendar session, and a bounded account quota before reserving a request. It resolves the mounted credential after the reservation and rechecks the fence before transport. PostgreSQL repeats applicable approval, credential, timing and fencing checks before accepting an edition.

Each provider account is represented by one stable UUID across all workers using the same operational database. A row-locked lease allocates the fence. Loss of the database suppresses further reservations. Expired ownership can be reassigned with a higher fence. Account windows are one second, one minute and 30 minutes. Dataset minute quotas aggregate over instrument routes on the account. A reserved attempt counts even if credentials fail or the connection drops. Authentication failure pauses that edition and a valid replacement edition can resume polling. HTTP 429 records an account cooldown and bounded backoff. The worker uses one in-flight request per instance. [Upstox rate limits](https://upstox.com/developer/api-documentation/rate-limiting/).

The reservation survives worker loss. If the process loses connectivity after the last fence check, a request already dispatched to the provider can still finish. The transport deadline, reserved quota and PostgreSQL acceptance fence bound the effect. Provider-side exactly-once delivery and complete external redelivery remain unverified. Operator use of several databases or several account UUIDs for the same provider account falls outside this coordination boundary.

## Input and output scope

The detached MBDC input port authenticates a distinct upstream credential, limits instruments and topics, and uses the pinned v1 validator for native identity, provider/source clocks, revisions and accepted-stream eligibility. The Spring verification profile invokes this port with invented evidence. Live MBDC transport, independently supplied live authorities and their operational journal path require further integration. Private QFAE summaries remain unavailable. [Pinned upstream inventory](../../contracts/phase-4.3c-upstream.md).

The operational Jakarta HTTP interface releases the authorized quote context to two independently authenticated audiences. Source permissions and recipient/field grants are enforced in the same database statement. The established versioned feature and constituent intelligence contracts are separately exercised through the Spring fixture with invented company, sector, macro and market evidence. A real company/sector/aggregate feature path through the new operational quote store requires further implementation. The platform's downstream consumers remain optional. [Operational output contract](../../contracts/operational-global-context.md).

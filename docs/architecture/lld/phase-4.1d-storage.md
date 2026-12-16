# Phase 4.1D fixture storage contract

Frozen before persistence implementation against `ff84c5e424a2588af081623fc00f5dc923edc072`. Independent entry review `GMIE-4.1A-R.1-IR-001`; storage follows ADR-007 through ADR-009.

| Boundary | Contract |
|---|---|
| Ownership | PostgreSQL 16, dedicated disposable logical database `gmie_fixture`, schema `gmie_fixture`, loopback with a dynamically issued port. The provisioner installs a random instance marker before GMIE can migrate or access business tables. |
| Migration | Flyway applies ordered, checksum-validated migrations under `gmie_fixture_migrator`. Schema creation, destructive commands and production activation are outside the application. |
| Runtime | An independent `gmie_fixture_runtime` login receives schema use, table-specific append/read permissions and scoped checkpoint/outbox updates. Credentials are disposable, supplied externally and excluded from logs. |
| Transactions | A bounded writer lock serializes each fixture write transaction. A successful batch commits journal evidence, dispositions and any permitted checkpoint together. Reads use a consistent database snapshot. |
| Authority | The evidence journal is authoritative. Qualified on-disk rows remain distinct from contextual eligibility and the output/outbox projection. The revision graph is reconstructed with the existing deterministic rules. |
| Cursors | Source/dataset/route/environment/partition scope plus writer generation and expected version. Ordered offsets must be contiguous. Opaque cursors are equality tokens. Polling progress is a strictly increasing watermark. Unresolved disposition blocks advancement. |
| Revision handling | One economic identity may hold distinct assertions. Identical evidence is idempotent, including after restart. Conflicts and late branches are retained within rights and evaluated deterministically. Revisions affect a historical view only once causally visible. |
| PIT clock | Record a conservative local PostgreSQL visibility witness by observing the committed row in a separate transaction. Its upper bound must precede the decision cutoff. Keep it distinct from source revisions, valid time, current authorization and producer/consumer durability. Unwitnessed rows are ineligible pending confirmation. |
| Rights | Only exact synthetic `FIXTURE_STORAGE` grants may authorize normalized retention, historical retention, stored research or publication preparation. Acquisition and fingerprinting require independent in-memory grants. All rights are evaluated under the current policy. |
| Cleanup | Bounded fixture expiry and owner-scoped cleanup. The expiry limit cannot increase on retry. Retention denial carries an anonymous disposition, without source IDs, fingerprints or payloads. Storage eligibility does not authorize real licensing, external transfer, or production analytics. |
| Outbox | Immutable eligible output and one stable outbox identity commit atomically. Retry is bounded and durable under a version check. Delivery remains unconnected to Kafka. |

## Implemented schema and authority

| Entity | Key and invariant |
|---|---|
| `evidence` | Identity key plus a unique logical identity, revision and authorized fingerprint tuple. Immutable typed normalized document, source/revision references, policy evidence and expiry. Distinct assertion fingerprints preserve conflicts. |
| `visibility` | One post-commit observation per journal row. Epoch nanoseconds preserve exact cutoff precision. The observation establishes local database visibility independently from all source, provider and downstream clocks. |
| `disposition` | Append-only deduplicated outcome per journal row and reason. Withheld, conflict, correction, withdrawal, reprint and duplicate evidence are independently queryable. Graph state can change as new, causally visible evidence arrives. |
| `anonymous_disposition` | Per-hour aggregate by policy reason or structural quality and coverage. A denied retention result carries neither a source-native key nor a payload-derived fingerprint. |
| `checkpoint` | Dataset and partition key with route/environment, fixed category, generation, version, typed progress and expiry. An unresolved batch pins the proposed cursor and ordered set of retained evidence references. A batch containing an evidence-free rejection seals the cursor until fixture cleanup. |
| `eligible_output` | Stable synthetic publication identity and unique evidence/contract version. Captures exact cutoff, valid time, temporal evidence through journal lineage and the authorization decisions used for preparation. |
| `outbox` | One transactional row per output. Contains owner generation, optimistic version, bounded attempt count, retry time and fixed error code. State can be loaded with current authorization after restart. |

Mermaid uses conceptual cardinality. The pending checkpoint reference array is checked against the actual evidence IDs and delivery order on retry. If cleanup removes one of those rows, the matching retry cannot advance the checkpoint.

```mermaid
erDiagram
    EVIDENCE ||--o| VISIBILITY : receives
    EVIDENCE ||--o{ DISPOSITION : records
    EVIDENCE ||--o{ ELIGIBLE_OUTPUT : supports
    ELIGIBLE_OUTPUT ||--|| OUTBOX : commits_with
    CHECKPOINT }o..o{ EVIDENCE : holds_pending_ids
```

## Atomic write and visibility

```mermaid
sequenceDiagram
    participant C as Fixture caller
    participant J as Journal transaction
    participant P as PostgreSQL
    participant V as Visibility transaction
    C->>J: Scope, synthetic delivery and optional cursor CAS
    J->>P: Lock fixture writer and qualify current rights
    J->>P: Append evidence and disposition
    alt All required dispositions resolved
        J->>P: CAS checkpoint
    else Evidence still unresolved
        J->>P: Record pending or sealed checkpoint
    end
    J->>P: COMMIT
    J->>V: Request visibility confirmation
    V->>P: Observe committed evidence on another connection
    V->>P: Insert conservative visibility witness and commit
    V-->>C: Return confirmed fixture operation
```

A failure before commit rolls back the complete write transaction. A failure after the write commit can leave a missing witness. Recovery scans a bounded scope and attaches a newly observed timestamp. It cannot backdate the witness. A checkpoint may already be durably advanced in this case because required acquisition dispositions committed before the interruption. Fixture callers resume from the persisted cursor and can independently confirm previously committed evidence.

Knowledge retrieval takes an explicit decision cutoff, valid time, use and optional comparable order position, then checks rights using current authorization time. It reconstructs from a bounded repeatable-read subject snapshot. A visibility witness must strictly precede the decision cutoff. Existing temporal and lineage qualification then applies. Complete absence and withheld/conflicting evidence remain separate. A late withdrawal never replaces the original release in an earlier knowledge view.

## Checkpoint and publication transitions

```mermaid
stateDiagram-v2
    [*] --> Open
    Open --> Open: Complete batch and advance CAS
    Open --> Pending: Lawfully retained unresolved disposition
    Open --> Sealed: Required disposition has no retainable evidence
    Pending --> Pending: Same retry remains unresolved
    Pending --> Open: Same evidence resolves and advances CAS
    Open --> Expired: Retention expires
    Pending --> Expired: Retention expires
    Sealed --> Expired: Retention expires
```

A mismatched generation, version, cursor kind, cursor value, or scoped source returns a stale/invalid outcome before writing. A replacement batch cannot jump a pending version. Acquiring an arbitrary new source generation over an existing checkpoint is deferred. A batch has at most 256 deliveries and the verification profile uses 32. One fixture-wide writer guard deliberately limits concurrency. JDBC connect/socket ceilings and per-transaction statement/lock timeouts bound stalled operations. PostgreSQL owns commit integrity and the application reports storage failure without exposing SQL data or credentials.

Preparing an eligible output and its outbox row is one transaction. An idempotent repeat returns the same owner-scoped identity, with immutable eligibility evidence from the first committed preparation. Local test acknowledgement and retry modify only the outbox with a version check. Terminal or stale attempts are rejected. Durable delivery, ordering between logical subjects, Kafka replay, retraction wire formats and consumer acknowledgements remain separate future contracts.

## Retention and operation

Raw provider payloads and arbitrary historical grants are outside the fixture. The runtime may insert and select journal data. It has explicit write grants for fixture operational state and executes a scoped expiry function. The expiry function uses database server time and deletes a whole logical subject when any retained assertion expires so deleting a successor cannot resurrect an earlier projection. Cascading cleanup includes disposition, visibility, eligible output and outbox. Pending checkpoint evidence and query expiry checks fail closed when necessary lineage expires. The fixture verifier tears down its own named resources. Expiry within the running fixture uses explicit `purgeExpired` calls. A production deletion scheduler, legal retention policy, crash qualification across infrastructure loss and backup/recovery remain deferred.

Dependencies remain Java 21 and Spring Boot 4.1.3. Its BOM selects PostgreSQL JDBC 42.7.14 and Flyway 12.4.0 with the explicit PostgreSQL dialect module. The fixture uses the foundation's pinned PostgreSQL 16.16 image. No framework-managed data source or automatic migration runs when the fixture is disabled. [Spring Boot dependency versions](https://docs.spring.io/spring-boot/4.1/appendix/dependency-versions/coordinates.html) · [Flyway PostgreSQL](https://documentation.red-gate.com/flyway/reference/database-driver-reference/postgresql-database) · [PostgreSQL transaction isolation](https://www.postgresql.org/docs/16/transaction-iso.html) · [PostgreSQL explicit locking](https://www.postgresql.org/docs/16/explicit-locking.html)

## Phase 4.1D-R.1 retention and conflict boundaries

Independent review `GMIE-4.1D-IR-001` led to additive migration V2. V2 retains the V1 checksum. The [remediation ledger](../../status/phase-4.1d-r.1.md) records the baseline and corrected PostgreSQL runs. The rules below govern V2.

| Boundary | V2 contract |
|---|---|
| Admission | The journal evaluates normalized and historical retention independently. The deadline is the earliest active grant expiration or database admission time plus the smallest permitted duration or configured maximum. Unknown or unenforceable conditions deny the operation. V2 retains both decisions with the immutable assertion. Duplicate delivery keeps the original deadline. |
| Physical expiry | PostgreSQL `clock_timestamp()` converted to epoch nanoseconds governs storage expiry. A deadline equal to storage time has expired. All assertions under a subject share the earliest physical access boundary, including across categories. Reads, recovery, checkpoint CAS, output preparation, and outbox transitions check expiry even before purge. |
| Other clocks | Policy evaluation uses the authorization clock. Source assertion clocks, valid time, and the consumer decision cutoff retain their domain meanings. The local post-commit witness remains conservative between PostgreSQL and the application clock. Synthetic retry scheduling uses the injected application clock. Neither controls physical retention. |
| Commit and dependent data | The application rechecks relevant authorization at the last write boundary against the supplied trusted policy snapshot. Deferred PostgreSQL constraints check storage expiry at commit. A checkpoint depends on its own two grants and every referenced subject. Output/outbox expiry also includes the preparation and research grants used to create the output. An internal preparation marker shares the evidence lifetime and prevents an independently expired output from being recreated. It carries no publication ID or output data. A tighter current policy can deny an operation without modifying earlier immutable policy evidence. |
| Purge and replay | Cleanup advances a monotonic dataset-level replay floor in the same transaction as subject deletion. An absent subject must have a source publication, actual release, or provider observation with trusted bounds, and all supplied source assertion bounds must start strictly after the applicable floor. New receipt or processing stamps alone do not satisfy the gate. The floor retains fixture provider/dataset configuration keys and a time, with no subject, fingerprint, or payload tombstones. After a dataset floor exists, opening another checkpoint requires a fresh polling watermark after that floor and at or before PostgreSQL time. Ordered and opaque restart coordinates lack this proof. V2 establishes a fixture-wide floor if V1 allocated an evidence ID or retained a checkpoint. |
| Category conflicts | Current cross-category qualification reads only a clock projection with expiring, admission-authorized internal research evidence. The projection carries no value, native observation reference, or source evidence reference. A late conflict whose required clocks and comparable ordering conclusively exclude it cannot rewrite an earlier view. Uncertainty, contradictory clocks, missing proof, or an unavailable projection causes withholding. A caller's own scope never authorizes the other category payload. |
| Existing V1 rows | V1 journal, checkpoint, and output rows lack V2 retention proof. The migration preserves their bytes and contains no cleanup. Runtime withholds those rows and the existing bounded fixture cleanup can remove them. Before cleanup their lineage still prevents reintroducing a superseded original. |

Permissions and recovery remain synthetic-only. A dataset floor deliberately prevents historical replay for an absent subject that lacks a provably fresh source assertion. The fixture has no live policy distribution or infrastructure restore authority.

## Phase 4.1C.0-R.1 context read compatibility

The explicit role form of `FixtureJournal.asOf` reads the existing native edition set and rechecks its role permission. It preserves original journal clocks and IDs and creates no durable projection or outbox record. The earlier role-scoped global encoding remains readable under its exact legacy policy. No migration or compatibility rewrite is involved. Existing PostgreSQL retention, purge replay floors, expiry and outbox tests remain applicable. New native v2 is ineligible for preparation under the prior outbox contract. [Native compatibility details](global-offline-normalization.md#phase-41c0-r1-native-observation-and-context-contracts).

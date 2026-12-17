# Implementation roadmap

Phases require explicit scope authorization and independent review. The older generalized numbering in 4.0A/B status records describes historical plans. The sequence below is the proposed 4.0C revision. Implementing a port or adapter, authorizing actual data access, fitting a research model, approving a downstream contract and activating an analytical feature each require separate evidence and authorization.

## Foundation and 4.0B review gates

The [local foundation closure](../status/phase-4.0a-r.1.md) and [source qualification](../status/phase-4.0b.md) preserve earlier verification. The latter records gaps and per-dataset rights. Offline literature evidence and working code cannot substitute for an approved source or independent review.

## 4.0C prerequisites

Review 4.0B gates, approved provider scope and upstream authority. Phase 4.0C provides proposed [HLD](../architecture/hld/design.md), [LLD](../architecture/lld/design.md), [contracts](../contracts/integration.md) and [research protocol](../financial-research/methodology.md) for external design review. The [phase report](../status/phase-4.0c.md) records current review status. The later 4.1A design approval and current implementation review gate are recorded below.

## Dependency-ordered implementation prompts

| Phase | Dependencies and preconditions | Scope, deliverable and evidence | Independent acceptance and explicit exclusions |
| --- | --- | --- | --- |
| 4.1A — Provider-neutral temporal/evidence foundation | Independent 4.0C acceptance, separately authorized scope, ownership and design freeze for clocks, identities, permissions and ports. | Implement minimal logical types and temporal/permission/capability gates, typed coverage, synthetic deterministic fixtures and source abstraction. Test replay boundaries, schema and entitlement denials. | Design/security reviewer signs clock and policy behavior. No provider network, business direction, production DB use or topic access. |
| 4.1D — Normalization, quality and durable storage | Accepted 4.1A, GMIE namespace and migration plan authorization, isolated DB and Kafka fixture if needed, contract for cursor/revisions. | Minimal bounded evidence journal, deterministic observation map/quality, checkpoint, outbox primitives and recovery test matrix. | Independent failure injection verifies immutable evidence, deduplication and rollback. No shared writes or live relay activation. Runs before 4.1B/C production-shaped ingestion. |
| 4.1B — Indian adapters by approved dataset | 4.1A/D, supported route, grant for desired action and authorized fixtures/auth, exact timing/version evidence. Deferred if no qualified Indian dataset. | Build first narrow schedule/actual/report adapter only for permissioned dataset, synthetic tests plus authorized observed fixtures, cutoff and error coverage. | Rights and temporal review by route. No broader Indian provider approval, news scraping, consensus claim or live activation by default. |
| 4.1C — Global adapters by approved key | 4.1A/D, Upstox exact instrument basis/key and account entitlements, storage and analysis rights and read-only scope. May advance before 4.1B if evidence is ready. | Narrow authorized REST numeric adapter, provider refresh gates, session provenance, age and continuity. Streaming separately justified if measured requirement. | Independent access/field checks, isolated account limits and representative timings. No full tick or global-news promises and no unsupported sources. |
| 4.2A — Event identity, classification and relevance | 4.1A/D, fixture taxonomy and permitted claim evidence. Adapter evidence required only for live classification. | Event graph, versioned effective clocks, schedules, novelty/duplicate/conflict, relevance evidence and abstention. | Independent scenario suite and temporal artifact audit. No numeric relevance or inferred causality. |
| 4.2B — Expectations and surprise | 4.2A, matched-clock dictionary. Case B/C can be specified and tested without observed consensus. Case A requires lawful verified expectations. | Distinct A/B/C classifications and provenance, comparable actual/prior fields, explicit standardization requirements and diagnostics. | Verify unsupported expectation stays unavailable. No synthetic consensus in real work and no activation absent coverage. |
| 4.2C — Context and alignment | 4.1A/D, scoped source data if authorized, S1 session/reference authority and optional released S2 contracts. | State roles, market session and quote ages, carry-forward, degraded context and lineage reuse. | Independent verification of no leakage, authentic scope and open/closed/drop behavior. No private S2 or new prediction targets. |
| 4.3A — Historical reconstruction | 4.1D and stable 4.2A/C semantics. Lawful archive and domestic evidence, frozen IDs and eligibility clock classes. | Deterministic replay, immutable manifests, availability and coverage audit, event/control cohorts. | Independent reproduction and temporal negative controls. No replay to production topics or invented original vintages. |
| 4.2D — Horizon-specific impact research scaffold | 4.2A–C and accepted 4.3A for empirical experiments. Preregister outcomes and clock anchors; descriptive fixture work can be isolated. | Controlled offline candidate models, observed-reaction vs inference output, explicit withheld magnitudes, cluster tests. | Independent research review, no production scoring or numbers presented as validated absent data. |
| 4.3B — Empirical validation and calibration | 4.3A and reviewed 4.2D candidates, enough lawful independent clusters and S3/S5 agreed targets, time cuts and capacity. | Locked temporal split, equivalence, regime/cutoff sensitivity, baseline/augmented empirical report and model version evidence. | Independent S8 and domain evaluation; no automatic activation on significance or no reliable sample. Final forecasting benefit requires actual S5 assessment. |
| 4.3C — Approved cross-service shadow integration | Wire/ACL/eligibility/fallback contract approved before integration. 4.1D and relevant feature evidence, 4.3B for empirical assessment payloads. | Shadow versioned Kafka integration, authorized S1/S2 references, S3 point-in-time joins and prepared S5 policy-compatible fallback. Typed lineage to S8 and separate risk path only if approved. | Independent consumer/recovery/retraction verification. No upstream changes or production eligibility until gated. Contract design may run earlier. |
| 4.4A — Operational reliability and performance | Relevant approved worker/adapter contracts and authorized GMIE-owned fixtures, separate workloads. | Measure full stage latency, throttling, failover, resource ceilings, burst and restart, replay isolation, vulnerability/security review and stale backlog behavior. | Independent operational acceptance against measured budgets. No shared benchmark or unsupported load target. |
| 4.4B — NIFTY live qualification | Owner approves per-dataset live access, full operational gates, independent architecture/security/integration review, accepted S3/S5/S8 evaluations or explicit risk-only S7 decision. | Observe real timing and coverage, shadow then narrowly scoped rollout/rollback, monitor drift and fallback with per-contract tolerances. | Only review-approved feature/roles eligible at runtime. No unapproved provider, alternate underlying, execution, autonomous retraining or change to horizons. |

Temporal and identity invariants precede provider-specific processing. Historical reconstruction and validation precede impact activation. Rights, allowed channel and supported clocks precede source activation. A blocked regime metric, consensus series, institutional source or news category does not block provider-neutral synthetic work. The phase report below records the current 4.1A disposition.

## Phase 4.1A execution and next gate

The design gate was cleared under **GMIE-4.0C-IR-001** for the approved Phase 4.1A subset. The [implementation report](../status/phase-4.1a.md) records the result and limitations. 4.1D remains dependent on independent 4.1A implementation approval, separately authorized storage/migration boundaries, a cursor and revision contract, and isolated durability verification. Provider-specific acquisition and production publication remain separate gated phases.

## Phase 4.1A-R.1 remediation gate

Independent review `GMIE-4.1A-IR-001` reproduced defects in source-update cutoff enforcement, operation authorization and contradictory causal ordering. The [remediation evidence](../status/phase-4.1a-r.1.md) is ready for independent re-review. Entry into 4.1D requires independent acceptance of the remediation and separate authorization, including GMIE storage and migration ownership, a revision and cursor contract, and isolated persistence and consumer-availability verification.

## Phase 4.1D current review gate

**GMIE-4.1A-R.1-IR-001** cleared bounded 4.1D entry at `ff84c5e424a2588af081623fc00f5dc923edc072` with a causal-revision regression prerequisite. See the [4.1D record](../status/phase-4.1d.md) and [storage contract](../architecture/lld/phase-4.1d-storage.md). Independent code, durability and architecture acceptance and separate authorization gate every subsequent implementation phase.

## Phase 4.1B.0 current gate

**GMIE-4.1D-R.1-IR-001** closed the synthetic foundation and authorized bounded Indian source qualification at `1d688b58dada8c424ae01eb58fb190bd1bc09af5`. The [offline qualification record](../status/phase-4.1b.0.md) covers RBI MPC and MoSPI headline CPI only. Independent review, dataset and route rights, verified operational schema and timing, and separate authorization remain prerequisites to real acquisition. Other Indian and global provider implementation has separate gates.

## Phase 4.1C.0 global qualification gate

The bounded global slice follows the accepted 4.1B.0 baseline. [Phase record](../status/phase-4.1c.0.md) and [global contract](../architecture/lld/global-offline-normalization.md) cover official documentation and synthetic offline behavior. Real Upstox work requires separate owner authorization and independent confirmation of selected key, basis, origin, clocks, history, access rights and eligible use. FRED/ALFRED remain blocked under existing rights decisions. The Phase 4.1C adapter scope above remains prospective. Phase 4.2A requires a separate independent review and owner authorization.

## Phase 4.1C.0-R.1 independent re-review gate

**GMIE-4.1C.0-IR-001** requires independent re-review of native identity, late correction visibility, versioned compatibility, and projected authorization. The [remediation ledger](../status/phase-4.1c.0-r.1.md) records execution evidence. Phase 4.2A, provider activation, native v1 import and any publication contract for native projections each require separate authorization.

## Phase 4.2A implementation review gate

The synthetic event slice entered under **GMIE-4.1C.0-R.1-IR-001**. See the [execution ledger](../status/phase-4.2a.md) and [implementation boundary](../architecture/lld/event-interpretation.md). Phase 4.2B, real-provider work, downstream publication and empirical interpretation remain separately gated.

## Phase 4.2A-R.1 independent re-review gate

The [remediation ledger](../status/phase-4.2a-r.1.md) records canonical continuity, cutoff-controlled identity adjudication, transition novelty and unchanged storage boundaries. Independent re-review under **GMIE-4.2A-IR-001** and separate owner authorization remain prerequisites for Phase 4.2B.

## Phase 4.2B implementation review gate

The synthetic actual-versus-expectation evaluator entered under independent acceptance **GMIE-4.2A-R.1-IR-001**. See the [implementation and verification report](../status/phase-4.2b.md). Phase 4.2C, empirical research, real provider acquisition and downstream integration each remain subject to independent acceptance and separate owner authorization.

## Phase 4.2B-R.1 re-review gate

The owner-authorized remediation answers **GMIE-4.2B-IR-001** at reviewed commit `c022208070da95ced5457c33c06fa86dd60bad35`. The [remediation and verification ledger](../status/phase-4.2b-r.1.md) records release-clock causality, native-series constraints and isolated PostgreSQL verification. Phase 4.2B remains pending independent acceptance. Phase 4.2C requires that acceptance and separate owner authorization.

## Phase 4.2C review gate

Entry acceptance **GMIE-4.2B-R.1-IR-001** applies to `93629e8bc3e3296a0758044f003aff0a00124eef` in the synthetic research scope. Phase 4.2C implements independent context cells, venue/session alignment, optional domestic dependencies and an ephemeral manifest. [Verification status](../status/phase-4.2c.md). Phase 4.3A, empirical experiments, provider activation and downstream integration require independent acceptance and separate owner authorization.

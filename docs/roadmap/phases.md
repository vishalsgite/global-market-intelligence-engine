# Implementation roadmap

Phases require explicit scope authorization and independent review. The older generalized numbering in 4.0A/B status records describes historical plans. The sequence below is the proposed 4.0C revision. Implementing a port or adapter, authorizing actual data access, fitting a research model, approving a downstream contract and activating an analytical feature each require separate evidence and authorization.

## Foundation and 4.0B review gates

The [local foundation closure](../status/phase-4.0a-r.1.md) and [source qualification](../status/phase-4.0b.md) preserve earlier verification. The latter records gaps and per-dataset rights. Offline literature evidence and working code cannot substitute for an approved source or independent review.

## 4.0C prerequisites

Review 4.0B gates, approved provider scope and upstream authority. Phase 4.0C provides proposed [HLD](../architecture/hld/design.md), [LLD](../architecture/lld/design.md), [contracts](../contracts/integration.md) and [research protocol](../financial-research/methodology.md) for external design review. The [phase report](../status/phase-4.0c.md) records current review status. The later 4.1A design approval and current implementation review gate are recorded below.

## Phase 4.1E operational ingestion gate

[Phase 4.1E](../status/phase-4.1e.md) follows independent acceptance of 4.1B.1 + 4.1C.1-R.1. It integrates the accepted acquisition, normalization, isolated journal and intelligence contracts through bounded scheduled and explicit fixture lanes. Independent review covers scoped payload disposition, durable progress, rights, cancellation and historical replay. Live access, real retained populations, production ingestion, publication and empirical studies retain their separate gates.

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
| 4.2C.1 — Constituent universe and entity authority | Independent acceptance of 4.2C-R.1 and separate owner authorization. Invented membership fixtures can run without the new engine. | Versioned effective and known-dated NIFTY 50 references, stable company IDs, aliases, sector/subsector assignments, bounded relationships and strict historical universe enforcement. | Verify additions, removals, alias ambiguity, related-entity scope and unavailable membership. The Constituent Intelligence Engine remains the proposed production membership/weight authority. |
| 4.2C.2 — Company and sector news evidence | Accepted 4.2C.1 scope controls and reviewed coverage/rights contracts. Synthetic fixtures and actual route qualification progress separately. | Provider-neutral domestic/international news evidence and acquisition planning, entity association, source coverage, event lifecycle, novelty, duplicate/syndicated reports, updates, corrections, denials, conflicts and chronological eligibility. | Independently test missing, no qualifying event, failed monitoring and restricted scope. Qualify actual routes, retention and permitted processing separately. |
| 4.2C.3 — Company and sector sentiment interpretation | Accepted 4.2C.1–2 synthetic evidence boundaries. | Versioned text interpretation, entity and sector sentiment, materiality, severity, urgency, novelty, uncertainty and transmission hypotheses. | Use raw invented text and ambiguous or mixed-entity examples. Withhold unsupported attribution and empirical causal direction or calibrated price estimates. |
| 4.2C.4 — Constituent Intelligence Engine consumer boundary | Accepted 4.2C.1–3 contracts and separate owner authorization. | Versioned logical retrieval and representative in-process consumer fixtures, bounded as-of scope, evidence lineage, coverage, revisions and degraded-context behavior. | Review independently. Actual downstream access, wire contracts and operation remain separately gated. |
| 4.3A — Historical reconstruction | 4.1D, stable 4.2A–C.4 semantics, lawful archive and domestic evidence, frozen IDs and eligibility clock classes. | Deterministic replay, immutable manifests, availability and coverage audit, event/control cohorts and historical constituent/sector intelligence based on effective and then-known membership and relationship evidence. | Independently reproduce temporal negative controls. Qualify the historical constituent feature population or record the blocking evidence gaps. |
| 4.2D — Horizon-specific impact research scaffold | Accepted context and constituent semantics through 4.2C.4. Preregister outcomes and clock anchors. Empirical experiments require accepted 4.3A constituent-inclusive populations. | Controlled offline candidate models with separately labeled observed reactions, inference, withheld magnitudes and cluster tests. | Independent research review. Descriptive fixtures can be isolated from actual data and scoring. |
| 4.3B — Empirical validation and calibration | Accepted 4.3A historical feature population includes qualified constituent and sector intelligence. Reviewed 4.2D candidates, lawful independent clusters and S3/S5-agreed evaluation. | Locked temporal split, equivalence, regime/cutoff sensitivity, baseline/augmented ablation and model version evidence. | Independent S8 and domain evaluation. No automatic activation. Forecast benefit requires actual S5 assessment. |
| 4.3C — Upstream integration and independent consumer readiness | Accepted Phase 4.1E and authorized offline contract inspection. Independently qualified membership and released upstream authority remain prerequisites for use. | Detached S1 input decoding, optional released S2 context port and GMIE-owned versioned output contracts. Isolated consumer and recovery verification. | Independently review cutoff, entitlement, retraction, expiry and outage. Service 3 and the Constituent Intelligence Engine are future recipients. Standalone GMIE completion is independent of their implementation and deployment. Real connections and empirical payloads retain their separate gates. [Status](../status/phase-4.3c.md). |
| 4.4A — Standalone operationalization and pre-live qualification | Accepted 4.3C and isolated GMIE ownership | Spring lifecycle, bounded authenticated output, disabled quote configuration rehearsal and journal-backed operational fixture evidence. [Phase ledger](../status/phase-4.4a.md). | Review remaining production engineering separately from provider rights and empirical dependencies. Standalone completion is independent of future downstream consumer deployment. |
| 4.4A-R.1 — Production engineering remediation | Reviewed 4.4A baseline and no-egress verification. | Operational Upstox quote candidate, least-privilege evidence, durable quotas, scoped HTTPS context and fixture read optimization. [Remediation ledger](../status/phase-4.4a-r.1.md). | Resolve the remaining source-specific production integration and independent review gates before live acquisition. |
| 4.4A-R.2 — Operational intelligence integration | Reviewed R.1 baseline and isolated GMIE ownership | Multi-route account scheduling, forecast freshness, checkpoint expiry, normalized PostgreSQL evidence, authorized intelligence exchange and an isolated MBDC broker. [R.2 ledger](../status/phase-4.4a-r.2.md). | Independent re-review, production authority bindings, actual input qualification and representative performance gates remain prerequisites. Neither downstream deployment is a prerequisite. |
| 4.4A-R.3 — Production intelligence closure | Reviewed R.2 revision and isolated GMIE authorization | Approved quote plans, exact worker-to-output evidence, independently authenticated MBDC scope and verified-calendar read. [R.3 ledger](../status/phase-4.4a-r.3.md). | Qualify the remaining production interpretation and integration work independently. Separate owner authorization gates actual data access. |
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

## Phase 4.1B.1 + 4.1C.1 provider readiness gate

Entry accepted under **GMIE-4.3A-4.2D-R.1-IR-001**. The [runtime and adapter verification](../status/phase-4.1b.1-4.1c.1.md) covers offline readiness only. Next gates require independent review, route and use-specific entitlement, operator-scoped activation authorization, and actual response, timing, cost and retention verification. Historical population and empirical Phase 4.3B remain separate.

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

## Phase 4.2C-R.1 and the constituent intelligence gate

The remediation under **GMIE-4.2C-IR-001** is subject to independent re-review. Phases 4.2C.1, 4.2C.2, 4.2C.3 and 4.2C.4 are mandatory planned work after that acceptance and separate owner authorization. The historical constituent feature population precedes empirical evaluation. The unfinished company engine is not a dependency for isolated GMIE synthetic implementation. Actual acquisition, retention, automated processing, ML use and downstream delivery still require independently qualified rights and scope. [Remediation and verification](../status/phase-4.2c-r.1.md).

## Phase 4.2C.1 synthetic implementation review gate

Entry acceptance **GMIE-4.2C-R.1-IR-001** applies to `192e95be851e5d87f8597dff617dcdcd1649a825`. Phase 4.2C.1 implements reference qualification, exact aliases, sector/relationship association and the independent target gate in fixtures. [Execution ledger](../status/phase-4.2c.1.md). Phase 4.2C.1-R.1 remediates the temporal ambiguity finding under **GMIE-4.2C.1-IR-001**. Independent acceptance **GMIE-4.2C.1-R.1-IR-001** applies to `cb6661dfd620a1910d91d4267bfa762745ba0640`. [Remediation ledger](../status/phase-4.2c.1-r.1.md).

The combined synthetic 4.2C.2 and 4.2C.3 implementation provides news evidence, interpretation and coverage. **GMIE-4.2C.2-4.2C.3-R.1-IR-001** accepted `68d1f46e2bcf893c198d7ec74475023ef2ccdcb6` for this bounded scope. The source-route matrix records actual access and rights blockers. [Execution and route qualification](../status/phase-4.2c.2-4.2c.3.md).

## Phase 4.2C.4 synthetic consumer exchange

The fixture exchange supports bounded as-of company and sector requests, minimized evidence, typed coverage, lifecycle and scoped context references. Phase 4.2C.4-R.1 closed the assertion-binding findings. **GMIE-4.2C.4-R.1-IR-001** accepted `c6bb50973c7a29beeffea182ca1d941c49d9c266` within synthetic scope. [Remediation ledger](../status/phase-4.2c.4-r.1.md). Real downstream access remains separately gated. [Execution ledger](../status/phase-4.2c.4.md).

## Combined 4.3A and 4.2D synthetic implementation

The verified 4.3A synthetic reconstruction precedes 4.2D outcome consumption. The **GMIE-4.3A-4.2D-IR-001** follow-up closes the synthetic research-leakage and outcome-authority findings pending independent re-review. [Remediation ledger](../status/phase-4.3a-4.2d-r.1.md). The real historical population is blocked. Phase 4.3B requires qualified, lawful constituent-inclusive cohorts and separate approval. Production readiness requires the existing downstream and operational gates. [4.3A reconstruction](../status/phase-4.3a.md) · [4.2D scaffold](../status/phase-4.2d.md) · [Historical readiness](../financial-research/historical-data-readiness.md).

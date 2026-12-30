# Requirements and traceability

[GMIE-01 acceptance, source pins and outstanding work by requirement](gmie-01.md) refine the requirements below.

[Provider acquisition, authorization and fixture verification trace](../status/phase-4.1b.1-4.1c.1.md#executed-scenarios) · [Lifecycle and current-constituent remediation trace](../status/phase-4.1b.1-4.1c.1-r.1.md#verification)

GMIE exists to assess whether external developments add timely, financially meaningful information for NIFTY prices, volatility, liquidity, tail risk or forecast reliability. Use cases include an unexpected MPC decision, an exchange rule affecting liquidity, an overnight energy shock, an earnings release with meaningful index exposure, and a degraded source requiring safe fallback. An absence of eligible evidence is a legitimate outcome.

Active prediction scope is NIFTY 50 spot, configured NIFTY futures and individual configured NIFTY calls and puts. India VIX is contextual. BANKNIFTY has no active dependency, signal, target or subscription. External global instruments are inputs. One shared codebase can accommodate a different underlying after explicit configuration and qualification. The established prediction windows are 1, 3, 5, 10, 15 and 25 minutes. The separately configured research range includes remaining session, overnight and next-open context up to one trading day under an explicit convention. Production horizons come from downstream contracts.

GMIE's remit excludes domestic market collection, pricing and Greeks, final feature joins and labels, forecasting, trading recommendations, execution and final risk decisions. Low latency, accuracy, reproducibility, failure isolation and affordable single-developer operation guide infrastructure choices. The source budget target is INR 0 per month. Rights and actual cost remain source- and account-specific.

| ID | Requirement | Design and future implementation | Test and acceptance evidence |
| --- | --- | --- | --- |
| R01 | Standalone identity, readiness, metrics, structured logs and validated NIFTY scope | [Architecture](../architecture/hld/design.md), foundation application and profiles | [Baseline verification](../status/phase-4.0a.md) |
| R02 | Eight-source external data quality and acquisition rights | [Registry](../data-providers/registry.md), 4.0B qualification, 4.1A-R.1 policy gates, 4.1B/4.1C acquisition and 4.1D evidence journal | Official source records, allowed-use approval, real redacted fixtures, stale and outage tests |
| R03 | Global quotes, currency, commodity, sessions and shocks | [Taxonomy](../financial-research/taxonomy.md), 4.1C global adapters and 4.2C/4.2D context and impact research | Identity, units, freshness, gap, holiday and shock holdout fixtures |
| R04 | Indian and global macro, scheduled surprises and regulatory changes | [Taxonomy](../financial-research/taxonomy.md), 4.1B Indian adapters and 4.2A/4.2B event classification and surprise | Dates and vintages, late and amended notices, policy-versus-value distinctions |
| R05 | Institutional reports, corporate catalysts and effective exposure | [Taxonomy](../financial-research/taxonomy.md), 4.1B/4.2A/4.2C and R11 for mandatory constituent coverage | Provisional versus final flow, aggregate scope, membership and exposure as of event and cutoff |
| R06 | Qualified financial text, novelty, relevance, impact and separate no-impact states | [Methodology](../financial-research/methodology.md), 4.2A–4.2D and 4.3B | Labeled conflict/duplicate/stale fixtures, component uncertainty and held-out assessment |
| R07 | Immutable availability, late correction and live/replay isolation | [Temporal model](../temporal-model/point-in-time.md), 4.1A-R.1, 4.1D and 4.3A | Deterministic manifests, known-as-of replay, rejection and publication fences |
| R08 | Reproducible event research and controlled activation | [Methodology](../financial-research/methodology.md), 4.3A/4.3B and 4.4B | Eligible historical coverage, control windows, walk-forward, ablation and rollback drills |
| R09 | Async interoperability, urgent evidence and domestic fallback | [Contracts](../contracts/integration.md), 4.0B, 4.3C and 4.4B | Owner-approved schemas, contract tests, S7 risk drills and S3/S5 fallback qualification |
| R10 | Resource, rights and security isolation | [Runbook](../operations/runbook.md), [security](../../SECURITY.md), 4.1A-R.1, 4.1D and 4.4A/4.4B | Local infra evidence, future quota, blast radius, failure and capacity tests |

## Phase 4.4A operational trace

R01, R07, R09, R10 and R11 have scoped evidence in the [standalone acceptance ledger](../status/phase-4.4a.md) for a Spring-managed synthetic lifecycle, a guarded acquisition owner, retained point-in-time reads and separate authenticated consumer routes. Real storage, production transport and rights, actual coverage and empirical evaluation remain separate gates.

## Phase 4.1A foundation trace

The [phase trace](../status/phase-4.1a.md#implementation-and-verification-trace) maps provider abstraction, entitlement, temporal precision, identity, quality, coverage, configuration and synthetic processing to classes and behavioral tests. At 4.1A, a positive result applies only to bounded synthetic evidence. No provider, prediction, publication or durable storage capability is granted by this phase.

## Phase 4.1A-R.1 review trace

`GMIE-4.1A-IR-001` adds regression and matrix evidence for R02, R07 and R10. The [remediation report](../status/phase-4.1a-r.1.md) records the three reproductions, their resolved behavior and the remaining 4.1D gates. See the [dependency-ordered roadmap](../roadmap/phases.md#dependency-ordered-implementation-prompts) for authorizations and exit criteria.

## Phase 4.1D fixture trace

The [4.1D evidence ledger](../status/phase-4.1d.md) maps R02, R07 and R10 to exact dataset retention, normalized evidence, known-as-of revision checks, checkpoint CAS and PostgreSQL failure-injection coverage. R09 and 4.3C streaming and downstream delivery remain independently gated. The [storage contract](../architecture/lld/phase-4.1d-storage.md) records boundaries cleared under GMIE-4.1A-R.1-IR-001.

## Phase 4.1C.0 global qualification trace

| Requirements | Phase evidence | Next gate |
|---|---|---|
| R02, R10 | [Global dossiers and verification ledger](../status/phase-4.1c.0.md) exercise synthetic isolation and preserve all real-provider holds. | Verify actual per-key read-only coverage and written rights before separate acquisition authorization. |
| R03 | [Global normalization contract](../architecture/lld/global-offline-normalization.md) maps explicit basis, currency, unit, clock, calendar version and market role. | Qualify actual source identity, vendor price and session semantics, then measure latency and evaluate horizon-specific relevance. |
| R04, R08 | [Research prerequisites](../financial-research/global-market-prerequisites.md) document possible NIFTY and derivative effects, evidence gaps and lawful evaluation controls. | Qualified domestic controls, lawful histories and empirical evaluation. |
| R07 | Synthetic cutoff and revision tests and isolated PostgreSQL restart verification preserve earlier views. | Qualify source update, revision and actual consumer-availability evidence on an approved path. |

## Phase 4.2A trace

R03, R04 and R05 use preserved market and release metadata, versioned event fields, explicit scope and eligible exposure. R06 has bounded fixture-only identity, reconciliation, novelty and qualitative relevance. R07 and R10 are covered by independent authorization, session/cut evidence, tombstone visibility, journal expiry and replay tests. Predictive value, expectation verification, exposure authority, transport and empirical assessment require subsequent authorization. [Scenario ledger and executed verification](../status/phase-4.2a.md).

## Phase 4.2B trace

R02 and R10 retain exact entitlement, expiry and isolated-storage gates. R04 and R06 now cover synthetic source-verified actual, comparable previous, independent expectation and exact surprise arithmetic with an explicitly unavailable empirical result. R07 covers original/revised cutoffs, versioned outcome identities and conservative publication, receipt and durable visibility. [38-scenario ledger and verification](../status/phase-4.2b.md).

## R11 Mandatory NIFTY 50 constituent and sector intelligence

Phase 4.2C.1 implements the synthetic membership, entity and scope gate. The combined 4.2C.2 and 4.2C.3 phase implements synthetic news and interpretation for the effective NIFTY 50 company population and qualified sector and subsector context. Phase 4.2C.4 implements the in-process synthetic consumer contract. Actual downstream access remains separately gated. [Logical exchange contract](../contracts/constituent-consumer.md). Keep identity, alias, sector, membership, weight references and relevant business relationships versioned and effective-dated. Historical eligibility requires both applicability and availability at the decision cutoff. Suppliers, customers, competitors, parents, subsidiaries, overseas peers and other evidenced relationships may provide context. Independent tracking and assessment targets are limited to effective NIFTY 50 members. No current company list is hardcoded. The forecast underlying remains NIFTY, with the existing India VIX context and inactive BANKNIFTY.

Mandatory evidence includes domestic and international company news, sector developments, company- and sector-level text sentiment, corporate results announcements and qualitative guidance, management/ownership/governance changes, regulatory and legal developments, corporate actions and M&A, material contracts and customer/supplier news, disruptions and recoveries, and international policy, trade, demand, competition and supply-chain developments. Preserve event and session relevance, novelty, materiality, severity, urgency, uncertainty, source coverage, syndication and updates, corrections, denials, withdrawals, conflicting reports and missing-news versus known no-event semantics. Text interpretation and transmission hypotheses are separate from market response and empirically validated predictive impact.

GMIE owns permitted external discovery and acquisition, evidence qualification, entity and sector association, news/event interpretation, sentiment, contextual relevance, novelty and lineage, materiality and urgency descriptions, coverage and external intelligence outputs. The Constituent Intelligence Engine owns company market data and candles, financial-statement extraction/normalization, ratios and valuation, technical/price-volume calculations, membership and weight authority, index contribution and breadth, combining company analytics with GMIE evidence and its downstream feature contract. GMIE consumes membership references only when separately authorized and uses invented references for isolated synthetic development. Existing RBI, CPI and other macro expectation and surprise functions remain scoped to their existing series. Company financial-statement processing, earnings-surprise arithmetic, valuation and price forecasting stay outside GMIE.

Acceptance includes strict historical universe and alias tests, raw ambiguous/mixed-entity text fixtures, replay and coverage negative controls, and a representative consumer contract. Qualified constituent and sector intelligence must be present in the 4.3A historical feature population before 4.3B empirical evaluation. Documentation of a provider's news endpoint supplies neither acquisition permission nor retention, automated-processing or ML rights. Each real source, route and purpose needs separate qualification and authorization. [Planned dependencies](../roadmap/phases.md).

## Phase 4.3C trace

R03, R04, R07, R09 and R11 use verified upstream contract discovery, a detached S1 decoder, optional synthetic S2 context and a bounded GMIE-owned fixture exchange for exactly scoped consumer views. [Upstream inventory](../contracts/phase-4.3c-upstream.md), [consumer schemas and behavior](../contracts/phase-4.3c-consumers.md), [executed status](../status/phase-4.3c.md).

## Phase 4.1E trace

R03, R04, R07, R09 and R11 use the [operational fixture contract](../architecture/lld/operational-ingestion.md) for independently gated transport, typed normalization, durable progress and internal assessment. The [verification ledger](../status/phase-4.1e.md) distinguishes transport and publisher authority, real-source readiness, and historical reconstruction.

## Phase 4.3A and 4.2D trace

R03–R08 and R11 are exercised in the synthetic reconstruction and descriptive study. Existing event, context, surprise and constituent authorities supply the manifest. An independent outcome lane measures configured horizons. Historical pins, coverage masks, calendar windows and chronological allocation are fixture-verified. Real R11 historical population coverage remains blocked on licensed company/sector archives and approved upstream authority. [Architecture](../architecture/lld/historical-market-impact.md) · [4.3A verification](../status/phase-4.3a.md) · [4.2D verification](../status/phase-4.2d.md).

## Phase 4.2C trace

R03, R07 and R09 use the [context and authority contract](../architecture/lld/context-alignment.md) and [executed alignment ledger](../status/phase-4.2c.md). The owner-authorized implementation scope here is synthetic point-in-time data composition. Domestic runtime inputs, historical reconstruction, published interoperability and empirical controls retain their own gates.

## Phase 4.2C.1 R11 trace

The [synthetic authority contract](../architecture/lld/constituent-authority.md) and [executed phase ledger](../status/phase-4.2c.1.md) cover the R11 membership, identity, sector and relationship gate. The reference contract validates separate effective and knowledge dates, and its planning result limits independent targets to qualified direct constituent subjects. Actual membership completeness, source/news acquisition, interpretation, sentiment and downstream delivery remain separate R11 gates.

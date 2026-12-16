# Requirements and traceability

GMIE exists to assess whether external developments add timely, financially meaningful information for NIFTY prices, volatility, liquidity, tail risk or forecast reliability. Use cases include an unexpected MPC decision, an exchange rule affecting liquidity, an overnight energy shock, an earnings release with meaningful index exposure, and a degraded source requiring safe fallback. An absence of eligible evidence is a legitimate outcome.

Active prediction scope is NIFTY 50 spot, configured NIFTY futures and individual configured NIFTY calls and puts. India VIX is contextual. BANKNIFTY has no active dependency, signal, target or subscription. External global instruments are inputs. One shared codebase can accommodate a different underlying after explicit configuration and qualification. The established prediction windows are 1, 3, 5, 10, 15 and 25 minutes. The separately configured research range includes remaining session, overnight and next-open context up to one trading day under an explicit convention. Production horizons come from downstream contracts.

GMIE's remit excludes domestic market collection, pricing and Greeks, final feature joins and labels, forecasting, trading recommendations, execution and final risk decisions. Low latency, accuracy, reproducibility, failure isolation and affordable single-developer operation guide infrastructure choices. The source budget target is INR 0 per month. Rights and actual cost remain source- and account-specific.

| ID | Requirement | Design and future implementation | Test and acceptance evidence |
| --- | --- | --- | --- |
| R01 | Standalone identity, readiness, metrics, structured logs and validated NIFTY scope | [Architecture](../architecture/hld/design.md), foundation application and profiles | [Baseline verification](../status/phase-4.0a.md) |
| R02 | Eight-source external data quality and acquisition rights | [Registry](../data-providers/registry.md), qualifications 4.0B and canonical evidence 4.1 | Official source records, allowed-use approval, real redacted fixtures, stale and outage tests |
| R03 | Global quotes, currency, commodity, sessions and shocks | [Taxonomy](../financial-research/taxonomy.md), numerical lane 4.2 and context assessment 4.5 | Identity, units, freshness, gap, holiday and shock holdout fixtures |
| R04 | Indian and global macro, scheduled surprises and regulatory changes | [Taxonomy](../financial-research/taxonomy.md), scheduled-event lane 4.3 | Dates and vintages, late and amended notices, policy-versus-value distinctions |
| R05 | Institutional reports, corporate catalysts and effective exposure | [Taxonomy](../financial-research/taxonomy.md), 4.4 | Provisional versus final flow, aggregate scope, membership and exposure as of event |
| R06 | Qualified financial text, novelty, relevance, impact and separate no-impact states | [Methodology](../financial-research/methodology.md), 4.5 | Labeled conflict/duplicate/stale fixtures, component uncertainty and held-out assessment |
| R07 | Immutable availability, late correction and live/replay isolation | [Temporal model](../temporal-model/point-in-time.md), 4.1 and 4.6 | Deterministic manifests, known-as-of replay, rejection and publication fences |
| R08 | Reproducible event research and controlled activation | [Methodology](../financial-research/methodology.md), 4.6–4.7 | Eligible historical coverage, control windows, walk-forward, ablation and rollback drills |
| R09 | Async interoperability, urgent evidence and domestic fallback | [Contracts](../contracts/integration.md), 4.0B and 4.6–4.7 | Owner-approved schemas, contract tests, S7 risk drills and S3/S5 fallback qualification |
| R10 | Resource, rights and security isolation | [Runbook](../operations/runbook.md), [security](../../SECURITY.md), 4.1–4.7 | Local infra evidence, future quota, blast radius, failure and capacity tests |

## Phase 4.1A foundation trace

The [phase trace](../status/phase-4.1a.md#implementation-and-verification-trace) maps provider abstraction, entitlement, temporal precision, identity, quality, coverage, configuration and synthetic processing to classes and behavioral tests. At 4.1A, a positive result applies only to bounded synthetic evidence. No provider, prediction, publication or durable storage capability is granted by this phase.

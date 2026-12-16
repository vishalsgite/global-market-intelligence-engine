# Implementation roadmap

Each phase requires explicit scope approval. Phase completion advances the evidence gate and does not authorize the next phase by itself.

| Phase | Deliverable | Exit gate |
| --- | --- | --- |
| 4.0A Project foundation | Isolated project, Spring Boot/Maven, configuration, Docker, architecture, source discovery, harness and baseline tests | Documented build/runtime evidence, isolated ports and open issues |
| 4.0B Detailed source and contract qualification | Endpoint and field audit, permissions, cost, entitlement, owner-supplied credentials if available, redacted real fixtures, reconciliation with S1/S2/S3/S7/S8 and final ADRs | Owner review and an explicit qualified or disabled disposition per route and source; no assumed access |
| 4.1 Core processing | Adapter abstractions, immutable canonical evidence journal, validation, source health, idempotency, durable outbox and error recovery | Failure-point, quarantine, provenance and replay-fence tests |
| 4.2 Global numerical intelligence | Approved GIFT NIFTY, currency, crude and other qualified observations, calendars and numerical quality | Correct identity, units, clocks, sessions, gap and delay measurement |
| 4.3 Economic and regulatory | Scheduled releases, policy and macro, official regulatory notices and revisions | Effective-date, publication, correction and fiscal/regulatory classification fixtures |
| 4.4 Institutional and corporate | Reports, constituents, sector exposure, filings and earnings | Aggregate scope, report versions and historical membership/weight validation |
| 4.5 Market intelligence and impact | Taxonomy, bounded financial NLP, novelty, conflict, shock, expectations, historical analogs, reaction tracking, impact and evidence states | Reviewed labeled fixtures, uncertainty and no unconditional impact rules |
| 4.6 Historical research and integration | Eligible history, as-of reconstruction, deterministic replay, event research, S1/S2 context and S3/S7/S8 shadow delivery under verified contracts | No leakage, no production replay alerts, reproducible manifests and shadow consumer confirmation |
| 4.7 Qualification and production readiness | Authorized live access, data/temporal/recovery/integration tests, measured benchmarks, out-of-sample and ablation, controlled feature activation | S3/S5/S8 forecast approval, independent S7 risk approval if applicable, operations and rollback signoff |

## Foundation and 4.0B review gates

Local foundation verification and residual limitations are recorded in the [closure report](../status/phase-4.0a-r.1.md). Offline source research and later production implementation have separate authorization and evidence gates.

## 4.0C prerequisites

The [4.0B report](../status/phase-4.0b.md) documents the authorized offline research. Its evidence does not close publication, independent review, full vulnerability scan, rights or authenticated account gates. The [4.0A-R.1 report](../status/phase-4.0a-r.1.md) records local Docker qualification, which does not need repeating for docs-only changes. For 4.0C, obtain separate owner authorization and independent review disposition, settle the research and integration questions in the [4.0B report](../status/phase-4.0b.md#40c-review-prerequisites), and carry each blocked route forward disabled.

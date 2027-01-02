# Global Market Intelligence Engine

[Veryathis context and service boundaries](docs/project/VERYATHIS_CONTEXT.md) · [GMIE roadmap and release gates](docs/project/GMIE_ROADMAP.md) · [GMIE-02C status](docs/status/gmie-02c.md)

This service is part of **Veryathis**. Develop from `C:\Users\vshls\Veryathis\global-market-intelligence-engine` and publish through `origin` to [the primary GitHub repository](https://github.com/vishalsgite/global-market-intelligence-engine). Keep owner-local configuration and evidence out of Git.

GMIE is Zerored Service 4. It will qualify external evidence that may add predictive or risk information for NIFTY 50, configured NIFTY futures and configured NIFTY CE and PE contracts. India VIX remains S1-owned domestic context. External instruments supply context. The current deployment admits only NIFTY as the primary underlying.

**[GMIE-04B.3 domestic releases](docs/status/gmie-04b3.md)** · [Official sources, limitations and rights](docs/data-providers/04b3-domestic.md) · [Synthetic review and recovery](docs/operations/configuration.md#gmie-04b3-domestic-releases)

**[GMIE-04B.2 constituent news](docs/status/gmie-04b2.md)** · [B005 evidence and restrictions](docs/data-providers/04b2-news.md) · [Offline news configuration](docs/operations/configuration.md#gmie-04b2-constituent-news). A checked listing can still have unknown article coverage.

**[GMIE-04B.1 global market implementation](docs/status/gmie-04b1.md)** · [Upstox contracts and instrument coverage](docs/data-providers/04b1-upstox.md) · [Offline configuration](docs/operations/configuration.md#gmie-04b1-global-market-fixtures). Invented observations only.

**[GMIE-04A financial intelligence decisions](docs/status/gmie-04a.md)** · [Owner accounts and costs](docs/data-providers/04a-selection.md) · [Catalogue check](scripts/check-04a.py). All external acquisition stays disabled. No purchase or registration is needed for offline development.

**[GMIE-03D capacity evidence](docs/status/gmie-03d.md)** separates fresh observations, repeated deliveries, exclusions and actual visibility. The published rates are isolated measurements. Capacity acceptance and live activation remain open.

**[GMIE-03C recovery evidence](docs/status/gmie-03c.md)** covers restoration, historical visibility, checkpoint and generation continuity and whole-process pauses. Read the [new installation and recovery procedure](docs/operations/runbook.md#gmie-03c-recovery) before a V18 upgrade. Real acquisition remains disabled.

**[GMIE-03B process resilience](docs/status/gmie-03b.md)** covers independent JVMs, transaction and network interruptions, deadline accounting and the V17 witness query. See [recovery](docs/operations/runbook.md#gmie-03b-process-recovery) before interpreting a dropped response or a partial news cycle.

**[GMIE-03A offline performance](docs/status/gmie-03a.md)** measures JDBC setup, supervised replay, checkpoint latency and distinct news checks. See the [runtime pool](docs/operations/configuration.md#gmie-03a-runtime-connections) and [pressure response](docs/operations/runbook.md#gmie-03a-performance-triage). All acquisition remains off by default. Measured fixture capacity does not authorize a deployment.

**[GMIE-02C](docs/status/gmie-02c.md) keeps activation on hold.** The optional MBDC supervisor uses explicit Kafka assignments, V16 fenced PostgreSQL writes and bounded recovery. Review [settings](docs/operations/configuration.md#gmie-02c-supervised-reader) and [recovery](docs/operations/runbook.md#gmie-02c-reader-recovery) before upgrading.

[GMIE-02B](docs/status/gmie-02b.md) covers the prior authority changes. V13 fixes the [GMIE-02A](docs/status/gmie-02a.md) historical visibility gap. V14 and V15 bind domestic journal writes to the authorized source, definition, interval and delivery. S1 transport evidence remains ineligible for analytics. See the [time and recovery rules](docs/temporal-model/point-in-time.md#gmie-02a-retained-evidence) before migrating. Start with the [requirements and verification register](docs/requirements/gmie-01.md), [execution and defects](docs/status/gmie-01.md) and [pre-live matrix](docs/testing/gmie-01.md). Approved v2 provides a restricted current index quote projection with explicit coverage gaps. Operational credentials, providers, recipient integration and predictive benefit remain unqualified. The checked-in defaults enable no real acquisition.

Phase 4.0A introduced a Java 21 Spring Boot application with configuration validation, JSON logs, Actuator and optional isolated development infrastructure. All eight source families are disabled. See the [4.0A-R.1 closure report](docs/status/phase-4.0a-r.1.md) for the original foundation checks. The [4.0A-R review](docs/status/phase-4.0a-r.md) and [4.0A execution record](docs/status/phase-4.0a.md) preserve earlier evidence.

[4.0B external source qualification](docs/status/phase-4.0b.md) documents the eight providers, acquisition and usage gates, intraday capability gaps and independent-review status. See [coverage](docs/requirements/external-information.md), [rights](docs/data-providers/rights.md) and [horizon feasibility](docs/financial-research/external-feasibility.md).

```powershell
mvn -B -ntp verify
java -jar target/gmie.jar --spring.profiles.active=local
```

```powershell
Invoke-RestMethod http://127.0.0.1:18084/actuator/health
Invoke-RestMethod http://127.0.0.1:18084/actuator/metrics
```

The local app starts without a broker or database. Use the [runbook](docs/operations/runbook.md) for Compose and shared-platform settings.

| Read | Content |
| --- | --- |
| [Requirements](docs/requirements/requirements.md) | Scope, use cases and traceability |
| [High-level design](docs/architecture/hld/design.md) | Platform context, operating modes and lanes |
| [Low-level design](docs/architecture/lld/design.md) | Proposed components, state and recovery |
| [Architecture decisions](docs/architecture/adr/decisions.md) | Versions, separation and design rationale |
| [Provider registry](docs/data-providers/registry.md) | Eight qualification records and open gates |
| [Temporal model](docs/temporal-model/point-in-time.md) | Availability, revisions and session rules |
| [Financial taxonomy](docs/financial-research/taxonomy.md) and [methodology](docs/financial-research/methodology.md) | Event interpretation, evaluation and promotion |
| [Logical contracts](docs/contracts/integration.md) | S1–S8 ownership and unverified assumptions |
| [Operations](docs/operations/runbook.md) and [configuration](docs/operations/configuration.md) | Setup, troubleshooting and settings |
| [Verification strategy](docs/testing/verification.md) | Baseline, future correctness and benchmarking |
| [Roadmap](docs/roadmap/phases.md) | Bounded implementation phases |
| [AGENTS.md](AGENTS.md) and [security](SECURITY.md) | Repository rules and security model |

## Phase 4.0C design review

[Phase 4.0C report](docs/status/phase-4.0c.md) indexes market research, the proposed design and independent review gates. Start with [market behaviour and evidence](docs/financial-research/market-behaviour.md), [statistical methodology](docs/financial-research/methodology.md), [architecture diagrams](docs/architecture/diagrams/flows.md) and [implementation dependencies](docs/roadmap/phases.md). Provider and production implementation grants remain separate.

## Phase 4.1A foundation

The app now includes immutable provider discovery metadata and provider-neutral Java contracts for synthetic evidence processing. See the [implementation](docs/architecture/lld/ingestion-foundation.md), [test trace](docs/status/phase-4.1a.md) and [temporal rules](docs/temporal-model/point-in-time.md#41a-implemented-temporal-boundary). No provider connects at startup. Phase 4.1D requires separate authorization and independent implementation review.

## Phase 4.1D isolated PostgreSQL evidence

Database persistence is disabled by default. Phase 4.1D adds an explicitly authorized, synthetic-only journal, revision views, checkpoints and a transactional outbox repository. Run the reproducible fixture verifier with `powershell -NoProfile -File scripts/verify-phase-4.1d.ps1 -Offline` once Maven dependencies are cached and the pinned PostgreSQL image is present. Review the [storage contract](docs/architecture/lld/phase-4.1d-storage.md), [configuration](docs/operations/configuration.md#phase-41d-postgresql-fixture) and [verification evidence](docs/status/phase-4.1d.md). Provider adapters and an actual publication relay remain deferred.

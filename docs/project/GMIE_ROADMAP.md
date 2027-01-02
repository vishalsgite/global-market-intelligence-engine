# GMIE roadmap and release gates

2027-01-02 · [Veryathis context](VERYATHIS_CONTEXT.md) · [GMIE-04A status](../status/gmie-04a.md) · [Requirements and gates](../requirements/gmie-01.md) · [Pre-live scenarios](../testing/gmie-01.md)

**Activation held.** Financial source qualification is the current priority. Further tuning is deferred by owner decision. Prior recovery and capacity limits remain release gates. No new analytical use, provider access, downstream delivery or model promotion is approved. The [4.x phase history](../roadmap/phases.md) records earlier designs and bounded implementations. The GMIE milestones below track remaining work. They do not replace the evidence for those phases.

## Current evidence

| Milestone | What the evidence supports | What it does not establish |
| --- | --- | --- |
| [GMIE-01](../status/gmie-01.md) | Requirements R01–R11, source review, defects, offline scenarios and a [restricted v2 current index quote projection](../contracts/operational-intelligence.md). | Complete coverage, a deployed recipient or predictive value. Synthetic event and news contracts do not expand the operational projection. |
| [GMIE-02A](../status/gmie-02a.md#complete-enabled-regression) · G1 | V11 admission and V12 normalized history. The saved serial regression passed **560/560** with invented inputs, including isolated PostgreSQL and Kafka checks. | This is the V12 baseline. The original F31 rejection remains unexplained and A17 fixture timing remains open. |
| [GMIE-02B](../status/gmie-02b.md) · G1 | **GMIE-02A-R01 fixed in V13**. A decision between the original record's commit and confirmed visibility remains `UNRESOLVED` on replay after the witness arrives. V14 and V15 bind authenticated evidence and exclusions to the approved stream and prevent duplicate deliveries from transferring correction authority. See the [migration](../../src/main/resources/db/gmie-operational/V13__stable_original_visibility.sql) and [restart regression](../../src/test/java/com/zerored/gmie/acquisition/NormalizedVisibilityIT.java). | The fix does not close the wider R01 service-readiness requirement. Use the phase ledger for executed checks and residual gaps. No new analytical activation. |
| [GMIE-02C](../status/gmie-02c.md) · G1 | Implemented a disabled manual-assignment supervisor, V16 lease and generation checks, bounded retries and operating metrics. Exercised two contexts, stale work, interrupted dependencies and authorized replay in isolated installations. | F31 remains unproven. The package smoke test keeps all acquisition disabled. Production topic continuity, S1 historical authority, disaster recovery, A17 and provider permissions stay open. |
| [GMIE-03A](../status/gmie-03a.md) · G2 | Bounded operational connections, fixture membership reads, transport coverage checks and reader profiling. | The workload is synthetic. A17 and F31 historical causes, production headroom and acceptance remain open. |
| [GMIE-03B](../status/gmie-03b.md) · G2 | Separate reader processes, forced exits, stale writes, network interruption, V17 pending witness selection, cycle-specific news coverage and fresh-data deadlines. | Isolated synthetic evidence. Restoration, operating limits, full-day stability and real entitlements remain open. |
| [GMIE-03C](../status/gmie-03c.md) · G2 | Isolated logical and physical restoration, WAL replay, proof of retirement, V18 quarantine, pending witness index and paused reader processes. | External fencing, off-site continuity, authorized backups, full deployment recovery and acceptance limits remain open. |
| [GMIE-03D](../status/gmie-03d.md) · G2 | Synthetic capacity, deadline distributions, bounded reader work and witness selection across subscriptions. | Saturation observed. Production demand, deployment headroom, consumer delivery and latency acceptance remain open. |
| [GMIE-04B.3](../status/gmie-04b3.md) · G3 | Reviewed domestic fields, versioned statements, event stages, release surprises and protected checkpoint recovery in synthetic fixtures. | No authenticated feed, automatic document extraction, complete historical vintages, commercial rights or live recipient. |
| [GMIE-04B.2](../status/gmie-04b2.md) · G3 | Synthetic B005 retrieval by dated roster, explicit page recovery and independently attested publisher evidence. | A tag cannot prove issuer relevance. Live completeness, origin, rights and recipient delivery require separate evidence. |
| [GMIE-04B.1](../status/gmie-04b1.md) · G3 | Invented master, quotes and candles, independent authority, compatible change and journal to synthetic Service 3 exchange. | No authorized real key, official global close, trading calendar feed or external recipient. |
| [GMIE-04A](../status/gmie-04a.md) · G3 | Source and field inventory, priced retail options, rights and coverage gaps, news count integrity. | No authorized data acquisition, entitlement, confirmed latency or model corpus. |

## Dependency order and exit evidence

The [release gates G1–G6](../requirements/gmie-01.md#release-decisions-and-explicit-exits) apply cumulatively to each route. A passing fixture proves only the exercised behavior. Independent review and explicit owner authorization are required before extending scope.

| Work and owner | Evidence required before advancing |
| --- | --- |
| **GMIE-02B · S4 with S1 authority** — input eligibility (G1) | Bind installation, cluster, topic UUID, partition, stream epoch and position to current grants. Distinguish inclusion from metadata-only exclusion. Check provider, canonical identity, token, whole candle interval, eligibility headers, predecessor chain, calendar coverage, special sessions and exact expiry. Withhold unproven combinations. Transport success alone is insufficient. |
| **GMIE-02C · S4** — supervised consumption (G1) | Use the [02C matrix](../status/gmie-02c.md) for assignment, one fenced owner, takeover, bounded retries, restart and the finite correction workload. Trace F31 per attempt from receipt and qualification through admission and predecessor visibility. Never advance beyond an unresolved obligation or infer a missing offset from time. |
| **GMIE-03A · S4 performance** (G2) | Preserve the [matched comparison and test identities](../status/gmie-03a.md). Reconcile offered, committed, delayed, withheld and eligible obligations separately. No production latency target is established. |
| **GMIE-03B · S4 operations** (G2, offline evidence) | Preserve [termination and recovery checks](../status/gmie-03b.md) and repeat on the intended deployment topology. Retain all unresolved historical incident, authority and capacity limits. |
| **GMIE-03C · S4 storage and operations** (G2, offline evidence) | Follow the [recovery gate](../operations/runbook.md#gmie-03c-recovery). Require current independent authority, exclusive placement, visibility proof and complete checkpoint evidence. Qualify unplanned loss, off-site transfer and RPO/RTO on the authorized topology. |
| **GMIE-03D · S4 capacity** (G2, partial offline evidence) | Validate source obligations before adopting the owner's exploratory targets of 200 observations/s sustained, 500/s preferred and 1,000/s for a short burst. Evaluate basic processing p95 within 100 ms, p99 within 250 ms and applicable consumer visibility within 500 ms. These are proposals, with no production SLA. Separate fresh unique observations, duplicates, exclusions, corrections, historical replay, analytical eligibility and consumer-visible completion. Retain late, unavailable and blocked obligations in each denominator. |
| **GMIE-04B.2 · S4** (G3, offline evidence) | Preserve [news coverage and restart checks](../status/gmie-04b2.md#verification) and 04A-F01. Keep provider discovery separate from confirmed publication and current authorization. |
| **GMIE-04B.3 · S4** (G3, offline evidence) | Preserve [domestic qualification and historical cuts](../status/gmie-04b3.md), original issuers and source-specific rights. Defer real acquisition to explicit review, recipient changes to GMIE-06 and financial session interpretation to GMIE-07. |
| **GMIE-04B.4 · S4** (G3, planned) | Additional approved international economic and news sources, edition reconciliation and origin independence. [Offline blueprint](../status/gmie-04a.md#proposed-gmie-04b-implementation). Each phase requires separate authorization. |
| **GMIE-04C · S4 and rights owners** (G3, planned) | Integrated offline qualification and activation readiness. [Qualification protocol](../status/gmie-04a.md#proposed-gmie-04c-qualification). For each dataset, route and instrument, verify rights for acquisition, retention, processing, redistribution and training separately. Record units, provenance, cost, quotas, freshness and revocation. Only a separately authorized read-only observation can establish actual clocks and coverage. |
| **GMIE-05 · S4 research** — historical population (G4/G6 prerequisite) | Build a lawful, independent [historical population](../financial-research/historical-data-readiness.md) with immutable editions, first visibility, recipient manifests, session and membership versions, missingness, configuration and deletion evidence. Separate as-known from revised views and future outcomes. Group copies of one claim together. Local offsets and short-lived journal rows are not a research archive. |

## Additional gate conditions

* **G4 · S4 and Sentinel** require rights for official releases, comparable expectations and corrections, delayed flows, issuer news and sector coverage. Verify every effective member, ambiguous identity, incomplete page and withdrawal. Without a qualified pre-release expectation, report the actual only and withhold surprise. See [financial questions](../financial-research/gmie-01.md).
* **G5 · S3, Sentinel and S4 with separate S7 approval** must agree on versioned recipient contracts, exact [horizons](VERYATHIS_CONTEXT.md#horizons-are-separate-contracts) and permitted fields. Test actual receiver packages with isolated synthetic inputs for durable arrival, expiry, duplicates, withdrawal, outage and recovery. Demonstrate domestic-only fallback with GMIE absent. An urgent risk route requires its own live evidence and S7 decision.
* **G6 · S4, S3, S5 and S8** must freeze labels, decision cuts, cohorts, metrics and rollback rules. Compare domestic-only and augmented results chronologically with ablations and an untouched holdout. Report nulls and adverse regimes. An observed reaction is not incremental forecast benefit. Require independent evaluation, separate promotion approval, monitored shadow operation and a tested rollback. No automatic retraining. See [methodology](../financial-research/methodology.md).

## Operating limits

The [provider register](../data-providers/registry.md) covers only Upstox, FRED/ALFRED, RBI, SEBI, NSE, NSDL, PIB and MoSPI. All real routes are disabled by default. The [rights matrix](../data-providers/rights.md) blocks the intended FRED/ALFRED API use and NSE public-site automation. A documented endpoint, broker session or accessible news link is not permission. Keep credentials and private evidence outside Git.

For each handoff, record the source pins, requirement and scenario IDs, exact installation and schema, commands, results, failures, skipped checks and remaining owner. Separate source review, saved fixture evidence and actual runtime observation. Use only isolated GMIE resources for qualification. Keep sibling services read-only. See [configuration](../operations/configuration.md), [recovery](../operations/runbook.md) and [security](../../SECURITY.md).
## GMIE-06 through GMIE-34

These milestones are planned. They inherit all earlier gates. Live testing, model training and promotion each need separate approval. A later dependency cannot retroactively authorize an earlier experiment.

| Phase | Scope and evidence needed to exit |
| --- | --- |
| GMIE-06 | Upstream and consumer contracts. Pin supported schemas, privileges, clocks, coverage and correction semantics with S1, S2, S3 and Sentinel. Resolve historical authority and private-stream boundaries. |
| GMIE-07 | Global instruments and session authority. Verify status, valuation basis, unit, currency, expiry, roll, holidays, DST and prior-close links at boundary cuts. |
| GMIE-08 | Offline intelligence integration. Demonstrate recovery and explicit gap propagation through a synthetic end-to-end decision. |
| GMIE-09 | Global economic intelligence. Preserve release schedule, publication, first knowledge and revisions for each supported international series. |
| GMIE-10 | Domestic economic intelligence. Verify RBI, Indian statistics, regulatory and delayed flow definitions and original vintages. |
| GMIE-11 | Expectations and surprises. Require comparable independently timed consensus, test arithmetic, revision, dispersion and abstention against external oracles. |
| GMIE-12 | Constituent authority. Reconstruct membership, aliases, sectors, weights and corporate changes at past cutoffs using Sentinel. |
| GMIE-13 | Company intelligence. Reconcile official filings, earnings, guidance, governance and operations for each effective member with per-company gaps. |
| GMIE-14 | Sector and relationship intelligence. Require dated exposures, opposing effects and concentration uncertainty. Bound contextual entities. |
| GMIE-15 | News normalization and deduplication. Establish publisher lineage, correction, translation, syndication and withdrawal handling without double counting. |
| GMIE-16 | Financial NLP baselines. Evaluate rules and lexicons against independently labeled Indian financial text, including negation, numbers and abstention. |
| GMIE-17 | Transformer benchmarking. Compare licensed models on held-out events, languages, latency, reproducibility and operating cost against GMIE-16. |
| GMIE-18 | Relevance, credibility and novelty. Validate independent corroboration, stale repeats and contradictions separately from text tone. |
| GMIE-19 | Event studies. Freeze clocks, estimation windows, matched controls, abnormal returns, inference and placebo tests before looking at outcomes. |
| GMIE-20 | Market reaction scenarios. Trace M01–M76 to descriptive outcomes, including no reaction, attribution uncertainty and economic equivalence. |
| GMIE-21 | Market regimes. Validate state estimates using only past observations. Compare against unconditional estimates across breaks. |
| GMIE-22 | Historical similarity and reaction decay. Exclude self, syndicated copies and future neighbors. Validate persistence against simpler baselines. |
| GMIE-23 | Leakage-free ML datasets. Audit GMIE-05 rights and lineage, recipient manifests, outcome clocks, grouped splits, embargo and replay. |
| GMIE-24 | Market impact models. Evaluate conditional event responses with uncertainty against a simple baseline. S5 retains forecasting. |
| GMIE-25 | Advanced model comparisons. Require prespecified improvements, cost comparison and correction for multiple tests on matched populations. |
| GMIE-26 | Uncertainty and explainability. Measure calibration, selective coverage and evidence-linked explanations under missing inputs and drift. |
| GMIE-27 | Controlled continuous learning. Separate monitoring, proposed retraining, independent evaluation, approval, version change and rollback. |
| GMIE-28 | Consumer integration. Exercise actual approved receivers, durable cutoffs, outage fallback, revocation and delivery of corrections. |
| GMIE-29 | Historical replay audit. Reproduce decisions and missingness from independent manifests without revised knowledge or future definitions. |
| GMIE-30 | Performance and failure qualification. Measure eligible obligations, queue limits, source and consumer delays, saturation and recovery on matched workloads. |
| GMIE-31 | Offline acceptance. Reconcile all tests, residual risks, rights, rollback and operational ownership. Obtain an independent review. |
| GMIE-32 | Authorized live read-only qualification. Blocked until explicit approval. Measure permitted source timing, reliability, quotas and revocation without trading or publishing forecasts. |
| GMIE-33 | Empirical shadow validation. Blocked on lawful observations and S8 review. Compare domestic and augmented predictions with frozen models, ablations and an untouched holdout. |
| GMIE-34 | Final production acceptance. Blocked until route-level signoff, proved rollback, ongoing observation, independent evidence and explicit deployment authorization. |

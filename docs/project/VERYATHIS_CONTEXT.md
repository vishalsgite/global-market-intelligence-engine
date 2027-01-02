# Veryathis context for GMIE

2027-01-02 · [GMIE roadmap](GMIE_ROADMAP.md) · [GMIE-04A status](../status/gmie-04a.md) · [Service contracts](../contracts/integration.md)

Veryathis separates domestic market data, quantitative analytics, external evidence and downstream decisions. **GMIE supplies external evidence as Service 4.** Its question is whether an external development adds information beyond the domestic evidence already available at a decision. A valid answer can be “insufficient evidence”. No new analytics or live integration is enabled by GMIE-02B.

NIFTY is the sole active underlying. The scope includes NIFTY 50 spot, configured NIFTY futures and individual configured CE/PE contracts. India VIX is S1-owned context. Global instruments, constituents and sectors provide context only. BANKNIFTY is inactive in every role.

## Who owns what

The GMIE-02B review found each clean local sibling `main` at the same commit as its GitHub `main`. These pins identify the reviewed source. Deployed versions, grants, subscriptions and measured delivery remain unverified. Earlier [GMIE-01 findings](../status/gmie-01.md) retain their own pins.

| Repository and reviewed commit | Authority and boundary for GMIE |
| --- | --- |
| S1 · Market-Broker-Data-Cluster · `6bc1fb9537c72c5a9665abd0a3ebd56eb7ed47cb` | Owns the domestic gateway, accepted observations, canonical instruments, sessions, finalized candles, corrections, archives and recovery. GMIE may use only independently authorized, versioned evidence. It does not repair S1 history, reuse recovery groups or collect a parallel domestic feed. |
| Broker Session Service (BSS) · broker-session-service · `a1627817bb70687baaa6c0c75440fd03292a1cab` | Owns manual broker authentication, session management and socket allocations. No GMIE grant to credentials, sessions or sockets. A working domestic connection gives S4 no provider entitlement. |
| S2 · Quantitative-Financial-Analytics-Engine (QFAE) · `223647ee13c2206cc9a06599d920bb22a00242df` | Owns pricing, Greeks, option chains, volatility, basis and liquidity. Legacy `analytics.*` contracts exist, but `nifty-first` disables the corresponding legacy processing on that instance. Exact-expiry shadow topics and SQL projections are private. GMIE requires a separately released summary and must not recompute or subscribe around that boundary. |
| nifty50-sentinel · `525390de12d909c1f88e024b095fd174f7618986` | Owns effective membership and weights, company and sector references, company analytics and cash-basket analysis. Resolve each reference both as effective and as known at the cut. `SNT-11A-F` provides synthetic evidence only. Live GMIE and S3 integrations remain unverified. |
| S3 · feature-engineering · `9a1c90cee241f92a82e0e03fce9583ee37050ecd` | Owns feature construction, point-in-time joins, missingness masks and labels. The reviewed inputs include S1 and legacy analytics v1. A GMIE input remains unverified. A receiver for one contract does not establish availability of another. |

S4 owns external source quality, provenance, coverage, event revisions, interpretation, historical event research and evidence-backed urgent alerts. For [constituent intelligence](../requirements/requirements.md#r11-mandatory-nifty-50-constituent-and-sector-intelligence), S4 associates permitted company and sector news with then-effective members. Other entities supply evidenced relationship context only. Sentinel combines that evidence with company analytics. Neither service should infer membership from news coverage.

The intended forecast path is **S3 features → S5 predictions → S6 strategies**. S7 owns final risk decisions. Only separately qualified, unexpired urgent evidence may go to S7, with scope, uncertainty and correction or withdrawal handling. S8 owns independent evaluation. Receiver connectivity requires independent evidence. GMIE does not place orders, recommend trades, retrain models or change live weights.

## Horizons are separate contracts

| Owner | Meaning of the reviewed values |
| --- | --- |
| S1 | Finalized 1, 5 and 15 minute candles are observation intervals. |
| Sentinel Lane C | `MARKET_ONLY` supports 1, 3, 5, 10, 15, 25, 30 and 60 minutes plus remaining session. Schema support does not establish an active forecast or S3 delivery. |
| S3 | Labels default to 5, 15 and 25 minutes. Configured values must be unique integers from 1 through 1440 minutes. Label windows cannot cross the session boundary. |
| GMIE | Configurable intraday horizons are 1, 3, 5, 10, 15 and 25 minutes. Remaining-session, overnight and next-open studies are separate research conventions up to one trading day. |

For example, 15 minutes appears in all four rows, but a completed bar is not a future label. There is **no verified jointly active horizon**. Agree on the exact target, expiry, session calendar, decision time, duration and end-of-session behavior with the recipient before joining any data. Never turn a short remaining session into a full intraday label.

## What can enter a decision

1. Check current rights for the source, field, use and recipient. Preserve native units, identity, revision, calendar and timestamp precision. A decoded S1 record or `UNVERIFIED_V1` candle is not proof of analytical eligibility.
2. Apply the [point-in-time rules](../temporal-model/point-in-time.md). Check effective time separately from knowledge. Required inputs, corrections, processing and durable recipient visibility must precede the decision, with ties allowed only under proven ordering. A later correction cannot rewrite an earlier view. Replay cannot publish to live consumers.
3. Keep facts, interpretations, hypotheses and qualified findings separate. Assess direction, volatility, liquidity and tail risk independently. A gap in monitoring cannot establish a quiet market. Stale, conflicted, redundant, unknown, insufficient and demonstrably negligible effects are different states. Do not count shared domestic inputs or syndicated reports twice.
4. Use versioned, asynchronous exchanges with GMIE-owned state and bounded retries. External I/O must not block S1, S2 or the domestic decision path. Withhold ineligible fields and retain a separately qualified domestic-only fallback. Never substitute zeros or stale values.
## What runs and what remains gated

The [02B execution ledger](../status/gmie-02b.md) separates the offline Spring application, optional PostgreSQL journal and explicitly constructed Kafka reader from any connected service. Approved v2 exposes only the limited index quote projection under its own guards. News, macro, company, sector and surprise examples belong to synthetic or offline paths. An incomplete response must keep its missingness reasons. There is no authorized always-on S1 reader or analytical use of the unverified candle stream.

The [provider inventory](../data-providers/gmie-01.md) records Upstox, RBI, MoSPI, PIB, SEBI, NSE, NSDL and FRED/ALFRED. All real acquisition stays disabled. Preserve the [rights decisions](../data-providers/rights.md) on NSE site automation and the intended FRED/ALFRED API use. Confirm instrument identity, cadence, historical editions, cost, retention, derived disclosure and training rights for each use. Do not fetch news links on the strength of a headline entitlement.

The [financial register](../financial-research/gmie-01.md) covers global prices and sessions, economic releases and expectations, geopolitical and regulatory events, delayed participant reports and external issuer information. Track source independence and corrections, compare like units and vintage definitions and distinguish expectation from prior actual. Cover every effective constituent and subsector through Sentinel. A supplier shock may benefit one firm and hurt another. Record the relationship, uncertainty and weight vintage before aggregation.

The [76 reaction cases](../testing/gmie-01.md) include delayed, inverse, negligible, volatility-only, confounded and unexplained movements. Keep complete monitoring with no qualifying news separate from no coverage. Require power and predeclared economic bounds for equivalence. For a large move, verify the domestic observations, session, actions and expiry first, then check time-qualified event, currency, commodity and company exposures and competing explanations. Allow an unattributed result. Subsequent returns are evaluation outcomes and remain outside the live input.

For future learning, deduplicate by originating evidence before cohort splits. Preserve the original availability, edition, grant, membership and durable recipient cut. Pair each augmented experiment with the same domestic decisions, include missing inputs, purge overlapping outcomes and reserve a chronological untouched holdout. [S8 evaluation](../financial-research/methods.md) must report stability, calibration, economic relevance and uncertainty by horizon. Require an independently approved version and a rollback rehearsal before promotion. A failed or null comparison must leave the domestic path available.

## Operational reader boundary

[GMIE-02C](../status/gmie-02c.md) adds a default-off Spring supervisor for MBDC Kafka partitions only. Each instance compiles an explicit plan. A PostgreSQL V16 lease serializes writers per immutable subscription. Recovery revalidates approval editions and seeks the database cursor. A blocked slot cannot cause a skip. The [runbook](../operations/runbook.md#gmie-02c-reader-recovery) distinguishes standby, exhausted retry, stale ownership, missing history and lost authority. No group offset, reconstructed close or later approval can fill an unknown prefix.

The two-context and restart evidence uses isolated Kafka and PostgreSQL with invented records. The installed topic must be protected from deletion, recreation and silent history rewrites. Separate metadata calls cannot authenticate the UUID of an individual record. Calendar acquisition, real broker access, historical candle qualification and downstream eligibility remain gated. The F31 trigger is unknown. [GMIE-03A](../status/gmie-03a.md) reproduced the A17 counters under imposed delay. Preserve the original incident separately.

Runtime JDBC handles share a bounded pool within one enabled operational application. Each repository checkout retains installation and role checks. Fixture planning groups reads within one validated pass and repeats the independent pass. Distinct checked keys are a transport diagnostic, never evidence of complete news, safe disclosure or timeliness at S3. The [03B evidence](../status/gmie-03b.md) extends this to packaged reader JVMs, lease loss, actual process death, dropped database responses and supervised recovery. V17 retains V16 fencing and filters previously witnessed evidence first. Reconcile the cursor and visibility independently. A completed news transport cycle can still consist entirely of unconfirmed empty responses.

[GMIE-03C](../status/gmie-03c.md) adds V18, an installation interlock and a derived pending witness index. Read the [operator procedure](../operations/runbook.md#gmie-03c-recovery) before any migration or recovery. A copied cursor, count or lease does not prove continuity. Only a fenced, independently authorized handoff through the source retirement WAL can be rehearsed. A logical restore, a missing handoff or an unclean restart remains unavailable. Keep external routing closed and preserve domestic fallback. The [03D capacity tests](../status/gmie-03d.md) measure transport and committed witnesses on shared development hardware. Reconcile the entire offered population, deadlines and proof lag before using a rate. A committed bar remains unverified. Read the [capacity procedure](../operations/runbook.md#gmie-03d-capacity) before changing reader limits. GMIE-04 must establish practical source availability, subscriptions and rights before any separately approved live work.

## Financial intelligence priority

[GMIE-04A](../status/gmie-04a.md) is the source decision record. Begin with the [account and cost register](../data-providers/04a-selection.md) and the [issuer and reaction crosswalk](../financial-research/04a-company-reactions.md). No purchase now. Run `python scripts/check-04a.py` after catalogue edits. Published product coverage, public examples, invented-input tests and authorized operating evidence are distinct. An inconsistent news count cannot earn full transport coverage. Empty discovery remains unconfirmed.

The owner accepts existing performance for continued development and defers further tuning. Capacity, continuity after disaster and deployment qualification remain open. [GMIE-04B.1](../status/gmie-04b1.md) implements a [global market fixture](../operations/configuration.md#gmie-04b1-global-market-fixtures) with independent instrument, session, permission and knowledge boundaries. All [72 market requirements](../data-providers/04b1-upstox.md) remain distinct from authorized provider bindings. A GIFT label cannot establish a particular futures contract. Forecast horizon never confers observation freshness.

[GMIE-04B.2](../status/gmie-04b2.md) adds [B005 news](../data-providers/04b2-news.md) on a pinned synthetic 50-company roster. Read [configuration and recovery](../operations/configuration.md#gmie-04b2-constituent-news) before exercising fixture V3. Resume only from the exact saved owner and ledger. Omitted keys, returned empty groups, transport tags and independently available publisher revisions carry different meanings. Keep real Sentinel mappings, provider rights and consumer approval gated.

[GMIE-04B.3](../status/gmie-04b3.md) adds [domestic evidence](../data-providers/04b3-domestic.md) from invented feed references and reviewed fields. Preserve the source guard on every selected journal history, issuer and version binding, release clocks, complete revision lineage and strict pre-release expectations. A reported prior, a revised prior, a projection and independent consensus have different uses. Reopen the exact reviewed manifest before recovering visibility. A copy does not confirm a second event. No protected domestic data enter the recipient contract. Continue in [roadmap order](GMIE_ROADMAP.md) with separately authorized 04B.4 international sources and 04C integrated qualification. Real acquisition, redistribution, model training and production activation remain closed.

## Recovering an interrupted session

Read [AGENTS.md](../../AGENTS.md), the [roadmap](GMIE_ROADMAP.md), the latest status entry and [operating restrictions](../operations/configuration.md). Compare `git status --short --branch`, staged and unstaged diffs, untracked files, worktrees, log and exact `git ls-remote --heads origin refs/heads/main`. Preserve owner work. Match reports to source blobs, test selectors, migration targets and fixture labels. A later Maven clean may replace the only report. Inspect active jobs and unique project ownership before running or cleaning isolated fixtures. Preserve all failure evidence, update the relevant register and review the entire outgoing diff. Verify the published SHA independently. Stop at the authorized phase boundary.

# Phase 4.2C context alignment boundary

Baseline `93629e8bc3e3296a0758044f003aff0a00124eef` was accepted for synthetic research by **GMIE-4.2B-R.1-IR-001**. This preimplementation boundary follows the [integration review](../../contracts/integration.md), [native global model](global-offline-normalization.md), [event model](event-interpretation.md), [surprise model](surprise.md), [fixture journal](phase-4.1d-storage.md) and [point-in-time rules](../../temporal-model/point-in-time.md).

| Classification | Domestic inputs and authority |
| --- | --- |
| Verified existing published S1 contracts | The reviewed MBDC calendar path has as-of verified REGULAR, SPECIAL and CLOSED evidence. MBDC owns qualified NIFTY reference and candle identity, persisted correction order and India VIX scope. Its published contract distinguishes `knownBy`, market time and correction availability. GMIE access remains unapproved. |
| Proposed domestic integration | A narrow calendar, reference and qualified revision feed with independently established GMIE consumer durability. S2 released analytics summaries need a versioned definition, owner release grant and proved available cut. No released S2 NIFTY-first serving path is established for GMIE. |
| Synthetic-only | Explicit bounded calendar coverage and exact session windows, NIFTY spot and configured futures/India VIX references, optional bounded analytics summaries, delayed aggregate reports and provider-check evidence. All read through the existing synthetic entitlement and evidence ports. |
| Unavailable or prohibited | Private QFAE exact-expiry streams and database projections, upstream consumer credentials, live subscriptions, inferred opening gaps, actual upstream durable availability, BANKNIFTY and real provider access. |

The synthetic engine will compose independent cells from exact eligible edition pointers, use separately evidenced session coverage and reuse native v2 projection and journal visibility. A cutoff manifest will act as an ephemeral research result. No derived writes, new infrastructure or provider activation are authorized. Authorities and ownership remain as stated in the [architecture](../hld/design.md) and [requirements](../../requirements/requirements.md).


## Implemented model and versioning

`ContextModel.Policy` is a bounded, immutable in-process definition. A recipe binds a semantic key, requested role and bounded exact editions of one native subject to a typed definition. A market recipe proves the existing native v2 subject from its unchanged preimage using the qualified instrument, venue, price basis, optional currency, unit, exact session definition, category, source event and candle interval. It independently checks the matching evidence, session, observation clock and explicit close attestation. The proof is used after authorization. Reprojection retains the original edition, observation time and native fingerprint. The engine does not import, re-key or reinterpret legacy v1 evidence.

| Identity | Scope |
| --- | --- |
| Semantic key | Named context dependency within the policy. Exact requested edition pointers identify missing as well as available dependencies. |
| Native evidence | Existing dataset, namespace, observation and edition IDs plus the authorized ancestry and fingerprints. Multiple roles or deliveries can share native evidence. |
| Cell version | Length-framed recipe and context-policy version, evidence fingerprint references, exact clocks and grants, calendar/coverage dependencies, role, age and disposition. Restricted cells retain their declared dependency and typed status without a qualified value or descriptor. |
| Manifest ID | Policy, exact cutoff and horizon, qualified domestic target and calendar proof, sorted independent cell versions and optional surprise assessment ID. Cells have distinct observation and availability times. |
| Attempt | Separate caller identifier outside manifest identity. Repeating an equivalent attempt creates no economic observation or novelty. |

Each qualified cell holds the existing immutable `Observation` and authorized lineage, grants and journal visibility. Source and available age have separate anchors. The age cap is inclusive and comes from the exact role policy, with a timestamp boundary when representable. The grant witness supplies its own expiration. The journal enforces live retention independently. No displayed freshness boundary guarantees future entitlement. Missing or stale evidence supplies no price.

## Session and horizon alignment

`GlobalSession` supplies versioned venue, zone, trading date, segment and half-open UTC bounds. A calendar recipe references an independently qualified synthetic publication containing the digest of its exact coverage span and ordered session definitions. Domestic evidence also needs a synthetic consumer-durable witness. Explicit coverage is the basis for interpreting gaps within that interval as closed. Missing or uncovered intervals have unknown status. Calendar conflict, unresolved proof, unknown precision, late proof and unauthorized proof withhold alignment. Qualified facts can remain visible with missing alignment.

The target is the active domestic REGULAR or SPECIAL segment, or the next evidenced trading segment. The configured next-open research window always selects the next segment. Pre-market and after-hours windows remain distinct active states. Half-open intervals treat exact open as active and exact close as outside. Awareness of an opening time conveys no opening price. A source segment can precede, overlap or follow the target. DST folds require an authoritative offset, and a cross-midnight segment retains its original trading-date definition. No weekday, host time or fixed exchange hours are consulted.

The horizon is independently validated against existing forecast minutes and research windows. Forecast output describes before-target, within-target or reaches/crosses-close applicability. A crossing is explicit and supplies no synthetic time conversion, implied next-session capacity or future outcome. Role age rules are independent of that horizon. Recipes are an explicit bounded candidate set rather than a fallback search across previous observations.

## Role and dependency behavior

| Role or dependency | Qualification and limits |
| --- | --- |
| Current market | Existing exact v2 market-role grant and both decision and valid time in the native source session. Clock width and source observation age use the explicit role policy. A recently acquired old quote stays old. |
| Overnight and historical | Overnight requires closed native session and its independent exact-role grant. Historical research has its own independently configured policy. Source observation identity, times, session and revision lineage persist. The qualified target is a separate alignment result. |
| Verified close | The v2 official-close category, original exact closing clock and attestation are all needed. Ordinary quotes and candle closes cannot be promoted to this role. |
| Macro, schedule and surprise | A documented economic fact and a schedule are separate roles. A past schedule supplies no actual. The optional existing surprise engine is called with the identical decision cut and horizon. Its exact pre-release cut, native-series decision, grants and raw qualified arithmetic are retained verbatim. |
| Delayed institutional report | Document evidence binds aggregate market scope, native series, report period and provisional/confirmed stage. Publication drives source age. A period that is not prior to the domestic trading date cannot be marked a qualified prior-session alignment. No intraday executions or NIFTY-specific positions are inferred. |
| Coverage | A separate authorized publication binds the synthetic source check, dataset, connection state, explicit coverage status, interval, last successful check and last observation. A successful no-update interval is distinct from disconnection, closure, delayed observation or missing coverage. |
| S1 reference | Synthetic NIFTY spot, configured futures and India VIX references use an independently qualified exact consumer-durable timestamp and the S1 fixture calendar. The supported source categories hold quote and candle identity and corrections. No upstream contract mapping or real durability is claimed. |
| Optional S2 summary | The synthetic version binds its exact measure, definition, instrument, units, observed-through cut, producer computation time and calculation version. Producer computation is separately witnessed as a synthetic source update. The consumer-durable gate and the exact point-in-time check follow. Missing or private inputs retain their own status. Synthetic analytics datasets cannot be reopened through ordinary macro recipes or with mixed release authority. No S2 analytics are recomputed. |

The existing sealed memory/journal evidence sources reapply fingerprint, research, derivation and required v2 role grants on every read. Journal reads independently enforce strict committed visibility, supersession and withdrawal, expiration and replay floors. The engine compares a fresh supporting read before returning. Changed facts, calendars or coverage are withheld for the affected component. No context evaluation writes journal or outbox rows.

This phase supplies alignment and evidence only. Relative returns, absorption, market impact, standardized surprise, prediction, calibrated confidence and production output remain unavailable. Real S1/S2 sharing, production calendars, period coverage, ownership and access reviews remain future gates. The fixture suite reconstructs a journal against retained PostgreSQL data and does not test a server crash.

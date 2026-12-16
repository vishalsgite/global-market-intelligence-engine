# Approved source registry

Official-document review on 2026-12-16. This is a discovery and qualification register. All eight families are disabled in the app. No provider API, feed, entitlement, historical availability or runtime delay was tested by GMIE. Public documentation retrieval is documentation evidence.

| Claim label | Meaning |
| --- | --- |
| Officially documented | A linked official page describes the capability, field or policy |
| Confirmed by actual runtime testing | Recorded execution of the named check, with date and evidence |
| Proposed engineering decision | GMIE design pending relevant qualification |
| Research hypothesis | Interpretation or incremental value that requires empirical testing |
| Unverified | Documentation or permission is unresolved, or capability has yet to be measured |
| Blocked | A known prerequisite such as a missing account, unreadable feed, or collection restriction prevents the planned check |
| Deferred | Authorized later-phase work with open qualification criteria |

| Source and document | Documented coverage | Account and rights | Open runtime gate |
| --- | --- | --- | --- |
| [Upstox](upstox.md) | Global master, quotes/candles, news, institutional APIs | Read-only Analytics Token unavailable. Private-use market data terms published; instrument and news rights need confirmation. | Entitlement, actual product identities, timestamps, cadence, historical depth |
| [FRED / ALFRED](fred.md) | Nine series, vintage and release metadata | Account/key absent. API and individual series terms apply. | Timing, coverage of vintages and eligible uses by series |
| [RBI](rbi.md) | MPC releases/calendar, notifications, liquidity and RSS discovery | Public discovery. RBI reproduction policy has conditions. | Actual feed bodies, operations and automated retention rights |
| [SEBI](sebi.md) | Circulars, orders and releases with RSS discovery | Public discovery. Reproduction requires permission under policy. | Feed payload and effective-date/revision handling |
| [NSE](nse.md) | Filings, circulars, downloadable reports, constituent reference | Public views are available. Systematic collection prohibited on website. | Approved distribution, license and effective-dated history |
| [NSDL](nsdl.md) | FPI/DII report categories, archives and sector reporting | Pilot documentation visible. Primary pages inaccessible in review. | Production download mechanism, deadlines, revisions and rights |
| [PIB](pib.md) | Government press releases and language/region feeds | Public discovery. Retention and ML rights unresolved. | Feed body, language deduplication, amendments and latency |
| [MoSPI](mospi.md) | GDP, CPI, release calendars, revisions and statistical tables | Public discovery. Category-specific reuse conditions. | Data classifications, stable interface, availability and vintages |

## Common engineering qualification

Before enablement, record endpoint- and instrument/series-specific authorization, response field matrix with required/optional/missing semantics, temporal evidence, all four usage rights (personal access, automated non-display, local retention, private research/ML), actual account and fee schedule including exchange charges, upstream rights, fixture and runtime outcomes. Capture documented and observed values distinctly. Leave unanswered fields unresolved. Review changes to policies as part of continued eligibility.

Use an owner-approved rate budget below applicable limits, bounded requests, conditional requests only when supported, and honor retry-after where present. Pause on authentication or entitlement failures, throttle with jitter and bounded retries for transient failures, and quarantine invalid or changed responses. Track measured publication-to-observation delay with precision and proof. Establish source-specific identities, preserve a revision for changed payloads, and verify rights before acquiring full text or retaining originals. Target INR 0 per month. No subscriptions have been initiated and no account-specific total has been verified. See [point-in-time rules](../temporal-model/point-in-time.md) and [security](../../SECURITY.md).

Known coverage gaps include first-hand geopolitical events, direct FOMC decision releases, reliable pre-release consensus, long historical global quote histories, release minutes, and licensed historical NIFTY exposure. Route unsupported cases to explicit unknown or ineligible states.

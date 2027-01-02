# Approved external source catalogue

[GMIE-04B.3](../status/gmie-04b3.md) adds an offline document review step for B010–B012 and independently entered MoSPI press-note fields. [Domestic authority register](04b3-domestic.md) covers E045–E089. B013 remains a separate legacy contract. No new provider or network route.

[B005 · GMIE-04B.2](04b2-news.md) qualifies only synthetic instrument-key discovery, [bounded traversal and independent publisher evidence](../status/gmie-04b2.md). The [04A route](04a-routes.csv) remains the research crosswalk. Account coverage, pagination guarantees, origin, licensing, archives and downstream use remain blocked.

[GMIE-04B.1](../status/gmie-04b1.md) adds synthetic evidence for B001–B004 and B014. See [product decisions, fields and all market mappings](04b1-upstox.md). Global master and intraday are disabled outside the new qualification factory. No real key or grant has been verified.

[GMIE-04A research inventory](../status/gmie-04a.md) is maintained separately from the runtime allowlist. The [authority labels](04a-authorities.csv) include outside candidates for comparison. They cannot register a route.

Phase 4.1B.1 + 4.1C.1 stages bounded Upstox REST and Indian RSS adapter code for offline verification. All eight real provider families remain disabled. [Current route and owner readiness checklist](adapter-readiness.md)

Research access on 2026-12-16. The phase covers eight source families; FRED and ALFRED share a family and preserve separate access/vintage semantics. Observe provider-specific scope and the [rights matrix](rights.md). The original 4.0B research baseline had all eight families disabled and no GMIE adapter. See [external requirements](../requirements/external-information.md), [feasibility](../financial-research/external-feasibility.md), [official evidence](evidence.md) and [phase report](../status/phase-4.0b.md).

| Evidence label | Interpretation |
| --- | --- |
| DOCUMENTED | Official reference or policy describes the named capability, restriction or field. |
| OBSERVED | Public official artifact was visually inspected. Documentation examples fall under DOCUMENTED, and artifact inspection is separate from API execution. |
| AUTHENTICATED-VERIFIED | Authorized credentialed test was actually executed. No such results exist in this phase. |
| UNVERIFIED | Insufficient documentation, required contract detail, precision or measurement. |
| BLOCKED | Specific authorization, access, technical or licensing prerequisite prevents verification or use. |
| UNSUPPORTED | The reviewed mechanism lacks the needed field or capability. This is scoped to the named route. |

| Source family | Candidate scope | Disposition by use |
| --- | --- | --- |
| [Upstox Developer](upstox.md) | Global master, selected REST quotes and candles, status/calendar, WebSocket investigation, news, FII/DII. | CONDITIONALLY QUALIFIED selected global REST design inputs only. AUTHENTICATION BLOCKED for account verification; LICENSING BLOCKED for unsupported-by-agreement scopes; RESEARCH ONLY for limited instrument news and historical institutional details until qualified. |
| [FRED and ALFRED](fred.md) | U.S. observations/releases and separate date-grain vintages. | RESEARCH ONLY for documentation and manual provenance discovery; LICENSING BLOCKED for intended automated ingestion, database retention or ML. TECHNICALLY UNSUITABLE as an intraday first-known/consensus feed. |
| [RBI](rbi.md) | MPC, speeches, notifications, liquidity, DBIE and calendar. | RESEARCH ONLY, feed body/time/rights gaps; mature provenance for Indian monetary events. |
| [SEBI](sebi.md) | Circulars, releases, orders, directives and amendments. | RESEARCH ONLY; LICENSING BLOCKED for automated archive pending clarification. |
| [NSE](nse.md) | Corporate filings, notices, institutional reports, constituents; paid delivery options. | LICENSING BLOCKED for public-site automation. Paid daily corporate SFTP TECHNICALLY UNSUITABLE for immediate alerts; entitlement/other rights unresolved. |
| [NSDL](nsdl.md) | Pilot FPI archive and reported basis differences. | RESEARCH ONLY; primary product mechanism and machine rights unverified. TECHNICALLY UNSUITABLE as live intraday flows. |
| [PIB](pib.md) | Government economic and fiscal press releases. | RESEARCH ONLY; syndication and conditional reproduction do not establish pipeline entitlements. |
| [MoSPI](mospi.md) | CPI/IIP/GDP, publication calendar, press notes, tables and documented legacy CPI API. | RESEARCH ONLY; Category A scope and programme access remain open. |

## Qualification gates

**Y** established for the current research scope, **P** partial, **U** unverified, **B** blocked, **X** inapplicable because supported access/entitlement does not exist for the intended path. These are evidence gates, independent of final approval. Compact group columns preserve individual positions.

| Scope | G01 mechanism, G02 coverage, G03 account | G04 contract, G05 capacity, G06 clocks, G07 history | G08 automated, G09 retention/analysis, G10 ML, G11 cost | G12 risks, G13 horizon, G14 tests, G15 compliant research |
| --- | --- | --- | --- | --- |
| Upstox global REST | Y P P | P P P P | P P P P | Y Y Y Y |
| Upstox socket/news/institutional | P P P | P P P P | U U U P | Y Y Y Y |
| FRED API and ALFRED API | Y Y P | P P P P | B B B U | Y Y Y Y |
| RBI documents/RSS/DBIE | P Y Y | P U P P | U U U U | Y Y Y Y |
| SEBI releases/circulars/RSS | P Y Y | P U P P | U B U U | Y Y Y Y |
| NSE public-site workflow | B Y Y | P X P P | B U U U | Y Y Y Y |
| NSE licensed corporate delivery | Y P P | U U P U | P U U P | Y Y Y Y |
| NSDL reports | P P P | P U U P | U U U U | Y Y Y Y |
| PIB archive/RSS | P Y Y | P U P P | U P U P | Y Y Y Y |
| MoSPI publications/catalogue and legacy API | Y Y P | P U P P | U P U P | Y Y Y Y |

At the 4.0B decision, route implementation had yet to be authorized. For timing and suitability insufficiencies, see [external feasibility](../financial-research/external-feasibility.md). External research methodology and architecture assessment can proceed offline with separate authorization.

## Common engineering qualification

Use validated per-source selectors and approved rate budgets; bound concurrency and retries below documented limits. Use conditional requests only when qualified. Observe Retry-After where provided; throttle with jitter, issue bounded transient retries for network failure or 5xx, stop on auth expiry/401/403 and escalate rights violations. Unpublished, unavailable, unauthorized, throttled, stale, incomplete and genuinely no new information require distinct status. Quarantine response/version shifts and preserve last eligible data with expiry and uncertainty.

For public HTML/PDF/CSV/RSS records, the documented presence of a file or displayed field does not establish an API contract. Unless stated in the source record, GET/public view examples have no documented body, auth, required/optional parameters, syntax guarantees, compression, encoding, sort, page sizes, file limits, machine error or retry semantics. Rate, maintenance, status SLA and change notice may be unknown. Unverified field type/requiredness means future authorized fixtures and evidence are needed. Never probe a page via a reverse-engineered route. Cross-record identity distinguishes source observation, release, document version and canonical event; foreign market/U.S. sources remain context. No unqualified substitutes for gaps.

## Phase 4.1B.0 Indian dataset queue

| Candidate | Current boundary | Before any later integration |
| --- | --- | --- |
| RBI MPC resolution and publication references | Field-level document reviewed. Invented, offline repo-decision mapping only. | Official machine route, release-time proof, access/rate limits, artifact version lineage and written storage/use scope. [RBI](rbi.md#phase-41b0-mpc-qualification) |
| MoSPI General CPI press notes | Headline field structure and Category A viewing reviewed. Offline headline mapping only. | Specific automation route and rights, 2024 coverage, published vintages and revisions, verified schema and timestamp behavior. [MoSPI](mospi.md#phase-41b0-headline-cpi-qualification) |
| PIB | Official distribution and RSS directory reviewed. Alternate dissemination artifact, never an independent shock for a copied authority release. | Route terms, historical coverage and timestamp proof, ministry-origin and third-party rights, retention and deduplication. [RSS directory](https://www.pib.gov.in/ViewRss.aspx?lang=1&reg=20) |
| SEBI | RSS directory covers notices by class. Copyright policy requires permission for reuse. | Specific attachment and transformative use approval, effective versus issue dates, supersession, feed completeness and quota. [RSS directory](https://www.sebi.gov.in/rss.html) · [Website policy](https://www.sebi.gov.in/website-policy.html) |
| NSE | Systematic public-site collection remains blocked. Licensed delivery is a separate route. | Relevant non-display and historical product, specific contract/fee, timing and entitlement approval. [Website terms](https://betanseapi.nseindia.com/static/nse-terms-of-use) · [Data usage policy](https://betanseapi.nseindia.com/static/market-data/nse-data-policy) |
| NSDL | Official pilot catalogue describes FPI/DII reports. Custodian reporting can cover previous trading days. | Approved production route, provisional/confirmed lineage, update time and as-of coverage, machine access and retention rights. [FPI catalogue](https://pilot.fpi.nsdl.co.in/Reports/ReportsListing.aspx) |

The [offline contracts](../architecture/lld/indian-publication-contracts.md) neither register nor qualify a real provider. Database and fixture permissions retain their existing scope.

## Phase 4.1C.0 global dataset queue

The [instrument dossier](upstox.md#phase-41c0-global-instrument-qualification) separates exact documented keys from display labels, generic endpoint parameters from global product claims, and contractual permission from observed account access. Start any separately authorized Upstox qualification with a single identified key. Establish economic basis, origin, currency, scale, calendar, source timestamp, entitlements and historical corrections first. Global refresh categories are product documentation. No instrument coverage or latency was measured.

The [FRED and ALFRED dossier](fred.md#phase-41c0-restrictions-and-candidate-roles) lists possible future research context. Both remain blocked. No alternate surface is approved. [Phase verification and gates](../status/phase-4.1c.0.md).

## Phase 4.2B expectations coverage

The synthetic evaluator consumes no real expectation dataset. Existing release calendars and official actuals do not supply qualified pre-announcement consensus. Forecasts from individual authors, true survey aggregates, market-implied inputs and research proxies require independent coverage, provenance, scope and rights verification before they can become real inputs. Approved provider scope and the FRED/ALFRED and NSE restrictions are preserved. [Interpretation boundary](../architecture/lld/surprise.md).

## Phase 4.2C.2 and 4.2C.3 company and sector route readiness

The [official-source and retail readiness matrix](../status/phase-4.2c.2-4.2c.3.md#official-source-route-readiness) covers all eight candidate families. Upstox documents instrument news retrieval. No qualified overseas company and sector news wire, replayable news archive or article-processing rights were established for GMIE. The synthetic planning interface confers no authentication, provider activation, automation, retention or training authorization.

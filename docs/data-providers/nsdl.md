# National Securities Depository Limited

**Officially documented in part, reviewed 2026-12-16.** NSDL is the official source operator. The [primary portal](https://www.fpi.nsdl.co.in/) and its `/Reports/ReportsListing.aspx` page were inaccessible via the web tool. Its [official pilot catalog](https://pilot.fpi.nsdl.co.in/Reports/ReportsListing.aspx) lists latest/current-month FPI, DII, archives, sector data, AUC and debt utilization. A [pilot annual report view](https://pilot.fpi.nsdl.co.in/Reports/Yearwise.aspx?RptType=5) labels aggregate values in INR crore. Intended use is cross-session institutional context and provenance-aware report reconciliation.

| Item | Qualification |
| --- | --- |
| Interface and auth | Public pilot pages were accessible as documents. Productized production API, permitted download method, query parameters, pagination, credentials and optional fields are unverified. The pilot is discovery evidence only. |
| Shape and units | Published reports may be reported as HTML tables; verify every format, reporting period, currency, scale and categories. No qualified timestamp format or timezone contract; a trade date does not establish first availability. |
| Availability and operations | Pilot lists archive categories. Actual history, time of day, provisional versus final schedules, revision mechanisms, delays, machine errors and rate limits remain unverified. No polling recommendation until a permitted mechanism is confirmed. |
| Revision and validation | Propose report family, report period, market/asset segment and revision as identity; keep custodian/depository scope distinct from exchange provisional figures. Validate sign, scale, coverage and separate cash from derivatives. |
| Rights and costs | Publicly readable pilot documentation only. Personal automated data access, non-display, retention and private ML/research rights, required agreement/account and total fees are unverified. |
| Runtime and open issues | No source runtime testing. Resolve production access and approved routes, explicit data definitions, report-time provenance, revised/final treatment, historical coverage and permissions. |

**Proposed engineering decision.** Apply the [registry's shared acquisition, error and rights controls](registry.md#common-engineering-qualification). Keep the source disabled.

## 4.0B report dictionary and comparability

The [official pilot monthly FPI report](https://pilot.fpi.nsdl.co.in/Reports/Monthly.aspx) provides **OBSERVED** evidence of report layout. The production portal and any supported production machine route remain **UNVERIFIED**. Report URLs are public report views; a working report link is not a published API. The displayed report surfaces expose no standardized schema, pagination, timestamp, query parameter contract or collection quotas.

| Displayed report fields | Meaning and constraints |
| --- | --- |
| Date, asset class and investment route | Date-level report context, with asset and route categories. Carry grouping labels only when the table structure warrants it. Separate cash, debt and other classes and distinguish investment route from security identity. |
| Gross purchases, gross sales, net investment | INR crore per documented report. Net may be reported and checked arithmetically using the same scope. Dash/grouping and continuation markers are not numerical values. |
| Net USD value and USD/INR conversion | USD amount in report-defined scale and contemporaneous conversion rate where present. Keep original currency columns and verify report rounding and line scope. |
| Latest/current-month, yearly archive, sector, AUC and debt utilization | Catalog distinguishes report families. Assets under custody are holdings, distinct from flow. Aggregate measures do not identify execution broker, NIFTY instrument or individual expiry. |

The pilot methodology contrasts same-trade-date provisional exchange figures from trading members with custodian/depository confirmed data that can include earlier trading dates. Track reporting cutoff, confirmation status and method as separately evidenced attributes. Do not merge or overwrite figures across the two bases. Exact production publication time, vintage retention and revision tracking remain unverified. Treat as delayed or cross-session research context only. Future config could specify approved route, dataset/report identity, scale and cutoff rules. **RESEARCH ONLY**, with automated access, raw retention, non-display and training rights unresolved.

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

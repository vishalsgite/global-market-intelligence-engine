# FRED and ALFRED

**Officially documented, reviewed 2026-12-16.** The Federal Reserve Bank of St. Louis operates [FRED](https://fred.stlouisfed.org/docs/api/fred/) and [ALFRED](https://fred.stlouisfed.org/docs/api/fred/alfred.html). Data originate from multiple organizations. Intended use is U.S. rates, risk and macro context with real-time periods and revisions. The owner has no FRED account. API testing is blocked pending registration and a key; public series pages were reviewed. All candidates remain disabled.

| Documented HTTPS GET, API v1 | Required beyond `api_key` | Selected optional and response |
| --- | --- | --- |
| [Series metadata](https://fred.stlouisfed.org/docs/api/fred/series.html) | `series_id` | `file_type`, real-time range. Series metadata, units and frequency. |
| [Observations](https://fred.stlouisfed.org/docs/api/fred/series_observations.html) | `series_id` | Observation date boundaries, `vintage_dates` or real-time bounds, `limit`, `offset`, `output_type`, `file_type` and transformations. Response contains observation date, real-time interval and value. Preserve native units and explicit missingness. |
| [Vintage dates](https://fred.stlouisfed.org/docs/api/fred/series_vintagedates.html) | `series_id` | Real-time bounds and paging. Returns vintage dates where observations changed or appeared. |
| [Release dates](https://fred.stlouisfed.org/docs/api/fred/release_dates.html), [all releases](https://fred.stlouisfed.org/docs/api/fred/releases_dates.html) | `release_id` for specific release | Real-time bounds, paging, inclusion of dates without data, format and sort. Release metadata lists date-level context. |
| [Series release](https://fred.stlouisfed.org/docs/api/fred/series_release.html) | `series_id` | Format and real-time bounds. Release identity and metadata. |
| [Series updates](https://fred.stlouisfed.org/docs/api/fred/series_updates.html) | None | Time filters, format and paging. FRED update-time inventory restricted to recently updated series (past two weeks). |

Observation and vintage dates are YYYY-MM-DD without an intraday timezone in those fields. Retain the publisher's own release context and local first observation. FRED explains that its listed release dates can differ from data availability. Treat FRED updates as server metadata. Never use the default current vintage to answer historical as-of queries. Capture each changed version under series, observation period and qualified vintage; record later repairs/revisions separately. Deduplicate observations within the same identity and vintage while retaining independent observations when availability differs.

| Series and published table | Definition, unit and release | Published history starts |
| --- | --- | --- |
| [DGS10](https://fred.stlouisfed.org/data/DGS10) | 10Y constant maturity Treasury yield, daily percent, Fed H.15 | 1962-01-02 |
| [DGS2](https://fred.stlouisfed.org/data/DGS2) | 2Y constant maturity Treasury yield, daily percent, Fed H.15 | 1976-06-01 |
| [DFF](https://fred.stlouisfed.org/data/DFF) | Effective federal funds rate, daily seven-day percent, Fed H.15. Distinct from the policy target/decision. | 1954-07-01 |
| [VIXCLS](https://fred.stlouisfed.org/data/VIXCLS) | CBOE VIX daily closing index, CBOE Market Statistics. Separate from India VIX. | 1990-01-02 |
| [DTWEXBGS](https://fred.stlouisfed.org/data/DTWEXBGS) | Nominal Broad U.S. Dollar Index, daily index Jan 2006=100, Fed H.10. Distinct from DXY. | 2006-01-02 |
| [CPIAUCSL](https://fred.stlouisfed.org/data/CPIAUCSL) | U.S. all-items CPI-U monthly SA index 1982–84=100, BLS CPI | 1947-01-01 |
| [PAYEMS](https://fred.stlouisfed.org/data/PAYEMS) | Total nonfarm payroll employment, monthly SA level in thousands, BLS Employment Situation | 1939-01-01 |
| [GDPC1](https://fred.stlouisfed.org/data/GDPC1) | Real GDP quarterly, billions chained 2017 USD at SA annual rate, BEA GDP | 1947-01-01 |
| [PCEPI](https://fred.stlouisfed.org/data/PCEPI) | PCE price index, monthly SA index 2017=100, BEA Personal Income and Outlays | 1959-01-01 |

**Proposed engineering decision.** Align 2Y/10Y by eligible observation date and knowledge boundary for descriptive spread research. Avoid inferring intraday release, release-to-feed delay or intact vintage coverage from earliest table dates. Anchor scenarios to release metadata and measured observations, then choose bounded rates by series. Use `limit/offset` where documented, handle pages and missing values explicitly, validate units, dates and decimals. [API v1 error docs](https://fred.stlouisfed.org/docs/api/fred/errors.html) describe structured errors and 120 requests/minute before 429. Apply backoff and quarantine invalid data.

**Rights and cost.** [API terms](https://fred.stlouisfed.org/docs/api/terms_of_use.html) require a registered key and respect for originator restrictions. The CBOE [series notes](https://fred.stlouisfed.org/series/VIXCLS) explicitly identify third-party copyright. The Fed H.15/H.10, BLS CPI/payrolls and BEA GDP/PCE candidates each retain their documented originators. Verify personal access versus durable automated non-display use, retention and private ML/research by series and applicable originator policy, including attribution and derivative sharing. At review none is qualified for GMIE ingestion. Actual total fees and any third-party rights charges are unverified; no purchase authorized.

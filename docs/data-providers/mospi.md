# Ministry of Statistics and Programme Implementation

**Officially documented in part, reviewed 2026-12-16.** India's MoSPI/NSO operates the [portal](https://www.mospi.gov.in/). Its [FAQ](https://mospi.gov.in/faq) documents release-calendar announcements, GDP dissemination and revisions. [Official CPI material](https://www.mospi.gov.in/uploads/Marquee/doc-3ee743c5-3e59-4e72-9955-9230961d8090.pdf) describes press releases and eSankhyiki access. An [official presentation](https://www.mospi.gov.in/sites/default/files/cocsso/Break%20Out%20Session%2011_28th_COCSSO.pdf#page=165) describes an API facility without establishing a tested contract. The main and [calendar URL](https://mospi.gov.in/release-calendar) exposed only an iframe shell to the web tool. Intended scope is Indian CPI, GDP, pertinent statistical releases and amendments.

| Item | Qualification |
| --- | --- |
| Interface and auth | Official public documents and downloadable tables, acquisition method to verify after rights clearance. API paths, HTTP methods, parameters, auth and account conditions remain unverified. Use only approved publications or documented APIs. |
| Shape and units | Calendar entries, press notes and statistical tables. Validate series definition, base year, prices, currency scale, seasonal basis, reference period, estimate stage, file schema and required fields. Timestamp field format, zone and granularity must be evidenced per release. |
| Availability and operations | Published schedule and revisions documented; actual first availability, historical vintages, polling cadence, page sizes, throttling and errors are unverified. Never replace actual release timing with a calendar slot. |
| Revision and validation | Propose series and classification, base-year vintage, period, estimate stage and revision ID. Keep provisional and revised estimates separate, preserve rebase distinctions, and validate national versus subgroup and current versus constant prices. |
| Rights and costs | [Copyright policy](https://www.mospi.gov.in/CopyrightPolicy) describes conditional reuse for Category A under the statistical dissemination guidelines, with attribution and applicable conditions. Classify each dataset and verify authorization for automated non-display, retention and private ML, including third-party rights and access fees. Actual cost unverified. |
| Runtime and open issues | No runtime testing. Qualify actual release payloads, public/API methods, revision depth, acquisition rights, base-year differences and historical time precision. |

**Proposed engineering decision.** Apply the [registry's shared acquisition, error and rights controls](registry.md#common-engineering-qualification). Keep the source disabled.

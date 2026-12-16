# Press Information Bureau

**Officially documented in part, reviewed 2026-12-16.** PIB operates under India's Ministry of Information and Broadcasting. The [portal](https://www.pib.gov.in/) and [RSS directory](https://www.pib.gov.in/ViewRss.aspx?lang=1&reg=1) publish ministry press releases and list media and photo feeds. GMIE intends to consider press releases for material fiscal, tax, economic and ministry policy. The site landing page redirected to a Hindi region/language view in review. The policy page attempted at `https://www.pib.gov.in/WebsitePolicy.aspx` was inaccessible in the web tool, so general reproduction terms for this feed remain unverified.

| Item | Qualification |
| --- | --- |
| Interface and auth | Candidate HTTPS GET to the published press-release RSS route `https://pib.gov.in/RssMain.aspx?ModId=6&Lang=1&Regid=1`. These are the published values for that feed; parameters' general requiredness is unverified. No account documented for RSS. The web tool could not open its body. |
| Shape and units | RSS proposed for release links and metadata with page-level ministry/published details. Actual item schema, required fields, timestamp format and timezone are unverified. Financial units are release-specific. |
| Availability and operations | Poll only after feed rights and cadence qualification. Delay, archive completeness, pagination, rate limits and error contract are unverified. |
| Revision and validation | Propose release identity with ministry, language and region, and link translations without treating them as independent corroboration. Capture corrections and effective dates separately. Distinguish press notice, enacted policy and effective rules using evidence. |
| Rights and costs | Public personal discovery. Terms for automated non-display use, permitted retention, private ML/research, attachments and third-party rights are unverified. Total fees and production account requirements are unverified. |
| Runtime and open issues | No runtime testing. Confirm feed document bodies, correction practices, regions/languages, official publication semantics and rights. |

**Proposed engineering decision.** Apply the [registry's shared acquisition, error and rights controls](registry.md#common-engineering-qualification). Keep the source disabled.

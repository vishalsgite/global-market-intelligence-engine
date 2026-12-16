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

## 4.0B release and rights evidence

[PIB terms, Copyright Policy](https://www.pib.gov.in/ContentPage.aspx?lang=2&menuid=19&reg=48) are readable through the official terms link and allow accurate reuse with conditions, exclude third-party material and require attribution when published to others. This resolves discovery of reproduction terms. Systematic automation, non-display training and durable storage by artifact scope still need confirmation.

| Operation or artifact | Record fields and meaning | Qualification |
| --- | --- | --- |
| Official RSS directory and press-feed GET | `ModId=6,Lang=1,Regid=1` are published feed selectors. Public feed body, content type, item requiredness, revision and time zone were inaccessible via the research tool. | **DOCUMENTED** feed discovery only. No supported REST, paging, rate or retry agreement established. |
| [Archive view](https://www.pib.gov.in/allrelease.aspx?lang=1&reg=1) and [RoDTEP example](https://www.pib.gov.in/PressReleasePage.aspx?PRID=2318052&lang=1&reg=3) | `PRID` displayed release ID, ministry, headline, body, locality/byline, displayed posted time to minutes, language/region representations and linked original policy/attachment where present. The sample distinguishes posting from underlying notification and policy dates. | **OBSERVED** public document, no explicit offset in posted label, immutable update history and archive completeness unverified. Use document links for underlying authority. |
| [Routine ministry publication](https://www.pib.gov.in/PressReleseDetailm.aspx?PRID=2350286&lang=1&reg=1) | Same release system contains ordinary notices. Visitor counters are display metadata, unrelated to market novelty. | No blanket market relevance for a ministry or title. Validate relationship to source notification, effective clauses, mirrors and translations. |

**RESEARCH ONLY.** Future config may define permitted feed/region/language selectors, ministry scopes, licensed attachment rules, revision identity and timezone evidence. Do not assume translations independently corroborate a release.

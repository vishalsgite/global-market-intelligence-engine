# Reserve Bank of India

**Officially documented, reviewed 2026-12-16.** RBI owns and operates its [portal and RSS registry](https://www.rbi.org.in/Scripts/rss.aspx). It provides press release, notification and speech feed links, official [MPC meeting schedules and monetary framework](https://www.rbi.org.in/scripts/FS_Overview.aspx?fn=2752), minutes and [decisions](https://www.rbi.org.in/Scripts/BS_PressReleaseDisplay.aspx?prid=63742). Intended coverage includes repo, CRR, stance, outlook, forward guidance and banking liquidity operations such as auctions and open-market operations. The schedule is an expectation about event timing; assess actual release evidence separately.

| Item | Qualification |
| --- | --- |
| Interface and auth | Public documentation links HTTPS RSS for press releases, notifications and speeches. Candidate method GET without documented auth or query parameters. The web tool could not access `pressreleases_rss.xml`, `notifications_rss.xml` or `speeches_rss.xml` on `rbi.org.in`. |
| Shape and units | RSS registry describes titles, summaries and linked full documents. The actual fields, requiredness, timestamp formats and offsets remain unverified. Document concepts may be percent, basis points or INR units; use explicit source scale. |
| Availability and operations | Provider publishes calendars/documents. Feed freshness, delay, pagination, rates, archive depth, historical time of publication and errors are unverified. Polling near verified events only after qualification, with separate treatment for speeches and minutes. |
| Revision and validation | Propose source document identifier, type and version with content hash where permitted. Link amended releases and retain original effective times and evidence. Validate issuer, reporting period, action versus commentary and explicit percent/bps. |
| Rights and costs | [RBI policy](https://www.rbi.org.in/Scripts/Disclaimer.aspx) permits accurate unmodified reproduction with attribution under stated conditions and excludes third-party material. Public personal access is documented; automated non-display, retention policy, transformations and private ML use need confirmation. No feed credential documented. Actual total costs or other account requirements unverified. |
| Runtime and open issues | No runtime testing. Feed-body access, quotas, schema, rights and available historical precision remain open. |

**Proposed engineering decision.** Apply the [registry's shared acquisition, error and rights controls](registry.md#common-engineering-qualification). Keep the source disabled.

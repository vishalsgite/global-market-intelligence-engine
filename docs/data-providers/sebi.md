# Securities and Exchange Board of India

**Officially documented, reviewed 2026-12-16.** SEBI operates the [RSS registry](https://www.sebi.gov.in/rss.html) and portal. The official RSS discovery covers circulars, orders/rulings and press releases. Intended use includes derivatives, position limits, margin, settlement and infrastructure notices plus effective dates and amendments.

| Item | Qualification |
| --- | --- |
| Interface and auth | Candidate HTTPS GET to the published `https://www.sebi.gov.in/sebirss.xml`. No mandatory query parameters or account documented for public RSS. Feed body was inaccessible via the web tool. Linked official detail documents may require separate rights. |
| Shape and units | RSS is documented XML with headlines, summaries and links. Item GUIDs, requiredness, publication zone/precision and any optional fields remain unverified. Rules may use percentages, cash amounts or contracts identified in the underlying notice; no uniform numerical unit. |
| Availability and operations | No qualified delay SLA, polling cadence, pagination, rate limits, machine error contract or archive/vintage completeness. Propose feed discovery with conditional fetch after validation, with hard stop for blocked retrieval. |
| Revision and validation | Use issuing authority, circular/order number, document hash when permitted and effective applicability. Model amendments, corrections and supersession as evidence links. Regulatory importance and immediate predictive relevance are separate. |
| Rights and costs | Public personal browsing documented. [Website policy](https://www.sebi.gov.in/website-policy.html) requires permission to reproduce, accurate attribution and separate third-party authorization. Automated non-display use, retention and private ML/research rights and any permissions cost remain unresolved. |
| Runtime and open issues | No runtime testing. Confirm publication/availability semantics, rights, field contract and correction tracking. |

**Proposed engineering decision.** Apply the [registry's shared acquisition, error and rights controls](registry.md#common-engineering-qualification). Keep the source disabled.

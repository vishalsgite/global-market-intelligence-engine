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

## 4.0B document contract and legal clocks

**RESEARCH ONLY** for official publications. **LICENSING BLOCKED** for any intended automated archive/non-display/ML until SEBI confirms rights. Account-free manual portal access is distinct from authorization for programme collection. No separate production REST or WebSocket contract established.

| Record type | Observed fields or document semantics | Temporal rule |
| --- | --- | --- |
| Gazette/circular/order document | Document identifier where shown, issuing department, title, addressee, clause references, signed text, attachments and amendment references. [Commodity-derivatives circular example](https://www.sebi.gov.in/sebi_data/attachdocs/nov-2026/1794917100786.PDF#page=2) has a specific implementation clause. Numerical thresholds depend on the rule and instrument family. | Preserve displayed document date, effective date, compliance deadline and amendment/supersession separately. The commodity example demonstrates contract shape only. |
| Press release | [Release 53/2026](https://www.sebi.gov.in/media-and-notifications/press-releases/sep-2026/sebi-to-review-settlement-price-methodology-for-derivative-contracts-in-the-light-of-cas-rollout_104260.html) documents review of derivatives settlement methodology. | A press release about review supplies no effective rule unless subsequent authoritative evidence does. |
| Consultation | [Settlement consultation](https://www.sebi.gov.in/sebi_data/attachdocs/dec-2025/1764859538149.pdf) describes proposed changes and process. | Preserve proposal and adoption identities and link related evidence. |
| RSS | Published `/sebirss.xml` GET maps to discovery of circulars, orders/rulings and press releases. | Exact time zone, time precision, GUID, history, source correction and feed ordering remain unverified. |

Future config may include topic filters, canonical SEBI host/path, RSS and public document types, permitted retention and an amendment policy. Public views have no verified request/body/pagination/rate limits or stable machine fields. No live probe was executed.

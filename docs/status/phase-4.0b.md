# Phase 4.0B external source qualification

**Disposition. External source qualification partial — specific capability gaps remain.** Offline research is ready for independent inspection. Provider-level technical and rights gaps block all production acquisition. The authorized scope covers research records only.

## Baseline and boundaries

Started in `C:\Users\vshls\Downloads\global-market-intelligence-engine` on clean `main` at `2a6c90110598cc00f9e2341419d56aa20ac00101`, with no remote. No reset or upstream repository or infrastructure modification. The [4.0A-R report](phase-4.0a-r.md) and [4.0A-R.1 report](phase-4.0a-r.1.md) preserve the previously executed nine-test, Java 21/Spring Boot 4.1.3 and isolated Kafka 4.3.2/PostgreSQL 16.16 runtime evidence. The full vulnerability scan and independent review have not been verified. Local foundation closure alone provides no approval for production implementation.

The research uses current official documentation and inspected public artifacts. No machine API test, account, subscription, source polling, provider login, bulk download, proprietary fixture, publication or actual upstream client was performed. S1, S2, other services and shared infrastructure are outside the change set. Runtime configuration remains NIFTY and empty provider allow-list. No production or infrastructure files, POM, Java or Docker changes.

## Evidence and deliverables

| Authoritative document | Role |
| --- | --- |
| [External information requirements](../requirements/external-information.md) | Coverage, access, temporal precision and gaps per requirement. |
| [Source registry](../data-providers/registry.md) and its eight source records | Provider mechanism, available fields, qualification by dataset, 15 gates and provider limitations. |
| [Official evidence register](../data-providers/evidence.md) | Traceable official URLs, researched claims, classification and effective-date caveats. |
| [Rights, cost and owner actions](../data-providers/rights.md) | 13 independent rights, scoped clauses, owner questions and recurring cost uncertainty. |
| [Feasibility](../financial-research/external-feasibility.md) | Scheduling, freshness, revisions, all horizons, research hypotheses and timing design. |
| [Configuration and verification](../data-providers/testing.md) | Non-executable config/fixture inventory, failure cases, identity and novelty. |
| [Integration](../contracts/integration.md) and [roadmap](../roadmap/phases.md) | Reused upstream authority and ownership, remaining decisions and gate. |

## Material capability gaps

| Finding | Priority and scope | Evidence, risk and closure dependency |
| --- | --- | --- |
| B01 | High, J01 and A01/A02 | [Upstox](../data-providers/upstox.md) global indications vary per key and news has narrow lookback/coverage. No complete first-hand geopolitical feed or uniform real-time executable global quote stream. Verify instrument/venue identity, rights and clocks under owner authorization; suppress uncovered inputs. |
| B02 | High, K02 | [Coverage](../requirements/external-information.md) found no structurally supported archived pre-event consensus/distribution. Preserve unknown surprise, never use prior as consensus. |
| B03 | High, B02/C02/D01/K01 | [FRED and ALFRED](../data-providers/fred.md) terms block intended pipeline storage and ML; date-level archive cannot support minute first-known by itself. Written exception is a prerequisite even with a key. |
| B04 | High, G01/H01/I01 | [NSE](../data-providers/nse.md) website automation is prohibited and paid daily corporate option is delayed. Require scoped data contract and distribution path before machine access. |
| B05 | High, A01/A02/H01/I01 | Entitlements, price basis, timing and full fees unverified on Upstox. Confirm specific dataset rights and request narrowly scoped account test approval separately. |
| B06 | High, K01/C01 | [MoSPI](../data-providers/mospi.md) calendar/embargo disagreement, revisions and possible rebases; never infer exact availability or splice current history. Need archive and publishing evidence. |
| B07 | Medium, H01 | [NSDL](../data-providers/nsdl.md) pilot observations cannot establish production collection authority or cutoff, and custodian/venue reports differ. Obtain official production contract. |
| B08 | Medium, B01/G01/F01 | Official RSS bodies in RBI, SEBI and PIB were inaccessible to the research browser. Provider-supported machine contracts, exact clocks and automation/retention rights remain open. |
| B09 | Medium, all categories | Actual latency distributions, archive completeness and many public-document optional fields and transport/rate details remain unverified. Restrict cutoff use and fixture tests until rights and timing evidence exist. |
| B10 | Medium, all | Independent reviewer access and complete vulnerability scan remain pending. No approved private Git remote configured at baseline. |

## Repository validation and review delivery

The phase validation is lightweight and specific to Markdown changes: repository baseline, documentation links, diff whitespace, approved paths, staged sensitive material screen and unchanged runtime configuration. A fresh offline `mvn -B -ntp -o verify` on Java 21.0.9 completed with BUILD SUCCESS in 8.561 s, nine tests, zero failures, errors or skips. The elapsed test time in `target/surefire-reports/com.zerored.gmie.GmieApplicationTest.txt` was 5.611 s. Expected negative configuration cases logged startup validation errors. Kafka/PostgreSQL and container qualification are carried forward from 4.0A-R.1. Git records the exact file manifest and reviewed snapshot; verify with `git show --stat HEAD` and `git status --short`. No remote publication is authorized. Supply the actual verified private repository URL and explicit push approval, and grant the reviewer private read access through the owner-approved channel.

## 4.0C review prerequisites

Independent review and separately authorized financial/architecture work. Resolve event/record/revision identity, origin-vs-availability authority, date-only eligibility and narrow one-session interpretation. Research horizon-by-horizon incremental predictiveness, expiry, reversal/volatility and risk-only paths with S1/S2 domestic baselines, default exclusion for insufficient evidence and out-of-sample controls. Upstox scoped REST is the strongest candidate for adapter design after owners verify entitlement, rights, product identity and timestamp evidence. Keep all sources disabled. S1 approved summaries/calendars and S2 eligible authoritative analytics only; no internal DB or private shadow access. Reconcile S3/S7/S8 contracts separately, with no invented topic or schema. No 4.0C or later phase work commenced.

# Phase 4.1B.0 Indian publication qualification

Approved starting revision `1d688b58dada8c424ae01eb58fb190bd1bc09af5` under independent reference **GMIE-4.1D-R.1-IR-001**. The review authorized synthetic foundation closure and bounded Indian source qualification. Phase 4.1B.0 completed within that boundary.

| Candidate | Document and mapping outcome | Live blocker |
| --- | --- | --- |
| RBI MPC policy repo resolution | Published resolution, implementing notice, schedule, archive and RSS roles distinguished. Verified extractable decision fields and implemented invented-field mapping. | Exact first-publication timing, supported machine delivery and format, quotas, retention and permitted non-display analytical use unresolved. |
| MoSPI CPI General | NSO headline publication and populations, index/percent units, stages, rebase, and calendar/embargo distinction reviewed. Implemented invented headline and prior-period revision mapping. | Legacy manual does not verify the modern CPI API. Confirm continued machine schema/availability, archived vintages, and acquisition, retention and ML scope. |
| PIB, SEBI, NSE and NSDL | Documented future gates in the provider registry. | No adapter qualification in this phase. Public-site NSE automation remains blocked. |

### Acceptance ledger

| Check | Disposition and evidence |
| --- | --- |
| Source qualification | **PASS** for documentation and offline field shape only. [Evidence set R03–R06 and M03–M06](../data-providers/evidence.md#phase-41b0-revalidation) and [rights register](../data-providers/rights.md#phase-41b0-publication-reader-decisions). |
| Mapping and values | **PASS**. Two synthetic typed mappers shared a validated release, time and edition contract. Tests cover valid mappings, schema changes, malformed or absent fields, scale, units, distinct populations and bases, and unknown expectations. |
| Temporal/revision behavior | **PASS**. Tests cover delayed and unreceived publications, calendar versus actual time, date-only precision, duplicate decisions, corrections and later CPI prior-period revision without retrospective leakage. |
| Entitlement and scope fences | **PASS**. Existing regressions and new cross-dataset/real-provider denials passed. No real route, credentials, acquisition, Kafka or production persistence were enabled. |
| Durable compatibility | **PASS**. Real isolated PostgreSQL 16.16 round-tripped synthetic CPI and MPC facts using unchanged V1/V2 migrations, including a duplicate, revised value, restart and historical view. Non-numeric contract fields are offline metadata. Production replay, retention, erasure and historical backfill are separate. |
| Market relevance | **PASS** for [research prerequisites](../financial-research/indian-release-prerequisites.md). No market dataset or numerical impact conclusions. |
| Actual access rights, coverage, latency and predictive value | **BLOCKED / NOT QUALIFIED** outside this authorization. |
| Independent Phase 4.1B.0 review and later provider activation | **PENDING**. Separate owner authorization and entitlement verification must precede any real acquisition. |

### Executed verification

- `mvn -B -ntp -o -Dtest=IndianPublicationOfflineTest test` passed 17 tests, zero failures, errors or skips.
- `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` invoked `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. **177 passed**, zero failures, errors or skips, in 1 minute. The run included all 159 prior tests, the 17 new offline tests, and one new PostgreSQL round-trip. This suite ran 27 real PostgreSQL tests. The previously exercised, separately selected populated V1 upgrade remains historical evidence because migration files are unchanged.
- The PostgreSQL fixture used the reviewed image, a unique bridge and volume, and a dynamic loopback port. Only its own labeled resources were started. Cleanup and the absence of residual fixture resources were checked. `docker compose -f compose.yaml config --quiet` validated the unchanged Compose file without starting it.
- Transcripts `gmie-41b0-offline.log` and `gmie-41b0-full.log` reside in the host temporary directory. No provider outputs, credentials or test build artifacts are committed.

Scope remained GMIE only. Service 1, Service 2, other services, and shared resources were untouched. NIFTY-first, inactive BANKNIFTY and disabled external providers remain in force. No real provider document collection, authenticated requests, automated website scraping or account creation occurred. Official documentation and publication references were inspected manually for qualification; all code fixtures are invented.

# Indian release contracts and offline mapper boundary

[Staged transport and route blockers](provider-acquisition.md#evidence-bridge) covers the later RSS discovery and legacy MoSPI row parsing path. Neither discovery nor legacy rows establish a separate release projection.

Phase 4.1B.0 scope under `GMIE-4.1D-R.1-IR-001`. The [RBI](../../data-providers/rbi.md#phase-41b0-mpc-qualification) and [MoSPI](../../data-providers/mospi.md#phase-41b0-headline-cpi-qualification) dossiers establish which fields have official publication evidence. The Java inputs represent invented, explicitly extracted fields. There is no specimen wire format, page parser, feed reader, spreadsheet reader or network client.

## Common release envelope

| Field | Semantics |
| --- | --- |
| Dataset, schema, release ID, document reference | Explicit configured synthetic `IN_MEMORY` dataset and exact mapper schema. The supplied release ID locates the issue. The opaque document reference supports provenance. The authority's URI and rights are future retrieval configuration and never enter the offline mapper. |
| Displayed issue date | Civil date printed by the authority. If actual publication is absent, preserve date-only precision in India time. |
| Scheduled slot and embargo | Independently supplied fields. The scheduled slot is expectation context. An embargo is an earliest publicly admissible bound. Fixtures reject publication or receipt evidence earlier than the embargo. |
| Actual publication and first observed availability | Actual publication carries `Stamp` origin/precision/bounds. First fixture observation, receipt, known time, and qualification are explicit. A known publication upper bound and evidenced qualification yield a conservative fixture availability bound; the temporal evaluator checks source and processing clocks before any eligible cutoff. Equal cutoff timestamps require existing ordering evidence. These inputs contain no producer or consumer acknowledgements. |
| Edition | Native edition token, original/reprint/revision/correction classification, and same-subject predecessor edition for non-originals. Unknown or ambiguous changes require an upstream evidence decision before mapping. Explicit authority withdrawal handling remains future work for these routes. |
| Numbers | Plain, bounded decimals and metric-specific units. Missing optional values remain empty. Percentage values are in percent units, not fractions; basis points and index points occupy separate fields. |

Future source-reading ports would accept an approved dataset/route/account/purpose request and return a permitted artifact reference, format version, observed receipt and clock proof, usage decision, and unknown/partial/failure status. They require separate rights, byte/rate limits, schema, idempotent retries, and stable evidence identity. The existing real-provider activation gates and the sealed acquisition boundary stay intact.

## RBI MPC decision

`RbiMpcOfflineMapper` validates an MPC resolution with LAF policy repo instrument, logical decision identity, announcement date and announced rate in percent. Optional fields preserve the previous rate, explicitly reported signed change in basis points, exact stated stance label, independently referenced meeting window, and effective date with its evidence reference. If both rates and a move are supplied, the difference in percent units multiplied by 100 must match the reported basis points. Individual votes and forecasts cannot substitute for the adopted decision. The mapper leaves the previous rate or change absent when omitted. The numeric prior fixture field describes a value in the selected issue. A separate implementing notice requires its own clock and an entitled point-in-time join before enriching a real decision.

Minutes, speech or Governor commentary, meeting schedule, liquidity operation and other press release classes are not eligible MPC decisions. Scheduled meeting dates stay attached as referenced context. The effective date here is descriptive and never confers publication or valid-time eligibility. Expectations are explicitly unavailable. The announced, prior and move observations have separate facts within the same logical decision and their own edition/predecessor. Release identity and attachment provenance remain in the offline contract.

## MoSPI CPI General

`MospiCpiOfflineMapper` covers All-India General CPI headlines in Rural, Urban and Combined populations. The selected base-year allowlist is immutable and accepts only reviewed fixture bases 2012 and 2024. Reference period is a `YearMonth`; the generic fact uses day 1 solely as a period key. Each row declares its base, geography, population, provisional/final stage and edition. Index level must be positive in index points. Reported year-over-year inflation is signed percent (negative valid above −100%); it is neither a recomputation from rounded index levels nor a monthly change.

Each metric has its own observation identity scoped by dataset, series (general/base/population/geography/metric) and reference month. The same month and base can be revised by a later release with explicit predecessor evidence. A previous-period revision in a current release must be exactly one month earlier and share base and population. This fixture requires explicit lineage for final numeric projection. Unknown predecessor/final-without-lineage requires quarantine or separate qualified handling later. Linked back-series are excluded because a reconstructed base series carries separate comparability and vintage meaning. CFPI, divisions, states and item-level data remain outside this headline mapper. Expectations are explicitly unavailable.

Numeric facts use the existing `Observation` and revision contracts and fixture persistence where separately permitted. Non-numeric labels, schedule references, and release-stage fields are returned by the offline contract and are not a new durable storage schema. A missing optional field generates no numeric fact, refresh, zero or inferred withdrawal. A later document that explicitly retracts a value requires authoritative lineage and an independently qualified withdrawal policy.

## Future production storage qualification

The synthetic PostgreSQL journal proves lifecycle compatibility for permitted invented facts. Its grant class, clock origin, source namespace and database scope cannot authorize either actual provider. Its dataset-level replay floor deliberately withholds an absent historical subject after purge unless native source assertions prove freshness. Production needs separately approved provider archive and replay boundaries, archival backfill permissions, immutable vintage evidence, revision and correction handling, erasure requirements, and lawful deduplication metadata. A newly downloaded historic report does not become fresh evidence by virtue of receipt time. No migration is required here.

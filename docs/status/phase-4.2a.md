# Phase 4.2A event interpretation execution and review

**Scope:** synthetic GMIE event classification, identity, reconciliation and qualitative relevance. Entry acceptance **GMIE-4.1C.0-R.1-IR-001** at `a8b63471e4a3a9a3808d43d3ad198fa43a53e295` on `main`. The independent reviewer accepted the previous slice after core Java compilation and 14 behavioral probes, including the cross-session defect. The full prior 202-test report was reviewed without a separate rerun by that reviewer. This phase ran its own full Maven/PostgreSQL verification.

The [event interpretation contract](../architecture/lld/event-interpretation.md) records exact identities, scope and permission decisions, reconciliation and no empirical authority. It distinguishes approved mapper inputs from invented categories and preserves the public repository's existing review gates.

## Mandatory scenario ledger

| # | Requested case | Evidence |
| --- | --- | --- |
| 1 | Scheduled MPC without actual | Schedule qualified even after its appointed time. No actual at the earlier cutoff. |
| 2 | MPC linked under proven identity | Qualified calendar and mapped RBI rate share one canonical event. |
| 3 | Policy action and guidance | Distinct typed components in the same event. |
| 4 | No expectation evidence | RBI release keeps expectation and impact unavailable. |
| 5 | CPI provisional and revision | MoSPI fixtures retain original and later confirmed values at their eligible cuts. |
| 6 | CPI base and period incompatibility | Rebased claim stays in a distinct incomparable slot. Cross-period annotation withheld. |
| 7 | Announcement and legal effect | Proposal and notification retain separate stages. Future effective window stays future. |
| 8 | NIFTY regulatory scope | Qualified exact authority confirms explicit scope. |
| 9 | Unresolved regulatory scope | Insufficient applicability remains explicit. |
| 10 | Aggregate institutional report | Scope annotation alone cannot confirm NIFTY. Report stays unavailable at earlier cutoff. |
| 11 | Corporate exposure proof | Eligible effective-dated membership document confirms scope with exact lineage. |
| 12 | Missing exposure | No membership or a later effective window yields unresolved exposure. |
| 13 | Distinct simultaneous events | Independent release identifiers remain distinct at the same clock. |
| 14 | Multiple reports | Exact eligible proof reconciles the reports under the same canonical event. |
| 15 | Exact redelivery | Diagnostic relationship without an added contributor. |
| 16 | Same native v2 observation in multiple roles | The existing global mapper feeds current, historical and overnight views with one event ID. |
| 17 | Corroboration and novelty | Versioned independent support adds evidence. A translation/reprint remains repeated and defeats the conflicting claim of independence. |
| 18 | Repeated report with new component | Different substantive clause adds a component within the existing event. |
| 19 | Authoritative correction | Original binding and predecessor lineage carry into the qualified corrected edition. |
| 20 | Contradictory independent claims | Disagreement remains unresolved without a preferred value. Authority resolves only its scoped field and dissent remains visible. Agreeing contents can still have contradictory authoritative scope. |
| 21 | Ambiguous match | Candidate edges remain separate. Later proof can merge only at a subsequent eligible cutoff. |
| 22 | Shared-driver hypothesis | Typed evidence edge without causal inference, numerical effect or event merge. |
| 23 | Late availability | Later publication/receipt prevents early actual interpretation. |
| 24 | Correction with no look-ahead | Offline and PostgreSQL views reconstruct the earlier original and later correction. |
| 25 | Missing predecessor | Orphan correction withheld. Source authorization and revision closure precede interpretation. |
| 26 | Date-only timestamp | Minute-level interpretation withheld. |
| 27 | Overnight carry | Source event identity and revision remain stable. Novelty remains unchanged. |
| 28 | Stale source evidence | The original observation clock and configured role freshness produce a typed denial. |
| 29 | Unauthorized use | RESEARCH without DERIVE is insufficient in memory and on the PostgreSQL journal path. |
| 30 | Missing vs negligible | Missing evidence and empirically proven negligible effect have distinct meanings. The engine produces no empirical finding. |
| 31 | Numeric impact or sentiment | Only unavailable empirical output is constructible on the returned event contract. |
| 32 | Expired/purged evidence | The same live engine rereads original evidence and returns no interpretation after expiry or purge. Replay is blocked. Durable IDs cannot be admitted through the reserved memory namespace. |
| 33 | Native v2 publication | Isolated journal event read succeeds. Existing native v2 outbox fence denies preparation. |
| 34 | Eight real providers | Synthetic scope and existing real-provider refusal regressions pass. |
| 35 | NIFTY-only deployment | NIFTY remains the sole active underlying. BANKNIFTY is inactive and existing India VIX context is preserved. |

Tests are in [EventEngineTest](../../src/test/java/com/zerored/gmie/EventEngineTest.java) and [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java), with existing foundation, entitlement, configuration, temporal, normalization and storage regressions executed in the same build.

## Execution evidence

The initial focused cycle corrected a source category constant, defensive-copy lambda captures and the argument order in the new RBI fixture. The focused offline suite then passed. Two intermediate complete runs passed before the final identity and supersession adjustments. The exact final build and fixture are recorded below.

| Verification | Executed result |
| --- | --- |
| `mvn -B -ntp -o -Dtest=EventEngineTest test` | Initial completed focused suite passed 10 cases. Two further offline cases are included in the final full suite. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` on the final code in 1m04s. **216 passed, 0 failures, 0 errors, 0 skips.** All 202 baseline tests ran. There are 12 new offline event tests and 2 new PostgreSQL tests, with 33 PostgreSQL integration cases total. |
| Isolated PostgreSQL | Disposable `gmie-41d-cc5abcd604834666954408b265ab1b78`, PostgreSQL 16.16, port 52747 on loopback, dedicated network and volume, fsync and synchronous commit enabled. Post-run checks returned zero labeled containers, networks or volumes. |
| `docker compose -f compose.yaml config --quiet` | Exit 0. Shared Compose infrastructure was untouched. |

Both Flyway migrations remain byte-for-byte equal to the accepted baseline. No event database, dependency, deployment config, new provider, domain publication or persistent derived evidence repository was added. Service 1, Service 2, other services and shared infrastructure were untouched. No provider calls or credentials were used.

## Review and remaining gates

The stateless fixture scope relies on reviewed synthetic definitions and adjudications, conservative point-in-time evidence and independently authorized use. Coverage of real sources, historical exposure, matching expectations, corroboration from real authorities, reaction measurement and empirical forecasting value remain unverified. No native global v1/v2 linkage was added. Durable event graphs, release ingestion, source automation, real exposure, persistent projections, downstream delivery, and Phase 4.2B each require separate review and authorization.

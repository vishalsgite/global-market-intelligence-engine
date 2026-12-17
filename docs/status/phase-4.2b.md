# Phase 4.2B release and surprise verification

**Ready for independent review within the synthetic research scope.** Entry **GMIE-4.2A-R.1-IR-001** accepted `b83cb1f61bd181aa47b72f7e317feadc8e71c538`. The reviewer verified the prior revision and ran 15 successful published Java core checks. The prior full report listed 230 tests, including 35 PostgreSQL integrations. This phase ran its own complete suite with isolated PostgreSQL.

The [implementation contract](../architecture/lld/surprise.md) specifies exact matching, Cases A/B/C, unit rules, independent authorization, revisions, current knowledge, and future standardization prerequisites. The result is synthetic arithmetic and source eligibility evidence. Real expectations, matching surveys, a qualified standardization scale and any empirical market effects remain unavailable.

## Required scenario ledger

| # | Scenario | Executed behavior |
| --- | --- | --- |
| 1 | Matched actual and expectation | MoSPI synthetic actual matched to a separately identified publisher and preserved both native editions and grants. |
| 2–4 | Above, below and exactly matched | Exact signed differences and explicit numerical sign. |
| 5–7 | Missing expectation, missing actual, scheduled only | Cases B and C retain available facts, schedule or typed absence. A schedule supplies no actual. |
| 8 | Post-release expectation | Excluded with timing reason. |
| 9 | Post-release amendment | The earlier eligible edition remains matched after an amendment, both in memory and after journal restart. |
| 10 | Ambiguous or overlapping clocks | Withhold when uncertainty crosses the earliest actual bound. Comparable ordered tie qualifies in memory and an unrelated tie remains unproven. |
| 11 | Date-only expectation | Minute ordering stays unproven. |
| 12 | Retrospective acquisition | Withheld; an earlier publication with later local receipt also supplies no pre-release knowledge. PostgreSQL separately verifies later committed visibility even with earlier declared timestamps. |
| 13–16 | Reference period, CPI base, headline/core and adjustment | Incompatible fixture definitions are withheld, including conflicting population coverage. |
| 17–18 | Percentage points, basis points and wrong conversion | Exact conversion for a declared rate change. A policy-rate level cannot take a basis-point difference as its expectation. |
| 19–20 | Negative and exact decimal arithmetic | Negative/zero cases and a difference of one unit at the 18th decimal place remain exact. |
| 21–22 | Prior comparison and missing prior | Eligible as-known prior changes are separately labeled. The prior never substitutes for an absent expectation. |
| 23–24 | Revision magnitude and absent revision-specific expectation | Original surprise remains unchanged. Predecessor difference is separate. Revision surprise stays unavailable until a separate qualified revision target is provided. |
| 25 | Conflicted or withdrawn actual | Case C withholds actual-driven arithmetic. |
| 26 | Conflicting expectations | Divergent eligible values conflict and equal values from multiple eligible publishers remain ambiguous. No consensus is synthesized. |
| 27 | Unauthorized or expired evidence | In-memory grant denials and expiry withhold computed values. PostgreSQL denies missing derive scope and excludes expired evidence before purge. |
| 28–29 | Historical cutoffs before actual or expectation availability | Prior cut withholds unavailable actual. A late expectation is withheld before and after its receipt for the original surprise. |
| 30–32 | Duplicate delivery, late canonical identity and other horizons | Economic difference identity is stable for unchanged source editions and values. The analytical assessment ID can differ. |
| 33 | Missing or invalid scale | Explicit missing, invalid or unqualified state. No denominator estimate or division. |
| 34 | No NIFTY magnitude or direction | Only a numerical sign is emitted. Existing empirical impact remains unavailable. |
| 35 | Journal restart and historical eligibility | Original pre-release edition and distinct revised result are reconstructed by a new journal instance. |
| 36 | Retention and replay floor | Purge withholds prior qualification, and replay cannot resurrect the old expectation. |
| 37–38 | Native v2 publication fence and deployment scope | Existing outbox and synthetic-provider fences passed. NIFTY, India VIX and inactive BANKNIFTY scope were preserved. |

Behavioral cases are in [SurpriseEngineTest](../../src/test/java/com/zerored/gmie/SurpriseEngineTest.java) and [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java).

## Verification and cleanup

| Command or check | Executed result |
| --- | --- |
| `mvn -B -ntp -o -Dtest=SurpriseEngineTest test` | The first focused run exposed a later expectation edition being counted as unresolved competition despite definitive cutoff exclusion. Corrected the distinction. The focused suite then passed all 19. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Invoked `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` on the final code. **251 passed, 0 failures, 0 errors, 0 skips.** All 230 baseline tests ran, with 19 new offline tests and two new PostgreSQL cases. There were 37 PostgreSQL cases total. Maven completed in 1m11s. |
| Isolated PostgreSQL | Version 16.16, fixture `gmie-41d-1e2303d8fdad4d2b95b8dc6dfa61e256`, dynamic loopback port 53829, dedicated volume and network. Fsync and synchronous commit were on. The verifier and label listings confirmed zero remaining fixture containers, volumes or networks. |
| Static validation | `docker compose -f compose.yaml config --quiet` returned 0. Both Flyway migrations remained byte-for-byte unchanged. Staged scope, whitespace and secret-signature checks passed. |

## Scope and remaining gates

Only GMIE changed. Service 1, Service 2, other services and shared infrastructure were untouched. All eight real providers remain disabled. No account, token, credential, provider data request, scraper, persistent derived store, new topic, publication or model was introduced. NIFTY remains the sole active underlying, with existing India VIX context and BANKNIFTY inactive.

Real timestamped expectations, lawful historical vintages, archived consensus and dispersion, and future empirical effect evaluation require separate research and authorization. A privately fitted denominator or historical substitute cannot enter the production path under this scope. Phase 4.2C and downstream work remain gated on independent acceptance and owner authorization.

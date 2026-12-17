# Phase 4.2C.1 NIFTY 50 constituent authority verification

**Ready for independent review in the synthetic scope.** Entry review **GMIE-4.2C-R.1-IR-001** applies to commit `192e95be851e5d87f8597dff617dcdcd1649a825`. Local `main` began clean and matched the approved public GitHub `main`. Prior published verification reported 296 tests, including 43 PostgreSQL cases. The independent reviewer reported 99 focused offline passes including the original three 4.2C reviewer regressions.

The [authority and planning contract](../architecture/lld/constituent-authority.md) specifies immutable publisher references, declared fixture cohort coverage, event and decision membership, stable legal entity identity, exact alias and security handling, sector assignments, one-hop context, and independent target enforcement. Existing event and exposure interpretation remains compatible and unchanged. The proposed Constituent Intelligence Engine retains actual membership, weights and company analytics ownership. GMIE remains responsible for authorized external evidence qualification and relevance. This phase does not implement the future engine or require it to run.

## Executed scenario ledger

The short method names refer to [ConstituentPlannerTest](../../src/test/java/com/zerored/gmie/ConstituentPlannerTest.java) and the two new `constituentAuthority*` cases in [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java). The combined verification reran the full existing context, market, event, surprise and foundation regressions.

| # | Executed case | Outcome |
| --- | --- | --- |
| 1 | `activeUnknownAndExplicitNonMember...` | Qualified direct member enters both monitoring and independent assessment lists. |
| 2 | Same case | Unknown legal ID has no resolved entity or independent target. |
| 3 | Same case | Explicit non-member is distinct from unknown and is withheld. |
| 4 | `advertisedAdditionBecomesEffective...` | An addition is known before its start but is not eligible for early monitoring. |
| 5 | Same case | Membership starts exactly at the effective boundary. An earlier occurrence does not become an independent assessment. |
| 6 | `removalStopsTracking...` | Previously eligible entity stops monitoring exactly upon removal. |
| 7 | Same case | Earlier tracking reconstructs with the same decision cut. An interval spanning removal is withheld. |
| 8 | `lateMembershipPublication...` | Authority unavailable before receipt and consumer visibility cannot qualify. |
| 9 | `constituentAuthorityUsesCommittedVisibility...` | Backdated payload clocks cannot cross the PostgreSQL witness. |
| 10 | `conflictingOrGappedIntervals...` | Overlapping member and non-member assertions yield conflict. |
| 11 | Same case | Declared completeness with gaps is marked incomplete. An explicitly partial cohort cannot authorize an independent target. |
| 12 | `correctedMembership...` and PostgreSQL committed-visibility case | Later correction preserves the earlier decision and subsequently supplies the corrected historical view. |
| 13 | `correctedMembership...` | Verified withdrawal stops authority use. |
| 14 | `tickerAndLegalNameChanges...` | Old and new exchange ticker aliases resolve to the same stable legal identity. |
| 15 | Same case | An earlier name is matched at its event date under its qualified name class. |
| 16 | `aliasCollisionCanBeDisambiguated...` | Collision remains ambiguous unless independently known listing venue disambiguates. |
| 17 | Same case | Future alias remains unavailable at earlier cutoffs and does not suppress a different qualified historical match. |
| 18 | `companyAndGroupRemainDistinct...` | Parent and subsidiary remain distinct legal identities. A parent publication supplies relationship context only. |
| 19 | `distinguishSecurities...` | Separate security identities retain their own IDs under one company. Cross-company ISIN collision is withheld. |
| 20 | `effectiveSectorReassignment...` and `sectorCorrectionsAndWithdrawals...` | Reassignment uses effective intervals and the exact taxonomy. Later correction and withdrawal preserve earlier classification. |
| 21 | `sectorConflictDoesNotCreate...` | Conflicting primary classification is withheld. |
| 22 | Same case | Shared sector does not expand targets or supply any shared impact. Business exposure remains separate from primary classification. |
| 23 | `supplierCustomerAndCompetitor...` | Overseas supplier is context only for its expressly affected member. |
| 24 | Same case | Customer relationship authorizes only the explicit affected member. |
| 25 | Same case | Competitor context applies to one constituent and is withheld for the unrelated proposed target. |
| 26 | Same case | Mentioned non-member remains a mention, without a contextual or independent target. |
| 27 | Same case | A contextual actor proposed as a direct non-member stays withheld. |
| 28 | `expiredAmbiguousOrUnaffectedRelationships...` | Expired relationship window, ambiguous relationships and recursive expansion all fail closed. |
| 29 | `companyAndGroupRemainDistinct...` | Group identity does not merge into the legal company. A label collision yields ambiguity. |
| 30 | `unavailableMembershipOrUnsupportedIndex...` | A qualified relationship cannot substitute for unavailable membership evidence. |
| 31 | Same case | Inactive BANKNIFTY request produces no monitoring or assessment target. |
| 32 | Both new PostgreSQL cases | Journal reopening requalifies authorized references and reconstructs earlier results. |
| 33 | `constituentAuthorityUsesCommittedVisibility...` | Earlier PostgreSQL result remains unchanged after a later membership revision. |
| 34 | `constituentAuthorityRechecksAuthorization...` | Expired references cannot support a new plan. |
| 35 | Same case | Purge removes fixture records and replay rejects expired originals. |
| 36 | `deniedGrantStopsNewPlans...` and PostgreSQL retention case | Denied derivation withholds decisions and publication proofs. |
| 37 | `deniedGrantStopsNewPlans...` and PostgreSQL visibility case | Duplicate delivery preserves exact identity and creates no additional journal row. |
| 38 | Both new PostgreSQL cases and existing fixture publication tests | No constituent outbox ticket or output row is created. Existing native-v2 publication protection remains. |

The additional `aPublishedDigestCannotAuthorizeDifferentFixtureMembership` case verifies exact payload binding before any scope can be authorized.

## Verification and isolation

| Executed check | Result |
| --- | --- |
| `mvn -B -ntp -o '-Dtest=ConstituentPlannerTest,ContextAlignmentTest,SurpriseEngineTest,EventEngineTest,GlobalMarketOfflineTest' test` | First attempt stopped at test compilation because a test referred to the wrong overseas-peer enum. Corrected the reference. The final focused run passed 117 tests, including 18 new planner tests. |
| `MAVEN_ARGS=-Dtest=FixturePostgresTest#constituentAuthority*` with `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Both targeted PostgreSQL cases passed. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Executed `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. **316 tests passed**, including **45 PostgreSQL integration tests**. Zero failures, errors or skips. All 296 baseline cases ran, plus 18 offline cases and two PostgreSQL cases. Maven elapsed time was 1m33s. |
| PostgreSQL isolation | Targeted fixture `gmie-41d-71316ab75fd84e8babf826dc6035a960` used loopback port 51626. Full fixture `gmie-41d-fa5fb6c29ddd462cb54b517bb8633c0e` used loopback port 51745. Both used PostgreSQL 16.16, dedicated networks and volumes, fsync and synchronous commit. Cleanup inspection found zero containers, networks and volumes under both exact labels. |
| Compose, migrations and scope | `docker compose -f compose.yaml config --quiet` passed without deployment. Both Flyway migrations, dependencies, Compose and Spring configuration remained unchanged. |

## Production limits and phase gate

The catalogue is an immutable fixture definition inventory. Qualified plans are assembled on demand and rechecked. No new database schema, production membership store, persistent company graph, provider acquisition, sentiment implementation, downstream publication or forecast model was added. The results establish behavior for a declared invented cohort and retained original evidence. They do not establish actual NIFTY 50 completeness, live membership or news coverage, crash recovery, data rights or predictive effectiveness.

Only Service 4 changed. No upstream or other service, shared Docker infrastructure, topic, database or upstream contract was modified. The eight real provider families stay disabled. NIFTY remains the only forecast underlying, India VIX stays contextual, and BANKNIFTY is inactive. Phase 4.2C.2 requires independent acceptance and separate owner authorization.

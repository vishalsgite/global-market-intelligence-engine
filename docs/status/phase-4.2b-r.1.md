# Phase 4.2B-R.1 release-clock and native-series remediation

**Ready for independent re-review in the synthetic research scope.** Independent finding reference **GMIE-4.2B-IR-001**. The starting branch was clean `main` at `c022208070da95ced5457c33c06fa86dd60bad35`. The owner-approved public GitHub `main` matched that commit before the work. Phase 4.2B independent acceptance and separate owner authorization are required for Phase 4.2C.

## Reproduction and remediation

The three `reviewP10*` assertions ran against the reviewed production code before implementation changes. The first fixture trial placed the actual receipt before the later source witness, which the existing temporal gate correctly rejected. Moving only the unspecified receipt and qualification clocks after both witnesses isolated the independently reported cases. From that point the three cases and assertions stayed identical for the after run. Values below are invented.

| Case | Reviewed baseline | Same assertions after remediation |
| --- | --- | --- |
| A • Original release. Publication T+90, declared actual release T+100, expectation T+94 known T+96 | `A_MATCHED`, initial surprise `AVAILABLE` at −0.50 percentage points | `B_ACTUAL_ONLY`, expectation `AFTER_RELEASE`, actual remains 5.00%. |
| B • Correction. Edition publication T+140, revision clock T+150, expectation T+144 known T+146 | `A_MATCHED`, revision surprise `AVAILABLE` at +0.10 percentage points | `B_ACTUAL_ONLY`, revision expectation `AFTER_RELEASE`, revision magnitude remains +0.20 percentage points. |
| C • Native combined CPI alongside rural release and expectation definitions | `A_MATCHED`, initial surprise `AVAILABLE` at −0.50 percentage points | `C_ACTUAL_UNAVAILABLE` for the rural target, with `INCOMPATIBLE` and withholding of arithmetic. The retained native observation still supports a compatible combined target. |

P1-01 selected a preferred timestamp without adjudicating what was already available from the same edition. `ReleaseClock` now evaluates edition-specific publication alongside applicable actual-release or correction evidence, applies a conservative lower bound where evidence admits one, and withholds on unresolved timing or contradictions. The expectation must still pass publication, first-known, receipt, qualification and the applicable journal visibility gates. Missing or conflicting timing can leave a qualified actual available while the arithmetic is withheld. A separately authorized original view uses its own clocks and verified ancestry.

P1-02 trusted matching declarations without checking the complete meaning of the native series. `NativeReleaseSeries` now validates the qualified mapper schema, native series and subject, period, concept, population, geography, base, basis and unit where encoded. The bounded fixture profile and per-edition event and release definitions qualify only their explicit additional dimensions. Original, prior, revised and expectation comparisons use the same release definition boundary. A distinct revised edition still requires an exact target. [Detailed contract](../architecture/lld/surprise.md).

## Executed regression matrix

Offline evidence is in [SurpriseEngineTest](../../src/test/java/com/zerored/gmie/SurpriseEngineTest.java). Journal checks are in [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java). Other named safeguards ran in the full Maven suite.

| # | Verification | Outcome and evidence |
| --- | --- | --- |
| 1 | Original reproduction A | Three-case before run failed as reported. The identical offline after run passed. Also passed PostgreSQL original/revision restart test. |
| 2 | Revised reproduction B | Identical before/after offline evidence and persisted correction coverage. |
| 3 | Proper pre-publication expectation | Matched −0.75 pp before both witnesses in the earlier-declared test. |
| 4 | Earlier actual-release clock | T+90 controls over publication T+100. An intervening expectation is excluded. |
| 5 | Earlier source publication | Reproduction A rejects T+94 under T+90, with the actual retained. |
| 6 | Earlier revision-specific publication | Reproduction B rejects T+144 under T+140. |
| 7 | Original and revision clocks | Separate T+100 and T+140 bounds for an original and correction despite inherited original-release metadata. |
| 8 | Clock overlap or contradiction | Distinct overlapping intervals and reversed same-stream ordering yield `RELEASE_CLOCK_CONFLICT`; qualified actual remains available. |
| 9 | Missing public evidence | Missing publication with schedule context and a correction with only a revision clock both yield `UNPROVEN_TIME`. |
| 10 | Date-only expectation | Minute-level ordering withheld in the date-only fixture. |
| 11 | Comparable exact tie | Earlier offsets on the same authority timeline permit a tied forecast. |
| 12 | Exact tie without order | Withheld in single and dual witness cases. |
| 13 | Unrelated or contradictory streams | An unrelated tied witness gives no precedence, and reordered comparable clocks cause withholding. |
| 14 | Later committed visibility | Existing PostgreSQL backdated-payload test reports `LATE_SYSTEM_KNOWLEDGE` despite earlier declared availability. |
| 15 | Post-release amendment | The originally eligible edition stays matched in memory and in PostgreSQL. |
| 16 | Retrospective expectation | Existing retrospective fixture returns the corresponding exclusion. |
| 17 | Schedule or embargo | Schedule, occurrence and validity/effect context supply no release clock. An embargo without publication produces date-only mapper evidence. |
| 18 | Future correction at earlier cutoff | Earlier output matches its historical snapshot. Across an expanded manifest its audit ID changes and every other field remains equal. PostgreSQL yields the earlier edition after journal reconstruction. |
| 19 | Combined actual declared rural | Reproduction C fails before and passes after. PostgreSQL preserves the same behavior. |
| 20 | Valid combined CPI target | Matches −0.50 pp both offline and after journal reconstruction. |
| 21 | Rural, urban and combined | All three match only under their own native population definitions in the synthetic cases. |
| 22 | Wrong base year | Qualified 2024 observation withheld under the 2012 declaration. |
| 23 | Headline relabeled core | Identically relabeled actual and expectation metadata cannot authorize arithmetic. |
| 24 | Index points versus inflation | Correct index arithmetic reports index points; a percent-rate observation cannot be relabeled. |
| 25 | Geography, basis, frequency, adjustment and period | Regional, linked, quarterly, seasonal and wrong-reference-period declarations are withheld in the negative matrix. |
| 26 | Repo level versus movement | The native percent-level observation cannot become a repo change, even with a matching expectation declaration. |
| 27 | Percentage points and basis points | Existing exact conversion remains −15 bps in the synthetic rate change test. A rate level does not accept a basis-point difference. |
| 28 | Contradictory matching declarations | Combined/rural case, native mismatch matrix and repo level relabeling all withhold. |
| 29 | Valid revision comparisons | Timely revision target yields +0.10 pp, revision magnitude +0.20 pp, and initial surprise stays independently available. |
| 30 | Missing semantic evidence | An unqualified CPI schema and unsupported original confirmed CPI stage each fail closed. |
| 31 | Authorization | Existing operation and event/journal tests still enforce research, derivation and fingerprint grants. |
| 32 | Expiry and purge | Existing PostgreSQL surprise case reads an expired status before purge and missing after purge. |
| 33 | Replay floor | The same PostgreSQL case rejects replay of expired expectation evidence. |
| 34 | Native identities and fingerprints | Existing ID and fingerprint tests pass. The new persisted corrections and CPI cases compare the original observation objects and exact reconstructed assessments with their original assertions. |
| 35 | Difference identity | Existing duplicate delivery, identity adjudication and configurable horizon test preserves economic IDs for identical authorized inputs. |
| 36 | PostgreSQL reconstruction | Both new regressions reproduce complete qualified as-of assessment results using a separately activated journal on the fixture. |
| 37 | Native v2 publication fence | Existing native v2 journal research/outbox regression passed. |
| 38 | Providers and scope | Foundation configuration, provider fences and synthetic acquisition suites passed. Static inspection confirms NIFTY and India VIX context, inactive BANKNIFTY, and no new production source or publication. |

## Verification and isolation

| Executed command or check | Result |
| --- | --- |
| `mvn -B -ntp -o '-Dtest=SurpriseEngineTest#reviewP101OriginalPublicationPrecedesDeclaredReleaseAndBlocksLaterExpectation+reviewP101RevisedPublicationPrecedesDeclaredRevisionAndBlocksLaterExpectation+reviewP102IdenticalRuralDeclarationsCannotOverrideCombinedNativeSeries' test` | Reviewed production code yielded 3 failures from the 3 reproductions. The identical after-remediation command passed all 3. |
| `mvn -B -ntp -o '-Dtest=SurpriseEngineTest' test` | 31 passed, zero failures, errors or skips. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Executed `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. 265 tests passed in 1m17s, including 39 on actual PostgreSQL. Zero failures, errors and skips. The 251 baseline cases remained, with 12 new offline cases and 2 new PostgreSQL cases. |
| PostgreSQL fixture scope | PostgreSQL 16.16 fixture `gmie-41d-f2168db81d4540d98aa9cac470bdc9d0`, isolated volume and bridge, dynamic loopback port 49815, fsync and synchronous commit enabled. Label-filtered post-run inspection returned zero containers, networks and volumes. |
| Compose and migration integrity | `docker compose -f compose.yaml config --quiet` returned 0 without deploying Compose. Git verified no changes to Flyway V1/V2, Maven dependencies or Compose. |

## Remaining limitations and scope

The new cases reconstruct the application journal against the running disposable PostgreSQL server. They establish stable stored views across journal activation. The new cases do not simulate a server crash. Edition-specific publication and any internal revision timestamp still require source-scoped evidence. A legacy or otherwise unqualified timestamp remains unavailable for surprise. The synthetic CPI profile does not provide real seasonal-adjustment or vintage qualification. A newly introduced manifest can legitimately change an assessment audit ID independently of its economic difference IDs.

Service 1, Service 2, Service 3, all other applications and shared infrastructure were untouched. No provider acquisition, entitlement expansion, production publication, standardized surprise, market forecast, dependency change or migration was introduced. All eight real providers remain disabled and existing NSE and FRED/ALFRED restrictions remain in force. This phase supplies neither lawful actual expectation coverage nor empirical market direction or impact.

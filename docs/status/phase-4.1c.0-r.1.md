# Phase 4.1C.0-R.1 remediation and verification

**Ready for independent re-review.** Reference **GMIE-4.1C.0-IR-001**, starting revision `4c147b2a90a98e5564898df4b7684b2106bc6201`, branch `main`. Scope is Service 4 synthetic source identity, contextual research views and cross-session revisions. Phase 4.2A remains gated.

## P1-01 reproduction and correction

The reproduction added only a test before running unchanged baseline implementation. A source observation mapped as CURRENT was eligible before close, and a same-session correction resolved. A post-close correction requested as CURRENT returned `SESSION_MISMATCH`. The same post-close correction mapped structurally under OVERNIGHT, then returned `REVISION / MISSING_PREDECESSOR` with `sameSubject=false` when supplied the original CURRENT assertion. Supplying a separately materialized OVERNIGHT original made it eligible. The focused before run executed one test and reported that expected failure.

The role had been embedded in the logical subject and the session window was absent from the overnight representation. A string-only fix would produce unstable assertion fingerprints for the same edition. The new schema `fixture-global-market-v2` requires a distinct `*-v2` synthetic dataset. It uses framed instrument, calendar, source-event, category and candle-bound coordinates for stable native identity. Publisher edition and explicit parent remain part of the existing revision contract. The preserved session window is interpreted at the view boundary. A projected role has an independent permission and role policy. Visibility of an authoritative predecessor or successor derives from its native availability and journal witness. The same reproduction now passes with only the CURRENT original and gives the post-close correction the same subject.

Existing v1 source IDs, fingerprints and data remain readable under their own policy. No stored identity, row, Flyway migration or replay floor was rewritten. There is no legacy import or automatic linkage. V2 context views are computed on read. Existing outbox behavior is preserved for its previously supported evidence. Native v2 projections are outside that path. [Global compatibility contract](../architecture/lld/global-offline-normalization.md#phase-41c0-r1-native-observation-and-context-contracts).

## Required regression scenarios

| # | Scenario | Executed result |
| --- | --- | --- |
| 1 | Same-session correction | Pass. Native original and correction were both resolvable before close in memory, with the existing PostgreSQL candle round trip passing. |
| 2–3 | Post-close correction and no duplicated original | Pass. The unchanged failure reproduction succeeded with only the native CURRENT parent. PostgreSQL stored one original and one correction. |
| 4–5 | Cut immediately before and after correction availability | Pass. Original remained visible at the earlier cutoff. The later eligible view selected the correction in memory and after PostgreSQL restart. |
| 6–7 | Closed-session CURRENT and overnight source age | Pass. Current view withheld after closure. Overnight age stayed anchored to source observation despite a recent qualification or new context role. |
| 8–10 | Multiple views, delivery duplicates and same-edition conflicts | Pass. Role and delivery-time changes deduplicated the native edition. A changed value under that edition was a conflict. |
| 11 | Equal price, distinct source event | Pass. Distinct native source events remained separate. |
| 12 | Post-close completed candle correction | Pass. Interval endpoints and native ancestry survived journal restart. |
| 13–14 | Missing predecessor and out-of-order delivery | Pass. A correction without a visible parent was withheld. PostgreSQL later resolved it after delivering the parent and preserved the earlier withheld view. |
| 15 | Restart and durable lineage | Pass. Original, later correction and missing-parent cuts were reproduced on the new journal instance. |
| 16 | Unauthorized projection | Pass. Ordinary research permission without the specific overnight grant withheld the view in memory and PostgreSQL. |
| 17 | Incompatible instrument/calendar binding | Pass. Mismatched inputs were rejected and independently valid changed bindings scoped separately. |
| 18 | Expiry and replay floor | Pass. Expired evidence was inaccessible before purge. Cleanup deleted both editions of one logical subject and subsequent replay of either edition was withheld. |
| 19–20 | Real providers disabled and NIFTY-only | Pass. Existing activation, synthetic entitlement and deployment-scope tests passed. |

The [offline suite](../../src/test/java/com/zerored/gmie/GlobalMarketOfflineTest.java) and [journal integration suite](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java) contain the reproduction and all added cases.

## Execution evidence

- **Before:** `mvn -B -ntp -o -Dtest=GlobalMarketOfflineTest#crossSessionCorrectionResolvesTheNativeOriginalWithoutAnOvernightReplay test` at the reviewed implementation, with only the regression added. One test, one reproduced failure.
- **After:** `mvn -B -ntp -o -Dtest=GlobalMarketOfflineTest test`. All 14 cases at that stage passed, including the unchanged reproduction. The final run includes three additional offline cases.
- **Initial full run:** 202 tests ran, with one failure in a new test expectation. The test expected purge to return the number of logical subjects. PostgreSQL returned two deleted edition rows. Corrected the new assertion to match the established purge contract.
- **Final full run:** `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. Build success on the exact reviewed code in 58.821s. **202 passed, zero failures, errors or skips.** All 195 prior tests ran, plus four offline and three PostgreSQL cases. Total PostgreSQL integration tests **31**.
- PostgreSQL 16.16 disposable fixture `gmie-41d-750d88a7bdde4367831215109ea07ce1` used loopback port 53847, a dedicated bridge and volume, and active fsync and synchronous commit. Label-based checks after cleanup returned zero containers, networks or volumes. `docker compose -f compose.yaml config --quiet` exited 0. Both migration files, dependencies and Compose definitions were unchanged.

## Limits and scope

The versioned behavior is for invented evidence. A correction whose native predecessor exists only in a legacy v1 dataset remains outside the v2 lineage. Any v1 transfer requires a separate audited identity, authorization and retention design. Native v2 context views have no outbox or downstream delivery contract. No actual provider calls, credentials, accounts, provider activation, Kafka publication or downstream integration occurred. No other service or shared resource changed. NIFTY remains the sole active underlying, with existing India VIX context and BANKNIFTY inactive.

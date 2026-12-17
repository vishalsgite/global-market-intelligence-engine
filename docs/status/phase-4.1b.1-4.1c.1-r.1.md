# Phase 4.1B.1 + 4.1C.1-R.1 acquisition lifecycle and constituent scope

**Ready for independent re-review.** Independent reference **GMIE-4.1B.1-4.1C.1-IR-001** reviewed `ec81f372defb4f3e544cb0511d6ae0787d558dd3`. Clean local `main` and the approved public remote matched this revision before any edits.

## Baseline and closure

The two reviewer regressions were added and executed before production code changed. The same test assertions subsequently passed unchanged.

| Reviewer case | Unchanged reviewed implementation | Remediated implementation |
| --- | --- | --- |
| P1-01 `reviewShutdownRejectsValidRssReturnedAfterTransportSwallowsInterruption` | `COMPLETE`, one accepted RSS item, successful check and observation both advanced after shutdown. | `CANCELLED`, zero items, neither successful coverage timestamp advanced. |
| P1-02 `reviewOldNewsRequestCannotAcquireAfterConstituentRemoval` | A T+65 plan reused at T+101 made one request and returned `REJECTED` after the injected HTTP 404. A new plan at T+100 was already denied. | Zero transport calls and `UNAUTHORIZED` for the cached plan. |

Both assertions were executed with `mvn -B -ntp -o -Dtest=ProviderAcquisitionTest#reviewShutdownRejectsValidRssReturnedAfterTransportSwallowsInterruption,ConstituentPlannerTest#reviewOldNewsRequestCannotAcquireAfterConstituentRemoval test`. Before production edits there were two expected assertion failures and no errors or skips. After remediation both passed.

## Boundaries

The acquisition path previously treated a successful response as sufficient to advance coverage after an authorization recheck. Shutdown only signalled the worker, which could consume the interrupt. The runtime now uses a shared lifecycle lock for shutdown, individual poll cancellation and acceptance of decoded results with corresponding coverage updates. If cancellation wins, the request is cancelled and any previously established coverage remains available. Once result acceptance wins, later cancellation cannot invalidate the completed result. Active callbacks leave before duplicate polling registrations are permitted. Response waiting is outside the Java HTTP dispatch lock.

A news request previously carried its planning cutoff into every later authorization check. It now derives a distinct effective and knowledge cut from the acquisition clock for the exact issuer, ISIN and NSE listing. The runtime checks before credential resolution, again before dispatch, at receipt and before accepting decoded output. Each retry and scheduled invocation follows those gates. No historical ordering position is carried forward. The original planning snapshot serves historical interpretation under its original clock, entitlement and retention constraints. [Architecture](../architecture/lld/provider-acquisition.md#cancellation-and-current-constituent-authority)

## Verification

| Required scenarios | Executed evidence |
| --- | --- |
| Lifecycle 1–4 | Existing cooperative interruption case, unchanged P1-01, `cancellationDuringDecodingKeepsAnEarlierCompletedResultAndItsCoverage`, and simultaneous active provider shutdown. Includes both successful acceptance before shutdown and cancellation during decoding. |
| Lifecycle 5–12 | `shutdownDuringRetryDelayCannotDispatchASecondAttempt`, `shutdownDuringCredentialResolutionPreventsTransportAndDoesNotSpendAnAttempt`, `activePollCancellationWithoutInterruptionFencesTheResponseAndAllowsOtherAcquisition`, and `shutdownFencesTwoProvidersIncludingActiveScheduledWorkAndStopsItsWorker`. The latter joins the actual scheduler worker after shutdown. |
| Constituent 13–19 | `currentAdditionAndRemovalUseHalfOpenEffectiveBoundaries`, unchanged P1-02, `retryRechecksConstituentAuthorityAfterTheDelay`, and `scheduledPollRechecksAnEarlierPlanAfterRemoval`. Credential- and decoder-boundary tests verify changes before dispatch and acceptance. |
| Constituent 20–25 | `discontinuedListingCannotAuthorizeAcquisitionEvenWithContinuingMembership`, `expiredOrLaterKnownConflictingAuthorityCannotAuthorizeExistingRequest`, the original wrong-company/ISIN and contextual supplier tests, and `acquisitionRechecksCommittedMembershipRevisionWithoutChangingHistoricalInterpretation`. The PostgreSQL test reopens the journal, keeps the T+95 historical result despite a backdated correction with T+100 visibility, and denies both the cached and reconstructed plans at T+101. |

The focused suite ran 150 passing tests, including three real isolated PostgreSQL cases, with no failures, errors or skips. Focused fixture label `gmie.fixture=2a71cace3d7a47e0935255bdb0350710` on ports 62765 and 62768 cleaned to zero resources. The focused verifier filtered `ProviderAcquisitionTest,ProviderNewsScopeTest,ConstituentPlannerTest,FoundationConfigurationTest,EntitlementOperationMatrixTest,NewsEngineTest,FixturePostgresTest#acquisitionRechecksCommittedMembershipRevisionWithoutChangingHistoricalInterpretation+constituentAuthorityRechecksAuthorizationExpiryAndPurgeBeforeAnyNewPlan+offlineTransportToV2ContextPreservesDurableVisibilityAndIndependentRights`.

Full `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` through `scripts/verify-phase-4.1d.ps1 -Offline` passed **485 tests**, including all **470 baseline tests**, 14 additional offline tests and one additional PostgreSQL case. **66 PostgreSQL cases** ran in total, with zero failures, errors or skips.

Full PostgreSQL 16.16 fixtures used loopback ports 62914 and 62918, `fsync=on` and `synchronous_commit=on`. Exact-label cleanup for `gmie.fixture=06a187650a104a938c6ae7efd2d9919b` found zero remaining containers, networks or volumes. `docker compose -f compose.yaml config --quiet` validated without deploying. Both migrations are byte-for-byte unchanged. Flyway V1 blob `d84223f425fe74ba99556c29f7107b2b1413899d` and V2 blob `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca`.

## Readiness

Only GMIE Service 4 changed. NIFTY remains the sole forecast underlying, India VIX remains contextual and BANKNIFTY remains inactive. All eight real provider families, production Kafka publication and subsequent phases remain gated. No provider requests, credentials, external accounts, API archive access, or changes to upstream services or shared infrastructure occurred.

The explicit offline fixture bridge was verified. Production transport and ingestion integration, scheduled payload handoff to qualified evidence, account-level quota coordination across instances, and actual route rights and accounts still require separate approval and verification. [Provider and account checklist](../data-providers/adapter-readiness.md)

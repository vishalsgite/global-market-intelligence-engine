# Phase 4.1E operational ingestion integration

Entry accepted under **GMIE-4.1B.1-4.1C.1-R.1-IR-001** at `d32042b78caed185694910e50f0c7c5761fd4c1a`. This phase is confined to isolated synthetic transport and the existing GMIE PostgreSQL fixture. Real enablement, storage, publication and empirical research retain their independent gates.

## Integration gaps recorded at entry

| Boundary | Reuse at the accepted baseline | Integration gap |
| --- | --- | --- |
| Spring lifecycle and acquisition | Default-closed catalogue, entitlement evaluator, quota-controlled HTTP runtime, current constituent checks, and linearized cancellation | Scheduled callbacks emit diagnostics only. Typed accepted payloads need an authorized, bounded consumer in the same polling lane. |
| Global quote and historical candle | Versioned wire decoder, native v2 mapper, explicit quote bridge, calendar/session and provenance contracts | The quote bridge issues its own explicit request. Historical wire data needs independent interval completion, session and edition evidence before observation admission. |
| Official and economic releases | RBI, SEBI and PIB discovery, legacy MoSPI rows, structured RBI and MoSPI mappers | Discovery does not establish an adopted decision or an actual. Structured inputs need a jointly authorized journal path. |
| Company, sector and context | Effective-dated constituent planner, provider news scope, qualified publisher editions, news engine, financial interpreter and consumer exchange | Bounded cohort paging and a handoff that keeps routing tags separate from independently supplied publisher and relationship evidence. |
| Durability and recovery | FixtureJournal append, atomic checkpoint CAS, conservative committed-visibility witnesses, retention and replay fences | Wire dispositions need to control progress and expose failures at the checked payload and durable boundaries. No real storage profile is available. |
| Intelligence | Historical reconstruction already composes event, surprise, context and consumer reads. Exact cutoff, clocks, edition, coverage and hypothesis semantics are reusable | An operational assessment boundary must drive these engines from journal evidence and preserve the historical path. Publication and rights remain separate. |

## Implemented scope

The [operational ingestion contract](../architecture/lld/operational-ingestion.md) defines the fixture-only handoff, item dispositions, checkpoint conditions and internal assessment. The [provider checklist](../data-providers/adapter-readiness.md) records request, parsing, normalization, persistence and intelligence readiness by dataset. An unresolved write can be recovered by the existing witness mechanism or by authorized redelivery. A quote route that cannot redeliver an older payload does not gain an exact replay guarantee from the fixture checkpoint. There is no production raw spool or derived store.

## Scenario-to-test ledger

| Requested scenarios | Executable verification |
| --- | --- |
| 1–3. Scheduled quote, qualified context and deduplication | `FixturePostgresTest.scheduledOperationalIngestionCommitsQuoteThenReplaysItsNativeContextWithoutDuplicates` |
| 4–5. Missing source time, partial batches and separate historical lane | `FixturePostgresTest.operationalMissingClockAndPartialPayloadDoNotAdvancePollingProgress`; `FixturePostgresTest.operationalHistoricalCandleRequiresCompletionAndUsesAnExplicitNonPollingLane` |
| 6–11. Discovery fence, MPC and CPI, surprise and actual-only states, distinct company and sector results, contextual foreign supplier | `FixturePostgresTest.operationalMixedAssessmentUsesIndependentMacroCompanySectorAndDomesticAuthority` |
| 12–13. Obsolete request and membership changes during acquisition | `ProviderNewsScopeTest.scheduledPollRechecksAnEarlierPlanAfterRemoval`; `ProviderNewsScopeTest.validWirePayloadIsWithheldIfMembershipChangesBeforeResultAcceptance`; `FixturePostgresTest.acquisitionRechecksCommittedMembershipRevisionWithoutChangingHistoricalInterpretation` |
| 14. Full synthetic cohort request planning | `ConstituentPlannerTest.operationalCohortPagingCoversFiftyEffectiveMembersWithDeterministicBoundedBatches` checks three bounded requests for 50 authorized keys and exclusion of two non-members. The mixed fixture executes the transport and publisher path for a representative eligible key. |
| 15–17. Incomplete pagination, duplicates and later corrections or withdrawals | Mixed assessment, `NewsEngineTest.syndicationTranslationAndRedeliveryDoNotInflateEconomicEvidence` and `FixturePostgresTest.newsJournalCommittedVisibilityRevisionAndWithdrawalReopenAtExactCuts` |
| 18–20. Failure isolation, monitoring absence and cancellation | `ProviderAcquisitionTest.timeoutAndTransientRetryAreBoundedAndOpenCircuitWithoutBlockingOtherProviders`; `NewsEngineTest.successfulNoNewsFailureMissingCoverageAndQualifiedNeutralAreDifferent`; `FixturePostgresTest.cancelledScheduledPayloadCannotCreateDurableEvidenceAndNextIndependentRouteSurvives` |
| 21–24. Durable pending, rollback, reopen and historical cut integrity | `FixturePostgresTest.operationalIngestionRollsBackProgressAndRecoversEvidenceAfterDurableFailures`; mixed assessment; `FixturePostgresTest.historicalConstituentManifestReopensAndExcludesBackdatedCorrections` |
| 25–27. Expiry, purge, replay, retention grants and outbox | `FixturePostgresTest.postCloseNativeCandleRestartsWithOneLineageAndPreservesRetentionFloor`; `FixturePostgresTest.newsJournalRechecksExpiredTextRightsAndRetentionAndBlocksReplayAfterPurge`; `FixturePostgresTest.qualifiedMarketHandoffStillWithholdsNormalizedRetentionWhenRightsAreAbsent`; `FixturePostgresTest.nativeV2EventJournalResearchDoesNotOpenTheOutbox`; mixed assessment |

## Executed verification

| Run | Total | PostgreSQL | Failures / errors / skips |
| --- | ---: | ---: | ---: |
| Accepted baseline | 485 | 66 | 0 / 0 / 0 |
| Focused acquisition, news scope, cohort planning and operational storage | 43 | 7 | 0 / 0 / 0 |
| Full clean verification | 493 | 73 | 0 / 0 / 0 |

The existing isolated wrapper `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. The focused run used the same wrapper with a Surefire selector for `ProviderAcquisitionTest`, `ProviderNewsScopeTest`, the new `ConstituentPlannerTest` cohort case and the seven operational `FixturePostgresTest` methods above. Added one offline case and seven PostgreSQL cases. During setup the focused tests exposed missing exact authority, an expectation commit after the release boundary and a withdrawal query at the commit boundary. The fixtures now supply independent authority and strictly eligible clocks.

The verifier used PostgreSQL 16.16 with durable writes on two dynamic loopback ports. Exact tag `gmie.fixture=abc8ed1d64d94fa19a9f4c17f42d5ab3` had zero remaining containers, networks and volumes. `docker compose -f compose.yaml config --quiet` passed without deployment. Published migration blobs stayed `d84223f425fe74ba99556c29f7107b2b1413899d` (V1) and `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca` (V2). NIFTY-only scope, contextual India VIX, inactive BANKNIFTY and all eight disabled real providers remain in place. No real provider request or downstream publication ran.

**Ready for independent review of the fixture integration.** Live access, route-specific processing and retention rights, real publisher identity, deployable production ingestion, cross-instance quota coordination and historical population remain separate gates.

# Pre-live scenarios v1

[GMIE-04B.3 verification](../status/gmie-04b3.md#verification) reconciles numerical scenarios A–F, source/edition conflicts, consultation stages, dated exposure, independent rights, journal races, restart before witness and earlier decision replay. Preserve the unguarded economic read regression. Run `NewsRestartIT` only with the owned verifier. Its database differs from the ordinary fixture database.

[GMIE-04B.2 evidence and commands](../status/gmie-04b2.md#verification) cover the [B005 contract](../data-providers/04b2-news.md). Reconcile roster, sent keys, observed tags, empty groups, omissions, failed tails, deliveries, exact projections, associations, independent editions and eligible results separately. Exercise NewsUniverseTest, NewsQualificationTest, NewsDeliveryIdentityTest, NewsTraversalTest, ProviderNewsScopeTest and FixturePostgresTest. Run each of FixtureV1UpgradeIT and NewsRestartIT separately on fresh verifier resources.

[GMIE-04B.1 checks](../status/gmie-04b1.md#verification) cover B001–B004 and B014. Include GlobalMasterTest, GlobalPayloadTest, ProviderQualificationTest, GlobalMarketRouteTest, GlobalCalendarTest, GlobalPriceChangeTest and the isolated FixturePostgresTest global master flow. Retain the 04A news count controls and existing operational worker and recipient regressions.

[GMIE-04A scenario inputs](../data-providers/04a-reactions.csv) map M01–M76 and propose M77–M84. [Verification](../status/gmie-04a.md#verification-record) separates offline catalogue, response integrity and database checks from future empirical tests.

[Register](../requirements/gmie-01.md) and [actual evidence](../status/gmie-01.md). P01-P100 preserve the minimum case numbering. X adds interactions and N adds claim tests. The harness column names the nearest harness to inspect or extend. It does not assert the case ran. Unless explicitly exercised in the execution ledger, actual result for the full scenario is **pending**, including extension to unlicensed feeds, real receivers or infrastructure. Never count these rows as passing JUnit tests. The trace column names a passing, relevant baseline test verified from the 523-case report. It can cover only one predicate of a wider case (for instance, zero return alone in P86). Pending means no such baseline result is relied upon here. See F01-F35 for new coverage.

[GMIE-03D](../status/gmie-03d.md) extends P74/X02 and G2. Check exact deadline boundaries with `LatencyLedgerTest`. In `MbdcSupervisorPostgresTest` commit only the authorized prefix across a batch cap and restart. Run `MbdcPendingIT` for populated V18 adoption, unrelated pending work, expired keys and revocation. Compare small and dense plans with `MbdcWitnessGrowthIT`. Run `MbdcRateIT`, `MbdcParallelIT` and `MbdcMixedCapacityIT` separately in fresh projects. Never pool fresh, replay, correction or exclusion rates. Keep open incidents in the [03D ledger](../status/gmie-03d.md).

[GMIE-03C](../status/gmie-03c.md) extends P74/X02 and the G2 ownership checks. Exercise missing or wrong installation proof and worklist rollback in `MbdcOwnershipPostgresTest`. Separately run `MbdcRecoveryIT` for logical, physical and named-point recovery, `MbdcSuspendIT` for whole-process freezes and `MbdcWitnessGrowthIT` for V17 adoption and pending selection. Keep their results separate from the full verifier. Check metadata classification in `MbdcWireTest`. Run `MbdcInterruptionIT` alone to test both a transient shutdown and an actual same-name replacement.

[GMIE-03B](../status/gmie-03b.md) extends P51–P73, P77–P79 and X01/X04. Use 03B-01/02 for competing processes, expiry, crash and ambiguous durability. Use 03B-03/04 for dependency faults, untracked installation refusal and populated V16 upgrade. Use 03B-05/06/07/08 for cohort changes, per-record timing, F31 and read pressure. Treat a receiver cancellation, interrupted request, masked value, unconfirmed empty response and unverified candle as distinct outcomes. Do not add transfers or generated records to the enabled test count.

[GMIE-03A](../status/gmie-03a.md) extends G2 Q01–Q04 and P51–P73 with acquisition contention, independent historical reads, pool exhaustion, bounded open-loop injection, JFR, A17 and F31. The selector-only tests require new isolated projects. A skipped integration test, late drain or withheld field never supplies a passing coverage cell.

[GMIE-02C](../status/gmie-02c.md) extends P51–P66, P71–P73, P77–P79, P97, P100 and X01/X04 for the listed broker transactions only. Distinguish proven PostgreSQL fences and controlled interruptions from a full restore, a live installation or calibrated operational capacity.

For each case freeze inputs and clocks, entitlement and membership editions, expected obligations, omissions and unauthorized fields independently. Assert values, timing, masks, revisions, committed position and metrics before and after restart. Save seed, schema, app revision, environment, counts and failure trace privately. Report skips and timeouts in denominators. Unit, component, package, database, wire schema, negative, boundary, replay and randomized differential checks complement independent oracles. Repeat each failure at reserve, send, receive, mapping, commit, witness and response. Recover with another instance and compare every cell. For P54 use explicit partition handover because the reader manually assigns.

|ID|Parent|Stimulus|Required assertion|Harness|Passing baseline evidence, limited to named predicate|
|---|---|---|---|---|---|
|P01|R02|complete response|admit one scoped normalized edition|ProviderAcquisitionTest|`ProviderAcquisitionTest.quoteParserKeepsNativeClockAndUnverifiedPreviousCloseSeparate`|
|P02|R02|partial set|mark missing keys separately, no completeness claim|ProviderAcquisitionTest|`ProviderAcquisitionTest.cancellationDuringDecodingKeepsAnEarlierCompletedResultAndItsCoverage`|
|P03|R02|empty list|require matching scope and exhaustive pagination before silence|ProviderAcquisitionTest|`ProviderAcquisitionTest.missingSourceClockAndSuccessfulEmptyRemainDistinct`|
|P04|R02|mandatory clock absent|withhold|ProviderAcquisitionTest|`GlobalMarketOfflineTest.missingSourceAndMissingValueRemainExplicitAndTransportClockCannotReplaceSource`|
|P05|R02|optional depth absent|preserve absent, never zero|ProviderAcquisitionTest|Pending|
|P06|R02|bad unit|reject even on matching name|ProviderAcquisitionTest|`GlobalMarketOfflineTest.rejectsUnknownInstrumentUnqualifiedBasisWrongUnitAndUnsupportedCategory`|
|P07|R02|wrong currency|reject, no silent conversion|ProviderAcquisitionTest|Pending|
|P08|R02|another instrument|reject, no advance|ProviderAcquisitionTest|`GlobalMarketOfflineTest.rejectsUnknownInstrumentUnqualifiedBasisWrongUnitAndUnsupportedCategory`|
|P09|R02|wrong company|quarantine and count uncovered issuer|ProviderAcquisitionTest|`ConstituentPlannerTest.distinguishSecuritiesAndRejectCrossCompanyIsinCollisions`|
|P10|R06|duplicate logical event|one contribution|NewsEngineTest|`NewsEngineTest.syndicationTranslationAndRedeliveryDoNotInflateEconomicEvidence`|
|P11|R06|transport retry|same edition, retain delivery evidence|NewsEngineTest|`FixturePostgresTest.scheduledOperationalIngestionCommitsQuoteThenReplaysItsNativeContextWithoutDuplicates`|
|P12|R06|claimed second source sharing origin|no confidence increment|NewsEngineTest|`NewsEngineTest.unattributedIdenticalCopyAndStandaloneReprintCannotInventIndependentNovelty`|
|P13|R06|two independent reporters|one event, two corroborations|NewsEngineTest|`NewsEngineTest.exactEventProofAllowsIndependentCorroborationAndSubstantiveNewComponents`|
|P14|R06|syndication x100|one origin|NewsEngineTest|`NewsEngineTest.syndicationTranslationAndRedeliveryDoNotInflateEconomicEvidence`|
|P15|R06|contradiction|preserve both, conflict state|NewsEngineTest|`NewsEngineTest.contradictoryReportsAndScopedOfficialDenialsRemainTraceable`|
|P16|R06|correction|replace prospectively only|NewsEngineTest|`NewsEngineTest.correctionChangesOnlyLaterViewsAndWithdrawalDoesNotInventAReaction`|
|P17|R06|withdrawal|suppress value, retain permitted tombstone|NewsEngineTest|`FixturePostgresTest.newsJournalCommittedVisibilityRevisionAndWithdrawalReopenAtExactCuts`|
|P18|R04|updated release|preserve original and compute comparable revision only|SurpriseEngineTest|`SurpriseEngineTest.revisionMagnitudeDoesNotReplaceInitialSurpriseAndUsesItsOwnExpectation`|
|P19|R04|delayed release|skip scheduled instant|SurpriseEngineTest|`ContextAlignmentTest.delayedReportAndPastScheduledTimeCannotBecomeExecutionOrActual`|
|P20|R04|absent expectation|actual only|SurpriseEngineTest|`SurpriseEngineTest.scheduleAndMissingInputsDoNotBecomeActualOrExpectation`|
|P21|R04|late expectation|no surprise|SurpriseEngineTest|`SurpriseEngineTest.latePublicationLateReceiptAndRetrospectiveAcquisitionHaveDistinctReasons`|
|P22|R04|revised forecast|last independently known eligible edition strictly before release|SurpriseEngineTest|`SurpriseEngineTest.postReleaseExpectationAmendmentDoesNotReplaceTheEligibleEdition`|
|P23|R03|old quote|stale at configured age overflow|GlobalMarketOfflineTest|`GlobalMarketOfflineTest.freshResponseDoesNotReplaceOldObservationAndPoliciesRemainCallerConfigured`|
|P24|R03|future clock|reject even if price plausible|GlobalMarketOfflineTest|`GlobalMarketOfflineTest.checksContradictoryClocksAndRequiresUnambiguousCorrectionLineage`|
|P25|R03|absent clock|unavailable|GlobalMarketOfflineTest|`GlobalMarketOfflineTest.missingSourceAndMissingValueRemainExplicitAndTransportClockCannotReplaceSource`|
|P26|R03|bad timezone|reject|GlobalMarketOfflineTest|`GlobalMarketOfflineTest.usesExplicitForeignOffsetsAndRejectsDstGapsAndUnresolvedOverlaps`|
|P27|R03|DST fold and gap|require disambiguation and calendar|GlobalMarketOfflineTest|`GlobalMarketOfflineTest.usesExplicitForeignOffsetsAndRejectsDstGapsAndUnresolvedOverlaps`|
|P28|R03|weekend|previous session context only|GlobalMarketOfflineTest|`ContextAlignmentTest.weekendIndianHolidayAndSpecialSessionUseTheSuppliedCalendar`|
|P29|R03|holiday|no current label|GlobalMarketOfflineTest|`ContextAlignmentTest.foreignHolidayAndDomesticPreMarketAndAfterHoursDoNotBecomeRegularSessions`|
|P30|R03|special session|versioned opening proof|GlobalMarketOfflineTest|`ContextAlignmentTest.weekendIndianHolidayAndSpecialSessionUseTheSuppliedCalendar`|
|P31|R03|emergency closure|stop current classification and recheck calendar|GlobalMarketOfflineTest|Pending|
|P32|R03|pre-open|auction distinct from continuous|GlobalMarketOfflineTest|`ContextAlignmentTest.foreignHolidayAndDomesticPreMarketAndAfterHoursDoNotBecomeRegularSessions`|
|P33|R03|open|first qualified open and auction evidence|GlobalMarketOfflineTest|`NewsEngineTest.calendarSeparatesOvernightPublicationFromInSessionAvailabilityAtOpenAndClose`|
|P34|R03|post-close|withhold current, separate settlement|GlobalMarketOfflineTest|`ContextAlignmentTest.foreignHolidayAndDomesticPreMarketAndAfterHoursDoNotBecomeRegularSessions`|
|P35|R03|overnight|require both anchors|GlobalMarketOfflineTest|`ImpactStudyTest.overnightGapUsesVerifiedCloseAndOneTradingDayUsesTheNextExchangeDate`|
|P36|R03|expiry|isolate expiring series and stop before lapse|GlobalMarketOfflineTest|`ImpactStudyTest.nativeFutureAuthorityBindsTypeDefinitionExpiryAndThePriceBasis`|
|P37|R08|competing simultaneous releases|bundle or confounded|ImpactStudyTest|Pending|
|P38|R11|changed membership|join by effective and known dates|ConstituentPlannerTest|`ConstituentPlannerTest.correctedMembershipDoesNotRewriteAnEarlierCutAndWithdrawalStopsPlans`|
|P39|R11|symbol reused|stable security identity|ConstituentPlannerTest|`ConstituentPlannerTest.tickerAndLegalNameChangesPreserveTheSameIdentityAtHistoricalOccurrence`|
|P40|R11|merger|predecessor until effective successor|ConstituentPlannerTest|Pending|
|P41|R11|demerger|split only when evidenced|ConstituentPlannerTest|Pending|
|P42|R11|rebalance|separate announcement and implementation weights|ConstituentPlannerTest|`ConstituentPlannerTest.advertisedAdditionBecomesEffectiveHalfOpenAndDoesNotAuthorizeAnEarlierEvent`|
|P43|R11|sector absent|withhold aggregation, preserve qualified entity|ConstituentPlannerTest|`ConstituentPlannerTest.sectorConflictDoesNotCreateUniformExposureOrExpandAssessmentTargets`|
|P44|R11|unproven relationship|no propagation|ConstituentPlannerTest|`ConstituentPlannerTest.expiredAmbiguousOrUnaffectedRelationshipsCannotAuthorizeAnAssociation`|
|P45|R02|provider timeout|release resources, preserve reservation|ProviderAcquisitionTest|`ProviderAcquisitionTest.timeoutAndTransientRetryAreBoundedAndOpenCircuitWithoutBlockingOtherProviders`|
|P46|R02|provider outage|isolate source|ProviderAcquisitionTest|`ProviderAcquisitionTest.timeoutAndTransientRetryAreBoundedAndOpenCircuitWithoutBlockingOtherProviders`|
|P47|R02|429|observe retry budget and account cooldown|ProviderAcquisitionTest|`ProviderAcquisitionTest.retryAfterAndEveryAttemptCountTowardsBudgets`|
|P48|R02|expired credential|no new dispatch|ProviderAcquisitionTest|`OperationalQuotePostgresTest.independentRouteGatesAndSecureCredentialEditionsFailClosed`|
|P49|R02|revoked rights|suppress reads even at earlier cuts|ProviderAcquisitionTest|`OperationalQuotePostgresTest.recipientRotationDisclosureAndExpiryApplyToEachAudienceIndependently`|
|P50|R02|changed entitlement|re-evaluate every use|ProviderAcquisitionTest|`ProviderAcquisitionTest.disabledAndUnauthorizedPathsNeitherCallTransportNorResolveCredentials`|
|P51|R10|database down|readiness down, no volatile acknowledgement|OperationalQuotePostgresTest|Pending|
|P52|R10|database restart|reconstruct visibility, unchanged idempotency|OperationalQuotePostgresTest|`OperationalQuotePostgresTest.operationalDatabaseRestartRestoresRetainedEvidenceAndCheckpoint`|
|P53|R09|broker interruption|bounded unavailable, cursor pinned|MbdcProductionContractPostgresTest|Pending|
|P54|R09|reassignment|fence previous owner, reseek from database|MbdcProductionContractPostgresTest|Pending|
|P55|R09|redelivery|one economic record, two authorized positions|MbdcProductionContractPostgresTest|`OperationalQuotePostgresTest.authenticatedMbdcBrokerDeliveryCommitsEvidenceAndPositionTogether`|
|P56|R09|offset gap|explicit gap, no checkpoint jump|MbdcProductionContractPostgresTest|Pending|
|P57|R09|retention loss|stop, independently attest restart floor|MbdcProductionContractPostgresTest|Pending|
|P58|R07|process crash|reopen retained prefix|FixturePostgresTest|`FixturePostgresTest.operationalIngestionRollsBackProgressAndRecoversEvidenceAfterDurableFailures`|
|P59|R07|crash before commit|no partial data or checkpoint|FixturePostgresTest|`FixturePostgresTest.operationalIngestionRollsBackProgressAndRecoversEvidenceAfterDurableFailures`|
|P60|R07|crash after commit|recover witness without second contribution|FixturePostgresTest|`FixturePostgresTest.activatesThroughSpringAndRecoversACommittedRowWithoutBackdatingVisibility`|
|P61|R07|crash before acknowledgement|idempotent retry|FixturePostgresTest|`FixturePostgresTest.outputAndOutboxAreAtomicAndRetriesSurviveRestart`|
|P62|R10|lease takeover|reject prior epoch|OperationalQuotePostgresTest|`OperationalQuotePostgresTest.activeOwnerAndRollingAccountBudgetAreSharedAcrossRoutesAndFenced`|
|P63|R10|simultaneous writes|one winner, conflict visible|OperationalQuotePostgresTest|`FixturePostgresTest.concurrentDeliveryAndCheckpointWritersAreIdempotent`|
|P64|R10|multiple processes|no double reservation|OperationalQuotePostgresTest|`OperationalQuotePostgresTest.reviewedScheduledRoutesSharingAnAccountMustBothProgress`|
|P65|R10|starvation|account every missed obligation by route|OperationalQuotePostgresTest|`OperationalQuotePostgresTest.reviewedScheduledRoutesSharingAnAccountMustBothProgress`|
|P66|R10|queue saturation|bounded rejection with metrics|OperationalQuotePostgresTest|Pending|
|P67|R10|memory pressure|bounded heap and recovery, no credential in dumps|OperationalQuotePostgresTest|Pending|
|P68|R10|pool exhaustion|timeout, no hot-path coupling|OperationalQuotePostgresTest|Pending|
|P69|R09|slow reader|enforce deadline and withhold late evidence|ApprovedIntelligencePostgresTest|Pending|
|P70|R09|recipient down|independent domestic processing|ApprovedIntelligencePostgresTest|Pending|
|P71|R09|retry exhaustion|fallback with missing flag|ApprovedIntelligencePostgresTest|`ProviderAcquisitionTest.timeoutAndTransientRetryAreBoundedAndOpenCircuitWithoutBlockingOtherProviders`|
|P72|R07|retention expiry|mask physical lag and purge to replay floor|FixturePostgresTest|`FixturePostgresTest.cleanupRemovesExpiredSubjectAndItsProjections`|
|P73|R07|purge during read|coherent snapshot or denial|FixturePostgresTest|`FixturePostgresTest.reviewContextScopedCoveragePreservesCheckKnowledgeAndWithholdsAfterPurge`|
|P74|R07|backup restore|quarantine and independently verify scope|FixturePostgresTest|Pending|
|P75|R07|replay restored state|compare clocks, floors and manifests before reactivation|FixturePostgresTest|Pending|
|P76|R07|populated old schema|invariant row, ownership, witness and migration counts|FixtureV1UpgradeIT|`OperationalQuotePostgresTest.operationalV1UpgradeKeepsQualifiedEvidenceAndRetiresUnscopedProgress`|
|P77|R07|restart before correction|recover exact retained parent or explicit missing|MbdcProductionContractPostgresTest|`FixturePostgresTest.postCloseNativeCandleRestartsWithOneLineageAndPreservesRetentionFloor`|
|P78|R09|outdated assessment|reject expired or superseded receipt|ApprovedIntelligencePostgresTest|`FixturePostgresTest.consumerExchangeRechecksIndependentRightsAndCannotReplayExpiredEvidence`|
|P79|R09|earlier decision|later corrections invisible|ApprovedIntelligencePostgresTest|`FixturePostgresTest.consumerExchangeExcludesLaterCommitAndReproducesExactRevisionsAfterReopen`|
|P80|R06|conflicting authorities|no silent promotion|NewsEngineTest|`NewsEngineTest.contradictoryReportsAndScopedOfficialDenialsRemainTraceable`|
|P81|R06|complete monitoring, empty|NO_NEWS_CONFIRMED for scope only|NewsEngineTest|`NewsEngineTest.successfulNoNewsFailureMissingCoverageAndQualifiedNeutralAreDifferent`|
|P82|R06|incomplete monitoring, empty|NO_COVERAGE|NewsEngineTest|`NewsEngineTest.successfulNoNewsFailureMissingCoverageAndQualifiedNeutralAreDifferent`|
|P83|R06|neutral|distinct from unknown, no implied market sign|NewsEngineTest|`NewsEngineTest.successfulNoNewsFailureMissingCoverageAndQualifiedNeutralAreDifferent`|
|P84|R08|positive with decline|preserve inverse|ImpactStudyTest|`ImpactStudyTest.futureOutcomeChangesDoNotEnterFeaturesAndPositiveNewsAllowsNegativeZeroOrMissing`|
|P85|R08|negative with rise|preserve inverse|ImpactStudyTest|Pending|
|P86|R08|important but small|require independent equivalence evidence|ImpactStudyTest|`ImpactStudyTest.futureOutcomeChangesDoNotEnterFeaturesAndPositiveNewsAllowsNegativeZeroOrMissing`|
|P87|R08|lagged|no backdating to release|ImpactStudyTest|Pending|
|P88|R08|anticipated|separate pre-window|ImpactStudyTest|Pending|
|P89|R08|panic proxy|require independent stress evidence|ImpactStudyTest|Pending|
|P90|R08|correlated globals|test common factor, avoid multiple votes|ImpactStudyTest|Pending|
|P91|R08|international news on closure|next valid open|ImpactStudyTest|Pending|
|P92|R08|oil and rupee|joint interaction, separate units|ImpactStudyTest|Pending|
|P93|R08|mixed sector effects|retain dispersion|ImpactStudyTest|`NewsEngineTest.sectorNewsRequiresQualifiedTaxonomyAndDoesNotInferUniformCompanyExposure`|
|P94|R09|macro and issuer missing|distinct masks|IntelligenceWireTest|Pending|
|P95|R09|all providers down|process alive, coverage down|IntelligenceWireTest|Pending|
|P96|R09|domestic fallback|matched S3 manifest excludes GMIE, S1 and S2 unaffected|IntelligenceWireTest|Pending|
|P97|R09|rights expire in flight|no qualified use at recipient|IntelligenceWireTest|`FixturePostgresTest.consumerExchangeRechecksIndependentRightsAndCannotReplayExpiredEvidence`|
|P98|R11|truncated pagination|incomplete, never silence|ProviderNewsScopeTest|Pending|
|P99|R11|universe changes mid-scan|pinned edition, reschedule obligations|ProviderNewsScopeTest|`ProviderNewsScopeTest.validWirePayloadIsWithheldIfMembershipChangesBeforeResultAcceptance`|
|P100|R07|identical replay|same economic output, separate attempt IDs|HistoricalReconstructionTest|`HistoricalReconstructionTest.equivalentAndFutureInputPlansProduceTheSameEarlierManifest`|
|X01|R10|lease turnover during 429 and shutdown|no burst or expired writer, restart budget conserved|OperationalQuotePostgresTest|Pending|
|X02|R10|loss of visibility witness plus backup restore|no usable result before re-attestation|OperationalQuotePostgresTest|Pending|
|X03|R03|DST mismatch plus expired series during weekend|no cross-contract close carry|GlobalMarketOfflineTest|Pending|
|X04|R09|topic recreation plus partition gap and revoked exclusion|reject, no skip|MbdcProductionContractPostgresTest|Pending|
|X05|R07|missing first edition then two corrections with reopen and duplicate|exact parent links and earlier cut|MbdcProductionContractPostgresTest|Pending|
|X06|R10|concurrent reads, masking and corrections|zero semantic errors and all obligations counted|ApprovedIntelligencePostgresTest|Pending|
|X07|R03|non-expiring and expiring NIFTY on same date, missing or contradictory expiry end|distinct half-open windows, no equity override, do not use generic close in lieu of missing expiry|ContextAlignmentTest|Pending|
|N01|R06|positive, negative, explicitly neutral, mixed|classify by entity and aspect|NewsEngineTest|`NewsEngineTest.interpretsRawClausesWithExactSubjectAndEvidence`|
|N02|R06|negation, nested negation, modal, conditional, hypothetical|track scope or abstain|NewsEngineTest|Pending|
|N03|R06|reported history vs guidance vs attribution|separate periods and speakers|NewsEngineTest|`NewsEngineTest.separateSubjectsAndPastPerformanceVersusOutlookStayDistinct`|
|N04|R06|rumour, denial, clarification, correction, retraction|linked assertions with time gates|NewsEngineTest|`NewsEngineTest.contradictoryReportsAndScopedOfficialDenialsRemainTraceable`|
|N05|R06|multi-entity, same issuer opposite aspects, alias collisions|no polarity transfer|NewsEngineTest|`NewsEngineTest.directAndContextualClaimsShareOneStoryAndMentionedCounterpartyHasNoSentiment`|
|N06|R06|profit up but miss, loss narrows, weak results stronger guidance, revenue up margins down|preserve comparator and units|NewsEngineTest|Pending|
|N07|R06|numeric conflict, bps vs percent, currencies, sarcasm, clickbait|reject unsupported parsing|NewsEngineTest|Pending|
|N08|R06|Hindi, English and code switching, translations, unsupported languages|evaluate separately or abstain|NewsEngineTest|`NewsEngineTest.unsupportedLanguageAndUntrustedInstructionsCannotProduceNeutralOrDirectionalEvidence`|
|N09|R06|syndicated, repeated, escalated, contradictory stories|origin count and material delta|NewsEngineTest|`NewsEngineTest.syndicationTranslationAndRedeliveryDoNotInflateEconomicEvidence`|

## R08 market reaction taxonomy v1

Use hand-built paths with known anchors for deterministic sign, order, unsupported-input and mask tests. For empirical tests each row requires lawful contemporaneous event, market, coverage and control panels, matched by session and horizon as specified in [the protocol](../financial-research/gmie-01.md). Shuffle within exchangeable blocks for placebo checks. Record raw and abnormal results independently. All M rows await those panels. The signs describe input fixtures. None require a future realized direction. M05, M06, M08 and M50 share an offline interval primitive, without qualifying their empirical populations.

|ID|Joint scenario|Validation or abstention|
|---|---|---|
|M01|positive, rise|concordant signs only|
|M02|positive, fall|preserve inverse|
|M03|negative, fall|concordant signs only|
|M04|negative, rise|preserve inverse|
|M05|positive, small|test equivalence separately|
|M06|negative, small|test equivalence separately|
|M07|neutral, large|retain neutral and quantify movement|
|M08|relevant, flat|check power and spread|
|M09|low relevance, large|investigate competing drivers|
|M10|expected good, selloff|test anticipation, profit taking unobserved|
|M11|expected bad, rally|compare surprise, relief hypothesis only|
|M12|unexpected good in bear regime|condition on prior state|
|M13|unexpected bad in bull regime|condition on prior state|
|M14|positive headline, weak details|separate aspects|
|M15|negative headline, better guidance|separate horizons|
|M16|already priced|compare anticipation and residual surprise|
|M17|pre-release move|flag pre-trend, avoid leak attribution|
|M18|instant move|require timestamp resolution and ordered quotes|
|M19|lagged|measure first qualified crossing|
|M20|next session|preserve closed interval and new event bundle|
|M21|temporary|event peak vs matched late baseline|
|M22|reversal|opposite signed cumulative path after initial move|
|M23|persistent|compare simultaneous bands across horizons|
|M24|amplifying|test slope and terminal response|
|M25|decaying|fit supported decline with censoring|
|M26|offsetting|preserve multiple claims and aggregate uncertainty|
|M27|concurrent negative|one joint block|
|M28|concurrent positive|one joint block|
|M29|domestic vs global conflict|retain both channels|
|M30|global crash, India resilient|relative residual and stale checks|
|M31|India falls despite global rise|align clocks, preserve divergence|
|M32|sector only|test sector vs broad matched residual|
|M33|issuer only|check ex-issuer control|
|M34|same sector opposing firms|dispersion and signed exposure|
|M35|competitor benefits|require prior competitive relationship|
|M36|indirect supply chain|weight uncertainty and dated edges|
|M37|FX mediated|total and conditional effects separately|
|M38|commodity mediated|joint commodity and currency shock|
|M39|liquidity led|check spreads, depth and trade direction availability|
|M40|expiry|match time to expiry and settlement rule|
|M41|short covering|price and OI compatible, identity unknown|
|M42|long unwinding|competing positioning hypotheses|
|M43|positioning|require independent lagged report|
|M44|rumour|retain source uncertainty|
|M45|denial reversal|second anchor and earlier vintage|
|M46|revision response|revised minus previously known edition|
|M47|repetition fades|test marginal response by origin number|
|M48|repeat adds credibility|require independent corroboration|
|M49|large move, no event found|leave unattributed|
|M50|scheduled release, flat|verify actual release and equivalence power|
|M51|spot flat, IV changes|expiry and delta matched surface|
|M52|index flat, rotation|contribution dispersion from Sentinel|
|M53|price up, liquidity down|independent spread axis|
|M54|option premium from volatility|QFAE decomposition with residual|
|M55|pre-event volatility rises|compare same time-of-day matched RV or IV|
|M56|volatility crush|compare post-event IV with pre-event term structure|
|M57|volume surge without direction|matched intensity, no actor inference|
|M58|opening gap reverses|separate open and subsequent change|
|M59|opening gap continues|two legs and auction checks|
|M60|common cause|placebo and predetermined factors|
|M61|late correction|dual clocks, no prior replay rewrite|
|M62|coincidental story|time-order and negative control|
|M63|risk only|quantify tails separately from location|
|M64|same surprise, two regimes|preregister interactions|
|M65|healthy feeds empty|scoped confirmed silence, unattributed|
|M66|incomplete feeds|coverage missing, unattributed|
|M67|event in halt or closure|restart auction plus outage flag|
|M68|thin trading|reject stale marks, sensitivity to midpoint|
|M69|overseas shock on Indian holiday|multi-day bundle to next open|
|M70|next-session IV dominates|use scale-normalized response with uncertainty|
|M71|stale last trade but moving book|compare executable midpoint and trade|
|M72|mechanical ex-action gap|unadjusted and action-correct controls|
|M73|index reconstitution during sentiment spike|old and new weight decompositions|
|M74|global roll and Indian holiday|isolate matched contracts|
|M75|embargo correction and translation|earliest authorized claim and independent origin|
|M76|price band or halt censors peak|interval censored, no imputed reversal|

## G2 and G5 service qualification

Q01 establish one-key baseline. Pin approved session, clock uncertainty, freshness F, cadence c, release delay d, max skew u and S3 budget B per source and horizon h. Predeclare deadline min(B, remaining session, remaining right, remaining useful age), positive and strictly shorter than h. A candidate fails continuous coverage if refresh + d + c + u + acquisition through consumer commitment exceeds F or its declared deadline. For releases measure from actual publication to first eligible decision. No obligation to refresh a monthly observation each minute. A restrictive unknown delay fails qualification. Require zero silent omissions or invalid disclosures. Require owner-approved minimum timely coverage, latency quantiles, headroom, RTO and RPO fixed before the acceptance run. No loss of acknowledged evidence within the authorized recovery window.

Q02 scale single account from one to all approved simultaneous routes, one and two owners, 50 effective subjects and all represented sectors, two audiences, normal and maximally permitted pages, concurrent releases, 100 syndications, amendments, withdrawals and historical reads. Derive attempts and payload sizes from grants. Compare one-at-a-time against only documented batches. Measure warm-up separately, repeat at least three steady runs, burst at scheduled releases, ramp to first rejected obligation, sustain through lease, quota, session and retention boundaries. Split wall, CPU, heap, allocation, GC pause, queue, pool, retries, query count, I/O, disk growth and skipped turns by stage. Capture publisher, generation, acquisition, parse, normalization, entity and interpretation, commit, witness, assessment, transport and consumer commit spans on a shared trace with clock bounds. Never infer provider delay from a local timer.

Q03 stop broker, database, credentials, network, writer and recipient separately and together. Inject slow reads, clock shifts, overload, heap and connection exhaustion. Repeat with prior schema populated, conflict and expiry during recovery. Time catch-up to first sustained correct window. Validate redaction, permissions, alert routing, no live sink, cancellation, bounded backlog, re-election, exact replay and rollback. Fail if recovery requires accepting an unknown prefix.

Q04 count all planned cells by decision and audience including timeouts. Partition into eligible, withheld, stale, missing, invalid and late by explicit mutually exclusive precedence (invalid first, then missing, stale, withheld, late, timely). Preserve detailed overlapping reason flags. Check identity, unit, value, revision and cutoff against a separate oracle for every eligible cell. Record p50/p90/p95/p99 and sample sizes, p99.9 only with enough tail observations, plus confidence intervals by run or session block. Do not estimate reliability from correlated repeated requests. Acceptance remains open.

## Crosswalk and repeatability

The baseline column deliberately stays tied to the original revision. A pending baseline link can have later evidence below. Execute `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-gmie-01-register.ps1` from the repository root to check core row identifiers, harness file names, finding parents, scenario parents and required cells. Pass `-Reports target/surefire-reports` after the isolated enabled verification to require passing named method links in the supplied report set. A normal disabled build has intentional skips and cannot satisfy that check. Preserve each run separately. The script does not authenticate reports, vet the meaning of a match, require the entire suite or grant acceptance. Compare the complete test census and input tree separately.

|Cases and finding|GMIE-01 executed evidence|Remaining boundary|
|---|---|---|
|P06/08/11/24/25, F01/29/32|MbdcWireTest and MbdcProductionContractPostgresTest, pinned S1 serialization, exact clock, provider, packet, price and identity checks, one retained capture after two delivery envelopes|Actual S1 broker, permission, legacy replay epoch and topic turnover|
|P36, X07, F35|ContextAlignmentTest.derivativesCutoffMustBelongToAnOpenDerivativeSession and expiryAndNonExpiryHaveSeparateEndBoundsAndProofs plus MbdcWireTest.segmentAloneCannotAuthorizeAnIndexFuture|Live expiry authority, exact contract and producer clock workflow|
|P49/55/56/57/72/77, X04-05, F03-06/20/31|MbdcProductionContractPostgresTest.missingThenRecoveredParentAcrossReadersAndSubscriptionExpiry reopens readers, binds independent scope, checks exclusion, conflicting scope, revoked scope, predecessor, redelivery, gap, actual lost low watermark and janitor deletion|No automatic repair, broker outage, topic recreation, group churn, or analytical permission proved|
|P52/59/60/78/79/97/100, X06, F14/18/30|OperationalQuotePostgresTest and ApprovedIntelligencePostgresTest verify fixed cuts before and after a visibility witness, progress after restart, coverage, opaque lineage, masking, original, revision and withdrawal. Forced-file check rejects a retroactive decision|Fully enabled recipient, crashes across both processes, origin correction discovery and denial lifecycle|
|P74-76, X02, F27/33|Standalone restore and restart probe, operationalV1UpgradeKeepsQualifiedEvidenceAndRetiresUnscopedProgress and separately provisioned FixtureV1UpgradeIT|DR and witnessed replay after physical loss remain blocked|
|P81/82, F34|newsReviewExpiredAndPurgedReceiptsCannotProveAnEmptyMonitoringInterval verifies the exact receipt before and after purge. It cannot prove silence after losing monitoring evidence|Exhaustive licensed coverage, longer soak and concurrent readers|
|P18-22/84-88, M05/06/50, F23/26|SurpriseEngineTest signed-pair check and MedianReactionTest exact inversion. Statistical ordering and equivalence logic only|Every empirical reaction scenario still needs historical data. No synthetic classification proves market response|

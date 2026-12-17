# Phase 4.3C upstream and consumer readiness

Entry: GMIE-4.1E-IR-001, `f18d5599ead9522a88fbdc63e71003252fbdaf4e`. Local and remote main matched and the working tree was clean.

The read-only inventory pins MBDC at `136c1f8137abed3a53a4a896a983cac57a8e9db9` and QFAE at `35d097dd9b412c791f2fcdb88acaa2399008f316`. Local heads matched the public Git branches during discovery. [Upstream inventory](../contracts/phase-4.3c-upstream.md).

The MBDC v1 decoder feeds the accepted synthetic context authority and retains canonical instrument, exact session, candle bucket, later correction lineage and independently supplied GMIE durability. QFAE's NIFTY-first shadow remains private. The optional released-analytics fixture port relies on the existing measure, binding and point-in-time checks. The standalone GMIE release uses bounded deterministic JSON with distinct recipient permission and observed receipt. It needs neither Service 3 nor the Constituent Intelligence Engine to start or assess evidence. [Consumer schemas, field and lifecycle contracts](../contracts/phase-4.3c-consumers.md).

## Executable scenario ledger

| Requested scenarios | Verification |
| --- | --- |
| 1–3. Qualified spot, contextual India VIX, unrelated/relabelled instruments | `ContextAlignmentTest.mbdcWireCalendarTickAndCandleEditionsEnterExactDomesticCuts`, `ContextAlignmentTest.domesticAuthorityBindsDatasetVenueNativeDefinitionAndExactRole` |
| 4–8. S2 fixture, missing/private/late input, correction history and independent external context | `ContextAlignmentTest.optionalS2ComputedLaterOrPrivateCannotInvalidateExternalEvidence`, MBDC decoder test above, `FixturePostgresTest.contextJournalReopensCrossSessionLineageAndRejectsRetrospectiveCorrectionVisibility` |
| 9–12. Economic surprise remains arithmetic, distinct macro/global/company/sector content, mock recipient decode | `FixturePostgresTest.operationalMixedAssessmentUsesIndependentMacroCompanySectorAndDomesticAuthority`, `IntelligenceWireTest.publishedExamplesRoundTripAndPreserveDecimalsAndWithdrawal` |
| 13–14. Membership removal and bounded foreign relationship | `ConstituentConsumerTest` membership, alias and relationship cases, plus mixed PostgreSQL scenario |
| 15–17. Wrong recipient/schema, restricted fields, no raw text, both JSON envelopes | `ConstituentConsumerTest` entitlement tests, `IntelligenceWireTest` codec cases, mixed PostgreSQL scenario |
| 18–22. Duplicate suppression, withdrawal, unchanged earlier cut, expiry and outage/recovery | Both wire mocks in the mixed PostgreSQL scenario and `IntelligenceWireTest.acknowledgedConsumerClockIsIndependentAndCannotBackdateOrReferenceAnotherAssessment` |
| 23–24. Standalone startup, disabled providers, no production or native v2 publication | `GmieApplicationTest`, `ProviderAcquisitionTest`, `FixturePostgresTest.nativeV2EventJournalResearchDoesNotOpenTheOutbox` and zero output rows in the mixed scenario |
| 25. Scheduling, cancellation, durable checkpoint and partial/subset batches | `FixturePostgresTest.integrationScheduledOverlapStopsBeforeWireWhenDirectIngestionOwnsTheProduct`, `completeResponseForOneQuoteBatchCannotAdvanceTheCohortCheckpoint`, `operationalIngestionRollsBackProgressAndRecoversEvidenceAfterDurableFailures`, `cancelledScheduledPayloadCannotCreateDurableEvidenceAndNextIndependentRouteSurvives` and the existing acquisition cases |

## Verification setup

The first focused acquisition, context, consumer, application and PostgreSQL run passed 105 cases, including six PostgreSQL cases. The final targeted schema, cutoff, and batch matrix passed 34 cases, including three PostgreSQL cases. All those runs reported zero failures, errors or skips. The initial decoder test surfaced an over-length candle key, which was replaced with a stable UUID derived from the exact configured candle bucket. The published examples were regenerated through the actual codec after the decode check rejected a hand-assembled checksum.

Full verification uses `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` through `scripts/verify-phase-4.1d.ps1 -Offline`. It uses two owned PostgreSQL 16.16 fixtures on separate dynamic loopback ports, with durable writes and a unique resource label. No Kafka fixture was needed for in-process delivery. Compose validated without deployment. The published V1 and V2 Git blobs matched `d84223f425fe74ba99556c29f7107b2b1413899d` and `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca`. Both upstream working trees stayed clean at their pinned revisions.

## Full regression and exact cleanup

| Verification | Total | PostgreSQL | Failures / errors / skips |
| --- | ---: | ---: | --- |
| Accepted Phase 4.1E | 493 | 73 | 0 / 0 / 0 |
| Published Phase 4.3C candidate | 500 | 75 | 0 / 0 / 0 |

All 493 baseline cases ran, with five new offline and two new PostgreSQL cases. A second complete clean run included the final separate denial/expiry and missing-summary assertions. It passed all 500 cases. The primary/peer fixtures used dynamic loopback ports 58364 and 58368 with fsync and synchronous commit on. Exact label `gmie.fixture=0eb2f479859947acadd0e83756f8d28f` had zero containers, networks and volumes after cleanup. Only Service 4 changed. This candidate is ready for independent review of the offline integration and output contracts.

## Phase 4.4A prerequisites

Confirm route-scoped MBDC rights and authenticated delivery semantics with original coordinates. Qualify an explicit QFAE release if one becomes available. Establish operational recipient authentication and authorized transport, durable delivery and replay governance, resource ceilings and cross-instance acquisition coordination. Exact provider redelivery and complete instrument coverage require independent evidence. All provider families stay disabled. Real historical population, live rollout and empirical evaluation remain separate authorizations.

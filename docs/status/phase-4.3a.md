# Phase 4.3A verification — Point-in-time historical reconstruction

Accepted prerequisite **GMIE-4.2C.4-R.1-IR-001** at `c6bb50973c7a29beeffea182ca1d941c49d9c266`. Both local and remote `main` matched before changes. The authorized work implemented and qualified synthetic reconstruction before adding the Phase 4.2D study. Independent review remains pending. **Real historical population qualification is blocked.**

## Implementation and dependencies

1. Compose the accepted synthetic event, context, surprise and constituent evidence gates. Keep decision, effective time, comparison and actual consumer knowledge distinct.
2. Project immutable, bounded feature manifests containing typed claims, source and revision coordinates, relevant clocks and visibility, permission and calendar references, family coverage and explicit unavailable weights.
3. Re-evaluate pinned manifests using current permissions and retained evidence. Historical pins never fall back to a dataset head. Verify the replay boundary offline and after PostgreSQL journal reopening.
4. Expose a bounded population object to the outcome study only after reconstruction. The outcome lane has separate qualified readers, a reserved dataset scope and a fixture outbox fence.

Proven-later observations and an unevidenced future relationship cannot change the earlier qualified feature identity. Context slice identity uses the qualified view and effective recipe metadata rather than the full list of requested editions. Unproved relationships remain unavailable for historical features. The consumer-witness route retains the exact producer assessment and requires its qualified witness at the separate prediction cut. The manifest carries no private documents, article bodies or unauthorized fingerprints. [Architecture](../architecture/lld/historical-market-impact.md)

## Executed scenarios

| # | Scenario | Evidence |
| --- | --- | --- |
| 1 | Same inputs reproduce identity and output | `HistoricalReconstructionTest.equivalentAndFutureInputPlansProduceTheSameEarlierManifest`. |
| 2 | Future publications and corrections cannot alter earlier features | Same test includes a later edition and another future fact. `ImpactStudyTest.matchedControlsUseOnlyTrainingAndPairTheSameTargetsWhileHoldingOutNormalization` changes a later context vintage. |
| 3 | Backdating cannot override a later commit | `FixturePostgresTest.historicalConstituentManifestReopensAndExcludesBackdatedCorrections` retains the original at T+30 after a T+21-declared correction commits at T+40. |
| 4 | Consumer and GMIE availability | `ConstituentConsumerTest.consumerAvailabilityRequiresAnIndependentExactLaterWitness` also reconstructs with a consumer witness at T+70, withheld at the exact cut and admitted at T+75. |
| 5 | Membership knowledge and applicability | `HistoricalReconstructionTest.membershipAdditionAndHistoricalNameEvidenceDoNotQualifyBeforeTheirCuts`, `qualifiedSectorAndRelationshipCorrectionsAffectOnlyLaterCuts`, and unchanged constituent late-membership, conflict and rename tests. |
| 6 | Unknown weights or exposure | `equivalentAndFutureInputPlansProduceTheSameEarlierManifest` checks unavailable weights and absent exposure proof. |
| 7 | Context-only non-constituents | `companyReconstructionDoesNotPromoteContextOrImpendingRemovalAndPreservesWithdrawals` retains contextual supplier relationships without promoting the supplier target. |
| 8 | Contradictory producer/recipient assertions | `ConstituentConsumerTest.reviewProducerArticleMustMatchConsumerAssertion` checks both exchange and reconstructed output. Monitoring and surprise mismatch controls also ran. |
| 9 | Missing news versus neutral | `HistoricalReconstructionTest.missingCoverageCannotBecomeNeutralOrQuietAndConsumerKnowledgeIsIndependent` distinguishes a qualified administrative neutral event from absence. |
| 10 | Genuine zero-news monitoring | Same test distinguishes a fully monitored zero-result interval from missing or partially overlapping coverage. |
| 11 | Historical corrections and withdrawals | Offline constituent historical test and PostgreSQL committed chronology test retain the earlier qualified view and expose later lifecycle separately. |
| 12 | Expiry and replay | `FixturePostgresTest.historicalPinAndStudyRecheckExpiryAndReplayFloor` withholds an expired pin, blocks an already reconstructed population from study use, and rejects old evidence after purge. |
| 24 | Restart equivalence | PostgreSQL chronology test reconstructs original, corrected and withdrawn views after reopening. |
| 25 | Existing fences | Full PostgreSQL and authorization suites cover correction availability, retention, constituent/news/internal-witness/native-v2 fences, and the new study-only outcome outbox fence. |

The existing `SurpriseEngineTest.contextManifestCarriesOriginalSurpriseBoundaryAndWithholdsIncompatibleNativeSeries` also exercises the historical projection. It preserves a synthetic −0.50 surprise, both native revision references and the earlier expectation cut, and withholds the result at an earlier decision.

## Verification and isolation

- Final focused offline selection passed **230 tests** over reconstruction, impact, event, surprise, consumer, news, calendar, constituent and entitlement suites. Earlier iterations caught a future requested context edition entering the identity and a future relationship changing an unavailable diagnostic. Both were corrected and covered. Existing tests and published assertions were preserved.
- `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. The final run passed **428 tests**, including **405 baseline cases**, **21 new offline cases**, **2 new PostgreSQL cases**, and **60 total PostgreSQL tests**. Zero failures, errors or skips.
- PostgreSQL 16.16 ran in two independently guarded GMIE containers on dynamic loopback ports 56163 and 56165. The exact group label `gmie.fixture=9e025c5f3a7c4326a170b40c4651ea9a` returned zero containers, networks and volumes after cleanup. An earlier full run passed 426 and also cleaned up all resources under `gmie.fixture=67702e64cab64885b7ff867ae60b15c0`.
- Compose configuration validated without deployment. Flyway V1 `d84223f425fe74ba99556c29f7107b2b1413899d` and V2 `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca` are unchanged. GMIE remains NIFTY-only with contextual India VIX, inactive BANKNIFTY and all eight real provider families disabled.

The historical feature and evidence adapters, offline tests, synthetic journal controls and documentation changed only in GMIE. [4.2D study verification](phase-4.2d.md) covers scenarios 13–23. [Real-data blocker matrix](../financial-research/historical-data-readiness.md) records archive, license, authority and access gaps. Neither population qualification for empirical study nor production activation is authorized.

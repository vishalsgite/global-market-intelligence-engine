# Phase 4.3A–4.2D-R.1 — Research leakage and outcome authority closure

Independent reference **GMIE-4.3A-4.2D-IR-001**. Local and public remote `main` matched `acdc39816e6fe28cd231a8ff9ba7bab058701b74` before edits. This is a Service 4 synthetic remediation submitted for independent re-review.

## Reviewer cases

| Case and unchanged regression | Executed on the reviewed code | Executed after remediation |
| --- | --- | --- |
| P1-01 `reviewDescriptiveReactionBeforeDecisionCannotEnterPredictivePairs` | The verified T+20-to-T+80 reaction was +2% at the T+100 feature decision. One predictive pair and one eligible training row were reported. | The same +2% reaction remains available with `DESCRIPTIVE_ONLY`. Zero predictive pairs and zero eligible training rows. |
| P1-02 `reviewOutcomeLearnedAfterValidationBoundaryCannotEnterTrainingPairs` | The T+125 endpoint known at T+450 entered one pair and one training count even though validation started at T+400. Scales were empty. | The later observation still measures +2%. The training freeze withholds the label, resulting in zero pairs, zero eligible training rows and empty scales. |
| P1-03 `reviewCallerCannotReinterpretGenuineSpotAsFuture` | The spot track and the caller's conflicting futures declaration each produced a +2% return. | The authorized spot track still produces +2%. The incompatible futures declaration produces no return or predictive pair. |

The baseline command `mvn -B -ntp -o -Dtest=ImpactStudyTest#review* test` executed all three and failed all three. The identical assertions pass in the focused and full suites. [Research contract](../architecture/lld/historical-market-impact.md)

## Boundaries

- OCCURRENCE and PUBLICATION retain descriptive measurement. INFORMATION establishes a predictive candidate only when its outcome window starts at the exact feature decision and is a forward window. The existing split, cluster, purge and embargo checks remain in force.
- The displayed observation uses the requested later observation cutoff. An eligible predictive row contains a distinct, exact-edition frozen label. Training and validation reread evidence at explicit freezes, with defaults at validation and holdout entry respectively. Holdout can use a separately supplied evaluation cut. The existing shorthand uses the supplied authorized outcome cut. All qualification and visibility checks delegate to the existing evidence reader and use its causal ordering rules.
- The same frozen-label eligibility gates pairs, counts, transforms and comparison inputs. A later correction may update the displayed outcome. The eligible frozen label and identity remain stable while their exact earlier evidence is available under current authorization. Missing predecessors, expired evidence and unavailable freezes withhold labels.
- A publisher separate from the outcome dataset attests the versioned synthetic series. The marker is independently qualified by the feature decision and covers the effective window. It binds NIFTY, dataset/schema, exact native key, spot or futures definition, expiry, measure, unit, applicable price bases, calendar version, calendar dataset and venue. A caller cannot substitute another series or measure. Authority publications share the fixture internal outbox fence.

## Executed regression evidence

| Required cases | Executed checks |
| --- | --- |
| 1–3. Descriptive exclusion, forward outcomes, overnight gaps | P1-01, configured-horizon tests, and `overnightGapUsesVerifiedCloseAndOneTradingDayUsesTheNextExchangeDate`. |
| 4–5. Strict clock boundary and causal equality | `eachKnowledgeClockIndependentlyGatesTheTrainingFreeze` parameterizes source publication, receipt, first-known and qualification. `exactFreezeEqualityUsesTheExistingCausalPositionRules` tests missing, earlier, equal and later causal offsets including an earlier wall timestamp with a later offset. |
| 6. Committed visibility | `FixturePostgresTest.outcomeFreezeAndNativeAuthorityUseTheirOwnCommittedCutoffs` qualifies a T+399 commit and withholds T+400 and T+450 commits at the T+400 freeze. The independently stored authority committed at T+85 withholds a T+65 feature decision. Actual row and proof visibility are asserted after reopening. |
| 7. Stable frozen identity | `aLaterCorrectionChangesTheObservationButPreservesTheTrainingLabelIdentity` and the PostgreSQL restart test preserve the exact original label after a later correction. The later descriptive view updates independently. |
| 8–9. Distinct split cuts and unified admission | `validationAndLockedHoldoutUseDifferentCutoffs` and the P1-01/P1-02 regressions. |
| 10–13. Instrument, expiry, measure, unit, missing or conflicting authority | P1-03, `nativeFutureAuthorityBindsTypeDefinitionExpiryAndThePriceBasis`, `callerMeasureCannotOverrideAuthorizedNumericSummary`, `qualifiedSyntheticS2LikeOutcomesKeepNativeUnits`, and `missingConflictingAndWrongSessionAuthoritiesWithholdReturns`. |
| 14–15. Feature isolation, chronology and coverage | Existing future-outcome, deterministic purge/embargo, overlap and repeat, matched-control, quiet and missing-coverage regressions. |
| 16. Existing rights, retention, replay and outbox fences | Full suite, including historical replay after expiry, native v2, constituent/news/internal-witness protection, the reserved outcome lane, and the new authority-publication outbox check. |

The final focused run used `MAVEN_ARGS=-Dtest=ImpactStudyTest,HistoricalReconstructionTest,EventEngineTest,ConstituentConsumerTest,EntitlementOperationMatrixTest,ContextAlignmentTest,FixturePostgresTest#outcomeFreezeAndNativeAuthorityUseTheirOwnCommittedCutoffs` with the isolated verifier. **143 passed**, including four actual PostgreSQL cases. It used `gmie.fixture=9b2e16c06781458298ccc09f2a61b1a6`, ports 50375/50377, with zero resources after cleanup. Earlier implementation runs exposed inconsistent input witness ordering in two new positive controls and a decimal scale mismatch in a new assertion. The corrected controls preserve exact chronological ordering and numeric equality. All existing assertions were retained.

Full `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. **445 passed**, including all **428 baseline tests**, 13 new offline cases and four new PostgreSQL cases. There were **64 PostgreSQL tests** in total, with zero failures, errors or skips.

## Isolation and changes

The staged review identified that an unordered set could vary the authority proof's textual ordering across JVM processes. The final implementation uses enumeration order for price bases so that the proof contributes deterministically to the label and study identities.

The full PostgreSQL 16.16 fixture group used label `gmie.fixture=60006b171ea14e55867fec7b8340c0f3` and dynamic loopback ports 54673 and 54675. Both reported `fsync=on` and `synchronous_commit=on`. Exact-label verification found zero remaining containers, volumes or networks. Compose configuration validated without deployment. Flyway V1 `d84223f425fe74ba99556c29f7107b2b1413899d` and V2 `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca` are byte-for-byte unchanged.

Changed files include `ImpactStudy.java`, `HorizonOutcomes.java`, `OutcomeAuthority.java`, `SourceCatalog.java`, the impact and PostgreSQL regressions, and the architecture, methodology, verification, roadmap, changelog and this ledger. Only GMIE changed. NIFTY remains the sole active forecast underlying, India VIX remains contextual, BANKNIFTY remains inactive and all eight real providers remain disabled.

Real historical population qualification remains blocked. Synthetic labels and returns establish fixture behavior only. Empirical Phase 4.3B and production activation remain separately gated.

# Phase 4.2D verification — Synthetic horizon-specific impact scaffold

The authorized implementation used the Phase 4.3A historical population boundary. Its focused verification passed before the study consumed the population. The combined work started at `c6bb50973c7a29beeffea182ca1d941c49d9c266` under **GMIE-4.2C.4-R.1-IR-001**. The synthetic scaffold is ready for independent review. Empirical inference is unavailable.

## Exact synthetic results

- An eligible positive announcement is paired with negative, zero and unavailable outcomes in three runs of the same historical manifest. A price path of 100 → 102 → 99 yields movement −1, a simple return of −0.01, a reversal of the intermediate rise and sample maximum +2. Missing the exact endpoint withholds the return.
- The descriptive overnight fixture uses a verified close of 100 and the next qualified open of 101. It reports a 0.01 gap. The predictive cut inside the market closure remains closed. The one-trading-day fixture lands on the same elapsed time of the next qualified trading session.
- A matched independent training control returns 0.02. The synthetic event window returns 0.01 and the descriptive residual is −0.01. A control first known after the training boundary cannot support the baseline. The control floor of one is an invented test parameter.
- Native-unit changes in volatility, basis and liquidity have separate output roles. Feature discovery, outcome measurement and inference remain distinct. Candidate distributed lags, local projections, regression and regime interactions remain documented research options. [Methodology](../financial-research/methodology.md)

## Executed scenarios

| # | Scenario | Evidence |
| --- | --- | --- |
| 13 | Market closure, overnight and trading-day boundaries | `ImpactStudyTest.overnightGapUsesVerifiedCloseAndOneTradingDayUsesTheNextExchangeDate` and unchanged context holiday/special-session tests. |
| 14 | Exact horizons and units | `allConfiguredForecastHorizonsUseExactElapsedEndpoints` exercised 1, 3, 5, 10, 15 and 25 minutes. `exactEndpointUnitsExpiryAndClosedSessionsAreEnforced` rejects incompatible units and expired contracts. |
| 15 | Feature/outcome isolation | `futureOutcomeChangesDoNotEnterFeaturesAndPositiveNewsAllowsNegativeZeroOrMissing` keeps the same manifest across three outcome variants. |
| 16 | Incomplete windows | Same test returns partial with no movement when the intended endpoint is missing. |
| 17 | Dependence and independent event counts | `overlappingAndRepeatedEventsStayInOneBlockAndDoNotLeakAcrossSplits` collapses reprints, repeated cuts and simultaneous windows into one independent session block. |
| 18 | Split leakage | Same clustered test withholds all rows in a block crossing training and validation. |
| 19 | Purge and embargo | `purgeAndEmbargoUseDeterministicExactBoundaries` verifies mutually distinct withholding and equivalent reruns. |
| 20 | Training-only normalization and fitting | `matchedControlsUseOnlyTrainingAndPairTheSameTargetsWhileHoldingOutNormalization` varies the holdout feature vintage and withholds a backfilled training control. |
| 21 | Comparable paired lanes | Same test verifies matching cuts and outcome targets, separate coverage masks and group ablation on fixed pairing coordinates. |
| 22 | Sentiment is independent of outcomes | Positive fixture news remains unchanged with negative, zero or missing outcomes. |
| 23 | Synthetic outcomes cannot support a trading inference | Result carries `Empirical.UNAVAILABLE` for both observed zero and movement. |

Final full verification passed **428 tests** including **60 actual PostgreSQL cases**, with zero failures, errors or skips. The focused selection passed **230**. [Exact commands, isolation and complementary scenarios](phase-4.3a.md).

## Remaining gates

This evaluator measures descriptive simple returns or changes in authorized synthetic measures. Excursions are sampled extrema. Missing observations remain missing. Confidence intervals, calibrated probabilities, equivalence tests, genuine causal effects and predictive usefulness require separate qualified evidence. Phase 4.3B requires lawful archives, original information clocks, independent constituent and sector coverage, exact outcome targets, suitable controls, agreed embargo and equivalence margins, and separate authorization. [Historical population blockers](../financial-research/historical-data-readiness.md) · [Architecture and configuration boundaries](../architecture/lld/historical-market-impact.md).

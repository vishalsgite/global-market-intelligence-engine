# Global market context research prerequisites

Phase 4.1C.0 defines source and time requirements. The [Upstox dossier](../data-providers/upstox.md#phase-41c0-global-instrument-qualification) contains the authority and qualification gaps. Venue sources anchor potential benchmarks only. S1 remains the domestic NIFTY, contract, session and India VIX authority; S2 remains the quantitative analytics authority. Use eligible as-of S1/S2 observations through approved interfaces.

## Horizons and evidence budget

| Existing horizon or study context | Suitability prerequisite |
| --- | --- |
| 1 minute | Require precise source, receipt and eligibility bounds, and measured observation age plus session overlap and missingness against an independently justified budget. A 20-second advertised refresh alone is insufficient. A 120/900-second bucket, absent clock or unknown timing cannot automatically serve as a direct live one-minute input. |
| Short intraday (3 and 5 minutes) | Test time overlap and age by key with several lags and stale-repeat controls. Estimate missing observations and bar completion delay; use quote age rather than HTTP response age. |
| Longer intraday (10, 15 and 25 minutes) | Still distinguish live contribution from an older context role. Measure persistence and overlap, corrections, liquidity regime, and incremental information after domestic repricing. A wider horizon does not make a stale price current. |
| Opening-gap context | An explicitly verified eligible prior close or a separately qualified after-hours input can form context. Align source session date, IST cutoff, S1 auction/open, holidays and rolling contracts. Separate previous session and fresh pre-open evidence. US daytime cash normally follows the NIFTY regular session; use real dated calendar evidence and separate DST or futures cases. [NYSE calendar](https://www.nyse.com/trade/hours-calendars) |
| Up to one trading day | Separate next-open gap, post-open reversion, delayed and same-session effect. Freeze vintages and clocks and use trading-session windows rather than a 24-hour chart join. This is the established research ceiling. |

## Hypotheses and missing controls

| Candidate | Opening versus overlapping hypothesis, with controls and confounders |
| --- | --- |
| GIFT NIFTY | A qualified overnight NIFTY-linked contract may provide opening context. During domestic trading, common underlying information and feedback can dominate. Match contract, expiry, basis, currency and overlapping S1 timestamps; test whether pre-cut NIFTY has already moved. Exact Upstox contract and roll evidence unavailable. |
| S&P 500 | Prior US cash session can provide global equity backdrop; an overlapping tradable proxy is a different instrument and question. Compare with global dollar/rates and domestic news; qualify cash versus futures before a contemporaneous claim. |
| US Tech 100 | Test incremental information after broad US equity and domestic tech/sector controls. Many common constituents or common shocks can make the signal redundant. Keep US cash, Nasdaq-100 futures and broker indicators separated. |
| Nikkei 225 | Test a prior Tokyo move and eligible morning overlap separately; account for the midday break and already moved NIFTY. Yen, regional flows, Japanese policy and shared US overnight news are confounders. Source basis and native timestamp unavailable. |
| Hang Seng | Test Hong Kong overnight/open and simultaneous regional risk independently. Account for lunch/auction, holidays, weather or early close, and China-specific events. Distinguish cash benchmark, futures and other Hang Seng variants. |
| USD/INR | Compare pre-open and eligible overlap while controlling for broad dollar, regional currencies, domestic rates/flows and intervention/fixing. Spot, fixing, NDF and futures respond at different clocks. The qualified Upstox basis and complete intervention timestamps remain missing. |
| Brent | Distinguish crude repricing before open from movement during domestic overlap. Producer policy, supply events, global demand and INR translation can offset. Match grade, term structure and contract rolls; no verified Upstox roll or complete lawful supply-event series. |
| WTI | Test incremental relevance only after Brent and global demand controls; US inventory, storage and contract mechanics can dominate. Test next-open versus simultaneous movement without treating WTI as a substitute for Brent. Venue and exact provider key remain unresolved. |

Use a domestic-only baseline, observed pre-cut state, matched non-event windows, and holdout/regime tests for volatility, liquidity, expiry, holidays, and opening effects. Report directional, volatility, liquidity and tail-risk effects separately, with noisy/indistinguishable and negligible effects represented explicitly. Options outcomes require S2-owned IV, sensitivities, moneyness/expiry and executable bid–ask context. An underlying move does not determine an option-premium response. Verified source clocks, lawful point-in-time supply, domestic feature availability, liquidity controls, confounding-event coverage and as-of expectations are still required. See [existing research evidence](evidence.md) and [methodology](methodology.md).

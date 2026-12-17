# Phase 4.2C.2 and 4.2C.3 R.1 news evidence integrity

Independent review **GMIE-4.2C.2-4.2C.3-IR-001** applies to `d37678a915bc61a8f4ddfb617ea976f8823b2c3b`. The reviewed production code reproduced all three findings before implementation changes. The reviewer assertions are retained in `NewsEngineTest`.

## Findings and corrections

| Case | Reviewed production behavior | Corrected behavior |
| --- | --- | --- |
| P1-01 | A syndicated copy kept the withdrawn original event qualified and positive. Positive evidence remained in the aggregate. | The qualified origin withdrawal invalidates its dependent copies. A historical comparison exposes the withdrawal without positive aggregate evidence. Independent corroboration keeps its own evidence and sentiment. |
| P1-02 | One canonical original and a differently worded, non-canonical attributed reprint produced two qualified positive events and two aggregate entries. | Exact qualified attribution groups the two deliveries under the one canonical event. Both edition references remain available. Later proof affects only cuts at which it qualifies. Conflicting canonical claims remain unresolved. |
| P1-03 | The monitor returned `NO_QUALIFYING_NEWS` after skipping the superseded original with a T+28 receipt in `[T+10,T+50)`, despite the T+56 check. | The exact original receipt contradicts the zero-delivery assertion. Unavailable historical proof yields partial coverage. The T+52 corrected receipt is outside the monitored interval. |

The first two findings shared a grouping problem. The engine previously grouped currently interpretable deliveries before resolving origin lifecycle and let native and canonical grouping keys compete. Resolution now runs once per cutoff. Withdrawn origins suppress dependent syndication, translation and reprints. A qualified correction governs interpretation. If an origin has been superseded and the current edition is unavailable or uninterpretably corrected, older copies cannot supply replacement sentiment. A qualified origin key applies to its attributed coverage, and canonical disagreements stay visible without creating a qualified sentiment signal. Distinct canonically supported events and unrelated independent coverage retain their identities.

The monitoring path previously reused current-edition eligibility and skipped superseded results. The receipt-only read keeps that eligibility path intact. It uses the existing exact edition fingerprint, as-of revision validation, temporal qualification, authorized research scope, retention and PostgreSQL visibility checks. A retained superseded or withdrawn edition may establish receipt. The read returns edition ID, receipt bounds and journal visibility only. Unknown, conflicting, unauthorized, expired and unwitnessed reads supply no basis for absence. A verified later journal commit remains excluded at the check even with backdated receipt metadata. An overlapping purge floor withholds an empty result.

## Verification

- `mvn -B -ntp -o '-Dtest=NewsEngineTest#reviewP10*' test` reproduced 3 failures and no errors or skips against the unchanged production baseline. The identical test selection passed all 3 assertions after remediation.
- The focused offline selection (`NewsEngineTest,ConstituentPlannerTest,EventEngineTest,SurpriseEngineTest,ContextAlignmentTest,GlobalMarketOfflineTest`) passed 168 cases. It included copy lifecycle, attribution comparisons, receipts at the half-open boundaries, and ambiguity from missing receipts. An additional identical-text canonical-group control was subsequently included in the full run.
- With `MAVEN_ARGS=-Dtest=FixturePostgresTest#newsReview*+newsJournal*`, the isolated verifier passed all 6 news integration cases. The three new PostgreSQL cases reopen the journal across canonical copy reconciliation, a correction with uninterpretable text, origin withdrawal, superseded receipts and backdated receipt metadata with a later commit. They also exercise receipt expiry, purge and the replay floor when the monitoring marker remains retained.
- `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. All **377 tests passed**, including all **362 baseline tests** and **54 PostgreSQL cases**. The 15 new cases comprise 12 offline and 3 PostgreSQL cases. There were zero failures, errors or skips.
- PostgreSQL 16.16 ran in separate targeted and full fixtures. The exact labels `gmie.fixture=042f2f1d2f084894bb1e53a7749cb1a1` and `gmie.fixture=ffbca3b748394ac7be7ea1e5a1980f54` each had zero containers, networks and volumes after cleanup. `docker compose -f compose.yaml config --quiet`, staged whitespace checks and both Flyway blob comparisons passed.

### Changed files

- `src/main/java/com/zerored/gmie/news/NewsEngine.java` and `NewsModel.java` implement cutoff-specific origin grouping, dependent-copy withholding and coverage reconciliation.
- `src/main/java/com/zerored/gmie/evidence/DeliveryReceipt.java`, `event/EventEvidence.java` and `storage/FixtureJournal.java` provide the synthetic receipt-only proof and retained-history gate.
- `NewsEngineTest.java` and `FixturePostgresTest.java` add unchanged reproductions and offline and PostgreSQL controls.
- `docs/architecture/lld/news-intelligence.md` and this ledger document the contract and execution evidence.

## Compatibility and limitations

Scope is Service 4 only. NIFTY is the sole forecasting underlying. India VIX remains contextual, BANKNIFTY remains inactive and all eight real providers remain disabled. The existing fixture outbox fence, entitlement classes, retention and replay policies remain in force. Flyway V1 and V2, dependencies and shared infrastructure are outside the change set.

Origin resolution uses the bounded evidence supplied to the assessment and the reader's retained exact editions. It does not discover missing publishers, reconstruct purged receipts, or qualify real source coverage. A standalone attributed copy with no supplied origin evidence cannot establish canonical origin identity or new-event novelty. Independent acceptance and separate owner authorization still gate Phase 4.2C.4.

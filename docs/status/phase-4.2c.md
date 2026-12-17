# Phase 4.2C point-in-time context and cross-session alignment verification

**Ready for independent review within the synthetic scope.** Independent entry **GMIE-4.2B-R.1-IR-001** accepted baseline `93629e8bc3e3296a0758044f003aff0a00124eef`. The starting local `main` was clean and matched public GitHub `main`. The prior acceptance reported 31 published offline cases and three independent reproductions passing. The previously published complete suite recorded 265 tests, including 39 PostgreSQL integration cases.

The [implemented contract and upstream authority matrix](../architecture/lld/context-alignment.md) separate existing published upstream contracts, proposed GMIE interfaces, invented synthetic evidence and prohibited inputs. Current code adds no deployed settings or upstream subscription. Review and separate owner authorization remain required for Phase 4.3A or any later phase.

## Executed scenario ledger

The short labels in this ledger identify executable methods in [ContextAlignmentTest](../../src/test/java/com/zerored/gmie/ContextAlignmentTest.java). The [surprise context bridge](../../src/test/java/com/zerored/gmie/SurpriseEngineTest.java) and [PostgreSQL context cases](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java) are also part of the same full build.

| # | Executed evidence | Result |
| --- | --- | --- |
| 1 | `closedAndOpenMarkets...` | Foreign price qualifies while NIFTY is closed and the next known target remains before open. |
| 2 | `closedAndOpenMarkets...` | NIFTY is open with external source closed and independently qualified carry. |
| 3 | `previousOfficialClose...` | Attested previous close retains its original age and before-target session relationship. |
| 4 | `previousOfficialClose...` | A new Asian quote has a distinct age and edition. Prior US evidence remains identical. |
| 5 | `weekendIndianHoliday...` | Weekend development attaches to the next explicitly evidenced domestic session. |
| 6 | `weekendIndianHoliday...` | Indian holiday does not withhold the foreign market fact. |
| 7 | `foreignHolidayAndDomestic...` | Explicit foreign closure and active domestic cash segment coexist. |
| 8 | `closedAndOpenMarkets...` | The qualified source segment ends at its supplied early close, independent of domestic close. |
| 9 | `weekendIndianHoliday...` | Explicit domestic SPECIAL segment becomes active at its opening. |
| 10 | `overnightSourceCanCrossMidnight...` | Synthetic quote qualifies in its versioned source window crossing midnight. |
| 11 | `overnightSourceCanCrossMidnight...` | Ambiguous DST fold fails without offset. Explicit source offset gives the correct elapsed interval. |
| 12 | `missingConflictingOrLaterCalendar...` | No calendar, late calendar and conflicting authorized definitions withhold alignment. |
| 13 | `closedAndOpenMarkets...`, `foreignHolidayAndDomestic...` | Open is inclusive and close is exclusive. Pre-market and after-hours remain distinct. |
| 14 | `closedAndOpenMarkets...` | Current role becomes unavailable at source close while an independently qualified overnight role can survive. |
| 15 | `roleAuthorizationAndDuplicateDelivery...` | Removal of the OVERNIGHT grant withholds that role. |
| 16 | `previousOfficialClose...` and `GlobalMarketOfflineTest` | Explicit attestation, closing clock and official-close category pass, while missing attestation is rejected. |
| 17 | `previousOfficialClose...` | Ordinary quote cannot be promoted to last verified close. |
| 18 | `closedAndOpenMarkets...` and PostgreSQL lineage case | Current and overnight roles retain the same native edition and authorized ancestry before a later correction. |
| 19 | `roleAuthorizationAndDuplicateDelivery...` | Repeated delivery leaves manifest and economic evidence unchanged. |
| 20 | `correctionAndWithdrawal...` and PostgreSQL lineage case | Corrected head appears only after the eligible cut. |
| 21 | `correctionAndWithdrawal...` and PostgreSQL expiry case | Withdrawal supplies no current observation, while earlier eligible cuts survive before retention expiry. |
| 22 | `coverageChecksDistinguish...` | Recently received old source evidence retains 69 seconds of observation age and 29 seconds of availability age. |
| 23 | `coverageChecksDistinguish...` | Calendar closure and provider disconnection have independent states. |
| 24 | `coverageChecksDistinguish...` | Successful no-update interval carries separate check and original observation times. Missing coverage is separate. |
| 25 | `coverageChecksDistinguish...`, `dateOnlyObservation...` | Delayed evidence, stale eligibility and insufficient precision are distinct. |
| 26 | `dateOnlyObservation...`, `correctionAndWithdrawal...` | Missing, imprecise and withdrawn cells expose no numeric fact. |
| 27 | `coverageChecksDistinguish...`, `exactManifestIdentity...` | Older qualified reference and overnight ages remain intact. |
| 28 | `coverageChecksDistinguish...` | The identical older observation fails current freshness and qualifies under an authorized different role. |
| 29 | `correctionAndWithdrawal...` | Before-availability and withdrawn cuts stay empty, with no forward fill or interpolation. |
| 30 | `delayedReportAndPastScheduledTime...` | A past scheduled timestamp continues to describe only a schedule. |
| 31 | `delayedReportAndPastScheduledTime...` | Aggregate delayed report is bound by period, scope and stage. Current-market reinterpretation is withheld. |
| 32 | `contextManifestCarriesOriginalSurpriseBoundary...` | The manifest retains the existing exact T+90 original release boundary and independently qualified raw difference. |
| 33 | `contextManifestCarriesOriginalSurpriseBoundary...` | Incompatible rural declaration still cannot override native combined CPI evidence. |
| 34 | `exactNativeMarketBinding...` | Different instruments and price bases fail exact native binding. No relative-return evaluation is installed. |
| 35 | `preOpeningAndLaterS1Correction...` | A known session start supplies neither a price before opening nor a later durable observation at the opening instant. |
| 36 | `preOpeningAndLaterS1Correction...` | S1 synthetic correction changes only later qualified cuts. |
| 37 | `optionalS2ComputedLater...` | A synthetic summary computed after decision remains withheld, as does a summary with later consumer durability. |
| 38 | `optionalS2ComputedLater...` | Independently eligible external observation survives missing optional S2 data. |
| 39 | `optionalS2ComputedLater...` | Private summary supplies no qualified descriptor or value. A generic alias of its dataset is rejected. |
| 40 | `preOpeningAndLaterS1Correction...` | India VIX retains a distinct authorized domestic reference role. |
| 41 | `preOpeningAndLaterS1Correction...` and configuration cases | BANKNIFTY recipe rejected. Existing NIFTY-only runtime configuration still passes. |
| 42 | `previousOfficialClose...` | US and Asian cells retain distinct clocks, ages and independent versions. |
| 43 | `exactManifestIdentity...` and PostgreSQL lineage case | Manifest binds exact source editions and policy; equivalent attempts share the same manifest ID. |
| 44 | `contextJournalReopensCrossSessionLineageAndRejectsRetrospectiveCorrectionVisibility` | New journal instance on retained PostgreSQL evidence reconstructs the exact three assessed knowledge views. |
| 45 | Same PostgreSQL lineage case | Earlier declared clocks do not move a correction before committed visibility. Original remains visible at the intervening cut. |
| 46 | `contextJournalRechecksWithdrawnExpiredAndPurgedSupportingEvidence` | Fresh assessment of an earlier cut loses its supporting evidence upon journal expiry. |
| 47 | Same PostgreSQL expiry case | Purge removes both native rows and replay remains withheld by the floor. |
| 48 | `roleAuthorizationAndDuplicateDelivery...` and `aGrantExpiringDuringRecheck...` | Missing role permission and a mid-evaluation entitlement change withhold the affected cell. Stable independent evidence remains. |
| 49 | PostgreSQL lineage case and existing v2 outbox case | No reprojection row or derived output is written. Native v2 outbox preparation remains blocked. |
| 50 | Existing configuration and provider fences, offline activation guard and scoped diff | All eight real providers remain disabled. The implementation supplies no production publication or prediction path. |

## Complete verification

| Check | Executed result |
| --- | --- |
| `mvn -B -ntp -o '-Dtest=ContextAlignmentTest,SurpriseEngineTest,EventEngineTest,GlobalMarketOfflineTest' test` | Final focused run passed all 89 tests, with zero failures, errors or skips. |
| `MAVEN_ARGS=-Dtest=FixturePostgresTest#contextJournal*` with the existing `scripts/verify-phase-4.1d.ps1 -Offline` verifier | Both targeted PostgreSQL cases passed. Fixture `gmie-41d-e6621b95e27348798e364c08a62dd73f`, loopback port 51760. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Executed `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. All 284 tests passed with zero failures, errors or skips, including 41 PostgreSQL cases. The complete previous 265 tests remain. Additions include 16 context tests, one surprise bridge and two PostgreSQL integration tests. Maven reported 1m19s. |
| Fixture isolation | Full run used PostgreSQL 16.16, fsync and synchronous commit, project `gmie-41d-0631eec322ed4281ba6a3d8736607739`, dynamic loopback port 51927, dedicated bridge and volume. Label-scoped queries found zero containers, networks and volumes for both completed fixtures. |
| Configuration and migration checks | `docker compose -f compose.yaml config --quiet` passed without starting Compose services. Both Flyway migrations, Compose, dependency and Spring configuration remained unchanged. |

## Scope and limitations

Service 4 alone changed. Service 1, Service 2, Service 3, other services and shared infrastructure remain untouched. No real data acquisition, credentials, topics, migration, new database, derived storage, upstream modification, empirical estimate, market direction or production publication is part of this phase. BANKNIFTY remains inactive and the existing India VIX context is preserved.

The PostgreSQL cases reconstruct a journal application instance from retained evidence. They do not simulate broker or database crash recovery. Qualified synthetic context shows what could have been available under the fixture contract. It does not establish real authority, instrument completeness, eligible calendars, upstream consumer availability or predictive benefit. Optional relative returns are outside the implemented boundary. Context cells expose declared role and alignment only. They do not assert actual market absorption or estimate response.

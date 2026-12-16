# Phase 4.1C.0 execution and review record

**Ready for independent review within the authorized documentation and synthetic offline scope.** Entry reference `GMIE-4.1B.0-IR-001` accepted baseline `962f85fada7c172b951d8baa3d61b641f1be72e8` on `main`. The independent reviewer verified the prior published changes, core Java 21 compilation and seven probe checks. The prior full suite was inspected by that reviewer. This phase executed its own full PostgreSQL-backed regression. The owner-approved public destination is [vishal-gite/global-market-intelligence-engine](https://github.com/vishal-gite/global-market-intelligence-engine).

## Qualification summary

- [Upstox instrument and API dossier](../data-providers/upstox.md#phase-41c0-global-instrument-qualification). Two keys and their example product cadences are documented. Six remaining candidates have documented labels with unresolved key, provenance and timing semantics. Full Quote V3 explicitly names the index product group. Full Quote linkage in the original announcement goes to V2. Historical and intraday V3 pages name the indicator group. The global master download and all data operations remained unrequested.
- [FRED/ALFRED series, vintages and rights](../data-providers/fred.md#phase-41c0-restrictions-and-candidate-roles). Possible background and event research inputs remain blocked for collection, retention and ML under current rights decisions. Date-level release and vintage records alone cannot establish point-in-time availability.
- [Evidence register](../data-providers/evidence.md#phase-41c0-official-reference-revalidation), [usage decisions](../data-providers/rights.md#phase-41c0-global-use-decisions) and [research prerequisites](../financial-research/global-market-prerequisites.md). Reading official documentation established documented contract claims. No authenticated access, measured source latency, legal rights grant, or predictive evidence resulted.

## Acceptance ledger

| Scenario | Result | Executed evidence |
|---|---|---|
| 1. Valid invented observation | Pass | Exact decimal and source, provider, transport and local clock preservation. |
| 2. Unknown instrument | Pass | Instrument binding lookup rejects the proposed identifier. |
| 3. Unsupported basis | Pass | Qualified fixture declaration required. |
| 4. Incorrect unit | Pass | Instrument, basis, currency and unit mismatch rejected. |
| 5. Missing source clock | Pass | Explicit missingness. Response time cannot substitute. |
| 6. Fresh receipt, stale market value | Pass | Source-age policy rejects current use despite fresh transport. |
| 7. Repeated value | Pass | Same source assertion deduplicates. An independent source record can carry the same numeric value. |
| 8. Closed-market verified close | Pass | Typed context with versioned closing proof and original age. |
| 9. Prior-session price presented as current | Pass | Mapper and eligibility reject current role across the session boundary. |
| 10. Duplicate and correction | Pass | Synthetic identity cases and a PostgreSQL completed-candle retry and correction. |
| 11. Midnight crossover | Pass | Explicit session windows cross midnight. |
| 12. US daylight saving transitions | Pass | Configured test zone and explicit offset distinguish the two occurrences of a repeated clock. |
| 13. Invalid local time | Pass | Nonexistent local times and unresolved overlaps rejected. |
| 14. India and overseas dates | Pass | Session date is foreign calendar evidence. Display date in India derives separately from the instant. |
| 15. Equal cutoff | Pass | Comparable earlier position required where clocks are equal. |
| 16. Different horizon policies | Pass | Two explicitly injected synthetic age policies evaluate the same quote differently. Production thresholds unspecified. |
| 17. Synthetic grants and real data | Pass | Same synthetic grant cannot authorize a real provider. |
| 18. Historical look-ahead | Pass | PostgreSQL journal restart reproduces the old view and exposes the later correction only at the later cutoff. |
| 19. Provider startup fence | Pass | All eight real provider families denied by regression. |
| 20. BANKNIFTY scope | Pass | Existing NIFTY scope regression and global test confirm inactive BANKNIFTY and existing India VIX context. |

Code references are [GlobalMarketOfflineTest](../../src/test/java/com/zerored/gmie/GlobalMarketOfflineTest.java) and [FixturePostgresTest](../../src/test/java/com/zerored/gmie/storage/FixturePostgresTest.java). The [offline contract](../architecture/lld/global-offline-normalization.md) records mapping outcomes, supported roles and the journal boundary.

## Verification and fixture cleanup

| Executed command | Actual result |
|---|---|
| `mvn -B -ntp -o -Dtest=GlobalMarketOfflineTest test` | Initial run 12 passed and one failed. The invented midnight case constructed a receipt before the source observation. Corrected the fixture to derive receipt offsets from the explicit observation instant, retaining rejection of contradictory clocks. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | The verifier ran `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify`. Build succeeded in 1m24s. **195 passed, 0 failures, 0 errors, 0 skipped**. Includes all 177 existing tests, 13 added offline tests, one added PostgreSQL test and four added executions from the existing temporal-field matrix. Total PostgreSQL cases 28. |
| `docker compose -f compose.yaml config --quiet` | Exit 0. No shared stack started. |
| Fixture cleanup via verifier and Docker listings filtered on `label=gmie.fixture` | PostgreSQL 16.16 fixture `gmie-41d-40e05097e71c4b269a57c8e5af62c9d0` used a dedicated bridge and volume, ephemeral loopback port 64680, active fsync and synchronous commit. Zero labeled containers, networks or volumes remained. |

## Open gates

- **Access and identity:** Verify each exact key, the provider and origin product definitions, basis and exchange/fixing lineage, native unit/currency, account access and costs. Upstox's grouped statements and selected examples are insufficient for per-key activation.
- **Temporal coverage:** Measure observation, provider dissemination, response, receipt and consumer-availability delays under separate authorization. Verify history depth, revision and rollover behavior, holiday and special sessions, and criterion for verified closes.
- **Storage and rights:** No schema change. The existing synthetic journal retains its legacy typed value, reference and clock fields. The versioned offline binding carries basis, currency and full session evidence. Real storage, legal retention, revision rights and use-specific approvals remain open.
- **Research:** Require lawful point-in-time observations, domestic authority alignment, chronological validation, matched controls and incremental utility tests. No market impact or predictiveness was measured.
- **Scope:** Service 4 only. No account creation, actual provider data request, credentials, real persistence, Kafka publication, downstream integration or changes to shared resources or any other service. All real providers remain disabled.
- **Independent review:** Review Phase 4.1C.0 at the published revision before considering a separate authorization. Phase 4.2A and provider activation remain outside the cleared scope.

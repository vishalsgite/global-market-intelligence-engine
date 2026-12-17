# Phase 4.2C.4 — Constituent intelligence consumer exchange

Implemented within GMIE Service 4 and submitted for independent review. The starting checkout was clean on `main` at `68d1f46e2bcf893c198d7ec74475023ef2ccdcb6`, accepted under **GMIE-4.2C.2-4.2C.3-R.1-IR-001**. The configured fetch and push destination was the existing public GMIE repository. This implementation covers an in-process synthetic exchange.

## What changed

- The versioned request binds purpose, exact company or sector/subsector, effective and comparison scope, decision cut, configured horizon, categories, and coverage requirements. Trusted configuration bounds the cohort and source scopes. Authority still comes from the constituent planner.
- The response separates evidence, event, assessment and attempt identities. It projects typed findings, exact edition lineage, independent authority and monitoring references, and qualitative interpretation. Optional cross-domain references are explicitly requested and separately authorized. The independent consumer availability witness supplies a distinct clock only when the exact assessment and authorized witness match.
- Exact recipient access and derivation grants are independent of producer rights. Provenance fields require additional grants. A field denial can preserve authorized derived findings. No article body, headline, private source document or credential enters the response.
- The comparison view preserves explicit predecessor links, including when a correction changes the producer ID from a canonical to a native fallback. The first focused run exposed that producer identity transition. The exchange now delivers both exact identities and the verified replacement link. Unsupported taxonomy remains a distinct result when the caller is authorized to query it.
- Coverage retains independent states. An uninterpretable correction invalidates old sentiment. A withdrawal suppresses dependent copies while independent supported corroboration remains eligible.

[Logical contract and illustrative payloads](../contracts/constituent-consumer.md).

## Executed acceptance ledger

| # | Scenario | Executed evidence |
| --- | --- | --- |
| 1 | Active constituent | `activeMemberGetsDirectNewsWithoutArticleText` returns mixed findings and authorized membership for the exact target. |
| 2 | Non-constituent | `supplierContextRetainsDirectionButCannotBecomeAnIndependentTarget` yields excluded and no independent event. |
| 3 | Supplier context | Same test verifies relationship direction, scoped actor and uncertain constituent sentiment. |
| 4 | Qualified sector | `separateSectorTargetRequiresExactTaxonomyAndDoesNotBroadcast` returns the qualified negative sector event. |
| 5 | Unsupported taxonomy | Same test exercises the authorized invalid version and gets `UNSUPPORTED_TAXONOMY`. |
| 6 | Before removal | `membershipAndAliasAreEffectiveAtOccurrenceAndKnownAtCutoff` reconstructs the pre-removal company news. |
| 7 | After removal | Same test excludes current independent retrieval. |
| 8 | Late alias | Same test withholds the alias-qualified target at the earlier cutoff. |
| 9 | Ambiguous identity | Same test asserts a typed ambiguity after the collision becomes available. |
| 10 | Mixed company news | `activeMemberGetsDirectNewsWithoutArticleText` preserves two separate findings and mixed sentiment. |
| 11 | No sector broadcast | Sector and consumer-fixture tests preserve separate item targets. |
| 12 | Reprint deduplication | `deduplicatesReprintAndPreservesCorrectionAndWithdrawalAcrossRetrievals` produces one event with two editions. |
| 13 | Correction lineage | Same test and PostgreSQL reconstruction assert verified predecessor identities and exact edition linkage. |
| 14 | Dependent copies withdrawn | Lifecycle test retracts the event with absent sentiment despite the reprint. |
| 15 | Independent corroboration survives | `independentCorroborationCanSurviveAnOriginWithdrawal` retains only the independent edition. |
| 16 | No news versus neutral | `coverageStatesDoNotCreateNeutralSentiment` and the consumer fixture verify distinct states and outputs. |
| 17 | Missing, partial and failed monitoring | Parameterized coverage cases and the consumer fixture check these states separately. |
| 18 | Denied consumer | `consumerAndProvenanceRightsAreIndependentOfProducerRights` and PostgreSQL denial with independently qualified producer evidence. |
| 19 | Field-level restriction | Same offline test drops provenance while preserving authorized positive interpretation. |
| 20 | No raw-text leakage | Active-member test checks absence of the article text and private document reference. |
| 21 | Retention expiry | `consumerExchangeRechecksIndependentRightsAndCannotReplayExpiredEvidence` reuses the same exchange after expiry and receives no eligible event. |
| 22 | Purge and replay | Same PostgreSQL test purges the expired marker and rejects historical replay. |
| 23 | Later committed visibility | `consumerExchangeExcludesLaterCommitAndReproducesExactRevisionsAfterReopen` demonstrates a correction declared at T+21 and committed at T+40 stays outside the T+30 cut. |
| 24 | Repeated retrieval identity | Lifecycle test repeats the request with a different attempt ID and obtains an equal item. |
| 25 | Assessment version changes | Same test verifies a changed assessment on the corrected cut with predecessor links. |
| 26 | Consumer availability | `consumerAvailabilityRequiresAnIndependentExactLaterWitness` verifies an exact-cut tie, later witness, and unchanged assessment ID. |
| 27 | Journal reopening | PostgreSQL historical, correction and withdrawal views remain equal after journal and authority reopening. |
| 28 | Mixed coverage cohort | `consumerFixtureKeepsCompanyAnalyticsSeparateAndHandlesDegradedCoverageAndLifecycle` tests complete and missing coverage among invented targets and sector scope. |
| 29 | Consumer correction and withdrawal | Same fixture replaces or removes the current result by lifecycle and keeps separately supplied analytics references. |
| 30 | Publication fence | PostgreSQL rejects preparation for stored news. The consumer reads only, and the internal witness schema shares the fixture outbox fence. |

Additional checks exercise unsupported replacement, exact request-level session scope, policy size and incompatible contract versions. The unsupported replacement regression confirms an older reprint cannot restore sentiment when a newer original cannot be interpreted.

## Build and isolation

The first full build executed all 395 cases and failed one existing fixture-wide purge count assertion (expected two rows, observed three). The two short-retention tests now expire their own evidence and checkpoint, where applicable, after their original assertions. The existing after-test purge handles the rows before subsequent tests. The deterministic rerun kept every baseline assertion. The failed run’s label `gmie.fixture=d7b527c4ecbe4f58be92ff4c1ed5d492` also had zero remaining resources.

| Command | Executed result |
| --- | --- |
| `mvn -B -ntp -o -Dtest=NewsEngineTest test` | 44 existing news tests passed. |
| `mvn -B -ntp -o -Dtest=ConstituentConsumerTest test` | 16 focused consumer cases passed after the type, fixture and replacement corrections described above. These cases also ran in the final full build. |
| `MAVEN_ARGS=-Dtest=FixturePostgresTest#consumerExchangeExcludesLaterCommitAndReproducesExactRevisionsAfterReopen+consumerExchangeRechecksIndependentRightsAndCannotReplayExpiredEvidence` with `scripts/verify-phase-4.1d.ps1 -Offline` | Both new PostgreSQL consumer cases passed. |
| `powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline` | Full offline Maven `clean verify` ran 395 tests, including 56 actual PostgreSQL cases and all 377 baseline tests. Zero failures, errors or skips. |
| `docker compose -f compose.yaml config --quiet` | Passed without deployment. |

PostgreSQL 16.16 used isolated named containers, dedicated networks and volumes, dynamic loopback ports, `fsync=on` and `synchronous_commit=on`. The targeted fixture bound to `127.0.0.1:52481` with label `gmie.fixture=f2a77c45eaeb434dae02521ede80125a`. The full fixture bound to `127.0.0.1:65026` with label `gmie.fixture=3740fdfe498b45ada249fd3c9633e352`. Exact-label checks verified zero associated containers, networks and volumes after each run. Flyway V1 `d84223f425fe74ba99556c29f7107b2b1413899d` and V2 `e2a87ebe6de9356b37b6c71180b83c5f29a1b8ca` match the accepted baseline byte-for-byte.

The change set covers `ConsumerContract`, `ConsumerExchange`, `ConsumerPolicy`, `ConsumerAuthorization`, `ConsumerFixture`, `ConsumerContext`, and the internal-reference fence in `SourceCatalog`. Tests and helpers are `ConstituentConsumerTest`, `ConsumerTestAuthorization`, `NewsEngineTest` and `FixturePostgresTest`. Documentation includes this ledger, the consumer and integration contracts, the news-intelligence architecture, requirements, verification, roadmap and changelog. The NIFTY-only boundary, contextual India VIX, inactive BANKNIFTY, disabled providers, source rights and upstream service boundaries are preserved. No shared deployment was used.

## Remaining gates

Source coverage, commercial rights, production membership feeds, consumer transport and ACLs, durable consumer availability, redistribution, ML use and actual integration require separate approval. Fixture coverage and consumer receipts are limited to the invented scope. Optional domain references surface only when explicitly configured and qualified. No test establishes statistical market impact, predictive value or production readiness. Historical reconstruction and horizon-specific impact research remain separately authorized phases.

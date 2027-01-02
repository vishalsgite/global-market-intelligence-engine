# GMIE-04B.3 · Domestic economic and regulatory evidence

2 January 2027 IST · [Source register and research](../data-providers/04b3-domestic.md) · [Fixture operation](../operations/configuration.md#gmie-04b3-domestic-releases) · [Roadmap](../project/GMIE_ROADMAP.md)

**Review boundary.** Starting local and remote `main` were `7463521c68e0e6167e7c24839c2c168bb2752e98`. GMIE can qualify a bounded, reviewed synthetic release through the existing acquisition and PostgreSQL paths. The review manifest is an independent trust input. Feed membership proves discovery only. There is no real document collector, production route, validated live account, recipient change, forecast, sentiment rule or training grant.

## Capability matrix

Read each row left to right. **F** means exercised with invented data, **M** means supplied as independently reviewed fields or metadata, **U** means exercised at mapper or domain level, **—** means unsupported or unverified here. All rows are financial requirements or tracked research gaps. They have different owners and authorities. The linked [inventory](../data-providers/04b3-domestic.md) gives channels, indicative timing, issuer methodology, archive and permission limits.

| Required group | Discoverable | Parsable | Structured | Persistable | Historically replayable | Analytically eligible | Live verified | ML eligible |
|---|---|---|---|---|---|---|---|---|
| B010, E045–046 RBI adopted repo | F RSS | M + F | F level, stated prior and move | F | F journal | F qualified level, U surprise | — | — |
| E046, E048 SDF, MSF, Bank Rate, CRR, SLR | F route | M + U | U explicit rate only | Guarded path, untested by rate | — | No surprise promotion | — | — |
| E047, E049–056 minutes, guidance, votes, projections, liquidity, FX, securities, banking, BoP and surveys | Press references where issued | M notice | Related reference only | Notice path | No series replay | — | — | — |
| E057 schedule or unpublished notice | M | M | U scheduled time | With release only here | With qualified release | No actual | — | — |
| E058 CPI, All-India general | M | M + F | F YoY, U index and previous row | F | F | F conditional surprise | — | — |
| E058 CFPI | M | M + U | U index and YoY | Shared CPI path | U | U conditional | — | — |
| E059 national accounts | M | M + F | F real GDP, U nominal GDP/GVA | F two GDP measures | F | F GDP level, U growth surprise | — | — |
| B013, E060–064 older previews, IIP, employment, portal data | Public references | Legacy fixture rows only | — as editions | — | — | — | — | — |
| B011, E072–075, E085 government communication | F RSS | M + F | F ministry notice | F | F reference | F context only | — | — |
| B011 RBI mirror, translation | F RSS / U translation | M + F | F original link | F | F reference | No independent decision | — | — |
| B012, E081–082 SEBI | F RSS | M + F | F proposal, circular, civil date | F | F | F separate stages | — | — |
| E065–071, E076–080, E083–084, E086–089 and supplemental indicators | See authority register | — here | — here | — here | — here | — here | — | — |
| Independent expectation | M | F invented declaration | F | F | F | F before release only | — | — |

**Scope within those groups.** RBI stance, meeting and effective-date references remain available in the reviewed MPC input. Only the monetary amounts are journalled as numerical observations. Member ballots, projection vintages, operations, regular banking statistics and survey sample histories need separate mappings. General CPI and CFPI have separate native series. Other inflation divisions, PLFS and IIP are unimplemented as release contracts. Fiscal notices do not constitute a Budget, taxation, spending or borrowing time series. Official circulars, consultations, orders and implementations require separate scope and supersession review. The software records evidence and candidate applicability. It does not change contracts, calendars or margin rules in S1 or S2.

## Findings and decisions

| Finding | Entry state and evidence | Correction or remaining boundary |
|---|---|---|
| B3-F01 · high | INCORRECT. On the unchanged 04B.2 production tree with one added probe, a source-protected economic row returned `ELIGIBLE` through an unguarded read. The second gate was conditional on the global market schema. | Enforce source proofs over visible history and projection authority over the selected edition. Check persisted duplicates and predecessor grants before reuse. Guarded denials roll back the batch. Scope recovery to permitted proofs before limiting the batch and recheck each candidate. Explicitly exclude research-only sources from the fixture outbox and consumer reader list. |
| B3-F02 · high | PARTIAL. Existing guarded account dispatch, bounded RSS parsing and host checks were usable. The separate legacy `mpc` and `cpi` fixture methods accepted supplied fields without a feed join. An RSS title, URL or planned time did not establish an issued value. | `OperationalIngestion.domestic` joins a pinned, independent review to a complete response, exactly one matching official URI, source family, document and edition. Reject missing or contradictory evidence. MoSPI uses explicitly supplied press-note fields. The former B013 preview has no release authority. |
| B3-F03 · high | PARTIAL. One as-known comparison and a later prior could not directly distinguish all changes in a joint release. A nonadjacent series period could be labelled previous. | `ReleaseSeries` enforces adjacency for regular periods. `SurpriseEngine` compares explicit original and revised prior editions independently and preserves the as-known prior. Missing or later expectations cannot fill the original pair. |
| B3-F04 · high | MISSING. The native contract covered general CPI and announced repo. No separate food or fiscal-quarter statement mapping. | `MospiCpiOfflineMapper.mapFood` and `MospiGdpOfflineMapper` preserve measures, native periods, prices and vintages. `NativeReleaseSeries` and `EventEngine` reject relabelling, mismatched bases and incompatible stages. |
| B3-F05 · high | PARTIAL. A generic publication reference carried no rule stage, original issuer or explicit copy relation. | Store a versioned binding to the reviewed announcement. Check developing event identity, origin, phase, civil date and conflicting metadata. Require an explicit retraction for an original withdrawal and earlier publication of the exact predecessor. |
| B3-F06 · medium | COMPLETE for the existing dated roster and reference planner. PARTIAL for associations to domestic releases. | `DomesticExposure` rechecks the source at review and decision, anchors occurrence or publication, and reuses dated constituent, relationship and sector resolution. NIFTY remains the only active underlying. |
| B3-F07 · activation gate | EXTERNALLY_BLOCKED. Official examples do not prove complete history, account terms, source clocks or use rights. | [Per-authority decisions](../data-providers/04b3-domestic.md). No endpoint, credential, external call, licence, schema migration or activation setting was added. |

## Release and replay

**Acquisition.** Use `ProviderRequest.feed` → `ProviderAcquisition` → `ProviderPayloads.feed` → supervised fixture handoff → `DomesticRoute` → `DomesticDocument` and the existing typed mappers → `FixtureJournal.appendBatch` → visibility → `EventEvidence.Journal` → `EventEngine` / `SurpriseEngine`. The acquisition lane retains shared request budgets, cancellation and bounded dispatch. It never follows a returned document link. B010–B012 require the exact reviewed link, even if the RSS GUID is absent. The optional feed timestamp cannot predate the document beyond its displayed second. A partial, malformed, empty or mismatched listing cannot settle work. MoSPI takes typed extracts only, without any acquisition call. No declaration here pretends to be a provider's wire schema.

**Identity.** The stable development key frames original issuer and official reference. A separately versioned binding includes release and document identifiers, channel, HTTPS selector, language, edition, relation, kind, parent, effective date, scope and display-day evidence. A review manifest must reproduce the stored observation and its qualification evidence. Preserve that manifest under equally strict independent controls if authorized. The database alone cannot recreate the description, original press note, raw number formatting or omitted fields. No automatic event matching by title, order or numeric proximity. A PIB mirror or translated notice supplies only an independently timed reference. Corresponding measures, other measures, other developments, new editions, related copies and conflicting assertions are distinct comparison outcomes. Shared authoritative coordinates require explicit manual mapping. No cross-family tie breaking or implicit cancellation of a parent from an amendment link.

**Time.** The source calendar and embargo constrain review. Exact or bounded issue evidence must fit the displayed India date and precede or equal receipt. A date-only stamp can remain in discovery but gives no intraday fact. The press-note receipt and qualification are reviewed inputs. RSS discovery, when required, has its own local receipt stamp. The offline extract is already on hand before that listing check. A receipt for a repeated listing cannot refresh the original economic assertion. A scheduled 10:00 entry whose first qualified availability is 10:04 is missing at 10:02. A decision at an unsequenced tie still lacks strictly earlier knowledge. An additional durable witness must precede the cut. A missing witness leaves the row unavailable. Publication of a corrective document provides its own revision clock, distinct from an earlier economic period. Advancing a checkpoint cannot backdate a witness. A legal date is a civil-date comparison, without an invented implementation instant. Valid time cannot exceed decision time. Calendar-to-session translation, holiday exceptions and rule-specific cutovers remain GMIE-07 work.

**Lineage.** A correction binds its synthetic subject and previous edition. Missing or reversed predecessors cannot advance this path. A verified withdrawal carries no replacement number. Reopen with all authorized predecessor fields and the same proof. Repeated identical documents deduplicate at the assertion level. The same logical edition with contradictory fields is withheld. A prior retained decision remains unchanged. Additional delivery partitions cannot multiply the economic fact. Compare the checkpoint generation, version and opaque cursor in the same transaction as the rows. A stale owner cannot commit. A structural conflict leaves the existing journal obligation unresolved. Disagreement may require independent adjudication. No blanket claim of release completeness or automatic resolution of an ambiguous document.

**Native measures.**

| Source field | Normalized identity, convention and exclusions |
|---|---|
| RBI MPC adopted repo, reported previous rate and announced move | `laf-policy-repo:announced`, `:previous`, `:announced-move` with original decision reference and date. Percentage levels and signed basis points. Require consistency when both prior and move are supplied. A reported prior does not create earlier evidence. Minutes, speeches and forecasts cannot replace the resolution. |
| RBI other policy rates | `rbi-policy:<rate>` with separate decision, instrument and date. Percent levels only. A shared displayed rate cannot prove instrument equivalence. No inferred corridor, stance score or new consensus. |
| MoSPI All-India general CPI or CFPI | `cpi:<general or food>:all-india:<population>:<base>:<measure>`. Monthly rural, urban or combined, 2012 or 2024, index points or reported YoY percent. A final row needs a predecessor. A reported prior-period revision must match population, base and adjacent month. No splicing or conversion of linked history. |
| MoSPI national accounts | `nas:all-india:<aggregate>:<prices>:<base>:<frequency>:<measure>`. GDP at market prices or GVA at basic prices, constant or current prices, 2011–12 or 2022–23, level in INR crore or reported YoY percent. April–March FY keyed by starting year. Q4 starts the following January. No annualization of quarterly values or conversion of narrative lakh crore. |
| Statement vintage | The quarterly chain begins at quarterly estimate. The annual chain begins at first advance. Second advance, provisional, first revised, final and quarterly revisions require compatible predecessors. A correction can amend the same stage. Changes in base, classification, definition or period need a newly qualified series and a reviewed bridge before comparison. No inferred benchmark chain or retroactive reconstruction from a latest-value portal. |
| Government and regulator | `PUBLICATION_REFERENCE` retains a document identifier with reviewed metadata binding. Native proposals stay proposals. Notifications and civil-date applicability are separate. Explicit reference-only stages include minutes, clarification and enforcement where no matching analytical event is approved. |

## Numerical verification

Differences use exact decimal subtraction in compatible units. The relative error is `100 × (actual − expected) / expected` only for positive matched CPI index levels. Only this final division uses DECIMAL128 rounding. A negative growth rate, zero or missing value cannot supply an arbitrary denominator. No standardization against later outcomes.

| Vector | Independent expected outcome |
|---|---|
| A · CPI 5.0, forecast 4.8, prior 5.2 revised to 5.3 | Surprise +0.2 pp. Change against original −0.2 pp, against revised −0.3 pp, prior revision +0.1 pp. A simultaneously issued prior revision cannot replace the pre-release 5.2. |
| B · repo 6.50, forecast 6.25, prior 6.50 | Actual move 0 bp and surprise +25 bp. A difference between percent levels multiplied by 100 gives basis points. |
| C · GDP 6.8, forecast 6.5, prior 6.0 | +0.3 pp surprise and +0.8 pp change. Deflation, negative GDP, zeros, precision boundaries, unsupported units and period skips tested separately. |
| D / E · missing or late expectation | Actual-only state. An earlier period, official projection, analyst estimate, model or survey cannot silently become market consensus. Independent source, exact native target and stage, publication, collection window where applicable, earlier witness and current grants are required. |
| F · later correction | Historical actual, original surprise and prior evidence stay fixed. A corrected actual needs its own eligible expectation for a new surprise. A withdrawal prevents the value from remaining current. |

A separate seeded check uses 128 scaled-integer comparisons. The audit identity distinguishes forecast declarations. A numerical sign is neither a sentiment label nor evidence of causation. See the [reaction research catalogue](../financial-research/04a-company-reactions.md). Retain simultaneous drivers, changing exposures, latency, missingness, unknown expectations, anticipation, weak, opposite, delayed and reversed responses as future research questions. No future outcome enters the feature cut. No new horizon limit.

## Verification

Windows, Java 21.0.9, Maven 3.9.12. Separate ignored source snapshots with the project POM, source, tests and verifier scripts. Docker fixtures created by the GMIE verifier only. PostgreSQL 16.16 with fsync and synchronous commit enabled, two-CPU cap. The enabled workflow provisions its own isolated Kafka broker. No real data, external provider runtime, shared service, credential, long performance benchmark or disaster-recovery exercise.

Run each selection in its own fresh copy. Preserve the previous XML results before the next verifier clean.

```powershell
mvn -B -ntp verify

$env:MAVEN_ARGS = '-Dtest=FixturePostgresTest,ApprovedIntelligencePostgresTest,OperationalQuotePostgresTest,VerificationRuntimeTest -DargLine=-Xmx384m'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -Broker -DatabaseCpus 2

$env:MAVEN_ARGS = '-Dtest=FixturePostgresTest#domestic*,NewsRestartIT -DargLine=-Xmx384m'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2

$env:MAVEN_ARGS = '-Dtest=FixtureV1UpgradeIT -DargLine=-Xmx384m'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -DatabaseCpus 2

python scripts/check-04a.py
docker compose --profile app --profile standalone config --quiet
```

**Focused evidence.** The qualified RBI document wrote three measures and a separately acquired PIB mirror wrote a reference to the same decision. The Cabinet notice and SEBI consultation/circular used invented RSS items through the actual dispatch lane. A missing or broken match did not advance progress. The SEBI proposal and notification were each tried against both stages. Only the correct combinations produced events. For MoSPI, no RSS or data API was invoked. Two GDP rows representing level and growth were written through one checkpoint. Failure after the first journal write or before progress left zero rows. Grant revocation at the final checkpoint check rolled back both. The simulated lost acknowledgement left two rows and no visibility until authorized recovery. A separate CPI case retained three editions including the withdrawal. The earlier surprise, earlier values and witness deadlines survived reopening, and expired evidence was purged.

Two independent fixture workers racing one generation produced one advance and one stale result. A replay on a separate listing returned duplicate. A conflicting value left two immutable assertions and unresolved progress. A predecessor issued later than the child could not authorize it. The real restart test used the verifier-specific PostgreSQL instance for both the interrupted B005 page and a committed, unwitnessed CPI release. It checked database unavailability while stopped and checkpoint continuity on restart, resumed the news obligations and recovered exactly one missing CPI witness, then zero on repetition. No change to the pre-witness cutoff.

**Intermediate failures.** A first probe used the wrong Git archive working directory and failed compilation against ongoing GDP work. A fresh root archive of the baseline with only the new assertion reproduced B3-F01. The first domestic PG selection had two failures and one error. A read-only guard prevented witness recovery, a survey fixture clock preceded the decision, and a test attempted to read a future validity date. The fixes used scoped recovery, moved the survey clock to the assessment and asserted rejection of the future cut separately from the documented date. The next restart attempt addressed a different isolated database from the writer and found no checkpoint. Explicitly pinning both sides to the restart database corrected the fixture. No assertion was disabled.

### Acceptance results

| Population | Result |
|---|---|
| Default Maven verification | 732 listed, 582 passed, 150 integration-gated entries skipped by default. Zero failures and errors. Packaging succeeded. |
| Enabled verifier | 115/115, no skips. FixturePostgresTest 91, ApprovedIntelligencePostgresTest 2, OperationalQuotePostgresTest 21 including authenticated isolated broker delivery, VerificationRuntimeTest 1. All 108 prior enabled cases plus the prior separately verified B005 nanosecond case and six new PG cases. |
| Focused restart | 7/7 with no skips. Six journal cases overlap the enabled set. One separate NewsRestartIT now also checks missing CPI visibility through an actual PostgreSQL stop and restart. |
| Populated migration | 1/1 FixtureV1UpgradeIT with no skips. No migration changed. Original V1 fields and checksum, V2 checkpoint and V3 additive news state remain covered. |
| Distinct passing identities | **699** = 582 default + 115 enabled + 2 separate. The four retained 04B.2 Surefire report sets (default, enabled, focused recheck and populated upgrade) contained **643** distinct passing class and case names. All retained, zero removed or renamed. No failure or error in the accepted runs. |
| New 56 | DomesticSurpriseTest 21, DomesticDocumentTest 17, DomesticExposureTest 5, MospiGdpOfflineMapperTest 6, one additional `TemporalRemediationTest` enum case for discovery, six FixturePostgresTest cases. Seeded comparisons, generated news traversal cases and database transitions add no JUnit identities. |
| Exclusions | 111 of the 150 default gated entries expand to 115 executed cases because two parameterized placeholders expand to six invocations. Same 39 standalone MBDC cases outside these paths as last phase. Replay 19, ownership 7, pool 4, failure 3, supervisor 3, production contract 2 and mixed 1. No blanket claim about those, performance, production recovery, provider behaviour or FE. |
| Consistency | All 214 financial groups, 102 authority labels, 31 lanes, 76 + 8 reaction scenarios and 15 negative catalogue checks passed. Compose app and standalone profiles validated. No dependency or migration change. |

The 239 inputs (`src` files, `pom.xml` and `scripts/verify-phase-4.1d.ps1`) were byte-compared between the publication tree and the four accepted copies. LF-normalized SHA-256 manifest `c7dc7046096f0767bdf43ca860378897bfb60f60ea43b7e743a75267af446e53`. Entries use ordered project-relative paths, each preceded by its normalized SHA-256 and two spaces, with one LF per line. Documentation and the commit object are outside this source manifest.

## Readiness

Proceed to **GMIE-04B.4 offline scope only** on separate authorization. Preserve the eight-family boundary and existing FRED/ALFRED, NSE and other licensing blocks. No live dependency is required to work on independent synthetic international sources. Do not migrate assumptions about release IDs or revision policies across providers.

- **Domestic limitations.** The release manifest and each submitted extract are invented, independently supplied trust inputs. No HTML, PDF, DBIE, eSankhyiki or exchange scraper. RSS discovery time and signed-off document clocks have different provenance. The receipt marker identifies the matched document, without storing a raw feed or complete GUID history. The grant witness must reliably cease approval when the permission or authority edition changes. Keep approval and document sets immutable. A changed document needs its own review. No distributed revocation guarantee is implied.
- **Reconciliation limits.** Comparison reports evidence incompatibility. It cannot certify a mirror's text, resolve a legally ambiguous scope, infer a successor or choose between unrelated datasets. Preserve authority review when a notice is partially withdrawn, superseded or applicable in several tranches. No assumption of atomic publication of all series or automatic complete coverage of an RSS archive. Each independently reviewed release extract has a bounded checkpoint.
- **Owner and provider gates.** No account, credentials or purchase needed now. Before any live proposal, qualify permitted collection, source-clock precision, publication completeness, XML and document layouts, issuer identifiers, corrections, regional editions, archive history and authentication. Obtain affirmative purpose-specific permission including storage and derived use. See the [domestic source register](../data-providers/04b3-domestic.md) for decisions per family. No assumption of free commercial reuse. No raw files, backups, embeddings, training, models or redistribution under these fixture grants.
- **Future financial work.** GMIE-04C must integrate permission and correction evidence across selected routes. GMIE-06 requires a versioned recipient contract and actual FE proof for new economic fields, vintage semantics and explanations. GMIE-07 must qualify effective sessions. Historical research needs independently authorized vintages, expectations and contemporaneous controls before training or statistical normalization. Dated subject links and sectors are review candidates only. Existing production performance, restore, deployment, A17 and F31 gates remain open.

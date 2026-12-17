# Point-in-time model

Proposed immutable records carry separate clocks and provenance. Use UTC instants, explicit offsets and IANA zones for parsing. Preserve source strings, date-only precision, timezone origin and evidence quality. Render for Indian operators in Asia/Kolkata. Resolve exchange calendars in their native zones and record calendar version, session type, holidays, early closes and daylight-saving rules.

| Clock | Semantics |
| --- | --- |
| Occurrence | When the event took place, if known |
| Source publication | When the issuer reports publication, with precision attached |
| First observed availability | Earliest qualified observation of that revision on the authorized channel, with collector evidence |
| Provider observation | When the provider says its data was observed or interval began or ended, as explicitly labeled |
| Ingestion and processing completion | When GMIE received the envelope and finished the required processing |
| Knowledge | When the immutable input revision or derived assessment was actually committed and available for use under policy |
| Effective | When a policy, mapping or observation applies in the market or reporting period |
| Revision and validity | Source revision time if available, version link and expiration, retraction or effective range |

At live decision time, require every necessary parent revision and context snapshot to be available, committed and eligible, with the assessment available and unexpired. The conservative eligibility boundary is at least the latest of proven input availability, material context availability, required processing/commit and applicable release restrictions. Preserve downstream receipt when a consumer needs its own decision clock. Every fact's valid-time and knowledge-time predicates must both hold for an as-of query. Announced future effect is known earlier and remains distinct from a currently effective change. Corrections change later views and preserve the earlier view.

Unknown, ambiguous or inconsistent timestamps remain annotated and restricted. Date-only release dates or vintages support eligible date-level studies if a conservative session convention is independently justified. They give no minute-level eligibility. Historical fetch time records retrieval. Any reconstruction of earlier availability needs contemporaneous evidence, an explicit replay policy and separately marked reconstructed eligibility. Never backdate actual GMIE knowledge or confuse a historical replay with a live observation.

Out-of-order input retains its original clocks. Establish deterministic ordering within an identity by as-of eligibility, authoritative revision chain and stable tie-breakers. Quarantine contradictory clocks, future-dated provider observations or unknown timezone when necessary. Resolve repeated local times using explicit offset or qualified context. Market closure gaps receive explicit absence rather than synthetic values. Candles or quotes covering a closed interval become usable only when available under the relevant revision and quality rule. The live and historical namespaces, credentials and publication allowlists remain separate.

## Future contract requirements clarified in 4.0A-R

Carry scheduled release time as a versioned expectation, independently of occurrence and actual publication. Keep separate provider observation, first system receipt, first-known time, processing completion and durable availability. First-known time identifies the earliest evidence of knowledge for that exact revision under the relevant policy. Durable availability is the earliest qualified durable point from which the consumer could retrieve the revision. Record consumer receipt separately where it matters. Keep revision publication time, original publication time and policy effective time distinct. Unknown timestamps retain unknown-state and source precision. Persist logical identity, immutable revision identity, provenance and permissible integrity evidence such as content hash and source coordinates. Reproduction must retain the evidence originally available at the prediction cutoff even when a revision later reveals a better value.

## Proposed 4.0C eligibility contract

Let `T` be a consumer decision time and `V` the queried valid/session time. For every required field, require its selected evidence, immutable revision and complete dependency path to be allowably known and durably available at or before `T`. Apply use-specific valid range and session constraints at `V`. For a policy announced before it takes effect, the announced-future-event attribute may be valid as **known context** at `T`; a claim that the policy is in force requires `V` inside the effective interval. Corrections can target earlier valid times but are visible only in later knowledge views.

Represent uncertain clocks as accepted intervals with precision and origin. Use the latest proven availability bound for the intended use. If that bound is unknown, the time-sensitive field is ineligible. A scheduled date, provider refresh rate, HTTP response timestamp, filename and embargo alone cannot prove when information first reached a consumer. Qualification and assessment completion, publisher rights restrictions, and eligible materialization/receipt are distinct even if equal in a fixture. Clock error can require an uncertainty margin or quarantine. For contemporaneous receipt from an authorized route, a conservative receipt/commit boundary can qualify a known reveal even if source publication time is unknown. The separate provider observation clock remains necessary to assert a live traded observation or compute price age.

As-of eligibility is no earlier than the maximum of all required parent availability ceilings, applicable publication restrictions, evidence qualification, necessary assessment availability and a verifiable durable consumer receipt/materialization bound. A timestamp assigned before a transaction commits is not proof that the transaction was visible. For proposed outbox delivery, relay selects committed data, sends with immutable evidence and a producer durable bound only if documented, and S3 records its own observed durable arrival and logical input boundary. Inconclusive producer availability never advances the join. Do not infer upstream producer timestamp or broker message create time as downstream arrival. A downstream revision is usable only when its predecessors and required parents are available or the contract explicitly certifies a self-contained authoritative snapshot with gap policy.

| Clock class | Meaning and permitted replay |
| --- | --- |
| Actual event-time | Occurrence/publication chronology. Usable for descriptive reaction windows when precision is supported. Not an eligibility substitute. |
| Actual knowledge-time | Captured local authorized receipt/processing and qualified dependency visibility. Serves contemporaneous reconstruction, keeping uncommitted and committed evidence distinct. |
| Durable availability replay | Reproduce exact materialized producer/consumer eligible cut using recorded observed bounds and original output baseline. Preserve later corrections at their later visibility. |
| Historical reconstructed | Independently evidenced earlier availability bound, explicitly labeled and tested sensitivity; never live or equivalent to contemporaneous timestamp. Require source rights and reconstruction assumptions. |
| Date-only/unknown | No same-day minute backfill. Permit later session or date-level research only with defensible latest bound and scope. Historical archive fetch proves acquisition at its actual fetch time only. |

Equal-clock ties require explicit source order or deterministic stable revision ordering consistent with causal lineage; unknown/missing predecessors are quarantined against unsafe auto-merge. Tie-breaking never extends eligibility. Market boundaries use S1 versioned domestic session, and global provider/exchange calendar with explicit zone and offset needed for external state. Distinguish daylight-saving fold and gap, weekend, night session, holiday, early close, expiry, auctions and halts. Never process historical ingest as current live evidence. [Entity keys and recovery](../architecture/lld/persistence.md) · [On-wire ownership](../contracts/integration.md#proposed-40c-downstream-contract)

## 4.1A implemented temporal boundary

`TemporalEvidence` uses named fields for occurrence, schedule, actual release, source publication and revision, source updates, provider observation and dissemination, first observation, receipt, first-known, qualification, assessment, conservative availability, producer and consumer durability, and supersession. Valid and effective windows are separate and half-open. `Cut` holds decision and valid time with mode, use and optional ordered position. Policy uses an independent injected current clock. Known-future context can be visible before the date at which `EFFECTIVE_STATE` qualifies.

Timed evidence carries an inclusive earliest/latest bound, origin, precision and an opaque provenance reference. A second or minute clock covers its full represented unit. Use the latest bound for cutoff and the earliest bound for conservative traded-quote age. Ties require an earlier position within the same stream. A date-only stamp never fabricates an intraday bound. Local labels require a source zone and an explicit offset when a repeated local time is ambiguous. Estimated time cannot grant availability. A source observation timestamp alone cannot satisfy the separate receipt, qualification, producer and consumer evidence obligations. Historically reconstructed bounds remain a separate research mode. 4.1A has no actual producer or consumer durability authority. [Cases and evidence](../status/phase-4.1a.md)

## Phase 4.1A-R.1 temporal-field decision matrix

A supplied assertion, revision, processing or durability clock must pass the cutoff and precision checks for the requested mode. Required fields are checked first. A known-later revision does not enter the earlier revision view. These rules apply independently of forecast horizon.

| Fields | Required or contextual | Eligibility and consistency rule |
| --- | --- | --- |
| `OCCURRENCE`, `ACTUAL_RELEASE` | Checked when supplied | Actual assertion must be at or before the consumer cut and consistent with first observation of the revision. Scheduled intent belongs in `SCHEDULED`. |
| `SOURCE_PUBLICATION`, `SOURCE_UPDATE`, `SOURCE_REVISION`, `DISSEMINATION` | Checked when supplied | A source update can make a claim unknowable at an earlier cut even when processing timestamps look earlier. These clocks also cannot be demonstrably later than the first observation of the same revision. |
| `SUPERSESSION` | Checked when supplied | An asserted supersession is time-gated evidence. Store a later correction or withdrawal as a distinct revision and preserve the original assertion and earlier knowledge view. A future legal effect belongs in the effective window. |
| `PROVIDER_OBSERVATION` | Checked when supplied; required for the applicable market freshness role | Must precede the cut and be consistent with first observation. Quote age uses the earliest possible observed instant. |
| `FIRST_OBSERVED`, `RECEIPT`, `FIRST_KNOWN`, `QUALIFICATION` | Required in synthetic, live and durable replay; otherwise checked when supplied | All must pass the cutoff and the chronological chain must be consistent. |
| `AVAILABILITY` | Required in every mode | Use its proven upper bound. An uncertain interval reaching beyond the cut cannot establish availability at that cut. |
| `ASSESSMENT` | Checked when supplied | An assessment is an actual processing result with its own cutoff. It cannot precede qualification or follow the producer durability witness for the result. |
| `PRODUCER_DURABLE`, `CONSUMER_DURABLE` | Required in live and durable replay; otherwise checked when supplied | The producer witness follows qualification and assessment when supplied. Consumer durability follows producer durability. Fixtures establish no actual production durability. |
| `SCHEDULED` | Context only | A known schedule can point after the decision cut. The schedule itself is neither occurrence nor availability evidence. A schedule-only observation cannot satisfy an effective-state request even after the planned time. |
| Valid window, effective window | Independent half-open ranges | The requested valid instant must be at or before the cut and inside a supplied valid window. Effective-state requests also require a containing effective interval and an eligible assertion rather than schedule-only context. |

A required clock that is absent withholds eligibility. A supplied actual clock with unknown, estimated or date-only precision cannot qualify through another clock. Bounded clocks require compatible provenance and a width within the applicable policy. Required clocks continue to distinguish actual, synthetic and historical modes.

For comparable positions in the same ordered stream, the evidence offset must be strictly lower than the cutoff offset **even when its timestamp is earlier**. An exact-time tie needs that earlier comparable offset. A future upper bound always fails. With missing or unrelated positions, a strictly earlier adequate time bound is sufficient. An exact-time tie remains unproven. Named chronological witness pairs also fail when their bounds or comparable positions prove the sequence reversed. [Reviewer regressions](../status/phase-4.1a-r.1.md)

## Native global session validity and late corrections

For versioned native global evidence the stored window describes the source session. It gates current-market views using both decision time and requested valid time. Overnight and historical views retain the same evidence and source age and use their own eligibility rules. Only the selected view uses role applicability. Historical lineage checks knowledge clocks and journal visibility without applying the stored role's session window to a native predecessor. Later post-close corrections therefore affect only later eligible views. Unknown, contradictory or unauthorized evidence remains fail-closed. [Global contract](../architecture/lld/global-offline-normalization.md#phase-41c0-r1-native-observation-and-context-contracts).

## Phase 4.2A canonical event cuts

The [internal event read](../architecture/lld/event-interpretation.md) evaluates current authorization independently of the requested synthetic decision and valid time. Native source visibility, source session validity, corporate exposure, match adjudication, announcement, schedule and legal effect keep distinct clocks. A correction, withdrawal or newly qualified identity binding changes a later view while earlier eligible editions remain reproducible. Novelty can compare separately qualified cuts. Prior-session carry keeps the native source age and identity.

## Phase 4.2A-R.1 comparison and identity adjudication

An event can have a native fallback identity at one cutoff and a confirmed canonical identity at a later cutoff. Each cutoff is independently qualified under current rights, retention, source order and the adjudication proof's own availability. A prior fallback view remains immutable. A later comparison can associate it with the canonical view by verified native subjects. An unknown or expired prior view yields an unavailable comparison. Lifecycle, unresolved dispute state and an information transition are independent. [Event interpretation contract](../architecture/lld/event-interpretation.md#identity-lifecycle-and-reconciliation).

## Phase 4.2B pre-release expectations and vintages

The [synthetic surprise evaluator](../architecture/lld/surprise.md) uses a cutoff at the earliest plausible actual publication bound. An expectation's edition publication, source availability, first-known, receipt, and qualifying system visibility must precede that bound. A same-time tie needs authoritative comparable earlier ordering. Date-only and overlapping uncertain clocks cannot substitute for it. The journal research read exposes the existing visibility witness after current retention and entitlement checks. A later revision leaves the eligible earlier actual and earlier expectation view reproducible.

## Phase 4.2B-R.1 public release and system knowledge

Before-release arithmetic uses a versioned boundary for the relevant native numerical edition. An original's actual release and source publication may provide separate witnesses. A revision needs its own source publication and may carry separate revision timing. A supported earlier public witness controls. Incompatible clock intervals or comparable positions with contradictory chronology withhold the arithmetic. Schedules, occurrence, embargo, legal effect and processing times cannot establish release. The expectation still needs strict eligible local knowledge and independent committed PostgreSQL visibility before the same boundary. [Release-clock and semantic contract](../architecture/lld/surprise.md).

## Phase 4.2C context cut

The [alignment contract](../architecture/lld/context-alignment.md) holds each qualified cell to its native source clock, requested role, calendar definition and independent committed visibility. The domestic session is selected from qualified evidence available at the cut. Awareness of an opening or a scheduled event supplies neither the opening observation nor an actual release. A forecast touching session close is marked explicitly. A missing calendar withholds alignment while independently eligible facts retain their original clocks and ages.

## Phase 4.2C-R.1 authority and negative coverage

Domestic authority is effective-dated and independently read as known at the decision cutoff. The native observation bounds and requested valid time must be inside the effective definition. A covered interval uses its declared source-observation or receipt clock. The successful check provides a distinct strict knowledge boundary, including committed visibility. A candidate's later receipt, correction or committed arrival cannot be used to refute a previously qualified view unless it was independently known by the check. At a replay floor, an erased historical candidate cannot support an absence claim. Independently eligible facts are separate from failed or conflicting monitoring evidence. [Context contract](../architecture/lld/context-alignment.md).

## Phase 4.2C.1 constituent cut

Membership publications qualify as of decision knowledge, including independent committed visibility and current rights. The qualified version is then queried at both the decision instant and the occurrence bounds. Half-open authority windows make additions and removals exact. An occurrence spanning a membership transition cannot authorize an independent event assessment. Earlier qualified decisions remain reconstructable while retained evidence is available. Alias, sector and directed relationship windows are checked independently. [Constituent temporal rules](../architecture/lld/constituent-authority.md#bitemporal-membership-and-scope).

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

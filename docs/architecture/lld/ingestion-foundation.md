# Implemented Phase 4.1A ingestion foundation

Phase 4.1B.1 + 4.1C.1 adds the separately gated [provider acquisition foundation](provider-acquisition.md). This page records the original synthetic boundary, which remains valid for SourceAdapter and the existing fixture coordinator.

The implemented path is a Java domain library and an inactive Spring `SourceCatalog` bean. Test code creates all synthetic processing dependencies explicitly. Production profiles have no acquisition coordinator, adapter, grants or scheduler. [Phase evidence and review clearance](../../status/phase-4.1a.md)

| Package | Responsibility and important boundaries |
| --- | --- |
| `config` | Immutable `GmieProperties` and `FoundationSettings`. Validated provider/dataset discovery, declared use scopes and role-specific rules. No installed production processing policy. |
| `source` | `SourceCatalog` validates unique provider and dataset identities, route compatibility and qualification ceilings. A lookup separates registration, declaration, implementation, qualification and enablement. Decisions and acquisition outcomes describe authorization and operational availability separately. |
| `policy` | Immutable `Entitlement` and injected evaluation clock. Exact scope, allowlisted versioned evidence, effective and known-time bounds. An acquired record does not grant subsequent use. |
| `temporal` | `TemporalEvidence` separates uncertainty, ordering, timestamp origin and use. It evaluates one knowledge cut and separate valid/effective window. |
| `evidence` | Typed `Observation` envelopes and claims, canonical identity, quality/coverage, guarded synthetic fingerprinting, pure revision graph and point-in-time eligibility. |
| `acquisition` | Sealed adapter contract with one bounded in-memory implementation and metrics tagged only by bounded enums. No transport substitution in this phase. |

## Rules and invariants

1. Resolve provider, dataset, requested capability and the fixture implementation. Treat disabled, licensing blocked, unsupported, unavailable, delayed, stale, partial, missing and no new observation as explicit state. Validate requested artifact, route and purpose scope and apply current acquisition permission before an in-memory read.
2. Independently validate each observation's closed type, dataset identity, scope, required provenance, configured schema, role and coverage. Validate fixed-size identifiers and bounded numeric scale. Unknown values remain absent. Report simultaneous findings. Expected rejection is structured. Unexpected exceptions remain visible and carry no source payload logging.
3. Evaluate an independent fingerprint grant **before** canonicalizing an artifact. Exact field grants alone cannot authorize a whole observation. Preserve the versioned entitlement decision with that fixture revision. The normalized assertion fingerprint and typed value fingerprint are ephemeral. Claimed source payload bytes are never collected.
4. Evaluate requested use with the **current** policy clock and reject future decision cutoffs. Separate event/document clock, valid/effective window, bounded production and consumer availability evidence, and role-specific freshness. Separate synthetic acceptance from actual durable publication.
5. Resolve only the supplied bounded knowledge view. The identity tuple uses namespace, provider family/name, dataset and source-native key. Revision IDs add the native edition within that observation. Encoding v1 is SHA-256 of big-endian lengths and component count with UTF-8 strings and explicit domain/type labels. Numeric canonicalization strips insignificant zeroes. Processing, receipt and retry times are excluded from identity. The assertion includes stable source timing, source definitions and explicit predecessor, not mutable quality or arrival. Digests cannot establish legal retention rights or distributed deduplication.
6. Duplicate assertions collapse in a batch. A reprint supports lineage without being an authoritative successor. A changed/corrected/withdrawn claim must have an explicit same-subject predecessor. Repeated IDs with divergent assertions, unresolvable visible branches and cyclic lineage fail closed. Future successors do not replace the earlier known state. A later-known parent can reconcile an out-of-order child once both are eligible. No branch gains authority from arrival order.

## Permission semantics

A scope is exact, including provider family and ID, dataset, route, artifact or field, environment, purpose, destination, action and policy reference. No wildcard or configuration-only grant exists. Fixture eligibility permits only the synthetic family, in-memory route and destination and fixture purpose. The checks also guard a real family presented with a synthetic-named grant. Acquiring, hashing, retaining, training and publishing are independent operations. The evaluator supports decisions for retention and publication without performing those operations.

The latest known and effective revision of each matching grant wins within that grant identity. Revocation remains in force until a later effective revision expressly supersedes it. An expired latest revision does not revive its predecessor. Same-revision conflicts, untrusted evidence and explicit denial cannot yield permission. Overlapping active restrictions combine conservatively and every condition must be enforceable. A retention operation requires an explicit duration cap and matching requested duration. Grant windows end exclusively. Decisions preserve selected grants, conditions, their validity and evaluation instant. A later operation re-evaluates rather than accepting the prior decision as authorization. 4.1A uses an immutable in-memory snapshot and does not implement policy distribution, durable retention, or legal-policy administration.

## Phase 4.1A-R.1 operation boundary

`Entitlement.Operation.boundary()` is the shared classification for the direct `Eligibility.evaluate` API and the acquisition coordinator. A matching grant authorizes that exact action. The qualified-observation API independently admits only analytics, normalized or historical observation retention, or internal publication. Raw retention belongs at a separately authorized raw-artifact boundary. Acquisition and fingerprint grants cannot enter observation eligibility as substitute use permissions. External publication and redistribution are blocked by the synthetic environment fence. Both the acquisition action and requested use are checked before a coordinator read. Retention and publication decisions remain in-memory policy evaluation. [Operation matrix](../../status/phase-4.1a-r.1.md#entitlement-operation-matrix)

## Native global observation and projected eligibility

The separately versioned global synthetic mapper uses stable native identity for role-independent assertions and publisher editions. It records session and instrument-definition evidence at the native layer. A requested context is evaluated with its own grant and freshness policy after resolving the authoritative edition to the supplied cutoff. Native historical lineage uses knowledge clocks even when a predecessor's stored current-market role can no longer be used. See the [global contract](global-offline-normalization.md#phase-41c0-r1-native-observation-and-context-contracts).

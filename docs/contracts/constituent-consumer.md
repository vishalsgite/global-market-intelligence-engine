# Constituent intelligence consumer contract

`constituent-exchange-v1` defines an immutable, in-process research contract in GMIE. The Java reference is `ConsumerContract`, evaluated by `ConsumerExchange`. This document defines field meanings for prospective Java and non-Java clients. That compatibility is logical. Transport, serialization, authentication and production redistribution require separate review.

## Request

| Fields | Requirement |
| --- | --- |
| `version`, `policyVersion`, `attemptId` | Exact supported versions and a caller-supplied correlation ID. In v1 an unsupported version fails closed. |
| `role`, `purpose`, `index` | `CONSTITUENT_ENGINE`, `HISTORICAL_FEATURE_RESEARCH`, and `NIFTY` are the supported tuple. Consumer identity and entitlement bindings are fixed by the server-side fixture. |
| `targets` | Unique selections containing stable company ID or an exact sector/subsector and taxonomy name and version. A company may additionally require exact eligible alias resolution. A mismatch cannot redirect the request to a different company. |
| `decision`, `effective`, `comparison` | Decision uses a synthetic knowledge cut with valid time equal to decision time and optional ordering position. The inclusive effective interval must end by the requested decision cutoff. Optional comparison uses a strictly earlier decision cutoff and the same effective filter. |
| `horizon` | An existing configured forecast-minute value or research window. Horizon selection conveys an intended research horizon and retains exchange-clock boundaries. |
| `categories`, `coverage` | A nonempty set of company, relationship, sector or explicit cross-domain categories. Set coverage to `BEST_EFFORT` or `COMPLETE_DECLARED_SCOPES`. |
| `consumerKnowledge` | Optional separate cutoff for a qualified receipt witness. It can be at or after decision time. |

A policy limits targets to at most 32 per request. Scopes, monitors, readers, and evidence are separately bounded, declared by the GMIE fixture and unavailable for caller injection. Selected targets and requested categories filter the declared scopes exactly. This exchange does not expand the tracked universe or infer scope from a headline. Valid authority for a company request covers the complete effective interval and the decision. A removal or membership gap may therefore require separate narrower historical queries. Sector retrieval additionally requires a configured eligible membership and classification witness for the exact taxonomy and code. A complete declared fixture cohort represents only that invented cohort.

## Response and result states

The response echoes contract/policy, attempt, purpose, index, decision/comparison/effective scope, horizon, categories and coverage requirement. Optional producer policy and interpreter versions identify evaluated news. Whole-response states are `AVAILABLE`, `INCOMPATIBLE`, `AUTHORIZATION_DENIED` and `SUPPORT_CHANGED`. An available response can contain withheld or degraded items.

Each item carries one exact target, a stable assessment ID, item state, optional authority evidence, events, monitoring coverage, source dispositions, coverage sufficiency, grant references and earliest known grant expiry. Authority records the membership edition, known-at-decision membership for the effective and decision times, qualified classifications, taxonomy edition and optional stable-identity proof. Declared cohort completeness is separate from monitoring completeness. Typed item states also identify excluded targets, missing membership, ambiguous identity, unsupported taxonomy, identity mismatch, unavailable historical or temporal evidence, and denied access.

Each event carries the upstream economic ID, qualified producer assessment ID where available, exact edition links, lifecycle state, novelty, original publication bounds where qualified, and findings. Typed findings carry component, assertion, sentiment, relevance, certainty, materiality, severity, urgency, and optional transmission hypothesis and business segment. Direct company, contextual actor and sector relevance remain separate. Relationship evidence identifies the relevant target by the enclosing item. The actor reference is optional and permission-scoped. Independently supported evidence remains available when another component is degraded. When a reconciled event depends on an unauthorized contributor, its combined interpretation is withheld.

Coverage is per declared category, geographic scope and monitored watch. It can show observed, successful no-news, found-but-withheld, partial, missing, failed, source unavailable, denied, membership unavailable, or conflict. Monitoring intervals are half-open. A failed or unverified monitor supplies no qualified absence evidence. An observed scope does not make an unrelated scope complete. `COMPLETE_DECLARED_SCOPES` requires verified monitored scopes and no unresolved item evidence. `BEST_EFFORT` can mark a result sufficient when it contains qualified independent intelligence despite degraded coverage. Clients should still read each scope and item state. No-news carries zero event entries and absent sentiment. Neutral is a positive qualification of a specific non-directional finding. Results never use numeric zero as a missing-data sentinel.

## Identity, replacement and time

- Use `(target, economicId)` as the economic record key and the exact native edition reference for delivery lineage. Opaque IDs should be preserved without reconstruction. An attributed copy stays attached to its qualified origin and retains its delivery identity.
- The consumer assessment ID identifies the evaluated target, policy, cutoff, horizon, scopes, projected results and supporting grants. A retrieval attempt ID is only for correlation. Repeating the same request and retained evidence reconstructs the same assessment even with a different attempt ID.
- With an explicit comparison cutoff, `previousEconomicId` and `previousNewsAssessmentId` refer to the uniquely qualified comparable producer view. A prior producer assessment is reconstructed with that cutoff and no further comparison. A correction can carry a different producer economic ID when its surviving evidence lacks the earlier canonical proof. Follow the verified predecessor link for replacement while preserving both historical keys. If a comparison is unavailable, use current scoped status and treat the older assertion as unconfirmed. Do not infer an authoritative withdrawal from disappearance, expiry or authorization loss.
- A withdrawal emits an explicit retraction when the comparison view and exact withdrawal remain qualified. Dependent reprints, translations and syndicated copies cannot restore it. Independent corroboration can survive with its own support. A correction that remains uninterpretable can explicitly invalidate the old assessment as an unresolved replacement. Related canonical matches require qualified evidence. Conflicting claims stay visible as conflicts.
- Preserve source occurrence, original and edition publication, provider receipt, first-known, qualification, conservative availability and optional GMIE journal visibility separately. Instants are UTC and include all supported precision. Availability inferred from bounds remains a bound. News age is inherited from the qualified news engine, and monitoring uses its own check cutoff. A backdated payload cannot override a later journal commit.
- Consumer-side availability is optional. It requires a separate, exact fixture witness binding consumer, contract, target, assessment and consumer durable time, with current witness rights and the requested consumer cutoff. GMIE evaluation time, provider time, journal commit and attempt correlation have separate meanings.

## Producer and recipient evidence binding

Before releasing a derived result, GMIE compares the recipient’s qualified read with the producer’s internal evidence binding. Equality includes the native edition, authorized assertion and predecessor fingerprints, qualified role, clock coordinates and ordering, coverage and quality, and committed visibility where present. Publication and monitor markers are included in the assertion fingerprint. Transport-attempt response generation and textual clock-witness labels do not determine equality. The binding is an internal comparison witness. It is absent from the consumer envelope.

A mismatching contributor withholds the reconciled event. An unavailable comparison withholds the comparison-dependent projection. Exact withdrawal and replacement reads are subject to the same rule. A contradictory monitoring marker or a conflicting article used for coverage freshness withholds the affected coverage, leaving complete no-news coverage available when the monitor and supporting scope qualify. Receipt-based reconciliation still uses the existing producer’s historical receipt lookups. Surprise context requires matching independently qualified actual and expectation bindings at their respective cuts.

## Permissions and cross-domain scope

The exchange requires current synthetic recipient access and derivation grants at request, exact target and supporting dataset scope, in addition to the producer’s qualification and permissions. Publisher, distributor, story identity, actor references and any interpreted segment label are omitted when the relevant provenance grant is absent. Findings have no headline, text excerpts, raw URL, credentials or authority catalogue. Grants and evidence references are opaque. Grant expiry is an upper bound on that permission, and the journal may expire or purge evidence earlier. Responses are ephemeral. Always re-evaluate a new request and retain or process the result only within the separately approved rights. There is no retention token, cache lease, wire publisher or durable derived store.

Optional macro, external market, surprise and session references require explicit category requests and permission for both the exchange and underlying source. Named context cells are fixture-allowlisted and must qualify at the same decision. A qualified surprise reference needs separately supported actual and expectation editions. Calendar evidence can identify the relevant session and horizon fit. Context references are request-level and carry no company sentiment, assigned impact or empirical score. Missing or denied context leaves eligible company and sector evidence independently readable.

## Representative logical payloads

The following JSON fragments use invented data and readable placeholder IDs. The full envelope includes the typed fields above. The fragments illustrate language-neutral semantics and do not define a deployed encoding.

```json
{
  "version": "constituent-exchange-v1",
  "policyVersion": "fixture-exchange-policy",
  "attemptId": "research-attempt-7",
  "role": "CONSTITUENT_ENGINE",
  "purpose": "HISTORICAL_FEATURE_RESEARCH",
  "index": "NIFTY",
  "targets": [
    {"target": {"kind": "COMPANY", "company": "invented-aurora"}},
    {"target": {"kind": "SECTOR", "taxonomy": "fixture", "version": "v1", "sector": "energy"}}
  ],
  "decision": {"decisionAt": "2026-01-02T04:15:00Z", "validAt": "2026-01-02T04:15:00Z", "mode": "SYNTHETIC", "use": "KNOWN_CONTEXT"},
  "effective": {"from": "2026-01-02T04:00:00Z", "through": "2026-01-02T04:15:00Z"},
  "horizon": {"kind": "FORECAST", "minutes": 1},
  "categories": ["COMPANY_NEWS", "SECTOR_NEWS"],
  "coverage": "BEST_EFFORT"
}
```

```json
{
  "state": "AVAILABLE",
  "items": [
    {
      "target": {"kind": "COMPANY", "company": "invented-aurora"},
      "assessmentId": "opaque-company-assessment",
      "state": "DEGRADED",
      "coverageSufficient": true,
      "coverage": [{"scope": "opaque-company-monitor", "category": "COMPANY_NEWS", "state": "PARTIAL"}],
      "events": [{"economicId": "opaque-event", "newsAssessmentId": "opaque-news-assessment", "state": "CORRECTION",
                  "previousEconomicId": "opaque-prior-event", "previousNewsAssessmentId": "opaque-prior-assessment",
                  "sentiment": "MIXED", "novelty": "CORRECTION"}]
    },
    {
      "target": {"kind": "SECTOR", "taxonomy": "fixture", "version": "v1", "sector": "energy"},
      "assessmentId": "opaque-sector-assessment",
      "state": "QUALIFIED",
      "coverageSufficient": true,
      "coverage": [{"scope": "opaque-sector-monitor", "category": "SECTOR_NEWS", "state": "NO_QUALIFYING_NEWS"}],
      "events": []
    }
  ]
}
```

Candidate research dimensions include event type, entity-specific sentiment, novelty, assertion status, materiality, coverage, clock age, relationship, horizon and effective membership/classification. Replayed inputs must independently satisfy later research authorization and leakage controls. The constituent engine owns membership and weights, company analytics, index contributions and downstream features. This exchange supplies no forecasts, empirical effect coefficients or calibrated probabilities. [Verification and remaining gates](../status/phase-4.2c.4.md).

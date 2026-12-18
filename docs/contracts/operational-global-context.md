# Operational global context exchange

The default-disabled `operational` profile exposes two read-only HTTPS routes when the operational repository and output are explicitly enabled.

| Audience | GET path |
| --- | --- |
| Service 3 | `/v1/operational/features/global-context` |
| Constituent Intelligence Engine | `/v1/operational/constituents/global-context` |

Clients use an independently provisioned high-entropy bearer credential for their audience and exact route. Requests include one copy of each query parameter.

| Parameter | Meaning |
| --- | --- |
| `schema` | `gmie-operational-global-context-v1` |
| `route` | The exact UUID authorized for the recipient |
| `decision` | ISO 8601 UTC decision instant. The source, committed visibility and applicable evidence must qualify before this cut. |
| `horizon` | A configured forecast horizon in minutes |

This interface releases global context for NIFTY. It carries no standalone company assessment or trading signal. The context state is `QUALIFIED`, `CORRECTED`, `WITHDRAWN`, `CONFLICTING`, `STALE`, `SESSION_CLOSED` or `UNAVAILABLE`. Amount is withheld for stale or closed-session observations. An independently retained as-of observation may still be reconstructible for historical use. Source age uses the provider observation clock. Repeated delivery does not reset it, and there is no implied independently verified close. The other state and evidence fields distinguish these conditions without a numeric substitute. The R.2 schema adds the two withholding states to the v1 response enum. A consumer with the earlier closed enum needs the updated schema to decode those states.

The response preserves the logical and revision IDs, native edition and predecessor when known, provider source and generation times, GMIE receipt, PostgreSQL commit, GMIE visibility, and expiry. Expiry covers evidence, source disclosure and the recipient grant. The envelope's generation instant identifies this response, and the assessment ID identifies its scoped view independently of the HTTP attempt. The consumer records its own receipt. A later correction, withdrawal, conflict or disclosure change can change the assessment identity. No raw evidence, credentials or private rights references are included. Responses request no caching. Revocation and expiry are checked again on the next request.

HTTP 400 denotes a malformed or unsupported request, 401 covers invalid or mismatched audience/route access, 403 requires HTTPS, 429 signals bounded load, and 503 denotes unavailable unexpired output or storage. A qualified historical request can return `UNAVAILABLE` when retained evidence cannot support it.

[Response JSON Schema](schemas/operational-global-context-v1.json) · [Operational feature and constituent exchange](operational-intelligence.md)

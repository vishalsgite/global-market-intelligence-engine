# Operational ingestion and intelligence

Phase 4.1E adds a production-shaped, fixture-only integration inside GMIE. The Spring deployment still starts without provider polling or production evidence storage. An isolated caller explicitly supplies a synthetic acquisition runtime, a GMIE fixture journal, authorized dataset policies and independent fixture authority. Refer to the [acquisition lifecycle](provider-acquisition.md) and [point-in-time rules](../../temporal-model/point-in-time.md).

## Processing and ownership

1. The runtime accepts a response under its existing cancellation lock and offers an opaque handoff carrying the exact route, scope, lifecycle and accepted time. Scheduled and explicit callers use the same dispatch. The scoped plan and transient and derivation permissions are rechecked at processing.
2. Ingestion validates each typed item against its route and independent authority. One processor per product owns the bounded handoff synchronously. Reports distinguish transport acceptance from source qualification, retention, durable evidence, discovery, backpressure and unresolved writes. Callback failure is reported without logging the response.
3. The configured GMIE journal independently evaluates storage, fingerprint, entitlement, revision, retention and replay eligibility. Complete quote polls may advance a source watermark using the journal's atomic checkpoint transaction. Partial responses can commit eligible items individually while keeping polling progress unchanged. A failure before commit rolls back the batch. An uncertain acknowledgment stays pending and journal reopening and committed-visibility recovery determine what is eligible.
4. The assessment boundary uses a shared qualified cut and configured horizon across existing event, surprise, session context and news consumer engines. It carries each engine's evidence editions and missingness into a single internal view. Generation time is separate from source and consumer availability. Historical reconstruction calls the existing pinned reconstruction path and rechecks its retained evidence.

The last handoff check orders cancellation and authorization against durable dispatch. Cancellation that wins before dispatch prevents new work. Work already dispatched to the journal can complete under the journal's grants. Qualified committed evidence and earlier successful coverage survive later cancellation. Only complete, compatible, authorized quote batches can advance durable polling progress.

## Dataset boundaries

- Global quotes require the configured native v2 instrument, units, currency, price basis and applicable qualified market session. Previous-close fields carry no independent close authority.
- Historical candles use a distinct explicit lane. Fixture admission supports the documented daily row when independent authority proves that exact session, interval, completed close and edition. Weekly and monthly rows remain parser-only. Historical payloads do not supply current-market evidence or a contemporaneous first-availability clock.
- RBI, PIB and SEBI feeds return publication-discovery references. The existing structured RBI MPC and MoSPI CPI mappers require independently qualified content and release evidence. The legacy MoSPI reader has no operational route into the current CPI series.
- Bounded Upstox news planning uses current effective NIFTY 50 membership, identity, ISIN and NSE listing. Caller-selected pages are bounded and refreshed on each poll. Each tag, document reference and claimed publication can select a separately attested synthetic publisher edition. A bare tag, title, summary or link remains discovery-only. Sector and non-constituent relationship scope still comes from the accepted authority and news engines.

Diagnostics are bounded and omit raw wire responses, credentials and restricted article text. The last successful request, last qualified item and last observed commit have distinct meanings. The latter is an operator observation. Historical eligibility still depends on the actual journal visibility witness.

## Operational gates

Phase 4.3C reserves the product's processing owner before dispatch for both direct and scheduled calls. A busy lane reports backpressure without issuing another request or accepting a payload it cannot process. Only responses covering the entire configured quote set can move its common checkpoint. Sub-batch observations remain independently qualified, and a source watermark carries no instrument-coverage guarantee.

The supported configuration has one acquisition owner per fixture deployment. Runtime budgets are process-local, and account-wide concurrent polling is unqualified. Scheduled callers explicitly register the bounded lanes and decide when to request another page or retry a pending disposition. This fixture path adds no production profile, consumer connector, publication path, empirical score or durable derived store. See the [dataset readiness and rights checklist](../../data-providers/adapter-readiness.md).

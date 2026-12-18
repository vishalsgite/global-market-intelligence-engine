# Phase 4.4B owner handover

Phase 4.4A-R.1 adds the default-disabled exact Upstox quote route, operational database, credential mount, bounded account quota and an HTTPS global-context projection. Use the [candidate configuration](configuration.md#operational-quote-profile) and [remediation ledger](../status/phase-4.4a-r.1.md). The independent review and owner live authorization gates continue to apply. Service 3 and the Constituent Intelligence Engine remain optional for standalone quote testing. Real-data evaluation and empirical predictive qualification retain separate prerequisites.

**Current activation status is closed.** The Phase 4.4A implementation supplies an isolated verification runtime. Real-provider acquisition requires a separately implemented, independently reviewed operational route and storage boundary. The owner should authorize a specific route and rights envelope after those gates are satisfied. No credentials or accounts are needed for the isolated run.

## Route and rights checklist

The [eight-family inventory](../data-providers/adapter-readiness.md) gives exact documented endpoints, quota and cost evidence, credentials, processing, retention, historical coverage and research restrictions. Its account and lawfulness requirements remain separate from the implementation.

- **Upstox** is the initial candidate for a separately authorized, fixed-key global quote smoke test. Offline quote, supported historical candle and effective constituent news request/parsing paths are prepared. The owner must independently configure an approved Upstox account and create a read-only Analytics Token after authorization. Keep the token in a GMIE-only secret manager or an access-restricted mounted secret consumed by a future approved adapter. Confirm the exact key, API scope, field usage, rate, timestamps, cost and separate required rights for normalized storage and consumer release. Upstox describes the Analytics Token as free and scopes rates per API and user. Verify account-specific charges and permissions directly. [Analytics Token](https://upstox.com/developer/api-documentation/analytics-token/), [rate limits](https://upstox.com/developer/api-documentation/rate-limiting/), [usage policy](https://upstox.com/developer/api-documentation/api-usage-policy/).
- **RBI, PIB and SEBI** remain at the offline publication-discovery boundary. Published feed location or public access supplies no numerical release or consumption grant. Confirm approved automation, retention, source editions and timestamp precision before any proposed feed request.
- **MoSPI** still needs documented current-base headline access, release proof and dataset-specific rights. The legacy documented account/token is insufficient for that production route. **NSDL** still needs a qualified delayed report delivery contract and time/revision evidence. **NSE** requires a licensed delivery agreement for the intended role and exact feed, with public-site automation blocked. **FRED/ALFRED** requires independent permission resolution for the intended series and uses; an API key cannot clear that gate. [FRED terms](https://fred.stlouisfed.org/docs/api/terms_of_use.html), [NSE terms](https://www.nseindia.com/static/nse-terms-of-use).

## Isolated sizing before live qualification

For local verification, start with one acquisition owner and one concurrent feature client, and leave the separate quote and news poll intervals at their defaults. Long historical features under overlapping reads are a measured bottleneck. Do not use the fixture throughput as a production sizing or provider-latency estimate. The [phase measurements](../status/phase-4.4a.md) identify the actual workload and limits.

## Rehearse configuration in Phase 4.4A

Run the `prelive` profile with the [disabled quote draft](configuration.md#controlled-pre-live-configuration-check). A successful rehearsal reports `VALIDATED_DRAFT` and `DISABLED`. The acquisition readiness endpoint remains unavailable. Neither a provider secret nor a shared dependency is required. Closing the implementation and approval gates is a prerequisite for the separate startup sequence below.

## Startup and rollback after approval

1. Qualify a remediated runtime image, isolated real storage, current route rights, operator authorization, per-account acquisition ownership and secret injection. Keep synthetic schemas, data and access credentials separate. Run a no-egress dry start and verify configuration and logs.
2. Approve one configured global quote instrument and a bounded call budget below the documented limits. Verify clock provenance, exact unit/basis, intended key, accepted provider schema and denial behavior. Keep consumer publication and predictive use outside the first smoke test.
3. Start the required GMIE storage and one acquisition owner. Independently qualified MBDC or QFAE context is optional for an isolated global quote test. Service 3 and the Constituent Intelligence Engine are optional consumers. Qualified membership becomes mandatory for constituent news.
4. Compare liveness, operational readiness, actual qualified deliveries, database progress and true coverage. Stop on unexpected destinations, identities, rate-limit behavior, eligibility conflicts, missing critical clocks, unapproved fields, rights expiry, or competing ownership. Disable the owner, revoke credentials where appropriate, preserve allowed audit evidence, and return to the pre-test disabled configuration. Empirical performance remains a separate review.

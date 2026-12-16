# Verification and performance strategy

Phase 4.0A runs Java 21 Maven verify with JUnit context and live embedded HTTP tests. Positive checks cover startup with no provider credentials, active NIFTY, profile and horizon binding, health/readiness, Prometheus and minimal Actuator exposure. Negative checks cover missing shared connection descriptors, unsupported underlying or providers and unsupported/duplicate horizons. Validate Docker build and both default and standalone Compose rendering. Test isolated infrastructure and keep actual service connectivity out of foundation claims. Render Mermaid via a real renderer where available. Verify document links, no unintended repo changes, no credentials and no adapters or trading endpoints. See [execution evidence](../status/phase-4.0a.md).

Future fixtures use explicit expected outcomes, separate provenance, correction scenarios and actual approved payloads with restricted fields removed. Cover unknown clocks, weekend and daylight-saving boundaries, revisions, stale data, duplicate/out-of-order events, contract identity and scope, calendar supersession, mixed evidence, no-impact categories and replay determinism. Integrate against version-pinned disposable Kafka/PostgreSQL to test auth, outage, rebalance, interrupted transactions, idempotency, outbox stability, lost acknowledgements, restore and downstream shadow compatibility. Exercise S3/S5 fallback and S7 replay exclusion using approved consumer contracts. Owner-approved manual authentication is required for live provider tests.

For future performance qualification, first obtain representative rates, payload mix, source delays, useful horizons, downstream timing budgets and resource constraints. Run baseline domestic workloads alongside bounded live-like numerical, release bursts, text parsing and competing replay. Measure per-stage latency distributions and tail, provider-to-eligible lag, queue depth, rejections, catch-up time, CPU, memory/GC, disk and network, plus impact on S1/S2. Distinguish provider delay from GMIE processing and consumer delivery. Include throttling, transient outages and historical recovery. Record workload seed, environment, image and dataset revisions. No business workload benchmark belongs to the skeleton phase.

## 4.0A-R executable evidence

Baseline `mvn clean verify` passed six tests. It exercised embedded HTTP for the local profile and context binding for shared descriptors, plus rejection of missing shared endpoints, unsupported scope, enabled providers and invalid horizons. Three standalone jar probes still exposed profile overlap, mode overrides and malformed descriptor tolerance. The final suite added targeted regression tests for these cases and passed nine. Expected negative-test startup logs report failures of the tested configurations. The Maven build and all test methods succeeded. No skipped test required a reason.

The final embedded server logged completion of graceful shutdown when the test closed the Spring context. The host process health check was run separately and released its loopback port after it was stopped. This covers application lifecycle and ordinary context shutdown. A sustained in-flight drain and an actual Docker stop/SIGTERM test remain unverified. Two Compose renders succeeded. Docker engine runtime checks failed before containers could be inspected or an image built. See the [verification record](../status/phase-4.0a-r.md) for exact dates, console excerpts and evidence file names.


## 4.0A-R.1 isolated runtime evidence

The [closure report](../status/phase-4.0a-r.1.md) records fresh Maven, Compose, container, persistence and security coverage separately. The fixtures use a generated GMIE-only PostgreSQL password and deterministic infrastructure test values. Runtime output and generated files remain ignored. The application has no infrastructure clients. A broker or database pass therefore establishes infrastructure behavior only.

## 4.0B documentation verification

The [phase report](../status/phase-4.0b.md) records the baseline and lightweight documentation checks. The [provider test blueprint](../data-providers/testing.md) reserves actual private fixtures, access checks and measured timing for approved later qualification.

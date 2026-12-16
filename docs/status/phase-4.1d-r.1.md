# Phase 4.1D-R.1 independent review remediation

Review `GMIE-4.1D-IR-001` against `fab6853ab07d9ea1742d47e41787da2cd27d7caa`. The [Phase 4.1D record](phase-4.1d.md) remains the evidence for the previously published implementation. This phase covers Service 4 fixture storage only.

## Reproduction and disposition

| Finding | Executed V1 baseline result | V2 behavior demonstrated by the same test |
|---|---|---|
| P1-01. Complete retention expiry | Journal and checkpoint deadlines both exceeded the independently granted historical retention expiration. | Both persisted deadlines equal the earlier historical grant expiration. Additional coverage tests shorter duration conditions, separate publication authorization, denied expired grants, and no extension or recreation on retry. |
| P1-02. Expired evidence resurrection | After authorized deletion of the original and withdrawal, retry returned `QUALIFIED`. The original became `ELIGIBLE` again and inserted a new row. | Retry is withheld, the old view stays ineligible, and the journal remains empty for the subject. Additional coverage tests concurrent purge and retry, recovery followed by lawful new acquisition, and rejection of restamping receipt time. |
| P1-03. Clock authority | A slow application clock exposed the expired unpurged observation and checkpoint, loaded the outbox, accepted a retry, and prepared an output. | All five actions fail closed against PostgreSQL expiry. Additional coverage tests a fast application clock, expired unpurged dependency, visibility recovery, expired authority during a write, and deferred constraint rollback at commit. |
| P1-04. Cross-category causality | A database-visible conflict at position 11 withheld the earlier eligible view at comparable cutoff position 10. | The earlier view stays eligible. The PostgreSQL matrix checks time before, after and exactly at cutoff, comparable earlier and later positions, an unrelated sequence, missing clocks, absent metadata rights, and identical results after restart. Only the caller's scoped payload is returned. |

The baseline run introduced the four `reviewP1*` methods without storage changes and returned four failures on PostgreSQL 16.16. The same four regressions passed on V2. Existing test assertions were preserved. An intermediate full run found that test cases intentionally left expired rows for another test's global purge. Expired fixture rows are now cleaned between test cases.

## Migration and contract

- V1's Git blob stays `d84223f425fe74ba99556c29f7107b2b1413899d`. Flyway applies V2 separately. A second PostgreSQL fixture provisioned V1, seeded an immutable journal row, and upgraded it. The test verified the V1 checksum, original JSON value and expiry, V2 activation, fail-closed access to V1 evidence, purge, replay rejection and fresh acquisition.
- PostgreSQL `clock_timestamp()` governs physical expiry and deferred commit checks. The authorization clock, source clocks, decision cutoff, and conservative post-commit availability witness stay separate.
- The retention decision uses both independently proved grant expirations and their active duration limits. The fixture keeps an evidence-lifetime internal preparation marker when an independently expired derived output is removed. It has no publication identity or payload.
- A dataset replay floor survives cleanup without expired subject identifiers, hashes or payloads. V1 upgrade with prior evidence allocation or retained checkpoints establishes a fixture-wide replay floor. A new checkpoint after a floor requires fresh polling progress with a bound between the floor and current PostgreSQL time. Ordered and opaque coordinates cannot prove that boundary in this fixture.
- Expiring or unavailable category clock proof causes withholding. Authorized conflict metadata is limited to temporal evidence and excludes the other category's document, business value and source evidence reference.

[Storage contract](../architecture/lld/phase-4.1d-storage.md#phase-41d-r1-retention-and-conflict-boundaries) · [Recovery instructions](../operations/runbook.md#phase-41d-r1-fixture-recovery)

## Verification ledger

| Check | Evidence |
|---|---|
| Baseline reproduction | **4 executed, 4 failed** as described above. `MAVEN_ARGS=-Dtest=FixturePostgresTest#reviewP1*` with the fixture verifier. |
| Final clean schema and regression | **159 passed, zero failed, zero errors, zero skipped**. The clean V1+V2 suite includes all 149 previous tests, including 16 actual PostgreSQL tests. The final clean suite contains **26 PostgreSQL tests**. |
| Populated V1 upgrade | **1 passed**, zero failed, errors or skips. Independent fixture selected with `MAVEN_ARGS=-Dtest=FixtureV1UpgradeIT`. |
| Build command | `mvn -B -ntp -Dgmie.fixture.it=true -o clean verify` via `scripts/verify-phase-4.1d.ps1 -Offline`. |
| Scope checks | Published V1 outside the diff. No dependency or Compose change. The existing Compose file validated without starting services. PostgreSQL was loopback-only with fresh fixture labels, credentials, database, dedicated bridge, and named volume. The exact labeled fixtures were removed. |

Baseline transcript `gmie-41d-r1-before.log`, targeted rerun `gmie-41d-r1-after.log`, final full transcript `gmie-41d-r1-publication-full.log`, and populated upgrade transcript `gmie-41d-r1-publication-upgrade.log` were generated in the host temporary directory. Logs, compiled output and fixture secrets remain outside Git.

## Review handoff

Synthetic fixture authority applies to this phase. Production rights, dynamic policy distribution, deletion compliance, storage or clock rollback during infrastructure restore, provider access and Kafka delivery remain independently gated. An authorized operator may resume fixture polling after a valid floor. Historical catch-up without a trusted fresh source assertion remains withheld. Service 1, Service 2, all other services, and shared infrastructure remained untouched. NIFTY-first scope, disabled providers, and inactive BANKNIFTY were preserved.

Independent Phase 4.1D re-review and separate owner authorization are required before any provider integration.

# Phase 4.1A provider-neutral ingestion foundation

## Review clearance and boundary

The owner supplied independent review reference **GMIE-4.0C-IR-001**, reviewer ChatGPT, for [commit eb51e8d](https://github.com/vishal-gite/global-market-intelligence-engine/commit/eb51e8df32fdce0007a060ce73ebf2e7c0d43d6b). Verdict approved with conditions IR-01 through IR-06. The owner supplied scope authorization and approved publication to the existing repository after making it public. GMIE verified clean local and remote `main` at that commit and verified repository owner and visibility. The prior status reports represent their historical outcomes.

This phase implements in-memory domain rules and inactive Spring configuration/catalog discovery. A synthetic decision proves only its fixture semantics. The app has no synthetic processing bean, provider clients, scheduler, credential acquisition, PostgreSQL journal, Kafka integration, publication or replay. All actual sources remain disabled. NIFTY and forecast horizons are unchanged.

## Implementation and verification trace

| Requirement | Implementation | Automated evidence |
| --- | --- | --- |
| Provider-neutral contracts, registry, source failure (A02–A04, A17–A19, IR-06) | `SourceCatalog.resolve`, `SourceAdapter.Query`, `InMemorySource`, `FoundationSettings.catalog`, `AcquisitionCoordinator.acquire` | `FoundationConfigurationTest` binds inert real metadata and rejects config, unsupported capability and profile/env overrides. Integrated scenarios 05, 09, 10 and 12 test no synthetic escalation and source isolation. |
| Exact scoped, current permission (A05–A06, IR-02) | `Entitlement.evaluate(Request)` scopes operation to provider/dataset, route, artifact/field, environment, purpose, destination, entitlement reference and requested retention. `EvidenceValidator.qualify` and `Eligibility.evaluate` recheck their own operation. | `EntitlementTest` covers unknown, mismatch, expiry, future effective/known time, revocation, conditions, conflicts, trust, retained revisions and concurrent evaluation. Scenarios 05, 06 and 11 cover gates in the flow. Whole-artifact fingerprint cannot proceed on a field-only grant. |
| Clock precision, ordering and eligibility (A07–A10, IR-01) | `TemporalEvidence.Stamp.local`, `TemporalEvidence.at`, `Eligibility.evaluate` | `TemporalEvidenceTest` covers date-only, unknown, bounded, estimated, DST, weekends, future-effective, delayed or revised clocks, exact ties, live witnesses and historical reconstruction. Scenarios 01–04, 07, 08 and 12 test eligible and withheld results. |
| Identity, lineage and provenance (A11–A14, IR-03) | `ObservationIdentity.Scope`, `Observation.RevisionRef` and `Claim`, `EvidenceValidator`, `RevisionRules.evaluate` | `IdentityRevisionTest` verifies independent SHA-256 vector, tuple components, namespaces, exact retry, divergent assertion, editorial revision, correction, reprint, withdrawal, cycle and incompatible/missing predecessor. `SyntheticIngestionTest` tests same-batch retry and conflict. |
| Quality and coverage (A15–A17) | `Observation.Quality`, `Coverage`, validation, `Eligibility.RolePolicy` and bounded diagnostics | `SyntheticIngestionTest` checks multiple simultaneous findings, valid old macro and last close, stale current quote, missing data, provider faults and duplicate handling. `FoundationConfigurationTest` tests bounded metric labels and source absence. |
| Configuration immutability and preserved protection (A20–A21, IR-04) | `GmieProperties` defensive copies, immutable `FoundationSettings`, Spring Bean Validation and existing deployment guard | `FoundationConfigurationTest` mutates input and returned collections and exercises overrides. All nine `GmieApplicationTest` cases retained. |
| Traceability and scope (A22–A27, IR-05) | This record, updated architecture, requirements, configuration, review guidance and roadmap. Prior phase status untouched. | Git path, documentation, staging and publication verification. |

## Synthetic scenarios

| Scenario | Behaviour tested |
| --- | --- |
| 01 | Eligible after the synthetic availability boundary. Evidence tied to the cutoff needs ordered evidence. |
| 02 | Publication precedes the cut, receipt and knowledge arrive later. Withheld. |
| 03 | Older macroeconomic state stays eligible under its background role. |
| 04 | Stale current quote withheld. Explicit historical reference and verified-close roles can carry the eligible earlier record. |
| 05 | Configured fixture with unknown acquisition grant returns unauthorized before reading its unavailable adapter. |
| 06 | Acquisition permitted. A normalization-retention request without its grant is withheld. No data is retained. |
| 07 | Correction becomes visible at the later cut. The earlier original remains eligible. |
| 08 | Date-only availability cannot qualify the minute cut. |
| 09 | Two unavailable fixture sources do not block another healthy fixture. |
| 10 | Real blocked provider activation and adapter substitution are rejected. |
| 11 | An entitlement revoked between operations is denied at the later operation. |
| 12 | Only synthetic evidence is produced. Live and historical-replay publication routes are denied and no actual durability witness exists. |

## Defects and limitations

| ID | Finding and disposition |
| --- | --- |
| D01 / IR-04 | Mutable collection aliases in the reviewed `GmieProperties` could change validation results after construction. Resolved with defensive copies and constructor/accessor regression tests. |
| D02 | During implementation the new starter catalog bean caused five baseline binding failures to surface as wrapped dependency errors. Resolved with lazy construction of the inert catalog, preserving direct existing bind failures and assertions. |
| D03 / IR-03 | Supplying two rows with one claimed identity must not qualify two observations or choose a conflicting first arrival. Covered by bounded same-batch reconciliation and tests. |
| D04 | Initially an arbitrary quote could be relabeled as a verified close. Resolved by requiring an explicit verified-close basis and provenance reference. Scenario 04 rejects the relabeled quote and accepts the qualified fixture close. |
| C01 | Provider and dataset rights, clock quality, historical coverage and any predictive value remain unproven. Synthetic fixtures cannot satisfy these gates. |
| C02 | Trusted evidence allowlist is a constructor boundary. 4.1A has no production policy loader, legal grant verification, retention scheduler, deletion or durable revocation processing. |
| C03 | Revisions resolve against a bounded, caller-supplied in-memory view. No durable deduplication, exactly-once claim, broker publication or durable witness is generated. 4.1D requires migration, storage ownership, cursor and revision design approval and separately qualified consumer availability. |
| C04 | 4.1A independent implementation review pending. A repository URL and review availability do not establish approval. |

## Verification and publication

- `mvn -B -ntp -o verify` completed in 19.607 s, BUILD SUCCESS. **56 executed, 56 passed, 0 failures, 0 errors, 0 skips**. Nine are existing foundation cases and 47 are new. All 12 named synthetic scenarios passed. Evidence is `target/phase-4.1a-maven.log` and the Surefire XML under `target/surefire-reports`.
- `docker compose --env-file NUL -f compose.yaml config --quiet` and the same command with `--profile standalone` passed. No containers were started and infrastructure durability was not requalified.
- `git diff --exit-code HEAD -- pom.xml Dockerfile compose.yaml src/main/resources` confirms Maven dependencies, infrastructure and runtime descriptors are unchanged. Check the exact changed-path allowlist, Markdown links and whitespace, staged credential screen, NIFTY-only environment and no active external provider.
- The regression runner verified loopback application startup and Actuator with provider credentials absent. No authenticated provider, durable availability, historical replay or predictive tests were performed.

The exact immutable publication SHA is reported after GitHub branch verification. This Markdown record is part of that commit and does not embed its own SHA. Service 1, Service 2, other services and shared infrastructure were not changed. No external provider call was executed and no later phase has started.

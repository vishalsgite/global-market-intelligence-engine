# Phase 4.1A-R.1 independent-review remediation

Review **GMIE-4.1A-IR-001**, ChatGPT, identified three P1 defects in [baseline aae9d852](https://github.com/vishal-gite/global-market-intelligence-engine/commit/aae9d85282855c85a5d1f06b7094891182b49ce0). The owner authorized targeted Service 4 remediation. All three were reproduced and corrected locally. The published remediation is for independent re-review. Phase 4.1D has not started.

## Defects and before-and-after evidence

| Finding | Root cause on reviewed baseline | Remediation and executed result |
| --- | --- | --- |
| P1-01 | The optional temporal cutoff list omitted `SOURCE_UPDATE` and other assertion clocks. A source update at T+30 seconds was ignored even with a cutoff at T. | `TemporalEvidence.at` classifies all named fields. Actual and processing clocks, when supplied, pass the cutoff and precision checks. Future schedule metadata remains permitted as context. Before **ELIGIBLE**. After **withheld**, with `FUTURE` for the source-update clock. |
| P1-02 | The coordinator filtered operation classes, but direct `Eligibility.evaluate` tested only the permission and scope of the operation it was given. A valid fingerprint grant could pass the direct use boundary. | Both boundaries now use the classification on `Entitlement.Operation`. The exact grant still applies and cannot substitute for a different action. Before **ELIGIBLE**. After **UNSUPPORTED_OPERATION** for the fingerprint request. |
| P1-03 | Comparable stream offsets were consulted only on timestamp equality. An availability stamp one second before T with offset 11 passed a cut at offset 10 of the same stream. | A comparable offset must be strictly earlier even with an earlier wall clock. A future timestamp cannot be rescued by an earlier offset. Different streams are not compared. Before **ELIGIBLE**. After **ORDER_NOT_BEFORE**. |

The unchanged `IndependentReviewRegressionTest` cases ran on the baseline with zero production edits, then again after the fixes. The baseline run had 3 failures and the fixed run passed all 3. The matrix tests additionally assert concrete cutoff and authorization reasons. See the [complete temporal-field policy](../temporal-model/point-in-time.md#phase-41a-r1-temporal-field-decision-matrix), including schedule-only context, withheld precision, validity, effective windows and old knowledge views under later corrections. Supersession evidence participates in assertion comparison. No durable fingerprint store was migrated.

## Entitlement operation matrix

The policy column assumes exact trusted fixture grants, current validity and enforceable duration conditions where required. No row authorizes production behavior. The use and acquisition columns are exercised independently against every enum value.

| Operation | Scoped fixture policy | Direct or coordinated qualified-observation use | Coordinator read action |
| --- | --- | --- | --- |
| `AUTO_ACQUIRE` | Allow if granted | Reject | Allow if granted |
| `MANUAL_ACQUIRE` | Allow if granted | Reject | Allow if granted |
| `FINGERPRINT` | Allow if granted | Reject | Reject |
| `RAW_RETENTION` | Allow with enforceable retention cap | Reject | Reject |
| `NORMALIZED_RETENTION` | Allow with enforceable retention cap | Allow if granted | Reject |
| `HISTORICAL_RETENTION` | Allow with enforceable retention cap | Allow if granted | Reject |
| `DERIVE` | Allow if granted | Allow if granted | Reject |
| `FEATURE` | Allow if granted | Allow if granted | Reject |
| `TRAIN` | Allow if granted | Allow if granted | Reject |
| `INTERNAL_PUBLISH` | Allow if granted in memory | Allow if granted | Reject |
| `EXTERNAL_PUBLISH` | Blocked by synthetic fence | Reject | Reject |
| `REDISTRIBUTE` | Blocked by synthetic fence | Reject | Reject |
| `RESEARCH` | Allow if granted | Allow if granted | Reject |

An allowed use remains a policy and eligibility decision. It does not retain, train on or publish the observation. Acquisition and fingerprint grants alone were also tested against the seven applicable use operations and denied in all cases.

## Causal-ordering matrix

| Time relative to cut | Offset evidence | Result |
| --- | --- | --- |
| Earlier | Earlier on same stream | Eligible |
| Earlier | Equal on same stream | `ORDER_NOT_BEFORE` |
| Earlier | Later on same stream | `ORDER_NOT_BEFORE` |
| Equal | Earlier on same stream | Eligible |
| Equal | Equal on same stream | `ORDER_UNPROVEN` |
| Equal | Later on same stream | `ORDER_UNPROVEN` |
| Future | Earlier on same stream | `FUTURE` |
| Earlier | Evidence or cutoff position missing | Eligible by time bound |
| Equal | Evidence or cutoff position missing | `ORDER_UNPROVEN` |
| Earlier | Unrelated stream | Eligible by time bound |
| Equal | Unrelated stream | `ORDER_UNPROVEN` |

Thirteen parameterized cases test both the clock check and the complete temporal view. Separate tests reject contradictions between witnesses in a comparable stream and permit unrelated offsets to remain incomparable.

## Regression and review scope

- Before and after command: `mvn -B -ntp -o -Dtest=IndependentReviewRegressionTest test`. The expected baseline failure and passing rerun were captured separately in `target/phase-4.1a-r.1-before.log` and `target/phase-4.1a-r.1-after.log`.
- `mvn -B -ntp -o verify` reported **BUILD SUCCESS**, 20.339 seconds, **128 run, 128 passed, 0 failures, 0 errors, 0 skipped**. This includes all 56 original cases, the three exact reproductions, 33 operation matrix cases and 36 temporal remediation cases. Maven log: `target/phase-4.1a-r.1-verify.log`. Per-case execution is recorded in `target/surefire-reports`.
- Compose default and standalone configuration validation, runtime scope and unchanged dependency checks, documentation-link checks and staged-path/credential checks are separate from the regression suite. No Docker resources were started or changed.

All 12 original synthetic scenarios passed unchanged. The [4.1A report](phase-4.1a.md#synthetic-scenarios) describes their original assertions. The remediation keeps NIFTY scope, all real providers disabled, and no provider calls, credentials, persistence, migrations, outbox, Kafka integration or impact logic. Services 1–3, other services and shared infrastructure were left untouched. [Future storage requirements](../architecture/lld/persistence.md#requirements-for-41d-evidence-storage-and-reconciliation) are limited to design preparation.

The publication handoff records the exact final Git SHA. Independent acceptance of this remediation, storage ownership and migration authorization, a cursor and revision contract, and isolated durability/consumer-availability verification remain prerequisites for 4.1D.

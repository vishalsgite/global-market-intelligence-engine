# High-level design

The only current executable path is Spring Boot startup, property binding and Actuator. The diagram shows proposed runtime paths. All platform messages require contract verification. S1 and S2 must progress during provider or GMIE failures. S5 remains on its feature path through S3 with a separately qualified domestic-only mode. S8 feedback goes through an approval process with no synchronous dependency.

```mermaid
flowchart LR
    Ext["Eight approved source families"] --> S4["S4 GMIE"]
    S1["S1 Domestic data"] -->|Scoped summaries or references| S4
    S2["S2 Quantitative analytics"] -->|Scoped reaction context| S4
    S1 --> S3["S3 Feature engineering"]
    S2 --> S3
    S4 -->|Qualified intelligence| S3
    S3 --> S5["S5 Prediction"]
    S5 --> S6["S6 Strategy"]
    S4 -->|Urgent external evidence| S7["S7 Independent risk"]
    S4 -->|Evidence and lineage| S8["S8 Evaluation and learning"]
    S8 -.->|Offline evaluation| Review["Controlled qualification"]
```

| Proposed lane | Input and processing | Isolation and failure behavior |
| --- | --- | --- |
| Numerical | Approved instrument master and external observations, identity and quote validation, session alignment, freshness and shock candidate assessment | Bounded I/O per source and batch size. Retain source cadence and evidence. Degrade per instrument or provider with no synchronous domestic dependency. |
| Scheduled events | Versioned calendars, policy notices, economic releases and amendments, expectation joins, first and revised observation mapping | Separate calendar and release records. Budget polling near approved releases within quotas. Treat missed releases and delayed access explicitly. |
| Text | Approved feeds, filings and reported news, evidence capture, document identity, classification and conflict resolution | Separate worker budget with bounded decompression and document parsing. Allow later isolated Python or ONNX evaluation only after a decision on cost, rights, accuracy and latency. No synchronous LLM dependency. |
| Historical replay | Rights-approved archive and pinned domestic/quantitative reference snapshots, deterministic time simulation and assessment | Separate namespace, storage access, worker pools, quotas and output permissions. Never use live risk publisher credentials or downstream production channels. |

Future flow is acquisition to source validation, quarantine or immutable evidence, then normalized observations and events, context joins, versioned assessments, qualification check and durable outbox. Source-health and audit signals report missingness independently. Use PostgreSQL for transactional evidence metadata, revisions and outbox. Consider TimescaleDB only for measured time-series needs and Flyway for GMIE-owned additive migrations. Use Parquet for rights-approved research archives and reuse available Iceberg/object storage only after namespace, permissions, source licensing and immutable snapshot access are qualified.

Standalone mode uses an isolated Kafka broker and PostgreSQL instance with a private bridge and persistent named volumes. Shared mode uses externalized references and starts no broker or database. Both app profiles currently bind descriptors only. Future shared deployment needs GMIE-specific role and schema/database, Kafka namespace, consumer groups, identities and quotas with separate live/replay permissions. Apply capacity and provider budgets at configuration boundaries. Avoid additional services until a measured need exists.

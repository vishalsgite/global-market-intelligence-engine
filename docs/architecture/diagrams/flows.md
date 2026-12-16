# Proposed architecture and sequence diagrams

As of 4.0C, only foundation startup/configuration/Actuator is implemented in GMIE. Every integration arrow below is proposed and gated. Research evidence links in the documentation are separate from production provider routes.

## 1. Zerored platform context

```mermaid
flowchart LR
  S1["S1 MBDC"]
  S2["S2 QFAE"]
  S3["S3 Features and datasets"]
  S4["S4 GMIE proposed"]
  S5["S5 Forecasting"]
  S6["S6 Strategy"]
  S7["S7 Risk"]
  S8["S8 Evaluation"]
  S1 --> S2
  S1 --> S3
  S2 --> S3
  S1 -. Scoped authority .-> S4
  S2 -. Optional released summaries .-> S4
  G["Eight source families gated"] -. Approved route only .-> S4
  S4 -. Eligible revisions .-> S3
  S3 --> S5
  S5 --> S6
  S4 -. Separately approved risk evidence .-> S7
  S4 -. Approved lineage .-> S8
  S5 --> S8
```

## 2. GMIE module architecture

```mermaid
flowchart LR
  P["Registry and purpose grants"] --> A["Source coordination"]
  A --> J["Evidence journal and qualification"]
  J --> N["Normalization"]
  N --> X["Continuous state"]
  N --> E["Event identity and lifecycle"]
  E --> I["Relevance surprise and assessment"]
  X --> I
  X --> Q["Publication policy"]
  I --> Q
  Q --> O["Transactional outbox"]
  J -. Permitted pinned view .-> H["Historical research"]
  J --> M["Coverage and operations"]
  O --> M
```

## 3. External provider ingestion

```mermaid
sequenceDiagram
  participant A as Coordinator
  participant P as Access policy
  participant X as Qualified source
  participant J as Evidence journal
  A->>P: Resolve route purpose and time
  alt Approved source and budget
    P-->>A: Scoped decision
    A->>X: Bounded read
    X-->>A: Candidate envelope
    A->>J: Admit allowed evidence with clock and checkpoint
    J-->>A: Durable result or typed rejection
  else Capability unavailable
    P-->>A: Typed denial
    A->>J: Coverage reason only when permitted
  end
```

## 4. Continuous market state

```mermaid
flowchart LR
  A["Eligible external fact revision"] --> B["Resolve instrument role and native session"]
  C["Approved S1 calendar"] --> B
  B --> D{"Quality and age fit role?"}
  D -->|Yes| E["Append context cell with original clock"]
  D -->|No| F["Withhold value or qualify older reference role"]
  E --> G["Cut manifest of independent cell revisions"]
  F --> G
```

## 5. External event lifecycle

```mermaid
stateDiagram-v2
  [*] --> Scheduled
  [*] --> Observed
  Scheduled --> Observed: Evidenced release receipt
  Scheduled --> Superseded: Calendar change
  Observed --> Qualified: Validate evidence and rights
  Observed --> Quarantined: Unresolved invalidity
  Qualified --> Assessed: Eligible parents
  Qualified --> Restricted: Insufficient context
  Restricted --> Assessed: New eligible evidence
  Assessed --> Superseded: Later revision
  Assessed --> Withdrawn: Authoritative retraction
  Assessed --> Expired: Use policy expires
```

## 6. Event identity and revision

```mermaid
flowchart LR
  A["Observation ID"] --> R["Immutable observation revision"]
  D["Document ID and edition"] --> R
  R --> M{"Same claim or substantive change?"}
  M -->|Repeat| L["Add lineage link"]
  M -->|New or revision| E["Append canonical event revision"]
  M -->|Uncertain| C["Keep competing candidates"]
  L --> E
  C --> Q["Review or abstain"]
  E --> P["Assessment and publication IDs"]
```

## 7. Point-in-time eligibility

```mermaid
flowchart LR
  A["Clock evidence interval and precision"] --> B{"Bound proven for intended role?"}
  B -->|Yes| C["Latest required parent knowledge and policy boundary"]
  C --> D["Durable materialization and observed consumer availability"]
  D --> E{"No later than cut and valid at market as-of?"}
  E -->|Yes| F["Eligible immutable version"]
  E -->|No| G["Typed ineligibility"]
  B -->|No| G
```

## 8. Domestic authority boundaries

```mermaid
flowchart LR
  A["S1 verified observations calendar and corrections"] --> P["Scope and temporal filter"]
  B["S2 released authorized summary if available"] --> P
  C["Private S2 outputs"] --> X["Access denied"]
  P --> R["Independent GMIE context reference"]
  S["External source lane"] --> E["GMIE assessment"]
  R -. Optional context .-> E
```

## 9. Publication to S3

```mermaid
sequenceDiagram
  participant G as GMIE qualification
  participant D as PostgreSQL
  participant R as Outbox relay
  participant K as Kafka
  participant F as S3 approved consumer
  G->>D: Commit revision and outbox
  R->>D: Read committed authorized record
  R->>K: Send stable publication ID and revision lineage
  K-->>R: Broker acknowledgment
  K-->>F: At-least-once delivery
  F->>F: Record durable receipt dedupe and validate parent cut
  R->>D: Record permitted delivery evidence
```

## 10. Live versus historical

```mermaid
flowchart LR
  L["Live authorized observation"] --> J["Live journal and context"]
  J --> O["Live outbox with ACL"]
  H["Licensed pinned archive"] --> V["Historical virtual clock"]
  V --> R["Replay and research manifest"]
  R --> S["Separate research results"]
  S -. Approval evidence only .-> P["Owner and S8 review"]
```

## 11. Degradation

```mermaid
flowchart LR
  A["Provider worker or dependency failure"] --> B{"Failure class"}
  B -->|Transient| C["Bounded retry backoff and scoped gap"]
  B -->|Rights or auth| D["Suspend scoped access"]
  B -->|Schema or clock| E["Quarantine typed evidence"]
  C --> F["Coverage revision and retained last eligible clock"]
  D --> F
  E --> F
  F -. Missingness .-> S["S3 and qualified S5 fallback"]
```

## 12. Historical study and validation

```mermaid
flowchart LR
  A["Preregister hypothesis and eligible data"] --> B["Freeze calendars revisions and clocks"]
  B --> C["Define clusters matched windows and placebos"]
  C --> D["Walk forward with purge and embargo"]
  D --> E["Paired domestic and augmented scores"]
  E --> F["Uncertainty coverage and stability"]
  F --> G["Independent evaluation and promotion decision"]
```

## 13. Licensing and data entitlement

```mermaid
flowchart LR
  A["Dataset artifact route and purpose"] --> B{"Current document and grant cover action?"}
  B -->|No| N["Deny and record allowed reason"]
  B -->|Yes| C["Check action scope term destination and allowlist"]
  C --> D{"Acquisition or storage or use authorized?"}
  D -->|No| N
  D -->|Yes| E["Constrain fields TTL roles and transfer"]
  E --> F["Recheck at storage assessment replay and send"]
```

## 14. Scheduled and unscheduled evidence

```mermaid
flowchart LR
  C["Versioned release calendar"] --> P["Scheduled preparation and optional expectations"]
  A["Observed release or unscheduled evidence"] --> E["Qualify original facts and clocks"]
  P --> M["Match family authority and stage"]
  E --> M
  M --> S{"Actual and pre-event expectation eligible?"}
  S -->|Yes| X["Matched surprise candidate"]
  S -->|Actual only| Y["Release facts with unknown surprise"]
  S -->|Insufficient actual timing| Z["Withhold release-driven values"]
```

## 15. Forecast horizon and persistence

```mermaid
flowchart LR
  O["Earlier observation or event known"] --> C["Eligible information at decision cut"]
  A["Provider refresh and lookback"] -. Govern evidence role .-> C
  C --> H["Future target horizon"]
  C --> P["Conditional impact persistence hypothesis"]
  L["Later eligible response"] --> N["Later assessment revision"]
  N --> P
  H --> F["Configured 1 3 5 10 15 or 25 minutes"]
```

## 16. Deployment and configuration

```mermaid
flowchart LR
  P["Owner approved versioned policies"] --> A["One GMIE Spring Boot service"]
  K["Scoped runtime secret references"] --> A
  A -. Standalone profile .-> L["Isolated development Kafka and PostgreSQL"]
  A -. Shared profile if approved .-> S["GMIE namespaces and ACLs"]
  P --> R["Independent historical job profile"]
  R --> H["Pinned licensed archive and separate outputs"]
  D["Current foundation only"] -. Future authorization .-> A
```

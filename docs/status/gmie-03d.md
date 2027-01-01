# GMIE-03D capacity and latency

2027-01-01 · Offline qualification · [03C recovery](gmie-03c.md) · [Requirements](../requirements/gmie-01.md) · [Operator procedure](../operations/runbook.md)

**Hold production activation.** Capacity objectives are proposals. The tests use invented records, temporary credentials and private loopback endpoints. There is no measured live arrival distribution, production service level, validated predictive utility or authorization to collect data.

**Decision.** The [sustained control](#sustained-2s-control) reconciled 3,600 unique fresh ticks at 2/s across 30 minutes. Its p95 through observed proof was 143.603 ms. The 5/s runs failed for different reasons. At 25/s the release improved the number of proofs visible by six seconds from 80–81 to 105–141 out of 150. At 50/s, 140 of 300 remained without observed proof at six seconds. [Target decisions](#target-decisions-and-next-work) keep rate and deadline acceptance open. The [verification ledger](#verification-and-reproduction) and [separate selector accounting](#separate-selector-accounting) distinguish regression results from failed workloads.

## Demand and useful completion

GMIE and origin/main started at [8cd0037](https://github.com/vishalsgite/global-market-intelligence-engine/commit/8cd00376413ac232e23516d92b95f57e0fb7261a). Read-only sources below were pinned to their published main revisions. No upstream execution.

| Work | Evidence and planning units | Required distinction |
| --- | --- | --- |
| Transport | [S1 topics](https://github.com/vishalsgite/Market-Broker-Data-Cluster/blob/6bc1fb9537c72c5a9665abd0a3ebd56eb7ed47cb/docs/06-api-contracts/KAFKA_TOPICS_REFERENCE.md) and [publisher](https://github.com/vishalsgite/Market-Broker-Data-Cluster/blob/6bc1fb9537c72c5a9665abd0a3ebd56eb7ed47cb/src/main/java/com/marketdata/publishing/service/MarketDataPublishingServiceImpl.java) use canonical keys with a token fallback. Measure all records on explicitly assigned partitions, including unrelated keys. Actual partitions and production volumes are unavailable. | Default demand is zero. A token fallback supplies no canonical GMIE authority. Unknown keys block. An approved exclusion retains a cursor disposition only. A replay needs delivery accounting and cannot add another observation. |
| Economics | Exercised accepted-live ticks for NIFTY 50 spot and contextual India VIX. If both also get 1, 5 and 15 minute bars, 2 × (1 + 1/5 + 1/15) / 60 = 0.0422 bars/s on average with up to six simultaneous closes before delay. | No inference of tick, duplicate or correction frequency from bar cadence. Derivatives in platform scope confer no new reader grants. BANKNIFTY stays inactive. Final and corrected bars carry `UNVERIFIED_V1`. They require S1 historical qualification before analysis. |
| Other acquisition | [03A workload evidence](gmie-03a.md) gives conditional quote demand of one call per active individually polled route every 10 s. 32 always active would need 5,760 calls per half-hour, above the previously reviewed 2,000 ceiling. Synthetic discovery rotates 50 approved keys in batches of 20/20/10. | Count successful transport checks by cycle. Empty responses establish no news completeness. Macro releases and revisions are event driven. No provider, entitlement, trading or finance model activated. |
| History and serving | [S3 contracts](https://github.com/vishalsgite/feature-engineering/blob/9a1c90cee241f92a82e0e03fce9583ee37050ecd/app/ingestion/contracts.py) and [settings](https://github.com/vishalsgite/feature-engineering/blob/9a1c90cee241f92a82e0e03fce9583ee37050ecd/app/config/settings.py) describe candle ingestion and freshness. No active S4 request frequency established. | A horizon or maximum age does not specify polling demand. Budget for the time left before the decision, rights expiry and freshness cut, including downstream durable receipt. Preserve unavailable history. Future ML has no current inference obligation. |

For each partition measure accepted originals, amendments, extra deliveries, exclusions and unresolved records separately. Sum their rates for transport. Include query, witness and maintenance contention in measured effective service. Even when average service μ exceeds input λ, a burst B at constant continuing input needs at least B / (μ − λ) seconds to clear under those assumptions. If μ ≤ λ a steady backlog cannot drain. Prove headroom against an authorized peak trace and the actual cutoffs before sizing a deployment.

## Measurement protocol

Windows 11 shared development machine, Oracle JDK 21.0.9, Maven 3.9.12, Boot 4.1.3, native Kafka 4.3.2, PostgreSQL 16.16, pgJDBC 42.7.14, HikariCP 7.0.2 and Flyway 12.4.0. Two CPUs per dependency, 384 MiB PostgreSQL and 850 MiB Kafka for ordinary reader fixtures. Fresh isolated projects, synchronous durability and commit tracking, SASL over TLS to Kafka. Local PostgreSQL driver traffic does not establish deployment TLS latency. Preflight showed about 45 GB free disk, a busy 16 GB host and variable physical memory headroom. Run heavy jobs serially. Do not alter host settings.

- [Rate selector](../../src/test/java/com/zerored/gmie/acquisition/MbdcRateIT.java) runs the packaged reader in a separate process with 112 MiB heap, Serial GC and two visible CPUs. No test endpoint in the application. One explicit assignment, 200 ms poll, 8 records per turn, 3 s work limit, 5 s fixture lease, 1 s renewal. These are stress settings. Keep deployment activation disabled.
- [Open-loop controller](../../src/test/java/com/zerored/gmie/acquisition/MbdcFreshCapacityIT.java) prebuilds deterministic distinct event, frame and ingress coordinates. It replays historical synthetic exchange timestamps at a chosen transport pace. A single controller monotonic clock covers scheduled send, dispatch, producer callback, visible delivery or exclusion and the first observation of committed proof. No subtraction of JVM clock origins. The observer queries the unresolved suffix with a 12 ms pause between passes. Detection delay includes SQL, scheduling and sampling. Peak backlog is sampled. An earlier proof on a duplicate and a metadata-only exclusion create no new witness.
- [Ledger](../../src/test/java/com/zerored/gmie/acquisition/LatencyLedger.java) uses nearest ranks, suppresses percentiles with fewer than one expected item in either tail and includes ties at the upper endpoint. Low counts give descriptive samples only. Latency is scheduled offer through observed settlement unless specified. Commit denotes the first external observation of the durable delivery or exclusion in the position transaction. Proof lag uses two PostgreSQL transaction timestamps. Neither endpoint proves consumer availability. Real source publication delays, analytical eligibility and S3 delivery are unmeasured.
- Warm 30 fresh ticks at 5/s. Each profiled ramp starts at 2/s for six seconds then 10/s for twelve seconds. Later rungs use six seconds up to 1,000 records. End an increasing ramp when more than one fifth remain at the offer deadline, wait for reconciliation before any new load and fail an unresolved window after 60 s. A drain cannot turn a deadline miss into a hit. The separate 100 duplicates and 100 exclusions at 10/s do not enter fresh rates.
- [JFR recorder](../../src/test/java/com/zerored/gmie/acquisition/ReaderProfile.java) uses a [bounded Java 21 recording](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.jfr/jdk/jfr/Recording.html) and fixed labels without payloads. Counts can straddle capture boundaries. JDBC spans from statement preparation return to the next prepare or connection return include binding, server, network, commit where applicable and client work. Stage totals overlap. Distinguish creating JDBC objects from [driver server preparation](https://jdbc.postgresql.org/documentation/server-prepare/). Server selection timings use [EXPLAIN ANALYZE](https://www.postgresql.org/docs/16/using-explain.html) with buffers and node timings disabled. They exclude transport and insert cost. [Statistics](https://www.postgresql.org/docs/16/monitoring-stats.html) and WAL belong to the isolated cluster.

## Controls and bottlenecks

The original [03B controller](gmie-03b.md) on unchanged V18 (packaged SHA-256 `4352eb065fe1fd6fc87dc15acb1f8233587aa8310d665c33b320f95d59d116be`) completed 6/6, 30/30, 59/60, 84/90 and 81/120 by the end at 1, 5, 10, 15 and 20/s. At 20/s peak 40, drain 2.267 s, maximum 2.317 s. All 316 including warm-up eventually settled. The safety stop applied. Host load and controller overhead differ from the earlier 03B environment. No attribution to V18 from that comparison.

For the matched controller, V18 used unchanged application classes with test-only JFR and sampling. 482 offers after warm-up comprised 282 fresh, 100 copies and 100 exclusions. The calls below come from the authenticated reader. The observer has its own session.

| V18 measured stage | First control | Second control |
| --- | ---: | ---: |
| Polls / seeks / fetched including repeats | 178 / 178 / 670 | 262 / 263 / 599 |
| Completion count per poll | 2.71 | 1.84 |
| Beginning and end pairs · total seconds | 178 · 6.94 | 263 · 7.53 |
| Metadata checks (cluster and topic) · seconds | 1,291 · 13.04 | 1,473 · 11.98 |
| JDBC borrows / prepare calls | 1,925 / 3,850 | 2,178 / 4,356 |
| Checkout / identity / prepare seconds | 0.085 / 7.29 / 0.100 | 0.125 / 6.64 / 0.116 |
| Decision / decode seconds | 4.38 / 0.432 | 2.97 / 0.428 |
| Owned admission calls · seconds | 382 · 10.65 | 382 · 9.49 |
| Exclusion calls · seconds | 100 · 3.27 | 100 · 1.82 |
| Witness calls · seconds | 560 · 6.53 | 645 · 7.03 |
| Lease calls · seconds | 45 · 0.524 | 44 · 0.494 |
| GC pauses · seconds | 8 · 0.358 | 9 · 0.316 |

The poll and seek count can differ by one at recording boundaries. The instrumented admission path includes identity verification separately, binder work, transactional authorization, lineage, evidence, delivery, position, owner recheck and autocommit. Even the 24.85–27.87 ms average admission span alone across originals and copies implies a serial upper estimate of 36–40/s at those costs before other work. At 200/s the entire one-slot service budget would be 5 ms. Neither adding partitions nor adding connections by itself demonstrates that rate. A shared stream takes an evidence stream row lock during included writes. Checkout, object preparation and decoding do not explain most of the baseline cost.

## Reader changes and safety case

| Finding | Reproduction and impact | Disposition |
| --- | --- | --- |
| 03D-01 P1 · excess preflight traffic | The V18 poll borrowed independently for position and approval on every turn. Even an empty turn re-sought the same offset. More records were fetched than completed. | [Journal](../../src/main/java/com/zerored/gmie/storage/OperationalEvidenceJournal.java) calls the same V14 position and V16 plan functions in a single read-only statement after installation verification. No cached permission. The plan at acquisition and V15 locked edition checks at every mutation remain. |
| 03D-02 P1 · serial work | Each tick including a copy made a separate post-commit witness call in addition to the startup or poll sweep. The follow-up transaction costs real time. | [Reader](../../src/main/java/com/zerored/gmie/integration/MbdcBrokerInput.java) groups the supervised tick prefix already in hand. No timer waits to fill a batch. Each source offset still has its own transaction. The first tick may wait longer for visibility. Compare proof delay and total response separately. |
| 03D-03 P1 · unrelated pending work | At 100,000 other pending keys, V18 visited every key even for the one authorized observation. A limit on the result failed to bound internal work. | [V19](../../src/main/resources/db/gmie-operational/V19__mbdc_pending_subscription.sql) changes the selector only. Results below include competing query shapes and the costs of a dense backlog. |
| 03D-04 P1 · diagnostic coverage | A last-in-window count hid delayed earlier records and the seven old buckets merged all sub-50 ms results. | Keep the earlier output and assertions. Add bounded controller distributions, observed delivery and proof counts, JVM sampling and isolated concurrent populations. Verify exact boundaries and out-of-order clock rejection. |

The [Kafka client](https://kafka.apache.org/43/javadoc/org/apache/kafka/clients/consumer/KafkaConsumer.html) advances local position on fetch. GMIE explicitly assigns, validates the installed source, cluster, topic UUID, partition, complete prefix and retained range for each turn. The continuation hint survives only a fully consumed poll ending at the expected position. It must match both the next PostgreSQL preflight and the current client position. Otherwise seek from the database. Keep [Admin](https://kafka.apache.org/43/javadoc/org/apache/kafka/clients/admin/Admin.html) checks before decode and immediately before the supervised write. There is no atomic Kafka and PostgreSQL identity check. Immutable-topic placement remains mandatory.

The first failing obligation stops progress at that offset. A valid prefix, including copies and approved exclusions, survives. The reader captures receipt separately at each processing attempt. It does not backdate an unread suffix to poll or source time. Current source, interval, instrument, scope and permission are checked per record. [Read committed](https://www.postgresql.org/docs/16/transaction-iso.html) preflight cannot protect a later transaction. V15 still locks the subscription, scopes, included evidence stream and permission. V16 checks ownership around durable mutations. V18 checks active recovery status. A lost acknowledgment requires a new authoritative position and sweep. Unprocessed broker offsets and committed but unconfirmed evidence remain distinct obligations.

A supervised tick turn is limited by the configured count, at most 16 fetched records and the work limit checked between records. Processing in progress can run past the latter. There is no multi-offset database commit. The owner witnesses after the committed tick prefix, including before returning a blocked outcome. Failure, cancellation or fencing can leave pending keys. The next authorized owner sweeps before polling. Visibility uses real subsequent proof and never the poll start. Candle and correction routes preserve immediate predecessor witnessing. Explicit exclusions have no financial payload. No MBDC withdrawal wire type is introduced. Separate normalized history tests cover withdrawals. No cache, new service, pool expansion or relaxation of identity, rights, topic or durability checks.

## V19 database evidence

[MbdcPendingIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcPendingIT.java) creates V18, admits an unwitnessed tick and migrates in place with its live lease and checkpoint. Another subscription then contributes synthetic cardinality rows in the same stream. Those rows contain no market payload and are never served. Each size adds one eligible tick for the small subscription. The V18 control used the same distribution and the original function. Times in ms are single observations per cell under variable host pressure. Use the plan and result identities as well as elapsed time.

| Other pending | V18 selection / one / empty | V19 selection / one / empty |
| ---: | ---: | ---: |
| 0 | 5.211 / 20.213 / 13.693 | 2.257 / 13.717 / 8.371 |
| 1,000 | 5.820 / 21.490 / 21.883 | 0.941 / 11.840 / 12.434 |
| 10,000 | 106.018 / 122.007 / 91.990 | 0.861 / 12.933 / 9.670 |
| 50,000 | 609.616 / 496.179 / 391.848 | 0.848 / 13.468 / 8.520 |
| 100,000 | 1,760.239 / 1,843.706 / 1,066.320 | 1.416 / 12.975 / 11.831 |

- V18 executed 100,001 correlated probes with 803,058 shared buffer hits in the last sparse plan. V19 filters by delivery membership before testing evidence and retains the independent current scope check. The same population required five delivery primary-key results, five pending primary-key probes and 48 total hits. No new index. Multiple copies cannot multiply selected keys. Empty work or no active included scope exits after a second owner assertion.
- Dense control on the same database used `mbdc_pending_order` and `mbdc_delivery_revision`. It examined 768 keys to confirm exactly revisions 512–767 after an expired prefix. 9,764 hits, 10.648 ms, no physical reads or temp spill reported in that plan. Revoked scope returned zero in 8.900 ms versus 1,104.567 ms with V18. Two bounded expiry purges removed 512 in 800.659 ms. Pending vacuum and analyze took 70.924 ms. Cascade counts and unchanged next offset were checked. Purged deliveries constrain recoverability under the [03C strict recovery rule](gmie-03c.md).
- Rejected forms included a volatile correlated prefilter (238.295 ms sparse), a scope prejoin with an early sort (3,409.639 ms dense, 10,392 KiB external merge) and delivery membership with the same ordering barrier (190.197 ms dense, same spill). Let the optimizer choose membership join order and apply the ordered limit at the final eligible result. Avoid a second persisted routing map. A small result still cannot bound arbitrary runs of expired, unavailable, mixed-scope or unproved keys. Plans depend on statistics, distribution and reuse. Explain the deployed distribution before relying on the measurements.
- No table rewrite, pending-key reconstruction, lease reset or grant changes. V1–V18 remain intact. The [recovery script](../../scripts/operational-recovery.sql) recognizes V19 with the V18 prerequisite, retains schema history in the trusted comparison and rejects newer versions. If rollout regresses, stop the reader, retain its position and worklist and use a reviewed forward correction. Never remove migration history or restore an older cursor.

A second [populated upgrade](../../src/test/java/com/zerored/gmie/acquisition/MbdcWitnessGrowthIT.java) compared V17 and current on a 100,000-key settled stream with 2,048 more outstanding. The V17 empty-call medians at 0 / 1k / 10k / 50k / 100k were 7.570 / 7.770 / 15.011 / 40.512 / 166.321 ms. Migration through V19 took 917 ms. The first V19 batch read 256 keys in order (4,804 shared hits, 8.822 ms selection). Eight calls of 256 drained all 2,048 in a summed 473.621 ms, range 47.710–95.194 ms. Drained selection 0.219 ms, median complete call 9.829 ms over 11 trials, maximum 14.721 ms. One new tail entry selected in 1.072 ms. Database-wide temp use across the entire V17 and upgrade exercise was 26 files and 160,173,650 bytes. It cannot be attributed to the V19 selector alone. Pending physical allocation at the end was 811,008 bytes. Actual retained tick storage is assessed separately.

## Reader experiments

The first reader change combined plan and cursor validation and conditional seek with the initial prefilter, retaining confirmation per tick. It sought 15 times in 347 polls and settled 93/150 by the 25/s deadline, draining 3.377 s later. A subsequent experimental build grouped ticks with the rejected early sort. At 25/s it committed 136 and witnessed 131 in six seconds (peak 25, drain 725 ms). At 50/s 144/300 settled, peak 164, drain 8.432 s, p95 8.106 s and maximum 8.512 s. All 612 originals including warm-up were confirmed, plus 100 copies and 100 exclusions. Stop there. These trials inform the tradeoff. They are separate from the release build.

Release JFR on the 482-offer population recorded 317 polls and 15 seeks, 593 fetched including repeats, 316 beginning/end pairs (10.90 s), 1,583 metadata checks (11.12 s), 1,861 checkouts (71 ms), 3,722 preparations (90 ms), 4.97 s verifying identity, 2.56 s for 482 decisions, 0.390 s for 382 decodes, 7.18 s for 382 admissions, 1.97 s for 100 exclusions, 4.64 s for 538 witness calls and 0.345 s for 42 lease calls. Nine recorded pauses totalled 276 ms. The largest bounds span was 429 ms. The largest exclusion span was 455 ms. A stage maximum alone cannot explain an individual offer. Fewer seeks did not remove repeated offset costs. Under current contracts an authenticated topic check cannot safely be replaced by cached names or group progress.

At 25/s the two V18 controls took 535 and 528 checkouts for 150 fresh records versus 375 in the release trial. A reduction in repeated work is observable. Proof lag p95 increased from 35.257 and 37.116 ms to 336.106 ms under backlog because early commits wait behind subsequent tick admissions. Total observed p95 fell from 7.533 and 5.657 s to 2.122 s. This is a material visibility tradeoff. Tune batch size against **both** measures. Test `batch=1` on deadline-sensitive routes. No approval for activating the proposed rates. No blind lease shortening, deferred permission check or larger connection pool.

## Capacity tables

A and B are the two V18 runs. C is the first release run. N denotes total offers at the stated rate. The first three counts are producer acknowledgment, committed disposition and settlement at the offer deadline. Rates divide those last two counts by the scheduled duration. New and corrected records require proof for settlement. Copies have prior proof and exclusions settle on their metadata commit, both at **zero new witnesses/s**. All rows drained completely with no unexplained loss. The peak column counts sampled outstanding offsets, then additional drain time. CPU seconds and checkout deltas cover the child through drain and stats collection. Heap is child MiB after a requested collection. Dashes denote insufficient observations for a percentile or no independent measurement. No broker rate here is an intelligence or forecast rate.

Deadline columns are mutually exclusive counts for ≤10, (10,25], (25,50], (50,100], (100,250], (250,500], (500,1000], (1000,2000] and >2000 ms. Final outstanding is zero in each completed row. The two high-rate populations must be assessed by offer-window counts and latency, even when every delivery eventually settles.

### Single assignment controls and release

| Build and class | Offered /s × N | Ack / commit / settled | Commit / settlement per s | Latency ms p50 / p90 / p95 / p99 / p99.9 / max | Peak / drain ms | CPU s / heap MiB / borrows |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| A warm | 5 × 30 | 30 / 30 / 30 | 5.00 / 5.00 | 95.073 / 353.84 / 465.934 / — / — / 537.04 | 3 / 0.0 | — |
| A fresh0 | 2 × 12 | 12 / 12 / 12 | 2.00 / 2.00 | 92.859 / 103.978 / — / — / — / 107.916 | 1 / 0.0 | 1.66 / 14.98 / 77 |
| A fresh1 | 10 × 120 | 120 / 120 / 119 | 10.00 / 9.92 | 159.546 / 519.035 / 534.074 / 573.154 / — / 585.213 | 6 / 5.011 | 5.00 / 15.05 / 647 |
| A fresh2 | 25 × 150 | 150 / 81 / 81 | 13.50 / 13.50 | 2437.591 / 7012.576 / 7533.146 / 8267.414 / — / 8381.834 | 69 / 8341.834 | 3.30 / 14.90 / 535 |
| A duplicate | 10 × 100 | 100 / 78 / 78 | 7.80 / 7.80 | 2290.999 / 2487.265 / 2538.842 / 2553.262 / — / 2559.329 | 26 / 2071.364 | 5.00 / 15.19 / 373 |
| A exclusion | 10 × 100 | 100 / 94 / 94 | 9.40 / 9.40 | 833.047 / 1547.433 / 1587.659 / 1628.303 / — / 1642.219 | 17 / 436.156 | 2.17 / 15.26 / 289 |
| B warm | 5 × 30 | 30 / 24 / 24 | 4.00 / 4.00 | 202.561 / 1632.594 / 1964.685 / — / — / 2000.991 | 6 / 1764.685 | — |
| B fresh0 | 2 × 12 | 12 / 12 / 12 | 2.00 / 2.00 | 97.016 / 352.761 / — / — / — / 481.432 | 1 / 0.0 | 1.86 / 14.99 / 76 |
| B fresh1 | 10 × 120 | 120 / 109 / 109 | 9.08 / 9.08 | 566.093 / 1167.498 / 1213.781 / 1233.233 / — / 1255.491 | 13 / 856.473 | 5.19 / 15.06 / 522 |
| B fresh2 | 25 × 150 | 150 / 81 / 80 | 13.50 / 13.33 | 2569.538 / 5084.548 / 5656.693 / 6002.608 / — / 6019.158 | 70 / 5979.158 | 3.36 / 15.14 / 528 |
| B duplicate | 10 × 100 | 100 / 98 / 98 | 9.80 / 9.80 | 226.774 / 333.683 / 355.308 / 384.357 / — / 411.376 | 5 / 135.282 | 3.14 / 15.12 / 563 |
| B exclusion | 10 × 100 | 100 / 100 / 100 | 10.00 / 10.00 | 69.098 / 350.251 / 591.925 / 724.529 / — / 768.451 | 8 / 0.0 | 2.59 / 14.71 / 487 |
| C warm | 5 × 30 | 30 / 30 / 30 | 5.00 / 5.00 | 117.317 / 728.281 / 803.199 / — / — / 928.225 | 5 / 0.0 | — |
| C fresh0 | 2 × 12 | 12 / 12 / 12 | 2.00 / 2.00 | 104.381 / 145.744 / — / — / — / 190.2 | 1 / 0.0 | 1.99 / 14.99 / 66 |
| C fresh1 | 10 × 120 | 120 / 116 / 114 | 9.67 / 9.50 | 278.547 / 452.005 / 493.624 / 588.276 / — / 651.927 | 6 / 393.624 | 5.33 / 14.72 / 531 |
| C fresh2 | 25 × 150 | 150 / 111 / 105 | 18.50 / 17.50 | 1439.333 / 2042.31 / 2122.304 / 2228.011 / — / 2240.327 | 45 / 2040.358 | 3.23 / 14.73 / 375 |
| C duplicate | 10 × 100 | 100 / 100 / 100 | 10.00 / 10.00 | 65.661 / 259.359 / 376.426 / 433.417 / — / 467.973 | 5 / 0.0 | 2.50 / 14.73 / 492 |
| C exclusion | 10 × 100 | 100 / 100 / 100 | 10.00 / 10.00 | 66.783 / 294.272 / 394.719 / 558.729 / — / 573.993 | 6 / 0.0 | 2.73 / 14.70 / 397 |

| Build and class | N | Deadline buckets in order, all settled after drain |
| --- | ---: | --- |
| A warm | 30 | 0 / 0 / 0 / 18 / 7 / 4 / 1 / 0 / 0 |
| A fresh0 | 12 | 0 / 0 / 0 / 10 / 2 / 0 / 0 / 0 / 0 |
| A fresh1 | 120 | 0 / 0 / 0 / 35 / 31 / 37 / 17 / 0 / 0 |
| A fresh2 | 150 | 0 / 0 / 0 / 1 / 6 / 11 / 30 / 23 / 79 |
| A duplicate | 100 | 0 / 0 / 0 / 1 / 2 / 4 / 5 / 24 / 64 |
| A exclusion | 100 | 0 / 0 / 0 / 1 / 3 / 3 / 53 / 40 / 0 |
| B warm | 30 | 0 / 0 / 0 / 5 / 11 / 5 / 3 / 5 / 1 |
| B fresh0 | 12 | 0 / 0 / 0 / 6 / 4 / 2 / 0 / 0 / 0 |
| B fresh1 | 120 | 0 / 0 / 0 / 1 / 3 / 51 / 44 / 21 / 0 |
| B fresh2 | 150 | 0 / 0 / 0 / 1 / 1 / 5 / 12 / 40 / 91 |
| B duplicate | 100 | 0 / 0 / 0 / 6 / 54 / 40 / 0 / 0 / 0 |
| B exclusion | 100 | 0 / 0 / 1 / 67 / 18 / 7 / 7 / 0 / 0 |
| C warm | 30 | 0 / 0 / 0 / 7 / 14 / 2 / 7 / 0 / 0 |
| C fresh0 | 12 | 0 / 0 / 0 / 5 / 7 / 0 / 0 / 0 / 0 |
| C fresh1 | 120 | 0 / 0 / 0 / 1 / 36 / 77 / 6 / 0 / 0 |
| C fresh2 | 150 | 0 / 0 / 0 / 0 / 2 / 5 / 25 / 98 / 20 |
| C duplicate | 100 | 0 / 0 / 8 / 59 / 20 / 13 / 0 / 0 / 0 |
| C exclusion | 100 | 0 / 0 / 3 / 78 / 7 / 8 / 4 / 0 / 0 |

### Finalized transport, corrections and concurrent serving

| Build and class | Offered /s × N | Ack / commit / settled | Commit / settlement per s | Latency ms p50 / p90 / p95 / p99 / p99.9 / max | Peak / drain ms | CPU s / heap MiB / borrows |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| V18 bars | 4 × 12 | 12 / 12 / 12 | 4.00 / 4.00 | 129.293 / 510.608 / — / — / — / 594.412 | 3 / 0.0 | — |
| V18 changes | 3 × 6 | 6 / 6 / 6 | 3.00 / 3.00 | 97.451 / — / — / — / — / 244.339 | 1 / 0.0 | — |
| V18 copies | 10 × 50 | 50 / 49 / 49 | 9.80 / 9.80 | 200.994 / 281.583 / 286.789 / — / — / 305.602 | 3 / 78.981 | — |
| V18 changes2 | 3 × 6 | 6 / 6 / 6 | 3.00 / 3.00 | 98.267 / — / — / — / — / 149.845 | 1 / 0.0 | — |
| V18 excluded | 10 × 30 | 30 / 30 / 30 | 10.00 / 10.00 | 73.652 / 87.087 / 121.607 / — / — / 141.877 | 2 / 0.0 | — |
| V18 mixed | 5 × 100 | 100 / 100 / 100 | 5.00 / 5.00 | 145.912 / 658.965 / 741.227 / 907.115 / — / 949.803 | 5 / 0.0 | — |
| V18 recovery | 5 × 50 | 50 / 50 / 50 | 5.00 / 5.00 | 78.849 / 1378.209 / 1835.166 / — / — / 2095.93 | 11 / 0.0 | — |
| V19 bars | 4 × 12 | 12 / 12 / 12 | 4.00 / 4.00 | 98.575 / 315.403 / — / — / — / 437.398 | 2 / 0.0 | — |
| V19 changes | 3 × 6 | 6 / 6 / 6 | 3.00 / 3.00 | 92.644 / — / — / — / — / 194.562 | 1 / 0.0 | — |
| V19 copies | 10 × 50 | 50 / 48 / 48 | 9.60 / 9.60 | 220.168 / 261.04 / 269.635 / — / — / 282.68 | 3 / 175.111 | — |
| V19 changes2 | 3 × 6 | 6 / 6 / 6 | 3.00 / 3.00 | 91.55 / — / — / — / — / 113.484 | 1 / 0.0 | — |
| V19 excluded | 10 × 30 | 30 / 30 / 30 | 10.00 / 10.00 | 151.747 / 287.928 / 326.26 / — / — / 343.859 | 4 / 0.0 | — |
| V19 mixed | 5 × 100 | 100 / 100 / 100 | 5.00 / 5.00 | 81.625 / 112.931 / 131.629 / 150.222 / — / 179.4 | 1 / 0.0 | — |
| V19 recovery | 5 × 50 | 50 / 50 / 50 | 5.00 / 5.00 | 89.313 / 1570.056 / 1987.125 / — / — / 2170.014 | 11 / 0.0 | — |

| Build and class | N | Deadline buckets in order, all settled after drain |
| --- | ---: | --- |
| V18 bars | 12 | 0 / 0 / 0 / 3 / 4 / 3 / 2 / 0 / 0 |
| V18 changes | 6 | 0 / 0 / 0 / 3 / 3 / 0 / 0 / 0 / 0 |
| V18 copies | 50 | 0 / 0 / 0 / 0 / 37 / 13 / 0 / 0 / 0 |
| V18 changes2 | 6 | 0 / 0 / 0 / 3 / 3 / 0 / 0 / 0 / 0 |
| V18 excluded | 30 | 0 / 0 / 0 / 28 / 2 / 0 / 0 / 0 / 0 |
| V18 mixed | 100 | 0 / 0 / 0 / 33 / 31 / 15 / 21 / 0 / 0 |
| V18 recovery | 50 | 0 / 0 / 0 / 32 / 3 / 4 / 3 / 7 / 1 |
| V19 bars | 12 | 0 / 0 / 0 / 6 / 4 / 2 / 0 / 0 / 0 |
| V19 changes | 6 | 0 / 0 / 0 / 3 / 3 / 0 / 0 / 0 / 0 |
| V19 copies | 50 | 0 / 0 / 0 / 12 / 20 / 18 / 0 / 0 / 0 |
| V19 changes2 | 6 | 0 / 0 / 0 / 3 / 3 / 0 / 0 / 0 / 0 |
| V19 excluded | 30 | 0 / 0 / 0 / 5 / 19 / 6 / 0 / 0 / 0 |
| V19 mixed | 100 | 0 / 0 / 0 / 85 / 15 / 0 / 0 / 0 / 0 |
| V19 recovery | 50 | 0 / 0 / 0 / 29 / 7 / 2 / 4 / 6 / 2 |

[Mixed controller](../../src/test/java/com/zerored/gmie/acquisition/MbdcMixedCapacityIT.java) used three explicit assignments. Each run committed 244 offsets comprising 12 closed bars across two instruments, two sets of six corrections, 50 extra first-correction copies, 30 exclusions, a concurrent 100 (80 fresh ticks, 10 duplicates and 10 exclusions) and 50 more fresh ticks during recovery. Exactly 154 new assertions, 60 extra deliveries and 40 metadata-only exclusions. No conflicts, retries or fences. Bars and their corrections were transport-only. At the concurrent deadline both runs had all 100 settled, including 80 new claims, equivalent to 4/s fresh. During a controlled two-second stall before admission, offers continued. Both settled all 50 by the deadline, yet one V18 and two V19 offers took over two seconds. First offer through complete drain and individual timeliness are different tests.

| Concurrent check | V18 | V19 |
| --- | ---: | ---: |
| Fixed-cut historical reconstructions | 151 | 167 |
| HTTPS requests / unexpected errors | 64 / 0 | 64 / 0 |
| HTTP p50 / p95 / max ms (64 samples) | 94.2 / 225.1 / 281.1 | 56.7 / 117.8 / 201.5 |
| News cycles / last distinct / last empty | 5 / 50 / 50 | 6 / 50 / 50 |
| News / quote / busy callbacks | 15 / 18 / 10 | 20 / 19 / 10 |
| Total child CPU s / GC ms | 33.562 / 307 | 24.125 / 206 |
| Final post-GC bytes / connection returns | 16,454,840 / 2,622 | 16,579,248 / 2,088 |

Both response populations had 256 cells with 28 disclosed, 28 masked, eight withdrawn and 64 each stale, closed or unavailable. These are authorized synthetic quote plans with separate audiences. They do not connect an MBDC tick to a downstream response. A17 remains unattributed. Even a complete round of `EMPTY_UNCONFIRMED` checks cannot establish pagination, issuer coverage or news intelligence. Source scheduling and host load varied.

### Independent subscriptions sharing a stream

| Build and class | Offered /s × N | Ack / commit / settled | Commit / settlement per s | Latency ms p50 / p90 / p95 / p99 / p99.9 / max | Peak / drain ms | CPU s / heap MiB / borrows |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| V19 one-5-0 | 5 × 40 | 40 / 40 / 40 | 5.00 / 5.00 | 103.548 / 356.884 / 616.075 / — / — / 687.511 | 4 / 0.0 | — |
| V19 one-5-1 | 5 × 40 | 40 / 40 / 40 | 5.00 / 5.00 | 99.086 / 343.344 / 601.486 / — / — / 658.792 | 4 / 0.0 | — |
| V19 one-10-1 | 10 × 80 | 80 / 80 / 80 | 10.00 / 10.00 | 130.356 / 222.322 / 244.25 / — / — / 251.327 | 3 / 0.0 | — |
| V19 one-10-0 | 10 × 80 | 80 / 80 / 80 | 10.00 / 10.00 | 100.198 / 156.419 / 190.482 / — / — / 205.898 | 3 / 0.0 | — |
| V19 one-25-0 | 25 × 200 | 200 / 145 / 138 | 18.12 / 17.25 | 1596.279 / 2894.428 / 3014.423 / 3210.972 / — / 3290.944 | 62 / 3050.976 | — |
| V19 one-25-1 | 25 × 200 | 200 / 143 / 141 | 17.88 / 17.62 | 1696.961 / 2978.195 / 3092.791 / 3239.678 / — / 3280.273 | 63 / 3160.303 | — |
| V19 two-5-0 | 5 × 40 | 40 / 40 / 40 | 5.00 / 5.00 | 92.019 / 133.878 / 243.026 / — / — / 405.828 | 3 / 0.0 | — |
| V19 two-5-1 | 5 × 40 | 40 / 40 / 40 | 5.00 / 5.00 | 89.698 / 159.879 / 271.662 / — / — / 434.037 | 3 / 0.0 | — |
| V19 two-10-0 | 10 × 80 | 80 / 78 / 77 | 9.75 / 9.62 | 184.081 / 228.202 / 231.112 / — / — / 317.637 | 3 / 101.618 | — |
| V19 two-10-1 | 10 × 80 | 80 / 78 / 78 | 9.75 / 9.75 | 171.887 / 202.737 / 217.084 / — / — / 256.782 | 3 / 115.238 | — |
| V19 two-25-1 | 25 × 200 | 200 / 125 / 123 | 15.62 / 15.38 | 2723.412 / 3838.845 / 3949.729 / 4046.944 / — / 4086.923 | 81 / 3886.957 | — |
| V19 two-25-0 | 25 × 200 | 200 / 125 / 118 | 15.62 / 14.75 | 2783.132 / 3870.226 / 3950.225 / 4029.617 / — / 4070.203 | 82 / 3943.032 | — |

| Build and class | N | Deadline buckets in order, all settled after drain |
| --- | ---: | --- |
| V19 one-5-0 | 40 | 0 / 0 / 0 / 17 / 17 / 3 / 3 / 0 / 0 |
| V19 one-5-1 | 40 | 0 / 0 / 0 / 20 / 14 / 3 / 3 / 0 / 0 |
| V19 one-10-1 | 80 | 0 / 0 / 0 / 31 / 47 / 2 / 0 / 0 / 0 |
| V19 one-10-0 | 80 | 0 / 0 / 0 / 38 / 42 / 0 / 0 / 0 / 0 |
| V19 one-25-0 | 200 | 0 / 0 / 0 / 1 / 3 / 10 / 31 / 81 / 74 |
| V19 one-25-1 | 200 | 0 / 0 / 0 / 1 / 2 / 9 / 30 / 79 / 79 |
| V19 two-5-0 | 40 | 0 / 0 / 0 / 27 / 11 / 2 / 0 / 0 / 0 |
| V19 two-5-1 | 40 | 0 / 0 / 0 / 28 / 9 / 3 / 0 / 0 / 0 |
| V19 two-10-0 | 80 | 0 / 0 / 0 / 8 / 68 / 4 / 0 / 0 / 0 |
| V19 two-10-1 | 80 | 0 / 0 / 0 / 6 / 72 / 2 / 0 / 0 / 0 |
| V19 two-25-1 | 200 | 0 / 0 / 0 / 1 / 2 / 6 / 16 / 44 / 131 |
| V19 two-25-0 | 200 | 0 / 0 / 0 / 1 / 1 / 7 / 16 / 43 / 132 |

[Two partitions](../../src/test/java/com/zerored/gmie/acquisition/MbdcParallelIT.java) used independent NIFTY and India VIX synthetic coordinates. The middle number in each name is the rate per partition. One packaged JVM ran both assignments, released them, then two JVMs with the same artifact took separate assignments. Each pair used a barrier and separate observation sessions. Actual elapsed includes setup for the two controller windows and drain. The counts below are fresh committed proofs by eight seconds per route. Stored amounts by the deadline are in the detail rows.

| Combined offer /s | One process settled / offered | Wall s | Two processes settled / offered | Wall s |
| ---: | ---: | ---: | ---: | ---: |
| 10 | 80 / 80 | 8.101 | 80 / 80 | 8.060 |
| 20 | 160 / 160 | 8.083 | 155 / 160 | 8.169 |
| 50 | 279 / 400 | 11.260 | 241 / 400 | 12.065 |

All 1,280 unique keys and corresponding deliveries reconciled. Zero observed retries, fences, exclusions and duplicates in these two populations. At 50/s the one-process pair reached 34.875 witnessed/s within the window. The split pair reached 30.125/s. The first JVM used two backends and 15 threads, 25.890 cumulative CPU s and 15,709,128 post-GC heap bytes after its three rungs. The two new JVMs used one backend and 13 threads each, 37.874 combined cumulative CPU s and 29,343,456 post-GC bytes. No linear speedup. The split test ran second with more retained data. Sharing a stream, the database and the host prevents causal attribution to process count alone. No partition expansion is authorized.

### Release repeat on a new project

| Build and class | Offered /s × N | Ack / commit / settled | Commit / settlement per s | Latency ms p50 / p90 / p95 / p99 / p99.9 / max | Peak / drain ms | CPU s / heap MiB / borrows |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| D warm | 5 × 30 | 30 / 30 / 30 | 5.00 / 5.00 | 148.672 / 852.215 / 884.876 / — / — / 1055.477 | 6 / 0.0 | — |
| D fresh0 | 2 × 12 | 12 / 12 / 12 | 2.00 / 2.00 | 108.202 / 124.138 / — / — / — / 142.21 | 1 / 0.0 | 1.69 / 14.99 / 65 |
| D fresh1 | 10 × 120 | 120 / 117 / 117 | 9.75 / 9.75 | 222.124 / 434.352 / 565.939 / 765.824 / — / 773.223 | 8 / 209.063 | 7.06 / 14.91 / 555 |
| D fresh2 | 25 × 150 | 150 / 142 / 141 | 23.67 / 23.50 | 550.203 / 692.732 / 732.646 / 792.355 / — / 810.357 | 21 / 287.262 | 2.28 / 14.72 / 402 |
| D fresh3 | 50 × 300 | 300 / 164 / 160 | 27.33 / 26.67 | 2630.648 / 4506.867 / 4679.577 / 5037.513 / — / 5097.492 | 140 / 5017.513 | 2.94 / 15.14 / 736 |
| D duplicate | 10 × 100 | 100 / 100 / 100 | 10.00 / 10.00 | 53.685 / 68.375 / 70.949 / 88.065 / — / 94.228 | 1 / 0.0 | 1.55 / 14.68 / 509 |
| D exclusion | 10 × 100 | 100 / 100 / 100 | 10.00 / 10.00 | 45.387 / 53.2 / 55.028 / 62.654 / — / 90.289 | 1 / 0.0 | 1.25 / 14.76 / 410 |

| Build and class | N | Deadline buckets in order, all settled after drain |
| --- | ---: | --- |
| D warm | 30 | 0 / 0 / 0 / 5 / 12 / 6 / 6 / 1 / 0 |
| D fresh0 | 12 | 0 / 0 / 0 / 4 / 8 / 0 / 0 / 0 / 0 |
| D fresh1 | 120 | 0 / 0 / 0 / 28 / 42 / 41 / 9 / 0 / 0 |
| D fresh2 | 150 | 0 / 0 / 0 / 1 / 6 / 47 / 96 / 0 / 0 |
| D fresh3 | 300 | 0 / 0 / 0 / 2 / 5 / 14 / 20 / 67 / 192 |
| D duplicate | 100 | 0 / 0 / 35 / 65 / 0 / 0 / 0 / 0 / 0 |
| D exclusion | 100 | 0 / 0 / 77 / 23 / 0 / 0 / 0 / 0 / 0 |

D used the same artifact, deterministic sequence and cutoffs as C. It settled 141/150 at 25/s then 160/300 at 50/s (peak 140, drain 5.018 s, maximum 5.097 s). The first two 25/s controls witnessed 80–81. The release range 105–141 and variable 10/s results preclude a stable 25/s claim. Only D reached 50 on this release. Lower costs for duplicate-heavy streams do not imply fresh capacity. No controlled estimate of throughput on dedicated hardware. Other host activity and OS memory compression varied, including other local containers. No attempt to change their resource limits.

## Verification and reproduction

The verified application artifact SHA-256 was `4ff75928cb936ac410281917729d2f6894a765640b340ea383954f9d7e107875`. Match source independently of ZIP timestamps. The 216 release inputs under `src`, `scripts`, `pom.xml`, `compose.yaml` and `Dockerfile` produced SHA-256 `06f779c1eaaea2b3105345e742dd4d185510e55b7efa6ecd95796c2a1c5891b7`. Hash the UTF-8 concatenation of each sorted slash-relative path, one space, its LF-normalized Git blob ID and LF. The 209 GMIE-03C inputs matched the archived run manifest `4630ba37c506d94ff854299e073bbca2da885eb11bd3188a3cef65f6774fa568`. The Docker APK lock is a separate unchanged input verified by its own script.

Run at the GMIE root. First validate the default build and package. For each enabled run use a new disposable directory under the checkout with a copy of the reviewed source, scripts, docs, POM, Dockerfile, README and Compose file. Copy the packaged `target/gmie.jar` to `reader-fixture.jar` in each process-test directory **before** invoking the verifier there. It runs `clean verify`. Use a fresh `COMPOSE_PROJECT_NAME` for each invocation.

```powershell
$env:MAVEN_OPTS='-Xmx320m'
$env:COMPOSE_PROJECT_NAME="gmie03d-"+[guid]::NewGuid().ToString('N')
docker compose --profile app --profile standalone config --quiet
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/prepare-runtime-apk.ps1 -Offline
mvn -B -ntp verify
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.4a-package.ps1 -Operational

# In a new disposable copy for the enabled suite
$env:MAVEN_ARGS='-DargLine=-Xmx384m'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -Broker -DatabaseCpus 2

# In another new copy per reader selector
$env:MAVEN_ARGS='-Dtest=MbdcRateIT -DargLine=-Xmx288m'
powershell -NoProfile -ExecutionPolicy RemoteSigned -File scripts/verify-phase-4.1d.ps1 -Offline -Broker -ReaderOnly -DatabaseCpus 2
```

To reproduce a matched V18 control, use the GMIE-03C production tree, migrations and package in a separate directory with the capacity test sources and selector from this phase. Keep the production tree independent of the candidate. The original A/B controllers predated the additional between-window vacuum and wait sampling and used a broader text replacement in the exclusion fixture. The release controller rewrites only the named instrument token. The fresh population is unchanged. Use the same final controller on both for future comparisons. The V18 sparse control started directly on V18. Only the later harness includes the upgrade check at zero and the dense expired-prefix and purge checks after the sparse comparison.

For the sustained selector append `-Dgmie.reader.soak=true -Dgmie.steady=5` to the last Maven arguments. Use `-Dgmie.steady=2` instead for the lower control. For `MbdcMixedCapacityIT` use the complete project with `-Dtest=MbdcMixedCapacityIT -DargLine=-Xmx384m` and omit `-ReaderOnly`. For `MbdcPendingIT` and `MbdcWitnessGrowthIT` the reader-only switch permits omitting `-Broker`. These are purely PostgreSQL measurements. A preliminary broker probe exited 124 at 45,914 ms during other local workload, before Maven. The failed project was torn down. The change keeps a broker mandatory for Kafka selectors and the full enabled run. No timeout was increased.

- Default Maven verification took 2 min 13 s. 459 passed, 135 skipped by existing conditions, zero failures or errors. Compose validated, nine locked APKs checked. Packaged network-none liveness 32,913 ms, intentional disabled readiness 503, UID/GID 10001, SIGTERM 1,547 ms and exit 143. No package resources remained.
- Full enabled verification took 13 min 43 s. **598/598 passed**, zero failures, errors or skips. Compare Surefire class and case names with multiplicity. 596 retained, none removed or renamed. Add `LatencyLedgerTest.boundariesAreInclusiveAndMissesCannotDisappear` and `MbdcSupervisorPostgresTest.validFetchedPrefixIsWitnessedButBlockedSuffixIsStillOwedOnRestart`. 139 PostgreSQL-gated tests including negative guards. Eleven cases use real Kafka including metadata. These overlap. Other selectors, generated steps and benchmark messages are separate.
- Three generated models each exercised 12,288 steps. Temporal seed 34218022 gave 691 eligible. Authority seed 20261231 gave 737 included and 758 excluded. Ownership seed 20261231 gave 1,146 generations, 1,100 allowed and 3,840 fenced. No observed successful stale mutations. The connection loss fixture retried once with 30 opens and 30 closes. Under a deliberate row lock, acquisition took 72.168 ms including 49.004 ms from observing contention through completion. Another subscription progressed. Only the controlled wait was measured. A per-transaction lock distribution remains unavailable.
- The new prefix test offered original, duplicate, exclusion, second original, unknown issuer and valid suffix. With the turn cap at three, checkpoint four survived restart, two proofs and three delivery rows remained and the final two offsets stayed outstanding by design. No automatic advance or replay of the valid prefix. The existing supervisor measured 96 first-correction copies across contention and handoff. 32 took 3,971 ms with standby and 3,627 ms without. Forced takeover 1,210 ms. Two workers accumulated 60 idle prepared statements in 4,014 ms and 250 ms CPU. Simultaneous startup and shutdown returned 75 of 75 connections.
- The full regression exercised 64 approved HTTPS requests with zero errors, 28 disclosed and 28 masked current values, eight withdrawals, 64 stale, 64 closed and 64 unavailable cells. Expected client cancellation was observed. Eight fixed-cut calls completed together in 1,107.7 ms, and the deliberate database outage and recovery window was 3,578.6 ms. Ordinary and cohort 24-request trials on four workers took p95 497.7 and 959.0 ms with 324 and 1,056 evidence queries respectively. No snapshot retries or errors in those trials. The cohort tail alone precludes a general 500 ms serving guarantee.

## Sustained load and storage

**03D-05 · P1 qualification gap · interrupted run, failed.** The first run reached 27 complete one-minute windows, 8,100 acknowledgments, 8,098 commits and 8,097 proofs within those windows, all 8,100 reconciled after drain. The peak was eight, longest drain 123.371 ms. The next 300-record window failed its original guard with 229 unresolved. Those 229 are the planned window size minus the confirmed contiguous prefix. How many were actually sent, acknowledged, pending or committed at interruption was not established. The final two windows were never run. Do not infer loss or zero loss for the interrupted window.

Local Kernel-Power events 506 and 507 bracketed 16:01:57 to 16:50:06 IST, 48 min 9 s. Kafka cancelled an in-flight produce after 2,888,665 ms when the node disconnected. This interval alone exceeded the 45-minute synthetic grants. The project was discarded without extending the grants or reusing a checkpoint. An earlier standby period between the exploratory runs also interrupted the orchestration connection. The grouped trial itself finished with a passing report. For the subsequent sustained runs, the disposable controller requested thread-local [Windows execution state](https://learn.microsoft.com/en-us/windows/win32/api/winbase/nf-winbase-setthreadexecutionstate) with `ES_CONTINUOUS | ES_SYSTEM_REQUIRED` and cleared it in a finally block. No power plan, display policy, lease or timeout change.

In the completed part of the interrupted run the worst tick took 1,476.480 ms. Dispatch was 136.730 ms late, producer acknowledgment took 520.680 ms from send, the delivery was observed 1,015.720 ms from send, and the database commit-to-proof interval was 343.713 ms. These intervals overlap. There were delays on both sides of the database commit. The [03B](gmie-03b.md) 833 ms observation lacks equivalent stage evidence. Its trigger remains unknown.


**03D-06 · P1 capacity · independent 5/s repeat, failed at the overload guard.** This time all 2,700 scheduled fresh ticks over nine measured minutes were acknowledged, committed and witnessed after drain. In the first eight windows 2,400/2,400 settled on time. In minute nine all 300 were acknowledged, 246 were committed and 238 witnessed by the deadline. The recorded 62 outstanding exceeded the stop rule of 60. Peak 77, drain 4,106.554 ms, zero left. The test correctly failed its full-duration assertion at 2,730 including warm-up versus 9,030 required. No faster rate was offered. Results across those nine windows in the defined deadline buckets were 0 / 0 / 107 / 2,411 / 48 / 5 / 2 / 3 / 124, zero unresolved after drain.

- Minute nine p50 / p90 / p95 / p99 / maximum were 81.418 / 12,204.490 / 13,347.236 / 14,736.411 / 15,336.391 ms. For the worst offer the dispatch delay was 45.803 ms, publish confirmation 11.433 ms from send, delivery observed 13,729.044 ms from send and database proof lag 1,636.162 ms. The maximum checkout-to-return interval so far was 465.805 ms. The dominant delay preceded observation of the database delivery. No evidence locates all that delay in a single SQL call.
- Sampled host memory was scarce during the run. One sample showed 105 MiB available, 90% committed and 5,532 pages in per second. Software, storage, scheduling and competing workloads were not independently controlled. The application reported 61 ms additional collection time in minute nine. Its post-GC heap went from 13,320,184 to 13,515,296 bytes. No ownership loss or retry through the checked prefix. These observations do not prove a leak, a particular scheduler fault or an explanation for the earlier 833 ms.
- The principal capacity finding is the variability. Even 5/s **failed** sustained qualification on the shared host. The [lower control](#sustained-2s-control) uses the same acceptance checks. It cannot replace either failed population.

### Sustained 2/s control

**Completed.** Same release, fresh project, 30 one-minute windows of 120 new observations. The same temporary test thread activity request, deadlines, grants, sample points and overload guard applied. Wall time 1,803.843 s for 1,800 s of scheduled offers plus measurement between windows. 3,600/3,600 producer acknowledgments, committed positions and committed proofs by their respective window ends. Zero after-window drain. Peak sampled backlog three. Including the separate 30-record warm-up the reader finished ready at generation 1, next 3,630 with exactly 3,630 stores and proofs, no copies, exclusions, retry, fences or remaining backlog. Transport capacity of two fresh observations per second is observed for this duration only. No analytical or consumer qualification follows.

| Measured interval in ms | p50 | p90 | p95 | p99 | p99.9 | Max |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Scheduled offer to dispatch | 0.870 | 1.525 | 1.760 | 8.654 | 14.984 | 20.676 |
| Send to producer acknowledgment | 3.308 | 5.349 | 6.344 | 11.252 | 62.783 | 121.512 |
| Send to observed committed delivery | 65.321 | 105.615 | 119.637 | 197.878 | 615.466 | 1,036.773 |
| PostgreSQL delivery to witness commit | 11.903 | 19.345 | 22.463 | 34.462 | 213.421 | 477.196 |
| Scheduled offer to observed proof | 78.710 | 124.471 | 143.603 | 244.744 | 684.603 | 1,051.743 |

Exclusive proof buckets 0 / 0 / 96 / 2,536 / 934 / 25 / 8 / 1 / 0. Thus 968 missed 100 ms, 34 missed 250 ms, nine missed 500 ms, none outstanding. At this rate alone, p95 failed and p99 passed for both delivery and proof. The 99.9th percentile has only 3.6 expected observations in the upper tail. In minute nine the slowest item was dispatched 0.611 ms late. Producer acknowledgment took 3.563 ms and the database delivery-to-witness interval was 13.447 ms. Most time elapsed before the controller first saw the committed delivery. Consumer queueing, database and host scheduling cannot be separated for that item.

From the post-warm-up boundary, reader JVM CPU increased by 55.187 s (3.06% of one core averaged over the run), allocation by 1,334,208,632 bytes and collection time by 1.406 s. Post-collection heap at sample boundaries ranged from 13,474,024 to 15,167,280 bytes and ended at 13,566,816. Sampled thread count 13–15, pool size 0–1, 35 distinct backend IDs over the run including warm-up, 19,420 additional borrows and returns, longest hold 816.049 ms. A borrowed connection can straddle an individual sample. At the end none were in use. No monotonic heap growth was observed. The fixed controller ledger retains 18,000 slots for five long-valued intervals, 720,000 bytes of primitive elements plus array overhead. This is insufficient to establish trading-day stability or freedom from leaks.

Database relation allocation increased by 13,713,408 bytes and cluster WAL by 29,242,392 bytes. Observed 106 autovacuums, estimated dead tuples peaked at 276 and ended at 236, sampled ungranted locks zero and reported database temp bytes zero. Point samples cannot exclude short waits. Repeated forced measurement collections and the external observer add work.

### Storage sensitivity

Use the longest contiguous, reconciled sample, the first 8,100 fresh ticks above. Subtract the post-warm-up sample from the last complete window before interruption. The separate nine-window repeat consumed 10,493,952 relation bytes and 17,472,416 cluster WAL bytes for 2,700 fresh ticks. Measurements use page allocation including auxiliary forks, indexes and reuse. WAL includes all activity on the isolated cluster including vacuum, ownership and checkpoint activity. Per-record slopes can change with occupancy, retention, full-page writes and key distribution.

| 8,100 measured ticks | Table bytes | Index bytes | Combined bytes per tick |
| --- | ---: | ---: | ---: |
| Normalized evidence | 22,323,200 | 2,785,280 | 3,099.81 |
| Delivery | 1,343,488 | 1,499,136 | 350.94 |
| Witness | 1,122,304 | 1,171,456 | 283.18 |
| Pending worklist | 16,384 | 221,184 | 29.33 |
| Position | 32,768 | 0 | 4.05 |
| Total observed relations | 30,515,200 including indexes | included | 3,767.31 |
| Cluster WAL generated | 61,080,856 | — | 7,540.85 |

For C, 100 additional copies at 10/s grew delivery allocation 16,384 bytes with no new economic or witness allocation. WAL grew 125,952 bytes. The following 100 exclusions grew disposition data and indexes 8,192 bytes each and position data 32,768 bytes. Pending allocation shrank 24,576 bytes. WAL grew 227,936 bytes. None of those short runs estimates precise physical row widths. A permitted included record requires a delivery. A distinct assertion additionally requires retained evidence and its own proof before visibility. Copies and cursor-only exclusions have different costs. Corrections create new editions.

**Conditional decimal GB, observed relations / WAL generated.** Multiply the observed bytes by rate and duration. Assume every input is a new included tick and no deletion during that interval. This is a storage stress estimate independent of achievable speed. Actual peak retention needs the per-class approved lifetime, traffic history, amendments, derived outputs and purge behaviour.

| Fresh /s | Hour | 6.25 h | 24 h |
| ---: | ---: | ---: | ---: |
| 2 | 0.027 / 0.054 | 0.170 / 0.339 | 0.651 / 1.303 |
| 5 | 0.068 / 0.136 | 0.424 / 0.848 | 1.628 / 3.258 |
| 25 | 0.339 / 0.679 | 2.119 / 4.242 | 8.137 / 16.288 |
| 200 | 2.712 / 5.429 | 16.953 / 33.934 | 65.099 / 130.306 |
| 500 | 6.781 / 13.574 | 42.382 / 84.835 | 162.748 / 325.765 |

The two target sessions contain 4.5 and 11.25 million *hypothetical* new assertions. Provision separately for current data, authorized backup, restore workspace, required retained WAL, temporary operations and vacuum. With one same-size recovery copy and one session of WAL all kept locally, the 200/s example alone needs about 67.84 GB before backups or extra working space. The test host lacked that free capacity. No backup-size or compression measurements in this phase. The examples grant no additional retention rights.

## Failure and release evidence

All following selectors ran separately on the release implementation. Each used its own labelled resources. No owner resources participated. The default and enabled results above are independent of these cases.

| Selector | Actual boundary | Release result |
| --- | --- | --- |
| [MbdcInterruptionIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcInterruptionIT.java) | Stop and restart Kafka, stop PostgreSQL, send into outage, stop reader, restart, replace topic | 17,024 ms broker disruption including 11,226 ms restart to ready. Database restart through two recovered deliveries 11,262 ms. One fact and three copies through offset 3. New topic could not inherit progress. |
| [MbdcNetworkIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcNetworkIT.java) | Fixture relays, database restart, partial poll, lost response, retry exhaustion and explicit restart | Generations 2 through 10 reached next 1, 9, 17, 25, 33, 34, 58, 58 and 74 respectively. Explicit recovery reached 75. Relay opens / closes 20 / 20 and 17 / 17. |
| [MbdcRecoveryIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcRecoveryIT.java) | Real disposable V19 installation, logical and physical copies, WAL recovery, replay, old identity and paused JVM | Logical restoration 9,590 ms, changed identity with zero original proofs. Base and earlier recovery remained quarantined. Retired-source replay 15,646 ms on timeline 2, activation 523 ms, 21 original and 21 amendment cuts, 11 quotes after one revocation and one deletion. Reader startup 2,799 ms, replay ready 5,891 ms at generation 13. Paused owner replaced at generation 15, next 12 in 6,356 ms. |
| [MbdcProcessIT](../../src/test/java/com/zerored/gmie/acquisition/MbdcProcessIT.java) | 30 releases, 12 process kills, six instrumented stalls, four further correction handoffs | 52 handoffs. Completion min / median / p90 / p95 / max in ms 473 / 1,276 / 5,415 / 5,509 / 6,706. Release median 911, process-kill median 5,053. No successful stale mutation observed. |

The network test observed restoration markers in ms of 1,770 at startup, 10,792 before admission, 9,921 before renewal, 9,742 after admission, 10,476 before position lookup, 9,400 on lost response, 1,594 after partial processing, 317 on joint interruption and 12,717 at database restart. These use the relay controller's reference points. Total outage time and production RTO remain separate.

A killed client can leave a committed transaction. In the two database wait cases next advanced from 8 to 9 and 10 to 11 after unblock, with only 8 and 10 proofs initially. After admission and before proof, the observed pairs were 13 / 12 and 15 / 14. In the backlog case 23 / 22. The new owner recovered the durable suffix and swept missing proofs. Cuts at plan return, on both sides of scope resolution, before admission, after proof, before renewal and during shutdown also reconciled. These are separate single-offset commits. The tests did not inject at every record number or SQL instruction, or force every combination of authority change with a prefetched remainder.

**Incident ledger.** F31 received 96 + 50 + 128 = 274 first-correction copies in the enabled suite, mixed selector and process selector respectively. Zero unexpected rejection or conflict in those populations. A further 50 ran under the V18 mixed control. No ordinary tick replay is counted toward F31. The original trigger remains unknown. For A17, the release mixed run recorded six cycles, last completed cycle 50 distinct checks, 50 unconfirmed empty responses, 20 news and 19 quote calls and ten busy events. It also completed 167 fixed-cut checks. No attribution for the historical 40/50 failure. Neither 03C-09 (unexpected fence at next 2) nor 03C-11 (unexpected serving 503) recurred in the corresponding successful release checks. Keep both open. Disabled readiness and controlled outage responses are expected. Trace lease time remaining, SQL waits, refusal cause and independent cutoff coverage in an authorized deployment. No authorization to expose payloads in diagnostics.

### Separate selector accounting

- Release inputs matched the 216-file manifest for all 13 separate invocations, including the unsuccessful ones. **15 case executions across 11 distinct identities, 13 passed, two failed, zero errors or skips.** The rate ladder accounted for five executions, two short ramps, two unsuccessful 5/s sustained attempts and the successful 2/s control. Other passing cases comprised two PostgreSQL growth probes, one mixed run, one parallel run, dependency restart, network, recovery and three process cases. Exclude these from the 598-test total.
- Five V18 control cases and five exploratory candidate cases passed on earlier snapshots. A separate preliminary Kafka metadata timeout occurred before Maven. Lower-level verification totals exclude it. The final cleanup inventory found no containers, networks, volumes, images or temporary paths matching the 25 fixture identifiers recorded by the verification scripts. No backup, TLS directory, JFR, process logs, build output or benchmark payload belongs in Git.

## Target decisions and next work

**GMIE-03D partially verified.** The status applies to this deployment-shaped offline exercise. The safety stop prevents inference of service at unoffered rates. A fast trial cannot certify another assignment, data mix or time of day.

| Proposed objective | Decision | Boundary |
| --- | --- | --- |
| 200/s sustained | NOT EXECUTED | Even 50/s left 140/300 awaiting confirmation and the parallel trials also saturated. No ramp through 100 or 150/s. |
| 500/s preferred | NOT EXECUTED | No justified safe step through 250/s. |
| 1,000/s burst | NOT EXECUTED | Short bursts at lower rates built seconds of delay. No basis for increasing the load on this host. |
| Basic p95 ≤100 ms | FAILED | The release D 25/s send-to-observed-commit p95 was 561.864 ms. Offer-to-proof p95 was 732.646 ms. |
| Basic p99 ≤250 ms | FAILED | Corresponding p99 values were 585.240 and 792.355 ms. Higher at 50/s. |
| Applicable intelligence within 500 ms | BLOCKED | No qualified path from the broker fixture to a durable consumer result. Even the independent quote cohort exceeded 500 ms at p95. |
| Zero unauthorized writes, double economic contributions, checkpoint skips or retrospective disclosures | PASSED in executed assertions | Includes denied prefixes, stale leases, restoration quarantine and historical decisions. No exhaustive interleaving proof. |
| Zero unexplained loss | PASSED for reconciled populations, BLOCKED across the interrupted window | The planned suffix during standby was not independently accounted through shutdown. Unresolved negative fixtures kept their positions. |

**GMIE-03D open P1 work.** Require a dedicated resource envelope, per-partition authorized trace and recipient deadline, repeatable saturation and drain, and a high-resolution sample across controller, consumer, SQL wait, commit and proof for tail attribution. A controller sampling delay is part of the reported upper observation bound. Poll attempts and prepared statements are client counts. Network packet totals, independent statement execution and fsync latency, all clock uncertainties, server CPU and exact maximum lock waits were not captured. The JFR stage durations do not isolate JSON, scheduling, WAL flush or each authority check. The current guard bounds the returned witnesses. It cannot guarantee fixed internal cost for an arbitrarily long denied prefix. Test the actual mixed grants and retained distribution, vacuum and parallel historical reads before sizing.

Keep the existing disabled defaults. For another isolated run start with the same bounded assignment, poll, pool and lease settings. Compare smaller tick turns if proof delay is the binding constraint. Do not expand subscriptions to distribute an unapproved feed. If service time still exceeds the measured requirement under controlled resources, profile a single server-side admission path with per-offset results and separate commit evidence before considering wider batching. A write batch would change the rollback unit and visibility boundaries. No such change was made here.

**Separate gates.** GMIE-03C still requires independently fenced continuity, retirement WAL, topology and topic guarantees, recovery authority, current rights and deployment-scale rehearsals. No protection against independently writable primaries by a database counter alone. Keep unclean restarts and insufficient restoration proof quarantined. S1 historical candle qualification and immutable topic placement remain external. GMIE-04 may research actual provider availability, subscriptions, account and cost constraints, fields and permissions under separate authorization. Live activation, provider trials and deployment remain held. GMIE-05 needs lawful historical vintages, deletion enforcement and original knowledge before any learning dataset. No inference rate or predictive benefit was established.

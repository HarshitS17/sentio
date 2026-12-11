# M5.5 — research reliability and dataset readiness

## News revision clock finding

The earlier M5.4 full Maven run failed in `HistoricalNewsPostgresTest.storesRealFirstSeenTimeAndGroupsSyndicatedFixturesWithoutInflatingStoryCount`, at its first `ingestBackfill(first)` call. PostgreSQL rejected the `news_entity_revisions` insert under `news_entity_clock` (`ingested_at >= classified_at`, V7). `HistoricalNewsIngestion` assigned `classified_at` from Java `Instant.now()`, while the V7 column default assigned `ingested_at` from PostgreSQL `clock_timestamp()`. Small process/container clock differences or timestamp resolution can put the database timestamp before the Java timestamp. The same mixed-clock pattern applied to event revisions and classification runs.

The test uses its own PostgreSQL Testcontainer and runs Flyway V1–V7 for that container. Its Reactive `saveIfAbsent` and `saveIntelligence` operations run sequentially, but they are not enclosed in one transaction; a transaction would not synchronize Java and PostgreSQL clocks. This failure happened before later fixture assertions or test cleanup. The test does not rely on another test's rows, and the fresh container rules out shared database state or test order as the observed cause. The data constraint remains intact. Each classification insert now supplies `ingested_at = GREATEST(clock_timestamp(), classified_at)`. The linked research content attestation likewise uses the later of PostgreSQL's clock and the stored first-ingestion clock, avoiding the same race at that boundary. These are conservative lower bounds when the application clock runs ahead; they cannot make a revision available earlier than its stated classification or ingestion time. The deterministic regression inserts a classification/first-ingestion timestamp two minutes ahead of the server and checks all three classification tables and the content link. It does not prove that either machine clock is synchronized to an external time authority.

## Eligibility rule

`readiness.py` checks real input hashes (bars, news, verified calendar), a hashed JSON review record with cited findings for calendar, issuer, adjustment, availability, source revisions, and rights, provider provenance, research-use attestation and permitted operations, calendar membership, joint price/news coverage, strong or manually reviewed issuer association, adjustment as-of review, source revision history, and explicit historical availability review. It rejects missing or inconsistent timezone-aware price, source, sentiment, adjustment, and ingestion clocks. A hash freezes bytes; it does not prove the historical truth of a timestamp or the legal validity of an attestation. Those require independent review recorded in the evidence artifact. The existing pipeline still enforces row-level cutoff and revision selection.

The levels are:

| Level | Meaning | Six-model real-data evaluation |
| --- | --- | --- |
| `BLOCKED` | Frozen inputs, provenance, or research rights fail. | Rejected |
| `INTEGRITY_ONLY` | Usable integrity sample, but joint data or verified trading sessions absent. | Rejected |
| `RETROSPECTIVE_EXPLORATORY` | Joint retrospective records exist, but adjustment, relevance, or historical availability remains unresolved. | Rejected |
| `POINT_IN_TIME_ELIGIBLE` | All machine checks pass and reviewed evidence is supplied. | May proceed to existing row-level cutoff checks |

`pipeline.run()` applies this gate to every `REAL` manifest before sample construction or evaluation. Existing `SYNTHETIC` tests retain their established path and cannot be interpreted as real-market performance. A declaration alone is insufficient: the review record and each input require a matching SHA-256. No current real dataset in this workspace has a qualifying review record.

## Dataset decisions

| Dataset | Decision | Evidence |
| --- | --- | --- |
| Bokeh AAPL/MSFT sample | `INTEGRITY_ONLY` | M5.4 verified 6,540 price records and a source hash, but there is no overlapping GDELT news or verified US exchange calendar. Its adjusted prices incorporate later actions. |
| StockNet AAPL/MSFT | `BLOCKED` for Sentio training/evaluation; at most `RETROSPECTIVE_EXPLORATORY` after upstream rights review | Technical access to prices and associated social/news records was verified in M5.3, but Yahoo/Twitter upstream rights, as-traded corporate actions, and historical availability are unresolved. The regression fixture demonstrates that even if research rights were attested, missing adjustment and availability review cannot yield point-in-time eligibility. |
| Existing synthetic fixtures | Test-only | They verify software behavior and are not a real-data eligibility decision or stock-prediction evidence. |

## Verification

The clock-skew PostgreSQL test passed once after the initial fix and three more times in repeated focused Docker-backed runs. After the content-link fix and expanded regression, the focused test and a complete Java suite passed again. Three complete Java runs passed **87 tests, zero failures, zero errors, zero skips**; the last followed the final Java change. The complete Python suite passed **40 tests, zero failures, zero errors, zero skips**, including six new readiness tests. A sandboxed Java invocation without Docker access skipped the container test; it is not counted as verification. The prior M5.4 full-suite `news_entity_clock` failure remains part of the historical record; repeated green runs reduce, but cannot prove zero, future clock/environment risk.

## Remaining data and next experiment

Obtain one permitted joint price/news dataset with a frozen source export, independently checked calendar, issuer match review, as-traded bars plus dated corporate actions, actual historical source and ingestion/revision availability, and documented research/training rights. Verify a small overlapping period first. Only a `POINT_IN_TIME_ELIGIBLE` real dataset should enter the existing common-holdout six-model evaluation. A US sample would validate methodology; India remains the intended primary market. No model training or performance claim was made in M5.5.

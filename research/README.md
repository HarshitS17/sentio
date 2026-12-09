# Offline NSE research evaluation

This command evaluates **local, explicitly authorized research exports**. It does not read production Kafka ticks, write market tables, serve public APIs, or publish forecasts. All bundled test records are synthetic; their scores are software test artifacts, not market evidence.

## Run

```sh
python3 -m pip install -r research/requirements.txt
python3 -m unittest discover -s research -v
python3 research/nse_calendar.py --spec /path/to/calendar-spec.json --output /path/to/calendar-output
python3 research/pipeline.py --manifest /path/to/dataset-manifest.json --output /path/to/local-research-output
```

For PostgreSQL-backed datasets migrated through V5, export a frozen research snapshot first. `psql` and a read-only database account are required; standard `PGHOST`, `PGPORT`, `PGDATABASE`, `PGUSER`, and `PGPASSWORD` identify the database. The command also forces a read-only, repeatable-read transaction. The permissions file has the `mode`, `dataset_kind`, and `sources` fields shown below; its provider keys and licence statuses must match stored rows exactly.

```sh
python3 research/export.py \
  --permissions /path/to/research-permissions.json \
  --calendar-manifest /path/to/calendar-output/calendar_manifest.json \
  --output /path/to/frozen-export \
  --security-key 'NSE_EQ|INE002A01018' --symbol RELIANCE \
  --from 2025-01-01 --to 2025-12-31 \
  --as-of 2026-01-01T00:00:00+00:00 \
  --price-provider PRICE_PROVIDER --news-provider NEWS_PROVIDER
python3 research/pipeline.py \
  --manifest /path/to/frozen-export/manifest.json \
  --output /path/to/evaluation
```

V5 stores immutable adjusted-bar, news-content, and sentiment revisions separately. Its append functions return `true` for a new revision and `false` for an exact replay; changed payloads with an existing ID or source-version key fail. V3/V4 latest-value tables and public endpoints remain separate. V5 does **not** backfill legacy rows: their previous versions and actual availability times are unknowable. The exporter rejects a range containing matching legacy rows rather than treating a later V5 row as proof of the legacy row's earlier history. The export includes every eligible version observed by `--as-of`; the Python feature builder selects the version visible at each historical feature or label cutoff. The exported manifest records the as-of time, export time, source policies, source hashes, quality counts, and a stable digest of frozen input bytes. Repeating an export over unchanged records yields identical CSV hashes and digest; its export timestamp naturally changes.

The requested date range must be fully covered by a verified calendar without pending special sessions. The export reports missing verified sessions and excludes records with a different licence status. It includes news published before the requested end even if publication predates the start, because old articles first ingested during the window can matter for news features. The row limit bounds this scan. When several eligible versions exist, source revision availability determines precedence; ingestion time gates when each version may first be used.

The exporter only checks a rights **attestation** supplied by the operator. Grant scope, provenance, provider timestamps, and actual ingestion clocks must be verified at acquisition. In particular, V5 accepts supplied ingestion timestamps; the database cannot independently prove that a claimed historical ingestion event happened. A retrospective import must use its real import time and cannot claim publication time as Sentio's first ingestion. A trusted ingestion service or externally auditable log is required before accepting real records for point-in-time evaluation.

The evaluator accepts **only a complete NSE capital-market session ledger** built and verified by `nse_calendar.py`. The older `src/main/resources/market/nse-cm-sessions-2026.csv` is an exception list for the Java service; research does not infer its missing weekdays. The calendar builder requires a covered range, source files with URLs and SHA-256 hashes, a sourced weekday rule, sourced exceptions and special sessions, and `reviewed_through`. It emits every calendar day and a manifest that the evaluator checks. Missing days, changed source bytes, unsupported dates, and non-NSE source domains for a `REAL` calendar fail closed. **Events are manually transcribed and reviewed**: hashes prove the reviewed inputs did not change, but cannot prove that no later exchange amendment exists. The [2026 capital-market holiday circular](https://nsearchives.nseindia.com/content/circulars/CMTR71775.pdf), [January 15 amendment](https://nsearchives.nseindia.com/content/circulars/CMTR72260.pdf), and [November 8 special-session circular](https://nsearchives.nseindia.com/content/circulars/CMTR76941.pdf) illustrate why amendment review matters.

Calendar spec shape (the URLs, file paths, hashes, and dates below are **schema placeholders**, not a verified calendar):

```json
{
  "segment": "NSE_CM", "dataset_kind": "REAL",
  "start_date": "2025-01-01", "end_date": "2025-12-31", "reviewed_through": "2025-12-31",
  "weekday_rule_source": "rules",
  "sources": {
    "rules": {"url": "https://www.nseindia.com/…", "file": "/path/to/rules.pdf", "sha256": "actual digest"},
    "holidays": {"url": "https://nsearchives.nseindia.com/…", "file": "/path/to/holidays.pdf", "sha256": "actual digest"}
  },
  "events": [{"date": "2025-01-26", "status": "CLOSED", "source_id": "holidays"}]
}
```

Events may be `CLOSED`, `SPECIAL`, or `SPECIAL_PENDING`. Each local source file must be saved, reviewed, and hashed by the researcher. The builder does not retrieve provider data or bypass access restrictions.

## Dataset manifest and rights

```json
{
  "mode": "RESEARCH", "dataset_kind": "REAL", "seed": 7,
  "sources": {
    "PRICE_PROVIDER": {
      "source_url": "https://price.example/terms", "license_status": "VERIFIED_FOR_RESEARCH",
      "rights_attestation": "Exact grant and dataset version",
      "permitted_operations": ["read", "train", "evaluate"],
      "model_commercialization_allowed": false
    },
    "NEWS_PROVIDER": {
      "source_url": "https://news.example/terms", "license_status": "VERIFIED_FOR_RESEARCH",
      "rights_attestation": "Separate news grant and dataset version",
      "permitted_operations": ["read", "train", "evaluate"],
      "model_commercialization_allowed": false
    }
  },
  "securities": [{"symbol": "RELIANCE", "security_key": "NSE_EQ|INE002A01018"}],
  "bars": "bars.csv", "news": "news.csv",
  "calendar_manifest": "/path/to/calendar-output/calendar_manifest.json"
}
```

Paths may be absolute or relative to the dataset manifest. All rows must use declared securities and providers, with matching per-provider licence status. A manifest is the researcher's assertion of rights, **not automatic legal verification**. Research rights do not establish public display, redistribution, or model commercialization rights. The command rejects `PUBLIC` mode; current public controllers do not serve historical research tables.

## Input columns and time gates

`bars.csv` requires `security_key,session_date,provider,source_url,license_status,revision_id,supersedes_revision_id,close_price,adjusted_close,adjustment_method,adjustment_factor,corporate_action_ref,adjustment_status,quality,corporate_action_ambiguous,available_at,first_ingested_at,adjustment_version_at,adjustment_ingested_at`. Only finite positive closes with `VERIFIED` adjustment and quality, an explicit adjustment method, and `corporate_action_ambiguous=false` qualify. More than one provider for a security/session is an error; multiple versions from one provider are selected at each historical cutoff by actual adjustment availability and ingestion. Current and lagged bars must have been available and actually ingested by the sample cutoff, including the **exact adjustment version**. The target-session bar must qualify by 18:00 IST on that session. Raw poller ticks never substitute for adjusted daily bars.

`news.csv` requires `security_key,article_id,story_id,publisher,provider,source_url,content_revision_id,supersedes_content_revision_id,source_content_hash,content_available_at,content_ingested_at,published_at,provider_available_at,first_ingested_at,license_status,match_quality,sentiment_score,sentiment_model,sentiment_model_version,sentiment_revision_id,sentiment_computed_at,sentiment_available_at,sentiment_ingested_at,sentiment_model_trained_through`. An unscored new content revision has empty sentiment fields and temporarily removes the old score from features until that content is scored. Every timestamp needs a timezone. Publication, provider availability, actual first ingestion, content revision, sentiment generation, and model training cutoff must precede the research cutoff. Revised sentiment is selected as of that cutoff; ambiguous revisions fail. Syndicated articles sharing a story ID count once at the story's first **usable** score time. Missing story IDs, unclear company matches, unavailable timestamps, and nonfinite/out-of-range scores cannot contribute. Backfills retain actual ingestion times; publication or guessed vendor times cannot substitute.

The feature cutoff is **18:00 IST** on an NSE session. Price features are 1, 3, and 5-session adjusted returns. News features are unique-story and publisher counts, score mean and dispersion, publication-age-weighted mean, and change from the preceding three-session window. A story enters a window when its first usable sentiment score exists; an old article ingested late keeps its older publication-age weight. The binary label is the sign of the next verified NSE session's adjusted close-to-close return; flat targets are excluded. Missing sessions, pending specials, unresolved corporate actions, stale adjustment versions, and unavailable inputs reject a sample.

## Evaluation and outputs

Candidate trading dates, rather than accepted samples, define 60% training, 20% validation, and 20% untouched holdout periods. All securities on a date stay together. Labels reaching a later period are purged from the preceding period. Evaluation requires at least 80 candidate dates, 40 accepted training rows, 15 validation rows, 15 holdout rows, and both classes in training and validation. Otherwise the report says `UNAVAILABLE`.

All five models use the same accepted rows: training frequency, Laplace-smoothed training frequency conditioned on prior-session direction, price-only logistic regression, news-only logistic regression, and combined logistic regression. Features and hyperparameters are fixed in code; there is **no hyperparameter search** or holdout-driven model choice. Standardization fits on training rows; logistic calibration fits on validation rows. Brier score, clipped log loss, accuracy at 0.5, calibration bands, per-symbol/per-month scores, and sample coverage are reported. Overall coverage uses candidate security-date pairs as denominator; holdout coverage uses holdout candidate pairs. Neither is live forecast coverage.

The local output contains `report.json` and `samples.jsonl`. The report records source policies, input/calendar/manifest/pipeline hashes, Python/NumPy versions, hyperparameters, seed, and sample counts. Training uses deterministic zero initialization; the seed is recorded but has no effect on the current model. Tested with Python 3.14.3 and NumPy 2.4.2.

## Frozen synthetic experiment

`test_full_synthetic_experiment_matches_frozen_numbers` generates 110 synthetic sessions and checks all five models on 21 synthetic holdout rows. These expected values are **regression checks only**:

| Synthetic model | Brier | Log loss | Accuracy |
| --- | ---: | ---: | ---: |
| Frequency | 0.12253968 | 0.41050115 | 0.85714286 |
| Prior direction | 0.12023673 | 0.39984127 | 0.85714286 |
| Price only | 0.07291837 | 0.20404059 | 0.85714286 |
| News only | 0.12249059 | 0.41017306 | 0.85714286 |
| Combined | 0.07006567 | 0.20038121 | 0.85714286 |

These synthetic scores say nothing about real NSE predictability. A permitted, point-in-time dataset and a larger chronological holdout remain prerequisites for any market claim.

## M4.5 event research extension

`export.py --include-events` requires V7 and writes `entities.csv`, `runs.csv`, and `events.csv` alongside V5 news and bars. The manifest records `event_feature_schema_version=event-features-v1` and hashes every exported file. The Python pipeline validates that version and adds a sixth `combined_events` model on **the same accepted train, validation, and holdout observations** as the five existing baselines. The five baseline feature sets and scores remain unchanged.

The event lookback is the existing three-session news window, from 15:30 IST three confirmed sessions before the forecast session to 18:00 IST on the forecast session. Each event feature requires a selected V5 content revision with known publication, provider availability, first ingestion, content availability and content ingestion by cutoff; an attested V4-to-V5 content link and exact classification source URL, headline and story ID match; a strong, non-ambiguous V6 security association; a V7 classifier run; and all of that run's V6 event rows. Every classifier and association time must be both classified and ingested by cutoff. A run with zero events is a valid revision; an incomplete run contributes no event counts. The newest valid source content, association, and classifier run visible at each cutoff are selected. Sentiment clocks remain mandatory for the original sentiment features, but the event features do not use sentiment scores.

`earnings_event_count`, `regulatory_event_count`, and `corporate_action_event_count` count distinct story IDs with the relevant event category; corporate actions are dividend, split, bonus, merger/acquisition, or demerger. `event_story_count` counts distinct stories with any detected event. `distinct_publisher_count` counts publisher names for eligible articles, including syndicated coverage; it is **not a verified independent-publisher count**. `unknown_classification_count` counts source articles first available in the window without a complete, eligible classification by cutoff. Missing classifications never silently become current classifications. Counts default to zero only when no eligible row exists in the window. Event counts are information descriptors, not price-impact claims.

V4-only historical rows remain excluded by the existing legacy-gap safeguard. New M4.4 ingestion with known publication and provider-availability times now appends a matching V5 content revision and a database-validated, append-only V4/V5 link. The link has its own actual attestation clock; the exporter excludes only linked V4 rows from the legacy-gap count in event mode. Existing V4 rows are never backfilled. Metadata-only articles with unknown publication time remain V4-only and cannot enter these event features. A 2026 classifier run on an older article is visible no earlier than its actual 2026 ingestion.

The synthetic NLP evaluation data are under `src/test/resources/evaluation`; examples used to refine rules are under `src/test/resources/development`. `NewsIntelligenceEvaluationTest` writes counts and metrics to `target/news-intelligence-evaluation.json`. These examples check software behavior and cannot establish real-world headline accuracy or predictive value.

# Sentio: US 2017 data-feasibility pilot (offline package)

**Prepared 2026-12-14. This is a narrow retrospective research sanity check, not M5.12, not a production prediction, and not a replacement for `research/pipeline.py`.** It touches no Spring Boot application, database, frontend, NSE file, or deployment. The package uses only Python's standard library.

## Why this exists

NSE written data permissions are still pending. Sentio's existing M5.11 pipeline correctly refuses to backdate an archive that Sentio only ingested in 2026 into a supposed 2017 point-in-time prediction. Rather than turn off that gate, this package performs a separately labeled **retrospective** pilot on publicly described US equity data and provides an independent GDELT metadata *coverage audit*, not a news signal.

## Sources, verified limits, and rights

1. **Kaggle "Huge Stock Market Dataset"**, by Boris Marjanovic, is listed CC0 on its dataset page. It documents `Date,Open,High,Low,Close,Volume,OpenInt`, split/dividend adjustment, and coverage through **2017-11-10**. Source: <https://www.kaggle.com/datasets/borismarjanovic/price-volume-data-for-all-us-stocks-etfs>. It is *retrospectively adjusted*, with unknown historical adjustment revision/availability. It cannot establish what a 2016 analyst could have seen.
2. **AAPL mirror used for the preliminary result:** `keuperj/DATA` at <https://github.com/keuperj/DATA/blob/master/aapl.us.txt>. Git content blob SHA-1 (Git's canonical blob digest): **`26ccd86e42188ef7cb66c294486aa22b73a8c410`**; 428,286 UTF-8 bytes; 8,364 price rows from 1984-09-07 to 2017-11-10. *Important:* the original Kaggle AAPL file has **not** been byte-compared with this mirror. Do not silently call the mirror the certified original. One OHLC anomaly dated 2010-04-26 is outside the frozen study window.
3. **GDELT Project** permits unlimited academic/commercial reuse of its datasets, **with GDELT citation and link**: <https://www.gdeltproject.org/about.html>. This applies to GDELT metadata; it does **not** grant copyright permissions for linked publisher articles. Never fetch or store the article bodies under this pilot.
4. **GDELT 1.0 daily GKG**: archive pattern `https://data.gdeltproject.org/gkg/YYYYMMDD.gkg.csv.zip`, codebook <https://data.gdeltproject.org/documentation/GDELT-Global_Knowledge_Graph_Codebook.pdf>. The existing Sentio M5 manifest documents successful earlier retrieval of the 2017-01-03 daily archive (157,022 GKG nameset rows; archive SHA-256 `540382b3d2603ee4e9a120c73dc7bf2d2563280584f9d6c601aeb5e794dc757e`). That **does not mean** this separate workspace currently holds those bytes. A GKG 1.0 nameset groups articles and a daily `DATE` is **not** a verified publisher or Sentio ingestion instant.
5. **GDELT 2.1 15-minute GKG**: archive pattern `https://data.gdeltproject.org/gdeltv2/YYYYMMDDHHMMSS.gkg.csv.zip`, codebook <https://data.gdeltproject.org/documentation/GDELT-Global_Knowledge_Graph_Codebook-V2.1.pdf>. The GKG record ID encodes a batch time; still not historic Sentio ingestion evidence. Scripts require explicit format selection to prevent confusing daily 1.0 records with 15-minute 2.1 records.

## Reproduce price-only result

First download **only one small AAPL file** (rather than the ~257 MB full Kaggle dataset), or supply the original Kaggle ZIP yourself. On your Mac, from the Sentio repository root after placing this package under `research/us_fallback/`:

```bash
mkdir -p research/data/us_fallback research/output/us_fallback
curl -fL --retry 2 -o research/data/us_fallback/aapl.us.txt \
  https://raw.githubusercontent.com/keuperj/DATA/master/aapl.us.txt
python3 research/us_fallback/price_baselines.py \
  --input research/data/us_fallback/aapl.us.txt \
  --expected-blob-sha 26ccd86e42188ef7cb66c294486aa22b73a8c410 \
  --out research/output/us_fallback/aapl_2017_price_only.json
python3 -m unittest discover -s research/us_fallback/tests -v
```

**Only run after reviewing provenance.** `--expected-blob-sha` pins exact mirror bytes and will reject a changed mirror. `--input` also accepts the original Kaggle ZIP with `Stocks/aapl.us.txt` inside; omit `--expected-blob-sha` for original Kaggle bytes until the original source digest is independently established. All inputs remain local; the script performs **no network operations**.

### Frozen experiment contract

- Single issuer: AAPL (selection is survivorship-biased). Train prediction dates: **2016-01-04 to 2016-12-30**, with *both prediction and label dates required inside 2016*. Test prediction dates: **2017-01-03 to 2017-11-09**, also with both dates required inside the test window. This intentionally leaves 2017-11-10 outside the frozen holdout.
- Target: `close[next observed row] > close[today]`; exact ties count as not-up. A verified NYSE session calendar is **not** available. "Next" means next row in the file, *not* a proven next valid exchange session.
- At the hypothetical close of day `t`, previous day's return direction is observed; the target uses the *next* file date. All probability parameters are fitted **only** using 2016 labels; no 2017 labels are used for fitting.
- Constant baseline: `P(up) = (train_up + 1) / (train_n + 2)` (Laplace smoothed). Previous-day direction baseline: the same smoothed frequency conditioned on whether today's close exceeded the previous observed close.
- Compare Brier, log loss and directional accuracy on the same 2017 holdout. No search, tuning, or model-selection rule was applied to holdout outcomes. **Results are retrospective adjusted-price examples, not tradable point-in-time forecasts.**

### Observed preliminary result (GitHub mirror, not certified Kaggle bytes)

| Measure | Result |
| --- | ---: |
| Historical rows read | 8,364 |
| OHLC anomalies outside study window | 1 (2010-04-26) |
| 2016 training examples | 251 (132 "up") |
| 2017 holdout examples | 216 (123 "up") |
| Baseline estimated up probability | 0.5256917 |
| Conditional probability after prior up | 0.5333333 |
| Conditional probability after prior non-up | 0.5166667 |
| Holdout Brier — constant | **0.24709177** |
| Holdout Brier — previous-day direction | **0.24782407** |
| Holdout log loss — constant / direction | 0.68732618 / 0.68879338 |
| Holdout accuracy — both | 56.94% (both predict up at threshold 0.5) |

The previous-day model was **worse**, not better. These results were calculated over live-retrieved GitHub file contents in a research session; the local script and its 5 unit tests were separately verified. Running the pinned source file through this script on the user's Mac is the reproducibility cross-check still needed.

## Optional GDELT issuer-coverage audit

Use this only if a GKG ZIP is already in your local research storage, or after a **bounded** archive retrieval consistent with GDELT's fair-use access. For the previously checked 2017-01-03 GKG 1.0 daily archive:

```bash
python3 research/us_fallback/gkg_coverage.py \
  --zip /absolute/path/to/20170103.gkg.csv.zip \
  --format gkg1-daily --issuer AAPL \
  --expected-archive-sha256 540382b3d2603ee4e9a120c73dc7bf2d2563280584f9d6c601aeb5e794dc757e \
  --out research/output/us_fallback/aapl_20170103_gkg_candidates.json
```

For a GKG 2.1 15-minute ZIP use `--format gkg2-15min` without the GKG 1.0 hash. This process streams compressed source metadata, matches reviewed organization aliases, deduplicates URLs and outputs a *candidate list* for human relevance assessment. Do **not** use these organization co-mentions or GKG tone as an issuer-specific news signal. One day of data is a coverage feasibility sample, not a 2017 backtest.

## Gates before calling it Sentio's first news/price experiment

1. Independently verify *original* US price-source bytes and rights, exchange calendar, corporate-action adjustment methodology, and source-version timing. No invented historic ingestion timestamps. Continue treating the current AAPL benchmark as retrospective.
2. Confirm the GDELT archive version and batch/publisher time semantics; label ambiguous or incidental issuer organizations from original URLs before using as an issuer-specific signal. No article-body redistribution.
3. Establish **many** consecutive overlapping trading sessions, source coverage and sufficient matched news days. Do not cherry-pick high-news days.
4. Fix the feature definition, lag, train/validation/test splits and publication/ingestion timestamp policy **before** looking at holdout outcomes. In particular, a historical GDELT archive imported now does not satisfy Sentio's strict `research/pipeline.py` point-in-time gate. Preserve that gate unchanged.
5. Evaluate on an untouched holdout against a price-only baseline, record Brier/calibration/coverage, and reject a "news helps" conclusion if it doesn't improve with sufficient evidence. No public signals or trading recommendation.

## Project handoff

- Main Sentio remains at GitHub merged checkpoint `3fa59bf...` (M5.11). No production code or frontend touched by this offline package.
- NSE signed application remains pending. Existing follow-up is scheduled for **2026-12-16**.
- Original GDELT 1.0 archive access was historically verified by the repo's M5 research manifest, **not by this execution environment**.
- This package was generated and tested outside the user's local Mac. The connected GitHub integration returned **403** on a new-branch creation attempt, so **these files were not pushed or committed**. The accompanying ZIP and Git patch can be applied locally without connecting any paid service.


## Semantic SEC follow-up

The [SEC item audit and reproduction instructions](SEMANTIC_RESULTS.md) document the research-only classification of original filing metadata. The [three-issuer preregistration](SEMANTIC_PROTOCOL.md) uses an earlier, separate holdout. Neither experiment changes Sentio's production application or its historical eligibility rules.

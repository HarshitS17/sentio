# Sentio

**Can news and corporate disclosures improve on price data alone when predicting whether an Indian stock will close higher next session?**

Sentio is an India-first financial research project focused on equities listed on the National Stock Exchange (NSE). It combines a workspace for inspecting articles, sentiment and price observations with an offline evaluator that reconstructs what was known at the end of each trading day.

**The question remains open.** An Indian study needs permission to use both news and price histories, verified adjustments for corporate actions and records of when each input became available. Sentio has yet to secure a dataset that meets all three conditions. The application publishes no forecasts or trading signals.

[Research design](docs/INDIA_PREDICTION_MVP.md) · [Offline evaluation](research/README.md) · [Local setup](sentio-ui/README.md) · [API contracts](API_CONTRACTS.md)

## What the evidence shows

| Study | Finding | What it establishes |
| --- | --- | --- |
| [India news coverage](research/M5_9_INDIA_NEWS_COVERAGE.md) | A GDELT RSS snapshot contained 4,839 entries. None passed the issuer checks for the five pilot securities. | The snapshot yielded no usable observations. It tells us little about coverage over longer periods. |
| [NSE import checks](research/M5_11_NSE_IMPORT_READINESS.md) | Synthetic price, corporate action and disclosure files exercised duplicate detection, corrections and receipt timestamps. | The import workflow can preserve revisions. Real NSE archival and processing permissions remain unresolved. |
| [US filing pilot](research/us_fallback/SEC_PILOT_RESULTS.json) | On 216 AAPL holdout days, adding a flag for SEC filings to the previous return direction worsened the Brier score from 0.247824 to 0.248119. Lower is better. | Only 16 days had the flag. The study used retrospectively adjusted prices and did not evaluate filing text or sentiment. |

The NSE importer has reviewed mappings for **RELIANCE, TCS, INFY, HDFCBANK and ICICIBANK**. The next step is to verify one permitted Indian source file end to end, including its origin, first receipt and any later corrections.

## How the experiment works

1. **Set the cutoff.** At 18:00 IST on each verified NSE trading day, estimate the probability that the next session’s adjusted close will exceed the current session’s adjusted close. Exclude flat returns, missing sessions and unresolved corporate actions.
2. **Reconstruct the inputs.** Use only the price adjustments, article versions, scores and event classifications available to Sentio by the cutoff. Count syndicated copies of a story once. A headline published at 17:55 but first received at 18:04 cannot inform that day’s estimate.
3. **Compare like with like.** Split candidate dates chronologically into 60% training, 20% validation and 20% holdout. Keep securities from the same date together and remove labels that cross split boundaries. Compare historical frequency, prior direction, price-only, news-only and combined models on the same observations. An optional sixth model adds [corporate event features](research/event_features.py).
4. **Measure the difference.** Report Brier score, log loss, calibration, directional accuracy and coverage. Before publishing any forecast, require an improvement over baselines on untouched data and in a prospective trial where predictions are recorded before outcomes are known.

The [data eligibility checks](research/readiness.py) distinguish retrospective analysis from point-in-time evaluation. Redistribution and commercial use require separate permission checks.

### Research on filing content

A [separate research checkpoint](https://github.com/HarshitS17/sentio/blob/56a652892ed06258bb483ffcdf4508b7ee4c6d44/research/FOUNDATION_RELEASE.md) tested whether the types of events reported in SEC filings improved forecasts. Across 747 observations from three US issuers, the study found no clear improvement over prices alone.

That checkpoint also explores a more basic question. Can Sentio extract a shareholder vote outcome and point to the exact text that supports it? On eight fresh filings, the prototype matched all 29 proposals but recovered only 3 of 20 declared outcomes. Reliable extraction remains an open problem.

## Run the research checks

From the repository root, use a Python environment compatible with the [pinned NumPy version](research/requirements.txt). These checks run on synthetic fixtures without a database or market feed.

```sh
python3 -m venv .venv
. .venv/bin/activate
python3 -m pip install -r research/requirements.txt
python3 -B -m unittest discover -s research -p 'test_pipeline.py' -v
python3 -B -m unittest discover -s research -p 'test_event_features.py' -v
python3 -B -m unittest discover -s research -p 'test_readiness.py' -v
```

Passing tests verify software behavior. For an experiment with authorized data, follow the [calendar, export and evaluation guide](research/README.md). The evaluator writes a local `report.json` and `samples.jsonl` with the results and underlying observations.

## Explore the application

The **Next.js workspace** displays source-linked news, raw price history, rolling sentiment and a browser-local watchlist. The default API catalog contains AAPL, TSLA, NVDA and MSFT, independently of the NSE research pilot. External polling is **off by default**. A fresh database can legitimately return empty results.

The **Spring Boot backend** with **WebFlux** uses Kafka for article processing, VADER for headline sentiment, PostgreSQL for durable observations and Redis for rolling summaries. REST serves stored observations and Server-Sent Events stream sentiment updates. A sentiment score describes the text. Only the offline evaluator tests whether it helps predict returns.

Follow the [local setup guide](sentio-ui/README.md) to start the Docker Compose services, apply Flyway migrations and run the API and frontend. Open the [local dashboard](http://localhost:3000/dashboard) or inspect the API directly.

```sh
curl http://localhost:8080/api/tickers
curl http://localhost:8080/api/health
curl http://localhost:8080/api/news
curl -N http://localhost:8080/api/sentiment/stream/AAPL
```

The stream can remain idle until an update arrives. See the [API contracts](API_CONTRACTS.md) for price history, filtering, pagination and unavailable-data responses.

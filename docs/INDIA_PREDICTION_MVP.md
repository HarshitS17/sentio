# Sentio India-first prediction MVP

Status: product and engineering decision record, 18 November 2026. No forecast is currently produced by Sentio.

## Objective

For an NSE-listed equity, estimate the probability that its next trading-day **adjusted close-to-close return** is positive, using only financial news available before a fixed prediction cutoff and price/market context available at that cutoff. Show the forecast beside its evidence, data freshness, model version, and measured out-of-sample performance. This is a probabilistic research signal, not a trading instruction.

BlackRock Aladdin is a broad investment and risk platform. Sentio's initial scope is one narrower, testable question: whether news adds predictive information for the next trading day in Indian equities.

## Market and coverage

- NSE is the primary price venue. Store BSE symbol/identifier as an alternate listing only after verified mapping to the same security. Use ISIN where available to avoid duplicate company pages.
- Begin with **20–30** liquid NSE names across sectors, selected from the current official NIFTY 50 constituent list. This is a target capacity, not a hardcoded list; membership and feed availability must be verified at launch and on index changes.
- Reserve at most **10** additional tracked slots for news-driven names. Admission requires a verified NSE security identifier, licensed/usable price feed, at least two independent attributable articles within a rolling window, and a minimum liquidity threshold chosen from actual data. Rank by distinct sources and sustained coverage, not headline count alone. An admission decision and its evidence should be logged.
- Reassess news-driven names daily; retain a page and its history after active collection stops. Cap active collection initially at **40** names and measure request rate, article quality, match precision, latency, and cost before expansion.
- The current application still configures AAPL, TSLA, NVDA, and MSFT. Do not switch its configuration until Indian news and price providers, symbol mappings, and data-use terms are verified. The Yahoo RSS feed list is positional and must be replaced with a ticker-keyed configuration before dynamic admission.

## Prediction contract

- **Cutoff:** one fixed time per NSE trading day, after the close and after provider publication delays have elapsed. Persist the exact cutoff timestamp and exchange calendar date. News published or ingested after cutoff cannot enter that day's features.
- **Target:** sign of the next session's adjusted close-to-close return. Exclude observations with unresolved splits, missing sessions, suspended trading, or unreliable adjusted prices. Keep the raw return for diagnostics.
- **Features:** article count, distinct publisher count, recency-weighted sentiment, positive/negative balance, sentiment dispersion, and change versus the prior window. Add lagged returns and market/sector context as a **separate baseline** to test whether news adds value.
- **Output:** ticker, exchange, prediction date, horizon, probability-up, model version, generated-at time, input cutoff, article/source count, feature/data status, and evaluation summary. Never display a probability from a model that has not passed the evaluation gate.
- **Status:** `INSUFFICIENT_DATA`, `STALE_INPUT`, `NOT_EVALUATED`, or `AVAILABLE`. An article's VADER score is an input feature; it is not itself a stock-movement prediction.

## Evaluation gate

1. Persist time-stamped adjusted daily prices and article provenance. Record ingestion time separately from publication time; use the later of the two to determine what Sentio actually knew at cutoff.
2. Build a reproducible training set with a time-ordered train/validation/test split and a final untouched holdout period. Group by trading date so the same market event cannot leak across splits. Recreate the forecast using only data available at each historical cutoff.
3. Compare a news model with simple baselines: unconditional up frequency, prior-day direction, and price/market-only features. Report Brier score, calibration by probability band, directional accuracy, coverage, and performance by symbol and period. Account for transaction costs before any trading-related claim.
4. Run the model in shadow mode on live data. Persist predictions before the target session and score them after the next adjusted close is available. Publish forecasts in the UI only if calibration and reliability beat the agreed baselines on untouched and shadow data.
5. Monitor feature drift, source outages, missing prices, and prediction coverage. Automatically withdraw an available forecast when required inputs are stale.

## Engineering sequence

1. Verify Phase 1B PostgreSQL news ingestion end to end. Its Docker-backed tests were previously skipped in this environment.
2. Select and document a permitted India price/news provider, exchange calendar, adjustment policy, and NSE/BSE/ISIN mapping. Verify current NIFTY 50 membership from NSE before choosing the first names. Price-data sharing terms need review for the intended public display.
3. Persist the existing Kafka `price-tick` stream idempotently, then add adjusted daily bars and an explicit data-quality state. Keep Redis as the latest-value cache.
4. Build historical article aggregates and a price-versus-sentiment view with real timestamps. Label correlation as observed association.
5. Implement the offline training/evaluation pipeline and shadow predictions. Only then define the public forecast API and UI.

## Decisions still needed

- Confirm data-provider rights, cost, attribution, delay, and historical depth for public display and model training.
- Define the exact after-close cutoff once provider latency and NSE exchange calendar handling are verified.
- Set minimum liquidity and news-source thresholds from measured pilot data, not arbitrary company popularity.
- Define the quantitative pass thresholds for model calibration and incremental value before a public forecast is shown.

## Sources reviewed

- [NSE NIFTY 50 overview and constituent download](https://betanseapi.nseindia.com/static/products-services/indices-nifty50-index)
- [SEBI norms for sharing real-time price data](https://www.sebi.gov.in/legal/circulars/may-2024/norms-for-sharing-of-real-time-price-data-to-third-parties_83572.html) and [2026 amendment](https://www.sebi.gov.in/web/?file=https%3A%2F%2Fwww.sebi.gov.in%2Fsebi_data%2Fattachdocs%2Fmay-2026%2F1778242522289.pdf)
- [BlackRock Aladdin Risk product description](https://www.blackrock.com/aladdin/platforms/products/aladdin-risk)

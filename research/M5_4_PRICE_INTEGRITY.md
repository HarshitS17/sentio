# M5.4 — Bokeh historical price integrity

**Scope:** offline, retrospective price-data audit only. No Sentio price import, forecast, model fit, or historical point-in-time claim was made. The standalone [audit script](price_integrity.py) does not call `pipeline.py` or `export.py`.

## Reproduce

```sh
python3 research/price_integrity.py
python3 -m unittest discover -s research -p 'test_price_integrity.py' -v
```

The original 294,246-byte `stocks.csv.gz` is stored under `research/data/bokeh/`. Its source is the [Bokeh sampledata repository](https://github.com/bokeh/bokeh_sampledata) at commit `d15511fb06b9bad0278af177bbcb82648764334c`, which identifies [Quandl WIKI Prices and public-domain provenance](https://github.com/bokeh/bokeh_sampledata/blob/main/licenses/README.md). The auditor requires compressed SHA-256 `5abadf99b2d394f920120a27de6f0df129859d71d4cfb0bf661bcc99446ab1fd` before parsing. A changed source fails before a report is written. The reproducible [JSON report](M5_4_PRICE_INTEGRITY.json) contains the pinned URL, hash, exact counts, checks, and findings. No network access is needed to rerun it.

## Verified results

| Check | Result |
| --- | --- |
| Source and schema | Hash matched; exact eight-column schema: `Ticker, Date, Open, High, Low, Close, Volume, Adj Close`. Full source: 12,154 rows across five tickers. |
| Audit scope | AAPL 3,270 rows; MSFT 3,270 rows; both 2000-03-01 through 2013-03-01. |
| Date integrity | Strict ticker/date order; no duplicate ticker/date pairs; no weekend dates. |
| Missing sessions | Zero dates missing from either ticker relative to the **AAPL/MSFT date union** of 3,270 dates. A separately sourced US exchange calendar was not available, so a date absent from *both* tickers cannot be detected. The report records `common_missing_exchange_sessions: null`. |
| Numeric integrity | No nonfinite or nonpositive OHLC/adjusted close/volume values; no OHLC range violations. |
| Apple split | [Apple's 2-for-1 split on 2005-02-28](https://investor.apple.com/faq/default.aspx) is consistent with the archive. As-traded close: 88.99 on 2005-02-25 and 44.86 on 2005-02-28. Retrospective adjusted close: 5.7182276557615 and 5.7651352430039. The adjusted/raw factor doubles across the event. Naive raw close return is −49.59%; split-normalized raw and adjusted-close returns both equal about +0.82%. These numbers validate arithmetic, not a trading signal. |

The auditor marks the dataset **not eligible for strict historical point-in-time use**. Bokeh explicitly says [its adjusted close includes later corporate actions](https://docs.bokeh.org/en/3.10.2/docs/reference/sampledata.html). The file has no dated dividend/split ledger, source revisions, adjustment publication times, or original Sentio ingestion times. Today's adjustment factor can describe a historical price but cannot be assigned to an older forecast cutoff. The 2014 Apple split is later than this archive's final trading date; a 2013 adjusted row may already reflect it.

## StockNet research boundary

[M5.3](M5_3_PROVIDER_RECOVERY.md) verified downloadable StockNet AAPL/MSFT prices through 2017, so a separately labeled **retrospective exploratory** alignment study could be technically possible. Its `Close` is already split-restated: AAPL 2013-03-01 is 61.495716, versus Bokeh's as-traded 430.47, exactly seven times larger. StockNet lacks a corporate-action ledger and historical price revisions. The [repository MIT license](https://github.com/yumoxu/stocknet-dataset/blob/master/LICENSE) does not settle upstream [Yahoo price](https://legal.yahoo.com/us/en/yahoo/terms/otos/index.html) and Twitter text rights. Resolve those rights before treating StockNet as an authorized training source; do not claim its retrospective files are live point-in-time data.

The Bokeh sample ends one month before [GDELT GKG coverage begins](https://gdeltproject.org/data.html), so this audit cannot support a news-price prediction experiment. Choosing AAPL and MSFT today also leaves survivorship bias. The next research milestone is a licensed 2013-or-later price history with as-traded bars, dated corporate actions, verified calendar, and auditable availability/revision times, paired with labeled issuer-specific news. Only then should the existing six-model research pipeline be evaluated on a common time-ordered holdout. India remains the eventual target market; a US result would validate methodology only.

## Regression verification

The complete Python research suite passed **34 tests, zero skips**; five are the new price-audit tests. The first complete Maven run executed 87 tests with one error in `HistoricalNewsPostgresTest`: PostgreSQL rejected a `news_entity_revisions` row under the pre-existing `news_entity_clock` constraint. That test passed when rerun alone, and the complete Maven rerun passed **87 tests, zero skips**. The intermittent clock error is a remaining test-reliability risk; it was not hidden or changed as part of this price audit.

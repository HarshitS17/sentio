# India historical-data readiness — 18 November 2026

## Provider feasibility

Classification separates documented capability from permission to use it in Sentio.

| Source | Classification | Verified facts | Unverified or unsuitable for current use |
| --- | --- | --- | --- |
| [NSE Data & Analytics](https://nsearchives.nseindia.com/s3fs-public/inline-files/NSE_Data_Sharing_and_Usage_Policy_0.pdf) | **UNVERIFIED for deployment** | Exchange policy covers historical, end-of-day, and corporate market data. Commercial use and redistribution are governed by a specific agreement. | No Sentio agreement or credentials. Storage, adjustment, training, display and retention rights have not been granted. |
| [Upstox Historical Candle V3](https://upstox.com/developer/api-documentation/v3/get-historical-candle-data/) | **VERIFIED ordinary OHLCV capability; UNSUITABLE as adjusted-price source** | Authenticated daily candles documented from January 2000, maximum ten years per daily request; [`50/second`, `500/minute`, `2000/30 minutes` standard API limits](https://upstox.com/developer/api-documentation/rate-limiting/). | Response documents OHLCV, not adjusted close. Storage, ML training, public display, redistribution and attribution rights are unverified. No credentials supplied. |
| [Twelve Data](https://support.twelvedata.com/en/articles/5332349-commercial-and-personal-usage) | **UNVERIFIED** | NSE instruments appear in its catalog; business plans allow some commercial use subject to exchange approval; individual plans prohibit redistribution and third-party display. | Confirm adjusted daily close for each pilot ISIN, historical depth, price tier, retention, training rights, Indian exchange license, display and attribution with vendor. No credentials supplied. |
| [NSE historical reports and corporate data](https://www.nseindia.com/all-reports/) | **VERIFIED source existence; UNVERIFIED usage rights** | NSE publishes security-wise OHLC reports and corporate-action material. Its adjusted 52-week high/low fields are not adjusted daily closes. | Obtain a license and a validated split/dividend/rights adjustment methodology before using these to create training closes. |
| [GDELT](https://www.gdeltproject.org/about.html) | **VERIFIED dataset reuse with attribution; UNVERIFIED as research feed** | GDELT datasets permit commercial use with citation/link. [DOC article-list](https://blog.gdeltproject.org/gdelt-doc-2-0-api-debuts/) provides article links and titles. | Publisher full text rights are separate. Current historical search depth, rate limits, reliable company matching, article completeness and backfill availability timestamps need evaluation. Do not assume old publication means Sentio observed it then. |
| [GDELT historical GKG files](https://data.gdeltproject.org/gkg/index.html) | **VERIFIED archive existence; UNVERIFIED research quality** | Dated archives are available for historical research and contain source references. | Files are large; entity disambiguation, deduplication and article-level point-in-time availability still need validation. |
| Existing Yahoo US RSS/price pollers | **UNSUITABLE for Indian historical training** | Existing live US functionality is retained. | No verified Indian historical adjusted-price or historical-news license. |

No production Indian adapter is enabled. The provider interfaces have no bean implementation because the prerequisite adjusted-price and usage rights are not established. The new stores can accept authorized imports and reject ambiguous or unlicensed research news. Fixture records in tests are synthetic and never counted as real coverage.

## Seven-stock pilot

The pilot names and ISINs come from the [official NIFTY 50 constituent CSV](https://nsearchives.nseindia.com/content/indices/ind_nifty50list.csv) retrieved 18 November 2026. These are identification records, not proof of historical membership. No permitted Indian historical provider or credentials have supplied data to Sentio. Consequently every real coverage field below is **unavailable**, rather than zero observed in a completed acquisition run.

| Symbol | ISIN | Daily-bar range | Adjusted validity | Missing sessions | Attributable articles / publishers | Match quality / cutoff availability | Freshness | Offline research |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| BHARTIARTL | INE397D01024 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| HDFCBANK | INE040A01034 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| ICICIBANK | INE090A01021 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| INFY | INE009A01021 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| RELIANCE | INE002A01018 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| SBIN | INE062A01020 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |
| TCS | INE467B01029 | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Unavailable | Not ready |

`PilotReadinessService` queries actual stored rows for bar range, adjusted count, attributable articles, unique stories, publisher count and first-observed live availability. For 2026 bar ranges it counts missing confirmed sessions between the first and last stored dates; pending special sessions produce an unknown result. On an empty migrated test database it reports `NO_DATA` for all seven, with null range/freshness/missing-session fields. In production, zero rows would mean only that Sentio has not acquired them, not that a provider lacks coverage.

## Model-training gate

Training is blocked on licensed adjusted prices (or licensed corporate actions and a validated adjustment method), documented point-in-time news availability, multi-year NSE calendar coverage and historical constituent membership. Current 2026-only calendar data cannot label older history. The current pilot is not an offline prediction dataset; no synthetic adjustment or model performance is claimed.

# API contracts

All ticker symbols are case-insensitive on input and normalized to uppercase. A valid symbol matches `[A-Z][A-Z0-9.-]{0,9}` after trimming whitespace. The configured `app.tickers` list is the source of truth. Configuration is normalized to uppercase and duplicate or malformed entries prevent application startup.

## `GET /api/tickers` (new)

Returns configured symbols in configuration order. No company name, exchange, sector, or price metadata is included because the backend has no verified source for those values.

```json
[
  { "symbol": "AAPL", "trackingStatus": "TRACKED" },
  { "symbol": "TSLA", "trackingStatus": "TRACKED" },
  { "symbol": "NVDA", "trackingStatus": "TRACKED" },
  { "symbol": "MSFT", "trackingStatus": "TRACKED" }
]
```

## Ticker validation errors

Invalid symbols return HTTP 400. Valid but unconfigured symbols return HTTP 404. Both use the stable JSON shape below:

```json
{ "code": "TICKER_UNTRACKED", "message": "Ticker GOOGL is not tracked." }
```

Invalid-symbol example: `{ "code": "INVALID_TICKER", "message": "Ticker symbol is invalid." }`.

Tracked symbols whose requested cached data is absent return HTTP 404 with `DATA_UNAVAILABLE`. The current Redis cache cannot distinguish data that has never been produced from data that expired, and it does not provide enough information to attribute absence to a particular upstream outage. The API therefore describes both as unavailable instead of claiming a more specific cause.

If Redis itself fails while serving a read, data endpoints return HTTP 503 with `DATA_SOURCE_UNAVAILABLE`. A Yahoo/RSS failure is not observable as a dedicated status today; it appears as unavailable data once no cached value exists.

## Existing endpoints (compatibility retained)

- `GET /api/health`: 200 when Redis and Kafka probes succeed; 503 when degraded.
- `GET /api/sentiment/summary`: configured ticker snapshots with available data; empty results remain an empty response.
- `GET /api/sentiment/snapshot/{ticker}`: existing snapshot body on success; 404 `TICKER_UNTRACKED`, `INVALID_TICKER`, or `DATA_UNAVAILABLE` otherwise.
- `GET /api/sentiment/stream/{ticker}`: existing SSE event shape for configured tickers; invalid/untracked symbols fail before a stream is created.
- `GET /api/price/{ticker}`: existing `PriceTick` body on success; structured 404 for untracked symbols or unavailable price data.
- `GET /api/price/full/{ticker}`: retains `ticker`, `price`, and `sentiment`; adds `priceStatus` and `sentimentStatus` (`AVAILABLE` or `UNAVAILABLE`). Missing values remain `null`, preserving the prior successful response shape while making absence explicit.

Example full response when no cache values exist:

```json
{
  "ticker": "AAPL",
  "price": null,
  "sentiment": null,
  "priceStatus": "UNAVAILABLE",
  "sentimentStatus": "UNAVAILABLE"
}
```

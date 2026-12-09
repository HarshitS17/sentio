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

## `GET /api/news` (new)

Returns persisted, scored article records. This endpoint does not use frontend mock data.

Query parameters:

- `ticker` — optional; case-insensitive and validated against `GET /api/tickers`.
- `sentiment` — optional `POSITIVE`, `NEGATIVE`, or `NEUTRAL`.
- `q` — optional case-insensitive literal substring search against title; maximum 200 characters.
- `from`, `to` — optional ISO-8601 instants; inclusive and applied to `publishedAt`. Articles without a publication timestamp remain in unbounded results but do not match either time filter.
- `limit` — optional; defaults to 20, allowed range 1–100.
- `cursor` — optional opaque URL-safe base64 keyset cursor returned as `nextCursor`.

Ordering is descending by publication time, falling back to ingestion time only for ordering when publication time is absent, then descending by stable `articleId`. The article's `publishedAt` remains null if the source did not provide it. Keyset pagination uses the same two sort fields, avoiding offset shifts when new articles arrive.

Example:

```http
GET /api/news?ticker=AAPL&sentiment=POSITIVE&q=earnings&from=2026-11-01T00:00:00Z&limit=20
```

```json
{
  "items": [
    {
      "articleId": "<64-character-sha256>",
      "ticker": "AAPL",
      "title": "Apple reports stronger quarterly earnings",
      "description": "...",
      "sourceUrl": "https://publisher.example/article",
      "sourceName": "Yahoo Finance",
      "publishedAt": "2026-11-04T09:30:00Z",
      "ingestedAt": "2026-11-04T09:31:00Z",
      "sentimentScore": 0.42,
      "sentimentLabel": "POSITIVE",
      "sentimentScoredAt": "2026-11-04T09:31:02Z",
      "sentimentModel": "VADER-Java/1.1.1"
    }
  ],
  "nextCursor": "<opaque-url-safe-cursor-or-null>"
}
```

No matches returns `{ "items": [], "nextCursor": null }`. Invalid ticker syntax returns 400 `INVALID_TICKER`; a valid but untracked filter returns 404 `TICKER_UNTRACKED`. Invalid sentiment, time, limit, or cursor returns 400 with `INVALID_SENTIMENT`, `INVALID_FROM`, `INVALID_TO`, `INVALID_TIME_RANGE`, `INVALID_LIMIT`, or `INVALID_CURSOR`. Database failures are not converted to an empty page and result in a server error.

## `GET /api/price/history/{ticker}` (new, raw observations)

Returns a newest-first array of persisted `price-tick` observations. Optional `limit` defaults to 100 and is restricted to 1–500. Optional inclusive `from` and `to` parameters are ISO-8601 instants applied to `observedAt`; `from > to` returns HTTP 400. Ticker validation follows the existing catalog rules. Each item contains `eventId`, `ticker`, `price`, `priceChange`, `changePercent`, `volume`, `observedAt`, and `ingestedAt`. `observedAt` is the existing poller's `fetchedAt` time, not a verified exchange timestamp. The result is an empty array before a tracked ticker has stored events. These are raw provider observations, **not adjusted daily bars**, and must not be used as next-session training labels.

The current event has no verified exchange, currency, provider event ID, or corporate-action adjustment fields. The store therefore does not invent those fields. A SHA-256 identity over ticker plus exact Kafka payload makes byte-for-byte replay idempotent; distinct payloads at the same timestamp remain distinct.

## Article identity and delivery behavior

`articleId` is a SHA-256 digest over ticker plus the source URL when present; if no URL exists, ticker plus normalized title and publication timestamp form the identity. This identity is the database primary key and the Redis rolling-window dedupe key. Missing source URL/source title are stored as null; publication time remains null when absent. `sourceName` is the RSS feed title when supplied by the feed.

The article and its sentiment are stored in one PostgreSQL row. The `sentiment-out` consumer inserts that row with `ON CONFLICT (article_id) DO NOTHING`, then updates the existing Redis window/snapshot, then acknowledges its Kafka offset. A crash before acknowledgement can redeliver: the database insert is idempotent and Redis replaces an existing row with the same article ID. PostgreSQL and Redis are not one distributed transaction, so the flow is at-least-once with idempotent replay, not exactly-once. After the configured processing retries fail, the current consumer publishes the original scored event to `sentiment-out-dlq` and acknowledges only after that DLQ publish succeeds; DLQ replay is an operational/manual task and is not automatic.

The raw-news processor still acknowledges only after `sentiment-out` publish succeeds. PostgreSQL persistence occurs downstream in the aggregator. Thus a successfully published sentiment event can wait in Kafka while PostgreSQL is down; the aggregator retries and does not acknowledge until persistence and Redis aggregation succeed, or the event is successfully placed in the DLQ.

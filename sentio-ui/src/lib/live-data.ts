import { TICKER_INFO } from './constants';
import { generateMockPrice, generateMockNewsForTicker } from './mock-data';
import type {
  HeadlineView,
  HealthComponent,
  HealthReport,
  SentimentLabel,
  SentimentSnapshot,
  TickerView,
} from '@/types';

/**
 * Adapters turning backend payloads into the view models the pages render, and —
 * critically — marking exactly which fields are fabricated.
 *
 * ── THE RULE THIS FILE ENFORCES ──────────────────────────────────────────────
 * A value that did not come from the backend must never be silently mixed into a
 * live view. Every row carries `isDemo` / `hasLivePrice` / `hasLiveSentiment`, and
 * pages render a "Demo Data" badge from those flags. The previous implementation
 * regenerated random numbers on a timer and labelled the result
 * "Live · updates every 3s", so a fully disconnected backend looked identical to
 * a working one.
 */

/** Maps the backend's SentimentLabel string onto the frontend union. */
export function toLabel(value: string | undefined): SentimentLabel {
  return value === 'POSITIVE' || value === 'NEGATIVE' ? value : 'NEUTRAL';
}

/**
 * Tickers used for the all-demo set. Kept small and identical to the backend's
 * default app.tickers so demo rows line up with what a real deployment shows.
 */
export const DEMO_TICKERS = ['AAPL', 'TSLA', 'NVDA', 'MSFT'] as const;

/** Static metadata for one ticker, guaranteed to exist. */
export function tickerMeta(ticker: string) {
  const info = TICKER_INFO[ticker];
  return {
    name: info?.name ?? ticker,
    color: info?.color ?? '#3B82F6',
    sector: info?.sector ?? 'Other',
    marketCap: info?.marketCap ?? 'N/A',
  };
}

/**
 * Builds one row per ticker. Live rows contain no price until /api/price responds.
 *
 * ── WHY PRICE IS DEMO HERE ───────────────────────────────────────────────────
 * /api/sentiment/summary returns sentiment snapshots only. Price lives behind
 * /api/price/{ticker}; until that endpoint returns, a live row shows no price.
 * Demo prices are used only in the explicit all-demo fallback.
 *
 * ── WHY WE DON'T PAD TO ALL 32 TICKERS ───────────────────────────────────────
 * If the backend has produced snapshots for 4 tickers, showing 32 rows (28 of
 * them invented) would imply coverage the pipeline does not have. When any live
 * data exists we render exactly what the backend reported.
 */
export function buildTickerViews(snapshots: SentimentSnapshot[]): TickerView[] {
  const liveByTicker = new Map(snapshots.map((s) => [s.ticker, s]));
  const tickers = liveByTicker.size > 0 ? [...liveByTicker.keys()] : [...DEMO_TICKERS];

  return tickers.map((ticker) => {
    const snapshot = liveByTicker.get(ticker);
    const demo = snapshot ? null : generateMockPrice(ticker);

    return {
      ticker,
      // Sentiment is real whenever a snapshot exists.
      sentiment: snapshot ? snapshot.rollingAverage : null,
      trend: snapshot ? toLabel(snapshot.trend) : ('NEUTRAL' as SentimentLabel),
      sampleCount: snapshot?.sampleCount ?? 0,
      sentimentUpdatedAt: snapshot?.generatedAt ?? null,
      hasLiveSentiment: Boolean(snapshot),

      // Price is filled by hydratePrices(); demo until then.
      price: demo?.price ?? null,
      change: demo?.change ?? null,
      changePercent: demo?.changePercent ?? null,
      volume: demo?.volume ?? null,
      priceUpdatedAt: null,
      hasLivePrice: false,

      // Demo if EITHER dimension is fabricated — live sentiment alone does not
      // make a row trustworthy when its price is invented.
      isDemo: !snapshot,
    } satisfies TickerView;
  });
}

/**
 * Fills prices from /api/price/{ticker}; it never replaces a missing live value
 * with a fabricated one.
 *
 * Kept separate from buildTickerViews because price and sentiment come from
 * different endpoints with different cadences (60s poll / 5min TTL vs 30s scrape
 * / 10min TTL), so they genuinely can be out of sync. Merging them would also
 * mean N extra requests whenever any page needed a price.
 */
export function hydratePrices(
  rows: TickerView[],
  prices: Map<
    string,
    { price: number; change: number; changePercent: number; volume: number; fetchedAt: string }
  >,
): TickerView[] {
  return rows.map((row) => {
    const live = prices.get(row.ticker);
    if (!live) return row;

    return {
      ...row,
      price: live.price,
      change: live.change,
      changePercent: live.changePercent,
      volume: live.volume,
      priceUpdatedAt: live.fetchedAt,
      hasLivePrice: true,
      isDemo: row.isDemo,
    };
  });
}

/**
 * Flattens the per-ticker `recentHeadlines` arrays from a summary response into
 * one chronological feed.
 *
 * The backend caps each ticker at 5 recent headlines, so a 4-ticker summary
 * yields up to 20 items. A ticker with no snapshot contributes nothing rather
 * than being padded with invented articles.
 */
export function deriveHeadlines(snapshots: SentimentSnapshot[], limit = 40): HeadlineView[] {
  const items = snapshots.flatMap((snapshot) =>
    (snapshot.recentHeadlines ?? []).map((result, index) => ({
      id: `${snapshot.ticker}-${result.timestamp}-${index}`,
      ticker: snapshot.ticker,
      headline: result.headline,
      compound: result.compound,
      label: toLabel(result.label),
      timestamp: result.timestamp,
      // The backend's SentimentResult does not carry the article URL, so we
      // cannot link out. Rendered as plain text rather than a dead link.
      sourceUrl: null,
      // VADER is rule-based and uncalibrated — it emits no confidence score.
      // Inventing one would misrepresent the model's actual output.
      confidence: null,
      isDemo: false,
    })),
  );

  return items
    .sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime())
    .slice(0, limit);
}

/**
 * Demo headlines, explicitly flagged. Used only when the API is unreachable, so
 * the page still demonstrates its layout — and the "Demo Data" badge is visible.
 */
export function demoHeadlines(limit = 24): HeadlineView[] {
  return [...DEMO_TICKERS]
    .flatMap((ticker) =>
      generateMockNewsForTicker(ticker, 6).map((item) => ({
        id: `demo-${ticker}-${item.id}`,
        ticker: item.ticker,
        headline: item.headline,
        compound: item.sentiment,
        label: toLabel(item.label),
        timestamp: item.timestamp,
        sourceUrl: null,
        confidence: item.confidence,
        isDemo: true,
      })),
    )
    .sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime())
    .slice(0, limit);
}
/**
 * Maps a /api/health report onto the dashboard's status strip.
 *
 * The strip previously hardcoded four green "operational" dots regardless of
 * reality. Each row now reflects a real probe, and anything we cannot verify is
 * rendered as unreachable rather than optimistically green.
 */
export function deriveHealthViews(report: HealthReport | null, isReachable: boolean): HealthComponent[] {
  if (!isReachable || !report) {
    return [
      { name: 'API Health', status: 'unreachable' },
      { name: 'Kafka Pipeline', status: 'unreachable' },
      { name: 'Redis Cache', status: 'unreachable' },
    ];
  }

  const byName = new Map(report.components.map((c) => [c.name, c.status]));
  const pick = (name: string): HealthComponent['status'] => byName.get(name) ?? 'unreachable';

  return [
    {
      name: 'API Health',
      status: report.status === 'operational' ? 'operational' : 'degraded',
    },
    { name: 'Kafka Pipeline', status: pick('kafka') },
    { name: 'Redis Cache', status: pick('redis') },
  ];
}

/**
 * Market-wide sentiment distribution across rows.
 *
 * Computed from actual `trend` values rather than invented percentages. Returns
 * zeros for an empty set; the caller must render the demo badge in that case.
 */
export function deriveDistribution(rows: TickerView[]): {
  bullish: number;
  bearish: number;
  neutral: number;
  total: number;
} {
  const total = rows.length;
  if (total === 0) return { bullish: 0, bearish: 0, neutral: 0, total: 0 };

  const bullish = rows.filter((r) => r.trend === 'POSITIVE').length;
  const bearish = rows.filter((r) => r.trend === 'NEGATIVE').length;

  return { bullish, bearish, neutral: total - bullish - bearish, total };
}

/**
 * Sentiment by sector, computed from live rows only.
 *
 * "volume" here is the number of scored headlines (the backend's sampleCount),
 * which is what the metric actually means — not share trading volume.
 */
export function deriveSectorSentiment(
  rows: TickerView[],
): { sector: string; sentiment: number; volume: number }[] {
  const bySector = new Map<string, { sum: number; count: number; volume: number }>();

  for (const row of rows) {
    if (!row.hasLiveSentiment || row.sentiment === null) continue;

    const sector = tickerMeta(row.ticker).sector;
    const entry = bySector.get(sector) ?? { sum: 0, count: 0, volume: 0 };

    entry.sum += row.sentiment;
    entry.count += 1;
    entry.volume += row.sampleCount;

    bySector.set(sector, entry);
  }

  return [...bySector.entries()]
    .map(([sector, { sum, count, volume }]) => ({
      sector,
      sentiment: sum / count,
      volume,
    }))
    .sort((a, b) => b.sentiment - a.sentiment);
}

/**
 * Mean sentiment across rows that actually have a live score.
 *
 * Returns null when nothing is live, so callers must handle "no data" explicitly
 * rather than rendering a fabricated 0.00.
 */
export function meanLiveSentiment(rows: TickerView[]): number | null {
  const scored = rows.filter((r) => r.hasLiveSentiment && r.sentiment !== null);
  if (scored.length === 0) return null;

  return scored.reduce((sum, r) => sum + (r.sentiment ?? 0), 0) / scored.length;
}

/** Total headlines scored across all live rows (sum of sampleCount). */
export function totalScoredHeadlines(rows: TickerView[]): number {
  return rows.reduce((sum, row) => sum + (row.hasLiveSentiment ? row.sampleCount : 0), 0);
}

/**
 * Sentiment timeline built from real scored headlines.
 *
 * ── WHY THIS IS NOT A 30-DAY HISTORY ────────────────────────────────────────
 * The old detail page rendered `generateMockSentimentHistory()`, a fabricated
 * 30-day curve, as though it were recorded data. The backend has no historical
 * store: Redis holds a rolling window of the last 50 results per ticker with a
 * 10-minute TTL, and nothing is persisted.
 *
 * So the chart now plots only what was actually scored — the headline timestamps
 * we genuinely received, bucketed by hour. That is a truthful (if short) history
 * that grows as the pipeline runs, instead of a convincing fabrication.
 */
export function buildSentimentTimeline(
  headlines: HeadlineView[],
  options: { bucketMs?: number } = {},
): { timestamp: string; score: number; samples: number }[] {
  const { bucketMs = 3_600_000 } = options; // 1-hour buckets

  if (headlines.length === 0) return [];

  const now = Date.now();
  const buckets = new Map<number, { sum: number; count: number }>();

  for (const item of headlines) {
    const at = new Date(item.timestamp).getTime();
    // Skip NaN and implausibly future timestamps (clock skew), which would
    // create a stray point far to the right and squash the chart's scale.
    if (Number.isNaN(at) || at > now + 60_000) continue;

    const bucket = Math.floor(at / bucketMs) * bucketMs;
    const entry = buckets.get(bucket) ?? { sum: 0, count: 0 };
    entry.sum += item.compound;
    entry.count += 1;
    buckets.set(bucket, entry);
  }

  return [...buckets.entries()]
    .map(([bucket, { sum, count }]) => ({
      timestamp: new Date(bucket).toISOString(),
      score: sum / count,
      samples: count,
    }))
    .sort((a, b) => new Date(a.timestamp).getTime() - new Date(b.timestamp).getTime());
}

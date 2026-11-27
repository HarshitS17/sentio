import type { SentimentResult, SentimentSnapshot, TickerView } from '../types';

const utc = new Intl.DateTimeFormat('en-GB', {
  year: 'numeric',
  month: 'short',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
  timeZone: 'UTC',
});

export function clock(value?: string | null) {
  return value && Number.isFinite(Date.parse(value))
    ? utc.format(new Date(value)) + ' UTC'
    : 'Unavailable';
}
export function old(value: string | null | undefined, minutes: number, now = Date.now()) {
  return !!value && now - Date.parse(value) >= minutes * 60000;
}
export function signed(value: number | null | undefined, digits = 3) {
  return value == null ? 'Unavailable' : (value > 0 ? '+' : '') + value.toFixed(digits);
}

export function deriveHeadlines(snapshots: SentimentSnapshot[]) {
  return snapshots
    .flatMap((s) => s.recentHeadlines)
    .sort(
      (a, b) =>
        (b.timestamp ? Date.parse(b.timestamp) : -Infinity) -
        (a.timestamp ? Date.parse(a.timestamp) : -Infinity),
    );
}
export function buildSentimentTimeline(headlines: SentimentResult[]) {
  const buckets = new Map<number, { sum: number; samples: number }>();
  for (const item of headlines) {
    if (item.compound == null || !item.timestamp) continue;
    const hour = Math.floor(Date.parse(item.timestamp) / 3600000) * 3600000;
    if (!Number.isFinite(hour)) continue;
    const bucket = buckets.get(hour) ?? { sum: 0, samples: 0 };
    bucket.samples++;
    bucket.sum += item.compound;
    buckets.set(hour, bucket);
  }
  return [...buckets]
    .sort(([a], [b]) => a - b)
    .map(([hour, b]) => ({
      id: String(hour),
      time: new Date(hour).toISOString(),
      value: b.sum / b.samples,
      samples: b.samples,
    }));
}

export type SortKey = 'symbol' | 'price' | 'change' | 'sentiment';
export function selectRows(rows: TickerView[], term: string, sort: SortKey, ascending: boolean) {
  const filtered = rows.filter((r) => r.ticker.includes(term.trim().toUpperCase()));
  const field = (row: TickerView) =>
    sort === 'price'
      ? row.quote?.regularMarketPrice
      : sort === 'change'
        ? row.quote?.regularMarketChangePercent
        : row.sentiment?.rollingAverage;
  return filtered.sort((a, b) => {
    if (sort === 'symbol') return a.ticker.localeCompare(b.ticker) * (ascending ? 1 : -1);
    const x = field(a),
      y = field(b);
    if (x == null || y == null)
      return Number(x == null) - Number(y == null) || a.ticker.localeCompare(b.ticker);
    return (x - y) * (ascending ? 1 : -1) || a.ticker.localeCompare(b.ticker);
  });
}

// Keep fractional quote precision while aligning ordinary reported prices to two places.
const priceFormatter = new Intl.NumberFormat('en-GB', { minimumFractionDigits: 2, maximumFractionDigits: 8 });
export function priceNumber(value: number) {
  if (Math.abs(value) >= 1e15) return String(value);
  return Number(value.toFixed(8)) === value ? priceFormatter.format(value) : String(value);
}

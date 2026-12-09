import type {
  HealthReport,
  NewsArticle,
  NewsPage,
  PriceHistoryItem,
  PriceTick,
  SentimentLabel,
  SentimentResult,
  SentimentSnapshot,
  TickerCatalogItem,
  TickerFullSnapshot,
} from '../types';

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw Error('Expected a record');
  return Object.fromEntries(Object.entries(value));
}

function required(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) throw Error('Missing identifier or title');
  return value;
}

function symbol(value: unknown, expected?: string) {
  const text = required(value);
  if (!/^[A-Z][A-Z0-9.-]{0,9}$/.test(text) || (expected && text !== expected))
    throw Error('Unexpected security');
  return text;
}

const text = (v: unknown) => (typeof v === 'string' && v.trim() ? v : null);
const number = (v: unknown) => (typeof v === 'number' && Number.isFinite(v) ? v : null);
const score = (v: unknown) => (typeof v === 'number' && Math.abs(v) <= 1 ? v : null);
const count = (v: unknown) => (typeof v === 'number' && Number.isSafeInteger(v) && v >= 0 ? v : null);
const price = (v: unknown) => (typeof v === 'number' && Number.isFinite(v) && v > 0 ? v : null);
export const instant = (v: unknown) =>
  typeof v === 'string' && /(?:Z|[+-]\d\d:\d\d)$/i.test(v) && Number.isFinite(Date.parse(v)) ? v : null;
export const label = (v: unknown): SentimentLabel | null =>
  v === 'POSITIVE' || v === 'NEGATIVE' || v === 'NEUTRAL' ? v : null;

export function list<T>(value: unknown, decode: (item: unknown) => T): T[] {
  if (!Array.isArray(value)) throw Error('Expected a list');
  return value.map((item) => decode(item));
}

export function corporateEvent(value: unknown, expected: string) {
  const row = record(value);
  symbol(row.symbol, expected);
  const url = new URL(required(row.source_url));
  const received = instant(row.first_seen_at);
  const published = instant(row.published_at);
  if (row.provenance_kind !== 'OFFICIAL' || url.protocol !== 'https:' || !received ||
      (row.published_at != null && !published)) throw Error('Invalid disclosure provenance');
  return {
    id: required(row.id), title: required(row.title), category: required(row.event_type),
    source: required(row.source), url: url.href, attribution: required(row.attribution), received, published,
  };
}

export function catalog(value: unknown): TickerCatalogItem[] {
  return list(value, (item) => {
    const r = record(item);
    if (r.trackingStatus !== 'TRACKED') throw Error('Unknown catalog status');
    return { symbol: symbol(r.symbol), trackingStatus: 'TRACKED' };
  });
}

export function quote(value: unknown, expected: string): PriceTick {
  const r = record(value);
  return {
    ticker: symbol(r.ticker, expected),
    regularMarketPrice: price(r.regularMarketPrice),
    regularMarketChange: number(r.regularMarketChange),
    regularMarketChangePercent: number(r.regularMarketChangePercent),
    regularMarketVolume: count(r.regularMarketVolume),
    fetchedAt: instant(r.fetchedAt),
  };
}

function headline(value: unknown, ticker: string): SentimentResult {
  const r = record(value);
  return {
    ticker: symbol(r.ticker ?? ticker, ticker),
    articleId: text(r.articleId),
    headline: required(r.headline),
    compound: score(r.compound),
    label: label(r.label),
    timestamp: instant(r.timestamp),
    sourceUrl: text(r.sourceUrl),
  };
}

export function snapshot(value: unknown, expected?: string): SentimentSnapshot {
  const r = record(value);
  const ticker = symbol(r.ticker, expected);
  return {
    ticker,
    rollingAverage: score(r.rollingAverage),
    trend: label(r.trend),
    sampleCount: count(r.sampleCount),
    generatedAt: instant(r.generatedAt),
    recentHeadlines: list(r.recentHeadlines ?? [], (item) => headline(item, ticker)),
  };
}

export function full(value: unknown, ticker: string): TickerFullSnapshot {
  const r = record(value);
  return {
    ticker: symbol(r.ticker, ticker),
    price: r.price == null || r.priceStatus === 'UNAVAILABLE' ? null : quote(r.price, ticker),
    sentiment:
      r.sentiment == null || r.sentimentStatus === 'UNAVAILABLE' ? null : snapshot(r.sentiment, ticker),
  };
}

export function history(value: unknown, ticker: string): PriceHistoryItem[] {
  return list(value, (item) => {
    const r = record(item);
    return {
      ticker: symbol(r.ticker, ticker),
      eventId: required(r.eventId),
      price: price(r.price),
      observedAt: instant(r.observedAt),
      ingestedAt: instant(r.ingestedAt),
    };
  });
}

export function news(value: unknown, expected?: string): NewsPage {
  const page = record(value);
  if (page.nextCursor != null && typeof page.nextCursor !== 'string')
    throw Error('Invalid pagination cursor');
  const items = list(page.items, (item): NewsArticle => {
    const r = record(item);
    return {
      articleId: required(r.articleId),
      ticker: symbol(r.ticker, expected),
      title: required(r.title),
      sourceUrl: text(r.sourceUrl),
      sourceName: text(r.sourceName),
      publishedAt: instant(r.publishedAt),
      ingestedAt: instant(r.ingestedAt),
      sentimentScoredAt: instant(r.sentimentScoredAt),
      sentimentModel: text(r.sentimentModel),
      sentimentScore: score(r.sentimentScore),
      sentimentLabel: label(r.sentimentLabel),
    };
  });
  return { items, nextCursor: text(page.nextCursor) };
}

export function health(value: unknown): HealthReport {
  const r = record(value);
  if (r.status !== 'degraded' && r.status !== 'operational') throw Error('Invalid probe');
  return {
    status: r.status,
    components: list(r.components, (item) => {
      const c = record(item);
      if (c.status !== 'operational' && c.status !== 'unreachable' && c.status !== 'degraded')
        throw Error('Invalid probe');
      return { name: required(c.name), status: c.status };
    }),
  };
}

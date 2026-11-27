export type SentimentLabel = 'POSITIVE' | 'NEGATIVE' | 'NEUTRAL';

export interface PriceTick {
  ticker: string;
  regularMarketPrice: number | null;
  regularMarketChange: number | null;
  regularMarketChangePercent: number | null;
  regularMarketVolume: number | null;
  fetchedAt: string | null;
}

export interface SentimentResult {
  ticker: string;
  articleId: string | null;
  headline: string;
  compound: number | null;
  label: SentimentLabel | null;
  timestamp: string | null;
  sourceUrl: string | null;
}

export interface SentimentSnapshot {
  ticker: string;
  rollingAverage: number | null;
  trend: SentimentLabel | null;
  sampleCount: number | null;
  recentHeadlines: SentimentResult[];
  generatedAt: string | null;
}

export interface TickerFullSnapshot {
  ticker: string;
  price: PriceTick | null;
  sentiment: SentimentSnapshot | null;
}

export interface TickerCatalogItem {
  symbol: string;
  trackingStatus: 'TRACKED';
}

export interface NewsArticle {
  articleId: string;
  ticker: string;
  title: string;
  sourceUrl: string | null;
  sourceName: string | null;
  publishedAt: string | null;
  ingestedAt: string | null;
  sentimentScore: number | null;
  sentimentLabel: SentimentLabel | null;
  sentimentScoredAt: string | null;
  sentimentModel: string | null;
}

export interface NewsPage {
  items: NewsArticle[];
  nextCursor: string | null;
}

export interface PriceHistoryItem {
  eventId: string;
  ticker: string;
  price: number | null;
  observedAt: string | null;
  ingestedAt: string | null;
}

export interface HealthReport {
  status: 'operational' | 'degraded';
  components: { name: string; status: 'operational' | 'unreachable' | 'degraded' }[];
}

export type DataState = 'loading' | 'available' | 'stale' | 'error';
export interface TickerView {
  ticker: string;
  quote: PriceTick | null;
  sentiment: SentimentSnapshot | null;
  quoteState: DataState;
}

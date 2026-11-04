export interface PriceTick {
  ticker: string;
  regularMarketPrice: number;
  regularMarketChange: number;
  regularMarketChangePercent: number;
  regularMarketVolume: number;
  fetchedAt: string;
}

export type SentimentLabel = 'POSITIVE' | 'NEGATIVE' | 'NEUTRAL';

export interface SentimentResult {
  ticker: string;
  headline: string;
  compound: number;
  label: SentimentLabel;
  timestamp: string;
}

export interface SentimentSnapshot {
  ticker: string;
  rollingAverage: number;
  trend: string;
  sampleCount: number;
  recentHeadlines: SentimentResult[];
  generatedAt: string;
}

export interface TickerFullSnapshot {
  ticker: string;
  price: PriceTick | null;
  sentiment: SentimentSnapshot | null;
  priceStatus?: 'AVAILABLE' | 'UNAVAILABLE';
  sentimentStatus?: 'AVAILABLE' | 'UNAVAILABLE';
}

export interface TickerCatalogItem {
  symbol: string;
  trackingStatus: 'TRACKED';
}

export interface NavItem {
  icon: string;
  label: string;
  href: string;
  badge?: string;
}

export interface SystemStatus {
  name: string;
  status: 'operational' | 'degraded' | 'outage';
  latency?: number;
}

export interface HealthReport {
  status: 'operational' | 'degraded';
  timestamp: string;
  components: HealthComponent[];
}

export interface HealthComponent {
  name: string;
  status: 'operational' | 'degraded' | 'unreachable' | 'connecting' | 'reconnecting';
}

export interface TickerView {
  ticker: string;
  sentiment: number | null;
  trend: SentimentLabel;
  sampleCount: number;
  sentimentUpdatedAt: string | null;
  hasLiveSentiment: boolean;
  price: number | null;
  change: number | null;
  changePercent: number | null;
  volume: number | null;
  priceUpdatedAt: string | null;
  hasLivePrice: boolean;
  isDemo: boolean;
}

export interface HeadlineView {
  id: string;
  ticker: string;
  headline: string;
  compound: number;
  label: SentimentLabel;
  timestamp: string;
  sourceUrl: string | null;
  confidence: number | null;
  isDemo: boolean;
}

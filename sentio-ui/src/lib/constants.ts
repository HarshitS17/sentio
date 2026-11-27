import { LayoutDashboard, TrendingUp, Newspaper, Star, BookOpen } from 'lucide-react';

export const API_BASE_URL = (process.env.NEXT_PUBLIC_API_URL ?? 'http://localhost:8080').replace(
  /\/+$/,
  '',
);
export const API_IS_INSECURE =
  typeof window !== 'undefined' &&
  window.location.protocol === 'https:' &&
  API_BASE_URL.startsWith('http://');

export const API_ENDPOINTS = {
  health: `${API_BASE_URL}/api/health`,
  tickers: `${API_BASE_URL}/api/tickers`,
  news: `${API_BASE_URL}/api/news`,
  price: (ticker: string) => `${API_BASE_URL}/api/price/${ticker}`,
  fullSnapshot: (ticker: string) => `${API_BASE_URL}/api/price/full/${ticker}`,
  sentimentSnapshot: (ticker: string) => `${API_BASE_URL}/api/sentiment/snapshot/${ticker}`,
  sentimentSummary: `${API_BASE_URL}/api/sentiment/summary`,
  sentimentStream: (ticker: string) => `${API_BASE_URL}/api/sentiment/stream/${ticker}`,
};

export const SENTIMENT_COLORS = {
  POSITIVE: '#22C55E',
  NEGATIVE: '#EF4444',
  NEUTRAL: '#F59E0B',
};

export const NAV_ITEMS = [
  { name: 'Overview', href: '/dashboard', icon: LayoutDashboard },
  { name: 'Securities', href: '/dashboard/stocks', icon: TrendingUp },
  { name: 'News intelligence', href: '/dashboard/news', icon: Newspaper },
  { name: 'Research scope', href: '/dashboard/analytics', icon: BookOpen },
  { name: 'Watchlist', href: '/dashboard/watchlist', icon: Star },
];

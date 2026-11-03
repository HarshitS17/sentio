'use client';

import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchHealth, fetchPrice, fetchSentimentSummary, type FetchFailureReason } from '@/lib/api';
import { buildTickerViews, demoHeadlines, deriveHeadlines, deriveHealthViews, hydratePrices } from '@/lib/live-data';
import { API_BASE_URL, API_IS_INSECURE } from '@/lib/constants';
import type { HeadlineView, HealthComponent, HealthReport, TickerView } from '@/types';

export type DataSource = 'loading' | 'live' | 'stale' | 'demo' | 'unavailable';

export interface LiveDataState {
  dataSource: DataSource;
  isDemo: boolean;
  reason: string | null;
  error: FetchFailureReason | null;
  insecureUrl: boolean;
  apiUrl: string;
  rows: TickerView[];
  headlines: HeadlineView[];
  healthComponents: HealthComponent[];
  healthReachable: boolean;
  lastUpdatedAt: string | null;
}

const SUMMARY_POLL_MS = 30_000;
const PRICE_POLL_MS = 60_000;

function readHealth(result: Awaited<ReturnType<typeof fetchHealth>>): {
  report: HealthReport | null;
  reachable: boolean;
} {
  if (result.status === 'ok') return { report: result.data, reachable: true };
  if (result.status === 'empty' && result.detail && typeof result.detail === 'object') {
    const body = result.detail as Partial<HealthReport>;
    if (Array.isArray(body.components)) {
      return { report: body as HealthReport, reachable: true };
    }
  }
  return { report: null, reachable: false };
}

function priceFields(price: Awaited<ReturnType<typeof fetchPrice>>) {
  if (!price) return null;
  return {
    price: price.regularMarketPrice,
    change: price.regularMarketChange,
    changePercent: price.regularMarketChangePercent,
    volume: price.regularMarketVolume,
    fetchedAt: price.fetchedAt,
  };
}

export function useLiveData(): LiveDataState {
  const [dataSource, setDataSource] = useState<DataSource>('loading');
  const [reason, setReason] = useState<string | null>(null);
  const [error, setError] = useState<FetchFailureReason | null>(null);
  const [rows, setRows] = useState<TickerView[]>([]);
  const [headlines, setHeadlines] = useState<HeadlineView[]>([]);
  const [healthComponents, setHealthComponents] = useState<HealthComponent[]>([
    { name: 'API Health', status: 'connecting' },
    { name: 'Kafka Pipeline', status: 'connecting' },
    { name: 'Redis Cache', status: 'connecting' },
  ]);
  const [healthReachable, setHealthReachable] = useState(false);
  const [lastUpdatedAt, setLastUpdatedAt] = useState<string | null>(null);

  const activeRef = useRef(false);
  const summaryInFlightRef = useRef(false);
  const priceInFlightRef = useRef(false);
  const hasLiveSummaryRef = useRef(false);
  const tickerRef = useRef<string[]>([]);

  const refreshPrices = useCallback(async (tickers: string[]) => {
    if (!activeRef.current || priceInFlightRef.current || tickers.length === 0) return;
    priceInFlightRef.current = true;
    try {
      const entries = await Promise.all(tickers.map(async (ticker) => [ticker, priceFields(await fetchPrice(ticker))] as const));
      if (!activeRef.current) return;
      const prices = new Map(entries.filter((entry): entry is readonly [string, NonNullable<(typeof entry)[1]>] => entry[1] !== null));
      setRows((current) => hydratePrices(current, prices));
    } finally {
      priceInFlightRef.current = false;
    }
  }, []);

  const load = useCallback(async () => {
    if (!activeRef.current || summaryInFlightRef.current) return;
    summaryInFlightRef.current = true;
    try {
      const [summaryResult, healthResult] = await Promise.all([fetchSentimentSummary(), fetchHealth()]);
      if (!activeRef.current) return;

      const health = readHealth(healthResult);
      setHealthReachable(health.reachable);
      setHealthComponents(deriveHealthViews(health.report, health.reachable));

      if (summaryResult.status === 'ok') {
        const nextRows = summaryResult.data.length > 0 ? buildTickerViews(summaryResult.data) : [];
        const nextHeadlines = deriveHeadlines(summaryResult.data);
        tickerRef.current = nextRows.map((row) => row.ticker);
        setRows(nextRows);
        setHeadlines(nextHeadlines);
        setDataSource('live');
        setReason(nextRows.length === 0 ? 'The API is available; waiting for the pipeline to score its first headlines.' : null);
        setError(null);
        setLastUpdatedAt(new Date().toISOString());
        hasLiveSummaryRef.current = true;
        if (tickerRef.current.length > 0) void refreshPrices(tickerRef.current);
        return;
      }

      setError(summaryResult.reason);
      setReason(summaryResult.message);
      if (hasLiveSummaryRef.current) {
        // Keep the last real response visible and label it stale after a failed refresh.
        setDataSource('stale');
        return;
      }

      if (health.reachable && health.report?.status === 'operational') {
        setRows([]);
        setHeadlines([]);
        setDataSource('unavailable');
        return;
      }

      // When the backend is unavailable, the sample content remains usable but
      // every mock value is visibly marked as demo by the caller.
      const demoRows = buildTickerViews([]);
      tickerRef.current = [];
      setRows(demoRows);
      setHeadlines(demoHeadlines());
      setDataSource('demo');
    } catch (loadError) {
      if (!activeRef.current) return;
      setReason(loadError instanceof Error ? loadError.message : 'Unable to load dashboard data');
      setError('network');
      setDataSource(hasLiveSummaryRef.current ? 'stale' : 'demo');
      if (!hasLiveSummaryRef.current) {
        setRows(buildTickerViews([]));
        setHeadlines(demoHeadlines());
      }
    } finally {
      summaryInFlightRef.current = false;
    }
  }, [refreshPrices]);

  useEffect(() => {
    activeRef.current = true;
    queueMicrotask(() => void load());
    const summaryTimer = window.setInterval(() => void load(), SUMMARY_POLL_MS);
    const priceTimer = window.setInterval(() => void refreshPrices(tickerRef.current), PRICE_POLL_MS);

    return () => {
      activeRef.current = false;
      window.clearInterval(summaryTimer);
      window.clearInterval(priceTimer);
    };
  }, [load, refreshPrices]);

  return {
    dataSource,
    isDemo: dataSource === 'demo',
    reason,
    error,
    insecureUrl: API_IS_INSECURE,
    apiUrl: API_BASE_URL,
    rows,
    headlines,
    healthComponents,
    healthReachable,
    lastUpdatedAt,
  };
}

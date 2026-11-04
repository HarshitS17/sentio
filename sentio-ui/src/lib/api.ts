import type { PriceTick, TickerCatalogItem, TickerFullSnapshot, SentimentSnapshot, HealthReport } from '@/types';
import { API_ENDPOINTS } from '@/lib/constants';

export type FetchFailureReason = 'network' | 'server-error' | 'invalid-response';

export type FetchResult<T> =
  | { status: 'ok'; data: T }
  | { status: 'empty'; reason: 'server-error'; detail?: unknown; message: string }
  | { status: 'error'; reason: FetchFailureReason; message: string };

async function fetchJson<T>(url: string): Promise<FetchResult<T>> {
  try {
    const response = await fetch(url, { cache: 'no-store' });
    const body: unknown = await response.json().catch(() => undefined);

    if (!response.ok) {
      return {
        status: 'empty',
        reason: 'server-error',
        detail: body,
        message: `API returned HTTP ${response.status}`,
      };
    }
    if (body === undefined) {
      return { status: 'error', reason: 'invalid-response', message: 'API returned invalid JSON' };
    }
    return { status: 'ok', data: body as T };
  } catch (error) {
    return {
      status: 'error',
      reason: 'network',
      message: error instanceof Error ? error.message : 'Unable to reach the API',
    };
  }
}

export function fetchHealth(): Promise<FetchResult<HealthReport>> {
  return fetchJson(API_ENDPOINTS.health);
}

export function fetchTickers(): Promise<FetchResult<TickerCatalogItem[]>> {
  return fetchJson(API_ENDPOINTS.tickers);
}

export async function fetchPrice(ticker: string): Promise<PriceTick | null> {
  try {
    const response = await fetch(`${API_ENDPOINTS.price(encodeURIComponent(ticker))}`, { cache: 'no-store' });
    if (!response.ok) return null;
    return await response.json();
  } catch (error) {
    console.error(`Failed to fetch price for ${ticker}:`, error);
    return null;
  }
}

export async function fetchFullSnapshot(ticker: string): Promise<TickerFullSnapshot | null> {
  try {
    const response = await fetch(`${API_ENDPOINTS.fullSnapshot(encodeURIComponent(ticker))}`, { cache: 'no-store' });
    if (!response.ok) return null;
    return await response.json();
  } catch (error) {
    console.error(`Failed to fetch full snapshot for ${ticker}:`, error);
    return null;
  }
}

export async function fetchSentimentSnapshot(ticker: string): Promise<SentimentSnapshot | null> {
  try {
    const response = await fetch(`${API_ENDPOINTS.sentimentSnapshot(encodeURIComponent(ticker))}`, { cache: 'no-store' });
    if (!response.ok) return null;
    return await response.json();
  } catch (error) {
    console.error(`Failed to fetch sentiment snapshot for ${ticker}:`, error);
    return null;
  }
}

export async function fetchSentimentSummary(): Promise<FetchResult<SentimentSnapshot[]>> {
  try {
    const response = await fetch(API_ENDPOINTS.sentimentSummary, { cache: 'no-store' });
    const body: unknown = await response.json().catch(() => undefined);

    if (!response.ok) {
      return {
        status: 'empty',
        reason: 'server-error',
        detail: body,
        message: `API returned HTTP ${response.status}`,
      };
    }

    // WebFlux may serialize an empty Flux as an empty response body. Treat that
    // as a successful empty summary, not invalid JSON or an API outage.
    if (body === undefined || body === null) return { status: 'ok', data: [] };
    if (!Array.isArray(body)) {
      return { status: 'error', reason: 'invalid-response', message: 'Sentiment summary was not an array' };
    }

    return { status: 'ok', data: body as SentimentSnapshot[] };
  } catch (error) {
    return {
      status: 'error',
      reason: 'network',
      message: error instanceof Error ? error.message : 'Unable to reach the API',
    };
  }
}

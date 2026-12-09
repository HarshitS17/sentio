import { API_BASE_URL, API_ENDPOINTS, API_IS_INSECURE } from '@/lib/constants';
import * as decode from '@/lib/decode';
import type { PriceTick, SentimentLabel } from '@/types';

export type FetchResult<T> =
  | { status: 'ok'; data: T }
  | { status: 'error'; message: string; http?: number; code?: string };

async function read<T>(
  url: string,
  parse: (body: unknown) => T,
  signal?: AbortSignal,
  options: { emptyList?: boolean; health?: boolean } = {},
): Promise<FetchResult<T>> {
  if (API_IS_INSECURE) return { status: 'error', message: 'An HTTPS API connection is required.' };
  const controller = new AbortController();
  const cancel = () => controller.abort();
  signal?.addEventListener('abort', cancel, { once: true });
  if (signal?.aborted) cancel();
  const timeout = setTimeout(cancel, 10000);
  try {
    const response = await fetch(url, { cache: 'no-store', signal: controller.signal });
    const raw = await response.text();
    let body: unknown;
    try {
      body = raw.trim() ? JSON.parse(raw) : options.emptyList ? [] : null;
    } catch {
      return { status: 'error', message: 'The API returned unreadable data.', http: response.status };
    }
    if (!response.ok && !(options.health && response.status === 503)) {
      const code =
        body && typeof body === 'object' && 'code' in body && typeof body.code === 'string'
          ? body.code
          : undefined;
      return {
        status: 'error',
        message: `The API returned HTTP ${response.status}.`,
        http: response.status,
        code,
      };
    }
    try {
      return { status: 'ok', data: parse(body) };
    } catch {
      return { status: 'error', message: 'The API returned an unexpected data format.' };
    }
  } catch {
    return {
      status: 'error',
      message: controller.signal.aborted
        ? 'The request was interrupted or timed out.'
        : 'The API could not be reached.',
    };
  } finally {
    clearTimeout(timeout);
    signal?.removeEventListener('abort', cancel);
  }
}

export const fetchTickers = (signal?: AbortSignal) =>
  read(API_ENDPOINTS.tickers, decode.catalog, signal);
export const fetchHealth = (signal?: AbortSignal) =>
  read(API_ENDPOINTS.health, decode.health, signal, { health: true });
export const fetchSentimentSummary = (signal?: AbortSignal) =>
  read(API_ENDPOINTS.sentimentSummary, (b) => decode.list(b, decode.snapshot), signal, {
    emptyList: true,
  });
export const fetchFullSnapshot = (t: string, signal?: AbortSignal) =>
  read(API_ENDPOINTS.fullSnapshot(encodeURIComponent(t)), (b) => decode.full(b, t), signal);
export const fetchSentimentSnapshot = (t: string, signal?: AbortSignal) =>
  read(API_ENDPOINTS.sentimentSnapshot(encodeURIComponent(t)), (b) => decode.snapshot(b, t), signal);
export const fetchHistory = (t: string, signal?: AbortSignal) =>
  read(
    `${API_BASE_URL}/api/price/history/${encodeURIComponent(t)}?limit=100`,
    (b) => decode.history(b, t),
    signal,
    { emptyList: true },
  );

export async function fetchQuote(
  ticker: string,
  signal?: AbortSignal,
): Promise<FetchResult<PriceTick | null>> {
  const result = await read(
    API_ENDPOINTS.price(encodeURIComponent(ticker)),
    (b) => decode.quote(b, ticker),
    signal,
  );
  if (result.status === 'error' && result.http === 404 && result.code === 'DATA_UNAVAILABLE')
    return { status: 'ok', data: null } as const;
  return result;
}

export interface NewsQuery {
  ticker?: string;
  sentiment?: SentimentLabel;
  q?: string;
  cursor?: string;
  limit?: number;
  from?: string;
  to?: string;
}
export function fetchNews(query: NewsQuery = {}, signal?: AbortSignal) {
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query))
    if (value != null && value !== '') params.set(key, String(value));
  return read(`${API_ENDPOINTS.news}?${params}`, (b) => decode.news(b, query.ticker), signal);
}

export function fetchCorporateEvents(symbol: string, signal: AbortSignal) {
  return read(`${API_BASE_URL}/api/research/corporate-events?symbol=${encodeURIComponent(symbol)}&limit=10`,
    body => decode.list(body, item => decode.corporateEvent(item, symbol)), signal);
}

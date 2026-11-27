'use client';
import { useCallback } from 'react';
import { fetchQuote } from '@/lib/api';
import { useResource } from './use-resource';

export function usePricePolling(ticker: string | null, intervalMs = 30000) {
  const load = useCallback((signal: AbortSignal) => fetchQuote(ticker ?? '', signal), [ticker]);
  const result = useResource(ticker ? load : null, intervalMs);
  return {
    price: result.data,
    isLoading: result.state === 'loading',
    error: result.message ? new Error(result.message) : null,
  };
}

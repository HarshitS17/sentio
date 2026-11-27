'use client';
import { useCallback, useRef } from 'react';
import { useCatalog } from '@/components/layout/Catalog';
import { fetchQuote, fetchSentimentSummary } from '@/lib/api';
import { useResource } from './use-resource';
import type { PriceTick, TickerView } from '@/types';

export function useLiveData() {
  const catalog = useCatalog();
  const summary = useResource(fetchSentimentSummary, 30000);
  const symbols = catalog.data?.map((item) => item.symbol).join(',') ?? '';
  const previousQuotes = useRef(new Map<string, PriceTick | null>());
  const loadQuotes = useCallback(
    async (signal: AbortSignal) => {
      const entries = await Promise.all(
        symbols.split(',').map(async (symbol) => [symbol, await fetchQuote(symbol, signal)] as const),
      );
      const observations = new Map(
        entries.map(([symbol, result]) => {
          const quote =
            result.status === 'ok' ? result.data : (previousQuotes.current.get(symbol) ?? null);
          const state = result.status === 'ok' ? 'available' : quote ? 'stale' : 'error';
          return [symbol, { quote, state }] as const;
        }),
      );
      if (!signal.aborted)
        previousQuotes.current = new Map(
          [...observations].map(([symbol, item]) => [symbol, item.quote]),
        );
      return { status: 'ok', data: observations } as const;
    },
    [symbols],
  );
  const quotes = useResource(symbols ? loadQuotes : null, 60000);
  const bySymbol = new Map(summary.data?.map((item) => [item.ticker, item]));
  const rows: TickerView[] = (catalog.data ?? []).map(({ symbol }) => {
    const result = quotes.data?.get(symbol);
    return {
      ticker: symbol,
      sentiment: bySymbol.get(symbol) ?? null,
      quote: result?.quote ?? null,
      quoteState: result?.state ?? quotes.state,
    };
  });
  return { catalog, summary, quotes, rows };
}

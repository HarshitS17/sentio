'use client';
import { useEffect, useState } from 'react';
import { API_ENDPOINTS, API_IS_INSECURE } from '@/lib/constants';
import { snapshot } from '@/lib/decode';
import type { SentimentSnapshot } from '@/types';

type Status = 'connecting' | 'connected' | 'reconnecting' | 'unavailable';
export function useSentimentStream(ticker: string | null) {
  const [state, setState] = useState<{
    ticker: string;
    status: Status;
    data: SentimentSnapshot | null;
    error: string | null;
    received: number;
  } | null>(null);
  useEffect(() => {
    if (!ticker || API_IS_INSECURE) return;
    const symbol = ticker;
    let active = true;
    let attempt = 0;
    let source: EventSource | undefined;
    let timer: ReturnType<typeof setTimeout>;
    function status(value: Status, error: string | null = null) {
      setState((prev) => ({
        ticker: symbol,
        status: value,
        error,
        received: prev?.ticker === symbol ? prev.received : 0,
        data: prev?.ticker === symbol ? prev.data : null,
      }));
    }
    function connect() {
      if (!active) return;
      try {
        source = new EventSource(API_ENDPOINTS.sentimentStream(encodeURIComponent(symbol)));
      } catch {
        status('unavailable', 'The stream could not be opened.');
        return;
      }
      const current = source;
      current.onopen = () => {
        if (active && source === current) {
          status('connected');
          attempt = 0;
        }
      };
      current.addEventListener('sentiment-update', (event) => {
        if (!active || source !== current) return;
        try {
          const data = snapshot(JSON.parse(event.data), symbol);
          const received = Date.now();
          setState((prev) => {
            if (
              prev?.ticker === symbol &&
              prev.data?.generatedAt &&
              (!data.generatedAt || Date.parse(prev.data.generatedAt) >= Date.parse(data.generatedAt))
            )
              return prev;
            return { ticker: symbol, status: 'connected', error: null, data, received };
          });
        } catch {
          status('connected', 'An invalid stream update was ignored.');
        }
      });
      current.onerror = () => {
        if (!active || current !== source) return;
        current.close();
        source = undefined;
        status('reconnecting');
        timer = setTimeout(connect, Math.min(1000 * 2 ** attempt++, 30000));
      };
    }
    queueMicrotask(connect);
    return () => {
      active = false;
      clearTimeout(timer);
      source?.close();
    };
  }, [ticker]);
  return ticker && !API_IS_INSECURE && state?.ticker === ticker
    ? state
    : {
        data: null,
        status: ticker && !API_IS_INSECURE ? 'connecting' : 'unavailable',
        error: null,
        received: 0,
      };
}

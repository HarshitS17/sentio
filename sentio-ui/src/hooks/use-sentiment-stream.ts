'use client';

import { useEffect, useRef, useState } from 'react';
import type { SentimentSnapshot } from '@/types';
import { API_ENDPOINTS } from '@/lib/constants';

export type StreamStatus = 'connecting' | 'connected' | 'reconnecting' | 'unavailable';

export function useSentimentStream(ticker: string | null) {
  const [data, setData] = useState<SentimentSnapshot | null>(null);
  const [status, setStatus] = useState<StreamStatus>('connecting');
  const [error, setError] = useState<Error | null>(null);
  const eventSourceRef = useRef<EventSource | null>(null);
  const reconnectTimeoutRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const reconnectAttemptRef = useRef(0);

  useEffect(() => {
    let active = true;
    reconnectAttemptRef.current = 0;
    setTimeout(() => {
      if (!active) return;
      setData(null);
      setError(null);
      setStatus(ticker ? 'connecting' : 'unavailable');
    }, 0);

    const connect = () => {
      if (!ticker || !active) return;
      eventSourceRef.current?.close();

      try {
        const eventSource = new EventSource(API_ENDPOINTS.sentimentStream(encodeURIComponent(ticker)));
        eventSourceRef.current = eventSource;

        eventSource.onopen = () => {
          if (!active) return;
          setStatus('connected');
          setError(null);
          reconnectAttemptRef.current = 0;
        };

        eventSource.addEventListener('sentiment-update', (event) => {
          if (!active) return;
          try {
            setData(JSON.parse(event.data) as SentimentSnapshot);
          } catch {
            setError(new Error('The sentiment stream sent invalid JSON'));
          }
        });

        eventSource.onerror = () => {
          if (!active) return;
          eventSource.close();
          setStatus('reconnecting');
          setError(new Error('SSE connection lost; retrying'));
          const delay = Math.min(1000 * 2 ** reconnectAttemptRef.current, 30_000);
          reconnectAttemptRef.current += 1;
          reconnectTimeoutRef.current = setTimeout(connect, delay);
        };
      } catch (connectError) {
        if (!active) return;
        setStatus('unavailable');
        setError(connectError instanceof Error ? connectError : new Error('Unable to create SSE connection'));
      }
    };

    if (ticker) connect();

    return () => {
      active = false;
      if (reconnectTimeoutRef.current) clearTimeout(reconnectTimeoutRef.current);
      eventSourceRef.current?.close();
      eventSourceRef.current = null;
    };
  }, [ticker]);

  return { data, status, isConnected: status === 'connected', error };
}

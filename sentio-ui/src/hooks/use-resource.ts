'use client';

import { useEffect, useReducer, useState } from 'react';
import type { FetchResult } from '@/lib/api';
import type { DataState } from '@/types';

type Read<T> = (signal: AbortSignal) => Promise<FetchResult<T>>;
export interface Resource<T> {
  data: T | null;
  state: DataState;
  message: string | null;
  checked: string | null;
  retry: () => void;
}

// Retain successful values on a failed refresh only while the same query is selected.
export function useResource<T>(read: Read<T> | null, interval?: number): Resource<T> {
  const [revision, retry] = useReducer((n) => n + 1, 0);
  const [result, setResult] = useState<(Omit<Resource<T>, 'retry'> & { read: Read<T> }) | null>(null);
  useEffect(() => {
    if (!read) return;
    const controller = new AbortController();
    let pending = false;
    async function refresh(load: Read<T>) {
      if (pending || controller.signal.aborted) return;
      pending = true;
      try {
        const next = await load(controller.signal);
        if (controller.signal.aborted) return;
        if (next.status === 'ok') {
          setResult({
            read: load,
            data: next.data,
            state: 'available',
            checked: new Date().toISOString(),
            message: null,
          });
        } else {
          setResult((prev) => {
            const cached = prev?.read === load ? prev : null;
            return {
              read: load,
              state: cached?.checked ? 'stale' : 'error',
              data: cached?.data ?? null,
              checked: cached?.checked ?? null,
              message: next.message,
            };
          });
        }
      } finally {
        pending = false;
      }
    }
    queueMicrotask(() => void refresh(read));
    const timer = interval ? window.setInterval(() => void refresh(read), interval) : undefined;
    return () => {
      controller.abort();
      window.clearInterval(timer);
    };
  }, [read, interval, revision]);
  if (result && result.read === read) return { ...result, retry };
  return { state: 'loading', data: null, checked: null, message: null, retry };
}

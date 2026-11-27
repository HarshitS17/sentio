'use client';
import { useEffect, useState } from 'react';
import { useLiveData } from '@/hooks/use-live-data';
import { SecurityTable } from '@/components/shared/SecurityTable';
import { PageHeader, Panel } from '@/components/shared/Workspace';

const STORAGE_KEY = 'sentio.watchlist.v1';
export default function WatchlistPage() {
  const market = useLiveData();
  const [selected, setSelected] = useState<string[]>([]);
  const [ready, setReady] = useState(false);
  const [warning, setWarning] = useState('');
  useEffect(() => {
    function read() {
      try {
        const value: unknown = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? '[]');
        if (Array.isArray(value)) setSelected(value.filter((s): s is string => typeof s === 'string'));
      } catch {
        setWarning('Browser storage could not be read. Changes may last only for this session.');
      }
      setReady(true);
    }
    queueMicrotask(read);
    function sync(e: StorageEvent) {
      if (e.key === null || e.key === STORAGE_KEY) read();
    }
    window.addEventListener('storage', sync);
    return () => window.removeEventListener('storage', sync);
  }, []);
  function update(next: string[]) {
    setSelected(next);
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } catch {
      setWarning('Browser storage is unavailable. This change is held in memory.');
    }
  }
  const available = market.rows.filter((r) => !selected.includes(r.ticker));
  const saved = market.rows.filter((r) => selected.includes(r.ticker));
  return (
    <div className="page-stack">
      <PageHeader title="Watchlist" description="Securities saved in this browser." />
      {warning && (
        <p className="notice" role="status">
          {warning}
        </p>
      )}
      <Panel
        title="Saved securities"
        action={
          <select
            aria-label="Add a tracked symbol"
            value=""
            disabled={!ready || !available.length}
            onChange={(e) => {
              if (e.target.value) update([...selected, e.target.value]);
            }}
          >
            <option value="">Add a tracked symbol</option>
            {available.map((r) => (
              <option key={r.ticker}>{r.ticker}</option>
            ))}
          </select>
        }
      >
        {ready && selected.length > saved.length && (
          <p className="panel-body meta">
            Saved symbols outside the available catalog:{' '}
            {selected.filter((s) => !saved.some((r) => r.ticker === s)).join(', ')}.
          </p>
        )}
        <SecurityTable
          market={market}
          rows={saved}
          remove={(symbol) => update(selected.filter((s) => s !== symbol))}
        />
      </Panel>
    </div>
  );
}

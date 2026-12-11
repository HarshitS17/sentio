'use client';

import { useEffect, useState } from 'react';
import { fetchCorporateEvents } from '@/lib/api';

export function CorporateEvents() {
  const [symbol, select] = useState('RELIANCE');
  const [page, setPage] = useState<Awaited<ReturnType<typeof fetchCorporateEvents>> | null>(null);
  useEffect(() => {
    const request = new AbortController();
    fetchCorporateEvents(symbol, request.signal).then(result => {
      if (!request.signal.aborted) setPage(result);
    });
    return () => request.abort();
  }, [symbol]);
  return <section>
    <h2>Corporate disclosures</h2>
    <label>NSE issuer <select value={symbol} onChange={e => { setPage(null); select(e.target.value); }}>
      {['RELIANCE','TCS','INFY','HDFCBANK','ICICIBANK'].map(s => <option key={s}>{s}</option>)}
    </select></label>
    <div aria-live="polite">{page === null ? 'Loading disclosures…' : page.status === 'error'
      ? page.message : page.data.length === 0 ? 'No verified disclosures recorded.'
      : <ul>{page.data.map(row => <li key={row.id}>
          <a href={row.url}>{row.title}</a> · {row.category}
          <p>{row.source} · {row.attribution}</p>
          <p>{row.published ? `Published ${row.published}` : 'Publication time unknown'} · First seen {row.received}</p>
        </li>)}</ul>}</div>
  </section>;
}

'use client';
import { Suspense, useState } from 'react';
import { useSearchParams } from 'next/navigation';
import Link from 'next/link';
import { ArrowDown, ArrowUp, ArrowUpDown, ArrowUpRight, Search } from 'lucide-react';
import type { TickerView } from '@/types';
import type { useLiveData } from '@/hooks/use-live-data';
import { clock, old, priceNumber, selectRows, signed, type SortKey } from '@/lib/live-data';
import { ResourceNotice, State } from './Workspace';
import { SentimentBadge } from '../ui/SentimentBadge';

import { updateParams } from '@/lib/url';

function ObservationTime({ value, stale, expanded, label }: {
  value: string | null;
  stale: boolean;
  expanded: boolean;
  label: string;
}) {
  return (
    <>
      {stale && <small className="stale-flag">Stale</small>}
      {expanded && (
        <small className="observation-time">
          {value
            ? <>{label} <time dateTime={value} title={value}>{clock(value)}</time></>
            : label + ' time unavailable'}
        </small>
      )}
    </>
  );
}

function QuoteCell({ row, expanded }: { row: TickerView; expanded: boolean }) {
  const quote = row.quote;
  const missing = row.quoteState === 'loading' ? 'Loading…'
    : row.quoteState === 'error' ? 'Read failed' : 'Unavailable';
  return (
    <>
      {quote?.regularMarketPrice == null
        ? <span className="muted">{missing}</span>
        : <span>{priceNumber(quote.regularMarketPrice)}</span>}
      {quote && (
        <ObservationTime
          value={quote.fetchedAt}
          expanded={expanded}
          label="Fetched"
          stale={row.quoteState === 'stale' || old(quote.fetchedAt, 5)}
        />
      )}
    </>
  );
}

type Market = ReturnType<typeof useLiveData>;
function Table({
  market,
  rows,
  remove,
}: {
  market: Market;
  rows: TickerView[];
  remove?: (symbol: string) => void;
}) {
  const params = useSearchParams();
  const [times, setTimes] = useState(false);
  const search = params.get('symbol') ?? '';
  const key = params.get('sort');
  const sort = key === 'price' || key === 'change' || key === 'sentiment' ? key : 'symbol';
  const asc = params.get('order') ? params.get('order') === 'asc' : sort === 'symbol';
  const filtered = selectRows(rows, search, sort, asc);
  function sortBy(key: SortKey) {
    updateParams({ sort: key, order: (key === sort ? !asc : key === 'symbol') ? 'asc' : 'desc' });
  }
  function header(key: SortKey, name: string) {
    const Icon = sort === key ? (asc ? ArrowUp : ArrowDown) : ArrowUpDown;
    return (
      <th
        scope="col"
        aria-label={name}
        aria-sort={sort === key ? (asc ? 'ascending' : 'descending') : 'none'}
      >
        <button onClick={() => sortBy(key)}>
          {name}
          <Icon size={13} />
        </button>
      </th>
    );
  }
  return (
    <>
      <ResourceNotice resource={market.catalog} name="Security catalog" />
      {market.catalog.data && (
        <>
          <div className="table-tools">
            <label className="search-field">
              <Search size={15} />
              <input
                type="search"
                aria-label="Filter securities"
                placeholder="Filter symbols"
                value={search}
                onChange={(e) => updateParams({ symbol: e.target.value })}
              />
            </label>
            <label className="mobile-sort">
              Sort{' '}
              <select
                aria-label="Sort securities"
                value={sort + (asc ? '-asc' : '-desc')}
                onChange={(e) => {
                  const [s, o] = e.target.value.split('-');
                  updateParams({ sort: s, order: o });
                }}
              >
                {['symbol', 'price', 'change', 'sentiment'].flatMap((s) =>
                  ['asc', 'desc'].map((o) => (
                    <option value={s + '-' + o} key={s + o}>
                      {s} {o === 'asc' ? '↑' : '↓'}
                    </option>
                  )),
                )}
              </select>
            </label>
            {(search || params.has('sort')) && (
              <button
                className="text-link"
                onClick={() => updateParams({ symbol: '', sort: '', order: '' })}
              >
                Reset
              </button>
            )}
            {filtered.length > 0 && <button className="times-toggle" aria-pressed={times} onClick={() => setTimes(!times)}>
              Observation times
            </button>}
            <span className="count">
              {filtered.length} of {rows.length}
            </span>
          </div>
          {market.summary.state !== 'available' && (
            <ResourceNotice resource={market.summary} name="Sentiment summary" />
          )}
          {rows.some((r) => r.quoteState === 'error' || r.quoteState === 'stale') && (
            <State title="Some quote reads failed" retry={market.quotes.retry} />
          )}
          {filtered.length ? (
            <>
            <div className="compact-table-head" aria-hidden="true">
              <span>Security</span><span>Price / change</span><span>Sentiment / samples</span>
            </div>
            <table className="security-table">
              <caption className="sr-only">
                Configured securities. Price in source units. Change is the reported daily percentage.
              </caption>
              <thead>
                <tr>
                  {header('symbol', 'Security')}
                  {header('price', 'Last price')}
                  {header('change', 'Daily change')}
                  {header('sentiment', 'Sentiment')}
                  <th scope="col">Samples</th>
                  {remove && <th scope="col">Watchlist</th>}
                </tr>
              </thead>
              <tbody>
                {filtered.map((row) => (
                  <tr key={row.ticker}>
                    <th scope="row">
                      <Link href={'/dashboard/stocks/' + row.ticker} className="symbol">
                        {row.ticker}
                        <ArrowUpRight size={13} />
                      </Link>
                    </th>
                    <td data-label="Last price">
                      <QuoteCell row={row} expanded={times} />
                    </td>
                    <td
                      data-label="Daily change"
                      className={
                        row.quote?.regularMarketChangePercent == null
                          ? 'muted'
                          : row.quote.regularMarketChangePercent < 0
                            ? 'negative-text'
                            : row.quote.regularMarketChangePercent > 0
                              ? 'positive-text'
                              : ''
                      }
                    >
                      {row.quote?.regularMarketChangePercent == null
                        ? 'Unavailable'
                        : signed(row.quote.regularMarketChangePercent, 2) + '%'}
                    </td>
                    <td data-label="Sentiment">
                      {row.sentiment ? (
                        <>
                          <span className="group-inline">
                            <SentimentBadge label={row.sentiment.trend} />
                            {signed(row.sentiment.rollingAverage)}
                          </span>
                          <ObservationTime value={row.sentiment.generatedAt} expanded={times} label="Generated"
                            stale={market.summary.state === 'stale' || old(row.sentiment.generatedAt, 10)} />
                        </>
                      ) : (
                        <span className="muted">
                          {market.summary.state === 'loading' ? 'Loading…' : 'Unavailable'}
                        </span>
                      )}
                    </td>
                    <td data-label="Samples" className={row.sentiment?.sampleCount == null ? 'muted' : undefined}>
                      {row.sentiment?.sampleCount == null
                        ? 'Unavailable'
                        : <>{row.sentiment.sampleCount.toLocaleString('en-GB')}<span className="samples-unit"> samples</span></>}
                    </td>
                    {remove && (
                      <td>
                        <button
                          className="text-link"
                          aria-label={'Remove ' + row.ticker + ' from watchlist'}
                          onClick={() => remove(row.ticker)}
                        >
                          Remove
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
            </>
          ) : (
            <State
              title={
                search
                  ? 'No matching symbols'
                  : remove
                    ? 'Your watchlist is empty'
                    : 'No securities configured'
              }
              detail={
                search
                  ? 'Try another symbol or reset the filter.'
                  : remove
                    ? 'Add a tracked symbol to follow it here.'
                    : 'The API returned an empty catalog.'
              }
            />
          )}
        </>
      )}
    </>
  );
}
export function SecurityTable({
  market,
  rows = market.rows,
  remove,
}: {
  market: Market;
  rows?: TickerView[];
  remove?: (symbol: string) => void;
}) {
  return (
    <Suspense fallback={<State loading title="Loading securities…" />}>
      <Table market={market} rows={rows} remove={remove} />
    </Suspense>
  );
}

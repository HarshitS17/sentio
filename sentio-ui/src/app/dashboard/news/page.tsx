'use client';
import { Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useSearchParams } from 'next/navigation';
import { Search } from 'lucide-react';
import { useCatalog } from '@/components/layout/Catalog';
import { Article } from '@/components/shared/Article';
import { PageHeader, Panel, ResourceNotice, State } from '@/components/shared/Workspace';
import { updateParams } from '@/lib/url';
import { fetchNews, type NewsQuery } from '@/lib/api';
import { label } from '@/lib/decode';
import { useResource } from '@/hooks/use-resource';
import type { NewsArticle } from '@/types';

function Results({ query }: { query: NewsQuery }) {
  const load = useResource(useCallback((signal: AbortSignal) => fetchNews(query, signal), [query]));
  const [extra, setExtra] = useState<NewsArticle[]>([]);
  const [next, setNext] = useState<string | null | undefined>();
  const source = useSearchParams().get('source') ?? '';
  const [message, setMessage] = useState('');
  const [busy, setBusy] = useState(false);
  const pending = useRef<AbortController | null>(null);
  useEffect(() => () => pending.current?.abort(), []);
  const cursor = next === undefined ? load.data?.nextCursor : next;
  async function more() {
    if (!cursor || pending.current) return;
    const controller = new AbortController();
    pending.current = controller;
    setBusy(true);
    const response = await fetchNews({ ...query, cursor }, controller.signal);
    if (controller.signal.aborted) return;
    if (response.status === 'ok') {
      const ids = new Set([...(load.data?.items ?? []), ...extra].map((a) => a.articleId));
      const additional = response.data.items.filter((article) => {
        if (ids.has(article.articleId)) return false;
        ids.add(article.articleId);
        return true;
      });
      setExtra((previous) => [...previous, ...additional]);
      setNext(response.data.nextCursor);
      setMessage('');
    } else setMessage(response.message);
    pending.current = null;
    setBusy(false);
  }
  const all = [...(load.data?.items ?? []), ...extra];
  const sources = [...new Set(all.flatMap((a) => (a.sourceName ? [a.sourceName] : [])))].sort();
  const visible = source ? all.filter((a) => a.sourceName === source) : all;
  return (
    <Panel
      title="Article feed"
      meta="Ordered by publication time, with ingestion time used for undated articles."
    >
      <ResourceNotice resource={load} name="Article feed" />
      {load.data && (
        <>
          <div className="table-tools">
            <label>
              Source{' '}
              <select aria-label="Source in loaded articles" value={source} onChange={(e) => updateParams({ source: e.target.value })}>
                <option value="">All sources</option>
                {source && !sources.includes(source) && (
                  <option value={source}>{source} (outside loaded page)</option>
                )}
                {sources.map((s) => (
                  <option key={s}>{s}</option>
                ))}
              </select>
            </label>
            <span className="count" role="status">
              {visible.length} of {all.length} loaded
            </span>
          </div>
          {visible.length ? (
            visible.map((a) => <Article key={a.articleId} article={a} />)
          ) : (
            <State
              title="No matching articles returned"
              detail={source && all.length ? 'No loaded articles match this source. Choose another source or clear the filter.' : 'The archive returned no articles for this query.'}
            />
          )}
          {message && (
            <p className="notice" role="status">
              {message} Try loading the next page again.
            </p>
          )}
          {cursor && (
            <div className="panel-body">
              <button className="btn" disabled={busy} onClick={more}>
                {busy ? 'Loading…' : 'Load more articles'}
              </button>
            </div>
          )}
        </>
      )}
    </Panel>
  );
}

function Feed() {
  const params = useSearchParams();
  const catalog = useCatalog();
  const ticker = params.get('ticker')?.trim().toUpperCase() ?? '';
  const sentiment = params.get('sentiment')?.toUpperCase() ?? '';
  const q = params.get('q')?.trim() ?? '';
  const from = params.get('from') ?? '',
    to = params.get('to') ?? '';
  const query = useMemo<NewsQuery>(
    () => ({
      ticker: ticker || undefined,
      sentiment: label(sentiment) ?? undefined,
      q: q || undefined,
      from: from ? from + 'T00:00:00Z' : undefined,
      to: to ? to + 'T23:59:59.999999999Z' : undefined,
    }),
    [ticker, sentiment, q, from, to],
  );
  const titleInput = useRef<HTMLInputElement>(null);
  const [expanded, setExpanded] = useState(false);
  const validDate = (s: string) =>
    !s ||
    (/^\d{4}-\d{2}-\d{2}$/.test(s) &&
      Number.isFinite(Date.parse(s)) &&
      new Date(s).toISOString().startsWith(s));
  const invalid =
    ticker && catalog.data && !catalog.data.some((s) => s.symbol === ticker)
      ? 'Choose a tracked security.'
      : sentiment && !label(sentiment)
        ? 'Choose a supported sentiment label.'
        : !validDate(from) || !validDate(to) || (from && to && from > to)
          ? 'Choose a valid publication date range.'
          : q.length > 200
            ? 'Title queries are limited to 200 characters.'
            : '';
  return (
    <>
      <form
        className="filters"
        aria-label="News filters"
        onSubmit={(e) => {
          e.preventDefault();
          updateParams({ q: titleInput.current?.value.trim() ?? '', source: '' });
        }}
      >
        <label>
          Headline search
          <div className="search-field">
            <Search size={15} />
            <input
              aria-label="Search article titles"
              type="search"
              placeholder="Search titles"
              maxLength={200}
              key={q}
              defaultValue={q}
              ref={titleInput}
            />
            <button type="submit" className="text-link">
              Search
            </button>
          </div>
        </label>
        <button
          type="button"
          className="btn filter-toggle"
          aria-controls="archive-filters"
          aria-expanded={expanded}
          onClick={() => setExpanded((v) => !v)}
        >
          {expanded ? 'Hide filters' : 'Filters'}
          {[ticker, sentiment, from, to].filter(Boolean).length > 0 &&
            ' · ' + [ticker, sentiment, from, to].filter(Boolean).length}
        </button>
        <div id="archive-filters" className={'archive-filters' + (expanded ? ' open' : '')}>
          <label>
            Security
            <select
              aria-label="Security"
              value={ticker}
              onChange={(e) => updateParams({ ticker: e.target.value, source: '' })}
            >
              <option value="">All securities</option>
              {ticker && !catalog.data?.some((s) => s.symbol === ticker) && (
                <option value={ticker}>{ticker}</option>
              )}
              {catalog.data?.map((s) => (
                <option key={s.symbol}>{s.symbol}</option>
              ))}
            </select>
          </label>
          <label>
            Sentiment
            <select
              aria-label="Sentiment"
              value={sentiment}
              onChange={(e) => updateParams({ sentiment: e.target.value, source: '' })}
            >
              <option value="">All labels</option>
              {['POSITIVE', 'NEUTRAL', 'NEGATIVE'].map((s) => (
                <option key={s} value={s}>
                  {s.toLowerCase()}
                </option>
              ))}
            </select>
          </label>
          <label>
            Published from (UTC)
            <input
              type="date"
              value={from}
              max={to || undefined}
              onChange={(e) => updateParams({ from: e.target.value, source: '' })}
            />
          </label>
          <label>
            Through (UTC)
            <input
              type="date"
              value={to}
              min={from || undefined}
              onChange={(e) => updateParams({ to: e.target.value, source: '' })}
            />
          </label>
          <button
            type="button"
            className="text-link"
            onClick={() => {
              if (titleInput.current) titleInput.current.value = '';
              updateParams({ ticker: '', sentiment: '', q: '', from: '', to: '', source: '' });
            }}
          >
            Reset filters
          </button>
        </div>
      </form>
      {catalog.state !== 'available' && <ResourceNotice name="Filter catalog" resource={catalog} />}
      {invalid ? (
        <p className="notice" role="status">
          {invalid}
        </p>
      ) : (
        (!ticker || catalog.data) && <Results key={JSON.stringify(query)} query={query} />
      )}
    </>
  );
}

export default function NewsPage() {
  return (
    <div className="page-stack archive-page">
      <PageHeader
        title="News intelligence"
        description="Search scored headlines and inspect their source, publication time and processing history."
      />
      <Suspense fallback={<State loading title="Loading article filters…" />}>
        <Feed />
      </Suspense>
    </div>
  );
}

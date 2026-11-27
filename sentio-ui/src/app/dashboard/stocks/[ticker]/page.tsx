'use client';
import { use, useCallback } from 'react';
import Link from 'next/link';
import { ArrowLeft, ArrowRight } from 'lucide-react';
import { useCatalog } from '@/components/layout/Catalog';
import { useResource } from '@/hooks/use-resource';
import { useSentimentStream } from '@/hooks/use-sentiment-stream';
import { fetchFullSnapshot, fetchHistory, fetchNews } from '@/lib/api';
import { buildSentimentTimeline, clock, deriveHeadlines, old, priceNumber, signed } from '@/lib/live-data';
import {
  PageHeader,
  Panel,
  Metric,
  ResourceNotice,
  State,
  Timestamp,
} from '@/components/shared/Workspace';
import { ObservationPlot } from '@/components/charts/ObservationPlot';
import { Article, Headlines } from '@/components/shared/Article';
import { SentimentBadge } from '@/components/ui/SentimentBadge';

function Analysis({ ticker }: { ticker: string }) {
  const full = useResource(
    useCallback((s: AbortSignal) => fetchFullSnapshot(ticker, s), [ticker]),
    60000,
  );
  const news = useResource(
    useCallback((s: AbortSignal) => fetchNews({ ticker, limit: 10 }, s), [ticker]),
    60000,
  );
  const history = useResource(useCallback((s: AbortSignal) => fetchHistory(ticker, s), [ticker]));
  const stream = useSentimentStream(ticker);
  const rest = full.data?.sentiment;
  const streamed = stream.data;
  const useStream =
    streamed &&
    (rest
      ? (streamed.generatedAt ? Date.parse(streamed.generatedAt) : -Infinity) >
        (rest.generatedAt ? Date.parse(rest.generatedAt) : -Infinity)
      : stream.received > (full.checked ? Date.parse(full.checked) : 0));
  const sentiment = useStream ? streamed : rest;
  const quote = full.data?.price;
  const recent = sentiment ? deriveHeadlines([sentiment]) : [];
  const points = buildSentimentTimeline(recent);
  const prices = (history.data ?? []).flatMap((p) =>
    p.price != null && p.observedAt ? [{ id: p.eventId, time: p.observedAt, value: p.price }] : [],
  );
  return (
    <>
      <ResourceNotice resource={full} name="Security snapshot" />
      <dl className="metric-strip quote-strip">
        <Metric
          label="Last price"
          value={quote?.regularMarketPrice == null ? null : priceNumber(quote.regularMarketPrice)}
          note={(old(quote?.fetchedAt, 5) ? 'Stale · ' : '') + 'Fetched ' + clock(quote?.fetchedAt)}
        />
        <Metric
          label="Rolling sentiment"
          value={sentiment?.rollingAverage == null ? null : signed(sentiment.rollingAverage)}
          note={
            sentiment?.sampleCount == null
              ? 'Sample count unavailable'
              : sentiment.sampleCount + ' scored samples'
          }
        />
        <Metric
          label="Daily change"
          value={
            quote?.regularMarketChangePercent == null
              ? null
              : signed(quote.regularMarketChangePercent, 2) + '%'
          }
          note="Provider-reported change"
        />
        <Metric
          label="Reported volume"
          value={quote?.regularMarketVolume?.toLocaleString('en-GB')}
          note="Shares in quote snapshot"
        />
      </dl>
      <div className="analysis-grid">
        <Panel
          title="Price observations"
          meta="Latest 100 stored observations · raw source units · historical"
        >
          <ResourceNotice resource={history} name="Price history" />
          {history.data &&
            (prices.length ? (
              <ObservationPlot points={prices} unit="price (source units)" />
            ) : (
              <State
                title={history.data.length ? 'No plottable prices' : 'No stored prices returned'}
                detail="History requires a stored price and observation time."
              />
            ))}
          {history.data && history.data.length > 0 && (
            <details className="price-provenance">
              <summary>Price provenance</summary>
              <div className="detail-scroll">
                <table className="evidence-table">
                  <caption>Raw provider observations. Observed time is the poller’s fetch time.</caption>
                  <thead>
                    <tr>
                      <th>Observation ID</th>
                      <th>Observed</th>
                      <th>Ingested</th>
                    </tr>
                  </thead>
                  <tbody>
                    {history.data.map((p) => (
                      <tr key={p.eventId}>
                        <td className="mono">{p.eventId}</td>
                        <td>
                          <Timestamp value={p.observedAt} />
                        </td>
                        <td>
                          <Timestamp value={p.ingestedAt} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </details>
          )}
        </Panel>
        <Panel title="Sentiment window" meta="VADER compound score · −1 to +1">
          <div className="window-summary">
            <div className="score-heading">
              <strong>{signed(sentiment?.rollingAverage)}</strong>
              <SentimentBadge label={sentiment?.trend} />
            </div>
            {sentiment?.rollingAverage != null && (
              <div
                className="score-axis"
                role="meter"
                aria-label="Rolling sentiment score"
                aria-valuemin={-1}
                aria-valuemax={1}
                aria-valuenow={sentiment.rollingAverage}
                aria-valuetext={signed(sentiment.rollingAverage) + ' on the compound score scale'}
              >
                <b className="score-fill" style={{left: Math.min(50, (sentiment.rollingAverage + 1) * 50) + '%',
                  width: Math.abs(sentiment.rollingAverage) * 50 + '%'}} />
                {['−1', '−0.5', '0', '+0.5', '+1'].map((tick, i) =>
                  <span key={tick} style={{ left: i * 25 + '%' }}>{tick}</span>)}
                <i className="score-marker" style={{ left: (sentiment.rollingAverage + 1) * 50 + '%' }} />
              </div>
            )}
            <p className="meta">
              {old(sentiment?.generatedAt, 10) ? 'Stale · ' : ''}Snapshot generated{' '}
              <Timestamp value={sentiment?.generatedAt} />
            </p>
            <p className="meta" role="status">
              Sentiment stream {stream.status}
              {stream.error && ' · ' + stream.error}
            </p>
          </div>
          <h3 className="plot-title">Scored sentiment over time</h3>
          {points.length ? (
            <ObservationPlot points={points} unit="compound score" sentiment />
          ) : (
            <State
              title={
                full.state === 'loading'
                  ? 'Loading scored observations…'
                  : 'No scored observations available'
              }
            />
          )}
        </Panel>
      </div>
      <Panel
        title="Security news"
        meta="Up to ten persisted articles"
        action={
          <Link className="text-link" href={'/dashboard/news?ticker=' + encodeURIComponent(ticker)}>
            Explore feed <ArrowRight size={14} />
          </Link>
        }
      >
        <ResourceNotice resource={news} name="Article archive" />
        {news.data?.items.map((a) => (
          <Article key={a.articleId} article={a} />
        ))}
        {news.data?.items.length === 0 && (
          <State title="The archive returned no articles for this symbol" />
        )}
        {!news.data?.items.length && recent.length > 0 && (
          <>
            <h3 className="panel-body">Recent pipeline headlines</h3>
            <Headlines items={recent} />
          </>
        )}
      </Panel>
    </>
  );
}
export default function StockDetailPage({ params }: { params: Promise<{ ticker: string }> }) {
  const ticker = use(params).ticker.toUpperCase();
  const catalog = useCatalog();
  const tracked = catalog.data?.some((i) => i.symbol === ticker);
  return (
    <div className="page-stack security-page">
      <PageHeader
        title={ticker}
        description={tracked ? 'Security analysis · configured public catalog' : 'Security lookup'}
        action={<Link className="text-link" href="/dashboard/stocks"><ArrowLeft size={14} />Security directory</Link>}
      />
      <ResourceNotice resource={catalog} name="Security catalog" />
      {tracked ? (
        <Analysis key={ticker} ticker={ticker} />
      ) : (
        catalog.data && (
          <State title="Untracked security" detail="Choose a symbol from the security directory." />
        )
      )}
    </div>
  );
}

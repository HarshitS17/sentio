'use client';
import Link from 'next/link';
import { ArrowRight, BookOpen, Layers3 } from 'lucide-react';
import { useLiveData } from '@/hooks/use-live-data';
import { useResource } from '@/hooks/use-resource';
import { useSentimentStream } from '@/hooks/use-sentiment-stream';
import { fetchHealth } from '@/lib/api';
import { buildSentimentTimeline, deriveHeadlines, old, signed } from '@/lib/live-data';
import {
  Metric,
  PageHeader,
  Panel,
  ResourceNotice,
  State,
  Timestamp,
} from '@/components/shared/Workspace';
import { SecurityTable } from '@/components/shared/SecurityTable';
import { Headlines } from '@/components/shared/Article';
import { ObservationPlot } from '@/components/charts/ObservationPlot';

export default function DashboardPage() {
  const market = useLiveData();
  const health = useResource(fetchHealth, 30000);
  const stream = useSentimentStream(market.rows[0]?.ticker ?? null);
  const snapshots = market.rows.flatMap((r) => (r.sentiment ? [r.sentiment] : []));
  const scores = snapshots.flatMap((s) => (s.rollingAverage == null ? [] : [s.rollingAverage]));
  const samples =
    snapshots.length && snapshots.every((s) => s.sampleCount != null)
      ? snapshots.reduce((sum, s) => sum + (s.sampleCount ?? 0), 0)
      : null;
  const headlines = deriveHeadlines(snapshots);
  const points = buildSentimentTimeline(headlines);
  const directions = ['POSITIVE', 'NEUTRAL', 'NEGATIVE'].map((label) => ({
    label,
    count: snapshots.filter((s) => s.trend === label).length,
  }));
  const known = directions.reduce((n, d) => n + d.count, 0);
  const hasSummary = !!market.summary.data && !!market.catalog.data;
  const stale =
    market.summary.state === 'stale' ||
    market.catalog.state === 'stale' ||
    snapshots.some((s) => old(s.generatedAt, 10));
  const missing = !hasSummary ? 'Summary unavailable' : 'No recent scored headlines returned';
  const catalogMissing = market.catalog.state === 'error';
  return (
    <div className="page-stack market-page">
      <PageHeader
        title="Market overview"
        description="Coverage, sentiment and news across the monitored securities."
        action={
          <Link className="btn" href="/dashboard/stocks">
            <Layers3 size={15} />
            Security directory
            <ArrowRight size={14} />
          </Link>
        }
      />
      {stale && (
        <p className="notice" role="status">
          The overview includes stale evidence. Check the timestamps for each security.
        </p>
      )}
      {!catalogMissing && (
        <dl className="metric-strip">
          <Metric
            label="Monitored securities"
            value={market.catalog.data?.length}
            note="Configured ticker catalog"
          />
          <Metric
            label="Sentiment coverage"
            value={hasSummary ? scores.length + ' / ' + market.rows.length : null}
            note="Symbols with a rolling score"
          />
          <Metric
            label="Mean sentiment"
            value={scores.length ? signed(scores.reduce((a, b) => a + b, 0) / scores.length) : null}
            note="Equal weight per scored symbol"
          />
          <Metric label="Scored observations" value={samples} note="Samples in returned windows" />
        </dl>
      )}
      <Panel
        title="Market coverage"
        meta="Reported prices in source units. Currency and exchange are unspecified."
      >
        <SecurityTable market={market} />
      </Panel>
      {catalogMissing ? (
        <section className="offline-index">
          <h2>Other research views</h2>
          <Link href="/dashboard/news">
            <strong>News archive</strong>
            <span>Search persisted articles independently of the ticker catalog.</span>
            <ArrowRight size={15} />
          </Link>
          <Link href="/dashboard/watchlist">
            <strong>Saved watchlist</strong>
            <span>View the symbols saved in this browser.</span>
            <ArrowRight size={15} />
          </Link>
          <Link href="/dashboard/analytics">
            <strong>Research scope</strong>
            <span>Read the methodology and evidence requirements.</span>
            <ArrowRight size={15} />
          </Link>
        </section>
      ) : (
        <div className="two-col">
          <Panel title="Sentiment activity" meta="Hourly means from recent scored headlines · UTC">
            {points.length ? (
              <ObservationPlot points={points} unit="compound score" sentiment />
            ) : (
              <State
                title={market.summary.state === 'loading' ? 'Loading sentiment activity…' : missing}
                loading={market.summary.state === 'loading'}
                detail="Each point represents a UTC hour with observed scores."
              />
            )}
            <div className="distribution">
              <strong>Snapshot direction</strong>
              <div className="legend">
                {directions.map((d) => (
                  <span key={d.label} className={d.label.toLowerCase() + '-text'}>
                    {d.label.toLowerCase()} <b>{known ? d.count : '—'}</b>
                  </span>
                ))}
              </div>
              {known > 0 && (
                <div className="dist-bar" aria-hidden="true">
                  {directions.map((d) => (
                    <i
                      key={d.label}
                      className={d.label.toLowerCase()}
                      style={{ width: (d.count / known) * 100 + '%' }}
                    />
                  ))}
                </div>
              )}
            </div>
          </Panel>
          <Panel
            title="Recent headlines"
            meta="Latest scored evidence in the rolling windows"
            action={
              <Link className="text-link" href="/dashboard/news">
                News feed <ArrowRight size={14} />
              </Link>
            }
          >
            {headlines.length ? (
              <Headlines items={headlines.slice(0, 5)} />
            ) : (
              <State
                title={market.summary.state === 'loading' ? 'Loading headlines…' : missing}
                detail="The persisted archive can have different coverage."
              />
            )}
          </Panel>
        </div>
      )}
      <details className="health-disclosure">
        <summary>
          <strong>System status</strong>
          <span>API {health.data?.status ?? (health.state === 'loading' ? 'checking' : 'unavailable')}
            {health.state === 'stale' && ' · stale'} · Stream {stream.status}</span>
        </summary>
        <p className="meta">Health read <Timestamp value={health.checked} /></p>
        <ResourceNotice resource={health} name="Health report" />
        <div className="services">
          {[
            ['API health', health.data?.status],
            ['Kafka', health.data?.components.find((c) => c.name === 'kafka')?.status],
            ['Redis', health.data?.components.find((c) => c.name === 'redis')?.status],
            ['Sentiment stream', stream.status],
          ].map(([name, value]) => (
            <div key={name}>
              <span>{name}</span>
              <strong>{value ?? (health.state === 'loading' ? 'Checking' : 'Unavailable')}</strong>
            </div>
          ))}
        </div>
      </details>
      {!catalogMissing && (
        <Link className="text-link" href="/dashboard/analytics">
          <BookOpen size={15} />
          Research methodology and availability <ArrowRight size={14} />
        </Link>
      )}
    </div>
  );
}

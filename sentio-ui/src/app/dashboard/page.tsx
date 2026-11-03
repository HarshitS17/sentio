'use client';

import Link from 'next/link';
import { motion } from 'framer-motion';
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import {
  Activity, BarChart3, Database, Newspaper, Radio, Server, TrendingDown,
  TrendingUp, Zap, ArrowRight, Clock,
} from 'lucide-react';
import { DataSourceBadge, DemoDataBanner, InsecureUrlBanner } from '@/components/shared/DataSourceBadge';
import { SentimentBadge } from '@/components/ui/SentimentBadge';
import { useLiveData } from '@/hooks/use-live-data';
import { useSentimentStream } from '@/hooks/use-sentiment-stream';
import { buildSentimentTimeline, deriveDistribution, meanLiveSentiment, tickerMeta, totalScoredHeadlines } from '@/lib/live-data';
import type { HealthComponent } from '@/types';

const STATUS_ICONS = {
  'API Health': Server,
  'Kafka Pipeline': Radio,
  'Redis Cache': Database,
  'SSE Streaming': Zap,
} as const;

function statusColor(status: HealthComponent['status']) {
  if (status === 'operational') return 'bg-[#22C55E]';
  if (status === 'connecting' || status === 'reconnecting' || status === 'degraded') return 'bg-[#F59E0B]';
  return 'bg-[#EF4444]';
}

function sourceVariant(source: ReturnType<typeof useLiveData>['dataSource']) {
  if (source === 'loading') return 'loading';
  if (source === 'stale') return 'stale';
  if (source === 'demo') return 'demo';
  if (source === 'unavailable') return 'unavailable';
  return 'live';
}

function formatScore(score: number | null) {
  if (score === null) return '—';
  return `${score > 0 ? '+' : ''}${score.toFixed(3)}`;
}

export default function DashboardPage() {
  const live = useLiveData();
  // One real SSE subscription is enough to report browser-to-backend stream
  // connectivity; the summary endpoint supplies all ticker snapshots.
  const stream = useSentimentStream(live.rows[0]?.ticker ?? 'AAPL');
  const sseStatus: HealthComponent['status'] = stream.status === 'connected'
    ? 'operational'
    : stream.status === 'unavailable' ? 'unreachable' : stream.status;
  const serviceStatuses: HealthComponent[] = [
    ...live.healthComponents,
    {
      name: 'SSE Streaming',
      status: sseStatus,
    },
  ];
  const distribution = deriveDistribution(live.rows.filter((row) => row.hasLiveSentiment));
  const avgSentiment = meanLiveSentiment(live.rows);
  const timeline = buildSentimentTimeline(live.headlines).map((point) => ({
    time: new Date(point.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
    score: point.score,
    samples: point.samples,
  }));
  const tickerCount = live.rows.filter((row) => row.hasLiveSentiment).length;
  const headlineCount = totalScoredHeadlines(live.rows);
  const sentimentAvailable = tickerCount > 0;
  const kpis = [
    { label: 'Headlines in Window', value: sentimentAvailable ? headlineCount.toLocaleString() : '—', icon: Newspaper, color: 'text-[#3B82F6]' },
    { label: 'Tracked Tickers', value: sentimentAvailable ? String(tickerCount) : '—', icon: Activity, color: 'text-[#8B5CF6]' },
    { label: 'Average Ticker Sentiment', value: sentimentAvailable ? formatScore(avgSentiment) : '—', icon: BarChart3, color: 'text-[#F59E0B]' },
    { label: 'Bullish Tickers', value: sentimentAvailable ? `${Math.round((distribution.bullish / distribution.total) * 100)}%` : '—', icon: TrendingUp, color: 'text-[#22C55E]' },
    { label: 'Bearish Tickers', value: sentimentAvailable ? `${Math.round((distribution.bearish / distribution.total) * 100)}%` : '—', icon: TrendingDown, color: 'text-[#EF4444]' },
  ];

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Market Overview</h1>
          <p className="text-[#94A3B8] mt-1">Sentiment and infrastructure status from the Sentio pipeline.</p>
        </div>
        <DataSourceBadge
          variant={live.dataSource === 'live' && live.rows.every((row) => !row.hasLiveSentiment) && live.reason ? 'waiting' : sourceVariant(live.dataSource)}
          detail={live.lastUpdatedAt ? `Updated ${new Date(live.lastUpdatedAt).toLocaleTimeString()}` : live.reason}
        />
      </header>

      {live.insecureUrl ? <InsecureUrlBanner apiUrl={live.apiUrl} /> : null}
      {live.isDemo ? <DemoDataBanner reason={live.reason} apiUrl={live.apiUrl} /> : null}
      {live.dataSource === 'unavailable' ? (
        <div className="rounded-xl border border-[#EF4444]/25 bg-[#EF4444]/10 p-4 text-sm text-[#FCA5A5]">
          Sentiment data is unavailable. The health endpoint responded, but the summary endpoint did not return usable data.
        </div>
      ) : null}
      {live.dataSource === 'stale' ? (
        <div className="rounded-xl border border-[#F59E0B]/25 bg-[#F59E0B]/10 p-4 text-sm text-[#FCD34D]">
          Showing the last successful backend response. Refresh failed: {live.reason ?? 'API request failed'}.
        </div>
      ) : null}

      <section aria-label="Pipeline service health" className="grid grid-cols-2 md:grid-cols-4 gap-3">
        {serviceStatuses.map((item, index) => {
          const Icon = STATUS_ICONS[item.name as keyof typeof STATUS_ICONS];
          return (
            <motion.div key={item.name} initial={{ opacity: 0, y: 10 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: index * 0.04 }}
              className="flex items-center gap-3 p-3 rounded-xl bg-white/[0.04] border border-white/[0.06]">
              <Icon className="w-4 h-4 text-[#94A3B8]" />
              <span className="text-sm text-[#94A3B8] flex-1">{item.name}</span>
              <span title={item.status} className={`w-2 h-2 rounded-full ${statusColor(item.status)} ${item.status === 'operational' ? 'animate-pulse' : ''}`} />
              <span className="sr-only">{item.status}</span>
            </motion.div>
          );
        })}
      </section>

      <section aria-label="Sentiment summary">
        <div className="flex items-center gap-2 mb-3">
          <span className={`w-2 h-2 rounded-full ${live.dataSource === 'live' ? 'bg-[#22C55E]' : 'bg-[#64748B]'}`} />
          <span className="text-xs text-[#94A3B8]">
            {live.dataSource === 'live' ? 'Values derived from the latest sentiment summary' : 'No live summary values available'}
          </span>
        </div>
        <div className="grid grid-cols-2 md:grid-cols-3 lg:grid-cols-5 gap-4">
          {kpis.map((item, index) => (
            <motion.div key={item.label} initial={{ opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: index * 0.04 }}
              className="p-4 rounded-xl bg-white/[0.04] border border-white/[0.06]">
              <div className="flex items-center justify-between mb-3">
                <span className="text-xs text-[#94A3B8]">{item.label}</span>
                <item.icon className={`w-4 h-4 ${item.color}`} />
              </div>
              <div className="text-2xl font-bold text-white">{item.value}</div>
            </motion.div>
          ))}
        </div>
      </section>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <section className="lg:col-span-2 p-6 rounded-2xl bg-white/[0.04] border border-white/[0.06]">
          <div className="flex items-center gap-2 mb-6">
            <BarChart3 className="w-5 h-5 text-[#3B82F6]" />
            <div>
              <h2 className="font-semibold text-white">Recent Scored Sentiment</h2>
              <p className="text-xs text-[#64748B]">Hourly averages from returned headlines; no historical backfill is available.</p>
            </div>
          </div>
          <div className="h-[280px]">
            {timeline.length > 0 ? (
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={timeline} margin={{ top: 5, right: 10, left: -20, bottom: 0 }}>
                  <defs><linearGradient id="sentio-score" x1="0" y1="0" x2="0" y2="1"><stop offset="5%" stopColor="#3B82F6" stopOpacity={0.25} /><stop offset="95%" stopColor="#3B82F6" stopOpacity={0} /></linearGradient></defs>
                  <CartesianGrid strokeDasharray="3 3" stroke="rgba(255,255,255,0.04)" vertical={false} />
                  <XAxis dataKey="time" stroke="#64748b" tick={{ fill: '#64748b', fontSize: 11 }} axisLine={false} tickLine={false} />
                  <YAxis stroke="#64748b" tick={{ fill: '#64748b', fontSize: 11 }} axisLine={false} tickLine={false} domain={[-1, 1]} />
                  <Tooltip contentStyle={{ backgroundColor: 'rgba(7,11,20,0.95)', border: '1px solid rgba(255,255,255,0.1)', borderRadius: '12px', color: '#f8fafc' }} />
                  <Area type="monotone" dataKey="score" name="Average sentiment" stroke="#3B82F6" fill="url(#sentio-score)" strokeWidth={2} dot />
                </AreaChart>
              </ResponsiveContainer>
            ) : (
              <div className="h-full flex items-center justify-center text-sm text-[#64748B]">{live.dataSource === 'loading' ? 'Loading sentiment…' : 'No scored headlines are available yet.'}</div>
            )}
          </div>
        </section>

        <section className="p-6 rounded-2xl bg-white/[0.04] border border-white/[0.06]">
          <div className="flex items-center gap-2 mb-5">
            <Newspaper className="w-5 h-5 text-[#3B82F6]" />
            <h2 className="font-semibold text-white">Latest Scored Headlines</h2>
          </div>
          {live.headlines.length > 0 ? <div className="space-y-3">
            {live.headlines.slice(0, 5).map((headline) => (
              <article key={headline.id} className="p-3 rounded-xl bg-white/[0.03] border border-white/5">
                <div className="flex items-center gap-2 mb-1">
                  <span className="text-xs font-bold text-white">{headline.ticker}</span>
                  <SentimentBadge label={headline.label} />
                </div>
                <p className="text-xs text-[#CBD5E1] leading-relaxed">{headline.headline}</p>
                <time className="text-[10px] text-[#64748B] mt-2 flex items-center gap-1" dateTime={headline.timestamp}>
                  <Clock className="w-3 h-3" />{new Date(headline.timestamp).toLocaleString()}
                </time>
              </article>
            ))}
          </div> : <p className="text-sm text-[#64748B]">No scored headlines to show.</p>}
          <Link href="/dashboard/news" className="flex items-center gap-1 mt-4 text-xs text-[#3B82F6] hover:text-[#60A5FA]">
            View news feed <ArrowRight className="w-3 h-3" />
          </Link>
        </section>
      </div>

      <section>
        <div className="flex items-center justify-between mb-4">
          <h2 className="font-semibold text-white">Tracked Stocks</h2>
          <Link href="/dashboard/stocks" className="flex items-center gap-1 text-xs text-[#3B82F6] hover:text-[#60A5FA]">View all <ArrowRight className="w-3 h-3" /></Link>
        </div>
        {live.rows.length > 0 ? <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
          {live.rows.slice(0, 8).map((row, index) => {
            const meta = tickerMeta(row.ticker);
            return <Link key={row.ticker} href={`/dashboard/stocks/${row.ticker}`}>
              <motion.div initial={{ opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: index * 0.03 }} whileHover={{ y: -3 }}
                className="p-4 rounded-xl bg-white/[0.04] border border-white/[0.06] hover:border-white/15 transition-all">
                <div className="flex items-center justify-between mb-3">
                  <div><span className="text-sm font-bold text-white">{row.ticker}</span><p className="text-[10px] text-[#94A3B8] truncate max-w-[150px]">{meta.name}</p></div>
                  {row.hasLiveSentiment ? <SentimentBadge label={row.trend} /> : <span className="text-[10px] text-[#64748B]">No score</span>}
                </div>
                <div className="flex items-baseline gap-2">
                  <span className="text-lg font-bold text-white">{row.price === null ? 'Price unavailable' : `$${row.price.toLocaleString()}`}</span>
                  {row.changePercent !== null ? <span className={`text-xs font-medium ${row.changePercent >= 0 ? 'text-[#22C55E]' : 'text-[#EF4444]'}`}>{row.changePercent >= 0 ? '+' : ''}{row.changePercent.toFixed(2)}%</span> : null}
                </div>
                {row.price === null ? <span className="text-[10px] text-[#64748B]">No live price received</span> : null}
              </motion.div>
            </Link>;
          })}
        </div> : <div className="rounded-xl border border-white/[0.06] p-6 text-sm text-[#64748B]">{live.dataSource === 'loading' ? 'Loading tracked tickers…' : 'No ticker sentiment snapshots are available yet.'}</div>}
      </section>
    </div>
  );
}

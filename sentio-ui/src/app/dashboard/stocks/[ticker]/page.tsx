'use client';

import { use, useEffect, useMemo, useRef, useState } from 'react';
import Link from 'next/link';
import { motion } from 'framer-motion';
import { ArrowLeft, Clock, Newspaper } from 'lucide-react';
import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { DataSourceBadge, DemoDataBanner } from '@/components/shared/DataSourceBadge';
import { GaugeChart } from '@/components/charts/GaugeChart';
import { SentimentBadge } from '@/components/ui/SentimentBadge';
import { useSentimentStream } from '@/hooks/use-sentiment-stream';
import { fetchFullSnapshot } from '@/lib/api';
import { TICKER_INFO } from '@/lib/constants';
import { buildSentimentTimeline, deriveHeadlines } from '@/lib/live-data';
import { generateMockNewsForTicker, generateMockSentimentHistory, generateMockStockData } from '@/lib/mock-data';
import type { TickerFullSnapshot } from '@/types';

type PageSource = 'loading' | 'live' | 'stale' | 'demo' | 'unavailable';

export default function StockDetailPage({ params }: { params: Promise<{ ticker: string }> }) {
  const { ticker: routeTicker } = use(params);
  const ticker = routeTicker.toUpperCase();
  const [snapshot, setSnapshot] = useState<TickerFullSnapshot | null>(null);
  const [source, setSource] = useState<PageSource>('loading');
  const [reason, setReason] = useState<string | null>(null);
  const hasDataRef = useRef(false);
  const stream = useSentimentStream(ticker);

  useEffect(() => {
    let active = true;
    let inFlight = false;
    const refresh = async () => {
      if (inFlight) return;
      inFlight = true;
      const result = await fetchFullSnapshot(ticker);
      if (active) {
        if (result) {
          hasDataRef.current = true;
          setSnapshot(result);
          setSource('live');
          setReason(null);
        } else if (hasDataRef.current) {
          setSource('stale');
          setReason('Refresh failed; showing the previous backend response.');
        } else {
          setSource('demo');
          setReason('The ticker API is unavailable; values below are generated demo content.');
        }
      }
      inFlight = false;
    };

    void refresh();
    const timer = window.setInterval(() => void refresh(), 60_000);
    return () => {
      active = false;
      window.clearInterval(timer);
    };
  }, [ticker]);

  const info = TICKER_INFO[ticker] ?? { name: ticker, color: '#3B82F6', sector: 'Unknown', marketCap: 'N/A' };
  const demoStock = source === 'demo' ? generateMockStockData().find((stock) => stock.ticker === ticker) : undefined;
  const currentSnapshot = stream.data ?? snapshot?.sentiment ?? null;
  const currentSentiment = currentSnapshot?.rollingAverage ?? demoStock?.sentiment ?? null;
  const currentTrend = currentSnapshot?.trend ?? demoStock?.trend ?? null;
  const realHeadlines = useMemo(() => currentSnapshot ? deriveHeadlines([currentSnapshot]) : [], [currentSnapshot]);
  const chartData = useMemo(() => {
    if (source === 'demo') return generateMockSentimentHistory(ticker, 30);
    return buildSentimentTimeline(realHeadlines).map((item) => ({ date: item.timestamp, score: item.score }));
  }, [source, ticker, realHeadlines]);
  const demoNews = source === 'demo' ? generateMockNewsForTicker(ticker, 12) : [];
  const price = source === 'demo' ? demoStock?.price ?? null : snapshot?.price?.regularMarketPrice ?? null;
  const changePercent = source === 'demo' ? demoStock?.changePercent ?? null : snapshot?.price?.regularMarketChangePercent ?? null;
  const volume = source === 'demo' ? demoStock?.volume ?? null : snapshot?.price?.regularMarketVolume ?? null;
  const sampleCount = currentSnapshot?.sampleCount ?? (source === 'demo' ? demoStock?.sampleCount ?? 0 : 0);

  const badgeVariant = source === 'loading' ? 'loading' : source === 'stale' ? 'stale' : source === 'demo' ? 'demo' : source === 'unavailable' ? 'unavailable' : source === 'live' && !currentSnapshot && !snapshot?.price ? 'waiting' : 'live';
  const streamLabel = stream.status === 'connected' ? 'SSE connected' : stream.status === 'reconnecting' ? 'SSE reconnecting' : stream.status === 'unavailable' ? 'SSE unavailable' : 'SSE connecting';

  return (
    <div className="space-y-6">
      <div className="flex items-center gap-4 mb-2">
        <Link href="/dashboard/stocks" aria-label="Back to stock directory" className="p-2 rounded-lg bg-white/5 hover:bg-white/10 transition-colors"><ArrowLeft className="w-4 h-4 text-[#94A3B8]" /></Link>
        <div className="flex-1">
          <div className="flex flex-wrap items-center gap-3">
            <h1 className="text-2xl font-bold text-white">{ticker}</h1>
            {currentTrend ? <SentimentBadge label={currentTrend as 'POSITIVE' | 'NEGATIVE' | 'NEUTRAL'} /> : <span className="text-xs text-[#64748B]">No sentiment score</span>}
            <DataSourceBadge variant={badgeVariant} detail={reason} />
            <span className={`text-[11px] ${stream.status === 'connected' ? 'text-[#22C55E]' : 'text-[#F59E0B]'}`} aria-live="polite">{streamLabel}</span>
          </div>
          <p className="text-[#94A3B8] text-sm">{info.name} · {info.sector}</p>
        </div>
      </div>

      {source === 'demo' ? <DemoDataBanner reason={reason} apiUrl={process.env.NEXT_PUBLIC_API_URL ?? 'http://localhost:8080'} /> : null}
      {source === 'stale' ? <p className="text-sm text-[#FCD34D]">{reason}</p> : null}

      <div className="grid grid-cols-2 md:grid-cols-4 gap-4">
        <StatCard label="Price" value={price === null ? 'Unavailable' : `$${price.toLocaleString()}`} detail={changePercent === null ? 'No live price received' : `${changePercent >= 0 ? '+' : ''}${changePercent.toFixed(2)}%`} />
        <StatCard label="Sentiment Score" value={currentSentiment === null ? 'Unavailable' : `${currentSentiment > 0 ? '+' : ''}${currentSentiment.toFixed(3)}`} detail={`${sampleCount} scored samples`} />
        <StatCard label="Market Cap" value={info.marketCap} detail={info.sector} />
        <StatCard label="Volume" value={volume === null ? 'Unavailable' : `${(volume / 1e6).toFixed(1)}M`} detail={volume === null ? 'No live price received' : 'Shares traded'} />
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-2 space-y-6">
          <section className="p-6 rounded-2xl bg-white/[0.04] border border-white/[0.08]">
            <h2 className="text-lg font-semibold text-white mb-4">Sentiment Gauge</h2>
            <div className="flex justify-center">{currentSentiment === null ? <p className="py-16 text-sm text-[#64748B]">No sentiment score is available.</p> : <GaugeChart score={currentSentiment} />}</div>
          </section>
          <section className="p-6 rounded-2xl bg-white/[0.04] border border-white/[0.08]">
            <h2 className="text-lg font-semibold text-white mb-1">Recent Sentiment History</h2>
            <p className="text-xs text-[#64748B] mb-4">Only returned headline timestamps are plotted; the backend does not provide a stored 30-day history.</p>
            <div className="h-[250px]">
              {chartData.length > 0 ? <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={chartData} margin={{ top: 5, right: 10, left: -20, bottom: 0 }}>
                  <defs><linearGradient id="ticker-sentiment" x1="0" y1="0" x2="0" y2="1"><stop offset="5%" stopColor={info.color} stopOpacity={0.3} /><stop offset="95%" stopColor={info.color} stopOpacity={0} /></linearGradient></defs>
                  <CartesianGrid strokeDasharray="3 3" stroke="rgba(255,255,255,0.05)" vertical={false} />
                  <XAxis dataKey="date" stroke="#64748b" tick={{ fill: '#64748b', fontSize: 10 }} axisLine={false} tickLine={false} tickFormatter={(value) => new Date(value).toLocaleDateString('en', { month: 'short', day: 'numeric' })} />
                  <YAxis stroke="#64748b" tick={{ fill: '#64748b', fontSize: 10 }} axisLine={false} tickLine={false} domain={[-1, 1]} />
                  <Tooltip contentStyle={{ backgroundColor: 'rgba(15,23,42,0.95)', border: '1px solid rgba(255,255,255,0.1)', borderRadius: '8px', color: '#f8fafc' }} />
                  <Area type="monotone" dataKey="score" stroke={info.color} fill="url(#ticker-sentiment)" strokeWidth={2} dot />
                </AreaChart>
              </ResponsiveContainer> : <div className="h-full flex items-center justify-center text-sm text-[#64748B]">No scored headlines are available.</div>}
            </div>
          </section>
        </div>

        <section className="rounded-2xl bg-white/[0.04] border border-white/[0.08] p-6 h-fit">
          <div className="flex items-center gap-2 mb-5"><Newspaper className="w-5 h-5 text-[#3B82F6]" /><h2 className="text-lg font-semibold text-white">Recent Headlines</h2></div>
          {source === 'demo' ? <div className="space-y-3">{demoNews.map((item) => <article key={item.id} className="p-3 rounded-xl bg-white/[0.03] border border-white/5">
            <p className="text-sm text-white mb-2 leading-relaxed">{item.headline}</p><div className="flex items-center justify-between"><SentimentBadge label={item.label} /><span className="text-[10px] text-[#94A3B8]">Demo</span></div>
            <time className="text-[10px] text-[#94A3B8] mt-2 flex items-center gap-1" dateTime={item.timestamp}><Clock className="w-3 h-3" />{new Date(item.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</time>
          </article>)}</div> : realHeadlines.length > 0 ? <div className="space-y-3 max-h-[600px] overflow-y-auto pr-1">{realHeadlines.map((item) => <article key={item.id} className="p-3 rounded-xl bg-white/[0.03] border border-white/5">
            <p className="text-sm text-white mb-2 leading-relaxed">{item.headline}</p><div className="flex items-center gap-2"><SentimentBadge label={item.label} /><span className="text-[10px] text-[#94A3B8]">{item.compound.toFixed(3)}</span></div>
            <time className="text-[10px] text-[#94A3B8] mt-2 flex items-center gap-1" dateTime={item.timestamp}><Clock className="w-3 h-3" />{new Date(item.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}</time>
          </article>)}</div> : <p className="text-sm text-[#64748B]">No scored headlines are available yet.</p>}
        </section>
      </div>
    </div>
  );
}

function StatCard({ label, value, detail }: { label: string; value: string; detail: string }) {
  return <motion.div initial={{ opacity: 0, y: 12 }} animate={{ opacity: 1, y: 0 }} className="p-4 rounded-xl bg-white/[0.04] border border-white/[0.08]">
    <div className="text-xs text-[#94A3B8] mb-1">{label}</div><div className="text-2xl font-bold text-white">{value}</div><div className="text-sm text-[#94A3B8]">{detail}</div>
  </motion.div>;
}

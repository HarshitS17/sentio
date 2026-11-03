'use client';

import { useMemo, useState } from 'react';
import { AnimatePresence, motion } from 'framer-motion';
import { Clock, Newspaper, Search } from 'lucide-react';
import { DataSourceBadge, DemoDataBanner, InsecureUrlBanner } from '@/components/shared/DataSourceBadge';
import { SentimentBadge } from '@/components/ui/SentimentBadge';
import { useLiveData } from '@/hooks/use-live-data';

export default function NewsPage() {
  const live = useLiveData();
  const [tickerFilter, setTickerFilter] = useState('ALL');
  const [sentimentFilter, setSentimentFilter] = useState('ALL');
  const [search, setSearch] = useState('');
  const tickers = [...new Set(live.headlines.map((item) => item.ticker))];

  const filtered = useMemo(() => live.headlines.filter((item) =>
    (tickerFilter === 'ALL' || item.ticker === tickerFilter) &&
    (sentimentFilter === 'ALL' || item.label === sentimentFilter) &&
    item.headline.toLowerCase().includes(search.toLowerCase()),
  ), [live.headlines, tickerFilter, sentimentFilter, search]);

  const variant = live.dataSource === 'loading' ? 'loading' : live.dataSource === 'stale' ? 'stale' : live.dataSource === 'demo' ? 'demo' : live.dataSource === 'unavailable' ? 'unavailable' : live.headlines.length === 0 ? 'waiting' : 'live';

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <div className="flex items-center gap-2 mb-1"><Newspaper className="w-6 h-6 text-[#3B82F6]" /><h1 className="text-2xl font-bold text-white">Scored News Feed</h1></div>
          <p className="text-[#94A3B8]">{filtered.length} headlines returned by the sentiment API.</p>
        </div>
        <DataSourceBadge variant={variant} detail={live.reason} />
      </header>
      {live.insecureUrl ? <InsecureUrlBanner apiUrl={live.apiUrl} /> : null}
      {live.isDemo ? <DemoDataBanner reason={live.reason} apiUrl={live.apiUrl} /> : null}
      {live.dataSource === 'stale' ? <p className="text-sm text-[#FCD34D]">Showing the last successful API response; the latest refresh failed.</p> : null}

      <div className="flex flex-wrap gap-3">
        <div className="relative flex-1 min-w-[200px] max-w-md">
          <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-[#94A3B8]" />
          <input type="search" placeholder="Search headlines..." value={search} onChange={(event) => setSearch(event.target.value)}
            className="w-full bg-white/5 border border-white/10 rounded-xl pl-10 pr-4 py-2.5 text-white placeholder-[#94A3B8] focus:outline-none focus:ring-2 focus:ring-[#3B82F6]/50" />
        </div>
        <div className="flex gap-1.5 flex-wrap">{['ALL', ...tickers].map((ticker) => <button key={ticker} onClick={() => setTickerFilter(ticker)}
          className={`px-3 py-2 rounded-lg text-xs font-medium ${tickerFilter === ticker ? 'bg-[#3B82F6] text-white' : 'bg-white/5 text-[#94A3B8] hover:bg-white/10'}`}>{ticker === 'ALL' ? 'All tickers' : ticker}</button>)}</div>
        <div className="flex gap-1.5">{['ALL', 'POSITIVE', 'NEGATIVE', 'NEUTRAL'].map((sentiment) => <button key={sentiment} onClick={() => setSentimentFilter(sentiment)}
          className={`px-3 py-2 rounded-lg text-xs font-medium ${sentimentFilter === sentiment ? 'bg-white/15 text-white' : 'bg-white/5 text-[#94A3B8] hover:bg-white/10'}`}>{sentiment === 'ALL' ? 'All moods' : sentiment}</button>)}</div>
      </div>

      {filtered.length > 0 ? <div className="space-y-3"><AnimatePresence>
        {filtered.map((item, index) => <motion.article key={item.id} initial={{ opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0, y: -8 }} transition={{ delay: Math.min(index * 0.02, 0.25) }}
          className="p-4 rounded-xl bg-white/[0.04] border border-white/[0.06]">
          <div className="flex flex-wrap items-center gap-2 mb-2"><span className="text-xs font-bold text-white bg-white/10 px-2 py-0.5 rounded">{item.ticker}</span><SentimentBadge label={item.label} /><span className="text-xs text-[#94A3B8]">VADER score {item.compound.toFixed(3)}</span></div>
          <h2 className="text-sm font-medium text-white leading-relaxed mb-2">{item.headline}</h2>
          <time className="flex items-center gap-1 text-[10px] text-[#94A3B8]" dateTime={item.timestamp}><Clock className="w-3 h-3" />{new Date(item.timestamp).toLocaleString()}</time>
        </motion.article>)}
      </AnimatePresence></div> : <div className="rounded-xl border border-white/[0.06] p-8 text-center text-sm text-[#64748B]">{live.dataSource === 'loading' ? 'Loading scored headlines…' : 'No scored headlines match the current filters.'}</div>}
    </div>
  );
}

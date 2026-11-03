'use client';

import { useMemo, useState } from 'react';
import Link from 'next/link';
import { motion } from 'framer-motion';
import { Search, TrendingDown, TrendingUp, ArrowRight } from 'lucide-react';
import { DataSourceBadge, DemoDataBanner, InsecureUrlBanner } from '@/components/shared/DataSourceBadge';
import { useLiveData } from '@/hooks/use-live-data';
import { tickerMeta } from '@/lib/live-data';

export default function StocksPage() {
  const live = useLiveData();
  const [search, setSearch] = useState('');
  const [sectorFilter, setSectorFilter] = useState('All');
  const [sortBy, setSortBy] = useState<'ticker' | 'sentiment' | 'change'>('ticker');

  const stocks = useMemo(() => live.rows.map((row) => ({ ...row, ...tickerMeta(row.ticker) })), [live.rows]);
  const uniqueSectors = useMemo(() => ['All', ...new Set(stocks.map((stock) => stock.sector))], [stocks]);
  const filteredStocks = useMemo(() => {
    const query = search.trim().toUpperCase();
    return stocks.filter((stock) =>
      (stock.ticker.includes(query) || stock.name.toUpperCase().includes(query)) &&
      (sectorFilter === 'All' || stock.sector === sectorFilter),
    ).sort((a, b) => {
      if (sortBy === 'sentiment') return (b.sentiment ?? -Infinity) - (a.sentiment ?? -Infinity);
      if (sortBy === 'change') return (b.changePercent ?? -Infinity) - (a.changePercent ?? -Infinity);
      return a.ticker.localeCompare(b.ticker);
    });
  }, [stocks, search, sectorFilter, sortBy]);

  return (
    <div className="space-y-6">
      <header className="flex flex-wrap items-start justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-white">Stock Directory</h1>
          <p className="text-[#94A3B8] mt-1">{stocks.length} tickers returned by the sentiment summary.</p>
        </div>
        <DataSourceBadge variant={live.dataSource === 'loading' ? 'loading' : live.dataSource === 'stale' ? 'stale' : live.dataSource === 'demo' ? 'demo' : live.dataSource === 'unavailable' ? 'unavailable' : live.rows.every((row) => !row.hasLiveSentiment) && live.reason ? 'waiting' : 'live'} detail={live.reason} />
      </header>
      {live.insecureUrl ? <InsecureUrlBanner apiUrl={live.apiUrl} /> : null}
      {live.isDemo ? <DemoDataBanner reason={live.reason} apiUrl={live.apiUrl} /> : null}
      {live.dataSource === 'stale' ? <p className="text-sm text-[#FCD34D]">Showing the last successful API response; the latest refresh failed.</p> : null}

      <div className="flex flex-col sm:flex-row gap-3">
        <div className="relative flex-1 max-w-md">
          <Search className="absolute left-3 top-1/2 -translate-y-1/2 w-4 h-4 text-[#94A3B8]" />
          <input type="search" placeholder="Search tickers..." value={search} onChange={(event) => setSearch(event.target.value)}
            className="w-full bg-white/5 border border-white/10 rounded-xl pl-10 pr-4 py-2.5 text-white placeholder-[#94A3B8] focus:outline-none focus:ring-2 focus:ring-[#3B82F6]/50" />
        </div>
        <select value={sectorFilter} onChange={(event) => setSectorFilter(event.target.value)} aria-label="Filter by sector"
          className="bg-white/5 border border-white/10 rounded-xl px-4 py-2.5 text-white appearance-none cursor-pointer">
          {uniqueSectors.map((sector) => <option key={sector} value={sector} className="bg-[#101826]">{sector}</option>)}
        </select>
        <select value={sortBy} onChange={(event) => setSortBy(event.target.value as typeof sortBy)} aria-label="Sort stocks"
          className="bg-white/5 border border-white/10 rounded-xl px-4 py-2.5 text-white appearance-none cursor-pointer">
          <option value="ticker" className="bg-[#101826]">Sort: A-Z</option>
          <option value="sentiment" className="bg-[#101826]">Sort: Sentiment</option>
          <option value="change" className="bg-[#101826]">Sort: Price Change</option>
        </select>
      </div>

      <p className="text-sm text-[#94A3B8]">{filteredStocks.length} tickers shown</p>
      {filteredStocks.length > 0 ? <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4 gap-4">
        {filteredStocks.map((stock, index) => (
          <Link key={stock.ticker} href={`/dashboard/stocks/${stock.ticker}`}>
            <motion.article initial={{ opacity: 0, y: 16 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: Math.min(index * 0.025, 0.4) }} whileHover={{ y: -3 }}
              className="h-full p-5 rounded-2xl border border-white/[0.08] bg-white/[0.04] hover:border-white/20 transition-all group">
              <div className="flex justify-between items-start mb-4">
                <div>
                  <div className="flex items-center gap-2 mb-1">
                    <h2 className="text-lg font-bold text-white group-hover:text-[#3B82F6]">{stock.ticker}</h2>
                    <span className="text-[10px] text-[#94A3B8]">{stock.hasLiveSentiment ? stock.trend : 'No score'}</span>
                  </div>
                  <p className="text-xs text-[#94A3B8] truncate max-w-[180px]">{stock.name}</p>
                </div>
                {stock.changePercent === null ? <span className="text-[10px] text-[#64748B]">No price</span> : stock.changePercent >= 0 ? <TrendingUp className="w-4 h-4 text-[#22C55E]" /> : <TrendingDown className="w-4 h-4 text-[#EF4444]" />}
              </div>

              <div className="flex items-baseline gap-2 mb-3">
                <span className="text-xl font-bold text-white">{stock.price === null ? 'Price unavailable' : `$${stock.price.toLocaleString()}`}</span>
                {stock.changePercent !== null ? <span className={`text-sm font-medium ${stock.changePercent >= 0 ? 'text-[#22C55E]' : 'text-[#EF4444]'}`}>{stock.changePercent >= 0 ? '+' : ''}{stock.changePercent.toFixed(2)}%</span> : null}
              </div>

              <div className="space-y-1.5">
                <div className="flex justify-between text-xs"><span className="text-[#94A3B8]">Sentiment</span><span className="text-white">{stock.hasLiveSentiment && stock.sentiment !== null ? `${stock.sentiment > 0 ? '+' : ''}${stock.sentiment.toFixed(2)}` : 'Unavailable'}</span></div>
                <div className="w-full h-1.5 bg-white/5 rounded-full overflow-hidden">
                  {stock.hasLiveSentiment && stock.sentiment !== null ? <motion.div initial={{ width: 0 }} animate={{ width: `${((stock.sentiment + 1) / 2) * 100}%` }} transition={{ duration: 0.5 }} className={`h-full rounded-full ${stock.sentiment > 0.15 ? 'bg-[#22C55E]' : stock.sentiment < -0.15 ? 'bg-[#EF4444]' : 'bg-[#F59E0B]'}`} /> : null}
                </div>
              </div>
              <div className="flex justify-between items-center mt-4 pt-3 border-t border-white/5">
                <span className="text-[10px] text-[#94A3B8]">{stock.sector}</span><ArrowRight className="w-3.5 h-3.5 text-[#94A3B8] group-hover:text-[#3B82F6]" />
              </div>
            </motion.article>
          </Link>
        ))}
      </div> : <div className="rounded-xl border border-white/[0.06] p-8 text-center text-sm text-[#64748B]">
        {live.dataSource === 'loading' ? 'Loading ticker data…' : live.dataSource === 'unavailable' ? 'Ticker data is unavailable.' : 'No ticker snapshots are available yet.'}
      </div>}
    </div>
  );
}

// Synthetic records for browser tests only. This module is outside the application tree.
const symbols = ['AAPL', 'MSFT', 'NVDA', 'TSLA'];
const time = '2026-11-27T04:30:00Z';
const catalog = symbols.map((symbol) => ({ symbol, trackingStatus: 'TRACKED' }));
const article = (i = 0, ticker = 'AAPL') => ({
  ticker,
  articleId: (i + 1).toString(16).padStart(64, '0'),
  title: ['Synthetic fixture · quarterly earnings release', 'Synthetic fixture · company filing'][i % 2],
  sourceName: i % 2 ? 'Fixture filings' : 'Fixture wire',
  sourceUrl: 'https://publisher.invalid/story/' + i,
  description: 'Fixture description excluded from rendering.',
  publishedAt: i % 2 ? time : null,
  ingestedAt: time,
  sentimentScoredAt: time,
  sentimentLabel: i % 2 ? 'NEGATIVE' : 'POSITIVE',
  sentimentScore: i % 2 ? -0.25 : 0.375,
  sentimentModel: 'fixture-vader',
});
const snapshot = (ticker, i) => ({
  ticker,
  rollingAverage: [0.375, -0.25, 0][i],
  sampleCount: [4, 2, 3][i],
  trend: ['POSITIVE', 'NEGATIVE', 'NEUTRAL'][i],
  generatedAt: time,
  recentHeadlines: [0, 1].map((v) => ({
    ...article(i * 2 + v, ticker),
    headline: 'Synthetic fixture · ' + ['issuer update', 'filing reviewed'][v],
    label: ['POSITIVE', 'NEGATIVE', 'NEUTRAL'][i],
    compound: [0.375, -0.25, 0][i],
    timestamp: new Date(Date.parse(time) - (i * 2 + v) * 3600000).toISOString(),
  })),
});
const summary = symbols.slice(0, 3).map(snapshot);
const quotes = Object.fromEntries(
  symbols
    .filter((s) => s !== 'MSFT')
    .map((ticker, i) => [
      ticker,
      {
        ticker,
        regularMarketPrice: [120.25, 78.5, 101][i],
        regularMarketChange: 0,
        regularMarketChangePercent: [1.25, 0, -0.75][i],
        regularMarketVolume: 0,
        fetchedAt: i === 2 ? '2026-11-26T04:30:00Z' : time,
      },
    ]),
);
const history = [0, 1, 2].map((i) => ({
  eventId: 'fixture-' + i,
  ticker: 'AAPL',
  price: 120.25 + i,
  observedAt: new Date(Date.parse(time) - i * 86400000).toISOString(),
  ingestedAt: time,
}));

async function mock(page, settings = {}) {
  const seen = [];
  await page.clock.setFixedTime(new Date('2026-11-27T04:31:00Z'));
  await page.addInitScript(() => {
    window.fixtureStreams = [];
    window.EventSource = class extends EventTarget {
      constructor(url) {
        super();
        this.url = url;
        this.closed = false;
        window.fixtureStreams.push(this);
        queueMicrotask(() => {
          if (!this.closed) this.onopen?.();
        });
      }
      close() {
        this.closed = true;
      }
    };
  });
  await page.route('**/*', async (route) => {
    const url = new URL(route.request().url()),
      path = url.pathname;
    if (!path.startsWith('/api/'))
      return url.origin === settings.origin ? route.continue() : route.abort();
    seen.push(url);
    if (settings.offline) return route.abort();
    if (settings.delay) await new Promise((resolve) => setTimeout(resolve, settings.delay));
    const reply = (json, status = 200) =>
      route.fulfill({ status, json, headers: { 'Access-Control-Allow-Origin': '*' } });
    const override = settings.handle?.(url, route, reply);
    if (override !== undefined) return override;
    if (path === '/api/tickers') return reply(catalog);
    if (path === '/api/research/corporate-events') return reply([]);
    if (path === '/api/health')
      return reply({
        status: 'operational',
        components: ['kafka', 'redis'].map((name) => ({ name, status: 'operational' })),
      });
    if (path === '/api/sentiment/summary') return reply(summary);
    const ticker = path.split('/').pop();
    if (path.startsWith('/api/price/history/')) return reply(ticker === 'AAPL' ? history : []);
    if (path.startsWith('/api/price/full/'))
      return reply({
        ticker,
        price: quotes[ticker] ?? null,
        sentiment: summary.find((i) => i.ticker === ticker) ?? null,
      });
    if (path.startsWith('/api/price/'))
      return quotes[ticker] ? reply(quotes[ticker]) : reply({ code: 'DATA_UNAVAILABLE' }, 404);
    if (path === '/api/news') {
      const t = url.searchParams.get('ticker') ?? 'AAPL';
      return url.searchParams.has('cursor')
        ? reply({ items: [article(0, t), article(1, t)], nextCursor: null })
        : reply({ items: [article(0, t)], nextCursor: 'fixture-next' });
    }
    throw Error('Unexpected API path ' + path);
  });
  return seen;
}
export { mock, article, catalog, summary, time };

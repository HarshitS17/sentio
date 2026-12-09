import { before, after, test } from 'node:test';
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createRequire } from 'node:module';
import path from 'node:path';
import fs from 'node:fs/promises';
import { chromium } from 'playwright';
import { article, mock, summary, time } from './fixtures.mjs';
const require = createRequire(import.meta.url);

let browser, server, origin;
const screenshots = process.env.SENTIO_SCREENSHOT_DIR;
const reviewScreens = process.env.SENTIO_REVIEW_DIR;
before(async () => {
  server = spawn(
    process.execPath,
    [require.resolve('next/dist/bin/next'), 'start', '--hostname', '127.0.0.1', '--port', '0'],
    { env: { ...process.env, NEXT_TELEMETRY_DISABLED: '1' }, stdio: ['ignore', 'pipe', 'pipe'] },
  );
  let log = '';
  const ready = new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(Error('Production server start timed out')), 20000);
    server.stdout.on('data', (data) => {
      log += data;
      const found = log.match(/http:\/\/127\.0\.0\.1:\d+/);
      if (found && log.includes('Ready')) {
        clearTimeout(timer);
        origin = found[0];
        resolve();
      }
    });
    server.once('exit', (code) => {
      clearTimeout(timer);
      reject(Error('Production server exited ' + code));
    });
  });
  await ready;
  browser = await chromium.launch();
  if (screenshots) await fs.mkdir(screenshots, { recursive: true });
  if (reviewScreens) await fs.mkdir(reviewScreens, { recursive: true });
});
after(async () => {
  await browser?.close();
  if (server && server.exitCode === null && !server.signalCode) {
    const stopped = once(server, 'exit');
    server.kill();
    await stopped;
  }
});

async function scenario(t, run, settings = {}) {
  const page = await browser.newPage({
    viewport: { width: 1440, height: 1000 },
    deviceScaleFactor: 1,
    reducedMotion: 'reduce',
  });
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  t.after(async () => {
    await page.close();
    assert.deepEqual(errors, []);
  });
  page.setDefaultTimeout(5000);
  const seen = await mock(page, { origin, ...settings });
  await run(page, seen);
}
async function capture(page, name, fixture = true, fullPage = false) {
  const directory = fullPage ? reviewScreens : screenshots;
  if (!directory) return;
  if (fixture)
    await page.evaluate(() => {
      const mark = document.createElement('div');
      mark.id = 'qa-fixture-label';
      mark.textContent = 'SYNTHETIC TEST FIXTURE';
      Object.assign(mark.style, {
        position: 'fixed',
        bottom: '4px',
        right: '6px',
        font: '10px monospace',
        color: 'white',
        background: '#324861',
        padding: '3px 6px',
        zIndex: '1000',
        pointerEvents: 'none',
      });
      document.body.append(mark);
    });
  try {
    await page.screenshot({ path: path.join(directory, name + '.png'), fullPage });
  } finally {
    if (fixture) await page.evaluate(() => document.getElementById('qa-fixture-label')?.remove());
  }
}
const go = (p, route) => p.goto(origin + route);
const waitText = (p, s) => p.getByText(s, { exact: false }).first().waitFor();

test('overview uses the catalog, independent quotes, true zeros and sparse evidence', async (t) =>
  scenario(t, async (p, seen) => {
    await go(p, '/dashboard');
    await waitText(p, '120.25');
    await waitText(p, 'Sentiment activity');
    const rows = p.locator('.security-table tbody tr');
    assert.match(await rows.filter({ hasText: 'MSFT' }).innerText(), /Unavailable/);
    assert.doesNotMatch(await rows.filter({ hasText: 'TSLA' }).innerText(), /Neutral/i);
    assert.match(await rows.filter({ hasText: 'TSLA' }).innerText(), /Stale/);
    assert.match(await rows.filter({ hasText: 'NVDA' }).innerText(), /0\.000/);
    assert.equal(seen.filter((u) => u.pathname === '/api/tickers').length, 1);
    assert.equal(seen.filter((u) => u.pathname === '/api/price/AAPL').length, 1);
    await capture(p, 'after-overview-fixture-1440');
    await p.getByRole('button', { name: 'Daily change' }).click();
    assert.match(await rows.first().innerText(), /AAPL/);
    await p.getByRole('searchbox', { name: 'Filter securities' }).fill('ms');
    assert.match(p.url(), /symbol=ms/);
    assert.equal(await rows.count(), 1);
    await p.getByRole('button', { name: 'Reset', exact: true }).click();
    assert.equal(await rows.count(), 4);
  }));

test('all existing routes and login redirect remain reachable', async (t) =>
  scenario(t, async (p) => {
    for (const [route, title] of [
      ['/', 'Financial research workspace'],
      ['/login', 'Market overview'],
      ['/dashboard/stocks', 'Security directory'],
      ['/dashboard/stocks/AAPL', 'AAPL'],
      ['/dashboard/news', 'News intelligence'],
      ['/dashboard/watchlist', 'Watchlist'],
      ['/dashboard/analytics', 'Research scope'],
      ['/dashboard/alerts', 'Alerts unavailable'],
      ['/dashboard/reports', 'Reports unavailable'],
      ['/dashboard/settings', 'Account settings unavailable'],
    ]) {
      assert.ok((await go(p, route)).ok());
      await p.getByRole('heading', { name: title, exact: true }).waitFor();
      if (route === '/login') assert.match(p.url(), /\/dashboard$/);
      if (route.endsWith('analytics'))
        await waitText(
          p,
          'Synthetic fixtures exercise the research pipeline. Real-data predictive performance remains unvalidated.',
        );
    }
  }));

test('research disclosures show issuer-specific records, source and receipt time', async (t) => {
  await scenario(t, async (page) => {
    await go(page, '/dashboard/analytics');
    await waitText(page, 'No verified disclosures recorded.');
    await page.getByLabel('NSE issuer').selectOption('TCS');
    await page.getByRole('link', { name: 'Synthetic browser test disclosure' }).waitFor();
    await waitText(page, 'Publication time unknown');
    await waitText(page, 'First seen 2026-11-27T12:00:00Z');
    await page.getByLabel('NSE issuer').selectOption('INFY');
    await waitText(page, 'The API returned HTTP 503.');
  }, { handle: (url, route, reply) => {
    if (url.pathname !== '/api/research/corporate-events') return;
    assert.equal(url.searchParams.get('limit'), '10');
    assert.equal(url.searchParams.has('fixtures'), false);
    if (url.searchParams.get('symbol') === 'INFY') return reply({}, 503);
    if (url.searchParams.get('symbol') === 'TCS') return reply([{
      id: 'mock-revision', title: 'Synthetic browser test disclosure', symbol: 'TCS', source: 'TEST',
      provenance_kind: 'OFFICIAL', attribution: 'Browser fixture', source_url: 'https://fixture.invalid/test',
      first_seen_at: '2026-11-27T12:00:00Z', event_type: 'BOARD_MEETING', published_at: null,
    }]);
    return reply([]);
  } });
});

test('disconnection, retry, loading and empty catalog have different representations', async (t) => {
  const settings = { offline: true };
  await scenario(
    t,
    async (p) => {
      for (const w of [1440, 390]) {
        await p.setViewportSize({ width: w, height: w === 390 ? 844 : 1000 });
        await go(p, '/dashboard');
        await waitText(p, 'Security catalog unavailable');
        assert.equal(await p.locator('tbody tr').count(), 0);
        assert.equal(await p.getByText('Neutral', { exact: true }).count(), 0);
        await p.waitForTimeout(450);
        await capture(p, 'after-overview-' + w, false);
      }
      await p.route('**/api/tickers', (r) => r.fulfill({ json: [] }));
      await p.getByRole('button', { name: 'Retry' }).first().click();
      await waitText(p, 'No securities configured');
      await p.route('**/api/tickers', async (r) => {
        await new Promise((resolve) => setTimeout(resolve, 700));
        await r.fulfill({ json: [] });
      });
      await go(p, '/dashboard/stocks');
      await waitText(p, 'Loading Security catalog…');
      await capture(p, 'loading-directory', false);
    },
    settings,
  );
});

test('news preserves publication, source and scoring provenance, filters and keyset identity', async (t) =>
  scenario(t, async (p, seen) => {
    await go(p, '/dashboard/news?ticker=AAPL');
    await waitText(p, 'Synthetic fixture · quarterly earnings release');
    await p.getByText('Evidence details', { exact: true }).click();
    await waitText(p, 'fixture-vader');
    assert.match(await p.locator('article').innerText(), /Publication time unavailable/);
    assert.equal(await p.getByText('Fixture description excluded from rendering.').count(), 0);
    await p.getByRole('button', { name: 'Load more articles' }).click();
    await waitText(p, '2 of 2 loaded');
    assert.equal(await p.locator('article').count(), 2);
    assert.equal(await p.getByRole('button', { name: 'Load more articles' }).count(), 0);
    await p.getByLabel('Source in loaded articles').selectOption('Fixture filings');
    await waitText(p, '1 of 2 loaded');
    await p.getByLabel('Sentiment', { exact: true }).selectOption('NEGATIVE');
    await p.getByLabel('Published from (UTC)').fill('2026-11-01');
    await p.getByLabel('Through (UTC)').fill('2026-11-25');
    await p.getByPlaceholder('Search titles').fill('filing');
    await p.getByRole('button', { name: 'Search', exact: true }).click();
    await p.waitForFunction(() => location.search.includes('q=filing'));
    await waitText(p, '1 of 1 loaded');
    const sent = seen.findLast(
      (u) => u.pathname === '/api/news' && u.searchParams.get('q') === 'filing',
    );
    assert.equal(sent.searchParams.get('ticker'), 'AAPL');
    assert.equal(sent.searchParams.get('from'), '2026-11-01T00:00:00Z');
    assert.equal(sent.searchParams.get('to'), '2026-11-25T23:59:59.999999999Z');
    assert.equal(sent.searchParams.get('sentiment'), 'NEGATIVE');
    await p.getByRole('button', { name: 'Reset filters' }).click();
    await waitText(p, '1 of 1 loaded');
    await p.getByText('Evidence details', { exact: true }).click();
    await capture(p, 'news-evidence-fixture');
  }));

test('empty and malformed news responses remain distinct and the query can recover', async (t) => {
  let bad = false;
  await scenario(
    t,
    async (p) => {
      await go(p, '/dashboard/news');
      await waitText(p, 'No matching articles returned');
      await capture(p, 'empty-news', false);
      bad = true;
      await go(p, '/dashboard/news');
      await waitText(p, 'Article feed unavailable');
      bad = false;
      await p.getByRole('button', { name: 'Retry' }).click();
      await waitText(p, 'No matching articles returned');
    },
    {
      handle: (u, r, reply) =>
        u.pathname === '/api/news'
          ? reply(bad ? { items: {} } : { items: [], nextCursor: null })
          : undefined,
    },
  );
});

test('keyboard search, drawer focus and seven responsive widths', async (t) =>
  scenario(t, async (p) => {
    await go(p, '/dashboard');
    await waitText(p, '120.25');
    await p.getByRole('button', { name: 'Collapse sidebar' }).click();
    await p
      .getByRole('navigation', { name: 'Workspace navigation' })
      .getByRole('link', { name: 'Securities' })
      .waitFor();
    await p.keyboard.press('Control+k');
    await p.getByRole('searchbox', { name: 'Find a security or page' }).fill('AMZN');
    await waitText(p, 'No matches.');
    await p.getByRole('searchbox', { name: 'Find a security or page' }).fill('AAPL');
    await p.keyboard.press('Enter');
    await p.getByRole('heading', { name: 'AAPL', exact: true }).waitFor();
    await waitText(p, '120.25');
    for (const width of [360, 390, 768, 1024, 1280, 1440, 1920]) {
      await p.setViewportSize({ width, height: width < 600 ? 844 : 1000 });
      for (const route of [
        '/dashboard',
        '/dashboard/stocks',
        '/dashboard/stocks/AAPL',
        '/dashboard/news',
        '/dashboard/watchlist',
        '/dashboard/analytics',
      ]) {
        await go(p, route);
        await waitText(p, 'Catalog connected');
        if (route === '/dashboard' || route === '/dashboard/stocks' || route.endsWith('AAPL'))
          await waitText(p, '120.25');
        if (route.endsWith('news')) await waitText(p, '1 of 1 loaded');
        assert.ok(
          await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
          route + ' at ' + width,
        );
        if (route === '/dashboard' && width === 390) await capture(p, 'after-overview-fixture-390');
        if (route.endsWith('AAPL') && width === 1440) await capture(p, 'security-fixture');
        if (route.endsWith('AAPL') && width === 390) await capture(p, 'security-mobile-fixture');
        if (route.endsWith('analytics') && width === 1440) await capture(p, 'research-scope');
        if (route.endsWith('news') && width === 390) await capture(p, 'news-mobile-fixture');
      }
    }
    await p.setViewportSize({ width: 390, height: 844 });
    await p.getByRole('button', { name: 'Open navigation' }).click();
    await p.getByRole('dialog').waitFor();
    await capture(p, 'mobile-navigation', false);
    for (let i = 0; i < 9; i++) {
      await p.keyboard.press('Tab');
      assert.ok(await p.evaluate(() => !!document.activeElement.closest('[role=dialog]')));
    }
    await p.keyboard.press('Escape');
    await p.waitForFunction(
      () => document.activeElement?.getAttribute('aria-label') === 'Open navigation',
    );
    await p.getByRole('button', { name: 'Open navigation' }).click();
    await p.getByRole('dialog').getByRole('link', { name: 'News intelligence' }).click();
    await p.getByRole('heading', { name: 'News intelligence' }).waitFor();
  }));

test('catalog validation, empty raw history and local watchlist survive navigation', async (t) =>
  scenario(t, async (p, seen) => {
    await go(p, '/dashboard/stocks/UNKNOWN');
    await waitText(p, 'Untracked security');
    assert.ok(!seen.some((u) => u.pathname.includes('UNKNOWN')));
    await go(p, '/dashboard/stocks/TSLA');
    await waitText(p, 'No stored prices returned');
    await go(p, '/dashboard/watchlist');
    await waitText(p, 'Catalog connected');
    await p.getByLabel('Add a tracked symbol').selectOption('AAPL');
    await p.getByLabel('Remove AAPL from watchlist').waitFor();
    await p.reload();
    await p.getByLabel('Remove AAPL from watchlist').click();
    await waitText(p, 'Your watchlist is empty');
  }));

test('SSE reconnects once, retains newest data and closes on navigation', async (t) =>
  scenario(t, async (p) => {
    await go(p, '/dashboard/stocks/AAPL');
    await waitText(p, 'Sentiment stream connected');
    await p.waitForFunction(() => window.fixtureStreams.filter((s) => !s.closed).length === 1);
    const emit = async (data) =>
      p.evaluate(
        (d) =>
          window.fixtureStreams
            .at(-1)
            .dispatchEvent(new MessageEvent('sentiment-update', { data: JSON.stringify(d) })),
        data,
      );
    await emit({ ...summary[0], ticker: 'MSFT' });
    await waitText(p, 'Sentiment stream connected · An invalid stream update was ignored.');
    const next = { ...summary[0], rollingAverage: 0.765, generatedAt: '2026-11-27T04:32:00Z' };
    await emit(next);
    await waitText(p, '+0.765');
    await emit(next);
    await emit({ ...next, rollingAverage: -1, generatedAt: time });
    await waitText(p, '+0.765');
    await p.evaluate(() => {
      const s = window.fixtureStreams.at(-1);
      s.onerror();
      s.onerror();
    });
    await waitText(p, 'Sentiment stream reconnecting');
    await waitText(p, 'Sentiment stream connected');
    assert.deepEqual(await p.evaluate(() => window.fixtureStreams.map((s) => s.closed)), [true, false]);
    await p
      .getByRole('navigation', { name: 'Workspace navigation' })
      .getByRole('link', { name: 'Watchlist' })
      .click();
    await p.getByRole('heading', { name: 'Watchlist', exact: true }).waitFor();
    assert.ok(await p.evaluate(() => window.fixtureStreams.every((s) => s.closed)));
  }));

test('summary refresh failure retains marked stale rows; empty Flux and degraded health are readable', async (t) => {
  let malformed = false;
  await scenario(
    t,
    async (p) => {
      await p.clock.install({ time: new Date('2026-11-27T04:31:00Z') });
      await go(p, '/dashboard');
      await waitText(p, '120.25');
      await waitText(p, 'degraded');
      await waitText(p, '+0.375');
      malformed = true;
      await p.clock.fastForward(30000);
      await waitText(p, 'Stale Sentiment summary');
      await waitText(p, '+0.375');
      await p.route('**/api/sentiment/summary', (r) => r.fulfill({ status: 200, body: '' }));
      await p.getByRole('button', { name: 'Retry', exact: true }).click();
      await waitText(p, 'No recent scored headlines returned');
    },
    {
      handle: (u, r, reply) =>
        u.pathname === '/api/health'
          ? reply({ status: 'degraded', components: [{ name: 'redis', status: 'unreachable' }] }, 503)
          : malformed && u.pathname === '/api/sentiment/summary'
            ? r.fulfill({ body: 'broken JSON' })
            : undefined,
    },
  );
});

test('partial financial records and upstream quote errors preserve independent fields', async (t) =>
  scenario(
    t,
    async (p) => {
      await go(p, '/dashboard');
      const aapl = p.locator('.security-table tbody tr').filter({ hasText: 'AAPL' });
      await waitText(p, 'Some quote reads failed');
      assert.match(await aapl.innerText(), /Read failed/);
      assert.match(await aapl.innerText(), /Unclassified/);
      assert.doesNotMatch(await aapl.innerText(), /Neutral|0\.000/);
      const partial = p.getByRole('row').filter({ hasText: 'NVDA' });
      assert.match(await partial.innerText(), /Stale/);
      await p.getByRole('button', { name: 'Observation times' }).click();
      assert.equal(await partial.locator('time').getAttribute('datetime'), '2026-11-26T04:30:00Z');
      await go(p, '/dashboard/stocks/AAPL');
      await waitText(p, 'No stored prices returned');
      assert.match(
        await p.getByText('Rolling sentiment', { exact: true }).locator('..').innerText(),
        /Sample count unavailable/,
      );
      assert.match(await p.getByText('Reported volume', { exact: true }).locator('..').innerText(), /0/);
    },
    {
      handle: (u, r, reply) => {
        if (u.pathname === '/api/price/AAPL') return reply({ code: 'DATA_SOURCE_UNAVAILABLE' }, 503);
        if (u.pathname === '/api/price/NVDA')
          return reply({ ticker: 'NVDA', regularMarketChangePercent: 0.5, fetchedAt: '2026-11-26T04:30:00Z' });
        if (u.pathname === '/api/sentiment/summary')
          return reply([{ ticker: 'AAPL', trend: 'UNKNOWN', rollingAverage: null, sampleCount: null }]);
        if (u.pathname === '/api/price/full/AAPL')
          return reply({
            ticker: 'AAPL',
            price: { ticker: 'AAPL', regularMarketVolume: 0 },
            sentiment: null,
          });
        if (u.pathname === '/api/price/history/AAPL') return reply([]);
      },
    },
  ));

test('HTTPS frontend blocks an insecure API before fetch or stream creation', async (t) => {
  const page = await browser.newPage();
  t.after(async () => {
    await page.unrouteAll({ behavior: 'wait' });
    await page.close();
  });
  const calls = [],
    errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  // Serve the already-built UI under a synthetic HTTPS origin entirely inside Chromium.
  await page.route('**/*', async (r) => {
    const url = new URL(r.request().url());
    if (url.origin !== 'https://sentio.invalid') {
      calls.push(url.pathname);
      return r.abort();
    }
    const response = await page.request.get(origin + url.pathname + url.search);
    return r.fulfill({ response });
  });
  await page.goto('https://sentio.invalid/dashboard');
  await waitText(page, 'This workspace requires an HTTPS backend.');
  await waitText(page, 'Security catalog unavailable');
  assert.deepEqual(calls, []);
  assert.deepEqual(errors, []);
});

test('quote provenance and infrastructure probes stay available on demand', async (t) =>
  scenario(t, async (p) => {
    await go(p, '/dashboard');
    const row = p.getByRole('row').filter({ hasText: 'TSLA' });
    await row.getByText('Stale', { exact: true }).waitFor();
    const toggle = p.getByRole('button', { name: 'Observation times' });
    assert.equal(await toggle.getAttribute('aria-pressed'), 'false');
    assert.equal(await row.locator('time').count(), 0);
    await toggle.click();
    assert.equal(await row.locator('time').getAttribute('datetime'), '2026-11-26T04:30:00Z');
    await toggle.click();
    assert.equal(await row.locator('time').count(), 0);
    assert.equal(await row.getByText('Stale').isVisible(), true);
    const health = p.locator('.health-disclosure');
    await health.locator('summary').focus();
    await p.keyboard.press('Enter');
    for (const name of ['API health', 'Kafka', 'Redis', 'Sentiment stream']) {
      assert.equal(await health.getByText(name, { exact: true }).isVisible(), true);
    }
  }));

test('sparse charts support keyboard inspection, pinning and signed scale values', async (t) =>
  scenario(t, async (p) => {
    await go(p, '/dashboard/stocks/AAPL');
    const plot = p.locator('.observation-chart').first();
    const points = plot.getByRole('button');
    await points.last().waitFor();
    assert.equal(await points.count(), 3);
    assert.equal(await points.last().getAttribute('tabindex'), '0');
    await points.last().focus();
    await p.keyboard.press('Home');
    assert.equal(await points.first().evaluate((el) => el === document.activeElement), true);
    await p.keyboard.press('ArrowRight');
    await p.keyboard.press('Enter');
    await p.mouse.move(0, 0);
    const tooltip = plot.getByRole('tooltip');
    assert.match(await tooltip.innerText(), /Pinned/);
    assert.equal(await tooltip.locator('strong').innerText(), '121.25');
    assert.equal(await tooltip.locator('time').getAttribute('datetime'), '2026-11-26T04:30:00.000Z');
    await p.keyboard.press('Escape');
    assert.equal(await points.nth(1).getAttribute('aria-pressed'), 'false');
    await p.keyboard.press('End');
    assert.equal(await points.last().evaluate((el) => el === document.activeElement), true);
    await plot.getByText('Observation values', { exact: true }).click();
    assert.equal(await plot.locator('tbody tr').count(), 3);
    const meter = p.getByRole('meter', { name: 'Rolling sentiment score' });
    for (const [attr, expected] of [['aria-valuemin', '-1'], ['aria-valuemax', '1'], ['aria-valuenow', '0.375']]) {
      assert.equal(await meter.getAttribute(attr), expected);
    }
  }));

test('coincident observations retain both values, event IDs and their shared timestamp', async (t) =>
  scenario(t, async (p) => {
    await go(p, '/dashboard/stocks/AAPL');
    const plot = p.locator('.observation-chart').first();
    await plot.getByText('Observation values', { exact: true }).click();
    assert.equal(await plot.locator('.chart-x span').count(), 1);
    assert.equal(await plot.locator('.chart-y span').count(), 1);
    assert.equal(await plot.locator('.plot-point').count(), 2);
    const values = await plot.locator('tbody tr td:last-child').allTextContents();
    assert.deepEqual(values.map(Number), [1.25e-9, 1.25e-9]);
    await p.getByText('Price provenance', { exact: true }).click();
    await p.getByText('same-time-1', { exact: true }).waitFor();
    await p.getByText('same-time-2', { exact: true }).waitFor();
    await p.route('**/api/price/history/AAPL*', route => route.fulfill({ json:
      [0, 60_000].map(offset => ({
        ticker: 'AAPL', eventId: 'minute-' + offset, price: 10,
        observedAt: new Date(Date.parse(time) + offset).toISOString(), ingestedAt: time,
      })),
    }));
    await p.reload();
    await plot.getByRole('button').last().waitFor();
    const ticks = await plot.locator('.chart-x span').allTextContents();
    assert.ok(ticks.length > 2);
    assert.equal(new Set(ticks).size, ticks.length);
  }, {
    handle: (u, r, reply) => u.pathname === '/api/price/history/AAPL'
      ? reply([1, 2].map(i => ({
          ticker: 'AAPL', eventId: 'same-time-' + i, price: 0.00000000125,
          observedAt: time, ingestedAt: time,
        })))
      : undefined,
  }));

test('a terminal first news page exposes full, copyable evidence IDs', async (t) =>
  scenario(t, async (p) => {
    await p.context().grantPermissions(['clipboard-read', 'clipboard-write'], { origin });
    await go(p, '/dashboard/news');
    await waitText(p, '1 of 1 loaded');
    assert.equal(await p.getByRole('button', { name: 'Load more articles' }).count(), 0);
    await p.getByText('Evidence details', { exact: true }).click();
    const id = article().articleId;
    const disclosure = p.getByLabel('Inspect full article ID');
    assert.ok((await disclosure.innerText()).length < id.length);
    await disclosure.click();
    assert.equal(await p.locator('.full-id').innerText(), id);
    await p.getByRole('button', { name: 'Copy full article ID' }).click();
    await waitText(p, 'Copied');
    assert.equal(await p.evaluate(() => navigator.clipboard.readText()), id);
  }, { handle: (u, r, reply) => u.pathname === '/api/news'
    ? reply({ items: [article()], nextCursor: null }) : undefined }));

test('rendered workspace screenshots and accessibility at desktop and mobile widths', async (t) => {
  const scenes = [
    ['overview', '/dashboard', '120.25'],
    ['security', '/dashboard/stocks/AAPL', 'Sentiment stream connected'],
    ['news', '/dashboard/news', '1 of 1 loaded'],
    ['research', '/dashboard/analytics', 'Synthetic fixtures exercise'],
    ['disconnected', '/dashboard', 'Security catalog unavailable'],
    ['empty', '/dashboard/news', 'No matching articles returned'],
    ['home', '/', 'Financial research workspace'],
    ['directory', '/dashboard/stocks', '120.25'],
    ['watchlist', '/dashboard/watchlist', 'Your watchlist is empty'],
  ];
  const captureScenes = new Set(['overview', 'security', 'news', 'research', 'disconnected', 'empty']);
  let scanCount = 0;
  for (const width of [1440, 390]) {
    for (const [scene, route, ready] of scenes) {
      await t.test(scene + ' at ' + width, async (subtest) => scenario(subtest, async (page) => {
        await page.setViewportSize({ width, height: width === 390 ? 844 : 1000 });
        await go(page, route);
        await waitText(page, ready);
        if (scene === 'security') await page.locator('.plot-point').nth(1).click();
        if (scene === 'news') {
          await page.getByRole('button', { name: 'Load more articles' }).click();
          await waitText(page, '2 of 2 loaded');
          assert.equal(await page.getByRole('button', { name: 'Load more articles' }).count(), 0);
          await page.getByText('Evidence details', { exact: true }).first().click();
        }
        if (captureScenes.has(scene)) {
          await waitText(page, scene === 'disconnected' ? 'Catalog offline' : 'Catalog connected');
          await page.evaluate(() => window.scrollTo(0, 0));
          await capture(page, scene + '-' + width, true, true);
        }

        await page.addScriptTag({ path: require.resolve('axe-core/axe.min.js') });
        async function checkAccessibility(state) {
          const violations = await page.evaluate(async () => {
            const result = await window.axe.run(document, {
              runOnly: { type: 'tag', values: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'] },
            });
            return result.violations.map(v => ({ rule: v.id, targets: v.nodes.map(n => n.target) }));
          });
          assert.deepEqual(violations, [], state);
          scanCount++;
        }
        await checkAccessibility(scene);
        if (scene === 'overview') {
          await page.getByRole('button', { name: 'Search workspace' }).click();
          await checkAccessibility('workspace search');
          await page.keyboard.press('Escape');
          if (width === 390) {
            await page.getByRole('button', { name: 'Open navigation' }).click();
            await checkAccessibility('mobile navigation');
          }
        }
        if (scene === 'news' && width === 390) {
          await page.getByRole('button', { name: 'Filters', exact: true }).click();
          await checkAccessibility('expanded news filters');
        }
      }, {
        offline: scene === 'disconnected',
        handle: (url, route, reply) => scene === 'empty' && url.pathname === '/api/news'
          ? reply({ items: [], nextCursor: null }) : undefined,
      }));
    }
  }
  assert.equal(scanCount, 22);
});

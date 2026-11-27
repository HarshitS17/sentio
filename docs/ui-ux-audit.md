# Sentio frontend audit
## Baseline — 27 November 2026
Inspected the working tree at b0759443eb5229e239b35d68dcf0126d3ef06a36 on main, one commit ahead of origin/main. Baseline status contained 45 modified paths, one deletion and 30 untracked entries in short status (directories grouped). Prior changes include public APIs, frontend integrations, eight database migrations, scripts, provider restrictions and research milestones. The working tree is the comparison point.

## Architecture and delivery
Next.js 16.2.12 App Router, React 19.2.4, strict TypeScript, Tailwind v4/PostCSS and Turbopack. npm lockfile, standard dev/build/start scripts. Root layout uses local system fonts and a single dark theme. Client routes use native fetch/EventSource, React hooks, local storage and browser navigation. Lucide, Framer Motion, Recharts and Radix primitives are installed. Public Spring WebFlux reads use CORS, with a build-time NEXT_PUBLIC_API_URL (default localhost:8080). The UI has no authentication or admin use case. CI uses Node 22, npm ci, eslint, tsc and next build. Existing deployment configuration is outside this change.

## Routes and preservation
| Route | Baseline behavior |
|---|---|
| / | Product entry and dashboard links |
| /login | Redirect to overview |
| /dashboard | Rolling sentiment, market distribution, recent scored headlines, configured stocks, health probes and one named SSE subscription |
| /dashboard/stocks | Catalog search, change/score sorting, quote and score fields |
| /dashboard/stocks/[ticker] | Catalog validation, independent price/sentiment, volume, archive and pipeline headlines, gauge and hourly sentiment |
| /dashboard/news | Persisted headline search, ticker and sentiment filters, ticker deep link, keyset pagination, source links |
| /dashboard/watchlist | Browser-local add/remove with sentio.watchlist.v1 |
| /dashboard/{alerts,analytics,reports,settings} | Individually reachable status pages; alerts, combined historical analytics, reports and accounts unavailable |

## Public read integrations
| GET endpoint | Meaning and baseline use |
|---|---|
| /api/tickers | Canonical symbol and trackingStatus only. Search and all ticker-specific queries depend on this list. |
| /api/health | 200 operational or 503 with structured dependency probes. Connectivity says nothing about coverage. |
| /api/sentiment/summary | Array of rolling snapshots. Empty Flux can yield an empty body. Overview, directory and watchlist refresh every 30s. |
| /api/price/{ticker} | Cached price, daily change, volume and poller's fetchedAt. Cache has a five-minute TTL. |
| /api/price/full/{ticker} | Independent nullable price and sentiment; detail refreshes at 60s. |
| /api/sentiment/snapshot/{ticker} | Standalone snapshot adapter, no active route calls it. |
| /api/sentiment/stream/{ticker} | Named sentiment-update, initial snapshot when available, heartbeat comments. Browser closes and backs off on errors. |
| /api/news | Title, source, article identity, publication/ingestion/scoring, score and model. Server supports ticker/sentiment/q/from/to/limit/cursor. |
| /api/price/history/{ticker} | Present in the working backend, absent in the original UI. Up to 500 raw observations, inclusive Instant bounds. No currency, exchange, adjusted bars or verified exchange time. |

## UX, accessibility and performance
Desktop baseline has a wide floating rail, status represented primarily by colored dots, five metric cards and a large empty chart above the tracked securities. At 390px the viewport ends before the securities section. Dark low-contrast captions, local-time-only chart ticks, smoothed lines spanning empty periods and a 720px-minimum directory table impede interpretation. Search uses a div dialogue without focus containment or restoration. The mobile menu has similar keyboard limitations. Repeated bespoke surfaces, inline colors and animation complicate maintenance. A missing-price row can still be labeled live.

The command palette and pages fetch separate catalogs. The overview refreshes prices after every summary as well as on the 60s price interval. Successful HTTP refreshes are presented as updates to data. API clients trust casts, conflate HTTP failures with empty results and lack deadlines/abort. Cached streams can override newer HTTP data. Null trend defaults to neutral; missing counts can become zero. Detail assumes USD and publication can be silently replaced by ingestion in article displays. Watchlist mutations can drop hidden symbols. News renders descriptions although reproduction permission is not represented in its DTO.

## Capability assessment before implementation
| Status | Scope |
|---|---|
| Implemented and verified | Production frontend builds; lint/type checks, offline rendered overview, Java public API and research regression suites. |
| Implemented but unverified | Populated browser interactions, reconnection, on-device assistive technology and production data availability. |
| Partially implemented | Price history backend without UI, stale/error handling, keyboard search, provenance and filter deep links. |
| Research-only | India-first pilot mappings, historical story identities, event/relevance rules, source grants, point-in-time exports and synthetic evaluations. M5.9.1 recorded a bounded capture with zero eligible persisted observations. |
| Unavailable | Public event taxonomy/results, experiment metrics, verified currency/exchange, user accounts, alerts and reports. |
| Future capability | Real-data validation, stock-movement forecasts and a broader licensed public product. |

The configured public ticker list can differ from the five India research issuers. Preserve both boundaries. M4.4 and M4.5 establish event classification and evidence gates; M5.4–M5.9.1 document price integrity, rights, prospective clocks and bounded GDELT capture. Previous operator approval for one capture conveys no permission for another.

## Verification before edits
- npm run lint and npx --no-install tsc --noEmit passed.
- npm run build compiled in 2.6s and generated 13 pages. Turbopack required local worker socket access.
- mvn -o test passed, 123 run, 3 intentional skips, 0 errors/failures. The initial sandbox run could not bind embedded Kafka. Local test socket and Docker access resolved it.
- python3 -m unittest discover -s research -v passed all 40 with local Docker. The first sandbox run skipped the two Docker test classes.
- Local production Chromium captures at 1440×1000 and 390×844 used blocked API requests, with zero document overflow. Dashboard JavaScript resource decoded body sizes at capture were 1,075,652 and 1,035,901 bytes respectively (includes any Next prefetch before capture). No frontend regression suite existed.

[Desktop baseline](ui-ux/screenshots/before-overview-1440.png) · [Mobile baseline](ui-ux/screenshots/before-overview-390.png)

## Implementation plan
1. Keep the public routes and backend contracts. Validate responses, isolate independent data states and remove duplicate polls.
2. Replace floating chrome with a compact research workspace, semantic tokens, keyboard-accessible search and a mobile drawer.
3. Put catalog coverage and available evidence first. Use sortable rows, explicit clocks, sparse observation plots and inspectable values.
4. Integrate public raw history, preserve archive pagination and identity, expose publication filters and provenance. Explain the research boundary within the workspace.
5. Exercise production routes with deterministic browser fixtures and an actual disconnected API, compare screenshots, then repeat baseline checks.

# Sentio frontend modernization — implementation report

**COMPLETE AND VERIFIED** for the local frontend milestone. Verified the production application with the real Spring HTTP API and native EventSource on an isolated, migrated database. Deterministic browser fixtures cover populated financial responses, refresh failures and stream recovery. Public deployment and real-data model validation are outside this milestone.

## Baseline and outcome

The original Next.js workspace already had public API integration, a browser-local watchlist and working deep links. Its overview prioritized service dots and a tall chart over securities. Some views used USD for unitless prices, filled missing classifications with neutral, and used ingestion time where the reader could interpret it as publication. Detail had no public history view despite an implemented backend endpoint.

The new workspace puts a sortable security table immediately after a compact coverage strip. News uses a chronological reading column with expandable provenance. Security detail has independent price and sentiment views with explicit clocks and accessible point values. Each public route remains reachable. The analytics URL now explains research scope and availability.

| Capability | Final classification | Evidence |
|---|---|---|
| Public catalog, overview, directory, security detail, news, watchlist, keyboard search | Implemented and verified | Production route suite, real empty API plus deterministic populated fixtures |
| Raw historical prices, sparse sentiment visualization, provenance and pagination | Implemented and verified | Public history/news reads, fixture data and interaction checks |
| Production-host connectivity, production data population | Implemented but unverified in that environment | Local HTTP, CORS and SSE verified; deployment excluded |
| Historical cross-series analysis | Partially implemented | Independently timestamped observations available. No aligned performance or causality model |
| Issuer mapping, event classification, historical story grouping and evaluation pipeline | Research-only | Private research infrastructure has no authorized public results endpoint |
| Currency, exchange, company name and model accuracy in the public UI | Unavailable | Absent from the public contracts |
| Stock-movement prediction and validated financial product | Future capability | Real-data evidence gate remains open |

## Visual and interaction changes

- A ruled masthead, compact rail, system typography, tabular numbers and a three-stroke Sentio mark establish the visual identity. Quotes and percentage changes align at the right edge. Color is paired with direction labels or signs.
- Search uses one shared public catalog. The desktop rail collapses, mobile navigation traps focus, and Ctrl/⌘ K opens search. Escape returns focus to the trigger.
- The directory and overview support symbol filtering and sort direction in the URL. The watchlist retains its original storage key and keeps unavailable saved symbols during mutations. Storage failures have visible feedback.
- News filters use the existing title, ticker, sentiment and UTC publication bounds. Source filtering applies to loaded articles only. Pagination uses the backend cursor. Evidence details show the article ID, available source, ingestion/scoring times, model and score. Article bodies and descriptions are excluded from rendering.
- Observation plots position individual points by elapsed time. They support keyboard focus, touch, inspectable values and sparse observations. Prices use source units. History retains each event’s identity even when timestamps coincide.
- The local React review and screenshot pass led to a distinct disconnected view, collapsed secondary mobile news filters, tighter table rows and adjacent security plots. An accessibility pass caught a definition-list markup issue in the metric strip, which was corrected and rechecked.

## Before and after

Both disconnected comparisons use a local production build, a cold browser page and blocked API reads. The baseline mobile screen ended in the metrics. The final mobile screen presents the failed catalog read, retry and alternative research views before system health. Numerical test-fixture screenshots are marked in the image.

| View | Screenshots |
|---|---|
| Desktop overview, disconnected | [Before](ui-ux/screenshots/before-overview-1440.png) · [After](ui-ux/screenshots/after-overview-1440.png) |
| Mobile overview, disconnected | [Before](ui-ux/screenshots/before-overview-390.png) · [After](ui-ux/screenshots/after-overview-390.png) |
| Overview with actual local API and empty stores | [Local Spring response](ui-ux/screenshots/after-overview-local-api.png) |
| Populated overview, test fixtures | [Desktop](ui-ux/screenshots/after-overview-fixture-1440.png) · [Mobile](ui-ux/screenshots/after-overview-fixture-390.png) |
| Security analysis, test fixtures | [Desktop](ui-ux/screenshots/security-fixture.png) · [Mobile](ui-ux/screenshots/security-mobile-fixture.png) |
| News | [Expanded evidence](ui-ux/screenshots/news-evidence-fixture.png) · [Mobile feed](ui-ux/screenshots/news-mobile-fixture.png) · [Empty response](ui-ux/screenshots/empty-news.png) |
| Other states | [Loading directory](ui-ux/screenshots/loading-directory.png) · [Navigation drawer](ui-ux/screenshots/mobile-navigation.png) · [Research scope](ui-ux/screenshots/research-scope.png) |

## API compatibility and research integrity

All network reads target the configured public backend. The existing environment name, methods, CORS behavior and named SSE events are preserved. The only newly consumed endpoint is the already implemented price-history GET. It requests up to 100 raw observations on detail entry or manual recovery. Direct detail data reads are gated on catalog membership. API failures have a ten-second deadline, cancellation on teardown, shape validation and scope-aware state. The previous summary-triggered quote refresh was removed. Summary refreshes every 30 seconds and quotes every 60 seconds. Detail retains its 60-second snapshot/news cadence. Public health probes run on overview.

| Actual local browser request | Result on empty migrated database |
|---|---|
| GET /api/tickers | 200, four configured public symbols |
| GET /api/health | 200, operational probes |
| GET /api/sentiment/summary | 200, empty result |
| GET /api/price/{ticker} | 404 for the four tracked symbols. Missing quotes displayed independently |
| GET /api/price/full/AAPL | 200, nullable components handled |
| GET /api/price/history/AAPL?limit=100 | 200, empty historical view |
| GET /api/news, filtered on AAPL | 200, empty persisted archive |
| GET /api/sentiment/stream/AAPL | 200, native browser stream connected through CORS; disconnected on navigation |
| GET /api/sentiment/snapshot/AAPL | Standalone browser check returned 404 DATA_UNAVAILABLE |

The browser accepts bounded reconnect delays of 1–30 seconds, closes superseded streams, validates the symbol and the payload, and suppresses older or repeated timestamped updates. A successful connection never supplies a financial observation by itself. Quote fetches at least five minutes old and snapshot generation times at least ten minutes old are labeled stale, using the repository's cache lifetimes. A failed refresh can also mark retained values stale. These thresholds describe feed age, without asserting exchange latency.

Browser read time, provider fetch time, archive publication time, ingestion and scoring retain their distinct meanings. The news date filter uses publication time as specified by the server. Missing publication time is visible even when the archive orders an item by ingestion. Labels, scores, counts, volume and prices preserve meaningful zeros and missing values separately. No provider polling, ingestion grant, research artifact exposure, prediction, currency conversion or new backend endpoint was introduced.

## Verification

| Check | Exact command or method | Baseline | Final |
|---|---|---|---|
| Lint, from sentio-ui | npm run lint | Passed | Passed, zero diagnostics |
| TypeScript, from sentio-ui | npx --no-install tsc --noEmit (final equivalent ./node_modules/.bin/tsc --noEmit) | Passed | Passed |
| Production | NEXT_TELEMETRY_DISABLED=1 NEXT_PUBLIC_API_URL=http://127.0.0.1:18080 npm run build | Passed | Passed, 13/13 static generation entries |
| Browser fixtures and visual captures | SENTIO_SCREENSHOT_DIR=../docs/ui-ux/screenshots npm test | No suite | 11 passed, 0 failed, 0 skipped |
| Java including ephemeral database and broker integration | mvn -o test | 123 run, 120 passed, 3 skipped | 123 run, 120 passed, 3 skipped, 0 failures/errors |
| Research including PostgreSQL | python3 -m unittest discover -s research -v | 40 passed | 40 passed, 0 skipped |
| Whitespace | git diff --check | — | Passed |

The three Java opt-ins are the DOC live capture, RSS live capture and retained-snapshot replay. The test runs kept all three opt-ins disabled. Baseline sandbox attempts could not bind Turbopack/embedded Kafka or reach Docker. Rerunning with local test permissions produced the full results above.

The browser suite checks all original routes, supported-symbol lookup, unknown ticker rejection, independently missing price/sentiment, exact zeros, stale refreshes, malformed responses, 503 health bodies, an empty Flux body, URL filters, cursor overlap by article ID, watchlist persistence, keyboard and mobile navigation, SSE recovery/cleanup and HTTPS mixed-content blocking. It measures document width on the six main workspace views at 360, 390, 768, 1024, 1280, 1440 and 1920 px. All 42 route/width checks passed.

A separate Chromium smoke run used the production Next server, real Spring controllers, PostgreSQL 16, Redis 7, embedded Kafka and native EventSource. All services were local test instances. A fresh database initially returned HTTP 500 for the news and history reads because the tables were missing. Applying the existing V1–V8 migrations with Flyway before Spring startup resolved both. This prerequisite is included in the frontend runbook.

Axe-core 4.12.1 was run against seven pages at 1440 and 390 px plus desktop/mobile search, the mobile drawer and expanded mobile filters. All 18 final scans reported zero violations under the WCAG A/AA tag set through 2.2. Keyboard focus containment and return, mobile navigation, and both the rendered desktop and mobile layouts were additionally checked. Automated results do not establish full WCAG conformance.

## Build and performance

| Local measurement | Baseline | Final |
|---|---:|---:|
| Next compilation phase | 2.6 s | 1.432 s |
| Next TypeScript phase | 2.0 s | 1.649 s |
| Decoded Next JavaScript resources at 1440 px | 1,075,652 bytes | 642,957 bytes |
| Decoded Next JavaScript resources at 390 px | 1,035,901 bytes | 632,856 bytes |

JavaScript figures sum same-origin Next static JavaScript Resource Timing decodedBodySize values on the disconnected overview, 450 ms after the visible failure. They include completed prefetches and exclude compressed transfer accounting. Both runs used the same Chromium installation, production-mode Next and fresh pages. Build times are single-run observations. This exercise did not measure production TTFB, LCP or INP. The active research views use lightweight observation plots and do not load the previous animated area-chart/gauge stack.

## Important files and dependencies

| Paths relative to the repository | Purpose |
|---|---|
| sentio-ui/src/app/globals.css, layout.tsx, favicon.ico, page.tsx | Tokens, responsive shell styling, product metadata and entry |
| sentio-ui/src/components/layout/{Catalog,Shell,Sidebar,TopNav,CommandPalette}.tsx | Shared catalog, route hierarchy, dialogs, connection state |
| sentio-ui/src/app/dashboard and its stocks, news, watchlist and analytics routes | Public research workflows |
| sentio-ui/src/components/shared/{Workspace,SecurityTable,Article,FeatureStatus}.tsx | Reusable surface states, sortable observations, article provenance |
| sentio-ui/src/components/charts/ObservationPlot.tsx and components/ui/SentimentBadge.tsx | Timestamped evidence and labeled directions |
| sentio-ui/src/lib/{api,decode,live-data,url,constants}.ts and src/types/index.ts | Typed public reads, adapter validation, safe links, clocks and navigation |
| sentio-ui/src/hooks/{use-resource,use-live-data,use-sentiment-stream,use-price-polling}.ts | Request lifecycles, independent updates and stream handling |
| sentio-ui/tests/{fixtures,workspace.test}.mjs | Isolated, deterministic production-browser regressions |
| sentio-ui/package.json and package-lock.json | npm test and pinned development browser dependency |
| README.md, sentio-ui/README.md and docs/ui-ux* | Product scope, run instructions, audit, design rules, screenshots and verification |

Playwright 1.62.1 (Apache-2.0) is the sole new direct dependency and is development-only. Its browser driver supports testing real layout, focus, navigation and stream lifecycles. The lockfile records its transitive driver and optional platform dependency. Existing runtime dependencies remain available. No remote fonts, decorative assets or paid services were added.

## Limitations and local operation

The smoke database had genuine catalog and health responses and empty financial stores. Populated browser examples are synthetic test evidence. They establish rendering and interaction behavior only. Production data availability, assistive-device sessions, Safari/Firefox behavior and a production deployment were not verified. Public APIs cannot provide exchange-local clocks, verified currency/exchange, complete market news coverage, event intelligence or prediction evaluation. The UI uses UTC and shows exactly the supported public scope.

Use the [frontend runbook](../sentio-ui/README.md#local-api-on-a-fresh-development-database) for the exact clean-terminal service, migration, backend and frontend commands. After starting the local Compose services and applying Flyway migrations, run `./mvnw spring-boot:run` at the repository root. In a second terminal, from `sentio-ui`, run `npm ci` and `NEXT_PUBLIC_API_URL=http://localhost:8080 npm run dev`. Open http://localhost:3000/dashboard. The API listens on http://localhost:8080. The runbook keeps external polling disabled and uses local credentials supplied by the operator.

## Git state

HEAD remains b0759443eb5229e239b35d68dcf0126d3ef06a36 on main, one commit ahead of origin/main. Final grouped short status shows 54 modified tracked paths, one pre-existing deletion and 38 untracked entries. The baseline was 45 modified, one deletion and 30 untracked entries. These totals include earlier backend, research and frontend work. All changes are unstaged. The milestone was left in the working tree, without a commit, push or deployment.

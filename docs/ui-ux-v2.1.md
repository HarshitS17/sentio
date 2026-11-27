# Sentio V2.1 visual refinement

The 390px market overview now fits all four fixture securities in the first viewport. Its full-page height fell from 2,645px to 2,023px. The news capture with evidence expanded fell from 1,131px to 901px, while retaining the article’s complete identifier and processing history.

## What changed

- **Market overview.** Price, change, score and sample count align across securities. Phones pair related figures in three columns. Observation times expand on demand, while stale and unavailable values remain visible. A compact system-status disclosure retains the API, Kafka, Redis, stream and health-read details.
- **Security analysis.** The quote strip leads with price and rolling sentiment. The price plot uses elapsed observation time and a price axis fitted to the returned range. The sentiment ruler and historical plot use a fixed −1 to +1 scale. Crosshairs snap to observed points, keyboard navigation moves between them, and selection pins a timestamped readout. The raw values and provider provenance sit directly below the price plot.
- **News intelligence.** Source and publication or ingestion time sit alongside the editorial headline. Expanded evidence uses a compact layout on both widths. Long article IDs can be inspected and copied in full. The feed deduplicates successive pages by article ID and removes the pagination action when the API returns a terminal cursor.
- **Research scope.** The brief leads with the research question and describes the decision cutoff, evaluation baseline, held-out sessions and evidence requirements. Validation status and public availability have their own section. The methodology comes from the existing [India research decision record](INDIA_PREDICTION_MVP.md).
- **Data states.** A disconnected catalog offers retry and links to independent views. An empty archive explains the response while keeping the active filters visible. Read failures, retained stale observations, missing values and reported zeros remain distinguishable.

## Matched screenshots

Both builds used the same deterministic browser fixtures and UTC clock. Captures show the full page from 1440 × 1000 and 390 × 844 viewports at device scale 1. The security after capture has one observed price pinned. Both news captures show the final page with the first article’s evidence open.

| View | Desktop before | Desktop after | Mobile before | Mobile after |
|---|---|---|---|---|
| Market overview | [1440px](ui-ux/v2.1/before/overview-1440.png) | [1440px](ui-ux/v2.1/after/overview-1440.png) | [390px](ui-ux/v2.1/before/overview-390.png) | [390px](ui-ux/v2.1/after/overview-390.png) |
| Security analysis | [1440px](ui-ux/v2.1/before/security-1440.png) | [1440px](ui-ux/v2.1/after/security-1440.png) | [390px](ui-ux/v2.1/before/security-390.png) | [390px](ui-ux/v2.1/after/security-390.png) |
| News intelligence | [1440px](ui-ux/v2.1/before/news-1440.png) | [1440px](ui-ux/v2.1/after/news-1440.png) | [390px](ui-ux/v2.1/before/news-390.png) | [390px](ui-ux/v2.1/after/news-390.png) |
| Research scope | [1440px](ui-ux/v2.1/before/research-1440.png) | [1440px](ui-ux/v2.1/after/research-1440.png) | [390px](ui-ux/v2.1/before/research-390.png) | [390px](ui-ux/v2.1/after/research-390.png) |
| Disconnected catalog | [1440px](ui-ux/v2.1/before/disconnected-1440.png) | [1440px](ui-ux/v2.1/after/disconnected-1440.png) | [390px](ui-ux/v2.1/before/disconnected-390.png) | [390px](ui-ux/v2.1/after/disconnected-390.png) |
| Empty news archive | [1440px](ui-ux/v2.1/before/empty-1440.png) | [1440px](ui-ux/v2.1/after/empty-1440.png) | [390px](ui-ux/v2.1/before/empty-390.png) | [390px](ui-ux/v2.1/after/empty-390.png) |

## Verification

Commands ran from `sentio-ui` against the local production frontend.

| Check | Result |
|---|---|
| `npm run lint` | Passed with zero warnings or errors. |
| `./node_modules/.bin/tsc --noEmit` | Passed with zero diagnostics. |
| `NEXT_TELEMETRY_DISABLED=1 NEXT_PUBLIC_API_URL=http://127.0.0.1:18080 npm run build` | Next.js 16.2.12 production build passed. Static generation completed 13/13, with the ticker detail route served dynamically. |
| `SENTIO_REVIEW_DIR=../docs/ui-ux/v2.1/after npm test` | 34 tests and subtests passed, zero failures or skips. Includes the original 11 regressions, four targeted interaction regressions, and a visual check with 18 page/width subtests. |
| Responsive layout | Six routes at 360, 390, 768, 1024, 1280, 1440 and 1920px. All 42 document-overflow checks passed. |
| Accessibility | axe-core 4.12.1 recorded zero violations in 22 scans using WCAG A/AA tags through 2.2. Scans covered nine page states at both widths, search on both widths, mobile navigation and expanded mobile news filters. Keyboard regressions covered chart navigation, pinning, disclosures, search and drawer focus. |
| Evidence and data behavior | Verified both terminal pagination paths, overlap deduplication, full-ID clipboard contents, coincident observations, stale timestamps, a true zero, sparse history, a degraded health response and SSE reconnection. |

## Files changed in this milestone

| Area | Files |
|---|---|
| Route composition | [Overview](../sentio-ui/src/app/dashboard/page.tsx), [security analysis](../sentio-ui/src/app/dashboard/stocks/%5Bticker%5D/page.tsx), [news](../sentio-ui/src/app/dashboard/news/page.tsx), [research](../sentio-ui/src/app/dashboard/analytics/page.tsx) |
| Components | [ObservationPlot](../sentio-ui/src/components/charts/ObservationPlot.tsx), [SecurityTable](../sentio-ui/src/components/shared/SecurityTable.tsx), [Article](../sentio-ui/src/components/shared/Article.tsx), [EvidenceId](../sentio-ui/src/components/shared/EvidenceId.tsx), [Workspace](../sentio-ui/src/components/shared/Workspace.tsx) |
| Styling and formatting | [Global styles](../sentio-ui/src/app/globals.css), [number formatting](../sentio-ui/src/lib/live-data.ts), [design system](ui-ux-design-system.md) |
| Verification | [Browser tests and capture routine](../sentio-ui/tests/workspace.test.mjs), [package manifest](../sentio-ui/package.json), [lockfile](../sentio-ui/package-lock.json). The manifest now declares the already-locked axe-core version as a direct test dependency. |
| Deliverables | This report and the 24 linked PNGs. |

## Limits

Verification used local Chromium with fixture-backed HTTP and SSE. Real provider behavior, physical devices, other browser engines and manual screen-reader use were outside this run. The public quote contract supplies source units without currency or exchange. Synthetic evidence exercises presentation and pipeline behavior. Real-data predictive performance remains unvalidated.

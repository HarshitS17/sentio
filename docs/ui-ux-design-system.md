# Sentio research workspace design system

## Identity and hierarchy
The masthead pairs a three-stroke mark with a Georgia wordmark. Both live in the repository. The workspace uses system sans for navigation and controls, tabular numerals for comparable measures and system monospace for symbols, counts and identifiers. Editorial serif headlines distinguish source material in the article archive from interface copy. The active research workflow has the strongest contrast; the rail and context bar stay quiet.

A single rail holds the public routes. At narrow widths it becomes a modal drawer. Search accepts supported symbols and pages and opens with Ctrl/⌘ K. Standard links remain available to keyboards. The search panel and drawer use the installed Radix dialog primitive for labeling, Escape, focus containment and return.

## Visual tokens
The source of truth is `sentio-ui/src/app/globals.css`.

| Role | Value or scale | Use |
|---|---|---|
| Canvas / rail | #0B0F14 / #0E141C | Main reading area and navigation |
| Surface / elevated | #111922 / #18232F | Tables, inputs, dialogs |
| Chart paper / grid / reference | #101820 / #273440 / #526273 | Observation field, UTC ticks and zero line |
| Quote strip / evidence detail | #121B25 | Compact numeric summaries and disclosed source metadata |
| Divider / table rule | #2B3847 / #23303E | Separate observations and column groups |
| Primary / secondary / muted text | #E8EDF4 / #ACB9C9 / #91A1B5 | Headings, labels and provenance |
| Interactive accent | #86BAFF | Symbol links, focus outlines, observed points |
| Positive / negative / warning | #65DCB0 / #FF9898 / #F1C476 | Labeled sentiment, signed changes and stale/error states |
| Spacing | 4, 8, 12, 16, 24, 32 px | Compact controls and section rhythm |
| Corners and depth | 5 px control corners, one overlay shadow | Flat data surfaces, elevated dialogs |

Text labels carry meaning alongside color. Selection and numeric values are available with a keyboard. Motion honors reduced-motion preferences. No theme switch or remote font is required.

## Layout by task
- **Overview.** One metric strip leads into the sortable securities table. Below it, a sparse hourly chart and recent headlines share a reading line. A native disclosure summarizes API and stream status and expands to show the latest health read, public probes and stream state. If the catalog cannot be read, the page offers recovery, the independently readable archive and locally saved symbols.
- **Directory and watchlist.** Numeric columns are right-aligned on desktop. Smaller screens pair price with daily change and sentiment with sample count in aligned columns. A local sort selector and symbol links support comparison and drill-down. The observation-times control exposes source clocks, and stale warnings stay visible with it collapsed. The watchlist adds local selection and removal.
- **Security analysis.** One symbol anchors the quote metrics. Raw price observations and the scored sentiment window sit side by side on desktop with separate scales and clock semantics. Both have inspectable values. The archive sits below the measurements.
- **News.** A chronological timestamp column sits beside the issuer, source and headline. Provenance expands in place. Long article IDs show an abbreviated form with separate full-value inspection and copy controls. On phones, secondary filters collapse to reveal the feed sooner.
- **Research scope.** A serif research question introduces the methodology and evidence requirements. A separate reading column records validation status and public availability. No values are copied out of private research storage.

## Values and clocks
Use the returned source unit for prices. The public payload has no verified currency or exchange. Quote change is a signed percentage. Scores are signed VADER compound values on [−1, +1]. Unknown labels and absent scores stay unclassified or unavailable. Zero is displayed when supplied. The browser's successful read time is distinct from fetchedAt, generatedAt, publishedAt, ingestedAt and scoring time. Dates display in UTC; timestamp elements preserve the original instant.

Stored prices are historical raw poll observations. Chart points use elapsed time between actual observations. The overview buckets headline scores by UTC hour and includes only populated hours. A crosshair snaps to observed points. Arrow keys, Home and End move between observations. Click, tap or Enter pins a readout, and Escape clears it. A disclosure contains the original timestamp and numeric value for each point. No lines connect gaps.

## Interaction references
Column sorting and symbol drill-down informed the security tables. [Koyfin watchlists](https://www.koyfin.com/help/mywatchlists/) · [TradingView watchlists](https://www.tradingview.com/support/solutions/43000745825-mastering-the-tradingview-watchlists/)

Navigation hierarchy and alignment informed the rail, toolbar and page-specific layouts. [Linear’s interface redesign](https://linear.app/now/how-we-redesigned-the-linear-ui)

The relationship between security monitoring, source news and analysis informed the evidence-first workspace. [Bloomberg Terminal overview](https://lei.bloomberg.com/assets/resources/Bloomberg_LEI_Webportal_UserGuide.pdf)

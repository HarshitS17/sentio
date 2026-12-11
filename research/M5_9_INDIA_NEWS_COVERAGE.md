# M5.9 — India-first prospective financial news coverage

## Status

**VERIFIED offline implementation; real issuer coverage remains unverified.** No live GDELT request was made in M5.9. The M5.8 RSS response bytes were not retained: the available log records only HTTP 200, 5,370 RSS items, and zero titles passing the earlier `Reliance` prefilter. The expanded five-issuer matcher cannot be run retrospectively against that missing body. The persistent local V8 database still contains **zero** `GDELT_GAL_RSS` observations. No historical receipt time or observation was manufactured.

## Verified NSE pilot identities

The existing `NseSecurityCatalog` holds seven reviewed NSE `EQ` entries from the [NSE NIFTY 50 source list](https://nsearchives.nseindia.com/content/indices/ind_nifty50list.csv), frozen on 2026-11-18. M5.9 enables the five requested entries only when symbol, `EQ` series, expected ISIN, and catalog provenance all agree. The pairings below also appear in NSE issuer materials or quote pages. This repository has no comparable BSE identifier catalog, so no BSE security is enabled.

| Priority | Symbol | Canonical key | Independent NSE evidence |
| ---: | --- | --- | --- |
| 1 | RELIANCE | `NSE_EQ|INE002A01018` | [NSE issuer filing](https://nsearchives.nseindia.com/corporate/ixbrl/INTEGRATED_FILING_INDAS_207709_30102026213255_iXBRL_WEB.html) |
| 2 | TCS | `NSE_EQ|INE467B01029` | [NSE issuer filing](https://nsearchives.nseindia.com/corporate/ixbrl/INTEGRATED_FILING_INDAS_200121_08102026220810_iXBRL_WEB.html) |
| 3 | INFY | `NSE_EQ|INE009A01021` | [NSE issuer filing](https://nsearchives.nseindia.com/corporate/ixbrl/IT_180_20261102_173305515_WEB.html) |
| 4 | HDFCBANK | `NSE_EQ|INE040A01034` | [NSE equity quote](https://www.nseindia.com/get-quotes/equity?symbol=HDFCBANK) |
| 5 | ICICIBANK | `NSE_EQ|INE090A01021` | [NSE equity quote](https://www.nseindia.com/get-quotes/equity?symbol=ICICIBANK) |

These identifiers establish issuer mapping, not permission to obtain NSE prices or the quality of a future news sample.

## Matching and ingestion behavior

`IndiaFirstIssuerMatcher` overlays the existing versioned `SecurityRelevance` rules and reviewed catalog. Full company names, exact ISINs, or exchange-qualified tickers can establish a single strong match. Bare `Reliance`, `RIL`, `TCS`, `HDFC`, `ICICI`, `HDFCBANK`, `ICICIBANK`, and `INFY` do not establish issuer identity, even when financial words appear. The matcher rejects multiple named issuers, another issuer's short alias, negated issuer references, and common subsidiary/product titles such as Reliance Retail and Infosys BPM. It returns explicit rejection reasons; an identifier absent or changed in the reviewed catalog cannot be enabled.

The existing M5.8 RSS adapter now prefilters for any of the five pilot issuer terms while retaining the **ten-candidate cap**. Prefiltering is only candidate selection; `GdeltProspectiveCapture` applies the strong matcher before V8 persistence. It requires exact metadata rights and all five canonical security mappings **before network access**, then the existing store checks the grant again before writing. The DOC API path remains its prior RELIANCE-only path. The feed path retains source IDs, URL-based record identity, SHA-256 checksums, duplicate suppression, append-only revisions, and database-assigned `first_seen_at`/`ingested_at`. Missing RSS dates remain null through V8; neither a feed date nor a later classifier run is backdated into point-in-time research. No publisher body is fetched or stored. Production grants remain empty, and no timer or public endpoint was added.

## Coverage diagnostics and labeled fixture

The only available **real** feed diagnostic is the M5.8 aggregate: 5,370 RSS items, zero `Reliance` title-prefilter matches, zero V8 rows. Because the original RSS bytes are absent, counts for TCS, INFY, HDFCBANK, ICICIBANK, publisher diversity, duplicate URLs, and false matches in that snapshot are **unknown**. The persistent database was queried again in M5.9 and still has zero real feed rows.

The separate **synthetic labeled fixture** `src/test/resources/evaluation/india-news-m59.tsv` contains 26 headlines: 12 single-issuer positives (RELIANCE 3, TCS 3, INFY 2, HDFCBANK 2, ICICIBANK 2) and 14 negatives. Categories: 6 canonical, 4 qualified ticker, 2 true but unresolved aliases, 2 generic, 6 subsidiary, 3 multi-issuer, 1 negation, 1 non-pilot, and 1 unrelated. Against these labels the conservative matcher yields 10 true positives, 0 false positives, 2 false negatives, and 14 true negatives: precision **10/10 = 1.00**, recall **10/12 = 0.833**, F1 **20/22 = 0.909**, and negative-class false association rate **0/14 = 0**. The two missed positives are short-alias cases deliberately withheld for safety. **These are deterministic fixture results, not real-world matching accuracy or news coverage.** The fixture is small, English-only, and cannot estimate performance on syndicated, multilingual, or evolving publisher headlines.

## Verification and remaining boundary

Focused Java tests verify the five mappings, missing-catalog rejection, generic/negated/subsidiary/multi-company decisions, all-five synthetic V8 persistence, duplicate replay, partial-grant rejection before network access, and nullable source dates. The existing V8 append-only and research eligibility gates remain unchanged. The complete Docker-backed Java suite passed **121 tests, zero failures/errors, two intentional skips** (the DOC and RSS opt-in live tests). The complete Docker-backed Python research suite passed **40 tests, zero failures/errors/skips**. No live test was enabled in M5.9. `git diff --check` passed.

No live news sample qualifies for prediction research: there are zero real prospective news observations, no rights-cleared prospective price/action series, no reviewed joint trading-session coverage, and no validated point-in-time feature availability. The synthetic fixture must not be used as a training set or performance claim.

## Exact next step

After **new explicit operator authorization**, make **one** bounded request to the same official Article List RSS endpoint using the opt-in `GdeltFeedLiveCaptureTest` against the isolated persistent V8 database. Keep the ten-candidate limit, all-five source grant, no 429 retry, and no publisher-body fetch. Record per-issuer candidate and rejection counts and verify any inserted rows directly in PostgreSQL. If that single window has no qualifying headline, stop and report the observed coverage rather than loosening the matcher or inventing historical ingestion.

## M5.9.1 single authorized live capture — 2026-11-27 IST

The operator authorized exactly one additional request to the official Article List RSS endpoint. The earlier M5.8 feed request was more than five seconds earlier and had no `Retry-After` header or active cooldown. The M5.9.1 capture used the reviewed metadata source grant and all five catalog mappings before network access, retained the ten-candidate limit, and configured no automatic retry or polling. **Exactly one HTTP request** was sent; no DOC API or publisher URL was requested.

The response was **HTTP 200** in **2,068 ms**. The original **1,382,701-byte** RSS response was retained at [the local snapshot](snapshots/gdelt-gal-2026-11-26T19-05-13.409711Z.rss), with [retrieval manifest](snapshots/gdelt-gal-2026-11-26T19-05-13.409711Z.rss.json). The manifest records source URL, HTTP status, retrieval time **2026-11-26T19:05:13.409711Z** (2026-11-27 00:35:13 IST), byte count, and SHA-256 **`af425ee94ec19dbf7ed8251ac0b3a88a7827c060699054663e12aa0b088c84ee`**. A subsequent local hash check matched. The snapshot contains **4,839 RSS items**, each with `title`, `link`, and `pubDate`; there are no item article-body fields. The channel has a description of the feed, not publisher article bodies. These RSS dates remain source metadata with ambiguous meaning; they do not establish original publisher publication or Sentio receipt time.

| Full-snapshot title finding | Count |
| --- | ---: |
| RELIANCE strong single-issuer matches | 0 |
| TCS strong single-issuer matches | 0 |
| INFY strong single-issuer matches | 0 |
| HDFCBANK strong single-issuer matches | 0 |
| ICICIBANK strong single-issuer matches | 0 |
| Ambiguous pilot-term references | 1 |
| Other rejected pilot references | 0 |
| Unmatched titles | 4,838 |

The single pilot-term title concerned **“self-reliance” in infrastructure and fertiliser**; it was not about Reliance Industries. The existing matcher rejected it as `AMBIGUOUS_ALIAS`. Candidate cap usage was **1 of 10**; candidate accepted **0**, rejected **1**, inserted **0**, duplicate **0**. The full-snapshot title counts are coverage diagnostics, not precision estimates. No matching threshold was relaxed.

Direct SQL against the isolated persistent PostgreSQL V8 database confirmed **0 `GDELT_GAL_RSS` rows and 0 total prospective rows**. Thus no genuine observation was persisted and there are no database-generated timestamps for a real row to verify. The first opt-in live test run completed the one request and snapshot save, but then **failed with a `DataBufferLimitException`** while its local mock WebClient tried to buffer the 1.38 MiB replay using its default 256 KiB limit. The failure occurred after the one live request; it did **not** cause another request. The replay path was corrected to parse the retained bytes directly and invoke `captureRetainedFeed` after the same grant checks. A separate **offline-only** replay passed: 4,839 entries, one ambiguous rejection, zero inserts or duplicates, and PostgreSQL count **0 before and after**. Positive duplicate behavior remains verified by deterministic PostgreSQL fixtures; it cannot be demonstrated on this snapshot because no real item qualified.

The complete Docker-backed M5.9.1 Java suite passed **123 tests, zero failures/errors, three intentional opt-in skips** (DOC live, RSS live, and retained-snapshot replay). The complete Docker-backed Python suite passed **40 tests, zero failures/errors/skips**. The separate operator-authorized live test's replay-buffer error is reported above and is not counted as a passing integration result; the corrected offline replay passed when run explicitly. This snapshot is a prospective observation of a feed at its actual retrieval time, not a point-in-time eligible news-price dataset. No further live request is authorized.

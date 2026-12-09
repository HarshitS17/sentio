# M5.8 — official GDELT Article List feed pilot

## Decision — PARTIAL

The single operator-authorized live request to the official Article List RSS feed returned **HTTP 200 in 2,551 ms** on 2026-11-27 (Asia/Kolkata). It contained **5,370 RSS items**. None had a title containing `Reliance`, so the conservative issuer prefilter selected **0 candidates**; issuer-matched **0**, rejected **0**, and persisted **0**. The opt-in live test correctly failed its at-least-one-observation assertion (1 failure). No second feed request or DOC API request was made. M5.8 is **not VERIFIED** because no genuine observation was stored.

Direct PostgreSQL verification of the isolated persistent `sentio-m58-feed-pg` database showed V1–V8 migrations present, `prospective_observations` present, **0 total rows**, and **0 `GDELT_GAL_RSS` rows**. The Docker volume is `sentio-m58-feed-observations`; the container binds only `127.0.0.1:55432`. This is a local research database, not a deployed collector. The credential file is local and is not committed.

## Official source and permission evidence

The [GDELT Article List announcement](https://blog.gdeltproject.org/announcing-the-gdelt-article-list-rss-feed/) names `https://data.gdeltproject.org/gdeltv3/gal/feed.rss` as the official RSS feed. It says the feed updates every minute and contains a rolling 15-minute window of monitored article URLs and titles. The richer per-minute GAL JSONL gzip files include `date`, `url`, `domain`, `outletName`, `title`, and other fields; **this implementation requests only the RSS feed**, not GAL files or publisher pages. The announcement warns that GAL has duplicate URLs, especially in historical backfiles. Its `date` field is an exact publication timestamp for roughly 30% of articles and GDELT observation time otherwise. The RSS feed's date fields are not treated as verified original publication timestamps.

[GDELT's terms](https://gdeltproject.org/about.html) permit academic and commercial use and redistribution of released GDELT datasets, with GDELT citation and link. The official feed announcement describes the RSS feed as intended for organizations that ingest GDELT's discovered URL list; this is evidence for automated retrieval and metadata retention. These terms do **not** grant rights to linked publisher article bodies. No publisher URL was requested and no body or RSS description was stored. The reviewed metadata-only source grant exists only in the opt-in test instance; production grants remain empty. Official sources do not state a numerical request quota for this feed, so the pilot made exactly one manual request and configured no polling or retry.

## Implementation and clocks

`GdeltArticleListFeedAdapter` uses the existing disposable Reactor Netty WebClient settings and the official fixed HTTPS data host. Connection, TLS handshake, response, and overall timeouts default to 5/25/20/55 seconds. Redirects are disabled and rejected; non-HTTPS endpoint substitutions are rejected. A 4 MiB response cap and a maximum of ten issuer-prefiltered candidate entries apply per invocation. The XML parser disables DTD and external entities; malformed XML and XXE attempts fail closed. HTTP 429 is classified with `Retry-After` and is never retried. Transport failures are classified without printing feed contents or credentials.

Only `title`, `link`, and an optional RSS date are read from an item. The adapter keeps an item date, or a channel `lastBuildDate` fallback, as **ambiguous GDELT/source metadata**, normalized to UTC; it is never asserted to be publisher publication time. Missing dates remain null. PostgreSQL assigns `first_seen_at` and `ingested_at` in V8, and these are the availability clocks. The URL identity hash strips only a fragment and normalizes dot segments; query strings remain intact to avoid merging distinct stories. Repeated URLs within one feed are reported as `DUPLICATE_URL`; changed metadata across captures uses the existing append-only supersession path. No migration or research-export change was needed. A prospective feed record alone remains below the point-in-time research eligibility gate without permitted price/action data, a reviewed calendar, and sufficient joint coverage.

`GdeltProspectiveCapture.captureFeedOnce` reuses the existing source-grant check **before network access**, strong unambiguous `SecurityRelevance` mapping for `NSE_EQ|INE002A01018`, V8 store grant validation, duplicate suppression, and rejection accounting. The title prefilter only selects at most ten RSS entries that mention `Reliance`; it does not establish issuer identity. The strong resolver still decides whether each selected entry may persist. The observed feed had no such entries, so matching rules were not relaxed.

## Verification

| Check | Result |
| --- | --- |
| Full Docker-backed Java suite | **117 tests**, 0 failures, 0 errors, **2 intentional opt-in live skips** |
| Full Docker-backed Python suite | **40 tests**, 0 failures, 0 errors, 0 skips |
| Synthetic feed/V8 tests | Valid XML, missing/invalid dates, duplicate URL, malformed XML, XXE, size cap, HTTP 429, redirect, timeout classification, grant-before-network, issuer rejection, duplicate replay, database clocks, cutoff exclusion, and immutable delete verified |
| One real feed request | HTTP **200**, **2,551 ms**, **5,370** RSS entries, **0** issuer-prefiltered candidates |
| Real persistence | **0**; direct PostgreSQL query confirmed **0** total and feed rows |
| Separate opt-in live smoke | **Failed** its positive-ingestion assertion (1 test, 1 failure); this failure is not counted as a passing integration result |

The synthetic tests establish code behavior, not real-feed issuer coverage. The one successful feed fetch proves endpoint access but does not establish ongoing availability, a provider quota, or a usable joint news-price research dataset.

## Next milestone

M5.9 should obtain repeatable, permission-reviewed prospective news and price/action observations for a small issuer set, with manually scheduled bounded collection only after a new operator authorization. Freeze received timestamps, validate independent trading sessions and corporate actions, then evaluate dataset eligibility and coverage before any prediction experiment. Do not backdate this RSS snapshot or publish prediction probabilities.

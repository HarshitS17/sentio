# M5.7 — bounded GDELT metadata capture

## Decision

**PARTIAL; no qualifying real observation was persisted.** The official GDELT DOC 2.0 endpoint was reachable through a bounded curl request but returned HTTP 429 twice. Each response was 444 bytes, SHA-256 `44c03f8dd984184218c90dc7e64aed9e6e2d8b17426feb5aa7933b3c44df64c6`, and instructed clients to limit requests to one every five seconds. The second request was separated by more than five seconds. An opt-in Java smoke run into an isolated PostgreSQL container failed with a TLS handshake timeout before a provider response. The [machine-readable probe record](M5_7_GDELT_PROBE.json) preserves the exact request bounds, statuses, and counts. These are **current access failures**, not proof that GDELT will always be unavailable. No security challenge was bypassed.

The requested source is `https://api.gdeltproject.org/api/v2/doc/doc` with exact-phrase query `"Reliance Industries"`, `mode=artlist`, `format=json`, `maxrecords<=10`, and a window no longer than two days. The [official DOC API guide](https://blog.gdeltproject.org/gdelt-doc-2-0-api-debuts/) documents ArticleList and `maxrecords`. [GDELT's terms](https://gdeltproject.org/about.html) permit use and redistribution of GDELT datasets for academic and commercial purposes with GDELT citation and link. This capture uses only GDELT title, URL, domain, language and `seendate` metadata. It never fetches linked publisher bodies; GDELT's terms do not grant rights in those bodies.

## Implemented path

`GdeltProspectiveMetadataAdapter` uses the existing WebClient/Jackson stack. It caps candidate records at ten and the query span at two days. The current client applies the explicit network timeouts and 429 policy documented in M5.7.1 below. It validates response size, required metadata, URL scheme/host, and the UTC `seendate`. It computes a stable record ID from URL plus GDELT seen time, and a SHA-256 from metadata fields only. Malformed individual entries are rejected with a reason; malformed top-level responses fail the run.

`GdeltProspectiveCapture` requires an exact GDELT metadata grant **before HTTP access**, uses the existing `SecurityRelevance` resolver, and accepts only one strong canonical RELIANCE mapping. Ambiguous or other-issuer headlines, malformed metadata, future GDELT seen times, and persistence failures are counted as rejected. V8 stores GDELT seen time as a **provider observation time**, not a publisher publication time or a historical Sentio ingestion time. PostgreSQL assigns first-seen and ingestion time. Exact replay is idempotent; changed metadata uses a supersession pointer. No event or sentiment inference is backdated. No continuous job, new migration, public endpoint, model evaluation, or article-body download was added.

## Bounded operator command

After confirming access is no longer rate-limited, run once from the repository root:

```sh
SENTIO_GDELT_LIVE_SMOKE=true mvn -q -Dtest=GdeltProspectiveLiveSmokeTest test
```

This opt-in test starts an isolated PostgreSQL 16 container, applies V1–V8, installs a **metadata-only grant for the test instance**, requests at most ten candidates from the prior day, and verifies stored source ID, canonical security, database clocks, source seen time, and duplicate replay. It prints retrieved/inserted/duplicate/rejected counts without article bodies or credentials. The container is removed after the test. Unset `SENTIO_GDELT_LIVE_SMOKE` to stop; no timer exists. Production `ProspectiveSourcePermissions` remains empty. A failed command must not be counted as ingestion.

## Verification

The M5.7 deterministic Java tests covered valid metadata, invalid timestamps, malformed responses, bounded HTTP retries, wrong/multiple issuer mappings, missing permission before network, future-dated observations, duplicate replay, and absence of publisher bodies. A synthetic GDELT-shaped fixture passed through the adapter/capture/V8 store in a temporary PostgreSQL database and replayed without a second row. **Synthetic persistence is not a real observation.** At that milestone, the complete Docker-backed Java suite passed **101 tests, zero failures/errors, one intentional skip** (the opt-in live smoke), and the complete Python suite passed **40 tests, zero failures/errors/skips**. The separately triggered live smoke **failed** with a TLS handshake timeout; it is not counted as a pass or silently excluded from this report. M5.7.1 changes the 429 policy and test results as documented below.

| Live attempt | Candidates retrieved | Accepted | Rejected | Real rows persisted | Result |
| --- | ---: | ---: | ---: | ---: | --- |
| Two bounded curl DOC requests | 0 | 0 | 0 | 0 | HTTP 429 on both; no JSON article list |
| Opt-in Java PostgreSQL smoke | 0 | 0 | 0 | 0 | TLS handshake timed out before response |

## Research boundary and next action

One successfully captured metadata row would still be **below `POINT_IN_TIME_ELIGIBLE`**: there is no rights-cleared prospective price/action source, independent trading calendar validation, adequate joint coverage, or reviewed adjustment semantics. The M5.5 gate remains separate and unchanged. GDELT `seendate` cannot prove publisher publication time. Current adjusted prices cannot be inserted at an older research cutoff.

The smallest next action after M5.7.1 is described below. M5.8 should pair a successful metadata pilot with a separately permitted price/corporate-action source and independently checked session calendar.

## M5.7.1 connectivity repair — 2026-11-26

**Client-side root cause verified.** macOS curl 8.7.1 (SecureTransport) completed an IPv4 HTTPS HEAD request with DNS 0.002 s, TCP 0.282 s, TLS **10.572 s**, first byte 13.171 s, and HTTP 200. DNS returned an A record and no AAAA record. No proxy variables or macOS system proxy were configured. Reactor Netty's [documented default TLS handshake timeout is 10 s](https://projectreactor.io/docs/netty/release/reference/http-client.html); the prior Java smoke failed at that exact stage. The new Java client completed TLS and reached the provider, confirming the timeout mismatch rather than an issuer-mapping or database failure. No certificate validation was disabled, no IP was hardcoded, and no alternate identity or proxy was used.

`GdeltWebClient` now creates a disposable one-connection Reactor Netty client with bounded configurable connection (default 5 s), TLS handshake (25 s), response (20 s), and overall request (55 s) deadlines. The adapter classifies connect, TLS, response, overall deadline, HTTP, and rate-limit failures without logging article bodies or credentials. It parses numeric or HTTP-date `Retry-After` when supplied. **HTTP 429 is never automatically retried**; only 5xx responses retain bounded retry. The operator smoke closes the connection provider after completion.

The one M5.7.1 opt-in live capture request, still capped at ten candidates, completed in **11,824 ms** and received **HTTP 429**. No `Retry-After` was surfaced in that response. Candidates retrieved **0**, issuer accepted **0**, rejected **0**, and real V8 rows persisted **0**. The live smoke therefore **failed** as required by its success assertion; it is not counted as a passing integration test. The 429 does not establish permanent loss of access. Do not retry within a provider cooldown or enable continuous collection. The smallest next action is one operator-triggered run after GDELT access is available under its rate limits; the Java TLS configuration now reaches the provider. If a real article list arrives, the same command will verify issuer relevance, database timestamps, and duplicate replay before reporting success.

The complete M5.7.1 Docker-backed Maven suite passed **104 tests, zero failures/errors, one intentional skip** (the opt-in live smoke). The complete Docker-backed Python research suite passed **40 tests, zero failures/errors/skips**. A sandbox-only Python run passed its available tests but skipped two PostgreSQL test classes because Docker was unavailable there; the Docker-backed rerun exercised them. The separately triggered live smoke returned HTTP 429 and failed, as reported above. Its failure is not part of the passing default-suite total.

## Operator-authorized second DOC attempt — 2026-11-26

The operator explicitly authorized **one additional** DOC attempt despite the earlier one-capture limit. More than two hours had elapsed since the first M5.7.1 request, exceeding the five-second interval stated by the earlier 429 response. The same opt-in smoke test retained the metadata-only source grant, ten-candidate cap, one-day window, issuer matching, V8 constraints, and no automatic 429 retry. Its single HTTP request reached GDELT and returned **429** after **11,528 ms**. No `Retry-After` appeared in the sanitized result. The smoke test ended with **one error** because it correctly rejected rate limiting. It received **zero candidates** and therefore made **zero observation-store writes**; no PostgreSQL persistence success can be claimed. No further live DOC requests are authorized.

## Official bulk metadata feed assessment

This is a documentation-only assessment; no bulk data endpoint was requested, downloaded, enabled, or ingested. [GDELT's Article List (GAL) announcement](https://blog.gdeltproject.org/announcing-the-gdelt-article-list-rss-feed/) documents per-minute UTF-8 JSONL gzip files with URL, domain, outlet, title and other embedded metadata, plus an RSS feed of URLs and titles in a rolling 15-minute window. The announcement gives a file naming pattern and says roughly **30%** of articles specify an exact publication timestamp; for others, its `date` is when GDELT saw the article. It also warns of duplicate URLs, especially in the historical backfile. A prospective GAL pilot could capture only URL/title/domain/outlet metadata and use PostgreSQL receipt time as Sentio's availability clock. It must label GAL `date` conservatively because the field mixes publication and observation time. Historical GAL files cannot be backdated into a live point-in-time study.

[GDELT's raw-data page](https://gdeltproject.org/data.html) also documents 15-minute Event, Mentions, and GKG files. These are large, broader event/knowledge-graph datasets, with semantics and clocks that differ from DOC ArticleList; they are not a drop-in replacement for the current ten-candidate capture. [GDELT's terms](https://gdeltproject.org/about.html) allow academic and commercial use of its released datasets and require citation and a link when used or redistributed. Those terms do not establish rights to the linked publishers' article bodies or every embedded description/snippet. Before any feed pilot, verify bounded file accessibility and byte size, record the official file schema and publication/receipt clocks, review which fields are safe to retain, and enforce the existing issuer and source-grant checks. No feed ingestion is enabled by this assessment.

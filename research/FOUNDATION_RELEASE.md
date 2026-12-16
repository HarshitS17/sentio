# Sentio research foundation release

India remains the product and research destination. This local checkpoint consolidates the evidence and tools available to continue the work. Five NSE pilot identities have reviewed mappings. Real historical exchange data suitable for strict point-in-time model evaluation remains unavailable. The US work is a retrospective methodology fallback.

## Milestone record

| Milestone | Verified result and boundary |
| --- | --- |
| M3 through M4.3, India-first source and point-in-time foundations | Defined provider and market choices, local calendar and security keys, immutable historical revisions and common time-ordered research splits. Provider terms, history, corporate actions and receipt evidence limit real-data eligibility. [Provider decisions](../docs/M3_PROVIDER_DECISIONS.md) · [RELIANCE evidence](../docs/RELIANCE_M35_EVIDENCE.md) · [Pipeline audit](AUDIT.md) |
| M4.4 and M4.5, event and story intelligence | Added issuer association, event and story revisions, and opt-in versioned event features. The held-out **synthetic** 26-headline fixture scored 0.958 security-association F1 and 0.919 security-event F1. Story deduplication F1 was 0.667 on 12 synthetic pairs. The six-model research pathway preserves comparable holdout observations. [Event architecture](../docs/M4.4-news-intelligence.md) · [Validation](../docs/M4.5-validation.md) |
| M5 through M5.4, source access and integrity | WIKI access was blocked in the observed run. The Bokeh sample verified 6,540 AAPL/MSFT price rows and historical split arithmetic, but lacked a dated adjustment ledger, historical availability and GDELT overlap. StockNet has unresolved upstream rights and adjustment history. [Data access](M5_DATA_ACCESS.md) · [Provider recovery](M5_3_PROVIDER_RECOVERY.md) · [Price audit](M5_4_PRICE_INTEGRITY.md) |
| M5.5 and M5.6, reliability and readiness | Fixed the mixed Java/database clock race while preserving the constraint. Added the real-data eligibility gate and source registry for prospective observations. Verified storage and rejects with fixtures. [Eligibility and clock finding](M5_5_RESEARCH_READINESS.md) · [Prospective design](M5_6_PROSPECTIVE_COLLECTION.md) · [Source inventory](M5_6_SOURCE_INVENTORY.md) |
| M5.7 through M5.9.1, GDELT prospective capture | DOC HTTP 429 remained limiting. A bounded Article List RSS run retrieved 5,370 entries with zero qualifying RELIANCE candidates. The later India-first attempt retrieved 4,839 entries, with one ambiguous rejection and zero PostgreSQL inserts. Snapshot replay reproduced the latter finding. [DOC capture](M5_7_GDELT_CAPTURE.md) · [RSS pilot](M5_8_GDELT_FEED_INTEGRATION.md) · [India coverage](M5_9_INDIA_NEWS_COVERAGE.md) |
| M5.10 and M5.11, India disclosures and historical imports | Implemented reviewed issuer matching, scoped permissions, raw-price, corporate-action and disclosure intake, revisions, and read-only exports. Synthetic PostgreSQL tests verified rejects, duplicate replay and late data. A December 1, 2026 NSE reply identified resources and said adjusted prices were unavailable. It did not establish permission to archive or process files automatically. Real imports remained zero. [Disclosure scope](M5_10_INDIA_EVENT_INTELLIGENCE.md) · [NSE import and permissions](M5_11_NSE_IMPORT_READINESS.md) |
| US retrospective price and SEC fallback | Initial AAPL price-direction experiment lost to the unconditional model. AAPL filing presence also lost to the constant on 216 observations (Brier 0.247593 versus 0.247092). The three-issuer SEC semantic holdout used the same 747 issuer-date pairs for all models. Typed items Brier 0.250548 was worse than price-only 0.249726. The paired interval for the difference included zero. SEC item 9.01 did not count as an independent event. [Price pilot](us_fallback/RESULTS_2026-12-14.md) · [SEC experiment and protocol](us_fallback/SEMANTIC_RESULTS.md) |
| SEC disclosure content research | The 54-case reviewed excerpt audit emitted five correct outcomes, with 5/51 recall on declared outcomes. The declared-table set recovered seven outcomes across 13 reviewed proposals. The first full-document test recovered four outcomes from eight documents. The declared-cell revision recovered 11/14 on the first pass and 14/14 after a fix on that same panel. The frozen release candidate recovered 15/67 declared outcomes on 24 fresh filings, with 18/24 filings containing at least one content error. [Content handoff](event_content/RESEARCH_HANDOFF.md) · [Table validation](event_content/TABLE_VALIDATION.md) · [Full documents](event_content/DOCUMENT_VALIDATION.md) · [Declared cells](event_content/PROPOSAL_V2_VALIDATION.md) · [RC report](event_content/RC_REPORT.md) |
| Frozen hybrid SEC prototype | Matched 29/29 proposals versus 20/29 for the frozen structural extractor on eight fresh filings. It recovered 3/20 declared outcomes, all from one filing, and zero of nine grouped results. Evidence was supported on the three outputs and there were no fresh rejections to test. [Hybrid protocol and results](event_content/HYBRID_REPORT.md) |

## Architecture and review

- **Application.** Spring WebFlux, Kafka, PostgreSQL and Redis support source-linked news, sentiment and observation APIs. External polling is disabled by default. The workspace is an API consumer and does not run the research models. [API contracts](../API_CONTRACTS.md) · [Local stack](../sentio-ui/README.md)
- **Financial research.** V5 through V7 preserve versioned inputs used by the historical exporter. V8 through V10 extend prospective observations, disclosure metadata and the operator file-import audit. The Python exporter uses a read-only repeatable snapshot. The eligibility gate requires provenance, rights, calendar, issuer association, as-of prices and independently supported historical availability before the real six-model path. The exporter and feature builder enforce row-level cutoffs separately. [Research pipeline](README.md) · [Eligibility rules](M5_5_RESEARCH_READINESS.md)
- **Document research.** Source and clock validation precede structural parsing, semantic candidates, evidence verification and review. The release audit reproduced two synthetic scope errors in the frozen prototype. A board action could be mistaken for a vote, and a group outcome could be applied across meetings. The separate release review gate accepts an inline semantic candidate only with an explicit direct shareholder subject. It routes contextual and grouped semantic dispositions to the reviewer pending independent scope verification. Candidates keep their evidence in the queue. It leaves the historical extractor, labels, inputs and metrics byte-for-byte frozen. The review gate was tested on synthetic cases and has no fresh accuracy estimate. [Frozen architecture](event_content/HYBRID_ARCHITECTURE.md) · [Release gate](event_content/hybrid_review.py)

## Provenance, clocks and rights audit

| Input | Recorded provenance and permitted path | Boundary |
| --- | --- | --- |
| NSE/BSE and issuer disclosures | Official sources and reviewed NSE mapping evidence are linked in the India inventory. Current operator grants cover project-authored synthetic data. | Obtain explicit scope for original prices, actions and disclosures for each operator workflow. A reference link or an EPR response alone does not authorize retention, automated processing, training, or public derived display. BSE identities and terms remain to be reviewed separately. [India source inventory](M5_6_SOURCE_INVENTORY.md) · [Import decision](M5_11_NSE_IMPORT_READINESS.md) |
| GDELT DOC, Article List RSS and GKG | Provider metadata terms are recorded separately from publication links. Respect official limits, attribution and explicit live-capture authorization. | Provider observation or batch time does not establish publisher publication. GDELT's grant does not cover linked publisher bodies. [GDELT terms and usage](M5_8_GDELT_FEED_INTEGRATION.md) |
| Bokeh and US 2017 price inputs | Bokeh documented public-domain Quandl WIKI provenance. The preliminary price pilot's Kaggle mirror is byte-pinned but was not compared with the original. | Historic as-traded and later adjusted values are distinct. The audited archives do not certify when their historical adjustments were known. Keep snapshots and mirror data outside Git. [Bokeh audit and hash](M5_4_PRICE_INTEGRITY.md) · [Price mirror evidence](us_fallback/README.md) |
| SEC metadata and TeraflopAI complete filings | EDGAR metadata, the dated CC BY 4.0 Gow curation with attribution, and the Apache-2.0-labeled TeraflopAI archive support bounded offline research under the recorded reviews. Exact members, checksums and locators are pinned in the study reports. | The archive listing does not establish all upstream third-party rights. The hybrid and RC bundles preserve exact filing dates and local materialization times, with publication and acceptance unknown throughout. The separate semantic SEC study uses curated historical timestamp evidence, not historic Sentio receipts. [Semantic provenance](us_fallback/SEMANTIC_RESULTS.md) · [Hybrid source audit](event_content/HYBRID_REPORT.md) |

The Git index and release paths were reviewed for credential patterns, restricted reference files, external archives, caches and large files. The URL credential pattern flagged one deliberate synthetic negative test. The two local NSE reference CSVs, RSS snapshots, Bokeh and SEC archives, EDGAR documents and receipt manifests remain excluded. Six frozen content reports replayed byte-for-byte. There is no repository-wide license file in the reviewed tree, so this local release does not establish an open-source license or clear external redistribution. The content and script audits covered the current tracked tree and checkpoint additions. [Git exclusions](../.gitignore)

## Reproduce offline

```sh
python3 -B research/demo_foundation.py
```

The demo writes deterministic JSON to stdout and exercises a synthetic inline vote, a tally-only case, a cross-meeting review, and the real-data gate with missing evidence. It starts no service, writes no persistent state and trains no models. A clone needs only Python 3.11+ for the demo and the standard-library content tests. Benchmark scoring preserves the separate archived path and does not run the release review gate.

```sh
python3 -B -m unittest discover -s research/event_content -v
python3 -B -m unittest discover -s research/us_fallback/tests -v
MAVEN_ARGS=-o python3 -B -m unittest discover -s research -v
mvn -o test
```

The exact prior benchmark replays require the original ignored manifests and source bytes. Use the linked scripts and checksum lists in the relevant milestone. The hybrid replay, for example, verifies both pinned archive members, source documents, the original local receipt manifest and labels before comparing with the frozen result.

```sh
python3 -B research/event_content/score_hybrid_documents.py > /tmp/sentio-hybrid-replay.json
cmp research/event_content/HYBRID_RESULTS.json /tmp/sentio-hybrid-replay.json
```

### Tested environment

| Path | Versions and prerequisites |
| --- | --- |
| Host and demo | macOS 27.2.1 (26B131), arm64, Python 3.14.3. The demo uses only the standard library. |
| Python research | NumPy 2.4.2 from `research/requirements.txt` for fitting and modeled regression tests. PyArrow 26.0.1 for local archive and SEC panel readers. lxml 6.2.1 for document reselection. The frozen document scoring scripts use the standard library. The earlier excerpt benchmark also uses the Java classifier and its local Maven classpath. |
| Java and integration | Homebrew OpenJDK 25.0.2, Maven 3.9.12, Spring Boot 4.0.6, Docker client and server 29.9.3, Compose 5.7.1, and PostgreSQL client 16.13. The POM declares Java 17 as its compilation target. The Maven wrapper separately pins Maven 3.9.16. Offline tests need a populated Maven cache and local Docker images. |
| Local infrastructure | Compose declares PostgreSQL `16-alpine`, Redis `7-alpine`, and Kafka/ZooKeeper `7.5.0` from Confluent. Integration tests use disposable services or embedded Kafka. |
| Frontend | Node 25.7.0, npm 11.10.1, Next.js 16.2.12 and React 19.2.4. Lockfile dependencies and the installed Playwright 1.62.1 Chromium are required for the optional browser suite. |

The cached PostgreSQL `16-alpine` digest was `sha256:81e77a4833487b8132fe4b00bedd39dc3f74b8641e387f19312a48f7de218c2e`. The cached Redis `7-alpine` digest was `sha256:ff02b58f971e7d7d156a1267e283fcbbeee91773b6aa36c49dac28ecfe28eadf`.

### Release verification

- The demo replayed byte-for-byte from a tracked-only snapshot without provider inputs or Python site packages. In the synthetic demo two declared inline outcomes retained evidence, the three remaining proposals abstained, and real-data eligibility returned `BLOCKED`.
- Python passed 100 tests across event content (40), US research (14) and the core suite (46, including PostgreSQL). All 12 frozen content checksum lists passed and six benchmark reports replayed byte-for-byte.
- Maven reported 158 tests, with 155 passed, no failures or errors, and three skips. The disabled opt-in checks cover GDELT DOC live capture, RSS live capture, and retained RSS replay.
- Frontend lint and TypeScript checks passed. The default production build was blocked by missing native Turbopack bindings in the local dependency cache. The supported Webpack fallback built successfully, and all 35 fixture browser tests passed against it.
- Git integrity checks passed. The application, dependency manifests and production configuration remained unchanged.

## Checkpoint history

| Scope | Local commit SHA |
| --- | --- |
| M3–M5.11 India-first checkpoint | `096cbe5ae05b86f0c5531e5fb9c0178f49ec4c2b` |
| Research branch merge base including that checkpoint | `3fa59bf204fb2391b3439b03c9a637194f7b9cfb` |
| US data pilot | `4aa82d2085e24f4368d6996b5b7af2056430a526` |
| US filing presence | `f6741527bc16584eb53638e52aac7552d140c8bf` |
| Structured SEC events | `c68cc2aa14fae5ba3f09c72ffbce6feff46e7271` |
| 54-case shareholder vote audit | `2e043de50edddbf0606b3fb60745ace45acc7c7c` |
| Declared vote tables | `fa9704be83a1c3612243f20d0ded3f928a26b020` |
| Full-document extraction | `1a2b71181c0306b9232e05316ba2a29c0aea59a8` |
| Proposal matching revision | `145b3f5f86e4e5ec8cbad5be0a3d8157d3d26c13` |
| Frozen release candidate | `afebee3450f6aa9f40425f60c5c0ebe590951bf3` |
| Frozen hybrid and release review checks | `4ddf2503b3ec3d4e83fbc6891713ee4f2ab682ae` |

For the foundation documentation and demo commit itself, run `git log -1 --format=%H -- research/FOUNDATION_RELEASE.md` on `codex/semantic-event-intelligence`. This resolves the exact checkpoint without requiring it to embed its own hash.

## India continuation roadmap

1. **Resolve scope with each source.** Ask NSE for written authorization covering a small pilot of as-traded EQ bars, corporate actions and original financial disclosures. Record operator eligibility, retention duration, automated processing, research use, attribution and publication constraints. Obtain and record BSE permission independently. Evaluate issuer-investor-relations disclosures under their own grants. Keep the real source policies closed until the evidence supports the scope.
2. **Verify reference inputs.** Freeze the reviewed NSE session calendar and the five existing NSE EQ mappings for RELIANCE, TCS, INFY, HDFCBANK and ICICIBANK. Before enabling BSE, record exchange-specific identifiers, series and ISIN crosswalks. Keep these provider files outside Git pending redistribution review.
3. **Verify one permitted source file in an isolated database.** Record origin, bytes, checksum, date, security, fields, units and revision. Start with validation and preview. After approval, verify the original document link, observed database receipt, unchanged duplicate replay, immutable revisions, and amended-source ordering. Collect prospective first-seen timestamps as records arrive.
4. **Build independent India evidence.** Assemble a rights-cleared benchmark of actual earnings, corporate actions and material disclosures with issuer, as-of availability and amendment evidence. Keep reviewer decisions separate from extracted facts. Use contemporary action terms to reconstruct prices only where the applicable adjustment can be documented at each cutoff. Keep approvals and general event semantics separate from financial polarity.
5. **Open a fresh quantitative study only after eligibility.** Require sufficient issuer/session overlap, class counts, calendar and price adjustment checks, and independent evidence for source and revision clocks. Preregister a common chronological holdout and paired baseline comparisons. Keep the US holdouts closed. Report null or negative findings and sample uncertainty.

The first actionable milestone is one permitted file with a reviewed scope and reproducible ingestion receipt. A real joint dataset, dependable contemporaneous adjustments and sufficient sample size remain blockers for a strict India prediction experiment.

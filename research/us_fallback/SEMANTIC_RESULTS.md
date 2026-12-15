# Semantic SEC disclosures in Sentio

## Scope and engine audit

This research-only extension starts at `f6741527bc16584eb53638e52aac7552d140c8bf`. That commit tested filing **presence**. Its 216 AAPL holdout observations produced Brier losses of 0.247092 for the constant and 0.247593 for filings alone. We did not refit that experiment or use its returns here.

The Spring `FinancialEventClassifier` resolves headline topics and carries separate evidence, issuer associations, phase and status. Its `disclosureTopic` method expects a descriptive title. The Java comparison helper called that exact method on the 31 actual SEC primary-document descriptions in the pinned AAPL sample. All contained only a form designation. All 31 returned OTHER. Running headline rules over invented summaries would introduce unsupported evidence. The structured path uses the existing earnings category for item 2.02 and retains finer SEC categories alongside OTHER when the headline taxonomy cannot represent the code faithfully.

These metadata concern the named registrant via CIK. They do not establish the direction or importance of the underlying event. For example, item 5.02 covers pay arrangements as well as officer and director changes. Item 5.07 identifies a shareholder vote without giving its outcome. Item 8.01 is unspecified. Item 9.01 is supporting financial-statement or exhibit metadata. A bare 9.01 or a periodic report can set filing presence, but adds zero typed-event counts. Unknown well-formed codes and missing item lists remain visible in the audit. There is no polarity model, materiality score or filing-body retrieval. Item meanings follow the [SEC Form 8-K](https://www.sec.gov/files/form8-k.pdf).

## Reproduced classification finding

Between January 1, 2016 and November 9, 2017 inclusive, 23 original AAPL 8-Ks, six 10-Qs and two 10-Ks passed the CIK and accession checks. The 8-Ks contained 24 recognized non-exhibit item labels across 23 distinct filings. One filing had both 5.02 and 5.07. The 21 exhibit items all co-occurred with a non-exhibit item. None contributed a separate economic event. All 31 filings had unassessed materiality and unknown polarity. See [the aggregate audit](SEC_ITEM_AUDIT.json) for counts, combinations, version and checksum. These are coverage counts. Without independent outcome or expert annotations they do not measure precision, materiality or market impact. The old pilot's December 2015 buffer is outside this count.

## Free input sources

- [Bokeh's data inventory](https://github.com/bokeh/bokeh_sampledata/blob/main/licenses/README.md) attributes the public-domain stock sample to Quandl WIKI. We reuse the checksum from Sentio's existing integrity audit. This retrospective comparison uses its adjusted series, not the earlier unverified Kaggle mirror. Later adjustments can be embedded in earlier prices.
- [SEC submissions](https://www.sec.gov/search-filings/edgar-application-programming-interfaces) include history partitions as well as recent records. This run received HTTP 403 on one MSFT submissions request and a headers-only check of the official nightly archive. The local AAPL recent file begins in 2015. Neither an inaccessible archive nor a truncated recent file establishes that a historical day had no filings.
- [Ian D. Gow, SEC submissions reference data, September 30, 2026](https://github.com/iangow/sec_submissions_data/releases/tag/2026-09-30) is a free, dated, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) curation of the SEC nightly archive. Our transformation selects factual metadata, filters issuer/date/form, classifies items and aggregates them. The license concerns the curated metadata. No source documents or raw datasets accompany this work. The [timestamp notes](https://iangow.github.io/sec_submissions/timestamps/) explain why even a trailing Z in original EDGAR history need not establish the intended time zone.
- An independent [Parquet conversion](https://huggingface.co/datasets/syncster-data/economic-data/blob/main/sec/README.md) also returned a readable sample with accession, item and acceptance fields. We did not use this uncorrected sample to fill gaps or mix snapshots.

## Reproduction

Run from the project root with a JDK, Maven, NumPy (research requirements) and, for the panel only, PyArrow. The tested versions were NumPy 2.4.2 and PyArrow 26.0.1. Install research dependencies in an isolated environment. Keep source data in the ignored research data directory. The panel loader verifies the full academic release and Bokeh checksums before scoring. Run the following with the dated release's `filings.parquet` available locally.

```sh
mvn -q compile dependency:build-classpath -Dmdep.outputFile=target/operator.classpath
python3 research/us_fallback/sec_items.py research/data/us_fallback/aapl_sec_submissions.json \
  --java-classpath "target/classes:$(cat target/operator.classpath)"
python3 research/us_fallback/sec_panel.py research/data/us_fallback/gow-2026-09-30/filings.parquet
python3 -B -m unittest discover -s research/us_fallback/tests -v
python3 -B -m unittest discover -s research -v
mvn -o -q -Dtest=DisclosureTopicTest,NewsIntelligenceEvaluationTest test
```

The exact academic asset is [filings.parquet, September 2026](https://github.com/iangow/sec_submissions_data/releases/download/2026-09-30/filings.parquet). Its published size is 1,235,685,023 bytes and its SHA-256 is `f2e3c041cb8eb2cb4b251e11eae25f61b5e18fab0bef34544b912611c0fd219e`. The [release manifest](https://github.com/iangow/sec_submissions_data/releases/download/2026-09-30/manifest.json) identifies the upstream SEC archive. We accept only the curator's seven [supported provenance classes](https://github.com/iangow/sec_submissions/blob/main/src/sec_submissions/_bootstrap.py). Provisional, unresolved or new classes stop the run. The historical filing time and the time this modern archive was obtained are distinct.

The [local preregistration](SEMANTIC_PROTOCOL.md) predates evaluation and has SHA-256 `017702f7db37ba913cd86e45600f07b16f3aabbba26f367ed209222f2b7bb057`. It has no third-party timestamp. The US harness calls the existing research logistic estimator, calibration, prior-direction baseline and metric functions. It does not call the strict NSE exporter or change the eligibility of any source. Collection delays, historical as-of classifier outputs, membership of a broad historical universe and exchange-calendar completeness remain unverified. There is no basis for India-specific inference.

## Preregistered retrospective result

The academic release returned HTTP 200 and its full 1,235,685,023 bytes matched the published checksum. All 271 eligible original filings had the curator’s supported trusted-snapshot Eastern timestamp basis. That basis is historical reference evidence rather than direct observation of first dissemination. The [aggregate result](SEC_PANEL_RESULTS.json) includes per-issuer metrics, calibration bins, counts, hashes, sources and software versions.

| Split | Issuer-date rows | Common dates | Filing-positive rows | Typed-event rows |
|---|---:|---:|---:|---:|
| Train 2008–2010 | 2,268 | 756 | 142 | 101 |
| Calibration 2011 | 753 | 251 | 42 | 30 |
| Holdout 2012 | 747 | 249 | 49 | 34 |

Every model covered the same 747 eligible issuer-date pairs on 249 observed holdout dates. Thirty-four pairs (4.55%) had a recognized non-exhibit topic. Coverage uses the three-way observed price calendar. Missing market-wide sessions would be invisible.

| Model | Brier | Log loss | Accuracy |
|---|---:|---:|---:|
| Constant | 0.25068026 | 0.69450827 | 48.73% |
| Prior direction | 0.25132640 | 0.69580385 | 48.73% |
| Price only | 0.24972557 | 0.69259550 | 50.87% |
| Price and filing presence | 0.24972565 | 0.69259465 | 50.33% |
| Price, presence and typed items | 0.25054805 | 0.69427131 | 49.93% |

The semantic-minus-price Brier difference was +0.00082247 (95% paired date-block interval −0.00020582 to +0.00197194). Against price plus filing presence it was +0.00082239 (−0.00019355 to +0.00197384). Lower is better. Both point estimates favor the comparator and both intervals include zero. The prespecified evidence rule failed. A small gain against the constant alone does not establish incremental event information. These intervals condition on this fitted model and these surviving issuers. They do not quantify training-set or universe-selection uncertainty.

**Next step.** Leave the 2012 and AAPL 2017 holdouts closed. Expand issuer coverage and collect independently evidenced disclosure content under reviewed rights. Register a fresh period and baseline comparison before examining outcomes. For India, use NSE/BSE issuer mappings, local disclosure forms and actual ledger receipt times. No transfer of US item semantics or measured US performance is implied.

**Verification.** 14 US research tests, 46 core research tests and 155 Java tests passed. Three opt-in Java GDELT tests were skipped (DOC live, RSS live and retained RSS replay). Frontend unchanged. Raw downloads stay local and ignored.

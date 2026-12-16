# Sentio hybrid vote extraction research release

The local release-candidate checkpoint is `afebee3450f6aa9f40425f60c5c0ebe590951bf3` on `codex/semantic-event-intelligence`. The checkpoint preserves the benchmark, architecture and consolidated report. That benchmark recovered 15 of 67 declared outcomes. The earlier SEC semantic pilot's negative prediction result and the frozen content evaluation sets remain in the research record. [Release candidate report](RC_REPORT.md) · [SEC semantic findings](../us_fallback/SEMANTIC_RESULTS.md)

The hybrid prototype runs offline. It uses the prior structural parser, proposes additional outcomes from prose, requires source evidence and routes unresolved cases to a review queue. Prototype files follow the release candidate checkpoint and are available in the working tree. [Architecture and local demo](HYBRID_ARCHITECTURE.md)

## Fresh challenge panel

The frozen selection yielded eight complete primary 8-Ks from eight issuers dated July 2020 through June 2025. The screening strata were three inline, three grouped, one tally-only and one non-voting control. The 29 reviewed proposals comprised 20 declared approvals or elections, eight tally-only cases and one non-binary frequency choice. A single reviewer assigned title and outcome labels from complete filings before either extractor ran. The sample had zero declared rejections. It tests selected layouts and cannot estimate population accuracy or rejection performance. [Frozen protocol](HYBRID_PROTOCOL.md) · [Reviewed labels](HYBRID_LABELS.json)

| Measure | Frozen structural extractor | Hybrid |
|---|---:|---:|
| Proposal matches / detections | 20 / 20 | 29 / 29 |
| Proposal matches / reviewed proposals | 20 / 29 | 29 / 29 |
| Correct outcomes / declared outcomes | 0 / 20 | 3 / 20 |
| Correct outcomes / emitted outcomes | Undefined | 3 / 3 |
| Supported evidence / emitted outcomes | Undefined | 3 / 3 |
| Outcome emission coverage | 0 / 29 | 3 / 29 |
| Explicit correct abstentions / expected | 8 / 9 | 9 / 9 |
| Unsafe emissions on an expected abstention | 0 / 9 | 0 / 9 |
| Non-voting controls with zero proposals | 1 / 1 | 1 / 1 |
| Documents with any content error | 6 / 8 | 5 / 8 |
| Parser exceptions | 0 / 8 | 0 / 8 |

The hybrid recovered three of 11 declared inline outcomes and zero of nine grouped binary outcomes. All three emissions cite a shared inline block from the Rexnord filing, so the precision and evidence figures represent one document. Evidence scoring checks correct outcomes, proposal cues and the supporting source span. It does not measure exact clause boundaries. The other two inline filings repeated their agenda in different wording. The extractor abstained when it could not reconcile the duplicate title forms.

The explicit-count gate did not verify any grouped declaration in the fresh panel. Blackboxstocks used an exhaustive agenda without a separately declared count, Paragon mixed binary results and a frequency choice, and Roper approved a numbered subset in prose. The synthetic tests show the supported count-and-ordinal case and verify that contrary individual evidence prevents group inheritance. Future work should represent exhaustive lists and explicit subsets and reconcile agenda paraphrases. Development examples for those changes should come from a separate corpus. [Per-filing results](HYBRID_RESULTS.json)

## Provenance and reproducibility

The two pinned TeraflopAI SEC-EDGAR archive shards and all eight selected documents passed SHA-256 verification. The archive is listed under Apache-2.0 and SEC reuse guidance supports reuse of public EDGAR filings. This study uses the previously reviewed local archive for offline analysis. The archive license does not independently establish rights for every third-party component or Indian source. The eight primary HTML documents matched their archived SGML byte lengths. The source manifest preserves issuer identity, official filing URL, vintage filing date and actual local receipt separately. Exact publication and acceptance clocks remain unknown for all eight documents. The local receipt represents the local materialization of the archive document. It cannot establish historical availability. [Dataset card](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR) · [SEC reuse guidance](https://www.sec.gov/about/webmaster-frequently-asked-questions)

A second selection reproduced the accessions and all eight document hashes. The scorer reproduced aggregate results byte-for-byte with the original receipt manifest. The five prior content reports also replayed byte-for-byte and passed their existing freeze checks. The raw HTML, Parquet shards and local receipt manifests are Git-ignored. The checkpoint contains no raw datasets or credentials. [Extractor freeze](HYBRID_FREEZE.sha256) · [Input freeze](HYBRID_INPUTS.sha256)

## Regression tests

- **Python** — 97 passed across the event-content (37), US research (14) and core research (46) suites. The core run included local PostgreSQL.
- **Maven** — 158 tests reported, with 155 passed, three skipped and zero failures or errors. The opt-in retained GDELT replay, live RSS and live DOC cases were skipped because their environment switches were unset.

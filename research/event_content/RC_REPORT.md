# Sentio document intelligence release candidate

The frozen extractor matched **64 of 85 reviewed proposals** and emitted **15 of 67 declared binary outcomes**. All 15 outputs had the correct outcome and supported source evidence. The challenge panel exposed a broad recall gap, with at least one error on **18 of 24 documents** and zero detected proposals on five voting filings.

## Consolidated research record

| Milestone | Recorded result |
|---|---|
| [SEC semantic experiment](../us_fallback/SEMANTIC_RESULTS.md) | Typed SEC metadata failed to improve on the price or filing-presence baselines. |
| [Frozen 54-case content audit](RESEARCH_HANDOFF.md) | Five correct outputs, 9.80% recall, and three correctly abstained controls. |
| [Declared table prototype](TABLE_VALIDATION.md) | Seven correct explicit-cell outputs over 13 reviewed proposals with manually prepared inputs. |
| [Full-document baseline](DOCUMENT_VALIDATION.md) | Four correct outcomes from eight complete archive documents. |
| [Proposal-matching revision](PROPOSAL_V2_VALIDATION.md) | Eleven of 14 declared cells on the first pass, then 14 of 14 on the same panel after the tally-header fix. Baseline commit `145b3f5f86e4e5ec8cbad5be0a3d8157d3d26c13`. |
| Release candidate | Frozen evaluation on 24 complete, fresh 8-Ks with no post-score changes to the extractor. |

The first four evaluation paths above and the proposal-revision report retain the prior results. The four previous content evaluation reports reproduced byte-for-byte through their existing scorers. [Freeze hashes](RC_FREEZE.sha256) · [Protocol](RC_PROTOCOL.md)

## Challenge panel

The panel contains 24 distinct issuers and accessions, with 20 voting documents and four non-voting controls. A fixed hash rank chose cases from two archive shards after excluding prior smoke, development and evaluation accessions. Each shard contributed three rejection candidates, three other declared-result candidates, three tally-screen candidates, one uncertainty or frequency candidate and two controls. The final labels came from reading the complete primary HTML with a separate renderer before executing the frozen parser. The screening labels are intentionally broad. Several documents selected by tally vocabulary included a declaration elsewhere, and no fresh eligible binary result-column layout appeared in the selected panel.

The 85 reviewed proposals include 56 approvals or elections, 11 rejections, and 18 cases requiring abstention. Of those 18, 15 have tally-only evidence, two are frequency choices, and one both reports approval and says no action was taken on the proposal. Individually reported directors were grouped at the agenda-proposal level. The panel spans 2023–2025 with most voting filings from 2024. It is a single-reviewer, stratified US challenge sample from two archive partitions. It measures these formats and issuers, with no estimate of how often the formats occur across EDGAR. The earlier declared-cell panel covers that format separately. [Reviewed labels](RC_LABELS.json)

## Measurements

| Measure | Count | Result |
|---|---:|---:|
| Proposal matching precision | 64 / 67 detections | 95.52% |
| Proposal matching recall | 64 / 85 reviewed | 75.29% |
| Outcome precision | 15 / 15 emitted | 100% |
| Outcome recall | 15 / 67 declared | 22.39% |
| Outcome emission coverage | 15 / 85 reviewed | 17.65% |
| Evidence accuracy | 15 / 15 emitted | 100% |
| Explicit correct abstention | 16 / 18 reviewed abstention cases | 88.89% |
| Non-voting controls with zero proposals | 4 / 4 | 100% |
| Documents with at least one content error | 18 / 24 | 75.00% |
| Voting documents with zero detected proposals | 5 / 20 | 25.00% |
| Parser exceptions | 0 / 24 | 0% |

A proposal match requires a unique reviewed title cue with compatible explicit numbers when both exist. Duplicate matches receive no credit. The evidence score checks the reviewed proposal cue and the reported outcome in the source spans. All 15 emitted spans were also manually checked in their proposal context. Two expected abstentions were silent because the corresponding proposals were missed. There were no emissions on the 18 reviewed abstention cases. Document errors include missed or extra proposals, missed or wrong outcomes, and incorrect evidence. They are distinct from parser exceptions. The observed 100% precision is based on 10 approvals and five rejections across four voting filings. [Per-filing results](RC_RESULTS.json)

| Reviewed document layout | Documents | Proposal matches | Correct outcomes / declared | Emission coverage |
|---|---:|---:|---:|---:|
| Proposal headings with nearby prose | 12 | 44/48 | 15/45 | 15/48 |
| Inline narrative | 2 | 0/7 | 0/5 | 0/7 |
| Summary declaration plus tables | 4 | 7/17 | 0/17 | 0/17 |
| Tally-only tables | 2 | 13/13 | 0/0 | 0/13 |
| Non-voting controls | 4 | 0/0 | 0/0 | Undefined |

### Failures for future work

- **Separate declaration paragraphs.** Streamline and Boyd Gaming matched all eight proposals but emitted none. Outcome sentences using contextual subjects such as “as a result” and “the stockholder proposal” fell outside the frozen declaration rule.
- **Inline and grouped agenda structure.** Timber and Friedman yielded no proposals. Numbered references in free text and unnumbered narrative sections need document-aware segmentation. Generac and Zurn also exposed the gap between a meeting-level summary and proposal-level evidence.
- **Compound identifiers and table captions.** PSEG’s grouped proposal identifiers and adjacent proposal labels yielded one of six proposal matches. Preserve multipart identifiers and layout-table captions together when later extending the matching rules.
- **Evidence completeness.** Every correct emission came from adjacent or same-block prose. The panel gives no fresh result-cell estimate and does not measure exact title boundary agreement or candidate-level elections.

## Source and integrity review

The two pinned TeraflopAI SEC-EDGAR archive shards match their published SHA-256 hashes. The archive is listed as Apache-2.0, and the SEC describes public EDGAR filings as available for reuse. Each selected primary 8-K had opening and closing HTML and matched its archived SGML byte count. Accession, origin URL, issuer CIK and document hash were checked. Raw archives, full filings and receipts stay under the Git-ignored research data directory. [Archive and license](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR) · [SEC reuse guidance](https://www.sec.gov/about/webmaster-frequently-asked-questions)

All 24 receipts record the current local write time in UTC. They matched the local document file times to within one millisecond. The manifest preserves the historical filing date separately. Exact acceptance and publication times remain null instead of being reconstructed from dates. An archive receipt does not establish historical point-in-time availability.

The selector reselected all 24 accessions with identical document bytes. The original receipt manifest, label file and extractor passed hash verification. The aggregate replay matched byte-for-byte. **102 tests passed without skips**, including 30 event-content, 14 US research, 46 core Python with local PostgreSQL, and 12 targeted Java tests. The production app remains outside this research path. [Architecture and demo](RC_ARCHITECTURE.md)

# Declared vote-result tables

## Input and matching

The table extractor accepts a local JSON manifest containing an issuer, filing URL, reviewed proposal roster, and one or more bounded UTF-8 table excerpts per filing. The roster assigns a stable proposal ID and provides its exact title and, where available, number. Each table uses the source, permission, checksum, and clock fields from the existing excerpt reader. Table metadata also records the operator’s finality review. A table excerpt has a tab-separated header and rows, with an optional source heading on the preceding line. This format preserves the reviewed cells and their order from a filing rendered for reading.

For multi-row tables, a proposal or resolution column supplies the row identity. A single-row table can instead inherit its identity from the heading. Where both number and title are supplied, both must match the roster. Matching uses case and punctuation normalization with exact identifiers. The parser never assigns proposals by row order. Missing, ambiguous or conflicting identities abstain. The same proposal appearing in multiple matched rows also abstains.

Only explicit declarations in a recognized result column produce outcomes. Counts and percentages stay neutral even when they suggest a large majority. Preliminary or qualified tables, unsupported result wording, and malformed row widths abstain. The extracted result includes separate spans for the source proposal identity, result header and declared outcome. The evidence also includes the source URL, locator, excerpt hash and the supplied clocks. Offsets are half-open Unicode code-point offsets into the normalized excerpt. They can be checked against the hashed local bytes.

For example, this synthetic excerpt illustrates the input shape. Each space between the cells below represents one tab.

```text
Proposal   Vote Result   For
Proposal 2   Not approved   1234
```

The implementation expects an operator-reviewed table excerpt and roster. Document-wide HTML segmentation, merged-cell interpretation, consolidated amendment histories and vote-threshold calculations are outside the measured prototype. A supplied finality label must come from review of the document context.

## Fresh validation

The table parser was hashed before selecting fresh examples. The manifest and reviewed labels were hashed before scoring. No filing in this validation panel occurs in the frozen 54-case set or six-case smoke set. One reviewer read the official SEC renderings and captured short headings and factual table cells for bounded private review. This produces source-backed inputs without automated filing downloads. The source manifest and excerpt bytes remain in ignored local storage. A frozen proposal label may rely on text surrounding the supplied table, as in the tally-only cases.

| Source document | Proposals reviewed | Correctly extracted | Coverage note |
|---|---:|---:|---|
| [Microsoft 2026 voting results](https://www.sec.gov/Archives/edgar/data/789019/000119312526492053/d189247d8k.htm) | 2 | 2 | Declared result cells |
| [Microsoft 2022 voting results](https://www.sec.gov/Archives/edgar/data/789019/000119312522306591/d434535d8k.htm) | 2 | 2 | Declared result cells |
| [Ameren 2025 voting results](https://www.sec.gov/Archives/edgar/data/1002910/000110465925046956/tm2514719d1_8k.htm) | 3 | 3 | Numbered headings within the Ameren Corp. subsection |
| [Avista 2026 voting results](https://www.sec.gov/Archives/edgar/data/104918/000119312526231187/ava-20260514.htm) | 2 | 0 | Numeric cells, with outcomes stated outside the table |
| [Equity Residential 2026 voting results](https://www.sec.gov/Archives/edgar/data/906107/000114036126032504/ef20080049_8k.htm) | 3 | 0 | Numeric cells, with outcomes stated outside the table |
| [BlackRock 2024 proxy](https://www.sec.gov/Archives/edgar/data/1364742/000119312524087282/d577664ddef14a.htm) | 1 | 0 | Agenda-only control, correctly abstained |

Coverage was **7/13 (53.85%)** across all reviewed proposals and **7/7 (100%)** for proposals supplied with an explicit result cell. Precision was **7/7 (100%)** and recall was **7/12 (58.33%)** across proposals with a documented outcome. Evidence accuracy was **7/7 (100%)** using exact agreement with the proposal, result and header spans marked before scoring, along with the reviewed locator and hash. The five tally-only cases and one agenda control abstained. One Avista measure with far more votes for than against still failed its outstanding-share threshold, illustrating why a tally cannot be used as the outcome.

The extraction counts measure a small, selected format-and-source sample. All seven fresh emissions used single-row tables with headings. Multi-row proposal association was exercised on deterministic synthetic data, so its accuracy on real filings remains unmeasured. The complete filing-to-excerpt step is manual. The local timestamp records when each excerpt entered the evaluation bundle. Ameren’s acceptance time was checked separately and stored as acceptance. Exact first-publication times remain unknown. [Ameren filing index](https://www.sec.gov/Archives/edgar/data/1002910/000110465925046956/0001104659-25-046956-index.htm)

## Reproduction

The fresh aggregate and frozen 54-case report both replayed byte-for-byte. All 13 event-content tests, 14 US research tests and 46 core research tests passed, including the local PostgreSQL regression checks.

From the repository root, with the original local bundle available:

```sh
shasum -a 256 -c research/event_content/EXTRACTOR.sha256
shasum -a 256 -c research/event_content/UNSEEN_INPUTS.sha256
shasum -a 256 -c research/event_content/TABLE_EXTRACTOR.sha256
shasum -a 256 -c research/event_content/TABLE_REVIEW_INPUTS.sha256
python3 -B research/event_content/score_vote_tables.py
python3 -B -m unittest discover -s research/event_content -v
```

[Reviewed proposal metadata](TABLE_REVIEW_LABELS.json) · [Aggregate scores](TABLE_REVIEW_RESULTS.json)

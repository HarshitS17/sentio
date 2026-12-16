# Proposal identifiers and agenda titles

The reviewed full-document baseline is local commit `1a2b71181c0306b9232e05316ba2a29c0aea59a8`. The 54-case excerpt, 13-proposal table, and eight-document reports replayed byte-for-byte. Their extractor and review files retain their original hashes.

The revised entry point is `vote_documents_v2.py`. It reconciles Arabic and canonical Roman identifiers, including parenthesized forms, inside a single filing’s voting section. It preserves letter suffixes. For table rows it joins by the proposal number or title in the source cells. A result such as “this proposal was approved” can attach to an earlier agenda heading with the same number while retaining independent title and outcome spans. An unresolved title, invalid numeral or conflicting proposal identification leads to abstention. The parser recognizes explicit declarations and leaves derived outcomes empty.

## Reproduction

Run from the repository root. Full filing bytes, receipt times, and the archive files are in ignored local storage.

```sh
shasum -a 256 -c research/event_content/PROPOSAL_V2.sha256
python3 -B -m unittest discover -s research/event_content -v
python3 -B -m unittest discover -s research/us_fallback/tests -v
MAVEN_ARGS=-o python3 -B -m unittest discover -s research -v
mvn -o -q -Dtest=DisclosureTopicTest,NewsIntelligenceEvaluationTest test
```

Tests passed for reversed table rows, Roman and parenthesized joins, title and outcome provenance, unresolved and conflicting titles, and invalid numerals. The local regression run passed 27 event-content tests, 14 US research tests, 46 core Python tests including PostgreSQL, and 12 targeted Java tests.

## Fresh complete 8-K review

The two eligible filings with declared binary result cells in the selected archive shard were Microsoft’s 2023 meeting filing and Hawaiian Holdings’ 2024 annual meeting filing. Neither accession appears in the prior evaluation sets or the six-example smoke set. The filings were read as complete HTML files. Each archived primary document matched its recorded SGML byte count. The labels were recorded from the original proposals and tables before the parser scored the panel. The evaluation covers explicit binary result cells. Director-by-director election labels and the nonbinary advisory frequency choice stay outside the denominator.

- [Microsoft filing](https://www.sec.gov/Archives/edgar/data/789019/000119312523291720/d636199d8k.htm) contributed 11 cells, including two approvals and nine rejections.
- [Hawaiian Holdings filing](https://www.sec.gov/Archives/edgar/data/1172222/000119312524142888/d839856d8k.htm) contributed three approvals with numbered proposal headings.
- [Apache-licensed archive shard](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR/blob/43de32c4c3cd4a56c26757345a4ec6db04fccda0/8-K/5e1921b3-b856-404b-91b6-daa07f692021-23.parquet) was 90,329,395 bytes and had SHA-256 `423035bd74c590d0b3213bc5323366747227f008c94d0821f5214de13e9c0835`. The official origin, document hash and actual local receipt time accompany each complete document. The Microsoft EDGAR index supplied its recorded acceptance time. First-publication times remain unverified. [Microsoft filing index](https://www.sec.gov/Archives/edgar/data/789019/000119312523291720/0001193125-23-291720-index.html)

| Metric | First pass | Same-panel replay after tally-header fix |
|---|---:|---:|
| Coverage | 11/14 (78.57%) | 14/14 (100%) |
| Outcome precision | 11/11 | 14/14 |
| Outcome recall | 11/14 | 14/14 |
| Correct proposal match | 11/14 | 14/14 |
| Correct evidence | 11/11 | 14/14 |

The first pass abstained on all three Hawaiian Holdings cells because the parser treated “Votes Abstaining” as a potential proposal label. The fix recognizes the abstention header as a tally column and retains the original source cells as evidence. A separate synthetic regression covers this case. The second column is a replay after observing the format gap. It estimates performance on these exact examples. The first-pass extractor SHA-256 was `3ac4929ba59cd5159583c3f6d8b6d483c8240c4022d737a89ef4412bc23fb4fb`.

The two real filings exercise declared cells under proposal headings. Reordered multi-row proposal joins and Roman-numeral aliases are covered by deterministic fixtures. This declared-cell benchmark measures title association and, where a result heading has an explicit identifier, proposal number. It does not measure the complete agenda inventory. A filing with a numbered summary followed by a differently worded unnumbered table heading can still yield separate proposal entries. The parser avoids pairing these by row order. No derived outcomes enter this score.

With the original reviewed local bundle available, replay the final score as follows.

```sh
shasum -a 256 -c research/event_content/DECLARED_CELL_INPUTS.sha256
python3 -B research/event_content/score_declared_cells.py > research/data/event_content/declared_cells_holdout/replay.json
cmp research/event_content/DECLARED_CELL_RESULTS.json research/data/event_content/declared_cells_holdout/replay.json
```

The exact input rows can be reconstructed from the accessions listed in the reviewed labels and the pinned shard. A new acquisition has its own receipt clock. [Reviewed labels](DECLARED_CELL_LABELS.json) · [First-pass score](DECLARED_CELL_FIRST_RESULTS.json) · [Final replay score](DECLARED_CELL_RESULTS.json)

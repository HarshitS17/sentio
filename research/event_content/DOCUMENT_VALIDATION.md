# Full-document shareholder voting extraction

The table parser checkpoint is `fa9704be83a1c3612243f20d0ded3f928a26b020`. The original 54-case review and subsequent 13-proposal table review retained their inputs and checksums. Both aggregate reports reproduced byte-for-byte.

## Offline extraction

The input is a complete UTF-8 Form 8-K HTML file and a manifest with the source URL, issuer CIK, document SHA-256, acquisition URL, permission reference and clocks. The manifest has no proposal list. The extractor finds Item 5.07 and stops at the next filing item or signature. It recognizes proposal titles in prose, simple layout tables and labeled data rows. For data tables it expands row and column spans, resets its column map at repeated headers and associates results using explicit row identity or a single result below a proposal heading. A shared result cell or multiple unattributed results beneath one heading are insufficient evidence. The document reader handles HTML locally without loading external assets.

Outputs preserve the source URL, document hash and half-open Unicode source offsets. Declared table outcomes cite the original proposal, header and result cells, plus the table span and grid position. Reported outcomes in prose cite the proposal and declaration blocks. The output separates the declared outcome from the derived outcome field. The derived field remains empty because this version has no rules or threshold interpreter. Tallies can identify a voting table but contribute zero approval or rejection decisions. Preliminary sections, combined filings with multiple registrants, conflicting declarations and missing outcome evidence trigger abstention. The archive manifest preserves when the bytes were received locally. First publication and SEC acceptance were unverified for this panel and are null.

## Source and evaluation design

One identified, bounded request for a different official EDGAR filing returned HTTP 403. The run stopped direct downloads from that route. A filter against the separately hosted licensed dataset returned an empty partial result. A single pinned Apache-2.0 8-K partition from that dataset then returned HTTP 200. The 56,322,327-byte Parquet shard matched its published SHA-256. The archive is an independent research distribution of public SEC filings. The downloaded bytes and full documents are held in ignored local storage. [Dataset and license](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR) · [SEC reuse policy](https://www.sec.gov/about/webmaster-frequently-asked-questions)

Archive revision `43de32c4c3cd4a56c26757345a4ec6db04fccda0` and shard `8-K/067d1872-27a9-4fc4-b39d-121486ff1be0-102.parquet` pin the contents. The expected SHA-256 is `ff0f407414226fbf42951c20a30963c9755b475659e557443308ee3ad8717569`. For each selected filing, the archive’s first document identifies the 8-K primary HTML and records its SGML byte count. The selected content matched that count and included the HTML opening and close. The manifest records the originating CIK, accession, filename and distinct hash. The archived HTML is the exact input to the extractor. [Pinned shard](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR/blob/43de32c4c3cd4a56c26757345a4ec6db04fccda0/8-K/067d1872-27a9-4fc4-b39d-121486ff1be0-102.parquet)

The first eight selected documents were used for development. After freezing the extractor, a separate panel used the first four remaining eligible voting filings in shard order, three further filings with narrative declaration cues, and one unrelated 8-K control. Eligibility required complete archived HTML with a matching source byte count. No files overlap the two prior evaluation sets or the development panel. A reviewer read the full documents using a separate HTML renderer and recorded the proposal numbers, title phrases, outcomes, and evidence cues before running the extractor. There was one reviewer. No filing excerpt or proposal label was passed to the extractor.

After the first score, a synthetic regression prompted a safety fix for two identical but unlabeled result rows under one heading and for adjacent cells holding a layout heading. Replaying the panel after that fix produced identical aggregate metrics and per-filing results. The initial scorer used extractor SHA-256 `1406bb7fc8298b1954795b457e89e5dfbe71c6edea910064ca6fad59c08834c9`. The final file hashes are in [the extractor checksum file](DOCUMENT_EXTRACTOR.sha256).

## Results

| Metric | Count | Result |
|---|---:|---:|
| Outcome precision | 4 / 4 emitted | 100% |
| Outcome recall | 4 / 22 expected binary outcomes | 18.18% |
| Outcome coverage | 4 / 25 reviewed proposals | 16.00% |
| Proposal-number precision | 16 / 16 detected | 100% |
| Proposal-number recall | 16 / 25 reviewed | 64.00% |
| Reviewed title phrase present | 14 / 16 matched proposal numbers | 87.50% |
| Evidence accuracy | 4 / 4 emitted | 100% |

The panel includes seven voting filings and one non-voting control. The control yielded zero proposals. It contains 22 explicitly approved, ratified or elected proposals and three proposals with no reviewed binary declaration. The scorer verifies identity at the filing and proposal-number level. It separately tests the title phrase and confirms that the cited outcome range contains the reviewed evidence cue. It does not measure exact title boundary agreement. Two RF Industries proposal results were associated by number, with outcome prose emitted where the earlier agenda wording should supply the title. Parenthesized and Roman-numeral formats were major sources of missed proposal boundaries. Role-based sentences and grouped declarations also account for misses. The seven voting filings had tally tables and no observed explicit result-cell emissions. Declared-cell extraction with a repeated header, multiple proposal rows or merged cells is covered by deterministic fixtures. Its performance on fresh real declared-result tables remains unmeasured. No rejected outcome appears in this holdout. [Reviewed cases](DOCUMENT_REVIEW_LABELS.json) · [Per-filing results](DOCUMENT_REVIEW_RESULTS.json)

The parser’s other limits include PDF and OCR input, complex nested layouts, HTML spans with implicit row-group semantics, amendments across documents, and issuer boundaries in joint reports. The evaluation used one archive shard and deliberately included narrative examples. Four correct emissions provide only a small precision and evidence sample. No mathematically derived outcomes were emitted.

## Reproduce

All 20 event-content tests, 14 US research tests, 46 core research tests and 12 targeted Java tests passed without skips. The two prior aggregate reports and the fresh full-document report replayed byte-for-byte.

From the repository root, with the original ignored local bundle in `research/data/event_content/full_documents_holdout/`:

```sh
shasum -a 256 -c research/event_content/DOCUMENT_EXTRACTOR.sha256
shasum -a 256 -c research/event_content/DOCUMENT_REVIEW_INPUTS.sha256
python3 -B research/event_content/vote_documents.py research/data/event_content/full_documents_holdout/manifest.json
python3 -B research/event_content/score_vote_documents.py > research/data/event_content/full_documents_holdout/replay.json
cmp research/event_content/DOCUMENT_REVIEW_RESULTS.json research/data/event_content/full_documents_holdout/replay.json
python3 -B -m unittest discover -s research/event_content -v
python3 -B -m unittest discover -s research/us_fallback/tests -v
MAVEN_ARGS=-o python3 -B -m unittest discover -s research -v
mvn -o -q -Dtest=DisclosureTopicTest,NewsIntelligenceEvaluationTest test
```

A new collection can retrieve the pinned partition and select the accessions in the reviewed label file. Recreate a manifest using the new retrieval times, and verify the individual archived document hashes before scoring. The archived holdout files, partition and original receipt manifest stay outside Git.

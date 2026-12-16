# Document intelligence architecture and local demonstration

## Offline path

```mermaid
flowchart LR
    A[Verified EDGAR archive shards] --> B[Local manifest and complete HTML]
    B --> C[Source, checksum and clock checks]
    C --> D[HTML blocks and span-preserving table grid]
    D --> E[Item 5.07 scope and proposal reconciliation]
    E --> F[Declared outcome or abstention]
    F --> G[Proposal, result and source evidence]
    H[Separately reviewed labels] --> J[Evaluation]
    G --> J
```

The manifest carries provenance and clocks. It has no proposal roster and cannot supply an outcome. `filing_html.py` builds a local tree and preserves half-open Unicode offsets in the complete UTF-8 source. `vote_documents_v2.py` scopes parsing to Item 5.07 and joins a proposal result to a canonical ordinal, an exact normalized title, or a single heading-associated result row. It can expand cell spans and reset column roles when headers repeat. The older modules supply shared source validators and result vocabulary and remain directly runnable at their frozen versions.

A declared outcome carries cited source spans. Tally headers help locate a table but cannot establish the outcome. The separate derived field stays empty. The evaluator loads gold independently from the source manifest. It matches proposals one-to-one on title evidence and compatible source numbering, then verifies the outcome and its evidence spans. It records silent misses separately from explicit abstentions. Individual parser errors are recorded per filing. A source checksum or provenance mismatch fails the benchmark before scoring.

## Reproduce the local demo

From the Sentio root with the original ignored archive and holdout bundle available:

```sh
shasum -a 256 -c research/event_content/RC_FREEZE.sha256
shasum -a 256 -c research/event_content/RC_INPUTS.sha256
python3 -B research/event_content/score_rc_documents.py > /private/tmp/sentio-rc-replay.json
cmp /private/tmp/sentio-rc-replay.json research/event_content/RC_RESULTS.json
python3 -B research/event_content/vote_documents_v2.py \
  research/data/event_content/rc_holdout/manifest.json > /private/tmp/sentio-rc-proposals.json
python3 - <<'PY'
import json
from pathlib import Path

accession = "0001193125-24-140571"
report = json.loads(Path("/private/tmp/sentio-rc-proposals.json").read_text())
filing = report["filings"][accession]
vote = next(p for p in filing["proposals"] if p["proposal_number"] == "4")
assert vote["declared_outcome"] == "REJECTED"
assert vote["derived_outcome"] is None
print(filing["source"]["url"])
print(vote["title"], vote["declared_outcome"])
print(vote["evidence"][0]["outcome_span"])
PY
```

The example prints Alcoa’s lobbying report proposal and the source range for its declared rejection. The full predictions stay local. Confirm the abstention side of the demo with the Royalty Pharma tally-only filing `0001193125-24-156183` or the non-voting Fiserv filing `0001193125-23-289928`. The former returns ten proposals with abstentions. The latter returns zero proposals.

To reselect from archived sources, configure a local environment with PyArrow 26.0.1 and lxml, then run the selector with an unused directory. The frozen exclusion list covers prior development and evaluation accessions. Compare document hashes and accession order. New receipt times should differ because they represent the re-creation of the local bundle.

```sh
python3 -B research/event_content/select_rc_documents.py --output /private/tmp/sentio-rc-reselected
python3 -B -m unittest discover -s research/event_content -v
python3 -B -m unittest discover -s research/us_fallback/tests -v
MAVEN_ARGS=-o python3 -B -m unittest discover -s research -v
mvn -o -q -Dtest=DisclosureTopicTest,NewsIntelligenceEvaluationTest test
```

The report’s two exact archive members are [8-K shard 102](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR/blob/43de32c4c3cd4a56c26757345a4ec6db04fccda0/8-K/067d1872-27a9-4fc4-b39d-121486ff1be0-102.parquet) and [8-K shard 23](https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR/blob/43de32c4c3cd4a56c26757345a4ec6db04fccda0/8-K/5e1921b3-b856-404b-91b6-daa07f692021-23.parquet). The scorer verifies their local copies and the original receipt manifest. A fresh clone without the ignored inputs can run the synthetic tests and inspect aggregate results. Exact benchmark replay requires the original local bundle.

## Boundaries for an India-first handoff

The extractor currently understands US 8-K section layouts. Authorized NSE/BSE disclosures would need their own section and table patterns, a reviewed issuer mapping and permission for full-document access and retention. Analysis of PDFs and OCR, amendment reconciliation, cross-issuer reports and calculation of legal voting thresholds remain separate work. The existing ledger and research eligibility rules would still require evidenced provider clocks and actual database receipt. The offline evaluation does not place archival documents into the point-in-time prediction pathway.

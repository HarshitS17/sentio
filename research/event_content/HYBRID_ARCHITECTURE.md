# Hybrid document intelligence

```mermaid
flowchart LR
    A[Authorized document and manifest] --> B[Structural parsing]
    B --> C[Semantic candidates]
    B --> D[Evidence verification]
    C --> D
    D --> E[Declared facts with source locators]
    D --> F[Abstentions and human review queue]
```

1. **Structural parsing.** Validate source identity, permissions, clocks and SHA-256 at the manifest boundary. Reuse the existing HTML parser and frozen structured vote extractor. Scope analysis to Item 5.07, stop at the next 8-K item or signature, and reject preliminary and multi-registrant scopes. Build an agenda from explicit headings and contiguous numbered clauses. Keep title, agenda and outcome locators in Unicode code points into the complete UTF-8 document.
2. **Semantic candidates.** A local grammar proposes outcomes from active inline clauses such as a shareholder election, adjacent contextual declarations, and a narrow set of group statements. Each candidate carries a proposal ID, title, disposition, method and source ranges. It has no authority to publish an outcome. The prototype uses deterministic patterns without an issuer list or external model. A future local semantic model could propose the same candidate fields while remaining subject to verification.
3. **Evidence verification.** Re-read the cited source ranges and check the expected declaration and agenda text. Mark conflicting proposal titles or outcomes for review. A group declaration requires an explicitly stated proposal count, a complete sequential agenda, binary proposals and consistent outcomes. Its evidence includes the count and agenda ranges. Numeric rows alone never resolve the result. The declared outcome and derived outcome stay separate, and the derived field stays empty. A declared outcome has no implied financial polarity or materiality.
4. **Human review.** The CLI returns a queue with proposal identifiers, available source ranges and abstention reasons. Scope failures may have a filing-level reason only. A reviewer should inspect the exact document bytes and record a decision independently. The prototype produces an inspectable queue. A future adjudication store should append the reviewer decision, version, evidence and receipt without replacing the original extractor output.

The source ranges identify blocks. Multiple facts in one inline block can cite the same range, with the proposal title and ordinal distinguishing each fact. For narrower evidence and more reliable matching, the next version needs clause-level ranges and an explicit comparison of structural and semantic identifiers. Ambiguous descriptions, exceptions to blanket votes and grouped subsets need a dedicated scope model.

## Local demonstration

From the repository root, with the original ignored hybrid holdout bundle available:

```sh
shasum -a 256 -c research/event_content/HYBRID_FREEZE.sha256
shasum -a 256 -c research/event_content/HYBRID_INPUTS.sha256
python3 -B research/event_content/hybrid_votes.py \
  research/data/event_content/hybrid_holdout/manifest.json > /private/tmp/sentio-hybrid-example.json
python3 - <<'PY'
import json
from pathlib import Path

filings = json.loads(Path("/private/tmp/sentio-hybrid-example.json").read_text())["filings"]
root = Path("research/data/event_content/hybrid_holdout")
accession = "0001439288-20-000151"
rex = filings[accession]
proposal = next(p for p in rex["proposals"] if p["proposal_number"] == "1")
proof = proposal["evidence"][0]
html = (root / (accession + ".html")).read_bytes().decode("utf-8")
start, end = proof["outcome_span"]
assert "elected three directors" in html[start:end]
assert proposal["declared_outcome"] == "APPROVED"
assert proposal["derived_outcome"] is None
print(rex["source"]["url"], proof["evidence_kind"], [start, end])
fluent = filings["0001437749-25-020948"]
assert len(fluent["proposals"]) == len(fluent["diagnostics"]["review_queue"]) == 8
assert all(p["status"] == "ABSTAIN" for p in fluent["proposals"])
print("Fluent tally-only abstentions", len(fluent["proposals"]))
PY

python3 -B research/event_content/score_hybrid_documents.py > /private/tmp/sentio-hybrid-replay.json
cmp research/event_content/HYBRID_RESULTS.json /private/tmp/sentio-hybrid-replay.json
python3 -B -m unittest discover -s research/event_content -v
```

The Rexnord example prints an inline result and an exact source block locator. The Fluent example prints eight abstentions. Reselect with the script below and an unused directory if the two authorized shards are present. The accessions and document checksums should match. The regenerated manifest will carry new local receipt times, so the original manifest remains necessary for the exact frozen replay.

```sh
python3 -B research/event_content/select_hybrid_documents.py --output /private/tmp/sentio-hybrid-reselected
```

Reselection used PyArrow 26.0.1 and lxml. Scoring and the extractor demo use Python's standard library. A fresh clone can run the synthetic tests without the local bundle.

## India-first integration

1. Obtain source-specific approval for collecting, retaining and processing complete NSE/BSE or issuer disclosures. Verify separately whether article content, checksums, quoted proof or derived results may be retained or displayed. Extend the existing `CorporateEventSourceRegistry` only after a written grant is reviewed. Match NSE/BSE security identifiers to the reviewed catalog and reject conflicting issuer or revision metadata.
2. Add an offline document adapter that handles authorized HTML or voting-results annexures, including PDF tables, merged cells, document-native proposal labels and potentially multilingual text. Preserve page and bounding-box locators and extraction confidence for OCR. Validate these layouts on independently reviewed Indian disclosures before proposing application integration. Keep the SEC path for US research.
3. Reuse `CorporateEventIngestionService` and `ProspectiveObservationStore` for authorized source metadata once approved. Preserve issuer, document ID and source revision, publisher-provided dissemination time where verified, and database-assigned receipt. Keep factual extraction and human adjudication with immutable document and extractor versions. An amendment creates a new linked revision, and neither reviewer nor parser supplies a historical receipt clock.
4. Keep extraction output in a research-only review lane until permissions, identity, revision handling and evidence quality have been independently validated. The existing research eligibility gate would still need proof that content and all required revisions were available at each cutoff.

[Release candidate architecture](RC_ARCHITECTURE.md) · [Fresh hybrid results](HYBRID_REPORT.md)

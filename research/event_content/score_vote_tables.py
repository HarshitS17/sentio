"""Score proposal-level outcomes and reviewed evidence spans on the fresh panel."""
import json
from pathlib import Path

from score_vote_review import HERE, ROOT, verify_hashes
from vote_tables import run


def score(predictions, gold):
    filings = predictions["filings"]
    if filings.keys() != gold.keys():
        raise ValueError("Filing inventory differs from the review")
    counts = dict(proposals=0, declared_cell_cases=0, tally_only_cases=0, controls=0,
                  emitted=0, correct=0, expected_outcomes=0, evidence_correct=0,
                  controls_abstained=0, declared_cell_matches=0, tally_only_abstentions=0)
    for doc_id, cases in filings.items():
        review = gold[doc_id]
        if cases.keys() != review["cases"].keys():
            raise ValueError(f"Proposal inventory differs for {doc_id}")
        for pid, output in cases.items():
            expected = review["cases"][pid]
            counts["proposals"] += 1
            is_outcome = expected["outcome"] is not None
            is_declared = expected["result_span"] is not None
            counts["expected_outcomes"] += is_outcome
            counts["controls"] += not is_outcome
            counts["declared_cell_cases"] += is_declared
            counts["tally_only_cases"] += is_outcome and not is_declared
            if output["status"] != "EXTRACTED":
                counts["controls_abstained"] += not is_outcome
                counts["tally_only_abstentions"] += is_outcome and not is_declared
                continue
            correct = is_outcome and expected["outcome"] == output["outcome"]
            counts["emitted"] += 1
            counts["correct"] += correct
            counts["declared_cell_matches"] += correct and is_declared
            evidence = output["evidence"]
            counts["evidence_correct"] += (
                is_declared and evidence["url"] == review["url"]
                and evidence["locator"] == expected["locator"]
                and evidence["excerpt_sha256"] == expected["excerpt_sha256"]
                and evidence["offset_unit"] == "unicode_codepoint"
                and evidence["proposal_spans"] == expected["proposal_spans"]
                and evidence["result_span"] == expected["result_span"]
                and evidence["result_header_span"] == expected["header_span"]
            )
    return dict(**counts, filing_count=len(filings), coverage=ratio(counts["emitted"], counts["proposals"]),
                precision=ratio(counts["correct"], counts["emitted"]),
                recall=ratio(counts["correct"], counts["expected_outcomes"]),
                evidence_accuracy=ratio(counts["evidence_correct"], counts["emitted"]),
                manifest_sha256=predictions["manifest_sha256"], diagnostics=predictions["diagnostics"],
                version=predictions["version"])


def ratio(count, total):
    return count / total if total else None


if __name__ == "__main__":
    for name in ("TABLE_EXTRACTOR.sha256", "TABLE_REVIEW_INPUTS.sha256"):
        verify_hashes(HERE / name)
    manifest = ROOT / "research/data/event_content/fresh_tables/manifest.json"
    gold = json.loads((HERE / "TABLE_REVIEW_LABELS.json").read_text())
    print(json.dumps(score(run(manifest), gold), indent=2, sort_keys=True))

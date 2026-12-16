"""Score declared result-cell evidence on fresh, complete EDGAR documents."""
import json

from score_vote_review import HERE, ROOT, verify_hashes
from vote_documents import read_document
from vote_documents_v2 import run
from score_vote_documents import shown_text
from vote_tables import RESULT_HEADERS, normalize


def score(manifest, labels):
    entries = {row["id"]: row for row in json.loads(manifest.read_text(encoding="utf-8"))}
    predictions = run(manifest)["filings"]
    if predictions.keys() != labels.keys():
        raise ValueError("Review and manifest filing inventories differ")
    by_filing = {}
    for filing, reviewed in labels.items():
        row, response = entries[filing], predictions[filing]
        if (row["sha256"], row["url"]) != (reviewed["sha256"], reviewed["url"]):
            raise ValueError(f"Reviewed source mismatch for {filing}")
        html = read_document(manifest.parent, row)
        counts = dict(expected=len(reviewed["cells"]), emitted=0, matched=0,
                      correct_outcomes=0, correct_evidence=0)
        used = set()
        for proposal in response["proposals"]:
            if not any(e["evidence_kind"] == "RESULT_CELL" for e in proposal.get("evidence", [])):
                continue
            counts["emitted"] += 1
            matches = [(index, gold) for index, gold in enumerate(reviewed["cells"])
                       if normalize(gold["title_contains"]) in normalize(proposal["title"] or "")
                       and (gold.get("number") is None or gold["number"] == proposal["proposal_number"])]
            if len(matches) != 1 or matches[0][0] in used:
                continue
            index, gold = matches[0]
            used.add(index)
            counts["matched"] += 1
            counts["correct_outcomes"] += gold["outcome"] == proposal["declared_outcome"]
            evidence = [e for e in proposal["evidence"] if e["evidence_kind"] == "RESULT_CELL"]
            counts["correct_evidence"] += all(
                backed(html, item, gold, proposal["title_span"]) for item in evidence)
        by_filing[filing] = dict(**counts, diagnostics=response["diagnostics"])
    if not by_filing:
        raise ValueError("No reviewed filings")
    counts = {name: sum(f[name] for f in by_filing.values()) for name in counts}
    def ratio(numerator, denominator):
        return counts[numerator] / counts[denominator] if counts[denominator] else None
    return {
        "filings": len(by_filing), "counts": counts, "by_filing": by_filing,
        "proposal_matching": ratio("matched", "expected"),
        "coverage": ratio("matched", "expected"),
        "precision": ratio("correct_outcomes", "emitted"),
        "recall": ratio("correct_outcomes", "expected"),
        "evidence_accuracy": ratio("correct_evidence", "emitted"),
    }


def backed(html, evidence, gold, title_span):
    table_start, table_end = evidence["table_span"]
    outcome_start, outcome_end = evidence["outcome_span"]
    header_start, header_end = evidence["result_header_span"]
    boundary = [title_span, *evidence["proposal_spans"]]
    return (
        0 <= table_start <= header_start < header_end <= outcome_start < outcome_end <= table_end <= len(html)
        and all(0 <= start < end <= len(html) for start, end in boundary)
        and shown_text(html[outcome_start:outcome_end]) == normalize(gold["result_cell"])
        and shown_text(html[header_start:header_end]) in RESULT_HEADERS
        and normalize(gold["title_contains"]) in shown_text(html[slice(*title_span)])
        and all(shown_text(html[start:end]) for start, end in evidence["proposal_spans"])
    )


if __name__ == "__main__":
    for name in ("PROPOSAL_V2.sha256", "DECLARED_CELL_INPUTS.sha256"):
        verify_hashes(HERE / name)
    manifest = ROOT / "research/data/event_content/declared_cells_holdout/manifest.json"
    labels = json.loads((HERE / "DECLARED_CELL_LABELS.json").read_text(encoding="utf-8"))
    print(json.dumps(score(manifest, labels), indent=2, sort_keys=True))

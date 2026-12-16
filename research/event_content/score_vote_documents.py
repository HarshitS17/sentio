"""Evaluate fresh full-document predictions against reviewer labels."""
import json

from filing_html import FilingHTML
from score_vote_review import HERE, ROOT, verify_hashes
from vote_documents import read_document, run
from vote_tables import normalize


def shown_text(raw):
    return normalize(FilingHTML(raw).root.text)


def supported(proposal, label, html):
    cue = label["evidence_contains"]
    if not cue or not proposal.get("evidence"):
        return False
    for fact in proposal["evidence"]:
        spans = [fact["outcome_span"], *fact["proposal_spans"]]
        if "result_header_span" in fact:
            spans.append(fact["result_header_span"])
        if any(not 0 <= start < end <= len(html) for start, end in spans):
            return False
        cited = shown_text(html[slice(*fact["outcome_span"])])
        if normalize(cue) not in cited:
            return False
        if not any(shown_text(html[slice(*boundary)]) for boundary in fact["proposal_spans"]):
            return False
    return True


def ratio(n, d):
    return n / d if d else None


def score(manifest, reviewed):
    report = run(manifest)
    manifests = {entry["id"]: entry for entry in json.loads(manifest.read_text(encoding="utf-8"))}
    if report["filings"].keys() != reviewed.keys():
        raise ValueError("Review and extracted filing inventories differ")

    results = {}
    for doc_id, truth in reviewed.items():
        source = manifests[doc_id]
        if any(source[k] != truth[k] for k in ("sha256", "issuer", "url")):
            raise ValueError("Document bytes or reviewed provenance differ")
        raw = read_document(manifest.parent, source)
        by_number = {r["number"]: r for r in truth["cases"]}
        outputs = report["filings"][doc_id]["proposals"]
        counts = dict(proposals_reviewed=len(by_number), expected_binary_outcomes=sum(
            r["outcome"] is not None for r in by_number.values()),
            proposals_detected=len(outputs), proposals_matched=0, titles_matched=0, emitted=0,
            correct_outcomes=0, correct_evidence=0, derived_outcomes=0,
            result_cell_emissions=0)
        output_numbers = [p["proposal_number"] for p in outputs]
        for p in outputs:
            ident = p["proposal_number"]
            label = by_number.get(ident) if output_numbers.count(ident) == 1 else None
            if label:
                counts["proposals_matched"] += 1
                counts["titles_matched"] += normalize(label["title_contains"]) in normalize(p["title"])
            counts["derived_outcomes"] += p["derived_outcome"] is not None
            if p["status"] != "EXTRACTED":
                continue
            counts["emitted"] += 1
            counts["result_cell_emissions"] += any(e["evidence_kind"] == "RESULT_CELL" for e in p["evidence"])
            counts["correct_outcomes"] += bool(label and p["declared_outcome"] == label["outcome"])
            counts["correct_evidence"] += bool(label and supported(p, label, raw))
        results[doc_id] = dict(**counts, company=truth["company"],
                              diagnostics=report["filings"][doc_id]["diagnostics"])

    if not results:
        raise ValueError("Empty document review")
    totals = {k: sum(d[k] for d in results.values()) for k in counts}
    return {
        "version": report["version"], "filings": len(results), "counts": totals,
        "metrics": {
            "outcome_precision": ratio(totals["correct_outcomes"], totals["emitted"]),
            "outcome_recall": ratio(totals["correct_outcomes"], totals["expected_binary_outcomes"]),
            "outcome_coverage": ratio(totals["emitted"], totals["proposals_reviewed"]),
            "proposal_number_precision": ratio(totals["proposals_matched"], totals["proposals_detected"]),
            "proposal_number_recall": ratio(totals["proposals_matched"], totals["proposals_reviewed"]),
            "title_match_rate_among_matched_numbers": ratio(totals["titles_matched"], totals["proposals_matched"]),
            "evidence_accuracy": ratio(totals["correct_evidence"], totals["emitted"]),
        },
        "by_filing": results,
    }


if __name__ == "__main__":
    for name in ("DOCUMENT_EXTRACTOR.sha256", "DOCUMENT_REVIEW_INPUTS.sha256"):
        verify_hashes(HERE / name)
    manifest = ROOT / "research/data/event_content/full_documents_holdout/manifest.json"
    review = json.loads((HERE / "DOCUMENT_REVIEW_LABELS.json").read_text(encoding="utf-8"))
    print(json.dumps(score(manifest, review), indent=2, sort_keys=True))

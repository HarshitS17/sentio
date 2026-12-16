"""Run the Sentio research foundation demo on explicitly synthetic fixtures."""
import hashlib
import json
from pathlib import Path
import sys

from readiness import assess


SCENARIOS = {
    "inline_vote": (
        "<p>The stockholders (i) elected the directors; (ii) rejected the charter amendment.</p>",
        ["APPROVED", "REJECTED"],
    ),
    "tally_only": (
        "<p>Proposal 1: Auditor</p>"
        "<table><tr><th>For</th><th>Against</th></tr><tr><td>90</td><td>10</td></tr></table>",
        [None],
    ),
    "different_meetings": (
        "<p>At the annual meeting, stockholders voted on two proposals.</p>"
        "<p>Proposal 1: Auditor</p><p>Proposal 2: Budget</p>"
        "<p>At the special meeting, all proposals were approved.</p>",
        [None, None],
    ),
}


def main():
    # The frozen document tools are standalone scripts with sibling imports.
    sys.path.insert(0, str(Path(__file__).resolve().with_name("event_content")))
    from hybrid_review import extract_for_review

    records = {}
    for name, (body, expected) in SCENARIOS.items():
        html = ("<html><body><p>Item 5.07 Submission of Matters to a Vote of Security Holders</p>"
                + body + "<p>Item 9.01 Exhibits</p></body></html>")
        proposals, diagnostics = extract_for_review(html)
        if [p["declared_outcome"] for p in proposals] != expected or any(p["derived_outcome"] for p in proposals):
            raise SystemExit(f"Synthetic demo check failed: {name}")
        records[name] = dict(document_sha256=hashlib.sha256(html.encode("utf-8")).hexdigest(),
                             proposals=proposals, review_queue=diagnostics["review_queue"])
    gate = assess({}, {}, [], [], set())
    if gate["classification"] != "BLOCKED":
        raise SystemExit("Real-data eligibility gate accepted missing source evidence")
    print(json.dumps(dict(
        mode="SYNTHETIC_OFFLINE_DEMO",
        offset_unit="unicode_codepoint_in_synthetic_utf8_document",
        examples=records,
        real_data_gate_without_evidence=gate,
    ), indent=2, sort_keys=True))


if __name__ == "__main__":
    main()

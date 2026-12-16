"""Apply conservative release review gates to the frozen hybrid extractor."""
import re

from filing_html import FilingHTML
from hybrid_votes import MARKER, extract as frozen_extract

DIRECT_SHAREHOLDER_SUBJECT = re.compile(
    r"(?:^|[.!?]\s+)(?:the\s+)?(?:company[’']s\s+)?"
    r"(?:stockholders|shareholders)\s*:?\s*$", re.I)


def review_reason(html, proof):
    kind = proof["evidence_kind"]
    if not kind.startswith("SEMANTIC_"):
        return None
    if kind != "SEMANTIC_INLINE":
        return "SEMANTIC_MEETING_SCOPE_REVIEW"
    start, end = proof["outcome_span"]
    if not 0 <= start < end <= len(html):
        return "SEMANTIC_ACTOR_REVIEW"
    block = FilingHTML(html[start:end]).root.text
    marker = MARKER.search(block)
    if marker is None or not DIRECT_SHAREHOLDER_SUBJECT.search(block[:marker.start()]):
        return "SEMANTIC_ACTOR_REVIEW"
    return None


def extract_for_review(html):
    """Retain withheld candidate evidence in the review queue without certifying it."""
    proposals, diagnostics = frozen_extract(html)
    queue = diagnostics["review_queue"]
    for proposal in proposals:
        retained, withheld = [], []
        for proof in proposal.get("evidence", []):
            reason = review_reason(html, proof)
            if reason is None:
                retained.append(proof)
                continue
            withheld.append({
                "proposal_number": proposal["proposal_number"],
                "reason": reason,
                "candidate_outcome": proposal["declared_outcome"],
                "evidence": proof,
            })
        if not withheld:
            continue
        queue.extend(withheld)
        if retained:
            proposal["evidence"] = retained
        else:
            proposal.pop("evidence")
            proposal.update(status="ABSTAIN", declared_outcome=None, reason=withheld[0]["reason"])
    return proposals, diagnostics

"""Score the frozen release candidate on the reviewed full-document challenge set."""
from collections import Counter, defaultdict
from datetime import date
import hashlib
import json
import re

from score_vote_review import HERE, ROOT, verify_hashes
from score_vote_documents import shown_text
from vote_documents import read_document
from vote_documents_v2 import VERSION, extract
from vote_extract import clock
from vote_tables import OUTCOMES, RESULT_HEADERS, normalize

LOCAL_DATA = ROOT / "research/data/event_content"
ARCHIVES = {
    "full_documents_archive/8k.parquet": "ff0f407414226fbf42951c20a30963c9755b475659e557443308ee3ad8717569",
    "declared_cells_archive/23.parquet": "423035bd74c590d0b3213bc5323366747227f008c94d0821f5214de13e9c0835",
}
FIELDS = (
    "documents", "controls", "controls_correct", "proposals_expected", "proposals_detected",
    "proposals_matched", "outcomes_expected", "outcomes_emitted", "outcomes_correct",
    "evidence_correct", "abstentions_expected", "explicit_abstentions_correct",
    "silent_abstentions", "unsafe_outcomes_on_abstention_cases", "parser_errors",
    "voting_documents_with_no_proposals", "documents_with_any_error",
)


def source(row, gold, folder):
    fields = ("url", "issuer", "sha256", "stratum")
    if any(row[field] != gold[field] for field in fields):
        raise ValueError(f"Reviewed identity mismatch: {row['id']}")
    token = row["id"].replace("-", "")
    if f"/{token}/" not in row["url"] or row["file"] != row["id"] + ".html":
        raise ValueError("Accession and source filename mismatch")
    timestamp = clock(row["ingested_at"])
    filed = date.fromisoformat(re.sub(r"(\d{4})(\d{2})(\d{2})", r"\1-\2-\3", row["filed"]))
    if timestamp is None or filed > timestamp.date() or row["accepted_at"] or row["published_at"]:
        raise ValueError("Unverified timestamp metadata")
    document = read_document(folder, row)
    if len(document.encode("utf-8")) != row["bytes"]:
        raise ValueError("Original byte count differs")
    return document


def matches(predicted, reviewed):
    """Require the reviewed title cue and reject incompatible source numbers."""
    candidates = {}
    reverse = Counter()
    for index, issue in enumerate(predicted):
        title = normalize(issue["title"] or "")
        allowed = [j for j, label in enumerate(reviewed)
                   if normalize(label["title_cue"]) in title
                   and (not issue["proposal_number"] or not label["number"]
                        or issue["proposal_number"] == label["number"])]
        if len(allowed) == 1:
            candidates[index] = allowed[0]
            reverse[allowed[0]] += 1
    return {i: j for i, j in candidates.items() if reverse[j] == 1}


def evidence_valid(html, prediction, label):
    cue = normalize(label.get("evidence_cue") or "")
    title = normalize(label["title_cue"])
    title_span = prediction["title_span"]
    proofs = prediction.get("evidence", [])
    if not cue or not title_span or not proofs:
        return False
    for fact in proofs:
        spans = [title_span, fact["outcome_span"], *fact["proposal_spans"]]
        if any(not 0 <= a < b <= len(html) for a, b in spans):
            return False
        if title not in shown_text(html[slice(*title_span)]):
            return False
        cited = shown_text(html[slice(*fact["outcome_span"])])
        if cue not in cited or not any(shown_text(html[a:b]) for a, b in fact["proposal_spans"]):
            return False
        if fact["evidence_kind"] == "RESULT_CELL":
            start, end = fact["table_span"]
            hs, he = fact["result_header_span"]
            os, oe = fact["outcome_span"]
            if (not 0 <= start <= hs < he <= os < oe <= end <= len(html)
                    or shown_text(html[hs:he]) not in RESULT_HEADERS
                    or OUTCOMES.get(cited) != label["outcome"]):
                return False
    return True


def document_metrics(html, review, proposals, parser_error):
    gold = review["proposals"]
    pairing = matches(proposals, gold)
    emitted = [(i, p) for i, p in enumerate(proposals) if p["status"] == "EXTRACTED"]
    counts = Counter(dict(
        documents=1, controls=int(not gold), controls_correct=int(not gold and not proposals and not parser_error),
        proposals_expected=len(gold), proposals_detected=len(proposals), proposals_matched=len(pairing),
        outcomes_expected=sum(p["outcome"] is not None for p in gold), outcomes_emitted=len(emitted),
        abstentions_expected=sum(p["outcome"] is None for p in gold), parser_errors=int(parser_error),
        voting_documents_with_no_proposals=int(bool(gold) and not proposals)))
    paired_gold = set(pairing.values())
    counts["silent_abstentions"] = sum(p["outcome"] is None and j not in paired_gold for j, p in enumerate(gold))
    audit = []
    for i, j in pairing.items():
        predicted, label = proposals[i], gold[j]
        if label["outcome"] is None:
            counts["explicit_abstentions_correct"] += predicted["status"] == "ABSTAIN"
            counts["unsafe_outcomes_on_abstention_cases"] += predicted["status"] == "EXTRACTED"
    for i, predicted in emitted:
        label = gold[pairing[i]] if i in pairing else None
        correct = bool(label and predicted["declared_outcome"] == label["outcome"])
        supported = bool(correct and evidence_valid(html, predicted, label))
        counts["outcomes_correct"] += correct
        counts["evidence_correct"] += supported
        audit.append(dict(number=predicted["proposal_number"], title_span=predicted["title_span"],
                          outcome=predicted["declared_outcome"], correct=correct, evidence_correct=supported,
                          matched_review_index=pairing.get(i)))
    counts["documents_with_any_error"] = int(
        parser_error or counts["proposals_matched"] != counts["proposals_expected"]
        or counts["proposals_matched"] != counts["proposals_detected"]
        or counts["outcomes_correct"] != counts["outcomes_expected"]
        or counts["outcomes_correct"] != counts["outcomes_emitted"]
        or counts["evidence_correct"] != counts["outcomes_emitted"])
    return counts, audit


def summarize(counts):
    def rate(n, d):
        return counts[n] / counts[d] if counts[d] else None
    return {
        "counts": {key: counts[key] for key in FIELDS},
        "rates": dict(proposal_precision=rate("proposals_matched", "proposals_detected"),
                      proposal_recall=rate("proposals_matched", "proposals_expected"),
                      outcome_precision=rate("outcomes_correct", "outcomes_emitted"),
                      outcome_recall=rate("outcomes_correct", "outcomes_expected"),
                      evidence_accuracy=rate("evidence_correct", "outcomes_emitted"),
                      emission_coverage=rate("outcomes_emitted", "proposals_expected"),
                      explicit_abstention_recall=rate("explicit_abstentions_correct", "abstentions_expected"),
                      control_accuracy=rate("controls_correct", "controls"),
                      document_error_rate=rate("documents_with_any_error", "documents"),
                      parser_error_rate=rate("parser_errors", "documents")),
    }


def main():
    for name in ("RC_FREEZE.sha256", "RC_INPUTS.sha256"):
        verify_hashes(HERE / name)
    for relative, sha in ARCHIVES.items():
        with (LOCAL_DATA / relative).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != sha:
                raise ValueError(f"Archive checksum mismatch: {relative}")
    path = LOCAL_DATA / "rc_holdout/manifest.json"
    rows = json.loads(path.read_text(encoding="utf-8"))
    gold = json.loads((HERE / "RC_LABELS.json").read_text(encoding="utf-8"))
    if len(rows) != 24 or len({r["issuer"] for r in rows}) != len(rows) or {r["id"] for r in rows} != gold.keys():
        raise ValueError("Unexpected benchmark inventory")
    totals, groups, files = Counter(), defaultdict(Counter), {}
    for row in rows:
        review = gold[row["id"]]
        content = source(row, review, path.parent)
        error = None
        try:
            proposals, diagnostics = extract(content)
        except (ValueError, RecursionError) as exc:
            proposals, diagnostics, error = [], {}, type(exc).__name__
        counts, audit = document_metrics(content, review, proposals, error is not None)
        totals.update(counts)
        groups[review["format"]].update(counts)
        files[row["id"]] = dict(company=review["company"], format=review["format"], stratum=review["stratum"],
                                **summarize(counts), diagnostics=diagnostics, parser_error=error,
                                emitted=audit)
    report = dict(version=VERSION, frozen_checkpoint="145b3f5f86e4e5ec8cbad5be0a3d8157d3d26c13",
                  source_verification=dict(archive_hashes=len(ARCHIVES), document_hashes=len(rows),
                                           recorded_local_receipts=len(rows), known_publication_clocks=0,
                                           known_acceptance_clocks=0),
                  pooled=summarize(totals), by_format={k: summarize(v) for k, v in groups.items()},
                  by_filing=files)
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()

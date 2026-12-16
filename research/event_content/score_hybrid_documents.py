"""Compare frozen structural and hybrid extractors on the fresh reviewed panel."""
from collections import Counter, defaultdict
import hashlib
import json
import re

import hybrid_votes
from score_rc_documents import ARCHIVES, LOCAL_DATA, document_metrics, source, summarize
from score_vote_documents import shown_text
from score_vote_review import HERE, verify_hashes
from vote_documents_v2 import VERSION as STRUCTURAL_VERSION, extract as structural_extract


def group_spans_valid(html, proposals, gold):
    count = len(gold)
    expected = [row["title_cue"] for row in gold]
    for proposal in proposals:
        for proof in proposal.get("evidence", []):
            if proof["evidence_kind"] != "SEMANTIC_GROUP":
                continue
            scope = proof.get("scope_spans", [])
            agenda = proof.get("agenda_spans", [])
            valid = (bool(scope) and len(agenda) == count
                     and all(0 <= start < end <= len(html) for start, end in scope + agenda))
            if valid:
                scope_text = [shown_text(html[a:b]) for a, b in scope]
                agenda_text = [shown_text(html[a:b]) for a, b in agenda]
                valid = (all(any(hybrid_votes.normalize(title) in text for text in agenda_text)
                             for title in expected) and all(hybrid_votes.COUNT.search(text) for text in scope_text))
            if not valid:
                return False
    return True


def run_mode(extractor, docs):
    total, strata, filings = Counter(), defaultdict(Counter), {}
    methods = Counter()
    for row, review, content in docs:
        parser_error = None
        try:
            proposals, diagnostics = extractor(content)
        except (ValueError, RecursionError) as exc:
            proposals, diagnostics, parser_error = [], {}, type(exc).__name__
        counts, audit = document_metrics(content, review, proposals, parser_error is not None)
        if not group_spans_valid(content, proposals, review["proposals"]):
            failed = {p["proposal_number"] for p in proposals if any(
                proof["evidence_kind"] == "SEMANTIC_GROUP" for proof in p.get("evidence", []))}
            for emitted in audit:
                if emitted["number"] in failed and emitted["evidence_correct"]:
                    emitted["evidence_correct"] = False
                    counts["evidence_correct"] -= 1
            counts["documents_with_any_error"] = 1
        for proposal in proposals:
            methods.update(p["evidence_kind"] for p in proposal.get("evidence", []))
        total.update(counts)
        strata[row["stratum"]].update(counts)
        filings[row["id"]] = dict(**summarize(counts), layout=review["format"],
                                  stratum=row["stratum"], emitted=audit,
                                  review_reasons=dict(Counter(x["reason"] for x in diagnostics.get("review_queue", []))),
                                  parser_error=parser_error)
    return dict(pooled=summarize(total), by_stratum={k: summarize(v) for k, v in strata.items()},
                evidence_methods=dict(methods), by_filing=filings)


def main():
    for name in ("HYBRID_FREEZE.sha256", "HYBRID_INPUTS.sha256", "RC_FREEZE.sha256"):
        verify_hashes(HERE / name)
    for relative, expected in ARCHIVES.items():
        with (LOCAL_DATA / relative).open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Archive checksum mismatch: {relative}")
    path = LOCAL_DATA / "hybrid_holdout" / "manifest.json"
    rows = json.loads(path.read_text(encoding="utf-8"))
    gold = json.loads((HERE / "HYBRID_LABELS.json").read_text(encoding="utf-8"))
    prior = set((HERE / "HYBRID_EXCLUSIONS.txt").read_text(encoding="utf-8").splitlines())
    if (len(rows) != len(gold) or len({r["issuer"] for r in rows}) != len(rows)
            or {r["id"] for r in rows} != gold.keys()
            or any(not re.fullmatch(r"\d{10}-\d{2}-\d{6}", r["id"])
                   or r["id"].replace("-", "") in prior for r in rows)):
        raise ValueError("Benchmark inventory overlaps earlier inputs or cannot match gold")
    docs = [(r, gold[r["id"]], source(r, gold[r["id"]], path.parent)) for r in rows]
    result = dict(
        documents=len(docs), archive_hashes=len(ARCHIVES), document_hashes=len(rows),
        class_distribution=dict(Counter(p["outcome"] or "ABSTAIN" for g in gold.values() for p in g["proposals"])),
        known_publication_clocks=0, known_acceptance_clocks=0, local_receipts=len(rows),
        structural_version=STRUCTURAL_VERSION, hybrid_version=hybrid_votes.VERSION,
        structural=run_mode(structural_extract, docs), hybrid=run_mode(hybrid_votes.extract, docs))
    print(json.dumps(result, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()

"""Score frozen outputs against manually reviewed outcomes and evidence offsets."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path

from vote_extract import evaluate, read_excerpt, run

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]


def verify_hashes(checklist):
    for entry in checklist.read_text().splitlines():
        expected, name = entry.split(maxsplit=1)
        if hashlib.sha256((ROOT / name).read_bytes()).hexdigest() != expected:
            raise ValueError(f"Frozen file changed: {name}")


def measure(manifest, gold, report):
    rows = {r["id"]: r for r in json.loads(manifest.read_text())}
    outputs = report["examples"]
    metrics = evaluate(outputs, {key: row["expected"] for key, row in gold.items()})
    evidence_ok = []
    format_counts = {}
    for key, truth in gold.items():
        row, output = rows[key], outputs[key]
        for field in ("url", "issuer", "locator", "sha256", "kind"):
            if row[field] != truth[field]:
                raise ValueError(f"Source identity changed for {key}: {field}")
        for field in ("published_at", "accepted_at", "ingested_at"):
            if output[field] != row.get(field):
                raise ValueError(f"Clock changed for {key}: {field}")
        group = format_counts.setdefault(truth["format"], Counter())
        group["reviewed"] += 1
        group["expected_outcomes"] += truth["expected"] is not None
        group["extracted"] += output["status"] == "EXTRACTED"
        group["correct"] += truth["expected"] is not None and output.get("outcome") == truth["expected"]
        if output["status"] == "EXTRACTED":
            excerpt = read_excerpt(manifest.parent, row)
            evidence = output["evidence"]
            span = evidence["outcome_phrase_span"]
            evidence_ok.append(
                evidence["url"] == truth["url"] and evidence["locator"] == truth["locator"]
                and evidence["excerpt_sha256"] == truth["sha256"]
                and evidence["offset_unit"] == "unicode_codepoint"
                and evidence["span"] == [0, len(excerpt)] and 0 <= span[0] < span[1] <= len(excerpt)
                and span == truth["phrase_span"]
            )
    return dict(
        **metrics, coverage=metrics["extracted"]/metrics["reviewed"],
        abstention_rate=1-metrics["extracted"]/metrics["reviewed"],
        evidence_correct=sum(evidence_ok), evidence_evaluated=len(evidence_ok),
        evidence_accuracy=sum(evidence_ok)/len(evidence_ok) if evidence_ok else None,
        gold_distribution=dict(Counter(t["expected"] or "ABSTAIN" for t in gold.values())),
        abstention_reasons=dict(Counter(r["reason"] for r in outputs.values()
                                        if r["status"] == "ABSTAIN")),
        by_format={name: dict(counts) for name, counts in format_counts.items()},
        full_publication_clocks=sum(r.get("published_at") is not None for r in rows.values()),
        verified_acceptance_clocks=sum(r.get("accepted_at") is not None for r in rows.values()),
        local_receipts=len(rows),
        distinct_source_documents=len({r["url"] for r in rows.values()}),
        headline_classifier=report["headline_classifier"],
    )


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-classpath", required=True)
    args = parser.parse_args()
    for name in ("EXTRACTOR.sha256", "UNSEEN_INPUTS.sha256"):
        verify_hashes(HERE / name)
    manifest = ROOT / "research/data/event_content/unseen/manifest.json"
    gold = json.loads((HERE / "UNSEEN_LABELS.json").read_text())
    print(json.dumps(measure(manifest, gold, run(manifest, args.java_classpath)), indent=2, sort_keys=True))

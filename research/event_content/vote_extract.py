"""Offline extraction from operator-reviewed, single-proposal disclosure excerpts."""
import argparse
from datetime import datetime
import hashlib
import json
from pathlib import Path
import re
import subprocess
from urllib.parse import urlsplit

VERSION = "vote-outcome-v1"
VERBS = r"did not approve|voted to approve|voted to ratify|approved|ratified|rejected|defeated"
ACTIVE = re.compile(rf"(?P<verb>{VERBS})\s+(?P<subject>[^.!?;]+)\.?$", re.I)
PASSIVE = re.compile(
    rf"(?P<subject>(?:the|a)\s+[^.!?;]+?)\s+(?:was|were)\s+(?P<verb>{VERBS})"
    r"(?:\s+with\s+\d[\d,]*\s+votes?\b[^.!?;]*)?\.?$", re.I)
UNSAFE = re.compile(
    r"\b(?:preliminary|provisional|uncertified|pending|subject to|if|would|could|"
    r"recommend(?:s|ed|ation)?|proposed outcome|expected|unless|but|however|in principle|not final)\b", re.I)
EXTRA_RESULT = re.compile(rf"\b(?:{VERBS})\b", re.I)


def clock(value):
    if value is None:
        return None
    parsed = datetime.fromisoformat(value)
    if parsed.utcoffset() is None:
        raise ValueError("Timestamp requires an explicit UTC offset")
    return parsed


def read_excerpt(root, row):
    url = urlsplit(row["url"])
    market = row["market"]
    approved_host = {
        "US_SEC": {"www.sec.gov"},
        "NSE": {"www.nseindia.com", "nsearchives.nseindia.com"},
        "BSE": {"www.bseindia.com"},
    }
    if (url.scheme != "https" or url.username or url.password
            or url.hostname not in approved_host.get(market, set())):
        raise ValueError("Unreviewed source")
    if market == "US_SEC":
        cik = re.fullmatch(r"SEC_CIK:(\d{10})", row["issuer"])
        if (not cik or not url.path.startswith(f"/Archives/edgar/data/{int(cik[1])}/")
                or row["permission"] != "LOCAL_EXCERPT_REVIEW_ONLY"):
            raise ValueError("SEC registrant or scope mismatch")
    elif (not re.fullmatch(r"(?:NSE|BSE)_EQ\|IN[A-Z0-9]{10}", row["issuer"])
          or not row["issuer"].startswith(market+"_EQ|")
          or row["permission"] != "REVIEWED_LOCAL_EXCERPT_GRANT"):
        raise ValueError("India pilot requires a reviewed written grant and exchange mapping")
    if not all(row[k].strip() for k in ("id", "locator", "permission_evidence")):
        raise ValueError("Missing reviewed source evidence")
    receipt = clock(row["ingested_at"])
    published = clock(row.get("published_at"))
    accepted = clock(row.get("accepted_at"))
    if receipt is None or any(stamp and stamp > receipt for stamp in (published, accepted)):
        raise ValueError("Invalid receipt chronology")
    path = (root / row["file"]).resolve()
    if path.parent != root.resolve() or path.stat().st_size > 4096:
        raise ValueError("Expected a bounded local excerpt")
    with path.open("rb") as stream:
        raw = stream.read(4097)
    if len(raw) > 4096:
        raise ValueError("Expected a bounded local excerpt")
    if hashlib.sha256(raw).hexdigest() != row["sha256"]:
        raise ValueError("Excerpt checksum mismatch")
    return raw.decode("utf-8")


def extract(row, excerpt):
    """One optional outcome. Evidence offsets refer to the exact local UTF-8 text."""
    kind = "8-K:5.07" if row["market"] == "US_SEC" else "VOTING_RESULTS"
    if row["kind"] != kind:
        return {"status": "ABSTAIN", "reason": "SOURCE_SECTION_OUT_OF_SCOPE"}
    if UNSAFE.search(excerpt) or any(c in excerpt for c in "\r\n\x85\u2028\u2029"):
        return {"status": "ABSTAIN", "reason": "QUALIFIED_OR_MULTILINE"}
    match = ACTIVE.fullmatch(excerpt) or PASSIVE.fullmatch(excerpt)
    if not match or EXTRA_RESULT.search(match["subject"]):
        return {"status": "ABSTAIN", "reason": "NO_UNAMBIGUOUS_DECLARED_OUTCOME"}
    verb = match["verb"].lower()
    return {
        "status": "EXTRACTED",
        "event_type": "SHAREHOLDER_VOTE",
        "outcome": "REJECTED" if verb in ("did not approve", "rejected", "defeated") else "APPROVED",
        "materiality": "UNASSESSED",
        "polarity": "UNKNOWN",
        "evidence": {
            "url": row["url"], "locator": row["locator"], "excerpt_sha256": row["sha256"],
            "span": [0, len(excerpt)], "outcome_phrase_span": list(match.span("verb")),
            "offset_unit": "unicode_codepoint",
        },
    }


def run(manifest, classpath):
    rows = json.loads(manifest.read_text())
    outputs, classifier_inputs = {}, []
    for row in rows:
        if row["id"] in outputs:
            raise ValueError("Duplicate excerpt ID")
        excerpt = read_excerpt(manifest.parent, row)
        outputs[row["id"]] = dict(
            extract(row, excerpt), issuer=row["issuer"], published_at=row.get("published_at"),
            accepted_at=row.get("accepted_at"), ingested_at=row["ingested_at"],
        )
        classifier_inputs.append(json.dumps({"description": excerpt, "categories": []}))
    helper = Path(__file__).resolve().parents[1] / "us_fallback/DisclosureTopicAudit.java"
    baseline = subprocess.run(
        ["java", "-cp", classpath, str(helper)], input="\n".join(classifier_inputs),
        text=True, capture_output=True, check=True,
    )
    return dict(version=VERSION, headline_classifier=json.loads(baseline.stdout), examples=outputs)


def evaluate(outputs, labels):
    if outputs.keys() != labels.keys():
        raise ValueError("Extraction and review example IDs differ")
    extracted = sum(x["status"] == "EXTRACTED" for x in outputs.values())
    correct = sum(x.get("outcome") == labels[k] and labels[k] is not None
                  for k, x in outputs.items())
    positives = sum(v is not None for v in labels.values())
    return dict(reviewed=len(labels), expected_outcomes=positives, extracted=extracted,
                correct_outcomes=correct, false_or_wrong_outcomes=extracted-correct,
                correct_abstentions=sum(labels[k] is None and x["status"] == "ABSTAIN"
                                        for k, x in outputs.items()),
                precision=correct/extracted if extracted else None,
                recall=correct/positives if positives else None)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    parser.add_argument("--java-classpath", required=True)
    parser.add_argument("--review-labels", type=Path)
    args = parser.parse_args()
    results = run(args.manifest, args.java_classpath)
    if args.review_labels:
        labels = json.loads(args.review_labels.read_text())["examples"]
        results["review_metrics"] = evaluate(results["examples"], labels)
    print(json.dumps(results, indent=2, sort_keys=True))

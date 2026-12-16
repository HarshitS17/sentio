"""Extract declared proposal votes from reviewed, tab-separated filing excerpts."""
import argparse
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import unicodedata

from vote_extract import read_excerpt

VERSION = "declared-vote-tables-v1"
RESULT_HEADERS = {"vote result", "vote results", "voting result", "voting results",
                  "result", "outcome", "disposition"}
PROPOSAL_HEADERS = {"proposal", "proposal number", "proposal no", "proposal id",
                    "proposal title", "proposal description", "matter",
                    "resolution", "resolution number", "resolution title"}
OUTCOMES = {
    "approved": "APPROVED", "ratified": "APPROVED", "passed": "APPROVED",
    "not approved": "REJECTED", "rejected": "REJECTED", "defeated": "REJECTED",
    "did not pass": "REJECTED", "failed": "REJECTED", "not passed": "REJECTED",
}
QUALIFIED = re.compile(r"\b(?:preliminary|provisional|uncertified|pending|subject to|"
                       r"conditional|conditionally|if|unless|not final)\b", re.I)
NUMBERED = re.compile(r"^(?:proposal|resolution|item)\s+(?:no\s+)?(\d+[a-z]?)(?:\s+(.+))?$")


def normalize(text):
    text = unicodedata.normalize("NFKC", text).casefold()
    return " ".join(re.findall(r"[^\W_]+", text))


def proposal_keys(text):
    """Use an exact title and, where present, an explicit proposal number."""
    name = normalize(text)
    if match := NUMBERED.fullmatch(name):
        number, title = match.groups()
        return {("number", number)} | ({("title", title)} if title else set())
    if re.fullmatch(r"\d+[a-z]?", name):
        return {("number", name)}
    return {("title", name)} if name else set()


def match_proposal(labels, proposals):
    """All available identifiers must resolve to a single, consistent proposal."""
    candidates = set(proposals)
    matched_labels = []
    for cell in labels:
        for key in proposal_keys(cell["text"]):
            matches = {pid for pid, keys in proposals.items() if key in keys}
            # Every supplied key must agree with the reviewed roster.
            if not matches:
                return None
            candidates &= matches
            if cell not in matched_labels:
                matched_labels.append(cell)
    if len(candidates) != 1 or not matched_labels:
        return None
    return next(iter(candidates)), matched_labels


def cells(line, start):
    result = []
    for part in line.split("\t"):
        label = part.strip()
        offset = start + len(part) - len(part.lstrip())
        result.append({"text": label, "span": [offset, offset + len(label)]})
        start += len(part) + 1
    return result


def parse_table(excerpt, table, proposals):
    """Read one table with an optional immediately preceding heading."""
    lines = []
    offset = 0
    for line in excerpt.splitlines(keepends=True):
        value = line.rstrip("\r\n")
        if value.strip():
            lines.append(cells(value, offset))
        offset += len(line)

    if table.get("finality") != "FINAL" or QUALIFIED.search(excerpt):
        return [], "QUALIFIED_OR_UNREVIEWED_TABLE"
    if not lines:
        return [], "MALFORMED_TABLE"

    heading = lines.pop(0)[0] if len(lines[0]) == 1 else None
    if len(lines) < 2:
        return [], "MALFORMED_TABLE"
    headers = [normalize(cell["text"]) for cell in lines[0]]
    results = [i for i, header in enumerate(headers) if header in RESULT_HEADERS]
    identifiers = [i for i, header in enumerate(headers) if header in PROPOSAL_HEADERS]
    if not results:
        return [], "NO_DECLARED_RESULT_COLUMN"
    if len(results) != 1 or any(len(row) != len(headers) for row in lines[1:]):
        return [], "MALFORMED_TABLE"
    if not identifiers and (heading is None or len(lines) != 2):
        return [], "NO_PROPOSAL_ASSOCIATION"

    header = lines[0][results[0]]
    matches = []
    for row in lines[1:]:
        labels = [row[i] for i in identifiers] if identifiers else [heading]
        match = match_proposal(labels, proposals)
        if match is None:
            matches.append((None, None, None))
            continue
        pid, association = match
        cell = row[results[0]]
        outcome = OUTCOMES.get(" ".join(cell["text"].casefold().split()))
        evidence = {
            "url": table["url"], "locator": table["locator"], "excerpt_sha256": table["sha256"],
            "offset_unit": "unicode_codepoint", "result_span": cell["span"],
            "result_header_span": header["span"], "proposal_spans": [p["span"] for p in association],
            "accepted_at": table.get("accepted_at"), "published_at": table.get("published_at"),
            "ingested_at": table["ingested_at"],
        }
        matches.append((pid, outcome, evidence))
    return matches, None


def extract_document(root, document):
    roster = {}
    for proposal in document["proposals"]:
        pid = proposal["id"]
        keys = proposal_keys(proposal["label"])
        if proposal.get("number"):
            keys |= proposal_keys(proposal["number"])
        if pid in roster or not keys:
            raise ValueError("Duplicate or empty proposal identity")
        roster[pid] = keys
    candidates = {pid: [] for pid in roster}
    diagnostics = Counter()
    for table in document["tables"]:
        if any(table[field] != document[field] for field in ("url", "issuer")):
            raise ValueError("Table and filing identity mismatch")
        excerpt = read_excerpt(root, table)
        kind = "8-K:5.07" if table["market"] == "US_SEC" else "VOTING_RESULTS"
        if table["kind"] != kind:
            diagnostics["OUT_OF_SCOPE_SECTION"] += 1
            continue
        matches, reason = parse_table(excerpt, table, roster)
        if reason:
            diagnostics[reason] += 1
        for pid, outcome, evidence in matches:
            if pid is None:
                diagnostics["UNMATCHED_OR_AMBIGUOUS_ROW"] += 1
            else:
                candidates[pid].append((outcome, evidence))

    outputs = {}
    for pid, rows in candidates.items():
        if len(rows) == 1 and rows[0][0] is not None:
            outcome, evidence = rows[0]
            outputs[pid] = {"status": "EXTRACTED", "event_type": "SHAREHOLDER_VOTE",
                            "outcome": outcome, "evidence": evidence,
                            "materiality": "UNASSESSED", "polarity": "UNKNOWN"}
        else:
            if len(rows) > 1:
                reason = "MULTIPLE_MATCHED_ROWS"
            elif rows:
                reason = "UNRECOGNIZED_RESULT"
            else:
                reason = "NO_ELIGIBLE_MATCHED_ROW"
            outputs[pid] = {"status": "ABSTAIN", "reason": reason}
    return outputs, dict(diagnostics)


def run(manifest):
    raw = manifest.read_bytes()
    docs = json.loads(raw)
    outputs, diagnostics = {}, {}
    for doc in docs:
        if doc["id"] in outputs:
            raise ValueError("Duplicate filing ID")
        outputs[doc["id"]], diagnostics[doc["id"]] = extract_document(manifest.parent, doc)
    return {"version": VERSION, "manifest_sha256": hashlib.sha256(raw).hexdigest(),
            "filings": outputs, "diagnostics": diagnostics}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("manifest", type=Path)
    args = parser.parse_args()
    print(json.dumps(run(args.manifest), indent=2, sort_keys=True))

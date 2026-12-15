"""Versioned retrospective SEC metadata classifier. No network or price inputs."""
import argparse
import hashlib
import json
import re
import subprocess
from bisect import bisect_left
from collections import Counter
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

VERSION = "sec-items-v1"
ISSUERS = {"AAPL": "0000320193", "IBM": "0000051143", "MSFT": "0000789019"}
# Second label is the existing FinancialEventClassifier.Category crosswalk.
# Do not map compensation to an executive departure or 8.01 to a specific action.
TOPICS = {"2.02": ("OPERATING_RESULTS", "EARNINGS_RESULTS"),
          "5.02": ("OFFICER_DIRECTOR_OR_COMPENSATION", "OTHER"),
          "5.03": ("GOVERNING_DOCUMENTS_OR_FISCAL_YEAR", "OTHER"),
          "5.07": ("SHAREHOLDER_VOTE", "OTHER"), "8.01": ("OTHER_DISCLOSURE", "OTHER")}
FIELDS = ("form", "filingDate", "acceptanceDateTime", "accessionNumber", "items")


def classify(form, items):
    if form not in {"8-K", "10-K", "10-Q"}:
        raise ValueError("Unsupported original filing form")
    if not isinstance(items, str):
        raise ValueError("Invalid SEC items field")
    codes = sorted({s.strip() for s in items.split(",")}) if items.strip() else []
    if any(not re.fullmatch(r"[1-9]\.\d{2}", s) for s in codes):
        raise ValueError("Malformed item code")
    if form != "8-K" and codes:
        raise ValueError("Unexpected items on periodic report")
    labels = [dict(item=c, topic=TOPICS[c][0], category=TOPICS[c][1])
              for c in codes if c in TOPICS]
    return dict(items=codes, labels=labels, exhibit_or_statements="9.01" in codes,
                unknown_items=[c for c in codes if c not in TOPICS and c != "9.01"],
                relevance="DIRECT_REGISTRANT", materiality="UNASSESSED",
                polarity="UNKNOWN", periodic=form != "8-K", missing_items=form == "8-K" and not codes)


def read_document(path):
    raw = path.read_bytes()
    return json.loads(raw), hashlib.sha256(raw).hexdigest()


def filings(directory, symbol, start, end, root=None):
    cik = ISSUERS[symbol]
    root = root or directory / f"CIK{cik}.json"
    doc, digest = read_document(root)
    if str(doc["cik"]).zfill(10) != cik or symbol not in doc["tickers"]:
        raise ValueError("Issuer identity mismatch")
    hashes = {root.name: digest}
    recent = doc["filings"]["recent"]
    blocks = [recent]
    low, high = min(recent["filingDate"]), max(recent["filingDate"])
    for shard in doc["filings"]["files"]:
        lo, hi = shard["filingFrom"], shard["filingTo"]
        low, high = min(low, lo), max(high, hi)
        if hi < start or lo > end:
            continue
        name = shard["name"]
        if not re.fullmatch(rf"CIK{cik}-submissions-\d+\.json", name):
            raise ValueError("Wrong issuer or unsafe archive name")
        block, hashes[name] = read_document(directory / name)
        dates = block["filingDate"]
        if (len(dates), min(dates), max(dates)) != (shard["filingCount"], lo, hi):
            raise ValueError("Incomplete historical shard")
        blocks.append(block)
    if low > start or high < end:
        raise ValueError("Requested window outside declared history")
    out = {}
    for block in blocks:
        arrays = [block[k] for k in FIELDS]
        if not all(isinstance(a, list) and len(a) == len(arrays[0]) for a in arrays):
            raise ValueError("Ragged SEC parallel arrays")
        for form, filed, accepted, accession, items in zip(*arrays):
            if form not in {"8-K", "10-K", "10-Q"} or not start <= filed <= end:
                continue
            add_filing(out, cik, form, filed, accepted, accession, items)
    return list(out.values()), hashes


def add_filing(out, cik, form, filed, accepted, accession, items):
    if not re.fullmatch(r"\d{10}-\d{2}-\d{6}", accession):
        raise ValueError("Malformed accession")
    stamp = datetime.fromisoformat(accepted.replace("Z", "+00:00"))
    if stamp.tzinfo is None:
        raise ValueError("Acceptance must have an offset")
    ready = max(stamp.astimezone(timezone.utc).date(), date.fromisoformat(filed)) + timedelta(days=2)
    row = dict(cik=cik, accession=accession, form=form, filed=filed, accepted=accepted,
               ready=ready.isoformat(), **classify(form, items))
    if accession in out and out[accession] != row:
        raise ValueError("Conflicting accession")
    out[accession] = row


def align(rows, sessions):
    result = {}
    for row in rows:
        i = bisect_left(sessions, row["ready"])
        if i < len(sessions):
            result.setdefault(sessions[i], []).append(row)
    return result


def audit(path, java_classpath=None):
    rows, hashes = filings(path.parent, "AAPL", "2016-01-01", "2017-11-09", path)
    if hashes[path.name] != "303b9b9a5b32474c109f1760e5035185f7aee83f526b597d6ef276b89eed535a":
        raise ValueError("Expected the f674152 SEC snapshot")
    currents = [r for r in rows if not r["periodic"]]
    report = dict(version=VERSION, mode="RETROSPECTIVE_METADATA_ONLY", cik=ISSUERS["AAPL"],
                filing_date_window=["2016-01-01", "2017-11-09"], sha256=hashes,
                forms=dict(Counter(r["form"] for r in rows)),
                items=dict(Counter(c for r in currents for c in r["items"])),
                combinations=dict(Counter(",".join(r["items"]) for r in currents)),
                distinct_8k=len(currents), typed_filings=sum(bool(r["labels"]) for r in currents),
                exhibit_only=sum(r["items"] == ["9.01"] for r in currents),
                unknown_item_codes=dict(Counter(c for r in currents for c in r["unknown_items"])),
                unknown_polarity=sum(r["polarity"] == "UNKNOWN" for r in rows),
                unassessed_materiality=sum(r["materiality"] == "UNASSESSED" for r in rows))

    if java_classpath:
        recent = read_document(path)[0]["filings"]["recent"]
        descriptions = dict(zip(recent["accessionNumber"], recent["primaryDocDescription"], strict=True))
        feed = [json.dumps(dict(description=descriptions[r["accession"]],
                                categories=[x["category"] for x in r["labels"]])) for r in rows]
        helper = Path(__file__).with_name("DisclosureTopicAudit.java")
        proc = subprocess.run(["java", "-cp", java_classpath, str(helper)],
                              input="\n".join(feed), text=True, check=True, capture_output=True)
        report["description_comparison"] = json.loads(proc.stdout)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("snapshot", type=Path)
    parser.add_argument("--java-classpath", help="Run the existing Sentio title classifier on actual descriptions")
    args = parser.parse_args()
    print(json.dumps(audit(args.snapshot, args.java_classpath), indent=2, sort_keys=True))

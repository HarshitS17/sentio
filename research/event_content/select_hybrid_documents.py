"""Select a fresh, offline hybrid extraction challenge set from authorized shards."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re

from lxml import html

from score_vote_review import HERE, verify_hashes
from select_rc_documents import DATA, REVISION, SHARDS, START, STOP, candidates
from vote_documents import ARCHIVE_CARD

QUOTAS = {"inline": 3, "grouped": 3, "tally": 1, "control": 1}
GROUPED = re.compile(
    r"\b(?:all|each) (?:of )?(?:the )?(?:proposals|matters|items|resolutions)\b.{0,140}"
    r"\b(?:were|was) (?:approved|passed|rejected|adopted)\b", re.I)
INLINE = re.compile(
    r"\((?:1|i)\)\s+(?:approved|elected|re-elected|ratified|rejected).{1,600}"
    r"\((?:2|ii)\)\s+(?:approved|elected|re-elected|ratified|rejected)", re.I)


def voting_content(raw):
    tree = html.fromstring(raw, parser=html.HTMLParser(encoding="utf-8"))
    for node in tree.xpath('//script|//style|//*[local-name()="hidden"]'):
        node.drop_tree()
    compact = " ".join(" ".join(tree.itertext()).split())
    match = START.search(compact)
    return STOP.split(compact[match.end():], maxsplit=1)[0] if match else ""


def stratum(content, bucket):
    if bucket == "control":
        return bucket
    section = voting_content(content)
    if GROUPED.search(section):
        return "grouped"
    if INLINE.search(section):
        return "inline"
    if bucket == "tally":
        return bucket
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DATA / "hybrid_holdout")
    args = parser.parse_args()
    verify_hashes(HERE / "HYBRID_FREEZE.sha256")
    prior = set((HERE / "HYBRID_EXCLUSIONS.txt").read_text(encoding="utf-8").splitlines())
    pool = []
    for relative, member, expected in SHARDS:
        path = DATA / relative
        with path.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Archive checksum mismatch: {path}")
        for _, bucket, row, company, filename in candidates(path, prior):
            raw = row["content"].encode("utf-8")
            if not (category := stratum(raw, bucket)):
                continue
            accession = row["metadata_accession-number"]
            token = accession.replace("-", "")
            cik = company["cik"]
            origin = f"https://www.sec.gov/Archives/edgar/data/{int(cik)}/{token}/{filename}"
            rank = hashlib.sha256(("sentio-hybrid-v1:" + accession).encode()).hexdigest()
            pool.append((rank, raw, dict(
                id=accession, shard=relative, issuer=f"SEC_CIK:{cik}", company=company["conformed-name"],
                url=origin, sha256=hashlib.sha256(raw).hexdigest(), bytes=len(raw),
                permission_evidence=ARCHIVE_CARD,
                acquisition_url=f"{ARCHIVE_CARD}/resolve/{REVISION}/8-K/{member}",
                published_at=None, accepted_at=None, filed=row["metadata_filing-date"],
                file=accession + ".html", stratum=category)))
    selection = []
    counts = Counter()
    issuers, accessions = set(), set()
    order = {category: i for i, category in enumerate(QUOTAS)}
    for _, raw, row in sorted(pool, key=lambda entry: (order[entry[2]["stratum"]], entry[0])):
        category = row["stratum"]
        if counts[category] >= QUOTAS[category] or row["issuer"] in issuers or row["id"] in accessions:
            continue
        counts[category] += 1
        issuers.add(row["issuer"])
        accessions.add(row["id"])
        selection.append((raw, row))
    args.output.mkdir(exist_ok=False)
    manifest = []
    for raw, row in selection:
        (args.output / row["file"]).write_bytes(raw)
        row["ingested_at"] = datetime.now(timezone.utc).isoformat()
        manifest.append(row)
        print(row["stratum"], row["company"], row["id"])
    (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True)+"\n", encoding="utf-8")
    print("Selected", dict(counts), "of targeted", QUOTAS)


if __name__ == "__main__":
    main()

"""Select the release candidate challenge panel from the two local licensed shards."""
import argparse
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re

from lxml import html
import pyarrow.parquet as pq

from score_vote_review import HERE, ROOT, verify_hashes
from vote_documents import ARCHIVE_CARD

DATA = ROOT / "research/data/event_content"
REVISION = "43de32c4c3cd4a56c26757345a4ec6db04fccda0"
SHARDS = (
    ("full_documents_archive/8k.parquet", "067d1872-27a9-4fc4-b39d-121486ff1be0-102.parquet",
     "ff0f407414226fbf42951c20a30963c9755b475659e557443308ee3ad8717569"),
    ("declared_cells_archive/23.parquet", "5e1921b3-b856-404b-91b6-daa07f692021-23.parquet",
     "423035bd74c590d0b3213bc5323366747227f008c94d0821f5214de13e9c0835"),
)
QUOTAS = {"rejection": 3, "other_declaration": 3, "tally": 3, "uncertain_or_frequency": 1, "control": 2}
FIELDS = ("content", "metadata_accession-number", "metadata_filing-date", "metadata_documents", "metadata_filer")
START = re.compile(r"\bitem\s*5\.07\s*\.?\s*submission\s+of\s+matter", re.I)
STOP = re.compile(r"\bitem\s*[6-9]\.\d\d\b|\bsignatures?\b", re.I)
REJECTION = re.compile(r"\b(?:not approved|rejected|did not pass|failed to receive|defeated)\b", re.I)
DECLARED = re.compile(
    r"\b(?:was|were)\s+(?:approved|ratified|elected|adopted)|\b(?:shareholders|stockholders)"
    r"\s+(?:approved|ratified|elected)|\b(?:matter|proposal)s?\s+(?:passed|approved)\b", re.I)
TALLY = re.compile(r"\b(?:votes? for|for against|for withheld|broker non.votes?)\b", re.I)
AMBIGUOUS = re.compile(r"\b(?:preliminary voting|estimat(?:ed|es of) voting|uncertified|"
                       r"frequency of (?:future )?advisory|one year two years three years)\b", re.I)


def classify(raw):
    tree = html.fromstring(raw)
    for node in tree.xpath('//script|//style|//*[local-name()="hidden"]'):
        node.drop_tree()
    text = " ".join(" ".join(tree.itertext()).split())
    match = START.search(text)
    if not match:
        if re.search(r"\b5\.07\b|submission of matters to a vote", text, re.I):
            return None
        return "control"
    section = STOP.split(text[match.end():], maxsplit=1)[0]
    if AMBIGUOUS.search(section):
        return "uncertain_or_frequency"
    if REJECTION.search(section):
        return "rejection"
    if DECLARED.search(section):
        return "other_declaration"
    if TALLY.search(section):
        return "tally"
    return None


def candidates(path, prior):
    for batch in pq.ParquetFile(path).iter_batches(batch_size=192, columns=FIELDS):
        for entry in batch.to_pylist():
            accession = entry["metadata_accession-number"]
            if not accession or not re.fullmatch(r"\d{10}-\d{2}-\d{6}", accession):
                continue
            token = accession.replace("-", "")
            if token in prior:
                continue
            content = entry["content"] or ""
            if (not re.search(r"<html\b", content[:8192], re.I)
                    or not content.rstrip().lower().endswith("</html>")):
                continue
            raw = content.encode("utf-8")
            if len(raw) > 2_000_000:
                continue
            documents = json.loads(entry["metadata_documents"])
            if (not documents or documents[0]["type"] != "8-K"
                    or documents[0]["secsgml_size_bytes"] != len(raw)):
                continue
            metadata = json.loads(entry["metadata_filer"])
            if not isinstance(metadata, dict) or "company-data" not in metadata:
                continue
            company = metadata["company-data"]
            if bucket := classify(raw):
                rank = hashlib.sha256(("sentio-doc-rc1:" + accession).encode()).hexdigest()
                yield rank, bucket, entry, company, documents[0]["filename"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=DATA / "rc_holdout")
    args = parser.parse_args()
    verify_hashes(HERE / "RC_FREEZE.sha256")
    prior = set((HERE / "RC_EXCLUSIONS.txt").read_text(encoding="utf-8").splitlines())
    selection = []
    issuers = set()
    for relative, member, expected in SHARDS:
        path = DATA / relative
        with path.open("rb") as stream:
            if hashlib.file_digest(stream, "sha256").hexdigest() != expected:
                raise ValueError(f"Archive checksum mismatch: {path}")
        buckets = Counter()
        for _, bucket, row, company, filename in sorted(candidates(path, prior), key=lambda x: x[0]):
            cik = company["cik"]
            accession = row["metadata_accession-number"]
            token = accession.replace("-", "")
            if buckets[bucket] >= QUOTAS[bucket] or cik in issuers or token in prior:
                continue
            buckets[bucket] += 1
            issuers.add(cik)
            prior.add(token)
            origin = f"https://www.sec.gov/Archives/edgar/data/{int(cik)}/{token}/{filename}"
            raw = row["content"].encode("utf-8")
            selection.append((raw, dict(
                id=accession, shard=relative, issuer=f"SEC_CIK:{cik}", company=company["conformed-name"],
                url=origin, sha256=hashlib.sha256(raw).hexdigest(), bytes=len(raw),
                permission_evidence=ARCHIVE_CARD,
                acquisition_url=f"{ARCHIVE_CARD}/resolve/{REVISION}/8-K/{member}",
                published_at=None, accepted_at=None, filed=row["metadata_filing-date"],
                file=f"{accession}.html", stratum=bucket)))
        if buckets != QUOTAS:
            raise ValueError(f"Unavailable stratum: {relative}: {buckets}")
    output = args.output
    output.mkdir(exist_ok=False)
    manifest = []
    for raw, row in selection:
        (output / row["file"]).write_bytes(raw)
        row["ingested_at"] = datetime.now(timezone.utc).isoformat()
        manifest.append(row)
    (output / "manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True)+"\n", encoding="utf-8")
    for index, row in enumerate(manifest, 1):
        print(index, row["stratum"], row["company"], row["id"])


if __name__ == "__main__":
    main()

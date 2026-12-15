"""Read Ian D. Gow's CC BY 4.0 dated SEC submissions reference. Metadata only."""
from datetime import date
import hashlib
from collections import Counter

from sec_items import ISSUERS, add_filing

RELEASE = "https://github.com/iangow/sec_submissions_data/releases/tag/2026-09-30"
SHA = "f2e3c041cb8eb2cb4b251e11eae25f61b5e18fab0bef34544b912611c0fd219e"
FORMS = ("8-K", "10-K", "10-Q")


def load(path, start, end):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != SHA:
            raise ValueError("Expected the September 30 curated filings.parquet checksum")
    import pyarrow as pa
    import pyarrow.dataset as ds
    table = ds.dataset(path, format="parquet")
    cik_type = table.schema.field("cik").type
    ids = [int(c) if pa.types.is_integer(cik_type) else c for c in ISSUERS.values()]
    where = (ds.field("cik").isin(ids) & ds.field("form").isin(FORMS)
             & (ds.field("filingDate") >= date.fromisoformat(start))
             & (ds.field("filingDate") <= date.fromisoformat(end)))
    columns = ["cik", "form", "filingDate", "acceptanceDateTime", "accessionNumber",
               "items", "timestamp_provenance"]
    rows = table.to_table(columns=columns, filter=where).to_pylist()
    results = {c:{} for c in ISSUERS.values()}
    clocks = Counter()
    for r in rows:
        basis = r["timestamp_provenance"]
        if basis not in SUPPORTED:
            raise ValueError(f"Unverified acceptance basis {basis!r} for {r['accessionNumber']}")
        clocks[basis] += 1
        cik = str(r["cik"]).zfill(10)
        add_filing(results[cik], cik, r["form"], r["filingDate"].isoformat(),
                   r["acceptanceDateTime"].isoformat(), r["accessionNumber"], r["items"] or "")
    return {s:list(results[c].values()) for s,c in ISSUERS.items()}, {
        "release": RELEASE, "author": "Ian D. Gow", "license": "CC BY 4.0",
        "filings_sha256": SHA, "accepted_clock_provenance": dict(clocks)}


# Positive allowlist. Unknown, unresolved and file-inferred clocks fail closed.
SUPPORTED = {"sgml", "submission_override", "snapshot_pair", "cross_cik_pair",
             "duplicate_accession_override", "live_pair", "trusted_snapshot_eastern"}

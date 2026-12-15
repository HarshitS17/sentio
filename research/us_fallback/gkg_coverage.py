#!/usr/bin/env python3
"""Audit GDELT 1.0 daily GKG OR GDELT 2.1 15-min GKG organization candidates.

Metadata-only, offline, read-only. These are NOT issuer-validated article labels;
no prediction model is trained. No historic Sentio ingestion time is asserted.
"""
from __future__ import annotations

import argparse
import csv
import io
import json
import hashlib
from collections import Counter
from pathlib import Path
from urllib.parse import urlsplit
from zipfile import ZipFile

# Exact, deliberately high-precision organization candidates (not final labels).
ENTITY_TERMS = {
    "AAPL": {"apple inc", "apple computer", "apple incorporated"},
    "MSFT": {"microsoft", "microsoft corporation", "microsoft corp"},
}
MAX_SAMPLE = 12


def _urls(row: list[str], source_format: str) -> tuple[str, list[str], list[str]]:
    if source_format == "gkg1-daily":
        if len(row) < 11 or not len(row[0]) == 8 or not row[0].isdigit():
            raise ValueError("Invalid GKG 1.0 daily record")
        # 1.0 daily rows group many URLs into one same-nameset record.
        names = row[6]
        urls = [u.strip() for u in row[10].split("<UDIV>")]
        return row[0], names.split(";"), urls
    if source_format == "gkg2-15min":
        if len(row) < 16 or not len(row[1]) == 14 or not row[1].isdigit():
            raise ValueError("Invalid GKG 2.1 record")
        if row[2] != "1":  # only open-web URLs
            return row[1][:8], [], []
        return row[1][:8], row[13].split(";"), [row[4]]
    raise ValueError("Unrecognized format")


def candidates_from_zip(path: Path, issuer: str, source_format: str = "gkg1-daily",
                        expected_sha256: str | None = None) -> dict:
    """Scan zip members as streams; select metadata for manual review only."""
    if issuer not in ENTITY_TERMS:
        raise ValueError("Only AAPL and MSFT reviewed candidate dictionaries are supported")
    if source_format not in ("gkg1-daily", "gkg2-15min"):
        raise ValueError("Choose gkg1-daily or gkg2-15min explicitly")
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            digest.update(chunk)
    actual_sha256 = digest.hexdigest()
    if expected_sha256 and actual_sha256.lower() != expected_sha256.lower():
        raise ValueError("GKG archive SHA-256 does not match pinned evidence")
    totals = Counter()
    seen_urls = set()
    sample = []
    dates = Counter()
    publishers = Counter()
    archive_parts = 0
    with ZipFile(path) as archive:
        for member in archive.infolist():
            if member.is_dir() or not member.filename.endswith(".csv"):
                continue
            archive_parts += 1
            with archive.open(member) as binary:
                text = io.TextIOWrapper(binary, encoding="utf-8", errors="replace", newline="")
                for row in csv.reader(text, delimiter="\t"):
                    totals["all_rows"] += 1
                    try:
                        day, org_list, urls = _urls(row, source_format)
                    except ValueError:
                        totals["malformed_rows"] += 1
                        continue
                    names = {value.strip().lower() for value in org_list if value.strip()}
                    if not ENTITY_TERMS[issuer].intersection(names):
                        continue
                    # One 1.0 nameset may aggregate multiple URLs and tones.
                    totals["issuer_org_candidate_rows"] += 1
                    for url in urls:
                        if not url.startswith(("https://", "http://")):
                            continue
                        if url in seen_urls:
                            totals["duplicate_candidate_urls"] += 1
                            continue
                        seen_urls.add(url)
                        dates[day] += 1
                        domain = urlsplit(url).hostname or "unknown"
                        publishers[domain] += 1
                        if len(sample) < MAX_SAMPLE:
                            sample.append({"gkg_day_utc": day, "url": url,
                                           "publisher_domain": domain,
                                           "requires_human_relevance_review": True})
    if archive_parts == 0:
        raise ValueError("Archive contains no .csv members")
    return {"audit_type": "GKG_ORGANIZATION_CANDIDATES_ONLY",
            "source_format": source_format, "source_archive": str(path),
            "source_archive_sha256": actual_sha256, "issuer": issuer,
            "counts": dict(totals), "distinct_candidate_urls": len(seen_urls),
            "candidate_days": len(dates),
            "candidates_per_day": dict(sorted(dates.items())),
            "top_publishers": publishers.most_common(15),
            "candidate_review_sample": sample,
            "forecast_eligible": False,
            "limitations": [
                "Issuer org-name co-mentions can be incidental. Human-reviewed relevance labels are required.",
                "GKG 1.0 daily rows group namesets and multiple URLs; their TONE is not issuer-specific.",
                "GKG 1.0 gives day-level news metadata, not reliable publisher or Sentio ingestion instants.",
                "GKG 2.1 batch time is only a provider observation proxy, not proven Sentio ingestion.",
                "GDELT source metadata use requires GDELT Project citation/link. Linked article text retains publisher rights.",
            ]}


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--zip", required=True, type=Path)
    p.add_argument("--format", required=True, choices=["gkg1-daily", "gkg2-15min"])
    p.add_argument("--issuer", choices=["AAPL", "MSFT"], default="AAPL")
    p.add_argument("--out", required=True, type=Path)
    p.add_argument("--expected-archive-sha256", default=None)
    args = p.parse_args()
    result = candidates_from_zip(args.zip, args.issuer, args.format, args.expected_archive_sha256)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print("GKG candidates only:", result["counts"].get("all_rows", 0), "rows;",
          result["distinct_candidate_urls"], "unique URLs,",
          result["candidate_days"], "days; NOT forecast eligible")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

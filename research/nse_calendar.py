"""Build and verify a complete NSE CM session ledger from reviewed source evidence.

The event list is manually reviewed. Source hashes make the review reproducible;
they do not prove that an exchange never issued a later amendment.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
from datetime import date, timedelta
from pathlib import Path
from urllib.parse import urlparse

OFFICIAL_HOSTS = {"nseindia.com", "www.nseindia.com", "nsearchives.nseindia.com",
                  "archives.nseindia.com"}
STATUSES = {"REGULAR", "CLOSED", "SPECIAL", "SPECIAL_PENDING"}


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def _source_files(spec: dict, base: Path) -> dict:
    sources = spec.get("sources")
    if not isinstance(sources, dict) or not sources:
        raise ValueError("Calendar requires source evidence")
    checked = {}
    for name, source in sources.items():
        path = (base / source["file"]).resolve()
        if digest(path) != source.get("sha256"):
            raise ValueError(f"Calendar source hash mismatch: {name}")
        if spec["dataset_kind"] == "REAL":
            url = urlparse(source["url"])
            if url.scheme != "https" or url.hostname not in OFFICIAL_HOSTS:
                raise ValueError("Real calendar source must be an official NSE URL")
        checked[name] = {"url": source["url"], "file": str(path), "sha256": source["sha256"]}
    return checked


def _ledger(spec: dict, sources: dict) -> list[tuple[str, str, str]]:
    start, end = date.fromisoformat(spec["start_date"]), date.fromisoformat(spec["end_date"])
    rule_source = spec.get("weekday_rule_source")
    if rule_source not in sources:
        raise ValueError("Weekday session rule needs source evidence")
    events = {}
    for event in spec.get("events", []):
        day = date.fromisoformat(event["date"])
        if not start <= day <= end or day in events:
            raise ValueError("Duplicate or out-of-range calendar event")
        if event["status"] not in ("CLOSED", "SPECIAL", "SPECIAL_PENDING"):
            raise ValueError("Invalid calendar event status")
        if event.get("source_id") not in sources:
            raise ValueError("Calendar event lacks source evidence")
        events[day] = event
    rows = []
    day = start
    while day <= end:
        event = events.get(day)
        rows.append((day.isoformat(), event["status"] if event else
                     ("REGULAR" if day.weekday() < 5 else "CLOSED"),
                     event["source_id"] if event else rule_source))
        day += timedelta(days=1)
    return rows


def build(spec_path: Path, output_dir: Path) -> dict:
    spec = json.loads(spec_path.read_text())
    if spec.get("segment") != "NSE_CM" or spec.get("dataset_kind") not in ("REAL", "SYNTHETIC"):
        raise ValueError("Calendar segment or dataset kind invalid")
    start, end = date.fromisoformat(spec["start_date"]), date.fromisoformat(spec["end_date"])
    reviewed = date.fromisoformat(spec["reviewed_through"])
    if start > end or end > reviewed or (spec["dataset_kind"] == "REAL" and end > date.today()):
        raise ValueError("Calendar coverage is unsupported or not yet reviewed")
    sources = _source_files(spec, spec_path.parent)
    rows = _ledger(spec, sources)
    output_dir.mkdir(parents=True, exist_ok=True)
    calendar_path = output_dir / "calendar.csv"
    with calendar_path.open("w", newline="") as stream:
        writer = csv.writer(stream)
        writer.writerow(("date", "status", "source_id"))
        writer.writerows(rows)
    manifest = {"segment": "NSE_CM", "dataset_kind": spec["dataset_kind"],
                "start_date": str(start), "end_date": str(end),
                "reviewed_through": str(reviewed), "calendar_file": "calendar.csv",
                "calendar_sha256": digest(calendar_path), "spec_file": str(spec_path.resolve()),
                "spec_sha256": digest(spec_path),
                "sources": sources}
    (output_dir / "calendar_manifest.json").write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")
    return manifest


def verify(manifest_path: Path, dataset_kind: str) -> Path:
    manifest = json.loads(manifest_path.read_text())
    if manifest.get("segment") != "NSE_CM" or manifest.get("dataset_kind") != dataset_kind:
        raise ValueError("Calendar segment or kind disagrees with dataset")
    start, end = date.fromisoformat(manifest["start_date"]), date.fromisoformat(manifest["end_date"])
    if end > date.fromisoformat(manifest["reviewed_through"]) or start > end:
        raise ValueError("Calendar review does not cover the requested range")
    if dataset_kind == "REAL" and end > date.today():
        raise ValueError("Real calendar includes future, unobserved dates")
    path = (manifest_path.parent / manifest["calendar_file"]).resolve()
    spec_path = Path(manifest["spec_file"])
    if digest(spec_path) != manifest["spec_sha256"]:
        raise ValueError("Calendar source specification changed")
    spec = json.loads(spec_path.read_text())
    if spec.get("segment") != manifest["segment"] or spec.get("dataset_kind") != dataset_kind:
        raise ValueError("Calendar specification disagrees with manifest")
    if digest(path) != manifest["calendar_sha256"]:
        raise ValueError("Calendar ledger hash mismatch")
    for source in manifest["sources"].values():
        if digest(Path(source["file"])) != source["sha256"]:
            raise ValueError("Calendar source evidence changed")
        if dataset_kind == "REAL":
            url = urlparse(source["url"])
            if url.scheme != "https" or url.hostname not in OFFICIAL_HOSTS:
                raise ValueError("Unverified calendar source domain")
    with path.open(newline="") as stream:
        rows = list(csv.DictReader(stream))
    if len(rows) != (end - start).days + 1:
        raise ValueError("Calendar ledger is incomplete")
    for offset, row in enumerate(rows):
        if row["date"] != str(start + timedelta(days=offset)) or row["status"] not in STATUSES:
            raise ValueError("Calendar ledger has a gap or invalid status")
        if row.get("source_id") not in manifest["sources"]:
            raise ValueError("Calendar row lacks source evidence")
    expected = _ledger(spec, manifest["sources"])
    if [(row["date"], row["status"], row["source_id"]) for row in rows] != expected:
        raise ValueError("Calendar ledger disagrees with reviewed events")
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--spec", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    print(json.dumps(build(args.spec, args.output), sort_keys=True))

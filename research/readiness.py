"""Fail-closed evidence check before real six-model research evaluation."""
from __future__ import annotations

import hashlib
import json
from datetime import date, datetime, timezone
from pathlib import Path
from urllib.parse import urlparse

LEVELS = ("BLOCKED", "INTEGRITY_ONLY", "RETROSPECTIVE_EXPLORATORY", "POINT_IN_TIME_ELIGIBLE")
REQUIRED_CLOCKS = {
    "bars": ("available_at", "first_ingested_at", "adjustment_version_at", "adjustment_ingested_at"),
    "news": ("published_at", "provider_available_at", "first_ingested_at",
             "content_available_at", "content_ingested_at", "sentiment_computed_at",
             "sentiment_available_at", "sentiment_ingested_at"),
}


def _time(value: str) -> datetime:
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if parsed.tzinfo is None:
        raise ValueError("timestamp has no timezone")
    return parsed.astimezone(timezone.utc)


def assess(manifest: dict, paths: dict[str, Path], bars: list[dict], news: list[dict],
           sessions: set[date]) -> dict:
    """Check frozen inputs and reviewed evidence; declarations alone never create PIT history."""
    reasons: list[str] = []
    evidence = manifest.get("readiness_evidence") or {}
    hashes = evidence.get("input_sha256") or {}
    review_file = evidence.get("review_record")
    review_hash = evidence.get("review_record_sha256")
    if not review_file or not review_hash:
        reasons.append("immutable human review record is missing")
    else:
        review_path = (paths["bars"].parent / review_file).resolve()
        if not review_path.is_file() or hashlib.sha256(review_path.read_bytes()).hexdigest() != review_hash:
            reasons.append("human review record hash mismatch")
        else:
            try:
                review = json.loads(review_path.read_text())
                for topic in ("calendar", "issuer", "adjustment", "availability",
                              "source_revisions", "rights"):
                    item = review[topic]
                    url = urlparse(item["evidence_url"])
                    if url.scheme != "https" or not url.netloc or not item["finding"].strip():
                        raise ValueError(topic)
            except (KeyError, TypeError, ValueError, json.JSONDecodeError):
                reasons.append("human review record lacks cited findings")
    for name in ("bars", "news", "calendar"):
        path = paths.get(name)
        if not path or hashes.get(name) != hashlib.sha256(path.read_bytes()).hexdigest():
            reasons.append(f"{name}: missing or mismatched frozen input hash")
    sources = manifest.get("sources") or {}
    for name, policy in sources.items():
        if not policy.get("source_url") or not policy.get("rights_attestation"):
            reasons.append(f"{name}: provenance or rights attestation missing")
        if policy.get("license_status") != "VERIFIED_FOR_RESEARCH" or not {"read", "train", "evaluate"}.issubset(
                policy.get("permitted_operations", [])):
            reasons.append(f"{name}: research use is not permitted")
    if reasons:
        return {"classification": "BLOCKED", "reasons": reasons}

    if not bars or not news:
        reasons.append("joint price and news records are absent")
    if not evidence.get("calendar_reviewed") or not sessions:
        reasons.append("trading calendar has no reviewed evidence")
    for row in bars:
        try:
            if date.fromisoformat(row["session_date"]) not in sessions:
                reasons.append("price bar outside reviewed trading sessions")
                break
        except (KeyError, ValueError):
            reasons.append("invalid price session date")
            break
    if reasons:
        return {"classification": "INTEGRITY_ONLY", "reasons": reasons}

    if not evidence.get("issuer_match_reviewed") or any(
            row.get("match_quality") not in ("COMPANY_NAME", "MANUAL_REVIEW") for row in news):
        reasons.append("issuer-to-news relevance has not been reviewed")
    if not evidence.get("adjustment_asof_reviewed"):
        reasons.append("adjusted-price hindsight risk is unresolved")
    if not evidence.get("historical_availability_reviewed"):
        reasons.append("historical source and ingestion availability is unverified")
    if not evidence.get("source_revision_history_reviewed"):
        reasons.append("historical source revisions are unverified")
    bar_days = {row.get("session_date") for row in bars}
    if not any(min(bar_days) <= row.get("published_at", "")[:10] <= max(bar_days)
               for row in news):
        reasons.append("no dated price and news overlap")
    for name, rows in (("bars", bars), ("news", news)):
        for row in rows:
            try:
                clocks = [_time(row[field]) for field in REQUIRED_CLOCKS[name]]
                if name == "bars" and (clocks[1] < clocks[0] or clocks[3] < clocks[2]):
                    raise ValueError("bar ingestion precedes availability")
                if name == "news" and (clocks[1] < clocks[0] or clocks[2] < clocks[1]
                                       or clocks[4] < clocks[3] or clocks[4] < clocks[2]
                                       or clocks[6] < clocks[5] or clocks[7] < clocks[6]):
                    raise ValueError("news ingestion precedes source or computation")
            except (KeyError, TypeError, ValueError):
                reasons.append(f"{name}: missing, invalid, or inconsistent availability timestamps")
                break
    if reasons:
        return {"classification": "RETROSPECTIVE_EXPLORATORY", "reasons": reasons}
    return {"classification": "POINT_IN_TIME_ELIGIBLE", "reasons": []}

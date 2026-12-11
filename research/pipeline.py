"""Offline NSE research only. No provider access, public API, or prediction publishing."""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import platform
from collections import defaultdict
from datetime import date, datetime, time, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

import numpy as np
from nse_calendar import verify as verify_calendar
from event_features import EVENT_FEATURES, EVENT_SCHEMA, point_in_time_events
from readiness import assess as assess_readiness

IST = ZoneInfo("Asia/Kolkata")
VERSION = "research-v3"
PRICE = ("return_1", "return_3", "return_5")
NEWS = ("news_mean", "news_dispersion", "news_recency", "news_count",
        "publisher_count", "sentiment_change")
BAR_COLUMNS = {"security_key", "session_date", "provider", "source_url", "license_status",
               "revision_id", "supersedes_revision_id",
               "close_price", "adjusted_close", "adjustment_method", "adjustment_factor",
               "corporate_action_ref", "adjustment_status",
               "quality", "corporate_action_ambiguous", "available_at", "first_ingested_at",
               "adjustment_version_at", "adjustment_ingested_at"}
NEWS_COLUMNS = {"security_key", "article_id", "story_id", "publisher", "provider", "source_url",
                "content_revision_id", "supersedes_content_revision_id", "source_content_hash",
                "content_available_at", "content_ingested_at",
                "published_at", "provider_available_at", "first_ingested_at", "license_status",
                "match_quality", "sentiment_score", "sentiment_model", "sentiment_model_version",
                "sentiment_revision_id", "sentiment_computed_at", "sentiment_available_at",
                "sentiment_ingested_at", "sentiment_model_trained_through"}
MIN_CANDIDATE_DATES = 80
MIN_TRAIN_ROWS = 40
MIN_VALIDATION_ROWS = 15
MIN_HOLDOUT_ROWS = 15


class InsufficientData(ValueError):
    pass


def instant(value: str | None) -> datetime | None:
    if not value:
        return None
    parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    if parsed.tzinfo is None:
        raise ValueError("Timestamp must include a timezone")
    return parsed.astimezone(timezone.utc)


def read_csv(path: Path, required: set[str] | None = None) -> list[dict]:
    with path.open(newline="") as stream:
        reader = csv.DictReader(stream)
        columns = reader.fieldnames or []
        if len(columns) != len(set(columns)) or (required and not required.issubset(columns)):
            raise ValueError(f"Missing or duplicate CSV columns: {path}")
        rows = list(reader)
        if any(None in row or any(value is None for value in row.values()) for row in rows):
            raise ValueError(f"Malformed CSV row: {path}")
        return rows


def authorize(manifest: dict, operation: str, mode: str) -> None:
    if mode not in ("RESEARCH", "PUBLIC"):
        raise ValueError("Unknown data-use mode")
    if operation not in manifest.get("permitted_operations", []):
        raise ValueError(f"Operation {operation} is not permitted by source")
    if mode == "PUBLIC" and (manifest.get("license_status") != "VERIFIED_FOR_PUBLIC_DISPLAY"
                             or operation not in ("display",)):
        raise ValueError("Source is not authorized for public display")
    if mode == "RESEARCH" and manifest.get("license_status") not in ("VERIFIED_FOR_RESEARCH", "SELF_CREATED_SYNTHETIC"):
        raise ValueError("Research licence not verified")


def validate_manifest(manifest: dict) -> None:
    if manifest.get("mode") != "RESEARCH":
        raise ValueError("Offline pipeline requires RESEARCH mode")
    if manifest.get("dataset_kind") not in ("SYNTHETIC", "REAL"):
        raise ValueError("dataset_kind must be SYNTHETIC or REAL")
    sources = manifest.get("sources")
    if not isinstance(sources, dict) or not sources:
        raise ValueError("Per-provider source policies required")
    for provider, policy in sources.items():
        if not provider or not policy.get("source_url"):
            raise ValueError("Source provenance required")
        for operation in ("read", "train", "evaluate"):
            authorize(policy, operation, "RESEARCH")
        expected = "VERIFIED_FOR_RESEARCH" if manifest["dataset_kind"] == "REAL" else "SELF_CREATED_SYNTHETIC"
        if policy["license_status"] != expected:
            raise ValueError("Source licence does not match dataset kind")
        if manifest["dataset_kind"] == "REAL" and not policy.get("rights_attestation"):
            raise ValueError("Real source requires an explicit rights attestation")
        if policy.get("model_commercialization_allowed") is True:
            raise ValueError("Research rights do not establish model commercialization rights")


def sessions(calendar_path: Path, year: int | None = None) -> list[date]:
    if year is not None:
        raise ValueError("Inferred weekday calendar is not permitted for research")
    rows = read_csv(calendar_path)
    exceptions = {date.fromisoformat(row["date"]): row["status"] for row in rows}
    if len(exceptions) != len(rows):
        raise ValueError("Duplicate calendar dates")
    if not exceptions:
        raise ValueError("Complete calendar is empty")
    day, end = min(exceptions), max(exceptions) + timedelta(days=1)
    result = []
    while day < end:
        if day not in exceptions:
            raise ValueError(f"Complete calendar omits {day}")
        status = exceptions[day]
        if status == "SPECIAL_PENDING":
            result.append(day)
        elif status in ("REGULAR", "SPECIAL"):
            result.append(day)
        elif status != "CLOSED":
            raise ValueError(f"Unknown session state: {status}")
        day += timedelta(days=1)
    return result


def quality_bar(row: dict) -> bool:
    try:
        adjusted, raw = float(row["adjusted_close"]), float(row["close_price"])
        return (row["adjustment_status"] == "VERIFIED" and row["quality"] == "VERIFIED"
                and bool(row["provider"] and row["source_url"] and row["adjustment_method"])
                and math.isfinite(adjusted) and adjusted > 0
                and math.isfinite(raw) and raw > 0
                and row["corporate_action_ambiguous"].lower() == "false")
    except (KeyError, ValueError, TypeError):
        return False


def bar_available(row: dict, cutoff: datetime) -> bool:
    times = [instant(row.get(key)) for key in
             ("available_at", "first_ingested_at", "adjustment_version_at", "adjustment_ingested_at")]
    return (all(value is not None and value <= cutoff for value in times)
            and times[2] <= times[3] and times[1] <= times[3])


def select_bar(revisions: list[dict], cutoff: datetime) -> dict | None:
    if len({row["provider"] for row in revisions}) > 1:
        raise ValueError("Multiple price providers for one security/session require explicit selection")
    if len({row["revision_id"] for row in revisions}) != len(revisions):
        raise ValueError("Duplicate price revision identity")
    available = [row for row in revisions if bar_available(row, cutoff)]
    if not available:
        return None
    latest_time = max((instant(row["adjustment_version_at"]),
                       instant(row["adjustment_ingested_at"])) for row in available)
    latest = [row for row in available if (instant(row["adjustment_version_at"]),
                                           instant(row["adjustment_ingested_at"])) == latest_time]
    if len(latest) != 1:
        raise ValueError("Ambiguous price revisions at historical cutoff")
    return latest[0]


def available_news(row: dict, cutoff: datetime) -> bool:
    times = [instant(row.get(key)) for key in
             ("published_at", "provider_available_at", "first_ingested_at",
              "content_available_at", "content_ingested_at", "sentiment_computed_at",
              "sentiment_available_at", "sentiment_ingested_at",
              "sentiment_model_trained_through")]
    return (all(value is not None and value <= cutoff for value in times)
            and times[0] <= times[2] and times[1] <= times[2]
            and times[2] <= times[4] and times[3] <= times[4]
            and times[8] <= times[5] <= times[6] <= times[7]
            and times[4] <= times[7]
            and bool(row.get("article_id") and row.get("story_id") and row.get("sentiment_revision_id"))
            and bool(row.get("content_revision_id") and row.get("source_content_hash"))
            and bool(row.get("publisher") and row.get("source_url") and row.get("sentiment_model")
                     and row.get("sentiment_model_version"))
            and row.get("license_status") in ("VERIFIED_FOR_RESEARCH", "SELF_CREATED_SYNTHETIC")
            and row.get("match_quality") in ("COMPANY_NAME", "MANUAL_REVIEW")
            and row.get("sentiment_score") not in (None, ""))


def visible_stories(articles: list[dict], cutoff: datetime) -> list[tuple[dict, datetime]]:
    """Select latest usable content, then latest score for it, then one article per story."""
    by_article = defaultdict(list)
    for row in articles:
        if row.get("article_id"):
            by_article[row["article_id"]].append(row)
    representatives = []
    for article_id, revisions in by_article.items():
        metadata = {(r.get("security_key"), r.get("story_id"), r.get("first_ingested_at"), r.get("source_url"),
                     r.get("provider"), r.get("publisher"), r.get("license_status"),
                     r.get("match_quality")) for r in revisions}
        if len(metadata) != 1:
            raise ValueError(f"Conflicting immutable article provenance: {article_id}")
        content_by_id = defaultdict(list)
        for row in revisions:
            content_by_id[row.get("content_revision_id")].append(row)
        for content_id, versions in content_by_id.items():
            content_meta = {(r.get("source_content_hash"), r.get("published_at"),
                             r.get("provider_available_at"), r.get("content_available_at"),
                             r.get("content_ingested_at")) for r in versions}
            if not content_id or len(content_meta) != 1:
                raise ValueError(f"Ambiguous source-content revision: {article_id}")
        visible_content = [versions[0] for versions in content_by_id.values()
                           if all((value := instant(versions[0].get(key))) is not None and value <= cutoff
                                  for key in ("published_at", "provider_available_at", "first_ingested_at",
                                              "content_available_at", "content_ingested_at"))]
        if not visible_content:
            continue
        latest_content_time = max((instant(r["content_available_at"]), instant(r["content_ingested_at"]))
                                  for r in visible_content)
        latest_contents = [r for r in visible_content if (instant(r["content_available_at"]),
                                                      instant(r["content_ingested_at"])) == latest_content_time]
        if len(latest_contents) != 1:
            raise ValueError(f"Ambiguous source-content revision: {article_id}")
        latest_content_id = latest_contents[0]["content_revision_id"]
        available = [row for row in content_by_id[latest_content_id] if available_news(row, cutoff)]
        if not available:
            continue
        revisions_by_id = {}
        scores_by_time = {}
        for row in available:
            revision = row["sentiment_revision_id"]
            value = (row["sentiment_ingested_at"], row["sentiment_score"], row["sentiment_model_version"])
            at_time = (row["sentiment_score"], row["sentiment_model_version"])
            if (revision in revisions_by_id and revisions_by_id[revision] != value
                    or row["sentiment_ingested_at"] in scores_by_time
                    and scores_by_time[row["sentiment_ingested_at"]] != at_time):
                raise ValueError(f"Ambiguous sentiment revision: {article_id}")
            revisions_by_id[revision] = value
            scores_by_time[row["sentiment_ingested_at"]] = at_time
        first_available = min(instant(r["sentiment_ingested_at"]) for r in revisions
                              if available_news(r, cutoff))
        chosen = max(available, key=lambda r: (instant(r["sentiment_available_at"]),
                                                instant(r["sentiment_ingested_at"]),
                                                r["sentiment_revision_id"]))
        representatives.append((chosen, first_available))
    by_story = {}
    for row, first_available in representatives:
        story = row["story_id"]
        existing = by_story.get(story)
        if existing is None or (first_available, row["article_id"]) < (
                existing[1], existing[0]["article_id"]):
            by_story[story] = (row, first_available)
    return [by_story[story] for story in sorted(by_story)]


def build_samples(bars: list[dict], news: list[dict], calendar_path: Path,
                  symbol: str = "RELIANCE", security_key: str = "NSE_EQ|INE002A01018",
                  entities: list[dict] | None = None, runs: list[dict] | None = None,
                  events: list[dict] | None = None) -> list[dict]:
    event_mode = entities is not None and runs is not None and events is not None
    if any(item is not None for item in (entities, runs, events)) and not event_mode:
        raise ValueError("Event research inputs must be supplied together")
    own = [r for r in bars if r.get("security_key") == security_key]
    if not own:
        return []
    ordered = sessions(calendar_path)
    pending = {date.fromisoformat(row["date"]) for row in read_csv(calendar_path)
               if row["status"] == "SPECIAL_PENDING"}
    accepted_days = set(ordered) - pending
    if any(date.fromisoformat(row["session_date"]) not in accepted_days
           for row in own):
        raise ValueError("Bar date is outside verified NSE sessions")
    by_day = defaultdict(list)
    for row in own:
        by_day[date.fromisoformat(row["session_date"])].append(row)
    articles = [r for r in news if r.get("security_key") == security_key]
    output = []
    for index in range(7, len(ordered) - 1):
        if any(day in pending for day in ordered[index - 6:index + 2]):
            continue
        previous, current, following = ordered[index - 1:index + 2]
        cutoff = datetime.combine(current, time(18), IST).astimezone(timezone.utc)
        history = {day: select_bar(by_day[day], cutoff) for day in ordered[index - 6:index + 1]}
        if not all(row is not None and quality_bar(row) for row in history.values()):
            continue
        target_cutoff = datetime.combine(following, time(18), IST).astimezone(timezone.utc)
        target_bar = select_bar(by_day[following], target_cutoff)
        target_base = select_bar(by_day[current], target_cutoff)
        if not target_bar or not target_base or not quality_bar(target_bar) or not quality_bar(target_base):
            continue
        window_start = datetime.combine(ordered[index - 3], time(15, 30), IST).astimezone(timezone.utc)
        prior_start = datetime.combine(ordered[index - 6], time(15, 30), IST).astimezone(timezone.utc)
        stories = visible_stories(articles, cutoff)
        current_rows = [(row, first_available) for row, first_available in stories
                        if first_available > window_start]
        prior_rows = [(row, first_available) for row, first_available in stories
                      if prior_start < first_available <= window_start]
        scores = [float(r["sentiment_score"]) for r, _ in current_rows]
        prior_scores = [float(r["sentiment_score"]) for r, _ in prior_rows]
        if any(not math.isfinite(s) or abs(s) > 1 for s in scores + prior_scores):
            continue
        mean = float(np.mean(scores)) if scores else 0.0
        recency = (float(np.average(scores, weights=[math.exp(-(cutoff - instant(r["published_at"])).total_seconds()/86400)
                                                       for r, _ in current_rows])) if scores else 0.0)
        def adj(day: date) -> float:
            return float(history[day]["adjusted_close"])
        ret = adj(current) / adj(previous) - 1
        target_return = float(target_bar["adjusted_close"]) / float(target_base["adjusted_close"]) - 1
        if target_return == 0:
            continue
        features = {"return_1": ret,
                    "return_3": adj(current) / adj(ordered[index - 3]) - 1,
                    "return_5": adj(current) / adj(ordered[index - 5]) - 1,
                    "news_mean": mean,
                    "news_dispersion": float(np.std(scores)) if scores else 0.0,
                    "news_recency": recency, "news_count": float(len(scores)),
                    "publisher_count": float(len({r["publisher"] for r, _ in current_rows})),
                    "sentiment_change": mean - (float(np.mean(prior_scores)) if prior_scores else 0.0)}
        if event_mode:
            features.update(point_in_time_events(articles, entities, runs, events, security_key,
                                                 window_start, cutoff, instant))
        output.append({"symbol": symbol, "date": current.isoformat(),
                       "next_date": following.isoformat(),
                       "previous_direction": 0.5 if ret == 0 else int(ret > 0),
                       "y": int(target_return > 0), "features": features,
                       "cutoff": cutoff.isoformat()})
    return output


def split_dates(samples: list[dict], candidate_dates: list[str] | None = None) -> tuple[list[dict], list[dict], list[dict]]:
    dates = sorted(set(candidate_dates) if candidate_dates is not None else {row["date"] for row in samples})
    if len(dates) < MIN_CANDIDATE_DATES:
        raise InsufficientData(f"At least {MIN_CANDIDATE_DATES} candidate trading dates required")
    train_end, valid_end = int(len(dates) * .6), int(len(dates) * .8)
    train_dates, validation_dates, holdout_dates = map(set,
                                                       (dates[:train_end], dates[train_end:valid_end], dates[valid_end:]))
    train = [row for row in samples if row["date"] in train_dates
             and row["next_date"] < dates[train_end]]
    validation = [row for row in samples if row["date"] in validation_dates
                  and row["next_date"] < dates[valid_end]]
    holdout = [row for row in samples if row["date"] in holdout_dates]
    if len(train) < MIN_TRAIN_ROWS or len(validation) < MIN_VALIDATION_ROWS or len(holdout) < MIN_HOLDOUT_ROWS:
        raise InsufficientData("Insufficient accepted observations after date split and boundary purge")
    if len({row["y"] for row in train}) < 2 or len({row["y"] for row in validation}) < 2:
        raise InsufficientData("Training and calibration periods each require both direction classes")
    return train, validation, holdout


def fit_logistic(train: list[dict], valid: list[dict], holdout: list[dict],
                 columns: tuple[str, ...]) -> np.ndarray:
    def matrix(rows):
        return np.array([[row["features"][name] for name in columns] for row in rows], dtype=float)
    x, v, h = matrix(train), matrix(valid), matrix(holdout)
    mean, std = x.mean(axis=0), np.maximum(x.std(axis=0), 1e-8)
    x, v, h = ((q - mean) / std for q in (x, v, h))
    x, v, h = (np.column_stack([np.ones(len(q)), q]) for q in (x, v, h))
    y = np.array([row["y"] for row in train], dtype=float)
    w = np.zeros(x.shape[1])
    for _ in range(1500):
        p = 1 / (1 + np.exp(-np.clip(x @ w, -30, 30)))
        grad = x.T @ (p - y) / len(y)
        grad[1:] += .01 * w[1:]
        w -= .1 * grad
    # Platt scaling uses validation labels only; holdout is never fit.
    raw_valid = np.clip(v @ w, -20, 20)
    cal = np.array([0., 1.])
    vy = np.array([row["y"] for row in valid], dtype=float)
    z = np.column_stack([np.ones(len(v)), raw_valid])
    for _ in range(500):
        pred = 1 / (1 + np.exp(-np.clip(z @ cal, -30, 30)))
        cal -= .05 * z.T @ (pred - vy) / len(vy)
    return 1 / (1 + np.exp(-np.clip(cal[0] + cal[1] * (h @ w), -30, 30)))


def metrics(rows: list[dict], probs: np.ndarray) -> dict:
    y = np.array([r["y"] for r in rows], dtype=float)
    raw = np.asarray(probs, dtype=float)
    if raw.ndim != 1 or not np.all(np.isin(y, [0, 1])):
        raise ValueError("Expected a one-dimensional probability vector and binary labels")
    if not np.all(np.isfinite(raw)) or np.any((raw < 0) | (raw > 1)):
        raise ValueError("Probabilities must be finite and within [0,1]")
    p = np.clip(raw, 1e-9, 1 - 1e-9)
    if len(y) != len(p) or not len(y):
        raise ValueError("Empty or mismatched evaluation")
    bins = []
    bands = np.minimum((p * 5).astype(int), 4)
    for band in range(5):
        mask = bands == band
        if mask.any():
            bins.append({"range": [band / 5, (band + 1) / 5], "count": int(mask.sum()),
                         "mean_probability": float(p[mask].mean()), "frequency": float(y[mask].mean())})
    return {"count": len(y), "brier": float(np.mean((p-y)**2)),
            "log_loss": float(-np.mean(y*np.log(p)+(1-y)*np.log(1-p))),
            "accuracy": float(np.mean((p >= .5) == y)), "calibration": bins}


def prior_direction_baseline(train: list[dict], holdout: list[dict]) -> np.ndarray:
    """Laplace-smoothed P(up next | prior direction), learned on train only."""
    counts = defaultdict(int)
    upward = defaultdict(int)
    for row in train:
        state = row["previous_direction"]
        counts[state] += 1
        upward[state] += row["y"]
    return np.array([(upward[row["previous_direction"]] + 1)
                     / (counts[row["previous_direction"]] + 2) for row in holdout], dtype=float)


def evaluate(samples: list[dict], candidate_pairs: list[tuple[str, str]] | None = None,
             include_events: bool = False) -> dict:
    candidate_dates = [day for _, day in candidate_pairs] if candidate_pairs is not None else None
    train, valid, holdout = split_dates(samples, candidate_dates)
    frequency = np.mean([r["y"] for r in train])
    predictions = {"frequency": np.full(len(holdout), frequency),
                   "previous_direction": prior_direction_baseline(train, holdout)}
    for name, columns in (("price_only", PRICE), ("news_only", NEWS), ("combined", PRICE + NEWS)):
        predictions[name] = fit_logistic(train, valid, holdout, columns)
    if include_events:
        predictions["combined_events"] = fit_logistic(train, valid, holdout, PRICE + NEWS + EVENT_FEATURES)
    holdout_start = sorted(set(candidate_dates))[int(len(set(candidate_dates)) * .8)] if candidate_dates else holdout[0]["date"]
    holdout_candidates = sum(day >= holdout_start for _, day in candidate_pairs) if candidate_pairs else len(holdout)
    def group_score(indices: list[int], denominator: int) -> dict:
        result = (metrics([holdout[i] for i in indices], predictions["combined"][indices])
                  if indices else {"count": 0, "status": "UNAVAILABLE: no accepted holdout samples"})
        result["coverage"] = len(indices) / denominator if denominator else None
        return result
    symbols = ({symbol for symbol, day in candidate_pairs if day >= holdout_start}
               if candidate_pairs else {row["symbol"] for row in holdout})
    periods = ({day[:7] for _, day in candidate_pairs if day >= holdout_start}
               if candidate_pairs else {row["date"][:7] for row in holdout})
    return {"split": {"train_dates": [train[0]["date"], train[-1]["date"]],
                       "validation_dates": [valid[0]["date"], valid[-1]["date"]],
                       "holdout_dates": [holdout_start, max(day for _, day in candidate_pairs)
                                          if candidate_pairs else holdout[-1]["date"]]},
            "holdout_coverage": len(holdout) / holdout_candidates,
            "holdout_candidates": holdout_candidates,
            "news_observed": {"train": sum(r["features"]["news_count"] > 0 for r in train),
                              "validation": sum(r["features"]["news_count"] > 0 for r in valid),
                              "holdout": sum(r["features"]["news_count"] > 0 for r in holdout)},
            "models": {name: metrics(holdout, p) for name, p in predictions.items()},
            "per_symbol": {symbol: group_score([i for i, r in enumerate(holdout) if r["symbol"] == symbol],
                                                 sum(s == symbol and day >= holdout_start
                                                     for s, day in candidate_pairs) if candidate_pairs else
                                                 sum(r["symbol"] == symbol for r in holdout))
                           for symbol in sorted(symbols)},
            "per_period": {period: group_score([i for i, r in enumerate(holdout)
                                                 if r["date"][:7] == period],
                                                 sum(day[:7] == period and day >= holdout_start
                                                     for _, day in candidate_pairs) if candidate_pairs else
                                                 sum(r["date"][:7] == period for r in holdout))
                           for period in sorted(periods)}}


def run(manifest_path: Path, output: Path) -> dict:
    manifest = json.loads(manifest_path.read_text())
    validate_manifest(manifest)
    base = manifest_path.parent
    paths = {key: (base / manifest[key]).resolve() for key in ("bars", "news")}
    calendar_manifest_path = (base / manifest["calendar_manifest"]).resolve()
    paths["calendar"] = verify_calendar(calendar_manifest_path, manifest["dataset_kind"])
    event_mode = manifest.get("event_feature_schema_version") is not None
    if event_mode and manifest["event_feature_schema_version"] != EVENT_SCHEMA:
        raise ValueError("Unsupported event feature schema")
    if event_mode:
        from export import ENTITY_COLUMNS, RUN_COLUMNS, EVENT_COLUMNS
        for name in ("entities", "runs", "events"):
            if name not in manifest:
                raise ValueError("Event research export is incomplete")
            paths[name] = (base / manifest[name]).resolve()
        entities = read_csv(paths["entities"], ENTITY_COLUMNS)
        runs = read_csv(paths["runs"], RUN_COLUMNS)
        events = read_csv(paths["events"], EVENT_COLUMNS)
    else:
        entities = runs = events = None
    bars = read_csv(paths["bars"], BAR_COLUMNS)
    news = read_csv(paths["news"], NEWS_COLUMNS | ({"headline", "research_link_attested_at"} if event_mode else set()))
    for row in bars + news:
        provider = row.get("provider")
        if provider not in manifest["sources"]:
            raise ValueError(f"Undeclared provider in input: {provider}")
    for row in bars + news:
        if row.get("license_status") != manifest["sources"][row["provider"]]["license_status"]:
            raise ValueError("Record licence disagrees with provider policy")
    securities = manifest.get("securities")
    if not securities or any(not row.get("symbol") or not row.get("security_key") for row in securities):
        raise ValueError("Manifest requires canonical security identifiers")
    if len({row["security_key"] for row in securities}) != len(securities):
        raise ValueError("Duplicate security identifiers in manifest")
    configured = {row["security_key"] for row in securities}
    if any(row["security_key"] not in configured for row in bars + news):
        raise ValueError("Input contains an undeclared security")
    if event_mode and any(row["security_key"] not in configured for row in entities + runs + events):
        raise ValueError("Event input contains an undeclared security")
    if manifest["dataset_kind"] == "REAL":
        readiness = assess_readiness(manifest, paths, bars, news, set(sessions(paths["calendar"])))
        if readiness["classification"] != "POINT_IN_TIME_ELIGIBLE":
            raise ValueError("Real dataset is not point-in-time eligible: " +
                             readiness["classification"] + ": " + "; ".join(readiness["reasons"]))
    samples = sorted((sample for security in securities for sample in build_samples(
        bars, news, paths["calendar"], security["symbol"], security["security_key"],
        entities, runs, events)),
        key=lambda row: (row["date"], row["symbol"]))
    candidate_pairs = []
    ordered = sessions(paths["calendar"])
    for security in securities:
        own_days = sorted(date.fromisoformat(row["session_date"]) for row in bars
                          if row.get("security_key") == security["security_key"])
        if own_days:
            candidate_pairs.extend((security["symbol"], ordered[i].isoformat())
                                   for i in range(7, len(ordered) - 1)
                                   if own_days[0] <= ordered[i] and ordered[i + 1] <= own_days[-1]
                                   and ordered[i - 6] >= own_days[0])
    candidate_count = len(candidate_pairs)
    report = {"mode": "RESEARCH", "dataset_kind": manifest["dataset_kind"],
              "synthetic_not_predictive_evidence": manifest["dataset_kind"] == "SYNTHETIC",
              "model_version": VERSION, "seed": manifest.get("seed", 0),
              "event_feature_schema_version": EVENT_SCHEMA if event_mode else None,
              "randomness": "none; deterministic zero initialization",
              "python_version": platform.python_version(), "numpy_version": np.__version__,
              "pipeline_sha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
              "manifest_sha256": hashlib.sha256(manifest_path.read_bytes()).hexdigest(),
              "hyperparameters": {"logistic_iterations": 1500, "learning_rate": .1,
                                  "l2_penalty": .01, "calibration_iterations": 500,
                                  "calibration_learning_rate": .05,
                                  "prior_direction_laplace_pseudocount": 1,
                                  "selected_using_holdout": False},
              "sources": {name: {"source_url": policy["source_url"],
                                  "license_status": policy["license_status"],
                                  "permitted_operations": policy["permitted_operations"]}
                          for name, policy in manifest["sources"].items()},
              "calendar_manifest_sha256": hashlib.sha256(calendar_manifest_path.read_bytes()).hexdigest(),
              "sample_count": len(samples), "candidate_count": candidate_count,
              "coverage": len(samples) / candidate_count if candidate_count else None,
              "news_sample_count": sum(sample["features"]["news_count"] > 0 for sample in samples),
              "inputs_sha256": {key: hashlib.sha256(path.read_bytes()).hexdigest() for key, path in paths.items()},
              "evaluation": "UNAVAILABLE: no valid point-in-time samples"}
    if samples:
        try:
            report["evaluation"] = evaluate(samples, candidate_pairs, event_mode)
        except InsufficientData as error:
            report["evaluation"] = f"UNAVAILABLE: {error}"
    output.mkdir(parents=True, exist_ok=True)
    (output / "report.json").write_text(json.dumps(report, indent=2, sort_keys=True) + "\n")
    (output / "samples.jsonl").write_text("".join(json.dumps(sample, sort_keys=True) + "\n"
                                               for sample in samples))
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    result = run(args.manifest, args.output)
    print(json.dumps({key: result[key] for key in ("mode", "dataset_kind", "sample_count", "evaluation")}, default=str))

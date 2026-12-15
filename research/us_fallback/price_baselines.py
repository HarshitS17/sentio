#!/usr/bin/env python3
"""Audited, strictly retrospective US price-only pilot. NOT Sentio's PIT evaluator.

Usage: python3 price_baselines.py --input /path/to/aapl.us.txt --out report.json
Supports a plain Kaggle-format ticker CSV or the original Kaggle ZIP archive.
Only stdlib; does not make network requests or publish signals.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import math
from collections import defaultdict
from datetime import date
from pathlib import Path
from zipfile import ZipFile

EXPECTED_HEADER = ["Date", "Open", "High", "Low", "Close", "Volume", "OpenInt"]
MIRROR_BLOB_SHA = "26ccd86e42188ef7cb66c294486aa22b73a8c410"
TRAIN_START, TRAIN_END = "2016-01-04", "2016-12-30"
TEST_START, TEST_END = "2017-01-03", "2017-11-09"
VERSION = "us-retrospective-price-pilot-v1"


def read_bytes(path: Path, ticker: str) -> tuple[bytes, dict]:
    if not path.is_file():
        raise FileNotFoundError(path)
    if path.suffix.lower() == ".zip":
        with ZipFile(path) as archive:
            matches = [name for name in archive.namelist()
                       if name.lower().endswith(f"/{ticker.lower()}.us.txt")
                       or name.lower() == f"{ticker.lower()}.us.txt"]
            if len(matches) != 1:
                raise ValueError(f"Expected exactly one {ticker}.us.txt in archive, got {len(matches)}")
            member = archive.getinfo(matches[0])
            if member.file_size > 12_000_000:
                raise ValueError("Unreasonably large ticker member")
            content = archive.read(member)
        origin = {"input_type": "zip_member", "member": matches[0],
                  "archive_sha256": sha256_file(path)}
    else:
        if path.stat().st_size > 12_000_000:
            raise ValueError("Unreasonably large ticker file")
        content = path.read_bytes()
        origin = {"input_type": "plain_file"}
    origin["ticker_sha256"] = hashlib.sha256(content).hexdigest()
    origin["ticker_blob_sha1"] = hashlib.sha1(
        f"blob {len(content)}\0".encode("ascii") + content).hexdigest()
    origin["ticker_bytes"] = len(content)
    return content, origin


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def load_prices(data: bytes) -> tuple[list[dict], list[dict], int]:
    try:
        stream = io.StringIO(data.decode("utf-8-sig"), newline="")
    except UnicodeDecodeError as exc:
        raise ValueError("Ticker file is not UTF-8") from exc
    reader = csv.DictReader(stream)
    if reader.fieldnames != EXPECTED_HEADER:
        raise ValueError(f"Unexpected column names: {reader.fieldnames}")
    valid, problems, previous = [], [], None
    total = 0
    for line_number, row in enumerate(reader, start=2):
        total += 1
        raw_date = row.get("Date", "")
        if None in row or len(row) != len(EXPECTED_HEADER):
            problems.append({"date": raw_date, "line": line_number, "problem": "bad_schema"})
            continue
        try:
            session = date.fromisoformat(raw_date)
            if session.isoformat() != raw_date or session.weekday() >= 5:
                raise ValueError("invalid or weekend date")
            op, hi, lo, cl, volume = (float(row[k]) for k in
                                      ("Open", "High", "Low", "Close", "Volume"))
            if any(not math.isfinite(x) or x <= 0 for x in (op, hi, lo, cl, volume)):
                raise ValueError("nonpositive or nonfinite OHLCV")
            if not lo <= op <= hi or not lo <= cl <= hi:
                raise ValueError("OHLC bound violation")
            if previous is not None and session <= previous:
                raise ValueError("date order or duplicate")
        except (ValueError, TypeError) as exc:
            problems.append({"date": raw_date, "line": line_number,
                             "problem": str(exc)})
            continue
        previous = session
        valid.append({"date": raw_date, "close": cl})
    return valid, problems, total


def brier(y: int, p: float) -> float:
    return (p - y) ** 2


def logloss(y: int, p: float) -> float:
    return -(y * math.log(p) + (1 - y) * math.log1p(-p))


def examples(prices: list[dict], start: str, end: str) -> list[dict]:
    """Prediction after close(t) for close(t+1); previous return known at t."""
    sample = []
    for i in range(1, len(prices) - 1):
        previous, today, tomorrow = prices[i - 1], prices[i], prices[i + 1]
        if not (start <= today["date"] <= end and start <= tomorrow["date"] <= end):
            continue
        sample.append({"asof_date": today["date"],
                       "label_date": tomorrow["date"],
                       "prev_up": int(today["close"] > previous["close"]),
                       "up": int(tomorrow["close"] > today["close"])})
    return sample


def evaluate(train: list[dict], holdout: list[dict]) -> dict:
    if len(train) < 100 or len(holdout) < 100:
        raise ValueError("Not enough observations for the frozen 2016/2017 pilot")
    counts = defaultdict(lambda: [0, 0])
    for row in train:
        counts[row["prev_up"]][0] += 1
        counts[row["prev_up"]][1] += row["up"]
    up_train = sum(row["up"] for row in train)
    # Laplace smoothing was fixed before examining the 2017 test values.
    simple_p = (up_train + 1) / (len(train) + 2)
    conditional_p = {str(k): (counts[k][1] + 1) / (counts[k][0] + 2) for k in (0, 1)}

    def metrics(probs: list[float]) -> dict:
        return {"brier": round(sum(brier(row["up"], p) for row, p in zip(holdout, probs)) /
                               len(holdout), 10),
                "log_loss": round(sum(logloss(row["up"], p) for row, p in zip(holdout, probs)) /
                                  len(holdout), 10),
                "directional_accuracy": round(sum(int((p >= .5) == bool(row["up"]))
                                                  for row, p in zip(holdout, probs)) /
                                              len(holdout), 10)}

    baseline = metrics([simple_p] * len(holdout))
    momentum = metrics([conditional_p[str(row["prev_up"])] for row in holdout])
    return {"train_examples": len(train), "train_up": up_train,
            "train_first_asof": train[0]["asof_date"], "train_last_asof": train[-1]["asof_date"],
            "holdout_examples": len(holdout), "holdout_up": sum(r["up"] for r in holdout),
            "holdout_first_asof": holdout[0]["asof_date"],
            "holdout_last_label": holdout[-1]["label_date"],
            "frozen_probabilities": {"train_up_frequency": round(simple_p, 10),
                                     "after_previous_up": round(conditional_p["1"], 10),
                                     "after_previous_non_up": round(conditional_p["0"], 10)},
            "baseline": baseline, "last_return_sign": momentum,
            "last_return_sign_brier_minus_baseline": round(momentum["brier"] - baseline["brier"], 10)}


def audit(input_path: Path, ticker: str, expected_blob_sha: str | None = None) -> dict:
    data, source = read_bytes(input_path, ticker)
    if expected_blob_sha and source["ticker_blob_sha1"] != expected_blob_sha:
        raise ValueError("Ticker content differs from the pinned GitHub blob SHA")
    records, issues, count = load_prices(data)
    in_window_issues = [p for p in issues if TRAIN_START <= p["date"] <= TEST_END]
    if in_window_issues:
        raise ValueError(f"Invalid observations in evaluation period: {in_window_issues[:5]}")
    train = examples(records, TRAIN_START, TRAIN_END)
    test = examples(records, TEST_START, TEST_END)
    return {"version": VERSION, "symbol": ticker,
            "study_type": "RETROSPECTIVE_ADJUSTED_PRICE_ONLY_SANITY_CHECK",
            "input": source, "observations_read": count,
            "valid_observations": len(records), "full_file_anomaly_count": len(issues),
            "full_file_anomalies": issues[:25],
            "train_interval": [TRAIN_START, TRAIN_END], "test_interval": [TEST_START, TEST_END],
            "results": evaluate(train, test),
            "disclaimers": [
                "Not a Sentio point-in-time evaluation. Historical ingestion and adjustment revision clocks are absent.",
                "The source file is a public GitHub mirror; independent byte comparison with the original Kaggle archive is pending.",
                "The publisher describes prices as adjusted for splits/dividends; the point-in-time adjustment vintage is unknown.",
                "AAPL-only analysis is survivorship-biased, retrospective and lacks a verified US exchange session calendar.",
                "No news or corporate-event signal was evaluated; do not interpret these numbers as a deployable forecast.",
            ]}


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--input", required=True, type=Path,
                    help="Local Kaggle ticker CSV or original dataset ZIP; no network used")
    ap.add_argument("--out", required=True, type=Path)
    ap.add_argument("--ticker", default="AAPL")
    ap.add_argument("--expected-blob-sha", default=None,
                    help="Optional immutable SHA1 Git blob identity for a known mirror")
    opts = ap.parse_args()
    report = audit(opts.input, opts.ticker.upper(), opts.expected_blob_sha)
    opts.out.parent.mkdir(parents=True, exist_ok=True)
    opts.out.write_text(json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8")
    print(f"RETROSPECTIVE / NOT PIT: {report['results']['holdout_examples']} holdout examples")
    print("Brier: baseline", report["results"]["baseline"]["brier"],
          "previous-day", report["results"]["last_return_sign"]["brier"])
    print("Report:", opts.out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

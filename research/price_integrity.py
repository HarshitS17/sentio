"""Offline integrity audit of a pinned public-domain price sample. Never trains models."""
from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import json
import math
from datetime import date
from pathlib import Path

VERSION = "bokeh-price-integrity-v1"
SOURCE_COMMIT = "d15511fb06b9bad0278af177bbcb82648764334c"
SOURCE_URL = ("https://raw.githubusercontent.com/bokeh/bokeh_sampledata/"
              f"{SOURCE_COMMIT}/src/bokeh_sampledata/_data/stocks.csv.gz")
SOURCE_SHA256 = "5abadf99b2d394f920120a27de6f0df129859d71d4cfb0bf661bcc99446ab1fd"
SOURCE_FILE = Path(__file__).parent / "data/bokeh/stocks.csv.gz"
OUTPUT_FILE = Path(__file__).parent / "M5_4_PRICE_INTEGRITY.json"
COLUMNS = ["Ticker", "Date", "Open", "High", "Low", "Close", "Volume", "Adj Close"]
TICKERS = ("AAPL", "MSFT")
SPLIT_BEFORE = ("AAPL", "2005-02-25")
SPLIT_AFTER = ("AAPL", "2005-02-28")
SPLIT_RATIO = 2.0


def _issue(issues: list[dict], code: str, **details: object) -> None:
    issues.append({"code": code, **details})


def audit_rows(rows: list[dict], columns: list[str]) -> dict:
    """Audit selected tickers; peer dates reveal only one-sided missing sessions."""
    issues: list[dict] = []
    if columns != COLUMNS:
        _issue(issues, "SCHEMA_MISMATCH", expected=COLUMNS, observed=columns)
    selected: dict[str, dict[str, dict]] = {ticker: {} for ticker in TICKERS}
    last_key: tuple[str, str] | None = None
    row_counts = {ticker: 0 for ticker in TICKERS}
    for line_number, row in enumerate(rows, start=2):
        ticker = row.get("Ticker")
        if ticker not in TICKERS:
            continue
        row_counts[ticker] += 1
        if None in row or any(row.get(column) is None for column in COLUMNS):
            _issue(issues, "MALFORMED_ROW", line=line_number)
            continue
        raw_date = row["Date"]
        try:
            trading_date = date.fromisoformat(raw_date)
            if trading_date.isoformat() != raw_date:
                raise ValueError("noncanonical date")
        except ValueError:
            _issue(issues, "INVALID_DATE", ticker=ticker, date=raw_date, line=line_number)
            continue
        if trading_date.weekday() >= 5:
            _issue(issues, "WEEKEND_DATE", ticker=ticker, date=raw_date)
        key = (ticker, raw_date)
        if last_key is not None and key < last_key:
            _issue(issues, "OUT_OF_ORDER", ticker=ticker, date=raw_date, line=line_number)
        last_key = key
        if raw_date in selected[ticker]:
            _issue(issues, "DUPLICATE_DATE", ticker=ticker, date=raw_date, line=line_number)
        else:
            selected[ticker][raw_date] = row
        values: dict[str, float] = {}
        for column in COLUMNS[2:]:
            try:
                value = float(row[column])
            except ValueError:
                value = math.nan
            values[column] = value
            if not math.isfinite(value) or value <= 0:
                _issue(issues, "INVALID_PRICE" if column != "Volume" else "INVALID_VOLUME",
                       ticker=ticker, date=raw_date, column=column)
        if all(math.isfinite(values[c]) and values[c] > 0 for c in ("Open", "High", "Low", "Close")):
            if (values["Low"] > values["High"] or not values["Low"] <= values["Open"] <= values["High"]
                    or not values["Low"] <= values["Close"] <= values["High"]):
                _issue(issues, "INVALID_OHLC", ticker=ticker, date=raw_date)

    dates = {ticker: set(records) for ticker, records in selected.items()}
    union = dates[TICKERS[0]] | dates[TICKERS[1]]
    peer_missing = {ticker: sorted(union - dates[ticker]) for ticker in TICKERS}
    for ticker in TICKERS:
        for missing_date in peer_missing[ticker]:
            _issue(issues, "MISSING_PEER_SESSION", ticker=ticker, date=missing_date)
        if not selected[ticker]:
            _issue(issues, "EMPTY_TICKER", ticker=ticker)

    split: dict[str, object] = {"ticker": "AAPL", "effective_date": "2005-02-28",
                                "reference_ratio": "2-for-1", "reference_url": "https://investor.apple.com/faq/default.aspx",
                                "present": False}
    before = selected["AAPL"].get(SPLIT_BEFORE[1])
    after = selected["AAPL"].get(SPLIT_AFTER[1])
    if before and after:
        try:
            raw_before, raw_after = float(before["Close"]), float(after["Close"])
            adjusted_before, adjusted_after = float(before["Adj Close"]), float(after["Adj Close"])
            if all(math.isfinite(x) and x > 0 for x in (raw_before, raw_after,
                                                       adjusted_before, adjusted_after)):
                factor_before = adjusted_before / raw_before
                factor_after = adjusted_after / raw_after
                observed_ratio = factor_after / factor_before
                split.update({"present": True, "as_traded_close_before": raw_before,
                              "as_traded_close_after": raw_after,
                              "retrospective_adjusted_close_before": adjusted_before,
                              "retrospective_adjusted_close_after": adjusted_after,
                              "factor_after_over_before": observed_ratio,
                              "raw_close_return": raw_after / raw_before - 1,
                              "split_normalized_raw_return": raw_after / (raw_before / SPLIT_RATIO) - 1,
                              "adjusted_close_return": adjusted_after / adjusted_before - 1})
                if not math.isclose(observed_ratio, SPLIT_RATIO, rel_tol=0.005):
                    _issue(issues, "SPLIT_FACTOR_MISMATCH", observed=observed_ratio,
                           expected=SPLIT_RATIO)
            else:
                _issue(issues, "SPLIT_INVALID_PRICE")
        except (TypeError, ValueError, ZeroDivisionError):
            _issue(issues, "SPLIT_INVALID_PRICE")
    else:
        _issue(issues, "SPLIT_REFERENCE_MISSING")

    return {
        "audit_version": VERSION,
        "status": "PASS" if not issues else "FAIL",
        "scope": "RETROSPECTIVE_PRICE_INTEGRITY_ONLY",
        "tickers": list(TICKERS),
        "source_rows": len(rows),
        "selected_rows": sum(row_counts.values()),
        "rows_by_ticker": row_counts,
        "date_range_by_ticker": {ticker: {"first": min(dates[ticker]) if dates[ticker] else None,
                                          "last": max(dates[ticker]) if dates[ticker] else None}
                                 for ticker in TICKERS},
        "peer_union_session_count": len(union),
        "peer_missing_dates": peer_missing,
        "exchange_calendar_verified": False,
        "common_missing_exchange_sessions": None,
        "split_check": split,
        "strict_point_in_time_eligible": False,
        "point_in_time_reason": "Archive has no historical price, adjustment, or ingestion revision timestamps; adjusted prices include later corporate actions.",
        "issues": issues,
    }


def audit_archive(path: Path = SOURCE_FILE, expected_sha256: str = SOURCE_SHA256) -> dict:
    digest = hashlib.sha256(path.read_bytes()).hexdigest()
    if digest != expected_sha256:
        raise ValueError(f"Source SHA-256 mismatch: expected {expected_sha256}, observed {digest}")
    with gzip.open(path, "rt", encoding="utf-8", newline="") as stream:
        reader = csv.DictReader(stream)
        columns = reader.fieldnames or []
        rows = list(reader)
    result = audit_rows(rows, columns)
    result["source"] = {
        "url": SOURCE_URL, "commit": SOURCE_COMMIT, "sha256": digest,
        "bytes": path.stat().st_size,
        "upstream": "Quandl WIKI Prices via Bokeh sampledata",
        "license": "Public Domain (Bokeh provenance inventory)",
        "provenance_url": ("https://github.com/bokeh/bokeh_sampledata/blob/"
                           f"{SOURCE_COMMIT}/licenses/README.md"),
    }
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=SOURCE_FILE)
    parser.add_argument("--output", type=Path, default=OUTPUT_FILE)
    args = parser.parse_args()
    result = audit_archive(args.source)
    args.output.write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
    print(f"{result['status']}: {result['selected_rows']} AAPL/MSFT rows; report {args.output}")
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main())

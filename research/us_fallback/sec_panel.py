"""Offline execution of SEMANTIC_PROTOCOL.md. Produces aggregate retrospective results."""
import argparse
import csv
import gzip
import hashlib
import json
import math
import sys
import platform
from collections import Counter
from pathlib import Path

import numpy as np

from sec_items import ISSUERS, TOPICS, VERSION, align
from sec_reference import load as load_reference
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from pipeline import fit_logistic, metrics, prior_direction_baseline
from price_integrity import SOURCE_FILE, SOURCE_SHA256, SOURCE_URL, COLUMNS

START, END = "2007-12-01", "2012-12-31"
PRICE = (*ISSUERS, "r1", "r5", "vol5")
PRESENCE = (*PRICE, "filed")
SEMANTIC = (*PRESENCE, *TOPICS)
PERIODS = (("2008", "2010"), ("2011", "2011"), ("2012", "2012"))


def bars(path):
    if hashlib.sha256(path.read_bytes()).hexdigest() != SOURCE_SHA256:
        raise ValueError("Unreviewed price archive")
    prices = {s: {} for s in ISSUERS}
    with gzip.open(path, "rt") as stream:
        reader = csv.DictReader(stream)
        if reader.fieldnames != COLUMNS:
            raise ValueError("Unexpected price schema")
        for row in reader:
            symbol, day = row["Ticker"], row["Date"]
            if symbol not in prices or not START <= day <= END:
                continue
            value = float(row["Adj Close"])
            if not math.isfinite(value) or value <= 0 or day in prices[symbol]:
                raise ValueError("Invalid or duplicate adjusted close")
            prices[symbol][day] = value
    dates = sorted(prices["AAPL"])
    if not dates or any(sorted(days) != dates for days in prices.values()):
        raise ValueError("Incomplete common price dates")
    return prices


def samples(prices, histories):
    dates = sorted(prices["AAPL"])
    splits = [[], [], []]
    for symbol in ISSUERS:
        if sorted(prices[symbol]) != dates:
            raise ValueError("Mismatched price sessions")
        if any(r["cik"] != ISSUERS[symbol] for r in histories[symbol]):
            raise ValueError("CIK mismatch in panel")
        aligned = align(histories[symbol], dates)
        closes = [prices[symbol][d] for d in dates]
        for i in range(5, len(dates)-1):
            today, target = dates[i:i+2]
            for part, (first, last) in zip(splits, PERIODS):
                if not first <= today[:4] <= target[:4] <= last:
                    continue
                rs = [closes[j]/closes[j-1]-1 for j in range(i-4, i+1)]
                events = aligned.get(today, [])
                counts = Counter(x["item"] for r in events for x in r["labels"])
                f = {c: counts[c] for c in TOPICS}
                f.update({s: int(s == symbol) for s in ISSUERS})
                f.update(r1=rs[-1], r5=closes[i]/closes[i-5]-1, vol5=float(np.std(rs)),
                         filed=int(bool(events)))
                part.append(dict(symbol=symbol, date=today, target=target, features=f,
                                 previous_direction=int(rs[-1] > 0), y=int(closes[i+1] > closes[i])))
    return [sorted(part, key=lambda r: (r["date"], r["symbol"])) for part in splits]


def paired(differences):
    # Each input is the same-date mean over the fixed panel.
    n = len(differences)
    rng = np.random.default_rng(152)
    starts = rng.integers(n, size=(2000, math.ceil(n/5)))
    indexes = ((starts[:, :, None] + np.arange(5)) % n).reshape(2000, -1)[:, :n]
    return dict(delta=float(np.mean(differences)),
                interval95=np.quantile(np.asarray(differences)[indexes].mean(axis=1), [.025,.975]).tolist())


def evaluate(train, valid, hold):
    for part, (lo, hi) in zip((train, valid, hold), PERIODS):
        keys = [(r["date"], r["symbol"]) for r in part]
        if (keys != sorted(set(keys)) or any(s not in ISSUERS for _, s in keys)
                or any(not (lo <= r["date"][:4] <= r["target"][:4] <= hi
                            and r["date"] < r["target"]) for r in part)):
            raise ValueError("Invalid issuer-date panel or split boundary")
        by_day = Counter(r["date"] for r in part)
        if len(by_day) < 100 or any(v != len(ISSUERS) for v in by_day.values()):
            raise ValueError("Insufficient common panel")
    p = (1+sum(r["y"] for r in train))/(2+len(train))
    predictions = {"constant": np.full(len(hold), p), "prior": prior_direction_baseline(train, hold)}
    for model, cols in (("price", PRICE), ("presence", PRESENCE), ("semantic", SEMANTIC)):
        predictions[model] = fit_logistic(train, valid, hold, cols)
    y = np.array([r["y"] for r in hold])
    def scores(ix):
        return {m: metrics([hold[i] for i in ix], values[ix]) for m, values in predictions.items()}
    comparisons = {}
    for base in ("price", "presence"):
        loss = (predictions["semantic"]-y)**2 - (predictions[base]-y)**2
        comparisons[base] = paired(loss.reshape(-1, len(ISSUERS)).mean(axis=1))
    return dict(models=scores(list(range(len(y)))), paired_brier=comparisons,
                by_issuer={s: scores([i for i,r in enumerate(hold) if r["symbol"] == s]) for s in ISSUERS},
                incremental_evidence=all(c["interval95"][1] < 0 for c in comparisons.values()),
                splits=[dict(rows=len(part), start=part[0]["date"], end=part[-1]["date"],
                             common_observed_dates=len(part)//len(ISSUERS),
                             semantic_positive_rows=sum(any(r["features"][c] for c in TOPICS) for r in part),
                             filing_positive_rows=sum(r["features"]["filed"] for r in part),
                             topic_counts={c:sum(r["features"][c] for r in part) for c in TOPICS})
                        for part in (train, valid, hold)])


def run(reference_file, price_path=SOURCE_FILE):
    prices = bars(price_path)
    histories, sources = load_reference(reference_file, START, END)
    for s in ISSUERS:
        # Annual and quarterly coverage sanity check. No imputation from an empty feed.
        for year in range(2008, 2013):
            forms = Counter(r["form"] for r in histories[s] if r["filed"].startswith(str(year)))
            if forms["10-K"] < 1 or forms["10-Q"] < 3:
                raise ValueError(f"Incomplete periodic filing coverage for {s} {year}")
    metadata = {}
    for symbol, rows in histories.items():
        current = [r for r in rows if not r["periodic"]]
        metadata[symbol] = dict(original_forms=dict(Counter(r["form"] for r in rows)),
            item_mentions=dict(Counter(c for r in current for c in r["items"])),
            missing_items=sum(r["missing_items"] for r in current),
            exhibit_only=sum(r["items"] == ["9.01"] for r in current),
            unknown_codes=dict(Counter(c for r in current for c in r["unknown_items"])),
            tagged_8k=sum(bool(r["labels"]) for r in current),
            materiality_unassessed=len(rows), polarity_unknown=len(rows))
    result = evaluate(*samples(prices, histories))
    dates = sorted(prices["AAPL"])
    for split, (lo, hi) in zip(result["splits"], PERIODS):
        candidates = sum(lo <= a[:4] <= b[:4] <= hi for a,b in zip(dates, dates[1:])) * len(ISSUERS)
        split.update(candidate_rows=candidates, coverage_of_observed_candidates=split["rows"]/candidates)
    return dict(metadata=metadata, strategy="preregistered original filings only",
                python=platform.python_version(), numpy=np.__version__,
                status="RETROSPECTIVE_NOT_PIT", version=VERSION, sources=sources,
                issuers=ISSUERS, price_url=SOURCE_URL, price_sha256=SOURCE_SHA256, protocol_sha256=hashlib.sha256(
                    Path(__file__).with_name("SEMANTIC_PROTOCOL.md").read_bytes()).hexdigest(),
                **result)


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("filings_parquet", type=Path)
    try:
        print(json.dumps(run(p.parse_args().filings_parquet), indent=2, sort_keys=True))
    except (ValueError, OSError, KeyError, ImportError) as exc:
        p.exit(1, f"Panel blocked: {exc}\n")

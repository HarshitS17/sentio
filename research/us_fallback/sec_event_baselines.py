import json
import hashlib
from pathlib import Path
from bisect import bisect_left
from collections import Counter
from datetime import date, datetime, timedelta, timezone

import price_baselines as price

root = Path("research")
data = root / "data/us_fallback"
output = root / "output/us_fallback"

raw, source = price.read_bytes(data / "aapl.us.txt", "AAPL")

if source["ticker_blob_sha1"] != price.MIRROR_BLOB_SHA:
    raise ValueError("Price checksum mismatch")

records, issues, _ = price.load_prices(raw)

if any(price.TRAIN_START <= p["date"] <= price.TEST_END for p in issues):
    raise ValueError("Invalid price observations")

train = price.examples(records, price.TRAIN_START, price.TRAIN_END)
test = price.examples(records, price.TEST_START, price.TEST_END)

assert (len(train), len(test)) == (251, 216)

sec_raw = (data / "aapl_sec_submissions.json").read_bytes()
sec = json.loads(sec_raw)

assert str(sec["cik"]).zfill(10) == "0000320193"

r = sec["filings"]["recent"]
fields = ["form", "filingDate", "acceptanceDateTime", "accessionNumber"]

assert all(len(r[k]) == len(r["form"]) for k in fields)
assert min(r["filingDate"]) <= "2015-12-01"
assert max(r["filingDate"]) >= "2017-11-09"

sessions = [x["date"] for x in records]
event_days = Counter()
events = []
seen = set()

for form, filed, accepted, accession in zip(*(r[k] for k in fields)):
    if form not in {"8-K", "10-K", "10-Q"}:
        continue
    if not "2015-12-01" <= filed <= price.TEST_END:
        continue

    stamp = datetime.fromisoformat(accepted.replace("Z", "+00:00"))

    if stamp.tzinfo is None or not accession or accession in seen:
        raise ValueError("Invalid filing timestamp or accession")

    seen.add(accession)

    ready = max(
        stamp.astimezone(timezone.utc).date(),
        date.fromisoformat(filed)
    ) + timedelta(days=2)

    i = bisect_left(sessions, ready.isoformat())

    if i < len(sessions):
        event_days[sessions[i]] += 1
        events.append({
            "form": form,
            "accession": accession,
            "accepted": accepted,
            "eligible_session": sessions[i]
        })

for row in train + test:
    row["event"] = int(event_days[row["asof_date"]] > 0)

train_events = sum(x["event"] for x in train)
test_events = sum(x["event"] for x in test)

assert train_events > 0 and test_events > 0

baseline = price.evaluate(train, test)

p0 = (sum(x["up"] for x in train) + 1) / (len(train) + 2)

prior = {}
for k in (0, 1):
    group = [x["up"] for x in train if x["prev_up"] == k]
    prior[k] = (sum(group) + 1) / (len(group) + 2)

def evaluate(combined):
    probabilities = []

    for row in test:
        group = [
            x["up"] for x in train
            if x["event"] == row["event"]
            and (not combined or x["prev_up"] == row["prev_up"])
        ]

        base = prior[row["prev_up"]] if combined else p0
        probabilities.append((sum(group) + 20 * base) / (len(group) + 20))

    return {
        "brier": sum(price.brier(x["up"], p)
                     for x, p in zip(test, probabilities)) / len(test),
        "log_loss": sum(price.logloss(x["up"], p)
                        for x, p in zip(test, probabilities)) / len(test),
        "directional_accuracy": sum(
            int((p >= 0.5) == bool(x["up"]))
            for x, p in zip(test, probabilities)
        ) / len(test)
    }

report = {
    "status": "EXPLORATORY_RETROSPECTIVE_NOT_PIT",
    "train_examples": len(train),
    "holdout_examples": len(test),
    "train_filing_positive_days": train_events,
    "holdout_filing_positive_days": test_events,
    "sec_sha256": hashlib.sha256(sec_raw).hexdigest(),
    "price_source": source,
    "delay_calendar_days": 2,
    "shrinkage_pseudo_observations": 20,
    "constant_baseline": baseline["baseline"],
    "price_only": baseline["last_return_sign"],
    "sec_only": evaluate(False),
    "combined": evaluate(True),
    "limitations": [
        "Retrospective adjusted prices; no verified PIT availability.",
        "Filing presence only; no sentiment or filing text evaluated.",
        "Single issuer, sparse events, exploratory comparison."
    ],
    "events": events
}

output.mkdir(parents=True, exist_ok=True)
path = output / "aapl_2017_sec_events.json"
path.write_text(json.dumps(report, indent=2))

print(json.dumps({k: v for k, v in report.items() if k != "events"}, indent=2))
print("Report saved:", path)

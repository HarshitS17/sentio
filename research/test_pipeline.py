"""Deterministic synthetic fixtures; these results are never market evidence."""
import csv
import hashlib
import json
import math
import tempfile
import unittest
from datetime import datetime, time, timedelta, timezone
from pathlib import Path
from zoneinfo import ZoneInfo
import numpy as np

from pipeline import (InsufficientData, PRICE, authorize, build_samples, evaluate, fit_logistic,
                      metrics, prior_direction_baseline, run, select_bar, sessions, split_dates,
                      validate_manifest, visible_stories)
from nse_calendar import build as build_calendar, verify as verify_calendar


_TEMP = tempfile.TemporaryDirectory()
_ROOT = Path(_TEMP.name)
_EVIDENCE = _ROOT / "calendar-evidence.txt"
_EVIDENCE.write_text("SYNTHETIC TEST CALENDAR ONLY\n")
_EXCEPTIONS = Path(__file__).resolve().parents[1] / "src/test/resources/synthetic-nse/calendar.csv"
_SPEC = {"segment": "NSE_CM", "dataset_kind": "SYNTHETIC", "start_date": "2026-01-01",
         "end_date": "2026-07-31", "reviewed_through": "2026-07-31",
         "weekday_rule_source": "fixture", "sources": {"fixture": {
             "url": "https://example.invalid/calendar", "file": str(_EVIDENCE),
             "sha256": hashlib.sha256(_EVIDENCE.read_bytes()).hexdigest()}},
         "events": [{"date": row["date"], "status": row["status"], "source_id": "fixture"}
                    for row in csv.DictReader(_EXCEPTIONS.open()) if row["date"] <= "2026-07-31"]}
(_ROOT / "calendar-spec.json").write_text(json.dumps(_SPEC))
build_calendar(_ROOT / "calendar-spec.json", _ROOT / "calendar")
CALENDAR = _ROOT / "calendar/calendar.csv"
CALENDAR_MANIFEST = _ROOT / "calendar/calendar_manifest.json"
KEY = "NSE_EQ|INE002A01018"


def fixture(calendar=CALENDAR):
    days = sessions(calendar)[:110]
    bars = []
    news = []
    for i, day in enumerate(days):
        close = 100 + i * 0.1 + (i % 7) * 0.2
        bar_ready = datetime.combine(day, time(17), ZoneInfo("Asia/Kolkata")).astimezone(timezone.utc)
        bars.append({"security_key": KEY, "session_date": day.isoformat(),
                     "revision_id": f"bar{i}-1", "supersedes_revision_id": "",
                     "close_price": str(close), "adjusted_close": str(close),
                     "adjustment_status": "VERIFIED", "quality": "VERIFIED",
                     "license_status": "SELF_CREATED_SYNTHETIC",
                     "provider": "SYNTHETIC", "source_url": "https://example.invalid/bars",
                     "adjustment_method": "synthetic identity for fixture only",
                     "adjustment_factor": "1", "corporate_action_ref": "synthetic fixture",
                     "corporate_action_ambiguous": "false",
                     "available_at": bar_ready.isoformat(), "first_ingested_at": bar_ready.isoformat(),
                     "adjustment_version_at": bar_ready.isoformat(),
                     "adjustment_ingested_at": bar_ready.isoformat()})
        observed = datetime.combine(day, time(12), ZoneInfo("Asia/Kolkata")).astimezone(timezone.utc)
        article = {"security_key": KEY, "article_id": f"a{i}", "story_id": f"story{i}",
                   "publisher": f"publisher{i % 3}", "provider": "SYNTHETIC",
                   "content_revision_id": f"content{i}-1", "supersedes_content_revision_id": "",
                   "source_content_hash": hashlib.sha256(f"synthetic story {i}".encode()).hexdigest(),
                   "published_at": observed.isoformat(),
                   "source_url": f"https://example.invalid/story{i}", "sentiment_model": "fixture-v1",
                   "sentiment_model_version": "fixture-v1",
                   "sentiment_revision_id": f"rev{i}-1",
                   "provider_available_at": observed.isoformat(), "first_ingested_at": observed.isoformat(),
                   "content_available_at": observed.isoformat(), "content_ingested_at": observed.isoformat(),
                   "sentiment_computed_at": observed.isoformat(),
                   "sentiment_available_at": observed.isoformat(),
                   "sentiment_ingested_at": observed.isoformat(),
                   "sentiment_model_trained_through": (observed - timedelta(days=30)).isoformat(),
                   "license_status": "SELF_CREATED_SYNTHETIC", "match_quality": "COMPANY_NAME",
                   "sentiment_score": str((i % 5 - 2) / 2)}
        news.append(article)
    return bars, news, days


class ResearchPipelineTest(unittest.TestCase):
    def test_cutoff_and_story_deduplication(self):
        bars, news, days = fixture()
        target = days[20]
        selected = news[20]
        duplicate = dict(selected, article_id="duplicate", sentiment_score="-1")
        future_ingest = dict(selected, article_id="late", story_id="late",
                             first_ingested_at=(datetime.fromisoformat(selected["first_ingested_at"])
                                                + timedelta(days=2)).isoformat())
        unknown_availability = dict(selected, article_id="unknown", story_id="unknown",
                                    provider_available_at="")
        future_score = dict(selected, article_id="future-score", story_id="future-score",
                            sentiment_available_at=(datetime.fromisoformat(selected["first_ingested_at"])
                                                    + timedelta(days=2)).isoformat())
        future_model = dict(selected, article_id="future-model", story_id="future-model",
                            sentiment_model_trained_through=(datetime.fromisoformat(selected["first_ingested_at"])
                                                             + timedelta(days=2)).isoformat())
        baseline = next(row for row in build_samples(bars, news, CALENDAR) if row["date"] == target.isoformat())
        altered = next(row for row in build_samples(bars, news + [duplicate, future_ingest,
                                                                 unknown_availability, future_score,
                                                                 future_model], CALENDAR)
                       if row["date"] == target.isoformat())
        self.assertEqual(baseline["features"], altered["features"])
        self.assertEqual(baseline["cutoff"],
                         datetime.combine(target, time(18), ZoneInfo("Asia/Kolkata"))
                         .astimezone(timezone.utc).isoformat())

    def test_quality_and_missing_session_reject_labels(self):
        bars, news, days = fixture()
        baseline = {r["date"] for r in build_samples(bars, news, CALENDAR)}
        self.assertIn(days[20].isoformat(), baseline)
        broken = [dict(row) for row in bars]
        broken[21]["adjustment_status"] = "UNRESOLVED_CORPORATE_ACTIONS"
        self.assertNotIn(days[20].isoformat(), {r["date"] for r in build_samples(broken, news, CALENDAR)})
        absent = [row for row in bars if row["session_date"] != days[21].isoformat()]
        self.assertNotIn(days[20].isoformat(), {r["date"] for r in build_samples(absent, news, CALENDAR)})
        nonfinite = [dict(row) for row in bars]
        nonfinite[21]["adjusted_close"] = "Infinity"
        self.assertNotIn(days[20].isoformat(), {r["date"] for r in build_samples(nonfinite, news, CALENDAR)})
        sample = next(r for r in build_samples(bars, news, CALENDAR) if r["date"] == days[20].isoformat())
        self.assertEqual(sample["next_date"], days[21].isoformat())
        self.assertEqual(sample["y"], int(float(bars[21]["adjusted_close"]) >
                                          float(bars[20]["adjusted_close"])))
        self.assertEqual(set(("return_1", "return_3", "return_5")) & set(sample["features"]),
                         {"return_1", "return_3", "return_5"})
        flat = [dict(row) for row in bars]
        flat[21]["adjusted_close"] = flat[20]["adjusted_close"]
        self.assertNotIn(days[20].isoformat(), {r["date"] for r in build_samples(flat, news, CALENDAR)})
        closed = bars + [dict(bars[20], session_date="2026-01-26")]
        with self.assertRaisesRegex(ValueError, "outside verified"):
            build_samples(closed, news, CALENDAR)
        holiday_eve = next(r for r in build_samples(bars, news, CALENDAR)
                           if r["date"] == "2026-01-23")
        self.assertEqual(holiday_eve["next_date"], "2026-01-27")

    def test_bar_availability_and_adjustment_revision_gate(self):
        bars, news, days = fixture()
        changed = [dict(row) for row in bars]
        changed[20]["first_ingested_at"] = "2026-12-01T00:00:00Z"
        self.assertNotIn(days[20].isoformat(),
                         {r["date"] for r in build_samples(changed, news, CALENDAR)})
        changed = [dict(row) for row in bars]
        changed[20]["available_at"] = "2026-12-01T00:00:00Z"
        self.assertNotIn(days[20].isoformat(),
                         {r["date"] for r in build_samples(changed, news, CALENDAR)})
        changed = [dict(row) for row in bars]
        changed[20]["adjustment_version_at"] = "2026-12-01T00:00:00Z"
        self.assertNotIn(days[20].isoformat(),
                         {r["date"] for r in build_samples(changed, news, CALENDAR)})
        self.assertNotIn(days[19].isoformat(),
                         {r["date"] for r in build_samples(changed, news, CALENDAR)})
        changed = [dict(row) for row in bars]
        changed[20]["adjustment_ingested_at"] = "2026-12-01T00:00:00Z"
        self.assertNotIn(days[20].isoformat(),
                         {r["date"] for r in build_samples(changed, news, CALENDAR)})

    def test_late_ingested_older_revision_does_not_displace_newer_source_version(self):
        bars, news, _ = fixture()
        cutoff = datetime(2026, 2, 2, 12, 30, tzinfo=timezone.utc)
        current = bars[20]
        newer = dict(current, revision_id="newer-price", adjusted_close="99",
                     adjustment_version_at="2026-02-02T12:00:00Z",
                     adjustment_ingested_at="2026-02-02T12:00:00Z")
        late_old = dict(current, revision_id="late-old-price", adjusted_close="98",
                        adjustment_version_at="2026-02-02T11:45:00Z",
                        adjustment_ingested_at="2026-02-02T12:20:00Z")
        self.assertEqual(select_bar([current, newer, late_old], cutoff)["revision_id"],
                         "newer-price")
        article = news[20]
        newer_score = dict(article, sentiment_revision_id="newer-score", sentiment_score="0.8",
                           sentiment_computed_at="2026-02-02T11:00:00Z",
                           sentiment_available_at="2026-02-02T11:00:00Z",
                           sentiment_ingested_at="2026-02-02T11:00:00Z")
        late_old_score = dict(article, sentiment_revision_id="late-old-score", sentiment_score="-0.8",
                              sentiment_computed_at="2026-02-02T10:00:00Z",
                              sentiment_available_at="2026-02-02T10:00:00Z",
                              sentiment_ingested_at="2026-02-02T12:20:00Z")
        self.assertEqual(visible_stories([article, newer_score, late_old_score], cutoff)[0][0]
                         ["sentiment_revision_id"], "newer-score")

    def test_revised_sentiment_is_point_in_time(self):
        bars, news, days = fixture()
        target = days[20].isoformat()
        baseline = {row["date"]: row for row in build_samples(bars, news, CALENDAR)}
        original = news[20]
        revised_time = (datetime.fromisoformat(original["sentiment_available_at"])
                        + timedelta(hours=5)).isoformat()
        revised = dict(original, sentiment_revision_id="rev20-2", sentiment_score="1",
                       sentiment_computed_at=revised_time, sentiment_available_at=revised_time,
                       sentiment_ingested_at=revised_time)
        future_time = (datetime.fromisoformat(original["sentiment_available_at"])
                       + timedelta(days=1)).isoformat()
        after_cutoff = dict(revised, sentiment_computed_at=future_time,
                            sentiment_available_at=future_time, sentiment_ingested_at=future_time)
        earlier = {row["date"]: row for row in build_samples(bars, news + [after_cutoff], CALENDAR)}
        self.assertEqual(earlier[target]["features"], baseline[target]["features"])
        self.assertNotEqual(earlier[days[21].isoformat()]["features"]["news_mean"],
                            baseline[days[21].isoformat()]["features"]["news_mean"])
        updated = {row["date"]: row for row in build_samples(bars, news + [revised], CALENDAR)}
        self.assertNotEqual(updated[target]["features"]["news_mean"],
                            baseline[target]["features"]["news_mean"])
        self.assertEqual(updated[target]["features"]["news_count"],
                         baseline[target]["features"]["news_count"])
        conflicting = dict(revised, sentiment_revision_id="rev20-3", sentiment_score="-1")
        with self.assertRaisesRegex(ValueError, "Ambiguous sentiment revision"):
            build_samples(bars, news + [revised, conflicting], CALENDAR)

    def test_late_news_enters_only_after_score_is_usable(self):
        bars, news, days = fixture()
        original = news[20]
        usable = datetime.fromisoformat(original["first_ingested_at"]) + timedelta(days=1)
        delayed = dict(original, article_id="delayed", story_id="delayed-story",
                       sentiment_revision_id="delayed-rev", sentiment_score="1",
                       content_revision_id="delayed-content", sentiment_computed_at=usable.isoformat(),
                       sentiment_available_at=usable.isoformat(), sentiment_ingested_at=usable.isoformat())
        baseline = {row["date"]: row for row in build_samples(bars, news, CALENDAR)}
        added = {row["date"]: row for row in build_samples(bars, news + [delayed], CALENDAR)}
        self.assertEqual(added[days[20].isoformat()]["features"],
                         baseline[days[20].isoformat()]["features"])
        self.assertEqual(added[days[21].isoformat()]["features"]["news_count"],
                         baseline[days[21].isoformat()]["features"]["news_count"] + 1)

    def test_recency_uses_publication_age_not_late_ingestion_age(self):
        bars, news, days = fixture()
        recent = dict(news[20], sentiment_score="-1")
        old_time = (datetime.fromisoformat(recent["published_at"]) - timedelta(days=10)).isoformat()
        old = dict(recent, article_id="old", story_id="old-story", sentiment_revision_id="old-rev",
                   published_at=old_time, provider_available_at=old_time, sentiment_score="1")
        sample = next(row for row in build_samples(bars, [recent, old], CALENDAR)
                      if row["date"] == days[20].isoformat())
        self.assertEqual(sample["features"]["news_mean"], 0)
        self.assertLess(sample["features"]["news_recency"], 0)

    def test_syndicated_story_is_order_invariant(self):
        bars, news, days = fixture()
        syndication = dict(news[20], article_id="syndicated", publisher="other-publisher",
                           content_revision_id="syndicated-content",
                           sentiment_revision_id="syndicated-rev", sentiment_score="1")
        first = {row["date"]: row for row in build_samples(bars, news + [syndication], CALENDAR)}
        second = {row["date"]: row for row in build_samples(bars, [syndication] + news, CALENDAR)}
        self.assertEqual(first[days[20].isoformat()]["features"],
                         second[days[20].isoformat()]["features"])
        self.assertEqual(first[days[20].isoformat()]["features"]["news_count"],
                         next(row for row in build_samples(bars, news, CALENDAR)
                              if row["date"] == days[20].isoformat())["features"]["news_count"])

    def test_duplicate_bar_versions_are_not_silently_selected(self):
        bars, news, _ = fixture()
        with self.assertRaisesRegex(ValueError, "Multiple price providers"):
            build_samples(bars + [dict(bars[20], provider="OTHER")], news, CALENDAR)

    def test_pending_special_session_rejects_crossing_window(self):
        with tempfile.TemporaryDirectory() as folder:
            calendar = Path(folder) / "calendar.csv"
            calendar.write_text(CALENDAR.read_text().replace(
                "2026-03-16,REGULAR,fixture", "2026-03-16,SPECIAL_PENDING,fixture"))
            bars, news, _ = fixture()
            with self.assertRaisesRegex(ValueError, "outside verified"):
                build_samples(bars, news, calendar)
            bars = [bar for bar in bars if bar["session_date"] != "2026-03-16"]
            dates = {r["date"] for r in build_samples(bars, news, calendar)}
            self.assertNotIn("2026-03-13", dates)
            self.assertNotIn("2026-03-17", dates)

    def test_complete_historical_calendar_requires_every_date(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "complete.csv"
            start = datetime(2024, 1, 1).date()
            with path.open("w", newline="") as stream:
                writer = csv.writer(stream)
                writer.writerow(("date", "status"))
                for i in range(100):
                    day = start + timedelta(days=i)
                    writer.writerow((day.isoformat(), "REGULAR" if day.weekday() < 5 else "CLOSED"))
            days = sessions(path)
            self.assertGreater(len(days), 30)
            bars, news, _ = fixture()
            # The 2026 fixture cannot silently use a 2024 calendar.
            with self.assertRaisesRegex(ValueError, "outside verified"):
                build_samples(bars, news, path)
            lines = path.read_text().splitlines()
            path.write_text("\n".join(lines[:10] + lines[11:]) + "\n")
            with self.assertRaisesRegex(ValueError, "omits"):
                sessions(path)

    def test_splits_purge_boundary_labels_and_are_deterministic(self):
        bars, news, _ = fixture()
        samples = build_samples(bars, news, CALENDAR)
        train, valid, holdout = split_dates(samples)
        self.assertLess(max(r["next_date"] for r in train), min(r["date"] for r in valid))
        self.assertLess(max(r["next_date"] for r in valid), min(r["date"] for r in holdout))
        self.assertEqual(evaluate(samples), evaluate(samples))
        self.assertEqual(set(evaluate(samples)["models"]),
                         {"frequency", "previous_direction", "price_only", "news_only", "combined"})

    def test_all_symbols_share_date_splits_and_sparse_data_rejects(self):
        bars, news, _ = fixture()
        one = build_samples(bars, news, CALENDAR)
        two = [dict(row, symbol="SECOND") for row in one]
        combined = sorted(one + two, key=lambda row: (row["date"], row["symbol"]))
        train, valid, holdout = split_dates(combined)
        parts = [{r["date"] for r in block} for block in (train, valid, holdout)]
        self.assertFalse(parts[0] & parts[1] or parts[1] & parts[2] or parts[0] & parts[2])
        self.assertEqual({r["symbol"] for r in holdout}, {"RELIANCE", "SECOND"})
        with self.assertRaises(InsufficientData):
            split_dates(one[:50])
        with self.assertRaises(InsufficientData):
            split_dates([dict(row, y=1) for row in one])
        candidates = [("RELIANCE", row["date"]) for row in one]
        candidates += [("SECOND", row["date"]) for row in one]
        evaluated = evaluate(one, candidates)
        self.assertEqual(evaluated["per_symbol"]["SECOND"]["count"], 0)
        self.assertEqual(evaluated["per_symbol"]["SECOND"]["coverage"], 0)
        self.assertLess(evaluated["holdout_coverage"], 1)
        candidate_dates = [day for _, day in candidates]
        original_boundary = min(row["date"] for row in split_dates(one, candidate_dates)[2])
        missing = [row for row in one if row["date"] != original_boundary]
        fixed_dates = sorted(set(candidate_dates))
        expected_boundary = fixed_dates[int(len(fixed_dates) * .8)]
        self.assertEqual(evaluated["split"]["holdout_dates"][0], expected_boundary)
        self.assertGreaterEqual(min(row["date"] for row in split_dates(missing, candidate_dates)[2]),
                                expected_boundary)

    def test_metrics_match_hand_calculation(self):
        rows = [{"y": 0}, {"y": 1}]
        result = metrics(rows, np.array([.25, .75]))
        self.assertEqual(result["brier"], .0625)
        self.assertAlmostEqual(result["log_loss"], -math.log(.75), places=12)
        self.assertEqual(result["accuracy"], 1.0)
        self.assertEqual([band["range"] for band in result["calibration"]],
                         [[.2, .4], [.6, .8]])
        self.assertEqual(metrics(rows, np.array([.5, .5]))["brier"], .25)
        boundaries = metrics([{"y": 0}] * 5, np.array([.2, .4, .6, .8, 1.0]))
        self.assertEqual([band["range"] for band in boundaries["calibration"]],
                         [[.2, .4], [.4, .6], [.6, .8], [.8, 1.0]])
        with self.assertRaises(ValueError):
            metrics(rows, np.array([.25, 1.1]))
        with self.assertRaises(ValueError):
            metrics(rows, np.array([[.25], [.75]]))
        prior = prior_direction_baseline(
            [{"previous_direction": 1, "y": 1}, {"previous_direction": 1, "y": 0},
             {"previous_direction": 0, "y": 0}],
            [{"previous_direction": 1, "y": 0}, {"previous_direction": 0, "y": 1}])
        np.testing.assert_array_equal(prior, [.5, 1 / 3])

    def test_holdout_labels_and_other_rows_do_not_fit_models(self):
        bars, news, _ = fixture()
        train, valid, holdout = split_dates(build_samples(bars, news, CALENDAR))
        original = fit_logistic(train, valid, holdout, PRICE)
        changed_labels = [dict(row, y=1 - row["y"]) for row in holdout]
        np.testing.assert_array_equal(original,
                                      fit_logistic(train, valid, changed_labels, PRICE))
        changed_one_feature = [dict(row, features=dict(row["features"])) for row in holdout]
        changed_one_feature[0]["features"]["return_1"] += 100
        altered = fit_logistic(train, valid, changed_one_feature, PRICE)
        np.testing.assert_array_equal(original[1:], altered[1:])

    def test_full_synthetic_experiment_matches_frozen_numbers(self):
        # A fictional timeline preserves the frozen regression's elapsed-day gaps.
        # Recency weights depend on these gaps. No exchange calendar is implied.
        start = datetime(2000, 1, 6).date()
        breaks = {14, 25, 61, 84, 89, 92, 103, 120, 147}
        calendar = _ROOT / "synthetic-regression.csv"
        with calendar.open("w", newline="") as stream:
            writer = csv.writer(stream)
            writer.writerow(["date", "status"])
            for offset in range(170):
                day = start + timedelta(days=offset)
                closed = day.weekday() >= 5 or offset in breaks
                writer.writerow([day, "CLOSED" if closed else "REGULAR"])
        bars, news, _ = fixture(calendar)
        result = evaluate(build_samples(bars, news, calendar))
        expected = {
            "frequency": (.12253968253968257, .41050115462661485, .8571428571428571),
            "previous_direction": (.12023673274846453, .3998412734556472, .8571428571428571),
            "price_only": (.07291836675902758, .20404059364431198, .8571428571428571),
            "news_only": (.12249059120929215, .4101730594253363, .8571428571428571),
            "combined": (.07006566577457574, .20038120671120085, .8571428571428571),
        }
        self.assertEqual(result["split"]["holdout_dates"], ["2000-05-19", "2000-06-19"])
        for model, (brier, loss, accuracy) in expected.items():
            with self.subTest(model=model):
                actual = result["models"][model]
                self.assertEqual(actual["count"], 21)
                self.assertAlmostEqual(actual["brier"], brier, places=8)
                self.assertAlmostEqual(actual["log_loss"], loss, places=8)
                self.assertAlmostEqual(actual["accuracy"], accuracy, places=8)

    def test_data_use_policy(self):
        source = {"license_status": "SELF_CREATED_SYNTHETIC",
                  "source_url": "https://example.invalid/fixture",
                  "permitted_operations": ["read", "train", "evaluate"]}
        manifest = {"mode": "RESEARCH", "dataset_kind": "SYNTHETIC",
                    "sources": {"SYNTHETIC": source}}
        validate_manifest(manifest)
        with self.assertRaises(ValueError):
            authorize(source, "display", "PUBLIC")
        with self.assertRaises(ValueError):
            authorize(source, "commercialize_model", "RESEARCH")
        with self.assertRaises(ValueError):
            validate_manifest(dict(manifest, dataset_kind="REAL"))
        with self.assertRaises(ValueError):
            validate_manifest(dict(manifest, mode="PUBLIC"))

    def test_cli_artifacts_label_synthetic_and_hash_inputs(self):
        bars, news, _ = fixture()
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for name, rows in (("bars", bars), ("news", news)):
                with (root / f"{name}.csv").open("w", newline="") as stream:
                    writer = csv.DictWriter(stream, fieldnames=rows[0].keys())
                    writer.writeheader()
                    writer.writerows(rows)
            manifest = {"mode": "RESEARCH", "dataset_kind": "SYNTHETIC",
                        "sources": {"SYNTHETIC": {"license_status": "SELF_CREATED_SYNTHETIC",
                                                  "source_url": "https://example.invalid/fixture",
                                                  "permitted_operations": ["read", "train", "evaluate"]}},
                        "seed": 7,
                        "securities": [{"symbol": "RELIANCE", "security_key": KEY}],
                        "bars": "bars.csv", "news": "news.csv",
                        "calendar_manifest": str(CALENDAR_MANIFEST)}
            path = root / "manifest.json"
            path.write_text(json.dumps(manifest))
            first = run(path, root / "out")
            second = run(path, root / "out")
            self.assertEqual(first, second)
            self.assertTrue(first["synthetic_not_predictive_evidence"])
            self.assertGreater(first["sample_count"], 30)
            self.assertGreaterEqual(first["candidate_count"], first["sample_count"])
            self.assertLessEqual(first["coverage"], 1)
            self.assertEqual(json.loads((root / "out/report.json").read_text()), first)
            self.assertEqual(len((root / "out/samples.jsonl").read_text().splitlines()),
                             first["sample_count"])
            manifest["sources"]["SYNTHETIC"]["license_status"] = "UNVERIFIED"
            path.write_text(json.dumps(manifest))
            with self.assertRaises(ValueError):
                run(path, root / "out-invalid")
            manifest["sources"]["SYNTHETIC"]["license_status"] = "SELF_CREATED_SYNTHETIC"
            path.write_text(json.dumps(manifest))
            news_path = root / "news.csv"
            news_path.write_text(news_path.read_text().replace("sentiment_revision_id,", ""))
            with self.assertRaisesRegex(ValueError, "Missing or duplicate CSV columns"):
                run(path, root / "out-invalid")


if __name__ == "__main__":
    unittest.main()

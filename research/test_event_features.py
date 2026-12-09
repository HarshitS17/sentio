"""Synthetic point-in-time checks; no market-performance assertion."""
import unittest
import csv
import json
import tempfile
from datetime import datetime, timedelta, time
from pathlib import Path
from zoneinfo import ZoneInfo

from event_features import EVENT_SCHEMA, EVENT_FEATURES, point_in_time_events
from pipeline import build_samples, evaluate, instant, run
from test_pipeline import CALENDAR, CALENDAR_MANIFEST, KEY, fixture


def classified(row, at=None, version="headline-rules-1", category="EARNINGS_RESULTS"):
    at = at or row["content_ingested_at"]
    common = {"article_id": row["article_id"], "security_key": KEY,
              "classified_at": at, "ingested_at": at}
    entity = common | {"resolver_version": "pilot-rules-1", "quality": "STRONG",
                       "role": "PRIMARY", "ambiguous": "false"}
    run = common | {"classifier_version": version, "event_count": "1",
                    "classified_headline": row["headline"],
                    "classified_story_id": row["story_id"],
                    "classified_source_url": row["source_url"]}
    event = common | {"classifier_version": version, "category": category,
                      "evidence_offset": "0", "status": "REPORTED"}
    return entity, run, event


class EventFeatureTest(unittest.TestCase):
    def setUp(self):
        self.bars, self.news, self.days = fixture()
        for row in self.news:
            row["headline"] = "Synthetic fixture headline"
            row["research_link_attested_at"] = row["content_ingested_at"]
        self.focus = self.news[20]
        self.cutoff = datetime.combine(self.days[20], time(18), ZoneInfo("Asia/Kolkata"))
        self.cutoff = self.cutoff.astimezone(ZoneInfo("UTC"))
        self.window = self.cutoff - timedelta(days=6)

    def features(self, entities, runs, events, news=None, cutoff=None):
        return point_in_time_events(news or [self.focus], entities, runs, events, KEY,
                                    self.window, cutoff or self.cutoff, instant)

    def test_all_availability_clocks_gate_events(self):
        e, r, v = classified(self.focus)
        baseline = self.features([e], [r], [v])
        self.assertEqual(baseline["earnings_event_count"], 1)
        self.assertEqual(baseline["event_story_count"], 1)
        self.assertEqual(baseline["distinct_publisher_count"], 1)
        self.assertEqual(self.features([dict(e, ingested_at="2026-11-19T00:00:00Z")], [r], [v])
                         ["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [dict(r, ingested_at="2026-11-19T00:00:00Z")], [v])
                         ["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [r], [dict(v, ingested_at="2026-11-19T00:00:00Z")])
                         ["earnings_event_count"], 0)
        delayed = dict(self.focus, content_ingested_at="2026-11-19T00:00:00Z")
        self.assertEqual(self.features([e], [r], [v], [delayed])["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [r], [v], [dict(self.focus, headline="Changed headline")])
                         ["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [r], [v], [dict(self.focus, story_id="changed-story")])
                         ["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [r], [v], [dict(self.focus,
                         source_url="https://example.invalid/changed")])["earnings_event_count"], 0)
        revised_at = (datetime.fromisoformat(self.focus["content_ingested_at"])
                      + timedelta(minutes=30)).isoformat()
        changed_content = dict(self.focus, content_revision_id="changed-content",
                               content_available_at=revised_at, content_ingested_at=revised_at,
                               research_link_attested_at="")
        self.assertEqual(self.features([e], [r], [v], [self.focus, changed_content])
                         ["earnings_event_count"], 0)

    def test_retrospective_classifier_never_enters_old_forecast(self):
        article = dict(self.focus, article_id="old", story_id="old-story",
                       content_revision_id="old-content", headline="Old synthetic headline")
        old = "2022-04-01T08:00:00Z"
        for name in ("published_at", "provider_available_at", "first_ingested_at",
                     "content_available_at", "content_ingested_at"):
            article[name] = old
        article["research_link_attested_at"] = old
        entity, run, event = classified(article, at="2026-11-19T08:00:00Z")
        earlier = point_in_time_events([article], [entity], [run], [event], KEY,
                    datetime.fromisoformat("2022-03-31T00:00:00+00:00"),
                    datetime.fromisoformat("2022-04-01T18:00:00+00:00"), instant)
        self.assertEqual(earlier["earnings_event_count"], 0)
        later = point_in_time_events([article], [entity], [run], [event], KEY,
                    datetime.fromisoformat("2026-11-18T00:00:00+00:00"),
                    datetime.fromisoformat("2026-11-19T18:00:00+00:00"), instant)
        self.assertEqual(later["earnings_event_count"], 1)

    def test_zero_event_revision_replaces_prior_version(self):
        e, r, v = classified(self.focus)
        later = (self.cutoff - timedelta(minutes=1)).isoformat()
        newer = dict(r, classifier_version="headline-rules-2", classified_at=later,
                     ingested_at=later, event_count="0")
        self.assertEqual(self.features([e], [r, newer], [v])["earnings_event_count"], 0)
        self.assertEqual(self.features([e], [r], [v])["earnings_event_count"], 1)
        incomplete = dict(newer, event_count="1")
        self.assertEqual(self.features([e], [r, incomplete], [v])["earnings_event_count"], 0)
        with self.assertRaisesRegex(ValueError, "Ambiguous intelligence revision"):
            self.features([e], [r, dict(r, classifier_version="same-clock-version")], [v])

    def test_syndication_deduplicates_events_but_counts_publishers(self):
        first = self.focus
        second = dict(first, article_id="syndicated", publisher="Second publisher",
                      content_revision_id="second-content")
        a, ar, av = classified(first)
        b, br, bv = classified(second)
        result = self.features([a, b], [ar, br], [av, bv], [first, second])
        self.assertEqual(result["earnings_event_count"], 1)
        self.assertEqual(result["event_story_count"], 1)
        self.assertEqual(result["distinct_publisher_count"], 2)

    def test_event_model_shares_holdout_and_preserves_five_baselines(self):
        baseline = build_samples(self.bars, self.news, CALENDAR)
        enhanced = build_samples(self.bars, self.news, CALENDAR, entities=[], runs=[], events=[])
        self.assertEqual([(r["date"], r["y"]) for r in baseline],
                         [(r["date"], r["y"]) for r in enhanced])
        self.assertEqual(set(enhanced[0]["features"]) - set(baseline[0]["features"]),
                         set(EVENT_FEATURES))
        first = evaluate(baseline)
        second = evaluate(enhanced, include_events=True)
        for name in first["models"]:
            self.assertEqual(first["models"][name], second["models"][name])
        self.assertIn("combined_events", second["models"])
        self.assertEqual(EVENT_SCHEMA, "event-features-v1")

    def test_manifest_pipeline_produces_event_model_on_same_rows(self):
        entity, classification, detection = classified(self.focus)
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            inputs = {"bars": self.bars, "news": self.news,
                      "entities": [entity], "runs": [classification], "events": [detection]}
            for name, rows in inputs.items():
                with (base / f"{name}.csv").open("w", newline="") as stream:
                    writer = csv.DictWriter(stream, fieldnames=sorted(rows[0]))
                    writer.writeheader(); writer.writerows(rows)
            manifest = {"mode": "RESEARCH", "dataset_kind": "SYNTHETIC",
                        "sources": {"SYNTHETIC": {"source_url": "https://example.invalid/fixture",
                            "license_status": "SELF_CREATED_SYNTHETIC",
                            "permitted_operations": ["read", "train", "evaluate"]}},
                        "securities": [{"symbol": "RELIANCE", "security_key": KEY}],
                        "calendar_manifest": str(CALENDAR_MANIFEST),
                        "event_feature_schema_version": EVENT_SCHEMA}
            manifest.update({name: f"{name}.csv" for name in inputs})
            path = base / "manifest.json"
            path.write_text(json.dumps(manifest))
            report = run(path, base / "output")
            self.assertEqual(report["event_feature_schema_version"], EVENT_SCHEMA)
            self.assertEqual(set(report["evaluation"]["models"]),
                             {"frequency", "previous_direction", "price_only", "news_only",
                              "combined", "combined_events"})
            counts = {item["count"] for item in report["evaluation"]["models"].values()}
            self.assertEqual(counts, {21})


if __name__ == "__main__":
    unittest.main()

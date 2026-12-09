"""Synthetic evidence contracts; these fixtures make no historical-data claim."""
import hashlib
import json
import tempfile
import unittest
from datetime import date
from pathlib import Path
from unittest.mock import patch

from readiness import assess
from pipeline import run


class ReadinessTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        self.paths = {name: root / f"{name}.csv" for name in ("bars", "news", "calendar")}
        for path in self.paths.values():
            path.write_text("frozen fixture\n")
        (root / "review.txt").write_text(json.dumps({topic: {
            "evidence_url": f"https://example.invalid/{topic}",
            "finding": "Synthetic unit-test evidence only"}
            for topic in ("calendar", "issuer", "adjustment", "availability",
                          "source_revisions", "rights")}))
        digest = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
        self.manifest = {
            "dataset_kind": "REAL",
            "sources": {"fixture": {"source_url": "https://example.invalid/source",
                                    "rights_attestation": "synthetic unit-test only",
                                    "license_status": "VERIFIED_FOR_RESEARCH",
                                    "permitted_operations": ["read", "train", "evaluate"]}},
            "readiness_evidence": {
                "input_sha256": {name: digest(path) for name, path in self.paths.items()},
                "review_record": "review.txt", "review_record_sha256": digest(root / "review.txt"),
                "calendar_reviewed": True, "issuer_match_reviewed": True,
                "adjustment_asof_reviewed": True, "historical_availability_reviewed": True,
                "source_revision_history_reviewed": True}}
        self.bars = [{"session_date": "2020-01-02", "available_at": "2020-01-02T21:00:00Z",
                      "first_ingested_at": "2020-01-02T21:01:00Z",
                      "adjustment_version_at": "2020-01-02T21:00:00Z",
                      "adjustment_ingested_at": "2020-01-02T21:01:00Z"}]
        self.news = [{"published_at": "2020-01-02T14:00:00Z",
                      "provider_available_at": "2020-01-02T14:01:00Z",
                      "first_ingested_at": "2020-01-02T14:02:00Z",
                      "content_available_at": "2020-01-02T14:01:00Z",
                      "content_ingested_at": "2020-01-02T14:02:00Z",
                      "sentiment_computed_at": "2020-01-02T14:03:00Z",
                      "sentiment_available_at": "2020-01-02T14:03:00Z",
                      "sentiment_ingested_at": "2020-01-02T14:04:00Z",
                      "match_quality": "COMPANY_NAME"}]

    def check(self):
        return assess(self.manifest, self.paths, self.bars, self.news, {date(2020, 1, 2)})

    def test_complete_synthetic_contract_is_eligible(self):
        self.assertEqual(self.check()["classification"], "POINT_IN_TIME_ELIGIBLE")

    def test_hash_and_rights_fail_closed(self):
        self.paths["bars"].write_text("changed\n")
        self.assertEqual(self.check()["classification"], "BLOCKED")
        self.paths["bars"].write_text("frozen fixture\n")
        self.manifest["readiness_evidence"]["review_record_sha256"] = "0" * 64
        self.assertEqual(self.check()["classification"], "BLOCKED")
        review_path = Path(self.tmp.name) / "review.txt"
        self.manifest["readiness_evidence"]["review_record_sha256"] = hashlib.sha256(
            review_path.read_bytes()).hexdigest()
        review_path.write_text("{}")
        self.manifest["readiness_evidence"]["review_record_sha256"] = hashlib.sha256(
            review_path.read_bytes()).hexdigest()
        self.assertEqual(self.check()["classification"], "BLOCKED")
        review_path.write_text(json.dumps({topic: {"evidence_url": f"https://example.invalid/{topic}",
                                                 "finding": "Synthetic unit-test evidence only"}
                                          for topic in ("calendar", "issuer", "adjustment",
                                                        "availability", "source_revisions", "rights")}))
        self.manifest["readiness_evidence"]["review_record_sha256"] = hashlib.sha256(
            review_path.read_bytes()).hexdigest()
        self.manifest["sources"]["fixture"]["rights_attestation"] = ""
        self.assertEqual(self.check()["classification"], "BLOCKED")

    def test_bokeh_is_integrity_only(self):
        self.news.clear()
        self.manifest["readiness_evidence"]["calendar_reviewed"] = False
        self.assertEqual(self.check()["classification"], "INTEGRITY_ONLY")

    def test_stocknet_is_retrospective_only(self):
        evidence = self.manifest["readiness_evidence"]
        evidence["adjustment_asof_reviewed"] = False
        evidence["historical_availability_reviewed"] = False
        evidence["source_revision_history_reviewed"] = False
        self.assertEqual(self.check()["classification"], "RETROSPECTIVE_EXPLORATORY")
        self.manifest["sources"]["fixture"]["rights_attestation"] = ""
        self.assertEqual(self.check()["classification"], "BLOCKED")

    def test_missing_or_inconsistent_clocks_and_issuer_match(self):
        self.news[0]["sentiment_ingested_at"] = ""
        self.assertEqual(self.check()["classification"], "RETROSPECTIVE_EXPLORATORY")
        self.news[0]["sentiment_ingested_at"] = "2020-01-02T14:04:00Z"
        self.bars[0]["adjustment_ingested_at"] = "2020-01-02T20:00:00Z"
        self.assertEqual(self.check()["classification"], "RETROSPECTIVE_EXPLORATORY")
        self.bars[0]["adjustment_ingested_at"] = "2020-01-02T21:01:00Z"
        self.news[0]["match_quality"] = "AMBIGUOUS"
        self.assertEqual(self.check()["classification"], "RETROSPECTIVE_EXPLORATORY")

    def test_calendar_and_evaluation_gate(self):
        self.assertEqual(assess(self.manifest, self.paths, self.bars, self.news,
                                {date(2020, 1, 3)})["classification"], "INTEGRITY_ONLY")
        manifest_path = Path(self.tmp.name) / "pipeline.json"
        manifest_path.write_text(json.dumps({"dataset_kind": "REAL", "mode": "RESEARCH",
                                             "sources": self.manifest["sources"],
                                             "bars": "bars.csv", "news": "news.csv",
                                             "calendar_manifest": "calendar.csv",
                                             "securities": [{"symbol": "FIX", "security_key": "FIX"}]}))
        self.manifest["readiness_evidence"]["adjustment_asof_reviewed"] = False
        self.bars[0].update(provider="fixture", license_status="VERIFIED_FOR_RESEARCH",
                            security_key="FIX")
        self.news[0].update(provider="fixture", license_status="VERIFIED_FOR_RESEARCH",
                            security_key="FIX")
        content = json.loads(manifest_path.read_text())
        content["readiness_evidence"] = self.manifest["readiness_evidence"]
        manifest_path.write_text(json.dumps(content))
        with patch("pipeline.validate_manifest"), patch("pipeline.verify_calendar", return_value=self.paths["calendar"]), \
                patch("pipeline.read_csv", side_effect=[self.bars, self.news]), \
                patch("pipeline.sessions", return_value=[date(2020, 1, 2)]):
            with self.assertRaisesRegex(ValueError, "RETROSPECTIVE_EXPLORATORY"):
                run(manifest_path, Path(self.tmp.name) / "out")


if __name__ == "__main__":
    unittest.main()

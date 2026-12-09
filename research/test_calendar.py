"""Synthetic evidence tests for the complete-session calendar ingestion command."""
import csv
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

from nse_calendar import build, verify


class CalendarIngestionTest(unittest.TestCase):
    def make_spec(self, root: Path) -> Path:
        evidence = root / "synthetic-evidence.txt"
        evidence.write_text("Synthetic session rule and holiday review, not exchange evidence.\n")
        spec = {"segment": "NSE_CM", "dataset_kind": "SYNTHETIC",
                "start_date": "2026-01-01", "end_date": "2026-01-12",
                "reviewed_through": "2026-01-12", "weekday_rule_source": "fixture",
                "sources": {"fixture": {"url": "https://example.invalid/calendar",
                                        "file": str(evidence),
                                        "sha256": hashlib.sha256(evidence.read_bytes()).hexdigest()}},
                "events": [{"date": "2026-01-05", "status": "CLOSED", "source_id": "fixture"},
                           {"date": "2026-01-11", "status": "SPECIAL", "source_id": "fixture"}]}
        path = root / "spec.json"
        path.write_text(json.dumps(spec))
        return path

    def test_complete_ledger_and_special_session(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            manifest = build(self.make_spec(root), root / "out")
            path = verify(root / "out/calendar_manifest.json", "SYNTHETIC")
            with path.open(newline="") as stream:
                rows = {row["date"]: row["status"] for row in csv.DictReader(stream)}
            self.assertEqual(len(rows), 12)
            self.assertEqual(rows["2026-01-05"], "CLOSED")
            self.assertEqual(rows["2026-01-11"], "SPECIAL")
            self.assertEqual(rows["2026-01-10"], "CLOSED")
            self.assertEqual(manifest["calendar_sha256"], hashlib.sha256(path.read_bytes()).hexdigest())

    def test_calendar_source_and_spec_tampering_fail_closed(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            spec = self.make_spec(root)
            build(spec, root / "out")
            manifest = root / "out/calendar_manifest.json"
            ledger = root / "out/calendar.csv"
            original = ledger.read_bytes()
            ledger.write_bytes(original.replace(b"2026-01-05,CLOSED", b"2026-01-05,REGULAR"))
            with self.assertRaisesRegex(ValueError, "ledger hash"):
                verify(manifest, "SYNTHETIC")
            ledger.write_bytes(original)
            spec.write_text(spec.read_text() + " ")
            with self.assertRaisesRegex(ValueError, "specification changed"):
                verify(manifest, "SYNTHETIC")
            spec.write_text(spec.read_text().rstrip())
            evidence = root / "synthetic-evidence.txt"
            evidence.write_text(evidence.read_text() + "amended\n")
            with self.assertRaisesRegex(ValueError, "source evidence changed"):
                verify(manifest, "SYNTHETIC")

    def test_missing_evidence_and_unofficial_real_source_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            path = self.make_spec(root)
            spec = json.loads(path.read_text())
            spec["dataset_kind"] = "REAL"
            path.write_text(json.dumps(spec))
            with self.assertRaisesRegex(ValueError, "official NSE"):
                build(path, root / "out")
            spec["dataset_kind"] = "SYNTHETIC"
            spec["events"][0]["source_id"] = "unknown"
            path.write_text(json.dumps(spec))
            with self.assertRaisesRegex(ValueError, "source evidence"):
                build(path, root / "out")


if __name__ == "__main__":
    unittest.main()

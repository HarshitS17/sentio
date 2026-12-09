"""Checks real archived price facts and the audit's fail-closed behavior."""
import tempfile
import unittest
from pathlib import Path

from price_integrity import COLUMNS, SOURCE_FILE, audit_archive, audit_rows


class PriceIntegrityTest(unittest.TestCase):
    def setUp(self):
        # SYNTHETIC prices exercise the auditor's fixed split dates and peer sessions.
        self.rows = []
        for ticker in ("AAPL", "MSFT"):
            for day, close, adjusted in [("2005-02-25", 100, 50), ("2005-02-28", 52, 52)]:
                self.rows.append(dict(zip(COLUMNS, [ticker, day, str(close), str(close+1),
                                                     str(close-1), str(close), "100", str(adjusted)])))

    def test_synthetic_split_and_peer_coverage(self):
        report = audit_rows(self.rows, COLUMNS)
        self.assertEqual(report["status"], "PASS")
        self.assertEqual(report["peer_union_session_count"], 2)
        self.assertEqual(report["split_check"]["factor_after_over_before"], 2)
        self.assertAlmostEqual(report["split_check"]["split_normalized_raw_return"], .04)

    @unittest.skipUnless(SOURCE_FILE.is_file(), "Optional pinned Bokeh archive is absent")
    def test_pinned_real_archive_and_split_arithmetic(self):
        report = audit_archive()
        self.assertEqual(report["status"], "PASS")
        self.assertEqual(report["rows_by_ticker"], {"AAPL": 3270, "MSFT": 3270})
        self.assertEqual(report["peer_union_session_count"], 3270)
        self.assertEqual(report["peer_missing_dates"], {"AAPL": [], "MSFT": []})
        self.assertAlmostEqual(report["split_check"]["factor_after_over_before"], 2)
        self.assertAlmostEqual(report["split_check"]["split_normalized_raw_return"],
                               report["split_check"]["adjusted_close_return"], places=10)
        self.assertFalse(report["strict_point_in_time_eligible"])

    def test_missing_peer_record_is_detected(self):
        rows = [r for r in self.rows if not (r["Ticker"] == "MSFT" and r["Date"] == "2005-02-28")]
        report = audit_rows(rows, COLUMNS)
        self.assertEqual(report["status"], "FAIL")
        self.assertIn("2005-02-28", report["peer_missing_dates"]["MSFT"])
        self.assertIn("MISSING_PEER_SESSION", {r["code"] for r in report["issues"]})

    def test_inconsistent_split_adjustment_is_detected(self):
        rows = [dict(r) for r in self.rows]
        row = next(r for r in rows if r["Ticker"] == "AAPL" and r["Date"] == "2005-02-25")
        row["Adj Close"] = str(float(row["Adj Close"]) * 1.1)
        report = audit_rows(rows, COLUMNS)
        self.assertIn("SPLIT_FACTOR_MISMATCH", {r["code"] for r in report["issues"]})

    def test_duplicate_date_and_invalid_price_are_detected(self):
        rows = [dict(r) for r in self.rows]
        row = next(r for r in rows if r["Ticker"] == "AAPL" and r["Date"] == "2005-02-25")
        row["Close"] = "-1"
        rows.append(dict(row))
        report = audit_rows(rows, COLUMNS)
        codes = {r["code"] for r in report["issues"]}
        self.assertIn("INVALID_PRICE", codes)
        self.assertIn("DUPLICATE_DATE", codes)
        self.assertIn("OUT_OF_ORDER", codes)

    def test_schema_and_source_hash_fail_closed(self):
        report = audit_rows(self.rows, COLUMNS[:-1])
        self.assertIn("SCHEMA_MISMATCH", {r["code"] for r in report["issues"]})
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "stocks.csv.gz"
            path.write_bytes(b"synthetic checksum mismatch")
            with self.assertRaisesRegex(ValueError, "Source SHA-256 mismatch"):
                audit_archive(path)

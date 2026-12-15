import json
import sys
import tempfile
import unittest
from datetime import date, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import sec_items as sec
import sec_panel as panel
import sec_reference as ref


class SemanticTests(unittest.TestCase):
    def test_crosswalk_exhibits_and_unknowns(self):
        tags = sec.classify("8-K", "2.02, 2.02,9.01,1.01")
        self.assertEqual(tags["labels"], [dict(item="2.02", topic="OPERATING_RESULTS",
                                              category="EARNINGS_RESULTS")])
        self.assertEqual(tags["unknown_items"], ["1.01"])
        self.assertEqual(sec.classify("8-K", "9.01")["labels"], [])
        self.assertTrue(sec.classify("8-K", "")["missing_items"])
        for code in sec.TOPICS:
            tag = sec.classify("8-K", code)
            self.assertEqual((tag["materiality"], tag["polarity"]), ("UNASSESSED", "UNKNOWN"))
        self.assertEqual(sec.classify("8-K", "5.02")["labels"][0]["category"], "OTHER")
        self.assertEqual(len(sec.classify("8-K", "5.02,5.07,9.01")["labels"]), 2)
        self.assertTrue(sec.classify("10-Q", "")["periodic"])
        for form, item in [("8-K/A","2.02"), ("8-K","2.02,"), ("10-K","9.01")]:
            with self.assertRaises(ValueError):
                sec.classify(form, item)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.d = Path(self.temp.name)
        self.path = self.d / "CIK0000320193.json"
        self.row = dict(form=["8-K"], filingDate=["2012-06-07"],
                        acceptanceDateTime=["2012-06-08T23:30:00-04:00"],
                        accessionNumber=["0000000001-12-000001"], items=["2.02,9.01"])
        self.doc = dict(cik=320193, tickers=["AAPL"], filings=dict(recent=self.row, files=[]))

    def read(self):
        self.path.write_text(json.dumps(self.doc))
        return sec.filings(self.d, "AAPL", "2012-06-07", "2012-06-07")[0]

    def test_conservative_alignment_and_dedup(self):
        for a in self.row.values():
            a *= 2
        rows = self.read()
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["ready"], "2012-06-11")
        self.assertEqual(list(sec.align(rows, ["2012-06-08","2012-06-12"])), ["2012-06-12"])
        self.assertFalse(sec.align(rows, ["2012-06-08"]))
        self.row["items"][1] = "8.01"
        with self.assertRaisesRegex(ValueError, "Conflicting"):
            self.read()

    def test_unknown_clock_identity_ragged_and_missing_history(self):
        self.row["acceptanceDateTime"][0] = "2012-06-07T10:00:00"
        with self.assertRaisesRegex(ValueError, "offset"):
            self.read()
        self.doc["cik"] = 1
        with self.assertRaisesRegex(ValueError, "identity"):
            self.read()
        self.doc["cik"] = 320193
        self.row["items"].clear()
        with self.assertRaisesRegex(ValueError, "Ragged"):
            self.read()
        self.doc["filings"]["files"].append(dict(name="CIK0000320193-submissions-001.json",
            filingFrom="2011-01-01", filingTo="2012-06-07", filingCount=3))
        with self.assertRaises(FileNotFoundError):
            self.read()

    def test_archive_count_and_amendment(self):
        shard = "CIK0000320193-submissions-001.json"
        self.doc["filings"]["files"].append(dict(name=shard,
            filingFrom="2012-06-07", filingTo="2012-06-07", filingCount=2))
        (self.d / shard).write_text(json.dumps(self.row))
        with self.assertRaisesRegex(ValueError, "Incomplete"):
            self.read()
        self.doc["filings"]["files"][0]["filingCount"] = 1
        self.row["form"][0] = "8-K/A"
        self.assertEqual(len(self.read()), 1)

    def test_paired_block_difference_is_on_loss_scale(self):
        result = panel.paired([0.125]*13)
        self.assertEqual(result, dict(delta=0.125, interval95=[0.125, 0.125]))

    def test_no_alignment_leak_when_an_acceptance_moves_beyond_last_session(self):
        self.row["acceptanceDateTime"][0] = "2012-06-20T22:00:00Z"
        self.assertEqual(sec.align(self.read(), ["2012-06-08", "2012-06-11"]), {})

    def test_filed_date_can_dominate_early_acceptance(self):
        self.row["acceptanceDateTime"][0] = "2012-06-05T10:00:00+00:00"
        self.assertEqual(self.read()[0]["ready"], "2012-06-09")

    def test_curated_release_rejects_substitution_and_unverified_basis(self):
        self.path.write_text("synthetic incorrect archive")
        with self.assertRaisesRegex(ValueError, "checksum"):
            ref.load(self.path, panel.START, panel.END)
        for unsupported in ("raw_missing", "unresolved_raw_as_eastern", "live_file_inferred",
                            "provisional_live_file_inferred", "unexpected"):
            self.assertNotIn(unsupported, ref.SUPPORTED)

    def test_synthetic_panel_common_rows_and_no_boundary_labels(self):
        # Constructed observations for plumbing only. No synthetic scores are published.
        dates = [date(2007,12,1) + timedelta(days=i) for i in range(1860)]
        ds = [d.isoformat() for d in dates if d.weekday() < 5]
        prices = {s:{d: 100+i%7 for i,d in enumerate(ds)} for s in sec.ISSUERS}
        filing = dict(ready="2012-01-03", cik=sec.ISSUERS["IBM"], **sec.classify("8-K","9.01"))
        hist = {s:([filing] if s=="IBM" else []) for s in sec.ISSUERS}
        train, valid, hold = panel.samples(prices, hist)
        for part, (lo,hi) in zip((train, valid, hold),panel.PERIODS):
            self.assertTrue(all(lo <= r["date"][:4] <= r["target"][:4] <= hi for r in part))
        exposed = [r for r in hold if r["features"]["filed"]]
        self.assertEqual([(r["symbol"],r["date"]) for r in exposed],[("IBM","2012-01-03")])
        self.assertFalse(any(exposed[0]["features"][k] for k in sec.TOPICS))
        result = panel.evaluate(train,valid,hold)
        self.assertEqual(set(result["models"]), {"price","semantic","constant","prior","presence"})
        self.assertEqual({m["count"] for m in result["models"].values()},{len(hold)})
        for limit in result["paired_brier"]["presence"]["interval95"]:
            self.assertAlmostEqual(limit, 0.0, places=14)
        with self.assertRaisesRegex(ValueError, "split boundary"):
            panel.evaluate(train, valid, [dict(hold[0], target="2013-01-01"), *hold[1:]])
        del prices["IBM"][ds[8]]
        with self.assertRaisesRegex(ValueError, "sessions"):
            panel.samples(prices,hist)

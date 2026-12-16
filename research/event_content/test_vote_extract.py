from datetime import datetime, timezone
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from vote_extract import evaluate, extract, read_excerpt


class VoteExtractTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.text = "Did not approve the proposed fictional plan."
        (self.root / "excerpt.txt").write_text(self.text)
        self.row = dict(id="fixture", issuer="SEC_CIK:0000000001", market="US_SEC",
                        kind="8-K:5.07", url="https://www.sec.gov/Archives/edgar/data/1/fixture",
                        permission="LOCAL_EXCERPT_REVIEW_ONLY", permission_evidence="Synthetic local fixture",
                        locator="Fixture proposal 1", file="excerpt.txt",
                        sha256=hashlib.sha256(self.text.encode()).hexdigest(),
                        published_at=None, ingested_at=datetime.now(timezone.utc).isoformat())

    def test_outcome_and_exact_span(self):
        result = extract(self.row, read_excerpt(self.root, self.row))
        self.assertEqual(result["event_type"], "SHAREHOLDER_VOTE")
        self.assertEqual(result["outcome"], "REJECTED")
        self.assertEqual((result["materiality"], result["polarity"]), ("UNASSESSED", "UNKNOWN"))
        i, j = result["evidence"]["outcome_phrase_span"]
        self.assertEqual(self.text[i:j], "Did not approve")

    def test_passive_outcome(self):
        for text, label in [
            ("The fictional resolution was ratified with 12 votes for.", "APPROVED"),
            ("The fictional resolution was defeated.", "REJECTED"),
        ]:
            self.assertEqual(extract(self.row, text)["outcome"], label)

    def test_abstentions(self):
        for text in [
            "Approve the fictional resolution.",
            "Approved the fictional plan subject to a recount.",
            "Approved the plan in principle.",
            "The preliminary result was approved.",
            "Approved the plan and rejected the alternative.",
            "The board recommended approval.",
            "Approved management’s recommendation on the plan.",
            "12 votes for and 9 against",
            "Approved the plan. Rejected the alternative.",
            "Approved the plan\rsecond line",
        ]:
            with self.subTest(text=text):
                self.assertEqual(extract(self.row, text)["status"], "ABSTAIN")
        self.assertEqual(extract(dict(self.row, kind="DEF14A"), self.text)["status"], "ABSTAIN")

    def test_scope_hash_and_clocks(self):
        for update, error in [
            (dict(issuer="SEC_CIK:0000000002"), "registrant"),
            (dict(url="https://user:pass@www.sec.gov/Archives/edgar/data/1/fixture"), "source"),
            (dict(sha256="0"*64), "checksum"),
            (dict(ingested_at="2026-01-01T02:00:00"), "offset"),
            (dict(published_at="2099-01-01T00:00:00+00:00"), "chronology"),
            (dict(ingested_at=None), "chronology"),
        ]:
            with self.subTest(update=update), self.assertRaisesRegex(ValueError, error):
                read_excerpt(self.root, dict(self.row, **update))

    def test_exchange_mapping_and_grant(self):
        for market, host in (("NSE", "nsearchives.nseindia.com"), ("BSE", "www.bseindia.com")):
            row = dict(self.row, issuer=market+"_EQ|IN0000000001", market=market,
                       kind="VOTING_RESULTS", url=f"https://{host}/fixture")
            with self.assertRaisesRegex(ValueError, "grant"):
                read_excerpt(self.root, row)
            row["permission"] = "REVIEWED_LOCAL_EXCERPT_GRANT"
            self.assertEqual(extract(row, read_excerpt(self.root, row))["outcome"], "REJECTED")

    def test_wrong_outcome_counts_as_error(self):
        outputs = {"a": extract(self.row, self.text), "b": {"status":"ABSTAIN"}}
        report = evaluate(outputs, {"a":"APPROVED", "b":None})
        self.assertEqual(report["false_or_wrong_outcomes"], 1)
        self.assertEqual(report["correct_abstentions"], 1)
        self.assertEqual((report["precision"], report["recall"]), (0,0))

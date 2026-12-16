from copy import deepcopy
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

from vote_tables import run


class VoteTableTest(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.doc = {
            "id": "filing", "issuer": "SEC_CIK:0000000001",
            "url": "https://www.sec.gov/Archives/edgar/data/1/fixture.htm",
            "proposals": [{"id": "a", "number": "1", "label": "Rémunération"},
                          {"id": "b", "number": "2", "label": "Report on lobbying"}],
            "tables": [],
        }

    def add(self, excerpt, **override):
        name = f"table-{len(self.doc['tables'])}"
        raw = excerpt.encode("utf-8")
        path = self.root / f"{name}.txt"
        path.write_bytes(raw)
        table = dict(id=name, locator=name, file=path.name, sha256=hashlib.sha256(raw).hexdigest(),
                     issuer=self.doc["issuer"], url=self.doc["url"], kind="8-K:5.07", market="US_SEC",
                     finality="FINAL", permission="LOCAL_EXCERPT_REVIEW_ONLY",
                     permission_evidence="Synthetic test", ingested_at="2026-12-16T12:45:00+05:30")
        self.doc["tables"].append(dict(table, **override))

    def execute(self, *others):
        path = self.root / "manifest.json"
        path.write_text(json.dumps([self.doc, *others]), encoding="utf-8")
        return run(path)["filings"]["filing"]

    def test_number_and_title_matching_when_rows_are_reordered(self):
        excerpt = ("Proposal No.	Proposal Title	Vote Result	For	Against\n"
                   "2	Report on lobbying	Not approved	500	1\n"
                   "1	Rémunération	Approved	0	99")
        self.add(excerpt)
        outputs = self.execute()
        self.assertEqual(outputs["a"]["outcome"], "APPROVED")
        self.assertEqual(outputs["b"]["outcome"], "REJECTED")
        evidence = outputs["a"]["evidence"]
        self.assertEqual([excerpt[s:e] for s, e in evidence["proposal_spans"]], ["1", "Rémunération"])
        self.assertEqual(excerpt[slice(*evidence["result_span"])], "Approved")
        self.assertEqual(excerpt[slice(*evidence["result_header_span"])], "Vote Result")
        self.assertIsNone(evidence["published_at"])
        self.assertEqual(evidence["ingested_at"], "2026-12-16T12:45:00+05:30")

    def test_single_row_with_named_adjacent_heading(self):
        self.add("Proposal 2 – Report on lobbying\r\nResult	For\r\nRejected	1")
        output = self.execute()["b"]
        self.assertEqual(output["outcome"], "REJECTED")
        self.assertEqual(output["evidence"]["proposal_spans"], [[0, 31]])

    def test_abstains_on_missing_association_or_result(self):
        for excerpt in (
            "Proposal	For	Against\n1	99	1",
            "Vote Results	For\nApproved	12",
            "Result	For\nApproved	12\nRejected	12",
            "Director	Result\nUnknown person	Re-elected",
            "Proposal	Result\n1	Approved?",
            "Proposal	Proposal Title	Result\n1	Report on lobbying	Approved",
            "Proposal	Proposal Title	Result\n1	Unmatched title	Approved",
            "Proposal	Result	Result\n1	Approved	Rejected",
            "Proposal	Result	For\n1	Approved",
        ):
            with self.subTest(excerpt=excerpt):
                self.doc["tables"].clear()
                self.add(excerpt)
                self.assertTrue(all(p["status"] == "ABSTAIN" for p in self.execute().values()))

    def test_repeated_or_conflicting_rows_abstain(self):
        self.add("Proposal	Result\n1	Approved")
        self.add("Proposal	Result\n1	Not approved")
        self.assertEqual(self.execute()["a"]["reason"], "MULTIPLE_MATCHED_ROWS")

    def test_preliminary_status_and_wrong_section(self):
        self.add("Proposal	Result\n1	Approved", finality="PRELIMINARY")
        self.add("Proposal	Result\n1	Approved", kind="DEF14A")
        self.add("Preliminary Rémunération\nResult	For\nApproved	12")
        self.assertEqual(self.execute()["a"]["status"], "ABSTAIN")

    def test_duplicate_titles_without_proposal_number_abstain(self):
        self.doc["proposals"][1]["label"] = "Rémunération"
        self.add("Rémunération\nResult	For\nApproved	12")
        self.assertEqual(self.execute()["a"]["status"], "ABSTAIN")

    def test_filing_identity_and_checksum(self):
        self.add("Proposal	Result\n1	Approved")
        second = deepcopy(self.doc)
        second["id"] = "second"
        second["url"] = second["url"].replace("fixture", "other")
        with self.assertRaisesRegex(ValueError, "filing identity"):
            self.execute(second)
        (self.root / self.doc["tables"][0]["file"]).write_text("tampered")
        with self.assertRaisesRegex(ValueError, "checksum"):
            self.execute()

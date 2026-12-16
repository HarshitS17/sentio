from pathlib import Path
from tempfile import TemporaryDirectory
import hashlib
import json
import unittest

from vote_documents import ARCHIVE_CARD, extract, run


def filing(text):
    return ("<!doctype html><html><body><p>FORM 8-K</p><p>Item 5.02 Other matter</p>"
            f"<p><b>Item 5.07</b> Submission of Matters to a Vote of Security Holders</p>{text}"
            "<p>Item 9.01 Financial statements</p><p>Proposal 100: Extraneous</p>"
            "<p>This proposal was approved.</p><p>SIGNATURE</p></body></html>")


class FullDocumentTest(unittest.TestCase):
    def test_multirow_merged_columns_and_repeated_headers(self):
        html = filing("""
          <table id="voting">
            <tr><th rowspan="2">Proposal</th><th colspan="2">Voting</th></tr>
            <tr><th>Vote Result</th><th>For</th></tr>
            <tr><td>Proposal 2: Report on Rémunération</td><td>Not approved</td><td>99</td></tr>
            <tr><th>Proposal</th><th>Vote Result</th><th>For</th></tr>
            <tr><td>Proposal 1: Ratification of Auditor</td><td>Ratified</td><td>1</td></tr>
          </table>""")
        proposals, diagnostics = extract(html)
        by_number = {p["proposal_number"]: p for p in proposals}
        self.assertEqual(set(by_number), {"1", "2"})
        self.assertEqual(diagnostics["VOTING_TABLES"], 1)
        winner, loser = by_number["1"], by_number["2"]
        self.assertEqual((winner["declared_outcome"], loser["declared_outcome"]), ("APPROVED", "REJECTED"))
        self.assertIsNone(loser["derived_outcome"])
        evidence = loser["evidence"][0]
        self.assertEqual(html[slice(*evidence["outcome_span"])], "<td>Not approved</td>")
        self.assertIn("Report on Rémunération", html[slice(*evidence["proposal_spans"][0])])
        self.assertEqual(evidence["row"], 3)
        self.assertEqual(evidence["html_id"], "voting")

    def test_rowspan_associates_proposal_and_never_applies_shared_result(self):
        html = filing("""
          <table>
            <tr><th>Proposal</th><th>Vote Result</th><th>For</th></tr>
            <tr><td rowspan="2">Proposal 1: Report</td><td>Approved</td><td>8</td></tr>
            <tr><td></td><td>11</td></tr>
            <tr><td>Proposal 2: Auditor</td><td rowspan="2">Approved</td><td>3</td></tr>
            <tr><td>Proposal 3: Compensation</td><td>4</td></tr>
          </table>""")
        proposals, _ = extract(html)
        self.assertEqual([(p["proposal_number"], p["declared_outcome"]) for p in proposals], [("1", "APPROVED")])

    def test_heading_and_narrative_declaration_with_tally_only_abstention(self):
        html = filing("""
          <p>Proposal 1: Remuneration</p>
          <table><tr><td>For</td><td>Against</td></tr><tr><td>10</td><td>1</td></tr></table>
          <p>Proposal 2: Charter amendment</p>
          <table><tr><td>For</td><td>Against</td></tr><tr><td>99</td><td>1</td></tr></table>
          <p>This proposal was not approved because it did not reach the threshold.</p>
          <div><b>Advisory Vote on Compensation</b></div>
          <table><tr><td>Vote Result</td><td>For</td></tr><tr><td>Approved</td><td>12</td></tr></table>""")
        proposals, _ = extract(html)
        self.assertEqual([p["declared_outcome"] for p in proposals], [None, "REJECTED", "APPROVED"])
        self.assertEqual(proposals[1]["evidence"][0]["evidence_kind"], "DECLARATION_BLOCK")
        self.assertTrue(all(p["derived_outcome"] is None for p in proposals))

    def test_preliminary_and_unrelated_heading_block(self):
        html = filing("""<p>Proposal 1: Remuneration</p><p>Preliminary voting results.</p>
            <table><tr><td>Vote Result</td><td>For</td></tr><tr><td>Approved</td><td>2</td></tr></table>""")
        self.assertEqual(extract(html), ([], {"PRELIMINARY_SECTION": 1}))
        html = html.replace("<p>Preliminary voting results.</p>", "<h3>Unrelated announcement</h3>")
        self.assertEqual(extract(html)[0][0]["status"], "ABSTAIN")

    def test_conflicting_sources_abstain_and_proxy_fails_scope(self):
        html = filing("""<h3>Proposal 5: Auditor</h3>
            <p>This proposal was not approved.</p>
            <table><tr><td>Vote Result</td><td>For</td></tr><tr><td>Approved</td><td>2</td></tr></table>""")
        self.assertEqual(extract(html)[0][0]["reason"], "CONFLICTING_EVIDENCE")
        self.assertEqual(extract("<p>DEF 14A</p><h2>Proposal 1: Auditor</h2>"),
                         ([], {"VOTE_SECTION_MISSING": 1}))

    def test_layout_tables_and_unlabeled_multiple_results(self):
        html = """<html><body>
            <table><tr><td>Item 5.07</td><td>Submission of Matters to a Vote of Security Holders</td></tr></table>
            <table><tr><td>Proposal 1: Ratification of Auditor</td></tr></table>
            <table><tr><td>Vote Result</td><td>For</td></tr>
                   <tr><td>Approved</td><td>7</td></tr>
                   <tr><td>Approved</td><td>9</td></tr></table>
            <table><tr><td>Item 9.01</td><td>Exhibits</td></tr></table>
            <p>Proposal 2: Excluded</p></body></html>"""
        proposals, diagnostics = extract(html)
        self.assertEqual(len(proposals), 1)
        self.assertEqual(proposals[0]["status"], "ABSTAIN")
        self.assertEqual(diagnostics["AMBIGUOUS_HEADING_TABLE"], 1)

    def test_offline_manifest_checks_source_hash_and_clock(self):
        with TemporaryDirectory() as folder:
            root = Path(folder)
            raw = filing("<p>Proposal 1: Auditor</p><p>This proposal was approved.</p>").encode()
            (root / "filing.html").write_bytes(raw)
            row = dict(id="fixture", file="filing.html", sha256=hashlib.sha256(raw).hexdigest(),
                       issuer="SEC_CIK:0000000001", url="https://www.sec.gov/Archives/edgar/data/1/f.htm",
                       acquisition_url="https://huggingface.co/datasets/TeraflopAI/SEC-EDGAR/resolve/"
                                       + "a"*40 + "/8-K/test.parquet",
                       permission_evidence=ARCHIVE_CARD, ingested_at="2026-12-16T15:00:00+05:30")
            manifest = root / "manifest.json"
            manifest.write_text(json.dumps([row]))
            output = run(manifest)["filings"]["fixture"]
            self.assertEqual(output["proposals"][0]["declared_outcome"], "APPROVED")
            self.assertEqual(output["source"]["ingested_at"], row["ingested_at"])
            manifest.write_text(json.dumps([dict(row, accepted_at="2099-12-16T15:00:00+05:30")]))
            with self.assertRaisesRegex(ValueError, "chronology"):
                run(manifest)
            manifest.write_text(json.dumps([dict(row, sha256="0"*64)]))
            with self.assertRaisesRegex(ValueError, "checksum"):
                run(manifest)

import unittest

from test_vote_documents import filing
from vote_documents_v2 import extract, number_key


class RevisedProposalMatchingTest(unittest.TestCase):
    def test_roman_and_parenthesized_aliases_keep_agenda_title(self):
        source = filing("""
            <p>• Proposal II – Amend the charter</p>
            <p>(3) Ratification of the auditor</p>
            <h3>Voting Results</h3>
            <p>Proposal (2): This proposal was approved.</p>
            <p>(III) The resolution was ratified.</p>""")
        proposals, _ = extract(source)
        self.assertEqual([(p["proposal_number"], p["title"], p["declared_outcome"]) for p in proposals],
                         [("2", "Amend the charter", "APPROVED"),
                          ("3", "Ratification of the auditor", "APPROVED")])
        self.assertIn("Amend the charter", source[slice(*proposals[0]["title_span"])])
        self.assertIn("This proposal was approved", source[slice(*proposals[0]["evidence"][0]["outcome_span"])])

    def test_reordered_table_rows_use_agenda_number_and_original_cells(self):
        source = filing("""
            <p>Proposal I – Executive pay</p>
            <p>Proposal II – Auditor appointment</p>
            <table><tr><th rowspan="2">Proposal</th><th colspan="2">Voting</th></tr>
                   <tr><th>Vote Result</th><th>For</th></tr>
                   <tr><td>(II)</td><td>Not approved</td><td>60</td></tr>
                   <tr><th>Proposal</th><th>Vote Result</th><th>For</th></tr>
                   <tr><td>I</td><td>Approved</td><td>43</td></tr></table>""")
        proposals, _ = extract(source)
        self.assertEqual([(p["title"], p["declared_outcome"]) for p in proposals],
                         [("Executive pay", "APPROVED"), ("Auditor appointment", "REJECTED")])
        proof = proposals[1]["evidence"][0]
        self.assertEqual(source[slice(*proof["outcome_span"])], "<td>Not approved</td>")
        self.assertEqual(source[slice(*proof["proposal_spans"][0])], "<td>(II)</td>")
        self.assertIsNone(proposals[1]["derived_outcome"])

    def test_votes_abstaining_header_keeps_a_single_declared_cell(self):
        source = filing("""<p>Proposal II: Auditor appointment</p>
            <table><tr><th>Votes For</th><th>Votes Against</th><th>Votes Abstaining</th>
            <th>Broker Non-Votes</th><th>Outcome</th></tr>
            <tr><td>10</td><td>1</td><td>2</td><td>0</td><td>Approved</td></tr></table>""")
        proposal = extract(source)[0][0]
        self.assertEqual((proposal["title"], proposal["declared_outcome"]), ("Auditor appointment", "APPROVED"))
        self.assertEqual(source[slice(*proposal["evidence"][0]["outcome_span"])], "<td>Approved</td>")

    def test_missing_title_and_conflicting_named_proposals_abstain(self):
        source = filing("<p>Proposal II: This proposal was approved.</p>"
                        "<p>Proposal III: Amend the charter</p><p>(3) Auditor appointment was approved.</p>")
        proposals, _ = extract(source)
        self.assertEqual([p["reason"] for p in proposals],
                         ["AGENDA_TITLE_UNRESOLVED", "CONFLICTING_EVIDENCE"])

    def test_duplicate_titles_with_distinct_numbers_never_merge(self):
        proposals, _ = extract(filing("<p>Proposal I: Capital increase</p><p>Proposal (2): Capital increase</p>"
                                      "<p>(1) This proposal was approved.</p>"))
        self.assertEqual([(p["status"], p["reason"]) for p in proposals],
                         [("ABSTAIN", "CONFLICTING_EVIDENCE")])

    def test_later_agenda_title_does_not_move_the_result_locator(self):
        source = filing("<p>(IV) This proposal was not approved.</p><p>Proposal 4: Report on sustainability</p>")
        proposal = extract(source)[0][0]
        self.assertEqual((proposal["title"], proposal["declared_outcome"]),
                         ("Report on sustainability", "REJECTED"))
        self.assertIn("Report on sustainability", source[slice(*proposal["title_span"])])
        self.assertIn("This proposal was not approved", source[slice(*proposal["evidence"][0]["outcome_span"])])

    def test_roman_tokens_are_canonical_and_numeric_suffixes_remain_distinct(self):
        self.assertEqual(number_key("IX"), "9")
        self.assertEqual(number_key("xii"), "12")
        self.assertEqual(number_key("02A"), "2a")
        self.assertIsNone(number_key("IIX"))

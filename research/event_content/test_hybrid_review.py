import unittest

from hybrid_review import extract_for_review
from hybrid_votes import extract as extract_frozen
from test_vote_documents import filing


class HybridReviewTest(unittest.TestCase):
    def test_withholds_inline_motion_when_actor_is_the_board(self):
        html = filing("<p>The shareholders heard that the board (i) approved the auditor; "
                      "(ii) rejected the plan.</p>")
        original, _ = extract_frozen(html)
        self.assertEqual([proposal["declared_outcome"] for proposal in original], ["APPROVED", "REJECTED"])
        proposals, diagnostics = extract_for_review(html)
        self.assertTrue(all(p["status"] == "ABSTAIN" and not p["declared_outcome"] for p in proposals))
        self.assertEqual({r["reason"] for r in diagnostics["review_queue"]}, {"SEMANTIC_ACTOR_REVIEW"})
        self.assertTrue(all(r["evidence"]["outcome_span"] for r in diagnostics["review_queue"]))

    def test_does_not_transfer_declaration_between_meetings(self):
        html = filing("<p>At the annual meeting, stockholders voted on two proposals.</p>"
                      "<p>Proposal 1: Auditor</p><p>Proposal 2: Budget</p>"
                      "<p>At the special meeting, all proposals were approved.</p>")
        original, _ = extract_frozen(html)
        self.assertEqual([proposal["declared_outcome"] for proposal in original], ["APPROVED", "APPROVED"])
        proposals, diagnostics = extract_for_review(html)
        self.assertTrue(all(p["status"] == "ABSTAIN" and not p["declared_outcome"] for p in proposals))
        self.assertEqual({r["reason"] for r in diagnostics["review_queue"]},
                         {"SEMANTIC_MEETING_SCOPE_REVIEW"})

    def test_preserves_explicit_inline_actor_and_structural_cell_evidence(self):
        inline = filing("<p>The stockholders (i) elected the directors; (ii) rejected the amendment.</p>")
        table = filing("<p>Proposal 1: Auditor</p><table><tr><th>Vote Result</th><th>For</th></tr>"
                       "<tr><td>Approved</td><td>2</td></tr></table>")
        for html in (inline, table):
            with self.subTest(html=html):
                self.assertEqual(extract_for_review(html), extract_frozen(html))
                self.assertEqual(extract_for_review(html)[0][0]["status"], "EXTRACTED")


if __name__ == "__main__":
    unittest.main()

from dataclasses import replace
import unittest

from hybrid_votes import extract, inventory, propose, section, verify
from test_vote_documents import filing


class HybridVoteTest(unittest.TestCase):
    def test_inline_multi_outcome_and_source_evidence(self):
        html = filing("<p>The stockholders (i) elected the directors; (ii) did not approve the charter "
                      "amendment; and (iii) ratified the auditor.</p>")
        proposals, diagnostics = extract(html)
        self.assertEqual([p["declared_outcome"] for p in proposals], ["APPROVED", "REJECTED", "APPROVED"])
        self.assertEqual(diagnostics["review_queue"], [])
        for proposal in proposals:
            proof, = proposal["evidence"]
            self.assertEqual(proof["evidence_kind"], "SEMANTIC_INLINE")
            self.assertIn(proposal["title"], html[slice(*proof["outcome_span"])])
            self.assertIsNone(proposal["derived_outcome"])

    def test_group_emits_complete_agenda_and_scope_spans(self):
        html = filing("<p>Stockholders voted on three proposals.</p>"
                      "<p>Proposal 1: Election of directors</p><p>Proposal 2: Approve the equity plan</p>"
                      "<p>Proposal 3: Ratification of the auditor</p><p>All proposals were approved.</p>")
        proposals, diagnostics = extract(html)
        self.assertEqual(len(proposals), 3)
        self.assertFalse(diagnostics["review_queue"])
        for proposal in proposals:
            proof, = proposal["evidence"]
            self.assertEqual(proposal["declared_outcome"], "APPROVED")
            self.assertEqual(proof["evidence_kind"], "SEMANTIC_GROUP")
            self.assertIn("three proposals", html[slice(*proof["scope_spans"][0])])
            self.assertEqual(len(proof["agenda_spans"]), 3)

    def test_group_missing_count_and_nonbinary_abstain(self):
        for context in ("", "<p>Shareholders voted on three proposals.</p>"):
            html = filing(context + "<p>Proposal 1: Auditor</p><p>Proposal 2: Director</p>"
                          "<p>Proposal 3: Voting frequency</p><p>All proposals were approved.</p>")
            proposals, diagnostics = extract(html)
            self.assertFalse(any(p["declared_outcome"] for p in proposals))
            self.assertIn("GROUP_SCOPE_UNVERIFIED", {r["reason"] for r in diagnostics["review_queue"]})

    def test_a_contradiction_blocks_group_inheritance(self):
        html = filing("<p>Stockholders voted on two proposals.</p><p>Proposal 1: Auditor</p>"
                      "<p>This proposal was not approved.</p><p>Proposal 2: Director</p>"
                      "<p>All proposals were approved.</p>")
        proposals, diagnostics = extract(html)
        self.assertEqual([p["declared_outcome"] for p in proposals], [None, None])
        self.assertIn("CONTRADICTED_GROUP_DECLARATION", {r["reason"] for r in diagnostics["review_queue"]})

    def test_preliminary_conditional_and_tallies_abstain(self):
        tally = "<table><tr><td>For</td><td>Against</td></tr><tr><td>999</td><td>1</td></tr></table>"
        for suffix in ("", "<p>This proposal was approved subject to authorization.</p>",
                       "<p>Preliminary voting results only.</p>"):
            proposals, diagnostics = extract(filing("<p>Proposal 1: Auditor</p>" + tally + suffix))
            self.assertFalse(any(p["declared_outcome"] or p["derived_outcome"] for p in proposals))
            self.assertTrue(diagnostics["review_queue"])

    def test_context_requires_an_adjacent_heading_or_tally(self):
        heading = "<p>Proposal 1: Auditor</p>"
        tally = "<table><tr><td>For</td><td>Against</td></tr><tr><td>6</td><td>1</td></tr></table>"
        declaration = "<p>As a result, this proposal was approved.</p>"
        proposals, _ = extract(filing(heading + tally + declaration))
        self.assertEqual(proposals[0]["declared_outcome"], "APPROVED")
        unrelated = "<p>An unrelated event occurred after the meeting.</p>"
        proposals, _ = extract(filing(heading + unrelated + declaration))
        self.assertIsNone(proposals[0]["declared_outcome"])

    def test_verifier_rejects_forged_span_and_outcome(self):
        html = filing("<p>The stockholders (1) approved the auditor; (2) rejected the amendment.</p>")
        blocks, _ = section(html)
        agenda, collisions, inline, nearby, declarations, counts = inventory(blocks)
        candidate = next(propose(agenda, inline, nearby, declarations))
        self.assertEqual(verify(html, replace(candidate, outcome="REJECTED"), agenda, collisions, counts, ""),
                         "UNSUPPORTED_OUTCOME")
        self.assertEqual(verify(html, replace(candidate, evidence=replace(candidate.evidence, start=0, end=3)),
                                agenda, collisions, counts, ""), "SOURCE_SPAN_MISMATCH")


if __name__ == "__main__":
    unittest.main()

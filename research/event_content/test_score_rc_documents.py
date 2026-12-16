import unittest

from score_rc_documents import document_metrics, matches, summarize


class RCScoreTest(unittest.TestCase):
    def test_conflicting_number_and_duplicate_titles_are_unmatched(self):
        gold = [{"number": "2", "title_cue": "auditor"}]
        wrong = {"proposal_number": "1", "title": "Appoint auditor"}
        right = {"proposal_number": "2", "title": "Appoint auditor"}
        self.assertEqual(matches([wrong, right], gold), {1: 0})
        self.assertEqual(matches([right, right], gold), {})

    def test_missing_abstention_is_counted_as_silence_and_document_failure(self):
        review = {"proposals": [{"number": None, "title_cue": "auditor", "outcome": None}]}
        counts, _ = document_metrics("", review, [], False)
        self.assertEqual(counts["silent_abstentions"], 1)
        self.assertEqual(counts["explicit_abstentions_correct"], 0)
        self.assertEqual(counts["voting_documents_with_no_proposals"], 1)
        self.assertEqual(counts["documents_with_any_error"], 1)
        self.assertIsNone(summarize(counts)["rates"]["outcome_precision"])

    def test_nonvoting_error_is_not_classified_as_a_clean_control(self):
        counts, _ = document_metrics("", {"proposals": []}, [], True)
        self.assertEqual(counts["controls"], 1)
        self.assertEqual(counts["controls_correct"], 0)
        self.assertEqual(counts["parser_errors"], 1)

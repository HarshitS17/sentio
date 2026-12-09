from dataclasses import replace
from datetime import date, datetime, timezone, timedelta
from decimal import Decimal
from fractions import Fraction
import unittest

from action_adjustments import Action, AdjustmentReview, backward_factor


class AdjustmentTest(unittest.TestCase):
    def setUp(self):
        self.start, self.end = date(2026, 1, 5), date(2026, 1, 12)
        self.cutoff = datetime(2026, 2, 1, tzinfo=timezone.utc)
        self.review = AdjustmentReview("TEST", self.start, self.end, self.cutoff,
                                       "BACKWARD_SPLIT_BONUS_V1", "fixture-review", True)
        self.split = Action("TEST", "split", "SPLIT", self.end, self.cutoff, "fixture",
                            Decimal("2"), Decimal("1"))

    def factor(self, actions, **changes):
        return backward_factor(replace(self.review, **changes), actions, self.start, self.end, self.cutoff)

    def test_split_bonus_and_boundary(self):
        bonus = replace(self.split, kind="BONUS", action_id="bonus", new_shares=Decimal(1))
        self.assertEqual(self.factor([self.split, bonus]), ("FACTOR_VALIDATED", Fraction(1, 4)))
        self.assertEqual(self.factor([replace(self.split,effective=self.start)])[1], 1)
        self.assertEqual(self.factor([replace(self.split,new_shares=Decimal(1),old_shares=Decimal(5))])[1], 5)

    def test_missing_coverage_and_raw_close(self):
        self.assertEqual(backward_factor(None, [], self.start, self.end, self.cutoff), ("UNADJUSTED", None))
        self.assertEqual(self.factor([], actions_complete=False), ("INCOMPLETE", None))
        self.assertEqual(self.factor([], methodology=""), ("INCOMPLETE", None))
        self.assertEqual(self.factor([], provenance=""), ("INCOMPLETE", None))

    def test_dividends_and_complex_actions_require_another_method(self):
        for kind in ("DIVIDEND", "DEMERGER", "MERGER", "RIGHTS", "OTHER"):
            with self.subTest(kind=kind):
                self.assertEqual(self.factor([replace(self.split,kind=kind)]), ("INCOMPLETE", None))

    def test_unavailable_versions_and_invalid_inputs(self):
        for change in (dict(effective=None), dict(old_shares=None), dict(new_shares=Decimal("NaN")),
                       dict(available_at=self.cutoff+timedelta(seconds=1)), dict(security_key="OTHER")):
            self.assertEqual(self.factor([replace(self.split, **change)]), ("INCOMPLETE", None))
        self.assertEqual(self.factor([self.split, self.split]), ("INCOMPLETE", None))

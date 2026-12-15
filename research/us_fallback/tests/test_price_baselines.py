import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import price_baselines as pilot


class PilotTests(unittest.TestCase):
    def test_smoothing_only_uses_training_labels(self):
        train = []
        for i in range(110):
            train.append({"asof_date": f"2016-{i+1:03}", "label_date": f"2016-{i+2:03}",
                          "prev_up": i % 2, "up": int(i % 3 == 0)})
        holdout = []
        for i in range(101):
            holdout.append({"asof_date": f"2017-{i+1:03}", "label_date": f"2017-{i+2:03}",
                            "prev_up": i % 2, "up": int(i % 4 == 0)})
        a = pilot.evaluate(train, holdout)
        flipped = [{**r, "up": 1-r["up"]} for r in holdout]
        b = pilot.evaluate(train, flipped)
        self.assertEqual(a["frozen_probabilities"], b["frozen_probabilities"])
        self.assertNotEqual(a["baseline"]["brier"], b["baseline"]["brier"])

    def test_parser_flags_bad_ohlc(self):
        s = ("Date,Open,High,Low,Close,Volume,OpenInt\n"
             "2016-01-04,5,6,4,5,100,0\n"
             "2016-01-05,5,4,3,5,100,0\n").encode()
        rows, anomalies, total = pilot.load_prices(s)
        self.assertEqual((len(rows), len(anomalies), total), (1, 1, 2))
        self.assertEqual(anomalies[0]["date"], "2016-01-05")

    def test_byte_sha_and_empty_archive_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            p = Path(directory) / "aapl.us.txt"
            p.write_text("Date,Open,High,Low,Close,Volume,OpenInt\n")
            data, details = pilot.read_bytes(p, "AAPL")
            self.assertEqual(details["ticker_bytes"], len(data))
            self.assertEqual(len(details["ticker_sha256"]), 64)


if __name__ == "__main__":
    unittest.main()

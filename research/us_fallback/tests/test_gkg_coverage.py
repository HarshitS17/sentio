import sys
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import gkg_coverage


class GkgTests(unittest.TestCase):
    def test_gkg2_strong_candidate_and_dedup(self):
        def make_row(org: str, time="20170103001500", url="https://sample.example/one"):
            cells = [""]*27
            cells[0] = time+"-1"; cells[1] = time; cells[2]="1"; cells[3]="sample.example"
            cells[4]=url; cells[13]=org; cells[15]="0.4,1,1,2,1,100"
            return "\t".join(cells)
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"fixture.gkg.csv.zip"
            with ZipFile(path, "w") as archive:
                archive.writestr("20170103001500.gkg.csv", "\n".join([
                    make_row("apple inc"), make_row("apple inc"),
                    make_row("apple",url="https://sample.example/two"),
                    make_row("microsoft",url="https://sample.example/three"),
                ]))
            result = gkg_coverage.candidates_from_zip(path, "AAPL", "gkg2-15min")
            self.assertEqual(result["counts"]["all_rows"], 4)
            self.assertEqual(result["counts"]["issuer_org_candidate_rows"], 2)
            self.assertEqual(result["counts"]["duplicate_candidate_urls"], 1)
            self.assertEqual(result["distinct_candidate_urls"], 1)
            self.assertFalse(result["forecast_eligible"])

    def test_gkg1_grouped_nameset_not_counted_as_article(self):
        cells = [""]*11
        cells[0] = "20170103";cells[1]="2";cells[6]="apple inc;united nations"
        cells[10] = "https://one.example/a<UDIV>https://two.example/b"
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"20170103.gkg.csv.zip"
            with ZipFile(path, "w") as archive:
                archive.writestr("20170103.gkg.csv", "\t".join(cells))
            result = gkg_coverage.candidates_from_zip(path, "AAPL", "gkg1-daily")
            self.assertEqual(result["distinct_candidate_urls"], 2)
            self.assertEqual(result["counts"]["issuer_org_candidate_rows"], 1)
            self.assertEqual(result["candidate_days"], 1)


if __name__ == "__main__":
    unittest.main()

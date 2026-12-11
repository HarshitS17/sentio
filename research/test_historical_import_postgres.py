"""Black-box Java CLI -> PostgreSQL V8/V9/V10 -> frozen local Python integrity export."""
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from action_adjustments import from_export
from historical_import_export import export_snapshot, FIXTURE_SOURCE
from pipeline import validate_manifest
from test_export_postgres import command

ROOT = Path(__file__).resolve().parents[1]
FIX = ROOT / "research/fixtures/nse-import"


class HistoricalImportPostgresTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not shutil.which("docker") or subprocess.run(["docker", "info"], capture_output=True).returncode:
            raise unittest.SkipTest("Docker daemon required for historical import integration")
        cls.work = Path(cls.enterClassContext(tempfile.TemporaryDirectory()))
        classpath = cls.work / "classpath"
        command(["mvn", "-q", "-f", str(ROOT / "pom.xml"), "compile", "dependency:build-classpath",
                 "-Dmdep.outputFile=" + str(classpath)])
        paths = [str(ROOT / "target/classes"), str(ROOT / "src/test/resources"), classpath.read_text().strip()]
        cls.java = ["java", "-Dsentio.syntheticReferences=true", "-cp", os.pathsep.join(paths),
                    "com.sentio.market.HistoricalDatasetImport"]
        container = command(["docker", "run", "--rm", "-d", "-e", "POSTGRES_DB=sentio_fixture_history",
                             "-e", "POSTGRES_PASSWORD=fixture", "-p", "127.0.0.1::5432", "postgres:16-alpine"])
        cls.addClassCleanup(command, ["docker", "stop", container])
        port = command(["docker", "port", container, "5432/tcp"]).split(":")[-1]
        cls.env = os.environ | {"PGHOST": "127.0.0.1", "PGPORT": port, "PGUSER": "postgres",
                                "PGDATABASE": "sentio_fixture_history", "PGPASSWORD": "fixture",
                                "SENTIO_DISCLOSURE_DB_URL": f"r2dbc:postgresql://postgres:fixture@127.0.0.1:{port}/sentio_fixture_history"}
        for _ in range(100):
            if subprocess.run(["psql", "-XAtc", "SELECT 1"], env=cls.env, capture_output=True).returncode == 0:
                break
            time.sleep(.2)
        migrations = ROOT / "src/main/resources/db/migration"
        for version in range(1, 11):
            path, = migrations.glob(f"V{version}__*.sql")
            command(["psql", "-Xq", "-v", "ON_ERROR_STOP=1", "-f", str(path)], cls.env)

    def sql(self, query):
        return command(["psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-c", query], self.env)

    def cli(self, verb, dataset, file, *, mode="fixture", source=FIXTURE_SOURCE, error=None, env=None, extra=()):
        result = subprocess.run(self.java + [verb, mode, source, dataset, "operator-1", str(file), *extra],
                                env=env or self.env, capture_output=True, text=True, timeout=30)
        if error:
            self.assertNotEqual(result.returncode, 0)
            self.assertIn(error, result.stderr)
            return
        self.assertEqual(result.returncode, 0, result.stderr)
        return json.loads(result.stdout.splitlines()[-1])

    def test_atomic_import_replay_and_asof_export(self):
        initial = self.sql("SELECT clock_timestamp()")
        prices = FIX / "prices.csv"
        self.cli("import", "PRICE", prices, mode="real", source="NSE_EQ_SECURITY", error="DENIED")
        wrong_db = self.env | {"SENTIO_DISCLOSURE_DB_URL": self.env["SENTIO_DISCLOSURE_DB_URL"].replace("/sentio_fixture_history", "/postgres")}
        self.cli("import", "PRICE", prices, env=wrong_db, error="requires a sentio_fixture_")
        self.assertEqual(self.cli("preview", "PRICE", prices)["persisted"], 0)
        self.assertEqual(self.sql("SELECT count(*) FROM prospective_observations"), "0")
        self.cli("replay", "PRICE", prices, error="Replay requires an existing source file")
        with ThreadPoolExecutor(max_workers=2) as pool:
            runs = list(pool.map(lambda _: self.cli("import", "PRICE", prices), range(2)))
        self.assertEqual(sorted(r["inserted"] for r in runs), [0, 2])
        self.assertEqual(self.cli("replay", "PRICE", prices)["duplicates"], 2)
        # Different source bytes containing identical logical rows retain new file evidence.
        copy = self.work / "copy.csv"
        copy.write_bytes(prices.read_bytes().replace(b"\n", b"\r\n"))
        self.assertEqual(self.cli("import", "PRICE", copy, extra=(str(prices), "line-ending-review-v1"))["duplicates"], 2)
        self.cli("replay", "PRICE", copy, error="Conflicting original file")
        self.assertEqual(self.cli("import", "ACTION", FIX / "actions.csv")["inserted"], 1)
        self.assertEqual(self.cli("import", "DISCLOSURE", FIX / "disclosures.csv")["inserted"], 1)
        self.assertEqual(self.sql("SELECT count(*) FROM corporate_disclosure_details WHERE provenance_kind='SYNTHETIC'"), "1")
        before_correction = self.sql("SELECT clock_timestamp()")
        header, reliance, tcs = prices.read_text().splitlines()
        bad = self.work / "bad.csv"
        bad.write_text("\n".join([header, reliance.replace("01-05","01-06"), tcs.replace(",51,",",52,")])+"\n")
        self.cli("import", "PRICE", bad, error="CSV record 3: Conflicting")
        self.assertEqual(self.sql("SELECT count(*) FROM prospective_observations"), "4")
        self.assertEqual(self.sql("SELECT count(*) FROM historical_import_files"), "4")
        revised = self.work / "revised.csv"
        revised.write_text(header+"\n"+reliance.replace(",1,,,", ",2,,2026-01-08T11:00:00Z,").replace(",105,", ",107,")+"\n")
        self.assertEqual(self.cli("import", "PRICE", revised)["revised"], 1)
        self.assertEqual(self.cli("replay", "PRICE", prices)["duplicates"], 2)
        bad.write_text(revised.read_text().replace(",2,,2026-01-08", ",3,,2026-01-07"))
        self.cli("import", "PRICE", bad, error="Correction must follow")
        end = self.sql("SELECT clock_timestamp()")
        self.assertEqual(self.sql("SELECT bool_and(first_seen_at=ingested_at AND first_seen_at > '" + initial
                                  + "'::timestamptz) FROM prospective_observations"), "t")
        for table in ("historical_import_files", "historical_import_rows", "prospective_observations"):
            with self.assertRaisesRegex(RuntimeError, "append-only"):
                self.sql("DELETE FROM " + table)
        for label, cutoff, count in [("past", "2026-01-09T00:00:00Z", 0), ("before",before_correction,4),
                                     ("after",end,5), ("repeat",end,5)]:
            output = self.work / label
            manifest = export_snapshot(FIXTURE_SOURCE, cutoff, output, self.env)
            self.assertEqual(manifest["observations"], count)
            check = lambda file: hashlib.sha256((output / file).read_bytes()).hexdigest()
            self.assertEqual(check("records.jsonl"), manifest["records_sha256"])
            self.assertEqual(check("manifest.json"), (output / "manifest.sha256").read_text().split()[0])
            if count:
                with self.assertRaisesRegex(ValueError, "train"):
                    validate_manifest(manifest)
                rows = [json.loads(s) for s in (output/"records.jsonl").read_text().splitlines()]
                bars = [r for r in rows if r["type"]=="PRICE" and r["payload"]["symbol"]=="RELIANCE"]
                visible, = [r for r in bars if r["latest_visible"]]
                self.assertIsNone(visible["adjusted_close"])
                self.assertEqual(visible["payload"]["close"], "105" if label=="before" else "107")
                self.assertEqual(len(bars[0]["files"]), 2)
                action, = [r for r in rows if r["type"]=="ACTION"]
                self.assertEqual(str(from_export(action, manifest).new_shares), "2")
                self.assertIsNone(action["title_classification"])
                disclosure, = [r for r in rows if r["type"]=="DISCLOSURE"]
                self.assertEqual(disclosure["title_classification"], "BOARD_MEETING")
                self.assertTrue(disclosure["classification_version"])
                self.assertEqual(disclosure["classification_basis"], "REVIEWED_CATEGORY")
                if count == 5:
                    self.assertEqual(visible["supersedes"], bars[0]["id"])
                    original_sha = hashlib.sha256(prices.read_bytes()).hexdigest()
                    evidence = manifest["source_files"][hashlib.sha256(copy.read_bytes()).hexdigest()]
                    self.assertEqual(evidence["original_sha256"], original_sha)
                    self.assertEqual(evidence["mapping_ref"], "line-ending-review-v1")
                    self.assertEqual(evidence["validation"]["calendar_year"], "2026")
        for name in ("records.jsonl", "manifest.json", "manifest.sha256"):
            self.assertEqual((self.work/"after"/name).read_bytes(), (self.work/"repeat"/name).read_bytes())

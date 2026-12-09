"""Docker-backed synthetic PostgreSQL -> export -> evaluation contract test."""
import csv
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import time
import unittest
from datetime import date, datetime, timezone
from pathlib import Path

from export import export
from pipeline import BAR_COLUMNS, NEWS_COLUMNS, build_samples, read_csv, run, select_bar, visible_stories
from test_pipeline import CALENDAR, CALENDAR_MANIFEST, KEY, fixture

ROOT = Path(__file__).resolve().parents[1]


def command(args, env=None, input_text=None):
    result = subprocess.run(args, input=input_text, text=True, capture_output=True,
                            env=env, check=False)
    if result.returncode:
        raise RuntimeError(f"{args[0]} failed: {result.stderr[-1000:]}")
    return result.stdout.strip()


class PostgresResearchWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not shutil.which("docker") or not shutil.which("psql"):
            raise unittest.SkipTest("Docker and psql are required for the PostgreSQL workflow")
        if subprocess.run(["docker", "info"], capture_output=True).returncode:
            raise unittest.SkipTest("Docker daemon unavailable")

    def test_frozen_synthetic_revision_export_and_evaluation(self):
        container = command(["docker", "run", "-d", "--rm", "-e", "POSTGRES_PASSWORD=fixture-secret",
                             "-p", "127.0.0.1::5432", "postgres:16-alpine"])
        try:
            port = command(["docker", "port", container, "5432/tcp"]).split(":")[-1]
            env = os.environ | {"PGHOST": "127.0.0.1", "PGPORT": port, "PGUSER": "postgres",
                                "PGPASSWORD": "fixture-secret", "PGDATABASE": "postgres"}
            for attempt in range(30):
                if subprocess.run(["pg_isready", "-h", "127.0.0.1", "-p", port],
                                  capture_output=True).returncode == 0:
                    break
                time.sleep(.2)
            else:
                self.fail("Fixture PostgreSQL did not become ready")
            migrations = ROOT / "src/main/resources/db/migration"
            for version in range(1, 6):
                path = next(migrations.glob(f"V{version}__*.sql"))
                command(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-f", str(path)], env)
            command(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-c",
                     "CREATE TABLE flyway_schema_history(version text, success boolean); "
                     "INSERT INTO flyway_schema_history VALUES('5',true)"], env)
            bars, news, days = fixture()
            with tempfile.TemporaryDirectory() as folder:
                work = Path(folder)
                sql = ["BEGIN;"]
                bar_payloads = []
                sentiment_payloads = []
                content_payloads = []
                for row in bars:
                    payload = {"revision_id": row["revision_id"], "security_key": KEY,
                               "session_date": row["session_date"], "provider": "SYNTHETIC",
                               "source_url": row["source_url"], "license_status": "SELF_CREATED_SYNTHETIC",
                               "raw_close": row["close_price"], "adjusted_close": row["adjusted_close"],
                               "adjustment_method": row["adjustment_method"], "adjustment_factor": "1",
                               "corporate_action_ref": "synthetic fixture", "corporate_action_ambiguous": False,
                               "adjustment_status": "VERIFIED", "quality": "VERIFIED",
                               "source_available_at": row["available_at"],
                               "first_ingested_at": row["first_ingested_at"],
                               "adjustment_version_at": row["adjustment_version_at"],
                               "adjustment_ingested_at": row["adjustment_ingested_at"],
                               "supersedes_revision_id": None}
                    bar_payloads.append(payload)
                    sql.append("SELECT append_research_bar_revision('" + json.dumps(payload).replace("'", "''") + "'::jsonb);")
                for row in news:
                    content = {key: row[key] for key in (
                        "content_revision_id", "article_id", "security_key", "story_id", "publisher",
                        "provider", "source_url", "source_content_hash", "published_at",
                        "provider_available_at", "first_ingested_at", "content_available_at",
                        "content_ingested_at", "license_status", "match_quality")}
                    content["headline"] = "Synthetic fixture headline"
                    content["supersedes_content_revision_id"] = None
                    content_payloads.append(content)
                    sentiment = {"sentiment_revision_id": row["sentiment_revision_id"],
                                 "content_revision_id": row["content_revision_id"],
                                 "sentiment_score": row["sentiment_score"],
                                 "sentiment_model": row["sentiment_model"],
                                 "sentiment_model_version": row["sentiment_model_version"],
                                 "model_trained_through": row["sentiment_model_trained_through"],
                                 "computed_at": row["sentiment_computed_at"],
                                 "available_at": row["sentiment_available_at"],
                                 "ingested_at": row["sentiment_ingested_at"],
                                 "supersedes_sentiment_revision_id": None}
                    sentiment_payloads.append(sentiment)
                    for function, payload in (("append_research_news_content_revision", content),
                                              ("append_research_sentiment_revision", sentiment)):
                        sql.append("SELECT " + function + "('" + json.dumps(payload).replace("'", "''") + "'::jsonb);")
                sql.append("COMMIT;")
                script = work / "insert.sql"
                script.write_text("\n".join(sql))
                command(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-f", str(script)], env)
                revised_bar = dict(bar_payloads[20], revision_id="bar20-2", adjusted_close="98.00",
                                   adjustment_version_at="2026-02-02T13:00:00Z",
                                   adjustment_ingested_at="2026-02-02T13:00:00Z",
                                   supersedes_revision_id="bar20-1")
                revised_score = dict(sentiment_payloads[20], sentiment_revision_id="rev20-2",
                                     sentiment_score="0.75", computed_at="2026-02-02T13:10:00Z",
                                     available_at="2026-02-02T13:10:00Z",
                                     ingested_at="2026-02-02T13:10:00Z",
                                     supersedes_sentiment_revision_id="rev20-1")
                corrected_content = dict(content_payloads[20], content_revision_id="content20-2",
                                         source_content_hash="b" * 64,
                                         content_available_at="2026-02-02T13:20:00Z",
                                         content_ingested_at="2026-02-02T13:20:00Z",
                                         supersedes_content_revision_id="content20-1")
                restricted = dict(content_payloads[21], content_revision_id="restricted-content",
                                  article_id="restricted-article", story_id="restricted-story",
                                  license_status="RESTRICTED")
                for function, payload in (("append_research_bar_revision", revised_bar),
                                          ("append_research_sentiment_revision", revised_score),
                                          ("append_research_news_content_revision", corrected_content),
                                          ("append_research_news_content_revision", restricted)):
                    command(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-c",
                             "SELECT " + function + "('" + json.dumps(payload).replace("'", "''") + "'::jsonb)"], env)
                rights = {"mode": "RESEARCH", "dataset_kind": "SYNTHETIC",
                          "sources": {"SYNTHETIC": {"source_url": "https://example.invalid/fixture",
                                                    "license_status": "SELF_CREATED_SYNTHETIC",
                                                    "permitted_operations": ["read", "train", "evaluate"]}}}
                rights_path = work / "permissions.json"
                rights_path.write_text(json.dumps(rights))
                old_env = os.environ.copy()
                os.environ.update({key: env[key] for key in ("PGHOST", "PGPORT", "PGUSER", "PGPASSWORD", "PGDATABASE")})
                try:
                    early = export(rights_path, CALENDAR_MANIFEST, work / "early", KEY, "RELIANCE",
                                   days[0], days[-1], datetime(2026, 2, 2, 12, 30, tzinfo=timezone.utc),
                                   "SYNTHETIC", "SYNTHETIC")
                    one = export(rights_path, CALENDAR_MANIFEST, work / "one", KEY, "RELIANCE",
                                 days[0], days[-1], datetime(2026, 7, 1, tzinfo=timezone.utc),
                                 "SYNTHETIC", "SYNTHETIC")
                    two = export(rights_path, CALENDAR_MANIFEST, work / "two", KEY, "RELIANCE",
                                 days[0], days[-1], datetime(2026, 7, 1, tzinfo=timezone.utc),
                                 "SYNTHETIC", "SYNTHETIC")
                finally:
                    os.environ.clear()
                    os.environ.update(old_env)
                self.assertEqual(one["inputs_sha256"], two["inputs_sha256"])
                self.assertEqual(one["reproducibility_digest"], two["reproducibility_digest"])
                with (work / "one/bars.csv").open(newline="") as stream:
                    exported_bars = list(csv.DictReader(stream))
                with (work / "one/news.csv").open(newline="") as stream:
                    exported_news = list(csv.DictReader(stream))
                self.assertEqual(len(exported_bars), 111)
                self.assertEqual(len(exported_news), 112)
                self.assertEqual(set(exported_bars[0]), BAR_COLUMNS)
                self.assertEqual(set(exported_news[0]), NEWS_COLUMNS)
                self.assertEqual(exported_bars[0]["revision_id"], "bar0-1")
                self.assertEqual(exported_news[0]["sentiment_revision_id"], "rev0-1")
                self.assertEqual(one["quality_rejections"]["legacy_bar_gaps"], 0)
                self.assertEqual(one["quality_rejections"]["missing_sessions"], 0)
                self.assertEqual(one["quality_rejections"]["restricted_news_revisions"], 1)
                self.assertNotIn("restricted-article", {row["article_id"] for row in exported_news})
                self.assertEqual(early["quality_rejections"]["restricted_news_revisions"], 0)
                self.assertGreater(early["quality_rejections"]["missing_sessions"], 0)
                with (work / "early/bars.csv").open(newline="") as stream:
                    early_bars = list(csv.DictReader(stream))
                    self.assertNotIn("bar20-2", {row["revision_id"] for row in early_bars})
                with (work / "early/news.csv").open(newline="") as stream:
                    early_news = list(csv.DictReader(stream))
                    self.assertNotIn("rev20-2", {row["sentiment_revision_id"] for row in early_news})
                    self.assertNotIn("content20-2", {row["content_revision_id"] for row in early_news})
                for rows, cutoff, expected in ((early_bars, datetime(2026, 2, 2, 12, 30, tzinfo=timezone.utc),
                                               "bar20-1"),
                                              (exported_bars, datetime(2026, 2, 3, 12, 30, tzinfo=timezone.utc),
                                               "bar20-2")):
                    versions = [row for row in rows if row["session_date"] == days[20].isoformat()]
                    self.assertEqual(select_bar(versions, cutoff)["revision_id"], expected)
                self.assertTrue(any(row["article_id"] == "a20" for row, _ in
                                    visible_stories(early_news, datetime(2026, 2, 2, 12, 30,
                                                                         tzinfo=timezone.utc))))
                self.assertFalse(any(row["article_id"] == "a20" for row, _ in
                                     visible_stories(exported_news, datetime(2026, 2, 3, 12, 30,
                                                                            tzinfo=timezone.utc))))
                exported_samples = {row["date"]: row for row in build_samples(
                    read_csv(work / "one/bars.csv"), read_csv(work / "one/news.csv"), CALENDAR)}
                original_samples = {row["date"]: row for row in build_samples(bars, news, CALENDAR)}
                self.assertEqual(exported_samples[days[20].isoformat()]["features"]["return_1"],
                                 original_samples[days[20].isoformat()]["features"]["return_1"])
                self.assertEqual(exported_samples[days[20].isoformat()]["features"]["news_mean"],
                                 original_samples[days[20].isoformat()]["features"]["news_mean"])
                report = run(work / "one/manifest.json", work / "evaluation")
                self.assertTrue(report["synthetic_not_predictive_evidence"])
                self.assertIsInstance(report["evaluation"], dict)
                self.assertEqual(report["evaluation"]["models"]["combined"]["count"], 21)
                with self.assertRaisesRegex(ValueError, "unsupported or unverified NSE calendar"):
                    export(rights_path, CALENDAR_MANIFEST, work / "unsupported", KEY, "RELIANCE",
                           date(2025, 12, 31), days[-1], datetime(2026, 7, 1, tzinfo=timezone.utc),
                           "SYNTHETIC", "SYNTHETIC")
                command(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-c",
                         "INSERT INTO adjusted_daily_bars(security_key,session_date,provider,"
                         "open_price,high_price,low_price,close_price,volume,adjustment_status,"
                         "available_at,first_ingested_at,last_ingested_at,quality) VALUES('" + KEY +
                         "','2026-02-02','SYNTHETIC',100,100,100,100,1,'UNAVAILABLE',"
                         "'2026-02-02T12:00:00Z','2026-02-02T12:00:00Z',"
                         "'2026-02-02T12:00:00Z','PROVISIONAL')"], env)
                os.environ.update({key: env[key] for key in ("PGHOST", "PGPORT", "PGUSER", "PGPASSWORD", "PGDATABASE")})
                try:
                    with self.assertRaisesRegex(ValueError, "Legacy V3/V4 rows lack"):
                        export(rights_path, CALENDAR_MANIFEST, work / "legacy", KEY, "RELIANCE",
                               days[0], days[-1], datetime(2026, 7, 1, tzinfo=timezone.utc),
                               "SYNTHETIC", "SYNTHETIC")
                finally:
                    os.environ.clear()
                    os.environ.update(old_env)
        finally:
            subprocess.run(["docker", "rm", "-f", container], capture_output=True)


if __name__ == "__main__":
    unittest.main()

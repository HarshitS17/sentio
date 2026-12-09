"""Docker-backed V1-V7, V6 replay, and V7 point-in-time export contract."""
import json
import os
import shutil
import subprocess
import tempfile
import time
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

from event_features import point_in_time_events
from export import export, ENTITY_COLUMNS, RUN_COLUMNS, EVENT_COLUMNS
from pipeline import instant, read_csv
from test_pipeline import CALENDAR_MANIFEST, KEY, fixture

ROOT = Path(__file__).resolve().parents[1]


def command(args, env=None):
    result = subprocess.run(args, text=True, capture_output=True, env=env)
    if result.returncode:
        raise RuntimeError(f"{args[0]} failed: {result.stderr[-1200:]}")
    return result.stdout.strip()


class EventExportPostgresTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not shutil.which("docker") or not shutil.which("psql"):
            raise unittest.SkipTest("Docker and psql required")
        if subprocess.run(["docker", "info"], capture_output=True).returncode:
            raise unittest.SkipTest("Docker daemon unavailable")

    def test_migration_replay_immutability_and_export(self):
        container = command(["docker", "run", "-d", "--rm", "-e", "POSTGRES_PASSWORD=fixture-secret",
                             "-p", "127.0.0.1::5432", "postgres:16-alpine"])
        try:
            port = command(["docker", "port", container, "5432/tcp"]).split(":")[-1]
            env = os.environ | {"PGHOST": "127.0.0.1", "PGPORT": port, "PGUSER": "postgres",
                                "PGPASSWORD": "fixture-secret", "PGDATABASE": "postgres"}
            for _ in range(40):
                if subprocess.run(["pg_isready", "-h", "127.0.0.1", "-p", port],
                                  capture_output=True).returncode == 0:
                    break
                time.sleep(.25)
            else:
                self.fail("PostgreSQL did not become ready")
            migrations = ROOT / "src/main/resources/db/migration"
            for version in range(1, 5):
                command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-f",
                         str(next(migrations.glob(f"V{version}__*.sql")))], env)
            command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c", """
                INSERT INTO historical_news(article_id,security_key,story_id,headline,publisher,
                    source_url,first_ingested_at,observed_live,provider,license_status,match_quality)
                VALUES ('legacy','NSE_EQ|INE002A01018','legacy-story','Old fixture','Fixture',
                    'https://example.invalid/legacy','2026-01-01T00:00:00Z',false,'LEGACY',
                    'SELF_CREATED_SYNTHETIC','COMPANY_NAME')"""], env)
            for version in range(5, 8):
                command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-f",
                         str(next(migrations.glob(f"V{version}__*.sql")))], env)
            self.assertEqual(command(["psql", "-X", "-t", "-A", "-c",
                "SELECT count(*) FROM historical_news WHERE article_id='legacy'"], env), "1")
            command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c",
                     "CREATE TABLE flyway_schema_history(version text, success boolean); "
                     "INSERT INTO flyway_schema_history VALUES('7',true)"], env)
            bars, news, days = fixture()
            bar, article = bars[20], news[20]
            headline = "Reliance Industries reports earnings"
            at = datetime.fromisoformat(article["content_ingested_at"])
            entity_at = (at + timedelta(minutes=1)).isoformat()
            first_run_at = (at + timedelta(minutes=2)).isoformat()
            second_run_at = (at + timedelta(minutes=3)).isoformat()
            content = {key: article[key] for key in (
                "content_revision_id", "article_id", "security_key", "story_id", "publisher",
                "provider", "source_url", "source_content_hash", "published_at",
                "provider_available_at", "first_ingested_at", "content_available_at",
                "content_ingested_at", "license_status", "match_quality")}
            content.update(headline=headline, supersedes_content_revision_id=None)
            bar_payload = {"revision_id": bar["revision_id"], "security_key": KEY,
                "session_date": bar["session_date"], "provider": bar["provider"],
                "source_url": bar["source_url"], "license_status": bar["license_status"],
                "raw_close": bar["close_price"], "adjusted_close": bar["adjusted_close"],
                "adjustment_method": bar["adjustment_method"], "adjustment_factor": "1",
                "corporate_action_ref": "synthetic fixture", "corporate_action_ambiguous": False,
                "adjustment_status": "VERIFIED", "quality": "VERIFIED",
                "source_available_at": bar["available_at"], "first_ingested_at": bar["first_ingested_at"],
                "adjustment_version_at": bar["adjustment_version_at"],
                "adjustment_ingested_at": bar["adjustment_ingested_at"], "supersedes_revision_id": None}
            with tempfile.TemporaryDirectory() as folder:
                work = Path(folder)
                insert = ["BEGIN;"]
                for function, payload in (("append_research_bar_revision", bar_payload),
                                          ("append_research_news_content_revision", content)):
                    insert.append("SELECT " + function + "('" + json.dumps(payload).replace("'", "''") + "'::jsonb);")
                insert.append("COMMIT;")
                script = work / "insert.sql"
                script.write_text("\n".join(insert))
                command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-f", str(script)], env)
                def literal(value): return "'" + value.replace("'", "''") + "'"
                command(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c", f"""
                    INSERT INTO historical_news(article_id,security_key,story_id,headline,publisher,
                        source_url,published_at,provider_available_at,first_ingested_at,
                        observed_live,provider,license_status,match_quality)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},
                        {literal(article['story_id'])},{literal(headline)},
                        {literal(article['publisher'])},{literal(article['source_url'])},
                        {literal(article['published_at'])},{literal(article['provider_available_at'])},
                        {literal(article['first_ingested_at'])},false,'SYNTHETIC',
                        'SELF_CREATED_SYNTHETIC','COMPANY_NAME');
                    INSERT INTO research_news_content_links(article_id,content_revision_id,attested_at)
                    VALUES ({literal(article['article_id'])},{literal(article['content_revision_id'])},
                        {literal(entity_at)});
                    INSERT INTO news_entity_revisions(article_id,security_key,resolver_version,
                        classified_at,ingested_at,evidence,match_method,role,quality,ambiguous)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},'pilot-rules-1',
                        {literal(entity_at)},{literal(entity_at)},'Reliance Industries','CANONICAL_NAME','PRIMARY','STRONG',false);
                    INSERT INTO news_classification_runs(article_id,security_key,classifier_version,
                        classified_at,ingested_at,event_count)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},'headline-rules-2',
                        {literal(first_run_at)},{literal(first_run_at)},1);
                    INSERT INTO news_event_revisions(article_id,security_key,classifier_version,
                        category,evidence_offset,classified_at,ingested_at,evidence,evidence_field,status,phase,quality)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},'headline-rules-2',
                        'EARNINGS_RESULTS',20,{literal(first_run_at)},{literal(first_run_at)},'reports earnings','HEADLINE',
                        'CONFIRMED','ANNOUNCED','RULE_MATCH');
                    INSERT INTO news_classification_runs(article_id,security_key,classifier_version,
                        classified_at,ingested_at,event_count)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},'headline-rules-2',
                        {literal(first_run_at)},{literal(first_run_at)},1) ON CONFLICT DO NOTHING;
                    INSERT INTO news_classification_runs(article_id,security_key,classifier_version,
                        classified_at,ingested_at,event_count)
                    VALUES ({literal(article['article_id'])},{literal(KEY)},'headline-rules-3',
                        {literal(second_run_at)},{literal(second_run_at)},0);
                    """], env)
                self.assertEqual(command(["psql", "-X", "-t", "-A", "-c",
                    "SELECT count(*) FROM news_classification_runs"], env), "2")
                self.assertEqual(command(["psql", "-X", "-t", "-A", "-c",
                    "SELECT count(*) FROM research_news_content_links"], env), "1")
                invalid_link = subprocess.run(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c",
                    "INSERT INTO research_news_content_links(article_id,content_revision_id) "
                    f"VALUES ('legacy','{article['content_revision_id']}')"],
                    env=env, capture_output=True)
                self.assertNotEqual(invalid_link.returncode, 0)
                mutation = subprocess.run(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c",
                    "UPDATE news_classification_runs SET event_count=9"], env=env, capture_output=True)
                self.assertNotEqual(mutation.returncode, 0)
                mutation = subprocess.run(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c",
                    "DELETE FROM news_event_revisions"], env=env, capture_output=True)
                self.assertNotEqual(mutation.returncode, 0)
                mutation = subprocess.run(["psql", "-X", "-v", "ON_ERROR_STOP=1", "-c",
                    "DELETE FROM research_news_content_links"], env=env, capture_output=True)
                self.assertNotEqual(mutation.returncode, 0)
                rights = {"mode": "RESEARCH", "dataset_kind": "SYNTHETIC", "sources": {
                    "SYNTHETIC": {"source_url": "https://example.invalid/rights",
                        "license_status": "SELF_CREATED_SYNTHETIC",
                        "permitted_operations": ["read", "train", "evaluate"],
                        "model_commercialization_allowed": False}}}
                rights_path = work / "rights.json"
                rights_path.write_text(json.dumps(rights))
                old_env = os.environ.copy()
                os.environ.update({key: env[key] for key in ("PGHOST", "PGPORT", "PGUSER", "PGPASSWORD", "PGDATABASE")})
                try:
                    manifest = export(rights_path, CALENDAR_MANIFEST, work / "frozen", KEY,
                        "RELIANCE", days[20], days[20], datetime(2026, 11, 19, tzinfo=timezone.utc),
                        "SYNTHETIC", "SYNTHETIC", include_events=True)
                finally:
                    os.environ.clear(); os.environ.update(old_env)
                self.assertEqual(manifest["event_feature_schema_version"], "event-features-v1")
                entities = read_csv(work / "frozen/entities.csv", ENTITY_COLUMNS)
                runs = read_csv(work / "frozen/runs.csv", RUN_COLUMNS)
                events = read_csv(work / "frozen/events.csv", EVENT_COLUMNS)
                news_rows = read_csv(work / "frozen/news.csv")
                self.assertEqual((len(entities), len(runs), len(events)), (1, 2, 1))
                window = at - timedelta(days=1)
                early = point_in_time_events(news_rows, entities, runs, events, KEY, window,
                                             at + timedelta(minutes=2, seconds=30), instant)
                late = point_in_time_events(news_rows, entities, runs, events, KEY, window,
                                            at + timedelta(minutes=4), instant)
                self.assertEqual(early["earnings_event_count"], 1)
                self.assertEqual(late["earnings_event_count"], 0)
        finally:
            command(["docker", "rm", "-f", container])


if __name__ == "__main__":
    unittest.main()

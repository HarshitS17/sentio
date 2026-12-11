"""Read-only, repeatable-read PostgreSQL export for the offline research contract."""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import re
import subprocess
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

from nse_calendar import verify as verify_calendar
from pipeline import BAR_COLUMNS, NEWS_COLUMNS, instant, read_csv, validate_manifest

VERSION = "research-export-v1"
EVENT_SCHEMA = "event-features-v1"
ENTITY_COLUMNS = {"article_id", "security_key", "resolver_version", "classified_at", "ingested_at", "quality", "role", "ambiguous"}
RUN_COLUMNS = {"article_id", "security_key", "classifier_version", "classified_at", "ingested_at", "event_count", "classified_headline", "classified_story_id", "classified_source_url"}
EVENT_COLUMNS = {"article_id", "security_key", "classifier_version", "category", "evidence_offset", "classified_at", "ingested_at", "status"}


def _literal(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def _identity(value: str) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_.|:-]{1,96}", value):
        raise ValueError("Invalid security or provider identifier")
    return value


def _query(security: str, start: date, end: date, as_of: datetime,
           price_provider: str, news_provider: str, price_license: str, news_license: str,
           include_events: bool = False, max_rows: int = 100_000) -> str:
    key, price, news = map(lambda value: _literal(_identity(value)),
                           (security, price_provider, news_provider))
    start_sql, end_sql, cutoff = (_literal(start.isoformat()), _literal(end.isoformat()),
                                  _literal(as_of.isoformat()))
    price_right, news_right = _literal(price_license), _literal(news_license)
    link_field = "'research_link_attested_at',l.attested_at," if include_events else ""
    link_join = (f"LEFT JOIN research_news_content_links l ON l.article_id=c.article_id "
                 f"AND l.content_revision_id=c.content_revision_id "
                 f"AND l.attested_at<={cutoff}::timestamptz") if include_events else ""
    legacy_link_exclusion = (f"AND NOT EXISTS (SELECT 1 FROM research_news_content_links l "
                             f"WHERE l.article_id=old.article_id "
                             f"AND l.attested_at<={cutoff}::timestamptz)") if include_events else ""
    event_unions = f"""
 UNION ALL
 SELECT 3, '', e.article_id || ':' || e.security_key || ':' || e.resolver_version,
  json_build_object('kind','entity','row',json_build_object(
   'article_id',e.article_id,'security_key',e.security_key,
   'resolver_version',e.resolver_version,'classified_at',e.classified_at,
   'ingested_at',e.ingested_at,'quality',e.quality,'role',e.role,
   'ambiguous',e.ambiguous))::text
 FROM news_entity_revisions e WHERE e.security_key={key}
   AND e.classified_at<={cutoff}::timestamptz AND e.ingested_at<={cutoff}::timestamptz
 UNION ALL
 SELECT 4, '', r.article_id || ':' || r.security_key || ':' || r.classifier_version,
  json_build_object('kind','run','row',json_build_object(
   'article_id',r.article_id,'security_key',r.security_key,
   'classifier_version',r.classifier_version,'classified_at',r.classified_at,
   'ingested_at',r.ingested_at,'event_count',r.event_count,
   'classified_headline',a.headline,'classified_story_id',a.story_id,
   'classified_source_url',a.source_url))::text
 FROM news_classification_runs r JOIN historical_news a ON a.article_id=r.article_id
 WHERE r.security_key={key} AND r.classified_at<={cutoff}::timestamptz
   AND r.ingested_at<={cutoff}::timestamptz
 UNION ALL
 SELECT 5, '', v.article_id || ':' || v.security_key || ':' || v.classifier_version || ':' || v.category || ':' || v.evidence_offset,
  json_build_object('kind','event','row',json_build_object(
   'article_id',v.article_id,'security_key',v.security_key,
   'classifier_version',v.classifier_version,'category',v.category,
   'evidence_offset',v.evidence_offset,'classified_at',v.classified_at,
   'ingested_at',v.ingested_at,'status',v.status))::text
 FROM news_event_revisions v WHERE v.security_key={key}
   AND v.classified_at<={cutoff}::timestamptz AND v.ingested_at<={cutoff}::timestamptz
""" if include_events else ""
    return f"""
BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
WITH exported AS (
 SELECT 0 AS ord, b.session_date::text AS day, b.revision_id AS rid,
  json_build_object('kind','bar','row',json_build_object(
   'security_key',b.security_key,'session_date',b.session_date,'provider',b.provider,
   'source_url',b.source_url,'license_status',b.license_status,'revision_id',b.revision_id,
   'supersedes_revision_id',b.supersedes_revision_id,'close_price',b.raw_close::text,
   'adjusted_close',b.adjusted_close::text,'adjustment_method',b.adjustment_method,
   'adjustment_factor',b.adjustment_factor::text,'corporate_action_ref',b.corporate_action_ref,
   'adjustment_status',b.adjustment_status,'quality',b.quality,
   'corporate_action_ambiguous',b.corporate_action_ambiguous,
   'available_at',b.source_available_at,'first_ingested_at',b.first_ingested_at,
   'adjustment_version_at',b.adjustment_version_at,
   'adjustment_ingested_at',b.adjustment_ingested_at))::text AS payload
 FROM research_bar_revisions b
 WHERE b.security_key={key} AND b.provider={price} AND b.license_status={price_right}
   AND b.session_date BETWEEN {start_sql}::date AND {end_sql}::date
   AND b.source_available_at<={cutoff}::timestamptz
   AND b.first_ingested_at<={cutoff}::timestamptz
   AND b.adjustment_version_at<={cutoff}::timestamptz
   AND b.adjustment_ingested_at<={cutoff}::timestamptz
 UNION ALL
 SELECT 1, c.published_at::date::text, c.content_revision_id || ':' || COALESCE(s.sentiment_revision_id,''),
  json_build_object('kind','news','row',json_build_object(
   'security_key',c.security_key,'article_id',c.article_id,'story_id',c.story_id,
   'publisher',c.publisher,'provider',c.provider,'source_url',c.source_url,
   'headline',c.headline,{link_field}'content_revision_id',c.content_revision_id,
   'supersedes_content_revision_id',c.supersedes_content_revision_id,
   'source_content_hash',c.source_content_hash,'published_at',c.published_at,
   'provider_available_at',c.provider_available_at,'first_ingested_at',c.first_ingested_at,
   'content_available_at',c.content_available_at,'content_ingested_at',c.content_ingested_at,
   'license_status',c.license_status,'match_quality',c.match_quality,
   'sentiment_score',s.sentiment_score,'sentiment_model',s.sentiment_model,
   'sentiment_model_version',s.sentiment_model_version,
   'sentiment_revision_id',s.sentiment_revision_id,'sentiment_computed_at',s.computed_at,
   'sentiment_available_at',s.available_at,'sentiment_ingested_at',s.ingested_at,
   'sentiment_model_trained_through',s.model_trained_through))::text
 FROM research_news_content_revisions c
 {link_join}
 LEFT JOIN research_sentiment_revisions s ON s.content_revision_id=c.content_revision_id
   AND s.computed_at<={cutoff}::timestamptz AND s.available_at<={cutoff}::timestamptz
   AND s.ingested_at<={cutoff}::timestamptz
 WHERE c.security_key={key} AND c.provider={news} AND c.license_status={news_right}
   AND c.published_at < ({end_sql}::date + interval '1 day')
   AND c.provider_available_at<={cutoff}::timestamptz
   AND c.first_ingested_at<={cutoff}::timestamptz
   AND c.content_available_at<={cutoff}::timestamptz
   AND c.content_ingested_at<={cutoff}::timestamptz
 {event_unions}
 UNION ALL
 SELECT 2, '', '', json_build_object('kind','stats','row',json_build_object(
   'schema_version',(SELECT max(version) FROM flyway_schema_history WHERE success),
   'legacy_bar_gaps',(SELECT count(*) FROM adjusted_daily_bars old
     WHERE old.security_key={key} AND old.provider={price}
       AND old.session_date BETWEEN {start_sql}::date AND {end_sql}::date),
   'legacy_news_gaps',(SELECT count(*) FROM historical_news old
     WHERE old.security_key={key} AND old.provider={news}
       AND old.published_at < ({end_sql}::date + interval '1 day')
       {legacy_link_exclusion}),
   'bar_quality_rejections',(SELECT count(*) FROM research_bar_revisions b
     WHERE b.security_key={key} AND b.provider={price}
       AND b.session_date BETWEEN {start_sql}::date AND {end_sql}::date
       AND b.adjustment_ingested_at<={cutoff}::timestamptz
       AND (b.adjustment_status<>'VERIFIED' OR b.quality<>'VERIFIED'
            OR b.corporate_action_ambiguous)),
   'restricted_bar_revisions',(SELECT count(*) FROM research_bar_revisions b
     WHERE b.security_key={key} AND b.provider={price}
       AND b.session_date BETWEEN {start_sql}::date AND {end_sql}::date
       AND b.adjustment_ingested_at<={cutoff}::timestamptz
       AND b.license_status<>{price_right}),
   'restricted_news_revisions',(SELECT count(*) FROM research_news_content_revisions c
     WHERE c.security_key={key} AND c.provider={news}
       AND c.published_at < ({end_sql}::date + interval '1 day')
       AND c.content_ingested_at<={cutoff}::timestamptz
       AND c.license_status<>{news_right})))::text
)
SELECT payload FROM exported ORDER BY ord, day, rid LIMIT {max_rows + 1};
COMMIT;
"""


def _write_csv(path: Path, columns: set[str], rows: list[dict]) -> None:
    with path.open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=sorted(columns), lineterminator="\n")
        writer.writeheader()
        for row in rows:
            writer.writerow({key: "" if row.get(key) is None else str(row[key]).lower()
                             if isinstance(row.get(key), bool) else row.get(key, "") for key in sorted(columns)})


def export(permissions_path: Path, calendar_manifest: Path, output: Path, security_key: str,
           symbol: str, start: date, end: date, as_of: datetime, price_provider: str,
           news_provider: str, max_rows: int = 100_000, include_events: bool = False) -> dict:
    permissions = json.loads(permissions_path.read_text())
    validate_manifest(permissions)
    if start > end or (end - start).days > 3653 or max_rows < 1:
        raise ValueError("Export range or row limit invalid")
    cutoff = as_of.astimezone(timezone.utc)
    if as_of.tzinfo is None or cutoff > datetime.now(timezone.utc):
        raise ValueError("As-of cutoff must be an observed timezone-aware instant")
    if price_provider not in permissions["sources"] or news_provider not in permissions["sources"]:
        raise ValueError("Both providers need explicit research permissions")
    if not symbol or not security_key.startswith("NSE_EQ|"):
        raise ValueError("Canonical NSE security required")
    calendar_path = verify_calendar(calendar_manifest, permissions["dataset_kind"])
    calendar_rows = read_csv(calendar_path, {"date", "status"})
    calendar_dates = {date.fromisoformat(row["date"]): row["status"] for row in calendar_rows}
    if (start < min(calendar_dates) or end > max(calendar_dates)
            or any(status == "SPECIAL_PENDING" for day, status in calendar_dates.items()
                   if start <= day <= end)):
        raise ValueError("Requested range contains unsupported or unverified NSE calendar dates")
    sql = _query(security_key, start, end, cutoff, price_provider, news_provider,
                 permissions["sources"][price_provider]["license_status"],
                 permissions["sources"][news_provider]["license_status"], include_events, max_rows)
    result = subprocess.run(["psql", "-X", "-q", "-t", "-A", "-v", "ON_ERROR_STOP=1", "-c", sql],
                            capture_output=True, text=True, check=False,
                            env=__import__("os").environ | {"PGOPTIONS": "-c default_transaction_read_only=on"})
    if result.returncode:
        raise RuntimeError("PostgreSQL research export failed: " + result.stderr.strip())
    objects = [json.loads(line) for line in result.stdout.splitlines() if line.strip()]
    bars = [item["row"] for item in objects if item["kind"] == "bar"]
    news = [item["row"] for item in objects if item["kind"] == "news"]
    statistics = [item["row"] for item in objects if item["kind"] == "stats"]
    entities = [item["row"] for item in objects if item["kind"] == "entity"]
    runs = [item["row"] for item in objects if item["kind"] == "run"]
    events = [item["row"] for item in objects if item["kind"] == "event"]
    if len(statistics) != 1 or len(objects) > max_rows + 1 or len(bars) + len(news) + len(entities) + len(runs) + len(events) > max_rows:
        raise ValueError("Export statistics missing or row limit exceeded")
    stats = statistics[0]
    if not str(stats["schema_version"]).isdigit() or int(stats["schema_version"]) < (7 if include_events else 5):
        raise ValueError("Required research revision schema is not installed")
    if stats["legacy_bar_gaps"] or stats["legacy_news_gaps"]:
        raise ValueError("Legacy V3/V4 rows lack reconstructable revision history")
    if not bars:
        raise ValueError("No versioned adjusted bars in requested range")
    if any(calendar_dates.get(date.fromisoformat(row["session_date"])) not in ("REGULAR", "SPECIAL")
           for row in bars):
        raise ValueError("Export contains a bar outside verified NSE sessions")
    exported_days = {date.fromisoformat(row["session_date"]) for row in bars}
    stats["missing_sessions"] = sum(start <= day <= end and status in ("REGULAR", "SPECIAL")
                                    and day not in exported_days for day, status in calendar_dates.items())
    output.mkdir(parents=True, exist_ok=True)
    bar_path, news_path = output / "bars.csv", output / "news.csv"
    _write_csv(bar_path, BAR_COLUMNS, bars)
    _write_csv(news_path, NEWS_COLUMNS | ({"headline", "research_link_attested_at"} if include_events else set()), news)
    if include_events:
        for name, columns, rows in (("entities", ENTITY_COLUMNS, entities),
                                    ("runs", RUN_COLUMNS, runs), ("events", EVENT_COLUMNS, events)):
            _write_csv(output / f"{name}.csv", columns, rows)
    hashes = {"bars": hashlib.sha256(bar_path.read_bytes()).hexdigest(),
              "news": hashlib.sha256(news_path.read_bytes()).hexdigest(),
              "calendar": hashlib.sha256(calendar_path.read_bytes()).hexdigest()}
    if include_events:
        hashes.update({name: hashlib.sha256((output / f"{name}.csv").read_bytes()).hexdigest()
                       for name in ("entities", "runs", "events")})
    manifest = {"mode": "RESEARCH", "dataset_kind": permissions["dataset_kind"],
                "sources": permissions["sources"], "securities": [{"symbol": symbol,
                "security_key": security_key}], "bars": "bars.csv", "news": "news.csv",
                "calendar_manifest": str(calendar_manifest.resolve()),
                "schema_version": VERSION, "database_schema_version": stats["schema_version"],
                "snapshot_as_of": cutoff.isoformat(),
                "exported_at": datetime.now(timezone.utc).isoformat(),
                "filters": {"security_key": security_key, "from": start.isoformat(),
                            "to": end.isoformat(), "price_provider": price_provider,
                            "news_provider": news_provider},
                "quality_rejections": stats, "inputs_sha256": hashes,
                "reproducibility_digest": hashlib.sha256(json.dumps(
                    {"filters": [security_key, start.isoformat(), end.isoformat(), cutoff.isoformat(),
                                 price_provider, news_provider], "hashes": hashes},
                    sort_keys=True).encode()).hexdigest()}
    if include_events:
        manifest.update({"event_feature_schema_version": EVENT_SCHEMA,
                         "entities": "entities.csv", "runs": "runs.csv", "events": "events.csv"})
    (output / "manifest.json").write_text(json.dumps(manifest, sort_keys=True, indent=2) + "\n")
    return manifest


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--permissions", type=Path, required=True)
    parser.add_argument("--calendar-manifest", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--security-key", required=True)
    parser.add_argument("--symbol", required=True)
    parser.add_argument("--from", dest="start", type=date.fromisoformat, required=True)
    parser.add_argument("--to", dest="end", type=date.fromisoformat, required=True)
    parser.add_argument("--as-of", type=instant, required=True)
    parser.add_argument("--price-provider", required=True)
    parser.add_argument("--news-provider", required=True)
    parser.add_argument("--include-events", action="store_true")
    args = parser.parse_args()
    print(json.dumps(export(args.permissions, args.calendar_manifest, args.output,
                            args.security_key, args.symbol, args.start, args.end, args.as_of,
                            args.price_provider, args.news_provider, include_events=args.include_events), sort_keys=True))

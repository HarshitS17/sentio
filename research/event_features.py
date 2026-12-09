"""Point-in-time event features from V5 content and V6/V7 classification revisions."""
from __future__ import annotations

from collections import defaultdict
from datetime import datetime
from typing import Callable

EVENT_SCHEMA = "event-features-v1"
EVENT_FEATURES = ("earnings_event_count", "regulatory_event_count",
                  "corporate_action_event_count", "event_story_count",
                  "distinct_publisher_count", "unknown_classification_count")
CORPORATE = frozenset({"DIVIDEND_ANNOUNCEMENT", "STOCK_SPLIT", "BONUS_ISSUE",
                       "MERGER_ACQUISITION", "DEMERGER"})


def point_in_time_events(news: list[dict], entities: list[dict], runs: list[dict],
                         events: list[dict], security_key: str, window_start: datetime,
                         cutoff: datetime, instant: Callable) -> dict[str, float]:
    """Count only revisions actually visible, ingested, and linked to selected V5 content."""
    result = {name: 0.0 for name in EVENT_FEATURES}
    by_article = defaultdict(list)
    for row in news:
        if row.get("security_key") == security_key and row.get("article_id"):
            by_article[row["article_id"]].append(row)
    entity_by_article = defaultdict(list)
    run_by_article = defaultdict(list)
    event_by_article = defaultdict(list)
    for rows, destination in ((entities, entity_by_article), (runs, run_by_article),
                              (events, event_by_article)):
        for row in rows:
            if row.get("security_key") == security_key:
                destination[row.get("article_id")].append(row)
    counted = defaultdict(set)
    publishers = set()
    unknown = 0
    for article_id, revisions in by_article.items():
        contents = {}
        for row in revisions:
            content_id = row.get("content_revision_id")
            if not content_id:
                continue
            key = (row.get("headline"), row.get("story_id"), row.get("publisher"),
                   row.get("source_content_hash"), row.get("content_available_at"),
                   row.get("content_ingested_at"))
            if content_id in contents and contents[content_id][0] != key:
                raise ValueError(f"Conflicting event source content: {article_id}")
            contents[content_id] = (key, row)
        visible = []
        for _, row in contents.values():
            times = [instant(row.get(k)) for k in ("published_at", "provider_available_at",
                "first_ingested_at", "content_available_at", "content_ingested_at")]
            if (all(t is not None and t <= cutoff for t in times)
                    and times[0] <= times[2] and times[1] <= times[2]
                    and times[2] <= times[4] and times[3] <= times[4]
                    and row.get("license_status") in ("VERIFIED_FOR_RESEARCH", "SELF_CREATED_SYNTHETIC")
                    and row.get("headline") and row.get("story_id") and row.get("publisher")):
                visible.append(row)
        if not visible:
            continue
        order = lambda r: (instant(r["content_available_at"]), instant(r["content_ingested_at"]))
        latest = max(order(r) for r in visible)
        selected = [r for r in visible if order(r) == latest]
        if len(selected) != 1:
            raise ValueError(f"Ambiguous event source content: {article_id}")
        content = selected[0]
        content_at = instant(content["content_ingested_at"])
        link_at = instant(content.get("research_link_attested_at"))
        if link_at is None or link_at > cutoff:
            if window_start < content_at <= cutoff:
                unknown += 1
            continue
        source_at = max(content_at, link_at)
        valid_entities = [r for r in entity_by_article[article_id]
                          if all((t := instant(r.get(k))) is not None and t <= cutoff
                                 for k in ("classified_at", "ingested_at"))
                          and instant(r["classified_at"]) <= instant(r["ingested_at"])]
        association = _latest_unique(valid_entities, instant, "resolver_version", article_id)
        valid_runs = [r for r in run_by_article[article_id]
                      if all((t := instant(r.get(k))) is not None and t <= cutoff
                             for k in ("classified_at", "ingested_at"))
                      and instant(r["classified_at"]) <= instant(r["ingested_at"])
                      and r.get("classified_headline") == content["headline"]
                      and r.get("classified_story_id") == content["story_id"]
                      and r.get("classified_source_url") == content["source_url"]]
        run = _latest_unique(valid_runs, instant, "classifier_version", article_id)
        if (not association or association.get("ambiguous") in (True, "true", "True")
                or association.get("quality") != "STRONG" or not run):
            if window_start < source_at <= cutoff:
                unknown += 1
            continue
        matching = [r for r in event_by_article[article_id]
                    if r.get("classifier_version") == run["classifier_version"]
                    and instant(r.get("classified_at")) == instant(run["classified_at"])
                    and all((t := instant(r.get(k))) is not None and t <= cutoff
                            for k in ("classified_at", "ingested_at"))
                    and instant(r["classified_at"]) <= instant(r["ingested_at"])]
        identities = {(r["category"], r["evidence_offset"]) for r in matching}
        if len(identities) != len(matching) or len(matching) != int(run["event_count"]):
            if window_start < source_at <= cutoff:
                unknown += 1
            continue
        available_at = max(source_at, instant(association["ingested_at"]),
                           instant(run["ingested_at"]),
                           *(instant(r["ingested_at"]) for r in matching))
        if not window_start < available_at <= cutoff:
            continue
        story = content["story_id"]
        publishers.add(content["publisher"])
        for row in matching:
            counted[row["category"]].add(story)
    result["earnings_event_count"] = float(len(counted["EARNINGS_RESULTS"]))
    result["regulatory_event_count"] = float(len(counted["REGULATORY_ACTION"]))
    result["corporate_action_event_count"] = float(len(set().union(*(counted[c] for c in CORPORATE))))
    result["event_story_count"] = float(len(set().union(*counted.values()))) if counted else 0.0
    result["distinct_publisher_count"] = float(len(publishers))
    result["unknown_classification_count"] = float(unknown)
    return result


def _latest_unique(rows: list[dict], instant: Callable, version: str, article_id: str) -> dict | None:
    if not rows:
        return None
    latest = max((instant(r["classified_at"]), instant(r["ingested_at"])) for r in rows)
    selected = [r for r in rows if (instant(r["classified_at"]),
                                   instant(r["ingested_at"])) == latest]
    if len({r[version] for r in selected}) != 1 or len(selected) != 1:
        raise ValueError(f"Ambiguous intelligence revision: {article_id}")
    return selected[0]

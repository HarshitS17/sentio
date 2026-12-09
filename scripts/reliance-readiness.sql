-- Read-only. Use a PostgreSQL URI with read-only credentials.
-- Example: psql "$SENTIO_PG_URI" -v ON_ERROR_STOP=1 -f scripts/reliance-readiness.sql
WITH bars AS (
    SELECT count(*) AS stored_bars, count(DISTINCT session_date) AS distinct_sessions,
           min(session_date) AS first_session, max(session_date) AS last_session,
           count(*) FILTER (WHERE adjustment_status = 'VERIFIED' AND adjusted_close IS NOT NULL)
               AS provider_verified_adjusted,
           count(*) FILTER (WHERE adjustment_status <> 'VERIFIED' OR adjusted_close IS NULL)
               AS unresolved_adjustment,
           max(available_at) AS latest_provider_available_at
    FROM adjusted_daily_bars WHERE security_key = 'NSE_EQ|INE002A01018'
), news AS (
    SELECT count(*) AS stored_articles,
           count(DISTINCT story_id) AS distinct_stories,
           count(DISTINCT publisher) AS distinct_publishers,
           count(*) FILTER (WHERE observed_live AND provider_available_at IS NOT NULL)
               AS observed_live_with_availability,
           count(*) FILTER (WHERE NOT observed_live) AS retrospective_backfills
    FROM historical_news WHERE security_key = 'NSE_EQ|INE002A01018'
)
SELECT 'RELIANCE' AS symbol, bars.*, news.*,
       CASE WHEN stored_bars = 0 THEN 'UNAVAILABLE: no acquired bars'
            WHEN provider_verified_adjusted < stored_bars THEN 'INCOMPLETE ADJUSTMENT'
            ELSE 'CHECK LICENSE, ACTIONS, CALENDAR AND POINT-IN-TIME DATA'
       END AS research_gate
FROM bars CROSS JOIN news;

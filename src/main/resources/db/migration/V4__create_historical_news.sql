CREATE TABLE historical_news (
    article_id VARCHAR(64) PRIMARY KEY,
    security_key VARCHAR(32) NOT NULL,
    story_id VARCHAR(64) NOT NULL,
    headline TEXT NOT NULL,
    publisher VARCHAR(200) NOT NULL,
    source_url TEXT NOT NULL,
    published_at TIMESTAMPTZ,
    provider_available_at TIMESTAMPTZ,
    first_ingested_at TIMESTAMPTZ NOT NULL,
    observed_live BOOLEAN NOT NULL,
    provider VARCHAR(80) NOT NULL,
    license_status VARCHAR(32) NOT NULL,
    match_quality VARCHAR(32) NOT NULL,
    sentiment_score REAL,
    sentiment_model VARCHAR(80),
    CHECK (published_at IS NULL OR first_ingested_at >= published_at),
    CHECK (provider_available_at IS NULL OR first_ingested_at >= provider_available_at),
    CHECK (sentiment_score IS NULL OR sentiment_score BETWEEN -1 AND 1)
);
CREATE INDEX idx_historical_news_security_time
    ON historical_news (security_key, published_at DESC, article_id DESC);
CREATE INDEX idx_historical_news_story ON historical_news (security_key, story_id);

CREATE TABLE news_articles (
    article_id VARCHAR(64) PRIMARY KEY,
    ticker VARCHAR(10) NOT NULL,
    title TEXT NOT NULL,
    description TEXT,
    source_url TEXT,
    source_name TEXT,
    published_at TIMESTAMPTZ,
    ingested_at TIMESTAMPTZ NOT NULL,
    sentiment_score REAL NOT NULL,
    sentiment_label VARCHAR(16) NOT NULL,
    sentiment_scored_at TIMESTAMPTZ NOT NULL,
    sentiment_model VARCHAR(64) NOT NULL
);

CREATE INDEX idx_news_articles_sort
    ON news_articles ((COALESCE(published_at, ingested_at)) DESC, article_id DESC);

CREATE INDEX idx_news_articles_ticker_sort
    ON news_articles (ticker, (COALESCE(published_at, ingested_at)) DESC, article_id DESC);

CREATE INDEX idx_news_articles_label_sort
    ON news_articles (sentiment_label, (COALESCE(published_at, ingested_at)) DESC, article_id DESC);

-- Existing V6 rows receive this migration time as a conservative ingestion lower bound.
-- No earlier processing time is inferred for them.
ALTER TABLE news_entity_revisions ADD COLUMN ingested_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp();
ALTER TABLE news_event_revisions ADD COLUMN ingested_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp();
ALTER TABLE news_entity_revisions ADD CONSTRAINT news_entity_clock CHECK (ingested_at >= classified_at);
ALTER TABLE news_event_revisions ADD CONSTRAINT news_event_clock CHECK (ingested_at >= classified_at);

-- A run is necessary to distinguish zero detections from a missing classifier run.
CREATE TABLE news_classification_runs (
    article_id VARCHAR(64) NOT NULL REFERENCES historical_news(article_id),
    security_key VARCHAR(32) NOT NULL,
    classifier_version VARCHAR(80) NOT NULL,
    classified_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    event_count INTEGER NOT NULL CHECK (event_count >= 0 AND event_count <= 20),
    PRIMARY KEY (article_id, security_key, classifier_version),
    CHECK (ingested_at >= classified_at)
);
CREATE INDEX idx_news_runs_security_time ON news_classification_runs
    (security_key, ingested_at DESC, article_id);
CREATE FUNCTION validate_news_run_security() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM news_entity_revisions e WHERE e.article_id=NEW.article_id
        AND e.security_key=NEW.security_key AND NOT e.ambiguous) THEN
        RAISE EXCEPTION 'Classification run has no resolved article association';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER valid_news_run_security BEFORE INSERT ON news_classification_runs
    FOR EACH ROW EXECUTE FUNCTION validate_news_run_security();
CREATE TRIGGER immutable_news_runs BEFORE UPDATE OR DELETE ON news_classification_runs
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

-- New dual-written articles only. Existing V4 rows are never inferred to have
-- a V5 history. The link time is another point-in-time availability gate.
CREATE TABLE research_news_content_links (
    article_id VARCHAR(64) PRIMARY KEY REFERENCES historical_news(article_id),
    content_revision_id VARCHAR(96) NOT NULL UNIQUE
        REFERENCES research_news_content_revisions(content_revision_id),
    attested_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE FUNCTION validate_research_news_link() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM historical_news a JOIN research_news_content_revisions c
            ON c.article_id=a.article_id
        WHERE a.article_id=NEW.article_id AND c.content_revision_id=NEW.content_revision_id
          AND a.security_key=c.security_key AND a.story_id=c.story_id
          AND a.headline=c.headline AND a.publisher=c.publisher
          AND a.provider=c.provider AND a.source_url=c.source_url
          AND a.published_at=c.published_at AND a.provider_available_at=c.provider_available_at
          AND a.first_ingested_at=c.first_ingested_at
          AND c.content_ingested_at<=NEW.attested_at
    ) THEN
        RAISE EXCEPTION 'V4/V5 content link does not match immutable source fields';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER valid_research_news_link BEFORE INSERT ON research_news_content_links
    FOR EACH ROW EXECUTE FUNCTION validate_research_news_link();
CREATE TRIGGER immutable_research_news_links BEFORE UPDATE OR DELETE ON research_news_content_links
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

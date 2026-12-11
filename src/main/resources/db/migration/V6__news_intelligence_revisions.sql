-- Classification clocks describe when Sentio ran these rules, not when an old article was published.
CREATE TABLE news_entity_revisions (
    article_id VARCHAR(64) NOT NULL REFERENCES historical_news(article_id),
    security_key VARCHAR(32) NOT NULL,
    resolver_version VARCHAR(80) NOT NULL,
    classified_at TIMESTAMPTZ NOT NULL,
    evidence TEXT NOT NULL,
    match_method VARCHAR(40) NOT NULL,
    role VARCHAR(20) NOT NULL CHECK (role IN ('PRIMARY','SECONDARY','MENTIONED')),
    quality VARCHAR(20) NOT NULL CHECK (quality IN ('STRONG','AMBIGUOUS')),
    ambiguous BOOLEAN NOT NULL,
    PRIMARY KEY (article_id, security_key, resolver_version)
);
CREATE INDEX idx_news_entity_security_time ON news_entity_revisions
    (security_key, classified_at DESC, article_id);

CREATE TABLE news_event_revisions (
    article_id VARCHAR(64) NOT NULL REFERENCES historical_news(article_id),
    security_key VARCHAR(32) NOT NULL,
    classifier_version VARCHAR(80) NOT NULL,
    category VARCHAR(40) NOT NULL,
    evidence_offset INTEGER NOT NULL CHECK (evidence_offset >= 0),
    classified_at TIMESTAMPTZ NOT NULL,
    evidence TEXT NOT NULL,
    evidence_field VARCHAR(20) NOT NULL CHECK (evidence_field = 'HEADLINE'),
    status VARCHAR(20) NOT NULL CHECK (status IN ('CONFIRMED','REPORTED','RUMORED','UNKNOWN')),
    phase VARCHAR(20) NOT NULL CHECK (phase IN ('ANNOUNCED','PROPOSED','COMPLETED','UNKNOWN')),
    quality VARCHAR(40) NOT NULL,
    PRIMARY KEY (article_id, security_key, classifier_version, category, evidence_offset)
);
CREATE FUNCTION validate_news_event_security() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM news_entity_revisions r WHERE r.article_id = NEW.article_id
        AND r.security_key = NEW.security_key AND NOT r.ambiguous) THEN
        RAISE EXCEPTION 'Event security has no resolved article association';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER valid_news_event_security BEFORE INSERT ON news_event_revisions
    FOR EACH ROW EXECUTE FUNCTION validate_news_event_security();
CREATE INDEX idx_news_event_security_time ON news_event_revisions
    (security_key, classified_at DESC, category);

CREATE TRIGGER immutable_news_entities BEFORE UPDATE OR DELETE ON news_entity_revisions
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();
CREATE TRIGGER immutable_news_events BEFORE UPDATE OR DELETE ON news_event_revisions
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

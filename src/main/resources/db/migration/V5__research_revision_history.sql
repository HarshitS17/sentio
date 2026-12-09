-- Append-only research history. Legacy V1-V4 rows are deliberately not backfilled:
-- their missing revision timestamps cannot be reconstructed truthfully.
CREATE TABLE research_bar_revisions (
    revision_id VARCHAR(96) PRIMARY KEY,
    payload_hash CHAR(64) NOT NULL,
    security_key VARCHAR(32) NOT NULL,
    session_date DATE NOT NULL,
    provider VARCHAR(80) NOT NULL,
    source_url TEXT NOT NULL,
    license_status VARCHAR(32) NOT NULL,
    raw_close NUMERIC(20, 6) NOT NULL CHECK (raw_close > 0),
    adjusted_close NUMERIC(20, 6),
    adjustment_method VARCHAR(120),
    adjustment_factor NUMERIC(24, 12) CHECK (adjustment_factor > 0),
    corporate_action_ref TEXT,
    corporate_action_ambiguous BOOLEAN NOT NULL,
    adjustment_status VARCHAR(40) NOT NULL,
    quality VARCHAR(20) NOT NULL,
    source_available_at TIMESTAMPTZ NOT NULL,
    first_ingested_at TIMESTAMPTZ NOT NULL,
    adjustment_version_at TIMESTAMPTZ NOT NULL,
    adjustment_ingested_at TIMESTAMPTZ NOT NULL,
    supersedes_revision_id VARCHAR(96) REFERENCES research_bar_revisions(revision_id),
    CHECK (first_ingested_at >= source_available_at),
    CHECK (adjustment_ingested_at >= first_ingested_at),
    CHECK (adjustment_ingested_at >= adjustment_version_at),
    CHECK ((adjustment_status = 'VERIFIED' AND adjusted_close > 0 AND adjustment_method IS NOT NULL)
        OR (adjustment_status <> 'VERIFIED' AND adjusted_close IS NULL)),
    CHECK (supersedes_revision_id IS NULL OR supersedes_revision_id <> revision_id),
    UNIQUE (security_key, session_date, provider, adjustment_version_at)
);
CREATE INDEX idx_research_bar_asof ON research_bar_revisions
    (security_key, session_date, adjustment_ingested_at DESC, adjustment_version_at DESC);

CREATE TABLE research_news_content_revisions (
    content_revision_id VARCHAR(96) PRIMARY KEY,
    payload_hash CHAR(64) NOT NULL,
    article_id VARCHAR(64) NOT NULL,
    security_key VARCHAR(32) NOT NULL,
    story_id VARCHAR(64) NOT NULL,
    headline TEXT,
    publisher VARCHAR(200) NOT NULL,
    provider VARCHAR(80) NOT NULL,
    source_url TEXT NOT NULL,
    source_content_hash CHAR(64) NOT NULL,
    published_at TIMESTAMPTZ NOT NULL,
    provider_available_at TIMESTAMPTZ NOT NULL,
    first_ingested_at TIMESTAMPTZ NOT NULL,
    content_available_at TIMESTAMPTZ NOT NULL,
    content_ingested_at TIMESTAMPTZ NOT NULL,
    license_status VARCHAR(32) NOT NULL,
    match_quality VARCHAR(32) NOT NULL,
    supersedes_content_revision_id VARCHAR(96) REFERENCES research_news_content_revisions(content_revision_id),
    CHECK (first_ingested_at >= published_at AND first_ingested_at >= provider_available_at),
    CHECK (content_ingested_at >= first_ingested_at AND content_ingested_at >= content_available_at),
    CHECK (supersedes_content_revision_id IS NULL OR supersedes_content_revision_id <> content_revision_id),
    UNIQUE (article_id, content_available_at)
);
CREATE INDEX idx_research_news_content_asof ON research_news_content_revisions
    (security_key, published_at, content_ingested_at DESC, article_id);
CREATE INDEX idx_research_news_story ON research_news_content_revisions
    (security_key, story_id, article_id);

CREATE TABLE research_sentiment_revisions (
    sentiment_revision_id VARCHAR(96) PRIMARY KEY,
    payload_hash CHAR(64) NOT NULL,
    content_revision_id VARCHAR(96) NOT NULL REFERENCES research_news_content_revisions(content_revision_id),
    sentiment_score REAL NOT NULL CHECK (sentiment_score BETWEEN -1 AND 1),
    sentiment_model VARCHAR(80) NOT NULL,
    sentiment_model_version VARCHAR(80) NOT NULL,
    model_trained_through TIMESTAMPTZ NOT NULL,
    computed_at TIMESTAMPTZ NOT NULL,
    available_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL,
    supersedes_sentiment_revision_id VARCHAR(96) REFERENCES research_sentiment_revisions(sentiment_revision_id),
    CHECK (computed_at >= model_trained_through),
    CHECK (available_at >= computed_at),
    CHECK (ingested_at >= available_at),
    CHECK (supersedes_sentiment_revision_id IS NULL OR supersedes_sentiment_revision_id <> sentiment_revision_id),
    UNIQUE (content_revision_id, available_at)
);
CREATE INDEX idx_research_sentiment_asof ON research_sentiment_revisions
    (content_revision_id, ingested_at DESC, available_at DESC);

-- A superseded version must refer to the same observation, and a correction
-- cannot claim to have arrived before the version it replaces.
CREATE FUNCTION validate_research_revision_link() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME = 'research_bar_revisions' THEN
      IF NEW.supersedes_revision_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM research_bar_revisions prior
            WHERE prior.revision_id = NEW.supersedes_revision_id
              AND prior.security_key = NEW.security_key AND prior.session_date = NEW.session_date
              AND prior.provider = NEW.provider
              AND prior.adjustment_ingested_at < NEW.adjustment_ingested_at
              AND prior.adjustment_version_at <= NEW.adjustment_version_at) THEN
            RAISE EXCEPTION 'Invalid superseded bar revision';
      END IF;
    ELSIF TG_TABLE_NAME = 'research_news_content_revisions' THEN
      IF NEW.supersedes_content_revision_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM research_news_content_revisions prior
            WHERE prior.content_revision_id = NEW.supersedes_content_revision_id
              AND prior.article_id = NEW.article_id AND prior.security_key = NEW.security_key
              AND prior.provider = NEW.provider
              AND prior.content_ingested_at < NEW.content_ingested_at
              AND prior.content_available_at <= NEW.content_available_at) THEN
            RAISE EXCEPTION 'Invalid superseded news revision';
      END IF;
    ELSIF TG_TABLE_NAME = 'research_sentiment_revisions' THEN
      IF NEW.supersedes_sentiment_revision_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM research_sentiment_revisions prior
            WHERE prior.sentiment_revision_id = NEW.supersedes_sentiment_revision_id
              AND prior.content_revision_id = NEW.content_revision_id
              AND prior.ingested_at < NEW.ingested_at AND prior.available_at <= NEW.available_at) THEN
            RAISE EXCEPTION 'Invalid superseded sentiment revision';
      END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER valid_research_bar_link BEFORE INSERT ON research_bar_revisions
    FOR EACH ROW EXECUTE FUNCTION validate_research_revision_link();
CREATE TRIGGER valid_research_news_link BEFORE INSERT ON research_news_content_revisions
    FOR EACH ROW EXECUTE FUNCTION validate_research_revision_link();
CREATE TRIGGER valid_research_sentiment_link BEFORE INSERT ON research_sentiment_revisions
    FOR EACH ROW EXECUTE FUNCTION validate_research_revision_link();

CREATE FUNCTION reject_research_revision_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Research revision history is append-only';
END;
$$;
CREATE TRIGGER immutable_research_bars BEFORE UPDATE OR DELETE ON research_bar_revisions
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();
CREATE TRIGGER immutable_research_news BEFORE UPDATE OR DELETE ON research_news_content_revisions
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();
CREATE TRIGGER immutable_research_sentiment BEFORE UPDATE OR DELETE ON research_sentiment_revisions
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

-- JSONB's canonical ordering gives stable hashes for replay checks. The functions
-- distinguish an exact replay from a conflicting ID or natural-key collision.
CREATE FUNCTION append_research_bar_revision(p JSONB) RETURNS BOOLEAN LANGUAGE plpgsql AS $$
DECLARE h CHAR(64) := encode(sha256(convert_to(p::text, 'UTF8')), 'hex');
BEGIN
    INSERT INTO research_bar_revisions (
        revision_id,payload_hash,security_key,session_date,provider,source_url,license_status,
        raw_close,adjusted_close,adjustment_method,adjustment_factor,corporate_action_ref,
        corporate_action_ambiguous,adjustment_status,quality,source_available_at,
        first_ingested_at,adjustment_version_at,adjustment_ingested_at,supersedes_revision_id)
    VALUES (
        p->>'revision_id',h,p->>'security_key',(p->>'session_date')::date,p->>'provider',
        p->>'source_url',p->>'license_status',(p->>'raw_close')::numeric,
        (p->>'adjusted_close')::numeric,p->>'adjustment_method',
        (p->>'adjustment_factor')::numeric,p->>'corporate_action_ref',
        (p->>'corporate_action_ambiguous')::boolean,p->>'adjustment_status',p->>'quality',
        (p->>'source_available_at')::timestamptz,(p->>'first_ingested_at')::timestamptz,
        (p->>'adjustment_version_at')::timestamptz,(p->>'adjustment_ingested_at')::timestamptz,
        p->>'supersedes_revision_id') ON CONFLICT DO NOTHING;
    IF FOUND THEN RETURN TRUE; END IF;
    IF EXISTS (SELECT 1 FROM research_bar_revisions WHERE revision_id=p->>'revision_id' AND payload_hash=h)
        THEN RETURN FALSE; END IF;
    RAISE EXCEPTION 'Conflicting bar revision ID or source version';
END;
$$;

CREATE FUNCTION append_research_news_content_revision(p JSONB) RETURNS BOOLEAN LANGUAGE plpgsql AS $$
DECLARE h CHAR(64) := encode(sha256(convert_to(p::text, 'UTF8')), 'hex');
BEGIN
    INSERT INTO research_news_content_revisions (
        content_revision_id,payload_hash,article_id,security_key,story_id,headline,publisher,
        provider,source_url,source_content_hash,published_at,provider_available_at,
        first_ingested_at,content_available_at,content_ingested_at,license_status,match_quality,
        supersedes_content_revision_id)
    VALUES (
        p->>'content_revision_id',h,p->>'article_id',p->>'security_key',p->>'story_id',
        p->>'headline',p->>'publisher',p->>'provider',p->>'source_url',p->>'source_content_hash',
        (p->>'published_at')::timestamptz,(p->>'provider_available_at')::timestamptz,
        (p->>'first_ingested_at')::timestamptz,(p->>'content_available_at')::timestamptz,
        (p->>'content_ingested_at')::timestamptz,p->>'license_status',p->>'match_quality',
        p->>'supersedes_content_revision_id') ON CONFLICT DO NOTHING;
    IF FOUND THEN RETURN TRUE; END IF;
    IF EXISTS (SELECT 1 FROM research_news_content_revisions
               WHERE content_revision_id=p->>'content_revision_id' AND payload_hash=h)
        THEN RETURN FALSE; END IF;
    RAISE EXCEPTION 'Conflicting news content revision ID or source version';
END;
$$;

CREATE FUNCTION append_research_sentiment_revision(p JSONB) RETURNS BOOLEAN LANGUAGE plpgsql AS $$
DECLARE h CHAR(64) := encode(sha256(convert_to(p::text, 'UTF8')), 'hex');
BEGIN
    INSERT INTO research_sentiment_revisions (
        sentiment_revision_id,payload_hash,content_revision_id,sentiment_score,sentiment_model,
        sentiment_model_version,model_trained_through,computed_at,available_at,ingested_at,
        supersedes_sentiment_revision_id)
    VALUES (
        p->>'sentiment_revision_id',h,p->>'content_revision_id',
        (p->>'sentiment_score')::real,p->>'sentiment_model',p->>'sentiment_model_version',
        (p->>'model_trained_through')::timestamptz,(p->>'computed_at')::timestamptz,
        (p->>'available_at')::timestamptz,(p->>'ingested_at')::timestamptz,
        p->>'supersedes_sentiment_revision_id') ON CONFLICT DO NOTHING;
    IF FOUND THEN RETURN TRUE; END IF;
    IF EXISTS (SELECT 1 FROM research_sentiment_revisions
               WHERE sentiment_revision_id=p->>'sentiment_revision_id' AND payload_hash=h)
        THEN RETURN FALSE; END IF;
    RAISE EXCEPTION 'Conflicting sentiment revision ID or source version';
END;
$$;

-- Prospective capture is independent of historical research revisions and model inputs.
CREATE TABLE prospective_observations (
    observation_id CHAR(64) PRIMARY KEY,
    observation_type VARCHAR(24) NOT NULL CHECK (observation_type IN ('PRICE','NEWS','CORPORATE_ACTION')),
    security_key VARCHAR(32) NOT NULL,
    ticker VARCHAR(16) NOT NULL,
    source_id VARCHAR(80) NOT NULL,
    source_record_id VARCHAR(256) NOT NULL,
    source_url TEXT NOT NULL,
    source_event_at TIMESTAMPTZ,
    source_timestamp_text VARCHAR(100),
    source_timezone VARCHAR(80),
    first_seen_at TIMESTAMPTZ NOT NULL,
    ingested_at TIMESTAMPTZ NOT NULL,
    measurement NUMERIC(24, 10),
    measurement_unit VARCHAR(24),
    headline TEXT,
    publisher VARCHAR(200),
    action_type VARCHAR(80),
    raw_sha256 CHAR(64) NOT NULL,
    schema_version VARCHAR(40) NOT NULL,
    supersedes_id CHAR(64) REFERENCES prospective_observations(observation_id),
    provenance_ref TEXT NOT NULL,
    permission_ref TEXT NOT NULL,
    CONSTRAINT prospective_event_clock CHECK (source_event_at IS NULL OR source_event_at <= ingested_at),
    CHECK ((source_timestamp_text IS NULL AND source_timezone IS NULL AND source_event_at IS NULL)
        OR (source_timestamp_text IS NOT NULL AND source_timezone IS NOT NULL AND source_event_at IS NOT NULL)),
    CHECK ((observation_type = 'PRICE' AND measurement > 0 AND measurement_unit IS NOT NULL
            AND headline IS NULL AND action_type IS NULL)
        OR (observation_type = 'NEWS' AND headline IS NOT NULL AND publisher IS NOT NULL
            AND measurement IS NULL AND action_type IS NULL)
        OR (observation_type = 'CORPORATE_ACTION' AND action_type IS NOT NULL
            AND headline IS NULL))
);
CREATE INDEX idx_prospective_security_time ON prospective_observations
    (security_key, ingested_at DESC, observation_id);
CREATE INDEX idx_prospective_source_time ON prospective_observations
    (source_id, ingested_at DESC);

CREATE FUNCTION validate_prospective_observation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    -- PostgreSQL is authoritative; callers cannot backdate either storage clock.
    NEW.first_seen_at := clock_timestamp();
    NEW.ingested_at := NEW.first_seen_at;
    -- Exact replay remains harmless even after a later revision exists.
    IF EXISTS (SELECT 1 FROM prospective_observations p WHERE p.source_id = NEW.source_id
          AND p.source_record_id = NEW.source_record_id AND p.observation_type = NEW.observation_type
          AND p.observation_id = NEW.observation_id) THEN
        RETURN NEW;
    END IF;
    IF NEW.supersedes_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM prospective_observations p WHERE p.observation_id = NEW.supersedes_id
          AND p.source_id = NEW.source_id AND p.source_record_id = NEW.source_record_id
          AND p.observation_type = NEW.observation_type
          AND p.observation_id <> NEW.observation_id
    ) THEN
        RAISE EXCEPTION 'Invalid prospective supersession';
    END IF;
    IF NEW.supersedes_id IS NULL AND EXISTS (
        SELECT 1 FROM prospective_observations p WHERE p.source_id = NEW.source_id
          AND p.source_record_id = NEW.source_record_id AND p.observation_type = NEW.observation_type
          AND p.observation_id <> NEW.observation_id
    ) THEN
        RAISE EXCEPTION 'Changed source record requires supersession';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER valid_prospective_observation BEFORE INSERT ON prospective_observations
    FOR EACH ROW EXECUTE FUNCTION validate_prospective_observation();
CREATE TRIGGER immutable_prospective_observation BEFORE UPDATE OR DELETE ON prospective_observations
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

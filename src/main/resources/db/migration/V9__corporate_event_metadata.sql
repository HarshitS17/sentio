-- V8 holds identity, source/publication time, database clocks, grant and revision chain.
-- Add disclosure-only fields without changing existing action rows or their constraints.
CREATE TABLE corporate_disclosure_details (
    observation_id CHAR(64) PRIMARY KEY REFERENCES prospective_observations(observation_id),
    document_identifier VARCHAR(180) NOT NULL,
    issuer_name VARCHAR(200) NOT NULL,
    event_category VARCHAR(40) NOT NULL,
    event_title VARCHAR(1000) NOT NULL,
    classification_version VARCHAR(60) NOT NULL,
    classification_basis VARCHAR(40) NOT NULL,
    provenance_kind VARCHAR(12) NOT NULL CHECK (provenance_kind IN ('OFFICIAL','SYNTHETIC')),
    source_revision VARCHAR(180),
    attribution TEXT NOT NULL,
    display_permitted BOOLEAN NOT NULL,
    content_sha256 CHAR(64) CHECK (content_sha256 ~ '^[0-9a-f]{64}$')
);
CREATE TRIGGER immutable_disclosure BEFORE UPDATE OR DELETE ON corporate_disclosure_details
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

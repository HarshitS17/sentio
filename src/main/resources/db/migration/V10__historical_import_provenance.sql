-- File audits link to V8 revisions, including V9 disclosure details.
CREATE TABLE historical_import_files (
    source_id varchar(80) NOT NULL,
    file_sha256 text NOT NULL CHECK (file_sha256 ~ '^[0-9a-f]{64}$'),
    original_sha256 text NOT NULL CHECK (original_sha256 ~ '^[0-9a-f]{64}$'),
    mapping_ref text NOT NULL,
    validation jsonb NOT NULL,
    record_type text NOT NULL CHECK (record_type IN ('PRICE','ACTION','DISCLOSURE')),
    operator_id text NOT NULL CHECK (length(operator_id) BETWEEN 1 AND 80),
    policy jsonb NOT NULL CHECK (policy ? 'source' AND policy->>'source' = source_id),
    row_count integer NOT NULL CHECK (row_count BETWEEN 1 AND 5000),
    imported_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (source_id,file_sha256)
);
CREATE TABLE historical_import_rows (
    source_id varchar(80) NOT NULL,
    file_sha256 text NOT NULL,
    row_number integer NOT NULL CHECK (row_number >= 2),
    record_key text NOT NULL,
    revision integer NOT NULL CHECK (revision > 0),
    observation_id char(64) NOT NULL REFERENCES prospective_observations,
    payload jsonb NOT NULL,
    outcome text NOT NULL CHECK (outcome IN ('INSERTED','REVISED','DUPLICATE')),
    PRIMARY KEY (source_id,file_sha256,row_number),
    UNIQUE (source_id,file_sha256,record_key),
    FOREIGN KEY (source_id,file_sha256) REFERENCES historical_import_files DEFERRABLE INITIALLY DEFERRED
);
CREATE UNIQUE INDEX historical_import_revision ON historical_import_rows(source_id,record_key,revision)
    WHERE outcome <> 'DUPLICATE';
CREATE TRIGGER immutable_import_file BEFORE UPDATE OR DELETE ON historical_import_files
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();
CREATE TRIGGER immutable_import_row BEFORE UPDATE OR DELETE ON historical_import_rows
    FOR EACH ROW EXECUTE FUNCTION reject_research_revision_change();

CREATE FUNCTION stamp_historical_import_file() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.imported_at := clock_timestamp();
    RETURN NEW;
END;
$$;
CREATE TRIGGER stamp_file BEFORE INSERT ON historical_import_files
    FOR EACH ROW EXECUTE FUNCTION stamp_historical_import_file();

CREATE TABLE writer_guard (
    id integer PRIMARY KEY CHECK (id = 1)
);
INSERT INTO writer_guard VALUES (1);

CREATE TABLE evidence (
    evidence_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider varchar(128) NOT NULL,
    dataset varchar(128) NOT NULL,
    category varchar(32) NOT NULL,
    logical_id varchar(64) NOT NULL,
    revision_id varchar(64) NOT NULL,
    assertion_fingerprint varchar(64) NOT NULL,
    normalization_version integer NOT NULL CHECK (normalization_version = 1),
    source_evidence jsonb NOT NULL,
    acquisition_evidence jsonb NOT NULL,
    fingerprint_evidence jsonb NOT NULL,
    retention_evidence jsonb NOT NULL,
    expires_ns numeric(30,0) NOT NULL,
    UNIQUE (logical_id, revision_id, assertion_fingerprint)
);
CREATE INDEX evidence_scope_cut ON evidence(provider, dataset, category, logical_id, evidence_id);
CREATE INDEX evidence_expiry ON evidence(expires_ns);

CREATE TABLE visibility (
    evidence_id bigint PRIMARY KEY REFERENCES evidence ON DELETE CASCADE,
    observed_ns numeric(30,0) NOT NULL
);
CREATE INDEX visibility_cut ON visibility(observed_ns, evidence_id);

CREATE TABLE disposition (
    disposition_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    evidence_id bigint NOT NULL REFERENCES evidence ON DELETE CASCADE,
    result varchar(48) NOT NULL,
    detail varchar(48) NOT NULL,
    UNIQUE (evidence_id, result, detail)
);

CREATE TABLE anonymous_disposition (
    bucket_ns numeric(30,0) NOT NULL,
    outcome varchar(32) NOT NULL,
    detail varchar(512) NOT NULL,
    occurrences bigint NOT NULL CHECK (occurrences > 0),
    PRIMARY KEY(bucket_ns, outcome, detail)
);

CREATE TABLE checkpoint (
    provider varchar(128) NOT NULL,
    dataset varchar(128) NOT NULL,
    route varchar(32) NOT NULL CHECK (route = 'IN_MEMORY'),
    environment varchar(32) NOT NULL CHECK (environment = 'SYNTHETIC'),
    partition_id varchar(128) NOT NULL,
    generation uuid NOT NULL,
    version bigint NOT NULL CHECK (version >= 0),
    cursor_kind varchar(12) NOT NULL CHECK (cursor_kind IN ('ORDERED', 'OPAQUE', 'POLL')),
    cursor_value varchar(128) NOT NULL,
    category varchar(32) NOT NULL,
    expires_ns numeric(30,0) NOT NULL,
    pending_cursor varchar(128),
    pending_evidence bigint[],
    sealed boolean NOT NULL DEFAULT false,
    CHECK ((pending_cursor IS NULL) = (pending_evidence IS NULL)),
    CHECK (pending_evidence IS NULL OR cardinality(pending_evidence) BETWEEN 1 AND 256),
    CHECK (NOT sealed OR pending_cursor IS NULL),
    PRIMARY KEY (provider, dataset, route, environment, partition_id)
);

CREATE TABLE eligible_output (
    publication_id varchar(64) PRIMARY KEY,
    evidence_id bigint NOT NULL REFERENCES evidence ON DELETE CASCADE,
    contract_version integer NOT NULL CHECK (contract_version = 1),
    cut_ns numeric(30,0) NOT NULL,
    eligibility_evidence jsonb NOT NULL,
    UNIQUE (evidence_id, contract_version)
);

CREATE TABLE outbox (
    publication_id varchar(64) PRIMARY KEY REFERENCES eligible_output ON DELETE CASCADE,
    owner_generation uuid NOT NULL,
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 10),
    state varchar(20) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING', 'RETRY', 'EXHAUSTED', 'CONFIRMED')),
    retry_ns numeric(30,0),
    last_error varchar(32),
    CHECK ((state = 'RETRY') = (retry_ns IS NOT NULL))
);

-- Purge the complete subject if any of its assertions expires. Keeping an earlier
-- assertion after deleting its successor could make it appear current again.
CREATE FUNCTION purge_fixture(max_subjects integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, gmie_fixture AS $$
DECLARE
    now_ns numeric := trunc(extract(epoch FROM clock_timestamp()) * 1000000000);
    removed integer;
BEGIN
    IF max_subjects IS NULL OR max_subjects < 1 OR max_subjects > 256 THEN
        RAISE EXCEPTION 'Invalid fixture cleanup limit';
    END IF;
    PERFORM id FROM writer_guard FOR UPDATE;
    WITH expired AS (
        SELECT logical_id FROM evidence WHERE expires_ns <= now_ns
        GROUP BY logical_id ORDER BY logical_id LIMIT max_subjects
    )
    DELETE FROM evidence WHERE logical_id IN (SELECT logical_id FROM expired);
    GET DIAGNOSTICS removed = ROW_COUNT;
    DELETE FROM anonymous_disposition WHERE bucket_ns IN
        (SELECT bucket_ns FROM anonymous_disposition WHERE bucket_ns < now_ns - 86400000000000
         ORDER BY bucket_ns LIMIT max_subjects);
    DELETE FROM checkpoint WHERE (provider, dataset, route, environment, partition_id) IN
        (SELECT provider, dataset, route, environment, partition_id FROM checkpoint
         WHERE expires_ns <= now_ns ORDER BY expires_ns LIMIT max_subjects);
    RETURN removed;
END
$$;
REVOKE ALL ON FUNCTION purge_fixture(integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION purge_fixture(integer) TO gmie_fixture_runtime;
GRANT USAGE ON SCHEMA gmie_fixture TO gmie_fixture_runtime;
GRANT SELECT ON writer_guard TO gmie_fixture_runtime;
GRANT UPDATE (id) ON writer_guard TO gmie_fixture_runtime;
GRANT SELECT, INSERT ON evidence, visibility, disposition, eligible_output TO gmie_fixture_runtime;
GRANT SELECT, INSERT, UPDATE ON checkpoint, anonymous_disposition, outbox TO gmie_fixture_runtime;
GRANT USAGE ON ALL SEQUENCES IN SCHEMA gmie_fixture TO gmie_fixture_runtime;
GRANT SELECT ON flyway_schema_history TO gmie_fixture_runtime;

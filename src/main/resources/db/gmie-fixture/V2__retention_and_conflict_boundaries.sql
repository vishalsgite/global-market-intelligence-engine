ALTER TABLE evidence ADD COLUMN historical_retention_evidence jsonb;
ALTER TABLE evidence ADD COLUMN integrity_temporal jsonb;
ALTER TABLE evidence ADD COLUMN integrity_expires_ns numeric(30,0);
ALTER TABLE evidence ADD COLUMN integrity_policy_evidence jsonb;
ALTER TABLE evidence ADD CHECK ((integrity_temporal IS NULL) = (integrity_expires_ns IS NULL));
ALTER TABLE evidence ADD CHECK ((integrity_temporal IS NULL) = (integrity_policy_evidence IS NULL));
ALTER TABLE checkpoint ADD COLUMN retention_evidence jsonb;
ALTER TABLE eligible_output ADD COLUMN expires_ns numeric(30,0);
ALTER TABLE writer_guard ADD COLUMN legacy_replay_floor_ns numeric(30,0);

CREATE FUNCTION fixture_now_ns() RETURNS numeric
LANGUAGE sql VOLATILE SET search_path = pg_catalog AS $$
    SELECT trunc(extract(epoch FROM clock_timestamp()) * 1000000000)
$$;

-- Any prior V1 allocation makes it impossible to establish whether V1 erased a subject.
-- A fresh V1 schema in a clean install has not allocated an evidence identifier.
UPDATE writer_guard SET legacy_replay_floor_ns = fixture_now_ns()
WHERE (SELECT is_called FROM evidence_evidence_id_seq) OR EXISTS (SELECT 1 FROM checkpoint);

CREATE TABLE replay_floor (
    provider varchar(128) NOT NULL,
    dataset varchar(128) NOT NULL,
    floor_ns numeric(30,0) NOT NULL,
    PRIMARY KEY (provider, dataset)
);
GRANT SELECT ON replay_floor TO gmie_fixture_runtime;

CREATE TABLE checkpoint_dependency (
    provider varchar(128) NOT NULL,
    dataset varchar(128) NOT NULL,
    route varchar(32) NOT NULL,
    environment varchar(32) NOT NULL,
    partition_id varchar(128) NOT NULL,
    evidence_id bigint NOT NULL REFERENCES evidence ON DELETE CASCADE,
    PRIMARY KEY (provider, dataset, route, environment, partition_id, evidence_id),
    FOREIGN KEY (provider, dataset, route, environment, partition_id) REFERENCES checkpoint ON DELETE CASCADE
);
CREATE INDEX checkpoint_dependency_evidence ON checkpoint_dependency(evidence_id);
GRANT SELECT, INSERT ON checkpoint_dependency TO gmie_fixture_runtime;

-- This internal marker has the evidence lifetime. It has no publication ID or output content.
CREATE TABLE output_preparation (
    evidence_id bigint PRIMARY KEY REFERENCES evidence ON DELETE CASCADE
);
GRANT SELECT, INSERT ON output_preparation TO gmie_fixture_runtime;

CREATE FUNCTION fixture_replay_floor(provider_key varchar, dataset_key varchar) RETURNS numeric
LANGUAGE sql STABLE SET search_path = pg_catalog, gmie_fixture AS $$
    SELECT greatest(g.legacy_replay_floor_ns,r.floor_ns)
    FROM writer_guard g LEFT JOIN replay_floor r ON r.provider=provider_key AND r.dataset=dataset_key
    WHERE g.id=1
$$;

CREATE FUNCTION fixture_subject_expiry(subject varchar) RETURNS numeric
LANGUAGE sql STABLE SET search_path = pg_catalog, gmie_fixture AS $$
    SELECT min(CASE WHEN historical_retention_evidence IS NULL THEN '-Infinity'::numeric ELSE expires_ns END)
    FROM evidence WHERE logical_id = subject
$$;

CREATE FUNCTION fixture_checkpoint_expiry(provider_key varchar, dataset_key varchar, partition_key varchar) RETURNS numeric
LANGUAGE sql STABLE SET search_path = pg_catalog, gmie_fixture AS $$
    SELECT least(
        CASE WHEN c.retention_evidence IS NULL THEN '-Infinity'::numeric ELSE c.expires_ns END,
        (SELECT min(fixture_subject_expiry(e.logical_id))
           FROM checkpoint_dependency d JOIN evidence e USING (evidence_id)
          WHERE (d.provider,d.dataset,d.route,d.environment,d.partition_id) =
                (c.provider,c.dataset,c.route,c.environment,c.partition_id)))
    FROM checkpoint c
    WHERE c.provider=provider_key AND c.dataset=dataset_key AND c.partition_id=partition_key
      AND c.route='IN_MEMORY' AND c.environment='SYNTHETIC'
$$;

CREATE OR REPLACE FUNCTION purge_fixture(max_subjects integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, gmie_fixture AS $$
DECLARE
    now_ns numeric;
    expired_subjects varchar[];
    removed integer;
BEGIN
    IF max_subjects IS NULL OR max_subjects < 1 OR max_subjects > 256 THEN
        RAISE EXCEPTION 'Invalid fixture cleanup limit';
    END IF;
    PERFORM id FROM writer_guard FOR UPDATE;
    now_ns := fixture_now_ns();
    SELECT array_agg(logical_id) INTO expired_subjects FROM (
        SELECT logical_id FROM evidence
        WHERE expires_ns <= now_ns OR historical_retention_evidence IS NULL
        GROUP BY logical_id ORDER BY logical_id LIMIT max_subjects
    ) expired;

    INSERT INTO replay_floor(provider,dataset,floor_ns)
    SELECT provider,dataset,now_ns FROM (
        SELECT provider,dataset FROM evidence WHERE logical_id = ANY(expired_subjects)
        UNION
        SELECT provider,dataset FROM checkpoint WHERE expires_ns <= now_ns OR retention_evidence IS NULL
    ) scopes
    ON CONFLICT (provider,dataset) DO UPDATE SET floor_ns=greatest(replay_floor.floor_ns,excluded.floor_ns);

    -- Drop a checkpoint with a purged dependency before its foreign key can disappear.
    DELETE FROM checkpoint c WHERE EXISTS (
        SELECT 1 FROM checkpoint_dependency d JOIN evidence e USING (evidence_id)
        WHERE (d.provider,d.dataset,d.route,d.environment,d.partition_id) =
              (c.provider,c.dataset,c.route,c.environment,c.partition_id) AND e.logical_id = ANY(expired_subjects)
    );
    DELETE FROM evidence WHERE logical_id = ANY(expired_subjects);
    GET DIAGNOSTICS removed = ROW_COUNT;

    DELETE FROM eligible_output WHERE publication_id IN (
        SELECT publication_id FROM eligible_output WHERE expires_ns <= now_ns OR expires_ns IS NULL
        ORDER BY publication_id LIMIT max_subjects
    );
    DELETE FROM anonymous_disposition WHERE bucket_ns IN (
        SELECT bucket_ns FROM anonymous_disposition WHERE bucket_ns < now_ns - 86400000000000
        ORDER BY bucket_ns LIMIT max_subjects
    );
    DELETE FROM checkpoint WHERE (provider,dataset,route,environment,partition_id) IN (
        SELECT provider,dataset,route,environment,partition_id FROM checkpoint
        WHERE expires_ns <= now_ns OR retention_evidence IS NULL ORDER BY expires_ns LIMIT max_subjects
    );
    RETURN removed;
END
$$;

CREATE FUNCTION enforce_fixture_commit_expiry() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, gmie_fixture AS $$
DECLARE
    deadline numeric;
BEGIN
    CASE TG_TABLE_NAME
        WHEN 'evidence' THEN
            deadline := fixture_subject_expiry(NEW.logical_id);
        WHEN 'checkpoint' THEN
            deadline := fixture_checkpoint_expiry(NEW.provider,NEW.dataset,NEW.partition_id);
        WHEN 'visibility', 'disposition' THEN
            SELECT fixture_subject_expiry(e.logical_id) INTO deadline FROM evidence e WHERE e.evidence_id=NEW.evidence_id;
        WHEN 'outbox' THEN
            SELECT least(coalesce(o.expires_ns, '-Infinity'::numeric), fixture_subject_expiry(e.logical_id))
            INTO deadline FROM eligible_output o JOIN evidence e USING (evidence_id)
            WHERE o.publication_id=NEW.publication_id;
    END CASE;
    IF deadline IS NULL OR deadline <= fixture_now_ns() THEN
        RAISE EXCEPTION 'Fixture retention expired before commit' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END
$$;

CREATE CONSTRAINT TRIGGER evidence_commit_expiry AFTER INSERT ON evidence
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();
CREATE CONSTRAINT TRIGGER checkpoint_open_expiry AFTER INSERT ON checkpoint
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();
CREATE CONSTRAINT TRIGGER checkpoint_progress_expiry AFTER UPDATE OF version,pending_cursor,sealed ON checkpoint
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();
CREATE CONSTRAINT TRIGGER visibility_commit_expiry AFTER INSERT ON visibility
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();
CREATE CONSTRAINT TRIGGER disposition_commit_expiry AFTER INSERT ON disposition
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();
CREATE CONSTRAINT TRIGGER outbox_commit_expiry AFTER INSERT OR UPDATE ON outbox
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION enforce_fixture_commit_expiry();

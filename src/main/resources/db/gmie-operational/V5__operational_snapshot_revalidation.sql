-- Track changes to evidence actually consulted by a repeatable-read assessment.
-- Quotes, account reservations and independent broker positions do not change these versions.
CREATE TABLE normalized_read_version (
    stream_id uuid PRIMARY KEY,
    generation bigint NOT NULL CHECK (generation>0)
);

CREATE FUNCTION advance_normalized_read_version() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE stream uuid; previous_stream uuid;
BEGIN
    IF TG_TABLE_NAME='evidence_stream' THEN
        stream=CASE WHEN TG_OP='DELETE' THEN OLD.id ELSE NEW.id END;
        IF TG_OP='UPDATE' THEN previous_stream=OLD.id; END IF;
    ELSE
        stream=CASE WHEN TG_OP='DELETE' THEN OLD.stream_id ELSE NEW.stream_id END;
        IF TG_OP='UPDATE' THEN previous_stream=OLD.stream_id; END IF;
    END IF;
    INSERT INTO normalized_read_version AS v VALUES(stream,1)
      ON CONFLICT(stream_id) DO UPDATE SET generation=v.generation+1;
    IF previous_stream IS NOT NULL AND previous_stream<>stream THEN
        INSERT INTO normalized_read_version AS v VALUES(previous_stream,1)
          ON CONFLICT(stream_id) DO UPDATE SET generation=v.generation+1;
    END IF;
    RETURN NULL;
END $$;

CREATE TRIGGER read_version_stream AFTER INSERT OR UPDATE OR DELETE ON evidence_stream
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();
CREATE TRIGGER read_version_rights AFTER INSERT OR UPDATE OR DELETE ON evidence_permission
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();
CREATE TRIGGER read_version_evidence AFTER INSERT OR UPDATE OR DELETE ON normalized_evidence
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();
CREATE TRIGGER read_version_witness AFTER INSERT OR UPDATE OR DELETE ON normalized_witness
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();
CREATE TRIGGER read_version_conflict AFTER INSERT OR UPDATE OR DELETE ON normalized_conflict
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();
CREATE TRIGGER read_version_floor AFTER INSERT OR UPDATE OR DELETE ON normalized_floor
    FOR EACH ROW EXECUTE FUNCTION advance_normalized_read_version();

CREATE FUNCTION normalized_read_versions(p_streams uuid[]) RETURNS TABLE (generation bigint)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT COALESCE(v.generation,0) FROM unnest(p_streams) WITH ORDINALITY AS s(id,ordinal)
    LEFT JOIN normalized_read_version v ON v.stream_id=s.id
    WHERE cardinality(p_streams) BETWEEN 1 AND 512 ORDER BY s.ordinal
$$;

-- An already scheduled revocation constrains the delivery deadline even if no new DML occurs.
CREATE OR REPLACE VIEW normalized_access AS
    SELECT s.*,g.edition,LEAST(g.ends_at,COALESCE(g.revoked_at,g.ends_at)) AS ends_at,
        g.store_normalized,g.read_normalized,g.retention_seconds
    FROM evidence_stream s JOIN evidence_permission g ON g.stream_id=s.id
    WHERE g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp()
      AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
      AND g.fingerprint AND g.replay_fence
      AND (s.namespace='SYNTHETIC')=(SELECT environment='VERIFICATION' FROM public.gmie_operational_installation);

REVOKE ALL ON normalized_read_version FROM PUBLIC;
REVOKE ALL ON FUNCTION advance_normalized_read_version(),normalized_read_versions(uuid[]) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION normalized_read_versions(uuid[]) TO gmie_ops_runtime;

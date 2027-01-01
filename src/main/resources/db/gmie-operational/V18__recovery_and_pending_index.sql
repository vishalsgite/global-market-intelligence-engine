-- Installation bootstrap is deliberately outside the restored application schema.
-- Both SQL read surfaces and owned mutations must refuse an unsealed installation.
SELECT public.gmie_bind_ledger();

CREATE FUNCTION require_continuity() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF public.gmie_recovery_state() IS DISTINCT FROM 'ACTIVE' THEN
        RAISE EXCEPTION 'Installation requires re-attestation' USING ERRCODE='P0R01';
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION require_continuity() FROM PUBLIC;

CREATE TRIGGER recovery_lease BEFORE INSERT OR UPDATE OR DELETE ON mbdc_reader_lease
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();
CREATE TRIGGER recovery_account BEFORE INSERT OR UPDATE OR DELETE ON lease
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();

-- Missing rights normally trigger erasure. A quarantined copy cannot decide
-- that a missing permission view authorizes live maintenance or a new witness.
CREATE TRIGGER recovery_quotes BEFORE UPDATE OR DELETE ON evidence
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();
CREATE TRIGGER recovery_normalized BEFORE DELETE ON normalized_evidence
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();
CREATE TRIGGER recovery_witness BEFORE INSERT ON normalized_witness
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();
CREATE TRIGGER recovery_cursor BEFORE DELETE ON mbdc_position
    FOR EACH STATEMENT EXECUTE FUNCTION require_continuity();

CREATE OR REPLACE VIEW permissions_now AS
SELECT r.*, o.evidence AS owner_evidence, p.evidence AS rights_evidence, p.acquire, p.process,
       p.retain_normalized, p.read_normalized, p.retain_replay_floor, p.retention_seconds,
       LEAST(o.ends_at, p.ends_at) AS permission_until
FROM route r JOIN owner_approval o ON o.route_id = r.id JOIN usage_permission p ON p.route_id = r.id
WHERE o.known_at <= clock_timestamp() AND p.known_at <= clock_timestamp()
  AND o.starts_at <= clock_timestamp() AND p.starts_at <= clock_timestamp()
  AND o.ends_at > clock_timestamp() AND p.ends_at > clock_timestamp()
  AND (o.revoked_at IS NULL OR o.revoked_at > clock_timestamp())
  AND (p.revoked_at IS NULL OR p.revoked_at > clock_timestamp())
    AND (SELECT public.gmie_recovery_state())='ACTIVE';

CREATE OR REPLACE VIEW normalized_access AS
    SELECT s.*,g.edition,LEAST(g.ends_at,COALESCE(g.revoked_at,g.ends_at)) AS ends_at,
        g.store_normalized,g.read_normalized,g.retention_seconds
    FROM evidence_stream s JOIN evidence_permission g ON g.stream_id=s.id
    WHERE g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp()
      AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
      AND g.fingerprint AND g.replay_fence
      AND (s.namespace='SYNTHETIC')=(SELECT environment='VERIFICATION' FROM public.gmie_operational_installation)
    AND (SELECT public.gmie_recovery_state())='ACTIVE';

CREATE OR REPLACE FUNCTION mbdc_assert_owner(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription AND stream_id=p_stream FOR UPDATE;
    IF NOT FOUND OR public.gmie_recovery_state() IS DISTINCT FROM 'ACTIVE' OR NOT EXISTS(
        SELECT 1 FROM mbdc_reader_lease l JOIN mbdc_subscription s ON s.id=l.subscription
        WHERE l.subscription=p_subscription AND l.incarnation=p_owner AND l.generation=p_generation
          AND LEAST(l.valid_until,s.position_grant_ends,s.revoked_at)>clock_timestamp())
    THEN RAISE EXCEPTION 'MBDC owner fenced' USING ERRCODE='P0F01'; END IF;
END $$;

-- A derived work list. Never modify an evidence row to mark it witnessed:
-- that would replace the admission transaction identity used for historical reads.
CREATE TABLE mbdc_pending_witness (
    stream_id uuid NOT NULL,
    revision varchar(64) NOT NULL,
    admitted_at timestamptz NOT NULL,
    PRIMARY KEY(stream_id,revision),
    FOREIGN KEY(stream_id,revision) REFERENCES normalized_evidence ON DELETE CASCADE
);
REVOKE ALL ON mbdc_pending_witness FROM PUBLIC;
CREATE INDEX mbdc_pending_order ON mbdc_pending_witness(stream_id,admitted_at,revision);
CREATE FUNCTION maintain_pending_witness() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF TG_TABLE_NAME='normalized_witness' THEN
        DELETE FROM mbdc_pending_witness WHERE stream_id=NEW.stream_id AND revision=NEW.revision;
    ELSIF EXISTS(SELECT FROM evidence_stream WHERE id=NEW.stream_id AND family='MBDC' AND category='MARKET') THEN
        INSERT INTO mbdc_pending_witness VALUES(NEW.stream_id,NEW.revision,NEW.admitted_at);
    END IF;
    RETURN NULL;
END $$;
REVOKE ALL ON FUNCTION maintain_pending_witness() FROM PUBLIC;
CREATE TRIGGER register_pending AFTER INSERT ON normalized_evidence
    FOR EACH ROW EXECUTE FUNCTION maintain_pending_witness();
CREATE TRIGGER finish_pending AFTER INSERT ON normalized_witness
    FOR EACH ROW EXECUTE FUNCTION maintain_pending_witness();

INSERT INTO mbdc_pending_witness
    SELECT e.stream_id,e.revision,e.admitted_at FROM normalized_evidence e
    JOIN evidence_stream s ON s.id=e.stream_id AND s.family='MBDC' AND s.category='MARKET'
    WHERE NOT EXISTS(SELECT FROM normalized_witness w WHERE w.stream_id=e.stream_id AND w.revision=e.revision);

CREATE OR REPLACE FUNCTION witness_owned_mbdc(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint,p_batch int)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer;
BEGIN
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    IF p_batch IS NULL OR p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid visibility bound'; END IF;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND disposition='INCLUDED'
        AND LEAST(ends_at,revoked_at)>clock_timestamp() FOR SHARE;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    INSERT INTO normalized_witness
    -- Walk pending keys in order. Per-key probes allow an early stop after
    -- p_batch eligible rows even when there is a much larger valid backlog.
    SELECT p.stream_id,p.revision,c.committed,GREATEST(c.committed,clock_timestamp())
      FROM (SELECT stream_id,revision,admitted_at FROM mbdc_pending_witness
            WHERE stream_id=p_stream ORDER BY admitted_at,revision OFFSET 0) p
      CROSS JOIN LATERAL (
        SELECT pg_xact_commit_timestamp(e.xmin) AS committed
        FROM normalized_evidence e JOIN normalized_access a ON e.stream_id=a.id AND e.permission_edition=a.edition
        WHERE e.stream_id=p.stream_id AND e.revision=p.revision AND a.store_normalized
          AND e.expires_at>clock_timestamp()
          AND EXISTS(SELECT 1 FROM mbdc_delivery d JOIN mbdc_instrument_scope i
              ON i.subscription=d.subscription AND i.edition=d.scope_edition
              WHERE d.subscription=p_subscription AND d.stream_id=e.stream_id AND d.revision=e.revision
                AND i.disposition='INCLUDED' AND LEAST(i.ends_at,i.revoked_at)>clock_timestamp())
        LIMIT 1) c
      WHERE c.committed IS NOT NULL
      ORDER BY p.admitted_at,p.revision LIMIT p_batch ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS n=ROW_COUNT;
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    RETURN n;
END $$;

-- Mixed endpoints in V7. Preserve minimum_cut <= decision with the floor and
-- the strict witness/known/seal bounds with the ceiling. No stored clock changes.
CREATE FUNCTION intelligence_quote_lineage_v1(p_plan uuid,p_edition uuid,p_audience text,p_digest text,
    p_upper timestamptz,p_horizon integer,p_floor timestamptz)
RETURNS TABLE (recipient text,policy text,plan_expiry timestamptz,cell text,state text,revision text,predecessor text,
    amount numeric,unit text,basis text,source_at timestamptz,generated_at timestamptz,received_at timestamptz,
    committed_at timestamptz,visible_at timestamptz,expires_at timestamptz,opens_at timestamptz,closes_at timestamptz,
    fresh_seconds integer,calendar text,definition text,disclose_value boolean,
    subject_id text,parent_revision text)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT v.* FROM intelligence_quote_lineage_v1(p_plan,p_edition,p_audience,p_digest,p_upper,p_horizon) v
     WHERE public.gmie_recovery_state()='ACTIVE'
       AND p_upper-p_floor IN (interval '0',interval '1 microsecond')
       AND EXISTS(SELECT FROM intelligence_plan_v2 a WHERE a.plan_id=p_plan AND a.edition=p_edition
                  AND a.audience=p_audience AND a.minimum_cut<=p_floor)
     ORDER BY v.cell
$$;
REVOKE ALL ON FUNCTION intelligence_quote_lineage_v1(uuid,uuid,text,text,timestamptz,integer,timestamptz) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION intelligence_quote_lineage_v1(uuid,uuid,text,text,timestamptz,integer,timestamptz) TO gmie_ops_runtime;

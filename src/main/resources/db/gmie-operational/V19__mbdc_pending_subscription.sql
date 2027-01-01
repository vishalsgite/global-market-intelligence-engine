CREATE OR REPLACE FUNCTION witness_owned_mbdc(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint,p_batch int)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer;
BEGIN
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    IF p_batch IS NULL OR p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid visibility bound'; END IF;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND disposition='INCLUDED'
        AND LEAST(ends_at,revoked_at)>clock_timestamp() FOR SHARE;
    IF NOT FOUND OR NOT EXISTS (SELECT FROM mbdc_pending_witness WHERE stream_id=p_stream) THEN
        PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
        RETURN 0;
    END IF;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    INSERT INTO normalized_witness
    -- Semi-join first. A sparse subscriber can drive this from its delivery
    -- key, while a small tail can probe mbdc_delivery_revision. Never cut
    -- the prefix before the per-key expiry, scope and commit checks below.
    SELECT p.stream_id,p.revision,c.committed,GREATEST(c.committed,clock_timestamp())
      FROM (SELECT w.stream_id,w.revision,w.admitted_at FROM mbdc_pending_witness w
            WHERE w.stream_id=p_stream AND EXISTS (
                SELECT FROM mbdc_delivery d
                WHERE d.subscription=p_subscription AND d.stream_id=w.stream_id AND d.revision=w.revision)) p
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

CREATE OR REPLACE FUNCTION witness_owned_mbdc(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint,p_batch int)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer;
BEGIN
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    IF p_batch IS NULL OR p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid visibility bound'; END IF;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND disposition='INCLUDED'
        AND LEAST(ends_at,revoked_at)>clock_timestamp() FOR SHARE;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    -- Separate the anti-join from volatile authority predicates. V16 could probe the
    -- delivery and replay the entire witness list for every already confirmed row.
    -- Only candidate identities and clocks are materialized within this statement.
    -- Apply the batch limit after all authority, expiry and commit tests.
    INSERT INTO normalized_witness
    WITH pending AS MATERIALIZED (
        SELECT e.stream_id,e.revision,e.permission_edition,e.expires_at,e.admitted_at,e.xmin AS inserted
          FROM normalized_evidence e
          WHERE e.stream_id=p_stream
            AND NOT EXISTS(SELECT 1 FROM normalized_witness w
                WHERE w.stream_id=e.stream_id AND w.revision=e.revision)
    )
    SELECT e.stream_id,e.revision,c.committed,GREATEST(c.committed,clock_timestamp())
      FROM normalized_access a JOIN pending e ON e.stream_id=a.id AND e.permission_edition=a.edition
      CROSS JOIN LATERAL (SELECT pg_xact_commit_timestamp(e.inserted) AS committed) c
      WHERE a.id=p_stream AND a.store_normalized AND c.committed IS NOT NULL AND e.expires_at>clock_timestamp()
        AND EXISTS(SELECT 1 FROM mbdc_delivery d JOIN mbdc_instrument_scope i
            ON i.subscription=d.subscription AND i.edition=d.scope_edition
            WHERE d.subscription=p_subscription AND d.stream_id=e.stream_id AND d.revision=e.revision
              AND i.disposition='INCLUDED' AND LEAST(i.ends_at,i.revoked_at)>clock_timestamp())
      ORDER BY e.admitted_at,e.revision LIMIT p_batch ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS n=ROW_COUNT;
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    RETURN n;
END $$;

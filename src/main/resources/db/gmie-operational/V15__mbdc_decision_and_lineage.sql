-- The preflight and the write may use separate connections. A replacement approval,
-- even with identical business fields, requires a new reader decision.
CREATE FUNCTION mbdc_decision(p_subscription uuid,p_provider text,p_instrument uuid,p_token bigint,
    p_start timestamptz,p_end timestamptz,p_receipt timestamptz,p_binding text,p_exclusion text)
RETURNS TABLE(disposition text,scope_edition uuid,permission_edition uuid)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    WITH verdict AS MATERIALIZED (
        SELECT mbdc_interval_scope(p_subscription,p_provider,p_instrument,p_token,
            p_start,p_end,p_receipt,p_binding,p_exclusion) AS state
    )
    SELECT CASE WHEN v.state IN ('INCLUDED','EXCLUDED') AND a.scope_id IS NULL THEN 'UNKNOWN' ELSE v.state END,
           a.scope_id,a.grant_id
    FROM verdict v LEFT JOIN LATERAL (
        SELECT i.edition AS scope_id,g.edition AS grant_id
        FROM mbdc_instrument_scope i JOIN mbdc_subscription s ON s.id=i.subscription
          JOIN normalized_access g ON g.id=s.stream_id
        WHERE i.subscription=p_subscription AND i.provider=p_provider AND i.instrument=p_instrument
          AND i.provider_token=p_token AND i.disposition=v.state
          AND i.effective_from<=p_start AND p_start<i.effective_to AND p_end<=i.effective_to
          AND i.known_at<p_receipt AND LEAST(i.ends_at,i.revoked_at)>clock_timestamp()
    ) a ON true
$$;

-- Take locks in V14 order. The full interval, current rights and cursor are still
-- checked by the V14 writers. Locking the subscription also fences new scope inserts.
CREATE FUNCTION mbdc_pin(p_subscription uuid,p_stream uuid,p_scope uuid,p_permission uuid,
    p_provider text,p_instrument uuid,p_token bigint,p_start timestamptz,p_end timestamptz,p_receipt timestamptz,
    p_disposition text,p_ref text) RETURNS boolean
LANGUAGE plpgsql SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription AND stream_id=p_stream FOR UPDATE;
    IF NOT FOUND THEN RETURN false; END IF;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND provider=p_provider
        AND (instrument=p_instrument OR provider_token=p_token) FOR SHARE;
    IF p_disposition='INCLUDED' THEN
        PERFORM 1 FROM evidence_stream WHERE id=p_stream FOR UPDATE;
    END IF;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream
        AND (p_permission IS NULL OR edition=p_permission) FOR SHARE;
    IF NOT FOUND THEN RETURN false; END IF;
    IF p_scope IS NULL THEN RETURN p_permission IS NULL AND p_disposition='INCLUDED'; END IF;
    -- Recheck after any lock wait. No other matching edition may take over if
    -- this one expires during admission. No new scope can be inserted under us.
    RETURN p_permission IS NOT NULL AND EXISTS (
        SELECT 1 FROM mbdc_decision(p_subscription,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,
            CASE WHEN p_disposition='INCLUDED' THEN p_ref ELSE '' END,
            CASE WHEN p_disposition='EXCLUDED' THEN p_ref ELSE '' END)
        WHERE disposition=p_disposition AND scope_edition=p_scope AND permission_edition=p_permission);
END $$;

CREATE FUNCTION exclude_pinned_mbdc(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,
    p_offset bigint,p_provider text,p_instrument uuid,p_token bigint,p_start timestamptz,p_end timestamptz,
    p_receipt timestamptz,p_exclusion text,p_scope uuid,p_permission uuid) RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF NOT mbdc_pin(p_subscription,p_stream,p_scope,p_permission,p_provider,p_instrument,p_token,
        p_start,p_end,p_receipt,'EXCLUDED',p_exclusion) THEN RETURN false; END IF;
    RETURN exclude_mbdc_interval(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition,
        p_offset,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,p_exclusion);
END $$;

CREATE FUNCTION admit_pinned_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
    p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
    p_document jsonb,p_assertion jsonb,p_provider text,p_instrument uuid,p_token bigint,p_receipt timestamptz,
    p_start timestamptz,p_end timestamptz,p_binding text,p_scope uuid,p_permission uuid) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF p_binding IS NULL OR p_document#>>'{clocks,PRODUCER_DURABLE,evidenceReference}' IS DISTINCT FROM p_binding
      OR NOT mbdc_pin(p_subscription,p_stream,p_scope,p_permission,p_provider,p_instrument,p_token,
          p_start,p_end,p_receipt,'INCLUDED',p_binding) THEN RETURN 'DENIED'; END IF;
    -- An additional delivery must never grant a second publisher authority over a
    -- candle. Use the first document, even after a delivery mapping has been purged.
    -- Preserve pre-binding point retries under the exact V11 comparison. A legacy
    -- candle lacking the original binding cannot establish correction authority.
    IF EXISTS (SELECT 1 FROM normalized_evidence e WHERE e.stream_id=p_stream
          AND e.revision IN (p_revision,p_predecessor)
          AND (p_start<>p_end OR e.document#>>'{clocks,PRODUCER_DURABLE,evidenceReference}'
              IS DISTINCT FROM 'mbdc-authenticated-broker-read-witness')
          AND e.document#>>'{clocks,PRODUCER_DURABLE,evidenceReference}' IS DISTINCT FROM p_binding)
      THEN RETURN 'DENIED'; END IF;
    RETURN admit_bound_mbdc(p_subscription,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_stream,p_key,
        p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion,p_provider,p_instrument,
        p_token,p_receipt,p_start,p_end,p_binding);
END $$;

REVOKE EXECUTE ON FUNCTION
    exclude_mbdc_interval(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text),
    admit_bound_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text)
    FROM gmie_ops_runtime;
REVOKE ALL ON FUNCTION mbdc_pin(uuid,uuid,uuid,uuid,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text),
    mbdc_decision(uuid,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text),
    exclude_pinned_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid),
    admit_pinned_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION mbdc_decision(uuid,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text),
    exclude_pinned_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid),
    admit_pinned_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid)
    TO gmie_ops_runtime;

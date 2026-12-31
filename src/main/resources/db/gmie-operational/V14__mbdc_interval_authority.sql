-- No implied upgrade of a free-form V6 reference. Keep old evidence and disputes intact.
ALTER TABLE mbdc_delivery ADD COLUMN scope_edition uuid REFERENCES mbdc_instrument_scope(edition);
CREATE INDEX mbdc_delivery_revision ON mbdc_delivery(stream_id,revision);
REVOKE UPDATE ON mbdc_instrument_scope FROM gmie_ops_rights;
GRANT UPDATE(revoked_at) ON mbdc_instrument_scope TO gmie_ops_rights;

CREATE FUNCTION mbdc_scope_change() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    -- Serialize new authorities with admissions, including previously absent token aliases.
    IF TG_OP='INSERT' THEN
        PERFORM 1 FROM mbdc_subscription WHERE id=NEW.subscription FOR UPDATE;
    ELSIF OLD.revoked_at IS NOT NULL AND (NEW.revoked_at IS NULL OR NEW.revoked_at>OLD.revoked_at) THEN
        RAISE EXCEPTION 'Revocation requires a new scope edition';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER mbdc_scope_change BEFORE INSERT OR UPDATE ON mbdc_instrument_scope
    FOR EACH ROW EXECUTE FUNCTION mbdc_scope_change();

CREATE FUNCTION mbdc_fixed_epoch() RETURNS trigger LANGUAGE plpgsql SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    IF (NEW.id,NEW.stream_id,NEW.cluster_id,NEW.topic_id,NEW.topic,NEW.partition,NEW.first_offset)
        IS DISTINCT FROM (OLD.id,OLD.stream_id,OLD.cluster_id,OLD.topic_id,OLD.topic,OLD.partition,OLD.first_offset)
        OR NEW.position_grant_ends>OLD.position_grant_ends
        OR OLD.revoked_at IS NOT NULL AND (NEW.revoked_at IS NULL OR NEW.revoked_at>OLD.revoked_at) THEN
        RAISE EXCEPTION 'Subscription epoch cannot be rebound or revived';
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION mbdc_fixed_epoch() FROM PUBLIC;
CREATE TRIGGER mbdc_fixed_epoch BEFORE UPDATE ON mbdc_subscription FOR EACH ROW EXECUTE FUNCTION mbdc_fixed_epoch();

-- No released baseline contract proves completeness for a truncated bootstrap.
CREATE FUNCTION mbdc_reader_position(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int)
RETURNS TABLE(resume bigint,complete_prefix boolean)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT mbdc_position_at(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition),s.first_offset=0
    FROM mbdc_subscription s WHERE s.id=p_subscription AND s.stream_id=p_stream AND s.cluster_id=p_cluster
        AND s.topic_id=p_topic_id AND s.topic=p_topic AND s.partition=p_partition
$$;
REVOKE ALL ON FUNCTION mbdc_reader_position(uuid,uuid,text,text,text,int) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION mbdc_reader_position(uuid,uuid,text,text,text,int) TO gmie_ops_runtime;

-- Points use start=end=floor(t). A non-empty half-open bucket uses floor(start), ceil(end).
-- Count all intersecting authorities; two partial grants cannot be stitched into one.
CREATE FUNCTION mbdc_interval_scope(p_subscription uuid,p_provider text,p_instrument uuid,p_token bigint,
    p_start timestamptz,p_end timestamptz,p_receipt timestamptz,p_binding text,p_exclusion text) RETURNS text
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT CASE WHEN count(*)>1 THEN 'CONTRADICTORY'
      WHEN count(*)=0 THEN 'UNKNOWN'
      WHEN NOT bool_and(i.instrument=p_instrument AND i.provider_token=p_token) THEN 'CONTRADICTORY'
      WHEN NOT bool_and(i.effective_from<=p_start AND i.effective_to>=p_end) THEN 'UNKNOWN'
      WHEN bool_and(g.namespace='SYNTHETIC') THEN min(i.disposition)
      WHEN bool_and(i.disposition='INCLUDED' AND p_binding ~ '^mbdc-binding-v1:[a-f0-9]{64}$'
                    AND i.authority_ref=p_binding) THEN 'INCLUDED'
      WHEN bool_and(i.disposition='EXCLUDED' AND p_exclusion ~ '^mbdc-exclusion-v1:[a-f0-9]{64}$'
                    AND i.authority_ref=p_exclusion) THEN 'EXCLUDED'
      ELSE 'UNKNOWN' END
    FROM mbdc_instrument_scope i JOIN mbdc_subscription s ON s.id=i.subscription
      JOIN normalized_access g ON g.id=s.stream_id
    WHERE i.subscription=p_subscription AND i.provider=p_provider AND p_provider='KITE' AND s.first_offset=0
      AND g.category='MARKET' AND g.store_normalized AND (g.namespace='SYNTHETIC' OR
          (g.family='MBDC' AND g.namespace='LIVE' AND g.route='STREAM'))
      AND (i.instrument=p_instrument OR i.provider_token=p_token)
      AND p_start<=p_end AND p_start<i.effective_to AND
          (CASE WHEN p_start=p_end THEN i.effective_from<=p_start ELSE i.effective_from<p_end END)
      AND (s.topic='marketdata.ticks.normalized')=(p_start=p_end)
      AND i.known_at<p_receipt AND p_end<=p_receipt AND p_receipt<=clock_timestamp()
      AND LEAST(i.ends_at,i.revoked_at,s.position_grant_ends,s.revoked_at)>clock_timestamp()
$$;

CREATE FUNCTION exclude_mbdc_interval(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,
    p_offset bigint,p_provider text,p_instrument uuid,p_token bigint,p_start timestamptz,p_end timestamptz,
    p_receipt timestamptz,p_exclusion text) RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND provider=p_provider
        AND (instrument=p_instrument OR provider_token=p_token) FOR SHARE;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    IF mbdc_interval_scope(p_subscription,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,'',p_exclusion)
        IS DISTINCT FROM 'EXCLUDED' THEN RETURN false; END IF;
    -- V6 retains only the excluded offset and its independently bounded expiry.
    RETURN exclude_mbdc(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition,p_offset,
        p_provider,p_instrument,p_token,p_start,p_receipt);
END $$;

CREATE FUNCTION admit_bound_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
      p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
      p_document jsonb,p_assertion jsonb,p_provider text,p_instrument uuid,p_token bigint,p_receipt timestamptz,
      p_start timestamptz,p_end timestamptz,p_binding text) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE result text; approved uuid;
BEGIN
    IF (SELECT environment FROM public.gmie_operational_installation) IS DISTINCT FROM 'PRODUCTION'
      OR p_key[1] IS DISTINCT FROM 'MBDC' OR p_key[8] IS DISTINCT FROM 'LIVE'
      OR p_document#>>'{value,instrument}' IS DISTINCT FROM p_instrument::text
      OR p_document#>>'{source,qualification}' IS DISTINCT FROM 'mbdc-native-market'
      OR p_source IS NULL OR p_end<p_source OR p_end-p_source>interval '1 microsecond'
      OR (p_topic='marketdata.candles.corrected') IS DISTINCT FROM (p_action='CORRECTION')
      OR p_action NOT IN ('ORIGINAL','CORRECTION') THEN RETURN 'DENIED'; END IF;
    -- EvidenceDocument writes Instant.toString(): zero, three, six or nine fractional digits.
    IF regexp_replace(p_document#>>'{clocks,PROVIDER_OBSERVATION,earliest}', '(\.[0-9]{6})[0-9]{3}Z$', '\1Z')::timestamptz IS DISTINCT FROM p_source
      OR p_document#>>'{clocks,PROVIDER_OBSERVATION,latest}' IS DISTINCT FROM p_document#>>'{clocks,PROVIDER_OBSERVATION,earliest}'
      OR p_document->>'change' IS DISTINCT FROM p_action THEN RETURN 'DENIED'; END IF;
    IF p_start=p_end THEN
        IF p_source<>p_end OR p_document->'clocks' ?| ARRAY['CANDLE_START','CANDLE_END'] THEN RETURN 'DENIED'; END IF;
    ELSE
        IF regexp_replace(p_document#>>'{clocks,CANDLE_START,earliest}', '(\.[0-9]{6})[0-9]{3}Z$', '\1Z')::timestamptz IS DISTINCT FROM p_start
          OR regexp_replace(p_document#>>'{clocks,CANDLE_END,earliest}', '(\.[0-9]{6})[0-9]{3}Z$', '\1Z')::timestamptz IS DISTINCT FROM p_source
          OR ((p_document#>>'{clocks,CANDLE_END,earliest}') ~ '\.[0-9]{9}Z$') IS DISTINCT FROM (p_end>p_source)
          OR p_document#>>'{clocks,CANDLE_END,earliest}' IS DISTINCT FROM p_document#>>'{clocks,PROVIDER_OBSERVATION,earliest}'
          OR p_source-p_start NOT IN (interval '1 minute',interval '5 minutes',interval '15 minutes')
          OR p_topic NOT IN ('marketdata.candles.corrected','marketdata.candles.'||
              (extract(epoch FROM p_source-p_start)/60)::integer||'m') THEN RETURN 'DENIED'; END IF;
    END IF;
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND provider=p_provider
        AND (instrument=p_instrument OR provider_token=p_token) FOR SHARE;
    PERFORM 1 FROM evidence_stream WHERE id=p_stream FOR UPDATE;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    IF mbdc_interval_scope(p_subscription,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,p_binding,'')
        IS DISTINCT FROM 'INCLUDED' THEN RETURN 'DENIED'; END IF;
    -- A matching OHLC image alone does not prove the same source and calendar edition.
    IF p_predecessor IS NOT NULL AND EXISTS (SELECT 1 FROM normalized_evidence
            WHERE stream_id=p_stream AND revision=p_predecessor)
       AND NOT EXISTS (SELECT 1 FROM mbdc_delivery d JOIN mbdc_instrument_scope i ON i.edition=d.scope_edition
            WHERE d.stream_id=p_stream AND d.revision=p_predecessor AND i.authority_ref=p_binding) THEN
        RETURN 'DENIED';
    END IF;
    SELECT edition INTO STRICT approved FROM mbdc_instrument_scope
      WHERE subscription=p_subscription AND provider=p_provider AND instrument=p_instrument AND provider_token=p_token
        AND disposition='INCLUDED' AND authority_ref=p_binding AND effective_from<=p_start AND effective_to>p_start
        AND effective_to>=p_end AND known_at<p_receipt AND LEAST(ends_at,revoked_at)>clock_timestamp();
    result=admit_mbdc_row(p_subscription,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_stream,p_key,p_subject,
        p_revision,p_predecessor,p_action,p_source,p_document,p_assertion);
    IF result IN ('STORED','DUPLICATE') THEN
        UPDATE mbdc_delivery SET scope_edition=approved WHERE subscription=p_subscription AND source_offset=p_offset
          AND scope_edition IS NULL AND xmin=pg_current_xact_id()::xid;
    END IF;
    RETURN result;
END $$;

-- Normalized and old point-only writers must not bypass the independently scoped routes.
CREATE FUNCTION admit_independent_evidence(p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,
    p_action text,p_source timestamptz,p_document jsonb,p_assertion jsonb) RETURNS text
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT CASE WHEN p_key[1]='MBDC' THEN 'DENIED' ELSE
        admit_normalized(p_stream,p_key,p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion) END
$$;
REVOKE EXECUTE ON FUNCTION admit_normalized(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
    admit_authenticated_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz),
    exclude_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz) FROM gmie_ops_runtime;
REVOKE ALL ON FUNCTION mbdc_scope_change(),mbdc_interval_scope(uuid,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text),
    exclude_mbdc_interval(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text),
    admit_bound_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text),
    admit_independent_evidence(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION mbdc_interval_scope(uuid,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text),
    exclude_mbdc_interval(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text),
    admit_bound_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text),
    admit_independent_evidence(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb) TO gmie_ops_runtime;
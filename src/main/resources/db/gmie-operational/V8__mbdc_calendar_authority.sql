-- Calendar endpoints are an independent authenticated read scope, not an entitlement inferred from Kafka.
CREATE TABLE mbdc_calendar_permission (
    stream_id uuid NOT NULL REFERENCES evidence_stream,
    segment varchar(20) NOT NULL CHECK (segment IN ('NSE_EQUITY','NSE_FNO')),
    origin varchar(275) NOT NULL CHECK (origin ~ '^https://[A-Za-z0-9][A-Za-z0-9.-]*(:[0-9]{1,5})?$'),
    calendar varchar(120) NOT NULL, venue varchar(120) NOT NULL, version varchar(120) NOT NULL,
    authority_ref varchar(120) NOT NULL,
    known_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
    revoked_at timestamptz,
    PRIMARY KEY(stream_id,segment)
);

CREATE FUNCTION mbdc_calendar_access(p_stream uuid,p_key text[],p_segment text,p_origin text,p_calendar text,p_venue text,p_version text)
RETURNS timestamptz LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT LEAST(c.ends_at,COALESCE(c.revoked_at,c.ends_at),g.ends_at)
    FROM mbdc_calendar_permission c JOIN normalized_access g ON g.id=c.stream_id
    WHERE c.stream_id=p_stream AND c.segment=p_segment AND c.origin=p_origin
      AND (c.calendar,c.venue,c.version)=(p_calendar,p_venue,p_version)
      AND p_key=ARRAY[g.family,g.provider,g.dataset,g.route,g.category,g.schema_version,g.entitlement_ref,g.namespace]::text[]
      AND g.category='PUBLICATION' AND g.store_normalized AND g.read_normalized
      AND g.family IN ('MBDC','SYNTHETIC')
      AND c.known_at<=clock_timestamp() AND c.starts_at<=clock_timestamp() AND c.ends_at>clock_timestamp()
      AND (c.revoked_at IS NULL OR c.revoked_at>clock_timestamp())
$$;

REVOKE ALL ON mbdc_calendar_permission FROM PUBLIC;
REVOKE ALL ON FUNCTION mbdc_calendar_access(uuid,text[],text,text,text,text,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION mbdc_calendar_access(uuid,text[],text,text,text,text,text) TO gmie_ops_runtime;
GRANT SELECT ON evidence_stream,mbdc_calendar_permission TO gmie_ops_authorizer;
GRANT INSERT (stream_id,segment,origin,calendar,venue,version,authority_ref,starts_at,ends_at),
      UPDATE (revoked_at) ON mbdc_calendar_permission TO gmie_ops_authorizer;


CREATE FUNCTION admit_mbdc_calendar(p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,
    p_action text,p_source timestamptz,p_document jsonb,p_assertion jsonb,p_segment text,p_origin text,p_calendar text,p_venue text,p_version text)
RETURNS text LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    PERFORM 1 FROM mbdc_calendar_permission WHERE stream_id=p_stream AND segment=p_segment FOR SHARE;
    IF mbdc_calendar_access(p_stream,p_key,p_segment,p_origin,p_calendar,p_venue,p_version) IS NULL THEN RETURN 'DENIED'; END IF;
    RETURN admit_normalized(p_stream,p_key,p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion);
END $$;
REVOKE ALL ON FUNCTION admit_mbdc_calendar(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,text,text,text,text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION admit_mbdc_calendar(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,text,text,text,text) TO gmie_ops_runtime;

-- Verification keeps the existing fixture entry point. Production commits must prove the exact
-- independently approved provider binding in the same transaction as the durable offset.
ALTER FUNCTION admit_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb)
    RENAME TO admit_mbdc_row;
REVOKE EXECUTE ON FUNCTION admit_mbdc_row(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb)
    FROM gmie_ops_runtime;

CREATE FUNCTION admit_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
      p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
      p_document jsonb,p_assertion jsonb) RETURNS text
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT CASE WHEN (SELECT environment='VERIFICATION' FROM public.gmie_operational_installation)
      THEN admit_mbdc_row(p_subscription,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_stream,p_key,p_subject,
           p_revision,p_predecessor,p_action,p_source,p_document,p_assertion) ELSE 'DENIED' END
$$;

CREATE FUNCTION admit_authenticated_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
      p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
      p_document jsonb,p_assertion jsonb,p_provider text,p_instrument uuid,p_token bigint,p_receipt timestamptz) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF (SELECT environment FROM public.gmie_operational_installation)<>'PRODUCTION' OR p_key[1]<>'MBDC' OR p_key[8]<>'LIVE'
      OR p_document->'value'->>'instrument' IS DISTINCT FROM p_instrument::text THEN RETURN 'DENIED'; END IF;
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    PERFORM 1 FROM mbdc_instrument_scope
      WHERE subscription=p_subscription AND provider=p_provider AND (instrument=p_instrument OR provider_token=p_token)
      FOR SHARE;
    IF mbdc_scope_at(p_subscription,p_provider,p_instrument,p_token,p_source,p_receipt)<>'INCLUDED' THEN RETURN 'DENIED'; END IF;
    RETURN admit_mbdc_row(p_subscription,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_stream,p_key,p_subject,
        p_revision,p_predecessor,p_action,p_source,p_document,p_assertion);
END $$;

REVOKE ALL ON FUNCTION admit_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
    admit_authenticated_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION admit_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
    admit_authenticated_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz)
    TO gmie_ops_runtime;


CREATE TABLE intelligence_permission (
    plan_id uuid NOT NULL,
    audience varchar(24) NOT NULL CHECK (audience IN ('SERVICE_3','CONSTITUENT_ENGINE')),
    recipient varchar(120) NOT NULL,
    digest varchar(64) NOT NULL CHECK (digest ~ '^[a-f0-9]{64}$'),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
    revoked_at timestamptz,
    PRIMARY KEY(plan_id,audience,digest)
);

CREATE FUNCTION intelligence_access(p_plan uuid,p_audience text,p_digest text)
RETURNS TABLE(recipient text,expires timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT p.recipient,LEAST(p.ends_at,COALESCE(p.revoked_at,p.ends_at))
  FROM intelligence_permission p WHERE p.plan_id=p_plan AND p.audience=p_audience AND p.digest=p_digest
    AND p.starts_at<=clock_timestamp() AND p.ends_at>clock_timestamp()
    AND (p.revoked_at IS NULL OR p.revoked_at>clock_timestamp())
$$;

CREATE TABLE mbdc_subscription (
    id uuid PRIMARY KEY,
    stream_id uuid NOT NULL REFERENCES evidence_stream,
    cluster_id varchar(64) NOT NULL,
    topic_id varchar(64) NOT NULL,
    topic varchar(80) NOT NULL CHECK(topic IN ('marketdata.ticks.normalized','marketdata.candles.1m',
                                               'marketdata.candles.5m','marketdata.candles.15m','marketdata.candles.corrected')),
    partition integer NOT NULL CHECK(partition>=0),
    first_offset bigint NOT NULL CHECK(first_offset>=0),
    position_grant_ends timestamptz NOT NULL,
    revoked_at timestamptz,
    UNIQUE(cluster_id,topic_id,partition)
);
CREATE TABLE mbdc_position (
    subscription uuid PRIMARY KEY REFERENCES mbdc_subscription,
    next_offset bigint NOT NULL CHECK(next_offset>=0)
);
CREATE TABLE mbdc_delivery (
    subscription uuid NOT NULL REFERENCES mbdc_subscription,
    source_offset bigint NOT NULL CHECK(source_offset>=0),
    stream_id uuid NOT NULL,
    revision varchar(64) NOT NULL,
    PRIMARY KEY(subscription,source_offset),
    FOREIGN KEY(stream_id,revision) REFERENCES normalized_evidence ON DELETE CASCADE
);

CREATE FUNCTION mbdc_position_at(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int)
RETURNS bigint LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT COALESCE(p.next_offset,s.first_offset)
    FROM mbdc_subscription s JOIN normalized_access g ON g.id=s.stream_id LEFT JOIN mbdc_position p ON p.subscription=s.id
    WHERE s.id=p_subscription AND s.stream_id=p_stream AND s.cluster_id=p_cluster AND s.topic_id=p_topic_id
      AND s.topic=p_topic AND s.partition=p_partition AND s.position_grant_ends>clock_timestamp()
      AND (s.revoked_at IS NULL OR s.revoked_at>clock_timestamp()) AND g.store_normalized
$$;

CREATE FUNCTION admit_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
      p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
      p_document jsonb,p_assertion jsonb) RETURNS text LANGUAGE plpgsql SECURITY DEFINER
SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE expected bigint; disposition text;
BEGIN
  PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
  expected=mbdc_position_at(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition);
  IF expected IS NULL THEN RETURN 'DENIED'; END IF;
  IF p_offset<expected THEN
    IF EXISTS(SELECT 1 FROM mbdc_delivery d WHERE d.subscription=p_subscription AND d.source_offset=p_offset AND d.revision=p_revision) THEN
      disposition=admit_normalized(p_stream,p_key,p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion);
      IF disposition='STORED' THEN RAISE EXCEPTION 'Previously consumed evidence cannot be restored'; END IF;
      RETURN disposition;
    END IF;
    RETURN 'REPLAY';
  END IF;
  IF p_offset<>expected OR p_offset=9223372036854775807 THEN RETURN 'INCOMPATIBLE'; END IF;
  disposition=admit_normalized(p_stream,p_key,p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion);
  IF disposition IN ('STORED','DUPLICATE') THEN
    INSERT INTO mbdc_delivery VALUES(p_subscription,p_offset,p_stream,p_revision);
    INSERT INTO mbdc_position VALUES(p_subscription,p_offset+1)
      ON CONFLICT(subscription) DO UPDATE SET next_offset=EXCLUDED.next_offset;
  END IF;
  RETURN disposition;
END $$;

CREATE FUNCTION purge_mbdc_positions(p_subscription uuid) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n int;
BEGIN
  -- Keep the signed first-offset binding tombstoned when its independent position permission ends.
  -- Reopening an expired assignment requires a new authorized subscription and baseline proof.
  PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
  IF EXISTS(SELECT 1 FROM mbdc_subscription s WHERE s.id=p_subscription AND
      (s.position_grant_ends<=clock_timestamp() OR s.revoked_at<=clock_timestamp())) THEN
    UPDATE mbdc_subscription SET revoked_at=LEAST(COALESCE(revoked_at,clock_timestamp()),clock_timestamp())
      WHERE id=p_subscription;
    DELETE FROM mbdc_position WHERE subscription=p_subscription;
    GET DIAGNOSTICS n=ROW_COUNT;
    DELETE FROM mbdc_delivery WHERE subscription=p_subscription;
    RETURN n;
  END IF;
  RETURN 0;
END $$;

REVOKE ALL ON intelligence_permission,mbdc_subscription,mbdc_position,mbdc_delivery FROM PUBLIC;
REVOKE ALL ON FUNCTION intelligence_access(uuid,text,text), mbdc_position_at(uuid,uuid,text,text,text,int),
  admit_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
  purge_mbdc_positions(uuid) FROM PUBLIC;
GRANT SELECT,INSERT,UPDATE ON intelligence_permission TO gmie_ops_rights;
GRANT EXECUTE ON FUNCTION intelligence_access(uuid,text,text), mbdc_position_at(uuid,uuid,text,text,text,int),
  admit_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb) TO gmie_ops_runtime;
GRANT EXECUTE ON FUNCTION purge_mbdc_positions(uuid) TO gmie_ops_janitor;

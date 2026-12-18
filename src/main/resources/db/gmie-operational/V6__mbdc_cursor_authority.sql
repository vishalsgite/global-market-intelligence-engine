-- Scope authorizations are reference data, independent of a subscriber's transport credential.
CREATE TABLE mbdc_instrument_scope (
    edition uuid PRIMARY KEY,
    subscription uuid NOT NULL REFERENCES mbdc_subscription,
    provider varchar(32) NOT NULL CHECK (provider ~ '^[A-Z][A-Z0-9_-]{0,31}$'),
    instrument uuid NOT NULL,
    provider_token bigint NOT NULL CHECK (provider_token>0),
    disposition varchar(12) NOT NULL CHECK (disposition IN ('INCLUDED','EXCLUDED')),
    effective_from timestamptz NOT NULL,
    effective_to timestamptz NOT NULL CHECK (effective_to>effective_from),
    known_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    ends_at timestamptz NOT NULL CHECK (ends_at>known_at),
    revoked_at timestamptz,
    authority_ref varchar(120) NOT NULL CHECK (length(authority_ref)>0)
);
CREATE INDEX mbdc_scope_instrument ON mbdc_instrument_scope(subscription,provider,instrument);
CREATE INDEX mbdc_scope_token ON mbdc_instrument_scope(subscription,provider,provider_token);

-- No payload, instrument identifier, token, source time or payload digest is retained with an excluded offset.
CREATE TABLE mbdc_cursor_disposition (
    subscription uuid NOT NULL REFERENCES mbdc_subscription,
    source_offset bigint NOT NULL CHECK (source_offset>=0),
    disposition varchar(12) NOT NULL CHECK (disposition='EXCLUDED'),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY(subscription,source_offset)
);

CREATE FUNCTION mbdc_scope_at(p_subscription uuid,p_provider text,p_instrument uuid,p_token bigint,p_source timestamptz,
    p_receipt timestamptz) RETURNS text
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT CASE WHEN count(*)>1 THEN 'CONTRADICTORY'
                WHEN count(*)=1 AND bool_and(instrument=p_instrument AND provider_token=p_token) THEN min(disposition)
                WHEN count(*)=1 THEN 'CONTRADICTORY'
                ELSE 'UNKNOWN' END
    FROM mbdc_instrument_scope
    WHERE subscription=p_subscription AND provider=p_provider AND (instrument=p_instrument OR provider_token=p_token)
      AND p_source>=effective_from AND p_source<effective_to AND known_at<p_receipt
      AND p_source<=p_receipt AND p_receipt<=clock_timestamp()
      AND ends_at>clock_timestamp() AND (revoked_at IS NULL OR revoked_at>clock_timestamp())
$$;

CREATE FUNCTION exclude_mbdc(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,
    p_offset bigint,p_provider text,p_instrument uuid,p_token bigint,p_source timestamptz,p_receipt timestamptz) RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE expected bigint; deadline timestamptz;
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    expected=mbdc_position_at(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition);
    IF expected IS NULL OR expected<>p_offset OR p_offset=9223372036854775807 THEN RETURN false; END IF;
    PERFORM 1 FROM mbdc_instrument_scope
      WHERE subscription=p_subscription AND provider=p_provider AND (instrument=p_instrument OR provider_token=p_token)
      FOR SHARE;
    IF mbdc_scope_at(p_subscription,p_provider,p_instrument,p_token,p_source,p_receipt)<>'EXCLUDED' THEN RETURN false; END IF;
    SELECT LEAST(s.position_grant_ends,COALESCE(s.revoked_at,s.position_grant_ends),i.ends_at,
        COALESCE(i.revoked_at,i.ends_at),g.ends_at,clock_timestamp()+make_interval(secs=>g.retention_seconds))
    INTO deadline FROM mbdc_subscription s JOIN normalized_access g ON g.id=s.stream_id
      JOIN mbdc_instrument_scope i ON i.subscription=s.id
      WHERE s.id=p_subscription AND i.provider=p_provider AND i.instrument=p_instrument AND i.provider_token=p_token
      AND i.disposition='EXCLUDED' AND p_source>=i.effective_from AND p_source<i.effective_to AND i.known_at<p_receipt
      AND i.ends_at>clock_timestamp() AND (i.revoked_at IS NULL OR i.revoked_at>clock_timestamp());
    IF deadline IS NULL OR deadline<=clock_timestamp() THEN RETURN false; END IF;
    INSERT INTO mbdc_cursor_disposition VALUES(p_subscription,p_offset,'EXCLUDED',deadline);
    INSERT INTO mbdc_position VALUES(p_subscription,p_offset+1)
      ON CONFLICT(subscription) DO UPDATE SET next_offset=EXCLUDED.next_offset;
    RETURN true;
END $$;

CREATE OR REPLACE FUNCTION purge_mbdc_positions(p_subscription uuid) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n int;
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    DELETE FROM mbdc_cursor_disposition WHERE subscription=p_subscription AND expires_at<=clock_timestamp();
    GET DIAGNOSTICS n=ROW_COUNT;
    IF EXISTS(SELECT 1 FROM mbdc_subscription s WHERE s.id=p_subscription AND
          (s.position_grant_ends<=clock_timestamp() OR s.revoked_at<=clock_timestamp())) THEN
        UPDATE mbdc_subscription SET revoked_at=LEAST(COALESCE(revoked_at,clock_timestamp()),clock_timestamp())
          WHERE id=p_subscription;
        DELETE FROM mbdc_position WHERE subscription=p_subscription;
        DELETE FROM mbdc_delivery WHERE subscription=p_subscription;
        DELETE FROM mbdc_cursor_disposition WHERE subscription=p_subscription;
    END IF;
    RETURN n;
END $$;

REVOKE ALL ON mbdc_instrument_scope,mbdc_cursor_disposition FROM PUBLIC;
REVOKE ALL ON FUNCTION mbdc_scope_at(uuid,text,uuid,bigint,timestamptz,timestamptz),
    exclude_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz) FROM PUBLIC;
GRANT SELECT ON mbdc_subscription TO gmie_ops_rights;
GRANT SELECT,INSERT,UPDATE ON mbdc_instrument_scope TO gmie_ops_rights;
GRANT EXECUTE ON FUNCTION mbdc_scope_at(uuid,text,uuid,bigint,timestamptz,timestamptz),
    exclude_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz) TO gmie_ops_runtime;

CREATE FUNCTION reserve_quote(p_route uuid,p_owner uuid,p_fence bigint,p_attempt uuid,p_gap_ms integer,p_wire_ms integer)
RETURNS text[] LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE r acquisition_now%ROWTYPE; b account_budget%ROWTYPE; stamp timestamptz; deadline timestamptz; dataset_limit integer;
BEGIN
  IF p_gap_ms NOT BETWEEN 1000 AND 86400000 OR p_wire_ms NOT BETWEEN 100 AND 10000 THEN RAISE EXCEPTION 'Invalid dispatch timing'; END IF;
  SELECT * INTO r FROM acquisition_now WHERE id=p_route;
  IF NOT FOUND THEN RETURN ARRAY['DENIED']; END IF;
  PERFORM 1 FROM lease WHERE account_id=r.account_id AND owner_id=p_owner AND fence=p_fence FOR UPDATE;
  IF NOT FOUND THEN RETURN ARRAY['DENIED']; END IF;
  -- Re-read rights after taking the account lock.
  SELECT * INTO r FROM acquisition_now WHERE id=p_route;
  IF NOT FOUND THEN RETURN ARRAY['DENIED']; END IF;
  stamp=clock_timestamp();
  deadline=stamp+make_interval(secs=>p_wire_ms/1000.0);
  IF stamp < r.opens_at OR deadline >= r.closes_at OR deadline >= r.dispatch_rights_until
      OR NOT EXISTS (SELECT 1 FROM lease WHERE account_id=r.account_id AND expires_at>deadline+interval '1 second') THEN RETURN ARRAY['DENIED']; END IF;
  SELECT * INTO b FROM account_budget WHERE account_id=r.account_id;
  SELECT min(x.dataset_per_minute) INTO dataset_limit FROM route x WHERE x.account_id=r.account_id AND x.dataset=r.dataset;
  IF EXISTS (SELECT 1 FROM account_cooldown c WHERE c.account_id=r.account_id AND c.until_at>stamp)
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '30 minutes') >= b.per_half_hour
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '1 minute') >= b.per_minute
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '1 second') >= b.per_second THEN RETURN ARRAY['ACCOUNT_LIMIT']; END IF;
  IF (SELECT count(*) FROM attempt a JOIN route x ON x.id=a.route_id
         WHERE a.account_id=r.account_id AND x.dataset=r.dataset AND a.dispatched_at>stamp-interval '1 minute') >= dataset_limit THEN RETURN ARRAY['DATASET_LIMIT']; END IF;
  IF EXISTS (SELECT 1 FROM attempt WHERE route_id=p_route AND dispatched_at>stamp-make_interval(secs=>p_gap_ms/1000.0)) THEN RETURN ARRAY['ROUTE_LIMIT']; END IF;
  INSERT INTO attempt(id,route_id,account_id,owner_id,fence,credential_edition,dispatched_at,dispatch_until)
    VALUES (p_attempt,p_route,r.account_id,p_owner,p_fence,r.credential_edition,stamp,deadline);
  RETURN ARRAY['RESERVED',r.credential_edition];
END $$;

CREATE OR REPLACE FUNCTION reserve(p_route uuid,p_owner uuid,p_fence bigint,p_attempt uuid,p_gap_ms integer,p_wire_ms integer)
RETURNS text LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT (reserve_quote(p_route,p_owner,p_fence,p_attempt,p_gap_ms,p_wire_ms))[2]
$$;

CREATE FUNCTION recipient_quote_window(p_audience text,p_digest text,p_route uuid,p_cut timestamptz) RETURNS TABLE (
    recipient uuid,state text,logical_id text,revision_id text,predecessor text,edition text,
    amount numeric,unit text,basis text,source_at timestamptz,generated_at timestamptz,received_at timestamptz,
    committed_at timestamptz,visible_at timestamptz,expires_at timestamptz,opens_at timestamptz,closes_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT q.*,r.opens_at,r.closes_at FROM recipient_quote(p_audience,p_digest,p_route,p_cut) q
  JOIN route r ON r.id=p_route
$$;

-- A V1 checkpoint has no independent progress retention grant. Evidence and replay fences survive the upgrade.
DELETE FROM checkpoint;
ALTER TABLE checkpoint
    ADD COLUMN grant_edition uuid NOT NULL,
    ADD COLUMN oldest_support timestamptz NOT NULL,
    ADD COLUMN expires_at timestamptz NOT NULL;

CREATE TABLE checkpoint_permission (
    route_id uuid PRIMARY KEY REFERENCES route,
    edition uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
    revoked_at timestamptz,
    retention_seconds integer NOT NULL CHECK (retention_seconds BETWEEN 1 AND 86400)
);

CREATE FUNCTION qualify_checkpoint() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE policy checkpoint_permission%ROWTYPE; admitted evidence%ROWTYPE; checked_at timestamptz;
BEGIN
  checked_at=clock_timestamp();
  SELECT * INTO policy FROM checkpoint_permission p WHERE p.route_id=NEW.route_id
    AND p.starts_at<=checked_at AND p.ends_at>checked_at AND (p.revoked_at IS NULL OR p.revoked_at>checked_at);
  IF NOT FOUND THEN RETURN NULL; END IF;
  SELECT * INTO admitted FROM evidence WHERE route_id=NEW.route_id AND accepted_at=NEW.advanced_at
    ORDER BY sequence DESC LIMIT 1;
  IF NOT FOUND OR admitted.expires_at<=checked_at THEN RETURN NULL; END IF;
  NEW.grant_edition=policy.edition;
  NEW.oldest_support=admitted.accepted_at;
  NEW.expires_at=LEAST(admitted.expires_at,policy.ends_at,admitted.accepted_at+make_interval(secs=>policy.retention_seconds));
  IF TG_OP='UPDATE' THEN
    IF OLD.expires_at>checked_at AND OLD.grant_edition=policy.edition
       AND OLD.oldest_support+make_interval(secs=>policy.retention_seconds)>checked_at
       AND EXISTS(SELECT 1 FROM permissions_now p WHERE p.id=NEW.route_id
            AND OLD.oldest_support+make_interval(secs=>p.retention_seconds)>checked_at) THEN
      NEW.oldest_support=OLD.oldest_support;
      NEW.expires_at=LEAST(OLD.expires_at,NEW.expires_at,OLD.oldest_support+make_interval(secs=>policy.retention_seconds));
    ELSE
      NEW.watermark=admitted.source_at;
      NEW.edition_count=1;
    END IF;
  END IF;
  IF NEW.expires_at<=checked_at THEN RETURN NULL; END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER checkpoint_policy BEFORE INSERT OR UPDATE ON checkpoint
FOR EACH ROW EXECUTE FUNCTION qualify_checkpoint();

CREATE FUNCTION invalidate_checkpoint() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
  DELETE FROM checkpoint WHERE route_id=OLD.route_id AND oldest_support<=OLD.accepted_at AND advanced_at>=OLD.accepted_at;
  RETURN NULL;
END $$;

CREATE TRIGGER checkpoint_evidence_erasure AFTER DELETE ON evidence
FOR EACH ROW EXECUTE FUNCTION invalidate_checkpoint();

CREATE OR REPLACE FUNCTION progress(p_route uuid) RETURNS TABLE (watermark timestamptz, edition_count bigint, advanced_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT c.watermark,c.edition_count,c.advanced_at
    FROM checkpoint c JOIN permissions_now p ON p.id=c.route_id JOIN checkpoint_permission g ON g.route_id=c.route_id
    WHERE c.route_id=p_route AND p.acquire AND p.process AND p.retain_normalized AND p.retain_replay_floor
      AND g.edition=c.grant_edition AND g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp()
      AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
      AND c.expires_at>clock_timestamp()
      AND c.oldest_support+make_interval(secs=>LEAST(g.retention_seconds,p.retention_seconds))>clock_timestamp()
$$;

CREATE OR REPLACE FUNCTION purge(p_route uuid,p_max integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE result integer; floor_at timestamptz;
BEGIN
  IF p_max NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid purge bound'; END IF;
  PERFORM 1 FROM route WHERE id=p_route FOR UPDATE;
  WITH deleted AS (
    DELETE FROM evidence WHERE route_id=p_route AND source_at IN (
      SELECT e.source_at FROM evidence e WHERE e.route_id=p_route AND (e.expires_at<=clock_timestamp() OR
        NOT EXISTS(SELECT 1 FROM permissions_now p WHERE p.id=p_route AND p.retain_normalized AND p.retain_replay_floor
           AND e.accepted_at+make_interval(secs=>p.retention_seconds)>clock_timestamp()))
        GROUP BY e.source_at ORDER BY e.source_at LIMIT p_max)
    RETURNING source_at)
  SELECT count(*),max(source_at) INTO result,floor_at FROM deleted;
  IF result>0 THEN
    INSERT INTO replay_floor AS f VALUES(p_route,floor_at) ON CONFLICT(route_id)
      DO UPDATE SET through_at=GREATEST(f.through_at,EXCLUDED.through_at);
    INSERT INTO deletion_audit(route_id,deleted_at,editions) VALUES(p_route,clock_timestamp(),result);
  END IF;
  DELETE FROM checkpoint c WHERE c.route_id=p_route AND NOT EXISTS (SELECT 1 FROM progress(p_route));
  -- Retain quota reservations longer than the longest supported window, including abandoned dispatches.
  DELETE FROM attempt WHERE id IN (SELECT id FROM attempt WHERE route_id=p_route AND dispatched_at<clock_timestamp()-interval '31 minutes'
    ORDER BY dispatched_at LIMIT p_max);
  RETURN result;
END $$;

REVOKE ALL ON checkpoint_permission FROM PUBLIC;
REVOKE ALL ON FUNCTION reserve_quote(uuid,uuid,bigint,uuid,integer,integer),
  recipient_quote_window(text,text,uuid,timestamptz), qualify_checkpoint(), invalidate_checkpoint() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION reserve_quote(uuid,uuid,bigint,uuid,integer,integer),
  recipient_quote_window(text,text,uuid,timestamptz) TO gmie_ops_runtime;
GRANT SELECT,INSERT,UPDATE ON checkpoint_permission TO gmie_ops_rights;

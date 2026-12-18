-- Deployment installs explicit plan UUID/edition bindings. Authority and rights are owned separately.
CREATE TABLE intelligence_plan_v2 (
    plan_id uuid NOT NULL, edition uuid NOT NULL,
    audience varchar(24) NOT NULL CHECK (audience IN ('SERVICE_3','CONSTITUENT_ENGINE')),
    policy varchar(120) NOT NULL CHECK (policy ~ '^[A-Za-z0-9][A-Za-z0-9:_.-]{0,119}$'),
    authority_ref varchar(120) NOT NULL CHECK (length(authority_ref)>0),
    horizons integer[] NOT NULL CHECK (cardinality(horizons) BETWEEN 1 AND 6
        AND horizons <@ ARRAY[1,3,5,10,15,25] AND array_position(horizons,NULL) IS NULL),
    minimum_cut timestamptz NOT NULL,
    known_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    expires_at timestamptz NOT NULL CHECK (expires_at>known_at),
    sealed_at timestamptz,
    revoked_at timestamptz,
    PRIMARY KEY(plan_id,edition,audience)
);

CREATE TABLE intelligence_quote_v2 (
    plan_id uuid NOT NULL, edition uuid NOT NULL, audience varchar(24) NOT NULL,
    cell varchar(120) NOT NULL CHECK (cell ~ '^[A-Za-z0-9][A-Za-z0-9:_.-]{0,119}$'),
    route_id uuid NOT NULL REFERENCES route,
    dataset varchar(120) NOT NULL, definition varchar(120) NOT NULL, instrument varchar(100) NOT NULL,
    basis varchar(40) NOT NULL, unit varchar(40) NOT NULL, calendar varchar(120) NOT NULL,
    clock_authority varchar(120) NOT NULL,
    role varchar(20) NOT NULL CHECK (role='CURRENT_MARKET'),
    fresh_seconds integer NOT NULL CHECK (fresh_seconds BETWEEN 1 AND 3600),
    known_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(plan_id,edition,audience,cell),
    UNIQUE(plan_id,edition,audience,route_id),
    FOREIGN KEY(plan_id,edition,audience) REFERENCES intelligence_plan_v2
);

CREATE TABLE intelligence_recipient_v2 (
    plan_id uuid NOT NULL, edition uuid NOT NULL, audience varchar(24) NOT NULL,
    digest varchar(64) NOT NULL CHECK (digest ~ '^[a-f0-9]{64}$'),
    recipient varchar(120) NOT NULL CHECK (recipient ~ '^[A-Za-z0-9][A-Za-z0-9:_.-]{0,119}$'),
    starts_at timestamptz NOT NULL, ends_at timestamptz NOT NULL CHECK (ends_at>starts_at), revoked_at timestamptz,
    disclose_value boolean NOT NULL,
    PRIMARY KEY(plan_id,edition,audience,digest),
    FOREIGN KEY(plan_id,edition,audience) REFERENCES intelligence_plan_v2
);

CREATE FUNCTION guard_intelligence_quote_scope() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE seal timestamptz;
BEGIN
    SELECT sealed_at INTO seal FROM intelligence_plan_v2
      WHERE plan_id=NEW.plan_id AND edition=NEW.edition AND audience=NEW.audience FOR UPDATE;
    IF seal IS NOT NULL THEN RAISE EXCEPTION 'An approved intelligence edition has immutable scope'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER intelligence_scope_before_insert BEFORE INSERT ON intelligence_quote_v2
    FOR EACH ROW EXECUTE FUNCTION guard_intelligence_quote_scope();

CREATE FUNCTION seal_intelligence_plan(p_plan uuid,p_edition uuid,p_audience text) RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n int; candidate intelligence_plan_v2%ROWTYPE;
BEGIN
    SELECT * INTO candidate FROM intelligence_plan_v2
      WHERE plan_id=p_plan AND edition=p_edition AND audience=p_audience FOR UPDATE;
    IF NOT FOUND OR candidate.sealed_at IS NOT NULL OR candidate.revoked_at IS NOT NULL
          OR candidate.expires_at<=clock_timestamp() THEN RETURN false; END IF;
    SELECT count(*) INTO n FROM intelligence_quote_v2 WHERE plan_id=p_plan AND edition=p_edition AND audience=p_audience;
    IF n NOT BETWEEN 1 AND 32 THEN RETURN false; END IF;
    UPDATE intelligence_plan_v2 SET sealed_at=clock_timestamp()
      WHERE plan_id=p_plan AND edition=p_edition AND audience=p_audience;
    RETURN true;
END $$;

CREATE FUNCTION guard_intelligence_recipient() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF NOT EXISTS(SELECT 1 FROM intelligence_plan_v2 WHERE plan_id=NEW.plan_id AND edition=NEW.edition
          AND audience=NEW.audience AND sealed_at IS NOT NULL AND revoked_at IS NULL AND expires_at>clock_timestamp())
    THEN RAISE EXCEPTION 'An intelligence recipient requires a sealed approved edition'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER intelligence_grant_before_insert BEFORE INSERT ON intelligence_recipient_v2
    FOR EACH ROW EXECUTE FUNCTION guard_intelligence_recipient();

-- The source's current processing/read/disclosure grants and decision-eligible journal state are evaluated in one statement.
CREATE FUNCTION intelligence_quote_view(p_plan uuid,p_edition uuid,p_audience text,p_digest text,p_cut timestamptz,p_horizon integer)
RETURNS TABLE (recipient text,policy text,plan_expiry timestamptz,cell text,state text,revision text,predecessor text,
    amount numeric,unit text,basis text,source_at timestamptz,generated_at timestamptz,received_at timestamptz,
    committed_at timestamptz,visible_at timestamptz,expires_at timestamptz,opens_at timestamptz,closes_at timestamptz,
    fresh_seconds integer,calendar text,definition text,disclose_value boolean)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT g.recipient,a.policy,LEAST(a.expires_at,g.ends_at,COALESCE(a.revoked_at,a.expires_at),COALESCE(g.revoked_at,g.ends_at)),
      b.cell,
      CASE WHEN b.cell IS NULL THEN 'NO_SOURCE'
           WHEN r.id IS NULL THEN 'AUTHORITY_MISMATCH'
           WHEN p.id IS NULL OR d.route_id IS NULL THEN 'SOURCE_UNAVAILABLE'
           WHEN q.action='WITHDRAWAL' THEN 'WITHDRAWN' WHEN q.action='CORRECTION' THEN 'CORRECTED'
           WHEN q.action='ORIGINAL' THEN 'QUALIFIED' WHEN q.action='CONFLICT' THEN 'CONFLICTING' ELSE 'UNAVAILABLE' END,
      q.revision_id,q.predecessor,CASE WHEN g.disclose_value AND d.disclose_amount THEN q.amount END,q.unit,q.basis,
      q.source_at,q.generated_at,q.received_at,q.committed_at,q.visible_at,
      CASE WHEN q.expires_at IS NOT NULL THEN LEAST(q.expires_at,d.ends_at,COALESCE(d.revoked_at,d.ends_at),
          COALESCE(o.revoked_at,o.ends_at),COALESCE(u.revoked_at,u.ends_at)) END,
      r.opens_at,r.closes_at,b.fresh_seconds,q.calendar,q.definition,COALESCE(g.disclose_value AND d.disclose_amount,false)
    FROM intelligence_plan_v2 a JOIN intelligence_recipient_v2 g USING(plan_id,edition,audience)
    LEFT JOIN intelligence_quote_v2 b ON b.plan_id=a.plan_id AND b.edition=a.edition AND b.audience=a.audience AND b.known_at<p_cut
    LEFT JOIN route r ON r.id=b.route_id AND (r.dataset,r.definition,r.instrument,r.basis,r.unit,r.calendar,r.clock_authority)
        =(b.dataset,b.definition,b.instrument,b.basis,b.unit,b.calendar,b.clock_authority)
    LEFT JOIN permissions_now p ON p.id=r.id AND p.process AND p.read_normalized AND p.retain_normalized AND p.retain_replay_floor
    LEFT JOIN owner_approval o ON o.route_id=p.id
    LEFT JOIN usage_permission u ON u.route_id=p.id
    LEFT JOIN quote_disclosure d ON d.route_id=p.id AND d.audience=a.audience
        AND d.starts_at<=clock_timestamp() AND d.ends_at>clock_timestamp() AND (d.revoked_at IS NULL OR d.revoked_at>clock_timestamp())
    LEFT JOIN LATERAL quote_at(d.route_id,p_cut) q ON true
    WHERE a.plan_id=p_plan AND a.edition=p_edition AND a.audience=p_audience AND g.digest=p_digest
      AND p_horizon=ANY(a.horizons) AND p_cut>=a.minimum_cut AND a.sealed_at<p_cut AND p_cut<=clock_timestamp()
      AND a.expires_at>clock_timestamp() AND (a.revoked_at IS NULL OR a.revoked_at>clock_timestamp())
      AND g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp() AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
    ORDER BY b.cell LIMIT 33
$$;

REVOKE ALL ON intelligence_plan_v2,intelligence_quote_v2,intelligence_recipient_v2 FROM PUBLIC;
REVOKE ALL ON FUNCTION intelligence_quote_view(uuid,uuid,text,text,timestamptz,integer), seal_intelligence_plan(uuid,uuid,text),
    guard_intelligence_quote_scope(),guard_intelligence_recipient() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION seal_intelligence_plan(uuid,uuid,text) TO gmie_ops_authorizer;
GRANT EXECUTE ON FUNCTION intelligence_quote_view(uuid,uuid,text,text,timestamptz,integer) TO gmie_ops_runtime;
GRANT SELECT ON intelligence_plan_v2,intelligence_quote_v2,intelligence_recipient_v2 TO gmie_ops_authorizer;
GRANT INSERT (plan_id,edition,audience,policy,authority_ref,horizons,minimum_cut,expires_at),
      UPDATE (revoked_at) ON intelligence_plan_v2 TO gmie_ops_authorizer;
GRANT INSERT (plan_id,edition,audience,cell,route_id,dataset,definition,instrument,basis,unit,calendar,clock_authority,role,fresh_seconds)
    ON intelligence_quote_v2 TO gmie_ops_authorizer;
GRANT SELECT ON intelligence_plan_v2,intelligence_recipient_v2 TO gmie_ops_rights;
GRANT INSERT (plan_id,edition,audience,digest,recipient,starts_at,ends_at,disclose_value),
      UPDATE (revoked_at) ON intelligence_recipient_v2 TO gmie_ops_rights;

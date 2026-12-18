-- Database and roles are provisioned independently from GMIE. All runtime writes go through fenced functions.
CREATE TABLE account_budget (
    account_id uuid PRIMARY KEY,
    per_second integer NOT NULL CHECK (per_second BETWEEN 1 AND 50),
    per_minute integer NOT NULL CHECK (per_minute BETWEEN 1 AND 500),
    per_half_hour integer NOT NULL CHECK (per_half_hour BETWEEN 1 AND 2000)
);

CREATE TABLE route (
    id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES account_budget,
    dataset varchar(120) NOT NULL,
    instrument varchar(100) NOT NULL,
    definition varchar(120) NOT NULL,
    calendar varchar(120) NOT NULL,
    opens_at timestamptz NOT NULL,
    closes_at timestamptz NOT NULL CHECK (closes_at > opens_at),
    basis varchar(40) NOT NULL CHECK (basis IN ('CASH_INDEX', 'INDICATIVE_INDEX')),
    unit varchar(40) NOT NULL CHECK (unit = 'INDEX_POINTS'),
    clock_authority varchar(120) NOT NULL,
    dataset_per_minute integer NOT NULL CHECK (dataset_per_minute BETWEEN 1 AND 500),
    UNIQUE (account_id, dataset, instrument, opens_at)
);

CREATE TABLE owner_approval (
    route_id uuid PRIMARY KEY REFERENCES route,
    evidence varchar(120) NOT NULL,
    known_at timestamptz NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    revoked_at timestamptz
);

CREATE TABLE usage_permission (
    route_id uuid PRIMARY KEY REFERENCES route,
    evidence varchar(120) NOT NULL,
    known_at timestamptz NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    revoked_at timestamptz,
    acquire boolean NOT NULL,
    process boolean NOT NULL,
    retain_normalized boolean NOT NULL,
    read_normalized boolean NOT NULL,
    retain_replay_floor boolean NOT NULL,
    retention_seconds integer NOT NULL CHECK (retention_seconds BETWEEN 1 AND 86400)
);

CREATE TABLE credential (
    route_id uuid PRIMARY KEY REFERENCES route,
    edition varchar(80) NOT NULL CHECK (edition ~ '^[A-Za-z0-9][A-Za-z0-9_-]{0,79}$'),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    revoked_at timestamptz
);

CREATE TABLE lease (
    account_id uuid PRIMARY KEY REFERENCES account_budget,
    owner_id uuid NOT NULL,
    fence bigint NOT NULL CHECK (fence > 0),
    expires_at timestamptz NOT NULL
);

CREATE TABLE attempt (
    id uuid PRIMARY KEY,
    route_id uuid NOT NULL REFERENCES route,
    account_id uuid NOT NULL REFERENCES account_budget,
    owner_id uuid NOT NULL,
    fence bigint NOT NULL,
    credential_edition varchar(80) NOT NULL,
    dispatched_at timestamptz NOT NULL,
    dispatch_until timestamptz NOT NULL,
    completed_revision varchar(120)
);
CREATE INDEX attempt_account_time ON attempt (account_id, dispatched_at DESC);
CREATE INDEX attempt_route_time ON attempt (route_id, dispatched_at DESC);

CREATE TABLE account_cooldown (
    account_id uuid PRIMARY KEY REFERENCES account_budget,
    until_at timestamptz NOT NULL
);

CREATE TABLE auth_failure (
    route_id uuid NOT NULL REFERENCES route,
    credential_edition varchar(80) NOT NULL,
    observed_at timestamptz NOT NULL,
    PRIMARY KEY (route_id, credential_edition)
);

-- These attestations are independently entered by the rights role. A quote response never authorizes a correction.
CREATE TABLE revision_approval (
    route_id uuid NOT NULL REFERENCES route,
    source_at timestamptz NOT NULL,
    edition varchar(120) NOT NULL,
    predecessor varchar(120) NOT NULL,
    action varchar(12) NOT NULL CHECK (action IN ('CORRECTION','WITHDRAWAL')),
    amount numeric(38,18),
    evidence varchar(120) NOT NULL,
    ends_at timestamptz NOT NULL,
    PRIMARY KEY (route_id, source_at, edition),
    CHECK ((action = 'WITHDRAWAL') = (amount IS NULL))
);

CREATE TABLE evidence (
    route_id uuid NOT NULL REFERENCES route,
    source_at timestamptz NOT NULL,
    edition varchar(120) NOT NULL,
    logical_id varchar(120) NOT NULL,
    revision_id varchar(120) NOT NULL UNIQUE,
    predecessor varchar(120),
    action varchar(12) NOT NULL CHECK (action IN ('ORIGINAL','CORRECTION','WITHDRAWAL')),
    amount numeric(38,18),
    generated_at timestamptz NOT NULL,
    received_at timestamptz NOT NULL,
    accepted_at timestamptz NOT NULL,
    committed_at timestamptz,
    visible_at timestamptz,
    expires_at timestamptz NOT NULL,
    sequence integer NOT NULL CHECK (sequence > 0 AND sequence <= 64),
    owner_evidence varchar(120) NOT NULL,
    rights_evidence varchar(120) NOT NULL,
    revision_evidence varchar(120),
    PRIMARY KEY (route_id, source_at, edition),
    UNIQUE (route_id, source_at, sequence),
    CHECK (source_at <= generated_at AND generated_at <= received_at AND received_at <= accepted_at),
    CHECK ((committed_at IS NULL) = (visible_at IS NULL)),
    CHECK (visible_at IS NULL OR accepted_at <= committed_at AND committed_at <= visible_at),
    CHECK ((action = 'WITHDRAWAL') = (amount IS NULL)),
    CHECK ((action = 'ORIGINAL') = (predecessor IS NULL)),
    CHECK ((predecessor IS NULL) = (revision_evidence IS NULL))
);
CREATE INDEX evidence_visibility ON evidence (route_id, source_at DESC, sequence DESC);
CREATE INDEX evidence_expiry ON evidence (expires_at, route_id, source_at);

CREATE TABLE conflicting_edition (
    revision_id varchar(120) PRIMARY KEY REFERENCES evidence(revision_id) ON DELETE CASCADE,
    admitted_at timestamptz NOT NULL
);

CREATE TABLE checkpoint (
    route_id uuid PRIMARY KEY REFERENCES route,
    watermark timestamptz NOT NULL,
    edition_count bigint NOT NULL CHECK (edition_count > 0),
    advanced_at timestamptz NOT NULL
);

CREATE TABLE replay_floor (
    route_id uuid PRIMARY KEY REFERENCES route,
    through_at timestamptz NOT NULL
);

CREATE TABLE deletion_audit (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    route_id uuid NOT NULL REFERENCES route,
    deleted_at timestamptz NOT NULL,
    editions integer NOT NULL CHECK (editions > 0)
);

CREATE TABLE quote_disclosure (
    route_id uuid NOT NULL REFERENCES route,
    audience varchar(24) NOT NULL CHECK (audience IN ('SERVICE_3','CONSTITUENT_ENGINE')),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    revoked_at timestamptz,
    disclose_amount boolean NOT NULL,
    PRIMARY KEY (route_id, audience)
);

CREATE TABLE recipient_credential (
    digest varchar(64) PRIMARY KEY CHECK (digest ~ '^[0-9a-f]{64}$'),
    recipient uuid NOT NULL,
    route_id uuid NOT NULL REFERENCES route,
    audience varchar(24) NOT NULL CHECK (audience IN ('SERVICE_3','CONSTITUENT_ENGINE')),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at > starts_at),
    revoked_at timestamptz,
    disclose_amount boolean NOT NULL
);

CREATE VIEW permissions_now AS
SELECT r.*, o.evidence AS owner_evidence, p.evidence AS rights_evidence, p.acquire, p.process,
       p.retain_normalized, p.read_normalized, p.retain_replay_floor, p.retention_seconds,
       LEAST(o.ends_at, p.ends_at) AS permission_until
FROM route r JOIN owner_approval o ON o.route_id = r.id JOIN usage_permission p ON p.route_id = r.id
WHERE o.known_at <= clock_timestamp() AND p.known_at <= clock_timestamp()
  AND o.starts_at <= clock_timestamp() AND p.starts_at <= clock_timestamp()
  AND o.ends_at > clock_timestamp() AND p.ends_at > clock_timestamp()
  AND (o.revoked_at IS NULL OR o.revoked_at > clock_timestamp())
  AND (p.revoked_at IS NULL OR p.revoked_at > clock_timestamp());

CREATE VIEW acquisition_now AS
SELECT p.*, c.edition AS credential_edition, LEAST(p.permission_until,c.ends_at) AS dispatch_rights_until
FROM permissions_now p JOIN credential c ON c.route_id = p.id
WHERE p.acquire AND p.process AND p.retain_normalized AND p.retain_replay_floor
  AND c.starts_at <= clock_timestamp() AND c.ends_at > clock_timestamp()
  AND (c.revoked_at IS NULL OR c.revoked_at > clock_timestamp())
  AND NOT EXISTS (SELECT 1 FROM auth_failure f WHERE f.route_id = p.id AND f.credential_edition = c.edition);

CREATE FUNCTION acquire(p_route uuid, p_owner uuid, p_seconds integer) RETURNS bigint
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, gmie_operational, pg_temp AS $$
DECLARE a uuid; token bigint;
BEGIN
  IF p_seconds NOT BETWEEN 5 AND 300 THEN RAISE EXCEPTION 'Invalid lease length'; END IF;
  SELECT account_id INTO a FROM acquisition_now WHERE id = p_route;
  IF a IS NULL THEN RETURN NULL; END IF;
  INSERT INTO lease AS l VALUES (a,p_owner,1,clock_timestamp()+make_interval(secs=>p_seconds))
  ON CONFLICT (account_id) DO UPDATE
    SET owner_id=p_owner,
        fence=CASE WHEN l.expires_at>clock_timestamp() AND l.owner_id=p_owner THEN l.fence ELSE l.fence+1 END,
        expires_at=clock_timestamp()+make_interval(secs=>p_seconds)
    WHERE l.expires_at<=clock_timestamp() OR l.owner_id=p_owner
    RETURNING fence INTO token;
  RETURN token;
END $$;

CREATE FUNCTION reserve(p_route uuid,p_owner uuid,p_fence bigint,p_attempt uuid,p_gap_ms integer,p_wire_ms integer)
RETURNS text LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE r acquisition_now%ROWTYPE; b account_budget%ROWTYPE; stamp timestamptz; deadline timestamptz; dataset_limit integer;
BEGIN
  IF p_gap_ms NOT BETWEEN 1000 AND 86400000 OR p_wire_ms NOT BETWEEN 100 AND 10000 THEN RAISE EXCEPTION 'Invalid dispatch timing'; END IF;
  SELECT * INTO r FROM acquisition_now WHERE id=p_route;
  IF NOT FOUND THEN RETURN NULL; END IF;
  PERFORM 1 FROM lease WHERE account_id=r.account_id AND owner_id=p_owner AND fence=p_fence FOR UPDATE;
  IF NOT FOUND THEN RETURN NULL; END IF;
  -- Re-read rights after taking the account lock.
  SELECT * INTO r FROM acquisition_now WHERE id=p_route;
  IF NOT FOUND THEN RETURN NULL; END IF;
  stamp=clock_timestamp();
  deadline=stamp+make_interval(secs=>p_wire_ms/1000.0);
  IF stamp < r.opens_at OR deadline >= r.closes_at OR deadline >= r.dispatch_rights_until
      OR NOT EXISTS (SELECT 1 FROM lease WHERE account_id=r.account_id AND expires_at>deadline+interval '1 second') THEN RETURN NULL; END IF;
  SELECT * INTO b FROM account_budget WHERE account_id=r.account_id;
  SELECT min(x.dataset_per_minute) INTO dataset_limit FROM route x WHERE x.account_id=r.account_id AND x.dataset=r.dataset;
  IF EXISTS (SELECT 1 FROM account_cooldown c WHERE c.account_id=r.account_id AND c.until_at>stamp)
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '30 minutes') >= b.per_half_hour
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '1 minute') >= b.per_minute
     OR (SELECT count(*) FROM attempt WHERE account_id=r.account_id AND dispatched_at>stamp-interval '1 second') >= b.per_second
     OR (SELECT count(*) FROM attempt a JOIN route x ON x.id=a.route_id
         WHERE a.account_id=r.account_id AND x.dataset=r.dataset AND a.dispatched_at>stamp-interval '1 minute') >= dataset_limit
     OR EXISTS (SELECT 1 FROM attempt WHERE route_id=p_route AND dispatched_at>stamp-make_interval(secs=>p_gap_ms/1000.0)) THEN RETURN NULL; END IF;
  INSERT INTO attempt(id,route_id,account_id,owner_id,fence,credential_edition,dispatched_at,dispatch_until)
    VALUES (p_attempt,p_route,r.account_id,p_owner,p_fence,r.credential_edition,stamp,deadline);
  RETURN r.credential_edition;
END $$;

CREATE FUNCTION dispatch_allowed(p_attempt uuid,p_owner uuid,p_fence bigint) RETURNS boolean
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM attempt a JOIN lease l USING (account_id) JOIN acquisition_now r ON r.id=a.route_id
    WHERE a.id=p_attempt AND a.owner_id=p_owner AND a.fence=p_fence AND l.owner_id=p_owner AND l.fence=p_fence
      AND a.completed_revision IS NULL AND a.credential_edition=r.credential_edition
      AND a.dispatch_until>clock_timestamp() AND l.expires_at>clock_timestamp()
      AND NOT EXISTS (SELECT 1 FROM account_cooldown c WHERE c.account_id=a.account_id AND c.until_at>clock_timestamp()))
$$;

CREATE FUNCTION mark_auth_failure(p_attempt uuid,p_owner uuid,p_fence bigint) RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  INSERT INTO auth_failure SELECT a.route_id,a.credential_edition,clock_timestamp() FROM attempt a
    JOIN lease l USING (account_id) WHERE a.id=p_attempt AND a.owner_id=p_owner AND a.fence=p_fence
      AND l.owner_id=p_owner AND l.fence=p_fence AND l.expires_at>clock_timestamp()
    ON CONFLICT DO NOTHING
$$;

CREATE FUNCTION mark_throttle(p_attempt uuid,p_owner uuid,p_fence bigint,p_delay_ms integer) RETURNS void
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  INSERT INTO account_cooldown AS c
    SELECT a.account_id,clock_timestamp()+make_interval(secs=>p_delay_ms/1000.0)
    FROM attempt a JOIN lease l USING (account_id)
    WHERE a.id=p_attempt AND a.owner_id=p_owner AND a.fence=p_fence AND l.owner_id=p_owner AND l.fence=p_fence
      AND l.expires_at>clock_timestamp() AND p_delay_ms BETWEEN 1000 AND 86400000
    ON CONFLICT (account_id) DO UPDATE SET until_at=GREATEST(c.until_at,EXCLUDED.until_at)
$$;

CREATE FUNCTION append_edition(p_attempt uuid,p_owner uuid,p_fence bigint,p_source timestamptz,p_generated timestamptz,
    p_received timestamptz,p_logical text,p_revision text,p_edition text,p_parent text,p_action text,p_amount numeric)
RETURNS text LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE r acquisition_now%ROWTYPE; a attempt%ROWTYPE; old evidence%ROWTYPE; proof text; deadline timestamptz; stamp timestamptz;
BEGIN
  SELECT * INTO a FROM attempt WHERE id=p_attempt AND owner_id=p_owner AND fence=p_fence;
  IF NOT FOUND THEN RETURN 'DENIED'; END IF;
  PERFORM 1 FROM lease WHERE account_id=a.account_id AND owner_id=p_owner AND fence=p_fence FOR UPDATE;
  IF NOT FOUND THEN RETURN 'FENCED'; END IF;
  SELECT * INTO a FROM attempt WHERE id=p_attempt;
  IF a.completed_revision IS NOT NULL AND a.completed_revision <> p_revision THEN RETURN 'CONFLICT'; END IF;
  PERFORM 1 FROM route WHERE id=a.route_id FOR UPDATE;
  stamp=clock_timestamp();
  SELECT * INTO r FROM acquisition_now WHERE id=a.route_id AND credential_edition=a.credential_edition;
  IF NOT FOUND OR NOT EXISTS (SELECT 1 FROM lease WHERE account_id=a.account_id AND expires_at>stamp)
    OR p_received > a.dispatch_until OR p_received < a.dispatched_at THEN RETURN 'DENIED'; END IF;
  IF p_source < r.opens_at OR p_source >= r.closes_at OR p_source > p_generated OR p_generated > p_received OR p_received > stamp
    OR p_action NOT IN ('ORIGINAL','CORRECTION','WITHDRAWAL') OR p_logical !~ '^[0-9a-f]{64}$' OR p_revision !~ '^[0-9a-f]{64}$'
    OR p_edition !~ '^[A-Za-z0-9][A-Za-z0-9_.:-]{0,119}$' OR (p_action='WITHDRAWAL') <> (p_amount IS NULL)
    OR (p_amount IS NOT NULL AND (p_amount <= 0 OR p_amount >= 1e20 OR scale(p_amount)>18)) THEN RETURN 'INCOMPATIBLE'; END IF;
  IF EXISTS (SELECT 1 FROM replay_floor WHERE route_id=r.id AND through_at>=p_source) THEN RETURN 'REPLAY'; END IF;
  SELECT * INTO old FROM evidence WHERE route_id=r.id AND source_at=p_source AND edition=p_edition;
  IF FOUND THEN
    IF old.expires_at<=stamp THEN RETURN 'REPLAY'; END IF;
    IF old.logical_id=p_logical AND old.revision_id=p_revision AND old.action=p_action AND old.amount IS NOT DISTINCT FROM p_amount
       AND old.predecessor IS NOT DISTINCT FROM p_parent THEN
      UPDATE attempt SET completed_revision=p_revision WHERE id=p_attempt;
      RETURN 'DUPLICATE';
    END IF;
    INSERT INTO conflicting_edition VALUES(old.revision_id,stamp) ON CONFLICT DO NOTHING;
    RETURN 'CONFLICT';
  END IF;
  SELECT * INTO old FROM evidence WHERE route_id=r.id AND source_at=p_source ORDER BY sequence DESC LIMIT 1;
  deadline=LEAST(r.permission_until,stamp+make_interval(secs=>r.retention_seconds));
  IF p_action='ORIGINAL' THEN
    IF old.edition IS NOT NULL OR p_parent IS NOT NULL THEN RETURN 'CONFLICT'; END IF;
  ELSE
    IF old.edition IS NULL OR old.edition IS DISTINCT FROM p_parent OR old.logical_id<>p_logical OR old.action='WITHDRAWAL'
        OR old.sequence>=64 OR old.visible_at IS NULL OR p_generated<old.generated_at THEN RETURN 'CONFLICT'; END IF;
    SELECT evidence INTO proof FROM revision_approval WHERE route_id=r.id AND source_at=p_source AND edition=p_edition
      AND predecessor=p_parent AND action=p_action AND amount IS NOT DISTINCT FROM p_amount AND ends_at>stamp;
    IF NOT FOUND THEN RETURN 'DENIED'; END IF;
    deadline=LEAST(deadline,old.expires_at);
    IF deadline<=stamp THEN RETURN 'REPLAY'; END IF;
  END IF;
  INSERT INTO evidence(route_id,source_at,edition,logical_id,revision_id,predecessor,action,amount,generated_at,received_at,
      accepted_at,expires_at,sequence,owner_evidence,rights_evidence,revision_evidence)
    VALUES(r.id,p_source,p_edition,p_logical,p_revision,p_parent,p_action,p_amount,p_generated,p_received,stamp,deadline,
       COALESCE(old.sequence+1,1),r.owner_evidence,r.rights_evidence,proof);
  INSERT INTO checkpoint AS c VALUES (r.id,p_source,1,stamp) ON CONFLICT(route_id) DO UPDATE SET
    watermark=GREATEST(c.watermark,EXCLUDED.watermark), edition_count=c.edition_count+1, advanced_at=EXCLUDED.advanced_at;
  UPDATE attempt SET completed_revision=p_revision WHERE id=p_attempt;
  RETURN 'STORED';
END $$;

-- Called on a different committed transaction. A failed acknowledgement leaves rows unreadable until witnessed.
CREATE FUNCTION witness_visible(p_route uuid,p_max integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE result integer;
BEGIN
  IF p_max NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid visibility bound'; END IF;
  IF NOT EXISTS (SELECT 1 FROM permissions_now p WHERE p.id=p_route AND p.process AND p.retain_normalized
    AND p.retain_replay_floor) THEN RETURN 0; END IF;
  UPDATE evidence e SET committed_at=proof.committed,visible_at=GREATEST(proof.committed,clock_timestamp())
  FROM (SELECT x.revision_id,pg_xact_commit_timestamp(x.xmin) AS committed FROM evidence x
    WHERE x.route_id=p_route AND x.expires_at>clock_timestamp() AND x.visible_at IS NULL
      AND pg_xact_commit_timestamp(x.xmin) IS NOT NULL
    ORDER BY x.accepted_at,x.revision_id LIMIT p_max FOR UPDATE SKIP LOCKED) proof
  WHERE e.revision_id=proof.revision_id;
  GET DIAGNOSTICS result=ROW_COUNT;
  RETURN result;
END $$;

CREATE FUNCTION quote_at(p_route uuid,p_cut timestamptz) RETURNS TABLE (
    logical_id text,revision_id text,edition text,predecessor text,action text,amount numeric,
    source_at timestamptz,generated_at timestamptz,received_at timestamptz,committed_at timestamptz,visible_at timestamptz,
    expires_at timestamptz,definition text,calendar text,basis text,unit text,
    rights_evidence text,owner_evidence text,revision_evidence text,clock_authority text)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT e.logical_id,e.revision_id,e.edition,e.predecessor,
         CASE WHEN conflict.revision_id IS NULL THEN e.action ELSE 'CONFLICT' END,
         CASE WHEN conflict.revision_id IS NULL THEN e.amount END,
         e.source_at,e.generated_at,e.received_at,e.committed_at,e.confirmed_visibility,
         LEAST(e.expires_at,p.permission_until,e.accepted_at+make_interval(secs=>p.retention_seconds)),
         p.definition,p.calendar,p.basis,p.unit,e.rights_evidence,e.owner_evidence,e.revision_evidence,p.clock_authority
    FROM permissions_now p JOIN LATERAL (
      SELECT x.*,CASE WHEN x.visible_at IS NOT NULL AND pg_xact_commit_timestamp(x.xmin) IS NOT NULL
                        THEN GREATEST(x.visible_at,pg_xact_commit_timestamp(x.xmin)) END AS confirmed_visibility
        FROM evidence x WHERE x.route_id=p.id AND x.source_at < p_cut
        AND CASE WHEN x.visible_at IS NOT NULL AND pg_xact_commit_timestamp(x.xmin) IS NOT NULL
                 THEN GREATEST(x.visible_at,pg_xact_commit_timestamp(x.xmin))
                 ELSE COALESCE(pg_xact_commit_timestamp(x.xmin),x.accepted_at) END < p_cut
        AND NOT EXISTS(SELECT 1 FROM replay_floor f WHERE f.route_id=p.id AND f.through_at>=x.source_at)
        ORDER BY x.source_at DESC,x.sequence DESC LIMIT 1
    ) e ON true
    LEFT JOIN conflicting_edition conflict ON conflict.revision_id=e.revision_id
      AND COALESCE(pg_xact_commit_timestamp(conflict.xmin),'-infinity'::timestamptz)<p_cut
    WHERE p.id=p_route AND p.process AND p.retain_normalized AND p.read_normalized AND p.retain_replay_floor
      AND e.confirmed_visibility IS NOT NULL AND e.expires_at>clock_timestamp()
      AND e.accepted_at+make_interval(secs=>p.retention_seconds)>clock_timestamp() AND p_cut<=clock_timestamp()
$$;

CREATE FUNCTION recipient_quote(p_audience text,p_digest text,p_route uuid,p_cut timestamptz) RETURNS TABLE (
    recipient uuid,state text,logical_id text,revision_id text,predecessor text,edition text,
    amount numeric,unit text,basis text,source_at timestamptz,generated_at timestamptz,received_at timestamptz,
    committed_at timestamptz,visible_at timestamptz,expires_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT g.recipient,CASE WHEN q.action='WITHDRAWAL' THEN 'WITHDRAWN' WHEN q.action='CORRECTION' THEN 'CORRECTED'
      WHEN q.action='ORIGINAL' THEN 'QUALIFIED' WHEN q.action='CONFLICT' THEN 'CONFLICTING' ELSE 'UNAVAILABLE' END,
      q.logical_id,q.revision_id,q.predecessor,q.edition,
      CASE WHEN d.disclose_amount AND g.disclose_amount THEN q.amount ELSE NULL END,
      q.unit,q.basis,q.source_at,q.generated_at,q.received_at,q.committed_at,q.visible_at,
      CASE WHEN q.expires_at IS NOT NULL THEN LEAST(q.expires_at,d.ends_at,g.ends_at) END
    FROM recipient_credential g JOIN quote_disclosure d USING (route_id,audience)
    LEFT JOIN LATERAL quote_at(p_route,p_cut) q ON true
    WHERE g.digest=p_digest AND g.audience=p_audience AND g.route_id=p_route
      AND g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp()
      AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
      AND d.starts_at<=clock_timestamp() AND d.ends_at>clock_timestamp()
      AND (d.revoked_at IS NULL OR d.revoked_at>clock_timestamp())
$$;

CREATE FUNCTION progress(p_route uuid) RETURNS TABLE (watermark timestamptz, edition_count bigint, advanced_at timestamptz)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
  SELECT c.watermark,c.edition_count,c.advanced_at FROM checkpoint c JOIN permissions_now p ON p.id=c.route_id
    WHERE c.route_id=p_route AND p.acquire AND p.process AND p.retain_normalized AND p.retain_replay_floor
$$;

CREATE FUNCTION purge(p_route uuid,p_max integer) RETURNS integer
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
  -- Retain quota reservations longer than the longest supported window, including abandoned dispatches.
  DELETE FROM attempt WHERE id IN (SELECT id FROM attempt WHERE route_id=p_route AND dispatched_at<clock_timestamp()-interval '31 minutes'
    ORDER BY dispatched_at LIMIT p_max);
  RETURN result;
END $$;

REVOKE ALL ON ALL TABLES IN SCHEMA gmie_operational FROM PUBLIC;
REVOKE ALL ON ALL FUNCTIONS IN SCHEMA gmie_operational FROM PUBLIC;
GRANT USAGE ON SCHEMA gmie_operational TO gmie_ops_runtime,gmie_ops_authorizer,gmie_ops_rights,gmie_ops_janitor;
GRANT SELECT ON account_budget,route TO gmie_ops_authorizer,gmie_ops_rights;
GRANT SELECT,INSERT,UPDATE ON owner_approval TO gmie_ops_authorizer;
GRANT SELECT,INSERT,UPDATE ON usage_permission,credential,revision_approval,quote_disclosure,recipient_credential TO gmie_ops_rights;
GRANT SELECT ON acquisition_now TO gmie_ops_runtime;
GRANT EXECUTE ON FUNCTION acquire(uuid,uuid,integer), reserve(uuid,uuid,bigint,uuid,integer,integer),
    dispatch_allowed(uuid,uuid,bigint), mark_auth_failure(uuid,uuid,bigint), mark_throttle(uuid,uuid,bigint,integer),
    append_edition(uuid,uuid,bigint,timestamptz,timestamptz,timestamptz,text,text,text,text,text,numeric),
    witness_visible(uuid,integer), quote_at(uuid,timestamptz), progress(uuid),
    recipient_quote(text,text,uuid,timestamptz) TO gmie_ops_runtime;
GRANT EXECUTE ON FUNCTION purge(uuid,integer) TO gmie_ops_janitor;
GRANT SELECT ON deletion_audit,replay_floor TO gmie_ops_janitor;

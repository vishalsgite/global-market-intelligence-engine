-- Stream registration belongs to the installation owner. The rights role cannot register a source.
CREATE TABLE evidence_stream (
    id uuid PRIMARY KEY,
    family varchar(20) NOT NULL,
    provider varchar(120) NOT NULL,
    dataset varchar(120) NOT NULL,
    route varchar(32) NOT NULL,
    category varchar(32) NOT NULL,
    schema_version varchar(120) NOT NULL,
    entitlement_ref varchar(120) NOT NULL,
    namespace varchar(16) NOT NULL CHECK (namespace IN ('SYNTHETIC','LIVE','HISTORICAL')),
    CHECK (family NOT IN ('FRED') AND NOT (family='NSE' AND route='PUBLIC_SITE_AUTOMATION')),
    CHECK ((namespace='SYNTHETIC')=(family='SYNTHETIC')),
    UNIQUE(family,provider,dataset,category,namespace)
);

CREATE TABLE evidence_permission (
    stream_id uuid PRIMARY KEY REFERENCES evidence_stream,
    edition uuid NOT NULL,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL CHECK (ends_at>starts_at),
    revoked_at timestamptz,
    store_normalized boolean NOT NULL,
    read_normalized boolean NOT NULL,
    fingerprint boolean NOT NULL,
    replay_fence boolean NOT NULL,
    retention_seconds integer NOT NULL CHECK (retention_seconds BETWEEN 1 AND 86400)
);

CREATE TABLE normalized_evidence (
    stream_id uuid NOT NULL REFERENCES evidence_stream,
    subject varchar(64) NOT NULL,
    revision varchar(64) NOT NULL,
    predecessor varchar(64),
    action varchar(12) NOT NULL CHECK (action IN ('ORIGINAL','REVISION','CORRECTION','WITHDRAWAL','REPRINT')),
    source_at timestamptz NOT NULL,
    admitted_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    assertion jsonb NOT NULL CHECK (octet_length(assertion::text)<=65536),
    document jsonb NOT NULL CHECK (octet_length(document::text)<=65536),
    permission_edition uuid NOT NULL,
    PRIMARY KEY(stream_id,revision),
    CHECK ((predecessor IS NULL)=(action='ORIGINAL'))
);
CREATE INDEX normalized_subject ON normalized_evidence(stream_id,subject,admitted_at);
CREATE INDEX normalized_expiry ON normalized_evidence(stream_id,expires_at);
CREATE TABLE normalized_witness (
    stream_id uuid NOT NULL,
    revision varchar(64) NOT NULL,
    committed_at timestamptz NOT NULL,
    witnessed_at timestamptz NOT NULL CHECK (witnessed_at>=committed_at),
    PRIMARY KEY(stream_id,revision),
    FOREIGN KEY(stream_id,revision) REFERENCES normalized_evidence ON DELETE CASCADE
);
CREATE TABLE normalized_conflict (
    stream_id uuid NOT NULL,
    revision varchar(64) NOT NULL,
    PRIMARY KEY(stream_id,revision),
    FOREIGN KEY(stream_id,revision) REFERENCES normalized_evidence ON DELETE CASCADE
);
CREATE TABLE normalized_floor (
    stream_id uuid PRIMARY KEY REFERENCES evidence_stream,
    source_through timestamptz NOT NULL
);
CREATE TABLE normalized_deletion (
    stream_id uuid NOT NULL REFERENCES evidence_stream,
    erased_at timestamptz NOT NULL,
    count_erased integer NOT NULL
);
CREATE VIEW normalized_access AS
    SELECT s.*,g.edition,g.ends_at,g.store_normalized,g.read_normalized,g.retention_seconds
    FROM evidence_stream s JOIN evidence_permission g ON g.stream_id=s.id
    WHERE g.starts_at<=clock_timestamp() AND g.ends_at>clock_timestamp()
      AND (g.revoked_at IS NULL OR g.revoked_at>clock_timestamp())
      AND g.fingerprint AND g.replay_fence
      AND (s.namespace='SYNTHETIC')=(SELECT environment='VERIFICATION' FROM public.gmie_operational_installation);

CREATE FUNCTION admit_normalized(p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,
                                 p_source timestamptz,p_document jsonb,p_assertion jsonb) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE access normalized_access%ROWTYPE; held normalized_evidence%ROWTYPE; instant timestamptz; deadline timestamptz;
BEGIN
  PERFORM 1 FROM evidence_stream WHERE id=p_stream FOR UPDATE;
  instant=clock_timestamp();
  SELECT * INTO access FROM normalized_access s WHERE s.id=p_stream AND s.store_normalized;
  IF NOT FOUND OR p_key IS DISTINCT FROM ARRAY[access.family,access.provider,access.dataset,access.route,
          access.category,access.schema_version,access.entitlement_ref,access.namespace]::text[] THEN RETURN 'DENIED'; END IF;
  IF p_subject !~ '^[a-f0-9]{64}$' OR p_revision !~ '^[a-f0-9]{64}$' OR p_source>=instant
      OR octet_length(p_document::text)>65536 OR octet_length(p_assertion::text)>65536
      OR p_action NOT IN ('ORIGINAL','REVISION','CORRECTION','WITHDRAWAL','REPRINT')
      OR (p_predecessor IS NULL)<>(p_action='ORIGINAL') THEN RETURN 'INCOMPATIBLE'; END IF;
  IF EXISTS(SELECT 1 FROM normalized_floor WHERE stream_id=p_stream AND source_through>=p_source) THEN RETURN 'REPLAY'; END IF;
  SELECT * INTO held FROM normalized_evidence WHERE stream_id=p_stream AND revision=p_revision;
  IF FOUND THEN
    IF held.expires_at<=instant OR held.admitted_at+make_interval(secs=>access.retention_seconds)<=instant THEN RETURN 'REPLAY'; END IF;
    IF held.subject=p_subject AND held.assertion=p_assertion AND held.predecessor IS NOT DISTINCT FROM p_predecessor
        AND held.action=p_action AND held.source_at=p_source THEN RETURN 'DUPLICATE'; END IF;
    INSERT INTO normalized_conflict VALUES(p_stream,p_revision) ON CONFLICT DO NOTHING;
    RETURN 'CONFLICT';
  END IF;
  deadline=LEAST(access.ends_at,instant+make_interval(secs=>access.retention_seconds));
  IF p_predecessor IS NOT NULL THEN
    SELECT * INTO held FROM normalized_evidence WHERE stream_id=p_stream AND revision=p_predecessor AND subject=p_subject
      AND action<>'WITHDRAWAL' AND expires_at>instant AND permission_edition=access.edition;
    IF NOT FOUND THEN RETURN 'INCOMPATIBLE'; END IF;
    deadline=LEAST(deadline,held.expires_at,held.admitted_at+make_interval(secs=>access.retention_seconds));
    IF deadline<=instant THEN RETURN 'REPLAY'; END IF;
  END IF;
  IF (SELECT count(*) FROM normalized_evidence WHERE stream_id=p_stream AND subject=p_subject)>=64 THEN RETURN 'INCOMPATIBLE'; END IF;
  INSERT INTO normalized_evidence VALUES(p_stream,p_subject,p_revision,p_predecessor,p_action,p_source,instant,
      deadline,p_assertion,p_document,access.edition);
  RETURN 'STORED';
END $$;

CREATE FUNCTION witness_normalized(p_stream uuid,p_batch integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer;
BEGIN
  IF p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid normalized visibility bound'; END IF;
  INSERT INTO normalized_witness
  SELECT e.stream_id,e.revision,c.committed,GREATEST(c.committed,clock_timestamp())
    FROM normalized_access a JOIN normalized_evidence e ON e.stream_id=a.id AND e.permission_edition=a.edition
    CROSS JOIN LATERAL (SELECT pg_xact_commit_timestamp(e.xmin) AS committed) c
    WHERE a.id=p_stream AND a.store_normalized AND c.committed IS NOT NULL AND e.expires_at>clock_timestamp()
      AND NOT EXISTS(SELECT 1 FROM normalized_witness w WHERE w.stream_id=e.stream_id AND w.revision=e.revision)
    ORDER BY e.admitted_at,e.revision LIMIT p_batch ON CONFLICT DO NOTHING;
  GET DIAGNOSTICS n=ROW_COUNT;
  RETURN n;
END $$;

-- Only authorized exact-subject evidence. Future and lost visibility carry metadata but never a document.
CREATE FUNCTION normalized_history(p_stream uuid,p_key text[],p_subject text,p_cut timestamptz) RETURNS TABLE (
    revision text, disposition text, visible timestamptz, expires timestamptz, document text)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT e.revision, q.state,
      v.visible, d.expires,
      CASE WHEN q.state='VISIBLE' THEN e.document::text END
    FROM normalized_access a LEFT JOIN normalized_evidence e ON e.stream_id=a.id AND e.subject=p_subject
    LEFT JOIN normalized_witness w ON w.stream_id=e.stream_id AND w.revision=e.revision
    LEFT JOIN normalized_conflict c ON c.stream_id=e.stream_id AND c.revision=e.revision
    CROSS JOIN LATERAL (SELECT CASE WHEN pg_xact_commit_timestamp(w.xmin) IS NOT NULL
       THEN GREATEST(w.witnessed_at,pg_xact_commit_timestamp(w.xmin)) END AS visible) v
    CROSS JOIN LATERAL (SELECT LEAST(a.ends_at,e.expires_at,e.admitted_at+make_interval(secs=>a.retention_seconds)) AS expires) d
    CROSS JOIN LATERAL (SELECT CASE
      WHEN e.revision IS NULL THEN 'MISSING'
      WHEN e.permission_edition<>a.edition OR d.expires<=clock_timestamp()
        OR EXISTS(SELECT 1 FROM normalized_floor f WHERE f.stream_id=e.stream_id AND f.source_through>=e.source_at) THEN 'EXPIRED'
      WHEN v.visible IS NULL THEN 'UNRESOLVED'
      WHEN v.visible>=p_cut THEN 'LATER'
      WHEN c.revision IS NOT NULL AND COALESCE(pg_xact_commit_timestamp(c.xmin),'-infinity'::timestamptz)<p_cut THEN 'CONFLICT'
      ELSE 'VISIBLE' END AS state) q
    WHERE a.id=p_stream AND a.read_normalized AND p_cut<=clock_timestamp()
      AND p_key=ARRAY[a.family,a.provider,a.dataset,a.route,a.category,a.schema_version,a.entitlement_ref,a.namespace]::text[]
    ORDER BY e.admitted_at,e.revision LIMIT 65
$$;

CREATE FUNCTION purge_normalized(p_stream uuid,p_batch integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer; floor_at timestamptz;
BEGIN
  IF p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid normalized purge bound'; END IF;
  PERFORM 1 FROM evidence_stream WHERE id=p_stream FOR UPDATE;
  WITH gone AS (
    DELETE FROM normalized_evidence WHERE stream_id=p_stream AND revision IN (
      SELECT e.revision FROM normalized_evidence e WHERE e.stream_id=p_stream AND (e.expires_at<=clock_timestamp()
        OR NOT EXISTS(SELECT 1 FROM normalized_access a WHERE a.id=p_stream AND a.store_normalized AND a.edition=e.permission_edition
             AND e.admitted_at+make_interval(secs=>a.retention_seconds)>clock_timestamp()))
      ORDER BY e.expires_at,e.revision LIMIT p_batch) RETURNING source_at)
  SELECT count(*),max(source_at) INTO n,floor_at FROM gone;
  IF n>0 THEN
    INSERT INTO normalized_floor AS f VALUES(p_stream,floor_at)
      ON CONFLICT(stream_id) DO UPDATE SET source_through=GREATEST(f.source_through,EXCLUDED.source_through);
    INSERT INTO normalized_deletion VALUES(p_stream,clock_timestamp(),n);
  END IF;
  RETURN n;
END $$;

REVOKE ALL ON evidence_stream,evidence_permission,normalized_evidence,normalized_witness,normalized_conflict,
  normalized_floor,normalized_deletion,normalized_access FROM PUBLIC;
REVOKE ALL ON FUNCTION admit_normalized(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
  witness_normalized(uuid,integer), normalized_history(uuid,text[],text,timestamptz), purge_normalized(uuid,integer) FROM PUBLIC;
GRANT SELECT ON evidence_stream TO gmie_ops_rights;
GRANT SELECT,INSERT,UPDATE ON evidence_permission TO gmie_ops_rights;
GRANT EXECUTE ON FUNCTION admit_normalized(uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb),
  witness_normalized(uuid,integer), normalized_history(uuid,text[],text,timestamptz) TO gmie_ops_runtime;
GRANT EXECUTE ON FUNCTION purge_normalized(uuid,integer) TO gmie_ops_janitor;
GRANT SELECT ON normalized_floor,normalized_deletion TO gmie_ops_janitor;

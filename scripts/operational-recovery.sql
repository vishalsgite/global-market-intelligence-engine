-- Load with psql -X -v ON_ERROR_STOP=1 in a private provisioning session.
-- No persistent API or grants. Restrict new connections and drain ALL application
-- sessions first. The old site must be independently identified and fenced.
-- See the runbook before retiring the only writer. There is no undo switch.
SET search_path=pg_catalog,gmie_operational,pg_temp;
SET TIME ZONE 'UTC';
SET DateStyle='ISO, YMD';
SET statement_timeout='90s';
SET lock_timeout='3s';

CREATE OR REPLACE FUNCTION pg_temp.gmie_freeze(expected uuid) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE item name;
BEGIN
    IF current_database()<>'gmie_operational' OR current_setting('track_commit_timestamp')<>'on'
       OR pg_is_in_recovery() OR current_setting('transaction_isolation')<>'read committed'
       OR current_setting('synchronous_commit')<>'on' THEN
        RAISE EXCEPTION 'Recovery database prerequisites missing';
    END IF;
    LOCK public.gmie_operational_installation,public.gmie_continuity,public.gmie_retirement,
         public.gmie_candidate IN ACCESS EXCLUSIVE MODE NOWAIT;
    IF (SELECT installation FROM public.gmie_operational_installation) IS DISTINCT FROM expected
       OR expected IS NULL
       OR EXISTS(SELECT FROM pg_stat_activity WHERE datname=current_database()
                   AND backend_type='client backend' AND pid<>pg_backend_pid())
       OR EXISTS(SELECT FROM pg_prepared_xacts WHERE database=current_database()) THEN
        RAISE EXCEPTION 'Not an isolated current installation';
    END IF;
    FOR item IN SELECT relname FROM pg_class WHERE relnamespace='gmie_operational'::regnamespace
        AND relkind='r' ORDER BY relname
    LOOP
        EXECUTE format('LOCK gmie_operational.%I IN ACCESS EXCLUSIVE MODE NOWAIT',item);
    END LOOP;
END $$;

-- Strict retained-prefix policy. No inference from a compacted or deleted delivery.
CREATE OR REPLACE FUNCTION pg_temp.gmie_manifest(expected uuid) RETURNS text
LANGUAGE plpgsql AS $$
DECLARE item name; proof text; component text; state text; missing boolean;
BEGIN
    PERFORM pg_temp.gmie_freeze(expected);
    IF NOT EXISTS (SELECT FROM flyway_schema_history WHERE success AND version='18')
       OR EXISTS (SELECT FROM flyway_schema_history WHERE NOT success OR version::int>19)
       OR EXISTS (SELECT FROM mbdc_subscription WHERE first_offset<>0)
       OR EXISTS (SELECT FROM mbdc_delivery d JOIN mbdc_subscription s ON s.id=d.subscription
           LEFT JOIN mbdc_instrument_scope i ON i.edition=d.scope_edition
           WHERE d.stream_id<>s.stream_id OR i.subscription IS DISTINCT FROM d.subscription
              OR i.disposition<>'INCLUDED')
       OR EXISTS (WITH settled AS (
           SELECT subscription,source_offset FROM mbdc_delivery UNION ALL
           SELECT subscription,source_offset FROM mbdc_cursor_disposition)
           SELECT FROM settled FULL JOIN mbdc_position p USING(subscription)
           GROUP BY subscription,p.next_offset
           HAVING p.next_offset IS NULL OR count(source_offset)<>p.next_offset
              OR count(DISTINCT source_offset)<>p.next_offset
              OR min(source_offset)<>0 OR max(source_offset)<>p.next_offset-1)
       OR EXISTS (SELECT FROM normalized_evidence e JOIN evidence_stream s ON s.id=e.stream_id
           LEFT JOIN normalized_witness w USING(stream_id,revision)
           LEFT JOIN mbdc_pending_witness p USING(stream_id,revision)
           WHERE s.family='MBDC' AND s.category='MARKET'
             AND ((w.revision IS NULL)=(p.revision IS NULL) OR p.admitted_at<>e.admitted_at
                OR NOT EXISTS(SELECT FROM mbdc_delivery d WHERE d.stream_id=e.stream_id AND d.revision=e.revision)))
       OR EXISTS (SELECT FROM normalized_evidence e JOIN normalized_witness w USING(stream_id,revision)
           WHERE w.committed_at IS DISTINCT FROM pg_xact_commit_timestamp(e.xmin))
       OR EXISTS (SELECT FROM normalized_evidence e WHERE predecessor IS NOT NULL AND NOT EXISTS(
           SELECT FROM normalized_evidence parent WHERE parent.stream_id=e.stream_id
              AND parent.subject=e.subject AND parent.revision=e.predecessor))
       OR EXISTS (SELECT FROM evidence e WHERE predecessor IS NOT NULL AND NOT EXISTS(
           SELECT FROM evidence parent WHERE parent.route_id=e.route_id AND parent.edition=e.predecessor
             AND parent.logical_id=e.logical_id AND parent.source_at=e.source_at AND parent.sequence+1=e.sequence)) THEN
        RAISE EXCEPTION 'Incomplete evidence, position or schema';
    END IF;
    SELECT jsonb_build_array(system_identifier,current_database(),g.installation,g.environment,
        'gmie_operational'::regnamespace::oid,'gmie_operational.normalized_evidence'::regclass::oid,
        (SELECT oid FROM pg_database WHERE datname=current_database()))::text
      INTO STRICT state FROM pg_control_system(),public.gmie_operational_installation g;
    -- Sorted fixed-size row digests include duplicates. This is an offline equality
    -- check on trusted physical descendants, not authentication of a backup.
    FOR item IN SELECT relname FROM pg_class WHERE relnamespace='gmie_operational'::regnamespace
        AND relkind='r' ORDER BY relname::text COLLATE "C"
    LOOP
        proof:='NULL::timestamptz';
        IF item IN ('evidence','conflicting_edition','normalized_evidence','normalized_witness','normalized_conflict') THEN
            EXECUTE format('SELECT EXISTS(SELECT FROM gmie_operational.%I WHERE pg_xact_commit_timestamp(xmin) IS NULL)',item)
              INTO missing;
            IF missing THEN RAISE EXCEPTION 'Historical commit proof unavailable'; END IF;
            proof:='pg_xact_commit_timestamp(t.xmin)';
        END IF;
        EXECUTE format($sql$
            SELECT encode(sha256(convert_to(coalesce(string_agg(h,'' ORDER BY h COLLATE "C"),''),'UTF8')),'hex')
            FROM (SELECT encode(sha256(convert_to(jsonb_build_array(to_jsonb(t),%s)::text,'UTF8')),'hex') h
                  FROM gmie_operational.%I t) entries
            $sql$,proof,item) INTO component;
        state:=state||'/'||item||'/'||component;
    END LOOP;
    RETURN encode(sha256(convert_to(state,'UTF8')),'hex');
END $$;

CREATE OR REPLACE FUNCTION pg_temp.gmie_challenge(expected uuid) RETURNS uuid
LANGUAGE plpgsql AS $$
BEGIN
    PERFORM pg_temp.gmie_freeze(expected);
    IF public.gmie_recovery_state()<>'QUARANTINED' THEN RAISE EXCEPTION 'Not a recovery candidate'; END IF;
    INSERT INTO public.gmie_candidate VALUES(true,gen_random_uuid()) ON CONFLICT DO NOTHING;
    RETURN (SELECT challenge FROM public.gmie_candidate);
END $$;

CREATE OR REPLACE FUNCTION pg_temp.gmie_retire(expected uuid,target uuid,preflight text) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE fingerprint text;
BEGIN
    fingerprint:=pg_temp.gmie_manifest(expected);
    IF public.gmie_recovery_state()<>'ACTIVE' OR expected=target OR preflight IS DISTINCT FROM fingerprint THEN
        RAISE EXCEPTION 'Source or candidate changed';
    END IF;
    INSERT INTO public.gmie_retirement
        SELECT expected,clock_timestamp(),target,fingerprint,timeline_id FROM pg_control_checkpoint();
    DELETE FROM public.gmie_continuity;
END $$;

-- The receipt must be taken from the authoritative source AFTER its retirement
-- committed, under independent custody. Never issue one from the candidate.
-- The promoted timeline must have replayed the retirement itself. A preflight
-- digest, or even a committed external receipt without its WAL, is insufficient.
CREATE OR REPLACE FUNCTION pg_temp.gmie_activate(expected uuid,target uuid,challenge_id uuid,
    receipt text,committed timestamptz) RETURNS void
LANGUAGE plpgsql AS $$
DECLARE fingerprint text;
BEGIN
    fingerprint:=pg_temp.gmie_manifest(expected);
    IF public.gmie_recovery_state()<>'QUARANTINED' OR target IS NULL OR target=expected
       OR challenge_id IS NULL OR challenge_id IS DISTINCT FROM (SELECT challenge FROM public.gmie_candidate)
       OR receipt IS DISTINCT FROM fingerprint OR NOT EXISTS (
           SELECT FROM public.gmie_retirement r,pg_control_checkpoint() c
           WHERE r.installation=expected AND r.successor=target AND r.manifest=fingerprint
             AND pg_xact_commit_timestamp(r.xmin)=committed AND r.timeline<c.timeline_id) THEN
        RAISE EXCEPTION 'Unattested recovery';
    END IF;
    UPDATE public.gmie_operational_installation SET installation=target;
    INSERT INTO public.gmie_continuity
      SELECT true,installation,environment,(SELECT system_identifier FROM pg_control_system()),
         (SELECT oid FROM pg_database WHERE datname=current_database()),'gmie_operational'::regnamespace,
         'gmie_operational.normalized_evidence'::regclass
      FROM public.gmie_operational_installation;
    DELETE FROM public.gmie_candidate;
    UPDATE mbdc_reader_lease SET instance_id=NULL,incarnation=NULL,valid_until=clock_timestamp();
    UPDATE lease SET fence=fence+1,owner_id=gen_random_uuid(),expires_at=clock_timestamp();
    IF public.gmie_recovery_state()<>'ACTIVE' THEN RAISE EXCEPTION 'Recovery binding incomplete'; END IF;
END $$;

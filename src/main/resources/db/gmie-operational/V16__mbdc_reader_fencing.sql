-- V4 makes (cluster_id,topic_id,partition) unique and V14 fixes the subscription epoch.
-- No holder identity or capability is readable by the runtime role. Never recycle a generation.
CREATE TABLE mbdc_reader_lease (
    subscription uuid PRIMARY KEY REFERENCES mbdc_subscription,
    generation bigint NOT NULL CHECK(generation>0),
    instance_id uuid,
    incarnation uuid,
    valid_until timestamptz NOT NULL,
    CHECK((instance_id IS NULL)=(incarnation IS NULL))
);
REVOKE ALL ON mbdc_reader_lease FROM PUBLIC;

-- V6 maintenance tombstones subscriptions under the same lock. Retain only the monotone
-- generation and the already-retained subscription reference when the grant ends.
CREATE FUNCTION mbdc_clear_holder() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF LEAST(NEW.revoked_at,NEW.position_grant_ends)<=clock_timestamp() THEN
        UPDATE mbdc_reader_lease SET instance_id=NULL,incarnation=NULL,valid_until=clock_timestamp()
            WHERE subscription=NEW.id;
    END IF;
    RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION mbdc_clear_holder() FROM PUBLIC;
CREATE TRIGGER mbdc_clear_holder AFTER UPDATE ON mbdc_subscription
    FOR EACH ROW EXECUTE FUNCTION mbdc_clear_holder();

-- Read-only preflight for an explicitly configured cohort. Never discover new editions by name.
CREATE FUNCTION mbdc_reader_plan(p_subscription uuid,p_stream uuid,p_key text[],p_permission uuid,p_scopes uuid[],p_refs text[],p_exclusions text[])
RETURNS boolean LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT EXISTS (
        SELECT 1 FROM normalized_access a JOIN mbdc_subscription s ON s.stream_id=a.id
        WHERE s.id=p_subscription AND a.id=p_stream AND a.edition=p_permission AND a.store_normalized AND a.read_normalized
          AND a.family='MBDC' AND a.category='MARKET' AND a.namespace='LIVE'
          AND ARRAY[a.family,a.provider,a.dataset,a.route,a.category,a.schema_version,a.entitlement_ref,a.namespace]::text[]=p_key
          AND LEAST(s.position_grant_ends,s.revoked_at)>clock_timestamp()
          AND cardinality(p_scopes) BETWEEN 1 AND 128
          AND cardinality(p_refs) BETWEEN 1 AND 64
          AND NOT EXISTS(SELECT 1 FROM mbdc_instrument_scope i WHERE i.subscription=s.id AND i.edition=ANY(p_scopes)
              AND (i.provider<>'KITE' OR (i.disposition='EXCLUDED' AND NOT (i.authority_ref=ANY(p_exclusions)))
                    OR (i.disposition='INCLUDED' AND NOT (i.authority_ref=ANY(p_refs)))))
          AND NOT EXISTS(SELECT 1 FROM unnest(p_refs) ref WHERE NOT EXISTS(
              SELECT 1 FROM mbdc_instrument_scope i WHERE i.subscription=s.id AND i.edition=ANY(p_scopes)
                AND i.disposition='INCLUDED' AND i.authority_ref=ref))
          AND (SELECT array_agg(i.edition ORDER BY i.edition) FROM mbdc_instrument_scope i
                WHERE i.subscription=s.id AND i.known_at<clock_timestamp()
                    AND LEAST(i.ends_at,i.revoked_at)>clock_timestamp())
              =ARRAY(SELECT unnest(p_scopes) ORDER BY 1))
$$;

-- All ownership-sensitive calls take the subscription lock first, just like V15 and purge.
-- Generation zero means a fresh attempt. Zero TTL is a conditional release, never a claim.
CREATE FUNCTION mbdc_reader_lease_at(p_subscription uuid,p_instance uuid,p_owner uuid,p_generation bigint,p_ms int)
RETURNS bigint LANGUAGE plpgsql SECURITY DEFINER STRICT SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE held mbdc_reader_lease%ROWTYPE; at_time timestamptz;
BEGIN
    IF p_generation<0 OR (p_ms NOT BETWEEN 100 AND 300000 AND (p_ms<>0 OR p_generation=0))
        THEN RAISE EXCEPTION 'Invalid MBDC lease request'; END IF;
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription FOR UPDATE;
    IF NOT FOUND THEN RETURN -1; END IF;
    SELECT * INTO held FROM mbdc_reader_lease WHERE subscription=p_subscription;
    at_time=clock_timestamp();
    IF p_generation<>0 AND (held.generation IS DISTINCT FROM p_generation OR held.incarnation IS DISTINCT FROM p_owner
        OR held.instance_id IS DISTINCT FROM p_instance OR held.valid_until<=at_time) THEN RETURN -1; END IF;
    IF p_ms=0 THEN
        UPDATE mbdc_reader_lease SET instance_id=NULL,incarnation=NULL,valid_until=at_time WHERE subscription=p_subscription;
        RETURN p_generation;
    END IF;
    IF NOT EXISTS(SELECT 1 FROM mbdc_subscription s JOIN normalized_access a ON a.id=s.stream_id
        WHERE s.id=p_subscription AND a.family='MBDC' AND a.category='MARKET' AND a.namespace='LIVE'
          AND a.store_normalized AND LEAST(s.position_grant_ends,s.revoked_at)>at_time) THEN RETURN -1; END IF;
    IF p_generation=0 AND held.valid_until>at_time THEN RETURN 0; END IF;
    INSERT INTO mbdc_reader_lease VALUES(p_subscription,
        CASE WHEN p_generation=0 THEN COALESCE(held.generation,0)+1 ELSE p_generation END,
        p_instance,p_owner,at_time+p_ms*interval '1 millisecond')
    ON CONFLICT(subscription) DO UPDATE SET generation=excluded.generation,instance_id=excluded.instance_id,
        incarnation=excluded.incarnation,valid_until=excluded.valid_until
    RETURNING generation INTO p_generation;
    RETURN p_generation;
END $$;

-- The second check rolls the entire statement back on expiry during a lock wait or mutation.
-- Holding the same row through commit excludes takeover even during a slow commit.
CREATE FUNCTION mbdc_assert_owner(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint)
RETURNS void LANGUAGE plpgsql SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    PERFORM 1 FROM mbdc_subscription WHERE id=p_subscription AND stream_id=p_stream FOR UPDATE;
    IF NOT FOUND OR NOT EXISTS(
        SELECT 1 FROM mbdc_reader_lease l JOIN mbdc_subscription s ON s.id=l.subscription
        WHERE l.subscription=p_subscription AND l.incarnation=p_owner AND l.generation=p_generation
          AND LEAST(l.valid_until,s.position_grant_ends,s.revoked_at)>clock_timestamp())
    THEN RAISE EXCEPTION 'MBDC owner fenced' USING ERRCODE='P0F01'; END IF;
END $$;

ALTER FUNCTION witness_normalized(uuid,integer) RENAME TO witness_independent;
REVOKE EXECUTE ON FUNCTION witness_independent(uuid,integer) FROM gmie_ops_runtime;
CREATE FUNCTION witness_normalized(p_stream uuid,p_batch integer) RETURNS integer
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
BEGIN
    IF EXISTS(SELECT 1 FROM evidence_stream WHERE id=p_stream AND family='MBDC' AND category='MARKET') THEN
        RAISE EXCEPTION 'MBDC witness requires subscription ownership' USING ERRCODE='P0F01';
    END IF;
    RETURN witness_independent(p_stream,p_batch);
END $$;

CREATE FUNCTION witness_owned_mbdc(p_subscription uuid,p_stream uuid,p_owner uuid,p_generation bigint,p_batch int)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE n integer;
BEGIN
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    IF p_batch IS NULL OR p_batch NOT BETWEEN 1 AND 256 THEN RAISE EXCEPTION 'Invalid visibility bound'; END IF;
    PERFORM 1 FROM mbdc_instrument_scope WHERE subscription=p_subscription AND disposition='INCLUDED'
        AND LEAST(ends_at,revoked_at)>clock_timestamp() FOR SHARE;
    PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
    INSERT INTO normalized_witness
    SELECT e.stream_id,e.revision,c.committed,GREATEST(c.committed,clock_timestamp())
      FROM normalized_access a JOIN normalized_evidence e ON e.stream_id=a.id AND e.permission_edition=a.edition
      CROSS JOIN LATERAL (SELECT pg_xact_commit_timestamp(e.xmin) AS committed) c
      WHERE a.id=p_stream AND a.store_normalized AND c.committed IS NOT NULL AND e.expires_at>clock_timestamp()
        AND EXISTS(SELECT 1 FROM mbdc_delivery d JOIN mbdc_instrument_scope i
            ON i.subscription=d.subscription AND i.edition=d.scope_edition
            WHERE d.subscription=p_subscription AND d.stream_id=e.stream_id AND d.revision=e.revision
              AND i.disposition='INCLUDED' AND LEAST(i.ends_at,i.revoked_at)>clock_timestamp())
        AND NOT EXISTS(SELECT 1 FROM normalized_witness w WHERE w.stream_id=e.stream_id AND w.revision=e.revision)
      ORDER BY e.admitted_at,e.revision LIMIT p_batch ON CONFLICT DO NOTHING;
    GET DIAGNOSTICS n=ROW_COUNT;
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    RETURN n;
END $$;

CREATE FUNCTION admit_owned_mbdc(p_subscription uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,p_offset bigint,
    p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,p_source timestamptz,
    p_document jsonb,p_assertion jsonb,p_provider text,p_instrument uuid,p_token bigint,p_receipt timestamptz,
    p_start timestamptz,p_end timestamptz,p_binding text,p_scope uuid,p_permission uuid,p_owner uuid,p_generation bigint) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE result text;
BEGIN
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    result=admit_pinned_mbdc(p_subscription,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_stream,p_key,p_subject,p_revision,p_predecessor,p_action,p_source,p_document,p_assertion,p_provider,p_instrument,p_token,p_receipt,p_start,p_end,p_binding,p_scope,p_permission);
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    RETURN result;
END $$;

CREATE FUNCTION exclude_owned_mbdc(p_subscription uuid,p_stream uuid,p_cluster text,p_topic_id text,p_topic text,p_partition int,
    p_offset bigint,p_provider text,p_instrument uuid,p_token bigint,p_start timestamptz,p_end timestamptz,
    p_receipt timestamptz,p_exclusion text,p_scope uuid,p_permission uuid,p_owner uuid,p_generation bigint) RETURNS boolean
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE result boolean;
BEGIN
    IF (SELECT environment='VERIFICATION' FROM public.gmie_operational_installation) THEN
        RETURN exclude_pinned_mbdc(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,p_exclusion,p_scope,p_permission);
    END IF;
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    result=exclude_pinned_mbdc(p_subscription,p_stream,p_cluster,p_topic_id,p_topic,p_partition,p_offset,p_provider,p_instrument,p_token,p_start,p_end,p_receipt,p_exclusion,p_scope,p_permission);
    PERFORM mbdc_assert_owner(p_subscription,p_stream,p_owner,p_generation);
    RETURN result;
END $$;

REVOKE EXECUTE ON FUNCTION admit_pinned_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid),
    exclude_pinned_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid) FROM gmie_ops_runtime;
REVOKE ALL ON FUNCTION mbdc_assert_owner(uuid,uuid,uuid,bigint),
    admit_owned_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid,uuid,bigint),
    exclude_owned_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid,uuid,bigint),
    witness_normalized(uuid,integer),
    witness_owned_mbdc(uuid,uuid,uuid,bigint,int),
    mbdc_reader_plan(uuid,uuid,text[],uuid,uuid[],text[],text[]),
    mbdc_reader_lease_at(uuid,uuid,uuid,bigint,int) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION admit_owned_mbdc(uuid,text,text,text,int,bigint,uuid,text[],text,text,text,text,timestamptz,jsonb,jsonb,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid,uuid,bigint),
    exclude_owned_mbdc(uuid,uuid,text,text,text,int,bigint,text,uuid,bigint,timestamptz,timestamptz,timestamptz,text,uuid,uuid,uuid,bigint),
    witness_normalized(uuid,integer),
    witness_owned_mbdc(uuid,uuid,uuid,bigint,int),
    mbdc_reader_plan(uuid,uuid,text[],uuid,uuid[],text[],text[]),
    mbdc_reader_lease_at(uuid,uuid,uuid,bigint,int) TO gmie_ops_runtime;

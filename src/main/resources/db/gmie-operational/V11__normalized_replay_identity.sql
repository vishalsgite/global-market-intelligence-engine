-- Preserve the V3 entry point, privileges and original rows (including pre-existing conflicts).
-- V8 checks scope and V4 advances a pinned offset only after STORED or DUPLICATE.
CREATE OR REPLACE FUNCTION admit_normalized(p_stream uuid,p_key text[],p_subject text,p_revision text,p_predecessor text,p_action text,
                                 p_source timestamptz,p_document jsonb,p_assertion jsonb) RETURNS text
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
DECLARE access normalized_access%ROWTYPE; held normalized_evidence%ROWTYPE; instant timestamptz; deadline timestamptz;
        candidate jsonb; decimal_pattern constant text := '^-?[0-9]{1,30}([.][0-9]{1,30})?([E][+-]?[0-9]{1,2})?$';
BEGIN
  PERFORM 1 FROM evidence_stream WHERE id=p_stream FOR UPDATE;
  PERFORM 1 FROM evidence_permission WHERE stream_id=p_stream FOR SHARE;
  instant=clock_timestamp();
  SELECT * INTO access FROM normalized_access s WHERE s.id=p_stream AND s.store_normalized;
  IF NOT FOUND OR p_key IS DISTINCT FROM ARRAY[access.family,access.provider,access.dataset,access.route,
          access.category,access.schema_version,access.entitlement_ref,access.namespace]::text[] THEN RETURN 'DENIED'; END IF;
  IF p_subject !~ '^[a-f0-9]{64}$' OR p_revision !~ '^[a-f0-9]{64}$' OR p_source>=instant
      OR octet_length(p_document::text)>65536 OR octet_length(p_assertion::text)>65536
      OR p_action NOT IN ('ORIGINAL','REVISION','CORRECTION','WITHDRAWAL','REPRINT')
      OR (p_predecessor IS NULL)<>(p_action='ORIGINAL') THEN RETURN 'INCOMPATIBLE'; END IF;
  IF EXISTS(SELECT 1 FROM normalized_floor WHERE stream_id=p_stream AND source_through>=p_source) THEN RETURN 'REPLAY'; END IF;
  -- Recheck the entire bounded subject while holding the same stream lock as the insert.
  -- A parent can become disputed after the reader validates its correction chain.
  IF EXISTS(SELECT 1 FROM normalized_evidence e JOIN normalized_conflict c USING(stream_id,revision)
            WHERE e.stream_id=p_stream AND e.subject=p_subject AND e.permission_edition=access.edition
              AND e.expires_at>instant AND e.admitted_at+make_interval(secs=>access.retention_seconds)>instant) THEN
    RETURN 'CONFLICT';
  END IF;
  SELECT * INTO held FROM normalized_evidence WHERE stream_id=p_stream AND revision=p_revision;
  IF FOUND THEN
    IF held.permission_edition<>access.edition OR held.expires_at<=instant
        OR held.admitted_at+make_interval(secs=>access.retention_seconds)<=instant THEN RETURN 'REPLAY'; END IF;
    IF held.subject=p_subject AND held.predecessor IS NOT DISTINCT FROM p_predecessor
        AND held.action=p_action AND (held.source_at=p_source OR (
          -- A pre-V11 authenticated stream may have a nearest-microsecond SQL index point.
          -- Require the original exact UTC stamp to prove both projections. Full JSON still compares below.
          access.family='MBDC' AND access.namespace='LIVE' AND access.category='MARKET'
          AND held.source_at=p_source+interval '1 microsecond'
          AND held.assertion#>>'{clocks,PROVIDER_OBSERVATION,earliest}'=
              to_char(p_source AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US')
              || right(held.assertion#>>'{clocks,PROVIDER_OBSERVATION,earliest}',4)
          AND held.assertion#>>'{clocks,PROVIDER_OBSERVATION,earliest}' ~ '[5-9][0-9]{2}Z$')) THEN
      IF held.assertion=p_assertion THEN RETURN 'DUPLICATE'; END IF;
      candidate=p_assertion;
      -- Only the authenticated native observation has a delivery-dependent session role.
      -- Both assertions must prove the same instrument, window, basis, clocks and source edition.
      IF access.family='MBDC' AND access.namespace='LIVE' AND access.category='MARKET'
          AND access.route='STREAM' AND access.schema_version='fixture-global-market-v2'
          AND held.assertion#>>'{source,qualification}'='mbdc-native-market'
          AND held.assertion#>>'{value,basis}'='OBSERVATION'
          AND held.assertion->>'role' IN ('CURRENT_MARKET','OVERNIGHT')
          AND p_assertion->>'role' IN ('CURRENT_MARKET','OVERNIGHT') THEN
        candidate=jsonb_set(candidate,'{role}',held.assertion->'role');
        -- Old packet witnesses can prove equivalence only if the full digest still matches.
        IF held.assertion->>'reason' ~ '^mbdc-tick-v1:[0-9a-f]{64}$'
            AND candidate->>'reason'=replace(held.assertion->>'reason','mbdc-tick-v1:','mbdc-tick-v2:') THEN
          candidate=jsonb_set(candidate,'{reason}',held.assertion->'reason');
        END IF;
        IF held.assertion=candidate THEN RETURN 'DUPLICATE'; END IF;
      END IF;
      -- JournalRow stores BigDecimal as text. Match Observation.canonicalValue
      -- without changing the original scale or comparing floating-point values.
      IF access.category IN ('MARKET','ECONOMIC','DELAYED_REPORT')
          AND jsonb_typeof(held.assertion#>'{value,value}')='string'
          AND jsonb_typeof(candidate#>'{value,value}')='string'
          AND held.assertion#>>'{value,value}' ~ decimal_pattern
          AND candidate#>>'{value,value}' ~ decimal_pattern
          AND (held.assertion#-'{value,value}')=(candidate#-'{value,value}') THEN
        IF (held.assertion#>>'{value,value}')::numeric=(candidate#>>'{value,value}')::numeric THEN
          RETURN 'DUPLICATE';
        END IF;
      END IF;
    END IF;
    INSERT INTO normalized_conflict VALUES(p_stream,p_revision) ON CONFLICT DO NOTHING;
    RETURN 'CONFLICT';
  END IF;
  -- Retransmissions were resolved above. A new branch cannot reinstate a withdrawn subject.
  IF EXISTS(SELECT 1 FROM normalized_evidence WHERE stream_id=p_stream AND subject=p_subject AND action='WITHDRAWAL')
      THEN RETURN 'INCOMPATIBLE'; END IF;
  deadline=LEAST(access.ends_at,instant+make_interval(secs=>access.retention_seconds));
  IF p_predecessor IS NOT NULL THEN
    SELECT * INTO held FROM normalized_evidence WHERE stream_id=p_stream AND revision=p_predecessor AND subject=p_subject
      AND action NOT IN ('WITHDRAWAL','REPRINT') AND expires_at>instant AND permission_edition=access.edition;
    IF NOT FOUND THEN RETURN 'INCOMPATIBLE'; END IF;
    IF EXISTS(SELECT 1 FROM normalized_floor WHERE stream_id=p_stream AND source_through>=held.source_at)
        THEN RETURN 'REPLAY'; END IF;
    deadline=LEAST(deadline,held.expires_at,held.admitted_at+make_interval(secs=>access.retention_seconds));
    IF deadline<=instant THEN RETURN 'REPLAY'; END IF;
  END IF;
  -- V9 still enforces the physical bar index. Classify an ambiguous root or
  -- fork here so a competing edition cannot masquerade as a database outage.
  IF p_action<>'REPRINT' THEN
    SELECT * INTO held FROM normalized_evidence WHERE stream_id=p_stream AND subject=p_subject
      AND predecessor IS NOT DISTINCT FROM p_predecessor AND action<>'REPRINT';
    IF FOUND THEN
      IF held.permission_edition<>access.edition OR held.expires_at<=instant
          OR held.admitted_at+make_interval(secs=>access.retention_seconds)<=instant THEN RETURN 'REPLAY'; END IF;
      INSERT INTO normalized_conflict VALUES(p_stream,held.revision) ON CONFLICT DO NOTHING;
      RETURN 'CONFLICT';
    END IF;
  END IF;
  IF (SELECT count(*) FROM normalized_evidence WHERE stream_id=p_stream AND subject=p_subject)>=64 THEN RETURN 'INCOMPATIBLE'; END IF;
  INSERT INTO normalized_evidence VALUES(p_stream,p_subject,p_revision,p_predecessor,p_action,p_source,instant,
      deadline,p_assertion,p_document,access.edition);
  RETURN 'STORED';
END $$;

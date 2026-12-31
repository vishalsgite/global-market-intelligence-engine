-- Same read contract and grants. Never release an amendment in the commit/witness gap.
CREATE OR REPLACE FUNCTION normalized_history(p_stream uuid,p_key text[],p_subject text,p_cut timestamptz) RETURNS TABLE (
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
      -- Future editions cannot mask an earlier cut while a witness is pending.
      -- Once witnessed, retain the original commit boundary even after xid ageing.
      WHEN COALESCE(w.committed_at,pg_xact_commit_timestamp(e.xmin))>=p_cut THEN 'LATER'
      -- A committed amendment already disputes its parent. Preserve that gap on
      -- replay until the amendment itself was durably visible before the cut.
      WHEN v.visible IS NULL OR (e.action<>'ORIGINAL' AND v.visible>=p_cut) THEN 'UNRESOLVED'
      WHEN v.visible>=p_cut THEN 'LATER'
      WHEN c.revision IS NOT NULL AND COALESCE(pg_xact_commit_timestamp(c.xmin),'-infinity'::timestamptz)<p_cut THEN 'CONFLICT'
      ELSE 'VISIBLE' END AS state) q
    WHERE a.id=p_stream AND a.read_normalized AND p_cut<=clock_timestamp()
      AND p_key=ARRAY[a.family,a.provider,a.dataset,a.route,a.category,a.schema_version,a.entitlement_ref,a.namespace]::text[]
    ORDER BY e.admitted_at,e.revision LIMIT 65
$$;

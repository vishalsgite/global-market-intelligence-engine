CREATE OR REPLACE FUNCTION quote_at(p_route uuid,p_cut timestamptz) RETURNS TABLE (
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
        -- An independent new sample does not supersede anything before its witness.
        -- A committed amendment, however, must mask the affected predecessor throughout
        -- the unresolved interval, even on replay after the witness transaction commits.
        AND CASE WHEN pg_xact_commit_timestamp(x.xmin) IS NULL THEN x.accepted_at < p_cut
                 WHEN x.action='ORIGINAL' THEN x.visible_at IS NOT NULL
                   AND GREATEST(x.visible_at,pg_xact_commit_timestamp(x.xmin)) < p_cut
                 ELSE COALESCE(x.committed_at,pg_xact_commit_timestamp(x.xmin)) < p_cut END
        AND NOT EXISTS(SELECT 1 FROM replay_floor f WHERE f.route_id=p.id AND f.through_at>=x.source_at)
        ORDER BY x.source_at DESC,x.sequence DESC LIMIT 1
    ) e ON true
    LEFT JOIN conflicting_edition conflict ON conflict.revision_id=e.revision_id
      AND COALESCE(pg_xact_commit_timestamp(conflict.xmin),'-infinity'::timestamptz)<p_cut
    WHERE p.id=p_route AND p.process AND p.retain_normalized AND p.read_normalized AND p.retain_replay_floor
      AND e.confirmed_visibility < p_cut AND e.expires_at>clock_timestamp()
      AND e.accepted_at+make_interval(secs=>p.retention_seconds)>clock_timestamp() AND p_cut<=clock_timestamp()
$$;

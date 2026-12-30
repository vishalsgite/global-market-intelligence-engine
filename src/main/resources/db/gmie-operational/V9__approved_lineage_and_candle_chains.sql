-- The v7 authorization, value masking and cutoff remain authoritative.
-- Expose only opaque identifiers for the same admitted subject. Never recover a deleted parent.
CREATE FUNCTION intelligence_quote_lineage_v1(p_plan uuid,p_edition uuid,p_audience text,p_digest text,p_cut timestamptz,p_horizon integer)
RETURNS TABLE (recipient text,policy text,plan_expiry timestamptz,cell text,state text,revision text,predecessor text,
    amount numeric,unit text,basis text,source_at timestamptz,generated_at timestamptz,received_at timestamptz,
    committed_at timestamptz,visible_at timestamptz,expires_at timestamptz,opens_at timestamptz,closes_at timestamptz,
    fresh_seconds integer,calendar text,definition text,disclose_value boolean,
    subject_id text,parent_revision text)
LANGUAGE sql SECURITY DEFINER SET search_path=pg_catalog,gmie_operational,pg_temp AS $$
    SELECT v.*,child.logical_id,parent.revision_id
    FROM intelligence_quote_view(p_plan,p_edition,p_audience,p_digest,p_cut,p_horizon) v
    LEFT JOIN evidence child ON child.revision_id=v.revision
    LEFT JOIN permissions_now rights ON rights.id=child.route_id
    LEFT JOIN evidence parent ON parent.route_id=child.route_id AND parent.source_at=child.source_at
        AND parent.logical_id=child.logical_id AND parent.edition=child.predecessor
        AND parent.accepted_at+make_interval(secs=>rights.retention_seconds)>clock_timestamp()
        AND parent.sequence+1=child.sequence AND parent.expires_at>clock_timestamp()
        AND parent.visible_at IS NOT NULL AND pg_xact_commit_timestamp(parent.xmin)<p_cut
        AND parent.visible_at<p_cut
    ORDER BY v.cell
$$;
REVOKE ALL ON FUNCTION intelligence_quote_lineage_v1(uuid,uuid,text,text,timestamptz,integer) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION intelligence_quote_lineage_v1(uuid,uuid,text,text,timestamptz,integer) TO gmie_ops_runtime;

-- One normalized original per bucket and at most one successor per parent, even across subscriptions.
-- Older rows lack a full normalized bar witness and cannot establish a new correction chain.
CREATE UNIQUE INDEX mbdc_single_bar_successor ON normalized_evidence(stream_id,subject,predecessor)
    NULLS NOT DISTINCT WHERE document->>'reason' LIKE 'mbdc-bar-v1:%';

-- PostgreSQL 16. Run once as the provisioning owner after creating the protected
-- installation marker, before first migration or on the verified live V17 source.
-- Never seed a restored installation. See the runbook for independent pinning.
BEGIN;
SET LOCAL search_path=pg_catalog,pg_temp;
CREATE UNLOGGED TABLE public.gmie_continuity (
    singleton boolean PRIMARY KEY CHECK(singleton),
    installation uuid NOT NULL,
    environment text NOT NULL,
    system_id bigint NOT NULL,
    database_oid oid NOT NULL,
    schema_oid oid NOT NULL,
    ledger_oid oid
);
CREATE UNLOGGED TABLE public.gmie_candidate (
    singleton boolean PRIMARY KEY CHECK(singleton),
    challenge uuid NOT NULL UNIQUE
);
CREATE TABLE public.gmie_retirement (
    installation uuid PRIMARY KEY,
    retired_at timestamptz NOT NULL,
    successor uuid NOT NULL UNIQUE,
    manifest text NOT NULL,
    timeline integer NOT NULL
);
REVOKE ALL ON public.gmie_continuity,public.gmie_retirement,public.gmie_candidate FROM PUBLIC;
-- A crash also clears this interlock. A cold file-system clone might copy it.
-- This never replaces external writer isolation or the deployment's pinned UUID.
CREATE FUNCTION public.gmie_recovery_state() RETURNS text
LANGUAGE sql STABLE SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
    SELECT CASE
      WHEN pg_is_in_recovery() THEN 'RECOVERING'
      WHEN NOT EXISTS(SELECT FROM public.gmie_continuity) THEN 'QUARANTINED'
      WHEN NOT EXISTS(
        SELECT FROM public.gmie_continuity a JOIN public.gmie_operational_installation g
          USING(installation,environment)
        WHERE a.system_id=(SELECT system_identifier FROM pg_control_system())
          AND a.database_oid=(SELECT oid FROM pg_database WHERE datname=current_database())
          AND a.schema_oid=to_regnamespace('gmie_operational')
          AND ((a.ledger_oid IS NULL AND to_regclass('gmie_operational.mbdc_pending_witness') IS NULL)
               OR a.ledger_oid=to_regclass('gmie_operational.normalized_evidence'))
          AND NOT EXISTS(SELECT FROM public.gmie_retirement WHERE installation=g.installation))
        THEN 'IDENTITY_CHANGED'
      ELSE 'ACTIVE' END
$$;
REVOKE ALL ON FUNCTION public.gmie_recovery_state() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.gmie_recovery_state() TO gmie_ops_runtime,gmie_ops_janitor,gmie_ops_migrator;
-- One-time binding on V18 migration. Recreating the application schema or
-- installing a schema-only logical dump must not inherit this binding.
CREATE FUNCTION public.gmie_bind_ledger() RETURNS void
LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog,pg_temp AS $$
BEGIN
    UPDATE public.gmie_continuity SET ledger_oid='gmie_operational.normalized_evidence'::regclass
      WHERE ledger_oid IS NULL AND public.gmie_recovery_state()='ACTIVE';
    IF NOT FOUND THEN RAISE EXCEPTION 'Missing or already bound installation'; END IF;
END $$;
REVOKE ALL ON FUNCTION public.gmie_bind_ledger() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.gmie_bind_ledger() TO gmie_ops_migrator;
DO $$
DECLARE pin text[]; current_pin text[];
BEGIN
    IF current_database()<>'gmie_operational' OR (SELECT count(*) FROM public.gmie_operational_installation)<>1
       OR pg_is_in_recovery() OR EXISTS(SELECT FROM pg_prepared_xacts WHERE database=current_database()) THEN
        RAISE EXCEPTION 'Isolated installation required';
    END IF;
    IF EXISTS(SELECT FROM pg_class WHERE relnamespace='gmie_operational'::regnamespace) THEN
        -- Adoption is only for a drained, externally verified original V17
        -- primary. Pin provenance is a deployment responsibility.
        pin:=string_to_array(current_setting('gmie.v17_anchor',true),':');
        SELECT ARRAY[g.installation::text,g.environment,c.system_identifier::text,d.oid::text,
                     'gmie_operational.normalized_evidence'::regclass::oid::text,k.timeline_id::text]
          INTO STRICT current_pin FROM public.gmie_operational_installation g,pg_control_system() c,
               pg_control_checkpoint() k,pg_database d WHERE d.datname=current_database();
        IF cardinality(pin) IS DISTINCT FROM 7 OR pin[1:6] IS DISTINCT FROM current_pin
           OR pin[7]::pg_lsn>pg_current_wal_insert_lsn()
           OR current_setting('track_commit_timestamp')<>'on'
           OR EXISTS(SELECT FROM pg_stat_activity WHERE datname=current_database()
                       AND backend_type='client backend' AND pid<>pg_backend_pid())
           OR (SELECT max(version::integer) FROM gmie_operational.flyway_schema_history WHERE success)
                IS DISTINCT FROM 17 THEN
            RAISE EXCEPTION 'Unverified legacy installation';
        END IF;
    END IF;
    INSERT INTO public.gmie_continuity
      SELECT true,installation,environment,(SELECT system_identifier FROM pg_control_system()),
             (SELECT oid FROM pg_database WHERE datname=current_database()),'gmie_operational'::regnamespace,NULL
      FROM public.gmie_operational_installation;
END $$;
COMMIT;

-- Worker-owned supplemental schema. Public service tables are defined by V1.
CREATE SCHEMA paceon_worker;

-- Trusted supplemental inputs. The service does not yet persist these fields.
-- Example: {"tz_offset_min":540,
--           "effort_start_s":{"123":600},"prescriptions":{"456":{...full model Prescription...}}}
CREATE TABLE paceon_worker.analysis_inputs (
    user_id integer PRIMARY KEY REFERENCES public.users(id) ON DELETE CASCADE,
    context_json jsonb NOT NULL CHECK (jsonb_typeof(context_json) = 'object'),
    updated_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE paceon_worker.analysis_checkpoints (
    user_id integer PRIMARY KEY REFERENCES public.users(id) ON DELETE CASCADE,
    input_fingerprint varchar(64),
    output_json jsonb,
    last_status varchar(80) NOT NULL,
    checked_at timestamptz NOT NULL DEFAULT now()
);

-- Committed together with run_results + runner_state_current + session status.
-- Delivery is at-least-once; event_id stays fixed on a retry.
CREATE TABLE paceon_worker.report_outbox (
    event_id uuid PRIMARY KEY,
    user_id integer NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    run_session_id bigint NOT NULL REFERENCES public.run_sessions(id) ON DELETE CASCADE,
    payload jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    sent_at timestamptz,
    cancelled_at timestamptz
);
CREATE INDEX worker_report_outbox_pending
    ON paceon_worker.report_outbox(created_at) WHERE sent_at IS NULL AND cancelled_at IS NULL;

-- The API calls this in the SAME transaction that inserts its prescription.
-- No public table is altered. The exact model plan is immutable for an ID.
-- SECURITY INVOKER: applying this script does not grant new permissions.
CREATE OR REPLACE FUNCTION paceon_worker.register_prescription_context(
    p_user_id integer, p_prescription_id bigint, p_created_at timestamptz, p_model_context jsonb
) RETURNS void LANGUAGE plpgsql SET search_path = pg_catalog AS $function$
DECLARE
    bound jsonb;
    existing jsonb;
    context jsonb;
BEGIN
    IF p_user_id IS NULL OR p_user_id < 1 OR p_prescription_id IS NULL OR p_prescription_id < 1
       OR p_created_at IS NULL OR p_model_context IS NULL OR jsonb_typeof(p_model_context) <> 'object'
       OR (p_model_context->>'user_id') IS DISTINCT FROM p_user_id::text
       OR jsonb_typeof(p_model_context->'segments') IS DISTINCT FROM 'array'
       OR jsonb_typeof(p_model_context->'state_snapshot') IS DISTINCT FROM 'object'
       OR NOT (p_model_context ?& ARRAY['requested_zone','zone','available_min','total_min','dist_km',
              'avg_pace_sec_km','capped','flags','confidence','algo_version','config_hash']) THEN
        RAISE EXCEPTION 'Invalid model prescription context' USING ERRCODE='22023';
    END IF;
    PERFORM 1 FROM public.users WHERE id=p_user_id AND is_active AND consent_granted FOR KEY SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'User unavailable' USING ERRCODE='22023';
    END IF;
    PERFORM 1 FROM public.prescriptions WHERE id=p_prescription_id AND user_id=p_user_id FOR KEY SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Prescription ownership differs' USING ERRCODE='22023';
    END IF;
    bound := p_model_context || jsonb_build_object('prescription_id',p_prescription_id::text,
        'created_at',to_char(p_created_at AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'));
    INSERT INTO paceon_worker.analysis_inputs(user_id,context_json)
        VALUES(p_user_id,'{}'::jsonb) ON CONFLICT(user_id) DO NOTHING;
    SELECT context_json INTO context FROM paceon_worker.analysis_inputs WHERE user_id=p_user_id FOR UPDATE;
    IF context ? 'prescriptions' AND jsonb_typeof(context->'prescriptions') <> 'object' THEN
        RAISE EXCEPTION 'Invalid prescription registry' USING ERRCODE='22023';
    END IF;
    existing := context->'prescriptions'->p_prescription_id::text;
    IF existing IS NOT NULL AND existing IS DISTINCT FROM bound THEN
        RAISE EXCEPTION 'Prescription context is immutable' USING ERRCODE='23505';
    END IF;
    UPDATE paceon_worker.analysis_inputs SET context_json=context || jsonb_build_object('prescriptions',
        COALESCE(context->'prescriptions','{}'::jsonb) || jsonb_build_object(p_prescription_id::text,bound)),
        updated_at=now() WHERE user_id=p_user_id;
END
$function$;
REVOKE ALL ON FUNCTION paceon_worker.register_prescription_context(integer,bigint,timestamptz,jsonb) FROM PUBLIC;

-- Worker views depend on the schema created by V3 and remain replaceable by checksum.

-- Backend-owned API overlays in-progress/newer sessions from run_sessions.
-- A failed or waiting raw read must not expose an older analysis as current.
CREATE OR REPLACE VIEW paceon_worker.test_analysis AS
SELECT c.user_id, c.output_json->'test_status' AS test_status, c.last_status AS analysis_status,
       c.input_fingerprint, c.checked_at
FROM paceon_worker.analysis_checkpoints c JOIN public.users u ON u.id=c.user_id
WHERE u.is_active AND u.consent_granted AND c.input_fingerprint IS NOT NULL
  AND c.last_status=c.output_json->>'state_status'
  AND jsonb_typeof(c.output_json->'test_status')='object';

-- Include ineligible rows so consumers can replace/reverse old contributions.
-- Values are absolute snapshots, never increments to add on every event.
CREATE OR REPLACE VIEW paceon_worker.ranking_inputs AS
SELECT s.user_id, s.id AS run_session_id, s.run_uuid AS run_id,
       r.report_json->'ranking' AS ranking, r.report_json->'provenance' AS provenance, r.processed_at
FROM public.run_sessions s JOIN public.run_results r ON r.run_session_id=s.id
JOIN public.users u ON u.id=s.user_id
WHERE s.status='COMPLETED' AND u.is_active AND u.consent_granted
  AND r.report_json->'ranking'->>'schema_version'='1';

-- Current computed scores only: week seals, frozen tier assignments, public
-- ranking order, deletion/fraud overrides and badge awards remain backend-owned.
CREATE OR REPLACE VIEW paceon_worker.weekly_ranking_scores AS
SELECT user_id, (ranking->>'week_start')::timestamptz AS week_start,
       (ranking->>'week_end')::timestamptz AS week_end,
       sum((ranking->>'distance_m')::bigint)::bigint AS distance_m,
       max((ranking->>'ended_at')::timestamptz) AS distance_reached_at,
       min((ranking->>'best_1km_pace_s')::integer) AS best_1km_pace_s,
       (array_agg((ranking->>'best_1km_ended_at')::timestamptz ORDER BY
            (ranking->>'best_1km_pace_s')::integer, (ranking->>'best_1km_ended_at')::timestamptz,run_id)
         FILTER (WHERE ranking->>'best_1km_pace_s' IS NOT NULL))[1] AS best_1km_ended_at
FROM paceon_worker.ranking_inputs
WHERE ranking->>'eligible'='true'
GROUP BY user_id, (ranking->>'week_start')::timestamptz, (ranking->>'week_end')::timestamptz;

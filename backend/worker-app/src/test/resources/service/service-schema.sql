-- Synthetic test database only. Mirrors existing service columns without loading api-app.
CREATE TABLE IF NOT EXISTS public.users (
 id integer PRIMARY KEY, birth_year smallint, height_cm numeric(4,1), weight_kg numeric(4,1),
 profile_completed boolean NOT NULL, consent_granted boolean NOT NULL, is_active boolean NOT NULL,
 created_at timestamptz NOT NULL, consent_updated_at timestamptz
);
CREATE TABLE IF NOT EXISTS public.run_sessions (
 id bigint PRIMARY KEY, run_uuid uuid NOT NULL UNIQUE, user_id integer NOT NULL REFERENCES users(id),
 run_type varchar(32) NOT NULL, status varchar(32) NOT NULL CHECK(status IN ('CREATED','RUNNING','PAUSED','ENDED','PROCESSING','COMPLETED','FAILED')),
 prescription_id bigint, rpe_cr10 smallint, started_at timestamptz, ended_at timestamptz,
 expected_sample_count integer, last_sequence bigint, stream_end_received_at timestamptz
);
CREATE TABLE IF NOT EXISTS public.prescriptions (
 id bigint PRIMARY KEY, user_id integer NOT NULL REFERENCES users(id)
);
CREATE TABLE IF NOT EXISTS public.run_chunks (
 run_session_id bigint REFERENCES run_sessions(id), batch_id uuid, seq_from bigint, seq_to bigint,
 body bytea, body_hash varchar(64), PRIMARY KEY(run_session_id,batch_id)
);
CREATE TABLE IF NOT EXISTS public.phone_events (
 id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, run_session_id bigint REFERENCES run_sessions(id),
 occurred_at_ms bigint, event_type varchar(40), segment_no smallint
);
CREATE TABLE IF NOT EXISTS public.run_results (
 run_session_id bigint PRIMARY KEY REFERENCES run_sessions(id), distance_m numeric(10,2) NOT NULL,
 elapsed_s integer NOT NULL, duration_s integer NOT NULL, avg_pace_sec_per_km integer, avg_hr_bpm smallint,
 best_1km_pace integer,
 report_json jsonb NOT NULL, processed_at timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS public.rankings (
 user_id integer PRIMARY KEY REFERENCES users(id), week_start date NOT NULL,
 tier smallint NOT NULL, distance_m bigint NOT NULL, best_1km_pace integer,
 updated_at timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS public.badges (
 badge_code varchar(60) PRIMARY KEY, category varchar(30) NOT NULL, name varchar(50) NOT NULL,
 description varchar(255) NOT NULL, criteria_type varchar(40) NOT NULL, criteria_params jsonb NOT NULL
);
CREATE TABLE IF NOT EXISTS public.user_badges (
 user_id integer NOT NULL REFERENCES users(id), badge_code varchar(60) NOT NULL REFERENCES badges(badge_code),
 run_session_id bigint NULL, current_value bigint NOT NULL, earned_at timestamptz NULL,
 PRIMARY KEY(user_id,badge_code)
);
CREATE TABLE IF NOT EXISTS public.runner_state_current (
 user_id integer PRIMARY KEY REFERENCES users(id), state_json jsonb NOT NULL, updated_at timestamptz NOT NULL
);

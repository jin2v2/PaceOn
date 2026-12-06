-- PaceOn 러닝 데이터 저장 스키마 (저장 설계 v0.3 §2, PostgreSQL)
-- 컬럼 이름·정밀도는 src/running_model/records.py 의 Row 클래스와 1:1 이다 (tests/test_records.py 가 대조).
-- 규칙(§7): A층은 INSERT만, B·C층은 (run_id, algo_version) 또는 (user_id, as_of) 멱등 upsert, 원문 시계열은 RDB 밖.
--
-- 파티셔닝 메모: 설계 문서는 runs 를 started_at 월 파티션으로 두라고 하지만, PostgreSQL 은 파티션 테이블의
-- PK 에 파티션 키가 포함되어야 하므로 `run_id` 단일 PK 와 다른 테이블의 FK(run_id) 를 유지하려면 파티션을 걸 수 없다.
-- 파티션이 필요해지면 PK 를 (run_id, started_at) 으로 바꾸고 FK 를 run_id 단일 참조에서 풀어야 한다 → 백엔드 결정 사항(§9-5).

-- ---------------------------------------------------------------- 2.9 운영 (다른 테이블이 참조)
create table model_versions (
  algo_version text primary key,
  config_hash text not null,
  config_json jsonb not null,
  active_from timestamptz,
  notes text
);

-- ---------------------------------------------------------------- 2.1 사용자·설문 (A층)
create table users (
  user_id uuid primary key,
  created_at timestamptz not null default now(),
  tz_offset_min smallint not null default 0,
  status text not null default 'active' check (status in ('active', 'deleted_pending', 'deleted'))
);

create table user_profile_history (
  profile_id uuid primary key,
  user_id uuid not null references users(user_id),
  birth_year smallint not null,
  height_cm numeric(4,1) not null,
  weight_kg numeric(4,1) not null,
  sex text,
  valid_from timestamptz not null default now()
);
create index on user_profile_history (user_id, valid_from desc);

create table consents (
  consent_id uuid primary key,
  user_id uuid not null references users(user_id),
  kind text not null check (kind in ('location', 'heart_rate', 'analytics')),
  granted boolean not null,
  at timestamptz not null default now()
);
create index on consents (user_id, at desc);

-- ---------------------------------------------------------------- 2.3 처방 (A층, 생성 후 불변)
create table prescriptions (
  prescription_id uuid primary key,
  user_id uuid not null references users(user_id),
  zone text not null check (zone in ('Z1', 'Z2', 'Z3', 'Z4', 'Z5')),
  available_min smallint not null,
  built_zone text not null check (built_zone in ('Z1', 'Z2', 'Z3', 'Z4', 'Z5')),
  total_min numeric(5,1) not null,
  dist_km numeric(5,2) not null,
  capped boolean not null,
  flags text[] not null default '{}',
  state_snapshot jsonb not null,
  algo_version text not null references model_versions(algo_version),
  config_hash text not null,
  created_at timestamptz not null default now(),
  started boolean not null default false
);
create index on prescriptions (user_id, created_at desc);

create table prescription_segments (
  prescription_id uuid not null references prescriptions(prescription_id),
  segment_idx smallint not null,
  label text not null check (label in ('WU', 'E', 'M', 'T', 'I', 'jog', 'CD')),
  minutes numeric(5,2) not null,
  pace_sec_km smallint not null,
  pct_vdot numeric(4,3) not null,
  hr_bpm smallint,
  primary key (prescription_id, segment_idx)
);

-- ---------------------------------------------------------------- 2.2 러닝 세션 (A층)
create table runs (
  run_id uuid primary key,
  user_id uuid not null references users(user_id),
  kind text not null check (kind in ('test_easy20', 'test_6min', 'test_12min', 'daily', 'retest_12min')),
  prescription_id uuid references prescriptions(prescription_id),
  device_model text,
  hr_sensor text check (hr_sensor in ('wrist', 'chest', 'none')),
  distance_source text check (distance_source in ('gps', 'steps', 'manual')),
  started_at timestamptz not null,
  ended_at timestamptz,
  effort_start_ms bigint,                                                        -- v0.3: 6분·12분 테스트 타이머 시작(epoch ms). 폰이 GPS 잠금 뒤 시작한 시각. NULL = 첫 ACTIVE
  ended_reason text check (ended_reason in ('phone_ended', 'timeout')),          -- v0.3: run.ended 의 reason 보존 (session_truncated 해석용)
  rpe_cr10 smallint check (rpe_cr10 between 0 and 10),
  rpe_at timestamptz,
  raw_uri text,
  ingest_status text not null default 'streaming' check (ingest_status in ('streaming', 'ended', 'processed', 'failed')),
  created_at timestamptz not null default now()
);
create index on runs (user_id, started_at desc);
create index on runs (kind);

create table phone_events (
  event_id bigserial primary key,
  run_id uuid not null references runs(run_id),
  t_ms bigint not null,
  type text not null check (type in ('segment_start', 'segment_end', 'user_skip_segment', 'user_end_early', 'app_background', 'app_foreground')),
  segment_idx smallint,
  payload jsonb
);
create index on phone_events (run_id, t_ms);

-- ---------------------------------------------------------------- 2.4 테스트 (A층 메타)
create table test_sessions (
  test_session_id uuid primary key,
  user_id uuid not null references users(user_id),
  kind text not null check (kind in ('initial', 'retest')),
  run_easy20_id uuid references runs(run_id),
  run_6min_id uuid references runs(run_id),
  run_12min_id uuid references runs(run_id),
  status text not null default 'in_progress' check (status in ('in_progress', 'complete', 'invalid')),
  completed_at timestamptz
);
create index on test_sessions (user_id);

-- ---------------------------------------------------------------- 2.5 사후 처리 결과 (B층) — (run_id, algo_version) 멱등 upsert
create table run_records (
  run_id uuid not null references runs(run_id),
  algo_version text not null references model_versions(algo_version),
  session_start_ms bigint,
  session_end_ms bigint,
  elapsed_s integer not null,
  duration_s integer not null,
  distance_m numeric(8,1) not null,
  avg_pace_sec_km smallint,
  avg_hr smallint,
  max_hr smallint,
  pre_run_hr smallint,
  pause_count_user smallint not null default 0,
  pause_count_auto smallint not null default 0,
  pause_total_s integer not null default 0,
  hr_quality text not null check (hr_quality in ('ok', 'low', 'none')),
  gps_quality text not null check (gps_quality in ('ok', 'low')),
  flags text[] not null default '{}',
  processed_at timestamptz not null default now(),
  primary key (run_id, algo_version)
);

create table run_segments_actual (
  run_id uuid not null references runs(run_id),
  algo_version text not null references model_versions(algo_version),
  segment_idx smallint not null,
  label text not null,
  planned_min numeric(5,2) not null,
  actual_min numeric(5,2) not null,
  planned_pace_sec_km smallint not null,
  actual_pace_sec_km smallint,
  pace_dev numeric(5,4),
  completion numeric(4,3) not null,
  avg_hr smallint,
  user_pauses smallint not null default 0,
  passed boolean,
  alignment text not null check (alignment in ('events', 'planned')),
  primary key (run_id, algo_version, segment_idx)
);

create table run_compliance (
  run_id uuid not null references runs(run_id),
  algo_version text not null references model_versions(algo_version),
  score numeric(5,1) not null,
  label text not null check (label in ('계획대로', '대체로', '벗어남', '미완료')),
  main_completion numeric(4,3) not null,
  direction_tags text[] not null default '{}',
  alignment text not null check (alignment in ('events', 'planned')),
  rpe_used smallint,
  processed_at timestamptz not null default now(),
  primary key (run_id, algo_version)
);
create index on run_compliance (label);

create table run_condition (
  run_id uuid not null references runs(run_id),
  algo_version text not null references model_versions(algo_version),
  hr_cost_ratio numeric(5,3),
  decoupling_pct numeric(5,2),
  label text check (label in ('낮음', '평소 수준', '조금 높음', '높음')),
  excluded_from_vdot boolean not null default false,
  reason text,
  primary key (run_id, algo_version)
);
create index on run_condition (label);

create table run_metrics (
  run_id uuid not null references runs(run_id),
  algo_version text not null references model_versions(algo_version),
  srpe_load numeric(7,1),
  trimp_edwards numeric(7,1),
  vdot_passive numeric(4,1),
  vdot_method text check (vdot_method in ('hr_ratio', 'staircase')),
  steady_split_count smallint not null default 0,
  primary key (run_id, algo_version)
);

-- ---------------------------------------------------------------- 2.6 러너 상태 (B층 스냅샷 + C층 현재값)
create table runner_state_snapshots (
  snapshot_id uuid primary key,
  user_id uuid not null references users(user_id),
  as_of timestamptz not null,
  source_run_id uuid references runs(run_id),
  source_kind text not null check (source_kind in ('test_init', 'run_update', 'retest', 'detrain_adjust', 'rebuild')),
  algo_version text not null references model_versions(algo_version),
  config_hash text not null,
  vdot numeric(4,1) not null,
  vdot_band_lo numeric(4,1),
  vdot_band_hi numeric(4,1),
  vdot_calib numeric(4,1),
  hr_vo2_a numeric(8,4),
  hr_vo2_b numeric(8,4),
  hrmax_obs smallint,
  hrmax_pred numeric(5,1),
  cs_mps numeric(5,3),
  d_prime_m numeric(6,1),
  longest_30d_km numeric(5,2) not null,
  weekly_km_prev numeric(6,2),
  weekly_km_cur numeric(6,2),
  comfortable_km numeric(5,2),
  atl numeric(8,2),
  ctl numeric(8,2),
  tier text,
  confidence text not null check (confidence in ('high', 'medium', 'low')),
  flags text[] not null default '{}',
  last_test_at date,
  next_test_due_at date
);
create index on runner_state_snapshots (user_id, as_of desc);
create index on runner_state_snapshots (next_test_due_at);

create table runner_state_current (
  user_id uuid primary key references users(user_id),
  snapshot_id uuid not null references runner_state_snapshots(snapshot_id),
  state_json jsonb not null,
  updated_at timestamptz not null default now()
);

-- ---------------------------------------------------------------- 2.7 리포트 (C층)
create table run_reports (
  run_id uuid primary key references runs(run_id),
  algo_version text not null,
  report_json jsonb not null,
  ready_at timestamptz not null default now()
);

create table report_interactions (
  id bigserial primary key,
  run_id uuid not null references runs(run_id),
  user_id uuid not null references users(user_id),
  block text not null check (block in ('verdict', 'segments', 'condition', 'level', 'next')),
  action text not null check (action in ('view', 'expand', 'dismiss')),
  at timestamptz not null default now()
);
create index on report_interactions (run_id);

-- ---------------------------------------------------------------- 2.8 통계 (B층 집계)
create table user_stats_weekly (
  user_id uuid not null references users(user_id),
  week_start date not null,
  algo_version text not null,
  sessions smallint not null default 0,
  distance_km numeric(6,2) not null default 0,
  duration_min integer not null default 0,
  zone_time_share jsonb not null default '{}',
  compliance_rate numeric(4,3),
  compliance_counts jsonb not null default '{}',
  condition_counts jsonb not null default '{}',
  vdot_week_end numeric(4,1),
  vdot_delta numeric(4,1),
  pace_at_easy_hr_sec_km smallint,
  longest_30d_km_week_end numeric(5,2) not null default 0,
  retest_in_week boolean not null default false,
  srpe_load_sum numeric(8,1) not null default 0,
  primary key (user_id, week_start)
);

-- ---------------------------------------------------------------- 2.9 재처리 (운영)
create table reprocess_jobs (
  job_id uuid primary key,
  scope text not null check (scope in ('run', 'user', 'all')),
  target_id uuid,
  reason text not null check (reason in ('rpe_arrived', 'late_chunk', 'algo_change', 'manual')),
  algo_version text not null references model_versions(algo_version),
  status text not null default 'queued' check (status in ('queued', 'running', 'done', 'failed')),
  requested_at timestamptz not null default now(),
  finished_at timestamptz
);
create index on reprocess_jobs (status, requested_at);

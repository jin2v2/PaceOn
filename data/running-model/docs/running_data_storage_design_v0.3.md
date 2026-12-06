# 러닝 앱 데이터 저장 설계도면 v0.3 — ERD 설계용

> 2026-09-10. 백엔드(Kotlin/Spring) 설계자가 ERD를 그릴 수 있도록, 모델 스펙 v0.2(`running_model_spec_v0.2.md`)가 요구하는 데이터의 **저장 위치 · 엔터티 · 필드 · 키 · 규칙**을 정리한 문서. 모델 계산 자체는 다루지 않는다(스펙 참조). 테이블·컬럼 이름은 제안이며 백엔드 컨벤션에 맞춰 바꿔도 된다. 단 **§7의 규칙(불변·버전·멱등 키)**은 이름보다 중요하다.
>
> **v0.2 변경**: 모든 컬럼에 한글명·용도 추가 · `run_reports.report_json` 골격 명시 · `report_interactions`, `user_stats_weekly` 엔터티 추가(§2.7, §2.8) · ER 다이어그램 갱신.
>
> **v0.3 (2026-09-11)**: 실기기(갤럭시 워치 SM-R860) 검증과 모델 규칙 변경(S15P21B210-66)을 반영. 테이블·키·관계 **구조 변경 없음**(21개 테이블). `runs`에 `effort_start_ms`, `ended_reason` 추가 · `runs.distance_source='gps'` = 기기 DISTANCE_TOTAL 원값으로 확정 · `run_records.hr_quality` 정의(유효성 AND 커버리지), `duration_s`·`distance_m`·`session_end_ms`(ENDING 꼬리 포함) 의미 변경 · `run_records.flags` 어휘 추가 · `model_versions.config_json` 키 변경 · §5 관계도를 전체 컬럼 포함으로 갱신 · §10 변경 로그 신설. 모델 코드 위치는 `data/running-model/`.

---

## 0. 전제와 소유 경계

| 항목 | 전제 |
|---|---|
| RDB | PostgreSQL 가정(JSONB·파티셔닝 사용). 백엔드 소유 |
| 객체 저장소 | S3 호환(MinIO/S3) 또는 HDFS. Parquet. **데이터팀 소유** |
| 스트림 | Kafka. 토픽 계약은 §4. 양쪽이 공유 |
| 규모 | 목표 인원 미정 → 보수적으로 **하루 10만 러닝**까지 구조 변경 없이 견디는 것을 기준으로 설계. 1만 러닝/일까지는 단일 Postgres로 충분 |
| 시각 | 모든 시각은 UTC epoch ms(`bigint`) 또는 `timestamptz`. 사용자 시간대는 `tz_offset_min`으로 별도 보관 |
| 식별자 | 외부 노출 ID는 UUID v7(시간 정렬) 권장. `run_id`는 워치의 `sessionId`와 1:1 매핑 |
| 모델 코드 | 계산 층 Python 패키지 `data/running-model/`(구 `ai2/`). 순수 함수·I/O 없음. 이 문서의 B·C층 행은 그 패키지의 `records.py` Row 클래스와 1:1이며 테스트로 대조된다. 호출 주체(워커)는 §9-1 |

**소유 경계 한 줄 요약**: 원본 시계열(A층)은 객체 저장소에 데이터팀이, 파생·표시(B·C층)는 RDB에 백엔드가 소유한다. B·C층을 **쓰는 주체**(사후 처리 워커)는 §9의 결정 사항.

---

## 1. 저장 계층 배치와 용량

### 1.1 세 층과 저장소

| 층 | 무엇 | 저장소 | 쓰기 | 읽기 | 보존 |
|---|---|---|---|---|---|
| **A 원본** | 워치 메시지 원문(1초), 폰 이벤트, 처방 원문, 설문·RPE 원문 | 시계열 → 객체 저장소(Parquet). 나머지 → RDB(불변 테이블) | 한 번, 이후 수정 없음 | 재처리·배치·감사 | 계정 유지 기간 + 정책(심박은 민감정보 → 별도 동의·삭제 흐름) |
| **B 파생** | RunRecord 요약, 세그먼트 계획 vs 실제, 컴플라이언스, 상태 지표, 부하, 러너 상태 스냅샷 | RDB | 재계산 가능. `(대상 id, algo_version)` 멱등 upsert | API, 배치 | 최신 algo_version 유지, 구버전은 배치로 정리 |
| **C 표시** | 사용자용 리포트 JSON, 현재 상태 JSON | RDB(JSONB) | B에서 재생성 | 앱이 읽는 유일한 층 | 최신 1개 + 직전 1개 |
| 스트림 | run.raw, run.ended, run.reprocess, run.report.ready | Kafka | api-app / 워커 | 워커 / 데이터팀 싱크 | 7일(기본) |

**1분 스플릿과 1초 정규 샘플은 RDB에 넣지 않는다.** 스플릿(러닝당 ~30행)은 리포트 JSON 안에 배열로 들어가고, 분석용은 레이크의 Parquet에 있다. 이걸 RDB 테이블로 만들면 하루 10만 러닝에서 300만 행/일이 되어 가장 먼저 병목이 된다.

### 1.2 용량 추정 (러닝 1회 30분 기준)

| 데이터 | 러닝 1회 | 1만 러닝/일 | 10만 러닝/일 |
|---|---|---|---|
| 워치 원문 JSON | 1,800건 × ~300B ≈ 0.55MB | 5.5GB/일 | 55GB/일 |
| 원문 Parquet(압축) | ≈ 60–80KB | 0.7GB/일 | 7GB/일 |
| RDB 행 수 (B+C, 아래 엔터티 합) | ≈ 20행 | 20만 행/일 | 200만 행/일 |
| RDB 용량 (리포트 JSONB 포함) | ≈ 15–25KB | 0.2GB/일 | 2GB/일 |

결론: RDB는 월 단위 파티셔닝(`runs`, `run_*`, `runner_state_snapshots`)만 해두면 10만 러닝/일도 단일 인스턴스 범위. 원문은 반드시 객체 저장소로.

---

## 2. 엔터티 정의 (RDB)

표기: **PK** 기본키, **FK** 외래키, **UQ** 유니크, **IX** 인덱스. 층: A/B/C. `algo_version`은 B·C층 모든 테이블에 있다. **한글명**은 ERD의 논리명(또는 `COMMENT ON COLUMN`)으로 쓰면 된다.

### 2.1 사용자·설문 (A층)

**`users`** — 사용자 계정
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| user_id | 사용자 ID | uuid | PK | 모든 사용자 데이터의 루트 키 |
| created_at | 가입 시각 | timestamptz | | 가입 코호트 분석 기준 |
| tz_offset_min | 시간대 오프셋(분) | smallint | | 주간 집계(월~일)와 "오늘" 경계를 사용자 로컬 기준으로 계산. 예: 서울 540 |
| status | 계정 상태 | text | | `active` / `deleted_pending`(삭제 요청) / `deleted`(물리 삭제 완료). 소프트 삭제 흐름의 기준 |

**`user_profile_history`** — 신체 프로필 이력 (나이·키·몸무게는 바뀌므로 이력형)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| profile_id | 프로필 이력 ID | uuid | PK | |
| user_id | 사용자 ID | uuid | FK users, IX | |
| birth_year | 출생 연도 | smallint | | 나이는 저장하지 않고 계산. HRmax 예측식(208−0.7×나이)에 사용 |
| height_cm | 키(cm) | numeric(4,1) | | BMI 계산 |
| weight_kg | 몸무게(kg) | numeric(4,1) | | BMI 계산, (선택) 칼로리 추정. 변동이 잦아 이력으로 보존 |
| sex | 성별 | text NULL | | **현재 미수집**. Cooper 등급표 표시를 도입할 때 채움 |
| valid_from | 유효 시작 시각 | timestamptz | | 최신 프로필 = `valid_from` 최대 행. 과거 러닝은 당시 프로필로 재계산 가능 |

**`consents`** — 개인정보 동의 이력
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| consent_id | 동의 ID | uuid | PK | |
| user_id | 사용자 ID | uuid | FK, IX | |
| kind | 동의 항목 | text | | `location`(위치) / `heart_rate`(심박, 민감정보) / `analytics`(분석 활용). 심박은 별도 동의 필수 |
| granted | 동의 여부 | boolean | | true 동의, false 철회 |
| at | 동의·철회 시각 | timestamptz | | 철회도 새 행으로 남겨 이력 보존. 최신 행이 현재 상태 |

### 2.2 러닝 세션 (A층 + B층 요약)

**`runs`** — 러닝 1회. 워치 `sessionId`와 1:1
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id | 러닝 ID | uuid | PK | 워치 sessionId와 동일. 모든 러닝 관련 테이블의 조인 키 |
| user_id | 사용자 ID | uuid | FK, IX(user_id, started_at) | 사용자별 러닝 목록 조회 |
| kind | 러닝 종류 | text | IX | `test_easy20` / `test_6min` / `test_12min` / `daily` / `retest_12min`. 테스트와 일반 러닝을 구분해 모듈 A/D 분기 |
| prescription_id | 처방 ID | uuid NULL | FK | daily 러닝이 어느 처방을 따랐는지. 컴플라이언스 판정의 기준 |
| device_model | 기기 모델 | text | | 기기별 오차·품질 분석 |
| hr_sensor | 심박 센서 종류 | text | | `wrist`(손목 광학) / `chest`(흉부 스트랩) / `none`. 심박 신뢰도·허용폭 결정 |
| distance_source | 거리 측정 방식 | text | | `gps` / `steps`(걸음 기반) / `manual`(트레드밀 수동). manual이면 페이스 판정 생략. **v0.3: `gps` = 워치 Health Services `DISTANCE_TOTAL` 원값(GPS+걸음 융합). 위치 궤적·속도 적분으로 재계산하지 않는다** |
| started_at | 운동 시작 시각 | timestamptz | | 어댑터가 정한 첫 `ACTIVE` 시각. 월 파티션 키 |
| ended_at | 운동 종료 시각 | timestamptz NULL | | 첫 `ENDING` 시각. null이면 미종료 또는 스트림 절단 |
| effort_start_ms | 노력 구간 시작(epoch ms) | bigint NULL | | **v0.3 신규.** 6분·12분 테스트에서 최대 노력 타이머를 시작한 시각. 폰이 GPS 잠금 뒤 시작한 시각을 기록. NULL이면 첫 ACTIVE부터 노력 구간. 실기기에서 GPS 잠금 전 100초간 걸음 기반 거리가 쌓이는 것이 확인됨 |
| ended_reason | 종료 사유 | text NULL | | **v0.3 신규.** `phone_ended` / `timeout`. `run.ended` 페이로드의 reason 보존. 실기기가 종료 ENDING을 안 보내는 경우 `session_truncated` 해석에 필요 |
| rpe_cr10 | 체감 강도(RPE) | smallint NULL | | Borg CR10 0~10. 러닝 후 사용자 입력. 늦게 도착 가능 → 재처리 트리거 |
| rpe_at | RPE 입력 시각 | timestamptz NULL | | RPE 지연 분석 |
| raw_uri | 원문 저장 경로 | text | | 객체 저장소의 워치 원문 Parquet 경로. 재처리 시 입력 위치 |
| ingest_status | 수집 상태 | text | | `streaming`(수신 중) / `ended`(종료 보고됨) / `processed`(사후 처리 완료) / `failed` |
| created_at | 생성 시각 | timestamptz | | 폰이 세션을 생성한 시각(서버 기준) |

파티션: `started_at` 월 단위. 삭제는 `users.status`로 소프트 처리 후 배치 물리 삭제.

**`phone_events`** — 폰 앱이 기록한 구간 전환·사용자 행동 (A층, 소량이라 RDB)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| event_id | 이벤트 ID | bigserial | PK | |
| run_id | 러닝 ID | uuid | FK, IX(run_id, t_ms) | |
| t_ms | 발생 시각(epoch ms) | bigint | | 워치와 같은 시간 기준. 세그먼트 경계 정렬의 진실 |
| type | 이벤트 종류 | text | | `segment_start` / `segment_end` / `user_skip_segment` / `user_end_early` / `app_background` / `app_foreground` |
| segment_idx | 구간 번호 | smallint NULL | | segment_* 이벤트가 가리키는 처방 구간 |
| payload | 부가 정보 | jsonb NULL | | 확장용(예: 건너뛴 이유) |

### 2.3 처방 (A층 — 생성 후 불변)

**`prescriptions`** — 데일리 처방 (세션 빌더 출력)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| prescription_id | 처방 ID | uuid | PK | |
| user_id | 사용자 ID | uuid | FK, IX(user_id, created_at) | |
| zone | 선택 존 | text | | 사용자가 고른 Z1~Z5. **개인화 모델의 강도 선호 신호** |
| available_min | 가용 시간(분) | smallint | | 사용자 입력. 시간 패턴 분석 |
| built_zone | 실제 빌드 존 | text | | 규칙에 의해 강등된 존(예: 25분 미만이라 Z2). zone과 다르면 제약이 걸린 것 |
| total_min | 처방 총 시간(분) | numeric(5,1) | | 캡으로 가용 시간보다 짧아질 수 있음 |
| dist_km | 처방 총 거리(km) | numeric(5,2) | | |
| capped | 거리 상한 적용 여부 | boolean | | 30일 최장×1.1 상한에 걸렸는지 |
| flags | 처방 플래그 | text[] | | `session_distance_capped:…`, `time_unfilled:…`, `I_volume_capped:…`, `insufficient_time…` |
| state_snapshot | 생성 시점 러너 상태 | jsonb | | vdot·hrmax·longest_30d·weekly_prev. 처방을 그대로 재현하기 위한 입력 보존 |
| algo_version | 알고리즘 버전 | text | | 어떤 규칙으로 만든 처방인지 |
| config_hash | 설정 해시 | text | | 상수 세트 식별 |
| created_at | 생성 시각 | timestamptz | | |
| started | 실행 여부 | boolean | | 이 처방으로 실제 러닝을 시작했는지. **개인화 모델의 핵심 라벨(이탈)** |

**`prescription_segments`** — 처방 구간 (처방당 3~10행)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| prescription_id | 처방 ID | uuid | PK(복합), FK | |
| segment_idx | 구간 번호 | smallint | PK(복합) | 0부터. 폰 이벤트·실제 구간과 매칭 |
| label | 구간 종류 | text | | WU(워밍업) / E / M / T / I / jog(회복 조깅) / CD(쿨다운) |
| minutes | 계획 시간(분) | numeric(5,2) | | |
| pace_sec_km | 계획 페이스(초/km) | smallint | | 컴플라이언스 판정 기준값 |
| pct_vdot | VDOT 대비 강도(%) | numeric(4,3) | | 0.62 등. 존 강도의 근거 |
| hr_bpm | 목표 심박(bpm) | smallint NULL | | 참고 표시용. hrmax 없으면 null |

### 2.4 테스트 (A층 메타)

**`test_sessions`** — 초기 테스트 3회·재테스트 묶음
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| test_session_id | 테스트 세션 ID | uuid | PK | |
| user_id | 사용자 ID | uuid | FK, IX | |
| kind | 테스트 종류 | text | | `initial`(초기 3회) / `retest`(재테스트 12분 1회) |
| run_easy20_id | 편한 20분 러닝 ID | uuid NULL | FK runs | R1 |
| run_6min_id | 6분 최대 러닝 ID | uuid NULL | FK runs | R2 |
| run_12min_id | 12분 최대 러닝 ID | uuid NULL | FK runs | R3 (재테스트는 이것만) |
| status | 진행 상태 | text | | `in_progress` / `complete`(모듈 A 실행 가능) / `invalid`(재측정 필요). **v0.3**: 6분·12분 노력 구간 미완주(허용 −15초) 또는 구간 내 일시정지면 모델이 `TestInvalidError`를 내므로 워커가 잡아 `invalid`로 쓰고 해당 러닝은 건너뛴다 |
| completed_at | 완료 시각 | timestamptz NULL | | `last_test_at`의 원천 |

### 2.5 사후 처리 결과 (B층) — 전부 `(run_id, algo_version)` 멱등 upsert

**`run_records`** — 러닝 기록 요약 (1초 샘플·1분 스플릿은 레이크)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id | 러닝 ID | uuid | PK(복합), FK | |
| algo_version | 알고리즘 버전 | text | PK(복합) | |
| session_start_ms | 세션 시작(epoch ms) | bigint | | 첫 ACTIVE |
| session_end_ms | 세션 종료(epoch ms) | bigint | | 첫 ENDING 또는 마지막 샘플. **v0.3: ENDING의 거리·시각이 마지막 관측 샘플로 들어가 `duration_s`·`distance_m`에 꼬리 공백(실기기 최대 36초)이 포함된다. 공백 중 거리 증가가 없고 10초 이상이면 자동 일시정지** |
| elapsed_s | 경과 시간(초) | integer | | 벽시계 기준(일시정지 포함). 사용자 표시용 |
| duration_s | 운동 시간(초) | integer | | ACTIVE 합(일시정지 제외). **모델이 쓰는 시간** |
| distance_m | 총 거리(m) | numeric(8,1) | | |
| avg_pace_sec_km | 평균 페이스(초/km) | smallint | | 참고값(구간별 페이스가 주 지표) |
| avg_hr | 평균 심박 | smallint NULL | | 표시용 |
| max_hr | 최고 심박 | smallint NULL | | HRmax 갱신 후보(10초 지속 필터 통과 값) |
| pre_run_hr | 운동 전 심박 | smallint NULL | | PREPARING 구간 중앙값. 컨디션 추세 참고 |
| pause_count_user | 수동 일시정지 횟수 | smallint | | `paused_often` 태그 근거 |
| pause_count_auto | 자동 일시정지 횟수 | smallint | | 신호등 등. 태그에 쓰지 않음 |
| pause_total_s | 일시정지 총 시간(초) | integer | | elapsed − duration |
| hr_quality | 심박 품질 | text | | `ok` / `low` / `none`. low·none이면 심박 기반 갱신·상태 지표 생략. **v0.3: `ok` = 유효성(유효 측정/새 측정 ≥ 80%) AND 커버리지(유효 측정에서 10초 이내인 활동 시간 ≥ 80%). 분모가 전체 샘플이면 실기기(심박 ~3초 갱신, 메시지 초당 3~4개)에서 항상 low가 됨** |
| gps_quality | GPS 품질 | text | | `ok` / `low` |
| flags | 어댑터 플래그 | text[] | | `session_truncated`, `distance_non_monotonic`, `transport_quality_low` 등. **v0.3 추가**: `duplicate_messages_dropped:N`, `time_reversal_reordered`, `trailing_gap:Ns`, `tail_extrapolated`, `end_before_active_ignored` |
| processed_at | 처리 시각 | timestamptz | | 지연(ended → processed) 측정 |

**`run_segments_actual`** — 구간별 계획 vs 실제 (러닝당 3~10행)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id | 러닝 ID | uuid | PK(복합) | |
| algo_version | 알고리즘 버전 | text | PK(복합) | |
| segment_idx | 구간 번호 | smallint | PK(복합) | prescription_segments와 매칭 |
| label | 구간 종류 | text | | |
| planned_min | 계획 시간(분) | numeric(5,2) | | |
| actual_min | 실제 시간(분) | numeric(5,2) | | 활동 시간 기준 |
| planned_pace_sec_km | 계획 페이스 | smallint | | |
| actual_pace_sec_km | 실제 평균 페이스 | smallint NULL | | 경계 거리 보간으로 계산 |
| pace_dev | 페이스 편차 | numeric(5,4) NULL | | (실제−계획)/계획. 양수 = 느림, 음수 = 빠름. **판정의 핵심 값** |
| completion | 완료율 | numeric(4,3) | | 실제/계획 시간, 최대 1.0 |
| avg_hr | 구간 평균 심박 | smallint NULL | | 표시용(판정에 쓰지 않음) |
| user_pauses | 구간 내 수동 정지 수 | smallint | | |
| passed | 통과 여부 | boolean NULL | | 허용폭·완료율 기준. jog 등 판정 대상 아니면 null |
| alignment | 정렬 방식 | text | | `events`(폰 이벤트 경계) / `planned`(계획 시간으로 자름, 신뢰도 낮음) |

**`run_compliance`** — 계획 준수 판정 (러닝당 1행)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id, algo_version | | | PK(복합) | |
| score | 준수 점수 | numeric(5,1) | | 0~100. 본세트 0.7 + WU/CD 0.3 가중 |
| label | 판정 라벨 | text | IX | `계획대로` / `대체로` / `벗어남` / `미완료`. 리포트 헤더 |
| main_completion | 본세트 완료율 | numeric(4,3) | | 미완료 판정(<0.6) 기준 |
| direction_tags | 편차 방향 태그 | text[] | | `too_fast` / `too_slow` / `cut_short` / `paused_often`. 한 줄 이유 문구의 재료 |
| alignment | 정렬 방식 | text | | events / planned |
| rpe_used | 판정 시 사용 RPE | smallint NULL | | null이면 RPE 도착 시 재처리 대상 |

**`run_condition`** — 심박 상태 지표 (판정이 아닌 "그날 상태")
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id, algo_version | | | PK(복합) | |
| hr_cost_ratio | 심박 비용 비율 | numeric(5,3) NULL | | 실제 심박 / 현재 체력 기준 기대 심박. 1.03 = 평소보다 3% 높음 |
| decoupling_pct | 심박 드리프트(%) | numeric(5,2) NULL | | 후반부 효율 하락률. 더위·탈수·피로 신호 |
| label | 상태 라벨 | text NULL | IX | `낮음` / `평소 수준` / `조금 높음` / `높음`. 심박 품질 부족이면 null |
| excluded_from_vdot | 능력치 갱신 제외 여부 | boolean | | label=높음이면 true. 컨디션 나쁜 날을 체력 하락으로 오판하지 않기 위함 |
| reason | 미산출 사유 | text NULL | | `insufficient_steady_hr` 등 |

**`run_metrics`** — 부하·추정 후보값
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id, algo_version | | | PK(복합) | |
| srpe_load | 세션 RPE 부하 | numeric(7,1) NULL | | RPE × 운동 분. 주간 부하·ATL/CTL 입력 |
| trimp_edwards | 심박존 가중 부하 | numeric(7,1) NULL | | 존 체류 시간 × 가중 1~5. 심박 있을 때만 |
| vdot_passive | 패시브 VDOT 추정치 | numeric(4,1) NULL | | 이 러닝에서 추정한 능력치(EMA 반영 전 원값) |
| vdot_method | 추정 방식 | text NULL | | `hr_ratio`(개인 기준선 비율) / `staircase`(계단) / null(갱신 없음) |
| steady_split_count | 유효 스플릿 수 | smallint | | 심박 추정에 쓰인 안정 구간 수. 5 미만이면 갱신 생략 |

### 2.6 러너 상태 (B층 스냅샷 + C층 현재값)

**`runner_state_snapshots`** — 러너 상태 변화 이력 (러닝·테스트·공백 조정마다 1행)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| snapshot_id | 스냅샷 ID | uuid | PK | |
| user_id | 사용자 ID | uuid | FK, IX(user_id, as_of DESC) | 최신 스냅샷·14일 변화량 조회 |
| as_of | 기준 시각 | timestamptz | | |
| source_run_id | 원인 러닝 ID | uuid NULL | FK | 어떤 러닝이 이 상태를 만들었나 |
| source_kind | 생성 원인 | text | | `test_init` / `run_update` / `retest` / `detrain_adjust`(공백 하향) / `rebuild`(전체 재계산) |
| algo_version, config_hash | 알고리즘 버전·설정 해시 | text | | |
| vdot | 운동 능력(VDOT) | numeric(4,1) | | 모든 페이스 계산의 기준값 |
| vdot_band_lo, vdot_band_hi | VDOT 신뢰 구간 | numeric(4,1) | | 표시용 밴드. 갱신마다 좁아짐 |
| vdot_calib | 기준선 시점 VDOT | numeric(4,1) | | 마지막 테스트 때 값. 패시브 비율 계산의 분모 |
| hr_vo2_a, hr_vo2_b | 심박–VO2 기준선(절편·기울기) | numeric(8,4) NULL | | VO2 = a + b×HR. 패시브 VDOT·상태 지표의 개인 기준 |
| hrmax_obs | 실측 최대 심박 | smallint NULL | | 12분 테스트 최고 심박, 이후 갱신. 존 심박 계산 기준 |
| hrmax_pred | 예측 최대 심박 | numeric(5,1) | | 208−0.7×나이. 실측 없을 때 표시용 |
| cs_mps | 임계 속도(m/s) | numeric(5,3) NULL | | 6분·12분 테스트 직선 기울기. 1K~5K 예측·일관성 확인 |
| d_prime_m | 무산소 여유(m) | numeric(6,1) NULL | | 참고용. 처방에 사용 금지(신뢰도 낮음) |
| longest_30d_km | 30일 최장 거리 | numeric(5,2) | | 세션 거리 상한(×1.1)의 기준 |
| weekly_km_prev, weekly_km_cur | 지난주·이번주 거리 | numeric(6,2) | | 주간 증가 플래그, I 총량 상한(8%) 계산 |
| comfortable_km | 편하게 가능한 거리 | numeric(5,2) | | RPE ≤ 4로 완주한 최장 거리 |
| atl, ctl | 급성·만성 부하 | numeric(8,2) NULL | | sRPE EWMA 7일/42일. 서술 지표 |
| tier | 러너 등급 | text | | `beginner` / `intermediate` / `advanced` |
| confidence | 상태 신뢰도 | text | | `high` / `medium` / `low`. 테스트 유효성 플래그 수로 결정 |
| flags | 상태 플래그 | text[] | | `bmi_high`, `passive_drift_gt_2` 등 |
| last_test_at | 마지막 테스트일 | date | | |
| next_test_due_at | 다음 테스트 예정일 | date | IX | 28일 주기. 재테스트 스윕 배치의 조회 키 |

**`runner_state_current`** — 사용자당 1행, 최신 스냅샷 + 앱 표시용 JSON (C층)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| user_id | 사용자 ID | uuid | PK, FK | |
| snapshot_id | 최신 스냅샷 ID | uuid | FK | 스냅샷 테이블에서 복구 가능 |
| state_json | 상태 표시 JSON | jsonb | | 존 표(페이스·심박), 5K/10K 등가 기록, 다음 테스트일 등 앱이 그대로 그리는 완성본 |
| updated_at | 갱신 시각 | timestamptz | | |

### 2.7 리포트 (C층)

**`run_reports`** — 러닝 리포트 (사용자에게 보이는 유일한 러닝 결과)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| run_id | 러닝 ID | uuid | PK, FK | 최신 1개만. 구버전은 `run_reports_history`(선택) |
| algo_version | 알고리즘 버전 | text | | 앱이 "업데이트됨" 표시 판단 |
| report_json | 리포트 JSON | jsonb | | 아래 골격. 앱은 계산 없이 렌더링 |
| ready_at | 생성 시각 | timestamptz | | ended → ready 지연 측정 |

`report_json` 골격(키 순서 = 표시 순서):
```jsonc
{
  "algo_version": "2026.09.10-1",
  "verdict":   { "label": "계획대로", "score": 100, "reason_keys": ["all_segments_in_range"], "tags": [] },
  "summary":   { "distance_m": 5125, "duration_s": 1799, "elapsed_s": 1869, "avg_pace_sec_km": 351, "avg_hr": 162 },
  "segments":  [ { "idx": 0, "label": "WU", "zone": "Z1", "planned_min": 8, "actual_min": 8.0,
                   "planned_pace": 403, "tol": [-0.03, 0.15], "actual_pace": 403, "pace_dev": -0.001,
                   "completion": 1.0, "passed": true, "avg_hr": 149 } ],
  "splits":    [ { "min": 1, "pace": 405, "hr": 131, "segment_idx": 0 } ],
  "pauses":    [ { "start_active_s": 300, "duration_s": 22, "type": "auto" } ],
  "condition": { "label": "조금 높음", "hr_cost_ratio": 1.033, "decoupling_pct": -1.7,
                 "excluded_from_vdot": false, "reason_key": "hr_slightly_above_usual" },
  "level":     { "vdot_before": 40.1, "vdot_after": 40.4, "band": [38.9, 41.9], "changed": true,
                 "race_equiv_before": { "5k": 1443, "10k": 2994 }, "race_equiv_after": { "5k": 1432, "10k": 2971 } },
  "next":      { "max_session_km": 5.64, "week_km": 12.3, "week_sessions": 2, "next_test_due": "2026-10-08", "days_to_test": 27 },
  "data_notes": [],
  "rpe": { "value": 6, "asked": false }
}
```
문장은 넣지 않고 `reason_keys`만(문구는 앱). `level.changed`는 |Δvdot| ≥ 0.3일 때만 true. `condition`은 심박 품질이 ok가 아니면 label null.

**`report_interactions`** — 리포트 열람 행동 (개인화 학습용, 선택)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| id | 이벤트 ID | bigserial | PK | |
| run_id | 러닝 ID | uuid | FK, IX | |
| user_id | 사용자 ID | uuid | FK | |
| block | 열람 블록 | text | | `verdict` / `segments` / `condition` / `level` / `next` |
| action | 행동 | text | | `view` / `expand` / `dismiss` |
| at | 시각 | timestamptz | | 어떤 피드백이 다음 러닝 실행으로 이어지는지 학습 |

### 2.8 통계 (B층 집계 — 추세 탭이 읽는 것)

**`user_stats_weekly`** — 사용자 × 주 (사용자 시간대 월~일)
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| user_id | 사용자 ID | uuid | PK(복합), FK | |
| week_start | 주 시작일(월) | date | PK(복합) | |
| algo_version | 알고리즘 버전 | text | | |
| sessions | 세션 수 | smallint | | 완료된 daily·test 러닝 수 |
| distance_km | 주간 거리 | numeric(6,2) | | |
| duration_min | 주간 운동 시간(분) | integer | | |
| zone_time_share | 존별 시간 비중 | jsonb | | {Z1:0.4, …}. 저강도 비율 표시(80/20 이야기) |
| compliance_rate | 계획 준수 비율 | numeric(4,3) | | label ∈ {계획대로, 대체로} 비율 |
| compliance_counts | 판정 라벨별 건수 | jsonb | | |
| condition_counts | 상태 라벨별 건수 | jsonb | | 최근 "높음" 빈도 표시 |
| vdot_week_end | 주말 VDOT | numeric(4,1) | | 추세선 |
| vdot_delta | 전주 대비 VDOT 변화 | numeric(4,1) | | |
| pace_at_easy_hr_sec_km | 편한 심박대 페이스 | smallint NULL | | %HRmax 0.70~0.79 안정 스플릿의 페이스 중앙값. **"느리게 뛰어도 좋아진다"를 보여주는 핵심 지표** |
| longest_30d_km_week_end | 주말 30일 최장 | numeric(5,2) | | 거리 사다리 표시 |
| retest_in_week | 재테스트 여부 | boolean | | 추세선 마커 |
| srpe_load_sum | 주간 sRPE 부하 합 | numeric(8,1) | | |

### 2.9 모델 버전·재처리 (운영)

**`model_versions`** — 알고리즘 버전
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| algo_version | 알고리즘 버전 | text | PK | 예: `2026.09.10-1`. 모든 B·C층 행이 참조 |
| config_hash | 설정 해시 | text | | 상수 세트 지문 |
| config_json | 설정 전체 | jsonb | | 스펙 §8 상수. 과거 결과를 정확히 재현하기 위해 보존. **v0.3**: `HR_COVERAGE_WINDOW_S`, `HR_COVERAGE_MIN`, `WALK_SPEED_FLOOR_MPS`, `WALK_SPEED_RATIO` 추가, `WALK_SPEED_MPS` 삭제 → `config_hash`가 바뀌므로 배포 시 새 `algo_version` 행 필요 |
| active_from | 적용 시작 시각 | timestamptz | | |
| notes | 변경 메모 | text | | |

**`reprocess_jobs`** — 재처리 작업
| 컬럼 | 한글명 | 타입 | 키 | 용도 |
|---|---|---|---|---|
| job_id | 작업 ID | uuid | PK | |
| scope | 범위 | text | | `run`(러닝 1건) / `user`(사용자 전체) / `all`(전체) |
| target_id | 대상 ID | uuid NULL | | scope에 따른 run_id 또는 user_id |
| reason | 사유 | text | | `rpe_arrived` / `late_chunk` / `algo_change` / `manual` |
| algo_version | 적용 버전 | text | | |
| status | 상태 | text | | `queued` / `running` / `done` / `failed` |
| requested_at, finished_at | 요청·완료 시각 | timestamptz | | 처리량·지연 모니터링 |

---

## 3. 객체 저장소(레이크) 레이아웃 — 데이터팀 소유

```
s3://paceon-lake/
  raw/watch_messages/dt=2026-09-10/user_id=…/run_id=….parquet      # A층: 워치 메시지 원문(필드 그대로 + ingest 메타)
  raw/phone_events/dt=…/…                                          # RDB에도 있지만 레이크에 복제(분석 조인용)
  derived/run_samples/algo=…/dt=…/run_id=….parquet                 # B층: 1초 정규 샘플 (t_s, t_active_s, dist_m, speed_mps, hr, hr_stale)
  derived/run_splits/algo=…/dt=…/run_id=….parquet                  # B층: 1분 스플릿
  derived/run_features/algo=…/dt=…                                 # 개인화 모델용 피처(후일)
  snapshots/rdb_export/dt=…                                         # RDB B·C층 일일 스냅샷(배치 조인용)
```

`raw/watch_messages` Parquet 스키마: `run_id, user_id, sequence, sent_at_ms, state, hr_value, hr_sampled_at_ms, pace_sec_km, pace_sampled_at_ms, speed_mps, speed_sampled_at_ms, dist_m, dist_calculated_at_ms, ingest_received_at_ms, chunk_id`. 원문 JSON도 `raw_json` 컬럼으로 보존(스키마가 바뀌어도 재파싱 가능).

파티션 키가 `dt`(러닝 시작일)와 `run_id`인 이유: 재처리 단위가 러닝 1건이고, 배치 단위가 날짜이기 때문. 사용자별 조회는 RDB `runs.raw_uri`로 경로를 찾는다.

---

## 4. Kafka 토픽 계약

| 토픽 | 키 | 생산 | 소비 | 페이로드 |
|---|---|---|---|---|
| `run.raw` | run_id | api-app(폰 묶음 수신 즉시, 검증 없이) | 데이터팀 싱크(→ 레이크), (선택) Flink 라이브 지표 | `{run_id, user_id, chunk_id, seq_from, seq_to, messages:[워치 메시지 원문…], received_at}` |
| `run.ended` | run_id | api-app(폰이 ENDED 보고) 또는 타임아웃 감시자(마지막 묶음 후 10분) | 사후 처리 워커 | `{run_id, user_id, ended_at, reason: phone_ended \| timeout}`. **v0.3**: `reason`은 `runs.ended_reason`에 보존(실기기가 종료 ENDING을 안 보내는 경우가 있어 `session_truncated` 해석에 필요) |
| `run.reprocess` | run_id | api-app(RPE 도착·늦은 묶음), 배치(알고리즘 변경) | 사후 처리 워커 | `{run_id, reason, algo_version}` |
| `run.report.ready` | run_id | 사후 처리 워커 | 알림 서비스, 데이터팀 | `{run_id, user_id, algo_version, label}` |

키를 `run_id`로 두면 한 러닝의 메시지가 한 파티션에 순서대로 들어간다. 스키마는 `contracts/`에 JSON Schema로 두고 워치·폰·백엔드·데이터가 공유한다.

---

## 5. 관계도

(mermaid — GitLab·VS Code에서 렌더된다. 진실 원천은 `sql/schema.sql`)

```mermaid
erDiagram
  users ||--o{ user_profile_history : has
  users ||--o{ consents : has
  users ||--o{ prescriptions : requests
  users ||--o{ runs : performs
  users ||--o{ test_sessions : takes
  users ||--o{ runner_state_snapshots : evolves
  users ||--o| runner_state_current : current
  users ||--o{ user_stats_weekly : aggregates
  users ||--o{ report_interactions : acts

  prescriptions ||--|{ prescription_segments : consists_of
  prescriptions ||--o{ runs : executed_as

  runs ||--o{ phone_events : logs
  runs ||--o{ run_records : summarized_per_version
  runs ||--o{ run_segments_actual : compared
  runs ||--o{ run_compliance : judged
  runs ||--o{ run_condition : condition
  runs ||--o{ run_metrics : load
  runs ||--o| run_reports : report
  runs ||--o{ runner_state_snapshots : produces
  runs ||--o{ report_interactions : viewed
  runs |o--o{ test_sessions : "R1 / R2 / R3"

  runner_state_snapshots ||--o| runner_state_current : cached_as

  model_versions ||--o{ prescriptions : versioned
  model_versions ||--o{ run_records : versioned
  model_versions ||--o{ run_segments_actual : versioned
  model_versions ||--o{ run_compliance : versioned
  model_versions ||--o{ run_condition : versioned
  model_versions ||--o{ run_metrics : versioned
  model_versions ||--o{ runner_state_snapshots : versioned
  model_versions ||--o{ reprocess_jobs : targets

  model_versions {
    text algo_version PK "YYYY.MM.DD-N"
    text config_hash
    jsonb config_json "v0.3: HR_COVERAGE_*, WALK_SPEED_FLOOR_MPS, WALK_SPEED_RATIO 추가"
    timestamptz active_from
    text notes
  }
  users {
    uuid user_id PK
    timestamptz created_at
    smallint tz_offset_min "주간 집계 기준"
    text status "active | deleted_pending | deleted"
  }
  user_profile_history {
    uuid profile_id PK
    uuid user_id FK
    smallint birth_year "NOT NULL - HRmax 예측에 필수"
    numeric height_cm
    numeric weight_kg
    text sex "미결"
    timestamptz valid_from
  }
  consents {
    uuid consent_id PK
    uuid user_id FK
    text kind "location | heart_rate | analytics"
    boolean granted
    timestamptz at
  }
  prescriptions {
    uuid prescription_id PK
    uuid user_id FK
    text zone "사용자 선택 Z1~Z5"
    smallint available_min
    text built_zone "실제 빌드 존"
    numeric total_min
    numeric dist_km
    boolean capped
    text_arr flags
    jsonb state_snapshot
    text algo_version FK
    text config_hash
    timestamptz created_at
    boolean started
  }
  prescription_segments {
    uuid prescription_id PK,FK
    smallint segment_idx PK
    text label "WU E M T I jog CD"
    numeric minutes
    smallint pace_sec_km
    numeric pct_vdot
    smallint hr_bpm "HRmax 없으면 NULL"
  }
  runs {
    uuid run_id PK "워치 sessionId"
    uuid user_id FK
    text kind "test_easy20 test_6min test_12min daily retest_12min"
    uuid prescription_id FK "NULL = 자유 러닝"
    text device_model
    text hr_sensor "wrist | chest | none"
    text distance_source "gps(=DISTANCE_TOTAL 원값) | steps | manual"
    timestamptz started_at "첫 ACTIVE"
    timestamptz ended_at "첫 ENDING"
    bigint effort_start_ms "v0.3 신규 - 테스트 타이머 시작(GPS 잠금 후)"
    text ended_reason "v0.3 신규 - phone_ended | timeout"
    smallint rpe_cr10
    timestamptz rpe_at
    text raw_uri "레이크 Parquet 경로"
    text ingest_status "streaming ended processed failed"
    timestamptz created_at
  }
  phone_events {
    bigserial event_id PK
    uuid run_id FK
    bigint t_ms
    text type "segment_start segment_end user_skip_segment user_end_early app_background app_foreground"
    smallint segment_idx
    jsonb payload
  }
  test_sessions {
    uuid test_session_id PK
    uuid user_id FK
    text kind "initial | retest"
    uuid run_easy20_id FK
    uuid run_6min_id FK
    uuid run_12min_id FK
    text status "in_progress | complete | invalid"
    timestamptz completed_at
  }
  run_records {
    uuid run_id PK,FK
    text algo_version PK,FK
    bigint session_start_ms
    bigint session_end_ms "첫 ENDING(v0.3: 마지막 관측 샘플)"
    integer elapsed_s "벽시계"
    integer duration_s "활동 시간(v0.3: 꼬리 공백 포함)"
    numeric distance_m "v0.3: ENDING 최종 거리"
    smallint avg_pace_sec_km
    smallint avg_hr
    smallint max_hr
    smallint pre_run_hr
    smallint pause_count_user
    smallint pause_count_auto
    integer pause_total_s
    text hr_quality "ok | low | none (v0.3: 유효성 AND 커버리지)"
    text gps_quality "ok | low"
    text_arr flags "v0.3 어휘 추가"
    timestamptz processed_at
  }
  run_segments_actual {
    uuid run_id PK,FK
    text algo_version PK,FK
    smallint segment_idx PK
    text label
    numeric planned_min
    numeric actual_min
    smallint planned_pace_sec_km
    smallint actual_pace_sec_km
    numeric pace_dev
    numeric completion
    smallint avg_hr
    smallint user_pauses
    boolean passed "NULL = 판정 대상 아님"
    text alignment "events | planned"
  }
  run_compliance {
    uuid run_id PK,FK
    text algo_version PK,FK
    numeric score
    text label "계획대로 대체로 벗어남 미완료"
    numeric main_completion
    text_arr direction_tags "too_fast too_slow cut_short paused_often"
    text alignment
    smallint rpe_used
    timestamptz processed_at
  }
  run_condition {
    uuid run_id PK,FK
    text algo_version PK,FK
    numeric hr_cost_ratio
    numeric decoupling_pct
    text label "낮음 평소수준 조금높음 높음 | NULL"
    boolean excluded_from_vdot
    text reason "미산출 사유"
  }
  run_metrics {
    uuid run_id PK,FK
    text algo_version PK,FK
    numeric srpe_load
    numeric trimp_edwards
    numeric vdot_passive
    text vdot_method "hr_ratio | staircase"
    smallint steady_split_count
  }
  runner_state_snapshots {
    uuid snapshot_id PK "uuid5 결정적"
    uuid user_id FK
    timestamptz as_of
    uuid source_run_id FK
    text source_kind "test_init run_update retest detrain_adjust rebuild"
    text algo_version FK
    text config_hash
    numeric vdot
    numeric vdot_band_lo
    numeric vdot_band_hi
    numeric vdot_calib
    numeric hr_vo2_a
    numeric hr_vo2_b
    smallint hrmax_obs
    numeric hrmax_pred
    numeric cs_mps
    numeric d_prime_m
    numeric longest_30d_km
    numeric weekly_km_prev
    numeric weekly_km_cur
    numeric comfortable_km
    numeric atl
    numeric ctl
    text tier
    text confidence "high | medium | low"
    text_arr flags
    date last_test_at
    date next_test_due_at
  }
  runner_state_current {
    uuid user_id PK,FK
    uuid snapshot_id FK
    jsonb state_json "앱이 그대로 그림"
    timestamptz updated_at
  }
  run_reports {
    uuid run_id PK,FK
    text algo_version
    jsonb report_json "앱이 그대로 그림"
    timestamptz ready_at
  }
  report_interactions {
    bigserial id PK
    uuid run_id FK
    uuid user_id FK
    text block "verdict segments condition level next"
    text action "view expand dismiss"
    timestamptz at
  }
  user_stats_weekly {
    uuid user_id PK,FK
    date week_start PK "월요일, 사용자 시간대"
    text algo_version
    smallint sessions
    numeric distance_km
    integer duration_min
    jsonb zone_time_share
    numeric compliance_rate
    jsonb compliance_counts
    jsonb condition_counts
    numeric vdot_week_end
    numeric vdot_delta
    smallint pace_at_easy_hr_sec_km
    numeric longest_30d_km_week_end
    boolean retest_in_week
    numeric srpe_load_sum
  }
  reprocess_jobs {
    uuid job_id PK
    text scope "run | user | all"
    uuid target_id
    text reason "rpe_arrived late_chunk algo_change manual"
    text algo_version FK
    text status "queued running done failed"
    timestamptz requested_at
    timestamptz finished_at
  }
```

`text_arr`는 PostgreSQL `text[]`다(mermaid 표기 제약). 관계선의 `o{`는 `(run_id, algo_version)` 버전별 다중 행을 뜻한다.

---

## 6. 접근 패턴과 인덱스

| 누가 | 쿼리 | 필요한 인덱스/구조 |
|---|---|---|
| 세션 빌더(처방 생성) | 사용자 최신 상태 1행 | `runner_state_current(user_id)` PK — 스냅샷 테이블을 스캔하지 않음 |
| 세션 빌더 | 30일 최장 · 지난주/이번주 거리 | 스냅샷에 이미 들어 있음. 검증용 재계산은 `run_records(user_id via runs, started_at)` |
| 앱 | 리포트 조회 | `run_reports(run_id)` PK |
| 앱 | 러닝 목록(최근 N개) | `runs(user_id, started_at DESC)` |
| 워커 | 사후 처리 입력: 처방+세그먼트, 폰 이벤트, 원문 경로 | `prescriptions(PK)`, `prescription_segments(PK)`, `phone_events(run_id, t_ms)`, `runs.raw_uri` |
| 워커 | 직전 상태 스냅샷 | `runner_state_snapshots(user_id, as_of DESC)` |
| 워커 | 14일 누적 VDOT 변화 상한 계산 | 같은 인덱스로 최근 14일 스냅샷 |
| 배치 | 재테스트 예정자 스윕 | `runner_state_current` → `state_json->>'next_test_due_at'` 또는 스냅샷 `next_test_due_at` 컬럼 IX |
| 배치 | 알고리즘 변경 시 전체 재계산 | `runs(started_at)` 파티션 순회 + `reprocess_jobs` |
| 배치/개인화 | 라벨 조인 | `prescriptions(user_id, created_at)` × `run_compliance(label)` × `run_condition(label)` |

---

## 7. 반드시 지켜야 할 규칙

1. **A층은 INSERT만.** `runs`의 `rpe_cr10`, `ended_at`, `ended_reason`, `effort_start_ms`, `ingest_status`, `raw_uri`는 예외적으로 "아직 도착하지 않은 사실을 채우는" UPDATE만 허용. 이미 있는 값을 바꾸는 UPDATE는 없다.
2. **B·C층은 `(run_id, algo_version)` 또는 `(user_id, as_of)` 키로 멱등 upsert.** 같은 러닝을 몇 번 처리해도 결과가 같아야 한다. 재처리는 새 `algo_version`이면 새 행, 같은 버전이면 덮어쓰기.
3. **러너 상태는 스냅샷 이력 + 현재값 1행.** 현재값은 캐시이며 언제든 스냅샷에서 복구 가능. 상태를 "수정"하는 코드 경로는 없다 — 항상 새 스냅샷을 추가하고 현재값을 갈아끼운다.
4. **RPE는 기다리지 않는다.** `run.ended`에서 RPE 없이 처리하고, RPE 도착 시 `run.reprocess(reason=rpe_arrived)`. `run_compliance.rpe_used`로 어떤 RPE로 계산됐는지 남긴다.
5. **원문 시계열은 RDB 밖.** `runs.raw_uri`만 RDB에.
6. **삭제.** 사용자 삭제 요청 → `users.status=deleted_pending` → 배치가 레이크 경로(`user_id=` 파티션)와 RDB 행을 정리하고 `deleted`로. 심박 원문은 `consents(kind=heart_rate)` 철회 시 단독 삭제 가능해야 하므로 원문 Parquet에서 심박 컬럼만 널링하는 배치를 준비.
7. **시간.** 저장은 UTC. 주간 집계는 `users.tz_offset_min`으로 사용자 로컬 월~일. 워치·폰 시각은 기기 시각(`sampledAt`)이 진실이고 서버 수신 시각은 지연 측정에만.
8. **무효 테스트는 워커가 표시하고 건너뛴다.** (v0.3) 12분 재테스트·초기 테스트가 `TestInvalidError`(미완주·노력 구간 내 일시정지)면 `test_sessions.status=invalid`로 쓰고 그 러닝은 상태 갱신에서 제외한다. 현재 `rebuild_outputs`는 이 예외에서 전체 재생을 중단하므로 워커 층에서 잡아야 한다(모델 개선 예정).
9. **거리 원천은 기기 `DISTANCE_TOTAL` 원값.** (v0.3) `runs.distance_source='gps'`는 GPS+걸음 융합 원값을 뜻하며 위치 궤적·속도 적분으로 재계산하지 않는다. 실기기 1회 캡처에서 GPS 경로 대비 +26~35% 편향이 관측됐으나 확정 거리 코스 재검증 전까지 보정 계수를 두지 않는다. 6분·12분 테스트는 폰이 GPS 잠금 뒤 타이머를 시작하고 그 시각을 `runs.effort_start_ms`에 기록해야 한다.

---

## 8. 개인화 추천 모델이 나중에 필요로 하는 것 (지금 스키마에 들어 있어야 하는 이유)

제안·추천 층은 v0 범위 밖이지만, 학습에 쓸 로그는 지금부터 쌓여야 한다. 위 스키마에서 그 역할을 하는 컬럼들:

| 학습 신호 | 어디에 | 무엇을 배우나 |
|---|---|---|
| 사용자가 매일 고른 존·시간 | `prescriptions.zone, available_min, created_at` | 실제 강도 선호·가용 시간 패턴 (설문보다 정확) |
| 처방을 받고 실제로 뛰었는지 | `prescriptions.started`, `runs.prescription_id` | 이탈·순응 예측 |
| 계획대로 뛰었는지 | `run_compliance.label, score, direction_tags` | 처방 난이도 적정성, 개인별 편차 성향(늘 too_fast인 사람) |
| 그날 상태 | `run_condition.label, hr_cost_ratio` | 컨디션 시계열 → 회복 필요 신호 |
| 체감 강도 | `runs.rpe_cr10` | 존별 RPE 개인 편차 (같은 Z4를 누구는 5, 누구는 8) |
| 능력치 궤적 | `runner_state_snapshots.vdot, as_of` | 향상 속도, 정체 구간 |
| 캡·플래그 | `prescriptions.flags`, `run_records.flags` | 어떤 제약이 자주 걸리는지 |
| 요일·시각 | `runs.started_at` + `tz_offset_min` | 러닝 습관 |

추천 모델의 후보 행동(예: "다음 세션 존 상향 제안")과 사용자의 수락/거절을 기록할 테이블(`suggestions`, `suggestion_responses`)은 제안 층을 만들 때 추가한다. 지금은 위 로그만 정확히 쌓이면 된다.

---

## 9. 백엔드 설계자와 확정할 사항

1. **사후 처리 워커의 소유.** 두 가지 중 하나. (a) `backend/worker-app`이 `run.ended`를 소비해 `domain` 모듈로 계산하고 B·C층을 쓴다 — 지연 짧고 단순, 모델을 Kotlin으로 포팅 필요. (b) 데이터팀 서비스가 소비·계산하고 B·C층을 RDB에 쓴다 — 모델 소유자(데이터팀)가 직접 운영, RDB 쓰기 권한을 데이터팀에 열어야 함. 어느 쪽이든 **B·C층 스키마와 멱등 키는 이 문서대로** 유지하면 나중에 바꿀 수 있다. 권장은 (a) — 읽기·쓰기 소유가 한 곳이고, 데이터팀은 레이크·배치·추천에 집중.
2. `run.ended` 타임아웃 감시자(마지막 묶음 후 10분)를 누가 운영하는가.
3. 폰 묶음 업로드 API(`POST /runs/{id}/chunks`)의 멱등 키: `(run_id, chunk_id)` 또는 `(run_id, seq_from)`.
4. `run_reports` 구버전 보관 여부(`run_reports_history`).
5. UUID v7 사용 여부, 파티셔닝 도입 시점(권장: 처음부터 월 파티션).
6. 성별·안정시 심박 수집 여부(스펙 §12) — 컬럼은 nullable로 미리 두는 것을 권장.
7. (v0.3) `runs.tz_offset_min` 스냅샷 여부. 여행 등으로 사용자 시간대가 바뀌면 `users.tz_offset_min` 하나로는 과거 러닝의 주 경계가 흔들린다. 러닝 시점 값을 `runs`에 복사할지 결정.
8. (v0.3) 모델 코드의 최종 위치. 현재 Python 패키지는 `data/running-model/`에 있다(1번의 (b) 배치). (a)로 결정되면 Kotlin 포팅 후 `backend/domain`·`worker-app`으로 옮기고 Python 패키지는 참조 구현으로 남긴다.

---

## 10. 변경 로그 (v0.2 → v0.3)

| 구분 | 대상 | 내용 | ERD 영향 |
|---|---|---|---|
| **컬럼 추가** | `runs.effort_start_ms bigint NULL` | 6분·12분 테스트의 최대 노력 타이머 시작 시각(epoch ms). 폰이 GPS 잠금 뒤 타이머를 시작한 시각. 없으면 첫 ACTIVE부터 노력 구간으로 본다. 실기기에서 GPS 잠금 전 100초간 걸음 기반 거리가 쌓이는 것이 확인되어 필요해졌다 | A층 컬럼 추가 |
| **컬럼 추가** | `runs.ended_reason text NULL` (`phone_ended` / `timeout`) | `run.ended` 페이로드의 `reason`을 보존. 실기기가 종료 ENDING을 안 보내는 경우가 있어 `session_truncated`를 해석하려면 필요 | A층 컬럼 추가 |
| 의미 변경 | `runs.distance_source = 'gps'` | "기기 `DISTANCE_TOTAL` 원값(GPS+걸음 융합)"으로 확정. 위치 궤적·속도 적분으로 재계산하지 않는다. 값 집합(gps/steps/manual)은 동일 | 값 정의 |
| 의미 변경 | `run_records.hr_quality` | `ok` 조건이 "유효 샘플 비율 ≥ 80%"에서 **유효성(유효/새 측정 ≥ 80%) AND 커버리지(유효 측정 10초 이내 활동 시간 ≥ 80%)**로. 실기기는 메시지(초당 3~4개)보다 심박 갱신(~3초)이 드물어 옛 정의로는 항상 low였다. 값 집합 동일 | 값 정의 |
| 의미 변경 | `run_records.duration_s`, `distance_m`, `session_end_ms` | 첫 ENDING의 거리·시각을 마지막 관측 샘플로 사용. 마지막 샘플~ENDING 공백(실기기 최대 36초)이 활동 시간·거리에 포함된다. 공백 중 거리 증가가 없고 10초 이상이면 자동 일시정지(`pause_count_auto`)로 | 값 정의 |
| 값 어휘 추가 | `run_records.flags` | `dist_stale` 관련 `duplicate_messages_dropped:N`, `time_reversal_reordered`, 꼬리 `trailing_gap:Ns`, `tail_extrapolated`, 시작 전 종료 `end_before_active_ignored`. `pace_speed_mismatch`는 두 필드가 모두 새 측정일 때만 | text[] 내용 |
| 값 어휘 변경 | `runner_state_snapshots.flags` | 걷기 판정 규칙 변경으로 `easy20_not_continuous` 발생 빈도 감소. 집합은 동일 | 없음 |
| 키 변경 | `model_versions.config_json` | 추가 `HR_COVERAGE_WINDOW_S`, `HR_COVERAGE_MIN`, `WALK_SPEED_FLOOR_MPS`, `WALK_SPEED_RATIO` / 삭제 `WALK_SPEED_MPS`. `config_hash`가 바뀌므로 배포 시 새 `algo_version` 행이 필요 | jsonb 내용 |
| 확인 | `user_profile_history.birth_year NOT NULL` | 모델이 나이를 필수로 요구함(HRmax 예측). DDL은 이미 not null이라 변경 없음. 앱 가입 폼에서 필수로 받아야 함 | 없음 |
| 확인 | `test_sessions.status = 'invalid'` | 12분 재테스트가 무효(미완주·노력 구간 내 일시정지)일 때 워커가 이 값을 써야 한다. 현재 `rebuild_outputs`는 무효 재테스트에서 예외를 내므로 워커가 잡아서 표시·건너뛰기 | 없음 |

### 10.1 값 사전 — 체크 제약은 그대로, `flags` 어휘만 늘었다

체크 제약이 걸린 컬럼(`kind`, `zone`, `label`, `hr_quality`, `gps_quality`, `alignment`, `vdot_method`, `source_kind`, `confidence`, `status` 류)의 값 집합은 v0.2와 동일하다. 자유 배열인 `run_records.flags`에 다음이 추가된다.

| 플래그 | 뜻 | 사용자 노출 |
|---|---|---|
| `duplicate_messages_dropped:N` | 모든 필드가 직전 복사본인 메시지 N개를 전송 중복으로 버림 | 아니오 |
| `time_reversal_reordered` | 필드 시각이 뒤섞여 샘플을 시간순으로 재정렬함(안전장치, 실기기 0건) | 아니오 |
| `trailing_gap:Ns` | 마지막 샘플~ENDING 공백이 10초 초과 | 아니오 |
| `tail_extrapolated` | ENDING에 거리가 없어 마지막 속도로 외삽 | 아니오 |
| `end_before_active_ignored` | 첫 ACTIVE 전에 온 ENDING(실기기 첫 샘플 잔여 상태)을 무시 | 아니오 |

`runner_state_snapshots.flags`·`prescriptions.flags` 어휘는 변경 없다. 전체 어휘와 UI 처리 지침은 [running_model_service_guide.md](running_model_service_guide.md) §8.

---

## 부록. DDL 스케치 (PostgreSQL, 핵심 테이블만)

```sql
create table runs (
  run_id uuid primary key,
  user_id uuid not null references users(user_id),
  kind text not null check (kind in ('test_easy20','test_6min','test_12min','daily','retest_12min')),
  prescription_id uuid references prescriptions(prescription_id),
  device_model text, hr_sensor text check (hr_sensor in ('wrist','chest','none')),
  distance_source text check (distance_source in ('gps','steps','manual')),
  effort_start_ms bigint, ended_reason text check (ended_reason in ('phone_ended','timeout')),   -- v0.3
  started_at timestamptz not null, ended_at timestamptz,
  rpe_cr10 smallint check (rpe_cr10 between 0 and 10), rpe_at timestamptz,
  raw_uri text, ingest_status text not null default 'streaming',
  created_at timestamptz not null default now()
) partition by range (started_at);
create index on runs (user_id, started_at desc);

create table prescriptions (
  prescription_id uuid primary key,
  user_id uuid not null references users(user_id),
  zone text not null, available_min smallint not null, built_zone text not null,
  total_min numeric(5,1) not null, dist_km numeric(5,2) not null, capped boolean not null,
  flags text[] not null default '{}', state_snapshot jsonb not null,
  algo_version text not null references model_versions(algo_version), config_hash text not null,
  created_at timestamptz not null default now(), started boolean not null default false
);
create index on prescriptions (user_id, created_at desc);

create table prescription_segments (
  prescription_id uuid references prescriptions(prescription_id),
  segment_idx smallint, label text not null, minutes numeric(5,2) not null,
  pace_sec_km smallint not null, pct_vdot numeric(4,3) not null, hr_bpm smallint,
  primary key (prescription_id, segment_idx)
);

create table run_compliance (
  run_id uuid references runs(run_id), algo_version text references model_versions(algo_version),
  score numeric(5,1) not null, label text not null, main_completion numeric(4,3) not null,
  direction_tags text[] not null default '{}', alignment text not null, rpe_used smallint,
  processed_at timestamptz not null default now(),
  primary key (run_id, algo_version)
);
create index on run_compliance (label);

create table runner_state_snapshots (
  snapshot_id uuid primary key,
  user_id uuid not null references users(user_id),
  as_of timestamptz not null, source_run_id uuid references runs(run_id), source_kind text not null,
  algo_version text not null references model_versions(algo_version), config_hash text not null,
  vdot numeric(4,1) not null, vdot_band_lo numeric(4,1), vdot_band_hi numeric(4,1), vdot_calib numeric(4,1),
  hr_vo2_a numeric(8,4), hr_vo2_b numeric(8,4), hrmax_obs smallint, hrmax_pred numeric(5,1),
  cs_mps numeric(5,3), d_prime_m numeric(6,1),
  longest_30d_km numeric(5,2) not null, weekly_km_prev numeric(6,2), weekly_km_cur numeric(6,2), comfortable_km numeric(5,2),
  atl numeric(8,2), ctl numeric(8,2), tier text, confidence text not null, flags text[] not null default '{}',
  last_test_at date, next_test_due_at date
);
create index on runner_state_snapshots (user_id, as_of desc);
create index on runner_state_snapshots (next_test_due_at);

create table runner_state_current (
  user_id uuid primary key references users(user_id),
  snapshot_id uuid not null references runner_state_snapshots(snapshot_id),
  state_json jsonb not null, updated_at timestamptz not null default now()
);

create table run_reports (
  run_id uuid primary key references runs(run_id),
  algo_version text not null, report_json jsonb not null, ready_at timestamptz not null default now()
);
```

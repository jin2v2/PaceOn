# PaceOn Running Model (`data/running-model`, 구 `ai2`)

러닝 앱의 **계산 층**(모델 스펙 v0.2)과 그 출력을 **저장 설계 v0.3**의 B·C층 행으로 묶는 Python 패키지입니다.

2026-09-22 정책: 모든 신규 사용자는 R1(편한 20분)·R2(6분)·R3(12분)를 모두 완료해야 초기화됩니다. R1 단독 추정과 기본 VDOT 28 경로는 제거했습니다. R1은 개인 심박 기준·지속 능력·능력 등급에 사용하고, 초기 VDOT는 항상 R2·R3 기록으로 계산합니다.

- 팀 공용 명세(기획·백엔드·프론트): [docs/running_model_service_guide.md](docs/running_model_service_guide.md) — 무엇을 받고 무엇을 내놓는지, 플로우·역할·라벨 사전·결정 필요 항목
- 스펙: [docs/running_model_spec_v0.2.md](docs/running_model_spec_v0.2.md) — 모듈 구조·함수 이름·config 키는 §11·부록 A와 1:1
- 저장 설계 v0.3: [docs/running_data_storage_design_v0.3.md](docs/running_data_storage_design_v0.3.md) — 테이블·컬럼은 [sql/schema.sql](sql/schema.sql), 행 매핑은 `records.py`, Kafka 계약은 [contracts/](contracts/). §5 관계도가 현행 ERD, §10이 v0.2→v0.3 변경 로그

표준 라이브러리만 사용합니다(dataclass + unittest). Python 3.12 이상. 모든 함수는 순수 함수이고 I/O를 하지 않습니다.
범위 밖(§0-1): 추천/제안 층, 장기 타겟 모델, UI 문구.

## 무엇이 들어 있나

| 구분 | 모듈 | 내용 |
|---|---|---|
| 워치 어댑터 §2.5 | `adapter_watch.py` | 갤럭시 워치 메시지 스트림(11개 상태) + 폰 이벤트 → `RunRecord`. 세션 경계·일시정지(user/auto)·`hr_stale`·`dist_stale`·중복 메시지 드롭·품질 플래그·`pre_run_hr`·활동 시간축 |
| 서비스 입력 경계 | `adapter_run_raw.py` | 여러 Kafka/HDFS v2 배치를 sequence 순서로 풀고 동일 재전송을 접은 뒤 기존 워치 어댑터 호출. 누락·충돌·다른 러닝 혼입을 모델 전에 차단 |
| 모듈 A §4 | `test_model.py` | 세 종류 초기 테스트 모두 검증 후 상태 초기화. 심박 결측 처리, 28일 재테스트 재고정 |
| 모듈 B §5 | `core/zones.py` | Daniels 5존, %VDOT→%HRmax 보간, 세그먼트→존 매핑 |
| 모듈 C §6 | `session_builder.py` | 세션 빌더 C1~C12, §6.3 거리 캡. 처방에 `algo_version`·`config_hash` 부착 |
| 모듈 D §7 | `post_run.py` | 품질 → 활동 시간축 스플릿 → 정렬·컴플라이언스 → 상태 지표 → VDOT 추정('높음' 제외) → EMA·상한 → HRmax·부하·플래그·재테스트 |
| §7.10 | `compliance.py` | 세그먼트 정렬(events/planned), 페이스 단일 판정, 점수·라벨·방향 태그 |
| §7.11 | `condition.py` | `hr_cost_ratio`·decoupling·상태 라벨·패시브 VDOT 제외 |
| 상태 재구성 | `state.py` | `rebuild_state(user_id, as_of, …)` 로그 재생 |
| 저장 B·C층 | `records.py` `report.py` `stats.py` `versioning.py` `pipeline.py` | 테이블 행, `report_json`/`state_json`, `user_stats_weekly`, `algo_version`/`config_hash`, 워커용 오케스트레이터 |
| 서비스 출력 경계 | `service_projection.py` | 입력 fingerprint와 기능별 완료 상태를 포함한 모델 결과 DTO. 심박 품질 부족을 별도 capability로 표시 |
| 픽스처 | `fixtures.py` | 러너 A/B/C, 1Hz 시계열, 부록 A2 합성 워치 스트림 생성기 |

```
data/running-model/
  src/running_model/…            (위 표)
  sql/schema.sql                 저장 설계 §2 전체 테이블 DDL (PostgreSQL)
  contracts/*.schema.json        워치 메시지·폰 이벤트·Kafka 4 토픽 JSON Schema
  tests/                         §10 고정값 + A2 픽스처 + 모듈별 경계 + Row↔DDL 대조 + 계약 대조
  tests/fixtures/watch_stream_example.json   워치 메시지 형식 예시(발췌)
  docs/                          스펙 v0.2, 저장 설계 v0.3
```

## 실행

PowerShell:

```powershell
Set-Location data/running-model
$env:PYTHONPATH = "src"; $env:PYTHONUTF8 = "1"
python -m unittest discover -s tests -v
python -m running_model.demo
```

Linux/macOS:

```bash
cd data/running-model
PYTHONPATH=src PYTHONUTF8=1 python -m unittest discover -s tests -v
PYTHONPATH=src PYTHONUTF8=1 python -m running_model.demo
```

## 워커에서 쓰는 순서 (저장 설계 §9-1(a) 기준)

```python
from running_model import (SessionMeta, adapt_watch_stream, build_session, initial_state_output,
                           process_run_full, report_ready_payload, rebuild_outputs)

# 1) 초기 테스트 3회 → test_init 스냅샷 + runner_state_current
init = initial_state_output(profile, [r1, r2, r3])            # .state / .snapshot / .current

# 2) 데일리 처방 (prescriptions + prescription_segments 행: records.prescription_rows)
rx = build_session(30, "Z4", init.state, prescription_id="…")

# 3) run.ended 수신 → 원문(raw_uri) 읽기 → 어댑터 → 사후 처리 → B·C층 행
run = adapt_watch_stream(messages, SessionMeta(user_id, kind, tz_offset_min, prescription_id, rpe_cr10, device), phone_events)
out = process_run_full(state, run, rx, prior_runs=all_prior_runs, algo_version="2026.09.11-1", processed_at=now)
# out.run_record / .segments_actual / .compliance / .condition / .metrics → (run_id, algo_version) upsert
# out.snapshots (detrain_adjust?, run_update) → insert ; out.current → user 1행 갈아끼움 ; out.report → run_reports
# report_ready_payload(out) → Kafka run.report.ready

# 4) 재처리(algo_change/all) 또는 감사: 로그 전체 재생
rebuilt = rebuild_outputs(user_id, as_of, profile, runs, prescriptions)   # .initial / .run_outputs / .retests / .final(rebuild)
```

같은 입력이면 같은 행이 나옵니다(`snapshot_id`는 uuid5로 결정적). `to_row()`는 DDL 컬럼 이름 그대로의 dict, JSON이 필요하면 `records.json_ready()`.
RPE는 기다리지 않습니다: RPE 없이 처리하고, 도착하면 같은 함수를 다시 호출해 같은 `algo_version`으로 덮어씁니다(`run_compliance.rpe_used`에 남음).

## 연결 확인 결과 (계산 층 ↔ 저장 설계)

| 지점 | 상태 |
|---|---|
| Row 클래스 필드 ↔ `sql/schema.sql` 컬럼 | 12개 테이블 모두 집합 일치 (`tests/test_records.py`) |
| `Prescription.requested_zone / zone` ↔ `prescriptions.zone / built_zone` | 매핑 함수 `prescription_rows` (C1 강등 시 둘이 다름) |
| `hr_quality` ok/low/none, `gps_quality` ok/low, `vdot_method` hr_ratio/staircase | DDL check 제약과 동일 값. v0.1의 `hr_baseline` 명칭은 `hr_ratio`로 변경 |
| `run_records.duration_s` = 활동 시간, `elapsed_s` = 벽시계 | `RunRecord.duration_s`도 활동 시간으로 정의(§2.2). sRPE·주간 시간은 이 값 사용 |
| `report_json` 골격 (verdict/summary/segments/splits/pauses/condition/level/next/data_notes/rpe) | 키 순서·타입 일치. `level.changed` = \|Δvdot\| ≥ 0.3, `condition`은 심박 품질 미달 시 label null |
| `runner_state_snapshots.source_kind` | test_init / run_update / retest / detrain_adjust / rebuild 전부 생성 경로 있음 |
| Kafka `run.report.ready` 페이로드 | 계약 required 키와 일치 (`tests/test_contracts.py`) |
| 워치 `state` enum, 폰 이벤트 `type` enum | 어댑터 상수와 계약 파일 동일 |

## 스펙·설계와 다르게 정한 것 · 없어서 정한 것

전부 코드 주석과 `config.py`에 `[H, 스펙 외]`로 표시했습니다.

| 항목 | 내용 |
|---|---|
| A2 픽스처 수치 | 스펙 §10 본문의 시나리오1 거리 5125.1m는 참조 구현(부록 A2) 실행값 5243.1m와 다름(T 2% 빠르면 거리 증가) → 테스트는 참조 구현 실행값. 본세트 완료율은 0.799(§10은 0.80), 시나리오3 점수 41.5(참조 41.7, 계획 페이스 반올림 차이) |
| `RunRecord.effort_start_s` | 6분/12분 테스트의 최대 노력 타이머 시작 시점(앱 타이머). 스펙 스키마에 없지만 d6/d12 추출에 필요 |
| 스플릿·정렬·판정의 시간축 | 활동 시간축(`t_active_s`). v0.1 벽시계 기준에서 전환. GPS 정지 감지로 pause가 추가될 수 있어 `t_active_s`는 항상 재계산 |
| 상태 지표 대상 구간(처방 없는 러닝) | 러닝 전체를 한 세그먼트로 보고 첫 90초 제외 [H]. 스펙은 처방 세그먼트만 정의 |
| planned 정렬의 한계 | 사용자가 구간을 일찍 바꿔도 알 수 없어 편차로 읽힘(§7.10-④). 판정 신뢰도 medium, 스트림 절단·수동 거리는 low |
| `time_unfilled` | 캡 적용 후 최종 남는 시간(C12 문구). 참조 구현의 캡 전 계산과 다름 — §6.5 표 (40,Z5) 2min→7min, (60,Z5) 19min→27min |
| 계단(§7.4-B) | EMA 없이 직접 적용(§10 "40.1 → 40.4 / 39.6"), 14일 상한은 적용. 완료율은 세그먼트 시간 기준(§7.10-④) |
| 주 경계 | 월~일, 사용자 로컬. 어댑터가 `session_start_ms`+`tz_offset_min`으로 `started_at`(로컬 naive)을 만들고 모든 날짜 로직이 이를 사용 |
| `runs` 파티셔닝 | PostgreSQL은 파티션 키가 PK에 포함돼야 해서 `run_id` 단일 PK + FK 구조로는 월 파티션 불가. DDL은 비파티션으로 두고 주석에 대안 명시 → 백엔드 결정(§9-5) |
| `zone_time_share` | 처방 러닝은 세그먼트 존(pct_vdot) 기준, 처방 없는 러닝은 스플릿 %HRmax 존 기준 [H] |
| `retest_in_week` | 초기 12분 테스트도 마커로 포함 |
| HRmax 갱신 조건 | 관측 최고 심박이 현재 `hrmax`(관측 또는 Tanaka)보다 높을 때만 |
| 걷기 판정 | 임계 = `max(WALK_SPEED_FLOOR_MPS 1.5, WALK_SPEED_RATIO 0.7 × 그 러닝의 시간 가중 중앙 속도)` [H]. R1의 `easy20_not_continuous` 플래그·능력 등급에 사용하며 R2·R3를 생략하지 않는다. 걷기를 포함해 20분 활동 시간을 채운 기록은 유효하고, 시간 미달은 재시도한다. |
| Z3 최소 본세트·스플릿 CV 부분창 | `Z3_MAIN_MIN_MIN 5`, `PACE_CV_WINDOW_S 10` [H] |
| `hr_quality` 판정 | 유효성(유효 측정 / 새 측정 ≥ `HR_VALID_RATIO_MIN`) AND 커버리지(유효 측정에서 `HR_COVERAGE_WINDOW_S` 10초 이내인 활동 시간 비율 ≥ `HR_COVERAGE_MIN` 0.80). 스펙은 "유효 샘플 비율 ≥ 80%"였는데 분모가 전체 샘플이면 실기기(심박 ~3초 갱신, 메시지 초당 3~4개)에서 0.3~0.4로 나와 항상 low가 된다. 어댑터와 `clean_hr`이 같은 정의를 쓴다 [H] |
| 거리 원천 | 기기 `DISTANCE_TOTAL` 원값(GPS+걸음 융합)을 그대로 쓴다(2026-09-11 확정). `distance_source="gps"`가 이 뜻이며 위치 궤적·속도 적분으로 재계산하지 않는다. 실기기 1회 캡처에서 GPS 경로 대비 +26~35% 편향, GPS 잠금 전 걸음 기반 누적(100초에 97 m), 잠금 점프(45 m/s)가 있었다. 모델 방어는 8 m/s 필터와 `gps_quality`뿐 → 앱은 `distance.source`(계약 권고 필드)를 채우고 6분·12분 테스트 타이머(`effort_start_s`)를 GPS 잠금 뒤에 시작해야 한다. 편향 보정 계수는 확정 거리 코스에서 측정한 뒤에만 추가. 픽스처(fixture-3)는 속도 적분 거리라 DISTANCE_TOTAL의 계단·점프를 재현하지 않는다 |
| 첫 ACTIVE 이전의 ENDING | 실기기 스트림의 첫 샘플이 이전 세션 잔여 상태 `ENDING`으로 온다(realdata seq 1). 세션 시작 전의 종료는 의미가 없으니 세션 전 메시지처럼 무시하고 `end_before_active_ignored` 플래그. `pause_before_active_ignored`와 같은 원칙 [H] |
| 꼬리 공백(마지막 ACTIVE 샘플 ~ ENDING) | 실기기는 마지막 배치와 ENDING 사이가 최대 30초대. ENDING의 거리·시각을 마지막 관측 샘플로 붙이고, 그 구간 거리 증가가 `GPS_STILL_SPEED_MPS`×공백보다 크면 활동, 아니고 `GPS_STILL_S` 이상이면 자동 일시정지. 거리 없으면 마지막 속도 외삽(`tail_extrapolated`), 공백 > 10초면 `trailing_gap:Ns`. 이전엔 이 구간이 버려져 12분 테스트가 "미완주"가 되고 일시정지 0건인데 `pause_total_s`가 찍히는 모순이 있었다 [H] |
| 필드별 복사본(`dist_stale`) | 실기기 스트림은 메트릭이 갱신될 때마다 메시지를 내고, 갱신 안 된 필드는 직전 객체(시각 포함)를 복사한다. 심박 전용 메시지의 거리 객체가 그 예. 거리 `calculatedAt`이 직전과 같으면 `dist_stale`로 표시해 위치 관측(속도·정지·8 m/s 제거)에서 빼고 `clean_gps`가 위치 샘플 사이 보간으로 채운다. 대표 시각은 새 측정 필드의 `sampledAt` 최댓값, 전부 복사본이면 중복으로 드롭(`duplicate_messages_dropped:N`). 이렇게 하지 않으면 `calculatedAt` 기준 시각이 중복되어 GPS 정제가 심박 샘플을 전부 버린다 [H] |

## 미결 (스펙 §12, 저장 설계 §9)

성별·안정시 심박·러닝 이력·기온·`heartRate.status`·케이던스·고도·세션 시작 메시지는 수집되지 않아 기본 처리로 두었습니다.
언덕 완화(`hilly=`)는 인자만 있고 altitude가 없어 비활성입니다. 워커 소유(백엔드 vs 데이터팀), 타임아웃 감시자, 리포트 구버전 보관, UUID v7 여부는 백엔드 설계자와 확정할 사항입니다.

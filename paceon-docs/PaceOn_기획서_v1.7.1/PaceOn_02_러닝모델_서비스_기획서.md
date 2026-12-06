# Pace On 러닝모델 서비스 기획서

> 배포본 버전: v1.7.1 / 기준일: 2026-09-11

이 문서는 기존 02번을 전면 교체한다. 아래 본문은 사용자 제공 서비스 가이드 전체이며 원문은 references/running_model_service_guide.md에 보존한다. 계산 명세는 보조 근거로만 읽는다. 사용자 지정에 따라 모델 동작·입출력·운영 규칙의 최우선 기준은 02번 running_model_service_guide다. 계산 명세·기존 문서·contracts·validation이 다르면 가이드에 맞춘다. references의 원문 우선순위 문장은 출처 기록이며 현재 기획의 우선순위가 아니다. 출처 문서의 코드 규모·134개 테스트·실기기 실측은 작성자 보고이며 이번 작업에서 재실행한 결과가 아니다. 저장 설계·실제 ai2 코드/스키마는 미제공이다.

본문의 계산·입출력을 전체 제품에 연결하는 추가 규칙과 문서 사이의 차이는 contracts/model-integration-contract.md에 명시한다. 그 문서는 미제공 모델 구현을 추정해 수정하지 않는다. 본문의 시간·상태·리포트·키 사전·운영·한계·미결·부록을 모두 적용 대상에 포함한다.

---

# PaceOn 러닝 모델 — 서비스·기능 명세 (기획·백엔드·프론트엔드 공용)

기준일 2026-09-11 · 대상 코드 `ai2/src/running_model` (스펙 v0.2, 저장 설계 v0.2 기준) · 문의: ai2 담당

이 문서는 러닝 모델이 **무엇을 하고, 무엇을 받고, 무엇을 내놓는지**를 각 팀 관점에서 설명한다.
계산 규칙의 근거와 상수의 출처는 [running_model_spec_v0.2.md](references/running_model_spec_v0.2.md), 테이블·토픽의 상세는 `running_data_storage_design_v0.2.md` (미제공, 상세 대조 대기)에 있다. 이번 통합 기획은 사용자 지정에 따라 이 서비스 가이드를 기준으로 하며, 다른 참조 문서가 다르면 이 가이드에 맞춘다. 원본의 다른 우선순위 문장은 references에 출처 기록으로만 보존한다.

| 팀 | 이 문서에서 먼저 볼 곳 |
|---|---|
| 기획 | §1 한 장 요약, §3 사용자 여정, §8 라벨 사전, §11 결정 필요 항목 |
| 백엔드 | §4 시스템 플로우, §5 입력 명세, §7.1 테이블, §7.6 Kafka, §9 운영 규칙, 부록 A 호출 순서 |
| 프론트엔드 | §7.2 `report_json`, §7.3 `state_json`, §7.4 처방, §8 라벨·플래그와 UI 처리 지침 |
| 워치·폰 앱 | §5.2~5.5 입력 계약과 앱이 지켜야 할 것 |
| 데이터 | §4 역할, §7.1 층 구분, §9 재처리 |

---

## 1. 한 장 요약

**무엇을 하는가.** 러너의 유산소 능력을 하나의 숫자(VDOT)로 추정하고, 그 숫자로 심박존·페이스 표와 오늘의 세션(처방)을 만들고, 러닝이 끝나면 "계획대로 뛰었나(컴플라이언스)"와 "오늘 몸 상태(심박 상태 지표)"를 판정하고, 러너 상태를 갱신한다. 28일마다 12분 테스트로 기준을 다시 잡는다.

**무엇이 아닌가.** 추천·제안("내일은 쉬세요")을 만들지 않는다. 사용자에게 보이는 문장을 만들지 않는다(키만 낸다). 저장·전송·스케줄링을 하지 않는다(I/O 없음). 실시간 코칭을 하지 않는다(러닝이 끝난 뒤 처리).

**네 가지 원칙.** 이 원칙이 각 팀의 설계를 결정한다.

| 원칙 | 뜻 | 다른 팀에 미치는 영향 |
|---|---|---|
| 로그가 진실 | 러너 상태는 언제든 원본 로그(워치 메시지·처방·설문)에서 다시 계산할 수 있는 파생값 | 원본(A층)은 절대 수정하지 않고 INSERT만. 상태는 스냅샷 이력 + 현재값 1행 |
| 순수 함수·결정적 | 같은 입력이면 같은 출력. 시계·난수·네트워크 없음 | 같은 러닝을 몇 번 처리해도 결과가 같다 → 멱등 upsert 가능. 스냅샷 ID도 결정적(uuid5) |
| 정책값은 config | 임계·상수는 코드에 박지 않고 `config.py` 한 곳. 각 값에 근거 등급(A/B/C/H) | `algo_version` + `config_hash`로 어떤 규칙으로 계산됐는지 행마다 남는다 |
| 문장 없음 | 리포트에는 라벨과 `reason_key`만. 문구·톤·페르소나는 앱 | 프론트는 키 → 문구 매핑을 소유한다(§8) |

**규모.** 표준 라이브러리만 쓰는 Python 3.12+ 패키지, 순수 함수 약 4,000줄, 단위 테스트 134개. 러닝 1회 사후 처리는 수십 ms.

---

## 2. 용어 사전

| 용어 | 뜻 | 사용자에게 보여도 되나 |
|---|---|---|
| **VDOT** | Daniels 공식의 유산소 능력 지표. 12분 테스트 거리 등에서 계산. 값 자체는 내부 지표 | 권장하지 않음. `race_equiv`(5K·10K 예상 기록)와 존 페이스로 번역해서 보여준다 |
| **vdot_band** | VDOT의 불확실 폭(±). 신뢰도가 높을수록 좁다 | 간접적으로(레벨 변화 여부 `level.changed`) |
| **vdot_calib** | 마지막 테스트로 고정한 기준 VDOT. 데일리 갱신은 여기서 ±2 이상 벗어나면 재테스트를 앞당긴다 | 아니오 |
| **HRmax** | 최대 심박. 12분 테스트 최고 심박(관측) 또는 나이 공식 208−0.7×나이(예측). `hrmax_source` | 존 표의 심박 범위로 |
| **존 Z1~Z5** | 강도 구간. 회복/편함/보통/힘듦/매우 힘듦 (Daniels E하단/E상단/M/T/I) | 예. 사용자가 선택하는 단위 |
| **처방(Prescription)** | 존 + 가용 시간 → 구간(세그먼트)별 시간·페이스·심박 표 | 예. 러닝 화면의 계획 |
| **세그먼트 라벨** | WU(워밍업)/E(편한)/M(마라톤)/T(역치)/I(인터벌)/jog(회복 조깅)/CD(쿨다운) | 예 |
| **활동 시간 vs 벽시계** | `duration_s`는 일시정지를 뺀 시간, `elapsed_s`는 시작~종료 벽시계. 스플릿·판정은 활동 시간 기준 | 둘 다 (총 시간 / 운동 시간) |
| **1분 스플릿** | 활동 시간 60초 단위의 페이스·평균 심박. 마지막 불완전 구간은 버림 | 예. 그래프 |
| **컴플라이언스** | 처방 대비 실제 페이스 판정. 점수 0~100과 라벨 4종. 심박은 판정에 쓰지 않음 | 예 |
| **상태 지표(condition)** | 같은 속도에서 심박이 평소 대비 얼마나 높았나. 라벨 4종. 판정이 아니라 "그날 몸 상태" | 예 (라벨만) |
| **hr_quality / gps_quality** | 그 러닝의 심박·거리 데이터 품질. low면 심박 기반 계산을 건너뜀 | `data_notes`로 "심박 데이터가 부족했어요" 식 안내 |
| **재테스트** | 28일마다 12분 테스트 1회로 VDOT·기준선을 다시 고정 | 예. `next_test_due_at` |
| **algo_version / config_hash** | 계산 규칙 버전(날짜-일련번호)과 정책값 해시. 모든 B·C층 행에 붙음 | 아니오 |
| **A/B/C층** | A 원본(불변), B 파생(재계산 가능), C 표시(앱이 읽는 JSON) | — |

---

## 3. 사용자 여정과 모델

```mermaid
flowchart TD
    A[가입: 나이·키·몸무게] --> B[초기 테스트 3회<br/>R1 편한 20분 → R2 6분 최대 → R3 12분 최대]
    B -->|R1 통과| C[모듈 A: 상태 초기화<br/>VDOT·HRmax·존·기준선·신뢰도]
    B -->|R1 걷기 3분 초과 또는 문진 양성| C2[입문자 분기<br/>R2·R3 생략, 신뢰도 low, 4~6주 뒤 12분 테스트]
    C --> D[데일리: 존 선택 + 가용 시간]
    C2 --> D
    D --> E[모듈 B·C: 처방<br/>구간별 시간·페이스·심박]
    E --> F[러닝 수행<br/>워치 스트림 + 폰 이벤트 + 사후 RPE]
    F --> G[모듈 D: 사후 처리<br/>컴플라이언스·상태 지표·VDOT 갱신·부하]
    G --> H[리포트 + 현재 상태 갱신]
    H --> D
    H -->|28일 경과 또는 VDOT 드리프트 ±2| I[12분 재테스트<br/>기준 재고정]
    I --> D
```

**초기 테스트 3회(모듈 A).** R1은 20분 편하게 달리기(걷기 3분 이하면 통과), R2는 6분 최대 노력, R3는 12분 최대 노력. 6분·12분 거리로 VDOT와 지속 능력(CS, D′)을, 12분 최고 심박으로 HRmax를, R1 심박과 12분 심박으로 개인 HR–VO2 기준선을 만든다. 세 테스트가 모두 있어야 정식 초기화가 된다. R1이 걷기로 판정되거나 문진(PAR-Q+)이 양성이면 최대 노력 테스트를 시키지 않고 R1의 심박·페이스에서 보수적으로 추정한다(신뢰도 low, 밴드 ±4).

**데일리(모듈 B·C).** 사용자는 존과 가용 시간만 정한다. 모델이 그 존의 %VDOT로 페이스를, HRmax 비율로 심박 타깃을 구해 세그먼트 표를 만든다. 질(Z4·Z5) 세션은 25분 미만이면 Z2로 강등되고, 총거리는 최근 30일 최장 거리의 1.1배를 넘지 않게 캡이 걸린다.

**러닝 후(모듈 D).** 러닝이 끝나면 30분 이내에 리포트가 나온다. RPE(주관적 강도 0~10)는 기다리지 않는다. 먼저 처리하고 RPE가 오면 같은 버전으로 다시 계산해 덮어쓴다.

**갱신 속도.** VDOT는 러닝 1회로 크게 움직이지 않는다. 심박 기반 추정은 EMA(α 0.15)로 섞고, 14일 누적 변화는 ±1.0으로 상한. 2주 이상 쉬면 주당 2%씩 감쇠(하한 90%)하고 재테스트를 잡는다. 사용자가 보는 "레벨 변화"는 |ΔVDOT| ≥ 0.3일 때만 `level.changed=true`.

---

## 4. 시스템 플로우와 역할

```mermaid
sequenceDiagram
    participant W as 워치 앱
    participant P as 폰 앱
    participant API as api-app
    participant K as Kafka
    participant WK as 사후 처리 워커<br/>(running_model 호출)
    participant DB as PostgreSQL (B·C층)
    participant L as 레이크 (A층 시계열)

    P->>API: 처방 요청 (존, 가용 시간)
    API->>WK: build_session(state)
    WK->>DB: prescriptions / prescription_segments
    API-->>P: 처방 표
    W->>P: RUN_METRICS_BATCH (초당 3~4 메시지)
    P->>API: POST /runs/{id}/chunks (멱등 키 run_id+chunk_id)
    API->>K: run.raw (검증 없이 즉시)
    K->>L: 데이터팀 싱크 → Parquet
    P->>API: 종료 보고 (또는 10분 타임아웃)
    API->>K: run.ended
    K->>WK: run.ended
    WK->>L: raw_uri 로 원문 읽기
    WK->>WK: adapt_watch_stream → process_run_full
    WK->>DB: run_records·segments·compliance·condition·metrics<br/>runner_state_snapshots·runner_state_current·run_reports (멱등 upsert)
    WK->>K: run.report.ready
    K-->>P: 알림 → 리포트 화면 (run_reports.report_json)
    P->>API: RPE 입력
    API->>K: run.reprocess(rpe_arrived)
    K->>WK: 같은 algo_version 으로 재계산·덮어쓰기
```

| 역할 | 담당 | 이 문서 기준으로 해야 할 일 |
|---|---|---|
| 워치 앱 | 워치 팀 | §5.2 메시지 형식으로 스트림 전송. §5.5 체크리스트 준수 |
| 폰 앱 | 프론트 | 묶음 업로드, 구간 이벤트 기록(§5.3), RPE 수집, 리포트·상태 JSON 렌더(§7.2~7.4), 키→문구 매핑(§8) |
| api-app | 백엔드 | 묶음 수신·`run.raw` 발행, 종료 감지·`run.ended`, 처방 API, RPE 수신·`run.reprocess` |
| 사후 처리 워커 | 백엔드(권장) 또는 데이터팀 — 저장 설계 §9-1 미확정 | `run.ended`/`run.reprocess` 소비 → 원문 읽기 → 패키지 호출 → B·C층 upsert → `run.report.ready`. 부록 A |
| RDB(B·C층) | 백엔드 | `sql/schema.sql` DDL. 멱등 키·현재값 갈아끼우기 규칙(§9) |
| 레이크(A층) | 데이터팀 | 원문 시계열 보관, 재처리 시 원문 제공, 심박 컬럼 단독 삭제 배치 |
| 모델 | ai2 | 순수 함수 패키지, 스펙·config·테스트. 위 어느 것도 직접 하지 않음 |

---

## 5. 입력 명세

### 5.1 사용자 프로필 (`UserProfile`)

| 필드 | 필수 | 용도 | 비고 |
|---|---|---|---|
| `user_id` | 예 | 키 | |
| `age` | **예** | HRmax 예측(Tanaka), 12분 최고 심박이 없을 때의 유일한 HRmax 원천 | 현재 픽스처의 `age: null`은 처리 불가. 가입 시 필수 수집 |
| `height_cm`, `weight_kg` | 예 | BMI(≥30이면 `bmi_high` 플래그) | 몸무게는 칼로리 표시에 쓸 수 있으나 현재 미사용 |
| 성별, 안정시 심박, PAR-Q+ 7문항, 러닝 이력 | 아니오(미결) | 스펙 §12 | PAR-Q+는 최대 노력 테스트의 안전 게이트라 **필수 추가 권고** |

### 5.2 워치 메시지 (`contracts/watch_message.schema.json`)

메시지 하나 = 워치 상태 한 시점의 스냅샷. 필드마다 자기 측정 시각이 있다.

```json
{ "sessionId": "run_id 와 1:1", "sequence": 123, "sentAt": 1789000000100, "state": "ACTIVE",
  "heartRate": { "value": 148, "sampledAt": 1789000000000 },
  "pace":      { "secondsPerKm": 403,  "sampledAt": 1789000000000 },
  "speed":     { "metersPerSecond": 2.48, "sampledAt": 1789000000000 },
  "distance":  { "meters": 1240.5, "calculatedAt": 1789000000000 } }
```

`state` 11개: `PREPARING`, `USER_STARTING`, `ACTIVE`, `USER_PAUSING`, `USER_PAUSED`, `USER_RESUMING`, `AUTO_PAUSING`, `AUTO_PAUSED`, `AUTO_RESUMING`, `ENDING`, `ENDED`. 폰이 워치 메시지를 묶음(`RUN_METRICS_BATCH`, ISO 시각 `capturedAt`)으로 보내면 api-app 또는 워커가 위 형식(epoch ms)으로 옮긴다. 시각은 **기기 시각이 진실**이고 서버 수신 시각은 지연 측정에만 쓴다.

**실기기(갤럭시 워치 SM-R860)에서 확인된 특성과 모델의 처리.** 워치·폰·백엔드가 알아야 할 사실이다.

| 실기기 특성 | 모델 처리 | 앱이 할 일 |
|---|---|---|
| 메트릭이 갱신될 때마다 메시지가 나가고(초당 3~4개), 갱신되지 않은 필드는 직전 객체를 시각까지 복사해 온다. 심박은 약 3초에 한 번 새 값 | 같은 `sampledAt`/`calculatedAt`은 복사본으로 표시(`hr_stale`, `dist_stale`)해 측정에서 제외. 전부 복사본이면 중복으로 드롭 | 그대로 보내도 됨. 값을 채우거나 지우지 말 것 |
| 첫 샘플이 이전 세션의 잔여 상태 `ENDING`으로 옴 | 세션 시작(첫 ACTIVE) 전의 종료는 무시(`end_before_active_ignored`) | 세션 시작 시 상태 초기화 권장 |
| 러닝을 멈춰도 종료 `ENDING`이 오지 않는 경우 | 마지막 샘플을 끝으로 보고 `session_truncated`. 폰 타임아웃(마지막 묶음 후 10분)으로 `run.ended` | 종료 시 ENDING/ENDED 전송 |
| 마지막 배치와 ENDING 사이 10~36초 공백 | ENDING의 거리·시각을 마지막 관측으로 사용. 이 구간을 버리면 12분 테스트가 미완주가 됨 | ENDING에 최종 거리 포함 |
| 20~46초 전송 공백 | 스플릿 거리는 보간, 심박 커버리지에 반영 | 배치 플러시 간격 확인 |
| GPS 잡히기 전 100초간 걸음 기반 거리 누적(97 m), 잠금 순간 거리 점프 | 8 m/s 초과 증분 제거 후 5% 이상이면 `gps_quality=low` | **테스트 타이머는 GPS 잠금 뒤 시작**(`effort_start_s`), `distance.source` 채우기 |
| `DISTANCE_TOTAL`이 GPS 경로 대비 +26~35% (1회 캡처) | 거리 원천은 DISTANCE_TOTAL 원값으로 확정, 보정하지 않음 | 확정 거리 코스에서 편향 재검증 필요(§11) |
| `PREPARING` 상태 없이 바로 ACTIVE | `pre_run_hr` 없음 | 시작 전 대기 상태 전송 시 안정시 심박 대용으로 활용 |

### 5.3 폰 이벤트 (`contracts/phone_event.schema.json`)

`{ run_id, t_ms, type, segment_idx, payload }`. `type` ∈ `segment_start`, `segment_end`, `user_skip_segment`, `user_end_early`, `app_background`, `app_foreground`. 가이드 세션에서 구간 전환 시각을 폰이 기록하면 컴플라이언스 정렬이 `events`(신뢰도 high)가 되고, 없으면 계획 시간으로 잘라 `planned`(medium)가 된다.

### 5.4 세션 메타 (`SessionMeta`) — 스트림에 없어서 워커가 채워 넘기는 값

| 필드 | 출처 | 비고 |
|---|---|---|
| `user_id` | api-app | |
| `kind` | 앱이 세션 시작 시 지정 | `test_easy20` / `test_6min` / `test_12min` / `daily` / `retest_12min` |
| `tz_offset_min` | 사용자 시간대 | 주간 집계·날짜 로직의 기준. 없으면 UTC로 계산되어 주 경계가 어긋남 |
| `prescription_id` | 가이드 세션이면 | 없으면 자유 러닝(컴플라이언스 없음) |
| `rpe_cr10` | 사후 RPE 0~10 | 없어도 처리. 도착 시 재처리 |
| `device` | 기기 모델, 심박 센서 종류, `distance_source`(gps/steps/manual) | 트레드밀 수동 거리는 `manual` → 페이스 판정 생략 |
| `effort_start_s` | 6분·12분 테스트의 타이머 시작 시각(활동 초) | 기본 0 = 기록 전체가 노력 구간. **GPS 잠금 뒤 시작한 시각을 넣어야 함** |

### 5.5 워치·폰 앱 체크리스트

1. 세션 시작 시 `PREPARING` → `USER_STARTING` → `ACTIVE` 상태를 순서대로 보낸다. 시작 전 심박이 `pre_run_hr`가 된다.
2. 종료 시 `ENDING`(최종 거리 포함) → `ENDED`를 보낸다. 없으면 10분 타임아웃까지 리포트가 지연된다.
3. 6분·12분 테스트는 GPS 잠금 후 타이머를 시작하고 그 시각을 `effort_start_s`로 넘긴다. 노력 구간에 일시정지가 있으면 테스트 무효.
4. 가이드 세션은 자동 일시정지를 끄는 것을 권장한다(회복 조깅 중 정지가 계획 시계를 어긋나게 함).
5. 구간 전환·건너뛰기·조기 종료를 폰 이벤트로 기록한다.
6. RPE는 러닝 직후 화면에서 받되, 미입력이어도 리포트는 먼저 나간다(`rpe.asked=true`로 표시).
7. 계약의 권고 필드 `distance.source`, `heartRate.status`, `cadence`를 채울 수 있으면 채운다(각각 GPS 전 구간 표시, 센서 탈락 제거, 케이던스 락 필터에 쓰인다).

---

## 6. 기능 명세 — 모듈별

### 6.1 워치 어댑터 (스트림 → `RunRecord`)

메시지를 `sequence` 순으로 읽어 세션 경계·일시정지·샘플·품질을 만든다.

| 규칙 | 내용 |
|---|---|
| 세션 경계 | 첫 `ACTIVE` = 시작, 첫 `ENDING` = 끝. 시작 전 PAUSE·ENDING은 무시 + 플래그 |
| 일시정지 | 첫 `*_PAUSING`부터 다음 `ACTIVE` 직전까지 1개. `user` / `auto` |
| 복사본 | 필드 시각이 직전과 같으면 복사본. 심박은 `hr_stale`, 거리는 `dist_stale`(위치 관측 아님, 보간 대상), 속도·페이스는 None. 전부 복사본이면 메시지 드롭 |
| 심박 무효 | 40~220 밖, 초당 15 bpm 초과 점프 → None + 플래그 |
| 심박 품질 | 유효성(유효/새 측정 ≥ 80%) **그리고** 커버리지(유효 측정에서 10초 이내인 활동 시간 ≥ 80%) → `ok`, 아니면 `low`, 필드 없으면 `none` |
| 꼬리 공백 | ENDING의 거리·시각을 마지막 관측으로 붙임. 거리 증가가 0.3 m/s×공백보다 크면 활동, 아니고 10초 이상이면 자동 일시정지 |
| 전송 품질 | `sequence` 유실 > 5% → `transport_quality_low` |

출력 `RunRecord`: 샘플(활동 시간축 포함)·일시정지·거리·시간·품질·플래그. 생성 후 수정하지 않는다.

### 6.2 모듈 A — 초기 테스트 → 러너 상태

| 항목 | 규칙 |
|---|---|
| 필요한 러닝 | `test_easy20`(R1) 필수. R1 통과 시 `test_6min`(R2)·`test_12min`(R3) 필수 |
| R1 통과 | 활동 20분 이상(허용 −15초) **그리고** 걷기 3분 이하. 걷기 = 속도 < max(1.5 m/s, 그 러닝 중앙 속도×0.7) |
| 테스트 유효 | 노력 구간(6분/12분) 완주(허용 −15초), 구간 내 일시정지 없음. 아니면 `TestInvalidError` → 해당 회차 재측정 |
| VDOT | 6분·12분 각각의 VDOT 평균. 차이 > 2.5면 `vdot_mismatch` |
| HRmax | 12분 중 10초 이상 지속된 최고 심박(관측). 심박 품질 low면 나이 공식(예측) |
| 기준선 | (12분 최고 심박, 12분 VO2)와 (R1 5분 이후 평균 심박, R1 VO2) 두 점 직선. 데일리 심박 기반 갱신과 상태 지표의 기준 |
| 지속 능력 | CS(임계 속도)·D′, Cooper VO2max — 표시용, 처방에 쓰지 않음 |
| 신뢰도 | 품질 외 플래그 0개 high(밴드 ±1.5) / 1개 medium(±2.5) / 2개 이상 low(±4.0) |
| 티어 | VDOT < 30 beginner, 30~45 intermediate, > 45 advanced. R1 실패면 beginner |
| 입문자 분기 | R1 실패 또는 문진 양성: R2·R3 없이 R1 심박으로 Swain 추정(63~92 %HRmax 범위 내), 심박 없으면 VDOT 28. 신뢰도 low. 4~6주 뒤 12분 테스트 |
| 재테스트 | `test_12min`/`retest_12min` 1회로 VDOT·기준선·HRmax 재고정. 14일 변화 원장 초기화 |

### 6.3 모듈 B — 심박존

| 존 | 라벨 | %VDOT | %HRmax | Daniels |
|---|---|---|---|---|
| Z1 | 회복 | 59~66 | 65~72 | E 하단 |
| Z2 | 편함 | 66~74 | 72~79 | E 상단 |
| Z3 | 보통 | 75~84 | 80~89 | M |
| Z4 | 힘듦 | 83~88 | 88~92 | T |
| Z5 | 매우 힘듦 | 95~100 | 97~100 | I |

사용자별 존 표(페이스 범위·심박 범위)는 `state_json.zones`에 들어 있다. 프론트는 이 배열을 그대로 그린다.

### 6.4 모듈 C — 세션 빌더 (존 + 가용 시간 → 처방)

입력: 존(Z1~Z5), 가용 시간(분), 러너 상태. 출력 `Prescription`: 세그먼트 목록(라벨·분·페이스·%VDOT·심박 타깃), 총 시간·거리·평균 페이스, 캡 여부, 플래그, 신뢰도, `algo_version`·`config_hash`.

| 규칙 | 내용 | 플래그 |
|---|---|---|
| C1 최소 시간 | Z4·Z5는 25분 미만이면 Z2로 빌드 (`requested_zone`≠`zone`) | `insufficient_time_for_quality→built_as_Z2` |
| Z3 본세트 | M 구간 5분 미만이면 Z2로 | `insufficient_time_for_Z3→built_as_Z2` |
| 구성 | Z1·Z2: E 단일. Z3: WU 5~8 + M + CD 5. Z4: WU 8~12 + T(연속 ≤20분 또는 크루즈 3회) + CD. Z5: WU 8~15 + I 3~4분×n(회복 조깅 2~3분) + CD 7~10 | |
| I 총량 | ≤ min(10 km, 지난주 거리×8%), 하한 2 km | `I_volume_capped:n->m` |
| 거리 캡 | 총거리 ≤ 최근 30일 최장×1.10. 세션 모양 유지하며 축소 | `session_distance_capped:a->b km`, `reps_reduced` |
| 남는 시간 | 캡 후 0.5분 초과로 남으면 | `time_unfilled:Nmin` (채우기는 앱 결정) |
| 주간 증가 | 이번 주 거리가 지난주의 120% 초과 | `weekly_increase_gt_20pct` (소프트) |

프론트 표시 원칙: `zone`(실제 빌드된 존)과 `requested_zone`(사용자 선택)이 다르면 그 이유(플래그)를 알려야 한다. 거리 캡이 걸렸으면 "부상 예방을 위해 줄였다"는 취지의 안내가 필요하다(문구는 기획).

### 6.5 모듈 D — 사후 처리

```
정제·품질 → 활동 시간축 스플릿 → 세그먼트 정렬·컴플라이언스 → 심박 상태 지표
→ VDOT 추정 → EMA·14일 상한 → HRmax → 거리·부하 → 플래그·신뢰도 → 재테스트 일정
```

**정제·품질.** 심박은 어댑터 판정을 따른다. 거리는 8 m/s 초과 증분 제거(≥ 5%면 `gps_quality=low`), 0.3 m/s 미만 10초 이상 정지는 자동 일시정지. 복사본 샘플은 위치 샘플 사이를 보간해 채운다.

**컴플라이언스(이 문서 §6.5, 계산 명세 §7.10) — 페이스만 판정, 심박은 쓰지 않는다.**

| 라벨 | 허용 페이스(빠른/느린) | 완료율 하한 |
|---|---|---|
| WU / CD | −3% / +15% | 80% |
| E | −3% / +10% | 90% |
| M / T | ±4% | 90% |
| I | ±5% | 90% |
| jog | 판정 안 함 | — |

세그먼트 점수 = 100 − 50×(초과량/허용폭). 세션 점수 = 본세트 0.7 + WU·CD 0.3 (계획 분 가중). 라벨: 본세트 완료율 < 60% → **미완료**; 점수 ≥ 85(완료율 ≥ 90%) → **계획대로**; ≥ 70 → **대체로**; 그 외 → **벗어남**. 방향 태그: `too_fast`, `too_slow`, `cut_short`(본세트 완료율 < 90%), `paused_often`(본세트 수동 정지 ≥ 2). 신뢰도: 폰 이벤트 정렬 high, 계획 시간 정렬 medium, 스트림 절단·수동 거리는 한 단계 더 낮음.

**심박 상태 지표(이 문서 §6.5, 계산 명세 §7.11) — 판정이 아닌 "그날 상태".** 각 세그먼트 첫 90초를 제외한 구간에서, 실제 심박 / 기준선이 예측한 심박의 중앙값 = `hr_cost_ratio`. 60샘플 이상일 때만 산출.

| 라벨 | 조건 | `reason_key` | 패시브 VDOT |
|---|---|---|---|
| 낮음 | 비율 ≤ 0.97 | `hr_below_usual` | 반영 |
| 평소 수준 | ≤ 1.02 | `hr_as_usual` | 반영 |
| 조금 높음 | ≤ 1.05 | `hr_slightly_above_usual` | 반영 |
| 높음 | > 1.05 또는 후반 효율 하락(디커플링) > 5% | `hr_well_above_usual` / `hr_drift_high` | **제외** (그날 심박은 능력 추정에 쓰지 않음) |
| (없음) | 심박 없음 / 품질 low / 기준선 없음 / 샘플 부족 | `no_hr` / `hr_quality_low` / `no_baseline` / `insufficient_steady_hr` | — |

**VDOT 갱신 — 두 경로.**

| 경로 | 조건 | 계산 | 상한 |
|---|---|---|---|
| `hr_ratio` | 심박 ok + 기준선 있음 + 상태 '높음' 아님 + steady 스플릿 ≥ 5 | 스플릿별 VO2(속도)/기준선 VO2(심박) 중앙값 × `vdot_calib` → EMA α 0.15 | 14일 누적 ±1.0, 밴드 ×0.95 축소(하한 ±0.5) |
| `staircase` | 심박 없음/low **이고** Z4·Z5 처방 세션 | 성공(페이스 편차 ≤ 2%, RPE ≤ 6) +0.3 / 실패(완료율 < 90% 또는 편차 > 5% 또는 RPE ≥ 9) −0.5 | 14일 누적 ±1.0 |
| 갱신 없음 | 그 외 | `no_update:<사유>` 플래그 | |

steady 스플릿: 시작 5분 이후, 일시정지 없음, 페이스 변동계수 < 8%, 심박 63~92 %HRmax. 패시브 추정이 `vdot_calib`에서 ±2 이상 벗어나면 재테스트를 당일로 당긴다(`passive_drift_gt_2`).

**그 외.** HRmax는 10초 지속 최고 심박이 현재값보다 높으면 갱신(≤ 220). 거리·부하: 최근 30일 최장, 주간 거리(월~일, 사용자 시간대), 편한(RPE ≤ 4) 최장, 7일 TRIMP·sRPE, ATL/CTL. 플래그: 주간 20% 초과 증가, 48시간 내 고강도 연속(`hard_within_48h`), 재테스트 기한(`retest_due` 28일, `retest_overdue` 56일). 공백 14일 이상이면 감쇠 적용(`detraining_applied:Nw`).

---

## 7. 출력 명세

### 7.1 저장 테이블 (B·C층, `sql/schema.sql`)

| 테이블 | 층 | 키 | 내용 | 주 소비자 |
|---|---|---|---|---|
| `prescriptions`, `prescription_segments` | A(불변) | `prescription_id` | 처방 원문(요청 존·빌드 존·세그먼트·`state_snapshot`·버전) | 앱 러닝 화면, 사후 처리 |
| `run_records` | B | `(run_id, algo_version)` | 러닝 요약: 시간·거리·페이스·심박·일시정지·품질·플래그 | 앱 목록, 통계 |
| `run_segments_actual` | B | `(run_id, algo_version, segment_idx)` | 세그먼트별 계획 vs 실제·편차·완료율·합격 | 리포트 |
| `run_compliance` | B | `(run_id, algo_version)` | 점수·라벨·태그·정렬 방식·사용된 RPE | 리포트, 통계 |
| `run_condition` | B | `(run_id, algo_version)` | 심박 비용 비율·디커플링·라벨·제외 여부·사유 | 리포트, 통계 |
| `run_metrics` | B | `(run_id, algo_version)` | sRPE·TRIMP·패시브 VDOT·방법·steady 개수 | 배치, 추천 모델 |
| `runner_state_snapshots` | B | `snapshot_id`(uuid5, 결정적) | 상태 이력. `source_kind` ∈ test_init / run_update / retest / detrain_adjust / rebuild | 감사, 추세, 재구성 |
| `runner_state_current` | C | `user_id` 1행 | `state_json` — 앱이 그대로 그리는 현재 상태 | **앱** |
| `run_reports` | C | `(run_id, algo_version)` | `report_json` — 앱이 그대로 그리는 러닝 리포트 | **앱** |
| `user_stats_weekly` | B | `(user_id, week_start, algo_version)` | 주간 집계(세션·거리·존 시간·컴플라이언스·상태·VDOT 변화) | 추세 탭 |
| `model_versions` | 운영 | `algo_version` | `config_hash`, `config_json` | 재처리·감사 |

1초 샘플과 1분 스플릿은 RDB에 넣지 않는다. 스플릿은 `report_json.splits` 배열에, 원문은 레이크에 있다.

### 7.2 `report_json` — 러닝 리포트 (프론트)

앱은 계산 없이 그린다. `null`은 "산출 안 됨"이며 그 이유가 `data_notes` 또는 `condition.reason_key`에 있다.

| 경로 | 타입 | 뜻 | UI 지침 |
|---|---|---|---|
| `verdict.label` | `계획대로`/`대체로`/`벗어남`/`미완료`/null | 컴플라이언스 라벨. null = 처방 없는 자유 러닝 | 헤드라인. null이면 판정 영역 숨김 |
| `verdict.score` | 0~100 / null | 세션 점수 | 보조 표시 또는 숨김(기획 결정) |
| `verdict.reason_keys` | 키 배열 | `all_segments_in_range`, `segments_partially_out_of_range`, `main_set_incomplete`, `too_fast`, `too_slow`, `cut_short`, `paused_often`, `no_prescription` | 키→문구 매핑 |
| `verdict.tags` | 배열 | 방향 태그 | 칩 |
| `summary` | 객체 | `distance_m`, `duration_s`(활동), `elapsed_s`(벽시계), `avg_pace_sec_km`, `avg_hr` | 상단 요약 |
| `segments[]` | 배열 | `idx, label, zone, planned_min, actual_min, planned_pace, actual_pace, tol[빠름,느림], pace_dev, completion, passed, avg_hr` | 계획 vs 실제 표. `passed=null`은 판정 대상 아님(jog) |
| `splits[]` | 배열 | `min`(1부터), `pace`, `hr`, `segment_idx` | 페이스·심박 그래프. 값 null은 결측 |
| `pauses[]` | 배열 | `start_active_s, duration_s, type(user/auto)` | 그래프 마커 |
| `condition` | 객체 | `label`(4종/null), `hr_cost_ratio`, `decoupling_pct`, `excluded_from_vdot`, `reason_key` | 라벨만 노출 권장. 비율 숫자는 노출 비권장 |
| `level` | 객체 | `vdot_before/after`, `band`, `changed`, `method`(hr_ratio/staircase/null), `race_equiv_before/after`{5k,10k 초} | VDOT 대신 예상 기록 변화로 표시. `changed=false`면 "유지" |
| `next` | 객체 | `max_session_km`, `week_km`, `week_sessions`, `next_test_due`, `days_to_test` | 다음 세션 안내·재테스트 카운트다운 |
| `data_notes[]` | 키 배열 | `hr_quality_low/none`, `gps_quality_low`, `alignment_planned`, `distance_manual`, `rpe_missing`, `session_truncated`, `transport_quality_low`, `distance_non_monotonic`, `no_update:*`, `detraining_applied:*`, `vdot_rate_limited` | 데이터 안내 배너. 개발 상세는 숨김 |
| `rpe` | 객체 | `value`, `asked`(true면 아직 미입력) | `asked=true`면 RPE 입력 유도 |

### 7.3 `state_json` — 현재 상태 (프론트)

| 경로 | 뜻 | UI 지침 |
|---|---|---|
| `vdot`, `vdot_band`, `vdot_calib` | 능력 지표와 불확실 폭 | 직접 노출 비권장 |
| `tier`, `confidence` | beginner/intermediate/advanced, high/medium/low | 티어 배지. confidence low면 "테스트로 정확도를 높이세요" 유도 |
| `flags[]` | 상태 플래그(§8) | `retest_due`, `retest_overdue` 등만 사용자 안내로 변환 |
| `hrmax`, `hrmax_source` | observed/predicted | predicted면 "12분 테스트로 실측 가능" 안내 |
| `zones[]` | `zone, label, daniels, pace_sec_km[느림,빠름], hr_bpm[lo,hi]/null` | 존 선택 화면의 표. `hr_bpm` null이면 심박 열 숨김 |
| `race_equiv` | 1k/3k/5k/10k/half/full 예상 초 | 레벨 표현의 주 수단 |
| `cooper_vo2max`, `cs_pace_sec_km` | 표시용 참고값 | 선택 |
| `longest_30d_km`, `max_session_km` | 30일 최장, 오늘 처방 상한(×1.1) | 세션 길이 안내 |
| `weekly_km_prev/cur`, `comfortable_km` | 주간 거리, 편한 최장 | 홈 카드 |
| `load` | `trimp_edwards_7d, srpe_7d, atl, ctl, weekly_change_pct` | 추세 탭. ACWR은 의도적으로 없음 |
| `last_test_at`, `next_test_due_at`, `days_to_test` | 테스트 일정 | 카운트다운 |

### 7.4 처방 (`prescriptions` + `prescription_segments`)

러닝 화면은 세그먼트 배열(`label, minutes, pace_sec_km, pct_vdot, hr_bpm`)을 순서대로 안내한다. `hr_bpm`은 HRmax가 없으면 null. `zone`과 `requested_zone`이 다르거나 `capped=true`, `flags`에 캡·강등이 있으면 사용자에게 이유를 안내한다. `state_snapshot`은 처방 시점의 상태 요약(감사용).

### 7.5 `user_stats_weekly` (추세 탭)

주(월~일, 사용자 시간대)별: `sessions`, `distance_km`, `duration_min`, `zone_time_share`(처방 러닝은 세그먼트 존, 자유 러닝은 %HRmax 존 기준), `compliance_rate`, `compliance_counts`, `condition_counts`, `vdot_week_end`, `vdot_delta`, `pace_at_easy_hr_sec_km`(Z2 심박대의 페이스, 체력 추세의 핵심 지표), `longest_30d_km_week_end`, `retest_in_week`, `srpe_load_sum`.

### 7.6 Kafka 페이로드 (`contracts/*.schema.json`)

| 토픽 | 생산 → 소비 | 페이로드 |
|---|---|---|
| `run.raw` | api-app → 데이터팀 싱크 | `{run_id, user_id, chunk_id, seq_from, seq_to, messages[], received_at}` |
| `run.ended` | api-app / 타임아웃 감시자 → 워커 | `{run_id, user_id, ended_at, reason: phone_ended\|timeout}` |
| `run.reprocess` | api-app(RPE·늦은 묶음) / 배치(알고리즘 변경) → 워커 | `{run_id, reason: rpe_arrived\|late_chunk\|algo_change\|manual, algo_version}` |
| `run.report.ready` | 워커 → 알림·데이터팀 | `{run_id, user_id, algo_version, label}` (label = 컴플라이언스 라벨 또는 null) |

---

## 8. 라벨·플래그·키 사전과 UI 처리 지침

**사용자에게 번역해서 보여줄 것**

| 종류 | 값 | 권장 처리 |
|---|---|---|
| 컴플라이언스 라벨 | 계획대로 / 대체로 / 벗어남 / 미완료 | 헤드라인 |
| 방향 태그 | too_fast / too_slow / cut_short / paused_often | 칩. 두 개 이상 가능 |
| 상태 라벨 | 낮음 / 평소 수준 / 조금 높음 / 높음 | 카드. '높음'은 "오늘은 능력 평가에서 제외" 취지 |
| 상태 미산출 사유 | no_hr / hr_quality_low / no_baseline / insufficient_steady_hr | 카드 대신 짧은 안내 |
| 레벨 | `level.changed` + `race_equiv` 변화 | "유지" / "상승" / "하락" |
| 데이터 안내 | hr_quality_low, gps_quality_low, rpe_missing, session_truncated, alignment_planned | 배너 한 줄 |
| 처방 플래그 | insufficient_time_for_quality→built_as_Z2, insufficient_time_for_Z3→built_as_Z2, session_distance_capped, I_volume_capped, reps_reduced, time_unfilled, weekly_increase_gt_20pct | 처방 화면 안내 |
| 상태 플래그(사용자용) | retest_due, retest_overdue, detraining_applied:Nw, hard_within_48h, weekly_increase_gt_20pct, easy20_not_continuous, vdot_default_beginner | 홈 카드 안내 |

**사용자에게 보이지 않는 것(운영·감사용)**

| 종류 | 값 |
|---|---|
| 어댑터 플래그 | hr_jump, hr_out_of_range, speed_artifact, pace_speed_mismatch, distance_non_monotonic, distance_increased_while_paused, pause_before_active_ignored, end_before_active_ignored, active_after_end_ignored, transport_quality_low, duplicate_messages_dropped:N, time_reversal_reordered, trailing_gap:Ns, tail_extrapolated, unknown_state:X |
| 초기화 유효성 플래그 | vdot_mismatch, pacing_fail_12, submax_rpe, submax_hr, d_prime_out_of_range, easy_not_easy, hr_low, gps_low, bmi_high, parq_positive |
| 갱신 플래그 | no_update:no_hr_and_no_quality_prescription / insufficient_steady_splits / condition_high / staircase_neutral / no_quality_main_set, vdot_rate_limited, passive_drift_gt_2, hrmax_updated:a->b, decoupling_gt_5pct, compliance:*, condition:*, alignment:* |

문구·톤·페르소나는 이 문서의 범위 밖이다. 키 이름은 `algo_version`이 바뀌어도 유지하는 것을 원칙으로 하고, 새 키가 생기면 이 표에 먼저 추가한다.

---

## 9. 운영 규칙 (백엔드·데이터)

1. **A층은 INSERT만.** 예외는 `runs`의 `rpe_cr10`·`ended_at`·`ingest_status`·`raw_uri`처럼 "아직 도착하지 않은 사실을 채우는" UPDATE.
2. **B·C층은 멱등 upsert.** 키는 `(run_id, algo_version)` 또는 `(user_id, as_of)`. 같은 버전이면 덮어쓰기, 새 버전이면 새 행. 같은 입력이면 `snapshot_id`까지 같다.
3. **러너 상태는 스냅샷 추가 + 현재값 갈아끼우기.** 상태를 UPDATE하는 코드 경로는 없다. 현재값은 캐시라 언제든 스냅샷에서 복구.
4. **RPE는 기다리지 않는다.** `run.ended`에서 처리 → RPE 도착 시 `run.reprocess(rpe_arrived)` → 같은 `algo_version`으로 덮어쓰기. `run_compliance.rpe_used`에 사용된 값이 남는다.
5. **재처리.** `rebuild_outputs(user_id, as_of, profile, runs, prescriptions)`가 로그를 시간순 재생해 모든 B·C층 행을 다시 만든다. 알고리즘 변경 시 새 `algo_version`으로 전체 사용자 배치.
6. **무효 테스트 처리.** 12분 재테스트가 `TestInvalidError`(미완주·일시정지 포함)이면 그 회차는 재측정 대상이다. 현재 `rebuild_outputs`는 이 예외로 전체 재생을 중단하므로, 워커는 해당 러닝을 `test_sessions.status=invalid`로 표시하고 건너뛰는 처리를 바깥에서 해야 한다(모델 쪽 개선 예정 항목).
7. **타임아웃.** 마지막 묶음 후 10분 동안 ENDING이 없으면 감시자가 `run.ended(reason=timeout)`. 이 경우 리포트에 `session_truncated`가 붙는다.
8. **시간.** 저장은 UTC. 주간 집계·날짜 로직은 `tz_offset_min`으로 사용자 로컬 월~일. 워치 시각이 진실.
9. **버전.** `algo_version` 형식 `YYYY.MM.DD-N`. `model_versions`에 `config_json`을 같이 저장해 나중에 그 규칙으로 재계산할 수 있게 한다.
10. **삭제.** 사용자 삭제 → RDB 행 + 레이크 파티션 정리. 심박 동의 철회 시 원문의 심박 컬럼만 널링하는 배치 필요.

---

## 10. 검증 현황과 알려진 한계

| 검증 | 결과 (2026-09-11) |
|---|---|
| 단위 테스트 | 134개 통과. 스펙 §10 고정값(러너 A), 부록 A2 픽스처, 모듈 경계, Row↔DDL 컬럼 대조, 계약 enum 대조 |
| 실기기 형식 픽스처 40세션(free30·easy20·sprint6·sprint12 각 10) | 어댑터 전부 통과, 정제 단계 샘플 삭제 0, 12분 테스트 10/10 유효, 전체 재생 예외 없음, 결정성 확인. 심박 품질 ok 30 / low 10(커버리지 미달) |
| 실기기 캡처 1회(5분, SM-R860) | 어댑터 → 정제 → 스플릿 → `run_records`/`report_json` 생성. 심박 품질 ok(커버리지 88%). GPS 품질 low(GPS 잠금 점프) |

| 한계 | 내용 |
|---|---|
| 실기기 검증 범위 | 5분 캡처 1회. 20분 이상 세션, 12분 테스트, PREPARING·ENDING 정상 전이가 포함된 실기기 데이터로 심박 경로와 초기화 수치를 검증해야 함 |
| 거리 편향 | DISTANCE_TOTAL이 GPS 경로 대비 +26~35%(1회 캡처). 12분 거리가 VDOT로 직결되므로 확정 거리 코스 재검증 전까지 VDOT 절대값을 과신하지 말 것 |
| 심박 생리 | 픽스처 심박은 생리학적으로 보정되지 않아 상태 라벨 '높음' 빈도가 높음. 실데이터에서 라벨 분포 재확인 필요 |
| 걷기 회색지대 | 1.5~1.7 m/s의 매우 느린 셔플은 걷기/달리기 구분 불가. 근본 해결은 케이던스 수집 |
| 언덕 | 고도 미수집으로 언덕 완화 비활성 |

---

## 11. 결정 필요 항목 (기획 → 각 팀)

| 항목 | 왜 필요한가 | 없을 때 현재 처리 | 결정 주체 |
|---|---|---|---|
| **나이 필수 수집** | HRmax 예측의 유일한 원천. null이면 초기화 불가 | 처리 불가 | 기획·프론트 |
| **PAR-Q+ 문진** | 최대 노력 테스트 안전 게이트 | 문진 없이 R2·R3를 시키게 됨 — 필수 추가 권고 | 기획 |
| 성별, 안정시 심박, 러닝 이력 | Cooper 등급, %HRR, 초기 티어 정확도 | 생략·대체 경로 | 기획 |
| **테스트 타이머 GPS 잠금 후 시작** | GPS 전 걸음 거리와 잠금 점프가 테스트 거리를 오염 | 오염된 거리로 VDOT 계산 | 워치·폰 앱 |
| **거리 편향 재검증** | DISTANCE_TOTAL +26~35% | 보정 없음 | 데이터·워치 팀 |
| `distance.source`, `heartRate.status`, `cadence` 전송 | GPS 전 구간 표시, 센서 탈락 제거, 케이던스 락 | 미사용 | 워치 앱 |
| 첫 샘플 잔여 ENDING, 종료 ENDING 미전송 | 세션 경계 | 모델이 방어(무시·절단 플래그) | 워치 앱 |
| RPE 수집 UX | sRPE 부하, 계단 갱신, 편한 최장 | RPE 없이 처리 후 재처리 | 기획·프론트 |
| 캡으로 남는 시간 안내 | 계산 층은 채우지 않음 | `time_unfilled` 플래그만 | 기획 |
| 자유 러닝 중 자동 일시정지 정책 | 가이드 세션 계획 시계 | OFF 권장 | 기획·워치 앱 |
| 사후 처리 워커 소유(백엔드 vs 데이터팀) | 저장 설계 §9-1 | 미확정. 권장 (a) 백엔드 | 백엔드·데이터 |
| 타임아웃 감시자 운영 주체, `run_reports` 구버전 보관, UUID v7, 파티셔닝 | 저장 설계 §9 | 미확정 | 백엔드 |
| 픽스처 생성기 정합 | 심박 공백 빈도, 45 ms 이중 심박, 속도 적분 거리 → DISTANCE_TOTAL 특성 | 실기기와 차이 있음 | 데이터 |
| 페르소나·문구 매핑 | 키 → 문장 | 이 문서 범위 밖 | 기획·프론트 |

---

## 부록 A. 워커 호출 순서 (Python)

```python
from running_model import (SessionMeta, RunKind, Device, UserProfile,
                           adapt_watch_stream, build_session, initial_state_output,
                           process_run_full, retest_output, rebuild_outputs,
                           report_ready_payload, weekly_stats_from_outputs)

# 1) 초기 테스트 3회 → 상태 초기화 (test_init 스냅샷 + 현재값)
init = initial_state_output(profile, [r1, r2, r3])        # .state / .snapshot / .current

# 2) 데일리 처방
rx = build_session(30, "Z4", init.state, prescription_id="…")   # records.prescription_rows(rx) → 행

# 3) run.ended → 원문 읽기 → 어댑터 → 사후 처리 → B·C층 행
meta = SessionMeta(user_id, kind=RunKind.DAILY, tz_offset_min=540, prescription_id=rx.prescription_id,
                   rpe_cr10=None, device=Device(model="SM-R860", hr_sensor="wrist"), effort_start_s=0.0)
run = adapt_watch_stream(messages, meta, phone_events)
out = process_run_full(state, run, rx, prior_runs=all_prior_runs, algo_version="2026.09.11-1", processed_at=now)
# out.run_record / .segments_actual / .compliance / .condition / .metrics  → (run_id, algo_version) upsert
# out.snapshots (detrain_adjust?, run_update) → insert ; out.current → user 1행 갈아끼움 ; out.report → run_reports
# report_ready_payload(out) → Kafka run.report.ready

# 4) 12분 재테스트
rt = retest_output(state, run12, recent_runs)              # TestInvalidError 면 재측정 대상

# 5) 재처리·감사: 로그 전체 재생
rebuilt = rebuild_outputs(user_id, as_of, profile, runs, prescriptions)   # .initial / .run_outputs / .retests / .final
```

각 Row 객체는 `to_row()`로 DDL 컬럼 이름 그대로의 dict를, JSON이 필요하면 `records.json_ready()`를 쓴다. 모든 함수는 예외 두 종류만 낸다: `AdapterError`(ACTIVE 샘플 없음 등 → 러닝 자체가 처리 불가), `TestInvalidError`(테스트 회차 무효 → 재측정).

## 부록 B. 주요 정책값 (`config.py`, 전체는 스펙 §8)

| 영역 | 값 |
|---|---|
| 테스트 | 6분·12분, 편한 러닝 20분, 완주 허용 −15초, 걷기 하한 1.5 m/s·비율 0.7, 걷기 합 3분 |
| 존 | Daniels 2판 %VDOT·%HRmax 표(§6.3) |
| 세션 | 질 세션 최소 25분, 거리 캡 1.10×30일 최장, 주간 증가 플래그 120%, I 총량 ≤ min(10 km, 8% 주간) |
| 품질 | 심박 40~220, 점프 15 bpm/s, 유효율 0.80, 커버리지 창 10초·하한 0.80, 속도 상한 8 m/s, GPS 제거 비율 5%, 정지 0.3 m/s×10초 |
| 갱신 | EMA α 0.15, 14일 상한 ±1.0, 계단 +0.3/−0.5, 밴드 축소 0.95(하한 ±0.5), 드리프트 재테스트 ±2 |
| 일정 | 재테스트 28일, 기한 초과 56일, 감쇠 시작 14일·주 2%·하한 90%, 고강도 간격 48시간 |
| 상태 지표 | 세그먼트 첫 90초 제외, 최소 60샘플, 라벨 경계 −3% / +2% / +5%, 디커플링 5% |
| 컴플라이언스 | 허용폭 표(§6.5), 점수 패널티 50/허용폭, 본세트 가중 0.7, 라벨 85/70, 미완료 60% |

## 부록 C. 관련 문서와 실행

- 계산 규칙과 근거: [running_model_spec_v0.2.md](references/running_model_spec_v0.2.md)
- 테이블·토픽·소유 경계: `running_data_storage_design_v0.2.md` (미제공, 상세 대조 대기), `ai2/sql/schema.sql` (미제공), `ai2/contracts/` (미제공)
- 패키지 사용법과 "스펙 외로 정한 것" 표: `ai2/README.md` (미제공)

```bash
cd ai2
PYTHONPATH=src PYTHONUTF8=1 python -m unittest discover -s tests -v   # 134 tests
PYTHONPATH=src PYTHONUTF8=1 python -m running_model.demo               # §10 테스트 벡터 재생성
```

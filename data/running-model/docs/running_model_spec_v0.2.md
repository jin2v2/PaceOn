# 러닝 앱 계산 층 모델 스펙 v0.2 — Claude Code 작업용

> 작성일 2026-09-10 (v0.2). 이 문서는 러닝 앱의 "운동 능력 평가 → 데일리 세션 설계 → 사후 상태 갱신" 계산 층을 구현하기 위한 스펙이다. 모든 규칙·상수에는 근거 ID `[E#]`와 공신력 등급이 붙어 있으며, 근거 목록은 §9에 있다. 수치 예시(러너 A)는 §10의 참조 구현으로 전부 재계산·검증되었다.
>
> **v0.2 변경 (v0.1 대비)**: §2.1 입력을 갤럭시 워치 앱 스트림 형식으로 확정 · §2.4 저장 계층(원본/파생/표시) 신설 · §2.5 워치 어댑터와 11개 상태 처리 규칙 신설 · §3.1 심박 의존 필드/대체 경로 표 추가 · §7.10 컴플라이언스 판정(**페이스 단일 판정**) 신설 · §7.11 심박 상태 지표(`hr_cost_ratio`, `condition_label`) 신설 및 패시브 VDOT 제외 규칙 연결 · §8 상수, §9 근거(E21~E24), §10 픽스처, §11 모듈, §12 미결 갱신 · 부록 A2 어댑터/컴플라이언스 참조 구현 추가.

---

## 0. Claude Code 작업 규칙 (반드시 준수)

1. **범위.** 이 문서가 다루는 것은 *계산 층*만이다: (A) 초기 테스트, (B) 심박존 정의, (C) 세션 빌더, (D) 사후 처리·상태 갱신. 다음은 **v0 범위 밖**이며 구현하지 않는다: 사용자에게 능동적으로 무언가를 권하는 "추천/제안 층"(더 높은 목표 제안, 강도 상향 제안, 다운위크 제안 등), 장기 "타겟(최종 목표)" 모델, UI 문구 결정. 계산 층은 **입력이 정해지면 출력이 결정되는 순수 함수**들로 구성한다.
2. **근거 첨부 의무.** 새 규칙·상수·공식을 추가하거나 기존 것을 바꿀 때는 반드시 (a) 출처(저자, 제목, 저널/출판사, 연도, DOI 또는 URL)와 (b) 공신력 등급을 함께 기록한다. 등급 기준은 §9 상단에 있다. 출처를 찾지 못한 값은 `H`(휴리스틱)로 표시하고 `config`에 넣어 튜닝 가능하게 한다. 등급을 매길 때는 **원문을 실제로 확인**하고, 2차 자료(블로그·계산기 사이트)의 공식이 원논문에 실제로 있는지까지 확인한다. 이 문서의 §9에는 그 과정에서 발견된 "널리 인용되지만 원문에는 없는" 공식들이 표시되어 있다.
3. **상수는 전부 config로.** 하드코딩 금지. §8 상수표를 그대로 `config` 객체/파일로 옮긴다.
4. **상태는 파생 뷰.** 러너 상태(§3)는 수정해 나가는 레코드가 아니라 **원본 로그(러닝 기록 + 설문 + 처방)에서 언제든 재계산 가능한 뷰**로 구현한다. `rebuild_state(user_id, as_of)` 함수가 존재해야 하고, 규칙이 바뀌면 전체 재계산이 가능해야 한다.
5. **테스트 벡터.** §10의 러너 A 수치를 유닛 테스트로 고정한다. 반올림 허용 오차: VDOT ±0.05, 페이스 ±1초/km, 거리 ±0.02km, 심박 ±1bpm.
6. **신뢰도·플래그는 항상 출력에 포함.** 모든 모듈 출력에는 `confidence`와 `flags[]`가 있어야 한다. 앱 층이 이를 어떻게 보여줄지는 이 문서 범위 밖이다.
7. **언어/구조.** 언어는 미정이다(Python 권장: 순수 함수 + dataclass/pydantic 스키마). 구조 제안은 §11.

---

## 1. 서비스 흐름 ↔ 모듈 매핑

```
[1] 가입: 나이 / 키 / 몸무게 입력  ──────────────► UserProfile
[2] 초기 테스트 3회 (R1 편한 20분, R2 6분 최대, R3 12분 최대)
      └─► 모듈 A ─► RunnerState 초기화 (VDOT, HRmax, 존, 기준선, 지속능력, 신뢰도)
[3] 데일리: 사용자가 심박존 설명을 보고 존(Z1~Z5) 선택 + 가용 시간 입력
      └─► 모듈 B(존 정의) + 모듈 C(세션 빌더) ─► Prescription (구간별 시간/페이스/심박)
[4] 러닝 수행 → RunRecord 저장 (시간·거리 시계열, 심박 시계열, 사후 RPE)
      └─► 모듈 D ─► RunnerState 갱신 (패시브 VDOT, HRmax, 30일 최장, 주간 거리, 부하, 플래그)
[3]↔[4] 반복. 28일마다 12분 재테스트(모듈 A 축소판)로 기준선 재고정.
```

모듈 간 의존: A → (B, C, D)는 모두 `RunnerState`만 읽는다. C는 B의 존 정의를 사용한다. D는 C가 만든 `Prescription`과 실제 `RunRecord`를 비교한다.

---

## 2. 데이터 정의

### 2.1 입력 데이터 (서비스가 실제로 수집하는 것)

| 구분 | 출처 | 필드 | 비고 |
|---|---|---|---|
| 초기 설문 | 폰 앱 | `age`(년), `height_cm`, `weight_kg` | 성별·러닝 이력·안정시 심박은 **수집하지 않음** (→ §12) |
| 러닝 중 | **갤럭시 워치 앱 → 폰 스트림** (§2.5) | 메시지마다 `heartRate`, `pace`, `speed`, `distance`(누적), `state` + 각자의 `sampledAt` | 1초 내외 간격(확인 필요). 심박은 없을 수 있음(센서 없음/폰 단독) |
| 러닝 중 | 폰 앱(안내 로직) | 구간 전환 이벤트 `segment_start/end`, `user_skip_segment`, `user_end_early` | epoch ms, 워치와 같은 시간 기준 |
| 러닝 후 | 폰 앱 | `rpe_cr10` (0~10, Borg CR10) | 종료 직후 1회 |
| 데일리 입력 | 폰 앱 | `zone`(Z1~Z5), `available_min` | 세션 시작 전 |

워치 메시지 예시(실제 형식):
```json
{ "sessionId": "run-123", "sequence": 152, "sentAt": 1789000000100,
  "heartRate": { "value": 148, "sampledAt": 1789000000000 },
  "pace":      { "secondsPerKm": 327, "sampledAt": 1788999999800 },
  "speed":     { "metersPerSecond": 3.06, "sampledAt": 1788999999800 },
  "distance":  { "meters": 1240.5, "calculatedAt": 1789000000000 },
  "state": "ACTIVE" }
```
`state` ∈ `PREPARING, USER_STARTING, ACTIVE, USER_PAUSING, USER_PAUSED, USER_RESUMING, AUTO_PAUSING, AUTO_PAUSED, AUTO_RESUMING, ENDING, ENDED`.

### 2.2 스키마

```jsonc
// UserProfile
{ "user_id": "...", "age": 34, "height_cm": 175, "weight_kg": 72, "created_at": "..." }

// RunRecord (§2.5 어댑터가 워치 스트림 + 폰 이벤트에서 생성. 생성 후 수정하지 않음)
{
  "run_id": "run-123", "user_id": "...", "kind": "test_easy20|test_6min|test_12min|daily|retest_12min",
  "session_start_ms": 1788999388000, "session_end_ms": 1789001257000, "tz_offset_min": 540,
  "elapsed_s": 1869, "duration_s": 1799,            // elapsed = 벽시계, duration = ACTIVE 합(모델은 이것을 사용)
  "distance_m": 5125.1,
  "samples": [ { "t_s": 612.0, "t_active_s": 590.0, "dist_m": 1240.5, "speed_mps": 3.06, "hr": 148, "hr_stale": false, "dist_stale": false }, ... ],
  "pauses":  [ { "start_ms": ..., "end_ms": ..., "duration_s": 22, "type": "auto|user" } ],
  "events":  [ { "type": "segment_start", "idx": 1, "t_active_s": 480.0 }, ... ],   // 폰 기록, 없으면 []
  "pre_run_hr": 88,                                   // PREPARING 구간 심박 중앙값(선택)
  "device": { "model": "...", "hr_sensor": "wrist|chest|none", "distance_source": "gps|steps|manual" },
  // distance_source="gps" = 워치 Health Services DISTANCE_TOTAL(GPS+걸음 융합) 원값. 거리의 진실 원천은 DISTANCE_TOTAL 로 확정(2026-09-11).
  // 위치 궤적·속도 적분으로 재계산하지 않는다. steps/manual 은 앱이 명시적으로 보낼 때만.
  "hr_quality": "ok|low|none", "flags": [],
  "rpe_cr10": 7,
  "prescription_id": "..." | null
}

// Prescription (모듈 C 출력. 세션 시작 시 저장)
{
  "prescription_id": "...", "user_id": "...", "created_at": "...",
  "input": { "zone": "Z4", "available_min": 30 },
  "state_snapshot": { "vdot": 40.1, "hrmax": 188, "longest_30d_km": 5.0, "weekly_km_prev": 15.0 },
  "segments": [ { "label": "WU", "minutes": 8, "pace_sec_km": 403, "pct_vdot": 0.62, "hr_bpm": 127 }, ... ],
  "total_min": 30, "dist_km": 5.19, "avg_pace_sec_km": 347,
  "capped": false, "flags": []
}
```

### 2.3 파생 데이터 (모듈 D가 `RunRecord`에서 계산)

- **1분 스플릿**: 활동 시간축(`t_active_s`, 일시정지 제외) 기준 60초 단위. 거리는 경계에서 선형 보간, 심박은 `hr_stale=false` 샘플 평균. `splits[i] = { pace_sec_km, avg_hr, has_pause }`. 마지막 불완전 스플릿은 버림. 샘플 간격이 1초가 아니어도 동작해야 한다(시간 가중).
- **심박 품질 필터** `[H]`: 40 < hr < 220 범위 밖 샘플 제거; 초당 15bpm 초과 점프는 아티팩트로 제거. `hr_quality = "ok"`는 두 조건을 모두 만족할 때: **유효성** = 유효 측정 / 새 측정(`hr_stale` 복사본 제외) ≥ 80%, **커버리지** = 유효 측정에서 10초 이내인 활동 시간 비율 ≥ 80%. 아니면 `"low"`로 표시하고 심박 기반 갱신을 건너뜀. 분모를 전체 샘플로 두지 않는 이유는 실기기가 심박 갱신(~3초)보다 메시지(초당 3~4개)를 훨씬 자주 보내 샘플 대비 비율이 센서가 아니라 케이던스를 재기 때문이고, null·공백은 커버리지가 담당한다 `[H, 스펙 외]`.
- **GPS 품질 필터** `[H]`: 순간 속도 > 8 m/s(=2:05/km) 샘플 제거; 10초 이상 정지 구간은 `pauses`로 처리; 총 거리의 5% 이상이 필터로 제거되면 `gps_quality = "low"`.
- **정상 상태(steady) 세그먼트**: §7.3 정의.

### 2.4 저장 계층 — 세 층, 아래층은 불변

| 층 | 테이블 | 키 | 내용 | 수정 |
|---|---|---|---|---|
| **A. 원본** | `watch_messages_raw` | run_id, sequence | 워치 메시지 원문 그대로(JSON). 어댑터 규칙이 바뀌면 여기서 재생 | 불변 |
| A | `phone_events` | run_id, t_ms | 구간 전환·건너뛰기·조기 종료·앱 백그라운드 | 불변 |
| A | `prescriptions` | prescription_id | 처방 전체 + `state_snapshot` + `config_version` (§2.2) | 불변 |
| A | `runs` | run_id | kind, prescription_id, rpe_cr10, device | 불변(rpe만 1회 기록) |
| A | `surveys`, `tests` | user_id, at | 설문·테스트 메타 | 불변 |
| **B. 파생** | `run_records` | run_id | §2.2 RunRecord (어댑터 출력) | 재계산 가능 |
| B | `splits_1min`, `run_segments_actual` | run_id, idx | 스플릿; 세그먼트별 계획 vs 실제(§7.10) | 재계산 가능 |
| B | `run_compliance`, `run_condition`, `run_metrics` | run_id | 판정(§7.10), 상태 지표(§7.11), 부하·패시브 VDOT 후보 | 재계산 가능 |
| B | `state_snapshots` | user_id, as_of | RunnerState + `algo_version`, `config_hash`, `source_run_id` | 재계산 가능 |
| **C. 표시** | `run_reports` | run_id | 사용자용 리포트 JSON: 세그먼트별 계획/실제, 판정 라벨, 한 줄 설명, 상태 변화(VDOT 전/후·밴드), 갱신된 존 표 | B에서 재생성 |

규칙: 모든 B·C 행은 `algo_version`, `config_hash`를 가진다. 클라이언트는 C만 읽고 계산하지 않는다. 원본(1초 메시지)은 러닝 1회에 수천 행이므로 객체 저장소(Parquet 등)에, B·C만 DB에 두는 구성을 권장. 심박 시계열은 건강 정보(민감정보 가능성)이므로 위치정보와 **별도 동의** 및 보존·삭제 정책이 필요하다.

### 2.5 워치 어댑터 — 스트림 → RunRecord

**필드 매핑**

| 워치 메시지 | RunRecord | 규칙 |
|---|---|---|
| `sessionId` | `run_id` | 그대로 |
| `sequence` | (품질) | 연속성 검사. 유실 비율 > 5% → `transport_quality_low` |
| `sentAt` | (지연 측정) | 계산에 쓰지 않음 |
| `heartRate.value/.sampledAt` | `samples[].hr` | 자기 `sampledAt` 사용. **`sampledAt`이 직전과 같으면 `hr_stale=true`(새 측정 아님)** → 유효 샘플에서 제외 |
| `distance.meters/.calculatedAt` | `samples[].dist_m`, 대표 시각 | **거리 원천 = 기기 `DISTANCE_TOTAL` 원값(GPS+걸음 융합), 재계산하지 않음 (2026-09-11 확정)**. 실기기 1회 캡처에서 GPS 경로 대비 +26~35%, GPS 잠금 전 걸음 기반 누적(100초에 97 m)과 잠금 순간 점프(45 m/s)가 관측됨 → 방어는 8 m/s 필터·`gps_quality`뿐이므로 앱이 `distance.source`를 채우고 테스트 타이머(`effort_start_s`)를 GPS 잠금 뒤에 시작해야 한다. 편향은 확정 거리 코스에서 재검증 전까지 보정하지 않는다. 누적값. 감소 시 `distance_non_monotonic`. **`calculatedAt`이 직전과 같거나 ACTIVE 메시지의 `distance`가 null이면 `dist_stale=true`(직전 거리 객체의 복사본 또는 새 거리 없음, 위치 관측 아님)** → 속도·정지·제거 판정에서 제외하고 위치 샘플 사이 선형 보간으로 `dist_m`·`speed_mps`를 채움 `[H, 스펙 외]` |
| `speed.metersPerSecond` | `samples[].speed_mps` | 1차 속도 소스. > 8 m/s는 아티팩트 |
| `pace.secondsPerKm` | (검증) | `abs(1000/speed − pace)/pace > 2%` → `pace_speed_mismatch` |
| `state` | `pauses[]`, 세션 경계 | 아래 상태 규칙 |

메시지 대표 시각 `_ts(m)` = `distance.calculatedAt` → 없으면 `heartRate.sampledAt` → 없으면 `sentAt`. `t_s = (_ts − session_start_ms)/1000`, `t_active_s = t_s − (그 시점 이전에 끝난 pause 시간 합)`.
단, 거리 객체가 복사본(`dist_stale`)이면 새 측정이 있는 필드(`heartRate`/`pace`/`speed`)의 `sampledAt` 최댓값을 쓴다. 모든 필드가 복사본이면 전송 중복으로 보고 메시지를 버린다(`duplicate_messages_dropped:N`). 실기기 스트림은 메트릭별로 메시지를 내보내며 심박 전용 메시지가 직전 거리 객체를 그대로 들고 오기 때문이다 — 그 시각을 `calculatedAt`으로 잡으면 시각이 중복되어 GPS 정제에서 심박 샘플이 통째로 버려진다 `[H, 스펙 외]`.

**상태 규칙 (11개 상태 → 4부류)**

| 부류 | 상태 | 처리 |
|---|---|---|
| 세션 전 | `PREPARING`, `USER_STARTING` | 샘플 미사용. 심박 중앙값만 `pre_run_hr`. **첫 `ACTIVE`의 시각 = `session_start_ms`** |
| 운동 중 | `ACTIVE` | 유일한 "운동 시간". 스플릿·거리·판정 전부 이 구간만 |
| 일시정지 | `USER_PAUSING → USER_PAUSED → USER_RESUMING`, `AUTO_PAUSING → AUTO_PAUSED → AUTO_RESUMING` | **첫 `*_PAUSING` 시각부터 다음 `ACTIVE` 직전까지** 하나의 pause. `type = user|auto`. 전이 상태는 pause 쪽에 귀속(센서 정리 중 거리·속도 튐 방지) |
| 세션 후 | `ENDING`, `ENDED` | **첫 `ENDING` 시각 = `session_end_ms`**, 이후 무시. 단, 첫 `ACTIVE` 이전에 오는 `ENDING`(실기기 첫 샘플의 잔여 상태)은 세션 전 메시지로 취급 + `end_before_active_ignored` `[H, 스펙 외]`. `ENDED`를 기다리지 않음(연결 끊김 대비). **첫 `ENDING`의 거리·시각은 마지막 관측 샘플로 사용** `[H, 스펙 외]`: 마지막 ACTIVE 샘플 이후 공백에 거리 증가 > `GPS_STILL_SPEED_MPS`×공백이면 활동, 아니고 공백 ≥ `GPS_STILL_S`면 자동 일시정지. 거리가 없으면 마지막 속도로 외삽(`tail_extrapolated`). 공백 > `GPS_STILL_S` → `trailing_gap:Ns`. 실기기는 마지막 배치 플러시와 ENDING 사이가 최대 30초대여서 이 구간을 버리면 12분 테스트가 미완주로 판정된다 |

```
for msg in stream (sequence 순):
    if state in PRE:      pre_run_hr.append(hr); continue
    if state in END and session_start is None:   # 실기기: 첫 샘플이 이전 세션 잔여 ENDING 으로 옴 [H, 스펙 외]
                          flag end_before_active_ignored; pre_run_hr.append(hr); continue
    if state in END:      session_end = ts(msg)
                          tail = session_end − 마지막 샘플 시각; end_dist = msg.distance ?? 외삽
                          if end_dist − 마지막 거리 > STILL_SPEED × tail: 활동 샘플(end_dist @ session_end)
                          elif tail ≥ STILL_S: auto pause(마지막 샘플 ~ session_end) + 샘플(end_dist)
                          break
    if state in PAUSE:    pause_open ??= {start: ts(msg), type: USER→user / AUTO→auto}
                          if distance grew > 5 m since pause start: flag distance_increased_while_paused
                          continue
    # ACTIVE
    dist_stale = distance.calculatedAt == 직전 calculatedAt   # 거리 객체 복사본 → 위치 관측 아님
    if dist_stale and 새 측정 필드 없음: drop (duplicate_messages_dropped); continue
    session_start ??= ts(msg)
    if pause_open: pauses.append(pause_open + {end: ts(msg)}); pause_open = None
    emit_sample(hr(stale/range/jump 검사), dist(단조 검사; dist_stale 이면 직전 값 유지), speed(복사본이면 None; 범위/페이스 일치 검사))
끝: pause_open 남아 있으면 마지막 샘플 시각으로 닫음; session_end 없으면 마지막 샘플 시각 + flag session_truncated
     ACTIVE 이전의 PAUSE 상태는 무시 + flag; ENDED 뒤 ACTIVE는 새 세션으로 분리 + flag
duration_s = 마지막 샘플의 t_active_s (꼬리가 활동이면 ENDING 시각) ; elapsed_s = (session_end − session_start)/1000
```

**품질 판정**: 유효성(유효 측정 / 새 측정 ≥ 80%) **그리고** 커버리지(유효 측정에서 `HR_COVERAGE_WINDOW_S`=10초 이내인 활동 시간 비율 ≥ 80%) → `hr_quality=ok`, 하나라도 미달이면 `low`, 심박 필드 자체가 없으면 `none`. §2.3 심박 품질 필터와 같은 정의(`quality.hr_coverage`). `low`/`none`이면 §7.4-A(심박 기반 갱신)와 §7.11(상태 지표)을 건너뛴다.

**user/auto 일시정지 구분의 용도**: 둘 다 운동 시간에서 제외되어 완료율에 반영되지만, 컴플라이언스 태그 `paused_often`은 **본세트 안의 수동 정지 ≥ 2회**에만 붙인다(자동 정지는 신호등 등 사용자 책임 아님).

**가이드 세션과 자동 일시정지**: Z3~Z5 세션의 회복 조깅 중 사용자가 멈춰 서면 `AUTO_PAUSED`가 발생해 계획 시계와 어긋난다. **가이드 세션 중에는 워치 앱의 자동 일시정지를 끄는 것을 권장**(대안: `jog` 세그먼트 내 자동 정지를 회복 시간으로 재분류 — 폰 이벤트 필요, 비권장).

**워치 메시지에 추가를 권하는 필드** (우선순위 순): `heartRate.status`(센서 접촉 상태 → 탈락 구간 제거), `cadence.stepsPerMinute`(케이던스 락 탐지: 심박≈케이던스±5가 60초 지속 시 심박 무효), `distance.source`(gps/steps/phone), `altitude.meters`(언덕 보정), 세션 시작 메시지(`startedAt`, `tzOffsetMin`, `deviceModel`, `hrSensor`).

---

## 3. 러너 상태 (RunnerState)

원칙: **모든 필드는 로그에서 재계산 가능**해야 한다(§0-4). 아래 표의 "출처"가 곧 재계산 입력이다.

| 필드 | 타입 | 출처 / 갱신 규칙 | 근거 |
|---|---|---|---|
| `vdot` | float | 모듈 A 초기화 → 모듈 D EMA 갱신(§7.5) → 재테스트 시 재고정 | [E1] |
| `vdot_band` | [lo, hi] | 초기 ±1.5 `[H]`; 유효 갱신 1회마다 폭 ×0.95, 하한 ±0.5 | H |
| `vdot_calib` | float | 마지막 테스트(초기 또는 재테스트) 시점의 VDOT. 패시브 비율 계산의 기준 | [E1][E3b] |
| `hr_vo2_baseline` | {a, b, hrmax_at_calib} | 테스트 시점 2점 직선 VO2 = a + b·HR (§4.3-5) | [E3b] |
| `hrmax_obs` | int \| null | 12분 테스트 최고 심박(10초 지속 필터). 이후 러닝에서 더 높은 값 관측 시 갱신 | [E4] |
| `hrmax_pred` | float | Tanaka 208 − 0.7·age. `hrmax_obs` 없을 때 사용 | [E4] |
| `hrmax` | int | `hrmax_obs ?? round(hrmax_pred)` | — |
| `cs_mps`, `d_prime_m` | float | 6분·12분 테스트에서 계산. **d_prime은 참고용(신뢰도 낮음)**, 처방에 사용 금지 | [E5][E5c] |
| `cooper_vo2max` | float | (d12 − 504.9)/44.73. 표시용. VDOT와 수치 비교 금지 | [E2] |
| `longest_30d_km` | float | 최근 30일 러닝 중 최장 거리(테스트 포함) | [E10] |
| `weekly_km_prev`, `weekly_km_cur` | float | 지난 7일 / 이번 주(월~일) 누적 거리 | [E11] |
| `comfortable_km` | float | 초기: R1 20분 거리. 이후: 최근 30일 중 RPE ≤ 4로 완주한 최장 거리 | H |
| `load.trimp_edwards_7d`, `load.srpe_7d` | float | Edwards 존별 TRIMP, sRPE(RPE×분) 7일 합 | [E8b][E9] |
| `load.atl`, `load.ctl` | float | sRPE 기반 EWMA, τ=7일 / 42일 | [E8][E8c] |
| `load.weekly_change_pct` | float | (이번 주 부하 − 지난 주 부하)/지난 주 부하 ×100 | [E10][E11] |
| `tier` | enum | `beginner` (R1 실패 또는 VDOT<30), `intermediate` (30~45), `advanced` (>45) `[H]` | H |
| `confidence` | enum | high / medium / low (§4.5) | — |
| `flags[]` | string[] | 최근 갱신에서 발생한 플래그 | — |
| `last_test_at`, `next_test_due_at` | date | 마지막 테스트, +28일 | [E15] |
| `bmi` | float | weight/(height/100)² . ≥30이면 `flag: bmi_high` | [E16] |

### 3.1 심박 의존 필드와 대체 경로

심박은 **판정(§7.10)에는 쓰지 않고, 상태 추정과 상태 표시에만** 쓴다. 의존 관계를 한눈에:

| 상태 필드 / 계산 | 심박 의존 | 심박 없음(`hr_quality=none|low`)일 때 |
|---|---|---|
| `hrmax_obs` | 12분 테스트 최고 심박, 이후 갱신 | null. `hrmax_pred`(Tanaka)는 존 심박 **표시**에만 |
| `hr_vo2_baseline` | 테스트 시점 2점 직선 | null |
| `vdot` 패시브 갱신 | §7.4-A 개인 기준선 비율법 | §7.4-B 컴플라이언스 계단 |
| steady 스플릿 선별 | 63~92 %HRmax, 드리프트 필터 | 페이스 안정성만 |
| `load.trimp_edwards` | 존 체류 시간 | 계산 불가 → `srpe_load`만 |
| `condition_label` (§7.11) | `hr_cost_ratio`, decoupling | 없음 |
| `vdot` 초기값, `cs`, `longest_30d`, `weekly_km`, `srpe_load`, 컴플라이언스 | **의존 없음** | — |

이유: 판정은 러닝 1회에 대한 이진 결론이고 사용자가 통제하는 행동(페이스)을 평가하므로 하루 변동(저강도 심박 CV 4~5% `[E24]`)·손목 센서 오차 `[E23]`·더위를 사용자 잘못으로 돌리게 된다. 추정은 스플릿 중앙값 → EMA → 14일 상한의 세 겹으로 노이즈를 누르고, 유산소 능력은 내부 부하 신호 없이는 알 수 없으므로 심박이 유일한 재료다.

---

## 4. 모듈 A — 초기 테스트 (3회) → 러너 상태 초기화

### 4.1 초기 테스트 분기

2026-09-22 정책: 신규 사용자는 R1·R2·R3 세 종류 테스트를 모두 완료한 뒤 초기화한다. R1의 연속 달리기 여부와 심박 결측은 R2·R3 생략 조건이 아니다. VDOT는 항상 R2·R3로 계산하고, R1은 개인 심박 기준·지속 능력·능력 등급에 활용한다. R1 단독 추정과 VDOT 기본값 28은 사용하지 않는다. 별도 운동 전 건강 문진은 모델 입력에 포함하지 않으며 운동 후 RPE는 기존대로 사용한다.

### 4.2 프로토콜

세 번은 각각 다른 날, 최소 하루 간격, 가급적 7~10일 안에 완료.

| 회차 | kind | 내용 | 앱 안내(기능 설명) | 계산에 쓰는 값 |
|---|---|---|---|---|
| R1 | `test_easy20` | 편한 러닝 20분 (걷기 허용) | "대화 가능한 속도로" | 거리, 평균 페이스, 평균 심박(5분 이후), 걷기 여부, RPE |
| R2 | `test_6min` | 워밍업 10분 → **6분 최대 노력** → 쿨다운 | "6분 동안 최대한 멀리. 처음부터 전력질주 말고 일정하게" | 6분 거리 `d6`, 1분 스플릿, 최고 심박, RPE |
| R3 | `test_12min` | 워밍업 10분 → **12분 최대 노력** → 쿨다운 | 동일, 12분 | 12분 거리 `d12`, 1분 스플릿, 최고 심박 `hr_peak12`, RPE |

설계 근거:
- 6분·12분 두 시간기록은 Critical Speed 모델의 유효 범위(2~15분) 안에 있고 `[E5b, A]`, 두 시간 차(6분)는 Hill이 권고한 "최단·최장 시험 간 ≥5분" 조건을 만족한다 `[E5a, B]`.
- 12분 최대 노력은 Cooper 테스트와 동일 프로토콜이라 `[E2, B]` 인구 비교가 가능하고, 이때의 최고 심박은 실측 HRmax의 대용치가 된다(나이 공식 SD ≈ 10bpm보다 정확) `[E4, A]`.
- 시간 고정(거리 고정 대신)을 택한 이유: 입문자도 완료 가능, 앱 안내 단순. `[H]`
- 워밍업 10분은 12분 테스트 전 표준 절차 `[E2]`.

### 4.3 계산 (러너 A 예: `d6=1380m`, `d12=2600m`, R1 2.9km/20분, R1 평균심박 148, `hr_peak12=188`, 나이 34)

**① Daniels VDOT** `[E1, B]` — 두 테스트를 각각 계산해 교차 검증한다.

```
v (m/min) = 거리 / 시간
VO2(v)     = −4.60 + 0.182258·v + 0.000104·v²
%VO2max(t) = 0.8 + 0.1894393·e^(−0.012778·t) + 0.2989558·e^(−0.1932605·t)     # t: 분
VDOT       = VO2(v) / %VO2max(t)

R2: v=230.0 → VO2=42.82, %VO2max(6)=1.0692  → VDOT₆  = 40.05
R3: v=216.7 → VO2=39.77, %VO2max(12)=0.9919 → VDOT₁₂ = 40.10
VDOT = mean = 40.1 ;  vdot_calib = 40.1
```

**② Critical Speed** `[E5, A]` — 직선 d = CS·t + D′ 에 두 점.

```
CS = (2600 − 1380) / (720 − 360) = 3.389 m/s  (4:55/km)
D′ = 1380 − 3.389·360 = 160 m
```
CS는 존 페이스와의 일관성 확인(T 페이스보다 약간 빠른 것이 정상 `[E5b]`)과 1K~5K 예측에만 쓴다. **D′는 필드 테스트에서 실험실 값과 상관 r=0.13~0.33에 불과하므로** `[E5c, B]` 저장은 하되 어떤 처방에도 쓰지 않는다. 유효성 플래그에도 아주 느슨한 범위(§4.5)로만 쓴다.

**③ Cooper VO2max (표시·인구비교 전용)** `[E2, B]`
```
VO2max_cooper = (2600 − 504.9) / 44.73 = 46.8 ml/kg/min
```
주의: 이 식은 Cooper 1968 원논문 회귀식(miles = 0.3138 + 0.0278·VO2max)의 **역산**이며, 원논문에 이 형태로 실려 있지 않다. VDOT(40.1)와 수치 비교 금지 — VDOT는 경제성이 섞인 "수행력 지표"라 항상 낮게 나온다 `[E1]`. 연령·성별 등급표는 JAMA 논문에 없고 Cooper의 대중서에서 유래하므로, 등급 표시는 **성별을 수집한 뒤** 도입한다(§12).

**④ HRmax**
```
hrmax_obs  = 12분 테스트 중 10초 이상 지속된 최고 심박 = 188      [E4]
hrmax_pred = 208 − 0.7·34 = 184.2                                    [E4, A]
hrmax      = hrmax_obs (있으면) else round(hrmax_pred)
```
12분 최대 노력의 최고 심박이 실제 HRmax보다 낮을 수 있으므로(보통 95~100%), 이후 러닝에서 더 높은 값이 관측되면 갱신한다(§7.6).

**⑤ 개인별 HR–VO2 기준선** `[E3b, B]` — 사후 처리(§7.4)에서 심박으로 체력 변화를 추정할 때의 기준. 두 앵커 점으로 직선을 만든다.
```
앵커1: (hr_peak12 = 188, VO2 at 12분 페이스 = 39.77)
앵커2: (R1 평균심박 = 148, VO2 at R1 페이스 6:54/km = 24.01)
VO2_base(HR) = a + b·HR  →  a = −34.29, b = 0.3939
검증: (a + b·188) / %VO2max(12) = 40.10 = vdot_calib  ✓
```
근거: 개인 내 HR–VO2 관계가 서브맥스 범위에서 선형이라는 가정은 Åstrand형 서브맥스 테스트와 ACSM 지침의 기본 전제다 `[E3b]`. 인구 회귀식(Swain) 대신 개인 기준선을 쓰는 이유: 같은 R1 데이터에 Swain 파생식을 적용하면 VDOT 37.4가 나와 테스트 값 40.1과 7% 어긋난다(§10 참조). 인구식은 개인 편향이 크다.

**⑥ 지속 능력**
```
longest_30d_km = max(R1, R2, R3 총거리)   # 워밍업·쿨다운 포함 실제 뛴 거리
comfortable_km = R1 거리 (2.9km)
```

### 4.4 존 페이스 · 등가 기록 (모듈 B 표를 VDOT에 적용)

러너 A(VDOT 40.1, HRmax 188)의 존 표는 §5.2, 등가 기록은 §10에 있다.

### 4.5 유효성 플래그와 신뢰도

| 플래그 | 조건 | 의미 | 근거 |
|---|---|---|---|
| `vdot_mismatch` | \|VDOT₆ − VDOT₁₂\| > 2.5 | 둘 중 하나가 최대 노력이 아님 | H (Daniels 표에서 2.5 ≈ 5K 1분 차) |
| `pacing_fail_12` | 12분 테스트 앞 3분 평균 페이스가 뒤 3분보다 15% 이상 빠름 | 초반 과속 | H |
| `submax_rpe` | R2 또는 R3 종료 RPE < 8 (CR10) | 최대 노력 아님 | [E9] CR10 8 = "very hard" |
| `submax_hr` | hr_peak12 < 0.85·hrmax_pred | 최대 노력 아님 (심박 있을 때) | [E4] |
| `d_prime_out_of_range` | D′ < 0 또는 > 600m | 페이싱/측정 오류 가능 (느슨한 범위: D′ 자체 신뢰도 낮음) | [E5c] |
| `gps_low` / `hr_low` | §2.3 품질 필터 | 데이터 품질 | H |
| `easy_not_easy` | R1 평균 %HRmax > 0.82 | "편하다"고 느낀 페이스가 실제로는 M존 | [E1] |
| `test_paused` | 허용치(30초) 안의 정지가 있음(§4.6 ②·④). 초기화는 R1·R2·R3 중 하나라도, 재테스트는 그 회차 | 측정 조건이 조금 흔들림 | H |
| `bmi_high` | BMI ≥ 30 | 초기 진행 보수화 필요 (플래그만) | [E16, C] |

```
confidence = "high"   if 위 플래그(gps/hr/bmi 제외) 0개
           = "medium" if 1개
           = "low"    if 2개 이상  → 해당 테스트 1회만 재측정 요청 (전체 3회 반복 금지)
```
`vdot_band` 초기값: high ±1.5, medium ±2.5, low ±4.0 `[H]`.

### 4.6 초기화 조건과 결측 처리

① **세 테스트 필수** — R1·R2·R3 중 하나라도 없으면 초기화하지 않는다. 같은 종류의 반복 기록이나 `retest_12min`은 누락된 초기 테스트를 대체하지 않는다. R1 단독 입문자 초기화는 제거한다. 세 테스트를 마친 뒤의 `tier="beginner"` 능력 분류는 유지한다.

② **R1 유효성·걷기** — 걷기를 포함해 20분 활동 시간(기존 시간 허용 오차 적용)과 유효 거리가 있어야 한다. 시간 미달은 `TEST_EASY20_INCOMPLETE`, 거리 없음은 `TEST_EASY20_INPUT_INCOMPLETE`로 해당 R1을 재시도한다. 걷기 구간이 3분을 넘으면 `easy20_not_continuous` 플래그와 능력 등급에 반영하지만 R2·R3를 생략하지 않는다. 걷기 판정 속도는 `max(WALK_SPEED_FLOOR_MPS 1.5, WALK_SPEED_RATIO 0.7 × 그 러닝의 시간 가중 중앙 속도)` `[H, 스펙 외]`를 유지한다.
정지는 종류에 따라 다르게 센다. 버튼 정지(`user`)는 워치도 시간에서 빼고 그만큼 더 뛰게 하므로 길이와 상관없이 판정에 쓰지 않는다. 버튼 없이 멈춘 시간(0.3 m/s 미만 10초 이상, `auto`)은 워치가 활동으로 셌으므로 시간 판정(버튼 정지만 뺀 시간 ≥ 20분−15초)에 되돌려 넣고 합계가 `TEST_PAUSE_TOL_S`(30초)를 넘으면 `TEST_EASY20_PAUSED`로 무효다. 30초 이하면 유효이고 `test_paused`를 붙인다. 서 있다가 버튼을 눌러 두 구간이 한 정지로 합쳐져도 버튼 정지 시간은 입력 원본에서 재므로 앞의 멈춘 시간은 그대로 센다. `[H, 스펙 외]`

③ **심박 없음** — VDOT·CS는 정상 계산. `hrmax_obs`, `hr_vo2_baseline` = null. 사후 갱신은 컴플라이언스 계단만(§7.4-B).

④ **R2·R3·재테스트 유효성과 정지 허용** — 노력 구간은 벽시계 `[effort_start_s, +6분 또는 +12분]`이다. 마지막 샘플이 구간 끝−15초보다 앞이면 `TEST_EFFORT_INCOMPLETE`다. 구간과 겹친 정지(버튼·자동 모두) 합계가 `TEST_PAUSE_TOL_S`(30초)를 넘으면 `TEST_EFFORT_PAUSED`로 무효이고, 30초 이하면 유효이며 `test_paused`를 붙인다. 멈춘 시간도 벽시계 구간에 남으므로 거리는 그만큼 짧게 잡혀 VDOT이 부풀지 않는다. 워커는 이력 전체를 매번 다시 판정하므로 과거 회차에도 이 규칙이 적용된다. `[H, 스펙 외]`

### 4.7 출력 예 (러너 A)

```jsonc
{
  "vdot": 40.1, "vdot_band": [38.6, 41.6], "vdot_calib": 40.1,
  "hr_vo2_baseline": { "a": -34.29, "b": 0.3939, "hrmax_at_calib": 188 },
  "hrmax_obs": 188, "hrmax_pred": 184.2, "hrmax": 188,
  "cs_mps": 3.389, "d_prime_m": 160, "cooper_vo2max": 46.8,
  "longest_30d_km": 5.1, "comfortable_km": 2.9, "bmi": 23.5,
  "tier": "intermediate", "confidence": "high", "flags": [],
  "last_test_at": "2026-09-10", "next_test_due_at": "2026-10-08",
  "rationale": [
    "6분·12분 VDOT 차이 0.05 → 두 테스트 모두 최대 노력으로 판정",
    "12분 최고 심박 188 → HRmax로 사용 (나이 공식 예측 184)",
    "CS 4:55/km는 T존 페이스(5:05)보다 약간 빠름 → 두 방법 일관"
  ]
}
```

---

## 5. 모듈 B — 심박존 정의와 강도 매핑

### 5.1 존 체계

사용자가 세션 시작 시 존을 고르므로, 존은 **사용자에게 보이는 심박 범위**이자 **세션 빌더가 페이스를 뽑는 %VDOT 범위**여야 한다. 두 축이 한 출처에서 나오도록 Daniels의 훈련 강도 체계 `[E1, B]`를 채택하고, E존을 둘로 나눠 5존으로 만든다.

| 존 | 라벨 | %VDOT (=%VO2max) | %HRmax | Daniels 명칭 | 세션 형태 |
|---|---|---|---|---|---|
| Z1 | 회복 | 0.59–0.66 | 0.65–0.72 | E 하단 | 연속 |
| Z2 | 편함 | 0.66–0.74 | 0.72–0.79 | E 상단 | 연속 |
| Z3 | 보통 | 0.75–0.84 | 0.80–0.89 | M | WU + 연속 + CD |
| Z4 | 힘듦 | 0.83–0.88 | 0.88–0.92 | T | WU + 20분 이하 연속(초과 시 분할) + CD |
| Z5 | 매우 힘듦 | 0.95–1.00 | 0.97–1.00 | I | WU + 3~5분 반복 + CD |

주의사항:
- 위 %는 Daniels 2판 및 공식 VDOT 계산기 기준이다. 3판은 T를 86–88% VO2max / 88–90% HRmax로 좁혔다(판별 차이). 어느 판을 따르든 **한 판으로 통일**하고 config에 판 정보를 남긴다 `[E1]`.
- Z4와 Z5 사이(88–95% VO2max)는 Daniels 체계에 훈련 존이 없다. 의도된 공백이다.
- %HRmax는 `hrmax`(§4.3-④)에 곱한다. 심박이 없는 사용자에게는 %VDOT 페이스만 보여준다.
- Swain 파생식으로 %HRmax↔%VO2max를 변환하지 **않는다**. 두 체계가 저강도에서 크게 어긋나기 때문(예: 70 %HRmax → Daniels ≈ 64 %VO2max, Swain ≈ 51 %VO2max). 존 표의 두 열은 Daniels가 제시한 쌍을 그대로 쓴다.

### 5.2 러너 A 존 표 (VDOT 40.1, HRmax 188)

| 존 | 페이스 범위 | 심박 범위 |
|---|---|---|
| Z1 | 6:59 ~ 6:23 /km | 122–135 bpm |
| Z2 | 6:23 ~ 5:50 /km | 135–149 bpm |
| Z3 | 5:47 ~ 5:17 /km | 150–167 bpm |
| Z4 | 5:20 ~ 5:05 /km | 165–173 bpm |
| Z5 | 4:47 ~ 4:35 /km | 182–188 bpm |

페이스 계산: `%VDOT × VDOT = VO2` → 2차식 역산 `v = (−0.182258 + √(0.182258² − 4·0.000104·(−4.60 − VO2))) / (2·0.000104)` → `pace = 60000 / v` (초/km).

### 5.3 세그먼트 %VDOT → 심박 타깃 변환

세션 빌더가 정한 세그먼트 %VDOT(예: WU 0.62)에 대응하는 심박은 존 표의 (%VO2max, %HRmax) 쌍을 **선형 보간**해서 구한다. 보간 점열(오름차순): (0.59, 0.65) (0.74, 0.79) (0.75, 0.80) (0.83, 0.88) (0.84, 0.89) (0.88, 0.92) (0.95, 0.97) (1.00, 1.00). 0.59 미만은 0.65, 1.00 초과는 1.00으로 클램프. 예: 0.62 → 0.678 → 127bpm; 0.66 → 0.715 → 134bpm; 0.70 → 0.753 → 142bpm; 0.80 → 0.85 → 160bpm; 0.88 → 0.92 → 173bpm; 1.00 → 188bpm.

### 5.4 존 설명 텍스트에 담아야 할 사실 (앱이 보여줄 "심박존 설명"의 내용 근거)

- Z1–Z2: 유산소 기반, 대화 가능. Daniels는 훈련량의 대부분을 여기 두라고 권고 `[E1]`; 엘리트 선수 관찰 연구에서 저강도 세션이 전체의 ~80% `[E17, B — 엘리트 자료, 일반인 근거 약함]`.
- Z3: 마라톤 페이스. 지속 가능하나 회복 비용 있음.
- Z4: 젖산역치 부근, "힘들지만 20분은 유지 가능한" 강도 `[E1]`. 연속 20분 상한.
- Z5: VO2max 강도. 3~5분 반복으로만 수행, 총량 상한 있음 `[E1]`.
- 이 텍스트는 사실 설명이며 "오늘 어떤 존을 고르라"는 추천은 포함하지 않는다(§0-1).

---

## 6. 모듈 C — 세션 빌더 (존 + 가용 시간 → 구간별 거리/페이스/심박)

### 6.1 함수 시그니처

```
build_session(available_min: float, zone: "Z1".."Z5", state: RunnerState) -> Prescription
```
순수 함수. `state`에서 읽는 것: `vdot`, `hrmax`, `longest_30d_km`, `weekly_km_prev`, `weekly_km_cur`.

### 6.2 규칙

| # | 규칙 | 값 | 근거 |
|---|---|---|---|
| C1 | **최소 시간.** Z4/Z5는 총 25분 미만이면 구성 불가 → Z2로 빌드하고 `insufficient_time_for_quality→built_as_Z2` 플래그 | 25분 | H (WU 8 + 본세트 ≥10 + CD 5) |
| C2 | **E 페이스는 길수록 느리게.** Z2 %VDOT: ≤45분 0.70, ≤75분 0.66, >75분 0.62. Z1은 Z2 값 −0.06 (하한 0.59) | | [E1] E 범위 내 배치; 단계값은 H |
| C3 | **Z3(M).** WU 5분(≤30분) 또는 8분 → M 0.80 연속 → CD 5분 | | [E1] |
| C4 | **Z4(T).** WU 8/10/12분(≤30/≤45/그 외) → T 0.88 본세트 15/20/30분(시간대별 상한) → 나머지 CD(≥5분). 본세트 > 20분이면 3분할 크루즈 인터벌(사이 조깅 1분, 0.55) | 연속 상한 20분 | [E1] "T런 약 20분", 크루즈 인터벌 |
| C5 | **Z5(I).** WU 8/12/15분 → I 1.00 반복 3분(≤30분) 또는 4분, 회복 조깅 2/3분(0.55) → CD 7/5/10분 | 반복 3~5분 | [E1] |
| C6 | **I 총량 상한.** I 구간 총거리 ≤ min(10km, 0.08 × 지난주 거리), 단 하한 2.0km | | [E1] 8%/10km 규칙; 하한 2.0km는 H (저주행 러너 보정) |
| C7 | **세션 거리 상한(하드).** 총거리 ≤ 1.10 × `longest_30d_km`. 초과 시 §6.3 순서로 축소, `session_distance_capped:a->b` 플래그 | 1.10 | [E10, A−] |
| C8 | **주간 증가 플래그(소프트).** (weekly_km_cur + 이번 세션) > 1.20 × weekly_km_prev 이면 `weekly_increase_gt_20pct` 플래그. 거리는 줄이지 않음 | 1.20 | [E11, B/C] 10% 규칙은 RCT에서 효과 없음, 20~30% 이상에서 위험 신호 |
| C9 | **WU/CD 페이스** 0.62 (E 하단), 조깅 0.55 | | H |
| C10 | **심박 타깃**은 §5.3 보간으로 세그먼트마다 부여. `hrmax` 없으면 null | | [E1] |
| C11 | **평균 페이스**는 참고값. 퀄리티 세션은 `segments`가 주 출력이다 | | — |
| C12 | **시간이 남을 때.** 총량 상한(C6)이나 거리 캡(C7)으로 시간이 남으면 CD는 최대 15분까지만 늘리고 `total_min < available_min`으로 반환, `time_unfilled:<분>` 플래그. 남는 시간을 어떻게 안내할지는 앱 층 | CD ≤ 15 | H |

C7의 근거 상세: 5,205명 18개월 코호트에서 "최근 30일 최장 러닝의 110%를 넘는 단일 세션"은 부상 위험을 10–30% 초과 시 HR 1.64, 30–100% 1.52, >100% 2.28로 높였고, 주간 총량 변화율은 유의한 연관이 없었다 `[E10]`. 관찰 연구·자기보고 부상이라는 한계가 있으나 표본과 설계가 현재 가장 강한 근거다. 따라서 **단일 세션 캡은 하드**, **주간 증가는 소프트 플래그**로 둔다.

### 6.3 거리 캡 알고리즘 (세션 모양을 유지하면서 줄이기)

```
cap_m = longest_30d_km × 1.10 × 1000
if total_m > cap_m:
    ① CD를 CD_MIN(5분)까지 줄인다
    ② WU를 WU_MIN(8분)까지 줄인다
    ③ 반복 세션(I, 크루즈 T): 마지막 반복(+앞 조깅)을 제거해도 여전히 cap 이상이면 제거. 반복 길이는 유지.
       최소 1회. 캡 아래로 과도 축소되지 않게 "제거 후에도 ≥ cap"일 때만 제거.
    ④ 남은 초과분은 본세트(E/M/T/I/jog) 시간을 비례 축소
    ⑤ 연속 E 세션(Z1/Z2)은 줄어든 총시간으로 E %VDOT를 다시 정하고(C2) 캡 거리에 맞춘다
    0.01분 미만 세그먼트 제거; capped = true; time_unfilled 플래그(C12)
```
순서의 이유: 사용자가 고른 강도(본세트)를 가장 마지막에 건드리고, 반복은 짧게 자르는 대신 개수를 줄여 Daniels의 반복 길이 규칙(I 3~5분)을 깨지 않기 위함 `[E1]`.

### 6.4 출력 예 — 러너 A, `available_min=30`, `zone=Z4`, longest_30d 5.0km, weekly_prev 15km

```json
{
  "zone": "Z4", "total_min": 30, "dist_km": 5.19, "avg_pace": "5:47",
  "capped": false, "flags": [],
  "segments": [
    { "label": "WU", "minutes": 8,  "pace": "6:43", "pct_vdot": 0.62, "hr_bpm": 127 },
    { "label": "T",  "minutes": 15, "pace": "5:05", "pct_vdot": 0.88, "hr_bpm": 173 },
    { "label": "CD", "minutes": 7,  "pace": "6:43", "pct_vdot": 0.62, "hr_bpm": 127 }
  ]
}
```

### 6.5 러너 A 세션 표 (longest_30d = 5.0km, weekly_prev = 15km)

| 시간 | 존 | 총거리 | 실제 시간 | 평균 | 본세트 | 플래그 |
|---|---|---|---|---|---|---|
| 20 | Z2 | 3.28 | 20 | 6:06 | E 6:06 (HR≈142) | |
| 20 | Z3 | 3.31 | 20 | 6:02 | M 5:29 (160) | |
| 20 | Z4 | 3.28 | 20 | 6:06 | E 6:06 | `insufficient_time_for_quality→built_as_Z2` |
| 30 | Z2 | 4.92 | 30 | 6:06 | E 6:06 | |
| 30 | Z3 | 5.14 | 30 | 5:50 | M 5:29 | |
| 30 | Z4 | 5.19 | 30 | 5:47 | T 5:05 (173) ×15분 | |
| 30 | Z5 | 5.04 | 30 | 5:57 | I 4:35 (188) 3×3분 | |
| 40 | Z5 | 5.50 | 33.5 | 6:05 | I 4:35 2×4분 | `I_volume_capped:3->2`, `session_distance_capped:6.2->5.5km`, `time_unfilled:2min` |
| 45 | Z2 | 5.50 | 33.6 | 6:06 | E 6:06 | `session_distance_capped:7.4->5.5km`, `time_unfilled:11min` |
| 45 | Z4 | 5.50 | 31 | 5:39 | T 5:05 (축소) | `session_distance_capped:7.7->5.5km`, `time_unfilled:14min` |
| 60 | Z2 | 5.50 | 33.6 | 6:06 | E 6:06 | `session_distance_capped:9.4->5.5km`, `time_unfilled:26min` |
| 60 | Z4 | 5.50 | 31 | 5:43 | T 5:05 2×~8.7분(조깅 1분) | `session_distance_capped:10.3->5.5km`, `reps_reduced`, `time_unfilled:29min` |
| 60 | Z5 | 5.50 | 41 | 6:05 | I 4:35 2×4분 | `I_volume_capped:5->2`, `session_distance_capped:6.6->5.5km`, `time_unfilled:19min` |

관찰: 러너 A는 30일 최장이 5km라서 40분 이상은 대부분 캡이 걸리고 실제 세션 시간이 입력 시간보다 짧아진다. 캡은 롱런을 완주할 때마다 10%씩 올라간다(§7.7). 다른 프로필 예시(입문 VDOT 32, 숙련 VDOT 50)는 §10 끝에 있다.

---

## 7. 모듈 D — 사후 처리와 러너 상태 갱신

### 7.1 파이프라인

```
워치 스트림 + 폰 이벤트 ─► §2.5 어댑터 ─► RunRecord
RunRecord ─► (1) 정제·품질 ─► (2) 스플릿·지표 ─► (3) 세그먼트 정렬 + 컴플라이언스(§7.10, 페이스만)
          ─► (3b) 심박 상태 지표(§7.11) ─► (4) VDOT 추정(상태 '높음' 러닝은 A경로 제외)
          ─► (5) EMA 갱신 ─► (6) HRmax 갱신 ─► (7) 거리·부하 지표 ─► (8) 플래그·신뢰도
          ─► (9) 재테스트 일정 ─► RunnerState (재계산 뷰) + run_report(§2.4 C층)
```

### 7.2 (1)(2) 정제와 지표

§2.3 필터 적용 후 1분 스플릿 생성. 러닝 지표: 총거리, 총시간(일시정지 제외), 평균 페이스, 평균/최고 심박, `%hrmax_avg`, 세그먼트별 실제 페이스(처방이 있을 때 `segments`의 시간 경계로 자름).

### 7.3 정상 상태(steady) 세그먼트 정의 — 심박 기반 추정에 쓰이는 데이터

1분 스플릿 중 다음을 모두 만족하는 것만 사용:
- 시작 5분 이후 `[E14]` (심박 상승 지연)
- 일시정지 없음
- 스플릿 내 순간 페이스 변동계수 < 8% `[H]`
- `0.63 ≤ avg_hr / hrmax ≤ 0.92` (HR–VO2 선형 가정이 성립하는 범위; Swain 1994 관측 범위와 일치) `[E3, E3b]`
- **심박 드리프트 필터** `[E14, B]`: 본세트 후반부의 (속도/심박) 효율이 전반부 대비 5% 이상 떨어지면 후반부 스플릿 제외. 장시간·더위·탈수에서 심박이 같은 강도에도 상승하므로 후반 데이터는 체력을 과소평가한다.

### 7.4 (4) VDOT 추정 — 두 경로

**A. 심박 있음: 개인 기준선 비율법** `[E3b, B]`
```
for each steady split s:
    vo2_s   = VO2(pace_s)                         # Daniels 식
    base_s  = a + b · hr_s                        # 테스트 시점 기준선 (§4.3-⑤)
    ratio_s = vo2_s / base_s
r = median(ratio_s)                               # 이상치에 강건
vdot_passive = vdot_calib × r
유효 스플릿 < 5개면 이 러닝은 갱신에 쓰지 않음.
§7.11의 condition_label == '높음'(심박이 평소보다 5% 이상 높거나 드리프트 > 5%)이면 이 러닝은 A경로 갱신에서 제외.
```
러너 A 4주 뒤 예: 심박 148에서 6:40/km(테스트 때 6:54) → ratio 1.044 → `vdot_passive = 41.88`.
가정: 같은 심박에서 더 빠른 페이스 = 같은 상대 강도에서 더 높은 VO2 = 유산소 능력 향상. 개인 내 추세 지표로는 타당하나 절대값 예측 오차는 서브맥스 테스트 일반과 같이 ±10% 수준이므로 **반드시 EMA와 변화 상한(§7.5)을 거친다**.

**B. 심박 없음(또는 hr_quality low): 컴플라이언스 계단** `[E1, B]`
Z4/Z5 처방 세션에만 적용.
```
본세트 완주(거리 ≥ 90%) and 본세트 평균 페이스 ≤ 처방 +2% and RPE ≤ 6  → vdot_passive = vdot + 0.3
본세트 미완주 or 페이스 > 처방 +5% or RPE ≥ 9                          → vdot_passive = vdot − 0.5
그 외                                                                   → 갱신 없음
```
Daniels의 실무 규칙("같은 VDOT의 T 세션을 3~4주 편하게 소화하면 1 올린다")을 세션 단위로 분해한 것. 계단 크기(+0.3/−0.5)는 H. Z1~Z3 세션에서는 계단 갱신을 하지 않는다(편한 러닝의 페이스 준수 여부는 체력 정보가 아님).

### 7.5 (5) EMA 갱신과 변화 상한

```
vdot_new = vdot + α · (vdot_passive − vdot),  α = 0.15          [H]
상한: 최근 14일 누적 변화 ≤ +1.0 / ≥ −1.0 (재테스트·공백 조정 제외)   [H; 생리적 개연성]
vdot_band 폭 ×0.95 (하한 ±0.5)
```
러너 A: 40.1 → 40.1 + 0.15·(41.88 − 40.1) = 40.37.
변화 상한의 근거: 일반 성인의 VO2max 향상은 메타분석에서 ≥2주 훈련으로 평균 +12~14%(≈ +5 ml/kg/min, 대개 8~12주) `[E15b, A]`이므로 주당 ~1% 수준이며, 하루 사이 측정 변동 자체가 5~6% `[E15, B]`다. 2주에 VDOT 1(≈2.5%)을 넘는 변화는 신호보다 노이즈일 가능성이 크다.

### 7.6 (6) HRmax 갱신
러닝 중 10초 이상 지속된 최고 심박 > `hrmax_obs` 이면 갱신(상한 220, 아티팩트 필터 통과 필수). 갱신되면 존 심박 범위와 §7.3의 %HRmax 판정도 재계산 뷰에서 자동 반영된다. 기준선 `hr_vo2_baseline`은 재테스트 때만 재고정한다.

### 7.7 (7) 거리·부하 지표
```
longest_30d_km      = max(distance of runs in last 30 days)            [E10]
weekly_km_prev/cur  = 지난 7일 / 이번 주 누적
trimp_edwards       = Σ_zone minutes_in_zone × w,  w = 1..5 for 50–60/60–70/70–80/80–90/90–100 %HRmax   [E8b, C]
srpe_load           = rpe_cr10 × duration_min                          [E9, B]
atl = EWMA(srpe_load, τ=7d) ; ctl = EWMA(srpe_load, τ=42d)              [E8, E8c, C — 서술 지표]
weekly_change_pct   = (Σ this week load − Σ last week load) / Σ last week load × 100
```
**ACWR(급성:만성 비)는 계산하지 않는다.** 임계값(0.8–1.3)은 팀 스포츠 자료를 합친 서술적 리뷰에서 나왔고, 이후 방법론 비판과 RCT에서 예측력·예방 효과가 확인되지 않았다 `[E10b, A(비판 근거)]`. 대신 위의 주간 변화율을 서술 지표로 둔다. v0에서 부하 지표는 **상태 저장과 플래그**에만 쓰이고 처방을 바꾸지 않는다.

### 7.8 (8) 플래그
| 플래그 | 조건 |
|---|---|
| `weekly_increase_gt_20pct` | weekly_change_pct(거리 기준) > 20 |
| `hard_within_48h` | 이번 세션과 직전 Z4/Z5 세션 간격 < 48h (기록만) |
| `hr_quality_low` / `gps_quality_low` | §2.3 |
| `passive_drift_gt_2` | \|vdot_passive − vdot_calib\| > 2.0 (재테스트 트리거) |
| `decoupling_gt_5pct` | §7.3 드리프트 필터 발동 |
| `compliance:<tag>` | §7.10 방향 태그(`too_fast`, `too_slow`, `cut_short`, `paused_often`) 복사 |
| `condition:<label>` | §7.11 상태 라벨 복사 |

### 7.9 (9) 재테스트 일정과 공백 처리
- 정기: `next_test_due_at = last_test_at + 28일`. 재테스트는 **12분 테스트 1회**만(6분·R1 반복 불필요). 결과로 `vdot_calib`, `hr_vo2_baseline`(앵커2는 최근 30일 steady 스플릿의 중앙값 사용), `hrmax_obs` 재고정. `[E15, E15b]` 근거: 측정 변동(5~6%) 대비 기대 향상(주 ~1%)을 넘기려면 4주 이상 필요.
- 트리거: `passive_drift_gt_2` 발생, 또는 마지막 테스트 후 56일 경과, 또는 공백 복귀.
- 공백(마지막 러닝 후 ≥14일): `vdot × (1 − 0.02 × (공백 주 − 2))`, 하한 0.90·vdot, 재테스트 예약. `[E12, B]` 근거: 고도 훈련자는 3주 내 VO2max −7%, 8주 −16%; 최근 훈련 시작자는 2~4주에 −3.6~6%. 계수 0.02/주는 후자에 맞춘 보수적 값(H).

### 7.10 컴플라이언스 판정 — "계획대로 뛰었나" (페이스 단일 판정)

**원칙.** 판정은 세션 평균이 아니라 **세그먼트 단위**로 하고, 기준은 **페이스와 완료율만** 쓴다. 심박은 판정에 쓰지 않는다(§3.1 이유; §7.11로 분리). 사용자가 통제할 수 있는 것(페이스)만 평가하고, 통제할 수 없는 것(심박·더위·센서)은 상태 정보로 분리하는 것이 목적이다.

**① 세그먼트 정렬.** 폰 이벤트(`segment_start/end`)가 있으면 그 경계(`alignment="events"`), 없으면 처방의 계획 시간을 활동 시간축(`t_active_s`)에 순서대로 얹어 자름(`alignment="planned"`). 세그먼트 실제 지표: `actual_min`, `actual_pace`(경계 거리 보간), `pace_dev = (실제 − 처방)/처방`(양수 = 느림), `completion = min(1, 실제/계획)`, `avg_hr`(표시용), `user_pauses`.

**② 세그먼트 합격 기준.** 허용폭은 소비자 GPS 거리 오차 3~6% `[E21]`를 감안해 3~5%로 둔다. **E·WU·CD는 빨리 뛰면 실패**다. 편한 날을 계획보다 세게 뛰는 것이 러너의 가장 흔한 편차이며 `[E22]`, 평균 페이스만 보면 이것이 "잘 뛴 것"으로 보인다.

| 세그먼트 | 페이스 편차 허용 (빠른 쪽 / 느린 쪽) | 완료율 하한 | 비고 |
|---|---|---|---|
| WU / CD | −3% / +15% | 80% | 빠르면 `too_fast` |
| E (Z1/Z2) | −3% / +10% | 90% | |
| M (Z3) | −4% / +4% | 90% | |
| T (Z4) | −4% / +4% | 90% | 크루즈 인터벌은 각 T 구간 개별 판정 |
| I (Z5) 각 반복 | −5% / +5% | 90% (반복 수 ≥ 계획) | |
| jog | 판정 안 함 | — | 걷기 허용 |
| 언덕(`altitude` 있고 상승 ≥ 15 m/km) | 양쪽 +3% 완화 | | `[H]` |
| 트레드밀(`distance_source=manual`) | 페이스 판정 생략 | 완료율만 | |

세그먼트 점수: 허용폭 안이면 100, 벗어나면 `100 − 50 × (초과량/허용폭)`(하한 0), 완료율이 하한 미달이면 `× 완료율/하한`.

**③ 세션 점수·라벨·방향 태그.**
```
score = 0.7 × 본세트(E/M/T/I) 가중평균 + 0.3 × WU/CD 가중평균   (가중 = 계획 분)
라벨:  미완료   본세트 완료율 < 60%
       계획대로 score ≥ 85 이고 본세트 완료율 ≥ 90%
       대체로   70 ≤ score < 85 (또는 ≥85이지만 완료율 < 90%)
       벗어남   score < 70
방향 태그(복수): too_fast | too_slow | cut_short(본세트 완료율 < 90%) | paused_often(본세트 내 수동 정지 ≥ 2)
```
`hr_too_high`는 판정 태그가 아니다. 심박 관련 정보는 전부 §7.11의 상태 라벨로 나간다.

**④ 모델이 쓰는 곳.** §7.4-B 계단 갱신의 조건("본세트 완주 + 페이스 편차 ≤ +2% + RPE ≤ 6")은 이 판정의 세그먼트 지표에서 읽는다. `alignment="planned"`인 러닝은 판정 신뢰도를 한 단계 낮춰 기록한다(이벤트가 없으면 사용자가 구간을 언제 바꿨는지 모름).

**⑤ 픽스처 결과(러너 A, 30분 Z4; 부록 A2로 재현).**
| 시나리오 | 결과 |
|---|---|
| T를 2% 빠르게, 심박 +6bpm, CD 중 수동 정지 47초, WU 중 자동 정지 22초 | `score 100, 계획대로, tags []` / `duration_s 1799, elapsed_s 1869, pauses [auto 22s, user 47s]` |
| 계획 그대로 | `score 100, 계획대로` |
| T를 8% 느리게 + 20분에 스트림 절단 | `score 41.7, 벗어남, tags [cut_short, too_slow], flag session_truncated, 본세트 완료율 0.80` |

### 7.11 심박 상태 지표 — "그날 몸 상태" (판정 아님)

**정의.** 심박은 판정 대신 **현재 체력 기준으로 기대되는 심박 대비 실제 심박**을 상태 지표로 낸다.
```
대상 스플릿: 각 세그먼트의 첫 90초 제외(심박 지연 [E14]), jog 제외, 0.63 ≤ HR/HRmax ≤ 0.92, hr_stale=false
r = vdot / vdot_calib                              # 현재 체력 / 기준선 시점 체력
기대 심박(페이스 p) = (VO2(p)/r − a) / b            # 기준선 직선을 현재 체력으로 스케일
hr_cost_ratio  = median( 실제 HR / 기대 HR )
decoupling_pct = (전반부 speed/HR − 후반부 speed/HR) / 전반부  × 100
유효 샘플 < 60개(≈1분)면 계산하지 않음 (reason=insufficient_steady_hr)

라벨:  낮음        ratio − 1 < −3%
       평소 수준   −3% ≤ ratio − 1 ≤ +2%
       조금 높음   +2% < ratio − 1 ≤ +5%
       높음        ratio − 1 > +5%  또는 decoupling > 5%
```
기대 심박을 **테스트 시점 고정값이 아니라 현재 VDOT로 스케일**하는 이유: 체력이 좋아진 뒤에도 매번 "상태 좋음"으로 읽히지 않게 하기 위함. 장기 추세는 §7.4-A(패시브 VDOT)가 흡수하고, 그 추세 대비 하루의 편차만 상태로 읽는다. 두 계산은 같은 비율에서 갈라진 것이며, 임계값 ±2%/5%는 저강도 심박의 일간 변동계수 4~5% `[E24]`를 반영한 것이다.

**용도는 세 가지로 한정한다.** (a) 사용자 표시("오늘 심박이 평소보다 조금 높았어요"), (b) `높음`이면 §7.4-A 패시브 VDOT 갱신에서 제외(더운 날·컨디션 나쁜 날을 체력 하락으로 오판 방지), (c) 로그. **판정 점수(§7.10)에는 섞지 않는다.**

**픽스처(러너 A).** 심박 +6bpm → `ratio 1.033, 조금 높음, 제외 안 함`; 계획 그대로 → `0.993, 평소 수준`; 심박 +12bpm → `1.073, 높음, 패시브 VDOT 제외`.

---

## 8. 상수표 (→ `config`)

등급: **A** 동료심사·대규모/반복 검증 또는 공식 지침 채택 · **B** 동료심사 단일 연구, 또는 널리 채택된 실무 권위서 · **C** 근거 약함/논쟁 중, 실무 관행 · **H** 휴리스틱(출처 없음, 튠 대상)

| 키 | 값 | 모듈 | 등급 | 근거 |
|---|---|---|---|---|
| `DANIELS_VO2_COEF` | (−4.60, 0.182258, 0.000104) | A,B,C,D | B | E1 |
| `DANIELS_PCT_COEF` | (0.8, 0.1894393, −0.012778, 0.2989558, −0.1932605) | A,C,D | B | E1 |
| `ZONES_PCT_VDOT` | Z1 .59–.66, Z2 .66–.74, Z3 .75–.84, Z4 .83–.88, Z5 .95–1.00 | B | B | E1 (2판) |
| `ZONES_PCT_HRMAX` | Z1 .65–.72, Z2 .72–.79, Z3 .80–.89, Z4 .88–.92, Z5 .97–1.00 | B | B | E1 (2판) |
| `TEST_DURATIONS_MIN` | (6, 12) | A | A/B | E5a, E5b, E2 |
| `TEST_PAUSE_TOL_S` | 30 (6·12분은 구간과 겹친 모든 정지, 20분은 버튼 없이 멈춘 시간) | A | H | — (§4.6 ②·④) |
| `COOPER_COEF` | (504.9, 44.73) | A | B | E2 (역산식) |
| `TANAKA_COEF` | (208, 0.7) | A | A | E4 |
| `SWAIN_DERIVED_COEF` | (37.182, 0.6463), 유효 63–92 %HRmax | 비교용 참조식·회귀 테스트. 초기화에는 사용하지 않음 | B (파생식) | E3 |
| `STEADY_HR_RANGE` | (0.63, 0.92) | D | B | E3, E3b |
| `HRMAX_SUSTAIN_S` | 10 | A,D | H | — |
| `VDOT_MISMATCH_TH` | 2.5 | A | H | — |
| `PACING_FAIL_RATIO` | 1.15 | A | H | — |
| `SUBMAX_RPE_TH` | 8 (CR10) | A | B | E9, E18 |
| `SUBMAX_HR_RATIO` | 0.85 | A | H | E4 |
| `DPRIME_RANGE_M` | (0, 600) | A | C | E5c |
| `EASY_NOT_EASY_HR` | 0.82 | A | B | E1 |
| `VDOT_BAND_INIT` | high ±1.5 / med ±2.5 / low ±4.0 | A | H | — |
| `E_PCT_BY_DURATION` | ≤45: .70, ≤75: .66, >75: .62 | C | H (E1 범위 내) | E1 |
| `Z1_OFFSET` | −0.06 (하한 .59) | C | H | — |
| `M_PCT`, `T_PCT`, `I_PCT` | .80, .88, 1.00 | C | B | E1 |
| `WU_PCT`, `CD_PCT`, `JOG_PCT` | .62, .62, .55 | C | H | — |
| `QUALITY_MIN_TOTAL_MIN` | 25 | C | H | — |
| `T_CONT_MAX_MIN` | 20 | C | B | E1 |
| `T_WORK_BY_DURATION` | ≤30: 15, ≤45: 20, else 30 | C | H | — |
| `T_CRUISE_REPS`, `T_CRUISE_REST_MIN` | 3, 1 | C | B/H | E1 |
| `I_REP_MIN` | ≤30분: 3, else 4 | C | B | E1 (3~5분) |
| `I_REST_MIN` | ≤30분: 2, else 3 | C | H | E1 (≤ 반복 시간) |
| `I_VOLUME_CAP` | min(10km, 0.08×weekly_prev), 하한 2.0km | C | B / H(하한) | E1 |
| `SESSION_DIST_CAP_RATIO` | 1.10 × longest_30d | C | A− | E10 |
| `WEEKLY_INCREASE_FLAG` | 1.20 | C,D | B/C | E11 |
| `WU_MIN`, `CD_MIN`, `CD_MAX` | 8, 5, 15 | C | H | — |
| `SPLIT_PACE_CV_MAX` | 0.08 | D | H | — |
| `DECOUPLING_TH` | 0.05 | D | B | E14 |
| `MIN_STEADY_SPLITS` | 5 | D | H | — |
| `EMA_ALPHA` | 0.15 | D | H | — |
| `VDOT_RATE_LIMIT_14D` | ±1.0 | D | H (E15/E15b로 정당화) | E15, E15b |
| `STAIRCASE_UP/DOWN` | +0.3 / −0.5 | D | H (E1 규칙 분해) | E1 |
| `STAIRCASE_PACE_TOL` | +2% (성공) / +5% (실패) | D | H | — |
| `STAIRCASE_RPE` | ≤6 성공 / ≥9 실패 | D | H | E9 |
| `EDWARDS_ZONES` | 50–60/…/90–100 %HRmax, w=1..5 | D | C | E8b |
| `EWMA_TAU_ATL/CTL` | 7 / 42 일 | D | C | E8, E8c |
| `RETEST_INTERVAL_D` | 28 | D | B (측정오차 논증) | E15, E15b |
| `RETEST_MAX_GAP_D` | 56 | D | H | — |
| `PASSIVE_DRIFT_RETEST` | 2.0 | D | H | — |
| `DETRAIN_START_D` | 14 | D | B | E12 |
| `DETRAIN_PER_WEEK` | 0.02, 하한 0.90 | D | H (E12 범위 내) | E12 |
| `BMI_FLAG` | 30 | A | C | E16 |
| `HR_ARTIFACT` | 40 < hr < 220, 점프 ≤ 15 bpm/s, 유효율 ≥ 80% | D | H | — |
| `GPS_ARTIFACT` | 속도 ≤ 8 m/s, 정지 ≥ 10s = pause, 제거율 ≤ 5% | D | H | — |
| `ADAPTER.SEQ_GAP_FLAG_RATIO` | 0.05 | 어댑터 | H | — |
| `ADAPTER.PACE_SPEED_MISMATCH` | 0.02 | 어댑터 | H | — |
| `ADAPTER.HR_VALID_RATIO_MIN` | 0.80 | 어댑터 | H | — |
| `ADAPTER.PAUSE_DIST_GROW_M` | 5 (일시정지 중 거리 증가 허용) | 어댑터 | H | — |
| `COMPLIANCE.TOL` | WU/CD (−3%, +15%, 완료 80%) · E (−3%, +10%, 90%) · M/T (±4%, 90%) · I (±5%, 90%) | D §7.10 | B/H | E21(허용폭 근거), E22(빠르면 실패) |
| `COMPLIANCE.HILLY` | 상승 ≥ 15 m/km → 양쪽 +3% | D | H | — |
| `COMPLIANCE.MAIN_WEIGHT` | 0.7 | D | H | — |
| `COMPLIANCE.LABELS` | 계획대로 ≥85 · 대체로 ≥70 · 벗어남 <70 · 미완료 완료율 <60% | D | H | — |
| `COMPLIANCE.USER_PAUSES_TAG` | 본세트 내 수동 정지 ≥ 2 | D | H | — |
| `CONDITION.SEG_HEAD_EXCLUDE_S` | 90 | D §7.11 | B | E14 (심박 지연) |
| `CONDITION.LEVELS` | 낮음 <−3% · 평소 ≤+2% · 조금 높음 ≤+5% · 높음 >+5% 또는 decoupling >5% | D | B | E24 (일간 CV 4~5%) |
| `CONDITION.MIN_SAMPLES` | 60 | D | H | — |

---

## 9. 근거 자료 목록과 공신력 평가

각 항목은 2026-09-10 웹 검증을 거쳤다. "검증 메모"는 원문 확인 결과 흔한 인용 오류나 주의점이다.

| ID | 서지 | 이 문서에서 뒷받침하는 것 | 등급 | 검증 메모 |
|---|---|---|---|---|
| **E1** | Daniels J, Gilbert J. *Oxygen Power: Performance Tables for Distance Runners.* 자가출판, 1979 (OCLC 30094144). / Daniels J. *Daniels' Running Formula.* Human Kinetics, 1판 1998 · 2판 2005 · 3판 2014 · 4판 2021. | VDOT 두 공식; 존 %VO2max·%HRmax; T 연속 20분; I 반복 3~5분; I ≤ 8%/10km; T ≤ 10%; VDOT는 pseudo-VO2max | **B** | 동료심사 아님, 실무에서 가장 널리 채택. 공식은 책에 수식 형태로 인쇄되어 있지 않고 이후 공개·역공학된 것이며 여러 독립 재구현이 일치함. 존 %는 **판마다 다름**(3판 T 86–88%/88–90%). 인쇄 표는 손반올림이 있어 공식값과 ±0.5 차이 가능. |
| **E2** | Cooper KH. A means of assessing maximal oxygen intake. *JAMA* 1968;203(3):201-204. doi:10.1001/jama.1968.03140030033008 | 12분 테스트; VO2max 추정 | **B** | 원논문 회귀는 miles = 0.3138 + 0.0278·VO2max (n=115, 남성 공군, r=0.897). (d−504.9)/44.73은 그 **역산**. 연령·성별 등급표는 논문에 없음(대중서 유래). Penry 2011(JSCR 25:597)은 저체력에서 과소·고체력에서 과대 추정 편향 보고. |
| **E3** | Swain DP, Abernathy KS, Smith CS, Lee SJ, Bunn SA. Target heart rates for the development of cardiorespiratory fitness. *MSSE* 1994;26(1):112-116. doi:10.1249/00005768-199401000-00019 | %HRmax↔%VO2max 비교식·steady 범위의 참고 근거. R1 대체 초기화 제거 | **B** | n=162(남81/여81, 18–34세). 논문은 40/60/80/85 %VO2max에서 평균 63/76/89/92 %HRmax를 보고. **회귀식 0.6463·x+37.182는 논문에 없음** — 이 네 평균에 후행 적합한 파생식(ShapeSense). 유효범위 63–92 %HRmax 밖 외삽 금지. |
| **E3b** | Swain DP, Leutholtz BC. Heart rate reserve is equivalent to %VO2 reserve, not to %VO2max. *MSSE* 1997;29(3):410-414. / Swain et al. *MSSE* 1998;30(2):318-321 (트레드밀). / ACSM Position Stand 1998, 2011(Garber et al.). | 개인 내 HR–VO2 선형 관계(§4.3-⑤, §7.4-A의 전제); %HRR≈%VO2R이 ACSM 표준 | **A** | 안정시 심박이 있으면 %HRR≈%VO2R 방식이 더 정확하고 ACSM 표준(→ §12). 본 스펙은 HRrest가 없어 개인 2점 직선으로 대체. |
| **E4** | Tanaka H, Monahan KD, Seals DR. Age-predicted maximal heart rate revisited. *JACC* 2001;37(1):153-156. doi:10.1016/S0735-1097(00)01054-8 / Nes BM et al. *Scand J Med Sci Sports* 2013;23(6):697-704 (HUNT: 211−0.64·age) | HRmax 예측 208−0.7·age (관측값 없을 때) | **A** | 351연구 메타분석 + 실험 n=514, SD≈10bpm, ACSM 채택. Nes(211−0.64·age, n=3,320)도 동급이나 노르웨이 단일 코호트; 두 식 차이 < 개인 오차. 실측이 항상 우선. |
| **E5** | Monod H, Scherrer J. The work capacity of a synergic muscular group. *Ergonomics* 1965;8(3):329-338. | Critical Power/Speed 개념 기원 | **A** | 국소 근육군 연구; 전신 운동 확장은 Moritani 1981. "무한 지속 가능" 전제는 이후 반박됨. |
| **E5a** | Hill DW. The critical power concept: a review. *Sports Med* 1993;16(4):237-254. | 두 시험 간 ≥5분 차, 1~10분 시험 권고 | **B** | 러닝 d=CS·t+D′ 형태는 Ettema 1966·Hughson 1984 공로. "2~15분" 범위는 Hill이 아니라 Jones 2010/Poole 2016 출처. |
| **E5b** | Jones AM, Vanhatalo A, Burnley M, Morton RH, Poole DC. Critical power: implications for determination of VO2max and exercise tolerance. *MSSE* 2010;42(10):1876-1890. / Poole DC et al. *MSSE* 2016;48:2320-2334. | CS = 중강도/고강도 경계, LT보다 위; 시험 2~15분; CS 지속 한계 ~20~40분 | **A** | CS가 MLSS보다 위라는 주장은 Exeter 그룹 입장으로 논쟁 중(Dotan 2022). 러너 D′ 값은 이 논문에 없음(사이클 W′만). |
| **E5c** | Galbraith A, Hopker J, Lelliott S, Diddams L, Passfield L. A single-visit field test of critical speed. *IJSPP* 2014;9(6):931-935. doi:10.1123/ijspp.2013-0507 | 필드 CS는 신뢰(r=0.89, CV 0.4%), **D′는 불신**(r=0.13–0.33, CV 13%) | **B** | n=10 남성 훈련 러너. 같은 저자 2011 논문은 OMICS 계열(약탈적 의심) 저널 → 인용 금지. |
| **E6** | Riegel PS. Athletic records and human endurance. *American Scientist* 1981;69(3):285-290. | 등가 기록 교차 검증(§10) | **C** | *American Scientist*는 편집 검토 잡지(동료심사 저널 아님). 논문의 지수는 그룹별 1.05~1.08(남자 러닝 1.077); 1.06은 반올림 관행값. 3.5~230분 유효. 기록 보유자 데이터 기반. |
| **E7** | Vickers AJ, Vertosick EA. An empirical study of race times in recreational endurance runners. *BMC Sports Sci Med Rehabil* 2016;8:26. doi:10.1186/s13102-016-0052-y | 하프 이상 예측은 일반 러너에게 낙관적 → 등가 기록의 마라톤 값은 표시 주의 | **B** | n=2,303 자기보고 웹 설문. Riegel(k=1.07 기준)이 마라톤에서 ≥10분 빠르게 예측(약 50%). 보정식 계수는 부록 파일에 있어 미확인 → 이 스펙에서 보정식 사용 안 함. |
| **E8** | Banister EW, Calvert TW, Savage MV, Bach T. A systems model of training for athletic performance. *Aust J Sports Med* 1975;7(3):57-61. / Calvert et al. *IEEE Trans SMC* 1976;6(2):94-102. / Banister 1991 in *Physiological Testing of the High-Performance Athlete* (HK). | 피트니스–피로 모델, TRIMP 개념 | **B** | 원 TRIMP는 HR reserve 필요(본 스펙 미사용). 모수(τ 45/15일)는 소수 선수 적합값; Hellard 2006은 모델이 ill-conditioned임을 보임. 서술 지표로만 사용. |
| **E8b** | Edwards S. *The Heart Rate Monitor Book.* Fleet Feet Press, 1993. | 존별 가중 TRIMP(1~5) | **C** | 대중서. Foster 2001의 기준 척도로 쓰여 문헌에 진입. HRmax만 있어도 계산 가능해 채택. |
| **E8c** | Coggan A. Performance Management Chart (TrainingPeaks 문서). | ATL 7일 / CTL 42일 EWMA | **C** | 실무 단순화(이득 계수 제거), 적합값 아님. |
| **E9** | Foster C, Florhaug JA, Franklin J, et al. A new approach to monitoring exercise training. *JSCR* 2001;15(1):109-115. / Foster C. *MSSE* 1998;30(7):1164-1168 (monotony/strain). | sRPE 부하(CR10×분); CR10 앵커 | **B** | n=12+14, **Edwards 존 TRIMP** 대비 검증(Banister TRIMP 아님). Haddad 2017 리뷰(36연구) r=0.75–0.88. |
| **E10** | Frandsen JSB, Hulme A, Parner ET, … Bertelsen ML, **Nielsen RO**. How much running is too much? Identifying high-risk running sessions in a 5200-person cohort study. *BJSM* 2025;59(17):1203-1210. doi:10.1136/bjsports-2024-109380 | 단일 세션 ≤ 1.10 × 30일 최장 (하드 캡) | **A−** | 5,205명, 588,071세션, 18개월 전향 코호트. HR 1.64(10–30% 초과)/1.52(30–100%)/2.28(>100%). 주간 변화율·ACWR은 연관 없음(ACWR은 역방향). 한계: 자기보고 부상, Garmin 사용자 편향(78% 남성, 평균 46세), 관찰 연구. 제1저자는 Frandsen, Nielsen은 교신. |
| **E10b** | Impellizzeri FM et al. Acute:Chronic Workload Ratio: conceptual issues and fundamental pitfalls. *IJSPP* 2020;15(6):907-913. / Wang C et al. *Sports Med* 2020;50:1243-1254. / Impellizzeri et al. *Sports Med* 2021;51:581-592. / Dalen-Lorentsen T et al. *BJSM* 2021 (클러스터 RCT n=482, 효과 없음). 원 출처: Gabbett TJ. *BJSM* 2016;50:273-280 (서술 리뷰), Hulin BT et al. *BJSM* 2016;50:231-236 (럭비). | **ACWR 미채택** 결정 | **A** (비판 근거) | 0.8–1.3 "스위트스폿"은 팀 스포츠 자료 합산 서술 리뷰 출처. 수학적 결합, 임의 분모로도 같은 상관, RCT 예방 효과 없음. 러닝 자료 없음. |
| **E11** | Buist I et al. No effect of a graded training program on the number of running-related injuries in novice runners: RCT. *AJSM* 2008;36(1):33-39. / Nielsen RO et al. Excessive progression in weekly running distance and risk of running-related injuries. *JOSPT* 2014;44(10):739-747. / Damsted C et al. *JOSPT* 2019;49(4):230-238. | 주간 증가 20% 소프트 플래그 | **B/C** | 10% 규칙은 RCT(n=532)에서 효과 없음. >30% 증가는 거리 관련 부상 HR 1.59(P=.07, 경계). 20–60% 증가 → 21일 위험 +22.6%. "20%"는 이 사이의 휴리스틱. |
| **E12** | Coyle EF et al. Time course of loss of adaptations after stopping prolonged intense endurance training. *J Appl Physiol* 1984;57(6):1857-1864. / Mujika I, Padilla S. Detraining Part I. *Sports Med* 2000;30(2):79-87. | 공백 후 VDOT 하향 | **B** | Coyle n=7 고도훈련자: 12–21일 −7%, 56일 −16%. Mujika: 최근 훈련 시작자는 2–4주 −3.6~6%. 0.02/주 계수는 후자에 맞춘 H. |
| **E13b** | Riebe D, Franklin BA, Thompson PD, et al. Updating ACSM's recommendations for exercise preparticipation health screening. *MSSE* 2015;47(11):2473-2479. | 나이 기준 폐기; 비활동+질환은 강도 무관 의료 확인 | **A** | 흔한 오인용 주의: "격렬 운동 시 확인"은 **활동 중인** 유질환자에 해당. 비활동 유질환자는 강도 무관. |
| **E14** | Coyle EF, González-Alonso J. Cardiovascular drift during prolonged exercise. *Exerc Sport Sci Rev* 2001;29(2):88-92. / Wingo JE et al. *MSSE* 2005;37(2):248-255. / Wingo, Ganio, Cureton. *ESSR* 2012;40(2):88-94. | 후반 스플릿 제외(드리프트 필터) | **B** | 15→55분 사이 HR +11%, SV −13%; 더위·탈수가 증폭. 소규모 실험실 연구 위주. |
| **E15** | (재테스트 간격 논증) Katch VL, Sady SS, Freedson P. Biological variability in maximum aerobic power. *MSSE* 1982;14(1):21-25. | VO2max 일간 생물학적 변동 ≈5~6% | **B** | "4주마다"를 직접 명시한 지침은 없음. 측정 변동 대비 기대 향상 속도로 정당화. |
| **E15b** | Milanović Z, Sporiš G, Weston M. Effectiveness of HIT and continuous endurance training for VO2max improvements: meta-analysis. *Sports Med* 2015;45(10):1469-1481. | 일반 성인 향상 폭 (+12~14%, ≈+5 ml/kg/min) → 변화 상한 | **A** | 28시험, n=723, 18–45세. |
| **E15c** | Hickson RC, Bomze HA, Holloszy JO. *J Appl Physiol* 1977;42(3):372-376. | 10주간 VO2max 선형 증가 | **B** | n=8, 극단적 프로토콜. "선형" 근거로만. |
| **E16** | Buist I et al. Predictors of running-related injuries in novice runners. *AJSM* 2010;38(2):273-280. / Nielsen RO et al. *Orthop J Sports Med* 2013;1(1). | BMI ≥ 30 플래그 | **C** | BMI 기울기 효과(남성 HR 1.15/kg·m⁻²)는 있으나 ">30" 컷오프는 유의하지 않음(P=.15). 플래그 전용. |
| **E17** | Seiler S. *IJSPP* 2010;5(3):276-291. / Stöggl T, Sperlich B. *Front Physiol* 2014;5:33. / Silva Oliveira P et al. *Sports Med* 2024;54:2071-2095 (메타). | 존 설명 텍스트의 "저강도 비중" 사실 | **B** (엘리트) / **C** (일반인) | 80/20은 엘리트 세션 수 기준. 일반 러너 RCT(Muñoz 2014, Festa 2020)는 차이 없음. 처방 규칙으로 쓰지 않음. |
| **E18** | Scherr J et al. Associations between Borg's RPE and physiological measures. *Eur J Appl Physiol* 2013;113(1):147-155. | RPE 앵커의 생리적 타당성 | **B** | n=2,560, **Borg 6–20 척도**(CR10 아님). 젖산역치 RPE ≈ 13.6/20. CR10 변환 시 근사임을 명시. |
| **E19** | ACSM's Guidelines for Exercise Testing and Prescription, 12판, 2025, Appendix C. | (선택) 칼로리 추정 VO2 = 0.2·v + 0.9·v·grade + 3.5 | **B** | 속도 > 134 m/min 유효; 훈련된 선수에서 ~15% 과대(Koutlianos 2013). v0 필수 아님. |
| **E20** | Pettitt RW, Jamnick N, Clark IE. 3-min all-out exercise test for running. *Int J Sports Med* 2012;33(6):426-431. | (미채택 대안) 3분 올아웃 CS 테스트 | **B** | 소비자 GPS로 D′ 신뢰도 낮음 → 미채택 사유. |
| **E21** | Gilgen-Ammann R, Schweizer T, Wyss T. Accuracy of distance recordings in eight positioning-enabled sport watches: instrument validation study. *JMIR mHealth uHealth* 2020;8(6):e17118. doi:10.2196/17118 | 컴플라이언스 페이스 허용폭 3~5% | **B** | 8종 GPS 워치 필드 검증, 거리 오차 대략 3~6%(환경별 차이). 1분 스플릿 단위 오차는 더 크므로 판정은 세그먼트 평균으로. |
| **E22** | Foster C, Heimann KM, Esten PL, Brice G, Porcari JP. Differences in perceptions of training by coaches and athletes. *S Afr J Sports Med* 2001;8(2):3-7. / Inoue A et al. Internal training load perceived by athletes and planned by coaches: systematic review and meta-analysis. *Sports Med Open* 2022;8:35. | "편한 날을 세게, 힘든 날을 약하게" 편차가 가장 흔함 → E/WU/CD는 빠르면 실패 | **B** (2001) / **A** (2022 메타) | 2001은 소규모; 2022 메타분석이 같은 방향을 확인. |
| **E23** | Gillinov S et al. Variable accuracy of wearable heart rate monitors during aerobic exercise. *MSSE* 2017;49(8):1697-1703. doi:10.1249/MSS.0000000000001284 / Pasadyn SR et al. Accuracy of commercially available heart rate monitors in athletes: a prospective study. *Cardiovasc Diagn Ther* 2019;9(4):379-385. | 심박을 판정 기준에서 제외한 근거(손목 센서 오차) | **B** | n=50; 흉부 스트랩 일치계수 0.99 vs 손목 기기 0.67~0.92, 기기·운동 종류에 따라 편차. |
| **E24** | Lamberts RP, Lemmink KA, Durandt JJ, Lambert MI. Variation in heart rate during submaximal exercise: implications for monitoring training. *J Strength Cond Res* 2004;18(3):641-645. doi:10.1519/1533-4287(2004)18<641:VIHRDS>2.0.CO;2 | 서브맥스 심박 일간 변동 → 상태 라벨 임계 ±2%/5%, 심박 판정 배제 | **B** | 저강도에서 CV 큼(약 4~5%), 고강도에서 작음(약 1~2%). |

**검증에서 드러난 핵심 교정 사항 요약**: (1) Swain 회귀식과 Cooper 역산식은 "널리 인용되지만 원문에 없는" 파생식이다 → 출처 표기 시 "derived from"을 붙인다. (2) D′는 처방에 쓰지 않는다. (3) ACWR은 채택하지 않는다. (4) Riegel 지수·Daniels 존 %는 판/그룹에 따라 다르므로 config에 출처 판을 기록한다. (5) BJSM 2025 논문 제1저자는 Frandsen이다. (6) v0.2: 컴플라이언스 판정에서 심박을 제외하고 페이스 단일 판정으로 확정(E22~E24), 심박은 상태 지표(§7.11)로 분리.

---

## 10. 테스트 벡터 (러너 A) — 유닛 테스트 고정값

입력: 나이 34, 175cm, 72kg. R1 20분 2.9km 평균심박 148. R2 6분 1,380m. R3 12분 2,600m 최고심박 188. 세션 표는 `longest_30d=5.0km`, `weekly_prev=15km` 가정.

```
BMI 23.5 | HRmax_pred 184.2 | HRmax_obs 188
CS 3.389 m/s (4:55/km) | D' 160 m
%VO2max(6)=1.0692  %VO2max(12)=0.9919
VDOT6 40.05 | VDOT12 40.10 | VDOT 40.1
Cooper 46.8
R1: 6:54/km, 78.7 %HRmax → Swain 파생식 적용 시 implied VDOT 37.4 (인구식 편향 예시)
HR–VO2 baseline: a=−34.29, b=0.3939 ; (a+b·188)/0.9919 = 40.10 ✓

존(페이스 / 심박):
 Z1 6:59~6:23 / 122–135   Z2 6:23~5:50 / 135–149   Z3 5:47~5:17 / 150–167
 Z4 5:20~5:05 / 165–173   Z5 4:47~4:35 / 182–188
세그먼트 심박: 0.62→127, 0.66→134, 0.70→142, 0.80→160, 0.88→173, 1.00→188

등가 기록 (Daniels [E1] / Riegel 1.06 from 12분 [E6], 교차 검증용):
 1K 4:12 / 4:21   3K 14:00 / 13:58   5K 24:03 / 24:00
 10K 49:54 / 50:02   Half 1:50:40 / 1:50:24   Full 3:49:09 / 3:50:11   (하프 이상은 E7 주의)

세션 빌더: §6.5 표 전체. 대표값 —
 (30, Z4) → 5.19km, WU 8@6:43/127 · T 15@5:05/173 · CD 7@6:43/127
 (30, Z5) → 5.04km, I 3×3분@4:35/188, 조깅 2분
 (45, Z2) → capped 7.4→5.5km, 33.6분, time_unfilled:11min
 (60, Z4) → capped, reps_reduced, T 2×8.7분, 5.5km/31분
 (20, Z4) → built_as_Z2, 3.28km

다른 프로필 (세션 빌더):
 입문 B (VDOT 32, HRmax 178, longest 3.0, weekly 8):
   (25, Z2) → 3.30km/24.0분, E 7:17/134     (30, Z3) → 3.30km/23.4분, WU5·M 13.4@6:34/151·CD5
   (30, Z4) → 3.30km/23.2분, WU8·T 10.2@6:05/164·CD5
 숙련 C (VDOT 50, HRmax 185, longest 15.0, weekly 40):
   (60, Z2) → 11.19km/60분, E 5:22/132       (50, Z4) → 10.45km/50분, WU12·T 3×9.3@4:15/170(조깅1)·CD8
   (60, Z5) → 9.42km/48분, WU15·I 3×4@3:50/185(조깅3)·CD15, I_volume_capped:5->3, time_unfilled:12min
   (90, Z3) → 16.5km/78.2분, WU8·M 65.2@4:36/157·CD5, capped 19.1->16.5

어댑터·컴플라이언스·상태 지표 픽스처 (부록 A2 `adapter_compliance.py` 실행):
 합성 스트림: PREPARING 5s → USER_STARTING 3s → ACTIVE (30분 Z4 처방) → ENDING → ENDED, 1초 간격
 시나리오1 (T 2% 빠름, 심박 +6bpm, WU 중 AUTO 정지 20s, CD 중 USER 정지 45s):
   adapter: duration_s 1799, elapsed_s 1869, distance 5125.1m, pauses [auto 22s, user 47s], hr_quality ok, pre_run_hr 88
   segments(planned): WU dev −0.1% comp 1.0 · T 4:59 dev −1.9% comp 1.0 · CD dev 0.0% comp 0.998 user_pauses 1
   compliance: score 100 · 계획대로 · tags [] ; condition: ratio 1.033 · 조금 높음 · 제외 안 함
 시나리오2 (계획 그대로): score 100 · 계획대로 ; condition 0.993 · 평소 수준
 시나리오3 (T 8% 느림, 심박 +12bpm, 20분에 스트림 절단): score 41.7 · 벗어남 · tags [cut_short, too_slow] · 본세트 완료율 0.80
   flags [session_truncated] ; condition 1.073 · 높음 · 패시브 VDOT 제외

사후 처리: 4주 뒤 HR148@6:40 ×6 스플릿 → ratio 1.044 → passive 41.88 → EMA 40.37
 HR 175(93%) 스플릿만 → None (범위 밖)
 계단: 40.1 → 40.4 / 39.6
```

---

## 11. 구현 가이드

```
running_model/
  config.py            # §8 상수 전부. 출처 판(E1 edition 등) 기록
  core/formulas.py     # daniels_vo2, daniels_pct, vdot_from_effort, speed_for_vo2, race_time,
                       # critical_speed, cooper_vo2max, hrmax_tanaka, swain_derived
  core/zones.py        # ZONES, zone_paces(vdot), zone_hr(hrmax), hr_target_for_pct(pct, hrmax)
  test_model.py        # 모듈 A: init_state_from_tests(profile, runs[3]) -> RunnerState
  session_builder.py   # 모듈 C: build_session(available_min, zone, state) -> Prescription
  adapter_watch.py     # §2.5: adapt_watch_stream(messages, phone_events) -> RunRecord (상태 머신, 품질 플래그)
  compliance.py        # §7.10: align_segments(prescription, run, events) ; compliance(aligned, rpe) -> score/label/tags
  condition.py         # §7.11: condition(aligned, run, baseline, vdot, vdot_calib, hrmax) -> ratio/label
  post_run.py          # 모듈 D: process_run(state, run, prescription|None) -> StateDelta (위 셋을 호출)
  report.py            # §2.4 C층: build_run_report(run, aligned, compliance, condition, state_before, state_after)
  state.py             # rebuild_state(user_id, as_of) : 원본 로그 전체 재생 (이벤트 소싱)
  quality.py           # HR/GPS 필터, 스플릿, steady 세그먼트, 드리프트 필터
  tests/test_vectors.py     # §10 고정값
  tests/fixtures/watch_*.json  # 합성 워치 스트림(부록 A2 생성기) + 실기기 덤프(확보 시)
```

구현 원칙:
- 모든 모듈 함수는 **순수 함수**. I/O·DB는 바깥에서.
- `rebuild_state`는 `RunRecord`·`Prescription`·`UserProfile` 로그를 시간순으로 재생해 상태를 만든다. 상태 스냅샷을 캐시해도 되지만 진실 원천은 로그.
- 존·페이스·심박 표는 저장하지 않고 `vdot`·`hrmax`에서 매번 계산한다.
- 반올림은 출력 직전에만. 내부는 float.
- 시간 단위: 내부 초(s)·미터(m)·m/min(속도). 페이스는 초/km로 저장, 문자열 포맷은 표시층.
- 엣지: 심박 null 처리(모든 심박 로직 분기), 러닝 중 GPS 유실(거리 보간 후 `gps_quality`), 트레드밀(GPS 없음 → 수동 거리 입력 시 `distance_source="manual"`), 12분 미완주(테스트 무효 → 재측정), 같은 날 2회 러닝(주간 합산·48h 플래그).

참조 구현(부록 A)은 위 규칙을 그대로 코드로 옮긴 것이며 §10 수치를 생성한다. 그대로 포팅해도 되고, 검증용으로만 써도 된다.

---

## 12. 미결 사항 / 데이터 갭 (기획팀 결정 필요)

| 항목 | 왜 필요한가 | 없을 때 스펙의 처리 |
|---|---|---|
| **성별** | Cooper 등급표·인구 백분위는 성별 필수 [E2] | 등급 표시 생략 |
| **안정시 심박** (예: 러닝 시작 전 1분 측정) | %HRR≈%VO2R이 ACSM 표준이고 개인 편차가 작음 [E3b] | 개인 2점 직선(§4.3-⑤)으로 대체 |
| **러닝 이력(최근 6개월 빈도·거리)** | `tier`·`longest_30d` 초기값 정확도 | 테스트 3회 거리로만 초기화 |
| **기온/습도** (날씨 API) | 심박 드리프트 필터 정밀화 [E14] | 데이터 내 드리프트 탐지만 사용 |
| 캡으로 시간이 남을 때의 안내 | 계산 층은 채우지 않음(§6.3) | 앱 층 결정 |
| **워치 메시지 간격** | 1초인지, 지표별로 다른지 → 스플릿·steady 판정 신뢰도 | 어댑터는 불규칙 간격을 허용하도록 작성됨(시간 가중) |
| **워치 `heartRate.status`(센서 접촉 상태)** | 손목 센서 탈락 구간 제거 [E23] | 범위·점프·stale 필터만 사용 |
| **케이던스, 고도, 거리 소스 필드** | 케이던스 락 필터, 언덕 보정, 트레드밀 구분 | 언덕 완화·케이던스 락 필터 비활성 |
| **세션 시작 메시지** (`startedAt`, `tzOffsetMin`, 기기·센서 종류) | 시간축 기준, 주간 집계, 기기별 허용폭 | 첫 `ACTIVE`를 시작으로 사용(워밍업 초반 수 초 손실 가능) |
| **가이드 세션 중 자동 일시정지 정책** | 회복 조깅 중 정지 시 계획 시계와 어긋남(§2.5) | 워치 앱에서 자동 일시정지 OFF 권장 |
| **폰 구간 이벤트 기록** | `alignment="events"` 없으면 판정 신뢰도 하락 | 계획 시간으로 자름(`planned`) |
| Daniels 판 선택 | 존 % 차이 [E1] | 2판/공식 계산기 값 사용 중 |
| 주(week) 경계 | `weekly_km_*` 정의 | 월~일, 사용자 시간대 |
| 칼로리 표시 여부 | 몸무게가 현재 미사용 필드 | 필요 시 ACSM 식 [E19]로 추가 (속도 > 134 m/min 유효) |
| 단일 3분 올아웃 테스트 도입 여부 | 테스트 횟수 축소 가능 | 소비자 GPS에서 D′ 신뢰도 낮아 미채택 [E20] |

---

## 부록 A. 참조 구현 (Python)

### A1. 공식·존·세션 빌더 — §10 테스트 벡터 생성기 (`reference_impl.py`)

이 코드는 스펙의 공식과 규칙을 그대로 옮긴 것이며, 실행하면 §10의 수치가 출력된다. 포팅 시 함수 이름과 config 키를 그대로 유지하면 문서와 1:1로 대응된다.

```python
"""
러닝 앱 계산 층 — 참조 구현 & 테스트 벡터 생성기
(스펙 문서의 수치는 전부 이 스크립트로 생성/검증됨)
"""
import math

# ---------- E1. Daniels & Gilbert (1979) ----------
def vo2_at_speed(v_mpm: float) -> float:
    """달리기 속도(m/min)에서의 산소 소비량 추정 (ml/kg/min)"""
    return -4.60 + 0.182258 * v_mpm + 0.000104 * v_mpm ** 2

def pct_vo2max_sustainable(t_min: float) -> float:
    """t분 동안 전력으로 유지 가능한 VO2max 비율 (0.8~1.2 정도)"""
    return 0.8 + 0.1894393 * math.exp(-0.012778 * t_min) + 0.2989558 * math.exp(-0.1932605 * t_min)

def vdot_from_effort(dist_m: float, t_min: float) -> float:
    """최대 노력 기록(거리, 시간) -> VDOT"""
    return vo2_at_speed(dist_m / t_min) / pct_vo2max_sustainable(t_min)

def speed_for_vo2(vo2: float) -> float:
    """VO2 -> 속도(m/min). 2차식 역산 (양의 근)"""
    a, b, c = 0.000104, 0.182258, -4.60 - vo2
    return (-b + math.sqrt(b * b - 4 * a * c)) / (2 * a)

def pace_sec_per_km(v_mpm: float) -> float:
    return 1000.0 / v_mpm * 60.0

def race_time_min(vdot: float, dist_m: float) -> float:
    """VDOT와 거리 -> 최대 노력 예상 시간(분). 이분탐색"""
    lo, hi = 0.5, 600.0
    for _ in range(100):
        mid = (lo + hi) / 2
        if vo2_at_speed(dist_m / mid) / pct_vo2max_sustainable(mid) > vdot:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2

# ---------- E5. Critical Speed (Monod & Scherrer 1965; Hill 1993; Jones 2010) ----------
def critical_speed(d1_m, t1_s, d2_m, t2_s):
    cs = (d2_m - d1_m) / (t2_s - t1_s)          # m/s
    d_prime = d1_m - cs * t1_s                  # m
    return cs, d_prime

# ---------- E2. Cooper (1968) 역산식 ----------
def cooper_vo2max(dist12_m: float) -> float:
    return (dist12_m - 504.9) / 44.73

# ---------- E4. Tanaka (2001) ----------
def hrmax_tanaka(age: float) -> float:
    return 208 - 0.7 * age

# ---------- E3. Swain 1994 파생 회귀 (유효범위 63~92 %HRmax) ----------
def pct_vo2max_from_pct_hrmax(pct_hrmax: float) -> float:
    return (pct_hrmax - 37.182) / 0.6463

# ---------- 개인별 HR–VO2 선형 보정 (E3b: HR–VO2 선형성; Åstrand/ACSM 서브맥스 원리) ----------
def fit_hr_vo2(points):
    """points: [(hr_bpm, vo2)] -> (a, b) for VO2 = a + b*HR (최소제곱)"""
    n = len(points); sx = sum(h for h, _ in points); sy = sum(v for _, v in points)
    sxx = sum(h*h for h, _ in points); sxy = sum(h*v for h, v in points)
    b = (n*sxy - sx*sy) / (n*sxx - sx*sx); a = (sy - b*sx) / n
    return a, b

def passive_vdot_from_fit(a, b, hrmax):
    """회귀선을 HRmax까지 외삽한 VO2 ≈ 12분 최대노력 VO2 (=0.992 VDOT)"""
    return (a + b*hrmax) / pct_vo2max_sustainable(12)

# ---------- 존 정의 (E1 Daniels, 2nd ed. 기준 %VO2max / %HRmax) ----------
ZONES = {
    #  zone: (%VO2max lo, hi, %HRmax lo, hi, 라벨)
    "Z1": (0.59, 0.66, 0.65, 0.72, "회복"),
    "Z2": (0.66, 0.74, 0.72, 0.79, "편함(E)"),
    "Z3": (0.75, 0.84, 0.80, 0.89, "보통(M)"),
    "Z4": (0.83, 0.88, 0.88, 0.92, "힘듦(T)"),
    "Z5": (0.95, 1.00, 0.97, 1.00, "매우 힘듦(I)"),
}

def fmt_pace(sec):
    m, s = divmod(int(round(sec)), 60)
    return f"{m}:{s:02d}"

def fmt_time(minutes):
    h, rem = divmod(int(round(minutes * 60)), 3600)
    m, s = divmod(rem, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"

# ---------- 세션 빌더 ----------
CFG = dict(
    E_PCT_SHORT=0.70, E_PCT_MID=0.66, E_PCT_LONG=0.62,   # E 페이스 %VDOT (≤45 / ≤75 / >75분)
    M_PCT=0.80, T_PCT=0.88, I_PCT=1.00,
    WU_PCT=0.62, CD_PCT=0.62, JOG_PCT=0.55,
    T_CONT_MAX_MIN=20, T_CRUISE_REST_MIN=1,
    I_REP_MIN_SHORT=3, I_REP_MIN=4, I_REST_SHORT=2, I_REST=3,
    QUALITY_MIN_TOTAL=25, I_FLOOR_KM=2.0, WU_MIN=8, CD_MIN=5,            # 이 시간 미만이면 Z4/Z5 세션 불가
    SESSION_DIST_CAP_RATIO=1.10,     # 30일 최장 × 1.1  (E10)
)

def e_pct(total_min):
    if total_min <= 45: return CFG["E_PCT_SHORT"]
    if total_min <= 75: return CFG["E_PCT_MID"]
    return CFG["E_PCT_LONG"]

def build_session(T, zone, vdot, hrmax, longest_30d_km, weekly_km_prev=None):
    """(가용 시간 분, 선택 존, 러너 상태) -> 세그먼트 리스트 + 요약
    캡 적용 순서: ① CD를 CD_MIN까지 ② WU를 WU_MIN까지 ③ 반복 세션은 반복 수 감소(반복 길이 유지)
                 ④ 연속 본세트는 시간 비례 축소. 연속 E 세션은 캡 뒤 실제 시간으로 E 페이스 재계산.
    시간이 남으면(총량 상한 등) CD는 CD_MAX까지만 늘리고 total_min < T 로 반환 (time_unfilled 플래그)."""
    flags = []
    v = lambda p: speed_for_vo2(p * vdot)
    CD_MAX = 15
    if zone in ("Z4", "Z5") and T < CFG["QUALITY_MIN_TOTAL"]:
        flags.append("insufficient_time_for_quality→built_as_Z2"); zone = "Z2"

    def continuous_E(minutes, z):
        p = e_pct(minutes) if z == "Z2" else max(0.59, e_pct(minutes) - 0.06)
        return [("E", minutes, v(p), p)]

    segs = []
    if zone in ("Z1", "Z2"):
        segs = continuous_E(T, zone)
    elif zone == "Z3":
        wu = 5 if T <= 30 else 8; cd = 5
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"]),
                ("M", T - wu - cd, v(CFG["M_PCT"]), CFG["M_PCT"]),
                ("CD", cd, v(CFG["CD_PCT"]), CFG["CD_PCT"])]
    elif zone == "Z4":
        wu = 8 if T <= 30 else 10 if T <= 45 else 12
        work = min(T - wu - 5, 15 if T <= 30 else 20 if T <= 45 else 30)
        cd = T - wu - work
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"])]
        if work <= CFG["T_CONT_MAX_MIN"]:
            segs.append(("T", work, v(CFG["T_PCT"]), CFG["T_PCT"]))
        else:
            reps, rest = 3, CFG["T_CRUISE_REST_MIN"]; per = (work - rest * (reps - 1)) / reps
            for i in range(reps):
                segs.append(("T", per, v(CFG["T_PCT"]), CFG["T_PCT"]))
                if i < reps - 1: segs.append(("jog", rest, v(CFG["JOG_PCT"]), CFG["JOG_PCT"]))
        segs.append(("CD", cd, v(CFG["CD_PCT"]), CFG["CD_PCT"]))
    elif zone == "Z5":
        wu = 8 if T <= 30 else 12 if T <= 45 else 15
        cd = 7 if T <= 30 else 5 if T <= 45 else 10
        rep = CFG["I_REP_MIN_SHORT"] if T <= 30 else CFG["I_REP_MIN"]
        rest = CFG["I_REST_SHORT"] if T <= 30 else CFG["I_REST"]
        n = int((T - wu - cd + rest) // (rep + rest))
        i_speed = v(CFG["I_PCT"])
        max_i_km = 10.0 if weekly_km_prev is None else max(CFG["I_FLOOR_KM"], min(10.0, 0.08 * weekly_km_prev))
        n_cap = max(1, int((max_i_km * 1000) // (i_speed * rep)))
        if n_cap < n:
            flags.append(f"I_volume_capped:{n}->{n_cap}"); n = n_cap
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"])]
        for i in range(n):
            segs.append(("I", rep, i_speed, CFG["I_PCT"]))
            if i < n - 1: segs.append(("jog", rest, v(CFG["JOG_PCT"]), CFG["JOG_PCT"]))
        used = sum(s[1] for s in segs)
        cd_actual = min(T - used, CD_MAX)
        if T - used > CD_MAX: flags.append(f"time_unfilled:{T - used - CD_MAX:.0f}min")
        segs.append(("CD", cd_actual, v(CFG["CD_PCT"]), CFG["CD_PCT"]))

    dist = lambda ss: sum(m * s for _, m, s, _ in ss) / 1000
    cap_km = longest_30d_km * CFG["SESSION_DIST_CAP_RATIO"]
    capped = False
    if dist(segs) > cap_km:
        capped = True; flags.append(f"session_distance_capped:{dist(segs):.1f}->{cap_km:.1f}km")
        target_m = cap_km * 1000
        def over(): return dist(segs) * 1000 - target_m
        # ① CD -> CD_MIN, ② WU -> WU_MIN
        for lab, floor in (("CD", CFG["CD_MIN"]), ("WU", CFG["WU_MIN"])):
            for i, (l, m, s, p) in enumerate(segs):
                if l == lab and over() > 0 and m > floor:
                    reducible_m = (m - floor) * s
                    cut = min(reducible_m, over()); segs[i] = (l, m - cut / s, s, p)
        # ③ 반복 세션: 마지막 반복(+앞 조깅)을 제거해도 여전히 캡 이상이면 제거 (최소 1회 유지, 캡 밑으로 과도 축소 금지)
        main_labels = ("E", "M", "T", "I")
        def n_reps(): return sum(1 for s in segs if s[0] in main_labels)
        while over() > 0 and n_reps() > 1 and any(s[0] == "jog" for s in segs):
            idx = max(i for i, s in enumerate(segs) if s[0] in main_labels)
            rep_m = segs[idx][1] * segs[idx][2] + (segs[idx - 1][1] * segs[idx - 1][2] if segs[idx - 1][0] == "jog" else 0)
            if dist(segs) * 1000 - rep_m < target_m: break
            del segs[idx]
            if segs[idx - 1][0] == "jog": del segs[idx - 1]
            flags.append("reps_reduced")
        # ④ 연속 본세트 비례 축소
        if over() > 0:
            main_idx = [i for i, s in enumerate(segs) if s[0] in main_labels]
            main_m = sum(segs[i][1] * segs[i][2] for i in main_idx)
            if main_m > 0:
                r = max(0.0, (main_m - over()) / main_m)
                segs = [(l, m * r, s, p) if i in main_idx else (l, m, s, p) for i, (l, m, s, p) in enumerate(segs)]
        segs = [s for s in segs if s[1] > 0.01]
        # 연속 E 세션은 줄어든 시간 기준으로 E 페이스 재계산 후 캡 거리에 맞춤
        if zone in ("Z1", "Z2"):
            p = e_pct(sum(s[1] for s in segs)) if zone == "Z2" else max(0.59, e_pct(sum(s[1] for s in segs)) - 0.06)
            segs = [("E", cap_km * 1000 / v(p), v(p), p)]
    total_min = sum(s[1] for s in segs)
    if total_min < T - 0.5 and not any(f.startswith("time_unfilled") for f in flags):
        flags.append(f"time_unfilled:{T - total_min:.0f}min")

    def hr_target(p):
        pts = [(0.59, 0.65), (0.74, 0.79), (0.75, 0.80), (0.83, 0.88), (0.84, 0.89), (0.88, 0.92), (0.95, 0.97), (1.00, 1.00)]
        if p <= pts[0][0]: return pts[0][1]
        for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
            if x0 <= p <= x1: return y0 + (y1 - y0) * (p - x0) / (x1 - x0)
        return 1.0
    out = [dict(label=l, minutes=round(m, 1), pace=fmt_pace(pace_sec_per_km(s)), pct_vdot=round(p, 2),
                hr_bpm=int(round(hr_target(p) * hrmax))) for l, m, s, p in segs]
    d = dist(segs)
    return dict(zone=zone, total_min=round(total_min, 1), dist_km=round(d, 2),
                avg_pace=fmt_pace(pace_sec_per_km(d * 1000 / total_min)) if total_min else None,
                capped=capped, flags=flags, segments=out)

# ================== 테스트 벡터 (러너 A) ==================
if __name__ == "__main__":
    age, height_cm, weight_kg = 34, 175, 72
    d6, d12 = 1380, 2600          # 6분 / 12분 최대노력 거리
    easy20_km, easy20_hr = 2.9, 148  # 1회차 20분 편한 러닝
    hr_peak_12 = 188

    print("== A. 초기 테스트 ==")
    cs, dp = critical_speed(d6, 360, d12, 720)
    print(f"BMI = {weight_kg/(height_cm/100)**2:.1f}")
    print(f"HRmax(Tanaka) = {hrmax_tanaka(age):.1f}  | HRmax_obs = {hr_peak_12}")
    print(f"CS = {cs:.4f} m/s ({fmt_pace(1000/cs)}/km), D' = {dp:.1f} m")
    v6, v12 = vdot_from_effort(d6, 6), vdot_from_effort(d12, 12)
    print(f"%VO2max(6)={pct_vo2max_sustainable(6):.4f}  %VO2max(12)={pct_vo2max_sustainable(12):.4f}")
    print(f"VDOT6={v6:.2f} VDOT12={v12:.2f} VDOT={(v6+v12)/2:.2f}")
    vdot = round((v6 + v12) / 2, 1)
    print(f"Cooper VO2max = {cooper_vo2max(d12):.1f}")
    print(f"easy20: pace {fmt_pace(20*60/easy20_km)}/km, %HRmax = {easy20_hr/hr_peak_12:.3f}")
    print(f"  Swain-derived %VO2max at that HR = {pct_vo2max_from_pct_hrmax(easy20_hr/hr_peak_12*100)/100:.3f}")
    ve = 20*60/easy20_km; v_mpm = 1000/ve*60
    print(f"  VO2 at easy pace = {vo2_at_speed(v_mpm):.2f} -> implied VDOT (Swain) = {vo2_at_speed(v_mpm)/(pct_vo2max_from_pct_hrmax(easy20_hr/hr_peak_12*100)/100):.1f}")

    print("\n== B. 존 테이블 (VDOT=%.1f, HRmax=%d) ==" % (vdot, hr_peak_12))
    for z, (plo, phi, hlo, hhi, lab) in ZONES.items():
        print(f"{z} {lab:10s} %VDOT {plo:.2f}-{phi:.2f} pace {fmt_pace(pace_sec_per_km(speed_for_vo2(plo*vdot)))}~{fmt_pace(pace_sec_per_km(speed_for_vo2(phi*vdot)))} | HR {hlo:.2f}-{hhi:.2f} = {int(round(hlo*hr_peak_12))}-{int(round(hhi*hr_peak_12))} bpm")

    print("\n== 등가 기록 ==")
    for nm, d in [("1K",1000),("3K",3000),("5K",5000),("10K",10000),("Half",21097.5),("Full",42195)]:
        t = race_time_min(vdot, d)
        print(f"{nm:>4}: {fmt_time(t)}  ({fmt_pace(t*60/(d/1000))}/km)  Riegel1.06 from 12min: {fmt_time(12*(d/d12)**1.06)}")

    print("\n== C. 세션 빌더 (longest_30d=5.0km, weekly_prev=15km) ==")
    import json
    for T in (20, 30, 45, 60):
        for z in ("Z2", "Z3", "Z4", "Z5"):
            r = build_session(T, z, vdot, hr_peak_12, 5.0, 15.0)
            main = [s for s in r["segments"] if s["label"] in ("E","M","T","I")]
            print(f"T={T:>2} {z}: dist {r['dist_km']:>5.2f}km avg {r['avg_pace']} | main {main[0]['label']} {main[0]['pace']}/km HR~{main[0]['hr_bpm']} x{len(main)} | flags={r['flags']}")
    print("\nJSON 예시 (T=30, Z4):")
    print(json.dumps(build_session(30, "Z4", vdot, hr_peak_12, 5.0, 15.0), ensure_ascii=False, indent=1))

    print("\n== D. 사후 처리: 개인별 HR–VO2 기준선 & 패시브 VDOT ==")
    # 테스트 시점 기준선: (HRmax, VO2@12분페이스) + (편한 러닝 HR, VO2@편한 페이스) 2점 직선
    vo2_12 = vo2_at_speed(d12/12)
    vo2_easy = vo2_at_speed(1000/(20*60/easy20_km)*60)
    a0, b0 = fit_hr_vo2([(hr_peak_12, vo2_12), (easy20_hr, vo2_easy)])
    print(f"baseline: VO2_base(HR) = {a0:.2f} + {b0:.4f}*HR   (anchors: {hr_peak_12}bpm->{vo2_12:.2f}, {easy20_hr}bpm->{vo2_easy:.2f})")
    print(f"check: passive at HRmax = {passive_vdot_from_fit(a0,b0,hr_peak_12):.2f} == VDOT_calib {vdot}")
    def passive_vdot(segments, a0, b0, vdot_calib, hrmax):
        """segments: [(pace_sec_km, hr_bpm)] 유효 세그먼트 -> 패시브 VDOT (중앙값 비율)"""
        ratios = []
        for pace, hr in segments:
            if not (0.63 <= hr/hrmax <= 0.92): continue
            vo2 = vo2_at_speed(1000/pace*60); base = a0 + b0*hr
            ratios.append(vo2/base)
        if not ratios: return None
        ratios.sort(); r = ratios[len(ratios)//2]
        return vdot_calib * r
    # 4주 뒤 편한 러닝: 심박 148에서 6:40/km (테스트 때 6:54) 6개 스플릿
    segs_new = [(400, 148)]*6
    est = passive_vdot(segs_new, a0, b0, vdot, hr_peak_12)
    print(f"4주 뒤 HR148@6:40 -> passive VDOT = {est:.2f}  (ratio {est/vdot:.3f})")
    alpha = 0.15; cur = vdot
    new = cur + alpha*(est - cur); new = min(new, cur + 1.0)
    print(f"EMA(α=0.15, 14일 상한 +1.0): {cur} -> {new:.2f}")
    # 유효범위 밖 예: 심박 175 (93%) -> 제외
    print("HR 175 (93% HRmax) 세그먼트만 있으면 ->", passive_vdot([(330,175)], a0, b0, vdot, hr_peak_12))
    # 컴플라이언스 계단 (심박 없음): T세션 완주 + RPE<=6 -> +0.3, 실패/RPE>=9 -> -0.5
    print("staircase: 40.1 -> +0.3 =", round(vdot+0.3,1), "/ -0.5 =", round(vdot-0.5,1))
```

### A2. 워치 어댑터·컴플라이언스·상태 지표 — §2.5, §7.10, §7.11 (`adapter_compliance.py`)

`reference_impl.py`를 import한다. 실행하면 합성 워치 스트림 3개 시나리오로 §10의 픽스처 결과가 출력된다. `synth_watch_messages`는 실기기 덤프를 확보하기 전까지의 테스트 픽스처 생성기다.

```python
"""
워치 스트림 어댑터(§2.5) · 컴플라이언스 판정(§7.10) · 심박 상태 지표(§7.11) — 참조 구현
입력: 갤럭시 워치 앱이 보내는 메시지 스트림
  { sessionId, sequence, sentAt, heartRate{value, sampledAt}, pace{secondsPerKm, sampledAt},
    speed{metersPerSecond, sampledAt}, distance{meters, calculatedAt}, state }
state ∈ PREPARING, USER_STARTING, ACTIVE, USER_PAUSING, USER_PAUSED, USER_RESUMING,
        AUTO_PAUSING, AUTO_PAUSED, AUTO_RESUMING, ENDING, ENDED
"""
import math, statistics
from reference_impl import vo2_at_speed, speed_for_vo2, pace_sec_per_km, fmt_pace

ADAPTER_CFG = dict(
    SEQ_GAP_FLAG_RATIO=0.05,     # 유실 메시지 비율 상한
    HR_MIN=40, HR_MAX=220, HR_JUMP_PER_S=15,
    SPEED_MAX_MPS=8.0,           # 2:05/km 초과는 아티팩트
    PACE_SPEED_MISMATCH=0.02,    # |1000/speed − pace| / pace
    HR_VALID_RATIO_MIN=0.80,
)
COMPLIANCE_CFG = dict(
    # 세그먼트 라벨별 페이스 허용폭: (빠른 쪽 한계, 느린 쪽 한계), 완료율 하한
    TOL={"WU": (-0.03, 0.15, 0.80), "CD": (-0.03, 0.15, 0.80),
         "E":  (-0.03, 0.10, 0.90), "M": (-0.04, 0.04, 0.90),
         "T":  (-0.04, 0.04, 0.90), "I": (-0.05, 0.05, 0.90)},
    HILLY_GAIN_M_PER_KM=15, HILLY_EXTRA_TOL=0.03,
    MAIN_WEIGHT=0.7,
    LABELS=[(85, "계획대로"), (70, "대체로"), (0, "벗어남")],
    INCOMPLETE_COMPLETION=0.60,
    USER_PAUSES_TAG=2,
)
CONDITION_CFG = dict(
    SEG_HEAD_EXCLUDE_S=90,       # 각 세그먼트 첫 90초 제외(심박 지연)
    HR_RANGE=(0.63, 0.92),       # %HRmax
    LEVELS=[(-0.03, "낮음"), (0.02, "평소 수준"), (0.05, "조금 높음"), (9.9, "높음")],
    DECOUPLING_TH=0.05,
)

PAUSE_STATES = {"USER_PAUSING", "USER_PAUSED", "USER_RESUMING", "AUTO_PAUSING", "AUTO_PAUSED", "AUTO_RESUMING"}
PRE_STATES = {"PREPARING", "USER_STARTING"}
END_STATES = {"ENDING", "ENDED"}

# ---------------------------------------------------------------- §2.5 어댑터
def _ts(m):
    """메시지 대표 시각: distance.calculatedAt > heartRate.sampledAt > sentAt"""
    if m.get("distance") and m["distance"].get("calculatedAt") is not None: return m["distance"]["calculatedAt"]
    if m.get("heartRate") and m["heartRate"].get("sampledAt") is not None: return m["heartRate"]["sampledAt"]
    return m["sentAt"]

def adapt_watch_stream(messages):
    """메시지 리스트(sequence 오름차순) -> 정규 RunRecord(dict)."""
    flags, samples, pauses = [], [], []
    session_start = session_end = None
    pause_open = None
    pre_run_hr = []
    last_hr_sampled_at = None; last_hr = None; last_hr_t = None
    last_dist = None
    seq_prev = None; seq_gaps = 0
    hr_total = hr_valid = 0

    for m in messages:
        seq = m["sequence"]
        if seq_prev is not None and seq != seq_prev + 1: seq_gaps += seq - seq_prev - 1
        seq_prev = seq
        s = m["state"]

        if s in PRE_STATES:
            if m.get("heartRate"): pre_run_hr.append(m["heartRate"]["value"])
            continue
        if s in END_STATES:
            if session_end is None: session_end = _ts(m)
            break
        if s in PAUSE_STATES:
            if session_start is None:
                flags.append("pause_before_active_ignored"); continue
            if pause_open is None:
                pause_open = {"start_ms": _ts(m), "type": "user" if s.startswith("USER") else "auto"}
            if m.get("distance") and last_dist is not None and m["distance"]["meters"] > last_dist + 5:
                flags.append("distance_increased_while_paused")
            continue
        if s != "ACTIVE":
            flags.append(f"unknown_state:{s}"); continue

        # ---- ACTIVE ----
        if session_start is None: session_start = _ts(m)
        if pause_open is not None:
            pause_open["end_ms"] = _ts(m); pauses.append(pause_open); pause_open = None

        t_ms = _ts(m)
        dist = m["distance"]["meters"] if m.get("distance") else (last_dist or 0.0)
        if last_dist is not None and dist < last_dist - 1.0: flags.append("distance_non_monotonic")
        last_dist = max(dist, last_dist or 0)

        speed = m["speed"]["metersPerSecond"] if m.get("speed") else None
        pace = m["pace"]["secondsPerKm"] if m.get("pace") else None
        if speed is not None and speed > ADAPTER_CFG["SPEED_MAX_MPS"]: speed = None; flags.append("speed_artifact")
        if speed and pace and abs(1000 / speed - pace) / pace > ADAPTER_CFG["PACE_SPEED_MISMATCH"]:
            flags.append("pace_speed_mismatch")

        hr = None; hr_stale = False
        if m.get("heartRate"):
            hr_total += 1
            hv, hs = m["heartRate"]["value"], m["heartRate"]["sampledAt"]
            if hs == last_hr_sampled_at:
                hr_stale = True                                   # 새 측정 아님
            elif not (ADAPTER_CFG["HR_MIN"] < hv < ADAPTER_CFG["HR_MAX"]):
                flags.append("hr_out_of_range")
            elif last_hr is not None and last_hr_t is not None and abs(hv - last_hr) / max(1e-3, (hs - last_hr_t) / 1000) > ADAPTER_CFG["HR_JUMP_PER_S"]:
                flags.append("hr_jump")
            else:
                hr = hv; hr_valid += 1
            last_hr_sampled_at = hs
            if hr is not None: last_hr, last_hr_t = hv, hs

        samples.append(dict(t_ms=t_ms, dist_m=dist, speed_mps=speed, hr=hr, hr_stale=hr_stale))

    if session_start is None:
        return dict(valid=False, flags=flags + ["no_active_samples"])
    if pause_open is not None:                 # 일시정지 중 스트림 종료
        pause_open["end_ms"] = samples[-1]["t_ms"]; pauses.append(pause_open)
    if session_end is None:
        session_end = samples[-1]["t_ms"]; flags.append("session_truncated")
    if seq_prev is not None and seq_gaps / max(1, len(messages)) > ADAPTER_CFG["SEQ_GAP_FLAG_RATIO"]:
        flags.append("transport_quality_low")
    hr_quality = "ok" if hr_total and hr_valid / hr_total >= ADAPTER_CFG["HR_VALID_RATIO_MIN"] else ("none" if hr_total == 0 else "low")

    # 활동 시간축 t_active (일시정지 제외)
    paused_before = 0.0
    p_iter = sorted(pauses, key=lambda p: p["start_ms"])
    out = []
    for smp in samples:
        pb = sum((p["end_ms"] - p["start_ms"]) for p in p_iter if p["end_ms"] <= smp["t_ms"])
        out.append({**smp, "t_s": (smp["t_ms"] - session_start) / 1000, "t_active_s": (smp["t_ms"] - session_start - pb) / 1000})
    duration_s = out[-1]["t_active_s"] if out else 0
    return dict(valid=True, session_start_ms=session_start, session_end_ms=session_end,
                elapsed_s=(session_end - session_start) / 1000, duration_s=duration_s,
                distance_m=out[-1]["dist_m"] if out else 0, samples=out,
                pauses=[{**p, "duration_s": (p["end_ms"] - p["start_ms"]) / 1000} for p in p_iter],
                pre_run_hr=statistics.median(pre_run_hr) if pre_run_hr else None,
                hr_quality=hr_quality, flags=sorted(set(flags)))

# ---------------------------------------------------------------- 세그먼트 정렬
def _interp_dist(samples, t_active):
    """활동 시간 t_active에서의 누적 거리(선형 보간)"""
    prev = None
    for s in samples:
        if s["t_active_s"] >= t_active:
            if prev is None: return s["dist_m"]
            r = (t_active - prev["t_active_s"]) / max(1e-6, s["t_active_s"] - prev["t_active_s"])
            return prev["dist_m"] + r * (s["dist_m"] - prev["dist_m"])
        prev = s
    return samples[-1]["dist_m"]

def align_segments(prescription, run, events=None):
    """세그먼트 경계 결정 후 실제 지표 계산.
    events: [{"type":"segment_start","idx":i,"t_active_s":..}, {"type":"segment_end",...}] (폰 기록) 또는 None → 계획 시간으로 자름"""
    segs = prescription["segments"]; samples = run["samples"]; total_active = run["duration_s"]
    bounds = []
    if events:
        alignment = "events"
        for i in range(len(segs)):
            st = next((e["t_active_s"] for e in events if e["type"] == "segment_start" and e["idx"] == i), None)
            en = next((e["t_active_s"] for e in events if e["type"] == "segment_end" and e["idx"] == i), None)
            bounds.append((st, en))
    else:
        alignment = "planned"; t = 0.0
        for sg in segs:
            st, en = t, min(t + sg["minutes"] * 60, total_active); bounds.append((st, en)); t += sg["minutes"] * 60
    actual = []
    for i, (sg, (st, en)) in enumerate(zip(segs, bounds)):
        if st is None or en is None or en <= st or st >= total_active:
            actual.append(dict(idx=i, label=sg["label"], planned_min=sg["minutes"], planned_pace=sg["pace"],
                               actual_min=0.0, actual_pace=None, pace_dev=None, completion=0.0, avg_hr=None, user_pauses=0)); continue
        d = _interp_dist(samples, en) - _interp_dist(samples, st); dur = en - st
        pace = dur / (d / 1000) if d > 0 else None
        planned_pace_s = _pace_to_sec(sg["pace"])
        dev = (pace - planned_pace_s) / planned_pace_s if pace else None
        hrs = [s["hr"] for s in samples if st <= s["t_active_s"] < en and s["hr"] is not None]
        # 이 세그먼트 안에서 발생한 수동 일시정지 수
        seg_start_ms = next((s["t_ms"] for s in samples if s["t_active_s"] >= st), None)
        seg_end_ms = next((s["t_ms"] for s in samples if s["t_active_s"] >= en), samples[-1]["t_ms"])
        up = sum(1 for p in run["pauses"] if p["type"] == "user" and seg_start_ms is not None and seg_start_ms <= p["start_ms"] < seg_end_ms)
        actual.append(dict(idx=i, label=sg["label"], planned_min=sg["minutes"], planned_pace=sg["pace"],
                           actual_min=round(dur / 60, 2), actual_pace=fmt_pace(pace) if pace else None,
                           pace_dev=round(dev, 4) if dev is not None else None,
                           completion=round(min(1.0, dur / (sg["minutes"] * 60)), 3),
                           avg_hr=round(statistics.mean(hrs)) if hrs else None, user_pauses=up,
                           t_active=(st, en)))
    return dict(alignment=alignment, segments=actual)

def _pace_to_sec(p):
    if isinstance(p, (int, float)): return float(p)
    m, s = p.split(":"); return int(m) * 60 + int(s)

# ---------------------------------------------------------------- §7.10 컴플라이언스 (페이스 단일 판정)
def compliance(aligned, rpe_cr10=None, hilly=False, distance_source="gps"):
    segs = aligned["segments"]; tags = set(); seg_scores = []
    main_labels = ("E", "M", "T", "I")
    for sg in segs:
        lab = sg["label"]
        if lab == "jog": continue
        tol = COMPLIANCE_CFG["TOL"].get(lab)
        if tol is None: continue
        fast, slow, comp_min = tol
        if hilly: fast -= COMPLIANCE_CFG["HILLY_EXTRA_TOL"]; slow += COMPLIANCE_CFG["HILLY_EXTRA_TOL"]
        comp = sg["completion"]
        if distance_source == "manual" or sg["pace_dev"] is None:      # 트레드밀/거리 없음 → 완료율만
            score = 100 * comp
        else:
            dev = sg["pace_dev"]
            if fast <= dev <= slow: pace_score = 100
            else:
                excess = (fast - dev) if dev < fast else (dev - slow)
                width = abs(fast) if dev < fast else slow
                pace_score = max(0, 100 - 50 * excess / max(1e-6, width))
                if lab in main_labels or lab in ("WU", "CD"):
                    tags.add("too_fast" if dev < fast else "too_slow")
            score = pace_score * min(1.0, comp / comp_min if comp < comp_min else 1.0)
        if lab in main_labels and comp < 0.90: tags.add("cut_short")
        if lab in main_labels and sg["user_pauses"] >= COMPLIANCE_CFG["USER_PAUSES_TAG"]: tags.add("paused_often")
        seg_scores.append((lab in main_labels, score, sg["planned_min"]))
    main = [(s, w) for is_main, s, w in seg_scores if is_main]; aux = [(s, w) for is_main, s, w in seg_scores if not is_main]
    wavg = lambda xs: sum(s * w for s, w in xs) / sum(w for _, w in xs) if xs else None
    ms, as_ = wavg(main), wavg(aux)
    if ms is None: score = as_ or 0
    elif as_ is None: score = ms
    else: score = COMPLIANCE_CFG["MAIN_WEIGHT"] * ms + (1 - COMPLIANCE_CFG["MAIN_WEIGHT"]) * as_
    main_completion = (sum(sg["completion"] * sg["planned_min"] for sg in segs if sg["label"] in main_labels)
                       / max(1e-6, sum(sg["planned_min"] for sg in segs if sg["label"] in main_labels)))
    if main_completion < COMPLIANCE_CFG["INCOMPLETE_COMPLETION"]: label = "미완료"
    else:
        label = next(l for th, l in COMPLIANCE_CFG["LABELS"] if score >= th)
        if label == "계획대로" and main_completion < 0.90: label = "대체로"
    return dict(score=round(score, 1), label=label, main_completion=round(main_completion, 3),
                direction_tags=sorted(tags), rpe_cr10=rpe_cr10, alignment=aligned["alignment"])

# ---------------------------------------------------------------- §7.11 심박 상태 지표
def condition(aligned, run, baseline, vdot_now, vdot_calib, hrmax):
    """hr_cost_ratio = 실제 심박 / (현재 체력 기준) 기대 심박. steady 스플릿(각 세그먼트 첫 90초 제외) 중앙값."""
    a, b = baseline["a"], baseline["b"]; r = vdot_now / vdot_calib
    lo, hi = CONDITION_CFG["HR_RANGE"]; ratios = []; eff_first = []; eff_second = []
    for sg in aligned["segments"]:
        if sg["label"] in ("jog",) or "t_active" not in sg: continue
        st, en = sg["t_active"]; st2 = st + CONDITION_CFG["SEG_HEAD_EXCLUDE_S"]
        if en - st2 < 60: continue
        pts = [s for s in run["samples"] if st2 <= s["t_active_s"] < en and s["hr"] and s["speed_mps"]]
        mid = (st2 + en) / 2
        for s in pts:
            if not (lo <= s["hr"] / hrmax <= hi): continue
            vo2 = vo2_at_speed(s["speed_mps"] * 60)
            hr_expected = (vo2 / r - a) / b
            ratios.append(s["hr"] / hr_expected)
            (eff_first if s["t_active_s"] < mid else eff_second).append(s["speed_mps"] / s["hr"])
    if len(ratios) < 60:
        return dict(hr_cost_ratio=None, decoupling_pct=None, label=None, reason="insufficient_steady_hr")
    ratio = statistics.median(ratios)
    dec = (statistics.mean(eff_first) - statistics.mean(eff_second)) / statistics.mean(eff_first) if eff_first and eff_second else 0.0
    dev = ratio - 1
    label = next(l for th, l in CONDITION_CFG["LEVELS"] if dev <= th)
    if dec > CONDITION_CFG["DECOUPLING_TH"] and label != "높음": label = "높음"
    return dict(hr_cost_ratio=round(ratio, 3), decoupling_pct=round(dec * 100, 1), label=label,
                exclude_from_passive_vdot=(label == "높음"))

# ---------------------------------------------------------------- 픽스처: 러너 A, 30분 Z4 세션을 워치 메시지로 합성
def synth_watch_messages(prescription, baseline, hrmax, hr_offset_bpm=0, t_seg_pace_shift=0.0, user_pause=(None, 0), auto_pause=(None, 0), start_ms=1789000000000):
    """1초 간격 메시지 생성. hr_offset_bpm: 기대 심박 대비 오프셋(컨디션), t_seg_pace_shift: T 세그먼트 페이스 배율(예 −0.02 = 2% 빠르게)"""
    a, b = baseline["a"], baseline["b"]
    msgs = []; seq = 0; t = start_ms; dist = 0.0; hr = 90.0
    def push(state, speed=None, hr_val=None):
        nonlocal seq, t
        pace = 1000 / speed if speed else None
        msgs.append({"sessionId": "run-fixture", "sequence": seq, "sentAt": t + 100,
                     "heartRate": {"value": int(round(hr_val)), "sampledAt": t} if hr_val is not None else None,
                     "pace": {"secondsPerKm": round(pace), "sampledAt": t - 200} if pace else None,
                     "speed": {"metersPerSecond": round(speed, 2), "sampledAt": t - 200} if speed else None,
                     "distance": {"meters": round(dist, 1), "calculatedAt": t}, "state": state})
        seq += 1; t += 1000
    for _ in range(5): push("PREPARING", hr_val=88)
    for _ in range(3): push("USER_STARTING", hr_val=92)
    elapsed_active = 0
    for sg in prescription["segments"]:
        speed = 1000 / _pace_to_sec(sg["pace"])
        if sg["label"] == "T": speed *= (1 + t_seg_pace_shift)   # 양수면 빠르게
        target_hr = (vo2_at_speed(speed * 60) - a) / b + hr_offset_bpm
        for sec in range(int(round(sg["minutes"] * 60))):
            hr += (target_hr - hr) * (1 - math.exp(-1 / 30))        # 30초 시간상수 지연
            dist += speed
            push("ACTIVE", speed, hr + (1 if sec % 7 == 0 else -1))
            elapsed_active += 1
            for kind, (at, dur) in (("USER", user_pause), ("AUTO", auto_pause)):
                if at is not None and elapsed_active == at:
                    push(f"{kind}_PAUSING", None, hr);
                    for _ in range(dur):
                        hr += (95 - hr) * 0.05; push(f"{kind}_PAUSED", None, hr)
                    push(f"{kind}_RESUMING", None, hr)
    push("ENDING", None, hr); push("ENDED", None, hr)
    return msgs

if __name__ == "__main__":
    import json
    from reference_impl import build_session
    vdot, hrmax, longest, weekly = 40.1, 188, 5.0, 15.0
    baseline = {"a": -34.29, "b": 0.3939}
    rx = build_session(30, "Z4", vdot, hrmax, longest, weekly)
    # 시나리오: T를 2% 빠르게, 심박은 평소보다 +6bpm, CD 중 사용자 일시정지 45초, WU 중 자동 일시정지 20초
    msgs = synth_watch_messages(rx, baseline, hrmax, hr_offset_bpm=6, t_seg_pace_shift=0.02, user_pause=(23 * 60 + 30, 45), auto_pause=(5 * 60, 20))
    run = adapt_watch_stream(msgs)
    print("== 어댑터 ==")
    print({k: run[k] for k in ("valid", "elapsed_s", "duration_s", "distance_m", "hr_quality", "pre_run_hr", "flags")})
    print("pauses:", run["pauses"])
    aligned = align_segments(rx, run, events=None)
    print("\n== 세그먼트 정렬 (planned) ==")
    for sg in aligned["segments"]:
        print({k: sg[k] for k in ("label", "planned_min", "planned_pace", "actual_min", "actual_pace", "pace_dev", "completion", "avg_hr", "user_pauses")})
    comp = compliance(aligned, rpe_cr10=6)
    print("\n== 컴플라이언스 ==", comp)
    cond = condition(aligned, run, baseline, vdot_now=vdot, vdot_calib=vdot, hrmax=hrmax)
    print("== 상태 지표 ==", cond)
    # 시나리오 2: 계획대로 (편차 0, 심박 평소)
    msgs2 = synth_watch_messages(rx, baseline, hrmax)
    run2 = adapt_watch_stream(msgs2); al2 = align_segments(rx, run2)
    print("\n== 시나리오2 계획대로 ==", compliance(al2, 5), condition(al2, run2, baseline, vdot, vdot, hrmax))
    # 시나리오 3: T를 8% 느리게 + 조기 종료(스트림 절단)
    msgs3 = synth_watch_messages(rx, baseline, hrmax, hr_offset_bpm=12, t_seg_pace_shift=-0.08)
    msgs3 = [m for m in msgs3 if m["sequence"] < 8 + 20 * 60]       # 20분에 끊김
    run3 = adapt_watch_stream(msgs3); al3 = align_segments(rx, run3)
    print("== 시나리오3 느림+절단 ==", compliance(al3, 9), condition(al3, run3, baseline, vdot, vdot, hrmax), run3["flags"])
```

## 부록 B. 용어

| 용어 | 뜻 |
|---|---|
| VDOT | Daniels의 수행력 지표. 레이스 기록에서 역산한 "유효 VO2max". 실험실 VO2max와 다름 [E1] |
| CS / D′ | Critical Speed(오래 유지 가능한 속도의 상한, m/s) / 그 위에서 쓸 수 있는 거리 여유(m) [E5] |
| %VO2max(t) | t분 최대 노력에서 유지되는 VO2max 비율. 6분 ≈107%, 12분 ≈99% [E1] |
| E / M / T / I | Daniels 훈련 강도: Easy / Marathon / Threshold / Interval [E1] |
| steady 스플릿 | 심박 기반 추정에 쓸 수 있는 1분 구간 (§7.3) |
| 패시브 VDOT | 테스트 없이 일반 러닝에서 추정한 VDOT (§7.4) |
| EMA | 지수이동평균. 상태 갱신에 사용 (§7.5) |
| sRPE | 세션 RPE(CR10) × 시간(분) 부하 [E9] |
| Edwards TRIMP | 심박존 체류 시간 가중합 부하 [E8b] |
| 하드 캡 / 소프트 플래그 | 처방을 실제로 바꾸는 제약 / 기록만 남기는 표시 |
| 컴플라이언스 | 처방 대비 실제 수행의 일치도. 페이스·완료율만으로 판정 (§7.10) |
| 상태 지표(condition) | 현재 체력 기준 기대 심박 대비 실제 심박. 판정이 아닌 표시·필터용 (§7.11) |
| t_active | 일시정지를 제외한 활동 시간축. 스플릿·세그먼트 정렬의 기준 (§2.5) |

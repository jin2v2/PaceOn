# PaceOn AI 코멘트 — LLM 입출력 명세 v2

> 작성일: 2026-09-19 · Phase 0 산출물 · 상태: **초안**
>
> 근거 코드: `data/running-model/src/running_model/report.py`, `config.py`
> 읽는 테이블: `run_results`, `runner_state_current`, `run_sessions` (전부 읽기 전용)

## v1에서 바뀐 것

v1은 "무엇을 말할지"까지 서버가 정했다. 그러면 LLM이 문장 템플릿 엔진이 되고 출력이 뻔해진다.

| 항목 | v1 | v2 |
|---|---|---|
| 우선순위 7단계 | 서버가 순서 결정 | **제거.** LLM이 고른다 |
| `trend: "후반 가속"` 같은 판정 라벨 | 서버가 임계값으로 판정 | **제거.** 숫자만 주고 LLM이 판단 |
| `pace_diff: "12초 빠름"` | 서버가 문구까지 생성 | 뺄셈은 서버, **"빠름" 판단은 LLM** |
| `splits[]` | 미포함 (요약만) | **원본 포함** + 요약 병행 |
| `suppress` 플래그 5개 | 프롬프트로 금지 | **데이터를 아예 제거.** 플래그는 2개만 남김 |

---

## 1. 설계 원칙 — 세 가지를 분리한다

| | 담당 | 이유 |
|---|---|---|
| **① 계산** — 숫자 도출 (평균, 차이, 단위 변환) | **서버** | LLM은 산술에 약하다. 양보 불가 |
| **② 선택·해석** — 무엇을 말할지, 그게 의미 있는지 | **LLM** | 이게 LLM을 쓰는 이유다 |
| **③ 금지** — 말하면 안 되는 것 | **서버** | 안전 문제 |

### 파생 원칙 3개

1. **서버는 차이값까지 계산하고, 그 차이가 의미 있는지는 판단하지 않는다.**
   `usual_pace: "6:10/km"` + `pace_diff_sec: -12` 는 주되, `"12초 빠름"` 같은 판정 문구는 만들지 않는다.

2. **말하면 안 되는 것은 데이터를 주지 않는다.**
   프롬프트로 금지하면 모델이 종종 어긴다. 입력에 없으면 어길 수가 없다.

3. **LLM은 단위 변환을 하지 않는다.**
   `358` → 모델이 "5분 58초"로 바꾸다 틀린다. `"5:58/km"` 문자열로 넘긴다.

---

## 2. 입력 JSON

```json
{
  "meta": {
    "run_type": "목표 러닝",
    "has_prescription": true,
    "run_date": "2026-09-18",
    "run_count": 12,
    "days_since_last_run": 3
  },

  "today": {
    "distance_km": 5.2,
    "duration": "31분",
    "elapsed": "38분",
    "avg_pace": "5:58/km",
    "avg_hr": 152,
    "verdict": "대체로",
    "verdict_reasons": ["too_fast"],
    "condition": "조금 높음",
    "hr_drift_pct": 3.2,
    "rpe": 6
  },

  "plan_vs_actual": [
    {
      "label": "준비 러닝",
      "planned_min": 8.0,
      "actual_min": 8.2,
      "planned_pace": "6:40/km",
      "actual_pace": "6:25/km",
      "in_range": false,
      "completion_pct": 100
    }
  ],

  "splits": [
    { "min": 1, "pace": "6:12/km", "hr": 138, "segment": "준비 러닝" },
    { "min": 2, "pace": "6:08/km", "hr": 142, "segment": "준비 러닝" }
  ],

  "pace_summary": {
    "first_half_pace": "6:05/km",
    "second_half_pace": "5:51/km",
    "half_diff_sec": -14,
    "first_split_pace": "6:12/km",
    "fastest_split_pace": "5:38/km",
    "slowest_split_pace": "6:20/km"
  },

  "pauses": [
    { "at": "18분경", "duration": "45초", "type": "user" }
  ],

  "vs_usual": {
    "sample_count": 5,
    "usual_pace": "6:10/km",
    "pace_diff_sec": -12,
    "usual_distance_km": 4.5,
    "distance_diff_km": 0.7,
    "usual_hr": 148,
    "hr_diff_bpm": 4
  },

  "trend": {
    "race_5k_before": "27:40",
    "race_5k_after": "27:31",
    "week_km": 14.2,
    "week_sessions": 3,
    "weekly_km_prev": 11.0
  },

  "next_session": {
    "zone_label": "편함",
    "minutes": 30,
    "reason_keys": ["hard_within_48h"]
  },

  "caution": {
    "distance_unreliable": false,
    "plan_alignment_estimated": false
  }
}
```

### 2-1. 블록·필드 제거 규칙 ★

**`null`로 두지 말고 키 자체를 제거한다.** `null`이면 모델이 그 자리를 채우려 든다.

| 조건 | 제거 대상 |
|---|---|
| 자유 러닝 (`verdict.label == null`) | `plan_vs_actual`, `today.verdict`, `today.verdict_reasons` |
| 심박 품질 `low` 또는 `none` | `today.avg_hr`, `today.condition`, `today.hr_drift_pct`, `splits[].hr`, `vs_usual.usual_hr`, `vs_usual.hr_diff_bpm` — **전부** |
| 비교 모수 3건 미만 | `vs_usual` 블록 전체 |
| `run_count < 3` | `trend` 블록 전체 |
| `level.changed == false` | `trend.race_5k_before`, `trend.race_5k_after` (주간 거리 필드는 유지) |
| 정지 없음 | `pauses` 블록 |
| RPE 미입력 | `today.rpe` |
| `retest_due` / `retest_overdue` | `next_session` 블록 (테스트 안내로 분기) |

> 심박이 빠지면 모델은 심박 얘기를 **할 수 없다.** `suppress` 플래그가 필요 없는 이유다.
> 체력 추세도 `race_5k_*`가 없으면 말할 수 없다.

---

## 3. 서버가 계산할 것 — 산술만

### 3-1. `meta`

| 필드 | 계산 |
|---|---|
| `run_type` | `run_sessions.run_type` + `verdict.label == null` 여부 → `목표 러닝 / 자유 러닝 / 테스트 러닝` |
| `has_prescription` | `report_json.verdict.label != null` |
| `run_count` | 해당 사용자의 완료 러닝 누적 건수 |
| `days_since_last_run` | 직전 완료 러닝 `started_at`과의 일수 차 |

### 3-2. `today`

| 필드 | 출처 |
|---|---|
| `distance_km` | `summary.distance_m / 1000`, 소수 1자리 |
| `duration` | `summary.duration_s` → `"31분"` (**활동 시간**) |
| `elapsed` | `summary.elapsed_s` → `"38분"` (벽시계). 둘 다 줘서 정지 총량을 모델이 알 수 있게 |
| `avg_pace` | `summary.avg_pace_sec_km` → `"m:ss/km"` |
| `avg_hr` | `summary.avg_hr` |
| `verdict` / `verdict_reasons` | `verdict.label` / `verdict.reason_keys` |
| `condition` | `condition.label` |
| `hr_drift_pct` | **`condition.decoupling_pct` 그대로.** 새로 계산하지 않는다 |
| `rpe` | `rpe.value` |

> `condition.hr_cost_ratio`는 넘기지 않는다. 기획서상 비율 숫자는 노출 비권장.

### 3-3. `plan_vs_actual`

`report_json.segments[]`를 변환한다.

| 필드 | 계산 |
|---|---|
| `label` | `segments[].label`을 한국어로 (`WU` → `준비 러닝`). `RunReportStrings.segmentLabels` 사용 |
| `planned_pace` / `actual_pace` | 초 → `"m:ss/km"` |
| `in_range` | `segments[].passed` 그대로. `null`이면 **필드 제거** (판정 대상 아님) |
| `completion_pct` | `segments[].completion * 100`, 정수 |

> `tol`, `pace_dev`는 넘기지 않는다. `in_range`로 충분하다.

### 3-4. `splits` — 원본 제공

`report_json.splits[]`를 변환한다.

| 필드 | 계산 |
|---|---|
| `min` | 그대로 |
| `pace` | 초 → `"m:ss/km"`. `null`이면 필드 제거 |
| `hr` | 그대로. 심박 제거 조건이면 필드 제거 |
| `segment` | `segment_idx` → 해당 세그먼트의 한국어 label. `null`이면 필드 제거 |

> 30분 러닝이면 배열 30개, 약 300~400 토큰이다.
> **입력 토큰은 출력의 1/12 가격이므로 아낄 이유가 없다.**
> 원본이 있어야 미리 정의하지 않은 패턴("8분째부터 심박이 오르며 페이스가 무너짐")을 찾는다.

### 3-5. `pace_summary` — 정확성 보장용

원본에서 모델이 직접 평균을 내면 틀린다. 서버가 계산해 함께 준다.

| 필드 | 계산 |
|---|---|
| `first_half_pace` / `second_half_pace` | `splits[]`를 개수 기준 전·후반으로 나눠 각각 평균. `pace = null`인 split 제외 |
| `half_diff_sec` | 후반 − 전반 (음수 = 후반이 빠름) |
| `first_split_pace` | `splits[0].pace` |
| `fastest_split_pace` / `slowest_split_pace` | 최소/최대 |

> **판정하지 않는다.** `"후반 가속"` 같은 라벨은 만들지 않는다. 숫자를 보고 LLM이 판단한다.

### 3-6. `pauses`

| 필드 | 계산 |
|---|---|
| `at` | `pauses[].start_active_s` → `"18분경"` |
| `duration` | `pauses[].duration_s` → `"45초"` |
| `type` | `user` / `auto` 그대로 |

### 3-7. `vs_usual` — 비교 모수

```
비교 대상 = 해당 사용자의 완료 러닝 중
            · 테스트 러닝 제외 (kind = daily 만)
            · 오늘 러닝 제외
            · 최신순 5건
3건 미만이면 블록 자체를 제거한다.
```

`run_results` 컬럼을 직접 읽는다 (JSONB 파싱 불필요).

| 필드 | 계산 |
|---|---|
| `usual_pace` | 모수의 `avg_pace_sec_per_km` **중앙값** → `"m:ss/km"` |
| `pace_diff_sec` | 오늘 − 중앙값 (음수 = 오늘이 빠름) |
| `usual_distance_km` / `distance_diff_km` | `distance_m` 중앙값 기준, 소수 1자리 |
| `usual_hr` / `hr_diff_bpm` | `avg_hr_bpm` 중앙값 기준. 오늘 또는 모수에 심박이 없으면 두 필드 제거 |

> 평균이 아니라 **중앙값**이다. 러닝 5건 중 유난히 느린 하루 하나가 기준선을 망가뜨리는 걸 막는다.

### 3-8. `trend`

| 필드 | 출처 |
|---|---|
| `race_5k_before` / `race_5k_after` | `level.race_equiv_before["5k"]` / `..._after["5k"]` → `"27:40"` |
| `week_km` / `week_sessions` | `next.week_km` / `next.week_sessions` |
| `weekly_km_prev` | `state_json.weekly_km_prev` |

> `race_equiv`는 리포트에 **5k·10k만** 있다 (`REPORT_RACE_DISTANCES_M`).
> `state_json.race_equiv`는 6종이지만 *현재값*이라 *변화*를 못 보여준다.
> **기록 변화는 5k 기준으로 고정한다.**

### 3-9. `next_session` — 룰이 결정

`state_json.flags`를 순서대로 본다. LLM은 존·시간 결정에 관여하지 않는다.

| 순서 | 조건 | 결과 |
|---|---|---|
| 1 | `retest_overdue` / `retest_due` **또는 `state_json.days_to_test <= 0`** | **블록 제거.** 테스트 안내로 분기 |
| 2 | `hard_within_48h` | `Z2` |
| 3 | `detraining_applied:*` | `Z2`, 시간 축소 |
| 4 | `weekly_increase_gt_20pct` | `Z2`, 시간 유지 |
| 5 | `confidence = low` | `Z2` 또는 `Z3` |
| 6 | 해당 없음 | 기본 정책 — **미결(§7-2)** |

- `zone_label`은 `state_json.zones[].label`에서 가져온다
- `reason_keys`는 걸린 플래그. LLM이 문장의 **근거 부분**을 쓰는 재료다
- **플래그는 강등을 뜻한다.** 존을 `Z2`로 낮추고 시간에 상한을 건다(2·4·5번 30분, 3번 25분)

#### 기본 정책 — 플래그가 하나도 없는 날

```
1. 편한 거리로 시간을 구한다
     거리 = min(comfortable_km, max_session_km)
     분   = 거리 × 해당 존 페이스(밴드 중앙) ÷ 60,  5분 단위 반올림

2. 존을 고른다
     tier == beginner     → Z2 (편함)
     계산된 시간 < 25분   → Z2
     그 외                → Z3 (보통)

3. 20~60분으로 자른다.  계산할 값이 없으면 30분
```

**고정값을 쓰지 않는 이유.** 입문자에게 40분 Z3는 과하고 숙련자에게는 시시하다.
`comfortable_km`(편한 최장)은 러너 상태에 이미 있으므로 이걸 기준으로 개인화한다.

**Z3를 25분 미만으로 제안하지 않는 이유.** 기획서 부록 B의 "질 세션 최소 25분"과
처방 플래그 `insufficient_time_for_Z3→built_as_Z2` 때문에 모델이 어차피 `Z2`로 강등한다.
그러면 **제안 문장과 실제 처방이 어긋난다.**

> **`source_report_revision` 대신 `source_processed_at` 을 쓴다 (구현 중 확인)**
> `run_results` 에 revision 컬럼이 없다. 재처리되면 `processed_at` 이 바뀌므로 그 값을
> 근거 식별자로 쓴다. 앱 응답의 `report_revision` 은 DB 컬럼이 아니다.

> **순서 1에 `days_to_test` 조건이 필요한 이유 (샘플 생성 중 확인)**
> 심박이 평소보다 높은 러닝은 `passive_drift_gt_2`가 붙으면서 모델이 재테스트를 앞당긴다.
> 이때 `days_to_test`는 0이 되지만 `flags`에는 `retest_due`가 들어오지 않는다.
> `flags`만 보면 재테스트 대상인데도 다음 세션을 제안하게 된다.

### 3-10. `caution` — 데이터로 뺄 수 없는 것만

| `data_notes` 값 | 플래그 |
|---|---|
| `gps_quality_low`, `distance_manual`, `distance_non_monotonic` | `distance_unreliable = true` |
| `alignment_planned`, `session_truncated` | `plan_alignment_estimated = true` |

거리는 핵심 데이터라 뺄 수 없어서 플래그로 처리한다. 나머지 `data_notes`(`rpe_missing`, `no_update:*`, `vdot_rate_limited`, `transport_quality_low`, `hr_quality_*`)는 **넘기지 않는다** — 데이터 제거로 처리되거나 사용자 해설에 쓸 내용이 아니다.

---

## 4. 출력 JSON

```json
{
  "headline": "계획보다 조금 빠르게, 그래도 끝까지 잘 달렸어요.",
  "sections": {
    "today":     "…",
    "character": "…",
    "vs_usual":  "…",
    "trend":     "…"
  },
  "suggestion_reason": "최근에 강한 러닝을 했으니",
  "suggestion_action": "오늘은 편한 강도로 30분만 뛰어볼까요?"
}
```

제안은 **근거와 제안 두 칸으로 나눈다.** 앱이 이어 붙여 한 문장으로 보여준다.
`suggestion_reason` 이 없으면 `suggestion_action` 만 표시한다.

| 필드 | 규칙 |
|---|---|
| `headline` | 1문장, 40자 이내 |
| `sections.today` | 2~3문장. 오늘 러닝이 전반적으로 어땠는지 |
| `sections.character` | 2~3문장. 이번 러닝의 특징 |
| `sections.vs_usual` | 2~3문장. `vs_usual` 블록이 없으면 **`null`** |
| `sections.trend` | 2~3문장. `trend` 블록이 없으면 **`null`** |
| `suggestion_reason` | 근거 한 구절. `next_session.reason_keys` 가 있을 때만 칸이 생긴다 |
| `suggestion_action` | 제안 1문장. `zone_label` 과 `minutes` 를 그대로 쓴다 |

전체 600~900자를 목표로 한다.

### 4-0. 출력 스키마는 입력에 맞춰 칸을 깎는다 ★

근거가 없는 칸은 **스키마에서 아예 뺀다.** `null` 로 두라고 프롬프트로 부탁하면 모델이 자주 어긴다.
입력 설계(§2-1)와 같은 원리를 출력에도 적용한 것이다.

| 입력 | 출력 스키마에서 제거 |
|---|---|
| `vs_usual` 블록 없음 | `sections.vs_usual` |
| `trend` 블록 없음 | `sections.trend` |
| `next_session` 블록 없음 | `suggestion_reason`, `suggestion_action` |
| **`next_session.reason_keys` 없음** | **`suggestion_reason`** |

`gpt-5.4-mini` 기준 1회 통과율이 **7/9 → 9/9**(3회 연속) 로 올라갔다.
프롬프트 문구를 세 번 고쳐도 안 되던 것이 스키마로 해결됐다.

마지막 줄이 특히 중요하다. 근거 칸을 열어 두면 `reason_keys` 가 없을 때
**"최근 48시간 안에 강한 러닝이 있었으니"** 처럼 없는 훈련 이력을 지어낸다.
숫자 환각으로 검증에 걸리기도 하지만, 걸리지 않을 때가 더 위험하다.

**앱은 키가 없는 경우를 `null` 과 같게 처리한다.**

### 4-1. 생성 지침 (system 프롬프트에 넣을 것)

1. **주어진 숫자만 쓴다.** 직접 계산하지 않는다. 필요한 값은 이미 입력에 있다
2. **모든 재료를 다 쓰려 하지 않는다.** 오늘 가장 할 말이 있는 것에 집중한다
3. **섹션 간 같은 내용을 반복하지 않는다.** `today`에서 말한 것을 `character`에서 되풀이하지 않는다
4. **1회 데이터로 습관·경향을 단정하지 않는다.** `meta.run_count`를 보고 판단한다
5. 부상·질병·의료 조언을 하지 않는다
6. `verdict`가 부정적이어도 훈계하지 않는다
7. `condition: "높음"`은 "오늘은 능력 평가에서 제외"라는 뜻이지 건강 문제가 아니다
8. 심박으로 계획 준수를 판정하지 않는다 (계획 판정은 페이스 기준)

---

## 5. 응답 검증 (저장 전)

| # | 검증 | 실패 시 |
|---|---|---|
| 1 | 필수 키 존재 · 타입 일치 | 재시도 1회 → `FAILED` |
| 2 | 입력에 `vs_usual` 블록이 없는데 `sections.vs_usual` 이 있고 `null` 도 아님 | 재시도 1회 → `FAILED` |
| 3 | 입력에 `trend` 블록이 없는데 `sections.trend` 가 있고 `null` 도 아님 | 재시도 1회 → `FAILED` |
| 4 | 입력에 `next_session`이 없는데 `suggestion_message != null` | 재시도 1회 → **제안만 폐기** |
| 5 | 제안 문장의 분(分) 숫자가 `next_session.minutes`와 불일치 | 재시도 1회 → **제안만 폐기** |
| 5-1 | `reason_keys` 가 없는데 `suggestion_reason` 을 씀 | 재시도 1회 → **제안만 폐기** |
| 6 | **수치 대조** — 출력에 등장하는 숫자가 입력값 집합에 없음 | 재시도 1회 → `FAILED` |
| 7 | **필드명 누수** — `condition`, `Z3` 처럼 입력 필드 이름이 문장에 등장 | 재시도 1회 → `FAILED` |

`FAILED`면 저장하지 않고 앱은 `RunReportStrings` 정적 문구로 폴백한다.
4·5번은 해설까지 버리지 않는다 — 처리 규칙은 §5-2를 따른다.

### 5-1. 검증 6번 상세 ★

**이 검증 하나가 자유로운 추론을 안전하게 만든다.**

LLM이 `splits[]`를 보고 평균을 직접 계산해 말하면, 그 숫자는 입력에 없으므로 거부된다.
서버가 계산해준 값(`pace_summary`, `vs_usual`의 diff 등)을 인용하면 통과한다.
→ "계산하지 마라"를 프롬프트로 **부탁**하는 게 아니라 구조적으로 **막는다.**

구현:
- 출력 문자열에서 정규식으로 숫자·시간 표기(`5:58`, `12`, `5.2`)를 추출
- 입력 JSON의 모든 값을 문자열로 평탄화한 집합과 대조
- **허용:** 입력값의 정수 반올림, 소수 1자리 반올림, 부호 제거(`-12` → `12`)
- 완벽할 필요 없다. 명백한 환각만 잡으면 된다

---

## 5-2. 처리·저장

### 전체 흐름 — Kafka 트리거

생성은 **러닝이 끝나는 시점**에 일어난다. 앱은 조회만 한다.

```
러닝 종료 → 워커 → run_results 저장 → run.report.ready 발행   ← 기존 토픽, 변경 없음
                                          │
                    ┌─────────────────────┴─────────────────────┐
                    │                                           │
          RunReportReadyListener                        AiCommentListener
              (뱃지, 기존)                                 (신규 컨슈머 그룹)
                                                               │
                                          ├─ status=PENDING 행 INSERT (중복 소비 차단)
                                          ├─ 입력 조립 (§2 · §3)
                                          ├─ LLM 호출
                                          ├─ 검증 (§5)
                                          │     ├─ 통과       → 분리 저장 → READY
                                          │     ├─ 4·5만 실패 → 해설만 저장 → READY
                                          │     └─ 그 외 실패 → 재시도 1회 → FAILED
                                          └─ 저장

앱: GET /ai/runs/{run_id}/comment   → 조회만. 이미 만들어져 있다
    GET (홈 또는 러닝 시작)          → next_suggestion 조회
```

**기존 토픽·페이로드·리스너를 바꾸지 않는다.** 같은 토픽에 컨슈머 그룹만 하나 더 붙인다.

### 기존 파일을 건드리지 않는 방법

`application.yml` 의 Kafka 설정(`bootstrap-servers`, `consumer`, `listener.ack-mode`)은
**전역**이라 새 리스너가 그대로 물려받는다. 토픽과 그룹은 환경변수를 직접 참조한다.

```java
@Component
@ConditionalOnProperty(name = "AI_COMMENT_ENABLED", havingValue = "true")
@KafkaListener(
    topics  = "${AI_COMMENT_TOPIC:run.report.ready}",
    groupId = "${AI_COMMENT_GROUP:paceon-ai-comment}")
```

기존 `RunReportReadyListener` 와 같은 패턴이다. 결과적으로 백엔드 Java·yml 수정이 **0건**이고,
배포에 반영하려면 `compose.backend.yaml` 에 환경변수만 추가하면 된다.

### 앱이 아직 없을 때를 대비한다

러닝 종료 직후 바로 리포트를 열면 생성이 아직 안 끝났을 수 있다.
그래서 `PENDING` 상태와 앱의 폴링은 Kafka 트리거에서도 그대로 필요하다.

### 5-2-1. 출력 JSON은 두 테이블로 나뉜다

```
{
  "headline": "...",           ─┐
  "sections": { ... },         ─┴→ run_report_comments.comment_json
  "suggestion_message": "..."  ──→ user_next_suggestions.message
}
```

생명주기가 다르기 때문에 나눈다.

| | 해설 | 제안 |
|---|---|---|
| 키 | 러닝별 (`run_session_id`) | **사용자당 1행** (`user_id`) |
| 수명 | 해당 러닝이 남아있는 동안 | 다음 러닝이 끝나면 덮어씀 |
| 읽는 시점 | 리포트 화면 | **다음 러닝 시작 화면** |

`user_next_suggestions`에는 LLM이 만든 `message`와 함께 **룰(§3-9)이 결정한 `zone`·`minutes`를 같이 저장**한다. 문장과 값이 따로 놀면 안 된다.

### 5-2-2. 저장 컬럼

**`run_report_comments`**

| 컬럼 | 값 |
|---|---|
| `run_session_id` | PK |
| `status` | `PENDING` → `READY` / `FAILED` |
| `comment_json` | `{headline, sections}` — 검증을 통과한 것만 |
| `source_processed_at` | 재생성 판단용. 아래 참고 |
| `model`, `prompt_version` | 추적용 |
| `attempt_count` | 무한 재시도 방지 |

**`user_next_suggestions`**

| 컬럼 | 출처 |
|---|---|
| `user_id` | PK |
| `zone`, `minutes` | **룰** (§3-9) |
| `reason`, `action` | **LLM** (`reason` 은 없을 수 있음) |
| `source_run_session_id`, `generated_at` | 신선도 판단용 |
| `model`, `prompt_version` | 추적용 |

### 5-2-3. 부분 채택

| 실패한 검증 | 처리 |
|---|---|
| 1 · 6 (스키마 · 수치) | 전체 재시도 |
| 2 · 3 (없는 블록을 서술) | 전체 재시도 |
| **4 · 5 (제안 관련)** | **해설은 저장, 제안만 폐기** |

제안이 없으면 앱은 기본값으로 설문을 띄운다 — 이미 설계된 폴백이라 추가 작업이 없다.
사용자 가치가 큰 쪽(해설)을 보존한다.

### 5-2-4. 재시도는 위반 내용을 알려주고 한다

같은 프롬프트로 그냥 다시 던지면 같은 실수를 반복한다. 무엇을 어겼는지 한 줄 덧붙인다.

```
직전 응답에서 sections.vs_usual에 값을 넣었습니다.
입력에 vs_usual 블록이 없으므로 반드시 null이어야 합니다.
```

호출 1회가 더 들지만 폴백으로 떨어지는 것보다 낫다.

### 5-2-5. 재생성 조건

| 상황 | 동작 |
|---|---|
| 같은 리포트 재조회 | **재생성 안 함.** 캐시 반환 |
| 재처리로 `run_results.processed_at` 변경 | **재생성** |
| `status = FAILED` + `attempt_count < 3` | 다음 요청 시 재시도 |
| `status = FAILED` + `attempt_count >= 3` | 재시도 안 함. 앱은 정적 폴백 |
| 제안이 `generated_at` 기준 7일 경과 | 읽는 시점에 기본값으로 대체 |

`attempt_count`가 두 가지를 동시에 막는다 — 일시적 오류로 영구 실패하는 것과, 계속 실패하며 크레딧을 태우는 것.

### 5-2-6. 앱이 받는 응답

구현된 엔드포인트는 둘이다. 기존 리포트 조회(`GET /api/runs/{run_id}/report`)는 건드리지 않는다.

| 경로 | 내용 |
|---|---|
| `GET /api/runs/{run_id}/comment` | 러닝별 해설 |
| `GET /api/suggestions/next` | 다음 세션 제안 |

제안을 `/api/runs/` 아래에 두지 않는다. `{run_id}` 가 UUID 라 고정 문자열과 부딪힌다.

```json
{
  "comment_status": "READY",
  "comment_json": {
    "headline": "계획보다 조금 빠르게, 그래도 끝까지 잘 달렸어요.",
    "sections": {
      "today": "...",
      "character": "...",
      "vs_usual": null,
      "trend": null
    }
  }
}
```

| `comment_status` | 앱 동작 |
|---|---|
| `PENDING` | 해설 영역 스켈레톤 |
| `READY` | 섹션 렌더링. **`null` 섹션은 카드를 그리지 않는다** |
| `FAILED` | 해설 영역을 숨기거나 `RunReportStrings` 정적 문구 |

> `null` 섹션에 "데이터가 없어요" 같은 빈 카드를 만들지 않는다.
> 첫 러닝 사용자에게 결핍을 강조할 이유가 없다.

### 5-2-7. 알아둘 것 — 생성 시점

해설 생성은 러닝 종료가 아니라 **리포트를 볼 때** 일어난다.
따라서 **사용자가 리포트를 보지 않으면 다음 세션 제안도 만들어지지 않는다.**

- 제안이 없으면 기본값으로 뜨므로 기능은 성립한다
- 대부분의 사용자는 러닝 후 리포트를 보므로 실용상 문제는 작다
- **"러닝했는데 제안이 없다"가 정상 동작**이라는 점을 팀이 알고 있어야 한다

이게 문제가 되면 트리거를 `run.report.ready` Kafka 소비로 바꾼다. 다만 그러려면 `application.yml`에 컨슈머 그룹을 추가해야 하므로 기존 파일을 건드리게 된다.

---

## 6. 톤 기준

`apps/mobile/lib/l10n/run_report_strings.dart` 의 기존 문구를 따른다.

```
'오늘은 능력 평가에서 제외했어요. 충분히 회복한 뒤 다시 달려보세요.'
'기록 확인 후 XP가 반영돼요'
'유효 거리 1m당 1XP · 1km 이상 달리면 XP를 받아요.'
```

- **존댓말 `~해요` 체로 통일한다.** 반말과 `~습니다` 체를 섞지 않는다
- 제안 문장도 존댓말이다. `"뛰어볼까?"` 가 아니라 `"뛰어볼까요?"`
- 단정적 평가나 훈계 금지
- 예시 문구는 **말투만** 참고한다. 내용을 가져오면 무관한 소재가 섞인다

---

## 7. 샘플 세트 (Phase 1용)

생성기와 산출물: [`data/ai-comment-eval/`](../../data/ai-comment-eval/README.md)
(`python build_samples.py` → `samples/*.json` 9건. 합성 데이터의 한계는 그 README 참고)

| # | 시나리오 | 확인 목적 |
|---|---|---|
| 1 | 목표 러닝 · `계획대로` · 심박 정상 | 기본 동작 |
| 2 | 목표 러닝 · `벗어남` + `too_fast` | 부정적 판정의 톤 |
| 3 | 목표 러닝 · `미완료` | 훈계하지 않는지 |
| 4 | **자유 러닝** (`plan_vs_actual` 없음) | 계획 대비 서술을 안 하는지 |
| 5 | **첫 러닝** (`vs_usual`·`trend` 없음) | 두 섹션이 `null`로 나오는지 ← **최대 실패 지점** |
| 6 | **2번째 러닝** (`run_count = 2`) | **1회 데이터로 습관을 단정하지 않는지** ← 검증으로 못 잡는 위험 |
| 7 | 심박 결측 (심박 필드 전부 없음) | 심박을 언급하지 않는지 |
| 8 | 컨디션 `높음` | 의료 조언으로 번지지 않는지 |
| 9 | `retest_due` (`next_session` 없음) | `suggestion_message`가 `null`인지 |

> 6번이 v2에서 추가됐다. 검증 규칙으로 잡히지 않는 유일한 위험이라 **사람 눈으로 확인해야 한다.**

---

## 8. 미결 항목

| # | 항목 | 결정 주체 |
|---|---|---|
| 2 | `pauses`·`rpe`를 실제로 쓸 수 있는지 (자유 러닝 자동 일시정지 OFF, RPE 수집 UX 미결) | 기획 |
| 3 | `vs_usual` 하한 3건이 적절한지 | 팀 |
| 4 | `run_count`, `days_since_last_run` 조회 쿼리 위치 | 백엔드 |
| 5 | 검증 6번의 허용 오차 범위 | 구현 중 판단 |

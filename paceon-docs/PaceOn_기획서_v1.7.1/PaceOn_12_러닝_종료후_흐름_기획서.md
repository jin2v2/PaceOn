# PaceOn 러닝 종료 후 흐름 — 사용자 행동·결과 생성·팀별 역할

> 작성: 2026-09-13. `develop` 브랜치 코드, 통합기획서 01, 러닝 모델 서비스 기획서 02, 저장 설계 v0.3을 바탕으로 한다.
> 워커 원문 읽기 경로는 별도 문서 [PaceOn_13_워커_원문_outbox_직독_설계서.md](PaceOn_13_워커_원문_outbox_직독_설계서.md)로 분리했다.

---

## 1. 한 장 요약

- 러닝 종료 직후 사용자가 직접 하는 행동은 **저장 확인**과 **RPE 입력(건너뛰기 가능)** 두 가지다.
- 결과는 **두 시점**에 나온다. 종료 즉시 폰이 가진 워치 요약(거리·시간·페이스·심박·XP)과, 서버 모델 처리 후 도착하는 리포트(판정·컨디션·레벨 변화·세그먼트·그래프·다음 안내).
- 두 결과는 **같은 화면**에서 보여준다. 즉시 요약을 먼저 띄우고 리포트 영역은 "분석 중"으로 두었다가 도착하면 채운다.
- 모델 계산은 실측 **20~65 ms**로 병목이 아니다. 종단 지연은 워커가 원문을 어디서 읽는지가 결정한다. 수신 outbox(RDB) 직독이면 **3~10초**, 레이크 Parquet를 기다리면 30초~수 분. outbox 직독을 채택한다(기획서 13).
- `verdict.score`는 라벨을 만들어내는 내부 점수다. 라벨과 정보가 중복되므로 **화면에 노출하지 않는다**(4.3).
- RPE는 **말 5단계**(편했어요 ~ 한계였어요)를 짝수 2·4·6·8·10에 매핑한다. 확정안(5장).
- 현재 코드에는 서버 전송, RPE 화면, 리포트 수신·표시가 모두 없다. 앱은 워치 요약 4개를 Room에서 읽어 카드 하나로 보여주는 단계다.

---

## 2. 현재 코드 상태

| 구성 | 위치 | 상태 |
|---|---|---|
| 러닝 화면 종료 다이얼로그 | `apps/mobile/lib/screens/run_screen.dart` | 구현. "저장하고 종료 / 기록 버리고 나가기" |
| 결과 모델 | `apps/mobile/lib/models/run_result.dart` | 세션ID, 초, 거리, 평균 페이스·속도·심박. 페이스·속도 fallback 계산만 있음 |
| 결과 확정 | `apps/mobile/lib/app.dart` `_finishRun` `_finalizeRun` | 로컬값 즉시 반영 → 네이티브 Room 최종값으로 덮어씀. 경험치 +12 고정 |
| 결과 카드 | `apps/mobile/lib/screens/records_screen.dart` | 평균 페이스, 거리, 평균 속도, 평균 심박 4개. 활동 시간 미표시. 최근 1건만 |
| 워치 샘플 저장 | `apps/mobile/android/.../wear/WearRunRepository.kt` | Room. 서버 업로드 없음 |
| 백엔드 | `backend/api-app`, `backend/worker-app` | Spring Boot 기동 클래스만 존재. API·워커 로직 없음 |
| 모델 패키지 | `data/running-model` | 어댑터 → 사후 처리 → report_json/state_json 생성까지 완성. 순수 함수, I/O 없음 |
| 저장 DDL | `data/running-model/sql/schema.sql` | 21개 테이블. 원문 chunk 테이블은 없음(기획서 13에서 추가 제안) |

---

## 3. 사용자 흐름 (종료 직후)

```
러닝 화면 [종료]
  └─ ① 저장 확인 다이얼로그
       ├─ 기록 버리기 → 홈
       └─ 저장하고 종료
            └─ ② RPE 시트 (한 번 탭, 건너뛰기 가능)
                 └─ ③ 결과 화면
                      ├─ 즉시: 요약 카드 + XP/레벨 + [분석 중] 영역
                      ├─ 리포트 도착: 판정·컨디션·레벨·세그먼트·그래프·다음 안내로 채움
                      └─ 지연/실패: 상태 문구 전환, data_notes 배너
```

### ① 저장 확인
- 이미 구현됨.
- 처방 세션을 계획보다 일찍 끝내면 폰 이벤트 `user_end_early`를 기록해야 컴플라이언스 판정에 반영된다. **현재 미구현.**

### ② RPE 입력
- 종료 직후 유일한 필수 사용자 입력. 단, 미입력이어도 리포트는 먼저 나간다(`rpe.asked=true`).
- API: `POST /runs/{run_id}/rpe`, `rpe_cr10` 0~10. 첫 입력만 기록.
- 백그라운드로 `POST /runs/{run_id}/end`와 마지막 chunk 업로드를 함께 보낸다. `/end`는 마지막 chunk ACK 이후에 호출한다.

### ③ 결과 화면
- 4장 참조.

---

## 4. 결과 화면 구성

### 4.1 즉시 표시 (폰 로컬 데이터)

| 항목 | 출처 | 비고 |
|---|---|---|
| 달린 거리 | 워치 누적 거리 | XP 기준값 |
| 활동 시간 | `RunResult.seconds` | 모델에 있으나 카드에 빠져 있음. 추가 필요 |
| 평균 페이스 | 워치 평균 또는 거리÷시간 | |
| 평균 심박 | 워치 평균 | 없으면 "—". 0으로 채우지 않음 |
| 획득 XP·레벨 진행 | 유효 거리 1m = 1XP | 현재 +12 고정을 기획 규칙으로 교체 |
| 분석 중 자리표시자 | — | 리포트 영역 스켈레톤 |

- **평균 속도(km/h)는 제거.** 페이스와 같은 정보의 역수.
- XP 지급 조건(rewardEligible): 리포트 READY, 정제 거리 1 km 이상, `distance_source != manual`, `gps_quality != low`. 미충족 시 "1km 이상 달리면 XP를 받아요" 안내.

### 4.2 리포트 도착 후 (`report_json`)

우선순위 순.

| 순서 | 영역 | 필드 | UI 지침 |
|---|---|---|---|
| 1 | 판정 헤드라인 | `verdict.label`, `verdict.reason_keys`, `verdict.tags` | 계획대로 / 대체로 / 벗어남 / 미완료. null(자유 러닝)이면 숨김. 캐릭터 대사 자리 |
| 2 | 오늘 컨디션 | `condition.label`, `condition.reason_key` | 낮음 / 평소 수준 / 조금 높음 / 높음. '높음'은 "오늘은 능력 평가에서 제외" 취지. 비율 숫자 숨김 |
| 3 | 레벨 변화 | `level.changed`, `level.race_equiv_before/after` | "5km 예상 27:40 → 27:20". `changed=false`면 "유지". 캐릭터 레벨업과 다른 카드 |
| 4 | 계획 vs 실제 | `segments[]` | 처방 러닝만. 목표/실제 페이스, 허용 범위, 합격 여부. `passed=null`은 판정 대상 아님 |
| 5 | 페이스·심박 그래프 | `chart_series[]`(없으면 `splits[]`), `pauses[]` | 5초 간격 곡선(예전 리포트는 1분 점·직선). 가로 눈금선마다 값 라벨. 누르거나 좌우로 밀면 그 시점의 시각·페이스·심박 표시. 결측 구간은 빈칸. 일시정지 마커. 분 단위 수치 표는 `splits[]` |
| 6 | 다음 안내 | `next.*` | 다음 세션 거리 상한, 이번 주 거리·횟수, 재테스트 카운트다운 |
| 7 | 데이터 안내 배너 | `data_notes[]` | 사용자용 키만: hr_quality_low, gps_quality_low, session_truncated, rpe_missing, alignment_planned. `no_update:*` 등 개발용 숨김 |
| 8 | RPE 재유도 | `rpe.asked` | true면 입력 버튼. 입력 시 판정이 갱신될 수 있음을 짧게 안내 |

### 4.3 `verdict.score` — 정의와 노출 결정

**무엇인가.** 컴플라이언스 라벨을 만들기 위한 0~100 세션 점수다. 심박은 쓰지 않고 **페이스 편차와 완료율**만 본다(`compliance.py`, `config.py`).

세그먼트 점수:
1. 세그먼트 종류별 허용 범위 안이면 100점. 허용 범위는 E −3%~+10%, M·T ±4%, I ±5%, WU·CD −3%~+15%.
2. 범위를 벗어나면 `100 − 50 × (초과량 ÷ 허용폭)`, 0점 하한. 예: T 세그먼트를 8% 빠르게 뛰면 초과 4%, 허용폭 4% → 50점. 방향 태그 `too_fast`/`too_slow`가 붙는다.
3. 완료율이 하한(본세트 90%, WU·CD 80%) 미만이면 그 비율만큼 곱해 깎는다.
4. 트레드밀 수동 거리는 페이스를 판정하지 않고 `100 × 완료율`만.

세션 점수 = 본세트(E·M·T·I) 계획 분 가중 평균 × 0.7 + WU·CD 가중 평균 × 0.3.

라벨 변환:
| 조건 | 라벨 |
|---|---|
| 본세트 완료율 60% 미만 | 미완료 (점수 무관) |
| 점수 85 이상, 본세트 완료율 90% 이상 | 계획대로 |
| 점수 85 이상, 완료율 90% 미만 | 대체로 (강등) |
| 점수 70 이상 | 대체로 |
| 그 외 | 벗어남 |

**노출 결정: 화면에 보이지 않는다.**
- 라벨은 점수에서 파생되므로 둘을 함께 보이면 정보가 중복된다.
- 사용자는 "83점인데 왜 계획대로가 아니야"처럼 숫자를 기준선처럼 읽게 된다. 완료율 강등 규칙까지 설명하지 않으면 납득이 어렵다.
- 라벨 + 방향 태그(too_fast, cut_short 등)로 "무엇이 어긋났는지"는 이미 전달된다.
- 점수는 `run_compliance.score`에 저장되어 주간 통계와 추세 분석에 쓰인다. 사용자 노출 여부는 추후 추세 탭에서 재검토한다.

### 4.4 보여주지 않는 것
- `verdict.score` (4.3)
- VDOT 수치, `vdot_band`, `hr_cost_ratio`, `decoupling_pct` (통합기획서 §4: 직접 강조 금지)
- 어댑터·갱신 플래그 전체 (서비스 기획서 02 §8 "보이지 않는 것")

### 4.5 화면 상태
| 상태 | 조건 | 표시 |
|---|---|---|
| 분석 중 | 리포트 미도착 | 스켈레톤 + "분석 중이에요" |
| 지연 | 30초 초과 (수치는 조정) | "분석이 조금 늦어지고 있어요" |
| 도착 | `run.report.ready` 수신 후 조회 성공 | 4.2 영역 채움 |
| 잘림/실패 | `data_notes`에 session_truncated 등, 또는 report_status FAILED | 배너로 사유 안내, 재시도 안내 |
| 사용자 이탈 후 도착 | 화면 떠남 | 푸시 또는 기록 탭 배지 |

---

## 5. RPE 척도 — 확정안

### 5.1 모델이 보는 경계

| 경계 | 쓰이는 곳 |
|---|---|
| 4 이하 | 편한 최장 거리(`comfortable_km`) 갱신 |
| 6 이하 | Z4·Z5 계단 갱신 성공 |
| 8 미만 | 6분·12분 테스트 최대 노력 아님 플래그(`submax_rpe`) |
| 9 이상 | 계단 갱신 실패 |
| 값 × 활동 분 | 주간 부하 sRPE |

### 5.2 척도: 말 5단계, 짝수 매핑

| 저장값 (`rpe_cr10`) | 한 줄 문구 (크게) | 보조 설명 (작게, 호흡·대화 기준) |
|---|---|---|
| 2 | 편했어요 | 계속 대화하면서 뛸 수 있었어요 |
| 4 | 조금 힘들었어요 | 짧은 문장 정도는 말할 수 있었어요 |
| 6 | 힘들었어요 | 몇 마디만 겨우 나왔어요 |
| 8 | 많이 힘들었어요 | 말하기 어려웠어요 |
| 10 | 한계였어요 | 더는 못 뛸 것 같았어요 |

근거:
- 경계 4/6/8/9가 모두 버튼 사이에 정확히 떨어진다. 4 이하 → 편함, 6 이하 → 성공, 8 이상 → 테스트 유효, 9 이상 → 실패.
- 짝수만 저장하면 sRPE 해상도가 절반이 되지만 RPE 자체가 ±1 주관 오차를 가진 지표라 실질 손실은 없다.
- 0·1은 러닝을 한 이상 의미가 없어 제외. API는 0~10을 받지만 앱은 2~10만 보낸다.

### 5.3 화면 규칙
- 질문은 캐릭터가 한다. 기본 문구 "오늘 러닝, 어땠어?". 페르소나별 어투 변형은 캐릭터 문구 매핑에서 처리하되 **5단계 의미와 저장값은 바꾸지 않는다.**
- 화면 어디에도 "RPE", "체감 강도 지수" 같은 용어를 쓰지 않는다.
- 세로 버튼 5개, 위에서 아래로 편함 → 한계. 한 줄 문구를 크게, 호흡 설명을 작게.
- 숫자는 선택 전에는 보이지 않는다. 선택 후 "6 / 10"처럼 작게 표시하는 것은 허용.
- 슬라이더는 쓰지 않는다. 정확한 값을 맞추려는 부담이 생긴다.
- 건너뛰기는 항상 제공한다. 강제하면 대충 누른 값이 부하 지표를 오염시킨다.
- 결과 화면에서 `rpe.asked=true`면 같은 시트를 다시 열 수 있는 버튼을 둔다. 첫 입력만 서버에 기록된다.

### 5.4 테스트 세션 변형
- 6분·12분 테스트(`test_6min`, `test_12min`, `retest_12min`)는 질문을 "끝까지 최대로 뛰었어?"로 바꾼다. 선택지 5개는 동일.
- 8 미만(편했어요 / 조금 힘들었어요 / 힘들었어요)을 고르면 즉시 "이번 테스트는 참고용으로만 기록될 수 있어요"를 보여준다. 모델이 `submax_rpe` 플래그를 세우기 때문이다.
- 20분 편한 러닝 테스트(`test_easy20`)는 일반 질문을 쓴다.

---

## 6. 처리 흐름과 예상 지연

### 6.1 시퀀스

```mermaid
sequenceDiagram
    participant U as 사용자
    participant W as 워치
    participant P as 폰(Flutter + Kotlin 엔진)
    participant API as api-app
    participant DB as PostgreSQL
    participant K as Kafka
    participant WK as 사후 처리 워커

    U->>P: 종료 → 저장 확인
    W->>P: ENDING(최종 거리) → ENDED
    P->>P: 결과 화면 즉시 표시 (요약·XP·분석 중)
    U->>P: RPE 선택 (또는 건너뛰기)
    P->>API: POST /runs/{id}/chunks (마지막 묶음, ENDING 포함)
    API->>DB: run_chunks + phone_events + outbox — 한 트랜잭션
    API-->>P: receipt ACK
    P->>API: POST /runs/{id}/end
    P->>API: POST /runs/{id}/rpe
    API->>K: run.ended
    K->>WK: run.ended
    WK->>DB: run_chunks 직독 (기획서 13)
    WK->>WK: adapt_watch_stream → process_run_full (20~65 ms)
    WK->>DB: B·C층 upsert + run.report.ready outbox
    WK->>K: run.report.ready
    K-->>P: 푸시 알림
    P->>API: GET 리포트 (report_json, state_json)
    P->>P: 결과 화면 리포트 영역 채움
    Note over API,WK: RPE가 run.ended 이후 도착 → run.reprocess(rpe_arrived) → 같은 algo_version 덮어쓰기
```

### 6.2 모델 계산 실측

합성 워치 스트림, Python 3.14, 표준 라이브러리만. 어댑터 + 사후 처리 + JSON 직렬화.

| 러닝 | 메시지 | 원문 | 처리 시간 |
|---|---|---|---|
| 20분 1Hz | 1,242 | 389 KB | 20 ms |
| 30분 1Hz | 1,842 | 579 KB | 30 ms |
| 60분 1Hz | 2,055 | 647 KB | 34 ms |
| 30분 4Hz | 7,368 | 2.3 MB | 51 ms |
| 60분 4Hz | 8,220 | 2.6 MB | 65 ms |

report_json 약 3 KB, state_json 약 1 KB.

### 6.3 종단 지연 추정 (백엔드 미구현, 일반 인프라 수치 대입)

| 구간 | 예상 | 변수 |
|---|---|---|
| 마지막 chunk + `/end` | 0.5~2초 | 러닝 중 계속 업로드했을 때. 종료 시 일괄이면 3~5초 |
| Kafka 발행·소비 | 0.1~0.5초 | 상주 컨슈머 |
| 워커 원문 읽기 | 0.1초 (outbox 직독) | 레이크 대기 시 30초~수 분. 기획서 13으로 해소 |
| 계산 + DB upsert | 0.2~0.5초 | |
| 푸시 → 앱 조회 | 1~5초 | FCM 지연 |
| **합계** | **3~10초** | |

- 통합기획서의 "30분 이내"는 미달 관측 기준(SLO), 정상 기대치가 아니다.
- 10분 타임아웃은 ENDING·종료 보고가 누락된 비정상 경로에만 걸린다.

---

## 7. 워커 원문 읽기 경로 (요약)

상세는 [PaceOn_13_워커_원문_outbox_직독_설계서.md](PaceOn_13_워커_원문_outbox_직독_설계서.md).

- 워커는 레이크 `runs.raw_uri`가 아니라 수신 트랜잭션이 저장한 `run_chunks.body`(gzip 원문)를 직접 읽는다. 레이크는 아카이브·장기 재처리용.
- receipt 테이블은 수신 계약(멱등·409)이 이미 요구하므로 어차피 필수. body 컬럼 하나를 더 두는 것이다. 모델 팀 `schema.sql`은 건드리지 않는다.
- 보존 기간(초안 7일) 후 body를 비우고, 그 뒤 재처리는 레이크로 간다.
- 저장 설계 v0.3 §7-5 "원문은 RDB 밖" 문장을 "단기 버퍼는 RDB, 장기는 레이크"로 개정해야 한다.
- 워커 실행은 1단계 Python 상주 컨슈머 제안.

---

## 8. 팀별 할 일

### 프론트 (Flutter)
- [ ] RPE 시트: 5장 확정안대로 5단계 문구 버튼, 건너뛰기, 테스트 세션 변형 질문·안내
- [ ] 결과 화면 2단 구성: 즉시 요약 + 분석 중 스켈레톤 → 리포트 채움
- [ ] 결과 카드에 활동 시간 추가, 평균 속도 제거
- [ ] XP를 거리 기반(1m=1XP)과 rewardEligible 조건으로 교체, 미충족 안내
- [ ] `report_json`·`state_json` 모델 클래스와 키→문구 매핑 (서비스 기획서 02 §8 사전). `verdict.score`는 파싱만 하고 표시하지 않음
- [ ] 화면 상태 5종(분석 중/지연/도착/잘림·실패/이탈 후 도착) 처리
- [ ] 기록 목록 화면 (현재 최근 1건만)
- [ ] 리포트 조회 API 연동, 푸시 수신 후 갱신

### 폰 엔진 (Kotlin)
- [ ] chunk 업로드: `POST /runs/{id}/chunks`, `(run_id, chunk_id)` 멱등 키, 서버 receipt 전까지 원문 보존
- [ ] 러닝 중 주기 업로드로 종료 시 잔여 데이터 최소화
- [ ] 마지막 chunk ACK 후 `POST /runs/{id}/end`, RPE 선택 시 `POST /runs/{id}/rpe`
- [ ] 폰 이벤트 기록: `segment_start/end`, `user_skip_segment`, `user_end_early`, `app_background/foreground`
- [ ] 세션 메타 채우기: `kind`, `tz_offset_min`, `prescription_id`, `device.distance_source`, `effort_start_s`(테스트)

### 워치
- [ ] 종료 시 `ENDING`(최종 거리 포함) → `ENDED` 순서 보장. 누락 시 10분 타임아웃까지 리포트 지연
- [ ] 세션 시작 시 상태 초기화 (이전 세션 잔여 ENDING 방지)
- [ ] 권고 필드 `distance.source`, `heartRate.status`, `cadence` 채우기
- [ ] 가이드 세션 자동 일시정지 비활성 옵션

### 백엔드 (api-app / worker-app)
- [ ] 수신·종료·RPE·리포트 조회 API (OpenAPI 계약 기준). 리포트 응답에 `report_status` PENDING/PROCESSING/READY/FAILED 포함
- [ ] `run.ended` 생성: ENDING 수신 또는 `/end` 또는 마지막 chunk 후 10분 타임아웃 감시자 (단일 실행 보장)
- [ ] RPE·늦은 chunk 도착 시 `reprocess_jobs` 등록 + `run.reprocess` 발행
- [ ] `run.report.ready` 소비 → 푸시 알림 발송
- [ ] 원문 수신·outbox·정리 배치는 기획서 13 §7

### 데이터·모델 (running-model, 워커)
- [ ] 사후 처리 워커 (기획서 13 §4): `run.ended`/`run.reprocess` 소비, B·C층 upsert, `run.report.ready` outbox
- [ ] 실기기 스트림(4Hz, 중복 메시지, chunk 경계 중복)으로 어댑터 검증
- [ ] `data_notes`·`reason_keys` 사전 변경 시 서비스 기획서 02 §8에 선반영

### 기획
- [x] RPE 문구·척도 — 5장 확정안. 캐릭터별 어투 변형만 캐릭터 문구 매핑에서 처리
- [x] `verdict.score` 노출 — 미노출 (4.3). 추세 탭에서 재검토
- [ ] 결과 화면 "지연" 전환 시간(초안 30초)과 문구
- [ ] 판정·컨디션·레벨 변화 문구의 캐릭터 어투 매핑
- [ ] 트레드밀 수동 거리 입력 지원 여부와 UX
- [ ] 자유 러닝 자동 정지 UX
- [ ] 테스트 세션 무효 시 재측정 안내 문구

---

## 9. 미결 사항

| 항목 | 담당 | 상태 |
|---|---|---|
| 워커 원문 읽기 경로 | 백엔드·데이터 | 기획서 13으로 outbox 직독 제안. 저장 설계 개정 승인 필요 |
| 워커 실행 형태 (Python 상주 vs Kotlin 포팅) | 백엔드·데이터 | 기획서 13 §4에서 Python 상주 1단계 제안 |
| 타임아웃 감시자 담당 | 백엔드 | worker-app 제안 |
| RPE UX·문구 | 기획·프론트 | **확정안 (5장)** |
| `verdict.score` 노출 | 기획 | **미노출 확정 (4.3)** |
| 캐릭터 어투 문구 매핑 | 기획 | 미결 |
| 트레드밀 수동 거리 | 기획·프론트 | 미결 |
| 리포트 조회 API 응답 형식 | 백엔드·프론트 | report_json 그대로 + report_status 래핑 제안 |

---

## 10. 참고

- [PaceOn_01_최종_통합기획서.md](PaceOn_01_최종_통합기획서.md) §2, §4, §5, §11.2
- [PaceOn_02_러닝모델_서비스_기획서.md](PaceOn_02_러닝모델_서비스_기획서.md) §4, §5.3~5.5, §7.2~7.3, §8
- [PaceOn_04_캐릭터_주간랭킹_기획서.md](PaceOn_04_캐릭터_주간랭킹_기획서.md) XP 규칙
- [PaceOn_09_미결사항_팀논의필요.md](PaceOn_09_미결사항_팀논의필요.md)
- [PaceOn_13_워커_원문_outbox_직독_설계서.md](PaceOn_13_워커_원문_outbox_직독_설계서.md)
- 계약: `contracts/ingestion-contract.md`, `contracts/analysis-contract.md`, `contracts/model-integration-contract.md`, `contracts/openapi.yaml` (`/runs/{run_id}/chunks`, `/end`, `/rpe`)
- 저장 설계 v0.3: `data/running-model/docs/running_data_storage_design_v0.3.md`
- 컴플라이언스 점수 코드: `data/running-model/src/running_model/compliance.py`, `config.py` (`COMPLIANCE_*`)
- 리포트 생성 코드: `data/running-model/src/running_model/report.py`, `pipeline.py`, `post_run.py`

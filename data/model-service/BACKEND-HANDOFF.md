# 데이터 API와 백엔드 연결 계약

코드 대조 기준: `develop ee40018` + 데이터 MR !109·!110·!111을 합친 로컬 `723d5fe` 및 후속 보완(§10).
요구사항: `PaceOn_API_개발_체크리스트.md` (2026-09-21).
구현 범위는 `data/`와 `backend/worker-app/`이다. 공개 API, 앱, domain, 공유 인프라는 변경하지 않는다.
DB 스크립트는 검토용이며 자동 적용하지 않는다. 서버 배포·DB 권한 부여는 별도 적용 작업이다.

## 0. 체크리스트 항목별 인계 상태

첨부 체크리스트의 미구현 표시는 데이터 MR 반영 전 상태다. 아래의 **구현 완료**는 작업 브랜치에
코드가 있다는 뜻이며, develop 머지·공유 DB 적용·배포 완료를 뜻하지 않는다.

| 백엔드가 기다리는 항목 | 데이터 측 구현과 사용 위치 | 백엔드 후속 작업 |
|---|---|---|
| 완전한 러너 상태 | 초기 테스트·재테스트·일반 러닝을 재생하여 `runner_state_current.state_json` 저장. §4 | 기존 `GET /api/runner-state`에서 조회 |
| 처방 계산 요청·응답 | `POST /internal/model/prescriptions/build`, 실제 모델 계산 및 소수 단위 `model_context`. §1 | 로그인 사용자 기준 입력 구성, 공개 처방 생성·상세 API 구현 |
| 처방 원본을 분석에 전달 | `paceon_worker.register_prescription_context(...)`. §2 | 처방 INSERT와 같은 트랜잭션에서 등록 함수 호출 |
| 초기 테스트 판정 | `paceon_worker.test_analysis`의 초기화 상태·회차 결과·무효 사유·재테스트 날짜. §4 | 이미 구현된 테스트 상태 API에 §8의 차이 반영 |
| 거리·페이스 랭킹 산출값 | `report_json.ranking`, `paceon_worker.ranking_inputs`, `paceon_worker.weekly_ranking_scores`. §5 | 주간 마감·티어 배정·순위 조회·뱃지 처리 |
| 데이터 서버 상태 확인 | 인증된 `GET /internal/health`. §3 | 내부 연결 주소·서비스 토큰 설정 후 호출 |
| 티어 진입 뱃지 입력 | 주간 거리 산출값 제공. 모델 능력 등급과 주간 티어는 다른 값. §9 | 주간 티어 확정 결과로 4종 지급 |

이 항목들을 위해 별도 데이터 계산 API를 중복 구현할 필요는 없다. 공개 처방·랭킹 API와 테스트 상태의
연결 수정은 `api-app` 담당 범위다. 이번 대조에서 그 코드를 대신 수정하지 않았다.

## 1. 처방 계산

`POST /internal/model/prescriptions/build`

- `Authorization: Bearer <service-token>`, `Content-Type: application/json`.
- 토큰 설정: `PACEON_MODEL_SERVICE_TOKEN` (32자 이상, 공백 없는 ASCII). 토큰을 Git에 저장하지 않는다.
- 기본 주소는 `http://127.0.0.1:8091`. 외부 인터페이스에 바인딩하려면 토큰을 설정하고 `--host`를 명시해야 한다.
- 이 API는 서비스 내부용이다. 로그인 사용자 인증·소유권 확인은 백엔드가 담당한다. 앱에서 직접 호출하지 않는다.
- 백엔드가 DB에서 읽은 최신 사용자 프로필과 상태를 전달한다. 앱에서 받은 상태를 그대로 전달하지 않는다.
- `request_id`는 추적용 UUID다. 계산기는 DB에 저장하지 않으며 동일 입력은 동일 결과를 반환한다.
- 사용자 요청의 멱등 키·처방 ID 발급·최초 결과 보관·동시 요청 처리는 공개 API 담당이다.

요청 예시: [prescription-request.json](fixtures/prescription-request.json)

`runner_state`는 `runner_state_current.state_json`을 사용한다. 계산에 필요한 필드는
`vdot`, `hrmax`, `longest_30d_km`, `weekly_km_prev`, `weekly_km_cur`, `confidence`다.
필수 값이 없으면 임의 기본값으로 처방하지 않고 `422 RUNNER_STATE_NOT_READY`를 반환한다.
`available_min`은 기존 CLI와 동일하게 정수 1~240분을 받는다. 앱의 10~90분 UI 범위와 구분한다.

응답 예시: [prescription-response.json](fixtures/prescription-response.json)

| 모델 값 | API 값 | 변환 |
|---|---|---|
| `zone` | `built_zone` | 실제 계산된 운동 강도 |
| `dist_km` | `target_distance_m` | km → m, 양수 half-up 정수 반올림 |
| `segments[].minutes` | `duration_s` | 분 → 초, 구간 합계가 반올림된 총시간과 일치하도록 배분 |
| `segments[].pace_sec_km` | `target_pace_sec_per_km` | 초/km, 정수 half-up |
| `label=jog` | `segment_type=JOG` | 공개 API의 대문자 열거형 |

응답의 `data.model_context`는 **후속 분석을 위한 내부 확장 필드**다. 최신 OpenAPI 응답의 필수 필드는
그대로 제공한다. 공개 앱 응답에는 필요한 필드만 매핑하고 `model_context`는 내부에 보관한다.
원래 소수 단위 구간·계산 시점 상태·모델 버전을 담는다. 반올림된 앱 표시값으로 처방 원본을 복원하지 않는다.
`model_context.prescription_id`와 `created_at`은 계산 시 null이며 서비스가 저장할 때 확정한다.
백엔드의 응답 DTO는 이 내부 필드를 받아 아래 등록 함수에 넘겨야 한다.

## 2. 처방 저장과 분석 입력 등록

백엔드가 기존 `public.prescriptions`에 처방을 저장한 **같은 DB 트랜잭션**에서 다음 함수를 호출한다.
새로운 public 테이블이나 컬럼은 요구하지 않는다.

```sql
SELECT paceon_worker.register_prescription_context(
    :user_id, :prescription_id, :created_at, CAST(:model_context AS jsonb)
);
```

- 정의: `backend/api-app/src/main/resources/db/migration/worker/V3__worker_pipeline_schema.sql`.
- 기존 사용자·처방 소유자를 확인한다. `model_context.user_id`가 다르면 거부한다.
- 모델 원본에 서비스 ID·생성 시각을 붙여 `paceon_worker.analysis_inputs.context_json.prescriptions`에 저장한다.
- 같은 ID·같은 내용 재등록은 허용하고 다른 내용 덮어쓰기는 거부한다. 사용자별 등록은 행 잠금으로 직렬화한다.
- 트랜잭션이 실패하면 처방과 분석 입력이 함께 롤백된다. 워커는 등록된 원본을 기존 경로로 읽는다.
- 함수는 `SECURITY INVOKER`이며 PUBLIC 실행 권한을 제거한다. 공유 환경에 필요한 최소 권한은 담당자가 검토해 부여한다.
- 함수·뷰는 기존 워커 스키마를 사용한다. 스크립트를 운영 DB에 자동으로 실행하지 않는다.

## 3. 상태 확인 및 오류

`GET /internal/health`는 같은 서비스 토큰을 요구하며 정상 응답은 다음과 같다.

```json
{"status":"UP","model_loaded":true}
```

| HTTP | code | 의미 |
|---|---|---|
| 400 | `INVALID_MODEL_INPUT` / `STATE_OWNER_MISMATCH` | 형식·범위·사용자 불일치 |
| 401 | `INVALID_SERVICE_TOKEN` | 서비스 인증 실패 |
| 422 | `RUNNER_STATE_NOT_READY` | 처방 계산에 필요한 상태가 없음 |
| 422 | `HEART_RATE_CONSENT_REQUIRED` | 현재 서비스의 동의 조건 미충족 |
| 422 | `PRESCRIPTION_UNAVAILABLE` | 해당 입력으로 유효한 처방을 만들 수 없음 |
| 503 | `MODEL_SERVICE_NOT_CONFIGURED` / `MODEL_BUSY` / `MODEL_UNAVAILABLE` | 설정·용량·계산기 가용성 문제 |

오류는 `{"error":{"code":"...","message":"..."},"trace_id":"..."}` 형식이다.
기존 v1/v2/v3 분석 경로와 `/internal/v3/model-info`는 유지한다. 원격 바인딩 시 기존 경로도 인증한다.
기존 loopback worker profile은 그대로 사용하며 공유 DB를 허용하도록 제한을 해제하지 않는다.

## 4. 초기 테스트 상태 전달

모델 결과의 `test_status`를 checkpoint와 같은 트랜잭션으로 저장한다.
백엔드는 `paceon_worker.test_analysis` 뷰에서 사용자별 상태·분석 시각·fingerprint를 조회할 수 있다.

| 항목 | 출처·규칙 |
|---|---|
| `initialization_status` | 신규 분석은 `NOT_STARTED`, `IN_PROGRESS`, `READY`. R1·R2·R3가 모두 있어야 `READY` |
| `BEGINNER_READY` | 과거 버전의 R1 단독 초기화 상태. 신규 분석에서 생성하지 않으며 초기 테스트 완료 근거로 사용하지 않음 |
| `tests.r1/r2/r3` | 분석한 회차의 `run_id`와 `AVAILABLE/LOCKED/PROCESSING/COMPLETED/INVALID` |
| `analysis_reasons` | 무효 테스트·대기 이유. 일반 처리 실패를 무효 테스트로 바꾸지 않음 |
| `invalid_test_reasons` | `run_id → 구체적인 무효 사유 코드`. 초기 테스트와 `RETEST_12MIN` 모두 포함 |
| `retest_due_at` | 모델의 `state_json.next_test_due_at` |
| `next_run_type` | 다음 초기 테스트 종류. 초기화됐으면 null |

**진행 중인 최신 러닝은 공개 API가 `run_sessions`에서 결합해야 한다.** 워커 입력은 종료·수신 완료된
회차이므로, 더 최근의 CREATED/RUNNING/PAUSED 또는 아직 분석되지 않은 회차가 있으면 그 상태를 우선한다.
뷰가 없으면 미시작/실행 중 기록을 서비스 DB에서 판단한다. `FAILED`만 보고 INVALID로 판단하지 않는다.
마지막 raw 읽기가 실패했거나 대기 중이면 오래된 분석 projection을 이 뷰에서 노출하지 않는다.

공개 러너 상태의 zones에는 기존 `pace_sec_km`을 유지하면서 OpenAPI의 `pace_sec_per_km`을 함께 제공한다.

## 5. 랭킹 입력과 갱신 책임

완료 리포트의 `report_json.ranking`에 정제 거리 기반 결과를 저장한다.
`paceon_worker.ranking_inputs`는 완료 결과와 활성·동의 사용자만 조회하고,
`paceon_worker.weekly_ranking_scores`는 그 결과를 사용자·한국 시간대 주별로 합산한다.

- `distance_m`: 정제 거리의 floor 정수. 테스트 기록은 공개 랭킹 대상에서 제외한다.
- `best_1km_pace_s`: 0~1km, 1~2km 등 **완전한 1km 구간** 중 가장 빠른 값. 1분 스플릿·전체 평균으로 대체하지 않는다.
- 최신 모델의 `ranking_curve`, `km_splits`, `best_km_split`을 재사용한다. 일시정지 중 거리 증가를 페이스 후보에서 제외한다.
- 마지막 잔여 거리는 총거리에 포함하지만 스플릿을 생성하지 않는다. 스플릿 번호는 모델과 같이 1부터 시작한다. 완전한 활동 1km 후보가 없으면 거리만 기여하고 최고 페이스는 null이다.
- 최고 페이스는 양수 half-up 정수 초/km, 동점이면 실제 구간 종료 시각이 빠른 후보를 선택한다.
- 주 경계는 Asia/Seoul 월요일 00:00, 종료 시각 기준. 주 종료는 exclusive다.
- 수동 거리·낮거나 판정 불가능한 GPS 품질·1km 미만·테스트는 `eligible=false`와 이유를 제공한다.
- `source_fingerprint`와 리포트 `provenance`로 계산 입력·모델 버전을 구분한다.
- 재분석은 같은 러닝의 결과를 교체한다. 이벤트마다 거리 값을 덧셈하면 중복되므로 절대값으로 동기화한다.
- 삭제/무효화로 뷰에서 사라진 기록은 서비스의 랭킹 기여에서도 제거해야 한다.

데이터/worker는 **개별 계산값과 현재 계산 점수 뷰**를 갱신한다. 백엔드는 별도로 주 경계 봉인·확정된
랭킹 티어·동점 순위·top/me/neighbors·부정/삭제 제외 정책·배지를 담당한다. 점수 뷰의 지난주 값을
읽어서 이미 봉인된 티어/배지를 소급 재계산하면 안 된다. 뷰 자체는 과거 주 봉인 저장소가 아니다.
모델 능력 tier(beginner/intermediate/advanced)를 주간 티어(1~5)로 변환하지 않는다.

## 6. PAR-Q 제거 영향

사용자 결정에 따라 PAR-Q 수집·필수 여부·양성 분기를 서비스 범위에서 제거했다.
모델 초기화/재생 함수의 해당 인자, 워커 요청 필드, 대기 사유, 데이터 소유 설계의 screenings 제안을 제거했다.
과거 보조 입력에 필드가 남아 있으면 워커가 읽은 복사본에서 무시한다. 공유 DB의 과거 값을 삭제하지 않는다.

당시 유지했던 R1 단독 초기화 경로는 2026-09-22에 제거했다(§11). 현재는 R1·R2·R3 모두 필요하며 재테스트, 운동 후 RPE, 러닝 시간·강도 선택은 유지한다.
생략된 노력 시작 시점은 기획 기본값 0을 적용한다. RPE 미입력은 완료 보고를 막지 않고 나중에 재분석한다.
당시 알고리즘은 `2026.09.21-2`였다. 현재 알고리즘은 `2026.09.25-2`, 어댑터는 `worker-service-v5`다.
과거 PAR-Q 또는 R1 단독 초기화 이력은 새 모델 재생 시 누락된 R2·R3가 필요하다.
공유 데이터 재처리는 별도 배포/적용 검토 대상이며 이번 로컬 구현에서 실행하지 않는다.


배포 시 Java 워커와 Python 모델을 함께 갱신해야 한다. v3 내부 요청에서 문진 필드가 빠지고 응답에 `test_status`가 추가되므로 이전 워커와 새 모델을 혼용하지 않는다. 이번 작업에는 공유 환경 배포가 포함되지 않는다.

다른 담당자 확인 항목: `paceon-docs`의 PAR-Q 기획/검증 문구,
`apps/mobile/assets/content/running_basis.json`과 `running_basis.html`,
초기 테스트 건강 확인 안내의 제품 문구. 이 파일들은 이번 변경 범위 밖이어서 수정하지 않았다.
`api-app`에는 별도 PAR-Q 수집 API가 확인되지 않아 삭제할 공개 엔드포인트는 없다.

## 7. 실행과 인계

저장소 루트에서 `data/model-service`, `data/pipeline-common`, `data/running-model/src`를 PYTHONPATH에 두고
`python -m paceon_model_service.server --port 8091`을 실행한다. 신규 내부 API에는 위 서비스 토큰이 필요하다.

검증은 실제 HTTP 테스트, 모델 회귀, Java/Python 상호운용, 별도 일회용 PostgreSQL 테스트로 나뉜다.
PostgreSQL 테스트는 `WORKER-ONLY-PIPELINE.md`의 명시적 테스트 DB 설정이 있을 때만 실행한다.
2026-09-21 체크리스트 보완 검증(`723d5fe` 기반 §10 변경 포함): Python 모델 서비스 49개,
러닝 모델 148개, Java 워커 70개, 총 267개 통과(실패·오류·생략 0개).
Java 결과에는 실제 Python HTTP와 임시 PostgreSQL 17을 연결한 통합 테스트 17개가 포함된다.
앞선 `e48b9b7` 기반 검증에서는 api-app 340개, 분석 워커 16개, Linux Spark 파이프라인 74개도 통과했다.
이번 `ee40018` 병합 후의 보완 검증 범위는 위 267개다. 이전 430개는 재실행하지 않았으므로 같은 코드의 전체
검증으로 합산하지 않는다. 앱·실제 API 서버·워커가 연결된 종단 검증을 뜻하지 않는다.
테스트 컨테이너는 검증 후 제거하고 Docker Desktop의 일시정지를 복원했다.
공유 서비스 DB나 API 서버에는 적용하지 않았다.
공개 처방·랭킹 API와 티어/랭킹 배지는 백엔드 담당 범위다. 테스트 상태 API의 최신 추가 사항은 아래를 참조한다.

## 8. MR 제출 중 추가된 백엔드 구현 확인

검증 기준은 `dc03937`이며, 제출 중 `develop ee40018`에 초기 테스트 상태 조회 API가 추가됐다.
팀원 변경은 이번 브랜치에서 수정하지 않았다. `TestRunStatusService`는 세션 이력과 기존 러너 상태를 읽고,
현재 `paceon_worker.test_analysis` 뷰를 읽지는 않는다. 공개 API 구현 자체를 새로 요청할 필요는 없다.

백엔드 담당자는 다음 연결 차이를 검토해야 한다.

- **백엔드 수정 요청:** `TestRunStatusService`의 `BEGINNER_READY_FLAGS` 판정을 제거해야 한다. 현재 api-app에는 과거 상태·걷기 플래그로 초기화를 완료하는 로직이 남아 있으며, 이번 범위에서는 수정하지 않았다.
- 공개 API도 유효한 R1·R2·R3 완료 이력과 최신 `READY` 러너 상태를 함께 확인하도록 변경해야 한다. 기존 입문자 상태나 재테스트 한 번으로 누락된 초기 회차를 대체하지 않고, 미완료 사용자가 누락된 초기 테스트를 이어서 수행하게 해야 한다.
- 현재 API의 `FAILED → INVALID` 일괄 매핑은 분석 인프라 실패와 무효 테스트를 구분하지 않는다. checkpoint의 분석 결과/이유를 확인한 뒤 판정한다.
- 공개 API는 진행 중 세션과 오늘 날짜 기준 재테스트 가능 여부를 계속 담당한다. worker projection의 `next_run_type`은 초기 테스트의 다음 회차만 뜻한다.
- 뷰를 별도 계정에서 읽을 경우 `paceon_worker` 스키마의 `USAGE`와 대상 뷰의 `SELECT` 권한이 필요하다. 처방 등록에는 함수 `EXECUTE`와 invoker가 접근하는 테이블 권한도 검토해야 한다. 실제 계정·권한 부여는 DB 담당자가 적용한다.

이번 구현 범위는 `data/`와 `backend/worker-app/`이다. 공개 API의 완료 조건·처방 차단·기존 상태 처리는
[초기 테스트 정책 백엔드 수정 요청서](INITIAL-TESTS-BACKEND-REQUEST.md)에 파일별로 정리했다.

## 9. 티어 뱃지와 상태 갱신 시점 구분

체크리스트의 “러너 상태 갱신 시점과 이벤트 계약 확인”은 두 종류의 등급을 구분해서 적용해야 한다.

| 구분 | 값 | 갱신 근거 | 사용하는 기능 |
|---|---|---|---|
| 모델 능력 등급 | `beginner / intermediate / advanced` | 테스트·러닝 분석 | 러너 상태 화면, 운동 처방 |
| 주간 랭킹 티어 | `TIER_1`~`TIER_5` | 직전 주 유효 일반 러닝 거리와 기존 티어, 주간 마감 | 랭킹, `TIER_REACHED_2`~`TIER_REACHED_5` 뱃지 |

근거는 `paceon-docs/PaceOn_기획서_v1.7.1/contracts/ranking-contract.md` §2·3·9와
`badge-catalog.json`의 `TIER_MILESTONE`이다. 모델 능력 등급 변경을 1~5 티어 진입 이벤트로 바꾸면
기획과 다른 뱃지가 지급된다. 데이터 측은 §5의 거리·FULL 1km 페이스를 제공하고, 백엔드는 주간 마감에서
확정한 티어와 공동 등수를 근거로 티어·랭킹 뱃지를 지급한다.

러너 상태와 결과의 읽기 시점은 이미 다음 순서로 보장한다.

1. 워커가 사용자 단위로 결과·러너 상태·테스트 분석 checkpoint·리포트 outbox를 같은 트랜잭션에 저장한다.
2. 커밋한 뒤 기존 `run.report.ready` 알림을 발행한다. 재시도는 같은 outbox 이벤트 ID를 사용한다.
3. 수신자는 이벤트 도착 후 DB의 현재 결과·상태를 읽는다. 이벤트에 과거 상태를 넣어 적용하지 않는다.

기존 뱃지의 온보딩 완료 판정은 러너 상태 초기화 여부를 사용할 수 있다. 반면 주간 티어 뱃지는 이
리포트 알림만으로 확정하지 않는다. 별도의 러너 상태 Kafka 토픽이나 `api-app` 이벤트 소비자를
이번 체크리스트 대응에서 추가하지 않았다.

## 10. 데이터 연결 보완

기존 처방 HTTP API·service token·원본 등록 함수·러너 상태 저장·주간 랭킹 입력은 유지한다.
후속 코드 변경은 `data/`와 `backend/worker-app/`에만 있다.

### 무효 테스트의 구체적인 원인

기존 `analysis_reasons.r2 = INVALID_TEST_REQUIRES_RETRY` 등은 호환을 위해 유지한다.
추가된 `test_status.invalid_test_reasons`는 무효인 `run_id`별 원인 코드다. 재시도한 여러 회차와
초기 3회에 포함되지 않는 `RETEST_12MIN`을 구분할 수 있다. 유효한 회차만 있으면 `{}`다.
동일 입력을 정정해 재분석하면 해당 원인도 현재 결과로 교체한다. 예외 원문은 응답에 넣지 않는다.

| 코드 | 의미 |
|---|---|
| `TEST_EASY20_INCOMPLETE` | R1 활동 시간이 20분에 미달함(기존 시간 허용 오차 적용) |
| `TEST_EASY20_INPUT_INCOMPLETE` | R1에서 유효 거리를 확인할 수 없음 |
| `TEST_EASY20_PAUSED` | R1에서 버튼 없이 멈춘 시간 합계가 30초를 넘음(버튼 일시정지는 세지 않음) |
| `TEST_EFFORT_PAUSED` | 최대 노력 측정 구간과 겹친 정지(버튼·자동) 합계가 30초를 넘음 |
| `TEST_EFFORT_INCOMPLETE` | 측정 구간이 모델의 허용 오차를 고려해도 필요한 시간에 미달함 |
| `TEST_EFFORT_INPUT_INCOMPLETE` | 샘플 없는 입력에서 전체 기록을 필요한 노력 구간으로 사용할 수 없음 |
| `INVALID_TEST_REQUIRES_RETRY` | 그 밖의 모델 테스트 무효 판정 |

2026-09-25(알고리즘 `2026.09.25-2`)부터 정지 허용치 30초(`TEST_PAUSE_TOL_S`)를 모든 테스트 회차에 적용한다.
허용치 안에서 멈춘 테스트는 유효이며 러너 상태에 `test_paused` 플래그가 붙어 신뢰도가 한 단계 낮아진다. 워커는
이력 전체를 다시 판정하므로 과거 회차에도 새 규칙이 적용된다(배포 시 사용자·테스트 데이터를 새로 채우는 전제).
공개 API 응답 형식은 바뀌지 않는다.

조회 예시(사용자 인증·본인 확인은 공개 API 담당):

```sql
SELECT test_status->'initialization_status' AS initialization_status,
       test_status->'tests' AS tests,
       test_status->'invalid_test_reasons' AS invalid_test_reasons,
       test_status->>'retest_due_at' AS retest_due_at
FROM paceon_worker.test_analysis
WHERE user_id = :user_id;
```

기존 어댑터의 checkpoint에는 새 필드가 없을 수 있다. `worker-service-v4`는 입력 fingerprint에
반영되므로 다음 워커 분석에서 새 결과로 갱신한다. 내부 HTTP 경로와 protocol_version은 v3 그대로다.
모델의 수치 계산과 테스트 판정 기준은 변경하지 않았다.

위 문단은 v4 변경 당시의 기록이다. v5의 초기화 정책 변경은 아래 §11을 따른다.

### 러너 상태 저장 전 검증

`ServiceStateContract`는 사용자 일치, 처방 계산 필수값, tier/confidence, Z1~Z5 구간의
중복·페이스 단위·심박 범위 배열, 초기화 상태, 재테스트 날짜를 검증한다.
예를 들어 `vdot` 누락, `hrmax` 문자열, 화면과 테스트 상태의 재테스트 날짜 불일치는 DB 쓰기 전에 거부한다.
검증 실패 시 기존 결과·러너 상태·outbox를 보존하고 checkpoint에 `RETRY_ANALYSIS_ERROR`를 기록한다.
이 오류를 무효 테스트로 바꾸지 않는다. 정상 응답이 들어오면 재시도하여 저장한다.

프로필이 아직 완성되지 않았으면 기존 `WAITING_PROFILE`로 대기하고, `public.users`의 프로필이 채워지면
다음 분석에서 상태를 생성한다. 처방이 없는 일반 러닝은 `WAITING_PRESCRIPTION`으로 대기하면서
그 이전까지 계산한 러너 상태를 유지한다. 이 상태로 처방을 생성·등록하면 후속 분석을 이어간다.
이 경로들은 별도 API나 임의 초기 상태 삽입 없이 기존 서비스 입력과 워커의 재조회로 연결된다.

## 11. 세 종류 초기 테스트 필수화 (2026-09-22)

- `initial_tests_complete`는 R1·R2·R3 존재 여부를 확인하며 R1 반복 기록이나 재테스트로 대체하지 않는다.
- `init_state_from_tests`도 세 종류 입력을 직접 검증한다. 초기 VDOT는 R2·R3 평균으로만 산출하며 R1의 Swain 대체 추정과 기본 VDOT 28은 제거했다.
- R1은 개인 심박 기준·지속 능력·능력 등급에 계속 사용한다. 걷기 플래그가 있어도 세 테스트 후 초기화 상태는 `READY`이며, 능력 등급 `beginner`와 구분한다.
- R1 미완료·거리 누락은 해당 러닝을 `INVALID`로 표시하고 초기화하지 않는다. 유효한 재시도가 도착하면 이력을 재생해 초기화할 수 있다.
- 워커의 `ServiceStateContract`도 `READY`와 서로 다른 R1·R2·R3 완료 기록을 검증한 뒤 상태를 저장한다. 구버전 모델의 `BEGINNER_READY` 응답은 거부하며, 능력 등급 `beginner`인 정상 3회 완료 상태는 허용한다.
- 공개 `TestRunStatusService`와 처방 생성·러너 상태 조회 API의 변경은 미적용이다. [백엔드 수정 요청서](INITIAL-TESTS-BACKEND-REQUEST.md)를 함께 반영해야 사용자 화면과 처방 생성에도 동일 정책이 적용된다.
- 알고리즘 버전은 `2026.09.22-1`, 어댑터는 `worker-service-v5`다. 재처리 결과와 이전 결과를 구분한다.

이번 로컬 작업에서 공유 DB를 수정하거나 재분석을 실행하지 않았다. 배포 후 새 워커가 이력을 재생하면,
초기 테스트가 부족한 사용자는 `current=null`이 되고 기존 `persist` 동작에 따라 해당 러너 상태 행이 삭제된다.
재분석 전까지 남아 있는 R1 단독 상태와 기존 처방은 별도 확인이 필요하다. 백엔드 담당자는 신규 처방 차단,
누락 테스트 안내, 기존 처방 접근 정책과 재처리 순서를 함께 적용해야 한다.

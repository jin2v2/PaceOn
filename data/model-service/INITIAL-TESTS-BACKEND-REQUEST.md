# 초기 테스트 3회 필수 정책 — 백엔드 수정 요청

작성일: 2026-09-22 · 코드 확인 기준: `develop 3aaf504a`

## 전달 메시지

신규 사용자는 **20분 편한 러닝(R1), 6분 테스트(R2), 12분 테스트(R3)를 모두 유효하게 완료한 뒤**
러너 상태를 초기화하도록 정책을 통일하려고 합니다.

데이터 모델과 worker-app에서는 R1 단독 초기화를 제거했습니다. 초기 VDOT는 R2·R3로 계산하고,
R1은 개인 심박 기준·지속 능력·능력 등급에 사용합니다. 걷기 여부나 심박 결측으로 나머지 회차를 생략하지 않습니다.
`beginner`는 세 테스트를 마친 뒤에도 나올 수 있는 능력 등급이며, 초기 테스트 면제를 의미하지 않습니다.

이번 작업에서 **api-app·domain·공개 계약 파일은 수정하지 않았습니다.** 아래 공개 API의 상태 판정과
처방 생성 조건을 백엔드에서 수정해 주세요. 데이터 변경만 적용하면 공개 API에는 기존 우회 경로가 남습니다.

## 1. 테스트 상태 조회 API의 R1 단독 완료 분기 제거

대상: `GET /api/test-runs/status`

파일: `backend/api-app/src/main/java/com/isixs/paceon/api/testrun/service/TestRunStatusService.java`

현재 `get()`은 R1 완료와 기존 상태의 `easy20_not_continuous` 또는 `parq_positive` 플래그만으로
`BEGINNER_READY`를 반환하고, R2·R3를 잠급니다. 세 테스트를 모두 마쳐도 걷기 플래그가 있으면 이 분기로 들어갑니다.

변경 요청:

- `BEGINNER_READY_FLAGS`, `hasBeginnerReadyFlag()`, `beginnerReady` 기반 완료·잠금 분기를 제거합니다.
- 완료 조건은 **유효한 R1·R2·R3 완료 + 최신 분석의 초기화 상태 READY + 사용할 수 있는 러너 상태**로 통일합니다.
  기록이 세 건이라는 개수, 능력 등급, 과거 플래그만으로 완료 처리하지 않습니다.
- R1만 완료했으면 `IN_PROGRESS`, R2 `AVAILABLE`, R3 `LOCKED`, 다음 종류는 `TEST_6MIN`입니다.
- R1·R2가 완료됐으면 `IN_PROGRESS`, R3 `AVAILABLE`, 다음 종류는 `TEST_12MIN`입니다.
- R3를 새로 시작할 수 있는 조건은 R1과 R2가 모두 완료된 경우입니다. R2만 있는 비정상 이력으로 R3를 열지 않습니다.
- 초기 세 회차를 마치기 전에는 `retest_due_at=null`로 반환하고, `RETEST_12MIN`을 다음 테스트로 안내하지 않습니다.
  재테스트는 누락된 최초 R2/R3를 대체하지 않습니다.
- 세 기록이 있어도 분석·프로필 반영이 대기 중이면 완료로 안내하지 않습니다.

`initializationStatus()`와 `nextRunType()`의 `BEGINNER_READY` 처리도 함께 변경해 주세요.
공개 열거형 `backend/api-app/src/main/java/com/isixs/paceon/api/testrun/type/TestInitializationStatus.java`의
`BEGINNER_READY`는 신규 응답에서 더 이상 사용하지 않습니다. 상수 자체 삭제와 OpenAPI·앱 타입 변경은
소비자 호환성을 확인한 뒤 진행하되, 상수가 남더라도 완료 조건으로 사용하지 않도록 해 주세요.

## 2. 새 처방 생성 시 초기 테스트 완료 확인

대상: `POST /api/prescriptions`

파일: `backend/api-app/src/main/java/com/isixs/paceon/api/prescription/service/PrescriptionCreationService.java`

현재 `create()`는 `runner_state_current.state_json`에 계산용 필드가 있으면 모델에 전달합니다.
과거 R1만으로 만들어진 상태에도 이 필드들이 있어, 테스트 상태 API만 수정하면 새 처방 생성을 우회할 수 있습니다.

변경 요청:

- 새 처방을 계산하기 전에 1번과 같은 완료 조건을 확인합니다. 미완료·구버전 단독 상태에는
  기존 `PrescriptionApiException.runnerStateNotReady()` / `RUNNER_STATE_NOT_READY`를 사용하고 모델 호출을 하지 않습니다.
- `initialization_status=BEGINNER_READY`인 과거 상태, 상태만 있고 유효한 테스트가 부족한 사용자를 차단합니다.
- 상태가 없거나 분석 대기 중인 경우도 기존 미준비 응답을 유지합니다. 정상 3회 완료 사용자의 처방은 유지합니다.
- `findReplay()`는 현재 이 검증보다 먼저 기존 멱등 응답을 반환합니다. 새 처방 생성 차단과
  기존 처방의 재조회·재사용 정책을 구분해 검토하고, 과거 처방을 무조건 새로 생성하거나 삭제하지 마세요.

## 3. 러너 상태 조회의 과거 상태 노출 점검

파일: `backend/api-app/src/main/java/com/isixs/paceon/api/runnerstate/service/RunnerStateService.java`

현재 `isComplete()`는 `tier`, `confidence`, `zones`만 확인하므로 과거 R1 단독 상태도 `READY`로 노출할 수 있습니다.
새 정책의 완료 여부를 확인하고, 초기 테스트가 부족하거나 재분석 대기인 사용자에게는 `NOT_READY`를 반환해 주세요.

테스트 상태·러너 상태·처방 생성이 동일한 완료 판정을 사용하도록 공통 조회/판정 컴포넌트를 두는 방식을 권장합니다.
현재 `TestRunStatusService`가 `RunnerStateService`를 호출하므로 두 서비스를 서로 호출하게 만들면 순환 의존성이 생깁니다.

## 4. 분석 결과와 진행 중 세션 결합

연결 대상은 기존 `paceon_worker.test_analysis` 뷰입니다. 새 테이블 생성 요청은 아닙니다.
뷰 정의는 `backend/api-app/src/main/resources/db/migration/worker/R__worker_views.sql`에 있습니다.

| 분석 값 | 공개 API 반영 요청 |
|---|---|
| `test_status.initialization_status` | `NOT_STARTED`, `IN_PROGRESS`, `READY` 사용 |
| `test_status.tests.r1/r2/r3` | 모델이 유효하다고 판정한 회차의 `status`, `run_id` 사용 |
| `test_status.invalid_test_reasons` | 무효인 `run_id`별 이유를 재시도 안내에 반영 |
| `test_status.retest_due_at` | 초기화 완료 후에만 재테스트 안내에 사용 |

현재 `run_sessions.status=FAILED`를 모두 `INVALID`로 변환하는 처리는 분석 인프라 실패와 테스트 무효를 구분하지 못합니다.
분석에서 무효로 확인된 기록에만 `INVALID`를 적용해 주세요. 최신 CREATED/RUNNING/PAUSED 또는 분석 중인
회차는 세션 이력을 결합해서 안내해야 하며, 오래된 분석 결과를 최신 진행 상태로 덮어쓰지 않도록 해 주세요.
기존 정상 완료 기록과 이후 재시도 기록은 구분하여, 진행 중 재시도가 유효한 초기 기록을 임의로 없애지 않도록 합니다.

추가된 R1 무효 사유는 아래와 같습니다. 걷기 자체는 무효 사유가 아닙니다.

- `TEST_EASY20_INCOMPLETE`: 활동 시간 20분 미달. 기존 모델의 시간 허용 오차를 적용합니다.
- `TEST_EASY20_INPUT_INCOMPLETE`: 유효 거리를 확인할 수 없음.

뷰 조회를 위한 api-app repository/query가 필요하면 백엔드 범위에서 추가해 주세요.
DB 계정에 읽기 권한이 없다면 `paceon_worker` 스키마 USAGE와 해당 뷰 SELECT를 DB 담당자에게 요청해야 합니다.

## 5. 기존 사용자 데이터와 적용 순서

로컬 코드만 수정했으며 공유 DB·서버에는 적용하지 않았습니다.

1. 과거 `BEGINNER_READY` 상태 또는 초기 테스트가 부족한데 상태가 있는 사용자를 확인합니다.
   걷기 플래그나 `tier=beginner`만으로 대상을 선정하지 않습니다. 정상 3회 완료 사용자도 이 값을 가질 수 있습니다.
2. 공개 API의 새 완료 조건과 신규 처방 생성 검증을 함께 준비합니다.
3. 모델 `2026.09.22-1` / 어댑터 `worker-service-v5`와 검증을 강화한 worker-app을 맞춰 적용합니다.
   새 워커는 구버전 모델의 `BEGINNER_READY` 응답을 저장하지 않습니다.
4. 해당 사용자의 원본 이력을 새 모델로 재분석합니다. 새 버전은 분석 fingerprint에 반영됩니다.
   R1만 있으면 `current=null`이 되고 워커의 기존 `persist()`가 `runner_state_current` 행을 제거합니다.
   이 작업은 실행 전 영향을 확인하고 진행해야 하며, 이번 변경에서 재분석을 실행하지는 않았습니다.
5. 누락 회차를 안내하고 완료 시 상태를 다시 만듭니다. 과거 처방의 조회·재사용·멱등 응답 정책은 별도로 확정합니다.

## 6. 백엔드 검증 요청

수정 대상 테스트:

- `backend/api-app/src/test/java/com/isixs/paceon/api/testrun/service/TestRunStatusServiceTest.java`
- `backend/api-app/src/test/java/com/isixs/paceon/api/testrun/controller/TestRunStatusControllerTest.java`
- `backend/api-app/src/test/java/com/isixs/paceon/api/prescription/service/PrescriptionCreationServiceTest.java`
- `backend/api-app/src/test/java/com/isixs/paceon/api/runnerstate/service/RunnerStateServiceTest.java`
- 분석 뷰 연결을 추가하면 해당 repository 조회 테스트도 추가합니다.

| 입력 상황 | 기대 결과 |
|---|---|
| R1 완료 + 과거 BEGINNER_READY/걷기/과거 문진 플래그 | IN_PROGRESS, 다음 R2, 신규 처방 거부 |
| R1·R2 완료 | IN_PROGRESS, 다음 R3, 신규 처방 거부 |
| 동일 종류 기록 3건 또는 R1 + RETEST_12MIN | 초기화 미완료, 누락된 초기 테스트 안내 |
| R1 없는 R2 기록 | 초기화 미완료, R1 안내, 새 R3 시작 잠금 |
| 세 종류 완료 + 최신 READY 상태 + tier=beginner | READY, 다음 초기 테스트 없음, 신규 처방 허용 |
| 세 종류 기록 존재 + 분석/프로필 대기 또는 상태 없음 | 초기화 미완료, 처방 거부 |
| R1 시간 미달·거리 누락 | R1 INVALID, R1 재시도 안내 |
| 무효 R1 이후 유효한 R1 재시도 + 나머지 테스트 완료 | 재분석 후 READY |
| 분석 인프라 실패 | 테스트 무효로 단정하지 않고 처리 대기/실패 정책 적용 |

## 데이터·worker-app에서 구현한 범위

- R1 단독 초기화와 R1 기반 대체 VDOT·기본 VDOT 28 제거.
- 초기화에 세 종류 유효한 테스트 요구, R1 미완료·거리 누락 판정과 재시도 지원.
- 세 테스트 전 `current=null`, 완료 후 `READY` 출력. `beginner` 능력 등급 유지.
- 저장 전 세 회차 `COMPLETED` 및 서로 다른 `run_id` 확인, `BEGINNER_READY` 응답 거부.
- 모델·어댑터 테스트와 명세 수정. API 변경과 공유 DB 적용은 이 요청서의 인계 범위입니다.

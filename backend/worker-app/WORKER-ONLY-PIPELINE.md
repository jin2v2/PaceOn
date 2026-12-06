# worker-app 전용 데이터 파이프라인 재작업

2026-09-23 schema source of truth 업데이트: 신규 설치의 worker schema는
`backend/api-app/src/main/resources/db/migration/worker/V3__worker_pipeline_schema.sql`에서
schema, tables, indexes, registration function을 만들고,
`R__worker_views.sql`에서 분석·랭킹 views를 관리한다.
이전 `worker-pipeline.sql` 수동 적용 파일은 제거됐다. 개발/운영용 one-shot migration job은 아직 없다.

2026-09-21 `S15P21B210-190`: 개발 서비스 서버 배포용 `service-worker-dev` profile,
인증된 원격 모델 호출, Jib 이미지 및 독립 Worker Compose/배포 잡을 추가했다.
격리 테스트용 `service-worker-local`의 loopback DB 제한은 유지한다. 개발 API와 Worker의
완료 토픽은 `paceon.dev.run.report.ready.v2`로 통일하며 운영 Worker 배포는 활성화하지 않는다.

2026-09-21 후속 변경 기준: `develop dc03937`.
처방 계산 내부 API·처방 원본 등록 함수·테스트 상태/랭킹 조회용 뷰를 추가하고 PAR-Q 의존성을 제거했다.
이번 후속 변경은 아래 기존 3개 워커 테이블을 그대로 사용하며 새 테이블을 추가하지 않는다.
상세 요청/응답과 백엔드 연결 위치는 [인계 계약](../../data/model-service/BACKEND-HANDOFF.md)을 따른다.

최초 구현 기준: `develop e6b651d0111820d36823fa1bfbee9555ffa7e490`.
제출 기준: 최신 `origin/develop`을 반영하며, 변경 범위 검사는 해당 기준과 비교한다.
모델 작업: `S15P21B210-173` / `feat/S15P21B210-173-worker-model-runtime`.
워커 작업: `S15P21B210-174` / `feat/S15P21B210-174-worker-service-pipeline`.

최초 재작업은 `data/`와 `backend/worker-app/`에만 있었다.
`api-app`, `domain`, 백엔드 공통 빌드, 앱, 인프라 파일은 수정하지 않는다.
이전 철회 MR의 API 추가 코드를 가져오지 않았다.

## 현재 연결된 흐름

```text
기존 API가 저장한 run_sessions + run_chunks + phone_events + users
  → worker-app: 종료된 러닝과 입력 변경 확인
  → GZIP 해제·해시·소유자·청크 범위 확인
     원문이 보관 이동된 경우 검증된 archive commit 사용
  → Python /internal/v3/service-analysis
     초기 테스트 → 러너 상태 → 일반 러닝 → 재테스트를 시간순 재계산
  → worker-app: 입력이 분석 중 바뀌지 않았는지 다시 확인
  → 한 DB 트랜잭션으로 결과 반영
     run_results + run_sessions 상태 + runner_state_current + worker checkpoint/outbox
  → DB 커밋 이후 run.report.ready 발행

기존 리포트 API: COMPLETED 세션 + run_results → READY
```

기존 API가 사용하는 테이블과 조회 조건을 그대로 맞춘다. API 프로세스에 계산 코드를 넣거나
공개 API 엔드포인트를 추가하지 않는다. Python 서버는 내부 계산기이며 기본 바인딩은 loopback이다.
기존 `run.raw` → HDFS 보관 경로는 유지하며, 원문이 DB에 있으면 그 원문을 우선 사용한다.

종료/RPE Kafka 이벤트를 기다리는 대신 DB를 주기적으로 확인한다. 기존 API에서 RPE가
첫 리포트 저장 전에 도착하면 재처리 이벤트가 없을 수 있으므로, 이 방식으로 누락을 복구한다.
새로운 입력 토픽이나 API 발행 코드를 요구하지 않는다.

## 백엔드 팀원에게 전달할 변경 내용

| 변경 위치 | 한 일 | 이유 |
|---|---|---|
| `service/ServiceInputs.java` | 기존 DB의 사용자·종료 정보·청크·폰 이벤트 조회, GZIP/해시 검증, 보관 원문 복구 | 새로운 context API 없이 계산 입력을 확보 |
| `service/ServiceModelClient.java` | 허용된 Python 모델 호스트 호출, Bearer 인증, 시간·본문 크기 제한, 요청 checksum 확인 | 모델 계산을 데이터·AI 코드에 유지 |
| `service/ServicePipeline.java` | 사용자별 동시 실행 방지, 입력 변경 재검사, 결과·상태·outbox 동시 저장 | 늦은 RPE, 중복 실행, 저장 도중 실패에 대응 |
| `service/ReportOutbox.java` | 저장된 완료 이벤트 발행, 실패 시 같은 ID로 재시도 | DB 저장 성공 후 Kafka 장애가 나도 완료 알림을 잃지 않기 위해 |
| `service/ServiceWorkerConfiguration.java` | 격리용 `service-worker-local`과 배포용 `service-worker-dev` 실행 profile | 로컬 안전장치를 유지하면서 개발 서버 Worker를 명시적으로 기동하기 위해 |
| `results/WorkerRoleGuard.java` | 새 profile과 기존 분석/저장 profile의 동시 활성화 차단 | 같은 결과에 여러 워커가 쓰는 충돌 방지 |
| `build.gradle` | PostgreSQL JDBC 드라이버 추가, Python 변경 시 상호운용 테스트 재실행 | DB 연결 및 오래된 테스트 캐시 사용 방지 |
| `api-app/src/main/resources/db/migration/worker/V3__worker_pipeline_schema.sql` | 워커 schema, 테이블, 인덱스, 처방 등록 함수와 권한 회수 | 입력 보완·재시작 기록·완료 이벤트 보관 |
| `api-app/src/main/resources/db/migration/worker/R__worker_views.sql` | 분석 상태 및 랭킹 집계 views | 코드 변경 시 view 정의를 repeatable migration으로 교체 |

2026-09-21에는 `ServiceInputs`에서 PAR-Q 의존성을 제거하고 노력 시작점 생략 시 0을 적용했다.
`ServicePipeline`은 모델의 `test_status` 응답을 검증·보관한다. SQL에는 처방 원본 등록 함수 1개와
`R__worker_views.sql`에는 `test_analysis`, `ranking_inputs`, `weekly_ranking_scores` 뷰 3개가 있다.

기존 백엔드 기능 코드를 삭제한 부분은 없다. api-app ↔ worker-app 의존성도 추가하지 않았다.
Java 테스트는 `domain`을 기존 의존성으로 컴파일하며 api-app은 불러오지 않는다.

## DB 영향 — 기존 테이블과 새 테이블 구분

**기존 테이블의 컬럼·제약조건 변경은 없다.** 실행 시 아래 데이터만 갱신한다.

- `run_results`: 완료된 분석의 거리·시간·평균값·리포트 저장.
- `run_sessions.status`: `COMPLETED`, 입력 대기는 `PROCESSING`, 무효 테스트는 `FAILED`.
- `runner_state_current`: 모델이 성공적으로 재생한 이력의 마지막 공개 상태.
  재계산 결과 초기 상태를 만들 수 없다면 기존 상태를 제거해 과거 결과가 그대로 노출되지 않게 한다.
  이후 러닝의 입력이 대기 중이면 그 직전까지의 유효한 상태는 유지한다.
- 과거 입력 수정으로 이전 리포트가 더 이상 유효하지 않으면 해당 결과와 미발행 완료 이벤트를 무효화한다.

기존 서비스 스키마와 분리된 `paceon_worker`에 다음 worker 전용 object가 있다.

| 새 테이블 | 저장 내용 | 공개 API 노출 |
|---|---|---|
| `analysis_inputs` | 노력 구간 시작점과 처방 계산 원본 | 없음 |
| `analysis_checkpoints` | 입력 fingerprint, 처리/대기 사유, 전체 내부 상태와 계산 결과 | 없음 |
| `report_outbox` | DB 커밋된 완료 이벤트와 발행 여부 | 기존 Kafka 계약만 발행 |

V3는 신규 schema migration chain의 일부다. 공유 DB 적용과 런타임 role 권한은 별도 배포 검토가 필요하며,
production migration job은 아직 구현되지 않았다.

## 입력이 없을 때

| 상황 | 동작 |
|---|---|
| 프로필 미확정 | 측정된 테스트 리포트는 생성. 초기 러너 상태는 `WAITING_PROFILE` |
| RPE 누락 | 기존 모델의 결측 처리를 사용해 보고 생성. 나중에 입력되면 재분석 |
| 최대 노력 구간 시작점 생략 | 기획 기본값 0 적용. 실제 지연이 있으면 측정값을 전달 |
| 일반 러닝의 처방 본문 누락 | `WAITING_PRESCRIPTION`; 처방을 새로 지어내서 기존 러닝의 계획으로 사용하지 않음 |
| 청크 누락·보관 commit 대기 | 결과 저장 보류. 다음 확인에서 복구 |
| 분석 중 RPE·프로필·폰 이벤트·청크 변경 | 이전 계산 결과를 버리고 `RETRY_INPUT_CHANGED` |
| 사용자 비활성화·동의 철회 | 새 분석 결과 저장과 미발행 이벤트 전송 중단 |

대기 사유는 worker checkpoint에 기록한다. 기존 앱 API는 해당 러닝에 `PROCESSING`을 반환하며,
상세 대기 사유를 앱에 표시하는 새로운 API 필드는 추가하지 않았다.
무효 테스트 이후 정상 재시도는 이전 실패에 막히지 않는다.

`analysis_inputs.context_json` 입력 형식:

```json
{
  "tz_offset_min": 540,
  "effort_start_s": {},
  "prescriptions": {}
}
```

`effort_start_s`의 키는 서비스 `run_session_id`의 문자열, 값은 실제 노력 구간 시작 초다.
`prescriptions`의 키는 서비스 `prescription_id` 문자열, 값은 기존 모델의 전체 `Prescription` JSON이다.
처방의 `user_id`와 `prescription_id`가 세션과 일치해야 한다. 서비스 소유자 조회와 사용자가 선택한
시간·존을 대체하는 공개 처방 API는 구현하지 않았다.

프로필 나이는 DB가 생년만 보관하므로 첫 러닝 연도−생년으로 계산한다. 기본 시간대는 UTC+9이며
`PACEON_WORKER_TZ_OFFSET_MIN` 또는 신뢰 입력으로 바꿀 수 있다. 생일을 알고 있다고 가정하지 않는다.

## 데이터·AI 기능 및 프롬프트 담당자 안내

- 수치 리포트 생성: `data/model-service/paceon_model_service/service_analysis.py`.
- 기존 수학 모델: `data/running-model/src/running_model/`을 호출한다.
  2026-09-22 변경으로 R1 단독 초기화를 제거했다. R1·R2·R3가 모두 유효해야 초기화하며,
  저장 전에도 세 회차 완료를 검증한다. `beginner` 능력 등급은 유지한다.
  공개 API에 필요한 변경은 [백엔드 수정 요청서](../../data/model-service/INITIAL-TESTS-BACKEND-REQUEST.md)를 따른다.
- 서비스용 처방 계산: `POST /internal/model/prescriptions/build`. 백엔드가 상태와 사용자 선택을 전달하고,
  처방 저장 트랜잭션에서 `register_prescription_context`로 계산 원본을 등록한다.
- 처방 생성 도구: `python -m paceon_model_service.build_prescription`.
  checkpoint의 `output_json.full_state`를 JSON 파일로 추출하고 대상 사용자 ID와 서비스가 발급한 처방 ID,
  사용자가 선택한 존·시간, 생성 시각을 명시한다. DB/API를 자동 수정하지 않는다.
- 기존 프롬프트 원본: `data/ai-comment-eval/prompt/system_v0.1.txt`.
  프롬프트 담당자의 원본은 수정하지 않았다. 이번 worker 경로의 리포트는
  `ai_comment=null`, `ai_comment_status=NOT_CONFIGURED`로 AI 문장이 아직 없음을 명시한다.
  **LLM 호출·AI 코멘트 저장 연결은 사용자 요청에 따라 이번 작업 범위에서 제외했다.**

```powershell
python -m paceon_model_service.build_prescription --state state.json --user-id 7 --id 501 --zone Z2 --minutes 25 --created-at 2026-09-20T10:00:00+09:00
```

## 격리 환경 실행

Python 3.12+, Java 17, PostgreSQL 17, Kafka가 필요하다. 실행 profile은 로컬 전용 DB 이름
`paceon_worker_test`와 loopback JDBC 주소만 허용한다. 실제 서비스 DB를 가리키도록 guard를
제거하거나 profile을 확장하는 일은 운영 연결 검토 후 별도 작업으로 진행한다.

1. 전용 테스트 PostgreSQL에 합성 서비스 schema를 준비한다. Worker DDL fixture는 API-owned V3 migration에서 가져온다.
   `src/test/resources/service/service-schema.sql`은 합성 테스트 DB 전용이며 서비스 마이그레이션이 아니다.
   후속 TODO: 이 fixture를 Flyway V1 기반 테스트 schema로 대체해 production schema와의 drift를 줄인다.
2. 저장소 루트에서 모델 실행:

```powershell
$env:PYTHONPATH = "$PWD/data/model-service;$PWD/data/pipeline-common;$PWD/data/running-model/src"
python -m paceon_model_service.server --port 8091
```

3. 별도 터미널에서 로컬 환경 변수 설정 후 `backend`에서 실행:

```powershell
$env:PACEON_WORKER_JDBC_URL = 'jdbc:postgresql://127.0.0.1:25433/paceon_worker_test'
$env:PACEON_WORKER_DB_USER = '<테스트 DB 사용자>'
$env:PACEON_WORKER_DB_PASSWORD = '<테스트 DB 비밀번호>'
$env:PACEON_WORKER_KAFKA_BOOTSTRAP = '<격리 Kafka 주소>'
$env:PACEON_WORKER_REPORT_TOPIC = 'paceon.dev.worker-only-test.run.report.ready'
$env:PACEON_WORKER_MODEL_ANALYSIS_TIMEOUT_SECONDS = '90'
$env:PACEON_WORKER_ANALYSIS_RETRY_BACKOFF_MS = '30000'
./gradlew.bat :worker-app:bootRun --configure-on-demand --args='--spring.profiles.active=service-worker-local'
```

`PACEON_WORKER_POLL_MS` 기본값은 5000이다. `PACEON_WORKER_MODEL_ORIGIN` 기본값은
`http://127.0.0.1:8091`이다. 모델 분석 제한 시간은 기본 90초이고, 분석 오류가 발생한
사용자는 기본 30초 뒤에 다시 후보가 된다. 보관 commit 형식의 로컬 미러를 사용할 때
`PACEON_WORKER_ARCHIVE_MIRROR`를 지정한다. 미러 파일의 owner·commit·object checksum을 모두 확인한다.
이 profile에 실제 원격 HDFS 접근/인증 설정을 추가하는 작업은 아직 남아 있다.

## 검증과 범위 확인

2026-09-21 로컬 검증 (`develop dc03937` 기반):

- worker-app 전체 회귀 테스트: 63개 통과, 생략 0개. PostgreSQL 통합 15개와 범위 보호 2개 포함.
- Python 모델 서비스: 47개 통과. 내부 처방/health HTTP 인증·입력 오류, 처방 원본, 테스트 상태,
  PAR-Q 없는 초기화, RPE 결측, 1km 랭킹 스플릿·주 경계·재계산 검증 포함.
- 기존 러닝 모델: 147개 통과. 위 두 묶음과 합계 257개이며 재실행 횟수는 중복 집계하지 않는다.
- 앞선 `e48b9b7` 기반 PAR-Q 제거 검증에서는 api-app 340개, 기존 분석 워커 16개,
  Linux/PySpark 3.5.6 파이프라인 74개도 통과했다. 최신 모델 병합 후에는 위의 257개를 검증했으며,
  이 추가 430개는 재실행하지 않았다. 이전 결과와 최신 결과를 같은 커밋의 전체 검증으로 합산하지 않는다.
  API는 메모리 H2 및 전용 Redis로, worker는 전용 PostgreSQL로 검증한 별도 테스트 묶음이다.
  폰·워치에서 공개 API와 워커를 모두 연결한 실기기 종단 검증은 아니다.
- 실제 Python HTTP + 별도 PostgreSQL: 초기 테스트, 일반 러닝, 중복 실행, 늦은 RPE, 분석 중 RPE 변경,
  동의 철회, 트랜잭션 롤백, 재시작/발행 재시도, 보관 원문 복구, HTTP 처방 계산→원본 등록→분석 재개,
  조회 뷰·재계산 중복 방지·과거 PAR-Q 필드 무시를 확인했다. R1→R2→R3 순차 진행과
  R1 기반 초기화 후 R2·R3 없이 12분 재테스트 1회로 갱신하는 경로도 검증했다.
- 기존 Kafka 회귀 테스트가 `run.report.ready` 본문·키·headers 발행을 검증했다.
- PostgreSQL 17을 새 임시 컨테이너·tmpfs·동적 loopback 포트로 실행했으며 테스트 후 제거했다.
- 기존 API 코드를 읽어 READY 조건과 결과 형식을 대조했다. 공유 API 서버를 실행하거나 실제 앱 화면까지 연결한 검증은 아니다.

통합 테스트 환경 변수는 `PACEON_TEST_PYTHON`, `PACEON_SERVICE_TEST_JDBC_URL`,
`PACEON_SERVICE_TEST_DB_USER`, `PACEON_SERVICE_TEST_DB_PASSWORD`, `PACEON_SERVICE_TEST_ALLOW_RESET=true`다.
DB 주소는 `jdbc:postgresql://127.0.0.1:<port>/paceon_worker_test`로 제한된다.
테스트는 해당 DB의 합성 테이블을 비우므로 새 일회용 DB에만 설정한다.

```powershell
./gradlew.bat :worker-app:test --configure-on-demand
# 저장소 루트
python data/analysis-worker/check_worker_only_scope.py
```

## 남은 서비스 연결과 다음 최적화

1. **실제 처방 연결**: 백엔드가 처방 저장 트랜잭션에서 `register_prescription_context`를 호출한다. 자세한 계약은 `data/model-service/BACKEND-HANDOFF.md`를 따른다.
   현재는 워커의 신뢰 입력 계약까지만 준비되어 있다. 앱 처방 생성/조회 API는 백엔드 담당 영역이다.
2. **테스트 상태·랭킹 API 연결**: 테스트 분석 뷰와 최신 세션을 결합하고, 랭킹 점수 뷰를 공개 랭킹·주간 봉인·배지 처리에 연결한다.
   모델 능력 tier와 주간 랭킹 tier는 서로 다른 값이다. AI 문장 생성은 취소된 범위로 남은 필수 작업에 포함하지 않는다.
3. **운영 적용**: 워커 테이블/권한 검토, 운영 모델 서버·인증·HDFS 연결, 배포, 실제 앱 리포트 확인.
   공유 설정·DB 적용·배포는 별도 승인 후 진행한다.
4. **시간 최적화**: 입력이 같으면 원문 해제·모델 실행을 이미 생략한다. 지금은 변경이 있으면 사용자 이력을
   처음부터 재생하므로 다음 우선순위는 검증된 RunRecord 캐시와 영향받는 시점 이후만 재계산하는 방식이다.
   사용자별 잠금은 유지하면서 서로 다른 사용자를 병렬 처리할 수 있다.
5. **처리량/운영성**: 현재 한 사용자의 이력은 최대 250회, 요청·응답 32MB, 모델 호출 30초로 제한한다.
   초과하면 완료 처리하지 않는다. 긴 이력의 분할·별도 재계산 작업, 재시도 간격/격리 큐,
   backlog·p95 처리 시간 측정이 운영 적용 전에 필요하다. outbox는 적어도 한 번 전달이므로 소비자의 멱등성을 유지한다.

현재 완료 범위는 **worker-app 안에서 동작하는 로컬 서비스 DB 연결과 격리 검증**이다.
서비스 전체가 배포되어 실제 사용자 흐름까지 완료된 상태를 뜻하지 않는다.

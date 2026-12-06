# Java/Spring 워커

## worker-app 범위의 새 서비스 연결 (2026-09-20)

현재 경로는 격리 검증용 `service-worker-local`과 개발 서버 배포용 `service-worker-dev`다.
기존 서비스 DB의 종료 세션·청크를 읽고 Python 모델을 호출한 뒤,
리포트·러너 상태·완료 이벤트를 저장한다. 개발 배포는 서비스 서버의 별도 Worker Compose를 사용하고,
원격 모델 호출에는 허용 호스트와 Bearer 서비스 토큰을 요구한다.
**[구현 범위·테스트·남은 서비스 연결](WORKER-ONLY-PIPELINE.md)**을 먼저 읽는다.
아래 `result-worker-local` 등은 이전 분리 구조의 회귀 검증용이며 동시에 실행하지 않는다.

## Python 분석 / Java 저장 분리 경로 (2026-09-18)

새 작업은 `result-worker-local` profile과 `com.isixs.paceon.worker.results` 패키지를 사용한다.
Python이 종료·재처리 수신, HDFS 원본 확인, 기존 모델 직접 실행 및 `run.analysis.completed` 발행을 맡는다.
Java는 분석 완료 이벤트 검증과 `AnalysisResultSink` 저장을 맡는다. 현재 adapter는 로컬 파일 staging이며
서비스 DB 트랜잭션·outbox·`run.report.ready`는 후속 연결 대상이다.

**[분리 구조·토픽 계약·실행 방법·다음 작업](../../data/analysis-worker/README.md)**을 먼저 참고한다.
새 profile과 아래의 기존 종료 분석 profile을 함께 켜면 시작을 거부한다.
기존 프로세스/배포 설정은 자동 전환되지 않는다.

## 기존 종료 분석 경로 (비교 및 회귀 테스트용)

`worker-app`은 **Java 17 · Spring Boot 3.5.16 · Gradle Wrapper 8.13 · Groovy DSL**로 빌드한다.
종료 이벤트 수신, HDFS 준비 확인, 재시도, 결과 저장 경계는 Java다. 이전 `worker-app/python` 실행 코드는
제거했다. 기존 `data/kafka`, `data/hadoop`, `data/spark`, `data/running-model`은 Python을 유지한다.

PostgreSQL·Redis·SQLite·앱 업로드 API·새 테이블은 추가하지 않았다. Python 모델과의 **로컬 내부 HTTP 호출**을
연결했다. 서비스 DDL/접속 설정은 미확정이므로 운영 DB writer는 아직 없다.
현재 앱 종료 요약을 전체 모델 분석 완료로 처리하지 않는다.

## 현재 연결 범위

```text
run.ended (잠정 fixture / key=run_id)
  → Spring Kafka RunEndedListener
  → RunInputResolver: 서버 ID 매핑 + 고정 input_revision
  → HdfsRunInputSource: 기존 v2 manifest·Parquet·소유자 확인
  → model-url 설정 시 HttpRunningModelClient → Python running_model.summary: SUMMARY_ONLY
    (설정 생략 시 SummaryOnlyModelAdapter: INPUT_UNSUPPORTED)
  → PostgresDraft: 관측값 + 부분 리포트 + 미산출 사유 + 미확정 DB 매핑
  → LocalDraftSink: 불변 파일 staging·readback
  → 수동 offset commit
```

HDFS의 원본은 **수신한 app-summary v2 종료 결과**이며 센서 시계열이 아니다.
Java가 WebHDFS로 읽고 Apache Parquet로 해석한다. Python 서브프로세스로 워커 로직을 실행하지 않는다.
Kafka/HDFS Java 라이브러리는 Gradle로 가져오며 Kafka·HDFS 서버를 새로 만드는 설정은 없다.

## 주요 변경 파일

Java 패키지 기준: `src/main/java/com/isixs/paceon/worker/running/`.

| 파일/영역 | 역할 |
|---|---|
| `RunEndedEvent`, `WorkerJson` | 잠정 4필드 이벤트, key·정수 타입·중복 JSON 키 검증 |
| `RunInputReference`, `RunInputResolver` | run_id와 서버 UUID/내부 ID/사용자/revision의 명시적 연결 |
| `RunEndedListener`, `RunEndedService` | Spring Kafka 수신, bounded retry, 순서대로 준비·분석·저장 |
| `EndedWorkerConfiguration` | 로컬 profile 전용 Bean, 수동 동기 ACK, 오류 시 container 중단 |
| `lake/` | WebHDFS/로컬 파일 읽기, Parquet 해석, manifest·checksum·projected columns·owners 검증 |
| `RunningModelClient`, `HttpRunningModelClient`, `SummaryModelResult` | 실제 Python HTTP 호출·응답 계약 검증·부분 분석 결과 |
| `SummaryOnlyModelAdapter` | 모델 URL이 없는 기존 로컬 경로의 미지원 판정 |
| `PreparedModelResult`, `PostgresDraft`, `RunResultSink` | 모델 행 후보·입력 provenance·PostgreSQL 저장 경계 |
| `fixture/`, `fixtures/` | 서버 바인딩 fixture, 개발용 파일 staging, 합성 run.ended |
| `src/test/` | Java 테스트, 실제 embedded Kafka/Spring 테스트, Python 생성 Parquet·모델 출력 |
| `data/pipeline-tests/export_worker_fixture.py` | 기존 Python 저장기·모델로 Java 상호운용 fixture 생성 |

`api-app → domain`, `worker-app → domain` 의존 방향과 기존 모델 계산·Spark 주간 집계는 유지한다.
워커에서 Python 모델을 직접 import할 수는 없다. 별도 `data/model-service` 프로세스와 잠정 내부 HTTP 계약으로
통신한다. 이는 앱 API/Kafka 최종 명세와 별개이며 운영 통신·배포 방식은 합의 대상이다.

## 입력·재시도·중복 규칙

- run.ended는 모델 기존 스키마의 `{run_id,user_id,ended_at,reason}` 모양을 쓰는 **잠정 fixture**다.
  run_id/user_id는 문자열, ended_at은 epoch ms 정수, reason은 phone_ended/timeout이다.
  실제 앱의 sessionId·서버 UUID·DB 내부 ID를 동일한 식별자라고 가정하지 않는다.
- 이벤트에 서버 원본 경로나 revision을 추가하지 않는다. `RunInputResolver`가 해당 이벤트에 고정된
  입력 revision을 반환한다. 현재 fixture는 이벤트 전체가 같아야 같은 바인딩을 반환한다.
- `commits/<서버 UUID>_r<revision>.json`과 해당 Parquet를 직접 조회한다. manifest 없는 파일은 사용하지 않는다.
  더 오래되거나 최신인 다른 revision으로 대체하지 않는다.
- Parquet checksum, payload_json 원문 checksum, projected columns, 서버 UUID/내부 ID/사용자와 두 owner 파일을
  대조한다. Python과 Java의 부동소수점 JSON 직렬화 차이를 피하도록 저장된 payload_json 바이트를 해시한다.

| 상태/실패 | 처리 |
|---|---|
| `RETRY_BINDING` | 서버 바인딩 없음. 해당 파티션을 pause하고 무제한 간격 재시도 |
| `RETRY_INPUT` | 필요한 manifest/Parquet/owner 파일 없음. 해당 파티션을 pause하고 무제한 간격 재시도 |
| `RETRY_STORAGE` | 조회 I/O 실패. bounded retry 후 로컬 격리 경계에 보존 |
| `RETRY_MODEL` | 모델 통신/timeout·408·429·5xx. bounded retry 후 로컬 격리 경계에 보존 |
| `RETRY_ACK` | 동기 ACK 실패. bounded retry하며 결과 초안은 멱등 대조 |
| `INPUT_UNSUPPORTED` | 요약 입력의 한계를 초안에 기록한 뒤 ACK |
| `SUMMARY_ONLY` | 실제 Python 부분 분석 결과를 검증하고 초안 보존 후 ACK. 전체 분석/DB 완료 아님 |
| 계약/key/checksum/소유자 불일치 | 재시도 없이 로컬 격리 경계에 보존 |
| 모델·파일 저장/readback 실패 | I/O는 bounded retry, 결정적 계약 오류는 즉시 격리 |
| Kafka ACK 실패 | 재전달 시 동일 초안으로 대조·재커밋. 파일 내용 충돌은 중단 |

리스너는 한 번만 처리하며 직접 반복하거나 `Thread.sleep()`하지 않는다. Spring Kafka error handler가
`retry-attempts`(기본 3회), `retry-delay-ms`(기본 1초)를 적용한다. 원본·바인딩 대기는
`input-retry-delay-ms`(기본 5초) 간격으로 해당 파티션만 pause/resume하며 횟수를 소진하지 않는다.
WebHDFS 요청 timeout 5초, 요약 객체 상한 4 MB, 한 번에 poll하는 메시지 1개,
`max.poll.interval.ms=300000`, concurrency=1로 제한한다.
`enable.auto.commit=false`, `AckMode.MANUAL_IMMEDIATE`, 동기 커밋을 사용한다.
bounded retry 소진/계약 오류는 `RunEventQuarantine` 경계를 거친 뒤 recovered offset을 커밋해 후속 이벤트를 처리한다.
현재 구현은 raw record를 `quarantine-root`에 보존하는 로컬 fixture다. 운영 Kafka DLT의 토픽·보존·접근 권한이
합의되면 이 구현만 교체한다. 격리 저장 실패 시 offset을 커밋하지 않는다.
영속 job table·lease·운영 감독 프로세스·다중 워커 순서 보장은 별도 구현 대상이다.

`WorkerTelemetry`는 `paceon.pipeline` logger에 원본 대기/모델 재시도, 실패 단계, 초안 보존과 ACK를 구분한
`pipeline_event` JSON 및 인스턴스별 누적 건수를 남긴다. 사용자/건강 데이터는 넣지 않는다.
원본 대기 시도 수는 현재 대기 job 총 개수가 아니다. 지표 해석·lag 조회·복구 순서는
[파이프라인 운영 안내](../../data/README.operations.md)를 참고한다.

같은 이벤트는 같은 fingerprint 파일을 확인하며, 내용이 다르면 덮어쓰지 않는다.
파일 staging은 로컬 검증용이다. ACK는 **초안 보존**을 의미하며 서비스 DB 저장/보고 완료가 아니다.
원본 누락이 일시 지연인지 영구 삭제인지, 대기 만료 기준은 최종 입력 조회 계약에서 구분해야 한다.

## 모델과 결과 저장

요약 초안은 거리 소수·활동 시간·받은 평균값·null을 보존하고 페이스 단위만 ms/km → sec/km로 바꾼다.
평균 심박으로 시계열/최대 심박을 만들거나, 총 거리/시간으로 실제 구간·수행률을 생성하지 않는다.
`is_valid`, 이동/전체 시간 정의, 확정 시각도 임의로 채우지 않는다.

모델 URL을 설정하면 `running_model.summary.analyze_summary`를 실제 호출한다.
거리·활동 시간·받은 평균값을 보존하고 `활동 시간 / 거리(km)` 파생 페이스를 앱 평균과 **별도 필드**로 계산한다.
수행률·심박 컨디션·러너 상태는 미산출 사유를 남긴다. 반환 상태는 `SUMMARY_ONLY`다.
전체 모델 `process_run_full`을 호출하지 않으며 `summary_version`만 기록한다.
설정을 생략한 `SummaryOnlyModelAdapter` 경로는 기존처럼 입력·모델 문맥 부족을 `INPUT_UNSUPPORTED`로 반환한다.
`READY`, `COMPLETED`, 보상 확정, `run.report.ready` 발행은 수행하지 않는다.
이 입력은 반복 실행해도 시계열이 생기지 않으므로 미지원 사유를 기록하고 같은 입력을 무한 재시도하지 않는다.

별도 `PreparedModelResult` → `PostgresDraft.fromModelResult`는 기존 `running_model.pipeline.process_run_full`이
만든 B/C 행들을 보존하는 경계다. `run_records`, `run_segments_actual`, `run_compliance`, `run_condition`,
`run_metrics`, `runner_state_snapshots`, `runner_state_current`, `run_reports`를 받는다.
run/user, input revision/generation/checksum, algo_version/config_hash와 행의 식별자를 확인한다.
빈 선택 행·null·모델이 계산한 값은 보존한다. 상태는 `MODEL_OUTPUT_PREPARED`, 저장 상태는 `NOT_WRITTEN`이다.
이 경계는 실제 Python 모델의 **합성 입력 출력**으로 검증했으며 현재 요약 워커 경로와 연결하지 않았다.

서비스 ERD에 쓰는 writer는 DB ID 매핑·정수화·필수/nullable 정책을 확정한 후 구현한다.
사용자 직렬화, 입력 revision/generation CAS, tombstone/동의 검사, 결과·current·report-ready outbox의
원자 커밋도 그 경계의 책임이다. 로컬 파일을 운영 PostgreSQL 대체로 사용하지 않는다.

## 빌드와 로컬 실행

`backend` 디렉터리 기준, Java 17이 `JAVA_HOME`에 설정된 환경:

```powershell
.\gradlew.bat :worker-app:test :worker-app:bootJar
```

결과는 `worker-app/build/libs/worker-app-0.0.1-SNAPSHOT.jar`다.
기본 profile에는 종료 워커가 활성화되지 않는다. 아래 profile을 명시해야 fixture 소비자가 기동한다.

```powershell
java -jar worker-app/build/libs/worker-app-0.0.1-SNAPSHOT.jar `
  --spring.profiles.active=ended-worker-local `
  --ended-worker.bootstrap-servers=localhost:19092 `
  --ended-worker.topic=dev.run.ended.fixture `
  --ended-worker.group=paceon-ended-local-demo `
  --ended-worker.bindings=file:worker-app/fixtures/run-bindings.json `
  --ended-worker.local-lake=worker-app/src/test/resources/lake `
  --ended-worker.draft-root=worker-app/build/drafts `
  --ended-worker.quarantine-root=worker-app/build/quarantine
```

실제 Python 부분 분석을 사용하려면 [model-service 실행 안내](../../data/model-service/README.md)에 따라
별도 Python 프로세스를 띄우고 위 실행 옵션에 `--ended-worker.model-url=http://127.0.0.1:8091/internal/v1/summary-analysis`를
추가한다. `--ended-worker.draft-root=worker-app/build/summary-model-drafts`처럼 별도 초안 폴더를 지정한다.
기존 초안과 결과 형식/분석 모드가 달라지면 충돌로 중단하며 자동 덮어쓰지 않는다.

모델 endpoint는 `model-allowed-hosts`의 명시적 허용 목록만 연결한다. 기본값은
`localhost,127.0.0.1,::1`이다. Compose의 서비스 이름을 사용할 때는
`--ended-worker.model-allowed-hosts=model-service`처럼 등록한다. 외부 네트워크 운영 환경은
`--ended-worker.model-require-https=true`와 신뢰할 수 있는 내부 호스트 목록을 함께 설정한다.

토픽은 먼저 개발 Kafka에 생성하고 `fixtures/run.ended.json`을 `key=fixture-run-201`로 발행한다.
기존 HDFS 적재 group을 공유하지 않는다. profile은 `dev.*` 토픽과 `paceon-ended-local-*` group만 허용한다.
HDFS를 읽으려면 `local-lake` 대신 `webhdfs-url=http://namenode:9870`, `hdfs-root=/paceon/app-summary-v2`를 지정한다.
NameNode와 redirect 대상 DataNode가 모두 접근 가능한 네트워크에서 실행한다.

서버 바인딩 파일은 시작 시 읽으므로 변경 후 재시작한다. 여기 있는 폴더·토픽·group은 운영 기본값이 아니다.

### 실제 로컬 Kafka/HDFS 검증

먼저 Python v2 파이프라인으로 `run-summary-v2.json`의 데이터를 HDFS에 저장한다.
빌드한 Java smoke는 해당 HDFS를 읽기만 하고 고유 개발 토픽/group을 생성한다.

```powershell
# backend 디렉터리
.\gradlew.bat :worker-app:prepareSmokeClasspath
# repo 루트로 이동한 뒤 기존 Java 17 포함 테스트 이미지/개발 네트워크 사용
Set-Location ..
$workerMount = "type=bind,source=$($PWD.Path),target=/workspace,readonly"
New-Item -ItemType Directory -Force backend/worker-app/build/live-smoke | Out-Null
$workerEvidence = "type=bind,source=$($PWD.Path)\backend\worker-app\build\live-smoke,target=/evidence"
docker run --rm --network paceon-raw-dev_default --mount $workerMount --mount $workerEvidence `
  -w /workspace/backend/worker-app --entrypoint java paceon-summary-spark:local `
  -cp '/workspace/backend/worker-app/build/classes/java/main:/workspace/backend/worker-app/build/classes/java/test:/workspace/backend/worker-app/build/smoke-libs/*' `
  com.isixs.paceon.worker.running.LiveWorkerSmoke kafka:9092 http://namenode:9870 `
  /paceon/app-summary-v2 /evidence
```

`src/test/resources/lake`와 `model-result.json`은 기존 Python 저장기/모델의 합성 데이터로 생성했다.
갱신이 필요하면 해당 데이터 패키지들이 설치된 Python에서 저장소 루트 기준으로 실행한다:

```powershell
python data/pipeline-tests/export_worker_fixture.py backend/worker-app/src/test/resources/lake `
  --model-output backend/worker-app/src/test/resources/model-result.json
```

## 명세 확정 후 연결할 부분

| 결정할 항목 | 연결 경계 |
|---|---|
| 앱 HTTP 접수·인증·종료 발행 조건 | `api-app` API 구현 |
| run_id/user_id 타입·세션 매핑·이벤트별 revision | `RunEndedEvent`, `RunInputResolver` |
| 최종 Kafka topic/key/group/스키마 | `RunEndedListener`, `EndedWorkerConfiguration` |
| 원본 가용성·완전성·영구 삭제·대기 만료 | `RunInputSource` |
| 모델에 제공할 입력·상태/처방/RPE·운영 통신/배포 방식 | 현재 로컬 내부 HTTP 계약을 확장/교체 |
| 심박 요약만으로 지원할 모델 분석 범위 | 모델팀과 합의 후 adapter 확장 |
| PostgreSQL DDL/매핑/정수화/시간/유효 판정 | `PostgresDraft`, `RunResultSink`의 DB 구현 |
| 원자 커밋·세대 검사·삭제/동의·영속 재시도 | 백엔드 작업 저장/트랜잭션 구현 |

참고 문서의 이전 심박 원문·RDB outbox 직독 제안은 이번 요구와 다르므로 채택하지 않았다.
입력 보완 방향과 DB 담당자 협의 항목은 [요약 모델·저장 연결 문서](../../paceon-docs/architecture/summary-model-and-persistence.md)에 정리했다.
이번 기준은 [앱 업로드·Kafka v2](../../paceon-docs/architecture/app-upload-and-kafka-v2.md),
[현재 수집 범위](../../data/README.app-summary.md),
[수신 계약](../../paceon-docs/PaceOn_기획서_v1.7.1/contracts/ingestion-contract.md)의 준비 확인 원칙이다.
Spring의 중단·수동 ACK 동작은 [공식 예외 처리 문서](https://docs.spring.io/spring-kafka/reference/3.3/kafka/annotation-error-handling.html)를 참고했다.

## 실측 청크 `run.ended` v2 로컬 워커

`raw-ended-worker-local` profile은 위의 종료 요약 v1 profile과 분리된다. 신뢰 binding에서
`run_session_id`, 수락한 `chunk_ids`, revision, 러너 상태/처방/RPE 문맥을 읽는다. HDFS의
`commits/<run_id>/<chunk_id>.json`과 원본 object의 checksum·소유자·sequence를 확인하고
`/internal/v2/raw-analysis`로 실제 Python 전체 모델을 호출한다. `COMPLETED` 응답의 ERD 행 DTO를
로컬 불변 staging한 뒤 Kafka offset을 ACK한다. 이 ACK는 PostgreSQL 결과 커밋을 의미하지 않는다.

로컬 실행에 필요한 설정은 `raw-ended-worker.bootstrap-servers`, `topic=dev.*`,
`group=paceon-raw-ended-local-*`, `bindings=file:...`, `draft-root`, `model-url`이다.
`local-lake` 또는 `webhdfs-url` 중 하나를 지정한다. 모델 호스트는
`model-allowed-hosts` 허용 목록에 넣으며 기본값은 `localhost,127.0.0.1,::1`이다.
입력/문맥 대기는 해당 파티션 pause·재개 대상으로 남기고, 통신/timeout은 제한 횟수 재시도한 뒤
로컬 격리 경계에 보존한다. 서로 다른 결과의 같은 revision은 덮어쓰지 않고 충돌한다.

`data/model-service/paceon_model_service/fixture_export.py`가 합성 binding·종료 이벤트·HDFS object/commit을
임시 폴더에 만든다. `RawRunInteropTest`는 Python 서버를 임시 포트로 띄워 Java→Python→로컬 행 staging과
중복 재전달, commit 지연 시 미ACK를 검증한다. 실제 PostgreSQL writer와 조회 API는 아직 없다.
[실측 청크 분석·저장 연결안](../../paceon-docs/architecture/raw-model-persistence-handoff.md)에
Entity/DDL 합의 뒤 연결할 포트를 명시했다.

## 검증 기록 — 2026-09-14

- 로컬 develop은 `95f5533`으로 최신화했고 기존 작업을 보존했다. push/MR/원격 병합은 하지 않았다.
- Java 17 toolchain, Spring Boot 3.5.16, Gradle Wrapper 8.13으로 테스트와 bootJar 빌드를 수행했다.
  설치된 로컬 런타임은 **Temurin 17.0.20+8**이다. 17.0.19 패치 환경은 별도 실행하지 않았다.
- Python 생성 Parquet를 Java에서 읽고, 실제 Python 모델 결과 행의 Java 변환 경계를 검증했다.
- 최초 검증: Java/Spring 20개, 기존 Python 파이프라인 31개, 기존 러닝 모델 134개: 총 185개 테스트 통과.
- Spring Boot + embedded Kafka에서 지연 입력·재시작·중복·잘못된 key 뒤 offset 보존을 확인했다.
- 실제 로컬 Kafka/HDFS smoke ID: `d637ddfc-2a6a-4cdb-890e-fadf5cae7d3d`.
  HDFS `/paceon/ended-worker-smoke/90f2f1b12ab44e4bb42bb359cdc57a90`의 기존 fixture를 읽었다.
  `missing_input_uncommitted`, `restart_replayed`, `failed_offset_not_skipped` 모두 true, 초안 1개, DB 쓰기 false.
- 후속 모델 연결: Java 실제 Python 프로세스와 HTTP 통신·부분 초안 저장·재시작 중복 처리를 검증했다.
  테스트 예시는 `build/model-interop/summary-draft.json`이다. 통신 실패 재시도/미ACK, 잘못된 응답의 저장 차단도 검증한다.
  상호운용 테스트는 `PACEON_TEST_PYTHON` 환경변수가 필요하다. 없으면 해당 1개는 skip된다.
- 후속 모델 연결 시점 검증: Java/Spring 25개(skip 0), 모델 서비스 9개, 기존 파이프라인 31개,
  기존 모델 134개로 총 199개를 통과했다.
- 파이프라인 재실행·복구·운영 로그 보강 후 최신 검증은 Java/Spring 28개, 파이프라인 49개,
  모델 서비스 9개, 기존 모델 134개로 **총 220개 통과**, bootJar 빌드 성공이다.
- 실기기/API·전체 모델 운영 입력·PostgreSQL 트랜잭션·운영 다중 워커는 미구현/미검증이다.

# PaceOn 데이터 파이프라인 구축안

검토 기준: 2026-09-18, 로컬 `develop` 커밋 `885bd9a97375fecc57c25c5354e8a715b9519a4c`.
현재 소스 검토와 앞선 Docker 파이프라인 74개 테스트 결과를 기준으로 한다. 운영 배포 및 워치→서비스 DB→폰 종단 검증 완료를 의미하지 않는다.
이 문서와 아래 그림은 `885bd9a`에서 검토한 **전환 전 상태와 목표 구조**다.
이후 `backend/worker-app` 수정 허용에 따라 Python 분석 워커와 Java 결과 수신·로컬 staging 경로를 구현했다.
최신 구현 범위·실행 방법·잔여 작업은 [워커 분리 문서](../../data/analysis-worker/README.md)를 따른다.
그림의 색상은 전환 전 기준이며 실제 서비스 DB writer/context API가 완성됐다는 뜻은 아니다.

![구현 상태별 목표 서비스 흐름](paceon-pipeline-plan-2026-09-18.png)

## 1. 수정한 전체 흐름

1. **러닝 준비**: 로그인, 프로필·동의, 초기 테스트/현재 러너 상태, 러닝 종류와 처방을 확인한다. 백엔드가 러닝 ID와 사용자 소유권을 연결한다. 분석에는 해당 러닝에 적용된 상태·처방 snapshot이 필요하다.
2. **워치 → 폰**: 워치가 심박·거리·속도·페이스·위치·상태·측정 시각을 전송한다. 폰은 화면에 표시하고 로컬에 보관하며 `RUN_METRICS_BATCH`로 묶는다. 결측 센서는 null로 보존한다.
3. **폰 → 백엔드 접수**: `/api/runs/{run_id}/batches/{batch_id}`에서 로그인 사용자·러닝 소유권·배치 ID·sequence를 확인한다. 현재 코드는 압축 원문을 DB `run_chunks`에 먼저 영속 보관한 뒤 Kafka에 중계한다. 단순 API→Kafka 전달만 있는 구조가 아니다. receipt는 백엔드 영속 접수이며 HDFS 저장 완료와 다르다.
4. **백엔드 → Kafka**: `run.raw`는 원문 배치, `run.ended`는 백엔드가 종료 선언과 전송 완결을 확인했다는 신호다. 종료 이벤트가 HDFS 적재 완료를 보증하지 않는다. 폰 이벤트와 RPE는 별도 API로 저장한다.
5. **Python 원본 소비자 → HDFS**: key/header/본문과 소유권을 검증하고 불변 JSON object 및 commit manifest를 저장한다. 저장 후 다시 읽어 checksum을 확인한 다음 Kafka offset을 커밋한다. 현재 raw 저장 형식은 JSON이며, 요약 파이프라인의 Parquet와 구분한다.
6. **Python 분석 워커 [전환 구현]**: `run.ended` 또는 `run.reprocess`를 받아 작업을 영속 등록한다. HDFS 원본 완결성과 신뢰할 수 있는 백엔드 분석 context를 확인한다. 원본이나 context가 늦으면 대기·재시도하고, 불일치 데이터는 격리한다.
7. **기존 Python 러닝 모델**: 청크를 순서대로 조립하고 기존 `process_run_full`을 호출한다. 거리·활동 시간·페이스·수행률·컨디션·상태 변화·리포트를 지원 입력 범위에서 계산한다. 심박이 없으면 해당 capability를 미지원으로 표시하며 값을 합성하지 않는다.
8. **Python → `run.analysis.completed` [신규 제안]**: 계산 결과 또는 결과 manifest 참조를 발행한다. 이는 계산 완료 신호이며 아직 서비스 DB 저장 완료가 아니다.
9. **Java 결과 저장 워커 [역할 전환] → PostgreSQL**: 결과 계약·소유권·revision을 검증하고 결과/필요 상태/리포트와 `run.report.ready` 발행용 outbox를 한 DB 트랜잭션으로 저장한다. 중복 결과는 한 번만 반영하고 오래된 결과가 새 상태를 덮지 못하게 한다.
10. **DB 저장 후 결과 제공**: outbox relay가 `run.report.ready`를 발행한다. 백엔드 리포트 API가 DB 결과를 반환하고 폰이 `PROCESSING / READY / FAILED` 상태와 리포트를 표시한다. 이벤트는 내부 신호이고 폰은 조회 API를 사용한다.

추가 갈래:

- **RPE 후도착/재분석**: 폰 RPE → 백엔드 저장 → `run.reprocess` → Python 재분석 → 새 결과 revision → Java 저장. RPE를 기다리느라 최초 분석을 무기한 막지 않는다.
- **뱃지·보상**: DB 저장 후 `run.report.ready` → 현재 Java 뱃지 소비자. 뱃지 구현은 현재 `api-app`에 있고 `worker-app`으로 이미 옮겨진 것은 아니다. 캐릭터 XP 등 전체 보상 구현 완료는 확인하지 않았다.
- **주간 통계**: 확정 결과 snapshot → 별도 Spark 배치 → 집계 결과 → 서비스 DB/API → 폰. 한 번의 러닝 리포트 생성의 필수 경로에 Spark를 넣지 않는다.
- **다음 러닝**: 저장한 러너 상태가 다음 처방의 입력이 된다. 초기 상태 생성과 처방 모델도 기존 Python 모듈을 활용하되 백엔드 연결이 필요하다.

## 2. 현재 구현 상태

초록 = 해당 기능 코드 존재. 노랑 = 기반 존재, 계약/서비스 연결 또는 역할 이전 필요. 주황 = 목표 역할의 신규 구현 필요. 초록도 운영 완료라는 뜻은 아니다.

| 영역 | 상태 | 현재 근거와 남은 일 |
|---|---|---|
| 워치 센서, 폰 저장·배치·리포트 화면 | 초록 | 앱 코드 존재. 실제 서버 전체 연결 검증은 별도 |
| 백엔드 배치 영속 접수, Kafka relay | 초록 | `RunBatchService`, `RunRawRelayService`, recovery task, `KafkaRunRawPublisher` 존재 |
| 종료/RPE 재처리 발행 | 노랑 | producer 존재. 데이터 측 종료/재처리 계약과 불일치 |
| Python raw Kafka 소비·HDFS 저장 | 초록 | `paceon_kafka/raw.py`, `RawRunLake`, checksum·중복·sequence 검증 |
| Java 종료 분석 제어 | 노랑 | fixture 바인딩→HDFS→Python HTTP→로컬 staging까지. 운영 DB writer 아님 |
| Python 분석 워커 | 노랑 | 모델·적재·readiness 함수 재사용 가능. job 관리, Kafka 트리거, context 연결은 신규 |
| 기존 Python 모델 | 초록 | 원본 어댑터·전체 분석·행 생성·리포트 계산 존재 |
| 신뢰 context 제공 API | 주황 | 현재 fixture가 역할을 대신함. 실제 백엔드 조회 계약 필요 |
| 분석 완료 이벤트 | 주황 | `run.analysis.completed` producer/consumer/schema 신규 |
| Java 결과 저장 + outbox | 주황 | 로컬 파일 staging만 존재. 실제 PostgreSQL 트랜잭션 구현 필요 |
| 리포트 조회 API | 주황 | 앱은 `/api/runs/{id}/report` 호출. 해당 백엔드 controller는 현재 브랜치에서 확인되지 않음 |
| 뱃지 소비·평가 | 노랑 | `api-app`의 `RunReportReadyListener`, `BadgeAwardService` 존재. 결과 저장/발행 경로 연결 필요 |
| Spark 주간 집계 | 노랑 | 집계 함수·회귀 검증 존재. 실제 확정 결과 export, 주기 실행, DB/API 반영 연결 필요 |

`JdbcRunResultReader`는 결과 행의 **존재 여부**를 조회한다. 이를 리포트 조회 API 구현으로 해석하면 안 된다.
루트/API/worker README와 9월 16일 그림에는 이전 시점 설명이 남아 있으므로 현재 소스가 우선이다.
앞선 로컬 기동은 `app-summary` 개발 환경이며 이번에 제안한 raw→Python 워커→Java DB 저장 경로 전체가 기동된 상태가 아니다.

## 3. 가장 먼저 맞출 계약

### 실제로 확인한 종료 이벤트 불일치

| 필드 | 현재 백엔드 `RunEndedEvent` | 데이터 측 `run.ended.v2` / Java raw listener |
|---|---|---|
| run_id, user_id, ended_at | 있음 | 필요 |
| run_session_id | 있음 | 엄격 스키마에서 추가 필드로 거부 |
| last_sequence, total_sample_count | 없음 | 필수 |
| event_id, 버전 | Kafka header를 사용하는 발행 방식 | 본문 `event_id`, `event_version=2` 필수 |
| reason | `STREAM_COMPLETE` | `phone_ended` 또는 `timeout` |

`run.reprocess`도 백엔드 `RPE_ARRIVED`와 데이터 스키마 `rpe_arrived`가 다르고, header/본문 및 추가 ID 필드가 다르다. 백엔드와 동일한 구조의 합성 payload를 현행 Python JSON Schema로 검증해 두 계약이 거부되는 것을 확인했다.

추천: 백엔드의 기존 key/header 체계를 기준으로 공유 계약을 하나로 확정하고, 종료 완결 정보는 **이벤트에 추가하거나 신뢰 context API에서 조회**하도록 선택한다. 다음 Python 워커는 확정 계약을 수용해야 한다. 기존 v2 fixture 스키마가 최종 계약이라고 가정하지 않는다.

`run.raw.v2.schema.json`이라는 파일명만 보고 Kafka header를 버전 2로 바꾸면 안 된다. 현재 raw 소비자는 Kafka header `schema_version=1`을 검증하고, 내부 모바일 원문은 `schemaVersion=2`다.

### 분석 context에 필요한 정보

- 외부 run UUID, 내부 run_session_id, user_id와 소유권/동의/삭제 상태
- 종료 last_sequence, total_sample_count, 고정 청크 목록 또는 manifest snapshot
- run_kind, 시작/종료 시각, 타임존, device, effort_start_s
- 해당 러닝의 prescription·구간, 러닝 이전 runner_state, 필요한 이전 러닝 이력
- RPE와 phone_events, context_revision/state_version
- input_revision/fingerprint, 요청 analysis_generation, algo_version/config_hash

동일 사용자의 여러 러닝이 병렬 분석되면 이전 상태를 기준으로 계산한 결과가 새 상태를 덮을 수 있다. 사용자 단위 분석 직렬화 또는 상태 버전 비교 후 재계산이 필요하다. `run_id` key만으로 사용자 전체 상태 순서는 보장되지 않는다.
RPE가 분석 중 도착하면 최초 결과 커밋 시 context revision을 비교하고 후속 재분석을 보장해야 한다. 현재의 '결과가 이미 있으면 재처리 발행'만으로 이 경합이 모두 해결되는 것은 아니다.

## 4. Python / Java 역할 분리

**권장한다.** 기존 모델과 raw 적재가 Python이므로 Python 분석 워커가 HDFS를 직접 읽고 모델 함수를 호출하면 된다. 현재 Java→Python HTTP로 모든 청크를 전달하는 개발용 8 MB 경로를 필수 경로에서 제거할 수 있다.

| Python 분석 담당 | Java 서비스 담당 |
|---|---|
| 원본 저장·완결성·순서·품질 검증 | 인증, 소유권, 원본 영속 접수/relay |
| 종료/재처리 작업 관리, 신뢰 context 조회 | 분석 context 제공 |
| 기존 모델 호출, 계산 결과·입력 이력 생성 | 계산 결과 계약 검증, 서비스 DB 저장 |
| 분석 완료 이벤트 발행 및 재시도 | revision·상태 버전 비교, 중복 방지, outbox |
| Spark 통계 배치 | 리포트 조회, 뱃지/보상 등 서비스 정책 |

계산 공식은 Python에 유지한다. Java가 페이스·수행률을 별도로 재계산하지 않는다.
현재 내부 raw 분석 응답은 주로 `result_row(run_results)`만 반환한다. 모델이 만든 상태 변화·추가 행을 Java에 넘기려면 결과 계약을 확장해야 한다. 임의의 모델 DDL을 서비스 DB에 그대로 설치하지 않고 서비스 ERD와 매핑한다.

두 가지 완료를 분리한다:

```text
run.analysis.completed = 모델 계산 완료, DB 미반영 가능
run.report.ready        = DB 커밋 완료, 리포트 조회 가능
```

Python 작업 상태 예: `WAITING_RAW → WAITING_CONTEXT → RUNNING → RESULT_PUBLISHED`; Java 상태 예: `RECEIVED → PERSISTED`, 실패는 재시도/격리. 이름은 신규 제안이며 현행 코드 전체에 이미 있는 상태 enum이 아니다.

신뢰성 경계:

1. raw 소비자는 HDFS commit/readback 성공 뒤 offset 확정.
2. Python 종료 소비자는 작업을 영속 등록한 뒤 offset 확정. 메모리에 넣고 먼저 ACK하지 않음. 지속 job 저장소의 소유자/스키마를 합의한다. 초기 단일 워커는 완료까지 ACK를 늦출 수 있지만 파티션 대기·장시간 계산으로 poll이 막히는 문제를 검증해야 한다.
3. Python 결과는 안정된 event_id와 입력 fingerprint로 재발행 가능하게 한다. 큰 결과는 불변 artifact+checksum 참조로 보내고, artifact 저장 후 이벤트 미발행 상태를 복구할 기록을 남긴다.
4. Java는 결과·상태·outbox 원자 저장 뒤 consumed offset 확정. 같은 event_id 재전달은 no-op, 오래된 generation은 거부/무시, 동일 generation의 다른 본문은 충돌.
5. outbox relay는 DB 커밋 후 `run.report.ready`를 반복 발행할 수 있고 뱃지 소비자는 멱등 처리한다.

Kafka 트랜잭션만으로 HDFS와 PostgreSQL까지 원자 처리되지 않는다. [Kafka 공식 전달 의미](https://kafka.apache.org/40/design/design/)와 [Spring Kafka 트랜잭션 설명](https://docs.spring.io/spring-kafka/reference/kafka/transactions.html)을 근거로 각 저장소에 중복 방지·재전달 복구를 둔다.

## 5. 백엔드에 요청할 토픽

아래는 논리 이름이다. 운영·개발 접두사(`paceon.dev.*` 등)는 인프라 명명 규칙을 따라 확정한다. 기존 토픽을 중복 생성하지 말고 실제 환경을 먼저 확인한다.

| 논리 토픽 | Producer → Consumer | 요청 |
|---|---|---|
| `run.raw` | 백엔드 → Python HDFS sink | 기존 발행 코드 유지, header/본문 sample 공유 |
| `run.ended` | 백엔드 → Python 분석 워커 | 기존 토픽 재사용, 종료 metadata 계약 보완 |
| `run.reprocess` | 백엔드/승인된 재처리 도구 → Python 분석 워커 | RPE·수정·모델 변경 reason 합의 |
| `run.analysis.completed` | Python 분석 워커 → Java 저장 워커 | **새로 필요한 핵심 토픽** |
| `run.report.ready` | Java outbox relay → 뱃지 등 후처리 | 기존 소비자 연결, DB 커밋 이후만 발행 |
| `run.raw.DLT`, `run.analysis.DLT`, `run.analysis.completed.DLT` | 실패 처리기 → 운영 재처리 | 신규 제안. raw는 현재 HDFS rejected 경로도 있으므로 격리 표준 선택 |
| `run.report.ready.DLT` | 뱃지 오류 처리기 → 운영 | 기존 설정 존재, 환경별 생성 확인 |

최초 구현에 별도 `run.raw.ready` 토픽은 필수가 아니다. Python 워커가 run.ended를 받은 뒤 readiness를 재확인할 수 있다. 향후 대기량이 커지면 readiness 알림을 추가한다.

토픽만 요청하지 말고 함께 확정할 항목:

- key는 우선 `run_id`로 기존 호환 유지. 역할별 consumer group은 반드시 분리.
- schema와 실제 producer가 직렬화한 예시: headers 포함, event_id 재발행 불변 규칙, 버전·ID 타입·시간·단위·nullable.
- 새 결과 payload: run_id/run_session_id/user_id, input_revision/fingerprint, context_revision/state_version, analysis_generation, algo_version/config_hash, capabilities, 결과 및 처리시각. 필요 시 result_uri/checksum. 모두 **제안 필드**이며 최종 schema로 합의.
- 파티션 수는 예상 동시 분석량·소비자 수를 보고 정함. 개발 3개는 출발안일 뿐 운영 보장치가 아님.
- broker 수에 맞는 replication/min.insync.replicas와 producer acks, 재시도 정책. 단일 broker의 로컬 복구 테스트는 HA 검증이 아님.
- 최대 이벤트 크기를 API·producer·broker/topic·consumer 모두 일치시킴. 현재 raw 소비자 상한은 5,000,000 bytes이고 서버용 토픽 init 기본은 6,291,456 bytes여서 실 payload 크기로 합의 필요.
- retention은 최대 장애 복구/재처리 기간을 덮되 센서 원본 보관 정책·용량에 맞춤. 접근 권한은 각 producer/consumer 역할과 topic/group별로 부여.
- DLT reason/원 topic/partition/offset/event_id, 재발행 방법, 경보·처리 담당.

## 6. 구현 순서와 완료 조건

### 1단계 — 공유 계약을 먼저 고정

백엔드가 실제 발행한 raw/ended/reprocess 예시와 header를 받아 consumer 검증을 통과시킨다. 마지막 순번·총 샘플 수 제공 방식, context API, 결과 schema, DB writer 책임을 합의한다.
완료 조건: 백엔드 serializer 결과를 데이터 consumer schema로 검증하는 동일 fixture/계약 테스트 통과.

### 2단계 — 원본 저장 경로를 연결

기존 Python raw sink를 확정 토픽에 연결하고 인증/호스트/개발 HDFS 경로를 설정한다. 백엔드 DB receipt와 HDFS archive 완료를 별도 상태로 관리한다.
완료 조건: 앱 배치 1회 업로드→Kafka→HDFS commit→readback, 동일 재전송 무중복, 저장 실패 시 offset 미확정.

### 3단계 — Python 분석 워커 구현

기존 readiness/adapter/model 함수를 조합하고 종료·재처리 소비, context 조회, job 지속성·lease·대기 만료·오류 분류를 구현한다. 모델 공식은 변경하지 않는다. input/context/state snapshot을 고정한다.
완료 조건: 종료 이벤트가 먼저 오거나 프로세스가 재시작돼도 원본 완결 이후 정확히 같은 입력으로 재개. 준비 안 된 러닝이 다른 작업을 무기한 막지 않음.

### 4단계 — 결과 전달·Java DB 저장 연결

Python 결과 발행, Java 소비/검증, 서비스 ERD 매핑·unique/CAS·outbox를 구현한다. 현재 Java 분석 listener와 새 Python worker를 같은 운영 작업에 동시에 활성화하지 않는다. 새 group을 쓰면 둘 다 받을 수 있으므로 전환 시 기존 분석 listener를 명시적으로 중지한다.
완료 조건: DB 실패 후 재전달, 결과 중복, 구 revision 지연 도착에도 결과·상태·보상이 중복/역행하지 않음.

### 5단계 — 리포트 API와 폰, 후처리

`GET /api/runs/{run_id}/report`의 소유권 검증과 PROCESSING/READY/FAILED/revision 응답을 구현한다. DB 저장 이후 ready 이벤트로 기존 뱃지 기능을 연결한다.
완료 조건: 실제 사용자 러닝 한 건이 워치→폰→API→Kafka→HDFS→Python→Java→DB→API→폰 화면까지 연결됨. 원본 receipt와 분석 완료 표시를 구분.

### 6단계 — 재처리·Spark·운영

RPE 도착 경합, 같은 사용자의 역순 완료, 동의 철회/삭제, DLT 재투입, context 버전 충돌을 검증한다. 확정 결과 snapshot을 Spark에 공급하고 주간 DB/API 반영 및 스케줄을 연결한다. retention, 원본 정리, 소파일 compaction, lag/job-age 알람을 정한다.
완료 조건: 고의 장애를 넣어도 기록 유실·중복 보상·옛 결과의 덮어쓰기가 없고, 정정 러닝이 주간 집계에 한 번만 반영됨.

## 7. 소스 근거

- [원본 접수](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunBatchService.java), [종료 판단](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunCompletionService.java)
- [백엔드 종료 DTO](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/messaging/RunEndedEvent.java), [데이터 종료 schema](../../data/pipeline-common/paceon_contracts/run.ended.v2.schema.json)
- [RPE 서비스](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunRpeService.java), [재처리 DTO](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/messaging/RunReprocessEvent.java)
- [Python raw 소비](../../data/kafka/paceon_kafka/raw.py), [HDFS 원본/readiness](../../data/hadoop/paceon_hadoop/raw_lake.py)
- [현재 Java raw worker](../../backend/worker-app/src/main/java/com/isixs/paceon/worker/running/raw/RawRunWorker.java), [로컬 구성](../../backend/worker-app/src/main/java/com/isixs/paceon/worker/running/RawEndedWorkerConfiguration.java)
- [Python 전체 분석 연결](../../data/model-service/paceon_model_service/raw_analysis.py), [기존 모델 안내](../../data/running-model/README.md)
- [폰 report API 어댑터](../../apps/mobile/lib/services/openapi_running_api.dart), [백엔드 controller](../../backend/api-app/src/main/java/com/isixs/paceon/api/running/controller/RunController.java)
- [뱃지 listener](../../backend/api-app/src/main/java/com/isixs/paceon/api/badge/messaging/RunReportReadyListener.java), [주간 집계](../../data/spark/paceon_spark/weekly.py)

그림: `paceon-pipeline-plan-2026-09-18.png/.svg`. 생성 소스: `render-pipeline-plan-2026-09-18.py` (Pillow, Windows 맑은 고딕). 기존 2026-09-16 이미지는 변경하지 않았다.

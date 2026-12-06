# Python 분석 / Java 결과 저장 워커 분리

> 2026-09-20 재작업: 서비스 연결은 **[worker-app 전용 경로](../../backend/worker-app/WORKER-ONLY-PIPELINE.md)**로 구현했다.
> 아래 내용은 기존 파일 기반 분리 워커의 설명이다. 아래의 context API 제안은 새 구현의 선행 조건이 아니다.
> 새 경로는 API를 추가하지 않고 worker-app이 기존 DB를 읽으며, Python은 계산을 담당한다.

2026-09-18 기준 **로컬 실행 가능한 분리 경로**다. Python이 원본 확인과 모델 실행을 맡고,
Java는 `run.analysis.completed` 수신 이후 결과 검증·저장만 맡는다.
실제 백엔드 context API와 서비스 DB writer는 아직 연결되지 않았다.

```text
백엔드 run.raw → 기존 Python raw 소비자 → HDFS JSON + commit
백엔드 run.ended / run.reprocess
  → Python 분석 워커: 로컬 inbox 저장 → Kafka offset commit
  → 신뢰 context / 원본 목록 고정 → HDFS 저장 완결 확인
  → 기존 running_model.process_run_full 직접 호출
  → 분석 결과 로컬 보관 → run.analysis.completed 발행 확인
  → Java result-worker-local: 계약 검증 → 불변 파일 staging → offset commit

다음 연결: Java DB 저장 트랜잭션 + outbox → run.report.ready → 기존 뱃지 소비자
                                                  DB → 리포트 API → 폰
```

## 역할과 구현 범위

| 구성 | 이번 구현 | 서비스 연결에 필요한 후속 작업 |
|---|---|---|
| Python raw 소비자 | 기존 `paceon-raw`를 재사용 | 실제 `run.raw` 토픽/접속 설정 |
| Python 분석 워커 | 종료/RPE 이벤트 수신, 작업 파일 보관, 원본·context 고정, 모델 직접 실행, 결과 발행 | context 제공 API, 공유 작업 저장소/lease, 운영 재시도 정책 |
| Java 결과 워커 | 별도 Spring profile·listener, 계약 검증, 세대별 파일 저장·중복 검증 | 서비스 DB adapter, 상태 버전 검사, outbox |
| 기존 Java 분석 워커 | 비교·회귀 검증용 profile 유지, 현재 raw manifest 형식과 호환 수정 | 분리 경로 전환 완료 후 폐기 여부 결정 |
| 모델 HTTP 서비스 | 기존 요청·응답 유지, 공통 계산 함수 추출 | 새 Python 분석 경로에서는 HTTP 서버 불필요 |

로컬 저장은 `STAGED`다. `run.report.ready`를 발행하거나 앱 리포트를 `READY`로 바꾸지 않는다.
새 profile과 기존 `ended-worker-*` / `raw-ended-worker-*` profile을 동시에 켜면 시작을 거부한다.
기존 실행 중인 서비스나 운영 배포 설정은 자동 전환하지 않는다.

## 백엔드에 요청할 토픽

아래는 논리 이름이다. 이 개발 구현은 `paceon.dev.*` 접두사만 허용한다.

| 토픽 | 발행 → 소비 | 필요한 이유 / 합의 사항 |
|---|---|---|
| `run.raw` | 백엔드 → 기존 Python raw 소비자 | 센서 원본을 HDFS에 보관. 기존 배치 envelope·header 사용 |
| `run.ended` | 백엔드 → Python 분석 워커 | 분석 시작 신호. 종료만으로 HDFS 저장 완료를 판단하지 않음 |
| `run.reprocess` | 백엔드 → Python 분석 워커 | RPE 후도착을 새 분석 세대로 처리. 현재 지원 reason은 `RPE_ARRIVED` |
| `run.analysis.completed` | Python → Java 결과 저장 워커 | 계산과 DB 저장의 경계. 새 핵심 토픽이며 결과 스키마 합의 필요 |
| `run.report.ready` | Java DB outbox relay → 후처리 소비자 | DB 저장이 완료된 리포트에만 뱃지 등 후처리 실행. 현재 분리 구현에서는 발행하지 않음 |

Kafka key는 모두 `run_id` UUID 문자열로 제안한다. **서로 다른 토픽 사이의 도착 순서는 보장받지 않는다.**
같은 사용자의 다른 러닝에서 발생하는 상태 갱신 충돌은 별도 DB 버전 검사로 해결해야 한다.

## 입력과 분석 완료 계약

현재 백엔드 DTO를 그대로 받는다.

- `run.ended`: `run_id`, `run_session_id`, `user_id`, `ended_at`, `reason=STREAM_COMPLETE`.
- `run.reprocess`: 동일 ID들, `requested_at`, `reason=RPE_ARRIVED`.
- 필수 Kafka headers: `event_id` UUID, `schema_version=1`, 비어 있지 않은 `trace_id`.
  이벤트 ID는 백엔드 값을 사용한다. 모바일 raw 본문의 `schemaVersion=2`와 구분한다.
- 현재 종료 DTO에는 `last_sequence`, `total_sample_count`, 확정 배치 목록이 없다.
  이를 임의 추정하지 않고 신뢰 context 바인딩에서 받는다. 해당 조회 API 또는 종료 계약 확장이 필요하다.

신규 결과 계약: [`run.analysis.completed.v1.schema.json`](../pipeline-common/paceon_contracts/run.analysis.completed.v1.schema.json).
실제 모델 출력 예시: [`analysis-completed.json`](../../backend/worker-app/src/test/resources/split/analysis-completed.json).
스키마는 **합의 전 초안**이며 내부 `model_rows`의 완전한 서비스 DDL을 정의하지 않는다.

| 필드 | 의미 |
|---|---|
| `event_type`, `event_version`, `event_id`, `trigger_event_id` | 결과 종류·계약 버전·중복 처리 ID·원인 이벤트 |
| `run_id`, `run_session_id`, `user_id` | 서버 러닝 UUID·DB 러닝 PK·소유자 |
| `input_revision` | 고정한 원본 묶음 버전 |
| `context_revision` | 상태·처방·폰 이벤트·RPE·과거 기록 묶음 버전 |
| `state_version` | 분석에 사용한 상태의 버전. 향후 DB 저장 시 충돌 검사에 사용 |
| `analysis_generation` | 한 러닝의 분석 요청 세대. RPE 재처리는 증가, 단순 재시도는 유지 |
| `input_fingerprint`, `algo_version`, `config_hash` | 실제 입력·모델·설정 provenance |
| `processed_at` | 요청 세대에 고정한 처리 시각. 재시도마다 바꾸지 않음 |
| `capabilities` | 거리/페이스 완료와 심박 사용 가능 여부 |
| `result_row` | `run_results`용 거리·시간·평균값·리포트 projection |
| `model_rows` | 기존 모델의 run_record·segments·compliance·condition·metrics·snapshots·current·report |

`event_id`는 UTF-8 `run.analysis.completed:<run_id>:<analysis_generation>`에 대한 Java
`UUID.nameUUIDFromBytes`와 동일한 값이다. 결과 headers는 `event_id`, `schema_version=1`이다.
본문 최대 크기는 2,000,000 bytes다. Kafka producer와 broker/topic의 최대 메시지 크기는 envelope 여유를
포함해 최소 2,100,000 bytes로 맞춰야 한다. 대형 결과 manifest 참조 전송은 미구현이며 크기 초과는 격리한다.

## 백엔드 context 제공 계약 초안

`FixtureBindings`는 지금 파일로 다음 정보를 제공한다. 운영에서 파일을 수작업으로 만드는 방식은 사용하지 않는다.

1. 트리거 전체와 소유권 ID 매핑.
2. 확정 `batch_ids`, 종료의 `last_sequence` / `total_sample_count` / 시각과 원본 revision.
3. 해당 러닝에 적용할 `runner_state`, 처방, 러닝 종류, timezone, 기기 정보, 폰 pause/resume 이벤트, RPE.
4. 명시적인 과거 `RunRecord` 목록. `[]`는 “과거 기록 없음”이지 조회 실패의 기본값이 아니다.
5. context/state 버전, 단조 증가하는 analysis generation, 고정 processed_at.

RPE 재분석에는 **해당 러닝 반영 전 상태**를 제공해야 한다. 이미 갱신된 현재 상태에 같은 러닝을 다시
적용하면 상태가 이중 반영될 수 있다. 이후 러닝이 이미 존재하는 경우 그 상태를 재계산할 범위와
충돌 시 재요청 정책도 합의해야 한다. 이 로컬 구현은 해당 정책을 임의로 만들지 않는다.

## 로컬 실행 (PowerShell, 저장소 루트)

Python 3.12와 Java 17이 필요하다. 기존 `.venv`를 사용할 수 있다.

```powershell
& data/.venv/Scripts/python.exe -m pip install ./data ./data/running-model
$env:PYTHONPATH='data/analysis-worker;data/model-service;data/pipeline-common;data/hadoop;data/running-model/src'
$demo = Join-Path (Get-Location) ('data/pipeline-tests/output/split-demo-' + [guid]::NewGuid().ToString('N'))
& data/.venv/Scripts/python.exe -m paceon_analysis.fixture $demo
```

`lake/`, `bindings.json`, `trigger.json`, `state/`, `outbox/`가 생성된다. 합성 원본에 기존 모델을 실제로
적용한 결과이며 `outbox/` 파일은 Kafka 또는 서비스 DB 저장을 의미하지 않는다. fixture 생성에는 소스 checkout이 필요하다.

별도 상태 디렉터리로 같은 분석을 재현한다.

```powershell
& data/.venv/Scripts/python.exe -m paceon_analysis.cli run-once `
  --bindings "$demo/bindings.json" --local-lake "$demo/lake" `
  --state-dir "$demo/replay-state" --signal "$demo/trigger.json" --outbox-dir "$demo/replay-outbox"
```

개발 Kafka의 세 토픽을 준비한 다음 Python 소비자를 실행한다.
`paceon.dev.run.ended`, `paceon.dev.run.reprocess`, `paceon.dev.run.analysis.completed`.

```powershell
& data/.venv/Scripts/python.exe -m paceon_analysis.cli consume `
  --bootstrap localhost:19092 --bindings "$demo/bindings.json" `
  --local-lake "$demo/lake" --state-dir "$demo/kafka-state"
```

HDFS를 읽을 때는 `--local-lake` 대신 `--webhdfs-url http://localhost:9870 --hdfs-root /paceon/raw-v2`를 사용한다.
WebHDFS가 돌려주는 DataNode 주소에도 실행 환경에서 접근할 수 있어야 한다.

별도 터미널에서 Java 저장 워커를 켠다. `$demo`에는 위에서 생성한 동일 절대 경로를 넣는다.

```powershell
backend/gradlew.bat -p backend :worker-app:bootJar --no-daemon
$jar = Get-ChildItem backend/worker-app/build/libs/*.jar | Where-Object Name -NotLike '*-plain.jar' | Select-Object -First 1
& java -jar $jar.FullName --spring.profiles.active=result-worker-local `
  --result-worker.bootstrap-servers=localhost:19092 `
  --result-worker.topic=paceon.dev.run.analysis.completed `
  --result-worker.group=paceon-dev-results-local `
  "--result-worker.staging-root=$demo/java-results"
```

`trigger.json`의 **payload**를 본문으로, **event_id**를 header로 발행해야 한다. 파일 전체를 Kafka 본문으로
전송하면 계약 오류다. 아래 상호운용 테스트는 broker와 트리거를 자동 준비해 이 전체 경로를 검증한다.

```powershell
$env:PACEON_TEST_PYTHON=(Resolve-Path data/.venv/Scripts/python.exe).Path
backend/gradlew.bat -p backend :worker-app:test --no-daemon
& data/.venv/Scripts/python.exe -m unittest discover -s data/analysis-worker/tests -v
```

Docker 분석 이미지 (기존 runtime/spark 이미지와 별도 target):

```powershell
docker build --target analysis -f infrastructure/data-server/docker/Dockerfile.summary -t paceon-analysis:local .
docker run --rm paceon-analysis:local --help
```

컨테이너 실행 시 `bindings`와 worker state 볼륨이 필요하다. `localhost`는 컨테이너 자신을 가리키므로 Kafka/HDFS
주소는 실제 실행 네트워크에 맞춘다. 새 분석 이미지는 기존 Jib 배포 대상에 아직 추가하지 않았다.

## 재시도와 저장 의미

- Python은 inbox의 파일 기록·readback 후 offset을 커밋한다. 계산은 별도 실행 스레드에서 처리한다.
  컨텍스트나 원본이 늦은 작업이 다른 이벤트의 Kafka 수신을 막지 않는다.
- context가 없으면 `WAITING_CONTEXT`; 바인딩을 고정한 뒤 지정 원본이 없으면 `WAITING_RAW`.
  고정한 버전은 재시도 중 최신 버전으로 바꾸지 않는다.
- 모델 결과는 파일에 먼저 보관한다. Kafka 발행 확인 뒤 sent 표시를 남긴다.
  중간 장애로 동일 결과가 재발행될 수 있으므로 Java 저장은 반드시 멱등해야 한다.
- Java 로컬 adapter는 `(run_id, analysis_generation)`별 파일을 저장한다.
  동일 내용 재전송은 성공, 동일 세대의 다른 내용은 실패, 순서가 바뀐 다른 세대는 별도 보관한다.
  이 동작은 서비스 DB의 최신 상태 갱신이나 낡은 세대 폐기를 대신하지 않는다.
- Python의 잘못된 수신 데이터는 원문·Kafka 위치를 `quarantine/`에 보관한다.
  입력/모델 계약 오류는 `failed/`, I/O 오류는 재시도 대상으로 남긴다.
  예상 밖 모델 계산 예외도 `MODEL_EXECUTION_ERROR`로 작업별 격리해 재시작 시 같은 작업으로 다시 중단되지 않게 한다.
  이 처리는 모델 호출에만 적용하며 I/O 재시도와 메모리 부족 등 프로세스 자원 오류는 구분한다.
  Java의 계약·저장 오류는 offset을 넘기지 않고 listener를 중지한다.
- state 디렉터리는 보존해야 한다. 이미 offset을 커밋한 미완료 작업은 여기서 복구한다.
  OS 파일 lock으로 한 state 디렉터리에 실행자 하나만 허용한다.

한 프로세스의 순차 분석, 로컬 영속 파일과 프로세스 재시작을 대상으로 한다. 호스트/볼륨 상실과 전원 장애까지
보장하는 공유 작업 DB, 분산 lease, 작업 만료·재시도 상한·운영 DLT 및 알림은 아직 없다.
현재 I/O·pending 작업은 5초 주기로 다시 확인하며 수동 조치 전까지 남는다.

## 다음 작업 순서

1. 백엔드와 신규 결과 토픽 및 context 조회 계약을 확정한다. 종료 metadata와 RPE 세대 발급 주체도 함께 정한다.
2. fixture provider를 실제 context 조회 adapter로 교체한다. 테스트와 권한/소유권 검사를 유지한다.
3. Java `AnalysisResultSink`의 서비스 DB adapter를 구현한다. event/generation 중복 검사, 소유권 재확인,
   최신 분석 세대와 `state_version` 비교, 결과·상태·리포트·outbox를 한 트랜잭션으로 처리한다.
4. DB 커밋 이후 outbox relay가 `run.report.ready`를 발행하도록 연결하고 기존 뱃지 소비자와 재전송을 검증한다.
5. 리포트 조회 API와 폰을 연결하고 실제 러닝 1건, 종료보다 늦은 원본, RPE 재처리, 역순 결과, 장애 복구를 검증한다.
6. 공유 작업 저장소·운영 설정·모니터링을 갖춘 뒤 기존 Java 분석 profile을 전환한다.

## 로컬 검증 기록 (2026-09-18)

- Java worker 전체 46개 통과. 실제 Python 프로세스 → embedded Kafka → Spring 결과 listener 연동 포함.
- Python 분석 워커 16개, 기존 모델 서비스 15개 통과. 모델 런타임 오류 격리·다음 작업 진행·재시작 검증 포함.
- Linux Docker의 기존 Kafka/HDFS/Spark 회귀 테스트 74개 통과.
- Java 실행 JAR 빌드와 Python 분석 이미지 빌드 성공. 설치된 이미지에서 fixture 1건을 실제 모델로 분석 성공.
- 최종 Kafka 크기 설정 반영 후 Java 결과 워커 8개를 재검증했다.
- CI에 Python 워커 테스트와 Python/Kafka/Java 연동 잡을 추가했다. 원격 GitLab CI 실행·커밋·push·배포는 하지 않았다.

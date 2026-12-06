# 실제 앱 필드 기반 요약 파이프라인 v2

연결 기준은 [앱 업로드·Kafka 계약](../paceon-docs/architecture/app-upload-and-kafka-v2.md)이다.
앱 `toRunResult()`의 거리·활동 시간·평균값을 보존한다. HTTP API와 앱 업로더는 아직 연결하지 않았다.

백엔드 규약 반영: 제안 HTTP 경로는 `/api/v1/runs/{session_uuid}/app-result`이며 Kafka 계약 v2와
버전을 별도로 관리한다. 공통 HTTP 응답/오류 형식·트랜잭션 정책은 백엔드 확정 후 연결한다.
현재 Python 참조 변환기에는 HTTP 경로·응답 코드가 없으므로 이번 규약 정렬은 연결 문서에 적용했다.

## 코드 위치

| 폴더 | 추가/변경 내용 |
|---|---|
| `pipeline-common/paceon_contracts` | `app-result.upload.v1.schema.json`, `run.summary.v2.schema.json`, `app_result.py` 검증·참조 변환기 |
| `kafka/paceon_kafka` | v1/v2 검증, 소비자 버전 제한. v2 key는 서버 UUID |
| `hadoop/paceon_hadoop` | 버전별 Parquet 스키마·manifest, 앱 sessionId 바인딩 불변성 확인 |
| `spark/paceon_spark` | v2 종료 관측·거리·활동 시간 집계. 날짜 누락은 null 주간 |
| `pipeline-tests` | 앱 형식 합성 샘플, 업로드→Kafka 변환, 저장·집계 검증 |
| `../infrastructure/data-server` | `compose.infra.yaml` 공통 Kafka/HDFS + `compose.app-summary.yaml` v2 전용 서비스 |

기존 v1은 이전 ERD 합성 샘플 실험이다. 현재 앱 연결은 v2를 사용한다.
Flink는 보류하며 Redis/운영 PostgreSQL 쓰기를 추가하지 않았다.

## 서버 계산과 역할

- 서버가 계산할 수 있는 값은 서버에서 만든다. 현재 코드에는 페이스 단위 변환과 Spark 기간 집계가 있다.
- 전체 경과 시간은 실제 운동 시작·종료 시각, 유효 판정은 비즈니스 규칙과 그 입력을 확보한 뒤 구현한다.
  활동 시간을 ERD 이동 시간으로 사용할지는 정의를 확인한다. 최대 심박은 현재 평균만으로 계산할 수 없다.
- `data/kafka`는 기존 Python HDFS 적재 소비자다. `backend/worker-app`에는
  [Java/Spring 종료 워커](../backend/worker-app/README.md)가 있다. 특정 HDFS 요약 revision을 확인하고,
  [Python 모델 서비스](model-service/README.md)를 명시적으로 연결하면 실제 HTTP 호출로 `SUMMARY_ONLY` 부분 분석 초안을 만든다.
  심박 컨디션·수행률·상태 갱신은 미산출로 남긴다. 모델 URL 생략 시 기존 미지원 판정 경로를 사용한다.
  서비스 DDL/접속 설정이 미확정이므로 실제 PostgreSQL 반영은 미구현이다.
- 두 역할이 같은 이벤트를 모두 읽어야 한다면 다른 consumer group을 사용한다. 데이터용 group을 그대로 공유하지 않는다.
- 서비스 DB 쓰기 책임과 Spark 결과 전달 경로는 합의 대상이다. 현재 결과는 HDFS에 저장되고 backend worker로 자동 전달되지는 않는다.

## 실행

저장소 루트 PowerShell 기준. 명령은 로컬 개발용 Kafka/HDFS를 사용한다.

```powershell
$appCompose = @('-f', 'infrastructure/data-server/compose.infra.yaml', '-f', 'infrastructure/data-server/compose.app-summary.yaml')
docker compose @appCompose --profile batch build app-summary-sink app-summary-weekly
docker compose @appCompose up -d app-summary-sink
docker compose @appCompose --profile test run --rm --no-deps app-summary-smoke
docker compose @appCompose exec app-summary-sink paceon-summary snapshot
docker compose @appCompose --profile batch run --rm --no-deps app-summary-weekly
```

통합 검증 `app-summary-smoke`는 네이티브 형식 샘플 + 서버 바인딩을 변환해 Kafka로 발행하고,
상시 소비자의 HDFS 적재를 기다린 뒤 Spark를 두 번 실행한다. 저장 결과를 별도 읽어 기준값과 대조한다.
프로세스 기본값은 기존 v1을 유지하므로 수동 실행에서는 `SUMMARY_VERSION=2`, `SUMMARY_TOPIC=dev.run.summary.v2`,
`SUMMARY_GROUP=paceon-summary-v2`, `SUMMARY_HDFS_ROOT=/paceon/app-summary-v2`를 함께 지정해야 한다.
위 Compose는 이 설정을 포함한다.

이 명령에는 이전 원본 워커·PostgreSQL·v1 소비자가 포함되지 않는다.
기존 환경의 볼륨·네트워크를 유지하기 위해 공통 Compose 프로젝트 이름 `paceon-raw-dev`는 보존했다.
이름에 raw가 남아 있어도 원본 워커를 실행한다는 뜻은 아니다. 이미 떠 있는 이전 컨테이너는 자동 종료하지 않는다.
새 작업용 설정과 이전 설정은 같은 Kafka/HDFS를 공유하므로 실행 중인 공통 서비스를 다른 설정에서 함께 내리지 않는다.
공유 파일 범위는 [업로드 준비 안내](../infrastructure/data-server/README.md)에 정리했다.

전체 회귀 테스트:

```powershell
docker compose @appCompose --profile test run --rm --no-deps --entrypoint python app-summary-smoke -m unittest discover -s /checks -v
```

Kafka 발행 없이 변환 파일만 만들기:

```powershell
# paceon-summary-pipeline 패키지가 설치된 Python에서 실행
python -m paceon_contracts.app_result data/pipeline-tests/samples/app-result-bindings-v1.json data/pipeline-tests/output/generated-v2.json
```

`app-result-bindings-v1.json`의 upload는 폰이 보낼 부분이다. binding/event_id/revision/emitted_at은
인증·DB 조회와 영속 중복 제어를 거친 백엔드가 제공할 부분이며 폰 업로드에 넣지 않는다.
현재 파일에는 재현 가능한 합성 서버 값이 들어 있다.

## 검증 범위

- 실기기 업로드/API 검증이 아니라 실제 앱 필드로 만든 합성 데이터를 사용하는 로컬 통합 검증이다.
- Spark는 실제 엔진의 `local[2]`, Kafka는 단일 broker, HDFS는 단일 DataNode다.
- 전용 `/paceon/app-summary-v2`에 다른 데이터를 섞으면 통합 시험은 기준값 불일치로 실패한다.
  새 시험 공간이 필요하면 토픽·그룹·루트를 함께 바꾼다. 기존 데이터를 자동 삭제하지 않는다.
- 결과는 `weekly/<job_key>/<attempt ID>`와 `weekly-commits/<job_key>.json`에 저장한다.
  같은 입력·시간대·집계 버전은 기존 결과를 검증해 재사용한다. 실행별 결과를 합산하지 않는다.
- 주간 범위·재실행·수정/지연 반영·상태/lag 조회·복구 시험은 [운영 안내](README.operations.md)를 따른다.
- API/영속 재전송/DB 결과 저장, 통계 조회 API, 정기 스케줄 등록과 운영 분산 배포는 별도 연결 작업이다. outbox는 영속 재전송 구현 후보다.

## 검증 결과 — 2026-09-13

- 컨테이너에서 **31개 테스트 통과**: 기존 계약·저장 16개, 앱 계약·저장 12개, 실제 Spark 3개.
- 실제 Kafka에 샘플 5건 발행 → HDFS 고유 revision 4건 → 최신 러닝 3건 → Spark 결과 2행.
- 사용자 7의 2026-09-07 주간 TARGET: 종료 관측 **2회, 6,101m, 활동 시간 2,200초**.
- 시작 시각이 없는 1회는 날짜 미분류(null)로 **2,000m, 800초**를 보존했다.
- Spark가 HDFS를 직접 읽고 쓴 결과를 PyArrow로 별도 확인했고, 두 번 집계한 값이 일치했다.
- 입력 fingerprint: `10e0e75a35cf03fd8200b3efde37115f0be4025648c6394a9b0ea5a698c59c37`.
- 당시 결과 manifest: `/paceon/app-summary-v2/weekly-commits/81073c7c172d4031a5d86f917e60ce70.json`.
  이는 2026-09-13 구형 실행 ID 방식의 검증 이력이며 현재 결과는 job_key 경로를 사용한다.
- 상세 로그: `pipeline-tests/output/app-tests.log`, `app-integration.log` (Git 제외).

센서 실측치나 백엔드 API 응답을 받았다는 뜻은 아니다. 합성 입력으로 변환·전송·저장·집계 경로를 검증했다.

## 기존 구현과 후속 구현의 연결 상태

| 연결 | 상태 |
|---|---|
| 앱 형식 fixture → `run.summary.v2` 계약 | 직접 연결. 같은 합성 fixture와 strict validator 사용 |
| Kafka v2 소비자 → `SummaryLake` → HDFS manifest/Parquet | 직접 연결. 영속 효과를 확인한 뒤 offset commit |
| HDFS 확정 revision → Spark 주간 집계 | 직접 연결. 기존 manifest/checksum을 읽고 최신 revision 선택 |
| 기존 Spark 집계 → 재실행/복구/상태 조회 | 직접 연결. 집계식은 유지하고 job_key 기반 결과 공개 계층을 추가 |
| HDFS 확정 revision → Java 분석 워커 → Python 요약 모델 | 실제 파일/HTTP 상호운용 검증 완료. 현재 `run.ended`와 ID/revision 조회는 fixture |
| 분석 초안·Spark 결과 → PostgreSQL/조회 API | 미연결. 확정 ERD·부분 결과 상태·snapshot 교체 계약 필요 |

따라서 데이터 레이크 내부 흐름은 같은 v2 원본과 manifest를 기준으로 이어진다. API 명세가 없는 경계는
fixture/인터페이스로 남겼으며 서비스 연결 완료로 표시하지 않는다. Java 워커는 Spark 주간 결과를 입력으로
사용하지 않고 단일 러닝의 HDFS 원본을 읽는다. Spark와 분석 워커는 같은 레이크에서 서로 다른 목적의 소비자다.

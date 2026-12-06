# 백엔드 러닝 원본 파이프라인

이 경로는 백엔드 `KafkaRunRawPublisher`가 발행하는 `run.raw`를 검증하고 HDFS에 커밋한다.
payload의 `run_session_id`, `batch_id`, sequence 메타데이터와 내장 `raw_batch`가 일치해야 하며,
Kafka key는 `run_id`, header `schema_version`은 `1`이어야 한다. 기존 종료 요약 파이프라인은
회귀 검증용으로 유지한다.

## 구성

| 폴더 | 역할 |
|---|---|
| `pipeline-common/paceon_contracts/raw_run.py` | 백엔드 `run.raw` envelope와 내장 HTTP 원문 검증 |
| `kafka/paceon_kafka/raw.py` | Kafka key·header 검증, HDFS 커밋 후 offset 확정 |
| `hadoop/paceon_hadoop/raw_lake.py` | 불변 object/manifest, 배치·세션 충돌, sequence 완결성 |
| `running-model/adapter_run_raw.py` | 완결된 여러 청크를 순서대로 푸는 배치 어댑터 → 기존 `RunRecord` |
| `running-model/service_projection.py` | 전체 모델 결과와 기능별 완료 여부 직렬화 |
| `pipeline-common/paceon_contracts/run_result.py` | COMPLETED 결과 → ERD `run_results` 저장 DTO |
| `spark/paceon_spark/weekly.py` | READY 결과의 한국 시간 주간 집계 |

## 로컬 검증

민감한 실제 청크를 저장소에 복사하지 않고 원래 폴더에서 검증한다.

```powershell
$env:PYTHONPATH='pipeline-common;kafka;hadoop;spark;running-model/src'
python pipeline-tests/validate_mobile_capture.py C:\path\to\capture
python pipeline-tests/integration/raw_capture_smoke.py C:\path\to\capture
python -m unittest discover -s pipeline-tests -p 'test_*.py' -v
```

running-model은 자체 패키지에서 검증한다.

```powershell
cd running-model
$env:PYTHONPATH='src'
python -m unittest discover -s tests -p 'test_*.py' -v
```

## Kafka → HDFS 실행

```powershell
$env:RAW_LOCAL_ROOT='.local\raw-v2'
paceon-raw --bootstrap localhost:19092 --topic run.raw --group paceon-raw-lake-v2
```

`RAW_LOCAL_ROOT`를 제거하면 기본 WebHDFS `http://namenode:9870`, root `/paceon/raw-v2`를 사용한다.
운영 주소와 인증 방식은 인프라 담당 설정을 따른다.

HDFS 경로는 다음과 같다.

```text
owners/<run_id>.json
objects/<run_id>/<batch_id>-<object_sha256>.json
commits/<run_id>/<batch_id>.json
rejected/<source_sha256>.json
```

object와 manifest의 checksum 검증이 끝난 뒤에만 Kafka offset을 커밋한다. 같은
`run_id/batch_id`의 동일한 재전송은 `duplicate`, 내용이 다른 재전송은 `rejected_conflict`로 처리한다.

## 아직 연결하지 않는 부분

- 백엔드 context 조회 API
- PostgreSQL 실제 upsert와 `run.report.ready` 발행
- Redis 키·캐시 정책
- HDFS `raw_uri`/`archived_at` DB 반영 방식

필요한 합의와 요청 목록은
[최종 API 데이터·AI 정합화](../paceon-docs/architecture/final-api-data-alignment-2026-09-16.md)에 있다.

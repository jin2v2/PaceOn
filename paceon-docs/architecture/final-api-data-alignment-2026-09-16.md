# 최종 API v1.0 데이터·AI 정합화

작성일: 2026-09-16

범위: `data/*` 계약·Kafka 소비·HDFS·Spark·running-model·model-service

제외: 백엔드 API/Entity/DB writer, 모바일, Redis, 인프라 설정

## 기준과 현재 상태

최종 Swagger의 `PUT /api/runs/{run_id}/batches/{batch_id}`와
`PUT /api/runs/{run_id}/stream-end`를 데이터 입력의 HTTP 기준으로 사용한다. HTTP는 확정됐지만 Swagger가
`PaceOn_API_명세서_v1.0.md`를 별도로 가리키는 Kafka 계약은 저장소에 전달되지 않았다. 따라서 현재
`run.raw`/`run.ended` v2는 실행 가능한 **데이터팀 제안 계약**이며 최종 백엔드 발행 계약이라고 주장하지 않는다.

## 구현한 최종 HTTP 원문 경계

`run.metrics.batch.v2.schema.json`은 다음을 검증한다.

- `RUN_METRICS_BATCH`, `schemaVersion=2`, UUID 러닝·배치 ID
- `samples`와 `sampleCount` 1~60, `sequenceStart..sequenceEnd` 연속성
- 모든 샘플에 `heartRate`, `pace`, `speed`, `distance`, `location` 키가 존재하며 값은 null 가능
- 심박의 상태·provider 키와 location의 nullable 측정 키까지 원형 유지
- `state`는 워치가 보낸 문자열로 보존하고 모델이 이해할 수 있는 상태인지는 모델 경계에서 판정
- 선택적으로 HTTP 경로의 `run_id`, `batch_id`와 본문 ID 일치 검증

`run.metrics.stream-ended.v2.schema.json`은 `totalSampleCount`와 `lastSequence`를 검증한다. 종료 선언이
먼저 와도 HDFS의 고유 sequence가 모두 모일 때까지 `WAITING_RAW`이며, 선언 범위 밖 sequence나 같은 sequence의
다른 본문은 재시도로 해결할 수 없는 `SEQUENCE_MISMATCH`/충돌이다.

## HTTP와 Kafka의 분리

최종 HTTP 본문을 예전 `/chunks` 요청이라고 부르지 않는다.

```text
RUN_METRICS_BATCH 원문
  -> validate_mobile_batch
  -> mobile_batch_to_run_raw_chunk       (잠정 Kafka v2 어댑터)
  -> build_run_raw                       (인증 user_id, event_id, received_at 추가)
  -> Kafka run.raw
```

폰 이벤트는 `/api/runs/{run_id}/events`의 별도 계약이므로 `run.raw`에 합치지 않는다. 호환용
`mobile_batch_to_upload` 이름은 기존 호출을 깨지 않기 위해 남겼지만, 새 코드는 Kafka 경계를 드러내는 이름을 쓴다.

백엔드에 확정 요청할 Kafka 항목은 다음과 같다.

1. 토픽 이름과 key=`run_id`, 파티션 순서 보장 범위
2. `run.raw`가 정규화 본문, HTTP 원문, 원문 저장 참조 중 무엇을 전달하는지
3. `event_id`·`received_at` 생성 주체와 재전송 시 불변 규칙
4. 인증 사용자 `user_id`와 HTTP `clientRunId`의 결합 규칙
5. `run.ended`의 `total_sample_count`, `last_sequence`, `ended_at`, `reason` 생성 규칙
6. 같은 batch ID의 다른 본문, 같은 sequence의 다른 본문, 늦은 배치 처리 규칙
7. `run.reprocess`와 `run.report.ready`를 DB 트랜잭션/outbox와 연결하는 규칙

## HDFS와 모델 경계

`RawRunLake`는 제안 Kafka 이벤트를 불변 object와 commit manifest로 저장한다. `(run_id, chunk_id)` 재전송은
동일 본문만 멱등 처리하며 Kafka offset은 manifest 게시 이후에만 커밋한다. 중복 경로는 디렉터리 전체 목록 대신
commit을 직접 조회하고, 분석 조립은 한 번 읽은 snapshot으로 완결성과 결과 메시지를 함께 만든다.

`unpack_mobile_batches`는 최종 HTTP 원문 여러 개를 sequence 순으로 바로 풀 수 있다. 모델 서비스는 기존
`RUN_RAW_V2`와 함께 `RUN_METRICS_BATCH_V2` 입력도 받아 동일한 running-model로 연결한다. 이는 Kafka 형식이
확정되기 전에도 최종 청크와 모델의 실제 호환성을 검증하기 위한 경계다. 알려지지 않은 워치 상태, 누락·충돌,
사용자·처방 문맥 부족은 모델 완료로 위장하지 않는다.

심박 품질이 충분하지 않으면 `capabilities.heart_rate=UNAVAILABLE`이고 `avg_hr_bpm=null`이다. 거리·페이스 분석과
심박 분석의 완료 여부를 분리한다.

## ERD·조회 API·Spark 경계

`project_run_result`는 모델 완료 결과를 ERD에서 확인한 `run_results` 형태로만 바꾼다. DB 연결이나 테이블 생성은
하지 않는다. `project_run_report_result`는 저장 컬럼 `report_json`을 최종 Swagger의 `result.report`로 바꾸고
내부 `run_session_id`를 외부 결과에서 제거한다.

Spark의 `aggregate_run_results_weekly`는 `run_sessions + run_results`의 READY projection을 입력으로 받는다.
같은 `run_session_id`는 최신 `processed_at`만 남기며, 주 경계는 Asia/Seoul 월요일이고 평균 페이스는
`총 duration_s / 총 distance_km`로 계산한다. 실제 PostgreSQL 조회·export 방식은 백엔드 Entity/DDL과
결과 제공 책임이 확정된 뒤 연결한다.

## 다음 연결 조건

- Kafka 최종 문서를 받으면 제안 스키마와 필드별 diff를 만든 뒤 producer/consumer fixture를 고정한다.
- 확정 Entity/DDL과 writer 책임을 받으면 `(run_session_id, input_revision/fingerprint)` 멱등 규칙을 실제
  PostgreSQL 트랜잭션에 연결한다.
- weekly 결과의 서비스 전달 방식(DB 조회, 별도 적재 잡, Kafka 결과 이벤트)을 합의한 뒤 Spark 실행 입력을 연결한다.
- 운영 원본 삭제·보관 정책을 받으면 HDFS object와 manifest의 tombstone/삭제 잡을 설계한다.

Redis는 서비스에서 사용한다는 사실만 전제로 하며 데이터·AI 코드에서 키, TTL, 캐시 정책을 만들지 않는다.

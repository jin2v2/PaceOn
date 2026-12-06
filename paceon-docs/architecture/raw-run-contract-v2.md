# 실제 청크 기반 러닝 데이터 계약 v2 제안

> 2026-09-16 갱신: HTTP 부분은 최종 PaceOn API v1.0에 맞춰 구현했다. 아래의 1차 Swagger 비교는
> 변경 이력을 설명하기 위한 기록이다. Kafka v2 부분은 최종 API가 별도 Kafka 문서를 참조하므로 여전히 팀 합의 대상이다.
> 최신 구현·미확정 항목은 [최종 API 데이터·AI 정합화](final-api-data-alignment-2026-09-16.md)를 기준으로 본다.

작성일: 2026-09-15
상태: 데이터·AI 구현 기준안, 백엔드·모바일 합의 전
근거: 1차 Swagger, 사용자 제공 ERD, `RUN_METRICS_BATCH schemaVersion=2` 실제·더미 청크

## 러닝 중 30초 업로드 제안과의 관계

2026-09-15 수정안 0.2 `watch-30s-chunk-backend-spec-2026-09-15.md`는 **백엔드·모바일 협의용 제안**이다.
폰이 러닝 중 첫 샘플 저장 뒤 약 30초마다 미전송 샘플을 묶어 보내고, 종료 때 잔여분을 즉시 보내는 방식이다.
30초는 업로드 시도 주기이며 센서 측정 주기나 청크당 샘플 수가 아니다. 빈 구간은 보내지 않고, 60개를 넘는
연속 샘플은 여러 배치로 나누며, 지연 샘플은 새 불변 배치에 원래 `seq`로 보낸다는 제안이다.

현재 데이터 코드는 배치 크기와 도착 시각에 의존하지 않는다. `batchId`/`chunk_id`가 같은 본문을 재전송하면
멱등으로 처리하고, 다른 배치가 늦게 도착하거나 종료 이벤트가 먼저 도착해도 sequence 완결성을 다시 판정한다.
모델 앞의 배치 해제 어댑터는 동일 sequence의 같은 값을 한 번만 남긴다. 이 특성은 30초 업로드 방식에도 적용된다.

다음 전송 계약 차이는 합의 전까지 확정하지 않는다.

| 항목 | 1차 Swagger·현 데이터 v2 제안 | 30초 업로드 수정안 0.2 |
|---|---|---|
| HTTP 본문 | `/api/v2/runs/{run_id}/chunks`의 snake_case `messages` | 원래 camelCase `RUN_METRICS_BATCH` JSON을 그대로 전송 |
| HTTP 경로 | `/chunks`, `/end` | `PUT /api/v1/runs/{clientRunId}/batches/{batchId}`, `/stream-end` 제안 |
| Kafka/HDFS 본문 | 서비스 snake_case `run.raw`로 정규화해 저장 | 원본 v2 배치 또는 불변 원본 참조 전달·원문 보존 제안 |
| 배치 ID | 현재 fixture에서는 워치 `batchId`를 `chunk_id`로 사용 | 폰이 다시 묶으면 새 폰→서버 `batchId` 생성, 재시도 때 유지 |
| 크기 제한 | 현 변환기는 가변 개수를 허용 | 폰 배치당 1~60개 제안; 기존 v2 파서 상한을 근거로 함 |

원본 v2의 변수명·중첩 구조·값·단위·ISO 측정 시각은 폰 저장소와 원본 보관 경계에서 유지해야 한다.
현 HDFS `RawRunLake`는 **정규화한 Kafka 이벤트**를 저장하므로 원본 JSON 바이트 보존을 구현했다고 주장할 수 없다.
백엔드·모바일이 HTTP 원문 v2 방식을 채택하면, 인증·원본 영속 저장·outbox는 백엔드가 소유하고 데이터 쪽은
Kafka에 원문/원본 참조 중 무엇을 받을지와 HDFS 원본 보관 방식을 별도 버전 계약으로 확정한다. 현재 앱이 생산하는
다른 observation.v1 구조를 이름만 바꿔 실측 v2로 취급하지 않는다.

## 목적과 소유권

이 문서는 앱 HTTP API를 구현하지 않는다. 데이터팀은 Kafka 이벤트의 소비 가능성과 HDFS·모델 경계를 정의하고,
백엔드는 인증·소유권 확인·`run_chunks`/outbox 원자 커밋·Kafka 발행을 소유한다. 모바일은 수신 성공 receipt 뒤에만
로컬 청크를 정리한다. PostgreSQL Entity/DDL과 Redis는 백엔드 소유이며 이 계약에서 테이블이나 캐시 키를 추가하지 않는다.

첫 Swagger는 `/api/v2/runs/{run_id}/chunks`에서 `messages`와 `phone_events`를 받고, `/end`에서
`ended_at`, `last_sequence`를 받는다. 실제 청크에는 `totalSampleCount`와 `location`도 있으므로 아래 두 필드를
Swagger 최종본에 추가 요청한다.

- `WatchMessage.location`: 위도·경도·고도·방위·수평/수직 정확도·측정 시각
- `RunEndRequest.total_sample_count`: `last_sequence`와 함께 원본 완결성 판정에 사용

## 모바일 저장 형식과 HTTP/Kafka 형식

실제 모바일 파일은 `clientRunId`, `batchId`, `sequenceStart/End`, `samples[].seq/capturedAt`의 camelCase와
ISO date-time을 사용한다. 서비스 경계는 Swagger의 snake_case와 epoch ms를 사용한다.

| 모바일 v2 | HTTP/Kafka v2 | 용도 |
|---|---|---|
| `clientRunId` | URL `run_id` | 워치 session과 같은 UUID |
| `batchId` | `chunk_id` | `(run_id, chunk_id)` 멱등 키 |
| `sequenceStart/End` | `seq_from/to` | 청크 범위 |
| `samples[].seq` | `messages[].sequence` | 러닝 내 순서 |
| `capturedAt` | `sent_at_ms` | 메시지 대표 시각 |
| `sampledAt/calculatedAt` | `sampled_at_ms/calculated_at_ms` | 각 센서의 실제 관측 시각 |

변환 함수는 `data/pipeline-common/paceon_contracts/raw_run.py`에 있다. 값과 측정 시각은 유지하고 이름과 시간 표현만
명시적으로 바꾼다. `phone_events`는 ERD 행으로 백엔드가 저장하며 `run.raw`에는 넣지 않는다.

## Kafka 이벤트

모든 이벤트 전달은 at-least-once다. key는 UTF-8 `run_id`, payload의 `run_id`와 같아야 한다. 같은 러닝의 이벤트가
같은 파티션에 가도록 한다. `event_id`는 outbox 행에서 생성한 UUID v4이고 재전송할 때 유지한다.

| 토픽 | 생산자 | 소비자 | 필수 목적 |
|---|---|---|---|
| `run.raw` | 백엔드 outbox relay | 데이터 HDFS sink | 수락한 센서 원문 청크 보관 |
| `run.ended` | 백엔드 종료 원장/outbox | 분석 작업 등록자 | 예상 마지막 sequence와 총 샘플 수 전달 |
| `run.reprocess` | 백엔드 또는 운영 배치 | 분석 작업 등록자 | RPE·늦은 청크·알고리즘 변경 재분석 |
| `run.report.ready` | 결과 DB 커밋의 outbox | 알림·집계 | DB에 조회 가능한 결과가 커밋됐음을 알림 |

기계 스키마는 `contracts/schemas/kafka/*/v2`에 둔다. `user_id`는 ERD `users.id`와 같은 양의 정수다.
이전 문자열 `user_id`와 `last_sequence`가 없는 이벤트는 v1 개발 fixture로만 취급한다.

## HDFS 커밋과 재시도

`RawRunLake`는 청크 본문을 `objects/{run_id}` 아래에 create-if-absent로 게시하고, readback SHA-256을 확인한 다음
`commits/{run_id}/{chunk_id}.json` manifest를 게시한다. Kafka offset은 manifest가 읽히는 시점 이후에만 커밋한다.

동일 `(run_id, chunk_id)`와 같은 본문은 `duplicate`, 다른 본문은 `RawRunConflict`다. 프로세스가 object 저장 직후
종료돼도 manifest가 없으면 snapshot에 보이지 않으며 Kafka 재전송으로 커밋을 완성한다.

`run.ended`가 먼저 오면 다음 조건을 확인한다.

1. 고유 sequence 수가 `total_sample_count`와 같다.
2. 최댓값이 `last_sequence`와 같다.
3. `last_sequence - total_sample_count + 1`부터 마지막까지 빈 구간이 없다.
4. 같은 sequence의 본문이 서로 다르지 않다.

누락이면 `WAITING_RAW`와 누락 범위를 반환한다. 불일치는 `SEQUENCE_MISMATCH`, 모두 충족하면 `READY`다.

## 모델과 DB 경계

HDFS에서 읽은 여러 청크는 `running_model.adapter_run_raw.unpack_run_raw_batches`가 sequence 기준 단일 흐름으로 푼다.
청크 순서가 바뀌거나 동일 청크가 재전송돼도 결과 순서는 같고, 동일 sequence의 값 충돌·누락·다른 러닝 혼입은 모델
호출 전에 차단한다. 이후 `adapt_run_raw_batches`가 서비스의 snake_case를 기존 모델 camelCase로 변환해 `RunRecord`를
만든다. 현재 모델이 좌표를 사용하지 않더라도 location은 HDFS 원본에서 유지한다.

전체 모델에는 현재 러너 상태, 러닝 종류, 처방, RPE가 추가로 필요하다. 이 문맥이 없으면 `WAITING_CONTEXT`, 입력 품질로
일부 분석이 불가능하면 `PARTIAL`로 유지한다. `COMPLETED`만 `run_results` 저장 DTO로 변환할 수 있다. 심박 원본이 없거나
품질이 낮은 경우 모델은 심박 기반 값과 상태 갱신을 수행한 것처럼 만들지 않고 `data_notes`에 사유를 남긴다.

`project_run_result`가 만드는 필드는 현재 ERD의 다음 열에 한정한다.

`run_session_id`, `distance_m`, `elapsed_s`, `duration_s`, `avg_pace_sec_per_km`, `avg_hr_bpm`,
`report_json`, `processed_at`

이 함수는 DB 연결을 갖지 않는다. 실제 upsert, 트랜잭션, `run.report.ready` outbox는 확정 Entity/DDL과 저장 책임 합의 뒤에
백엔드가 연결한다.

## Spark 주간 결과

주간 집계 입력은 READY인 `run_sessions + run_results` projection이다. 동일 `run_session_id`가 재처리 결과로 여러 번
주어지면 최신 `processed_at` 한 건만 사용한다. 주 경계는 `Asia/Seoul` 월요일 00:00이며, 평균 페이스는 회차별 평균을
다시 평균내지 않고 `총 duration_s / 총 distance_km`로 계산한다.

## 백엔드·모바일에 요청할 확정 항목

1. Swagger `WatchMessage.location`과 `/end.total_sample_count` 추가
2. `/chunks` 성공 receipt가 DB 영구 수신을 뜻한다는 문구와 `seq_from/to` 반환 여부
3. 백엔드가 인증 사용자 정수 ID를 Kafka `user_id`에 넣는 규칙
4. outbox의 `event_id`, UTC `received_at`, key=`run_id` 재전송 불변 규칙
5. HDFS 적재 뒤 `run_sessions.raw_uri`와 `run_chunks.archived_at`을 갱신할 콜백/이벤트/배치 방식
6. Java 워커가 Python을 호출한다면 원본 분석 내부 API와 runner state·처방 문맥 DTO
7. `run_results` 실제 Entity/DDL, 분석 결과 upsert 주체와 `run.report.ready` 발행 트랜잭션
8. 심박 동의 철회·탈퇴 시 Kafka/HDFS 원본과 manifest 삭제 범위 및 보관 기간
9. 30초 업로드 수정안 채택 여부, HTTP 본문·경로의 1차 Swagger와 차이, 폰 재배치 `batchId` 생성·재시도 규칙
10. 실측 v2 원문 저장 주체·보관 위치와 Kafka에 원문/정규화 이벤트/불변 참조 중 무엇을 보낼지
11. 1~60개 제한, 늦은 샘플·다른 배치의 동일 sequence 처리, 종료 통지 재시도/변경 충돌 규칙

이 항목이 확정될 때까지 데이터 코드는 fixture와 포트로 검증하고 운영 PostgreSQL·Redis에는 쓰지 않는다.

실제 Java 워커→Python 전체 모델 호출, 저장 포트, 재전달 검증과 DB/API 연결 조건은
[실측 청크 분석·저장 연결안](raw-model-persistence-handoff.md)에 정리했다.

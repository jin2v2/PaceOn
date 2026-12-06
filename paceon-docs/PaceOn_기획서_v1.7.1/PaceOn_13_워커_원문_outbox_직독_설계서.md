# PaceOn 사후 처리 워커 원문 읽기 — 수신 outbox 직독 설계

> 작성: 2026-09-13. 저장 설계 v0.3 §2.2·§3·§7·§9, 수신 계약(ingestion-contract) 2~5항, 모델 통합 계약 41~45항을 바탕으로 한다.
> 상태: **제안.** 저장 설계 v0.3의 "원문 시계열은 RDB 밖" 규칙 개정이 필요하다(§6).
> 관련: [PaceOn_12_러닝_종료후_흐름_기획서.md](PaceOn_12_러닝_종료후_흐름_기획서.md) 6~7장.

---

## 1. 결론

- 사후 처리 워커는 러닝 원문을 **레이크 Parquet(`runs.raw_uri`)가 아니라 수신 트랜잭션이 저장한 receipt/outbox 테이블(`run_chunks`)에서 직접 읽는다.** 레이크는 아카이브·장기 재처리·분석용으로 남는다.
- 이렇게 하면 종료 후 리포트까지 체감 지연이 **3~10초**로 묶인다. 레이크 적재를 기다리면 싱크 배치 주기에 따라 30초~수 분이다.
- receipt 테이블은 수신 계약이 이미 요구하는 것(멱등·409 판정에 본문 해시 영구 저장 필요)이라 **어차피 만들어야 한다.** 이 제안은 그 테이블에 원문 body 컬럼 하나를 추가하는 것이다. 모델 팀의 21개 테이블(`sql/schema.sql`)은 건드리지 않는다.
- 스키마를 전혀 바꾸지 않는 대안(Redis 버퍼, Kafka 직접 소비, S3 스테이징)은 §5에 비교했다. 모두 복잡성을 다른 곳으로 옮기는 구조라 권하지 않는다.

---

## 2. 문제

### 2.1 현행 설계

```
폰 → POST /runs/{id}/chunks → API: receipt/outbox + phone_events 저장, ACK
                              → outbox 릴레이 → Kafka run.raw
                              → 데이터팀 싱크 → 레이크 Parquet 커밋 → manifest
                              → runs.raw_uri 갱신
폰 → POST /runs/{id}/end     → Kafka run.ended
워커: run.ended 소비 → runs.raw_uri 로 원문 읽기 → 계산 → B·C층 → run.report.ready
```

- 수신 계약 4항: "ENDING이 먼저 도착해도 **raw_uri 가용 전에는 워커가 대기/재시도**한다."
- 저장 설계 §6 워커 입력: "원문 경로 = `runs.raw_uri`". §7-5: "**원문 시계열은 RDB 밖.** `runs.raw_uri`만 RDB에."
- 레이크 레이아웃(§3)은 `dt=러닝 시작일/run_id=…` 파티션의 Parquet이고, 싱크는 "지속 실행. 구현 방식은 별도 선택"(빅데이터 설계 §운영)이다.

### 2.2 무엇이 문제인가

- Parquet 커밋은 배치 성격이다. 싱크 구현에 따라 지연이 수십 초에서 수 분이다. 워커가 이걸 기다리면 결과 화면의 "분석 중 → 채움" UX가 싱크 주기에 묶인다.
- 정작 원문은 **ACK 시점에 이미 RDB 안에 있다.** 수신 계약 2항이 "raw payload를 수정하지 않고 receipt/outbox와 폰 이벤트를 같은 트랜잭션에 저장한 뒤 ACK"하도록 정했기 때문이다. 워커가 그것을 읽지 않는 것이 유일한 병목이다.
- 모델 계산 자체는 실측 20~65 ms(30~60분 러닝, 1~4 Hz)로 병목이 아니다.

---

## 3. 설계

### 3.1 `run_chunks` — receipt이자 outbox이자 워커 입력

백엔드 소유 운영 테이블. `sql/schema.sql`(모델 팀 소유)에는 넣지 않고 백엔드 마이그레이션으로 관리한다.

```sql
create table run_chunks (
  run_id        uuid        not null references runs(run_id),
  chunk_id      text        not null,
  seq_from      integer     not null,
  seq_to        integer     not null,
  body          bytea,                          -- run.raw 페이로드 원문 gzip. 아카이브 후 NULL 가능
  body_hash     text        not null,           -- 멱등·충돌(409) 판정. body가 NULL이 되어도 유지
  received_at   timestamptz not null default now(),
  relayed_at    timestamptz,                    -- Kafka run.raw 발행 완료
  archived_at   timestamptz,                    -- 레이크 Parquet 커밋 확인
  primary key (run_id, chunk_id)
);
create index on run_chunks (run_id, seq_from);
create index on run_chunks (relayed_at) where relayed_at is null;    -- outbox 폴러
create index on run_chunks (archived_at) where body is not null;     -- 정리 배치
```

- `body`는 `run.raw` 페이로드 `{run_id, user_id, chunk_id, seq_from, seq_to, messages[], received_at}`를 그대로 gzip. 30분 러닝 JSON 약 0.55 MB → 압축 후 60~80 KB(저장 설계 §1.2 Parquet 압축률과 같은 수준).
- 한 테이블이 세 역할을 한다. (a) 멱등 receipt: `(run_id, chunk_id)` + `body_hash`. (b) Kafka 릴레이 outbox: `relayed_at is null`. (c) 워커 원문 소스: `body`.
- `phone_events`는 기존대로 같은 트랜잭션에 별도 A층 행으로 저장(모델 통합 계약 41항).
- 타임아웃 기준 `last_chunk_received_at`(모델 통합 계약 45항)은 `runs`에 두거나, schema.sql을 건드리지 않으려면 백엔드 운영 테이블 `run_ingest_state(run_id, last_chunk_received_at, ended_emitted_at)`로 분리한다.

### 3.2 API 수신 트랜잭션

```
BEGIN
  인증·소유권·형식 검사 (수신 계약 3항: 품질 계산은 하지 않음)
  run_chunks INSERT
    - 동일 (run_id, chunk_id) + 동일 body_hash → 기존 receipt 반환 (멱등)
    - 동일 키 + 다른 body_hash → ROLLBACK, 409
  phone_events INSERT
  last_chunk_received_at 갱신 (중복 재전송은 갱신하지 않음)
  messages 에 첫 ACTIVE 이후 ENDING 포함이면:
    runs.ended_at·ended_reason=phone_ended 채움, run.ended outbox 행
COMMIT → receipt ACK
```

- `run.raw` 발행은 outbox 폴러가 `relayed_at is null` 행을 읽어 비동기로 한다. Kafka 장애가 ACK나 워커를 막지 않는다.
- ACK가 곧 "워커가 읽을 수 있다"를 뜻한다. 폰은 ACK 후에 `POST /runs/{id}/end`를 호출한다.

### 3.3 워커 읽기 순서

```
run.ended 또는 run.reprocess 수신
  1. SELECT seq_from, seq_to, body
       FROM run_chunks
      WHERE run_id = ? ORDER BY seq_from
  2. 모든 행에 body가 있으면
       gunzip → messages 이어붙임 → adapt_watch_stream(messages, meta, phone_events)
       (어댑터가 sequence 정렬·중복 드롭을 수행하므로 chunk 경계 중복은 무해)
  3. 일부 body가 NULL(아카이브 후 정리됨)이면
       runs.raw_uri 로 레이크 Parquet 읽기 (fallback). raw_json 컬럼에서 원문 복원
  4. seq 공백이 있으면
       5초 간격 3회 재조회 후 그대로 진행. 어댑터가 transport_quality_low 평가
  5. ENDING 없이 run.ended(reason=timeout)이면
       그대로 진행. session_truncated 는 어댑터가 부여
  6. 계산 → B·C층 upsert + run.report.ready outbox → 발행
```

- `rpe_arrived`·`late_chunk` 재처리는 대부분 보존 기간 안이므로 `run_chunks`에서 읽는다. `algo_change` 전체 재생처럼 오래된 러닝은 3번 경로로 레이크에서 읽는다.
- 워커는 클라이언트가 보낸 경로를 읽지 않는다(수신 계약 4항 유지). `run_chunks`와 `runs.raw_uri`는 모두 서버가 쓴 값이다.

### 3.4 보존·정리

| 단계 | 조건 | 동작 |
|---|---|---|
| 릴레이 | `relayed_at is null` | 폴러가 Kafka `run.raw` 발행 후 `relayed_at` 세팅 |
| 아카이브 확인 | 레이크 싱크가 Parquet 커밋·manifest 기록 | 콜백 또는 배치가 `runs.raw_uri`, `run_chunks.archived_at` 세팅 |
| body 정리 | `archived_at` + 보존 기간 경과 | `body = NULL`. `body_hash`·메타는 유지 |
| 삭제·철회 | 사용자 삭제, 기록 삭제, 심박 동의 철회 | tombstone 확인 후 `run_chunks` 행도 삭제 범위에 포함(수신 계약 8항). 심박 철회는 RDB에서는 body 전체 삭제로 처리하고, 심박 컬럼 단독 널링은 레이크에서만 수행 |

보존 기간 초안 **7일**. RPE 재처리는 대부분 수 분 안에 오므로 24시간까지 줄일 수 있다. 개인정보 보관 기간 표(통합기획서 §11.2)에 항목을 추가해야 한다.

용량 (러닝 1회 약 70 KB):

| 러닝/일 | 보존 7일 | 보존 24시간 |
|---|---|---|
| 1만 | 약 5 GB | 약 0.7 GB |
| 10만 | 약 50 GB | 약 7 GB |

`received_at` 월 파티션 권장.

### 3.5 시퀀스

```mermaid
sequenceDiagram
    participant P as 폰
    participant API as api-app
    participant DB as PostgreSQL
    participant K as Kafka
    participant WK as 사후 처리 워커
    participant L as 레이크

    P->>API: POST /runs/{id}/chunks (마지막 묶음, ENDING 포함)
    API->>DB: run_chunks + phone_events + outbox — 한 트랜잭션
    API-->>P: receipt ACK
    P->>API: POST /runs/{id}/end
    API->>K: run.ended
    K->>WK: run.ended
    WK->>DB: SELECT body FROM run_chunks WHERE run_id ORDER BY seq_from
    WK->>WK: gunzip → adapt_watch_stream → process_run_full (20~65 ms)
    WK->>DB: B·C층 upsert + run.report.ready outbox
    WK->>K: run.report.ready
    Note over API,L: outbox 릴레이 → run.raw → Parquet 커밋 → raw_uri·archived_at 갱신 (비동기, UX 지연과 무관)
    Note over DB: 보존 기간 후 body=NULL. 이후 재처리는 raw_uri(레이크)
```

---

## 4. 워커 실행 형태

저장 설계 §9-1은 (a) `worker-app`에서 Kotlin 포팅, (b) 데이터팀 Python 서비스 중 (a)를 권장했다. 그러나 Python 패키지(`data/running-model`)가 이미 완성·검증(134 테스트)되어 있고 포팅 비용이 크다.

**제안: 1단계는 Python 상주 컨슈머.**
- `data/running-model` 위에 얇은 소비자(Kafka 컨슈머 + psycopg)를 얹어 `run.ended`/`run.reprocess`를 소비하고 B·C층을 쓴다. 계산 로직이 두 언어로 갈리지 않고, 프로세스 기동형이 아니라 콜드 스타트(0.2~0.5초)도 없다.
- `worker-app`(Spring)은 타임아웃 감시자, outbox 릴레이, `run.report.ready` 소비 → 푸시 발송을 맡는다.
- 소비 그룹은 `run_id` 키 파티션 기준으로 수평 확장한다. 같은 러닝의 `run.ended`와 `run.reprocess`가 다른 인스턴스에 가도 B·C층 upsert가 `(run_id, algo_version)` 멱등이고 current 교체는 CAS(모델 통합 계약 53항)라 안전하다.
- Kotlin 포팅은 운영 안정화 후 별도 결정한다. 그때도 `run_chunks` 읽기 경로는 그대로다.

---

## 5. 대안 비교 — RDB 스키마를 바꾸지 않으려면

| 방법 | 원리 | 장점 | 단점 |
|---|---|---|---|
| **run_chunks.body (채택)** | receipt 테이블에 gzip body 컬럼. 워커가 직독 | 트랜잭션 안. ACK = 읽기 가능 보장. 구현 단순. receipt 테이블은 어차피 필수 | 저장 설계 §7-5 문장 개정. RDB 단기 용량(§3.4) |
| Redis 버퍼 | API가 DB 커밋 후 chunk를 Redis 리스트(run_id 키, TTL 1~2시간)에도 씀. 워커는 Redis 먼저, 없으면 레이크 | 서버 A에 Redis가 이미 있음. 용량 작음(시간당 약 400 러닝 × 70 KB) | 트랜잭션 밖 두 번째 쓰기라 누락 가능. 누락 시 레이크 대기로 퇴행. TTL 지난 재처리는 레이크 |
| Kafka `run.raw` 직접 소비 | 워커가 `run.raw`도 구독해 메모리에 모아두고 `run.ended`에 처리. 두 토픽을 run_id로 co-partition | 저장소 추가 없음 | 워커 재시작 시 버퍼 유실, 복구는 토픽 재생. 파티션 수 고정. 상태 관리 복잡 |
| S3 per-chunk 스테이징 | API가 chunk JSON을 객체 저장소에 바로 쓰고 `runs.raw_uri`에 접두 경로. 데이터팀이 나중에 Parquet 압축 | RDB 무변경. raw_uri 의미 유지 | 요청마다 S3 쓰기 50~100 ms 추가. 레이크 레이아웃 계약 변경. DB 대신 다른 팀 계약을 바꿈 |

정말 스키마를 못 바꾸는 상황이면 Redis 버퍼가 차선이다. 단, 레이크 fallback을 반드시 두고 Redis 누락률을 관측해야 한다.

---

## 6. 기존 문서 개정 항목

| 문서 | 위치 | 현재 | 개정 |
|---|---|---|---|
| 저장 설계 v0.3 | §7-5 | "원문 시계열은 RDB 밖. `runs.raw_uri`만 RDB에" | "장기 보관은 레이크. RDB `run_chunks.body`는 아카이브 확인 후 보존 기간까지의 **단기 버퍼**" |
| 저장 설계 v0.3 | §6 워커 입력 | `runs.raw_uri` | `run_chunks`(1차) → `runs.raw_uri`(fallback) |
| 저장 설계 v0.3 | §9-3 chunk 멱등 키 | 미확정 | `(run_id, chunk_id)` + `body_hash` (모델 통합 계약 43항과 일치) |
| 저장 설계 v0.3 | §9-1 워커 소유 | (a) Kotlin 포팅 권장 | 1단계 Python 상주 컨슈머, 포팅은 후속 결정 (§4) |
| 수신 계약 | 4항 | "raw_uri 가용 전에는 워커가 대기/재시도" | "`run_chunks`에 body가 있으면 대기 없이 처리. raw_uri는 아카이브·장기 재처리용" |
| 수신 계약 | 8항 | receipt/원문 hash 삭제 범위 포함 | `run_chunks.body` 명시 |
| 통합기획서 | §11.2 보관 기간 표 | 항목 없음 | "원문 chunk RDB 버퍼: 아카이브 확인 후 7일(초안)" 추가 |
| 빅데이터 기획서 | 시스템 플로우 | API → run.raw → 레이크 → 워커 | 워커 입력 화살표를 run_chunks로. 레이크는 아카이브 |
| 미결사항 09 | 워커·timeout 담당 | 미결 | 본 문서 §4 제안으로 갱신 |

---

## 7. 팀별 할 일

### 백엔드
- [ ] `run_chunks` 마이그레이션, 필요 시 `run_ingest_state` (§3.1)
- [ ] `/runs/{id}/chunks` 수신 트랜잭션 (§3.2): 멱등·409, phone_events, ENDING 감지 → run.ended outbox
- [ ] outbox 릴레이 폴러: `run.raw`, `run.ended`, `run.report.ready`
- [ ] 타임아웃 감시자: `last_chunk_received_at` + 10분, 단일 실행 보장
- [ ] `run_chunks.body` 정리 배치, 삭제·철회 tombstone 반영
- [ ] `run.report.ready` 소비 → 푸시 발송

### 데이터·모델
- [ ] Python 상주 컨슈머 (§4): `run_chunks` 직독 → 레이크 fallback → B·C층 upsert → `run.report.ready` outbox
- [ ] 레이크 싱크: `run.raw` → Parquet 커밋 → `runs.raw_uri`·`run_chunks.archived_at` 갱신 콜백/배치
- [ ] 저장 설계 v0.3 → v0.4 개정 (§6)
- [ ] chunk 경계 중복·4 Hz 실기기 스트림으로 어댑터 검증

### 폰 엔진
- [ ] 마지막 chunk ACK 이후에 `POST /runs/{id}/end` 호출
- [ ] 러닝 중 주기 업로드로 종료 시 잔여 chunk 최소화

### 기획
- [ ] `run_chunks.body` 보존 기간 확정 (초안 7일), 개인정보 보관 기간 표 반영
- [ ] 결과 화면 "지연" 전환 시간 확정 (기획서 12 참조)

---

## 8. 미결

| 항목 | 담당 |
|---|---|
| 저장 설계 §7-5 개정 승인 | 데이터·백엔드 |
| 워커 실행 형태 (Python 상주 vs Kotlin 포팅) 확정 | 백엔드·데이터 |
| `last_chunk_received_at` 위치 (`runs` vs 운영 테이블) | 백엔드·데이터 |
| 보존 기간 (7일 vs 24시간) | 기획·백엔드 |
| 레이크 싱크 → `archived_at` 갱신 방식 (콜백 vs 배치) | 데이터 |

---

## 9. 참고

- 저장 설계 v0.3: `data/running-model/docs/running_data_storage_design_v0.3.md` §1.2, §2.2, §3, §4, §6, §7, §9
- DDL: `data/running-model/sql/schema.sql`
- 수신 계약: `contracts/ingestion-contract.md` 2~5·8항
- 모델 통합 계약: `contracts/model-integration-contract.md` 41·43·45·53·67항
- 빅데이터 기획서: [PaceOn_05_빅데이터_분산처리_기획서.md](PaceOn_05_빅데이터_분산처리_기획서.md)
- 어댑터: `data/running-model/src/running_model/adapter_watch.py` (`adapt_watch_stream`: sequence 정렬·중복 드롭)
- 워커 오케스트레이터: `data/running-model/src/running_model/pipeline.py` (`process_run_full`, `report_ready_payload`)

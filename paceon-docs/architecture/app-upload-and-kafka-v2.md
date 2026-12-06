# 앱 결과 업로드와 Kafka 계약 v2

2026-09-13 · 앱 코드 기준으로 구현한 연결안. HTTP 서버·앱 업로더는 아직 연결하지 않았다.

백엔드 적용 기준은 [BACKEND_Convention.md](../conventions/BACKEND_Convention.md)다.
HTTP prefix·모듈 의존·클래스 명명은 이 규약을 따르며 공통 응답/오류 형식과 트랜잭션 정책은 미확정으로 둔다.
Kafka v2는 로컬 파이프라인에서 검증한 계약안이며 백엔드가 이미 채택한 계약이라는 뜻은 아니다.

## 1. 기준으로 확인한 앱

GitLab `fix/S15P21B210-53-running-result-startup`의 **8d44a2ee3d760e8cee9e8ac8d637dfd919c93664**를 읽었다.
최초 확인 시 별도 읽기용 사본을 사용했다. 이후 이 앱 변경이 `develop`의
`7962ab1a73d7d58b6e232a3f4abd6e1051fc8754`에 병합됐으며 업로드 검토는 이 최신 기준선에서 진행한다.

| 확인한 코드 | 확인된 동작 |
|---|---|
| [WearRunRepository.kt:57](https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210/-/blob/8d44a2ee3d760e8cee9e8ac8d637dfd919c93664/apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/WearRunRepository.kt#L57) | Room에 저장한 러닝 결과를 `toRunResult()`로 반환 |
| [wear_sync_service.dart:103](https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210/-/blob/8d44a2ee3d760e8cee9e8ac8d637dfd919c93664/apps/mobile/lib/services/wear_sync_service.dart#L103) | 종료 결과를 최대 10초 기다린 뒤 저장 결과 반환. 반환값이 중간 결과일 수도 있음 |
| [app.dart:86](https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210/-/blob/8d44a2ee3d760e8cee9e8ac8d637dfd919c93664/apps/mobile/lib/app.dart#L86) | `sessionId`는 밀리초 시각과 로컬 번호를 붙인 문자열. UUID가 아님 |
| [ExerciseSessionService.kt:247](https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210/-/blob/8d44a2ee3d760e8cee9e8ac8d637dfd919c93664/apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/ExerciseSessionService.kt#L247) | 워치에서 Health Services 통계 및 보완 계산으로 평균값 생성 |

즉, 현재 확인한 경로는 **워치 요약 생성 → 폰 Room 저장 → 화면 표시**다.
해당 결과를 백엔드로 보내는 HTTP 업로더는 확인되지 않았다. 아래 샘플은 실제 사용자 기록이 아니라
이 코드의 필드·타입에 맞춘 합성 값이다. 센서 정확도·결측 품질을 검증한 것은 아니다.

## 2. 폰 → 백엔드 업로드

제안 경로: `POST /api/v1/runs/{session_uuid}/app-result`.
규약의 `/api/v1` prefix를 적용했다. 나머지 자원 경로는 백엔드 검토안이며 실제 API 구현은 아직 없다.
HTTP API v1과 Kafka 메시지 계약 v2는 서로 다른 버전이다.
요청 JSON의 기준은 **화면용 RunResult가 아니라 네이티브 `toRunResult()`**다.

```json
{
  "sessionId": "1789254000000-201",
  "sequence": 43,
  "measuredAtEpochMs": 1789255800000,
  "distanceMeters": 3020.0,
  "averageHeartRateBpm": 147.8,
  "averageSpeedMetersPerSecond": 2.65,
  "averagePaceMillisPerKilometer": 378000.0,
  "activeDurationSeconds": 1122,
  "isFinal": true
}
```

| 필드 | 전달 규칙 |
|---|---|
| `sessionId` | 앱의 원래 문자열을 보존. 백엔드 UUID로 강제 파싱하지 않음 |
| `sequence` | 워치 메시지 순번인 JSON 정수. Kafka revision과 별개 |
| `measuredAtEpochMs` | 워치가 메시지를 발행한 시각(ms). 운동 종료 시각이나 센서 측정 시각으로 단정하지 않음 |
| `distanceMeters` | 미터 단위 실수 보존. DB 정수 변환 전 단계 |
| `averageHeartRateBpm` | 평균 심박 실수 또는 null. 마지막 순간 심박으로 대체하지 않음 |
| `averageSpeedMetersPerSecond` | 평균 m/s 실수 또는 null |
| `averagePaceMillisPerKilometer` | 평균 ms/km 실수 또는 null. 초/km로 바꿀 때만 1,000으로 나눔 |
| `activeDurationSeconds` | Health Services 활동 시간(초). ERD `moving_time_s`와 같다고 가정하지 않음 |
| `isFinal` | 반드시 true. false면 업로드 대기·재조회, timeout을 종료 확정으로 처리하지 않음 |

평균 3개는 값이 없어도 키를 유지하고 null을 보낸다. 임의 필드, NaN/Infinity, 음수 거리,
소수 형태의 순번·시간, 0 이하 평균 심박은 현재 검증에서 거부한다. 운영 범위 제한은 추가 합의 대상이다.

폰 담당 변경점: `WearStoredRunResult`가 현재 버리는 `sequence`, `measuredAtEpochMs`를 보존하는
업로드 DTO/매핑을 추가하고, `isFinal` 검사 후 인증된 API로 전송한다. 화면의 거리·타이머·순간 심박
fallback은 업로드에 사용하지 않는다. 성공 전에는 로컬 업로드 대기 상태를 유지한다.
이번 작업은 해당 앱 브랜치 코드를 직접 변경하지 않았다.

## 3. 백엔드가 보완할 정보와 재전송 처리

백엔드는 로그인 사용자와 경로의 `session_uuid`에 대한 소유권을 확인하고, 저장된 세션에서
`id(BIGINT)`, `user_id(INTEGER)`, `run_type`, 실제 상태와 시작·종료 시각을 가져온다.
사용자 ID나 DB 내부 ID를 폰 요청에서 신뢰하지 않는다.

러닝 시작/등록 단계에서 `(인증 사용자, 앱 sessionId)`와 `(session_uuid, 내부 id)`를 연결하고
폰에 UUID를 반환하는 경로가 필요하다. 오프라인 시작은 재접속 후 같은 앱 ID로 등록을 재시도한다.
**이 매핑의 영속 저장 위치·유일성 규칙과 등록 API는 아직 구현/합의되지 않았다.**
소유권을 확인한 서버 바인딩을 아래 변환기에 넣어야 하며, 변환기 자체가 인증/DB 조회를 수행하지는 않는다.

백엔드 수신 처리 제안(미구현·합의 대상):

1. 업로드 형식·최종 여부·세션 매핑 검증.
2. `(내부 러닝 ID, sequence)`와 정규화 JSON 본문 hash를 영속 기록.
3. 같은 순번·같은 본문은 기존 접수 결과 반환. 같은 순번·다른 본문은 충돌로 구분.
4. 이미 접수된 최종 순번보다 작은 새 순번은 오래된 요청으로 구분. 더 큰 최종 순번만 새 revision으로 접수하는 안을 검토.
5. 세션별 증가 revision과 event_id, emitted_at을 최초 접수 시 한 번 만들고 이벤트 본문을 영속 보관.
6. 성공 접수한 데이터의 발행 실패를 복구할 영속 보관 방식을 정함. 접수와 발행 대기 이벤트를
   같은 DB 트랜잭션에 넣는 outbox는 후보이며 규약상 확정된 구현은 아님.
   현재 데이터 소비자는 같은 revision의 같은 본문을 중복으로 처리하므로 발행 재시도는 같은 이벤트를 보냄.
   서버 재시작마다 UUID/revision을 새로 만들지 않음.

위 순번 규칙은 워치가 같은 세션에서 재시작해 sequence를 초기화하지 않는다는 합의가 필요하다.
초기화가 가능하면 producer epoch 등 식별자를 앱 계약에 추가하기 전까지 같은 세션 재개를 확정하지 않는다.
별도 수동 정정은 백엔드가 검증해 revision을 올리는 경로로 구분한다.

**공통 응답 JSON, 오류 코드와 상황별 HTTP 상태 코드는 Auth API 계약에 맞춰 확정한다.**
이전에 제시한 고정 성공 본문과 상태 코드별 표는 현재 연결 기준에서 제외했다.
구분해야 할 의미는 최초 접수·중복 접수·미완료/형식 오류·충돌·인증/소유권 실패·저장 실패다.
성공 접수와 분석/DB 결과 확정 완료를 구분하고, 앱이 재시도할 수 있는 실패를 표현해야 한다.
이 의미를 어떤 Request/Response와 오류 객체로 표현할지는 백엔드 공통 규약 확정 후 연결한다.
outbox/접수 테이블은 현재 ERD에 확인되지 않아 이번에 임의 생성하지 않았다.

## 4. 백엔드 → Kafka → HDFS → Spark

```text
폰의 final toRunResult
  → 백엔드 API: 인증·세션 매핑·중복 제어·발행 대기 영속화
  → dev.run.summary.v2 / key = 백엔드 session_uuid
  → data/kafka: 검증·상시 소비
  → data/hadoop: 앱 값 보존 + 단위 변환 열을 Parquet로 저장
  → data/spark: 최신 revision만 선택해 사용자·주간·러닝 종류별 집계
  → HDFS 결과 Parquet / 결과 manifest
```

Kafka 본문은 `{schema_version:2, event_id, revision, emitted_at, session, app_result}`다.
`app_result`는 업로드 JSON을 그대로 보존한다. `session.client_session_id`는 앱 `sessionId`와 같아야 하며,
Kafka key는 백엔드 UUID다. 완성 예제는 [run-summary-v2.json](../../data/pipeline-tests/samples/run-summary-v2.json).

`session.status`는 실제 DB의 ENDED/PROCESSING/COMPLETED 중 하나를 전달한다. `isFinal=true`만으로
COMPLETED를 만들지 않는다. 시작·종료 시각이 없으면 null을 보존하고 활동 시간을 빼서 역산하지 않는다.

Spark v2 출력은 `final_observations`, `distance_m`, `active_duration_s`다.
이는 **종료 관측 수·거리 합·활동 시간 합**이며, 추천 유효 러닝 수나 모델 판정 결과가 아니다.
평균 심박을 다시 단순 평균하지 않는다. 시작 시각이 없으면 `week_start=null`의 미분류 묶음에 남기고,
날짜가 보완된 새 revision을 받으면 다음 전체 집계에서 실제 주간으로 이동한다.

v1과 v2는 토픽·그룹·HDFS 루트를 분리한다. v1 데이터는 기존 스키마로 계속 읽을 수 있다.
v2 소비자는 v1 메시지를 거부하고 Spark는 서로 다른 계약 버전을 섞은 입력을 거부한다.
중복·순서 뒤바뀜·저장 장애의 offset 처리 방식은 기존 파이프라인과 같다.

## 5. ERD 필수값과 서버 계산 범위

앱에 결과 필드가 없더라도 서버가 근거 입력을 갖고 계산할 수 있으면 서버에서 산출한다.
다만 현재 확인한 최종 업로드만으로 계산 가능한지, 추가 입력/정의가 필요한지를 구분한다.
아래는 사용자 제공 ERD의 NOT NULL 기준이며 실제 백엔드 DDL/Entity는 아직 없다.

| 필수 ERD 항목 | 현재 앱 결과 | 서버에서 만드는 방법 / 필요한 입력 |
|---|---|---|
| `run_summaries.total_time_s` | 전체 경과 시간 없음 | 전체 경과 시간으로 정의하면 실제 `ended_at - started_at`을 초로 계산. 두 운동 시각의 확보·정수 변환 규칙 필요. API 수신 시각 차이로 대체하지 않음 |
| `run_summaries.moving_time_s` | `activeDurationSeconds`만 있음 | 일시정지 제외 활동 시간을 뜻한다면 해당 값 사용 가능. 실제 이동 시간이라면 이동 상태별 구간과 시각이 필요. 총 활동 시간만으로 정지 구간을 복원할 수 없음 |
| `run_summaries.is_valid` | 추천 사용 여부 판정 없음 | 서버 비즈니스 규칙으로 산출. 규칙이 거리·시간만 요구하면 요약으로 가능하며 센서 품질 등을 요구하면 추가 근거 필요. `isFinal`을 그대로 복사하지 않음 |
| `run_heart_rate_summaries.max_bpm` | 최대 심박 없음 | 현재 평균만으로 계산 불가. 워치/폰이 측정값에서 최대값만 추가 전송하면 서버 원본 심박 수집 없이 해결 가능 |
| `run_heart_rate_summaries.avg_bpm` | 평균 있음, null 가능 | 값이 있으면 정수화 정책에 따라 저장. null이면 현재 최종 업로드로 복원 불가. 심박 요약 행을 생략할지 등 저장 정책 합의 필요 |
| `run_summaries.confirmed_at` | 확정 시각 없음 | 서버가 요약 확정 시각 생성. Kafka 발행 시각이나 워치 메시지 시각을 확정 시각으로 자동 간주하지 않음 |

`distance_m` 필수값의 근거는 이미 `distanceMeters`에 있다. DB 정수화 정책을 정하면 된다.
`run_session_id` 같은 FK, 사용자 ID·서버 UUID·생성/수정 시각은 서버가 생성하거나 인증/세션에서 조회할 값이다.
앱에 동일한 필드가 없다는 이유로 센서 수집 누락으로 분류하지 않는다.

`avg_pace_sec_per_km`, `verdict`, 전반·후반 평균 심박은 ERD에서 nullable이므로 필수값 목록과 구분한다.
`run_splits`의 구간 번호·거리·시간·페이스는 **구간 행을 만들 때** 필수다. ERD의 FK/NOT NULL만으로
모든 러닝에 구간 행이 반드시 있어야 한다고 단정할 수는 없다. 총 거리/시간만으로 실제 1km별 기록을
만들 수 없으며, 제공하려면 거리 경계별 시각이나 계산된 구간 요약이 필요하다.

서버 연산의 적용 기준:

- **현재 구현됨:** 평균 페이스 ms/km → sec/km 변환, 미터 단위 거리 보존, 최신 revision 선택,
  사용자·주간·종류별 횟수/거리/활동 시간 합산. 각각 참조 변환기와 데이터 서버 Spark가 수행한다.
- **입력·정의 확인 후 구현:** 전체 경과 시간, 이동 시간 매핑, 유효 판정, DB 정수화·확정 시각,
  서비스용 결과 저장. 단순 세션 계산까지 반드시 Spark에 맡길 필요는 없으며 서버 비즈니스 로직에서 처리한다.
- **현재 요약만으로 불가:** 실측 최대 심박, 실제 구간 기록, 전후반 평균 심박 복원.
  측정값 또는 해당 요약의 추가 전송이 필요하며 계산할 서버를 바꾸는 것만으로 해결되지 않는다.

예를 들어 시간/거리 기준 평균 페이스는 `기준 시간(초) × 1000 / 거리(m)`로 서버에서 계산할 수 있다.
단, 거리 > 0 및 기준 시간이 필요하고, Health Services가 준 평균 페이스와 동일한 정의인지 확인해야 한다.
현재 v2는 받은 평균값의 단위만 변환하며 null을 이 식으로 자동 보완하지 않는다.
[기존 랭킹 계약](../PaceOn_기획서_v1.7.1/contracts/ranking-contract.md)에는 페이스 정수화 half-up 규칙이 있으므로 해당 랭킹 연결에 적용 범위를 확인한다.
이 규칙을 모든 ERD 거리·심박 필드의 정수화 정책으로 확대하지 않는다.

따라서 **현재 앱 데이터 수집·HDFS 보존·제한된 통계는 가능하지만, 현 ERD의 모든 결과 행을
완성하는 DB 저장 워커까지 연결된 상태는 아니다.** 서버 산출 대상까지 앱이 전부 계산해야 한다는 뜻은 아니다.
누락 필수값을 0/true/평균으로 채우지 않는다.
서버 원본 심박을 요구하는 기존 모델의 전체 분석도 이 요약값만으로 재현하지 않는다.

## 6. 백엔드 규약에 맞춘 실행 역할

Kafka **소비**는 저장된 메시지를 프로그램이 읽는다는 뜻이고, **비동기 처리**는 앱 요청에 대한
최초 응답 이후 별도 프로세스가 작업을 수행하고 완료 상태를 갱신할 수 있다는 뜻이다.
Kafka 자체가 계산하지는 않는다. 메시지를 읽은 `worker-app`이나 데이터 프로그램이 계산한다.

아래는 규약에 맞춘 역할 제안이며 backend 초기 코드에 이미 이 기능이 있다는 뜻은 아니다.

| 위치 | 맡을 역할 | 현재 구현 상태 |
|---|---|---|
| `backend/api-app` | HTTP 접수·인증·세션 매핑, Request/Response 변환, 필요한 빠른 검증/계산의 서비스 호출 | 시작 코드만 있음 |
| `backend/domain` | 서버가 공유할 유효 판정 등 도메인 규칙 | 모듈 설정만 있음 |
| `backend/worker-app` | 합의한 이벤트를 읽어 서비스 후처리, DB 결과 반영·상태 갱신·배지 등 백그라운드 작업. 발행 재시도 릴레이 배치도 후보 | 시작 코드만 있음 |
| `data/kafka` + `data/hadoop` | v2 이벤트 검증·HDFS 적재·저장 확정 후 offset 처리 | 로컬 샘플 검증됨 |
| `data/spark` | HDFS 기록의 기간 집계 및 결과 파일 생성 | 로컬 샘플 검증됨 |

Java 모듈 의존은 `api-app → domain`, `worker-app → domain`만 허용한다.
`api-app`에서 `worker-app` 클래스를 직접 가져와 호출하지 않는다. 필요한 연결은 합의한 메시지/작업 전달로 구성한다.
향후 러닝 HTTP 코드는 `com.isixs.paceon.api.running` 아래 도메인 중심으로 배치하고
`RunResultRequest`, `RunResultResponse`처럼 Request/Response를 나눈다. Entity를 HTTP 응답에 직접 노출하지 않는다.
실제 패키지/클래스와 Entity·Repository 배치는 기능 구현 때 정하며 이번에 빈 클래스를 만들지는 않는다.

데이터 적재와 서비스 후처리는 목적이 다르므로 모두가 같은 DB 결과를 중복 계산·저장하지 않도록
쓰기 책임을 정한다. 제안은 서비스 DB 반영을 백엔드에 두고 데이터 파이프라인은 파일 적재·집계를 담당하는 것이다.
API/worker 중 어떤 서비스가 각 결과를 확정할지와 Spark 결과를 전달하는 경로는 후속 구현에서 확정한다.
현재 Spark 결과는 HDFS 파일이며 backend worker가 자동으로 받아 DB에 쓰는 경로는 아직 없다.

같은 Kafka 토픽을 데이터 적재기와 backend worker가 각각 모두 읽어야 한다면 **다른 consumer group**을 쓴다.
같은 group을 공유하면 파티션을 나눠 처리하므로 두 역할이 각각 전체 이벤트를 받는 것이 아니다.
현재 `paceon-summary-v2`는 데이터 적재용 group이다. backend 구독 토픽·group은 아직 정하지 않았다.
종료 관측 이벤트는 모델/DB 결과 완료 신호가 아니므로 이를 읽자마자 보상 확정·COMPLETED 처리하지 않는다.

## 7. 이번 코드와 팀별 다음 작업

| 담당 | 이번 상태 / 다음 연결 |
|---|---|
| 데이터 파이프라인 | 업로드 JSON Schema, Kafka v2 검증·참조 변환기, HDFS v2 저장, Spark v2 집계 및 테스트 구현 |
| 폰 | 네이티브 원본 필드 보존 DTO, final 업로드, UUID 매핑 수신, 오프라인 재시도 추가 |
| 백엔드 | `/api/v1` 등록/업로드 API, 공통 Request/Response, 인증된 바인딩, 영속 재전송 방식과 서버 계산 규칙 구현 |
| 백엔드·데이터 | 이벤트 발행 주체, 소비 group·작업 범위, 결과 DB 쓰기 책임과 기간 집계 결과 전달 경로 합의 |
| 워치·백엔드 | 최대 심박 요약 추가 여부·시간 정의·유효 판정에 필요한 입력과 sequence 재시작 규칙 결정 |

실행 방법과 검증 결과: [앱 결과 파이프라인 안내](../../data/README.app-summary.md).

# 내부 러닝 모델 서비스

> 2026-09-25: 초기 테스트 정지 허용치 30초를 적용한다. 6·12분·재테스트는 측정 구간과 겹친 정지(버튼 포함) 합계,
> 20분은 버튼 없이 멈춘 시간 합계가 30초를 넘을 때만 무효다(`TEST_EFFORT_PAUSED`, `TEST_EASY20_PAUSED`).
> 모든 테스트 회차에 적용한다. 모델 `2026.09.25-2`.

> 2026-09-22: 초기화는 R1·R2·R3 세 종류 테스트가 모두 준비된 경우에만 수행한다.
> `BEGINNER_READY`는 새 분석에서 생성하지 않는다. 걷기를 포함한 R1도 다음 회차로 진행하며,
> 20분 미달·거리 없는 R1은 무효 사유를 반환해 재시도한다. 모델 `2026.09.22-1`, 어댑터 `worker-service-v6`(거리 없는 ACTIVE 메시지를 복사본으로 취급).

> 2026-09-21: 인증된 `POST /internal/model/prescriptions/build`와 `GET /internal/health`를 추가했다.
> 처방 저장 연결, 초기 테스트 상태, 랭킹 산출값, PAR-Q 제거 영향은
> [백엔드 인계 계약](BACKEND-HANDOFF.md)을 따른다. 공유 DB 적용·운영 배포는 포함하지 않는다.

> 2026-09-20: `POST /internal/v3/service-analysis`와 `GET /internal/v3/model-info`를 추가했다.
> 기존 DB → worker-app → Python 계산 → 기존 서비스 결과 저장 경로는
> [worker-app 전용 파이프라인](../../backend/worker-app/WORKER-ONLY-PIPELINE.md)을 참고한다.
> v1/v2 엔드포인트는 기존 회귀 검증용으로 유지한다. 기본 바인딩은 loopback이다.

`backend/worker-app`(Java/Spring)이 HTTP로 호출하는 얇은 Python 어댑터다.
실제 계산은 `data/running-model/src/running_model/`의 기존 모델에서 한다.
Kafka 소비·HDFS 조회·재시도·저장 제어는 Java에 두고, 기존 Kafka/Hadoop/Spark Python 패키지는 유지한다.
앱에서 직접 호출하는 API나 DB writer가 아니다.

## 실행

Python 3.12 이상, 기존 `paceon_contracts`의 의존성 `jsonschema`가 필요하다.
기존 파이프라인 환경 또는 별도 가상환경에서 저장소 루트 기준:

```powershell
$env:PYTHONPATH = "$PWD\data\model-service;$PWD\data\pipeline-common;$PWD\data\running-model\src"
python -m paceon_model_service.server --port 8091
```

별도 터미널의 Java 워커에 다음 옵션을 추가한다.

```text
--ended-worker.model-url=http://127.0.0.1:8091/internal/v1/summary-analysis
--ended-worker.model-timeout-ms=5000
--ended-worker.draft-root=worker-app/build/summary-model-drafts
```

전체 Kafka/HDFS 옵션은 [Java 워커 README](../../backend/worker-app/README.md)를 따른다.
옵션을 생략하면 기존 `INPUT_UNSUPPORTED` 어댑터를 사용한다. 활성화하면 실제 Python 호출 후
`SUMMARY_ONLY` 초안을 저장한다. 두 모드의 초안 내용이 다르므로 **서로 다른 로컬 draft-root**를 쓴다.
기존 초안을 덮어쓰거나 운영 Kafka group을 사용하지 않는다.

신규 처방/health API는 `PACEON_MODEL_SERVICE_TOKEN`을 설정해야 한다.
32자 이상 공백 없는 ASCII 토큰을 `Authorization: Bearer ...`로 전달한다.
외부 인터페이스 바인딩은 토큰과 `--host`를 명시해야 하며, 이 경우 기존 분석 경로도 인증한다.
기존 Java 서비스 워커의 로컬 profile은 loopback 호출을 유지한다.
Python 표준 라이브러리 HTTP 서버는 개발 검증용이며
[운영 서버로 권장되지 않는다](https://docs.python.org/3.12/library/http.server.html).
처방 계산은 최대 4개 동시 실행하며 초과 요청에 503을 반환한다. 운영 배포 시 TLS,
전체 연결 수 제한·프로세스 감독·관측성 및 배포 방식을 별도로 확정해야 한다.
현재 서버는 DB·Kafka 연결이나 설치를 수행하지 않는다.

`POST /internal/v3/service-analysis`는 기본적으로 한 건만 동시에 계산한다.
`PACEON_MODEL_SERVICE_ANALYSIS_SLOTS`로 1-4 범위에서 조정할 수 있으며, 용량을 초과한 요청은
`503 MODEL_BUSY`를 반환한다. 호출자가 제한 시간에 먼저 연결을 닫는 것은 모델 실패로 기록하지
않는다. 이 제한은 처방 계산용 4개 슬롯과 분리되어 있어 리포트 재처리가 처방 요청의 용량을
모두 점유하지 않는다.

## 잠정 내부 계약 v1

`POST /internal/v1/summary-analysis`, `Content-Type: application/json`.
요청 필드는 `protocol_version=1`, `input_kind=APP_SUMMARY_V2`, `run_id`, `user_id`,
`input_revision`, `session_uuid`, `run_session_id`, `summary_user_id`, `payload_sha256`, `payload_json`이다.
마지막 필드는 HDFS Parquet에 들어 있던 **원문 JSON 문자열**이며 Java에서 재직렬화하지 않는다.
모델 서비스는 원문 SHA-256과 v2 계약·세션 ID·사용자 내부 ID·revision을 검증한다.
문자열 run_id/user_id와 내부 숫자 ID의 권한 연결은 앞단의 신뢰 가능한 `RunInputResolver` 책임이다.
서비스가 전달받은 문자열 ID만으로 인증을 수행하는 것은 아니다.

응답 필드는 `protocol_version`, `input_kind`, `request_sha256`, `run_id`, `user_id`,
`input_revision`, `payload_sha256`, `status=SUMMARY_ONLY`, `summary_version=summary-v1`, `report`다.
`request_sha256`은 전송된 HTTP 요청 body 바이트 전체의 SHA-256이다.
Java는 응답 식별자·revision·원문 checksum·요청 checksum·지원 버전·부분 분석 상태를 확인한다.
추가 필드나 전체 분석 완료 상태, 원본과 다른 관측값은 거부한다.

검토용 합성 wire fixture는 [요청](fixtures/summary-request.json)과 [응답](fixtures/summary-response.json)이다.
요청 파일 전체 바이트의 checksum이 응답에 들어 있으므로 공백/개행을 수정하면 응답도 다시 생성해야 한다.

`report`는 다음만 포함한다.

| 필드 | 의미 |
|---|---|
| `distance_m`, `active_duration_s` | 수신값 보존 |
| `reported_avg_hr_bpm`, `reported_avg_speed_mps` | 앱 평균값 보존, 누락은 null |
| `reported_avg_pace_sec_per_km` | 앱 평균 페이스 ms/km를 sec/km로 변환, 누락은 null |
| `pace_from_active_time_sec_per_km` | `활동 시간 / 거리(km)` 파생값. 기존 모델의 속도→페이스 함수를 사용 |
| `unavailable` | 수행률·심박 컨디션·러너 상태 각각의 미산출 사유 |

파생 페이스는 거리·시간이 0이거나 표현 가능한 유한 양수가 아닐 때 null이다.
앱 평균 페이스와 정의가 같다고 가정하지 않으며 원본 평균값을 대체하지 않는다.
평균 심박이 있어도 심박 분석 완료/품질 양호로 판정하지 않는다.
기존 `process_run_full`, runner state 갱신, 완료 이벤트, 모델 B/C 테이블 생성은 실행하지 않는다.
`summary_version`은 이 제한된 알고리즘의 버전이며 전체 모델의 `algo_version`/`config_hash`를 사칭하지 않는다.
동일 입력은 실행 시각에 무관하게 같은 결과를 반환한다.

요청 body는 최대 2 MB, 내부 원문은 최대 900 KB다. 중복 JSON 키·비유한 숫자·잘못된 Content-Length는 거부한다.
400/계약 오류는 자동 재시도하지 않는다. Java는 통신 실패·timeout·408·429·5xx에 `RETRY_MODEL`을 반환하며
기존 bounded retry 후 listener를 중단하고 offset을 보존한다. 성공한 부분 결과만 로컬 staging 후 ACK한다.
Java timeout은 최대 10초이므로 기존 poll/retry 시간 예산 안에 둔다.

## 검증

저장소 루트:

```powershell
$env:PYTHONPATH = "$PWD\data\model-service;$PWD\data\pipeline-common;$PWD\data\running-model\src"
python -m unittest discover -s data/model-service/tests -v
```

`backend` 디렉터리에서 실제 Java→Python 상호운용 테스트를 포함하려면:

```powershell
$env:PACEON_TEST_PYTHON = (Get-Command python).Source
.\gradlew.bat :worker-app:test :worker-app:bootJar
```

이 Python에는 `jsonschema`가 있어야 한다. 환경변수가 없으면 `PythonModelInteropTest` 1개가 명시적으로 skip된다.
테스트는 Python 프로세스를 임시 포트로 실행하고 기존 Python 생성 Parquet를 Java로 읽어 HTTP 호출,
부분 초안 저장·재시작 후 중복 전달을 검증한 뒤 프로세스를 종료한다.
결과 예시는 `backend/worker-app/build/model-interop/summary-draft.json`에 남는다.

2026-09-14 모델 연결 시점: Java/Spring 25개(실제 Python HTTP 호출 1개 포함), 모델 서비스 9개,
기존 파이프라인 31개, 기존 모델 134개 — 중복 실행을 제외한 총 199개 통과.
후속 파이프라인 복구 보강까지 포함한 최신 전체 검증은 [운영 안내](../README.operations.md)의 220개 기록을 따른다.
모델 서비스 9개는 Python 3.12와 로컬 3.14.7에서 실행했다. Java는 로컬 Temurin 17.0.20+8을 사용했다.
위 기록은 2026-09-14 당시의 검증 범위다. 이후 서비스 DB 연결 검증은
[워커 안내](../../backend/worker-app/WORKER-ONLY-PIPELINE.md)의 최신 기록을 따른다.
실기기 연동 및 운영 환경 검증과는 구분한다.

분석 범위 확장 및 DB 연결 조건은 [후속 연결 문서](../../paceon-docs/architecture/summary-model-and-persistence.md)를 참고한다.

## 실측 청크 내부 계약 v2

기존 요약 v1과 별도로 `POST /internal/v2/raw-analysis`가 잠정 Kafka `run.raw` v2 청크 또는 최종 HTTP
`RUN_METRICS_BATCH` v2 원문을 받는다. Java 워커가
HDFS commit을 검증한 뒤 `ended`, `batches`, 신뢰 백엔드 조회 포트의 `context`를 전송한다.
`context`는 `run_kind`, `tz_offset_min`, `rpe_cr10`, `prescription_id`, `effort_start_s`,
`device`, `phone_events`, `runner_state`, `prescription`을 포함한다. 러너 상태/처방/기기 객체는 현재
`running-model` dataclass 필드를 그대로 JSON으로 옮긴 잠정 wire다. 누락 필드를 임의 기본값으로 채우지 않는다.

서비스는 청크를 sequence 순서로 풀고 기존 `process_run_full`을 호출한다. `context=null`이면
`WAITING_CONTEXT`를 반환하며 저장 행은 없다. 완료 응답은 `capabilities`와 현재 ERD의
`run_results` 행 DTO만 반환한다. 심박 시계열이 없으면 심박 capability는 `UNAVAILABLE`이고
`avg_hr_bpm`은 null이다. Java는 응답 ID·revision·요청 SHA-256을 검증한다.

요청 상한 8 MB와 로컬 HTTP 서버는 긴 러닝의 운영 전송 경로가 아니다. HDFS 참조/분할 전송, 인증·TLS·
배포 설정은 합의 대상이다. 이 서비스는 DB writer가 아니며 [연결안](../../paceon-docs/architecture/raw-model-persistence-handoff.md)에
실제 DB/API 검증 조건을 적었다. 로컬 검증은 위 모델 서비스 테스트 명령과
`PACEON_TEST_PYTHON`을 설정한 `:worker-app:test`를 사용한다.

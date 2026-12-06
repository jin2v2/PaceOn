# 실측 청크 분석 워커와 결과 저장 연결안

작성일: 2026-09-15
상태: 데이터·AI와 Java 워커의 로컬 검증안. 백엔드 Entity/DDL·조회 API·Kafka 최종 명세 합의 전.

## 이미 이어진 경로

`run.raw` v2 fixture → Python Kafka sink → HDFS 불변 object/commit → Java `run.ended` v2 listener →
신뢰 바인딩의 `run_id`·청크 목록 조회 → HDFS commit/checksum/sequence 확인 → Python 내부 HTTP →
청크 해제 → 기존 `process_run_full` → ERD `run_results` 행 DTO → Java 로컬 불변 staging.

Java는 Kafka offset을 로컬 staging 성공 뒤에만 ACK한다. 이 ACK는 **서비스 PostgreSQL에 결과가 있다는 뜻이 아니다.**
확정된 DB writer가 포트에 연결되면 ACK 조건을 DB 트랜잭션 커밋으로 바꿔야 한다. 실제 모바일 업로드, 백엔드 Kafka
발행, PostgreSQL 쓰기, 결과 조회 API는 현재 연결되지 않았으므로 앱→DB→폰 전체 검증은 아직 불가능하다.

## Java↔Python 내부 요청 v2 제안

`POST /internal/v2/raw-analysis`의 JSON에는 `protocol_version=2`, `input_kind=RUN_RAW_V2`, `run_id`,
`user_id`, `run_session_id`, `input_revision`, `processed_at`, `ended`, `batches`, `context`가 정확히 들어간다.
`ended`와 `batches`는 계약 v2를 검증한다. `context`는 Kafka payload에서 신뢰하지 않고 백엔드 조회 포트가
반환한 사용자·처방·RPE snapshot이다. 현재 fixture는 기존 Python `RunnerState`·`Prescription`·`Device`
dataclass의 필드 전체를 JSON으로 옮긴다. 백엔드 Entity→해당 DTO 변환은 미정이며 기본값을 추측해 채우지 않는다.

Python은 `WAITING_CONTEXT`면 결과 행 없이 반환한다. Java는 해당 파티션의 입력 대기 재시도 상태로 둔다.
입력 누락은 `RETRY_INPUT`, 모델 통신/timeout·408·429·5xx는 `RETRY_MODEL`, 잘못된 계약·서로 다른 본문은
격리 경계를 거친다. `COMPLETED` 응답에만 `input_fingerprint`, `capabilities`, `result_row`가 있고,
Java는 요청 바이트 SHA-256·ID·revision·행의 session ID·처리시각·심박 불가 시 null을 검증한다.
`capabilities.heart_rate=UNAVAILABLE`이면 심박 시계열 분석이 완료됐다고 표시하지 않는다.

현재 HTTP 서버는 127.0.0.1에만 바인딩하는 개발 검증기다. Java endpoint는 명시적 host allowlist를 쓰지만
Compose/Kubernetes 서비스 디스커버리를 운영에 연결하려면 서버 bind, 인증, TLS, 프로세스 감독을 따로 설계해야 한다.
요청 전체는 8 MB로 제한된다. 긴 러닝은 청크 전체를 한 번에 HTTP로 싣지 말고 HDFS 참조/페이지 또는 스트리밍
방식을 합의해야 한다. Java HDFS 단일 객체 읽기 상한도 8 MB이므로 실제 기기 데이터 분포에 맞춰 검증이 필요하다.

## ERD 저장 포트와 중복 규칙

DTO는 ERD `run_results`의 `run_session_id`, `distance_m`, `elapsed_s`, `duration_s`,
`avg_pace_sec_per_km`, `avg_hr_bpm`, `report_json`, `processed_at`만 가진다. 모델의 `input_fingerprint`와
백엔드 `input_revision`은 별도 처리 provenance로 유지한다. 로컬 staging은 같은
`(run_id, run_session_id, input_revision)`에 같은 결과가 반복되면 멱등이고 다른 결과면 충돌한다.
이는 DB의 unique constraint나 트랜잭션 구현을 대신하지 않는다.

백엔드 writer는 확정 Entity/DDL을 받은 뒤 다음을 한 트랜잭션에서 수행해야 한다: 러닝 소유권·동의/삭제 상태 확인,
입력 revision 또는 세대의 CAS, 같은 revision의 동일 fingerprint 재전달 대조, `run_results`와 필요한 상태/리포트
행 upsert, 조회 가능 상태와 `run.report.ready` outbox 기록. 커밋 뒤에만 Kafka ACK한다. 동일 revision에 다른
fingerprint가 도착하면 조용히 덮어쓰지 않고 재처리 revision을 새로 발급하거나 충돌로 처리한다.
지금은 실제 `run_results` Entity/DDL·DB 접속 설정·조회 API가 없다고 확인됐으므로 DB 스키마/테이블을 만들지 않았다.

## Draft MR에서 합의할 항목

1. 백엔드가 반환할 `run_sessions.id`, `run_chunks.chunk_id`, 입력 revision, 사용자 상태/처방/RPE snapshot의
   조회 포트와 `processed_at` 기준 시점.
2. `run.raw`/`run.ended`의 토픽·key·ID·불변 `event_id`, `location` 필드, 종료 총 샘플 수와 30초 업로드
   receipt의 영속 수신 의미. 1차 Swagger의 `/chunks`와 30초 수정안의 `/batches` 차이.
3. 결과 저장 주체, 확정 Entity/DDL의 nullable·정수화 정책, CAS/unique key, outbox 트랜잭션과 조회 API의
   READY 판단 기준.
4. 긴 러닝 모델 입력 전송 방식, 부분 분석의 API 표시, 원본 삭제/동의 철회와 재처리 정책.

검증은 로컬 합성 fixture로 Java HDFS 조회→실제 Python 모델→ERD DTO staging·재전달 멱등을 수행했다.
청크 commit을 제거하면 재시도 상태가 되고 ACK하지 않는다. 심박 없는 입력은 심박 capability가
`UNAVAILABLE`, 평균 심박은 null이다. 실제 DB/API를 포함한 통합 검증은 위 계약과 구현을 받은 뒤 실행한다.

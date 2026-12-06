# Kafka

`paceon_kafka/raw.py`가 실제 원본 `run.raw` v2를 수신하고, `summary.py`가 이전 요약 이벤트를 발행·수신한다.
HDFS commit 또는 오류 기록이 영구 저장된 뒤 Kafka offset을 확정한다.
현재 앱 연결 기준은 `run.raw` v2다. `dev.run.summary.v1/v2`는 API·실제 청크 전의 합성/종료 요약 회귀 시험으로 보존한다.

적재/중복/실패/offset commit은 `pipeline_event` JSON 로그로 구분한다.
`operations.py`는 소비 위치 통계와 브로커 committed offset 기준 `lag` 조회를 제공한다.
로그 해석, 조회 명령과 재시작 검증은 [운영 안내](../README.operations.md)를 참고한다.

[앱 결과 실행 안내](../README.app-summary.md) · [계약](../../paceon-docs/architecture/app-upload-and-kafka-v2.md)

[실제 청크 실행 안내](../README.raw-run.md) · [Kafka v2 계약](../../paceon-docs/architecture/raw-run-contract-v2.md)

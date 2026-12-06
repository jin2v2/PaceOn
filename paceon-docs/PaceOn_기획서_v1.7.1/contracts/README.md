# Pace On 통합 계약 v1.7.1

HTTP 23 path / 27 operation, Kafka 12종, Data Layer 4종, 모델 입력 2종. HTTP 2.0.1, /api/v2. 기존 추천 계약을 폐기하고 러닝 모델 가이드의 입력·출력·저장·재처리를 반영한 통합 초안이다. 실제 ai2 schema/DDL 대조는 미완료다.

| 파일 | 역할 |
|---|---|
| openapi.yaml | 인증·프로필·문진·처방·세션/chunk/종료/RPE·보고·상태·추세 및 성취 API |
| schemas/model | WatchMessage와 PhoneEvent 입력 |
| schemas/kafka/run.* | 가이드의 4개 모델 토픽. 루트 파일은 이전 payload v1, `v2/`는 실제 청크·ERD 기반 데이터팀 제안 |
| schemas/kafka/gamification.v1 | LEVEL_CHANGED v2, WEEKLY_RANKING_CHANGED v4, BADGE_EARNED/REVOKED v2 |
| schemas/kafka/running.split.v1 | 별도 랭킹 FULL1km SPLIT_COMPLETED v3 |
| schemas/kafka/client.playback.v1 | TTS 로그 3종 v3. /events/batch는 이 입력만 허용 |
| schemas/datalayer | RUN_METRICS_BATCH/ACK v1, RUN_CONTROL/ACK v3, /paceon/v3 |
| badge-catalog.json | 6개 카테고리·25종, catalogVersion2 |
| *-contract.md | 수신·계산·게임화·삭제·모델 통합의 관계 조건 |

계산 패키지는 순수 함수이며 전송·저장·문구 생성은 외부 책임이다. HTTP 신규 모델 DTO는 snake_case, WatchMessage와 기존 성취 DTO는 원래 필드명을 유지한다. run_id/sessionId/clientRunId 값은 경계 매핑에서 동일하게 검증한다.

실제 모바일 `RUN_METRICS_BATCH schemaVersion=2` 대조 결과와 Kafka payload v2의 관계는
`paceon-docs/architecture/raw-run-contract-v2.md`를 따른다. v2의 `user_id`는 ERD의 정수 ID이고,
`run.ended`는 원본 완결성 확인을 위해 `last_sequence`와 `total_sample_count`를 포함한다.

input_revision·활성 세대·계정 tombstone·모델 버전 검사·같은 키/다른 본문 충돌·배열 관계는 애플리케이션 검증 대상이다. Schema만 통과한다고 DB 동시성이나 모델 수치를 검증한 것은 아니다. 구 API를 자동 alias하지 않으며 소비자 전환 후 배포한다.

```text
python -B -m unittest discover -s validation -p "validate*.py" -v
```

사용자 지정에 따라 모델 동작·입출력·운영 규칙의 최우선 기준은 02번 running_model_service_guide다. 계산 명세·기존 문서·contracts·validation이 다르면 가이드에 맞춘다. references의 원문 우선순위 문장은 출처 기록이며 현재 기획의 우선순위가 아니다.

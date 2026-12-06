# Pace On 빅데이터 분산처리 기획서

> 배포본 버전: v1.7.1 / 기준일: 2026-09-11

## 1. 전체 흐름과 소유

워치 스냅샷 → 폰 RUN_METRICS_BATCH → api-app chunk 수신 → run.raw → 데이터팀 레이크 싱크 → run.ended → Python 사후 워커 → B/C upsert → run.report.ready 순서다. 서버 A는 API·DB·상태 커밋·게임화, B는 Kafka·레이크·Spark를 기본 소유한다. 사후 워커는 백엔드 소유를 통합 기준안으로 두며 자원 배치는 실측한다. 모델은 순수 계산만 담당한다. 서버 A/B와 데이터 A/B/C를 혼동하지 않는다.

가이드의 “검증 없이 즉시”는 운동 품질 계산을 수신 경로에서 하지 않는다는 뜻으로 적용한다. 인증·계정/run 소유권·JSON 형식·요청 크기·중복 키는 수신 전 검사한다. 생리학적 범위·stale·속도 이상치는 원문을 고치지 않고 모델에서 처리한다.

## 2. 입력과 수신

원문은 각 필드 sampledAt/calculatedAt과 sequence를 그대로 보존한다. 값이 이전 객체와 같아도 폰에서 지우거나 새 시각으로 채우지 않는다. 메트릭 초당 3~4 메시지·심박 약 3초 간격은 가이드의 특정 실기기 관찰이며 고정 샘플 주기로 가정하지 않는다. chunk 수락은 (run_id,chunk_id) 유일 키와 본문 hash로 멱등 처리한다. 같은 키·다른 본문은 409, 같은 본문은 원래 receipt 반환이다.

수락 성공 전 A의 receipt와 run.raw outbox를 원자 커밋한다. Kafka 릴레이 재시도는 원본 key/payload를 유지한다. 소비자는 run_id/sequence의 동일 원문을 중복 제거하고 충돌을 격리한다. 레이크 저장은 manifest·checksum 커밋까지 확인하며 raw_uri는 서버가 관리한다. ENDING이 raw 저장보다 먼저 도착해도 워커는 원문 가용성을 확인하고 재시도한다.

## 3. 테이블과 계층

| 계층 | 데이터 | 기준 |
|---|---|---|
| A 원본 | runs, run_ingest_chunks, watch_messages_raw(레이크), phone_events, surveys, test_sessions, prescriptions/prescription_segments | INSERT 중심. rpe_cr10/ended_at/ingest_status/raw_uri 등 늦은 사실만 보완 |
| B 파생 | run_records, run_compliance, run_condition, run_metrics | (run_id,algo_version), config_hash·input_revision 이력 추적 |
| B 구간 | run_segments_actual | (run_id,algo_version,segment_idx), 구간별 다중 행 |
| B 상태 | runner_state_snapshots | 결정적 uuid5·source_kind·as_of·버전, 추가형 이력 |
| C 표시 | runner_state_current, run_reports | 현재값 캐시 1행/사용자, report_json은 (run_id,algo_version) |
| B 추세 | user_stats_weekly | (user_id,week_start,algo_version), 사용자 시간대 |
| 운영 | model_versions, processing_jobs, input_revisions, user_rebuild_jobs, outbox | config_json/config_hash·lease·revision·활성 버전 |
| 별도 게임화 | distance_ledger, character_progress, ranking_distance_splits, user_week_tiers, ranking_run_contributions, user_week_projections, ranking_outbox | 모델 상태와 독립, 최신 서비스 승인 projection만 반영 |
| 뱃지 | badge_catalog, user_badges, badge_progress, badge_evaluation_runs, week_badge_seals/inputs | 사용자·코드 유일, 원장과 이벤트 원자 커밋 |

1초 샘플·1분 스플릿은 모델 RDB 테이블에 넣지 않는다. 1분 값은 report_json.splits에 포함한다. 기존 FULL 1km 랭킹을 유지하기 위한 ranking_distance_splits는 별도 게임화 파생 테이블이며 모델 1분 스플릿을 변환하거나 모델 계산을 변경하지 않는다. 저장 DDL 원문은 미제공이므로 위 추가 운영 테이블은 통합 논리 설계다.

## 4. 실행·재처리·순서

첫 ACTIVE 뒤 ENDING을 수신하거나 폰 /end 보고가 오면 같은 종료 원장에 run.ended를 한 번 예약한다. 시작 전 잔여 ENDING은 종료로 삼지 않는다. 종료가 없는 마지막 새 묶음 뒤 10분은 timeout 경로다. run.ended와 run.reprocess를 run_id key로 수신하고 사용자 단위로 상태 전이를 직렬화한다. 워커는 Python 3.12+ 패키지의 adapt_watch_stream, initial_state_output, build_session, process_run_full, retest_output, rebuild_outputs, report_ready_payload, weekly_stats_from_outputs를 호출한다. model_versions에 algo_version/config_json/config_hash를 저장하고 재처리 때 같은 패키지/설정을 로드한다.

RPE는 기다리지 않는다. RPE·late_chunk는 같은 버전의 해당 보고를 대체하되 변경된 러닝 이후 사용자 상태를 시간순 재생한다. 현재 상태에 같은 delta를 한 번 더 더하지 않는다. 새 버전 재생은 새 B/C 행을 쓰고 전체 검증 완료 후 active version/current pointer를 원자 전환한다. 오래된 작업은 input_revision·generation 비교로 최신 보고/상태를 덮어쓰지 못한다. 리포트와 현재값·게임화 평가 예약·report-ready outbox는 일관된 커밋 경계를 가진다.

TestInvalidError는 test_sessions.status=invalid로 남기고 해당 회차 재측정을 안내한다. rebuild_outputs가 무효 테스트에서 중단되는 알려진 한계는 워커가 먼저 격리하고 나머지 재생을 계속하는 경계로 보완한다. AdapterError는 보고 실패 상태로 노출하고 존재하지 않는 최종 수치를 만들지 않는다.

## 5. 보관·삭제

HR 원본 90일, GPS/동작 원본 180일의 제품 상한을 유지하되 새 raw 메시지의 심박 열은 별도 투영·암호화·삭제 경로로 관리한다. 동의 철회는 심박 열 널링/삭제 및 파생 보고·상태 재생, 탈퇴는 RDB·레이크·outbox·뱃지·개인별 주간 봉인 입력 삭제로 처리한다. 일반 불변 원칙의 명시적 예외다. 조회 차단과 tombstone은 즉시 적용하고 전체 사본 정리는 기존 30일 기한 안에 완료한다.

기록 삭제도 원문 접근 차단·해당 이후 상태 재생·현재 버전 게임화 기여 취소를 예약한다. 레이크 manifest 교체·compaction·백업 복구·늦은 chunk 수신에도 삭제 세대를 확인한다. 원본이 만료/삭제되면 완전한 원문 재현은 불가능하며, 버전 재생 가능 기간과 불가 상태를 명시한다. model_versions의 수학적 규칙 보관은 개인 원본의 무기한 보관 사유가 아니다.

## 6. 주간 랭킹과 뱃지

모델 user_stats_weekly는 사용자 tz_offset_min, 공개 랭킹·뱃지 주차는 Asia/Seoul 월요일 00:00을 사용한다. 서로 다른 목적의 주간 값을 섞지 않는다. 새 모델 결과가 서비스 projection에 승인될 때 그 revision의 거리·1km 후보·테스트 kind를 게임화 원장에 절대값으로 반영한다.

기존 주 잠금 → user/run → projection 순서, appliedAt < cutoff 봉인, 현재 주 정정·과거 티어 불변을 유지한다. 주간 뱃지 등수는 봉인 당시 기존 배정 티어 안에서 계산하고 새 주 티어 성취는 새 배정값에서 평가한다. 8주 진단 상한과 미완료 최소 archive/탈퇴 우선은 badge-contract에 따른다. 뱃지는 C 보고 완료와 게임화 원장 반영 뒤 별도 평가한다.

## 7. 배치·관측·완료

Spring 스케줄러와 processing_jobs의 lease/claim token, bounded retry/backoff를 사용한다. timeout 감시(마지막 새 chunk 수신+10분), 레이크 싱크, 늦은 사실 재처리, 사용자 재생, 알고리즘 전환, 주간 추세, 랭킹/뱃지 마감, 원본 만료·심박 삭제·탈퇴 정리, Spark 동일 패키지 검산을 작업별로 실행한다.

원문 가용 지연·Kafka lag·종료부터 report-ready까지 p95/p99·30분 초과·RPE 재처리 지연·무효 테스트·상태 세대 충돌·삭제 미완료·워커 실패·뱃지 pending을 관측한다. B 중단 중 A receipt 용량이 남아 있으면 수신을 유지할 수 있으나 레이크 의존 사후 보고의 정상 완료를 보장하지 않는다. API ACK와 리포트 확정은 다른 보장이다. DB 경합·대용량·장애·실기기 시험은 실제 구현 후 검증한다.

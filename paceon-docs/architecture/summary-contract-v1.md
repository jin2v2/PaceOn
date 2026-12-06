# 요약 데이터 계약 v1 — 백엔드 검토용

> 이전 ERD 전체 요약 합성 샘플 계약이다. 현재 앱에 없는 필드를 포함하므로
> 앱 연결에는 [앱 업로드·Kafka 계약 v2](app-upload-and-kafka-v2.md)를 사용한다.

2026-09-13 · 현재 ERD 및 **심박 요약만 서버 전송** 확인을 반영했다.
코드·샘플 간 기준은 고정했으며, 백엔드 팀의 채택/승인을 받은 계약은 아니다.
ERD 자체와 백엔드 DB는 변경하지 않는다.

## 전달 방식

백엔드가 러닝 요약을 확정한 뒤 **전체 요약 스냅샷을 Kafka 이벤트 하나에 담아 발행**하는 방식이다.
데이터팀은 이벤트를 받아 HDFS에 저장하므로 매번 백엔드 DB를 조회하지 않는다.
기존 `run.raw`·`run.ended`의 payload를 바꾸지 않고 로컬 시험 토픽 `dev.run.summary.v1`을 사용한다.

- Kafka key: 소문자 표준 UUID 문자열인 `session.session_uuid`.
- `session.id`: 백엔드 BIGINT 내부 ID. Java의 Long으로 직렬화하며 JavaScript Number의 정밀도 제한에 주의한다.
- `session.user_id`: 백엔드 INTEGER. 문자열 UUID로 변환하지 않는다.
- ERD의 정수 필드와 revision은 JSON 정수 표기를 사용한다. `1.0` 같은 실수 표기는 거부한다.
- `session.status`: 이번 집계 입력은 `COMPLETED` 스냅샷만 받는다. 세션 종료만으로 발행하지 않는다.
- `started_at`, `ended_at`, `confirmed_at`, `emitted_at`: 시간대가 포함된 ISO 날짜 문자열. 예: `2026-09-13T23:30:00+09:00`.
- `event_id`: 이벤트 식별 UUID. `revision`: 세션별 1부터 증가하는 입력 버전. 둘 다 **운송 메타데이터 초안**이며 ERD에 열을 자동 추가하지 않는다.
- 재시도는 event_id·revision·본문·emitted_at까지 동일하게 전송한다. 정정 시 새 revision과 event_id로 전체 요약을 다시 보낸다.
- 같은 세션/revision의 다른 본문은 충돌이다. 더 높은 revision 뒤 낮은 revision이 도착해도 최신 집계를 되돌리지 않는다.
- 사용자/내부 러닝 ID/세션 UUID의 연결은 고정한다. 세션 식별 관계를 정정하는 별도 절차는 아직 없다.

## 데이터와 ERD 대응

| 이벤트 필드 | ERD 원천 | 의미 |
|---|---|---|
| `session` | `run_sessions` | 내부 ID·외부 UUID·사용자·TEST/TARGET·상태·시작/종료 시각 |
| `summary` | `run_summaries` | 유효성·거리·전체/운동 시간·평균 페이스·판정·확정 시각 |
| `heart_rate_summary` | `run_heart_rate_summaries` | 평균·최대·전후반 평균. 원문 배열은 받지 않음 |
| `splits` | `run_splits` | 백엔드가 저장한 1km 구간 요약 목록. 모델 1분 스플릿이 아님 |

이벤트에 중복되는 FK는 session에 한 번만 담는다. 데이터팀은 사용자 소유권을 인증된
백엔드 Producer에서 확정한 것으로 전제한다. 스키마/소유자 일관성 검사가 인증을 대신하지 않는다.

심박 행이 없으면 `heart_rate_summary=null`이다. 행이 있으면 avg/max는 숫자,
전후반 값은 각각 null을 허용한다. 0으로 결측을 대체하거나 원본 시계열을 생성하지 않는다.
판정과 평균 페이스의 null을 보존하며, 기존 모델에서 값을 새로 추정하지 않는다.
`splits=[]`도 허용하되 어떤 구간이 누락됐는지 추정하지 않는다. split_no는 고유해야 한다.

현재 전달 범위는 필수 식별·요약에 한정한다. 추천 feature_snapshot, google_sub, 닉네임,
프로필, 원본 GPS/심박, 보상 원장은 복제하지 않는다.

## 집계 규칙 v1

- 키: `(user_id, week_start, run_type)`; TEST와 TARGET을 분리한다.
- 주차: 시작 시각을 Asia/Seoul로 변환하여 월요일 시작 주에 전체 러닝을 귀속한다.
  자정을 넘는 러닝을 주차 사이에서 나누지는 않는다. 사용자별 시간대 정책은 별도 결정이다.
- 최신 revision을 먼저 선택하고 주차를 계산한다. 날짜 정정은 이전 주의 기여를 제거하고 새 주로 이동한다.
- 값: sessions, distance_m, moving_time_s, total_time_s, valid_sessions.
- ERD의 is_valid는 추천 사용 여부이므로 완료 러닝의 거리/횟수를 지우는 조건으로 쓰지 않는다.
  전체 완료 러닝을 합산하고 is_valid=true인 횟수는 별도 valid_sessions로 제공한다.
- 심박 전체 평균, VDOT, condition, 새 판정/추천, 랭킹/뱃지는 계산하지 않는다.
- 매번 확정된 전체 입력 스냅샷을 다시 집계한다. 이전 집계에 더하지 않으므로 재실행으로 누적되지 않는다.

## 백엔드가 확인할 항목

1. 요약 전체를 보내는 방식, 정수 ID·ISO 시각 타입, COMPLETED 발행 시점.
2. 심박 행 부재와 splits 빈 목록의 의미, 단위·반올림·is_valid/판정의 산출 주체.
3. revision/event_id를 영구적으로 발급·재사용하는 방법. DB 확정 후 발행 실패를 복구할 전송 원장/릴레이 경계.
4. 실제 토픽 이름과 권한, 최대 이벤트 900KB, 삭제/동의 철회·정정 이벤트 계약.
5. 주간 기준·TEST 포함 방식, 통계 결과의 API/DB 반영 방식.

검토 기준: [JSON Schema](../../data/pipeline-common/paceon_contracts/run.summary.v1.schema.json),
[공통 샘플](../../data/pipeline-tests/samples/run-summary-v1.json).
백엔드 DTO/실제 발행과의 호환 검증은 이 샘플을 기준으로 진행한다.

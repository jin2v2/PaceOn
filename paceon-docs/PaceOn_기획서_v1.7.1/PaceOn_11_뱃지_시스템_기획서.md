# Pace On 뱃지 시스템 기획서

> 배포본 버전: v1.7.1
> 문서 기준일: 2026-09-11 / 문서 버전: v1.7.1
> 6개 카테고리 전체 포함은 사용자 확정 사항이다. 아래 세부 지급·보존 규칙은 기존 초안을 연결 계약과 맞춘 구현 기준안이다.

## 1. 목적과 출시 범위

뱃지는 개인의 성취를 남기는 본인 전용 기능이다. 레벨·XP·모델 세션 구성·주간 티어·랭킹 점수에는 영향을 주지 않는다. 온보딩 3개, 누적 거리 6개, 단일 러닝 3개, 습관 3개, 시간대 2개, 주간 랭킹 8개로 총 25개를 출시 범위에 포함한다. 모두 계정당 1회성이며 수동 지급 API와 타인 뱃지 조회 API는 제공하지 않는다.

## 2. 초기 카탈로그

기계 판정용 정본은 `contracts/badge-catalog.json`의 badgeCatalogVersion 문자열 `2`이다. 이름은 UI 기본 문구이며 최종 아이콘·그래픽은 별도 제작한다.

| badgeCode | 카테고리 | 표시 이름 |
| --- | --- | --- |
| `FIRST_RUN` | ONBOARDING | 첫 유효 러닝 |
| `ONBOARDING_COMPLETE` | ONBOARDING | 러너 상태 초기화 완료 |
| `FIRST_RECOMMENDED_RUN` | ONBOARDING | 첫 처방 러닝 완료 |
| `DISTANCE_10` | CUMULATIVE_DISTANCE | 누적 10km |
| `DISTANCE_50` | CUMULATIVE_DISTANCE | 누적 50km |
| `DISTANCE_100` | CUMULATIVE_DISTANCE | 누적 100km |
| `DISTANCE_300` | CUMULATIVE_DISTANCE | 누적 300km |
| `DISTANCE_500` | CUMULATIVE_DISTANCE | 누적 500km |
| `DISTANCE_1000` | CUMULATIVE_DISTANCE | 누적 1000km |
| `LONG_RUN_5K` | SINGLE_RUN_DISTANCE | 한 번에 5km |
| `LONG_RUN_10K` | SINGLE_RUN_DISTANCE | 한 번에 10km |
| `LONG_RUN_HALF` | SINGLE_RUN_DISTANCE | 한 번에 21.1km |
| `STREAK_3DAY` | HABIT | 3일의 러닝 기록 |
| `STREAK_7DAY` | HABIT | 7일의 러닝 기록 |
| `HABIT_4WEEK` | HABIT | 4주 러닝 습관 |
| `EARLY_BIRD` | TIME_OF_DAY | 아침 러닝 5회 |
| `NIGHT_RUNNER` | TIME_OF_DAY | 밤 러닝 5회 |
| `TIER_REACHED_2` | WEEKLY_RANKING | 티어 2 도달 |
| `TIER_REACHED_3` | WEEKLY_RANKING | 티어 3 도달 |
| `TIER_REACHED_4` | WEEKLY_RANKING | 티어 4 도달 |
| `TIER_REACHED_5` | WEEKLY_RANKING | 티어 5 도달 |
| `WEEKLY_RANK_1ST_DISTANCE` | WEEKLY_RANKING | 내 티어 주간 거리 1위 |
| `WEEKLY_RANK_1ST_PACE` | WEEKLY_RANKING | 내 티어 주간 페이스 1위 |
| `WEEKLY_RANK_TOP10_DISTANCE` | WEEKLY_RANKING | 내 티어 주간 거리 10위 이내 |
| `WEEKLY_RANK_TOP10_PACE` | WEEKLY_RANKING | 내 티어 주간 페이스 10위 이내 |

### 2.1 온보딩

FIRST_RUN은 첫 보상 유효 러닝, ONBOARDING_COMPLETE는 러너 상태 초기화 완료(0/1), FIRST_RECOMMENDED_RUN은 첫 유효 처방 러닝 완료다. 표준/입문자 초기화와 기존 획득 보존은 §7을 따른다. 초기화 뱃지는 거리 보상 하한과 독립적으로 평가한다.

### 2.2 누적 거리·단일 러닝

누적 거리는 XP와 같은 distance_ledger의 유효 거리 총합이며 테스트도 포함한다. 기준은 10/50/100/300/500/1000km 이상이다. 단일 러닝은 유효 테스트/일반 러닝 각각의 확정 거리로 5000/10000/21100m 이상을 판정한다. 여러 임계값을 한 번에 통과하면 미획득 뱃지를 모두 지급한다.

### 2.3 습관·시간대

모두 유효 일반 러닝만 센다. 날짜와 주는 Asia/Seoul 기준이고 습관의 날짜·주차는 endedAt을 사용한다. 같은 날 여러 번 뛰어도 연속일수는 하루다. STREAK는 데이터에 존재하는 최장 연속 3일/7일, HABIT_4WEEK는 연속 4개 주에 각 2개의 서로 다른 clientRunId가 있는지 판정한다. 같은 날 2회도 주 2회에는 포함된다. 진행 중인 주도 두 번째 러닝 확정 시 포함한다. 주 경계는 월요일 00:00이다.

시간대는 검증된 세션 startedAt으로 05:00 이상 07:00 미만 또는 21:00 이상 다음 날 00:00 미만인 러닝을 각각 5회 센다. 업로드·수신 시각을 사용하지 않는다. 자정을 넘긴 러닝은 시작 시각의 시간대와 종료 시각의 습관 날짜가 다를 수 있다.

연속일 뱃지는 지나간 기록의 선택적 성취다. 매일 달리라는 안내·연속 기록 소멸 알림·휴식일 추천 변경을 하지 않는다. 주 2회·4주 뱃지는 휴식을 허용하는 별도 성취다. 단일 러닝 거리 기준과 누적 거리 기준을 혼동하지 않는다.

### 2.4 주간 랭킹

주 경계에 봉인된 지난주의 **그 주 배정 티어** 안에서 거리·페이스 공동 등수 1·2·2·4를 계산한다. 순위가 1이면 1위와 TOP10을 함께 지급하고 공동 10위도 모두 포함한다. 거리 점수가 없거나 유효 FULL 1km 페이스 후보가 없으면 해당 종목 뱃지를 지급하지 않는다. 도달 시각·userId는 동점 표시 순서만 결정한다. 실시간으로 잠시 1위였던 기록은 지급 근거가 아니다.

TIER_REACHED는 같은 경계에 확정한 **새 주 배정 티어**가 기준이다. TIER_1에서 TIER_5로 바로 승급하면 2/3/4/5 미획득 뱃지를 모두 지급한다. 등수 뱃지는 티어별로 다른 코드로 나누지 않으며 획득 당시 티어만 근거에 보존한다. 별도의 페이스 티어는 없다.

## 3. 판정·진행률·지급 흐름

서버 A의 PostgreSQL 확정 요약과 원장을 기준으로 평가한다. report_status=READY이면서 rewardEligible=true인 러닝을 거리·횟수 보상 후보로 삼는다. ONBOARDING_COMPLETE는 유효 러너 상태 초기화를 독립 조건으로 평가한다. 앱 잠정값·Kafka 수신 여부는 확정 근거가 아니다. 상세 순서·멱등성·삭제 경합은 `contracts/badge-contract.md`를 따른다.

미획득 진행률은 현재 남아 있는 유효 근거에서 계산한다. 거리 합/단일 최대 거리/횟수/최장 연속일수/최장 연속 충족 주수/도달 티어를 사용한다. 순위 성취는 0 또는 1이다. currentValue는 targetValue까지만 표시하고 단위는 카탈로그를 따른다. 온보딩 필수 회차를 완료해도 러너 상태 생성이 대기 중이면 LOCKED/PENDING 상태를 표시한다. 획득 후 진행률이 낮아져도 획득 상태는 유지한다. 회수 상태는 REVOKED로 표시하고 같은 코드를 다시 지급하지 않는다.

## 4. 기록 삭제·정정·탈퇴

일반 삭제·무효화·거리 정정은 미획득 진행률과 향후 근거를 재계산한다. 이미 지급된 뱃지는 유지하되 삭제된 원본 링크와 식별 가능한 평가 근거를 제거한다. sourceRunId는 null이 될 수 있다. 주 봉인 후 지연 기록은 과거 순위 뱃지와 배정 티어를 바꾸지 않는다.

회수는 부정 행위가 별도 감사 절차로 확정되고 해당 부정 근거를 제외하면 최초 획득 조건을 충족하지 못하는 경우에만 한다. ADMIN_REVIEW·데이터 결측·거리 하한 미달만으로 회수하지 않는다. 회수는 당사자 뱃지에만 적용하며 과거 전체 순위를 다시 계산하거나 다른 사용자에게 소급 지급하지 않는다. 탈퇴 시 뱃지·진행률·평가 근거·주간 사용자 입력·미발행 outbox를 삭제하고 재처리로 복원되지 않도록 기존 삭제 절차와 연결한다.

## 5. 화면·API·이벤트

`GET /api/v2/badges`는 카탈로그 25개와 본인의 LOCKED/EARNED/REVOKED 상태·진행률·asOf·evaluationStatus를 반환한다. 초기 진행률은 0, 미평가 작업이 있으면 evaluationStatus=PENDING이다. 정상 최신 평가 완료는 READY, 재시도 한도 초과는 FAILED다. 기존 스냅샷을 보여주되 PENDING/FAILED를 숨기지 않는다. 서버 기본 경로가 /api/v2이므로 OpenAPI path는 `/badges`다.

RunDetail에는 badge_status=PENDING/READY/FAILED와 new_badges 배열을 추가한다. PROCESSING이면 PENDING/[]다. 후속 평가가 끝나면 이번 러닝에 귀속된 현재 유효 획득 뱃지 목록을 안정적으로 반환한다. 반복 조회로 배열을 소비하지 않는다. 화면은 badgeCode+badgeRevision으로 축하 표시 중복을 막는다. 실패는 FAILED/[]와 재시도 안내를 표시하며 러닝 기록 확정 자체를 실패로 바꾸지 않는다. 주간 지급분은 업적 화면에서 조회한다.

`gamification.v1`에 BADGE_EARNED v2, BADGE_REVOKED v2을 추가한다. 서버 A 트랜잭션에서 뱃지 상태와 outbox를 함께 저장한 뒤 발행한다. Kafka 소비자가 기준 PostgreSQL 뱃지 원장을 다시 만드는 구조는 사용하지 않는다.

## 6. 변경 연결과 남은 제작 항목

일반 카탈로그 조건 변경은 새 badgeCode·catalogVersion 및 소비자 계약 개정을 동반한다. 이번 모델 교체의 두 온보딩 코드는 §7의 명시적 마이그레이션 예외다. 동일 코드의 획득 의미를 운영 중 덮어쓰지 않는다. 현재 닫힌 enum 계약은 25개 코드만 허용하므로 카탈로그만 수정하는 무배포 확장은 지원하지 않는다. 이름·아이콘 수정은 조건과 분리하되 변경 이력을 남긴다.

연결 정본: 01 전체 기능·개인정보, 05 원장·배치·삭제, 07 출시 범위, 09 미결, 10 클라이언트 상태, contracts의 badge/ranking/ingestion 계약, OpenAPI와 이벤트 JSON Schema, validation의 뱃지 회귀 검사. 남은 작업은 아이콘 최종안, 실제 DB/워커 구현, 동시성·탈퇴 경합·실기기 화면 검증이다.

## 7. v1.7.1 모델 교체에 따른 조건

카탈로그 버전은 2다. 6개 카테고리·25개 badgeCode는 유지한다. FIRST_RUN은 첫 보상 유효 러닝, ONBOARDING_COMPLETE는 표준 R1/R2/R3 또는 입문자 분기의 runner_state 초기화 완료, FIRST_RECOMMENDED_RUN은 이름을 “첫 처방 러닝 완료”로 바꾸고 서버 발급 prescription_id에 연결된 유효 kind=daily 완료를 조건으로 한다. 해당 공개 코드는 기존 식별자 호환을 위해 유지하며 추천 기능을 뜻하지 않는다. 기존 획득은 유지하고 catalogVersion을 획득 당시 값으로 보존한다.

초기화 진행은 표준 경로 3회, 입문자 경로 1회라는 개수가 아니라 초기화 완료 여부 0/1로 표시한다. model test invalid는 해당 회차 재측정이지 획득 상태 전체 초기화가 아니다. 누적/단일 거리에는 유효 테스트를 포함하고 습관/시간대/랭킹은 kind=daily만 포함한다. 모델 report READY·최신 원장 적용 뒤 badge_status를 평가하며 RPE로 재처리되어도 같은 코드 중복 지급은 없다. report_json.level.changed나 state_json.tier는 어떤 뱃지 임계값에도 넣지 않는다.

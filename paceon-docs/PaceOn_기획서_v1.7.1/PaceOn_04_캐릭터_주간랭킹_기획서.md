# PaceOn_04_캐릭터_주간랭킹_기획서

> 배포본 버전: v1.7.1

사람: jin

# Pace On 러닝 캐릭터·주간 랭킹 최종 기획서

> 문서 기준일: 2026-09-11
문서 버전: v1.7.1 (뱃지 연결 개정)
> 

## 1. 목적

누적 러닝 거리의 장기 성취는 캐릭터 레벨로, 한 주의 활동은 티어별 거리·최고 1km 페이스 랭킹으로 보여줘 사용자가 지속적으로 달릴 이유를 만든다.

두 기능은 운동 수행을 보상하지만 러닝 모델의 난이도에는 영향을 주지 않는다. 별도 개인 성취 기능인 뱃지 25종도 처방·XP·랭킹 점수를 바꾸지 않으며 기획서 11을 따른다.

## 2. 러닝 캐릭터

### 2.1 기본 정책

- 서비스 캐릭터는 한 종류다.
- 레벨이 올라가도 외형·의상·성장 단계는 바뀌지 않는다.
- TTS 목소리는 전체 레벨에서 동일한 한 종류를 사용한다.
- 캐릭터는 존·가용 시간 선택 안내, 러닝 결과, 레벨업을 안내하는 서비스 화자다.

### 2.2 레벨 계산

- rewardEligible=true인 유효 완료 러닝 거리만 누적한다. 모델 리포트·상태 갱신 가능 여부만으로 XP를 지급하지 않는다(contracts/analysis-contract.md).
- 최초 레벨은 1이다.
- 유효 거리 1m당 1XP를 획득한다.
- 다음 레벨 요구 XP는 현재 레벨이 높아질수록 반드시 증가한다. 요구량이 같아지거나 낮아지는 레벨 구간은 허용하지 않는다.
- 레벨업하고 남은 XP는 다음 레벨로 이월한다.
- 레벨 상한은 두지 않는다.

현재 레벨을 `L`이라고 할 때 다음 레벨 요구 XP는 다음과 같다.

```
requiredXp(L) = 1000 + 200 × (L - 1) + 20 × (L - 1)²
```

이 공식은 다음 차분식을 만족한다.

```
requiredXp(L + 1) - requiredXp(L) = 220 + 40 × (L - 1) > 0  (L ≥ 1)
```

따라서 레벨이 한 단계 오를 때마다 다음 레벨업에 필요한 XP가 이전보다 엄격하게 증가한다. 이 단조 증가 조건은 정책 변경 시에도 유지해야 하는 불변 조건이다.

1XP가 1m이므로 요구 XP를 1,000으로 나누면 다음 레벨까지 필요한 거리(km)가 된다.

| 현재 레벨 | 다음 레벨 | 요구 XP | 해당 거리 |
| --- | --- | --- | --- |
| 1 | 2 | 1,000XP | 1.00km |
| 2 | 3 | 1,220XP | 1.22km |
| 3 | 4 | 1,480XP | 1.48km |
| 5 | 6 | 2,120XP | 2.12km |
| 10 | 11 | 4,420XP | 4.42km |
| 20 | 21 | 12,020XP | 12.02km |
| 30 | 31 | 23,620XP | 23.62km |

예시: 레벨 1 사용자가 유효 거리 3km를 달리면 3,000XP를 얻는다. 레벨 2에 필요한 1,000XP와 레벨 3에 필요한 1,220XP를 사용하고, 레벨 3 상태에서 780XP가 남는다.

공식과 XP 환산율은 `levelPolicyVersion`으로 관리한다. 공식을 변경할 때는 전체 누적 거리 원장을 새 공식으로 다시 계산해 모든 사용자에게 동일하게 적용한다.

구현은 서버의 64비트 정수 연산을 기준으로 하며, 배포 전 지원 레벨 전 구간에 대해 `requiredXp(L + 1) > requiredXp(L)` 자동 테스트를 수행한다.

### 2.3 반영 흐름

```
run.report.ready
  → 유효 러닝 확인
  → distance_ledger에 clientRunId로 1회 기록
  → 거리 1m당 1XP 적립
  → 현재 XP가 요구 XP 이상인 동안 반복 레벨업
  → 남은 XP 이월
  → 레벨이 상승한 경우에만 lastLevelUpAt 갱신; 상승·하락 모두 LEVEL_CHANGED
  → 앱에서 레벨업 안내
```

무효 정정은 ledger 취소 이력으로 누적 거리와 레벨을 다시 계산한다. 사용자 기록 삭제·탈퇴에서는 원본 링크와 식별 가능한 근거를 삭제 정책에 따라 제거한다. 감사 이력 유지가 개인정보 삭제보다 우선하지 않는다.

### 2.4 화면

- 캐릭터 이미지
- 현재 레벨
- 전체 누적 거리
- 현재 레벨 XP / 다음 레벨 요구 XP
- 다음 레벨까지 남은 거리
- 진행률 bar
- 최근 레벨업 날짜
- 본인 업적 화면 진입: 6개 카테고리의 뱃지·진행률(기획서 11)

## 3. 주간 티어와 두 랭킹

### 3.1 공통 정책

보고가 확정되고 rewardEligible=true인 kind=daily만 공개 랭킹에 포함한다. Asia/Seoul 월요일 00:00 경계와 종료 시각 귀속을 사용한다. 모델 주간 추세의 사용자 시간대와 별개이며 모델 능력 tier는 공개 티어 산정에 넣지 않는다.

### 3.2 거리 기반 단일 티어

| 기본 거리 구간(rawTier) | 직전 주 유효 일반 누적 거리(m) | UI |
| --- | --- | --- |
| TIER_1 | 0 이상 10000 미만 | 10km 미만 |
| TIER_2 | 10000 이상 20000 미만 | 10~20km |
| TIER_3 | 20000 이상 30000 미만 | 20~30km |
| TIER_4 | 30000 이상 40000 미만 | 30~40km |
| TIER_5 | 40000 이상 | 40km+ |

첫 가입 주는 TIER_1이다. 이후 매주 월요일 직전 주 거리로 한 번 배정하고 해당 주 동안 고정한다. 거리·페이스 모두 같은 거리 기반 배정 티어를 사용한다. 별도의 페이스 티어는 없다.

```
rawTier = min(5, floor(previousWeekDistanceM / 10000) + 1)
nextTier = max(rawTier, currentTier - 1)
```

높은 구간이면 여러 단계 승급, 낮은 구간이면 한 단계만 강등한다. 기록 없는 주는 0m이며 비접속 주도 차례로 적용한다. 레벨과 티어는 별개이며 레벨이 티어·점수에 영향을 주지 않는다.

추가 주간 최소 참여 거리는 두지 않는다. TIER_1은 0m부터지만 점수 미기록이면 순위는 없다. FULL 1km는 페이스 점수의 후보 조건이지 별도 티어 조건이 아니다. 기존 러닝 1회 유효성 기준은 변경하지 않는다.

구간표는 rawTier이며 최대 한 단계 강등 제한 적용 후의 배정 티어는 더 높을 수 있다. 이전 TIER_5·직전 주 8000m이면 rawTier=TIER_1, 이번 주 배정은 TIER_4다. 그 TIER_4 안에서 거리·페이스 순위를 계산한다.

### 3.3 공동 등수와 표시 순서

동점은 공동 등수로 처리한다. 1위 뒤 두 명이 동점이면 **1위·2위·2위·4위**다. 같은 등수 안에서 먼저 기록한 사용자를 위에 표시한다.

| 구분 | 등수 기준 | 동점 표시 순서 |
| --- | --- | --- |
| 거리 | 더 많은 meter가 상위 | 현재 누적 거리의 마지막 유효 일반 러닝 종료 시각 → userId |
| 페이스 | 더 작은 정수 초/km가 상위 | 최고 FULL split의 실제 splitEndedAt → userId |

시각은 오름차순이다. 시각·내부 식별자는 동점의 화면 순서만 정하며 공동 rank를 분리하지 않는다. 점수 단위와 경계 보간은 공통 계약 §4를 따른다.

같은 최고 페이스를 다시 달성하면 최초 유효 split 시각을 유지한다. 최고 기록 삭제 시 남은 후보에서 다시 선택한다. 화요일 최고 5:36에서 금요일 5:29를 기록하면 5:29로 갱신한다.

### 3.4 화면과 공개 범위

- 이번 주 기간·내 거리 기반 고정 티어·기본 거리 구간 및 한 단계 강등 제한 설명. 페이스 탭에도 같은 티어를 표시한다.
- 거리/페이스 탭과 티어 조회 필터. 기본은 내 티어의 거리 랭킹.
- 선택한 티어·탭의 상위 100위(공동 100위 모두), 내 순위·점수, 내 앞뒤 각 2명.
- 거리 탭은 누적 km, 페이스 탭은 최고 1km의 분:초/km.
- 해당 점수가 없으면 “이번 주 거리 기록 없음” 또는 “이번 주 1km 페이스 기록 없음”.
- 다른 티어를 조회하면 그 티어의 순위만 보여주고 내 순위는 표시하지 않는다. 내 배정 티어는 별도로 유지한다.
- 지난주 랭킹 버튼·결과·조회 API는 제공하지 않는다. 개인 러닝 기록 이력은 기존 기능으로 유지한다.

닉네임·캐릭터 레벨·티어·주간 거리·최고 1km 페이스·동점 기록 시각만 공개하고 실명·경로·심박·다른 사람의 개별 run ID는 공개하지 않는다. 가입 시 이 범위를 명확히 안내하고 동의를 받는다. 공개/비공개 설정은 없고 닉네임은 언제든 변경 가능하며 금칙어 검사를 적용한다.

탈퇴자는 현재 두 랭킹에서 제거하고 등수를 재계산한다. 과거 공개 순위 보존용 익명 행은 만들지 않는다. 정지 계정은 닉네임을 “이용이 제한된 사용자”로 가리되 기록 무효화와 구분한다. 랭킹에서 과도한 운동을 유도하는 표현은 쓰지 않는다.

### 3.5 주간 전환과 기록 정정

월요일 00:00 논리 경계에서 직전 주 거리 입력을 봉인하고 새 주 티어를 확정한다. 신규 점수는 거리 0·페이스 null부터 시작한다. 기존 00:20 과거 순위 확정 작업은 사용하지 않는다. 같은 경계에서 닫히는 주의 기존 티어별 거리·페이스 공동 등수를 뱃지 평가용으로 봉인하고 새 주 티어 성취도 평가한다. 공개 과거 랭킹은 만들지 않는다. 재시도·삭제·진단 입력 보관은 contracts/badge-contract.md를 따른다.

입력은 경계 전에 A 랭킹 원장에 반영된 값이다. 늦은 지난주 업로드·정정은 개인 기록/XP에 반영할 수 있으나 이미 배정한 티어를 주중 변경하지 않는다. 다음 주에 과거 거리를 이월하지도 않는다. 경계 지연·재시작·미접속 주 전이는 [공통 계약 §3](contracts/ranking-contract.md)을 따른다.

현재 주 기록 삭제·무효화·재유효화는 거리 합계와 최고 FULL split을 재계산하고 다음 주 티어 입력도 변경한다. 현재 티어는 유지한다. Redis 반영 지연은 티어의 원장 기준을 바꾸지 않는다.

## 4. 데이터 모델

### 4.1 캐릭터

CharacterProgress(userId PK, level, totalValidDistanceM, currentLevelXp, requiredXp, lastLevelUpAt, levelPolicyVersion, updatedAt).

DistanceLedger(ledgerId PK, userId, clientRunId UNIQUE, distanceM, status APPLIED/REVERSED, appliedAt, reversedAt). 유효 테스트를 포함한 XP 원장이다. 랭킹 조회에서 이 원장을 아무 조건 없이 합산하지 않는다.

### 4.2 티어와 랭킹

| 모델 | 핵심 필드·제약 |
| --- | --- |
| UserWeekTier | (userId, weekId) PK, 단일 거리 기반 tier(metric을 키에 넣지 않음), sourceWeekId, sourceDistanceM, sourceRevision, previousTier, cutoffAt, effectiveAt, assignedAt, tierPolicyVersion. 주중 불변 |
| UserTierCheckpoint | userId PK, lastAssignedWeekId, tier. 누락 주 순차 전이와 장기 미접속 복구 기준 |
| RankingRunContribution | clientRunId PK/FK, userId, weekId, distanceM, endedAt, status, revision, rankingAppliedAt. 테스트 제외가 서버에서 보장된 원장 |
| UserWeekProjection | (userId, weekId) PK, tier, revision, totalDistanceM, reachedAt, bestPaceSecPerKm, bestPaceReachedAt, bestPaceRunId, bestPaceSplitIndex, runCount, updatedAt |
| WeekTierSeal / TierSourceHistory | weekId·cutoffAt·봉인 watermark, 변경 이전 입력을 재현하는 제한 접근 이력 |
| WeekBadgeSeal / WeekBadgeInput | weekId 봉인·사용자별 기존 티어·거리/페이스·공동 등수·입력 revision. 과거 공개 조회용이 아닌 뱃지 평가 근거 |
| RankingOutbox | operationKey UNIQUE, SYNC_USER_WEEK, projection 전체 절대값, payloadHash, status, attempt, leaseUntil |

FULL 후보는 ranking_distance_splits와 유효 RankingRunContribution을 연결해 조회한다. ranking_distance_splits에는 splitEndedAt을 저장한다. 삭제에 대비해 현재 최고 후보만 저장하고 나머지를 버리지 않는다. 주간 티어·projection의 user FK 및 조회 인덱스, 원장 유일성, 동시성 경계는 기획서 05 §6을 따른다.

### 4.3 보관과 탈퇴

주간 진단·티어 근거·projection/outbox는 주 종료 후 8주 이내 보관하며 사용자에게 과거 랭킹으로 제공하지 않는다. 티어 checkpoint는 활성 계정 유지 기간 보관한다. 탈퇴 시 모든 사용자 연결 티어·원장·projection·outbox·후보 참조를 삭제 정책에 따라 제거하고 지연 워커가 재생성하지 못하게 한다. 지난주 순위 보존을 위한 participantKey 익명화 모델은 사용하지 않는다. 뱃지의 상세 봉인 입력도 일반 보관 상한 8주를 따르되 미완료 작업은 최소 입력을 pending archive로 이동해 완료 직후 삭제한다. 탈퇴는 보관 예외보다 우선한다. 획득 뱃지는 일반 러닝 삭제 시 유지하고 탈퇴 시 삭제한다(기획서 11, badge-contract.md).

## 5. API

| API | 응답·규칙 |
| --- | --- |
| GET /api/v2/character | 기존 레벨·누적 거리·XP·최근 레벨업 정보 유지 |
| GET /api/v2/rankings/weekly/current?metric=DISTANCE&tier=TIER_1 | 선택 metric·tier의 현재 주 순위, 내 고정 티어, 확정 시각, 상위/내/주변 순위 |
| GET /api/v2/badges | 본인 전용 카탈로그·획득/회수 상태·진행률·평가 상태 |
| PATCH /api/v2/users/me/nickname | 닉네임 변경·금칙어 검사 |

metric 생략 시 DISTANCE, tier 생략 시 내 거리 기반 배정 티어다. metric 변경으로 티어가 달라지지 않으며 페이스 기준 티어 필드는 두지 않는다. 과거 주 조회 path는 제거한다. 티어 확정 대기에는 503 TIER_ASSIGNMENT_PENDING, 점수 미기록이면 정상 200·me=null·neighbors=[]다. API 필드·버전은 OpenAPI 및 공통 계약 §6을 따른다.

## 6. 정합성·부정 기록 방지

- 서버 모델이 DISTANCE_TOTAL에서 정제한 거리와 보상 유효성만 사용한다. GPS 경로 길이를 대체 거리로 계산하지 않는다. clientRunId별 원장 반영은 한 번이다.
- 불가능한 속도·도약·품질 미달을 기존 기준으로 차단한다. 새로운 최고 페이스도 이 검증을 통과해야 한다.
- 각 사용자·주 revision 하나로 거리·페이스 전체 절대값을 교체한다. 거리 삭제와 페이스 삭제를 별도 비순차 이벤트로 처리하지 않는다.
- 같은 revision에 다른 payload는 충돌, 오래된 revision은 무시한다. 점수 0/null에도 tombstone을 유지한다.
- 현재 주 탈퇴는 두 랭킹 제거, 기록 정정은 재산출, 티어 확정은 불변이라는 서로 다른 책임을 구분한다.
- 개인화 모델 세션 구성과 캐릭터 레벨 공식은 이번 랭킹 변경으로 바꾸지 않는다.

## 7. 검증과 완료 기준

거리 경계·첫 주 고정·한 단계 강등·공동 100위·테스트 제외·1분/1km 구분·현재 주 정정·멱등 지급을 validation에서 확인한다. 실 DB/워커 경합 검증은 개발 완료 기준이다.

## 8. 러닝 모델 연결

모델 report_json.level과 state_json.tier는 캐릭터/주간 티어가 아니다. 캐릭터 XP는 승인된 게임화 projection의 rewardEligible=true 거리 1m당 1XP를 유지한다. 모델 거리 distance_m은 소수이므로 원장 반영 때 floor(m)로 정수화한다. 최소 1000m·수동 거리 제외·gps_quality 정상·확정 보고라는 보상 조건은 analysis-contract를 따른다. 모델 자체 테스트 유효성과 보고·VDOT 갱신은 이 보상 조건과 별개다.

test_easy20/test_6min/test_12min/retest_12min은 XP에 포함하고 공개 주간 랭킹·습관/시간대 뱃지에서는 제외한다. 최고 FULL 1km는 검증된 모델 누적 거리·활동 시간축에서 별도 경계 보간하며 report_json.splits(1분)를 대신 사용하지 않는다. run.report.ready 소비자는 (run_id,algo_version,input_revision)의 승인된 최신 세대만 게임화에 반영하고 재처리는 기존 기여를 절대값으로 대체한다. 주간 모델 통계는 사용자 시간대지만 공개 순위·뱃지는 한국 시간대를 유지한다.

# 뱃지 공통 계약

> 배포본 버전 v1.7.1 / HTTP 2.0.1 / badgeCatalogVersion 문자열 `2`

## 기준과 저장 모델

제품 조건은 기획서 11과 badge-catalog.json을 함께 따른다. 모든 획득은 서버 A가 확정한다. badge_catalog는 badgeCode PK와 카테고리·표시 이름·criteriaType·criteriaParams·targetValue·unit·sortOrder·catalogVersion을 가진다. user_badges는 (userId,badgeCode) PK, 상태 EARNED/REVOKED, badgeRevision(획득 1, 회수 2), earnedAt, revokedAt, sourceRunId nullable, sourceWeekId nullable, achievedTier nullable, catalogVersion을 저장한다. 삭제/근거 최소화 후 sourceRunId와 sourceWeekId가 모두 null인 기존 획득은 허용한다. LOCKED는 조회 시 합성하며 획득 원장에 삽입하지 않는다.

badge_progress는 (userId,badgeCode) PK, currentValue/targetValue/unit/updatedAt을 저장한다. badge_evaluation_runs는 (userId,triggerType,triggerId,revision) 유일 키 및 입력 revision·상태·lease·실패 원인을 저장한다. run 판정뿐 아니라 삭제·무효화·처방 연결 확정·러너 상태 초기화도 평가를 예약한다. 상태 조회는 미처리 작업 유무와 같은 트랜잭션 스냅샷을 읽는다. 프로세스가 뒤늦게 큐에 넣는 동안 READY로 보이는 공백을 만들지 않는다.

## 러닝 평가와 재시도

1. A가 최종 요약을 저장하고 XP/기여 원장을 반영한다. 보고/러너 초기화 작업이 종료되기 전 badge_status는 PENDING이다. 처방 없는 자유 러닝도 거리·습관 등 해당 조건을 평가한다.
2. 계정 단위 공통 lock 아래 삭제/tombstone과 최신 summary·ledger·처방 연결 revision을 확인한다. 한 사용자의 지급·정정·탈퇴·주간 지급이 같은 lock 규칙을 사용한다. 구 revision 작업은 최신 상태를 다시 읽으며 새 진행률을 오래된 값으로 덮어쓰지 않는다.
3. 유효 근거로 진행률을 재계산하고 조건을 충족한 미획득 코드만 INSERT한다. 유일 키 충돌 시 지급 이벤트를 추가하지 않는다. 동일 트랜잭션에 새 획득, 진행률, 평가 완료, BADGE_EARNED outbox를 저장한다. 작업 실패 시 전체 롤백한다.
4. run별 평가가 성공하면 badge_status=READY다. rewardEligible=false 확정이나 report_status=FAILED는 거리·횟수 근거에서 제외한다. 유효 runner_state 초기화가 있으면 ONBOARDING_COMPLETE는 별도로 평가하고, 획득이 없으면 READY/[]다. 재시도 소진은 badge_status=FAILED/[]이며 재개할 때 PENDING을 저장하고 같은 논리 작업을 실행한다. 뱃지 실패는 reward_status를 되돌리지 않는다.
5. new_badges는 최초 획득의 sourceRunId가 해당 clientRunId이고 현재 EARNED인 항목만 반환한다. 지연 러너 상태 초기화으로 ONBOARDING_COMPLETE가 지급되면 초기화 완료를 발생시킨 테스트에 귀속하고 해당 결과 평가를 갱신한다. 재처리·앱 재진입 시 목록을 유지한다. 주간 지급은 sourceWeekId에 귀속한다.

earnedAt은 A의 실제 지급 커밋 시각이며 occurredAt은 상태 전이 시각, receivedAt은 발행 파이프라인 수신 시각이다. 서버 시각은 ISO-8601 오프셋 포함이다. 배치 지연으로 주 경계와 earnedAt이 다를 수 있다. 원본 시각은 별도 입력 근거에서만 사용한다.

## 주간 봉인

기존 WeekTierSeal과 같은 주 경계 lock·appliedAt < cutoff·projection_history 조회를 사용한다. week_badge_seals(weekId PK, cutoffAt, status, inputVersion)와 week_badge_inputs((weekId,userId) PK)에 닫히는 주의 배정 티어·유효 일반 거리·최고 FULL 페이스·각 도달 시각·revision을 원자적으로 봉인한다. 새 주 배정 티어는 WeekTierSeal에서 별도로 참조한다. 지난주 순위를 새 티어로 재분류하지 않는다. 서버 재시작이나 지연 작업도 이 입력만 읽는다.

동점은 점수만으로 1·2·2·4를 부여한다. 0m/페이스 후보 없음은 참가자로 세지 않는다. userId는 표시 순서이며 순위를 깨지 않는다. 티어 상승 임계값 다중 통과를 모두 평가한다. 주간 평가 lease·재시도는 기획서 05의 processing_jobs 규칙을 따른다. 사용자 lock과 주 경계 lock은 항상 주 경계 lock → userId 정렬 순서로 취득하여 역순 경합을 피한다.

과거 주 공개 API·익명 순위 보관·전체 재랭킹을 만들지 않는다. 완료된 내부 상세 입력은 기존 진단 보관 상한 8주 후 제거한다. 미완료 평가가 8주를 넘으면 해당 작업의 재현에 필요한 최소 봉인 입력을 제한된 pending archive로 원자 이동하여 작업 종료까지 유지한 뒤 삭제한다. 무기한 보관을 위해 완료 상태를 고의로 미루지 않고 운영 경보를 발생시킨다. 탈퇴는 완료/미완료/보관 기간보다 우선하며 사용자 입력을 즉시 삭제한다. 이미 계산한 다른 사용자 순위는 탈퇴로 재랭킹하지 않는다. 따라서 봉인 시 각 사용자별 거리·페이스 공동 등수를 함께 확정해 두며 작업 재실행은 그 등수를 읽는다.

## 삭제·회수·소비자

일반 기록 삭제/정정은 진행률을 다시 계산하고 획득은 유지한다. 원본 연결을 제거하며 개인을 추적할 수 있는 삭제된 러닝 근거를 별도 테이블에 남기지 않는다. 삭제된 원본을 참조하는 미발행 BADGE_EARNED는 취소하며 이미 발행된 사본은 기존 삭제 파이프라인에 포함한다. 획득 상태 정본은 A DB이므로 알림 취소로 획득을 취소하지 않는다. 유효 근거가 없는 LOCKED 항목의 진행률은 0이다. 공개 개인정보 고지·원본 삭제 경로는 기획서 01 및 ingestion-contract.md와 연결한다.

부정 확정 감사의 별도 참조(auditRef; 개인 상세를 넣지 않는 내부 식별자), 영향을 받는 badgeCode와 원래 획득 근거의 불충족 확인이 있어야 회수한다. 단순 보고 품질 플래그 수신만으로 회수하지 않는다. 이미 삭제되어 확인할 수 없는 근거로 부정을 추정하지 않는다. user_badges의 EARNED→REVOKED와 BADGE_REVOKED outbox를 원자 커밋한다. 동일 코드 재지급은 하지 않는다. 일반 무효화에는 회수 이벤트를 발행하지 않는다.

Kafka는 gamification.v1, key=userId, 공통 7필드 필수, deviceId=null이다. BADGE_EARNED/BADGE_REVOKED 모두 payload v2이다. sourceRunId는 UUID v4 또는 null이고 sourceWeekId는 ISO 주(`YYYY-Www`) 또는 null이다. 최초 지급은 둘 중 하나만 non-null이며 계정 삭제 시 미발행 이벤트도 취소한다. 이미 발행된 원본/분석 사본은 기존 개인정보 삭제 파이프라인 대상으로 포함한다.

소비자는 (userId,badgeCode)별 가장 큰 badgeRevision의 절대 상태만 반영한다. BADGE_REVOKED(2)가 먼저 와도 tombstone 상태를 저장하여 뒤늦은 BADGE_EARNED(1)로 복구하지 않는다. 동일 revision·동일 본문은 무시하고 다른 본문은 격리/경보한다. eventId 재발행은 원래 ID를 유지한다. 계정 삭제 이후 늦은 이벤트는 기존 계정 tombstone으로 거부한다. 클라이언트 /events/batch에는 이 두 이벤트를 제출할 수 없다.

## HTTP 상태와 호환성

GET /badges는 인증 계정 본인만 조회한다. userId 입력이나 타인 조회 path는 없다. 카탈로그 전량과 진행률의 마지막 스냅샷을 반환하며 asOf는 그 조회 스냅샷 시각, progress.updatedAt은 개별 집계 시각이다. evaluationStatus=PENDING/READY/FAILED는 현재 계정 후속 평가 상태다. 진행률은 0 ≤ currentValue ≤ targetValue, 카탈로그와 targetValue/unit 일치, code 중복 금지다. 순위 성취 진행률은 0/1, 티어 진행률은 최대 도달한 보유 입력 티어다. 온보딩 필수 회차를 완료해도 러너 상태 생성 대기 중이면 LOCKED/PENDING을 표시하고 지급하지 않는다. EARNED/REVOKED에서는 earnedAt과 양의 revision이 필수이며 LOCKED에서는 earnedAt=null, revokedAt=null, badgeRevision=0이며 sourceRunId/sourceWeekId/achievedTier도 null이다. REVOKED만 revokedAt을 가진다. 배열 관계와 인증/시각/DB 불변식은 애플리케이션에서도 검증한다.

## catalogVersion 2 마이그레이션

25종 코드는 유지하되 ONBOARDING_COMPLETE는 STATE_INITIALIZED 0/1, FIRST_RECOMMENDED_RUN은 FIRST_PRESCRIBED_RUN 조건으로 바꾼다. 이름은 첫 처방 러닝 완료다. 기존 v1 획득은 보존하고 신규 지급은 v2 기준, 회수 이벤트는 획득 당시 카탈로그 버전을 사용한다. 이 변경은 사용자 요청 모델 교체에 따른 명시적 기준 개정이며 무배포 조건 덮어쓰기를 일반 허용하는 정책이 아니다.

RunDetail은 snake_case badge_status/new_badges, /badges 응답은 기존 camelCase를 유지한다. 기존 badgeRevision은 사용자별 최초 획득1/회수2로 유지한다. report_status=PENDING/PROCESSING일 때 PENDING/[], READY 뒤 평가 완료는 READY, 재시도 소진은 FAILED/[]다. report 재처리로 PENDING이 되면 새 획득을 보여주지 않으며 재평가 후 최초 귀속 목록을 복구한다. state_initialized가 참이면 입문자 분기도 ONBOARDING_COMPLETE를 지급한다.

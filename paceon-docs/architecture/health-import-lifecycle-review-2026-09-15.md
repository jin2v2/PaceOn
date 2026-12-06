# 러닝 시간 제한·건강 기록 가져오기 리뷰 보완

## 시간 제한 계약

`RunningGoal.limitSeconds`와 워치 시작 API를 nullable에서 `int`로 통일했다. 자유 러닝은 `0`, 목표·테스트 러닝은 `minutes * 60`이다. 네이티브 전송 계층에는 이미 `null → 0` 방어가 있었으며, 이번 변경으로 상위 모델과 전송 계약도 일치한다. 실제 MethodChannel 호출에 정수 `0`·`600`이 포함되는지 테스트한다.

## DB 종료 순서

기존 부모 Job의 완료 콜백도 자식 종료를 기다린다. `cancel()` 직후 진행 중인 자식 IO와 무관하게 완료 콜백이 실행된다는 해석은 맞지 않는다. [Kotlin Job.join 공식 문서](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/-job/join.html)를 기준으로 공통 `HealthBridgeLifetime`에서 취소 → 모든 자식 작업 join → IO 스레드에서 DB close 순서를 명시했다.

종료 호출은 멱등이며 종료 후 요청은 `CANCELLED`로 응답한다. SDK 조회를 무조건 끝내도록 `NonCancellable`로 감싸지는 않는다. 실행 중인 동기 SQLite 트랜잭션의 `finally/endTransaction`이 완료된 후 DB를 닫는다. 프로세스 강제 종료 후 복구는 SQLite 트랜잭션에 맡긴다.

## 전체 기간과 삭제 정책

`days == 0`의 EPOCH부터 조회하는 범위는 유지한다. 임의의 몇 년 전 날짜로 제한하면 정상적인 과거 기록을 제외할 수 있기 때문이다. [Samsung InstantTimeFilter 공식 문서](https://developer.samsung.com/health/data/api-reference/-shd/com.samsung.android.sdk.health.data.request/-instant-time-filter/index.html)는 Instant 시간 범위를 제공하지만, 모든 기기의 전체 과거 기록 반환까지 보장하지 않는다.

따라서 Samsung Health와 Health Connect 모두 `replaceWindow`를 `mergeWindow`로 변경했다. 모든 페이지와 권한 확인이 성공한 뒤에만 원본 ID 기준 추가·갱신하고, 응답에 없는 행은 삭제하지 않는다. 빈 전체 응답도 기존 캐시를 보존한다. 범위 밖의 입력이나 저장 오류는 트랜잭션 전체를 롤백하고 마지막 가져오기 시각도 유지한다. 원본 데이터 JSON과 필드 이름은 바꾸지 않는다.

반환 형식 호환을 위해 `removed`는 유지하되 항상 `0`이다. 원본 앱에서 지운 기록도 자동 삭제되지 않는다. 사용자가 가져온 기록 비우기를 실행하면 캐시가 삭제된다. 자동 삭제 동기화는 향후 명시적인 원본 삭제 이벤트를 처리할 때 도입해야 한다. 마지막 가져오기 시각은 성공한 조회 시각이며, 원본 전체 이력의 완전성을 뜻하지 않는다.

## 검증

- Flutter: 자유·목표·테스트 시간 제한과 MethodChannel 페이로드 회귀 테스트.
- 네이티브: 부분/빈 전체 응답 시 기록 보존, 중간 쓰기 실패 시 롤백, 종료 중 실제 SQLite 커밋·롤백 완료 대기, 중복 종료 검증.
- 합성 데이터로 검증했으며 이번 보완에서 실기기의 개인 건강 기록을 다시 조회하지 않았다.

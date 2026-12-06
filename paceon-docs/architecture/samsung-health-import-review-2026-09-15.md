# Samsung Health 기존 데이터 연동 검토
> 후속 변경: 기본 경로를 [Samsung Health Data SDK 직접 가져오기](samsung-health-direct-2026-09-15.md)로 전환했다. 아래 내용은 기존 Health Connect 경로의 검토 이력이다.
검토·구현일: 2026-09-15. Health Connect를 통한 Samsung Health 이전 러닝 가져오기를 구현했다. 아래 검토 내용에 이어 실제 적용 범위를 기록한다.

## 실제 구현 범위

- 진입: 설정 → Samsung Health → 기록 가져오기. 처음 시작하기의 워치 연결 단계에서도 열 수 있다.
- Android Health Connect SDK 1.1.0. Samsung Health 출처의 달리기·트레드밀 세션만 읽는다. 운동 권한 필수, 거리·심박 권한 선택. 90일·365일 조회에는 기기 지원과 이전 기록 읽기 권한이 필요하다.
- 사용 순서: Samsung Health에서 Health Connect 공유 허용 → PaceOn에서 읽기 권한 연결 → 30/90/365일 선택 → 기록 가져오기 → 마이의 러닝 기록에서 확인.
- 가져오는 값: 원본 ID·수정 시각·시작/종료 시각·제목·운동 유형, 같은 출처와 세션 시간 범위의 거리 합계·평균 심박. 없는 값은 null로 보존한다. 소요 시간은 종료−시작이며 일시정지를 포함한다. 원본의 실제 운동 시간이라고 표시하지 않는다.
- 별도 SQLite `health-imports.db`에 저장한다. 원본 ID로 중복을 막고 갱신한다. 전체 페이지 조회가 성공하면 추가·갱신하며 응답에 없는 기존 기록도 유지한다. 실패나 권한 철회 시 부분 결과를 저장하지 않는다.
- 외부 기록 상세는 라이브 `RunningController`에 주입하지 않는다. 기존 워치 JSON·업로드 경로·초기 테스트 인정·랭킹·AI 분석에 사용하지 않는다. GPS 경로는 이번 범위에 없다.
- 연결 해제는 Health Connect 읽기 권한을 철회한다. 기기에 이미 저장된 사본은 별도 삭제 버튼으로 지운다. Samsung Health 원본에는 쓰거나 삭제하지 않는다.
- 자동 검증: Flutter 가져오기·권한 거부·중복 조작·현재 러닝 분리 테스트, Android SQLite 재시작·중복 갱신·범위 삭제·실패 롤백 테스트. 실제 Samsung Health 계정 및 기기로의 대조는 아직 수행하지 않았다.
- 앱 계정 인증과 서버 업로드는 기존처럼 연결되지 않았다. 공개 배포 시 Health Connect 접근 신청 및 공개 개인정보처리방침은 별도 배포 준비 대상이다.
검토일: 2026-09-15. 이번 변경은 UI 수정과 기술 검토까지이며 건강 데이터 SDK·권한·실제 가져오기는 추가하지 않았다.

## 결론

사용자의 동의를 받아 기존 운동·심박·걸음·수면 등 지원 데이터를 가져올 수 있다. 삼성 계정으로 로그인만 하면 서버에서 전체 이력이 내려오는 방식이 아니라, 휴대폰의 Samsung Health 또는 Health Connect 데이터 저장소를 읽는 방식이다. 마이에서는 가져온 러닝 기록을 보여주고 설정에서는 연결·가져올 기간·권한·마지막 동기화를 관리하는 구성을 권장한다.

| 경로 | 적합한 범위 | 핵심 조건 |
| --- | --- | --- |
| Samsung Health → Health Connect → Pace On | MVP의 운동 이력 연동, 추후 다른 건강 앱 확장 | Samsung Health가 Health Connect에 공유한 기록만 접근 가능. 양쪽 데이터 권한 필요 |
| Samsung Health Data SDK → Pace On | Samsung Health 저장소의 과거 운동 이력을 직접 조회해야 할 때 | 사용자 동의와 배포용 파트너 등록 필요. 패키지명·SHA-256 서명 등록 |

Samsung 공식 FAQ는 Health Connect를 통한 운동·심박·수면 등의 공유와 워치→휴대폰→Health Connect 흐름을 설명한다. 동기화는 즉시 수신되는 워치 센서 스트림과 다르므로 현재 러닝 측정 경로를 대체하지 않는다. [Samsung Health Connect FAQ](https://developer.samsung.com/health/health-connect-faq.html)

## 과거 기록 범위

Health Connect의 기본 조회 시작점은 최초 권한 승인일보다 30일 전이다. 그 이전 자료는 `READ_HEALTH_DATA_HISTORY` 추가 권한과 해당 기능 지원 여부 확인이 필요하다. 권한을 넓혀도 Health Connect에 존재하지 않는 기록이 생기지는 않는다. 삼성의 문서는 새로 생성·변경된 데이터 동기화를 설명하므로, 수년 전 기록이 최초 연결 시 전부 소급 동기화된다고 보장할 수 없다. 실제 사용자 기기에서 최초 연결 전 기록을 대조해야 한다. [Android 조회 정책](https://developer.android.com/health-and-fitness/health-connect/read-data), [Samsung 동기화 설명](https://developer.samsung.com/health/health-connect-faq.html)

Samsung Health Data SDK는 Samsung Health 저장소를 데이터 종류·기간·출처로 조회하며 변경·삭제 내역 조회도 제공한다. 따라서 장기간의 삼성 기록이 핵심 요구라면 직접 SDK의 실기기 검증을 병행하는 편이 적합하다. 다만 확인한 문서만으로 무제한 보관 기간이나 모든 기록의 모든 필드 제공을 보장할 수 없다. [Data access](https://developer.samsung.com/health/data/guide/features/data-access.html)

## 가져올 데이터와 서비스 적용 제안

- 우선 러닝 세션과 기록에 실제 포함된 거리·소요 시간·심박을 대상으로 한다. 누락 값은 0으로 채우지 않는다. GPS 경로는 별도 범위·권한을 검증한 뒤 추가한다.
- SDK 지원 목록에는 Exercise, Exercise location, Heart rate, User profile 등이 포함된다. User profile 지원이 삼성 계정의 이메일·인증 정보를 로그인 수단으로 제공한다는 뜻은 아니다. 사용자 신원·가입 흐름과 건강 데이터 가져오기를 분리한다. [Samsung SDK 지원 항목](https://developer.samsung.com/health/data/overview.html)
- 외부 기록에는 출처, 원본 ID, 원본 수정 시각, 시작·종료 시각, 가져온 시각을 저장한다. 반복 가져오기와 양쪽 경로에서 같은 운동을 읽었을 때 중복 등록을 막는다.
- 서비스 정책 제안: 외부 기록은 마이의 운동 이력·기초 통계에 활용하고, 처방 준수·검증된 1km 랭킹·레벨·뱃지에 반영할지는 별도로 정의한다. 외부 요약 기록만으로 서비스의 원시 센서·처방 검증을 통과한 것으로 간주하지 않는다.

## 우리 코드에 연결하는 위치

현재 `apps/mobile`은 Flutter이며 Android 앱 ID는 `com.isixs.paceon`이다. 기존 RunningController의 러닝 복원·진행 상태에 가져온 운동을 주입하면 재개/결과/업로드 상태가 섞일 수 있다.

구현 제안은 Android Kotlin 조회 어댑터 → Flutter 전용 가져오기 저장소 → 마이의 기록 목록이다. 기존 네이티브 채널 방식과 맞추되 별도의 외부 기록 모델을 둔다. 계정 연동 후 사용자별 저장·삭제 정책을 적용한다. 설정의 ‘Samsung Health에 연결’에서 범위와 기간을 선택하고, 성공 건수·마지막 동기화·오류·권한 철회를 표시한다.

SDK 직접 경로는 Android 10+, Samsung Health 6.30.2+, Java 17+ 조건이 있고 에뮬레이터를 지원하지 않는다. 개발자 모드로 개발 검증할 수 있지만 일반 사용자 배포에는 파트너 등록이 필요하다. [SDK 요구사항](https://developer.samsung.com/health/data/overview.html), [배포 및 권한 FAQ](https://developer.samsung.com/health/data/faq.html)

## 구현 전 검증 항목

1. 기존 러닝 이력이 있는 실기기에서 Health Connect 최초 연결 전·후 및 30일 이전 기록을 대조한다.
2. 러닝 유형, 시간, 거리, 심박의 필드 존재 여부와 원본 화면 수치를 비교한다.
3. 부분 권한 허용·권한 철회·동기화 지연·재가져오기·원본 수정/삭제를 검증한다.
4. 수년 전 이력 전체가 필수면 직접 SDK의 기간 조회 결과와 비교하고 파트너 등록 가능 여부를 확인한다.

권장 순서: Health Connect로 MVP 읽기 연동을 검증하고, 과거 이력의 누락 범위가 요구를 충족하지 못할 때 Samsung Health Data SDK 직접 연동을 선택한다.

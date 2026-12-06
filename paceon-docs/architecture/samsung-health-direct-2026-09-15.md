# 삼성헬스 직접 가져오기

2026-09-15. 기존 Health Connect 검토 문서의 기본 연동 경로를 이 문서로 대체한다.

## 앱에서 사용

설정 또는 처음 시작하기 → Samsung Health에 연결 → 운동 읽기 허용 → 전체/30/90/365일 → 러닝 기록 가져오기. 삼성헬스가 이 휴대폰에 저장하고 SDK로 제공하는 완료된 달리기·트랙 러닝·트레드밀 세션을 읽는다. 계정 자동 동기화와 Health Connect 공유는 이 경로의 조건이 아니다. 다른 기기나 클라우드에만 있는 데이터까지 읽는 것은 아니다.

Health Connect는 화면 하단의 선택 경로로 유지한다. 이 경로는 여전히 삼성헬스가 Health Connect에 공유한 러닝만 읽으며, 다른 앱 출처 전체를 가져오는 기능은 아니다.

## 실제 SDK 및 저장

- 사용자가 제공한 공식 Data SDK 1.1.0 AAR. 패키지 `com.samsung.android.sdk.health.data`.
- EXERCISE 읽기 권한 하나를 요청하고 전체 페이지를 조회한다. 쓰기 권한은 요청하지 않는다.
- `HealthDataPoint.uid`와 세션 시작 시각으로 ID를 구성한다. 복합 운동에서는 달리기 세션만 표시한다.
- `ExerciseSession.duration`을 운동 시간으로, `distance`를 m, `meanHeartRate`를 bpm으로 보존한다. 경과 시간은 시작~종료 차이로 별도 보존한다. 소수 수치와 누락값을 임의로 채우지 않는다.
- 앱 조회용 모델 외에 `sourceData`에 원본 uid/clientDataId/startTime/endTime/updateTime/dataSource 및 선택한 세션의 시작/종료/duration/exerciseType/distance/meanHeartRate/customTitle을 보존한다. SDK 전체 원본이나 GPS·로그를 복제하는 것은 아니다.
- 직접 연결은 `samsung-health-imports.db`, 기존 경로는 `health-imports.db`. 모든 페이지가 성공하면 원본 키 기준으로 추가·갱신한다. 응답에서 빠진 기록은 삭제하지 않는다. 실패하면 기존 저장본과 마지막 가져오기 시각을 유지한다.
- 두 경로에서 같은 러닝을 가져오면 출처를 표시하고 각각 유지한다. 임의의 시각·거리 유사도 기준으로 병합하지 않는다.
- 가져온 복사본만 앱 내부 저장. 서버 전송, 워치 업로드 모델 변경, 분석·랭킹·초기 테스트 반영 없음.
- 직접 SDK에는 권한 철회 API가 없어 삼성헬스를 여는 권한 관리 버튼을 제공한다. 사용자가 삼성헬스 설정에서 권한을 해제한다. PaceOn 복사본 삭제는 별도 버튼이다.

## 실행 조건

SDK 요구사항으로 Android 최소 버전을 API 29로 올렸다. Gson과 Kotlin Parcelize를 추가했다. 삼성헬스 6.30.2 이상 및 실기기가 필요하다.

일반 사용자 배포에는 삼성 파트너 등록과 실제 배포용 패키지·서명 인증서 등록이 필요하다. 미등록 개발 앱은 삼성헬스의 개발자 모드에서 테스트해야 한다. SDK 파일을 포함했다고 이 외부 승인 조건이 해결되는 것은 아니다.

공식 문서: [SDK 개요](https://developer.samsung.com/health/data/overview.html), [FAQ](https://developer.samsung.com/health/data/faq.html).

## 검증

Flutter 정적 분석 및 단위·위젯 통합 테스트 191개 통과. 직접 채널 사용, 전체 기간 전달, 실제 수치/누락값과 운동 시간 보존, 운동 권한 필요 여부를 확인했다. 테스트 데이터는 합성 fixture이며 사용자의 기록 수입 성공을 의미하지 않는다. Android 저장소 테스트는 두 경로의 저장·삭제 독립성도 확인한다.

실기기 Galaxy S25 Ultra에 기존 데이터 유지 업데이트 설치 후 전체 기간 가져오기 화면에서 `14건 확인 · 14건 추가 · 0건 갱신 · 0건 삭제 반영`을 확인했다. 9월 14일 18:49 기록이 목록에 표시됐다. 삼성헬스 설정이나 계정 자동 동기화는 변경하지 않았다. 개별 기록 수치 대조는 미완료다. 건강기록 DB를 PC 임시파일로 복사하는 추가 검증은 자동 승인 검토가 민감정보 반출에 대한 별도 승인 부재로 거절하여 실행되지 않았다.

Android 저장소 테스트 5개와 debug APK 빌드 통과. `dart format .`은 기존 Android 빌드 산출물의 긴 경로 문제로 실패해 `dart format lib test`로 소스를 검증했다. 이어 `flutter analyze`, 단위·위젯 통합 `flutter test` 191개 통과.

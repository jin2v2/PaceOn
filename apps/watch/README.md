# PaceOn Watch

PaceOn의 Kotlin 기반 Wear OS 앱입니다. Compose for Wear OS UI와 Health
Services 운동 세션으로 러닝 상태와 실시간 지표를 표시합니다.

## 요구 사항

- JDK 17 이상
- Android SDK 37(컴파일), Android SDK 36(타깃)
- Wear OS 3(API 30) 이상 기기 또는 에뮬레이터

## 빌드

```powershell
.\gradlew.bat :app:assembleDebug
```

Android Studio에서는 이 디렉터리를 프로젝트로 연 뒤 Wear OS 기기를 선택해
`app` 구성을 실행합니다.

## Health Services

`ExerciseSessionService`가 `ExerciseClient` 운동 세션과 포그라운드 알림을
관리합니다. 기기에서 지원하는 심박수, 총거리, 속도만 요청하며 속도는 분/km
페이스로 변환해 화면에 전달합니다.

모바일 Data Layer 명령을 연결할 때는 다음 진입점을 사용합니다.

- 시작: `ExerciseSessionService.startRunning(context)`
- 일시정지: `ExerciseSessionService.pause(context)`
- 재시작: `ExerciseSessionService.resume(context)`
- 종료: `ExerciseSessionService.endRunning(context)`

## 후속 구현 지점

- Data Layer API를 통한 모바일 앱 명령 및 결과 동기화
- 완료된 운동 결과의 로컬 저장과 서버 업로드

현재 매니페스트는 휴대폰 앱 의존형(`standalone=false`)으로 표시합니다. 워치만으로
핵심 기능을 수행하도록 구현한 뒤 배포 정책에 맞게 이 값을 변경하세요.

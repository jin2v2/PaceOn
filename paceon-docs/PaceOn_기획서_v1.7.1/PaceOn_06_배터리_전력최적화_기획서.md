# Pace On 배터리 전력최적화 기획서

> 배포본 버전: v1.7.1 / 기준일: 2026-09-11

## 1. 수집 원칙

워치의 실제 RUN_METRICS_BATCH 입력을 기준으로 한다. 메트릭마다 자기 측정 시각을 보존하고 폰은 복사본을 새 측정으로 바꾸지 않는다. 서버 모델 어댑터가 stale·품질·활동 시간축을 계산한다. 테스트 타이머는 GPS 잠금 후 시작하고 effort_start_s를 저장한다. 워치 거리 원천 DISTANCE_TOTAL은 임의 GPS 경로 보정률을 적용하지 않는다.

## 2. 전송과 로컬 보존

폰 Kotlin은 워치 메시지·폰 구간 이벤트·세션 메타·미수신 receipt를 Room에 보존하고 chunk로 전송한다. 불규칙 빈도·20~46초 관찰 공백을 허용하되 고정 1Hz 리샘플링이나 자동값 채우기는 하지 않는다. 출시 POWER_SAVER 묶음 플러시 목표는 최대 30초이며 종료 ENDING/ENDED·사용자 조작은 즉시 플러시한다. 이는 네트워크 전송 정책이고 센서 측정 주기와 별개다.

수락 receipt를 확인한 chunk만 재전송 대상에서 해제한다. 저장 부족·권한 상실은 명시적으로 표시하며 공백을 가짜 표본으로 채우지 않는다. 서버/네트워크 중단 시 로컬 한도·재시도·인증 복구는 기획서 10을 따른다.

## 3. 자동 일시정지

가이드 세션은 계획 시계를 보존하기 위해 자동 일시정지 OFF를 통합 기본안으로 둔다. 자유 러닝도 가이드 §11의 OFF 권고를 기본값으로 사용하고 이후 사용자 설정을 따른다. 6분·12분 테스트는 자동 정지 OFF로 시작하며 노력 구간 내 실제 일시정지가 있으면 회차 무효다. 수동/자동 전이 상태를 별도로 기록한다. 서버 모델의 속도 0.3m/s·10초 정지 규칙은 사후 활동 시간축 규칙이며 폰 앱의 버튼 상태를 소급 변경하지 않는다. 모델이 반환한 pauses와 폰 이벤트를 리포트에서 사용한다.

## 4. 전력 검증

초당 3~4 메시지와 약 3초 HR 갱신의 실기기 관찰을 부하 가정으로 시험한다. 워치/폰 각각 GPS 잠금 전후·백그라운드·화면 켜짐·TTS·Bluetooth 재연결·20분 이상 러닝·12분 테스트의 배터리·누락·coverage를 측정한다. 센서 중복 구독과 Flutter 주기 타이머를 금지하고 네이티브 FGS가 세션을 소유한다. 합성 테스트 통과를 실제 전력·GPS 편향 검증으로 보지 않는다.

## 5. 음성과 실패 복구

Qwen3-TTS 자산은 사전 생성·전량 앱 내장한다. 거리 안내 간격 1/2/3/5km와 POWER_SAVER를 유지한다. 클립 재생 실패는 모델 보고·전송을 막지 않는다. 프로세스 복구 시 진행 중 세션·chunk receipt·마지막 워치 상태를 조회하고 INTERRUPTED 상태에서 재개/종료를 안내한다.

## 6. Android 필수 설정

### 6.1 빌드 기준과 휴대폰

v1.5.2의 설계 기준은 휴대폰 minSdk=26, 워치 minSdk=30, 양쪽 targetSdk=36·compileSdk=36이다. 이는 지원 범위를 정한 프로젝트 결정이며 최신 SDK 번호를 뜻하지 않는다. 선택 Flutter/플러그인/Samsung 라이브러리 버전은 개발 착수 전 빌드로 호환성을 검증해 잠금 파일에 고정한다. 지원 범위를 바꾸면 이 표와 Manifest·테스트를 함께 변경한다.

휴대폰 Manifest(폰 단독 위치 어댑터용 구성 예시; 워치 원문 릴레이에서 폰 위치로 거리를 대체하지 않음):

```xml
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<!-- application 내부 -->
<service android:name=".running.RunningTrackingService"
         android:foregroundServiceType="location"
         android:exported="false" />
```

휴대폰은 BODY_SENSORS·READ_HEART_RATE를 요청하지 않는다. 위치·알림 권한 UX는 Flutter가 안내하고 실제 요청은 Android에서 수행한다. 대략적 위치만 허용되면 고정밀 러닝 시작 전에 정밀 위치 안내를 제공한다.

### 6.2 워치 권한

| 실행 기기 API (target=36 기준) | 심박 런타임 권한 |
| --- | --- |
| 30~35 | android.permission.BODY_SENSORS |
| 36 이상 | android.permission.health.READ_HEART_RATE |

```xml
<uses-feature android:name="android.hardware.type.watch" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
<uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_LOCATION" />
<!-- 걸음 기반 측정을 사용하는 구성 -->
<uses-permission android:name="android.permission.ACTIVITY_RECOGNITION" />
<uses-permission android:name="android.permission.BODY_SENSORS"
                 android:maxSdkVersion="35" />
<uses-permission android:name="android.permission.health.READ_HEART_RATE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_HEALTH" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.WAKE_LOCK" />
<!-- application 내부 -->
<meta-data android:name="com.google.android.wearable.standalone"
           android:value="false" />
<service android:name=".running.WatchExerciseService"
         android:foregroundServiceType="health|location"
         android:exported="false" />
```

API에 따라 해당 심박 권한을 요청·확인한 후 서비스를 시작한다. 워치는 심박과 거리·속도·페이스·운동 상태를 함께 수집한다. GPS 잠금과 DISTANCE_TOTAL이 테스트 입력이므로 위치 권한·location FGS를 포함한다. 걸음 기반 측정을 사용하는 구성은 해당 활동 인식 권한을 함께 선언·요청한다. 칼로리는 모델에서 미사용이다. 상시 PassiveMonitoringClient 수집은 이번 범위에서 제외한다. 워치 화면에서 사용자가 "러닝 연결 준비"를 눌러 권한 및 health 서비스 시작을 완료한 후 휴대폰 시작 명령을 받는다. 백그라운드 원격 명령만으로 while-in-use 권한의 서비스를 새로 시작할 수 있다고 가정하지 않는다. 준비되지 않은 워치는 폰에 준비 필요 상태를 반환한다. 폰 단독 입력은 별도 어댑터 검증 완료 뒤에만 같은 WatchMessage 형식으로 제공하며, 현재 검증 완료 기능으로 간주하지 않는다.

### 6.3 서비스 생명주기

휴대폰 서비스는 사용자가 앱의 러닝 시작을 누른 시점에 시작한다. 워치 서비스는 위의 사용자 준비 동작으로 시작한다. 타입·런타임 권한·실제 사용을 일치시키고 지속 알림을 제공한다. 앱이 백그라운드에 있을 때 임의로 Activity나 센서 서비스를 재시작하지 않는다.

### 6.4 종료·권한 철회·복구

- 사용자 강제 중지나 권한 철회 이후 자동으로 센서 수집을 재개하지 않는다.
- 다음 앱 진입 시 저장된 clientRunId/seq를 읽고 "기록이 중단됐어요"를 표시해 복구 종료 또는 재개를 선택하게 한다. 재개 전 권한을 다시 확인하고 공백을 기록한다.
- Flutter 엔진만 재생성된 경우에는 살아 있는 서비스의 snapshot을 받아 중복 run을 만들지 않는다.
- 배터리 제한 설정 안내는 선택 사항이다. 제조사 동작 차이는 실기기에서 검증한다.

위 Manifest는 수집 책임을 맞춘 설계 예시다. health/location 타입은 실제 사용하는 센서와 해당 권한이 준비된 경우에만 시작한다. 심박 거부 시 health 수집을 시작하지 않고 허용된 위치 운동을 진행한다. 구체 플랫폼·SDK별 권한 적용은 선택된 라이브러리와 실기기 빌드에서 검증한다.

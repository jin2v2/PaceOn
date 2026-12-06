# PaceOn 외부 서비스 가입 및 활용 정보

> 프로젝트: PaceOn · SSAFY S15P21B210  
> 작성일: 2026-09-28  
> 소스 기준: `develop`, `487185a3e43338c17c560c24de70d91961ec65da`  
> 계정 소유자·발급 키의 실제 값은 문서에 포함하지 않는다. 콘솔 설정 절차와 소스 연동 항목을 정리하며, 팀 계정의 승인·과금·배포 상태는 별도 확인 대상이다.

## 1. 외부 서비스 사용 현황

| 외부 서비스 | PaceOn 활용 목적 | 필요한 정보·권한 | 사용 시점 |
|---|---|---|---|
| Google Cloud / Google Identity | Google 로그인, ID 토큰 검증 | 웹 OAuth 클라이언트 ID, Android OAuth 등록, 패키지명·SHA-1 | 사용자 로그인 |
| Google Maps Platform | 앱의 지도·러닝 경로 표시 | Maps SDK for Android 키, Android 앱 제한 | 지도 화면 |
| Samsung Health Data SDK | 삼성헬스의 과거 운동 기록 읽기 | 사용자 읽기 권한, 개발자 모드 또는 파트너 등록 | 선택적 기록 가져오기 |
| SSAFY GMS | 분석 리포트를 설명하는 AI 문장 생성 | 발급된 GMS 키, 모델 접근 권한 | 러닝 분석 완료 후 서버 |
| SSAFY GitLab | 소스 저장, MR, CI/CD | 프로젝트 접근 권한, Runner·CI 변수 관리 권한 | 개발·배포 |
| Docker Hub | API·Worker·데이터 이미지 저장·배포 | 저장소 권한, 사용자명·접근 토큰 | CI 발행·서버 pull |
| 서버·DNS·TLS 관리 환경 | API HTTPS 및 서비스·데이터 서버 운영 | SSH 접근, 도메인·인증서 관리 권한 | 인프라 운영 |

Google Play services Wearable Data Layer와 Health Services는 기기 통신·센서용 SDK다. 별도의 PaceOn 서버 API 키를 발급받는 서비스가 아니다. Hugging Face의 Qwen3-TTS 모델은 음성 자산을 다시 생성할 때 사용하는 빌드 자원이며, 앱 실행 중 접속하는 TTS 서비스가 아니다.

## 2. Google 로그인

### 2.1 PaceOn 인증 흐름

1. 휴대폰에서 Google 계정을 선택하고 Google ID 토큰을 받는다.
2. 앱이 `POST /api/auth/google`로 ID 토큰을 보낸다.
3. 서버가 Google 토큰과 대상 웹 클라이언트 ID를 검증한다.
4. PaceOn의 access/refresh token을 발급하며 앱은 이를 안전 저장소에 보관한다.
5. 신규 계정은 정보 이용 안내·프로필 입력·워치 연결로, 프로필 완료 계정은 홈으로 이동한다.

PaceOn의 현재 로그인은 모바일 ID 토큰 교환 방식이다. 별도의 `/api/auth/oauth/google/callback` Redirect URI나 서버 Client Secret을 요구하는 브라우저 authorization-code 흐름을 이 구성에 추가하지 않는다.

### 2.2 가입·프로젝트 등록

1. 팀 관리 Google 계정으로 [Google Cloud Console](https://console.cloud.google.com/)에 로그인하고 프로젝트를 선택하거나 생성한다.
2. Google Auth Platform의 앱 이름·지원 연락처·대상 사용자·동의 화면을 설정한다. 테스트 상태라면 시연 계정이 허용되는지 확인한다.
3. **웹 애플리케이션** OAuth 클라이언트를 생성한다. 이 Client ID를 앱의 server client ID와 서버의 검증 대상으로 사용한다.
4. 같은 프로젝트에 **Android** OAuth 클라이언트를 생성한다.
5. 패키지명은 `com.isixs.paceon`, 인증서 지문은 실제 설치 APK를 서명한 키의 **SHA-1**로 등록한다.

웹·Android 클라이언트 구분과 패키지·지문 등록은 [Google의 Android 로그인 설정 안내](https://codelabs.developers.google.com/sign-in-with-google-android)를 따른다. 본 프로젝트의 Flutter·SDK 버전은 저장소 설정을 유지한다.

### 2.3 프로젝트 설정

```dotenv
# 앱: apps/mobile/.env
GOOGLE_OAUTH_CLIENT_ID=<웹 OAuth 클라이언트 ID>
PACEON_API_BASE_URL=https://dev-api.paceon.world/

# 서버: /etc/paceon/service-server/dev-infra.env
GOOGLE_OAUTH_CLIENT_ID=<앱과 동일한 웹 OAuth 클라이언트 ID>
```

Flutter 빌드에서는 `--dart-define=GOOGLE_OAUTH_SERVER_CLIENT_ID=<웹 클라이언트 ID>`로도 전달할 수 있다. Android용 Client ID를 server client ID 위치에 넣지 않는다.

설치 APK의 서명 확인 예시:

```powershell
apksigner verify --print-certs <설치할-APK-경로>
```

`apksigner`는 Android SDK Build Tools 경로에서 실행한다. debug·release·스토어 배포는 실제 서명이 다를 수 있으므로 각각 해당 지문을 등록한다. 폰·워치 간 Data Layer 통신도 동일 패키지·서명이 맞아야 한다.

로그인 검증은 시연 계정 선택 → 서버 토큰 발급 → 프로필 또는 홈 진입까지 확인한다. 계정 선택 직후 취소·재인증 오류가 발생하면 웹 Client ID, Android 패키지명, 설치 APK의 지문을 함께 확인한다.

## 3. Google Maps Platform

### 3.1 활용 및 등록

Google Maps는 지도 배경과 위치 기반 러닝 경로 표시에 사용한다. 위치 측정 권한과 Maps 사용 권한은 별개다.

1. [Google Cloud Console](https://console.cloud.google.com/)에서 사용할 프로젝트를 선택한다.
2. Maps Platform의 계정·결제 요건을 확인하고 **Maps SDK for Android**를 활성화한다.
3. API 키를 생성한다.
4. 애플리케이션 제한을 **Android 앱**으로 지정하고 패키지명 `com.isixs.paceon` 및 설치 APK의 SHA-1을 등록한다.
5. API 제한을 Maps SDK for Android에 맞춰 지정한다.

설정 요건은 [Maps SDK for Android 시작 안내](https://developers.google.com/maps/documentation/android-sdk/get-api-key), 키 제한은 [Google Maps 보안 안내](https://developers.google.com/maps/api-security-best-practices)를 따른다.

### 3.2 프로젝트 설정과 확인

```dotenv
# apps/mobile/.env 또는 Android 빌드 프로세스 환경변수
GOOGLE_MAPS_API_KEY=<Android 앱 제한을 적용한 키>
```

`apps/mobile/android/app/build.gradle.kts`가 값을 읽어 Android manifest에 전달한다. 키를 변경하면 APK를 다시 빌드한다. 이 키는 앱에 포함되는 클라이언트용 키이므로 패키지·서명·API 제한이 필요하다. 서버용 비밀키를 이 항목에 넣지 않는다.

앱에서 지도 타일과 실제 기록 경로가 표시되는지 확인한다. 지도만 비어 있으면 SDK 활성화, 결제 상태, 키 제한과 APK 서명을 확인하고, 경로만 없으면 위치 권한·GPS·기록 데이터 수신 상태를 확인한다. 사진 꾸미기의 경로 스티커는 수신 좌표로 그리므로 지도 타일과 별개다.

## 4. Samsung Health Data SDK

### 4.1 활용 범위

설정의 **Samsung Health → 기록 가져오기**에서 사용자가 허용한 과거 운동 기록을 읽는다. 현재 워치 러닝 측정은 Health Services가 담당한다. 가져온 과거 기록이 PaceOn의 초기 R1·R2·R3 테스트를 대체하지는 않는다.

### 4.2 SDK 준비·접근 설정

프로젝트에는 Data SDK 1.1.0을 사용하며 다음 AAR을 참조한다.

```text
apps/mobile/android/app/libs/samsung-health-data-api-1.1.0.aar
```

프로젝트의 SDK 인계 안내 기준 요구 환경은 Android API 29 이상, Samsung Health 6.30.2 이상이다. 개발 테스트는 삼성헬스의 Data SDK 개발자 모드를 사용하고, 배포용은 Samsung 파트너 등록 절차에 따라 앱 패키지명과 실제 서명 인증서의 **SHA-256**을 등록한다. 개발자 모드 허용을 배포 승인으로 간주하지 않는다. [Samsung 앱 검증 안내](https://developer.samsung.com/health/data/guide/app-verification.html), [개발자 모드 안내](https://developer.samsung.com/health/data/guide/developer-mode.html)

1. 팀 관리 계정으로 [Samsung Developer](https://developer.samsung.com/health/data/overview.html)에서 SDK·파트너 등록 안내를 확인한다.
2. 배포 범위에 맞게 `com.isixs.paceon`과 서명 지문, 필요한 데이터 종류를 등록한다.
3. 테스트 기기에 삼성헬스와 PaceOn을 설치하고 허용된 실행 환경을 준비한다.
4. PaceOn에서 운동 데이터 읽기 권한을 요청하고 사용자가 직접 허용한다.
5. 전체·30일·90일·365일 중 가져올 기간을 선택해 기록을 확인한다.

파트너 승인 여부와 등록 지문은 팀 콘솔에서 확인해야 한다. OAuth의 SHA-1과 Samsung 등록의 SHA-256을 혼동하지 않는다. SDK가 제공하지 않는 심박·거리 값은 임의로 채우지 않는다.

## 5. SSAFY GMS — AI 러닝 해설

### 5.1 활용 흐름

수치 분석 Worker가 리포트를 저장하고 완료 이벤트를 발행하면 API의 AI 해설 처리가 GMS를 호출한다. 입력에 있는 러닝 수치와 이력을 바탕으로 **오늘의 러닝**, **이번 러닝의 특징**, **평소와 비교**, **기록 추세** 등 설명을 생성한다. 정보가 부족한 구역은 생략될 수 있다.

관련 API는 수치 리포트 `GET /api/runs/{run_id}/report`, AI 해설 `GET /api/runs/{run_id}/comment`, 다음 러닝 제안 `GET /api/suggestions/next`로 구분된다. GMS 호출은 서버에서 수행한다.

### 5.2 이용 권한과 설정

팀에 제공된 SSAFY 계정으로 [GMS 포털](https://gms.ssafy.io/)의 이용 권한과 키 발급·모델 목록을 확인한다. 계정별 승인 방법·잔여 이용량·현재 사용 가능한 모델은 공개 페이지에서 확인되지 않아 단정하지 않는다. 아래 항목은 프로젝트 소스의 실제 설정명이다.

```dotenv
AI_COMMENT_ENABLED=true
AI_COMMENT_TOPIC=paceon.dev.run.report.ready.v2
AI_COMMENT_GROUP=paceon-ai-comment
GMS_BASE_URL=https://gms.ssafy.io/gmsapi
GMS_API_KEY=<발급받은 GMS API 키>
GMS_MODEL=gpt-5.4-mini
AI_PROMPT_VERSION=v0.1
```

- 보관 위치: `/etc/paceon/service-server/dev-infra.env` 등 서버 환경 파일.
- `GMS_BASE_URL`은 위의 gateway 루트를 지정한다. 코드가 OpenAI 계열의 `/api.openai.com/v1/chat/completions` 경로를 구성한다.
- 기본 모델명은 `gpt-5.4-mini`이며 실제 계정에 제공되는 모델·구조화 출력 지원 여부를 확인한다.
- `AI_COMMENT_TOPIC`은 Worker가 발행하는 `RUN_REPORT_READY_TOPIC`과 같아야 한다.
- 기본값은 AI 해설 비활성화다. `GMS_API_KEY`를 앱 `.env`, APK, 저장소, 문서에 넣지 않는다.
- 프롬프트 원본은 `data/ai-comment-eval/prompt/`, 실행용 복사본은 `backend/api-app/src/main/resources/aicomment/`에 있다.

시연 전에는 실제 러닝의 수치 리포트가 준비된 뒤 해설이 생성되는지 확인한다. 수치 리포트는 있는데 해설만 지연되면 기능 활성화, Kafka 토픽, GMS 응답·모델 권한을 확인한다. 과거 비교를 보여주려면 비교 가능한 이력 3건 이상을 준비한다. 처리 완료 시각과 출력 문장은 고정되지 않는다.

## 6. GitLab·Docker Hub·서버 접근

### GitLab

- 저장소: [SSAFY PaceOn 프로젝트](https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210)
- 팀원이 프로젝트에 접근할 수 있도록 초대·역할을 설정한다.
- CI는 `.gitlab-ci.yml` 및 `.gitlab/ci/backend.yml`, `.gitlab/ci/data.yml`을 사용한다.
- 팀 Runner 태그는 `paceon-ci`다. `develop`은 개발 배포, `master`는 수동 운영 배포 기준이다.
- Settings의 CI/CD 변수에 Docker Hub와 SSH 배포 정보를 등록한다. 변수명·File 타입 구분은 실행·빌드·배포 가이드 5.3절을 따른다.

### Docker Hub

- 팀 관리 [Docker Hub](https://hub.docker.com/) 계정 또는 조직에서 이미지 저장소를 준비한다.
- CI의 이미지 발행과 서버의 이미지 pull 권한이 있는 접근 토큰을 발급한다.
- GitLab에는 `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN`을 등록한다.
- API·Worker는 `<사용자명>/paceon-backend` 저장소의 구분된 태그를 사용한다. 데이터 이미지 이름은 `.gitlab/ci/data.yml`의 생성 규칙을 따른다.
- 프로젝트의 Jib 빌드가 만든 커밋별 이미지 태그를 배포에 사용한다.

### 서버·DNS·TLS

- 저장소의 공개 API 설정은 개발 `https://dev-api.paceon.world`, 운영 `https://api.paceon.world`다.
- 도메인 DNS와 Nginx HTTPS 설정, 서비스 서버·데이터 서버 SSH 권한을 팀 관리자가 인계한다.
- 코드만으로 실제 클라우드 공급자, 계정 소유자, 인스턴스 사양, 인증서 갱신 수단은 확정할 수 없다. 이 항목은 별도 운영 정보로 전달한다.
- 서버에 self-host한 PostgreSQL·Redis·Kafka·HDFS는 위 서버 관리 범위에 포함한다.

## 7. 음성 모델의 활용

러닝 중 들리는 음성은 `models/voice-build`에서 Qwen3-TTS로 미리 생성한 자산이다. 승인된 v4 Opus 클립과 manifest를 앱 빌드에 포함하며 사용자의 러닝 상황에 맞는 클립을 선택해 재생한다.

일반적인 앱 빌드·시연에는 Hugging Face 로그인이나 실시간 TTS API 키가 필요하지 않다. 음성을 다시 제작할 때만 `models/voice-build/README.md`, `README_voice.md`, `config/models.yaml`에 명시된 모델·도구·고정 버전을 따른다. 모델 생성 환경과 실제 러닝 서비스 서버를 구분한다.

## 8. 인계 확인표

| 항목 | 확인할 내용 |
|---|---|
| Google 인증 | Cloud 프로젝트 접근 권한, 웹 Client ID 일치, 시연 APK SHA-1 등록 |
| 지도 | Maps SDK 활성화, 키 제한, 지도 화면 정상 표시 |
| Samsung Health | 개발자 모드/파트너 승인 구분, 등록 SHA-256, 운동 읽기 권한 |
| GMS | 유효한 키, 이용 가능 모델, 완료 토픽 일치, 실제 해설 생성 |
| CI/CD | Runner 연결, 보호 브랜치·변수 권한, 이미지 push/pull, SSH 호스트 검증 |
| 앱 서명 | 폰·워치 인증서 일치, 기존 설치 앱 업데이트 가능 |
| 서버 | 실제 배포 커밋·이미지 태그, 도메인·TLS, 환경 파일 관리 주체 |

문서에는 자격증명의 값 대신 이름과 보관 위치를 남긴다. 실제 키·비밀번호·keystore·SSH 개인키는 팀의 별도 전달 경로로 인계한다.

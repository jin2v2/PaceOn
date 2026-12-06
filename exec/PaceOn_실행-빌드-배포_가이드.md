# PaceOn 실행·빌드·배포 가이드

> 프로젝트: PaceOn · SSAFY S15P21B210  
> 작성일: 2026-09-28  
> 개정: 포팅 제출 기준에 맞춰 실제 개발 환경 버전·신규 서버 구축·검증 절차 보완  
> 소스 기준: `develop`, `487185a3e43338c17c560c24de70d91961ec65da`  
> 문서의 소스 경로는 저장소 루트 기준이다. 소스 설정, 개발 PC 확인값, 팀이 제공한 서버 실행 결과를 구분해 기록했다. 서버 정보의 확인 범위는 1.2절을 따른다.

## 1. 서비스 및 실행 구성

PaceOn은 Android 휴대폰과 Wear OS 워치를 연결해 초기 러닝 테스트, 시간·강도에 따른 운동 처방, 러닝 중 음성 안내, 운동 후 분석 리포트와 AI 해설을 제공하는 서비스다.

```text
Wear OS 워치: Health Services로 거리·페이스·심박·위치 측정
  ↕ Google Play services Wearable Data Layer
Android 휴대폰: Flutter 화면, 로컬 기록, 음성 재생, 사진 꾸미기
  ↓ HTTPS
Nginx → Spring Boot API → PostgreSQL / Redis
            ├─ 원본·종료 이벤트 → Kafka → raw/summary sink → HDFS
            ├─ 처방 계산 요청 → Python 모델 서비스
            └─ 종료 기록을 DB에 저장
                   ↓
            Java 리포트 Worker가 DB를 주기적으로 조회
                   ↓ Python 모델 계산
            리포트·러너 상태·완료 이벤트를 DB에 저장
                   ↓ Kafka run.report.ready
            API의 AI 해설 처리 → GMS / 배지 처리

HDFS 요약 → Spark 주간 집계 → HDFS 집계 결과
```

실시간 서비스 분석은 DB를 조회하는 `service-worker-dev` 경로다. HDFS 적재와 Spark 집계는 별도 데이터 처리 경로이며, Spark 실행 자체를 모바일 리포트 생성 완료로 보지 않는다. AI 해설은 수치 리포트가 준비된 뒤 별도로 생성된다. 러닝 중 음성은 미리 생성한 오디오를 휴대폰에서 재생한다.

### 사용 기술 및 버전

| 구분 | 제품·설정 | 버전·확인 기준 |
|---|---|---|
| 서비스 서버 OS | Ubuntu | **24.04.4 LTS**, 팀 제공 서버 실행 결과 |
| 휴대폰 앱 | Flutter / Dart | 확인한 개발 PC: Flutter **3.47.5 stable**, Dart **3.13.4**. 저장소 허용 범위: Flutter ≥ 3.44.0, Dart ≥ 3.13.2 및 < 4.0.0 |
| Android 휴대폰 | 패키지 `com.isixs.paceon` | 확인한 Flutter SDK 기준 minSdk **29**, compileSdk **36**, targetSdk **36**, NDK **28.2.13676358** |
| 모바일 Android 빌드 | AGP / Kotlin / Gradle Wrapper | 9.1.0 / 2.4.0 / 9.3.1, JVM target 17 |
| 워치 앱 | Kotlin / Jetpack Compose / Wear OS | AGP 9.4.0, Compose plugin 2.3.21, Compose BOM 2026.08.00 |
| 워치 Android 빌드 | Gradle Wrapper / SDK | 9.6.0, compileSdk 37, targetSdk 36, minSdk 30, JVM target 17 |
| 워치 센서 | Health Services | `health-services-client:1.1.0-rc02` |
| 폰·워치 통신 | Google Play services Wearable | 20.0.1, 양쪽 applicationId는 `com.isixs.paceon` |
| 이전 운동 가져오기 | Samsung Health Data SDK | 1.1.0, 프로젝트 안내 기준 Samsung Health 6.30.2 이상 |
| 지도 / Google 로그인 | Flutter 패키지 | lock 파일 기준 `google_maps_flutter 2.18.0`, `google_sign_in 7.2.0` |
| Backend | Java / Spring Boot | Java toolchain **17** / Spring Boot **3.5.16**. Worker README의 기존 로컬 실행 기록: **Eclipse Temurin 17.0.20+8** |
| Backend 빌드 | Gradle Wrapper / Jib | 8.13 / 3.5.4 |
| WAS | Spring Boot 내장 Tomcat | **10.1.55**, Spring Boot 3.5.16 BOM 기준, API 컨테이너 내부 **8080** |
| Java 실행 이미지 | Eclipse Temurin | `eclipse-temurin:17-jre-jammy` |
| DB / Cache | PostgreSQL / Redis | 운영 이미지 **`postgres:17.11-bookworm` / `redis:8.2.8-bookworm`**. 저장소의 로컬 Compose는 별도로 `postgres:16-alpine`, `redis:7-alpine` 사용 |
| 내부 모델·데이터 처리 | Python | 3.12 이상. 로컬 `data/.venv/pyvenv.cfg` 기록 **3.12.14**, CI 이미지 `python:3.12-slim-bookworm` 계열 |
| 메시지 / 원본 보관 | Kafka / Hadoop HDFS | `apache/kafka:3.9.1` / `apache/hadoop:3.4.1` |
| 집계 | PySpark | 3.5.6 |
| Python 의존성 | confluent-kafka / PyArrow | 2.13.2 / 23.0.1 |
| 배포 도구 | GitLab CI/CD / Docker / Compose | 서비스 서버 Docker Client·Engine **29.8.0**, Compose **5.5.1**. 개발 PC CLI **29.6.1**, Compose **5.2.0** |
| Web Server | Nginx | **1.24.0 (Ubuntu)**, HTTPS reverse proxy |
| AI 해설 | GMS 경유 LLM | 코드 기본 모델 `gpt-5.4-mini`, 실행 환경의 `GMS_MODEL`로 변경 가능 |
| 러닝 음성 | Qwen3-TTS 기반 사전 생성 자산 | 승인된 voice pack v4, Opus 48k 배포본. 앱 실행 중 TTS 합성 없음 |

### 1.1 IDE·실행 JDK와 버전 확인 근거

| 항목 | 확인한 버전·빌드 | 근거·적용 범위 |
|---|---|---|
| Android Studio | **2026.1.4 계열**, build **AI-261.26222.65.2614.16379836** | 개발 PC 설치본 `product-info.json`의 빌드와 `AndroidStudio2026.1.4` 데이터 디렉터리 |
| IntelliJ IDEA | **2026.2.0.1**, build **262.8665.337** | 개발 PC 설치본 `product-info.json` |
| IDE 내장 JBR | **25.0.3** | IDE 설치 디렉터리의 `jbr/release`; Backend JDK 17과 구분 |
| Flutter / Dart | **3.47.5 / 3.13.4** | Flutter `bin/cache/flutter.version.json`, Dart SDK `version` |
| Android Build Tools | 설치 확인 **36.0.0** | 개발 PC Android SDK `build-tools` 디렉터리. 필요한 SDK는 각 Gradle 설정에 맞춰 추가 설치 |
| Backend 개발 JVM | 기존 검증 기록 **Temurin 17.0.20+8** | `backend/worker-app/README.md`. 상위 README의 17.0.19 표기보다 구체적인 실행 기록 사용; 이번 문서 작업에서 JVM 재실행은 하지 않음 |
| Tomcat | **10.1.55** | 로컬 Gradle 캐시의 `spring-boot-dependencies-3.5.16.pom`의 `tomcat.version` |

Backend Gradle 8.13은 **별도로 준비한 JDK 17**로 실행한다. 설치된 IDE의 JBR 25를 Backend의 Gradle JVM으로 그대로 사용하지 않는다. IDE에서는 프로젝트 SDK·Gradle JVM을 JDK 17로 선택하고, CLI에서는 아래처럼 해당 터미널의 경로를 지정한다. [Gradle JVM 호환표](https://docs.gradle.org/current/userguide/compatibility.html)

```powershell
$env:JAVA_HOME = '<설치한 JDK 17의 절대 경로>'
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
java -version
# backend 디렉터리에서
.\gradlew.bat --version
```

Android 앱 빌드는 Android Studio의 Gradle JDK와 각 앱 Wrapper를 사용하며 소스의 JVM target은 17이다. 로컬 Docker CLI 버전은 Linux 서버의 Docker Engine 버전과 다르다. 위 버전 표는 개발 PC·소스·기존 실행 기록을 구분한 것이며 운영 컨테이너 실측값을 대신하지 않는다.

### 1.2 운영 서버 버전과 확인 근거

2026-09-28 팀이 제공한 서버 실행 결과를 반영했다. 운영 인프라 컨테이너 이름은 `paceon-prod-infra-postgres-1`, `paceon-prod-infra-redis-1`이며, 제공 시점에 두 컨테이너 모두 **Up 4 days (healthy)**, 개별 상태는 **running**이었다. 아래 서비스 서버 정보와 데이터 서버 정보는 구분한다. 이 기록은 전달받은 시점의 상태이며 이후 상태를 보장하지 않는다.

| 확인 대상 | 실행 위치·명령 | 실제 결과 |
|---|---|---|
| 서비스 서버 OS | `cat /etc/os-release` | **Ubuntu 24.04.4 LTS**, 팀 제공 결과 |
| Nginx | `nginx -v` | **nginx/1.24.0 (Ubuntu)**, 팀 제공 결과 |
| 서비스 서버 Docker | `sudo docker version --format 'Client={{.Client.Version}} Server={{.Server.Version}}'` | **Client=29.8.0 Server=29.8.0**, 팀 제공 결과 |
| 서비스 서버 Compose | `sudo docker compose version` | **v5.5.1**, 팀 제공 결과 |
| PostgreSQL 이미지 | `sudo docker inspect --format '{{.Config.Image}} {{.State.Status}}' paceon-prod-infra-postgres-1` | **postgres:17.11-bookworm / running**, 팀 제공 결과 |
| Redis 이미지 | `sudo docker inspect --format '{{.Config.Image}} {{.State.Status}}' paceon-prod-infra-redis-1` | **redis:8.2.8-bookworm / running**, 팀 제공 결과 |
| API JVM | `sudo docker exec <API 컨테이너> java -version` | 소스 기준 Java 17 / `17-jre-jammy`; 실행 컨테이너 패치 버전은 미확인 |
| 모델 Python | 데이터 서버: `sudo docker exec <모델 컨테이너> python --version` | 소스 이미지 Python 3.12 계열; 실행 컨테이너 패치 버전은 미확인 |
| 데이터 서버 OS·Docker·Compose | 데이터 서버에서 위 OS·Docker·Compose 명령 실행 | 별도 결과 미제공. 서비스 서버 버전을 그대로 적용하지 않음 |

컨테이너 이름과 이미지 식별자는 아래 명령으로 확인한다. 패치·배포판 태그까지 확인했더라도 이미지 digest를 함께 기록하면 재현에 도움이 된다. 환경변수 전체를 출력하는 `docker inspect` 대신 필요한 항목만 조회한다.

```bash
sudo docker ps --format 'table {{.Names}}\t{{.Image}}\t{{.Status}}'
sudo docker inspect --format '{{.Config.Image}} {{.Image}}' '<컨테이너 이름>'
sudo docker image inspect --format '{{json .RepoDigests}}' '<위에서 확인한 이미지 ID>'
```

배포한 API의 Tomcat까지 대조하려면 해당 이미지와 같은 소스 커밋에서 `./gradlew :api-app:dependencyInsight --dependency tomcat-embed-core --configuration runtimeClasspath`를 실행한다. 커밋·태그가 다른 과거 결과와 합쳐 기록하지 않는다.

## 2. 소스 준비와 앱 빌드

### 2.1 저장소 받기

GitLab 프로젝트 접근 권한이 있는 계정으로 실행한다.

```powershell
git clone https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210.git
Set-Location S15P21B210
git switch develop
git rev-parse HEAD
```

문서와 동일한 버전 재현이 필요하면 별도 작업 사본에서 위 기준 커밋을 checkout한다. 이후 명령은 각 절에 표시한 디렉터리에서 실행한다.

### 2.2 Android 휴대폰 앱

필수 준비물은 Flutter SDK, Android SDK, 연결된 Android 휴대폰, Google OAuth 설정이다. 지도에는 Google Maps 키가 필요하다.

`apps/mobile/.env.sample`을 참고해 새 환경의 `apps/mobile/.env`를 작성한다. 기존 파일이 있으면 덮어쓰지 않고 항목을 확인한다.

```dotenv
GOOGLE_OAUTH_CLIENT_ID=<웹 OAuth 클라이언트 ID>
GOOGLE_MAPS_API_KEY=<Android 앱 제한이 설정된 Maps 키>
PACEON_API_BASE_URL=https://dev-api.paceon.world/
```

앱은 `.env` 전체를 Flutter asset으로 넣지 않고 Android 빌드 설정에서 필요한 값만 읽는다. `GOOGLE_OAUTH_SERVER_CLIENT_ID` 이름의 환경변수 또는 Flutter define도 지원한다. Flutter define이 Android 기본 설정보다 우선한다.

```powershell
# 저장소 루트에서
Set-Location apps/mobile
flutter --version
flutter doctor -v
flutter pub get
flutter devices
flutter run --dart-define=PACEON_API_BASE_URL=https://dev-api.paceon.world --dart-define=GOOGLE_OAUTH_SERVER_CLIENT_ID=<웹-OAuth-클라이언트-ID>
```

릴리스 APK는 팀의 기존 서명키와 `apps/mobile/android/key.properties`를 준비한 뒤 빌드한다.

```properties
storeFile=<모바일 android/app 기준 경로 또는 절대 경로의 기존 keystore>
storePassword=<서명키 저장소 비밀번호>
keyAlias=<팀 서명키 alias>
keyPassword=<서명키 비밀번호>
```

```powershell
# apps/mobile에서
flutter build apk --release --dart-define=PACEON_API_BASE_URL=https://dev-api.paceon.world --dart-define=GOOGLE_OAUTH_SERVER_CLIENT_ID=<웹-OAuth-클라이언트-ID>
```

- 산출물: `apps/mobile/build/app/outputs/flutter-apk/app-release.apk`
- 출시 환경은 API 주소를 `https://api.paceon.world`로 지정한다. 실제 서비스 준비 여부를 먼저 확인한다.
- 서명 설정이 없으면 릴리스 빌드는 실패한다. 설치된 앱을 업데이트할 때 기존 서명을 유지한다.
- `models/voice-build/out/dist/manifest_opus_48k.json`과 manifest가 가리키는 Opus 파일이 필요하다. 빌드는 승인된 v4 여부와 파일 체크섬을 검사한다.
- `apps/mobile/android/app/libs/samsung-health-data-api-1.1.0.aar`가 있어야 한다.
- Google 로그인은 설치 APK의 SHA-1, Android OAuth 패키지명, 웹 클라이언트 ID가 같은 Google Cloud 프로젝트에 연결되어야 한다.

### 2.3 Wear OS 앱

```powershell
# 저장소 루트에서
Set-Location apps/watch
.\gradlew.bat :app:assembleDebug
```

- 디버그 산출물: `apps/watch/app/build/outputs/apk/debug/app-debug.apk`
- Android Studio에서 `apps/watch`를 열고 Wear OS 실기기 또는 에뮬레이터에 설치한다.
- 폰과 워치는 같은 applicationId뿐 아니라 같은 서명 인증서를 사용해야 Data Layer 통신이 가능하다. 서로 다른 PC의 기본 debug keystore를 섞지 않는다.
- 현재 워치 Gradle에는 팀 릴리스 서명 설정이 없다. `assembleRelease` 결과를 서명 완료 APK로 간주하지 않는다. 릴리스 배포는 Android Studio의 서명 APK 생성 절차에서 휴대폰과 같은 팀 keystore를 사용한다.
- 폰과 워치를 페어링하고 양쪽 PaceOn을 실행한 뒤, 앱의 워치 연결 확인 및 실제 시작·일시정지·재개로 통신을 확인한다.

설치 예시에서 `<기기-ID>`는 `adb devices`로 확인한 대상이다. 기존 앱과 같은 서명일 때 `-r`로 업데이트한다.

```powershell
adb -s <휴대폰-ID> install -r <휴대폰-APK-경로>
adb -s <워치-ID> install -r <워치-APK-경로>
```

## 3. Backend·모델의 로컬 실행

### 3.1 Backend 빌드

```powershell
# 저장소 루트에서
Set-Location backend
java -version
.\gradlew.bat clean test :api-app:bootJar :worker-app:bootJar --no-daemon
```

산출물은 `backend/api-app/build/libs/*.jar`, `backend/worker-app/build/libs/*.jar`다. Python·PostgreSQL·Redis 등 별도 환경이 필요한 통합 테스트는 해당 환경변수가 없으면 생략될 수 있으므로 테스트 보고서의 skipped 항목도 확인한다.

### 3.2 신규 로컬 DB와 Redis

`backend/.env.example`을 참고해 `backend/.env`를 만든다. 신규 실습은 기존 DB와 구분되는 DB명과 빈 저장소를 사용한다.

```dotenv
POSTGRES_DB=paceon_local_new
POSTGRES_USER=<로컬 DB 사용자>
POSTGRES_PASSWORD=<로컬 DB 비밀번호>
```

```powershell
# backend에서
docker compose --env-file .env -f compose.local.yaml up -d
docker compose --env-file .env -f compose.local.yaml ps
```

이 Compose는 PostgreSQL과 Redis만 실행한다. API·Kafka·Worker·모델은 별도로 실행해야 한다. 기존 PostgreSQL 볼륨이 있으면 `.env`의 DB명·사용자를 바꿔도 새 DB가 자동 생성되지 않는다.

### 3.3 Python 모델 서비스

신규 가상환경 예시다. 기존 가상환경을 사용할 때는 경로만 조정한다.

```powershell
# 저장소 루트에서, Python 3.12 이상 사용
python -m venv .venv-model
.\.venv-model\Scripts\python.exe -m pip install ./data ./data/running-model
$env:PACEON_MODEL_SERVICE_TOKEN = '<32자 이상의 공백 없는 ASCII 서비스 토큰>'
.\.venv-model\Scripts\python.exe -m paceon_model_service.server --host 127.0.0.1 --port 8091
```

모델 서버는 Python 표준 HTTP 서버 기반이며 주요 경로는 다음과 같다.

| 경로 | 용도 |
|---|---|
| `GET /internal/health` | Bearer 서비스 토큰을 사용한 상태 확인 |
| `GET /internal/v3/model-info` | 알고리즘·어댑터 정보 |
| `POST /internal/model/prescriptions/build` | 시간·강도·러너 상태에 따른 처방 계산 |
| `POST /internal/v3/service-analysis` | 초기 테스트 및 러닝 이력 분석 |

서비스 토큰은 API와 Worker, 모델 서버에서 동일하게 설정한다. 원격 바인딩에는 토큰이 필수이며, 배포 모델 포트는 서비스 서버에서 접근하는 내부 포트로 사용한다.

### 3.4 API 실행 환경과 명령

Spring Boot는 `.env` 파일을 자동으로 읽지 않는다. 아래 변수를 IDE 실행 설정 또는 PowerShell 프로세스 환경에 주입한다. 값은 앞에서 만든 DB와 모델 설정에 맞춘다.

```powershell
# backend에서; 괄호 안 값은 실제 개발 설정으로 교체
$env:SPRING_DATASOURCE_URL = 'jdbc:postgresql://127.0.0.1:5432/paceon_local_new'
$env:SPRING_DATASOURCE_USERNAME = '<로컬 DB 사용자>'
$env:SPRING_DATASOURCE_PASSWORD = '<로컬 DB 비밀번호>'
$env:SPRING_DATA_REDIS_HOST = '127.0.0.1'
$env:SPRING_DATA_REDIS_PORT = '6379'
$env:JWT_SECRET_KEY = '<32바이트 이상 난수를 Base64로 인코딩한 값>'
$env:REDIS_KEY_PREFIX = 'paceon:local:auth'
$env:GOOGLE_OAUTH_CLIENT_ID = '<웹 OAuth 클라이언트 ID>'
$env:KAFKA_BOOTSTRAP_SERVERS = '<접근 가능한 개발 Kafka 리스너>'
$env:RUN_RAW_TOPIC = 'paceon.dev.run.raw.v2'
$env:RUN_ENDED_TOPIC = 'paceon.dev.run.ended.v2'
$env:RUN_REPORT_READY_TOPIC = 'paceon.dev.run.report.ready.v2'
$env:RUN_REPORT_READY_DLT_TOPIC = 'paceon.dev.run.report.ready.dlt.v2'
$env:PACEON_MODEL_SERVICE_URL = 'http://127.0.0.1:8091'
$env:PACEON_MODEL_SERVICE_TOKEN = '<모델 서버와 같은 서비스 토큰>'
.\gradlew.bat :api-app:bootRun --args='--spring.profiles.active=local'
```

`local` profile은 Flyway를 실행하고 Hibernate `validate`를 적용한다. 이 명령은 신규 migration chain과 호환되는 DB에 사용한다. Flyway 이전에 수동 구축한 공유 DB에 그대로 적용하지 않는다. 로컬 Compose의 Redis에는 비밀번호 설정이 없으므로 이 구성에서는 별도 Redis 비밀번호를 넣지 않는다.

### 3.5 Worker 실행 범위

- 시연용 개발 서버 Worker는 서비스 서버의 독립 Compose로 실행하며 profile은 `service-worker-dev`다.
- `service-worker-local`은 loopback 주소의 `paceon_worker_test` DB만 허용하는 격리 검증용이다. 일반 서비스 DB를 넣으면 안 된다.
- 실행 예시는 `backend/worker-app/WORKER-ONLY-PIPELINE.md`를 따른다. 예전 `ended-worker-local`, `result-worker-local` 등과 현재 서비스 Worker를 동시에 켜지 않는다.
- API 실행만으로 수치 리포트가 만들어지지 않는다. 정상 종료 기록, 처방 원본, 모델 서비스와 Worker가 모두 연결되어야 한다.

## 4. 배포 환경변수

실제 자격증명은 서버 환경 파일과 GitLab CI/CD 변수로 관리한다. 아래에는 변수명과 용도만 기록한다.

### 4.1 서비스 서버

환경 파일은 개발 `/etc/paceon/service-server/dev-infra.env`, 운영 `/etc/paceon/service-server/prod-infra.env`다.

| 묶음 | 주요 변수 |
|---|---|
| DB | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, 선택 `POSTGRES_HOST`, `POSTGRES_PORT` |
| Redis·인증 | `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD`, `REDIS_KEY_PREFIX`, `JWT_SECRET_KEY`, `GOOGLE_OAUTH_CLIENT_ID` |
| 스키마 | `SPRING_FLYWAY_ENABLED`, `SPRING_JPA_HIBERNATE_DDL_AUTO` |
| Kafka | `KAFKA_BOOTSTRAP_SERVERS`, `RUN_RAW_TOPIC`, `RUN_ENDED_TOPIC`, `RUN_REPORT_READY_TOPIC`, `RUN_REPORT_READY_DLT_TOPIC` |
| 모델 호출 | `PACEON_MODEL_SERVICE_URL`, `PACEON_MODEL_SERVICE_TOKEN`, `PRESCRIPTION_MODEL_CONNECT_TIMEOUT`, `PRESCRIPTION_MODEL_READ_TIMEOUT` |
| Worker | `PACEON_WORKER_MODEL_ALLOWED_HOSTS`, `PACEON_WORKER_MODEL_REQUIRE_HTTPS`, `PACEON_WORKER_POLL_MS`, `PACEON_WORKER_TZ_OFFSET_MIN` |
| AI 해설 | `AI_COMMENT_ENABLED`, `AI_COMMENT_TOPIC`, `AI_COMMENT_GROUP`, `GMS_BASE_URL`, `GMS_API_KEY`, `GMS_MODEL`, `AI_PROMPT_VERSION` |
| 배지 | `BADGE_AWARD_ENABLED`, `BADGE_AWARD_GROUP`, `BADGE_AWARD_RETRY_INTERVAL`, `BADGE_AWARD_MAX_RETRIES` |

신규 개발 서버용 `dev-infra.env` 예시는 다음과 같다. `<...>`는 실제 값으로 교체한다. 이 파일은 Compose가 읽는 dotenv이며 shell에서 `source`하지 않는다. `$` 등 보간 문자가 들어간 비밀 값은 dotenv의 작은따옴표로 감싼다.

```dotenv
POSTGRES_DB=paceon_dev
POSTGRES_USER=paceon_dev
POSTGRES_PASSWORD='<별도 생성한 DB 비밀번호>'
POSTGRES_HOST=postgres
POSTGRES_PORT=5432
REDIS_HOST=redis
REDIS_PORT=6379
REDIS_PASSWORD='<별도 생성한 Redis 비밀번호>'
REDIS_KEY_PREFIX=paceon:dev:auth
JWT_SECRET_KEY='<32바이트 이상 난수를 Base64로 인코딩한 값>'
GOOGLE_OAUTH_CLIENT_ID=<웹 OAuth 클라이언트 ID>
# 비어 있는 신규 DB에만 아래 migration 설정 적용
SPRING_FLYWAY_ENABLED=true
SPRING_JPA_HIBERNATE_DDL_AUTO=validate
KAFKA_BOOTSTRAP_SERVERS=<데이터 서버 사설 IP>:19092
RUN_RAW_TOPIC=paceon.dev.run.raw.v2
RUN_ENDED_TOPIC=paceon.dev.run.ended.v2
RUN_REPORT_READY_TOPIC=paceon.dev.run.report.ready.v2
RUN_REPORT_READY_DLT_TOPIC=paceon.dev.run.report.ready.dlt.v2
PACEON_MODEL_SERVICE_URL=http://<데이터 서버 사설 IP>:8091
PACEON_WORKER_MODEL_ALLOWED_HOSTS=<데이터 서버 사설 IP>
PACEON_WORKER_MODEL_REQUIRE_HTTPS=false
PACEON_MODEL_SERVICE_TOKEN='<32자 이상의 공백 없는 ASCII 공통 서비스 토큰>'
PRESCRIPTION_MODEL_CONNECT_TIMEOUT=1s
PRESCRIPTION_MODEL_READ_TIMEOUT=5s
PACEON_WORKER_POLL_MS=5000
PACEON_WORKER_TZ_OFFSET_MIN=540
KAFKA_MAX_REQUEST_SIZE=6291456
BADGE_AWARD_ENABLED=true
BADGE_AWARD_GROUP=paceon-dev-badge-awarder
BADGE_AWARD_RETRY_INTERVAL=5s
BADGE_AWARD_MAX_RETRIES=12
AI_COMMENT_ENABLED=true
AI_COMMENT_TOPIC=paceon.dev.run.report.ready.v2
AI_COMMENT_GROUP=paceon-ai-comment
GMS_BASE_URL=https://gms.ssafy.io/gmsapi
GMS_API_KEY='<발급받은 GMS 키>'
GMS_MODEL=gpt-5.4-mini
AI_PROMPT_VERSION=v0.1
```

`AI_COMMENT_TOPIC`과 API·Worker의 `RUN_REPORT_READY_TOPIC`은 반드시 같아야 한다. AI 해설은 기본적으로 비활성화되어 있다. 시연에서 사용할 때 키·모델 접근 권한과 함께 활성화한다. 코드 기본 모델명은 제공 계정의 사용 가능 모델을 보장하지 않는다.

기존 개발 DB는 저장소 배포 안내 기준 `SPRING_FLYWAY_ENABLED=false`, `SPRING_JPA_HIBERNATE_DDL_AUTO=none`이다. 위 예시는 **빈 신규 DB**이므로 `true`, `validate`로 초기 스키마를 만든다. 운영 API 배포 스크립트도 `true`, `validate`를 요구한다. 기존 DB나 덤프 복구 DB에는 현재 스키마와 Flyway 이력을 먼저 대조하며, 이 값을 일괄 변경하거나 자동 baseline하지 않는다.

JWT 키는 `openssl rand -base64 32`, 모델 토큰·DB·Redis 비밀번호는 각각 별도로 `openssl rand -hex 32`를 실행해 준비할 수 있다. 값을 서로 재사용하지 않는다. 모델 토큰만 API·Worker·모델 서버 사이에서 같아야 한다. GMS를 사용하지 않는 검증 환경은 `AI_COMMENT_ENABLED=false`로 두고 키를 생략할 수 있으며, 이 경우 AI 해설은 생성되지 않는다.

| 설정 | 의미·연결 대상 |
|---|---|
| DB host·port·계정 | API와 Worker가 동일한 PostgreSQL DB를 사용한다. `postgres:5432`는 서비스 서버 Docker 네트워크 내부 주소다. |
| Redis·JWT·prefix | Redis 인증 정보와 JWT 서명키. prefix는 환경별 세션 키 구분에 사용한다. |
| OAuth client ID | 휴대폰이 요청하는 Google ID token의 웹 클라이언트 ID와 일치해야 한다. |
| 모델 URL·allowed hosts | URL은 내부 모델 서버 origin, allowed hosts는 scheme·port를 제외한 호스트명/IP다. HTTP 사용 시 사설 통신 경로를 전제로 한다. |
| 모델 timeout | 연결 대기 `1s`, 응답 읽기 `5s`. 실제 환경에 맞춰 단위를 포함해 지정한다. |
| Worker poll·timezone | `5000`밀리초 간격으로 작업 조회, 날짜 경계는 UTC 기준 `540`분 오프셋이다. |
| Kafka 토픽·상한 | 서비스 서버와 데이터 서버의 토픽 이름을 일치시킨다. producer·broker·topic 메시지 상한 기본값은 `6291456`바이트다. |
| AI·배지 consumer group | 환경별로 구분한다. AI consumer는 report-ready 토픽, 배지는 동일 완료 이벤트와 DLT 설정을 사용한다. |
| 이미지·네트워크·포트 | `API_IMAGE`, `WORKER_IMAGE`, `API_HOST_PORT`, `PACEON_NETWORK`는 배포 스크립트가 지정한다. 환경 파일의 비밀 값과 구분한다. |

### 4.2 데이터 서버

| 파일 | 용도·주요 변수 |
|---|---|
| `/etc/paceon/data-server/platform.env` | 공통 Kafka·HDFS: `PACEON_DATA_ROOT`, `KAFKA_CLUSTER_ID`, `KAFKA_ADVERTISED_HOST`, `KAFKA_BIND_IP`, `KAFKA_EXTERNAL_PORT`, `KAFKA_MESSAGE_MAX_BYTES`, `HDFS_NAMENODE_BIND_IP`, `HDFS_CLUSTER_NAME` |
| `/etc/paceon/data-server/dev.env` | 개발 이미지·토픽·경로: `PACEON_DATA_IMAGE`, `PACEON_SPARK_IMAGE`, `KAFKA_BOOTSTRAP_SERVERS`, `RAW_TOPIC`, `ENDED_TOPIC`, `SUMMARY_TOPIC`, `REPORT_READY_TOPIC`, `REPORT_READY_DLT_TOPIC`, `RAW_GROUP`, `SUMMARY_GROUP`, `RAW_HDFS_ROOT`, `SUMMARY_HDFS_ROOT`, `HDFS_USER` |
| 동일 `dev.env`의 모델 항목 | `MODEL_SERVICE_BIND_ADDRESS`, `PACEON_MODEL_SERVICE_TOKEN` |
| `/etc/paceon/data-server/prod.env` | 운영 sink·배치용 이미지·토픽·경로 및 자원 제한 |

전체 변수는 `infrastructure/data-server/env/*.env.example`을 기준으로 작성한다. 개발 경로는 `/paceon/dev/...`, 운영 경로는 `/paceon/prod/...`로 구분하고 HDFS 사용자도 분리한다.

Kafka 신규 플랫폼의 컨테이너 내부 리스너는 `kafka:9092`, 기본 외부 포트는 `19092`다. 기존 서버의 내부 리스너가 `kafka:19092`라면 실제 구성에 맞춘다. 서비스 서버는 데이터 서버의 접속 가능한 사설 주소를 사용하며, 컨테이너 내부 주소와 혼동하지 않는다.

## 5. GitLab CI/CD 및 서버 배포

### 5.1 배포 대상

| 대상 | 브랜치·실행 | 배포 위치·접속 |
|---|---|---|
| 개발 API | `develop`, 관련 파일 변경 및 배포 변수 설정 시 자동 | `/opt/paceon/service-server/dev/app`, `127.0.0.1:8081`, `https://dev-api.paceon.world` |
| 운영 API | `master`, 수동 배포 잡 | `/opt/paceon/service-server/prod/app`, `127.0.0.1:8080`, `https://api.paceon.world` |
| 개발 리포트 Worker | `develop`, 독립 배포 잡 | `/opt/paceon/service-server/dev/worker`, 공개 HTTP 포트 없음 |
| 개발 데이터 앱 | `develop`, 관련 변경 시 자동 | `/opt/paceon/data-server/dev`, raw/summary sink와 model-service |
| 운영 데이터 앱 | `master`, 수동 배포 잡 | `/opt/paceon/data-server/prod`, raw/summary sink |
| 공통 데이터 플랫폼 | 최초 수동 구축 | `/opt/paceon/data-server/platform`, Kafka·HDFS |

현재 저장소에는 **운영 리포트 Worker 배포 잡과 운영 model-service Compose가 없다.** 운영 API 배포 잡이 있다는 사실만으로 운영 환경의 전체 분석 흐름이 갖춰졌다고 판단하지 않는다. 시연은 전체 연동을 확인한 개발 환경을 기준으로 준비한다.

### 5.2 CI 순서

1. MR 또는 `develop`·`master` 파이프라인에서 적용 대상 테스트와 설정 검증을 실행한다.
2. Backend는 Gradle 테스트 후 Jib으로 API·Worker 이미지를 만든다.
3. 데이터 이미지는 Python 의존성과 필요한 런타임을 준비한 뒤 Jib으로 runtime·spark 이미지를 조립한다.
4. MR은 이미지 검증을 수행하고, 보호 브랜치는 브랜치명·커밋을 포함한 태그를 Docker Hub에 발행한다.
5. 배포 잡이 SSH로 Compose·배포 스크립트를 복사하고 해당 이미지 태그를 적용한다.
6. API·Worker·데이터 서비스의 상태를 확인한다. API·Worker 배포 실패 시 각 스크립트가 이전 이미지 복구를 시도한다.

CI Runner 태그는 `paceon-ci`다. 현재 CI에는 모바일·워치 APK를 자동 배포하는 잡이 없다. 앱은 2절의 빌드·설치 절차를 사용한다.

### 5.3 GitLab 변수

| 변수 | 형식·용도 |
|---|---|
| `DOCKERHUB_USERNAME`, `DOCKERHUB_TOKEN` | 이미지 발행용 계정·토큰 |
| `DEV_DEPLOY_HOST` | 개발 서비스 서버 주소 |
| `DEV_DEPLOY_SSH_PRIVATE_KEY`, `DEV_DEPLOY_KNOWN_HOSTS` | File 타입, SSH 키 및 검증된 호스트 키 |
| `PROD_DEPLOY_HOST` | 운영 서비스 서버 주소 |
| `PROD_DEPLOY_SSH_PRIVATE_KEY`, `PROD_DEPLOY_KNOWN_HOSTS` | File 타입, 운영 SSH 정보 |
| `DATA_DEPLOY_HOST` | 데이터 서버 주소 |
| `DATA_DEPLOY_SSH_PRIVATE_KEY`, `DATA_DEPLOY_KNOWN_HOSTS` | File 타입, 데이터 서버 SSH 정보 |

변수는 보호 브랜치 정책과 접근 권한에 맞춰 등록한다. 배포 변수가 없으면 해당 배포 잡은 파이프라인에 추가되지 않을 수 있다.

### 5.4 서버 최초 준비 및 수동 배포

아래는 **빈 Ubuntu 서버 두 대에 개발 환경을 새로 구성하는 재현 예시**다. 실제 서버의 OS·설정 파일 전체를 추출한 내용은 아니다. 서비스 서버에는 Nginx·API·Worker·PostgreSQL·Redis, 데이터 서버에는 Kafka·HDFS·sink·모델을 둔다. 기존 서버 재배포는 기존 환경 파일과 볼륨을 유지하고 5.4.5절부터 적용한다.

#### 5.4.1 공통 준비: 도구·소스·통신

1. 각 서버에 Git, curl, OpenSSL, Docker Engine과 Compose plugin을 설치한다. Ubuntu의 Docker 설치는 [공식 설치 절차](https://docs.docker.com/engine/install/ubuntu/)에 따라 저장소를 등록한 뒤 진행한다. Compose는 `docker compose` 형식의 plugin을 사용한다.
2. 서비스 서버에는 Nginx와 Certbot Nginx plugin도 설치한다. 아래 패키지 명령은 Ubuntu 24.04 신규 설치 예시다. 확인된 기존 서비스 서버는 Ubuntu 24.04.4 LTS이며, apt 설치 시점에 따라 패키지 버전이 달라질 수 있으므로 설치 결과를 1.2절과 대조한다.
3. 저장소 소스를 두 서버에서 동일 커밋으로 준비한다. 현재 CI의 SSH 로그인 계정은 `ubuntu`이며, 서버에서 Docker·파일 배치 명령을 `sudo`로 실행할 수 있어야 한다.

```bash
# 두 서버: Docker 공식 apt 저장소 등록을 마친 뒤
sudo apt-get update
sudo apt-get install -y git curl openssl docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
sudo systemctl enable --now docker
sudo docker version
sudo docker compose version

# 서비스 서버에만 설치
sudo apt-get install -y nginx certbot python3-certbot-nginx
sudo systemctl enable --now nginx
```

```bash
# 두 서버의 작업 디렉터리에서, 아직 소스가 없을 때
git clone https://lab.ssafy.com/s15-bigdata-dist-sub1/S15P21B210.git
cd S15P21B210
git checkout 487185a3e43338c17c560c24de70d91961ec65da
git rev-parse HEAD
# 아래 설치 명령은 이 저장소 루트에서 실행
```

| 통신 구간 | 포트·설정 |
|---|---|
| 사용자 → 서비스 서버 | TCP 80·443, DNS A/AAAA 레코드를 해당 서버로 연결 |
| 관리·CI → 각 서버 | SSH 22, 인프라에서 허용한 관리/Runner 주소 |
| Nginx → 개발 API | 서비스 서버 loopback `127.0.0.1:8081` |
| API·Worker → PostgreSQL / Redis | Docker `paceon-dev-net` 내부 5432 / 6379, host publish 없음 |
| 서비스 서버 → 데이터 서버 Kafka | 데이터 서버 사설 IP의 TCP 19092, advertised host도 같은 도달 가능한 주소 |
| 서비스 서버 → 데이터 서버 모델 | 데이터 서버 사설 IP의 TCP 8091 |
| 데이터 서버 내부 | Kafka 9092·9093, HDFS RPC 9000·DataNode HTTP 9864 등은 Docker 내부; NameNode UI 9870은 host loopback |

Kafka·모델 포트는 서비스 서버에서 들어오는 통신만 허용하도록 클라우드 방화벽/보안 그룹을 설정한다. 두 서버 간 사설 라우팅이 필요하다. Kafka·HDFS·DB·Redis를 인터넷에 공개하는 구성은 이 예시에 포함하지 않는다.

#### 5.4.2 서비스 서버: 환경 파일·PostgreSQL·Redis

저장소 `compose.backend.yaml`은 기존 DB·Redis와 외부 네트워크를 전제로 한다. 아래 기초 인프라 Compose는 **이 문서에서 보완한 신규 설치 예시**이며, 현재 서버의 원본 Compose라고 간주하지 않는다. 이미지 태그는 운영 서버에서 확인한 **`postgres:17.11-bookworm`**, **`redis:8.2.8-bookworm`**을 사용한다. 개발 네트워크·DB명·볼륨은 운영 환경과 별도로 만든다.

```bash
# 서비스 서버, 저장소 루트
sudo install -d -m 0755 /opt/paceon/service-server/dev/infra /opt/paceon/service-server/dev/app /opt/paceon/service-server/dev/worker /opt/paceon/service-server/scripts
sudo install -d -m 0700 /etc/paceon/service-server
sudo install -m 0644 infrastructure/service-server/compose.backend.yaml /opt/paceon/service-server/dev/app/compose.yaml
sudo install -m 0644 infrastructure/service-server/compose.worker.yaml /opt/paceon/service-server/dev/worker/compose.yaml
sudo install -m 0755 infrastructure/service-server/deploy-backend.sh /opt/paceon/service-server/scripts/deploy-backend.sh
sudo install -m 0755 infrastructure/service-server/deploy-worker.sh /opt/paceon/service-server/scripts/deploy-worker.sh
sudoedit /etc/paceon/service-server/dev-infra.env
# 4.1절 예시를 입력하고 실제 값으로 교체한 뒤 저장
sudo chmod 0600 /etc/paceon/service-server/dev-infra.env
sudoedit /opt/paceon/service-server/dev/infra/compose.yaml
```

마지막 편집기에 다음 내용을 저장한다.

```yaml
name: paceon-dev-infra
services:
  postgres:
    image: postgres:17.11-bookworm
    restart: unless-stopped
    environment:
      POSTGRES_DB: "${POSTGRES_DB:?POSTGRES_DB is required}"
      POSTGRES_USER: "${POSTGRES_USER:?POSTGRES_USER is required}"
      POSTGRES_PASSWORD: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"
    volumes:
      - postgres-data:/var/lib/postgresql/data
    networks: [service-net]
    healthcheck:
      test: [CMD-SHELL, 'pg_isready -U "$${POSTGRES_USER}" -d "$${POSTGRES_DB}"']
      interval: 10s
      timeout: 5s
      retries: 12
  redis:
    image: redis:8.2.8-bookworm
    restart: unless-stopped
    environment:
      REDIS_PASSWORD: "${REDIS_PASSWORD:?REDIS_PASSWORD is required}"
    command:
      - redis-server
      - --appendonly
      - "yes"
      - --maxmemory-policy
      - noeviction
      - --requirepass
      - "${REDIS_PASSWORD:?REDIS_PASSWORD is required}"
    volumes:
      - redis-data:/data
    networks: [service-net]
    healthcheck:
      test: [CMD-SHELL, 'REDISCLI_AUTH="$${REDIS_PASSWORD}" redis-cli ping | grep -qx PONG']
      interval: 10s
      timeout: 5s
      retries: 12
volumes:
  postgres-data:
  redis-data:
networks:
  service-net:
    name: paceon-dev-net
    external: true
```

```bash
# 서비스 서버: 환경·설정 작성 후
sudo docker network inspect paceon-dev-net >/dev/null 2>&1 || sudo docker network create paceon-dev-net
infra() {
  sudo docker compose --env-file /etc/paceon/service-server/dev-infra.env -f /opt/paceon/service-server/dev/infra/compose.yaml "$@"
}
infra config --quiet
infra pull
infra up -d --wait --wait-timeout 120
infra ps
```

`POSTGRES_*` 초기화는 빈 DB 볼륨에 처음 기동할 때 적용된다. 이 예시는 bootstrap 계정으로 API migration을 적용한다. 별도 runtime 계정을 사용하는 기존 서버는 해당 계정의 `public`·`paceon_worker` 접근 및 함수 실행 권한을 인계받아야 한다. 기존 PostgreSQL 16 데이터 디렉터리에 17 이미지를 바로 연결하는 업그레이드 절차로 사용하지 않는다. 기존 볼륨을 삭제하는 명령은 필요하지 않다.

#### 5.4.3 데이터 서버: 공통 Kafka·HDFS

```bash
# 데이터 서버, 저장소 루트. ubuntu 계정이 있는 신규 서버 기준
sudo bash infrastructure/data-server/scripts/bootstrap-server.sh
sudo install -m 0644 infrastructure/data-server/platform/compose.yaml /opt/paceon/data-server/platform/compose.yaml
sudo install -d -m 0755 /opt/paceon/data-server/platform/hadoop
sudo install -m 0644 infrastructure/data-server/platform/hadoop/core-site.xml infrastructure/data-server/platform/hadoop/hdfs-site.xml /opt/paceon/data-server/platform/hadoop/
sudo install -m 0644 infrastructure/data-server/dev/compose.yaml /opt/paceon/data-server/dev/compose.yaml
sudo install -m 0644 infrastructure/data-server/batch/compose.yaml /opt/paceon/data-server/batch/compose.yaml
sudo install -m 0755 infrastructure/data-server/scripts/deploy-data.sh infrastructure/data-server/scripts/verify-hdfs.sh /opt/paceon/data-server/scripts/

# 기존 환경 파일이 없는 최초 구축에서만 예시 파일 배치
sudo test -e /etc/paceon/data-server/platform.env || sudo install -m 0600 infrastructure/data-server/env/platform.env.example /etc/paceon/data-server/platform.env
sudo test -e /etc/paceon/data-server/dev.env || sudo install -m 0600 infrastructure/data-server/env/dev.env.example /etc/paceon/data-server/dev.env

# 최초 Kafka cluster ID 생성. 이 값을 platform.env에 저장하고 이후 유지
sudo docker run --rm apache/kafka:3.9.1 /opt/kafka/bin/kafka-storage.sh random-uuid
sudoedit /etc/paceon/data-server/platform.env
sudoedit /etc/paceon/data-server/dev.env
```

`bootstrap-server.sh`는 host 디렉터리와 `paceon-data-net`만 만든다. Kafka 경로 소유자는 UID:GID `1000:1000`, HDFS 경로는 `1000:100`이다. 기본 데이터 위치는 `/srv/paceon/data-server`다. 서버 계정이 `ubuntu`가 아니면 bootstrap의 `PACEON_CONFIG_OWNER`와 CI SSH 계정을 먼저 환경에 맞춘다.

| 환경 파일 | 반드시 채우거나 대조할 값 |
|---|---|
| `platform.env` | `KAFKA_CLUSTER_ID`에 방금 생성한 값; `KAFKA_ADVERTISED_HOST`·`KAFKA_BIND_IP`에 데이터 서버 사설 IP; `KAFKA_EXTERNAL_PORT=19092`; `PACEON_DATA_ROOT=/srv/paceon/data-server` |
| `platform.env` 나머지 | `KAFKA_MESSAGE_MAX_BYTES=6291456`, `HDFS_NAMENODE_BIND_IP=127.0.0.1`, `HDFS_CLUSTER_NAME=paceon` |
| `dev.env` | `MODEL_SERVICE_BIND_ADDRESS`에 같은 사설 IP; `PACEON_MODEL_SERVICE_TOKEN`에 서비스 서버와 동일한 토큰; runtime·spark 이미지에 5.4.5절의 발행된 태그 |
| `dev.env` 토픽 | `RAW_TOPIC` ↔ API의 `RUN_RAW_TOPIC`, `ENDED_TOPIC` ↔ `RUN_ENDED_TOPIC`, `REPORT_READY_TOPIC` ↔ `RUN_REPORT_READY_TOPIC`, `REPORT_READY_DLT_TOPIC` ↔ `RUN_REPORT_READY_DLT_TOPIC` 일치 |
| `dev.env` 내부 연결 | `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`, `HDFS_USER=paceon-dev`, raw·summary HDFS 경로는 예시 파일의 `/paceon/dev/...` 유지 |

```bash
# 데이터 서버: 아래 platform 함수는 같은 터미널에서 이어서 사용
platform() {
  sudo docker compose --env-file /etc/paceon/data-server/platform.env -f /opt/paceon/data-server/platform/compose.yaml "$@"
}
platform config --quiet
platform pull kafka namenode datanode
platform up -d --wait --wait-timeout 180 kafka

# 비어 있는 신규 HDFS 저장소 최초 1회만 실행
platform --profile format run --rm namenode-format
platform up -d --wait --wait-timeout 180 namenode datanode
platform exec -T namenode hdfs dfsadmin -safemode wait

# bootstrap은 HDFS 내부 경로를 만들지 않으므로 별도로 생성
platform exec -T namenode hdfs dfs -mkdir -p /paceon/dev /paceon/prod
platform exec -T namenode hdfs dfs -chown paceon-dev /paceon/dev
platform exec -T namenode hdfs dfs -chown paceon-prod /paceon/prod
platform exec -T namenode hdfs dfs -chmod 750 /paceon/dev /paceon/prod
platform exec -T namenode hdfs dfs -ls /paceon
sudo /opt/paceon/data-server/scripts/verify-hdfs.sh
```

NameNode 포맷은 기존 서버 재배포에서 실행하지 않는다. `verify-hdfs.sh`는 고유 이름의 작은 검증 파일을 쓰고 읽은 뒤 정리하며, 개발 사용자로 운영 경로 쓰기가 거부되는지도 확인한다. HDFS 사용자 구분은 이 내부망 구성의 권한 검사이며 외부 사용자의 인증 수단은 아니다.

#### 5.4.4 신규 DB의 스키마와 덤프 복구 구분

| DB 상태 | 적용 방법 |
|---|---|
| 빈 신규 DB | `SPRING_FLYWAY_ENABLED=true`, `SPRING_JPA_HIBERNATE_DDL_AUTO=validate`로 API를 최초 시작. API가 V1·V2·V3 및 repeatable migration을 적용한 후 Worker 배포 |
| 이미 운용 중인 개발 DB | 기존 안내의 `false`·`none`을 유지하고 schema·migration 이력을 담당자와 대조. 단순 재배포를 위해 DB를 초기화하지 않음 |
| 팀의 최신 덤프를 복구한 DB | 덤프 제공자의 복구 절차와 DB 버전에 따라 별도 신규 DB에 복구한 후 `flyway_schema_history` 및 `paceon_worker`까지 확인. 초기 migration을 무조건 중복 실행하지 않음 |

스키마의 기준 파일은 `backend/api-app/src/main/resources/db/migration/`다. 제출용 `exec/db-backups/`에는 팀이 최신본으로 제공한 `paceon-dev_20260927_233947.dump`, `paceon-prod_20260927_233921.dump`를 포함했다. 둘 다 PostgreSQL 17.11에서 만든 CUSTOM 형식이며 `public`·`paceon_worker`와 Flyway 이력이 있다. 개발 덤프는 버전 3 BASELINE, 운영 덤프는 V1~V3 SQL 적용 이력이므로 기존 이력을 유지한다. 원본 DB명은 `paceon_dev`·`paceon_prod`, 덤프 객체 소유자는 각각 `paceon_dev_admin`·`paceon_prod_admin`이다.

파일별 생성 시각·체크섬·새 DB 복구 명령은 제출 폴더의 [DB 덤프 및 복구 안내](db-backups/README.md)를 따른다. 복구용 DB를 직접 만드는 계정에는 `CREATEDB` 또는 슈퍼유저 권한이 필요하다. 해당 안내의 조회 명령으로 계정·템플릿 상태를 확인하고, 권한이 없으면 관리자가 DB를 준비한 뒤 복구한다. 빈 DB에 Flyway만 적용하면 시연 계정의 운동 이력까지 생기는 것은 아니므로, 시연 데이터는 덤프 복구 또는 정상 앱 입력으로 준비해야 한다.

#### 5.4.5 이미지 준비 및 데이터 앱 → API → Worker 배포

기존 GitLab 프로젝트의 `paceon-ci` Runner와 5.3절 변수를 사용한다. 최초 구축 시 기초 인프라가 준비되기 전에 자동 배포가 진행되지 않도록 배포 변수 등록 시점을 조정한다. Runner가 없는 새 GitLab 프로젝트는 `.gitlab-ci.yml`과 포함된 CI 파일에서 요구하는 실행 환경을 먼저 구성해야 한다.

CI 이미지 발행 잡이 성공하면 같은 소스 커밋의 다음 네 이미지를 확인한다. 아래 `<계정>`, `<short SHA>`는 잡 결과의 실제 값으로 교체한다. 기존 이미지를 재사용할 때도 포함 소스가 문서 기준과 일치하는지 확인한다.

| 구성요소 | 현재 CI의 태그 형식 |
|---|---|
| API | `<계정>/paceon-backend:api-develop-<short SHA>` |
| Worker | `<계정>/paceon-backend:worker-develop-<short SHA>` |
| 데이터 runtime·모델 | `<계정>/paceon-backend:data-runtime-develop-<short SHA>` |
| Spark | `<계정>/paceon-backend:data-spark-develop-<short SHA>` |

이미지를 읽는 데 인증이 필요한 경우 두 서버에서 `sudo docker login --username '<Docker Hub 계정>'`을 실행하고 프롬프트에 접근 토큰을 입력한다. 비밀번호를 명령 인자로 남기지 않는다. CI 배포는 등록된 토큰을 `--password-stdin`으로 전달한다.

```bash
# 1) 데이터 서버: 공통 플랫폼 기동 후, 실제 태그를 입력
sudo /opt/paceon/data-server/scripts/deploy-data.sh dev '<runtime 이미지:태그>' '<spark 이미지:태그>'
# 토픽 생성, raw/summary sink와 모델 기동·상태 확인 수행
```

```bash
# 2) 서비스 서버: DB·Redis와 원격 Kafka·모델이 준비된 뒤 API 배포
sudo /opt/paceon/service-server/scripts/deploy-backend.sh dev '<API 이미지:태그>'
curl -fsS http://127.0.0.1:8081/actuator/health

# 3) 신규 DB의 migration 성공까지 확인한 후 Worker 배포
sudo /opt/paceon/service-server/scripts/deploy-worker.sh dev '<Worker 이미지:태그>'
```

배포 스크립트가 `API_IMAGE`, `API_HOST_PORT`, `PACEON_NETWORK`, `WORKER_IMAGE` 등을 주입한다. 직접 Compose를 실행하면 이 값도 전달해야 한다. 데이터 배포는 앱만 갱신하며 Kafka·HDFS 공통 플랫폼을 다시 만들지 않는다. Spark 집계는 `batch/compose.yaml`의 별도 작업이고, 정기 실행 등록 여부는 서버 설정을 확인한다.

#### 5.4.6 Nginx 및 HTTPS

다음은 **신규 개발 도메인**에 적용할 reverse proxy 예시다. 기존 서버의 인증서·가상 호스트 설정을 덮어쓰지 않는다. 서비스 서버의 `/etc/nginx/sites-available/paceon-dev-api`에 저장하며, 다른 서버에 포팅한다면 `server_name`을 새 도메인으로 바꾸고 앱 API URL도 맞춘다.

```nginx
server {
    listen 80;
    server_name dev-api.paceon.world;
    client_max_body_size 8m;

    location / {
        proxy_pass http://127.0.0.1:8081;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_set_header Connection "";
        proxy_buffering off;
        proxy_read_timeout 90s;
    }
}
```

```bash
# 서비스 서버: 파일 작성 및 DNS 연결 후
sudo ln -s /etc/nginx/sites-available/paceon-dev-api /etc/nginx/sites-enabled/paceon-dev-api
sudo nginx -t
sudo systemctl reload nginx

# 도메인 소유·DNS·80/443 접근 확인 후, 프롬프트에 인증서 관리 이메일 입력
sudo certbot --nginx -d dev-api.paceon.world --redirect
sudo nginx -t
sudo systemctl reload nginx
sudo certbot renew --dry-run
curl -fsS https://dev-api.paceon.world/actuator/health
```

Certbot이 발급한 인증서 경로와 443 가상 호스트를 Nginx에 반영한다. 링크가 이미 있으면 `ln -s`를 반복하지 말고 기존 연결을 확인한다. 운영 도메인은 API 포트 `8080`을 사용하며 별도 가상 호스트가 필요하다. 설정 방식은 [Nginx 기본 안내](https://nginx.org/en/docs/beginners_guide.html), [HTTPS 설정](https://nginx.org/en/docs/http/configuring_https_servers.html), [Ubuntu Certbot 명령 설명](https://manpages.ubuntu.com/manpages/noble/man7/certbot.7.html)을 참고한다.

Nginx 본문 제한 `8m`은 신규 구축 예시다. 애플리케이션 raw 이벤트 제한과 Kafka producer·broker·topic 제한도 함께 유지한다. HTTP 413은 먼저 Nginx 요청 크기 설정, Kafka 전송 실패는 각 Kafka 상한과 메시지 크기를 대조한다.

### 5.5 배포 후 확인

```bash
# 서비스 서버
curl -fsS http://127.0.0.1:8081/actuator/health
sudo docker ps --filter label=com.docker.compose.project=paceon-dev-app
sudo docker ps --filter label=com.docker.compose.project=paceon-dev-worker

# 데이터 서버
sudo docker ps --filter label=com.docker.compose.project=paceon-data-platform
sudo docker ps --filter label=com.docker.compose.project=paceon-data-dev

# 위 목록에서 확인한 컨테이너를 지정
sudo docker logs --tail 200 '<컨테이너-ID>'
```

5.4.2절의 신규 인프라 예시를 적용했다면 다음 명령으로 DB schema와 Redis 인증까지 확인한다. `infra` 함수는 해당 절에서 정의한 Compose 실행 함수다.

```bash
infra exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT version, description, success FROM public.flyway_schema_history ORDER BY installed_rank;"'
infra exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT schema_name FROM information_schema.schemata;"'
infra exec -T redis sh -c 'REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli ping'
```

Flyway 이력의 적용된 항목이 성공 상태이며 `public`·`paceon_worker` schema가 존재하고, Redis가 `PONG`을 반환해야 한다. 기존 DB에서 Flyway 이력 자체가 없다면 이 검증을 통과했다고 기록하지 말고 기존 스키마 구축 이력을 확인한다.

- 운영 API의 로컬 health 포트는 `8080`이다. API health에서 Redis 확인은 비활성화되어 있으므로 `UP`만으로 로그인·세션 저장이 정상이라고 판단하지 않는다.
- Worker는 HTTP health endpoint 대신 `/tmp/paceon-worker-ready`와 JVM 생존 여부를 확인한다. 시작 시 DB 스키마, 인증된 모델 정보, Kafka 완료 토픽을 검사한다.
- 모델의 `/internal/health`는 Bearer 토큰이 필요하다. Compose healthcheck는 컨테이너 환경의 토큰을 이용한다.
- 최종 확인은 실제 앱에서 Google 로그인 → 처방 → 러닝 종료·RPE → 수치 리포트 → AI 해설 순서로 한다.
- Nginx는 개발 `127.0.0.1:8081`, 운영 `127.0.0.1:8080`으로 프록시한다. 원본 업로드 크기에 맞춰 Nginx 본문 제한, Kafka 메시지 상한, 프로듀서 요청 상한을 함께 확인한다.

| 증상 | 우선 확인할 항목 |
|---|---|
| Compose 환경변수 오류 | `--env-file` 경로, 필수 값, 이미지 태그, 스크립트 주입 변수. `config --quiet`로 확인하며 비밀 값이 포함된 전체 config는 공유하지 않음 |
| DB 연결·migration 실패 | 네트워크 `paceon-dev-net`, DB 계정·DB명, 기존 볼륨 여부, Flyway 이력과 실제 schema |
| Worker가 unhealthy | API migration 성공, DB·모델 allowed hosts, 공통 모델 토큰, report-ready 토픽 |
| Kafka bootstrap 접속 후 실패 | advertised host가 서비스 서버에서 도달 가능한 사설 IP인지, 포트 19092 방화벽·리스너 일치 여부 |
| HDFS 쓰기 실패 | host 디렉터리 UID/GID, HDFS 내부 디렉터리 소유자, DataNode 상태, `HDFS_USER` |
| Nginx 502 | API의 `127.0.0.1:8081` health와 프록시 포트, API 컨테이너 로그 |
| 로그인 실패·지도 미표시 | API/앱의 웹 OAuth ID 일치, APK SHA-1·패키지명, Maps API·키 제한 설정 |
| 수치 리포트는 있으나 AI 해설 없음 | `AI_COMMENT_ENABLED`, 완료 토픽·consumer group, GMS 키·모델 권한과 API 처리 로그 |

## 6. 주요 설정 파일과 인계 항목

| 파일 | 용도 |
|---|---|
| `apps/mobile/pubspec.yaml`, `pubspec.lock` | Flutter 패키지·SDK 범위 |
| `apps/mobile/.env.sample` | 앱 API·OAuth·Maps 설정 예시 |
| `apps/mobile/android/app/build.gradle.kts` | 앱 ID, 서명, SDK, 음성 자산 검사 |
| `apps/watch/app/build.gradle.kts` | 워치 ID·SDK·Health Services |
| `backend/build.gradle`, `backend/gradle/wrapper/gradle-wrapper.properties` | Java·Spring Boot·Gradle 버전 |
| `backend/api-app/src/main/resources/application.yml` | 인증·Kafka·Flyway·처방 설정 |
| `backend/api-app/src/main/resources/db/migration/` | V1 공개 스키마, V2 AI 해설, V3 Worker 및 repeatable migration |
| `backend/worker-app/WORKER-ONLY-PIPELINE.md` | 서비스 Worker의 실행 조건·DB 처리 |
| `backend/worker-app/src/main/resources/application.yml` | Worker profile별 DB·모델 허용 범위·완료 토픽 |
| `infrastructure/service-server/compose.backend.yaml`, `compose.worker.yaml` | API·Worker 배포 |
| `infrastructure/data-server/platform/`, `dev/`, `prod/`, `batch/` | 공통 플랫폼·환경별 데이터 앱·집계 |
| `.gitlab-ci.yml`, `.gitlab/ci/backend.yml`, `.gitlab/ci/data.yml` | 테스트·이미지 발행·배포 잡 |
| `backend/api-app/src/main/resources/aicomment/` | 실행 JAR에 포함되는 AI 해설 프롬프트 |
| `models/voice-build/README_voice.md`, `out/dist/` | 사전 생성 음성 안내와 배포 자산 |

### 주요 계정·접속 정보의 정의 위치

| 계정·설정 | 정의·관리 위치 | 인계할 내용 |
|---|---|---|
| GitLab 프로젝트 | 프로젝트 멤버 권한·CI/CD Variables | clone 권한, `paceon-ci` Runner, 배포 변수 관리 담당자 |
| 서버 SSH | CI의 `*_DEPLOY_HOST`, `*_DEPLOY_SSH_PRIVATE_KEY`, `*_DEPLOY_KNOWN_HOSTS` | 현재 CI 사용자 `ubuntu`, 서버 주소·호스트 키·sudo 실행 권한 |
| PostgreSQL | 서비스 서버 `/etc/paceon/service-server/{dev,prod}-infra.env`의 `POSTGRES_*` | 실제 host·port·DB명·역할명 및 별도 자격증명 전달 경로. 신규 예시만 DB명·계정명 `paceon_dev` 사용 |
| Redis | 동일 파일의 `REDIS_*` | host·port·인증 비밀번호 관리 위치, 환경별 prefix |
| JWT·Google OAuth·GMS | 동일 파일의 `JWT_SECRET_KEY`, `GOOGLE_OAUTH_CLIENT_ID`, `GMS_*` | 비밀 값 관리 담당자와 외부 프로젝트 접근 권한 |
| 모델 서비스 | 서비스 서버 env와 데이터 서버 `dev.env`의 `PACEON_MODEL_SERVICE_TOKEN` | 양쪽 같은 토큰, 사설 접속 주소와 허용 호스트 |
| HDFS 사용자·경로 | 데이터 서버 `dev.env`·`prod.env` | `paceon-dev`·`paceon-prod`, `/paceon/dev`·`/paceon/prod` 소유권 |
| Docker Hub | GitLab `DOCKERHUB_*`와 각 서버 Docker 로그인 | 이미지 pull/push 권한, 배포 이미지 태그·digest |
| 앱 키·서명 | `apps/mobile/.env`, `apps/mobile/android/key.properties`, 팀 keystore 보관처 | Maps·OAuth ID, 동일 폰·워치 서명 인증서, 실제 keystore 전달 경로 |
| Nginx·TLS | 신규 예시 `/etc/nginx/sites-available/paceon-dev-api`, Certbot 관리 인증서 | 실제 서버 설정 파일 경로, 도메인/DNS 관리 계정, 인증서 갱신 담당자 |

인계 시 저장소 접근 권한, 앱 서명키 전달 경로, 서버 환경 파일 관리 주체, 실제 배포 커밋과 이미지 태그를 함께 전달한다. 비밀번호·API 키·개인키는 본 문서나 제출 압축 파일에 넣지 않는다. 이 문서 작성 과정에서는 실제 배포·DB 변경·APK 재설치를 수행하지 않았다.

# PaceOn Backend

PaceOn의 Java 기반 백엔드 멀티모듈 프로젝트입니다.

## 기술 버전

- Java 17 (Eclipse Temurin 17.0.19)
- Spring Boot 3.5.16
- Gradle Wrapper 8.13
- Gradle DSL: Groovy

## 요구 환경

- JDK 17 이상
- Windows에서는 PowerShell 또는 명령 프롬프트를 사용할 수 있습니다.
- Gradle은 프로젝트에 포함된 Wrapper를 사용합니다.

기획 문서에는 서버 백엔드가 Java 21로 기재되어 있지만, 현재 백엔드는 Java 17 toolchain으로 구성되어 있습니다. 기존 기획 문서는 수정하지 않습니다.

## 멀티모듈 구조

```text
backend/
├─ domain/       # 공통 도메인 모델과 비즈니스 규칙
├─ api-app/      # 모바일 앱 HTTP API를 처리하는 Spring Boot 애플리케이션
└─ worker-app/   # 비동기 이벤트와 백그라운드 처리를 담당하는 Spring Boot 애플리케이션
```

`domain`은 실행 애플리케이션이 아니며, `api-app`과 `worker-app`에서 공통으로 사용합니다.

모듈 의존 방향은 다음과 같습니다.

```text
api-app -> domain
worker-app -> domain
```

## 실행 방법

Windows 기준 전체 빌드:

```powershell
.\gradlew.bat clean build
```

API 실행:

```powershell
.\gradlew.bat :api-app:bootRun
```

로컬 PostgreSQL과 Redis만 Docker Compose로 실행하려면:

```powershell
Copy-Item .env.example .env
# .env의 로컬 비밀번호 수정
docker compose --env-file .env -f compose.local.yaml up -d
```

Compose는 API 컨테이너를 실행하지 않으며, API는 IntelliJ에서 실행합니다.
서비스를 중지할 때는 같은 인자에 `down`을 사용하고, 데이터를 유지하려면
`-v`를 지정하지 않습니다.

Worker 실행:

```powershell
.\gradlew.bat :worker-app:bootRun
```

현재 `worker-app`에는 실제 백그라운드 작업이 없습니다. Spring Context를 시작한 뒤 처리할 작업이 없어 프로세스가 종료될 수 있으며, 이는 정상 동작입니다.

## PostgreSQL schema

신규 DB의 schema source of truth는 `api-app/src/main/resources/db/migration/`의
Flyway chain이다. V1은 public schema, V2는 AI comment, V3는 worker schema/table/function,
repeatable migrations는 badge catalog와 worker views를 관리한다. 일반 프로필에서는 Flyway가 꺼져 있고,
`local` 프로필은 Flyway migrate와 Hibernate `ddl-auto=validate`를 사용한다. 배포 환경에서는
Compose가 `SPRING_FLYWAY_ENABLED`와 `SPRING_JPA_HIBERNATE_DDL_AUTO`를 컨테이너에 전달한다.
기존 dev DB는 각각 `false`와 `none`, 신규 prod DB는 각각 `true`와 `validate`를 사용한다.
H2 test 프로필은 기존 `create-drop`을 유지한다.

기존 local `paceon` DB는 migration chain과 일치하지 않으므로 `local` 프로필로 연결하지 않는다.
기존 DB의 onboarding/baseline은 별도 검토가 필요하다. 별도 one-shot migration job은 없으며,
신규 운영 DB는 API 시작 과정에서 Flyway migration을 적용한 뒤 Hibernate가 schema를 검증한다.

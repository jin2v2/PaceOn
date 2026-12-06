# Backend Convention

PaceOn 백엔드 개발에 필요한 최소 공통 규약을 정의한다. 실제 기능 구현 과정에서 확인된 요구사항은 이 문서와 함께 검토하며, 아직 정하지 않은 내용을 임의로 확정하지 않는다.

## 1. 기술 기준

- Java 17
- Spring Boot 3.5.16
- Gradle Wrapper 8.13, Groovy DSL
- PostgreSQL
- Redis
- Kafka, Flink, Hadoop은 데이터·비동기 파이프라인에서 사용할 예정이다.
- Kafka, Flink, Hadoop의 세부 도입 방식은 해당 기능을 구현할 때 결정한다.

## 2. 멀티모듈 역할과 의존 방향

### `domain`

- 핵심 도메인 모델과 비즈니스 규칙을 담당한다.
- 실행 애플리케이션이 아니다.
- `api-app`이나 `worker-app`에 의존하지 않는다.

### `api-app`

- Android 앱의 HTTP API 요청을 처리한다.
- HTTP와 API 표현에 필요한 관심사를 담당한다.

### `worker-app`

- Kafka 소비, 비동기 처리, 배치·백그라운드 작업을 담당한다.
- 구체적인 이벤트 처리 방식은 해당 기능 구현 시 정한다.

허용하는 의존 방향은 다음과 같다.

```text
api-app -> domain
worker-app -> domain
```

다음 의존은 금지한다.

```text
domain -> api-app
domain -> worker-app
api-app <-> worker-app
```

## 3. 패키지 구조

전역 레이어를 먼저 나누기보다 도메인 중심 패키지 구조를 기본으로 한다. 각 Gradle 모듈의 Java 소스는 표준 경로인 `src/main/java` 아래에 둔다. `src/main/java`는 소스 디렉터리 경로이며 패키지명의 일부가 아니다.

모듈 역할은 최상위 패키지로 구분한다.

```text
api-app/
└─ src/main/java/
   └─ com/isixs/paceon/api/
      ├─ auth/
      │  ├─ controller/
      │  ├─ service/
      │  └─ dto/
      └─ common/
         ├─ config/
         └─ exception/

worker-app/
└─ src/main/java/
   └─ com/isixs/paceon/worker/
      ├─ running/
      └─ badge/

domain/
└─ src/main/java/
   └─ com/isixs/paceon/domain/
      └─ user/
         ├─ entity/
         └─ repository/
```

위 구조는 패키지 배치 예시다. 아직 존재하지 않는 패키지나 클래스를 규약 문서 때문에 미리 생성하지 않는다.

Java 패키지 경로는 다음 기준을 따른다.

```text
com.isixs.paceon.api.*
com.isixs.paceon.worker.*
com.isixs.paceon.domain.*
```

예를 들면 다음과 같다.

```java
package com.isixs.paceon.api.auth.controller;
package com.isixs.paceon.worker.running;
package com.isixs.paceon.domain.user.entity;
```

## 4. 네이밍 규칙

- Java 클래스와 인터페이스: `PascalCase`
- 메서드와 변수: `camelCase`
- DB 테이블과 컬럼: `snake_case`
- 상수와 Enum 값: `UPPER_SNAKE_CASE`

역할별 클래스명은 다음 형식을 기본으로 한다.

```text
XxxController
XxxService
XxxRepository
XxxRequest
XxxResponse
```

Request·Response 타입에는 역할이 드러나므로 불필요한 `Dto` 접미사는 사용하지 않는 방향을 기본으로 한다.

## 5. API 기본 규칙

- API prefix는 `/api/v1`을 기본으로 한다.
- HTTP Method는 자원의 의미에 맞게 사용한다.
- Entity를 API 응답으로 직접 반환하지 않는다.
- Request DTO와 Response DTO를 분리한다.
- HTTP 상태 코드는 요청 결과의 의미에 맞게 사용한다.

공통 응답 객체와 오류 응답의 정확한 형태는 Auth API 계약 작성 단계에서 확정한다. 현재 문서에서는 응답 JSON 구조나 상태 코드별 세부 표를 임의로 정의하지 않는다.

## 6. Entity·DTO·Repository 원칙

- JPA Entity는 API 계층에 직접 노출하지 않는다.
- Controller는 요청·응답 변환과 HTTP 관심사를 담당한다.
- Service는 애플리케이션 흐름을 담당하며, 트랜잭션 경계는 세부 정책 확정 후 적용한다.
- Repository는 영속성 접근을 담당한다.
- 도메인 규칙을 Controller에 넣지 않는다.

현재 멀티모듈 구조에서 Entity와 Repository의 정확한 배치는 JPA를 도입할 때 다시 검토할 수 있다. 위 예시의 패키지는 현재 구현을 의미하지 않는다.

## 7. 시간과 단위

- DB 시간 컬럼은 기본적으로 PostgreSQL `TIMESTAMPTZ`를 사용한다.
- Java 시간 타입은 목적에 따라 `Instant`, `OffsetDateTime` 등을 사용한다.
- 모든 시간 타입을 하나로 무리하게 통일하지 않는다.
- API에서 시간대가 필요한 값은 ISO-8601 형식을 기본으로 한다.
- 거리의 DB 저장 단위는 meter다.
- pace의 단위는 `sec/km`다.

## 8. 설정과 비밀정보

- `.env`, secret, OAuth key, JWT secret 등 비밀정보를 Git에 커밋하지 않는다.
- 환경별 값은 코드에 하드코딩하지 않는다.
- `.env.example` 등 예시 파일에는 실제 비밀값을 넣지 않는다.

## 9. 테스트 원칙

- 새 비즈니스 로직은 가능한 범위에서 테스트한다.
- 단순히 숫자를 채우기 위한 테스트는 작성하지 않는다.
- 외부 시스템 의존 테스트와 순수 단위 테스트를 구분한다.
- 세부 테스트 전략은 실제 기능 구현 과정에서 확장한다.

## 10. 미확정 사항

다음 내용은 후속 기능 구현 단계에서 결정한다.

- 공통 API 응답 형식
- 예외 응답 형식과 에러 코드 규칙
- Spring Security 인증 객체 구조
- Access Token·Refresh Token 정책
- 트랜잭션 세부 규칙
- JPA Entity·Repository의 최종 모듈 배치
- Kafka 이벤트 스키마와 멱등성 처리 방식

브랜치·커밋·Merge Request 규칙은 이 문서에 중복해서 작성하지 않고 [GIT_Convention.md](GIT_Convention.md)를 따른다.

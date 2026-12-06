# API 인증 공통 기반

API prefix는 `/api`다. 이 커밋은 공통 기반만 제공하며 Auth/User API는 없다.

## 실행 설정

`.env.example`의 환경변수를 셸 또는 배포 환경에서 주입한 후 backend에서 실행한다.

```powershell
.\gradlew.bat :api-app:bootRun
```

Spring Boot는 이 .env 파일을 자동으로 읽지 않는다. 실제 키·비밀번호를 커밋하지 않는다.
JWT_SECRET_KEY와 REDIS_KEY_PREFIX가 필수다. 서명키는 최소 32바이트 난수를 Base64로 전달한다.
Access TTL은 30분, Refresh TTL은 14일로 application.yml에서 관리한다.
Google Client ID/Secret은 현재 요구하지 않는다. Google 설정과 SDK는 로그인 API 커밋에서 추가한다.

Redis 접속은 Spring 표준 `spring.data.redis.*`를 사용한다.
세션·인덱스가 독립적으로 eviction되지 않도록 인증 전용 Redis의 용량과 eviction 정책을 관리해야 한다.

## Security / 응답

- /actuator/health만 공개, 나머지는 JWT 인증 필요.
- Stateless, form login/Basic/request cache/CSRF 비활성화.
- Nimbus HS256: 서명, exp, iat, 선택적 nbf, 내부 INTEGER sub, token_type=access 검사.
- 자체 JWT 필터와 DB 사용자 조회는 없다. 시간 검증은 주입된 Clock 기준이며 별도 clock skew 허용은 없다.
- 성공은 data wrapper, 오류는 error(code/message/details 선택)와 trace_id.
- Redis 연결 없이도 기존 healthcheck가 UP을 반환하도록 Redis health indicator는 비활성화했다.
  따라서 health UP이 Redis 사용 가능을 보장하지 않는다. 인증 저장 실패는 503이다.
- 실제 배포에는 JWT_SECRET_KEY와 REDIS_KEY_PREFIX 주입이 필요하다. 실제 secret은 Compose나 저장소에 넣지 않는다.

## Refresh 저장

토큰은 sessionId.randomSecret이며 secret은 SecureRandom 32 bytes다.
원문은 저장하지 않고 SHA-256을 저장한다.

- 세션: <prefix>:refresh:session:<sessionId>, JSON + 남은 TTL
- JSON: user_id, device_id, token_hash, expires_at
- 인덱스: <prefix>:refresh:user:<userId>:sessions, Sorted Set(sessionId, 만료 epoch ms)

최초 저장은 인덱스 등록 후 SET NX + TTL 순서다. Lua/트랜잭션을 사용하지 않으므로 원자적이지 않다.
실패 시 성공으로 처리하지 않으며, 인덱스에 본문 없는 항목이 남을 수 있다.
인덱스 조회는 실제 세션과 소유자를 확인해 유효한 세션만 반환한다.
만료 score는 사용자 인덱스 조회 시 정리한다. 인덱스 자체 TTL은 두지 않아
동시 저장에 따른 TTL 단축으로 유효 세션을 잃지 않게 한다. 조회되지 않는 사용자의
만료 인덱스 항목은 남을 수 있으며, 운영 정리와 원자성은 후속 세션 생명주기 구현에서 검토한다.

rotation, logout 삭제, 전체 세션 삭제, blacklist는 없다.

## 검증

```powershell
.\gradlew.bat :api-app:test :api-app:bootJar --no-daemon
```

일반 테스트는 Redis를 mock하여 명령·직렬화·실패 처리를 검증한다.
실제 Redis 테스트는 격리된 테스트 Redis의 PACEON_TEST_REDIS_HOST와 선택적인
PACEON_TEST_REDIS_PORT를 지정해야 실행된다. 미지정 시 RedisIntegrationTest는 skip된다.
실제 Redis 테스트는 고유 prefix만 사용하고 해당 테스트 key만 정리한다.

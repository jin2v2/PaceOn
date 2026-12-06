# PaceOn 요구사항 명세서

| 항목 | 내용 |
|---|---|
| 문서 버전 | v1.4 |
| 작성일 | 2026-09-23 |
| 기준 코드 | `develop` @ `2f054b9` (2026-09-22 병합분까지) |
| 작성 원칙 | **실제 코드 > 기획·설계 문서 > 과거 논의.** 문서와 코드가 다르면 본문은 코드 기준으로 쓰고, 차이는 [부록 A](#부록-a-코드와-문서의-차이)에 남겼다. |
| 분석 범위 | `apps/mobile`, `apps/watch`, `backend`(domain·api-app·worker-app), `data`(model-service·running-model·파이프라인), `infrastructure`, `.gitlab-ci.yml`, `models/voice-build` |
| 제외 범위 | 아직 `develop`에 병합되지 않은 원격 브랜치(`feat/S15P21B210-194-ranking-and-test-flow`, `feat/S15P21B210-200-flyway`, `feat/S15P21B210-144-asset-path-cleanup`, `feat/S15P21B210-149-156-api-integration`) |
| 검증 방식 | 정적 코드 분석. 빌드·테스트·실기기 실행 결과가 아니다. |

## 목차

- [0. 문서 읽는 법](#0-문서-읽는-법)
- [1. 개요](#1-개요)
- [2. 시스템 개요](#2-시스템-개요)
- [3. 기능 요구사항](#3-기능-요구사항)
- [4. 비기능 요구사항](#4-비기능-요구사항)
- [5. 외부 인터페이스 요구사항](#5-외부-인터페이스-요구사항)
- [6. 데이터 요구사항](#6-데이터-요구사항)
- [7. 제약사항과 가정](#7-제약사항과-가정)
- [8. 구현 현황 요약](#8-구현-현황-요약)
- [9. 결정이 필요한 사항](#9-결정이-필요한-사항)
- [부록 A. 코드와 문서의 차이](#부록-a-코드와-문서의-차이)
- [부록 B. 코드 분석 중 발견한 결함과 위험](#부록-b-코드-분석-중-발견한-결함과-위험)
- [부록 C. 테스트 현황](#부록-c-테스트-현황)
- [부록 D. 변경 이력](#부록-d-변경-이력)

---

## 0. 문서 읽는 법

### 0.1 요구사항 ID

- 기능 요구사항은 `영역-번호`(예: `AUTH-01`)로 적는다. 영역 약어는 3장 각 절의 제목에 있다.
- 비기능 요구사항은 `NFR-분류-번호`(예: `NFR-SEC-03`), 결정 필요 항목은 `D-번호`, 결함은 `B-번호`로 적는다.
- 번호는 이 문서 안에서만 쓰는 식별자이며 Jira 이슈 번호와 관계없다.

### 0.2 구현 상태

| 표기 | 뜻 |
|---|---|
| ✅ 구현 | 코드에 동작 경로가 있고 호출·배포 경로까지 연결되어 있다. |
| 🟡 부분 | 핵심 동작은 있지만 일부가 빠졌다. 빠진 내용을 상세 칸에 **빠진 것**으로 적었다. |
| 🔌 미연결 | 코드는 있지만 호출하는 곳이나 배포 경로가 없거나, 기본값으로 꺼져 있다. |
| 📝 계획 | 기획·설계 문서에만 있고 코드에는 없다. |
| ⚠️ 결정 필요 | 코드와 기획이 서로 다르게 정해 두어 팀 결정이 필요하다. [9장](#9-결정이-필요한-사항)에 모았다. |

### 0.3 우선순위

| 표기 | 기준 |
|---|---|
| 필수 | 핵심 흐름(가입 → 초기 테스트 → 처방 → 러닝 → 분석 → 리포트)과 개인정보·보안에 필요하다. |
| 권장 | 동기 부여와 보조 기능(랭킹, 뱃지, AI 해설, 음성 안내, 기록 조회)이다. |
| 선택 | 편의 기능(메트로놈, 사진 꾸미기, 외부 건강 데이터 가져오기 등)이다. |

우선순위는 [07 출시범위]와 핵심 흐름을 기준으로 작성자가 제안한 값이며 팀 확정이 필요하다.

### 0.4 근거 표기

- 근거 칸의 링크는 저장소 안의 파일이다. 요구사항마다 대표 파일 1~2개만 적었다.
- 코드로 확인하지 못해 추론한 내용에는 **(추정)**을 붙였다.

---

## 1. 개요

### 1.1 목적

이 문서는 PaceOn 서비스가 **현재 코드 기준으로 무엇을 해야 하고, 실제로 어디까지 하고 있는지**를 한곳에 정리한다. 기능·비기능·인터페이스·데이터 요구사항과 구현 상태, 그리고 코드와 기획이 어긋나 팀 결정이 필요한 항목을 함께 담는다.

### 1.2 제품 범위

**포함**

- 휴대폰 앱(Flutter + Kotlin 네이티브, Android)과 Wear OS 워치 앱
- 백엔드 API 서버와 리포트 워커(Spring Boot)
- 러닝 모델 서비스(Python)와 빅데이터 파이프라인(Kafka·HDFS·Spark)
- 캐릭터 음성 자산 빌드 도구(오프라인)

**제외** (기획 문서가 명시적으로 제외했거나 코드에 없는 것)

- 앱 실행 중 음성 합성, 온라인 음성 다운로드, OS TTS로 대신 읽기
- 머신러닝 학습·서빙, 러닝 모델이 직접 만드는 추천 문장과 실시간 코칭
  (다음 세션 제안은 서버 규칙과 AI 문장으로 따로 만든다. [3.13](#313-aic-ai-해설다음-세션-제안) 참고)
- AI 해설에 되묻는 대화형 기능
- iOS 앱, 워치 단독 러닝, 휴대폰 단독 GPS 러닝(계획만 있음)
- 지난주 랭킹 조회, 수동 뱃지 지급, Flink 실시간 처리

### 1.3 용어 정의

| 용어 | 뜻 |
|---|---|
| VDOT | Daniels 공식으로 계산한 러닝 능력 지수. 예상 기록과 존별 페이스의 기준이다. |
| 존(Z1~Z5) | 강도 구간. 앱 표시명은 아주 가볍게 / 편하게 오래 / 적당히 힘들게 / 숨차게 / 짧고 강하게, 모델 라벨은 회복 / 편함 / 보통 / 힘듦 / 매우 힘듦이다. |
| R1·R2·R3 | 초기 테스트. R1 편하게 20분(`TEST_EASY20`), R2 최대 노력 6분(`TEST_6MIN`), R3 최대 노력 12분(`TEST_12MIN`) |
| RT | 재테스트 12분(`RETEST_12MIN`) |
| 러너 상태 | 초기 테스트 뒤 모델이 만든 사용자 능력·상태 스냅샷(`state_json`) |
| 처방 | 존과 가용 시간으로 만든 1회 러닝 계획. 구간 종류는 WU(준비)·E(편안한 달리기)·M(지속주)·T(템포)·I(인터벌)·JOG(회복 조깅)·CD(마무리)다. |
| DAILY | 처방에 연결된 일반 러닝. 서버의 `run_type` 값이다. |
| RPE(CR10) | 러닝 뒤 사용자가 입력하는 체감 강도 0~10 |
| 배치 | 휴대폰이 서버로 보내는 원문 묶음(`RUN_METRICS_BATCH` v2, 샘플 1~60개) |
| stream-end | 휴대폰이 보내는 종료 선언(전체 샘플 수와 마지막 순번) |
| 리포트 워커 | worker-app의 서비스 워커. DB를 주기적으로 읽어 분석·저장·이벤트 발행을 한다. |
| `run.report.ready` | 분석 완료 이벤트. 뱃지 지급과 AI 해설이 이 이벤트를 받는다. |
| 모델 tier / 랭킹 티어 / 캐릭터 레벨 | 서로 다른 값이다. 모델 tier는 beginner·intermediate·advanced, 랭킹 티어는 1~5, 캐릭터 레벨은 거리 XP 기반(미구현)이다. |
| 음성팩 | 앱에 내장하는 사전 제작 음성 클립 묶음과 manifest |
| GMS | SSAFY가 제공하는 LLM 게이트웨이. AI 해설 생성에 쓴다. |

### 1.4 참고 문서

| 문서 | 용도 |
|---|---|
| [01 통합기획서] | 사용자 여정, 기능 범위, 법적 요건(§11) |
| [02 러닝모델] | 모델 입력·출력·운영 규칙의 기준 문서 |
| [03 TTS] | 음성 정책과 음성 자산 제작 |
| [04 랭킹] · [ranking-contract] | 캐릭터 XP, 주간 랭킹 |
| [11 뱃지] · [badge-catalog.json] | 뱃지 25종 |
| [05 빅데이터] · [pipeline-plan] | 수신·레이크·배치 |
| [10 클라이언트 경계] · [mobile-running-v1] | 휴대폰·워치·서버 경계 |
| [12 종료후 흐름] | 종료 화면, RPE, 결과 화면 |
| [openapi.yaml] | HTTP 계약(v1.0.0) |
| [ai-comment-plan] · [ai-comment-io-spec] | AI 해설 기획과 입출력 규격 |
| [service-features-navigation] | 기능명세 29개와 화면 배치 |
| [feature-spec-device-audit] | 기능 실기기 감사(09-16) |
| [BACKEND_Convention] | 백엔드 개발 규약 |

---

## 2. 시스템 개요

### 2.1 서비스 정의

PaceOn은 Galaxy Watch로 러닝을 측정하는 러닝 코칭 서비스다. 흐름은 다음과 같다.

1. 서로 다른 날 세 번의 초기 테스트로 사용자의 현재 러닝 능력(러너 상태)을 추정한다.
2. 사용자가 고른 강도와 시간에 맞춘 1회 러닝(처방)을 제시한다.
3. 러닝 뒤 분석 리포트로 수행을 평가하고 러너 상태를 갱신해 다음 러닝에 반영한다.

주간 랭킹, 뱃지, AI 해설, 캐릭터 음성 안내가 꾸준히 달리도록 돕는다.

### 2.2 시스템 구성

```mermaid
flowchart LR
  subgraph Device["사용자 기기"]
    W["워치 앱<br/>Health Services 측정"]
    P["휴대폰 앱<br/>Flutter + Kotlin"]
  end
  subgraph S1["서비스 서버"]
    API["api-app<br/>REST API"]
    WK["worker-app<br/>리포트 워커"]
    PG[("PostgreSQL")]
    RD[("Redis")]
  end
  subgraph S2["데이터 서버"]
    K[["Kafka"]]
    MS["model-service<br/>러닝 모델"]
    RS["raw-sink"]
    H[("HDFS")]
    SP["Spark 주간 집계"]
  end
  G["Google OAuth"]
  L["GMS LLM"]

  W -->|Data Layer| P
  P -->|HTTPS REST| API
  API --> PG
  API --> RD
  API -->|run.raw · run.ended| K
  K --> RS --> H
  H -.-> SP
  WK -->|5초 폴링| PG
  WK -->|분석 요청| MS
  API -->|처방 계산| MS
  WK -->|run.report.ready| K
  K -->|뱃지 · AI 해설| API
  API --> G
  API --> L
```

- 서비스 서버의 PostgreSQL·Redis·Nginx 구성 파일은 저장소에 없다. 저장소에는 API·워커 compose만 있다.
- model-service는 데이터 서버 dev 구성에만 있다.

### 2.3 액터

| 액터 | 역할 |
|---|---|
| 러너(사용자) | 가입, 테스트, 목표 설정, 러닝, RPE 입력, 결과·랭킹·뱃지 확인 |
| 워치 앱 | 휴대폰 명령으로 측정을 시작·종료하고 측정값을 휴대폰으로 보낸다. |
| 휴대폰 앱 | 화면, 워치 제어, 기기 내 저장, 음성 안내, 서버 업로드 |
| API 서버 | 인증, 프로필, 처방, 원문 수신, 조회 API, 뱃지 지급, AI 해설 |
| 리포트 워커 | 분석 입력 수집, 모델 호출, 결과·랭킹 저장, 주간 마감 |
| 모델 서비스 | 처방 계산, 러닝 분석(순수 계산) |
| 데이터 파이프라인 | 원문 레이크 적재, 주간 집계 |
| 외부 시스템 | Google OAuth, GMS, Samsung Health, Health Connect, Google Maps |
| 운영자 | CI/CD 배포, 기능 플래그와 DDL 적용 |
| 음성 제작 담당 | 음성 자산 빌드와 검수 |

### 2.4 핵심 사용자 흐름

```mermaid
flowchart TD
  A["Google 로그인"] --> B["최초 프로필 · 센서 동의"]
  B --> C["초기 테스트 R1 → R2 → R3<br/>서로 다른 날"]
  C --> D["러너 상태 초기화"]
  D --> E["목표 설정<br/>강도 Z1~Z5 · 10~90분"]
  E --> F["처방 확인"]
  F --> G["워치와 동기화해 시작 → 러닝"]
  G --> H["종료 · RPE · 사진"]
  H --> I["업로드 → 분석 → 리포트 · AI 해설 · 뱃지"]
  I --> E
  D -.->|28일마다| J["재테스트 12분"]
  J --> D
```

### 2.5 러닝 데이터 처리 흐름

```mermaid
sequenceDiagram
  participant W as 워치
  participant P as 휴대폰
  participant A as API
  participant DB as PostgreSQL
  participant K as Kafka
  participant R as 리포트 워커
  participant M as 모델 서비스
  P->>W: prepare → start(시작 시각, 제한 시간)
  loop 측정 중
    W-->>P: metrics 패킷(Message + DataItem)
    P->>P: Room 저장 · 음성 안내
  end
  W-->>P: ended(isFinal)
  P->>A: POST /api/runs
  P->>A: PUT batches (30패킷씩)
  A->>DB: run_chunks 저장
  A->>K: run.raw
  P->>A: PUT stream-end
  A->>K: run.ended (모든 샘플 도착 시)
  P->>A: PUT rpe
  R->>DB: 5초마다 조회
  R->>M: service-analysis
  R->>DB: 결과 · 상태 · 랭킹 저장 (단일 트랜잭션)
  R->>K: run.report.ready
  K->>A: 뱃지 지급 · AI 해설 생성
  P->>A: GET report · badges/new · comment
```

### 2.6 기술 스택과 운영 환경

| 구성 | 기술·버전 | 근거 |
|---|---|---|
| 휴대폰 앱 | Flutter(Dart ^3.13.2), Kotlin 네이티브(AGP 9.1, Kotlin 2.4, Room 2.8.5), minSdk 29 | [mobile build.gradle.kts] |
| 워치 앱 | Kotlin, Compose for Wear OS, Health Services 1.1.0-rc02, minSdk 30 · targetSdk 36 · compileSdk 37 | [watch build.gradle.kts] |
| API·워커 | Java 17, Spring Boot 3.5.16, Gradle 8.13, PostgreSQL(로컬 16), Redis 7, spring-kafka, Jib | [application.yml (api)] |
| 모델 서비스 | Python 3.12 이상, 표준 라이브러리 HTTP 서버, running_model(외부 의존성 없음) | [server.py] |
| 데이터 | Kafka 3.9.1(KRaft 단일 노드), Hadoop 3.4.1(HDFS DataNode 1개), PySpark 3.5.6, pyarrow 23 | [platform compose] |
| 음성 빌드 | Python 3.11 이상, Qwen3-TTS 12Hz 1.7B VoiceDesign·Base(qwen-tts 0.1.1), ffmpeg | [models.yaml] |
| CI/CD | GitLab CI(러너 `paceon-ci`), Docker Hub, SSH 배포 | [.gitlab-ci.yml] |
| 외부 연동 | Google Sign-In, GMS(gpt-5.4-mini), Google Maps SDK, Samsung Health Data SDK 1.1.0, Health Connect 1.1.0 | [GmsProperties] |

---

## 3. 기능 요구사항

### 3.1 AUTH 인증·계정

Google 계정으로만 가입하고 로그인한다. 서버는 자체 JWT를 발급하고, 휴대폰 앱은 토큰을 보안 저장소에 둔다.

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| AUTH-01 | Google 로그인·가입 | 앱이 Google ID 토큰을 받아 `POST /api/auth/google`(device_id, platform=ANDROID)로 보낸다. 서버는 Web Client ID를 audience로 검증하고 `sub`만 저장한다(이메일·이름은 저장하지 않음). 첫 로그인이면 계정을 만든다. 응답의 `profile_completed`가 false면 온보딩, true면 홈으로 보낸다. 취소·네트워크·Play 서비스 오류는 사유별 문구로 안내한다. | 필수 | ✅ 구현 | [AuthController], [GoogleAuthService], [auth_session.dart] |
| AUTH-02 | 토큰 발급 정책 | Access 토큰: HS256 JWT, 30분, claim `sub`·`iat`·`exp`·`jti`·`token_type=access`. Refresh 토큰: 14일, 원문은 앱만 보관하고 서버(Redis)는 SHA-256 해시만 저장한다. 기기(device_id)당 세션은 1개이며 기기 수 제한은 없다. 서명 키가 32바이트 미만이면 서버가 기동하지 않는다. | 필수 | ✅ 구현 | [JwtTokenProvider], [RefreshTokenStore], [AuthConfiguration] |
| AUTH-03 | 토큰 재발급 | `POST /api/auth/refresh`. 재발급할 때마다 access·refresh를 모두 새로 바꾸고 만료를 14일 연장한다(원자적 회전). 이미 쓴 refresh를 다시 쓰면 401이다. 앱은 401을 받으면 1회 재발급 후 다시 요청하고, 동시에 발생한 재발급은 하나로 합친다. 재발급이 400·401·403이면 토큰을 지우고 로그인 화면으로, 네트워크 오류·5xx면 토큰을 유지한다. | 필수 | ✅ 구현 | [RefreshAuthService], [paceon_api_client.dart] |
| AUTH-04 | 로그아웃 | `POST /api/auth/logout`으로 현재 기기의 세션만 폐기한다(멱등, 204). 앱은 서버가 성공하면 Google 로그아웃과 토큰 삭제를 한다. **빠진 것:** 서버 호출이 실패하면 로그아웃되지 않는다(오프라인 로그아웃 불가). 기기에 남은 러닝 기록은 지우지 않는다. | 필수 | 🟡 부분 | [LogoutAuthService], [auth_session.dart] |
| AUTH-05 | 회원 탈퇴 | 확인 대화상자를 거쳐 `DELETE /api/users/me`(Idempotency-Key, 성공할 때까지 같은 키)를 호출한다. 서버는 계정을 비활성화하고 refresh 세션을 모두 폐기하며, 반복 호출해도 204다. **빠진 것:** 데이터 삭제·익명화가 없다. 같은 Google 계정으로 다시 가입할 수 없고(403), 닉네임도 계속 점유된다(NFR-PRIV-04). | 필수 | 🟡 부분 | [WithdrawUserService], [settings_screen.dart] |
| AUTH-06 | 활성 사용자 확인 | 인증된 모든 요청에서 DB로 사용자 존재와 활성 여부를 확인한다. 없으면 401, 비활성이면 403 `USER_INACTIVE`, DB 오류면 503이다. 탈퇴 재요청(`DELETE /api/users/me`)만 예외로 통과시킨다. | 필수 | ✅ 구현 | [ActiveUserFilter] |
| AUTH-07 | 앱 접속 설정 확인 | 앱 시작 때 API 주소와 OAuth client ID를 읽는다. 빌드 인자(dart-define)가 우선이고, 없으면 네이티브 빌드 설정을 쓴다(debug `dev-api.paceon.world`, release `api.paceon.world`). 둘 중 하나라도 없으면 "로그인 설정을 확인하지 못했어요" 화면만 보여준다. | 필수 | ✅ 구현 | [main.dart], [mobile build.gradle.kts] |

### 3.2 USER 프로필·동의

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| USER-01 | 최초 프로필 저장 | 온보딩을 마치면 `PUT /api/users/me/profile`로 한 번에 저장한다. 한 번만 가능하며 다시 요청하면 409 `PROFILE_ALREADY_COMPLETED`다. 필드와 범위: 닉네임 1~8자 `[가-힣A-Za-z0-9]`, 출생연도 1900~현재 연도, 키 50.0~250.0cm, 몸무게 10.0~300.0kg(소수 첫째 자리까지, 넘는 자릿수는 반올림하지 않고 거부), 심박 동의(boolean). 앱과 서버가 같은 규칙으로 검증한다. | 필수 | ✅ 구현 | [UserProfileService], [profile_field.dart] |
| USER-02 | 닉네임 중복 확인 | `GET /api/users/nickname/availability`. 대소문자를 무시하고, 비활성 사용자도 포함해 비교하며, 본인은 제외한다. 온보딩은 중복 확인을 통과해야 다음 단계로 간다. **빠진 것:** 금칙어 검사가 없다. 대소문자를 무시하는 유니크 제약(`uq_users_nickname_ci`)이 DB에 실제로 있는지 저장소로는 확인되지 않는다. | 필수 | 🟡 부분 | [UserProfileService], [onboarding_screen.dart] |
| USER-03 | 닉네임 변경 | `PATCH /api/users/me/nickname`. 프로필을 완료한 뒤에만 가능하다(409 `PROFILE_INCOMPLETE`). 변경 횟수는 제한하지 않는다(랭킹 공개에 대한 사용자 통제 수단). 대소문자만 바꿔도 변경으로 처리한다. | 필수 | ✅ 구현 | [UserController] |
| USER-04 | 신체정보 수정 | `PATCH /api/users/me/body-profile`로 출생연도·키·몸무게를 부분 수정한다. 한 필드 이상이 필요하고, 모르는 필드·명시적 null·문자열 숫자는 400이며, 값이 같으면 저장하지 않는다. 앱은 설정 > 내 정보에서 항목별로 편집하고 바뀐 필드만 보낸다. | 필수 | ✅ 구현 | [UserProfileService], [profile_screen.dart] |
| USER-05 | 내 정보 조회 | `GET /api/users/me`. 프로필을 마치지 않았어도 200이며 미입력 필드는 null이다. | 필수 | ✅ 구현 | [UserController] |
| USER-06 | 센서 기록 수집 동의 | 앱은 "센서 기록 수집·분석" 동의(버전 1)를 받는다. 프로필을 마친 계정은 서버 `heart_rate_consent`에 저장하고(`PATCH /api/users/me/consents/heart-rate`, JSON boolean만 허용), 마치지 않은 계정은 기기에 두었다가 프로필 저장 때 함께 보낸다. 동의가 없으면 러닝을 시작할 수 없다. 해제하면 새 러닝과 업로드를 멈추되 기존 기록은 지우지 않는다. **빠진 것:** 서버는 최신 값과 변경 시각만 남기고 동의 이력이 없다. 위치·심박·랭킹 공개가 동의 하나에 합쳐져 있다(USER-08·09). | 필수 | 🟡 부분 | [api_sensor_consent_repository.dart], [sensor_consent_dialog.dart] |
| USER-07 | 심박 비동의 사용자 처리 | 기획: 심박 동의를 거부해도 GPS 러닝은 정상 이용할 수 있어야 한다. 코드: 리포트 워커·분석 뷰·처방 생성이 `consent_granted=true`인 사용자만 처리한다. 그래서 비동의 사용자는 초기화·처방·리포트·랭킹을 받지 못한다(처방 422 `HEART_RATE_CONSENT_REQUIRED`). | 필수 | ⚠️ 결정 필요 | [worker-pipeline.sql], [PrescriptionCreationService] |
| USER-08 | 위치정보 동의(분리) | 약관과 분리한 위치정보 수집·이용 동의를 받는다. | 필수 | 📝 계획 | [01 통합기획서] |
| USER-09 | 랭킹 공개 고지·동의 | 모든 사용자가 랭킹에 참여하므로, 가입 절차에서 공개 항목을 고지하고 동의를 받는다. | 필수 | 📝 계획 | [01 통합기획서] |

### 3.3 ONB 앱 진입·온보딩·홈

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| ONB-01 | 앱 시작 분기 | 스플래시(최소 2.4초) → 인증 복원(refresh 토큰 또는 Google 무음 로그인) → 로그인 / 온보딩 / 메인 화면 순으로 분기한다. 설정 로드는 최대 3회 다시 시도하고, 실패하면 [다시 불러오기]·[홈 둘러보기]를 보여준다. "동작 줄이기"가 켜져 있으면 스플래시 영상을 틀지 않는다. | 필수 | ✅ 구현 | [app.dart], [onboarding_splash_screen.dart] |
| ONB-02 | 최초 설정(온보딩) | 7단계로 진행한다. 정보 이용 안내(센서 동의, 동의 없이도 진행 가능) → 닉네임(중복 확인 필수) → 출생연도 → 키 → 몸무게 → 입력 확인 → 워치 연결 확인·Samsung Health 가져오기(선택, 나중에 가능). 모든 입력은 필수이고 보류 버튼은 없다. 뒤로 가기는 이전 단계로 간다. 화면 높이 360 미만, 키보드 표시, 글자 1.25배 초과일 때는 스크롤 모드로 바꾼다. 서버 계정은 중간 단계를 저장하지 않으므로, 도중에 앱을 끄면 처음부터 다시 입력한다. | 필수 | ✅ 구현 | [onboarding_screen.dart], [api_onboarding_repository.dart] |
| ONB-03 | 메인 내비게이션 | 탭은 랭킹 · 홈(기본, 가운데) · 마이 세 개다. 폭 600dp 미만은 하단 바, 이상은 내비게이션 레일로 보여준다. 러닝 중에는 탭을 숨기고 입력을 무시한다. 홈이 아닌 탭에서 뒤로 가기를 누르면 홈으로, 홈에서는 앱을 나간다(러닝 중에는 나갈 수 없음). | 필수 | ✅ 구현 | [adaptive_shell.dart], [app.dart] |
| ONB-04 | 홈 화면 | 구성: 워치 연결 배지·설정 버튼, 분석 진행·실패 공지, 목표 카드(남은 테스트 N/3 · 목표 없음 · 처방 거리와 평균 목표 페이스 · 재테스트 안내), 이번 주 러닝(거리와 요일별 달린 날), 코치 문구, 러너 상태 요약(D-day), 주 버튼(테스트 러닝 시작 / 러닝 시작하기). 당겨서 새로고침하고, 홈 탭으로 돌아오거나 앱이 전경으로 오면 다시 조회한다. 재테스트 캐러셀은 6초마다 넘어가며, 사용자 조작·동작 줄이기·접근성 탐색·백그라운드 중에는 멈춘다. | 필수 | ✅ 구현 | [home_screen.dart] |
| ONB-05 | 홈 데이터 출처 | 서버에서 러너 상태, 이번 주 요약(`weeks=1`), 최근 러닝 50건(분석 상태)을 가져오고, 각각 실패하면 기기 값으로 대신한다. 처방 카드는 기기에 오늘 날짜로 저장한 목표만, 초기 테스트 진행은 기기의 워치 기록만 보고 판단한다. **빠진 것:** 서버의 처방·테스트 상태를 조회하지 않아서 앱을 다시 설치하거나 기기를 바꾸면 진행 상황이 사라진다. | 필수 | 🟡 부분 | [api_home_repository.dart], [local_home_repository.dart] |
| ONB-06 | 러너 상태 상세 화면 | 존별 페이스·심박, 예상 기록 등을 보여주는 상세 화면이다. 지금은 요약 카드를 누르면 "러너 상태 화면을 준비 중이에요" 안내만 뜬다. | 권장 | 📝 계획 | [app.dart] |
| ONB-07 | 이전 러닝 마무리 유도 | 이전 러닝의 RPE·사진 마무리가 남아 있으면 새 러닝 전에 "이전 러닝을 마무리할까요?"([완료 화면 보기]/[새 러닝 시작])를 묻는다. | 권장 | ✅ 구현 | [app.dart] |

### 3.4 TEST 초기 테스트·재테스트

러너 상태를 만들려면 서로 다른 날에 세 번 테스트한다. 기획서의 입문자 단축 경로(R1만으로 초기화)는 현재 코드에서 제거되었다.

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| TEST-01 | 초기 테스트 구성 | R1 편하게 20분 → R2 최대 노력 6분 → R3 최대 노력 12분 순서다. **세 회차가 모두 유효해야** 러너 상태가 초기화(READY)된다. 입문자 분기와 PAR-Q 양성 분기는 없다. | 필수 | ✅ 구현 | [test_model.py], [service_analysis.py] |
| TEST-02 | 회차 진행 조건 | 앱: 순서대로, 이전 테스트보다 뒤 날짜에, 워치 최종 활동 시간이 목표(20·6·12분) 이상인 기록만 인정한다. 같은 날 이미 하나를 기록했으면 "오늘의 테스트를 기록했어요" 대기 상태가 된다. 서버: 러닝을 등록할 때 선행 회차 세션이 `COMPLETED`여야 한다(R2←R1, R3←R2, RT←R3, 어기면 422 `TEST_SEQUENCE_INVALID`). 모델: 회차별 유효성(TEST-04·05)으로 판정한다. **차이:** 세 판정 기준이 서로 달라서, 모델이 무효로 본 회차도 앱에서는 완료로 보일 수 있다. | 필수 | ⚠️ 결정 필요 | [initial_test_progress.dart], [RunService], [TestRunStatusService] |
| TEST-03 | 운동 전 건강 확인 | 테스트를 준비하기 전에 공식 건강 확인 안내(CSEP Get Active Questionnaire, 외부 브라우저)를 제공한다. "진행할 수 있어요"를 골라야 워치 확인 단계로 넘어간다. 응답은 저장하지 않고 앱이 의료 판정을 하지 않는다. | 필수 | ✅ 구현 | [initial_test_screen.dart] |
| TEST-04 | R1 유효 판정 | 활동 시간이 1,185초(20분−15초) 이상이고 거리가 0보다 커야 한다. 걷기가 3분을 넘어도 무효가 아니며, `easy20_not_continuous` 플래그와 beginner 티어로 반영된다. 버튼 일시정지는 워치가 그만큼 더 뛰게 하므로 판정에 쓰지 않는다. 버튼 없이 멈춘 시간(0.3m/s 미만 10초 이상)은 활동 시간에 되돌려 넣고, 합계가 30초(`TEST_PAUSE_TOL_S`)를 넘으면 `TEST_EASY20_PAUSED`로 무효다. 30초 이하면 유효이고 `test_paused` 플래그로 신뢰도를 한 단계 낮춘다. | 필수 | ✅ 구현 | [test_model.py] |
| TEST-05 | R2·R3 유효 판정 | 노력 구간은 [effort_start_s, +6분 또는 +12분]이다. 구간과 겹친 정지(버튼·자동) 합계가 30초(`TEST_PAUSE_TOL_S`)를 넘으면 `TEST_EFFORT_PAUSED`, 마지막 샘플이 구간 끝−15초보다 앞이면 `TEST_EFFORT_INCOMPLETE`로 무효이며, 무효인 회차만 다시 한다. 30초 이하 정지는 유효이고 `test_paused` 플래그로 신뢰도를 한 단계 낮춘다. 멈춘 시간도 구간에 남아 거리는 그만큼 짧게 잡힌다. 12분 재테스트도 같다. **빠진 것:** 앱과 서버가 effort_start_s(GPS 잠금 시각)를 보내지 않아 항상 0으로 계산한다. | 필수 | 🟡 부분 | [test_model.py], [ServiceInputs] |
| TEST-06 | 테스트 상태 조회 API | `GET /api/test-runs/status`는 `initialization_status`(NOT_STARTED/IN_PROGRESS/READY), 회차별 상태(LOCKED/AVAILABLE/RUNNING/PROCESSING/COMPLETED/INVALID)와 run_id, `next_run_type`, `retest_due_at`을 준다. READY는 모델 판정상 3회가 COMPLETED(서로 다른 run_id)이고 러너 상태 필드가 모두 있을 때만이다. **빠진 것:** 앱이 이 API를 호출하지 않는다. | 필수 | 🔌 미연결 | [TestRunStatusService], [InitialTestReadinessService] |
| TEST-07 | 테스트 자동 종료 | 워치가 목표 활동 시간(20·6·12분)에 도달하면 스스로 종료한다. 일시정지 시간은 빼고 세며, 휴대폰 연결과 무관하게 동작한다. | 필수 | ✅ 구현 | [RunTimeLimit.kt], [ExerciseSessionService.kt] |
| TEST-08 | 초기 테스트 완료 안내 | 세 번째 기록 직후 완료 화면을 한 번 보여주고, [첫 목표 러닝 준비하기]로 목표 설정을 연다. | 권장 | ✅ 구현 | [initial_test_completion_screen.dart] |
| TEST-09 | 재테스트 | 마지막 테스트 후 28일이 되면 12분 재테스트(`retest_due`), 56일 이상이면 `retest_overdue`다. 패시브 추정과 기준 VDOT 차이가 2.0을 넘거나 14일 이상 쉬면 예정일을 앞당긴다. 재테스트는 VDOT·기준선을 다시 고정하고 다음 예정일을 +28일로 잡는다. 서버는 `next_run_type=RETEST_12MIN`을 주고, 앱은 테스트 기록이 3건 이상일 때 재테스트 카드를 보여준다(하루 1회 제한 없음). | 권장 | ✅ 구현 | [test_model.py], [post_run.py], [initial_test_screen.dart] |
| TEST-10 | 테스트용 RPE 질문 | R2·R3·RT는 "끝까지 최대로 뛰었나요?"로 묻고 참고 안내를 함께 보여준다. | 권장 | ✅ 구현 | [rpe_card.dart] |

### 3.5 STATE 러너 상태

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| STATE-01 | 러너 상태 조회 | `GET /api/runner-state`는 `status`(NOT_READY/READY), `state`(모델 state_json 원본), `updated_at`을 준다. READY 조건은 TEST-06과 같다. 상태가 없어도 오류가 아니라 200 NOT_READY다. **빠진 것:** `next_action`이 항상 null이다. | 필수 | 🟡 부분 | [RunnerStateService] |
| STATE-02 | 상태 항목 | vdot, vdot_band[하한,상한], vdot_calib, tier(beginner/intermediate/advanced), confidence(low/medium/high), flags, hrmax·hrmax_source, zones Z1~Z5(pace_sec_km[느림,빠름], hr_bpm), race_equiv(1k·3k·5k·10k·하프·풀), longest_30d_km, max_session_km, weekly_km_prev·cur, comfortable_km, load(TRIMP·sRPE·ATL·CTL), last_test_at, next_test_due_at, days_to_test | 필수 | ✅ 구현 | [report.py] |
| STATE-03 | 초기화 계산 | VDOT = (6분 VDOT + 12분 VDOT) / 2(Daniels 식, R1은 쓰지 않음). HRmax = R3의 10초 지속 최고 심박(심박 품질이 OK일 때), 아니면 208 − 0.7 × 나이. 신뢰도 = 품질 외 플래그가 0개·1개·2개 이상이면 high(±1.5)·medium(±2.5)·low(±4.0). 티어 = R1이 연속이 아니거나 VDOT < 30이면 beginner, 30~45면 intermediate, 45 초과면 advanced | 필수 | ✅ 구현 | [test_model.py], [model config.py] |
| STATE-04 | 러닝 후 상태 갱신 | 두 경로로 VDOT를 갱신한다. 심박 경로는 steady 구간 5개 이상일 때 EMA α=0.15, 계단 경로는 Z4·Z5 처방에서 성공 +0.3 / 실패 −0.5다. 14일 누적 변화는 ±1.0까지(`vdot_rate_limited`), 불확실 폭은 매번 ×0.95(하한 0.5). HRmax는 더 높은 지속 최고(220 이하)가 나올 때만 올린다. 14일 이상 쉬면 주당 2%씩 낮추고(하한 90%) 재테스트를 예약한다. 초기화 뒤 신뢰도는 갱신하지 않는다(기획서에도 규칙 없음). | 필수 | ✅ 구현 | [post_run.py] |
| STATE-05 | 앱의 상태 표시 | 홈 요약 문구의 우선순위는 retest_overdue → retest_due·D-day → hard_within_48h → weekly_increase_gt_20pct → detraining → 입문자·일반 격려 순이다. 마이에는 "러너 티어"를 보여준다. **빠진 것:** 상세 화면이 없고(ONB-06), 티어를 서버 원시값(예: beginner)으로 노출한다. | 권장 | 🟡 부분 | [home_screen.dart], [my_page_screen.dart] |
| STATE-06 | 값 분리 | 모델 tier, 랭킹 티어(1~5), 캐릭터 레벨은 서로 다른 값으로 저장하고 표시한다. | 필수 | ✅ 구현 | [01 통합기획서] |

### 3.6 PRES 목표 설정·처방

**존 기준표** (모델 [model config.py])

| 존 | 앱 표시명 | 모델 라벨 | %VDOT | %HRmax | 성격 |
|---|---|---|---|---|---|
| Z1 | 아주 가볍게 | 회복 | 0.59~0.66 | 0.65~0.72 | E 하단 |
| Z2 | 편하게 오래 | 편함 | 0.66~0.74 | 0.72~0.79 | E 상단 |
| Z3 | 적당히 힘들게 | 보통 | 0.75~0.84 | 0.80~0.89 | M(지속주) |
| Z4 | 숨차게 | 힘듦 | 0.83~0.88 | 0.88~0.92 | T(템포) |
| Z5 | 짧고 강하게 | 매우 힘듦 | 0.95~1.00 | 0.97~1.00 | I(인터벌) |

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| PRES-01 | 러닝 목표 입력 | 목표 시트에서 시간(10~90분, 5분 단위, 기본 30분)과 강도(Z1~Z5, 기본 Z2)를 고른다. 강도 카드를 고르면 체감 설명·추천 상황·구성 안내가 펼쳐진다. 저장 전 선택은 임시이고, 저장에 실패해도 선택이 남는다. 러닝 중·종료 상태·테스트 목표일 때는 편집할 수 없다. | 필수 | ✅ 구현 | [running_goal_sheet.dart] |
| PRES-02 | 처방 생성 | `POST /api/prescriptions` {requested_zone, available_min 1~240}, Idempotency-Key(선택, 1~64자). 조건: 프로필 완료(아니면 409 `PROFILE_INCOMPLETE`), 심박 동의(422), 러너 상태 READY(422 `RUNNER_STATE_NOT_READY`). 서버가 모델 서비스를 호출(연결 1초·응답 5초, 재시도 없음)하고, 처방·구간·모델 컨텍스트를 한 트랜잭션에 저장한 뒤 201을 준다. 모델 장애는 503 `MODEL_UNAVAILABLE`이며 내부 메시지는 노출하지 않는다. | 필수 | ✅ 구현 | [PrescriptionCreationService], [PrescriptionModelClient] |
| PRES-03 | 처방 구성 규칙 | 강등: Z4·Z5인데 25분 미만이거나 Z3 본세트가 5분 미만이면 Z2로 만든다. 구성: Z1·Z2는 E 단일, Z3는 WU+M+CD, Z4는 WU+T(연속 20분 이하, 넘으면 크루즈 3회)+CD, Z5는 WU+인터벌(I 3~4분·회복 2~3분)+CD. 인터벌 총량 상한은 max(2, min(10, 0.08×지난주 km))km, 총거리 상한은 30일 최장 거리×1.10이다(넘으면 CD → WU → 반복 수 → 본세트 순으로 줄임). 플래그: 강등, `session_distance_capped`, `reps_reduced`, `time_unfilled`(0.5분 넘게 남음), `weekly_increase_gt_20pct` | 필수 | ✅ 구현 | [session_builder.py], [model config.py] |
| PRES-04 | 처방 멱등성 | 같은 키로 같은 요청을 다시 보내면 저장본을 그대로 돌려주고(모델 재호출 없음), 같은 키로 다른 요청이면 409 `IDEMPOTENCY_KEY_CONFLICT`다. **빠진 것:** 앱이 요청마다 새 키를 만들어서, 응답을 못 받고 다시 보내면 처방이 중복 생성될 수 있다. | 필수 | 🟡 부분 | [PrescriptionCreationService], [running_controller.dart] |
| PRES-05 | 처방 상세 | `GET /api/prescriptions/{id}`는 본인 처방만 준다(없거나 남의 것이면 404). 앱은 요청 → 적용 강도, 러닝 시간, 목표 거리, 평균 목표 페이스, 조정 사유(거리 제한·강도 변경·남는 시간·주간 20% 증가), 구간별 계획(이름·시간·목표 페이스·목표 심박)을 보여준다. | 필수 | ✅ 구현 | [PrescriptionQueryService], [prescription_detail_screen.dart] |
| PRES-06 | 앱의 처방 연동 | 앱은 처방 목표나 테스트만 시작할 수 있다(`enforcePrescribedGoals`, 자유 러닝 불가). 처방 API 호출은 빌드 플래그 `PACEON_PRESCRIPTION_API_ENABLED`가 켜져 있어야 한다. **현재:** 플래그 기본값이 false이고 빌드 설정·CI에서 켜지 않는다. 그래서 기본 빌드에서는 목표 러닝을 만들 수 없고 테스트 러닝만 할 수 있다. | 필수 | 🔌 미연결 | [running_controller.dart], [app.dart] |
| PRES-07 | 자유 러닝 | 기획: 목표 없이 달리는 자유 러닝(시간 무제한)이 있다. 코드: 앱이 자유 러닝을 거부하고, 서버는 DAILY 러닝에 처방을 요구한다. | 권장 | ⚠️ 결정 필요 | [run-modes], [RunService] |

### 3.7 RUN 러닝 진행(휴대폰)

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| RUN-01 | 러닝 준비 화면 | 오늘의 목표(테스트 안내, 또는 처방 거리·페이스·구간), 거리 안내·메트로놈 설정, 워치 연결 상태, 센서 동의 상태, 이전 기록 보기, 시작 버튼을 보여준다. 동의하지 않았으면 시작 버튼이 동의 대화상자를 먼저 연다. 하단 탭은 숨긴다. | 필수 | ✅ 구현 | [running_tab.dart] |
| RUN-02 | 시작 조건 | 준비 상태, 센서 동의, 테스트나 처방 목표, (처방이면) 구간 있음, 워치 연결(확인 4초)을 모두 만족해야 한다. 조건마다 사유를 보여준다(예: "워치에서 PaceOn을 열고 연결해 주세요."). | 필수 | ✅ 구현 | [running_controller.dart] |
| RUN-03 | 워치 시작 동기화 | 세션 ID(UUID v4)를 만들어 저장하고 워치에 prepare를 보낸다. `prepared`를 받으면 시작 시각(현재+3.5초)과 제한 시간을 start로 보낸다. `scheduled:<시각>`이 보낸 값과 같으면 3·2·1 카운트다운을 하고, 첫 ACTIVE를 받으면 러닝 상태로 바꾼다. 명령 전송은 8초, 응답 대기는 15초가 한도다(넘으면 안내만 하고 상태 유지). 예약 시각이 이미 지났으면 자동으로 취소한다. 여러 번 눌러도 명령은 한 번만 간다. | 필수 | ✅ 구현 | [running_controller.dart], [wear_sync_service.dart] |
| RUN-04 | 시작 취소 | 준비·카운트다운 중 [시작 취소]. 메시지와 DataItem을 함께 보내고, 워치의 `cancelled`를 받거나 3초가 지나면 준비 화면으로 돌아간다. 목표는 그대로 둔다. 취소와 실제 시작이 겹치면 이미 시작된 기록을 버리지 않는다. | 필수 | ✅ 구현 | [running_controller.dart] |
| RUN-05 | 러닝 진행 화면 | 거리(km, 소수 둘째 자리), 러닝 시간, 현재·평균 페이스(탭해서 전환), 심박, 케이던스(값이 없으면 "—"), 목표 진행 막대, 현재 구간과 목표 페이스를 보여준다. 워치 데이터가 8초 넘게 끊기면 지연을 알리고, 끊긴 동안 5초마다 연결을 다시 확인한다. | 필수 | ✅ 구현 | [running_tab.dart] |
| RUN-06 | 일시정지·재개·종료 | 달리는 중에는 [일시정지], 일시정지 중에는 [이어서 달리기]·[종료]가 있다. 종료는 일시정지 상태에서만 할 수 있고 "저장하고 종료"만 있다(기록 버리기 없음). 워치 응답을 기다리는 동안 버튼을 막고, 실패하면 [종료 요청 다시 보내기]를 준다. 종료를 기다리는 동안 사진 꾸미기를 먼저 할 수 있다. | 필수 | ✅ 구현 | [running_tab.dart] |
| RUN-07 | 러닝 중 이탈 방지 | 뒤로 가기를 누르면 준비 중에는 "시작 준비를 취소할까요?", 달리는 중에는 "일시정지 후 종료해 주세요" 안내만 띄운다. 탭·설정·기록·테스트 화면으로 가지 못하게 막는다. | 필수 | ✅ 구현 | [running_tab.dart], [app.dart] |
| RUN-08 | 폰 이벤트 기록 | 처방 구간 전환(SEGMENT_START/END, 활동 시간 기준, 측정 시각 사용), 목표 시간 전 종료(USER_END_EARLY, 1회), 러닝 중 앱 전환(APP_BACKGROUND/FOREGROUND)을 기록했다가 업로드할 때 보낸다. **빠진 것:** 구간 건너뛰기(USER_SKIP_SEGMENT)는 서버 타입만 있고 앱 기능이 없다. | 필수 | 🟡 부분 | [running_controller.dart] |
| RUN-09 | 앱 재시작 시 복원 | 가장 최근 세션 문서를 복원한다. 러닝이 진행 중이었으면 "워치 상태를 다시 확인하고 있어요"와 함께 러닝 화면을 한 번 자동으로 열고, 종료된 러닝이면 결과 확정과 업로드를 이어간다. **빠진 것:** 음성 안내 서비스를 다시 시작하지 않는다. 중단된 기록을 재개할지 종료할지 고르는 화면이 없다. | 필수 | 🟡 부분 | [running_controller.dart] |
| RUN-10 | 진행 알림 | 러닝 중 상단 알림에 상태·경과 시간과 "거리 · 심박", [음성 안내 종료]를 보여준다. 갱신은 1초에 한 번으로 제한하고, Android 16 이상에서는 실시간 알림으로 승격한다. | 권장 | ✅ 구현 | [RunningAudioService.kt] |
| RUN-11 | 휴대폰 단독 러닝 | 워치 없이 휴대폰 GPS로 측정한다. 지금은 워치가 필수이고, 휴대폰은 위치를 수집하지 않는다. | 선택 | 📝 계획 | [10 클라이언트 경계] |

### 3.8 WATCH 러닝 측정(워치)

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| WATCH-01 | 휴대폰 주도 시작 | 워치에서 직접 시작하지 않는다. 휴대폰의 prepare를 받으면 화면을 켜고 잠금 화면 위에 앱을 띄운 뒤, 권한을 확인하고 측정을 준비한다. 휴대폰 앱이 반드시 있어야 한다(standalone=false). 대기 화면에는 "휴대폰에서 러닝 시작을 눌러 주세요"를 띄운다. | 필수 | ✅ 구현 | [watch MainActivity.kt], [watch WearDataLayerListenerService.kt] |
| WATCH-02 | 권한 | 필수 권한은 신체 활동(ACTIVITY_RECOGNITION)이다. 거부하면 휴대폰에 "신체 활동 권한이 필요해요."를 보내고 멈춘다. 선택 권한은 심박(API 36 미만 BODY_SENSORS, 이상 READ_HEART_RATE), 정밀 위치, 알림이며, 거부하면 해당 데이터만 빼고 진행한다. **빠진 것:** 대략적 위치만 허용하면 위치를 수집하지 않는다. "다시 묻지 않음"으로 거부했을 때 설정으로 안내하지 않는다. | 필수 | 🟡 부분 | [watch MainActivity.kt] |
| WATCH-03 | 측정 준비 | 다른 앱(예: Samsung Health)이 운동 중이면 "러닝 시작 불가"를 안내하고, 러닝을 지원하지 않는 기기면 미지원으로 처리한다. 자동 일시정지는 끄고, GPS는 정밀 위치 권한이 있을 때만 켠다. 위치·심박을 예열한 뒤 `prepared`를 보낸다. 준비 후 30초 안에 시작 예약이 없으면 자동 취소한다. Health Services 호출은 15초가 한도다. **빠진 것:** GPS 위치 잠금을 기다리지 않는다. | 필수 | 🟡 부분 | [ExerciseSessionService.kt] |
| WATCH-04 | 시작 예약 | 시작 시각이 현재+0.5~10초일 때만 받는다. 같은 시각으로 다시 예약하면 멱등이고, 다른 시각이면 거부한다. 3·2·1 → "출발!" → 측정 시작 순이다. | 필수 | ✅ 구현 | [RunStartGate.kt] |
| WATCH-05 | 측정 항목 | Health Services 러닝 운동으로 누적 거리(DISTANCE_TOTAL), 순간·평균 페이스와 속도, 케이던스, 위치(권한 있을 때), 심박·평균 심박(권한 있을 때)을 잰다. 센서 샘플마다 측정 시각(epoch ms)을 남긴다. 첫 ACTIVE 전 데이터는 버린다. 고도·칼로리·누적 걸음 수는 수집하지 않는다. | 필수 | ✅ 구현 | [ExerciseSessionService.kt], [RawObservationBuilder.kt] |
| WATCH-06 | 활동 시간 | Health Services 활동 시간 체크포인트를 기준으로 한다. 일시정지·종료 중에는 벽시계 시간을 더하지 않는다. | 필수 | ✅ 구현 | [ActiveRunDuration.kt] |
| WATCH-07 | 움직임 판정 | 속도 0.45m/s 이상 또는 케이던스 30spm 이상이 1초 이어지면 이동, 속도 0.20m/s 이하이면서 케이던스 5 이하가 2초 이어지면 정지로 본다. 캐릭터 애니메이션과 경로 표시에 쓴다. | 선택 | ✅ 구현 | [MovementDetector.kt] |
| WATCH-08 | 비정상 속도 자동 일시정지 | 속도 7.0m/s(25.2km/h) 초과가 관측 간격 2초 이하로 5초 이상 이어지면 한 번 일시정지한다. **빠진 것:** 기록상 사용자가 누른 일시정지와 구분되지 않는다. | 권장 | 🟡 부분 | [RunningSpeedGuard.kt] |
| WATCH-09 | 목표 시간 자동 종료 | 제한 시간(limitSeconds)이 있으면 활동 시간이 그 값에 도달할 때 자동으로 끝낸다. 0이면 제한이 없다. | 필수 | ✅ 구현 | [RunTimeLimit.kt] |
| WATCH-10 | 러닝 중 화면·조작 | 페이지 4개(캐릭터·심박·거리·페이스)를 달리는 중 3초마다 자동으로 넘기고, 탭하면 다음 페이지로 간다. [일시정지]·[다시 시작] 버튼이 있다. 하드웨어 키는 짧게 누르면 일시정지·재개, 1.2초 길게 누르면 종료(진동)다. 종료 중에는 입력을 막는다. **빠진 것:** 터치로 종료하는 버튼이 없고, 러닝 시간을 표시하지 않는다. | 필수 | 🟡 부분 | [PaceOnWearScreen.kt], [HardwareRunControls.kt] |
| WATCH-11 | 결과 화면 | 종료 뒤 평균 페이스, 거리, 평균 속도, 평균 심박을 보여준다. **빠진 것:** 결과 화면을 닫는 수단이 없어 다음 준비 전까지 그대로 남는다. | 권장 | 🟡 부분 | [PaceOnWearScreen.kt] |
| WATCH-12 | 비정상 종료 복원 | 서비스가 다시 시작되면 세션·순번·제한 시간을 복원하고, 운동이 남아 있으면 측정을 이어간다. 운동이 사라졌으면 휴대폰에 `recovered_ended`를 보내 마지막 샘플로 기록을 마감한다. **빠진 것:** 준비·카운트다운 중에 종료되면 복원하지 않는다. 순번을 비동기로 저장해서 비정상 종료 직후 같은 번호를 다시 쓸 위험이 있다(B-06). | 필수 | 🟡 부분 | [ExerciseSessionService.kt] |
| WATCH-13 | 오류 표시 | 오류와 미지원 원인을 워치 화면에 보여준다. **현재:** 오류·미지원이 "러닝 준비" 화면으로 보이고, 연결 끊김 화면은 만들어져 있지만 쓰이지 않는다. | 권장 | 🟡 부분 | [PaceOnWearScreen.kt] |

### 3.9 SYNC 워치↔휴대폰 동기화

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| SYNC-01 | 명령 전달 | 휴대폰에서 워치로 Message를 보낸다: `prepare`(protocolVersion 2), `start`(startAtEpochMs, limitSeconds), `cancel-start`(DataItem도 함께), `pause`, `resume`, `end`. 워치는 저장된 세션 ID와 같을 때만 처리하고, 프로토콜 버전이 다르면 응답하지 않는다. **빠진 것:** 명령별 확인 응답(commandId)이 없어 상태 문자열로 간접 확인한다. pause·resume·end는 연결이 끊긴 순간에 보내면 유실된다. | 필수 | 🟡 부분 | [mobile MainActivity.kt], [watch WearDataLayerListenerService.kt] |
| SYNC-02 | 상태 보고 | 워치는 휴대폰에 `state`를 보낸다: preparing, prepared, scheduled:<ms>, countdown:N, running, pausing, paused, resuming, ending, ended, cancelled, error:<문구>, recovered_ended. Message와 세션별 최신 DataItem을 함께 쓴다. | 필수 | ✅ 구현 | [WearDataLayerClient.kt] |
| SYNC-03 | 측정값 전송 | Health Services 업데이트 1건을 패킷 1건(순번 1부터)으로 만든다. Message(연결된 모든 기기)와 DataItem `persist/{세션}/{순번}`(긴급)으로 동시에 보낸다. | 필수 | ✅ 구현 | [WearDataLayerClient.kt] |
| SYNC-04 | 휴대폰 영구 저장 | 휴대폰은 Room에 (세션, 순번) 기준으로 한 번만 저장하고, 저장이 끝나면 DataItem을 지운다(삭제가 사실상 수신 확인이다). 필수 필드가 빠진 패킷은 버린다. 음성 안내에는 실시간 Message만 쓴다. | 필수 | ✅ 구현 | [mobile WearDataLayerListenerService.kt], [WearRunRepository.kt] |
| SYNC-05 | 연결 끊김 대비 | 연결이 끊긴 동안 쌓인 DataItem은 다시 연결되면 전달된다. 워치는 휴대폰이 저장하기 전까지 DataItem을 지우지 않는다. | 필수 | ✅ 구현 | [WearDataLayerClient.kt] |
| SYNC-06 | 원시 관측 형식 | 패킷의 `raw`(`paceon.watch.observation.v1`)에는 Health Services 상태, 센서별 샘플(값·부팅 기준 시각·epoch), 누적 거리 구간, 활동 시간 체크포인트, 위치(위경도·정확도·이동 여부·끊김 표시), 위치 수집 조건(권한·위치 설정)이 들어 있다. 서버 업로드와 분석은 이 값을 원천으로 쓴다. | 필수 | ✅ 구현 | [RawObservationBuilder.kt] |

### 3.10 UPLD 러닝 데이터 업로드·수신

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| UPLD-01 | 업로드 시점과 대상 | 러닝이 끝나 최종 기록이 확정된 뒤 한꺼번에 올린다(러닝 중 실시간 업로드는 없다). 올리는 계기: 종료 직후, 앱이 전경으로 올 때, 앱 시작, RPE 입력, 리포트 대기 중 10초마다, 수동 재시도. 대상은 테스트·처방 러닝이며 현재 동의와 그 세션의 동의가 모두 있어야 한다. **빠진 것:** 백그라운드 작업 예약과 재시도 간격 조절이 없어서, 앱이 꺼져 있으면 전송하지 않는다. | 필수 | 🟡 부분 | [running_uploader.dart] |
| UPLD-02 | 러닝 세션 등록 | `POST /api/runs` {run_id(앱이 만든 UUID), run_type, prescription_id}. DAILY는 본인 처방이 필수이고 처방 1개에 러닝 1개만 연결된다(409). 테스트는 처방을 붙일 수 없고 선행 회차가 필요하다. run_id가 이미 있으면 409인데, 앱은 전송 상태 조회로 본인 세션인지 확인하고 이어간다. | 필수 | ✅ 구현 | [RunService], [openapi_running_api.dart] |
| UPLD-03 | 원문 배치 업로드 | 30패킷씩 `PUT /api/runs/{run_id}/batches/{batch_id}`로 보낸다(`RUN_METRICS_BATCH` v2, 샘플 1~60개, 순번 연속). batch_id는 세션과 순번 범위로 정해져서 재시도해도 같다. 서버는 원문 SHA-256을 비교해, 같은 본문이면 200(중복), 다른 본문이면 409 `BATCH_CONFLICT`, 같은 순번에 다른 샘플이면 409 `SAMPLE_CONFLICT`를 준다. 본문은 gzip으로 저장한다. 앱은 응답이 `durablyStored=true`인 배치만 전송 완료로 본다. | 필수 | ✅ 구현 | [RunBatchService], [RunBatchParser], [running_uploader.dart] |
| UPLD-04 | 종료 선언 | `PUT /api/runs/{run_id}/stream-end` {totalSampleCount 1 이상, lastSequence}. 첫 선언은 202, 같은 선언을 반복하면 200, 다른 값이면 409다(선언은 바꿀 수 없음). 모든 순번이 도착하면 세션을 ENDED로 바꾸고 `run.ended`를 발행한다. 종료 시각은 마지막 샘플의 측정 시각이다. | 필수 | ✅ 구현 | [RunStreamEndService], [RunCompletionService] |
| UPLD-05 | 전송 완결성 확인 | `GET /api/runs/{run_id}/transfer-status`는 RECEIVING / WAITING_FOR_SAMPLES / COMPLETE와 누락 구간을 준다. 앱은 누락 구간과 겹치는 배치를 다시 보내고 두 번 더 확인한다. 완결되지 않으면 RPE·리포트 단계로 넘어가지 않는다. | 필수 | ✅ 구현 | [RunTransferStatusService], [running_uploader.dart] |
| UPLD-06 | 폰 이벤트 전송 | `POST /api/runs/{run_id}/events`(Idempotency-Key, Redis 24시간). 같은 (시각, 타입, 구간) 이벤트는 오류 없이 건너뛴다. 이벤트는 DB에만 저장하고 워커가 직접 읽는다. | 필수 | ✅ 구현 | [RunPhoneEventService] |
| UPLD-07 | 원문 이벤트 릴레이 | 배치를 커밋한 뒤 `run.raw`를 발행한다. 실패한 청크는 1분마다 다시 보낸다(10초 유예, 100건씩, 인스턴스 하나만 실행). | 필수 | ✅ 구현 | [KafkaRunRawPublisher], [RunRawRelayRecoveryTask] |
| UPLD-08 | 종료 이벤트 복구 | ENDED인데 결과가 없는 세션(종료 후 24시간 이내)에 1분마다 `run.ended`를 다시 보낸다. | 필수 | ✅ 구현 | [RunEndedRecoveryTask] |
| UPLD-09 | 미종료 세션 타임아웃 | 마지막 새 데이터 후 10분 동안 종료 선언이 없으면 timeout으로 종료한다. 코드에는 없다. 종료 선언이 오지 않은 세션은 분석되지 않는다. | 필수 | 📝 계획 | [ingestion-contract] |
| UPLD-10 | 지난 세션 재전송 | 앱이 전경으로 올 때 아직 못 보낸 종료 세션을 차례로 다시 보낸다. **빠진 것:** 기기 기록이 계정별로 나뉘지 않아서, 다른 계정으로 로그인하면 이전 계정의 기록이 새 계정으로 올라갈 수 있다(B-03). | 필수 | 🟡 부분 | [running_controller.dart] |
| UPLD-11 | 휴대폰 원본 정리 | 서버 영구 저장 확인, 마무리 완료, 경로 산출물 확정, 순번 일치를 모두 만족하면 휴대폰의 센서 원본을 지우고 최종 요약만 남긴다(단일 트랜잭션). 정리 뒤 늦게 온 패킷은 보존하고 표시해 둔다. | 권장 | ✅ 구현 | [RunRawCleanupPolicy.kt], [WearRunRepository.kt] |

### 3.11 ANLY 사후 분석(리포트 워커·러닝 모델)

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| ANLY-01 | 분석 계기 | 리포트 워커가 5초마다 DB를 조회해, 종료·수신이 끝난 세션이 있는 활성·동의 사용자를 한 번에 최대 20명 처리한다. 입력 지문(fingerprint)이 같으면 건너뛴다. 늦은 RPE·배치·처방 등록·프로필 변경·모델 버전 변경은 모두 **사용자 전체 이력 재계산**으로 반영한다(Kafka 이벤트는 쓰지 않음). | 필수 | ✅ 구현 | [ServicePipeline], [ServiceWorkerConfiguration] |
| ANLY-02 | 입력 수집·검증 | 프로필, 처방 컨텍스트, 종료 세션(사용자당 최대 250회), 원문 청크(해시·순번 연속·식별자 검증, 러닝당 10,000개 이하), 폰 이벤트를 모은다. 빠진 것이 있으면 대기 사유(WAITING_RAW_CHUNKS 등)를 남기고 다음 주기에 다시 본다. **빠진 것:** 사용자 시간대(항상 UTC+9)와 노력 구간 시작(항상 0)을 넘겨줄 경로가 없다. | 필수 | 🟡 부분 | [ServiceInputs] |
| ANLY-03 | 모델 호출 | model-service `POST /internal/v3/service-analysis`(연결 3초·응답 30초, 32MB 이하, Bearer 토큰, 요청 해시 검증). 호출 전에 `model-info`로 버전을 확인하고, 응답 계약(필드·상태 값·소유자·존 5개 등)을 검증한다. | 필수 | ✅ 구현 | [ServiceModelClient], [ServiceStateContract] |
| ANLY-04 | 데이터 품질 필터 | 심박은 40 초과 220 미만, 초당 변화 15bpm 이하이고 유효율·커버리지가 각각 80% 이상이면 OK다. GPS는 8m/s를 넘는 증분을 빼고(뺀 비율 5% 이상이면 low), 0.3m/s 미만이 10초 이상이면 자동 일시정지로 본다. 1분 스플릿, 1km 스플릿, steady 구간을 계산한다. 결과 그래프 전용으로 5초 간격 페이스(점 앞뒤 20초 거리)·심박(직전 5초 평균) 시계열 `chart_series`도 낸다. 판정·AI 코멘트 입력에는 쓰지 않는다. | 필수 | ✅ 구현 | [quality.py] |
| ANLY-05 | 결과 저장 | 한 트랜잭션에서 run_results, 세션 상태(COMPLETED/PROCESSING/FAILED), runner_state_current, 주간 랭킹 스냅샷, 체크포인트, 리포트 outbox를 쓴다. 사용자 단위로 잠그고, 분석 중에 입력이 바뀌면 롤백한 뒤 다시 한다. | 필수 | ✅ 구현 | [ServicePipeline] |
| ANLY-06 | 분석 완료 이벤트 | `run.report.ready` {run_id, run_session_id, user_id, processed_at, report_status=READY}를 발행한다. event_id는 payload로 정해지고, 전송에 실패하면 같은 ID로 다시 보낸다(최소 1회 전달). | 필수 | ✅ 구현 | [ReportOutbox] |
| ANLY-07 | 결정성과 버전 | 같은 입력이면 같은 결과가 나온다(처리 시각은 밖에서 고정해 넣음). 모델 버전 `algo_version`(현재 2026.09.25-2)과 정책값 해시 `config_hash`를 결과에 남긴다. | 필수 | ✅ 구현 | [versioning.py] |
| ANLY-08 | 분석 실패 처리 | 계약 위반·모델 오류는 롤백하고 다음 주기에 다시 시도한다. **빠진 것:** 재시도 상한과 격리(DLQ)가 없어 같은 오류를 계속 반복한다. 초기화 전에 러닝 하나가 대기 상태가 되면 이후 회차가 모두 대기(`WAITING_PRIOR_RUN`)에 걸릴 수 있다(B-04). | 필수 | 🟡 부분 | [ServicePipeline], [service_analysis.py] |

### 3.12 RPT 결과·리포트·RPE

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| RPT-01 | 러닝 종료 화면 | "러닝을 마쳤어요", 요약 카드(분석 전에는 워치 값, 분석 후에는 서버 값: 거리·활동 시간·평균 페이스·평균 심박), 보상 카드, 새 뱃지, AI 해설, RPE 입력 상태, [사진으로 오늘의 러닝 남기기], [마무리하고 새 러닝 준비]를 보여준다. | 필수 | ✅ 구현 | [run_completion_screen.dart] |
| RPT-02 | RPE 입력 | 종료 화면이 뜨면 입력 시트를 자동으로 연다. CR10 0~10 숫자 11개가 있고 누르면 바로 저장된다. [응답 없이 계속하기]로 넘어갈 수 있고 나중에 입력해도 된다. 숫자 응답은 한 번만 받으며 바꿀 수 없다(서버도 다른 값이면 409). `PUT /api/runs/{id}/rpe`는 결과가 이미 있으면 재처리를 요청한다. 과거 기록에서는 입력할 수 없다. | 필수 | ✅ 구현 | [rpe_card.dart], [RunRpeService] |
| RPT-03 | 리포트 조회 | `GET /api/runs/{id}/report`는 PENDING(러닝 중) / PROCESSING / READY / FAILED를 준다. READY면 거리·경과 시간·활동 시간·평균 페이스·평균 심박·report_json을, FAILED면 고정 오류 문구를 준다. 앱은 PROCESSING 동안 전경에서 10초마다 다시 묻고, 이미 받은 READY 결과는 덮어쓰지 않는다. | 필수 | ✅ 구현 | [RunReportService], [openapi_running_api.dart] |
| RPT-04 | 리포트 화면 | 판정(계획대로/대체로/벗어남/미완료, 사유·태그), 오늘의 컨디션, 예상 기록 변화(5km·10km), 계획 대비 실제(구간별 목표·실제 페이스·허용 범위), 페이스·심박 그래프, 다음 러닝 안내, 데이터 안내를 보여준다. 판정 점수는 보여주지 않는다. 그래프는 서버 5초 시계열(`chart_series`)이 있으면 점 없는 곡선으로, 없는 예전 리포트는 1분 스플릿을 점·직선으로 그린다. 두 패널이 시간축을 공유하고, 가로 눈금선마다 값 라벨(페이스 6′00″·심박 150 등)을 붙이며, 빈 구간은 잇지 않고 일시정지를 표시한다. 그래프를 누르거나 좌우로 밀면 가장 가까운 점에 두 패널을 관통하는 세로선을 긋고 위쪽 표시줄에 시각·페이스·심박을 보여준다. 그래프는 요약 카드 바로 아래에 있어 종료 직후·테스트 종료 화면에도 보이고(분석 전에는 기기에서 접은 1분 잠정값), 나머지 내용은 러닝 상세 화면(기록)에만 있다. | 필수 | ✅ 구현 | [run_analysis_content.dart], [run_report_charts.dart] |
| RPT-05 | 계획 이행 판정(모델) | 페이스와 완료율만 본다(심박 제외). 허용폭: WU·CD −3%/+15%·완료율 0.80, E −3%/+10%·0.90, M·T ±4%·0.90, I ±5%·0.90, 회복 조깅은 판정하지 않음. 세션 점수 = 본세트 70% + WU·CD 30%. 라벨: 본세트 완료율 0.60 미만이면 미완료, 85점 이상(완료율 0.90 이상)이면 계획대로, 70점 이상이면 대체로, 나머지는 벗어남. 폰 이벤트가 있으면 판정 신뢰도 high, 없으면 medium이다. | 필수 | ✅ 구현 | [compliance.py] |
| RPT-06 | 컨디션(모델) | 구간마다 첫 90초를 빼고 60샘플 이상일 때 실제 심박 / 기대 심박의 중앙값을 낸다. 편차 −3% 이하 낮음, 2% 이하 평소, 5% 이하 조금 높음, 그보다 크거나 디커플링이 5%를 넘으면 높음이다. 높음이면 VDOT 갱신에서 뺀다. 심박이 없으면 산출하지 않고 사유를 남긴다. | 권장 | ✅ 구현 | [condition.py] |
| RPT-07 | 분석 상태 안내 | 기기 보관 / 서버 연결 대기 / 원본 전송 중 / 분석 중 / 실패(다시 확인)를 보여준다. 30초가 지나면 "분석이 평소보다 오래 걸리고 있어요"로 바꾼다. | 권장 | ✅ 구현 | [run_analysis_panel.dart] |
| RPT-08 | 보상(XP) 표시 | "캐릭터 성장" 카드에 XP 반영 상태와 "1m당 1XP, 1km 이상" 규칙을 보여준다. **현재:** 반영 상태가 항상 대기(`reward_status` 고정값)이고 서버에 XP 기능이 없다(CHAR-02). | 권장 | 🔌 미연결 | [openapi_running_api.dart], [run_summary_card.dart] |
| RPT-09 | 마무리와 다음 준비 | RPE 응답과 사진 저장을 모두 마치면(또는 [마무리] 버튼을 누르면) 기록을 보관하고 새 러닝 준비 상태로 돌아간다. 새 러닝을 준비할 때 목표는 비운다. | 필수 | ✅ 구현 | [running_controller.dart] |

### 3.13 AIC AI 해설·다음 세션 제안

러닝마다 LLM이 리포트를 사람이 읽는 문장으로 풀어준다. 존과 시간은 서버 규칙이 정하고, LLM은 문장만 쓴다.

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| AIC-01 | 해설 생성 계기 | `run.report.ready`를 받아(그룹 `paceon-ai-comment`) 러닝마다 한 번 만든다. `AI_COMMENT_ENABLED`(기본 false)가 켜져 있고 GMS 키가 있어야 동작한다. 같은 리포트(processed_at 동일)의 READY 해설은 다시 만들지 않고, 재처리로 리포트가 바뀌면 다시 만든다. | 권장 | ✅ 구현 | [AiCommentListener], [AiCommentService] |
| AIC-02 | 입력 조립 | 서버가 계산한 값만 넘긴다. 러닝 종류·날짜·누적 횟수·직전 러닝 후 일수, 오늘 요약, 계획 대비 실제(목표 러닝일 때), 1분 스플릿, 전·후반 페이스, 일시정지, 평소 대비(최근 DAILY 5건의 중앙값, 3건 이상일 때), 추세(3회 이상), 다음 세션, 주의(거리 신뢰도 낮음 등)를 넣는다. 근거가 없는 블록은 키째 뺀다. 사용자 ID·닉네임·신체정보는 넣지 않는다. | 권장 | ✅ 구현 | [CommentInputBuilder] |
| AIC-03 | LLM 호출 | GMS를 거쳐 OpenAI Chat Completions 형식으로 호출한다. 기본 모델은 gpt-5.4-mini(환경변수로 교체), 출력은 JSON Schema strict, 프롬프트는 v0.1, 연결·응답 한도는 각 30초다. | 권장 | ✅ 구현 | [GmsClient], [system_v0.1.txt] |
| AIC-04 | 출력 형식 | 제목 1문장(40자 이내), 섹션 today·character·vs_usual·trend(입력에 없는 섹션은 스키마에서 뺌), 제안 근거·행동으로 구성한다. 전체 600~900자, "~해요"체. | 권장 | ✅ 구현 | [system_v0.1.txt] |
| AIC-05 | 응답 검증·재시도 | 입력에 없는 숫자, 필드명·존 코드 노출, 없는 블록 서술, 제안 분(分) 불일치, 섹션 안 줄바꿈을 걸러낸다. 위반이 있으면 위반 목록을 붙여 한 번 더 요청하고, 그래도 실패하면 제안을 뺀 해설만 채택하거나 FAILED로 둔다. 리포트 버전당 시도는 3회(LLM 호출 최대 6회)다. 의학적 조언·과장·분량은 프롬프트로만 통제한다. | 권장 | ✅ 구현 | [CommentResponseValidator], [CommentGenerator] |
| AIC-06 | 해설 조회·표시 | `GET /api/runs/{id}/comment`는 PENDING/READY/FAILED를 준다. 앱은 리포트가 READY가 된 뒤 조회하고, PENDING이면 10초 간격으로 최대 6회 다시 묻는다(백그라운드에서는 멈춤). READY면 제목과 서버가 준 섹션만 그리고, FAILED면 카드를 숨긴다. **빠진 것:** 없는 러닝이나 남의 러닝을 조회하면 404 대신 500이 난다(B-01). | 권장 | 🟡 부분 | [AiCommentReadService], [run_ai_comment_card.dart] |
| AIC-07 | 다음 세션 규칙 | 재테스트 시점이면 제안하지 않는다. 기본값은 beginner면 Z2, 그 외에는 Z3(Z3로 25분이 안 되면 Z2)다. 시간 = min(편한 최장 거리, 최대 세션 거리) × 존 페이스이며 5분 단위, 20~60분(값이 없으면 30분)이다. 48시간 안 고강도·감쇠·주간 급증·신뢰도 low면 Z2로 낮추고 30분(감쇠는 25분)까지로 제한한다. | 권장 | ✅ 구현 | [CommentInputBuilder] |
| AIC-08 | 다음 세션 제안 조회·적용 | `GET /api/suggestions/next`는 제안을 주되, 7일이 지났거나 재테스트 시점이면 null이다. 앱은 목표 시트에서 "근거 + 행동"과 "존 이름 · N분"을 보여주고, [이대로 설정]을 누르면 선택값만 바꾼다(저장은 사용자가 한다). | 권장 | ✅ 구현 | [AiCommentReadService], [running_goal_sheet.dart] |

### 3.14 HIST 기록·주간 추이

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| HIST-01 | 기록 목록 API | `GET /api/runs`: cursor 방식, size 1~50(기본 20), run_type 필터, 시작 시각 최신순. 종료 이후 상태(ENDED/PROCESSING/COMPLETED/FAILED)를 모두 포함하고, READY가 아니면 지표를 null로 준다. | 필수 | ✅ 구현 | [RunListService] |
| HIST-02 | 기록 목록 화면 | 마이 > 러닝 기록에서 서버 기록(50건씩 최대 3페이지), 기기 기록, 가져온 기록을 합쳐 최신순으로 보여준다. 출처 필터(전체/PaceOn/Samsung Health/Health Connect), 월별 구분, 빈 상태, 부분 실패 안내와 재시도가 있다. **빠진 것:** 150건을 넘으면 더 불러오지 못한다(무한 스크롤 없음). 러닝 준비 화면의 [이전에 저장한 러닝 보기]는 서버 기록을 빼고 보여준다. | 권장 | 🟡 부분 | [run_history_repository.dart], [run_history_list_screen.dart] |
| HIST-03 | 기록 상세 | 요약, 보상, 새 뱃지, 분석 리포트(RPT-04), 경로 지도, 저장된 RPE(입력 불가)를 보여준다. 현재 러닝 상태를 덮어쓰지 않도록 별도 화면 상태를 쓴다. 가져온 기록은 날짜·거리·시간·평균 심박과 "분석·랭킹에 반영하지 않아요" 안내만 보여준다. | 권장 | ✅ 구현 | [run_history_detail_screen.dart], [imported_run_detail_screen.dart] |
| HIST-04 | 주간 추이 API | `GET /api/reports/weekly`: weeks 1~12(기본 8), Asia/Seoul 월~일 기준으로 완료 러닝(테스트 포함)의 횟수·거리·시간·평균 페이스(총 시간 / 총 거리)를 준다. 러닝이 없는 주도 0으로 채운다. | 권장 | ✅ 구현 | [WeeklyReportService] |
| HIST-05 | 주간 추이 화면 | 여러 주의 거리·횟수·평균 페이스를 비교하는 화면을 둔다. **현재:** 홈에 이번 주 요약만 있다. | 권장 | 🟡 부분 | [home_screen.dart] |
| HIST-06 | 상세 주간 추세 지표 | 존별 시간 비율, 계획 이행률, 주말 VDOT, 쉬운 심박에서의 페이스 등이다. 모델 함수는 있지만 호출하는 곳이 없다. | 선택 | 🔌 미연결 | [02 러닝모델] |
| HIST-07 | 기록 삭제 | 사용자가 러닝 기록을 지우면 파생 데이터를 다시 계산한다. | 선택 | 📝 계획 | [05 빅데이터] |

### 3.15 RANK 주간 랭킹

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| RANK-01 | 랭킹 조회 | `GET /api/rankings/weekly/current?metric=DISTANCE\|PACE&tier=1~5`. 기본은 내 티어의 거리 기준이며, 같은 주·같은 티어 사용자끼리 비교한다. 응답에는 주 시작·끝, 기준, 선택 티어, 내 티어, 상위(100위 이내, 공동 100위는 모두), 내 순위, 내 앞뒤 2명이 들어간다. 공개 항목은 순위·닉네임·티어·주간 거리·최고 1km 페이스이고 user_id는 공개하지 않는다. | 권장 | ✅ 구현 | [WeeklyRankingService], [RankingRepository] |
| RANK-02 | 순위 규칙 | 공동 등수(1·2·2·4)를 쓴다. 거리는 내림차순이고 동점이면 그 주 마지막 러닝을 먼저 마친 사람이 앞선다. 페이스는 오름차순이고 동점이면 그 기록을 먼저 낸 사람이 앞선다. 그다음은 user_id 순이다. 페이스 기준은 기록이 있는 사람만 나온다. | 권장 | ✅ 구현 | [RankingRepository] |
| RANK-03 | 집계 대상 | 주는 Asia/Seoul 월요일 00:00부터 7일이며 종료 시각으로 귀속한다. DAILY·COMPLETED·결과가 있는 러닝의 거리 합(반올림한 정수 m)과 최고 1km 페이스(최솟값)를 쓰고, 분석 결과를 저장할 때마다 다시 집계한다. **빠진 것:** 모델이 산출한 적격성(1km 미만·수동 거리·GPS 저품질 제외)을 쓰지 않는다. 거리 기준에 0m 행이 들어가고, 탈퇴(비활성) 사용자를 거르지 않는다. | 권장 | 🟡 부분 | [RankingSnapshotService], [ranking_inputs.py] |
| RANK-04 | 주간 마감·티어 전환 | 1분 주기 작업이 지난 주를 오래된 주부터 한 주씩, 한 트랜잭션으로 마감한다. 다음 티어 = max(min(5, ⌊거리 m / 10,000⌋ + 1), 현재 티어 − 1)이므로 승급은 여러 단계, 강등은 한 단계씩이다. 마감 뒤 새 주를 0m·기록 없음으로 시작하고, 주간 뱃지(BADGE-03)를 함께 준다. | 권장 | ✅ 구현 | [RankingWeekCloseService] |
| RANK-05 | 첫 참가와 준비 상태 | 첫 DAILY 러닝이 완료되면 티어 1로 참가한다. 그 전에는 503 `RANKING_NOT_READY`이고 앱은 "랭킹을 준비하고 있어요"를 보여준다. 조회하는 주는 내 스냅샷의 주라서, 월요일 마감 전에는 지난주가 보일 수 있다. | 권장 | ✅ 구현 | [WeeklyRankingService], [ranking_screen.dart] |
| RANK-06 | 랭킹 화면 | 기준 칩(누적 거리/최고 1km 페이스), 티어 T1~T5 선택, 주간 날짜, 내 순위 카드(다른 티어를 볼 때 안내 포함), TOP 100(1~3위 강조, "나" 표시), 100위 밖이면 내 주변 순위, 로딩·빈·준비·오류 상태, 당겨서 새로고침이 있다. | 권장 | ✅ 구현 | [ranking_screen.dart] |
| RANK-07 | 추가 공개 항목·계정 제재 | 캐릭터 레벨과 동점 기록 시각을 공개하고, 정지 계정은 닉네임을 가린다. | 선택 | 📝 계획 | [ranking-contract] |

### 3.16 BADGE 뱃지

**뱃지 카탈로그(6개 카테고리, 25종)** — [badge-catalog-seed.sql], [BadgeEvaluator]

| 카테고리 | 코드 | 이름 | 획득 조건(코드 기준) | 지급 주체 |
|---|---|---|---|---|
| 온보딩 | `FIRST_RUN` | 첫 유효 러닝 | 완료 러닝 1회(테스트 포함) | API |
| 온보딩 | `ONBOARDING_COMPLETE` | 러너 상태 초기화 완료 | 러너 상태가 저장되어 있음 | API |
| 온보딩 | `FIRST_RECOMMENDED_RUN` | 첫 처방 러닝 완료 | 처방에 연결된 DAILY 1회 | API |
| 누적 거리 | `DISTANCE_10` · `_50` · `_100` · `_300` · `_500` · `_1000` | 누적 N km | 완료 러닝 거리 합(m 내림, 테스트 포함) | API |
| 단일 거리 | `LONG_RUN_5K` · `_10K` · `_HALF` | 한 번에 5km · 10km / 하프 완주 | 1회 최장 거리 5,000 · 10,000 · 21,100m | API |
| 습관 | `STREAK_3DAY` · `STREAK_7DAY` | 3일 · 7일의 러닝 기록 | DAILY 종료일(KST) 기준 최장 연속 일수 | API |
| 습관 | `HABIT_4WEEK` | 4주 러닝 습관 | 주 2회 이상 DAILY를 4주 연속 | API |
| 시간대 | `EARLY_BIRD` | 아침 러너 | 05~07시에 시작한 DAILY 5회 | API |
| 시간대 | `NIGHT_RUNNER` | 밤 러너 | 21~24시에 시작한 DAILY 5회 | API |
| 주간 랭킹 | `TIER_REACHED_2` ~ `_5` | 티어 N 진입 | 주간 마감에서 승급할 때 지나간 티어 전부 | 워커 |
| 주간 랭킹 | `WEEKLY_RANK_1ST_DISTANCE` · `_PACE` | 주간 거리 · 페이스 1위 | 티어 안 1위(거리는 0m 초과), TOP10도 함께 지급 | 워커 |
| 주간 랭킹 | `WEEKLY_RANK_TOP10_DISTANCE` · `_PACE` | 주간 거리 · 페이스 TOP 10 | 티어 안 10위 이내(공동 포함) | 워커 |

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| BADGE-01 | 카탈로그 관리 | 6개 카테고리 25종을 DB 시드로 관리한다(코드 기준 upsert). 조건은 criteria_type과 파라미터(JSON)로 정의한다. | 권장 | ✅ 구현 | [badge-catalog-seed.sql] |
| BADGE-02 | 러닝 기반 자동 지급 | `run.report.ready`를 받아(그룹 `paceon-badge-awarder`, `BADGE_AWARD_ENABLED`) 사용자의 전체 완료 러닝으로 아직 얻지 않은 뱃지만 평가한다. 달성하면 획득 러닝과 시각(결과 처리 시각)을 기록하며 이후 바뀌지 않는다. 미달이면 진행값만 갱신한다. 데이터가 아직 준비되지 않았으면 5초 간격으로 12회 다시 시도한 뒤 DLT로 보내고, 잘못된 이벤트는 바로 DLT로 보낸다. | 권장 | ✅ 구현 | [BadgeAwardService], [BadgeEvaluator] |
| BADGE-03 | 주간 랭킹 뱃지 | 주간 마감 때 티어 안 공동 등수로 거리·페이스 1위(1ST와 TOP10), 10위 이내(TOP10), 승급 시 TIER_REACHED를 준다(멱등). | 권장 | ✅ 구현 | [RankingWeekCloseService] |
| BADGE-04 | 뱃지 목록 | `GET /api/badges`는 전체 카탈로그와 내 진행(current_value, earned, earned_at)을 카테고리·코드순으로 준다. 앱은 마이에 "나의 뱃지 N/25"를 두고, 그리드에서 획득 뱃지는 컬러와 획득일, 미획득 뱃지는 흐리게와 조건을 보여준다. | 권장 | ✅ 구현 | [BadgeService], [badge_screen.dart] |
| BADGE-05 | 러닝별 신규 뱃지 | `GET /api/runs/{id}/badges/new`는 그 러닝으로 처음 얻은 뱃지를 준다. 앱은 리포트가 READY가 된 뒤 한 번 조회해 결과 화면에 보여준다. **빠진 것:** 평가 전인지 실패인지 구분하는 상태가 없다. 주간 뱃지는 러닝에 연결되지 않아 알려줄 경로가 없다. | 권장 | 🟡 부분 | [RunBadgeService], [run_completion_screen.dart] |
| BADGE-06 | 회수·이벤트 발행 | 부정이 확정되면 회수하고, BADGE_EARNED·BADGE_REVOKED 이벤트를 발행한다. | 선택 | 📝 계획 | [11 뱃지] |

### 3.17 CHAR 캐릭터·레벨

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| CHAR-01 | 러닝 캐릭터 | 로그인·온보딩·준비·러닝·종료 화면과 워치 캐릭터 페이지에 러닝메이트 캐릭터(모모·토키)를 보여주고, 움직일 때 달리기 애니메이션을 재생한다. 돌봄·육성 기능은 없다(펫 화면은 메뉴에서 뺐다). | 선택 | ✅ 구현 | [running_tab.dart], [PaceOnWearScreen.kt] |
| CHAR-02 | 거리 XP·캐릭터 레벨 | 유효 러닝 1m를 1XP로 쌓는다. 레벨 요구량은 1000 + 200(L−1) + 20(L−1)²이고 상한이 없으며, 결과 화면에 XP를 보여준다. 서버와 앱 모두 구현이 없다. | 권장 | 📝 계획 | [04 랭킹] |
| CHAR-03 | 캐릭터 조회 | 레벨·누적 거리·다음 레벨까지 남은 거리를 보여주는 화면과 API | 권장 | 📝 계획 | [04 랭킹] |

### 3.18 VOICE 음성 코칭·메트로놈

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| VOICE-01 | 사전 제작 음성만 재생 | 앱에 내장한 음성팩(voice_06, 1,290클립, Opus 48kbps·24kHz mono)만 재생한다. 기기에서 합성하지 않고, 재생에 실패해도 OS TTS 등 다른 목소리로 대신하지 않는다. 오프라인에서 동작한다. | 권장 | ✅ 구현 | [RunningVoicePlayer.kt], [RunningVoicePack.kt] |
| VOICE-02 | 음성팩 무결성 | 빌드할 때 팩 버전 4 · 검수 approved · 모든 클립 SHA-256 일치가 아니면 앱 빌드가 실패한다. 실행할 때는 manifest 버전과 필수 클립 8개를 확인하고, 클립을 처음 쓸 때 해시를 검사한다. 검사에 실패한 클립은 건너뛰고 기록한다. | 권장 | ✅ 구현 | [mobile build.gradle.kts], [RunningVoicePack.kt] |
| VOICE-03 | 상태 안내 | 러닝 시작(첫 ACTIVE), 사용자 일시정지, 사용자 재개, 처방 거리 첫 도달, 러닝 종료(시작 안내가 있었을 때)를 음성으로 알린다. 자동 일시정지·재개는 무음이다. 관측 시각이 현재 기준 −2초~+15초인 신선한 데이터에만 반응하고, 세션·순번 키로 중복을 막는다. | 권장 | ✅ 구현 | [RunningAudioService.kt] |
| VOICE-04 | 거리 리마인드 | 설정 간격(1·2·3·5km, 기본 1km, 끌 수 있음) 경계를 넘으면 거리 → 직전 구간 평균 페이스(3:00~12:00/km) → 경과 시간(1~600분) → 구간 평균 심박(40~220)을 200ms 간격으로 들려준다. 범위를 벗어난 항목은 빼고, 거리와 페이스가 모두 없으면 대체 문장을 쓴다. 러닝 중간에 처음 관측되면 지난 경계를 다시 알리지 않는다. | 권장 | ✅ 구현 | [DistanceReminderGate.kt], [RunningVoicePack.kt] |
| VOICE-05 | 재생 우선순위 | 종료 > 일시정지 > 목표 도달 > 재개 > 시작 > 거리 순이다. 우선순위가 같거나 낮은 새 음성은 버리고(대기열 없음), 높으면 지금 음성을 끊는다. 오디오 포커스는 다른 소리를 줄이는 일시 포커스를 쓰고, 포커스를 잃으면 바로 멈춘다. | 권장 | ✅ 구현 | [RunningVoicePlayer.kt] |
| VOICE-06 | 음성 서비스 수명 | 준비를 시작할 때 포그라운드 서비스(미디어 재생)를 띄운다. 120초 안에 러닝이 시작되지 않거나, 취소되거나, 종료 안내가 끝나거나, 알림의 [음성 안내 종료]를 누르면 끝낸다. | 권장 | ✅ 구현 | [RunningAudioService.kt] |
| VOICE-07 | 재생 기록 | 재생 결과(PLAYED/PARTIAL/SKIPPED와 사유)를 기기 DB에 남긴다. 재생 전에 먼저 기록해 두어, 프로세스가 죽어도 같은 안내를 되풀이하지 않는다. **빠진 것:** 서버로 올리지 않는다. | 선택 | 🟡 부분 | [VoicePlaybackJournal.kt] |
| VOICE-08 | 페이스 이탈 안내 | 목표보다 빠르거나 느리면 알린다. 클립은 있지만 기준값이 정해지지 않아 재생하지 않는다. | 선택 | 🔌 미연결 | [03 TTS] |
| VOICE-09 | 음성 설정 | 러닝 준비·설정 화면에서 거리 안내 간격을 바꾸고 미리 들을 수 있다. 러닝 중이거나 결과를 정리하기 전에는 바꿀 수 없고, 세션을 시작할 때 값이 고정된다. 거리 안내를 꺼도 상태 안내는 계속 나온다. | 권장 | ✅ 구현 | [running_audio_settings.dart], [settings_screen.dart] |
| VOICE-10 | 메트로놈 | 120~200BPM(5 단위, 기본 170, 기본 꺼짐)이며 러닝 중에도 바꿀 수 있다. 달리는 중 신선한 관측이 있을 때만 울리고, 10초 동안 관측이 없거나 일시정지하면 멈춘다. 음성 안내가 나오는 동안에는 소리를 끈다. | 선택 | ✅ 구현 | [RunningMetronome.kt] |

### 3.19 PHOTO 사진 꾸미기·경로 지도

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| PHOTO-01 | 러닝 사진 촬영 | 종료 화면이나 종료를 기다리는 동안 시스템 카메라로 찍는다(갤러리 선택 없음). 취소하면 원래 화면으로 돌아간다. 과거 기록에서는 쓸 수 없다. | 선택 | ✅ 구현 | [run_photo_editor.dart], [RunPhotoBridge.kt] |
| PHOTO-02 | 스티커 꾸미기 | 스티커 6종(경로·거리·시간·페이스·속도·전체 기록)을 최대 8개까지 붙인다. 크기는 0.15~4배이고 이동·회전·핀치·모서리 핸들, 접근성 동작(확대·축소·회전)을 지원한다. 수치는 워치 기록 기준으로 고정한다. 편집 중에 나가면 확인을 받는다. | 선택 | ✅ 구현 | [run_photo_editor.dart] |
| PHOTO-03 | 사진 저장 | 1080×1920(9:16) PNG를 Pictures/PaceOn 앨범에 저장한다(완료 전까지 비공개). 저장에 성공한 뒤에만 완료로 기록하고, 다시 시도해도 사진을 중복으로 만들지 않는다. 공유 기능은 없다. | 선택 | ✅ 구현 | [RunPhotoBridge.kt] |
| PHOTO-04 | 경로 지도 | 러닝 상세에서 Google Maps로 경로(출발·도착 마커, 끊긴 구간 분리, 전체 화면)를 보여준다. 지도 키가 없거나 Android가 아니면 경로 그림으로 대신한다. 표시용 필터: 정확도 50m 초과·12m/s 초과 점프 제외, 15초 공백에서 선 끊기, 최대 800점. 원본은 바꾸지 않는다. 좌표가 없으면 사유(권한·위치 꺼짐·GPS 불가 등)를 보여준다. | 권장 | ✅ 구현 | [run_route_card.dart], [running_session.dart] |

### 3.20 HLTH 외부 건강 데이터 가져오기

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| HLTH-01 | Samsung Health 가져오기 | Samsung Health Data SDK 1.1.0으로 운동 읽기 권한만 받는다. 러닝·트랙·트레드밀 기록을 기간 전체(기본)/30/90/365일로 가져온다. 모든 페이지를 읽은 뒤 권한을 다시 확인하고 기기 DB에 추가·갱신한다. 권한을 요청하기 전에 안내 시트를 보여준다. **빠진 것:** 운영 배포에는 삼성 파트너 등록이 필요하다. 원본에서 지운 기록은 반영하지 않는다. | 선택 | 🟡 부분 | [SamsungHealthBridge.kt], [samsung_health_screen.dart] |
| HLTH-02 | Health Connect 가져오기 | 운동·거리·심박 읽기 권한(30일을 넘으면 이력 권한 추가)으로 30(기본)/90/365일을 가져오며, 출처는 Samsung Health로 한정한다. 연결을 해제하면 권한을 실제로 철회한다. | 선택 | ✅ 구현 | [HealthConnectBridge.kt], [health_connect_screen.dart] |
| HLTH-03 | 가져온 기록의 사용 범위 | 기기 안에서 조회만 한다. 서버 전송·분석·랭킹·초기 테스트 완료·AI 해설에 쓰지 않고 GPS 경로도 없다. 출처별로 따로 보관하고 합치지 않는다. | 선택 | ✅ 구현 | [imported_run_detail_screen.dart] |
| HLTH-04 | 가져온 기록 삭제 | PaceOn 안의 복사본만 지운다(확인 필요). | 선택 | ✅ 구현 | [samsung_health_screen.dart] |

### 3.21 SET 설정·안내

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| SET-01 | 설정 구성 | 러닝 설정(음성 안내, 배터리 모드, 자동 일시정지, 워치 연결 확인, Samsung Health), 내 계정(내 정보, 닉네임, 계정 및 데이터, 권한 상태), 앱 안내(러닝 기준 알아보기, 개인정보 처리방침)로 나눈다. 러닝 중에는 열 수 없다. **빠진 것:** 배터리 모드·자동 일시정지·위치정보 이용 내역은 "준비 중"이다. | 필수 | 🟡 부분 | [settings_screen.dart] |
| SET-02 | 계정 및 데이터 | Google 계정 연결 상태, 동의 내역, 로그아웃(확인 없이 바로), 회원 탈퇴(확인 대화상자)를 둔다. "기기에 저장된 러닝 기록은 남을 수 있습니다"를 안내한다. | 필수 | ✅ 구현 | [settings_screen.dart] |
| SET-03 | 권한·동의 상태 | 센서 데이터 동의를 확인하고 바꿀 수 있다. 앱 동의와 기기의 위치·신체 활동 권한이 별개라는 점을 안내한다. | 필수 | ✅ 구현 | [settings_screen.dart] |
| SET-04 | 워치 연결 확인 | 연결된 워치 이름과 기기 ID, [연결 다시 확인]을 제공한다. | 필수 | ✅ 구현 | [settings_screen.dart] |
| SET-05 | 개인정보 처리방침 | 앱 안에 정적 문서(2026.09.16 시행, 14개 조)를 둔다. **빠진 것:** 내용이 실제 동작(서버 저장·Google 계정·원본 업로드)과 다르다. 로그인·온보딩에서 열 수 없고 공개 URL이 없다. | 필수 | 🟡 부분 | [privacy_policy_screen.dart] |
| SET-06 | 러닝 기준 알아보기 | 앱에 내장한 기준서(VDOT·측정·강도·처방·평가·갱신 6개 주제, 근거 19개)를 보여준다. | 선택 | ✅ 구현 | [running_basis_screen.dart] |
| SET-07 | 위치정보 이용 내역 | 사용자가 위치정보 이용 내역을 확인하는 화면이나 절차를 둔다. | 필수 | 📝 계획 | [01 통합기획서] |
| SET-08 | 사용자 설정 서버 저장 | 음성·배터리·자동 일시정지 설정을 계정에 저장한다. 지금은 기기에만 저장한다. | 선택 | 📝 계획 | [10 클라이언트 경계] |

### 3.22 DATA 빅데이터 파이프라인

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| DATA-01 | 원문 레이크 적재 | raw-sink가 `run.raw`를 받아 HDFS에 불변 JSON으로 쌓는다. 순서는 소유자 바인딩 → 커밋 존재 확인(같으면 중복, 다르면 충돌) → 객체 저장과 재확인 → 커밋 공개다. 저장한 뒤에만 offset을 커밋한다. 계약 위반·충돌은 원문 없이 메타만 `rejected/`에 남기고, 저장소 오류면 커밋하지 않고 종료한다. | 권장 | ✅ 구현 | [raw.py (kafka)], [raw_lake.py] |
| DATA-02 | 이벤트 계약 검증 | `run.raw` v2(필드 9개, 헤더 3종, event_id 규칙, 5,000,000B 이하)와 원문 배치 v2 스키마를 검증한다. 백엔드가 발행하는 형식과 일치한다. | 필수 | ✅ 구현 | [raw_run.py] |
| DATA-03 | 원문 완결성 판정 | 종료 이벤트의 기대 범위와 레이크의 순번을 비교해 READY / WAITING_RAW / SEQUENCE_MISMATCH를 낸다. 라이브러리만 있고 배포 경로에서 호출하지 않는다. | 선택 | 🔌 미연결 | [raw_lake.py] |
| DATA-04 | 요약 적재 | `run.summary` v2를 Parquet으로 적재한다(revision으로 정정). 소비자는 배포되어 있지만 백엔드에 발행하는 곳이 없다. | 선택 | 🔌 미연결 | [summary_lake.py] |
| DATA-05 | 주간 집계 배치 | Spark가 러닝별 최신 revision을 골라 사용자·주간(월요일 00:00) 거리와 활동 시간을 집계하고, 입력 지문으로 재사용 여부를 정해 원자적으로 게시한다(`local[2]`, 수동 1회 실행). 입력이 연결되어 있지 않고 정기 실행·DB 반영이 없다. | 선택 | 🔌 미연결 | [weekly.py], [publication.py] |
| DATA-06 | 파이프라인 관측 | 구성 요소별로 JSON 한 줄 이벤트 로그를 남기고, 소비 지연(lag)을 조회하는 CLI가 있다. **빠진 것:** 수집·대시보드·알림이 없다. | 선택 | 🟡 부분 | [paceon_observability] |
| DATA-07 | 원본 보관 기한 | 심박 원본은 90일(심박 열 널링), GPS 원본은 180일 보관하고, 탈퇴하면 tombstone을 남긴 뒤 다시 쓴다. 지금 레이크에는 만료·삭제 작업이 없다. | 필수 | 📝 계획 | [05 빅데이터] |
| DATA-08 | 실시간 처리(Flink) | 보류 상태다(자리만 있음). | 선택 | 📝 계획 | [05 빅데이터] |

### 3.23 VBLD 음성 자산 빌드

오프라인 CLI 도구(`models/voice-build`)의 요구사항이다. 루트 [CLAUDE.md]의 규칙과 현재 산출물을 함께 적었다.

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| VBLD-01 | 빌드 타임 전용 | 음성은 개발 PC에서 미리 만들어 앱에 넣는다. 앱 실행 중에는 합성하지 않는다. | 필수 | ✅ 구현 | [synthesize.py] |
| VBLD-02 | 음색 설계·고정 | VoiceDesign으로 음색별 후보(voice_01·02는 16개, 03·04·06은 12개, 05는 8개, seed 20260903+k)를 만든다. 확정한 음색은 Base 모델로 뽑은 speaker embedding을 모든 클립에 재사용하고 파일 해시로 검증한다. 클립마다 VoiceDesign으로 다시 만들지 않는다. | 필수 | ✅ 구현 | [design.py], [personas.yaml] |
| VBLD-03 | 음색 프롬프트 제약 | 성별·나이·피치·속도·질감·울림만 넣는다. 감정·성격 어휘는 설정 로더가 거부하고, 실존 인물·성우·캐릭터 이름은 넣지 않는다. | 필수 | ✅ 구현 | [voice config.py] |
| VBLD-04 | 스크립트 뱅크와 문장 단위 | 고정 문장 8개와 수치 템플릿(거리 422, 페이스 541, 경과 시간 138, 구간 심박 181)으로 1,290클립을 만든다. 문장에 아라비아 숫자를 두지 않고 한글 수사로 바꾼다. **차이:** CLAUDE.md는 "문장에 동적 수치를 넣지 않는다", "조각을 이어붙여 한 문장을 만들지 않는다"고 하지만, 1,282개 클립이 수치를 읽고, 앱은 거리 안내를 여러 클립으로 이어 재생하며 경과 시간 "N시간 M분"은 두 조각을 0ms 간격으로 붙인다. 수치 범위가 config가 아닌 코드에 있다. | 필수 | ⚠️ 결정 필요 | [script_bank.yaml], [plan.py] |
| VBLD-05 | 오디오 정책 | 마스터는 WAV 24kHz mono(업샘플 금지), −16 LUFS, True Peak −1.5dBTP(2패스 정규화와 리미터)다. 앞뒤 무음을 자르되 발화는 보존한다(끝 페이드 20ms, 앞 60ms·뒤 200ms 여백). 정책값은 config로 관리한다. | 필수 | ✅ 구현 | [audio_policy.yaml], [audio.py] |
| VBLD-06 | 품질 검사 | 길이 1.0~6.0초, 라우드니스 목표 ±1.0LU, True Peak −1.2dBTP 이하, 무음 의심을 검사하며 위반이 1건이라도 있으면 실패다. 현재 산출물은 1,290클립, 평균 −16.17 LUFS, 위반 0건이다. | 필수 | ✅ 구현 | [normalize.py] |
| VBLD-07 | 배포 전 검증 | 파일·체크섬·규격(24kHz/1ch)·필수 클립·음색 메타 일치를 확인하고, 표본 28개의 embedding 코사인 유사도가 0.97 이상이어야 한다. **빠진 것:** 검증 결과를 파일로 남기지 않는다. | 필수 | 🟡 부분 | [verify.py] |
| VBLD-08 | 배포 인코딩 | 마스터 생성과 분리된 단계로 Opus 48k(앱이 사용)와 AAC 64k를 만들고, 인코딩된 파일 기준으로 manifest를 쓴다. | 필수 | ✅ 구현 | [encode.py] |
| VBLD-09 | 사람 검수·승인 | 전량 청취, 이어 붙인 구간(거리·경과 시간) 확인, 리미터 부작용, 실기기·블루투스 음량을 검수한 뒤 팩 버전을 준다(현재 v4 approved). **빠진 것:** 승인 여부를 CLI 인자만으로 정해서 검수 완료를 코드로 강제하지 않는다. | 필수 | 🟡 부분 | [manifest.py] |
| VBLD-10 | 음색 라인업 | CLAUDE.md는 음색 5종(voice_01~05)과 persona 분리를 정한다. 현재 확정 음색은 voice_05(대조군)와 voice_06이고, 앱에는 voice_06 1종만 들어간다. 01~04는 후보를 만든 흔적이 없고, persona 매핑은 정해지지 않았다. | 선택 | ⚠️ 결정 필요 | [personas.yaml] |

---

## 4. 비기능 요구사항

### 4.1 PERF 성능·시간

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-PERF-01 | 리포트 제공 시간 | 러닝 종료 후 30분 안에 리포트를 제공한다(서비스 기준, 넘는 건수를 관측). **현재:** 종단 지연을 재거나 알리는 수단이 없다. | 필수 | 📝 계획 | [01 통합기획서] |
| NFR-PERF-02 | 타임아웃 | 앱: 연결 10초, 응답 헤더 20초, 업로드 단계별 20초, 뱃지·해설 20초, 제안 8초, 워치 명령 8초, 워치 연결 확인 4초. 서버: 처방 모델 호출 1초/5초, 분석 모델 호출 3초/30초, GMS 30초, Kafka 발행 3초. 워치: Health Services 호출 15초. | 필수 | ✅ 구현 | [paceon_api_client.dart], [PrescriptionModelClient], [ServiceModelClient] |
| NFR-PERF-03 | 워커 처리량 | 5초마다 조회, 한 번에 사용자 20명, outbox 100건을 처리한다. 입력이 바뀌지 않았으면 건너뛴다. 입력이 바뀌면 사용자 전체 이력(최대 250회)을 처음부터 다시 계산한다. | 필수 | ✅ 구현 | [ServiceWorkerConfiguration] |
| NFR-PERF-04 | 메시지 크기 상한 | 배치당 샘플 60개, 업로드 배치당 30패킷, `run.raw` 5,000,000B, 토픽·브로커 6,291,456B, 분석 요청 32MB, 처방 요청 1MB, 청크 본문 8,000,000B | 필수 | ✅ 구현 | [RunBatchParser], [raw.py (kafka)] |
| NFR-PERF-05 | 조회 크기 상한 | 기록 목록 size ≤ 50, 주간 추이 weeks ≤ 12, 랭킹 상위 100위, 경로 표시 800점 | 필수 | ✅ 구현 | [RunListService], [WeeklyRankingService] |
| NFR-PERF-06 | 러닝 중 반응성 | 워치 데이터가 8초 넘게 끊기면 안내하고, 끊긴 동안 5초마다 연결을 다시 확인한다. 진행 알림 갱신은 1초에 한 번으로 제한한다. | 권장 | ✅ 구현 | [running_controller.dart] |

### 4.2 REL 신뢰성·데이터 무결성

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-REL-01 | 측정 원문 무손실 | 워치 DataItem은 휴대폰이 저장할 때까지 남기고, 휴대폰 Room은 (세션, 순번)으로 중복을 없앤다. 서버 영구 저장이 확인된 뒤에만 휴대폰 원본을 지운다. | 필수 | ✅ 구현 | [WearRunRepository.kt], [RunRawCleanupPolicy.kt] |
| NFR-REL-02 | 멱등성 | 러닝 등록(run_id), 배치(batch_id + 원문 해시), 종료 선언·RPE(첫 값 불변), 폰 이벤트(Idempotency-Key 24시간), 처방(Idempotency-Key), 탈퇴(같은 키 재사용), Kafka event_id(결정적 생성)로 재시도해도 결과가 같아야 한다. **빠진 것:** 앱이 처방 요청의 키를 재사용하지 않는다. | 필수 | 🟡 부분 | [RunBatchService], [PrescriptionCreationService] |
| NFR-REL-03 | 이벤트 전달 보장 | 커밋 뒤 발행하고, DB 표식과 1분 주기 복구로 최소 1회 전달한다. 소비자는 멱등하게 처리한다. **빠진 것:** `run.reprocess`는 복구 경로가 없다. | 필수 | 🟡 부분 | [RunRawRelayRecoveryTask], [RunEndedRecoveryTask] |
| NFR-REL-04 | 분석 원자성 | 결과·세션 상태·러너 상태·랭킹·outbox를 한 트랜잭션에 쓴다. 사용자 단위로 잠그고(advisory lock), 분석 중에 입력이 바뀌면 다시 한다. | 필수 | ✅ 구현 | [ServicePipeline] |
| NFR-REL-05 | 결정성 | 같은 입력이면 같은 출력이 나온다. 처리 시각을 밖에서 고정해 넣고, 스냅샷 ID는 uuid5로 정한다. | 필수 | ✅ 구현 | [service_analysis.py] |
| NFR-REL-06 | 실패 처리 상한 | 결정적 오류가 무한히 반복되지 않도록 재시도 상한과 격리(DLQ)를 둔다. **현재:** 리포트 워커에는 상한·격리가 없다. 뱃지 소비자만 12회 뒤 DLT로 보낸다. | 필수 | 🟡 부분 | [ServicePipeline], [BadgeAwardKafkaConfiguration] |
| NFR-REL-07 | 레이크 적재 신뢰성 | 저장한 뒤에만 offset을 커밋하고, 저장소 오류면 커밋하지 않고 종료해 다시 처리한다. 게시는 임시 파일 → rename으로 원자적으로 한다. | 권장 | ✅ 구현 | [raw.py (kafka)], [storage.py] |
| NFR-REL-08 | 오프라인 동작 | 러닝 기록·음성 안내·사진 저장은 네트워크 없이 동작한다. 서버 전송은 다음 전경 복귀 때 이어간다. | 필수 | ✅ 구현 | [running_uploader.dart] |

### 4.3 SEC 보안

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-SEC-01 | API 인증 | `/actuator/health`, Google 로그인, 토큰 재발급을 뺀 모든 API는 JWT가 있어야 한다. 서명은 HS256, 키는 32바이트 이상(미달이면 기동 실패)이다. 세션은 stateless이며, 토큰의 issuer·audience는 검증하지 않는다. | 필수 | ✅ 구현 | [SecurityConfiguration], [AuthConfiguration] |
| NFR-SEC-02 | 리소스 소유권 | 모든 조회·변경은 (리소스, user_id) 조건으로 한다. 남의 리소스는 존재 자체를 숨겨 404로 답한다(남의 처방으로 러닝을 등록할 때만 403). | 필수 | ✅ 구현 | [RunService], [PrescriptionQueryService] |
| NFR-SEC-03 | 토큰·자격 정보 보관 | 서버는 refresh 해시만 저장한다. 앱은 토큰을 보안 저장소에 둔다. Google ID 토큰은 저장하지도 로그에 남기지도 않는다. | 필수 | ✅ 구현 | [RefreshTokenStore], [auth_session.dart] |
| NFR-SEC-04 | 내부 서비스 인증 | model-service는 Bearer 토큰(32자 이상, 상수 시간 비교)을 쓰고, 루프백이 아닌 주소에 바인딩하면 토큰이 필수다. 워커는 호출 대상 origin·호스트 허용 목록을 확인하고 리다이렉트를 따르지 않는다. dev 환경에서는 HTTPS 강제를 꺼 두었다. | 필수 | ✅ 구현 | [server.py], [ServiceModelClient] |
| NFR-SEC-05 | 시크릿 관리 | 실제 env 파일은 서버(권한 0600)에 두고, CI는 protected 변수를 쓰며, 저장소에는 키 이름만 있는 예시만 둔다. | 필수 | ✅ 구현 | [deploy-data.sh] |
| NFR-SEC-06 | 전송 구간 암호화 | 앱과 API 사이는 HTTPS로 통신한다. **빠진 것:** 앱이 http 주소도 받아들이고 인증서 고정이 없다. 데이터 서버 구간(Kafka PLAINTEXT, WebHDFS 단순 인증)은 신뢰망을 전제로 평문이다. | 필수 | 🟡 부분 | [paceon_api_client.dart], [platform compose] |
| NFR-SEC-07 | 저장 데이터 암호화 | 심박·위치를 저장할 때 암호화한다. **현재:** 서버 DB, 레이크, 휴대폰 Room 모두 평문이다(휴대폰은 백업만 막음). | 필수 | 📝 계획 | [01 통합기획서] |
| NFR-SEC-08 | 컨테이너 하드닝 | 비루트 UID 10001, 모든 capability 제거, no-new-privileges, 루프백 포트 바인딩을 적용한다(앱 컨테이너 기준). | 권장 | ✅ 구현 | [compose.backend.yaml] |
| NFR-SEC-09 | 로그·응답의 민감정보 | 토큰·원본·식별자를 로그에 남기지 않고, 오류 응답에 입력값을 되돌려 쓰지 않는다. | 필수 | ✅ 구현 | [GlobalExceptionHandler] |
| NFR-SEC-10 | 앱 배포 보안 | 앱 백업을 막고(allowBackup=false), Data Layer 리스너는 `/paceon/run/` 경로만 받는다. **빠진 것:** release 빌드를 debug 키로 서명한다. | 필수 | 🟡 부분 | [mobile AndroidManifest.xml], [mobile build.gradle.kts] |
| NFR-SEC-11 | 요청 제한·CORS | 과도한 요청을 제한하고 허용 origin을 정한다. 지금은 둘 다 없다. | 권장 | 📝 계획 | [SecurityConfiguration] |

### 4.4 PRIV 개인정보·법적 요건

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-PRIV-01 | 민감정보 별도 동의 | 심박(민감정보)은 약관·위치와 분리해 따로 동의받는다. **현재:** 센서 동의 하나로 합쳐져 있다(USER-06). | 필수 | 🟡 부분 | [01 통합기획서] |
| NFR-PRIV-02 | 위치정보 요건 | 위치정보 동의를 따로 받고, 이용 내역을 열람할 수 있게 하며, 적용 대상이면 확인자료를 6개월 보관한다. 출시 전에 위치기반서비스사업 신고 대상인지 법률 검토를 한다. | 필수 | 📝 계획 | [01 통합기획서] |
| NFR-PRIV-03 | 보관 기한 | 심박 원본 90일, GPS 원본 180일, 러닝 요약·뱃지는 계정이 있는 동안, 랭킹 진단 데이터는 주 종료 후 8주. 기한이 지난 데이터는 배치로 지우고 삭제 로그를 남긴다. **현재:** 만료 삭제 작업이 없다. | 필수 | 📝 계획 | [01 통합기획서] |
| NFR-PRIV-04 | 탈퇴 시 삭제 | 탈퇴 후 30일 안에 모든 데이터를 지우고(레이크는 tombstone 후 다시 쓰기), 통계는 개인을 알아볼 수 없는 형태로만 남긴다. **현재:** 계정 비활성화와 세션 폐기만 한다(AUTH-05). | 필수 | 🟡 부분 | [WithdrawUserService] |
| NFR-PRIV-05 | 랭킹 공개 범위 | 닉네임·티어·주간 거리·최고 1km 페이스·순위만 공개하고, 실명·경로·심박·개별 기록은 공개하지 않는다. **빠진 것:** 탈퇴한 사용자를 순위에서 빼지 않는다. | 필수 | 🟡 부분 | [RankingRepository] |
| NFR-PRIV-06 | 외부 LLM 전송 | AI 해설을 만들려고 러닝 요약과 심박 값을 GMS(외부 LLM)로 보낸다. 개인 식별 정보는 빼고 보낸다. 제3자 제공·국외 이전 고지와 동의에 대한 정책 문서가 없다. | 필수 | ⚠️ 결정 필요 | [CommentInputBuilder] |
| NFR-PRIV-07 | 고지 문구 정합성 | 동의 대화상자와 처리방침이 실제 동작과 일치해야 한다. **현재:** 동의 문구는 "서버로 전송하지 않아요", 처리방침은 "운영 서버에 저장하지 않음·이메일 미수집"인데, 실제로는 원본을 업로드하고 Google 계정으로 가입한다. | 필수 | 🟡 부분 | [app_strings.dart], [privacy_policy_screen.dart] |
| NFR-PRIV-08 | 기기 내 데이터와 계정 | 로그아웃·탈퇴·계정 전환 때 기기의 러닝 기록을 계정별로 다룬다. **현재:** 러닝 DB가 계정별로 나뉘지 않고 로그아웃 뒤에도 남는다(B-03). | 필수 | 📝 계획 | [running_controller.dart] |
| NFR-PRIV-09 | 의료 목적 아님 | 의료 판정·조언을 하지 않는다. 건강 확인 응답은 저장하지 않고, AI 해설은 의학적 조언을 금지한다. | 필수 | ✅ 구현 | [initial_test_screen.dart], [system_v0.1.txt] |
| NFR-PRIV-10 | 음성 데이터·라이선스 | 합성 음성만 쓴다(사람 녹음·특정인 모사 금지). 모델 커밋 SHA·파일 해시·Apache 2.0 라이선스를 기록하고 앱 배포 고지를 검토한다. **빠진 것:** 앱 안의 라이선스 고지는 확인되지 않는다. | 필수 | 🟡 부분 | [models.yaml] |

### 4.5 UX 사용성·접근성

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-UX-01 | 언어 | 휴대폰·워치 모두 한국어만 지원한다. 문자열은 한 곳에 모아 두었다(나중에 ARB로 옮길 수 있게). | 필수 | ✅ 구현 | [app_strings.dart] |
| NFR-UX-02 | 테마 | 휴대폰은 라이트 테마로 고정한다(사진 편집기만 어두운 배경). 워치는 네이비 배경이다. | 권장 | ✅ 구현 | [app.dart] |
| NFR-UX-03 | 글자 크기·화면 크기 | 시스템 글자 배율을 막지 않고 레이아웃이 늘어나게 한다. 폭 600dp 이상은 내비게이션 레일, 콘텐츠 최대 폭은 600이다. 테스트로 확인한 조건은 300×500~412×892, 가로 화면, 글자 1.3~2.0배다. | 필수 | ✅ 구현 | [adaptive_shell.dart] |
| NFR-UX-04 | 동작 줄이기 | "동작 줄이기"를 모든 애니메이션, 자동 캐러셀, 스플래시 영상에 반영한다. | 권장 | ✅ 구현 | [home_screen.dart] |
| NFR-UX-05 | 스크린리더 | 주요 요소에 의미 라벨을 붙이고, 오류 문구는 바로 읽히게(liveRegion) 한다. **빠진 것:** TalkBack 전체 동선은 검증하지 않았다. | 권장 | 🟡 부분 | [rpe_card.dart] |
| NFR-UX-06 | 터치 영역 | 버튼·핸들은 48×48dp 이상이다. | 권장 | ✅ 구현 | [run_photo_editor.dart] |
| NFR-UX-07 | 중복 입력 방지 | 화면 진입과 명령 버튼은 여러 번 눌러도 한 번만 동작한다(시작·취소 50회 연타 테스트 통과). | 필수 | ✅ 구현 | [running_controller.dart] |
| NFR-UX-08 | 워치 원형 화면 | 192dp 캔버스를 화면에 맞춰 원형으로 자른다. 사각 화면은 고려하지 않았다. | 필수 | ✅ 구현 | [PaceOnWearScreen.kt] |
| NFR-UX-09 | 결측 표시 | 값이 없으면 0으로 채우지 않고 "—"나 사유를 보여준다. | 필수 | ✅ 구현 | [run_summary_card.dart] |

### 4.6 COMP 호환성·플랫폼

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-COMP-01 | 휴대폰 플랫폼 | Android 전용이며 minSdk 29(Samsung Health SDK 요구)다. target·compile SDK는 Flutter 기본값을 따른다. iOS는 지원하지 않는다. | 필수 | ✅ 구현 | [mobile build.gradle.kts] |
| NFR-COMP-02 | 워치 플랫폼 | Wear OS 3 이상(minSdk 30), targetSdk 36, compileSdk 37, 원형 화면. 휴대폰 앱이 반드시 있어야 한다. | 필수 | ✅ 구현 | [watch build.gradle.kts] |
| NFR-COMP-03 | 휴대폰·워치 버전 일치 | 두 앱은 applicationId `com.isixs.paceon`이 같아야 하고 Data Layer 프로토콜 버전(2)이 같아야 시작된다. 함께 설치하고 갱신한다. | 필수 | ✅ 구현 | [WearSyncContract.kt] |
| NFR-COMP-04 | 외부 앱 | Samsung Health 6.30.2 이상, Health Connect 사용 가능 기기 | 선택 | ✅ 구현 | [samsung-health-direct] |

### 4.7 PWR 전력

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-PWR-01 | 워치 측정 전력 | 측정 주기는 Health Services 기본값을 따른다. GPS는 권한이 있을 때만 켜고, 준비 후 30초 안에 시작하지 않으면 센서를 푼다. wake lock은 쓰지 않는다. | 필수 | ✅ 구현 | [ExerciseSessionService.kt] |
| NFR-PWR-02 | 워치 화면 전력 | 카운트다운부터 종료까지 화면을 켜 둔다. **빠진 것:** ambient 모드가 없고, 캐릭터 GIF와 3초 페이지 전환이 계속 돈다. | 필수 | 🟡 부분 | [watch MainActivity.kt] |
| NFR-PWR-03 | 워치 전송 전력 | 업데이트마다 Message와 긴급 DataItem을 보낸다. **빠진 것:** 묶어 보내기나 절전 모드가 없다. | 권장 | 🟡 부분 | [WearDataLayerClient.kt] |
| NFR-PWR-04 | 휴대폰 전력 | 휴대폰은 GPS·wake lock을 쓰지 않고, 포그라운드 서비스는 음성 서비스(미디어 재생) 하나뿐이다. 백그라운드에서는 폴링을 멈춘다. **빠진 것:** 러닝 중 Flutter 1초 타이머가 계속 돈다(기획서는 주기 타이머 금지). | 필수 | 🟡 부분 | [RunningAudioService.kt], [running_controller.dart] |
| NFR-PWR-05 | 배터리 모드 | POWER_SAVER 등 배터리 모드를 둔다. 설정 화면에는 "준비 중"으로만 있다. | 선택 | 📝 계획 | [06 배터리] |
| NFR-PWR-06 | 전력 검증 | 20분·12분 러닝, GPS, 음성 안내, 블루투스 재연결 조건에서 배터리 소모를 잰다. 수치 목표는 정해지지 않았다. | 권장 | 📝 계획 | [06 배터리] |

### 4.8 OPS 운영·배포·관측

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-OPS-01 | 배포 구성 | 서비스 서버: API(dev 8081·prod 8080), 리포트 워커(dev만). 데이터 서버: Kafka(KRaft 1), HDFS(NameNode 1·DataNode 1), raw-sink·summary-sink, model-service(dev), Spark(수동 실행). 모두 Docker Compose다. **빠진 것:** 워커 prod 배포가 없고, PostgreSQL·Redis·Nginx 구성은 저장소 밖에 있다. | 필수 | 🟡 부분 | [compose.backend.yaml], [compose.worker.yaml], [data prod compose] |
| NFR-OPS-02 | CI/CD | GitLab CI(러너 `paceon-ci`)는 MR·develop·master에서 돈다. 테스트 → Jib 이미지 → Docker Hub 푸시 → SSH 배포 순이다. develop은 dev에 자동 배포하고, master는 prod에 수동 배포한다. 헬스체크에 실패하면 이전 이미지로 되돌린다. | 필수 | ✅ 구현 | [.gitlab-ci.yml], [backend.yml (CI)], [data.yml (CI)] |
| NFR-OPS-03 | 헬스체크 | API는 `/actuator/health`, 워커는 ready 파일, model-service는 `/internal/health`로 상태를 본다. **빠진 것:** API 헬스에 Redis가 빠져 있고, sink에는 HTTP 헬스가 없어 실행 여부로만 판단한다. | 필수 | 🟡 부분 | [compose.backend.yaml], [deploy-data.sh] |
| NFR-OPS-04 | 모니터링 | Prometheus·Grafana로 수신 성공률, Kafka 지연, 종료→리포트 p95·p99, 실패·재시도 수를 관측한다. **현재:** 로그만 있다(JSON 이벤트, trace_id). | 권장 | 📝 계획 | [05 빅데이터] |
| NFR-OPS-05 | DB 스키마 관리 | 스키마를 코드로 관리하고 배포 때 적용한다. **현재:** 마이그레이션 도구가 없다. 핵심 테이블 DDL은 저장소에 없고(JPA 엔티티만 있음), 보조 SQL은 사람이 직접 적용한다(Flyway 도입 브랜치는 미병합). | 필수 | 📝 계획 | [worker-pipeline.sql] |
| NFR-OPS-06 | 기능 플래그 | `AI_COMMENT_ENABLED`(기본 false), `BADGE_AWARD_ENABLED`(yml 기본 false, compose 기본 true), `BADGE_CATALOG_SEED_MODE`, 앱 `PACEON_PRESCRIPTION_API_ENABLED`(기본 false)로 기능을 켜고 끈다. | 필수 | ✅ 구현 | [application.yml (api)], [compose.backend.yaml] |
| NFR-OPS-07 | 요청 추적 | `X-Request-Id`(1~64자)를 받아 응답에 돌려주고, 오류 응답에 trace_id를 넣으며, Kafka 헤더에도 trace_id를 싣는다. **빠진 것:** 추적 필터가 두 개라 공통 오류의 trace_id와 X-Request-Id가 다르다(B-18). | 권장 | 🟡 부분 | [RequestTraceFilter], [TraceIdFilter] |
| NFR-OPS-08 | 백업·복구 | 복제 1 구성의 한계를 보완할 백업과 RPO·RTO를 정한다. 아직 정해지지 않았다. | 권장 | 📝 계획 | [pipeline-plan] |

### 4.9 MNT 유지보수·품질

| ID | 요구사항 | 상세 내용·수용 기준 | 우선순위 | 상태 | 근거 |
|---|---|---|---|---|---|
| NFR-MNT-01 | 모듈 경계 | api-app → domain, worker-app → domain으로만 의존하고 두 앱은 서로 의존하지 않는다. 엔티티를 응답으로 내보내지 않고 요청·응답 DTO를 나눈다. | 필수 | ✅ 구현 | [BACKEND_Convention] |
| NFR-MNT-02 | 정책값 관리 | 모델 정책값은 `config.py` 한 곳에 두고 config_hash에 포함한다. **빠진 것:** 랭킹 1km 기준, 티어 10km 구간, 시간대(Asia/Seoul), AI 제안 시간 규칙, 워치 임계값 등은 코드에 박혀 있다. | 필수 | 🟡 부분 | [model config.py], [RankingWeekCloseService] |
| NFR-MNT-03 | 자동 테스트 | 백엔드는 CI에서 `gradlew clean test`, 데이터는 필수 케이스 13개와 skip 0건을 확인하고, 모바일은 단위·위젯·골든 테스트를 갖춘다. **빠진 것:** running-model 테스트 152개를 CI에서 돌리지 않는다. PostgreSQL·Redis·Python이 필요한 테스트는 CI에서 건너뛰는 것으로 보인다(추정). | 필수 | 🟡 부분 | [.gitlab-ci.yml] |
| NFR-MNT-04 | 문서·계약 정합성 | 코드를 바꿀 때 문서·계약·검증을 함께 고친다. **현재:** 부록 A의 차이가 남아 있다. | 필수 | 🟡 부분 | [07 출시범위] |
| NFR-MNT-05 | 버전 관리 | 모델 `algo_version`(YYYY.MM.DD-N)과 config_hash, 음성팩 버전, AI 프롬프트 버전, 워치 프로토콜 버전을 따로 관리하고 결과에 남긴다. | 필수 | ✅ 구현 | [versioning.py], [GmsProperties] |

---

## 5. 외부 인터페이스 요구사항

### 5.1 HTTP API (api-app)

| # | 메서드 · 경로 | 기능 | 인증 | 성공 | 앱 호출 | 관련 요구사항 |
|---|---|---|---|---|---|---|
| 1 | `POST /api/auth/google` | Google 로그인·가입 | 공개 | 200 | ✅ | AUTH-01 |
| 2 | `POST /api/auth/refresh` | 토큰 재발급 | 공개 | 200 | ✅ | AUTH-03 |
| 3 | `POST /api/auth/logout` | 로그아웃 | Bearer | 204 | ✅ | AUTH-04 |
| 4 | `GET /api/users/me` | 내 정보 | Bearer | 200 | ✅ | USER-05 |
| 5 | `DELETE /api/users/me` | 회원 탈퇴 | Bearer(비활성 허용) | 204 | ✅ | AUTH-05 |
| 6 | `PUT /api/users/me/profile` | 최초 프로필 | Bearer | 200 | ✅ | USER-01 |
| 7 | `GET /api/users/nickname/availability` | 닉네임 중복 확인 | Bearer | 200 | ✅ | USER-02 |
| 8 | `PATCH /api/users/me/nickname` | 닉네임 변경 | Bearer | 200 | ✅ | USER-03 |
| 9 | `PATCH /api/users/me/body-profile` | 신체정보 수정 | Bearer | 200 | ✅ | USER-04 |
| 10 | `PATCH /api/users/me/consents/heart-rate` | 심박(센서) 동의 | Bearer | 200 | ✅ | USER-06 |
| 11 | `GET /api/test-runs/status` | 초기 테스트 상태 | Bearer | 200 | ❌ 미호출 | TEST-06 |
| 12 | `GET /api/runner-state` | 러너 상태 | Bearer | 200 | ✅ | STATE-01 |
| 13 | `POST /api/prescriptions` | 처방 생성 | Bearer | 201 | 플래그 필요 | PRES-02 |
| 14 | `GET /api/prescriptions/{prescription_id}` | 처방 상세 | Bearer | 200 | 플래그 필요 | PRES-05 |
| 15 | `POST /api/runs` | 러닝 세션 등록 | Bearer | 201 | ✅ | UPLD-02 |
| 16 | `GET /api/runs` | 기록 목록 | Bearer | 200 | ✅ | HIST-01 |
| 17 | `PUT /api/runs/{run_id}/batches/{batch_id}` | 원문 배치 | Bearer | 201 / 200(중복) | ✅ | UPLD-03 |
| 18 | `GET /api/runs/{run_id}/transfer-status` | 전송 상태 | Bearer | 200 | ✅ | UPLD-05 |
| 19 | `PUT /api/runs/{run_id}/stream-end` | 종료 선언 | Bearer | 202 / 200(반복) | ✅ | UPLD-04 |
| 20 | `POST /api/runs/{run_id}/events` | 폰 이벤트 | Bearer | 201 | ✅ | UPLD-06 |
| 21 | `PUT /api/runs/{run_id}/rpe` | RPE | Bearer | 202 | ✅ | RPT-02 |
| 22 | `GET /api/runs/{run_id}/report` | 리포트 | Bearer | 200 | ✅ | RPT-03 |
| 23 | `GET /api/runs/{run_id}/badges/new` | 러닝별 신규 뱃지 | Bearer | 200 | ✅ | BADGE-05 |
| 24 | `GET /api/runs/{run_id}/comment` | AI 해설 | Bearer | 200 | ✅ | AIC-06 |
| 25 | `GET /api/suggestions/next` | 다음 세션 제안 | Bearer | 200 | ✅ | AIC-08 |
| 26 | `GET /api/reports/weekly` | 주간 추이 | Bearer | 200 | ✅(1주만) | HIST-04 |
| 27 | `GET /api/rankings/weekly/current` | 주간 랭킹 | Bearer | 200 | ✅ | RANK-01 |
| 28 | `GET /api/badges` | 뱃지 목록 | Bearer | 200 | ✅ | BADGE-04 |
| 29 | `GET /actuator/health` | 헬스체크 | 공개 | 200 | — | NFR-OPS-03 |

- 24·25번은 [openapi.yaml]에 없다. 나머지 경로·메서드는 계약과 일치한다.
- 모든 Bearer API는 공통으로 401(토큰 없음·무효), 403(`USER_INACTIVE`), 503(`AUTH_STORAGE_UNAVAILABLE`)이 날 수 있다.

**내부 API (model-service, 기본 127.0.0.1:8091)**

| 메서드 · 경로 | 기능 | 호출자 | 인증·제한 |
|---|---|---|---|
| `POST /internal/v3/service-analysis` | 사용자 전체 이력 분석 | 리포트 워커 | Bearer(원격 바인딩 시 필수), 32MB |
| `GET /internal/v3/model-info` | 모델·어댑터 버전, config_hash | 리포트 워커 | Bearer |
| `POST /internal/model/prescriptions/build` | 처방 계산 | API | Bearer 필수, 동시 4개, 1MB |
| `GET /internal/health` | 상태 | 배포 스크립트 | Bearer 필수 |
| `POST /internal/v1/summary-analysis`, `POST /internal/v2/raw-analysis` | 이전 실험 경로 | 레거시 워커 | — |

### 5.2 공통 규약과 오류 코드

- JSON 필드는 snake_case다. 예외로 원문 배치의 요청·응답과 stream-end 요청은 워치 원형을 그대로 쓰는 camelCase다.
- 성공 응답은 `{"data": …}`, 오류 응답은 `{"error": {"code", "message", "details"}, "trace_id"}`다. 공통 처리기는 details를 빼고, 러닝 계열 처리기는 null이나 필드별 오류 맵을 넣는다.
- 멱등 키는 `Idempotency-Key` 헤더(1~64자)로 받는다. 처방 생성, 폰 이벤트, 회원 탈퇴에서 쓴다.
- 시간은 오프셋을 포함한 ISO-8601로 주고받고, 서버는 UTC로 저장한다. 주 단위 집계는 Asia/Seoul 기준이다.
- 단위: 거리 m, 페이스 초/km, 심박 bpm, 시간 초.

| 코드 | HTTP | 발생 상황 |
|---|---|---|
| `INVALID_REQUEST` | 400 | 형식·범위 위반 |
| `UNAUTHORIZED`, `INVALID_ACCESS_TOKEN` | 401 | 토큰 없음·무효 |
| `INVALID_GOOGLE_ID_TOKEN`, `INVALID_REFRESH_TOKEN` | 401 | 로그인·재발급 실패 |
| `USER_INACTIVE` | 403 | 탈퇴·비활성 계정 |
| `PRESCRIPTION_FORBIDDEN` | 403 | 남의 처방으로 러닝 등록 |
| `NOT_FOUND`, `RUN_NOT_FOUND`, `PRESCRIPTION_NOT_FOUND` | 404 | 없거나 남의 리소스 |
| `METHOD_NOT_ALLOWED`, `UNSUPPORTED_MEDIA_TYPE` | 405, 415 | 잘못된 메서드·Content-Type |
| `PROFILE_ALREADY_COMPLETED`, `PROFILE_INCOMPLETE`, `NICKNAME_ALREADY_IN_USE` | 409 | 프로필 상태·닉네임 충돌 |
| `RUN_ID_DUPLICATE`, `PRESCRIPTION_ALREADY_USED` | 409 | 러닝 등록 중복 |
| `BATCH_CONFLICT`, `SAMPLE_CONFLICT`, `STREAM_END_CONFLICT`, `RPE_CONFLICT`, `TRANSFER_STATE_INCONSISTENT` | 409 | 원문·선언·RPE 불변 위반, 데이터 모순 |
| `IDEMPOTENCY_KEY_CONFLICT` | 409 | 같은 키로 다른 요청 |
| `PRESCRIPTION_REQUIRED`, `PRESCRIPTION_NOT_ALLOWED`, `TEST_SEQUENCE_INVALID` | 422 | 러닝 등록 조건 위반 |
| `HEART_RATE_CONSENT_REQUIRED`, `RUNNER_STATE_NOT_READY`, `PRESCRIPTION_UNAVAILABLE` | 422 | 처방 조건 위반 |
| `AUTH_STORAGE_UNAVAILABLE`, `IDEMPOTENCY_STORAGE_UNAVAILABLE` | 503 | Redis·DB 장애 |
| `RUN_RAW_UNAVAILABLE`, `RUN_ENDED_UNAVAILABLE`, `REPROCESS_UNAVAILABLE` | 503 | 저장은 됐지만 이벤트 발행 실패(같은 요청으로 재시도) |
| `MODEL_UNAVAILABLE` | 503 | 모델 서비스 장애 |
| `RANKING_NOT_READY` | 503 | 랭킹 미참가 |
| `INTERNAL_ERROR`, `PRESCRIPTION_DATA_INCONSISTENT` | 500 | 처리하지 못한 오류, 처방 데이터 모순 |

근거: [ErrorCode], [RunApiException], [GlobalExceptionHandler]

### 5.3 Kafka 이벤트

API·워커가 발행하는 이벤트는 key = run_id이고, 헤더에 `event_id`·`trace_id`·`schema_version="1"`을 싣는다. event_id는 같은 내용이면 같은 값이다(요청 시각이 들어가는 `run.reprocess`만 매번 다름). Producer는 `acks=all`과 멱등 전송을 쓴다.

| 토픽(dev 이름) | 발행 | 소비 | 주요 필드 | 상태 |
|---|---|---|---|---|
| `run.raw` (`paceon.dev.run.raw.v2`) | API(배치 커밋 후, 1분 복구) | raw-sink → HDFS | run_id, run_session_id, user_id, batch_id, sequence_start·end, sample_count, raw_batch(원문), received_at | ✅ 연결 |
| `run.ended` (`paceon.dev.run.ended.v2`) | API(모든 샘플이 도착하면, 1분 복구) | 배포된 소비자 없음(워커는 DB 폴링) | run_id, run_session_id, user_id, ended_at, last_sequence, total_sample_count, reason=`STREAM_COMPLETE` | 🔌 발행만 |
| `run.reprocess` | API(RPE 저장 때 결과가 이미 있으면) | 없음 | run_id, run_session_id, user_id, reason=`RPE_ARRIVED`, requested_at | ⚠️ 배포 환경에 토픽 이름이 주입되지 않고 토픽도 생성되지 않음(B-02) |
| `run.report.ready` (`paceon.dev.run.report.ready.v2`) | 리포트 워커 outbox | 뱃지(`paceon-badge-awarder`), AI 해설(`paceon-ai-comment`) | run_id, run_session_id, user_id, processed_at, report_status=`READY` | ✅ 연결 |
| `run.report.ready.DLT` (`paceon.dev.run.report.ready.dlt.v2`) | 뱃지 오류 처리기 | 운영 확인 | 원본 레코드 | ✅ 연결 |
| `run.summary` v2 | 없음 | summary-sink | 앱 종료 요약 | 🔌 미연결 |
| `gamification.v1`, `client.playback.v1`, `running.split.v1` | — | — | 레벨·랭킹·뱃지 변경, 음성 재생 로그, 1km 스플릿 | 📝 계획 |

근거: [KafkaRunRawPublisher], [KafkaRunEndedPublisher], [KafkaRunReprocessPublisher], [ReportOutbox]

### 5.4 워치↔휴대폰 Data Layer

경로 접두사는 `/paceon/run/`, 워치 capability는 `paceon_run`이다.

| 방향 | 방식 | 경로 | 내용 | 확인 방식 |
|---|---|---|---|---|
| 휴대폰→워치 | Message | `prepare` | sessionId, protocolVersion=2 | state `prepared` / `error:…` / `cancelled` |
| 휴대폰→워치 | Message | `start` | sessionId, startAtEpochMs, limitSeconds | `scheduled:<ms>` → `countdown:N` → `running` |
| 휴대폰→워치 | Message + DataItem | `cancel-start` | sessionId(DataItem은 requestedAtEpochMs 추가) | `cancelled` 또는 현재 상태 |
| 휴대폰→워치 | Message | `pause`, `resume`, `end` | sessionId | `paused` / `running` / `ended` |
| 워치→휴대폰 | Message | `metrics` | 패킷 1건(아래) | 없음 |
| 워치→휴대폰 | DataItem(긴급) | `persist/{sessionId}/{sequence}` | metrics와 같은 JSON(Asset `packet`) | 휴대폰이 Room에 저장한 뒤 삭제 |
| 워치→휴대폰 | Message | `state` | sessionId, state | 없음 |
| 워치→휴대폰 | DataItem(긴급, 덮어쓰기) | `persist-state/{sessionId}` | sessionId, state, sentAtEpochMs | 처리 후 삭제 |

**metrics 패킷**: sessionId, sequence(1부터), measuredAtEpochMs·displayAtEpochMs(전송 시각), distanceMeters, activeDurationSeconds, isMoving, isFinal, (있을 때만) heartRateBpm·speedMetersPerSecond·paceMillisPerKilometer·averageHeartRateBpm·averageSpeedMetersPerSecond·averagePaceMillisPerKilometer·stepsPerMinute, raw(SYNC-06).

근거: [WearDataLayerClient.kt], [WearSyncContract.kt]

### 5.5 외부 시스템

| 시스템 | 용도 | 연동 방식 | 비고 |
|---|---|---|---|
| Google Sign-In / OAuth | 로그인 | 앱 `google_sign_in` 7.x → 서버에서 ID 토큰 검증 | audience는 Web Client ID |
| GMS(SSAFY LLM 게이트웨이) | AI 해설 | HTTPS, OpenAI Chat Completions 호환 | 기본 gpt-5.4-mini |
| model-service | 처방·분석 계산 | 내부 HTTP, Bearer 토큰 | 데이터 서버 dev 구성 |
| Samsung Health Data SDK 1.1.0 | 과거 러닝 가져오기 | 앱에 포함한 AAR | 운영 배포는 파트너 등록 필요 |
| Health Connect 1.1.0 | 과거 러닝 가져오기 | Android API | 스토어 접근 신청 필요(문서) |
| Google Maps SDK | 경로 지도 | `google_maps_flutter` | 키는 manifest로 주입 |
| CSEP Get Active Questionnaire | 운동 전 건강 확인 | 외부 링크 | 응답은 저장하지 않음 |
| Docker Hub | 이미지 저장소 | CI 푸시 | protected 변수 |

---

## 6. 데이터 요구사항

### 6.1 서버 DB

| 테이블 | 목적 | 주요 내용 | 쓰는 쪽 |
|---|---|---|---|
| `users` | 계정·프로필·동의 | google_sub(유니크), nickname(8자), birth_year, height_cm·weight_kg(소수 1자리), profile_completed, consent_granted, consent_updated_at, is_active | API |
| `run_sessions` | 러닝 세션 | run_uuid(유니크), user_id, run_type, status(CREATED/RUNNING/PAUSED/ENDED/PROCESSING/COMPLETED/FAILED), prescription_id(유니크: 처방당 러닝 1개), started_at·ended_at, rpe_cr10, expected_sample_count, last_sequence, stream_end_received_at | API, 워커(상태) |
| `run_chunks` | 원문 배치(수신함 겸 워커 입력) | PK(run_session_id, batch_id), seq_from·seq_to, body(gzip), body_hash, received_at, relayed_at, archived_at | API(워커는 읽기) |
| `phone_events` | 폰 이벤트 | run_session_id, occurred_at_ms, event_type, segment_no | API |
| `run_results` | 분석 결과 | PK run_session_id, distance_m, elapsed_s, duration_s, avg_pace_sec_per_km, avg_hr_bpm, best_1km_pace, report_json, processed_at | 워커 |
| `runner_state_current` | 러너 상태(사용자당 1행) | state_json, updated_at | 워커 |
| `prescriptions`, `prescription_segments` | 처방과 구간(수정 불가) | requested·built_zone, available_min, target_distance_m, capped, flags, 멱등 키 해시·요청 지문 / segment_no, segment_type, duration_s, 목표 페이스·심박 | API |
| `rankings` | 현재 주 랭킹 스냅샷(사용자당 1행, 이력 없음) | week_start, tier, distance_m, best_1km_pace | 워커 |
| `badges`, `user_badges` | 뱃지 카탈로그 / 획득·진행 | criteria_type, criteria_params / current_value, earned_at, run_session_id | 시드 SQL / API·워커 |
| `run_report_comments` | AI 해설 | status, comment_json, source_processed_at, model, prompt_version, attempt_count, failure_reason | API |
| `user_next_suggestions` | 다음 세션 제안(사용자당 1행) | zone_label, minutes, reason, action, generated_at | API |
| `paceon_worker.*` | 워커 입력·체크포인트·outbox | analysis_inputs(처방 컨텍스트), analysis_checkpoints(입력 지문·출력), report_outbox, 뷰 `test_analysis`, 함수 `register_prescription_context` | 워커·API |

- 핵심 테이블은 JPA 엔티티로만 정의되어 있고 DDL이 저장소에 없다. 보조 SQL(`ai-comment-schema.sql`, `prescription-idempotency-schema.sql`, `badge-catalog-seed.sql`, `worker-pipeline.sql`)은 사람이 직접 적용한다(NFR-OPS-05).
- `data/running-model/sql/schema.sql`(20여 개 테이블)은 별도 설계안이며 서비스에서 쓰지 않는다.

**Redis**

| 키 | 내용 | 만료 |
|---|---|---|
| `{prefix}:refresh:session:{sessionId}` | user_id, device_id, token_hash, expires_at | 남은 수명 |
| `{prefix}:refresh:user:{userId}:sessions` | 사용자 세션 색인(ZSET) | 없음 |
| `{prefix}:run-events:idempotency:{userId}:{runId}:{hash}` | 폰 이벤트 멱등 상태 | 24시간 |

### 6.2 기기 로컬 저장

| 기기 | 저장소 | 내용 |
|---|---|---|
| 휴대폰 | 보안 저장소 | access·refresh 토큰, device_id(UUID, 로그아웃 후에도 유지), 계정별 프로필·센서 동의 |
| 휴대폰 | SharedPreferences `running-audio` | 거리 안내 간격(기본 1000m), 메트로놈(기본 꺼짐·170BPM) |
| 휴대폰 | Room `paceon-runs.db` | 워치 샘플(PK 세션+순번, 원문 JSON), 세션 문서(목표·상태·RPE·전송 기록·리포트·해설 등) |
| 휴대폰 | SQLite | 음성 재생 기록, Health Connect·Samsung Health에서 가져온 기록 |
| 휴대폰 | 파일 | 촬영 사진(캐시), 저장한 사진(Pictures/PaceOn) |
| 워치 | SharedPreferences `run-session` | 세션 ID, 순번, 활성 여부, 제한 시간, 취소한 세션 목록(최대 64개) |

휴대폰·워치 모두 앱 데이터 백업을 막았다.

### 6.3 레이크(HDFS)

| 경로(환경 루트 아래) | 내용 |
|---|---|
| `owners/{run_id}.json` | 러닝 소유자 |
| `objects/{run_id}/{batch_id}-{sha256}.json` | `run.raw` 원문(심박·GPS 포함) |
| `commits/{run_id}/{batch_id}.json` | 공개 기준 manifest |
| `rejected/{hash}.json` | 거부된 이벤트의 메타(원문 없음) |
| `weekly/{job_key}/…`, `weekly-commits/{job_key}.json` | Spark 주간 집계 결과 |

환경 루트는 `/paceon/prod`, `/paceon/dev`이며 날짜·사용자 파티션은 없다.

### 6.4 보관·삭제 정책

| 데이터 | 기획상 보관 | 현재 구현 |
|---|---|---|
| 심박 원본 시계열 | 90일 | 서버 DB·레이크에 삭제 작업 없음. 휴대폰은 서버 저장 확인 후 정리 |
| GPS 원본 좌표 | 180일 | 삭제 작업 없음 |
| 러닝 요약·심박 요약 | 계정 유지 기간 | 유지 |
| 뱃지 획득·진행 | 계정 유지 기간 | 유지 |
| 랭킹 진단·봉인 입력 | 주 종료 후 8주 | 이력 테이블 없음(현재 주 1행만) |
| 위치정보 확인자료 | 적용 대상이면 6개월 | 없음 |
| 탈퇴 계정 | 30일 안에 전체 삭제 | 비활성화만 함 |
| 기기의 러닝 기록 | (정책 없음) | 로그아웃·탈퇴 뒤에도 남음 |

---

## 7. 제약사항과 가정

- **플랫폼**: Android 휴대폰과 Wear OS 워치(Galaxy Watch 기준)만 지원한다. 두 앱을 같은 applicationId로 함께 설치하고 갱신한다.
- **인프라**: 서비스 서버 1대와 데이터 서버 1대(문서상 GCP)에 Docker Compose로 배포한다. Kafka·HDFS는 단일 노드라 고가용성이 아니다.
- **러닝 모델**: 수학·규칙 기반 순수 함수이며 머신러닝 학습이 없다.
- **시간대**: 랭킹·주간 추이·뱃지는 Asia/Seoul로 고정한다. 모델의 사용자 시간대도 현재는 UTC+9로 고정되어 있다.
- **외부 의존**: AI 해설은 SSAFY GMS를, Samsung Health 직접 연동은 삼성 파트너 승인을 전제로 한다.
- **음성**: 빌드 타임에 만들어 앱 업데이트로만 배포한다. 런타임 합성과 다른 목소리 대체를 하지 않는다.
- **분석 방법**: 이 문서는 정적 코드 분석 결과다. 실기기·실서버 동작과 성능을 보증하지 않는다.

---

## 8. 구현 현황 요약

**영역별 요구사항 상태** (본문 표에서 집계)

| 영역 | 요구사항 | ✅ 구현 | 🟡 부분 | 🔌 미연결 | 📝 계획 | ⚠️ 결정 필요 |
|---|---:|---:|---:|---:|---:|---:|
| 3.1 AUTH 인증·계정 | 7 | 5 | 2 | 0 | 0 | 0 |
| 3.2 USER 프로필·동의 | 9 | 4 | 2 | 0 | 2 | 1 |
| 3.3 ONB 앱 진입·온보딩·홈 | 7 | 5 | 1 | 0 | 1 | 0 |
| 3.4 TEST 초기 테스트·재테스트 | 10 | 7 | 1 | 1 | 0 | 1 |
| 3.5 STATE 러너 상태 | 6 | 4 | 2 | 0 | 0 | 0 |
| 3.6 PRES 목표 설정·처방 | 7 | 4 | 1 | 1 | 0 | 1 |
| 3.7 RUN 러닝 진행(휴대폰) | 11 | 8 | 2 | 0 | 1 | 0 |
| 3.8 WATCH 러닝 측정(워치) | 13 | 6 | 7 | 0 | 0 | 0 |
| 3.9 SYNC 워치↔휴대폰 동기화 | 6 | 5 | 1 | 0 | 0 | 0 |
| 3.10 UPLD 러닝 데이터 업로드·수신 | 11 | 8 | 2 | 0 | 1 | 0 |
| 3.11 ANLY 사후 분석(리포트 워커·러닝 모델) | 8 | 6 | 2 | 0 | 0 | 0 |
| 3.12 RPT 결과·리포트·RPE | 9 | 8 | 0 | 1 | 0 | 0 |
| 3.13 AIC AI 해설·다음 세션 제안 | 8 | 7 | 1 | 0 | 0 | 0 |
| 3.14 HIST 기록·주간 추이 | 7 | 3 | 2 | 1 | 1 | 0 |
| 3.15 RANK 주간 랭킹 | 7 | 5 | 1 | 0 | 1 | 0 |
| 3.16 BADGE 뱃지 | 6 | 4 | 1 | 0 | 1 | 0 |
| 3.17 CHAR 캐릭터·레벨 | 3 | 1 | 0 | 0 | 2 | 0 |
| 3.18 VOICE 음성 코칭·메트로놈 | 10 | 8 | 1 | 1 | 0 | 0 |
| 3.19 PHOTO 사진 꾸미기·경로 지도 | 4 | 4 | 0 | 0 | 0 | 0 |
| 3.20 HLTH 외부 건강 데이터 가져오기 | 4 | 3 | 1 | 0 | 0 | 0 |
| 3.21 SET 설정·안내 | 8 | 4 | 2 | 0 | 2 | 0 |
| 3.22 DATA 빅데이터 파이프라인 | 8 | 2 | 1 | 3 | 2 | 0 |
| 3.23 VBLD 음성 자산 빌드 | 10 | 6 | 2 | 0 | 0 | 2 |
| **기능 요구사항 합계** | 179 | 117 | 35 | 8 | 14 | 5 |
| 4.1 PERF 성능·시간 | 6 | 5 | 0 | 0 | 1 | 0 |
| 4.2 REL 신뢰성·데이터 무결성 | 8 | 5 | 3 | 0 | 0 | 0 |
| 4.3 SEC 보안 | 11 | 7 | 2 | 0 | 2 | 0 |
| 4.4 PRIV 개인정보·법적 요건 | 10 | 1 | 5 | 0 | 3 | 1 |
| 4.5 UX 사용성·접근성 | 9 | 8 | 1 | 0 | 0 | 0 |
| 4.6 COMP 호환성·플랫폼 | 4 | 4 | 0 | 0 | 0 | 0 |
| 4.7 PWR 전력 | 6 | 1 | 3 | 0 | 2 | 0 |
| 4.8 OPS 운영·배포·관측 | 8 | 2 | 3 | 0 | 3 | 0 |
| 4.9 MNT 유지보수·품질 | 5 | 2 | 3 | 0 | 0 | 0 |
| **비기능 요구사항 합계** | 67 | 35 | 20 | 0 | 11 | 1 |
| **전체** | 246 | 152 | 55 | 8 | 25 | 6 |

전체 246개 중 ✅ 구현은 152개(61%)이고, 🟡 부분까지 합치면 207개(84%)다.

**핵심 흐름별 연결 상태**

| 흐름 | 상태 | 설명 |
|---|---|---|
| 가입·프로필·동의 | ✅ | Google 로그인 → 온보딩 → 서버 저장까지 연결됨 |
| 초기 테스트 3회 → 러너 상태 | 🟡 | 측정·업로드·모델 초기화는 연결됨. 앱은 서버 판정 대신 기기 기록으로 진행을 판단함(D-03) |
| 목표 설정 → 처방 | 🔌 | 서버·모델은 구현됨. 앱 플래그가 기본으로 꺼져 있음(D-04) |
| 워치 측정 → 휴대폰 저장 | ✅ | 시작 동기화, 측정, 중복 없는 저장, 복원 |
| 업로드 → 분석 → 리포트 | ✅ | 배치·종료 선언·완결성 확인 → 워커 분석 → 리포트 조회 |
| AI 해설·다음 세션 제안 | 🟡 | 구현됨. 기능 플래그로 켜야 하고 404 처리 결함이 있음(B-01) |
| 주간 랭킹·뱃지 | 🟡 | 조회·마감·지급은 연결됨. 적격성·탈퇴자 처리가 빠짐(D-08) |
| 음성 안내 | ✅ | 음성팩 v4 내장, 상태·거리 안내 |
| 원문 레이크 적재 | ✅ | `run.raw` → HDFS |
| 주간 Spark 집계 | 🔌 | 코드는 있으나 입력·정기 실행이 없음 |
| 캐릭터 XP·레벨 | 📝 | 기획만 있음 |

---

## 9. 결정이 필요한 사항

코드와 기획이 서로 다르거나 정책이 정해지지 않은 항목이다. "검토 제안"은 작성자 의견이며 확정이 아니다.

| ID | 주제 | 현재 코드 | 기획·문서 | 영향 | 검토 제안 | 관련 |
|---|---|---|---|---|---|---|
| D-01 | 심박 비동의 사용자 | 초기화·처방·리포트·랭킹을 받지 못함 | GPS 러닝은 정상 이용 | 동의를 거부한 사용자는 핵심 기능 전체를 못 씀 | 동의 조건을 "심박 사용 여부"로 바꾸고 심박 없는 경로로 분석 | USER-07 |
| D-02 | 동의 구조 | 센서 동의 1개 = 서버 `heart_rate_consent` | 위치·심박·랭킹 공개를 각각 동의 | 위치정보법·민감정보 요건 | 분리 동의 API와 화면 추가 | USER-06~09, NFR-PRIV-01 |
| D-03 | 초기 테스트 완료 기준 | 앱: 기기 기록·시간·날짜 / 서버 등록: 세션 COMPLETED / 모델: 유효성 | 서버(모델) 판정 | 무효 회차가 앱에서 완료로 보임 | 앱이 `GET /api/test-runs/status`를 단일 기준으로 사용 | TEST-02, TEST-06 |
| D-04 | 처방 연동과 자유 러닝 | 앱 처방 플래그 기본 꺼짐, 자유 러닝 불가 | 자유 러닝과 목표 러닝 모두 제공 | 기본 빌드에서 일반 러닝을 할 수 없음 | 플래그 기본값을 켜고, 자유 러닝 지원 여부를 결정(지원하면 서버의 DAILY 처방 필수 조건 조정) | PRES-06, PRES-07 |
| D-05 | 회원 탈퇴 범위 | 비활성화·세션 폐기만, 재가입 불가 | 30일 안에 전체 삭제 | 개인정보 보호 의무 | 삭제 배치(30일)와 재가입 정책 정의 | AUTH-05, NFR-PRIV-04 |
| D-06 | 끝나지 않은 세션 | 종료 선언이 없으면 분석하지 않음 | 마지막 데이터 후 10분이면 timeout 종료 | 앱이 강제 종료되면 기록이 분석되지 않음 | 서버 timeout 종료 도입 또는 종료 선언 재전송 보장 | UPLD-09 |
| D-07 | RPE 수정 | 첫 숫자 고정(409) | 미결 | 잘못 누른 값을 고칠 수 없음 | 허용할지 결정(허용하면 재처리 연동) | RPT-02 |
| D-08 | 랭킹 적격성 | 1km 미만·수동 거리·GPS 저품질 포함, 0m 행·탈퇴자 포함 | 확정 보고 + 보상 적격 러닝만, 0m는 행 없음, 탈퇴 즉시 제거 | 공정성·개인정보 | `report_json.ranking.eligible` 적용, 0m·비활성 사용자 제외 | RANK-03, NFR-PRIV-05 |
| D-09 | 캐릭터 XP·레벨 | 없음(결과 화면 카드는 고정 문구) | 1m=1XP, 레벨 공식 | 결과 화면이 사실과 다르게 보임 | 구현 전까지 XP 카드 숨김 | CHAR-02, RPT-08 |
| D-10 | 음성 제작 규칙 | voice_06 1종, 수치 클립 1,282개, 조각 이어 재생 | CLAUDE.md: 음색 5종, 동적 수치·조각 이어붙이기 금지 | 음성 제작 기준이 둘 | CLAUDE.md를 현행(v4) 기준으로 갱신하거나 규칙에 맞게 재설계 | VBLD-04, VBLD-10 |
| D-11 | Kafka 이벤트 계약 | 백엔드 실제 형식(event_id는 헤더, reason `STREAM_COMPLETE`·`RPE_ARRIVED`) | 데이터팀 v2 스키마(event_id는 본문, reason `phone_ended`·`timeout`) | 파이프라인 소비자 호환 | 백엔드 실제 형식 기준으로 스키마 갱신 | 5.3 |
| D-12 | 외부 LLM 전송 | 러닝 요약·심박 값을 GMS로 전송 | 관련 문서 없음 | 제3자 제공·국외 이전 고지 | 처리방침·동의에 반영하고 전송 항목 최소화 | NFR-PRIV-06 |
| D-13 | DB 스키마 관리 | 핵심 DDL 없음, SQL 수동 적용 | (Flyway 브랜치 미병합) | 배포 재현성 | 마이그레이션 도구 도입 후 DDL을 저장소에서 관리 | NFR-OPS-05 |
| D-14 | 모델 입력값 공급 | 사용자 시간대 UTC+9, 노력 구간 시작 0으로 고정 | tz_offset_min·effort_start_s 전달 | 테스트 판정 정확도, 해외 사용자 주 경계 | 세션 등록 API에 두 값 추가 | ANLY-02, TEST-05 |
| D-15 | 기기 데이터와 계정 | 계정 구분 없음, 로그아웃 뒤에도 남음 | 계정 단위로 전환 | 계정 사이 기록이 섞임 | 로컬 DB를 계정별로 나누거나 로그아웃 때 정리 | UPLD-10, NFR-PRIV-08 |
| D-16 | 개인정보 처리방침 | 앱 안 문구가 실제와 다름, 공개 URL 없음 | 공개 URL과 정확한 항목 | 스토어 출시 차단 항목 | 실제 수집·전송 항목 기준으로 다시 쓰고 공개 URL 준비 | SET-05, NFR-PRIV-07 |

---

## 부록 A. 코드와 문서의 차이

본문은 코드 기준이다. 아래는 문서를 고치거나 팀이 결정해야 할 차이다.

| # | 항목 | 문서 | 코드(본문 기준) | 필요한 조치 |
|---|---|---|---|---|
| A-01 | API 버전·경로 | [00 문서 인덱스]·[01 통합기획서]·[10 클라이언트 경계]: HTTP 2.0.1, `/api/v2` | `/api/...`(openapi 1.0.0과 일치) | 인덱스 문서 갱신 |
| A-02 | AI API 계약 | [openapi.yaml]에 없음 | `/api/runs/{id}/comment`, `/api/suggestions/next` 구현 | openapi에 추가 |
| A-03 | 초기화 경로 | [02 러닝모델]: R1 실패·PAR-Q 양성이면 입문자 분기(R2·R3 생략, VDOT 28) | 3회 모두 필수, 입문자 분기·PAR-Q 없음 | 02·09 갱신 |
| A-04 | RPE 입력 | [12 종료후 흐름]: 말 5단계(2·4·6·8·10) 확정 | 숫자 0~10 11개 | 12 갱신 |
| A-05 | 원문 업로드 | [ingestion-contract]: `POST /chunks`, `POST /end` | `PUT batches`, `PUT stream-end`, `GET transfer-status` | 계약 갱신 |
| A-06 | 종료 판정 | 첫 ACTIVE 이후 ENDING, 종료 보고, 10분 timeout | stream-end 완결성만 | D-06 |
| A-07 | 워커 동작 | [02 러닝모델]·[05 빅데이터]·[13 워커 outbox]: `run.ended` 소비, 레이크 원문 | DB 5초 폴링, `run_chunks` 직접 읽기, 사용자 전체 재계산 | 02·05·13 갱신 |
| A-08 | `run.report.ready` | {run_id, user_id, algo_version, label} | {run_id, run_session_id, user_id, processed_at, report_status} | 스키마 갱신(D-11) |
| A-09 | 랭킹 | [04 랭킹]: 봉인 테이블, 보상 적격 러닝만, 가입 첫 주 TIER_1 | 사용자당 스냅샷 1행, 적격성 미적용, 첫 DAILY 뒤 참가 | 04를 [ranking-contract] 기준으로 갱신, D-08 |
| A-10 | 뱃지 상태·이벤트 | [11 뱃지]·badge-contract: LOCKED/EARNED/REVOKED, evaluationStatus, Kafka 발행 | 획득 여부·진행값만, 이벤트 없음 | 계약을 축소 반영하거나 구현 |
| A-11 | 리포트 응답 | [10 클라이언트 경계]: reward_status·badge_status·report_revision | 없음(앱이 reward_status를 고정값으로 채움) | 계약 정리, D-09 |
| A-12 | Data Layer | datalayer 스키마: `/paceon/v3`, RUN_CONTROL·ACK, 배치 메시지 | `/paceon/run/*`, 패킷 단위, 명령 ACK 없음 | 스키마 갱신 |
| A-13 | 워치 시작 방식 | [06 배터리]: 사용자가 워치에서 준비를 누른 뒤 명령 수신 | 휴대폰의 prepare가 워치 앱을 띄움 | 06 갱신 |
| A-14 | 테스트 시작 시점 | [02 러닝모델]: GPS 잠금 뒤 타이머 시작(effort_start_s) | 잠금 대기 없음, effort_start_s=0 | 코드 보완 또는 문서 수정(D-14) |
| A-15 | 동의 구조 | [01 통합기획서]: 위치·심박·랭킹 공개 분리 | 센서 동의 1개 | D-02 |
| A-16 | 회원 탈퇴 | [01 통합기획서]: 30일 안에 전체 삭제 | 비활성화만 | D-05 |
| A-17 | 음성팩 | [03 TTS]: 971클립, v3, 검수 전 | 1,290클립(경과 시간·구간 심박 추가), v4 approved | 03 갱신 |
| A-18 | 음성 제작 규칙 | [CLAUDE.md]: 음색 5종, 동적 수치·조각 이어붙이기 금지 | voice_06 1종, 수치 클립, 조각 이어 재생 | D-10 |
| A-19 | SDK·언어 버전 | [06 배터리]: 휴대폰 minSdk 26 / [01 통합기획서]: Java 21 | minSdk 29 / Java 17 | 06·01 갱신 |
| A-20 | 러닝 모드 | [run-modes]: 자유 러닝·목표 러닝 선택 카드 | 선택 카드 없음, 처방 목표만 | D-04 |
| A-21 | 온보딩 | [onboarding]: 만 나이, 항목 생략 가능, 단계별 보류 | 출생연도, 모든 항목 필수, 보류 없음 | 문서 갱신 |
| A-22 | 설정 | [settings]: 로그아웃·탈퇴·닉네임·Samsung Health "준비 중" | 모두 구현됨. 준비 중은 배터리 모드·자동 일시정지·위치정보 이용 내역뿐 | 문서 갱신 |
| A-23 | 상세 리포트 스플릿 | [service-features-navigation]: 상세 리포트에 1km 스플릿 | 1분 단위 그래프만(1km 스플릿은 랭킹용) | 결정 필요 |
| A-24 | 앱 안내 문구 | 동의 문구 "서버로 전송하지 않아요", 처리방침 "운영 서버에 저장하지 않음" | 원본 업로드, 서버 저장 | D-16 |
| A-25 | 모듈 README | `apps/watch/README.md`, `backend/api-app/README.md` | 이미 구현된 Data Layer·인증을 "후속 구현"으로 적음 | README 갱신 |

---

## 부록 B. 코드 분석 중 발견한 결함과 위험

정적 분석으로 찾은 항목이며 **(추정)**은 실행으로 확인하지 않았다. 심각도는 작성자 판단이다.

| # | 심각도 | 영역 | 내용 | 근거 | 권장 조치 |
|---|---|---|---|---|---|
| B-01 | 높음 | 백엔드 | `GET /api/runs/{id}/comment`에서 없는 러닝이나 남의 러닝을 조회하면 404 대신 500이 난다. AiCommentController가 러닝 예외 처리기의 적용 대상이 아니고, `RunApiException`은 공통 예외를 상속하지 않는다. | [RunExceptionHandler], [AiCommentReadService] | 처리기 적용 대상에 추가 |
| B-02 | 높음 | 배포 | 배포 환경에 `RUN_REPROCESS_TOPIC`이 주입되지 않고, 토픽 생성 목록에도 없으며, 브로커의 자동 생성이 꺼져 있다. 리포트가 나온 뒤 RPE를 입력하면 발행이 실패해 503 `REPROCESS_UNAVAILABLE`이 날 수 있다(추정). 워커는 DB 폴링으로 RPE를 반영하므로 이 발행은 필요하지 않다. | [compose.backend.yaml], [data prod compose] | 발행을 없애거나 토픽을 만들고 주입 |
| B-03 | 높음 | 모바일 | 기기 러닝 DB가 계정별로 나뉘지 않는다. 다른 계정으로 로그인하면 이전 계정이 아직 못 보낸 기록이 새 계정 토큰으로 올라갈 수 있다. | [running_controller.dart] | 계정별로 분리 |
| B-04 | 높음 | 분석 | 초기화 전에 러닝 하나가 대기 상태가 되면, 이후 회차가 모두 `WAITING_PRIOR_RUN`에 걸려 초기화가 영영 안 될 수 있다(추정). | [service_analysis.py] | 초기화 전 대기 규칙 보완 |
| B-05 | 중간 | 분석 | 결정적 오류도 상한 없이 계속 다시 시도한다. 사용자 이력이 250회를 넘으면 분석이 영구히 멈춘다. | [ServicePipeline], [ServiceInputs] | 재시도 상한·격리, 이력 한도 정책 |
| B-06 | 중간 | 워치 | 순번을 비동기로 저장해서, 비정상 종료 직후 같은 순번을 다시 쓰면 휴대폰이 뒤 패킷을 중복으로 보고 버릴 수 있다(추정). | [ExerciseSessionService.kt] | 순번 동기 저장 |
| B-07 | 중간 | 모바일 | 처방 생성 Idempotency-Key를 호출마다 새로 만들어, 재시도하면 처방이 중복될 수 있다. | [running_controller.dart] | 요청 단위로 키 재사용 |
| B-08 | 중간 | 랭킹 | 거리 랭킹에 0m 행이 포함되어 주 초에 모두 공동 1위가 될 수 있고, 탈퇴자가 계속 노출된다. | [RankingRepository] | 조회 조건 추가 |
| B-09 | 중간 | 분석 | `best_1km_pace`를 두 번 반올림해서 모델의 랭킹 값과 1초 차이가 날 수 있다. | [ServicePipeline], [report.py] | 반올림 1회로 통일 |
| B-10 | 중간 | 워치 | GPS 위치 잠금을 기다리지 않아 테스트 초반 거리가 부정확할 수 있다. | [ExerciseSessionService.kt] | 잠금 대기 또는 effort_start_s 전달 |
| B-11 | 중간 | 개인정보 | 동의 문구와 처리방침이 실제 동작(원본 업로드, Google 계정, 서버 저장)과 다르다. | [app_strings.dart], [privacy_policy_screen.dart] | 문구 수정(D-16) |
| B-12 | 중간 | 보안 | release 빌드를 debug 키로 서명한다. | [mobile build.gradle.kts] | 정식 서명 구성 |
| B-13 | 중간 | CI | running-model 테스트 152개를 CI에서 돌리지 않는다. 데이터 이미지 변경 감지 경로에 running-model이 빠져서, 모델 코드만 바꾸면 이미지를 다시 만들지 않는다. | [.gitlab-ci.yml], [data.yml (CI)] | CI 잡과 감지 경로 추가 |
| B-14 | 중간 | 운영 | 핵심 테이블 DDL이 저장소에 없다. API가 의존하는 워커 뷰·함수 SQL의 첫 줄은 "자동 적용 금지"다. | [worker-pipeline.sql] | 마이그레이션 도구(D-13) |
| B-15 | 낮음 | 모바일 | 러닝 화면은 구간명을 원시 코드(WU 등)로 보여주고, 처방 상세·리포트와 표기가 세 가지로 다르다. 다음 세션 제안은 서버 존 라벨("편함")을 그대로 보여준다. | [running_tab.dart], [prescription_detail_screen.dart], [run_report_strings.dart] | 표기 통일 |
| B-16 | 낮음 | 모바일 | 재테스트 준비 화면에 "0번의 테스트가 남았어요"가 뜬다. "닉네임를 알려주세요"처럼 조사가 틀린다. Health Connect 화면 제목이 "Samsung Health에 연결"이다. | [running_tab.dart], [profile_strings.dart], [health_connect_screen.dart] | 문구 수정 |
| B-17 | 낮음 | 워치 | 오류·미지원이 "러닝 준비" 화면으로 보인다. 심박 권한을 거부해도 "심박 측정 중"이 계속 뜬다. | [PaceOnWearScreen.kt] | 오류 화면 연결 |
| B-18 | 낮음 | 백엔드 | 추적 필터가 두 개라서 공통 오류 응답의 trace_id와 `X-Request-Id`가 다르다. | [TraceIdFilter], [RequestTraceFilter] | 하나로 통합 |
| B-19 | 낮음 | 모바일 | 서버 호출이 실패하면 로그아웃이 되지 않는다(오프라인 로그아웃 불가). | [auth_session.dart] | 기기 우선 로그아웃 |
| B-20 | 낮음 | 운영 | 데이터 서버 dev env 예시에 model-service 토큰·바인딩 키가 빠져 있다(compose에서는 필수). | [data dev compose] | 예시 보완 |

---

## 부록 C. 테스트 현황

테스트 코드 선언을 정적으로 센 값이며 실행 결과가 아니다.

| 구성 요소 | 테스트 파일 | 케이스 | CI 실행 | 주요 검증 |
|---|---:|---:|---|---|
| backend api-app | 88 | 약 450 | ✅(Redis·PostgreSQL 필요 테스트는 건너뜀, 추정) | 인증·보안 경로, 프로필 규칙, 러닝 수신·멱등성, 처방, 랭킹, 뱃지, AI 입력 조립(파이썬 기준 구현과 일치) |
| backend worker-app | 21 | 113(기본 실행 65) | 🟡 일부 | 파이프라인 원자성·재시도, 랭킹 스냅샷·주간 마감, 상태 계약 |
| data/model-service | 5 | 51 | ✅ | 분석 3회 필수, 처방 API, 랭킹 입력 |
| data/running-model | 12 | 152 | ❌ | 품질 필터, 테스트 판정, 처방 빌더, 컴플라이언스, 상태 갱신 |
| data/pipeline-tests | 7 | 74 | ✅(필수 13, skip 0) | 계약 거부 규칙, 레이크 중복·충돌, 장애 후 재시작, Spark 주 경계 |
| data/analysis-worker | 1 | 16 | ✅ | 이전 실험 워커 |
| 휴대폰 Flutter | 42 | 약 337(골든 43장) | 저장소 CI 잡 없음 | 온보딩, 홈, 러닝 상태 기계, 업로드, RPE, 사진, 랭킹, 설정 |
| 휴대폰 Kotlin | 12 | 54 | 저장소 CI 잡 없음 | 거리 안내 계산, 음성 서비스, 원본 정리, Room 저장소 |
| 워치 | 8 | 38 | 저장소 CI 잡 없음 | 시작 게이트, 제한 시간, 과속 판정, 움직임 판정, 하드웨어 키 |
| voice-build | 1 | 스크립트 방식 | ❌ | 한글 수사 변환 |

**자동 테스트가 없는 주요 영역**: 워치 운동 서비스·Data Layer 송수신, 휴대폰 Data Layer 수신·채널, Samsung Health·Health Connect 연동 본체, 음성 재생 포커스·우선순위, AI 해설 컨트롤러 웹 계층, 실제 Kafka 연동(API).

---

## 부록 D. 변경 이력

| 버전 | 날짜 | 내용 |
|---|---|---|
| v1.0 | 2026-09-23 | `develop` @ `2f054b9` 코드 분석으로 최초 작성 |
| v1.1 | 2026-09-25 | git으로 관리 시작. TEST-04·05, ANLY-07: 초기 테스트 정지 허용치 30초와 적용 시작 시각 반영(S15P21B210-217) |
| v1.2 | 2026-09-25 | TEST-04·05, ANLY-07: 정지 허용치 적용 시작 시각 제거, 모든 테스트 회차에 적용(S15P21B210-218) |
| v1.3 | 2026-09-26 | ANLY-04: 결과 그래프 전용 5초 시계열 `chart_series` 추가(S15P21B210-220) |
| v1.4 | 2026-09-26 | RPT-04: 5초 곡선·눈금 값 라벨, 그래프 위치(종료 직후 화면 포함), 누른 시점 값 표시 반영(S15P21B210-221·222) |

<!-- 링크 정의 (렌더링되지 않음) -->

[00 문서 인덱스]: ./PaceOn_기획서_v1.7.1/PaceOn_00_문서_인덱스.md
[01 통합기획서]: ./PaceOn_기획서_v1.7.1/PaceOn_01_최종_통합기획서.md
[02 러닝모델]: ./PaceOn_기획서_v1.7.1/PaceOn_02_러닝모델_서비스_기획서.md
[03 TTS]: ./PaceOn_기획서_v1.7.1/PaceOn_03_TTS_음성_리마인드_및_음성생성_통합설계서.md
[04 랭킹]: ./PaceOn_기획서_v1.7.1/PaceOn_04_캐릭터_주간랭킹_기획서.md
[05 빅데이터]: ./PaceOn_기획서_v1.7.1/PaceOn_05_빅데이터_분산처리_기획서.md
[06 배터리]: ./PaceOn_기획서_v1.7.1/PaceOn_06_배터리_전력최적화_기획서.md
[07 출시범위]: ./PaceOn_기획서_v1.7.1/PaceOn_07_개발일정_출시범위_기획서.md
[10 클라이언트 경계]: ./PaceOn_기획서_v1.7.1/PaceOn_10_아키텍처_전제_및_클라이언트_경계.md
[11 뱃지]: ./PaceOn_기획서_v1.7.1/PaceOn_11_뱃지_시스템_기획서.md
[12 종료후 흐름]: ./PaceOn_기획서_v1.7.1/PaceOn_12_러닝_종료후_흐름_기획서.md
[13 워커 outbox]: ./PaceOn_기획서_v1.7.1/PaceOn_13_워커_원문_outbox_직독_설계서.md
[openapi.yaml]: ./PaceOn_기획서_v1.7.1/contracts/openapi.yaml
[ranking-contract]: ./PaceOn_기획서_v1.7.1/contracts/ranking-contract.md
[ingestion-contract]: ./PaceOn_기획서_v1.7.1/contracts/ingestion-contract.md
[badge-catalog.json]: ./PaceOn_기획서_v1.7.1/contracts/badge-catalog.json
[service-features-navigation]: ./architecture/service-features-navigation-2026-09-15.md
[ai-comment-plan]: ./architecture/ai-comment-plan-2026-09-22.md
[ai-comment-io-spec]: ./architecture/ai-comment-io-spec.md
[mobile-running-v1]: ./architecture/mobile-running-v1.md
[pipeline-plan]: ./architecture/pipeline-plan-2026-09-18.md
[onboarding]: ./architecture/onboarding-2026-09-15.md
[settings]: ./architecture/settings-2026-09-15.md
[run-modes]: ./architecture/run-modes-time-limit-2026-09-15.md
[samsung-health-direct]: ./architecture/samsung-health-direct-2026-09-15.md
[feature-spec-device-audit]: ./qa/feature-spec-device-audit-2026-09-16.md
[BACKEND_Convention]: ./conventions/BACKEND_Convention.md
[CLAUDE.md]: ../CLAUDE.md

[AuthController]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/controller/AuthController.java
[AuthConfiguration]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/config/AuthConfiguration.java
[GoogleAuthService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/service/GoogleAuthService.java
[RefreshAuthService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/service/RefreshAuthService.java
[LogoutAuthService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/service/LogoutAuthService.java
[JwtTokenProvider]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/token/JwtTokenProvider.java
[RefreshTokenStore]: ../backend/api-app/src/main/java/com/isixs/paceon/api/auth/token/RefreshTokenStore.java
[UserController]: ../backend/api-app/src/main/java/com/isixs/paceon/api/user/controller/UserController.java
[UserProfileService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/user/service/UserProfileService.java
[WithdrawUserService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/user/service/WithdrawUserService.java
[ActiveUserFilter]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/security/ActiveUserFilter.java
[SecurityConfiguration]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/config/SecurityConfiguration.java
[ErrorCode]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/exception/ErrorCode.java
[GlobalExceptionHandler]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/exception/GlobalExceptionHandler.java
[TraceIdFilter]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/filter/TraceIdFilter.java
[RequestTraceFilter]: ../backend/api-app/src/main/java/com/isixs/paceon/api/common/tracing/RequestTraceFilter.java
[TestRunStatusService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/testrun/service/TestRunStatusService.java
[InitialTestReadinessService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/testrun/service/InitialTestReadinessService.java
[RunService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunService.java
[RunBatchService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunBatchService.java
[RunBatchParser]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunBatchParser.java
[RunStreamEndService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunStreamEndService.java
[RunCompletionService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunCompletionService.java
[RunTransferStatusService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunTransferStatusService.java
[RunPhoneEventService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunPhoneEventService.java
[RunRpeService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunRpeService.java
[RunRawRelayRecoveryTask]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunRawRelayRecoveryTask.java
[RunEndedRecoveryTask]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/service/RunEndedRecoveryTask.java
[RunApiException]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/exception/RunApiException.java
[RunExceptionHandler]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/exception/RunExceptionHandler.java
[KafkaRunRawPublisher]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/messaging/KafkaRunRawPublisher.java
[KafkaRunEndedPublisher]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/messaging/KafkaRunEndedPublisher.java
[KafkaRunReprocessPublisher]: ../backend/api-app/src/main/java/com/isixs/paceon/api/running/messaging/KafkaRunReprocessPublisher.java
[RunnerStateService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/runnerstate/service/RunnerStateService.java
[PrescriptionCreationService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/prescription/service/PrescriptionCreationService.java
[PrescriptionQueryService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/prescription/service/PrescriptionQueryService.java
[PrescriptionModelClient]: ../backend/api-app/src/main/java/com/isixs/paceon/api/prescription/client/PrescriptionModelClient.java
[RunReportService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/report/service/RunReportService.java
[RunListService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/report/service/RunListService.java
[WeeklyReportService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/report/service/WeeklyReportService.java
[WeeklyRankingService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/ranking/service/WeeklyRankingService.java
[RankingRepository]: ../backend/domain/src/main/java/com/isixs/paceon/domain/ranking/repository/RankingRepository.java
[BadgeAwardService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/badge/service/BadgeAwardService.java
[BadgeEvaluator]: ../backend/api-app/src/main/java/com/isixs/paceon/api/badge/service/BadgeEvaluator.java
[BadgeService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/badge/service/BadgeService.java
[RunBadgeService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/badge/service/RunBadgeService.java
[BadgeAwardKafkaConfiguration]: ../backend/api-app/src/main/java/com/isixs/paceon/api/badge/messaging/BadgeAwardKafkaConfiguration.java
[badge-catalog-seed.sql]: ../backend/api-app/src/main/resources/db/badge-catalog-seed.sql
[AiCommentListener]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/messaging/AiCommentListener.java
[AiCommentService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/AiCommentService.java
[AiCommentReadService]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/AiCommentReadService.java
[CommentInputBuilder]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/CommentInputBuilder.java
[CommentResponseValidator]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/CommentResponseValidator.java
[CommentGenerator]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/CommentGenerator.java
[GmsClient]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/client/GmsClient.java
[GmsProperties]: ../backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/client/GmsProperties.java
[system_v0.1.txt]: ../backend/api-app/src/main/resources/aicomment/system_v0.1.txt
[application.yml (api)]: ../backend/api-app/src/main/resources/application.yml

[ServicePipeline]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServicePipeline.java
[ServiceInputs]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceInputs.java
[ServiceModelClient]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceModelClient.java
[ServiceStateContract]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceStateContract.java
[ServiceWorkerConfiguration]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceWorkerConfiguration.java
[ReportOutbox]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ReportOutbox.java
[RankingSnapshotService]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/RankingSnapshotService.java
[RankingWeekCloseService]: ../backend/worker-app/src/main/java/com/isixs/paceon/worker/service/RankingWeekCloseService.java
[worker-pipeline.sql]: ../backend/worker-app/src/main/resources/db/worker-pipeline.sql

[server.py]: ../data/model-service/paceon_model_service/server.py
[service_analysis.py]: ../data/model-service/paceon_model_service/service_analysis.py
[ranking_inputs.py]: ../data/model-service/paceon_model_service/ranking_inputs.py
[model config.py]: ../data/running-model/src/running_model/config.py
[test_model.py]: ../data/running-model/src/running_model/test_model.py
[session_builder.py]: ../data/running-model/src/running_model/session_builder.py
[post_run.py]: ../data/running-model/src/running_model/post_run.py
[compliance.py]: ../data/running-model/src/running_model/compliance.py
[condition.py]: ../data/running-model/src/running_model/condition.py
[quality.py]: ../data/running-model/src/running_model/quality.py
[report.py]: ../data/running-model/src/running_model/report.py
[versioning.py]: ../data/running-model/src/running_model/versioning.py

[raw.py (kafka)]: ../data/kafka/paceon_kafka/raw.py
[raw_lake.py]: ../data/hadoop/paceon_hadoop/raw_lake.py
[summary_lake.py]: ../data/hadoop/paceon_hadoop/summary_lake.py
[storage.py]: ../data/hadoop/paceon_hadoop/storage.py
[raw_run.py]: ../data/pipeline-common/paceon_contracts/raw_run.py
[paceon_observability]: ../data/pipeline-common/paceon_observability/__init__.py
[weekly.py]: ../data/spark/paceon_spark/weekly.py
[publication.py]: ../data/spark/paceon_spark/publication.py

[compose.backend.yaml]: ../infrastructure/service-server/compose.backend.yaml
[compose.worker.yaml]: ../infrastructure/service-server/compose.worker.yaml
[platform compose]: ../infrastructure/data-server/platform/compose.yaml
[data prod compose]: ../infrastructure/data-server/prod/compose.yaml
[data dev compose]: ../infrastructure/data-server/dev/compose.yaml
[deploy-data.sh]: ../infrastructure/data-server/scripts/deploy-data.sh
[.gitlab-ci.yml]: ../.gitlab-ci.yml
[backend.yml (CI)]: ../.gitlab/ci/backend.yml
[data.yml (CI)]: ../.gitlab/ci/data.yml

[audio_policy.yaml]: ../models/voice-build/config/audio_policy.yaml
[models.yaml]: ../models/voice-build/config/models.yaml
[personas.yaml]: ../models/voice-build/config/personas.yaml
[script_bank.yaml]: ../models/voice-build/scripts/script_bank.yaml
[voice config.py]: ../models/voice-build/src/config.py
[design.py]: ../models/voice-build/src/design.py
[plan.py]: ../models/voice-build/src/plan.py
[synthesize.py]: ../models/voice-build/src/synthesize.py
[audio.py]: ../models/voice-build/src/audio.py
[normalize.py]: ../models/voice-build/src/normalize.py
[verify.py]: ../models/voice-build/src/verify.py
[manifest.py]: ../models/voice-build/src/manifest.py
[encode.py]: ../models/voice-build/src/encode.py

[main.dart]: ../apps/mobile/lib/main.dart
[app.dart]: ../apps/mobile/lib/app.dart
[running_controller.dart]: ../apps/mobile/lib/controllers/running_controller.dart
[auth_session.dart]: ../apps/mobile/lib/services/auth_session.dart
[paceon_api_client.dart]: ../apps/mobile/lib/services/paceon_api_client.dart
[openapi_running_api.dart]: ../apps/mobile/lib/services/openapi_running_api.dart
[running_uploader.dart]: ../apps/mobile/lib/services/running_uploader.dart
[initial_test_progress.dart]: ../apps/mobile/lib/services/initial_test_progress.dart
[api_home_repository.dart]: ../apps/mobile/lib/services/api_home_repository.dart
[local_home_repository.dart]: ../apps/mobile/lib/services/local_home_repository.dart
[api_onboarding_repository.dart]: ../apps/mobile/lib/services/api_onboarding_repository.dart
[api_sensor_consent_repository.dart]: ../apps/mobile/lib/services/api_sensor_consent_repository.dart
[run_history_repository.dart]: ../apps/mobile/lib/services/run_history_repository.dart
[wear_sync_service.dart]: ../apps/mobile/lib/services/wear_sync_service.dart
[running_audio_settings.dart]: ../apps/mobile/lib/services/running_audio_settings.dart
[running_session.dart]: ../apps/mobile/lib/models/running_session.dart
[profile_field.dart]: ../apps/mobile/lib/models/profile_field.dart
[app_strings.dart]: ../apps/mobile/lib/l10n/app_strings.dart
[run_report_strings.dart]: ../apps/mobile/lib/l10n/run_report_strings.dart
[profile_strings.dart]: ../apps/mobile/lib/l10n/profile_strings.dart
[onboarding_splash_screen.dart]: ../apps/mobile/lib/screens/onboarding_splash_screen.dart
[onboarding_screen.dart]: ../apps/mobile/lib/screens/onboarding_screen.dart
[home_screen.dart]: ../apps/mobile/lib/screens/home_screen.dart
[initial_test_screen.dart]: ../apps/mobile/lib/screens/initial_test_screen.dart
[initial_test_completion_screen.dart]: ../apps/mobile/lib/screens/initial_test_completion_screen.dart
[running_tab.dart]: ../apps/mobile/lib/screens/running_tab.dart
[running_goal_sheet.dart]: ../apps/mobile/lib/screens/running/running_goal_sheet.dart
[prescription_detail_screen.dart]: ../apps/mobile/lib/screens/running/prescription_detail_screen.dart
[run_completion_screen.dart]: ../apps/mobile/lib/screens/running/run_completion_screen.dart
[run_history_list_screen.dart]: ../apps/mobile/lib/screens/running/run_history_list_screen.dart
[run_history_detail_screen.dart]: ../apps/mobile/lib/screens/running/run_history_detail_screen.dart
[imported_run_detail_screen.dart]: ../apps/mobile/lib/screens/running/imported_run_detail_screen.dart
[ranking_screen.dart]: ../apps/mobile/lib/screens/ranking_screen.dart
[my_page_screen.dart]: ../apps/mobile/lib/screens/my_page_screen.dart
[badge_screen.dart]: ../apps/mobile/lib/screens/badge_screen.dart
[settings_screen.dart]: ../apps/mobile/lib/screens/settings_screen.dart
[profile_screen.dart]: ../apps/mobile/lib/screens/profile_screen.dart
[privacy_policy_screen.dart]: ../apps/mobile/lib/screens/privacy_policy_screen.dart
[running_basis_screen.dart]: ../apps/mobile/lib/screens/running_basis_screen.dart
[samsung_health_screen.dart]: ../apps/mobile/lib/screens/samsung_health_screen.dart
[health_connect_screen.dart]: ../apps/mobile/lib/screens/health_connect_screen.dart
[run_photo_editor.dart]: ../apps/mobile/lib/screens/run_photo_editor.dart
[sensor_consent_dialog.dart]: ../apps/mobile/lib/screens/sensor_consent_dialog.dart
[adaptive_shell.dart]: ../apps/mobile/lib/widgets/adaptive_shell.dart
[rpe_card.dart]: ../apps/mobile/lib/widgets/running/rpe_card.dart
[run_ai_comment_card.dart]: ../apps/mobile/lib/widgets/running/run_ai_comment_card.dart
[run_analysis_panel.dart]: ../apps/mobile/lib/widgets/running/run_analysis_panel.dart
[run_analysis_content.dart]: ../apps/mobile/lib/widgets/running/run_analysis_content.dart
[run_report_charts.dart]: ../apps/mobile/lib/widgets/running/run_report_charts.dart
[run_route_card.dart]: ../apps/mobile/lib/widgets/running/run_route_card.dart
[run_summary_card.dart]: ../apps/mobile/lib/widgets/running/run_summary_card.dart

[mobile build.gradle.kts]: ../apps/mobile/android/app/build.gradle.kts
[mobile AndroidManifest.xml]: ../apps/mobile/android/app/src/main/AndroidManifest.xml
[mobile MainActivity.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/MainActivity.kt
[RunningAudioService.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningAudioService.kt
[DistanceReminderGate.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/DistanceReminderGate.kt
[RunningVoicePack.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningVoicePack.kt
[RunningVoicePlayer.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningVoicePlayer.kt
[RunningMetronome.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningMetronome.kt
[VoicePlaybackJournal.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/VoicePlaybackJournal.kt
[mobile WearDataLayerListenerService.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/WearDataLayerListenerService.kt
[WearRunRepository.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/WearRunRepository.kt
[WearSyncContract.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/WearSyncContract.kt
[RunRawCleanupPolicy.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/RunRawCleanupPolicy.kt
[SamsungHealthBridge.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/health/SamsungHealthBridge.kt
[HealthConnectBridge.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/health/HealthConnectBridge.kt
[RunPhotoBridge.kt]: ../apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/media/RunPhotoBridge.kt

[watch build.gradle.kts]: ../apps/watch/app/build.gradle.kts
[watch MainActivity.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/MainActivity.kt
[HardwareRunControls.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/HardwareRunControls.kt
[ExerciseSessionService.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/ExerciseSessionService.kt
[ActiveRunDuration.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/ActiveRunDuration.kt
[MovementDetector.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/MovementDetector.kt
[RawObservationBuilder.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/RawObservationBuilder.kt
[RunStartGate.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/RunStartGate.kt
[RunTimeLimit.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/RunTimeLimit.kt
[RunningSpeedGuard.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/health/RunningSpeedGuard.kt
[WearDataLayerClient.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/sync/WearDataLayerClient.kt
[watch WearDataLayerListenerService.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/sync/WearDataLayerListenerService.kt
[PaceOnWearScreen.kt]: ../apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/ui/PaceOnWearScreen.kt

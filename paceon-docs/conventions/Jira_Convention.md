# Jira_Convention

# Jira Ground Rule v1.1

> 이 문서는 팀이 Jira와 Git을 **하나의 흐름**으로 관리하기 위한 공통 규칙이다.
모든 규칙의 목적은 단 하나 — **Story를 팀의 공통 언어로 만드는 것**.
> 

---

## 0. 핵심 규칙 10가지 (이것만 외운다)

| # | 규칙 |
| --- | --- |
| 1 | Jira는 **Epic과 Story만** 사용한다. (Task / Sub-task 사용 안 함) |
| 2 | Epic은 **서비스의 큰 도메인/기능 영역**으로 관리한다. |
| 3 | Story는 **하나의 독립적인 개발·검증 단위**로 작성한다. |
| 4 | Story Point는 초기 기준 **1 SP ≈ 1시간**으로 산정한다. |
| 5 | Story는 원칙적으로 **5 SP 이하**로 작성한다. |
| 6 | 하나의 Story에는 **하나의 Branch**만 생성한다. |
| 7 | 하나의 Story는 **하나의 MR**로 develop에 반영한다. |
| 8 | Branch와 MR에는 반드시 **Jira Issue Key**를 포함한다. |
| 9 | MR 생성 시 `IN REVIEW`, develop Merge + 검증 완료 시 `DONE`으로 변경한다. |
| 10 | 일반 작업은 `develop`으로, Hotfix만 예외적으로 `master`로 반영한다. |

---

## 1. 기본 원칙

### 1.1 Jira와 Git의 역할 분리

| 도구 | 책임 |
| --- | --- |
| **Jira** | 작업의 **목적과 범위**를 관리한다. ("무엇을 완성하는가") |
| **Git** | **코드 변경**을 관리한다. ("어떤 파일을 어떻게 바꿨는가") |
| **MR** | **변경 내용과 검증 결과**를 관리한다. ("무엇을 바꿨고 어떻게 검증했는가") |

### 1.2 1 : 1 : 1 원칙

```
Jira Story 1개  =  Git Branch 1개  =  MR 1개
```

이 원칙 하나로 `Jira → Branch → Commit → MR`의 추적성이 유지된다.

### 1.3 전체 흐름

```
Epic → Story → Branch → Commit → MR → develop → 검증 → master
```

---

## 2. 이슈 체계

팀은 **Epic과 Story 2단계만** 사용한다.

```
Epic
 └── Story
```

Task, Sub-task는 사용하지 않는다. 계층이 깊어질수록 Jira와 Git의 대응 관계가 깨지기 때문이다.

### 2.1 Epic

Epic은 **"어느 영역의 일을 하는가"** 를 나타낸다. 개별 개발 작업이 아니다.

**권장 네이밍** — 상위 도메인 수준으로 간결하게

```
회원 / 상품 / 주문 / 결제 / 검색 / 추천 / 관리자
```

서비스 특성상 의미를 명확히 해야 한다면 `회원 관리`, `추천 시스템`, `관리자 운영` 처럼 작성해도 좋다.

**Epic으로 만들면 안 되는 것** (전부 Story 수준이다)

| ❌ Epic으로 부적절 | 이유 |
| --- | --- |
| 로그인 / 회원가입 | 하나의 기능 단위 → Story |
| 로그인 API 개발 | 구현 작업 → Story |
| 상품 상세 페이지 구현 | 구현 작업 → Story |
| JWT 구현 | 기술 작업 → Story |

### 2.2 Story

Story는 **"그 영역에서 무엇을 완성하는가"** 를 나타내며, 하나의 독립적인 개발 목표를 가진다.

**권장 형태**

```
사용자는 ~할 수 있다.
```

예시

- 사용자는 이메일과 비밀번호로 로그인할 수 있다.
- 사용자는 상품을 검색할 수 있다.
- 사용자는 주문 내역을 조회할 수 있다.

**기술 작업**은 억지로 사용자 문장으로 바꾸지 않는다. 독립적으로 완료·검증할 수 있다면 그대로 Story로 만든다.

- JWT 기반 인증을 적용할 수 있다.
- 추천 데이터 수집 파이프라인을 구축할 수 있다.
- CI에서 Backend 테스트를 자동 실행할 수 있다.

### 2.3 Story 분리 기준

아래 중 **하나라도 해당하면 Story를 분리**한다.

- [ ]  하나의 Branch에서 관리하기 어렵다.
- [ ]  하나의 MR로 리뷰하기 어렵다.
- [ ]  완료 조건이 여러 개의 독립적인 기능으로 나뉜다.
- [ ]  Story Point가 5를 초과한다.
- [ ]  서로 독립적으로 배포/검증할 수 있다.

---

## 3. Story Point

Story Point는 작업의 **상대적 크기**를 나타낸다. 실제 시간 기록 용도로 사용하지 않는다.

> 팀 초기 기준: **1 SP ≈ 1시간의 작업량**
> 

| Point | 기준 | 조치 |
| --- | --- | --- |
| 1 | 매우 작은 작업 |  |
| 2 | 작은 작업 |  |
| 3 | 일반적인 작업 |  |
| 4 | 다소 큰 작업 |  |
| 5 | 큰 편이지만 허용되는 Story |  |
| 6~7 |  | 분할 검토 |
| 8 이상 |  | **반드시 분할** |

**분할 예시**

```
❌ 상품 검색 및 필터 기능 구현 — 8 SP

⭕ 상품 검색 기능 구현        — 3 SP
⭕ 검색 결과 필터링 기능 구현  — 2 SP
```

---

## 4. Git 연동 규칙

### 4.1 Branch — Story 하나당 Branch 하나

Jira Issue Key를 Branch에 그대로 포함시켜 연결한다.

```
<type>/<Jira Key>-<kebab-case-description>
```

**예시**

```
Jira:  S15P21B210-123  사용자는 이메일로 로그인할 수 있다.
Git:   feat/S15P21B210-123-user-login
```

| Story 성격 | Branch Type | 예시 |
| --- | --- | --- |
| 기능 | `feat/` | `feat/S15P21B210-123-user-login` |
| 버그 수정 | `fix/` | `fix/S15P21B210-124-token-expiry` |
| 리팩터링 | `refactor/` | `refactor/S15P21B210-125-auth-module` |
| 문서 | `docs/` | `docs/S15P21B210-126-api-guide` |
| 긴급 수정 | `hotfix/` | `hotfix/S15P21B210-127-payment-error` |

**한 Branch에서 여러 Story를 작업하지 않는다.**

```
❌ feat/S15P21B210-123-user
   └── 회원가입 + 로그인 + 프로필 수정을 한 번에 처리

⭕ feat/S15P21B210-123-signup
   feat/S15P21B210-124-login
   feat/S15P21B210-125-profile
```

Branch를 쪼개야 Jira 상태와 Git 상태가 일치한다.

### 4.2 Commit

기존 GIT_Convention규칙을 그대로 사용한다.

```
<type>: <subject>
<type>(scope): <subject>
```

Commit은 **의미 있는 최소 변경 단위**로 작게 쪼갠다.
따라서 **Story는 하나여도 Commit은 여러 개일 수 있다.**

```
S15P21B210-123 로그인
├── feat(auth): 로그인 API 구현
├── feat(auth): JWT 발급 구현
└── test(auth): 로그인 테스트 추가
```

### 4.3 MR — Story 단위로 생성

```
Story 1개 → Branch 1개 → MR 1개 → develop
```

**MR 제목**

```
[S15P21B210-123] 로그인 기능 구현
```

**MR 본문에 포함할 항목**

- 관련 Jira Key
- 무엇을 변경했는지
- 왜 변경했는지
- 영향받는 화면 / API / DB / Event
- 테스트 결과
- 리뷰어가 확인할 사항

---

## 5. Workflow와 Jira Status

```
TODO → IN PROGRESS → IN REVIEW → DONE
              ↓
           BLOCKED   (필요 시)
```

| Status | 의미 | 전환 시점 |
| --- | --- | --- |
| **TODO** | Story가 생성되었고 아직 개발 전 | Story 생성 |
| **IN PROGRESS** | 담당자가 Story를 맡고 Branch를 생성한 상태 | Branch 생성 시 |
| **IN REVIEW** | MR이 생성되어 리뷰 중인 상태 | **MR 생성 시** |
| **DONE** | develop Merge + 검증까지 완료한 상태 | **검증 완료 시** |
| BLOCKED | 외부 의존 등으로 진행 불가한 상태 | 필요 시 |

### ⚠️ MR을 생성했다고 DONE으로 바꾸지 않는다

```
코드 작성 완료 → MR 생성 → IN REVIEW → 리뷰 승인
   → develop Merge → 테스트/검증 → DONE
```

> **"코드 작성 완료" ≠ "Story 완료"**
> 

---

## 6. Definition of Done

Story를 `DONE`으로 변경하려면 아래를 모두 만족해야 한다.

**개발**

- [ ]  Story 요구사항을 구현했다.
- [ ]  필요한 테스트를 수행했다.
- [ ]  기존 기능에 대한 영향을 확인했다.
- [ ]  비밀정보가 포함되지 않았다.

**Git**

- [ ]  작업 Branch에서 작업했다.
- [ ]  최신 develop을 반영했다.
- [ ]  MR을 생성했다.
- [ ]  리뷰를 완료했다.
- [ ]  develop에 Merge되었다.

**검증**

- [ ]  해당 기능이 정상적으로 동작한다.
- [ ]  주요 사용자 흐름을 검증했다.
- [ ]  필요한 문서가 업데이트되었다.

---

## 7. Story 완료와 Release는 구분한다

```
[ Story Done ]                    [ Release ]
Story                             develop
 ↓ MR 승인                          ↓ 전체 CI
 ↓ develop Merge                    ↓ 단위/통합 테스트
 ↓ 기능 검증                         ↓ 스모크 테스트
DONE                              master 승격
```

> Story가 DONE이라고 해서 master에 배포된 것은 아니다.
> 

---

## 8. 예외: Hotfix

운영 중 긴급 문제에 한해 일반 Story와 다른 흐름을 허용한다.

```
Jira Bug/Story
      ↓
hotfix/S15P21B210-xxx-description
      ↓
master
      ↓
develop 재반영
```

Hotfix만 예외적으로 `Story → hotfix Branch → master`를 허용하며, master 반영 후 **동일 변경을 develop에도 반드시 반영**한다.

---

## 9. Jira에서 하지 않는 것

Jira에 Git의 상세 구현 내용을 중복 작성하지 않는다.

```
❌ Jira 설명란
   UserService.java의 login() 메서드에서
   JWT Filter를 호출하도록 수정하고...

⭕ Jira
   사용자는 이메일과 비밀번호로 로그인할 수 있다.
```

구현 상세는 Commit과 MR에서 관리한다. **각 도구의 책임을 분리한다.**

---

## 10. 최종 개발 Workflow

```
① Epic 확인
② Story 생성
③ Story Point 산정
④ 5 SP 초과 여부 확인 → 초과 시 분할
⑤ Branch 생성
⑥ Jira → IN PROGRESS
⑦ 개발 / Commit
⑧ 최신 develop 반영
⑨ 테스트
⑩ MR 생성
⑪ Jira → IN REVIEW
⑫ Code Review
⑬ develop Merge
⑭ 검증
⑮ Jira → DONE
```

---

## 부록. 전체 구조 한눈에 보기

```
                    ┌──────────────┐
                    │     Epic     │   어디를 개발하는가
                    │   큰 도메인    │
                    └──────┬───────┘
                           │
                    ┌──────▼───────┐
                    │    Story     │   무엇을 완성하는가
                    │  최대 5 SP    │
                    └──────┬───────┘
                           │ 1 : 1
                    ┌──────▼───────┐
                    │    Branch    │   어떻게 개발하는가
                    │ Jira Key 포함 │
                    └──────┬───────┘
                           │
                    ┌──────▼───────┐
                    │   Commits    │   작은 변경 단위
                    └──────┬───────┘
                           │
                    ┌──────▼───────┐
                    │      MR      │   결과를 어떻게 통합하는가
                    │   1 Story    │
                    └──────┬───────┘
                           ▼
                       develop
                           │  통합 / 검증
                           ▼
                        master
```

| 역할 | Story를 이렇게 사용한다 |
| --- | --- |
| 기획 | Story를 보고 범위를 파악한다 |
| 개발자 | Story의 Branch를 만든다 |
| 리뷰어 | Story의 MR을 리뷰한다 |
| QA / 팀 | Story의 완료 조건을 검증한다 |
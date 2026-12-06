# PaceOn 빅데이터 분산 파이프라인 설계 v0.2

> 작성일: 2026-09-11 · 검토한 저장소: `5b288f6`
> 배치 제약: 사용자 확인에 따라 서버 A·B, 총 2대
> 상태: 구현을 위한 권장 설계. 실제 서버 사양·부하 성능·장애 복구 성능은 미측정
> 통합 기획 v1.7.1과 기존 파이프라인 v0.1을 참고하고 현재 모델 코드·DDL을 추가 대조했다. 기획 원본과 구현 코드는 변경하지 않았다.

## 1. 먼저 결정할 전체 방향

**Kafka로 수집과 처리를 분리하고, HDFS에 원본을 Parquet로 보관한다. 러닝이 끝나면 Python 워커가 기존 `running_model`로 리포트를 계산하고 PostgreSQL에 확정한다. Spark는 누적 데이터의 집계·파일 통합·대량 재처리를 맡는다.**

사용자가 러닝 중 듣는 코칭은 폰에 저장된 음성 클립으로 재생한다. 서버가 매초 모델을 호출하거나 Spark 배치가 끝날 때까지 러닝 리포트를 기다리는 구조로 만들지 않는다.

| 처리 경로 | 시작 시점 | 완료 결과 | 주 도구 |
|---|---|---|---|
| 처방 요청 | 사용자가 존·가용 시간을 선택 | 실행할 처방과 구간 표 | Spring API, Python 계산 서비스, PostgreSQL |
| 원본 수집 | 러닝 중 폰이 chunk 업로드 | 서버 receipt, 레이크 원본 가용 | PostgreSQL outbox, Kafka, 원본 적재 서비스, HDFS/Parquet |
| 개별 러닝 분석 | 종료·timeout·RPE·늦은 chunk | 리포트, 러너 상태, 후속 보상 예약 | Kafka, 작업 원장, Python 분석 워커, PostgreSQL |
| 누적 데이터 분석 | 주기 실행·버전 변경·삭제 요청 | 품질 통계, 통합 파일, 새 버전 검산 결과 | Spark, HDFS/Parquet, 작업 스케줄러 |
| 실시간 운영 분석 | 수집 이상을 수초~수십 초 내 집계할 필요가 생김 | 지연·중복·수신량 추세 | Flink 선택 도입, 운영용 결과 저장 |

여기서 **원본을 계속 받아 저장하는 것**과 **운동 결과를 실시간 확정하는 것**은 별개다. 초기에는 전자와 종료 후 분석만으로 제품 흐름을 구현할 수 있다.

## 2. 근거와 현재 구현 상태

### 2.1 무엇을 확인했는가

| 자료 | 설계에 반영한 내용 |
|---|---|
| [빅데이터 분산처리 기획서 05번](../PaceOn_기획서_v1.7.1/PaceOn_05_빅데이터_분산처리_기획서.md) | 수신·outbox·레이크·워커·A/B/C 저장·재처리·삭제 경계 |
| [기존 파이프라인 설계 v0.1](../PaceOn_기획서_v1.7.1/PaceOn_빅데이터_파이프라인_설계서_v0.1.md) | 사용자 여정, ACK 구분, 팀 소유, 미결 사항 |
| [클라이언트·서버 경계 10번](../PaceOn_기획서_v1.7.1/PaceOn_10_아키텍처_전제_및_클라이언트_경계.md) | Kotlin/Flutter 책임, 서버 2대, 폴링, 종료 감지 |
| [수신 계약](../PaceOn_기획서_v1.7.1/contracts/ingestion-contract.md), [모델 통합 계약](../PaceOn_기획서_v1.7.1/contracts/model-integration-contract.md) | 멱등 키, 버전, 원본 가용성, 상태 세대 |
| [모델 서비스 가이드](../../data/running-model/docs/running_model_service_guide.md) | 모델 기능·입력·출력, 테스트/일반 러닝 구분 |
| [저장 설계 v0.3](../../data/running-model/docs/running_data_storage_design_v0.3.md), [실제 DDL](../../data/running-model/sql/schema.sql) | 현재 21개 테이블, 원본/파생/표시 저장, 빠진 운영 구조 |
| [모델 오케스트레이터](../../data/running-model/src/running_model/pipeline.py) | 실제 함수와 반환 Row, I/O가 없는 계산 패키지 |
| [백엔드 README](../../backend/README.md), [Gradle 설정](../../backend/build.gradle) | 현재 Java 17 기반의 초기 멀티모듈 구성 |

문서 안의 과거 작업 지시·계획은 설계 근거로 읽었다. 이 문서 작성이 해당 지시의 실행이나 새 제품 정책 확정을 뜻하지 않는다.

### 2.2 문서와 구현을 연결할 때 먼저 해결할 차이

| 발견한 차이 | 구현 전에 할 일 |
|---|---|
| 기획 v1.7.1·설계 v0.1에는 모델 코드·DDL이 미제공이라고 기재 | 현재 `data/running-model`에서 확인 가능하다. 이번 설계에서는 실제 파일을 근거로 사용 |
| 기획 Java 21 / 실제 백엔드 Java 17 | 파이프라인 설계 때문에 백엔드 버전을 임의로 올리지 않는다. 각 도구의 컨테이너 런타임을 분리하고 호환 버전을 고정 |
| DDL에는 `reprocess_jobs`가 있으나 receipt/outbox/manifest/lease/revision 구조가 없음 | 기존 `reprocess_jobs` 확장 또는 공통 작업 원장 통합을 결정. 중복 작업 큐를 무계획으로 추가하지 않음 |
| 기획은 `user_stats_weekly`의 버전별 키를 설명하지만 실제 PK는 `(user_id, week_start)` | 알고리즘별 병렬 검산용 테이블/키와 서비스 활성값을 분리하는 마이그레이션 필요 |
| DDL `runs.started_at NOT NULL` / 실제 운동 시작은 첫 ACTIVE에서 확정 | 생성 시각과 운동 시작 시각을 구분하고 시작 전 등록을 담을 상태·nullable 정책 결정 |
| DDL `effort_start_ms` / 모델 `SessionMeta.effort_start_s` | epoch ms를 활동 시간축 초로 변환하는 어댑터 필요. 중간 pause가 있으면 단순 시각 차로 변환하지 않음 |
| 저장 설계의 월 파티션 설명 / DDL은 `run_id` 단일 PK와 FK 때문에 비파티션 | 초기 DDL을 그대로 이해하고 사용. 규모 근거 없이 파티션만 추가하지 않음 |
| Kafka 4종의 기획·모델 스키마 | 최상위 필드와 required 목록은 일치함을 확인. 내부 타입·nullable·워치 스키마·실제 DTO까지 완전 호환 검증한 것은 아님 |
| `data/flink`, `data/spark`, `data/hadoop`, 서버 인프라 디렉터리 | 현재 `.gitkeep`만 존재. 아래 작업·서비스·설정은 앞으로 구현할 대상 |

모델 단위 테스트 134개 통과는 기존 자료의 보고다. 이번 작성에서 모델 테스트나 분산 서비스 통합 테스트를 실행한 결과로 제시하지 않는다.

## 3. 서버 2대에 배치하는 구조

### 3.1 기본 배치

```mermaid
flowchart LR
    WATCH["Wear OS 워치"] --> PHONE["폰 Kotlin 엔진<br/>Room 저장·업로드"]
    UI["Flutter 화면"] --> PHONE

    subgraph A["서버 A · 서비스와 확정 데이터"]
        API["Spring api-app"]
        PG[("PostgreSQL<br/>receipt·outbox·작업 원장·B/C")]
        CTRL["Spring worker-app<br/>릴레이·스케줄러·게임화"]
        PY["Python 분석 워커<br/>기존 running_model 호출"]
        SYNC["Python 계산 서비스<br/>처방 등 동기 요청"]
        RD[("Redis<br/>조회 캐시·랭킹 캐시")]
    end

    subgraph B["서버 B · 수집과 누적 데이터"]
        K["Kafka · KRaft<br/>raw / ended / reprocess / ready"]
        SINK["원본 적재 서비스<br/>Python + PyArrow"]
        HDFS[("HDFS / Parquet<br/>원본·manifest·배치 산출물")]
        SP["Spark<br/>집계·파일 통합·검산"]
        FL["Flink · 선택<br/>실시간 수집 상태 분석"]
    end

    PHONE -->|"chunk / end / RPE"| API
    API -->|"수신·outbox 원자 커밋"| PG
    API -->|"처방 요청"| SYNC
    SYNC -->|"계산 결과 반환"| API
    PG -->|"전송 대기 outbox"| CTRL
    CTRL -->|"이벤트 발행"| K
    K -->|"run.raw"| SINK
    SINK -->|"파일·manifest 확정"| HDFS
    SINK -->|"내부 manifest 등록 API"| API
    K -->|"ended / reprocess"| CTRL
    CTRL -->|"작업 영구 등록"| PG
    PG -->|"작업 claim·입력 조회"| PY
    HDFS -->|"확정 원본 읽기"| PY
    PY -->|"결과·상태·ready outbox 커밋"| PG
    K -->|"ready 후속 처리"| CTRL
    CTRL --> RD
    PG -->|"REST 조회 결과"| API
    API --> UI
    HDFS --> SP
    SP -->|"버전별 산출물·통합 파일"| HDFS
    SP -->|"승인 요청·manifest 등록"| API
    K -. "독립 consumer group" .-> FL
```

그림의 manifest 등록 API와 배치 승인 API는 **새로 정의할 내부 인터페이스**다. 현재 OpenAPI에 구현된 경로라고 보지 않는다. 데이터팀은 원본 파일을 소유하고, 백엔드는 등록 검증과 DB 커밋을 소유하도록 제안한다.

| 서버 | 상시 실행 | 필요할 때 실행 | 이유 |
|---|---|---|---|
| A | API, PostgreSQL, Redis, Spring 작업 제어, Python 분석 워커·계산 서비스 | 소규모 주간/보상 작업 | 사용자 응답과 상태 확정을 서비스 쪽에서 일관되게 관리 |
| B | Kafka broker/controller 1개, HDFS NameNode 1개·DataNode 1개, 원본 적재 서비스 | Spark 배치, 선택 Flink | 대량 파일 I/O와 집계 부하를 서비스 DB에서 분리 |

Python 계산 서비스와 분석 워커는 같은 모델 패키지를 사용하되 요청 큐·프로세스 자원은 분리한다. 대량 재처리 때문에 사용자 처방 요청이 막히지 않게 한다. 처음에는 분석 워커 1개로 시작하고 측정 후 늘린다.

### 3.2 이 배치에서 실제로 분산되는 것과 한계

- A와 B 사이에 서비스 처리·이벤트 전달·파일 저장 책임이 분리된다.
- Kafka 파티션, 사용자별 분석 작업, Spark 데이터 파티션을 통해 병렬 처리할 수 있게 설계한다.
- 기본안에서 Kafka·HDFS·Spark 실행 자원은 B 한 대에 모인다. 이를 여러 데이터 서버의 장애를 견디는 고가용성 클러스터라고 설명하지 않는다.
- B 한 대에서 여러 broker/DataNode 컨테이너를 띄워도 호스트 고장에 대한 독립 복제본이 되지 않는다. 기본안은 Kafka 복제계수 1, HDFS 복제계수 1인 개발·시연 배치다.
- 두 호스트를 이용한 분산 실행을 입증해야 한다면 **한정된 검증 시간에 A에 Spark Worker를 추가**하고 B의 Worker와 task 분산을 확인한다. HDFS도 A/B 각각 DataNode를 두고 복제계수 2로 시험할 수 있지만 A의 디스크·CPU 경합과 단일 NameNode 한계가 남는다.
- 서비스와 데이터 모두의 고가용성이 요구되면 추가 장애 도메인 또는 관리형 서비스가 필요하다. 서버 2대 제약 아래에서는 프로세스 복구·백업 복원 범위까지 명확히 약속한다.

HDFS의 NameNode는 파일/블록 위치를 관리하고 DataNode는 실제 블록을 저장한다. Spark는 Driver가 작업을 나누고 Executor가 실행한다. 이 역할은 컨테이너 수와 물리 서버 수를 구분해서 배치해야 한다. [HDFS 구조](https://hadoop.apache.org/docs/stable/hadoop-project-dist/hadoop-hdfs/HdfsDesign.html), [Spark 클러스터 구조](https://spark.apache.org/docs/latest/cluster-overview.html)

Kafka는 KRaft 방식으로 구성하는 것을 제안한다. 공식 문서는 broker/controller 결합 모드를 작은 개발 환경에 사용할 수 있지만 중요 환경에는 권장하지 않는다고 설명한다. 이 설계의 단일 B 배치도 같은 한계를 갖는다. [Kafka KRaft](https://kafka.apache.org/41/operations/kraft/)

## 4. 어떤 도구를 언제, 어떻게, 왜 사용하는가

| 도구 | 언제 | PaceOn에서 어떻게 사용하는가 | 왜 필요한가 | 도입 단계 |
|---|---|---|---|---|
| **Apache Kafka** | chunk 수락·종료·RPE·보고 완료 때 | `run.raw`, `run.ended`, `run.reprocess`, `run.report.ready`를 전송하고 소비자별 위치 관리 | 수신 API와 느린 분석/파일 I/O를 분리하고 장애 후 다시 읽기 | 필수, 첫 연결부터 |
| **Hadoop HDFS** | Kafka 원본을 장기 보관할 때 | B의 파일 저장소, run별 manifest로 실제 파일 탐색 | 큰 원본을 RDB에서 분리하고 Spark·워커가 공통 입력을 읽게 함 | 기획 기준 필수 |
| **Apache Parquet** | 원본 투영·정규화 데이터·배치 결과를 파일로 쓸 때 | 명시적 컬럼 스키마와 압축 사용, 날짜/시간·버킷 단위 파일 구성 | 필요한 열을 읽는 분석에 적합하고 작은 JSON 파일 난립을 줄임 | 필수 저장 형식 |
| **Python + PyArrow 원본 적재 서비스** | `run.raw`가 계속 도착할 때 | 묶음 단위 파일 쓰기·checksum·manifest·중복 관리 | 현재 요구인 손실 없는 원본 보관을 작은 서비스로 먼저 구현 | 최초 싱크 구현 권장 |
| **Python 분석 워커** | 종료 후·늦은 입력·재처리 때 | 원본/메타/처방을 읽고 `running_model` 호출, Row 결과를 DB에 커밋 | 기존 계산을 재사용하고 러닝 리포트를 빠르게 제공 | 필수 |
| **Apache Spark / PySpark** | 여러 러닝을 합쳐 분석하거나 파일을 정리할 때 | HDFS Parquet를 읽어 DataFrame 집계, 버킷별 파일 통합, 사용자 단위 버전 검산 | 단건 온라인 워커가 맡기 어려운 누적 데이터 병렬 처리 | 수집→리포트 완성 후 |
| **Apache Flink** | 지속적인 수집 지연·중복·장치별 이상 추세를 짧은 창으로 보고 싶을 때 | 별도 consumer group으로 `run.raw`를 읽고 운영 집계; 최종 모델 결과와 분리 | 시간 창·상태·지연 이벤트 처리를 직접 구현하는 부담 감소 | 선택, 실시간 분석 요구 확정 후 |
| **PostgreSQL** | 수신 확정·작업 예약·결과 공개 때 | receipt/outbox, A층 메타, B/C 결과, 사용자 세대와 원장을 트랜잭션 처리 | 외부 시스템 사이에서 정확한 수신/상태 기준을 가짐 | 필수 |
| **Redis** | 화면에서 현재 랭킹 등을 빠르게 읽을 때 | 승인된 원장으로 캐시를 갱신, 필요하면 재구축 | 조회 지연 감소. 원본이나 유일한 작업 원장으로 쓰지 않음 | 게임화 연결 시 |
| **Spring 스케줄러 + DB 작업 원장** | timeout·재시도·정기 배치 예약 때 | lease가 있는 작업을 예약하고 B의 제한된 실행기로 배치 제출 | 현재 규모에서는 별도 복잡한 오케스트레이터 없이도 예약/복구 가능 | 필수 |
| **Prometheus + Grafana** | 개발 통합부터 계속 | 각 프로세스 지표 수집, 단계별 지연·실패 대시보드 | 어느 구간 때문에 리포트가 늦는지 확인 | 첫 연결과 함께 |
| **Docker Compose** | A/B 각 서버에 서비스를 배포할 때 | 서버별 Compose와 private DNS/IP, 영구 볼륨, 자원 상한 | 동일한 실행 구성을 재현하고 서비스별 자원을 제한 | 초기 운영 권장 |

Parquet는 계산 엔진이 아니라 열 기반 파일 형식이다. PyArrow는 해당 형식 읽기/쓰기를 제공하고 HDFS 접근에는 별도 Hadoop 클라이언트 의존성이 필요하다. 원본 적재 컨테이너에서 실제 파일 쓰기/읽기를 먼저 확인한다. [Parquet 개요](https://parquet.apache.org/docs/overview/), [PyArrow Parquet](https://arrow.apache.org/docs/python/parquet.html), [PyArrow HDFS](https://arrow.apache.org/docs/python/generated/pyarrow.fs.HadoopFileSystem.html)

Redis의 sorted set은 점수 기반 정렬을 제공하지만 PaceOn의 동률 처리·주간 봉인·기여 정정 규칙은 별도 서비스 규칙이다. Prometheus는 시계열 지표 수집에 사용한다. 개인별 원본은 지표 label이나 로그에 넣지 않는다. [Redis sorted sets](https://redis.io/docs/latest/develop/data-types/sorted-sets/), [Prometheus 개요](https://prometheus.io/docs/introduction/overview/)

초기에는 Airflow, YARN, Kubernetes, Hive/Trino, 별도 ML 학습 플랫폼을 추가하지 않는 것을 권장한다. 다단계 배치 의존성·별도 자원 스케줄링·팀 공용 SQL 탐색 같은 요구가 생기면 도입을 재검토한다. Kafka outbox 릴레이도 먼저 애플리케이션 방식으로 만들고 CDC가 필요해질 때 Debezium 등을 검토한다.

## 5. 러닝 한 건이 처리되는 순서

### 5.1 시작 전: 상태와 처방

초기 테스트 완료 여부와 현재 승인 상태를 확인한다. 처방 요청은 Spring API → Python 계산 서비스 → `build_session` 호출 → Spring이 처방 저장 → 응답 순서다. 서비스가 입력한 사용자·존·시간과 불변 처방을 연결한다. 모델 상태 초기화 전 사용자를 위해 임의의 능력값을 만들어 일반 분석을 시작하지 않는다.

### 5.2 러닝 중: 수신 확인과 분석 완료를 분리

```mermaid
sequenceDiagram
    participant P as 폰 Kotlin / Room
    participant A as Spring API
    participant D as PostgreSQL
    participant O as Outbox 릴레이
    participant K as Kafka
    participant S as 원본 적재 서비스
    participant H as HDFS
    participant W as Python 분석 워커

    P->>A: chunk_id와 원문 업로드
    A->>D: receipt + 원문 outbox + phone_events 원자 커밋
    D-->>A: commit 성공
    A-->>P: 영구 수신 receipt
    O->>D: 전송 대기 outbox 읽기
    O->>K: run.raw 발행
    K-->>O: broker ACK
    O->>D: 전송 결과 기록
    K->>S: run.raw 소비
    S->>H: 임시 파일 쓰기 → 확정 파일·manifest
    S->>A: 내부 manifest 등록, 멱등 재시도
    A->>D: chunk 저장 완료 상태 커밋
    S->>K: 연속 완료 offset까지 커밋
    P->>A: 종료 또는 RPE
    A->>D: 종료/수정 사실 + outbox 원자 커밋
    O->>K: run.ended 또는 run.reprocess
    Note over K,D: Spring consumer가 이벤트를 DB 작업으로 영구 등록
    W->>D: 사용자 작업 claim, 입력 revision 확인
    W->>H: 해당 revision의 확정 원본 읽기
    W->>W: 기존 running_model 계산
    W->>D: B/C + 상태 + ready outbox 원자 커밋
    P->>A: 리포트 조회
    A->>D: 승인된 C층 읽기
    A-->>P: READY 리포트
```

종료 이벤트가 원본 저장보다 먼저 도착할 수 있다. 위 그림은 정상 순서를 설명하며 서로 다른 토픽 간 순서를 보장한다는 뜻이 아니다.

수신 API에서는 인증·run 소유권·JSON 스키마·본문 크기·멱등 키를 검사한다. 심박 이상치나 운동 품질 계산은 나중에 모델이 수행한다. 동일 `(run_id, chunk_id)`·동일 본문은 원래 receipt, 다른 본문은 409다. hash 기준은 **수신 JSON의 합의된 정규 직렬화**처럼 결정적인 방법으로 확정하고 테스트해야 한다.

서버 A는 원문을 내구성 있는 outbox payload 또는 연결된 staging 행에 보관한 뒤 성공 응답한다. 단순한 메모리 큐나 Kafka 전송 예정 표시만으로 수신 성공을 응답하지 않는다. 이 임시 원본은 레이크 가용성을 확인한 후 정리하므로, Kafka가 끊겨도 A의 저장 여유 범위에서 수신을 지속할 수 있다.

### 5.3 종료와 리포트 확정

1. 첫 ACTIVE 이후 ENDING, 폰 `/end`, 마지막 **새 chunk** 뒤 10분 timeout 중 하나로 종료를 예약한다. 중복 chunk는 timeout을 연장하지 않는다.
2. Kafka consumer는 종료/재처리 이벤트를 DB 작업 원장에 영구 등록한 후 offset을 커밋한다. 분석 전체 시간 동안 Kafka consumer를 붙잡지 않는다.
3. 워커는 처리할 입력 revision의 **수락된 chunk 집합**과 manifest를 대조한다. 단순히 가장 큰 `seq_to` 하나가 도착했다고 완전 수집으로 판단하지 않는다.
4. 이미 수락한 원문이 저장되지 않았다면 `WAITING_RAW`로 재시도한다. 아직 서버에 오지 않은 오프라인 chunk까지 무한정 기다리지는 않는다. 현재 확보한 입력 범위를 기록해 처리하고, 나중에 오면 재처리한다.
5. `adapt_watch_stream`에 원문·SessionMeta·폰 이벤트를 넘긴다. 일반 러닝에는 `process_run_full`, 초기화에는 `initial_state_output`, 재테스트에는 `retest_output`을 사용한다.
6. 일반 리포트가 생성되면 B/C 결과·현재 상태·작업 완료·후속 보상 예약·`run.report.ready` outbox를 같은 DB 커밋에 넣는다. READY는 이 커밋 뒤에만 공개한다.
7. RPE가 없어도 계산한다. 늦게 입력한 RPE는 `run.reprocess`로 반영한다.

`WAITING_RAW` 등 내부 작업 상태는 새 운영 설계다. 외부 응답은 현재 계약의 `PENDING/PROCESSING/READY/FAILED`에 매핑한다. 초기화 전 테스트 회차의 결과 API와 `run.report.ready` 발행 조건은 일반 리포트와 별도로 확정해야 한다.

폰은 Kafka에 직접 연결하지 않고 기존 REST 조회 정책을 사용한다. 서버 수신 receipt, HDFS 저장 완료, 리포트 READY, 보상 반영 완료는 각각 다른 완료 시점이다.

## 6. Kafka 토픽과 중복·순서 설계

### 6.1 현재 계약을 유지할 토픽

| 토픽 | 발행 계기/주체 | key | 소비자 | 반드시 지킬 점 |
|---|---|---|---|---|
| `run.raw` | API 수신 커밋 → outbox 릴레이 | `run_id` | 원본 적재, 선택 Flink 관측 | `messages` 원문 보존. `phone_events`는 별도 DB 행 |
| `run.ended` | 종료 원장 → outbox 릴레이 | `run_id` | Spring 작업 등록 consumer | 원본 저장 완료 신호로 해석하지 않음 |
| `run.reprocess` | RPE/late chunk/버전 작업 → 릴레이 | `run_id` | Spring 작업 등록 consumer | `user_id`는 현행 payload에 없음. DB의 run에서 조회 |
| `run.report.ready` | 분석 DB 커밋 → outbox 릴레이 | `run_id` | 알림, 후속 처리, 데이터 집계 | `run_id/user_id/algo_version/label`만 현재 필수. revision은 추가 계약 없이는 payload에 넣지 않음 |

계약 위치: [모델 Kafka 스키마](../../data/running-model/contracts), [통합 Kafka 스키마](../PaceOn_기획서_v1.7.1/contracts/schemas/kafka). TTS 재생·게임화·1km split 이벤트는 기존 계약의 별도 흐름이며 위 네 토픽으로 임의 합치지 않는다.

### 6.2 기본 구현 규칙

- 토픽당 **3개 파티션을 초기 실험값**으로 제안한다. 이는 처리량 보장이 아니다. 원본 적재 consumer 수를 1→2→3으로 바꿔 실제 lag와 파일 수를 측정한다.
- 원본 적재 그룹, 실시간 관측 그룹, 알림/후속처리 그룹은 목적별로 나눈다. 같은 그룹으로 묶으면 필요한 이벤트가 서로 나뉘어 전달된다.
- `run_id` key는 같은 러닝의 토픽 내 파티션 선택 기준이다. 서로 다른 러닝이나 토픽 사이의 사용자 시간순 처리를 보장하지 않는다. 파티션 증설도 key 배치를 바꿀 수 있으므로 drain/전환 계획을 세운다.
- 릴레이 producer는 `acks=all`, idempotence를 설정·검증한다. 단일 broker에서는 `acks=all`도 다른 호스트 복제본을 만드는 설정이 아니다.
- producer의 멱등성만으로 outbox 재발행이나 소비자 DB 중복 쓰기가 사라지지 않는다. API·싱크·작업·결과 각각의 업무 키로 중복을 방지한다.
- 소비자는 출력이 영구 저장되기 전에 offset을 확정하지 않는다. 병렬 소비에서는 같은 파티션의 **연속으로 완료된 마지막 offset**까지만 커밋한다.
- 구문/스키마 충돌은 `원토픽.dlq` 같은 운영 격리 경로를 제안한다. DLQ는 현재 제품 계약의 토픽이 아니며 별도 정의가 필요하다. 원문·오류·위치 보존 후 격리하고 보고에는 실패/대기 상태를 남긴다.

Kafka의 트랜잭션과 전달 보장이 외부 DB/HDFS 쓰기까지 자동으로 확장되지는 않는다. 따라서 본 설계는 **재전달 가능 + 멱등 반영 + 원자적인 DB 커밋**으로 전체 결과를 보호한다. [Kafka 전달 의미](https://kafka.apache.org/41/design/design/), [Producer 설정](https://kafka.apache.org/41/configuration/producer-configs/)

## 7. HDFS·Parquet 원본 저장 설계

### 7.1 모델에 필요한 원문을 재구성할 수 있어야 한다

초당 샘플로 먼저 평균내거나 같은 값이라는 이유로 메시지를 삭제하지 않는다. `sequence`, `sampledAt`, `calculatedAt`, 상태, 원래 단위와 null 의미를 보존한다. DISTANCE_TOTAL을 GPS 경로 길이나 속도 적분으로 대체하지 않는다.

초기 레이크 스키마는 메시지 식별자·수신 메타와 원래 필드 구조를 명시적으로 보존한다. 심박 보관 기간을 분리하기 위해 `heartRate` 객체는 별도 테이블/파일에 투영하고, 비심박 메시지와 `(run_id, chunk_id, message_index)` 및 `sequence`로 조인해 복원하는 방식을 제안한다. null 객체·필드 부재·복사본 시각까지 구분한다. 원본 전체 JSON을 비심박 영역에 함께 저장하면 심박 사본도 남으므로 그렇게 저장하지 않는다.

이 분리 형식은 구현 전 round-trip 검증이 필요하다. **삭제 전에는 동일 의미의 모델 입력 복원이 가능해야 하고, 심박 삭제 후에는 결측 입력과 삭제 사실을 명시해야 한다.** 개인정보 삭제가 적용된 뒤에도 원래 입력 그대로 복원된다고 주장하지 않는다.

### 7.2 경로 예시

아래는 새 저장 규약 제안이다. 실제 파일명·버킷 개수·보관 정책은 구성 파일로 관리한다.

```text
/paceon/
  raw/watch-base/ingest_date=2026-09-11/hour=09/bucket=03/part-<id>.parquet
  raw/watch-hr/ingest_date=2026-09-11/hour=09/bucket=03/part-<id>.parquet
  manifests/run/<run_id>/revision=<n>/manifest.json
  derived/run-features/algo_version=<v>/date=2026-09-11/part-<id>.parquet
  aggregates/ingestion-quality/date=2026-09-11/part-<id>.parquet
  shadow/rebuild/<job_id>/user_bucket=03/part-<id>.parquet
  staging/<job_id>/...
```

날짜/시간은 UTC 수신 시각으로 나누고 `bucket`은 안정적인 run 해시의 고정 버킷이다. `user_id/run_id`마다 상시 열린 작은 파일을 만들지 않는다. 기기 측정 시각은 컬럼에 별도 유지하므로 늦게 도착한 이벤트의 운동 날짜도 복원할 수 있다. Spark는 경로의 파티션 정보를 이용해 필요한 범위만 읽을 수 있다. [Spark Parquet 파티션 탐색](https://spark.apache.org/docs/latest/sql-data-sources-parquet.html)

manifest에는 다음을 기록한다.

| 정보 | 목적 |
|---|---|
| run, chunk, hash, seq 범위, row 수 | 수락 원문과 저장 결과 대조 |
| 원토픽/partition/offset 범위 | 장애 후 추적과 재처리 |
| 확정 파일 URI, checksum, 포맷 버전 | 미완료·변조·잘못된 파일 차단 |
| 입력 revision, 삭제 generation | 오래된 원본과 삭제된 원본 재사용 방지 |
| 파일별 run/chunk 인덱스 또는 row group 범위 | 한 러닝을 읽을 때 전체 일자를 스캔하지 않음 |

`raw_uri`는 클라이언트가 지정한 경로가 아니라 서버가 승인한 manifest 위치로 정의하는 것을 권장한다. 기존 코드가 Parquet 파일 URI를 가정하는 부분은 RawReader 인터페이스에서 조정한다.

### 7.3 적재 서비스의 커밋 절차

1. 제한된 개수/용량의 Kafka 묶음을 읽는다. 처리 중 원문은 Kafka와 A의 staging/outbox에 남는다.
2. 임시 경로에 파일을 쓰고 close한 뒤 checksum을 확인한다.
3. 확정 파일과 불변 manifest를 만든다. 동일 입력을 재수신하면 기존 결과를 재사용할 수 있도록 batch/chunk hash를 기록한다.
4. 내부 등록 API가 receipt와 hash·삭제 세대를 대조하고 DB에 저장 가용성을 커밋한다. 등록 실패 시 재시도하며 성공 전에는 downstream 원본으로 공개하지 않는다.
5. 그 뒤 해당 파티션의 연속 완료 offset을 커밋한다. 중간 장애로 파일만 남으면 재사용 또는 참조 없는 파일 정리 대상으로 처리한다.

HDFS 파일과 PostgreSQL은 하나의 트랜잭션이 아니다. **파일 먼저 확정 → DB 참조 공개 → offset 확정** 순서, 멱등 등록, orphan 파일 정리로 복구한다. `seq`가 같은데 원문이 다르면 임의로 최신값을 택하지 않고 충돌을 격리한다.

원본 적재 flush는 **최대 대기 10~30초**부터 실험하고 메모리/파일 크기 상한도 함께 둔다. 이 수치는 권장 시작값이다. 리포트 지연을 줄이려고 초기 파일을 작게 쓸 수 있지만, Spark가 이후 **128~256MiB 목표의 파일**로 통합한다. 데이터가 적으면 목표 크기를 채울 때까지 무한정 기다리지 않는다.

파일 통합은 새 경로에 결과를 쓰고, 삭제 generation을 재확인한 뒤 manifest 참조를 교체한다. 읽는 중인 이전 파일은 reader lease가 끝나기 전 삭제하지 않는다. 개인정보 삭제 기한과 lease 상한도 함께 관리한다.

## 8. 워커·재처리와 데이터 계층

### 8.1 A/B/C는 서버 이름이 아니라 데이터 종류다

| 데이터 계층 | 주요 내용 | 저장 위치/쓰기 책임 |
|---|---|---|
| A 원본 | 워치 메시지, 폰 이벤트, 프로필, 설문/RPE, 처방 | 메시지는 HDFS, 소량 메타는 PostgreSQL. API/원본 적재가 기록 |
| B 파생 | `run_records`, `run_segments_actual`, `run_compliance`, `run_condition`, `run_metrics`, 상태 스냅샷 | Python 모델 반환 Row → 분석 워커가 PostgreSQL 저장 |
| C 표시 | `run_reports.report_json`, `runner_state_current` | 승인된 B에서 확정, API가 조회 |
| 운영 | receipt, outbox, 입력 revision, manifest 등록, 작업 lease, 삭제 세대 | PostgreSQL의 신규/확장 테이블 |
| 게임화 | XP, FULL 1km 랭킹 기여, 뱃지, 주간 봉인 | 별도 백엔드 원장 및 Redis 캐시 |

모델의 **60초 활동시간 split**, 랭킹의 **FULL 1km split**, 음성 클립 재생 간격은 서로 다르다. 1분 평균 페이스를 공개 랭킹 최고 1km 페이스로 사용하지 않는다. 모델 리포트 생성 조건과 보상 거리 하한도 분리한다.

### 8.2 Spring과 Python의 실제 연결 제안

- Spring `worker-app`: outbox 릴레이, Kafka 이벤트→작업 영구 등록, timeout/주기 작업 예약, 게임화 처리.
- 별도 Python 분석 워커: DB 작업 claim, RawReader, 모델 호출, B/C 트랜잭션 저장. 백엔드가 DB 쓰기 규약·권한을 소유한다.
- 동기 Python 계산 서비스: API의 처방/상태 계산 요청을 받아 순수 결과를 반환한다. 내부 RPC DTO·타임아웃은 신규 계약으로 정의한다.
- 모델 패키지: I/O 없는 현재 구조를 유지한다. 네트워크·Kafka·DB 의존성을 `data/running-model` 계산 모듈 안으로 넣지 않는다.

Python 워커의 DB 접근은 필요한 테이블/작업에 한정한다. Spring이 동일 B/C 행을 별도로 계산해 쓰는 이중 작성 경로는 만들지 않는다.

### 8.3 사용자별 순서와 재실행

RPE가 러닝 R1 이후에 입력되고 사용자가 이미 R2를 끝냈다면, R1만 덮어쓰고 R2 상태를 그대로 두면 상태 이력이 모순된다. R1부터 영향을 받는 후속 러닝을 시간순으로 다시 계산해야 한다.

1. 작업 원장에 `(run_id, algo_version, input_revision, target_generation)` 등을 기록한다. 실제 키/테이블명은 운영 마이그레이션에서 확정한다.
2. **사용자별 lease와 fencing token**으로 같은 사용자의 상태 갱신을 직렬화한다. `run_id` Kafka key만으로 해결되지 않는다.
3. 긴 계산 동안 DB 행 잠금을 유지하지 않는다. 작업을 claim한 뒤 계산하고, 커밋 시 입력 revision·기대 상태 generation·삭제 상태·lease 소유를 다시 검사한다.
4. DB 큐 claim에는 `FOR UPDATE SKIP LOCKED` 등을 사용할 수 있지만, 작업 행 잠금만으로 사용자별 순서가 자동 보장되는 것은 아니다. 별도 사용자 실행권을 검사한다.
5. 같은 버전 재처리는 결과를 대체한다. 이전 상태에 delta를 한 번 더 더하지 않는다. 오래된 워커의 늦은 커밋은 거부한다.
6. 새 알고리즘은 버전별 shadow 결과를 만든다. 초기안은 **사용자별로** 전체 검증 후 활성 포인터를 한 트랜잭션에서 바꾸고, 전체 사용자를 하나의 대형 트랜잭션으로 전환하지 않는다.
7. `TestInvalidError`와 `AdapterError`를 명시적으로 기록한다. 초기화 불가능한 사용자는 중단/재측정 대상으로 남기고 임의 정상 결과를 만들지 않는다.

DB 큐의 `SKIP LOCKED`는 여러 소비자의 경합을 피하는 용도에 쓸 수 있다. 이 설계에서는 현재 레코드 조회가 아니라 작업 claim에만 제한해 사용한다. [PostgreSQL SELECT 잠금](https://www.postgresql.org/docs/current/sql-select.html)

`run.report.ready`에는 현재 revision이 없으므로 소비자는 최신 승인 리포트/원장의 revision을 DB에서 읽어 기여를 대체한다. 알림별 revision 전달이 필요하면 Kafka header 또는 버전 있는 payload 확장을 별도 계약으로 확정한다.

## 9. Spark로 실제 수행할 배치

### 9.1 초기 구현할 작업

다음 실행 주기는 설계 시작값이다. 날짜 경계가 필요한 제품 정책과 단순 운영 작업 주기는 구분한다.

| 작업 | 입력 | 처리 | 출력/소비자 | 실행 시점 제안 |
|---|---|---|---|---|
| 수집 품질 일별 집계 | 원문 메타, 적재 지연, 승인된 모델 품질 요약 | 장치/앱 버전별 수신 지연·중복률·심박 가용성 분포 | `aggregates/ingestion-quality`, 운영 대시보드 | 매일 전일분 + late 입력 일자 재실행 |
| 파일 통합 | 확정 raw Parquet와 manifest | 동일 스키마/버킷 내 파일 합치기, 중복/삭제 상태 점검 | 새 파일과 새 manifest | 1시간 간격 또는 작은 파일 수 임계 초과 |
| 모델 버전 검산 | 원본, 과거 프로필·처방·모델 설정, 기존 승인 결과 | 같은 패키지의 새 버전 실행, 구버전 대비 차이 집계 | shadow 결과, 차이 보고서 | 알고리즘/설정 변경 시 수동 승인 작업 |
| 대량 사용자 재생 | 사용자별 전체 유효 로그 | 사용자 사이 병렬, 사용자 안 시간순 실행 | 승인 대기 B/C 산출물 | 마이그레이션·대량 복구 시 |
| 삭제/만료 파일 재작성 | tombstone·보관 만료 대상·raw 파일 | 대상 사용자/심박 열 제거, 새 파일 확인 | 교체 manifest와 정리 완료 기록 | 삭제 작업 예약 시 우선 실행 |

보고 JSON과 품질 요약을 Spark가 읽어야 한다면 승인된 버전의 백엔드 export/Parquet 데이터셋을 먼저 만든다. 장기간의 raw와 서비스 DB 전체를 Spark에서 무제한 join하지 않는다.

### 9.2 모델 로직을 Spark SQL로 복제하지 않는다

집계·필터·파일 통합은 Spark DataFrame/SQL을 사용한다. VDOT·상태 전이는 기존 Python 패키지를 사용한다. 대량 재생에서는 사용자 단위로 분할하고 `(started_at, run_id)` 순서를 유지한다.

현재 `rebuild_outputs`는 사용자 로그를 모아 정렬한다. 이를 무제한 사용자 이력에 바로 적용하지 않는다. 사용자별 크기/메모리를 측정하고 큰 이력은 별도 큐로 제한하며, 구간별 재생은 모델에 안전한 스냅샷 시작 계약이 생긴 뒤 도입한다. Spark task 재시도에서 DB에 직접 중복 쓰지 않도록 산출물을 job별 경로에 쓰고 승인 단계에서 반영한다.

개인 주간 추세는 `weekly_stats_from_outputs`의 사용자 시간대 기준을 유지한다. 공개 랭킹·뱃지 마감은 Asia/Seoul 월요일 00:00 경계와 기존 봉인 규칙을 담당 백엔드가 처리한다. Spark 집계 종료 시각으로 주간 마감을 대신하지 않는다.

### 9.3 자원과 스케줄링

초기에는 Spark Standalone을 사용하고 B의 Worker/Executor에 CPU·메모리 상한을 둔다. PySpark Driver는 B에서 `spark-submit`의 client 모드로 실행하는 구성을 제안한다. A의 스케줄러는 B의 제한된 job runner에 **사전 정의한 job ID와 검증된 인자**를 전달한다. 임의 shell 명령을 실행하는 HTTP API는 만들지 않는다.

배치는 한 번에 1개부터 시작한다. Kafka·HDFS 적재가 밀리면 일반 집계/검산을 연기하고 원본 수신·삭제 기한 작업을 우선한다. 재시작 뒤에도 job ID·input cutoff·모델 버전·상태를 DB 작업 원장에서 추적한다.

## 10. Flink는 언제 추가하는가

초기 모델에는 온라인 서버 추론 요구가 없으므로 **Flink를 핵심 리포트 경로의 필수 요소로 넣지 않는 안을 권장**한다. 필요해지면 다음 목적부터 추가한다.

| 필요한 상황 | Flink 작업 | 결과 사용처 |
|---|---|---|
| 운영자가 러닝 중 전송 장애를 빨리 알아야 함 | 수신 시각 기준 짧은 창의 chunk 수·지연·중복 집계 | 수집 운영 대시보드 |
| 많은 세션의 지연/역순 이벤트를 지속 분석해야 함 | 측정 시각 기반 event-time 창과 watermark, 늦은 데이터 별도 처리 | provisional 운영 품질 추세 |
| 별도 싱크의 상태/복구 관리가 복잡해짐 | 검증 후 기존 원본 싱크를 Flink KafkaSource/FileSink로 교체 검토 | 동일 raw 저장 계약 |

운영 집계에는 10~30초 창부터 실험할 수 있다. 필드마다 측정 시각이 다르므로 심박·거리 이벤트 시간을 구분하고, 수신 지연과 운동 시간도 섞지 않는다. 늦은 데이터가 관측 창에서 제외되더라도 원본 적재 경로에서는 삭제하지 않는다. [Flink 시간·watermark 개념](https://nightlies.apache.org/flink/flink-docs-stable/docs/concepts/time/)

Flink가 계산한 실시간 심박 가용성·평균 페이스는 잠정 관측값이다. 모델의 최종 `hr_quality`, VDOT, 컴플라이언스, 보상 자격을 대신 확정하지 않는다.

FileSink로 교체할 때는 checkpoint를 활성화해야 한다. 스트리밍 파일은 성공한 checkpoint 후에 downstream이 안전하게 읽을 수 있는 확정 파일이 된다. Parquet 같은 bulk 포맷은 checkpoint에 따른 rolling과 작은 파일 수를 함께 관리해야 한다. 별도 PostgreSQL manifest 등록까지 자동 원자 커밋된다고 가정하지 않는다. [Flink FileSink](https://nightlies.apache.org/flink/flink-docs-stable/docs/connectors/datastream/filesystem/)

교체 시험은 별도 consumer group과 shadow 경로에서 한다. 두 싱크가 같은 최종 raw 경로를 동시에 쓰지 않으며, 지정한 offset 경계와 manifest 대조 후 하나의 작성자로 전환한다. B의 메모리가 부족하면 도입을 미루고 Kafka lag·API/싱크 자체 지표로 먼저 관측한다.

## 11. 용량 산정과 최초 설정

서버 vCPU·RAM·디스크 사양과 동시 사용자 목표는 미확정이다. 아래는 견적 산식이며 현재 시스템의 검증 처리량이 아니다.

```text
일 원문량 = 하루 러닝 수 × 평균 러닝 초 × 평균 메시지/초 × 평균 메시지 바이트
피크 입력량 = 동시 러닝 수 × 메시지/초 × 메시지 바이트
Kafka 저장량 = 일 이벤트량 × 보관 일수 × 복제계수 + 인덱스·세그먼트 여유
HDFS 저장량 = 컬럼별 일 압축량 × 컬럼별 보관 일수 × 복제계수
              + 통합/삭제 재작성 임시 공간 + 재생 산출물 + 운영 여유
```

예를 들어 **30분, 4메시지/초, 800B/메시지**를 가정하면 다음과 같다. 4메시지는 특정 관찰의 예시이고 800B는 아직 측정하지 않은 계산용 가정이다. batch envelope·폰 이벤트·Kafka 헤더·압축은 제외했다.

| 하루 러닝 | 하루 메시지 | 압축 전 메시지량 |
|---|---:|---:|
| 100회 | 720,000 | 0.576GB |
| 1,000회 | 7,200,000 | 5.76GB |
| 10,000회 | 72,000,000 | 57.6GB |

동시 러닝 200명이라면 이 가정에서 800메시지/초, 0.64MB/초다. Kafka record 수는 chunk 크기에 따라 달라지므로 메시지 수와 같지 않다. 1,000회/일을 Kafka에 7일·복제 1로 보관하면 압축 전 메시지만 40.32GB이며, 실제 예약 디스크는 부가 데이터와 여유를 더해 정한다.

저장 설계 v0.3의 1Hz·300B 추정이나 “단일 PostgreSQL로 충분”이라는 문구를 현재 처리 성능으로 인용하지 않는다. 실제 표본으로 JSON 크기·Parquet 압축량·DB 증가량·p95 지연을 재측정한다.

| 항목 | 최초 실험안 | 조정 근거 |
|---|---|---|
| Kafka 파티션 | 핵심 토픽당 3 | lag, 소비자 CPU, 순서·파일 수 |
| Kafka 보관 | 7일을 산정 기준으로 비교, 시연 저장 예산에 맞춰 명시 설정 | 장애 복구 필요 기간·삭제 처리·디스크 |
| Raw flush | 10~30초 상한 + byte/row 상한 | 레이크 가용 지연·작은 파일 |
| Python 분석 | 1개 워커, 사용자별 직렬화 | 종료→READY 지연·DB 경합 |
| Spark | 동시 batch 1개, B 자원 상한 | Kafka 적재 지연·swap/OOM |
| Flink | 초기 미배치 | 운영 실시간 분석 요구·B 잔여 자원 |

컨테이너 이미지와 Kafka client·Hadoop·Spark·PyArrow 버전은 호환 시험 후 명시적으로 고정한다. 공식 문서의 `latest/stable` 링크는 설명 근거이며 배포 태그로 사용하지 않는다.

## 12. 장애·삭제·운영 확인

### 12.1 장애 때 보장할 행동

| 장애/입력 | 기대 행동 |
|---|---|
| Kafka/B 중단 | A의 staging 여유에서 수신 유지, outbox 재전송. 공간 부족 시 성공 receipt를 반환하지 않음 |
| 파일 저장 성공 후 manifest 등록 실패 | offset 확정 전 재시도, 파일 재사용/참조 없는 파일 정리 |
| 원본보다 먼저 종료 도착 | 수락된 chunk의 가용성을 기다림. 존재하지 않는 최종 수치 생성 금지 |
| 워커 계산 중 종료 | lease 만료 후 재실행. 커밋 generation 검사로 이전 워커 차단 |
| DB 커밋 후 ready 발행 실패 | outbox 릴레이가 다시 전송. 원장의 동일 결과를 이중 적용하지 않음 |
| RPE·late chunk가 동시에 도착 | 최신 input_revision으로 합쳐 사용자별 후속 재생 |
| B 디스크 손실 | 복제 1이면 보관 원본 유실 가능. 별도 백업과 A 잔여 staging으로 복원 가능한 범위를 확인 |
| A 장애 | API/DB/상태 확정 중단. 폰은 receipt 전 원문 보존·재시도 |
| 삭제 후 늦은 chunk·재생·백업 복원 | 삭제 generation을 검사해 원본/상태가 다시 살아나지 않게 함 |

### 12.2 보관과 삭제

심박 원본 90일, GPS/동작 원본 180일, 전체 사본 정리 30일은 **현행 프로젝트 기획의 제품 정책**을 적용한 것이다. 별도의 법적 판단이나 보관 기간 확정 자문이 아니다.

삭제 요청 직후 조회를 차단하고 tombstone을 기록한다. HDFS 원본·파생 파일뿐 아니라 API staging/outbox, Kafka/DLQ, Flink state/checkpoint, Spark 임시 출력, RDB, 캐시, 게임화 입력, 백업 사본까지 삭제 추적 대상이다. 원본 hash/receipt도 연결 가능한 정보로 취급한다.

Parquet는 기존 파일의 특정 행을 제자리에서 지우는 방식으로 설계하지 않는다. 대상 행/열을 제거한 새 파일을 만들고 manifest를 교체한 뒤 이전 사본을 정리한다. 삭제된 심박으로 계산했던 보고와 후속 상태도 현재 정책에 맞게 재생한다. 즉시 차단은 모든 reader의 tombstone 확인으로 수행하고, 물리 정리는 기한 내 완료한다.

Kafka 보관 만료가 곧 정확한 개별 사용자 삭제 완료는 아니다. segment 삭제 시점·DLQ 보관·백업/체크포인트 정리를 합쳐 기한 안에 사본이 제거되는지 시험한다. 원본 만료 이후의 완전 재생은 불가능할 수 있으므로 재처리 가능 범위와 실패 사유를 노출한다.

### 12.3 첫 대시보드

| 지표 | 무엇을 판단하는가 |
|---|---|
| API chunk ACK p95/p99, 실패/409 비율 | 수신 병목·충돌 |
| outbox 최고 대기 시간·미전송 byte | Kafka/B 장애 동안 남은 여유 |
| Kafka consumer lag·처리 지연 | 적재/후속 처리 정체 |
| receipt→manifest 가용 시간 | 원본 준비 지연 |
| 종료→리포트 READY p95/p99·30분 초과 건수 | 현행 리포트 제공 목표 충족 여부 |
| WAITING_RAW·재시도·FAILED·lease 만료 | 실패 위치와 복구 진행 |
| input_revision/state generation 충돌 | 재처리 동시성 문제 |
| HDFS 여유 공간·파일 수·Spark spill | 파일 통합/자원 부족 |
| 삭제 pending 최고 경과 시간 | 정책 기한 준수 |

종료→READY는 업로드·원본 대기·작업 큐·계산·DB 커밋을 포함한다. 사용자 화면에 표시되는 시간은 앱 재조회 간격까지 별도로 관측한다. 초기 테스트 회차의 목표는 일반 리포트와 구분해 확정한다.

## 13. 저장소 구현 위치와 작업 순서

### 13.1 권장 폴더 구조

아래 `신규` 표시는 이 문서가 제안하는 구현 위치다. 이번 작업에서 해당 서비스 코드는 생성하지 않았다.

```text
S15P21B210/
  backend/
    domain/                         기존: 공통 정책·DTO
    api-app/                        기존: 수신/조회/내부 등록 API 구현 대상
    worker-app/                     기존: 릴레이·작업 등록·스케줄러 구현 대상
  data/
    running-model/                 기존: 순수 모델·테스트·기준 DDL
    raw-sink/                      신규: Kafka → Parquet → manifest
    analysis-worker/               신규: RawReader·작업 claim·모델·DB 커밋
    model-service/                 신규: 동기 계산 RPC 경계
    spark/                         현재 빈 골격: 품질 집계·파일 통합·검산
    flink/                         현재 빈 골격: 선택 실시간 관측
    hadoop/                        현재 빈 골격: HDFS 설정·권한·초기화
  infrastructure/
    service-server/                A의 Compose·볼륨·환경변수 예시
    data-server/                   B의 Compose·영구 저장·batch runner
  paceon-docs/
    architecture/                  이 설계 및 결정 기록
```

DB 마이그레이션 소유는 백엔드로 일원화하고 모델의 참조 DDL과 대조한다. raw-sink가 자신의 PostgreSQL 운영 스키마를 독자 생성하지 않는다. Compose 네트워크는 각 호스트 내부 범위이므로 A↔B 연결에는 private IP/DNS·방화벽·인증을 별도로 설정한다. Kafka/HDFS/PostgreSQL을 공개 인터넷에 직접 노출하는 구성을 기본으로 삼지 않는다.

### 13.2 실제 구현 순서

| 순서 | 구현할 것 | 완료 증거 |
|---|---|---|
| 1 | DTO/스키마/단위/DDL 차이 정리, 운영 테이블·역할 확정 | 샘플 chunk→모델 입력→Row 매핑, revision/manifest 규약 문서 |
| 2 | A PostgreSQL + B Kafka/HDFS, raw-sink 최소 구현 | 1개 chunk의 receipt·Kafka 위치·manifest·원문 복원 대조 |
| 3 | 종료 이벤트→작업→Python 분석→B/C→REST | 1개 일반 러닝 리포트, 초기/재테스트 경로 분리 |
| 4 | 중복·역순·RPE·late chunk·사용자 직렬화 | 재실행 전후 중복 기여 없음, 최신 상태 일치 |
| 5 | 주간 추세·게임화·삭제 연결 | 1분/1km 구분, 주간 경계, 삭제 후 부활 차단 |
| 6 | Spark 품질 집계와 파일 통합 | 수동 집계와 결과 대조, 파일 통합 전후 원문 복원 일치 |
| 7 | 부하/장애 시험과 대량 검산 | 처리량·p95/p99·메모리·복구 범위 실측 |
| 8 | 필요 시 Flink 또는 A/B 분산 실행 시험 | 운영 요구 충족, 실제 host별 task 실행 증거 |

가장 먼저 완성할 수직 경로는 **chunk 한 건이 API에서 수락된 뒤, Kafka와 HDFS를 거쳐 모델 리포트로 조회되는 흐름**이다. 이 경로가 확인되면 재처리와 Spark 작업을 추가한다.

### 13.3 구현 뒤 실행할 핵심 검증

| 시나리오 | 통과 기준 |
|---|---|
| 같은 chunk 10번 재전송 | receipt는 같은 의미, 원본·상태·보상 중복 적용 없음 |
| 같은 키의 다른 본문 | 409/격리, 조용한 덮어쓰기 없음 |
| raw보다 ended 먼저 처리 | 원본 대기 후 처리, 누락을 정상 완료로 오인하지 않음 |
| sink 파일 쓰기/등록/offset 각 경계 강제 종료 | 재시작 뒤 손실 없음, manifest 정합 |
| R1→R2 완료 뒤 R1에 RPE 도착 | 처음부터 최신 입력으로 계산한 상태와 최종 상태 일치 |
| 사용자 두 명을 병렬 처리 | 사용자 사이 병렬, 사용자 내부 순서 보존 |
| 심박 열 분리 저장/복원 | 삭제 전 원문 의미 일치, 삭제 후 결측 정책과 사본 정리 확인 |
| 파일 통합과 읽기/삭제 동시 실행 | 부분 파일 노출·삭제 데이터 부활 없음 |
| 모델 1분 split과 FULL 1km split | 단위·랭킹 후보 분리 유지 |
| Spark task 재시도 | 승인 DB 결과와 게임화 기여가 중복되지 않음 |
| B 중단·A 디스크 임계 도달 | 남은 용량에 맞는 수신 제한, 성공 ACK 거짓 반환 없음 |

이 표는 테스트 계획이다. 이 문서의 작성 완료가 서버 구현·실행 검증 완료를 뜻하지 않는다.

## 14. 남은 결정

서버 2대 배치는 확정된 입력이다. 다음 항목은 구현 시작 전에 담당자가 결정해야 한다.

| 결정 | 현재 권장안 |
|---|---|
| 실제 서버 사양·동시 러닝 목표 | 사양 수집 후 §11 산식과 부하 시험으로 확정 |
| 원본 적재 구현 | Python/PyArrow부터 시작, Flink는 선택 |
| 모델 워커 소유와 DB 권한 | 백엔드 소유, 데이터팀 RawReader/manifest 규약 협업 |
| 원본 완료·삭제·revision 계약 | DB 등록된 manifest만 공개, 모든 reader가 삭제 세대 확인 |
| 사용자 활성 버전 전환 | 사용자별 검증·원자 전환, 서비스 조회도 같은 버전 묶음 사용 |
| 초기 테스트 결과 API | 일반 리포트 생성 전 상태/무효 회차를 표현하는 계약 보완 |
| RPO/RTO·백업 위치 | 2대 내부 복제만으로 해결하지 말고 별도 저장 예산과 복원 시험 확보 |
| 도구 버전 | Java/Python·Kafka client·Hadoop·PyArrow·Spark 호환성 확인 후 고정 |

도구 자체의 동작은 본문의 공식 문서를 참고했고, 배치·주기·파티션·flush·파일 크기·역할 분담은 PaceOn 요구와 서버 2대 제약을 바탕으로 한 이 문서의 제안이다.

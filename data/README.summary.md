# ERD 요약 → Kafka → HDFS → Spark

> 이 문서는 이전 v1 ERD 합성 샘플 실험이다. 현재 앱 코드에 맞춘 연결은
> [앱 결과 파이프라인 v2](README.app-summary.md)를 사용한다. 아래 테스트 결과는 v1 당시 기록이다.
> 아래 v1 실행 명령은 별도 공유 대상인 `compose.summary.yaml`이 있는 이전 실험 환경용이다.
> 현재 v2 공유본은 `compose.infra.yaml`과 `compose.app-summary.yaml`로 실행한다.

현재 ERD와 심박 요약 전송을 기준으로 만든 **로컬 합성 데이터 파이프라인**이다.
백엔드 API/운영 DB 연결 및 두 물리 서버 분산 배포는 완료하지 않았다.
계약 v1은 코드·샘플 기준이며 백엔드 검토가 필요하다.

```text
백엔드 확정 요약(현재는 sample Producer)
  → dev.run.summary.v1 (key=session_uuid)
  → data/kafka 소비자
  → data/hadoop Parquet 저장·checksum·manifest
  → data/spark 최신 revision 선택·주간 집계
  → HDFS 주간 Parquet·결과 manifest
```

## 폴더와 책임

| 경로 | 역할 |
|---|---|
| `pipeline-common/paceon_contracts` | 단일 JSON Schema, 직렬화·검증 |
| `kafka/paceon_kafka` | 샘플 발행, 상시 수신, Kafka offset 확정 |
| `hadoop/paceon_hadoop` | HDFS 연결, 요약 Parquet, 중복·버전·commit 검증 |
| `spark/paceon_spark` | 실제 PySpark 주간 집계, HDFS 결과 저장 |
| `pipeline-tests` | 계약·저장·장애 경계 테스트, 공통 샘플, 통합 검증 |
| `analysis-worker` | 이전에 추가한 ERD 세션 조회. 이번 전체 요약 이벤트 경로에서는 호출하지 않음 |
| `raw-sink` | 이전 원본 실험 보존. 새 요약 경로의 런타임 의존이 아님 |

`data/pyproject.toml`은 위 도구별 패키지의 설치 설정이다. 폴더 구분과 실행 프로세스 구분은
별개이며 Kafka 소비자는 Hadoop 저장 코드를 불러온다. Spark는 별도 batch 컨테이너로 실행한다.
Flink·Redis·새 PostgreSQL 테이블은 추가하지 않았다.

## 실행

저장소 루트 PowerShell에서 실행한다. 기존 로컬 Kafka/HDFS 설정을 재사용하는 Compose overlay다.
공통 Kafka/HDFS는 `compose.infra.yaml`에서 가져온다. 원본 실험 설정은 필요하지 않다.

```powershell
$composeArgs = @('-f', 'infrastructure/data-server/compose.infra.yaml', '-f', 'infrastructure/data-server/compose.summary.yaml')
docker compose @composeArgs up -d --build summary-sink
docker compose @composeArgs --profile test run --rm --build summary-producer
docker compose @composeArgs exec summary-sink paceon-summary snapshot
docker compose @composeArgs --profile batch run --rm --build summary-weekly
```

Producer는 10개 메시지(6개 러닝·8개 고유 revision·2개 중복)를 발행한다.
Consumer는 상시 실행한다. Spark는 위 명령으로 한 번 집계하는 batch다. 정기 실행은 아직 없다.
snapshot이 8개 revision을 확인한 뒤 batch를 실행하면 샘플 기준 전체 결과를 얻는다.

## 테스트

테스트 런타임 빌드 및 18개 검사(계약/저장 로컬 대역 16개 + 실제 Spark 2개):

```powershell
docker compose @composeArgs --profile batch build summary-weekly
docker compose @composeArgs --profile test run --rm --no-deps --entrypoint python summary-smoke -m unittest discover -s /checks -v
```

실행 중인 Kafka 소비자와 HDFS, Spark를 함께 검증:

```powershell
docker compose @composeArgs --profile test run --rm --build summary-smoke
```

통합 시험은 전용 `/paceon/summary-v1`의 샘플 데이터만 대상으로 한다. 다른 데이터를 이미
넣었다면 샘플과 섞여 결과를 통과시키지 않도록 검사에서 실패한다. 시험 전체에 별도
SUMMARY_HDFS_ROOT/토픽을 적용해 격리하거나 새 개발 환경을 사용한다. 기존 데이터를 자동 삭제하지 않는다.

## 저장·실패·재실행

- 파일은 `/paceon/summary-v1/objects`, 공개 입력은 `commits` manifest다.
- schema 검증 → 식별 관계 확인 → Parquet 쓰기/읽기 대조 → manifest 확정 → Kafka offset 확정 순서다.
- 파일 저장/manifest/offset 실패는 재전송 시 복구한다. 같은 revision의 다른 본문은 덮어쓰지 않는다.
- 계약/충돌 오류는 `rejected`에 topic·partition·offset·본문 hash·사유를 남긴 뒤 offset을 확정한다.
  거부된 원문은 복제하지 않는다. Producer가 같은 잘못된 본문을 반복하지 않도록 백엔드 오류 처리가 필요하다.
- HDFS 장애·손상은 offset을 확정하지 않고 프로세스를 실패시킨다. Compose가 재시작하며 원인 해결 후 재시도한다.
- Spark는 manifest 목록을 한 번 고정하고 checksum 검증한 파일만 읽는다. 나중에 도착한 입력은 다음 batch 대상이다.
- 결과는 `weekly/<job_key>/<attempt ID>`에 저장하고 `_SUCCESS`와 파일 checksum readback을 확인한 뒤
  `weekly-commits/<job_key>.json`으로 공개한다. `job_key`는 입력 fingerprint·계약/집계 버전·주간 시간대를 포함한다.
  실패한 미공개 파일은 집계 결과로 취급하지 않는다.
- 같은 입력·설정의 재실행은 기존 manifest와 실제 파일을 검증해 재사용한다. 여러 경로의 결과를 합산하지 않는다.
  현재값 포인터·백엔드 DB/Redis 반영은 아직 없으므로 소비자는 선택한 manifest 하나만 읽는다.
  상세 규칙과 상태 조회는 [운영 안내](README.operations.md)를 따른다.

## 이번 구현의 범위

- Spark 실행은 `local[2]`: 실제 Spark 엔진에서 두 실행 스레드를 사용하지만 여러 물리 서버에서의 분산 검증은 아니다.
- Kafka/HDFS는 기존 단일 broker/DataNode 로컬 구성이고 인증/TLS·서버 배포는 별도다.
- revision당 파일 하나인 초기 구조다. 대량 파일 통합·입력 manifest 인덱스 최적화·부하 시험은 미구현이다.
- 일관된 분석 스냅샷은 읽은 commit 집합 기준이며 백엔드 모든 세션의 최신 확정을 보장하는 전역 watermark는 없다.
- 삭제/동의 철회/보존 기간 만료, 결과 활성 버전 전환, DB 반영은 아직 연결하지 않았다.
  실제 개인정보 운영 전 관련 계약과 처리 경로가 필요하다. 저장된 심박은 요약값도 개인정보다.

## 검증 결과 — 2026-09-13

- 최종 컨테이너에서 계약/저장 테스트 16개와 실제 Spark 테스트 2개, **18개 통과**.
- 실제 Kafka 메시지 10건 → HDFS 고유 revision 8건 → 최신 러닝 6건 → Spark 주간 결과 5행.
- 소비자를 최종 이미지로 재시작하고 같은 메시지 10건을 다시 발행했다. 모두 duplicate로 처리됐고 세 파티션의 lag는 0이었다.
- Spark가 HDFS 입력 파일을 읽고 결과 Parquet를 썼으며, 그 결과를 PyArrow로 별도 읽어 기준값과 대조했다.
- 동일 스냅샷을 두 번 집계해 결과가 일치했다. 이 항목과 아래 manifest는 2026-09-13의
  **구형 실행 ID 방식 검증 이력**이며 현재 job_key 방식의 재사용 검증은 [운영 안내](README.operations.md)에 기록했다.
  전체 입력 fingerprint:
  `92e16e59a86a198617a609f4ed2865790ac446a32aee35d7d5e8253bbbfb66e3`.
- 마지막 결과 manifest: `/paceon/summary-v1/weekly-commits/e329b50f5e254ca2be6ce215f1e54b00.json`.
- 예시: 사용자 7, 2026-09-07 주간 TARGET은 **2회·9,000m·운동 시간 3,300초(55분)**.
- 로컬 상세 로그는 `pipeline-tests/output/tests.log`, `integration.log`, `result.json`에 보존한다(Git 제외).

| 사용자 | 주 시작일 | 종류 | 횟수 | 거리(m) | 운동 시간(초) |
|---|---|---|---:|---:|---:|
| 7 | 2026-09-07 | TARGET | 2 | 9000 | 3300 |
| 7 | 2026-09-07 | TEST | 1 | 1000 | 360 |
| 7 | 2026-09-14 | TARGET | 1 | 2000 | 800 |
| 8 | 2026-09-07 | TARGET | 1 | 1000 | 400 |
| 8 | 2026-09-14 | TARGET | 1 | 1600 | 600 |

계약 상세: [요약 데이터 계약 v1](../paceon-docs/architecture/summary-contract-v1.md).
Spark는 [Parquet 읽기/쓰기](https://spark.apache.org/docs/3.5.6/sql-data-sources-parquet.html)와
[Window](https://spark.apache.org/docs/3.5.6/api/python/reference/pyspark.sql/api/pyspark.sql.Window.html)를 사용한다.
파일 확정은 [WebHDFS](https://hadoop.apache.org/docs/r3.4.1/hadoop-project-dist/hadoop-hdfs/WebHDFS.html)로 구현한다.

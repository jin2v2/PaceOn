# 요약 파이프라인 실행·복구·운영 상태 확인

현재 앱 종료 요약 v2 기준이다. API/Kafka 최종 계약·서비스 ERD를 새로 정하지 않는다.
Kafka/HDFS/PySpark는 Python, 종료 분석 제어는 Java/Spring을 유지한다. 새 DB·운영 모니터링 서버·스케줄러는 설치하지 않았다.

## 주간 집계 기준

| 항목 | 구현 기준 |
|---|---|
| 시간대 | 기본 `Asia/Seoul`, `--timezone`으로 명시 가능. 시간대도 작업 식별자에 포함 |
| 주 경계 | 현지 시각 월요일 00:00 이상 ~ 다음 월요일 00:00 미만 |
| 기준 시각 | 서버가 제공한 `session.started_at`. 업로드 시각/종료 시각으로 대체하지 않음 |
| Spark 내부 시간대 | UTC 고정. 다른 Spark 세션 시간대로 직접 집계 함수를 호출하면 오류 |
| 날짜 누락 | `week_start=null`에 보존. 추후 시작 시각을 담은 새 revision이 오면 재집계 시 이동 |
| 최신값 | **전체 입력에서 session_uuid별 최신 revision을 먼저 선택**한 뒤 주차·사용자·run_type으로 집계 |
| 수정·지연 반영 범위 | 보관 중인 확정 원본 **전체 snapshot**. 최근 N주 제한 없음. 과거 주에서 새 주로 이동한 수정도 반영 |
| 실행 중 도착 | 시작 시 commit 목록을 한 번 고정. 그 뒤 도착한 commit은 다음 실행 입력 |
| 집계 의미 | v2 종료 관측 수·거리·활동 시간. 유효 판정/보상/평균 심박 분석을 생성하지 않음 |

현재 데이터 규모를 위한 전체 재계산 방식이다. 데이터가 커지면 영향받은 이전·새 주를 식별하는 증분 처리와
원본 인덱스가 필요하다. 지금 최근 주만 임의로 재계산하면 주 이동 수정의 이전 합계를 지우지 못한다.
기준 동작은 [Spark 3.5.6 날짜 함수](https://spark.apache.org/docs/3.5.6/api/python/reference/pyspark.sql/api/pyspark.sql.functions.date_trunc.html)를 사용하며,
한국 자정 및 다른 시간대의 연말/월요일 경계를 실제 Spark 테스트로 확인한다.

## 실행·재실행·결과 선택

`job_key = SHA256(입력 fingerprint + 계약 버전 + 집계 버전 + 시간대 + 주 경계 + full_snapshot 모드)`.
입력 fingerprint는 고정한 모든 확정 revision의 UUID·revision·payload checksum을 포함한다.

1. 같은 job_key의 manifest가 있으면 `_SUCCESS`, 파일 목록·길이·파일시스템 checksum·Parquet footer의 행 수를
   검증하고 `reused`를 반환한다.
   Spark를 다시 시작하지 않는다. 손상된 기존 결과는 성공 처리하거나 덮어쓰지 않는다.
2. 새 작업은 `weekly/<job_key>/<고유 attempt ID>/`에 Parquet를 쓴다.
3. Parquet 전체를 드라이버에 올리지 않고 footer range read와 checksum으로 확인한 뒤
   `weekly-commits/<job_key>.json`을 원자적으로 **덮어쓰기 없이** 공개한다.
4. 동시 실행은 먼저 공개된 동일 작업의 결과 하나를 선택한다. 다른 attempt는 미참조 파일로 남는다.
5. 파일 저장 중 실패·manifest 공개 전 종료는 결과 미확정이다. 재실행하면 새 attempt를 만들고 완성한다.
   manifest 공개 성공 뒤 응답만 유실됐으면 재실행에서 그 manifest를 검증해 재사용한다.

**여러 실행의 결과를 합산하지 않는다.** 각 manifest는 해당 입력 시점의 전체 결과다.
결과를 사용하는 쪽은 반환된 `output_manifest` 하나의 `output_path`만 읽는다. `weekly/` 전체 glob이나
수정 전/후 결과의 append는 중복 집계다. 새 snapshot에서 사라진 주/사용자 그룹도 반영해야 하므로
향후 DB 연결 시 단순 upsert만으로 이전 그룹을 남기지 않도록 snapshot 교체 계약을 정해야 한다.

자동 `latest` 포인터는 만들지 않았다. 겹친 실행 중 오래된 snapshot이 늦게 끝나 최신 결과를 덮는 문제를 피한다.
백엔드 전달 시 snapshot 세대/순서와 최신 선택 규칙을 확정해야 한다.
예전 `weekly/<랜덤 실행 ID>` 결과는 보존하지만 새 작업 키의 결과로 간주하지 않는다.
미확정/경쟁 실패 attempt의 자동 삭제는 없다. 운영 정리 정책 확정 시 manifest 참조 여부를 검사해야 한다.

## 운영 명령

저장소 루트 PowerShell. 기존 Compose 서비스 이미지에 변경 코드를 반영하려면 먼저 build한다.
실행 중인 공유 서비스를 자동 재시작하거나 스케줄에 등록하지 않는다.

```powershell
$appCompose = @('-f', 'infrastructure/data-server/compose.infra.yaml', '-f', 'infrastructure/data-server/compose.app-summary.yaml')
docker compose @appCompose --profile batch build app-summary-sink app-summary-weekly

# 입력 검증·처리 범위 확인: 출력 생성/Spark 실행 없음
docker compose @appCompose --profile batch run --rm --no-deps app-summary-weekly --contract-version 2 --timezone Asia/Seoul --plan-only

# 첫 실행·실패 복구·수정 반영 모두 같은 명령
docker compose @appCompose --profile batch run --rm --no-deps app-summary-weekly --contract-version 2 --timezone Asia/Seoul

# 현재 원본 snapshot의 검증된 결과가 있으면 current, 없으면 pending
docker compose @appCompose --profile batch run --rm --no-deps app-summary-weekly --contract-version 2 --timezone Asia/Seoul --status

# 브로커에 확정된 group offset 기준 lag; 소비/subscribe/commit 없음
docker compose @appCompose run --rm --no-deps app-summary-sink lag --group paceon-summary-v2

# 적재 소비자 로그. 새 로그를 보려면 변경 이미지로 소비자를 배포한 이후여야 함
docker compose @appCompose logs --since 30m app-summary-sink
```

`--status`의 current는 조회 시 고정한 snapshot 기준이며 서비스 DB 반영 상태가 아니다.
실패하면 명령은 비정상 종료한다. `--status`의 pending은 아직 해당 snapshot 결과가 없다는 정상 조회 결과다.
정기 실행은 위 단발 명령을 운영 스케줄러에 연결하면 된다. 실행 주기·담당·알림 경로는 팀에서 결정하며
이번 작업은 Windows 작업 스케줄러/cron/Codex 자동화를 등록하지 않았다.
같은 명령을 겹쳐 실행해도 결과 공개는 하나지만 계산 비용은 중복될 수 있으므로 스케줄러의 중복 실행 방지를 권장한다.

## 운영 로그와 지표 해석

Python stderr와 Java `paceon.pipeline` logger에 `kind=pipeline_event` JSON을 남긴다.
공통 필드는 `component`, `instance`, UTC `at`, `event`, `counters`, `details`다.
카운터는 프로세스/Reporter 인스턴스별 누적이며 재시작 시 초기화된다. 로그 수집 시 인스턴스를 구분한다.
누적 카운터가 담긴 매 줄을 합산하지 말고 증가분 또는 개별 event를 집계한다.
사용자 ID·세션 ID·거리·심박·원본 payload·예외 메시지는 로그에 추가하지 않는다.
진단 출력 실패가 저장/offset 처리 결과를 바꾸지 않도록 분리했다.

| 구성 | event/필드 | 의미 |
|---|---|---|
| Kafka 적재 | `received` | 처리 시도 수. 재전달 포함 |
| Kafka 적재 | `lake_stored`, `lake_duplicate` | 원본 새 저장/기존 동일 revision 확인. 아직 Kafka commit 성공을 뜻하지 않음 |
| Kafka 적재 | `lake_rejected_contract`, `lake_rejected_conflict` | 거부 메타데이터를 영속 보존함. 원본 정상 적재가 아님 |
| Kafka 적재 | `processing_failed`, `offset_commit_failed` | 전체 시도 실패 및 그중 offset commit 실패. 중복 합산에 주의 |
| Kafka 적재 | `offset_committed` | 해당 시도의 동기 Kafka commit 성공. status로 저장/중복/거부 구분 |
| Kafka 적재 | `consumer_position_lag` | 15초 간격 librdkafka 통계의 소비 위치 기준 offset 차이. 브로커 commit 기준과 다름 |
| Java 워커 | `retry_scheduled` + reason | `RETRY_BINDING`, `RETRY_INPUT`, `RETRY_STORAGE`, `RETRY_MODEL`, `RETRY_ACK`별 대기/재시도 관찰 |
| Java 워커 | `quarantined`, `quarantine_failed` | 결정적 오류 또는 bounded retry 소진 레코드의 격리 성공/실패 |
| Java 워커 | `attempt_failed` + phase | input/model/projection/staging 단계별 실패 |
| Java 워커 | `draft_staged` | 부분/미지원 초안 보존. PostgreSQL 완료 아님 |
| Java 워커 | `delivery_failed`, `acknowledged` | 메시지 처리/ACK 실패 또는 ACK 반환 성공. 현재 로컬 MANUAL_IMMEDIATE·동기 커밋 설정 기준 |
| Spark | `started`, `snapshot_ready` | 실행 시작, job_key·입력 revision 수·최신 세션 수·미분류 수·최초/마지막 주 |
| Spark | `committed`, `reused` | 새 결과 공개/동일 작업 결과 재사용, 결과 행 수와 경과 시간 |
| Spark | `failed` + stage | snapshot/read_previous/spark/publish 중 실패한 단계 |

`lag` 명령은 [Confluent Python 2.13.2 API](https://docs.confluent.io/platform/8.1/clients/confluent-kafka-python/html/index.html)의
브로커 committed next offset과 high watermark 차이를 조회한다. 값은 **offset 차이**이며 시간이나 정확한 업무 건수가 아니다.
미커밋 group은 `uncommitted`, retention/절단으로 범위를 벗어나면 `out_of_range`, lag는 null이다.
미확인 상태를 0으로 표시하지 않는다. 파티션별 조회는 원자 snapshot이 아니며 조회 중 값이 달라질 수 있다.
이 명령은 Java 종료 워커의 topic/group에도 사용할 수 있다(`--topic`은 `lag` 앞에 지정).
대기 작업의 현재 총 개수/최고 대기 시간은 영속 job store가 없어 제공하지 않는다. 현재 지표는 대기 **시도**다.
Prometheus/Grafana·영속 로그 수집·알림 규칙은 별도 운영 연결 사항이다.

## 장애 복구 순서

1. `processing_failed` 또는 Java `delivery_failed`의 단계와 offset/lag를 확인한다.
2. HDFS 연결·저장 공간·원본 준비·모델 서비스 상태 등 원인을 복구한다. `RETRY_INPUT`/`RETRY_BINDING`은
   해당 파티션이 자동 재개되므로 컨테이너를 수동 재시작하지 않는다.
3. `quarantined` 레코드는 원본을 확인하고 합의된 재처리 절차로 다시 발행한다. 현재 로컬 파일 경계는
   운영 DLT가 아니며 raw record를 포함하므로 접근과 보관을 제한한다. 격리 실패는 offset을 확정하지 않는다.
4. 같은 revision은 중복으로 읽어 확인하고, 새 revision은 별도로 보존한다. 동일 revision·다른 payload는 충돌이다.
5. 주간 집계 명령을 재실행하고 `--status`, 반환 manifest와 처리 범위를 확인한다.

현재 Java 이벤트→revision 연결은 fixture로 고정돼 있다. 같은 이벤트의 바인딩을 최신 revision으로 몰래 바꾸지 않는다.
수정 원본을 다시 분석할 이벤트/세대 계약과 영속 작업 만료·DLQ·서비스 DB 트랜잭션은 아직 합의/구현 대상이다.

## 검증 실행과 한계

GitLab의 `data-pipeline-linux-regression` 잡은 `paceon-ci` Linux 러너에서 Python 3.12·Java 17·
PySpark 3.5.6을 설치하고 `data/pipeline-tests/ci_verify.py`로 파이프라인 테스트 **전체**를 실행한다.
Spark 또는 지연 입력·재전송·저장/offset 실패·재시작의 필수 사례가 누락되거나 Spark 테스트가 skip되면
잡을 실패 처리한다. `ci-verification.json`은 테스트 수·실패·skip·런타임·커밋만 기록하고 센서 데이터는
넣지 않는다. 이 잡은 로컬 Spark와 주입된 Kafka/HDFS **클라이언트 경계 장애**를 검증한다.
아래 실제 Kafka/HDFS smoke는 개발 서비스가 접근 가능한 별도 환경에서 실행해야 하며,
이 CI 결과만으로 브로커·DataNode 장애나 서비스 DB 복구를 검증했다고 간주하지 않는다.

기존 테스트 이미지에 현재 코드를 읽기 전용 mount해서 실행하는 예:

```powershell
$sourceMount = "type=bind,source=$($PWD.Path),target=/workspace,readonly"
docker run --rm --network none --hostname paceon-checks --add-host paceon-checks:127.0.0.1 `
  --mount $sourceMount -e PYTHONDONTWRITEBYTECODE=1 -e SPARK_LOCAL_IP=127.0.0.1 `
  -e PYTHONPATH=/workspace/data/pipeline-common:/workspace/data/hadoop:/workspace/data/kafka:/workspace/data/spark `
  --entrypoint python paceon-summary-spark:local -m unittest discover -s /workspace/data/pipeline-tests -v
```

실제 개발 Kafka/HDFS 복구 smoke:

```powershell
New-Item -ItemType Directory -Force data/pipeline-tests/output/recovery | Out-Null
$evidenceMount = "type=bind,source=$($PWD.Path)\data\pipeline-tests\output\recovery,target=/evidence"
docker run --rm --network paceon-raw-dev_default --mount $sourceMount --mount $evidenceMount `
  -e PYTHONDONTWRITEBYTECODE=1 -e SPARK_LOCAL_IP=127.0.0.1 `
  -e PYTHONPATH=/workspace/data/pipeline-common:/workspace/data/hadoop:/workspace/data/kafka:/workspace/data/spark `
  --entrypoint python paceon-summary-spark:local /workspace/data/pipeline-tests/integration/recovery_smoke.py --evidence-root /evidence
```

smoke는 고유 `dev.summary.recovery.*` 토픽·`paceon-recovery-*` group·`/paceon/recovery-smoke/<ID>`만 사용한다.
Kafka/HDFS 자체는 실제 기존 서비스이며, 장애는 저장/offset 확정 직전의 **클라이언트 경계에 주입**한다.
공유 NameNode/DataNode/Broker를 중단하거나 서버의 영구 디스크 손상을 재현하는 시험은 아니다.
시험 topic·HDFS 결과는 증거로 남기며 기존 데이터/DB를 삭제하거나 변경하지 않는다.
단위 테스트는 파일/manifest 쓰기 전후 실패·동시 결과 공개·출력 손상·재시작을,
Spark 테스트는 수정 주 이동·과거 지연 입력·빈 snapshot·재실행 복구를 검증한다.
Java 테스트는 종료 이벤트 선도착·파티션 pause/resume·고정 revision 대기·오류 격리·모델 실패·ACK 실패 후
초안 중복 방지를 검증한다. Spark 게시 테스트는 50만 행 Parquet에서 전체 파일 read 없이 footer 범위와
스트리밍/파일시스템 checksum으로 행 수와 무결성을 확인한다.

## 검증 기록 — 2026-09-14

- Python 파이프라인 51개, Java/Spring 31개, 기존 러닝 모델 134개, 모델 서비스 9개:
  **총 225개 통과**. Java `bootJar` 빌드 성공.
- Python 3.12/PySpark 3.5 계열, Java 17/Spring Boot 3.5.16/Gradle 8.13 환경.
- 50만 행 Parquet에서 전체 파일 `read()` 없이 footer 범위 읽기로 행 수를 확인했다.
  실제 WebHDFS fixture에서도 `GETFILESTATUS`, `GETFILECHECKSUM`, range `OPEN`을 검증했다.
- 실제 Kafka/HDFS 복구 smoke ID: `57b7ee96fd154c319e4ce5890457fe95`.
  저장 실패 및 저장 후 offset 확정 전 종료에서 미커밋을 확인했고, 새 소비자로 offset 0·1·2를 처리했다.
  확정 revision 2개에서 최신 러닝 1개를 집계했고, 같은 작업 재실행은 동일 manifest를 재사용했다.
  최종 committed next offset 3, broker lag 0, DB 쓰기 false.
- 상세 증거: `pipeline-tests/output/recovery/57b7ee96fd154c319e4ce5890457fe95/evidence.json`(Git 제외).
- 기존 공유 컨테이너의 이미지 교체/재시작, 정기 실행 등록, 운영 DB·알림 서비스 연결은 하지 않았다.

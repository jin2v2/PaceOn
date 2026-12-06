# 데이터 서버

구성이 두 벌이다. 용도가 다르므로 서로 대체하지 않는다.

| 구성 | 위치 | 용도 |
| --- | --- | --- |
| 로컬 개발 | `compose.infra.yaml`, `compose.app-summary.yaml` | 개인 PC에서 파이프라인을 돌려보는 용도. named volume, 포트는 루프백 |
| 서버2 배포 | `platform/`, `prod/`, `dev/`, `batch/` | `j15b210a` 운영 구성. `/srv` bind mount, private IP 바인딩, 환경 격리 |

아래 "로컬 실행" 절부터는 전자의 안내다.

## 서버2 배포 구성

격리 방식은 **플랫폼 한 벌 + 권한 격리**다. Kafka와 HDFS는 `paceon-data-platform`
하나만 띄우고, 운영·개발은 토픽·Consumer Group·HDFS 경로·`HDFS_USER`로만 갈린다.
서버1처럼 네트워크로 나누면 공용 플랫폼에 닿지 못하므로 `paceon-data-net` 한 장을 공유한다.

`dev.env`와 `prod.env`의 `KAFKA_BOOTSTRAP_SERVERS`는 공용 플랫폼의 Docker
네트워크 내부 리스너와 반드시 같아야 한다. 현재 Compose로 새로 구축한 플랫폼은
`kafka:9092`를 사용한다. 기존 서버처럼 내부 리스너가 `kafka:19092`인 환경은 두
파일에 `KAFKA_BOOTSTRAP_SERVERS=kafka:19092`를 명시한다. 서비스 서버 API가 쓰는
외부 주소(`172.26.13.249:19092`)와 혼동하지 않는다.

| Compose 프로젝트 | 구성 | 실행 |
| --- | --- | --- |
| `paceon-data-platform` | Kafka, HDFS NameNode/DataNode | 상시 |
| `paceon-data-prod` | 운영 summary sink, raw sink | 상시 |
| `paceon-data-dev` | 개발 summary sink, raw sink | 필요 시 |
| `paceon-data-batch` | Spark 주간 집계 | 작업할 때만 |

### 최초 구축 순서

```bash
sudo ./scripts/bootstrap-server.sh                      # 디렉터리 + 외부 네트워크
# /etc/paceon/data-server/{platform,prod,dev}.env 작성 (env/*.env.example 참고, 0600)
docker compose -f platform/compose.yaml --profile format run --rm namenode-format   # 최초 1회
docker compose -f platform/compose.yaml up -d
./scripts/verify-hdfs.sh                                # 왕복 + 권한 격리
# 서버1에서: ./scripts/verify-kafka-reach.sh <데이터서버-private-IP>:19092
docker compose --env-file /etc/paceon/data-server/prod.env -f prod/compose.yaml --profile init run --rm topic-init
docker compose --env-file /etc/paceon/data-server/prod.env -f prod/compose.yaml up -d
```

한 번에 올리지 않는다. Kafka → NameNode → DataNode 순으로 각각 재시작·재부팅 검증까지
끝내고 다음으로 넘어가야 실패 원인을 분리할 수 있다.

### 되돌리기 어려운 지점

- **`docker compose down -v` 를 쓰지 않는다.** 플랫폼이 한 벌이라 이 명령 하나로
  운영과 개발 데이터가 함께 사라진다. 영구 데이터를 named volume이 아니라
  `/srv` bind mount로 둔 것이 이에 대한 방어다.
- **NameNode 자동 포맷을 넣지 않는다.** `namenode-format`은 별도 profile이고,
  이미 포맷된 디렉터리에 다시 실행하면 거부한다. 자동 포맷은 볼륨이 유실된 상황에서
  데이터가 사라진 사실을 정상 기동처럼 보이게 만든다.
- **`HDFS_USER`에 `hadoop`을 넣지 않는다.** 슈퍼유저라서 환경 격리가 통째로 풀린다.

### 데이터 디렉터리 소유권

이미지 실행 UID와 맞지 않으면 컨테이너가 기동하지 못한다. `bootstrap-server.sh`가 설정한다.

| 경로 | 소유자 | 근거 |
| --- | --- | --- |
| `/srv/paceon/data-server/kafka/data` | `1000:1000` | `apache/kafka:3.9.1` |
| `/srv/paceon/data-server/hdfs/namenode` | `1000:100` | `apache/hadoop:3.4.1` |
| `/srv/paceon/data-server/hdfs/datanode` | `1000:100` | 동일 |

### 이미지 발행과 배포

CI가 Python 이미지 2개를 Docker Hub에 발행한다(`.gitlab/ci/data.yml`).

| 이미지 | 쓰이는 곳 | env 키 |
| --- | --- | --- |
| runtime | `prod`/`dev` 의 summary·raw sink | `PACEON_DATA_IMAGE` |
| spark | `batch` 의 주간 집계 | `PACEON_SPARK_IMAGE` |

**Java API와 같은 Jib으로 조립한다.** Runner가 서비스 서버와 같은 호스트에서 돌고
AppArmor의 비특권 user namespace 제한이 걸려 있어 BuildKit 계열 빌더를 쓸 수 없다.
근거는 [service-server README](../service-server/README.md)에 있다.

Jib은 `RUN`을 실행하지 못하므로 잡이 둘로 나뉜다.

```
data-image-stage    pip install --prefix 결과와 Temurin JRE tarball 을 staging/ 에 만든다
data-image-verify   staging 을 받아 조립만 (MR·기능 브랜치)
data-image-publish  staging 을 받아 조립 후 발행 (develop·master)
```

조립 규칙은 `image/build.gradle`에 있다.

- `staging/<target>/{bin,lib}` → `/usr/local` — `pip install --prefix` 결과가
  베이스 이미지의 경로와 그대로 맞고, 콘솔 스크립트 shebang도 조정이 필요 없다
- `staging/jre/` → `/opt/java/openjdk` — spark 전용. apt를 못 쓰므로 tarball을 얹고
  `JAVA_HOME`·`PATH`를 환경변수로 설정한다
- Jib은 추가 파일을 기본 644로 넣는다. 원래 실행 권한이 있던 것만 `permissions`로 되살린다.
  **`pyspark/bin/*`과 `jspawnhelper`가 빠지면 `spark-submit` 호출이 PermissionError로 죽는다.**

`Dockerfile.summary`는 **로컬 개발용**으로 남는다. CI가 더 이상 빌드하지 않으므로 두 경로가
갈라질 수 있고, `data-image-drift` 잡이 핀 버전을 대조한다.

배포 잡은 **환경별 애플리케이션 Compose 프로젝트만** 갱신한다. 공용 플랫폼은 상시 실행이고
최초 구축이 수동이라 CI가 건드리지 않는다. `DATA_DEPLOY_HOST` 등 배포 변수가 없으면
배포 잡 자체가 파이프라인에 추가되지 않는다.

배포 스크립트는 sink를 교체하기 전에 `topic-init`을 실행한다. 토픽 생성 명령이
`--if-not-exists`를 사용하므로 재배포에서도 안전하며, Kafka 내부 리스너에 연결할 수
없거나 필수 토픽 설정이 빠졌으면 기존 sink를 건드리기 전에 배포를 중단한다.

### 알아둘 것

- `retention.bytes`는 **파티션당** 값이다. 파티션이 3개면 실제 사용량은 3배다.
- 브로커 `message.max.bytes`는 기본값이 약 1MB라 `run.raw` v2 상한(5,000,000 B)보다 작다.
  브로커·프로듀서(`max.request.size`)·Nginx(`client_max_body_size`)를 함께 맞춰야 한다.
- Kafka 보존 기간이 HDFS 보존 기간보다 짧아지는 순간 재처리가 불가능해진다.
- Java 리포트 워커는 데이터 서버 Compose에 넣지 않는다. 개발 Worker 이미지는 백엔드
  파이프라인이 발행하고 서비스 서버의 `compose.worker.yaml`이 서비스 DB 가까이에서 실행한다.
  운영 Worker 배포는 아직 활성화하지 않았다.

개발 모델 서비스는 `/etc/paceon/data-server/dev.env`의 다음 값으로 계산 자원을 제한한다.

```dotenv
MODEL_SERVICE_CPUS=1.5
PACEON_MODEL_SERVICE_ANALYSIS_SLOTS=1
```

4코어 개발 서버에서 확인한 기본값이다. 서비스 분석은 CPU를 오래 점유하므로 한 번에 한 건만
계산한다. 이미 계산 중이면 추가 요청은 `503 MODEL_BUSY`로 빠르게 종료되어 타임아웃된 요청이
서버에서 겹쳐 실행되는 것을 막는다. 메모리는 관측 사용량이 기존 512MiB 제한보다 충분히 낮아
별도로 늘리지 않는다.

---

# 로컬 실행과 공유 범위

현재 앱 결과 파이프라인은 다음 두 설정만 사용한다.

| 파일 | 역할 |
|---|---|
| `compose.infra.yaml` | 공통 Kafka, 볼륨 초기화, HDFS NameNode/DataNode |
| `compose.app-summary.yaml` | v2 토픽 생성, 요약 소비자, Spark 배치, 통합 검증 |

```powershell
# 저장소 루트에서 실행
$appCompose = @('-f', 'infrastructure/data-server/compose.infra.yaml', '-f', 'infrastructure/data-server/compose.app-summary.yaml')
docker compose @appCompose --profile batch build app-summary-sink app-summary-weekly
docker compose @appCompose up -d app-summary-sink
docker compose @appCompose --profile test run --rm --no-deps app-summary-smoke
```

실행 대상은 공통 서비스 4개와 v2 서비스 4개이며 Spark 배치·통합 검증은 profile로 별도 실행한다.
이 설정에는 원본 적재 워커, 이전 사후 처리 워커, PostgreSQL, v1 요약 소비자가 없다.
실제 앱/API 연동 전 로컬 개발 구성이다. 두 물리 서버 배포를 완료한 설정은 아니다.

## 기존 실험 보존

- `compose.raw.yaml`: 이전 원본 실험. 공통 4개 서비스는 `compose.infra.yaml`에서 `extends`로 가져온다.
  기존 단일 파일 실행 명령을 유지하며 이전 원본/DB 워커는 이 설정에만 남긴다.
- `compose.summary.yaml`: 이전 v1 요약 실험. `compose.infra.yaml`과 조합해서 실행한다.
  현재 v2 실행에는 이 파일이 필요하지 않다.
- 기존 컨테이너·네트워크·볼륨의 이름을 유지하기 위해 프로젝트 이름 `paceon-raw-dev`를 보존했다.
  기존 데이터 이동·볼륨 삭제는 수행하지 않는다. 이미 실행 중인 옛 컨테이너도 자동 종료하지 않는다.
- 같은 프로젝트의 여러 설정이 공통 서비스를 공유한다. 현재 파이프라인을 멈출 때는
  `docker compose @appCompose stop app-summary-sink`처럼 대상 서비스를 지정한다.
  옛 컨테이너가 있다는 orphan 경고를 지우려고 `--remove-orphans`를 사용하지 않는다.

## 이번 요약 파이프라인 공유에 포함할 파일

다음은 공유 범위 안내이며 Git stage·commit·push를 수행하는 명령은 아니다.

```text
data/
  .gitignore
  pyproject.toml
  README.app-summary.md
  README.summary.md               이전 v1 안내, 문서 참조 보존
  pipeline-common/               v1/v2 계약 호환 코드를 함께 포함
  kafka/
  hadoop/
  spark/
  pipeline-tests/                output/은 제외

infrastructure/data-server/
  README.md
  compose.infra.yaml
  compose.app-summary.yaml
  docker/
  hadoop/

paceon-docs/architecture/         현재 계약 + 이전 설계임을 표시한 참조 문서
```

아래는 이번 v2 실행·빌드에 필요하지 않다. 별도 작업으로 공유할 수 있으며 로컬 파일은 보존한다.

- `data/raw-sink/`, `data/analysis-worker/`
- `compose.raw.yaml`, `compose.summary.yaml` (이전 실험도 재현하려면 해당 코드와 함께 별도 포함)
- `paceon-docs/PaceOn_통계_결과활용_기획서_v0.1.md`

기존 앱·백엔드·러닝 모델을 이번 업로드 때문에 수정하거나 이동할 필요는 없다.
`pipeline-tests/output/`, 가상환경, 캐시, 로그는 실행 자료이므로 공유 범위에서 제외한다.
Docker 빌드도 `Dockerfile.summary.dockerignore`에 따라 공통 계약과 도구별 코드만 가져온다.

업로드는 별도 지시가 있을 때만 진행한다. 동작과 계약의 한계는
[v2 실행 안내](../../data/README.app-summary.md)와
[백엔드 연결 계약](../../paceon-docs/architecture/app-upload-and-kafka-v2.md)을 따른다.

## 분리 검증 — 2026-09-13

- Docker Compose가 해석한 분리 전/후 원본 실험 설정이 동일함을 비교했다.
- v2의 전체 profile을 포함한 서비스 목록은 공통 4개 + v2 4개뿐이다. PostgreSQL/원본/v1 워커는 없다.
- `raw-sink`, `analysis-worker`, 기존 모델, 옛 Compose 파일이 없는 별도 사본에서 v2 설정 검증과 두 이미지 빌드가 통과했다.
- 분리한 두 Compose 파일로 소비자를 실행하고 실제 Kafka/HDFS/Spark 통합 검증을 통과했다.
  샘플 5건 재발행은 모두 중복 처리됐으며 HDFS revision 4건·최신 러닝 3건·집계 2행을 유지했다.
- 메시지가 있는 두 Kafka 파티션의 lag는 0, 나머지 파티션은 메시지 0건이었다.
- 당시 Spark 두 번 실행 결과가 일치했다. 아래 경로는 2026-09-13 검증에서 생성한 **구형 실행 ID 방식의 이력**이다.
  현재 구현은 입력·시간대·집계 버전으로 만든 `job_key`를 사용하고 같은 작업의 검증된 결과를 재사용한다. 당시 결과 manifest는
  `/paceon/app-summary-v2/weekly-commits/8c93097189e34eebbb31bcb5c8210eb3.json`이다.
- 검증 사본과 로그는 Git 제외 경로 `data/pipeline-tests/output/`에 남겼다.
  이번 작업은 실행 설정·문서 분리이며 Python 계산 코드와 입력 계약은 변경하지 않았다.

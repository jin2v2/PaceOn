<div align="center">

<img src="assets/popo.webp" width="72" alt="달리는 포포" />

# Pace On

**워치로 측정한 러닝 기록을 바탕으로 다음 훈련과 목표 페이스를 제안합니다.**

🏆 삼성 청년 SW · AI 아카데미(SSAFY) 15기 특화 프로젝트 우수상  
2026.08 – 2026.09　·　6인 팀 ISIXS　·　**최상진** · 팀장 · 기획 · 데이터 엔지니어링 · 훈련 추천

<img src="assets/readme/python.png" height="22" alt="Python" /> <img src="assets/readme/apachekafka.png" height="22" alt="Apache Kafka" /> <img src="assets/readme/hadoop.png" height="22" alt="HDFS" /> <img src="assets/readme/apachespark.png" height="22" alt="PySpark" /> <img src="assets/readme/java.png" height="22" alt="Java" /> <img src="assets/readme/spring.png" height="22" alt="Spring Boot" /> <img src="assets/readme/postgresql.png" height="22" alt="PostgreSQL" />

[개인 기여](#개인-기여)　·　[서비스 화면](#서비스-화면)　·　[시스템 아키텍처](#시스템-아키텍처)　·　[문제 해결](#문제-해결)　·　[팀 구성](#팀-구성)　·　[실행과 검증](#실행과-검증)

</div>

## 개인 기여

**한 번의 달리기가 여러 번 전송돼도 기록은 한 번만 반영되도록** 수집과 집계를 구현했습니다. 팀장으로서 [코드 리뷰 양식](.gitlab/merge_request_templates/Default.md)을 만들고, 백엔드 팀과 [분석 결과와 훈련 추천 API의 입출력 규칙](data/model-service/BACKEND-HANDOFF.md)을 정리했습니다.

<table>
  <thead>
    <tr><th width="136">맡은 영역</th><th>구현과 검증</th></tr>
  </thead>
  <tbody>
    <tr>
      <td align="center"><a href="data/hadoop/paceon_hadoop/raw_lake.py">원본 수집</a></td>
      <td>같은 러닝 ID와 배치 ID로 들어온 데이터는 내용을 비교해 중복과 충돌을 구분했습니다. HDFS에 저장한 원본의 체크섬을 검증한 뒤 <a href="data/kafka/paceon_kafka/raw.py">Kafka 오프셋</a>을 확정했습니다.</td>
    </tr>
    <tr>
      <td align="center"><a href="data/spark/paceon_spark/weekly.py">주간 통계</a></td>
      <td>PySpark로 러닝별 최신 기록을 먼저 고른 뒤 한국 시간 기준으로 집계했습니다. 시작일을 일요일에서 월요일로 정정하면 <strong>새 주에만 거리와 시간</strong>이 남습니다.</td>
    </tr>
    <tr>
      <td align="center"><a href="data/analysis-worker/paceon_analysis/worker.py">장애 대응</a></td>
      <td>모델 오류가 난 작업만 격리했습니다. 로컬 실험에서 작업 100건 중 50번째에 오류를 넣었을 때 첫 처리 주기에 발행한 결과가 <strong>49건에서 99건</strong>으로 늘었습니다.</td>
    </tr>
    <tr>
      <td align="center"><a href="data/running-model/src/running_model/session_builder.py">훈련 추천</a></td>
      <td>러너의 수행 수준과 운동 가능 시간에 맞춰 구간별 페이스를 계산했습니다. Python 모델과 Java 워커의 초기 테스트 완료 기준을 통일했습니다.</td>
    </tr>
  </tbody>
</table>

## 서비스 화면

세 가지 러닝 테스트로 러너의 수행 수준을 파악합니다. 러너가 운동 시간과 강도를 고르면 구간별 목표를 제시하고, 운동을 마치면 목표와 실제 기록을 비교할 수 있습니다.

| ① 훈련 계획 | ② 실시간 코칭 | ③ 러닝 기록 | ④ 구간 분석 |
| :---: | :---: | :---: | :---: |
| <a href="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png" width="190" alt="준비 운동부터 마무리까지 구간별 목표 페이스와 심박" /></a> | <a href="paceon-docs/store-assets/ko-KR/source/screens/03-live.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/03-live.png" width="190" alt="달리는 중 거리와 시간, 페이스, 심박을 표시하는 화면" /></a> | <a href="paceon-docs/store-assets/ko-KR/source/screens/04-record.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/04-record.png" width="190" alt="4.8km 러닝의 페이스와 심박 그래프" /></a> | <a href="paceon-docs/store-assets/ko-KR/source/screens/05-analysis.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/05-analysis.png" width="190" alt="훈련 구간별 목표 페이스와 실제 페이스 비교" /></a> |

## 시스템 아키텍처

앱의 주간 리포트는 [PostgreSQL에 저장된 러닝 결과](backend/api-app/src/main/java/com/isixs/paceon/api/report/service/WeeklyReportService.java)를 조회합니다. PySpark 배치에서는 별도의 러닝 종료 요약 샘플로 정정과 재처리를 검증했습니다.

[![① 워치와 모바일에서 전송한 기록을 Java 워커와 Python 모델이 분석해 PostgreSQL에 저장합니다. ② Kafka 원본은 HDFS에 보관합니다. ③ 종료 요약 샘플은 별도로 PySpark에서 집계합니다.](assets/readme/architecture.png)](assets/readme/architecture.png)

**분석 중에 기록이 바뀌면 어떻게 처리할까?** [Java 워커](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServicePipeline.java)는 종료된 러닝을 읽어 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 분석을 요청합니다. 저장 직전에 입력을 다시 확인해 분석 도중 기록이 바뀌었다면 이전 결과를 반영하지 않습니다.

입력이 그대로라면 분석 결과, 러너 상태, 발행할 이벤트를 한 트랜잭션에 저장합니다. DB 저장이 끝난 뒤 [이벤트 발행기](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ReportOutbox.java)가 Kafka에 완료를 알립니다. 발행에 실패하면 같은 이벤트 ID로 다시 시도합니다.

<details>
<summary>원본을 저장한 직후 수집기가 멈추면 어떻게 될까?</summary>

Kafka 오프셋을 먼저 확정하면 저장에 실패한 원본을 건너뛸 수 있습니다. 그래서 원본과 저장 명세를 기록한 뒤 오프셋을 확정했습니다. 그사이에 수집기가 멈춰 같은 배치를 다시 받아도 저장한 내용과 일치하면 중복으로 처리합니다. 같은 ID에 내용이 다르면 기존 원본을 유지하고 충돌 사유를 따로 기록합니다.

[저장 실패와 재시작 테스트](data/pipeline-tests/test_raw_run.py)

</details>

## 문제 해결

### 1. 한 건의 분석 오류가 나머지 작업까지 멈추는 문제

개발 단계의 파일 기반 Python 워커는 모델 계산 중 예상하지 못한 예외가 발생하면 처리 루프를 빠져나갔습니다. 50번째 작업이 실패하면 뒤에 있던 정상 작업 50건도 결과를 받지 못했습니다.

모델 계산에서 발생한 예외는 해당 작업에 실패 사유를 남기고 다음 작업으로 넘어가도록 바꿨습니다. 저장소 입출력 오류는 다음 주기에 재시도하도록 구분했습니다.

| 100건 중 오류 위치 | 변경 전 발행 | 변경 후 발행 | 추가로 처리한 정상 작업 |
| --- | ---: | ---: | ---: |
| 10번째 | 9건 | 99건 | 90건 |
| **50번째** | **49건** | **99건** | **50건** |
| 90번째 | 89건 | 99건 | 10건 |
| 오류 없음 | 100건 | 100건 | 0건 |

<details>
<summary>실험 조건과 검증 방법</summary>

같은 러닝 샘플의 이벤트 ID와 분석 차수를 바꿔 작업 100건을 구성했습니다. 지정한 순번에서만 `RuntimeError`를 발생시키고 첫 처리 주기에 로컬 발행 함수가 받은 결과를 셌습니다. 변경 후에는 장애 조건마다 서로 다른 결과 ID 99개를 확인했고, 다음 주기에 중복 발행은 없었습니다.

이 실험은 개발용 Python 워커에서 수행했습니다. [서비스 연동 단계](backend/worker-app/WORKER-ONLY-PIPELINE.md)에서는 Java 워커가 입력 조회와 결과 저장을 담당합니다.

</details>

[작업별 예외 처리](data/analysis-worker/paceon_analysis/worker.py) · [실패 격리와 재시작 테스트](data/analysis-worker/tests/test_worker.py)

### 2. 일요일 러닝을 월요일로 정정하면 어느 주에 들어갈까?

주차별로 데이터를 나눈 뒤 최신 기록을 고르면 이전 주에는 원본이, 다음 주에는 정정본이 남습니다. 먼저 전체 입력에서 같은 러닝의 최신 버전을 하나만 고른 뒤, 시작 시각을 한국 시간으로 변환해 주차를 계산했습니다.

| 동일한 러닝 | 시작 시각 | 거리 | 정정 후 집계 |
| --- | --- | ---: | --- |
| 최초 기록 | 일요일 23:59:59 | 3,000m | 이전 주에서 제외 |
| 정정 기록 | 월요일 00:00:00 | 3,900.5m | 다음 주에 **3,900.5m** 반영 |
| 최초 기록 재전송 | 일요일 23:59:59 | 3,000m | 기존 집계 결과 재사용 |

정정 전 기록을 지난주 합계에서 빼기 위해 전체 입력을 다시 집계했습니다. 대신 입력이 늘수록 계산 비용이 커집니다. 증분 집계로 전환할 때는 정정 전후의 두 주를 모두 갱신해야 합니다.

[최신 버전 선택과 집계](data/spark/paceon_spark/weekly.py) · [주차 이동과 재전송 테스트](data/pipeline-tests/test_weekly_runtime.py)

### 3. 첫 러닝을 마쳤는데 다음 테스트가 잠기는 문제

첫 번째 20분 러닝을 마친 일부 사용자에게 다음 테스트가 열리지 않았습니다. 모델에는 첫 단계에서 초기화를 끝내는 분기가 있었지만, 개인별 페이스를 계산하려면 6분·12분 테스트 기록도 필요했습니다. 이 분기를 제거하고 각 테스트의 진행 상태와 개인화 훈련을 시작할 수 있는 상태를 구분했습니다.

- **Python 모델**은 세 종류의 테스트가 모두 유효할 때 러너 상태를 생성합니다. 재시도에 실패해도 앞서 성공한 기록을 유지합니다.
- **Java 워커**는 결과의 사용자 ID, 세 테스트의 완료 상태, 서로 다른 러닝 ID 세 개를 확인한 뒤 추천에 쓸 상태를 저장합니다.
- **훈련 추천**은 사용 가능한 시간도 반영합니다. 예를 들어 9분 안에 고강도 훈련(Z5)을 구성하기 어려우면 편안한 강도(Z2)로 조정합니다.

[테스트 상태 계산](data/model-service/paceon_model_service/test_status.py) · [저장 전 검증](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceStateContract.java) · [재시도 테스트](data/model-service/tests/test_service_analysis.py) · [훈련 강도 조정 테스트](data/model-service/tests/test_prescription_api.py)

## 팀 구성

| 이름 | 역할 | 주요 담당 업무 |
| --- | --- | --- |
| **최상진** | **팀장 · 기획 · 데이터** | **원본 수집, 주간 집계, 분석 워커, 초기 테스트 검증과 훈련 추천** |
| 박재욱 | 데이터 · AI | AI 해설 생성과 응답 검증, 페이스·심박 그래프 |
| 정시영 | 프론트엔드 | 워치 운동 세션, 모바일 러닝 기록과 동의 화면 |
| 오현민 | 프론트엔드 | 온보딩, 랭킹·배지 화면, 코칭 음성 팩 연동 |
| 장미지 | 백엔드 | 인증·회원 API, 러닝 랭킹, 티어 전환, DB 마이그레이션 |
| 임건애 | 백엔드 · 인프라 | 러닝 배치 전송 API, 분석 재시도, 워커 배포와 배지 지급 연동 |

## 실행과 검증

[모바일 앱](apps/mobile/README.md) · [워치 앱](apps/watch/README.md) · [원본 수집](data/README.raw-run.md) · [주간 배치 실행과 복구](data/README.operations.md)

<details>
<summary>로컬에서 원본 수집과 분석 워커 테스트 실행하기</summary>

Python 3.12 이상과 PowerShell을 사용합니다. 저장소 루트에서 아래 명령을 실행하면 테스트용 러닝 샘플과 임시 저장소로 검증할 수 있습니다.

```powershell
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install ./data ./data/running-model
.\.venv\Scripts\python.exe -m unittest discover -s data/pipeline-tests -p "test_raw_run.py" -v
.\.venv\Scripts\python.exe -m unittest discover -s data/analysis-worker/tests -p "test_worker.py" -v
```

원본 수집 테스트는 같은 배치의 재전송, 내용이 다른 배치의 충돌, 저장 실패 시 Kafka 오프셋 유지를 확인합니다. 워커 테스트는 실패한 작업의 격리와 입출력 오류 재시도를 확인합니다.

</details>

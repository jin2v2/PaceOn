<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/popo.webp">
  <img src="paceon-docs/store-assets/ko-KR/source/logo.png" width="165" alt="Pace On 러닝 코치" />
</picture>

# Pace On

**세 번의 테스트로 내 페이스를 찾고, 달리는 동안 포포의 목소리로 확인하는 러닝 코치**

🏆 **삼성 청년 SW · AI 아카데미(SSAFY) 15기 특화 프로젝트 우수상**<br>
2026.08 – 2026.09　·　6인 팀 ISIXS

[**최상진의 역할**](#개인-기여)　팀장 · 기획 · 데이터 파이프라인 · 훈련 추천

[서비스 소개](#서비스-소개) · [문제 해결](#문제-해결) · [시스템 아키텍처](#시스템-아키텍처) · [기술 스택](#기술-스택) · [팀 구성](#팀-구성) · [회고](#회고와-개선-방향) · [실행과 검증](#실행과-검증)

</div>

## 서비스 소개

**1km를 6분에 달리면 나에게 맞는 속도일까요?** 같은 페이스도 누군가에게는 편하고, 누군가에게는 끝까지 유지하기 어렵습니다. 처음 세 번의 러닝으로 수행 수준을 추정하고, 오늘 달릴 시간과 강도에 맞춰 구간별 목표 페이스를 제안합니다.

**러닝 테스트 3회 → 맞춤 훈련 → 음성 안내 → 기록 분석 → 다음 훈련 추천**

<details>
<summary>훈련 계획과 실시간 코칭 화면, 기록 공유 기능 보기</summary>

| 구간별 훈련 계획 | 실시간 코칭 |
| :---: | :---: |
| <a href="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png" width="190" alt="준비 운동부터 마무리까지 구간별 목표 페이스와 심박" /></a> | <a href="paceon-docs/store-assets/ko-KR/source/screens/03-live.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/03-live.png" width="190" alt="달리는 중 거리와 시간, 페이스, 심박을 표시하는 화면" /></a> |

러닝을 마치면 사진에 경로와 기록 스티커를 붙여 저장할 수 있습니다. 같은 티어의 러너들과 주간 누적 거리를 비교하고, 활동 조건을 달성하면 배지를 받습니다.

</details>

### 서비스 화면

워치에서 포포와 함께 달리기를 시작합니다. 화면을 옆으로 넘기면 심박수, 누적 거리, 페이스를 차례로 볼 수 있습니다. 잠시 쉬었다 뛸 때도 워치에서 바로 운동을 멈추고 재개할 수 있습니다.

<p align="center">
  <a href="assets/readme/watch-popo.png"><img src="assets/readme/watch-popo.png" width="224" alt="포포와 달리기 화면과 운동 일시정지 버튼이 보이는 워치" /></a>
  &nbsp;&nbsp;&nbsp;
  <a href="assets/readme/watch-heart-rate.png"><img src="assets/readme/watch-heart-rate.png" width="224" alt="러닝 중 심박수 148bpm을 표시하는 워치" /></a>
</p>

### 포포의 음성 안내

달리는 중에는 손목을 보지 않아도 됩니다. 설정한 거리를 지날 때마다 휴대폰에서 포포가 누적 거리, 구간 페이스, 운동 시간을 읽어 줍니다. 유효한 심박 기록이 있으면 구간 평균 심박수도 알려 줍니다.

팀이 실시간 음성 합성을 시험했을 때 평균 **19초**가 걸렸습니다. 1km를 6분에 달리는 러너는 안내를 기다리는 동안 약 53m를 더 갑니다. 그래서 Qwen3-TTS로 [음성 클립 1,290개](models/voice-build/README_voice.md)를 미리 만들고, 휴대폰이 워치 기록에 맞는 음성을 골라 재생하도록 했습니다.

<details>
<summary><strong>음성 안내 예시와 거리 설정, 재연결 처리 보기</strong></summary>

<table>
  <tr>
    <td width="205" align="center"><a href="apps/mobile/test/goldens/settings_audio.png"><img src="apps/mobile/test/goldens/settings_audio.png" width="178" alt="1km마다 거리 음성 안내를 받도록 설정한 화면" /></a></td>
    <td valign="middle">
      <strong>1km를 6분 15초에 달렸다면</strong>
      <p>“일킬로미터 달렸어.”<br>“방금 페이스는 육분 십오초야. 지금처럼 가자.”</p>
      <ul>
        <li><strong>거리 안내</strong>는 기본 1km 간격이며 2·3·5km로 바꾸거나 끌 수 있습니다.</li>
        <li><strong>시작·수동 일시정지·재개·종료</strong> 안내는 거리 설정과 별도로 들을 수 있습니다.</li>
        <li><strong>메트로놈</strong>은 분당 120~200박으로 조절할 수 있고, 포포가 말하는 동안에는 잠시 음소거됩니다.</li>
      </ul>
    </td>
  </tr>
</table>

휴대폰과 워치가 다시 연결되면 지난 구간의 원본을 동기화하되, 지나간 거리 안내를 몰아서 재생하지 않습니다.

[거리 통과 판정](apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/DistanceReminderGate.kt) · [음성 클립 선택](apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningVoicePack.kt) · [재생과 메트로놈 제어](apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/audio/RunningAudioService.kt) · [중복·재연결 테스트](apps/mobile/android/app/src/test/kotlin/com/isixs/paceon/audio/DistanceReminderGateTest.kt)

</details>

### 러닝 테스트 3회 후, 휴대폰으로 보는 분석 리포트

달리기를 마치면 목표와 실제 페이스를 비교하고 다음 훈련의 권장 거리를 확인합니다.

| 페이스와 심박 변화 | AI 러닝 해설 | 예상 기록과 다음 훈련 |
| :---: | :---: | :---: |
| <a href="assets/readme/run-chart.jpg"><img src="assets/readme/run-chart.jpg" width="240" alt="30분 러닝 중 22분 10초 지점의 페이스 6분 1초/km와 심박수 141bpm" /></a> | <a href="assets/readme/run-coaching.jpg"><img src="assets/readme/run-coaching.jpg" width="240" alt="4.84km 러닝의 구간별 리듬과 후반 심박 변화를 설명하는 AI 리포트" /></a> | <a href="assets/readme/run-progress.png"><img src="assets/readme/run-progress.png" width="240" alt="5km와 10km 예상 기록 변화, 이번 주 3회 러닝과 다음 러닝 최대 거리 6.50km" /></a> |

왼쪽 두 화면은 **30분 동안 4.84km**를 달린 기록입니다. 그래프와 AI 해설에서 후반에 심박수가 높아진 구간을 확인할 수 있습니다. 오른쪽은 한 주에 세 번, 총 **14.80km**를 달린 예시로 다음 러닝은 최대 **6.50km**를 권장합니다.

## 개인 기여

오늘의 러닝 기록은 다음 훈련을 정하는 기준이 됩니다. 저는 팀장으로서 앱·백엔드 담당자와 **어떤 기록을 훈련 추천에 쓸 수 있는지** 정했습니다.

| 담당 영역 | 직접 구현하고 검증한 내용 |
| --- | --- |
| [훈련 추천](#1-첫-러닝을-마쳤는데-다음-테스트가-잠기는-문제) | 테스트 기록 선택, 러닝 수행 수준 추정, 훈련 계획 생성과 저장 전 검증 |
| [원본 수집](#2-연결이-끊겼다가-같은-기록이-다시-오면) | Kafka로 받은 배치의 중복·충돌 판별과 HDFS 저장 |
| [분석 오류 격리](#3-한-건의-오류가-다음-기록의-분석까지-멈추는-문제) | 개발용 Python 워커의 실패 작업 격리와 재시도 |
| [주간 집계](#4-일요일-밤의-러닝을-월요일로-정정하면) | 로컬 PySpark 배치에서 기록 정정과 재전송 검증 |

## 문제 해결

### 1. 첫 러닝을 마쳤는데 다음 테스트가 잠기는 문제

첫 20분 러닝에서는 심박과 지속 능력을 확인합니다. 이어서 6분과 12분 동안 각각 달린 기록으로 [러닝 수행 수준(VDOT)](data/running-model/src/running_model/test_model.py)을 추정합니다. 초기 모델은 첫 20분 러닝만으로 테스트를 모두 마쳤다고 판단했습니다. 그 결과 일부 러너는 다음 테스트를 시작할 수 없었습니다.

팀과 **러닝 한 건의 완료**와 **훈련을 추천할 수 있는 상태**를 구분했습니다. Python 모델에서 세 종류의 유효한 기록을 고르고, Java 워커가 서로 다른 러닝 ID 세 개를 확인한 뒤에만 추천에 쓸 상태를 저장하도록 했습니다.

<details>
<summary><strong>모델·백엔드·앱이 공유하는 완료 기준</strong></summary>

세 테스트를 마친 러너가 시간과 강도를 선택하면 그에 맞춰 [훈련 계획](data/running-model/src/running_model/session_builder.py)을 구성합니다. [9분만 달릴 수 있는 테스트 사례](data/model-service/tests/test_prescription_api.py)에서는 고강도 훈련을 소화하기 어려워 편안한 강도로 조정했습니다.

- **Python 모델**은 세 종류의 테스트가 모두 유효할 때 러너 상태를 생성합니다. 재시도에 실패해도 앞서 성공한 기록을 유지합니다.
- **Java 워커**는 결과의 사용자 ID, 세 테스트의 완료 상태, 서로 다른 러닝 ID 세 개를 확인한 뒤 추천에 쓸 상태를 저장합니다.
- **앱**은 서버가 반환한 다음 테스트를 안내합니다. 세 테스트를 모두 마쳐도 분석 결과가 준비될 때까지는 완료로 표시하지 않습니다.

[테스트 상태 계산](data/model-service/paceon_model_service/test_status.py) · [저장 전 검증](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceStateContract.java) · [재시도 테스트](data/model-service/tests/test_service_analysis.py) · [워커 상태 검증 테스트](backend/worker-app/src/test/java/com/isixs/paceon/worker/service/ServiceStateContractTest.java)

</details>

### 2. 연결이 끊겼다가 같은 기록이 다시 오면?

세 테스트를 구분하려면 같은 러닝이 두 번 도착해도 한 번만 세야 합니다. 워치는 휴대폰과 연결이 끊기면 기록을 보관했다가 다시 보냅니다. 서버에서도 원본 저장 직후 수집기가 멈추면 같은 배치가 다시 도착할 수 있습니다.

[HDFS에 원본을 저장하고 체크섬을 검증](data/hadoop/paceon_hadoop/raw_lake.py#L71-L112)한 뒤 저장 명세를 기록하고, 그다음 [Kafka 오프셋을 확정](data/kafka/paceon_kafka/raw.py#L62-L90)했습니다. 저장이 실패하면 다시 처리할 수 있고, 같은 러닝 ID와 배치 ID로 같은 내용이 오면 중복으로 처리합니다.

<details>
<summary><strong>내용이 다른 배치와 분석 중 바뀐 기록 처리</strong></summary>

같은 ID로 다른 내용이 들어오면 기존 원본을 유지하고 충돌 사유를 별도로 기록합니다. 형식 오류와 충돌은 거절 기록을 저장한 뒤 오프셋을 확정합니다. [저장 실패·충돌·재시작 테스트](data/pipeline-tests/test_raw_run.py)

**분석 중에 기록이 바뀌면 어떻게 처리할까?** [Java 워커](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServicePipeline.java)는 종료된 러닝을 읽어 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 분석을 요청합니다. 저장 직전에 입력을 다시 확인해 분석 도중 기록이 바뀌었다면 이전 결과를 반영하지 않습니다.

입력이 그대로라면 분석 결과, 러너 상태, 발행할 이벤트를 한 트랜잭션에 저장합니다. DB 저장이 끝난 뒤 [이벤트 발행기](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ReportOutbox.java)가 Kafka에 완료를 알립니다. 발행에 실패하면 같은 이벤트 ID로 다시 시도합니다.

</details>

### 3. 한 건의 오류가 다음 기록의 분석까지 멈추는 문제

개발 단계의 [파일 기반 Python 워커](data/analysis-worker/README.md)는 모델 계산 중 예외가 발생하면 뒤에 대기하던 작업까지 멈췄습니다. 계산에 실패한 작업은 사유를 남겨 격리하고, 저장소 입출력 오류는 다음 주기에 다시 시도하도록 바꿨습니다.

**로컬 실험**　100건 중 50번째 작업에서 오류를 일으켰을 때 첫 처리 주기에 발행한 정상 결과가 **49건에서 99건**으로 늘었습니다. 실패한 한 건만 격리하고 뒤에 대기하던 50건을 모두 처리했습니다.

<details>
<summary><strong>오류 위치별 결과와 실험 조건</strong></summary>

| 100건 중 오류 위치 | 변경 전 발행 | 변경 후 발행 | 추가로 처리한 정상 작업 |
| --- | ---: | ---: | ---: |
| 10번째 | 9건 | 99건 | 90건 |
| **50번째** | **49건** | **99건** | **50건** |
| 90번째 | 89건 | 99건 | 10건 |
| 오류 없음 | 100건 | 100건 | 0건 |

같은 러닝 샘플의 이벤트 ID와 분석 차수를 바꿔 작업 100건을 구성했습니다. 지정한 순번에서만 `RuntimeError`를 발생시키고 첫 처리 주기에 로컬 발행 함수가 받은 결과를 셌습니다. 변경 후에는 장애 조건마다 서로 다른 결과 ID 99개를 확인했고, 다음 주기에 중복 발행은 없었습니다.

[작업별 예외 처리](data/analysis-worker/paceon_analysis/worker.py) · [실패 격리와 재시작 테스트](data/analysis-worker/tests/test_worker.py)

</details>

### 4. 일요일 밤의 러닝을 월요일로 정정하면?

같은 러닝의 시작 시각을 정정하면 이전 주와 다음 주에 거리가 중복으로 잡힐 수 있습니다. **로컬 PySpark 검증 배치**에서는 러닝별 최신 기록을 먼저 고른 뒤 한국 시간 기준으로 주를 나눴습니다.

| 동일한 러닝 | 시작 시각 | 거리 | 정정 후 집계 |
| --- | --- | ---: | --- |
| 최초 기록 | 일요일 23:59:59 | 3,000m | 이전 주에서 제외 |
| 정정 기록 | 월요일 00:00:00 | 3,900.5m | 다음 주에 **3,900.5m** 반영 |
| 최초 기록 재전송 | 일요일 23:59:59 | 3,000m | 기존 집계 결과 재사용 |

<details>
<summary><strong>재전송을 확인한 방법과 전체 재집계 비용</strong></summary>

정정 전 기록을 지난주 합계에서 빼기 위해 검증 배치에서 전체 입력을 다시 집계했습니다. 대신 입력이 늘수록 계산 비용이 커집니다. 증분 집계로 전환할 때는 정정 전후의 두 주를 모두 갱신해야 합니다.

[최신 버전 선택과 집계](data/spark/paceon_spark/weekly.py) · [주차 이동과 재전송 테스트](data/pipeline-tests/test_weekly_runtime.py)

</details>

## 시스템 아키텍처

[![워치와 휴대폰 간 데이터 동기화, Spring Boot API와 저장소, Java 워커와 Python 모델, 원본 보관 및 AI 해설 흐름](assets/readme/system-overview.png)](assets/readme/system-overview.png)

### 러닝 기록의 세 가지 처리 경로

개발 서버에서는 [Java 워커](backend/worker-app/WORKER-ONLY-PIPELINE.md)가 PostgreSQL에서 종료된 러닝을 읽고 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 계산을 요청합니다. 원본은 Kafka를 거쳐 HDFS에 보관합니다. 앱의 주간 리포트는 PostgreSQL에서 계산하며, PySpark 집계는 별도 샘플로 로컬에서 검증했습니다.

[![① 워치와 모바일에서 전송한 기록을 Java 워커와 Python 모델이 분석해 PostgreSQL에 저장합니다. ② Kafka 원본은 HDFS에 보관합니다. ③ 종료 요약 샘플은 별도로 PySpark에서 집계합니다.](assets/readme/architecture.png)](assets/readme/architecture.png)

**설계 결정과 이유**

| 상황 | 선택한 방식 | 이유 |
| --- | --- | --- |
| 분석 도중 입력이 바뀜 | 결과 저장 직전에 입력을 다시 대조 | 이전 기록으로 계산한 추천을 저장하지 않습니다. |
| 원본 저장 중 수집기가 멈춤 | 저장 검증 후 Kafka 오프셋 확정 | 저장을 마치지 못한 배치를 다시 읽을 수 있습니다. |
| 시작 시각 정정으로 주차가 바뀜 | 최신 기록을 먼저 선택한 뒤 주간 집계 | 이전 주와 다음 주에 같은 러닝이 남는 일을 막습니다. |

<details>
<summary><strong>개발 서버와 로컬 검증 범위 · 워치 동기화와 배포 구성</strong></summary>

| 구분 | 처리 방식 |
| --- | --- |
| **개발 서버 · 분석과 추천** | [Java 워커](backend/worker-app/WORKER-ONLY-PIPELINE.md)가 PostgreSQL에서 종료된 러닝을 읽고 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 계산을 요청합니다. Java 워커가 결과를 검증해 저장하고 Kafka로 완료를 알립니다. |
| **앱 · 주간 리포트** | 앱이 조회하는 통계는 [주간 리포트 서비스](backend/api-app/src/main/java/com/isixs/paceon/api/report/service/WeeklyReportService.java)가 PostgreSQL에 저장된 러닝 결과로 계산합니다. |
| **로컬 검증** | [Python 워커](data/analysis-worker/README.md)로 오류 격리를, [PySpark](data/spark/paceon_spark/weekly.py)로 주차 정정과 재전송을 검증했습니다. |

- **워치와 휴대폰**은 [두 경로로 센서 데이터를 전달](apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/sync/WearDataLayerClient.kt)합니다. 화면은 `MessageClient`로 즉시 갱신하고, 원본은 `DataClient`에 보관한 뒤 휴대폰의 Room DB에 저장이 끝나면 전송 항목을 정리합니다.
- **원본 보관**　서버가 Kafka로 전달한 러닝 배치를 [수집기가 검증하고 HDFS에 저장](data/README.raw-run.md)합니다.
- **AI 해설과 배지**　분석 완료 이벤트를 받아 처리합니다. [AI 해설 검증기](backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/CommentResponseValidator.java)는 분석 자료에 없는 숫자가 설명에 섞이는지 확인합니다.

- **서버 구성**　[개발용 Java 워커](infrastructure/service-server/compose.worker.yaml)는 API·DB와 같은 서비스 서버에서 실행합니다. 모델 계산과 원본 보관은 [데이터 서버](infrastructure/data-server/README.md#L114-L116)가 담당합니다. 공개 [배포 설정](infrastructure/service-server/README.md#L214-L218)에서는 Java 리포트 워커의 운영 배포를 활성화하지 않았습니다.

</details>

## 기술 스택

| 영역 | 주요 기술 | 역할 |
| --- | --- | --- |
| 앱 · 워치 | <img src="assets/readme/flutter.png" height="22" alt="Flutter" /> <img src="assets/readme/kotlin.png" height="22" alt="Kotlin" /> | Android 앱, Wear OS 운동 세션과 센서 연동 |
| 백엔드 | <img src="assets/readme/java.png" height="22" alt="Java" /> <img src="assets/readme/spring.png" height="22" alt="Spring Boot" /> <img src="assets/readme/postgresql.png" height="22" alt="PostgreSQL" /> <img src="assets/readme/redis.png" height="22" alt="Redis" /> | 인증, 러닝 기록과 리포트 조회 |
| 데이터 | <img src="assets/readme/python.png" height="22" alt="Python" /> <img src="assets/readme/apachekafka.png" height="22" alt="Apache Kafka" /> <img src="assets/readme/hadoop.png" height="22" alt="HDFS" /> <img src="assets/readme/apachespark.png" height="22" alt="PySpark" /> | 원본 보관, 집계 검증, 훈련 추천 |
| 음성 · AI | Qwen3-TTS · Opus · GMS | 포포의 음성 제작과 운동 후 AI 해설 |
| 배포 | <img src="assets/readme/nginx.png" height="22" alt="Nginx" /> <img src="assets/readme/docker.png" height="22" alt="Docker" /> <img src="assets/readme/gitlab.png" height="22" alt="GitLab CI/CD" /> | HTTPS 요청 전달, AWS Lightsail 서버별 배포 |

## 팀 구성

| 이름 | 역할 | 주요 담당 업무 |
| --- | --- | --- |
| **최상진** | **팀장 · 기획 · 데이터** | **원본 수집, 주간 집계 검증, 분석 워커, 초기 테스트 검증과 훈련 추천** |
| 박재욱 | 데이터 · AI | AI 해설 생성과 응답 검증, 페이스·심박 그래프 |
| 정시영 | 프론트엔드 | 워치 운동 세션, 모바일 러닝 기록과 동의 화면 |
| 오현민 | 프론트엔드 | 온보딩, 랭킹·배지 화면, 코칭 음성 팩 연동 |
| 장미지 | 백엔드 | 인증·회원 API, 러닝 랭킹, 티어 전환, DB 마이그레이션 |
| 임건애 | 백엔드 · 인프라 | 러닝 배치 전송 API, 분석 재시도, 워커 배포와 배지 지급 연동 |

### 추가 기여

팀장으로서 기획 문서를 관리하고 [코드 리뷰 양식](.gitlab/merge_request_templates/Default.md)에 변경 이유와 테스트 방법을 함께 남기도록 했습니다. 백엔드 팀과는 [분석 결과와 훈련 추천 API의 입출력 규칙](data/model-service/BACKEND-HANDOFF.md)을 정리했습니다.

<details>
<summary><strong>앱·백엔드와 초기 테스트 진행 단계를 맞춘 과정</strong></summary>

초기 테스트에서 앱과 서버의 진행 상태가 달라졌을 때는 **어떤 기록을 완료로 볼지** 팀과 기준을 맞췄습니다. 저는 Python 모델의 기록 선택과 Java 워커의 저장 전 검증을 맡았습니다. 백엔드 팀은 [완료 판정](backend/api-app/src/main/java/com/isixs/paceon/api/testrun/service/InitialTestReadinessService.java)을 한곳에 모았고, 앱은 [서버가 알려 준 다음 단계](apps/mobile/lib/services/initial_test_progress.dart)를 우선 표시하도록 연결했습니다.

</details>

## 회고와 개선 방향

워치가 보낸 값은 즉시 보여 줘야 하지만, 운동이 끝난 뒤에는 누락과 정정까지 반영해 다시 계산할 수 있어야 했습니다. 팀원들과 화면 표시, 원본 저장, 분석 완료의 기준을 나눠 보니 연결이 끊기거나 분석이 늦어질 때 어느 단계부터 복구할지 명확해졌습니다.

이번 주간 집계는 단일 HDFS DataNode와 로컬 Spark 환경에서 정합성을 검증했습니다. 다음에는 여러 노드에서 같은 입력을 재처리하며 처리량과 장애 복구 시간을 측정하고, 전체 재집계와 변경된 주만 다시 계산하는 방식의 비용을 비교하려 합니다.

## 실행과 검증

[모바일 앱](apps/mobile/README.md) · [워치 앱](apps/watch/README.md) · [원본 수집](data/README.raw-run.md) · [주간 배치 실행과 복구](data/README.operations.md)

**코드 둘러보기**　[수집기](data/kafka/paceon_kafka/) · [분석 워커](backend/worker-app/) · [훈련 모델](data/running-model/) · [주간 집계](data/spark/paceon_spark/)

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

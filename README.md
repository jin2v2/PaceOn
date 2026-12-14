<div align="center">

<img src="assets/popo.webp" width="84" alt="달리는 포포" />

# Pace On

**내게 맞는 페이스를 찾고, 달리는 동안 포포의 목소리로 확인하는 러닝 코치**

🏆 **삼성 청년 SW · AI 아카데미(SSAFY) 15기 특화 프로젝트 우수상**<br>
2026.08 – 2026.09　·　6인 팀 ISIXS

**러닝 원본 수집부터 맞춤 훈련 추천까지**　Kafka · HDFS · Python · Java

[서비스 소개](#서비스-소개) · [서비스 화면](#서비스-화면) · [기술 스택](#기술-스택) · [시스템 아키텍처](#시스템-아키텍처) · [팀 구성](#팀-구성) · [개인 기여](#개인-기여) · [문제 해결](#문제-해결) · [실행과 검증](#실행과-검증)

</div>

[**최상진의 담당 업무**](#개인-기여)　팀장 · 기획 · 데이터 파이프라인 · 훈련 추천

> **분석 한 건이 실패해도 나머지 러닝은 처리하도록 개선했습니다.**<br>
> 개발용 Python 워커에서 100건 중 50번째 작업에 오류를 넣어 비교했습니다. 로컬 실험에서 첫 처리 주기에 발행한 정상 결과가 [**49건에서 99건**](#문제-해결)으로 늘었습니다.

## 서비스 소개

같은 **1km당 6분**도 누군가에게는 편하고, 누군가에게는 끝까지 유지하기 어려운 속도입니다. 저희 팀은 달리기 전, 달리는 중, 달린 뒤에 러너가 마주하는 세 가지 고민에서 출발했습니다.

<table>
  <thead><tr><th width="200">러너의 고민</th><th>Pace On에서 할 수 있는 일</th></tr></thead>
  <tbody>
    <tr><td><strong>출발 전</strong><br>어느 속도로 뛸까?</td><td>세 번의 러닝 테스트로 수행 수준을 파악합니다. 오늘 달릴 시간과 강도를 고르면 구간별 목표 페이스를 제안합니다.</td></tr>
    <tr><td><strong>달리는 중</strong><br>지금 페이스는 어떨까?</td><td>워치가 거리와 심박을 측정하면 휴대폰에서 <a href="#포포의-음성-안내">포포가 구간 기록을 읽어 줍니다.</a> 메트로놈을 켜고 원하는 박자에 발걸음을 맞출 수도 있습니다.</td></tr>
    <tr><td><strong>달린 뒤</strong><br>다음엔 어떻게 뛸까?</td><td>목표와 실제 페이스, 심박 변화를 그래프로 비교합니다. AI 해설로 오늘의 기록을 이해하고 다음 훈련을 선택합니다.</td></tr>
  </tbody>
</table>

## 서비스 화면

### 러닝 테스트 3회 후, 휴대폰으로 보는 분석 리포트

처음 세 번의 테스트로 러닝 수행 수준(VDOT)을 추정합니다. 이후에는 러닝을 마칠 때마다 **구간별 페이스와 심박 변화**를 살펴보고 **다음 훈련의 권장 거리**를 확인할 수 있습니다.

| 페이스와 심박 변화 | AI 러닝 해설 | 예상 기록과 다음 훈련 |
| :---: | :---: | :---: |
| <a href="assets/readme/run-chart.jpg"><img src="assets/readme/run-chart.jpg" width="240" alt="30분 러닝 중 22분 10초 지점의 페이스 6분 1초/km와 심박수 141bpm" /></a> | <a href="assets/readme/run-coaching.jpg"><img src="assets/readme/run-coaching.jpg" width="240" alt="4.84km 러닝의 구간별 리듬과 후반 심박 변화를 설명하는 AI 리포트" /></a> | <a href="assets/readme/run-progress.png"><img src="assets/readme/run-progress.png" width="240" alt="5km와 10km 예상 기록 변화, 이번 주 3회 러닝과 다음 러닝 최대 거리 6.50km" /></a> |

- **왼쪽과 가운데** · 30분 동안 4.84km를 달린 기록입니다. 그래프를 짚으면 같은 시점의 페이스와 심박수가 보입니다. AI는 중간 구간에서 리듬이 일정했고 후반에 심박수가 조금 높아졌다고 설명합니다.
- **오른쪽** · 한 주에 세 번, 총 14.80km를 달린 예시입니다. 5km 예상 기록이 24분 03초에서 23분 54초로 바뀌었고, 다음 러닝은 최대 6.50km까지 권장합니다.

<details>
<summary>훈련 계획과 실시간 코칭 화면, 기록 공유 기능 보기</summary>

| 구간별 훈련 계획 | 실시간 코칭 |
| :---: | :---: |
| <a href="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/02-plan.png" width="190" alt="준비 운동부터 마무리까지 구간별 목표 페이스와 심박" /></a> | <a href="paceon-docs/store-assets/ko-KR/source/screens/03-live.png"><img src="paceon-docs/store-assets/ko-KR/source/screens/03-live.png" width="190" alt="달리는 중 거리와 시간, 페이스, 심박을 표시하는 화면" /></a> |

러닝을 마치면 사진에 경로와 기록 스티커를 붙여 저장할 수 있습니다. 같은 티어의 러너들과 주간 누적 거리를 비교하고, 활동 조건을 달성하면 배지를 받습니다.

</details>

### 손목에서 확인하는 실시간 기록

<p align="center">
  <a href="assets/readme/watch-popo.png"><img src="assets/readme/watch-popo.png" width="224" alt="포포와 달리기 화면과 운동 일시정지 버튼이 보이는 워치" /></a>
  &nbsp;&nbsp;&nbsp;
  <a href="assets/readme/watch-heart-rate.png"><img src="assets/readme/watch-heart-rate.png" width="224" alt="러닝 중 심박수 148bpm을 표시하는 워치" /></a>
</p>

**포포와 달리기** 화면을 옆으로 넘기면 **현재 심박수**를 크게 볼 수 있습니다. 한 번 더 넘기면 누적 거리, 그다음에는 페이스가 표시됩니다. 워치에서 바로 운동을 일시정지할 수 있고, 휴대폰과 연결이 끊겨도 기록을 보관했다가 다시 연결되면 동기화합니다.

## 포포의 음성 안내

포포는 러너가 설정한 거리마다 누적 거리와 구간 페이스, 운동 시간을 읽어 줍니다. 유효한 심박 기록이 있으면 구간 평균 심박수도 안내합니다.

팀이 실시간 음성 합성을 시험했을 때 평균 **19초**가 걸렸습니다. 1km를 6분에 달리면 약 53m를 더 이동하는 시간입니다. 그래서 Qwen3-TTS로 [음성 클립 1,290개](models/voice-build/README_voice.md)를 미리 만들어 앱에 담았습니다. 러닝 중에는 휴대폰이 워치 기록으로 페이스를 계산하고 안내 시점에 맞춰 기기에 저장한 음성을 재생합니다.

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

## 기술 스택

| 영역 | 주요 기술 | 역할 |
| --- | --- | --- |
| 앱 · 워치 | <img src="assets/readme/flutter.png" height="22" alt="Flutter" /> <img src="assets/readme/kotlin.png" height="22" alt="Kotlin" /> | Android 앱, Wear OS 운동 세션과 센서 연동 |
| 백엔드 | <img src="assets/readme/java.png" height="22" alt="Java" /> <img src="assets/readme/spring.png" height="22" alt="Spring Boot" /> <img src="assets/readme/postgresql.png" height="22" alt="PostgreSQL" /> <img src="assets/readme/redis.png" height="22" alt="Redis" /> | 인증, 러닝 기록과 리포트 조회 |
| 데이터 | <img src="assets/readme/python.png" height="22" alt="Python" /> <img src="assets/readme/apachekafka.png" height="22" alt="Apache Kafka" /> <img src="assets/readme/hadoop.png" height="22" alt="HDFS" /> <img src="assets/readme/apachespark.png" height="22" alt="PySpark" /> | 원본 보관, 집계 검증, 훈련 추천 |
| 음성 · AI | Qwen3-TTS · Opus · GMS | 포포의 음성 제작과 운동 후 AI 해설 |
| 배포 | <img src="assets/readme/nginx.png" height="22" alt="Nginx" /> <img src="assets/readme/docker.png" height="22" alt="Docker" /> <img src="assets/readme/gitlab.png" height="22" alt="GitLab CI/CD" /> | HTTPS 요청 전달, AWS Lightsail 서버별 배포 |

## 시스템 아키텍처

[![워치와 휴대폰 간 데이터 동기화, Spring Boot API와 저장소, Java 워커와 Python 모델, 원본 보관 및 AI 해설 흐름](assets/readme/system-overview.png)](assets/readme/system-overview.png)

### 서비스에서 처리한 데이터와 별도로 검증한 작업

| 구분 | 처리 방식 |
| --- | --- |
| **서비스 · 운동 분석과 추천** | [Java 워커](backend/worker-app/WORKER-ONLY-PIPELINE.md)가 PostgreSQL에서 종료된 러닝을 읽고 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 계산을 요청합니다. Java 워커가 결과를 검증해 저장하고 Kafka로 완료를 알립니다. |
| **서비스 · 주간 리포트** | 앱이 조회하는 통계는 [주간 리포트 서비스](backend/api-app/src/main/java/com/isixs/paceon/api/report/service/WeeklyReportService.java)가 PostgreSQL에 저장된 러닝 결과로 계산합니다. |
| **개발 실험 · 장애 격리** | [파일 기반 Python 워커](data/analysis-worker/README.md)에서 모델 오류가 다음 작업에 미치는 영향을 비교했습니다. 상단의 49건과 99건은 이 실험에서 발행한 결과 수입니다. |
| **검증 배치 · 주간 집계** | [로컬 PySpark](data/spark/paceon_spark/weekly.py)로 종료 요약 샘플을 집계해 날짜 정정이나 원본 재전송이 주간 거리에 어떻게 반영되는지 확인했습니다. |

<details>
<summary><strong>워치 동기화, 원본 보관, AI 해설과 서버 배치 보기</strong></summary>

- **워치와 휴대폰**은 [두 경로로 센서 데이터를 전달](apps/watch/app/src/main/kotlin/com/isixs/paceon/watch/sync/WearDataLayerClient.kt)합니다. 화면은 `MessageClient`로 즉시 갱신하고, 원본은 `DataClient`에 보관한 뒤 휴대폰의 Room DB에 저장이 끝나면 전송 항목을 정리합니다.
- **원본 보관**　서버가 Kafka로 전달한 러닝 배치를 [수집기가 검증하고 HDFS에 저장](data/README.raw-run.md)합니다.
- **AI 해설과 배지**　분석 완료 이벤트를 받아 처리합니다. [AI 해설 검증기](backend/api-app/src/main/java/com/isixs/paceon/api/aicomment/service/CommentResponseValidator.java)는 분석 자료에 없는 숫자가 설명에 섞이는지 확인합니다.
- **서버 구성**은 사용자 요청과 데이터 처리에 맞춰 나눴습니다. 원본 저장과 분석이 몰릴 때 로그인과 기록 조회에 미치는 영향을 줄이기 위해 API와 DB는 서비스 서버에, 모델 계산과 원본 보관은 데이터 서버에 배치했습니다. [서비스 배포](infrastructure/service-server/README.md) · [데이터 처리 환경](infrastructure/data-server/README.md)

</details>

## 팀 구성

| 이름 | 역할 | 주요 담당 업무 |
| --- | --- | --- |
| **최상진** | **팀장 · 기획 · 데이터** | **원본 수집, 주간 집계, 분석 워커, 초기 테스트 검증과 훈련 추천** |
| 박재욱 | 데이터 · AI | AI 해설 생성과 응답 검증, 페이스·심박 그래프 |
| 정시영 | 프론트엔드 | 워치 운동 세션, 모바일 러닝 기록과 동의 화면 |
| 오현민 | 프론트엔드 | 온보딩, 랭킹·배지 화면, 코칭 음성 팩 연동 |
| 장미지 | 백엔드 | 인증·회원 API, 러닝 랭킹, 티어 전환, DB 마이그레이션 |
| 임건애 | 백엔드 · 인프라 | 러닝 배치 전송 API, 분석 재시도, 워커 배포와 배지 지급 연동 |

## 개인 기여

### 팀장 · 기획 및 협업

팀장으로서 기획 문서를 관리하고 [코드 리뷰 양식](.gitlab/merge_request_templates/Default.md)에 변경 이유와 테스트 방법을 함께 남기도록 했습니다. 백엔드 팀과는 [분석 결과와 훈련 추천 API의 입출력 규칙](data/model-service/BACKEND-HANDOFF.md)을 정리했습니다.

초기 테스트에서 앱과 서버의 진행 상태가 달라졌을 때는 **어떤 기록을 완료로 볼지** 팀과 기준을 맞췄습니다. 저는 Python 모델의 기록 선택과 Java 워커의 저장 전 검증을 맡았습니다. 백엔드 팀은 [완료 판정](backend/api-app/src/main/java/com/isixs/paceon/api/testrun/service/InitialTestReadinessService.java)을 한곳에 모았고, 앱은 [서버가 알려 준 다음 단계](apps/mobile/lib/services/initial_test_progress.dart)를 우선 표시하도록 연결했습니다.

### 데이터 파이프라인과 훈련 추천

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
      <td>별도 검증 배치에서 PySpark로 러닝별 최신 기록을 먼저 고른 뒤 한국 시간 기준으로 집계했습니다. 시작일을 일요일에서 월요일로 정정하면 <strong>새 주에만 거리와 시간</strong>이 남습니다.</td>
    </tr>
    <tr>
      <td align="center"><a href="data/analysis-worker/paceon_analysis/worker.py">장애 대응</a></td>
      <td>개발용 Python 워커에서 모델 계산 오류가 난 작업만 격리하고, 저장소 입출력 오류는 다음 처리 주기에 재시도하도록 구분했습니다.</td>
    </tr>
    <tr>
      <td align="center"><a href="data/running-model/src/running_model/session_builder.py">훈련 추천</a></td>
      <td>러너의 수행 수준과 운동 가능 시간에 맞춰 구간별 페이스를 계산했습니다. Python 모델과 Java 워커의 초기 테스트 완료 기준을 통일했습니다.</td>
    </tr>
  </tbody>
</table>

첫 20분 러닝에서 심박과 지속 능력을 확인하고, 6분·12분 러닝 기록으로 [수행 수준 지표인 VDOT](data/running-model/src/running_model/test_model.py)을 추정했습니다. 여기에 러너가 고른 시간과 강도를 반영해 준비 운동, 본 운동, 마무리 구간을 구성했습니다. 예를 들어 [운동 시간이 9분인 테스트](data/model-service/tests/test_prescription_api.py)에서는 요청한 고강도 훈련(Z5)을 소화하기에 시간이 짧아 편안한 강도(Z2)로 조정합니다.

<details>
<summary><strong>데이터 처리 상세도와 저장·재처리 기준 펼치기</strong></summary>

[![① 워치와 모바일에서 전송한 기록을 Java 워커와 Python 모델이 분석해 PostgreSQL에 저장합니다. ② Kafka 원본은 HDFS에 보관합니다. ③ 종료 요약 샘플은 별도로 PySpark에서 집계합니다.](assets/readme/architecture.png)](assets/readme/architecture.png)

**분석 중에 기록이 바뀌면 어떻게 처리할까?** [Java 워커](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServicePipeline.java)는 종료된 러닝을 읽어 [Python 모델](data/model-service/paceon_model_service/service_analysis.py)에 분석을 요청합니다. 저장 직전에 입력을 다시 확인해 분석 도중 기록이 바뀌었다면 이전 결과를 반영하지 않습니다.

입력이 그대로라면 분석 결과, 러너 상태, 발행할 이벤트를 한 트랜잭션에 저장합니다. DB 저장이 끝난 뒤 [이벤트 발행기](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ReportOutbox.java)가 Kafka에 완료를 알립니다. 발행에 실패하면 같은 이벤트 ID로 다시 시도합니다.

**원본을 저장한 직후 수집기가 멈추면 어떻게 될까?**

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

</details>

[작업별 예외 처리](data/analysis-worker/paceon_analysis/worker.py) · [실패 격리와 재시작 테스트](data/analysis-worker/tests/test_worker.py)

### 2. 일요일 러닝을 월요일로 정정하면 어느 주에 들어갈까?

주차별로 데이터를 나눈 뒤 최신 기록을 고르면 이전 주에는 원본이, 다음 주에는 정정본이 남습니다. 먼저 전체 입력에서 같은 러닝의 최신 버전을 하나만 고른 뒤, 시작 시각을 한국 시간으로 변환해 주차를 계산했습니다.

| 동일한 러닝 | 시작 시각 | 거리 | 정정 후 집계 |
| --- | --- | ---: | --- |
| 최초 기록 | 일요일 23:59:59 | 3,000m | 이전 주에서 제외 |
| 정정 기록 | 월요일 00:00:00 | 3,900.5m | 다음 주에 **3,900.5m** 반영 |
| 최초 기록 재전송 | 일요일 23:59:59 | 3,000m | 기존 집계 결과 재사용 |

정정 전 기록을 지난주 합계에서 빼기 위해 검증 배치에서 전체 입력을 다시 집계했습니다. 대신 입력이 늘수록 계산 비용이 커집니다. 증분 집계로 전환할 때는 정정 전후의 두 주를 모두 갱신해야 합니다.

[최신 버전 선택과 집계](data/spark/paceon_spark/weekly.py) · [주차 이동과 재전송 테스트](data/pipeline-tests/test_weekly_runtime.py)

### 3. 첫 러닝을 마쳤는데 다음 테스트가 잠기는 문제

첫 러닝이 끝나면 일부 사용자의 다음 테스트가 잠겼습니다. 모델이 20분 러닝 하나로 초기화를 끝낼 수 있었기 때문입니다. 이 분기를 제거하고 **개별 테스트 완료**와 **개인화 훈련 준비 완료**를 구분했습니다.

- **Python 모델**은 세 종류의 테스트가 모두 유효할 때 러너 상태를 생성합니다. 재시도에 실패해도 앞서 성공한 기록을 유지합니다.
- **Java 워커**는 결과의 사용자 ID, 세 테스트의 완료 상태, 서로 다른 러닝 ID 세 개를 확인한 뒤 추천에 쓸 상태를 저장합니다.
- **앱**은 서버가 반환한 다음 테스트를 안내합니다. 세 테스트를 모두 마쳐도 분석 결과가 준비될 때까지는 완료로 표시하지 않습니다.

[테스트 상태 계산](data/model-service/paceon_model_service/test_status.py) · [저장 전 검증](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceStateContract.java) · [재시도 테스트](data/model-service/tests/test_service_analysis.py) · [워커 상태 검증 테스트](backend/worker-app/src/test/java/com/isixs/paceon/worker/service/ServiceStateContractTest.java)

## 회고와 개선 방향

워치가 보낸 값은 즉시 보여 줘야 하지만, 운동이 끝난 뒤에는 누락과 정정까지 반영해 다시 계산할 수 있어야 했습니다. 팀원들과 화면 표시, 원본 저장, 분석 완료의 기준을 나눠 보니 연결이 끊기거나 분석이 늦어질 때 어느 단계부터 복구할지 명확해졌습니다.

이번 주간 집계는 단일 HDFS DataNode와 로컬 Spark 환경에서 정합성을 검증했습니다. 다음에는 여러 노드에서 같은 입력을 재처리하며 처리량과 장애 복구 시간을 측정하고, 전체 재집계와 변경된 주만 다시 계산하는 방식의 비용을 비교하려 합니다.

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

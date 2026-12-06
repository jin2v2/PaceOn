<div align="center">

<img src="assets/popo.webp" width="132" alt="Pace On" />

<h1>Pace On</h1>

<h3>워치로 잰 오늘의 달리기가 내일의 목표 페이스가 되는 러닝 코치</h3>


워치가 거리·심박·페이스를 재고, 휴대폰 속 포포가 음성으로 안내합니다.<br />달리기를 마치면 내 기록을 바탕으로 다음 운동의 강도를 제안합니다.


<p><strong>SSAFY 15기 특화 프로젝트 · B210</strong></p>

<p><img alt="Python" src="https://img.shields.io/badge/Python-3776AB?style=flat-square" /> <img alt="Kafka" src="https://img.shields.io/badge/Kafka-303640?style=flat-square" /> <img alt="HDFS" src="https://img.shields.io/badge/HDFS-367686?style=flat-square" /> <img alt="PySpark" src="https://img.shields.io/badge/PySpark-BD5626?style=flat-square" /> <img alt="Spring Boot" src="https://img.shields.io/badge/Spring_Boot-498242?style=flat-square" /></p>

[프로젝트 소개](#1-프로젝트-소개) · [팀원 구성](#2-팀원-구성) · [서비스 화면](#3-서비스-화면) · [시스템 설계](#4-시스템-설계) · [개인 기여](#5-개인-기여) · [개발 안내](#6-개발-안내)

</div>

---

## 1. 프로젝트 소개

같은 페이스도 누군가에게는 편하고 다른 사람에게는 버겁습니다. Pace On은 처음 세 번의 테스트로 러너의 수행 수준을 파악하고, 러닝 기록이 쌓일 때마다 다음 계획을 조정합니다.

| 달리기 전 | 달리는 동안 | 달린 뒤 |
| --- | --- | --- |
| 내 테스트 결과에 맞춰 운동 시간과 강도를 고릅니다. | 워치로 거리와 심박을 재고, 화면을 계속 보지 않아도 음성 안내와 메트로놈으로 리듬을 유지합니다. | 구간별 기록과 리포트를 보고 다음 러닝 계획을 확인합니다. |

**SSAFY 15기 특화 프로젝트 · 6인 팀 ISIXS**

## 2. 팀원 구성

<p align="center"><img src="assets/team.webp" width="640" alt="Pace On 최종 발표의 ISIXS 팀원 소개" /></p>

| 팀원 | 발표 자료의 역할 | GitLab에서 확인되는 작업 |
| --- | --- | --- |
| **최상진** | Data · AI | 러닝 추천, 원본·요약 수집, 주간 통계, 분석 워커와 초기 테스트 검증 |
| 박재욱 | Data · AI | AI 해설 생성·응답 검증, 리포트의 페이스·심박 그래프 |
| 정시영 | FE | 워치 운동 세션, 모바일 러닝 기록과 사용자 동의 흐름 |
| 오현민 | FE | 온보딩, 모바일 랭킹·배지 화면, 코칭 음성 팩 연결 |
| 장미지 | BE | 인증·회원 API, 러닝 랭킹과 티어 전환, DB 마이그레이션 |
| 임건애 | BE · Infra | 러닝 배치 전송 API, 분석 재시도, 워커 배포와 배지 지급 연동 |

## 3. 서비스 화면

| 달리는 동안 | 러닝 기록 | 다음 러닝 안내 |
| :---: | :---: | :---: |
| <img src="assets/run.webp" width="200" alt="포포 옆에 거리와 심박이 표시된 러닝 화면" /> | <img src="assets/report.webp" width="150" alt="거리, 시간, 평균 페이스를 보여 주는 러닝 결과" /> | <img src="assets/next-run.webp" width="150" alt="기록 변화와 다음 러닝 안내" /> |

팀의 최종 발표에 사용한 화면입니다. 제 작업은 **러닝이 끝난 뒤 기록을 받아 중복을 조정하고, 분석 결과를 다음 계획과 리포트에 쓸 수 있는 상태로 만드는 과정**에 집중했습니다.

## 4. 시스템 설계

**워치 → 휴대폰 → 수집 API → Kafka → HDFS → Spark 주간 통계**

실시간으로 보여 줄 값과 보관할 원본의 수명이 다릅니다. 워치와 휴대폰은 실시간 표시와 재연결 후 동기화를 분리합니다. 서버에서는 러닝 원본을 보관하고, 정정된 기록까지 반영해 사용자별 통계를 만듭니다. 별도의 분석 경로에서 Python이 수행 수준을 계산하면 Java 워커가 사용자·상태를 검증한 뒤 결과와 완료 이벤트를 저장합니다.

[워치](apps/watch/) · [모바일](apps/mobile/) · [원본 데이터 계약](data/README.raw-run.md) · [Spark 집계](data/spark/) · [분석 워커](backend/worker-app/)

## 5. 개인 기여

### 구현 과정

| 시기 | 변경 | 원본 커밋 |
| --- | --- | --- |
| 8월 말–9월 초 | 협업 문서, 규칙 기반 개인화 추천, 워커와 모델 서비스 연결 | `c403361` · `a40716c` · `fc03a39` |
| 9월 13–15일 | 요약 수집·저장·집계, [주간 경계 검증](data/pipeline-tests/test_weekly_runtime.py), 실패 후 복구 | `7623cbc` · `f27cd47` · `46d1bf9` · `6c90d33` |
| 9월 18–20일 | 초기 이벤트 연동을 되돌린 뒤 백엔드 원본 계약으로 재정렬, 워커 저장 연결 | `ea8e8b5` · `4c69bda` · `4139c09` |
| 9월 하순 | 분석 소유자와 [세 초기 테스트 검증](backend/worker-app/src/test/java/com/isixs/paceon/worker/service/ServiceStateContractTest.java), 이관·복원 문서 정리 | `be399a3` · `a1b682c` · `c623ab2` |

### 수집부터 추천까지

| 구간 | 구현한 내용 |
| --- | --- |
| 수집·보관 | 앱의 종료 요약 계약과 검증기를 작성하고, Kafka에서 수신한 요약을 HDFS에 Parquet로 보관하는 경로를 구성했습니다. 이후 백엔드의 `run.raw` 이벤트에 수집 기준을 맞췄습니다. |
| 주간 통계 | Spark가 최신 정정본을 선택해 주차별 거리와 시간을 집계하도록 했습니다. 주 경계가 바뀌는 정정과 같은 배치의 재처리를 검증하는 테스트를 추가했습니다. |
| 분석·추천 | 규칙 기반 추천과 초기 테스트 상태 계산을 구현하고, Python 수치 분석과 Java 워커의 결과 저장·완료 이벤트 발행을 분리했습니다. |
| 검증 | 분석 결과가 요청한 사용자 소유인지, 세 테스트가 서로 다른 러닝으로 완료됐는지 검사하도록 저장 경계를 강화했습니다. |

### 기술적 결정

**지난주 일요일의 러닝을 월요일 기록으로 정정하면 어느 주에 들어갈까?** 주차별로 먼저 묶으면 이전 주에 원본이 남을 수 있습니다. 세션별 최신 리비전을 먼저 고르고 시작 시각을 한국 시간으로 바꾼 뒤 주차를 계산했습니다. 주간 평균 페이스 역시 각 러닝의 페이스를 단순 평균하면 짧은 러닝의 영향이 커지므로 총시간과 총거리로 구합니다. [Spark 집계 함수](data/spark/paceon_spark/weekly.py)

**세 번 시도했다는 정보만으로 추천을 시작해도 될까?** 재시도 기록이 섞일 수 있어 각 테스트의 완료 상태, 서로 다른 러닝 ID 세 개, 분석 준비 상태를 함께 확인했습니다. 워커가 저장하기 전에 소유자와 상태를 검사해 다른 사용자의 결과나 불완전한 분석이 다음 추천으로 이어지는 것을 막았습니다. [워커의 상태 검증](backend/worker-app/src/main/java/com/isixs/paceon/worker/service/ServiceStateContract.java)

## 6. 개발 안내

워치와 휴대폰의 연동을 보려면 두 클라이언트의 실행 안내부터 시작합니다. 데이터 처리만 따라가려면 원본 이벤트 계약과 주간 집계 테스트를 함께 읽을 수 있습니다.

[모바일 실행](apps/mobile/README.md) · [워치 실행](apps/watch/README.md) · [데이터 파이프라인 운영](data/README.operations.md) · [주간 집계 테스트](data/pipeline-tests/test_weekly_runtime.py) · [초기 테스트 상태 검증](backend/worker-app/src/test/java/com/isixs/paceon/worker/service/ServiceStateContractTest.java)

공개 소스는 GitLab `develop`의 `5b9a74ad`를 기준으로 합니다. 상단의 포포와 러닝 화면은 팀 최종 발표에서 가져왔습니다.

운영 DB·HDFS 백업과 개인 연락처는 공개판에서 제외했습니다. 파이프라인 테스트에는 저장소의 합성 입력을 사용할 수 있습니다.

# 작업 중단 인수인계 — 러닝 결과 화면·폰 원본 자동 정리

> **재개 후 갱신:** 아래 내용은 중단 당시 기록이다. 이후 슬라이더 반영, Flutter 155개·Android 18개 검증, APK 빌드·실기기 설치를 마쳤다. 현재 상태와 서버 연결 대기 항목은 [재개 검증 결과](running-result-raw-cleanup-2026-09-14.md)를 우선 참조한다.

사용자가 시간 부족으로 중단을 요청했다. **현재는 구현 중간 상태이며 최종 검증·실기기 설치 완료가 아니다.** 다음 작업은 이 문서의 남은 작업부터 이어간다. 기존 변경을 초기화하거나 새로 구현하지 않는다.

## 1. 사용자 요청과 확정한 해석

- `C:/Users/SSAFY/Downloads/러닝결과_요청1.png`, `러닝결과_요청2.png`, `러닝결과_요청3.png`를 모두 열어 확인했다.
- 종료 직후 거리·활동 시간·평균 페이스·평균 심박을 표시하고, 분석 도착 후 같은 화면에 판정·컨디션·예상 기록 변화·계획/실제·분 단위 그래프·다음 안내·데이터 안내를 채운다.
- 평균 속도는 결과 요약에서 제거한다. 사진 편집의 속도 스티커는 별개이며 유지한다.
- 설문은 말 5단계(2/4/6/8/10), 한 번 탭, 건너뛰기 가능. 첫 숫자 응답만 저장하고 생략 후에는 추가 응답할 수 있다.
- 이미지의 ‘기록 버리기’에 대해 사용자는 **서버 청크 전송과 기기 산출물 생성이 끝난 뒤 폰의 러닝 센서 원본을 정리하는 것**이라고 설명했다. 기록/사진 삭제 버튼으로 구현하지 않는다. 워치 원본·서버 데이터 삭제도 이번 범위가 아니다.
- 핵심 파이프라인은 그대로 유지한다: **워치 → 폰 → 백엔드 → Kafka → HDFS → 분석 워커/기존 모델 → DB → 결과 API → 폰**. 기획서 12/13의 다른 워커 읽기 제안을 이번 작업에서 임의 채택하지 않았다.

## 2. 현재 반영된 코드

### 러닝 결과 화면

- `apps/mobile/lib/models/analysis_report.dart`
  - 실제 `report_status`, `report_revision`, `report_json`, `reward_status` 봉투를 파싱/저장하는 표시 모델.
  - `summary`, `verdict`, `condition`, `level`, `segments`, `splits`, `pauses`, `next`, `data_notes`, `rpe` 처리.
  - `verdict.score`는 파싱만 하고 화면에 표시하지 않는다. 컨디션 비율과 VDOT 숫자도 미표시.
  - 주의: 모델 `segments[].tol`은 초가 아니라 **상대 편차**다. `planned_pace * (1 + tol)`로 표시용 허용 페이스 범위를 변환하도록 수정했다. 실제 합격 판정을 폰에서 재계산하지 않는다.
- `apps/mobile/lib/widgets/running/run_summary_card.dart`
  - 즉시 워치 요약과 서버 확정 요약을 구분한다. 시간/평균 심박 추가, 평균 속도 제거, 결측 심박은 `—`.
  - `RunRewardCard`는 서버의 PENDING/APPLIED/EXCLUDED와 지급 원칙을 표시한다. 임의 XP 지급/레벨 상승 없음.
- `run_analysis_content.dart`, `run_report_charts.dart`, `run_analysis_panel.dart` (위와 같은 위젯 폴더)
  - 같은 결과 화면에서 리포트 도착 시 채움.
  - 자유 러닝은 처방 판정/구간 비교를 숨긴다. `passed=null`은 판정 대상 아님.
  - 1분 그래프의 결측·없는 분은 선으로 잇지 않는다. 일시정지는 점선/시간 안내.
  - 사용자용 데이터 안내 키만 번역하고 개발용/알 수 없는 키는 숨긴다.
  - 분석 대기 스켈레톤, 30초 후 지연 문구, 실패 재시도, 재조회 중 마지막 READY 리포트 유지.
- `apps/mobile/lib/widgets/running/rpe_card.dart`
  - 5단계 문구 설문 및 종료 후 자동 시트. 과거 기록 조회에는 자동으로 띄우지 않는다.
  - 현재 라우트가 아닌 화면(예: 사진 편집 아래의 종료 화면)에서는 자동 설문을 띄우지 않도록 가드 추가.
- `apps/mobile/lib/screens/running_tab.dart`
  - 요약 → 사진 CTA → 캐릭터 보상 상태 → 분석 영역 → 지도 순서. 긴 리포트 아래에 사진 버튼이 묻히지 않게 조정했다.
  - 사진+설문 완료 후 새 러닝 준비로 돌아가는 기존 동작은 유지.
  - 종료 확인의 버튼은 ‘저장하고 종료’. 파괴적인 ‘기록 버리기’ 버튼은 추가하지 않았다.
- `apps/mobile/lib/screens/records_screen.dart`: 최근 결과의 평균 속도를 활동 시간으로 대체.
- `apps/mobile/lib/screens/running/running_report_screen.dart`: 같은 반응형 결과 UI를 쓰는 얇은 래퍼로 정리. 실제 호출 필요 여부는 최종 정리 때 재확인 가능.
- `apps/mobile/lib/l10n/run_report_strings.dart`: 이번 추가 문구/라벨 매핑을 분리.
- `apps/mobile/lib/widgets/running/run_components.dart`: 카드 내부에 투명 Material을 넣어 ExpansionTile/ListTile의 잉크 효과가 배경에 가려지는 Flutter 경고 수정.

### 리포트 저장·재조회

- `apps/mobile/lib/services/running_repository.dart`, `controllers/running_controller.dart`
  - 세션 문서의 `analysisReport`에 보고 봉투 저장/복원.
  - 늦은 메타데이터 저장이나 낮은 revision 응답이 최신 READY 보고를 덮어쓰지 않게 처리.
  - 다른 서버 러닝 ID의 리포트 거부.
  - 원본 업로드 도중 설문이 추가되면 동기화 재요청.
  - 첫 설문 숫자 응답 이후 다른 값/생략으로 덮어쓰기 차단.

### 폰 센서 원본 자동 정리

- `apps/mobile/lib/services/run_raw_retention.dart`
  - 선택 인터페이스 `DurableRunningUpload.uploadWithReceipt`와 `RunChunkReceipt` 추가.
  - **일반 `RunningApi.upload()` 성공만으로는 삭제 권한을 만들지 않는다.** 실제 어댑터가 영구 수신 receipt를 확인하고 run/chunk/seq 범위가 일치해야 한다.
  - `localArtifacts`: 버전, 최종 순번, 경로 상태, 지도/스티커용 경로 좌표(기존 표시용 최대 800점) 저장. 이는 센서 원본이 아닌 표시용 파생 데이터다.
- `RunningUploader`
  - 모든 청크의 `durableAcked`를 확인한 경우에만 `rawTransfer` 완료 증거 저장.
  - 기존 일반 ACK에는 영구 수신 증거가 없으므로, durable 어댑터를 연결하면 같은 멱등 키로 receipt를 다시 확인한다.
  - 네이티브 정리 후에는 원본 재업로드 없이 RPE/리포트 API를 계속 사용할 수 있다.
- `apps/mobile/lib/services/run_route_repository.dart`
  - 결과/기록 지도/사진 편집에서 보관된 경로 파생 데이터를 우선 사용하고, 없으면 원본을 읽는다.
  - **가장 마지막 변경은 이 파일 분리와 import 정리였다. 이 변경 이후 포맷·분석·전체 테스트는 아직 재실행하지 않았다.**
- `apps/mobile/android/app/src/main/kotlin/com/isixs/paceon/wear/RunRawCleanupPolicy.kt`
  - 삭제 조건: ended + postRunCompleted + endSent + 모든 순번/청크의 durable receipt + 같은 최종 순번의 유효한 localArtifacts.
  - 누락 순번/최종 패킷 없음/원본 없는 레거시/미완성 산출물/잘못된 청크면 삭제하지 않는다.
- `.../wear/WearRunRepository.kt`
  - 조건이 맞는 `saveSession`에서 한 Room 트랜잭션으로 원본 정리와 `rawCleanup` 마커 저장.
  - 해당 세션의 비최종 샘플을 삭제하고, 최종 행은 rawJson 및 순간 센서값을 비워 **최종 평균·거리·활동 시간 요약만 유지**한다.
  - `running_documents`의 경로 파생 데이터, 보고, RPE, receipt, 사진은 유지.
  - `rawCleanup`/`lateRawAfterCleanup`은 네이티브 소유 필드로 처리해 오래된 Dart 문서 저장에 지워지지 않게 했다.
  - 정리된 최종 순번 이하의 재전송은 원본을 재삽입하지 않는다. 최종 순번 이후의 예상치 못한 패킷은 보관하고 `lateRawAfterCleanup=true`로 동기화를 중단한다. 조용히 버리거나 삭제 완료로 가장하지 않는다.
  - Room 스키마 버전 변경/새 패키지/새 권한/플랫폼 권한 설정 변경 없음.

## 3. 검증 상태 — 완료와 미완료를 구분할 것

| 검사 | 마지막 확인 결과 |
|---|---|
| `dart format .` | Windows 생성 build 경로의 `PathNotFoundException`으로 실패. 소스 오류 아님. 빌드 폴더 삭제하지 않았음 |
| `dart format lib test tools` | 여러 차례 통과. 단, 마지막 `run_route_repository.dart` 분리 이후 미실행 |
| `flutter analyze` | 마지막 파일 분리 **직전** No issues found. 분리 이후 미실행 |
| 전체 `flutter test --reporter expanded` | **147 통과 / 1 실패**. 실패는 변경된 `running_ended.png`의 기존 골든과 차이뿐 |
| `flutter test test/running_visual_test.dart --update-goldens --reporter expanded` | 그 뒤 **6개 통과**. 새 분석/설문 골든 2개 추가 및 종료 골든 갱신. 갱신 후 전체 테스트는 아직 안 돌림 |
| `android/gradlew.bat :app:testDebugUnitTest` | BUILD SUCCESSFUL. 원본 정리 정책 7 + 기존 음성 간격 5 = **12개 통과**. 네이티브 코드/Room 쿼리 컴파일 포함 |
| 결과·분석·설문 골든 시각 확인 | `running_ended.png`, `running_analysis.png`, `running_survey.png`를 직접 열어 확인함 |
| 새 APK 전체 빌드·폰 설치 | **아직 안 함**. 이번 코드가 기기에 설치됐다고 안내하면 안 됨 |
| 실제 서버 수신/삭제/리포트 E2E | **아직 안 함**. API 기본값은 UnconfiguredRunningApi |
| 실제 Room 삭제/롤백/삭제 후 재실행 검증 | **아직 안 함**. 정책 단위 테스트와 Dart 모의 테스트를 실기기 삭제 검증으로 간주하지 말 것 |

추가/수정 테스트:

- `test/run_report_test.dart` (10개): 봉투/단위, 오래된 revision, 다른 세션 응답, 설문 첫값 보존, 즉시 요약, 320px·글씨 200%, 자유 러닝, 지연→도착, XP 확정 대기, 연속 탭.
- `test/raw_retention_test.dart` (6개): 일반 ACK는 삭제 불가, 전 청크 durable receipt, 잘못된 receipt, 기존 ACK 재확인, 정리 후 경로/늦은 RPE, 예상 밖 늦은 원본 보존.
- `android/app/src/test/kotlin/com/isixs/paceon/wear/RunRawCleanupPolicyTest.kt` (7개).
- `test/fixtures/run_report_fixture.dart`: 테스트 전용 모델 응답. 사용자 실제 기록에 넣지 말 것.
- 기존 `run_photo_test.dart`의 알림 유도용 가짜 RPE 입력을 `checkWatch()`로 변경. 설문 불변성 가드 때문에 수정했으며 사진 기능을 바꾼 것이 아님.
- 기존 `running_test.dart`, `post_run_completion_test.dart`, `widget_test.dart`, `running_visual_test.dart`를 새 흐름/시간 표시에 맞춰 수정.

## 4. 다음 작업 순서

1. **최종 소스 검사 및 전체 테스트**
   - Flutter 품질 검증 스킬을 다시 적용하고 마지막 파일 분리의 import/포맷부터 확인.
   - `dart format .`의 알려진 생성 경로 오류가 재현되면 `dart format lib test tools`로 대체하고 이유를 기록.
   - `flutter analyze` → 전체 `flutter test --reporter expanded`를 실행한다. 현재 수 기준으로 전체 테스트는 150개가 예상되지만 실행 결과로 확정할 것.
   - 골든을 무조건 덮어쓰지 말 것. 새 골든 3개는 시각 확인했지만 전체 회귀 확인이 남아 있다.
2. **원본 정리 안전성 실검증**
   - 사용자 실제 DB/원본으로 삭제를 시험하지 말고 격리된 테스트 DB를 사용할 것.
   - 최종 요약/경로/보고/사진 보존, 다른 세션 불변, 삭제 중 실패 롤백, 프로세스 재시작, 중복 정리, 늦은 DataItem 재전송을 검증.
   - 정리 후 RPE/리포트 재조회, 지도/경로 스티커 사용을 확인.
   - SQLite 행 삭제는 DB 페이지 재사용이며 파일 크기의 즉시 축소나 포렌식 완전 삭제를 보장하지 않는다. 현재 구현은 VACUUM/secure_delete/파일 보안 삭제를 수행하지 않는다. 저장 공간 회수·보안 삭제 정책은 별도로 결정해야 한다.
   - 최종 순번 이후 늦은 패킷을 보존하면서 막는 현재 안전장치를 검토. 자동 후속 청크 전송/분석 revision 재처리는 아직 구현하지 않았으므로 이를 지원한다고 주장하지 말 것.
3. **APK 빌드·실기기 UX 검증**
   - `flutter build apk --debug`, 기존 데이터를 보존하는 `adb install -r`로 설치.
   - 새 러닝을 임의 시작하거나 사용자 대신 RPE/동의/사진 입력을 하지 말 것.
   - 기존 기록 열기, 결과 요약/사진 진입/뒤로가기, 결과·지도 복원부터 읽기 위주로 검사.
   - 자동 RPE 시트의 연속 탭/스와이프 닫기/저장 실패/다른 화면과의 경합도 추가 확인. 필요하면 사용자에게 짧은 실제 러닝 테스트를 요청.
   - 실제 서버 보고가 없으므로 테스트용 리포트의 UI 검증과 실제 서버 도착 검증은 분리해서 보고.
4. **문서 마무리**
   - `apps/mobile/README.md`, `paceon-docs/architecture/mobile-running-v1.md`에 결과 구조, 설문, durable receipt, 자동 원본 정리 조건을 반영.
   - 기존 ‘원본 계속 보관’ 설명을 무조건 삭제하지 말고 서버 미연결/미전송 보존과 조건부 정리를 구분해 수정.
   - 이번 사용자 요청 이미지 3장 대비 완료/서버 대기 사항과 최종 검사 수치를 QA 문서에 기록.
5. **남아 있는 별도 UI 요청**
   - 거리 리마인드의 **선택 버튼 → 슬라이더 변경은 아직 전혀 적용하지 않았다.** 이미지 요청으로 우선순위가 바뀌어 보류된 상태.
   - 대상: `lib/widgets/running/audio_interval_card.dart`. 현재 1/2/3/5km·끄기 ChoiceChip 유지.
   - 이전 안내한 방향: 1·2·3·5km의 이산 슬라이더, 끄기는 별도 스위치. 4km/500m를 임의 추가하지 말 것. 드래그 중 표시 즉시 반응, 놓을 때 한 번 저장, 저장 실패 복원, 기존 2km 설정 보존 등을 검증.

## 5. 서버 연동이 필요해 아직 완결할 수 없는 부분

- 실제 `RunningApi`의 URL/인증/배포 응답 어댑터가 없다. 서버 영구 수신 receipt도 아직 실제로 검증하지 않았다.
- 수신 계약은 DB 영구 수신 트랜잭션 이후 ACK다. 이를 지키는 어댑터가 `DurableRunningUpload`를 구현하기 전까지 **자동 원본 삭제는 활성화되지 않는다**. 사용자 기존 원본을 임의로 지우지 않았다.
- 계약상 `reward_status`는 있으나 정확한 XP 원장 금액/캐릭터 레벨 진행 값이 RunDetail에 없다. 화면은 지급 원칙과 확정 상태까지만 표시한다. 반올림된 `summary.distance_m`으로 정확한 `floor(정제 거리)` XP를 추정 지급하면 안 된다.
- 리포트·예상 기록·그래프는 서버의 값을 표시하는 코드와 모의 테스트만 준비됨. 백엔드/Kafka/HDFS/분석 워커를 새로 구현하거나 연결한 작업은 아니다.

## 6. 재개 환경 및 주의

- 작업 폴더: `C:/Users/SSAFY/Desktop/project/pjt2/S15P21B210`
- Flutter: `C:/flutter/bin/flutter.bat`, Dart: `C:/flutter/bin/dart.bat`
- ADB: `C:/Users/SSAFY/AppData/Local/Android/Sdk/platform-tools/adb.exe`
- 마지막 확인 폰: `R3CY10QFARH` / SM-S938N. 워치: `10.96.15.96:34653` / SM-R860 (재개 시 연결 재확인).
- 패키지: `com.isixs.paceon`. 빌드/ADB/Gradle은 이 환경에서 보통 샌드박스 밖 실행 승인 필요.
- 현재 대량의 기존 변경 및 untracked 파일이 있다. 이번 작업만의 변경이 아니다. `git reset`, `git checkout --`, 광범위 삭제/일괄 stage/commit 금지.
- `.env`의 Maps 키를 출력/문서화하지 말 것. 사용자 원본·사진·동의 상태는 보존.
- 마지막에 확인한 검증 명령은 모두 종료됐다. 새 테스트/설치 작업은 중단 요청 이후 시작하지 않았다. Gradle 데몬이 남아 있어도 별도 진행 중 테스트라고 단정하지 않는다.

참고: 영구 ACK 의미는 `PaceOn_기획서_v1.7.1/contracts/ingestion-contract.md` §2를 확인했다. 원본 정리와 메타데이터의 원자 처리는 [Room 트랜잭션 문서](https://developer.android.com/reference/androidx/room/RoomDatabase)를 참고했으며, SQLite 삭제/공간 회수 한계는 [SQLite PRAGMA 문서](https://www.sqlite.org/pragma.html)를 참고했다.

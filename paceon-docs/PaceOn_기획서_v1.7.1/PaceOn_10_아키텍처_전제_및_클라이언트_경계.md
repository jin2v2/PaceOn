# Pace On 아키텍처 전제 및 클라이언트 경계

> 배포본 버전: v1.7.1 / 기준일: 2026-09-11

## 1. 클라이언트 경계

Flutter/Dart는 화면·상태 조회·키→문구 매핑을 소유한다. Kotlin 폰 엔진은 FGS/Room·워치 수신·폰 구간 이벤트·chunk 업로드·TTS·인증 토큰을 소유한다. Wear Kotlin Compose 앱은 11개 상태와 메트릭별 측정 시각을 전송한다. 서버는 모델 파생 결과·상태·게임화를 확정한다. 폰 단독 GPS 어댑터는 같은 WatchMessage 계약에 device.distance_source를 정확히 넣는 별도 어댑터로 정의하며 실제 입력 검증은 남아 있다. Flutter는 보고를 로컬 재계산하지 않는다.

## 2. 폰–워치와 브리지

bridgeVersion=4, Data Layer /paceon/v3. RUN_METRICS_BATCH는 sessionId·batchId·capturedAt·messages를 전달한다. 메시지는 각 metric sampledAt/calculatedAt을 가진다. ISO capturedAt은 batch 생성 시각이고 측정 epoch ms를 대체하지 않는다. RUN_METRICS_ACK는 폰 Room 영구 저장 뒤의 batchId 단위 수신 확인이며 서버 chunk receipt와 별개다. 워치는 폰 ACK 전까지 원문을 유지하고 폰은 서버 receipt 전까지 업로드 원문을 유지한다. 전송은 같은 ID로 재시도한다.

RUN_CONTROL(commandId/sessionId/command START|PAUSE|RESUME|STOP)과 ACK는 멱등 처리한다. START에는 effective_auto_pause_enabled를 포함하며 처방/테스트는 false, 자유 러닝은 기본 false인 사용자 설정을 전송한다. 워치는 commandId별 적용 결과를 저장하고 같은 명령의 중복 실행을 막는다. 폰은 ACK와 자신의 요청 상태를 보존한다. 상태 스냅샷은 워치 11상태를 그대로 전달하며 앱 자체 INTERRUPTED·업로드 상태와 구분한다. snapshotSeq와 measuredAt으로 UI의 역순 적용을 막는다. 서버/브리지/메시지 버전은 독립이다.

Kotlin Host API: startRun(kind,prescription_id,effort_start_s,settings), pauseRun, resumeRun, stopRun, getRunningSnapshot, retryRunUpload, setAuthSession, clearAuthSession, getValidAccessToken. refresh 회전은 AuthStore에서 직렬화하며 Flutter가 별도 토큰 저장소를 만들지 않는다. 권한·스토리지·네트워크 실패를 recoverable code로 전달한다.

## 3. 러닝 시간과 구간

첫 ACTIVE가 세션 시작, 첫 ENDING이 끝이다. 시작 전 잔여 ENDING은 무시하며 ENDING에 최종 거리를 포함한다. *_PAUSING부터 다음 ACTIVE 전까지의 전이 시간을 pause에 포함한다. duration_s는 활동 시간, elapsed_s는 벽시계다. 테스트 GPS 잠금 후 effort_start_s, 처방 segment_start/end·skip·early_end를 기록한다. 앱 백그라운드 진입 자체는 세션 종료가 아니다.

모델 1분 splits, 처방 segments, 음성 거리 간격, 랭킹 1km FULL은 서로 다른 단위다. 음성 안내는 모델이 실시간 코칭을 생성하는 기능이 아니며 기존 로컬 클립을 사용한다.

## 4. API 결과·RPE·알림

서비스 기본 경로 /api/v2. GET /runs/{run_id}는 ingestion/report_status/report_revision/algo_version/config_hash/report_json과 reward_status/badge_status/new_badges를 반환한다. 보고 전 report_json=null, 실패 시 error code를 제공하며 임시 수치를 최종값처럼 표시하지 않는다. 서버 받은 직후 report_status=PENDING/PROCESSING, 성공 READY, 실패 FAILED다.

종료 후 RPE 입력을 받지만 미입력이어도 보고를 처리한다. rpe.asked=true면 입력 안내한다. RPE 도착 시 같은 버전 재처리, 보고 revision 증가, state current 갱신을 UI에 반영한다. 같은 결과 재조회는 축하 애니메이션을 재소비하지 않는다. 모델 level.changed는 체력/예상 기록 변화 카드, 캐릭터 XP 레벨업은 별도 카드다.

전경에서 5초 간격 1분, 그 뒤 15초 간격 5분, 이후 60초 또는 사용자 갱신을 사용한다. 보고 READY이면서 reward_status APPLIED/EXCLUDED, badge_status READY/FAILED면 자동 폴링을 멈춘다. FAILED는 실패 안내·재시도다. run.report.ready는 백엔드 알림 계층이 소비하며 폰이 Kafka에 직접 연결하지 않는다. push 채널은 별도 결정하며 현재는 재조회가 기본이다. 백그라운드/화면 이탈 시 폴링 중단·재진입 즉시 재조회한다.

## 5. 화면 렌더링

02 §7.2의 verdict·summary·segments·splits·pauses·condition·level·next·data_notes·rpe, §7.3 state_json 전 필드, §7.4 처방, §7.5 추세를 누락 없이 매핑한다. zone/requested_zone 차이·capped·time_unfilled는 안내한다. 자유 러닝은 verdict.label=null이면 판정 영역을 숨긴다. 심박 결측은 0으로 채우지 않는다. 내부 감사 키는 사용자 문장으로 번역 가능한 목록만 표시하고 알 수 없는 키는 운영 로그로 남긴다.

## 6. 서버 운영과 복구

GCP A Java21/Spring API·PostgreSQL·Redis, B Kafka·HDFS/Parquet·Spark, Python3.12+ 계산 워커를 운영한다. 모델 I/O는 외부 워커 책임이다. 원문이 아직 레이크에 없으면 보고는 대기하며 성공 ACK와 계산 완료를 혼동하지 않는다. 같은 algo_version/config_hash/input_revision의 순수 계산과 B/C 원자 교체를 이용해 재시도한다. 새 버전 shadow/rebuild는 current를 부분 교체하지 않는다. Docker Compose/GitLab CI·관측·backup/RPO/RTO·부하 검증을 유지한다.

## 7. 배포물

폰 Flutter+Kotlin APK와 별도 Wear APK/AAB, 계약·voice manifest를 관리한다. 워치는 ADB/Android Studio 시연 설치, 폰 배포 채널은 기존 ONE store 계획을 유지한다. 휴대폰 UI HTML/CSS/JavaScript 웹으로 대체하지 않는다. Samsung 센서 승인/Health Services 권한·min/target SDK 확인은 06번, 실제 기기 검증은 07번을 따른다.

## 8. 문진·종료·입력 기본값

PAR-Q+는 02번대로 선택 입력이며 필수 추가 권고·문안 확정은 미결이다. 미입력만으로 TESTS_REQUIRED를 SCREENING_REQUIRED로 바꾸지 않는다. 양성이면 입문자 분기를 적용한다. 세션 메타 prescription_id 생략은 null(자유 러닝), effort_start_s 생략은 0이다. 테스트에서 실제 GPS 잠금 후 노력 시작이 늦어졌으면 측정한 활동 초로 채운다.

첫 ACTIVE 이후 ENDING이나 폰 /end는 종료 원장을 한 번 갱신한다. 마지막 새 묶음 뒤 10분 timeout은 서버 운영 시계로 감시하되 run.ended.ended_at은 마지막 기기 관측 시각을 사용한다. timeout 기록 시각은 별도 운영 열이며 운동 시간이 아니다.

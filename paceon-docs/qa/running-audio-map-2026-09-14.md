# 거리 리마인드·캐릭터 음성·경로 지도

## 근거와 범위

- `models/voice-build/README.md`, `README_voice.md`, 루트 `CLAUDE.md`, README가 연결한 음성 통합 설계서의 제품/런타임 정책을 읽었다. 초기 README의 Phase 1 표기는 과거 빌드 도구 상태이며, 실제 배포 manifest는 voice_06 / voicePackVersion 3 / review approved다.
- 안내 간격은 제품 설계서의 1/2/3/5km(기본 1km)와 끄기. 처음 제안한 500m는 확정 정책을 확인한 후 채택하지 않았다. 끄기는 거리 리마인드만 비활성화한다.
- 원본 센서 수집·백엔드/Kafka/HDFS/모델/결과 DB/API 구조는 변경하지 않았다. 사전 생성 클립 재생이며 OS TTS·다운로드·모델 추론·음성 재생성은 없다.

## 구현

- Flutter: 거리 리마인드 설정/저장 실패/미리 듣기, 러닝 중 변경 차단. 개인 설정과 세션의 settings_snapshot을 분리하여 과거 기록 열기가 당시 안내 간격을 덮어쓰지 않게 했다.
- Android: `RunningAudioService`가 live 워치 이벤트와 상태 안내를 소유. 준비 응답/카운트다운에는 시작 음성이 없고 실제 ACTIVE에서 시작한다. USER_PAUSED/USER_RESUMING을 자동 정지·재개와 구분한다. 미확정 PACE_TOO_FAST/SLOW는 발행하지 않는다. GOAL_REACHED는 실제 처방 거리만 잠정 안내하며 완료 판정/보상을 바꾸지 않는다.
- `DistanceReminderGate`는 관측 거리·활동시간으로 안내 구간 페이스를 추정하고 중복/역순/오래된 패킷·거리 역행·재연결 시 지난 안내 연속 재생을 방어한다. 서버 분석/랭킹 split을 수정하지 않는다.
- `RunningVoicePack`은 manifest의 숫자 범위/ID 규칙/gap/체크섬을 사용한다. `RunningVoicePlayer`는 완전 문장 단위 순차 재생, 임시 audio focus/ducking/선점/중단을 담당한다. 시스템 음성으로 대체하지 않는다.
- 재생 결과는 앱 내부 `voice-playback.db`에 TTS_PLAYED/PARTIAL/SKIPPED, schemaVersion 3, voicePackVersion 3으로 남긴다. 백엔드 어댑터와 재생 이벤트 업로드는 아직 미연결이다.
- 지도는 `google_maps_flutter`로 최근 기록/저장 기록의 종료 화면/분석 리포트에 표시한다. 시작·끝 마커, 끊긴 구간 분리, 날짜 변경선 경로 맞춤, 확대 보기를 제공한다. 새 폰 위치 수집을 하지 않는다.
- 좌표 없음/키 없음/지원하지 않는 플랫폼에는 이유 또는 로컬 경로 그림을 제공한다. 사진은 `RunRoutePainter`를 계속 사용하므로 지도 API 없이 경로 스티커 생성이 가능하다. 지도 타일을 사진에 내보내지 않는다.
- `.env`를 gitignore에 추가하고 Gradle은 지도 키만 읽어 manifest에 주입한다. UTF-8 BOM/따옴표를 처리한다. 다른 OAuth 값이나 `.env` 전체를 앱에 포함하지 않으며 값도 로그에 출력하지 않는다.
- 추가 패키지: google_maps_flutter(공식 Flutter 플러그인), Android 단위 테스트용 JUnit. 권한 추가: INTERNET, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MEDIA_PLAYBACK, POST_NOTIFICATIONS. 폰 위치/마이크/갤러리 읽기 권한 추가 없음.

## 검증

- 배포본 Opus **971개 checksum 일치(실패 0)**, manifest 승인/버전 확인. 빌드 시에도 각 클립 체크섬과 approved v3를 검사한다.
- `dart format .`은 생성된 Google Maps 의존성 build 경로의 Windows PathNotFoundException으로 실패했다. 생성물 삭제 없이 `dart format lib test tools`로 실제 소스 60개를 포맷했고 `flutter analyze`는 문제 0개다.
- Flutter 통합 단위/위젯/골든 **132개 통과**. 거리 옵션/저장 실패/세션 설정 보존, 200% 글씨, 지도 미설정/좌표 없음/좌표 끊김/날짜 변경선/단일 지점을 추가 검증했다. 새 준비·종료 화면의 골든을 검토·갱신했다.
- Android `:app:testDebugUnitTest` **5개 통과**: 각 안내 간격/페이스·중복/역행/비활성·재연결·일시정지·오래된 관측. `:app:assembleDebug` 통과.
- 폰(SM-S938N) 설치 후 실제 2km 선택 및 화면 확인. 16:54:08.663 미리 듣기 `TTS_PLAYED` 완료 로그 확인. 이는 디코더/재생 완료 검증이며 사람의 음질·음량 청취 평가를 대신하지 않는다.
- 사용자가 알림 권한을 선택한 뒤 폰+워치에서 실제 러닝 흐름을 검증했다. 17:04:18 prepared → scheduled ACK → 카운트다운 → 17:04:23 running 순서다. RUN_STARTED(17:04:27.961), RUN_PAUSED(17:06:07.904), RUN_RESUMED(17:06:40.204), 두 번째 RUN_PAUSED(17:07:13.541), RUN_ENDED(17:07:50.432)가 각각 TTS_PLAYED로 완료됐다. 종료 후 foreground 음성 서비스가 남아 있지 않음을 확인했다.
- 실제 테스트 러닝은 정지 상태 0m / 활동시간 02:10이다. 완료 후 기존 기록을 보존하며 새 준비 화면으로 돌아왔다. 이 짧은 테스트로 실외 거리 경계 음성·GPS 정확도·잠금 화면/이어폰/전화 중 동작까지 검증했다고 주장하지 않는다.
- `apps/mobile/tools/map_smoke.dart`의 명시적 예시 좌표로 실기기의 Google Maps 타일·경로 선·출발/도착 마커·확대 화면·초기 전체 경로 맞춤·이동 후 다시 맞춤을 확인했다. 이 설치본의 지도 키 인증/타일 표시는 정상이다. 예시 좌표를 러닝 DB에 저장하지 않았다. 화면 전환 중 재탭도 중복 확대 화면을 만들지 않았다.
- 예시 지도 점검용 `flutter build apk --debug -t tools/map_smoke.dart` 빌드 통과. 기록 없는 테스트 경로와 실제 워치 GPS 기록은 구분한다. 실외 실제 GPS 경로 정확도 검증은 남아 있다.
- 점검 후 정상 진입점으로 `flutter build apk --debug`를 다시 빌드하고 `adb install -r`로 정상 앱 복원 완료. 실제 기록 탭은 정지 테스트 기록의 위치 허용/GPS 좌표 부족을 정확하게 안내했다. 예시 경로를 실제 기록으로 노출하지 않는다.
- 최종 복원 뒤 준비 화면의 2km 옵션이 selected=true이고 센서 동의가 유지됨을 확인했다. 폰은 새 러닝 준비 화면에 두었으며 진행 중 테스트 러닝/음성 서비스를 남기지 않았다. 이번 후속 검증에서는 앱 소스·패키지·권한 변경 없이 빌드/실기기 검사와 이 문서 갱신만 수행했고, 앞선 132개 Flutter/5개 Android 단위 테스트는 재실행하지 않았다.

## 남은 확인

- 이 디버그 설치본에서는 지도 표시가 성공했다. Google Cloud Console의 실제 키 제한 설정은 읽거나 변경하지 않았으므로 정식 배포 서명의 SHA-1/패키지 및 API 제한은 소유자가 별도로 확인해야 한다. `.env`만으로 모바일 키를 비밀로 만들 수는 없다. [설정](https://developers.google.com/maps/flutter-package/config), [키 제한](https://developers.google.com/maps/api-security-best-practices).
- 블루투스 이어폰/전화/다른 미디어 앱과 포커스 경합, 장거리 실외 GPS, OS 프로세스 종료/재시작 후 음성 재연결 및 이미 종료된 세션의 상태 재전송은 추가 실기기 검증이 필요하다. 강제 종료 중 음성 연속 재생을 보장하지 않는다.
- 새 foreground media playback 사용의 Play Console 신고/공개 처리방침·SDK Data safety 정합성, 음성 자산 라이선스 고지, 재생 outbox의 업로드/보유·삭제 정책은 출시 전에 확정해야 한다. [오디오 포커스](https://developer.android.com/media/optimize/audio-focus), [FGS 신고](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en).
- 기록 탭의 기존 주간 활동/지난주 비교 데모 영역은 이번 지도·실제 최근 기록 연결과 별개로 남아 있다. 해당 영역의 실데이터 전환은 출시 전 별도 정리가 필요하다.

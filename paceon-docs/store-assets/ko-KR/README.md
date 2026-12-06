# PaceOn Google Play 등록용 이미지

한국어 휴대폰 홍보 스크린샷 6장, Wear OS 앱 화면 4장, 배너 1장입니다.
`PaceOn-google-play-ko-KR.zip`에는 업로드용 PNG 11장과 이 안내, 대체 텍스트 목록이 들어 있습니다.
전체 디자인은 `preview.png` 또는 `source/index.html`에서 확인할 수 있습니다.
휴대폰 홍보 이미지 상단에는 추가 로고나 순서 숫자 없이 제목을 배치했습니다.
배너의 주 문구는 72px 굵은 글씨로 왼쪽 중단에 배치했습니다.

## 업로드 위치와 규격

| Play Console 항목 | 파일 | 규격 | 용량 제한 |
| --- | --- | --- | --- |
| 그래픽 이미지 / 배너 | `banner/feature-graphic.png` | 1024 × 500 | 15MB 이하 |
| 휴대전화 스크린샷 | `phone/01-home.png`부터 `06-ranking.png`까지 순서대로 | 1080 × 1920, 9:16 | 장당 8MB 이하 |
| Wear OS 스크린샷 | `watch/01-character.png`부터 `04-pace.png`까지 순서대로 | 450 × 450, 1:1 | 장당 8MB 이하 |

모든 업로드 파일은 투명도 없는 24비트 RGB PNG입니다. 휴대폰 이미지의 가로·세로는 320~3840px 범위입니다.
Wear OS에는 일반 휴대폰의 9:16 규격 대신 Google의 기기별 1:1 규격을 적용했습니다.
워치 이미지는 에뮬레이터에서 직접 캡처한 앱 화면입니다. 기기 프레임, 홍보 문구, 외부 마스킹을 추가하지 않았습니다.
앱이 자체적으로 사용하는 원형 레이아웃과 배경은 그대로 유지했습니다.

기준: [Google Play 미리보기 애셋 공식 가이드](https://support.google.com/googleplay/android-developer/answer/9866151?hl=ko), 확인일 2026-09-29.
파일 크기는 사용자의 요청에 따라 8,000,000 / 15,000,000바이트보다 작은지 보수적으로 검사합니다.

## 휴대폰 업로드 순서와 대체 텍스트

1. **내 페이스로 시작하는 러닝** — PaceOn 홈에서 오늘의 목표 거리 4.8km와 목표 페이스 6분 15초, 이번 주 러닝 12.4km를 확인하는 화면
2. **오늘의 목표, 나에게 맞게** — 30분 목표 러닝의 준비 운동, 편안한 달리기, 마무리 운동과 각 구간의 목표 페이스 및 심박을 보여주는 화면
3. **달리는 동안도 함께하는 코칭** — 토끼 캐릭터와 함께 달리며 거리 1.23km, 시간 7분 45초, 페이스 6분 15초, 심박 148bpm을 확인하는 화면
4. **달린 기록을 한눈에** — 4.8km를 30분 동안 달린 기록과 평균 페이스 6분 15초, 평균 심박 148bpm, 페이스 및 심박 그래프를 보여주는 화면
5. **오늘의 러닝을 더 잘 이해해요** — 계획대로 달린 러닝의 컨디션과 준비 러닝, 편안한 러닝, 마무리 러닝별 목표 대비 실제 페이스를 비교하는 화면
6. **꾸준히 달리는 즐거움** — 같은 티어 러너들의 주간 누적 거리 랭킹과 이번 주 12.4km를 달린 나의 순위를 보여주는 화면

워치 4장과 배너를 포함한 전체 대체 텍스트, 파일 크기, 순서, 검증용 해시는 `upload-manifest.json`에 있습니다.

## 편집과 재생성

- 문구·색상·화면 위치: `source/design.json`을 수정하고 `tools/build_artwork.py`를 실행합니다.
- 개별 그래픽 편집: `source/posters/*.svg`와 `source/feature-graphic.svg`를 SVG 편집기에서 엽니다. 제목은 편집 가능한 텍스트이고 화면 원본은 고해상도 PNG로 내장되어 있습니다.
- 폰트: `source/fonts/`의 Pretendard를 설치하면 편집기에서 동일한 글꼴을 사용할 수 있습니다. 폰트 라이선스를 함께 포함했습니다.
- 간단한 로컬 미리보기: `source/index.html`을 브라우저에서 엽니다. 네트워크 연결이 필요하지 않습니다.

저장소 루트에서 실행:

```powershell
python paceon-docs/store-assets/ko-KR/tools/build_artwork.py
python paceon-docs/store-assets/ko-KR/tools/build_artwork.py --verify-only
./paceon-docs/store-assets/ko-KR/tools/recreate.ps1
```

필요한 Python 라이브러리는 Pillow입니다. 생성 도구는 작업 폴더의 이미지와 원본만 갱신합니다.

최신 앱 코드로 휴대폰 화면을 다시 캡처하려면:

```powershell
Push-Location apps/mobile
flutter test test/store_screenshots_test.dart --no-pub --dart-define=STORE_SCREENSHOTS=true
Pop-Location
```

캡처는 실제 앱 위젯을 390 × 844 논리 픽셀에서 3배 해상도(1170 × 2532)로 렌더링합니다.
일반 테스트 실행 시 이 내보내기 테스트는 건너뜁니다. 기존 golden 파일을 변경하지 않습니다.

최신 워치 화면을 다시 캡처하려면:

```powershell
# ANDROID_HOME과 JAVA_HOME을 설치된 Android SDK / JDK 위치로 설정합니다.
Push-Location apps/watch
./gradlew.bat :app:assembleDebug
Pop-Location
python paceon-docs/store-assets/ko-KR/tools/capture_watch.py --adb "$env:ANDROID_HOME/platform-tools/adb.exe" --serial emulator-5580
```

Wear OS API 36 에뮬레이터가 부팅되어 있어야 합니다. 다른 에뮬레이터는 `--serial`로 지정할 수 있습니다.
450 × 450 원본 화면으로 캡처하며, 해상도가 다르면 확대·축소하지 않고 오류를 보고합니다.
가상 기기는 `system-images;android-36;android-wear-signed;x86_64`와 `wearos_large_round` 프로필을 사용합니다.
프로필의 화면 크기 454 × 454를 450 × 450으로 설정하고, 화면 밀도 320 및 원형 화면을 사용했습니다.
캡처 전용 Activity는 `src/debug`에만 있어 배포용 release APK에는 포함되지 않습니다.
이 도구는 지정한 가상 기기에 디버그 앱을 설치하므로 개인 기록이 있는 실기기에는 실행하지 않습니다.
`tools/recreate.ps1 -CaptureMobile -CaptureWatch`로 기존 에뮬레이터를 사용해 전체 캡처·합성·검사를 한 번에 실행할 수 있습니다.

## 데이터와 검수

앱 화면과 캐릭터는 저장소의 실제 자산을 사용합니다. 생성형 AI로 화면을 재구성하지 않았습니다.
예시 기록과 닉네임은 캡처에만 쓰이는 가상 데이터이며 실제 계정이나 서버로 전송되지 않습니다.
홈과 목표는 30분 / 4.8km / 평균 목표 6분 15초, 완료 기록도 같은 값으로 맞췄습니다.
준비·본 러닝·마무리는 5분 / 20분 / 5분이며, 실시간 화면과 워치의 심박·거리·페이스가 일치합니다.
랭킹의 티어는 지난주 기록에 따른 값이며 이번 주 거리와 별개입니다.

Flutter 화면 오류·이미지 디코딩·정상 연결 상태를 검사하고, 워치 디버그 앱을 빌드·실행했습니다.
업로드 이미지 11장의 해상도·비율·RGB 형식·투명도·용량을 자동 검증했습니다.
앱 제품 화면의 기능과 API는 변경하지 않았으며 Play Console 업로드는 수행하지 않았습니다.

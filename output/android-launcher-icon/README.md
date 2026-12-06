# 안드로이드 토끼 런처 아이콘

## 최종 수정본

최신 최종 파일은 **`rabbit-fullbleed-512.png`**입니다. 사용자의 추가 요청에 따라 바깥 박스의 검은 테두리를 제거하고, 내부 그림을 확대해 정사각형 캔버스를 가득 채웠습니다. 토끼의 눈과 몸·스카프 윤곽은 유지했습니다. 귀, 발과 스카프가 잘리지 않는지 확인했습니다. 512 × 512px, sRGB, 32비트 RGBA PNG, 1MB 이하이며 투명 여백, 캔버스 모서리 마스크, 외부 그림자는 없습니다. 내장 이미지 편집 지시는 `edit-prompt-fullbleed.txt`, 검증 결과는 `fullbleed-validation.txt`에 저장했습니다.

아래 파일들은 이전 시안입니다.

가장 최근에 첨부한 이미지의 선택 영역만 제거한 파일은 **`rabbit-selected-removed-512.png`**입니다. 오른쪽 위 보라색 장식 두 개를 삭제하고 박스, 내부 그림, 기존 배치와 투명 배경을 유지했습니다. 512 × 512px, sRGB, 32비트 RGBA PNG, 약 261KiB입니다. 원래 해상도의 편집 결과는 `rabbit-selected-removed-original.png`, 내장 이미지 편집 지시는 `edit-prompt-selected-removal.txt`, 검증 결과는 `selected-removal-validation.txt`에 있습니다.

이전 Google Play 등록용 파일은 **`google-play-box-final-512.png`**입니다. 오른쪽 위에 사용자가 표시한 보라색 장식 두 개를 제거했습니다. 기존 네모 박스, 토끼와 내부 그림을 보존하고 박스 전체를 중앙에 배치했습니다. 캔버스 전체를 불투명 연보라 배경으로 채웠으며 캔버스 모서리를 둥글게 자르거나 외부 그림자를 추가하지 않았습니다. 기존 박스 테두리는 브랜드 아트워크의 일부로 유지했습니다.

512 × 512px, sRGB, 32비트 RGBA PNG, 1MB 이하와 전체 불투명도를 확인했습니다. PNG 청크 CRC도 확인했습니다. 내장 이미지 편집 도구를 사용했으며 정확한 지시는 `edit-prompt-final.txt`, 검증 결과는 `final-validation.txt`에 있습니다. 이 파일을 Google Play 등록용으로 사용하세요.

공식 기준: https://developer.android.com/distribute/google-play/resources/icon-design-specifications?hl=ko

다음 내용과 다른 파일들은 이전 시안 설명입니다.

사용자의 정정에 따라 네모 박스, 테두리와 내부 그림 전체를 보존하고 **박스 바깥의 빈 배경만** 제거한 최종 파일은 `rabbit-box-transparent-512.png`입니다. 512 × 512px, 32비트 RGBA PNG, sRGB, 1MB 이하를 검증했습니다. 바깥 보라색 장식도 보존했습니다. 이번 수정은 원본 첨부 이미지를 대상으로 내장 이미지 편집 도구를 사용했습니다. 정확한 편집 지시는 `edit-prompt-box.txt`에 저장되어 있습니다.

아래 설명과 다른 기존 이미지 및 런처 리소스는 박스를 제거했던 이전 시안에 해당합니다.

원본의 사각 테두리, 배경 패널, 파도와 장식을 제거했습니다. 보라색 토끼와 주황색 스카프만 투명 PNG로 남겼으며 픽셀 아트 느낌을 유지했습니다.

## 파일

- `rabbit-transparent-1024.png`: 1024 × 1024, 투명 RGBA PNG. 일반 편집 및 아이콘 제작용 원본.
- `rabbit-transparent-512.png`: 512 × 512, sRGB 32비트 투명 PNG, 1MB 이하. 배경 제거본.
- `google-play-icon-512.png`: 512 × 512, sRGB 32비트 PNG, 1MB 이하. Play 스토어 등록용이며 전체 정사각형을 연보라 단색 배경으로 채웠습니다. 둥근 모서리와 외부 그림자는 없습니다.
- `ic_launcher_foreground.png`: 432 × 432, 108dp @xxxhdpi. 여백이 이미 적용된 적응형 아이콘 전경.
- `res/`: 프로젝트에 복사할 수 있는 기본 및 적응형 런처 리소스.
- `launcher-preview.png`: 투명 이미지, 원형 및 둥근 사각형 표시 예시. 체크무늬는 이 미리보기에만 있습니다.
- `validation.txt`: 해상도, 투명도, 원형 안전 영역 확인 결과.

| 해상도 | 기본 아이콘 | 적응형 전경 |
| --- | --- | --- |
| mdpi | 48 × 48 | 108 × 108 |
| hdpi | 72 × 72 | 162 × 162 |
| xhdpi | 96 × 96 | 216 × 216 |
| xxhdpi | 144 × 144 | 324 × 324 |
| xxxhdpi | 192 × 192 | 432 × 432 |

## 바로 적용

`res/` 내부 폴더를 앱의 `src/main/res/`에 병합하면 됩니다. 이 작업은 동일 이름의 기존 `ic_launcher.png` 파일을 교체합니다. AndroidManifest.xml의 application에 `android:icon="@mipmap/ic_launcher"`가 설정되어 있어야 합니다.

현재 저장소의 모바일 앱 적용 위치는 `apps/mobile/android/app/src/main/res/`이며, 해당 manifest는 이미 `@mipmap/ic_launcher`를 참조합니다. 이번 작업에서는 별도 리소스 패키지까지만 만들었습니다.

Android 8 이상은 투명 전경과 별도 연보라 배경(`#F7F2FF`)을 결합합니다. 원형/둥근 사각형은 런처가 결정합니다. 배경색 변경은 `res/values/rabbit_launcher_colors.xml`에서 할 수 있습니다. 이전 버전용 기본 PNG는 배경이 투명합니다.

## Android Studio에서 직접 생성

`New > Image Asset > Launcher Icons (Adaptive and Legacy)`에서 전경으로 `ic_launcher_foreground.png`를 선택하세요. 이미 여백이 들어간 파일이므로 `Trim: No`로 설정하고 추가 축소 없이 시작하세요. 배경은 `#F7F2FF`로 설정하세요. 미리보기에서 귀, 발, 스카프가 모두 보이는지 확인하세요.

## 제작 및 확인

내장 이미지 편집 도구로 배경을 제거한 뒤 PNG 해상도별로 내보냈습니다. 보이지 않는 극저알파 잔여값을 정리하여 크기 계산을 방해하지 않도록 했습니다. 핵심 그림 전체가 108dp 전경의 중앙 지름 66dp 원 안에 들어가는지 모든 해상도에서 확인했습니다. 원형/둥근 사각형 예시를 시각적으로 확인했습니다. 앱 빌드나 실기기 설치는 수행하지 않았습니다.

공식 기준: https://developer.android.com/develop/ui/compose/system/icon_design_adaptive

Play 스토어 등록용 기준: https://developer.android.com/distribute/google-play/resources/icon-design-specifications?hl=ko

512px 최종본은 PNG 헤더, 8비트 × RGBA 4채널, sRGB 색상 청크, 가로·세로 크기와 파일 용량을 확인했습니다. Play 스토어 가이드는 가능하면 투명 부분을 피하고 전체 배경을 채우도록 권장하므로, 실제 업로드에는 `google-play-icon-512.png`를 사용하세요. 투명본도 별도로 제공하여 배경 제거 요청을 유지했습니다.

편집 지시 요약: 원본 토끼의 달리는 자세, 얼굴, 보라색 팔레트, 주황색 스카프와 픽셀 윤곽을 유지하고 배경·테두리·장식을 제거하며, 실제 투명도를 적용하고 런처 안전 영역에 중심 배치.

# PaceOn Voice Build Pipeline (Qwen3-TTS)

러닝 앱 PaceOn의 캐릭터 음성 자산을 오프라인에서 생성하는 빌드 도구.
절대 규칙은 저장소 루트의 `CLAUDE.md`가 원본이다.

- 모델: `Qwen/Qwen3-TTS-12Hz-1.7B-VoiceDesign` + `Qwen/Qwen3-TTS-12Hz-1.7B-Base` (Apache 2.0)
- 상태: **Phase 1(음색 탐색·확정) 구현 완료.** Phase 3(배치 합성) 미구현.

## 왜 모델이 2개인가

`generate_voice_design()`은 `text` / `instruct` / `language`만 받고 **speaker
embedding을 입출력하지 않는다.** 즉 VoiceDesign 모델만으로는 음색을 고정할 수
없고, 클립마다 프롬프트로 재생성하면 음색이 흔들린다(CLAUDE.md 절대 규칙 위반).

재사용 가능한 음색 고정체는 Base 모델에 있다.

```
VoiceClonePromptItem.ref_spk_embedding : torch.Tensor (D,)
create_voice_clone_prompt(ref_audio, ref_text)     # tts_model_type == "base" 요구
```

공식 README도 이 워크플로를 문서화한다 ("build a reusable clone prompt from the
voice design reference"). 그래서 후보 생성은 VoiceDesign, embedding 추출은 Base다.

```
[1] design    VoiceDesign  프롬프트 -> 후보 오디오 n개
                 |
              Base        후보별 ref_spk_embedding 추출
                 |
                 | 사람이 나란히 듣고 1개 선택
                 v
[2] confirm               embedding + 레퍼런스 -> out/voices/{voiceId}/
                 v
[3] synthesize  Base       Script Bank + embedding -> 마스터 WAV   (미구현)
[4] encode      ffmpeg     마스터 -> 배포 포맷                      (미구현)
```

`confirm` 이 끝나면 음색이 파일로 굳는다. 이후 합성을 몇 번 돌려도 같은 음색이 나온다.

## 사용법

```bash
python -m src.design --status                              # 설정·진행 상태

python -m src.design --voice voice_01 --lang ko            # 후보 생성 (한국어 프롬프트)
python -m src.design --voice voice_01 --lang en            # 후보 생성 (영어 프롬프트)

python -m src.design --compare voice_01                    # 한 음색의 후보 전부 이어듣기
python -m src.design --compare voice_01 voice_02 \
       --candidate ko_007 ko_003                           # 두 음색 나란히 듣기

python -m src.design --confirm voice_01 --candidate ko_007 # 확정
```

`--line short|medium|long` 으로 비교에 쓸 대사를 바꿀 수 있다.

### 프롬프트 언어를 왜 양쪽 다 두는가

Qwen3-TTS 공식 예시에는 **중국어와 영어 instruct만 있고 한국어 예시가 없다.**
지원 언어 10종은 *합성 대상 언어* 목록이며 instruct 언어와 무관하다. API에서도
`instruct`와 `language`는 독립 파라미터다. 즉 한국어 instruct가 문법적으로는
가능하지만 품질이 보장되지 않는다.

`personas.yaml`에 `prompt_ko` / `prompt_en`을 모두 두고 실측으로 정한다.
instruct는 사용자에게 노출되지 않으므로 영어가 나으면 영어로 간다.

## 나란히 듣기가 필요한 이유

따로 들으면 달라 보이는데 붙이면 똑같은 경우가 많다. 특히
`voice_01`(여/10세)과 `voice_02`(남/7세)는 스펙이 유사해 모델이 같은 지점으로
수렴하기 쉽다. `voice_03`/`voice_04`도 비음 축이 겹친다.

`--compare`는 0.6초 무음을 사이에 두고 하나의 WAV로 이어붙인다(간격은
`audio_policy.yaml`의 `compare.gap_sec`). 구분되지 않으면 다른 시드로 재생성한다.

비음(코맹맹이)은 모델이 무시하는 경우가 많다. 후보를 충분히 뽑아도 안 나오면
`personas.yaml`의 `fallback_axis`에 적힌 축으로 03/04를 구분한다.

## 후보 판정용 대사

`scripts/script_bank.yaml`의 `design_probe` 3개를 후보마다 합성한다.
"안녕하세요" 같은 일반 문장이 아니라 실제 코칭 대사로 판정해야 러닝 중에
어떻게 들릴지 알 수 있다.

| 키 | 이벤트 | 용도 |
| --- | --- | --- |
| `short` | `PACE_TOO_FAST` | 짧은 발화의 명료도 |
| `medium` | `DISTANCE_MILESTONE` | 기본 판정. embedding 추출 레퍼런스 |
| `long` | `RUN_STARTED` | **아동 음색은 긴 문장에서 잘 무너진다. 필수 확인** |

대사에 숫자가 들어가면 로딩 단계에서 거부한다. 동적 수치는 앱 화면이 담당한다.

## 산출물

```
out/candidates/{voiceId}/{lang}/          # gitignore
  {lang}_{NNN}_short.wav
  {lang}_{NNN}_medium.wav
  {lang}_{NNN}_long.wav
  {lang}_{NNN}.speaker_embedding.npy
  {lang}_{NNN}.ref_code.npy
  {lang}_{NNN}.json                       # 프롬프트·seed·샘플링·QC
  index.json

out/voices/{voiceId}/                     # git 커밋
  speaker_embedding.npy
  ref_code.npy
  reference.wav
  sample_{short,medium,long}.wav
  voice.json
```

`out/voices/`는 **커밋한다.** 사람이 귀로 고른 선택 자체가 자산이고, 같은 시드로도
후보가 재현되지 않을 수 있다(샘플링이 확률적이고 지연 초기화 영향도 있다).

`voice.json`은 이 디렉터리만으로 동일 음색을 재현할 수 있도록 프롬프트 전문,
프롬프트 언어, seed, 전체 샘플링 파라미터, 두 모델의 repo@revision, 확정 일시,
파일 sha256을 담는다. `persona`는 `null`로 둔다 — voiceId와 persona는 분리한다.

## 안전 조치

| 조치 | 구현 위치 |
| --- | --- |
| 모델 revision을 커밋 SHA로 고정 | `config/models.yaml` |
| 로드 전 sha256 검증, 불일치 시 중단 | `src/model.py: fetch()` |
| 저장소에 실행 코드(.py 등) 있으면 중단 | 〃 |
| pickle 가중치 섞이면 중단 (safetensors만 허용) | 〃 |
| `trust_remote_code` 미사용 | 〃 |
| HF 캐시를 이 디렉터리로 격리 | `src/model.py: isolate_hf_cache()` |
| embedding을 `.npy`로 저장 (pickle 회피) | `src/design.py` |

두 저장소는 **pickle 0개, 실행 코드 0개, 전량 safetensors**다.

### ⚠ 패키지 이름

**`qwen-tts`를 설치한다. `qwen3-tts`가 아니다.** 모델 이름이 "Qwen3-TTS"라서
오타하기 쉬운데 PyPI에 그 이름의 별개 패키지가 실재한다(개인용 MLX CLI 도구,
author/license 없음, 의존성 완전히 다름). `requirements.txt`에 고정해 두었다.

## 요구 환경

- Python 3.11+ (검증: 3.12.14)
- ffmpeg / ffprobe (PATH에 있어야 한다)
- 모델 다운로드 약 9 GB (VoiceDesign 4.5 + Base 4.5, safetensors)
- VRAM: 단계마다 모델 1개만 로드하므로 6 GB에서 동작.
  `design`은 후보 생성(VoiceDesign) 후 Base로 교체해 embedding을 추출한다.
- `flash_attention_2`는 Windows 휠이 없다. `sdpa`가 기본값이다.

```bash
uv venv --python 3.12 .venv
uv pip install --python .venv/Scripts/python.exe -r requirements.txt
uv pip install --python .venv/Scripts/python.exe torch torchaudio \
  --index-url https://download.pytorch.org/whl/cu124
```

## 정규화 주의

`audio_policy.yaml`이 정책 원본이다. 코드에 하드코딩하지 않는다.

- 마스터는 WAV 24 kHz mono. Qwen3-TTS 네이티브 레이트이며 **업샘플하지 않는다.**
  모델 출력이 config와 다르면 조용히 리샘플하지 않고 중단한다.
- 정규화는 **반드시 2패스로 분리**한다. trim(`areverse`)과 `loudnorm`을 한 필터
  체인에 넣으면 2초를 넘는 입력에서 ffmpeg이 데드락에 빠진다.
- 2패스 `loudnorm`은 측정 패스의 `target_offset`을 적용 패스에 `offset=`으로
  넘겨야 한다. 빼먹으면 클립에 따라 목표를 1~2 LU 벗어난다.

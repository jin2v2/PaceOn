# Voice Package 재현 가이드 (MeloTTS / VOICE_A)

- 기준일: 2026-09-03
- 대상: `--vendor melotts --persona STABLE` → `voice-package/VOICE_A/`
- 상태: **미완료.** 클립 26개 생성·QC 통과했으나 길이 초과 3건이 열려 있다(§7 참고).

이 문서는 다른 팀원이 같은 결과를 재현할 수 있게 하는 것이 목적이다.

## 1. 선택한 백엔드와 이유

**MeloTTS (MIT, 자가 호스팅, CPU)**

GPU(RTX 4050 6GB)가 있어 원래 기준으로는 CosyVoice 2였지만 Windows에서 막혔다.
CosyVoice 2의 텍스트 프론트엔드는 `WeTextProcessing` → `pynini` → OpenFst를 타는데
`pynini` 2.1.7은 **manylinux 휠만 있고 Windows 휠이 0개**다. MSVC로 OpenFst sdist를
빌드하는 것은 사실상 불가능하고, 우회로는 WSL2뿐이라 설치 범위가 크게 늘어난다.

### 이 백엔드의 한계 (중요)

`MeloTTS-Korean`의 `config.json`은 `spk2id = {'KR': 0}`, 즉 **학습된 화자가 1명**이다.
(`n_speakers: 256`은 임베딩 테이블 크기일 뿐이다.) 그리고 MeloTTS에는 음색을 바꿀
수단이 없다 — zero-shot 복제도, 화자 임베딩 주입도, 피치/포먼트 파라미터도 없다.

**따라서 이 백엔드로는 VOICE_A 하나만 만들 수 있다.** 설계서 §4.4가 요구하는
VOICE_B/C/D는 다른 방법이 필요하다. `synth_melotts()`에 `VOICE_A`가 아니면 중단하는
가드를 넣어 두었다.

조절 가능한 것은 말투뿐이다: `speed`, `sdp_ratio`, `noise_scale`, `noise_scale_w`.

## 2. 환경

| 항목 | 값 |
| --- | --- |
| OS | Windows 11 Enterprise 10.0.26200 (AMD64) |
| Python | **3.10.21** (uv 관리, 시스템 3.14와 분리) |
| venv | `models/voice-melotts-eval/.venv` (2026-09-11 이전에는 `voice/.venv`) |
| ffmpeg | 9.0.1-full_build (Gyan), libopus 포함 |
| 실행 디바이스 | CPU (`PACEON_MELO_DEVICE` 미설정 시 기본) |

Python 3.10을 쓰는 이유: PyPI의 `melotts` 0.1.1이 `torch<2.0`으로 핀돼 있고
torch 1.13.1은 win_amd64 휠이 cp310까지뿐이다. 공식 GitHub 쪽 `requirements.txt`는
torch 무핀이지만 `transformers==4.27.4`, `librosa==0.9.1` 같은 옛 핀이 있어 3.10이 가장 안전하다.

## 3. 재현 순서

```bash
# 1) Python 3.10 + 격리 venv
uv python install 3.10
cd voice
uv venv --python <uv python 3.10 경로> .venv

# 2) torch CPU + numpy 핀
uv pip install --python .venv/Scripts/python.exe \
  --index-url https://download.pytorch.org/whl/cpu \
  --extra-index-url https://pypi.org/simple \
  torch torchaudio "numpy<2"

# 3) MeloTTS 소스 (커밋 고정)
git clone --depth 1 https://github.com/myshell-ai/MeloTTS.git vendor/MeloTTS
git -C vendor/MeloTTS checkout 209145371cff8fc3bd60d7be902ea69cbdb7965a
uv pip install --python .venv/Scripts/python.exe -e vendor/MeloTTS

# 4) 아래 §5의 우회 3건 적용
uv pip install --python .venv/Scripts/python.exe "setuptools<81"
uv pip uninstall --python .venv/Scripts/python.exe unidic
uv pip install --python .venv/Scripts/python.exe kiwipiepy

# 5) 빌드
export PACEON_MELO_VERSION=MeloTTS-KR-0207e5ad
export PATH="<ffmpeg bin>:$PATH"
python build_voice.py --vendor melotts --persona STABLE
```

`python -m unidic download`(일본어 사전 250 MB)는 **실행하지 않는다.** §5-② 참고.

## 4. 모델 가중치 — 커밋·해시 고정

`build_voice.py`의 `MELO_PINS`에 고정돼 있고, 로드 전에 검증한다. 불일치 시 빌드가 중단된다.

| 저장소 | 커밋 | 파일 | 크기 | sha256 |
| --- | --- | --- | --- | --- |
| `myshell-ai/MeloTTS-Korean` (MIT) | `0207e5adfc90129a51b6b03d89be6d84360ed323` | `checkpoint.pth` | 207.9 MB | `48e3ff3fd0b5348e095f0468e60ae727507564100f58142ef3a922ead6e0a4d0` |
| `kykim/bert-kor-base` | `1779cc0982ada0216dd6de0dd4e86fb78201926d` | `pytorch_model.bin` | 475.8 MB | `ae43a392e533ccb9fd38e5c65130aeee50381b87e81e795f9d90469accd78236` |
| `tohoku-nlp/bert-base-japanese-v3` | `65243d6e5629b969c77309f217bd7b1a79d43c7e` | 토크나이저만 | 238 KB | (LFS 아님) |

작은 설정 파일(`config.json`, `vocab.txt` 등)은 LFS가 아니라 API가 해시를 주지 않는다.
커밋 SHA 고정이 그 내용까지 함께 보장한다.

로컬 HF 캐시 실측: 4.6 GB (`~/.cache/huggingface`)

### 보안 조치 (구현되어 있고 우회하지 말 것)

두 가중치 파일 **653.7 MB는 pickle**이며 두 저장소 모두 safetensors 변환본이 없다.
`melo/download_utils.py`는 `torch.load(ckpt_path, map_location=device)`를 호출하면서
`weights_only`를 지정하지 않는다. 즉 torch 2.6+ 의 기본값(True)에 의존해 방어된다.

1. `_assert_pickle_defense()` — `TORCH_FORCE_NO_WEIGHTS_ONLY_LOAD`가 설정돼 있거나
   torch의 `weights_only` 기본값이 꺼져 있으면 **합성을 거부한다.**
   로드가 깨진다고 `weights_only=False`로 되돌리지 말 것. 방어를 스스로 끄는 것이다.
2. `_prefetch_and_verify()` — 고정 커밋으로 미리 받고 sha256을 검증한 뒤
   `HF_HUB_OFFLINE=1`로 캐시를 잠근다. melo는 revision 없이 허브를 호출하므로
   잠그지 않으면 검증한 커밋이 아닌 최신 main을 따라갈 수 있다.
3. 검증된 경로를 `TTS(config_path=..., ckpt_path=...)`로 직접 주입한다.

## 5. 알려진 문제와 우회

### ① librosa가 `pkg_resources`를 찾지 못함

`setuptools` 81에서 `pkg_resources`가 제거됐지만 `librosa==0.9.1`(2022)은 아직 쓴다.

```bash
uv pip install "setuptools<81"     # 80.10.2 사용
```

### ② MeCab 초기화 실패 — 한국어인데 일본어 사전을 요구

`melo/text/cleaner.py`가 전 언어 모듈을 import하고 `japanese.py:367`이 **import 시점에**
`MeCab.Tagger()`를 만든다. 빈 `unidic` 패키지가 먼저 잡혀 실패한다.

```bash
uv pip uninstall unidic            # unidic-lite로 폴백 → 250 MB 다운로드 회피
```

**`python-mecab-ko`를 설치하지 말 것.** 이 패키지의 `mecab/`과 `mecab-python3`의
`MeCab/`이 Windows 대소문자 비구분 파일시스템에서 **같은 디렉터리로 합쳐져 양쪽 다
깨진다.** 이미 겪었다. 복구는 해당 디렉터리를 지우고 `mecab-python3`를 재설치.

### ③ g2pkk의 Windows 경로가 막혀 있음

`g2pkk`의 `check_mecab()`은 Windows에서 `eunjeon`을 요구하지만 `eunjeon` 0.4.0은
**cp36 휠뿐**이라 3.10에 설치할 수 없다. (게다가 `subprocess.Popen('pip install eunjeon')`을
shell 없이 호출해 그 자체로 깨져 있다.)

실제로 필요한 인터페이스는 `.pos(text) → [(표면형, 태그)]` **하나뿐**(`utils.annotate`)이라
`kiwipiepy`로 대체했다. site-packages를 편집하지 않고 `build_voice.py`의 `_KiwiPos`에서
monkeypatch한다.

주의: Kiwi의 `Token.form`은 기본형이고(`빨라→빠르+어`) span은 축약형에서 겹친다
(`났어→나/았/어`가 같은 글자). `annotate()`는 표면형이 원문을 정확히 복원할 때만 주석을
달고 **실패하면 조용히 발음 규칙을 전부 건너뛴다.** span 슬라이싱은 21/26 실패했고,
문자 위치별 태그 배열로 재구성해 26/26 복원시켰다.

### ④ 프로세스 첫 추론만 결과가 다름

지연 초기화로 연산 경로가 한 번 정해지기 때문. 모델 로드 직후 워밍업 추론 1회를
넣어 해결했다(`_melo()`). 이게 없으면 첫 클립만 재합성 때 달라진다.

### ⑤ Opus 파일 해시가 재인코딩마다 바뀜

Ogg 페이지 serial number가 인코딩마다 랜덤이다. 같은 오디오도 파일 해시가 달라진다.
`-fflags +bitexact`, `-map_metadata -1`, `-serial_offset 0`을 다 걸어도 안 된다
(`-serial_offset`은 랜덤 base에 더하는 오프셋이라 절대값 고정 불가).

Android가 asset checksum으로 무결성을 검사하므로(설계서 §4.5, §23.1) 재빌드마다
26개 체크섬이 바뀌면 클라이언트가 전량 재다운로드한다. `.cache/built/{scriptId}.json`
사이드카에 `cacheKey`+`sha256`을 기록해 일치하면 재인코딩을 건너뛰도록 했다.

### ⑥ 정규화는 반드시 2패스

trim(`areverse`)과 `loudnorm`을 한 필터 체인에 넣으면 2초를 넘는 입력에서 ffmpeg이
데드락에 빠진다. **합치지 말 것.** `run_ff()`의 120초 타임아웃이 안전망이다.

### ⑦ loudnorm 2패스에 `offset`을 빼먹으면 안 됨

측정 패스가 돌려준 `target_offset`을 적용 패스에 `offset=`으로 넘겨야 한다.
빼먹으면 0으로 간주되어 클립에 따라 목표를 1~2 LU 벗어난다.
(실측: 편차 2.7 LU → 수정 후 1.1 LU)

### ⑧ ffmpeg PATH

winget 설치 후 PATH는 새 셸에만 적용된다. 기존 셸에서는 절대 경로를 붙여야 한다.

```
C:\Users\SSAFY\AppData\Local\Microsoft\WinGet\Packages\
  Gyan.FFmpeg_Microsoft.Winget.Source_8wekyb3d8bbwe\ffmpeg-9.0.1-full_build\bin
```

## 6. 환경변수

| 변수 | 값 | 용도 |
| --- | --- | --- |
| `PACEON_MELO_VERSION` | `MeloTTS-KR-0207e5ad` | 모델 버전. **캐시 키에 들어간다.** 바꾸면 전량 재합성 |
| `PACEON_VOICE_MODEL_VERSION` | (미설정) | 설정 시 위를 덮어쓴다 |
| `PACEON_MELO_DEVICE` | (미설정 → `cpu`) | `cuda`로 바꾸면 GPU 사용 |
| `COSYVOICE_MODEL_DIR` | (미설정) | CosyVoice 미사용 |
| `HF_HUB_OFFLINE` | 코드가 `1`로 설정 | 검증 후 캐시 잠금 |

`speed`를 바꾸면 `PACEON_MELO_VERSION`에 반영할 것 (예: `MeloTTS-KR-0207e5ad-sp115`).
그래야 캐시 키가 갱신되고 재현 조건이 정직하게 남는다.

## 7. 미해결 — 길이 초과 3건

QC 임계값(1.0~6.0s)을 초과하는 클립이 3개 있다. **임계값을 낮춰 통과시키지 말 것.**

| scriptId | 글자 | 길이 |
| --- | --- | --- |
| `STABLE_PACE_TOO_FAST_V1` | 41자 | 6.61s |
| `STABLE_RUN_ENDED_V1` | 32자 | 6.51s |
| `STABLE_DISTANCE_MILESTONE_V1` | 34자 | 6.49s |

원인은 두 가지가 겹쳐 있다.

1. `speed=1.0`의 발화 속도가 **5.64자/초**로 한국어 자연 발화(6.5~7자/초)보다 느리다.
   `speed=1.15`로 올리면 6.36자/초, **26/26 통과**(최대 5.83s)한다.
2. MeloTTS가 문장을 2개로 쪼개 합성하고 사이에 50 ms 무음을 넣는다
   (`audio_numpy_concat`). 그래서 32자 클립이 36자 클립보다 길다.

선택지는 speed 조정(문장 무수정) 또는 문장 단축(`gen_script_bank.py` 수정)이며
**아직 결정되지 않았다.** STABLE은 "차분한 톤"이라 속도를 올리면 페르소나와 충돌할
수 있어 청취 판단이 필요하다.

## 8. 백업 대상

`.gitignore`에 `models/voice-melotts-eval/.cache/`가 있지만 **`.cache/raw/`는 별도로 백업해야 한다.**

`.cache/raw/`는 벤더 원본 WAV(23 MB, 52파일)다. MeloTTS 출력은 `noise_scale`,
`noise_scale_w`, `sdp_ratio`가 모두 확률적 샘플링이라 **같은 문장을 다시 합성하면
결과가 미묘하게 달라진다.** 문장 해시로 시드를 고정해 두었지만 라이브러리·하드웨어가
바뀌면 재현이 깨질 수 있다.

즉 모델이 사라져도 `.cache/raw/`만 있으면 동일한 패키지를 재빌드할 수 있고,
없으면 **음성이 미묘하게 다른 패키지**가 된다.

## 9. 산출물

```
voice-package/VOICE_A/
  clips/          *.opus 26개, 합계 약 570 KB
  manifest.json   assetCount 26, voiceProvenance, assetManifest, checksum
```

manifest 규격은 설계서 §7.1(voiceIdentity, voiceModelVersion, assetManifest,
mandatoryEventClips, variantClips, checksum)과 §23.1(추적 정보)을 따른다.

## 10. 패키지 버전 (pip freeze)

핵심 항목:

```
torch==2.14.0                 (CPU 빌드, +cpu)
torchaudio==2.11.0
numpy==1.26.4                 (2.x 금지)
transformers==4.27.4          (MeloTTS 하드핀)
tokenizers==0.13.3
librosa==0.9.1                (MeloTTS 하드핀)
numba==0.67.0
setuptools==80.10.2           (<81 필수)
soundfile==0.14.0
g2pkk==0.1.2
jamo==0.4.1
kiwipiepy==0.23.2             (eunjeon 대체)
kiwipiepy-model==0.23.0
mecab-python3==1.0.9
unidic-lite==1.0.8            (unidic 정식판 금지)
huggingface-hub==0.36.2
melotts==0.1.2                (-e vendor/MeloTTS)
```

전체 144개 목록:

```bash
uv pip freeze --python .venv/Scripts/python.exe
```

# MeloTTS 음성 파이프라인 (중단)

> **이 디렉터리는 현재 쓰이지 않습니다.**
> 진행 중인 파이프라인은 [`../voice-build/`](../voice-build/) 입니다.
> 여기 있는 코드는 MeloTTS 평가 기록으로 남겨 둔 것이며 실행하지 않습니다.

- 평가 기간: 2026-09-02 ~ 09-03
- 결론: **채택하지 않음.** 대체 모델은 Qwen3-TTS-12Hz-1.7B 계열
- 상세 근거와 재현 절차: [`SETUP.md`](SETUP.md)

## 왜 채택하지 않았나

### 1. 음색을 1종밖에 만들 수 없다 (결정적 이유)

`myshell-ai/MeloTTS-Korean` 의 `config.json` 은 `spk2id = {'KR': 0}` 이다.
학습된 화자가 1명이고(`n_speakers: 256` 은 임베딩 테이블 크기일 뿐), MeloTTS 에는
음색을 바꿀 수단이 없다 — zero-shot 복제도, 화자 임베딩 주입도, 피치·포먼트
파라미터도 없다.

설계서 §4.4 는 4개 페르소나에 각각 다른 Voice Identity 를 요구한다. 이 모델로는
`VOICE_A` 하나뿐이고, 나머지 3종을 다른 엔진으로 만들면 §14 원칙("같은 캐릭터
안에서는 같은 TTS 엔진·Voice Model Version 사용")이 캐릭터별로 깨진다.

조절 가능한 것은 말투뿐이다: `speed`, `sdp_ratio`, `noise_scale`, `noise_scale_w`.

### 2. Windows 툴체인 마찰이 크다

`SETUP.md` §5 에 우회 8건을 기록해 두었다. 요약하면:

| 문제 | 원인 |
| --- | --- |
| `librosa` import 실패 | setuptools 81 이 `pkg_resources` 제거. `<81` 고정 필요 |
| MeCab 초기화 실패 | 한국어만 써도 일본어 사전을 요구. `unidic-lite` 로 폴백 |
| `python-mecab-ko` 설치 시 전체 붕괴 | `mecab/` 과 `MeCab/` 이 대소문자 비구분 FS 에서 병합 |
| `g2pkk` 동작 불가 | Windows 에서 `eunjeon` 요구, cp36 휠뿐 |

`g2pkk` 는 `kiwipiepy` 로 대체했다. 필요한 인터페이스가 `.pos(text)` 하나뿐이었다.

### 3. 참고로, 대안이던 CosyVoice 2 는 설치 자체가 막혔다

`WeTextProcessing` → `pynini` → OpenFst 를 타는데 `pynini` 는 Windows 휠이 없다.
WSL2 를 경유해야 해서 설치 범위가 크게 늘어난다. 이 때문에 MeloTTS 를 먼저 시도했다.

## 중단 시점의 상태

STABLE 페르소나 26클립을 생성해 QC 를 통과했으나, **길이 초과 3건이 미해결**이다.

```
STABLE_PACE_TOO_FAST_V1        41자  6.61s  > 6.0s
STABLE_RUN_ENDED_V1            32자  6.51s
STABLE_DISTANCE_MILESTONE_V1   34자  6.49s
```

원인은 `speed=1.0` 의 발화 속도가 5.64자/초로 한국어 자연 발화(6.5~7자/초)보다
느린 것이다. `speed=1.15` 로 올리면 6.36자/초로 26/26 통과한다. 이 판단을 하기 전에
모델을 교체했으므로 열린 상태로 남는다.

## 그래도 살려 둔 이유

여기서 얻은 것 중 상당수가 현재 파이프라인에 그대로 들어갔다.

- **정규화 2패스 구조** — trim(`areverse`)과 `loudnorm` 을 한 필터 체인에 넣으면
  2초 초과 입력에서 ffmpeg 이 데드락에 빠진다
- **loudnorm `offset`** — 측정 패스의 `target_offset` 을 적용 패스에 넘기지 않으면
  목표를 1~2 LU 벗어난다
- **Ogg serial 비결정성** — 재인코딩마다 파일 해시가 바뀌어 앱이 전량 재다운로드한다
- **워밍업 추론** — 프로세스 첫 추론만 결과가 달라 재현성이 깨진다

같은 함정을 다시 밟지 않기 위한 기록이다.

## 파일

| 파일 | 내용 |
| --- | --- |
| `SETUP.md` | 재현 절차, 모델 커밋·sha256, 우회 8건 |
| `build_voice.py` | 합성 → 정규화 → QC → manifest 파이프라인 |
| `gen_script_bank.py` | 문장 원본. `script_bank.csv` 는 생성물 |
| `coaching_contracts.json` | Structured Coaching Contract 10종 (설계서 §5.1) |
| `persona_style_guide.md` | 4 Persona 톤 기준 |
| `smoke_test.py` | 문장 1개 파이프라인 검증 |

`vendor/`, `.venv/`, `.cache/`, `voice-package/` 는 gitignore 대상이다.
이 디렉터리의 `.cache/raw/` 는 백업 대상이 **아니다** — 파이프라인이 중단되었고
산출물을 쓰지 않는다. (백업이 필요한 것은 `models/voice-build/.cache/raw/` 다)

#!/usr/bin/env python3
"""PaceOn Default Voice Package 빌더.

빌드 타임 자산 생산 도구다. 런타임 TTS 연동이 아니다.
한 코칭 = 하나의 완전한 문장 클립. 조각을 이어 붙이지 않는다.
(설계서 §4.2, §6.1, §7.1)

  python build_voice.py --vendor placeholder --persona STABLE
  python build_voice.py --vendor melotts    --persona STABLE

파이프라인:
  script_bank.csv
    -> 합성 (vendor)            -> .cache/raw/*.wav    벤더 원본. 별도 백업 대상.
    -> 정규화 패스 1 (trim)      -> .cache/norm/*.wav
    -> 정규화 패스 2 (loudnorm)  -> voice-package/<VOICE>/clips/*.opus
    -> QC
    -> manifest.json
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
import platform
import re
import shutil
import subprocess
import sys
import wave
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
SCRIPT_BANK = HERE / "script_bank.csv"
CACHE = HERE / ".cache"
RAW_DIR = CACHE / "raw"
NORM_DIR = CACHE / "norm"
BUILT_DIR = CACHE / "built"
PKG_ROOT = HERE / "voice-package"

PACKAGE_VERSION = "1.0.0"

# 설계서 §4.4. 성장 단계가 바뀌어도 Voice를 교체하지 않는다.
VOICE_IDENTITY = {
    "STABLE": "VOICE_A",
    "ANXIOUS": "VOICE_B",
    "CONFUSED": "VOICE_C",
    "AVOIDANT": "VOICE_D",
}

# 설계서 §9, §27. 이벤트마다 음색·볼륨이 튀지 않게 전 클립을 같은 규격으로 정규화한다.
# 이 값은 Android 재생 측과의 계약이다. 임의로 바꾸지 않는다.
SPEC = {
    "sampleRate": 24000,
    "channels": 1,
    "codec": "libopus",
    "bitrate": "48k",
    "loudnessI": -16.0,   # LUFS
    "truePeak": -1.5,     # dBTP
    "lra": 11.0,          # LU
}

# QC 임계값. 통과시키려고 완화하지 않는다.
#   길이 하한 - 이보다 짧으면 합성이 실패해 무음/절삭이 났다고 본다.
#   길이 상한 - 러닝 중 코칭은 최대 2문장(설계서 §13.2)이므로 이 이상이면 문장이 길다.
QC = {
    "minDurationSec": 1.0,
    "maxDurationSec": 6.0,
    "loudnessTolLU": 1.0,
    "truePeakTolDB": 0.3,
    "minSilenceHeadroomDB": 40.0,  # 무음 파일 검출용. 최대 진폭이 이만큼도 안 되면 무음.
}

FF_TIMEOUT = 120  # ffmpeg 한 호출당 상한. 데드락 시 빌드 전체가 멈추는 것을 막는다.

# 프로세스당 1회만 모델을 로드한다. 클립마다 로드하면 26배 느려진다.
_MODEL: dict[str, object] = {}

# CosyVoice zero-shot 레퍼런스. transcript는 녹음에서 실제로 말한 내용과
# 글자 단위로 일치해야 한다. 다르면 음색이 흔들린다.
COSY_REF: dict[str, dict[str, str]] = {
    # "VOICE_A": {"wav": "refs/voice_a.wav", "transcript": "..."},
}

# MeloTTS가 내려받는 가중치를 커밋으로 고정하고 해시로 검증한다.
#
# melo/download_utils.py 와 melo/text/korean.py 는 revision 없이
# hf_hub_download / AutoTokenizer.from_pretrained 를 호출한다. 즉 저장소가
# 갱신되면 우리가 검증하지 않은 가중치를 조용히 따라간다. 게다가 두 pickle
# 파일은 safetensors 대안이 없어 내용 검증이 유일한 방어선이다.
#
# sha256이 None인 항목은 LFS가 아니어서 API가 해시를 주지 않는 작은 설정 파일이다.
# 커밋 SHA 고정이 그 내용까지 함께 보장한다.
MELO_PINS: dict[str, dict] = {
    "myshell-ai/MeloTTS-Korean": {
        "revision": "0207e5adfc90129a51b6b03d89be6d84360ed323",
        "files": {
            "checkpoint.pth": "48e3ff3fd0b5348e095f0468e60ae727507564100f58142ef3a922ead6e0a4d0",
            "config.json": None,
        },
    },
    "kykim/bert-kor-base": {
        "revision": "1779cc0982ada0216dd6de0dd4e86fb78201926d",
        "files": {
            "pytorch_model.bin": "ae43a392e533ccb9fd38e5c65130aeee50381b87e81e795f9d90469accd78236",
            "config.json": None,
            "vocab.txt": None,
            "tokenizer_config.json": None,
        },
    },
    # melo/text/japanese.py 가 import 시점에 토크나이저만 가져온다. 한국어엔 쓰이지 않는다.
    "tohoku-nlp/bert-base-japanese-v3": {
        "revision": "65243d6e5629b969c77309f217bd7b1a79d43c7e",
        "files": {"vocab.txt": None, "tokenizer_config.json": None},
    },
}


# --------------------------------------------------------------------------- ff

def run_ff(args: list[str], *, timeout: int = FF_TIMEOUT) -> str:
    """ffmpeg/ffprobe 실행. stderr를 돌려준다.

    -nostdin 필수. stdin이 열려 있으면 ffmpeg이 입력을 기다리며 멈출 수 있다.
    timeout 필수. 필터 조합에 따라 ffmpeg이 진행하지 않는 경우가 있다.
    """
    try:
        p = subprocess.run(
            args,
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
        )
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"ffmpeg {timeout}초 초과 (필터 데드락 의심): {' '.join(args[:8])} ...")
    if p.returncode != 0:
        tail = "\n".join((p.stderr or "").strip().splitlines()[-12:])
        raise RuntimeError(f"ffmpeg 실패 rc={p.returncode}\n{tail}")
    return p.stderr or ""


def ff_bin(name: str) -> str:
    path = shutil.which(name)
    if not path:
        raise SystemExit(f"{name}을 찾을 수 없습니다. ffmpeg 설치가 필요합니다.")
    return path


def probe_duration(path: Path) -> float:
    out = subprocess.run(
        [ff_bin("ffprobe"), "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", str(path)],
        stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=FF_TIMEOUT,
    )
    return float(out.stdout.strip())


_JSON_BLOCK = re.compile(r"\{[^{}]*\"input_i\"[^{}]*\}", re.S)


def measure_loudness(path: Path) -> dict[str, float]:
    """loudnorm 분석 패스. 파일을 측정만 하고 출력은 버린다."""
    stderr = run_ff([
        ff_bin("ffmpeg"), "-nostdin", "-hide_banner", "-nostats",
        "-i", str(path),
        "-af", f"loudnorm=I={SPEC['loudnessI']}:TP={SPEC['truePeak']}:LRA={SPEC['lra']}:print_format=json",
        "-f", "null", "-",
    ])
    m = _JSON_BLOCK.search(stderr)
    if not m:
        raise RuntimeError(f"loudnorm 측정값을 파싱하지 못했습니다: {path.name}")
    raw = json.loads(m.group(0))
    return {k: (float("-inf") if str(v).startswith("-inf") else float(v))
            for k, v in raw.items() if k.startswith(("input_", "target_"))}


def peak_dbfs(path: Path) -> float:
    """최대 진폭. 무음 파일 검출용."""
    stderr = run_ff([
        ff_bin("ffmpeg"), "-nostdin", "-hide_banner", "-nostats",
        "-i", str(path), "-af", "volumedetect", "-f", "null", "-",
    ])
    m = re.search(r"max_volume:\s*(-?[\d.]+) dB", stderr)
    return float(m.group(1)) if m else float("-inf")


# ---------------------------------------------------------------------- vendors

def synth_placeholder(text: str, voice_identity: str, out_path: Path) -> None:
    """TTS 없이 파이프라인을 검증하기 위한 합성 대체물.

    한국어 발화 속도(약 6.5자/초)로 길이를 추정해 유성음 비슷한 버즈를 만든다.
    음성 품질과 무관하고, 정규화/QC/manifest 경로가 실제로 도는지만 확인한다.
    """
    import array
    import math

    sr = 48000
    dur = min(5.5, max(1.2, len(text) / 6.5))
    n = int(sr * dur)
    buf = array.array("h")
    f0 = 165.0 if voice_identity in ("VOICE_A", "VOICE_C") else 210.0
    for i in range(n):
        t = i / sr
        # 음절 리듬 (초당 약 4음절) 엔벨로프
        syl = 0.5 * (1.0 - math.cos(2 * math.pi * 4.0 * t))
        # 시작/끝 페이드
        fade = min(1.0, t / 0.05, (dur - t) / 0.05)
        s = (math.sin(2 * math.pi * f0 * t)
             + 0.45 * math.sin(2 * math.pi * f0 * 2 * t)
             + 0.20 * math.sin(2 * math.pi * f0 * 3 * t))
        buf.append(int(max(-1.0, min(1.0, s * 0.22 * syl * max(0.0, fade))) * 32767))

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(out_path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(buf.tobytes())


class _KiwiPos:
    """g2pkk에 주입할 형태소 분석기 대체물.

    g2pkk는 Windows에서 eunjeon을 요구하는데 eunjeon은 cp36 휠뿐이라
    Python 3.10에 설치할 수 없다. g2pkk가 실제로 쓰는 인터페이스는
    .pos(text) -> [(표면형, 태그)] 하나뿐이라(utils.annotate) kiwipiepy로 대체한다.

    Kiwi의 Token.form은 기본형이고('빨라' -> '빠르'+'어'), span은 축약형에서
    서로 겹친다('났어' -> 나/았/어가 같은 글자를 가리킴). annotate()는 토큰
    표면형이 원문(공백 제외)을 정확히 복원할 때만 주석을 달고, 실패하면 조용히
    무주석 문자열을 반환해 한국어 발음 규칙이 통째로 빠진다. 따라서 문자 위치별
    태그 배열을 만든 뒤 연속 구간을 묶어 원문을 정확히 덮도록 재구성한다.
    """

    def __init__(self):
        from kiwipiepy import Kiwi
        self._kiwi = Kiwi()

    def pos(self, text: str) -> list[tuple[str, str]]:
        n = len(text)
        tags: list[str | None] = [None] * n
        for t in self._kiwi.tokenize(text):
            for i in range(t.start, min(t.start + t.len, n)):
                if tags[i] is None:
                    tags[i] = t.tag
        out: list[tuple[str, str]] = []
        buf, cur = "", None
        for i, ch in enumerate(text):
            if ch == " ":
                continue
            tg = tags[i] or "NNG"
            if cur is None:
                buf, cur = ch, tg
            elif tg == cur:
                buf += ch
            else:
                out.append((buf, cur))
                buf, cur = ch, tg
        if buf:
            out.append((buf, cur))
        return out


def _assert_pickle_defense() -> None:
    """torch.load의 weights_only 방어가 켜져 있는지 확인하고, 꺼져 있으면 중단한다.

    MeloTTS 체크포인트(checkpoint.pth 199MB, pytorch_model.bin 454MB)는 pickle이고
    melo/download_utils.py는 `torch.load(ckpt_path, map_location=device)`로 열면서
    weights_only를 지정하지 않는다. torch 2.6+ 의 기본값(True)에 의존해 방어되는
    구조이므로, 그 기본값이 꺼지면 임의 코드 실행 경로가 조용히 열린다.

    두 저장소 모두 safetensors 변환본이 없어 pickle을 우회할 방법이 없다.
    그래서 방어가 꺼진 상태로는 합성을 진행하지 않는다.
    """
    import torch

    forced = os.environ.get("TORCH_FORCE_NO_WEIGHTS_ONLY_LOAD")
    if forced and forced not in ("0", "false", "False", ""):
        raise SystemExit(
            "TORCH_FORCE_NO_WEIGHTS_ONLY_LOAD 가 설정되어 pickle 방어가 꺼져 있습니다.\n"
            "  MeloTTS 체크포인트는 pickle이므로 이 상태로 로드하지 않습니다.\n"
            "  이 환경변수를 해제하고 다시 실행하세요."
        )

    default_on = None
    try:
        from torch.serialization import _default_to_weights_only
        default_on = bool(_default_to_weights_only(None))
    except Exception:
        # 사설 API가 사라진 경우 버전으로 판단한다. weights_only 기본값은 2.6에서 True가 됐다.
        try:
            major, minor = (int(x) for x in torch.__version__.split(".")[:2])
            default_on = (major, minor) >= (2, 6)
        except Exception:
            default_on = None

    if default_on is False:
        raise SystemExit(
            f"torch {torch.__version__} 의 torch.load 기본값이 weights_only=False 입니다.\n"
            "  MeloTTS 체크포인트는 pickle이라 임의 코드가 실행될 수 있습니다.\n"
            "  torch 2.6 이상으로 올리세요. weights_only=False로 우회하지 않습니다."
        )
    if default_on is None:
        print("  ! weights_only 기본값을 확인할 수 없습니다. torch 버전을 점검하세요.")
    else:
        print(f"  pickle 방어: torch {torch.__version__} weights_only 기본 적용됨")


def _prefetch_and_verify() -> dict[str, Path]:
    """고정 커밋으로 미리 내려받고 해시를 검증한 뒤 캐시를 잠근다.

    검증이 끝나면 HF_HUB_OFFLINE=1 로 잠근다. melo는 revision 없이 허브를
    호출하므로, 잠그지 않으면 검증한 커밋이 아닌 최신 main을 따라갈 수 있다.
    프리페치가 빠진 파일이 있으면 여기서 시끄럽게 실패하는 것이 맞다.
    """
    from huggingface_hub import hf_hub_download

    resolved: dict[str, Path] = {}
    for repo, spec in MELO_PINS.items():
        rev = spec["revision"]
        for name, want in spec["files"].items():
            p = Path(hf_hub_download(repo_id=repo, filename=name, revision=rev))
            if want:
                got = sha256_file(p)
                if got != want:
                    raise SystemExit(
                        f"{repo}@{rev[:12]} 무결성 검증 실패: {name}\n"
                        f"  기대: {want}\n  실제: {got}\n"
                        f"  받은 가중치가 고정값과 다릅니다. 로드를 중단합니다."
                    )
                print(f"  sha256 OK  {repo.split('/')[-1]}/{name}")
            resolved[f"{repo}/{name}"] = p

    os.environ["HF_HUB_OFFLINE"] = "1"
    return resolved


def _melo() -> object:
    """MeloTTS 모델. 프로세스당 1회만 로드한다."""
    if "melotts" not in _MODEL:
        _assert_pickle_defense()
        pins = _prefetch_and_verify()
        import g2pkk.g2pkk as _g2pkk
        _g2pkk.G2p.check_mecab = lambda self: None
        _g2pkk.G2p.get_mecab = lambda self, _shim=_KiwiPos(): _shim

        from melo.api import TTS
        # 검증한 파일 경로를 직접 넘긴다. 인자를 주면 melo가 다시 내려받지 않는다.
        tts = TTS(
            language="KR",
            device=os.environ.get("PACEON_MELO_DEVICE", "cpu"),
            config_path=str(pins["myshell-ai/MeloTTS-Korean/config.json"]),
            ckpt_path=str(pins["myshell-ai/MeloTTS-Korean/checkpoint.pth"]),
        )

        # 워밍업. 프로세스의 첫 추론만 결과가 미묘하게 다르다(지연 초기화로 연산
        # 경로가 한 번 정해진다). 버리는 추론을 한 번 돌려 이후 합성이 시드에
        # 대해 재현되게 만든다. 이게 없으면 첫 클립만 재합성 때 달라진다.
        tts.tts_to_file("준비", tts.hps.data.spk2id["KR"], None, speed=1.0, quiet=True)
        _MODEL["melotts"] = tts
    return _MODEL["melotts"]


def synth_melotts(text: str, voice_identity: str, out_path: Path) -> None:
    """MeloTTS 한국어 합성. 44.1kHz wav로 쓰고 정규화 패스 1이 24kHz로 내린다."""
    if voice_identity != "VOICE_A":
        raise SystemExit(
            f"MeloTTS 한국어 모델은 학습된 화자가 1명(spk2id={{'KR': 0}})이라 "
            f"{voice_identity}를 만들 수 없습니다. VOICE_A만 지원합니다."
        )
    tts = _melo()
    # sdp_ratio/noise_scale/noise_scale_w가 확률적 샘플링이라 같은 문장도 매번
    # 결과가 다르다. 문장에서 시드를 유도해 재합성 시에도 동일한 음성이 나오게 한다.
    import torch
    torch.manual_seed(int(hashlib.sha256(text.encode("utf-8")).hexdigest()[:8], 16))
    out_path.parent.mkdir(parents=True, exist_ok=True)
    tts.tts_to_file(text, tts.hps.data.spk2id["KR"], str(out_path), speed=1.0, quiet=True)


def synth_cosyvoice(text: str, voice_identity: str, out_path: Path) -> None:
    """CosyVoice 2 zero-shot 합성. COSY_REF의 레퍼런스 음색을 따라간다."""
    raise NotImplementedError(
        "synth_cosyvoice 미구현. COSY_REF와 설치된 cosyvoice 패키지 소스를 확인하고 채운다."
    )


VENDORS = {
    "placeholder": synth_placeholder,
    "melotts": synth_melotts,
    "cosyvoice": synth_cosyvoice,
}


# ------------------------------------------------------------------ provenance

def model_version(vendor: str) -> str:
    """재현 조건의 핵심. 이 값이 캐시 키에 들어가므로 모델이 바뀌면 전량 재합성된다."""
    explicit = os.environ.get("PACEON_VOICE_MODEL_VERSION")
    if explicit:
        return explicit
    if vendor == "melotts":
        return os.environ.get("PACEON_MELO_VERSION", "UNSET")
    if vendor == "cosyvoice":
        d = os.environ.get("COSYVOICE_MODEL_DIR", "UNSET")
        return Path(d).name if d != "UNSET" else "UNSET"
    return "placeholder-v1"


def voice_fingerprint(vendor: str, voice_identity: str) -> dict:
    """이 패키지를 다시 만들려면 무엇이 같아야 하는지 기록한다."""
    try:
        ffver = subprocess.run(
            [ff_bin("ffmpeg"), "-version"], stdin=subprocess.DEVNULL,
            capture_output=True, text=True, timeout=30,
        ).stdout.splitlines()[0]
    except Exception:
        ffver = "unknown"

    pkgs = {}
    for name in ("torch", "melo", "transformers", "librosa"):
        try:
            mod = __import__(name)
            pkgs[name] = getattr(mod, "__version__", "unknown")
        except Exception:
            pass

    return {
        "vendor": vendor,
        "voiceIdentity": voice_identity,
        "voiceModelVersion": model_version(vendor),
        "env": {
            k: os.environ.get(k, "UNSET")
            for k in ("PACEON_VOICE_MODEL_VERSION", "PACEON_MELO_VERSION", "COSYVOICE_MODEL_DIR")
        },
        "python": sys.version.split()[0],
        "platform": f"{platform.system()} {platform.release()} {platform.machine()}",
        "ffmpeg": ffver,
        "packages": pkgs,
        "audioSpec": SPEC,
        "builtAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
    }


def cache_key(vendor: str, voice_identity: str, row: dict) -> str:
    """벤더·모델·문장·스크립트 버전이 모두 같을 때만 캐시가 재사용된다."""
    blob = "|".join([
        vendor, voice_identity, model_version(vendor),
        row["scriptVersion"], row["scriptId"], row["text"],
    ]).encode("utf-8")
    return hashlib.sha256(blob).hexdigest()[:12]


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


# ----------------------------------------------------------------- normalize

def normalize(raw: Path, norm: Path, out_opus: Path) -> dict[str, float]:
    """2패스 정규화.

    반드시 2패스여야 한다. trim(areverse)과 loudnorm을 한 필터 체인에 넣으면
    2초를 넘는 입력에서 ffmpeg이 데드락에 빠진다. 합치지 말 것.

    패스 1  무음 trim + 규격 통일(24kHz/mono). 발화 자체는 자르지 않는다(설계서 §14).
    패스 2  loudnorm 측정 -> 선형 적용 + Opus 인코딩.
    """
    sil = f"silenceremove=start_periods=1:start_duration=0:start_threshold=-50dB:detection=peak"

    # --- 패스 1: trim -> 24kHz mono PCM
    norm.parent.mkdir(parents=True, exist_ok=True)
    run_ff([
        ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
        "-i", str(raw),
        "-af", f"{sil},areverse,{sil},areverse,adelay=60:all=1,apad=pad_dur=0.06",
        "-ar", str(SPEC["sampleRate"]), "-ac", str(SPEC["channels"]),
        "-c:a", "pcm_s16le", str(norm),
    ])

    # --- 패스 2: loudnorm (측정 -> 선형 적용) + Opus
    m = measure_loudness(norm)
    # offset은 측정 패스가 돌려준 target_offset을 그대로 넘겨야 한다. 빼먹으면
    # 0으로 간주되어 클립에 따라 목표 라우드니스를 1~2 LU 벗어난다.
    ln = (
        f"loudnorm=I={SPEC['loudnessI']}:TP={SPEC['truePeak']}:LRA={SPEC['lra']}"
        f":measured_I={m['input_i']}:measured_LRA={m['input_lra']}"
        f":measured_TP={m['input_tp']}:measured_thresh={m['input_thresh']}"
        f":offset={m['target_offset']}:linear=true"
    )
    out_opus.parent.mkdir(parents=True, exist_ok=True)
    run_ff([
        ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
        "-i", str(norm), "-af", ln,
        "-ar", str(SPEC["sampleRate"]), "-ac", str(SPEC["channels"]),
        "-c:a", SPEC["codec"], "-b:a", SPEC["bitrate"], "-vbr", "on",
        "-application", "audio", str(out_opus),
    ])
    return m


# ---------------------------------------------------------------------- build

def load_rows(persona: str) -> list[dict]:
    if not SCRIPT_BANK.exists():
        raise SystemExit(f"{SCRIPT_BANK.name}이 없습니다. gen_script_bank.py를 먼저 실행하세요.")
    with SCRIPT_BANK.open(encoding="utf-8", newline="") as f:
        rows = [r for r in csv.DictReader(f) if r["persona"] == persona]
    if not rows:
        raise SystemExit(f"script_bank.csv에 persona={persona} 행이 없습니다.")
    return rows


def build(vendor: str, persona: str) -> int:
    voice = VOICE_IDENTITY[persona]
    synth = VENDORS[vendor]
    rows = load_rows(persona)

    pkg = PKG_ROOT / voice
    clips = pkg / "clips"
    clips.mkdir(parents=True, exist_ok=True)

    print(f"vendor={vendor}  persona={persona}  voiceIdentity={voice}")
    print(f"모델버전={model_version(vendor)}  대상={len(rows)}클립\n")

    reused = fresh = encoded = 0
    assets, warnings = [], []

    for row in rows:
        key = cache_key(vendor, voice, row)
        raw = RAW_DIR / f"{row['scriptId']}__{key}.wav"
        norm = NORM_DIR / f"{row['scriptId']}__{key}.wav"
        opus = clips / f"{row['scriptId']}.opus"

        if raw.exists() and raw.stat().st_size > 0:
            reused += 1
            mark = "재사용"
        else:
            raw.parent.mkdir(parents=True, exist_ok=True)
            synth(row["text"], voice, raw)
            if not raw.exists() or raw.stat().st_size == 0:
                raise SystemExit(f"{row['scriptId']}: 합성 결과가 비어 있습니다.")
            fresh += 1
            mark = "신규"

        # 인코딩 캐시. Ogg 페이지 serial number가 인코딩마다 랜덤이라, 같은 오디오를
        # 재인코딩하면 페이로드는 동일한데 파일 해시가 바뀐다. ffmpeg의 -serial_offset은
        # 랜덤 base에 더하는 오프셋이라 고정할 수 없다. Android가 asset checksum으로
        # 무결성을 검사하므로(설계서 §4.5, §23.1) 클립 바이트는 한 번만 만들고 재사용한다.
        side = BUILT_DIR / f"{row['scriptId']}.json"
        stale = True
        if side.exists() and opus.exists():
            try:
                rec = json.loads(side.read_text(encoding="utf-8"))
                stale = not (rec.get("cacheKey") == key and rec.get("sha256") == sha256_file(opus))
            except (OSError, json.JSONDecodeError):
                stale = True
        if stale:
            normalize(raw, norm, opus)
            encoded += 1

        # QC는 캐시 여부와 무관하게 실제 파일을 매번 측정한다.
        dur = probe_duration(opus)
        loud = measure_loudness(opus)
        pk = peak_dbfs(opus)

        # --- QC
        issues = []
        if dur < QC["minDurationSec"]:
            issues.append(f"길이 미달 {dur:.2f}s < {QC['minDurationSec']}s (합성 실패 의심)")
        if dur > QC["maxDurationSec"]:
            issues.append(f"길이 초과 {dur:.2f}s > {QC['maxDurationSec']}s (문장 {row['charCount']}자)")
        di = loud["input_i"] - SPEC["loudnessI"]
        if abs(di) > QC["loudnessTolLU"]:
            issues.append(f"라우드니스 {loud['input_i']:.2f} LUFS (목표 {SPEC['loudnessI']}, 편차 {di:+.2f} LU)")
        if loud["input_tp"] > SPEC["truePeak"] + QC["truePeakTolDB"]:
            issues.append(f"트루피크 {loud['input_tp']:.2f} dBTP > {SPEC['truePeak']}")
        if pk < -QC["minSilenceHeadroomDB"]:
            issues.append(f"무음 의심 max_volume={pk:.1f} dB")

        if issues:
            warnings.append((row["scriptId"], issues))
        flag = "  ⚠" if issues else ""
        print(f"  [{mark}] {row['scriptId']:34s} {dur:4.2f}s  "
              f"{loud['input_i']:7.2f} LUFS  {loud['input_tp']:6.2f} dBTP{flag}")

        digest = sha256_file(opus)
        BUILT_DIR.mkdir(parents=True, exist_ok=True)
        side.write_text(json.dumps({
            "scriptId": row["scriptId"], "cacheKey": key, "sha256": digest,
            "durationSec": round(dur, 3), "loudnessLufs": round(loud["input_i"], 2),
        }, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

        assets.append({
            "scriptId": row["scriptId"],
            "eventType": row["eventType"],
            "triggerType": row["triggerType"],
            "variantId": row["variantId"],
            "priority": row["priority"],
            "mandatory": row["mandatory"] == "true",
            "file": f"clips/{opus.name}",
            "text": row["text"],
            "durationSec": round(dur, 3),
            "loudnessLufs": round(loud["input_i"], 2),
            "truePeakDbtp": round(loud["input_tp"], 2),
            "bytes": opus.stat().st_size,
            "sha256": digest,
            "cacheKey": key,
        })

    # --- manifest (설계서 §7.1, §23.1)
    by_event: dict[str, list[str]] = {}
    for a in assets:
        by_event.setdefault(a["eventType"], []).append(a["scriptId"])

    manifest = {
        "packageVersion": PACKAGE_VERSION,
        "voiceIdentity": voice,
        "persona": persona,
        "voiceModelVersion": model_version(vendor),
        "scriptVersion": rows[0]["scriptVersion"],
        "speechPolicy": "FULL_UTTERANCE",
        "audioSpec": SPEC,
        "qcThresholds": QC,
        "assetCount": len(assets),
        "voiceProvenance": voice_fingerprint(vendor, voice),
        "mandatoryEventClips": {e: v for e, v in sorted(by_event.items())
                                if any(a["mandatory"] for a in assets if a["eventType"] == e)},
        "variantClips": {e: v for e, v in sorted(by_event.items())},
        "assetManifest": assets,
    }
    manifest["checksum"] = hashlib.sha256(
        json.dumps([a["sha256"] for a in assets], sort_keys=True).encode()
    ).hexdigest()

    (pkg / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )

    print(f"\n캐시재사용={reused}  신규합성={fresh}  재인코딩={encoded}  클립={len(assets)}")
    print(f"manifest: {(pkg / 'manifest.json').relative_to(HERE)}  checksum={manifest['checksum'][:16]}")

    if warnings:
        print(f"\n[QC 경고] {len(warnings)}건")
        for sid, issues in warnings:
            for it in issues:
                print(f"  {sid}: {it}")
        print("\n임계값을 낮추지 말고 원인을 고칠 것.")
        return 1

    print("\n[QC 통과]")
    return 0


def main() -> int:
    ap = argparse.ArgumentParser(description="PaceOn Default Voice Package 빌더")
    ap.add_argument("--vendor", required=True, choices=sorted(VENDORS))
    ap.add_argument("--persona", required=True, choices=sorted(VOICE_IDENTITY))
    args = ap.parse_args()
    return build(args.vendor, args.persona)


if __name__ == "__main__":
    sys.exit(main())

"""Qwen3-TTS 모델 로딩.

안전 조치:
  - revision을 커밋 SHA로 고정해 내려받는다.
  - 로드 전에 sha256을 검증한다. 불일치 시 중단한다.
  - 저장소에 실행 코드(.py 등)나 pickle 가중치가 섞이면 중단한다.
  - trust_remote_code는 넘기지 않는다. qwen_tts가 로컬 클래스를 register한다.
  - HF 캐시를 이 디렉터리 안으로 격리한다.

단계마다 모델 하나만 올린다. VoiceDesign과 Base를 동시에 로드하면
6 GB VRAM에 들어가지 않는다.
"""
from __future__ import annotations

import hashlib
import os
import time
from pathlib import Path
from typing import Any

from .config import Config

# 프로세스당 1회 로드. 후보마다 로드하면 n배 느려진다.
_MODEL: dict[str, Any] = {}

_PICKLE_EXT = (".bin", ".pth", ".pt", ".ckpt", ".pkl", ".pickle")
_CODE_EXT = (".py", ".pyc", ".so", ".dll", ".sh", ".bat")


def _sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""):
            h.update(c)
    return h.hexdigest()


def isolate_hf_cache(cfg: Config) -> str:
    """HF 캐시를 이 파이프라인 안으로 격리한다. qwen_tts import 전에 호출해야 한다."""
    home = cfg.path("hf_home")
    home.mkdir(parents=True, exist_ok=True)
    os.environ["HF_HOME"] = str(home)
    # setdefault로 두면 환경에 남은 값이 이겨서 격리가 깨진다. 명시적으로 덮어쓴다.
    os.environ["HF_HUB_CACHE"] = str(home / "hub")
    return str(home)


def model_version(cfg: Config, kind: str) -> str:
    """재현 조건. 산출물 메타데이터에 기록된다."""
    explicit = os.environ.get("PACEON_QWEN_MODEL_VERSION")
    if explicit:
        return explicit
    spec = cfg.models["models"][kind]
    return f"{spec['repo']}@{spec['revision']}"


def fetch(cfg: Config, kind: str) -> Path:
    """고정 revision으로 받고 로드 전에 무결성을 검증한다.

    from_pretrained에 repo id를 넘기면 revision 고정이 불완전하다
    (qwen_tts는 AutoProcessor 호출에 kwargs를 전달하지 않는다). 그래서
    여기서 명시적으로 내려받아 검증한 뒤 로컬 경로를 넘긴다.
    """
    isolate_hf_cache(cfg)
    # 대용량 파일(3.8 GB)에서 원격이 연결을 끊는 경우가 있다(WinError 10054).
    # 병렬 스트림을 줄이고 타임아웃을 늘린다. 부분 다운로드는 재개된다.
    os.environ.setdefault("HF_HUB_DOWNLOAD_TIMEOUT", "60")
    os.environ.setdefault("HF_HUB_DISABLE_SYMLINKS_WARNING", "1")

    from huggingface_hub import snapshot_download

    spec = cfg.models["models"][kind]
    sec = cfg.models.get("security", {})
    dl = cfg.models.get("download", {})
    repo, rev = spec["repo"], spec["revision"]
    attempts = int(dl.get("max_attempts", 6))
    workers = int(dl.get("max_workers", 1))

    print(f"  스냅샷 확인: {repo}")
    print(f"    revision={rev}")
    local = None
    for attempt in range(1, attempts + 1):
        try:
            local = Path(snapshot_download(
                repo_id=repo, revision=rev, max_workers=workers,
            ))
            break
        except Exception as e:
            if attempt == attempts:
                raise SystemExit(
                    f"{repo}@{rev[:12]} 다운로드 실패 ({attempts}회 시도)\n"
                    f"  마지막 오류: {type(e).__name__}: {str(e)[:200]}\n"
                    f"  부분 다운로드는 캐시에 남아 있으니 다시 실행하면 이어받습니다."
                )
            wait = min(30, 3 * attempt)
            print(f"    재시도 {attempt}/{attempts - 1} ({type(e).__name__}) — {wait}초 후 이어받기")
            time.sleep(wait)
    assert local is not None

    files = [p for p in local.rglob("*") if p.is_file()]
    rel = {str(p.relative_to(local)).replace("\\", "/"): p for p in files}

    if sec.get("forbid_remote_code", True):
        code = sorted(n for n in rel if n.lower().endswith(_CODE_EXT))
        if code:
            raise SystemExit(
                f"{repo}@{rev[:12]} 에 실행 코드가 있습니다: {code}\n"
                f"  이 저장소는 코드가 없어야 정상입니다. 검토 없이 로드하지 않습니다.")

    if sec.get("require_safetensors", True):
        pick = sorted(n for n in rel if n.lower().endswith(_PICKLE_EXT))
        if pick:
            raise SystemExit(
                f"{repo}@{rev[:12]} 에 pickle 계열 가중치가 있습니다: {pick}\n"
                f"  safetensors만 허용하는 정책입니다.")

    expect: dict[str, str] = spec.get("expect_sha256") or {}
    if not expect:
        print("    ! expect_sha256이 비어 있어 무결성 검증을 건너뜁니다.")
    for name, want in expect.items():
        p = rel.get(name)
        if p is None:
            raise SystemExit(f"{repo}@{rev[:12]}: 검증 대상 파일이 없습니다 -> {name}")
        got = _sha256(p)
        if got != want:
            raise SystemExit(
                f"{repo}@{rev[:12]} 무결성 검증 실패: {name}\n"
                f"  기대: {want}\n  실제: {got}\n"
                f"  받은 가중치가 config와 다릅니다. 로드를 중단합니다.")
        print(f"    sha256 OK  {name}")

    return local


def resolve_runtime(cfg: Config) -> tuple[str, Any, str]:
    import torch

    rt = cfg.models.get("runtime", {})
    device = os.environ.get("PACEON_QWEN_DEVICE") or rt.get("device", "auto")
    if device == "auto":
        device = "cuda:0" if torch.cuda.is_available() else "cpu"

    name = rt.get("dtype", "bfloat16")
    if device == "cpu":
        # CPU에서 bf16/fp16은 느리거나 미지원 연산이 있다.
        dtype = torch.float32
    else:
        dtype = {"bfloat16": torch.bfloat16, "float16": torch.float16,
                 "float32": torch.float32}[name]
    return device, dtype, rt.get("attn_implementation", "sdpa")


def load(cfg: Config, kind: str):
    """kind: "voice_design" | "base" """
    if kind not in ("voice_design", "base"):
        raise SystemExit(f"알 수 없는 모델 종류: {kind}")
    if kind in _MODEL:
        return _MODEL[kind]

    # 다른 모델이 올라와 있으면 내린다. 동시 로드는 VRAM에 들어가지 않는다.
    for other in list(_MODEL):
        if other != kind:
            release(other)

    local = fetch(cfg, kind)

    from qwen_tts import Qwen3TTSModel

    device, dtype, attn = resolve_runtime(cfg)
    print(f"  모델 로드: {kind}  device={device} dtype={dtype} attn={attn}")
    model = Qwen3TTSModel.from_pretrained(
        str(local), device_map=device, dtype=dtype, attn_implementation=attn,
    )
    _MODEL[kind] = model
    return model


def release(kind: str) -> None:
    import gc

    if _MODEL.pop(kind, None) is None:
        return
    gc.collect()
    try:
        import torch
        if torch.cuda.is_available():
            torch.cuda.empty_cache()
    except Exception:
        pass

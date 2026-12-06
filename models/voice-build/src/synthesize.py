#!/usr/bin/env python3
"""Phase 3 — 확정된 음색으로 문장을 마스터 WAV로 합성한다.

  python -m src.synthesize --voice voice_06 --text "지금 목표 범위보다 빨라."
  python -m src.synthesize --voice voice_06 --texts-file lines.txt
  python -m src.synthesize --voice voice_06 --probe          # 판정 대사 3개 재합성

음색은 design 단계에서 굳혀 둔 speaker embedding으로 고정한다.
VoiceDesign 프롬프트는 사용하지 않는다. 한 문장 = 한 클립이며 조각을 이어붙이지 않는다.

속도 제어에 대해:
  generate_voice_clone에는 speed/length_scale 파라미터가 없고 instruct도 받지 않는다.
  말속도는 레퍼런스 클립(ICL의 ref_code)이 결정한다. 사후 조정이 필요하면
  audio_policy.yaml의 tempo 설정을 쓴다(음색 단위 고정 배율만 허용).
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

from . import audio, model
from .config import Config, load
from .power import keep_awake, release_awake

VOICE_META = "voice.json"
EMBEDDING_FILE = "speaker_embedding.npy"
REF_CODE_FILE = "ref_code.npy"


def _slug(text: str, n: int = 28) -> str:
    s = re.sub(r"[^0-9A-Za-z가-힣]+", "_", text).strip("_")
    return s[:n] or "clip"


def load_voice(cfg: Config, voice_id: str):
    """굳혀 둔 음색을 VoiceClonePromptItem으로 복원한다."""
    import numpy as np
    import torch

    from qwen_tts.inference.qwen3_tts_model import VoiceClonePromptItem

    d = cfg.path("voices") / voice_id
    meta_path = d / VOICE_META
    if not meta_path.exists():
        raise SystemExit(
            f"{voice_id}: 확정된 음색이 없습니다 ({meta_path}).\n"
            f"  먼저 design -> confirm 을 실행하세요.")
    meta = json.loads(meta_path.read_text(encoding="utf-8"))

    emb_path = d / EMBEDDING_FILE
    # .npy 는 pickle이 아니다. allow_pickle=False 로 못 박아 둔다.
    emb = np.load(emb_path, allow_pickle=False)

    # 저장 당시 기록한 sha256과 대조한다. 자산이 바뀌면 음색이 달라진다.
    got = hashlib.sha256(emb_path.read_bytes()).hexdigest()
    want = meta["embedding"].get("sha256")
    if want and got != want:
        raise SystemExit(
            f"{voice_id}: embedding 무결성 검증 실패\n"
            f"  기대: {want}\n  실제: {got}\n"
            f"  voice.json과 speaker_embedding.npy가 어긋났습니다.")

    ref_code = None
    icl = bool(meta["reference"].get("iclMode"))
    if icl and (d / REF_CODE_FILE).exists():
        ref_code = torch.from_numpy(np.load(d / REF_CODE_FILE, allow_pickle=False))

    item = VoiceClonePromptItem(
        ref_code=ref_code,
        ref_spk_embedding=torch.from_numpy(emb),
        x_vector_only_mode=bool(meta["reference"].get("xVectorOnlyMode", False)),
        icl_mode=icl,
        ref_text=meta["reference"].get("text") if icl else None,
    )
    return item, meta


def apply_tempo(src: Path, dst: Path, cfg: Config, factor: float) -> None:
    """말속도 사후 조정. 피치는 바뀌지 않는다(시간축만 신축).

    음색 단위로 고정 배율 하나만 쓴다. 문장마다 다른 배율을 쓰면 클립 간
    말투가 튀어 설계서 §27이 막으려는 현상이 생긴다.
    """
    m = cfg.audio["master"]
    audio.run_ff([
        audio.ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
        "-i", str(src), "-af", f"atempo={factor}",
        "-ar", str(cfg.sample_rate), "-ac", str(cfg.channels),
        "-c:a", m["codec"], str(dst),
    ], timeout=cfg.ff_timeout)


def run(cfg: Config, voice_id: str, items: list[tuple[str, str]], tag: str,
        out_dir: Path | None = None, resume: bool = False,
        trim_profiles: dict[str, str] | None = None) -> int:
    """items: [(clipId, text)]

    trim_profiles: clipId -> trim 프로파일 이름. "fragment" 를 주면 문장 끝이
    아니라 이음매로 보고 짧은 꼬리 여백을 쓴다. 나머지는 기본값이다.
    """
    import soundfile as sf
    import torch

    prompt_item, vmeta = load_voice(cfg, voice_id)

    tempo_cfg = cfg.audio.get("tempo", {})
    factor = float(tempo_cfg.get("factor", 1.0))
    tempo_on = abs(factor - 1.0) > 1e-6

    out_dir = out_dir or (cfg.path("masters") / voice_id / tag)
    out_dir.mkdir(parents=True, exist_ok=True)
    tmp_dir = cfg.path("cache") / "synth_tmp" / voice_id / tag
    raw_dir = cfg.path("cache") / "raw" / voice_id / tag

    base = model.load(cfg, "base")
    kw = dict(cfg.models["sampling"]["build"])
    salt = int(cfg.models["seed"]["build_salt"])
    lang = vmeta.get("language", "Korean")

    print(f"\nvoiceId={voice_id}  클립={len(items)}  tag={tag}")
    print(f"  음색: {EMBEDDING_FILE} sha256={vmeta['embedding']['sha256'][:16]}  "
          f"icl={prompt_item.icl_mode}")
    print(f"  레퍼런스: {vmeta['reference']['file']} ({vmeta['reference']['line']})")
    print("  (VoiceDesign 프롬프트는 사용하지 않습니다)")
    if tempo_on:
        print(f"  말속도 사후 조정: atempo={factor}")

    assets, warnings = [], []
    t0, made, skipped = time.time(), 0, 0
    for idx, (clip_id, text) in enumerate(items, 1):
        master = out_dir / f"{clip_id}.wav"

        # 이어하기: 이미 만든 파일은 다시 굽지 않는다. 메타데이터만 다시 잰다.
        if resume and master.exists() and master.stat().st_size > 0:
            skipped += 1
            dur = audio.probe_duration(master, timeout=cfg.ff_timeout)
            loud = audio.measure_loudness(master, cfg)
            issues = audio.qc_check(master, cfg, profile="production")
            if issues:
                warnings.append((clip_id, issues))
            assets.append({
                "clipId": clip_id, "text": text, "file": master.name,
                "durationSec": round(dur, 3),
                "loudnessLufs": round(loud["input_i"], 2),
                "truePeakDbtp": round(loud["input_tp"], 2),
                "bytes": master.stat().st_size,
                "sha256": hashlib.sha256(master.read_bytes()).hexdigest(),
                "qc": issues,
            })
            continue

        raw = raw_dir / f"{clip_id}.wav"
        raw.parent.mkdir(parents=True, exist_ok=True)

        # 문장에서 시드를 유도해 재합성 시에도 같은 결과가 나오게 한다.
        torch.manual_seed(int(hashlib.sha256(f"{salt}:{text}".encode()).hexdigest()[:8], 16))

        wavs, sr = base.generate_voice_clone(
            text=text, language=lang, voice_clone_prompt=[prompt_item], **kw,
        )
        if sr != cfg.sample_rate:
            raise SystemExit(
                f"모델 출력 {sr} Hz != audio_policy master.sample_rate {cfg.sample_rate} Hz.\n"
                f"  업샘플 금지 정책이므로 config를 실제 네이티브 값으로 맞추세요.")
        sf.write(str(raw), wavs[0], sr)

        src = raw
        if tempo_on:
            paced = tmp_dir / f"{clip_id}_tempo.wav"
            paced.parent.mkdir(parents=True, exist_ok=True)
            apply_tempo(raw, paced, cfg, factor)
            src = paced

        pad_tail = (cfg.audio["trim"]["fragment_pad_tail_ms"]
                    if (trim_profiles or {}).get(clip_id) == "fragment" else None)
        audio.normalize_master(src, tmp_dir / f"{clip_id}_n.wav", master, cfg,
                               pad_tail_ms=pad_tail)

        issues = audio.qc_check(master, cfg, profile="production")
        dur = audio.probe_duration(master, timeout=cfg.ff_timeout)
        loud = audio.measure_loudness(master, cfg)
        if issues:
            warnings.append((clip_id, issues))
        made += 1
        el = time.time() - t0
        eta = (el / made) * (len(items) - idx)
        print(f"  [{idx:>4}/{len(items)}] {clip_id:22s} {dur:5.2f}s "
              f"{loud['input_i']:7.2f} LUFS {loud['input_tp']:6.2f} dBTP  "
              f"경과 {el/60:5.1f}분 남음 ~{eta/60:5.1f}분{'  !' if issues else ''}",
              flush=True)

        assets.append({
            "clipId": clip_id, "text": text, "file": master.name,
            "durationSec": round(dur, 3),
            "loudnessLufs": round(loud["input_i"], 2),
            "truePeakDbtp": round(loud["input_tp"], 2),
            "bytes": master.stat().st_size,
            "sha256": hashlib.sha256(master.read_bytes()).hexdigest(),
            "qc": issues,
        })

    manifest = {
        "stage": "master",
        "voiceId": voice_id,
        "tag": tag,
        "speechPolicy": "FULL_UTTERANCE",
        "master": cfg.audio["master"],
        "loudness": cfg.audio["loudness"],
        "qcThresholds": cfg.qc,
        "tempoFactor": factor,
        "assetCount": len(assets),
        "voiceProvenance": {
            "designModel": vmeta["designModel"],
            "baseModel": vmeta["baseModel"],
            "promptLang": vmeta["promptLang"],
            "prompt": vmeta["prompt"],
            "sourceCandidate": vmeta["sourceCandidate"],
            "embeddingSha256": vmeta["embedding"]["sha256"],
            "referenceSha256": vmeta["reference"]["sha256"],
            "referenceLine": vmeta["reference"]["line"],
            "confirmedAt": vmeta["confirmedAt"],
            "sampling": kw,
            "synthesizedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        },
        # persona는 여기 적지 않는다. voiceId와 persona는 분리한다.
        "persona": None,
        "assets": assets,
    }
    (out_dir / "manifest.json").write_text(
        json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"\n마스터 {len(assets)}개 -> {out_dir}")
    if warnings:
        print(f"\n[QC 경고] {len(warnings)}건")
        for cid, issues in warnings:
            for it in issues:
                print(f"  {cid}: {it}")
        print("\nconfig의 임계값을 낮추지 말고 원인을 고칠 것.")
        return 1
    print("\n[QC 통과]")
    return 0


def _check_text(text: str) -> str:
    text = text.strip()
    if not text:
        raise SystemExit("빈 문장은 합성하지 않습니다.")
    # 동적 수치는 음성에 넣지 않는다. 수치는 앱 화면이 담당한다.
    if any(ch.isdigit() for ch in text):
        raise SystemExit(
            f"문장에 숫자가 있습니다: {text}\n"
            f"  스크립트 문장에 동적 수치를 넣지 않습니다. 수치는 앱 화면이 담당합니다.")
    return text


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.synthesize",
        description="Phase 3 — 확정된 음색으로 문장 합성. 빌드 타임 전용.")
    ap.add_argument("--voice", default=None,
                    help="확정된 voiceId. 생략하면 script_bank.yaml 의 meta.voice 를 쓴다")
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument("--text", nargs="+", help="합성할 문장 (여러 개 가능)")
    g.add_argument("--texts-file", help="한 줄에 한 문장인 UTF-8 텍스트 파일")
    g.add_argument("--probe", action="store_true",
                   help="script_bank.yaml의 판정 대사를 재합성")
    g.add_argument("--plan", action="store_true",
                   help="out/plan.json 전체를 out/package/wav 로 배치 합성 (이어하기)")
    ap.add_argument("--allow-sleep", action="store_true",
                    help="배치 중 시스템 절전을 허용 (기본은 절전 방지)")
    ap.add_argument("--tag", default=None, help="출력 하위 디렉터리 이름")
    args = ap.parse_args(argv)

    cfg = load()
    # huggingface_hub은 import 시점에 HF_HOME을 읽어 캐시 경로를 확정한다.
    # qwen_tts를 건드리는 어떤 import보다 먼저 격리해야 한다. 순서가 어긋나면
    # 전역 캐시(~/.cache/huggingface)로 4.5 GB를 다시 받는다.
    model.isolate_hf_cache(cfg)

    voice_id = args.voice or cfg.bank_voice
    if not voice_id:
        raise SystemExit(
            "--voice 를 지정하거나 script_bank.yaml 의 meta.voice 를 설정하세요.")
    if args.voice and cfg.bank_voice and args.voice != cfg.bank_voice:
        print(f"  ! script_bank.yaml meta.voice={cfg.bank_voice} 인데 "
              f"--voice {args.voice} 로 덮어씁니다.")

    if args.plan:
        plan_path = cfg.path("plan")
        if not plan_path.exists():
            raise SystemExit(f"plan 없음: {plan_path}\n  먼저 python -m src.plan 을 실행하세요.")
        plan = json.loads(plan_path.read_text(encoding="utf-8"))
        if plan.get("voiceId") and plan["voiceId"] != voice_id:
            raise SystemExit(
                f"plan.json 의 voiceId={plan['voiceId']} 와 합성 대상 {voice_id} 가 다릅니다.")
        items = [(c["id"], _check_text(c["text"])) for c in plan["clips"]]
        profiles = {c["id"]: c["trimProfile"]
                    for c in plan["clips"] if c.get("trimProfile")}
        out_dir = cfg.path("package") / "wav"
        print(f"배치 합성  클립 {len(items)}개  ->  {out_dir}")
        guard = None if args.allow_sleep else keep_awake()
        try:
            return run(cfg, voice_id, items, args.tag or "package",
                       out_dir=out_dir, resume=True, trim_profiles=profiles)
        finally:
            release_awake(guard)

    if args.probe:
        items = [(p.key, p.text) for p in cfg.probes]
        tag = args.tag or "probe"
    elif args.texts_file:
        p = Path(args.texts_file)
        if not p.exists():
            raise SystemExit(f"파일 없음: {p}")
        lines = [ln for ln in p.read_text(encoding="utf-8").splitlines() if ln.strip()]
        items = [(f"{i:03d}_{_slug(t)}", _check_text(t)) for i, t in enumerate(lines, 1)]
        tag = args.tag or p.stem
    else:
        items = [(f"{i:03d}_{_slug(t)}", _check_text(t))
                 for i, t in enumerate(args.text, 1)]
        tag = args.tag or "adhoc"

    if not items:
        raise SystemExit("합성할 문장이 없습니다.")
    return run(cfg, voice_id, items, tag)


if __name__ == "__main__":
    sys.exit(main())

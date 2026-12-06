#!/usr/bin/env python3
"""Phase 1 — 음색 5종을 탐색하고 확정해 재사용 가능한 형태로 저장한다.

  python -m src.design --voice voice_01 --lang ko
  python -m src.design --voice voice_01 --lang en
  python -m src.design --compare voice_01 voice_02
  python -m src.design --confirm voice_01 --candidate ko_007

왜 두 모델을 쓰는가:
  generate_voice_design()은 text/instruct/language만 받고 speaker embedding을
  입출력하지 않는다. 즉 VoiceDesign 모델만으로는 음색을 고정할 수 없고,
  클립마다 프롬프트로 재생성하면 음색이 흔들린다(CLAUDE.md 절대 규칙 위반).
  재사용 가능한 음색 고정체는 Base 모델의 create_voice_clone_prompt()가 주는
  ref_spk_embedding 이다. 그래서 후보 생성은 VoiceDesign, embedding 추출은 Base다.
"""
from __future__ import annotations

import argparse
import json
import shutil
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

from . import audio, model
from .power import keep_awake, release_awake
from .config import Config, Voice, load

EMBEDDING_FILE = "speaker_embedding.npy"
REF_CODE_FILE = "ref_code.npy"
REFERENCE_WAV = "reference.wav"
VOICE_META = "voice.json"


# ------------------------------------------------------------------ 진행률

class Progress:
    """후보 생성은 시간이 걸리므로 남은 시간을 보여준다."""

    def __init__(self, total: int, label: str):
        self.total, self.label, self.t0, self.done = total, label, time.time(), 0

    def step(self, note: str = "") -> None:
        self.done += 1
        el = time.time() - self.t0
        per = el / self.done
        eta = per * (self.total - self.done)
        bar_len = 24
        filled = int(bar_len * self.done / self.total)
        bar = "#" * filled + "-" * (bar_len - filled)
        print(f"  [{bar}] {self.done:>3}/{self.total}  "
              f"경과 {el/60:4.1f}분  남음 ~{eta/60:4.1f}분  {note}", flush=True)


# ------------------------------------------------------------- 후보 생성

def _cand_dir(cfg: Config, voice_id: str, lang: str) -> Path:
    return cfg.path("candidates") / voice_id / lang


def _cand_id(lang: str, k: int) -> str:
    return f"{lang}_{k:03d}"


def generate(cfg: Config, voice: Voice, lang: str) -> Path:
    import numpy as np
    import soundfile as sf
    import torch

    prompt = voice.prompt(lang)
    out_dir = _cand_dir(cfg, voice.voice_id, lang)
    out_dir.mkdir(parents=True, exist_ok=True)
    tmp_dir = cfg.path("cache") / "design_tmp" / voice.voice_id / lang

    sampling = dict(cfg.models["sampling"]["design"])
    seed_base = int(cfg.models["seed"]["design_base"])
    n = voice.n

    print(f"\n{voice.voice_id}  {voice.spec_summary}")
    print(f"  프롬프트({lang}): {prompt}")
    print(f"  후보 {n}개 × 대사 {len(cfg.probes)}개 = 합성 {n * len(cfg.probes)}회")
    if voice.compare_with:
        print(f"  ! {', '.join(voice.compare_with)} 와(과) 스펙이 유사합니다. "
              f"생성 후 --compare 로 나란히 들어보세요.")

    # --- 1단계: VoiceDesign 으로 후보 오디오 생성
    design = model.load(cfg, "voice_design")
    prog = Progress(n, "후보 생성")
    records: list[dict] = []

    for k in range(1, n + 1):
        cid = _cand_id(lang, k)
        seed = seed_base + k
        lines: dict[str, dict] = {}

        for probe in cfg.probes:
            torch.manual_seed(seed)
            wavs, sr = design.generate_voice_design(
                text=probe.text, instruct=prompt, language=voice.language, **sampling,
            )
            if sr != cfg.sample_rate:
                raise SystemExit(
                    f"모델 출력 {sr} Hz != audio_policy master.sample_rate "
                    f"{cfg.sample_rate} Hz.\n  업샘플 금지 정책이므로 config를 "
                    f"실제 네이티브 값으로 맞추세요.")

            raw = tmp_dir / f"{cid}_{probe.key}_raw.wav"
            raw.parent.mkdir(parents=True, exist_ok=True)
            sf.write(str(raw), wavs[0], sr)

            master = out_dir / f"{cid}_{probe.key}.wav"
            audio.normalize_master(raw, tmp_dir / f"{cid}_{probe.key}_n.wav", master, cfg)
            lines[probe.key] = {
                "event": probe.event,
                "text": probe.text,
                "file": master.name,
                "durationSec": round(audio.probe_duration(master, timeout=cfg.ff_timeout), 3),
                # 프로브는 배포물이 아니다. 배포용 길이 상한을 적용하지 않는다.
                "qc": audio.qc_check(master, cfg, profile="probe"),
            }

        records.append({"candidateId": cid, "seed": seed, "lines": lines})
        flags = sum(len(v["qc"]) for v in lines.values())
        prog.step(f"{cid}" + (f"  QC경고 {flags}건" if flags else ""))

    # --- 2단계: Base 로 speaker embedding 추출
    # VoiceDesign을 내리고 Base를 올린다. 동시 로드는 6 GB VRAM에 안 들어간다.
    print("\n  speaker embedding 추출 (Base 모델로 교체)")
    model.release("voice_design")
    base = model.load(cfg, "base")

    ref_key = voice.reference_line
    ref_probe = cfg.probe(ref_key)
    prog2 = Progress(n, "embedding")

    for rec in records:
        cid = rec["candidateId"]
        ref_wav = out_dir / f"{cid}_{ref_key}.wav"
        # ref_text를 주면 ICL 모드다. 공식 예시가 쓰는 방식이며 음색 재현도가 높다.
        items = base.create_voice_clone_prompt(ref_audio=str(ref_wav), ref_text=ref_probe.text)
        item = items[0]

        emb = item.ref_spk_embedding.detach().to("cpu").float().numpy()
        # .npy 로 저장한다. torch.save는 pickle이라 로드 시 임의 코드 실행 경로가 열린다.
        np.save(out_dir / f"{cid}.{EMBEDDING_FILE}", emb, allow_pickle=False)
        rec["embedding"] = {"file": f"{cid}.{EMBEDDING_FILE}",
                            "shape": list(emb.shape), "dtype": str(emb.dtype)}

        if item.ref_code is not None:
            code = item.ref_code.detach().to("cpu").numpy()
            np.save(out_dir / f"{cid}.{REF_CODE_FILE}", code, allow_pickle=False)
            rec["refCode"] = {"file": f"{cid}.{REF_CODE_FILE}", "shape": list(code.shape)}

        rec["reference"] = {"line": ref_key, "file": ref_wav.name, "text": ref_probe.text,
                            "iclMode": bool(item.icl_mode),
                            "xVectorOnlyMode": bool(item.x_vector_only_mode)}
        prog2.step(cid)

    # --- 후보별 메타 + 인덱스
    common = {
        "voiceId": voice.voice_id,
        "promptLang": lang,
        "prompt": prompt,
        "spec": voice.spec,
        "language": voice.language,
        "sampling": sampling,
        "designModel": model.model_version(cfg, "voice_design"),
        "baseModel": model.model_version(cfg, "base"),
        "audioPolicy": {"master": cfg.audio["master"], "loudness": cfg.audio["loudness"],
                        "trim": cfg.audio["trim"]},
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
    }
    for rec in records:
        (out_dir / f"{rec['candidateId']}.json").write_text(
            json.dumps({**common, **rec}, ensure_ascii=False, indent=2) + "\n",
            encoding="utf-8")
    (out_dir / "index.json").write_text(
        json.dumps({**common, "candidates": records}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8")

    warn = [(r["candidateId"], k, v["qc"]) for r in records
            for k, v in r["lines"].items() if v["qc"]]
    print(f"\n  후보 {n}개 -> {out_dir}")
    if warn:
        print(f"  QC 경고 {len(warn)}건 (후보 선택 시 참고):")
        for cid, key, issues in warn[:12]:
            print(f"    {cid} [{key}] {'; '.join(issues)}")
        if len(warn) > 12:
            print(f"    … 외 {len(warn) - 12}건")
    print(f"\n  다음: 들어보고 확정하세요")
    print(f"    python -m src.design --confirm {voice.voice_id} --candidate {_cand_id(lang, 1)}")
    return out_dir


# ------------------------------------------------------------- 나란히 듣기

def _resolve_for_compare(cfg: Config, voice_id: str, cand: str | None,
                         line: str) -> tuple[Path, str]:
    """확정된 음색이 있으면 그것을, 없으면 지정 후보를 쓴다."""
    confirmed = cfg.path("voices") / voice_id / REFERENCE_WAV
    if cand is None and confirmed.exists():
        return confirmed, f"{voice_id} (확정)"
    if cand is None:
        raise SystemExit(
            f"{voice_id}: 확정된 음색이 없습니다. --candidate 로 후보를 지정하세요.\n"
            f"  예: --compare {voice_id} … --candidate ko_007 …")
    lang = cand.split("_")[0]
    p = _cand_dir(cfg, voice_id, lang) / f"{cand}_{line}.wav"
    if not p.exists():
        avail = sorted({q.name.rsplit("_", 1)[0]
                        for q in _cand_dir(cfg, voice_id, lang).glob("*_*.wav")})
        raise SystemExit(
            f"{voice_id}: 후보 파일 없음 -> {p.name}\n"
            f"  사용 가능: {', '.join(avail) if avail else '(없음. 먼저 --voice 로 생성)'}")
    return p, f"{voice_id} {cand}"


def compare(cfg: Config, voice_ids: list[str], cands: list[str] | None, line: str) -> Path:
    """짧은 무음을 사이에 두고 하나의 wav로 이어붙인다.

    따로 들으면 달라 보이는데 붙이면 똑같은 경우가 많다. 이 비교가 필요하다.
    """
    for vid in voice_ids:
        cfg.voice(vid)

    wavs: list[Path] = []
    labels: list[str] = []

    if len(voice_ids) == 1 and not cands:
        # 한 음색의 후보 전부를 이어붙인다.
        vid = voice_ids[0]
        found = []
        for lang_dir in sorted((cfg.path("candidates") / vid).glob("*")):
            found += sorted(lang_dir.glob(f"*_{line}.wav"))
        if not found:
            raise SystemExit(f"{vid}: 후보가 없습니다. 먼저 --voice {vid} 로 생성하세요.")
        wavs = found
        labels = [p.stem for p in found]
    else:
        if cands and len(cands) != len(voice_ids):
            raise SystemExit(
                f"--candidate 개수({len(cands)})가 음색 개수({len(voice_ids)})와 다릅니다.\n"
                f"  음색 순서대로 하나씩 지정하세요.")
        for i, vid in enumerate(voice_ids):
            p, label = _resolve_for_compare(cfg, vid, cands[i] if cands else None, line)
            wavs.append(p)
            labels.append(label)

    out = cfg.path("candidates") / f"compare_{'_vs_'.join(voice_ids)}_{line}.wav"
    audio.concat_labeled(wavs, out, cfg)

    print(f"\n비교 파일: {out}")
    print(f"  대사: [{line}] {cfg.probe(line).text}")
    print(f"  순서 ({cfg.audio.get('compare', {}).get('gap_sec', 0.6)}초 무음 간격):")
    for i, name in enumerate(labels, 1):
        print(f"    {i:>2}. {name}")
    if len(voice_ids) > 1:
        print("\n  구분되지 않으면 해당 음색을 다른 시드로 재생성하세요.")
    return out


# ------------------------------------------------------------------- 확정

def confirm(cfg: Config, voice_id: str, candidate: str) -> Path:
    voice = cfg.voice(voice_id)
    lang = candidate.split("_")[0]
    cand_dir = _cand_dir(cfg, voice_id, lang)
    meta_path = cand_dir / f"{candidate}.json"
    if not meta_path.exists():
        avail = sorted(p.stem for p in cand_dir.glob("*_*.json") if p.stem != "index")
        raise SystemExit(
            f"후보 메타 없음: {meta_path}\n"
            f"  사용 가능: {', '.join(avail) if avail else '(없음)'}")

    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    out_dir = cfg.path("voices") / voice_id
    out_dir.mkdir(parents=True, exist_ok=True)

    # embedding + 레퍼런스 오디오 승격
    src_emb = cand_dir / meta["embedding"]["file"]
    if not src_emb.exists():
        raise SystemExit(f"embedding 파일 없음: {src_emb}")
    shutil.copy2(src_emb, out_dir / EMBEDDING_FILE)

    src_ref = cand_dir / meta["reference"]["file"]
    shutil.copy2(src_ref, out_dir / REFERENCE_WAV)

    if "refCode" in meta:
        src_code = cand_dir / meta["refCode"]["file"]
        if src_code.exists():
            shutil.copy2(src_code, out_dir / REF_CODE_FILE)

    # 청취 확인용으로 3개 대사 마스터도 함께 남긴다.
    for key, ln in meta["lines"].items():
        shutil.copy2(cand_dir / ln["file"], out_dir / f"sample_{key}.wav")

    def digest(p: Path) -> str:
        return model._sha256(p)

    record = {
        "voiceId": voice_id,
        "confirmedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "spec": voice.spec,
        # 프롬프트 전문과 언어. 이 디렉터리만으로 동일 음색을 재현할 수 있어야 한다.
        "prompt": meta["prompt"],
        "promptLang": meta["promptLang"],
        "sourceCandidate": candidate,
        "seed": meta["seed"],
        "sampling": meta["sampling"],
        "language": meta["language"],
        "designModel": meta["designModel"],
        "baseModel": meta["baseModel"],
        "audioPolicy": meta["audioPolicy"],
        "embedding": {
            **meta["embedding"], "file": EMBEDDING_FILE,
            "sha256": digest(out_dir / EMBEDDING_FILE),
        },
        "reference": {
            **meta["reference"], "file": REFERENCE_WAV,
            "sha256": digest(out_dir / REFERENCE_WAV),
        },
        "lines": meta["lines"],
        # persona는 여기 적지 않는다. voiceId와 persona는 분리한다.
        "persona": None,
    }
    if (out_dir / REF_CODE_FILE).exists():
        record["refCode"] = {**meta.get("refCode", {}), "file": REF_CODE_FILE,
                             "sha256": digest(out_dir / REF_CODE_FILE)}

    (out_dir / VOICE_META).write_text(
        json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"\n{voice_id} 확정: {candidate} ({lang} 프롬프트, seed={meta['seed']})")
    print(f"  프롬프트: {meta['prompt']}")
    for f in sorted(out_dir.iterdir()):
        print(f"    {f.name}")
    print(f"\n  -> {out_dir}")
    print("  이후 합성은 이 embedding만 사용합니다. VoiceDesign 프롬프트는 다시 쓰지 않습니다.")
    return out_dir


# --------------------------------------------------------------------- CLI

def status(cfg: Config) -> int:
    print(f"음색 {len(cfg.voices)}종  (voiceId와 persona는 분리해서 관리합니다)\n")
    for vid in sorted(cfg.voices):
        v = cfg.voice(vid)
        done = (cfg.path("voices") / vid / EMBEDDING_FILE).exists()
        print(f"  {vid}  [{'확정됨' if done else '미확정'}]  {v.spec_summary}")
        print(f"      후보 n={v.n}")
        print(f"      ko: {v.prompt_ko}")
        print(f"      en: {v.prompt_en}")
        for lang in ("ko", "en"):
            d = _cand_dir(cfg, vid, lang)
            cnt = len({p.name.rsplit('_', 1)[0] for p in d.glob("*_*.wav")}) if d.exists() else 0
            if cnt:
                print(f"      생성된 후보({lang}): {cnt}개")
        if v.compare_with:
            print(f"      ! {', '.join(v.compare_with)} 와 유사 — compare 필수")
        if v.fallback_axis:
            print(f"      대안 구분 축: {v.fallback_axis}")
        print()
    print("대사:")
    for p in cfg.probes:
        print(f"  {p.key:7s} [{p.event}] {p.text}")
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.design",
        description="Phase 1 — 음색 탐색·비교·확정. 빌드 타임 전용.")
    ap.add_argument("--voice", help="후보를 생성할 voiceId")
    ap.add_argument("--lang", choices=("ko", "en"), help="프롬프트 언어 (--voice와 함께)")
    ap.add_argument("--compare", nargs="+", metavar="VOICE",
                    help="나란히 들을 voiceId들. 하나만 주면 그 음색의 후보 전부")
    ap.add_argument("--confirm", metavar="VOICE", help="확정할 voiceId")
    ap.add_argument("--candidate", nargs="+", metavar="CID",
                    help="후보 id (예: ko_007). --confirm은 1개, --compare는 음색당 1개")
    ap.add_argument("--line", default=None,
                    help="비교에 쓸 대사 키 (기본: 해당 음색의 reference_line)")
    ap.add_argument("--status", action="store_true", help="설정과 진행 상태 표시")
    ap.add_argument("--allow-sleep", action="store_true",
                    help="후보 생성 중 시스템 절전을 허용 (기본은 절전 방지)")
    args = ap.parse_args(argv)

    cfg = load()
    # huggingface_hub은 import 시점에 HF_HOME을 읽는다. 어떤 import보다 먼저 격리한다.
    model.isolate_hf_cache(cfg)

    if args.status or not (args.voice or args.compare or args.confirm):
        return status(cfg)

    if args.voice:
        if not args.lang:
            raise SystemExit("--voice 에는 --lang ko|en 이 필요합니다.")
        # 후보 생성은 수십 분이 걸린다. 절전에 들어가면 그대로 멈춘다.
        guard = None if args.allow_sleep else keep_awake()
        try:
            generate(cfg, cfg.voice(args.voice), args.lang)
        finally:
            release_awake(guard)
        return 0

    if args.compare:
        line = args.line or cfg.voice(args.compare[0]).reference_line
        compare(cfg, args.compare, args.candidate, line)
        return 0

    if args.confirm:
        if not args.candidate or len(args.candidate) != 1:
            raise SystemExit("--confirm 에는 --candidate 를 하나만 지정하세요. 예: --candidate ko_007")
        confirm(cfg, args.confirm, args.candidate[0])
        return 0

    return 0


if __name__ == "__main__":
    sys.exit(main())

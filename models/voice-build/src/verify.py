#!/usr/bin/env python3
"""Phase 7 — 배포 자산 검증.

  python -m src.verify                 # 전량 검사 + 표본 embedding 재추출
  python -m src.verify --no-embedding   # 모델 로드 없이 파일 검사만

검사 항목
  1. manifest 의 모든 클립 파일 존재
  2. checksum 전량 대조
  3. 길이 유효성 (0 또는 비정상, manifest 값과 실측 일치)
  4. 오디오 규격 (샘플레이트·채널)
  5. 필수 클립 누락
  6. 음색 메타데이터 정합성 (manifest <-> out/voices/)
  7. 표본 클립에서 speaker embedding 재추출 -> 확정본과 코사인 비교

7번은 "전 클립이 voice_06 으로 생성됐는지"를 오디오에서 직접 확인하는 유일한 방법이다.
메타데이터만 맞춰 보는 것으로는 다른 음색이 섞였는지 알 수 없다.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import random
import subprocess
import sys
from pathlib import Path

from . import audio
from .config import Config, load


class Result:
    def __init__(self) -> None:
        self.checks: list[tuple[str, bool, str]] = []

    def add(self, name: str, ok: bool, detail: str = "") -> None:
        self.checks.append((name, ok, detail))
        print(f"  [{'통과' if ok else '실패'}] {name}" + (f"  {detail}" if detail else ""))

    @property
    def failed(self) -> int:
        return sum(1 for _, ok, _ in self.checks if not ok)


def _sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for c in iter(lambda: f.read(1 << 16), b""):
            h.update(c)
    return h.hexdigest()


def _probe_stream(p: Path, timeout: int) -> tuple[int, int]:
    out = subprocess.run(
        [audio.ff_bin("ffprobe"), "-v", "error", "-select_streams", "a:0",
         "-show_entries", "stream=sample_rate,channels",
         "-of", "default=nw=1:nk=1", str(p)],
        stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=timeout,
    )
    vals = out.stdout.split()
    return int(vals[0]), int(vals[1])


def check_files(cfg: Config, man: dict, r: Result) -> None:
    pkg = cfg.path("package")
    missing, bad_sum, bad_dur, bad_spec, zero = [], [], [], [], []
    sr_want, ch_want = int(man["audio"]["sample_rate"]), int(man["audio"]["channels"])

    for i, c in enumerate(man["clips"], 1):
        f = pkg / c["path"]
        if not f.exists() or f.stat().st_size == 0:
            missing.append(c["id"])
            continue
        if _sha256(f) != c["checksum"]["value"]:
            bad_sum.append(c["id"])

        dur = audio.probe_duration(f, timeout=cfg.ff_timeout)
        if dur <= 0:
            zero.append(c["id"])
        elif abs(dur * 1000 - c["durationMs"]) > 20:
            bad_dur.append(f"{c['id']}({dur*1000:.0f}ms vs {c['durationMs']}ms)")
        elif (not (cfg.qc["min_duration_sec"] <= dur <= cfg.qc["max_duration_sec"])
              and (cfg.qc.get("accepted") or {}).get(c["id"], {}).get("issue")
              != "max_duration_sec"):
            bad_dur.append(f"{c['id']}({dur:.2f}s 범위 밖)")

        sr, ch = _probe_stream(f, cfg.ff_timeout)
        if (sr, ch) != (sr_want, ch_want):
            bad_spec.append(f"{c['id']}({sr}Hz/{ch}ch)")

        if i % 200 == 0:
            print(f"      … {i}/{len(man['clips'])}", flush=True)

    n = len(man["clips"])
    r.add(f"파일 존재 ({n}개)", not missing,
          "" if not missing else f"누락 {len(missing)}: {missing[:5]}")
    r.add(f"checksum 대조 ({n}개)", not bad_sum,
          "" if not bad_sum else f"불일치 {len(bad_sum)}: {bad_sum[:5]}")
    r.add("길이 0 클립 없음", not zero, "" if not zero else f"{zero[:5]}")
    r.add("길이 manifest 일치 및 범위 내", not bad_dur,
          "" if not bad_dur else f"{len(bad_dur)}건: {bad_dur[:3]}")
    r.add(f"오디오 규격 {sr_want}Hz/{ch_want}ch", not bad_spec,
          "" if not bad_spec else f"{len(bad_spec)}건: {bad_spec[:3]}")


def check_required(cfg: Config, man: dict, r: Result) -> None:
    pkg = cfg.path("package")
    ids = {c["id"] for c in man["clips"]}
    req = man["requiredClipIds"]
    missing = [i for i in req if i not in ids]
    empty = [i for i in req
             if i in ids and not (pkg / next(c["path"] for c in man["clips"]
                                             if c["id"] == i)).exists()]
    # 고정 문장 전체가 필수여야 한다
    statics = {c["id"] for c in man["clips"] if c["kind"] == "static"}
    uncovered = sorted(statics - set(req))

    r.add(f"필수 클립 {len(req)}개 존재", not missing and not empty,
          "" if not (missing or empty) else f"누락 {missing + empty}")
    r.add("고정 문장 전체가 필수 목록에 포함", not uncovered,
          "" if not uncovered else f"빠짐: {uncovered}")


def check_voice_meta(cfg: Config, man: dict, r: Result) -> None:
    vdir = cfg.path("voices") / man["voiceId"]
    vfile = vdir / "voice.json"
    if not vfile.exists():
        r.add("음색 메타데이터 존재", False, f"{vfile} 없음")
        return
    v = json.loads(vfile.read_text(encoding="utf-8"))
    prov = man["provenance"]

    emb = vdir / "speaker_embedding.npy"
    emb_sha = _sha256(emb) if emb.exists() else None

    r.add("voiceId 일치", v["voiceId"] == man["voiceId"],
          f"{v['voiceId']} / {man['voiceId']}")
    r.add("embedding sha256 3자 일치 (manifest / voice.json / 실제 파일)",
          emb_sha is not None
          and prov["embeddingSha256"] == v["embedding"]["sha256"] == emb_sha,
          f"{(emb_sha or '없음')[:16]}")
    r.add("baseModel 일치", v["baseModel"] == man["voiceModelVersion"])
    r.add("seed / sourceCandidate 일치",
          v["seed"] == prov["seed"] and v["sourceCandidate"] == prov["sourceCandidate"],
          f"seed={v['seed']} cand={v['sourceCandidate']}")


def check_embedding(cfg: Config, man: dict, r: Result, sample_size: int | None) -> None:
    """표본 클립에서 embedding 을 재추출해 확정본과 비교한다."""
    import numpy as np

    from . import model

    vcfg = cfg.models["verify"]
    thr = float(vcfg["embedding_min_cosine"])
    n = sample_size if sample_size is not None else int(vcfg["sample_size"])
    ctrl_id = vcfg.get("control_voice")

    pkg = cfg.path("package")
    vdir = cfg.path("voices") / man["voiceId"]
    frozen = np.load(vdir / "speaker_embedding.npy", allow_pickle=False)

    by_id = {c["id"]: c for c in man["clips"]}
    picks = list(man["requiredClipIds"])
    rest = [c["id"] for c in man["clips"] if c["id"] not in set(picks)]
    rng = random.Random(20260907)          # 재실행 시 같은 표본을 검사하도록 고정
    picks += rng.sample(rest, min(n, len(rest)))

    print(f"      표본 {len(picks)}개 (필수 {len(man['requiredClipIds'])} + 무작위 {len(picks) - len(man['requiredClipIds'])})")
    base = model.load(cfg, "base")

    def cos(a, b):
        return float(np.dot(a, b) / (np.linalg.norm(a) * np.linalg.norm(b)))

    sims, below = [], []
    for cid in picks:
        c = by_id[cid]
        items = base.create_voice_clone_prompt(
            ref_audio=str(pkg / c["path"]), ref_text=c["text"])
        e = items[0].ref_spk_embedding.detach().to("cpu").float().numpy()
        s = cos(frozen, e)
        sims.append((cid, s, e))
        if s < thr:
            below.append(f"{cid}({s:.4f})")

    vals = [s for _, s, _ in sims]
    r.add(f"표본 embedding >= {thr} ({len(picks)}개)", not below,
          f"min={min(vals):.4f} max={max(vals):.4f} 평균={sum(vals)/len(vals):.4f}"
          + (f"  미달: {below[:5]}" if below else ""))

    # 대조군: 다른 음색과는 임계 아래여야 측정이 유효하다.
    if ctrl_id:
        cpath = cfg.path("voices") / ctrl_id / "speaker_embedding.npy"
        if cpath.exists():
            ctrl = np.load(cpath, allow_pickle=False)
            cvals = [cos(ctrl, e) for _, _, e in sims]
            gap = sum(vals) / len(vals) - sum(cvals) / len(cvals)
            r.add(f"대조군({ctrl_id}) 분리 확인",
                  max(cvals) < thr,
                  f"대조군 min={min(cvals):.4f} max={max(cvals):.4f} "
                  f"평균={sum(cvals)/len(cvals):.4f}  격차 {gap:+.4f}")
        else:
            print(f"      ! 대조군 {ctrl_id} 없음 — 분리 확인 생략")


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.verify", description="Phase 7 — 배포 자산 검증.")
    ap.add_argument("--no-embedding", action="store_true",
                    help="모델 로드 없이 파일 검사만 수행")
    ap.add_argument("--sample", type=int, default=None,
                    help="embedding 재추출 표본 수 (기본: config)")
    args = ap.parse_args(argv)

    cfg = load()
    man_path = cfg.path("package") / "manifest.json"
    if not man_path.exists():
        raise SystemExit(f"manifest 없음: {man_path}\n  먼저 python -m src.manifest 를 실행하세요.")
    man = json.loads(man_path.read_text(encoding="utf-8"))

    print(f"검증 대상  voiceId={man['voiceId']}  클립 {len(man['clips'])}개")
    print(f"  scriptVersion={man['scriptVersion']}  "
          f"voicePackVersion={man['voicePackVersion']}\n")

    r = Result()
    print("[1] 파일 / checksum / 길이 / 규격")
    check_files(cfg, man, r)
    print("\n[2] 필수 클립")
    check_required(cfg, man, r)
    print("\n[3] 음색 메타데이터")
    check_voice_meta(cfg, man, r)

    if args.no_embedding:
        print("\n[4] 표본 embedding 재추출 — 건너뜀 (--no-embedding)")
    else:
        print("\n[4] 표본 embedding 재추출")
        check_embedding(cfg, man, r, args.sample)

    print("\n" + "=" * 66)
    if r.failed:
        print(f"검증 실패 {r.failed} / {len(r.checks)}건")
        return 1
    print(f"검증 통과 {len(r.checks)} / {len(r.checks)}건")
    if man["voicePackVersion"] is None:
        print("\n! voicePackVersion 이 null 입니다. 청취 검수 완료 후 부여하세요.")
        print("  자동 검증은 오독과 음색 자연스러움을 판정하지 못합니다.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Phase 5 — 마스터 정규화와 라우드니스 리포트.

  python -m src.normalize            # 캐시된 벤더 원본에서 전량 재정규화 + 리포트
  python -m src.normalize --report   # 재정규화 없이 현재 파일 상태만 리포트

정책은 config/audio_policy.yaml 이 원본이다. 24kHz mono, -16 LUFS,
True Peak -1.5 dBTP, 앞뒤 무음 트림(발화 자체는 자르지 않음).

재합성은 하지 않는다. .cache/raw/ 의 벤더 원본에서 정규화만 다시 수행하므로
음색과 발화 내용이 바뀌지 않는다.
"""
from __future__ import annotations

import argparse
import json
import sys
import time
from pathlib import Path

from . import audio
from .config import Config, load
from .power import keep_awake, release_awake

REPORT_NAME = "normalize_report.json"


def _load_plan(cfg: Config) -> list[dict]:
    p = cfg.path("plan")
    if not p.exists():
        raise SystemExit(f"plan 없음: {p}\n  먼저 python -m src.plan 을 실행하세요.")
    return json.loads(p.read_text(encoding="utf-8"))["clips"]


def measure(path: Path, cfg: Config) -> dict:
    loud = audio.measure_loudness(path, cfg)
    return {
        "durationSec": round(audio.probe_duration(path, timeout=cfg.ff_timeout), 3),
        "loudnessLufs": round(loud["input_i"], 2),
        "truePeakDbtp": round(loud["input_tp"], 2),
        "qc": audio.qc_check(path, cfg, profile="production"),
    }


def run(cfg: Config, voice_id: str, renormalize: bool) -> int:
    clips = _load_plan(cfg)
    wav_dir = cfg.path("package") / "wav"
    raw_dir = cfg.path("cache") / "raw" / voice_id / "package"
    tmp_dir = cfg.path("cache") / "norm_tmp" / voice_id

    ld, q = cfg.audio["loudness"], cfg.qc
    target = float(ld["integrated_lufs"])
    lim = cfg.audio.get("limiter", {})

    print(f"대상 {len(clips)}개  ->  {wav_dir}")
    print(f"  목표 {target} LUFS / TP {ld['true_peak_dbtp']} dBTP  "
          f"({cfg.sample_rate}Hz mono)")
    if lim.get("enabled"):
        print(f"  리미터 활성  헤드룸 {lim['true_peak_headroom_db']} dB  "
              f"최대 {lim['max_passes']}패스")
    print(f"  모드: {'재정규화 (벤더 원본에서)' if renormalize else '리포트만'}\n")

    rows: list[dict] = []
    t0 = time.time()
    for i, c in enumerate(clips, 1):
        cid = c["id"]
        dst = wav_dir / f"{cid}.wav"

        if renormalize:
            src = raw_dir / f"{cid}.wav"
            if not src.exists():
                raise SystemExit(
                    f"{cid}: 벤더 원본이 없습니다 ({src}).\n"
                    f"  재정규화는 .cache/raw/ 를 필요로 합니다. 배치를 먼저 실행하세요.")
            # 문장 중간에서 끊기는 조각은 꼬리 여백이 다르다. 여기서 이 분기를
            # 빠뜨리면 재정규화 때 조각 이음매가 조용히 기본값으로 되돌아간다.
            pad_tail = (cfg.audio["trim"]["fragment_pad_tail_ms"]
                        if c.get("trimProfile") == "fragment" else None)
            audio.normalize_master(src, tmp_dir / f"{cid}.wav", dst, cfg,
                                   pad_tail_ms=pad_tail)
        elif not dst.exists():
            raise SystemExit(f"{cid}: 파일이 없습니다 ({dst}).")

        m = measure(dst, cfg)
        rows.append({"id": cid, "text": c["text"], "kind": c["kind"], **m})

        if i % 100 == 0 or i == len(clips):
            el = time.time() - t0
            eta = (el / i) * (len(clips) - i)
            print(f"  [{i:>4}/{len(clips)}]  경과 {el/60:5.1f}분  남음 ~{eta/60:5.1f}분",
                  flush=True)

    # ---- 리포트
    lus = [r["loudnessLufs"] for r in rows]
    tps = [r["truePeakDbtp"] for r in rows]
    durs = [r["durationSec"] for r in rows]
    tol = float(q["loudness_tol_lu"])
    tp_max = float(ld["true_peak_dbtp"]) + float(q["true_peak_tol_db"])

    over_loud = [r for r in rows if abs(r["loudnessLufs"] - target) > tol]
    over_tp = [r for r in rows if r["truePeakDbtp"] > tp_max]
    # 사람이 듣고 통과시킨 클립은 해당 항목만 뺀다. audio.qc_check / verify 와
    # 같은 config 를 읽으므로 세 경로의 판정이 어긋나지 않는다.
    accepted = q.get("accepted") or {}
    bad_dur = [r for r in rows
               if not (q["min_duration_sec"] <= r["durationSec"] <= q["max_duration_sec"])
               and accepted.get(r["id"], {}).get("issue") != "max_duration_sec"]

    mean = sum(lus) / len(lus)
    var = sum((x - mean) ** 2 for x in lus) / len(lus)

    print("\n" + "=" * 68)
    print("라우드니스 리포트")
    print("=" * 68)
    print(f"  클립 수        {len(rows)}")
    print(f"  범위           {min(lus):.2f} ~ {max(lus):.2f} LUFS")
    print(f"  편차폭         {max(lus) - min(lus):.2f} LU")
    print(f"  평균           {mean:.2f} LUFS  (목표 {target})")
    print(f"  표준편차       {var ** 0.5:.3f} LU")
    print(f"  트루피크       {min(tps):.2f} ~ {max(tps):.2f} dBTP  (상한 {tp_max})")
    print(f"  길이           {min(durs):.2f} ~ {max(durs):.2f}s")

    print(f"\n  ±{tol} LUFS 초과: {len(over_loud)}건")
    for r in sorted(over_loud, key=lambda x: abs(x["loudnessLufs"] - target), reverse=True)[:25]:
        print(f"    {r['id']:18s} {r['loudnessLufs']:7.2f} LUFS "
              f"({r['loudnessLufs'] - target:+.2f} LU)  {r['durationSec']:.2f}s")
    if len(over_loud) > 25:
        print(f"    … 외 {len(over_loud) - 25}건")

    print(f"\n  트루피크 초과: {len(over_tp)}건")
    for r in sorted(over_tp, key=lambda x: -x["truePeakDbtp"])[:25]:
        print(f"    {r['id']:18s} {r['truePeakDbtp']:6.2f} dBTP")
    if len(over_tp) > 25:
        print(f"    … 외 {len(over_tp) - 25}건")

    print(f"\n  길이 범위 밖: {len(bad_dur)}건")
    for r in bad_dur[:10]:
        print(f"    {r['id']:18s} {r['durationSec']:.2f}s")

    report = {
        "voiceId": voice_id,
        "clipCount": len(rows),
        "policy": {"master": cfg.audio["master"], "loudness": ld,
                   "trim": cfg.audio["trim"], "limiter": lim, "qc": q},
        "loudness": {
            "minLufs": min(lus), "maxLufs": max(lus),
            "spreadLu": round(max(lus) - min(lus), 3),
            "meanLufs": round(mean, 3), "stdevLu": round(var ** 0.5, 4),
        },
        "truePeak": {"minDbtp": min(tps), "maxDbtp": max(tps)},
        "duration": {"minSec": min(durs), "maxSec": max(durs)},
        "violations": {
            "loudness": [{"id": r["id"], "lufs": r["loudnessLufs"]} for r in over_loud],
            "truePeak": [{"id": r["id"], "dbtp": r["truePeakDbtp"]} for r in over_tp],
            "duration": [{"id": r["id"], "sec": r["durationSec"]} for r in bad_dur],
        },
        "clips": rows,
    }
    out = cfg.path("package") / REPORT_NAME
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"\n리포트 -> {out.relative_to(cfg.path('package').parent.parent)}")

    total = len(over_loud) + len(over_tp) + len(bad_dur)
    if total:
        print(f"\n위반 {total}건. config의 임계값을 낮추지 말고 원인을 고칠 것.")
        return 1
    print("\n[QC 통과] 전 클립이 정책을 만족합니다.")
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.normalize",
        description="Phase 5 — 마스터 정규화와 라우드니스 리포트.")
    ap.add_argument("--voice", default=None,
                    help="voiceId. 생략하면 script_bank.yaml 의 meta.voice")
    ap.add_argument("--report", action="store_true",
                    help="재정규화하지 않고 현재 파일 상태만 리포트")
    ap.add_argument("--allow-sleep", action="store_true",
                    help="실행 중 시스템 절전을 허용 (기본은 절전 방지)")
    args = ap.parse_args(argv)

    cfg = load()
    voice_id = args.voice or cfg.bank_voice
    if not voice_id:
        raise SystemExit("--voice 를 지정하거나 script_bank.yaml 의 meta.voice 를 설정하세요.")

    guard = None if args.allow_sleep else keep_awake()
    try:
        return run(cfg, voice_id, renormalize=not args.report)
    finally:
        release_awake(guard)


if __name__ == "__main__":
    sys.exit(main())

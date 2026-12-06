#!/usr/bin/env python3
"""Phase 8 — 마스터를 배포 포맷으로 인코딩한다.

  python -m src.encode                      # 기본 프로파일
  python -m src.encode --profile aac_64k
  python -m src.encode --profile all

마스터 생성과 분리된 단계다. 마스터(WAV 24kHz mono)는 그대로 두고 여기서만
배포본을 만든다. 라우드니스와 트림은 마스터에서 이미 끝났으므로 순수 포맷 변환이다.

앱이 무결성 검사에 쓰는 checksum 은 마스터가 아니라 **이 단계 산출물**의 것이다.
인코딩하면 바이트가 완전히 달라진다.

이어하기가 중요한 이유:
  Ogg 컨테이너의 페이지 serial number 가 인코딩마다 랜덤이다. 같은 오디오를
  재인코딩하면 페이로드는 동일한데 파일 해시가 바뀐다(-serial_offset 은 랜덤
  base 에 더하는 오프셋이라 고정 불가). 재빌드마다 971개 체크섬이 바뀌면
  앱이 전량 재다운로드하므로, 이미 만든 파일은 건너뛴다.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

from . import audio
from .config import Config, load


def _sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for c in iter(lambda: f.read(1 << 16), b""):
            h.update(c)
    return h.hexdigest()


def _default_profile(cfg: Config) -> str:
    profiles = cfg.audio["encode"]
    for name, p in profiles.items():
        if p.get("default"):
            return name
    return next(iter(profiles))


def encode_one(src: Path, dst: Path, prof: dict, cfg: Config) -> None:
    args = [
        audio.ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
        "-i", str(src),
        "-ar", str(cfg.sample_rate), "-ac", str(cfg.channels),
        "-c:a", prof["codec"],
    ]
    if prof.get("bitrate"):
        args += ["-b:a", prof["bitrate"]]
    if prof.get("vbr"):
        args += ["-vbr", str(prof["vbr"])]
    if prof.get("application"):
        args += ["-application", prof["application"]]
    args.append(str(dst))
    audio.run_ff(args, timeout=cfg.ff_timeout)


def run(cfg: Config, profile_name: str) -> int:
    profiles = cfg.audio["encode"]
    if profile_name not in profiles:
        raise SystemExit(
            f"프로파일 '{profile_name}' 없음. 사용 가능: {', '.join(sorted(profiles))}")
    prof = profiles[profile_name]
    ext = prof["extension"]

    pkg = cfg.path("package")
    man_path = pkg / "manifest.json"
    if not man_path.exists():
        raise SystemExit(
            f"마스터 manifest 없음: {man_path}\n  먼저 python -m src.manifest 를 실행하세요.")
    master = json.loads(man_path.read_text(encoding="utf-8"))

    if master.get("voicePackVersion") is None:
        print("  ! 마스터 manifest 의 voicePackVersion 이 null 입니다.")
        print("    미검수 자산으로 배포본을 만들고 있습니다.")

    out_dir = cfg.path("dist") / profile_name
    out_dir.mkdir(parents=True, exist_ok=True)

    print(f"프로파일 {profile_name}  {prof['codec']} {prof.get('bitrate', '')}")
    print(f"  마스터 {len(master['clips'])}개  ->  {out_dir}")

    assets, made, skipped = [], 0, 0
    t0 = time.time()
    for i, a in enumerate(master["clips"], 1):
        src = pkg / a["path"]
        if not src.exists():
            raise SystemExit(f"마스터 파일 없음: {src}")
        dst = out_dir / f"{a['id']}.{ext}"

        # 이미 만든 파일은 다시 인코딩하지 않는다(위 docstring 의 Ogg serial 이유).
        if dst.exists() and dst.stat().st_size > 0:
            skipped += 1
        else:
            encode_one(src, dst, prof, cfg)
            made += 1

        assets.append({
            "id": a["id"],
            "event": a["event"],
            "kind": a["kind"],
            "text": a["text"],
            "path": f"{profile_name}/{dst.name}",
            "durationMs": a["durationMs"],
            "bytes": dst.stat().st_size,
            "checksum": {"algo": "sha256", "value": _sha256(dst)},
            **{k: a[k] for k in ("meters", "km", "seconds") if k in a},
        })

        if i % 200 == 0 or i == len(master["clips"]):
            el = time.time() - t0
            print(f"  [{i:>4}/{len(master['clips'])}]  경과 {el:5.1f}초", flush=True)

    total = sum(a["bytes"] for a in assets)
    master_total = master["totalBytes"]

    # 배포 manifest. 앱은 이 파일의 checksum 으로 무결성을 검사한다.
    dist = {
        "schemaVersion": 1,
        "stage": "dist",
        "profile": profile_name,
        "encode": prof,
        "voicePackVersion": master["voicePackVersion"],
        "review": master["review"],
        "voiceId": master["voiceId"],
        "voiceModelVersion": master["voiceModelVersion"],
        "designModelVersion": master["designModelVersion"],
        "scriptVersion": master["scriptVersion"],
        "numberReading": master["numberReading"],
        "encodedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "audio": {**master["audio"], "codec": prof["codec"],
                  "bitrate": prof.get("bitrate"), "format": ext},
        "loudnessPolicy": master["loudnessPolicy"],
        "loudnessMeasured": master["loudnessMeasured"],
        "counts": master["counts"],
        "totalBytes": total,
        "totalDurationMs": master["totalDurationMs"],
        "playback": master["playback"],
        "requiredClipIds": master["requiredClipIds"],
        "idRules": master["idRules"],
        "clips": assets,
        "provenance": master["provenance"],
        "persona": master["persona"],
        "masterManifest": {
            "totalBytes": master_total,
            "note": ("마스터는 재인코딩 원본이며 앱에 배포하지 않는다. "
                     "합성은 확률적이라 재합성으로 동일한 마스터를 얻을 수 없다. "
                     "별도 백업 대상이다."),
        },
    }
    out = cfg.path("dist") / f"manifest_{profile_name}.json"
    out.write_text(json.dumps(dist, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"\n  신규 {made}  건너뜀 {skipped}")
    print(f"  배포본 {len(assets)}개  {total / 1e6:.2f} MB  "
          f"(마스터 {master_total / 1e6:.1f} MB 대비 {total / master_total * 100:.1f}%)")
    print(f"  manifest -> {out}")
    return 0


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.encode", description="Phase 8 — 배포 인코딩.")
    ap.add_argument("--profile", default=None,
                    help="프로파일 이름 또는 all. 생략하면 default: true 인 것")
    args = ap.parse_args(argv)

    cfg = load()
    names = (sorted(cfg.audio["encode"]) if args.profile == "all"
             else [args.profile or _default_profile(cfg)])

    rc = 0
    for i, name in enumerate(names):
        if i:
            print()
        rc |= run(cfg, name)
    return rc


if __name__ == "__main__":
    sys.exit(main())

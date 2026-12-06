#!/usr/bin/env python3
"""Phase 6 — 배포 manifest 생성.

  python -m src.manifest

앱이 읽는 계약 파일이다. 클립 무결성 검사(checksum), 필수 클립 확인,
SPLIT_COMPLETED 2클립 순차 재생 규칙을 담는다.

plan.json(전개 결과) + normalize_report.json(측정값) + voice.json(재현 정보)을
합치고, 파일 checksum은 실제 파일에서 다시 계산한다.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

from .config import Config, load

MANIFEST_NAME = "manifest.json"

# 필수 클립 = 고정 문장 전체. 하나라도 없으면 앱이 음성을 켜지 않는다.
# GOAL_REACHED 는 러닝당 한 번뿐이지만 목표 달성 순간을 놓치면 체감이 크므로 포함한다.
REQUIRED_KINDS = ("static",)

# 수치 클립 id 규칙. 앱이 값에서 clipId 를 직접 만들 수 있도록 패턴을 명시한다.
# 전수 lookup 테이블을 넣으면 manifest 가 두 배로 커지고 중복이 생긴다.
ID_RULES = [
    {
        "group": "distanceMeters", "event": "SPLIT_COMPLETED_DISTANCE",
        "pattern": "dist_m_{X}00", "variable": "X = 미터/100 (1~9)",
        "range": {"fromMeters": 100, "toMeters": 900, "stepMeters": 100},
    },
    {
        "group": "distanceKmWhole", "event": "SPLIT_COMPLETED_DISTANCE",
        "pattern": "dist_km_{N}_0", "variable": "N = 정수 km (1~42)",
        "range": {"fromKm": 1.0, "toKm": 42.0, "stepKm": 1.0},
    },
    {
        "group": "distanceKmDecimal", "event": "SPLIT_COMPLETED_DISTANCE",
        "pattern": "dist_km_{N}_{D}", "variable": "N = 정수부, D = 소수 한 자리 (1~9)",
        "range": {"fromKm": 1.1, "toKm": 42.2, "stepKm": 0.1},
        "note": "정수 km 는 distanceKmWhole 이 담당한다. D=0 은 이 그룹에 없다.",
    },
    {
        "group": "paceWhole", "event": "SPLIT_COMPLETED_PACE",
        "pattern": "pace_{M}_00", "variable": "M = 분 (3~12)",
        "range": {"fromSeconds": 180, "toSeconds": 720, "stepSeconds": 60},
    },
    {
        "group": "paceNormal", "event": "SPLIT_COMPLETED_PACE",
        "pattern": "pace_{M}_{S}", "variable": "M = 분, S = 초 (0 패딩 없음)",
        "range": {"fromSeconds": 181, "toSeconds": 719, "stepSeconds": 1},
        "note": "정각(S=0)은 paceWhole 이 담당한다. S 는 3 처럼 한 자리로 쓴다(03 아님).",
    },
    {
        "group": "elapsedSeqHour", "event": "ELAPSED_TIME",
        "pattern": "elapsed_seq_h_{N}", "variable": "N = 시 (1~10)",
        "range": {"fromHours": 1, "toHours": 10, "stepHours": 1},
        "note": "조각. 단독으로 문장이 성립하지 않는다. elapsedSeqMin 과 함께만 재생한다.",
    },
    {
        "group": "elapsedSeqMin", "event": "ELAPSED_TIME",
        "pattern": "elapsed_seq_m_{M}", "variable": "M = 분 (1~59, 0 패딩 없음)",
        "range": {"fromMinutes": 1, "toMinutes": 59, "stepMinutes": 1},
        "note": "조각. 단독으로 문장이 성립하지 않는다. elapsedSeqHour 뒤에만 재생한다.",
    },
    {
        "group": "elapsedMin", "event": "ELAPSED_TIME",
        "pattern": "elapsed_m_{M}", "variable": "M = 분 (1~59, 0 패딩 없음)",
        "range": {"fromMinutes": 1, "toMinutes": 59, "stepMinutes": 1},
        "note": "60분 미만. 붙일 시(時) 조각이 없어 단독 완전 문장이다.",
    },
    {
        "group": "elapsedHour", "event": "ELAPSED_TIME",
        "pattern": "elapsed_h_{N}", "variable": "N = 시 (1~10)",
        "range": {"fromHours": 1, "toHours": 10, "stepHours": 1},
        "note": "정각. 붙일 분(分) 조각이 없어 단독 완전 문장이다.",
    },
    {
        "group": "splitHeartRate", "event": "SPLIT_HEART_RATE",
        "pattern": "split_hr_bpm_{B}", "variable": "B = bpm (40~220)",
        "range": {"fromBpm": 40, "toBpm": 220, "stepBpm": 1},
        "note": "직전 거리 구간의 유효 측정값 평균을 반올림한 값이다. 러닝 전체 평균이 아니다.",
    },
]


def _sha256(p: Path) -> str:
    h = hashlib.sha256()
    with p.open("rb") as f:
        for c in iter(lambda: f.read(1 << 16), b""):
            h.update(c)
    return h.hexdigest()


# 청취 검수에서 사람이 확인해야 하는 항목. 자동 검증이 판정하지 못한다.
REVIEW_ITEMS = [
    "1290개 전량 청취 — 오독 탐색",
    "조각 이음새 청취 — SPLIT_COMPLETED 2클립 순차 재생의 억양 불연속",
    "ELAPSED_TIME 조각 이음매 청취 — 한 문장 안에서 끊기므로 더 민감하다",
    "리미터 부작용 — 짧은 클립의 다이내믹 압축",
    "기기별 음량 평가 — Galaxy 단말과 블루투스 이어폰",
]


def build(cfg: Config, voice_id: str, pack_version: str | None = None) -> dict:
    pkg = cfg.path("package")
    wav_dir = pkg / "wav"

    plan = json.loads(cfg.path("plan").read_text(encoding="utf-8"))
    rpt_path = pkg / "normalize_report.json"
    if not rpt_path.exists():
        raise SystemExit(
            f"정규화 리포트 없음: {rpt_path}\n  먼저 python -m src.normalize 를 실행하세요.")
    rpt = json.loads(rpt_path.read_text(encoding="utf-8"))
    measured = {c["id"]: c for c in rpt["clips"]}

    vmeta = json.loads((cfg.path("voices") / voice_id / "voice.json").read_text(encoding="utf-8"))

    clips, missing, total_bytes = [], [], 0
    for c in plan["clips"]:
        cid = c["id"]
        f = wav_dir / f"{cid}.wav"
        if not f.exists():
            missing.append(cid)
            continue
        m = measured.get(cid)
        if m is None:
            raise SystemExit(f"{cid}: 정규화 리포트에 측정값이 없습니다. normalize 를 다시 실행하세요.")

        size = f.stat().st_size
        total_bytes += size
        entry = {
            "id": cid,
            "event": c["event"],
            "kind": c["kind"],
            "text": c["text"],                      # 한글 수사 치환 후 최종 문자열
            "path": f"wav/{f.name}",
            "durationMs": int(round(m["durationSec"] * 1000)),
            "bytes": size,
            "checksum": {"algo": "sha256", "value": _sha256(f)},
            "loudnessLufs": m["loudnessLufs"],
            "truePeakDbtp": m["truePeakDbtp"],
        }
        # 앱이 값 -> clipId 를 역으로 확인할 수 있도록 원 수치를 남긴다.
        for k in ("meters", "km", "seconds"):
            if k in c:
                entry[k] = c[k]
        clips.append(entry)

    if missing:
        raise SystemExit(
            f"클립 파일 {len(missing)}개가 없습니다: {missing[:10]}\n"
            f"  먼저 python -m src.synthesize --plan 을 완료하세요.")

    required = [c["id"] for c in clips if c["kind"] in REQUIRED_KINDS]
    gap_ms = int(cfg.audio["playback"]["split_gap_ms"])
    elapsed_gap_ms = int(cfg.audio["playback"]["elapsed_gap_ms"])

    now = datetime.now(timezone.utc).isoformat(timespec="seconds")
    return {
        "schemaVersion": 1,
        # 검수 완료 후 부여한다. null 이면 미검수 자산이므로 출시에 쓰지 않는다.
        # 재생 로그(TTS_PLAYED / TTS_PARTIAL / TTS_SKIPPED)에 이 값을 함께 남겨야
        # 어느 클립 세트에서 문제가 났는지 추적할 수 있다.
        "voicePackVersion": pack_version,
        "review": {
            "status": "approved" if pack_version else "pending",
            "reviewedAt": now if pack_version else None,
            "items": REVIEW_ITEMS,
        },
        "voiceId": voice_id,
        "voiceModelVersion": vmeta["baseModel"],
        "designModelVersion": vmeta["designModel"],
        "scriptVersion": plan["scriptVersion"],
        "numberReading": plan["numberReading"],
        "generatedAt": now,

        "audio": cfg.audio["master"],
        "loudnessPolicy": cfg.audio["loudness"],
        "loudnessMeasured": rpt["loudness"],

        "counts": {**plan["counts"], "files": len(clips)},
        "totalBytes": total_bytes,
        "totalDurationMs": sum(c["durationMs"] for c in clips),

        "playback": {
            "speechPolicy": "FULL_UTTERANCE",
            "splitCompleted": {
                "sequence": ["SPLIT_COMPLETED_DISTANCE", "SPLIT_COMPLETED_PACE"],
                "gapMs": gap_ms,
                "fallbackClipId": "SPLIT_COMPLETED_FALLBACK",
                "note": ("거리 클립과 페이스 클립을 이 순서로 연속 재생한다. "
                         "각 클립은 그것만 재생해도 문장이 성립한다. "
                         "한쪽이 범위를 벗어나면 나머지 하나만 재생하고, "
                         "둘 다 벗어나면 fallbackClipId 를 재생한다."),
            },
            "elapsedTime": {
                "sequence": ["elapsed_seq_h_{N}", "elapsed_seq_m_{M}"],
                "gapMs": elapsed_gap_ms,
                "atomic": True,
                "note": ("60분 이상이면서 정각이 아닐 때만 이 두 조각을 이어 재생한다. "
                         "SPLIT_COMPLETED 와 달리 조각 단독으로는 문장이 성립하지 "
                         "않는다. 하나라도 없으면 나머지만 재생하지 말고 이벤트를 "
                         "통째로 건너뛴다. 60분 미만은 elapsed_m_{M}, 정각은 "
                         "elapsed_h_{N} 를 단독 재생한다. 1분 미만과 600분 초과는 "
                         "재생하지 않는다."),
            },
            "note": ("한 코칭 이벤트는 하나의 완전 문장 클립으로 재생한다. "
                     "재생 실패 시 다른 목소리(OS TTS 등)로 대체하지 않는다."),
        },

        "requiredClipIds": required,
        "idRules": ID_RULES,
        "clips": clips,

        "provenance": {
            "promptLang": vmeta["promptLang"],
            "prompt": vmeta["prompt"],
            "sourceCandidate": vmeta["sourceCandidate"],
            "seed": vmeta["seed"],
            "sampling": vmeta["sampling"],
            "embeddingSha256": vmeta["embedding"]["sha256"],
            "referenceSha256": vmeta["reference"]["sha256"],
            "referenceLine": vmeta["reference"]["line"],
            "iclMode": vmeta["reference"]["iclMode"],
            "confirmedAt": vmeta["confirmedAt"],
            "audioPolicy": {"trim": cfg.audio["trim"], "limiter": cfg.audio["limiter"]},
        },
        # persona 는 여기 적지 않는다. voiceId 와 persona 는 분리해 관리한다.
        "persona": None,
    }


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(
        prog="python -m src.manifest", description="Phase 6 — 배포 manifest 생성.")
    ap.add_argument("--voice", default=None,
                    help="voiceId. 생략하면 script_bank.yaml 의 meta.voice")
    ap.add_argument("--pack-version", default=None,
                    help="voicePackVersion. 청취 검수를 통과한 세트에만 부여한다")
    args = ap.parse_args(argv)

    cfg = load()
    voice_id = args.voice or cfg.bank_voice
    if not voice_id:
        raise SystemExit("--voice 를 지정하거나 script_bank.yaml 의 meta.voice 를 설정하세요.")

    man = build(cfg, voice_id, args.pack_version)
    out = cfg.path("package") / MANIFEST_NAME
    out.write_text(json.dumps(man, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(f"manifest -> {out}")
    print(f"  voiceId              {man['voiceId']}")
    print(f"  voiceModelVersion    {man['voiceModelVersion']}")
    print(f"  scriptVersion        {man['scriptVersion']}")
    print(f"  voicePackVersion     {man['voicePackVersion']}  (review={man['review']['status']})")
    print(f"  클립                 {man['counts']['files']} / {man['counts']['total']}")
    print(f"  총 용량              {man['totalBytes'] / 1e6:.1f} MB")
    print(f"  총 재생시간          {man['totalDurationMs'] / 60000:.1f}분")
    print(f"  필수 클립 {len(man['requiredClipIds'])}개:")
    for cid in man["requiredClipIds"]:
        print(f"      {cid}")
    sc = man["playback"]["splitCompleted"]
    print(f"  SPLIT_COMPLETED      {' -> '.join(sc['sequence'])}  간격 {sc['gapMs']}ms")
    print(f"                       폴백 {sc['fallbackClipId']}")
    print(f"  manifest 크기        {out.stat().st_size / 1024:.0f} KB")
    return 0


if __name__ == "__main__":
    sys.exit(main())

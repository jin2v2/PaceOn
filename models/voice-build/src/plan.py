#!/usr/bin/env python3
"""전개 — script_bank.yaml 을 읽어 합성 대상 문장 전체를 확정한다.

  python -m src.plan

수치는 num_to_hangul 을 통과한 최종 한글 문자열로 고정한다. 아라비아 숫자가
남아 있으면 중단한다. 전개 개수가 기대와 다르면 경고하고 멈춘다(경계값 실수 방지).
"""
from __future__ import annotations

import json
import sys
from datetime import datetime, timezone

import yaml

from .config import ROOT, SCRIPTS_DIR
from .num_to_hangul import (bpm_text, distance_text, hour_text,
                            minute_text, pace_text)

PLAN_PATH = ROOT / "out" / "plan.json"

# 기대 개수. 실제 전개와 다르면 멈춘다.
EXPECTED = {
    "static": 8,   # 고정 7 + GOAL_REACHED
    "dist_meters": 9,       # 100~900m, 100m 단위
    "dist_km_whole": 42,    # 1~42km
    "dist_km_decimal": 371, # 1.1~42.2km, 0.1 단위, 정수 제외
    "pace_whole": 10,       # 3:00~12:00
    "pace_normal": 531,     # 3:01~11:59, 1초 단위, 정각 제외
    # 경과 시간. 조각 2개(seq)와 단독 문장 2개로 나뉜다. build() 주석 참고.
    "elapsed_seq_h": 10,    # "지금까지 N시간"         조각, 선행
    "elapsed_seq_m": 59,    # "M분 달렸어."            조각, 후행
    "elapsed_m": 59,        # "지금까지 M분 달렸어."    60분 미만, 단독
    "elapsed_h": 10,        # "지금까지 N시간 달렸어."  정각, 단독
    "split_hr": 181,        # 40~220bpm, 1bpm 단위
}
EXPECTED_TOTAL = 1290  # 971 + 경과시간 138 + 심박수 181


def build() -> dict:
    bank = yaml.safe_load((SCRIPTS_DIR / "script_bank.yaml").read_text(encoding="utf-8"))
    events = bank["events"]
    groups: dict[str, list[dict]] = {k: [] for k in EXPECTED}

    # ---- 고정 문장
    for name, ev in events.items():
        if ev.get("type") == "static":
            groups["static"].append({"id": name, "event": name,
                                     "kind": "static", "text": ev["text"]})

    # ---- 거리
    # 100~900m
    for x in range(1, 10):
        groups["dist_meters"].append({
            "id": f"dist_m_{x}00", "event": "SPLIT_COMPLETED_DISTANCE",
            "kind": "distance", "meters": x * 100,
            "text": f"{distance_text(x / 10)} 달렸어.",
        })
    # 1~42km 정수
    for n in range(1, 43):
        groups["dist_km_whole"].append({
            "id": f"dist_km_{n}_0", "event": "SPLIT_COMPLETED_DISTANCE",
            "kind": "distance", "km": n,
            "text": f"{distance_text(float(n))} 달렸어.",
        })
    # 1.1~42.2km 소수. 정수(2.0, 3.0 …)는 위에서 이미 냈으므로 제외한다.
    for dm in range(11, 423):
        if dm % 10 == 0:
            continue
        n, d = divmod(dm, 10)
        groups["dist_km_decimal"].append({
            "id": f"dist_km_{n}_{d}", "event": "SPLIT_COMPLETED_DISTANCE",
            "kind": "distance", "km": dm / 10,
            "text": f"{distance_text(dm / 10)} 달렸어.",
        })

    # ---- 페이스
    # 3:00~12:00 정각
    for sec in range(180, 721, 60):
        m = sec // 60
        groups["pace_whole"].append({
            "id": f"pace_{m}_00", "event": "SPLIT_COMPLETED_PACE",
            "kind": "pace", "seconds": sec,
            "text": f"방금 페이스는 {pace_text(sec)}이야. 지금처럼 가자.",
        })
    # 3:01~11:59. 정각은 위에서 이미 냈으므로 제외한다.
    for sec in range(181, 720):
        if sec % 60 == 0:
            continue
        m, s = divmod(sec, 60)
        groups["pace_normal"].append({
            "id": f"pace_{m}_{s}", "event": "SPLIT_COMPLETED_PACE",
            "kind": "pace", "seconds": sec,
            "text": f"방금 페이스는 {pace_text(sec)}야. 지금처럼 가자.",
        })

    # ---- 경과 시간
    # 시(時)만 고유어 수사다. 분은 한자어. 활동 시간을 완료한 분으로 내림해 읽는다.
    #
    # 60분 이상이면서 정각이 아닐 때만 조각 2개를 이어 재생한다. 이 조각들은
    # SPLIT_COMPLETED 와 달리 단독으로 문장이 성립하지 않으므로, 한쪽이 없으면
    # 나머지만 재생하지 말고 이벤트를 통째로 건너뛴다.
    # 60분 미만과 정각은 붙일 짝이 없어 단독 완전 문장으로 따로 굽는다.
    for h in range(1, 11):
        groups["elapsed_seq_h"].append({
            "id": f"elapsed_seq_h_{h}", "event": "ELAPSED_TIME",
            "kind": "elapsed_fragment", "hours": h,
            # 뒤에 분 조각이 곧바로 붙으므로 문장 끝 기준의 꼬리 여백을 쓰지 않는다.
            "trimProfile": "fragment",
            "text": f"지금까지 {hour_text(h)}",
        })
    for m in range(1, 60):
        groups["elapsed_seq_m"].append({
            "id": f"elapsed_seq_m_{m}", "event": "ELAPSED_TIME",
            "kind": "elapsed_fragment", "minutes": m,
            "text": f"{minute_text(m)} 달렸어.",
        })
    for m in range(1, 60):
        groups["elapsed_m"].append({
            "id": f"elapsed_m_{m}", "event": "ELAPSED_TIME",
            "kind": "elapsed", "minutes": m,
            "text": f"지금까지 {minute_text(m)} 달렸어.",
        })
    for h in range(1, 11):
        groups["elapsed_h"].append({
            "id": f"elapsed_h_{h}", "event": "ELAPSED_TIME",
            "kind": "elapsed", "hours": h,
            "text": f"지금까지 {hour_text(h)} 달렸어.",
        })

    # ---- 직전 거리 구간의 평균 심박수. 러닝 전체 평균이 아니다.
    for b in range(40, 221):
        groups["split_hr"].append({
            "id": f"split_hr_bpm_{b}", "event": "SPLIT_HEART_RATE",
            "kind": "heart_rate", "bpm": b,
            "text": f"구간 평균 심박수는 분당 {bpm_text(b)}야.",
        })

    return {"bank": bank, "groups": groups}


def validate(groups: dict[str, list[dict]]) -> list[str]:
    errs: list[str] = []

    for name, want in EXPECTED.items():
        got = len(groups[name])
        if got != want:
            errs.append(f"{name}: 기대 {want}개, 실제 {got}개")

    total = sum(len(v) for v in groups.values())
    if total != EXPECTED_TOTAL:
        errs.append(f"합계: 기대 {EXPECTED_TOTAL}개, 실제 {total}개")

    seen: dict[str, str] = {}
    for items in groups.values():
        for it in items:
            if it["id"] in seen:
                errs.append(f"id 중복: {it['id']}  ({seen[it['id']]} / {it['text']})")
            seen[it["id"]] = it["text"]
            if any(c.isdigit() for c in it["text"]):
                errs.append(f"{it['id']}: 아라비아 숫자가 남아 있습니다 -> {it['text']}")
    return errs


def main() -> int:
    data = build()
    groups = data["groups"]
    errs = validate(groups)

    print("전개 결과")
    print("-" * 52)
    for name, want in EXPECTED.items():
        got = len(groups[name])
        print(f"  {name:18s} {got:>5} / {want:<5} {'OK' if got == want else '불일치'}")
    total = sum(len(v) for v in groups.values())
    print("-" * 52)
    print(f"  {'합계':18s} {total:>5} / {EXPECTED_TOTAL}")

    if errs:
        print(f"\n검증 실패 {len(errs)}건 — 배치를 시작하지 않습니다.")
        for e in errs[:20]:
            print(f"  {e}")
        if len(errs) > 20:
            print(f"  … 외 {len(errs) - 20}건")
        return 1

    clips = [it for name in EXPECTED for it in groups[name]]
    bank_meta = data["bank"].get("meta", {})
    plan = {
        "generatedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "voiceId": bank_meta.get("voice"),
        "scriptVersion": bank_meta.get("version"),
        "numberReading": bank_meta.get("number_reading"),
        "counts": {**{k: len(groups[k]) for k in EXPECTED}, "total": total},
        "clips": clips,
    }
    PLAN_PATH.parent.mkdir(parents=True, exist_ok=True)
    PLAN_PATH.write_text(json.dumps(plan, ensure_ascii=False, indent=2) + "\n",
                         encoding="utf-8")

    print(f"\n검증 통과 -> {PLAN_PATH.relative_to(ROOT)}")
    print(f"  voiceId={plan['voiceId']}  scriptVersion={plan['scriptVersion']}")
    print()
    print("표본 (그룹별 첫 클립):")
    for name in EXPECTED:
        it = groups[name][0]
        print(f"  {name:16s} {it['id']:20s} {it['text']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

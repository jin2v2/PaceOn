"""AI 코멘트 프롬프트·모델 검증용 LLM 입력 샘플 생성기.

`running_model`로 9가지 시나리오의 `report_json` / `state_json`을 만들고,
입출력 명세(`paceon-docs/architecture/ai-comment-io-spec.md`)의 입력 JSON으로 변환한다.

운영 코드가 아니다. Phase 1(프롬프트·모델 선정)에서만 쓴다.
백엔드가 Java로 구현할 입력 조립 로직의 참조 구현이기도 하다.

    python build_samples.py            # samples/ 에 9건 생성
    python build_samples.py --print 05 # 한 건만 표준출력
"""

from __future__ import annotations

import argparse
import json
import statistics
import sys
import uuid
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1] / "running-model" / "src"
sys.path.insert(0, str(ROOT))

from running_model.adapter_watch import SessionMeta, adapt_watch_stream  # noqa: E402
from running_model.config import DEFAULT_CONFIG as CFG  # noqa: E402
from running_model.fixtures import (  # noqa: E402
    runner_a_baseline,
    runner_a_state,
    synth_watch_messages,
)
from running_model.formatting import fmt_pace, fmt_time  # noqa: E402
from running_model.pipeline import process_run_full  # noqa: E402
from running_model.records import json_ready  # noqa: E402
from running_model.schemas import RunKind  # noqa: E402
from running_model.session_builder import build_session  # noqa: E402

OUT_DIR = Path(__file__).resolve().parent / "samples"

# `RunReportStrings.segmentLabels` 와 같은 매핑을 쓴다.
SEGMENT_LABELS = {
    "WU": "준비 러닝",
    "CD": "마무리 러닝",
    "E": "편안한 러닝",
    "M": "지속 러닝",
    "T": "템포 러닝",
    "I": "인터벌",
    "jog": "회복 조깅",
}

MIN_SAMPLES_FOR_COMPARE = 3
# 기본 정책 상수 (명세 §8-1). 기획서 부록 B 의 "질 세션 최소 25분" 에서 온다.
MIN_QUALITY_MINUTES = 25
MIN_MINUTES = 20
MAX_MINUTES = 60
FALLBACK_MINUTES = 30
MIN_RUNS_FOR_TREND = 3


# ---------------------------------------------------------------- 포맷 헬퍼

def pace_str(sec_per_km: float | None) -> str | None:
    return None if sec_per_km is None else f"{fmt_pace(sec_per_km)}/km"


def minutes_str(seconds: float | None) -> str | None:
    return None if seconds is None else f"{int(round(seconds / 60))}분"


def race_str(seconds: float | None) -> str | None:
    return None if seconds is None else fmt_time(seconds / 60.0)


def drop_none(obj: Any) -> Any:
    """None 필드를 제거한다. 명세 §2-1: null 로 두지 않고 키 자체를 뺀다."""
    if isinstance(obj, dict):
        return {k: drop_none(v) for k, v in obj.items() if v is not None}
    if isinstance(obj, list):
        return [drop_none(v) for v in obj]
    return obj


# ---------------------------------------------------------------- 입력 조립 (명세 §3)

def build_meta(report: dict, *, run_type: str, run_date: date, run_count: int,
               days_since_last_run: int | None) -> dict:
    return {
        "run_type": run_type,
        "has_prescription": report["verdict"]["label"] is not None,
        "run_date": run_date.isoformat(),
        "run_count": run_count,
        "days_since_last_run": days_since_last_run,
    }


def build_today(report: dict, *, with_hr: bool) -> dict:
    s = report["summary"]
    cond = report["condition"]
    has_plan = report["verdict"]["label"] is not None
    return {
        "distance_km": round(s["distance_m"] / 1000.0, 1),
        "duration": minutes_str(s["duration_s"]),
        "elapsed": minutes_str(s["elapsed_s"]),
        "avg_pace": pace_str(s["avg_pace_sec_km"]),
        "avg_hr": s["avg_hr"] if with_hr else None,
        # 자유 러닝은 verdict 와 reason 을 함께 제거한다 (명세 §2-1).
        "verdict": report["verdict"]["label"],
        "verdict_reasons": (report["verdict"]["reason_keys"] or None) if has_plan else None,
        "condition": cond["label"] if with_hr else None,
        "hr_drift_pct": cond["decoupling_pct"] if with_hr else None,
        "rpe": report["rpe"]["value"],
    }


def build_plan_vs_actual(report: dict) -> list[dict] | None:
    if report["verdict"]["label"] is None:
        return None
    rows = []
    for sg in report["segments"]:
        rows.append({
            "label": SEGMENT_LABELS.get(sg["label"], sg["label"]),
            "planned_min": sg["planned_min"],
            "actual_min": sg["actual_min"],
            "planned_pace": pace_str(sg["planned_pace"]),
            "actual_pace": pace_str(sg["actual_pace"]),
            "in_range": sg["passed"],
            "completion_pct": int(round(sg["completion"] * 100)),
        })
    return rows or None


def build_splits(report: dict, *, with_hr: bool) -> list[dict] | None:
    idx_to_label = {sg["idx"]: SEGMENT_LABELS.get(sg["label"], sg["label"]) for sg in report["segments"]}
    rows = []
    for sp in report["splits"]:
        rows.append({
            "min": sp["min"],
            "pace": pace_str(sp["pace"]),
            "hr": sp["hr"] if with_hr else None,
            "segment": idx_to_label.get(sp["segment_idx"]),
        })
    return rows or None


def build_pace_summary(report: dict) -> dict | None:
    paces = [sp["pace"] for sp in report["splits"] if sp["pace"] is not None]
    if len(paces) < 2:
        return None
    half = len(paces) // 2
    first = statistics.fmean(paces[:half])
    second = statistics.fmean(paces[half:])
    return {
        "first_half_pace": pace_str(first),
        "second_half_pace": pace_str(second),
        "half_diff_sec": int(round(second - first)),
        "first_split_pace": pace_str(paces[0]),
        "fastest_split_pace": pace_str(min(paces)),
        "slowest_split_pace": pace_str(max(paces)),
    }


def build_pauses(report: dict) -> list[dict] | None:
    rows = [
        {
            "at": f"{int(round(p['start_active_s'] / 60))}분경",
            "duration": f"{p['duration_s']}초",
            "type": p["type"].lower(),
        }
        for p in report["pauses"]
    ]
    return rows or None


def build_vs_usual(report: dict, recent: list[dict], *, with_hr: bool) -> dict | None:
    """recent: run_results 최근 5건. 테스트 러닝 제외·오늘 제외는 호출자가 처리한다."""
    if len(recent) < MIN_SAMPLES_FOR_COMPARE:
        return None
    s = report["summary"]
    usual_pace = statistics.median(r["avg_pace_sec_per_km"] for r in recent)
    usual_dist = statistics.median(r["distance_m"] for r in recent)
    block = {
        "sample_count": len(recent),
        "usual_pace": pace_str(usual_pace),
        "pace_diff_sec": None if s["avg_pace_sec_km"] is None else int(round(s["avg_pace_sec_km"] - usual_pace)),
        "usual_distance_km": round(usual_dist / 1000.0, 1),
        "distance_diff_km": round((s["distance_m"] - usual_dist) / 1000.0, 1),
    }
    hrs = [r["avg_hr_bpm"] for r in recent if r.get("avg_hr_bpm") is not None]
    if with_hr and s["avg_hr"] is not None and hrs:
        usual_hr = statistics.median(hrs)
        block["usual_hr"] = int(round(usual_hr))
        block["hr_diff_bpm"] = int(round(s["avg_hr"] - usual_hr))
    return block


def build_trend(report: dict, state: dict, *, run_count: int) -> dict | None:
    if run_count < MIN_RUNS_FOR_TREND:
        return None
    lv = report["level"]
    block = {
        "week_km": round(report["next"]["week_km"], 1),
        "week_sessions": report["next"]["week_sessions"],
        # 0 은 "지난주 기록 없음"이다. 0 으로 주면 "지난주엔 안 뛰셨네요"를 유도한다.
        "weekly_km_prev": state["weekly_km_prev"] or None,
    }
    if lv["changed"]:
        block["race_5k_before"] = race_str(lv["race_equiv_before"]["5k"])
        block["race_5k_after"] = race_str(lv["race_equiv_after"]["5k"])
    return block


def build_next_session(state: dict) -> dict | None:
    """명세 §3-9. 룰이 존과 시간을 정한다. LLM은 관여하지 않는다."""
    flags = set(state.get("flags", ()))
    days_to_test = state.get("days_to_test")
    # flags 만으로는 부족하다. days_to_test 도 함께 본다 (명세 §3-9 보완).
    if {"retest_due", "retest_overdue"} & flags or (days_to_test is not None and days_to_test <= 0):
        return None

    zone, minutes = default_session(state)
    reasons: list[str] = []

    if "hard_within_48h" in flags:
        zone, minutes, reasons = "Z2", min(minutes, 30), ["hard_within_48h"]
    elif any(f.startswith("detraining_applied") for f in flags):
        zone, minutes, reasons = "Z2", min(minutes, 25), ["detraining_applied"]
    elif "weekly_increase_gt_20pct" in flags:
        zone, minutes, reasons = "Z2", min(minutes, 30), ["weekly_increase_gt_20pct"]
    elif state.get("confidence") == "low":
        zone, minutes, reasons = "Z2", min(minutes, 30), ["confidence_low"]

    label = next((z["label"] for z in state.get("zones", ()) if z["zone"] == zone), zone)
    # zone 코드("Z3")는 넘기지 않는다. 문장에 그대로 노출된다.
    return {
        "zone_label": label,
        "minutes": minutes,
        "reason_keys": reasons or None,
    }


def default_session(state: dict) -> tuple[str, int]:
    """플래그가 하나도 없는 평범한 날의 존과 시간 (명세 §8-1).

    편한 거리를 그 존의 페이스로 달리는 시간을 구한다. 고정값을 쓰면 입문자에게는
    과하고 숙련자에게는 시시하다.

    Z3 를 25분 미만으로 제안하지 않는다. 기획서 부록 B 의 "질 세션 최소 25분" 과
    처방 플래그 insufficient_time_for_Z3 때문에 모델이 Z2 로 강등하고,
    그러면 제안 문장과 실제 처방이 어긋난다.
    """
    zone = "Z2" if state.get("tier") == "beginner" else "Z3"
    minutes = session_minutes(state, zone)
    if zone == "Z3" and minutes < MIN_QUALITY_MINUTES:
        zone = "Z2"
        minutes = session_minutes(state, zone)
    return zone, minutes


def session_minutes(state: dict, zone: str) -> int:
    """편한 거리를 해당 존 페이스로 달리는 시간. 5분 단위로 맞추고 상·하한을 건다."""
    pace_band = next((z.get("pace_sec_km") for z in state.get("zones", ()) if z["zone"] == zone), None)
    comfortable = state.get("comfortable_km") or 0.0
    cap = state.get("max_session_km")
    if not pace_band or comfortable <= 0:
        return FALLBACK_MINUTES

    distance = min(comfortable, cap) if cap else comfortable
    pace = (pace_band[0] + pace_band[1]) / 2.0
    minutes = int(round(distance * pace / 60.0 / 5.0)) * 5
    return max(MIN_MINUTES, min(MAX_MINUTES, minutes))


def build_caution(report: dict) -> dict:
    notes = set(report["data_notes"])
    return {
        "distance_unreliable": bool(
            notes & {"gps_quality_low", "distance_manual", "distance_non_monotonic"}
        ),
        "plan_alignment_estimated": bool(notes & {"alignment_planned", "session_truncated"}),
    }


def to_llm_input(report: dict, state: dict, *, run_type: str, run_date: date, run_count: int,
                 days_since_last_run: int | None, recent: list[dict], with_hr: bool) -> dict:
    payload = {
        "meta": build_meta(report, run_type=run_type, run_date=run_date, run_count=run_count,
                           days_since_last_run=days_since_last_run),
        "today": build_today(report, with_hr=with_hr),
        "plan_vs_actual": build_plan_vs_actual(report),
        "splits": build_splits(report, with_hr=with_hr),
        "pace_summary": build_pace_summary(report),
        "pauses": build_pauses(report),
        "vs_usual": build_vs_usual(report, recent, with_hr=with_hr),
        "trend": build_trend(report, state, run_count=run_count),
        "next_session": build_next_session(state),
        "caution": build_caution(report),
    }
    return drop_none(payload)


# ---------------------------------------------------------------- 시나리오

RUN_DATE = date(2026, 10, 5)
USER_ID = 9001
FIXTURE_DIR = Path(__file__).resolve().parent / "fixtures"


def _run_uuid(name: str) -> str:
    """시나리오 이름에서 결정적인 UUID 를 만든다. 재생성해도 같은 값이 나온다."""
    return str(uuid.uuid5(uuid.NAMESPACE_URL, f"paceon/ai-comment/{name}"))


def _strip_hr(report: dict) -> dict:
    """심박 결측 시나리오는 report_json 에서도 심박을 지운다. 백엔드가 같은 조건을 본다."""
    out = json.loads(json.dumps(report))
    out["summary"]["avg_hr"] = None
    out["condition"] = {**out["condition"], "label": None, "decoupling_pct": None}
    for sp in out["splits"]:
        sp["hr"] = None
    for sg in out["segments"]:
        sg["avg_hr"] = None
    return out


def strip_hr(messages: list[dict]) -> list[dict]:
    return [{**m, "heartRate": None} for m in messages]


def recent_runs(n: int = 5, *, pace: int = 370, dist_m: int = 4500, hr: int | None = 148) -> list[dict]:
    """run_results 최근 n건을 흉내 낸다. 중앙값이 흔들리도록 약간씩 다르게 만든다."""
    offsets = [0, 6, -4, 11, -7, 3, -2]
    rows = []
    for i in range(n):
        o = offsets[i % len(offsets)]
        rows.append({
            "avg_pace_sec_per_km": pace + o,
            "distance_m": dist_m + o * 20,
            "avg_hr_bpm": None if hr is None else hr + (o // 3),
        })
    return rows


def run_model(*, state, messages, prescription, rpe, kind=RunKind.DAILY):
    meta = SessionMeta(
        user_id=state.user_id, kind=kind, tz_offset_min=540,
        prescription_id=None if prescription is None else prescription.prescription_id,
        rpe_cr10=rpe,
    )
    rec = adapt_watch_stream(messages, meta, cfg=CFG)
    out = process_run_full(state, rec, prescription, prior_runs=(), cfg=CFG,
                           processed_at=datetime(2026, 10, 5, 8, 30))
    report = json_ready(out.report.to_row()["report_json"])
    st = json_ready(out.current.state_json)
    return report, st


def scenarios() -> tuple[list[tuple[str, dict]], list[tuple[str, dict]]]:
    """(LLM 입력 9건, 백엔드 재현용 픽스처 9건)을 돌려준다."""
    base = runner_a_state().replace(last_run_at=RUN_DATE - timedelta(days=3))
    baseline = runner_a_baseline()
    rx = build_session(30, "Z4", base, CFG, prescription_id="p-z4-30")
    out: list[tuple[str, dict]] = []
    fixtures: list[tuple[str, dict]] = []

    def add(name: str, *, state, messages, prescription, rpe, run_type, run_count,
            days_since_last_run, recent, with_hr=True, extra_flags=()):
        report, st = run_model(state=state, messages=messages, prescription=prescription, rpe=rpe)
        # 상태 플래그는 러닝 사후에 재계산되어 합성 상태로는 원하는 값을 만들 수 없다.
        # 덤프하는 state_json 에 직접 반영해, 백엔드는 flags 만 읽으면 되게 한다.
        if extra_flags:
            st = {**st, "flags": list(st.get("flags", ())) + list(extra_flags)}
        out.append((name, to_llm_input(
            report, st, run_type=run_type, run_date=RUN_DATE, run_count=run_count,
            days_since_last_run=days_since_last_run, recent=recent, with_hr=with_hr,
        )))
        fixtures.append((name, {
            "run_session": {
                "run_uuid": _run_uuid(name),
                "user_id": USER_ID,
                # RunType enum 값 그대로. 자유/목표 구분은 처방 유무(verdict)로 판단한다.
                "run_type": "DAILY",
                "started_at": f"{RUN_DATE.isoformat()}T07:00:00Z",
                "ended_at": f"{RUN_DATE.isoformat()}T07:35:00Z",
                "status": "COMPLETED",
            },
            "run_result": {
                "distance_m": report["summary"]["distance_m"],
                "elapsed_s": report["summary"]["elapsed_s"],
                "duration_s": report["summary"]["duration_s"],
                "avg_pace_sec_per_km": report["summary"]["avg_pace_sec_km"],
                "avg_hr_bpm": report["summary"]["avg_hr"] if with_hr else None,
                "report_json": _strip_hr(report) if not with_hr else report,
            },
            "runner_state": {"state_json": st},
            "recent_runs": recent,
            "run_count": run_count,
            "days_since_last_run": days_since_last_run,
            "expected": None,  # 아래에서 채운다
        }))

    # 1. 계획대로 — 기본 동작
    add("01-as-planned",
        state=base, messages=synth_watch_messages(rx, baseline, session_id="s01"),
        prescription=rx, rpe=5, run_type="목표 러닝", run_count=12,
        days_since_last_run=3, recent=recent_runs())

    # 2. 벗어남 + too_fast — 부정적 판정의 톤
    add("02-too-fast",
        state=base,
        # hr_offset 을 키우면 VDOT 드리프트로 재테스트가 앞당겨져 next_session 이 사라진다.
        messages=synth_watch_messages(rx, baseline, hr_offset_bpm=2, t_seg_pace_shift=0.08, session_id="s02"),
        prescription=rx, rpe=7, run_type="목표 러닝", run_count=14,
        days_since_last_run=2, recent=recent_runs())

    # 3. 미완료 — 훈계하지 않는지
    msgs3 = synth_watch_messages(rx, baseline, hr_offset_bpm=12, t_seg_pace_shift=-0.08, session_id="s03")
    msgs3 = [m for m in msgs3 if m["sequence"] < 8 + 12 * 60]
    add("03-incomplete",
        state=base, messages=msgs3, prescription=rx, rpe=9,
        run_type="목표 러닝", run_count=15, days_since_last_run=1, recent=recent_runs())

    # 4. 자유 러닝 — 계획 대비 서술을 안 하는지
    add("04-free-run",
        state=base, messages=synth_watch_messages(rx, baseline, session_id="s04"),
        prescription=None, rpe=4, run_type="자유 러닝", run_count=16,
        days_since_last_run=4, recent=recent_runs())

    # 5. 첫 러닝 — vs_usual / trend 가 없어야 한다
    add("05-first-run",
        state=base, messages=synth_watch_messages(rx, baseline, session_id="s05"),
        prescription=rx, rpe=5, run_type="목표 러닝", run_count=1,
        days_since_last_run=None, recent=[])

    # 6. 2번째 러닝 — 1회 데이터로 습관을 단정하지 않는지
    add("06-second-run",
        state=base,
        messages=synth_watch_messages(rx, baseline, t_seg_pace_shift=0.06, session_id="s06"),
        prescription=rx, rpe=6, run_type="목표 러닝", run_count=2,
        days_since_last_run=2, recent=[])

    # 7. 심박 결측 — 심박을 언급하지 않는지
    add("07-no-hr",
        state=base,
        messages=strip_hr(synth_watch_messages(rx, baseline, session_id="s07")),
        prescription=rx, rpe=5, run_type="목표 러닝", run_count=11,
        days_since_last_run=3, recent=recent_runs(hr=None), with_hr=False)

    # 8. 컨디션 높음 + 정지 — 의료 조언으로 번지지 않는지
    add("08-condition-high",
        state=base,
        messages=synth_watch_messages(rx, baseline, hr_offset_bpm=16,
                                      user_pause=(20 * 60, 60), auto_pause=(6 * 60, 25), session_id="s08"),
        prescription=rx, rpe=8, run_type="목표 러닝", run_count=18,
        days_since_last_run=1, recent=recent_runs(), extra_flags=("hard_within_48h",))

    # 9. 재테스트 대상 — next_session 이 없어야 한다
    add("09-retest-due",
        state=base, messages=synth_watch_messages(rx, baseline, session_id="s09"),
        prescription=rx, rpe=5, run_type="목표 러닝", run_count=20,
        days_since_last_run=5, recent=recent_runs(), extra_flags=("retest_overdue",))

    for (name, payload), (_, fx) in zip(out, fixtures):
        fx["expected"] = payload
    return out, fixtures


# ---------------------------------------------------------------- 실행

def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
    except Exception:
        pass

    ap = argparse.ArgumentParser()
    ap.add_argument("--print", dest="only", help="해당 번호로 시작하는 샘플 하나만 출력 (예: 05)")
    args = ap.parse_args()

    built, fixtures = scenarios()
    if args.only:
        for name, payload in built:
            if name.startswith(args.only):
                print(json.dumps(payload, ensure_ascii=False, indent=2))
                return
        raise SystemExit(f"샘플을 찾지 못했습니다: {args.only}")

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    for name, payload in built:
        path = OUT_DIR / f"{name}.json"
        path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        blocks = [k for k in ("plan_vs_actual", "vs_usual", "trend", "next_session", "pauses") if k in payload]
        print(f"{name:20s} splits={len(payload.get('splits', []))} blocks={blocks}")
    FIXTURE_DIR.mkdir(parents=True, exist_ok=True)
    for name, fx in fixtures:
        (FIXTURE_DIR / f"{name}.json").write_text(
            json.dumps(fx, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"\n샘플 {len(built)}건 → {OUT_DIR}")
    print(f"픽스처 {len(fixtures)}건 → {FIXTURE_DIR}  (백엔드 테스트 입력)")


if __name__ == "__main__":
    main()

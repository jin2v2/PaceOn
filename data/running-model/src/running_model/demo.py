"""§10 테스트 벡터를 실제 패키지로 재생성해 출력한다. ``python -m running_model.demo``"""

from __future__ import annotations

import json
import sys
from datetime import date, datetime

from .adapter_watch import SessionMeta, adapt_watch_stream
from .config import DEFAULT_CONFIG as cfg
from .core.formulas import race_time_min, riegel_time_min
from .core.zones import hr_target_for_pct, zone_table
from .fixtures import (
    RUNNER_A_PROFILE,
    make_run,
    runner_a_state,
    runner_a_tests,
    runner_a_watch_scenarios,
    runner_b_state,
    runner_c_state,
)
from .formatting import fmt_pace, fmt_time
from .pipeline import process_run_full, report_ready_payload
from .post_run import process_run
from .records import json_ready
from .schemas import RunKind
from .session_builder import build_session
from .test_model import init_state_from_tests
from .versioning import ALGO_VERSION, config_hash


def _print_session(state, minutes, zone) -> None:
    p = build_session(minutes, zone, state, cfg)
    segs = " | ".join(
        f"{s.label} {s.minutes:.1f}@{fmt_pace(s.pace_sec_km)}/{s.hr_bpm}" for s in p.segments
    )
    print(f"({minutes:>3}, {zone}) {p.dist_km:5.2f}km {p.total_min:5.1f}min avg {fmt_pace(p.avg_pace_sec_km)} "
          f"capped={p.capped} flags={list(p.flags)}\n        {segs}")


def main() -> None:
    try:
        sys.stdout.reconfigure(encoding="utf-8")  # type: ignore[attr-defined]
    except Exception:  # pragma: no cover
        pass

    print("== A. 초기 테스트 (합성 러너 A) ==")
    state = init_state_from_tests(RUNNER_A_PROFILE, runner_a_tests(), cfg)
    print(f"BMI {state.bmi:.1f} | HRmax_pred {state.hrmax_pred:.1f} | HRmax_obs {state.hrmax_obs} | HRmax {state.hrmax}")
    print(f"CS {state.cs_mps:.4f} m/s ({fmt_pace(1000 / state.cs_mps)}/km) | D' {state.d_prime_m:.0f} m | Cooper {state.cooper_vo2max:.1f}")
    print(f"VDOT {state.vdot:.2f} band {tuple(round(x, 2) for x in state.vdot_band)} | tier {state.tier} | confidence {state.confidence} | flags {list(state.flags)}")
    b = state.hr_vo2_baseline
    print(f"HR–VO2 baseline: a={b.a:.2f} b={b.b:.4f} (anchors {b.anchor_high[0]:.0f}→{b.anchor_high[1]:.2f}, {b.anchor_low[0]:.0f}→{b.anchor_low[1]:.2f})")
    print(f"longest_30d {state.longest_30d_km:.2f}km | comfortable {state.comfortable_km:.2f}km | next test {state.next_test_due_at}")
    for line in state.rationale:
        print("  -", line)

    print("\n== B. 존 테이블 (VDOT 40.1, HRmax 188) ==")
    a = runner_a_state()
    for z, row in zone_table(a.vdot, a.hrmax, cfg).items():
        slow, fast = row["pace_sec_km"]
        lo, hi = row["hr_bpm"]
        print(f"{z} {row['label']:6s} {fmt_pace(slow)}~{fmt_pace(fast)}/km  {lo}–{hi} bpm")
    print("세그먼트 심박:", {p: hr_target_for_pct(p, a.hrmax, cfg) for p in (0.62, 0.66, 0.70, 0.80, 0.88, 1.00)})

    print("\n== 등가 기록 (Daniels / Riegel 1.06 from 12분 2,600m) ==")
    for name, d in (("1K", 1000), ("3K", 3000), ("5K", 5000), ("10K", 10000), ("Half", 21097.5), ("Full", 42195)):
        print(f"{name:>4}: {fmt_time(race_time_min(a.vdot, d, cfg))} / {fmt_time(riegel_time_min(12, 2600, d, cfg))}")

    print("\n== C. 세션 빌더 — 러너 A (longest 5.0, weekly_prev 15) ==")
    for t, z in ((20, "Z2"), (20, "Z3"), (20, "Z4"), (30, "Z2"), (30, "Z3"), (30, "Z4"), (30, "Z5"),
                 (40, "Z5"), (45, "Z2"), (45, "Z4"), (60, "Z2"), (60, "Z4"), (60, "Z5")):
        _print_session(a, t, z)
    print("\n-- 입문 B (VDOT 32, HRmax 178, longest 3.0, weekly 8) --")
    for t, z in ((25, "Z2"), (30, "Z3"), (30, "Z4")):
        _print_session(runner_b_state(), t, z)
    print("\n-- 숙련 C (VDOT 50, HRmax 185, longest 15.0, weekly 40) --")
    for t, z in ((60, "Z2"), (50, "Z4"), (60, "Z5"), (90, "Z3")):
        _print_session(runner_c_state(), t, z)

    print("\nJSON 예시 (30, Z4):")
    p = build_session(30, "Z4", a, cfg)
    print(json.dumps({
        "zone": p.zone, "total_min": round(p.total_min, 1), "dist_km": round(p.dist_km, 2),
        "avg_pace": fmt_pace(p.avg_pace_sec_km), "capped": p.capped, "flags": list(p.flags),
        "segments": [{"label": s.label, "minutes": round(s.minutes, 1), "pace": fmt_pace(s.pace_sec_km),
                      "pct_vdot": s.pct_vdot, "hr_bpm": s.hr_bpm} for s in p.segments],
    }, ensure_ascii=False, indent=1))

    print("\n== D. 사후 처리: 4주 뒤 HR148@6:40 (그동안 꾸준히 달렸다고 가정) ==")
    a = a.replace(last_run_at=date(2026, 10, 3))
    run = make_run("A-D1", RunKind.DAILY, datetime(2026, 10, 5, 7), [(300, 2.5, (120, 148)), (420, 2.5, 148)], rpe=3)
    delta = process_run(a, run, None, prior_runs=(), cfg=cfg)
    print(f"steady splits {len(delta.analysis.steady_splits)} → passive {delta.vdot_passive:.2f} "
          f"(ratio {delta.vdot_passive / a.vdot_calib:.3f}) → EMA {delta.vdot_after:.2f} | flags {list(delta.flags)}")
    hi = make_run("A-D2", RunKind.DAILY, datetime(2026, 10, 6, 7), [(300, 3.0, (150, 175)), (420, 3.0, 175)], rpe=6)
    d2 = process_run(a, hi, None, prior_runs=(run,), cfg=cfg)
    print(f"HR175(93%) 스플릿만 → passive {d2.vdot_passive} | flags {list(d2.flags)}")
    print(f"계단: {a.vdot} → +{cfg.STAIRCASE_UP} = {a.vdot + cfg.STAIRCASE_UP:.1f} / −{cfg.STAIRCASE_DOWN} = {a.vdot - cfg.STAIRCASE_DOWN:.1f}")

    print("\n== E. v0.2 워치 스트림 → 어댑터 → 컴플라이언스(§7.10) → 상태 지표(§7.11) → B·C층 행 (부록 A2 픽스처) ==")
    rx = build_session(30, "Z4", a, cfg, prescription_id="p-a-30z4")
    for name, (msgs, rpe) in runner_a_watch_scenarios(rx).items():
        meta = SessionMeta(user_id="runner-a", kind=RunKind.DAILY, tz_offset_min=540, prescription_id=rx.prescription_id, rpe_cr10=rpe)
        rec = adapt_watch_stream(msgs, meta, cfg=cfg)
        out = process_run_full(a, rec, rx, prior_runs=(), cfg=cfg)
        an = out.delta.analysis
        c, d = an.compliance, an.condition
        print(f"-- {name}: elapsed {rec.elapsed_s:.0f}s duration {rec.duration_s:.0f}s dist {rec.distance_m:.1f}m "
              f"pauses {[(p.type, round(p.seconds)) for p in rec.pauses]} hr_q {rec.hr_quality} flags {list(rec.flags)}")
        for sg in an.aligned:
            print(f"     {sg.label:3s} planned {sg.planned_min:4.1f}min@{fmt_pace(sg.planned_pace_sec_km)} → actual {sg.actual_min:5.2f}min@"
                  f"{fmt_pace(sg.actual_pace_sec_km)} dev {sg.pace_dev if sg.pace_dev is None else f'{sg.pace_dev:+.1%}'} "
                  f"comp {sg.completion:.3f} passed {sg.passed} user_pauses {sg.user_pauses}")
        print(f"     compliance: score {c.score:.1f} · {c.label} · tags {list(c.direction_tags)} · alignment {c.alignment} ({c.confidence})")
        print(f"     condition : ratio {d.hr_cost_ratio and round(d.hr_cost_ratio, 3)} · decoupling {d.decoupling_pct and round(d.decoupling_pct, 1)}% · "
              f"{d.label} · 패시브 VDOT 제외 {d.excluded_from_vdot}")
        print(f"     vdot {out.delta.vdot_before:.2f} → {out.delta.vdot_after:.2f} ({out.delta.passive_method}) | flags {list(out.delta.flags)}")
        print(f"     rows: run_records/segments({len(out.segments_actual)})/compliance/condition/metrics + snapshots {[s.source_kind for s in out.snapshots]} "
              f"+ run_reports + runner_state_current | report.ready {report_ready_payload(out)}")
    rep = json_ready(out.report.to_row()["report_json"])
    rep["splits"] = rep["splits"][:2] + ["…"]
    print("\nreport_json (시나리오3):")
    print(json.dumps(rep, ensure_ascii=False, indent=1))
    print("\nrunner_state_current.state_json 키:", list(out.current.state_json.keys()))
    print(f"model_versions: algo_version {ALGO_VERSION} config_hash {config_hash(cfg)}")


if __name__ == "__main__":
    main()

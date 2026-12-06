"""합성 데이터 생성기 — 데모·테스트 전용. 스펙 §10 러너 A/B/C 프로필, 1Hz 시계열, 합성 워치 스트림(부록 A2)."""

from __future__ import annotations

import math
from datetime import date, datetime, timedelta
from typing import Any, Sequence

from .core.formulas import fit_line, hrmax_tanaka, vo2_at_speed
from .schemas import (
    Confidence,
    HrVo2Baseline,
    Pause,
    Prescription,
    RunKind,
    RunRecord,
    RunnerState,
    Sample,
    Tier,
    UserProfile,
)

# 세그먼트: (duration_s, speed_mps, hr) — hr는 None | int | (start, end) 선형 램프
SynthSegment = tuple[float, float, "int | tuple[int, int] | None"]


def synth_samples(segments: Sequence[SynthSegment]) -> tuple[Sample, ...]:
    """1Hz 샘플. t=0에서 시작, 누적 거리는 각 초의 속도로 적분."""
    samples = [Sample(0.0, 0.0, _hr_at(segments[0][2], 0.0) if segments else None)]
    t, d = 0.0, 0.0
    for duration_s, speed, hr in segments:
        n = int(round(duration_s))
        for k in range(1, n + 1):
            t += 1.0
            d += speed
            samples.append(Sample(t, d, _hr_at(hr, k / n)))
    return tuple(samples)


def _hr_at(hr: "int | tuple[int, int] | None", frac: float) -> int | None:
    if hr is None:
        return None
    if isinstance(hr, tuple):
        a, b = hr
        return int(round(a + (b - a) * frac))
    return int(hr)


def make_run(run_id: str, kind: RunKind, started_at: datetime, segments: Sequence[SynthSegment], *,
             rpe: float | None = None, prescription_id: str | None = None, effort_start_s: float = 0.0,
             pauses: Sequence[Pause] = (), user_id: str = "runner-a") -> RunRecord:
    """벽시계 1Hz 시계열에서 RunRecord. ``duration_s``는 활동 시간(pauses 제외), ``elapsed_s``는 벽시계."""
    samples = synth_samples(segments)
    wall = samples[-1].t_s
    paused = sum(p.seconds for p in pauses)
    return RunRecord(
        run_id=run_id, user_id=user_id, kind=kind, started_at=started_at,
        duration_s=wall - paused, distance_m=samples[-1].dist_m, samples=samples, pauses=tuple(pauses),
        rpe_cr10=rpe, prescription_id=prescription_id, effort_start_s=effort_start_s, elapsed_s=wall,
    )


# ---------------------------------------------------------------- 러너 A (§10)

RUNNER_A_PROFILE = UserProfile(user_id="runner-a", age=34, height_cm=175, weight_kg=72, created_at=date(2026, 9, 1))


def runner_a_tests(start: date = date(2026, 9, 1), *, with_hr: bool = True) -> list[RunRecord]:
    """R1 20분 2.9km(평균심박 148, 5분 이후), R2 6분 1,380m, R3 12분 2,600m(최고심박 188). 워밍업·쿨다운 포함."""
    def at(day: int, hour: int = 7) -> datetime:
        return datetime.combine(start + timedelta(days=day), datetime.min.time()) + timedelta(hours=hour)

    hr = (lambda v: v) if with_hr else (lambda v: None)
    easy_speed = 2900.0 / 1200.0
    r1 = make_run("A-R1", RunKind.TEST_EASY20, at(0), [
        (300, easy_speed, hr((118, 148))), (900, easy_speed, hr(148)),
    ], rpe=3)
    r2 = make_run("A-R2", RunKind.TEST_6MIN, at(3), [
        (600, 2.2, hr((110, 140))), (360, 1380.0 / 360.0, hr((160, 182))), (300, 2.0, hr((170, 130))),
    ], rpe=9, effort_start_s=600)
    r3 = make_run("A-R3", RunKind.TEST_12MIN, at(6), [
        (600, 2.2, hr((110, 140))), (660, 2600.0 / 720.0, hr((160, 186))), (60, 2600.0 / 720.0, hr(188)),
        (300, 2.0, hr((175, 130))),
    ], rpe=9, effort_start_s=600)
    return [r1, r2, r3]


def runner_a_baseline(hrmax: int = 188) -> HrVo2Baseline:
    """§4.3-⑤ 앵커: (188, VO2@12분 페이스), (148, VO2@6:54/km)."""
    vo2_12 = vo2_at_speed(2600.0 / 12.0)
    vo2_easy = vo2_at_speed(2900.0 / 20.0)
    a, b = fit_line([(hrmax, vo2_12), (148.0, vo2_easy)])
    return HrVo2Baseline(a, b, hrmax, (float(hrmax), vo2_12), (148.0, vo2_easy))


def synthetic_state(*, user_id: str, vdot: float, hrmax: int, longest_30d_km: float, weekly_km_prev: float,
                    weekly_km_cur: float = 0.0, age: float = 34, baseline: HrVo2Baseline | None = None,
                    last_test_at: date = date(2026, 9, 7)) -> RunnerState:
    """세션 빌더·사후 처리 검증용 상태. §10의 "longest_30d=5.0km, weekly_prev=15km 가정"을 그대로 만든다."""
    return RunnerState(
        user_id=user_id, vdot=vdot, vdot_band=(vdot - 1.5, vdot + 1.5), vdot_calib=vdot,
        hrmax_pred=hrmax_tanaka(age), hrmax=hrmax, hrmax_obs=hrmax, hr_vo2_baseline=baseline,
        longest_30d_km=longest_30d_km, weekly_km_prev=weekly_km_prev, weekly_km_cur=weekly_km_cur,
        comfortable_km=2.9, tier=Tier.INTERMEDIATE, confidence=Confidence.HIGH,
        last_test_at=last_test_at, next_test_due_at=last_test_at + timedelta(days=28), last_run_at=last_test_at,
    )


def runner_a_state() -> RunnerState:
    return synthetic_state(user_id="runner-a", vdot=40.1, hrmax=188, longest_30d_km=5.0, weekly_km_prev=15.0,
                           baseline=runner_a_baseline())


def runner_b_state() -> RunnerState:
    """입문 B (VDOT 32, HRmax 178, longest 3.0, weekly 8)."""
    return synthetic_state(user_id="runner-b", vdot=32.0, hrmax=178, longest_30d_km=3.0, weekly_km_prev=8.0)


def runner_c_state() -> RunnerState:
    """숙련 C (VDOT 50, HRmax 185, longest 15.0, weekly 40)."""
    return synthetic_state(user_id="runner-c", vdot=50.0, hrmax=185, longest_30d_km=15.0, weekly_km_prev=40.0)


# ---------------------------------------------------------------- 합성 워치 스트림 (부록 A2 `synth_watch_messages` 포팅)

FIXTURE_START_MS = 1_789_000_000_000


def synth_watch_messages(prescription: Prescription, baseline: HrVo2Baseline, *, hr_offset_bpm: float = 0.0,
                         t_seg_pace_shift: float = 0.0, user_pause: tuple[int | None, int] = (None, 0),
                         auto_pause: tuple[int | None, int] = (None, 0), start_ms: int = FIXTURE_START_MS,
                         session_id: str = "run-fixture") -> list[dict[str, Any]]:
    """1초 간격 워치 메시지. PREPARING 5s → USER_STARTING 3s → ACTIVE(처방 세그먼트 순서) → ENDING → ENDED.

    ``hr_offset_bpm``: 기대 심박 대비 오프셋(컨디션). ``t_seg_pace_shift``: T 세그먼트 속도 배율(+0.02 = 2% 빠르게).
    ``user_pause``/``auto_pause``: (활동 n초 시점, 지속 초). 계획 페이스는 참조 구현처럼 초 단위로 반올림한다.
    """
    a, b = baseline.a, baseline.b
    msgs: list[dict[str, Any]] = []
    seq = 0
    t = start_ms
    dist = 0.0
    hr = 90.0

    def push(state: str, speed: float | None = None, hr_val: float | None = None) -> None:
        nonlocal seq, t
        pace = 1000.0 / speed if speed else None
        msgs.append({
            "sessionId": session_id, "sequence": seq, "sentAt": t + 100,
            "heartRate": {"value": int(round(hr_val)), "sampledAt": t} if hr_val is not None else None,
            "pace": {"secondsPerKm": round(pace), "sampledAt": t - 200} if pace else None,
            "speed": {"metersPerSecond": round(speed, 2), "sampledAt": t - 200} if speed else None,
            "distance": {"meters": round(dist, 1), "calculatedAt": t},
            "state": state,
        })
        seq += 1
        t += 1000

    for _ in range(5):
        push("PREPARING", hr_val=88)
    for _ in range(3):
        push("USER_STARTING", hr_val=92)
    elapsed_active = 0
    for sg in prescription.segments:
        speed = 1000.0 / round(sg.pace_sec_km)
        if sg.label == "T":
            speed *= (1.0 + t_seg_pace_shift)
        target_hr = (vo2_at_speed(speed * 60.0) - a) / b + hr_offset_bpm
        for sec in range(int(round(sg.minutes * 60))):
            hr += (target_hr - hr) * (1.0 - math.exp(-1.0 / 30.0))  # 30초 시간상수 지연
            dist += speed
            push("ACTIVE", speed, hr + (1 if sec % 7 == 0 else -1))
            elapsed_active += 1
            for kind, (at, dur) in (("USER", user_pause), ("AUTO", auto_pause)):
                if at is not None and elapsed_active == at:
                    push(f"{kind}_PAUSING", None, hr)
                    for _ in range(dur):
                        hr += (95.0 - hr) * 0.05
                        push(f"{kind}_PAUSED", None, hr)
                    push(f"{kind}_RESUMING", None, hr)
    push("ENDING", None, hr)
    push("ENDED", None, hr)
    return msgs


def runner_a_watch_scenarios(prescription: Prescription) -> dict[str, tuple[list[dict[str, Any]], float]]:
    """§10 어댑터·컴플라이언스·상태 지표 픽스처 3개: 이름 → (메시지, RPE)."""
    baseline = runner_a_baseline()
    s1 = synth_watch_messages(prescription, baseline, hr_offset_bpm=6, t_seg_pace_shift=0.02,
                              user_pause=(23 * 60 + 30, 45), auto_pause=(5 * 60, 20), session_id="run-s1")
    s2 = synth_watch_messages(prescription, baseline, session_id="run-s2")
    s3 = synth_watch_messages(prescription, baseline, hr_offset_bpm=12, t_seg_pace_shift=-0.08, session_id="run-s3")
    s3 = [m for m in s3 if m["sequence"] < 8 + 20 * 60]  # 20분에 스트림 절단
    return {"s1_fast_t_pauses": (s1, 6), "s2_as_planned": (s2, 5), "s3_slow_truncated": (s3, 9)}

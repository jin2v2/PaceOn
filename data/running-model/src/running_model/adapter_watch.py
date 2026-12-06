"""§2.5 워치 어댑터 — 갤럭시 워치 앱 메시지 스트림(+폰 이벤트) → RunRecord. 순수 함수.

메시지 형식:
  { sessionId, sequence, sentAt, heartRate{value, sampledAt}|null, pace{secondsPerKm, sampledAt}|null,
    speed{metersPerSecond, sampledAt}|null, distance{meters, calculatedAt}|null, state }
state ∈ PREPARING, USER_STARTING, ACTIVE, USER_PAUSING, USER_PAUSED, USER_RESUMING,
        AUTO_PAUSING, AUTO_PAUSED, AUTO_RESUMING, ENDING, ENDED

상태 규칙(4부류): 세션 전(pre_run_hr만) · ACTIVE(유일한 운동 시간) · 일시정지(첫 *_PAUSING부터 다음 ACTIVE 직전까지 1개)
· 세션 후(첫 ENDING = session_end, 이후 무시). 규칙이 바뀌면 원문(A층)에서 이 함수로 재생한다.

필드별 복사본 [H, 스펙 외]: 실기기 스트림은 메트릭이 갱신될 때마다 메시지를 내보내며, 갱신되지 않은 필드는 직전 객체를
(sampledAt/calculatedAt 포함) 그대로 복사한다. 심박은 ``hr_stale``, 거리는 ``dist_stale``(위치 관측 아님, 보간 대상),
속도·페이스 복사본은 None. 모든 필드가 복사본인 메시지는 전송 중복으로 보고 버린다(``duplicate_messages_dropped:N``).
거리가 복사본인 메시지의 대표 시각은 새 측정이 있는 필드의 sampledAt 최댓값이다. 거리 객체가 없는(null) ACTIVE 메시지도
새 거리 관측이 아니므로 복사본과 같게 ``dist_stale`` 로 둔다. 직전 거리를 그 시각의 관측으로 두면 거리가 계단처럼 멈췄다
뛰어 8 m/s 필터가 실제로 달린 증가분을 지운다.

꼬리 공백 [H, 스펙 외]: 마지막 ACTIVE 샘플과 첫 ENDING 사이(실기기에서 최대 30초대)를 버리지 않는다. ENDING 의 거리·시각을
마지막 관측 샘플로 붙이고, 그 구간의 거리 증가가 정지 판정 속도(GPS_STILL_SPEED_MPS)×공백보다 크면 활동, 아니면
GPS_STILL_S 이상일 때 자동 일시정지로 기록한다. ENDING 에 거리가 없으면 마지막 속도로 외삽(``tail_extrapolated``).
공백이 GPS_STILL_S 를 넘으면 ``trailing_gap:Ns``. 새 정보가 없는 짧은 꼬리(합성 픽스처의 1초)는 샘플을 만들지 않는다.
"""

from __future__ import annotations

import statistics
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from typing import Any, Mapping, Sequence

from .config import DEFAULT_CONFIG, Config
from .quality import hr_coverage
from .schemas import AdapterError, Device, Pause, PhoneEvent, Quality, RunKind, RunRecord, Sample

PRE_STATES = frozenset({"PREPARING", "USER_STARTING"})
PAUSE_STATES = frozenset({"USER_PAUSING", "USER_PAUSED", "USER_RESUMING",
                          "AUTO_PAUSING", "AUTO_PAUSED", "AUTO_RESUMING"})
END_STATES = frozenset({"ENDING", "ENDED"})
SEGMENT_EVENT_TYPES = frozenset({"segment_start", "segment_end", "user_skip_segment", "user_end_early",
                                 "app_background", "app_foreground"})


@dataclass(frozen=True)
class SessionMeta:
    """스트림에 없는 세션 메타. 세션 시작 메시지(§12 미결)가 생기면 그 값으로 채운다."""

    user_id: str
    kind: RunKind = RunKind.DAILY
    tz_offset_min: int = 0
    prescription_id: str | None = None
    rpe_cr10: float | None = None
    device: Device = field(default_factory=Device)
    effort_start_s: float = 0.0


def message_time_ms(m: Mapping[str, Any]) -> int:
    """메시지 대표 시각: distance.calculatedAt → heartRate.sampledAt → sentAt."""
    dist = m.get("distance")
    if dist and dist.get("calculatedAt") is not None:
        return int(dist["calculatedAt"])
    hr = m.get("heartRate")
    if hr and hr.get("sampledAt") is not None:
        return int(hr["sampledAt"])
    return int(m["sentAt"])


def local_datetime(epoch_ms: int, tz_offset_min: int) -> datetime:
    """UTC epoch ms → 사용자 로컬 naive datetime."""
    utc = datetime.fromtimestamp(epoch_ms / 1000.0, tz=timezone.utc)
    return (utc + timedelta(minutes=tz_offset_min)).replace(tzinfo=None)


def adapt_watch_stream(messages: Sequence[Mapping[str, Any]], meta: SessionMeta,
                       phone_events: Sequence[Mapping[str, Any]] = (),
                       cfg: Config = DEFAULT_CONFIG) -> RunRecord:
    """메시지 스트림 → RunRecord. ACTIVE 샘플이 하나도 없으면 AdapterError.

    ``phone_events``: 저장 형식 ``{t_ms, type, segment_idx, payload}``. 활동 시간축으로 변환해 RunRecord.events에 넣는다.
    """
    ordered = sorted(messages, key=lambda m: m["sequence"])
    flags: set[str] = set()
    # (t_ms, dist, speed, hr, hr_stale, dist_stale)
    raw_samples: list[tuple[int, float, float | None, int | None, bool, bool]] = []
    pauses_ms: list[tuple[int, int, str]] = []
    pause_open: tuple[int, str] | None = None
    pause_start_dist: float | None = None
    session_start: int | None = None
    session_end: int | None = None
    pre_run_hr: list[float] = []
    last_hr_sampled_at: int | None = None
    last_hr: int | None = None
    last_hr_t: int | None = None
    last_dist: float | None = None
    last_dist_calc_at: int | None = None
    last_speed_sampled_at: int | None = None
    last_pace_sampled_at: int | None = None
    seq_prev: int | None = None
    seq_gaps = 0
    hr_total = hr_valid = hr_new = 0  # 심박 필드 수 / 유효 새 측정 / 새 측정(stale 제외)
    dup_dropped = 0
    time_reversed = False
    run_id = str(ordered[0]["sessionId"]) if ordered else ""

    for i, m in enumerate(ordered):
        seq = int(m["sequence"])
        if seq_prev is not None and seq > seq_prev + 1:
            seq_gaps += seq - seq_prev - 1
        seq_prev = seq
        state = m.get("state")

        if state in PRE_STATES:
            hr = m.get("heartRate")
            if hr and hr.get("value") is not None:
                pre_run_hr.append(float(hr["value"]))
            continue
        if state in END_STATES and session_start is None:
            # 실기기: 첫 샘플이 이전 세션의 잔여 상태(ENDING)로 찍혀 오는 경우가 있다. 시작 전의 종료는 의미가 없으니
            # 세션 전 메시지처럼 다룬다 (pause_before_active_ignored 와 같은 원칙) [H, 스펙 외]
            flags.add("end_before_active_ignored")
            hr = m.get("heartRate")
            if hr and hr.get("value") is not None:
                pre_run_hr.append(float(hr["value"]))
            continue
        if state in END_STATES:
            session_end = message_time_ms(m)
            if raw_samples:
                # 꼬리 공백 [H, 스펙 외]: 마지막 ACTIVE 샘플 ~ ENDING 사이를 버리지 않는다. ENDING 이 들고 온 거리·시각을
                # 마지막 관측으로 쓰고, 그 구간에 움직였는지(거리 증가 > 정지 판정 속도 × 공백)로 활동/정지를 가른다.
                last_t, last_d = raw_samples[-1][0], raw_samples[-1][1]
                gap_s = (session_end - last_t) / 1000.0
                end_field = m.get("distance")
                end_dist = float(end_field["meters"]) if end_field and end_field.get("meters") is not None else None
                if end_dist is None and gap_s >= cfg.GPS_STILL_S:  # 거리 없는 ENDING: 공백이 유의미할 때만 외삽
                    ref_speed = next((r[2] for r in reversed(raw_samples) if r[2] is not None), None)
                    if ref_speed is not None:
                        end_dist = last_d + ref_speed * gap_s
                        flags.add("tail_extrapolated")
                if end_dist is not None and end_dist < last_d:
                    end_dist = last_d
                if gap_s > cfg.GPS_STILL_S:
                    flags.add(f"trailing_gap:{gap_s:.0f}s")
                moved = end_dist is not None and gap_s > 0 and (end_dist - last_d) > cfg.GPS_STILL_SPEED_MPS * gap_s
                tail_dist = end_dist if end_dist is not None else last_d
                if pause_open is not None:  # 일시정지 중 종료: 정지를 ENDING 까지 닫고 최종 거리만 반영
                    pauses_ms.append((pause_open[0], session_end, pause_open[1]))
                    pause_open = None
                    raw_samples.append((session_end, tail_dist, None, None, False, False))
                elif moved:
                    raw_samples.append((session_end, tail_dist, None, None, False, False))
                elif gap_s >= cfg.GPS_STILL_S:  # 움직이지 않은 긴 꼬리 = 러너가 멈춤 → 자동 일시정지
                    pauses_ms.append((last_t, session_end, "auto"))
                    raw_samples.append((session_end, tail_dist, None, None, False, False))
                elif end_dist is not None and end_dist > last_d:
                    raw_samples.append((session_end, tail_dist, None, None, False, False))
                # 그 외(짧은 꼬리 + 새 거리 없음)는 붙일 정보가 없다
                last_dist = max(last_dist or 0.0, tail_dist)
            if any(x.get("state") == "ACTIVE" for x in ordered[i + 1:]):
                flags.add("active_after_end_ignored")
            break
        if state in PAUSE_STATES:
            if session_start is None:
                flags.add("pause_before_active_ignored")
                continue
            if pause_open is None:
                pause_open = (message_time_ms(m), "user" if state.startswith("USER") else "auto")
                pause_start_dist = last_dist
            dist = m.get("distance")
            if dist and pause_start_dist is not None and dist["meters"] > pause_start_dist + cfg.ADAPTER_PAUSE_DIST_GROW_M:
                flags.add("distance_increased_while_paused")
            continue
        if state != "ACTIVE":
            flags.add(f"unknown_state:{state}")
            continue

        # ---- ACTIVE ----
        # 필드별 "새 측정" 판정: 같은 sampledAt/calculatedAt 이 반복되면 직전 값의 복사본이다 (심박의 hr_stale 과 같은 개념).
        dist_field = m.get("distance")
        dist_calc_at = (int(dist_field["calculatedAt"])
                        if dist_field and dist_field.get("calculatedAt") is not None else None)
        dist_stale = dist_field is None or (dist_calc_at is not None and dist_calc_at == last_dist_calc_at)
        hr_field = m.get("heartRate")
        hr_present = bool(hr_field) and hr_field.get("value") is not None
        hs_raw = int(hr_field["sampledAt"]) if hr_present and hr_field.get("sampledAt") is not None else None
        speed_field = m.get("speed")
        speed_at = int(speed_field["sampledAt"]) if speed_field and speed_field.get("sampledAt") is not None else None
        pace_field = m.get("pace")
        pace_at = int(pace_field["sampledAt"]) if pace_field and pace_field.get("sampledAt") is not None else None
        speed_stale = speed_at is not None and speed_at == last_speed_sampled_at
        pace_stale = pace_at is not None and pace_at == last_pace_sampled_at

        if not dist_stale:
            t_ms = message_time_ms(m)
        else:
            # 거리가 복사본이면 대표 시각은 새 측정이 있는 필드에서만 고른다. 전부 복사본 = 전송 중복 → 버린다.
            cands = [t for t, new in ((hs_raw, hs_raw is not None and hs_raw != last_hr_sampled_at),
                                      (pace_at, pace_at is not None and not pace_stale),
                                      (speed_at, speed_at is not None and not speed_stale)) if new]
            if hr_present and hs_raw is None:
                cands.append(int(m["sentAt"]))
            if not cands:
                dup_dropped += 1
                continue
            t_ms = max(cands)
        if dist_calc_at is not None:
            last_dist_calc_at = dist_calc_at
        if speed_at is not None:
            last_speed_sampled_at = speed_at
        if pace_at is not None:
            last_pace_sampled_at = pace_at
        if raw_samples and t_ms < raw_samples[-1][0]:
            time_reversed = True
        if session_start is None:
            session_start = t_ms
        if pause_open is not None:
            pauses_ms.append((pause_open[0], t_ms, pause_open[1]))
            pause_open = None

        if dist_stale:
            dist = last_dist if last_dist is not None else 0.0
        else:
            dist = float(dist_field["meters"]) if dist_field and dist_field.get("meters") is not None else (last_dist or 0.0)
            if last_dist is not None and dist < last_dist - 1.0:
                flags.add("distance_non_monotonic")
        last_dist = max(dist, last_dist or 0.0)

        speed = (float(speed_field["metersPerSecond"])
                 if speed_field and speed_field.get("metersPerSecond") is not None and not speed_stale else None)
        pace = (float(pace_field["secondsPerKm"])
                if pace_field and pace_field.get("secondsPerKm") is not None and not pace_stale else None)
        if speed is not None and speed > cfg.GPS_SPEED_MAX_MPS:
            speed = None
            flags.add("speed_artifact")
        if speed and pace and abs(1000.0 / speed - pace) / pace > cfg.ADAPTER_PACE_SPEED_MISMATCH:
            flags.add("pace_speed_mismatch")

        hr_val: int | None = None
        stale = False
        if hr_present:
            hr_total += 1
            hv = int(hr_field["value"])
            hs = hs_raw if hs_raw is not None else t_ms
            if hs == last_hr_sampled_at:
                stale = True  # 새 측정 아님
            elif not (cfg.HR_MIN < hv < cfg.HR_MAX):
                flags.add("hr_out_of_range")
            elif (last_hr is not None and last_hr_t is not None
                  and abs(hv - last_hr) / max(1e-3, (hs - last_hr_t) / 1000.0) > cfg.HR_JUMP_MAX_BPM_S):
                flags.add("hr_jump")
            else:
                hr_val = hv
                hr_valid += 1
            if not stale:
                hr_new += 1
            last_hr_sampled_at = hs
            if hr_val is not None:
                last_hr, last_hr_t = hv, hs
        raw_samples.append((t_ms, last_dist, speed, hr_val, stale, dist_stale))

    if session_start is None or not raw_samples:
        raise AdapterError(f"{run_id}: no ACTIVE samples ({sorted(flags)})")
    if dup_dropped:
        flags.add(f"duplicate_messages_dropped:{dup_dropped}")
    if time_reversed:  # 안전장치: 다른 기기가 필드 시각을 뒤섞어 보내면 시간순으로 재정렬한다 (이 픽스처·합성에서는 0건)
        raw_samples.sort(key=lambda r: r[0])
        session_start = raw_samples[0][0]
        flags.add("time_reversal_reordered")
    if pause_open is not None:  # 일시정지 중 스트림 종료
        pauses_ms.append((pause_open[0], raw_samples[-1][0], pause_open[1]))
    if session_end is None:
        session_end = raw_samples[-1][0]
        flags.add("session_truncated")
    if ordered and seq_gaps / max(1, len(ordered)) > cfg.ADAPTER_SEQ_GAP_FLAG_RATIO:
        flags.add("transport_quality_low")

    pauses = tuple(sorted(
        (Pause((s - session_start) / 1000.0, (e - session_start) / 1000.0, kind) for s, e, kind in pauses_ms),
        key=lambda p: p.start_s,
    ))

    def active_of(t_ms: int) -> float:
        t_s = (t_ms - session_start) / 1000.0
        paused = sum(min(p.end_s, t_s) - p.start_s for p in pauses if p.start_s < t_s)
        return t_s - paused

    samples = tuple(
        Sample(t_s=(t_ms - session_start) / 1000.0, dist_m=dist, hr=hr, t_active_s=active_of(t_ms),
               speed_mps=speed, hr_stale=stale, dist_stale=ds)
        for t_ms, dist, speed, hr, stale, ds in raw_samples
    )
    # 심박 품질 = 유효성(유효 / 새 측정) AND 시간 커버리지. quality.clean_hr 과 같은 정의 [H, 스펙 외]
    if hr_total == 0:
        hr_quality = Quality.NONE
    else:
        validity = hr_valid / hr_new if hr_new else 0.0
        hr_quality = (Quality.OK
                      if validity >= cfg.HR_VALID_RATIO_MIN and hr_coverage(samples, cfg) >= cfg.HR_COVERAGE_MIN
                      else Quality.LOW)
    events = tuple(
        PhoneEvent(type=str(e["type"]), t_active_s=active_of(int(e["t_ms"])),
                   idx=e.get("segment_idx"), payload=e.get("payload"))
        for e in sorted(phone_events, key=lambda e: e["t_ms"])
        if e.get("type") in SEGMENT_EVENT_TYPES
    )
    return RunRecord(
        run_id=run_id,
        user_id=meta.user_id,
        kind=meta.kind,
        started_at=local_datetime(session_start, meta.tz_offset_min),
        duration_s=samples[-1].t_active_s or 0.0,
        distance_m=samples[-1].dist_m,
        samples=samples,
        pauses=pauses,
        rpe_cr10=meta.rpe_cr10,
        prescription_id=meta.prescription_id,
        effort_start_s=meta.effort_start_s,
        session_start_ms=session_start,
        session_end_ms=session_end,
        tz_offset_min=meta.tz_offset_min,
        elapsed_s=(session_end - session_start) / 1000.0,
        events=events,
        pre_run_hr=statistics.median(pre_run_hr) if pre_run_hr else None,
        device=meta.device,
        hr_quality=hr_quality,
        flags=tuple(sorted(flags)),
    )

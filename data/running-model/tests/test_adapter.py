"""§2.5 워치 어댑터 — 부록 A2 픽스처(시나리오 1·3)와 상태 규칙 경계 케이스."""

from __future__ import annotations

import json
import unittest
from pathlib import Path

from running_model.adapter_watch import SessionMeta, adapt_watch_stream, message_time_ms
from running_model.config import DEFAULT_CONFIG as cfg
from running_model.fixtures import FIXTURE_START_MS, runner_a_state, runner_a_watch_scenarios
from running_model.quality import clean_gps
from running_model.schemas import AdapterError, Quality, RunKind
from running_model.session_builder import build_session

META = SessionMeta(user_id="runner-a", kind=RunKind.DAILY, tz_offset_min=540, prescription_id="p1", rpe_cr10=6)


def scenarios():
    rx = build_session(30, "Z4", runner_a_state(), cfg, prescription_id="p1")
    return rx, runner_a_watch_scenarios(rx)


class FixtureScenarioTest(unittest.TestCase):
    def test_scenario1_fast_t_with_pauses(self) -> None:
        _, sc = scenarios()
        msgs, _ = sc["s1_fast_t_pauses"]
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertAlmostEqual(run.elapsed_s, 1869.0)
        self.assertAlmostEqual(run.duration_s, 1799.0)
        self.assertAlmostEqual(run.distance_m, 5243.1, delta=0.1)
        self.assertEqual(run.hr_quality, Quality.OK)
        self.assertEqual(run.pre_run_hr, 88.0)
        self.assertEqual(run.flags, ())
        self.assertEqual([(p.type, round(p.seconds)) for p in run.pauses], [("auto", 22), ("user", 47)])
        self.assertAlmostEqual(run.pauses[0].start_s, 300.0)   # 활동 5분 시점
        self.assertEqual(run.session_start_ms, FIXTURE_START_MS + 8000)  # PREPARING 5s + USER_STARTING 3s 뒤 첫 ACTIVE
        self.assertEqual(run.started_at.isoformat(), "2026-09-10T09:26:48")  # UTC 00:26:48 + 540분
        self.assertEqual(len(run.samples), 1800)
        self.assertAlmostEqual(run.samples[-1].t_active_s, 1799.0)
        self.assertAlmostEqual(run.samples[-1].t_s, 1868.0)  # 마지막 ACTIVE 샘플. ENDING(1869)은 세션 끝
        self.assertTrue(all(s.speed_mps is not None for s in run.samples))
        self.assertEqual(run.prescription_id, "p1")
        self.assertEqual(run.rpe_cr10, 6)

    def test_scenario3_truncated_stream(self) -> None:
        _, sc = scenarios()
        msgs, _ = sc["s3_slow_truncated"]
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertEqual(run.flags, ("session_truncated",))
        self.assertAlmostEqual(run.duration_s, 1199.0)
        self.assertEqual(run.session_end_ms, run.session_start_ms + 1199_000)


class StateRuleTest(unittest.TestCase):
    def _msg(self, seq: int, state: str, t_ms: int, *, hr: int | None = 150, hr_at: int | None = None,
             dist: float | None = None, speed: float | None = 3.0, pace: float | None = None) -> dict:
        m = {"sessionId": "r", "sequence": seq, "sentAt": t_ms + 100, "state": state,
             "heartRate": None if hr is None else {"value": hr, "sampledAt": hr_at if hr_at is not None else t_ms},
             "speed": None if speed is None else {"metersPerSecond": speed, "sampledAt": t_ms},
             "pace": None if pace is None else {"secondsPerKm": pace, "sampledAt": t_ms},
             "distance": None if dist is None else {"meters": dist, "calculatedAt": t_ms}}
        return m

    def _active_stream(self, n: int = 30, start: int = 1_000_000) -> list[dict]:
        return [self._msg(i, "ACTIVE", start + i * 1000, dist=3.0 * i) for i in range(n)]

    def test_ending_before_first_active_is_ignored(self) -> None:
        # 실기기: 첫 샘플이 이전 세션 잔여 상태 ENDING 으로 옴 → 세션 전 메시지로 취급, 이후 ACTIVE 가 정상 세션
        msgs = [self._msg(0, "ENDING", 999_000, hr=None, dist=0.0, speed=0.0)] + \
               [self._msg(i, "ACTIVE", 1_000_000 + i * 1000, dist=3.0 * i) for i in range(1, 30)]
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertIn("end_before_active_ignored", run.flags)
        self.assertIn("session_truncated", run.flags)  # 진짜 ENDING 은 없음
        self.assertEqual(run.session_start_ms, 1_001_000)
        self.assertEqual(len(run.samples), 29)

    def test_no_active_raises(self) -> None:
        msgs = [self._msg(0, "PREPARING", 1000), self._msg(1, "ENDING", 2000)]
        with self.assertRaises(AdapterError):
            adapt_watch_stream(msgs, META, cfg=cfg)

    def test_pause_before_active_is_ignored_and_flagged(self) -> None:
        msgs = [self._msg(0, "USER_PAUSED", 0)] + [self._msg(i, "ACTIVE", 1000 * i, dist=3.0 * i) for i in range(1, 30)]
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertIn("pause_before_active_ignored", run.flags)
        self.assertIn("session_truncated", run.flags)
        self.assertEqual(run.pauses, ())

    def test_sequence_gaps_flag_transport(self) -> None:
        msgs = self._active_stream(30)
        msgs = [m for m in msgs if m["sequence"] % 10 != 3]  # 10% 유실
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertIn("transport_quality_low", run.flags)

    def test_stale_and_artifact_hr(self) -> None:
        msgs = self._active_stream(30)
        base = message_time_ms(msgs[5])
        msgs[6] = self._msg(6, "ACTIVE", base + 1000, hr=150, hr_at=base, dist=18.0)      # 같은 sampledAt → stale
        msgs[10] = self._msg(10, "ACTIVE", base + 5000, hr=250, dist=30.0)                # 범위 밖
        msgs[15] = self._msg(15, "ACTIVE", base + 10000, hr=190, dist=45.0)               # 40bpm/s 점프
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertTrue(run.samples[6].hr_stale)
        self.assertIsNone(run.samples[6].hr)
        self.assertIsNone(run.samples[10].hr)
        self.assertIsNone(run.samples[15].hr)
        self.assertIn("hr_out_of_range", run.flags)
        self.assertIn("hr_jump", run.flags)
        self.assertEqual(run.hr_quality, Quality.OK)  # 27/30 = 90%

    def test_hr_quality_low_and_none(self) -> None:
        msgs = self._active_stream(30)
        for m in msgs[:10]:
            m["heartRate"] = {"value": 30, "sampledAt": message_time_ms(m)}  # 범위 밖 33%
        self.assertEqual(adapt_watch_stream(msgs, META, cfg=cfg).hr_quality, Quality.LOW)
        for m in msgs:
            m["heartRate"] = None
        self.assertEqual(adapt_watch_stream(msgs, META, cfg=cfg).hr_quality, Quality.NONE)

    def test_distance_and_speed_flags(self) -> None:
        msgs = self._active_stream(30)
        msgs[12]["distance"]["meters"] = 20.0                       # 역행(36 → 20)
        msgs[20]["speed"]["metersPerSecond"] = 9.5                  # 아티팩트
        msgs[25]["pace"] = {"secondsPerKm": 400, "sampledAt": 0}    # 1000/3 = 333 vs 400 → 불일치
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        for f in ("distance_non_monotonic", "speed_artifact", "pace_speed_mismatch"):
            self.assertIn(f, run.flags)
        self.assertIsNone(run.samples[20].speed_mps)
        self.assertGreaterEqual(run.samples[12].dist_m, run.samples[11].dist_m)  # 단조 유지

    def test_pause_closes_on_next_active_and_events_converted(self) -> None:
        start = 1_000_000
        msgs = [self._msg(i, "ACTIVE", start + i * 1000, dist=3.0 * i) for i in range(10)]
        msgs += [self._msg(10, "USER_PAUSING", start + 10_000, dist=27.0, speed=None)]
        msgs += [self._msg(11 + k, "USER_PAUSED", start + 11_000 + k * 1000, dist=27.0, speed=None) for k in range(5)]
        msgs += [self._msg(16, "USER_RESUMING", start + 16_000, dist=27.0, speed=None)]
        msgs += [self._msg(17 + k, "ACTIVE", start + 17_000 + k * 1000, dist=27.0 + 3.0 * (k + 1)) for k in range(10)]
        msgs += [self._msg(27, "ENDING", start + 27_000, speed=None), self._msg(28, "ENDED", start + 28_000, speed=None)]
        events = [{"t_ms": start + 20_000, "type": "segment_start", "segment_idx": 1},
                  {"t_ms": start + 3_000, "type": "app_background", "segment_idx": None}]
        run = adapt_watch_stream(msgs, META, events, cfg=cfg)
        self.assertEqual([(p.type, p.start_s, p.end_s) for p in run.pauses], [("user", 10.0, 17.0)])
        self.assertAlmostEqual(run.duration_s, 26.0 - 7.0)
        self.assertAlmostEqual(run.elapsed_s, 27.0)
        self.assertEqual(run.session_end_ms, start + 27_000)
        self.assertEqual([e.type for e in run.events], ["app_background", "segment_start"])
        self.assertAlmostEqual(run.events[1].t_active_s, 20.0 - 7.0)
        self.assertEqual(run.events[1].idx, 1)
        self.assertEqual(run.flags, ())

    def test_active_after_end_is_ignored(self) -> None:
        msgs = self._active_stream(20)
        t = message_time_ms(msgs[-1])
        msgs += [self._msg(20, "ENDING", t + 1000, speed=None), self._msg(21, "ACTIVE", t + 2000, dist=100.0)]
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertIn("active_after_end_ignored", run.flags)
        self.assertEqual(len(run.samples), 20)


    def _with_hr_only_message(self, base: int = 1_000_000, hr_at_offset: int = 400) -> list[dict]:
        """1Hz 위치 스트림 사이에 실기기형 심박 전용 메시지(거리·속도 객체는 직전 복사본)를 끼운다."""
        msgs = self._active_stream(10, start=base)
        hr_only = {"sessionId": "r", "sequence": 0, "sentAt": base + 5000 + hr_at_offset, "state": "ACTIVE",
                   "heartRate": {"value": 152, "sampledAt": base + 5000 + hr_at_offset},
                   "speed": dict(msgs[5]["speed"]), "pace": None, "distance": dict(msgs[5]["distance"])}
        msgs = msgs[:6] + [hr_only] + msgs[6:]
        for i, m in enumerate(msgs):
            m["sequence"] = i
        return msgs

    def test_hr_only_message_with_copied_distance_is_dist_stale(self) -> None:
        run = adapt_watch_stream(self._with_hr_only_message(), META, cfg=cfg)
        self.assertEqual(len(run.samples), 11)
        s = run.samples[6]
        self.assertTrue(s.dist_stale)
        self.assertAlmostEqual(s.t_s, 5.4)             # 대표 시각 = 새 측정(심박)의 sampledAt
        self.assertEqual(s.hr, 152)
        self.assertFalse(s.hr_stale)
        self.assertIsNone(s.speed_mps)                 # 복사된 속도는 측정이 아님
        self.assertAlmostEqual(s.dist_m, 15.0)         # 어댑터는 직전 거리 유지, 보간은 clean_gps 가
        self.assertFalse(run.samples[5].dist_stale)
        self.assertAlmostEqual(run.samples[7].t_s, 6.0)
        self.assertNotIn("duplicate_messages_dropped:1", run.flags)
        self.assertNotIn("time_reversal_reordered", run.flags)

    def test_hr_only_message_without_distance_is_dist_stale(self) -> None:
        # 워치가 갱신되지 않은 거리를 복사하지 않고 아예 빼고 보낸 메시지. 직전 거리를 그 시각의 관측으로 두지 않는다.
        msgs = self._with_hr_only_message()
        msgs[6]["distance"] = None
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        s = run.samples[6]
        self.assertTrue(s.dist_stale)
        self.assertAlmostEqual(s.t_s, 5.4)             # 대표 시각 = 새 측정(심박)의 sampledAt
        self.assertEqual(s.hr, 152)
        self.assertAlmostEqual(s.dist_m, 15.0)

    def test_missing_distance_between_updates_keeps_the_full_distance(self) -> None:
        # 실기기형: 초당 여러 메시지 중 1 Hz 거리 갱신이 담긴 메시지만 distance 를 갖는다. 빠진 메시지를 관측으로 보면
        # 0.3초 만에 3 m 가 늘어난 것처럼 보여(10 m/s) 8 m/s 필터가 실제로 달린 증가분을 지운다.
        base = 1_000_000
        msgs: list[dict] = []
        for i in range(120):
            t = base + i * 1000
            msgs.append(self._msg(0, "ACTIVE", t, hr=None, speed=None, dist=3.0 * i))
            msgs.append(self._msg(0, "ACTIVE", t + 400, hr=150 + i % 2, speed=None))
            msgs.append(self._msg(0, "ACTIVE", t + 700, hr=None, speed=3.0))
        for i, m in enumerate(msgs):
            m["sequence"] = i
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        samples, _, quality = clean_gps(run.samples, run.pauses)
        self.assertEqual(quality, Quality.OK)
        self.assertAlmostEqual(samples[-1].dist_m - samples[0].dist_m, 357.0)

    def test_full_duplicate_message_is_dropped_and_flagged(self) -> None:
        msgs = self._active_stream(10)
        dup = {k: (dict(v) if isinstance(v, dict) else v) for k, v in msgs[5].items()}  # 같은 메시지 재전송
        msgs = msgs[:6] + [dup] + msgs[6:]
        for i, m in enumerate(msgs):
            m["sequence"] = i
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertEqual(len(run.samples), 10)
        self.assertIn("duplicate_messages_dropped:1", run.flags)
        self.assertEqual(run.hr_quality, Quality.OK)

    def test_real_device_cadence_hr_quality_ok(self) -> None:
        # 실기기: 위치 메시지 1Hz(심박 객체는 직전 복사본), 심박 전용 메시지는 3초마다(거리 객체는 복사본).
        # 새 측정 대비 유효성 1.0, 10초 창 커버리지 1.0 → OK. 분모가 전체 메시지였다면 20/80 = 0.25 → LOW 였을 값.
        base = 1_000_000
        msgs: list[dict] = []
        last_hr = None
        for i in range(60):
            m = self._msg(0, "ACTIVE", base + i * 1000, hr=None, dist=3.0 * i)
            if last_hr is not None:
                m["heartRate"] = dict(last_hr)  # 위치 메시지는 직전 심박 객체를 그대로 복사해 들고 온다
            msgs.append(m)
            if i % 3 == 0:
                t = base + i * 1000 + 400
                last_hr = {"value": 150 + (i // 3) % 2, "sampledAt": t}
                msgs.append({"sessionId": "r", "sequence": 0, "sentAt": t, "state": "ACTIVE", "heartRate": dict(last_hr),
                             "speed": dict(m["speed"]), "pace": None, "distance": dict(m["distance"])})
        for i, m in enumerate(msgs):
            m["sequence"] = i
        run = adapt_watch_stream(msgs, META, cfg=cfg)
        self.assertEqual(run.hr_quality, Quality.OK)
        self.assertEqual(sum(1 for s in run.samples if s.hr is not None), 20)
        self.assertEqual(sum(1 for s in run.samples if s.hr_stale), 59)  # 첫 위치 메시지만 심박 없음, 나머지 59개는 복사본

    def _stream_with_tail(self, gap_s: int, end_dist: float | None) -> list[dict]:
        """30초 1Hz ACTIVE(3 m/s) 뒤 gap_s 초 공백, 그 다음 ENDING(거리 end_dist)."""
        msgs = self._active_stream(30)
        t_end = 1_000_000 + 29_000 + gap_s * 1000
        msgs.append(self._msg(30, "ENDING", t_end, hr=None, dist=end_dist, speed=None))
        return msgs

    def test_trailing_gap_with_movement_extends_to_ending(self) -> None:
        # 20초 공백 동안 ENDING 거리가 60 m 늘었다(3 m/s) → 활동 시간·거리 모두 ENDING 까지, 일시정지 없음
        run = adapt_watch_stream(self._stream_with_tail(20, 87.0 + 60.0), META, cfg=cfg)
        self.assertAlmostEqual(run.duration_s, 49.0)
        self.assertAlmostEqual(run.distance_m, 147.0)
        self.assertAlmostEqual(run.elapsed_s, 49.0)
        self.assertEqual(run.pauses, ())
        self.assertIn("trailing_gap:20s", run.flags)
        self.assertAlmostEqual(run.samples[-1].t_s, 49.0)

    def test_trailing_gap_without_movement_becomes_auto_pause(self) -> None:
        # 20초 공백 동안 거리 변화 없음 → 러너가 멈춤: 자동 일시정지, 활동 시간은 마지막 샘플까지
        run = adapt_watch_stream(self._stream_with_tail(20, 87.0), META, cfg=cfg)
        self.assertAlmostEqual(run.duration_s, 29.0)
        self.assertAlmostEqual(run.distance_m, 87.0)
        self.assertEqual([(p.type, round(p.seconds)) for p in run.pauses], [("auto", 20)])
        self.assertIn("trailing_gap:20s", run.flags)

    def test_trailing_gap_without_ending_distance_is_extrapolated(self) -> None:
        # 거리 없는 ENDING 의 대표 시각은 sentAt(= t+100ms) → 공백 20.1초, 마지막 속도 3 m/s 로 외삽
        run = adapt_watch_stream(self._stream_with_tail(20, None), META, cfg=cfg)
        self.assertIn("tail_extrapolated", run.flags)
        self.assertAlmostEqual(run.duration_s, 49.1)
        self.assertAlmostEqual(run.distance_m, 87.0 + 3.0 * 20.1, delta=1e-6)

    def test_short_tail_without_new_distance_adds_nothing(self) -> None:
        # 합성 픽스처처럼 ENDING 이 1초 뒤, 거리 같음 → 샘플 추가 없음 (기존 §10 기대값 유지)
        run = adapt_watch_stream(self._stream_with_tail(1, 87.0), META, cfg=cfg)
        self.assertEqual(len(run.samples), 30)
        self.assertAlmostEqual(run.duration_s, 29.0)
        self.assertAlmostEqual(run.elapsed_s, 30.0)
        self.assertEqual(run.pauses, ())

    def test_time_reversal_is_reordered_and_flagged(self) -> None:
        # 심박 시각이 다음 거리 샘플보다 뒤인 기기 → 재정렬 안전장치
        run = adapt_watch_stream(self._with_hr_only_message(hr_at_offset=1200), META, cfg=cfg)
        self.assertIn("time_reversal_reordered", run.flags)
        ts = [s.t_s for s in run.samples]
        self.assertEqual(ts, sorted(ts))
        self.assertEqual(len(run.samples), 11)


class FixtureFileTest(unittest.TestCase):
    def test_example_file_matches_contract_shape(self) -> None:
        path = Path(__file__).parent / "fixtures" / "watch_stream_example.json"
        data = json.loads(path.read_text(encoding="utf-8"))
        required = {"sessionId", "sequence", "sentAt", "state"}
        for m in data["messages"]:
            self.assertTrue(required <= set(m))
        states = {m["state"] for m in data["messages"]}
        self.assertTrue({"PREPARING", "USER_STARTING", "ACTIVE", "ENDING", "ENDED"} <= states)


if __name__ == "__main__":
    unittest.main()

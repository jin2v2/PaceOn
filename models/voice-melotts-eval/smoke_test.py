"""Phase 2 스모크 테스트. 문장 1개로 MeloTTS -> 정규화 -> QC 경로를 검증한다.

  python smoke_test.py
"""
import time
from pathlib import Path

import build_voice as bv

HERE = Path(__file__).resolve().parent
OUT = HERE / ".cache" / "smoke"
OUT.mkdir(parents=True, exist_ok=True)

TEXT = "지금 목표 범위보다 빨라. 아직 갈 길이 남았으니까 조금만 속도를 낮추자."

raw = OUT / "smoke_raw.wav"
norm = OUT / "smoke_norm.wav"
opus = OUT / "smoke.opus"

print("=" * 66)
print("1. 합성")
print("=" * 66)
print(f"  텍스트({len(TEXT)}자): {TEXT}")
t0 = time.time()
bv.synth_melotts(TEXT, "VOICE_A", raw)
load_and_synth = time.time() - t0
print(f"  모델 로드 + 합성: {load_and_synth:.1f}s")
print(f"  raw: {raw}  ({raw.stat().st_size:,} bytes)")

t0 = time.time()
bv.synth_melotts(TEXT, "VOICE_A", OUT / "smoke_raw2.wav")
print(f"  2회차 합성(모델 캐시됨): {time.time() - t0:.1f}s  <- _MODEL 캐시 확인")

import hashlib
h1 = hashlib.sha256(raw.read_bytes()).hexdigest()[:16]
h2 = hashlib.sha256((OUT / "smoke_raw2.wav").read_bytes()).hexdigest()[:16]
print(f"  시드 재현성: {h1} vs {h2} -> {'동일' if h1 == h2 else '다름'}")

print()
print("=" * 66)
print("2. 원본 규격")
print("=" * 66)
import subprocess
r = subprocess.run(
    [bv.ff_bin("ffprobe"), "-v", "error", "-select_streams", "a:0",
     "-show_entries", "stream=codec_name,sample_rate,channels",
     "-show_entries", "format=duration", "-of", "default=nw=1", str(raw)],
    capture_output=True, text=True, stdin=subprocess.DEVNULL,
)
for line in r.stdout.strip().splitlines():
    print("   ", line)
print(f"    peak_dbfs={bv.peak_dbfs(raw):.2f} dB")

print()
print("=" * 66)
print("3. 정규화 2패스 + QC")
print("=" * 66)
bv.normalize(raw, norm, opus)
dur = bv.probe_duration(opus)
loud = bv.measure_loudness(opus)
pk = bv.peak_dbfs(opus)

checks = [
    ("길이 2~5초", 2.0 <= dur <= 5.0, f"{dur:.2f}s"),
    (f"길이 QC({bv.QC['minDurationSec']}~{bv.QC['maxDurationSec']}s)",
     bv.QC["minDurationSec"] <= dur <= bv.QC["maxDurationSec"], f"{dur:.2f}s"),
    ("라우드니스 -16±1 LUFS",
     abs(loud["input_i"] - bv.SPEC["loudnessI"]) <= bv.QC["loudnessTolLU"],
     f"{loud['input_i']:.2f} LUFS"),
    ("트루피크 ≤ -1.2 dBTP",
     loud["input_tp"] <= bv.SPEC["truePeak"] + bv.QC["truePeakTolDB"],
     f"{loud['input_tp']:.2f} dBTP"),
    ("무음 아님", pk >= -bv.QC["minSilenceHeadroomDB"], f"max_volume={pk:.2f} dB"),
]
for name, ok, val in checks:
    print(f"   [{'OK' if ok else '실패'}] {name:28s} {val}")

print()
print("들어볼 파일:")
print(f"   원본(44.1kHz): {raw}")
print(f"   최종(Opus)   : {opus}")
raise SystemExit(0 if all(ok for _, ok, _ in checks) else 1)

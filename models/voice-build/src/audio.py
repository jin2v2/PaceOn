"""ffmpeg 기반 마스터 정규화·측정·비교 파일 생성.

정규화는 반드시 2패스로 분리한다. trim(areverse)과 loudnorm을 한 필터 체인에
넣으면 2초를 넘는 입력에서 ffmpeg이 데드락에 빠진다. 합치지 말 것.
"""
from __future__ import annotations

import json
import re
import shutil
import subprocess
from pathlib import Path

from .config import Config

_JSON_BLOCK = re.compile(r"\{[^{}]*\"input_i\"[^{}]*\}", re.S)


def ff_bin(name: str) -> str:
    path = shutil.which(name)
    if not path:
        raise SystemExit(f"{name}을 찾을 수 없습니다. ffmpeg 설치와 PATH를 확인하세요.")
    return path


def run_ff(args: list[str], *, timeout: int) -> str:
    """ffmpeg/ffprobe 실행. stderr를 돌려준다.

    -nostdin 필수. stdin이 열려 있으면 ffmpeg이 입력을 기다리며 멈출 수 있다.
    timeout 필수. 필터 조합에 따라 진행하지 않는 경우가 있다.
    """
    try:
        p = subprocess.run(
            args, stdin=subprocess.DEVNULL, capture_output=True,
            text=True, encoding="utf-8", errors="replace", timeout=timeout,
        )
    except subprocess.TimeoutExpired:
        raise RuntimeError(
            f"ffmpeg {timeout}초 초과 (필터 데드락 의심): {' '.join(args[:8])} ...")
    if p.returncode != 0:
        tail = "\n".join((p.stderr or "").strip().splitlines()[-12:])
        raise RuntimeError(f"ffmpeg 실패 rc={p.returncode}\n{tail}")
    return p.stderr or ""


def probe_duration(path: Path, *, timeout: int) -> float:
    out = subprocess.run(
        [ff_bin("ffprobe"), "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", str(path)],
        stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=timeout,
    )
    return float(out.stdout.strip())


def measure_loudness(path: Path, cfg: Config) -> dict[str, float]:
    ld = cfg.audio["loudness"]
    stderr = run_ff([
        ff_bin("ffmpeg"), "-nostdin", "-hide_banner", "-nostats", "-i", str(path),
        "-af", (f"loudnorm=I={ld['integrated_lufs']}:TP={ld['true_peak_dbtp']}"
                f":LRA={ld['lra_lu']}:print_format=json"),
        "-f", "null", "-",
    ], timeout=cfg.ff_timeout)
    m = _JSON_BLOCK.search(stderr)
    if not m:
        raise RuntimeError(f"loudnorm 측정값 파싱 실패: {path.name}")
    raw = json.loads(m.group(0))
    return {k: (float("-inf") if str(v).startswith("-inf") else float(v))
            for k, v in raw.items() if k.startswith(("input_", "target_"))}


def peak_dbfs(path: Path, cfg: Config) -> float:
    stderr = run_ff([
        ff_bin("ffmpeg"), "-nostdin", "-hide_banner", "-nostats",
        "-i", str(path), "-af", "volumedetect", "-f", "null", "-",
    ], timeout=cfg.ff_timeout)
    m = re.search(r"max_volume:\s*(-?[\d.]+) dB", stderr)
    return float(m.group(1)) if m else float("-inf")


def normalize_master(raw: Path, tmp: Path, out_wav: Path, cfg: Config,
                     pad_tail_ms: float | None = None) -> dict[str, float]:
    """원본 WAV -> 마스터 WAV. 24kHz mono, -16 LUFS, TP -1.5 dBTP.

    패스 1  무음 trim + 규격 통일. 발화 자체는 자르지 않는다.
    패스 2  loudnorm 측정 -> 선형 적용.
    반드시 별도 ffmpeg 호출로 나눈다.

    pad_tail_ms 를 주면 trim 의 pad_tail_ms 대신 그 값을 쓴다. 문장 중간에서
    끊기는 조각에 쓴다.
    """
    m_cfg, t_cfg, ld = cfg.audio["master"], cfg.audio["trim"], cfg.audio["loudness"]
    sr, ch = cfg.sample_rate, cfg.channels

    sil = (f"silenceremove=start_periods=1:start_duration=0"
           f":start_threshold={t_cfg['threshold_db']}dB:detection={t_cfg['detection']}")
    head = int(t_cfg["pad_head_ms"])
    tail = (t_cfg["pad_tail_ms"] if pad_tail_ms is None else pad_tail_ms) / 1000.0

    # 꼬리 페이드는 역방향 구간에서 fade-in 으로 건다. 되돌리면 fade-out 이 되고,
    # 클립 길이를 미리 알 필요가 없다.
    fade_ms = float(t_cfg.get("fade_out_ms", 0))
    fade = f",afade=t=in:curve=tri:d={fade_ms / 1000.0}" if fade_ms > 0 else ""

    tmp.parent.mkdir(parents=True, exist_ok=True)
    run_ff([
        ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats", "-i", str(raw),
        "-af", f"{sil},areverse,{sil}{fade},areverse,"
               f"adelay={head}:all=1,apad=pad_dur={tail}",
        "-ar", str(sr), "-ac", str(ch), "-c:a", m_cfg["codec"], str(tmp),
    ], timeout=cfg.ff_timeout)

    meas = measure_loudness(tmp, cfg)
    out_wav.parent.mkdir(parents=True, exist_ok=True)

    lim = cfg.audio.get("limiter", {})
    if lim.get("enabled"):
        _apply_limited(tmp, out_wav, cfg, meas)
    else:
        parts = [
            f"loudnorm=I={ld['integrated_lufs']}:TP={ld['true_peak_dbtp']}:LRA={ld['lra_lu']}",
            f"measured_I={meas['input_i']}", f"measured_LRA={meas['input_lra']}",
            f"measured_TP={meas['input_tp']}", f"measured_thresh={meas['input_thresh']}",
            # target_offset을 넘기지 않으면 0으로 간주되어 목표를 1~2 LU 벗어난다.
            f"offset={meas['target_offset']}",
        ]
        if ld.get("linear", True):
            parts.append("linear=true")
        run_ff([
            ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats", "-i", str(tmp),
            "-af", ":".join(parts), "-ar", str(sr), "-ac", str(ch),
            "-c:a", m_cfg["codec"], str(out_wav),
        ], timeout=cfg.ff_timeout)
    return meas


def _apply_limited(src: Path, out_wav: Path, cfg: Config, meas: dict[str, float]) -> None:
    """게인 + 트루피크 리미터를 잔여분이 수렴할 때까지 반복 적용한다.

    리미터가 피크를 깎으면 적분 라우드니스도 함께 내려가므로 한 번에 목표에
    도달하지 않는다. 남은 차이만큼 다시 올린다.
    """
    m_cfg, ld, lim = cfg.audio["master"], cfg.audio["loudness"], cfg.audio["limiter"]
    sr, ch = cfg.sample_rate, cfg.channels
    target = float(ld["integrated_lufs"])
    # 샘플 피크 기준 리미터라 인터샘플 피크만큼 여유를 두고 자른다.
    limit_db = float(ld["true_peak_dbtp"]) - float(lim.get("true_peak_headroom_db", 0.0))
    tp_lin = 10 ** (limit_db / 20)
    af_lim = (f"alimiter=limit={tp_lin:.6f}:attack={lim['attack_ms']}"
              f":release={lim['release_ms']}:level=false")

    # 패스마다 두 임시 파일을 번갈아 쓰고, 마지막 결과만 out_wav 로 옮긴다.
    stages = [out_wav.parent / f".{out_wav.stem}.s{i}.wav" for i in (0, 1)]
    cur, cur_i = src, meas["input_i"]
    try:
        for p in range(int(lim["max_passes"])):
            gain = target - cur_i
            if abs(gain) <= float(lim["converge_lu"]):
                break
            dst = stages[p % 2]
            run_ff([
                ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
                "-i", str(cur), "-af", f"volume={gain:.3f}dB,{af_lim}",
                "-ar", str(sr), "-ac", str(ch), "-c:a", m_cfg["codec"], str(dst),
            ], timeout=cfg.ff_timeout)
            cur_i = measure_loudness(dst, cfg)["input_i"]
            cur = dst

        # 트루피크 안전장치.
        #
        # alimiter 는 샘플 피크 기준이라 24kHz 에서는 인터샘플 오버슈트가 최대
        # 1.7 dB 까지 난다. 헤드룸을 늘려도 잡히지 않는다(실측: 헤드룸 0.5 ->
        # -0.94, 1.0 -> -0.83 dBTP 로 오히려 악화). 그래서 마지막에 실제
        # 트루피크를 재고 초과분만큼만 선형 감쇠한다. 선형 게인이므로 새 피크가
        # 생기지 않아 한 번으로 확정된다. 라우드니스는 그만큼만 내려간다.
        ceiling = float(ld["true_peak_dbtp"])
        tp = measure_loudness(cur, cfg)["input_tp"]
        if tp > ceiling:
            trim_db = ceiling - tp
            # 직전 패스 출력과 같은 파일을 읽고 쓰지 않도록 다른 스테이지를 고른다.
            dst = stages[1] if cur == stages[0] else stages[0]
            run_ff([
                ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats",
                "-i", str(cur), "-af", f"volume={trim_db:.3f}dB",
                "-ar", str(sr), "-ac", str(ch), "-c:a", m_cfg["codec"], str(dst),
            ], timeout=cfg.ff_timeout)
            cur = dst

        shutil.copyfile(cur, out_wav)
    finally:
        for f in stages:
            f.unlink(missing_ok=True)


def qc_check(path: Path, cfg: Config, *, profile: str = "production") -> list[str]:
    """QC. 임계값은 config에서만 읽는다. 통과시키려고 완화하지 않는다.

    profile="probe"  음색 판정용. 배포물이 아니므로 배포용 길이 상한을 쓰지 않는다.
    profile="production"  배포 대상 클립.
    """
    q, ld = cfg.qc, cfg.audio["loudness"]
    # 사람이 듣고 통과시킨 클립. 해당 항목만 면제하고 나머지 검사는 그대로 한다.
    accepted = (q.get("accepted") or {}).get(path.stem, {})
    dur = probe_duration(path, timeout=cfg.ff_timeout)
    loud = measure_loudness(path, cfg)
    pk = peak_dbfs(path, cfg)

    max_dur = (q["probe_max_duration_sec"] if profile == "probe"
               else q["max_duration_sec"])

    issues: list[str] = []
    if dur < q["min_duration_sec"]:
        issues.append(f"길이 미달 {dur:.2f}s (합성 실패 의심)")
    if dur > max_dur and accepted.get("issue") != "max_duration_sec":
        issues.append(f"길이 초과 {dur:.2f}s > {max_dur}s")

    di = loud["input_i"] - ld["integrated_lufs"]
    if abs(di) > q["loudness_tol_lu"]:
        # 미달인데 트루피크가 상한에 붙어 있으면 게인을 더 올릴 수 없어서 생긴
        # 미달이다. 정규화 실패가 아니라 규격 간 충돌이므로 구분해서 알린다.
        tp_bound = loud["input_tp"] >= ld["true_peak_dbtp"] - q["true_peak_bound_margin_db"]
        if di < 0 and tp_bound:
            issues.append(
                f"트루피크 상한에 걸려 라우드니스 미달 {loud['input_i']:.2f} LUFS "
                f"(편차 {di:+.2f} LU, TP {loud['input_tp']:.2f} dBTP). "
                f"게인을 더 올리면 TP 상한을 넘는다")
        else:
            issues.append(f"라우드니스 {loud['input_i']:.2f} LUFS (편차 {di:+.2f} LU)")

    if loud["input_tp"] > ld["true_peak_dbtp"] + q["true_peak_tol_db"]:
        issues.append(f"트루피크 초과 {loud['input_tp']:.2f} dBTP")
    if pk < q["silence_floor_db"]:
        issues.append(f"무음 의심 max_volume={pk:.1f} dB")
    return issues


def concat_labeled(wavs: list[Path], out: Path, cfg: Config) -> None:
    """여러 클립을 무음으로 이어 붙인다. 나란히 듣기 비교용.

    이것은 비교 청취용 산출물이며 배포 클립을 조각으로 만드는 것이 아니다.
    배포 클립은 언제나 한 문장 = 한 파일이다.
    """
    if not wavs:
        raise SystemExit("이어 붙일 파일이 없습니다.")
    sr, ch = cfg.sample_rate, cfg.channels
    gap = float(cfg.audio.get("compare", {}).get("gap_sec", 0.6))

    inputs: list[str] = []
    filt: list[str] = []
    for i, w in enumerate(wavs):
        inputs += ["-i", str(w)]
        filt.append(f"[{i}:a]aresample={sr},aformat=channel_layouts=mono,"
                    f"apad=pad_dur={gap}[a{i}]")
    chain = "".join(f"[a{i}]" for i in range(len(wavs)))
    filt.append(f"{chain}concat=n={len(wavs)}:v=0:a=1[out]")

    out.parent.mkdir(parents=True, exist_ok=True)
    run_ff([
        ff_bin("ffmpeg"), "-y", "-nostdin", "-hide_banner", "-nostats", *inputs,
        "-filter_complex", ";".join(filt), "-map", "[out]",
        "-ar", str(sr), "-ac", str(ch), "-c:a", cfg.audio["master"]["codec"], str(out),
    ], timeout=cfg.ff_timeout)

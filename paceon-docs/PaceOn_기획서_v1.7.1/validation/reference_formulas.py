# Extracted verbatim from supplied calculation spec A1; reference only, not ai2 package.
"""
러닝 앱 계산 층 — 참조 구현 & 테스트 벡터 생성기
(스펙 문서의 수치는 전부 이 스크립트로 생성/검증됨)
"""
import math

# ---------- E1. Daniels & Gilbert (1979) ----------
def vo2_at_speed(v_mpm: float) -> float:
    """달리기 속도(m/min)에서의 산소 소비량 추정 (ml/kg/min)"""
    return -4.60 + 0.182258 * v_mpm + 0.000104 * v_mpm ** 2

def pct_vo2max_sustainable(t_min: float) -> float:
    """t분 동안 전력으로 유지 가능한 VO2max 비율 (0.8~1.2 정도)"""
    return 0.8 + 0.1894393 * math.exp(-0.012778 * t_min) + 0.2989558 * math.exp(-0.1932605 * t_min)

def vdot_from_effort(dist_m: float, t_min: float) -> float:
    """최대 노력 기록(거리, 시간) -> VDOT"""
    return vo2_at_speed(dist_m / t_min) / pct_vo2max_sustainable(t_min)

def speed_for_vo2(vo2: float) -> float:
    """VO2 -> 속도(m/min). 2차식 역산 (양의 근)"""
    a, b, c = 0.000104, 0.182258, -4.60 - vo2
    return (-b + math.sqrt(b * b - 4 * a * c)) / (2 * a)

def pace_sec_per_km(v_mpm: float) -> float:
    return 1000.0 / v_mpm * 60.0

def race_time_min(vdot: float, dist_m: float) -> float:
    """VDOT와 거리 -> 최대 노력 예상 시간(분). 이분탐색"""
    lo, hi = 0.5, 600.0
    for _ in range(100):
        mid = (lo + hi) / 2
        if vo2_at_speed(dist_m / mid) / pct_vo2max_sustainable(mid) > vdot:
            lo = mid
        else:
            hi = mid
    return (lo + hi) / 2

# ---------- E5. Critical Speed (Monod & Scherrer 1965; Hill 1993; Jones 2010) ----------
def critical_speed(d1_m, t1_s, d2_m, t2_s):
    cs = (d2_m - d1_m) / (t2_s - t1_s)          # m/s
    d_prime = d1_m - cs * t1_s                  # m
    return cs, d_prime

# ---------- E2. Cooper (1968) 역산식 ----------
def cooper_vo2max(dist12_m: float) -> float:
    return (dist12_m - 504.9) / 44.73

# ---------- E4. Tanaka (2001) ----------
def hrmax_tanaka(age: float) -> float:
    return 208 - 0.7 * age

# ---------- E3. Swain 1994 파생 회귀 (유효범위 63~92 %HRmax) ----------
def pct_vo2max_from_pct_hrmax(pct_hrmax: float) -> float:
    return (pct_hrmax - 37.182) / 0.6463

# ---------- 개인별 HR–VO2 선형 보정 (E3b: HR–VO2 선형성; Åstrand/ACSM 서브맥스 원리) ----------
def fit_hr_vo2(points):
    """points: [(hr_bpm, vo2)] -> (a, b) for VO2 = a + b*HR (최소제곱)"""
    n = len(points); sx = sum(h for h, _ in points); sy = sum(v for _, v in points)
    sxx = sum(h*h for h, _ in points); sxy = sum(h*v for h, v in points)
    b = (n*sxy - sx*sy) / (n*sxx - sx*sx); a = (sy - b*sx) / n
    return a, b

def passive_vdot_from_fit(a, b, hrmax):
    """회귀선을 HRmax까지 외삽한 VO2 ≈ 12분 최대노력 VO2 (=0.992 VDOT)"""
    return (a + b*hrmax) / pct_vo2max_sustainable(12)

# ---------- 존 정의 (E1 Daniels, 2nd ed. 기준 %VO2max / %HRmax) ----------
ZONES = {
    #  zone: (%VO2max lo, hi, %HRmax lo, hi, 라벨)
    "Z1": (0.59, 0.66, 0.65, 0.72, "회복"),
    "Z2": (0.66, 0.74, 0.72, 0.79, "편함(E)"),
    "Z3": (0.75, 0.84, 0.80, 0.89, "보통(M)"),
    "Z4": (0.83, 0.88, 0.88, 0.92, "힘듦(T)"),
    "Z5": (0.95, 1.00, 0.97, 1.00, "매우 힘듦(I)"),
}

def fmt_pace(sec):
    m, s = divmod(int(round(sec)), 60)
    return f"{m}:{s:02d}"

def fmt_time(minutes):
    h, rem = divmod(int(round(minutes * 60)), 3600)
    m, s = divmod(rem, 60)
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"

# ---------- 세션 빌더 ----------
CFG = dict(
    E_PCT_SHORT=0.70, E_PCT_MID=0.66, E_PCT_LONG=0.62,   # E 페이스 %VDOT (≤45 / ≤75 / >75분)
    M_PCT=0.80, T_PCT=0.88, I_PCT=1.00,
    WU_PCT=0.62, CD_PCT=0.62, JOG_PCT=0.55,
    T_CONT_MAX_MIN=20, T_CRUISE_REST_MIN=1,
    I_REP_MIN_SHORT=3, I_REP_MIN=4, I_REST_SHORT=2, I_REST=3,
    QUALITY_MIN_TOTAL=25, I_FLOOR_KM=2.0, WU_MIN=8, CD_MIN=5,            # 이 시간 미만이면 Z4/Z5 세션 불가
    SESSION_DIST_CAP_RATIO=1.10,     # 30일 최장 × 1.1  (E10)
)

def e_pct(total_min):
    if total_min <= 45: return CFG["E_PCT_SHORT"]
    if total_min <= 75: return CFG["E_PCT_MID"]
    return CFG["E_PCT_LONG"]

def build_session(T, zone, vdot, hrmax, longest_30d_km, weekly_km_prev=None):
    """(가용 시간 분, 선택 존, 러너 상태) -> 세그먼트 리스트 + 요약
    캡 적용 순서: ① CD를 CD_MIN까지 ② WU를 WU_MIN까지 ③ 반복 세션은 반복 수 감소(반복 길이 유지)
                 ④ 연속 본세트는 시간 비례 축소. 연속 E 세션은 캡 뒤 실제 시간으로 E 페이스 재계산.
    시간이 남으면(총량 상한 등) CD는 CD_MAX까지만 늘리고 total_min < T 로 반환 (time_unfilled 플래그)."""
    flags = []
    v = lambda p: speed_for_vo2(p * vdot)
    CD_MAX = 15
    if zone in ("Z4", "Z5") and T < CFG["QUALITY_MIN_TOTAL"]:
        flags.append("insufficient_time_for_quality→built_as_Z2"); zone = "Z2"

    def continuous_E(minutes, z):
        p = e_pct(minutes) if z == "Z2" else max(0.59, e_pct(minutes) - 0.06)
        return [("E", minutes, v(p), p)]

    segs = []
    if zone in ("Z1", "Z2"):
        segs = continuous_E(T, zone)
    elif zone == "Z3":
        wu = 5 if T <= 30 else 8; cd = 5
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"]),
                ("M", T - wu - cd, v(CFG["M_PCT"]), CFG["M_PCT"]),
                ("CD", cd, v(CFG["CD_PCT"]), CFG["CD_PCT"])]
    elif zone == "Z4":
        wu = 8 if T <= 30 else 10 if T <= 45 else 12
        work = min(T - wu - 5, 15 if T <= 30 else 20 if T <= 45 else 30)
        cd = T - wu - work
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"])]
        if work <= CFG["T_CONT_MAX_MIN"]:
            segs.append(("T", work, v(CFG["T_PCT"]), CFG["T_PCT"]))
        else:
            reps, rest = 3, CFG["T_CRUISE_REST_MIN"]; per = (work - rest * (reps - 1)) / reps
            for i in range(reps):
                segs.append(("T", per, v(CFG["T_PCT"]), CFG["T_PCT"]))
                if i < reps - 1: segs.append(("jog", rest, v(CFG["JOG_PCT"]), CFG["JOG_PCT"]))
        segs.append(("CD", cd, v(CFG["CD_PCT"]), CFG["CD_PCT"]))
    elif zone == "Z5":
        wu = 8 if T <= 30 else 12 if T <= 45 else 15
        cd = 7 if T <= 30 else 5 if T <= 45 else 10
        rep = CFG["I_REP_MIN_SHORT"] if T <= 30 else CFG["I_REP_MIN"]
        rest = CFG["I_REST_SHORT"] if T <= 30 else CFG["I_REST"]
        n = int((T - wu - cd + rest) // (rep + rest))
        i_speed = v(CFG["I_PCT"])
        max_i_km = 10.0 if weekly_km_prev is None else max(CFG["I_FLOOR_KM"], min(10.0, 0.08 * weekly_km_prev))
        n_cap = max(1, int((max_i_km * 1000) // (i_speed * rep)))
        if n_cap < n:
            flags.append(f"I_volume_capped:{n}->{n_cap}"); n = n_cap
        segs = [("WU", wu, v(CFG["WU_PCT"]), CFG["WU_PCT"])]
        for i in range(n):
            segs.append(("I", rep, i_speed, CFG["I_PCT"]))
            if i < n - 1: segs.append(("jog", rest, v(CFG["JOG_PCT"]), CFG["JOG_PCT"]))
        used = sum(s[1] for s in segs)
        cd_actual = min(T - used, CD_MAX)
        if T - used > CD_MAX: flags.append(f"time_unfilled:{T - used - CD_MAX:.0f}min")
        segs.append(("CD", cd_actual, v(CFG["CD_PCT"]), CFG["CD_PCT"]))

    dist = lambda ss: sum(m * s for _, m, s, _ in ss) / 1000
    cap_km = longest_30d_km * CFG["SESSION_DIST_CAP_RATIO"]
    capped = False
    if dist(segs) > cap_km:
        capped = True; flags.append(f"session_distance_capped:{dist(segs):.1f}->{cap_km:.1f}km")
        target_m = cap_km * 1000
        def over(): return dist(segs) * 1000 - target_m
        # ① CD -> CD_MIN, ② WU -> WU_MIN
        for lab, floor in (("CD", CFG["CD_MIN"]), ("WU", CFG["WU_MIN"])):
            for i, (l, m, s, p) in enumerate(segs):
                if l == lab and over() > 0 and m > floor:
                    reducible_m = (m - floor) * s
                    cut = min(reducible_m, over()); segs[i] = (l, m - cut / s, s, p)
        # ③ 반복 세션: 마지막 반복(+앞 조깅)을 제거해도 여전히 캡 이상이면 제거 (최소 1회 유지, 캡 밑으로 과도 축소 금지)
        main_labels = ("E", "M", "T", "I")
        def n_reps(): return sum(1 for s in segs if s[0] in main_labels)
        while over() > 0 and n_reps() > 1 and any(s[0] == "jog" for s in segs):
            idx = max(i for i, s in enumerate(segs) if s[0] in main_labels)
            rep_m = segs[idx][1] * segs[idx][2] + (segs[idx - 1][1] * segs[idx - 1][2] if segs[idx - 1][0] == "jog" else 0)
            if dist(segs) * 1000 - rep_m < target_m: break
            del segs[idx]
            if segs[idx - 1][0] == "jog": del segs[idx - 1]
            flags.append("reps_reduced")
        # ④ 연속 본세트 비례 축소
        if over() > 0:
            main_idx = [i for i, s in enumerate(segs) if s[0] in main_labels]
            main_m = sum(segs[i][1] * segs[i][2] for i in main_idx)
            if main_m > 0:
                r = max(0.0, (main_m - over()) / main_m)
                segs = [(l, m * r, s, p) if i in main_idx else (l, m, s, p) for i, (l, m, s, p) in enumerate(segs)]
        segs = [s for s in segs if s[1] > 0.01]
        # 연속 E 세션은 줄어든 시간 기준으로 E 페이스 재계산 후 캡 거리에 맞춤
        if zone in ("Z1", "Z2"):
            p = e_pct(sum(s[1] for s in segs)) if zone == "Z2" else max(0.59, e_pct(sum(s[1] for s in segs)) - 0.06)
            segs = [("E", cap_km * 1000 / v(p), v(p), p)]
    total_min = sum(s[1] for s in segs)
    if total_min < T - 0.5 and not any(f.startswith("time_unfilled") for f in flags):
        flags.append(f"time_unfilled:{T - total_min:.0f}min")

    def hr_target(p):
        pts = [(0.59, 0.65), (0.74, 0.79), (0.75, 0.80), (0.83, 0.88), (0.84, 0.89), (0.88, 0.92), (0.95, 0.97), (1.00, 1.00)]
        if p <= pts[0][0]: return pts[0][1]
        for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
            if x0 <= p <= x1: return y0 + (y1 - y0) * (p - x0) / (x1 - x0)
        return 1.0
    out = [dict(label=l, minutes=round(m, 1), pace=fmt_pace(pace_sec_per_km(s)), pct_vdot=round(p, 2),
                hr_bpm=int(round(hr_target(p) * hrmax))) for l, m, s, p in segs]
    d = dist(segs)
    return dict(zone=zone, total_min=round(total_min, 1), dist_km=round(d, 2),
                avg_pace=fmt_pace(pace_sec_per_km(d * 1000 / total_min)) if total_min else None,
                capped=capped, flags=flags, segments=out)

# ================== 테스트 벡터 (러너 A) ==================
if __name__ == "__main__":
    age, height_cm, weight_kg = 34, 175, 72
    d6, d12 = 1380, 2600          # 6분 / 12분 최대노력 거리
    easy20_km, easy20_hr = 2.9, 148  # 1회차 20분 편한 러닝
    hr_peak_12 = 188

    print("== A. 초기 테스트 ==")
    cs, dp = critical_speed(d6, 360, d12, 720)
    print(f"BMI = {weight_kg/(height_cm/100)**2:.1f}")
    print(f"HRmax(Tanaka) = {hrmax_tanaka(age):.1f}  | HRmax_obs = {hr_peak_12}")
    print(f"CS = {cs:.4f} m/s ({fmt_pace(1000/cs)}/km), D' = {dp:.1f} m")
    v6, v12 = vdot_from_effort(d6, 6), vdot_from_effort(d12, 12)
    print(f"%VO2max(6)={pct_vo2max_sustainable(6):.4f}  %VO2max(12)={pct_vo2max_sustainable(12):.4f}")
    print(f"VDOT6={v6:.2f} VDOT12={v12:.2f} VDOT={(v6+v12)/2:.2f}")
    vdot = round((v6 + v12) / 2, 1)
    print(f"Cooper VO2max = {cooper_vo2max(d12):.1f}")
    print(f"easy20: pace {fmt_pace(20*60/easy20_km)}/km, %HRmax = {easy20_hr/hr_peak_12:.3f}")
    print(f"  Swain-derived %VO2max at that HR = {pct_vo2max_from_pct_hrmax(easy20_hr/hr_peak_12*100)/100:.3f}")
    ve = 20*60/easy20_km; v_mpm = 1000/ve*60
    print(f"  VO2 at easy pace = {vo2_at_speed(v_mpm):.2f} -> implied VDOT (Swain) = {vo2_at_speed(v_mpm)/(pct_vo2max_from_pct_hrmax(easy20_hr/hr_peak_12*100)/100):.1f}")

    print("\n== B. 존 테이블 (VDOT=%.1f, HRmax=%d) ==" % (vdot, hr_peak_12))
    for z, (plo, phi, hlo, hhi, lab) in ZONES.items():
        print(f"{z} {lab:10s} %VDOT {plo:.2f}-{phi:.2f} pace {fmt_pace(pace_sec_per_km(speed_for_vo2(plo*vdot)))}~{fmt_pace(pace_sec_per_km(speed_for_vo2(phi*vdot)))} | HR {hlo:.2f}-{hhi:.2f} = {int(round(hlo*hr_peak_12))}-{int(round(hhi*hr_peak_12))} bpm")

    print("\n== 등가 기록 ==")
    for nm, d in [("1K",1000),("3K",3000),("5K",5000),("10K",10000),("Half",21097.5),("Full",42195)]:
        t = race_time_min(vdot, d)
        print(f"{nm:>4}: {fmt_time(t)}  ({fmt_pace(t*60/(d/1000))}/km)  Riegel1.06 from 12min: {fmt_time(12*(d/d12)**1.06)}")

    print("\n== C. 세션 빌더 (longest_30d=5.0km, weekly_prev=15km) ==")
    import json
    for T in (20, 30, 45, 60):
        for z in ("Z2", "Z3", "Z4", "Z5"):
            r = build_session(T, z, vdot, hr_peak_12, 5.0, 15.0)
            main = [s for s in r["segments"] if s["label"] in ("E","M","T","I")]
            print(f"T={T:>2} {z}: dist {r['dist_km']:>5.2f}km avg {r['avg_pace']} | main {main[0]['label']} {main[0]['pace']}/km HR~{main[0]['hr_bpm']} x{len(main)} | flags={r['flags']}")
    print("\nJSON 예시 (T=30, Z4):")
    print(json.dumps(build_session(30, "Z4", vdot, hr_peak_12, 5.0, 15.0), ensure_ascii=False, indent=1))

    print("\n== D. 사후 처리: 개인별 HR–VO2 기준선 & 패시브 VDOT ==")
    # 테스트 시점 기준선: (HRmax, VO2@12분페이스) + (편한 러닝 HR, VO2@편한 페이스) 2점 직선
    vo2_12 = vo2_at_speed(d12/12)
    vo2_easy = vo2_at_speed(1000/(20*60/easy20_km)*60)
    a0, b0 = fit_hr_vo2([(hr_peak_12, vo2_12), (easy20_hr, vo2_easy)])
    print(f"baseline: VO2_base(HR) = {a0:.2f} + {b0:.4f}*HR   (anchors: {hr_peak_12}bpm->{vo2_12:.2f}, {easy20_hr}bpm->{vo2_easy:.2f})")
    print(f"check: passive at HRmax = {passive_vdot_from_fit(a0,b0,hr_peak_12):.2f} == VDOT_calib {vdot}")
    def passive_vdot(segments, a0, b0, vdot_calib, hrmax):
        """segments: [(pace_sec_km, hr_bpm)] 유효 세그먼트 -> 패시브 VDOT (중앙값 비율)"""
        ratios = []
        for pace, hr in segments:
            if not (0.63 <= hr/hrmax <= 0.92): continue
            vo2 = vo2_at_speed(1000/pace*60); base = a0 + b0*hr
            ratios.append(vo2/base)
        if not ratios: return None
        ratios.sort(); r = ratios[len(ratios)//2]
        return vdot_calib * r
    # 4주 뒤 편한 러닝: 심박 148에서 6:40/km (테스트 때 6:54) 6개 스플릿
    segs_new = [(400, 148)]*6
    est = passive_vdot(segs_new, a0, b0, vdot, hr_peak_12)
    print(f"4주 뒤 HR148@6:40 -> passive VDOT = {est:.2f}  (ratio {est/vdot:.3f})")
    alpha = 0.15; cur = vdot
    new = cur + alpha*(est - cur); new = min(new, cur + 1.0)
    print(f"EMA(α=0.15, 14일 상한 +1.0): {cur} -> {new:.2f}")
    # 유효범위 밖 예: 심박 175 (93%) -> 제외
    print("HR 175 (93% HRmax) 세그먼트만 있으면 ->", passive_vdot([(330,175)], a0, b0, vdot, hr_peak_12))
    # 컴플라이언스 계단 (심박 없음): T세션 완주 + RPE<=6 -> +0.3, 실패/RPE>=9 -> -0.5
    print("staircase: 40.1 -> +0.3 =", round(vdot+0.3,1), "/ -0.5 =", round(vdot-0.5,1))

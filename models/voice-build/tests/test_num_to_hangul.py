#!/usr/bin/env python3
"""한글 수사 변환기 유닛 테스트.

  python tests/test_num_to_hangul.py

전부 한자어 수사다. 고유어 수사(하나/둘/셋, 한/두/세)가 나오면 실패다.
단 시간 단위(hour_text)만 예외다 — "일시간"은 한국어에서 쓰지 않는다.
"""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from src.num_to_hangul import (bpm_text, distance_text, hour_text,
                               minute_text, pace_text, sino)

# 출력에 절대 나오면 안 되는 문자열. 고유어 수사와 잘못된 형태.
FORBIDDEN = (
    "한킬로미터", "네킬로미터", "여섯분", "열초", "일백", "일십", "영삼초",
    "하나", "둘", "셋", "넷", "다섯", "여섯", "일곱", "여덟", "아홉", "열",
)

SINO_CASES = [
    (1, "일"), (4, "사"), (9, "구"),
    (10, "십"), (11, "십일"), (19, "십구"),
    (20, "이십"), (21, "이십일"), (30, "삼십"),
    (42, "사십이"), (59, "오십구"),
    (100, "백"), (500, "오백"), (900, "구백"),
]

DISTANCE_CASES = [
    (0.1, "백미터"),
    (0.5, "오백미터"),
    (0.9, "구백미터"),
    (1.0, "일킬로미터"),
    (4.0, "사킬로미터"),
    (4.5, "사점오킬로미터"),
    (10.0, "십킬로미터"),
    (20.7, "이십점칠킬로미터"),
    (42.2, "사십이점이킬로미터"),
]

PACE_CASES = [
    # 180초 = 3분. 원 지시서에는 "육분"으로 적혀 있었으나 3분이 맞다.
    # (720->십이분, 719->십일분 오십구초와 정합. 정각 10개 = 3~12분)
    (180, "육분", "삼분"),
    (190, None, "삼분 십초"),
    (303, None, "오분 삼초"),      # 영삼초 아님
    (370, None, "육분 십초"),
    (719, None, "십일분 오십구초"),
    (720, None, "십이분"),
]


MINUTE_CASES = [
    (1, "일분"), (9, "구분"), (10, "십분"), (11, "십일분"),
    (20, "이십분"), (37, "삼십칠분"), (59, "오십구분"),
]

# 시간만 고유어다. 한자어("일시간")가 나오면 실패다.
HOUR_CASES = [
    (1, "한시간"), (2, "두시간"), (3, "세시간"), (4, "네시간"), (5, "다섯시간"),
    (6, "여섯시간"), (7, "일곱시간"), (8, "여덟시간"), (9, "아홉시간"), (10, "열시간"),
]

# '회'는 붙여 쓴다. "백오십이 회" 아님.
BPM_CASES = [
    (40, "사십회"), (60, "육십회"), (100, "백회"),
    (152, "백오십이회"), (199, "백구십구회"), (220, "이백이십회"),
]

# hour_text 에 나오면 안 되는 한자어 시간 형태.
FORBIDDEN_HOUR = tuple(f"{d}시간" for d in
                       ("일", "이", "삼", "사", "오", "육", "칠", "팔", "구", "십"))


def main() -> int:
    fails: list[str] = []

    def check(label: str, got: str, want: str) -> None:
        if got != want:
            fails.append(f"{label}: 기대 {want!r} 실제 {got!r}")

    for n, want in SINO_CASES:
        check(f"sino({n})", sino(n), want)

    for km, want in DISTANCE_CASES:
        check(f"distance_text({km})", distance_text(km), want)

    for sec, spec_said, want in PACE_CASES:
        check(f"pace_text({sec})", pace_text(sec), want)

    for n, want in MINUTE_CASES:
        check(f"minute_text({n})", minute_text(n), want)

    for n, want in HOUR_CASES:
        check(f"hour_text({n})", hour_text(n), want)

    for n, want in BPM_CASES:
        check(f"bpm_text({n})", bpm_text(n), want)

    # 금지 출력 전수 검사 — 실제 전개 범위 전체를 훑는다.
    scanned = 0
    for dm in range(1, 423):                      # 0.1 ~ 42.2 km
        t = distance_text(dm / 10)
        scanned += 1
        for bad in FORBIDDEN:
            if bad in t:
                fails.append(f"distance_text({dm/10}) 에 금지어 {bad!r}: {t!r}")
    for sec in range(180, 721):                   # 3:00 ~ 12:00
        t = pace_text(sec)
        scanned += 1
        for bad in FORBIDDEN:
            if bad in t:
                fails.append(f"pace_text({sec}) 에 금지어 {bad!r}: {t!r}")

    for m in range(1, 60):                        # 1 ~ 59 분
        t = minute_text(m)
        scanned += 1
        for bad in FORBIDDEN:
            if bad in t:
                fails.append(f"minute_text({m}) 에 금지어 {bad!r}: {t!r}")
    for b in range(40, 221):                      # 40 ~ 220 bpm
        t = bpm_text(b)
        scanned += 1
        for bad in FORBIDDEN:
            if bad in t:
                fails.append(f"bpm_text({b}) 에 금지어 {bad!r}: {t!r}")
    for h in range(1, 11):                        # 1 ~ 10 시간 (고유어여야 한다)
        t = hour_text(h)
        scanned += 1
        for bad in FORBIDDEN_HOUR:
            if bad in t:
                fails.append(f"hour_text({h}) 가 한자어 {bad!r}: {t!r}")

    # 아라비아 숫자가 섞이면 안 된다.
    for dm in range(1, 423):
        t = distance_text(dm / 10)
        if any(c.isdigit() for c in t):
            fails.append(f"distance_text({dm/10}) 에 아라비아 숫자: {t!r}")
    for sec in range(180, 721):
        t = pace_text(sec)
        if any(c.isdigit() for c in t):
            fails.append(f"pace_text({sec}) 에 아라비아 숫자: {t!r}")

    for fn, rng in ((minute_text, range(1, 60)), (bpm_text, range(40, 221)),
                    (hour_text, range(1, 11))):
        for n in rng:
            t = fn(n)
            if any(c.isdigit() for c in t):
                fails.append(f"{fn.__name__}({n}) 에 아라비아 숫자: {t!r}")

    total = (len(SINO_CASES) + len(DISTANCE_CASES) + len(PACE_CASES)
             + len(MINUTE_CASES) + len(HOUR_CASES) + len(BPM_CASES))
    print(f"명시 케이스 {total}건, 금지어/숫자 전수 검사 {scanned}건")
    if fails:
        print(f"\n실패 {len(fails)}건:")
        for f in fails[:30]:
            print(f"  {f}")
        if len(fails) > 30:
            print(f"  … 외 {len(fails) - 30}건")
        return 1
    print("전부 통과")
    return 0


if __name__ == "__main__":
    sys.exit(main())

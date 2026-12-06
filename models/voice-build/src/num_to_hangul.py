"""아라비아 숫자 -> 한자어 한글 수사 변환.

script_bank.yaml 의 hangul_numerals 규칙을 구현한다.
고유어 수사(하나/둘/셋, 한/두/세)는 쓰지 않는다.

TTS에 넘기는 문자열에는 아라비아 숫자가 남아 있으면 안 된다.
"4킬로미터"가 아니라 "사킬로미터"를 합성한다.
"""
from __future__ import annotations

_DIGITS = {0: "영", 1: "일", 2: "이", 3: "삼", 4: "사",
           5: "오", 6: "육", 7: "칠", 8: "팔", 9: "구"}

# 십/백/천 앞의 1은 읽지 않는다. 10 -> 십(일십 아님), 100 -> 백(일백 아님).
_UNITS = ((1000, "천"), (100, "백"), (10, "십"))


def sino(n: int) -> str:
    """한자어 수사. 0~9999."""
    if not isinstance(n, int) or isinstance(n, bool):
        raise TypeError(f"정수가 필요합니다: {n!r}")
    if n < 0 or n > 9999:
        raise ValueError(f"지원 범위 0~9999를 벗어났습니다: {n}")
    if n == 0:
        return _DIGITS[0]

    out = []
    for value, unit in _UNITS:
        d, n = divmod(n, value)
        if d:
            out.append(("" if d == 1 else _DIGITS[d]) + unit)
    if n:
        out.append(_DIGITS[n])
    return "".join(out)


def distance_text(km: float) -> str:
    """거리를 읽는 문자열. 1km 미만은 미터로, 이상은 킬로미터로 읽는다.

      0.5 -> 오백미터
      4.0 -> 사킬로미터
      4.5 -> 사점오킬로미터
    """
    dm = round(km * 10)          # 0.1km 단위 정수로 다뤄 부동소수 오차를 피한다
    if dm <= 0:
        raise ValueError(f"거리는 0보다 커야 합니다: {km}")

    if dm < 10:
        return sino(dm * 100) + "미터"

    whole, frac = divmod(dm, 10)
    if frac == 0:
        return sino(whole) + "킬로미터"
    # 소수부는 한 자리만. 4.5 -> 사점오
    return f"{sino(whole)}점{_DIGITS[frac]}킬로미터"


def pace_text(seconds: int) -> str:
    """페이스(초)를 읽는 문자열.

      180 -> 육분   (X)  180초는 3분이다
      180 -> 삼분
      303 -> 오분 삼초   (영삼초 아님)
      720 -> 십이분      (0초는 생략)
    """
    if not isinstance(seconds, int) or isinstance(seconds, bool):
        raise TypeError(f"정수 초가 필요합니다: {seconds!r}")
    if seconds <= 0:
        raise ValueError(f"페이스는 0보다 커야 합니다: {seconds}")

    minutes, sec = divmod(seconds, 60)
    if sec == 0:
        return sino(minutes) + "분"
    # 한 자리 초 앞에 영을 붙이지 않는다. 3초 -> 삼초
    return f"{sino(minutes)}분 {sino(sec)}초"


# 시간 단위만 고유어 수사를 쓴다. "일시간"은 한국어에서 쓰지 않는 표현이라
# hangul_literal 규칙의 유일한 예외로 둔다. 분·초·거리·심박수는 한자어 그대로다.
_NATIVE_HOURS = {1: "한", 2: "두", 3: "세", 4: "네", 5: "다섯",
                 6: "여섯", 7: "일곱", 8: "여덟", 9: "아홉", 10: "열"}


def hour_text(n: int) -> str:
    """시간을 읽는 문자열. 1~10시간. 고유어 수사를 쓴다.

      1  -> 한시간
      10 -> 열시간
    """
    if not isinstance(n, int) or isinstance(n, bool):
        raise TypeError(f"정수가 필요합니다: {n!r}")
    if n not in _NATIVE_HOURS:
        raise ValueError(f"지원 범위 1~10시간을 벗어났습니다: {n}")
    return _NATIVE_HOURS[n] + "시간"


def minute_text(n: int) -> str:
    """분을 읽는 문자열. 1~59분.

      1  -> 일분
      37 -> 삼십칠분
    """
    if not isinstance(n, int) or isinstance(n, bool):
        raise TypeError(f"정수가 필요합니다: {n!r}")
    if not 1 <= n <= 59:
        raise ValueError(f"지원 범위 1~59분을 벗어났습니다: {n}")
    return sino(n) + "분"


def bpm_text(n: int) -> str:
    """심박수를 읽는 문자열. 40~220bpm. '회'는 붙여 쓴다.

      40  -> 사십회
      152 -> 백오십이회
    """
    if not isinstance(n, int) or isinstance(n, bool):
        raise TypeError(f"정수가 필요합니다: {n!r}")
    if not 40 <= n <= 220:
        raise ValueError(f"지원 범위 40~220bpm을 벗어났습니다: {n}")
    return sino(n) + "회"

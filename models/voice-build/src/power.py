"""실행 중 시스템 유휴 절전 방지.

노트북에서 긴 배치 중 Modern Standby 에 들어가면 작업이 그대로 멈춘다.
실측: 후보 하나에 57.6분 소요, 나머지는 1분. 그 구간 GPU 는 유휴였고
Windows 이벤트 로그에 56분짜리 대기 모드 진입/종료가 남아 있었다.

프로세스 수명 동안만 유효한 요청이며 시스템 전원 설정을 바꾸지 않는다.
"""
from __future__ import annotations

import sys

_ES_CONTINUOUS = 0x80000000
_ES_SYSTEM_REQUIRED = 0x00000001


def keep_awake() -> object | None:
    """유휴 절전을 막는다. 반환값을 release_awake 에 넘겨 해제한다.

    주의: Modern Standby(S0ix) 환경에서는 이 요청이 무시될 수 있다.
    확실히 막으려면 OS 전원 설정의 유휴 절전 시간을 조정해야 한다.
    """
    if sys.platform != "win32":
        return None
    try:
        import ctypes

        k32 = ctypes.windll.kernel32
        if k32.SetThreadExecutionState(_ES_CONTINUOUS | _ES_SYSTEM_REQUIRED) == 0:
            print("  ! 절전 방지 요청이 거부되었습니다. 긴 실행 중 절전에 유의하세요.")
            return None
        print("  절전 방지: 활성 (프로세스 종료 시 자동 해제)")
        return k32
    except Exception as e:
        print(f"  ! 절전 방지 설정 실패({type(e).__name__}). 긴 실행 중 절전에 유의하세요.")
        return None


def release_awake(handle: object | None) -> None:
    if handle is None:
        return
    try:
        handle.SetThreadExecutionState(_ES_CONTINUOUS)
    except Exception:
        pass

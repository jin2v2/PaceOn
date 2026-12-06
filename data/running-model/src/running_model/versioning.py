"""알고리즘 버전과 설정 해시 (저장 설계 §2.9 ``model_versions``, §7-2 멱등 키).

모든 B·C층 행은 ``algo_version``과 ``config_hash``를 가진다. 같은 (대상, algo_version)이면 결과가 같아야 한다.
"""

from __future__ import annotations

import dataclasses
import hashlib
import json
from types import MappingProxyType
from typing import Any

from .config import DEFAULT_CONFIG, Config

# 규칙 또는 상수가 바뀌면 올린다. 형식 YYYY.MM.DD-n (저장 설계 §2.9 예시 형식)
ALGO_VERSION = "2026.09.26-1"


def _plain(value: Any) -> Any:
    if dataclasses.is_dataclass(value) and not isinstance(value, type):
        return {f.name: _plain(getattr(value, f.name)) for f in dataclasses.fields(value)}
    if isinstance(value, (MappingProxyType, dict)):
        return {str(k): _plain(v) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [_plain(v) for v in value]
    return value


def config_json(cfg: Config = DEFAULT_CONFIG) -> dict[str, Any]:
    """§8 상수 전체를 JSON 가능한 dict로. ``model_versions.config_json``에 그대로 저장한다."""
    return _plain(cfg)


def config_hash(cfg: Config = DEFAULT_CONFIG) -> str:
    """상수 세트 지문. 키 정렬·구분자 고정 JSON의 sha256 앞 16 hex."""
    canonical = json.dumps(config_json(cfg), sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:16]

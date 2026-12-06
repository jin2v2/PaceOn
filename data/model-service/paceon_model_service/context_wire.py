"""Strict wire decoding of the existing model dataclasses; no service Entity defaults."""

from __future__ import annotations

import collections.abc
import dataclasses
import enum
import types
import typing
from datetime import date, datetime
from typing import Any


def decode_typed(expected: Any, value: Any) -> Any:
    """Decode a JSON-ready dataclass without dropping unknown or absent fields."""
    if expected is Any:
        return value
    origin = typing.get_origin(expected)
    args = typing.get_args(expected)
    if origin in (typing.Union, types.UnionType):
        if value is None and type(None) in args:
            return None
        errors = []
        for candidate in args:
            if candidate is type(None):
                continue
            try:
                return decode_typed(candidate, value)
            except (TypeError, ValueError) as exc:
                errors.append(str(exc))
        raise ValueError("Value does not match any union member: " + "; ".join(errors))
    if dataclasses.is_dataclass(expected):
        if not isinstance(value, dict):
            raise ValueError(f"{expected.__name__} must be an object")
        fields = dataclasses.fields(expected)
        names = {field.name for field in fields}
        if set(value) != names:
            raise ValueError(f"{expected.__name__} fields differ: missing={sorted(names - set(value))}, "
                             f"extra={sorted(set(value) - names)}")
        hints = typing.get_type_hints(expected)
        return expected(**{field.name: decode_typed(hints[field.name], value[field.name]) for field in fields})
    if origin is tuple:
        if not isinstance(value, list):
            raise ValueError("Tuple wire value must be an array")
        if len(args) == 2 and args[1] is Ellipsis:
            return tuple(decode_typed(args[0], item) for item in value)
        if len(value) != len(args):
            raise ValueError("Tuple wire length differs")
        return tuple(decode_typed(item_type, item) for item_type, item in zip(args, value))
    if origin in (dict, collections.abc.Mapping):
        if not isinstance(value, dict) or any(not isinstance(key, str) for key in value):
            raise ValueError("Mapping wire value must be an object")
        value_type = args[1] if len(args) == 2 else Any
        return {key: decode_typed(value_type, item) for key, item in value.items()}
    if isinstance(expected, type) and issubclass(expected, enum.Enum):
        if not isinstance(value, str):
            raise ValueError("Enum wire value must be a string")
        return expected(value)
    if expected is datetime:
        if not isinstance(value, str):
            raise ValueError("datetime wire value must be a string")
        return datetime.fromisoformat(value.replace("Z", "+00:00"))
    if expected is date:
        if not isinstance(value, str):
            raise ValueError("date wire value must be a string")
        return date.fromisoformat(value)
    if expected is bool:
        if type(value) is not bool:
            raise ValueError("boolean wire value required")
        return value
    if expected is int:
        if type(value) is not int:
            raise ValueError("integer wire value required")
        return value
    if expected is float:
        if type(value) not in (int, float):
            raise ValueError("numeric wire value required")
        return float(value)
    if expected is str:
        if not isinstance(value, str):
            raise ValueError("string wire value required")
        return value
    raise TypeError(f"Unsupported model wire type: {expected!r}")

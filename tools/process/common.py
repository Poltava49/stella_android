"""Bounded JSON values, errors and immutable evidence observations."""

from __future__ import annotations

import hashlib
import json
import time
from dataclasses import dataclass
from typing import Any, Protocol, cast

MAX_INPUT = 1_048_576
MAX_ENTRY = 4_194_304
MAX_HISTORY = 67_108_864
OPERATIONS = (
    "validate_spec",
    "validate_test_plan",
    "check_transition",
    "record_evidence",
    "verify_candidate",
)
SCHEMA_CODES = {"E_USAGE", "E_LIMIT", "E_JSON", "E_SCHEMA", "E_PATH"}
ENV_CODES = {"E_ENV", "E_CONFLICT", "E_CORRUPT", "E_STORAGE_LIMIT", "E_OUTCOME_UNKNOWN"}


class Failure(Exception):
    """A stable, deliberately non-payload-bearing failure."""

    def __init__(self, code: str, path: str = "/environment") -> None:
        super().__init__(code)
        self.code = code
        self.path = path

    def error(self) -> dict[str, object]:
        return {"code": self.code, "path": self.path, "message": self.code}


@dataclass(frozen=True)
class Observation:
    evidence_hash: str
    verdict: str
    origin: str


class EvidenceProvider(Protocol):
    def lookup(self, evidence_hash: str) -> Observation: ...


def canonical(value: object) -> bytes:
    return json.dumps(
        value,
        sort_keys=True,
        ensure_ascii=False,
        allow_nan=False,
        separators=(",", ":"),
    ).encode("utf-8")


def digest(value: object) -> str:
    return hashlib.sha256(canonical(value)).hexdigest()


def bytes_digest(value: bytes) -> str:
    return hashlib.sha256(value).hexdigest()


def envelope(
    operation: str | None,
    failure: Failure | None = None,
    result: dict[str, object] | None = None,
) -> dict[str, object]:
    return {
        "schema_version": 1,
        "operation": operation,
        "ok": failure is None,
        "errors": [] if failure is None else [failure.error()],
        "result": result,
    }


def exit_code(response: dict[str, object]) -> int:
    if response["ok"] is True:
        return 0
    errors = response["errors"]
    errors = cast(list[Any], errors)
    codes = {item["code"] for item in errors if isinstance(item, dict)}
    if codes & ENV_CODES:
        return 3
    return 2 if codes & SCHEMA_CODES else 1


def json_tree(
    value: object,
    max_bytes: int = MAX_INPUT,
    *,
    max_depth: int = 16,
    max_nodes: int = 20_000,
) -> None:
    """Reject non-JSON Python values and cycles before serializing them."""
    nodes = 0
    active: set[int] = set()

    def walk(item: object, depth: int) -> None:
        nonlocal nodes
        nodes += 1
        if nodes > max_nodes or depth > max_depth:
            raise Failure("E_LIMIT", "/")
        typ = type(item)
        if typ in (dict, list):
            if id(item) in active:
                raise Failure("E_SCHEMA", "/")
            active.add(id(item))
            if typ is dict:
                item = cast(dict[str, Any], item)
                for key, child in item.items():
                    if type(key) is not str:
                        raise Failure("E_SCHEMA", "/")
                    if any(0xD800 <= ord(c) <= 0xDFFF for c in key):
                        raise Failure("E_SCHEMA", "/")
                    walk(child, depth + (type(child) in (dict, list)))
            else:
                item = cast(list[Any], item)
                for child in item:
                    walk(child, depth + (type(child) in (dict, list)))
            active.remove(id(item))
        elif typ is str:
            item = cast(str, item)
            if any(0xD800 <= ord(c) <= 0xDFFF for c in item):
                raise Failure("E_SCHEMA", "/")
        elif item is not None and typ not in (bool, int):
            raise Failure("E_SCHEMA", "/")

    walk(value, 1)
    try:
        encoded = canonical(value)
    except (ValueError, UnicodeError, RecursionError) as exc:
        raise Failure("E_SCHEMA", "/") from exc
    if len(encoded) > max_bytes:
        raise Failure("E_LIMIT", "/")


def parse_json(raw: bytes, max_bytes: int = MAX_INPUT, *, journal: bool = False) -> Any:
    if len(raw) > max_bytes:
        raise Failure("E_LIMIT", "/")

    def pairs(items: list[tuple[str, Any]]) -> dict[str, Any]:
        result: dict[str, Any] = {}
        for key, value in items:
            if key in result:
                raise Failure("E_JSON", "/")
            result[key] = value
        return result

    def forbidden(_: str) -> Any:
        raise Failure("E_JSON", "/")

    try:
        text = raw.decode("utf-8")
        if text.startswith("\ufeff"):
            raise Failure("E_JSON", "/")
        obj = json.loads(
            text,
            object_pairs_hook=pairs,
            parse_float=forbidden,
            parse_constant=forbidden,
        )
    except (UnicodeError, ValueError, RecursionError) as exc:
        raise Failure("E_JSON", "/") from exc
    json_tree(
        obj,
        max_bytes,
        max_depth=32 if journal else 16,
        max_nodes=25_000 if journal else 20_000,
    )
    return obj


class Budget:
    """An adapter-only monotonic budget shared by filesystem and Git I/O."""

    def __init__(self) -> None:
        self.deadline = time.monotonic() + 30.0
        self.git_calls = 0
        self.entry_bytes = 0

    def check(self) -> None:
        if time.monotonic() > self.deadline:
            raise Failure("E_ENV")

    def read_entry(self, size: int) -> None:
        self.entry_bytes += size
        if self.entry_bytes > MAX_HISTORY:
            raise Failure("E_STORAGE_LIMIT")
        self.check()

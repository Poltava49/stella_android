"""Offline structural validation of Q7 v1.1 artifacts; no semantic quality verdict."""

from __future__ import annotations

import hashlib
import json
import re
from typing import Any, cast

MODEL_SHA = "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5"
MODEL_REV = "daeb8e2d528a760970442092f6bf1e55c3b659eb"
NATIVE_REV = "6db905fd7330a1684474c418282effaf8f418a6a"
FIXTURE_SHA = "57a9ad332a8931bfa1b1130a26310c3a686a9106b2b6b3a02433d4eee5f69b39"
IDS = tuple(f"Q{i:02}" for i in range(1, 8))
PIN_CONSTANTS = {
    "model_bytes": 1282439264,
    "model_sha256": MODEL_SHA,
    "model_revision": MODEL_REV,
    "native_source_revision": NATIVE_REV,
    "fixture_manifest_sha256": FIXTURE_SHA,
    "top_k": 20,
    "top_p": 0.8,
    "temperature": 0.7,
    "seed": 42,
    "context": 2048,
    "batch": 128,
    "max_tokens": 256,
    "deadline_ms": 120000,
    "output_cap_bytes": 4096,
}
HASH_PINS = {
    "source_manifest_sha256",
    "app_apk_sha256",
    "test_apk_sha256",
    "native_library_sha256",
}
TEXT_PINS = {"device_fingerprint", "device_abi"}
INT_PINS = {"device_api", "device_ram_bytes"}
PIN_KEYS = (
    set(PIN_CONSTANTS)
    | HASH_PINS
    | TEXT_PINS
    | INT_PINS
    | {"source_revision", "prompts"}
)
RESULT_KEYS = {
    "id",
    "phase",
    "attempt",
    "elapsed_ms",
    "terminal",
    "raw_final",
    "raw_final_sha256",
    "parse",
    "cleanup",
    "error_code",
}
TERMINALS = {
    "Generated",
    "Cancelled",
    "OutputLimit",
    "GenerationLimit",
    "ResourceLimit",
    "EngineFailure",
    "CleanupUnknown",
    "Withdrawn",
    "REJECTED",
}
PARSES = {"READY", "INSUFFICIENT_SOURCE_CONTENT", "INVALID_OUTPUT", "OUTPUT_LIMIT"}
ERRORS = {
    "ADMISSION_REJECTED",
    "CANCELLED",
    "OUTPUT_LIMIT",
    "GENERATION_LIMIT",
    "RESOURCE_LIMIT",
    "ENGINE_FAILURE",
    "CLEANUP_UNKNOWN",
    "WITHDRAWN",
    "INVALID_OUTPUT",
    "INFRASTRUCTURE_FAILURE",
}


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def keys(value: Any, expected: set[str]) -> None:
    require(type(value) is dict and set(value) == expected, "Closed object keys")


def hex_value(value: Any, length: int) -> bool:
    return (
        type(value) is str and re.fullmatch(f"[0-9a-f]{{{length}}}", value) is not None
    )


def integer(value: Any, minimum: int = 0) -> bool:
    return type(value) is int and value >= minimum


def pairs(items: list[tuple[str, Any]]) -> dict[str, Any]:
    result: dict[str, Any] = {}
    for key, value in items:
        require(key not in result, "Duplicate key")
        result[key] = value
    return result


def bad_constant(_: str) -> None:
    raise ValueError("Non-JSON numeric constant")


def validate_run(data: bytes) -> dict[str, Any]:
    """Validate closed structural evidence, never actual pins/semantic truth/marker IO."""
    value = json.loads(
        data.decode("utf-8", errors="strict"),
        object_pairs_hook=pairs,
        parse_constant=bad_constant,
    )
    keys(value, {"schema_version", "run_id", "state", "pins", "results"})
    require(
        type(value["schema_version"]) is int and value["schema_version"] == 1, "Version"
    )
    require(hex_value(value["run_id"], 32), "Run id")
    state = value["state"]
    require(
        type(state) is str
        and state in {"PREPARING", "RUNNING", "COMPLETED", "STOPPED"},
        "Run state",
    )
    results = value["results"]
    require(type(results) is list and len(results) == 7, "Seven results")
    for record in results:
        keys(record, RESULT_KEYS)
    any_attempt = any(record["attempt"] == 1 for record in results)
    nullable = state == "PREPARING" or state == "STOPPED" and not any_attempt
    pins = value["pins"]
    keys(pins, PIN_KEYS)
    for name in PIN_KEYS - {"prompts"}:
        item = pins[name]
        if item is None and nullable:
            continue
        if name in PIN_CONSTANTS:
            expected = PIN_CONSTANTS[name]
            require(
                type(item) is type(expected) and item == expected, "Pinned constant"
            )
        elif name in HASH_PINS:
            require(hex_value(item, 64), "Hash pin")
        elif name == "source_revision":
            require(hex_value(item, 40), "Source revision")
        elif name in TEXT_PINS:
            require(type(item) is str and bool(item.strip()), "Device text")
        else:
            require(integer(item, 1), "Device integer")
    prompts = pins["prompts"]
    require(type(prompts) is list and len(prompts) == 7, "Seven prompt pins")
    for identity, prompt in zip(IDS, prompts, strict=True):
        keys(prompt, {"id", "canonical_question_sha256", "wrapped_prompt_sha256"})
        require(prompt["id"] == identity, "Prompt order")
        for name in ("canonical_question_sha256", "wrapped_prompt_sha256"):
            require(
                prompt[name] is None and nullable or hex_value(prompt[name], 64),
                "Prompt hash",
            )
    phases = []
    for identity, record in zip(IDS, results, strict=True):
        require(record["id"] == identity, "Result order")
        phase = record["phase"]
        require(
            type(phase) is str
            and phase in {"NOT_RUN", "RUNNING", "SETTLED", "UNKNOWN"},
            "Phase",
        )
        phases.append(phase)
        require(
            type(record["attempt"]) is int and record["attempt"] in {0, 1}, "Attempt"
        )
        require(
            record["elapsed_ms"] is None or integer(record["elapsed_ms"]), "Elapsed"
        )
        for name, allowed in (
            ("terminal", TERMINALS),
            ("parse", PARSES),
            ("error_code", ERRORS),
        ):
            require(
                record[name] is None
                or type(record[name]) is str
                and record[name] in allowed,
                "Closed enum",
            )
        require(
            type(record["cleanup"]) is str
            and record["cleanup"] in {"NOT_STARTED", "CONFIRMED", "UNKNOWN"},
            "Cleanup",
        )
        if phase == "NOT_RUN":
            require(
                record["attempt"] == 0 and record["cleanup"] == "NOT_STARTED",
                "Not-run metadata",
            )
            require(
                all(
                    record[k] is None
                    for k in (
                        "elapsed_ms",
                        "terminal",
                        "raw_final",
                        "raw_final_sha256",
                        "parse",
                        "error_code",
                    )
                ),
                "Not-run observations",
            )
        else:
            require(record["attempt"] == 1, "Started attempt")
        if phase == "RUNNING":
            require(
                all(
                    record[k] is None
                    for k in ("terminal", "raw_final", "raw_final_sha256", "parse")
                ),
                "Running final",
            )
        if phase == "SETTLED":
            require(
                record["elapsed_ms"] is not None
                and record["terminal"] is not None
                and record["cleanup"] == "CONFIRMED",
                "Settled proof",
            )
        if phase == "UNKNOWN":
            require(
                record["cleanup"] == "UNKNOWN" and state == "STOPPED", "Unknown cleanup"
            )
        if record["terminal"] == "CleanupUnknown":
            require(
                phase == "UNKNOWN" and state == "STOPPED",
                "CleanupUnknown cannot settle",
            )
        if phase == "SETTLED" and record["terminal"] == "Generated":
            raw = record["raw_final"]
            require(type(raw) is str and record["parse"] is not None, "Generated final")
            encoded = raw.encode("utf-8", errors="strict")
            require(
                len(encoded) <= 4096 and hex_value(record["raw_final_sha256"], 64),
                "Generated bound/hash",
            )
            require(
                hashlib.sha256(encoded).hexdigest() == record["raw_final_sha256"],
                "Final hash mismatch",
            )
        else:
            require(
                all(
                    record[k] is None
                    for k in ("raw_final", "raw_final_sha256", "parse")
                ),
                "Only settled Generated has raw/parse",
            )
    # Sequential invocation: a completed prefix, at most one active/unknown, then NOT_RUN.
    cursor = 0
    while cursor < 7 and phases[cursor] == "SETTLED":
        cursor += 1
    if cursor < 7 and phases[cursor] in {"RUNNING", "UNKNOWN"}:
        cursor += 1
    require(all(p == "NOT_RUN" for p in phases[cursor:]), "Fixed sequential order")
    if state == "PREPARING":
        require(all(p == "NOT_RUN" for p in phases), "Preparing cannot generate")
    if state == "COMPLETED":
        require(all(p == "SETTLED" for p in phases), "Completed processing")
    if state == "STOPPED":
        require("RUNNING" not in phases, "Stopped unresolved attempt must be UNKNOWN")
    return cast(dict[str, Any], value)


def validate_checkpoints(checkpoints: list[bytes]) -> dict[str, Any]:
    """Validate retained complete checkpoint sequence; exclusive marker is SOURCE/collector proof."""
    require(bool(checkpoints), "No checkpoints")
    previous: dict[str, Any] | None = None
    frozen: dict[str, Any] | None = None
    for data in checkpoints:
        current = validate_run(data)
        if previous is None:
            require(
                current["state"] == "PREPARING", "Initial preparing checkpoint required"
            )
        if current["state"] in {"RUNNING", "COMPLETED"} or any(
            r["attempt"] for r in current["results"]
        ):
            if frozen is None:
                frozen = current["pins"]
            require(current["pins"] == frozen, "Frozen pin mutation")
        if previous is not None:
            require(current["run_id"] == previous["run_id"], "Invocation changed")
            require(
                previous["state"] not in {"COMPLETED", "STOPPED"},
                "No resume after terminal checkpoint",
            )
            require(
                not (
                    previous["state"] == "RUNNING" and current["state"] == "PREPARING"
                ),
                "No preparing reset",
            )
            for old, new in zip(previous["results"], current["results"], strict=True):
                require(new["attempt"] >= old["attempt"], "No retry/reset")
                if old["phase"] in {"SETTLED", "UNKNOWN"}:
                    require(new == old, "First final/error immutable")
                if old["phase"] == "NOT_RUN" and new["phase"] != "NOT_RUN":
                    require(new["phase"] == "RUNNING", "Checkpoint before generation")
                if old["error_code"] is not None:
                    require(
                        new["error_code"] == old["error_code"], "First error immutable"
                    )
        previous = current
    return current

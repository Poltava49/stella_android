"""Closed JSON schema; JSON values never select executables."""

from __future__ import annotations

import json
import re
from typing import Any

from . import pins
from .common import Failure, MIB, require


def keys(value: Any, expected: set[str]) -> None:
    require(
        type(value) is dict and set(value) == expected,
        "E_SCHEMA",
        "Closed object fields mismatch",
    )


def sha(value: Any, width: int) -> None:
    require(
        type(value) is str
        and re.fullmatch("[0-9a-f]{" + str(width) + "}", value) is not None,
        "E_SCHEMA",
        "Invalid digest or commit",
    )


def validate_manifest(value: Any) -> dict[str, Any]:
    keys(
        value,
        {"schema_version", "application_id", "apks", "model", "build", "acceptance"},
    )
    require(
        type(value["schema_version"]) is int and value["schema_version"] == 1,
        "E_SCHEMA",
        "Invalid schema version",
    )
    require(value["application_id"] == pins.APP, "E_SCHEMA", "Invalid application")
    keys(value["apks"], {"current", "rollback"})
    for role, filename, version, name, base in (
        ("current", pins.CURRENT, 5, "0.5.0", pins.BASE),
        ("rollback", pins.ROLLBACK, 6, "0.4.0-rollback.6", pins.ROLLBACK_BASE),
    ):
        apk = value["apks"][role]
        keys(
            apk,
            {
                "file",
                "bytes",
                "sha256",
                "certificate_sha256",
                "build_commit",
                "software_base_commit",
                "version_code",
                "version_name",
                "min_sdk",
                "abis",
            },
        )
        require(
            apk["file"] == filename and apk["software_base_commit"] == base,
            "E_SCHEMA",
            "Invalid APK identity",
        )
        require(
            type(apk["bytes"]) is int and apk["bytes"] > 0,
            "E_SCHEMA",
            "Invalid APK size",
        )
        require(
            type(apk["version_code"]) is int
            and apk["version_code"] == version
            and apk["version_name"] == name
            and type(apk["min_sdk"]) is int
            and apk["min_sdk"] == 33,
            "E_SCHEMA",
            "Invalid APK version",
        )
        for field in ("sha256", "certificate_sha256"):
            sha(apk[field], 64)
        sha(apk["build_commit"], 40)
        abis = apk["abis"]
        require(
            type(abis) is list
            and all(type(x) is str for x in abis)
            and len(abis) == len(set(abis))
            and "arm64-v8a" in abis
            and set(abis) <= {"arm64-v8a", "x86_64"},
            "E_SCHEMA",
            "Invalid ABI set",
        )
    require(
        value["apks"]["current"]["build_commit"] == pins.T,
        "E_SOURCE",
        "Current source pin mismatch",
    )
    keys(value["model"], set(pins.MODEL) | {"downloaded"})
    for field, expected in pins.MODEL.items():
        require(
            type(value["model"][field]) is type(expected)
            and value["model"][field] == expected,
            "E_SCHEMA",
            "Model pin mismatch",
        )
    require(
        type(value["model"]["downloaded"]) is bool,
        "E_SCHEMA",
        "Invalid model observation",
    )
    keys(
        value["build"],
        set(pins.BUILD) | {"rollback_version_patch_sha256", "kit_commit"},
    )
    for field, expected in pins.BUILD.items():
        require(
            type(value["build"][field]) is str and value["build"][field] == expected,
            "E_SCHEMA",
            "Build pin mismatch",
        )
    sha(value["build"]["kit_commit"], 40)
    sha(value["build"]["rollback_version_patch_sha256"], 64)
    a = value["acceptance"]
    keys(
        a,
        {
            "software_ci_url",
            "software_candidate_commit",
            "hardware_status",
            "installed_certificate_status",
        },
    )
    require(
        a["software_ci_url"] == pins.URL
        and a["software_candidate_commit"] == pins.T
        and a["hardware_status"] == "pending"
        and a["installed_certificate_status"]
        in ("unverified", "matches_prior_artifact"),
        "E_SCHEMA",
        "Invalid acceptance provenance",
    )
    return dict(value)


def parse_manifest(raw: bytes) -> dict[str, Any]:
    require(len(raw) <= MIB, "E_LIMIT", "Manifest exceeds byte limit")

    def pairs(items: list[tuple[str, Any]]) -> dict[str, Any]:
        result: dict[str, Any] = {}
        for key, value in items:
            require(key not in result, "E_SCHEMA", "Duplicate JSON field")
            result[key] = value
        return result

    def constant(_: str) -> None:
        raise Failure("E_SCHEMA", "Nonfinite JSON value")

    try:
        return validate_manifest(
            json.loads(
                raw.decode("utf-8"), object_pairs_hook=pairs, parse_constant=constant
            )
        )
    except (ValueError, UnicodeError, RecursionError, TypeError) as failure:
        raise Failure("E_SCHEMA", "Malformed manifest") from failure

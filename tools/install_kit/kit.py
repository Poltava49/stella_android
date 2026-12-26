"""Closed inventory, provenance and final-byte observations shared by both operations."""

from __future__ import annotations

import json
import os
import shutil
import tempfile
from pathlib import Path
from typing import Any

from . import apk, pins, source
from .common import Budget, MIB, digest, read, require, safe_path
from .publish import publish_noreplace
from .schema import parse_manifest, validate_manifest


def inventory(directory: Path) -> None:
    safe_path(directory, directory=True)
    found: set[str] = set()
    parents = {
        str(p) for name in pins.PAYLOAD for p in Path(name).parents if str(p) != "."
    }
    for parent, directories, files in os.walk(directory, followlinks=False):
        base = Path(parent)
        for name in directories:
            path = base / name
            require(
                not path.is_symlink()
                and path.relative_to(directory).as_posix() in parents
            )
        for name in files:
            path = safe_path(base / name)
            require(
                not path.stat().st_mode & 0o111, message="Executable payload rejected"
            )
            found.add(path.relative_to(directory).as_posix())
    require(found == set(pins.PAYLOAD), message="Kit inventory mismatch")


def observations(
    directory: Path,
    tools: Path,
    env: dict[str, str],
    budget: Budget,
    prior: Path | None,
) -> dict[str, dict[str, Any]]:
    observed = {
        role: apk.inspect(directory / name, tools, env, budget)
        for role, name in (("current", pins.CURRENT), ("rollback", pins.ROLLBACK))
    }
    require(
        observed["current"]["certificate_sha256"]
        == observed["rollback"]["certificate_sha256"],
        message="APK certificates differ",
    )
    if prior is not None:
        digest(prior, budget)
        certificate = apk.certificate(prior, tools, env, budget)
        require(
            certificate == observed["current"]["certificate_sha256"],
            message="Prior certificate differs",
        )
    return observed


def verify(
    directory: Path,
    manifest: dict[str, Any],
    payload: dict[str, bytes],
    patch: str,
    observed: dict[str, dict[str, Any]],
    budget: Budget,
    prior: Path | None,
) -> None:
    validate_manifest(manifest)
    inventory(directory)
    require(
        manifest["build"]["rollback_version_patch_sha256"] == patch,
        "E_SOURCE",
        "Rollback patch digest differs",
    )
    require(
        manifest["acceptance"]["installed_certificate_status"]
        != "matches_prior_artifact"
        or prior is not None,
        message="Prior artifact is required",
    )
    for role, data in observed.items():
        expected = manifest["apks"][role]
        require(
            data.pop("application_id", None) == pins.APP,
            message="APK application differs",
        )
        require(
            all(expected[key] == value for key, value in data.items()),
            message="APK facts differ",
        )
    for path, content in payload.items():
        require(
            read(directory / path, budget) == content, "E_SOURCE", "Git payload differs"
        )
    budget.tick()


def copy_apk(source_path: Path, target: Path, budget: Budget) -> None:
    safe_path(source_path)
    total = 0
    with source_path.open("rb") as incoming, target.open("xb") as outgoing:
        while True:
            budget.tick()
            block = incoming.read(MIB)
            if not block:
                break
            total += len(block)
            require(total <= 512 * MIB, "E_LIMIT", "Artifact byte limit exceeded")
            outgoing.write(block)
    require(total > 0)
    target.chmod(0o644)


def prepare(args: dict[str, str], budget: Budget) -> None:
    output = Path(args["output"]).absolute()
    safe_path(output.parent, directory=True)
    require(not os.path.lexists(output), message="Output already exists")
    tools, env = apk.environment(Path(args["sdk-root"]), budget)
    payload, patch = source.collect(
        Path(args["source-repo"]),
        args["current-commit"],
        args["rollback-commit"],
        args["kit-commit"],
        budget,
    )
    downloaded = False
    if "model-cache" in args:
        size, hashed = digest(
            Path(args["model-cache"]), budget, maximum=int(str(pins.MODEL["bytes"]))
        )
        require(
            size == pins.MODEL["bytes"] and hashed == pins.MODEL["sha256"],
            message="Model cache pin differs",
        )
        downloaded = True
    stage = Path(tempfile.mkdtemp(prefix=".samantha-kit-", dir=output.parent))
    try:
        for flag, name in (
            ("current-apk", pins.CURRENT),
            ("rollback-apk", pins.ROLLBACK),
        ):
            copy_apk(Path(args[flag]), stage / name, budget)
        for name, data in payload.items():
            target = stage / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
            target.chmod(0o644)
        prior = Path(args["prior-apk"]) if "prior-apk" in args else None
        observed = observations(stage, tools, env, budget, prior)
        apks = {}
        for role, filename, base in (
            ("current", pins.CURRENT, pins.BASE),
            ("rollback", pins.ROLLBACK, pins.ROLLBACK_BASE),
        ):
            apks[role] = {
                key: value
                for key, value in observed[role].items()
                if key != "application_id"
            }
            apks[role].update(
                file=filename,
                build_commit=args[role + "-commit"],
                software_base_commit=base,
            )
        manifest = {
            "schema_version": 1,
            "application_id": pins.APP,
            "apks": apks,
            "model": {**pins.MODEL, "downloaded": downloaded},
            "build": {
                **pins.BUILD,
                "rollback_version_patch_sha256": patch,
                "kit_commit": args["kit-commit"],
            },
            "acceptance": {
                "software_ci_url": pins.URL,
                "software_candidate_commit": pins.T,
                "hardware_status": "pending",
                "installed_certificate_status": "matches_prior_artifact"
                if prior
                else "unverified",
            },
        }
        (stage / "manifest.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )
        (stage / "manifest.json").chmod(0o644)
        manifest = parse_manifest(read(stage / "manifest.json", budget))
        verify(stage, manifest, payload, patch, observed, budget, prior)
        publish_noreplace(stage, output)
    finally:
        if stage.exists():
            shutil.rmtree(stage)


def validate(args: dict[str, str], budget: Budget) -> None:
    directory = Path(args["kit"]).absolute()
    inventory(directory)
    manifest = parse_manifest(read(directory / "manifest.json", budget))
    tools, env = apk.environment(Path(args["sdk-root"]), budget)
    payload, patch = source.collect(
        Path(args["source-repo"]),
        manifest["apks"]["current"]["build_commit"],
        manifest["apks"]["rollback"]["build_commit"],
        manifest["build"]["kit_commit"],
        budget,
    )
    prior = Path(args["prior-apk"]) if "prior-apk" in args else None
    observed = observations(directory, tools, env, budget, prior)
    verify(directory, manifest, payload, patch, observed, budget, prior)

"""Prepare one verified local TinyASR pair; this tool never acquires artifacts."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import stat
import tempfile
import zlib
from pathlib import Path
from typing import IO, TypedDict

ENGINE_REVISION = "c2e03f26442ab2e4b9e14c3919a85eede2f86d84"
REPOSITORY_REVISION = "0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239"
ASR_COMPRESSED_BYTES = 33400935
ASR_COMPRESSED_SHA256 = (
    "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53"
)
VAD_COMPRESSED_BYTES = 1936861
VAD_COMPRESSED_SHA256 = (
    "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"
)
MAX_ASR_BYTES = 256 * 1024 * 1024
MAX_VAD_BYTES = 16 * 1024 * 1024
MAX_TOTAL_BYTES = 272 * 1024 * 1024
RESERVE_BYTES = 32 * 1024 * 1024
# Eight-KiB input/output chunks leave room for tails and replacement temporaries
# within the 64-KiB application byte-buffer budget; no whole payload is retained.
BLOCK_BYTES = 8 * 1024
MARKER = ".tinyasr-owned-v1"
MARKER_CONTENT = b"samantha-tinyasr-assets-v1\n"
MANIFEST_NAME = "manifest.json"
READY_NAME = "ready.json"
PAIR_FILES = frozenset({"asr.tzf", "vad.onnx", MANIFEST_NAME, READY_NAME, MARKER})


class FileEntry(TypedDict):
    role: str
    path: str
    compressedBytes: int
    compressedSha256: str
    bytes: int
    sha256: str


class Manifest(TypedDict):
    version: int
    engineRevision: str
    apiVersion: int
    repositoryRevision: str
    files: list[FileEntry]


def _integer(value: object) -> int:
    if type(value) is not int or value < 0 or value > (1 << 63) - 1:
        raise ValueError("Invalid TinyASR byte count or version")
    return value


def _sha256(value: object) -> str:
    if not isinstance(value, str) or re.fullmatch(r"[0-9a-f]{64}", value) is None:
        raise ValueError("Invalid TinyASR SHA256")
    return value


def _file_entry(value: object) -> FileEntry:
    keys = {"role", "path", "compressedBytes", "compressedSha256", "bytes", "sha256"}
    if not isinstance(value, dict) or set(value) != keys:
        raise ValueError("Invalid TinyASR payload fields")
    role = value["role"]
    expected_path = {"ASR": "asr.tzf", "VAD": "vad.onnx"}
    if not isinstance(role, str) or role not in expected_path:
        raise ValueError("Invalid TinyASR payload role")
    if value["path"] != expected_path[role]:
        raise ValueError("Invalid TinyASR payload path")
    size = _integer(value["bytes"])
    maximum = MAX_ASR_BYTES if role == "ASR" else MAX_VAD_BYTES
    if size > maximum:
        raise ValueError("TinyASR payload exceeds its role limit")
    return {
        "role": role,
        "path": expected_path[role],
        "compressedBytes": _integer(value["compressedBytes"]),
        "compressedSha256": _sha256(value["compressedSha256"]),
        "bytes": size,
        "sha256": _sha256(value["sha256"]),
    }


def validate_manifest(value: object) -> Manifest:
    """Accept only the frozen official pair; raw pins must be supplied, not guessed."""
    keys = {"version", "engineRevision", "apiVersion", "repositoryRevision", "files"}
    if not isinstance(value, dict) or set(value) != keys:
        raise ValueError("Invalid TinyASR manifest fields")
    if _integer(value["version"]) != 1 or _integer(value["apiVersion"]) != 10:
        raise ValueError("Unsupported TinyASR manifest/API version")
    if value["engineRevision"] != ENGINE_REVISION:
        raise ValueError("Unexpected TinyASR engine revision")
    if value["repositoryRevision"] != REPOSITORY_REVISION:
        raise ValueError("Unexpected TinyASR repository revision")
    raw_files = value["files"]
    if not isinstance(raw_files, list) or len(raw_files) != 2:
        raise ValueError("TinyASR requires exactly ASR and VAD")
    files = [_file_entry(item) for item in raw_files]
    if {item["role"] for item in files} != {"ASR", "VAD"}:
        raise ValueError("Duplicate or missing TinyASR role")
    for item in files:
        expected_size, expected_hash = (
            (ASR_COMPRESSED_BYTES, ASR_COMPRESSED_SHA256)
            if item["role"] == "ASR"
            else (VAD_COMPRESSED_BYTES, VAD_COMPRESSED_SHA256)
        )
        if (item["compressedBytes"], item["compressedSha256"]) != (
            expected_size,
            expected_hash,
        ):
            raise ValueError("TinyASR archive does not match the official pin")
    if sum(item["bytes"] for item in files) > MAX_TOTAL_BYTES:
        raise ValueError("TinyASR pair exceeds its byte limit")
    return {
        "version": 1,
        "engineRevision": ENGINE_REVISION,
        "apiVersion": 10,
        "repositoryRevision": REPOSITORY_REVISION,
        "files": files,
    }


def _unique_object(pairs: list[tuple[str, object]]) -> dict[str, object]:
    result: dict[str, object] = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("Duplicate TinyASR JSON key")
        result[key] = value
    return result


def _invalid_constant(_: str) -> object:
    raise ValueError("Nonfinite TinyASR JSON value")


def _safe_path(path: Path) -> Path:
    if ".." in path.parts:
        raise ValueError("TinyASR paths must not traverse parents")
    absolute = path.absolute()
    for component in (absolute, *absolute.parents):
        try:
            mode = component.lstat().st_mode
        except FileNotFoundError:
            continue
        if stat.S_ISLNK(mode):
            raise ValueError("TinyASR paths must not contain symlinks")
        if component != absolute and not stat.S_ISDIR(mode):
            raise ValueError("TinyASR path parent is not a directory")
    return absolute


def _open_regular(path: Path) -> IO[bytes]:
    source = _safe_path(path)
    descriptor = os.open(source, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    stream = os.fdopen(descriptor, "rb")
    if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
        stream.close()
        raise ValueError("TinyASR input is not a regular file")
    return stream


def load_manifest(path: Path) -> Manifest:
    with _open_regular(path) as source:
        value: object = json.load(
            source,
            object_pairs_hook=_unique_object,
            parse_constant=_invalid_constant,
        )
    return validate_manifest(value)


def extract_gzip(source: Path, destination: Path, entry: object) -> None:
    """Verify expected metadata while extracting into a fresh caller-owned stage file.

    This low-level primitive accepts synthetic metadata; production acceptance is
    exclusively validate_manifest/prepare_assets with their frozen archive pins.
    A failure may leave an unready partial stage file for its owner to discard.
    """
    expected = _file_entry(entry)
    destination = _safe_path(destination)
    compressed_hash = hashlib.sha256()
    raw_hash = hashlib.sha256()
    compressed_count = 0
    raw_count = 0
    decoder = zlib.decompressobj(wbits=31)
    with _open_regular(source) as incoming:
        if os.fstat(incoming.fileno()).st_size != expected["compressedBytes"]:
            raise ValueError("TinyASR archive size mismatch")
        with destination.open("xb") as output:
            while block := incoming.read(BLOCK_BYTES):
                compressed_count += len(block)
                if compressed_count > expected["compressedBytes"] or decoder.eof:
                    raise ValueError("Trailing TinyASR gzip member or data")
                compressed_hash.update(block)
                pending = block
                while pending:
                    try:
                        decoded = decoder.decompress(
                            pending, min(BLOCK_BYTES, expected["bytes"] - raw_count + 1)
                        )
                    except zlib.error as problem:
                        raise ValueError("Corrupt TinyASR gzip stream") from problem
                    pending = decoder.unconsumed_tail
                    raw_count += len(decoded)
                    if raw_count > expected["bytes"]:
                        raise ValueError("TinyASR decompression exceeds declared bytes")
                    raw_hash.update(decoded)
                    output.write(decoded)
                    if decoder.unused_data or (decoder.eof and pending):
                        raise ValueError("Trailing TinyASR gzip member or data")
            if not decoder.eof:
                raise ValueError("Truncated TinyASR gzip stream")
            if compressed_count != expected["compressedBytes"] or (
                compressed_hash.hexdigest() != expected["compressedSha256"]
            ):
                raise ValueError("TinyASR archive SHA256 or byte count mismatch")
            if raw_count != expected["bytes"] or (
                raw_hash.hexdigest() != expected["sha256"]
            ):
                raise ValueError("TinyASR payload SHA256 or byte count mismatch")
            output.flush()
            os.fsync(output.fileno())


def _owned_directory(path: Path, *, partial: bool = False) -> bool:
    _safe_path(path)
    if not path.is_dir():
        return False
    entries = list(path.iterdir())
    names = {item.name for item in entries}
    if MARKER not in names or not names <= PAIR_FILES:
        return False
    if not partial and names != PAIR_FILES:
        return False
    if any(not stat.S_ISREG(item.lstat().st_mode) for item in entries):
        return False
    with _open_regular(path / MARKER) as marker:
        return marker.read(len(MARKER_CONTENT) + 1) == MARKER_CONTENT


def _remove_owned_directory(path: Path, *, partial: bool = False) -> None:
    if not _owned_directory(path, partial=partial):
        raise ValueError("Refusing to delete an unowned TinyASR directory")
    # The closed, flat layout prevents recursive deletion of user directories.
    for child in path.iterdir():
        child.unlink()
    path.rmdir()


def _publication_target(output: Path) -> Path:
    output = _safe_path(output)
    if output.parent == output:
        raise ValueError("TinyASR output cannot be a filesystem root")
    backup = output.with_name(output.name + ".previous")
    _safe_path(backup)
    if backup.exists():
        raise ValueError("Previous TinyASR publication requires inspection")
    if output.exists() and not _owned_directory(output):
        raise ValueError("Refusing to replace unowned TinyASR output")
    return backup


def publish(stage: Path, output: Path) -> None:
    """Publish the complete pair with an addressed old-directory rollback."""
    stage = _safe_path(stage)
    output = _safe_path(output)
    backup = _publication_target(output)
    if stage.parent != output.parent or stage in (output, backup):
        raise ValueError("TinyASR stage must be a distinct sibling directory")
    if not _owned_directory(stage):
        raise ValueError("TinyASR stage is not a complete owned pair")
    had_current = output.exists()
    if had_current:
        output.rename(backup)
    try:
        stage.rename(output)
    except BaseException as problem:
        if had_current:
            if output.exists() or not backup.exists():
                raise RuntimeError(
                    "Unknown TinyASR rename outcome; inspect pair/backup"
                ) from problem
            try:
                backup.rename(output)
            except BaseException as rollback:
                raise RuntimeError("TinyASR rollback requires inspection") from rollback
        raise
    if had_current:
        _remove_owned_directory(backup)


def prepare_assets(
    manifest: Path, asr_gzip: Path, vad_gzip: Path, output: Path
) -> None:
    verified = load_manifest(manifest)
    sources = {"ASR": asr_gzip, "VAD": vad_gzip}
    for item in verified["files"]:
        with _open_regular(sources[item["role"]]) as source:
            if os.fstat(source.fileno()).st_size != item["compressedBytes"]:
                raise ValueError("TinyASR archive size mismatch")
    output = _safe_path(output)
    _publication_target(output)
    output.parent.mkdir(parents=True, exist_ok=True)
    _safe_path(output.parent)
    required = sum(item["bytes"] for item in verified["files"]) + RESERVE_BYTES
    if shutil.disk_usage(output.parent).free < required:
        raise ValueError("Insufficient space for TinyASR staging and reserve")
    stage = Path(tempfile.mkdtemp(prefix=".tinyasr-stage-", dir=output.parent))
    try:
        (stage / MARKER).write_bytes(MARKER_CONTENT)
        for item in verified["files"]:
            extract_gzip(sources[item["role"]], stage / item["path"], item)
        manifest_bytes = (json.dumps(verified, sort_keys=True) + "\n").encode("utf-8")
        (stage / MANIFEST_NAME).write_bytes(manifest_bytes)
        ready = {
            "version": 1,
            "manifestSha256": hashlib.sha256(manifest_bytes).hexdigest(),
        }
        (stage / READY_NAME).write_text(json.dumps(ready, sort_keys=True) + "\n")
        publish(stage, output)
    except BaseException as problem:
        if stage.exists():
            try:
                _remove_owned_directory(stage, partial=True)
            except BaseException:
                problem.add_note("TinyASR staging cleanup requires inspection")
        raise


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, required=True)
    parser.add_argument("--asr-gzip", type=Path, required=True)
    parser.add_argument("--vad-gzip", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    prepare_assets(args.manifest, args.asr_gzip, args.vad_gzip, args.output)


if __name__ == "__main__":
    main()

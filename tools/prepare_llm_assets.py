"""Prepare pinned CPU runtime sources and test-only LLM fixtures; never package Qwen."""

from __future__ import annotations

import argparse
import hashlib
import os
import shutil
import stat
import tarfile
import tempfile
import urllib.request
from collections.abc import Iterator
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import IO
from urllib.parse import urlsplit

RUNTIME_REVISION = "6db905fd7330a1684474c418282effaf8f418a6a"
FIXTURE_REVISION = "499bc8821c6b12b4e53c5bffcb21ec206f212d81"
QWEN_REVISION = "daeb8e2d528a760970442092f6bf1e55c3b659eb"
MAX_EXTRACT_BYTES = 256 * 1024 * 1024
MAX_FILES = 12000
MARKER = ".samantha-llm-generated"
MARKER_CONTENT = f"samantha-llm-source:{RUNTIME_REVISION}\n"


@dataclass(frozen=True)
class Artifact:
    name: str
    url: str
    sha256: str
    size: int


RUNTIME = Artifact(
    "llama.cpp-source.tar.gz",
    f"https://codeload.github.com/ggml-org/llama.cpp/tar.gz/{RUNTIME_REVISION}",
    "35a48bd37d0612954c71e2dec295b902eb9b56d5d8424df8aa2607323501aa16",
    41879818,
)
FIXTURE = Artifact(
    "stories260K.gguf",
    f"https://huggingface.co/ggml-org/models/resolve/{FIXTURE_REVISION}/tinyllamas/stories260K.gguf",
    "270cba1bd5109f42d03350f60406024560464db173c0e387d91f0426d3bd256d",
    1185376,
)
QWEN = Artifact(
    "Qwen3-1.7B-Q4_K_M.gguf",
    f"https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF/resolve/{QWEN_REVISION}/Qwen3-1.7B-Q4_K_M.gguf",
    "d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5",
    1282439264,
)


def digest(path: Path) -> str:
    result = hashlib.sha256()
    with path.open("rb") as source:
        while block := source.read(1024 * 1024):
            result.update(block)
    return result.hexdigest()


def verify(path: Path, artifact: Artifact) -> None:
    if (
        path.is_symlink()
        or not path.is_file()
        or path.stat().st_size != artifact.size
        or digest(path) != artifact.sha256
    ):
        raise ValueError("LLM artifact size or SHA256 mismatch")


def copy_bounded(source: IO[bytes], target: IO[bytes], maximum: int) -> int:
    count = 0
    while block := source.read(min(1024 * 1024, maximum - count + 1)):
        count += len(block)
        if count > maximum:
            raise ValueError("LLM content exceeds byte limit")
        target.write(block)
    return count


def download(artifact: Artifact, cache: Path) -> Path:
    if urlsplit(artifact.url).scheme != "https":
        raise ValueError("LLM downloads require HTTPS")
    if Path(artifact.name).name != artifact.name or artifact.name in ("", ".", ".."):
        raise ValueError("LLM cache filename must be a basename")
    if cache.is_symlink():
        raise ValueError("LLM cache cannot be a symlink")
    cache.mkdir(parents=True, exist_ok=True)
    destination = cache / artifact.name
    if destination.exists() or destination.is_symlink():
        verify(destination, artifact)
        return destination
    with tempfile.NamedTemporaryFile(
        dir=cache, prefix=".llm-download-", delete=False
    ) as target:
        temporary = Path(target.name)
        try:
            # S310: both URL schemes are checked and the full payload has a pinned hash.
            with urllib.request.urlopen(artifact.url, timeout=60) as response:  # noqa: S310
                if urlsplit(response.url).scheme != "https":
                    raise ValueError("LLM redirect must retain HTTPS")
                copy_bounded(response, target.file, artifact.size)
            target.flush()
            verify(temporary, artifact)
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)
    return destination


def safe_member(name: str, prefix: str) -> str:
    if "\\" in name or ":" in name or "\0" in name:
        raise ValueError("Invalid LLM archive path")
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts or path.as_posix() != name.rstrip("/"):
        raise ValueError("Invalid LLM archive path")
    if not path.parts or path.parts[0] != prefix:
        raise ValueError("Unexpected LLM archive root")
    relative = PurePosixPath(*path.parts[1:])
    return "" if str(relative) == "." else relative.as_posix()


def extract_source(archive: Path, destination: Path, prefix: str) -> None:
    """Validate the entire tar before writing any member. Never follow archive links."""
    with tarfile.open(archive, "r:gz") as source:
        entries: list[tuple[tarfile.TarInfo, str]] = []
        seen: set[str] = set()
        total = 0
        for index, info in enumerate(source):
            if index >= MAX_FILES:
                raise ValueError("Too many LLM source entries")
            name = safe_member(info.name, prefix)
            if name in seen:
                raise ValueError("Duplicate LLM archive path")
            seen.add(name)
            if not info.isfile() and not info.isdir():
                raise ValueError("Special LLM archive entry")
            if info.isfile():
                if not name or info.size < 0:
                    raise ValueError("Invalid LLM source member")
                total += info.size
                if total > MAX_EXTRACT_BYTES:
                    raise ValueError("LLM archive exceeds extracted byte limit")
                entries.append((info, name))
        if destination.exists() or destination.is_symlink():
            raise ValueError("LLM extraction requires a new directory")
        destination.mkdir(parents=True)
        for info, name in entries:
            output = destination / name
            output.parent.mkdir(parents=True, exist_ok=True)
            content = source.extractfile(info)
            if content is None:
                raise ValueError("Missing LLM source content")
            with content, output.open("xb") as target:
                if copy_bounded(content, target, info.size) != info.size:
                    raise ValueError("Truncated LLM archive member")


def owned_directory(path: Path) -> bool:
    marker = path / MARKER
    return (
        path.is_dir()
        and not path.is_symlink()
        and marker.is_file()
        and not marker.is_symlink()
        and marker.read_text() == MARKER_CONTENT
    )


def _bounded_digest(path: Path, expected_size: int) -> str | None:
    """Read at most the expected byte count plus one; errors are never cache hits."""
    result = hashlib.sha256()
    count = 0
    with path.open("rb") as source:
        while block := source.read(min(1024 * 1024, expected_size - count + 1)):
            count += len(block)
            if count > expected_size:
                return None
            result.update(block)
    return result.hexdigest() if count == expected_size else None


def _tree_paths(root: Path) -> Iterator[tuple[Path, os.stat_result]]:
    """Visit entries without following links; callers may stop at a proven mismatch."""
    if not stat.S_ISDIR(root.lstat().st_mode):
        raise ValueError("LLM comparison requires a real directory")
    pending = [Path()]
    while pending:
        relative = pending.pop()
        with os.scandir(root / relative) as entries:
            for entry in entries:
                child = relative / entry.name
                metadata = (root / child).lstat()
                if not (
                    stat.S_ISDIR(metadata.st_mode) or stat.S_ISREG(metadata.st_mode)
                ):
                    raise ValueError("Unsafe LLM output entry")
                yield child, metadata
                if stat.S_ISDIR(metadata.st_mode):
                    pending.append(child)


def _same_tree(stage: Path, destination: Path) -> bool:
    """Compare complete verified trees, bounded by stage paths and file sizes."""
    expected: dict[Path, tuple[int, int, str | None]] = {}
    for relative, metadata in _tree_paths(stage):
        regular = stat.S_ISREG(metadata.st_mode)
        checksum = (
            _bounded_digest(stage / relative, metadata.st_size) if regular else None
        )
        if regular and checksum is None:
            raise ValueError("LLM stage content changed during comparison")
        expected[relative] = (stat.S_IFMT(metadata.st_mode), metadata.st_size, checksum)
    count = 0
    for relative, metadata in _tree_paths(destination):
        count += 1
        if count > len(expected) or relative not in expected:
            return False
        kind, size, checksum = expected[relative]
        if stat.S_IFMT(metadata.st_mode) != kind:
            return False
        if stat.S_ISREG(metadata.st_mode) and (
            metadata.st_size != size
            or _bounded_digest(destination / relative, size) != checksum
        ):
            return False
    return count == len(expected)


def publish(stage: Path, destination: Path) -> None:
    backup = destination.with_name(destination.name + ".previous")
    if backup.exists() or backup.is_symlink():
        raise ValueError("Previous LLM publication requires inspection")
    if not owned_directory(stage):
        raise ValueError("LLM stage lacks ownership marker")
    if destination.is_symlink() or (
        destination.exists() and not owned_directory(destination)
    ):
        raise ValueError("Refusing to replace unowned LLM output")
    if destination.exists():
        if _same_tree(stage, destination):
            return
        destination.rename(backup)
    try:
        stage.rename(destination)
    except OSError:
        if backup.exists():
            backup.rename(destination)
        raise
    if backup.exists():
        shutil.rmtree(backup)


def install_file(source: Path, destination: Path, artifact: Artifact) -> None:
    """Publish a verified file without ever exposing partial contents."""
    verify(source, artifact)
    if destination.is_symlink():
        raise ValueError("Refusing to replace symlink LLM fixture")
    if source.resolve() == destination.resolve():
        return
    if destination.exists():
        metadata = destination.lstat()
        if (
            stat.S_ISREG(metadata.st_mode)
            and metadata.st_size == artifact.size
            and _bounded_digest(destination, artifact.size) == artifact.sha256
        ):
            return
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(
        dir=destination.parent, prefix=".llm-copy-", delete=False
    ) as target:
        temporary = Path(target.name)
        try:
            with source.open("rb") as content:
                copy_bounded(content, target.file, artifact.size)
            target.flush()
            verify(temporary, artifact)
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)


def validate_qwen_output(destination: Path, project: Path) -> None:
    if os.environ.get("CI", "").lower() != "true":
        raise ValueError("Large Qwen download is allowed only with CI=true")
    if destination.resolve().is_relative_to((project / "app").resolve()):
        raise ValueError("Qwen cannot be placed in any Android source or build output")


def prepare_assets(
    cache: Path,
    source_output: Path,
    test_output: Path,
    runtime: Artifact = RUNTIME,
    fixture: Artifact = FIXTURE,
) -> None:
    archive = download(runtime, cache)
    tiny = download(fixture, cache)
    source_output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(
        dir=source_output.parent, prefix=".llm-source-"
    ) as temporary:
        stage = Path(temporary) / "source"
        extract_source(archive, stage, f"llama.cpp-{RUNTIME_REVISION}")
        if (
            not (stage / "include/llama.h").is_file()
            or not (stage / "LICENSE").is_file()
        ):
            raise ValueError("Pinned runtime source lacks required files")
        (stage / MARKER).write_text(MARKER_CONTENT)
        publish(stage, source_output)
    install_file(tiny, test_output / FIXTURE.name, fixture)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path(".llm-cache"))
    parser.add_argument(
        "--source-output", type=Path, default=Path(".llm-cache/llama.cpp")
    )
    parser.add_argument(
        "--test-output", type=Path, default=Path("app/build/generated/llmTestAssets")
    )
    parser.add_argument("--qwen-output", type=Path)
    args = parser.parse_args()
    if args.qwen_output is not None:
        validate_qwen_output(args.qwen_output, Path.cwd())
        validate_qwen_output(args.cache / QWEN.name, Path.cwd())
    prepare_assets(args.cache, args.source_output, args.test_output)
    if args.qwen_output is not None:
        install_file(download(QWEN, args.cache), args.qwen_output, QWEN)


if __name__ == "__main__":
    main()

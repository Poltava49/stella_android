"""Prepare pinned public ASR assets without accepting partial or unchecked downloads."""

from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import stat
import tempfile
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path, PurePosixPath
from typing import IO
from urllib.parse import urlsplit

MODEL_SHA = "961d5ff98a17f4aa6de69864d0aa71fa5bac682301d2b5d17a3f24c5c99a46d4"
FIXTURE_SHA = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
MAX_DOWNLOAD_BYTES = 64 * 1024 * 1024
MAX_EXTRACT_BYTES = 160 * 1024 * 1024
MAX_FILES = 100


@dataclass(frozen=True)
class Artifact:
    name: str
    url: str
    sha256: str


MODEL = Artifact(
    "vosk-model-small-ru-0.22.zip",
    "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip",
    MODEL_SHA,
)
FIXTURE = Artifact(
    "asr-fixture.wav",
    "https://huggingface.co/alphacep/vosk-model-small-ru/resolve/"
    "4d68c4017bcfa44e2a79581f7933339e916a35da/test.wav",
    FIXTURE_SHA,
)


def digest(path: Path) -> str:
    result = hashlib.sha256()
    with path.open("rb") as source:
        while block := source.read(1024 * 1024):
            result.update(block)
    return result.hexdigest()


def verify(path: Path, expected: str, maximum: int) -> None:
    if path.stat().st_size > maximum or digest(path) != expected:
        raise ValueError("ASR artifact size or SHA256 mismatch")


def copy_bounded(source: IO[bytes], target: IO[bytes], maximum: int) -> int:
    count = 0
    while block := source.read(min(1024 * 1024, maximum - count + 1)):
        count += len(block)
        if count > maximum:
            raise ValueError("ASR content exceeds its byte limit")
        target.write(block)
    return count


def download(artifact: Artifact, cache: Path) -> Path:
    if urlsplit(artifact.url).scheme != "https":
        raise ValueError("ASR downloads require HTTPS")
    if Path(artifact.name).name != artifact.name:
        raise ValueError("ASR cache filename must be a basename")
    cache.mkdir(parents=True, exist_ok=True)
    destination = cache / artifact.name
    if destination.exists():
        # A damaged cache is an error, never silently accepted or redownloaded.
        verify(destination, artifact.sha256, MAX_DOWNLOAD_BYTES)
        return destination
    with tempfile.NamedTemporaryFile(
        dir=cache, prefix=".download-", delete=False
    ) as target:
        temporary = Path(target.name)
        try:
            # S310 is a false positive: the initial and final schemes are checked,
            # no credentials are sent, and the complete payload must match its pinned hash.
            with urllib.request.urlopen(artifact.url, timeout=30) as response:  # noqa: S310
                if urlsplit(response.url).scheme != "https":
                    raise ValueError("ASR redirect must retain HTTPS")
                copy_bounded(response, target.file, MAX_DOWNLOAD_BYTES)
            target.flush()
            verify(temporary, artifact.sha256, MAX_DOWNLOAD_BYTES)
            temporary.replace(destination)
        finally:
            temporary.unlink(missing_ok=True)
    return destination


def safe_member(name: str, prefix: str) -> str:
    if "\\" in name or ":" in name or "\0" in name:
        raise ValueError("Invalid ASR archive path")
    path = PurePosixPath(name)
    if path.is_absolute() or ".." in path.parts or path.as_posix() != name.rstrip("/"):
        raise ValueError("Invalid ASR archive path")
    if not path.parts or path.parts[0] != prefix:
        raise ValueError("Unexpected ASR archive root")
    relative = PurePosixPath(*path.parts[1:])
    return "" if str(relative) == "." else relative.as_posix()


def extract_model(
    archive: Path, target: Path, prefix: str
) -> list[dict[str, str | int]]:
    entries: list[tuple[zipfile.ZipInfo, str]] = []
    seen: set[str] = set()
    total = 0
    with zipfile.ZipFile(archive) as source:
        if len(source.infolist()) > MAX_FILES:
            raise ValueError("Too many ASR archive entries")
        for info in source.infolist():
            name = safe_member(info.filename, prefix)
            if name in seen:
                raise ValueError("Duplicate ASR archive path")
            seen.add(name)
            kind = stat.S_IFMT(info.external_attr >> 16)
            if kind not in (0, stat.S_IFREG, stat.S_IFDIR) or stat.S_ISLNK(
                info.external_attr >> 16
            ):
                raise ValueError("Special ASR archive entry")
            if not info.is_dir():
                if not name:
                    raise ValueError("Archive root cannot be a file")
                total += info.file_size
                if total > MAX_EXTRACT_BYTES:
                    raise ValueError("ASR archive exceeds extracted byte limit")
                entries.append((info, name))
        target.mkdir(parents=True)
        manifest: list[dict[str, str | int]] = []
        for info, name in entries:
            output = target / name
            output.parent.mkdir(parents=True, exist_ok=True)
            with source.open(info) as content, output.open("wb") as destination:
                size = copy_bounded(content, destination, info.file_size)
            if size != info.file_size:
                raise ValueError("Incomplete ASR archive member")
            manifest.append({"path": name, "size": size, "sha256": digest(output)})
    return sorted(manifest, key=lambda item: str(item["path"]))


MARKER = ".samantha-asr-generated"
MARKER_CONTENT = "samantha-asr-assets-v1\n"


def owned_directory(path: Path) -> bool:
    marker = path / MARKER
    return (
        path.is_dir()
        and not path.is_symlink()
        and marker.is_file()
        and not marker.is_symlink()
        and marker.read_text() == MARKER_CONTENT
    )


def publish(stage: Path, destination: Path) -> None:
    """Keep the old complete directory if publishing the new one fails."""
    backup = destination.with_name(destination.name + ".previous")
    if backup.exists() or backup.is_symlink():
        raise ValueError("Previous ASR publication requires inspection")
    if not owned_directory(stage):
        raise ValueError("ASR staging directory lacks ownership marker")
    if destination.is_symlink():
        raise ValueError("Refusing to replace a symlink output")
    if destination.exists():
        empty_directory = destination.is_dir() and not any(destination.iterdir())
        if not owned_directory(destination) and not empty_directory:
            raise ValueError("Refusing to replace an unowned directory")
        destination.rename(backup)
    try:
        stage.rename(destination)
    except OSError:
        if backup.exists():
            backup.rename(destination)
        raise
    if backup.exists():
        shutil.rmtree(backup)


def prepare_assets(
    cache: Path,
    output: Path,
    test_output: Path,
    licenses: Path,
    model: Artifact = MODEL,
    fixture: Artifact = FIXTURE,
) -> None:
    archive = download(model, cache)
    wav = download(fixture, cache)
    output.parent.mkdir(parents=True, exist_ok=True)
    test_output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(
        dir=output.parent, prefix=".asr-assets-"
    ) as temporary:
        stage = Path(temporary) / "main"
        stage.mkdir()
        (stage / MARKER).write_text(MARKER_CONTENT)
        entries = extract_model(archive, stage / "model-ru", "vosk-model-small-ru-0.22")
        if model == MODEL and len(entries) != 14:
            raise ValueError("Unexpected pinned ASR model file count")
        manifest = {"version": 1, "archiveSha256": model.sha256, "files": entries}
        (stage / "model-manifest.json").write_text(
            json.dumps(manifest, sort_keys=True) + "\n"
        )
        shutil.copytree(licenses, stage / "third_party")
        tests = Path(temporary) / "tests"
        tests.mkdir()
        (tests / MARKER).write_text(MARKER_CONTENT)
        shutil.copyfile(wav, tests / "asr-fixture.wav")
        (tests / "asr-fixture.json").write_text(
            json.dumps({"url": fixture.url, "sha256": fixture.sha256}, sort_keys=True)
            + "\n"
        )
        # Both datasets are complete before either generated source set is exposed.
        publish(stage, output)
        publish(tests, test_output)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path(".asr-cache"))
    parser.add_argument(
        "--output", type=Path, default=Path("app/build/generated/asrAssets")
    )
    parser.add_argument(
        "--test-output", type=Path, default=Path("app/build/generated/asrTestAssets")
    )
    parser.add_argument("--licenses", type=Path, default=Path("licenses"))
    args = parser.parse_args()
    prepare_assets(args.cache, args.output, args.test_output, args.licenses)


if __name__ == "__main__":
    main()

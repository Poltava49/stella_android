"""Publish only the pinned licensed WAV to androidTest assets, never an ASR model."""

from __future__ import annotations

import argparse
import hashlib
import json
import multiprocessing
from multiprocessing.process import BaseProcess
from pathlib import Path
import shutil
import stat
import tempfile
import urllib.request

FIXTURE_SHA = "d6e768803b3bc3afcb08326677f3bb872c9beeed29af40d3579bcc14e74484f8"
FIXTURE_URL = (
    "https://huggingface.co/alphacep/vosk-model-small-ru/resolve/"
    "4d68c4017bcfa44e2a79581f7933339e916a35da/test.wav"
)
MAX_BYTES = 1024 * 1024
GET_SECONDS = 30
STOP_SECONDS = 5
MARKER = ".samantha-asr-fixture-generated"
MARKER_CONTENT = "samantha-asr-fixture-v1\n"
LICENSE_SHA = "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"
FILES = {MARKER, "asr-fixture.wav", "asr-fixture.json", "asr-fixture-LICENSE.txt"}


def verify(path: Path) -> None:
    if path.is_symlink() or not path.is_file():
        raise ValueError("Fixture must be a regular file")
    info = path.stat()
    if not stat.S_ISREG(info.st_mode) or not 0 < info.st_size <= MAX_BYTES:
        raise ValueError("Fixture exceeds its byte limit")
    if hashlib.sha256(path.read_bytes()).hexdigest() != FIXTURE_SHA:
        raise ValueError("Fixture SHA256 mismatch")


def fetch_worker(target: str) -> None:
    """The parent bounds DNS, TLS, redirects and body together with one deadline."""
    try:
        # The fixed public URL and final HTTPS scheme are checked; no credentials.
        with urllib.request.urlopen(FIXTURE_URL, timeout=GET_SECONDS) as source:  # noqa: S310
            if not source.url.startswith("https://"):
                raise ValueError("Fixture redirect must retain HTTPS")
            with Path(target).open("xb") as output:
                count = 0
                while chunk := source.read(min(65536, MAX_BYTES - count + 1)):
                    count += len(chunk)
                    if count > MAX_BYTES:
                        raise ValueError("Fixture exceeds its byte limit")
                    output.write(chunk)
        verify(Path(target))
    except Exception:
        # Do not export arbitrary remote messages to the build log.
        raise SystemExit(1) from None


def fixture(cache: Path) -> Path:
    if cache.is_symlink():
        raise ValueError("Fixture cache cannot be a symlink")
    cache.mkdir(parents=True, exist_ok=True)
    destination = cache / "asr-fixture.wav"
    if destination.exists() or destination.is_symlink():
        verify(destination)
        return destination
    temporary = Path(tempfile.mkdtemp(dir=cache, prefix=".fixture-get-"))
    cleanup_known = True
    worker: BaseProcess | None = None
    try:
        target = temporary / "payload.wav"
        worker = multiprocessing.get_context("spawn").Process(
            target=fetch_worker, args=(str(target),)
        )
        worker.start()
        worker.join(GET_SECONDS)
        if worker.is_alive():
            worker.terminate()
            worker.join(STOP_SECONDS)
            if worker.is_alive():
                worker.kill()
                worker.join(STOP_SECONDS)
            if worker.is_alive():
                cleanup_known = False
                raise RuntimeError("Fixture worker cleanup is unknown")
            raise TimeoutError("Fixture GET exceeded its deadline")
        if worker.exitcode != 0:
            raise ValueError("Fixture GET failed")
        verify(target)
        target.replace(destination)
    finally:
        # An interrupted join must not delete files still used by a live child.
        if worker is not None and worker.pid is not None and worker.exitcode is None:
            cleanup_known = False
        if cleanup_known:
            shutil.rmtree(temporary)

    return destination


def owned(path: Path) -> bool:
    if path.is_symlink() or not path.is_dir():
        return False
    entries = list(path.iterdir())
    return (
        {p.name for p in entries} == FILES
        and all(p.is_file() and not p.is_symlink() for p in entries)
        and (path / MARKER).read_text() == MARKER_CONTENT
    )


def publish(stage: Path, destination: Path) -> None:
    backup = destination.with_name(destination.name + ".previous")
    if backup.exists() or backup.is_symlink():
        raise ValueError("Previous fixture publication requires inspection")
    if not owned(stage) or destination.is_symlink():
        raise ValueError("Fixture publication ownership refused")
    if destination.exists():
        empty = destination.is_dir() and not any(destination.iterdir())
        if not empty and not owned(destination):
            raise ValueError("Refusing an unowned fixture output")
        destination.rename(backup)
    try:
        stage.rename(destination)
    except OSError:
        if backup.exists():
            backup.rename(destination)
        raise
    if backup.exists():
        shutil.rmtree(backup)


def prepare(
    cache: Path, output: Path, license_file: Path = Path("licenses/Apache-2.0.txt")
) -> None:
    if license_file.is_symlink() or not license_file.is_file():
        raise ValueError("Fixture license must be a regular file")
    if license_file.stat().st_size > 32768:
        raise ValueError("Fixture license exceeds its byte limit")
    license_bytes = license_file.read_bytes()
    if hashlib.sha256(license_bytes).hexdigest() != LICENSE_SHA:
        raise ValueError("Fixture license SHA256 mismatch")
    wav = fixture(cache)
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent, prefix=".asr-fixture-") as tmp:
        stage = Path(tmp) / "assets"
        stage.mkdir()
        (stage / MARKER).write_text(MARKER_CONTENT)
        shutil.copyfile(wav, stage / "asr-fixture.wav")
        verify(stage / "asr-fixture.wav")
        (stage / "asr-fixture-LICENSE.txt").write_bytes(license_bytes)
        (stage / "asr-fixture.json").write_text(
            json.dumps(
                {
                    "url": FIXTURE_URL,
                    "sha256": FIXTURE_SHA,
                    "license": "Apache-2.0",
                    "publisher": "Alpha Cephei Inc.",
                    "sourceRevision": "4d68c4017bcfa44e2a79581f7933339e916a35da",
                },
                sort_keys=True,
            )
            + "\n"
        )
        publish(stage, output)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path(".asr-cache"))
    parser.add_argument(
        "--output", type=Path, default=Path("app/build/generated/asrFixtureAssets")
    )
    parser.add_argument("--license", type=Path, default=Path("licenses/Apache-2.0.txt"))
    args = parser.parse_args()
    prepare(args.cache, args.output, args.license)


if __name__ == "__main__":
    main()

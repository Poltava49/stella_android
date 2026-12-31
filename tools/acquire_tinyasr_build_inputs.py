"""Explicit build-only acquisition of two pinned TinyASR compressed inputs."""

from __future__ import annotations

import hashlib
import math
import os
from pathlib import Path
import stat
import time
from typing import Callable

from tools import prepare_tinyasr_assets as assets

MANIFEST_SHA = "4adb0ae30e7d4cdd10f59de2caaff8b21dc97615cc4cfb9cdadf70ac7ba11857"
CACHE_KEY_INPUT = (
    "tinyasr-build-input-v1\n" + MANIFEST_SHA + "\n"
    "33400935:5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53\n"
    "1936861:4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13\n"
)
CACHE_KEY = hashlib.sha256(CACHE_KEY_INPUT.encode("ascii")).hexdigest()
CHUNK = 65536
METADATA_LIMIT = 65536
AGGREGATE_LIMIT = 72 * 1024 * 1024
RESERVE = 32 * 1024 * 1024
OWNER = b"samantha-tinyasr-build-input-v1\n"
MARKER = ".samantha-tinyasr-input-v1"
BASE_URL = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
SOURCES = (("asr.gz", "en-ru-uk.tzf.gz"), ("vad.gz", "silero_vad.onnx.gz"))


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


class Budget:
    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        self.clock = clock
        self.last = self.clock()
        require(math.isfinite(self.last), "Invalid clock")
        self.deadline = self.last + 240.0

    def remaining(self, deadline: float | None = None) -> float:
        now = self.clock()
        require(math.isfinite(now) and now >= self.last, "Invalid/backward clock")
        self.last = now
        left = (
            min(self.deadline, deadline if deadline is not None else self.deadline)
            - now
        )
        require(left > 0, "TinyASR input deadline expired")
        return left


def safe(path: Path) -> Path:
    require(
        path.is_absolute() and ".." not in path.parts,
        "Canonical absolute cache path required",
    )
    for node in (path, *path.parents):
        require(not node.is_symlink(), "Symlink cache component refused")
    return path


def regular(path: Path) -> os.stat_result:
    safe(path)
    value = path.lstat()
    require(
        stat.S_ISREG(value.st_mode)
        and value.st_uid == os.getuid()
        and value.st_nlink == 1,
        "Unowned/nonregular/hardlinked cache input",
    )
    return value


def verified_file(path: Path, size: int, sha256: str, budget: Budget) -> None:
    before = regular(path)
    require(before.st_size == size, "Cached TinyASR input size mismatch")
    digest = hashlib.sha256()
    count = 0
    with path.open("rb") as source:
        opened = os.fstat(source.fileno())
        require(
            (opened.st_dev, opened.st_ino) == (before.st_dev, before.st_ino),
            "Cache identity changed",
        )
        while True:
            budget.remaining()
            block = source.read(CHUNK)
            if not block:
                break
            count += len(block)
            require(count <= size, "Cached TinyASR input overflow")
            digest.update(block)
        after = os.fstat(source.fileno())
    require(
        (
            before.st_dev,
            before.st_ino,
            before.st_size,
            before.st_mtime_ns,
            before.st_ctime_ns,
        )
        == (
            after.st_dev,
            after.st_ino,
            after.st_size,
            after.st_mtime_ns,
            after.st_ctime_ns,
        ),
        "Cache input changed while hashing",
    )
    require(
        count == size and digest.hexdigest() == sha256,
        "Cached TinyASR input SHA mismatch",
    )
    budget.remaining()


def pinned_manifest(path: Path) -> assets.Manifest:
    raw = path.read_bytes()
    require(
        len(raw) < METADATA_LIMIT and hashlib.sha256(raw).hexdigest() == MANIFEST_SHA,
        "Exact canonical TinyASR manifest required",
    )
    return assets.load_manifest(path)
